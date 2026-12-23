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
import io.github.shiftinglabs.shifting.app.activity.AreaGrowth;
import io.github.shiftinglabs.shifting.app.activity.AreaProfile;
import io.github.shiftinglabs.shifting.app.agenda.AgendaSnapshot.Ask;
import io.github.shiftinglabs.shifting.app.agenda.AgendaSnapshot.EpicEntry;
import io.github.shiftinglabs.shifting.app.agenda.AgendaSnapshot.Mine;
import io.github.shiftinglabs.shifting.app.agenda.AgendaSnapshot.Other;
import io.github.shiftinglabs.shifting.app.agenda.AgendaSnapshot.RefInfo;
import io.github.shiftinglabs.shifting.core.domain.Activity;
import io.github.shiftinglabs.shifting.core.domain.AgendaCalendar;
import io.github.shiftinglabs.shifting.core.domain.AgendaDay;
import io.github.shiftinglabs.shifting.core.domain.AgendaItem;
import io.github.shiftinglabs.shifting.core.domain.AgendaItem.Action;
import io.github.shiftinglabs.shifting.core.domain.AgendaItem.Reason;
import io.github.shiftinglabs.shifting.core.domain.AgendaTarget;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

class TestPicks
{
    private static final Instant NOW = Instant.parse("2026-11-13T09:00:00Z");
    private static final Instant SINCE = NOW.minus(Duration.ofDays(1));
    private static final String STORAGE = "owner/repo:plugin/storage";
    private static final String CATALOG = "owner/repo:plugin/catalog";
    private static final String METASTORE = "owner/repo:plugin/metastore";
    private static final AreaProfile PROFILE = new AreaProfile(Optional.empty(), ImmutableList.of(
            new AreaProfile.Area("owner/repo", Optional.of("plugin/storage"), Optional.empty(), 0.42, AreaProfile.Trend.RISING,
                    ImmutableMap.of(Activity.Verb.REVIEWED, 17), ImmutableList.of()),
            new AreaProfile.Area("owner/repo", Optional.of("plugin/catalog"), Optional.empty(), 0.21, AreaProfile.Trend.STEADY,
                    ImmutableMap.of(Activity.Verb.REVIEWED, 3), ImmutableList.of())), ImmutableMap.of());
    // The sample day leaves four slots to picks; what asks something of the user waits in Decide.
    private static final Picks.Slots DAY = new Picks.Slots(4, true);

    private final Map<String, RefInfo> refs = new LinkedHashMap<>();
    private final Map<String, String> areas = new LinkedHashMap<>();
    private final Map<String, String> firstSteps = new LinkedHashMap<>();

    @Test
    void unfinishedWorkComesFirstThenFocusWithinTheCaps()
    {
        List<Picks.Candidate> candidates = Picks.candidates(day(), context(PickSettings.DEFAULT, ImmutableList.of()));

        List<AgendaItem> list = Picks.fill(ImmutableList.of(), ImmutableSet.of(), ImmutableSet.of(), candidates, DAY);

        assertThat(list).extracting(AgendaItem::ref, AgendaItem::reason, AgendaItem::action).containsExactly(
                tuple("work:w22", Reason.UNFINISHED, AgendaItem.Action.START),
                // #102 is riley's second focus pick and #104 would be a third open pick in plugin/storage.
                tuple("pr:owner/repo#101", Reason.FOCUS, AgendaItem.Action.REVIEW),
                tuple("pr:owner/repo#103", Reason.FOCUS, AgendaItem.Action.REVIEW),
                tuple("pr:owner/repo#105", Reason.EXPLORE, AgendaItem.Action.REVIEW));
        assertThat(list).extracting(AgendaItem::why).containsExactly(
                "Next in Snapshot metadata",
                "In plugin/storage, your busiest area",
                "In plugin/storage, your busiest area",
                "40 lines in plugin/metastore, next to your storage work");
        assertThat(list.get(1).size()).contains(AgendaItem.Size.M);
        assertThat(list.get(1).area()).contains(STORAGE);
        assertThat(list.getLast().explore()).contains(AgendaItem.Explore.SIBLING);
    }

    @Test
    void aStepUpIsOneSizeAboveTheUsualInAnAreaTheUserIsStrongIn()
    {
        AgendaSnapshot snapshot = day();
        Picks.Context context = context(PickSettings.DEFAULT, ImmutableList.of(),
                ImmutableMap.of(STORAGE, grown(STORAGE, AreaGrowth.Level.REGULAR, NOW, Optional.of(AgendaItem.Size.S))), ImmutableMap.of());
        List<AgendaItem> list = Picks.fill(ImmutableList.of(), ImmutableSet.of(), ImmutableSet.of(), Picks.candidates(snapshot, context), DAY);

        // The user usually finishes S work in plugin/storage; #101 and #103 are M but already on the list, so the step up is #104.
        assertThat(Picks.stepUp(snapshot, context, list)).hasValueSatisfying(step -> {
            assertThat(step.ref()).isEqualTo("pr:owner/repo#104");
            assertThat(step.reason()).isEqualTo(Reason.FOCUS);
            assertThat(step.why()).isEqualTo("One size above your usual plugin/storage work");
        });
        // Not yet a Regular there, or no usual size: no step up.
        assertThat(Picks.stepUp(snapshot, context(PickSettings.DEFAULT, ImmutableList.of(),
                ImmutableMap.of(STORAGE, grown(STORAGE, AreaGrowth.Level.CONTRIBUTOR, NOW, Optional.of(AgendaItem.Size.S))), ImmutableMap.of()), list)).isEmpty();
        assertThat(Picks.stepUp(snapshot, context(PickSettings.DEFAULT, ImmutableList.of()), list)).isEmpty();
    }

