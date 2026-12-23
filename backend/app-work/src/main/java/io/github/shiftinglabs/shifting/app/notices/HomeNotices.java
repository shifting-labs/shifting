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
package io.github.shiftinglabs.shifting.app.notices;

import io.github.shiftinglabs.shifting.core.domain.AssistantReport;
import io.github.shiftinglabs.shifting.core.store.AppSettingsStore;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Stream;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static java.util.Objects.requireNonNull;

/**
 * The notices Home lists, the same for the Mac's window and its phones: what either cleared stays cleared on both, finished work leaves
 * after a day, and a task shows its newest notice.
 */
@Service
public class HomeNotices
{
    static final String CLEARED = "home.cleared:";
    static final String EARLIER_PHONE_CLEARED = "companion.home.hidden:";
    // Clearing a quiet notice must not hide a later serious one with the same id.
    static final String PASSIVE = "passive:";
    // A card the user asked for again after a check took it back: nothing takes it back twice.
    static final String WANTED = "home.wanted:";
    // Stands where a clear names its phone card, so a card the app took back can be told from one the user cleared.
    private static final String TAKEN_BACK = "taken-back";
    private static final Duration RECENT = Duration.ofHours(24);
    private static final int RECENT_KEPT = 50;
    // A mark whose notice is gone, or a card mark, goes after this long; a card's source is retained for at most a week.
    private static final Duration KEPT = Duration.ofDays(8);
    private static final Duration AGING = Duration.ofMinutes(10);
    private static final int MAXIMUM_ID = 1000;
    private static final Comparator<AppNotice> NEWEST = Comparator.comparing(AppNotice::occurredAt).reversed().thenComparing(AppNotice::id);

    private final AppNoticeService notices;
    private final AppSettingsStore settings;
    private final Clock clock;
    private final AtomicLong revision = new AtomicLong();

