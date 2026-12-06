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

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.agent.core.EndedTurnUsage;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTurnStore;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TestTokenUsageService
{
    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");

    @Test
    void groupsTurnsByLocalDayAndHourWithTheThreeBiggestModelsNamed()
    {
        // 2026-12-06 18:15 in Shanghai.
        Instant now = Instant.parse("2026-12-06T10:15:00Z");
        Instant firstDay = Instant.parse("2026-11-06T16:00:00Z");
        AgentTurnStore turns = mock(AgentTurnStore.class);
        when(turns.endedSince(firstDay)).thenReturn(ImmutableList.of(
                turn("2026-11-06T16:00:00Z", "opus", 100),
                turn("2026-12-05T15:59:00Z", "codex", 50),
                turn("2026-12-05T16:30:00Z", "opus", 30),
                turn("2026-12-06T10:00:00Z", "sonnet", 20),
                turn("2026-12-06T10:05:00Z", "haiku", 5),
                turn("2026-12-06T10:10:00Z", null, 7)));

        TokenUsageService.TokenUsage usage = new TokenUsageService(turns, Clock.fixed(now, SHANGHAI)).tokens(SHANGHAI);

        verify(turns).endedSince(firstDay);
        assertThat(usage.models()).containsExactly("opus", "codex", "sonnet");
        assertThat(usage.days()).hasSize(30);
        assertThat(usage.days().get(0)).isEqualTo(new TokenUsageService.Row(LocalDate.parse("2026-11-07"), ImmutableList.of(100L, 0L, 0L, 0L)));
        // 23:59 on the 5th stays on the 5th; 00:30 on the 6th starts the 6th.
        assertThat(usage.days().get(28).tokens()).containsExactly(0L, 50L, 0L, 0L);
        assertThat(usage.days().get(29)).isEqualTo(new TokenUsageService.Row(LocalDate.parse("2026-12-06"), ImmutableList.of(30L, 0L, 20L, 12L)));
        assertThat(usage.hours()).hasSize(7);
        assertThat(usage.hours().get(0).date()).isEqualTo(LocalDate.parse("2026-11-30"));
        assertThat(usage.hours().get(5).tokens().get(23)).isEqualTo(50L);
        assertThat(usage.hours().get(6).tokens().get(0)).isEqualTo(30L);
        assertThat(usage.hours().get(6).tokens().get(18)).isEqualTo(32L);
        assertThat(usage.hours().get(6).tokens().stream().mapToLong(Long::longValue).sum()).isEqualTo(62L);
    }

    @Test
    void namesNoModelWhenNoTurnEnded()
    {
        AgentTurnStore turns = mock(AgentTurnStore.class);
        when(turns.endedSince(Instant.parse("2026-11-06T16:00:00Z"))).thenReturn(ImmutableList.of());

        TokenUsageService.TokenUsage usage = new TokenUsageService(turns, Clock.fixed(Instant.parse("2026-12-06T10:15:00Z"), SHANGHAI)).tokens(SHANGHAI);

        assertThat(usage.models()).isEmpty();
        assertThat(usage.days()).allSatisfy(day -> assertThat(day.tokens()).containsExactly(0L));
        assertThat(usage.hours()).allSatisfy(hour -> assertThat(hour.tokens()).hasSize(24));
    }

    private static EndedTurnUsage turn(String endedAt, String model, long tokens)
    {
        return new EndedTurnUsage(Instant.parse(endedAt), Optional.ofNullable(model), tokens);
    }
}
