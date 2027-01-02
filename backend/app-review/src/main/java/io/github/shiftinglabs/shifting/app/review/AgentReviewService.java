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
import com.google.common.collect.ImmutableMap;
import com.google.common.util.concurrent.Striped;
import io.github.shiftinglabs.shifting.agent.core.AgentApprovalService;
import io.github.shiftinglabs.shifting.agent.core.AgentCompletionService;
import io.github.shiftinglabs.shifting.agent.core.AgentConflictException;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskDefaults;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskNotFoundException;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskService;
import io.github.shiftinglabs.shifting.agent.core.AgentTurn;
import io.github.shiftinglabs.shifting.agent.core.AgentTurnService;
import io.github.shiftinglabs.shifting.agent.core.CompleteAgentTaskCommand;
import io.github.shiftinglabs.shifting.agent.core.CreateAgentTaskCommand;
import io.github.shiftinglabs.shifting.agent.core.QueuedAgentInput;
import io.github.shiftinglabs.shifting.agent.core.QueuedInputId;
import io.github.shiftinglabs.shifting.agent.core.StartAgentTurnCommand;
import io.github.shiftinglabs.shifting.agent.core.TaskBranches;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TaskState;
import io.github.shiftinglabs.shifting.agent.core.TaskWorktree;
import io.github.shiftinglabs.shifting.agent.core.UpdateAgentTaskDefaultsCommand;
import io.github.shiftinglabs.shifting.agent.core.WorktreeMutationClaim;
import io.github.shiftinglabs.shifting.agent.core.WorktreeService;
import io.github.shiftinglabs.shifting.agent.core.WorktreeSnapshot;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTurnStore;
import io.github.shiftinglabs.shifting.agent.core.store.QueuedInputStore;
import io.github.shiftinglabs.shifting.agent.spi.AgentCapabilities;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.AgentPermissionPolicy;
import io.github.shiftinglabs.shifting.agent.spi.AgentProviderUnavailableException;
import io.github.shiftinglabs.shifting.app.agent.runtime.InputDelivery;
import io.github.shiftinglabs.shifting.app.agent.runtime.LaneAgents;
import io.github.shiftinglabs.shifting.app.agent.runtime.WorkflowAgentTasks;
import io.github.shiftinglabs.shifting.app.discussion.TaskDiscussionService;
import io.github.shiftinglabs.shifting.app.git.ReviewExperiments;
import io.github.shiftinglabs.shifting.app.git.command.GitCommandRunner;
import io.github.shiftinglabs.shifting.app.git.command.GitText;
import io.github.shiftinglabs.shifting.app.review.ReviewSnapshots.Snapshot;
import io.github.shiftinglabs.shifting.app.service.credentials.CredentialService;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestRead;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestRefreshService;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestService;
import io.github.shiftinglabs.shifting.app.service.settings.AgentModelSetting;
import io.github.shiftinglabs.shifting.app.service.settings.AgentModelType;
import io.github.shiftinglabs.shifting.app.service.settings.ModelSettingsService;
import io.github.shiftinglabs.shifting.app.workspace.TaskPullRequestOwnership;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceHostingService;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceRepositoryContext;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceRepositoryService;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.domain.PullRequestDetail;
import io.github.shiftinglabs.shifting.core.domain.PullRequestTask;
import io.github.shiftinglabs.shifting.core.review.AgentReview;
import io.github.shiftinglabs.shifting.core.review.AgentReviewStore;
import io.github.shiftinglabs.shifting.core.review.ReviewAnchor;
import io.github.shiftinglabs.shifting.core.review.ReviewCandidate;
import io.github.shiftinglabs.shifting.core.review.ReviewCandidateCheck;
import io.github.shiftinglabs.shifting.core.review.ReviewCandidateValidation;
import io.github.shiftinglabs.shifting.core.review.ReviewCommit;
import io.github.shiftinglabs.shifting.core.review.ReviewConflictException;
import io.github.shiftinglabs.shifting.core.review.ReviewFinding;
import io.github.shiftinglabs.shifting.core.review.ReviewInvalidRequestException;
import io.github.shiftinglabs.shifting.core.review.ReviewInvestigation;
import io.github.shiftinglabs.shifting.core.review.ReviewMessage;
import io.github.shiftinglabs.shifting.core.review.ReviewRun;
import io.github.shiftinglabs.shifting.core.review.ReviewStep;
import io.github.shiftinglabs.shifting.core.review.ReviewValidation;
import io.github.shiftinglabs.shifting.core.store.PullRequestStore;
import io.github.shiftinglabs.shifting.core.store.PullRequestTaskStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.Lock;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static io.github.shiftinglabs.shifting.agent.core.SentWords.untyped;
import static io.github.shiftinglabs.shifting.agent.spi.AgentProviderStatus.Readiness.TEMPORARILY_UNAVAILABLE;
import static io.github.shiftinglabs.shifting.app.review.AgentReviewService.CompletionAction.ACCEPT;
import static io.github.shiftinglabs.shifting.app.review.AgentReviewService.CompletionAction.COLLECT_EVIDENCE;
import static io.github.shiftinglabs.shifting.app.review.AgentReviewService.CompletionAction.INCOMPLETE_COVERAGE;
import static io.github.shiftinglabs.shifting.app.review.AgentReviewService.CompletionAction.INCOMPLETE_REPORT;
import static io.github.shiftinglabs.shifting.app.review.AgentReviewService.CompletionAction.REPAIR;
import static io.github.shiftinglabs.shifting.app.review.AgentReviewService.CompletionAction.VALIDATE;
import static io.github.shiftinglabs.shifting.app.review.ReviewWorktreeSync.remoteReview;
import static io.github.shiftinglabs.shifting.app.utils.Locks.withLock;
import static io.github.shiftinglabs.shifting.core.domain.Checks.abbreviate;
import static io.github.shiftinglabs.shifting.core.domain.Failures.runEach;
import static java.util.Objects.requireNonNull;

/**
 * The one application service that owns private pull-request reviews: their agent task, runs,
 * summaries, findings and discussions. Publication is the user's and lives in
 * {@link ReviewPublicationService}, as the user's questions, messages and finding decisions live in
 * {@link ReviewFindingService}; task execution stays in the agent service.
 */
@Service
public class AgentReviewService
{
    private static final Logger log = LoggerFactory.getLogger(AgentReviewService.class);
    /** Every table a listed projection reads apart from pull request rows; a new read in {@code projection} needs its table here. */
    public static final List<String> LIST_TABLES = ImmutableList.of("agent_review", "agent_review_run", "agent_review_finding", "agent_review_message",
            "agent_task", "agent_turn", "agent_approval", "agent_queued_input", "pr_review_draft");

    private final ReviewWorktreeSync worktreeSync;

    private final AgentReviewStore store;
    private final ReviewPublicationService publications;
    private final AgentTaskService tasks;
    private final AgentTurnService turns;
    private final AgentTurnStore turnStore;
    private final QueuedInputStore queueStore;
    private final AgentCompletionService completions;
    private final AgentApprovalService approvals;
    private final LaneAgents lanes;
    private final ModelSettingsService models;
    private final WorkspaceRepositoryService repositories;
    private final WorktreeService worktrees;
    private final GitCommandRunner git;
    private final WorktreeDiffReader browse;
    private final PullRequestTaskStore assignments;
    private final PullRequestStore pullRequestStore;
    private final TaskPullRequestOwnership ownership;
    private final PullRequestService pullRequests;
    private final PullRequestRefreshService refresh;
    private final WorkspaceHostingService hosting;
    private final ReviewTaskObserver observer;
    private final ReviewSweep sweeps;
    private final ReviewChecker checker;
    private final TaskDiscussionService discussions;
    private final Clock clock;
    private final Striped<Lock> startLocks = Striped.lock(32);
    private final ReviewLocks locks;
    private final ReviewSnapshots snapshots;

    public AgentReviewService(
            AgentReviewStore store,
            ReviewPublicationService publications,
            AgentTaskService tasks,
            AgentTurnService turns,
            AgentTurnStore turnStore,
            QueuedInputStore queueStore,
            AgentCompletionService completions,
            AgentApprovalService approvals,
            LaneAgents lanes,
            ModelSettingsService models,
            WorkspaceRepositoryService repositories,
            WorktreeService worktrees,
            GitCommandRunner git,
            WorktreeDiffReader browse,
            PullRequestTaskStore assignments,
            PullRequestStore pullRequestStore,
            TaskPullRequestOwnership ownership,
            ReviewExperiments experiments,
            PullRequestService pullRequests,
            PullRequestRefreshService refresh,
            CredentialService credentials,
            WorkspaceHostingService hosting,
            ReviewTaskObserver observer,
            ReviewSweep sweeps,
            ReviewChecker checker,
            TaskDiscussionService discussions,
            ReviewLocks locks,
            Clock clock)
    {
        this.store = requireNonNull(store, "store is null");
        this.publications = requireNonNull(publications, "publications is null");
        this.tasks = requireNonNull(tasks, "tasks is null");
        this.turns = requireNonNull(turns, "turns is null");
        this.turnStore = requireNonNull(turnStore, "turnStore is null");
        this.queueStore = requireNonNull(queueStore, "queueStore is null");
        this.completions = requireNonNull(completions, "completions is null");
        this.approvals = requireNonNull(approvals, "approvals is null");
        this.lanes = requireNonNull(lanes, "lanes is null");
        this.models = requireNonNull(models, "models is null");
        this.repositories = requireNonNull(repositories, "repositories is null");
        this.worktrees = requireNonNull(worktrees, "worktrees is null");
        this.git = requireNonNull(git, "git is null");
        this.browse = requireNonNull(browse, "browse is null");
        this.assignments = requireNonNull(assignments, "assignments is null");
        this.pullRequestStore = requireNonNull(pullRequestStore, "pullRequestStore is null");
        this.ownership = requireNonNull(ownership, "ownership is null");
        this.pullRequests = requireNonNull(pullRequests, "pullRequests is null");
        this.refresh = requireNonNull(refresh, "refresh is null");
        this.hosting = requireNonNull(hosting, "hosting is null");
        this.observer = requireNonNull(observer, "observer is null");
        this.sweeps = requireNonNull(sweeps, "sweeps is null");
        this.checker = requireNonNull(checker, "checker is null");
        this.discussions = requireNonNull(discussions, "discussions is null");
        this.clock = requireNonNull(clock, "clock is null");
        this.locks = requireNonNull(locks, "locks is null");
        this.snapshots = new ReviewSnapshots(git, browse, worktrees, pullRequests, refresh, credentials);
        this.worktreeSync = new ReviewWorktreeSync(store, tasks, turns, turnStore, repositories, worktrees, git, experiments, pullRequests, refresh,
                credentials, locks, snapshots, clock);
    }

    /** The open review of a pull request, else its most recent ended one, else empty. */
    public Optional<AgentReviewProjection> find(String workspaceId, String repo, int number)
    {
        return store.findOpenReview(workspaceId, normalize(repo), number).map(review -> projection(review.id()));
    }

