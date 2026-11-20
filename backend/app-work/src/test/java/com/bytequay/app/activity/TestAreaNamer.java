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
package com.bytequay.app.activity;

import com.bytequay.app.agent.runtime.LaneAgents;
import com.bytequay.app.service.ai.TextOnlyHelper;
import com.bytequay.app.service.credentials.CredentialService;
import com.bytequay.app.service.settings.ModelSettingsService;
import com.bytequay.core.domain.Activity;
import com.bytequay.core.domain.AreaNaming;
import com.bytequay.core.store.AreaNamingStore;
import com.bytequay.core.store.PullRequestStore;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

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

    private final AreaNamer namer = new AreaNamer(mock(AreaProfiles.class), mock(AreaNamingStore.class), mock(PullRequestStore.class), mock(CredentialService.class),
            mock(ModelSettingsService.class), mock(LaneAgents.class), mock(TextOnlyHelper.class), new ObjectMapper(), Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void givesTheModelOnlyCountedFacts()
    {
        assertThat(AreaNamer.facts(PROFILE, ImmutableList.of())).isEqualTo("""
                Areas, the largest share of recent work first:
                - owner/repo:plugin/storage | 60% | rising | shipped 1, approved 3 | "Evict stale snapshots"; "Cache views by their keys"
                - owner/repo | 40% | new | prompted 2 | "Add a cache\"""");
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
