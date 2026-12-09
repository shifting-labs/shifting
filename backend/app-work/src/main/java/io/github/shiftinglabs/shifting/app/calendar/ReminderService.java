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
package io.github.shiftinglabs.shifting.app.calendar;

import io.github.shiftinglabs.shifting.core.domain.Reminder;
import io.github.shiftinglabs.shifting.core.store.ReminderStore;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static java.util.Objects.requireNonNull;

/** The user's reminders: kept on this Mac, drawn on the Calendar, and rung by the Mac when their alarm's time comes. */
@Service
public class ReminderService
{
    static final Duration SNOOZE = Duration.ofMinutes(10);

    private final ReminderStore reminders;
    private final Clock clock;

    public ReminderService(ReminderStore reminders, Clock clock)
    {
        this.reminders = requireNonNull(reminders, "reminders is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    /** A new reminder's values, or an edited reminder's. */
    public record Draft(String title, String note, Optional<Reminder.Link> link, Instant at, int alarmMinutes, Reminder.Repeat repeat, boolean notifyMac,
            boolean notifyPhone)
    {
        public Draft
        {
            note = note == null ? "" : note;
            link = link == null ? Optional.empty() : link;
            repeat = repeat == null ? Reminder.Repeat.NEVER : repeat;
        }
    }

    /** Each reminder on the days from {@code first} to {@code last} of the user's wall clock; a repeating one at every time it comes from its next on. */
    public List<Reminder> between(LocalDate first, LocalDate last)
    {
        ZoneId zone = ZoneId.systemDefault();
        Instant start = first.atStartOfDay(zone).toInstant();
        Instant end = last.plusDays(1).atStartOfDay(zone).toInstant();
        List<Reminder> shown = new ArrayList<>();
        for (Reminder reminder : reminders.all()) {
            Optional<Instant> time = Optional.of(reminder.at());
            while (time.isPresent() && time.get().isBefore(end)) {
                if (!time.get().isBefore(start)) {
                    // Only the next time is snoozed; the times after it ring as set.
                    shown.add(time.get().equals(reminder.at()) ? reminder : reminder.at(time.get()).snoozed(Optional.empty()));
                }
                time = reminder.repeat().after(time.get(), zone);
            }
        }
        return shown.stream().sorted(Comparator.comparing(Reminder::at)).collect(toImmutableList());
    }

    /** The reminders whose alarm goes off on the Mac now, the earliest first. */
    public List<Reminder> ringing()
    {
        return ringing(Reminder::notifyMac);
    }

    /** The reminders whose alarm goes off on the paired phones now, the earliest first. */
    public List<Reminder> ringingOnPhone()
    {
        return ringing(Reminder::notifyPhone);
    }

    private List<Reminder> ringing(Predicate<Reminder> notified)
    {
        Instant now = clock.instant();
        return reminders.open().stream().filter(reminder -> notified.test(reminder) && reminder.rings(now)).sorted(Comparator.comparing(Reminder::ringsAt))
                .collect(toImmutableList());
    }

    public Optional<Reminder> find(String id)
    {
        return reminders.find(id);
    }

    public Reminder create(Draft draft)
    {
        Reminder reminder = new Reminder(UUID.randomUUID().toString(), draft.title(), draft.note(), draft.link(), draft.at(), draft.alarmMinutes(), draft.repeat(),
                draft.notifyMac(), draft.notifyPhone(), Optional.empty(), Optional.empty());
        reminders.save(reminder);
        return reminder;
    }

    /** Saves new values; a reminder moved to another time rings again, and one left at its time keeps its snooze and whether it was done. */
    public Optional<Reminder> update(String id, Draft draft)
    {
        return reminders.find(id).map(old -> {
            boolean kept = old.at().equals(draft.at()) && old.alarmMinutes() == draft.alarmMinutes();
            Reminder reminder = new Reminder(id, draft.title(), draft.note(), draft.link(), draft.at(), draft.alarmMinutes(), draft.repeat(), draft.notifyMac(),
                    draft.notifyPhone(), kept ? old.snoozedUntil() : Optional.empty(), kept ? old.doneAt() : Optional.empty());
            reminders.save(reminder);
            return reminder;
        });
    }

    public boolean delete(String id)
    {
        if (reminders.find(id).isEmpty()) {
            return false;
        }
        reminders.delete(id);
        return true;
    }

    /** Done: a reminder that repeats moves to its first time after now, and any other is kept as done. */
    public Optional<Reminder> done(String id)
    {
        Instant now = clock.instant();
        return reminders.find(id).map(reminder -> {
            Optional<Instant> next = reminder.repeat().after(reminder.at(), ZoneId.systemDefault());
            while (next.isPresent() && !next.get().isAfter(now)) {
                next = reminder.repeat().after(next.get(), ZoneId.systemDefault());
            }
            Reminder saved = next.map(time -> reminder.at(time).snoozed(Optional.empty())).orElseGet(() -> reminder.done(now));
            reminders.save(saved);
            return saved;
        });
    }

    /** Rings again at {@code until}, or ten minutes from now. */
    public Optional<Reminder> snooze(String id, Optional<Instant> until)
    {
        Instant now = clock.instant();
        Instant time = until.orElse(now.plus(SNOOZE));
        checkArgument(time.isAfter(now), "A snooze ends after now");
        return reminders.find(id).map(reminder -> {
            Reminder saved = reminder.snoozed(Optional.of(time));
            reminders.save(saved);
            return saved;
        });
    }
}
