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
package com.bytequay.app.companion;

import com.bytequay.agent.core.AgentTask;
import com.bytequay.agent.core.AgentTurn;
import com.bytequay.agent.core.TaskId;
import com.bytequay.agent.core.TaskSummary;
import com.bytequay.agent.core.store.AgentTaskStore;
import com.bytequay.agent.core.store.AgentTurnStore;
import com.bytequay.agent.spi.DevelopmentResultReport;
import com.bytequay.app.companion.CompanionReadContract.TaskResult;
import com.bytequay.app.companion.CompanionReadContract.TaskResults;
import com.bytequay.app.companion.CompanionReadContract.WorkItems;
import com.bytequay.core.domain.GoalItemKind;
import com.bytequay.core.domain.WorkItem;
import com.bytequay.core.domain.Workspace;
import com.bytequay.core.store.WorkItemStore;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableMap;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static com.bytequay.app.companion.CompanionReadBounds.fits;
import static com.bytequay.app.companion.CompanionReadBounds.identity;
import static com.bytequay.app.companion.CompanionReadBounds.text;
import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableSet.toImmutableSet;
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
    private final ObjectMapper mapper;
    private final Clock clock;

    public CompanionWorkReader(CompanionCatalogService catalog, CompanionIssueFacts facts, WorkItemStore items, AgentTaskStore tasks, AgentTurnStore turns,
            ObjectMapper mapper, Clock clock)
    {
        this.catalog = requireNonNull(catalog, "catalog is null");
        this.facts = requireNonNull(facts, "facts is null");
        this.items = requireNonNull(items, "items is null");
        this.tasks = requireNonNull(tasks, "tasks is null");
        this.turns = requireNonNull(turns, "turns is null");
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
            selected.add(new CompanionReadContract.WorkItem(item.id(), title, item.kind().name(), item.state().name(), item.priority().name(), item.revision(),
                    item.updatedAt().toEpochMilli(), boundedIds, shortened, origin.source(), origin.ref(), origin.author(), origin.labels(), origin.comments()));
            if (!fits(mapper, new WorkItems(1, now, workspaceId, selected, false))) {
                selected.removeLast();
                truncated = true;
            }
        }
        return new WorkItems(1, now, workspaceId, selected, truncated);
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
