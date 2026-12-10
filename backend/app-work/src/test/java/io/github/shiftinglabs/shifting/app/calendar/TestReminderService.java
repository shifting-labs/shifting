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

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.core.domain.Reminder;
import io.github.shiftinglabs.shifting.core.store.ReminderStore;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TestReminderService
{
    // Wednesday 2026-12-09, 11:00 on the wall clock the service reads days in.
    private static final Instant NOW = local("2026-12-09T11:00");

    private final MemoryReminders store = new MemoryReminders();
    private final ReminderService service = new ReminderService(store, Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void ringsWhenTheAlarmComesUntilDoneOrSnoozed()
    {
        Reminder soon = service.create(draft("Reply on retry backoff", local("2026-12-09T11:20"), 30, Reminder.Repeat.NEVER, true));
        service.create(draft("Cut release notes", local("2026-12-09T17:00"), 0, Reminder.Repeat.NEVER, true));
        service.create(draft("Only on the phone", local("2026-12-09T10:00"), 0, Reminder.Repeat.NEVER, false));
        assertThat(service.ringing()).extracting(Reminder::title).containsExactly("Reply on retry backoff");
        assertThat(service.ringingOnPhone()).extracting(Reminder::title).containsExactly("Only on the phone", "Reply on retry backoff");

        Reminder snoozed = service.snooze(soon.id(), Optional.empty()).orElseThrow();
        assertThat(snoozed.ringsAt()).isEqualTo(NOW.plus(ReminderService.SNOOZE));
        assertThat(service.ringing()).isEmpty();
        assertThatThrownBy(() -> service.snooze(soon.id(), Optional.of(NOW))).isInstanceOf(IllegalArgumentException.class);

        Reminder done = service.done(soon.id()).orElseThrow();
        assertThat(done.doneAt()).contains(NOW);
        assertThat(done.snoozedUntil()).isEmpty();
        assertThat(service.between(day("2026-12-09"), day("2026-12-09"))).extracting(Reminder::title).containsExactly("Only on the phone", "Reply on retry backoff",
                "Cut release notes");
    }

    @Test
    void repeatsOnWeekdaysAndMovesOnWhenDone()
    {
        // Friday's 9:00, which the user did not mark done until Wednesday.
        Reminder standup = service.create(draft("Post standup notes", local("2026-12-04T09:00"), 0, Reminder.Repeat.WEEKDAYS, true));

        assertThat(service.between(day("2026-12-04"), day("2026-12-08"))).extracting(Reminder::at)
                .containsExactly(local("2026-12-04T09:00"), local("2026-12-07T09:00"), local("2026-12-08T09:00"));
        assertThat(service.ringing()).extracting(Reminder::id).containsExactly(standup.id());

        assertThat(service.done(standup.id()).orElseThrow().at()).isEqualTo(local("2026-12-10T09:00"));
        assertThat(service.ringing()).isEmpty();
        assertThat(service.between(day("2026-12-09"), day("2026-12-14"))).extracting(Reminder::at)
                .containsExactly(local("2026-12-10T09:00"), local("2026-12-11T09:00"), local("2026-12-14T09:00"));
    }

    @Test
    void anEditAtTheSameTimeKeepsTheSnoozeAndAMoveRingsAgain()
    {
        Reminder reminder = service.create(draft("Check nightly benchmark", local("2026-12-09T10:30"), 0, Reminder.Repeat.NEVER, true));
        service.snooze(reminder.id(), Optional.empty());

        Reminder renamed = service.update(reminder.id(), draft("Check the nightly benchmark", local("2026-12-09T10:30"), 0, Reminder.Repeat.NEVER, true)).orElseThrow();
        assertThat(renamed.snoozedUntil()).isPresent();
        Reminder moved = service.update(reminder.id(), draft("Check the nightly benchmark", local("2026-12-09T10:45"), 0, Reminder.Repeat.NEVER, true)).orElseThrow();
        assertThat(moved.snoozedUntil()).isEmpty();
        assertThat(service.ringing()).extracting(Reminder::title).containsExactly("Check the nightly benchmark");

        assertThat(service.delete(reminder.id())).isTrue();
        assertThat(service.delete(reminder.id())).isFalse();
        assertThat(service.update(reminder.id(), draft("Gone", NOW, 0, Reminder.Repeat.NEVER, true))).isEmpty();
    }

    private static ReminderService.Draft draft(String title, Instant at, int alarm, Reminder.Repeat repeat, boolean mac)
    {
        return new ReminderService.Draft(title, "", Optional.empty(), at, alarm, repeat, mac, true);
    }

    private static Instant local(String time)
    {
        return LocalDateTime.parse(time).atZone(ZoneId.systemDefault()).toInstant();
    }

    private static LocalDate day(String day)
    {
        return LocalDate.parse(day);
    }

    private static final class MemoryReminders
            implements ReminderStore
    {
        private final Map<String, Reminder> saved = new LinkedHashMap<>();

        @Override
        public void save(Reminder reminder)
        {
            saved.put(reminder.id(), reminder);
        }

        @Override
        public Optional<Reminder> find(String id)
        {
            return Optional.ofNullable(saved.get(id));
        }

        @Override
        public List<Reminder> all()
        {
            return ImmutableList.copyOf(saved.values());
        }

        @Override
        public List<Reminder> open()
        {
            return saved.values().stream().filter(reminder -> reminder.doneAt().isEmpty()).toList();
        }

        @Override
        public void delete(String id)
        {
            saved.remove(id);
        }
    }
}
