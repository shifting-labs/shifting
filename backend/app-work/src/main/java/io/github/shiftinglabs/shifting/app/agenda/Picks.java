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
import io.github.shiftinglabs.shifting.app.activity.AreaGrowth;
import io.github.shiftinglabs.shifting.app.activity.AreaProfile;
import io.github.shiftinglabs.shifting.app.agenda.AgendaSnapshot.Ask;
import io.github.shiftinglabs.shifting.app.agenda.AgendaSnapshot.EpicEntry;
import io.github.shiftinglabs.shifting.app.agenda.AgendaSnapshot.Feedback;
import io.github.shiftinglabs.shifting.app.agenda.AgendaSnapshot.Mine;
import io.github.shiftinglabs.shifting.app.agenda.AgendaSnapshot.Other;
import io.github.shiftinglabs.shifting.app.agenda.AgendaSnapshot.Ready;
import io.github.shiftinglabs.shifting.app.agenda.AgendaSnapshot.RefInfo;
import io.github.shiftinglabs.shifting.core.domain.Activity;
import io.github.shiftinglabs.shifting.core.domain.AgendaCalendar;
import io.github.shiftinglabs.shifting.core.domain.AgendaDay;
import io.github.shiftinglabs.shifting.core.domain.AgendaItem;
import io.github.shiftinglabs.shifting.core.domain.AgendaItem.Action;
import io.github.shiftinglabs.shifting.core.domain.AgendaItem.Reason;
import io.github.shiftinglabs.shifting.core.domain.AgendaItem.Size;
import io.github.shiftinglabs.shifting.core.domain.AgendaTarget;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableMap.toImmutableMap;
import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static java.util.Comparator.comparingInt;
import static java.util.Objects.requireNonNull;
import static java.util.stream.Collectors.toCollection;

/**
 * Today's picks by fixed rules, so the list never waits on a model. Each candidate earns points from facts; those over the bar fill the
 * day's slots in a list that never reorders. Every pick the day showed keeps its slot, so handling one brings no other and the day can be
 * finished; a finish gets one Up next while a slot is free. What asks something of the user waits in Decide's queue instead.
 */
final class Picks
{
    static final int BAR = 30;
    // Enough to clear the bar and lead its kind of pick, and no more than an ask's own reason, so that reason stays the why line.
    static final int KEPT = 40;
    static final int AREA_CAP = 2;
    static final int REPOSITORY_CAP = 3;
    static final Duration FEEDBACK = Duration.ofDays(14);
    /** A pull request nobody touched in two months: had the user, its author or anyone else cared, it would have moved. */
    static final Duration IDLE = Duration.ofDays(60);
    private static final int IGNORED_EXPLORES = 2;
    private static final int OFTEN_REVIEWED = 3;
    private static final int BUSIEST_AREAS = 3;
    private static final Duration FADED_AFTER = Duration.ofDays(14);
    private static final Duration FADED_WITHIN = Duration.ofDays(90);
    private static final Set<Activity.Verb> REVIEWS = ImmutableSet.of(Activity.Verb.REVIEWED, Activity.Verb.APPROVED, Activity.Verb.CHANGES_REQUESTED);
    private static final Comparator<Candidate> ORDER = Comparator.comparing((Candidate candidate) -> candidate.item().reason())
            .thenComparing(comparingInt(Candidate::points).reversed());

    private Picks() {}

    /** A pick it could become, with its points. */
    record Candidate(AgendaItem item, int points) {}

    /** How many picks the day holds, handled ones included, and whether an explore pick may be one: only when the profile knows enough and two hours are free. */
    record Slots(int picks, boolean explore) {}

    /**
     * What the rules read besides the day's snapshot.
     *
     * @param areas the area key of each pull request and open issue placed, by its ref
     * @param growth each area's long history by area key
     * @param reviewed how many of each person's changes the user's reviews unblocked lately, by lower-case login
     * @param firstSteps the part of one of the user's aims each pull request would open to them, by its ref
     * @param since where "new" starts
     * @param earlier the lists of earlier days, newest first
     */
    record Context(AreaProfile profile, Map<String, String> areas, Map<String, AreaGrowth> growth, Map<String, Integer> reviewed, PickSettings settings,
            Map<String, String> firstSteps, Instant since, Instant now, double freeHours, List<AgendaDay> earlier)
    {
        Context
        {
            requireNonNull(profile, "profile is null");
            areas = ImmutableMap.copyOf(areas);
            growth = ImmutableMap.copyOf(growth);
            reviewed = ImmutableMap.copyOf(reviewed);
            requireNonNull(settings, "settings is null");
            firstSteps = ImmutableMap.copyOf(firstSteps);
            requireNonNull(since, "since is null");
            requireNonNull(now, "now is null");
            earlier = ImmutableList.copyOf(earlier);
        }
    }

