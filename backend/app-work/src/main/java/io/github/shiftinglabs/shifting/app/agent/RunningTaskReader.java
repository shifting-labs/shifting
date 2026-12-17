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
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTurn;
import io.github.shiftinglabs.shifting.agent.core.QueuedAgentInput;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TaskState;
import io.github.shiftinglabs.shifting.agent.core.TaskWorktree;
import io.github.shiftinglabs.shifting.agent.core.WorktreeMutationClaim;
import io.github.shiftinglabs.shifting.agent.core.store.AgentApprovalStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTurnStore;
import io.github.shiftinglabs.shifting.agent.core.store.QueuedInputStore;
import io.github.shiftinglabs.shifting.app.agent.RunningTask.Kind;
import io.github.shiftinglabs.shifting.app.agent.RunningTask.Status;
import io.github.shiftinglabs.shifting.app.ci.DevelopmentCiOwnership;
import io.github.shiftinglabs.shifting.app.service.settings.ModelSettingsService;
import io.github.shiftinglabs.shifting.app.workspace.TaskPullRequestOwnership;
import io.github.shiftinglabs.shifting.core.cherrypick.CherryPickExecution;
import io.github.shiftinglabs.shifting.core.cherrypick.CherryPickExecutionStore;
import io.github.shiftinglabs.shifting.core.cherrypick.CherryPickLifecycle;
import io.github.shiftinglabs.shifting.core.ci.CiAutofixRun;
import io.github.shiftinglabs.shifting.core.ci.CiAutofixStore;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.review.AgentReviewStore;
import io.github.shiftinglabs.shifting.core.review.ReviewRunOverview;
import io.github.shiftinglabs.shifting.core.store.IssueDevelopmentStore;
import io.github.shiftinglabs.shifting.core.store.JiraIssueTaskStore;
import io.github.shiftinglabs.shifting.core.store.PullRequestStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.Set;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableMap.toImmutableMap;
import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static java.util.Comparator.comparing;
import static java.util.Comparator.naturalOrder;
import static java.util.Comparator.reverseOrder;
import static java.util.Objects.requireNonNull;
import static java.util.stream.Collectors.groupingBy;

/** Projects existing local lifecycle facts; opening the sidebar never starts or changes work. */
@Service
public class RunningTaskReader
{
    private static final Duration COMPLETION_RETENTION = Duration.ofHours(8);

    private final WorkspaceStore workspaces;
    private final AgentTaskStore tasks;
    private final AgentTurnStore turns;
    private final AgentApprovalStore approvals;
    private final QueuedInputStore queues;
    private final AgentReviewStore reviews;
    private final CherryPickExecutionStore cherryPicks;
    private final CiAutofixStore ciFixes;
    private final PullRequestStore pullRequests;
    private final TaskPullRequestOwnership ownership;
    private final RelatedWorkspaceWork related;
    private final IssueDevelopmentStore issues;
    private final JiraIssueTaskStore jiraIssues;
    private final ModelSettingsService models;
    private final Clock clock;

