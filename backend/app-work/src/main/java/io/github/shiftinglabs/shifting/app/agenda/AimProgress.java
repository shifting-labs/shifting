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
package io.github.shiftinglabs.shifting.app.agenda;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.app.activity.ActivityCollector;
import io.github.shiftinglabs.shifting.app.activity.AreaProfiles;
import io.github.shiftinglabs.shifting.app.config.WriteVersion;
import io.github.shiftinglabs.shifting.core.domain.Activity;
import io.github.shiftinglabs.shifting.core.domain.Gain;
import io.github.shiftinglabs.shifting.core.domain.GainRecord;
import io.github.shiftinglabs.shifting.core.store.ActivityStore;
import io.github.shiftinglabs.shifting.core.store.GainStore;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static java.util.Objects.requireNonNull;

/**
 * How much of an aim's area the user knows, counted from the changes they merged or reviewed whose files the app has read. A change whose
 * files were never read counts for nothing, so a bar can start lower than the truth.
 */
@Component
class AimProgress
{
    static final Set<Activity.Verb> REVIEWS = ImmutableSet.of(Activity.Verb.REVIEWED, Activity.Verb.APPROVED, Activity.Verb.CHANGES_REQUESTED);
    private static final int KNOWN_WELL = 10;
    private static final int KNOWN_BETTER = 5;
    private static final List<String> SOURCES = ImmutableList.of("activity", "gain");

    private final GainStore gains;
    private final ActivityStore activities;
    private final AreaProfiles profiles;
    private final WriteVersion writes;
    private final Clock clock;
    private volatile Optional<Cached> cached = Optional.empty();

    AimProgress(GainStore gains, ActivityStore activities, AreaProfiles profiles, WriteVersion writes, Clock clock)
    {
        this.gains = requireNonNull(gains, "gains is null");
        this.activities = requireNonNull(activities, "activities is null");
        this.profiles = requireNonNull(profiles, "profiles is null");
        this.writes = requireNonNull(writes, "writes is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    private record Cached(String version, List<Change> changes) {}

    /** One change of the user's, or one they reviewed, and the effort behind it. */
    private record Change(String subject, String title, String repository, Instant at, boolean merged, int effort) {}

    /**
     * What the user did in one part.
     *
     * @param level 0 for a part they have not touched, then 1 to 3 by the effort they put in
     */
    record Known(int level, int merged, int reviews)
    {
        static final Known NONE = new Known(0, 0, 0);
    }

    /**
     * @param parts one for each of the aim's parts, in their order
     * @param last the newest change of the user's in the area
     */
    record Progress(List<Known> parts, Optional<String> last) {}

    /**
     * How far the user is with the aim.
     *
     * @param today the refs on today's list, which are not behind the user yet
     */
    Progress of(Aim aim, Set<String> today)
    {
        Map<Change, List<String>> here = new LinkedHashMap<>();
        for (Change change : changes()) {
            if (change.repository().equalsIgnoreCase(aim.repository())) {
                List<String> files = profiles.changedFiles(change.subject()).stream().filter(aim::holds).collect(toImmutableList());
                if (!files.isEmpty()) {
                    here.put(change, files);
                }
            }
        }
        return new Progress(aim.parts().stream().map(part -> known(part, here)).collect(toImmutableList()),
                here.keySet().stream().filter(change -> !today.contains("pr:" + change.subject().toLowerCase(Locale.ROOT)))
                        .max(Comparator.comparing(Change::at)).map(Change::title));
    }

    private static Known known(Aim.Part part, Map<Change, List<String>> changes)
    {
        List<Change> touched = changes.entrySet().stream().filter(entry -> part.covers(entry.getValue())).map(Map.Entry::getKey).collect(toImmutableList());
        if (touched.isEmpty()) {
            return Known.NONE;
        }
        int effort = touched.stream().mapToInt(Change::effort).sum();
        int merged = (int) touched.stream().filter(Change::merged).count();
        return new Known(effort >= KNOWN_WELL ? PlanGroup.Part.WELL_KNOWN : effort >= KNOWN_BETTER ? 2 : 1, merged, touched.size() - merged);
    }

    /** Every change that counts, once each: the kept gains, then reviews of changes that have not merged, which count least. */
    private List<Change> changes()
    {
        String version = writes.current(SOURCES);
        Optional<List<Change>> fresh = cached.filter(last -> last.version().equals(version)).map(Cached::changes);
        if (fresh.isPresent()) {
            return fresh.get();
        }
        Map<String, Change> changes = new LinkedHashMap<>();
        gains.all().stream().map(GainRecord::gain)
                .filter(gain -> gain.kind() == Gain.Kind.SHIPPED || gain.kind() == Gain.Kind.UNBLOCKED)
                .forEach(gain -> gain.repository().ifPresent(repository -> changes.put(gain.subject(),
                        new Change(gain.subject(), gain.title(), repository, gain.at(), gain.kind() == Gain.Kind.SHIPPED, gain.effort()))));
        activities.since(clock.instant().minus(ActivityCollector.KEPT)).stream()
                .filter(activity -> REVIEWS.contains(activity.verb()))
                .forEach(activity -> activity.repository().ifPresent(repository -> changes.putIfAbsent(activity.subject(),
                        new Change(activity.subject(), activity.title(), repository, activity.at(), false, 1))));
        List<Change> found = ImmutableList.copyOf(changes.values());
        cached = Optional.of(new Cached(version, found));
        return found;
    }
}