    /** Five picks a day, three with two to four free hours, two with less, and none on a day off or an all-day event. */
    static Slots slots(Optional<AgendaCalendar> calendar, boolean workingDay, boolean known)
    {
        boolean dayOff = !workingDay || calendar.filter(AgendaCalendar::used).filter(AgendaCalendar::allDay).isPresent();
        double free = freeHours(calendar);
        int open = dayOff ? 0 : free >= 4 ? 5 : free >= 2 ? 3 : 2;
        return new Slots(open, !dayOff && free >= 2 && known);
    }

    /** The free hours the calendar found today; a day without a calendar counts as free. */
    static double freeHours(Optional<AgendaCalendar> calendar)
    {
        return calendar.filter(AgendaCalendar::used)
                .map(value -> value.free().stream().mapToDouble(block -> Duration.between(LocalTime.parse(block.from()), LocalTime.parse(block.to())).toMinutes() / 60.0).sum())
                .orElse(24.0);
    }

    static List<Candidate> candidates(AgendaSnapshot snapshot, Context context)
    {
        List<Candidate> found = new ArrayList<>();
        // Every ask, and the user's own pull request whose step is theirs, waits in Decide's queue instead of a slot.
        for (EpicEntry epic : snapshot.epics()) {
            epic.ready().stream().findFirst().flatMap(ready -> info(snapshot, ready.ref()).map(info -> ready(epic, ready, info, context))).ifPresent(found::add);
        }
        if (context.settings().personalized()) {
            Set<String> resting = resting(context.settings(), context.now(), context.earlier());
            Map<String, Integer> busiest = context.profile().known() ? ImmutableMap.of() : busiest(snapshot, context);
            for (Other other : snapshot.others()) {
                if (!idle(other.target(), other.at(), context.now()) && !context.settings().dismissed(other.ref())) {
                    other(other, context, resting, busiest).ifPresent(found::add);
                    firstStep(other, context, resting).ifPresent(found::add);
                }
            }
        }
        Set<String> muted = ImmutableSet.copyOf(context.settings().muted());
        // A muted area makes no focus or explore picks; the user's own work and people waiting there still come.
        return found.stream()
                .filter(candidate -> candidate.item().reason().compareTo(Reason.FOCUS) < 0 || candidate.item().area().filter(muted::contains).isEmpty())
                .collect(toImmutableList());
    }

    /** The candidates over the bar, first steps in an aim before the rest, then by points. */
    static List<AgendaItem> best(List<Candidate> candidates)
    {
        return candidates.stream().filter(candidate -> candidate.points() >= BAR)
                .sorted(Comparator.comparing((Candidate candidate) -> candidate.item().explore().filter(AgendaItem.Explore.AIM::equals).isEmpty())
                        .thenComparing(comparingInt(Candidate::points).reversed()))
                .map(Candidate::item)
                .collect(toImmutableList());
    }

    /** Whether an item of the queue, a pull request, issue or ticket, has been quiet longer than {@link #IDLE}; with no known time, it has not. */
    static boolean quiet(Optional<Instant> at, Instant now)
    {
        return at.filter(time -> time.isBefore(now.minus(IDLE))).isPresent();
    }

    /** Whether the item is a pull request whose newest activity is older than {@link #IDLE}; one with no known time counts as active. */
    static boolean idle(AgendaTarget target, Optional<Instant> at, Instant now)
    {
        return target.kind() == AgendaTarget.Kind.PULL && quiet(at, now);
    }

