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

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskDefaults;
import io.github.shiftinglabs.shifting.agent.core.RepositoryIdentity;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TaskWorktree;
import io.github.shiftinglabs.shifting.agent.core.TitleSource;
import io.github.shiftinglabs.shifting.agent.core.WorktreeService;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.AgentPermissionPolicy;
import io.github.shiftinglabs.shifting.app.companion.CompanionResultEvidence.Evidence;
import io.github.shiftinglabs.shifting.app.companion.CompanionTaskContract.Checks;
import io.github.shiftinglabs.shifting.app.companion.CompanionTaskContract.Findings;
import io.github.shiftinglabs.shifting.app.companion.CompanionTaskContract.Lines;
import io.github.shiftinglabs.shifting.app.companion.CompanionTaskContract.PullRequestRef;
import io.github.shiftinglabs.shifting.app.companion.CompanionTaskContract.RequestLabel;
import io.github.shiftinglabs.shifting.app.git.command.GitCommandRunner;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestService;
import io.github.shiftinglabs.shifting.app.workspace.TaskPullRequestOwnership;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.domain.PullRequestDetail;
import io.github.shiftinglabs.shifting.core.review.AgentReview;
import io.github.shiftinglabs.shifting.core.review.AgentReviewStore;
import io.github.shiftinglabs.shifting.core.review.ReviewFinding;
import io.github.shiftinglabs.shifting.core.review.ReviewRun;
import io.github.shiftinglabs.shifting.core.store.PullRequestStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockMakers;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;

