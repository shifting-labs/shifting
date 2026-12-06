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
package io.github.shiftinglabs.shifting.app.service.settings;

import io.github.shiftinglabs.shifting.agent.core.EndedTurnUsage;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTurnStore;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static java.util.Comparator.reverseOrder;
import static java.util.Map.Entry.comparingByValue;
import static java.util.Objects.requireNonNull;
import static java.util.stream.Collectors.groupingBy;
import static java.util.stream.Collectors.summingLong;

/** Tokens that Shifting's own agent turns used, by local day and model, and by local hour for the last week. */
@Service
public class TokenUsageService
{
    private static final int DAYS = 30;
    private static final int HOUR_DAYS = 7;
    private static final int NAMED_MODELS = 3;

    private final AgentTurnStore turns;
    private final Clock clock;

    public TokenUsageService(AgentTurnStore turns, Clock clock)
    {
        this.turns = requireNonNull(turns, "turns is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    /** Groups by the given zone's days and hours, the Mac's own, since the backend's clock is UTC. A turn counts when it ended. */
    public TokenUsage tokens(ZoneId zone)
    {
        LocalDate first = LocalDate.now(clock.withZone(zone)).minusDays(DAYS - 1);
        List<EndedTurnUsage> ended = turns.endedSince(first.atStartOfDay(zone).toInstant());
        Map<String, Long> byModel = ended.stream()
                .filter(turn -> turn.model().isPresent())
                .collect(groupingBy(turn -> turn.model().orElseThrow(), summingLong(EndedTurnUsage::tokens)));
        List<String> models = byModel.entrySet().stream().sorted(comparingByValue(reverseOrder())).limit(NAMED_MODELS).map(Map.Entry::getKey).collect(toImmutableList());
        long[][] days = new long[DAYS][models.size() + 1];
        long[][] hours = new long[HOUR_DAYS][24];
        for (EndedTurnUsage turn : ended) {
            ZonedDateTime at = turn.endedAt().atZone(zone);
            int day = (int) ChronoUnit.DAYS.between(first, at.toLocalDate());
            if (day < 0 || day >= DAYS) {
                continue;
            }
            int model = turn.model().map(models::indexOf).filter(index -> index >= 0).orElse(models.size());
            days[day][model] += turn.tokens();
            if (day >= DAYS - HOUR_DAYS) {
                hours[day - (DAYS - HOUR_DAYS)][at.getHour()] += turn.tokens();
            }
        }
        return new TokenUsage(
                models,
                rows(first, days),
                rows(first.plusDays(DAYS - HOUR_DAYS), hours));
    }

    private static List<Row> rows(LocalDate first, long[][] counts)
    {
        return IntStream.range(0, counts.length)
                .mapToObj(index -> new Row(first.plusDays(index), Arrays.stream(counts[index]).boxed().collect(toImmutableList())))
                .collect(toImmutableList());
    }

    /**
     * @param models the three models that used the most over the whole span, most first
     * @param days one row per day, oldest first: tokens for each of {@code models}, then all others
     * @param hours one row per day of the last week, oldest first: tokens for each hour from midnight
     */
    public record TokenUsage(List<String> models, List<Row> days, List<Row> hours) {}

    public record Row(LocalDate date, List<Long> tokens) {}
}