    /** The newest review linked to this workspace's development task, including retained ended reviews, which stay when the task is deleted. */
    public Optional<AgentReviewProjection> findForTask(String workspaceId, String sourceTaskId)
    {
        return store.listReviews(workspaceId).stream().filter(review -> review.sourceTaskId().equals(Optional.of(sourceTaskId)))
                .findFirst().map(review -> projection(review.id()));
    }

    /** Starts a reviewer sharing the development checkout, including its uncommitted files. */
    public AgentReviewProjection startForTask(String workspaceId, String sourceTaskId)
    {
        AgentTask source = tasks.getInteractive(workspaceId, TaskId.valueOf(sourceTaskId));
        Lock lock = startLocks.get("task:" + sourceTaskId);
        return withLock(lock, () -> {
            Optional<AgentReview> existing = store.listReviews(workspaceId).stream()
                    .filter(review -> review.sourceTaskId().equals(Optional.of(sourceTaskId)) && review.state() == AgentReview.State.OPEN).findFirst();
            if (existing.isPresent()) {
                return projection(existing.orElseThrow().id());
            }
            WorkspaceRepositoryContext workspace = repositories.requireReadyRepository(workspaceId);
            WorkflowAgentTasks.requireSelectedRepository(WorkflowAgentTasks.repositoryIdentity(workspace.selectedRepository()), source.repository(), ReviewConflictException::new);
            String repository = normalize(workspace.monitoredRepository().fullName());
            OptionalInt number = sourcePullRequest(source, repository);
            ModelSelection selection = selectModel(workspaceId);
            WorkflowAgentTasks.requireReady(lanes, selection.laneId());
            String title = "Review: " + source.title();
            if (developerBusy(tasks.get(source.id()))) {
                // Its snapshot waits too: the developer may be writing files. The developer settling starts the first run.
                String head = browse.require(snapshots.sourceCheckout(source), "rev-parse", "--verify", "HEAD^{commit}").strip();
                OptionalLong pullRequestId = snapshots.sourceDetail(workspace, number).stream().mapToLong(PullRequestDetail::id).findFirst();
                AgentReviewProjection waiting = createReview(workspace, selection, head, pullRequestId, title, number, Optional.of(sourceTaskId), Optional.empty(), false,
                        Optional.empty(), ImmutableList.of(), Optional.empty());
                // The developer may have settled before the watch began, leaving no event to start it.
                observer.reconcileLater(waiting.review().id());
                return waiting;
            }
            Snapshot snapshot = localSnapshot(source, workspace, number);
            return createReview(workspace, selection, snapshot, title, number, Optional.of(sourceTaskId), Optional.empty(), true, ImmutableList.of(), Optional.empty());
        });
    }

    public AgentReviewProjection get(String reviewId)
    {
        return projection(reviewId);
    }

    /** Lists open and closed workspace reviews without inspecting working copies or refreshing the provider. Replays are left out; newest updates come first. */
    public List<AgentReviewProjection> list(String workspaceId)
    {
        return listed(workspaceId).map(review -> projection(review, false)).collect(toImmutableList());
    }

    /** What {@link #list(String)} lists of one pull request, reading no other review's runs. */
    public List<AgentReviewProjection> list(String workspaceId, String repo, int number)
    {
        return listed(workspaceId)
                .filter(review -> review.repo().equalsIgnoreCase(repo) && review.number().equals(OptionalInt.of(number)))
                .map(review -> projection(review, false))
                .collect(toImmutableList());
    }

    /**
     * What {@link #list(String)} shows of each review's pull request, with {@link #LIST_TABLES} versioning the rest: syncs write pull request
     * rows every few seconds, and the list shows only their title, state, draft flag and link.
     */
    public int listedPullRequests(String workspaceId)
    {
        List<Integer> shown = listed(workspaceId)
                .flatMap(review -> review.number().stream().mapToObj(number -> pullRequests.findWorkspaceStored(workspaceId, review.repo(), number)).flatMap(Optional::stream))
                .map(pullRequest -> Objects.hash(pullRequest.number(), pullRequest.title(), pullRequest.state(), pullRequest.draft(), pullRequest.htmlUrl()))
                .collect(toImmutableList());
        return Objects.hash(pullRequests.findWorkspaceHostingRepositoryId(workspaceId), shown);
    }

    private Stream<AgentReview> listed(String workspaceId)
    {
        return store.listReviews(workspaceId).stream().filter(review -> review.replay().isEmpty());
    }

    /**
     * Starts a review, or returns the open one: one review per workspace and pull request.
     *
     * @param commits consecutive pull request commits, oldest first, that the first run covers; empty for the whole pull request
     * @param configuration applies to this review only; absence retains the workspace's Review defaults
     */
    public AgentReviewProjection start(String workspaceId, String repo, int number, List<String> commits, Optional<ReviewConfiguration> configuration)
    {
        return start(workspaceId, repo, number, commits, configuration, Optional.empty());
    }

    /** {@link #start}, with the user's own words on what to look for, which the run it starts reads. */
    public AgentReviewProjection start(String workspaceId, String repo, int number, List<String> commits, Optional<ReviewConfiguration> configuration,
            Optional<String> focus)
    {
        return prepare(workspaceId, repo, number, true, commits, configuration, focus, Optional.empty(), () -> {});
    }

    /** A rule may create a review, but cannot claim or resume one the user opened concurrently. */
    public Optional<AgentReviewProjection> startIfAbsent(String workspaceId, String repo, int number, String focus, BooleanSupplier authorized)
    {
        String repository = normalize(repo);
        return withLock(startLocks.get(workspaceId + "/" + repository + "#" + number), () -> {
            if (store.findOpenReview(workspaceId, repository, number).isPresent() || !authorized.getAsBoolean()) {
                return Optional.empty();
            }
            return Optional.of(prepare(workspaceId, repository, number, true, ImmutableList.of(), Optional.empty(), Optional.of(focus), Optional.empty(), () -> {}));
        });
    }

    /** Prepares the PR working copy for exploration without starting an agent review. */
    public AgentReviewProjection prepare(String workspaceId, String repo, int number)
    {
        return prepare(workspaceId, repo, number, false, ImmutableList.of(), Optional.empty(), Optional.empty(), Optional.empty(), () -> {});
    }

    /**
     * Starts only the revision the remote user previewed; the snapshot, not an earlier cache read, supplies the comparison.
     *
     * @param commits consecutive pull request commits, oldest first, to review instead of the whole change; an open review at that head resumes:
     *         chosen commits run again, and the whole change retries a run that did not finish
     */
    public AgentReviewProjection startAtHead(String workspaceId, String repo, int number, String expectedHead, List<String> commits, Runnable authorize)
    {
        checkArgument(expectedHead != null && expectedHead.matches("(?:[0-9a-fA-F]{40}|[0-9a-fA-F]{64})"), "Invalid review head");
        return prepare(workspaceId, repo, number, true, ImmutableList.copyOf(commits), Optional.empty(), Optional.empty(), Optional.of(expectedHead),
                requireNonNull(authorize, "authorize is null"));
    }

    private AgentReviewProjection prepare(String workspaceId, String repo, int number, boolean startReview, List<String> commits,
            Optional<ReviewConfiguration> configuration, Optional<String> focus, Optional<String> expectedHead, Runnable authorize)
    {
        String repository = normalize(repo);
        Lock lock = startLocks.get(workspaceId + "/" + repository + "#" + number);
        return withLock(lock, () -> {
            WorkspaceRepositoryContext workspace = repositories.requireReadyRepository(workspaceId);
            String monitored = (workspace.monitoredRepository().owner() + "/" + workspace.monitoredRepository().repo()).toLowerCase(Locale.ROOT);
            if (!monitored.equals(repository)) {
                throw new ReviewInvalidRequestException("Pull request " + repository + "#" + number + " does not belong to this workspace");
            }
            Optional<AgentReview> existing = store.findOpenReview(workspaceId, repository, number);
            if (existing.isPresent()) {
                String reviewId = existing.orElseThrow().id();
                if (expectedHead.isPresent()) {
                    List<ReviewRun> runs = store.listRuns(reviewId);
                    if (runs.isEmpty()) {
                        return resumeAtHead(reviewId, expectedHead.orElseThrow(), commits, authorize);
                    }
                    checkArgument(expectedHead.orElseThrow().equalsIgnoreCase(runs.getLast().headSha()), "The open review is at another revision; refresh the pull request");
                    authorize.run();
                    return resume(reviewId, false, commits, Optional.empty());
                }
                return withLock(locks.lock(reviewId), () -> {
                    if (!startReview || !store.listRuns(reviewId).isEmpty()) {
                        return projection(reviewId);
                    }
                    configuration.ifPresent(value -> configure(reviewId, tasks.get(TaskId.valueOf(existing.orElseThrow().taskId())).version(),
                            value.laneId(), value.model(), value.effort(), value.serviceTier()));
                    return resume(reviewId, false, commits, focus);
                });
            }
            ModelSelection selection = configuration.map(value -> {
                validateConfiguration(workspaceId, value.laneId(), value.model(), value.effort(), value.serviceTier());
                return new ModelSelection(value.laneId(), new AgentTaskDefaults(Optional.of(value.model()), value.effort(), AgentPermissionPolicy.AUTO, value.serviceTier()));
            }).orElseGet(() -> selectModel(workspaceId));
            if (startReview) {
                WorkflowAgentTasks.requireReady(lanes, selection.laneId());
            }
            Snapshot snapshot = snapshots.pullRequest(workspace, repository, number);
            checkArgument(expectedHead.map(head -> head.equalsIgnoreCase(snapshot.headSha())).orElse(true), "The pull request changed; refresh it before starting a review");
            authorize.run();
            return createReview(workspace, selection, snapshot, "Review " + repository + "#" + number, OptionalInt.of(number),
                    Optional.empty(), Optional.empty(), startReview, selectCommits(snapshot, commits), focus);
        });
    }

    private AgentReview insertReview(AgentReview review)
    {
        try {
            return store.insertReview(review);
        }
        catch (RuntimeException failure) {
            try {
                // Only an unowned startup can be discarded: a committed review must retain its task for retry.
                if (store.findReview(review.id()).isEmpty()) {
                    completions.delete(TaskId.valueOf(review.taskId()));
                }
            }
            catch (RuntimeException cleanupFailure) {
                failure.addSuppressed(cleanupFailure);
                log.warn("Review {} could not discard its unstarted task {} after startup failed", review.id(), review.taskId(), cleanupFailure);
            }
            throw failure;
        }
    }

    /**
     * Starts one side of a replay: a review of a merged pull request's change at a past head, with or without repository memory.
     * It is never the pull request's review, so nothing it finds can be published, and it stays at that head.
     */
    public AgentReviewProjection startReplay(String workspaceId, ReplayStart start)
    {
        AgentReview.Replay replay = start.replay();
        WorkspaceRepositoryContext workspace = repositories.requireReadyRepository(workspaceId);
        ModelSelection selection = selectModel(workspaceId);
        WorkflowAgentTasks.requireReady(lanes, selection.laneId());
        Snapshot snapshot = snapshots.replay(workspace.repository(), start.headSha(), start.baseRef(), start.mergeBaseSha());
        String title = "Replay review #" + replay.number() + (replay.memory() ? " · with memory" : " · without memory");
        return createReview(workspace, selection, snapshot, title, OptionalInt.empty(), Optional.empty(), Optional.of(replay), true, ImmutableList.of(), Optional.empty());
    }

