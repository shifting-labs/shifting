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
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import com.google.common.collect.Sets;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.app.activity.ActivityCollector;
import io.github.shiftinglabs.shifting.app.activity.AreaGrowth;
import io.github.shiftinglabs.shifting.app.activity.AreaProfile;
import io.github.shiftinglabs.shifting.app.activity.AreaProfiles;
import io.github.shiftinglabs.shifting.app.activity.Finishes;
import io.github.shiftinglabs.shifting.app.activity.Growth;
import io.github.shiftinglabs.shifting.app.agenda.AgendaSnapshot.RefInfo;
import io.github.shiftinglabs.shifting.app.assistant.AssistantSettings;
import io.github.shiftinglabs.shifting.app.story.StoryLinks;
import io.github.shiftinglabs.shifting.core.domain.Activity;
import io.github.shiftinglabs.shifting.core.domain.AgendaCalendar;
import io.github.shiftinglabs.shifting.core.domain.AgendaDay;
import io.github.shiftinglabs.shifting.core.domain.AgendaItem;
import io.github.shiftinglabs.shifting.core.domain.AgendaTarget;
import io.github.shiftinglabs.shifting.core.domain.EventRead;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.domain.PullRequestDetail;
import io.github.shiftinglabs.shifting.core.store.ActivityStore;
import io.github.shiftinglabs.shifting.core.store.AgendaStore;
import io.github.shiftinglabs.shifting.core.store.EventReadStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.stream.Stream;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableMap.toImmutableMap;
import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static io.github.shiftinglabs.shifting.core.hosting.HostingUrls.checkRepositoryPath;
import static java.util.Objects.requireNonNull;

/**
 * Today's picks, made on the day's first look by fixed rules and kept in the order they were shown. A handled pick keeps its slot, so the
 * day can be finished; a list that started short fills as new work comes, after a finish or ten minutes, and a finish gets one Up next
 * under it while a slot is free.
 */
@Service
public class AgendaService
{
    private static final Logger log = LoggerFactory.getLogger(AgendaService.class);
    // With no earlier list, "new" reaches back over a weekend.
    public static final Duration FIRST_LOOK = Duration.ofDays(3);
    public static final int EARLIER_DAYS = 14;
    private static final Duration REFILL = Duration.ofMinutes(10);
    private static final int RETAINED_DAYS = 30;
    // A calendar not read yet, which Today shows as not checked.
    private static final String UNREAD = "unavailable";
    private static final String PEOPLE = "people";
    private static final String WORK = "work";
    private static final String NOTICE_HOLD_PREFIX = "notice:";
    /** Besides pull requests, what Decide's queue holds until a time: issues and tickets. */
    private static final Set<AgendaRefs.Kind> HELD_KINDS = Sets.immutableEnumSet(AgendaRefs.Kind.ISSUE, AgendaRefs.Kind.JIRA);

    private final AgendaStore store;
    private final AgendaReader reader;
    private final AgendaCalendarReader calendars;
    private final AgendaDone done;
    private final AgendaSettings settings;
    private final PickSettingsService picks;
    private final AimParts aimParts;
    private final AimProgress progress;
    private final AreaProfiles areas;
    private final Growth growth;
    private final Finishes finishes;
    private final ItemTaskStarter starts;
    private final Lessons lessons;
    private final ActivityStore activities;
    private final StoryLinks stories;
    private final EventReadStore reads;
    private final PickLive live;
    private final AssistantSettings assistant;
    private final Clock clock;
    // ponytail: kept in memory, so after a start the plan names a part as what is next until the list fills again, within ten minutes.
    private volatile List<AgendaItem> waiting = ImmutableList.of();