    @Test
    void anOpenIssueNobodyTookInAnAreaOfTheUsersIsAFocusPickToOpen()
    {
        AgendaSnapshot day = day();
        List<Other> others = ImmutableList.<Other>builder().addAll(day.others()).add(issue(77, "kai", STORAGE), issue(78, "kai", "owner/repo:docs/site")).build();
        AgendaSnapshot snapshot = new AgendaSnapshot(day.overview(), day.changes(), day.mine(), day.tasks(), day.asks(), day.epics(), day.history(), others, refs);

        List<Picks.Candidate> candidates = Picks.candidates(snapshot, context(PickSettings.DEFAULT, ImmutableList.of()));

        assertThat(candidates).filteredOn(candidate -> candidate.item().ref().equals("issue:ws1:owner/repo#77")).singleElement().satisfies(candidate -> {
            assertThat(candidate.item().reason()).isEqualTo(Reason.FOCUS);
            assertThat(candidate.item().action()).isEqualTo(AgendaItem.Action.OPEN);
            assertThat(candidate.item().target().kind()).isEqualTo(AgendaTarget.Kind.ISSUE);
            assertThat(candidate.item().size()).isEmpty();
        });
        // An issue has no size, so it is never the day's small explore pick.
        assertThat(candidates).extracting(candidate -> candidate.item().ref()).doesNotContain("issue:ws1:owner/repo#78");
    }

    @Test
    void aColdStartTakesFocusFromTheBusiestWatchedAreasAtHalfThePoints()
    {
        AgendaSnapshot snapshot = day();
        // Nine actions in one area are too few to explore from.
        AreaProfile cold = new AreaProfile(Optional.empty(), ImmutableList.of(withActions(PROFILE.areas().getFirst(), 9)), ImmutableMap.of());

        List<Picks.Candidate> candidates = Picks.candidates(snapshot,
                new Picks.Context(cold, areas, ImmutableMap.of(), ImmutableMap.of(), PickSettings.DEFAULT, ImmutableMap.of(), SINCE, NOW, 24, ImmutableList.of()));

        // Outside the user's one area, plugin/metastore has two open changes and plugin/catalog one: half of 20 + 20, and of 20 + 10.
        assertThat(candidates).filteredOn(candidate -> candidate.item().ref().equals("pr:owner/repo#105")).singleElement().satisfies(candidate -> {
            assertThat(candidate.item().reason()).isEqualTo(Reason.FOCUS);
            assertThat(candidate.item().why()).isEqualTo("2 open changes in plugin/metastore");
            assertThat(candidate.points()).isEqualTo(20);
        });
        assertThat(candidates).filteredOn(candidate -> candidate.item().ref().equals("pr:owner/repo#107")).singleElement()
                .satisfies(candidate -> assertThat(candidate.points()).isEqualTo(15));
        assertThat(candidates).extracting(candidate -> candidate.item().reason()).doesNotContain(Reason.EXPLORE);
    }

    @Test
    void exploreAlsoFollowsWhomTheUserReviewsAndAreasTheyLeft()
    {
        AgendaSnapshot base = day();
        // Away from the user's areas and from any container of theirs.
        List<Other> others = ImmutableList.of(
                other(201, "riley", 30, "owner/repo:docs/guides"),
                other(202, "kai", 20, "owner/repo:core/planner"),
                other(203, "kai", 20, "owner/repo:core/parser"),
                other(204, "sam", 20, "owner/repo:docs/site"));
        AgendaSnapshot snapshot = new AgendaSnapshot(base.overview(), base.changes(), base.mine(), base.tasks(), base.asks(), base.epics(), base.history(), others, refs);
        Map<String, AreaGrowth> growth = ImmutableMap.of(
                "owner/repo:core/planner", grown("owner/repo:core/planner", AreaGrowth.Level.CONTRIBUTOR, NOW.minus(Duration.ofDays(35))),
                "owner/repo:core/parser", grown("owner/repo:core/parser", AreaGrowth.Level.CONTRIBUTOR, NOW.minus(Duration.ofDays(120))));

        // The day's naming proposed docs/site, with its reason.
        AreaProfile profile = new AreaProfile(Optional.empty(), PROFILE.areas(), ImmutableMap.of("owner/repo:docs/site", "Documents the storage settings you work on"));
        List<Picks.Candidate> candidates = Picks.candidates(snapshot,
                new Picks.Context(profile, areas, growth, ImmutableMap.of("riley", 3, "sam", 2), PickSettings.DEFAULT, ImmutableMap.of(), SINCE, NOW, 24, ImmutableList.of()));

        // sam's two reviewed changes are not often, and core/parser was left too long ago.
        assertThat(candidates).filteredOn(candidate -> candidate.item().reason() == Reason.EXPLORE)
                .extracting(candidate -> candidate.item().ref(), candidate -> candidate.item().explore().orElseThrow(), candidate -> candidate.item().why())
                .containsExactly(
                        tuple("pr:owner/repo#201", AgendaItem.Explore.AUTHOR, "30 lines by riley, whose changes you often review"),
                        tuple("pr:owner/repo#202", AgendaItem.Explore.FADED, "core/planner was your focus 5 weeks ago"),
                        tuple("pr:owner/repo#204", AgendaItem.Explore.PROPOSED, "Documents the storage settings you work on"));
    }

