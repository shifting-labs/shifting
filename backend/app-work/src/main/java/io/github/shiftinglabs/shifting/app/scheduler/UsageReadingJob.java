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

import io.github.shiftinglabs.shifting.agent.core.store.AgentTurnStore;
import io.github.shiftinglabs.shifting.app.service.settings.AppSettingsService;
import io.github.shiftinglabs.shifting.app.service.settings.ProviderUsageService;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

import static java.util.Objects.requireNonNull;

/** Reads usage limits while the popover is closed, so each limit's chart has points from the whole span. */
@Component
public class UsageReadingJob
{
    // Limits move only while agents work, so a quarter hour draws the line; a turn ending here asks for a read sooner.
    private static final Duration READ_EVERY = Duration.ofMinutes(15);

    private final ProviderUsageService usage;
    private final AgentTurnStore turns;
    private final AppSettingsService appSettings;
    private final Clock clock;
    // A fixed-delay job never runs twice at once, so this needs no lock.
    private Instant lastRead = Instant.EPOCH;

    public UsageReadingJob(ProviderUsageService usage, AgentTurnStore turns, AppSettingsService appSettings, Clock clock)
    {
        this.usage = requireNonNull(usage, "usage is null");
        this.turns = requireNonNull(turns, "turns is null");
        this.appSettings = requireNonNull(appSettings, "appSettings is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    @Scheduled(
            initialDelayString = "PT2M",
            fixedDelayString = "PT5M",
            scheduler = "backgroundJobScheduler")
    public void tick()
    {
        if (appSettings.inQuietHours()) {
            return;
        }
        Instant now = clock.instant();
        if (now.isBefore(lastRead.plus(READ_EVERY)) && turns.endedSince(lastRead).isEmpty()) {
            return;
        }
        lastRead = now;
        usage.readLimits();
    }
}
