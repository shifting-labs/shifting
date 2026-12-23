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
import com.google.common.collect.ImmutableSet;
import com.google.common.collect.Lists;
import io.github.shiftinglabs.shifting.app.config.WriteVersion;
import io.github.shiftinglabs.shifting.core.domain.Activity;
import io.github.shiftinglabs.shifting.core.domain.AreaNaming;
import io.github.shiftinglabs.shifting.core.domain.DiffFile;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.domain.PullRequestRef;
import io.github.shiftinglabs.shifting.core.store.ActivityStore;
import io.github.shiftinglabs.shifting.core.store.AreaNamingStore;
import io.github.shiftinglabs.shifting.core.store.PrDiffStore;
import io.github.shiftinglabs.shifting.core.store.PullRequestStore;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableMap.toImmutableMap;
import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static java.util.Comparator.comparingDouble;
import static java.util.Objects.requireNonNull;

/**
 * The areas the user worked in lately, scored in code from the activity ledger: each action weighs by what it was and fades with a
 * five-day half-life, over 14 days. A pull request's areas come from its changed paths, one without them from labels that name a folder
 * the paths show, an item without either from its title's tag, and work that cannot be placed counts for its repository as a whole. Names
 * and the summary come from the day's naming, when there is one.
 */
@Service
public class AreaProfiles
{
    static final Duration WINDOW = Duration.ofDays(14);
    static final Duration HALF_LIFE = Duration.ofDays(5);
    static final int SHOWN = 6;

    private static final Duration WEEK = Duration.ofDays(7);
    private static final int AREAS_PER_ITEM = 3;
    private static final int TITLES = 5;
    private static final List<String> SOURCES = ImmutableList.of("activity", "area_naming");

    private final ActivityStore activities;
    private final AreaNamingStore namings;
    private final PullRequestStore pullRequests;
    private final PrDiffStore diffs;
    private final WriteVersion writes;
    private final Clock clock;
    // ponytail: a pull request's changed paths are read once per process, which loads its patches too; a paths-only read if this shows up.
    private final Map<Long, List<String>> changedPaths = new ConcurrentHashMap<>();
    // ponytail: labels are read once per process too; one added later places its pull request after a restart.
    private final Map<Long, List<String>> labels = new ConcurrentHashMap<>();
    private volatile Optional<Cached> cached = Optional.empty();

    public AreaProfiles(ActivityStore activities, AreaNamingStore namings, PullRequestStore pullRequests, PrDiffStore diffs, WriteVersion writes, Clock clock)
    {
        this.activities = requireNonNull(activities, "activities is null");
        this.namings = requireNonNull(namings, "namings is null");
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
        LocalDate today = LocalDate.ofInstant(now, ZoneId.systemDefault());
        String version = writes.current(SOURCES) + "@" + today;
        Optional<AreaProfile> fresh = cached.filter(last -> last.version().equals(version)).map(Cached::profile);
        if (fresh.isPresent()) {
            return fresh.get();
        }
        // Yesterday's words still fit until today's naming runs; older ones would describe a different week.
        AreaProfile profile = profile(activities.since(now.minus(WINDOW)), namings.latest().filter(naming -> !naming.day().isBefore(today.minusDays(1))), now);
        cached = Optional.of(new Cached(version, profile));
        return profile;
    }

    AreaProfile profile(List<Activity> recent, Optional<AreaNaming> naming, Instant now)
    {
        Map<String, List<String>> placed = place(recent);
        Map<Key, Tally> tallies = new LinkedHashMap<>();
        // The newest first, so each area lists its latest titles first.
        for (Activity activity : Lists.reverse(recent)) {
            // Being asked to review is someone else's act; it marks an area for its medal, not the user's focus.
            if (activity.repository().isEmpty() || activity.verb() == Activity.Verb.ASKED) {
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
                tallies.computeIfAbsent(new Key(activity.repository().get(), folder), ignored -> new Tally()).add(activity, faded, weight, lastWeek);
            }
        }
        double total = tallies.values().stream().mapToDouble(tally -> tally.score).sum();
        Map<String, String> names = naming.map(AreaNaming::names).orElse(ImmutableMap.of());
        Map<String, String> explore = naming.map(AreaNaming::explore).orElse(ImmutableList.of()).stream()
                .collect(toImmutableMap(AreaNaming.Explore::area, AreaNaming.Explore::why, (first, ignored) -> first));
        return new AreaProfile(naming.flatMap(AreaNaming::summary), tallies.entrySet().stream()
                .sorted(comparingDouble(entry -> -entry.getValue().score))
                .limit(SHOWN)
                .map(entry -> {
                    Key key = entry.getKey();
                    Tally tally = entry.getValue();
                    String area = key.folder().map(folder -> key.repository() + ":" + folder).orElse(key.repository());
                    return new AreaProfile.Area(key.repository(), key.folder(), Optional.ofNullable(names.get(area)), Math.min(1, tally.score / total), tally.trend(),
                            tally.counts, tally.titles.stream().limit(TITLES).collect(toImmutableList()));
                })
                .collect(toImmutableList()), explore);
    }

    /**
     * The area a pull request falls in, as an area key: by its changed paths when they were ever read, using the containers the user's own
     * areas in that repository show, else as an item without them.
     */
    public String areaOf(String repository, long pullRequestId, String title, AreaProfile profile)
    {
        Set<String> containers = folders(repository, profile).stream()
                .filter(folder -> folder.contains("/"))
                .map(folder -> folder.substring(0, folder.indexOf('/')))
                .collect(toImmutableSet());
        return AreaKeys.withContainers(containers).areas(paths(pullRequestId)).stream().findFirst()
                .map(folder -> repository + ":" + folder)
                .orElseGet(() -> areaOf(repository, labels(pullRequestId), title, profile));
    }

