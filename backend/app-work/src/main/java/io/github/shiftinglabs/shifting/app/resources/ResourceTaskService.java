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
import com.google.common.collect.ImmutableSet;
import com.google.common.collect.Maps;
import io.github.shiftinglabs.shifting.agent.core.AgentMetrics;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTurn;
import io.github.shiftinglabs.shifting.agent.core.CleanupState;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TaskWorktree;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTurnStore;
import io.github.shiftinglabs.shifting.app.agent.RunningTask;
import io.github.shiftinglabs.shifting.app.agent.RunningTaskReader;
import io.github.shiftinglabs.shifting.app.workspace.ManagedWorktreeService;
import io.github.shiftinglabs.shifting.app.workspace.WorktreeChanges;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.domain.TaskScreenTime;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.review.AgentReview;
import io.github.shiftinglabs.shifting.core.review.AgentReviewStore;
import io.github.shiftinglabs.shifting.core.store.PullRequestStore;
import io.github.shiftinglabs.shifting.core.store.TaskScreenTimeStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableMap.toImmutableMap;
import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static java.util.Objects.requireNonNull;
import static java.util.stream.Collectors.groupingBy;
import static java.util.stream.Collectors.summingLong;

/** The Resources page's task list: each task's state, and its time, tokens and cost over a period, from stored data. */
@Service
public class ResourceTaskService
{
    private static final Set<RunningTask.Status> LIVE = ImmutableSet.of(RunningTask.Status.RUNNING, RunningTask.Status.WAITING, RunningTask.Status.BLOCKED);
    // A finished task's worktree rarely changes, and reading it runs git status, so the page reads it again only after this long.
    private static final Duration CHANGES_FRESH = Duration.ofMinutes(10);

    private final WorkspaceStore workspaces;
    private final AgentTaskStore tasks;
    private final AgentTurnStore turns;
    private final RunningTaskReader running;
    private final AgentReviewStore reviews;
    private final TaskScreenTimeStore screenTimes;
    private final PullRequestStore pullRequests;
    private final ManagedWorktreeService worktrees;
    private final Clock clock;
    private final Map<TaskId, Read> changesRead = new ConcurrentHashMap<>();

