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
package io.github.shiftinglabs.shifting.app.agent;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.agent.core.AgentEventEnvelope;
import io.github.shiftinglabs.shifting.agent.core.AgentEventPayload;
import io.github.shiftinglabs.shifting.agent.core.AgentEventPayload.MessageKind;
import io.github.shiftinglabs.shifting.agent.core.AgentEventPayload.MessagePhase;
import io.github.shiftinglabs.shifting.agent.core.AgentEventSource;
import io.github.shiftinglabs.shifting.agent.core.AgentMetrics;
import io.github.shiftinglabs.shifting.agent.core.AgentStorageException;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskDefaults;
import io.github.shiftinglabs.shifting.agent.core.AgentTurn;
import io.github.shiftinglabs.shifting.agent.core.AgentTurnSettings;
import io.github.shiftinglabs.shifting.agent.core.CleanupState;
import io.github.shiftinglabs.shifting.agent.core.EventId;
import io.github.shiftinglabs.shifting.agent.core.RepositoryIdentity;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TaskSummary;
import io.github.shiftinglabs.shifting.agent.core.TurnId;
import io.github.shiftinglabs.shifting.agent.core.store.AgentApprovalStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTurnStore;
import io.github.shiftinglabs.shifting.agent.core.store.TaskLogStore;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.AgentPermissionPolicy;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;

import static io.github.shiftinglabs.shifting.agent.core.AgentTaskFixtures.created;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TestTaskActivityReader
{
    private static final Instant NOW = Instant.parse("2026-09-27T10:00:00Z");

    private final TaskLogStore logs = mock(TaskLogStore.class);
    private final AgentApprovalStore approvals = mock(AgentApprovalStore.class);
    private final AgentTurnStore turns = mock(AgentTurnStore.class);
    private final TaskActivityReader reader = new TaskActivityReader(logs, approvals, turns);

    @Test
    void quotesTheNewestRootMessageButNeverASubagentsOrAPartialOne()
    {
        TurnId turn = TurnId.random();
        AgentEventPayload finalAnswer = new AgentEventPayload.AssistantMessage(MessageKind.ANSWER, MessagePhase.FINAL, "  Fixed the checkpoint.  ");
        AgentEventEnvelope answer = event(turn, AgentEventSource.root(), finalAnswer);
        assertThat(TaskActivityReader.rootMessage(answer)).isTrue();
        assertThat(TaskActivityReader.rootMessage(event(turn, AgentEventSource.root(),
                new AgentEventPayload.AssistantMessage(MessageKind.ANSWER, MessagePhase.PARTIAL, "Fixed the")))).isFalse();
        assertThat(TaskActivityReader.rootMessage(event(turn, AgentEventSource.root(),
                new AgentEventPayload.AssistantMessage(MessageKind.REASONING_SUMMARY, MessagePhase.FINAL, "Thinking")))).isFalse();
        assertThat(TaskActivityReader.rootMessage(event(turn,
                new AgentEventSource(Optional.of("child"), Optional.of("root"), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty()),
                new AgentEventPayload.AssistantMessage(MessageKind.ANSWER, MessagePhase.FINAL, "A subagent's answer")))).isFalse();

        AgentTask task = task();
        when(logs.findLatest(eq(task.id()), any(), anyInt())).thenReturn(Optional.of(answer));
        when(approvals.listPending()).thenReturn(ImmutableList.of());

        TaskActivity activity = reader.read(ImmutableList.of(task)).get(task.id());
        assertThat(activity.lastMessage()).contains(new TaskMessage(TaskMessage.Author.AGENT, "Fixed the checkpoint.", NOW, Optional.of(turn)));
        assertThat(activity.pendingApproval()).isEmpty();
        assertThat(activity.latestTurn()).isEmpty();
    }

    @Test
    void loadsOnlyTheLatestTurnsInOneBatchIncludingTasksWithoutHistory()
    {
        AgentTask first = task();
        AgentTask second = task();
        AgentTask empty = task();
        AgentTurnSettings settings = new AgentTurnSettings(Optional.empty(), Optional.empty(), AgentPermissionPolicy.AUTO, Duration.ZERO,
                ImmutableList.of(), Optional.empty(), Optional.empty());
        AgentTurn firstTurn = AgentTurn.accepted(TurnId.random(), first.id(), "first", settings, NOW);
        AgentTurn secondTurn = AgentTurn.accepted(TurnId.random(), second.id(), "second", settings, NOW.plusSeconds(1));
        when(turns.findLatest(ImmutableSet.of(first.id(), second.id(), empty.id()))).thenReturn(ImmutableMap.of(first.id(), firstTurn, second.id(), secondTurn));

        Map<TaskId, TaskActivity> activity = reader.read(ImmutableList.of(first, second, empty));

        assertThat(activity.get(first.id()).latestTurn()).contains(firstTurn);
        assertThat(activity.get(second.id()).latestTurn()).contains(secondTurn);
        assertThat(activity.get(empty.id()).latestTurn()).isEmpty();
        verify(turns).findLatest(ImmutableSet.of(first.id(), second.id(), empty.id()));
        verify(turns, never()).list(any());
    }

    @Test
    void quotesTheKeptFinalAnswerOnceRetentionRemovedTheTranscript()
    {
        AgentTask deleted = task()
                .complete(new TaskSummary("All green.", Optional.empty(), AgentMetrics.empty(), Optional.empty(), ImmutableList.of()), NOW, NOW.plusSeconds(60))
                .withCleanupState(CleanupState.DELETED, Optional.empty(), NOW.plusSeconds(120));
        AgentTask unreadable = task();
        when(logs.findLatest(eq(unreadable.id()), any(), anyInt())).thenThrow(new AgentStorageException("Task resources are missing"));
        when(approvals.listPending()).thenReturn(ImmutableList.of());

        Map<TaskId, TaskActivity> activity = reader.read(ImmutableList.of(deleted, unreadable));

        assertThat(activity.get(deleted.id()).lastMessage()).contains(new TaskMessage(TaskMessage.Author.AGENT, "All green.", NOW, Optional.empty()));
        assertThat(activity.get(unreadable.id()).lastMessage()).isEmpty();
        verify(logs, never()).findLatest(eq(deleted.id()), any(), anyInt());
    }

    private static AgentTask task()
    {
        return created(TaskId.random(), Optional.of("workspace"), true, "Fix the checkpoint", new AgentLaneId("codex"),
                new RepositoryIdentity("owner", "repository"), Path.of("/tmp/activity-worktree"), AgentTaskDefaults.forPermission(AgentPermissionPolicy.AUTO), NOW);
    }

    private static AgentEventEnvelope event(TurnId turn, AgentEventSource source, AgentEventPayload payload)
    {
        return new AgentEventEnvelope(AgentEventEnvelope.CURRENT_SCHEMA_VERSION, EventId.random(), 1, TaskId.random(), Optional.of(turn), source, NOW, payload);
    }
}
