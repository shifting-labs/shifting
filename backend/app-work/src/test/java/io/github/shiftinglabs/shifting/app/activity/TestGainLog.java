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

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.shifting.app.config.WriteVersion;
import io.github.shiftinglabs.shifting.app.service.InMemoryAppSettingsStore;
import io.github.shiftinglabs.shifting.core.domain.Activity;
import io.github.shiftinglabs.shifting.core.domain.Gain;
import io.github.shiftinglabs.shifting.core.domain.GainRecord;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.store.ActivityStore;
import io.github.shiftinglabs.shifting.core.store.GainStore;
import io.github.shiftinglabs.shifting.core.store.PullRequestStore;
import org.junit.jupiter.api.Test;
import org.mockito.MockMakers;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class TestGainLog
{
    private static final Instant NOW = Instant.parse("2026-11-17T09:00:00Z");

    @Test
    void keepsEachGainWithTheAreaItStrengthenedMostOnceTheLedgerMoves()
    {
        Gain shipped = new Gain(Gain.Kind.SHIPPED, NOW, "owner/repo#12", "Expose snapshot id", Optional.of("owner/repo"), 7, Optional.empty(), Optional.empty());
        Gain learned = new Gain(Gain.Kind.LEARNED, NOW, "memory:m1", "Read snapshot ids from committed metadata", Optional.of("owner/repo"), 1, Optional.empty(), Optional.empty());
        Gain elsewhere = new Gain(Gain.Kind.CLOSED, NOW, "task:7f3c", "Add a cache", Optional.empty(), 1, Optional.empty(), Optional.empty());
        Gains gains = mock(Gains.class);
        when(gains.recent(any())).thenReturn(ImmutableList.of(shipped, learned, elsewhere));
        AreaProfiles profiles = mock(AreaProfiles.class);
        when(profiles.mainAreas(any())).thenReturn(ImmutableMap.of("owner/repo#12", "owner/repo:plugin/storage"));
        GainStore store = mock(GainStore.class);
        GainLog log = new GainLog(gains, profiles, mock(ActivityStore.class), mock(PullRequestStore.class), new InMemoryAppSettingsStore(), store,
                new WriteVersion(), Clock.fixed(NOW, ZoneOffset.UTC));

        log.keep();
        log.keep();

        // A gain placed in no area counts for its repository; one that belongs to no repository has nothing to strengthen.
        verify(store, times(1)).saveAll(ImmutableList.of(new GainRecord("owner/repo:plugin/storage", shipped), new GainRecord("owner/repo", learned)));
    }

    @Test
    void makesTheFirstStepIntoAnAreaNoKeptGainReachedALearnedGain()
    {
        ImmutableList<Activity> window = ImmutableList.of(
                activity(Activity.Verb.READ, "owner/repo#1", 1),
                activity(Activity.Verb.COMMENTED, "owner/repo#2", 2),
                activity(Activity.Verb.APPROVED, "owner/repo#3", 3),
                activity(Activity.Verb.COMMENTED, "owner/repo#4", 4),
                activity(Activity.Verb.LESSON_KEPT, "memory:m1", 5),
                activity(Activity.Verb.COMMENTED, "owner/repo#6", 6),
                activity(Activity.Verb.COMMENTED, "owner/repo#7", 7));
        ImmutableMap<String, String> areas = ImmutableMap.<String, String>builder()
                .put("owner/repo#1", "owner/repo:plugin/storage").put("owner/repo#2", "owner/repo:plugin/storage").put("owner/repo#3", "owner/repo:plugin/storage")
                .put("owner/repo#4", "owner/repo:plugin/catalog").put("memory:m1", "owner/repo:docs").put("owner/repo#6", "owner/repo:docs")
                .put("owner/repo#7", "owner/repo")
                .buildOrThrow();
        // The catalog has an older merge and docs a kept lesson, so neither is new; being asked about the whole repository leaves it new.
        ImmutableList<GainRecord> kept = ImmutableList.of(
                new GainRecord("owner/repo:plugin/catalog", gain(Gain.Kind.SHIPPED, "owner/repo#9", 0)),
                new GainRecord("owner/repo:docs", gain(Gain.Kind.LEARNED, "memory:m1", 5)),
                new GainRecord("owner/repo", gain(Gain.Kind.ASKED, "owner/repo#8", 0)));

        ImmutableList<GainRecord> firsts = ImmutableList.copyOf(GainLog.firsts(window, areas, kept));

        assertThat(firsts).containsExactly(
                new GainRecord("owner/repo:plugin/storage", new Gain(Gain.Kind.LEARNED, NOW.plusSeconds(2), "owner/repo#2", "First step in plugin/storage",
                        Optional.of("owner/repo"), 1, Optional.empty(), Optional.empty())),
                new GainRecord("owner/repo", new Gain(Gain.Kind.LEARNED, NOW.plusSeconds(7), "owner/repo#7", "First step in owner/repo", Optional.of("owner/repo"), 1,
                        Optional.empty(), Optional.empty())));
        // Once kept, each is found again as it was.
        assertThat(GainLog.firsts(window, areas, ImmutableList.<GainRecord>builder().addAll(kept).addAll(firsts).build())).isEqualTo(firsts);
    }

    @Test
    void keepsAsksAndOnceTheMergesBeforeTheLedger()
    {
        Activity asked = new Activity("ASKED:owner/repo#48@1", NOW, Activity.Verb.ASKED, Optional.of("owner/repo"), "owner/repo#48", "Bound the catalog cache");
        ActivityStore activities = mock(ActivityStore.class);
        when(activities.since(any())).thenReturn(ImmutableList.of(asked));
        Gain old = new Gain(Gain.Kind.SHIPPED, NOW.minus(Duration.ofDays(120)), "owner/repo#5", "Retry snapshot commits", Optional.of("owner/repo"), 4, Optional.empty(),
                Optional.empty());
        PullRequest merged = mock(PullRequest.class, withSettings().mockMaker(MockMakers.INLINE));
        when(merged.repo()).thenReturn("owner/repo");
        when(merged.id()).thenReturn(5L);
        when(merged.title()).thenReturn("Retry snapshot commits");
        Gains gains = mock(Gains.class);
        when(gains.recent(any())).thenReturn(ImmutableList.of());
        when(gains.merged(merged)).thenReturn(Optional.of(old));
        PullRequest asking = mock(PullRequest.class, withSettings().mockMaker(MockMakers.INLINE));
        when(asking.author()).thenReturn("riley");
        PullRequestStore pullRequests = mock(PullRequestStore.class);
        when(pullRequests.findIdByRepoAndNumber("owner/repo", 48)).thenReturn(Optional.of(48L));
        when(pullRequests.findById(48L)).thenReturn(Optional.of(asking));
        when(pullRequests.findMergedBetween(NOW.minus(Duration.ofDays(180)), NOW.minus(Duration.ofDays(90)))).thenReturn(ImmutableList.of(merged));
        AreaProfiles profiles = mock(AreaProfiles.class);
        when(profiles.mainAreas(any())).thenReturn(ImmutableMap.of("owner/repo#48", "owner/repo:plugin/catalog"));
        when(profiles.areaOf(eq("owner/repo"), eq(5L), eq("Retry snapshot commits"), any())).thenReturn("owner/repo:plugin/storage");
        GainStore store = mock(GainStore.class);
        InMemoryAppSettingsStore settings = new InMemoryAppSettingsStore();
        GainLog log = new GainLog(gains, profiles, activities, pullRequests, settings, store, new WriteVersion(), Clock.fixed(NOW, ZoneOffset.UTC));

        log.keep();
        // After a restart the asks are kept again, each with whose change asked, and the import does not run twice.
        new GainLog(gains, profiles, activities, pullRequests, settings, store, new WriteVersion(), Clock.fixed(NOW, ZoneOffset.UTC)).keep();

        verify(store, times(2)).saveAll(ImmutableList.of(new GainRecord("owner/repo:plugin/catalog",
                new Gain(Gain.Kind.ASKED, NOW, "owner/repo#48", "Bound the catalog cache", Optional.of("owner/repo"), 1, Optional.empty(), Optional.of("riley")))));
        verify(store, times(1)).saveAll(ImmutableList.of(new GainRecord("owner/repo:plugin/storage", old)));
    }

    private static Activity activity(Activity.Verb verb, String subject, int second)
    {
        return new Activity(verb + ":" + subject, NOW.plusSeconds(second), verb, Optional.of("owner/repo"), subject, "Change " + subject);
    }

    private static Gain gain(Gain.Kind kind, String subject, int second)
    {
        return new Gain(kind, NOW.plusSeconds(second), subject, "Change " + subject, Optional.of("owner/repo"), 1, Optional.empty(), Optional.empty());
    }
}
