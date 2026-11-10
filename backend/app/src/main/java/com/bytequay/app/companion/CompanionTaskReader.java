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
package com.bytequay.app.companion;

import com.bytequay.agent.core.AgentApproval;
import com.bytequay.agent.core.AgentTask;
import com.bytequay.agent.core.AgentTurn;
import com.bytequay.agent.core.ChildSummary;
import com.bytequay.agent.core.QueuedAgentInput;
import com.bytequay.agent.core.TaskId;
import com.bytequay.agent.core.store.AgentApprovalStore;
import com.bytequay.agent.core.store.AgentTaskStore;
import com.bytequay.agent.core.store.AgentTurnStore;
import com.bytequay.agent.core.store.QueuedInputStore;
import com.bytequay.agent.spi.ProviderApprovalRequest;
import com.bytequay.app.companion.CompanionTaskContract.CurrentTurn;
import com.bytequay.app.companion.CompanionTaskContract.Decision;
import com.bytequay.app.companion.CompanionTaskContract.Detail;
import com.bytequay.app.companion.CompanionTaskContract.Option;
import com.bytequay.app.companion.CompanionTaskContract.PlanStep;
import com.bytequay.app.companion.CompanionTaskContract.Question;
import com.bytequay.app.companion.CompanionTaskContract.QueuedInput;
import com.bytequay.app.companion.CompanionTaskContract.Result;
import com.bytequay.app.companion.CompanionTaskContract.Scope;
import com.bytequay.app.companion.CompanionTaskContract.Subagent;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSet;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static com.bytequay.app.companion.CompanionReadBounds.fits;
import static com.bytequay.app.companion.CompanionReadBounds.identity;
import static com.bytequay.app.companion.CompanionReadBounds.text;
import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static java.util.Objects.requireNonNull;

/** Reads compact durable facts only; no task history, provider calls, prompt blobs, or execution side effects. */
@Service
public class CompanionTaskReader
{
    private final CompanionCatalogService catalog;
    private final AgentTaskStore tasks;
    private final AgentTurnStore turns;
    private final AgentApprovalStore approvals;
    private final QueuedInputStore queues;
    private final ObjectMapper mapper;
    private final Clock clock;

