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
import io.github.shiftinglabs.shifting.core.domain.AgendaItem;
import io.github.shiftinglabs.shifting.core.domain.Gain;
import io.github.shiftinglabs.shifting.core.domain.GainRecord;
import io.github.shiftinglabs.shifting.core.store.GainStore;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static java.util.Objects.requireNonNull;
import static java.util.stream.Collectors.groupingBy;
import static java.util.stream.Collectors.summingInt;

/** Each area's long history, worked out from the kept gains whenever it is read, so there is no running total to keep right. */
@Service
public class Growth
{
    static final int CONTRIBUTOR = 10;
    static final int REGULAR = 40;
    static final int GO_TO = 120;
    static final int GO_TO_ASKERS = 3;
    /** Others asking, and the people the user's reviews unblocked, count over the 90 days before. */public static final Duration RECENT = Duration.ofDays(90);

    private static final int FIRST_MERGE = 2;
    private static final List<Integer> UNBLOCKED_MARKS = ImmutableList.of(10, 50);

    private final GainStore gains;
    private final Clock clock;

    public Growth(GainStore gains, Clock clock)
    {
        this.gains = requireNonNull(gains, "gains is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    /** The areas, the most mastered first. */
    public List<AreaGrowth> areas()
    {
        return grow(gains.all(), clock.instant());
    }

    /** Each area as it stood at a moment, from the gains before it. */
    public List<AreaGrowth> areasAt(Instant at)
    {
        return grow(gains.all().stream().filter(record -> record.gain().at().isBefore(at)).collect(toImmutableList()), at);
    }

    /** {@code records} oldest first, as the store keeps them, with each area's level as it stands at {@code at}. */
    public static List<AreaGrowth> grow(List<GainRecord> records, Instant at)
    {
        Map<String, Tally> areas = new LinkedHashMap<>();
        withFirstMerges(records).forEach(record -> areas.computeIfAbsent(record.area(), Tally::new).add(record.gain()));
        return areas.values().stream().map(tally -> tally.growth(at)).sorted(Comparator.comparingInt(AreaGrowth::mastery).reversed()).collect(toImmutableList());
    }

    /**
     * {@code records}, oldest first, with each area's first merged change carrying the first-merge bonus, so mastery, recaps, stories and
     * lesson drafts size it as its done card did.
     */
    public static List<GainRecord> withFirstMerges(List<GainRecord> records)
    {
        Set<String> merged = new HashSet<>();
        return records.stream()
                .map(record -> record.gain().kind() == Gain.Kind.SHIPPED && merged.add(record.area()) ? firstMerge(record) : record)
                .collect(toImmutableList());
    }

    private static GainRecord firstMerge(GainRecord record)
    {
        Gain gain = record.gain();
        return new GainRecord(record.area(), new Gain(gain.kind(), gain.at(), gain.subject(), gain.title(), gain.repository(), gain.effort() + FIRST_MERGE, gain.facts(),
                gain.from()));
    }

    /** How many of each person's changes the user's reviews unblocked in the 90 days before {@code at}, by lower-case login. */
    public Map<String, Integer> reviewed(Instant at)
    {
        Instant since = at.minus(RECENT);
        return gains.all().stream().map(GainRecord::gain)
                .filter(gain -> gain.kind() == Gain.Kind.UNBLOCKED && gain.at().isAfter(since) && !gain.at().isAfter(at))
                .flatMap(gain -> gain.from().stream())
                .collect(groupingBy(login -> login.toLowerCase(Locale.ROOT), summingInt(ignored -> 1)));
    }

    /** Go-to also needs review requests from three people in the 90 days before, since others coming to the user is what it names. */
    public static AreaGrowth.Level level(int mastery, int askers)
    {
        if (mastery >= GO_TO && askers >= GO_TO_ASKERS) {
            return AreaGrowth.Level.GO_TO;
        }
        if (mastery >= REGULAR) {
            return AreaGrowth.Level.REGULAR;
        }
        return mastery >= CONTRIBUTOR ? AreaGrowth.Level.CONTRIBUTOR : AreaGrowth.Level.NEW;
    }

    private static final class Tally
    {
        private final String area;
        private final Map<Gain.Kind, Integer> counts = new EnumMap<>(Gain.Kind.class);
        private final Map<String, Integer> months = new TreeMap<>();
        private final List<AreaGrowth.Milestone> milestones = new ArrayList<>();
        private final List<Gain> asks = new ArrayList<>();
        private final List<Gain> sized = new ArrayList<>();
        private AreaGrowth.Level reached = AreaGrowth.Level.NEW;
        private int mastery;
        private Optional<Instant> first = Optional.empty();
        private boolean finished;
        private int unblockedPeople;
        private Instant last = Instant.EPOCH;

        Tally(String area)
        {
            this.area = area;
        }

        void add(Gain gain)
        {
            first = first.or(() -> Optional.of(gain.at()));
            last = gain.at().isAfter(last) ? gain.at() : last;
            if (gain.kind() == Gain.Kind.ASKED) {
                asks.add(gain);
                // The medal is for a person asking; a bot's request records no one who asked.
                if (gain.from().isPresent() && counts.merge(Gain.Kind.ASKED, 1, Integer::sum) == 1) {
                    milestones.add(new AreaGrowth.Milestone("asked", gain.at(), gain.subject()));
                }
                // A third person asking can make the area Go-to.
                reach(gain);
                return;
            }
            if (!finished) {
                finished = true;
                milestones.add(new AreaGrowth.Milestone("first-gain", gain.at(), gain.subject()));
            }
            if (gain.facts().isPresent() && (gain.kind() == Gain.Kind.SHIPPED || gain.kind() == Gain.Kind.UNBLOCKED)) {
                sized.add(gain);
            }
            // The first merge's bonus is already in its effort (withFirstMerges).
            int effort = gain.effort();
            if (gain.kind() == Gain.Kind.SHIPPED && !counts.containsKey(Gain.Kind.SHIPPED)) {
                milestones.add(new AreaGrowth.Milestone("first-merge", gain.at(), gain.subject()));
            }
            mastery += effort;
            reach(gain);
            // A level reached by the same change comes first.
            if (gain.kind() == Gain.Kind.SHIPPED && effort >= Finishes.STORY) {
                milestones.add(new AreaGrowth.Milestone("story", gain.at(), gain.subject()));
            }
            counts.merge(gain.kind(), 1, Integer::sum);
            // The 10th and 50th count people the user's reviews let merge; an agent let go on is no review.
            if (gain.kind() == Gain.Kind.UNBLOCKED && !gain.subject().startsWith("task:") && UNBLOCKED_MARKS.contains(++unblockedPeople)) {
                milestones.add(new AreaGrowth.Milestone("unblocked-" + unblockedPeople, gain.at(), gain.subject()));
            }
            months.merge(YearMonth.from(gain.at().atZone(ZoneId.systemDefault())).toString(), effort, Integer::sum);
        }

        /** A level is a milestone the first time the area reaches it; Go-to lapses when the asks age out, and coming back is no new first. */
        private void reach(Gain gain)
        {
            AreaGrowth.Level level = level(mastery, askers(gain.at()));
            if (level.compareTo(reached) > 0) {
                reached = level;
                milestones.add(new AreaGrowth.Milestone(level.name().toLowerCase(Locale.ROOT).replace('_', '-'), gain.at(), gain.subject()));
            }
        }

        /** The people who asked for a review here in the 90 days up to {@code at}. */
        private int askers(Instant at)
        {
            Instant since = at.minus(RECENT);
            return (int) asks.stream().filter(ask -> ask.at().isAfter(since) && !ask.at().isAfter(at)).flatMap(ask -> ask.from().stream())
                    .map(login -> login.toLowerCase(Locale.ROOT)).distinct().count();
        }

        /** The median size of the changes the user shipped or reviewed here in the 90 days up to {@code at}. */
        private Optional<AgendaItem.Size> usualSize(Instant at)
        {
            Instant since = at.minus(RECENT);
            List<Integer> lines = sized.stream().filter(gain -> gain.at().isAfter(since) && !gain.at().isAfter(at))
                    .map(gain -> gain.facts().orElseThrow().changedLines()).sorted().collect(toImmutableList());
            return lines.isEmpty() ? Optional.empty() : Optional.of(AgendaItem.Size.of(lines.get((lines.size() - 1) / 2)));
        }

        AreaGrowth growth(Instant at)
        {
            int askers = askers(at);
            return new AreaGrowth(area, level(mastery, askers), mastery, askers, usualSize(at), counts, months, first.orElseThrow(), last, milestones);
        }
    }
}
