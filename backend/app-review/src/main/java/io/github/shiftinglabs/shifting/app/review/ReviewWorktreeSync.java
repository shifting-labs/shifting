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
package io.github.shiftinglabs.shifting.app.review;

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskService;
import io.github.shiftinglabs.shifting.agent.core.AgentTurnService;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TaskState;
import io.github.shiftinglabs.shifting.agent.core.TaskWorktree;
import io.github.shiftinglabs.shifting.agent.core.WorktreeService;
import io.github.shiftinglabs.shifting.agent.core.WorktreeSnapshot;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTurnStore;
import io.github.shiftinglabs.shifting.app.git.ReviewExperiments;
import io.github.shiftinglabs.shifting.app.git.command.GitCommandRunner;
import io.github.shiftinglabs.shifting.app.review.AgentReviewProjection.WorktreeSyncView;
import io.github.shiftinglabs.shifting.app.service.credentials.CredentialService;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestRead;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestRefreshService;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestService;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceRepositoryContext;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceRepositoryService;
import io.github.shiftinglabs.shifting.core.domain.PullRequestDetail;
import io.github.shiftinglabs.shifting.core.review.AgentReview;
import io.github.shiftinglabs.shifting.core.review.AgentReviewStore;
import io.github.shiftinglabs.shifting.core.review.ReviewConflictException;
import io.github.shiftinglabs.shifting.core.review.ReviewRun;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import static com.google.common.base.Preconditions.checkState;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static io.github.shiftinglabs.shifting.app.review.ReviewSnapshots.GIT_OPERATION_PATHS;
import static io.github.shiftinglabs.shifting.app.utils.Locks.withLock;
import static io.github.shiftinglabs.shifting.core.domain.Checks.abbreviate;
import static io.github.shiftinglabs.shifting.core.domain.Checks.isSha;
import static java.util.Objects.requireNonNull;

/** Catches up a review checkout and reports its blockers using the existing review lock and task mutation claim. */
final class ReviewWorktreeSync
{
    private static final Logger log = LoggerFactory.getLogger(ReviewWorktreeSync.class);

    private final Map<String, SyncFailure> syncFailures = new ConcurrentHashMap<>();
    private final AgentReviewStore store;
    private final AgentTaskService tasks;
    private final AgentTurnService turns;
    private final AgentTurnStore turnStore;
    private final WorkspaceRepositoryService repositories;
    private final WorktreeService worktrees;
    private final GitCommandRunner git;
    private final ReviewExperiments experiments;
    private final PullRequestService pullRequests;
    private final PullRequestRefreshService refresh;
    private final CredentialService credentials;
    private final ReviewLocks locks;
    private final ReviewSnapshots snapshots;
    private final Clock clock;

