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
package io.github.shiftinglabs.shifting.agent.core.impl;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSet;
import com.google.common.collect.Lists;
import io.github.shiftinglabs.shifting.agent.core.AgentConflictException;
import io.github.shiftinglabs.shifting.agent.core.AgentEventEnvelope;
import io.github.shiftinglabs.shifting.agent.core.AgentEventPayload;
import io.github.shiftinglabs.shifting.agent.core.AgentEventPayload.ActivityState;
import io.github.shiftinglabs.shifting.agent.core.AgentEventPayload.CommandActionKind;
import io.github.shiftinglabs.shifting.agent.core.AgentHistoryPage;
import io.github.shiftinglabs.shifting.agent.core.AgentMetrics;
import io.github.shiftinglabs.shifting.agent.core.AgentMetricsService;
import io.github.shiftinglabs.shifting.agent.core.AgentStorageException;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTurn;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.ToolCounters;
import io.github.shiftinglabs.shifting.agent.core.TurnId;
import io.github.shiftinglabs.shifting.agent.core.TurnState;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTurnStore;
import io.github.shiftinglabs.shifting.agent.core.store.TaskLogStore;
import io.github.shiftinglabs.shifting.agent.spi.ProviderUsageSample;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableMap.toImmutableMap;
import static java.util.Objects.requireNonNull;

