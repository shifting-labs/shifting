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
import io.github.shiftinglabs.shifting.core.domain.Activity;
import io.github.shiftinglabs.shifting.core.store.ActivityStore;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TestLately
{
    @Test
    void drawsEachAreaWithItsShareCountsLevelAndFourteenDaysOfGrowth()
    {
        AreaProfile.Area storage = new AreaProfile.Area("owner/repo", Optional.of("plugin/storage"), Optional.of("Storage plugins"), 0.423, AreaProfile.Trend.RISING,
                ImmutableMap.of(Activity.Verb.OPENED, 3, Activity.Verb.REVIEWED, 4, Activity.Verb.APPROVED, 2, Activity.Verb.SHIPPED, 2, Activity.Verb.READ, 5),
                ImmutableList.of());
        AreaProfile.Area gateway = new AreaProfile.Area("owner/gateway", Optional.empty(), Optional.empty(), 0.12, AreaProfile.Trend.FADING,
                ImmutableMap.of(Activity.Verb.COMMENTED, 1), ImmutableList.of());
        AreaProfiles areas = mock(AreaProfiles.class);
        when(areas.current()).thenReturn(new AreaProfile(Optional.of("Reviewing storage plugins"), ImmutableList.of(storage, gateway), ImmutableMap.of()));
        Growth growth = mock(Growth.class);
        when(growth.areas()).thenReturn(ImmutableList.of(new AreaGrowth("owner/repo:plugin/storage", AreaGrowth.Level.REGULAR, 48, 0, Optional.empty(), ImmutableMap.of(),
                ImmutableMap.of(), Instant.EPOCH, Instant.EPOCH, ImmutableList.of())));
        when(growth.areasAt(any())).thenReturn(ImmutableList.of(new AreaGrowth("owner/repo:plugin/storage", AreaGrowth.Level.CONTRIBUTOR, 40, 0, Optional.empty(),
                ImmutableMap.of(), ImmutableMap.of(), Instant.EPOCH, Instant.EPOCH, ImmutableList.of())));

        ActivityStore activities = mock(ActivityStore.class);
        Instant first = Instant.parse("2026-11-10T09:00:00Z");
        when(activities.since(any())).thenReturn(ImmutableList.of(new Activity("SHIPPED:owner/repo#12@1", first, Activity.Verb.SHIPPED, Optional.of("owner/repo"),
                "owner/repo#12", "Expose snapshot id")));

        Lately.View view = new Lately(areas, growth, activities, Clock.fixed(first.plus(Duration.ofDays(3)), ZoneOffset.UTC)).view();

        assertThat(view.summary()).contains("Reviewing storage plugins");
        // 17 actions in two areas is a cold start, which Lately dates from the first action.
        assertThat(view.cold()).isTrue();
        assertThat(view.since()).contains(first);
        // Reviews count every kind of review; reads count for nothing here; an area never grown in is New, ten effort from Contributor.
        assertThat(view.areas()).containsExactly(
                new Lately.Area("owner/repo:plugin/storage", "plugin/storage", Optional.of("Storage plugins"), 42, "rising", 3, 6, 2, "regular", 40, 8, 120),
                new Lately.Area("owner/gateway", "owner/gateway", Optional.empty(), 12, "fading", 0, 0, 0, "new", 0, 0, 10));
        // Past Go-to's effort without enough people asking, the bar is full until they do.
        assertThat(Lately.next(AreaGrowth.Level.REGULAR, 150)).isEqualTo(150);
    }
}
