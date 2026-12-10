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
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTurn;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TaskSummary;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTurnStore;
import io.github.shiftinglabs.shifting.agent.spi.DevelopmentResultReport;
import io.github.shiftinglabs.shifting.app.companion.CompanionReadContract.TaskResult;
import io.github.shiftinglabs.shifting.app.companion.CompanionReadContract.TaskResults;
import io.github.shiftinglabs.shifting.app.companion.CompanionReadContract.WorkItems;
import io.github.shiftinglabs.shifting.app.workitem.GoalItemState;
import io.github.shiftinglabs.shifting.app.workitem.GoalItemView;
import io.github.shiftinglabs.shifting.app.workitem.GoalReferenceReader;
import io.github.shiftinglabs.shifting.app.workitem.WorkItemClosing;
import io.github.shiftinglabs.shifting.app.workitem.WorkItemService;
import io.github.shiftinglabs.shifting.app.workitem.WorkItemView;
import io.github.shiftinglabs.shifting.core.domain.GoalItemKind;
import io.github.shiftinglabs.shifting.core.domain.WorkItem;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.store.WorkItemStore;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static io.github.shiftinglabs.shifting.app.companion.CompanionReadBounds.fits;
import static io.github.shiftinglabs.shifting.app.companion.CompanionReadBounds.identity;
import static io.github.shiftinglabs.shifting.app.companion.CompanionReadBounds.text;
import static java.util.Objects.requireNonNull;

/** Workspace-owned outcomes and recent interactive task results; no event log or turn history is opened. */
@Service
public class CompanionWorkReader
{
    private final CompanionCatalogService catalog;
    private final CompanionIssueFacts facts;
    private final WorkItemStore items;
    private final AgentTaskStore tasks;
    private final AgentTurnStore turns;
    private final WorkItemService work;
    private final GoalReferenceReader references;
    private final ObjectMapper mapper;
    private final Clock clock;

