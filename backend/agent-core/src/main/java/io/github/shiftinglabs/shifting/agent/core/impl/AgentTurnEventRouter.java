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

import io.github.shiftinglabs.codej.AgentEvent;
import io.github.shiftinglabs.codej.Usage;
import io.github.shiftinglabs.shifting.agent.core.AgentConflictException;
import io.github.shiftinglabs.shifting.agent.core.AgentEventAdapter;
import io.github.shiftinglabs.shifting.agent.core.AgentEventPayload;
import io.github.shiftinglabs.shifting.agent.core.AgentEventService;
import io.github.shiftinglabs.shifting.agent.core.AgentEventSource;
import io.github.shiftinglabs.shifting.agent.core.AgentMetrics;
import io.github.shiftinglabs.shifting.agent.core.AgentMetricsService;
import io.github.shiftinglabs.shifting.agent.core.AgentTurn;
import io.github.shiftinglabs.shifting.agent.core.AgentTurnSettings;
import io.github.shiftinglabs.shifting.agent.core.DevelopmentAutomation;
import io.github.shiftinglabs.shifting.agent.core.DevelopmentResultTool;
import io.github.shiftinglabs.shifting.agent.core.DevelopmentTurnOrigin;
import io.github.shiftinglabs.shifting.agent.core.EventId;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TurnId;
import io.github.shiftinglabs.shifting.agent.core.TurnSubagents;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTurnStore;
import io.github.shiftinglabs.shifting.agent.spi.DevelopmentResultReport;
import io.github.shiftinglabs.shifting.agent.spi.ProviderUsageSample;

import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Predicate;

import static com.google.common.base.Preconditions.checkArgument;
import static io.github.shiftinglabs.shifting.agent.core.AgentEventOutboxEntry.pendingInline;
import static java.util.Objects.requireNonNull;

/** Routes a turn's agent events without letting a finished session update a replacement turn. */
final class AgentTurnEventRouter
{
    private final AgentTurnStore turnStore;
    private final AgentEventService eventService;
    private final AgentEventCommitter eventCommitter;
    private final AgentMetricsService metricsService;
    private final AgentRuntimeRegistry runtimeRegistry;
    private final Predicate<TurnId> launchedTurn;
    private final Clock clock;