    private AgentReviewProjection createReview(WorkspaceRepositoryContext workspace, ModelSelection selection, Snapshot snapshot, String title,
            OptionalInt number, Optional<String> sourceTaskId, Optional<AgentReview.Replay> replay, boolean startReview, List<ReviewCommit> selected,
            Optional<String> focus)
    {
        return createReview(workspace, selection, snapshot.headSha(), snapshot.pullRequestId(), title, number, sourceTaskId, replay, !startReview,
                startReview ? Optional.of(snapshot) : Optional.empty(), selected, focus);
    }

    /** A paused review only prepares its working copy; an unpaused one without a first run waits for its developer. */
    private AgentReviewProjection createReview(WorkspaceRepositoryContext workspace, ModelSelection selection, String headSha, OptionalLong pullRequestId, String title,
            OptionalInt number, Optional<String> sourceTaskId, Optional<AgentReview.Replay> replay, boolean paused, Optional<Snapshot> firstRun, List<ReviewCommit> selected,
            Optional<String> focus)
    {
        TaskId taskId = TaskId.random();
        String branch = TaskBranches.generate(taskId, hosting.captureRead(workspace.workspaceId()).login(), title);
        CreateAgentTaskCommand command = new CreateAgentTaskCommand(taskId, workspace.workspaceId(), selection.laneId(),
                WorkflowAgentTasks.repositoryIdentity(workspace.selectedRepository()), headSha, branch, title, selection.defaults());
        AgentTask task = WorkflowAgentTasks.createOrGet(tasks, taskId, () -> sourceTaskId.map(id -> createSharedReviewer(command, TaskId.valueOf(id)))
                .orElseGet(() -> paused ? tasks.prepare(command) : tasks.create(command)));
        Instant now = Instant.now(clock);
        String reviewId = UUID.randomUUID().toString();
        return withLock(locks.lock(reviewId), () -> {
            AgentReview review = insertReview(new AgentReview(reviewId, workspace.workspaceId(), normalize(workspace.monitoredRepository().fullName()), number,
                    pullRequestId, task.id().toString(), sourceTaskId, AgentReview.State.OPEN, paused, Optional.empty(), Optional.of(headSha),
                    Optional.of(headSha), 0, now, now, Optional.empty(), replay));
            observer.watch(review);
            firstRun.ifPresent(snapshot -> startRun(review, snapshot, 1, Optional.empty(), ImmutableList.of(), selected, focus));
            return projection(review.id());
        });
    }

    private AgentTask createSharedReviewer(CreateAgentTaskCommand command, TaskId sourceTaskId)
    {
        AtomicReference<AgentTask> reviewer = new AtomicReference<>();
        turns.shareWorktree(sourceTaskId, source -> reviewer.set(tasks.createShared(command, sourceTaskId)));
        return reviewer.get();
    }

    /** Saves the composer choice without altering an already accepted turn. */
    public AgentReviewProjection configure(String reviewId, long expectedVersion, AgentLaneId lane, String model, Optional<String> effort, Optional<String> serviceTier)
    {
        return withLock(locks.lock(reviewId), () -> {
            AgentReview review = requireOpen(reviewId);
            AgentTask task = tasks.get(TaskId.valueOf(review.taskId()));
            validateConfiguration(review.workspaceId(), lane, model, effort, serviceTier);
            tasks.updateDefaults(new UpdateAgentTaskDefaultsCommand(task.id(), expectedVersion,
                    new AgentTaskDefaults(Optional.of(model), effort, AgentPermissionPolicy.AUTO, serviceTier).withLaneId(lane)));
            return projection(reviewId);
        });
    }

    private void validateConfiguration(String workspaceId, AgentLaneId lane, String model, Optional<String> effort, Optional<String> serviceTier)
    {
        models.validateWorkspaceAccess(lane.value(), Optional.of(workspaceId));
        models.validateSelection(lane.value(), model, effort, serviceTier);
        lanes.checkWorkspaceAccess(lane, Optional.of(workspaceId));
        lanes.require(lane);
    }

    /** Cancels the active run and pauses follow-up; the review and its discussion stay open. */
    public AgentReviewProjection stop(String reviewId)
    {
        return withLock(locks.lock(reviewId), () -> {
            AgentReview review = requireOpen(reviewId);
            store.updateReview(review.withFollowUpPaused(true, Instant.now(clock)));
            Optional<AgentTurn> active = activeTurn(tasks.get(TaskId.valueOf(review.taskId())));
            active.ifPresent(turn -> turns.cancel(turn.id()));
            sweeps.cancel(reviewId);
            checker.cancel(reviewId);
            // The end of a cancelled turn stops any other run; one that reads only the new lines has none.
            latestRun(reviewId).filter(run -> run.active() && run.newLinesOnly())
                    .ifPresent(run -> store.updateRun(run.ended(ReviewRun.State.STOPPED, Optional.of("Stopped by the user"), Instant.now(clock))));
            if (active.isEmpty()) {
                // A cancelled turn still holds the working copy; its settling reconciles this review, which starts the developer then.
                startDeveloperQueue(reviewId);
            }
            return projection(reviewId);
        });
    }

    private AgentReviewProjection resumeAtHead(String reviewId, String expectedHead, List<String> commits, Runnable authorize)
    {
        return withLock(locks.lock(reviewId), () -> {
            AgentReview review = requireOpen(reviewId);
            TaskId taskId = TaskId.valueOf(review.taskId());
            checkArgument(idle(tasks.get(taskId)) && turns.queued(taskId).isEmpty(), "The prepared review is busy; wait before starting it");
            WorkspaceRepositoryContext workspace = repositories.requireReadyRepository(review.workspaceId());
            Snapshot snapshot = snapshots.pullRequest(workspace, review.repo(), review.number().orElseThrow());
            checkArgument(expectedHead.equalsIgnoreCase(snapshot.headSha()), "The pull request changed; refresh it before starting a review");
            authorize.run();
            AgentReview resumed = store.updateReview(review.withFollowUpPaused(false, Instant.now(clock)));
            followHead(resumed, true, false, commits, Optional.of(snapshot), Optional.empty());
            return projection(reviewId);
        });
    }

    /** Lifts the pause and starts a run for the newest observed head when nothing is running. */
    public AgentReviewProjection resume(String reviewId)
    {
        return resume(reviewId, false, ImmutableList.of(), Optional.empty());
    }

    private AgentReviewProjection resume(String reviewId, boolean again, List<String> commits, Optional<String> focus)
    {
        return withLock(locks.lock(reviewId), () -> {
            AgentReview review = requireOpen(reviewId);
            requireNoLocalRun(tasks.get(TaskId.valueOf(review.taskId())));
            Optional<ReviewRun> active = latestRun(reviewId).filter(ReviewRun::active);
            if (active.isPresent()) {
                review = settle(review, active.orElseThrow(), tasks.get(TaskId.valueOf(review.taskId())));
            }
            review = store.updateReview(review.withFollowUpPaused(false, Instant.now(clock)));
            Optional<ReviewRun> resumed = latestRun(reviewId).filter(ReviewRun::active);
            if (resumed.isPresent()) {
                review = settle(review, resumed.orElseThrow(), tasks.get(TaskId.valueOf(review.taskId())));
            }
            Optional<ReviewRun> latest = latestFindingsRun(store.listRuns(reviewId));
            boolean retry = latest.map(run -> run.state() != ReviewRun.State.ACCEPTED && !run.active()).orElse(true);
            followHead(review, retry, again, commits, Optional.empty(), focus);
            return projection(reviewId);
        });
    }

    /** Refreshes the pull request now and follows its head; a replay keeps its head and only resumes. */
    public AgentReviewProjection update(String reviewId)
    {
        return update(reviewId, false, Optional.empty());
    }

    /**
     * {@link #update(String)} for the review's own button: at a head where only the new lines were read, it asks for the whole change.
     *
     * @param focus the user's own words on what the run it starts should check
     */
    public AgentReviewProjection update(String reviewId, Optional<String> focus)
    {
        return update(reviewId, true, focus);
    }

    private AgentReviewProjection update(String reviewId, boolean again, Optional<String> focus)
    {
        AgentReview review = requireOpen(reviewId);
        if (review.replay().isPresent()) {
            return resume(reviewId, again, ImmutableList.of(), focus);
        }
        requireNoLocalRun(tasks.get(TaskId.valueOf(review.taskId())));
        String head;
        OptionalInt number;
        OptionalLong pullRequestId;
        if (review.sourceTaskId().isPresent()) {
            AgentTask source = sourceTask(review);
            if (store.listRuns(reviewId).isEmpty() && developerBusy(source)) {
                return withLock(locks.lock(reviewId), () -> {
                    store.updateReview(requireOpen(reviewId).withFollowUpPaused(false, Instant.now(clock)));
                    return projection(reviewId);
                });
            }
            number = review.number().isPresent() ? review.number() : sourcePullRequest(source, review.repo());
            Snapshot snapshot = localSnapshot(source, repositories.requireReadyRepository(review.workspaceId()), number);
            head = snapshot.headSha();
            pullRequestId = snapshot.pullRequestId();
        }
        else {
            number = review.number();
            pullRequestId = review.pullRequestId();
            PullRequestRead route = pullRequests.prepareRead(review.workspaceId(), review.repo(), number.orElseThrow());
            refresh.refreshAllDetail(route);
            head = pullRequests.findHeadSha(route)
                    .orElseThrow(() -> new ReviewConflictException("The pull request head is unknown after refresh"));
        }
        return withLock(locks.lock(reviewId), () -> {
            AgentReview current = requireOpen(reviewId);
            if (current.number().isEmpty() && number.isPresent()) {
                current = current.withPullRequest(number.getAsInt(), pullRequestId, Instant.now(clock));
            }
            store.updateReview(current.withObservedHead(head, Instant.now(clock)));
            return resume(reviewId, again, ImmutableList.of(), focus);
        });
    }

    /** Accepts automatic follow-up while holding the same lock as a user's pause. */
    public Optional<AgentReviewProjection> updateIfUnpaused(String reviewId, BooleanSupplier authorized)
    {
        return withLock(locks.lock(reviewId), () -> {
            if (requireOpen(reviewId).followUpPaused() || !authorized.getAsBoolean()) {
                return Optional.empty();
            }
            return Optional.of(update(reviewId));
        });
    }