    ReviewWorktreeSync(
            AgentReviewStore store,
            AgentTaskService tasks,
            AgentTurnService turns,
            AgentTurnStore turnStore,
            WorkspaceRepositoryService repositories,
            WorktreeService worktrees,
            GitCommandRunner git,
            ReviewExperiments experiments,
            PullRequestService pullRequests,
            PullRequestRefreshService refresh,
            CredentialService credentials,
            ReviewLocks locks,
            ReviewSnapshots snapshots,
            Clock clock)
    {
        this.store = requireNonNull(store, "store is null");
        this.tasks = requireNonNull(tasks, "tasks is null");
        this.turns = requireNonNull(turns, "turns is null");
        this.turnStore = requireNonNull(turnStore, "turnStore is null");
        this.repositories = requireNonNull(repositories, "repositories is null");
        this.worktrees = requireNonNull(worktrees, "worktrees is null");
        this.git = requireNonNull(git, "git is null");
        this.experiments = requireNonNull(experiments, "experiments is null");
        this.pullRequests = requireNonNull(pullRequests, "pullRequests is null");
        this.refresh = requireNonNull(refresh, "refresh is null");
        this.credentials = requireNonNull(credentials, "credentials is null");
        this.locks = requireNonNull(locks, "locks is null");
        this.snapshots = requireNonNull(snapshots, "snapshots is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    /** Network work stays outside the review/task locks; only a still-current target may move the checkout. */
    void catchUpWorkingCopy(String reviewId)
    {
        Optional<AgentReview> stored = store.findReview(reviewId);
        if (stored.isEmpty() || !remoteReview(stored.orElseThrow())) {
            syncFailures.remove(reviewId);
            return;
        }
        AgentReview review = stored.orElseThrow();
        String target = review.observedHeadSha().orElseThrow();
        try {
            AgentTask task = tasks.get(TaskId.valueOf(review.taskId()));
            List<ReviewRun> runs = store.listRuns(reviewId);
            if (syncBusy(task, runs)) {
                return;
            }
            if (review.worktreeHeadSha().equals(Optional.of(target)) && checkoutHead(task).equals(Optional.of(target))) {
                return;
            }
            CheckoutState checkout = checkoutState(task);
            if (syncBlocker(review, task, runs, checkout).isPresent()) {
                return;
            }
            WorkspaceRepositoryContext workspace = repositories.requireReadyRepository(review.workspaceId());
            if (!fetchReviewHead(review, workspace).equals(target)) {
                refresh.refreshAllDetail(pullRequests.prepareRead(review.workspaceId(), review.repo(), review.number().orElseThrow()));
                return;
            }
            withLock(locks.lock(reviewId), () -> {
                AgentReview current = store.requireReview(reviewId);
                AgentTask currentTask = tasks.get(TaskId.valueOf(current.taskId()));
                if (!remoteReview(current) || !current.observedHeadSha().equals(Optional.of(target)) || syncBusy(currentTask, store.listRuns(reviewId))) {
                    return;
                }
                turns.synchronizeWorktree(currentTask.id(), currentTask.version(), claimed -> {
                    AgentReview latest = store.requireReview(reviewId);
                    checkState(remoteReview(latest) && latest.observedHeadSha().equals(Optional.of(target)), "The observed PR head changed during catch-up");
                    CheckoutState fresh = checkoutState(claimed);
                    Optional<String> blocker = syncBlocker(latest, claimed, store.listRuns(reviewId), fresh);
                    checkState(blocker.isEmpty(), "%s", blocker.orElse(""));
                    if (!fresh.head().equals(target)) {
                        TaskWorktree worktree = claimed.taskWorktree().orElseThrow();
                        experiments.synchronizeClean(worktree, fresh.head(), target, () -> {
                            checkState(store.requireReview(reviewId).observedHeadSha().equals(Optional.of(target)), "The observed PR head changed during catch-up");
                            moveCleanHead(worktree, fresh.head(), target, workspace);
                        });
                    }
                    store.updateReview(store.requireReview(reviewId).withWorktreeHead(target, Instant.now(clock)));
                });
                syncFailures.remove(reviewId);
            });
        }
        catch (RuntimeException failure) {
            syncFailures.put(reviewId, new SyncFailure(target, failure.getMessage() == null ? "Automatic catch-up could not finish" : failure.getMessage()));
            log.debug("Review {} working copy could not catch up: {}", reviewId, failure.toString());
        }
    }

    String fetchReviewHead(AgentReview review, WorkspaceRepositoryContext workspace)
    {
        String remote = workspace.pullRequestRemote();
        String headRef = "refs/shifting/review/" + review.number().orElseThrow();
        PullRequestRead route = pullRequests.prepareRead(review.workspaceId(), review.repo(), review.number().orElseThrow());
        ImmutableList.Builder<String> fetch = ImmutableList.<String>builder()
                .add("fetch", "--no-tags", "--no-recurse-submodules", "--no-write-fetch-head", remote, "+" + pullRequests.requestHeadRef(route) + ":" + headRef);
        pullRequests.findPullRequestDetail(route).map(PullRequestDetail::baseRef)
                .ifPresent(base -> fetch.add("+refs/heads/" + base + ":refs/remotes/" + remote + "/" + base));
        GitCommandRunner.Result fetched = git.run(workspace.repository(), Duration.ofMinutes(2),
                credentials.gitAuthenticationEnvironment(workspace.workspaceId(), ImmutableList.of(route.repository().httpCloneUrl().toString())), fetch.build());
        checkState(fetched.successful() && !fetched.truncated(), "Cannot fetch the latest PR commit: %s", fetched.output().strip());
        String head = snapshots.resolve(workspace.repository(), headRef);
        checkState(isSha(head), "Cannot identify the latest PR commit");
        return head;
    }

    private boolean syncBusy(AgentTask task, List<ReviewRun> runs)
    {
        return task.state() != TaskState.OPEN || task.worktreeMutationClaim().isPresent()
                || runs.stream().anyMatch(ReviewRun::active) || turnStore.findActive(task.id()).isPresent() || !turns.queued(task.id()).isEmpty();
    }

    static boolean remoteReview(AgentReview review)
    {
        return review.state() == AgentReview.State.OPEN && review.sourceTaskId().isEmpty() && review.number().isPresent() && review.observedHeadSha().isPresent();
    }

    Optional<WorktreeSyncView> view(AgentReview review, AgentTask task, List<ReviewRun> runs)
    {
        if (!remoteReview(review)) {
            return Optional.empty();
        }
        Optional<String> head = Optional.empty();
        boolean dirty = false;
        try {
            if (checkoutHead(task).equals(review.observedHeadSha())) {
                return Optional.of(new WorktreeSyncView(WorktreeSyncView.State.CURRENT, review.observedHeadSha(), review.observedHeadSha(), false, Optional.empty()));
            }
            CheckoutState checkout = checkoutState(task);
            head = Optional.of(checkout.head());
            dirty = checkout.dirty();
            if (head.equals(review.observedHeadSha())) {
                return Optional.of(new WorktreeSyncView(WorktreeSyncView.State.CURRENT, head, review.observedHeadSha(), dirty, Optional.empty()));
            }
            if (syncBusy(task, runs)) {
                return Optional.of(new WorktreeSyncView(WorktreeSyncView.State.PENDING, head, review.observedHeadSha(), dirty,
                        Optional.of("Waiting for the review and its working copy to become idle")));
            }
            Optional<String> blocker = syncBlocker(review, task, runs, checkout);
            if (blocker.isPresent()) {
                return Optional.of(new WorktreeSyncView(WorktreeSyncView.State.BLOCKED, head, review.observedHeadSha(), dirty, blocker));
            }
            SyncFailure failure = syncFailures.get(review.id());
            if (failure != null && review.observedHeadSha().equals(Optional.of(failure.head()))) {
                return Optional.of(new WorktreeSyncView(WorktreeSyncView.State.UNAVAILABLE, head, review.observedHeadSha(), dirty, Optional.of(failure.reason())));
            }
            return Optional.of(new WorktreeSyncView(WorktreeSyncView.State.PENDING, head, review.observedHeadSha(), dirty,
                    Optional.of("Waiting to catch up with the published PR")));
        }
        catch (RuntimeException failure) {
            return Optional.of(new WorktreeSyncView(WorktreeSyncView.State.UNAVAILABLE, head, review.observedHeadSha(), dirty,
                    Optional.ofNullable(failure.getMessage()).or(() -> Optional.of("The working copy could not be inspected"))));
        }
    }

    private Optional<String> syncBlocker(AgentReview review, AgentTask task, List<ReviewRun> runs, CheckoutState checkout)
    {
        if (checkout.operation()) {
            return Optional.of("Finish the working copy's open Git operation before catching up");
        }
        if (checkout.dirty()) {
            return Optional.of("Saved local changes are preserved");
        }
        String expected = review.worktreeHeadSha().or(() -> runs.isEmpty() ? Optional.empty() : Optional.of(runs.getLast().headSha()))
                .orElseGet(() -> task.taskWorktree().orElseThrow().startCommit());
        if (!checkout.head().equals(expected) && !review.observedHeadSha().equals(Optional.of(checkout.head()))) {
            return Optional.of("Local commits are preserved");
        }
        if (experiments.hasSavedExperiment(task.taskWorktree().orElseThrow())) {
            return Optional.of("Saved private experiments are preserved");
        }
        return Optional.empty();
    }

    /**
     * HEAD while the checkout is on its review branch. Every review read inspects the checkout, and on a large repository the
     * status walk over untracked files costs most of that read; a checkout already at its target needs only HEAD. One that is not is
     * read again in full before anything moves it.
     */
    private Optional<String> checkoutHead(AgentTask task)
    {
        TaskWorktree worktree = reviewWorktree(task);
        GitCommandRunner.Result result = git.run(worktrees.shownCheckout(worktree), "rev-parse", "HEAD", "--symbolic-full-name", "HEAD");
        List<String> lines = result.successful() ? result.output().strip().lines().collect(toImmutableList()) : ImmutableList.of();
        return lines.size() == 2 && lines.getLast().equals("refs/heads/" + worktree.generatedBranch()) ? Optional.of(lines.getFirst()) : Optional.empty();
    }

    private static TaskWorktree reviewWorktree(AgentTask task)
    {
        checkState(task.worktreeRemovedAt().isEmpty(), "The review working copy is no longer available");
        return task.taskWorktree().orElseThrow(() -> new ReviewConflictException("The review has no managed working copy"));
    }

    /** One bounded status read provides actual HEAD and dirtiness without refreshing Git's index. */
    private CheckoutState checkoutState(AgentTask task)
    {
        TaskWorktree worktree = reviewWorktree(task);
        Path checkout = worktrees.ownedCheckout(worktree);
        GitCommandRunner.Result status = git.runLocalBoundedStdout(checkout, Duration.ofSeconds(2), 128 * 1024, ImmutableList.of(
                "--no-optional-locks", "-c", "core.fsmonitor=false", "-c", "core.untrackedCache=false", "status", "--porcelain=v2", "--branch", "-z",
                "--untracked-files=all", "--ignore-submodules=none"));
        checkState(status.successful() && !status.truncated(), "Cannot inspect the working copy: %s", status.output().strip());
        String head = "";
        String branch = "";
        boolean dirty = false;
        for (String entry : status.output().split("\\x00")) {
            if (entry.startsWith("# branch.oid ")) {
                head = entry.substring("# branch.oid ".length());
            }
            else if (entry.startsWith("# branch.head ")) {
                branch = entry.substring("# branch.head ".length());
            }
            else if (!entry.isEmpty() && !entry.startsWith("# ")) {
                dirty = true;
            }
        }
        checkState(isSha(head), "Cannot identify the working copy HEAD");
        checkState(branch.equals(worktree.generatedBranch()), "The working copy is on another branch");
        List<Path> operations = git.gitPaths(checkout, GIT_OPERATION_PATHS);
        checkState(operations.size() == GIT_OPERATION_PATHS.size(), "Cannot inspect the working copy's Git operations");
        return new CheckoutState(head, dirty, operations.stream().anyMatch(path -> !Files.notExists(path, LinkOption.NOFOLLOW_LINKS)));
    }

    private record CheckoutState(String head, boolean dirty, boolean operation) {}

    private record SyncFailure(String head, String reason) {}

    /**
     * Fast-forwards the generated branch to a descendant head. When the pull request history was
     * rewritten, a user action realigns the worktree from the last reviewed head. Experiments are
     * temporarily stashed and restored at the new head; unrelated local commits are refused.
     * Ignored build output survives both moves, and a head that tracks one of its paths is refused.
     */
    void moveWorktree(AgentTask task, Optional<String> reviewedHead, String headSha, WorkspaceRepositoryContext workspace)
    {
        if (!task.ownsWorktree()) {
            // The developer owns both HEAD and local edits. A shared review never synchronizes or discards them.
            return;
        }
        TaskWorktree worktree = task.taskWorktree().orElseThrow(() -> new ReviewConflictException("The review task has no managed worktree"));
        WorktreeSnapshot snapshot = worktrees.inspect(worktree);
        if (snapshot.gitOperationInProgress()) {
            throw new ReviewConflictException("The review worktree has an open Git operation; finish it before updating the review");
        }
        String expectedHead = reviewedHead.orElse(worktree.startCommit());
        if (!snapshot.head().equals(expectedHead) && !snapshot.head().equals(headSha)) {
            throw new ReviewConflictException("The review worktree has local commits on top of the reviewed head; remove them before updating the review");
        }
        try {
            experiments.synchronize(worktree, expectedHead, headSha, () -> {
                if (snapshot.head().equals(headSha)) {
                    return;
                }
                moveCleanHead(worktree, snapshot.head(), headSha, workspace);
            }).ifPresent(message -> log.info("Review task {} synchronized: {}", task.id(), message));
        }
        catch (RuntimeException failure) {
            throw new ReviewConflictException(failure.getMessage(), failure);
        }
    }

    private void moveCleanHead(TaskWorktree worktree, String previousHead, String headSha, WorkspaceRepositoryContext workspace)
    {
        GitCommandRunner.Result ancestry = git.run(workspace.repository(), "merge-base", "--is-ancestor", previousHead, headSha);
        checkState(!ancestry.truncated() && (ancestry.successful() || ancestry.exitCode() == 1), "Cannot verify the new PR commit ancestry");
        // No hooks, ignored-file overwrite, submodule recursion, or reset of private work.
        List<String> move = ancestry.successful()
                ? ImmutableList.of("-c", "core.hooksPath=/dev/null", "merge", "--ff-only", "--no-overwrite-ignore", headSha)
                : ImmutableList.of("-c", "core.hooksPath=/dev/null", "checkout", "--no-overwrite-ignore", "--no-recurse-submodules", "-B", worktree.generatedBranch(), headSha);
        GitCommandRunner.Result moved = git.run(worktree.canonicalWorktree(), move);
        checkState(moved.successful() && !moved.truncated() && worktrees.inspect(worktree).head().equals(headSha),
                "The review worktree could not be moved to %s: %s", abbreviate(headSha), moved.output().strip());
    }

    void clearFailure(String reviewId)
    {
        syncFailures.remove(reviewId);
    }
}
