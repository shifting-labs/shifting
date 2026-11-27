/*
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.shiftinglabs.shifting.app.companion;

import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTurnStore;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.AssistantMessage;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.ContinueTask;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.StartTask;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.StartWorkItem;
import io.github.shiftinglabs.shifting.core.domain.AssistantAction;
import io.github.shiftinglabs.shifting.core.domain.AssistantReceipt;
import io.github.shiftinglabs.shifting.core.domain.CompanionRequest;
import io.github.shiftinglabs.shifting.core.domain.GoalItemKind;
import io.github.shiftinglabs.shifting.core.domain.WorkItemLink;
import io.github.shiftinglabs.shifting.core.store.AssistantDelivery;
import io.github.shiftinglabs.shifting.core.store.AssistantStore;
import io.github.shiftinglabs.shifting.core.store.CompanionRequestStore;
import io.github.shiftinglabs.shifting.core.store.WorkItemStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.MESSAGE_PREFIX;
import static java.util.Objects.requireNonNull;

/** Confirms committed local acceptances from their original keys. Missing or evicted history is never evidence of non-execution. */
@Service
public class CompanionRequestReconciler
{
    private static final Logger log = LoggerFactory.getLogger(CompanionRequestReconciler.class);

    private final CompanionRequestStore requests;
    private final CompanionRequestLedger ledger;
    private final AssistantStore assistant;
    private final AgentTaskStore tasks;
    private final AgentTurnStore turns;
    private final WorkItemStore workItems;
    private final Clock clock;
    private String cursor = "";

