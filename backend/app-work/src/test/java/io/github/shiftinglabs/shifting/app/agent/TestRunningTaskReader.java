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
import io.github.shiftinglabs.shifting.agent.core.AgentApproval;
import io.github.shiftinglabs.shifting.agent.core.AgentMetrics;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskDefaults;
import io.github.shiftinglabs.shifting.agent.core.AgentTurn;
import io.github.shiftinglabs.shifting.agent.core.AgentTurnSettings;
import io.github.shiftinglabs.shifting.agent.core.ApprovalId;
import io.github.shiftinglabs.shifting.agent.core.ApprovalRequest;
import io.github.shiftinglabs.shifting.agent.core.BlobRef;
import io.github.shiftinglabs.shifting.agent.core.CleanupState;
import io.github.shiftinglabs.shifting.agent.core.QueuedAgentInput;
import io.github.shiftinglabs.shifting.agent.core.QueuedInputId;
import io.github.shiftinglabs.shifting.agent.core.RepositoryIdentity;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TurnId;
import io.github.shiftinglabs.shifting.agent.core.TurnState;
import io.github.shiftinglabs.shifting.agent.core.WorktreeMutationClaim;
import io.github.shiftinglabs.shifting.agent.core.store.AgentApprovalStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTurnStore;
import io.github.shiftinglabs.shifting.agent.core.store.QueuedInputStore;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.AgentPermissionPolicy;
import io.github.shiftinglabs.shifting.agent.spi.ProviderAgentEventSource;
import io.github.shiftinglabs.shifting.agent.spi.ProviderApprovalRequest;
import io.github.shiftinglabs.shifting.agent.spi.ProviderTurnRef;
import io.github.shiftinglabs.shifting.app.agent.RunningTask.Kind;
import io.github.shiftinglabs.shifting.app.agent.RunningTask.Status;
import io.github.shiftinglabs.shifting.app.service.settings.ModelSettingsService;
import io.github.shiftinglabs.shifting.app.workspace.TaskPullRequestOwnership;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceRelationships;
import io.github.shiftinglabs.shifting.core.cherrypick.CherryPickExecutionStore;
import io.github.shiftinglabs.shifting.core.ci.CiAutofixRun;
import io.github.shiftinglabs.shifting.core.ci.CiAutofixRunId;
import io.github.shiftinglabs.shifting.core.ci.CiAutofixStore;
import io.github.shiftinglabs.shifting.core.domain.HomeTaskStart;
import io.github.shiftinglabs.shifting.core.domain.HostedIssueSource;
import io.github.shiftinglabs.shifting.core.domain.IssueTask;
import io.github.shiftinglabs.shifting.core.domain.JiraIssueSource;
import io.github.shiftinglabs.shifting.core.domain.JiraIssueTask;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.domain.PullRequestDetail;
import io.github.shiftinglabs.shifting.core.domain.PullRequestRef;
import io.github.shiftinglabs.shifting.core.domain.RecentItemType;
import io.github.shiftinglabs.shifting.core.domain.RecentReason;
import io.github.shiftinglabs.shifting.core.domain.RecentTouch;
import io.github.shiftinglabs.shifting.core.domain.RepoRef;
import io.github.shiftinglabs.shifting.core.domain.SlackHandoff;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.hosting.HostingServer;
import io.github.shiftinglabs.shifting.core.review.AgentReview;
import io.github.shiftinglabs.shifting.core.review.AgentReviewStore;
import io.github.shiftinglabs.shifting.core.review.ReviewRun;
import io.github.shiftinglabs.shifting.core.review.ReviewRunOverview;
import io.github.shiftinglabs.shifting.core.review.ReviewStep;
import io.github.shiftinglabs.shifting.core.store.HomeTaskStartStore;
import io.github.shiftinglabs.shifting.core.store.IssueDevelopmentStore;
import io.github.shiftinglabs.shifting.core.store.JiraIssueTaskStore;
import io.github.shiftinglabs.shifting.core.store.PullRequestStore;
import io.github.shiftinglabs.shifting.core.store.RecentStore;
import io.github.shiftinglabs.shifting.core.store.SlackHandoffStore;
import io.github.shiftinglabs.shifting.core.store.TaskListDetailsStore;
import io.github.shiftinglabs.shifting.core.store.TaskListDetailsStore.WorkflowPull;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;