    public ResourceTaskService(WorkspaceStore workspaces, AgentTaskStore tasks, AgentTurnStore turns, RunningTaskReader running, AgentReviewStore reviews,
            TaskScreenTimeStore screenTimes, PullRequestStore pullRequests, ManagedWorktreeService worktrees, Clock clock)
    {
        this.workspaces = requireNonNull(workspaces, "workspaces is null");
        this.tasks = requireNonNull(tasks, "tasks is null");
        this.turns = requireNonNull(turns, "turns is null");
        this.running = requireNonNull(running, "running is null");
        this.reviews = requireNonNull(reviews, "reviews is null");
        this.screenTimes = requireNonNull(screenTimes, "screenTimes is null");
        this.pullRequests = requireNonNull(pullRequests, "pullRequests is null");
        this.worktrees = requireNonNull(worktrees, "worktrees is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    /**
     * Open tasks, finished tasks that still keep files, and finished tasks with turns or the user's time in the period.
     */
    public ResourceTasks tasks(ZoneId zone, ResourceTasks.Period period)
    {
        Instant now = clock.instant();
        LocalDate today = LocalDate.ofInstant(now, zone);
        LocalDate first = period.firstDay(today);
        Instant since = first.atStartOfDay(zone).toInstant();
        Map<String, RunningTask> live = running.current().stream().filter(task -> LIVE.contains(task.status()))
                .collect(toImmutableMap(RunningTask::id, Function.identity(), (earlier, later) -> earlier));
        Map<TaskId, List<AgentMetrics>> metrics = turns.metricsEndedSince(since);
        List<TaskScreenTime> screen = screenTimes.since(first.isBefore(today.minusDays(6)) ? first : today.minusDays(6));
        Map<String, List<TaskScreenTime>> screenInPeriod = screen.stream().filter(time -> !time.day().isBefore(first)).collect(groupingBy(TaskScreenTime::taskId));

        List<Listed> listed = workspaces.findAllRetained().stream()
                .flatMap(workspace -> tasks.listByWorkspace(workspace.id()).stream().map(task -> new Listed(workspace, task)))
                .filter(item -> item.task().archivedAt().isEmpty())
                .filter(item -> !item.task().state().terminal() || item.task().cleanupState() != CleanupState.DELETED || metrics.containsKey(item.task().id())
                        || screenInPeriod.containsKey(item.task().id().toString()))
                .collect(toImmutableList());
        Map<TaskId, AgentTurn> latest = turns.findLatest(listed.stream().map(item -> item.task().id()).filter(id -> live.containsKey(id.toString())).collect(toImmutableSet()));
        Map<TaskId, Changes> changes = finishedChanges(listed, now);

        List<ResourceTask> rows = listed.stream().map(item -> {
            AgentTask task = item.task();
            String id = task.id().toString();
            Optional<RunningTask> shown = Optional.ofNullable(live.get(id));
            List<AgentMetrics> used = metrics.getOrDefault(task.id(), ImmutableList.of());
            // A running turn reports its time when it ends; until then it counts from its start.
            long runningMillis = Optional.ofNullable(latest.get(task.id())).filter(turn -> turn.endedAt().isEmpty()).flatMap(AgentTurn::startedAt)
                    .map(started -> Math.max(0, Duration.between(started, now).toMillis())).orElse(0L);
            Map<TaskScreenTime.Surface, Long> seconds = screenInPeriod.getOrDefault(id, ImmutableList.of()).stream()
                    .collect(groupingBy(TaskScreenTime::surface, summingLong(TaskScreenTime::seconds)));
            Changes changed = changes.getOrDefault(task.id(), Changes.NONE);
            Described described = shown.map(found -> new Described(found.kind(), found.title())).orElseGet(() -> describe(task));
            return new ResourceTask(
                    id,
                    item.workspace().id(),
                    described.title(),
                    item.workspace().monitoredRepository().fullName(),
                    RunningTask.agent(task.laneId()),
                    described.kind(),
                    state(task, shown),
                    ownWorktree(task).map(Object::toString),
                    task.taskWorktree().map(TaskWorktree::taskId).filter(owner -> !owner.equals(task.id())).map(TaskId::toString),
                    task.state().terminal() ? task.terminalAt() : Optional.empty(),
                    task.deleteAfter(),
                    used.stream().mapToLong(value -> value.elapsed().toMillis()).sum() + runningMillis,
                    used.stream().mapToLong(AgentMetrics::inputTokens).sum(),
                    used.stream().mapToLong(AgentMetrics::cachedInputTokens).sum(),
                    used.stream().mapToLong(AgentMetrics::outputTokens).sum(),
                    used.stream().flatMap(value -> value.cost().stream()).reduce(BigDecimal::add),
                    used.stream().anyMatch(value -> value.cost().isEmpty() && value.inputTokens() + value.outputTokens() > 0),
                    seconds.getOrDefault(TaskScreenTime.Surface.PAGE, 0L),
                    seconds.getOrDefault(TaskScreenTime.Surface.EDITOR, 0L),
                    seconds.getOrDefault(TaskScreenTime.Surface.TERMINAL, 0L),
                    changed.uncommitted(),
                    changed.unpushed());
        }).collect(toImmutableList());

        Map<LocalDate, Long> byDay = screen.stream().collect(groupingBy(TaskScreenTime::day, summingLong(TaskScreenTime::seconds)));
        List<ResourceTasks.Day> days = ImmutableList.copyOf(today.minusDays(6).datesUntil(today.plusDays(1))
                .map(day -> new ResourceTasks.Day(day, byDay.getOrDefault(day, 0L)))
                .iterator());
        return new ResourceTasks(rows, days);
    }

    /** A review is named by the pull request it reviews, as the running list names it; its stored title only says "Review owner/repo#N". */
    private Described describe(AgentTask task)
    {
        Optional<AgentReview> review = task.interactive() ? Optional.empty() : reviews.findReviewByTask(task.id().toString());
        if (review.isEmpty()) {
            return new Described(RunningTask.Kind.TASK, task.title());
        }
        OptionalLong pullRequestId = review.orElseThrow().pullRequestId();
        Optional<String> title = pullRequestId.isPresent() ? pullRequests.findById(pullRequestId.getAsLong()).map(PullRequest::title) : Optional.empty();
        return new Described(RunningTask.Kind.REVIEW, title.orElse(task.title()));
    }

    private static ResourceTask.State state(AgentTask task, Optional<RunningTask> shown)
    {
        if (shown.isPresent()) {
            return switch (shown.orElseThrow().status()) {
                case WAITING -> ResourceTask.State.WAITING;
                case BLOCKED -> ResourceTask.State.BLOCKED;
                default -> ResourceTask.State.RUNNING;
            };
        }
        return task.state().terminal() ? ResourceTask.State.FINISHED : ResourceTask.State.OPEN;
    }

    private static Optional<Path> ownWorktree(AgentTask task)
    {
        return task.ownsWorktree() && task.worktreeRemovedAt().isEmpty() ? Optional.of(task.worktree()) : Optional.empty();
    }

    /** What a finished task's worktree would lose if it went: only those, as the Move to Trash dialog warns about them. */
    private Map<TaskId, Changes> finishedChanges(List<Listed> listed, Instant now)
    {
        List<TaskWorktree> finished = listed.stream()
                .map(Listed::task)
                .filter(task -> task.state().terminal() && ownWorktree(task).isPresent())
                .flatMap(task -> task.taskWorktree().stream())
                .collect(toImmutableList());
        changesRead.keySet().retainAll(finished.stream().map(TaskWorktree::taskId).collect(toImmutableSet()));
        Map<String, List<TaskWorktree>> stale = finished.stream()
                .filter(checkout -> Optional.ofNullable(changesRead.get(checkout.taskId())).map(read -> read.at().isBefore(now.minus(CHANGES_FRESH))).orElse(true))
                .collect(groupingBy(TaskWorktree::workspaceId));
        stale.forEach((workspaceId, checkouts) -> {
            Map<TaskId, WorktreeChanges> read = worktrees.changes(workspaceId, checkouts);
            for (TaskWorktree checkout : checkouts) {
                OptionalLong unpushed = worktrees.unpushedCommits(checkout);
                changesRead.put(checkout.taskId(), new Read(now, new Changes(
                        Optional.ofNullable(read.get(checkout.taskId())).map(WorktreeChanges::uncommitted).orElse(false), unpushed.orElse(0))));
            }
        });
        Map<TaskId, Changes> found = Maps.newHashMap();
        changesRead.forEach((taskId, read) -> found.put(taskId, read.changes()));
        return found;
    }

    private record Listed(Workspace workspace, AgentTask task) {}

    private record Described(RunningTask.Kind kind, String title) {}

    private record Read(Instant at, Changes changes) {}

    private record Changes(boolean uncommitted, long unpushed)
    {
        static final Changes NONE = new Changes(false, 0);
    }
}