    /** Moves a pull request review's working copy to the pushed head without a run; saved edits come along as in {@link #update}. */
    public AgentReviewProjection catchUp(String reviewId)
    {
        AgentReview review = requireOpen(reviewId);
        if (!remoteReview(review)) {
            throw new ReviewConflictException("Only a pull request review's working copy follows its pushes");
        }
        String target = review.observedHeadSha().orElseThrow();
        WorkspaceRepositoryContext workspace = repositories.requireReadyRepository(review.workspaceId());
        if (!worktreeSync.fetchReviewHead(review, workspace).equals(target)) {
            refresh.refreshAllDetail(pullRequests.prepareRead(review.workspaceId(), review.repo(), review.number().orElseThrow()));
            throw new ReviewConflictException("The pull request's latest commit is not available yet; try again");
        }
        return withLock(locks.lock(reviewId), () -> {
            AgentReview current = requireOpen(reviewId);
            if (!current.observedHeadSha().equals(Optional.of(target))) {
                throw new ReviewConflictException("The pull request moved again; try again");
            }
            AgentTask task = tasks.get(TaskId.valueOf(current.taskId()));
            List<ReviewRun> runs = store.listRuns(reviewId);
            LocalRunService.requireIdle(turns, runs, current, task);
            if (runs.stream().anyMatch(ReviewRun::active)) {
                throw new ReviewConflictException("Finish or stop the current review before updating its code");
            }
            turns.synchronizeWorktree(task.id(), task.version(),
                    claimed -> worktreeSync.moveWorktree(claimed, current.worktreeHeadSha().or(() -> latestRun(reviewId).map(ReviewRun::headSha)), target, workspace));
            store.updateReview(requireOpen(reviewId).withWorktreeHead(target, Instant.now(clock)));
            worktreeSync.clearFailure(reviewId);
            return projection(reviewId);
        });
    }

    /** Completes the task, closes the review durably, then requests clean worktree cleanup. */
    public AgentReviewProjection end(String reviewId)
    {
        return end(reviewId, "Agent review ended by the user");
    }

    /**
     * Ends the open reviews of a pull request that its host reports merged or closed, as End does, and says why on the task.
     * A review that cannot end yet, with a turn running or edits saved in its working copy, stays open and is tried again
     * after a later refresh. Returns whether the pull request has ended.
     */
    public boolean endIfPullRequestEnded(long pullRequestId)
    {
        Optional<PullRequest> ended = pullRequestStore.findById(pullRequestId).filter(TaskPullRequestOwnership::isEnded);
        if (ended.isEmpty()) {
            return false;
        }
        openPullRequestReviews(pullRequestId).forEach(review -> endWith(review, ended.orElseThrow()));
        endTaskReviews();
        return true;
    }

    /**
     * Ends the open reviews of a task's own change once every pull request of that task has ended, for an open review keeps its task from
     * ending. One that began after that is the user going on in the task, and stays.
     */
    public void endTaskReviews()
    {
        runEach(store.listOpenReviews(), review -> review.sourceTaskId().map(TaskId::valueOf).flatMap(tasks::find).map(ownership::pullRequests)
                .filter(owned -> TaskPullRequestOwnership.allEnded(owned).filter(review.createdAt()::isBefore).isPresent())
                .ifPresent(owned -> endWith(review, owned.getFirst())));
    }

    private void endWith(AgentReview review, PullRequest ended)
    {
        String state = ended.state().toLowerCase(Locale.ROOT);
        try {
            end(review.id(), "Agent review ended: the pull request was " + state);
        }
        catch (ReviewConflictException busy) {
            log.info("Review {} stays open although its pull request was {}: {}", review.id(), state, busy.getMessage());
        }
    }

    private AgentReviewProjection end(String reviewId, String reason)
    {
        return withLock(locks.lock(reviewId), () -> {
            AgentReview review = requireOpen(reviewId);
            TaskId taskId = TaskId.valueOf(review.taskId());
            AgentTask task = tasks.get(taskId);
            requireNoLocalRun(task);
            if (activeTurn(task).isPresent()) {
                throw new ReviewConflictException("Stop the running turn before ending the review");
            }
            // The answer reads this working copy, which cleanup below removes.
            // ponytail: an answer that starts between this check and cleanup still loses it; claim this review's lock when asking if that shows up.
            if (discussions.isAnswering(taskId)) {
                throw new ReviewConflictException("Wait for the private thread's answer to finish before ending the review");
            }
            // Completion refuses uncommitted work, and refusing only after unwatching would leave an open review nobody observes.
            Optional<TaskWorktree> worktree = task.taskWorktree().filter(ignored -> task.ownsWorktree() && task.state() == TaskState.OPEN && task.worktreeRemovedAt().isEmpty());
            if (worktree.isPresent()) {
                WorktreeSnapshot snapshot = worktrees.inspect(worktree.orElseThrow());
                if (snapshot.gitOperationInProgress()) {
                    throw new ReviewConflictException("Finish the open Git operation in the working copy before ending the review");
                }
                if (snapshot.uncommitted()) {
                    throw new ReviewConflictException("Discard saved edits before ending the review");
                }
            }
            // A waiting question can no longer be answered once the review ends, and completion refuses a task that still has
            // one. It goes before unwatching, so that refusal cannot leave an open review nobody observes.
            turns.queued(taskId).stream()
                    .filter(input -> input.state() == QueuedAgentInput.State.QUEUED || input.state() == QueuedAgentInput.State.PAUSED)
                    .forEach(input -> turns.removeQueued(taskId, input.id()));
            observer.unwatch(reviewId);
            sweeps.cancel(reviewId);
            checker.cancel(reviewId);
            if (task.state() == TaskState.OPEN) {
                try {
                    completions.complete(new CompleteAgentTaskCommand(taskId, Optional.of(reason)));
                }
                catch (RuntimeException failure) {
                    // The review stays open, so something must keep observing it.
                    observer.watch(review);
                    throw failure;
                }
            }
            latestRun(reviewId).filter(ReviewRun::active)
                    .ifPresent(run -> store.updateRun(run.ended(ReviewRun.State.STOPPED, Optional.of("Review ended"), Instant.now(clock))));
            store.updateReview(store.findReview(reviewId).orElseThrow().closed(Instant.now(clock)));
            try {
                completions.cleanupWorktree(taskId);
            }
            catch (RuntimeException failure) {
                // Dirty experiments are kept for inspection; the task's own cleanup retry owns the rest.
                log.warn("Review {} ended but its worktree was retained: {}", reviewId, failure.toString());
            }
            try {
                ReviewBuildCaches.delete(reviewId);
            }
            catch (IOException | RuntimeException failure) {
                log.warn("Review {} ended but its private build caches were kept: {}", reviewId, failure.toString());
            }
            startDeveloperQueue(reviewId);
            return projection(reviewId);
        });
    }

    /** The task a review owns, for the review-scoped activity routes. */
    public AgentTask task(String reviewId)
    {
        return tasks.get(TaskId.valueOf(store.requireReview(reviewId).taskId()));
    }

    /**
     * Applies a user's edit to the review's working copy under the review lock and the task's worktree claim, so it
     * cannot land between review steps, or after Stop before the cancellation settles.
     *
     * @param mutation receives the claimed task, whose worktree is present
     * @return the mutation's result
     * @throws io.github.shiftinglabs.shifting.core.review.ReviewConflictException when the review has ended, its working copy is gone, or the agent, a run,
     *         an update or queued input holds it
     */
    public <T> T mutateWorkingCopy(String reviewId, Function<AgentTask, T> mutation)
    {
        requireNonNull(mutation, "mutation is null");
        return withLock(locks.lock(reviewId), () -> {
            AgentReview review = requireOpen(reviewId);
            AgentTask task = tasks.get(TaskId.valueOf(review.taskId()));
            if (task.taskWorktree().isEmpty() || task.worktreeRemovedAt().isPresent()) {
                throw new ReviewConflictException("The working copy is gone");
            }
            // An unpaused running review owns the working copy even between its steps, when the task holds no claim.
            LocalRunService.requireIdle(turns, store.listRuns(reviewId), review, task);
            AtomicReference<T> result = new AtomicReference<>();
            turns.synchronizeWorktree(task.id(), task.version(), claimed -> result.set(mutation.apply(claimed)));
            observer.reconcileLater(reviewId);
            return result.get();
        });
    }

    /** Lets the checker take up candidates that the running investigation recorded or its second reader listed. */
    public void checkCandidates(String reviewId)
    {
        store.findReview(reviewId).filter(review -> review.state() == AgentReview.State.OPEN).ifPresent(review -> latestRun(reviewId)
                .ifPresent(run -> check(review, run, tasks.get(TaskId.valueOf(review.taskId())))));
    }

    /** Whether the checker is at work on the review. Its end looks for more to check, and a run that reads only the new lines goes on from there. */
    private boolean check(AgentReview review, ReviewRun run, AgentTask task)
    {
        return checker.nudge(review, run, task, () -> {
            if (run.newLinesOnly()) {
                reconcile(review.id());
            }
            else {
                checkCandidates(review.id());
            }
        });
    }

    /** Idempotent progression of the current run from durable task facts: acceptance, completion repair, and pause. */
    public void reconcile(String reviewId)
    {
        withLock(locks.lock(reviewId), () -> {
            Optional<AgentReview> stored = store.findReview(reviewId);
            if (stored.isEmpty() || stored.orElseThrow().state() == AgentReview.State.CLOSED) {
                return;
            }
            AgentReview review = stored.orElseThrow();
            AgentTask task = tasks.get(TaskId.valueOf(review.taskId()));
            Optional<ReviewRun> active = latestRun(reviewId).filter(ReviewRun::active);
            if (active.isPresent()) {
                review = settle(review, active.orElseThrow(), task);
            }
            if (task.state() == TaskState.FAILED) {
                latestRun(reviewId).filter(ReviewRun::active).ifPresent(run -> store.updateRun(run.ended(ReviewRun.State.FAILED, task.terminalReason(), Instant.now(clock))));
                if (!review.followUpPaused()) {
                    store.updateReview(review.withFollowUpPaused(true, Instant.now(clock)));
                }
            }
        });
        worktreeSync.catchUpWorkingCopy(reviewId);
        endFinishedReplay(reviewId);
        startAfterDeveloper(reviewId);
        startDeveloperQueue(reviewId);
    }

    /** A developer's message waits while this review holds their shared working copy, and starts once it lets go. */
    private void startDeveloperQueue(String reviewId)
    {
        store.findReview(reviewId).flatMap(AgentReview::sourceTaskId).ifPresent(source -> turns.startQueuedAfterReview(TaskId.valueOf(source)));
    }

    /** Starts a development review's first run once its developer has left the shared working copy; a no-op otherwise. */
    private void startAfterDeveloper(String reviewId)
    {
        withLock(locks.lock(reviewId), () -> {
            Optional<AgentReview> stored = store.findReview(reviewId).filter(this::waitingForDeveloper);
            if (stored.isEmpty() || developerBusy(sourceTask(stored.orElseThrow()))) {
                return;
            }
            try {
                followHead(stored.orElseThrow(), true, ImmutableList.of());
            }
            catch (RuntimeException failure) {
                // The developer started again first; its next settling retries. Anything else waits for the user's Start review.
                AgentReview current = store.requireReview(reviewId);
                if (waitingForDeveloper(current) && !developerBusy(sourceTask(current))) {
                    store.updateReview(current.withFollowUpPaused(true, Instant.now(clock)));
                }
                log.warn("Review {} could not start after its developer: {}", reviewId, failure.toString());
            }
        });
    }

    private boolean waitingForDeveloper(AgentReview review)
    {
        return review.state() == AgentReview.State.OPEN && review.sourceTaskId().isPresent() && !review.followUpPaused() && store.listRuns(review.id()).isEmpty();
    }

    /** The developer holds the shared working copy: a turn, its delivery automation, or a message waiting to start. */
    private boolean developerBusy(AgentTask source)
    {
        return source.worktreeMutationClaim().filter(claim -> claim.kind() == WorktreeMutationClaim.Kind.TURN).isPresent()
                || source.developmentContinuationUnfinished()
                || !turns.queued(source.id()).isEmpty();
    }

