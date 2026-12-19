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
import com.google.common.graph.GraphBuilder;
import com.google.common.graph.Graphs;
import com.google.common.graph.MutableGraph;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTurn;
import io.github.shiftinglabs.shifting.agent.core.CleanupState;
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
import io.github.shiftinglabs.shifting.core.domain.HomeTaskStart;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.domain.RecentReason;
import io.github.shiftinglabs.shifting.core.domain.RecentTouch;
import io.github.shiftinglabs.shifting.core.domain.SlackHandoff;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.review.AgentReviewStore;
import io.github.shiftinglabs.shifting.core.review.ReviewRunOverview;
import io.github.shiftinglabs.shifting.core.store.HomeTaskStartStore;
import io.github.shiftinglabs.shifting.core.store.IssueDevelopmentStore;
import io.github.shiftinglabs.shifting.core.store.JiraIssueTaskStore;
import io.github.shiftinglabs.shifting.core.store.PullRequestStore;
import io.github.shiftinglabs.shifting.core.store.RecentStore;
import io.github.shiftinglabs.shifting.core.store.SlackHandoffStore;
import io.github.shiftinglabs.shifting.core.store.TaskListDetailsStore;
import io.github.shiftinglabs.shifting.core.store.TaskListDetailsStore.WorkflowPull;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.stream.Stream;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableMap.toImmutableMap;
import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static java.util.Comparator.comparing;
import static java.util.Comparator.naturalOrder;
import static java.util.Comparator.reverseOrder;
import static java.util.Objects.requireNonNull;
import static java.util.function.BinaryOperator.maxBy;

/** Projects existing local lifecycle facts; opening the sidebar never starts or changes work. */
@Service
public class RunningTaskReader
{
    private static final Duration INACTIVITY_WINDOW = Duration.ofHours(8);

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
    private final TaskListDetailsStore details;
    private final RecentStore recent;
    private final SlackHandoffStore handoffs;
    private final HomeTaskStartStore homeStarts;
    private final Clock clock;

