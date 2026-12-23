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
import io.github.shiftinglabs.shifting.app.activity.AreaProfiles;
import io.github.shiftinglabs.shifting.app.workitem.WorkItemService;
import io.github.shiftinglabs.shifting.app.workitem.WorkItemView;
import io.github.shiftinglabs.shifting.core.domain.Activity;
import io.github.shiftinglabs.shifting.core.domain.AgendaDay;
import io.github.shiftinglabs.shifting.core.domain.AgendaItem;
import io.github.shiftinglabs.shifting.core.domain.AgendaTarget;
import io.github.shiftinglabs.shifting.core.domain.Epic;
import io.github.shiftinglabs.shifting.core.domain.GoalItem;
import io.github.shiftinglabs.shifting.core.domain.PickRead;
import io.github.shiftinglabs.shifting.core.domain.WorkItem;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.store.AgendaStore;
import io.github.shiftinglabs.shifting.core.store.EpicStore;
import io.github.shiftinglabs.shifting.core.store.PickReadStore;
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
import java.util.Set;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableMap.toImmutableMap;
import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static java.util.Objects.requireNonNull;

/** The longer work today's picks belong to, read from what is stored each time Today shows. */
@Service
public class Plans
{
    /** Epics no pick is in fill the plan up to this many groups. */
    private static final int GROUPS = 4;
    private static final int OFFERS = 5;
    private static final int GAINS = 3;
    private static final int WAITING = 20;

    private final AgendaStore days;
    private final AgendaReader reader;
    private final WorkspaceStore workspaces;
    private final WorkItemStore items;
    private final WorkItemService work;
    private final EpicStore epics;
    private final PickSettingsService settings;
    private final AimProgress progress;
    private final AreaProfiles profiles;
    private final AgendaService agenda;
    private final PickGains gains;
    private final PickReadStore reads;
    private final Clock clock;

