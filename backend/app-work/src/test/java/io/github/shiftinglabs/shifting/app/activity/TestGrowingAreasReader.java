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
import io.github.shiftinglabs.shifting.app.memory.GrowingAreas.Growing;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TestGrowingAreasReader
{
    private final AreaProfiles profiles = mock(AreaProfiles.class);
    private final Growth growth = mock(Growth.class);
    private final GrowingAreasReader reader = new GrowingAreasReader(profiles, growth);

    @Test
    void readsTheAreasWhoseWorkIsNewOrRisingBelowGoTo()
    {
        when(profiles.current()).thenReturn(new AreaProfile(Optional.empty(), ImmutableList.of(
                area("owner/repo", Optional.of("plugin/storage"), AreaProfile.Trend.RISING),
                // No gain there yet, so New.
                area("owner/repo", Optional.of("catalog"), AreaProfile.Trend.NEW),
                // Not growing: already the user's Go-to area, steady work, the repository's root, and another repository.
                area("owner/repo", Optional.of("plugin/metastore"), AreaProfile.Trend.RISING),
                area("owner/repo", Optional.of("docs"), AreaProfile.Trend.STEADY),
                area("owner/repo", Optional.empty(), AreaProfile.Trend.RISING),
                area("owner/other", Optional.of("plugin/storage"), AreaProfile.Trend.RISING)), ImmutableMap.of()));
        when(growth.areas()).thenReturn(ImmutableList.of(grown("owner/repo:plugin/storage", AreaGrowth.Level.CONTRIBUTOR),
                grown("owner/repo:plugin/metastore", AreaGrowth.Level.GO_TO)));

        assertThat(reader.of("Owner/Repo")).containsExactly(new Growing("plugin/storage", "Contributor, rising"), new Growing("catalog", "New, just started"));
    }

    private static AreaProfile.Area area(String repository, Optional<String> folder, AreaProfile.Trend trend)
    {
        return new AreaProfile.Area(repository, folder, Optional.empty(), 0.2, trend, ImmutableMap.of(), ImmutableList.of());
    }

    private static AreaGrowth grown(String area, AreaGrowth.Level level)
    {
        return new AreaGrowth(area, level, 48, 0, Optional.empty(), ImmutableMap.of(), ImmutableMap.of(), Instant.EPOCH, Instant.EPOCH, ImmutableList.of());
    }
}
