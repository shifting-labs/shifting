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

import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.app.agenda.PickSettings.Dismissed;
import io.github.shiftinglabs.shifting.app.agenda.PickSettings.Hold;
import io.github.shiftinglabs.shifting.app.agenda.PickSettings.Less;
import io.github.shiftinglabs.shifting.app.agenda.PickSettings.Seen;
import io.github.shiftinglabs.shifting.app.service.settings.JsonSettings;
import io.github.shiftinglabs.shifting.core.domain.AgendaItem;
import io.github.shiftinglabs.shifting.core.store.AppSettingsStore;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Stream;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static java.util.Objects.requireNonNull;

/** Keeps what the user told the picks; "less like this" entries are kept for the 14 days they count. */
@Component
public class PickSettingsService
{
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
        return JsonSettings.read(settings, mapper, KEY, PickSettings.class, PickSettings.DEFAULT);
    }

    public synchronized PickSettings save(List<String> pinned, List<String> muted, boolean personalized)
    {
        return put(get().withPinned(pinned).withMuted(muted).withPersonalized(personalized));
    }

    synchronized void less(AgendaItem item)
    {
        PickSettings current = get();
        put(current.withLess(replace(current.less(), Less::ref, item.ref(), Optional.of(new Less(item.ref(), item.title(), item.area(), clock.instant())))));
    }

    /** Clears an item with Got it until something newer happens on it. */
    synchronized void seen(String ref)
    {
        PickSettings current = get();
        put(current.withSeen(replace(current.seen(), Seen::ref, ref, Optional.of(new Seen(ref, clock.instant())))));
    }

    /** Takes back a Got it. */
    synchronized void unseen(String ref)
    {
        PickSettings current = get();
        put(current.withSeen(replace(current.seen(), Seen::ref, ref, Optional.empty())));
    }

    /** Holds an item of the queue until a time or a fact; a newer hold of the same item replaces it. */
    synchronized void hold(String ref, Hold.Kind kind, Optional<Instant> until, Optional<String> pullRef)
    {
        PickSettings current = get();
        put(current.withHeld(replace(current.held(), Hold::ref, ref, Optional.of(new Hold(ref, kind, until, clock.instant(), pullRef)))));
    }

    /** Marks a pull request of the queue Not interested: it stays out for a year, whatever happens on it. */
    synchronized void dismiss(String ref)
    {
        PickSettings current = get();
        put(current.withDismissed(replace(current.dismissed(), Dismissed::ref, ref, Optional.of(new Dismissed(ref, clock.instant())))));
    }

    public synchronized PickSettings undoLess(String ref)
    {
        PickSettings current = get();
        return put(current.withLess(replace(current.less(), Less::ref, ref, Optional.empty())));
    }

    /**
     * Forgets pins, mutes, every "less like this" and every ignored explore pick; the switch, Got it, holds and Not interested stay, since none
     * is learned.
     */
    public synchronized PickSettings reset()
    {
        return put(get().withPinned(ImmutableList.of()).withMuted(ImmutableList.of()).withLess(ImmutableList.of()).withForgetBefore(Optional.of(clock.instant())));
    }

    private PickSettings put(PickSettings next)
    {
        Instant after = clock.instant().minus(Picks.FEEDBACK);
        Instant seenAfter = clock.instant().minus(SEEN_KEPT);
        Instant dismissedAfter = clock.instant().minus(DISMISSED_KEPT);
        PickSettings kept = next.withLess(next.less().stream().filter(entry -> entry.at().isAfter(after)).collect(toImmutableList()))
                .withSeen(next.seen().stream().filter(entry -> entry.at().isAfter(seenAfter)).collect(toImmutableList()))
                .withHeld(next.held().stream().filter(entry -> entry.at().isAfter(seenAfter)).collect(toImmutableList()))
                .withDismissed(next.dismissed().stream().filter(entry -> entry.at().isAfter(dismissedAfter)).collect(toImmutableList()));
        JsonSettings.write(settings, mapper, KEY, kept);
        return kept;
    }

    /** The entries of other items, then the item's new entry, if any. */
    private static <T> List<T> replace(List<T> entries, Function<T, String> refOf, String ref, Optional<T> entry)
    {
        return Stream.concat(entries.stream().filter(value -> !refOf.apply(value).equals(ref)), entry.stream()).collect(toImmutableList());
    }
}