    public AgendaService(AgendaStore store, AgendaReader reader, AgendaCalendarReader calendars, AgendaDone done, AgendaSettings settings, PickSettingsService picks,
            AimParts aimParts, AimProgress progress, AreaProfiles areas, Growth growth, Finishes finishes, ItemTaskStarter starts, Lessons lessons, ActivityStore activities,
            StoryLinks stories, EventReadStore reads, PickLive live, AssistantSettings assistant, Clock clock)
    {
        this.store = requireNonNull(store, "store is null");
        this.reader = requireNonNull(reader, "reader is null");
        this.calendars = requireNonNull(calendars, "calendars is null");
        this.done = requireNonNull(done, "done is null");
        this.settings = requireNonNull(settings, "settings is null");
        this.picks = requireNonNull(picks, "picks is null");
        this.aimParts = requireNonNull(aimParts, "aimParts is null");
        this.progress = requireNonNull(progress, "progress is null");
        this.areas = requireNonNull(areas, "areas is null");
        this.growth = requireNonNull(growth, "growth is null");
        this.finishes = requireNonNull(finishes, "finishes is null");
        this.starts = requireNonNull(starts, "starts is null");
        this.lessons = requireNonNull(lessons, "lessons is null");
        this.activities = requireNonNull(activities, "activities is null");
        this.stories = requireNonNull(stories, "stories is null");
        this.reads = requireNonNull(reads, "reads is null");
        this.live = requireNonNull(live, "live is null");
        this.assistant = requireNonNull(assistant, "assistant is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    /**
     * The user's aims, the areas they can aim at or mute, the "less like this" items the sheet can undo, and the switch.
     *
     * @param resting the areas with no explore picks for now, after two explore picks there were left unfinished in the last 14 days
     */
    public record PicksView(List<Aim> aims, List<AreaChoice> areas, boolean personalized, List<PickSettings.Less> less, List<String> resting) {}

    /**
     * One area the sheet lists.
     *
     * @param name the day's plain name for it, when the naming gave one
     */
    public record AreaChoice(String key, String folder, Optional<String> name, boolean muted) {}

    /**
     * Today's picks, filled first when due.
     *
     * @param workspaceId a workspace Home's own picks only
     */
    public AgendaView today(Optional<String> workspaceId)
    {
        requireNonNull(workspaceId, "workspaceId is null");
        AgendaDay day = current();
        Map<String, AgendaDone.Status> statuses = done.statuses(day);
        // With Today's picks off, Today keeps only what waits on the user.
        boolean picking = assistant.permissions().todayPicks();
        List<AgendaItem> shownItems = day.items().stream().filter(item -> picking && (workspaceId.isEmpty() || item.workspaceId().equals(workspaceId))).toList();
        Map<String, PickLive.Live> running = live.of(shownItems.stream().filter(item -> statuses.getOrDefault(item.ref(), AgendaDone.Status.OPEN).open()).toList());
        List<AgendaView.Item> items = shownItems.stream()
                .map(item -> item(item, statuses.getOrDefault(item.ref(), AgendaDone.Status.OPEN), running.getOrDefault(item.ref(), PickLive.Live.NONE)))
                .collect(toImmutableList());
        // The step up goes only to the global list, under the week's look-back.
        Optional<AgendaView.Item> stepUp = day.stepUp().filter(ignored -> picking && workspaceId.isEmpty()).map(item -> item(item, done.status(day, item), PickLive.Live.NONE));
        List<AgendaView.Item> shown = Stream.concat(items.stream(), stepUp.stream()).toList();
        List<AgendaView.Item> open = shown.stream().filter(item -> item.status().equals("open")).toList();
        // The queue belongs to the global view: a workspace's own picks answer no one.
        Queue queue = workspaceId.isEmpty() ? queue() : Queue.EMPTY;
        // Any open pick or queue item, an ask or the user's own pull request, shows what its unanswered activity says; the reader drops a read
        // once answered, which for one from before a Got it waits for the next read.
        Set<String> asked = Stream.concat(open.stream(), queue.waiting().stream().map(AgendaView.Waiting::item).filter(item -> item.status().equals("open")))
                .map(AgendaView.Item::ref).collect(toImmutableSet());
        PickSettings settings = picks.get();
        Map<String, EventRead> unanswered = reads.find(asked).entrySet().stream()
                .filter(entry -> entry.getValue().needsYou() && !settings.cleared(entry.getKey(), entry.getValue().newest()))
                .collect(toImmutableMap(Map.Entry::getKey, Map.Entry::getValue));
        return new AgendaView(day.day().toString(), day.generatedAt(), items, day.calendar(), stepUp, lessons.today(), lessons.kept(open),
                stories.of(shown.stream().map(AgendaView::subject).toList()), unanswered, queue.waiting(), queue.heldNotices(), queue.nextHoldAt(), queue.waitingOnHoldEvent());
    }

    /**
     * Holds an item of the queue until the next morning, a time ahead, the next push to its pull request, or its checks passing. It returns
     * to its group with its first wait kept. Like Tomorrow on a pick, a hold is about timing, not preference, so nothing learns from it.
     */
    public AgendaView hold(String ref, String until, Optional<Instant> time, Optional<String> pullRef)
    {
        requireNonNull(ref, "ref is null");
        requireNonNull(until, "until is null");
        requireNonNull(time, "time is null");
        requireNonNull(pullRef, "pullRef is null");
        boolean notice = ref.startsWith(NOTICE_HOLD_PREFIX);
        boolean pullRequest = AgendaRefs.kind(ref) == AgendaRefs.Kind.PR;
        checkArgument(pullRequest || HELD_KINDS.contains(AgendaRefs.kind(ref)) || notice && !AgendaRefs.id(ref).isBlank(), "A hold needs a pull request, issue, ticket or notice");
        checkArgument(pullRef.isEmpty() || notice, "Only a notice takes a pullRef");
        switch (until) {
            case "tomorrow" -> picks.hold(ref, PickSettings.Hold.Kind.TIME, Optional.of(nextMorning()), pullRef);
            case "time" -> {
                checkArgument(time.filter(clock.instant()::isBefore).isPresent(), "A hold until a time needs a time ahead");
                picks.hold(ref, PickSettings.Hold.Kind.TIME, time, pullRef);
            }
            case "push" -> {
                checkArgument(pullRequest || notice, "Only a pull request or a notice can be held until a push");
                if (notice) {
                    AgendaRefs.Numbered pull = pullRef.filter(value -> AgendaRefs.kind(value) == AgendaRefs.Kind.PR).flatMap(AgendaRefs::numbered)
                            .filter(value -> value.number() > 0 && value.workspaceId().filter(String::isBlank).isEmpty())
                            .orElseThrow(() -> new IllegalArgumentException("A notice held until a push needs a pull request"));
                    checkRepositoryPath(pull.repo());
                }
                picks.hold(ref, PickSettings.Hold.Kind.PUSH, Optional.empty(), pullRef);
            }
            case "checks" -> {
                checkArgument(pullRequest, "Only a pull request can be held until its checks pass");
                picks.hold(ref, PickSettings.Hold.Kind.CHECKS, Optional.empty(), pullRef);
            }
            default -> throw new IllegalArgumentException("until is tomorrow, time, push or checks");
        }
        return today(Optional.empty());
    }

    /**
     * Marks a pick done, sets it aside until tomorrow or as "less like this"; an empty mark lets stored facts decide again. An item of the
     * queue set aside until tomorrow, as a paired phone's Tomorrow does, is held instead, and one marked "less like this" is Not interested:
     * it leaves the queue for a year.
     */
    public AgendaView mark(String ref, Optional<AgendaDay.Mark> mark)
    {
        requireNonNull(ref, "ref is null");
        requireNonNull(mark, "mark is null");
        synchronized (this) {
            AgendaDay day = store.find(today()).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Today's list is not made yet"));
            // The week's step up is marked like a pick, though it is not on the list.
            Optional<AgendaItem> listed = Stream.concat(day.items().stream(), day.stepUp().stream()).filter(each -> each.ref().equals(ref)).findFirst();
            if (listed.isEmpty() && mark.filter(AgendaDay.Mark.TOMORROW::equals).isPresent() && queued().stream().anyMatch(each -> each.item().ref().equals(ref))) {
                return hold(ref, "tomorrow", Optional.empty(), Optional.empty());
            }
            if (listed.isEmpty() && mark.filter(AgendaDay.Mark.LESS::equals).isPresent() && queued().stream().anyMatch(each -> each.item().ref().equals(ref))) {
                picks.dismiss(ref);
                return today(Optional.empty());
            }
            AgendaItem item = listed.orElseThrow(() -> new IllegalArgumentException("That item is not on today's list"));
            Map<String, AgendaDay.Mark> marks = new HashMap<>(day.marks());
            boolean wasLess = marks.get(ref) == AgendaDay.Mark.LESS;
            mark.ifPresentOrElse(value -> marks.put(ref, value), () -> marks.remove(ref));
            store.save(day.withMarks(marks));
            if (mark.filter(AgendaDay.Mark.LESS::equals).isPresent()) {
                picks.less(item);
            }
            else if (wasLess) {
                picks.undoLess(ref);
            }
        }
        return today(Optional.empty());
    }

    /**
     * Whether Tomorrow or Less like this has already left a pick exactly where {@link #mark} would, so doing it again would change nothing:
     * a listed pick with that very mark, or an item of the queue held until tomorrow or marked Not interested. The mark must be all that
     * keeps it off the list, so one that waits in the queue again, is finished or asks nothing is not set aside. This only reads.
     */
    public boolean setAside(String ref, AgendaDay.Mark mark)
    {
        requireNonNull(ref, "ref is null");
        requireNonNull(mark, "mark is null");
        synchronized (this) {
            Optional<AgendaDay> today = store.find(today());
            PickSettings settings = picks.get();
            Instant now = clock.instant();
            if (mark == AgendaDay.Mark.DONE || today.isEmpty() || queueEntries(settings).stream()
                    .anyMatch(entry -> entry.item().ref().equals(ref) && entry.status().open() && activeHold(settings, entry, now).isEmpty())) {
                return false;
            }
            AgendaDay day = today.orElseThrow();
            Optional<AgendaItem> listed = Stream.concat(day.items().stream(), day.stepUp().stream()).filter(each -> each.ref().equals(ref)).findFirst();
            if (listed.isPresent()) {
                Map<String, AgendaDay.Mark> others = new HashMap<>(day.marks());
                return others.remove(ref) == mark && done.status(day.withMarks(others), listed.orElseThrow()).open();
            }
            // Not interested leaves no item in the queue, so it is looked for as if it had not been marked.
            PickSettings unmarked = mark == AgendaDay.Mark.TOMORROW ? settings : new PickSettings(settings.aims(), settings.muted(), settings.personalized(),
                    settings.less(), settings.forgetBefore(), settings.seen(), settings.held(),
                    settings.dismissed().stream().filter(entry -> !entry.ref().equals(ref)).collect(toImmutableList()));
            boolean marked = mark == AgendaDay.Mark.LESS ? settings.dismissed(ref)
                    : settings.held(ref).flatMap(PickSettings.Hold::until).filter(nextMorning()::equals).isPresent();
            return marked && queueEntries(unmarked).stream().anyMatch(entry -> entry.item().ref().equals(ref) && entry.status().open());
        }
    }

    /** Notes that the user opened one of today's picks: a weak sign it was worth showing. */
    public void opened(String ref)
    {
        requireNonNull(ref, "ref is null");
        AgendaDay day = store.find(today()).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Today's list is not made yet"));
        AgendaItem item = listedOrQueued(day, ref);
        activities.saveAll(ImmutableList.of(ActivityCollector.pick(Activity.Verb.PICK_OPENED, item, clock.instant(), ZoneId.systemDefault())));
    }

    /** Clears a pick with Got it: no reward and no penalty, only quiet until something newer happens on it. Seeing it is a weak signal. */
    public AgendaView gotIt(String ref)
    {
        requireNonNull(ref, "ref is null");
        synchronized (this) {
            AgendaDay day = store.find(today()).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Today's list is not made yet"));
            AgendaItem item = listedOrQueued(day, ref);
            picks.seen(ref);
            activities.saveAll(ImmutableList.of(ActivityCollector.pick(Activity.Verb.READ, item, clock.instant(), ZoneId.systemDefault())));
        }
        return today(Optional.empty());
    }

    /** Takes back a Got it; the item stays where it stood, and seeing it stays a weak signal. */
    public AgendaView undoGotIt(String ref)
    {
        requireNonNull(ref, "ref is null");
        synchronized (this) {
            picks.unseen(ref);
        }
        return today(Optional.empty());
    }

    /** The user's optional answer to the recap's "Worth it?"; an empty answer takes it back. */
    public void rate(Optional<Boolean> worth)
    {
        requireNonNull(worth, "worth is null");
        synchronized (this) {
            AgendaDay day = store.find(today()).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Today's list is not made yet"));
            store.save(day.withWorth(worth));
        }
    }

    /**
     * Starts the task a pick or an item of the queue suggests, such as an issue or ticket assigned to the user, on the user's own click. An
     * item starts at most one task a day: a click repeated after an unknown outcome finds the task the first one began.
     */
    public AgendaView start(String ref)
    {
        return start(ref, Optional.empty(), false, Optional.empty());
    }

    /** {@code words} are the user's own, added to the task's brief. */
    public AgendaView start(String ref, Optional<ItemTaskStarter.Choice> choice, boolean update, Optional<String> words)
    {
        LocalDate day = today();
        requireStart(day, ref, update);
        TaskId taskId = new TaskId(UUID.nameUUIDFromBytes(("agenda\n" + day + "\n" + ref).getBytes(StandardCharsets.UTF_8)));
        String key = "agenda:" + taskId.value();
        if (choice.isPresent()) {
            starts.startConfigured(ref, choice.orElseThrow(), taskId, key, words);
        }
        else {
            checkArgument(!update, "Choose an agent for the update");
            starts.start(starts.item(ref), Optional.empty(), taskId, key)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT, "The development agent isn't ready; check Settings → Models on the Mac"));
        }
        return today(Optional.empty());
    }