    public RunningTaskReader(WorkspaceStore workspaces, AgentTaskStore tasks, AgentTurnStore turns, AgentApprovalStore approvals, QueuedInputStore queues,
            AgentReviewStore reviews, CherryPickExecutionStore cherryPicks, CiAutofixStore ciFixes, PullRequestStore pullRequests, TaskPullRequestOwnership ownership,
            RelatedWorkspaceWork related, IssueDevelopmentStore issues, JiraIssueTaskStore jiraIssues, ModelSettingsService models,
            TaskListDetailsStore details, RecentStore recent, SlackHandoffStore handoffs, HomeTaskStartStore homeStarts, Clock clock)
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
        this.details = requireNonNull(details, "details is null");
        this.recent = requireNonNull(recent, "recent is null");
        this.handoffs = requireNonNull(handoffs, "handoffs is null");
        this.homeStarts = requireNonNull(homeStarts, "homeStarts is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    /** The work in Working: live, or finished or changed by the user within the inactivity window. */
    public List<RunningTask> current()
    {
        Instant now = clock.instant();
        return current(ImmutableSet.of(), ImmutableSet.of(), INACTIVITY_WINDOW).stream()
                .filter(task -> task.expiresAt().map(now::isBefore).orElse(true))
                .collect(toImmutableList());
    }

    /** Pinned items and Focus need the same task facts beyond the Working deadline. They never extend that deadline. */
    public List<RunningTask> current(Set<String> pinned, Set<String> pulls, Duration window)
    {
        Instant now = clock.instant();
        Instant since = now.minus(window);
        List<Workspace> retained = workspaces.findAllRetained();
        Map<String, String> parents = new HashMap<>();
        Set<String> waitingForMerge = new HashSet<>();
        for (Workspace workspace : retained) {
            // A split into another repository is still a sub-task of the task that started it.
            related.links(workspace.id()).forEach(link -> parents.put(link.targetTaskId(), link.sourceTaskId()));
            related.waiting(workspace.id()).forEach(link -> waitingForMerge.add(link.sourceTaskId()));
        }
        List<Group> groups = groups(retained, parents, pinned, pulls, since, now);
        Set<TaskId> ids = groups.stream().flatMap(group -> group.members().values().stream()).map(candidate -> candidate.task().id()).collect(toImmutableSet());
        Map<TaskId, AgentTurn> latest = turns.findLatest(ids);
        Set<String> waitingTurns = approvals.listPending().stream().map(approval -> approval.request().turnId().toString()).collect(toImmutableSet());
        Map<String, Optional<String>> labels = new HashMap<>();
        // ponytail: every hand-off on each read; there is one per Slack question the user handed to an agent, so they stay few.
        Map<String, String> slack = handoffs.all().stream().collect(toImmutableMap(SlackHandoff::taskId, SlackHandoff::plan, (first, second) -> second));
        Map<String, String> home = homeStarts.findByTaskIds(ids.stream().map(TaskId::toString).collect(toImmutableSet())).stream()
                .collect(toImmutableMap(HomeTaskStart::taskId, HomeTaskStart::prompt));
        ImmutableList.Builder<RunningTask> result = ImmutableList.builder();
        for (Group group : groups) {
            Map<String, RunningTask> rows = new LinkedHashMap<>();
            for (Candidate candidate : group.members().values()) {
                read(candidate, waitingTurns, Optional.ofNullable(latest.get(candidate.task().id()))).ifPresent(row -> rows.put(row.id(), row));
            }
            Optional<Instant> ended = rows.values().stream().flatMap(row -> row.endedAt().stream()).max(naturalOrder());
            Instant activeAt = ended.stream().reduce(group.activeAt(), maxBy(naturalOrder()));
            Instant changedAt = ended.stream().reduce(group.changedAt(), maxBy(naturalOrder()));
            boolean live = rows.values().stream().anyMatch(row -> row.endedAt().isEmpty());
            if (!live && !group.requested() && !activeAt.isAfter(since)) {
                continue;
            }
            Optional<Instant> expiresAt = live ? Optional.empty() : Optional.of(changedAt.plus(INACTIVITY_WINDOW));
            for (RunningTask row : rows.values()) {
                Candidate candidate = group.members().get(row.id());
                AgentTask task = candidate.task();
                result.add(row.withFacts(Optional.ofNullable(parents.get(row.id())).filter(rows::containsKey), expiresAt,
                        task.defaults().model().flatMap(model -> labels.computeIfAbsent(task.laneId().value() + "/" + model,
                                key -> Optional.of(models.modelLabel(task.laneId(), model)))),
                        task.interactive() ? issueNumber(task) : OptionalInt.empty(),
                        task.interactive() ? jiraIssues.findByTaskId(row.id()).map(source -> source.source().key()) : Optional.empty(),
                        task.interactive() ? Optional.ofNullable(slack.get(row.id())) : Optional.empty(),
                        task.interactive() ? Optional.ofNullable(home.get(row.id())) : Optional.empty(),
                        waitingForMerge.contains(row.id()), candidate.pull().map(PullRequest::title), activeAt));
            }
        }
        return result.build().stream()
                .sorted(comparing((RunningTask task) -> task.expiresAt().isPresent()).thenComparing(RunningTask::startedAt, reverseOrder())
                        .thenComparing(RunningTask::id))
                .collect(toImmutableList());
    }

    /** {@code changedAt} is the last thing the user or the agent did; {@code activeAt} also counts opens and other people's updates. */
    private record Candidate(AgentTask task, String repository, Optional<PullRequest> pull, Instant changedAt, Instant activeAt) {}

    private record Group(Map<String, Candidate> members, Instant changedAt, Instant activeAt, boolean requested) {}

    /** A split can link two different PRs. The group stays listed while any member is live or recently used, and in Working while it changes. */
    private List<Group> groups(List<Workspace> retained, Map<String, String> parents, Set<String> pinned, Set<String> pulls, Instant since, Instant now)
    {
        Map<String, Instant> touched = new HashMap<>();
        Map<String, Instant> changed = new HashMap<>();
        for (RecentTouch touch : recent.findTouches(LocalDate.ofInstant(since, clock.getZone()), LocalDate.ofInstant(now, clock.getZone()))) {
            touched.merge(touch.itemKey(), touch.touchedAt(), maxBy(naturalOrder()));
            if (touch.reason() != RecentReason.READ) {
                changed.merge(touch.itemKey(), touch.actedAt(), maxBy(naturalOrder()));
            }
        }
        Map<String, Candidate> candidates = new LinkedHashMap<>();
        Set<String> requested = new HashSet<>(pinned);
        MutableGraph<String> links = GraphBuilder.undirected().allowsSelfLoops(true).build();
        for (Workspace workspace : retained) {
            String workspaceId = workspace.id();
            // A fork's tasks check out the fork but its pull requests live in the monitored repository.
            String repository = workspace.monitoredRepository().fullName();
            List<AgentTask> listed = tasks.listByWorkspace(workspaceId).stream().filter(task -> task.archivedAt().isEmpty()).collect(toImmutableList());
            if (listed.isEmpty()) {
                continue;
            }
            // A PR update can bring back a long-settled task. Read its links before applying the age limit, in batches.
            Map<String, WorkflowPull> workflows = details.workflowPulls(listed.stream()
                    .filter(task -> !task.interactive()).map(task -> task.id().toString()).collect(toImmutableSet()));
            Map<String, PullRequest> linked = linkedPulls(workspaceId, listed, workflows);
            Map<Integer, String> first = new HashMap<>();
            for (AgentTask task : listed) {
                String id = task.id().toString();
                links.addNode(id);
                Optional<PullRequest> pr = Optional.ofNullable(linked.get(id));
                Optional<WorkflowPull> workflow = Optional.ofNullable(workflows.get(id));
                Instant changedAt = Stream.of(Optional.ofNullable(changed.get("task:" + id)), workflow.map(WorkflowPull::updatedAt),
                                pr.map(PullRequest::reviewedAt), pr.map(pull -> changed.get("pr:" + pull.id())))
                        .flatMap(Optional::stream).reduce(taskActivity(task), maxBy(naturalOrder()));
                Instant activeAt = Stream.of(Optional.ofNullable(touched.get("task:" + id)),
                                pr.map(PullRequest::updatedAt), pr.map(PullRequest::activityAt), pr.map(PullRequest::viewedAt), pr.map(pull -> touched.get("pr:" + pull.id())))
                        .flatMap(Optional::stream).reduce(changedAt, maxBy(naturalOrder()));
                candidates.put(id, new Candidate(task, repository, pr, changedAt, activeAt));
                pr.map(PullRequest::number).or(() -> workflow.map(WorkflowPull::number)).ifPresent(number -> {
                    Optional.ofNullable(first.putIfAbsent(number, id)).ifPresent(other -> links.putEdge(id, other));
                    if (pulls.contains(repository.toLowerCase(Locale.ROOT) + "#" + number)) {
                        requested.add(id);
                    }
                });
            }
        }
        parents.forEach((child, parent) -> {
            if (candidates.containsKey(child) && candidates.containsKey(parent)) {
                links.putEdge(child, parent);
            }
        });
        Set<String> seen = new HashSet<>();
        ImmutableList.Builder<Group> groups = ImmutableList.builder();
        for (String id : candidates.keySet()) {
            if (seen.contains(id)) {
                continue;
            }
            Set<String> ids = Graphs.reachableNodes(links, id);
            seen.addAll(ids);
            Instant changedAt = ids.stream().map(candidates::get).map(Candidate::changedAt).max(naturalOrder()).orElseThrow();
            Instant activeAt = ids.stream().map(candidates::get).map(Candidate::activeAt).max(naturalOrder()).orElseThrow();
            boolean keep = ids.stream().anyMatch(requested::contains);
            if (keep || activeAt.isAfter(since) || ids.stream().anyMatch(key -> !candidates.get(key).task().state().terminal())) {
                groups.add(new Group(ids.stream().collect(toImmutableMap(key -> key, candidates::get)), changedAt, activeAt, keep));
            }
        }
        return groups.build();
    }

    private static Instant taskActivity(AgentTask task)
    {
        // Retention jobs touch the row when clearing its worktree or runtime, sometimes days after the task finished.
        if (task.cleanupState() != CleanupState.RETAINED || task.worktreeRemovedAt().filter(task.updatedAt()::equals).isPresent()) {
            return task.terminalAt().orElseThrow();
        }
        return task.updatedAt();
    }

    private Map<String, PullRequest> linkedPulls(String workspaceId, List<AgentTask> listed, Map<String, WorkflowPull> workflows)
    {
        Map<String, PullRequest> linked = new HashMap<>(ownership.linkedPullRequests(workspaceId, listed.stream().filter(AgentTask::interactive).collect(toImmutableList())));
        // A review started before publication may still point only at the development task.
        if (!linked.isEmpty() && listed.stream().anyMatch(task -> !task.interactive() && !workflows.containsKey(task.id().toString()))) {
            reviews.listReviews(workspaceId).stream()
                    .filter(review -> review.number().isEmpty())
                    .forEach(review -> review.sourceTaskId().map(linked::get).ifPresent(pull -> linked.put(review.taskId(), pull)));
        }
        if (!workflows.isEmpty()) {
            workspaces.findHostingRepositoryId(workspaceId).ifPresent(id -> {
                Map<Integer, PullRequest> stored = pullRequests.findByHostingRepository(id, workflows.values().stream().map(WorkflowPull::number).collect(toImmutableSet()));
                workflows.forEach((taskId, pull) -> Optional.ofNullable(stored.get(pull.number())).ifPresent(pr -> linked.put(taskId, pr)));
            });
        }
        return linked;
    }

    private OptionalInt issueNumber(AgentTask task)
    {
        // ponytail: one lookup per row on each read; batch them by task ids if the sidebar's read shows up in profiles.
        return issues.findByTaskId(task.id().toString()).map(source -> OptionalInt.of(source.source().number())).orElse(OptionalInt.empty());
    }

    private Optional<RunningTask> read(Candidate candidate, Set<String> waitingTurns, Optional<AgentTurn> latest)
    {
        AgentTask task = candidate.task();
        String repository = candidate.repository();
        Optional<PullRequest> linked = candidate.pull();
        Kind kind = Kind.TASK;
        String targetId = task.id().toString();
        String title = task.title();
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
                if (review.orElseThrow().number().isPresent()) {
                    number = review.orElseThrow().number();
                }
                // A PR review has a generic task title. A review started from a task names that task, even after a PR lands.
                if (review.orElseThrow().sourceTaskId().isEmpty()) {
                    title = linked.map(PullRequest::title).orElse(title);
                }
                branch = linked.map(PullRequest::headRef);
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
                status, startedAt, Optional.empty(), number, branch, RunningTask.agent(task.laneId()),
                Optional.empty(), endedAt, Optional.empty(), OptionalInt.empty(), Optional.empty(), Optional.empty(), Optional.empty(), false, Optional.empty(), Optional.empty());
    }
}