    @Test
    void aSmallFirstStepInAnAimIsTheDaysExplorePick()
    {
        PickSettings aiming = new PickSettings(ImmutableList.of(new Aim(CATALOG, "Know the catalog", ImmutableList.of()), new Aim("owner/repo:docs/site", "Write good guides",
                ImmutableList.of())), ImmutableList.of(), true, ImmutableList.of(), Optional.empty(), ImmutableList.of(), ImmutableList.of(), ImmutableList.of());
        AgendaSnapshot base = day();
        List<Other> others = ImmutableList.<Other>builder().addAll(base.others()).add(other(110, "noa", 30, CATALOG), other(111, "ola", 300, CATALOG),
                other(112, "pia", 20, "owner/repo:docs/site")).build();
        AgendaSnapshot snapshot = new AgendaSnapshot(base.overview(), base.changes(), base.mine(), base.tasks(), base.asks(), base.epics(), base.history(), others, refs);
        firstSteps.put("pr:owner/repo#110", "Views");
        firstSteps.put("pr:owner/repo#111", "Views");

        List<Picks.Candidate> candidates = Picks.candidates(snapshot, context(aiming, ImmutableList.of()));

        // Only the small change is a first step for a day; the large one stays a focus pick, and an aim outside the user's areas links its small change.
        assertThat(candidates).filteredOn(candidate -> candidate.item().explore().filter(AgendaItem.Explore.AIM::equals).isPresent())
                .extracting(candidate -> candidate.item().ref(), candidate -> candidate.item().why())
                .containsExactlyInAnyOrder(
                        tuple("pr:owner/repo#110", "30 lines in Views, a part of your aim that is new to you"),
                        tuple("pr:owner/repo#112", "20 lines in docs/site, one of your aims"));
        List<AgendaItem> list = Picks.fill(ImmutableList.of(), ImmutableSet.of(), ImmutableSet.of(), candidates, new Picks.Slots(5, true));
        assertThat(list).extracting(AgendaItem::ref).doesNotHaveDuplicates();
        assertThat(list).filteredOn(item -> item.reason() == Reason.EXPLORE).singleElement().satisfies(item -> assertThat(item.ref()).isEqualTo("pr:owner/repo#110"));
        assertThat(Picks.best(candidates)).extracting(AgendaItem::ref).startsWith("pr:owner/repo#110");
        // An area whose explore picks were left twice rests from first steps too.
        AgendaItem left = list.stream().filter(item -> item.reason() == Reason.EXPLORE).findFirst().orElseThrow();
        AgendaItem another = candidates.stream().map(Picks.Candidate::item).filter(item -> item.ref().equals("pr:owner/repo#111")).findFirst().orElseThrow();
        AgendaItem second = new AgendaItem(another.ref(), Reason.EXPLORE, another.action(), another.title(), "", another.at(), another.workspaceId(), another.target(),
                another.where(), another.area(), another.size(), another.author(), Optional.empty(), Optional.empty());
        List<AgendaDay> leftTwice = ImmutableList.of(earlierDay(left, NOW.minus(Duration.ofDays(1))), earlierDay(second, NOW.minus(Duration.ofDays(2))));
        assertThat(Picks.candidates(snapshot, context(aiming, leftTwice)))
                .extracting(candidate -> candidate.item().ref() + candidate.item().reason()).doesNotContain("pr:owner/repo#110EXPLORE");
    }

    @Test
    void aShownPickKeepsItsPlaceAndItsSlotSoAFullDayEnds()
    {
        List<Picks.Candidate> candidates = Picks.candidates(day(), context(PickSettings.DEFAULT, ImmutableList.of()));
        List<AgendaItem> first = Picks.fill(ImmutableList.of(), ImmutableSet.of(), ImmutableSet.of(), candidates, DAY);

        // #101 was reviewed and #103 set aside: the day's four slots stay taken, so nothing comes in their place.
        Set<String> handled = ImmutableSet.of("pr:owner/repo#101", "pr:owner/repo#103");
        assertThat(Picks.fill(first, handled, ImmutableSet.of("pr:owner/repo#101"), candidates, DAY)).isEqualTo(first);

        // A day that grew to five slots has one free: #101's finish gets its Up next there, ten points nearer in the same area.
        Picks.Slots wider = new Picks.Slots(5, true);
        List<AgendaItem> next = Picks.fill(first, ImmutableSet.of("pr:owner/repo#101"), ImmutableSet.of("pr:owner/repo#101"), candidates, wider);

        assertThat(next).extracting(AgendaItem::ref).containsExactly("work:w22", "pr:owner/repo#101", "pr:owner/repo#102", "pr:owner/repo#103", "pr:owner/repo#105");
        assertThat(next.get(2).upNextOf()).contains("pr:owner/repo#101");
        // A second fill gives the same finish no second Up next.
        assertThat(Picks.fill(next, ImmutableSet.of("pr:owner/repo#101"), ImmutableSet.of("pr:owner/repo#101"), candidates, wider)).isEqualTo(next);
    }

