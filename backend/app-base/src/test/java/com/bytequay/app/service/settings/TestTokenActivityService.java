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
import com.bytequay.app.service.settings.TokenActivityService.Day;
import com.bytequay.app.service.settings.TokenActivityService.TokenActivity;
import com.google.common.collect.ImmutableList;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TestTokenActivityService
{
    private static final LocalDate TODAY = LocalDate.of(2026, 11, 15);

    @Test
    void sumsEachLocalDayAndEachProviderOverTheLastYear()
    {
        AgentTurnStore turns = mock(AgentTurnStore.class);
        Instant since = TODAY.minusYears(1).atStartOfDay(ZoneId.systemDefault()).toInstant();
        when(turns.listTokenUsage(since)).thenReturn(ImmutableList.of(
                new TurnTokenUsage(noon(TODAY.minusDays(1)), "codex", 100, 40, 10),
                new TurnTokenUsage(noon(TODAY.minusDays(1)), "claude-account-work", 200, 150, 20),
                new TurnTokenUsage(noon(TODAY.minusDays(3)), "codex-account-personal", 50, 0, 5),
                new TurnTokenUsage(noon(TODAY), "deepseek-key-1", 7, 0, 3)));

        TokenActivity activity = new TokenActivityService(turns, Clock.fixed(noon(TODAY), ZoneOffset.UTC)).activity();

        assertThat(activity.days()).containsExactly(
                new Day(TODAY.minusDays(3), 50, 0, 5),
                new Day(TODAY.minusDays(1), 300, 190, 30),
                new Day(TODAY, 7, 0, 3));
        assertThat(activity.codexTokens()).isEqualTo(165);
        assertThat(activity.claudeTokens()).isEqualTo(220);
        assertThat(activity.otherTokens()).isEqualTo(10);
    }

    private static Instant noon(LocalDate date)
    {
        return date.atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant();
    }
}
