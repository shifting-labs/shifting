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
package io.github.shiftinglabs.shifting.app.activity;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.app.agenda.PickSettingsService;
import io.github.shiftinglabs.shifting.app.agent.runtime.LaneAgents;
import io.github.shiftinglabs.shifting.app.service.InMemoryAppSettingsStore;
import io.github.shiftinglabs.shifting.app.service.ai.TextOnlyHelper;
import io.github.shiftinglabs.shifting.app.service.credentials.CredentialService;
import io.github.shiftinglabs.shifting.app.service.settings.ModelSettingsService;
import io.github.shiftinglabs.shifting.core.domain.Activity;
import io.github.shiftinglabs.shifting.core.domain.AgendaDay;
import io.github.shiftinglabs.shifting.core.domain.AgendaItem;
import io.github.shiftinglabs.shifting.core.domain.AgendaTarget;
import io.github.shiftinglabs.shifting.core.domain.AreaNaming;
import io.github.shiftinglabs.shifting.core.store.ActivityStore;
import io.github.shiftinglabs.shifting.core.store.AgendaStore;
import io.github.shiftinglabs.shifting.core.store.AreaNamingStore;
import io.github.shiftinglabs.shifting.core.store.PullRequestStore;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TestAreaNamer
{
    private static final Instant NOW = Instant.parse("2026-11-17T09:00:00Z");
    private static final LocalDate TODAY = LocalDate.parse("2026-11-17");
    private static final AreaProfile PROFILE = new AreaProfile(Optional.empty(), ImmutableList.of(
            new AreaProfile.Area("owner/repo", Optional.of("plugin/storage"), Optional.empty(), 0.6, AreaProfile.Trend.RISING,
                    ImmutableMap.of(Activity.Verb.SHIPPED, 1, Activity.Verb.APPROVED, 3), ImmutableList.of("Evict stale snapshots", "Cache views by their keys")),
            new AreaProfile.Area("owner/repo", Optional.empty(), Optional.empty(), 0.4, AreaProfile.Trend.NEW, ImmutableMap.of(Activity.Verb.PROMPTED, 2),
                    ImmutableList.of("Add a cache"))), ImmutableMap.of());

    private static final List<AreaNamer.OtherArea> OTHERS = ImmutableList.of(
            new AreaNamer.OtherArea("owner/repo:plugin/metastore", 3, ImmutableList.of("Fix the cache key for views", "Bound the metastore client cache")),
            new AreaNamer.OtherArea("owner/repo:docs/guides", 1, ImmutableList.of("Explain the storage plugin settings")));

    private final AreaProfiles profiles = mock(AreaProfiles.class);
    private final AgendaStore agendas = mock(AgendaStore.class);
    private final ActivityStore activities = mock(ActivityStore.class);
    // A reset, when a test makes one, happens 14 days before now.
    private final PickSettingsService picks = new PickSettingsService(new InMemoryAppSettingsStore(), new ObjectMapper().findAndRegisterModules(),
            Clock.fixed(NOW.minus(Duration.ofDays(14)), ZoneOffset.UTC));
    private final AreaNamer namer = new AreaNamer(profiles, mock(AreaNamingStore.class), agendas, picks, activities, mock(PullRequestStore.class),
            mock(CredentialService.class), mock(ModelSettingsService.class), mock(LaneAgents.class), mock(TextOnlyHelper.class), new ObjectMapper(),
            Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void givesTheModelOnlyCountedFacts()
    {
        assertThat(AreaNamer.facts(PROFILE, ImmutableList.of(), ImmutableList.of())).isEqualTo("""
                Areas, the largest share of recent work first:
                - owner/repo:plugin/storage | 60% | rising | shipped 1, approved 3 | "Evict stale snapshots"; "Cache views by their keys"
                - owner/repo | 40% | new | prompted 2 | "Add a cache\"""");
    }

    @Test
    void tellsTheModelWhatFollowedTheAreasOfferedToExplore()
    {
        assertThat(AreaNamer.facts(PROFILE, OTHERS.subList(0, 1), ImmutableList.of(new AreaNamer.Explored("owner/repo:plugin/metastore", AreaNamer.Followed.CAME_BACK, 2),
                new AreaNamer.Explored("owner/repo:docs/guides", AreaNamer.Followed.NOTHING, 0), new AreaNamer.Explored("owner/repo:connectors", AreaNamer.Followed.LESS, 0))))
                .endsWith("""
                        Other areas where others have open changes, the most first:
                        - owner/repo:plugin/metastore | 3 open | "Fix the cache key for views"; "Bound the metastore client cache"

                        Areas offered to explore in the last 30 days, and what the user did there in the next 14 days:
                        - owner/repo:plugin/metastore | came back | 2 actions
                        - owner/repo:docs/guides | nothing
                        - owner/repo:connectors | asked for less""");
    }

    @Test
    void judgesEachAreaOfferedToExploreByTheUsersOwnWorkThereInTheNextTwoWeeks()
    {
        Instant metastore = NOW.minus(Duration.ofDays(20));
        when(agendas.recent(31)).thenReturn(ImmutableList.of(
                // Newest first: one still within its two weeks, one the user asked less of, one left alone, one taken up, one older than 30 days.
                day(NOW.minus(Duration.ofDays(3)), explore(4031, "owner/repo:plugin/planner"), ImmutableMap.of()),
                day(NOW.minus(Duration.ofDays(10)), explore(4030, "owner/repo:connectors"), ImmutableMap.of("pr:owner/repo#4030", AgendaDay.Mark.LESS)),
                day(NOW.minus(Duration.ofDays(18)), explore(4029, "owner/repo:docs/guides"), ImmutableMap.of()),
                day(metastore, explore(4021, "owner/repo:plugin/metastore"), ImmutableMap.of()),
                day(NOW.minus(Duration.ofDays(40)), explore(4019, "owner/repo:plugin/old"), ImmutableMap.of())));
        Activity reviewed = activity(metastore.plus(Duration.ofDays(2)), Activity.Verb.REVIEWED, "owner/repo#4021");
        Activity commented = activity(metastore.plus(Duration.ofDays(5)), Activity.Verb.COMMENTED, "owner/repo#4022");
        // Reading is no work there, and work after the two weeks is late.
        Activity read = activity(metastore.plus(Duration.ofDays(1)), Activity.Verb.READ, "owner/repo#4023");
        Activity late = activity(metastore.plus(Duration.ofDays(16)), Activity.Verb.COMMENTED, "owner/repo#4024");
        when(activities.since(NOW.minus(Duration.ofDays(30)))).thenReturn(ImmutableList.of(reviewed, commented, read, late));
        when(profiles.mainAreas(any())).thenReturn(Map.of("owner/repo#4021", "owner/repo:plugin/metastore", "owner/repo#4022", "owner/repo:plugin/metastore",
                "owner/repo#4023", "owner/repo:plugin/metastore", "owner/repo#4024", "owner/repo:plugin/metastore"));

        assertThat(namer.explored(NOW)).containsExactly(new AreaNamer.Explored("owner/repo:connectors", AreaNamer.Followed.LESS, 0),
                new AreaNamer.Explored("owner/repo:docs/guides", AreaNamer.Followed.NOTHING, 0),
                new AreaNamer.Explored("owner/repo:plugin/metastore", AreaNamer.Followed.CAME_BACK, 2));
    }

    @Test
    void forgetsTheAreasOfferedToExploreBeforeAReset()
    {
        when(agendas.recent(31)).thenReturn(ImmutableList.of(
                day(NOW.minus(Duration.ofDays(10)), explore(4030, "owner/repo:connectors"), ImmutableMap.of("pr:owner/repo#4030", AgendaDay.Mark.LESS)),
                day(NOW.minus(Duration.ofDays(18)), explore(4029, "owner/repo:docs/guides"), ImmutableMap.of("pr:owner/repo#4029", AgendaDay.Mark.LESS))));
        when(activities.since(any())).thenReturn(ImmutableList.of());
        assertThat(namer.explored(NOW)).extracting(AreaNamer.Explored::area).containsExactly("owner/repo:connectors", "owner/repo:docs/guides");

        picks.reset();
        assertThat(namer.explored(NOW)).extracting(AreaNamer.Explored::area).containsExactly("owner/repo:connectors");
    }

    private static AgendaDay day(Instant generated, AgendaItem item, Map<String, AgendaDay.Mark> marks)
    {
        LocalDate day = LocalDate.ofInstant(generated, ZoneOffset.UTC);
        return new AgendaDay(day, generated, generated.minus(Duration.ofDays(1)), generated, ImmutableSet.of(), ImmutableList.of(item), marks, Optional.empty(),
                Optional.empty(), Optional.empty());
    }

    private static AgendaItem explore(int number, String area)
    {
        return new AgendaItem("pr:owner/repo#" + number, AgendaItem.Reason.EXPLORE, AgendaItem.Action.REVIEW, "Explore " + area, "Near your storage work",
                Optional.empty(), Optional.of("ws1"), AgendaTarget.pull(1, "owner/repo", number, Optional.of("ws1")), Optional.empty(), Optional.of(area),
                Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty());
    }

    private static Activity activity(Instant at, Activity.Verb verb, String subject)
    {
        return new Activity(verb + ":" + subject, at, verb, Optional.of("owner/repo"), subject, "A change");
    }

    @Test
    void keepsOnlyWhatPassesTheChecks()
    {
        String answer = """
                ```json
                {"summary": "Reviewing storage plugins and finishing the catalog cache.",
                 "names": [{"area": "owner/repo:plugin/storage", "name": "Storage plugins"},
                           {"area": "owner/repo:plugin/catalog", "name": "Catalog"},
                           {"area": "owner/repo", "name": "Everything else in the whole repository"}],
                 "explore": []}
                ```""";

        assertThat(namer.named(answer, PROFILE, OTHERS, TODAY, NOW)).contains(new AreaNaming(TODAY, NOW, Optional.of("Reviewing storage plugins and finishing the catalog cache."),
                ImmutableMap.of("owner/repo:plugin/storage", "Storage plugins"), ImmutableList.of()));
    }

    @Test
    void keepsAtMostTwoProposalsAmongOthersAreasWithAShortWhy()
    {
        String answer = """
                {"summary": "Reviewing storage plugins.", "names": [],
                 "explore": [{"area": "owner/repo:plugin/storage", "why": "Already the user's own"},
                             {"area": "owner/repo:plugin/planner", "why": "Not an area with open work"},
                             {"area": "owner/repo:plugin/metastore", "why": "Caching, like your storage work"},
                             {"area": "owner/repo:plugin/metastore", "why": "The same area again"},
                             {"area": "owner/repo:docs/guides", "why": "Documents the storage plugin settings you changed in the last two weeks of work"}]}""";

        assertThat(namer.named(answer, PROFILE, OTHERS, TODAY, NOW).orElseThrow().explore())
                .containsExactly(new AreaNaming.Explore("owner/repo:plugin/metastore", "Caching, like your storage work"));
    }

    @Test
    void dropsASummaryOverTwentyWordsAndFailsAnAnswerWithNothingUsable()
    {
        String longSummary = "word ".repeat(AreaNamer.SUMMARY_WORDS + 1).strip();
        assertThat(namer.named("{\"summary\": \"" + longSummary + "\", \"names\": [{\"area\": \"owner/repo\", \"name\": \"Catalog work\"}]}", PROFILE, OTHERS, TODAY, NOW))
                .contains(new AreaNaming(TODAY, NOW, Optional.empty(), ImmutableMap.of("owner/repo", "Catalog work"), ImmutableList.of()));
        // Nothing usable is no naming at all, so the day keeps yesterday's names instead of losing them.
        assertThat(namer.named("{\"summary\": \"" + longSummary + "\", \"names\": []}", PROFILE, OTHERS, TODAY, NOW)).isEmpty();
        assertThat(namer.named("Storage plugins, mostly.", PROFILE, OTHERS, TODAY, NOW)).isEmpty();
    }
}