    private void requireStart(LocalDate today, String ref, boolean update)
    {
        requireNonNull(ref, "ref is null");
        if (update) {
            // Updates includes watched issues and tickets outside the day's picks and Decide queue.
            checkArgument(HELD_KINDS.contains(AgendaRefs.kind(ref)), "Only an issue or ticket can start from Updates");
            return;
        }
        AgendaDay day = store.find(today).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Today's list is not made yet"));
        AgendaItem item = listedOrQueued(day, ref);
        checkArgument(item.action() == AgendaItem.Action.START && ItemTaskStarter.SOURCES.contains(AgendaRefs.kind(ref)), "That pick does not start work");
    }

    public PicksView picksView()
    {
        PickSettings current = picks.get();
        Map<String, AreaChoice> choices = new LinkedHashMap<>();
        for (AreaProfile.Area area : areas.current().areas()) {
            choices.put(area.key(), new AreaChoice(area.key(), Picks.folder(area.key()), area.name(), current.muted().contains(area.key())));
        }
        // A cold start offers the busiest areas today's focus picks came from, so the user can aim at one.
        AreaProfile profile = areas.current();
        if (!profile.known()) {
            store.find(today()).stream().flatMap(day -> day.items().stream())
                    .filter(item -> item.reason() == AgendaItem.Reason.FOCUS)
                    .flatMap(item -> item.area().stream())
                    .forEach(key -> choices.putIfAbsent(key, new AreaChoice(key, Picks.folder(key), Optional.empty(), current.muted().contains(key))));
        }
        // An area the user chose stays listed after it leaves the recent ones, so it can be changed back.
        Stream.concat(current.aims().stream().map(Aim::area), current.muted().stream()).forEach(key -> choices.putIfAbsent(key,
                new AreaChoice(key, Picks.folder(key), Optional.empty(), current.muted().contains(key))));
        // A rest is learned too, so the sheet shows it beside the marks; Reset clears it.
        List<String> resting = Picks.resting(current, clock.instant(), earlier(today())).stream().sorted().collect(toImmutableList());
        return new PicksView(current.aims(), ImmutableList.copyOf(choices.values()), current.personalized(), current.less(), resting);
    }

