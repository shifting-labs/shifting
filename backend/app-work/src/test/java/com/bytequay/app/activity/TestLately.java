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

import com.bytequay.core.domain.Activity;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TestLately
{
    @Test
    void drawsEachAreaWithItsShareCountsAndLevel()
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

        Lately.View view = new Lately(areas, growth).view();

        assertThat(view.summary()).contains("Reviewing storage plugins");
        // Reviews count every kind of review; reads count for nothing here; an area never grown in is New.
        assertThat(view.areas()).containsExactly(
                new Lately.Area("owner/repo:plugin/storage", "plugin/storage", Optional.of("Storage plugins"), 42, "rising", 3, 6, 2, "regular"),
                new Lately.Area("owner/gateway", "owner/gateway", Optional.empty(), 12, "fading", 0, 0, 0, "new"));
    }
}