    @Test
    void theDaysSizeFollowsTheFreeHours()
    {
        assertThat(Picks.slots(Optional.empty(), true, true)).isEqualTo(new Picks.Slots(5, true));
        assertThat(Picks.slots(Optional.of(calendar(false, "09:00", "12:00")), true, true)).isEqualTo(new Picks.Slots(3, true));
        assertThat(Picks.slots(Optional.of(calendar(false, "09:00", "10:30")), true, true)).isEqualTo(new Picks.Slots(2, false));
        // Explore needs a profile that knows two areas and 20 actions; a day off or an all-day event takes no picks.
        assertThat(Picks.slots(Optional.empty(), true, false).explore()).isFalse();
        assertThat(PROFILE.known()).isTrue();
        assertThat(new AreaProfile(Optional.empty(), ImmutableList.of(withActions(PROFILE.areas().getFirst(), 10), withActions(PROFILE.areas().get(1), 9)), ImmutableMap.of())
                .known()).isFalse();
        assertThat(new AreaProfile(Optional.empty(), ImmutableList.of(withActions(PROFILE.areas().getFirst(), 40)), ImmutableMap.of()).known()).isFalse();
        assertThat(Picks.slots(Optional.of(calendar(true, "09:00", "18:00")), true, true)).isEqualTo(new Picks.Slots(0, false));
        assertThat(Picks.slots(Optional.empty(), false, true)).isEqualTo(new Picks.Slots(0, false));

        // A day off takes no picks; what waits on the user is in Decide.
        List<Picks.Candidate> candidates = Picks.candidates(day(), context(PickSettings.DEFAULT, ImmutableList.of()));
        assertThat(Picks.fill(ImmutableList.of(), ImmutableSet.of(), ImmutableSet.of(), candidates, Picks.slots(Optional.empty(), false, true))).isEmpty();
    }

    @Test
    void aPullRequestNobodyTouchedForTwoMonthsOrMarkedNotInterestedMakesNoPick()
    {
        AgendaSnapshot day = day();
        Other idle = new Other("pr:owner/repo#108", AgendaTarget.pull(108, "owner/repo", 108, Optional.of("ws1")), "Change 108", Optional.of("riley"), Optional.of(30),
                Optional.of(NOW.minus(Picks.IDLE).minusSeconds(1)), ImmutableList.of());
        areas.put(idle.ref(), STORAGE);
        AgendaSnapshot withIdle = new AgendaSnapshot(day.overview(), day.changes(), day.mine(), day.tasks(), day.asks(), day.epics(), day.history(),
                ImmutableList.<Other>builder().addAll(day.others()).add(idle).build(), day.refs());
        PickSettings dismissed = new PickSettings(ImmutableList.of(), ImmutableList.of(), true, ImmutableList.of(), Optional.empty(), ImmutableList.of(),
                ImmutableList.of(), ImmutableList.of(new PickSettings.Dismissed("pr:owner/repo#101", NOW)));

        assertThat(Picks.candidates(withIdle, context(dismissed, ImmutableList.of()))).extracting(candidate -> candidate.item().ref())
                .contains("pr:owner/repo#103").doesNotContain("pr:owner/repo#108", "pr:owner/repo#101");
    }

    @Test
    void theUsersFeedbackShapesFocusAndExplore()
    {
        // A muted area makes no focus pick; a "less like this" sinks another area's under the bar.
        PickSettings settings = new PickSettings(ImmutableList.of(), ImmutableList.of(STORAGE, "owner/docs"), true,
                ImmutableList.of(new PickSettings.Less("pr:owner/repo#90", "Bump client dependencies", Optional.of(CATALOG), NOW.minus(Duration.ofDays(2)))),
                Optional.empty(), ImmutableList.of(), ImmutableList.of(), ImmutableList.of());
        List<Picks.Candidate> candidates = Picks.candidates(day(), context(settings, ImmutableList.of()));
        assertThat(candidates).extracting(candidate -> candidate.item().ref()).doesNotContain("pr:owner/repo#101", "pr:owner/repo#103");
        assertThat(candidates).filteredOn(candidate -> candidate.item().ref().equals("pr:owner/repo#107")).singleElement()
                .satisfies(candidate -> assertThat(candidate.points()).isLessThan(Picks.BAR));

        // Two ignored explore picks rest their area for 14 days, and personalization off makes neither kind.
        List<AgendaDay> earlier = ImmutableList.of(shownExplore(NOW.minus(Duration.ofDays(1))), shownExplore(NOW.minus(Duration.ofDays(2))));
        assertThat(Picks.candidates(day(), context(PickSettings.DEFAULT, earlier))).extracting(candidate -> candidate.item().reason()).doesNotContain(Reason.EXPLORE);
        PickSettings off = new PickSettings(ImmutableList.of(), ImmutableList.of(), false, ImmutableList.of(), Optional.empty(), ImmutableList.of(), ImmutableList.of(),
                ImmutableList.of());
        assertThat(Picks.candidates(day(), context(off, ImmutableList.of()))).extracting(candidate -> candidate.item().reason())
                .doesNotContain(Reason.FOCUS, Reason.EXPLORE);
    }

