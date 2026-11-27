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
import io.github.shiftinglabs.shifting.core.domain.Activity;
import io.github.shiftinglabs.shifting.core.domain.DiffFile;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.domain.StoredPrDiff;
import io.github.shiftinglabs.shifting.core.store.ActivityStore;
import io.github.shiftinglabs.shifting.core.store.AreaNamingStore;
import io.github.shiftinglabs.shifting.core.store.PrDiffStore;
import io.github.shiftinglabs.shifting.core.store.PullRequestStore;
import org.junit.jupiter.api.Test;
import org.mockito.MockMakers;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Optional;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static io.github.shiftinglabs.shifting.app.activity.AreaProfile.Trend.FADING;
import static io.github.shiftinglabs.shifting.app.activity.AreaProfile.Trend.NEW;
import static io.github.shiftinglabs.shifting.core.domain.Activity.Verb.APPROVED;
import static io.github.shiftinglabs.shifting.core.domain.Activity.Verb.PROMPTED;
import static io.github.shiftinglabs.shifting.core.domain.Activity.Verb.READ;
import static io.github.shiftinglabs.shifting.core.domain.Activity.Verb.SHIPPED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.entry;
import static org.assertj.core.api.Assertions.tuple;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class TestAreaProfiles
{
    private static final Instant NOW = Instant.parse("2026-11-17T09:00:00Z");

    @Test
    void scoresEachAreaByWhatTheUserDidThereAndHowLongAgo()
    {
        PullRequestStore pullRequests = mock(PullRequestStore.class);
        PrDiffStore diffs = mock(PrDiffStore.class);
        changes(pullRequests, diffs, 9, "plugin/storage/src/Cache.java", "plugin/storage/src/Evict.java");
        changes(pullRequests, diffs, 12, "plugin/catalog/src/Views.java");
        changes(pullRequests, diffs, 21, "plugin/metastore/Client.java");
        changes(pullRequests, diffs, 22, "plugin/files/Reader.java");
        changes(pullRequests, diffs, 23, "plugin/journal/Topic.java");
        AreaProfiles profiles = new AreaProfiles(mock(ActivityStore.class), mock(AreaNamingStore.class), pullRequests, diffs, new WriteVersion(), Clock.fixed(NOW, ZoneOffset.UTC));

        AreaProfile profile = profiles.profile(ImmutableList.of(
                activity(SHIPPED, "owner/repo#9", "Evict stale snapshots", 1),
                activity(APPROVED, "owner/repo#12", "Cache views by their keys", 9),
                activity(READ, "owner/repo#13", "[core] Tidy the planner", 2),
                activity(PROMPTED, "task:7f3c", "Add a cache", 3),
                activity(READ, "owner/repo#21", "Retry metastore reads", 10),
                activity(READ, "owner/repo#22", "Read file views", 10),
                activity(READ, "owner/repo#23", "Batch topic reads", 10)), Optional.empty(), NOW);

        assertThat(profile.areas()).hasSize(AreaProfiles.SHOWN);
        // The shipped change counts most and is recent; the approval is a week older; a task outside any pull request counts for the repository.
        assertThat(profile.areas().subList(0, 4)).extracting(area -> area.folder().orElse("(repository)"), AreaProfile.Area::trend)
                .containsExactly(tuple("plugin/storage", NEW), tuple("(repository)", NEW), tuple("plugin/catalog", FADING), tuple("core", NEW));
        assertThat(profile.areas().get(0).share()).isCloseTo(0.568, within(0.005));
        assertThat(profile.areas().get(0).counts()).containsExactly(entry(SHIPPED, 1));
        assertThat(profile.areas().get(0).titles()).containsExactly("Evict stale snapshots");
        assertThat(profile.summary()).isEmpty();
    }

    @Test
    void placesAnItemWithoutPathsByALabelThatNamesAFolderThePathsShow()
    {
        PullRequestStore pullRequests = mock(PullRequestStore.class);
        PrDiffStore diffs = mock(PrDiffStore.class);
        changes(pullRequests, diffs, 9, "plugin/storage/src/Cache.java");
        changes(pullRequests, diffs, 12, "plugin/catalog/src/Views.java");
        changes(pullRequests, diffs, 21, "plugin/metastore/Client.java");
        changes(pullRequests, diffs, 22, "plugin/files/Reader.java");
        changes(pullRequests, diffs, 23, "plugin/journal/Topic.java");
        // #30's changes were never opened, so it has no paths; one of its labels names plugin/catalog.
        when(pullRequests.findIdByRepoAndNumber("owner/repo", 30)).thenReturn(Optional.of(30L));
        PullRequest unopened = mock(PullRequest.class, withSettings().mockMaker(MockMakers.INLINE));
        when(unopened.labels()).thenReturn(ImmutableList.of("stale", "catalog"));
        when(pullRequests.findById(30L)).thenReturn(Optional.of(unopened));
        AreaProfiles profiles = new AreaProfiles(mock(ActivityStore.class), mock(AreaNamingStore.class), pullRequests, diffs, new WriteVersion(), Clock.fixed(NOW, ZoneOffset.UTC));

        assertThat(profiles.mainAreas(ImmutableList.of(
                activity(SHIPPED, "owner/repo#9", "Evict stale snapshots", 1),
                activity(APPROVED, "owner/repo#12", "Cache views by their keys", 2),
                activity(READ, "owner/repo#21", "Retry metastore reads", 3),
                activity(READ, "owner/repo#22", "Read file views", 3),
                activity(READ, "owner/repo#23", "Batch topic reads", 3),
                activity(APPROVED, "owner/repo#30", "Speed up view reads", 1)))).containsEntry("owner/repo#30", "owner/repo:plugin/catalog");

        // A pick's item uses the user's own folders there: a pull request's stored labels, an issue's own, then a title's tag.
        AreaProfile profile = new AreaProfile(Optional.empty(), ImmutableList.of(new AreaProfile.Area("owner/repo", Optional.of("plugin/catalog"), Optional.empty(), 1,
                NEW, ImmutableMap.of(), ImmutableList.of())), ImmutableMap.of());
        assertThat(profiles.areaOf("owner/repo", 30, "Speed up view reads", profile)).isEqualTo("owner/repo:plugin/catalog");
        assertThat(profiles.areaOf("owner/repo", ImmutableList.of("catalog"), "Views go stale", profile)).isEqualTo("owner/repo:plugin/catalog");
        assertThat(profiles.areaOf("owner/repo", ImmutableList.of("stale"), "[core] Plans go stale", profile)).isEqualTo("owner/repo:core");
        assertThat(profiles.areaOf("owner/repo", ImmutableList.of("stale"), "Plans go stale", profile)).isEqualTo("owner/repo");
    }

    private static void changes(PullRequestStore pullRequests, PrDiffStore diffs, int number, String... paths)
    {
        when(pullRequests.findIdByRepoAndNumber("owner/repo", number)).thenReturn(Optional.of((long) number));
        StoredPrDiff diff = new StoredPrDiff(Arrays.stream(paths).map(path -> new DiffFile(path, "modified", 1, 1, "")).collect(toImmutableList()), ImmutableList.of());
        when(diffs.find(number, null, null)).thenReturn(Optional.of(diff));
    }

    private static Activity activity(Activity.Verb verb, String subject, String title, int daysAgo)
    {
        return new Activity(verb + ":" + subject + "@" + daysAgo, NOW.minus(Duration.ofDays(daysAgo)), verb, Optional.of("owner/repo"), subject, title);
    }
}
