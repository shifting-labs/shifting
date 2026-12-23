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
import io.github.shiftinglabs.shifting.app.activity.AreaProfile;
import io.github.shiftinglabs.shifting.app.activity.AreaProfiles;
import io.github.shiftinglabs.shifting.app.config.WriteVersion;
import io.github.shiftinglabs.shifting.app.workitem.GoalItemState;
import io.github.shiftinglabs.shifting.app.workitem.GoalItemView;
import io.github.shiftinglabs.shifting.app.workitem.WorkItemService;
import io.github.shiftinglabs.shifting.app.workitem.WorkItemView;
import io.github.shiftinglabs.shifting.core.domain.Activity;
import io.github.shiftinglabs.shifting.core.domain.AgendaDay;
import io.github.shiftinglabs.shifting.core.domain.AgendaItem;
import io.github.shiftinglabs.shifting.core.domain.AgendaTarget;
import io.github.shiftinglabs.shifting.core.domain.Gain;
import io.github.shiftinglabs.shifting.core.domain.GainRecord;
import io.github.shiftinglabs.shifting.core.domain.GoalItemKind;
import io.github.shiftinglabs.shifting.core.domain.PickRead;
import io.github.shiftinglabs.shifting.core.domain.WorkItem;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.store.ActivityStore;
import io.github.shiftinglabs.shifting.core.store.AgendaStore;
import io.github.shiftinglabs.shifting.core.store.EpicStore;
import io.github.shiftinglabs.shifting.core.store.GainStore;
import io.github.shiftinglabs.shifting.core.store.PickReadStore;
import io.github.shiftinglabs.shifting.core.store.WorkItemStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockMakers;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.entry;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class TestPlans
{
    private static final Instant NOW = Instant.parse("2026-12-23T09:00:00Z");
    private static final LocalDate TODAY = LocalDate.ofInstant(NOW, ZoneId.systemDefault());

    private final AgendaStore days = mock(AgendaStore.class);
    private final AgendaReader reader = mock(AgendaReader.class);
    private final WorkspaceStore workspaces = mock(WorkspaceStore.class);
    private final WorkItemStore items = mock(WorkItemStore.class);
    private final WorkItemService work = mock(WorkItemService.class);
    private final EpicStore epics = mock(EpicStore.class);
    private final PickSettingsService settings = mock(PickSettingsService.class);
    private final AreaProfiles profiles = mock(AreaProfiles.class);
    private final GainStore gains = mock(GainStore.class);
    private final ActivityStore activities = mock(ActivityStore.class);
    private final AgendaService agenda = mock(AgendaService.class);
    private final PickGains gained = mock(PickGains.class);
    private final PickReadStore reads = mock(PickReadStore.class);
    private final Clock clock = Clock.fixed(NOW, ZoneId.systemDefault());
    private final List<WorkItem> stored = new ArrayList<>();
    private final WriteVersion writes = new WriteVersion();
    private final AimProgress progress = new AimProgress(gains, activities, profiles, writes, clock);
    private final Plans plans = new Plans(days, reader, workspaces, items, work, epics, settings,
            progress, profiles, agenda, gained, reads, clock);

    @BeforeEach
    void setUp()
    {
        Workspace workspace = mock(Workspace.class, withSettings().mockMaker(MockMakers.INLINE));
        when(workspace.id()).thenReturn("ws1");
        when(workspaces.findAll()).thenReturn(ImmutableList.of(workspace));
        when(items.list("ws1")).thenReturn(stored);
        when(epics.find(anyString())).thenReturn(Optional.empty());
        when(reader.epicSource(any(), anyString())).thenAnswer(call -> Optional.of(new AgendaReader.EpicSource("Epic " + call.getArgument(1),
                AgendaTarget.of(AgendaTarget.Kind.WORK, "ws1", "epic"))));
        when(days.find(any())).thenReturn(Optional.empty());
        when(settings.get()).thenReturn(PickSettings.DEFAULT);
        when(profiles.current()).thenReturn(new AreaProfile(Optional.empty(), ImmutableList.of(), ImmutableMap.of()));
    }

    @Test
    void showsWhatIsBehindWhatTodayAddsAndWhatComesAfter()
    {
        piece("list", "compaction", WorkItem.State.DONE, 0, NOW.minusSeconds(9000), ImmutableList.of());
        piece("group", "compaction", WorkItem.State.DONE, 1, NOW.minusSeconds(3000), ImmutableList.of());
        piece("merge", "compaction", WorkItem.State.PLANNED, 2, NOW.minusSeconds(3000), ImmutableList.of());
        piece("writes", "compaction", WorkItem.State.PLANNED, 3, NOW.minusSeconds(3000), ImmutableList.of("merge"));
        piece("old", "compaction", WorkItem.State.DROPPED, 4, NOW, ImmutableList.of());
        today(pick("work:merge", AgendaTarget.of(AgendaTarget.Kind.WORK, "ws1", "merge")));

        assertThat(plans.plan().groups()).singleElement().satisfies(group -> {
            assertThat(group.key()).isEqualTo("epic:compaction");
            assertThat(group.title()).isEqualTo("Epic compaction");
            assertThat(group.parts()).extracting(PlanGroup.Part::name, part -> part.done().isPresent(), PlanGroup.Part::today).containsExactly(
                    tuple("list", true, false), tuple("group", true, false), tuple("merge", false, true), tuple("writes", false, false));
            assertThat(group.last()).contains("group");
            assertThat(group.picks()).containsExactly("work:merge");
            // The next piece waits for today's pick, which is still what comes after it.
            assertThat(group.next()).contains("writes");
        });
        assertThat(plans.plan().picks().get("work:merge").gains()).extracting(PickGain::text).containsExactly("Another piece waits for it", "3 of 4 pieces done after this");
    }

    @Test
    void aPickOnThePiecesPullRequestBelongsToItsEpic()
    {
        piece("merge", "compaction", WorkItem.State.WORKING, 0, NOW, ImmutableList.of(), "owner/repo#41");
        today(pick("pr:owner/repo#41", AgendaTarget.pull(41, "Owner/Repo", 41, Optional.of("ws1"))),
                pick("pr:owner/repo#42", AgendaTarget.pull(42, "owner/repo", 42, Optional.of("ws1"))));

        assertThat(plans.plan().groups()).singleElement().satisfies(group -> {
            assertThat(group.picks()).containsExactly("pr:owner/repo#41");
            assertThat(group.parts()).extracting(PlanGroup.Part::today).containsExactly(true);
            assertThat(group.next()).isEmpty();
        });
    }

    @Test
    void picksComeFirstThenTheEpicsWorkedOnLastUpToFour()
    {
        for (String epic : ImmutableList.of("one", "two", "three", "seven", "nineteen")) {
            piece(epic + "-piece", epic, WorkItem.State.PLANNED, 0, NOW.minusSeconds(epic.length()), ImmutableList.of());
        }
        piece("three-done", "finished", WorkItem.State.DONE, 0, NOW, ImmutableList.of());
        today(pick("work:three-piece", AgendaTarget.of(AgendaTarget.Kind.WORK, "ws1", "three-piece")));

        assertThat(plans.plan().groups()).extracting(PlanGroup::key).containsExactly("epic:three", "epic:one", "epic:two", "epic:seven");
    }

    @Test
    void anEpicStaysWhileTheListShowsThePickThatFinishedIt()
    {
        piece("last", "compaction", WorkItem.State.DONE, 0, NOW, ImmutableList.of());
        assertThat(plans.plan().groups()).isEmpty();

        today(pick("work:last", AgendaTarget.of(AgendaTarget.Kind.WORK, "ws1", "last")));
        assertThat(plans.plan().groups()).singleElement().satisfies(group -> {
            assertThat(group.parts()).extracting(part -> part.done().isPresent(), PlanGroup.Part::today, PlanGroup.Part::fresh).containsExactly(tuple(true, false, true));
            // The pick itself says what was finished.
            assertThat(group.last()).isEmpty();
        });
    }

    @Test
    void anAimShowsWhatTheUserKnowsOfItsAreaAndWhatTodayAdds()
    {
        aims(new Aim("owner/repo:planner", "Know everything about the planner", ImmutableList.of(part("Limits", "Limit"), part("Sort order", "SortOrder"),
                part("Join order", "planner/join/"), part("Filters", "Filter"))));
        when(gains.all()).thenReturn(ImmutableList.of(gain(Gain.Kind.SHIPPED, "owner/repo#1", "Push filters down", 9, 4),
                gain(Gain.Kind.UNBLOCKED, "owner/repo#2", "Order joins by cost", 5, 2),
                gain(Gain.Kind.UNBLOCKED, "owner/repo#3", "Read filters once", 7, 6), gain(Gain.Kind.SHIPPED, "owner/repo#4", "Format the docs", 1, 1),
                gain(Gain.Kind.SHIPPED, "owner/other#1", "Another planner", 1, 9)));
        // A review counts from the day it is made, before the change merges.
        when(activities.since(any())).thenReturn(ImmutableList.of(new Activity("approved", NOW.minusSeconds(60), Activity.Verb.APPROVED, Optional.of("owner/repo"),
                "owner/repo#5", "Keep the order of a join")));
        files("owner/repo#1", "planner/FilterRule.java");
        files("owner/repo#2", "planner/join/Cost.java", "planner/join/JoinRule.java");
        files("owner/repo#3", "planner/Filter.java", "storage/Reader.java");
        files("owner/repo#4", "docs/LimitGuide.md");
        files("owner/repo#5", "planner/join/Order.java");
        files("owner/repo#41", "planner/SortOrder.java", "planner/TestSortOrder.java");
        today(plannerPick());

        assertThat(plans.plan().groups()).singleElement().satisfies(group -> {
            assertThat(group.title()).isEqualTo("Know everything about the planner");
            assertThat(group.parts()).extracting(PlanGroup.Part::name, PlanGroup.Part::level, PlanGroup.Part::merged, PlanGroup.Part::reviews, PlanGroup.Part::today)
                    .containsExactly(tuple("Filters", 3, 1, 1, false), tuple("Join order", 1, 0, 2, false), tuple("Sort order", 0, 0, 0, true), tuple("Limits", 0, 0, 0, false));
            assertThat(group.last()).contains("Keep the order of a join");
            assertThat(group.picks()).containsExactly("pr:owner/repo#41");
            assertThat(group.next()).contains("Limits");
        });
        PickRead written = new PickRead("pr:owner/repo#41", "head", NOW, "It opens a new part.", Optional.empty(), ImmutableList.of());
        when(reads.find(ImmutableList.of("pr:owner/repo#41"))).thenReturn(ImmutableMap.of("pr:owner/repo#41", written));
        when(gained.of(plannerPick())).thenReturn(ImmutableList.of(new PickGain(PickGain.Kind.PERSON, "leo has waited 2 days for a review")));
        assertThat(plans.plan().picks()).hasEntrySatisfying("pr:owner/repo#41", about -> {
            assertThat(about.written()).contains(written);
            assertThat(about.gains()).extracting(PickGain::text).containsExactly("3 of 4 parts known after this, up from 2", "leo has waited 2 days for a review");
        });
        assertThat(plans.plan().groups().getFirst().parts()).extracting(PlanGroup.Part::fresh).containsOnly(false);
        // Reviewed, today's pick is all the user knows of Sort order.
        when(gains.all()).thenReturn(ImmutableList.of(
                gain(Gain.Kind.UNBLOCKED, "owner/repo#41", "Keep the sort order", 0, 2),
                gain(Gain.Kind.SHIPPED, "owner/repo#1", "Push filters down", 9, 4)));
        writes.written("gain");
        assertThat(plans.plan().groups().getFirst().parts()).filteredOn(PlanGroup.Part::fresh).extracting(PlanGroup.Part::name).containsExactly("Sort order");
        // A rename across the area teaches none of its parts.
        files("owner/repo#41", "planner/SortOrder.java", "planner/Filter.java", "planner/join/Order.java", "planner/LimitRule.java");
        assertThat(plans.plan().picks().get("pr:owner/repo#41").gains()).extracting(PickGain::kind).containsExactly(PickGain.Kind.PERSON);
        // A change in a part the user knows a little adds practice, not a part.
        files("owner/repo#41", "planner/join/Order.java");
        assertThat(plans.plan().picks().get("pr:owner/repo#41").gains()).first().extracting(PickGain::text).isEqualTo("More practice in Join order, a part you know a little");
    }

    @Test
    void anAimsNextIsTheBestOpenChangeThereAndATitlePlacesAChangeNeverRead()
    {
        aims(new Aim("owner/repo:planner", "Know everything about the planner", ImmutableList.of(part("Sort order", "SortOrder"), part("Order", "planner/order/"),
                part("Limits", "Limit"))));
        AgendaItem elsewhere = change(8, "Close idle connections", "owner/repo:storage");
        when(agenda.waiting()).thenReturn(ImmutableList.of(elsewhere, plannerPick(), change(9, "Push limits through joins", "owner/repo:planner"),
                change(10, "Fold constants", "owner/repo:planner")));
        today(plannerPick());

        // No file of #41 was read: its title says "sort order", and "Keep the sort order" names the part Order too.
        assertThat(plans.plan().groups()).singleElement().satisfies(group -> {
            assertThat(group.parts()).filteredOn(PlanGroup.Part::today).extracting(PlanGroup.Part::name).containsExactly("Sort order", "Order");
            assertThat(group.next()).contains("Push limits through joins");
        });
        when(gains.all()).thenReturn(ImmutableList.of());
        List<AgendaSnapshot.Other> others = ImmutableList.of(other(9, "Push limits through joins"), other(10, "Fold constants"), other(8, "Close idle limits"));
        assertThat(progress.firstSteps(settings.get().aims(), others, ImmutableMap.of("pr:owner/repo#9", "owner/repo:planner", "pr:owner/repo#10", "owner/repo:planner",
                "pr:owner/repo#8", "owner/repo:storage"))).containsExactly(entry("pr:owner/repo#9", "Limits"));
    }

    @Test
    void aPieceOfAnEpicShowsThereAndNotUnderTheAimItAlsoServes()
    {
        aims(new Aim("owner/repo", "Know the whole of it", ImmutableList.of()));
        piece("merge", "compaction", WorkItem.State.WORKING, 0, NOW, ImmutableList.of(), "owner/repo#41");
        today(plannerPick());

        assertThat(plans.plan().groups()).extracting(PlanGroup::key, PlanGroup::picks).containsExactly(tuple("epic:compaction", ImmutableList.of("pr:owner/repo#41")),
                tuple("aim:owner/repo", ImmutableList.of()));
    }

    @Test
    void offersTheAreasTheUserWorksInMostUntilThereAreThreeAims()
    {
        when(profiles.current()).thenReturn(new AreaProfile(Optional.empty(), ImmutableList.of(
                area("planner", Optional.of("Query planner"), ImmutableMap.of(Activity.Verb.APPROVED, 8, Activity.Verb.REVIEWED, 2, Activity.Verb.SHIPPED, 1)),
                area("storage", Optional.empty(), ImmutableMap.of(Activity.Verb.REVIEWED, 3)),
                area("docs", Optional.empty(), ImmutableMap.of(Activity.Verb.READ, 30))), ImmutableMap.of()));
        assertThat(plans.plan().offers()).containsExactly(new Plans.AreaOffer("owner/repo:planner", "Query planner", 1, 10),
                new Plans.AreaOffer("owner/repo:storage", "storage", 0, 3));

        aims(new Aim("owner/repo:planner", "Know the planner", ImmutableList.of()));
        assertThat(plans.plan().offers()).extracting(Plans.AreaOffer::area).containsExactly("owner/repo:storage");

        aims(new Aim("owner/repo:planner", "One", ImmutableList.of()), new Aim("owner/repo:web", "Two", ImmutableList.of()),
                new Aim("owner/repo:tests", "Three", ImmutableList.of()));
        assertThat(plans.plan().offers()).isEmpty();
    }

    private void aims(Aim... aims)
    {
        when(settings.get()).thenReturn(PickSettings.DEFAULT.withAims(ImmutableList.copyOf(aims)));
    }

    private static Aim.Part part(String name, String... paths)
    {
        return new Aim.Part(name, ImmutableList.copyOf(paths));
    }

    private void files(String subject, String... files)
    {
        when(profiles.changedFiles(subject)).thenReturn(ImmutableList.copyOf(files));
    }

    private static AreaProfile.Area area(String folder, Optional<String> name, Map<Activity.Verb, Integer> counts)
    {
        return new AreaProfile.Area("owner/repo", Optional.of(folder), name, 0.5, AreaProfile.Trend.STEADY, counts, ImmutableList.of());
    }

    private static GainRecord gain(Gain.Kind kind, String subject, String title, int daysAgo, int effort)
    {
        return new GainRecord("owner/repo", new Gain(kind, NOW.minus(Duration.ofDays(daysAgo)), subject, title, Optional.of(subject.substring(0, subject.indexOf('#'))), effort,
                Optional.empty(), Optional.empty()));
    }

    private void today(AgendaItem... picks)
    {
        when(days.find(TODAY)).thenReturn(Optional.of(new AgendaDay(TODAY, NOW, NOW, NOW, ImmutableSet.of(), ImmutableList.copyOf(picks), ImmutableMap.of(), Optional.empty(),
                Optional.empty(), Optional.empty())));
    }

    private static AgendaItem plannerPick()
    {
        return change(41, "Keep the sort order", "owner/repo:planner");
    }

    private static AgendaItem change(int number, String title, String area)
    {
        return new AgendaItem("pr:owner/repo#" + number, AgendaItem.Reason.FOCUS, AgendaItem.Action.REVIEW, title, "", Optional.empty(), Optional.of("ws1"),
                AgendaTarget.pull(number, "owner/repo", number, Optional.of("ws1")), Optional.empty(), Optional.of(area), Optional.empty(), Optional.empty(),
                Optional.empty(), Optional.empty());
    }

    private static AgendaSnapshot.Other other(int number, String title)
    {
        return new AgendaSnapshot.Other("pr:owner/repo#" + number, AgendaTarget.pull(number, "owner/repo", number, Optional.of("ws1")), title, Optional.empty(), Optional.of(30),
                Optional.empty(), ImmutableList.of());
    }

    private static AgendaItem pick(String ref, AgendaTarget target)
    {
        return new AgendaItem(ref, AgendaItem.Reason.UNFINISHED, AgendaItem.Action.START, ref, "", Optional.empty(), Optional.of("ws1"), target, Optional.empty(), Optional.empty(),
                Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty());
    }

    private void piece(String id, String epic, WorkItem.State state, long rank, Instant touched, List<String> blockedBy, String... pulls)
    {
        WorkItem item = new WorkItem(id, "ws1", id, WorkItem.Kind.DEVELOP, "", WorkItem.CompletionRule.MERGED_DELIVERY, state, 0, ImmutableList.of(), ImmutableList.of(),
                touched, touched, WorkItem.Priority.NORMAL, blockedBy, Optional.of(epic), rank, ImmutableList.of(), Optional.empty());
        stored.add(item);
        List<GoalItemView> links = ImmutableList.copyOf(pulls).stream()
                .map(key -> new GoalItemView(GoalItemKind.PULL_REQUEST, key, "#1", "", GoalItemState.WORKING, "Open", false, Optional.empty(), Optional.empty(), Optional.empty(),
                        Optional.empty()))
                .collect(toImmutableList());
        when(work.view(item)).thenReturn(new WorkItemView(id, "ws1", id, WorkItem.Kind.DEVELOP, "", WorkItem.CompletionRule.MERGED_DELIVERY, state, 0, links, ImmutableList.of(),
                touched, touched, WorkItem.Priority.NORMAL, blockedBy, Optional.of(epic), rank, false, ImmutableList.of(), Optional.empty()));
    }
}