    @Test
    void onlyExplorePicksLeftUnfinishedRestTheirArea()
    {
        AgendaDay first = shownExplore(NOW.minus(Duration.ofDays(2)));
        AgendaDay second = shownExplore(NOW.minus(Duration.ofDays(1)));
        assertThat(reasons(ImmutableList.of(second, first))).doesNotContain(Reason.EXPLORE);
        // One explore pick kept for a second day was left once, not twice.
        assertThat(reasons(ImmutableList.of(earlierDay(first.items().getFirst(), NOW.minus(Duration.ofDays(1))), first))).contains(Reason.EXPLORE);
        // An explore pick the user finished was taken, though the desktop offers no Done mark.
        AgendaDay taken = new AgendaDay(second.day(), second.generatedAt(), second.since(), second.filledAt(), ImmutableSet.of(second.items().getFirst().ref()),
                second.items(), second.marks(), second.calendar(), second.worth(), second.stepUp());
        assertThat(reasons(ImmutableList.of(taken, first))).contains(Reason.EXPLORE);
    }

    @Test
    void asksAndTheUsersOwnPullRequestsWaitInTheQueueNotOnTheList()
    {
        AgendaSnapshot snapshot = day();

        // People waiting, an issue assigned to the user, and their own pull requests are all Decide's.
        assertThat(Picks.candidates(snapshot, context(PickSettings.DEFAULT, ImmutableList.of()))).extracting(candidate -> candidate.item().ref())
                .doesNotContain("pr:owner/repo#34", "issue:ws2:owner/docs#88", "pr:owner/gateway#612");
        assertThat(Picks.askItem(snapshot.asks().get(1), refs.get("issue:ws2:owner/docs#88"), PickSettings.DEFAULT, Optional.empty()))
                .hasValueSatisfying(item -> assertThat(item.why()).isEqualTo("Assigned to you"));
        // The queue builds them with the line that says who waits and why.
        assertThat(Picks.askItem(snapshot.asks().getFirst(), refs.get("pr:owner/repo#34"), PickSettings.DEFAULT, Optional.empty())).hasValueSatisfying(item -> {
            assertThat(item.action()).isEqualTo(Action.RE_REVIEW);
            assertThat(item.why()).isEqualTo("riley pushed 3 commits since your review");
            assertThat(item.size()).contains(AgendaItem.Size.M);
        });
        assertThat(ownItem(approved("pr:owner/gateway#612"), PickSettings.DEFAULT)).hasValueSatisfying(item -> {
            assertThat(item.action()).isEqualTo(Action.MERGE);
            assertThat(item.why()).isEqualTo("Approved, and checks pass");
        });
    }

    @Test
    void anApprovedChangeInTheMergeQueueAsksNothing()
    {
        assertThat(ownItem(approved("pr:owner/gateway#612", true), PickSettings.DEFAULT)).isEmpty();
    }

    @Test
    void anApprovedChangeSaysWhatItsChecksShow()
    {
        assertThat(approvedWhy(Optional.of("pending"))).isEqualTo("Approved; checks are running");
        assertThat(approvedWhy(Optional.of("none"))).isEqualTo("Approved; ready to merge");
    }

    @Test
    void aPickShownBeforeWithNothingNewSinksADayAtATime()
    {
        AgendaItem shown = Picks.candidates(day(), context(PickSettings.DEFAULT, ImmutableList.of())).stream()
                .filter(candidate -> candidate.item().ref().equals("pr:owner/repo#101")).findFirst().orElseThrow().item();
        int fresh = points("pr:owner/repo#101", ImmutableList.of());
        int twice = points("pr:owner/repo#101", ImmutableList.of(earlierDay(shown, NOW.minus(Duration.ofDays(1))), earlierDay(shown, NOW.minus(Duration.ofDays(2)))));
        assertThat(fresh - twice).isEqualTo(30);
    }

    @Test
    void aPickKeptForTomorrowLeadsItsKindOnTheNextList()
    {
        AgendaItem shown = Picks.candidates(day(), context(PickSettings.DEFAULT, ImmutableList.of())).stream()
                .filter(candidate -> candidate.item().ref().equals("pr:owner/repo#101")).findFirst().orElseThrow().item();
        AgendaDay kept = earlierDay(shown, NOW.minus(Duration.ofDays(1))).withMarks(ImmutableMap.of(shown.ref(), AgendaDay.Mark.TOMORROW));
        AgendaDay older = earlierDay(shown, NOW.minus(Duration.ofDays(2))).withMarks(ImmutableMap.of(shown.ref(), AgendaDay.Mark.TOMORROW));
        int fresh = points("pr:owner/repo#101", ImmutableList.of());
        // Kept, it is not stale either; kept only on an older list and shown since without a mark, it is stale once.
        assertThat(points("pr:owner/repo#101", ImmutableList.of(kept)) - fresh).isEqualTo(Picks.KEPT);
        assertThat(points("pr:owner/repo#101", ImmutableList.of(earlierDay(shown, NOW.minus(Duration.ofDays(1))), older)) - fresh).isEqualTo(-15);
    }

