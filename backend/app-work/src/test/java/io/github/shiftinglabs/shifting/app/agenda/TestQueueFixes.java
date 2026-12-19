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
package io.github.shiftinglabs.shifting.app.agenda;

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTurn;
import io.github.shiftinglabs.shifting.agent.core.AgentTurnService;
import io.github.shiftinglabs.shifting.agent.core.StartAgentTurnCommand;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TurnId;
import io.github.shiftinglabs.shifting.agent.core.TurnState;
import io.github.shiftinglabs.shifting.app.agent.PullRequestTaskService;
import io.github.shiftinglabs.shifting.core.domain.AgendaItem;
import io.github.shiftinglabs.shifting.core.domain.AgendaTarget;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockMakers;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class TestQueueFixes
{
    private static final Instant NOW = Instant.parse("2026-11-24T10:00:00Z");
    private static final String REF = "pr:owner/gateway#612";

    @Test
    void sendsTheChangesAskedForToThePullRequestsTaskOnceADay()
    {
        AgendaService agenda = mock(AgendaService.class);
        when(agenda.yours(REF)).thenReturn(Optional.of(new AgendaService.Yours(own(AgendaItem.Action.REPLY), ImmutableList.of())));
        when(agenda.yours("pr:owner/repo#34")).thenReturn(Optional.empty());
        PullRequestTaskService tasks = mock(PullRequestTaskService.class);
        AgentTask task = mock(AgentTask.class, withSettings().mockMaker(MockMakers.INLINE));
        TaskId taskId = new TaskId(UUID.randomUUID());
        when(task.id()).thenReturn(taskId);
        when(task.version()).thenReturn(3L);
        when(task.worktreeMutationClaim()).thenReturn(Optional.empty());
        when(tasks.assign("ws2", "owner/gateway", 612)).thenReturn(task);
        AgentTurnService turns = mock(AgentTurnService.class);
        AgentTurn turn = mock(AgentTurn.class, withSettings().mockMaker(MockMakers.INLINE));
        when(turn.id()).thenReturn(new TurnId(UUID.randomUUID()));
        when(turns.start(any(StartAgentTurnCommand.class))).thenReturn(turn);
        QueueFixes fixes = new QueueFixes(agenda, tasks, turns, Clock.fixed(NOW, ZoneId.systemDefault()));

        fixes.fix(REF, Optional.empty(), Optional.empty());

        ArgumentCaptor<StartAgentTurnCommand> started = ArgumentCaptor.forClass(StartAgentTurnCommand.class);
        verify(turns).start(started.capture());
        assertThat(started.getValue().taskId()).isEqualTo(taskId);
        assertThat(started.getValue().message()).startsWith("Address the newest review of this pull request").doesNotContain("The user adds");
        assertThat(started.getValue().idempotencyKey()).isEqualTo("agenda-fix:" + LocalDate.ofInstant(NOW, ZoneId.systemDefault()) + ":" + REF + "@" + NOW.getEpochSecond());

        // A second click finds the turn the first one began and sends nothing again.
        when(turn.state()).thenReturn(TurnState.RUNNING);
        when(turns.findTurnByIdempotencyKey(taskId, started.getValue().idempotencyKey())).thenReturn(Optional.of(turn));
        fixes.fix(REF, Optional.empty(), Optional.empty());
        verify(turns, times(1)).start(any(StartAgentTurnCommand.class));

        // Once that turn ended and the review still waits, a click asks again.
        when(turn.state()).thenReturn(TurnState.COMPLETED);
        fixes.fix(REF, Optional.empty(), Optional.empty());
        verify(turns, times(2)).start(any(StartAgentTurnCommand.class));

        // Someone else's change in the queue is not the user's to fix.
        assertThatThrownBy(() -> fixes.fix("pr:owner/repo#34", Optional.empty(), Optional.empty())).isInstanceOf(IllegalArgumentException.class);
        verify(tasks, never()).assign("ws1", "owner/repo", 34);
    }

    @Test
    void theUsersWordsFollowWhatTheTaskIsAskedToFix()
    {
        AgendaService agenda = mock(AgendaService.class);
        when(agenda.yours(REF)).thenReturn(Optional.of(new AgendaService.Yours(own(AgendaItem.Action.RERUN), ImmutableList.of())));
        PullRequestTaskService tasks = mock(PullRequestTaskService.class);
        AgentTask task = mock(AgentTask.class, withSettings().mockMaker(MockMakers.INLINE));
        when(task.id()).thenReturn(new TaskId(UUID.randomUUID()));
        when(task.worktreeMutationClaim()).thenReturn(Optional.empty());
        when(tasks.assign("ws2", "owner/gateway", 612)).thenReturn(task);
        AgentTurnService turns = mock(AgentTurnService.class);
        AgentTurn turn = mock(AgentTurn.class, withSettings().mockMaker(MockMakers.INLINE));
        when(turn.id()).thenReturn(new TurnId(UUID.randomUUID()));
        when(turns.start(any(StartAgentTurnCommand.class))).thenReturn(turn);

        new QueueFixes(agenda, tasks, turns, Clock.fixed(NOW, ZoneId.systemDefault())).fix(REF, Optional.of("  The linux build only; macOS is a known flake. "),
                Optional.of("Your question “Keep the old flag?” is still open."));

        ArgumentCaptor<StartAgentTurnCommand> started = ArgumentCaptor.forClass(StartAgentTurnCommand.class);
        verify(turns).start(started.capture());
        assertThat(started.getValue().message()).startsWith("The checks failed on this pull request's last push.")
                .endsWith("push.\n\nYour question “Keep the old flag?” is still open.\n\nThe user adds: The linux build only; macOS is a known flake.");
    }

    @Test
    void namesTheFixByTheStepThePullRequestWaitsOn()
    {
        assertThat(QueueFixes.words(AgendaItem.Action.RERUN)).hasValueSatisfying(words -> assertThat(words).startsWith("The checks failed"));
        assertThat(QueueFixes.words(AgendaItem.Action.OPEN)).hasValueSatisfying(words -> assertThat(words).contains("conflicts with its base branch"));
        // A merge or a draft to mark ready is the user's own click, not a task's.
        assertThat(QueueFixes.words(AgendaItem.Action.MERGE)).isEmpty();
        assertThat(QueueFixes.words(AgendaItem.Action.MARK_READY)).isEmpty();
    }

    @Test
    void oneFixCarriesEverythingThePullRequestNeeds()
    {
        assertThat(QueueFixes.words(AgendaItem.Action.REPLY, ImmutableList.of(AgendaItem.Action.RERUN, AgendaItem.Action.OPEN))).hasValueSatisfying(words -> assertThat(words)
                .startsWith("Address the newest review of this pull request")
                .endsWith("""
                        Before you push, also:
                        - The checks failed on the last push. Find out why and fix the cause.
                        - It conflicts with its base branch. Rebase it onto the base branch and resolve the conflicts."""));
        assertThat(QueueFixes.words(AgendaItem.Action.REPLY, ImmutableList.of())).isEqualTo(QueueFixes.words(AgendaItem.Action.REPLY));
        assertThat(QueueFixes.words(AgendaItem.Action.MERGE, ImmutableList.of(AgendaItem.Action.OPEN))).isEmpty();
    }

    /** The user's own pull request #612 in the queue, waiting on this step. */
    private static AgendaItem own(AgendaItem.Action action)
    {
        return new AgendaItem(REF, AgendaItem.Reason.ASKED, action, "Route reads by client tags", "sam requested changes", Optional.of(NOW), Optional.of("ws2"),
                AgendaTarget.pull(612, "owner/gateway", 612, Optional.of("ws2")), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(),
                Optional.empty());
    }
}
