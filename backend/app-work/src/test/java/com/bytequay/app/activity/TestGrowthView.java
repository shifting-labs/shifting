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

import com.bytequay.app.service.InMemoryAppSettingsStore;
import com.bytequay.core.domain.Gain;
import com.bytequay.core.domain.GainRecord;
import com.bytequay.core.store.GainStore;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TestGrowthView
{
    private static final ZoneId ZONE = ZoneId.systemDefault();
    private static final String STORAGE = "owner/repo:plugin/storage";
    private static final String CATALOG = "owner/repo:plugin/catalog";

    @Test
    void drawsEachAreaWeekByWeekAndGroupsItsMilestonesIntoMedals()
    {
        GainStore gains = mock(GainStore.class);
        when(gains.all()).thenReturn(ImmutableList.of(
                record(STORAGE, Gain.Kind.SHIPPED, "owner/repo#5", "2026-11-03T10:00", 8),
                record(CATALOG, Gain.Kind.UNBLOCKED, "owner/repo#34", "2026-11-10T10:00", 3),
                record(STORAGE, Gain.Kind.SHIPPED, "owner/repo#12", "2026-11-17T10:00", 9)));
        AreaProfiles profiles = mock(AreaProfiles.class);
        when(profiles.current()).thenReturn(new AreaProfile(Optional.empty(), ImmutableList.of(new AreaProfile.Area("owner/repo", Optional.of("plugin/storage"),
                Optional.empty(), 0.6, AreaProfile.Trend.RISING, ImmutableMap.of(), ImmutableList.of())), ImmutableMap.of()));
        InMemoryAppSettingsStore settings = new InMemoryAppSettingsStore();
        Instant now = instant("2026-11-18T09:00");
        GrowthView growth = new GrowthView(gains, profiles, settings, Clock.fixed(now, ZONE));

        GrowthView.View view = growth.view();

        assertThat(view.weeks()).containsExactly("2026-11-02", "2026-11-09", "2026-11-16");
        // Storage: 8 and the first merge's 2, then 9 more this week; effort over all time never falls.
        assertThat(view.areas()).extracting(GrowthView.Area::key, GrowthView.Area::level, GrowthView.Area::trend, GrowthView.Area::effort).containsExactly(
                tuple(STORAGE, "contributor", Optional.of("rising"), List.of(10, 10, 19)),
                tuple(CATALOG, "new", Optional.empty(), List.of(0, 3, 3)));
        // The most recently earned first; First step counts both areas.
        assertThat(view.medals()).extracting(GrowthView.Medal::kind).containsExactly("story", "first", "merge", "contrib");
        assertThat(view.medals().get(1).earned()).extracting(GrowthView.Earned::area).containsExactly(STORAGE, CATALOG);
        // The first look sets the mark, so history never pops up as new.
        assertThat(view.seen()).isEqualTo(now);
        assertThat(settings.get("medals.seen")).contains(now.toString());
    }

    private static GainRecord record(String area, Gain.Kind kind, String subject, String at, int effort)
    {
        return new GainRecord(area, new Gain(kind, instant(at), subject, "Title of " + subject, Optional.of("owner/repo"), effort, Optional.empty(), Optional.empty()));
    }

    private static Instant instant(String at)
    {
        return LocalDateTime.parse(at).atZone(ZONE).toInstant();
    }
}
