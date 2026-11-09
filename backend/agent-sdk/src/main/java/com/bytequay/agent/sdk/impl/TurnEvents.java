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
package com.bytequay.agent.sdk.impl;

import com.bytequay.agent.AgentEvent;
import com.bytequay.agent.Source;
import com.bytequay.agent.Usage;
import com.bytequay.agent.spi.ProviderAgentEvent;
import com.bytequay.agent.spi.ProviderAgentEventSource;
import com.bytequay.agent.spi.ProviderUsageSample;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;

import static com.google.common.collect.ImmutableList.toImmutableList;

/** Turns one turn's driver events into API events, keeping what the API reports as totals: command output so far and tokens used. */
final class TurnEvents
{
    /** Keeps a command's reported output bounded however much it prints. */
    private static final int MAX_OUTPUT_CHARACTERS = 1024 * 1024;

    private final Map<String, String> commands = new HashMap<>();
    private final Map<String, StringBuilder> outputs = new HashMap<>();
    private final Map<Source, Usage> usage = new HashMap<>();

    Optional<AgentEvent> map(ProviderAgentEvent event)
    {
        Source source = source(event.source());
        return switch (event) {
            case ProviderAgentEvent.Message message -> messageKind(message.messageKind()).map(kind -> message.phase() == ProviderAgentEvent.MessagePhase.PARTIAL
                    ? new AgentEvent.MessageDelta(source, id(event), kind, message.text())
                    : new AgentEvent.Message(source, id(event), kind, message.text()));
            case ProviderAgentEvent.Plan plan -> Optional.of(new AgentEvent.Plan(source, plan.items().stream()
                    .map(item -> new AgentEvent.Step(item.text(), switch (item.state()) {
                        case PENDING -> AgentEvent.StepStatus.PENDING;
                        case IN_PROGRESS -> AgentEvent.StepStatus.IN_PROGRESS;
                        case COMPLETED -> AgentEvent.StepStatus.COMPLETED;
                    }))
                    .collect(toImmutableList())));
            case ProviderAgentEvent.Tool tool -> Optional.of(tool.name().equals(ProviderAgentEvent.Tool.CONTEXT_COMPACTION)
                    ? new AgentEvent.Notice(source, tool.summary().isBlank() ? tool.name() : tool.summary())
                    : new AgentEvent.ToolCall(source, id(event), tool.name(), activity(tool.state())));
            case ProviderAgentEvent.Command command -> Optional.of(command(source, id(event), command));
            case ProviderAgentEvent.FileChange change -> Optional.of(new AgentEvent.FileChange(source, id(event), Path.of(change.relativePath()), switch (change.change()) {
                case ADDED -> AgentEvent.Change.ADDED;
                case MODIFIED -> AgentEvent.Change.MODIFIED;
                case DELETED -> AgentEvent.Change.DELETED;
                case RENAMED -> AgentEvent.Change.RENAMED;
            }, change.diff()));
            case ProviderAgentEvent.Usage sample -> usage(source, sample.sample()).map(total -> new AgentEvent.UsageUpdate(source, total));
            case ProviderAgentEvent.Lifecycle lifecycle -> switch (lifecycle.phase()) {
                case RETRYING, RATE_LIMITED -> Optional.<AgentEvent>of(new AgentEvent.Notice(source, lifecycle.message()));
                default -> Optional.empty();
            };
            case ProviderAgentEvent.Error error -> Optional.of(new AgentEvent.Error(source, error.message(), error.retryable()));
        };
    }

    /** The root agent's tokens for the whole turn. */
    Usage rootUsage()
    {
        return usage.getOrDefault(Source.root(), Usage.NONE);
    }

    private AgentEvent command(Source source, String id, ProviderAgentEvent.Command command)
    {
        if (!command.argv().isEmpty()) {
            commands.put(id, String.join(" ", command.argv()));
        }
        StringBuilder output = outputs.computeIfAbsent(id, _ -> new StringBuilder());
        command.output().ifPresent(text -> {
            // A finished command reports its whole output; progress reports carry the next piece.
            if (command.state() != ProviderAgentEvent.ActivityState.PROGRESS) {
                output.setLength(0);
            }
            output.append(text, 0, Math.min(text.length(), Math.max(0, MAX_OUTPUT_CHARACTERS - output.length())));
        });
        return new AgentEvent.Command(source, id, commands.getOrDefault(id, ""), activity(command.state()), output.toString(),
                command.exitCode().map(OptionalInt::of).orElse(OptionalInt.empty()));
    }

    private Optional<Usage> usage(Source source, ProviderUsageSample sample)
    {
        Usage reported = new Usage(sample.inputTokens(), sample.cachedInputTokens(), sample.outputTokens());
        Usage before = usage.getOrDefault(source, Usage.NONE);
        Usage total = switch (sample.semantics()) {
            case CUMULATIVE_FOR_INVOCATION -> reported;
            case DELTA, FINAL_FOR_INVOCATION, FINAL_WITH_SESSION_COST -> new Usage(
                    before.inputTokens() + reported.inputTokens(),
                    before.cachedInputTokens() + reported.cachedInputTokens(),
                    before.outputTokens() + reported.outputTokens());
            // ponytail: no driver reports session-wide totals; one that does needs the session's count before this turn.
            case CUMULATIVE -> before;
        };
        usage.put(source, total);
        return Optional.of(total).filter(value -> !value.equals(before));
    }

    private static Optional<AgentEvent.MessageKind> messageKind(ProviderAgentEvent.MessageKind kind)
    {
        return switch (kind) {
            case ANSWER -> Optional.of(AgentEvent.MessageKind.ANSWER);
            case COMMENTARY -> Optional.of(AgentEvent.MessageKind.COMMENTARY);
            case REASONING_SUMMARY -> Optional.of(AgentEvent.MessageKind.REASONING_SUMMARY);
            // A plan arrives whole as its own event, and the prompt is the caller's own input.
            case PLAN_TEXT, PROMPT -> Optional.empty();
        };
    }

    private static AgentEvent.Activity activity(ProviderAgentEvent.ActivityState state)
    {
        return switch (state) {
            case STARTED -> AgentEvent.Activity.STARTED;
            case PROGRESS -> AgentEvent.Activity.PROGRESS;
            case COMPLETED -> AgentEvent.Activity.COMPLETED;
            case FAILED -> AgentEvent.Activity.FAILED;
        };
    }

    static Source source(ProviderAgentEventSource source)
    {
        if (source.parentProviderThreadId().isEmpty()) {
            return Source.root();
        }
        return new Source(source.providerThreadId(), source.parentProviderThreadId(), source.logicalAgentPath());
    }

    private static String id(ProviderAgentEvent event)
    {
        return event.source().providerItemId().or(event::providerEventId).orElseGet(() -> UUID.randomUUID().toString());
    }
}