    @Test
    void anAskWaitsOnlyFromWhenItBecameTheUsersAndGotItHoldsUntilSomethingNewer()
    {
        AgendaSnapshot sample = day();
        Ask ask = sample.asks().getFirst();
        // With no known moment it shows no wait, never its pull request's last change.
        assertThat(askItem(sample, Optional.empty(), PickSettings.DEFAULT).orElseThrow().at()).isEmpty();
        assertThat(askItem(sample, ask.since(), PickSettings.DEFAULT).orElseThrow().at()).isEqualTo(ask.since());

        // Cleared with Got it after it became the user's, it stays out; only a newer moment brings it back.
        PickSettings cleared = new PickSettings(ImmutableList.of(), ImmutableList.of(), true, ImmutableList.of(), Optional.empty(),
                ImmutableList.of(new PickSettings.Seen(ask.ref(), NOW.minus(Duration.ofDays(1)))), ImmutableList.of(), ImmutableList.of());
        assertThat(askItem(sample, ask.since(), cleared)).isEmpty();
        assertThat(askItem(sample, Optional.empty(), cleared)).isEmpty();
        assertThat(askItem(sample, Optional.of(NOW.minus(Duration.ofHours(2))), cleared)).isPresent();
    }

    @Test
    void reviewFeedbackOnTheUsersOwnPullRequestIsTheirAskUntilGotIt()
    {
        Instant left = NOW.minus(Duration.ofHours(5));
        Mine commented = own(Optional.of(new AgendaSnapshot.Feedback("riley", left, ImmutableList.of())), Optional.of(true), false);
        // A plain comment review asks for changes as often as a formal request does; the pick says who and waits from when they wrote.
        AgendaItem item = ownItem(commented, PickSettings.DEFAULT).orElseThrow();
        assertThat(item.reason()).isEqualTo(Reason.ASKED);
        assertThat(item.action()).isEqualTo(Action.REPLY);
        assertThat(item.why()).isEqualTo("riley left review feedback");
        assertThat(item.at()).contains(left);

        // Cleared with Got it after the feedback, it stays out; only feedback left after that brings it back.
        PickSettings cleared = new PickSettings(ImmutableList.of(), ImmutableList.of(), true, ImmutableList.of(), Optional.empty(),
                ImmutableList.of(new PickSettings.Seen(commented.ref(), NOW.minus(Duration.ofHours(1)))), ImmutableList.of(), ImmutableList.of());
        assertThat(ownItem(commented, cleared)).isEmpty();
        AgendaSnapshot.Feedback newer = new AgendaSnapshot.Feedback("riley", NOW.minus(Duration.ofMinutes(30)), ImmutableList.of());
        assertThat(ownItem(own(Optional.of(newer), Optional.of(true), false), cleared)).isPresent();
    }

    @Test
    void aStepOfTheUsersOwnPullRequestWaitsFromWhenItCameNotFromTheLastUpdate()
    {
        Instant since = NOW.minus(Duration.ofHours(5));
        Mine clean = own(Optional.empty(), Optional.of(true), false);
        Mine approved = approved(clean.ref());
        ImmutableMap<Action, Mine> steps = ImmutableMap.of(
                Action.RERUN, since(clean, false, Optional.of("failing"), Optional.of(true), since),
                Action.OPEN, since(clean, false, clean.ci(), Optional.of(false), since),
                Action.MARK_READY, since(clean, true, clean.ci(), Optional.of(true), since),
                Action.MERGE, since(approved, false, approved.ci(), Optional.of(true), since));

        steps.forEach((step, mine) -> {
            AgendaItem item = ownItem(mine, PickSettings.DEFAULT).orElseThrow();
            assertThat(item.action()).isEqualTo(step);
            assertThat(item.at()).contains(since);
        });
    }

    private static Mine since(Mine mine, boolean draft, Optional<String> ci, Optional<Boolean> mergeable, Instant since)
    {
        return new Mine(mine.ref(), mine.title(), draft, mine.review(), ci, ImmutableList.of(), mergeable, false, false, Optional.of(since), Optional.empty(), 30,
                Optional.empty());
    }

    @Test
    void everyoneWhoWaitsIsNamedTogetherAndAnAnsweredRequestLeavesTheReviewersNext()
    {
        Instant left = NOW.minus(Duration.ofHours(5));
        assertThat(ownItem(own(Optional.of(new AgendaSnapshot.Feedback("riley", left, ImmutableList.of("sam"))), Optional.of(true), false), PickSettings.DEFAULT)
                .orElseThrow().why()).isEqualTo("riley and sam left review feedback");
        assertThat(ownItem(own(Optional.of(new AgendaSnapshot.Feedback("riley", left, ImmutableList.of("sam", "alex"))), Optional.of(true), false), PickSettings.DEFAULT)
                .orElseThrow().why()).isEqualTo("riley and 2 others left review feedback");

        // A formal request waits from when it was made, not from the pull request's last update.
        AgendaItem requested = ownItem(formal(Optional.of(new AgendaSnapshot.Feedback("riley", left, ImmutableList.of())), false), PickSettings.DEFAULT).orElseThrow();
        assertThat(requested.why()).isEqualTo("riley requested changes");
        assertThat(requested.at()).contains(left);
        assertThat(ownItem(formal(Optional.empty(), false), PickSettings.DEFAULT).orElseThrow().why()).isEqualTo("Changes requested on your change");
        assertThat(ownItem(formal(Optional.empty(), true), PickSettings.DEFAULT)).isEmpty();
    }

