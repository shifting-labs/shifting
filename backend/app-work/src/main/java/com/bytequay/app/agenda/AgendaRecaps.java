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
package com.bytequay.app.agenda;

import com.bytequay.app.activity.AreaGrowth;
import com.bytequay.app.activity.Finishes;
import com.bytequay.app.activity.Growth;
import com.bytequay.app.story.StoryLink;
import com.bytequay.app.story.StoryLinks;
import com.bytequay.core.domain.Activity;
import com.bytequay.core.domain.AgendaDay;
import com.bytequay.core.domain.Gain;
import com.bytequay.core.domain.GainRecord;
import com.bytequay.core.store.ActivityStore;
import com.bytequay.core.store.AgendaStore;
import com.bytequay.core.store.GainStore;
import com.google.common.collect.Lists;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableMap.toImmutableMap;
import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static java.util.Comparator.comparing;
import static java.util.Comparator.comparingInt;
import static java.util.Comparator.reverseOrder;
import static java.util.Objects.requireNonNull;

/**
 * The day's recap and the week's look-back, in plain code from today's picks and the kept gains. The recap is due at All caught up after
 * a finish, or from the user's usual end of day; the look-back on the first day of a week with a list. Neither is ever sent.
 */
@Service
public class AgendaRecaps
{
    // The usual end of day: the 80th percentile of the last action's time over the last 14 days with any, from at least 5 of them.
    static final int END_DAYS = 14;
    static final int END_MINIMUM = 5;
    private static final double END_PERCENTILE = 0.8;
    private static final int WEEK_ROWS = 5;

    private final AgendaService agenda;
    private final AgendaStore days;
    private final AgendaSettings settings;
    private final GainStore gains;
    private final ActivityStore activities;
    private final StoryLinks stories;
    private final Clock clock;
    private volatile UsualEnd usualEnd = new UsualEnd(LocalDate.MIN, Optional.empty());

