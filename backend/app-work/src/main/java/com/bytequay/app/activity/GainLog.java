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
import com.bytequay.core.domain.Gain;
import com.bytequay.core.domain.GainRecord;
import com.bytequay.core.domain.PullRequest;
import com.bytequay.core.store.ActivityStore;
import com.bytequay.core.store.AppSettingsStore;
import com.bytequay.core.store.GainStore;
import com.bytequay.core.store.PullRequestStore;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.Sets;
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
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;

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
    private static final String HISTORY_KEY = "gains.history";
    private static final Duration HISTORY = Duration.ofDays(90);
    // What the user did themselves; a lesson kept is already its own Learned gain.
    private static final Set<Activity.Verb> STEPS = Sets.difference(EnumSet.allOf(Activity.Verb.class),
            EnumSet.of(Activity.Verb.READ, Activity.Verb.ASKED, Activity.Verb.PICK_OPENED, Activity.Verb.LESSON_KEPT)).immutableCopy();

    private final Gains gains;
    private final AreaProfiles profiles;
    private final ActivityStore activities;
    private final PullRequestStore pullRequests;
    private final AppSettingsStore settings;
    private final GainStore store;
    private final WriteVersion writes;
    private final Clock clock;
    private final ExecutorService executor = Executors.newSingleThreadExecutor(Thread.ofVirtual().name("gain-log-", 0).factory());
    private final AtomicBoolean keeping = new AtomicBoolean();
    // The ledger's write version and the local day the last pass saw; a review counts once its change merges, so a new day looks again.
    private volatile String seen = "";

    public GainLog(Gains gains, AreaProfiles profiles, ActivityStore activities, PullRequestStore pullRequests, AppSettingsStore settings, GainStore store,
            WriteVersion writes, Clock clock)
    {
        this.gains = requireNonNull(gains, "gains is null");
        this.profiles = requireNonNull(profiles, "profiles is null");
        this.activities = requireNonNull(activities, "activities is null");
        this.pullRequests = requireNonNull(pullRequests, "pullRequests is null");
        this.settings = requireNonNull(settings, "settings is null");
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
        // An ask earns nothing; it is kept so the area's first one stays a medal after the ledger forgets it.
        Stream<Gain> asks = window.stream().filter(activity -> activity.verb() == Activity.Verb.ASKED)
                .map(activity -> new Gain(Gain.Kind.ASKED, activity.at(), activity.subject(), activity.title(), activity.repository(), 1, Optional.empty(),
                        asker(activity.subject())));
        if (settings.get(HISTORY_KEY).isEmpty()) {
            history(now);
        }
        // ponytail: a gain whose item belongs to no repository has no area to strengthen, so it is not kept.
        store.saveAll(Stream.concat(gains.recent(ActivityCollector.KEPT).stream(), asks)
                .flatMap(gain -> Optional.ofNullable(areas.get(gain.subject())).or(gain::repository).map(area -> new GainRecord(area, gain)).stream())
                .collect(toImmutableList()));
        // Every other gain is kept first, so an area whose older history came in late is not new.
        store.saveAll(firsts(window, areas, store.all()));
        seen = version;
    }

    /**
     * The first thing the user did in each area no kept gain reached before, as a Learned gain: a step into an area new to them. One kept
     * at that moment is found again, so it stays put as the window moves on.
     *
     * @param window the ledger, oldest first
     */
    static List<GainRecord> firsts(List<Activity> window, Map<String, String> areas, List<GainRecord> kept)
    {
        // Being asked is someone else's act, so an area the user was only asked about is still new to them.
        Map<String, Instant> earliest = new HashMap<>();
        kept.stream().filter(record -> record.gain().kind() != Gain.Kind.ASKED)
                .forEach(record -> earliest.merge(record.area(), record.gain().at(), (left, right) -> left.isBefore(right) ? left : right));
        Set<String> seen = new HashSet<>();
        List<GainRecord> firsts = new ArrayList<>();
        for (Activity activity : window) {
            Optional<String> area = Optional.ofNullable(areas.get(activity.subject())).or(activity::repository);
            if (!STEPS.contains(activity.verb()) || area.isEmpty() || !seen.add(area.get())) {
                continue;
            }
            Instant before = earliest.get(area.get());
            if (before == null || !before.isBefore(activity.at())) {
                firsts.add(new GainRecord(area.get(), new Gain(Gain.Kind.LEARNED, activity.at(), activity.subject(), "First step in " + name(area.get()),
                        activity.repository(), 1, Optional.empty(), Optional.empty())));
            }
        }
        return firsts;
    }

    /** An area key's folder, or the repository for an area that is a whole repository. */
    private static String name(String area)
    {
        int colon = area.indexOf(':');
        return colon < 0 ? area : area.substring(colon + 1);
    }

    /** The author of the change that asked for the review; a bot is no one asking. */
    private Optional<String> asker(String subject)
    {
        return AreaProfiles.pullRequestId(pullRequests, subject).flatMap(pullRequests::findById).map(PullRequest::author).filter(login -> !login.endsWith("[bot]"));
    }

    /** Once, the merged pull requests of the 90 days before the ledger's window, read from stored rows only, so growth starts further back. */
    private void history(Instant now)
    {
        Instant to = now.minus(ActivityCollector.KEPT);
        AreaProfile profile = profiles.current();
        store.saveAll(pullRequests.findMergedBetween(to.minus(HISTORY), to).stream()
                .flatMap(pr -> gains.merged(pr).map(gain -> new GainRecord(profiles.areaOf(pr.repo(), pr.id(), pr.title(), profile), gain)).stream())
                .collect(toImmutableList()));
        settings.put(HISTORY_KEY, now.toString());
    }
}