    @Test
    void oneFixAlsoTakesTheFailingChecksAndTheConflict()
    {
        Mine own = own(Optional.empty(), Optional.of(false), false);
        Mine red = new Mine(own.ref(), own.title(), false, own.review(), Optional.of("failing"), ImmutableList.of("ci"), Optional.of(false), false, false, Optional.empty(),
                Optional.empty(), 30, Optional.empty());
        assertThat(Picks.also(red, Action.REPLY)).containsExactly(Action.RERUN, Action.OPEN);
        assertThat(Picks.also(red, Action.RERUN)).containsExactly(Action.OPEN);
        assertThat(Picks.also(red, Action.OPEN)).isEmpty();
        assertThat(Picks.also(own(Optional.empty(), Optional.of(true), false), Action.REPLY)).isEmpty();
    }

    private static Mine formal(Optional<AgendaSnapshot.Feedback> feedback, boolean answered)
    {
        return new Mine("pr:owner/gateway#612", "Route reads by client tags", false,
                new AgendaSnapshot.Review(Optional.of("changes_requested"), ImmutableList.of(), ImmutableList.of(), answered), Optional.of("passing"), ImmutableList.of(),
                Optional.of(true), false, false, Optional.empty(), Optional.empty(), 30, feedback);
    }

    @Test
    void aConflictOnTheUsersOwnPullRequestIsTheirsToResolveButADraftWaits()
    {
        AgendaItem item = ownItem(own(Optional.empty(), Optional.of(false), false), PickSettings.DEFAULT).orElseThrow();
        assertThat(item.reason()).isEqualTo(Reason.UNFINISHED);
        assertThat(item.why()).isEqualTo("Conflicts with its base branch");
        assertThat(ownItem(own(Optional.empty(), Optional.of(true), false), PickSettings.DEFAULT)).isEmpty();
        // A draft is not ready to merge yet, so its conflict waits; with its checks passing it is still a Mark ready pick.
        assertThat(ownItem(own(Optional.empty(), Optional.of(false), true), PickSettings.DEFAULT).orElseThrow().action()).isEqualTo(Action.MARK_READY);
    }

    /** The user's own open pull request with passing checks, no review decision and one reviewer still asked. */
    private static Mine own(Optional<AgendaSnapshot.Feedback> feedback, Optional<Boolean> mergeable, boolean draft)
    {
        return new Mine("pr:owner/gateway#612", "Route reads by client tags", draft,
                new AgendaSnapshot.Review(Optional.empty(), ImmutableList.of(), ImmutableList.of("sam"), false), Optional.of("passing"), ImmutableList.of(),
                mergeable, false, false, Optional.empty(), Optional.empty(), 30, feedback);
    }

    private Optional<AgendaItem> ownItem(Mine own, PickSettings settings)
    {
        day();
        return Picks.yours(own, refs.get(own.ref()), settings);
    }

    private Optional<AgendaItem> askItem(AgendaSnapshot sample, Optional<Instant> since, PickSettings settings)
    {
        Ask ask = sample.asks().getFirst();
        Ask timed = new Ask(ask.ref(), ask.why(), ask.title(), ask.from(), ask.circle(), since, ask.lines(), ask.ci(), ask.commitsAfterYourReview(), ask.status());
        return Picks.askItem(timed, refs.get(ask.ref()), settings, Optional.empty());
    }

    private List<Reason> reasons(List<AgendaDay> earlier)
    {
        return Picks.candidates(day(), context(PickSettings.DEFAULT, earlier)).stream().map(candidate -> candidate.item().reason()).toList();
    }

    private String approvedWhy(Optional<String> checks)
    {
        Mine approved = approved("pr:owner/gateway#612");
        return ownItem(new Mine(approved.ref(), approved.title(), false, approved.review(), checks, ImmutableList.of(), Optional.of(true), false, false, Optional.empty(),
                Optional.empty(), 30, Optional.empty()), PickSettings.DEFAULT).orElseThrow().why();
    }

    private int points(String ref, List<AgendaDay> earlier)
    {
        return Picks.candidates(day(), context(PickSettings.DEFAULT, earlier)).stream().filter(candidate -> candidate.item().ref().equals(ref)).findFirst()
                .orElseThrow().points();
    }

    /**
     * The design's sample day: riley's re-review and an approved change of the user's, which wait in the queue; an issue assigned to the user,
     * an Epic's next item and pull requests around plugin/storage, which are picks.
     */
    private AgendaSnapshot day()
    {
        refs.clear();
        areas.clear();
        List<Ask> asks = ImmutableList.of(new Ask("pr:owner/repo#34", "re_review", "Evict stale snapshot entries from the metadata cache", Optional.of("riley"), true,
                Optional.of(NOW.minus(Duration.ofDays(2))), Optional.of(200), Optional.of("passing"), Optional.of(3), Optional.empty()),
                new Ask("issue:ws2:owner/docs#88", "assigned_issue", "Document the storage retention settings", Optional.of("sam"), false,
                        Optional.of(NOW.minus(Duration.ofHours(6))), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty()));
        pull(34, "owner/repo", STORAGE, NOW.minus(Duration.ofDays(2)));
        refs.put("issue:ws2:owner/docs#88", new RefInfo(Optional.of(NOW.minus(Duration.ofHours(6))), Optional.of("ws2"), AgendaTarget.issue("owner/docs", 88, "ws2")));
        List<Mine> mine = ImmutableList.of(approved("pr:owner/gateway#612"));
        pull(612, "owner/gateway", "owner/gateway", NOW.minus(Duration.ofDays(3)));
        refs.put("work:w22", new RefInfo(Optional.of(NOW), Optional.of("ws1"), AgendaTarget.of(AgendaTarget.Kind.WORK, "ws1", "w22")));
        List<EpicEntry> epics = ImmutableList.of(new EpicEntry("epic:E1", "Snapshot metadata", 3, 6, 0, 0, 0, ImmutableList.of(),
                ImmutableList.of(new AgendaSnapshot.Ready("work:w22", "Expose snapshot id in table metadata", "NORMAL", 0))));
        List<Other> others = ImmutableList.of(
                other(101, "riley", 120, STORAGE),
                other(102, "riley", 30, STORAGE),
                other(103, "sam", 60, STORAGE),
                other(104, "alex", 60, STORAGE),
                other(105, "alex", 40, METASTORE),
                other(106, "alex", 400, METASTORE),
                other(107, "alex", 80, CATALOG));
        AgendaSnapshot.Overview overview = new AgendaSnapshot.Overview("2026-11-13", "FRIDAY", SINCE, new AgendaSnapshot.Counts(0, 1, 0, 1, 1), ImmutableList.of(),
                Optional.empty());
        return new AgendaSnapshot(overview, ImmutableList.of(), mine, ImmutableList.of(), asks, epics, ImmutableList.of(), others, refs);
    }