    public HomeNotices(AppNoticeService notices, AppSettingsStore settings, Clock clock)
    {
        this.notices = requireNonNull(notices, "notices is null");
        this.settings = requireNonNull(settings, "settings is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    /** 0.5.8 kept the cards a phone cleared under keys of their own; they become Home's marks, with their time, so they stay cleared. */
    @EventListener(ApplicationReadyEvent.class)
    public void keepEarlierPhoneClears()
    {
        for (String key : settings.keys(EARLIER_PHONE_CLEARED)) {
            settings.get(key).ifPresent(value -> settings.put(CLEARED + key.substring(EARLIER_PHONE_CLEARED.length()), value.lines().findFirst().orElse("0")));
            settings.delete(key);
        }
    }

    public List<AppNotice> listed()
    {
        return listed(notices.alerts(), cleared(), clock.instant());
    }

    /** Changes with every clear, with what the notices hold only in memory, and as listed notices age past a day. */
    public String version()
    {
        // ponytail: a finished notice may outstay its day by up to ten minutes; a shorter step rebuilds the list more often.
        return revision.get() + "-" + notices.unsaved() + "-" + clock.millis() / AGING.toMillis();
    }

    /** Ids cleared from Home: notices, and the phone's cards that no notice carries. */
    public Set<String> cleared()
    {
        return settings.keys(CLEARED).stream().map(key -> key.substring(CLEARED.length())).collect(toImmutableSet());
    }

    /** When Home cleared each of these notices, on the Mac or a phone, by notice id, as `listed` reads the marks; one not cleared is left out. */
    public Map<String, Instant> clearedAt(Collection<AppNotice> shown)
    {
        Set<String> marks = cleared();
        Map<String, Instant> times = new HashMap<>();
        for (AppNotice notice : shown) {
            Stream.of(notice.id(), PASSIVE + notice.id()).filter(mark -> marks.contains(mark) && (!mark.startsWith(PASSIVE) || !interrupts(notice))).findFirst()
                    .ifPresent(mark -> times.put(notice.id(), Instant.ofEpochMilli(at(CLEARED + mark))));
        }
        return times;
    }

    /** Clears a notice, or a card no notice carries, from Home; `card` names the phone's card for it, so its Undo finds it. */
    public void clear(String id, Optional<String> card)
    {
        checkArgument(!id.isBlank() && id.length() <= MAXIMUM_ID, "A cleared id must be 1 to %s characters", MAXIMUM_ID);
        List<AppNotice> alerts = notices.alerts();
        Set<String> live = alerts.stream().map(AppNotice::id).collect(toImmutableSet());
        String key = alerts.stream().filter(notice -> notice.id().equals(id) && !interrupts(notice)).findFirst().map(notice -> PASSIVE + id).orElse(id);
        long now = clock.millis();
        for (String each : settings.keys(CLEARED)) {
            String marked = each.substring(CLEARED.length());
            if (!live.contains(marked.startsWith(PASSIVE) ? marked.substring(PASSIVE.length()) : marked) && at(each) < now - KEPT.toMillis()) {
                settings.delete(each);
            }
        }
        settings.put(CLEARED + key, now + card.map(name -> "\n" + name).orElse(""));
        revision.incrementAndGet();
    }

    /** Brings back a notice or card cleared by its id or its phone card's. */
    public void restore(String id)
    {
        for (String each : settings.keys(CLEARED)) {
            String marked = each.substring(CLEARED.length());
            if (marked.equals(id) || marked.equals(PASSIVE + id) || settings.get(each).filter(value -> value.lines().skip(1).anyMatch(id::equals)).isPresent()) {
                settings.delete(each);
            }
        }
        revision.incrementAndGet();
    }

    /** Takes back a card that a check found the user is no longer needed for. It leaves as a cleared one does. */
    public void takeBack(String id)
    {
        clear(id, Optional.of(TAKEN_BACK));
    }

    public boolean takenBack(String id)
    {
        return settings.get(CLEARED + id).filter(value -> value.lines().skip(1).anyMatch(TAKEN_BACK::equals)).isPresent();
    }

    /** Brings back a card a check took back, for good. */
    public void want(String id)
    {
        settings.keys(WANTED).stream().filter(key -> at(key) < clock.millis() - KEPT.toMillis()).forEach(settings::delete);
        settings.put(WANTED + id, Long.toString(clock.millis()));
        restore(id);
    }

    public boolean wanted(String id)
    {
        return settings.get(WANTED + id).isPresent();
    }

    static List<AppNotice> listed(List<AppNotice> alerts, Set<String> cleared, Instant now)
    {
        List<AppNotice> kept = new ArrayList<>();
        for (AppNotice notice : alerts) {
            boolean quiet = !needsAction(notice) && !interrupts(notice);
            if (cleared.contains(notice.id()) || !interrupts(notice) && cleared.contains(PASSIVE + notice.id()) || quiet && notice.occurredAt().isBefore(now.minus(RECENT))) {
                continue;
            }
            // A task's newer notice takes the place of its older ones, unless both wait on the user.
            kept.removeIf(prior -> prior.taskId().equals(notice.taskId()) && !(needsAction(prior) && needsAction(notice)));
            kept.add(notice);
        }
        Set<String> dropped = kept.stream().filter(notice -> !needsAction(notice) && !interrupts(notice)).sorted(NEWEST).skip(RECENT_KEPT).map(AppNotice::id)
                .collect(toImmutableSet());
        return kept.stream().filter(notice -> !dropped.contains(notice.id())).collect(toImmutableList());
    }

    static boolean needsAction(AppNotice notice)
    {
        return notice.kind() != AppNotice.Kind.TURN_FINISHED && notice.kind() != AppNotice.Kind.NEXT_WORK;
    }

    private static boolean interrupts(AppNotice notice)
    {
        return notice.delivery() == AssistantReport.Delivery.INTERRUPT;
    }

    private long at(String key)
    {
        try {
            return settings.get(key).flatMap(value -> value.lines().findFirst()).map(Long::parseLong).orElse(0L);
        }
        catch (NumberFormatException unreadable) {
            return 0;
        }
    }
}