    /**
     * The day's list after a fill: the picks already shown keep their place and their slot, each newly finished pick gets one Up next right
     * under it while a slot is free, and the free slots fill at the end, the user's unfinished work first.
     *
     * @param closed the refs of shown picks that are no longer open: done, tomorrow or less
     * @param newlyFinished the shown picks finished since the last fill
     */
    static List<AgendaItem> fill(List<AgendaItem> shown, Set<String> closed, Set<String> newlyFinished, List<Candidate> candidates, Slots slots)
    {
        List<AgendaItem> list = new ArrayList<>(shown);
        Set<String> placed = shown.stream().map(AgendaItem::ref).collect(toImmutableSet());
        List<Candidate> pool = candidates.stream().filter(candidate -> candidate.points() >= BAR && !placed.contains(candidate.item().ref()))
                .sorted(ORDER).collect(toCollection(ArrayList::new));
        for (AgendaItem finished : shown) {
            if (!newlyFinished.contains(finished.ref()) || list.stream().anyMatch(item -> item.upNextOf().filter(finished.ref()::equals).isPresent())) {
                continue;
            }
            upNext(finished, list, closed, pool, slots).ifPresent(next -> {
                list.add(list.indexOf(finished) + 1, next.item().upNextOf(finished.ref()));
                pool.remove(next);
            });
        }
        for (Candidate candidate : pool) {
            if (list.size() >= slots.picks()) {
                break;
            }
            Optional<AgendaItem> explore = pool.stream().map(Candidate::item).filter(item -> item.reason() == Reason.EXPLORE && fits(list, closed, item, slots)).findFirst();
            // A first step in an aim is a focus pick too; as the day's explore pick it says which part it opens.
            AgendaItem item = explore.filter(next -> next.ref().equals(candidate.item().ref())).orElse(candidate.item());
            // A focus pick never takes the last room the day's one explore pick could have; the user's own work does.
            if (item.reason() == Reason.FOCUS && explore.filter(next -> !fits(with(list, item), closed, next, slots)).isPresent()) {
                continue;
            }
            if (fits(list, closed, item, slots)) {
                list.add(item);
            }
        }
        return ImmutableList.copyOf(list);
    }

    private static List<AgendaItem> with(List<AgendaItem> list, AgendaItem item)
    {
        return ImmutableList.<AgendaItem>builder().addAll(list).add(item).build();
    }

    /** The best next step after a finish, ten points nearer in the same area or workspace. */
    private static Optional<Candidate> upNext(AgendaItem finished, List<AgendaItem> list, Set<String> closed, List<Candidate> pool, Slots slots)
    {
        return pool.stream().filter(candidate -> fits(list, closed, candidate.item(), slots))
                .max(comparingInt(candidate -> candidate.points() + (near(finished, candidate.item()) ? 10 : 0)));
    }

    private static boolean near(AgendaItem finished, AgendaItem next)
    {
        return finished.area().isPresent() && finished.area().equals(next.area()) || finished.workspaceId().isPresent() && finished.workspaceId().equals(next.workspaceId());
    }

    /**
     * Whether one more pick fits: a free slot, two open per area, three open per repository, one open focus pick per author, and one explore
     * pick a day beside familiar ones.
     */
    private static boolean fits(List<AgendaItem> list, Set<String> closed, AgendaItem item, Slots slots)
    {
        if (list.size() >= slots.picks() || list.stream().anyMatch(each -> each.ref().equals(item.ref()))) {
            return false;
        }
        List<AgendaItem> open = list.stream().filter(each -> !closed.contains(each.ref())).collect(toImmutableList());
        if (item.area().isPresent() && open.stream().filter(each -> each.area().equals(item.area())).count() >= AREA_CAP) {
            return false;
        }
        Optional<String> repository = item.target().repo();
        if (repository.isPresent() && open.stream().filter(each -> each.target().repo().equals(repository)).count() >= REPOSITORY_CAP) {
            return false;
        }
        if (item.reason() == Reason.FOCUS && item.author().isPresent()
                && open.stream().anyMatch(each -> each.reason() == Reason.FOCUS && each.author().equals(item.author()))) {
            return false;
        }
        if (item.reason() == Reason.EXPLORE) {
            return slots.explore() && list.stream().noneMatch(each -> each.reason() == Reason.EXPLORE) && list.stream().anyMatch(each -> each.reason() != Reason.EXPLORE);
        }
        return true;
    }

    private static Optional<RefInfo> info(AgendaSnapshot snapshot, String ref)
    {
        return Optional.ofNullable(snapshot.refs().get(ref));
    }

