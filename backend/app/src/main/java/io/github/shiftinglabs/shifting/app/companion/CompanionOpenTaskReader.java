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
import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.shifting.agent.core.AgentEventPayload.PlanItemState;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTurn;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TurnState;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTurnStore;
import io.github.shiftinglabs.shifting.app.agent.RunningTask;
import io.github.shiftinglabs.shifting.app.agent.RunningTaskReader;
import io.github.shiftinglabs.shifting.app.companion.CompanionReadContract.OpenTask;
import io.github.shiftinglabs.shifting.app.companion.CompanionReadContract.OpenTasks;
import io.github.shiftinglabs.shifting.app.workspace.TaskPullRequestOwnership;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.review.AgentReviewStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableMap.toImmutableMap;
import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static io.github.shiftinglabs.shifting.app.companion.CompanionReadBounds.complete;
import static io.github.shiftinglabs.shifting.app.companion.CompanionReadBounds.fits;
import static io.github.shiftinglabs.shifting.app.companion.CompanionReadBounds.identity;
import static io.github.shiftinglabs.shifting.app.companion.CompanionReadBounds.text;
import static java.util.Comparator.comparing;
import static java.util.Comparator.reverseOrder;
import static java.util.Objects.requireNonNull;
import static java.util.stream.Collectors.groupingBy;

/**
 * The open tasks a Mac's snapshot leaves out, idle since their last turn, a page at a time; search covers every one of them before paging.
 * A review's task counts while its review is open, as the phone still writes to it. Reads stored rows and each task's latest turn only,
 * never a log or a provider.
 */
@Service
public class CompanionOpenTaskReader
{
    private final WorkspaceStore workspaces;
    private final AgentTaskStore tasks;
    private final AgentTurnStore turns;
    private final RunningTaskReader snapshot;
    private final TaskPullRequestOwnership ownership;
    private final AgentReviewStore reviews;
    private final ObjectMapper mapper;
    private final Clock clock;