    /** An area is an aim or muted, never both: the aim wins. */
    public PicksView savePicks(List<Aim> aims, List<String> muted, boolean personalized)
    {
        aimParts.check(aims, picks.get().aims());
        picks.save(aims, muted.stream().filter(key -> aims.stream().noneMatch(aim -> aim.area().equals(key))).collect(toImmutableList()), personalized);
        return picksView();
    }

    /** Takes back a "less like this", and the mark of today's pick it set aside. */
    public PicksView undoLess(String ref)
    {
        picks.undoLess(ref);
        synchronized (this) {
            store.find(today()).filter(day -> day.marks().get(ref) == AgendaDay.Mark.LESS).ifPresent(day -> {
                Map<String, AgendaDay.Mark> marks = new HashMap<>(day.marks());
                marks.remove(ref);
                store.save(day.withMarks(marks));
            });
        }
        return picksView();
    }

    public PicksView resetPicks()
    {
        picks.reset();
        return picksView();
    }

    /** Today's list, filled first when a mark, a finish or ten minutes call for it; only free slots take new picks. */
    private synchronized AgendaDay current()
    {
        LocalDate today = today();
        Instant now = clock.instant();
        AgendaDay day = store.find(today).orElseGet(() -> start(today, now));
        Map<String, AgendaDone.Status> statuses = done.statuses(day);
        Set<String> finished = statuses.entrySet().stream().filter(entry -> entry.getValue().state() == AgendaDone.Status.State.DONE).map(Map.Entry::getKey)
                .collect(toImmutableSet());
        if (finished.equals(day.finished()) && day.filledAt().plus(REFILL).isAfter(now)) {
            return day;
        }
        AgendaDay next;
        try {
            next = fill(day, statuses, finished, now);
        }
        catch (RuntimeException unreadable) {
            // The list shown stays; the next look after ten minutes tries again.
            log.warn("Could not fill today's picks: {}", unreadable.getMessage(), unreadable);
            next = day.filled(now, day.finished(), day.items(), day.stepUp());
        }
        store.save(next);
        // A pick that finished tells the picks it was worth showing, beside whatever finishing it did.
        // ponytail: a finish taken back keeps its row; the ledger has no delete, and one row only nudges an area.
        AgendaDay filled = next;
        List<Activity> picked = Sets.difference(next.finished(), day.finished()).stream()
                .flatMap(ref -> filled.items().stream().filter(item -> item.ref().equals(ref)).findFirst().stream())
                .map(item -> ActivityCollector.pick(Activity.Verb.PICK_FINISHED, item, statuses.get(item.ref()).at().orElse(now), ZoneId.systemDefault()))
                .collect(toImmutableList());
        if (!picked.isEmpty()) {
            activities.saveAll(picked);
        }
        if (day.filledAt().equals(Instant.EPOCH) && day.items().isEmpty()) {
            store.deleteBefore(today.minusDays(RETAINED_DAYS));
        }
        return next;
    }