    /**
     * An ask with the line that says who asked and for what: empty for an ask of a kind with no step, or one cleared with Got it since it
     * became the user's.
     */
    static Optional<AgendaItem> askItem(Ask ask, RefInfo info, PickSettings settings, Optional<String> area)
    {
        String from = ask.from().orElse("Someone");
        Optional<Action> action = switch (ask.why()) {
            case "review_requested" -> Optional.of(Action.REVIEW);
            case "re_review" -> Optional.of(Action.RE_REVIEW);
            case "mentioned" -> Optional.of(Action.REPLY);
            case "assigned_issue", "assigned_jira" -> Optional.of(Action.START);
            default -> Optional.empty();
        };
        String why = switch (ask.why()) {
            case "review_requested" -> from + " asked for your review";
            case "re_review" -> ask.commitsAfterYourReview().filter(count -> count > 1).map(count -> from + " pushed " + count + " commits since your review")
                    .orElse(from + " pushed since your review");
            case "mentioned" -> from + " mentioned you";
            case "assigned_jira" -> "Assigned to you in Jira";
            default -> "Assigned to you";
        };
        // When the ask became the user's; with no such moment known it shows no wait rather than the item's last change.
        Optional<Instant> since = ask.since();
        // An ask cleared with Got it stays out until something newer happens on it.
        if (settings.seen(ask.ref()).filter(seen -> since.filter(at -> at.isAfter(seen)).isEmpty()).isPresent()) {
            return Optional.empty();
        }
        return action.map(step -> saying(item(ask.ref(), Reason.ASKED, step, ask.title(), info, since, area, ask.lines().map(Size::of), ask.from()), why));
    }

    /**
     * The steps of the user's own pull request that bring them no gain: fixing red checks, resolving a conflict, marking a draft ready and
     * merging. Answering changes asked for is the user's own work, not a chore.
     */
    public static final Set<Action> CHORES = Sets.immutableEnumSet(Action.RERUN, Action.OPEN, Action.MARK_READY, Action.MERGE);

    /**
     * The user's own pull request when its next step is theirs, with the line that says why: answer changes asked for, in a review's decision
     * or in its words, fix red checks, resolve a conflict, mark a draft ready, or merge. These wait in the queue, not among the picks.
     */
    static Optional<AgendaItem> yours(Mine mine, RefInfo info, PickSettings settings)
    {
        boolean failing = failing(mine);
        Optional<Size> size = Optional.of(Size.of(mine.lines()));
        if (mine.review().decision().filter("changes_requested"::equals).isPresent() && !mine.review().answered()) {
            // Who asked is the newest unanswered reviewer; more than one is named together, since one fix answers them all.
            String why = mine.feedback().map(left -> left.others().isEmpty() ? left.from() + " requested changes" : people(left) + " left review feedback")
                    .or(() -> mine.review().by().stream().findFirst().map(by -> by + " requested changes")).orElse("Changes requested on your change");
            return Optional.of(saying(item(mine.ref(), Reason.ASKED, Action.REPLY, mine.title(), info, mine.feedback().map(Feedback::at).or(info::at), Optional.empty(), size,
                    Optional.empty()), why));
        }
        // Feedback cleared with Got it stays out until someone writes again.
        Optional<Feedback> feedback = mine.feedback().filter(left -> !settings.cleared(mine.ref(), left.at()));
        if (feedback.isPresent()) {
            Feedback left = feedback.orElseThrow();
            return Optional.of(saying(item(mine.ref(), Reason.ASKED, Action.REPLY, mine.title(), info, Optional.of(left.at()), Optional.empty(), size,
                    Optional.of(left.from())), people(left) + " left review feedback"));
        }
        if (failing) {
            int count = mine.failingChecks().size();
            String why = count > 1 ? count + " checks failed on your last push" : "A check failed on your last push";
            return Optional.of(saying(item(mine.ref(), Reason.UNFINISHED, Action.RERUN, mine.title(), info, mine.since(), Optional.empty(), size, Optional.empty()), why));
        }
        if (conflicts(mine)) {
            return Optional.of(saying(item(mine.ref(), Reason.UNFINISHED, Action.OPEN, mine.title(), info, mine.since(), Optional.empty(), size, Optional.empty()),
                    "Conflicts with its base branch"));
        }
        if (mine.draft()) {
            return mine.ci().filter("passing"::equals)
                    .map(ignored -> saying(item(mine.ref(), Reason.UNFINISHED, Action.MARK_READY, mine.title(), info, mine.since(), Optional.empty(), size, Optional.empty()),
                            "Your draft; checks pass"));
        }
        // One already in the merge queue waits on the queue, not on the user.
        boolean ready = mine.review().decision().filter("approved"::equals).isPresent() && !mine.mergeBlocked() && !mine.queued() && mine.mergeable().orElse(true);
        // Failing checks were handled above; the line says what the checks show, so running ones never read as passed.
        String why = switch (mine.ci().orElse("none")) {
            case "passing" -> "Approved, and checks pass";
            case "pending" -> "Approved; checks are running";
            default -> "Approved; ready to merge";
        };
        return Optional.of(ready).filter(Boolean::booleanValue)
                .map(ignored -> saying(item(mine.ref(), Reason.UNFINISHED, Action.MERGE, mine.title(), info, mine.since(), Optional.empty(), size, Optional.empty()), why));
    }

