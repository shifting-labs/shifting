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
package io.github.shiftinglabs.shifting.core.domain;

import com.google.common.collect.ImmutableList;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Optional;

import static com.google.common.base.Preconditions.checkArgument;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkText;
import static java.util.Objects.requireNonNull;

/**
 * Something the user asked Shifting to remind them of at a time; Shifting's own, never written to Google.
 *
 * @param at the time it is for; a repeating reminder's next time
 * @param alarmMinutes how long before {@code at} the alarm goes off, one of {@link #ALARMS}
 * @param snoozedUntil when a snoozed alarm goes off again
 * @param doneAt when a reminder that does not repeat was done
 */
public record Reminder(
        String id,
        String title,
        String note,
        Optional<Link> link,
        Instant at,
        int alarmMinutes,
        Repeat repeat,
        boolean notifyMac,
        boolean notifyPhone,
        Optional<Instant> snoozedUntil,
        Optional<Instant> doneAt)
{
    public static final List<Integer> ALARMS = ImmutableList.of(0, 5, 10, 30, 60);

    public Reminder
    {
        checkText(id, "id", 100);
        checkText(title, "title", 300);
        requireNonNull(note, "note is null");
        checkArgument(note.length() <= 4000, "note is longer than 4000 characters");
        requireNonNull(link, "link is null");
        requireNonNull(at, "at is null");
        checkArgument(ALARMS.contains(alarmMinutes), "alarmMinutes must be one of %s", ALARMS);
        requireNonNull(repeat, "repeat is null");
        requireNonNull(snoozedUntil, "snoozedUntil is null");
        requireNonNull(doneAt, "doneAt is null");
    }

    /** When the alarm goes off: the end of a snooze, or the alarm's time before {@code at}. */
    public Instant ringsAt()
    {
        return snoozedUntil.orElse(at.minus(Duration.ofMinutes(alarmMinutes)));
    }

    /** Whether the Mac shows its alarm now: it is not done, the Mac is notified, and its time has come. */
    public boolean ringsOnMac(Instant now)
    {
        return doneAt.isEmpty() && notifyMac && !ringsAt().isAfter(now);
    }

    public Reminder at(Instant time)
    {
        return new Reminder(id, title, note, link, time, alarmMinutes, repeat, notifyMac, notifyPhone, snoozedUntil, doneAt);
    }

    public Reminder snoozed(Optional<Instant> until)
    {
        return new Reminder(id, title, note, link, at, alarmMinutes, repeat, notifyMac, notifyPhone, until, doneAt);
    }

    public Reminder done(Instant now)
    {
        return new Reminder(id, title, note, link, at, alarmMinutes, repeat, notifyMac, notifyPhone, Optional.empty(), Optional.of(now));
    }

    /** What the reminder is about: a pull request, a task, an email or an event, by its reference, with the title to show. */
    public record Link(String kind, String ref, String title)
    {
        public Link
        {
            checkArgument(ImmutableList.of("pr", "task", "mail", "event").contains(kind), "link kind must be pr, task, mail or event");
            checkText(ref, "ref", 500);
            checkText(title, "link title", 300);
        }
    }

    public enum Repeat
    {
        NEVER, DAILY, WEEKDAYS, WEEKLY;

        /** The time after {@code time} on the user's wall clock, or nothing for a reminder that does not repeat. */
        public Optional<Instant> after(Instant time, ZoneId zone)
        {
            ZonedDateTime local = time.atZone(zone);
            return switch (this) {
                case NEVER -> Optional.empty();
                case DAILY -> Optional.of(local.plusDays(1).toInstant());
                case WEEKLY -> Optional.of(local.plusWeeks(1).toInstant());
                case WEEKDAYS -> {
                    ZonedDateTime next = local.plusDays(1);
                    while (next.getDayOfWeek() == DayOfWeek.SATURDAY || next.getDayOfWeek() == DayOfWeek.SUNDAY) {
                        next = next.plusDays(1);
                    }
                    yield Optional.of(next.toInstant());
                }
            };
        }
    }
}
