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
package io.github.shiftinglabs.shifting.app.home;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TaskState;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.app.home.DecisionHistory.Entry;
import io.github.shiftinglabs.shifting.core.domain.DecisionEvent;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.store.DecisionEventStore;
import io.github.shiftinglabs.shifting.core.store.PullRequestStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import org.junit.jupiter.api.Test;
import org.mockito.MockMakers;

import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class TestDecisionTimelines
{
    private static final Instant NOW = Instant.EPOCH;
    private static final Optional<String> WORKSPACE = Optional.of("workspace");
    private static final String PULL = "pr:workspace:owner/repo#42";
    private static final String ACCOUNT_PULL = "pr:account-3-17:owner/repo#42";

    private final DecisionEventStore events = mock(DecisionEventStore.class);
    private final DecisionHistory history = mock(DecisionHistory.class);
    private final AgentTaskStore tasks = mock(AgentTaskStore.class);
    private final WorkspaceStore workspaces = mock(WorkspaceStore.class);
    private final PullRequestStore pulls = mock(PullRequestStore.class);
    private final DecisionTimelines timelines = new DecisionTimelines(events, history, tasks, workspaces, pulls);

    @Test
    void thePullRequestOutlivesItsTaskAndUsesOnlyItsOwnCachedRow()
    {
        DecisionEvent review = new DecisionEvent(PULL, WORKSPACE, Optional.of(TaskId.random().toString()), Optional.of("review"), "verdict", "Title", "Reviewed", "Ready", NOW);
        DecisionEvent account = new DecisionEvent(ACCOUNT_PULL, Optional.empty(), Optional.empty(), Optional.empty(), "comment", "Title", "Comment", "Ready?", NOW);
        timelines.record(ImmutableList.of(review, account));
        verify(events).save(ImmutableList.of(review, account));
        when(events.latest()).thenReturn(ImmutableList.of(review, account));
        when(workspaces.findHostingRepositoryId("workspace")).thenReturn(Optional.of(8L));
        PullRequest watched = openPull();
        PullRequest discovered = openPull();
        when(pulls.findByHostingRepository(8L, ImmutableSet.of(42))).thenReturn(ImmutableMap.of(42, watched));
        when(pulls.findById(17L)).thenReturn(Optional.of(discovered));

        assertThat(timelines.open()).containsExactly(review, account);
        when(watched.state()).thenReturn("closed");
        assertThat(timelines.open()).containsExactly(account);
        when(discovered.state()).thenReturn("MERGED");
        assertThat(timelines.open()).isEmpty();
        verifyNoInteractions(history);
    }

    @Test
    void missingOrMismatchedRowsDoNotOpenUnrelatedTimelines()
    {
        DecisionEvent account = new DecisionEvent(ACCOUNT_PULL, Optional.empty(), Optional.empty(), Optional.empty(), "comment", "Title", "Comment", "Ready?", NOW);
        when(events.latest()).thenReturn(ImmutableList.of(account));
        assertThat(timelines.open()).isEmpty();

        PullRequest row = openPull();
        when(pulls.findById(17L)).thenReturn(Optional.of(row));
        when(row.number()).thenReturn(7);
        assertThat(timelines.open()).isEmpty();
        when(row.number()).thenReturn(42);
        when(row.repo()).thenReturn("other/repo");
        assertThat(timelines.open()).isEmpty();
    }

    @Test
    void aStandaloneTaskKeepsItsCardBetweenTurnsWhileOpenInItsWorkspace()
    {
        TaskId id = TaskId.random();
        DecisionEvent result = new DecisionEvent("task:" + id, WORKSPACE, Optional.of(id.toString()), Optional.empty(), "result", "Task", "Finished turn", "Done", NOW);
        timelines.record(ImmutableList.of(result));
        verify(events).save(ImmutableList.of(result));
        when(events.latest()).thenReturn(ImmutableList.of(result));
        AgentTask task = mock(AgentTask.class, withSettings().mockMaker(MockMakers.INLINE));
        when(tasks.listLive()).thenReturn(ImmutableList.of(task));
        when(task.id()).thenReturn(id);
        when(task.state()).thenReturn(TaskState.OPEN);
        when(task.workspaceId()).thenReturn(WORKSPACE);
        when(task.archivedAt()).thenReturn(Optional.empty());
        assertThat(timelines.open()).containsExactly(result);

        when(task.workspaceId()).thenReturn(Optional.of("other"));
        assertThat(timelines.open()).isEmpty();
        when(task.workspaceId()).thenReturn(WORKSPACE);
        when(task.archivedAt()).thenReturn(Optional.of(NOW));
        assertThat(timelines.open()).isEmpty();
        when(task.archivedAt()).thenReturn(Optional.empty());
        when(task.state()).thenReturn(TaskState.COMPLETED);
        assertThat(timelines.open()).isEmpty();
    }

    @Test
    void anEarlierTaskOpensTheWholePullWithTheFullAnswerInPlaceOfItsNotice()
    {
        String dev = TaskId.random().toString();
        String reviewer = TaskId.random().toString();
        DecisionEvent comment = new DecisionEvent(PULL, WORKSPACE, Optional.empty(), Optional.empty(), "comment", "Title", "Comment", "Another case?", NOW.plusSeconds(3));
        DecisionEvent result = new DecisionEvent(PULL, WORKSPACE, Optional.of(dev), Optional.empty(), "finished:dev", "Title", "Finished turn", "Done", NOW.plusSeconds(1));
        DecisionEvent review = new DecisionEvent(PULL, WORKSPACE, Optional.of(reviewer), Optional.of("review"), "verdict", "Title", "Review", "One finding", NOW);
        when(events.history("task:" + dev)).thenReturn(ImmutableList.of(comment, result, review));
        Entry answer = new Entry("finished:dev", NOW.plusSeconds(2), "Dev agent", "Added a regression test.", Optional.of(dev));
        Entry request = new Entry("request:dev", NOW.plusSeconds(1), "You asked", "Cover the empty input.", Optional.of(dev));
        when(history.read(PULL, WORKSPACE, ImmutableSet.of(dev, reviewer), ImmutableSet.of("review"))).thenReturn(ImmutableList.of(request, answer));

        assertThat(timelines.timeline("task:" + dev)).containsExactly(
                new Entry("comment", comment.at(), "Comment", "Another case?", Optional.empty()),
                answer,
                request,
                new Entry("verdict", NOW, "Review", "One finding", Optional.of(reviewer), Optional.of("review")));
    }

    @Test
    void aWrongScopeRejectsTheWholeBatchBeforeSavingAnything()
    {
        DecisionEvent valid = new DecisionEvent(PULL, WORKSPACE, Optional.empty(), Optional.empty(), "comment", "Title", "Comment", "Ready?", NOW);
        DecisionEvent wrong = new DecisionEvent(PULL, Optional.of("other"), Optional.empty(), Optional.empty(), "comment", "Title", "Comment", "Ready?", NOW);
        DecisionEvent privateTask = new DecisionEvent(ACCOUNT_PULL, Optional.empty(), Optional.of(TaskId.random().toString()), Optional.empty(),
                "result", "Task", "Result", "", NOW);

        assertThatThrownBy(() -> timelines.record(ImmutableList.of(valid, wrong))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> timelines.record(ImmutableList.of(privateTask))).isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(events);
    }

    private static PullRequest openPull()
    {
        PullRequest pull = mock(PullRequest.class, withSettings().mockMaker(MockMakers.INLINE));
        when(pull.repo()).thenReturn("Owner/Repo");
        when(pull.number()).thenReturn(42);
        when(pull.state()).thenReturn("open");
        return pull;
    }
}