    /** What else the user's own pull request needs beside the step {@code yours} gave it, which the same fix takes care of. */
    static List<Action> also(Mine mine, Action step)
    {
        ImmutableList.Builder<Action> also = ImmutableList.builder();
        if (step == Action.REPLY && failing(mine)) {
            also.add(Action.RERUN);
        }
        if ((step == Action.REPLY || step == Action.RERUN) && conflicts(mine)) {
            also.add(Action.OPEN);
        }
        return also.build();
    }

    private static boolean failing(Mine mine)
    {
        return mine.ci().filter("failing"::equals).isPresent();
    }

    private static boolean conflicts(Mine mine)
    {
        return !mine.draft() && mine.mergeable().filter(mergeable -> !mergeable).isPresent();
    }

    private static String people(Feedback left)
    {
        return switch (left.others().size()) {
            case 0 -> left.from();
            case 1 -> left.from() + " and " + left.others().getFirst();
            default -> left.from() + " and " + left.others().size() + " others";
        };
    }

    /** The next ready item of an Epic, the planned group of work it belongs to. */
    private static Candidate ready(EpicEntry epic, Ready ready, RefInfo info, Context context)
    {
        Terms terms = new Terms().add(30, "Next in " + epic.title());
        if (ready.unblocks() > 0) {
            terms.add(10, ready.unblocks() == 1 ? "Unblocks one more item" : "Unblocks " + ready.unblocks() + " more items");
        }
        return score(item(ready.ref(), Reason.UNFINISHED, Action.START, ready.title(), info, Optional.empty(), area(ready.ref(), info, context), Optional.empty(),
                Optional.empty()), terms, context);
    }

    /**
     * Someone else's pull request or an open issue nobody asked the user about: a focus pick in one of their areas, or, for a small change
     * linked to their work, an explore pick.
     */
    private static Optional<Candidate> other(Other other, Context context, Set<String> resting, Map<String, Integer> busiest)
    {
        String area = area(other, context);
        RefInfo info = new RefInfo(other.at(), other.target().workspaceId(), other.target());
        Optional<Size> size = other.lines().map(Size::of);
        // A change is reviewed; an issue nobody took is looked at.
        Action action = other.target().kind() == AgendaTarget.Kind.PULL ? Action.REVIEW : Action.OPEN;
        if (profileArea(area, context.profile()).isPresent()) {
            // The focus term itself is the base of a focus pick; score adds it.
            return Optional.of(score(item(other.ref(), Reason.FOCUS, action, other.title(), info, other.at(), Optional.of(area), size, other.author()), new Terms(), context));
        }
        if (busiest.containsKey(area)) {
            // A cold start has no focus of its own yet: the watched repositories' busiest areas stand in, at half an area's points.
            int top = busiest.values().stream().mapToInt(Integer::intValue).max().orElse(1);
            return Optional.of(score(item(other.ref(), Reason.FOCUS, action, other.title(), info, other.at(), Optional.of(area), size, other.author()),
                    new Terms().add((20 + Math.round(20f * busiest.get(area) / top)) / 2, busiest.get(area) + " open changes in " + folder(area)), context));
        }
        if (size.filter(Size.S::equals).isEmpty() || resting.contains(area)) {
            return Optional.empty();
        }
        return link(other, area, context).map(found -> explore(other, area, found, context));
    }

    private static Candidate explore(Other other, String area, Link link, Context context)
    {
        return score(new AgendaItem(other.ref(), Reason.EXPLORE, Action.REVIEW, other.title(), "", other.at(), other.target().workspaceId(), other.target(), Optional.empty(),
                Optional.of(area), other.lines().map(Size::of), other.author(), Optional.empty(), Optional.of(link.kind())), new Terms().add(30, link.why()), context);
    }

