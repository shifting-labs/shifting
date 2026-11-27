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
package io.github.shiftinglabs.shifting.agent.core;

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.codej.AgentEvent;
import io.github.shiftinglabs.codej.Source;

import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static java.util.Objects.requireNonNull;

/**
 * Turns one turn's agent events into task-log events, the way the task view and ByteQuay's readers take them: a command's output in
 * the pieces it printed, and a whole message marked whole by its event id. Use one adapter per turn, from one thread at a time.
 */
public final class AgentEventAdapter
{
    /** Stands in for the root agent as a subagent's parent; readers only ask whether an event has one. */
    static final String ROOT_AGENT = "root";
    /** The code a provider's own error is saved under; nothing reads it. */
    static final String PROVIDER_ERROR = "PROVIDER_ERROR";

    // How much of each command's output earlier events carried.
    private final Map<String, Integer> printed = new HashMap<>();

    /**
     * @return the log event, or empty for {@link AgentEvent.Started}, since ByteQuay logs a turn's start itself
     */
    public Optional<CanonicalEvent> adapt(AgentEvent event)
    {
        requireNonNull(event, "event is null");
        return switch (event) {
            case AgentEvent.Started ignored -> Optional.empty();
            case AgentEvent.MessageDelta delta -> logged(delta.source(), Optional.of(delta.id()), false,
                    new AgentEventPayload.AssistantMessage(kind(delta.kind()), AgentEventPayload.MessagePhase.PARTIAL, delta.delta()));
            case AgentEvent.Message message -> logged(message.source(), Optional.of(message.id()), true,
                    new AgentEventPayload.AssistantMessage(kind(message.kind()), AgentEventPayload.MessagePhase.FINAL, message.text()));
            case AgentEvent.Plan plan -> logged(plan.source(), Optional.empty(), false, new AgentEventPayload.PlanUpdated(plan.steps().stream()
                    .map(step -> new AgentEventPayload.PlanItem(step.text(), switch (step.status()) {
                        case PENDING -> AgentEventPayload.PlanItemState.PENDING;
                        case IN_PROGRESS -> AgentEventPayload.PlanItemState.IN_PROGRESS;
                        case COMPLETED -> AgentEventPayload.PlanItemState.COMPLETED;
                    }))
                    .collect(toImmutableList())));
            case AgentEvent.Command command -> logged(command.source(), Optional.of(command.id()), false, command(command));
            case AgentEvent.FileChange change -> logged(change.source(), Optional.of(change.id()), false, new AgentEventPayload.FileActivity(
                    AgentEventPayload.ActivityState.COMPLETED, change.path().toString(), switch (change.change()) {
                        case ADDED -> AgentEventPayload.ChangeKind.ADDED;
                        case MODIFIED -> AgentEventPayload.ChangeKind.MODIFIED;
                        case DELETED -> AgentEventPayload.ChangeKind.DELETED;
                        case RENAMED -> AgentEventPayload.ChangeKind.RENAMED;
                    }, change.diff()));
            case AgentEvent.ToolCall call -> logged(call.source(), Optional.of(call.id()), false, new AgentEventPayload.ToolActivity(
                    call.tool(), state(call.activity()), call.summary().orElse(""), Optional.empty(), call.description()));
            case AgentEvent.UsageUpdate update -> logged(update.source(), Optional.empty(), false, new AgentEventPayload.UsageUpdated(
                    AgentEventPayload.UsageSemantics.CUMULATIVE_FOR_INVOCATION, update.usage().inputTokens(), update.usage().cachedInputTokens(),
                    update.usage().outputTokens(), update.usage().cost()));
            case AgentEvent.Notice notice -> logged(notice.source(), Optional.empty(), false, switch (notice.kind()) {
                case RETRYING -> new AgentEventPayload.Lifecycle(AgentEventPayload.LifecyclePhase.RETRYING, notice.text());
                case RATE_LIMITED -> new AgentEventPayload.Lifecycle(AgentEventPayload.LifecyclePhase.RATE_LIMITED, notice.text());
                // The task view shows a compaction as a step, and the metrics count it by this name.
                case CONTEXT_COMPACTED -> new AgentEventPayload.ToolActivity(
                        AgentEventPayload.CONTEXT_COMPACTION, AgentEventPayload.ActivityState.COMPLETED, notice.text(), Optional.empty(), Optional.empty());
            });
            case AgentEvent.Subagent subagent -> logged(subagent.source(), Optional.empty(), false, new AgentEventPayload.Lifecycle(switch (subagent.activity()) {
                case STARTED, PROGRESS -> AgentEventPayload.LifecyclePhase.AGENT_STARTED;
                case COMPLETED -> AgentEventPayload.LifecyclePhase.AGENT_COMPLETED;
                case FAILED -> AgentEventPayload.LifecyclePhase.AGENT_FAILED;
                case STOPPED -> AgentEventPayload.LifecyclePhase.AGENT_STOPPED;
            }, subagent.source().name().orElse("Subagent")));
            case AgentEvent.Replay replay -> logged(replay.source(), Optional.empty(), false, new AgentEventPayload.Lifecycle(
                    replay.activity() == AgentEvent.Activity.STARTED ? AgentEventPayload.LifecyclePhase.BACKFILL_STARTED : AgentEventPayload.LifecyclePhase.BACKFILL_COMPLETED,
                    "Recovering this agent's activity from its history"));
            case AgentEvent.Error error -> logged(error.source(), Optional.empty(), false, new AgentEventPayload.Error(PROVIDER_ERROR, error.message(), error.retryable()));
        };
    }

