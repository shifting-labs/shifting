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
package io.github.shiftinglabs.shifting.app.agenda;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.core.domain.AgendaItem;
import io.github.shiftinglabs.shifting.core.store.AppSettingsStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static java.util.Objects.requireNonNull;

/** Keeps what the user told the picks; "less like this" entries are kept for the 14 days they count. */
@Component
public class PickSettingsService
{
    private static final Logger log = LoggerFactory.getLogger(PickSettingsService.class);
    private static final String KEY = "picks.settings";
    /** A Got it or a hold older than this no longer matters: anything still asked by then has newer activity, or is gone. */
    private static final Duration SEEN_KEPT = Duration.ofDays(30);
    /** A pull request still asked of the user a year after Not interested comes back; most go quiet long before, and leave the queue by then. */
    private static final Duration DISMISSED_KEPT = Duration.ofDays(365);

    private final AppSettingsStore settings;
    private final ObjectMapper mapper;
    private final Clock clock;

    public PickSettingsService(AppSettingsStore settings, ObjectMapper mapper, Clock clock)
    {
        this.settings = requireNonNull(settings, "settings is null");
        this.mapper = requireNonNull(mapper, "mapper is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    public synchronized PickSettings get()
    {
        return settings.get(KEY).map(value -> {
            try {
                return mapper.readValue(value, PickSettings.class);
            }
            catch (JsonProcessingException | IllegalArgumentException unreadable) {
                log.warn("Ignoring unreadable pick settings: {}", unreadable.getMessage());
                return PickSettings.DEFAULT;
            }
        }).orElse(PickSettings.DEFAULT);
    }

    public synchronized PickSettings save(List<String> pinned, List<String> muted, boolean personalized)
    {
        PickSettings current = get();
        return put(new PickSettings(pinned, muted, personalized, current.less(), current.forgetBefore(), current.seen(), current.held(), current.dismissed()));
    }

    synchronized void less(AgendaItem item)
    {
        PickSettings current = get();
        List<PickSettings.Less> less = Stream.concat(current.less().stream().filter(entry -> !entry.ref().equals(item.ref())),
                Stream.of(new PickSettings.Less(item.ref(), item.title(), item.area(), clock.instant()))).collect(toImmutableList());
        put(new PickSettings(current.pinned(), current.muted(), current.personalized(), less, current.forgetBefore(), current.seen(), current.held(), current.dismissed()));
    }

    /** Clears an item with Got it until something newer happens on it. */
    synchronized void seen(String ref)
    {
        PickSettings current = get();
        List<PickSettings.Seen> seen = Stream.concat(current.seen().stream().filter(entry -> !entry.ref().equals(ref)),
                Stream.of(new PickSettings.Seen(ref, clock.instant()))).collect(toImmutableList());
        put(new PickSettings(current.pinned(), current.muted(), current.personalized(), current.less(), current.forgetBefore(), seen, current.held(), current.dismissed()));
    }

    /** Takes back a Got it. */
    synchronized void unseen(String ref)
    {
        PickSettings current = get();
        put(new PickSettings(current.pinned(), current.muted(), current.personalized(), current.less(), current.forgetBefore(),
                current.seen().stream().filter(entry -> !entry.ref().equals(ref)).collect(toImmutableList()), current.held(), current.dismissed()));
    }

    /** Holds an item of the queue until a time or a fact; a newer hold of the same item replaces it. */
    synchronized void hold(String ref, PickSettings.Hold.Kind kind, Optional<Instant> until, Optional<String> pullRef)
    {
        PickSettings current = get();
        List<PickSettings.Hold> held = Stream.concat(current.held().stream().filter(entry -> !entry.ref().equals(ref)),
                Stream.of(new PickSettings.Hold(ref, kind, until, clock.instant(), pullRef))).collect(toImmutableList());
        put(new PickSettings(current.pinned(), current.muted(), current.personalized(), current.less(), current.forgetBefore(), current.seen(), held, current.dismissed()));
    }

    /** Marks a pull request of the queue Not interested: it stays out for a year, whatever happens on it. */
    synchronized void dismiss(String ref)
    {
        PickSettings current = get();
        List<PickSettings.Dismissed> dismissed = Stream.concat(current.dismissed().stream().filter(entry -> !entry.ref().equals(ref)),
                Stream.of(new PickSettings.Dismissed(ref, clock.instant()))).collect(toImmutableList());
        put(new PickSettings(current.pinned(), current.muted(), current.personalized(), current.less(), current.forgetBefore(), current.seen(), current.held(), dismissed));
    }

    public synchronized PickSettings undoLess(String ref)
    {
        PickSettings current = get();
        return put(new PickSettings(current.pinned(), current.muted(), current.personalized(),
                current.less().stream().filter(entry -> !entry.ref().equals(ref)).collect(toImmutableList()), current.forgetBefore(), current.seen(), current.held(),
                current.dismissed()));
    }

    /**
     * Forgets pins, mutes, every "less like this" and every ignored explore pick; the switch, Got it, holds and Not interested stay, since none
     * is learned.
     */
    public synchronized PickSettings reset()
    {
        PickSettings current = get();
        return put(new PickSettings(ImmutableList.of(), ImmutableList.of(), current.personalized(), ImmutableList.of(), Optional.of(clock.instant()), current.seen(),
                current.held(), current.dismissed()));
    }

    private PickSettings put(PickSettings next)
    {
        Instant after = clock.instant().minus(Picks.FEEDBACK);
        Instant seenAfter = clock.instant().minus(SEEN_KEPT);
        Instant dismissedAfter = clock.instant().minus(DISMISSED_KEPT);
        PickSettings kept = new PickSettings(next.pinned(), next.muted(), next.personalized(),
                next.less().stream().filter(entry -> entry.at().isAfter(after)).collect(toImmutableList()), next.forgetBefore(),
                next.seen().stream().filter(entry -> entry.at().isAfter(seenAfter)).collect(toImmutableList()),
                next.held().stream().filter(entry -> entry.at().isAfter(seenAfter)).collect(toImmutableList()),
                next.dismissed().stream().filter(entry -> entry.at().isAfter(dismissedAfter)).collect(toImmutableList()));
        try {
            settings.put(KEY, mapper.writeValueAsString(kept));
        }
        catch (JsonProcessingException impossible) {
            throw new IllegalStateException("Could not save the pick settings", impossible);
        }
        return kept;
    }
}