    private AgendaDay start(LocalDate today, Instant now)
    {
        Instant since = earlier(today).stream().map(AgendaDay::generatedAt).findFirst().orElse(now.minus(FIRST_LOOK));
        // The calendar comes from its background read; a day started before that read ran starts unread and takes it when it arrives.
        AgendaCalendar calendar = calendars.cached(today).orElse(AgendaCalendar.of(UNREAD));
        return new AgendaDay(today, now, since, Instant.EPOCH, ImmutableSet.of(), ImmutableList.of(), ImmutableMap.of(), Optional.of(calendar), Optional.empty(),
                Optional.empty());
    }

    /**
     * Reads today's calendar off the user's path, once a day, so opening Today never waits on the calendar service. A list started before
     * the read takes it then, and its next fill sizes the day by it; picks already shown stay.
     */
    @Scheduled(initialDelayString = "PT1S", fixedDelayString = "PT1M", scheduler = "backgroundJobScheduler")
    public void readCalendar()
    {
        try {
            LocalDate today = today();
            if (calendars.cached(today).isPresent()) {
                return;
            }
            AgendaCalendar calendar = calendars.read(settings.schedule(), today);
            synchronized (this) {
                store.find(today).filter(day -> day.calendar().filter(read -> read.state().equals(UNREAD)).isPresent())
                        .ifPresent(day -> store.save(new AgendaDay(day.day(), day.generatedAt(), day.since(), day.filledAt(), day.finished(), day.items(), day.marks(),
                                Optional.of(calendar), day.worth(), day.stepUp())));
            }
        }
        catch (RuntimeException unavailable) {
            log.warn("Could not read today's calendar: {}", unavailable.getMessage());
        }
    }

