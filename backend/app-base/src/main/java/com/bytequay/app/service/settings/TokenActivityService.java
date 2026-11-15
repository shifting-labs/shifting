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
package com.bytequay.app.service.settings;

import com.bytequay.agent.core.TurnTokenUsage;
import com.bytequay.agent.core.store.AgentTurnStore;
import com.bytequay.agent.spi.AgentLaneId;
import com.google.common.collect.ImmutableList;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static com.bytequay.agent.spi.AgentLaneId.CODEX_ACCOUNT_PREFIX;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static java.util.Objects.requireNonNull;

/** The tokens ByteQuay's own agent turns used per local day over the last year. */
@Service
public class TokenActivityService
{
    private final AgentTurnStore turns;
    private final Clock clock;

    public TokenActivityService(AgentTurnStore turns, Clock clock)
    {
        this.turns = requireNonNull(turns, "turns is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    public TokenActivity activity()
    {
        // The shared clock is UTC; days follow this Mac's calendar.
        ZoneId zone = ZoneId.systemDefault();
        LocalDate today = clock.instant().atZone(zone).toLocalDate();
        Map<LocalDate, Day> days = new TreeMap<>();
        long codex = 0;
        long claude = 0;
        long other = 0;
        for (TurnTokenUsage turn : turns.listTokenUsage(today.minusYears(1).atStartOfDay(zone).toInstant())) {
            LocalDate date = turn.createdAt().atZone(zone).toLocalDate();
            days.merge(date, new Day(date, turn.inputTokens(), turn.cachedInputTokens(), turn.outputTokens()), Day::plus);
            long total = turn.inputTokens() + turn.outputTokens();
            AgentLaneId lane = new AgentLaneId(turn.laneId());
            if (lane.usesClaude()) {
                claude += total;
            }
            else if (lane.equals(AgentLaneId.CODEX_CLI) || lane.value().startsWith(CODEX_ACCOUNT_PREFIX)) {
                codex += total;
            }
            else {
                other += total;
            }
        }
        return new TokenActivity(days.values().stream().collect(toImmutableList()), codex, claude, other);
    }

    /** Days with any use, oldest first, and the year's total tokens by provider. */
    public record TokenActivity(List<Day> days, long codexTokens, long claudeTokens, long otherTokens)
    {
        public TokenActivity
        {
            days = ImmutableList.copyOf(days);
        }
    }

    /** Cached input tokens are part of the input tokens. */
    public record Day(LocalDate date, long inputTokens, long cachedInputTokens, long outputTokens)
    {
        public Day
        {
            requireNonNull(date, "date is null");
        }

        Day plus(Day other)
        {
            return new Day(date, inputTokens + other.inputTokens, cachedInputTokens + other.cachedInputTokens, outputTokens + other.outputTokens);
        }
    }
}
