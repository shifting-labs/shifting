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

import com.bytequay.app.config.WriteVersion;
import com.bytequay.core.domain.Activity;
import com.bytequay.core.domain.GainRecord;
import com.bytequay.core.store.ActivityStore;
import com.bytequay.core.store.GainStore;
import com.google.common.collect.ImmutableList;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static java.util.Objects.requireNonNull;

/**
 * Keeps every gain of the ledger's window for good, with the area it strengthened most, so mastery and milestones outlive the ledger's
 * 90 days. Keeping a gain again replaces it, so the log follows a change's history until it ages out of the window.
 */
@Component
public class GainLog
{
    private static final Logger log = LoggerFactory.getLogger(GainLog.class);
    private static final List<String> SOURCES = ImmutableList.of("activity");

    private final Gains gains;
    private final AreaProfiles profiles;
    private final ActivityStore activities;
    private final GainStore store;
    private final WriteVersion writes;
    private final Clock clock;
    private final ExecutorService executor = Executors.newSingleThreadExecutor(Thread.ofVirtual().name("gain-log-", 0).factory());
    private final AtomicBoolean keeping = new AtomicBoolean();
    // The ledger's write version and the local day the last pass saw; a review counts once its change merges, so a new day looks again.
    private volatile String seen = "";

    public GainLog(Gains gains, AreaProfiles profiles, ActivityStore activities, GainStore store, WriteVersion writes, Clock clock)
    {
        this.gains = requireNonNull(gains, "gains is null");
        this.profiles = requireNonNull(profiles, "profiles is null");
        this.activities = requireNonNull(activities, "activities is null");
        this.store = requireNonNull(store, "store is null");
        this.writes = requireNonNull(writes, "writes is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    @Scheduled(initialDelayString = "PT3M", fixedDelayString = "PT1M", scheduler = "workflowScheduler")
    public void check()
    {
        if (!keeping.compareAndSet(false, true)) {
            return;
        }
        executor.execute(() -> {
            try {
                keep();
            }
            catch (RuntimeException failure) {
                log.warn("The gains could not be kept", failure);
            }
            finally {
                keeping.set(false);
            }
        });
    }

    @PreDestroy
    public void close()
    {
        executor.shutdownNow();
    }

    void keep()
    {
        Instant now = clock.instant();
        String version = writes.current(SOURCES) + "@" + LocalDate.ofInstant(now, ZoneId.systemDefault());
        if (version.equals(seen)) {
            return;
        }
        List<Activity> window = activities.since(now.minus(ActivityCollector.KEPT));
        Map<String, String> areas = profiles.mainAreas(window);
        // ponytail: a gain whose item belongs to no repository has no area to strengthen, so it is not kept.
        store.saveAll(gains.recent(ActivityCollector.KEPT).stream()
                .flatMap(gain -> Optional.ofNullable(areas.get(gain.subject())).or(gain::repository).map(area -> new GainRecord(area, gain)).stream())
                .collect(toImmutableList()));
        seen = version;
    }
}