    /** A pick on today's list, the week's step up, or an item of the queue. */
    private AgendaItem listedOrQueued(AgendaDay day, String ref)
    {
        return Stream.concat(day.items().stream(), day.stepUp().stream()).filter(each -> each.ref().equals(ref)).findFirst()
                .or(() -> queued().stream().map(Queued::item).filter(each -> each.ref().equals(ref)).findFirst())
                .orElseThrow(() -> new IllegalArgumentException("That item is not on today's list or in the queue"));
    }

    /**
     * What waits on the user besides the agents, read fresh on each look and never held to a slot: people's asks, then the user's own pull
     * requests whose next step is theirs, the longest waiting first in each. People's asks include the issues and tickets assigned to the user.
     * Closed, cleared, held and Not interested items stay out, and so does one nobody touched in {@link Picks#IDLE}, or one whose newest activity
     * asks nothing of the user, which {@link io.github.shiftinglabs.shifting.app.assistant.AssistantFinished} lists. An FYI on a pull request to
     * review keeps its line: words that ask nothing do not take a request back.
     */
    private Queue queue()
    {
        PickSettings settings = picks.get();
        Instant now = clock.instant();
        List<Queued> entries = queueEntries(settings);
        List<PickSettings.Hold> itemHolds = entries.stream().flatMap(entry -> activeHold(settings, entry, now).stream()).collect(toImmutableList());
        Set<String> heldRefs = itemHolds.stream().map(PickSettings.Hold::ref).collect(toImmutableSet());
        List<Queued> shown = entries.stream().filter(entry -> !heldRefs.contains(entry.item().ref())).collect(toImmutableList());
        List<PickSettings.Hold> noticeHolds = settings.held().stream()
                .filter(hold -> hold.ref().startsWith(NOTICE_HOLD_PREFIX))
                .filter(hold -> held(hold, hold.pullRef().flatMap(AgendaRefs::numbered).flatMap(done::pullRequest), now))
                .collect(toImmutableList());
        List<String> heldNotices = noticeHolds.stream().map(hold -> AgendaRefs.id(hold.ref())).collect(toImmutableList());
        Optional<Instant> nextHoldAt = settings.held().stream().flatMap(hold -> hold.until().stream()).filter(now::isBefore).min(Comparator.naturalOrder());
        boolean waitingOnHoldEvent = Stream.concat(itemHolds.stream(), noticeHolds.stream()).anyMatch(hold -> hold.kind() != PickSettings.Hold.Kind.TIME);
        return new Queue(waiting(shown), heldNotices, nextHoldAt, waitingOnHoldEvent);
    }

    private record Queue(List<AgendaView.Waiting> waiting, List<String> heldNotices, Optional<Instant> nextHoldAt, boolean waitingOnHoldEvent)
    {
        private static final Queue EMPTY = new Queue(ImmutableList.of(), ImmutableList.of(), Optional.empty(), false);
    }

    private List<AgendaView.Waiting> waiting(List<Queued> queued)
    {
        Map<String, PickLive.Live> running = live.of(queued.stream().filter(entry -> entry.status().open()).map(Queued::item).toList());
        return queued.stream()
                .map(entry -> new AgendaView.Waiting(entry.group(), item(entry.item(), entry.status(), running.getOrDefault(entry.item().ref(), PickLive.Live.NONE)),
                        entry.pull().map(PullRequest::ciStatus).map(status -> lower(status.name())),
                        entry.group().equals(WORK) && QueueFixes.words(entry.item().action()).isPresent(),
                        entry.group().equals(WORK) && Picks.CHORES.contains(entry.item().action()), entry.also().stream().map(action -> lower(action.name())).toList()))
                .collect(toImmutableList());
    }

