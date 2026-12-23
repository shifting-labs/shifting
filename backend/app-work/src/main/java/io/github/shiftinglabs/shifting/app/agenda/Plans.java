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
package io.github.shiftinglabs.shifting.app.agenda;

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.app.workitem.WorkItemService;
import io.github.shiftinglabs.shifting.app.workitem.WorkItemView;
import io.github.shiftinglabs.shifting.core.domain.AgendaDay;
import io.github.shiftinglabs.shifting.core.domain.AgendaItem;
import io.github.shiftinglabs.shifting.core.domain.AgendaTarget;
import io.github.shiftinglabs.shifting.core.domain.Epic;
import io.github.shiftinglabs.shifting.core.domain.GoalItem;
import io.github.shiftinglabs.shifting.core.domain.WorkItem;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.store.AgendaStore;
import io.github.shiftinglabs.shifting.core.store.EpicStore;
import io.github.shiftinglabs.shifting.core.store.WorkItemStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static java.util.Objects.requireNonNull;

/** The longer work today's picks belong to, read from what is stored each time Today shows. */
@Service
public class Plans
{
    /** Epics no pick is in fill the plan up to this many groups. */
    private static final int GROUPS = 3;

    private final AgendaStore days;
    private final AgendaReader reader;
    private final WorkspaceStore workspaces;
    private final WorkItemStore items;
    private final WorkItemService work;
    private final EpicStore epics;
    private final Clock clock;

    public Plans(AgendaStore days, AgendaReader reader, WorkspaceStore workspaces, WorkItemStore items, WorkItemService work, EpicStore epics, Clock clock)
    {
        this.days = requireNonNull(days, "days is null");
        this.reader = requireNonNull(reader, "reader is null");
        this.workspaces = requireNonNull(workspaces, "workspaces is null");
        this.items = requireNonNull(items, "items is null");
        this.work = requireNonNull(work, "work is null");
        this.epics = requireNonNull(epics, "epics is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    /** The groups today's picks are in, in the day's order, then the Epics worked on last. */
    public List<PlanGroup> groups()
    {
        List<AgendaItem> picks = days.find(LocalDate.ofInstant(clock.instant(), ZoneId.systemDefault())).map(AgendaDay::items).orElse(ImmutableList.of());
        List<Group> found = new ArrayList<>();
        for (Workspace workspace : workspaces.findAll()) {
            Map<String, List<WorkItemView>> byEpic = new LinkedHashMap<>();
            for (WorkItem item : items.list(workspace.id())) {
                item.epicId().ifPresent(epic -> byEpic.computeIfAbsent(epic, ignored -> new ArrayList<>()).add(work.view(item)));
            }
            byEpic.forEach((epic, pieces) -> group(workspace, epic, pieces, picks).ifPresent(found::add));
        }
        found.sort(Comparator.comparingInt(Group::firstPick).thenComparing(Comparator.comparing(Group::touched).reversed()));
        return Stream.concat(found.stream().filter(Group::picked), found.stream().filter(group -> !group.picked())
                        .limit(Math.max(0, GROUPS - found.stream().filter(Group::picked).count())))
                .map(Group::plan)
                .collect(toImmutableList());
    }

    private Optional<Group> group(Workspace workspace, String epicId, List<WorkItemView> all, List<AgendaItem> picks)
    {
        if (epics.find(epicId).flatMap(Epic::concludedAt).isPresent()) {
            return Optional.empty();
        }
        List<AgendaItem> here = picks.stream().filter(pick -> all.stream().anyMatch(piece -> works(pick, piece))).collect(toImmutableList());
        // An Epic with nothing left to do stays only while today's list still shows the pick that finished it.
        if (here.isEmpty() && all.stream().noneMatch(ReadyWork::open)) {
            return Optional.empty();
        }
        return reader.epicSource(workspace, epicId).map(source -> {
            List<WorkItemView> pieces = all.stream()
                    .filter(piece -> piece.state() != WorkItem.State.DROPPED)
                    .sorted(Comparator.comparing((WorkItemView piece) -> piece.state() != WorkItem.State.DONE)
                            .thenComparingLong(WorkItemView::epicRank).thenComparing(WorkItemView::createdAt))
                    .collect(toImmutableList());
            Optional<String> last = pieces.stream().filter(piece -> piece.state() == WorkItem.State.DONE && !today(piece, here))
                    .max(Comparator.comparing(WorkItemView::updatedAt)).map(WorkItemView::title);
            // What can start comes before what still waits, which today's pick may be the one to unblock.
            Optional<String> next = Stream.concat(ReadyWork.ready(all).stream(), pieces.stream().filter(ReadyWork::open))
                    .filter(piece -> !today(piece, here)).findFirst().map(WorkItemView::title);
            PlanGroup plan = new PlanGroup(AgendaRefs.epic(epicId), source.title(),
                    pieces.stream()
                            .map(piece -> new PlanGroup.Part(piece.title(), Optional.of(piece.updatedAt()).filter(ignored -> piece.state() == WorkItem.State.DONE),
                                    ReadyWork.open(piece) && today(piece, here)))
                            .collect(toImmutableList()),
                    last, here.stream().map(AgendaItem::ref).collect(toImmutableList()), next);
            return new Group(plan, here.stream().mapToInt(picks::indexOf).min().orElse(Integer.MAX_VALUE),
                    all.stream().map(WorkItemView::updatedAt).max(Comparator.naturalOrder()).orElseThrow());
        });
    }

    private static boolean today(WorkItemView piece, List<AgendaItem> picks)
    {
        return picks.stream().anyMatch(pick -> works(pick, piece));
    }

    /** Whether a pick is the piece itself, or the pull request, issue or ticket it links. */
    private static boolean works(AgendaItem pick, WorkItemView piece)
    {
        AgendaTarget target = pick.target();
        return switch (target.kind()) {
            case WORK -> target.id().filter(piece.id()::equals).isPresent();
            case PULL, ISSUE -> links(piece, GoalItem.numberedKey(target.repo().orElseThrow(), target.number().orElseThrow()));
            case JIRA -> links(piece, GoalItem.jiraKey(target.connectionId().orElseThrow(), target.cloudId().orElseThrow(), target.id().orElseThrow()));
            case TASK, REVIEW -> links(piece, target.id().orElseThrow());
        };
    }

    private static boolean links(WorkItemView piece, String key)
    {
        return piece.links().stream().anyMatch(link -> link.key().equals(key));
    }

    private record Group(PlanGroup plan, int firstPick, Instant touched)
    {
        private boolean picked()
        {
            return !plan.picks().isEmpty();
        }
    }
}