    /** A replay ends once its run does, which removes its worktree; one with leftover edits stays open for the user to look at. */
    private void endFinishedReplay(String reviewId)
    {
        boolean replay = store.findReview(reviewId).filter(review -> review.state() == AgentReview.State.OPEN && review.replay().isPresent()).isPresent();
        if (!replay || latestRun(reviewId).map(ReviewRun::active).orElse(true)) {
            return;
        }
        try {
            end(reviewId);
        }
        catch (ReviewConflictException refusal) {
            log.info("Replay review {} finished but stays open: {}", reviewId, refusal.getMessage());
        }
    }

    /** Records a newer remote head for every open review without moving its checkout or starting a run. */
    public void observeHead(long pullRequestId, String headSha)
    {
        openPullRequestReviews(pullRequestId)
                .forEach(review -> {
                    if (!review.observedHeadSha().equals(Optional.of(headSha))) {
                        withLock(locks.lock(review.id()), () -> {
                            store.findReview(review.id()).filter(current -> current.state() == AgentReview.State.OPEN)
                                    .ifPresent(current -> store.updateReview(current.withObservedHead(headSha, Instant.now(clock))));
                        });
                    }
                    worktreeSync.catchUpWorkingCopy(review.id());
                });
    }

    private Stream<AgentReview> openPullRequestReviews(long pullRequestId)
    {
        return store.listOpenReviews().stream()
                .filter(review -> review.sourceTaskId().isEmpty())
                .filter(review -> review.pullRequestId().equals(OptionalLong.of(pullRequestId)));
    }

    /** Settles the current assignment's turn. A run that goes on investigating after a restart ended its second reader gets another. */
    private AgentReview settle(AgentReview review, ReviewRun run, AgentTask task)
    {
        if (run.newLinesOnly()) {
            return review.followUpPaused() ? review : settleNewLines(review, run, task);
        }
        AgentReview settled = settleTurn(review, run, task);
        if (!settled.followUpPaused()) {
            store.findRun(run.id()).filter(this::lostSecondReader).ifPresent(current -> {
                // Leads are named by position until the seal, so a verdict on a lost one would land on a new one.
                List<ReviewCandidateCheck> checks = current.checks().stream().filter(check -> !check.onLead()).collect(toImmutableList());
                startSecondReader(settled, store.updateRun(current.withChecks(checks, Instant.now(clock))), task);
            });
        }
        return settled;
    }

    /**
     * Takes a run that reads only the new lines as far as it can go now: the second reader's leads become its candidates, the checker settles
     * each one, and their verdicts are its report. What is done is saved in the run, so a restart goes on with the rest.
     */
    private AgentReview settleNewLines(AgentReview review, ReviewRun run, AgentTask task)
    {
        Instant now = Instant.now(clock);
        ReviewRun read = run;
        if (run.investigation().isEmpty()) {
            if (sweeps.lost(review.id(), run.id())) {
                startSecondReader(review, run, task);
                return review;
            }
            if (sweeps.pending(review.id(), run.id())) {
                return review;
            }
            Optional<String> failure = sweeps.failure(review.id(), run.id());
            if (failure.isPresent()) {
                return endRun(review, run, ReviewRun.State.FAILED, Optional.of("The new lines could not be read: " + failure.orElseThrow()), now);
            }
            List<ReviewLead> leads = sweeps.take(review.id(), run.id());
            read = store.updateRun(run.withInvestigation(ReviewNewLinesReport.read(
                    IntStream.range(0, leads.size()).mapToObj(index -> ReviewSweep.candidate(leads.get(index), index + 1, 1)).collect(toImmutableList())), now));
        }
        if (check(review, read, task)) {
            return review;
        }
        if (!read.investigation().orElseThrow().candidates().isEmpty() && read.checks().isEmpty()) {
            return endRun(review, read, ReviewRun.State.FAILED, Optional.of("What the new lines brought up could not be checked"), now);
        }
        ReviewNewLinesReport report = ReviewNewLinesReport.of(read, lastCompleteRun(store.listRuns(review.id())).orElseThrow(), store.listFindings(review.id()), now);
        store.acceptRun(review.withLatestCompletedRun(run.id(), now), report.run(), report.drafts());
        return store.requireReview(review.id());
    }

    private boolean lostSecondReader(ReviewRun run)
    {
        return run.currentStep().filter(step -> step.kind() == ReviewStep.Kind.INVESTIGATE).isPresent() && sweeps.lost(run.reviewId(), run.id());
    }

    /** Applies only the current assignment's accepted turn after its runtime has stopped. */
    private AgentReview settleTurn(AgentReview review, ReviewRun run, AgentTask task)
    {
        // A released version could leave a run that only explained the change still running. Nothing continues it, and left active it
        // would start a turn and block every later run; the review itself is not paused by it.
        if (run.explanationOnly()) {
            store.updateRun(run.ended(ReviewRun.State.INCOMPLETE, Optional.of("The reviewer no longer explains the change; the pull request's brief does"), Instant.now(clock)));
            return review;
        }
        if (run.currentStep().isEmpty()) {
            return incomplete(review, run, "The review has no current assignment; start a new review run");
        }
        ReviewStep step = run.currentStep().orElseThrow();
        Optional<AgentTurn> accepted = turns.findTurnByIdempotencyKey(task.id(), step.key(run.id()));
        if (accepted.isEmpty()) {
            if (idle(task) && !review.followUpPaused()) {
                startFollowup(run, task);
            }
            return review;
        }
        AgentTurn turn = turns.get(accepted.orElseThrow().id());
        // A provider can accept a turn before its association is saved. The assignment key remains authoritative.
        run = attachTurn(run, turn);
        if (!turn.state().terminal() || !idle(task)) {
            return review;
        }
        Instant now = Instant.now(clock);
        switch (turn.state()) {
            case COMPLETED -> {
                return settleCompleted(review, run, task, now);
            }
            case CANCELLED -> {
                return endRun(review, run, ReviewRun.State.STOPPED, Optional.of("Stopped by the user"), now);
            }
            default -> {
                // A fresh private continuation may recover known delivery, never an uncertain send or a user's stop.
                if (!review.followUpPaused() && turn.cancellationRequestedAt().isEmpty() && turn.failureKind().isEmpty() && !step.repair()
                        && (turn.knownUnsent() || turn.startedAt().isEmpty() || turn.providerTurnReference().isPresent())) {
                    repairAssignment(run, task);
                    return review;
                }
                Optional<String> reason = turn.terminalReason().or(() -> Optional.of("The provider turn " + turn.state().name().toLowerCase(Locale.ROOT)));
                return endRun(review, run, ReviewRun.State.FAILED, reason, now);
            }
        }
    }

    private AgentReview settleCompleted(AgentReview review, ReviewRun run, AgentTask task, Instant now)
    {
        CompletionAction action = completionAction(run);
        // Pausing prevents continuation, but still records an already reported result.
        if (review.followUpPaused() && action != ACCEPT && action != INCOMPLETE_COVERAGE) {
            return review;
        }
        ReviewStep step = run.currentStep().orElseThrow();
        return switch (action) {
            case VALIDATE, COLLECT_EVIDENCE -> {
                if (action == VALIDATE && (sweeps.pending(review.id(), run.id()) || lostSecondReader(run))) {
                    // Validation must see the second reader's leads. Its end reconciles this review again.
                    yield review;
                }
                ReviewStep.Kind kind = action == VALIDATE ? ReviewStep.Kind.VALIDATE : ReviewStep.Kind.COLLECT_EVIDENCE;
                // Validation never waits for the checker: its running batch stops here, and the verdicts it recorded stay.
                checker.cancel(review.id());
                ReviewRun settled = action == VALIDATE ? withLeads(run, step, sweeps.take(review.id(), run.id()), now) : run;
                ReviewRun next = store.updateRun(settled.withStep(step.next(kind), now));
                startFollowup(next, task);
                yield review;
            }
            case REPAIR -> {
                repairAssignment(run, task);
                yield review;
            }
            case ACCEPT -> {
                AgentReview advanced = review.withLatestCompletedRun(run.id(), now);
                ReviewRun completed = run.withCoverage(step.validation().orElseThrow().coverage(), now);
                store.acceptRun(advanced, completed.ended(ReviewRun.State.ACCEPTED, Optional.empty(), now), ImmutableList.of());
                yield store.findReview(review.id()).orElseThrow();
            }
            case INCOMPLETE_COVERAGE -> incomplete(review, run, step.validation().filter(ReviewValidation::needsEvidence).isPresent()
                    ? "The evidence follow-up limit was exhausted; candidates remain unresolved"
                    : "The review has unresolved candidates or incomplete coverage");
            case INCOMPLETE_REPORT -> incomplete(review, run, "The agent stopped before saving a complete review report");
        };
    }

    /**
     * Appends the second reader's leads to the sealed report as unverified candidates, numbered after the investigation's
     * own, so the validation that starts next must settle each one. Leads beyond the run's candidate capacity are left out,
     * and the checker's verdicts on leads move to the numbers their leads now have.
     */
    private ReviewRun withLeads(ReviewRun run, ReviewStep step, List<ReviewLead> leads, Instant now)
    {
        ReviewInvestigation report = step.investigation().orElseThrow();
        int room = Math.max(0, Math.min(leads.size(), ReviewTools.candidateLimit(store, run) - report.candidates().size()));
        List<ReviewCandidateCheck> checks = run.checks().stream()
                .filter(check -> !check.onLead() || Integer.parseInt(check.candidate().substring(1)) <= room)
                .map(check -> check.onLead() ? check.numbered(report.candidates().size() + Integer.parseInt(check.candidate().substring(1))) : check)
                .collect(toImmutableList());
        if (room == 0) {
            return run.withChecks(checks, now);
        }
        ImmutableList.Builder<ReviewCandidate> candidates = ImmutableList.<ReviewCandidate>builder().addAll(report.candidates());
        for (int index = 0; index < room; index++) {
            candidates.add(ReviewSweep.candidate(leads.get(index), report.candidates().size() + index + 1, step.number()));
        }
        ReviewInvestigation merged = new ReviewInvestigation(report.changeMap(), report.reviewedFiles(), report.contextEvidenceRefs(), candidates.build(),
                report.validations(), report.answers(), report.verification(), report.perspectives(), report.testCheck());
        return run.withInvestigation(merged, now).withChecks(checks, now)
                .replaceCurrentStep(new ReviewStep(step.number(), step.kind(), step.repair(), Optional.of(merged), Optional.empty()), now);
    }