    /** A progress report carries what the command printed since the last one; any other report, its whole output. */
    private AgentEventPayload.CommandActivity command(AgentEvent.Command command)
    {
        String output = command.output();
        int before = printed.getOrDefault(command.id(), 0);
        String piece = command.activity() == AgentEvent.Activity.PROGRESS ? output.substring(Math.min(before, output.length())) : output;
        printed.put(command.id(), output.length());
        OptionalInt exitCode = command.exitCode();
        List<String> argv = command.command().isBlank() ? ImmutableList.of() : ImmutableList.of(command.command());
        return new AgentEventPayload.CommandActivity(
                state(command.activity()),
                argv,
                Optional.of(piece).filter(text -> !text.isBlank()),
                exitCode.isPresent() ? Optional.of(exitCode.getAsInt()) : Optional.empty(),
                command.outputTruncated(),
                command.workingDirectory().map(Object::toString),
                command.duration().map(Duration::toMillis),
                command.actions().stream()
                        .map(action -> new AgentEventPayload.CommandAction(switch (action.kind()) {
                            case READ -> AgentEventPayload.CommandActionKind.READ;
                            case LIST_FILES -> AgentEventPayload.CommandActionKind.LIST_FILES;
                            case SEARCH -> AgentEventPayload.CommandActionKind.SEARCH;
                            case OTHER -> AgentEventPayload.CommandActionKind.OTHER;
                        }, action.name(), action.path().map(Object::toString), action.query()))
                        .collect(toImmutableList()),
                command.background(),
                command.description());
    }

    /** Where the log shows something an agent did or asked, such as a question, from. */
    public static AgentEventSource source(Source source)
    {
        return source(source, Optional.empty(), false);
    }

    private static Optional<CanonicalEvent> logged(Source source, Optional<String> item, boolean whole, AgentEventPayload payload)
    {
        return Optional.of(new CanonicalEvent(source(source, item, whole), payload));
    }

    private static AgentEventSource source(Source source, Optional<String> item, boolean whole)
    {
        Optional<String> parent = source.isRoot() ? Optional.empty() : source.parentId().or(() -> Optional.of(ROOT_AGENT));
        return new AgentEventSource(source.agentId(), parent, source.name(), Optional.empty(), item, whole ? item : Optional.empty());
    }

    private static AgentEventPayload.MessageKind kind(AgentEvent.MessageKind kind)
    {
        return switch (kind) {
            case ANSWER -> AgentEventPayload.MessageKind.ANSWER;
            case COMMENTARY -> AgentEventPayload.MessageKind.COMMENTARY;
            case REASONING_SUMMARY -> AgentEventPayload.MessageKind.REASONING_SUMMARY;
            case PLAN -> AgentEventPayload.MessageKind.PLAN_TEXT;
            case PROMPT -> AgentEventPayload.MessageKind.PROMPT;
        };
    }

    private static AgentEventPayload.ActivityState state(AgentEvent.Activity activity)
    {
        return switch (activity) {
            case STARTED -> AgentEventPayload.ActivityState.STARTED;
            case PROGRESS -> AgentEventPayload.ActivityState.PROGRESS;
            case COMPLETED -> AgentEventPayload.ActivityState.COMPLETED;
            case FAILED -> AgentEventPayload.ActivityState.FAILED;
            // ponytail: a stopped task's row shows as ended, not failed; its subagent's own lifecycle carries the stop.
            case STOPPED -> AgentEventPayload.ActivityState.COMPLETED;
        };
    }

    public record CanonicalEvent(AgentEventSource source, AgentEventPayload payload)
    {
        public CanonicalEvent
        {
            requireNonNull(source, "source is null");
            requireNonNull(payload, "payload is null");
        }
    }
}