    private static Mine approved(String ref)
    {
        return approved(ref, false);
    }

    private static Mine approved(String ref, boolean queued)
    {
        return new Mine(ref, "Route reads by client tags", false, new AgendaSnapshot.Review(Optional.of("approved"), ImmutableList.of("sam"), ImmutableList.of(), false),
                Optional.of("passing"), ImmutableList.of(), Optional.of(true), false, queued, Optional.empty(), Optional.empty(), 30, Optional.empty());
    }

    private void pull(int number, String repository, String area, Instant at)
    {
        refs.put("pr:" + repository + "#" + number, new RefInfo(Optional.of(at), Optional.of("ws1"), AgendaTarget.pull(number, repository, number, Optional.of("ws1"))));
        areas.put("pr:" + repository + "#" + number, area);
    }

    private Other other(int number, String author, int lines, String area)
    {
        areas.put("pr:owner/repo#" + number, area);
        return new Other("pr:owner/repo#" + number, AgendaTarget.pull(number, "owner/repo", number, Optional.of("ws1")), "Change " + number, Optional.of(author),
                Optional.of(lines), Optional.of(NOW.minus(Duration.ofDays(5))), ImmutableList.of());
    }

    private Other issue(int number, String author, String area)
    {
        String ref = "issue:ws1:owner/repo#" + number;
        areas.put(ref, area);
        return new Other(ref, AgendaTarget.issue("owner/repo", number, "ws1"), "Issue " + number, Optional.of(author), Optional.empty(),
                Optional.of(NOW.minus(Duration.ofDays(1))), ImmutableList.of());
    }

    private Picks.Context context(PickSettings settings, List<AgendaDay> earlier)
    {
        return context(settings, earlier, ImmutableMap.of(STORAGE, grown(STORAGE, AreaGrowth.Level.REGULAR, NOW)), ImmutableMap.of());
    }

    private Picks.Context context(PickSettings settings, List<AgendaDay> earlier, Map<String, AreaGrowth> growth, Map<String, Integer> reviewed)
    {
        return new Picks.Context(PROFILE, areas, growth, reviewed, settings, firstSteps, SINCE, NOW, 24, earlier);
    }

    private static AreaGrowth grown(String area, AreaGrowth.Level level, Instant last)
    {
        return grown(area, level, last, Optional.empty());
    }

    private static AreaGrowth grown(String area, AreaGrowth.Level level, Instant last, Optional<AgendaItem.Size> usual)
    {
        return new AreaGrowth(area, level, 50, 0, usual, ImmutableMap.of(), ImmutableMap.of(), last.minus(Duration.ofDays(200)), last, ImmutableList.of());
    }

    private static AreaProfile.Area withActions(AreaProfile.Area area, int reviewed)
    {
        return new AreaProfile.Area(area.repository(), area.folder(), area.name(), area.share(), area.trend(), ImmutableMap.of(Activity.Verb.REVIEWED, reviewed),
                area.titles());
    }

    private static AgendaDay shownExplore(Instant at)
    {
        AgendaItem explore = new AgendaItem("pr:owner/repo#" + at.getEpochSecond(), Reason.EXPLORE, AgendaItem.Action.REVIEW, "Earlier explore", "", Optional.empty(),
                Optional.of("ws1"), AgendaTarget.pull(1, "owner/repo", 1, Optional.of("ws1")), Optional.empty(), Optional.of(METASTORE), Optional.of(AgendaItem.Size.S),
                Optional.of("alex"), Optional.empty(), Optional.empty());
        return earlierDay(explore, at);
    }

    private static AgendaDay earlierDay(AgendaItem item, Instant at)
    {
        return new AgendaDay(LocalDate.ofInstant(at, ZoneOffset.UTC), at, at.minus(Duration.ofDays(1)), at, ImmutableSet.of(), ImmutableList.of(item),
                ImmutableMap.of(), Optional.empty(), Optional.empty(), Optional.empty());
    }

    private static AgendaCalendar calendar(boolean allDay, String from, String to)
    {
        return new AgendaCalendar("used", 1, allDay, ImmutableList.of(), ImmutableList.of(new AgendaCalendar.Block(from, to)));
    }
}
