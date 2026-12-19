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
package io.github.shiftinglabs.shifting.app.resources;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.agent.core.AgentMetrics;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskDefaults;
import io.github.shiftinglabs.shifting.agent.core.AgentTurn;
import io.github.shiftinglabs.shifting.agent.core.AgentTurnSettings;
import io.github.shiftinglabs.shifting.agent.core.CleanupState;
import io.github.shiftinglabs.shifting.agent.core.RepositoryIdentity;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TurnId;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTurnStore;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.AgentPermissionPolicy;
import io.github.shiftinglabs.shifting.agent.spi.ProviderTurnRef;
import io.github.shiftinglabs.shifting.app.agent.RunningTask;
import io.github.shiftinglabs.shifting.app.agent.RunningTaskReader;
import io.github.shiftinglabs.shifting.app.git.command.GitCommandRunner;
import io.github.shiftinglabs.shifting.app.workspace.ManagedWorktreeService;
import io.github.shiftinglabs.shifting.app.workspace.WorkspacePaths;
import io.github.shiftinglabs.shifting.app.workspace.WorktreeProcesses;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.domain.PullRequestDetail;
import io.github.shiftinglabs.shifting.core.domain.RepoRef;
import io.github.shiftinglabs.shifting.core.domain.TaskScreenTime;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.hosting.HostingServer;
import io.github.shiftinglabs.shifting.core.review.AgentReviewStore;
import io.github.shiftinglabs.shifting.core.store.PullRequestStore;
import io.github.shiftinglabs.shifting.core.store.TaskScreenTimeStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;