    /** A small change that would be the user's first step in a part of one of their aims, which can be the day's explore pick though they work in the area. */
    private static Optional<Candidate> firstStep(Other other, Context context, Set<String> resting)
    {
        String area = area(other, context);
        if (other.lines().map(Size::of).filter(Size.S::equals).isEmpty() || resting.contains(area)) {
            return Optional.empty();
        }
        return Optional.ofNullable(context.firstSteps().get(other.ref())).map(part -> {
            String why = other.lines().orElseThrow() + " lines in " + part + ", a part of your aim that is new to you";
            Candidate found = explore(other, area, new Link(AgendaItem.Explore.AIM, why), context);
            return new Candidate(saying(found.item(), why), found.points());
        });
    }

    private static String area(Other other, Context context)
    {
        return Optional.ofNullable(context.areas().get(other.ref())).orElse(other.repo());
    }

    private record Link(AgendaItem.Explore kind, String why) {}

    /** The areas with the most open changes by others outside the user's own, the busiest three, with how many each has. */
    private static Map<String, Integer> busiest(AgendaSnapshot snapshot, Context context)
    {
        Map<String, Integer> open = new HashMap<>();
        snapshot.others().stream().filter(other -> other.target().kind() == AgendaTarget.Kind.PULL).forEach(other -> open.merge(area(other, context), 1, Integer::sum));
        return open.entrySet().stream()
                .filter(entry -> profileArea(entry.getKey(), context.profile()).isEmpty())
                .sorted(Map.Entry.<String, Integer>comparingByValue().reversed().thenComparing(Map.Entry.comparingByKey()))
                .limit(BUSIEST_AREAS)
                .collect(toImmutableMap(Map.Entry::getKey, Map.Entry::getValue));
    }

    /** What links a small change outside the user's areas to their work: the day's proposal first, then a neighboring area, its author, an aim, an area they left. */
    private static Optional<Link> link(Other other, String area, Context context)
    {
        int lines = other.lines().orElseThrow();
        return Optional.ofNullable(context.profile().explore().get(area)).map(why -> new Link(AgendaItem.Explore.PROPOSED, why))
                .or(() -> sibling(area, context.profile())
                        .map(next -> new Link(AgendaItem.Explore.SIBLING, lines + " lines in " + folder(area) + ", next to your " + last(folder(next.key())) + " work")))
                .or(() -> other.author().filter(login -> context.reviewed().getOrDefault(login.toLowerCase(Locale.ROOT), 0) >= OFTEN_REVIEWED)
                        .map(login -> new Link(AgendaItem.Explore.AUTHOR, lines + " lines by " + login + ", whose changes you often review")))
                .or(() -> context.settings().aim(Optional.of(area)).map(aim -> new Link(AgendaItem.Explore.AIM, lines + " lines in " + folder(area) + ", one of your aims")))
                .or(() -> faded(area, context).map(weeks -> new Link(AgendaItem.Explore.FADED, folder(area) + " was your focus " + weeks + " weeks ago")));
    }

    /** The weeks since the user last worked in an area they reached Contributor in, when that was before the profile's window and within 90 days. */
    private static Optional<Long> faded(String area, Context context)
    {
        return Optional.ofNullable(context.growth().get(area))
                .filter(grown -> grown.level().compareTo(AreaGrowth.Level.CONTRIBUTOR) >= 0)
                .map(grown -> Duration.between(grown.last(), context.now()))
                .filter(since -> since.compareTo(FADED_AFTER) >= 0 && since.compareTo(FADED_WITHIN) < 0)
                .map(since -> since.toDays() / 7);
    }

    /** One of the user's areas under the same container as this one, the busiest first. */
    private static Optional<AreaProfile.Area> sibling(String area, AreaProfile profile)
    {
        int colon = area.indexOf(':');
        int slash = area.indexOf('/', colon + 1);
        if (colon < 0 || slash < 0) {
            return Optional.empty();
        }
        String container = area.substring(0, slash + 1);
        return profile.areas().stream().filter(each -> each.key().startsWith(container) && !each.key().equals(area)).findFirst();
    }