import static io.github.shiftinglabs.shifting.agent.core.AgentTaskFixtures.created;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class TestCompanionResultEvidence
{
    private static final Instant NOW = Instant.ofEpochSecond(1_800_000_000);

    private final TaskPullRequestOwnership ownership = mock(TaskPullRequestOwnership.class);
    private final PullRequestService pullRequests = mock(PullRequestService.class);
    private final WorktreeService worktrees = mock(WorktreeService.class);
    private final GitCommandRunner git = new GitCommandRunner();
    private final AgentReviewStore reviews = mock(AgentReviewStore.class);
    private final PullRequestStore stored = mock(PullRequestStore.class);
    private final CompanionResultEvidence evidence = new CompanionResultEvidence(ownership, pullRequests, worktrees, git, reviews, stored);
    private static final PullRequestRef REFERENCE = new PullRequestRef("owner/repo", 62, "Fix the date picker");

    @Test
    void countsTheTasksOwnLinesAndCommitsWithTheLinkedPullRequestsChecks(@TempDir Path checkout)
            throws Exception
    {
        git(checkout, "init", "-q", "-b", "main");
        Files.writeString(checkout.resolve("a.txt"), "one\ntwo\n");
        git(checkout, "add", "a.txt");
        git(checkout, "commit", "-q", "-m", "start");
        String start = git.run(checkout, "rev-parse", "HEAD").output().strip();
        Files.writeString(checkout.resolve("a.txt"), "one\n2\nthree\nfour\n");
        git(checkout, "commit", "-q", "-am", "work");
        // Not committed yet, still the task's change.
        Files.writeString(checkout.resolve("b.txt"), "five\n");
        git(checkout, "add", "b.txt");
        AgentTask task = task(start);
        when(worktrees.ownedCheckout(task.taskWorktree().orElseThrow())).thenReturn(checkout);
        PullRequest pull = pull();
        when(ownership.linkedPullRequest(task)).thenReturn(Optional.of(pull));
        when(pullRequests.findPullRequestDetail("owner/repo", 62)).thenReturn(Optional.of(detail()));

        assertThat(evidence.of(task)).isEqualTo(new Evidence(Optional.of(new Checks(2, 1, 4)), Optional.of(new Lines(4, 1)), Optional.of(1), Optional.of(REFERENCE),
                Optional.empty()));
    }

    @Test
    void fallsBackToThePullRequestsLinesAndLeavesOutWhatItCannotRead()
    {
        AgentTask task = task("0".repeat(40));
        when(worktrees.ownedCheckout(task.taskWorktree().orElseThrow())).thenThrow(new IllegalStateException("removed"));
        when(ownership.linkedPullRequest(task)).thenReturn(Optional.of(pull()));
        when(pullRequests.findPullRequestDetail("owner/repo", 62)).thenReturn(Optional.empty());

        assertThat(evidence.of(task)).isEqualTo(new Evidence(Optional.empty(), Optional.of(new Lines(412, 198)), Optional.empty(), Optional.of(REFERENCE), Optional.empty()));

        when(ownership.linkedPullRequest(task)).thenReturn(Optional.empty());
        assertThat(evidence.of(task)).isEqualTo(new Evidence(Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty()));
    }

    @Test
    void aReviewTaskNamesTheReviewedPullRequestAndCountsTheFindingsThatStand()
    {
        AgentTask task = task("0".repeat(40));
        when(worktrees.ownedCheckout(task.taskWorktree().orElseThrow())).thenThrow(new IllegalStateException("removed"));
        AgentReview review = new AgentReview("review", "workspace", "owner/repo", OptionalInt.of(62), OptionalLong.empty(), task.id().toString(), Optional.empty(),
                AgentReview.State.OPEN, false, Optional.empty(), Optional.empty(), Optional.empty(), 0, NOW, NOW, Optional.empty(), Optional.empty());
        when(reviews.findReviewByTask(task.id().toString())).thenReturn(Optional.of(review));
        when(stored.findIdByRepoAndNumber("owner/repo", 62)).thenReturn(Optional.of(7L));
        when(stored.findById(7L)).thenReturn(Optional.of(pull()));
        when(reviews.listFindings("review")).thenReturn(ImmutableList.of(finding("Critical", ReviewFinding.State.OPEN, false),
                finding("critical", ReviewFinding.State.RESOLVED, false), finding("High", ReviewFinding.State.OPEN, false), finding("High", ReviewFinding.State.WITHDRAWN, false),
                finding("Low", ReviewFinding.State.OPEN, true), finding(null, ReviewFinding.State.OPEN, false)));

        Evidence found = evidence.of(task);
        assertThat(found.pullRequest()).contains(REFERENCE);
        assertThat(found.findings()).contains(new Findings(4, 2, 1, 0, 0));

        // A replay keeps the reviewed number apart from the review's own, which is empty.
        AgentReview replay = new AgentReview("review", "workspace", "owner/repo", OptionalInt.empty(), OptionalLong.empty(), task.id().toString(), Optional.empty(),
                AgentReview.State.OPEN, false, Optional.empty(), Optional.empty(), Optional.empty(), 0, NOW, NOW, Optional.empty(),
                Optional.of(new AgentReview.Replay("replay", 62, false, NOW)));
        when(reviews.findReviewByTask(task.id().toString())).thenReturn(Optional.of(replay));
        assertThat(evidence.of(task).pullRequest()).contains(REFERENCE);
    }

    @Test
    void generatedRequestsAreNamedAsTheMacsRequestCardsNameThem()
    {
        TaskId id = task("0".repeat(40)).id();
        AgentReview replay = new AgentReview("review", "workspace", "owner/repo", OptionalInt.empty(), OptionalLong.empty(), id.toString(), Optional.empty(),
                AgentReview.State.OPEN, false, Optional.empty(), Optional.empty(), Optional.empty(), 0, NOW, NOW, Optional.empty(),
                Optional.of(new AgentReview.Replay("replay", 62, false, NOW)));
        ReviewRun run = mock(ReviewRun.class, withSettings().mockMaker(MockMakers.INLINE));
        when(run.turnIds()).thenReturn(ImmutableList.of("first", "second"));
        when(run.scope()).thenReturn(ReviewRun.Scope.FULL);
        when(reviews.findReviewByTask(id.toString())).thenReturn(Optional.of(replay));
        when(reviews.listRuns("review")).thenReturn(ImmutableList.of(run));
        assertThat(evidence.label(id, "first", "Review a past change")).contains(new RequestLabel("Review changes", "owner/repo · Past change"));
        assertThat(evidence.label(id, "second", "Validate")).contains(new RequestLabel("Follow-up review", "owner/repo · Past change"));

        when(reviews.findReviewByTask(id.toString())).thenReturn(Optional.empty());
        String fix = "# Merge conflict fix request\n\nPull request: owner/repo#12\nBase branch: main\nConflicting files:\n- a.java\n- b.java\n\nRebase this task's branch";
        assertThat(evidence.label(id, "first", fix)).contains(new RequestLabel("Fix conflicts", "owner/repo#12 · onto main · 2 files"));
        assertThat(evidence.label(id, "first", "Fix the flaky date picker test")).isEmpty();
    }

    private static ReviewFinding finding(String severity, ReviewFinding.State state, boolean outdated)
    {
        return new ReviewFinding("finding-" + severity + state + outdated, "review", "run-1", 1, "Finding", "Body", Optional.empty(), Optional.ofNullable(severity),
                Optional.empty(), ImmutableList.of(), 1, state, Optional.empty(), "a".repeat(40), outdated, 0, NOW, NOW, ImmutableList.of(), ReviewFinding.Origin.AUTOMATIC,
                Optional.empty());
    }

    private void git(Path directory, String... arguments)
    {
        assertThat(git.run(directory, ImmutableList.<String>builder().add("-c", "user.name=Sample", "-c", "user.email=sample@example.com").add(arguments).build())
                .successful()).isTrue();
    }

    private static AgentTask task(String start)
    {
        TaskId id = TaskId.random();
        TaskWorktree worktree = new TaskWorktree(id, "workspace", RepositoryIdentity.valueOf("owner/repo"), Path.of("/worktrees", id.toString()), "shifting/task/" + id, start);
        return created(id, true, "Fix the date picker", TitleSource.USER, AgentLaneId.CODEX_CLI, worktree, AgentTaskDefaults.forPermission(AgentPermissionPolicy.AUTO), NOW);
    }

    private static PullRequest pull()
    {
        return new PullRequest(7, "owner/repo", 62, "Fix the date picker", "sample", "https://github.com/owner/repo/pull/62", NOW, NOW,
                PullRequest.Origin.OTHER, ImmutableList.of(), ImmutableMap.of(), false, null, null, null, ImmutableList.of(), PullRequestDetail.CiStatus.FAILING, 412, 198, 0,
                "open", null, null, true, "clean", null, "fix-date-picker", null, null, null, null);
    }

    private static PullRequestDetail detail()
    {
        return new PullRequestDetail(7, "owner/repo", 62, "Fix the date picker", "https://github.com/owner/repo/pull/62", "open", false, true, "clean",
                "sample", "", NOW, NOW, null, "main", "fix-date-picker", "abc123", "", ImmutableList.of(), ImmutableList.of(), null, ImmutableList.of(),
                412, 198, 11, 0, PullRequestDetail.CiStatus.FAILING, ImmutableList.of(),
                ImmutableList.of(new PullRequestDetail.CheckRun(1L, "test", "completed", "failure", null, "actions", "failing", NOW, NOW),
                        new PullRequestDetail.CheckRun(2L, "lint", "completed", "success", null, "actions", "successful", NOW, NOW),
                        new PullRequestDetail.CheckRun(3L, "docs", "completed", "skipped", null, "actions", "skipped", NOW, NOW),
                        new PullRequestDetail.CheckRun(4L, "build", "in_progress", null, null, "actions", null, NOW, null),
                        new PullRequestDetail.CheckRun(5L, null, "completed", "success", null, "actions", "successful", NOW, NOW)),
                ImmutableList.of(), true);
    }
}