    /** The user's own pull request in the queue, with what else it needs beside its step. */
    public record Yours(AgendaItem item, List<AgendaItem.Action> also)
    {
        public Yours
        {
            requireNonNull(item, "item is null");
            also = ImmutableList.copyOf(also);
        }
    }

    /** A pull request the user set aside, by its own card or by a card of its task or review, and when. */
    public record AsidePull(Optional<String> workspaceId, String repo, int number, Instant at) {}

    /** The pull requests set aside now: a hold on one of their requests is about the whole pull request. */
    public List<AsidePull> setAsidePulls()
    {
        Instant now = clock.instant();
        return picks.get().held().stream()
                .flatMap(hold -> Optional.of(hold.ref()).filter(ref -> AgendaRefs.kind(ref) == AgendaRefs.Kind.PR).or(hold::pullRef).flatMap(AgendaRefs::numbered)
                        .filter(pull -> held(hold, done.pullRequest(pull), now))
                        .map(pull -> new AsidePull(pull.workspaceId(), pull.repo(), pull.number(), hold.at())).stream())
                .collect(toImmutableList());
    }

    /** An open item of the queue about the user's own pull request. */
    public Optional<Yours> yours(String ref)
    {
        requireNonNull(ref, "ref is null");
        return queued().stream().filter(entry -> entry.group().equals(WORK) && entry.status().open() && entry.item().ref().equals(ref))
                .map(entry -> new Yours(entry.item(), entry.also())).findFirst();
    }

    private List<Queued> queued()
    {
        PickSettings settings = picks.get();
        Instant now = clock.instant();
        return queueEntries(settings).stream().filter(entry -> activeHold(settings, entry, now).isEmpty()).collect(toImmutableList());
    }

    private List<Queued> queueEntries(PickSettings settings)
    {
        AgendaReader.Waiting found = reader.waiting();
        Instant now = clock.instant();
        Predicate<AgendaSnapshot.RefInfo> active = info -> !Picks.quiet(info.at(), now);
        List<Queued> entries = new ArrayList<>();
        for (AgendaSnapshot.Ask ask : found.asks()) {
            if (!settings.dismissed(ask.ref())) {
                Optional.ofNullable(found.refs().get(ask.ref())).filter(active).flatMap(info -> Picks.askItem(ask, info, settings, Optional.empty()))
                        .ifPresent(item -> entries.add(new Queued(PEOPLE, item, Optional.ofNullable(found.pulls().get(item.ref())), AgendaDone.Status.OPEN,
                                ImmutableList.of())));
            }
        }
        for (AgendaSnapshot.Mine mine : found.mine()) {
            if (!settings.dismissed(mine.ref())) {
                Optional.ofNullable(found.refs().get(mine.ref())).filter(active).flatMap(info -> Picks.yours(mine, info, settings))
                        .ifPresent(item -> entries.add(new Queued(WORK, item, Optional.ofNullable(found.pulls().get(item.ref())), AgendaDone.Status.OPEN,
                                Picks.also(mine, item.action()))));
            }
        }
        Map<String, EventRead> read = reads.find(entries.stream().map(entry -> entry.item().ref()).collect(toImmutableSet()));
        return entries.stream()
                .map(entry -> entry.with(done.waiting(entry.item(), settings, Optional.ofNullable(read.get(entry.item().ref())))))
                .filter(entry -> entry.status().open() || entry.status().state() == AgendaDone.Status.State.FYI && reviews(entry.item()))
                .sorted(Comparator.comparing((Queued entry) -> !entry.group().equals(PEOPLE)).thenComparing(entry -> entry.item().at().orElse(Instant.MAX)))
                .collect(toImmutableList());
    }

    private static Optional<PickSettings.Hold> activeHold(PickSettings settings, Queued entry, Instant now)
    {
        return settings.held(entry.item().ref()).filter(hold -> held(hold, entry.pull(), now));
    }

    /** Whether a hold still keeps an item out: its time is ahead, no push came after it, or the checks do not pass yet. */
    static boolean held(PickSettings.Hold hold, Optional<PullRequest> pull, Instant now)
    {
        return switch (hold.kind()) {
            case TIME -> hold.until().orElseThrow().isAfter(now);
            case PUSH -> pull.map(PullRequest::headPushedAt).filter(pushed -> pushed.isAfter(hold.at())).isEmpty();
            case CHECKS -> pull.filter(row -> row.ciStatus() == PullRequestDetail.CiStatus.PASSING).isEmpty();
        };
    }

    private static boolean reviews(AgendaItem item)
    {
        return item.action() == AgendaItem.Action.REVIEW || item.action() == AgendaItem.Action.RE_REVIEW;
    }