    /**
     * One change a size above the user's usual in an area of theirs where they are a Regular or above, for the week's look-back: the best
     * that is not on the list, as a focus pick would rank it.
     */
    static Optional<AgendaItem> stepUp(AgendaSnapshot snapshot, Context context, List<AgendaItem> list)
    {
        if (!context.settings().personalized()) {
            return Optional.empty();
        }
        Set<String> listed = list.stream().map(AgendaItem::ref).collect(toImmutableSet());
        return snapshot.others().stream()
                .filter(other -> !listed.contains(other.ref()))
                .flatMap(other -> stepUp(other, context).stream())
                .max(comparingInt(Candidate::points))
                .map(Candidate::item);
    }

    private static Optional<Candidate> stepUp(Other other, Context context)
    {
        String area = area(other, context);
        Optional<Size> size = other.lines().map(Size::of);
        if (size.isEmpty() || profileArea(area, context.profile()).isEmpty() || context.settings().muted().contains(area)) {
            return Optional.empty();
        }
        return Optional.ofNullable(context.growth().get(area))
                .filter(grown -> grown.level().compareTo(AreaGrowth.Level.REGULAR) >= 0)
                .flatMap(AreaGrowth::usualSize)
                .filter(usual -> usual.ordinal() + 1 == size.get().ordinal())
                .map(usual -> {
                    RefInfo info = new RefInfo(other.at(), other.target().workspaceId(), other.target());
                    Candidate ranked = score(item(other.ref(), Reason.FOCUS, Action.REVIEW, other.title(), info, other.at(), Optional.of(area), size, other.author()),
                            new Terms(), context);
                    AgendaItem item = ranked.item();
                    // Ranked as a focus pick, it says what makes it a step.
                    return new Candidate(new AgendaItem(item.ref(), item.reason(), item.action(), item.title(), "One size above your usual " + folder(area) + " work",
                            item.at(), item.workspaceId(), item.target(), item.where(), item.area(), item.size(), item.author(), Optional.empty(), Optional.empty()),
                            ranked.points());
                });
    }

    /** Areas where two explore picks of the last 14 days were left unfinished, which rest until then. */
    static Set<String> resting(PickSettings settings, Instant now, List<AgendaDay> earlier)
    {
        Instant after = settings.forgetBefore().filter(at -> at.isAfter(now.minus(FEEDBACK))).orElse(now.minus(FEEDBACK));
        List<AgendaDay> recent = earlier.stream().filter(day -> !day.generatedAt().isBefore(after)).toList();
        // A pick finished on any of those lists, by its facts or the user's mark, was taken; one kept for another day counts once.
        Set<String> finished = recent.stream()
                .flatMap(day -> Stream.concat(day.finished().stream(),
                        day.marks().entrySet().stream().filter(mark -> mark.getValue() == AgendaDay.Mark.DONE).map(Map.Entry::getKey)))
                .collect(toImmutableSet());
        Map<String, Set<String>> ignored = new HashMap<>();
        recent.forEach(day -> day.items().stream()
                .filter(item -> item.reason() == Reason.EXPLORE && !finished.contains(item.ref()))
                .forEach(item -> item.area().ifPresent(area -> ignored.computeIfAbsent(area, ignoredArea -> new HashSet<>()).add(item.ref()))));
        return ignored.entrySet().stream().filter(entry -> entry.getValue().size() >= IGNORED_EXPLORES).map(Map.Entry::getKey).collect(toImmutableSet());
    }

    /** The terms every candidate can earn besides its own, then the total. */
    private static Candidate score(AgendaItem item, Terms terms, Context context)
    {
        if (item.size().filter(Size.S::equals).isPresent() && context.freeHours() < 2) {
            terms.add(5, "Small, for a short day");
        }
        if (item.at().filter(at -> at.isAfter(context.since())).isPresent()) {
            terms.add(10, "New since you last looked");
        }
        if (context.settings().personalized()) {
            item.area().ifPresent(area -> areaTerms(area, terms, context));
        }
        terms.add(-15 * stale(item, context.earlier()), "Shown before, nothing changed");
        if (kept(item, context.earlier())) {
            terms.add(KEPT, "You kept it for today");
        }
        return new Candidate(new AgendaItem(item.ref(), item.reason(), item.action(), item.title(), terms.why(), item.at(), item.workspaceId(), item.target(), item.where(),
                item.area(), item.size(), item.author(), item.upNextOf(), item.explore()), terms.total());
    }

