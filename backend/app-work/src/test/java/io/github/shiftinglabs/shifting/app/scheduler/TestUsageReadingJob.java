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
package io.github.shiftinglabs.shifting.app.scheduler;

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.agent.core.EndedTurnUsage;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTurnStore;
import io.github.shiftinglabs.shifting.app.service.settings.AppSettingsService;
import io.github.shiftinglabs.shifting.app.service.settings.ProviderUsageService;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TestUsageReadingJob
{
    @Test
    void readsEveryQuarterHourAndSoonerAfterATurnEnds()
    {
        Instant start = Instant.parse("2026-12-06T08:00:00Z");
        ProviderUsageService usage = mock(ProviderUsageService.class);
        AgentTurnStore turns = mock(AgentTurnStore.class);
        when(turns.endedSince(any())).thenReturn(ImmutableList.of());
        Clock clock = mock(Clock.class);
        UsageReadingJob job = new UsageReadingJob(usage, turns, mock(AppSettingsService.class), clock);

        when(clock.instant()).thenReturn(start);
        job.tick();
        when(clock.instant()).thenReturn(start.plusSeconds(5 * 60));
        job.tick();
        verify(usage, times(1)).readLimits();

        when(turns.endedSince(start)).thenReturn(ImmutableList.of(new EndedTurnUsage(start.plusSeconds(60), Optional.of("model"), 10)));
        when(clock.instant()).thenReturn(start.plusSeconds(10 * 60));
        job.tick();
        verify(usage, times(2)).readLimits();

        when(clock.instant()).thenReturn(start.plusSeconds(25 * 60));
        job.tick();
        when(clock.instant()).thenReturn(start.plusSeconds(26 * 60));
        job.tick();
        verify(usage, times(3)).readLimits();
    }

    @Test
    void readsNothingInQuietHours()
    {
        ProviderUsageService usage = mock(ProviderUsageService.class);
        AppSettingsService settings = mock(AppSettingsService.class);
        when(settings.inQuietHours()).thenReturn(true);

        new UsageReadingJob(usage, mock(AgentTurnStore.class), settings, Clock.fixed(Instant.parse("2026-12-06T08:00:00Z"), ZoneOffset.UTC)).tick();

        verify(usage, never()).readLimits();
    }
}
