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

import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.shifting.app.story.StoryLink;
import io.github.shiftinglabs.shifting.app.story.StoryLinks;
import io.github.shiftinglabs.shifting.core.domain.AgendaTarget;
import io.github.shiftinglabs.shifting.core.domain.Gain;
import io.github.shiftinglabs.shifting.core.domain.GainRecord;
import io.github.shiftinglabs.shifting.core.domain.PullRequestRef;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.store.ActivityStore;
import io.github.shiftinglabs.shifting.core.store.AppSettingsStore;
import io.github.shiftinglabs.shifting.core.store.GainStore;
import io.github.shiftinglabs.shifting.core.store.PullRequestStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableMap.toImmutableMap;
import static java.util.Objects.requireNonNull;

/**
 * Growth over time: each area's effort over all time week by week, its level and dated milestones, and the medals those milestones make.
 * Worked out from the kept gains on each read. Medals after the last acknowledgment are new; on the first read nothing is.
 */
@Service
public class GrowthView
{
    static final int WEEKS = 26;
    static final int AREAS = 6;
    private static final String SEEN_KEY = "medals.seen";
    private static final Map<String, String> MEDALS = ImmutableMap.<String, String>builder()
            .put("first-gain", "first")
            .put("first-merge", "merge")
            .put("asked", "asked")
            .put("unblocked-10", "r10")
            .put("unblocked-50", "r50")
            .put("contributor", "contrib")
            .put("regular", "regular")
            .put("go-to", "goto")
            .put("story", "story")
            .buildOrThrow();

    private final GainStore gains;
    private final AreaProfiles profiles;
    private final AppSettingsStore settings;
    private final ActivityStore activities;
    private final PullRequestStore pullRequests;
    private final WorkspaceStore workspaces;
    private final StoryLinks stories;
    private final Clock clock;
    // A pull request's row id never changes once stored, so a found one is read once per process; a miss is asked again.
    private final Map<String, Long> pullRequestIds = new ConcurrentHashMap<>();

    public GrowthView(GainStore gains, AreaProfiles profiles, AppSettingsStore settings, ActivityStore activities, PullRequestStore pullRequests, WorkspaceStore workspaces,
            StoryLinks stories, Clock clock)
    {
        this.gains = requireNonNull(gains, "gains is null");
        this.profiles = requireNonNull(profiles, "profiles is null");
        this.settings = requireNonNull(settings, "settings is null");
        this.activities = requireNonNull(activities, "activities is null");
        this.pullRequests = requireNonNull(pullRequests, "pullRequests is null");
        this.workspaces = requireNonNull(workspaces, "workspaces is null");
        this.stories = requireNonNull(stories, "stories is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    /**
     * Growth as the Assistant and Home draw it.
     *
     * @param weeks the Monday of each week shown, oldest first, as ISO dates
     * @param areas the areas with the most effort, the most first
     * @param medals each kind earned, the most recently earned first
     * @param seen when the user last acknowledged new medals
     * @param stories the story each item that earned a medal is told in, by its subject in lower case
     */
    public record View(List<String> weeks, List<Area> areas, List<Medal> medals, Instant seen, Map<String, StoryLink> stories) {}

    /**
     * One area over time.
     *
     * @param level new, contributor, regular or go_to
     * @param trend rising, steady, new or fading over 14 days; empty when the user has not worked there lately
     * @param effort its effort over all time at the end of each week shown
     */
    public record Area(String key, String level, int mastery, Optional<String> trend, List<Integer> effort, List<AreaGrowth.Milestone> milestones) {}

    /**
     * One kind of medal.
     *
     * @param kind first, merge, asked, r10, r50, contrib, regular, goto or story
     * @param earned where and when, the oldest first
     */
    public record Medal(String kind, List<Earned> earned) {}

    /**
     * @param subject the item that earned it, such as "owner/repo#12"
     * @param title that item's title, when a gain or the ledger still names it
     * @param target where that item opens in the app: a pull request, issue, task or work item of a watched repository
     */
    public record Earned(String area, Instant at, String subject, Optional<String> title, Optional<AgendaTarget> target) {}

    public View view()
    {
        List<GainRecord> records = gains.all();
        ZoneId zone = ZoneId.systemDefault();
        LocalDate monday = LocalDate.ofInstant(clock.instant(), zone).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        LocalDate first = records.stream().findFirst()
                .map(record -> LocalDate.ofInstant(record.gain().at(), zone).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)))
                .filter(day -> day.isAfter(monday.minusWeeks(WEEKS)))
                .orElse(monday.minusWeeks(WEEKS - 1));
        List<LocalDate> weeks = Stream.iterate(first, day -> !day.isAfter(monday), day -> day.plusWeeks(1)).collect(toImmutableList());
        // ponytail: one pass over the gains per week shown, at most 26; a running tally if the log grows past a few thousand gains.
        List<Map<String, Integer>> ends = weeks.stream()
                .map(week -> week.plusWeeks(1).atStartOfDay(zone).toInstant())
                .map(end -> Growth.grow(records.stream().filter(record -> record.gain().at().isBefore(end)).collect(toImmutableList()), end).stream()
                        .collect(toImmutableMap(AreaGrowth::area, AreaGrowth::mastery)))
                .collect(toImmutableList());
        List<AreaGrowth> grown = Growth.grow(records, clock.instant());
        Map<String, String> trends = profiles.current().areas().stream()
                .collect(toImmutableMap(AreaProfile.Area::key, area -> lower(area.trend().name()), (kept, ignored) -> kept));
        List<Area> areas = grown.stream()
                .filter(area -> area.mastery() > 0)
                .limit(AREAS)
                .map(area -> new Area(area.area(), lower(area.level().name()), area.mastery(), Optional.ofNullable(trends.get(area.area())),
                        ends.stream().map(end -> end.getOrDefault(area.area(), 0)).collect(toImmutableList()), area.milestones()))
                .collect(toImmutableList());
        Map<String, String> titles = titles(records, grown);
        Map<String, Optional<String>> repositories = new HashMap<>();
        records.forEach(record -> repositories.putIfAbsent(record.gain().subject(), record.gain().repository()));
        Map<String, String> watched = workspaces.findAll().stream()
                .collect(toImmutableMap(workspace -> workspace.monitoredRepository().fullName().toLowerCase(Locale.ROOT), Workspace::id, (kept, ignored) -> kept));
        Map<String, List<Earned>> medals = new LinkedHashMap<>();
        grown.forEach(area -> area.milestones().forEach(milestone -> Optional.ofNullable(MEDALS.get(milestone.kind()))
                .ifPresent(kind -> medals.computeIfAbsent(kind, ignored -> new ArrayList<>()).add(new Earned(area.area(), milestone.at(), milestone.subject(),
                        Optional.ofNullable(titles.get(milestone.subject())), target(milestone.subject(), repositories.getOrDefault(milestone.subject(), Optional.empty()),
                        watched))))));
        List<Medal> earned = medals.entrySet().stream()
                .map(entry -> new Medal(entry.getKey(), entry.getValue().stream().sorted(Comparator.comparing(Earned::at)).collect(toImmutableList())))
                .sorted(Comparator.comparing((Medal medal) -> medal.earned().getLast().at()).reversed())
                .collect(toImmutableList());
        return new View(weeks.stream().map(LocalDate::toString).collect(toImmutableList()), areas, earned, seen(),
                stories.of(earned.stream().flatMap(medal -> medal.earned().stream()).map(Earned::subject).toList()));
    }