    /** One item of the queue, with its group, its stored pull request, its state, and what else the same fix takes care of. */
    private record Queued(String group, AgendaItem item, Optional<PullRequest> pull, AgendaDone.Status status, List<AgendaItem.Action> also)
    {
        Queued with(AgendaDone.Status next)
        {
            return new Queued(group, item, pull, next, also);
        }
    }

    /** Every change that could be a pick when the list was last filled, on today's list or not, the best first. */
    List<AgendaItem> waiting()
    {
        return waiting;
    }

    private AgendaDay fill(AgendaDay day, Map<String, AgendaDone.Status> statuses, Set<String> finished, Instant now)
    {
        List<AgendaDay> earlier = earlier(day.day());
        AgendaSnapshot snapshot = reader.read(day.day(), day.since(), earlier, day.calendar().orElse(AgendaCalendar.of("off")));
        AreaProfile profile = areas.current();
        Map<String, String> placed = new HashMap<>();
        snapshot.asks().forEach(ask -> place(placed, ask.ref(), snapshot.refs().get(ask.ref()), ask.title(), profile));
        snapshot.mine().forEach(mine -> place(placed, mine.ref(), snapshot.refs().get(mine.ref()), mine.title(), profile));
        snapshot.others().forEach(other -> placed.put(other.ref(), other.target().kind() == AgendaTarget.Kind.PULL
                ? areas.areaOf(other.repo(), Long.parseLong(other.target().id().orElseThrow()), other.title(), profile)
                : areas.areaOf(other.repo(), other.labels(), other.title(), profile)));
        Map<String, AreaGrowth> grown = growth.areas().stream().collect(toImmutableMap(AreaGrowth::area, area -> area));
        PickSettings current = picks.get();
        Picks.Context context = new Picks.Context(profile, placed, grown, growth.reviewed(now), current,
                progress.firstSteps(current.aims(), snapshot.others(), placed), day.since(), now, Picks.freeHours(day.calendar()), earlier);
        Picks.Slots slots = Picks.slots(day.calendar(), settings.schedule().workingDay(day.day().getDayOfWeek()), profile.known());
        Set<String> closed = statuses.entrySet().stream().filter(entry -> !entry.getValue().open()).map(Map.Entry::getKey).collect(toImmutableSet());
        List<Picks.Candidate> found = Picks.candidates(snapshot, context);
        waiting = Picks.best(found);
        List<AgendaItem> items = Picks.fill(day.items(), closed, Sets.difference(finished, day.finished()), found, slots);
        return day.filled(now, finished, items, day.stepUp().or(() -> Picks.stepUp(snapshot, context, items)));
    }

    private void place(Map<String, String> placed, String ref, RefInfo info, String title, AreaProfile profile)
    {
        if (info == null || info.target().kind() != AgendaTarget.Kind.PULL) {
            return;
        }
        AgendaTarget target = info.target();
        target.id().map(Long::parseLong).ifPresent(id -> target.repo().ifPresent(repo -> placed.put(ref, areas.areaOf(repo, id, title, profile))));
    }

    /** The lists of the days before, the newest first. */
    private List<AgendaDay> earlier(LocalDate today)
    {
        return store.recent(EARLIER_DAYS + 1).stream().filter(day -> day.day().isBefore(today)).collect(toImmutableList());
    }

    // The shared clock is UTC; the day follows the user's wall clock, as quiet hours do.
    private LocalDate today()
    {
        return LocalDate.ofInstant(clock.instant(), ZoneId.systemDefault());
    }

    /** When an item of the queue set aside until tomorrow comes back. */
    private Instant nextMorning()
    {
        return today().plusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant();
    }

    private AgendaView.Item item(AgendaItem item, AgendaDone.Status status, PickLive.Live live)
    {
        // Only a merged change has a finish to show; a review counts once the change it reviewed merges.
        Optional<Finishes.Finish> finish = status.text().filter("Merged"::equals).isPresent() && item.target().kind() == AgendaTarget.Kind.PULL
                ? item.target().repo().flatMap(repo -> item.target().number().flatMap(number -> finishes.of(repo, number, item.area())))
                : Optional.empty();
        // A button that could only open the pick says Open rather than a step it cannot take.
        AgendaItem.Action action = live.openOnly() ? AgendaItem.Action.OPEN : item.action();
        return new AgendaView.Item(item.ref(), lower(item.reason().name()), lower(action.name()), item.title(), item.why(), item.at(), item.workspaceId(),
                item.target(), item.where(), item.area(), item.size().map(Enum::name), item.upNextOf(), lower(status.state().name()), status.byYou(), status.text(),
                status.at(), finish, item.explore().map(kind -> lower(kind.name())), live.running(), live.note(), item.author());
    }

    private static String lower(String value)
    {
        return value.toLowerCase(Locale.ROOT);
    }
}