    public Plans(AgendaStore days, AgendaReader reader, WorkspaceStore workspaces, WorkItemStore items, WorkItemService work, EpicStore epics,
            PickSettingsService settings, AimProgress progress, AreaProfiles profiles, AgendaService agenda, PickGains gains, PickReadStore reads,
            Clock clock)
    {
        this.days = requireNonNull(days, "days is null");
        this.reader = requireNonNull(reader, "reader is null");
        this.workspaces = requireNonNull(workspaces, "workspaces is null");
        this.items = requireNonNull(items, "items is null");
        this.work = requireNonNull(work, "work is null");
        this.epics = requireNonNull(epics, "epics is null");
        this.settings = requireNonNull(settings, "settings is null");
        this.progress = requireNonNull(progress, "progress is null");
        this.profiles = requireNonNull(profiles, "profiles is null");
        this.agenda = requireNonNull(agenda, "agenda is null");
        this.gains = requireNonNull(gains, "gains is null");
        this.reads = requireNonNull(reads, "reads is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    /**
     * @param groups the groups today's picks are in, in the day's order, then the other aims, then the Epics worked on last
     * @param offers the areas the user works in most that could be an aim, while there is room for one
     * @param picks what is known of each of today's picks beyond its place in a group, by ref
     */
    public record Plan(List<PlanGroup> groups, List<AreaOffer> offers, Map<String, About> picks) {}

    /**
     * @param written what the model wrote about it; none until it was read, or when the pick is no pull request
     * @param gains what the user gets out of it, the most telling first
     */
    public record About(Optional<PickRead> written, List<PickGain> gains) {}

    /** What the user did in an area over the last two weeks. */
    public record AreaOffer(String area, String name, int merged, int reviews) {}

    public Plan plan()
    {
        PickSettings current = settings.get();
        List<AgendaItem> picks = days.find(LocalDate.ofInstant(clock.instant(), ZoneId.systemDefault())).map(AgendaDay::items).orElse(ImmutableList.of());
        List<Group> groups = groups(current.aims(), picks);
        Map<String, PickRead> written = reads.find(picks.stream().map(AgendaItem::ref).collect(toImmutableList()));
        return new Plan(groups.stream().map(Group::plan).collect(toImmutableList()), offers(current),
                picks.stream().collect(toImmutableMap(AgendaItem::ref, pick -> new About(Optional.ofNullable(written.get(pick.ref())),
                        Stream.concat(groups.stream().flatMap(group -> group.gains().getOrDefault(pick.ref(), ImmutableList.of()).stream()), gains.of(pick).stream())
                                .limit(GAINS).collect(toImmutableList())))));
    }

    private List<AreaOffer> offers(PickSettings current)
    {
        if (!current.personalized() || current.aims().size() >= Aim.AIMS) {
            return ImmutableList.of();
        }
        return profiles.current().areas().stream()
                .filter(area -> !current.muted().contains(area.key()) && current.aim(Optional.of(area.key())).isEmpty())
                .map(area -> new AreaOffer(area.key(), area.name().orElseGet(() -> Picks.folder(area.key())), area.counts().getOrDefault(Activity.Verb.SHIPPED, 0),
                        AimProgress.REVIEWS.stream().mapToInt(verb -> area.counts().getOrDefault(verb, 0)).sum()))
                .filter(offer -> offer.merged() + offer.reviews() > 0)
                .limit(OFFERS)
                .collect(toImmutableList());
    }

    private List<Group> groups(List<Aim> aims, List<AgendaItem> picks)
    {
        List<Group> found = new ArrayList<>();
        for (Workspace workspace : workspaces.findAll()) {
            Map<String, List<WorkItemView>> byEpic = new LinkedHashMap<>();
            for (WorkItem item : items.list(workspace.id())) {
                item.epicId().ifPresent(epic -> byEpic.computeIfAbsent(epic, ignored -> new ArrayList<>()).add(work.view(item)));
            }
            byEpic.forEach((epic, pieces) -> group(workspace, epic, pieces, picks).ifPresent(found::add));
        }
        // A pick that is a piece of an Epic shows there, not under the aim it also serves.
        Set<String> placed = found.stream().flatMap(group -> group.plan().picks().stream()).collect(toImmutableSet());
        List<AgendaItem> others = picks.stream().filter(pick -> !placed.contains(pick.ref())).collect(toImmutableList());
        Set<String> today = picks.stream().map(AgendaItem::ref).collect(toImmutableSet());
        // An aim is always worked on, so it comes before the Epics no pick is in.
        aims.stream().map(aim -> aim(aim, others, today, picks)).forEach(found::add);
        found.sort(Comparator.comparingInt(Group::firstPick).thenComparing(Comparator.comparing(Group::touched).reversed()));
        long kept = found.stream().filter(Group::kept).count();
        return Stream.concat(found.stream().filter(Group::kept), found.stream().filter(group -> !group.kept()).limit(Math.max(0, GROUPS - kept)))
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
            PlanGroup plan = new PlanGroup(AgendaRefs.epic(epicId), source.title(), false,
                    pieces.stream()
                            .map(piece -> piece(piece, today(piece, here)))
                            .collect(toImmutableList()),
                    last, here.stream().map(AgendaItem::ref).collect(toImmutableList()), next);
            Map<String, List<PickGain>> gains = here.stream().collect(toImmutableMap(AgendaItem::ref, pick -> gains(pick, all, pieces)));
            return new Group(plan, first(plan, picks), all.stream().map(WorkItemView::updatedAt).max(Comparator.naturalOrder()).orElseThrow(), gains);
        });
    }

    /** What finishing a pick does for its Epic, while its piece is open. */
    private static List<PickGain> gains(AgendaItem pick, List<WorkItemView> all, List<WorkItemView> pieces)
    {
        return pieces.stream().filter(piece -> ReadyWork.open(piece) && works(pick, piece)).findFirst().map(piece -> {
            ImmutableList.Builder<PickGain> gains = ImmutableList.builder();
            int waiting = ReadyWork.unblocks(piece, all);
            if (waiting > 0) {
                gains.add(new PickGain(PickGain.Kind.UNBLOCKS, waiting == 1 ? "Another piece waits for it" : waiting + " more pieces wait for it"));
            }
            long done = pieces.stream().filter(each -> each.state() == WorkItem.State.DONE).count();
            return gains.add(new PickGain(PickGain.Kind.PLAN, done + 1 + " of " + pieces.size() + " pieces done after this")).build();
        }).orElse(ImmutableList.of());
    }