    public CompanionOpenTaskReader(WorkspaceStore workspaces, AgentTaskStore tasks, AgentTurnStore turns, RunningTaskReader snapshot, TaskPullRequestOwnership ownership,
            AgentReviewStore reviews, ObjectMapper mapper, Clock clock)
    {
        this.workspaces = requireNonNull(workspaces, "workspaces is null");
        this.tasks = requireNonNull(tasks, "tasks is null");
        this.turns = requireNonNull(turns, "turns is null");
        this.snapshot = requireNonNull(snapshot, "snapshot is null");
        this.ownership = requireNonNull(ownership, "ownership is null");
        this.reviews = requireNonNull(reviews, "reviews is null");
        this.mapper = requireNonNull(mapper, "mapper is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    public OpenTasks openTasks(int page, int pageSize, Optional<String> search)
    {
        checkArgument(page >= 1 && page <= 10_000, "Invalid page");
        checkArgument(pageSize >= 1 && pageSize <= 50, "Invalid page size");
        checkArgument(search.stream().allMatch(value -> !value.isBlank() && complete(value, 200) && value.codePoints().noneMatch(Character::isISOControl)), "Invalid search");
        Optional<String> words = search.map(value -> value.strip().toLowerCase(Locale.ROOT));
        // A task shows under its workspace's monitored repository, as the snapshot names it.
        Map<String, String> repositories = workspaces.findAll().stream().filter(workspace -> identity(workspace.id()))
                .collect(toImmutableMap(Workspace::id, workspace -> workspace.monitoredRepository().fullName(), (first, second) -> first));
        // The snapshot carries running, waiting and recently finished tasks; the phone shows those from it.
        Set<String> shown = snapshot.current().stream().map(RunningTask::id).collect(toImmutableSet());
        List<AgentTask> open = tasks.listLive().stream()
                .filter(task -> task.archivedAt().isEmpty() && !shown.contains(task.id().toString()))
                .filter(task -> task.workspaceId().filter(repositories::containsKey).isPresent())
                .filter(task -> task.interactive() || CompanionTaskInput.openReview(reviews, task).isPresent())
                .filter(task -> words.stream().allMatch((task.title() + " " + repositories.get(task.workspaceId().orElseThrow())).toLowerCase(Locale.ROOT)::contains))
                .collect(toImmutableList());
        Map<TaskId, AgentTurn> latest = open.isEmpty() ? ImmutableMap.of() : turns.findLatest(open.stream().map(AgentTask::id).collect(toImmutableSet()));
        List<AgentTask> ordered = open.stream()
                .sorted(comparing((AgentTask task) -> at(task, latest), reverseOrder()).thenComparing(task -> task.id().toString()))
                .collect(toImmutableList());
        List<AgentTask> slice = ordered.stream().skip((long) (page - 1) * pageSize).limit(pageSize).collect(toImmutableList());
        Map<String, PullRequest> pulls = new HashMap<>();
        slice.stream().collect(groupingBy(task -> task.workspaceId().orElseThrow()))
                .forEach((workspaceId, owned) -> pulls.putAll(ownership.linkedPullRequests(workspaceId, owned)));
        long now = clock.millis();
        int total = ordered.size();
        boolean hasNext = total > (long) page * pageSize;
        List<OpenTask> selected = new ArrayList<>();
        boolean truncated = false;
        for (AgentTask task : slice) {
            String workspaceId = task.workspaceId().orElseThrow();
            String title = text(task.title(), 2000);
            String repository = text(repositories.get(workspaceId), 1600);
            Optional<AgentTurn> turn = Optional.ofNullable(latest.get(task.id())).filter(value -> value.taskId().equals(task.id()));
            truncated |= !title.equals(task.title()) || !repository.equals(repositories.get(workspaceId));
            selected.add(new OpenTask(workspaceId, task.id().toString(), title, repository, RunningTask.agent(task.laneId()),
                    text(line(turn, Optional.ofNullable(pulls.get(task.id().toString()))), 300), at(task, latest).toEpochMilli()));
            if (!fits(mapper, new OpenTasks(1, now, page, pageSize, search, selected, total, hasNext, false))) {
                selected.removeLast();
                truncated = true;
            }
        }
        return new OpenTasks(1, now, page, pageSize, search, selected, total, hasNext, truncated);
    }

    /** When the task last did something: its latest turn's end, else when it was last changed. */
    private static Instant at(AgentTask task, Map<TaskId, AgentTurn> latest)
    {
        return Optional.ofNullable(latest.get(task.id())).map(turn -> turn.endedAt().orElse(turn.createdAt())).orElse(task.updatedAt());
    }

    /** What the row says the task last did: a stop or failure first, then the pull request it works on, then whether its result waits on the user. */
    static String line(Optional<AgentTurn> latest, Optional<PullRequest> pull)
    {
        Optional<TurnState> state = latest.map(AgentTurn::state);
        if (state.filter(value -> value == TurnState.CANCELLED || value == TurnState.INTERRUPTED).isPresent()) {
            return latest.flatMap(AgentTurn::plan).filter(plan -> !plan.isEmpty())
                    .map(plan -> "Stopped after %d of %d steps".formatted(plan.stream().filter(item -> item.state() == PlanItemState.COMPLETED).count(), plan.size()))
                    .orElse("Stopped");
        }
        if (state.filter(value -> value == TurnState.FAILED).isPresent()) {
            return "Failed";
        }
        if (pull.isPresent()) {
            PullRequest value = pull.orElseThrow();
            String name = value.repo() + "#" + value.number();
            return value.mergedAt() != null ? "Merged " + name : value.draft() ? "Draft PR " + name : "Open PR " + name;
        }
        if (latest.flatMap(AgentTurn::developmentResult).filter(report -> report.asks() || !report.readyForDelivery()).isPresent()) {
            return "Waiting for your follow-up";
        }
        return "Idle since the last turn";
    }
}
