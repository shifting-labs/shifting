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

import com.bytequay.app.config.WriteVersion;
import com.bytequay.core.domain.Activity;
import com.bytequay.core.domain.DiffFile;
import com.bytequay.core.store.ActivityStore;
import com.bytequay.core.store.PrDiffStore;
import com.bytequay.core.store.PullRequestStore;
import com.google.common.collect.ImmutableList;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static java.util.Comparator.comparingDouble;
import static java.util.Objects.requireNonNull;

/**
 * The areas the user worked in lately, scored in code from the activity ledger: each action weighs by what it was and fades with a
 * five-day half-life, over 14 days. A pull request's areas come from its changed paths, an item without them from its title's tag, and
 * work that cannot be placed counts for its repository as a whole.
 */
@Service
public class AreaProfiles
{
    static final Duration WINDOW = Duration.ofDays(14);
    static final Duration HALF_LIFE = Duration.ofDays(5);
    static final int SHOWN = 6;

    private static final Duration WEEK = Duration.ofDays(7);
    private static final int AREAS_PER_ITEM = 3;
    private static final List<String> SOURCES = ImmutableList.of("activity");
    private static final Pattern NUMBERED = Pattern.compile("(.+/.+)#(\\d+)");

    private final ActivityStore activities;
    private final PullRequestStore pullRequests;
    private final PrDiffStore diffs;
    private final WriteVersion writes;
    private final Clock clock;
    // ponytail: a pull request's changed paths are read once per process, which loads its patches too; a paths-only read if this shows up.
    private final Map<Long, List<String>> changedPaths = new ConcurrentHashMap<>();
    private volatile Optional<Cached> cached = Optional.empty();

