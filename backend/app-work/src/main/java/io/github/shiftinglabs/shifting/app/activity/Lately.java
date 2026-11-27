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
import io.github.shiftinglabs.shifting.core.domain.Activity;
import io.github.shiftinglabs.shifting.core.store.ActivityStore;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Stream;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableMap.toImmutableMap;
import static java.util.Objects.requireNonNull;

/** The Assistant's Lately: the day's summary and each recent area with its share, trend, counts by action and level. */
@Service
public class Lately
{
    private final AreaProfiles areas;
    private final Growth growth;
    private final ActivityStore activities;
    private final Clock clock;

    public Lately(AreaProfiles areas, Growth growth, ActivityStore activities, Clock clock)
    {
        this.areas = requireNonNull(areas, "areas is null");
        this.growth = requireNonNull(growth, "growth is null");
        this.activities = requireNonNull(activities, "activities is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    /**
     * What Lately shows.
     *
     * @param summary at most 20 words from the day's naming, when it ran
     * @param cold whether the profile knows too little yet to explore from: under two areas or 20 actions
     * @param since the user's first action in the window, for a cold start
     */
    public record View(Optional<String> summary, List<Area> areas, boolean cold, Optional<Instant> since)
    {
        public View
        {
            requireNonNull(summary, "summary is null");
            areas = ImmutableList.copyOf(areas);
            requireNonNull(since, "since is null");
        }
    }

    /**
     * One area as its row draws it.
     *
     * @param folder the part of the repository, or the repository itself when the work could not be placed inside it
     * @param share this area's part of recent work, in percent
     * @param trend new, rising, steady or fading
     * @param level new, contributor, regular or go_to, from all-time effort
     * @param before the area's effort 14 days ago
     * @param added the effort the last 14 days added
     * @param next the effort its next level needs, or its own effort once no level is left to reach by effort
     */
    public record Area(String key, String folder, Optional<String> name, int share, String trend, int opened, int reviewed, int merged, String level, int before,
            int added, int next) {}

    public View view()
    {
        AreaProfile profile = areas.current();
        Instant now = clock.instant();
        Instant window = now.minus(AreaProfiles.WINDOW);
        Map<String, AreaGrowth> grown = growth.areas().stream().collect(toImmutableMap(AreaGrowth::area, Function.identity()));
        Map<String, Integer> before = growth.areasAt(window).stream().collect(toImmutableMap(AreaGrowth::area, AreaGrowth::mastery));
        boolean cold = !profile.known();
        Optional<Instant> since = cold ? activities.since(window).stream().findFirst().map(Activity::at) : Optional.empty();
        return new View(profile.summary(), profile.areas().stream()
                .map(area -> area(area, Optional.ofNullable(grown.get(area.key())), before.getOrDefault(area.key(), 0)))
                .collect(toImmutableList()), cold, since);
    }

    static Area area(AreaProfile.Area area, Optional<AreaGrowth> grown, int before)
    {
        Map<Activity.Verb, Integer> counts = area.counts();
        int reviewed = Stream.of(Activity.Verb.REVIEWED, Activity.Verb.APPROVED, Activity.Verb.CHANGES_REQUESTED).mapToInt(verb -> counts.getOrDefault(verb, 0)).sum();
        AreaGrowth.Level level = grown.map(AreaGrowth::level).orElse(AreaGrowth.Level.NEW);
        int effort = grown.map(AreaGrowth::mastery).orElse(0);
        int was = Math.min(before, effort);
        return new Area(area.key(), area.folder().orElse(area.repository()), area.name(), (int) Math.round(area.share() * 100), lower(area.trend().name()),
                counts.getOrDefault(Activity.Verb.OPENED, 0), reviewed, counts.getOrDefault(Activity.Verb.SHIPPED, 0), lower(level.name()), was, effort - was,
                next(level, effort));
    }

    /** The effort the next level needs; Go-to also needs people asking, so an area past its effort shows full until they do. */
    static int next(AreaGrowth.Level level, int effort)
    {
        int needed = switch (level) {
            case NEW -> Growth.CONTRIBUTOR;
            case CONTRIBUTOR -> Growth.REGULAR;
            case REGULAR, GO_TO -> Growth.GO_TO;
        };
        return Math.max(needed, effort);
    }

    private static String lower(String value)
    {
        return value.toLowerCase(Locale.ROOT);
    }
}