    public AgendaRecaps(AgendaService agenda, AgendaStore days, AgendaSettings settings, GainStore gains, ActivityStore activities, StoryLinks stories, Clock clock)
    {
        this.agenda = requireNonNull(agenda, "agenda is null");
        this.days = requireNonNull(days, "days is null");
        this.settings = requireNonNull(settings, "settings is null");
        this.gains = requireNonNull(gains, "gains is null");
        this.activities = requireNonNull(activities, "activities is null");
        this.stories = requireNonNull(stories, "stories is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    /**
     * What is due now: the day's recap, the week's look-back, both or neither; and the week so far, for a door to it.
     *
     * @param thisWeek this week's finished work so far, when there is any
     * @param stories the story each finished item is told in, by its subject in lower case
     */
    public record Recap(Optional<Day> day, Optional<Week> week, Optional<Week> thisWeek, Map<String, StoryLink> stories) {}

    /**
     * The day's recap.
     *
     * @param worth the user's answer to "Worth it?"
     * @param finished every gain of the day, the hardest first
     * @param grew each area the day strengthened, the most first
     * @param lesson the day's drafted lesson, for one of the finished changes
     */
    public record Day(String day, Optional<Boolean> worth, List<Line> finished, List<Grew> grew, Optional<Lessons.Draft> lesson) {}

    /**
     * One finished item.
     *
     * @param kind shipped, unblocked, learned or closed
     * @param subject the item, such as "owner/repo#12"
     * @param facts what a change's effort was made of, when its history is stored
     */
    public record Line(String kind, String title, String subject, int effort, Optional<Gain.Facts> facts) {}

    /**
     * An area the day strengthened.
     *
     * @param before its effort over all time before the day
     * @param after its effort over all time now
     * @param level its level now: new, contributor, regular or go_to
     */
    public record Grew(String area, int before, int after, String level, boolean levelChanged) {}

    /**
     * A week's finished work: last week, looked back on, or this week so far.
     *
     * @param from the week's first working day
     * @param to the week's last working day
     * @param areas the finished and closed work of the areas with the most effort, the most first
     * @param milestones the levels and firsts reached that week, the newest first
     * @param lesson the newest kept lesson from a repository where a pick is open today
     */
    public record Week(String from, String to, int shipped, int unblocked, int closed, List<WeekArea> areas, List<Milestone> milestones, Optional<Lesson> lesson) {}

    /**
     * @param finished the area's items, the hardest first
     */
    public record WeekArea(String area, String level, List<Line> finished) {}

    /**
     * @param kind first-gain, first-merge, contributor, regular, go-to, unblocked-10 or unblocked-50
     */
    public record Milestone(String kind, String area, Instant at, String subject) {}

    /**
     * @param ref the open pick it touches
     */
    public record Lesson(String text, Instant at, String ref) {}

    private record UsualEnd(LocalDate day, Optional<LocalTime> at) {}

    public Recap recap()
    {
        return recap(agenda.today(Optional.empty()));
    }

    /** What is due now, from today's picks as already read. */
    public Recap recap(AgendaView today)
    {
        LocalDate date = LocalDate.parse(today.day());
        ZoneId zone = ZoneId.systemDefault();
        List<GainRecord> records = gains.all();
        LocalDate monday = date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        // The look-back is due on the first day of a week with a list; the week so far shows any day.
        boolean lookBack = days.recent(7).stream().noneMatch(day -> day.day().isBefore(date) && !day.day().isBefore(monday));
        Optional<Week> week = lookBack ? week(today, monday.minusWeeks(1), monday.atStartOfDay(zone).toInstant(), records, zone) : Optional.empty();
        Optional<Day> day = day(today, date, records, zone);
        Optional<Week> thisWeek = week(today, monday, clock.instant(), records, zone);
        List<Week> weeks = Stream.concat(week.stream(), thisWeek.stream()).toList();
        Stream<String> finished = Stream.concat(day.stream().flatMap(shown -> shown.finished().stream()),
                weeks.stream().flatMap(shown -> shown.areas().stream()).flatMap(area -> area.finished().stream())).map(Line::subject);
        Stream<String> reached = weeks.stream().flatMap(shown -> shown.milestones().stream()).map(Milestone::subject);
        return new Recap(day, week, thisWeek, stories.of(Stream.concat(finished, reached).toList()));
    }

    /** Today's finished items, the hardest first, whether or not the day's recap is due. */
    public List<Line> finished(AgendaView today)
    {
        return finished(today, LocalDate.parse(today.day()).atStartOfDay(ZoneId.systemDefault()).toInstant(), gains.all());
    }

    private static List<Line> finished(AgendaView today, Instant start, List<GainRecord> records)
    {
        List<GainRecord> logged = Growth.withFirstMerges(records).stream().filter(record -> !record.gain().at().isBefore(start) && record.gain().kind() != Gain.Kind.ASKED)
                .collect(toImmutableList());
        return Stream.concat(logged.stream().map(record -> line(record.gain())), unlogged(today, records).stream().map(AgendaRecaps::line))
                .sorted(comparingInt(Line::effort).reversed())
                .collect(toImmutableList());
    }

    /** A review counts once its change merges, which the log may see only the next day; finished picks fill that gap. */
    private static List<AgendaView.Item> unlogged(AgendaView today, List<GainRecord> records)
    {
        Set<String> keys = records.stream().map(GainRecord::key).collect(toImmutableSet());
        return today.items().stream().filter(item -> item.finish().isPresent() && !keys.contains(key(item))).collect(toImmutableList());
    }

    private Optional<Day> day(AgendaView today, LocalDate date, List<GainRecord> records, ZoneId zone)
    {
        Instant start = date.atStartOfDay(zone).toInstant();
        List<AgendaView.Item> unlogged = unlogged(today, records);
        List<Line> lines = finished(today, start, records);
        boolean caughtUp = today.items().stream().noneMatch(item -> item.status().equals("open"));
        if (lines.isEmpty() || !caughtUp && usualEnd(date, zone).filter(end -> !LocalTime.ofInstant(clock.instant(), zone).isBefore(end)).isEmpty()) {
            return Optional.empty();
        }
        Map<String, Integer> before = mastery(Growth.grow(records.stream().filter(record -> record.gain().at().isBefore(start)).collect(toImmutableList()), start));
        List<AreaGrowth> areas = Growth.grow(records, clock.instant());
        Map<String, Integer> after = new HashMap<>(mastery(areas));
        // Today's asks hold for before and after alike, so a changed level is this work's.
        Map<String, Integer> askers = areas.stream().collect(toImmutableMap(AreaGrowth::area, AreaGrowth::askers));
        unlogged.forEach(item -> item.finish().flatMap(Finishes.Finish::area).ifPresent(grown -> after.merge(grown.key(), grown.added(), Integer::sum)));
        List<Grew> grew = after.entrySet().stream()
                .filter(entry -> entry.getValue() > before.getOrDefault(entry.getKey(), 0))
                .map(entry -> {
                    int was = before.getOrDefault(entry.getKey(), 0);
                    int people = askers.getOrDefault(entry.getKey(), 0);
                    AreaGrowth.Level level = Growth.level(entry.getValue(), people);
                    return new Grew(entry.getKey(), was, entry.getValue(), lower(level.name()), level != Growth.level(was, people));
                })
                .sorted(comparingInt((Grew area) -> area.after() - area.before()).reversed())
                .collect(toImmutableList());
        return Optional.of(new Day(today.day(), days.find(date).flatMap(AgendaDay::worth), lines, grew, today.lesson()));
    }

    /** The week from its Monday, up to the end given, when it finished any work. */
    private Optional<Week> week(AgendaView today, LocalDate monday, Instant end, List<GainRecord> records, ZoneId zone)
    {
        Instant start = monday.atStartOfDay(zone).toInstant();
        List<GainRecord> finished = Growth.withFirstMerges(records).stream()
                .filter(record -> !record.gain().at().isBefore(start) && record.gain().at().isBefore(end))
                .filter(record -> record.gain().kind() != Gain.Kind.LEARNED && record.gain().kind() != Gain.Kind.ASKED)
                .collect(toImmutableList());
        if (finished.isEmpty()) {
            return Optional.empty();
        }
        Map<String, AreaGrowth> areas = Growth.grow(records, end).stream().collect(toImmutableMap(AreaGrowth::area, Function.identity()));
        List<WeekArea> rows = finished.stream()
                .collect(Collectors.groupingBy(GainRecord::area, LinkedHashMap::new, Collectors.mapping(record -> line(record.gain()), toImmutableList())))
                .entrySet().stream()
                .map(entry -> new WeekArea(entry.getKey(), lower(areas.get(entry.getKey()).level().name()),
                        entry.getValue().stream().sorted(comparingInt(Line::effort).reversed()).collect(toImmutableList())))
                .sorted(comparingInt((WeekArea area) -> area.finished().stream().mapToInt(Line::effort).sum()).reversed())
                .limit(WEEK_ROWS)
                .collect(toImmutableList());
        List<Milestone> milestones = areas.values().stream()
                .flatMap(area -> area.milestones().stream()
                        .filter(milestone -> !milestone.at().isBefore(start) && milestone.at().isBefore(end))
                        .map(milestone -> new Milestone(milestone.kind(), area.area(), milestone.at(), milestone.subject())))
                .sorted(comparing(Milestone::at).reversed())
                .limit(WEEK_ROWS)
                .collect(toImmutableList());
        List<LocalDate> working = Stream.iterate(monday, day -> day.plusDays(1)).limit(7)
                .filter(day -> settings.schedule().workingDay(day.getDayOfWeek()))
                .collect(toImmutableList());
        LocalDate from = working.isEmpty() ? monday : working.getFirst();
        LocalDate to = working.isEmpty() ? monday.plusDays(6) : working.getLast();
        return Optional.of(new Week(from.toString(), to.toString(), count(finished, Gain.Kind.SHIPPED), count(finished, Gain.Kind.UNBLOCKED),
                count(finished, Gain.Kind.CLOSED), rows, milestones, lesson(today, records)));
    }

    /** The newest kept lesson from a repository where a pick is open today. */
    private static Optional<Lesson> lesson(AgendaView today, List<GainRecord> records)
    {
        Map<String, String> open = new HashMap<>();
        today.items().stream().filter(item -> item.status().equals("open")).forEach(item -> item.target().repo().ifPresent(repo -> open.putIfAbsent(repo, item.ref())));
        return Lists.reverse(records).stream()
                // A first step in an area is learned too, but only a kept lesson has words to show.
                .filter(record -> record.gain().kind() == Gain.Kind.LEARNED && record.gain().subject().startsWith("memory:"))
                .flatMap(record -> record.gain().repository().map(open::get).map(ref -> new Lesson(record.gain().title(), record.gain().at(), ref)).stream())
                .findFirst();
    }

    /** The 80th percentile of the last action's time over the last 14 days with any before today; worked out once a day. */
    Optional<LocalTime> usualEnd(LocalDate date, ZoneId zone)
    {
        UsualEnd known = usualEnd;
        if (known.day().equals(date)) {
            return known.at();
        }
        // ponytail: work past midnight counts toward the next date; a night owl's usual end reads early.
        Map<LocalDate, LocalTime> last = new TreeMap<>(reverseOrder());
        for (Activity activity : activities.since(date.minusDays(2L * END_DAYS).atStartOfDay(zone).toInstant())) {
            LocalDateTime at = LocalDateTime.ofInstant(activity.at(), zone);
            if (at.toLocalDate().isBefore(date)) {
                last.merge(at.toLocalDate(), at.toLocalTime(), (left, right) -> left.isAfter(right) ? left : right);
            }
        }
        List<LocalTime> times = last.values().stream().limit(END_DAYS).sorted().collect(toImmutableList());
        Optional<LocalTime> at = times.size() < END_MINIMUM ? Optional.empty() : Optional.of(times.get((int) Math.ceil(END_PERCENTILE * times.size()) - 1));
        usualEnd = new UsualEnd(date, at);
        return at;
    }

    private static Map<String, Integer> mastery(List<AreaGrowth> areas)
    {
        return areas.stream().collect(toImmutableMap(AreaGrowth::area, AreaGrowth::mastery));
    }

    private static int count(List<GainRecord> records, Gain.Kind kind)
    {
        return (int) records.stream().filter(record -> record.gain().kind() == kind).count();
    }

    /** The gain log's key for a finished pick, such as "SHIPPED:owner/repo#12". */
    private static String key(AgendaView.Item item)
    {
        return (item.finish().orElseThrow().kind().equals("shipped") ? Gain.Kind.SHIPPED : Gain.Kind.UNBLOCKED) + ":" + AgendaView.subject(item);
    }

    private static Line line(Gain gain)
    {
        return new Line(lower(gain.kind().name()), gain.title(), gain.subject(), gain.effort(), gain.facts());
    }

    private static Line line(AgendaView.Item item)
    {
        Finishes.Finish finish = item.finish().orElseThrow();
        return new Line(finish.kind().equals("shipped") ? "shipped" : "unblocked", item.title(), AgendaView.subject(item), finish.effort(),
                Optional.of(new Gain.Facts(finish.lines(), finish.daysOpen(), finish.rounds(), finish.repairs())));
    }

    private static String lower(String value)
    {
        return value.toLowerCase(Locale.ROOT);
    }
}
