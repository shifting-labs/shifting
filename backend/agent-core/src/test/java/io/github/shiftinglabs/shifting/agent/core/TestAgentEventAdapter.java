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
import io.github.shiftinglabs.codej.Usage;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.Optional;
import java.util.OptionalInt;

import static org.assertj.core.api.Assertions.assertThat;

class TestAgentEventAdapter
{
    private static final Source CHILD = new Source(Optional.of("child-1"), Optional.empty(), Optional.of("/root/explorer"));

    @Test
    void logsACommandsOutputInThePiecesItPrinted()
    {
        AgentEventAdapter adapter = new AgentEventAdapter();
        assertThat(output(adapter.adapt(command(AgentEvent.Activity.STARTED, "", OptionalInt.empty())).orElseThrow())).isEmpty();
        assertThat(output(adapter.adapt(command(AgentEvent.Activity.PROGRESS, "a\n", OptionalInt.empty())).orElseThrow())).contains("a\n");
        assertThat(output(adapter.adapt(command(AgentEvent.Activity.PROGRESS, "a\nb\n", OptionalInt.empty())).orElseThrow())).contains("b\n");
        AgentEventAdapter.CanonicalEvent finished = adapter.adapt(command(AgentEvent.Activity.COMPLETED, "a\nb\n", OptionalInt.of(0))).orElseThrow();
        assertThat(finished.payload()).isEqualTo(new AgentEventPayload.CommandActivity(AgentEventPayload.ActivityState.COMPLETED, ImmutableList.of("mvn -q test"),
                Optional.of("a\nb\n"), Optional.of(0), false, Optional.of("backend"), Optional.of(1500L),
                ImmutableList.of(new AgentEventPayload.CommandAction(AgentEventPayload.CommandActionKind.SEARCH, Optional.empty(), Optional.of("src"), Optional.of("TODO"))),
                false, Optional.of("Run the tests")));
        assertThat(finished.source().providerItemId()).contains("cmd-1");
    }

    @Test
    void everyProviderValueHasALogValueOfTheSameName()
    {
        Arrays.stream(AgentEvent.StepStatus.values()).forEach(value -> AgentEventPayload.PlanItemState.valueOf(value.name()));
        Arrays.stream(AgentEvent.Change.values()).forEach(value -> AgentEventPayload.ChangeKind.valueOf(value.name()));
        Arrays.stream(AgentEvent.ActionKind.values()).forEach(value -> AgentEventPayload.CommandActionKind.valueOf(value.name()));
    }

    @Test
    void marksAWholeMessageAndASubagentsSource()
    {
        AgentEventAdapter adapter = new AgentEventAdapter();
        AgentEventAdapter.CanonicalEvent piece = adapter.adapt(new AgentEvent.MessageDelta(Source.root(), "msg-1", AgentEvent.MessageKind.ANSWER, "Hel")).orElseThrow();
        assertThat(piece.payload()).isEqualTo(new AgentEventPayload.AssistantMessage(AgentEventPayload.MessageKind.ANSWER, AgentEventPayload.MessagePhase.PARTIAL, "Hel"));
        assertThat(piece.source().providerEventId()).isEmpty();
        // The task view keeps a message's text once an event names it whole, and drops the pieces before it.
        AgentEventAdapter.CanonicalEvent whole = adapter.adapt(new AgentEvent.Message(CHILD, "msg-2", AgentEvent.MessageKind.PLAN, "1. Read")).orElseThrow();
        assertThat(whole.payload()).isEqualTo(new AgentEventPayload.AssistantMessage(AgentEventPayload.MessageKind.PLAN_TEXT, AgentEventPayload.MessagePhase.FINAL, "1. Read"));
        assertThat(whole.source()).isEqualTo(new AgentEventSource(Optional.of("child-1"), Optional.of(AgentEventAdapter.ROOT_AGENT), Optional.of("/root/explorer"),
                Optional.empty(), Optional.of("msg-2"), Optional.of("msg-2")));
        assertThat(adapter.adapt(new AgentEvent.Subagent(CHILD, AgentEvent.Activity.STARTED)).orElseThrow().payload())
                .isEqualTo(new AgentEventPayload.Lifecycle(AgentEventPayload.LifecyclePhase.AGENT_STARTED, "/root/explorer"));
    }

    @Test
    void logsAStoppedSubagentAsStoppedAndItsTaskAsEnded()
    {
        AgentEventAdapter adapter = new AgentEventAdapter();
        assertThat(adapter.adapt(new AgentEvent.Subagent(CHILD, AgentEvent.Activity.STOPPED)).orElseThrow().payload())
                .isEqualTo(new AgentEventPayload.Lifecycle(AgentEventPayload.LifecyclePhase.AGENT_STOPPED, "/root/explorer"));
        assertThat(adapter.adapt(new AgentEvent.ToolCall(CHILD, "task-1", "Task", AgentEvent.Activity.STOPPED, Optional.of("Inspect files"), Optional.empty(),
                Optional.empty())).orElseThrow().payload())
                .isEqualTo(new AgentEventPayload.ToolActivity("Task", AgentEventPayload.ActivityState.COMPLETED, "Inspect files", Optional.empty(), Optional.empty()));
    }

    @Test
    void logsNoticesAsTheTaskViewShowsThem()
    {
        AgentEventAdapter adapter = new AgentEventAdapter();
        // Shifting logs a turn's start itself.
        assertThat(adapter.adapt(new AgentEvent.Started(Source.root()))).isEmpty();
        assertThat(adapter.adapt(new AgentEvent.Notice(Source.root(), AgentEvent.NoticeKind.CONTEXT_COMPACTED, "Compacted")).orElseThrow().payload())
                .isEqualTo(new AgentEventPayload.ToolActivity(AgentEventPayload.CONTEXT_COMPACTION, AgentEventPayload.ActivityState.COMPLETED, "Compacted", Optional.empty(),
                        Optional.empty()));
        assertThat(adapter.adapt(new AgentEvent.Notice(Source.root(), AgentEvent.NoticeKind.RETRYING, "Retrying")).orElseThrow().payload())
                .isEqualTo(new AgentEventPayload.Lifecycle(AgentEventPayload.LifecyclePhase.RETRYING, "Retrying"));
        assertThat(adapter.adapt(new AgentEvent.UsageUpdate(Source.root(), new Usage(10, 4, 2, Optional.of(new BigDecimal("0.30"))))).orElseThrow().payload())
                .isEqualTo(new AgentEventPayload.UsageUpdated(AgentEventPayload.UsageSemantics.CUMULATIVE_FOR_INVOCATION, 10, 4, 2, Optional.of(new BigDecimal("0.30"))));
    }

    private static AgentEvent.Command command(AgentEvent.Activity activity, String output, OptionalInt exitCode)
    {
        return new AgentEvent.Command(Source.root(), "cmd-1", "mvn -q test", activity, output, false, exitCode, Optional.of(Path.of("backend")),
                ImmutableList.of(new AgentEvent.Action(AgentEvent.ActionKind.SEARCH, Optional.empty(), Optional.of(Path.of("src")), Optional.of("TODO"))),
                Optional.of("Run the tests"), false, activity == AgentEvent.Activity.COMPLETED ? Optional.of(Duration.ofMillis(1500)) : Optional.empty());
    }

    private static Optional<String> output(AgentEventAdapter.CanonicalEvent event)
    {
        return ((AgentEventPayload.CommandActivity) event.payload()).output();
    }
}