    public RunningTaskReader(WorkspaceStore workspaces, AgentTaskStore tasks, AgentTurnStore turns, AgentApprovalStore approvals, QueuedInputStore queues,
            AgentReviewStore reviews, CherryPickExecutionStore cherryPicks, CiAutofixStore ciFixes, PullRequestStore pullRequests, TaskPullRequestOwnership ownership,
            RelatedWorkspaceWork related, IssueDevelopmentStore issues, JiraIssueTaskStore jiraIssues, ModelSettingsService models, Clock clock)
    {
        this.workspaces = requireNonNull(workspaces, "workspaces is null");
        this.tasks = requireNonNull(tasks, "tasks is null");
        this.turns = requireNonNull(turns, "turns is null");
        this.approvals = requireNonNull(approvals, "approvals is null");
        this.queues = requireNonNull(queues, "queues is null");
        this.reviews = requireNonNull(reviews, "reviews is null");
        this.cherryPicks = requireNonNull(cherryPicks, "cherryPicks is null");
        this.ciFixes = requireNonNull(ciFixes, "ciFixes is null");
        this.pullRequests = requireNonNull(pullRequests, "pullRequests is null");
        this.ownership = requireNonNull(ownership, "ownership is null");
        this.related = requireNonNull(related, "related is null");
        this.issues = requireNonNull(issues, "issues is null");
        this.jiraIssues = requireNonNull(jiraIssues, "jiraIssues is null");
        this.models = requireNonNull(models, "models is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    public List<RunningTask> current()
    {
        return current(ImmutableSet.of());
    }

    /**
     * Pinned tasks come back whatever their age, for the sidebar's Pinned rows. A task split from another shares one clock with it: the chain
     * stays while any task in it is live and leaves when the last one's eight hours end, and a split task never shows without its source.
     */
    public List<RunningTask> current(Set<String> pinned)
    {
        Instant now = clock.instant();
        Set<String> waitingTurns = approvals.listPending().stream().map(approval -> approval.request().turnId().toString()).collect(toImmutableSet());
        List<Workspace> retained = workspaces.findAllRetained();
        // A task checks out a fork's physical repository, but its pull requests are in the workspace's monitored one.
        Map<String, String> repositories = retained.stream().collect(toImmutableMap(Workspace::id, workspace -> workspace.monitoredRepository().fullName()));
        Map<String, String> parents = new HashMap<>();
        Set<String> waitingForMerge = new HashSet<>();
        for (Workspace workspace : retained) {
            related.links(workspace.id()).stream().filter(link -> link.kind().isEmpty()).forEach(link -> parents.put(link.targetTaskId(), link.sourceTaskId()));
            related.waiting(workspace.id()).forEach(link -> waitingForMerge.add(link.sourceTaskId()));
        }
        // Workspace history has no recent-page limit that could hide an older running task.
        Map<TaskId, AgentTask> visibleTasks = new LinkedHashMap<>();
        retained.stream()
                .flatMap(workspace -> tasks.listByWorkspace(workspace.id()).stream())
                .filter(task -> task.archivedAt().isEmpty())
                .filter(task -> !task.state().terminal() || task.updatedAt().plus(COMPLETION_RETENTION).isAfter(now) || pinned.contains(task.id().toString()))
                .forEach(task -> visibleTasks.put(task.id(), task));
        for (AgentTask task : ImmutableList.copyOf(visibleTasks.values())) {
            Optional<String> parent = Optional.ofNullable(parents.get(task.id().toString()));
            while (parent.isPresent() && !visibleTasks.containsKey(TaskId.valueOf(parent.orElseThrow()))) {
                Optional<AgentTask> found = tasks.find(TaskId.valueOf(parent.orElseThrow()))
                        .filter(value -> value.archivedAt().isEmpty() && value.workspaceId().filter(repositories::containsKey).isPresent());
                found.ifPresent(value -> visibleTasks.put(value.id(), value));
                parent = found.flatMap(value -> Optional.ofNullable(parents.get(value.id().toString())));
            }
        }
        Map<TaskId, AgentTurn> latestTurns = turns.findLatest(visibleTasks.keySet().stream().collect(toImmutableSet()));
        Map<String, Optional<String>> labels = new HashMap<>();
        Map<String, RunningTask> rows = new LinkedHashMap<>();
        for (AgentTask task : visibleTasks.values()) {
            read(task, repositories.get(task.workspaceId().orElseThrow()), waitingTurns, Optional.ofNullable(latestTurns.get(task.id())))
                    .map(row -> row.withFacts(task.defaults().model().flatMap(model -> labels.computeIfAbsent(task.laneId().value() + "/" + model,
                                    key -> Optional.of(models.modelLabel(task.laneId(), model)))),
                            task.interactive() ? issueNumber(task) : OptionalInt.empty(),
                            task.interactive() ? jiraIssues.findByTaskId(task.id().toString()).map(source -> source.source().key()) : Optional.empty(),
                            waitingForMerge.contains(task.id().toString())))
                    .ifPresent(row -> rows.put(row.id(), row));
        }
        return rows.values().stream()
                .collect(groupingBy(row -> root(row.id(), parents, rows), LinkedHashMap::new, toImmutableList()))
                .values().stream()
                .flatMap(chain -> {
                    // Live while any task in it runs, needs the user or is blocked; otherwise its last task's eight hours.
                    Optional<Instant> expiresAt = chain.stream().anyMatch(row -> row.expiresAt().isEmpty()) ? Optional.empty()
                            : chain.stream().map(row -> row.expiresAt().orElseThrow()).max(naturalOrder());
                    return chain.stream().map(row -> row.inChain(Optional.ofNullable(parents.get(row.id())).filter(rows::containsKey), expiresAt));
                })
                .filter(item -> item.expiresAt().map(at -> at.isAfter(now)).orElse(true) || pinned.contains(item.id()))
                .sorted(comparing((RunningTask task) -> task.expiresAt().isPresent()).thenComparing(RunningTask::startedAt, reverseOrder())
                        .thenComparing(RunningTask::id))
                .collect(ImmutableList.toImmutableList());
    }

    private static String root(String id, Map<String, String> parents, Map<String, RunningTask> rows)
    {
        String root = id;
        // ponytail: a split's source is always older, so the walk ends; the bound only guards a hand-edited link list.
        for (int depth = 0; depth < 64 && parents.containsKey(root) && rows.containsKey(parents.get(root)); depth++) {
            root = parents.get(root);
        }
        return root;
    }

    private OptionalInt issueNumber(AgentTask task)
    {
        // ponytail: one lookup per row on each read; batch them by task ids if the sidebar's read shows up in profiles.
        return issues.findByTaskId(task.id().toString()).map(source -> OptionalInt.of(source.source().number())).orElse(OptionalInt.empty());
    }

    private Optional<RunningTask> read(AgentTask task, String repository, Set<String> waitingTurns, Optional<AgentTurn> latest)
    {
        Kind kind = Kind.TASK;
        String targetId = task.id().toString();
        String title = task.title();
        // A development task links the pull request assigned to it or opened from its branch, from stored rows only.
        Optional<PullRequest> linked = task.interactive() ? ownership.linkedPullRequest(task) : Optional.empty();
        OptionalInt number = linked.map(pr -> OptionalInt.of(pr.number())).orElse(OptionalInt.empty());
        Optional<String> branch = task.taskWorktree().map(TaskWorktree::generatedBranch);
        Optional<ReviewRunOverview> run = Optional.empty();
        if (!task.interactive()) {
            var review = reviews.findReviewByTask(task.id().toString());
            if (review.isPresent()) {
                kind = Kind.REVIEW;
                targetId = review.orElseThrow().id();
                // The latest run's state only, without parsing every run's diff and evidence: often several hundred KB a run, read every few seconds.
                run = Optional.ofNullable(reviews.summarizeRuns(ImmutableSet.of(targetId)).get(targetId));
                number = review.orElseThrow().number();
                // The stored task title is only "Review owner/repo#N"; the cached pull request title says what is being reviewed.
                OptionalLong pullRequestId = review.orElseThrow().pullRequestId();
                Optional<PullRequest> pullRequest = pullRequestId.isPresent() ? pullRequests.findById(pullRequestId.getAsLong()) : Optional.empty();
                title = pullRequest.map(PullRequest::title).orElse(title);
                branch = pullRequest.map(PullRequest::headRef);
            }
            else {
                var cherry = cherryPicks.findByAgentTaskId(task.id().toString());
                if (cherry.isPresent()) {
                    return Optional.of(cherryPick(task, repository, cherry.orElseThrow()));
                }
                var ci = ciFixes.findByAgentTaskId(task.id().toString()).filter(value -> value.scope().parentTaskId().isEmpty());
                return ci.map(value -> ciFix(task, repository, value));
            }
        }
        Instant startedAt = latest.map(AgentTurn::createdAt).orElse(task.createdAt());
        Optional<Instant> endedAt = latest.flatMap(AgentTurn::endedAt);
        Status status = latest.map(turn -> switch (turn.state()) {
            case ACCEPTED, RUNNING -> waitingTurns.contains(turn.id().toString()) ? Status.WAITING : Status.RUNNING;
            case COMPLETED -> Status.COMPLETED;
            case FAILED -> Status.FAILED;
            case CANCELLED, INTERRUPTED -> Status.STOPPED;
        }).orElse(Status.COMPLETED);
        if (task.state() == TaskState.FAILED) {
            status = Status.FAILED;
            endedAt = task.terminalAt();
        }
        else if (task.state() == TaskState.OPEN) {
            Optional<Status> ci = task.interactive() ? developmentCiStatus(task, linked) : Optional.empty();
            boolean queued = queues.listQueued(task.id()).stream()
                    .anyMatch(input -> !input.state().historical() && input.state() != QueuedAgentInput.State.PAUSED && input.state() != QueuedAgentInput.State.UNCERTAIN);
            if (task.worktreeMutationClaim().filter(claim -> claim.kind() == WorktreeMutationClaim.Kind.RECOVERY).isPresent()) {
                status = Status.BLOCKED;
                endedAt = Optional.empty();
            }
            else if (task.worktreeMutationClaim().filter(claim -> claim.kind() == WorktreeMutationClaim.Kind.TURN).isPresent()
                    || task.developmentContinuationUnfinished() || run.filter(newest -> !newest.state().terminal()).isPresent() || queued || ci.isPresent()) {
                if (status != Status.WAITING) {
                    status = ci.orElse(Status.RUNNING);
                }
                endedAt = Optional.empty();
            }
        }
        // A review can settle after its last turn; internal follow-up turns do not finish the row.
        if (status == Status.COMPLETED && run.isPresent() && run.orElseThrow().endedAt().filter(at -> !at.isBefore(startedAt)).isPresent()) {
            ReviewRunOverview finished = run.orElseThrow();
            endedAt = finished.endedAt();
            status = switch (finished.state()) {
                case ACCEPTED -> Status.COMPLETED;
                case STOPPED -> Status.STOPPED;
                case FAILED, INCOMPLETE -> Status.FAILED;
                case RUNNING -> Status.RUNNING;
            };
        }
        if (latest.isEmpty() && status == Status.COMPLETED) {
            return Optional.empty();
        }
        // A review's run spans several turns and starts a few seconds before its first one, so a running review counts from its run.
        Instant shownStart = run.filter(newest -> !newest.state().terminal()).map(ReviewRunOverview::createdAt).orElse(startedAt);
        return Optional.of(item(task, repository, kind, targetId, title, status, shownStart, endedAt, number, branch));
    }

    private Optional<Status> developmentCiStatus(AgentTask task, Optional<PullRequest> linked)
    {
        // A paused watch can outlive the merge if checks never pass. A repair still using the checkout needs to stay visible.
        Optional<PullRequest> merged = linked.filter(pr -> "merged".equalsIgnoreCase(pr.state()));
        return ciFixes.listByParentTaskId(task.id().toString()).stream().max(comparing(CiAutofixRun::createdAt))
                .filter(run -> run.status() != CiAutofixRun.Status.FINISHED)
                .filter(run -> DevelopmentCiOwnership.writing(run) || merged.filter(pr -> pr.number() == run.scope().pullRequest().number()
                        && pr.repo().equalsIgnoreCase(run.scope().pullRequest().repoFullName())).isEmpty())
                .map(RunningTaskReader::ciStatus);
    }

    private static RunningTask cherryPick(AgentTask task, String repository, CherryPickExecution execution)
    {
        CherryPickLifecycle lifecycle = execution.lifecycle();
        boolean needsUser = lifecycle.hold().isPresent() || (lifecycle.stage() == CherryPickLifecycle.Stage.SQUASH && lifecycle.squash().isEmpty());
        Status status = switch (execution.status()) {
            case RUNNING -> needsUser ? Status.WAITING : Status.RUNNING;
            case PAUSED -> Status.WAITING;
            case FINISHED -> execution.finishReason().orElseThrow() == CherryPickExecution.FinishReason.COMPLETED ? Status.COMPLETED : Status.STOPPED;
        };
        OptionalInt number = execution.delivery().flatMap(CherryPickExecution.Delivery::pullRequestNumber).map(OptionalInt::of).orElse(OptionalInt.empty());
        return item(task, repository, Kind.CHERRY_PICK, execution.id().toString(), task.title(), status, execution.createdAt(), execution.terminalAt(), number, Optional.empty());
    }

    private static RunningTask ciFix(AgentTask task, String repository, CiAutofixRun run)
    {
        Status status = ciStatus(run);
        int number = run.scope().pullRequest().number();
        return item(task, repository, Kind.CI_FIX, Integer.toString(number), "Get CI green on #" + number, status, run.createdAt(), run.terminalAt(),
                OptionalInt.of(number), Optional.of(run.scope().headRef()));
    }

    private static Status ciStatus(CiAutofixRun run)
    {
        return switch (run.status()) {
            case ACTIVE -> Status.RUNNING;
            case PAUSED -> Status.WAITING;
            case FINISHED -> switch (run.finishReason().orElseThrow()) {
                case GREEN -> Status.COMPLETED;
                case ERROR, MAX_ATTEMPTS -> Status.FAILED;
                case CANCELLED, STALE_HEAD, AUTHORIZATION_EXPIRED -> Status.STOPPED;
            };
        };
    }

    private static RunningTask item(AgentTask task, String repository, Kind kind, String targetId, String title, Status status, Instant startedAt,
            Optional<Instant> endedAt, OptionalInt number, Optional<String> branch)
    {
        return new RunningTask(task.id().toString(), task.workspaceId().orElseThrow(), title, repository, kind, targetId,
                status, startedAt, endedAt.map(at -> at.plus(COMPLETION_RETENTION)), number, branch, RunningTask.agent(task.laneId()),
                Optional.empty(), endedAt, Optional.empty(), OptionalInt.empty(), Optional.empty(), false);
    }
}
