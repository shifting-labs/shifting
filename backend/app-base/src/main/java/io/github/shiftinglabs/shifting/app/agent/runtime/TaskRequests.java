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
package io.github.shiftinglabs.shifting.app.agent.runtime;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.agent.core.AgentEventEnvelope;
import io.github.shiftinglabs.shifting.agent.core.AgentEventPayload;
import io.github.shiftinglabs.shifting.agent.core.LogMark;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTurnStore;
import io.github.shiftinglabs.shifting.agent.core.store.TaskLogStore;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static java.util.Objects.requireNonNull;

/** What the user told a task's agent, with what the agent answered. Turns Shifting sends on its own are left out. */
@Component
public class TaskRequests
{
    // Turns Shifting sends on its own, whose words are not the user's.
    private static final List<String> MACHINE_TURNS = ImmutableList.of("review-fix:", "assistant-continuation:", "related-work:", "ci-restart:", "ci-autofix:");

    private final AgentTurnStore turns;
    private final TaskLogStore logs;

    public TaskRequests(AgentTurnStore turns, TaskLogStore logs)
    {
        this.turns = requireNonNull(turns, "turns is null");
        this.logs = requireNonNull(logs, "logs is null");
    }

    /**
     * One message the user sent.
     *
     * @param turnId the turn it started
     * @param answer the agent's final answer of that turn, once it gave one
     */
    public record Request(String turnId, Instant at, String words, Optional<String> answer)
    {
        public Request
        {
            requireNonNull(turnId, "turnId is null");
            requireNonNull(at, "at is null");
            requireNonNull(words, "words is null");
            requireNonNull(answer, "answer is null");
        }
    }

    /** The user's messages, oldest first; none once the task's log is no longer kept. */
    public List<Request> read(TaskId taskId)
    {
        Set<String> theirs = turns.list(taskId).stream()
                .filter(turn -> turn.developmentOrigin().isEmpty() && MACHINE_TURNS.stream().noneMatch(turn.idempotencyKey()::startsWith))
                .map(turn -> turn.id().toString())
                .collect(ImmutableSet.toImmutableSet());
        Map<String, String> answers = new HashMap<>();
        List<AgentEventEnvelope> said = new ArrayList<>();
        // The log's index gives every turn's words and final answer, however long the task ran.
        for (AgentEventEnvelope event : logs.readMarked(taskId, EnumSet.of(LogMark.USER, LogMark.ANSWER))) {
            Optional<String> turn = event.turnId().map(Object::toString);
            if (turn.isEmpty() || !theirs.contains(turn.get())) {
                continue;
            }
            if (event.payload() instanceof AgentEventPayload.UserMessage) {
                said.add(event);
            }
            event.rootAnswer().ifPresent(answer -> answers.put(turn.get(), answer));
        }
        ImmutableList.Builder<Request> requests = ImmutableList.builder();
        for (AgentEventEnvelope event : said) {
            String words = ((AgentEventPayload.UserMessage) event.payload()).words().strip();
            if (!words.isEmpty()) {
                String turn = event.turnId().orElseThrow().toString();
                requests.add(new Request(turn, event.occurredAt(), words, Optional.ofNullable(answers.get(turn))));
            }
        }
        return requests.build();
    }
}