public final class DefaultAgentMetricsService
        implements AgentMetricsService
{
    private static final Set<String> EXPLORE_TOOLS = ImmutableSet.of("Read", "Grep", "Glob", "LS", "code_query", "bytequay/code_query", "mcp__bytequay__code_query");
    private static final Set<CommandActionKind> EXPLORE_ACTIONS = ImmutableSet.of(CommandActionKind.READ, CommandActionKind.LIST_FILES, CommandActionKind.SEARCH);

    private final AgentTaskStore taskStore;
    private final AgentTurnStore turnStore;
    private final TaskLogStore logStore;
    private final Clock clock;

    public DefaultAgentMetricsService(AgentTaskStore taskStore, AgentTurnStore turnStore, TaskLogStore logStore, Clock clock)
    {
        this.taskStore = requireNonNull(taskStore, "taskStore is null");
        this.turnStore = requireNonNull(turnStore, "turnStore is null");
        this.logStore = requireNonNull(logStore, "logStore is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    @Override
    public AgentMetrics record(TaskId taskId, TurnId turnId, ProviderUsageSample sample)
    {
        requireNonNull(taskId, "taskId is null");
        requireNonNull(turnId, "turnId is null");
        requireNonNull(sample, "sample is null");
        AgentTurn turn = turnStore.require(turnId);
        requireOwnership(taskId, turn);
        if (!turn.state().active()) {
            throw new AgentConflictException("Cannot record usage for terminal turn " + turnId);
        }
        AgentMetrics current = turn.metrics();
        // An invocation's totals only grow, so a lower sample is an earlier one arriving late.
        if (sample.inputTokens() < current.inputTokens() || sample.cachedInputTokens() < current.cachedInputTokens() || sample.outputTokens() < current.outputTokens()) {
            return current;
        }
        AgentMetrics updated = new AgentMetrics(sample.inputTokens(), sample.cachedInputTokens(), sample.outputTokens(), sample.cost(), current.elapsed());
        if (updated.equals(current)) {
            return updated;
        }
        // Task totals fold at turn end: writing them here would bump the task's optimistic version
        // under every request the user makes while a turn streams.
        return turnStore.update(turn.withMetrics(updated)).metrics();
    }

    @Override
    public ToolCounters countTools(TaskId taskId, TurnId turnId, OptionalLong firstSequence)
    {
        requireNonNull(taskId, "taskId is null");
        requireNonNull(turnId, "turnId is null");
        requireNonNull(firstSequence, "firstSequence is null");
        // Folded from the persisted log rather than counted live, so replay and recovery agree with it. Pages are
        // byte-bounded and a turn's events end the log, so a long task costs no more than its latest turn.
        ToolCounters counters = ToolCounters.ZERO;
        OptionalLong before = OptionalLong.empty();
        while (true) {
            AgentHistoryPage page = logStore.readHistory(taskId, before, OptionalLong.empty());
            counters = counters.plus(foldCounters(page.events().stream()
                    .filter(event -> firstSequence.isEmpty() || event.sequence() >= firstSequence.getAsLong())
                    .collect(toImmutableList()), turnId));
            if (page.events().isEmpty() || page.beforeCursor().isEmpty()
                    || (firstSequence.isPresent() && page.events().getFirst().sequence() <= firstSequence.getAsLong())) {
                return counters;
            }
            before = page.beforeCursor();
        }
    }

    @Override
    public AgentMetrics finishTurn(TurnId turnId, TurnState terminalState, ToolCounters counters)
    {
        requireNonNull(turnId, "turnId is null");
        requireNonNull(terminalState, "terminalState is null");
        requireNonNull(counters, "counters is null");
        if (!terminalState.terminal()) {
            throw new AgentConflictException("Turn state is not terminal: " + terminalState);
        }
        AgentTurn turn = turnStore.require(turnId);
        Instant startedAt = turn.startedAt().orElse(turn.createdAt());
        Duration elapsed = Duration.between(startedAt, Instant.now(clock));
        if (elapsed.isNegative()) {
            throw new AgentStorageException("Turn elapsed time is negative");
        }
        AgentMetrics current = turn.metrics();
        AgentMetrics finished = new AgentMetrics(current.inputTokens(), current.cachedInputTokens(), current.outputTokens(), current.cost(), elapsed, counters);
        AgentTurn stored = turnStore.update(turn.withMetrics(finished));
        persistTaskTotals(turn.taskId());
        return stored.metrics();
    }

    @Override
    public AgentMetrics taskTotals(TaskId taskId)
    {
        requireNonNull(taskId, "taskId is null");
        taskStore.require(taskId);
        return calculateTaskTotals(turnStore.list(taskId));
    }

    @Override
    public Map<TaskId, AgentMetrics> taskTotalsFor(Set<TaskId> taskIds)
    {
        Map<TaskId, List<AgentMetrics>> metrics = turnStore.metricsForTasks(taskIds);
        return taskIds.stream().collect(toImmutableMap(id -> id, id -> sumMetrics(metrics.getOrDefault(id, ImmutableList.of()))));
    }

    private void persistTaskTotals(TaskId taskId)
    {
        AgentTask task = taskStore.require(taskId);
        AgentMetrics totals = calculateTaskTotals(turnStore.list(taskId));
        taskStore.update(task.withMetrics(totals, Instant.now(clock)));
    }

    /** Counts a turn's finished tool and command activity; child-agent events carry the owning turn and count with it. */
    static ToolCounters foldCounters(List<AgentEventEnvelope> events, TurnId turnId)
    {
        long toolCalls = 0;
        long exploreActions = 0;
        long compactions = 0;
        for (AgentEventEnvelope event : events) {
            if (!event.turnId().map(turnId::equals).orElse(false)) {
                continue;
            }
            if (event.payload() instanceof AgentEventPayload.ToolActivity tool && terminal(tool.state())) {
                toolCalls++;
                if (EXPLORE_TOOLS.contains(tool.name())) {
                    exploreActions++;
                }
                // A subagent compacting its own context leaves the task's conversation as it was.
                if (tool.name().equals(AgentEventPayload.CONTEXT_COMPACTION) && event.source().parentProviderThreadId().isEmpty()) {
                    compactions++;
                }
            }
            else if (event.payload() instanceof AgentEventPayload.CommandActivity command && terminal(command.state())) {
                toolCalls++;
                exploreActions += command.actions().stream().filter(action -> EXPLORE_ACTIONS.contains(action.kind())).count();
            }
        }
        return new ToolCounters(toolCalls, exploreActions, compactions);
    }

    private static boolean terminal(ActivityState state)
    {
        return state == ActivityState.COMPLETED || state == ActivityState.FAILED;
    }

    private static AgentMetrics calculateTaskTotals(List<AgentTurn> turns)
    {
        return sumMetrics(Lists.transform(turns, AgentTurn::metrics));
    }

    private static AgentMetrics sumMetrics(List<AgentMetrics> values)
    {
        long inputTokens = 0;
        long cachedInputTokens = 0;
        long outputTokens = 0;
        Duration elapsed = Duration.ZERO;
        ToolCounters counters = ToolCounters.ZERO;
        Optional<BigDecimal> cost = Optional.of(BigDecimal.ZERO);
        try {
            for (AgentMetrics metrics : values) {
                inputTokens = Math.addExact(inputTokens, metrics.inputTokens());
                cachedInputTokens = Math.addExact(cachedInputTokens, metrics.cachedInputTokens());
                outputTokens = Math.addExact(outputTokens, metrics.outputTokens());
                elapsed = elapsed.plus(metrics.elapsed());
                counters = counters.plus(metrics.counters());
                if (metrics.cost().isEmpty()) {
                    cost = Optional.empty();
                }
                else if (cost.isPresent()) {
                    cost = Optional.of(cost.orElseThrow().add(metrics.cost().orElseThrow()));
                }
            }
        }
        catch (ArithmeticException e) {
            throw new AgentStorageException("Task usage totals overflowed", e);
        }
        if (values.isEmpty() || cost.isEmpty()) {
            return new AgentMetrics(inputTokens, cachedInputTokens, outputTokens, Optional.empty(), elapsed, counters);
        }
        return new AgentMetrics(inputTokens, cachedInputTokens, outputTokens, cost, elapsed, counters);
    }

    private static void requireOwnership(TaskId taskId, AgentTurn turn)
    {
        if (!turn.taskId().equals(taskId)) {
            throw new AgentConflictException("Turn does not belong to task " + taskId);
        }
    }
}
