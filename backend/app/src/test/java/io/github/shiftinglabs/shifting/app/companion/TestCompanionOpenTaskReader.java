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
package io.github.shiftinglabs.shifting.app.companion;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.shifting.agent.core.AgentEventPayload.PlanItem;
import io.github.shiftinglabs.shifting.agent.core.AgentEventPayload.PlanItemState;
import io.github.shiftinglabs.shifting.agent.core.AgentMetrics;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskDefaults;
import io.github.shiftinglabs.shifting.agent.core.AgentTurn;
import io.github.shiftinglabs.shifting.agent.core.AgentTurnSettings;
import io.github.shiftinglabs.shifting.agent.core.RepositoryIdentity;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TurnId;
import io.github.shiftinglabs.shifting.agent.core.TurnState;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTurnStore;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.AgentPermissionPolicy;
import io.github.shiftinglabs.shifting.agent.spi.DevelopmentResultReport;
import io.github.shiftinglabs.shifting.agent.spi.ProviderTurnRef;
import io.github.shiftinglabs.shifting.app.agent.RunningTask;
import io.github.shiftinglabs.shifting.app.agent.RunningTaskReader;
import io.github.shiftinglabs.shifting.app.workspace.TaskPullRequestOwnership;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.domain.RepoRef;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.review.AgentReview;
import io.github.shiftinglabs.shifting.core.review.AgentReviewStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.stream.IntStream;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static io.github.shiftinglabs.shifting.agent.core.AgentTaskFixtures.created;
import static io.github.shiftinglabs.shifting.core.hosting.HostingServer.GITHUB_COM;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TestCompanionOpenTaskReader
{
    private static final Instant NOW = Instant.ofEpochSecond(1_800_000_000);
    private static final ObjectMapper MAPPER = new ObjectMapper().findAndRegisterModules();
    private static final AgentTurnSettings SETTINGS = new AgentTurnSettings(Optional.empty(), Optional.empty(), AgentPermissionPolicy.AUTO, Duration.ZERO,
            ImmutableList.of(), Optional.empty(), Optional.empty());
    private final WorkspaceStore workspaces = mock(WorkspaceStore.class);
    private final AgentTaskStore tasks = mock(AgentTaskStore.class);
    private final AgentTurnStore turns = mock(AgentTurnStore.class);
    private final RunningTaskReader snapshot = mock(RunningTaskReader.class);
    private final TaskPullRequestOwnership ownership = mock(TaskPullRequestOwnership.class);
    private final AgentReviewStore reviews = mock(AgentReviewStore.class);
    private final CompanionOpenTaskReader reader = new CompanionOpenTaskReader(workspaces, tasks, turns, snapshot, ownership, reviews, MAPPER, Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void pagesOnlyTheOpenTasksTheSnapshotLeavesOutNewestFirst()
    {
        when(workspaces.findAll()).thenReturn(ImmutableList.of(workspace("app", RepoRef.of("owner", "repo"))));
        AgentTask shown = task("app", true, "Running in the snapshot", 1);
        AgentTask unwatched = task("gone", true, "In a workspace no longer watched", 2);
        AgentTask workflow = task("app", false, "A review's task", 3);
        AgentTask shelved = task("app", true, "Shelved", 4).withArchived(true, NOW);
        // Ages 5 to 29 days: the newest is first.
        ImmutableList<AgentTask> open = IntStream.range(0, 25).mapToObj(index -> task("app", true, "Open " + index, 5 + index)).collect(toImmutableList());
        when(tasks.listLive()).thenReturn(ImmutableList.<AgentTask>builder().add(shown, unwatched, workflow, shelved).addAll(open.reverse()).build());
        when(snapshot.current()).thenReturn(ImmutableList.of(new RunningTask(shown.id().toString(), "app", shown.title(), "owner/repo", RunningTask.Kind.TASK,
                shown.id().toString(), RunningTask.Status.RUNNING, NOW, Optional.empty(), OptionalInt.empty(), Optional.empty(), "Codex",
                Optional.empty(), Optional.empty(), Optional.empty(), OptionalInt.empty(), Optional.empty(), Optional.empty(), Optional.empty(),
                false, Optional.empty(), Optional.empty())));
        when(turns.findLatest(anySet())).thenReturn(ImmutableMap.of());
        when(ownership.linkedPullRequests(anyString(), anyList())).thenReturn(ImmutableMap.of());

        var first = reader.openTasks(1, 20, Optional.empty());
        assertThat(first.total()).isEqualTo(25);
        assertThat(first.hasNext()).isTrue();
        assertThat(first.truncated()).isFalse();
        assertThat(first.tasks()).hasSize(20).first().satisfies(row -> {
            assertThat(row.taskId()).isEqualTo(open.getFirst().id().toString());
            assertThat(row.workspaceId()).isEqualTo("app");
            assertThat(row.repository()).isEqualTo("owner/repo");
            assertThat(row.agent()).isEqualTo("Codex");
            assertThat(row.line()).isEqualTo("Idle since the last turn");
            assertThat(row.at()).isEqualTo(NOW.minus(Duration.ofDays(5)).toEpochMilli());
        });
        var second = reader.openTasks(2, 20, Optional.empty());
        assertThat(second.hasNext()).isFalse();
        assertThat(second.tasks()).extracting(CompanionReadContract.OpenTask::title).containsExactly("Open 20", "Open 21", "Open 22", "Open 23", "Open 24");
    }

    @Test
    void listsAReviewsTaskWhileItsReviewIsOpen()
    {
        when(workspaces.findAll()).thenReturn(ImmutableList.of(workspace("app", RepoRef.of("owner", "repo"))));
        AgentTask open = task("app", false, "Review owner/repo#62", 1);
        AgentTask closed = task("app", false, "Review owner/repo#63", 2);
        AgentTask unreviewed = task("app", false, "A cherry-pick's task", 3);
        when(tasks.listLive()).thenReturn(ImmutableList.of(open, closed, unreviewed));
        when(reviews.findReviewByTask(open.id().toString())).thenReturn(Optional.of(review(open)));
        when(reviews.findReviewByTask(closed.id().toString())).thenReturn(Optional.of(review(closed).closed(NOW)));
        when(snapshot.current()).thenReturn(ImmutableList.of());
        when(turns.findLatest(anySet())).thenReturn(ImmutableMap.of());
        when(ownership.linkedPullRequests(anyString(), anyList())).thenReturn(ImmutableMap.of());

        assertThat(reader.openTasks(1, 20, Optional.empty()).tasks()).extracting(CompanionReadContract.OpenTask::taskId).containsExactly(open.id().toString());
    }

    @Test
    void searchMatchesTitleOrRepositoryAcrossEveryOpenTaskBeforePaging()
    {
        when(workspaces.findAll()).thenReturn(ImmutableList.of(workspace("app", RepoRef.of("owner", "repo")), workspace("storage", RepoRef.of("plugin", "storage"))));
        AgentTask parquet = task("app", true, "Add Parquet stats", 1);
        AgentTask migrate = task("storage", true, "Migrate to the new reader", 2);
        AgentTask other = task("app", true, "Write the guide", 3);
        when(tasks.listLive()).thenReturn(ImmutableList.of(parquet, migrate, other));
        when(snapshot.current()).thenReturn(ImmutableList.of());
        when(turns.findLatest(anySet())).thenReturn(ImmutableMap.of());
        when(ownership.linkedPullRequests(anyString(), anyList())).thenReturn(ImmutableMap.of());

        assertThat(reader.openTasks(1, 20, Optional.of("parquet")).tasks()).extracting(CompanionReadContract.OpenTask::taskId).containsExactly(parquet.id().toString());
        var byRepository = reader.openTasks(1, 1, Optional.of("Plugin/Storage"));
        assertThat(byRepository.search()).contains("Plugin/Storage");
        assertThat(byRepository.total()).isEqualTo(1);
        assertThat(byRepository.tasks()).extracting(CompanionReadContract.OpenTask::taskId).containsExactly(migrate.id().toString());
        assertThat(reader.openTasks(1, 20, Optional.of("nothing")).tasks()).isEmpty();
    }

    @Test
    void namesWhatEachTaskLastDid()
    {
        TaskId id = TaskId.random();
        AgentTurn accepted = AgentTurn.accepted(TurnId.random(), id, "turn", SETTINGS, NOW.minus(Duration.ofDays(1)));
        AgentTurn stopped = accepted.withPlan(ImmutableList.of(new PlanItem("Read", PlanItemState.COMPLETED), new PlanItem("Edit", PlanItemState.COMPLETED),
                new PlanItem("Test", PlanItemState.IN_PROGRESS))).finish(TurnState.CANCELLED, AgentMetrics.empty(), Optional.of("Stopped"), NOW);
        AgentTurn running = accepted.markDeliveryStarted(NOW.minus(Duration.ofDays(1))).running(new ProviderTurnRef("provider-turn"), Optional.empty());
        AgentTurn finished = running.finish(TurnState.COMPLETED, AgentMetrics.empty(), Optional.empty(), NOW);
        AgentTurn needsWork = running.withDevelopmentResult(new DevelopmentResultReport(false, Optional.of("Needs a test")))
                .finish(TurnState.COMPLETED, AgentMetrics.empty(), Optional.empty(), NOW);
        assertThat(CompanionOpenTaskReader.line(Optional.of(stopped), Optional.empty())).isEqualTo("Stopped after 2 of 3 steps");
        assertThat(CompanionOpenTaskReader.line(Optional.of(accepted.finish(TurnState.INTERRUPTED, AgentMetrics.empty(), Optional.of("Restarted"), NOW)), Optional.empty()))
                .isEqualTo("Stopped");
        assertThat(CompanionOpenTaskReader.line(Optional.of(accepted.finish(TurnState.FAILED, AgentMetrics.empty(), Optional.of("Broke"), NOW)), Optional.of(pull(false))))
                .isEqualTo("Failed");
        assertThat(CompanionOpenTaskReader.line(Optional.of(finished), Optional.of(pull(true)))).isEqualTo("Draft PR owner/repo#58");
        assertThat(CompanionOpenTaskReader.line(Optional.of(finished), Optional.of(pull(false)))).isEqualTo("Open PR owner/repo#58");
        assertThat(CompanionOpenTaskReader.line(Optional.of(needsWork), Optional.empty())).isEqualTo("Waiting for your follow-up");
        assertThat(CompanionOpenTaskReader.line(Optional.of(finished), Optional.empty())).isEqualTo("Idle since the last turn");
        assertThat(CompanionOpenTaskReader.line(Optional.empty(), Optional.empty())).isEqualTo("Idle since the last turn");
    }

    @Test
    void refusesUnboundedPagesAndSearches()
    {
        assertThatThrownBy(() -> reader.openTasks(0, 20, Optional.empty())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> reader.openTasks(1, 51, Optional.empty())).isInstanceOf(IllegalArgumentException.class);
        for (String search : ImmutableList.of(" ", "a\nb", "x".repeat(201))) {
            assertThatThrownBy(() -> reader.openTasks(1, 20, Optional.of(search))).isInstanceOf(IllegalArgumentException.class);
        }
    }

    private static AgentTask task(String workspace, boolean interactive, String title, int daysAgo)
    {
        return created(TaskId.random(), Optional.of(workspace), interactive, title, AgentLaneId.CODEX_CLI, RepositoryIdentity.valueOf("owner/repo"), Path.of("/tmp/repo"),
                AgentTaskDefaults.forPermission(AgentPermissionPolicy.AUTO), NOW.minus(Duration.ofDays(daysAgo)));
    }

    private static AgentReview review(AgentTask task)
    {
        return new AgentReview("review-" + task.id(), "app", "owner/repo", OptionalInt.of(62), OptionalLong.empty(), task.id().toString(), Optional.empty(),
                AgentReview.State.OPEN, false, Optional.empty(), Optional.empty(), Optional.empty(), 0, NOW, NOW, Optional.empty(), Optional.empty());
    }

    private static Workspace workspace(String id, RepoRef repository)
    {
        return new Workspace(id, id, 10, repository, Optional.empty(), Optional.empty(), 10, repository, Workspace.Topology.DIRECT, "main",
                "https://example.com/repo.git", Optional.empty(), Optional.empty(), "/private/checkouts/repo", Optional.empty(), Optional.empty(), 0, NOW, NOW, GITHUB_COM);
    }

    private static PullRequest pull(boolean draft)
    {
        return new PullRequest(42, "owner/repo", 58, "Cache snapshot listings", "riley", "https://github.com/owner/repo/pull/58", NOW, NOW,
                PullRequest.Origin.AUTHORED, ImmutableList.of(), ImmutableMap.of(), draft, null, null, null, ImmutableList.of(), null, 1, 1, 0,
                "open", null, null, null, null, null, "feature", NOW, null, null, null);
    }
}