    private CompletionAction completionAction(ReviewRun run)
    {
        ReviewStep step = run.currentStep().orElseThrow();
        if (step.validation().isPresent()) {
            ReviewValidation validation = step.validation().orElseThrow();
            if (!currentValidation(run, validation)) {
                return step.repair() ? INCOMPLETE_REPORT : REPAIR;
            }
            if (validation.needsEvidence() && ReviewValidationPolicy.evidenceRoundsRemaining(run) > 0) {
                return COLLECT_EVIDENCE;
            }
            if (!validation.coverage().complete() || !validation.coverage().omissions().isEmpty()
                    || !run.latestSealedInvestigation().orElseThrow().investigation().orElseThrow().completePerspectives()) {
                return INCOMPLETE_COVERAGE;
            }
            return ACCEPT;
        }
        if (run.coverage().filter(coverage -> !coverage.complete() || !coverage.omissions().isEmpty()).isPresent()) {
            return INCOMPLETE_COVERAGE;
        }
        if (step.investigation().isPresent()) {
            return VALIDATE;
        }
        return step.repair() ? INCOMPLETE_REPORT : REPAIR;
    }

    private void repairAssignment(ReviewRun run, AgentTask task)
    {
        ReviewStep step = run.currentStep().orElseThrow();
        // A stale sealed report needs a new identity: replaying its old operation key would restore the stale result.
        boolean stale = step.validation().filter(report -> !currentValidation(run, report)).isPresent();
        ReviewRun repairing = stale ? run.withStep(step.next(step.kind()).forRepair(), Instant.now(clock)) : run.replaceCurrentStep(step.forRepair(), Instant.now(clock));
        startFollowup(store.updateRun(repairing.withCompletionRepairUsed(Instant.now(clock))), task);
    }

    /** Tool admission checks again at acceptance, since a retained finding can be edited between writes. */
    private boolean currentValidation(ReviewRun run, ReviewValidation validation)
    {
        Optional<ReviewStep> investigation = run.latestSealedInvestigation();
        if (investigation.isEmpty() || investigation.orElseThrow().number() != validation.investigationStep()) {
            return false;
        }
        ReviewInvestigation report = investigation.orElseThrow().investigation().orElseThrow();
        int existingCandidates = report.candidates().size();
        int candidates = existingCandidates + validation.newCandidates().size();
        if (validation.candidates().size() != candidates || validation.candidates().stream().anyMatch(candidate -> candidate.candidate() > candidates)) {
            return false;
        }
        for (ReviewCandidateValidation candidate : validation.candidates()) {
            if (ReviewValidationPolicy.settlesNewCandidate(run, report, candidate.candidate(), candidate.outcome())) {
                return false;
            }
            if (!run.evidence().keySet().containsAll(candidate.evidenceRefs())) {
                return false;
            }
            if (candidate.outcome() == ReviewCandidateValidation.Outcome.SUPPORTED) {
                if (ReviewValidationPolicy.changesCarriedFinding(report, candidate.candidate(), candidate.findingId())) {
                    return false;
                }
                Optional<ReviewFinding> finding = candidate.findingId().flatMap(store::findFinding);
                if (ReviewValidationPolicy.findingProblem(run, finding, candidate.findingRevision(), candidate.evidenceRefs()).isPresent()) {
                    return false;
                }
            }
        }
        if (validation.selectedFindingIds().stream()
                .anyMatch(id -> store.findFinding(id).filter(finding -> ReviewValidationPolicy.supportedSelection(run, finding, validation.candidates())).isEmpty())) {
            return false;
        }
        if (!validation.coverage().complete()) {
            return true;
        }
        List<ReviewFinding> findings = store.listFindings(run.reviewId());
        Set<String> supported = validation.candidates().stream()
                .filter(candidate -> candidate.outcome() == ReviewCandidateValidation.Outcome.SUPPORTED)
                .flatMap(candidate -> candidate.findingId().stream())
                .collect(toImmutableSet());
        return ReviewValidationPolicy.carriesOpenFindings(run, report.candidates(), findings) && ReviewValidationPolicy.supportsOpenFindings(run, supported, findings);
    }

    private AgentReview incomplete(AgentReview review, ReviewRun run, String reason)
    {
        Instant now = Instant.now(clock);
        ReviewRun recorded = run.currentStep().flatMap(ReviewStep::validation).map(report -> run.withCoverage(report.coverage(), now)).orElse(run);
        return endRun(review, recorded, ReviewRun.State.INCOMPLETE, Optional.of(reason), now);
    }

    /** Ends a run that was not accepted. Nothing follows it up until the user resumes the review. */
    private AgentReview endRun(AgentReview review, ReviewRun run, ReviewRun.State state, Optional<String> reason, Instant now)
    {
        store.updateRun(run.ended(state, reason, now));
        return store.updateReview(review.withFollowUpPaused(true, now));
    }

    private void startFollowup(ReviewRun run, AgentTask task)
    {
        String key = run.currentStep().orElseThrow().key(run.id());
        AgentTurn accepted;
        try {
            Optional<AgentTurn> existing = turns.findTurnByIdempotencyKey(task.id(), key);
            if (existing.isPresent()) {
                accepted = existing.orElseThrow();
            }
            else {
                accepted = startAssignment(run, new StartAgentTurnCommand(task.id(), untyped(ReviewPrompts.stepRequest(run)), ImmutableList.of(), key));
            }
        }
        catch (RuntimeException failure) {
            if (turns.findTurnByIdempotencyKey(task.id(), key).isEmpty()) {
                // A queued question or a Send can take the task between steps. Its end reconciles this review, which starts the step then.
                if (failure instanceof AgentConflictException && turnStore.findActive(task.id()).isPresent()) {
                    return;
                }
                endRun(store.requireReview(run.reviewId()), store.findRun(run.id()).orElseThrow(), ReviewRun.State.FAILED,
                        Optional.of("Cannot continue the review: " + failure.getMessage()), Instant.now(clock));
            }
            throw failure;
        }
        ReviewRun current = store.findRun(run.id()).orElseThrow();
        attachTurn(current, accepted);
    }

    private ReviewRun attachTurn(ReviewRun run, AgentTurn turn)
    {
        if (run.turnIds().contains(turn.id().toString())) {
            return run;
        }
        return store.updateRun(run.withTurn(turn.id().toString(), Instant.now(clock)));
    }

    private AgentTurn startAssignment(ReviewRun run, StartAgentTurnCommand command)
    {
        for (int attempt = 0; ; attempt++) {
            try {
                return turns.findTurnByIdempotencyKey(command.taskId(), command.idempotencyKey()).orElseGet(() -> turns.start(command));
            }
            catch (RuntimeException failure) {
                Optional<AgentTurn> accepted = turns.findTurnByIdempotencyKey(command.taskId(), command.idempotencyKey());
                if (accepted.isPresent()) {
                    return accepted.orElseThrow();
                }
                // No accepted turn means no later lifecycle event will drive recovery. Retry this unsent launch once here.
                if (attempt != 0 || store.requireReview(run.reviewId()).followUpPaused() || !idle(tasks.get(command.taskId()))
                        || failure instanceof AgentConflictException
                        || (failure instanceof AgentProviderUnavailableException unavailable && unavailable.status().readiness() != TEMPORARILY_UNAVAILABLE)) {
                    throw failure;
                }
                log.warn("Review {} could not launch its assignment; retrying the unsent request: {}", run.reviewId(), failure.toString());
            }
        }
    }

    /**
     * Starts a new-head review or retries a failed run only when the user chooses Update or Resume.
     * A head that carries the change the last accepted review read gets that review instead of another pass.
     * Synchronization and experiment cleanup hold the same mutation claim as ordinary task writers.
     */
    private void followHead(AgentReview review, boolean retry, List<String> commits)
    {
        followHead(review, retry, false, commits, Optional.empty(), Optional.empty());
    }

    /**
     * Follows the head as {@link #followHead(AgentReview, boolean, List)} does.
     *
     * @param again the user asks for the whole change at a head where only the new lines were read
     */
    private void followHead(AgentReview review, boolean retry, boolean again, List<String> commits, Optional<Snapshot> authorizedSnapshot, Optional<String> focus)
    {
        List<ReviewRun> runs = store.listRuns(review.id());
        Optional<ReviewRun> latest = latestFindingsRun(runs);
        if (runs.stream().anyMatch(ReviewRun::active) || review.observedHeadSha().isEmpty()) {
            return;
        }
        String head = review.observedHeadSha().orElseThrow();
        TaskId taskId = TaskId.valueOf(review.taskId());
        AgentTask task = tasks.get(taskId);
        if (!idle(task)) {
            return;
        }
        if (!turns.queued(taskId).isEmpty()) {
            // The working copy moves only with an empty queue; saying so beats an Update or Resume that silently does nothing.
            throw new ReviewConflictException("A question is still waiting in the queue; resume or remove it in the conversation first");
        }
        WorkspaceRepositoryContext workspace = repositories.requireReadyRepository(review.workspaceId());
        Snapshot snapshot = authorizedSnapshot.orElseGet(() -> review.replay().isPresent() ? ReviewSnapshots.frozen(runs.getFirst()) : review.sourceTaskId()
                .map(ignored -> localSnapshot(sourceTask(review), workspace, review.number()))
                .orElseGet(() -> snapshots.pullRequest(workspace, review.repo(), review.number().orElseThrow())));
        // A retry at the same head keeps its commit selection; any other run covers the whole change.
        List<ReviewCommit> selected = !commits.isEmpty() ? selectCommits(snapshot, commits) : latest
                .filter(run -> retry && run.scope() == ReviewRun.Scope.COMMITS && run.headSha().equals(snapshot.headSha()))
                .map(ReviewRun::commits).orElse(ImmutableList.of());
        // The base tip only locates the merge base; it moves with every unrelated base-branch commit, so it is not part of the reviewed scope.
        // A commit selection read only part of its head, so the whole change is still unreviewed.
        boolean changed = latest.map(run -> run.scope() == ReviewRun.Scope.COMMITS || !run.headSha().equals(snapshot.headSha())
                || !run.worktreeTreeSha().equals(snapshot.worktreeTreeSha())
                || !run.baseRef().equals(snapshot.baseRef())
                || !run.mergeBaseSha().equals(snapshot.mergeBaseSha())).orElse(true);
        List<ReviewFinding> findings = store.listFindings(review.id());
        boolean needsReassessment = findings.stream().anyMatch(finding -> finding.state() == ReviewFinding.State.OPEN
                && (finding.outdated() || !finding.validatedHeadSha().equals(snapshot.worktreeTreeSha().orElse(snapshot.headSha()))));
        // A run that read only the new lines leaves outdated drafts as they are, so at its head they never start another one.
        boolean newLinesRead = latest.filter(ReviewRun::newLinesOnly).isPresent();
        // Commits chosen at a reviewed head still need their own run.
        if (!changed && !retry && !(newLinesRead ? again : needsReassessment) && commits.isEmpty()) {
            return;
        }
        if (!snapshot.headSha().equals(head)) {
            store.updateReview(review.withObservedHead(snapshot.headSha(), Instant.now(clock)));
        }
        Optional<ReviewRun> previous = lastCompleteRun(runs);
        // Decided before the worktree moves, while the reviewed head is still the one checked out.
        Optional<List<ReviewFinding>> carried = changed ? carriedFindings(review, workspace, snapshot, previous, findings) : Optional.empty();
        // Compared with the fetched head: a retry can find a newer head than the observed one, and every run must sit where the worktree does.
        try {
            turns.synchronizeWorktree(taskId, task.version(),
                    claimed -> worktreeSync.moveWorktree(claimed, review.worktreeHeadSha().or(() -> latest.map(ReviewRun::headSha)), snapshot.headSha(), workspace));
            store.updateReview(store.requireReview(review.id()).withWorktreeHead(snapshot.headSha(), Instant.now(clock)));
            worktreeSync.clearFailure(review.id());
        }
        catch (ReviewConflictException | AgentConflictException refusal) {
            store.updateReview(store.findReview(review.id()).orElseThrow().withFollowUpPaused(true, Instant.now(clock)));
            throw new ReviewConflictException(refusal.getMessage(), refusal);
        }
        if (carried.isPresent()) {
            carry(store.findReview(review.id()).orElseThrow(), snapshot, runs.size() + 1, previous.orElseThrow(), carried.orElseThrow());
            return;
        }
        AgentReview following = store.findReview(review.id()).orElseThrow();
        // At an unchanged head a run is repeated as it was, unless the user asks for the whole change.
        if ((changed || (newLinesRead && !again)) && selected.isEmpty() && focus.isEmpty() && fewNewLines(review, snapshot, previous)) {
            startNewLines(following, snapshot, runs.size() + 1, previous.orElseThrow(), runs, findings);
            return;
        }
        startRun(following, snapshot, runs.size() + 1, previous, findings, selected, focus);
    }

