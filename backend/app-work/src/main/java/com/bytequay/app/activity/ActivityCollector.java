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
import com.bytequay.core.domain.RecentTouch;
import com.bytequay.core.store.ActivityStore;
import com.bytequay.core.store.RecentStore;
import com.google.common.collect.ImmutableList;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static java.util.Objects.requireNonNull;

/**
 * Keeps the activity ledger: one row per thing the user did, collected from what ByteQuay already stores, so nothing new is asked of
 * the host.
 */
@Component
public class ActivityCollector
{
    static final Duration KEPT = Duration.ofDays(90);

    private static final Logger log = LoggerFactory.getLogger(ActivityCollector.class);
    private static final List<String> SOURCES = ImmutableList.of("recent_touch");

    private final RecentStore recent;
    private final ActivityStore activities;
    private final WriteVersion writes;
    private final Clock clock;
    private final ExecutorService executor = Executors.newSingleThreadExecutor(Thread.ofVirtual().name("activity-collector-", 0).factory());
    private final AtomicBoolean collecting = new AtomicBoolean();
    // The sources' write version and the local day the last pass saw; a pass repeats only when either moved.
    private volatile String seen = "";
    private volatile boolean filled;

    public ActivityCollector(RecentStore recent, ActivityStore activities, WriteVersion writes, Clock clock)
    {
        this.recent = requireNonNull(recent, "recent is null");
        this.activities = requireNonNull(activities, "activities is null");
        this.writes = requireNonNull(writes, "writes is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    @Scheduled(initialDelayString = "PT1M", fixedDelayString = "PT1M", scheduler = "workflowScheduler")
    public void check()
    {
        if (!collecting.compareAndSet(false, true)) {
            return;
        }
        executor.execute(() -> {
            try {
                collect();
            }
            catch (RuntimeException failure) {
                log.warn("The activity ledger could not be collected", failure);
            }
            finally {
                collecting.set(false);
            }
        });
    }

    @PreDestroy
    public void close()
    {
        executor.shutdownNow();
    }

    void collect()
    {
        Instant now = clock.instant();
        ZoneId zone = ZoneId.systemDefault();
        LocalDate today = LocalDate.ofInstant(now, zone);
        String version = writes.current(SOURCES) + "@" + today;
        if (version.equals(seen)) {
            return;
        }
        // The first pass after a start fills the whole window; later ones reread yesterday and today, where touches still change.
        LocalDate from = filled ? today.minusDays(1) : LocalDate.ofInstant(now.minus(KEPT), zone);
        activities.saveAll(recent.findTouches(from, today).stream().map(ActivityCollector::touched).collect(toImmutableList()));
        activities.deleteBefore(now.minus(KEPT));
        filled = true;
        seen = version;
    }

    /** An in-app action: the day's strongest reason for one item, so a weaker action on the same item and day is not kept. */
    static Activity touched(RecentTouch touch)
    {
        Optional<String> repository = Optional.ofNullable(touch.repo()).filter(repo -> !repo.isBlank());
        String subject = repository.flatMap(repo -> Optional.ofNullable(touch.number()).map(number -> repo + "#" + number)).orElse(touch.itemKey());
        return new Activity("touch:" + touch.id() + ":" + touch.reason(), touch.touchedAt(), Activity.Verb.valueOf(touch.reason().name()), repository, subject,
                touch.title(), ImmutableList.of());
    }
}