    public AreaProfiles(ActivityStore activities, PullRequestStore pullRequests, PrDiffStore diffs, WriteVersion writes, Clock clock)
    {
        this.activities = requireNonNull(activities, "activities is null");
        this.pullRequests = requireNonNull(pullRequests, "pullRequests is null");
        this.diffs = requireNonNull(diffs, "diffs is null");
        this.writes = requireNonNull(writes, "writes is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    private record Cached(String version, AreaProfile profile) {}

    private record Key(String repository, Optional<String> folder) {}

    public AreaProfile current()
    {
        Instant now = clock.instant();
        String version = writes.current(SOURCES) + "@" + LocalDate.ofInstant(now, ZoneId.systemDefault());
        Optional<AreaProfile> fresh = cached.filter(last -> last.version().equals(version)).map(Cached::profile);
        if (fresh.isPresent()) {
            return fresh.get();
        }
        AreaProfile profile = profile(activities.since(now.minus(WINDOW)), now);
        cached = Optional.of(new Cached(version, profile));
        return profile;
    }

    AreaProfile profile(List<Activity> recent, Instant now)
    {
        Map<String, List<String>> placed = place(recent);
        Map<Key, Tally> tallies = new LinkedHashMap<>();
        for (Activity activity : recent) {
            if (activity.repository().isEmpty()) {
                continue;
            }
            List<String> folders = placed.getOrDefault(activity.subject(), ImmutableList.of());
            List<Optional<String>> keys = folders.isEmpty() ? ImmutableList.of(Optional.empty()) : folders.stream().map(Optional::of).collect(toImmutableList());
            Duration age = Duration.between(activity.at(), now);
            // An item in several areas splits its weight, so a wide change does not count three times.
            double weight = weight(activity.verb()) / keys.size();
            double faded = weight * Math.pow(2, -(double) age.toMillis() / HALF_LIFE.toMillis());
            boolean lastWeek = age.compareTo(WEEK) < 0;
            for (Optional<String> folder : keys) {
                tallies.computeIfAbsent(new Key(activity.repository().get(), folder), ignored -> new Tally()).add(activity.verb(), faded, weight, lastWeek);
            }
        }
        double total = tallies.values().stream().mapToDouble(tally -> tally.score).sum();
        return new AreaProfile(tallies.entrySet().stream()
                .sorted(comparingDouble(entry -> -entry.getValue().score))
                .limit(SHOWN)
                .map(entry -> new AreaProfile.Area(entry.getKey().repository(), entry.getKey().folder(), Math.min(1, entry.getValue().score / total),
                        entry.getValue().trend(), entry.getValue().counts))
                .collect(toImmutableList()));
    }

    /** Each item's areas, the most-changed first, by repository so a container is found from all of that repository's paths. */
    private Map<String, List<String>> place(List<Activity> recent)
    {
        Map<String, List<String>> pathsBySubject = new HashMap<>();
        Map<String, List<String>> pathsByRepository = new HashMap<>();
        Map<String, Activity> items = new LinkedHashMap<>();
        recent.stream().filter(activity -> activity.repository().isPresent()).forEach(activity -> items.putIfAbsent(activity.subject(), activity));
        items.forEach((subject, activity) -> pullRequest(subject).map(this::paths).filter(paths -> !paths.isEmpty()).ifPresent(paths -> {
            pathsBySubject.put(subject, paths);
            pathsByRepository.computeIfAbsent(activity.repository().get(), ignored -> new ArrayList<>()).addAll(paths);
        }));
        Map<String, AreaKeys> keys = new HashMap<>();
        pathsByRepository.forEach((repository, paths) -> keys.put(repository, AreaKeys.of(paths)));
        Map<String, List<String>> placed = new HashMap<>();
        items.forEach((subject, activity) -> Optional.ofNullable(pathsBySubject.get(subject))
                .map(paths -> keys.get(activity.repository().get()).areas(paths).stream().limit(AREAS_PER_ITEM).collect(toImmutableList()))
                .or(() -> AreaKeys.tag(activity.title()).map(ImmutableList::of))
                .ifPresent(areas -> placed.put(subject, areas)));
        return placed;
    }

    private Optional<Long> pullRequest(String subject)
    {
        Matcher numbered = NUMBERED.matcher(subject);
        if (!numbered.matches()) {
            return Optional.empty();
        }
        try {
            return pullRequests.findIdByRepoAndNumber(numbered.group(1), Integer.parseInt(numbered.group(2)));
        }
        catch (NumberFormatException tooLong) {
            return Optional.empty();
        }
    }

    private List<String> paths(long pullRequestId)
    {
        return Optional.ofNullable(changedPaths.get(pullRequestId)).orElseGet(() -> {
            List<String> read = diffs.find(pullRequestId, null, null).map(diff -> diff.files().stream().map(DiffFile::filename).collect(toImmutableList()))
                    .orElse(ImmutableList.of());
            // A pull request whose changes were never opened is asked again, since its diff may be read later.
            if (!read.isEmpty()) {
                changedPaths.put(pullRequestId, read);
            }
            return read;
        });
    }

    static double weight(Activity.Verb verb)
    {
        return switch (verb) {
            case SHIPPED -> 3;
            case APPROVED, CHANGES_REQUESTED, REVIEWED, MERGED, PUSHED -> 2;
            case COMMENTED, PROMPTED, EDITED, TASK_DONE, WORK_DONE, CLOSED, LESSON_KEPT -> 1;
            case READ -> 0.5;
        };
    }

    private static final class Tally
    {
        private final Map<Activity.Verb, Integer> counts = new EnumMap<>(Activity.Verb.class);
        private double score;
        private double lastWeek;
        private double weekBefore;

        void add(Activity.Verb verb, double faded, double weight, boolean recent)
        {
            counts.merge(verb, 1, Integer::sum);
            score += faded;
            if (recent) {
                lastWeek += weight;
            }
            else {
                weekBefore += weight;
            }
        }

        AreaProfile.Trend trend()
        {
            if (weekBefore == 0) {
                return AreaProfile.Trend.NEW;
            }
            if (lastWeek > weekBefore * 1.25) {
                return AreaProfile.Trend.RISING;
            }
            return lastWeek < weekBefore * 0.8 ? AreaProfile.Trend.FADING : AreaProfile.Trend.STEADY;
        }
    }
}