import static io.github.shiftinglabs.shifting.agent.core.AgentTaskFixtures.created;
import static io.github.shiftinglabs.shifting.app.review.ReviewTestData.openReview;
import static io.github.shiftinglabs.shifting.app.review.ReviewTestData.pullRequestReview;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TestRunningTaskReader
{
    private static final Instant NOW = Instant.parse("2026-10-01T10:00:00Z");
    private static final AgentTurnSettings SETTINGS = new AgentTurnSettings(Optional.empty(), Optional.empty(), AgentPermissionPolicy.AUTO, Duration.ZERO,
            ImmutableList.of(), Optional.empty(), Optional.empty());

    private final WorkspaceStore workspaces = mock(WorkspaceStore.class);
    private final AgentTaskStore tasks = mock(AgentTaskStore.class);
    private final AgentTurnStore turns = mock(AgentTurnStore.class);
    private final AgentApprovalStore approvals = mock(AgentApprovalStore.class);
    private final AgentReviewStore reviews = mock(AgentReviewStore.class);
    private final QueuedInputStore queues = mock(QueuedInputStore.class);
    private final CherryPickExecutionStore cherryPicks = mock(CherryPickExecutionStore.class);
    private final CiAutofixStore ciFixes = mock(CiAutofixStore.class);
    private final PullRequestStore pullRequests = mock(PullRequestStore.class);
    private final TaskPullRequestOwnership ownership = mock(TaskPullRequestOwnership.class);
    private final Clock clock = mock(Clock.class);
    private final RelatedWorkspaceWork related = mock(RelatedWorkspaceWork.class);
    private final IssueDevelopmentStore issues = mock(IssueDevelopmentStore.class);
    private final JiraIssueTaskStore jiraIssues = mock(JiraIssueTaskStore.class);
    private final ModelSettingsService models = mock(ModelSettingsService.class);
    private final TaskListDetailsStore details = mock(TaskListDetailsStore.class);
    private final RecentStore recent = mock(RecentStore.class);
    private final SlackHandoffStore handoffs = mock(SlackHandoffStore.class);
    private final HomeTaskStartStore homeStarts = mock(HomeTaskStartStore.class);
    private final RunningTaskReader reader = new RunningTaskReader(workspaces, tasks, turns, approvals, queues, reviews, cherryPicks, ciFixes, pullRequests, ownership,
            related, issues, jiraIssues, models, details, recent, handoffs, homeStarts, clock);

    @BeforeEach
    void setup()
    {
        when(clock.instant()).thenReturn(NOW);
        when(clock.getZone()).thenReturn(ZoneOffset.UTC);
        when(workspaces.findHostingRepositoryId("workspace")).thenReturn(Optional.of(12L));
        // A fork: tasks check out owner/repo, and their pull requests are in upstream/repo.
        RepoRef upstream = new RepoRef("upstream", "repo");
        Workspace workspace = new Workspace("workspace", "Repository", 1, new RepoRef("owner", "repo"), Optional.of(2L), Optional.of(upstream), 2, upstream,
                Workspace.Topology.FORK, "main", "https://github.com/owner/repo.git", Optional.of("main"), Optional.of("https://github.com/upstream/repo.git"),
                "/tmp/repository", Optional.empty(), Optional.empty(), 0, NOW, NOW, HostingServer.GITHUB_COM);
        when(workspaces.findAllRetained()).thenReturn(ImmutableList.of(workspace));
    }

    @Test
    void keepsEveryRunningTaskAndOrdersByLatestRunRatherThanTaskEdits()
    {
        AgentTask old = task(true);
        AgentTask newer = task(true);
        AgentTask idle = task(true);
        AgentTurn oldTurn = turn(old, NOW.minusSeconds(300));
        AgentTurn newerTurn = turn(newer, NOW.minusSeconds(10));
        when(tasks.listByWorkspace("workspace")).thenReturn(ImmutableList.of(old, idle, newer));
        when(turns.findLatest(ImmutableSet.of(old.id(), idle.id(), newer.id()))).thenReturn(ImmutableMap.of(old.id(), oldTurn, newer.id(), newerTurn));
        List<RunningTask> current = reader.current();
        assertThat(current).extracting(RunningTask::id).containsExactly(newer.id().toString(), old.id().toString());
        assertThat(current).allSatisfy(item -> {
            assertThat(item.status()).isEqualTo(Status.RUNNING);
            assertThat(item.expiresAt()).isEmpty();
            assertThat(item.agent()).isEqualTo("Codex");
            // A pinned pull request matches its running work by this repository and number.
            assertThat(item.repository()).isEqualTo("upstream/repo");
        });
        verify(turns).findLatest(ImmutableSet.of(old.id(), idle.id(), newer.id()));
        verify(turns, never()).list(any());
    }

    @Test
    void restoresFinishedRunsAndExpiresExactlyEightHoursAfterCompletion()
    {
        AgentTask task = task(true);
        AgentTurn turn = turn(task, NOW.minusSeconds(60)).finish(TurnState.COMPLETED, AgentMetrics.empty(), Optional.empty(), NOW);
        show(task, turn);
        Instant expiresAt = NOW.plus(Duration.ofHours(8));
        when(clock.instant()).thenReturn(expiresAt.minusMillis(1));
        assertThat(reader.current()).singleElement().satisfies(item -> {
            assertThat(item.status()).isEqualTo(Status.COMPLETED);
            assertThat(item.expiresAt()).contains(expiresAt);
        });
        when(clock.instant()).thenReturn(expiresAt);
        assertThat(reader.current()).isEmpty();
        show(task, turn(task, expiresAt.plusSeconds(1)));
        when(clock.instant()).thenReturn(expiresAt.plusSeconds(1));
        assertThat(reader.current()).singleElement().satisfies(item -> {
            assertThat(item.status()).isEqualTo(Status.RUNNING);
            assertThat(item.expiresAt()).isEmpty();
        });
    }

    @Test
    void aChangeExtendsTheDeadlineButOpeningTheTaskOnlyKeepsItListed()
    {
        AgentTask task = task(true).withUpdatedAt(NOW);
        Instant ended = NOW.minus(Duration.ofDays(1));
        show(task, finished(task, ended));
        assertThat(reader.current()).singleElement().satisfies(row -> {
            assertThat(row.endedAt()).contains(ended);
            assertThat(row.expiresAt()).contains(NOW.plus(Duration.ofHours(8)));
        });

        // The day's first read also sets actedAt, so only the reason tells a read from a change.
        Instant opened = NOW.plusSeconds(60);
        LocalDate today = LocalDate.ofInstant(opened, ZoneOffset.UTC);
        RecentTouch read = new RecentTouch("touch", RecentItemType.TASK, "task:" + task.id(), today, opened, opened,
                RecentReason.READ, 1, null, task.title(), "owner/repo", "workspace", null, true, null, null);
        when(recent.findTouches(any(), any())).thenReturn(ImmutableList.of(read));
        when(clock.instant()).thenReturn(NOW.plus(Duration.ofHours(8)));
        assertThat(reader.current()).isEmpty();
        assertThat(reader.current(ImmutableSet.of(), ImmutableSet.of(), Duration.ofDays(2))).singleElement().satisfies(row -> {
            assertThat(row.expiresAt()).contains(NOW.plus(Duration.ofHours(8)));
            assertThat(row.activeAt()).contains(opened);
        });

        // Reading it again after the prompt moves only touchedAt.
        Instant prompted = NOW.plusSeconds(120);
        when(recent.findTouches(any(), any())).thenReturn(ImmutableList.of(new RecentTouch("touch", RecentItemType.TASK, "task:" + task.id(), today,
                NOW.plusSeconds(600), prompted, RecentReason.PROMPTED, 0, null, task.title(), "owner/repo", "workspace", null, true, null, null)));
        Instant deadline = prompted.plus(Duration.ofHours(8));
        when(clock.instant()).thenReturn(deadline.minusMillis(1));
        assertThat(reader.current()).singleElement().satisfies(row -> assertThat(row.expiresAt()).contains(deadline));
        when(clock.instant()).thenReturn(deadline);
        assertThat(reader.current()).isEmpty();
        assertThat(reader.current(ImmutableSet.of(), ImmutableSet.of(), Duration.ofDays(2))).singleElement()
                .satisfies(row -> assertThat(row.expiresAt()).contains(deadline));
    }

    @Test
    void automaticCleanupDoesNotBringBackAnInactiveTask()
    {
        Instant ended = NOW.minus(Duration.ofDays(3));
        AgentTask task = task(true).fail("Stopped", ended, NOW.minusSeconds(10)).withWorktreeRemovedAt(NOW.minusSeconds(5));
        show(task, finished(task, ended));
        assertThat(reader.current()).isEmpty();
        show(task.withCleanupState(CleanupState.DELETED, Optional.empty(), NOW), finished(task, ended));
        assertThat(reader.current()).isEmpty();
    }

    @Test
    void onlyTheUsersChangeToAPullRequestBringsItsSettledTasksBack()
    {
        Instant ended = NOW.minus(Duration.ofDays(2));
        AgentTask task = task(true).fail("Stopped", ended, NOW.plus(Duration.ofDays(7)));
        show(task, finished(task, ended));
        Instant opened = NOW.minus(Duration.ofHours(1));
        PullRequest viewed = new PullRequest(7, "upstream/repo", 42, "Fix the connector", "author", "https://github.com/upstream/repo/pull/42", NOW, NOW,
                PullRequest.Origin.AUTHORED, ImmutableList.of(), ImmutableMap.of(), false, opened, null, null, ImmutableList.of(), PullRequestDetail.CiStatus.PASSING,
                1, 1, 1, "open", null, null, true, "clean", NOW, "feature", null, NOW, null, null);
        link(task, viewed);
        assertThat(reader.current()).isEmpty();
        assertThat(reader.current(ImmutableSet.of(), ImmutableSet.of(), Duration.ofDays(1))).singleElement().satisfies(row -> {
            assertThat(row.pullRequestTitle()).contains("Fix the connector");
            assertThat(row.expiresAt()).contains(ended.plus(Duration.ofHours(8)));
            assertThat(row.activeAt()).contains(NOW);
        });

        when(recent.findTouches(any(), any())).thenReturn(ImmutableList.of(new RecentTouch("touch", RecentItemType.PULL_REQUEST, "pr:7",
                LocalDate.ofInstant(opened, ZoneOffset.UTC), NOW, opened, RecentReason.COMMENTED, 0, 42, "Fix the connector", "upstream/repo", "workspace", null, true, 7L, null)));
        assertThat(reader.current()).singleElement().satisfies(row -> {
            assertThat(row.expiresAt()).contains(opened.plus(Duration.ofHours(8)));
            assertThat(row.endedAt()).contains(ended);
        });
        when(clock.instant()).thenReturn(opened.plus(Duration.ofHours(8)));
        assertThat(reader.current()).isEmpty();
    }

    @Test
    void aReviewKeepsTheDevelopmentTaskAndItsSplitTogetherThroughTheLastUpdate()
    {
        Instant earlier = NOW.minus(Duration.ofDays(2));
        AgentTask source = task(true).fail("Stopped", earlier, NOW.plus(Duration.ofDays(7)));
        AgentTask fix = task(true).fail("Stopped", earlier, NOW.plus(Duration.ofDays(7)));
        AgentTask review = task(false);
        when(tasks.listByWorkspace("workspace")).thenReturn(ImmutableList.of(source, fix, review));
        when(related.links("workspace")).thenReturn(ImmutableList.of(link(source, fix, false)));
        when(ownership.linkedPullRequests("workspace", ImmutableList.of(source, fix))).thenReturn(ImmutableMap.of(fix.id().toString(), developmentPullRequest("open")));
        when(details.workflowPulls(ImmutableSet.of(review.id().toString()))).thenReturn(ImmutableMap.of(review.id().toString(), new WorkflowPull(42, earlier)));
        when(reviews.findReviewByTask(review.id().toString()))
                .thenReturn(Optional.of(pullRequestReview("review", "workspace", "upstream/repo", 42, review.id().toString(), earlier)));
        Instant ended = NOW.plus(Duration.ofHours(9));
        when(clock.instant()).thenReturn(ended);
        when(turns.findLatest(ImmutableSet.of(source.id(), fix.id(), review.id())))
                .thenReturn(ImmutableMap.of(source.id(), finished(source, earlier), fix.id(), finished(fix, earlier), review.id(), turn(review, ended.minusSeconds(60))));
        assertThat(reader.current()).hasSize(3).allSatisfy(row -> assertThat(row.expiresAt()).isEmpty());

        when(turns.findLatest(ImmutableSet.of(source.id(), fix.id(), review.id())))
                .thenReturn(ImmutableMap.of(source.id(), finished(source, earlier), fix.id(), finished(fix, earlier), review.id(), finished(review, ended)));
        Instant deadline = ended.plus(Duration.ofHours(8));
        assertThat(reader.current()).hasSize(3).allSatisfy(row -> assertThat(row.expiresAt()).contains(deadline));
        when(clock.instant()).thenReturn(deadline);
        assertThat(reader.current()).isEmpty();
        assertThat(reader.current(ImmutableSet.of(source.id().toString()), ImmutableSet.of(), Duration.ofHours(8))).hasSize(3)
                .allSatisfy(row -> assertThat(row.expiresAt()).contains(deadline));
        assertThat(reader.current(ImmutableSet.of(), ImmutableSet.of("upstream/repo#42"), Duration.ofHours(8))).hasSize(3);
    }

    @Test
    void distinguishesFailuresStopsAndApprovalsFromSuccess()
    {
        AgentTask task = task(true);
        AgentTurn turn = turn(task, NOW.minusSeconds(60));
        show(task, turn.finish(TurnState.FAILED, AgentMetrics.empty(), Optional.of("Provider failed"), NOW));
        assertThat(reader.current()).singleElement().extracting(RunningTask::status).isEqualTo(Status.FAILED);
        show(task, turn.finish(TurnState.CANCELLED, AgentMetrics.empty(), Optional.of("Stopped by user"), NOW));
        assertThat(reader.current()).singleElement().extracting(RunningTask::status).isEqualTo(Status.STOPPED);
        var providerRequest = new ProviderApprovalRequest(ProviderApprovalRequest.Kind.TOOL, "Permission needed", "Run tests", ImmutableList.of("test"),
                ImmutableList.of(ProviderApprovalRequest.Decision.ALLOW_ONCE, ProviderApprovalRequest.Decision.DENY), false, ProviderAgentEventSource.root(), NOW);
        AgentApproval approval = AgentApproval.pending(new ApprovalRequest(ApprovalId.random(), task.id(), turn.id(), providerRequest, NOW));
        when(approvals.listPending()).thenReturn(ImmutableList.of(approval));
        show(task, turn);
        assertThat(reader.current()).singleElement().satisfies(item -> {
            assertThat(item.status()).isEqualTo(Status.WAITING);
            assertThat(item.expiresAt()).isEmpty();
        });
        link(task, developmentPullRequest("merged"));
        assertThat(reader.current()).singleElement().extracting(RunningTask::status).isEqualTo(Status.WAITING);
        show(task, turn(task, NOW));
        assertThat(reader.current()).singleElement().extracting(RunningTask::status).isEqualTo(Status.RUNNING);
    }

    @Test
    void keepsAutomationAndUnverifiedCleanupVisible()
    {
        AgentTask task = task(true);
        AgentTurn finished = turn(task, NOW.minus(Duration.ofHours(10))).finish(TurnState.COMPLETED, AgentMetrics.empty(), Optional.empty(), NOW.minus(Duration.ofHours(9)));
        show(task.withDevelopmentContinuation(true, NOW), finished);
        assertThat(reader.current()).singleElement().satisfies(item -> {
            assertThat(item.status()).isEqualTo(Status.RUNNING);
            assertThat(item.expiresAt()).isEmpty();
        });
        show(task.claimWorktreeMutation(WorktreeMutationClaim.recovery("launch", NOW), NOW), finished);
        assertThat(reader.current()).singleElement().satisfies(item -> {
            assertThat(item.status()).isEqualTo(Status.BLOCKED);
            assertThat(item.expiresAt()).isEmpty();
        });
        show(task.claimWorktreeMutation(WorktreeMutationClaim.turn(finished.id(), NOW), NOW), finished);
        assertThat(reader.current()).singleElement().extracting(RunningTask::status).isEqualTo(Status.RUNNING);
    }

    @Test
    void routesReviewsAndWaitsForTheWholeRun()
    {
        AgentTask task = task(false);
        AgentTurn finished = turn(task, NOW.minusSeconds(60)).finish(TurnState.COMPLETED, AgentMetrics.empty(), Optional.empty(), NOW.minusSeconds(10));
        AgentReview review = pullRequestReview("review", "workspace", "owner/repo", 42, task.id().toString(), NOW);
        when(reviews.findReviewByTask(task.id().toString())).thenReturn(Optional.of(review));
        ReviewRun run = new ReviewRun("run", review.id(), 1, ReviewRun.Scope.FULL, "main", "base", "base", "head", Optional.empty(), Optional.empty(),
                ImmutableList.of(), ImmutableList.of(), ImmutableList.of(finished.id().toString()), ReviewRun.State.RUNNING,
                Optional.empty(), Optional.empty(), ImmutableList.of(ReviewStep.initial()), false,
                ImmutableMap.of(), ImmutableMap.of(), ImmutableList.of(), Optional.empty(), 0, NOW.minusSeconds(60), NOW.minusSeconds(10), Optional.empty());
        showRun(run);
        show(task, finished);
        assertThat(reader.current()).singleElement().satisfies(item -> {
            assertThat(item.kind()).isEqualTo(Kind.REVIEW);
            assertThat(item.targetId()).isEqualTo("review");
            assertThat(item.title()).isEqualTo(task.title());
            assertThat(item.pullRequestNumber()).hasValue(42);
            assertThat(item.branch()).isEmpty();
            assertThat(item.status()).isEqualTo(Status.RUNNING);
            assertThat(item.expiresAt()).isEmpty();
        });
        showRun(run.ended(ReviewRun.State.ACCEPTED, Optional.empty(), NOW));
        assertThat(reader.current()).singleElement().satisfies(item -> {
            assertThat(item.status()).isEqualTo(Status.COMPLETED);
            assertThat(item.expiresAt()).contains(NOW.plus(Duration.ofHours(8)));
        });
        showRun(run.ended(ReviewRun.State.INCOMPLETE, Optional.empty(), NOW));
        assertThat(reader.current()).singleElement().extracting(RunningTask::status).isEqualTo(Status.FAILED);

        PullRequest pullRequest = new PullRequest(7, "owner/repo", 42, "Add read support for deletion vectors", "author", "https://github.com/owner/repo/pull/42", NOW, NOW,
                PullRequest.Origin.AUTHORED, ImmutableList.of(), ImmutableMap.of(), false, null, null, null, ImmutableList.of(), PullRequestDetail.CiStatus.PASSING, 0, 0, 0,
                "open", null, null, true, "clean", NOW, "author/deletion-vectors", null, NOW, null, null);
        when(details.workflowPulls(ImmutableSet.of(task.id().toString()))).thenReturn(ImmutableMap.of(task.id().toString(), new WorkflowPull(42, NOW)));
        when(pullRequests.findByHostingRepository(12L, ImmutableSet.of(42))).thenReturn(ImmutableMap.of(42, pullRequest));
        when(reviews.findReviewByTask(task.id().toString())).thenReturn(Optional.of(review.withPullRequest(42, OptionalLong.of(7), NOW)));
        assertThat(reader.current()).singleElement().satisfies(item -> {
            assertThat(item.title()).isEqualTo("Add read support for deletion vectors");
            assertThat(item.branch()).contains("author/deletion-vectors");
        });
        // Every run's stored diff and evidence stay unparsed; only the latest run's state is read.
        verify(reviews, never()).listRuns(anyString());
    }

    @Test
    void keepsTheReviewTitleWhenTheSourceTaskHasAPullRequest()
    {
        AgentTask task = created(TaskId.random(), Optional.of("workspace"), false, "Review: Handle time zones", AgentLaneId.CODEX_CLI,
                new RepositoryIdentity("owner", "repo"), Path.of("/tmp/running-task"), AgentPermissionPolicy.AUTO, NOW);
        String id = task.id().toString();
        when(reviews.findReviewByTask(id)).thenReturn(Optional.of(openReview("review", "workspace", "upstream/repo", OptionalInt.of(42), id, Optional.of("source"), NOW)));
        when(details.workflowPulls(ImmutableSet.of(id))).thenReturn(ImmutableMap.of(id, new WorkflowPull(42, NOW)));
        when(pullRequests.findByHostingRepository(12L, ImmutableSet.of(42))).thenReturn(ImmutableMap.of(42, developmentPullRequest("open")));
        show(task, turn(task, NOW));
        assertThat(reader.current()).singleElement().satisfies(row -> {
            assertThat(row.title()).isEqualTo("Review: Handle time zones");
            assertThat(row.pullRequestTitle()).contains("Fix the connector");
        });
    }

    @Test
    void aReviewStartedBeforePublicationSharesItsSourceTasksPullRequest()
    {
        Instant earlier = NOW.minus(Duration.ofDays(2));
        AgentTask source = task(true);
        AgentTask task = task(false).fail("Stopped", earlier, NOW.plus(Duration.ofDays(7)));
        AgentReview review = openReview("review", "workspace", "upstream/repo", OptionalInt.empty(), task.id().toString(), Optional.of(source.id().toString()), earlier);
        when(tasks.listByWorkspace("workspace")).thenReturn(ImmutableList.of(source, task));
        when(reviews.listReviews("workspace")).thenReturn(ImmutableList.of(review));
        when(reviews.findReviewByTask(task.id().toString())).thenReturn(Optional.of(review));
        when(turns.findLatest(ImmutableSet.of(source.id(), task.id()))).thenReturn(ImmutableMap.of(source.id(), turn(source, NOW), task.id(), finished(task, earlier)));
        link(source, developmentPullRequest("open"));

        assertThat(reader.current()).hasSize(2).allSatisfy(row -> {
            assertThat(row.pullRequestNumber()).hasValue(42);
            assertThat(row.pullRequestTitle()).contains("Fix the connector");
            assertThat(row.expiresAt()).isEmpty();
        });
    }

    @Test
    void countsARunningReviewFromItsRunRatherThanTheLastReviewsTurn()
    {
        AgentTask task = task(false);
        Instant lastWeek = NOW.minus(Duration.ofDays(6));
        AgentTurn earlier = turn(task, lastWeek).finish(TurnState.COMPLETED, AgentMetrics.empty(), Optional.empty(), lastWeek.plusSeconds(180));
        AgentReview review = pullRequestReview("review", "workspace", "owner/repo", 42, task.id().toString(), lastWeek);
        when(reviews.findReviewByTask(task.id().toString())).thenReturn(Optional.of(review));
        // The re-review's run is saved a few seconds before its first turn.
        ReviewRun run = new ReviewRun("run", review.id(), 2, ReviewRun.Scope.INCREMENTAL, "main", "base", "base", "head", Optional.empty(), Optional.empty(),
                ImmutableList.of(), ImmutableList.of(), ImmutableList.of(), ReviewRun.State.RUNNING,
                Optional.empty(), Optional.empty(), ImmutableList.of(ReviewStep.initial()), false,
                ImmutableMap.of(), ImmutableMap.of(), ImmutableList.of(), Optional.empty(), 0, NOW.minusSeconds(4), NOW.minusSeconds(4), Optional.empty());
        showRun(run);
        show(task, earlier);
        assertThat(reader.current()).singleElement().satisfies(item -> {
            assertThat(item.status()).isEqualTo(Status.RUNNING);
            assertThat(item.startedAt()).isEqualTo(NOW.minusSeconds(4));
        });
        // Its follow-up turns keep the run's start.
        show(task, turn(task, NOW));
        assertThat(reader.current()).singleElement().extracting(RunningTask::startedAt).isEqualTo(NOW.minusSeconds(4));
    }

    @Test
    void waitsForQueuedHandoffsButDoesNotKeepIdlePausedQueuesForever()
    {
        AgentTask task = task(true);
        AgentTurn finished = turn(task, NOW.minusSeconds(60)).finish(TurnState.COMPLETED, AgentMetrics.empty(), Optional.empty(), NOW);
        QueuedAgentInput input = QueuedAgentInput.queued(QueuedInputId.random(), task.id(), 1, "next-message", new BlobRef("input.txt", "text/plain", 4), "Next", SETTINGS, NOW);
        show(task, finished);
        when(queues.listQueued(task.id())).thenReturn(ImmutableList.of(input));
        assertThat(reader.current()).singleElement().satisfies(item -> {
            assertThat(item.status()).isEqualTo(Status.RUNNING);
            assertThat(item.expiresAt()).isEmpty();
        });
        when(queues.listQueued(task.id())).thenReturn(ImmutableList.of(input.paused("Please resume", NOW)));
        assertThat(reader.current()).singleElement().satisfies(item -> {
            assertThat(item.status()).isEqualTo(Status.COMPLETED);
            assertThat(item.expiresAt()).contains(NOW.plus(Duration.ofHours(8)));
        });
    }

    @Test
    void opensStandaloneCiOnItsPullRequestAndRetainsItsActualFinishTime()
    {
        AgentTask task = task(false);
        String sha = "a".repeat(40);
        RepoRef repo = new RepoRef("owner", "repo");
        CiAutofixRun run = CiAutofixRun.create(CiAutofixRunId.random(), "ci", new CiAutofixRun.Scope(new PullRequestRef("owner", "repo", 42), repo,
                "workspace", repo, "user", "feature", "main", "codex", Optional.empty()), sha, sha, sha,
                new CiAutofixRun.Authorization(NOW), NOW);
        show(task, turn(task, NOW));
        when(ciFixes.findByAgentTaskId(task.id().toString())).thenReturn(Optional.of(run));
        assertThat(reader.current()).singleElement().satisfies(item -> {
            assertThat(item.kind()).isEqualTo(Kind.CI_FIX);
            assertThat(item.targetId()).isEqualTo("42");
            assertThat(item.pullRequestNumber()).hasValue(42);
            assertThat(item.branch()).contains("feature");
            assertThat(item.status()).isEqualTo(Status.RUNNING);
        });
        when(ciFixes.findByAgentTaskId(task.id().toString())).thenReturn(Optional.of(run.finish(CiAutofixRun.FinishReason.GREEN, "Passed", NOW)));
        assertThat(reader.current()).singleElement().satisfies(item -> {
            assertThat(item.status()).isEqualTo(Status.COMPLETED);
            assertThat(item.expiresAt()).contains(NOW.plus(Duration.ofHours(8)));
        });
    }

    @Test
    void keepsADevelopmentTaskRunningWhileItsCiRunWatchesThePullRequest()
    {
        AgentTask task = task(true);
        CiAutofixRun run = developmentCi(task);
        show(task, turn(task, NOW.minusSeconds(60)).finish(TurnState.COMPLETED, AgentMetrics.empty(), Optional.empty(), NOW));
        when(ciFixes.listByParentTaskId(task.id().toString())).thenReturn(ImmutableList.of(run));
        assertThat(reader.current()).singleElement().satisfies(item -> {
            assertThat(item.kind()).isEqualTo(Kind.TASK);
            assertThat(item.status()).isEqualTo(Status.RUNNING);
            assertThat(item.expiresAt()).isEmpty();
        });
        when(ciFixes.listByParentTaskId(task.id().toString())).thenReturn(ImmutableList.of(run.pause(CiAutofixRun.PauseReason.TURN_FAILED, "Paused", NOW)));
        assertThat(reader.current()).singleElement().extracting(RunningTask::status).isEqualTo(Status.WAITING);
        when(ciFixes.listByParentTaskId(task.id().toString())).thenReturn(ImmutableList.of(run.finish(CiAutofixRun.FinishReason.GREEN, "Passed", NOW)));
        assertThat(reader.current()).singleElement().satisfies(item -> {
            assertThat(item.status()).isEqualTo(Status.COMPLETED);
            assertThat(item.expiresAt()).contains(NOW.plus(Duration.ofHours(8)));
        });
    }

    @Test
    void mergedPullRequestStopsAnIdleCiWatchFromKeepingItsTaskLive()
    {
        AgentTask task = task(true);
        Instant ended = NOW.minusSeconds(60);
        show(task, finished(task, ended));
        CiAutofixRun run = developmentCi(task);
        CiAutofixRun paused = run.pause(CiAutofixRun.PauseReason.RERUN_UNAVAILABLE, "Cannot rerun checks", NOW);
        when(ciFixes.listByParentTaskId(task.id().toString())).thenReturn(ImmutableList.of(paused));
        link(task, developmentPullRequest("open"));
        assertThat(reader.current()).singleElement().extracting(RunningTask::status).isEqualTo(Status.WAITING);

        link(task, developmentPullRequest("merged"));
        assertThat(reader.current()).singleElement().satisfies(item -> {
            assertThat(item.pullRequestNumber()).hasValue(42);
            assertThat(item.status()).isEqualTo(Status.COMPLETED);
            assertThat(item.endedAt()).contains(ended);
            assertThat(item.expiresAt()).contains(ended.plus(Duration.ofHours(8)));
        });
        when(ciFixes.listByParentTaskId(task.id().toString())).thenReturn(ImmutableList.of(run));
        assertThat(reader.current()).singleElement().extracting(RunningTask::status).isEqualTo(Status.COMPLETED);

        CiAutofixRun rebase = run.linkBranchRebase("rebase", NOW).pause(CiAutofixRun.PauseReason.REBASE_PAUSED, "Resolve conflicts", NOW);
        when(ciFixes.listByParentTaskId(task.id().toString())).thenReturn(ImmutableList.of(rebase));
        assertThat(reader.current()).singleElement().extracting(RunningTask::status).isEqualTo(Status.WAITING);
    }

    private static CiAutofixRun developmentCi(AgentTask task)
    {
        String sha = "a".repeat(40);
        RepoRef repo = new RepoRef("owner", "repo");
        return CiAutofixRun.create(CiAutofixRunId.random(), "ci", new CiAutofixRun.Scope(new PullRequestRef("owner", "repo", 42), repo,
                "workspace", repo, "user", "feature", "main", "codex", Optional.of(task.id().toString())), sha, sha, sha,
                new CiAutofixRun.Authorization(NOW), NOW);
    }

    @Test
    void linksADevelopmentTaskToThePullRequestItOwns()
    {
        AgentTask task = task(true);
        show(task, turn(task, NOW.minusSeconds(30)));
        assertThat(reader.current()).singleElement().satisfies(item -> assertThat(item.pullRequestNumber()).isEmpty());
        link(task, developmentPullRequest("open"));
        assertThat(reader.current()).singleElement().satisfies(item -> assertThat(item.pullRequestNumber()).hasValue(42));
    }

    private void link(AgentTask task, PullRequest pull)
    {
        when(ownership.linkedPullRequests("workspace", ImmutableList.of(task))).thenReturn(ImmutableMap.of(task.id().toString(), pull));
    }

    private static PullRequest developmentPullRequest(String state)
    {
        Instant mergedAt = state.equals("merged") ? NOW : null;
        return new PullRequest(7, "owner/repo", 42, "Fix the connector", "author", "https://github.com/owner/repo/pull/42", NOW, NOW,
                PullRequest.Origin.AUTHORED, ImmutableList.of(), ImmutableMap.of(), false, null, null, null, ImmutableList.of(), PullRequestDetail.CiStatus.FAILING,
                1, 1, 1, state, mergedAt, mergedAt, true, "clean", NOW, "feature", null, NOW, null, null);
    }

    @Test
    void excludesInternalTasksWithNoUserFacingDestination()
    {
        AgentTask task = task(false);
        show(task, turn(task, NOW));
        assertThat(reader.current()).isEmpty();
    }

    @Test
    void namesTheAgentByItsLane()
    {
        assertThat(RunningTask.agent(AgentLaneId.CODEX_CLI)).isEqualTo("Codex");
        assertThat(RunningTask.agent(new AgentLaneId(AgentLaneId.CODEX_ACCOUNT_PREFIX + "work"))).isEqualTo("Codex");
        assertThat(RunningTask.agent(AgentLaneId.CLAUDE_CLI)).isEqualTo("Claude");
        assertThat(RunningTask.agent(new AgentLaneId(AgentLaneId.CLAUDE_ACCOUNT_PREFIX + "work"))).isEqualTo("Claude");
        assertThat(RunningTask.agent(new AgentLaneId("deepseek-key-1"))).isEqualTo("DeepSeek");
    }

    @Test
    void aSplitTaskAndItsSourceShareOneClockAndLeaveTogether()
    {
        AgentTask source = task(true);
        AgentTask fix = task(true);
        AgentTask other = task(true);
        // The source's own eight hours ended long ago; its fix still runs.
        AgentTurn sourceTurn = finished(source, NOW.minus(Duration.ofHours(10)));
        AgentTurn otherTurn = finished(other, NOW.minus(Duration.ofHours(9)));
        when(tasks.listByWorkspace("workspace")).thenReturn(ImmutableList.of(source, fix, other));
        when(related.links("workspace")).thenReturn(ImmutableList.of(link(source, fix, false)));
        when(turns.findLatest(ImmutableSet.of(source.id(), fix.id(), other.id())))
                .thenReturn(ImmutableMap.of(source.id(), sourceTurn, fix.id(), turn(fix, NOW.minusSeconds(60)), other.id(), otherTurn));

        assertThat(reader.current()).extracting(RunningTask::id, RunningTask::parentId, RunningTask::expiresAt).containsExactlyInAnyOrder(
                tuple(source.id().toString(), Optional.empty(), Optional.empty()),
                tuple(fix.id().toString(), Optional.of(source.id().toString()), Optional.empty()));

        Instant fixEnded = NOW.minus(Duration.ofHours(1));
        when(turns.findLatest(ImmutableSet.of(source.id(), fix.id(), other.id())))
                .thenReturn(ImmutableMap.of(source.id(), sourceTurn, fix.id(), finished(fix, fixEnded), other.id(), otherTurn));
        assertThat(reader.current()).allSatisfy(row -> assertThat(row.expiresAt()).contains(fixEnded.plus(Duration.ofHours(8))))
                .extracting(RunningTask::id, RunningTask::endedAt)
                .containsExactlyInAnyOrder(tuple(source.id().toString(), Optional.of(NOW.minus(Duration.ofHours(10)))), tuple(fix.id().toString(), Optional.of(fixEnded)));

        when(clock.instant()).thenReturn(fixEnded.plus(Duration.ofHours(8)));
        assertThat(reader.current()).isEmpty();
    }

    @Test
    void aFinishedSourceStillHeadsItsLiveFix()
    {
        // The source stopped two days ago, so its own eight hours are long over.
        Instant later = NOW.plus(Duration.ofDays(2));
        when(clock.instant()).thenReturn(later);
        AgentTask source = task(true).fail("Stopped", NOW, NOW.plus(Duration.ofDays(7)));
        AgentTask fix = task(true);
        when(tasks.listByWorkspace("workspace")).thenReturn(ImmutableList.of(source, fix));
        when(related.links("workspace")).thenReturn(ImmutableList.of(link(source, fix, false)));
        when(turns.findLatest(ImmutableSet.of(fix.id(), source.id())))
                .thenReturn(ImmutableMap.of(fix.id(), turn(fix, later.minusSeconds(60)), source.id(), finished(source, NOW)));

        assertThat(reader.current()).extracting(RunningTask::id).containsExactlyInAnyOrder(source.id().toString(), fix.id().toString());
    }

    @Test
    void pinnedTasksComeBackWhateverTheirAge()
    {
        AgentTask task = task(true);
        show(task, finished(task, NOW.minus(Duration.ofDays(3))));

        assertThat(reader.current()).isEmpty();
        assertThat(reader.current(ImmutableSet.of(task.id().toString()), ImmutableSet.of(), Duration.ofDays(2))).singleElement()
                .satisfies(row -> assertThat(row.expiresAt()).contains(NOW.minus(Duration.ofDays(3)).plus(Duration.ofHours(8))));
    }

    @Test
    void rowsNameTheModelIssueTicketAndAWaitForAMerge()
    {
        AgentTask source = task(true, new AgentTaskDefaults(Optional.of("gpt-5.6-codex"), Optional.empty(), AgentPermissionPolicy.AUTO));
        AgentTask fix = task(true);
        when(tasks.listByWorkspace("workspace")).thenReturn(ImmutableList.of(source, fix));
        when(turns.findLatest(ImmutableSet.of(source.id(), fix.id())))
                .thenReturn(ImmutableMap.of(source.id(), finished(source, NOW.minusSeconds(60)), fix.id(), turn(fix, NOW.minusSeconds(30))));
        RelatedWorkspaceWork.Link link = link(source, fix, true);
        when(related.links("workspace")).thenReturn(ImmutableList.of(link));
        when(related.waiting("workspace")).thenReturn(ImmutableList.of(link));
        when(models.modelLabel(new AgentLaneId("codex"), "gpt-5.6-codex")).thenReturn("GPT-5.6 Codex");
        when(issues.findByTaskId(source.id().toString())).thenReturn(Optional.of(new IssueTask(source.id().toString(), "workspace",
                new HostedIssueSource("github.com", 31, "upstream/repo", 31, "https://github.com/upstream/repo/issues/31", "Dates before 1970", "", NOW), Optional.empty(), NOW)));
        when(jiraIssues.findByTaskId(fix.id().toString())).thenReturn(Optional.of(new JiraIssueTask(fix.id().toString(), "workspace",
                new JiraIssueSource("jira", "cloud", "10007", "DEMO-7", "https://example.atlassian.net/browse/DEMO-7", "Date docs", "", NOW), "Fix it", NOW)));

        when(handoffs.all()).thenReturn(ImmutableList.of(new SlackHandoff("slack:C1:1.2", fix.id().toString(), Optional.empty(), ImmutableList.of("Which dates fail?"),
                "Looks into dates before 1970", Optional.empty(), NOW, Optional.empty())));

        Map<String, RunningTask> rows = reader.current().stream().collect(ImmutableMap.toImmutableMap(RunningTask::id, row -> row));
        assertThat(rows.get(source.id().toString())).satisfies(row -> {
            assertThat(row.model()).contains("GPT-5.6 Codex");
            assertThat(row.issueNumber()).hasValue(31);
            assertThat(row.jiraKey()).isEmpty();
            assertThat(row.slack()).isEmpty();
            assertThat(row.waiting()).isTrue();
        });
        assertThat(rows.get(fix.id().toString())).satisfies(row -> {
            assertThat(row.model()).isEmpty();
            assertThat(row.jiraKey()).contains("DEMO-7");
            assertThat(row.slack()).contains("Looks into dates before 1970");
            assertThat(row.waiting()).isFalse();
        });
    }

    @Test
    void aTaskStartedFromHomeNamesTheWordsThatStartedIt()
    {
        AgentTask home = task(true);
        AgentTask composer = task(true);
        when(tasks.listByWorkspace("workspace")).thenReturn(ImmutableList.of(home, composer));
        when(turns.findLatest(ImmutableSet.of(home.id(), composer.id()))).thenReturn(ImmutableMap.of(home.id(), turn(home, NOW.minusSeconds(60)),
                composer.id(), turn(composer, NOW.minusSeconds(30))));
        when(homeStarts.findByTaskIds(ImmutableSet.of(home.id().toString(), composer.id().toString())))
                .thenReturn(ImmutableList.of(new HomeTaskStart(home.id().toString(), "add a metadata table for snapshot ids", NOW.minusSeconds(60))));

        Map<String, RunningTask> rows = reader.current().stream().collect(ImmutableMap.toImmutableMap(RunningTask::id, row -> row));
        assertThat(rows.get(home.id().toString()).home()).contains("add a metadata table for snapshot ids");
        assertThat(rows.get(composer.id().toString()).home()).isEmpty();
    }

    @Test
    void aSplitIntoAnotherRepositoryIsStillASubTask()
    {
        AgentTask source = task(true);
        AgentTask port = task(true);
        when(tasks.listByWorkspace("workspace")).thenReturn(ImmutableList.of(source, port));
        RelatedWorkspaceWork.Link link = link(source, port, false);
        when(related.links("workspace")).thenReturn(ImmutableList.of(new RelatedWorkspaceWork.Link(link.sourceTaskId(), link.sourceTurnId(), link.targetTaskId(),
                link.request(), link.repository(), Optional.of(WorkspaceRelationships.Kind.FORK), link.laneId(), link.defaults(), link.createdAt(), link.failure(),
                link.suggestedAt(), link.declinedAt(), link.waits(), link.waitEnded())));
        when(turns.findLatest(ImmutableSet.of(source.id(), port.id())))
                .thenReturn(ImmutableMap.of(source.id(), turn(source, NOW.minusSeconds(90)), port.id(), turn(port, NOW.minusSeconds(60))));

        assertThat(reader.current()).extracting(RunningTask::id, RunningTask::parentId).containsExactlyInAnyOrder(
                tuple(source.id().toString(), Optional.empty()),
                tuple(port.id().toString(), Optional.of(source.id().toString())));
    }

    private static RelatedWorkspaceWork.Link link(AgentTask source, AgentTask fix, boolean waits)
    {
        return new RelatedWorkspaceWork.Link(source.id().toString(), "turn", fix.id().toString(),
                new RelatedWorkspaceWork.Request("split", "workspace", RelatedWorkspaceWork.Purpose.FIX, "Fix dates before 1970",
                        Optional.empty(), Optional.empty(), Optional.empty()),
                "upstream/repo", Optional.empty(), new AgentLaneId("codex"), AgentTaskDefaults.forPermission(AgentPermissionPolicy.AUTO), NOW, Optional.empty(),
                Optional.empty(), Optional.empty(), waits, Optional.empty());
    }

    private static AgentTurn finished(AgentTask task, Instant at)
    {
        return turn(task, at.minusSeconds(60)).finish(TurnState.COMPLETED, AgentMetrics.empty(), Optional.empty(), at);
    }

    private void show(AgentTask task, AgentTurn turn)
    {
        when(tasks.listByWorkspace("workspace")).thenReturn(ImmutableList.of(task));
        when(turns.findLatest(ImmutableSet.of(task.id()))).thenReturn(ImmutableMap.of(task.id(), turn));
    }

    private void showRun(ReviewRun run)
    {
        when(reviews.summarizeRuns(ImmutableSet.of("review"))).thenReturn(ImmutableMap.of("review",
                new ReviewRunOverview(run.active(), run.scope(), 0, 0, 0, 0, run.state(), run.createdAt(), run.endedAt())));
    }

    private static AgentTask task(boolean interactive)
    {
        return task(interactive, AgentTaskDefaults.forPermission(AgentPermissionPolicy.AUTO));
    }

    private static AgentTask task(boolean interactive, AgentTaskDefaults defaults)
    {
        return created(TaskId.random(), Optional.of("workspace"), interactive, "Fix the connector", new AgentLaneId("codex"),
                new RepositoryIdentity("owner", "repo"), Path.of("/tmp/running-task"), defaults, NOW.minus(Duration.ofDays(7)));
    }

    private static AgentTurn turn(AgentTask task, Instant at)
    {
        return AgentTurn.accepted(TurnId.random(), task.id(), "request", SETTINGS, at)
                .markDeliveryStarted(at).running(new ProviderTurnRef("provider-" + at), Optional.empty());
    }
}