    /** Whether so little of a pull request is new since its last review that only the new lines need a read. */
    private static boolean fewNewLines(AgentReview review, Snapshot snapshot, Optional<ReviewRun> previous)
    {
        return review.sourceTaskId().isEmpty() && review.replay().isEmpty()
                && previous.filter(run -> !run.headSha().equals(snapshot.headSha()) && run.baseRef().equals(snapshot.baseRef())
                        && ReviewNewLines.between(run.diff(), snapshot.diff()).count() <= ReviewNewLines.LIMIT).isPresent();
    }

    /** Starts a run that reads only what is new since the reviewed one. The second reader and the checker do all of it, so no turn starts. */
    private void startNewLines(AgentReview review, Snapshot snapshot, int ordinal, ReviewRun reviewed, List<ReviewRun> runs, List<ReviewFinding> findings)
    {
        Set<String> unfinished = runs.stream().filter(run -> run.ordinal() > reviewed.ordinal() && run.state() != ReviewRun.State.ACCEPTED).map(ReviewRun::id)
                .collect(toImmutableSet());
        // No validation will settle what an unfinished run saved, and left open it would keep this run from saving the same comment.
        findings.stream()
                .filter(finding -> finding.state() == ReviewFinding.State.OPEN && finding.origin() == ReviewFinding.Origin.AUTOMATIC && unfinished.contains(finding.runId()))
                .map(finding -> finding.withState(ReviewFinding.State.WITHDRAWN, Optional.of("The review that saved this did not finish"), Instant.now(clock)))
                .forEach(store::updateFinding);
        ReviewRun run = insertRun(review, snapshot, ordinal, ReviewRun.Scope.INCREMENTAL, Optional.of(reviewed.sourceRevision()), ReviewStep.initial());
        startSecondReader(review, run, tasks.get(TaskId.valueOf(review.taskId())));
    }

    /**
     * The open findings as they stand at a new head that carries the change the last accepted review read. Empty when that
     * review cannot simply be carried: the change differs, or an open finding is not exactly as that review left it,
     * which a discussion revision, a pending reassessment or lines that no longer map all mean.
     */
    private Optional<List<ReviewFinding>> carriedFindings(AgentReview review, WorkspaceRepositoryContext workspace, Snapshot snapshot, Optional<ReviewRun> accepted,
            List<ReviewFinding> findings)
    {
        if (accepted.isEmpty() || review.replay().isPresent() || review.sourceTaskId().isPresent()) {
            return Optional.empty();
        }
        ReviewRun reviewed = accepted.orElseThrow();
        List<ReviewCandidateValidation> conclusions = reviewed.currentStep().flatMap(ReviewStep::validation).map(ReviewValidation::candidates).orElse(ImmutableList.of());
        ReviewDiffAnchors anchors = ReviewDiffAnchors.of(snapshot.diff());
        Instant now = Instant.now(clock);
        ImmutableList.Builder<ReviewFinding> carried = ImmutableList.builder();
        for (ReviewFinding finding : findings) {
            // A run that read only the new lines left the drafts outdated whose lines had changed; they stay so.
            if (finding.state() != ReviewFinding.State.OPEN
                    || (reviewed.newLinesOnly() && finding.outdated() && !finding.validatedHeadSha().equals(reviewed.headSha()))) {
                continue;
            }
            boolean settled = !finding.outdated() && finding.validatedHeadSha().equals(reviewed.headSha())
                    && conclusions.stream().anyMatch(conclusion -> conclusion.outcome() == ReviewCandidateValidation.Outcome.SUPPORTED
                            && conclusion.findingId().equals(Optional.of(finding.id())) && conclusion.findingRevision().equals(Optional.of(finding.revision())));
            Optional<ReviewAnchor> anchor = finding.anchor().flatMap(anchors::remap);
            if (!settled || anchor.isPresent() != finding.anchor().isPresent()) {
                return Optional.empty();
            }
            carried.add(finding.carried(anchor, snapshot.headSha(), now));
        }
        // Asked last: the findings are already in memory, and the change needs Git.
        return sameChange(git, workspace.repository(), reviewed, snapshot.baseRef(), snapshot.mergeBaseSha(), snapshot.headSha())
                ? Optional.of(carried.build()) : Optional.empty();
    }

    /**
     * Records the accepted review at a head with the same change, without a turn: a run that is already accepted and holds
     * the reviewed run's report, coverage and evidence, and the open findings and the points still set aside where they now sit.
     */
    private void carry(AgentReview review, Snapshot snapshot, int ordinal, ReviewRun reviewed, List<ReviewFinding> findings)
    {
        Instant now = Instant.now(clock);
        ReviewDiffAnchors anchors = ReviewDiffAnchors.of(snapshot.diff());
        List<ReviewFinding> known = store.listFindings(review.id());
        List<ReviewStep> steps = reviewed.steps().stream().map(step -> new ReviewStep(step.number(), step.kind(), step.repair(), step.investigation(),
                step.validation().map(validation -> validation.withCandidates(validation.candidates().stream()
                        .map(point -> point.withAside(ReviewFindingService.stillSetAside(point, reviewed, known, anchors))).collect(toImmutableList())))))
                .collect(toImmutableList());
        ReviewRun run = new ReviewRun(
                UUID.randomUUID().toString(), review.id(), ordinal, reviewed.newLinesOnly() ? ReviewRun.Scope.INCREMENTAL : ReviewRun.Scope.FULL,
                snapshot.baseRef(), snapshot.baseSha(), snapshot.mergeBaseSha(),
                snapshot.headSha(), snapshot.worktreeTreeSha(),
                Optional.of(reviewed.headSha()), snapshot.commits(), snapshot.diff(), ImmutableList.of(), ReviewRun.State.RUNNING, reviewed.coverage(),
                reviewed.investigation(), steps, false, ImmutableMap.of(), reviewed.evidence(), ImmutableList.of(), Optional.empty(), 0, now, now, Optional.empty());
        // One transaction: a run left RUNNING with the copied, already sealed steps would start a turn for nothing.
        store.carryRun(review.withLatestCompletedRun(run.id(), now), run.ended(ReviewRun.State.ACCEPTED, Optional.of("The change and its commit messages are identical to "
                + "the reviewed head `" + abbreviate(reviewed.headSha()) + "`, so that review was carried to this head without another pass."), now), findings);
    }

    /** Starts a commits review when commits are chosen, else one of the whole change. */
    private void startRun(AgentReview review, Snapshot snapshot, int ordinal, Optional<ReviewRun> previous, List<ReviewFinding> findings, List<ReviewCommit> selected,
            Optional<String> focus)
    {
        Instant now = Instant.now(clock);
        ReviewRun run = insertRun(review, selected.isEmpty() ? snapshot : snapshot.withCommits(selected), ordinal,
                selected.isEmpty() ? ReviewRun.Scope.FULL : ReviewRun.Scope.COMMITS, previous.map(ReviewRun::sourceRevision), ReviewStep.initial());
        AgentTurn turn;
        try {
            for (ReviewFinding finding : findings) {
                if (finding.state() == ReviewFinding.State.WITHDRAWN) {
                    continue;
                }
                store.updateFinding(finding.pendingReassessment(now));
            }
            turn = startAssignment(run, new StartAgentTurnCommand(
                    TaskId.valueOf(review.taskId()),
                    ReviewPrompts.reviewRequest(review, run, focus),
                    ImmutableList.of(),
                    run.currentStep().orElseThrow().key(run.id())));
        }
        catch (RuntimeException failure) {
            ReviewRun current = store.findRun(run.id()).orElse(run);
            if (turns.findTurnByIdempotencyKey(TaskId.valueOf(review.taskId()), current.currentStep().orElseThrow().key(current.id())).isEmpty()) {
                endRun(store.requireReview(review.id()), current, ReviewRun.State.FAILED, Optional.of("Cannot start the review turn: " + failure.getMessage()), Instant.now(clock));
            }
            throw failure;
        }
        // If this write fails after turn acceptance, reconciliation reattaches that same request.
        attachTurn(store.findRun(run.id()).orElseThrow(), turn);
        startSecondReader(review, run, tasks.get(TaskId.valueOf(review.taskId())));
    }

    /** The second reader reads beside the investigation, or alone when only the new lines are read. What follows waits for it, and its end reconciles this review. */
    private void startSecondReader(AgentReview review, ReviewRun run, AgentTask task)
    {
        sweeps.start(review, run, task, () -> {
            reconcile(review.id());
            checkCandidates(review.id());
        });
    }

    private ReviewRun insertRun(AgentReview review, Snapshot snapshot, int ordinal, ReviewRun.Scope scope, Optional<String> priorHead, ReviewStep step)
    {
        Instant now = Instant.now(clock);
        snapshot.worktreeTreeSha().ifPresent(tree -> browse.require(tasks.get(TaskId.valueOf(review.taskId())).worktree(),
                "update-ref", "refs/shifting/review-trees/" + tree, tree));
        return store.insertRun(new ReviewRun(
                UUID.randomUUID().toString(), review.id(), ordinal, scope, snapshot.baseRef(), snapshot.baseSha(), snapshot.mergeBaseSha(),
                snapshot.headSha(), snapshot.worktreeTreeSha(), priorHead,
                snapshot.commits(), snapshot.diff(), ImmutableList.of(), ReviewRun.State.RUNNING, Optional.empty(), Optional.empty(),
                ImmutableList.of(step), false, ImmutableMap.of(), ImmutableMap.of(), ImmutableList.of(), Optional.empty(), 0, now, now, Optional.empty()));
    }

    private AgentTask sourceTask(AgentReview review)
    {
        try {
            return tasks.getInteractive(review.workspaceId(), TaskId.valueOf(review.sourceTaskId().orElseThrow()));
        }
        catch (AgentTaskNotFoundException failure) {
            throw new ReviewConflictException("The development task was deleted; retained review results remain available", failure);
        }
    }