    public CompanionTaskReader(CompanionCatalogService catalog, AgentTaskStore tasks, AgentTurnStore turns, AgentApprovalStore approvals,
            QueuedInputStore queues, ObjectMapper mapper, Clock clock)
    {
        this.catalog = requireNonNull(catalog, "catalog is null");
        this.tasks = requireNonNull(tasks, "tasks is null");
        this.turns = requireNonNull(turns, "turns is null");
        this.approvals = requireNonNull(approvals, "approvals is null");
        this.queues = requireNonNull(queues, "queues is null");
        this.mapper = requireNonNull(mapper, "mapper is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    public Detail detail(String workspaceId, String taskId)
    {
        checkArgument(identity(workspaceId), "Invalid workspace ID");
        catalog.watchedWorkspace(workspaceId);
        TaskId id = TaskId.valueOf(CompanionRequestContract.uuid(taskId));
        AgentTask task = tasks.find(id).filter(value -> value.workspaceId().filter(workspaceId::equals).isPresent())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Task was not found in this workspace"));
        Optional<AgentTurn> active = turns.findActive(id).filter(turn -> turn.taskId().equals(id) && turn.state().active());
        long now = clock.millis();
        Optional<CurrentTurn> current = active.map(turn -> currentTurn(turn, now));
        Optional<Result> result = Optional.ofNullable(turns.findLatestDevelopmentResults(ImmutableSet.of(id)).get(id))
                .filter(turn -> turn.taskId().equals(id)).flatMap(this::result).or(() -> task.summary().map(summary -> {
                    String displayed = text(summary.finalResponse(), 16 * 1024);
                    return new Result(Optional.empty(), displayed, Optional.empty(), task.updatedAt().toEpochMilli(), !displayed.equals(summary.finalResponse()));
                }));
        List<QueuedAgentInput> queued = queues.pending(id, 33);
        List<QueuedInput> inputs = new ArrayList<>(queued.stream().limit(32).filter(input -> input.taskId().equals(id) && !input.state().historical())
                .map(input -> new QueuedInput(input.id().toString(), input.state().name(), input.createdAt().toEpochMilli(), input.updatedAt().toEpochMilli())).toList());
        boolean queueTruncated = queued.size() > inputs.size();
        List<ChildSummary> children = task.summary().map(summary -> summary.children()).orElse(ImmutableList.of());
        List<Subagent> subagents = new ArrayList<>(children.stream().limit(32).filter(child -> identity(child.threadId()))
                .map(child -> new Subagent(child.threadId(), text(child.label(), 2000), child.outcome().name(),
                        child.startedAt().map(Instant::toEpochMilli), child.endedAt().map(Instant::toEpochMilli))).toList());
        boolean subagentsTruncated = children.size() > subagents.size() || children.stream().limit(32).anyMatch(child -> !text(child.label(), 2000).equals(child.label()));
        List<AgentApproval> pending = active.map(turn -> approvals.listPending(turn.id(), 17)).orElse(ImmutableList.of());
        List<Decision> decisions = new ArrayList<>();
        boolean unavailable = pending.size() > 16;
        for (AgentApproval approval : pending.stream().limit(16).toList()) {
            if (approval.request().expiresAt().toEpochMilli() <= now) {
                continue;
            }
            Optional<Decision> decision = active.filter(turn -> approval.pending() && approval.request().taskId().equals(id)
                    && approval.request().turnId().equals(turn.id())).flatMap(ignored -> decision(approval));
            if (decision.isEmpty()) {
                unavailable = true;
            }
            else {
                decisions.add(decision.orElseThrow());
            }
        }
        boolean truncated = !text(task.title(), 2000).equals(task.title()) || !text(task.repository().toString(), 1600).equals(task.repository().toString())
                || result.map(Result::truncated).orElse(false) || current.map(CurrentTurn::planTruncated).orElse(false);
        while (true) {
            Detail detail = new Detail(1, now, workspaceId, taskId, text(task.title(), 2000), text(task.repository().toString(), 1600), task.state().name(),
                    task.version(), task.interactive(), CompanionTaskInput.availability(task, active.isPresent(), !queued.isEmpty()),
                    task.updatedAt().toEpochMilli(), Optional.empty(), Optional.empty(), current, result, inputs, queueTruncated,
                    subagents, subagentsTruncated, decisions, unavailable, truncated || queueTruncated || subagentsTruncated || unavailable);
            if (fits(mapper, detail)) {
                return detail;
            }
            truncated = true;
            if (result.isPresent()) {
                result = Optional.empty();
            }
            else if (current.flatMap(CurrentTurn::plan).filter(plan -> !plan.isEmpty()).isPresent()) {
                CurrentTurn turn = current.orElseThrow();
                List<PlanStep> plan = turn.plan().orElseThrow();
                current = Optional.of(new CurrentTurn(turn.turnId(), turn.state(), turn.createdAt(), turn.startedAt(), turn.elapsedMilliseconds(),
                        turn.cancellationRequested(), Optional.of(plan.subList(0, plan.size() - 1)), true));
            }
            else if (!subagents.isEmpty()) {
                subagents.removeLast();
                subagentsTruncated = true;
            }
            else if (!inputs.isEmpty()) {
                inputs.removeLast();
                queueTruncated = true;
            }
            else if (!decisions.isEmpty()) {
                decisions.removeLast();
                unavailable = true;
            }
            else {
                throw new IllegalStateException("Task identity does not fit the companion display budget");
            }
        }
    }

    private static CurrentTurn currentTurn(AgentTurn turn, long now)
    {
        Optional<List<PlanStep>> plan = turn.plan().map(items -> items.stream().limit(32)
                .map(item -> new PlanStep(text(item.text(), 2000), item.state().name())).collect(toImmutableList()));
        boolean truncated = turn.plan().map(items -> items.size() > 32 || items.stream().limit(32)
                .anyMatch(item -> !text(item.text(), 2000).equals(item.text()))).orElse(false);
        return new CurrentTurn(turn.id().toString(), turn.state().name(), turn.createdAt().toEpochMilli(), turn.startedAt().map(Instant::toEpochMilli),
                Math.max(0, now - turn.startedAt().orElse(turn.createdAt()).toEpochMilli()), turn.cancellationRequestedAt().isPresent(), plan, truncated);
    }

    private Optional<Result> result(AgentTurn turn)
    {
        return turn.developmentResult().map(report -> {
            String source = report.message().orElse(report.readyForDelivery() ? "The latest turn is ready for delivery." : "The latest turn needs more work.");
            String displayed = text(source, 16 * 1024);
            return new Result(Optional.of(turn.id().toString()), displayed, Optional.of(report.readyForDelivery()),
                    turn.endedAt().orElse(turn.createdAt()).toEpochMilli(), !displayed.equals(source));
        });
    }

    private Optional<Decision> decision(AgentApproval approval)
    {
        try {
            ProviderApprovalRequest card = approval.request().providerRequest();
            if (mapper.writeValueAsBytes(card).length > 64 * 1024 || card.requestedPermissions().size() > 32
                    || card.scope().filter(scope -> scope.hosts().size() > 32).isPresent()) {
                return Optional.empty();
            }
            List<Question> questions = card.requestedPermissions().contains(ProviderApprovalRequest.QUESTION_TOOL) ? questions(card.detail()) : ImmutableList.of();
            List<String> choices = card.availableDecisions().stream().filter(value -> value != ProviderApprovalRequest.Decision.ALLOW_FOR_TASK)
                    .map(value -> value == ProviderApprovalRequest.Decision.ALLOW_ONCE ? "allowOnce" : "deny").collect(toImmutableList());
            Optional<Scope> scope = card.scope().map(value -> new Scope(value.operation().key(), value.hosts(), value.repository()));
            return Optional.of(new Decision(approval.request().id().toString(), approval.request().taskId().toString(), approval.request().turnId().toString(),
                    questions.isEmpty() ? "approval" : "question", card.title(), card.detail(), card.requestedPermissions(), scope, card.sandboxed(), card.command(),
                    choices, approval.request().expiresAt().toEpochMilli(), questions));
        }
        catch (IOException | IllegalArgumentException invalid) {
            return Optional.empty();
        }
    }

    private List<Question> questions(String detail)
            throws IOException
    {
        JsonNode source = mapper.readTree(detail).path("questions");
        checkArgument(source.isArray() && !source.isEmpty() && source.size() <= 16, "Question card is not displayable");
        List<Question> result = new ArrayList<>();
        Set<String> ids = new HashSet<>();
        for (JsonNode value : source) {
            String question = requiredText(value, "question");
            String id = UUID.nameUUIDFromBytes(question.getBytes(StandardCharsets.UTF_8)).toString();
            checkArgument(ids.add(id), "Duplicate question");
            JsonNode options = value.path("options");
            checkArgument(options.isArray() && options.size() <= 32, "Question options are not displayable");
            List<Option> offered = new ArrayList<>();
            for (JsonNode option : options) {
                offered.add(new Option(requiredText(option, "label"), optionalText(option, "description")));
            }
            checkArgument(!value.has("multiSelect") || value.get("multiSelect").isBoolean(), "Question selection type is invalid");
            result.add(new Question(id, question, optionalText(value, "header"), value.path("multiSelect").asBoolean(false), true, offered));
        }
        return result;
    }

    private static String requiredText(JsonNode value, String field)
    {
        String text = optionalText(value, field);
        checkArgument(!text.isBlank(), "Question text is missing");
        return text;
    }

    private static String optionalText(JsonNode value, String field)
    {
        checkArgument(!value.has(field) || value.get(field).isTextual(), "Question text has an invalid type");
        return value.path(field).asText("");
    }
}