    /** The area an item without changed paths falls in: a label naming one of the user's folders there, else its title's tag, else the repository. */
    public String areaOf(String repository, List<String> labels, String title, AreaProfile profile)
    {
        return AreaKeys.labelled(labels, folders(repository, profile)).stream().findFirst()
                .or(() -> AreaKeys.tag(title))
                .map(folder -> repository + ":" + folder)
                .orElse(repository);
    }

    private static Set<String> folders(String repository, AreaProfile profile)
    {
        return profile.areas().stream().filter(area -> area.repository().equals(repository)).flatMap(area -> area.folder().stream()).collect(toImmutableSet());
    }

    /** Each item's main area as an area key, the one it changed most; an item that cannot be placed belongs to its repository. */
    public Map<String, String> mainAreas(List<Activity> activities)
    {
        Map<String, List<String>> placed = place(activities);
        Map<String, String> main = new HashMap<>();
        activities.stream().filter(activity -> activity.repository().isPresent()).forEach(activity -> main.putIfAbsent(activity.subject(),
                Optional.ofNullable(placed.get(activity.subject())).filter(folders -> !folders.isEmpty())
                        .map(folders -> activity.repository().get() + ":" + folders.getFirst()).orElse(activity.repository().get())));
        return main;
    }

    /**
     * Each item's areas, the most-changed first, by repository so a container is found from all of that repository's paths; an item
     * without paths goes where its labels name a folder those paths show, else by its title's tag.
     */
    private Map<String, List<String>> place(List<Activity> recent)
    {
        Map<String, Long> ids = new HashMap<>();
        Map<String, List<String>> pathsBySubject = new HashMap<>();
        Map<String, List<String>> pathsByRepository = new HashMap<>();
        Map<String, Activity> items = new LinkedHashMap<>();
        recent.stream().filter(activity -> activity.repository().isPresent()).forEach(activity -> items.putIfAbsent(activity.subject(), activity));
        items.forEach((subject, activity) -> pullRequest(subject).ifPresent(id -> {
            ids.put(subject, id);
            List<String> paths = paths(id);
            if (!paths.isEmpty()) {
                pathsBySubject.put(subject, paths);
                pathsByRepository.computeIfAbsent(activity.repository().get(), ignored -> new ArrayList<>()).addAll(paths);
            }
        }));
        Map<String, AreaKeys> keys = new HashMap<>();
        pathsByRepository.forEach((repository, paths) -> keys.put(repository, AreaKeys.of(paths)));
        Map<String, List<String>> placed = new HashMap<>();
        Map<String, Set<String>> folders = new HashMap<>();
        pathsBySubject.forEach((subject, paths) -> {
            String repository = items.get(subject).repository().get();
            List<String> areas = keys.get(repository).areas(paths);
            placed.put(subject, areas.stream().limit(AREAS_PER_ITEM).collect(toImmutableList()));
            folders.computeIfAbsent(repository, ignored -> new HashSet<>()).addAll(areas);
        });
        items.forEach((subject, activity) -> {
            if (placed.containsKey(subject)) {
                return;
            }
            Set<String> known = folders.getOrDefault(activity.repository().get(), ImmutableSet.of());
            Optional.ofNullable(ids.get(subject)).map(id -> AreaKeys.labelled(labels(id), known)).filter(found -> !found.isEmpty())
                    .map(found -> found.stream().limit(AREAS_PER_ITEM).collect(toImmutableList()))
                    .or(() -> AreaKeys.tag(activity.title()).map(ImmutableList::of))
                    .ifPresent(areas -> placed.put(subject, areas));
        });
        return placed;
    }

    /** The files a pull request such as "acme/warehouse#12" changes, once its diff was read; none for anything else. */
    public List<String> changedFiles(String subject)
    {
        return pullRequest(subject).map(this::paths).orElse(ImmutableList.of());
    }

    /** Every file the repository's stored pull requests change, of those whose diff was read. */
    public List<String> changedPaths(String repository)
    {
        return pullRequests.findAttentionCandidates().stream().filter(pr -> pr.repo().equalsIgnoreCase(repository)).flatMap(pr -> paths(pr.id()).stream()).distinct()
                .collect(toImmutableList());
    }

    private Optional<Long> pullRequest(String subject)
    {
        return pullRequestId(pullRequests, subject);
    }

    /** The stored pull request a subject such as "acme/warehouse#12" names, when it is one. */
    static Optional<Long> pullRequestId(PullRequestStore pullRequests, String subject)
    {
        return PullRequestRef.parse(subject).flatMap(ref -> pullRequests.findIdByRepoAndNumber(ref.repoFullName(), ref.number()));
    }

    private List<String> labels(long pullRequestId)
    {
        return labels.computeIfAbsent(pullRequestId, id -> pullRequests.findById(id).map(PullRequest::labels).orElse(ImmutableList.of()));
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
            case APPROVED, CHANGES_REQUESTED, REVIEWED, MERGED, PUSHED, OPENED, PICK_FINISHED -> 2;
            case COMMENTED, PROMPTED, EDITED, TASK_DONE, WORK_DONE, CLOSED, LESSON_KEPT, ANSWERED -> 1;
            case READ, PICK_OPENED -> 0.5;
            case ASKED -> 0;
        };
    }

    private static final class Tally
    {
        private final Map<Activity.Verb, Integer> counts = new EnumMap<>(Activity.Verb.class);
        private final Set<String> titles = new LinkedHashSet<>();
        private double score;
        private double lastWeek;
        private double weekBefore;

        void add(Activity activity, double faded, double weight, boolean recent)
        {
            counts.merge(activity.verb(), 1, Integer::sum);
            titles.add(activity.title());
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
