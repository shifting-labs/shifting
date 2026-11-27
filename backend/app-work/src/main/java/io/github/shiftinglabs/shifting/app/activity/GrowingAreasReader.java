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

import io.github.shiftinglabs.shifting.app.memory.GrowingAreas;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableMap.toImmutableMap;
import static java.util.Objects.requireNonNull;

/**
 * Where the user is growing: the areas of the focus profile whose work of the last two weeks is new or rising, and whose mastery has not
 * reached Go-to. An area without a gain yet is New.
 */
@Component
public class GrowingAreasReader
        implements GrowingAreas
{
    private final AreaProfiles profiles;
    private final Growth growth;

    public GrowingAreasReader(AreaProfiles profiles, Growth growth)
    {
        this.profiles = requireNonNull(profiles, "profiles is null");
        this.growth = requireNonNull(growth, "growth is null");
    }

    @Override
    public List<Growing> of(String repository)
    {
        Map<String, AreaGrowth.Level> levels = growth.areas().stream().collect(toImmutableMap(AreaGrowth::area, AreaGrowth::level, (first, ignored) -> first));
        return profiles.current().areas().stream()
                .filter(area -> area.repository().equalsIgnoreCase(repository) && area.folder().isPresent())
                .filter(area -> area.trend() == AreaProfile.Trend.NEW || area.trend() == AreaProfile.Trend.RISING)
                .filter(area -> levels.getOrDefault(area.key(), AreaGrowth.Level.NEW) != AreaGrowth.Level.GO_TO)
                .map(area -> new Growing(area.folder().orElseThrow(), how(levels.getOrDefault(area.key(), AreaGrowth.Level.NEW), area.trend())))
                .collect(toImmutableList());
    }

    static String how(AreaGrowth.Level level, AreaProfile.Trend trend)
    {
        String named = switch (level) {
            case NEW -> "New";
            case CONTRIBUTOR -> "Contributor";
            case REGULAR -> "Regular";
            case GO_TO -> "Go-to";
        };
        return named + (trend == AreaProfile.Trend.RISING ? ", rising" : ", just started");
    }
}