    private static void areaTerms(String area, Terms terms, Context context)
    {
        List<AreaProfile.Area> areas = context.profile().areas();
        String folder = folder(area);
        profileArea(area, context.profile()).ifPresent(found -> {
            double top = areas.getFirst().share();
            int share = top <= 0 ? 0 : (int) Math.round(20 * found.share() / top);
            boolean busiest = areas.getFirst().key().equals(area);
            int reviews = found.counts().entrySet().stream().filter(entry -> REVIEWS.contains(entry.getKey())).mapToInt(Map.Entry::getValue).sum();
            terms.add(20 + share, busiest ? "In " + folder + ", your busiest area"
                    : reviews > 0 ? "You reviewed " + reviews + " changes in " + folder + " lately" : "In " + folder + ", one of your areas");
            AreaGrowth.Level level = Optional.ofNullable(context.growth().get(area)).map(AreaGrowth::level).orElse(AreaGrowth.Level.NEW);
            if (found.trend() == AreaProfile.Trend.RISING && level.compareTo(AreaGrowth.Level.CONTRIBUTOR) >= 0) {
                terms.add(5, folder + " is growing");
            }
        });
        if (context.settings().aim(Optional.of(area)).isPresent()) {
            terms.add(10, "In " + folder + ", one of your aims");
        }
        Instant after = context.now().minus(FEEDBACK);
        if (context.settings().less().stream().anyMatch(less -> less.area().filter(area::equals).isPresent() && less.at().isAfter(after))) {
            terms.add(-20, "You asked for less like this");
        }
    }

    /** Whether the last list set this pick aside for the next day, as Tomorrow and the recap's Keep for tomorrow do. */
    private static boolean kept(AgendaItem item, List<AgendaDay> earlier)
    {
        return earlier.stream().findFirst().filter(day -> day.marks().get(item.ref()) == AgendaDay.Mark.TOMORROW).isPresent();
    }

    /** The earlier days that showed this pick open, unmarked, with nothing new on it since. */
    private static int stale(AgendaItem item, List<AgendaDay> earlier)
    {
        return (int) earlier.stream()
                .filter(day -> !day.marks().containsKey(item.ref()) && day.items().stream().anyMatch(each -> each.ref().equals(item.ref())))
                .filter(day -> item.at().filter(at -> at.isAfter(day.generatedAt())).isEmpty())
                .count();
    }

    private static Optional<AreaProfile.Area> profileArea(String area, AreaProfile profile)
    {
        return profile.areas().stream().filter(each -> each.key().equals(area)).findFirst();
    }

    /** A placed pull request's area; else its repository, as for an issue or ticket; nothing for work without one. */
    private static Optional<String> area(String ref, RefInfo info, Context context)
    {
        return Optional.ofNullable(context.areas().get(ref)).or(info.target()::repo);
    }

    /** The item with the line it shows before any points are added. */
    private static AgendaItem saying(AgendaItem item, String why)
    {
        return new AgendaItem(item.ref(), item.reason(), item.action(), item.title(), why, item.at(), item.workspaceId(), item.target(), item.where(), item.area(),
                item.size(), item.author(), item.upNextOf(), item.explore());
    }

    private static AgendaItem item(String ref, Reason reason, Action action, String title, RefInfo info, Optional<Instant> at, Optional<String> area, Optional<Size> size,
            Optional<String> author)
    {
        return new AgendaItem(ref, reason, action, title, "", at, info.workspaceId(), info.target(), info.where(), area, size, author, Optional.empty(), Optional.empty());
    }

    /** The folder an area key names, or its repository's own name for a whole repository. */
    static String folder(String area)
    {
        int colon = area.indexOf(':');
        return colon >= 0 ? area.substring(colon + 1) : area.substring(area.indexOf('/') + 1);
    }

    private static String last(String folder)
    {
        return folder.substring(folder.lastIndexOf('/') + 1);
    }

    /** A candidate's points as terms, so its why line names the largest; the first term wins a tie. */
    private static final class Terms
    {
        private final List<Term> terms = new ArrayList<>();

        Terms add(int points, String why)
        {
            if (points != 0) {
                terms.add(new Term(points, why));
            }
            return this;
        }

        int total()
        {
            return terms.stream().mapToInt(Term::points).sum();
        }

        String why()
        {
            return terms.stream().max(comparingInt(Term::points)).map(Term::why).orElse("");
        }
    }

    private record Term(int points, String why) {}
}