    public CompanionRequestReconciler(CompanionRequestStore requests, CompanionRequestLedger ledger, AssistantStore assistant,
            AgentTaskStore tasks, AgentTurnStore turns, WorkItemStore workItems, Clock clock)
    {
        this.requests = requireNonNull(requests, "requests is null");
        this.ledger = requireNonNull(ledger, "ledger is null");
        this.assistant = requireNonNull(assistant, "assistant is null");
        this.tasks = requireNonNull(tasks, "tasks is null");
        this.turns = requireNonNull(turns, "turns is null");
        this.workItems = requireNonNull(workItems, "workItems is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    @Scheduled(initialDelay = 10_000, fixedDelay = 30_000)
    public synchronized void reconcile()
    {
        List<CompanionRequest> batch = requests.unresolvedAfter(cursor, 16);
        if (batch.isEmpty()) {
            cursor = "";
            return;
        }
        for (CompanionRequest request : batch) {
            try {
                check(request.id());
            }
            catch (RuntimeException unavailable) {
                // A local read or persistence failure preserves the protected receipt for a later check.
                log.warn("Could not check companion request {}", request.id(), unavailable);
            }
            cursor = request.id();
        }
    }

    public CompanionRequest check(String requestId)
    {
        CompanionRequest source = requests.find(CompanionRequestContract.uuid(requestId)).orElseThrow(() -> new IllegalArgumentException("Request was not found"));
        if (source.state() != CompanionRequest.State.UNCERTAIN && !(source.state() == CompanionRequest.State.COMPLETED && source.protectedOutcome())) {
            return source;
        }
        CompanionRequestContract.Request request = ledger.request(source);
        String key = MESSAGE_PREFIX + source.id();
        if (request.operation() instanceof StartTask start) {
            task(key, key).filter(task -> task.workspaceId().filter(start.workspaceId()::equals).isPresent()).ifPresent(task ->
                    ledger.settle(source.id(), CompanionRequest.State.COMPLETED, "The original task acceptance is confirmed", Optional.of(result(task))));
        }
        if (request.operation() instanceof StartWorkItem start) {
            task(key, key).filter(task -> task.workspaceId().filter(start.workspaceId()::equals).isPresent())
                    .filter(task -> workItems.find(start.workItemId()).filter(item -> item.workspaceId().equals(start.workspaceId()))
                            .filter(item -> item.links().stream().anyMatch(link -> link.reference().kind() == GoalItemKind.TASK
                                    && link.reference().key().equals(task.id().toString()) && link.identity().equals(WorkItemLink.taskIdentity(task.id().toString()))))
                            .isPresent())
                    .ifPresent(task -> ledger.settle(source.id(), CompanionRequest.State.COMPLETED, "The original work item task acceptance is confirmed",
                            Optional.of(result(task))));
        }
        if (request.operation() instanceof ContinueTask followUp) {
            TaskId id = TaskId.valueOf(followUp.taskId());
            tasks.find(id).filter(task -> task.workspaceId().filter(followUp.workspaceId()::equals).isPresent()).ifPresent(task ->
                    turns.findByIdempotencyKey(id, key).filter(turn -> turn.taskId().equals(id)).ifPresent(turn ->
                            ledger.settle(source.id(), CompanionRequest.State.COMPLETED, "The original follow-up acceptance is confirmed",
                                    Optional.of(new CompanionRequest.Result("turn", turn.id().toString(), task.workspaceId())))));
        }
        if (request.operation() instanceof AssistantMessage message) {
            String conversation = CompanionRequestContract.uuid(message.conversationId());
            Optional<AssistantDelivery> delivery = assistant.delivery(conversation, key);
            if (delivery.isPresent()) {
                AssistantDelivery found = delivery.orElseThrow();
                List<AssistantAction> completed = assistant.actions(found.message().id()).stream()
                        .filter(action -> action.outcome() == AssistantReceipt.Outcome.DONE).toList();
                ledger.change(source.id(), old -> {
                    Map<String, String> actions = new LinkedHashMap<>(old.actions());
                    if (!found.pending()) {
                        actions.put("assistant-reply", "completed");
                    }
                    for (AssistantAction action : completed) {
                        String identity = "assistant\n" + found.message().id() + "\n" + action.operation() + "\n" + action.target() + "\n" + action.words();
                        actions.computeIfPresent(CompanionRequestLedger.actionHash("assistant:" + UUID.nameUUIDFromBytes(identity.getBytes(StandardCharsets.UTF_8))),
                                (ignored, previous) -> "completed");
                    }
                    CompanionRequest updated = actions.equals(old.actions()) ? old : old.actions(actions, clock.millis());
                    return updated.state() == CompanionRequest.State.UNCERTAIN
                            ? updated.outcome(CompanionRequest.State.COMPLETED, "The original Assistant message acceptance is confirmed",
                                    Optional.of(new CompanionRequest.Result("assistantMessage", found.message().id(), Optional.empty())), clock.millis()) : updated;
                });
            }
            else {
                // Direct task commands use this durable key before the conversation's message and receipt are committed together.
                String command = "assistant-command:" + conversation + ":" + key;
                task(command, command).ifPresent(task -> ledger.change(source.id(), old -> {
                    Map<String, String> actions = new LinkedHashMap<>(old.actions());
                    actions.put("assistant-reply", "completed");
                    actions.computeIfPresent(CompanionRequestLedger.actionHash("command"), (ignored, previous) -> "completed");
                    return old.actions(actions, clock.millis()).outcome(CompanionRequest.State.COMPLETED,
                            "The original task command acceptance is confirmed", Optional.of(result(task)), clock.millis());
                }));
            }
        }
        return requests.find(source.id()).orElseThrow();
    }

    private Optional<AgentTask> task(String identity, String key)
    {
        TaskId id = new TaskId(UUID.nameUUIDFromBytes(identity.getBytes(StandardCharsets.UTF_8)));
        return turns.findByIdempotencyKey(id, key).filter(turn -> turn.taskId().equals(id)).flatMap(ignored -> tasks.find(id));
    }

    private static CompanionRequest.Result result(AgentTask task)
    {
        return new CompanionRequest.Result("task", task.id().toString(), task.workspaceId());
    }
}