    private OptionalInt sourcePullRequest(AgentTask source, String repository)
    {
        Path checkout = snapshots.sourceCheckout(source);
        Optional<Integer> assigned = assignments.findByTaskId(source.id().toString())
                .filter(assignment -> assignment.repo().equalsIgnoreCase(repository)).map(PullRequestTask::number);
        if (assigned.isPresent()) {
            return OptionalInt.of(assigned.orElseThrow());
        }
        TaskWorktree worktree = source.taskWorktree().orElseThrow(() -> new ReviewConflictException("The development task has no worktree"));
        GitCommandRunner.Result currentBranch = browse.read(checkout, "symbolic-ref", "--quiet", "--short", "HEAD");
        List<String> branches = currentBranch.successful() && !currentBranch.truncated()
                ? ImmutableList.of(worktree.generatedBranch(), currentBranch.output().strip()) : ImmutableList.of(worktree.generatedBranch());
        return branches.stream().distinct()
                .flatMap(branch -> pullRequestStore.findByHeadRef(repository, branch).stream())
                .filter(pr -> pr.origin() == PullRequest.Origin.AUTHORED).mapToInt(PullRequest::number).max();
    }

    private Snapshot localSnapshot(AgentTask source, WorkspaceRepositoryContext workspace, OptionalInt number)
    {
        AtomicReference<Snapshot> snapshot = new AtomicReference<>();
        AgentTask current = tasks.get(source.id());
        turns.synchronizeWorktree(source.id(), current.version(), claimed -> snapshot.set(snapshots.local(claimed, workspace, number)));
        return snapshot.get();
    }

    /**
     * The model this workspace's reviews run with: its Review override, else
     * the global Review value, else Development. The setting is frozen into
     * the task at review creation; later global changes reach new reviews only.
     * An explicit composer choice updates the existing task defaults.
     */
    private ModelSelection selectModel(String workspaceId)
    {
        AgentModelSetting setting = models.agentModel(AgentModelType.REVIEW, Optional.ofNullable(workspaceId));
        return new ModelSelection(
                new AgentLaneId(setting.configId()),
                new AgentTaskDefaults(Optional.of(setting.model()), setting.effort(), AgentPermissionPolicy.AUTO, Optional.empty()));
    }

    private AgentReviewProjection projection(String reviewId)
    {
        return projection(store.requireReview(reviewId), true);
    }

    private AgentReviewProjection projection(AgentReview review, boolean inspectWorktree)
    {
        String reviewId = review.id();
        List<ReviewRun> runs = store.listRuns(reviewId);
        TaskId taskId = TaskId.valueOf(review.taskId());
        AgentTask task = tasks.get(taskId);
        Optional<AgentTurn> active = activeTurn(task);
        AgentCapabilities capabilities = lanes.capabilities(task.laneId());
        int pendingApprovals = active.map(turn -> approvals.listPending(turn.id()).size()).orElse(0);
        List<QueuedAgentInput> queuedInputs = task.state() == TaskState.OPEN ? turns.queued(taskId) : ImmutableList.of();
        List<String> queued = queuedInputs.stream().map(QueuedAgentInput::id).map(Object::toString).collect(toImmutableList());
        List<ReviewFinding> findings = store.listFindings(reviewId);
        Optional<PullRequest> request = review.number().stream().mapToObj(number -> pullRequests.findWorkspaceStored(review.workspaceId(), review.repo(), number))
                .flatMap(Optional::stream).findFirst();
        return new AgentReviewProjection(
                review,
                runs,
                findings,
                store.listMessages(reviewId).stream().map(message -> messageView(taskId, message)).collect(toImmutableList()),
                new AgentReviewProjection.TaskView(
                        task.id().toString(),
                        review.workspaceId(),
                        task.state().name(),
                        task.version(),
                        task.laneId().value(),
                        lanes.label(task.laneId()),
                        task.defaults().model(),
                        task.defaults().effort(),
                        task.defaults().serviceTier(),
                        task.defaults().laneId().orElse(task.laneId()).value(),
                        task.worktreeMutationClaim().map(claim -> claim.kind().name()),
                        capabilities.steering(),
                        capabilities.nestedAgentActivity()),
                active.map(turn -> new AgentReviewProjection.TurnView(turn.id().toString(), turn.state().name(), turn.startedAt(), turn.cancellationRequestedAt())),
                queued,
                queuedInputs.stream().findFirst().filter(input -> input.state() == QueuedAgentInput.State.PAUSED).flatMap(QueuedAgentInput::pauseReason),
                pendingApprovals,
                runs.stream().flatMap(run -> run.turnIds().stream()).collect(toImmutableList()),
                review.number().stream().mapToObj(number -> pullRequests.findWorkspaceHostingRepositoryId(review.workspaceId())
                                .flatMap(repositoryId -> publications.draftForReview(repositoryId, review, runs, findings, request)))
                        .flatMap(Optional::stream).findFirst(),
                request,
                inspectWorktree ? worktreeSync.view(review, task, runs) : Optional.empty());
    }

    private AgentReviewProjection.MessageView messageView(TaskId taskId, ReviewMessage message)
    {
        if (message.author() == ReviewMessage.Author.USER && message.developerTaskId().isPresent()) {
            InputDelivery delivery = InputDelivery.find(queueStore, turnStore, TaskId.valueOf(message.developerTaskId().orElseThrow()), ReviewFindingService.developerKey(message));
            return new AgentReviewProjection.MessageView(message, Optional.empty(), Optional.empty(), delivery.waiting());
        }
        // Delivery identity must stay readable after the generated prompt blob expires.
        // Acceptance precedes provider startup; do not wait for start/enqueue to return before showing the question card.
        boolean dispatching = message.author() == ReviewMessage.Author.USER && message.turnId().isEmpty() && message.queuedInputId().isEmpty();
        String key = "review-ask:" + message.id();
        Optional<QueuedAgentInput> queued = message.queuedInputId().map(QueuedInputId::valueOf).flatMap(queueStore::find)
                .or(() -> dispatching ? queueStore.findQueuedByIdempotencyKey(taskId, key) : Optional.empty());
        return new AgentReviewProjection.MessageView(message,
                queued.flatMap(QueuedAgentInput::turnId).map(Object::toString).or(message::turnId)
                        .or(() -> dispatching ? turnStore.findByIdempotencyKey(taskId, key).map(turn -> turn.id().toString()) : Optional.empty()),
                queued.flatMap(QueuedAgentInput::messageEventId).map(Object::toString), false);
    }

    /** The turn holding the task's worktree claim, if one is accepted or running. */
    private Optional<AgentTurn> activeTurn(AgentTask task)
    {
        return task.claimingTurnId().map(turns::get).filter(turn -> turn.state().active());
    }

    private static void requireNoLocalRun(AgentTask task)
    {
        if (task.worktreeMutationClaim().filter(claim -> claim.kind() == WorktreeMutationClaim.Kind.LOCAL_RUN).isPresent()) {
            throw new ReviewConflictException("A run is using this working copy");
        }
    }

    static boolean idle(AgentTask task)
    {
        return task.state() == TaskState.OPEN && task.worktreeMutationClaim().isEmpty();
    }

    private Optional<ReviewRun> latestRun(String reviewId)
    {
        List<ReviewRun> runs = store.listRuns(reviewId);
        return runs.isEmpty() ? Optional.empty() : Optional.of(runs.getLast());
    }

    static Optional<ReviewRun> latestFindingsRun(List<ReviewRun> runs)
    {
        return runs.stream().filter(run -> !run.explanationOnly()).reduce((first, second) -> second);
    }

    /** The last run that left nothing of its change unread, which a later one starts from. A run of chosen commits read only a part. */
    static Optional<ReviewRun> lastCompleteRun(List<ReviewRun> runs)
    {
        return runs.stream()
                .filter(run -> !run.explanationOnly() && run.scope() != ReviewRun.Scope.COMMITS && run.state() == ReviewRun.State.ACCEPTED
                        && run.coverage().filter(coverage -> coverage.complete() && coverage.omissions().isEmpty()).isPresent())
                .reduce((first, second) -> second);
    }

    private AgentReview requireOpen(String reviewId)
    {
        return requireOpen(store, reviewId);
    }

    static AgentReview requireOpen(AgentReviewStore store, String reviewId)
    {
        AgentReview review = store.requireReview(reviewId);
        if (review.state() != AgentReview.State.OPEN) {
            throw new ReviewConflictException("The review has ended");
        }
        return review;
    }

    static String normalize(String repo)
    {
        return requireNonNull(repo, "repo is null").toLowerCase(Locale.ROOT);
    }

    /** The chosen pull request commits; empty when none or all are chosen, which reviews the whole change. */
    private static List<ReviewCommit> selectCommits(Snapshot snapshot, List<String> shas)
    {
        List<String> all = snapshot.commits().stream().map(ReviewCommit::sha).collect(toImmutableList());
        if (shas.isEmpty() || shas.equals(all)) {
            return ImmutableList.of();
        }
        int first = all.indexOf(shas.getFirst());
        if (first < 0 || first + shas.size() > all.size() || !all.subList(first, first + shas.size()).equals(shas)) {
            // The picker loaded before a force push, or the selection skips a commit.
            throw new ReviewConflictException("The chosen commits are not consecutive commits of this pull request; choose them again");
        }
        return snapshot.commits().subList(first, first + shas.size());
    }

    enum CompletionAction
    {
        VALIDATE,
        COLLECT_EVIDENCE,
        REPAIR,
        ACCEPT,
        INCOMPLETE_COVERAGE,
        INCOMPLETE_REPORT
    }

    private record ModelSelection(AgentLaneId laneId, AgentTaskDefaults defaults) {}

    /**
     * Where a replay reviews: the past head, and the commit its pull request branched from.
     *
     * @param mergeBaseSha where the pull request branched from its base branch, which is the replay's base
     */
    public record ReplayStart(AgentReview.Replay replay, String headSha, String baseRef, String mergeBaseSha) {}

    static boolean sameChange(GitCommandRunner git, Path repository, ReviewRun reviewed, String baseRef, String mergeBaseSha, String headSha)
    {
        if (!reviewed.baseRef().equals(baseRef)) {
            return false;
        }
        Optional<String> read = change(git, repository, reviewed.mergeBaseSha(), reviewed.headSha());
        return read.isPresent() && read.equals(change(git, repository, mergeBaseSha, headSha));
    }

    private static Optional<String> change(GitCommandRunner git, Path repository, String mergeBaseSha, String headSha)
    {
        GitCommandRunner.Result messages = git.runLocalBoundedStdout(repository, Duration.ofSeconds(30), 32 * 1024 * 1024,
                ImmutableList.of("log", "--no-merges", "--reverse", GitText.format("%B"), mergeBaseSha + ".." + headSha));
        GitCommandRunner.Result patch = git.runLocalBoundedStdout(repository, Duration.ofSeconds(30), 32 * 1024 * 1024,
                ImmutableList.of("diff", "--binary", "--no-color", "--no-ext-diff", "--no-textconv", mergeBaseSha, headSha));
        if (!messages.successful() || messages.truncated() || !patch.successful() || patch.truncated()) {
            return Optional.empty();
        }
        GitCommandRunner.Result patchId = git.patchId(repository, patch.output());
        return patchId.successful() && !patchId.truncated() ? Optional.of(messages.output() + patchId.output()) : Optional.empty();
    }
}