    public CompanionWorkReader(CompanionCatalogService catalog, CompanionIssueFacts facts, WorkItemStore items, AgentTaskStore tasks, AgentTurnStore turns,
            WorkItemService work, GoalReferenceReader references, ObjectMapper mapper, Clock clock)
    {
        this.catalog = requireNonNull(catalog, "catalog is null");
        this.facts = requireNonNull(facts, "facts is null");
        this.items = requireNonNull(items, "items is null");
        this.tasks = requireNonNull(tasks, "tasks is null");
        this.turns = requireNonNull(turns, "turns is null");
        this.work = requireNonNull(work, "work is null");
        this.references = requireNonNull(references, "references is null");
        this.mapper = requireNonNull(mapper, "mapper is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    public WorkItems workItems(String workspaceId)
    {
        checkArgument(identity(workspaceId), "Invalid workspace ID");
        Workspace workspace = catalog.watchedWorkspace(workspaceId);
        List<WorkItem> source = items.recent(workspaceId, 101);
        List<CompanionReadContract.WorkItem> selected = new ArrayList<>();
        boolean truncated = source.size() > 100;
        long now = clock.millis();
        for (WorkItem item : source.stream().limit(100).collect(toImmutableList())) {
            if (!item.workspaceId().equals(workspaceId) || !identity(item.id())) {
                truncated = true;
                continue;
            }
            List<String> taskIds = item.links().stream().filter(link -> link.reference().kind() == GoalItemKind.TASK)
                    .map(link -> link.reference().key()).collect(toImmutableList());
            List<String> boundedIds = taskIds.stream().filter(CompanionReadBounds::identity).limit(100).collect(toImmutableList());
            String title = text(item.title(), 2000);
            boolean shortened = !title.equals(item.title()) || taskIds.size() != boundedIds.size();
            truncated |= shortened;
            CompanionIssueFacts.Facts origin = facts.of(workspace, item);
            WorkItemView view = work.view(item);
            List<GoalItemView> pulls = view.links().stream().filter(link -> link.kind() == GoalItemKind.PULL_REQUEST).collect(toImmutableList());
            int merged = (int) pulls.stream().filter(link -> link.state() == GoalItemState.MERGED).count();
            int repositories = (int) pulls.stream().map(link -> link.key().substring(0, Math.max(0, link.key().lastIndexOf('#'))).toLowerCase(Locale.ROOT))
                    .distinct().count();
            Optional<String> closeStage = view.closing().filter(closing -> !closing.dismissed()).map(WorkItemClosing::stage).map(Enum::name);
            selected.add(new CompanionReadContract.WorkItem(item.id(), title, item.kind().name(), item.state().name(), item.priority().name(), item.revision(),
                    item.updatedAt().toEpochMilli(), boundedIds, shortened, origin.source(), origin.ref(), origin.author(), origin.labels(), origin.comments(),
                    pulls.size(), merged, repositories, closeStage));
            if (!fits(mapper, new WorkItems(1, now, workspaceId, selected, false))) {
                selected.removeLast();
                truncated = true;
            }
        }
        return new WorkItems(1, now, workspaceId, selected, truncated);
    }

    /** Pull requests and agent tasks in every repository that a work item could link, as the desktop's Link search finds them. */
    public CompanionReadContract.LinkCandidates linkCandidates(String search)
    {
        checkArgument(search.length() <= 200, "Search is too long");
        List<GoalItemView> found = references.linkCandidates(search);
        List<CompanionWorkItemContract.Link> candidates = new ArrayList<>(found.stream()
                .filter(link -> link.kind() == GoalItemKind.PULL_REQUEST || link.kind() == GoalItemKind.TASK)
                .limit(30)
                .map(link -> new CompanionWorkItemContract.Link(link.kind().name(), link.key(), text(link.title(), 2000), link.state().name(), text(link.status(), 256)))
                .toList());
        boolean truncated = found.size() > candidates.size();
        long now = clock.millis();
        while (!fits(mapper, new CompanionReadContract.LinkCandidates(1, now, search, candidates, truncated))) {
            candidates.removeLast();
            truncated = true;
        }
        return new CompanionReadContract.LinkCandidates(1, now, search, candidates, truncated);
    }

    public TaskResults taskResults(String workspaceId)
    {
        checkArgument(identity(workspaceId), "Invalid workspace ID");
        catalog.watchedWorkspace(workspaceId);
        List<AgentTask> source = tasks.listRecentInteractive(workspaceId, 101);
        List<AgentTask> recent = source.stream().limit(100).filter(task -> task.workspaceId().filter(workspaceId::equals).isPresent())
                .collect(toImmutableList());
        Map<TaskId, AgentTurn> latest = recent.isEmpty() ? ImmutableMap.of()
                : turns.findLatestDevelopmentResults(recent.stream().map(AgentTask::id).collect(toImmutableSet()));
        List<TaskResult> selected = new ArrayList<>();
        boolean truncated = source.size() > recent.size();
        long now = clock.millis();
        for (AgentTask task : recent) {
            Optional<Long> cardExpiresAt = task.terminalAt().map(value -> value.plus(Duration.ofDays(30)).toEpochMilli());
            if (cardExpiresAt.filter(value -> value <= now).isPresent()) {
                continue;
            }
            Optional<AgentTurn> turn = Optional.ofNullable(latest.get(task.id())).filter(value -> value.taskId().equals(task.id()));
            Optional<DevelopmentResultReport> report = turn.flatMap(AgentTurn::developmentResult);
            Optional<String> result = report.map(value -> value.message().orElse(value.readyForDelivery()
                    ? "The latest turn is ready for delivery." : "The latest turn needs more work."))
                    .or(() -> task.summary().map(TaskSummary::finalResponse));
            if (result.isEmpty()) {
                continue;
            }
            String title = text(task.title(), 2000);
            long expiresAt = CompanionResultRetention.expiresAt(task, Instant.ofEpochMilli(now));
            Optional<String> displayed = expiresAt > now ? result.map(value -> text(value, 16 * 1024)) : Optional.empty();
            boolean shortened = !title.equals(task.title()) || displayed.filter(value -> !value.equals(result.orElseThrow())).isPresent();
            truncated |= shortened;
            selected.add(new TaskResult(task.id().toString(), title, task.state().name(), turn.map(value -> value.id().toString()), displayed,
                    turn.map(value -> value.endedAt().orElse(value.createdAt())).orElse(task.updatedAt()).toEpochMilli(), expiresAt, cardExpiresAt,
                    report.map(DevelopmentResultReport::readyForDelivery), shortened));
            if (!fits(mapper, new TaskResults(1, now, workspaceId, selected, false))) {
                selected.removeLast();
                truncated = true;
            }
        }
        return new TaskResults(1, now, workspaceId, selected, truncated);
    }
}
