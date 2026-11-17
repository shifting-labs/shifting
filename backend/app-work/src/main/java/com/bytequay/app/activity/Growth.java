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

import com.bytequay.core.domain.Gain;
import com.bytequay.core.domain.GainRecord;
import com.bytequay.core.store.GainStore;
import com.google.common.collect.ImmutableList;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static java.util.Objects.requireNonNull;

/** Each area's long history, worked out from the kept gains whenever it is read, so there is no running total to keep right. */
@Service
public class Growth
{
    static final int CONTRIBUTOR = 10;
    static final int REGULAR = 40;
    static final int GO_TO = 120;

    private static final int FIRST_MERGE = 2;
    private static final List<Integer> UNBLOCKED_MARKS = ImmutableList.of(10, 50);

    private final GainStore gains;

    public Growth(GainStore gains)
    {
        this.gains = requireNonNull(gains, "gains is null");
    }

    /** The areas, the most mastered first. */
    public List<AreaGrowth> areas()
    {
        return grow(gains.all());
    }

    /** {@code records} oldest first, as the store keeps them. */
    public static List<AreaGrowth> grow(List<GainRecord> records)
    {
        Map<String, Tally> areas = new LinkedHashMap<>();
        records.forEach(record -> areas.computeIfAbsent(record.area(), Tally::new).add(record.gain()));
        return areas.values().stream().map(Tally::growth).sorted(Comparator.comparingInt(AreaGrowth::mastery).reversed()).collect(toImmutableList());
    }

    public static AreaGrowth.Level level(int mastery)
    {
        if (mastery >= GO_TO) {
            // ponytail: Go-to should also need review requests from three people here, which are not recorded yet.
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
        private int mastery;
        private Optional<Instant> first = Optional.empty();
        private boolean finished;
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
                if (counts.merge(Gain.Kind.ASKED, 1, Integer::sum) == 1) {
                    milestones.add(new AreaGrowth.Milestone("asked", gain.at(), gain.subject()));
                }
                return;
            }
            if (!finished) {
                finished = true;
                milestones.add(new AreaGrowth.Milestone("first-gain", gain.at(), gain.subject()));
            }
            int effort = gain.effort();
            if (gain.kind() == Gain.Kind.SHIPPED && !counts.containsKey(Gain.Kind.SHIPPED)) {
                effort += FIRST_MERGE;
                milestones.add(new AreaGrowth.Milestone("first-merge", gain.at(), gain.subject()));
            }
            AreaGrowth.Level before = level(mastery);
            mastery += effort;
            AreaGrowth.Level after = level(mastery);
            if (after != before) {
                milestones.add(new AreaGrowth.Milestone(after.name().toLowerCase(Locale.ROOT).replace('_', '-'), gain.at(), gain.subject()));
            }
            // A level reached by the same change comes first.
            if (gain.kind() == Gain.Kind.SHIPPED && effort >= Finishes.STORY) {
                milestones.add(new AreaGrowth.Milestone("story", gain.at(), gain.subject()));
            }
            int count = counts.merge(gain.kind(), 1, Integer::sum);
            if (gain.kind() == Gain.Kind.UNBLOCKED && UNBLOCKED_MARKS.contains(count)) {
                milestones.add(new AreaGrowth.Milestone("unblocked-" + count, gain.at(), gain.subject()));
            }
            months.merge(YearMonth.from(gain.at().atZone(ZoneId.systemDefault())).toString(), effort, Integer::sum);
        }

        AreaGrowth growth()
        {
            return new AreaGrowth(area, level(mastery), mastery, counts, months, first.orElseThrow(), last, milestones);
        }
    }
}