    AgentTurnEventRouter(
            AgentTurnStore turnStore,
            AgentEventService eventService,
            AgentEventCommitter eventCommitter,
            AgentMetricsService metricsService,
            AgentRuntimeRegistry runtimeRegistry,
            Predicate<TurnId> launchedTurn,
            Clock clock)
    {
        this.turnStore = requireNonNull(turnStore, "turnStore is null");
        this.eventService = requireNonNull(eventService, "eventService is null");
        this.eventCommitter = requireNonNull(eventCommitter, "eventCommitter is null");
        this.metricsService = requireNonNull(metricsService, "metricsService is null");
        this.runtimeRegistry = requireNonNull(runtimeRegistry, "runtimeRegistry is null");
        this.launchedTurn = requireNonNull(launchedTurn, "launchedTurn is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    /** The provider restarts its running totals for each attempt, while the task's turn and transcript span them all. */
    Consumer<AgentEvent> retryListener(AgentTurn turn)
    {
        Consumer<AgentEvent> next = listener(turn.taskId(), turn.id());
        AgentMetrics prior = turn.metrics();
        return event -> {
            if (event instanceof AgentEvent.UsageUpdate update && update.source().isRoot()) {
                Usage current = update.usage();
                next.accept(new AgentEvent.UsageUpdate(update.source(), new Usage(
                        Math.addExact(prior.inputTokens(), current.inputTokens()),
                        Math.addExact(prior.cachedInputTokens(), current.cachedInputTokens()),
                        Math.addExact(prior.outputTokens(), current.outputTokens()),
                        prior.plusCost(current.cost()))));
            }
            else {
                next.accept(event);
            }
        };
    }

    /** The listener for one turn's events; its own adapter keeps each command's output in the pieces it printed. */
    Consumer<AgentEvent> listener(TaskId taskId, TurnId boundTurnId)
    {
        AgentEventAdapter adapter = new AgentEventAdapter();
        // Replay scopes are local to this invocation and accessed only under the existing task lock.
        Map<Optional<String>, Integer> replays = new HashMap<>();
        return event -> route(taskId, boundTurnId, event, adapter, replays);
    }

    private void route(TaskId taskId, TurnId boundTurnId, AgentEvent event, AgentEventAdapter adapter, Map<Optional<String>, Integer> replays)
    {
        requireNonNull(event, "event is null");
        if (event instanceof AgentEvent.UsageUpdate update) {
            // The turn's tokens are the root agent's running total.
            if (update.source().isRoot()) {
                synchronized (runtimeRegistry.taskLock(taskId)) {
                    AgentTurn turn = requireActiveTurn(taskId);
                    if (!turn.id().equals(boundTurnId)) {
                        throw new AgentConflictException("Usage belongs to a stopped or replaced turn: " + boundTurnId);
                    }
                    recordUsage(taskId, turn, update, adapter);
                }
            }
            return;
        }
        if (event instanceof AgentEvent.Plan plan && plan.source().isRoot()) {
            synchronized (runtimeRegistry.taskLock(taskId)) {
                AgentTurn turn = requireActiveTurn(taskId);
                checkArgument(turn.id().equals(boundTurnId), "Plan belongs to another turn");
                AgentEventAdapter.CanonicalEvent update = adapter.adapt(plan).orElseThrow();
                List<AgentEventPayload.PlanItem> items = ((AgentEventPayload.PlanUpdated) update.payload()).items();
                eventCommitter.commit(
                        pendingInline(EventId.random(), taskId, Optional.of(turn.id()), update.source(), update.payload(), Instant.now(clock)),
                        () -> turnStore.update(turn.withPlan(items)));
            }
            return;
        }
        if (event instanceof AgentEvent.Replay replay) {
            synchronized (runtimeRegistry.taskLock(taskId)) {
                Optional<String> scope = replay.source().agentId();
                if (replay.activity() == AgentEvent.Activity.STARTED) {
                    replays.merge(scope, 1, Integer::sum);
                }
                else if (replay.activity() == AgentEvent.Activity.COMPLETED) {
                    replays.computeIfPresent(scope, (ignored, depth) -> depth == 1 ? null : depth - 1);
                }
            }
        }
        if (event instanceof AgentEvent.Subagent child && !child.source().isRoot()) {
            synchronized (runtimeRegistry.taskLock(taskId)) {
                AgentTurn turn = requireActiveTurn(taskId);
                checkArgument(turn.id().equals(boundTurnId), "Subagent belongs to another turn");
                // History remains in the transcript, but cannot manufacture a live child in this turn.
                if (!replays.containsKey(Optional.empty()) && !replays.containsKey(child.source().agentId())) {
                    TurnSubagents before = turn.subagents().orElseGet(TurnSubagents::empty);
                    Instant now = Instant.now(clock);
                    TurnSubagents after = before.observe(child, now);
                    if (!after.equals(before)) {
                        AgentEventAdapter.CanonicalEvent update = adapter.adapt(child).orElseThrow();
                        eventCommitter.commit(
                                pendingInline(EventId.random(), taskId, Optional.of(turn.id()), update.source(), update.payload(), now),
                                () -> turnStore.update(turn.withSubagents(after)));
                        return;
                    }
                }
            }
        }
        Optional<AgentEventAdapter.CanonicalEvent> logged = adapter.adapt(event);
        if (logged.isEmpty()) {
            return;
        }
        // Streamed display events check the in-memory launch record, not the database, once per event.
        if (!launchedTurn.test(boundTurnId)) {
            throw new AgentConflictException("Task has no active turn: " + taskId);
        }
        eventService.stream(taskId, boundTurnId, logged.orElseThrow().source(), logged.orElseThrow().payload());
        if (event instanceof AgentEvent.ToolCall call && call.activity() == AgentEvent.Activity.COMPLETED && call.source().isRoot()) {
            call.output().ifPresent(output -> confirmDevelopmentResult(taskId, boundTurnId, call, output));
        }
    }

    /** The report tool only returns a receipt; the report counts once the root agent's own call of this turn completed with it. */
    private void confirmDevelopmentResult(TaskId taskId, TurnId boundTurnId, AgentEvent.ToolCall call, String receipt)
    {
        Optional<DevelopmentResultReport> report = DevelopmentResultTool.readReceipt(receipt, boundTurnId.toString());
        if (report.isEmpty()) {
            return;
        }
        synchronized (runtimeRegistry.taskLock(taskId)) {
            AgentTurn turn = requireActiveTurn(taskId);
            if (!turn.id().equals(boundTurnId) || turn.cancellationRequestedAt().isPresent()) {
                throw new AgentConflictException("Development report belongs to a stopped or replaced turn");
            }
            recordDevelopmentResult(taskId, turn, call, report.orElseThrow());
        }
    }

    private void recordDevelopmentResult(TaskId taskId, AgentTurn turn, AgentEvent.ToolCall call, DevelopmentResultReport report)
    {
        checkArgument(turn.settings().flatMap(AgentTurnSettings::developmentAutomation).filter(DevelopmentAutomation::enabled).isPresent()
                        || turn.developmentOrigin().filter(origin -> origin.kind() == DevelopmentTurnOrigin.Kind.REFINE_SUMMARY).isPresent(),
                "Development reporting is not enabled for this turn");
        checkArgument(report.learningSummary().isEmpty()
                        || turn.developmentOrigin().filter(origin -> origin.kind() == DevelopmentTurnOrigin.Kind.REFINE_SUMMARY).isPresent(),
                "Learning summaries require a generated refinement turn");
        EventId eventId = EventId.developmentResult(taskId, turn.id(), call.id());
        AgentEventSource caller = AgentEventAdapter.source(call.source());
        AgentEventSource source = new AgentEventSource(caller.providerThreadId(), caller.parentProviderThreadId(), caller.logicalAgentPath(), Optional.empty(),
                Optional.of(call.id()), Optional.of(call.id() + ":development-result"));
        eventCommitter.commitIfAbsent(
                pendingInline(eventId, taskId, Optional.of(turn.id()), source, new AgentEventPayload.DevelopmentResult(report), Instant.now(clock)),
                () -> turnStore.update(turn.withDevelopmentResult(report)));
        // Delivery takes the work on from here, so the provider process is not kept for another turn.
        if (report.readyForDelivery()) {
            runtimeRegistry.session(taskId).ifPresent(TaskSessions.TaskSession::preventReuse);
        }
    }

    private void recordUsage(TaskId taskId, AgentTurn turn, AgentEvent.UsageUpdate update, AgentEventAdapter adapter)
    {
        AgentEventAdapter.CanonicalEvent event = adapter.adapt(update).orElseThrow();
        Usage usage = update.usage();
        ProviderUsageSample sample = new ProviderUsageSample(usage.inputTokens(), usage.cachedInputTokens(), usage.outputTokens(), usage.cost());
        eventCommitter.commit(
                pendingInline(EventId.random(), taskId, Optional.of(turn.id()), event.source(), event.payload(), Instant.now(clock)),
                () -> metricsService.record(taskId, turn.id(), sample));
    }

    private AgentTurn requireActiveTurn(TaskId taskId)
    {
        return turnStore.findActive(taskId)
                .orElseThrow(() -> new AgentConflictException("Task has no active turn: " + taskId));
    }
}