import static com.google.common.collect.ImmutableMap.toImmutableMap;
import static io.github.shiftinglabs.shifting.agent.core.AgentTaskFixtures.created;
import static io.github.shiftinglabs.shifting.app.review.ReviewTestData.pullRequestReview;
import static io.github.shiftinglabs.shifting.core.domain.TaskScreenTime.Surface.EDITOR;
import static io.github.shiftinglabs.shifting.core.domain.TaskScreenTime.Surface.PAGE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TestResourceTaskService
{
    private static final Instant NOW = Instant.parse("2026-12-07T10:00:00Z");
    private static final LocalDate TODAY = LocalDate.parse("2026-12-07");

    @Test
    void listsLiveAndKeptTasksWithThePeriodsTimeTokensAndCost()
    {
        AgentTask running = task("claude", "Fix the flaky retry test");
        AgentTask open = task("codex", "Split the order service");
        AgentTask finished = task("claude", "Remove the v1 endpoints").fail("stopped", NOW.minusSeconds(7200), NOW.plus(Duration.ofDays(6)))
                .withCleanupState(CleanupState.DELETED, Optional.empty(), NOW);
        AgentTask forgotten = task("claude", "Old work").fail("stopped", NOW.minusSeconds(3600), NOW)
                .withCleanupState(CleanupState.DELETED, Optional.empty(), NOW);
        AgentTask archived = task("codex", "Archived work").withArchived(true, NOW);

        WorkspaceStore workspaces = mock(WorkspaceStore.class);
        when(workspaces.findAllRetained()).thenReturn(ImmutableList.of(workspace()));
        AgentTaskStore tasks = mock(AgentTaskStore.class);
        when(tasks.listByWorkspace("workspace")).thenReturn(ImmutableList.of(running, open, finished, forgotten, archived));
        AgentTurnStore turns = mock(AgentTurnStore.class);
        when(turns.metricsEndedSince(Instant.parse("2026-12-07T00:00:00Z"))).thenReturn(ImmutableMap.of(
                running.id(), ImmutableList.of(new AgentMetrics(1000, 400, 200, Optional.of(new BigDecimal("1.50")), Duration.ofMinutes(5))),
                open.id(), ImmutableList.of(new AgentMetrics(500, 0, 100, Optional.empty(), Duration.ofMinutes(2)))));
        Instant started = NOW.minus(Duration.ofMinutes(10));
        AgentTurn current = AgentTurn.accepted(TurnId.random(), running.id(), "request", settings(), started)
                .markDeliveryStarted(started).running(new ProviderTurnRef("provider"), Optional.empty());
        when(turns.findLatest(ImmutableSet.of(running.id()))).thenReturn(ImmutableMap.of(running.id(), current));
        RunningTaskReader reader = mock(RunningTaskReader.class);
        when(reader.current()).thenReturn(ImmutableList.of(new RunningTask(running.id().toString(), "workspace", "Fix the flaky retry test in the scheduler",
                "upstream/repo", RunningTask.Kind.TASK, running.id().toString(), RunningTask.Status.RUNNING, started, Optional.empty(), OptionalInt.empty(),
                Optional.empty(), "Claude", Optional.empty(), Optional.empty(), Optional.empty(), OptionalInt.empty(), Optional.empty(), Optional.empty(), Optional.empty(), false,
                Optional.empty(), Optional.empty())));
        TaskScreenTimeStore screen = mock(TaskScreenTimeStore.class);
        when(screen.since(TODAY.minusDays(6))).thenReturn(ImmutableList.of(
                new TaskScreenTime(running.id().toString(), TODAY, PAGE, 120),
                new TaskScreenTime(running.id().toString(), TODAY.minusDays(2), EDITOR, 60),
                new TaskScreenTime(finished.id().toString(), TODAY, PAGE, 30)));
        ManagedWorktreeService worktrees = new ManagedWorktreeService(new WorkspacePaths("/tmp/workspaces"), workspaces, new GitCommandRunner(), mock(WorktreeProcesses.class));
        ResourceTaskService service = new ResourceTaskService(workspaces, tasks, turns, reader, mock(AgentReviewStore.class), screen, mock(PullRequestStore.class), worktrees,
                Clock.fixed(NOW, ZoneOffset.UTC));

        ResourceTasks result = service.tasks(ZoneOffset.UTC, ResourceTasks.Period.TODAY);

        Map<String, ResourceTask> byId = result.tasks().stream().collect(toImmutableMap(ResourceTask::id, task -> task));
        assertThat(byId.keySet()).containsExactly(running.id().toString(), open.id().toString(), finished.id().toString());
        ResourceTask live = byId.get(running.id().toString());
        assertThat(live.state()).isEqualTo(ResourceTask.State.RUNNING);
        assertThat(live.title()).isEqualTo("Fix the flaky retry test in the scheduler");
        assertThat(live.repository()).isEqualTo("upstream/repo");
        assertThat(live.agent()).isEqualTo("Claude");
        assertThat(live.workedMillis()).isEqualTo(Duration.ofMinutes(15).toMillis());
        assertThat(live.inputTokens()).isEqualTo(1000);
        assertThat(live.cachedInputTokens()).isEqualTo(400);
        assertThat(live.outputTokens()).isEqualTo(200);
        assertThat(live.cost()).hasValueSatisfying(value -> assertThat(value).isEqualByComparingTo("1.50"));
        assertThat(live.unpriced()).isFalse();
        assertThat(live.pageSeconds()).isEqualTo(120);
        assertThat(live.editorSeconds()).isZero();
        ResourceTask idle = byId.get(open.id().toString());
        assertThat(idle.state()).isEqualTo(ResourceTask.State.OPEN);
        assertThat(idle.agent()).isEqualTo("Codex");
        assertThat(idle.cost()).isEmpty();
        assertThat(idle.unpriced()).isTrue();
        ResourceTask done = byId.get(finished.id().toString());
        assertThat(done.state()).isEqualTo(ResourceTask.State.FINISHED);
        assertThat(done.finishedAt()).contains(NOW.minusSeconds(7200));
        assertThat(done.pageSeconds()).isEqualTo(30);
        assertThat(result.days()).extracting(ResourceTasks.Day::day).containsExactlyElementsOf(TODAY.minusDays(6).datesUntil(TODAY.plusDays(1)).toList());
        assertThat(result.days().get(4).seconds()).isEqualTo(60);
        assertThat(result.days().get(6).seconds()).isEqualTo(150);
    }

    @Test
    void namesAReviewByThePullRequestItReviews()
    {
        AgentTask review = created(TaskId.random(), Optional.of("workspace"), false, "Review owner/repo#42", new AgentLaneId("claude"),
                new RepositoryIdentity("owner", "repo"), Path.of("/tmp/review"), AgentTaskDefaults.forPermission(AgentPermissionPolicy.AUTO), NOW.minus(Duration.ofDays(1)));
        WorkspaceStore workspaces = mock(WorkspaceStore.class);
        when(workspaces.findAllRetained()).thenReturn(ImmutableList.of(workspace()));
        AgentTaskStore tasks = mock(AgentTaskStore.class);
        when(tasks.listByWorkspace("workspace")).thenReturn(ImmutableList.of(review));
        AgentTurnStore turns = mock(AgentTurnStore.class);
        when(turns.metricsEndedSince(Instant.parse("2026-12-07T00:00:00Z"))).thenReturn(ImmutableMap.of());
        RunningTaskReader reader = mock(RunningTaskReader.class);
        when(reader.current()).thenReturn(ImmutableList.of());
        AgentReviewStore reviews = mock(AgentReviewStore.class);
        when(reviews.findReviewByTask(review.id().toString()))
                .thenReturn(Optional.of(pullRequestReview("review", "workspace", "owner/repo", 42, review.id().toString(), NOW).withPullRequest(42, OptionalLong.of(7), NOW)));
        PullRequestStore pullRequests = mock(PullRequestStore.class);
        when(pullRequests.findById(7)).thenReturn(Optional.of(new PullRequest(7, "owner/repo", 42, "Add read support for deletion vectors", "author",
                "https://github.com/owner/repo/pull/42", NOW, NOW, PullRequest.Origin.AUTHORED, ImmutableList.of(), ImmutableMap.of(), false, null, null, null, ImmutableList.of(),
                PullRequestDetail.CiStatus.PASSING, 0, 0, 0, "open", null, null, true, "clean", NOW, "author/deletion-vectors", null, NOW, null, null)));
        ManagedWorktreeService worktrees = new ManagedWorktreeService(new WorkspacePaths("/tmp/workspaces"), workspaces, new GitCommandRunner(), mock(WorktreeProcesses.class));
        ResourceTaskService service = new ResourceTaskService(workspaces, tasks, turns, reader, reviews, mock(TaskScreenTimeStore.class), pullRequests, worktrees,
                Clock.fixed(NOW, ZoneOffset.UTC));

        assertThat(service.tasks(ZoneOffset.UTC, ResourceTasks.Period.TODAY).tasks()).singleElement().satisfies(task -> {
            assertThat(task.title()).isEqualTo("Add read support for deletion vectors");
            assertThat(task.kind()).isEqualTo(RunningTask.Kind.REVIEW);
        });
    }

    private static AgentTask task(String lane, String title)
    {
        return created(TaskId.random(), Optional.of("workspace"), true, title, new AgentLaneId(lane), new RepositoryIdentity("owner", "repo"), Path.of("/tmp/task"),
                AgentTaskDefaults.forPermission(AgentPermissionPolicy.AUTO), NOW.minus(Duration.ofDays(1)));
    }

    private static AgentTurnSettings settings()
    {
        return new AgentTurnSettings(Optional.empty(), Optional.empty(), AgentPermissionPolicy.AUTO, Duration.ZERO, ImmutableList.of(), Optional.empty(), Optional.empty());
    }

    private static Workspace workspace()
    {
        RepoRef upstream = new RepoRef("upstream", "repo");
        return new Workspace("workspace", "Repository", 1, new RepoRef("owner", "repo"), Optional.of(2L), Optional.of(upstream), 2, upstream,
                Workspace.Topology.FORK, "main", "https://github.com/owner/repo.git", Optional.of("main"), Optional.of("https://github.com/upstream/repo.git"),
                "/tmp/repository", Optional.empty(), Optional.empty(), 0, NOW, NOW, HostingServer.GITHUB_COM);
    }
}