    private static PlanGroup.Part piece(WorkItemView piece, boolean today)
    {
        boolean done = piece.state() == WorkItem.State.DONE;
        return new PlanGroup.Part(piece.title(), done ? PlanGroup.Part.WELL_KNOWN : 0, Optional.of(piece.updatedAt()).filter(ignored -> done), 0, 0,
                !done && today, done && today);
    }

    /** An aim with the parts the user knows best first, then what today adds, then what is still ahead. */
    private Group aim(Aim aim, List<AgendaItem> others, Set<String> today, List<AgendaItem> picks)
    {
        List<AgendaItem> here = others.stream().filter(pick -> aim.holds(pick.area())).collect(toImmutableList());
        Map<String, Set<String>> touched = here.stream().filter(pick -> pick.target().kind() == AgendaTarget.Kind.PULL)
                .collect(toImmutableMap(AgendaItem::ref, pick -> this.progress.touches(aim, AimProgress.subject(pick.target()), pick.title()).stream()
                        .map(Aim.Part::name).collect(toImmutableSet())));
        AimProgress.Progress progress = this.progress.of(aim, today);
        List<PlanGroup.Part> parts = IntStream.range(0, aim.parts().size())
                .mapToObj(index -> {
                    Aim.Part part = aim.parts().get(index);
                    AimProgress.Known known = progress.parts().get(index);
                    return new PlanGroup.Part(part.name(), known.level(), Optional.empty(), known.merged(), known.reviews(),
                            touched.values().stream().anyMatch(names -> names.contains(part.name())), known.fresh());
                })
                .sorted(Comparator.comparingInt(PlanGroup.Part::level).reversed().thenComparing(part -> !part.today()))
                .collect(toImmutableList());
        // The best open change there comes next, one about a part first; with none, the first part the user has not touched.
        List<AgendaItem> waiting = agenda.waiting().stream()
                .filter(change -> change.target().kind() == AgendaTarget.Kind.PULL && aim.holds(change.area()) && !today.contains(change.ref()))
                .limit(WAITING).collect(toImmutableList());
        Optional<String> next = waiting.stream().filter(change -> !this.progress.touches(aim, AimProgress.subject(change.target()), change.title()).isEmpty()).findFirst()
                .or(() -> waiting.stream().findFirst()).map(AgendaItem::title)
                .or(() -> parts.stream().filter(part -> part.level() == 0 && !part.today()).findFirst().map(PlanGroup.Part::name));
        PlanGroup plan = new PlanGroup("aim:" + aim.area(), aim.sentence(), true, parts, progress.last(), here.stream().map(AgendaItem::ref).collect(toImmutableList()), next);
        Map<String, List<PickGain>> gains = touched.entrySet().stream()
                .collect(toImmutableMap(Map.Entry::getKey, pick -> gain(parts, pick.getValue()).stream().collect(toImmutableList())));
        return new Group(plan, first(plan, picks), Instant.MAX, gains);
    }

    /** What a change does for an aim: parts that are new to the user, else a part they do not know well yet. */
    private static Optional<PickGain> gain(List<PlanGroup.Part> parts, Set<String> touched)
    {
        long known = parts.stream().filter(part -> part.level() > 0).count();
        long added = parts.stream().filter(part -> part.level() == 0 && touched.contains(part.name())).count();
        return added > 0 ? Optional.of(new PickGain(PickGain.Kind.PLAN, known + added + " of " + parts.size() + " parts known after this, up from " + known))
                : parts.stream().filter(part -> part.level() < PlanGroup.Part.WELL_KNOWN && touched.contains(part.name())).findFirst()
                        .map(part -> new PickGain(PickGain.Kind.PLAN, "More practice in " + part.name() + ", a part you know a little"));
    }

    private static int first(PlanGroup plan, List<AgendaItem> picks)
    {
        return IntStream.range(0, picks.size()).filter(index -> plan.picks().contains(picks.get(index).ref())).findFirst().orElse(Integer.MAX_VALUE);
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

    private record Group(PlanGroup plan, int firstPick, Instant touched, Map<String, List<PickGain>> gains)
    {
        /** An aim, and what today's picks are in, show however many there are. */
        private boolean kept()
        {
            return plan.aim() || !plan.picks().isEmpty();
        }
    }
}