    /**
     * The title of each item that earned a milestone. A first step's own gain names the area instead, so the item's other gains name it,
     * else the ledger, which keeps 90 days.
     */
    private Map<String, String> titles(List<GainRecord> records, List<AreaGrowth> grown)
    {
        Map<String, String> titles = new HashMap<>();
        records.stream().map(GainRecord::gain).filter(gain -> !firstStep(gain)).forEach(gain -> titles.put(gain.subject(), gain.title()));
        boolean missing = grown.stream().flatMap(area -> area.milestones().stream()).anyMatch(milestone -> !titles.containsKey(milestone.subject()));
        if (missing) {
            activities.since(clock.instant().minus(ActivityCollector.KEPT)).forEach(activity -> titles.putIfAbsent(activity.subject(), activity.title()));
        }
        return titles;
    }

    private static boolean firstStep(Gain gain)
    {
        return gain.kind() == Gain.Kind.LEARNED && !gain.subject().startsWith("memory:");
    }

    /** Where an item opens: a stored pull request, else an issue of a watched repository; a task or work item in its repository's workspace. */
    private Optional<AgendaTarget> target(String subject, Optional<String> repository, Map<String, String> watched)
    {
        Optional<PullRequestRef> numbered = PullRequestRef.parse(subject);
        if (numbered.isPresent()) {
            String repo = numbered.get().repoFullName();
            int number = numbered.get().number();
            Optional<String> workspace = Optional.ofNullable(watched.get(repo.toLowerCase(Locale.ROOT)));
            Optional<Long> pull = Optional.ofNullable(pullRequestIds.get(subject)).or(() -> pullRequests.findIdByRepoAndNumber(repo, number));
            pull.ifPresent(id -> pullRequestIds.put(subject, id));
            return pull.map(id -> AgendaTarget.pull(id, repo, number, workspace)).or(() -> workspace.map(id -> AgendaTarget.issue(repo, number, id)));
        }
        Optional<String> workspace = repository.map(repo -> watched.get(repo.toLowerCase(Locale.ROOT)));
        if (subject.startsWith("task:")) {
            return workspace.map(id -> AgendaTarget.of(AgendaTarget.Kind.TASK, id, subject.substring("task:".length())));
        }
        if (subject.startsWith("work:")) {
            return workspace.map(id -> AgendaTarget.of(AgendaTarget.Kind.WORK, id, subject.substring("work:".length())));
        }
        return Optional.empty();
    }

    /** Marks every medal so far as seen, so the next new one is the only one shown as new. */
    public View acknowledge()
    {
        settings.put(SEEN_KEY, clock.instant().toString());
        return view();
    }

    private Instant seen()
    {
        return settings.get(SEEN_KEY).map(Instant::parse).orElseGet(() -> {
            // The first read sets the mark, so medals from history never pop up as new.
            Instant now = clock.instant();
            settings.put(SEEN_KEY, now.toString());
            return now;
        });
    }

    private static String lower(String value)
    {
        return value.toLowerCase(Locale.ROOT);
    }
}
