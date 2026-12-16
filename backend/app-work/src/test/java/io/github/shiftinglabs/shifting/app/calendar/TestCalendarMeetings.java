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

import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import com.google.common.util.concurrent.MoreExecutors;
import io.github.shiftinglabs.shifting.app.service.InMemoryAppSettingsStore;
import io.github.shiftinglabs.shifting.integration.google.GoogleAccount;
import io.github.shiftinglabs.shifting.integration.google.GoogleCalendar;
import io.github.shiftinglabs.shifting.integration.google.GoogleCalendars;
import io.github.shiftinglabs.shifting.integration.google.GoogleEvent;
import io.github.shiftinglabs.shifting.integration.google.GoogleReply;
import io.github.shiftinglabs.shifting.integration.google.GoogleStatus;
import io.github.shiftinglabs.shifting.integration.google.GoogleWorkspace;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TestCalendarMeetings
{
    private static final LocalDate MONDAY = LocalDate.parse("2026-12-07");
    private static final Instant FROM = MONDAY.atStartOfDay(ZoneId.systemDefault()).toInstant();
    private static final Instant TO = MONDAY.plusDays(7).atStartOfDay(ZoneId.systemDefault()).toInstant();

    private final GoogleWorkspace google = mock(GoogleWorkspace.class);
    private final GoogleCalendars calendars = mock(GoogleCalendars.class);
    private final CalendarMeetings meetings = new CalendarMeetings(google, calendars, new InMemoryAppSettingsStore(), new ObjectMapper(),
            MoreExecutors.newDirectExecutorService(), Clock.fixed(Instant.parse("2026-12-09T05:40:00Z"), ZoneOffset.UTC));

    @Test
    void everyAccountsCalendarsTakeColoursInListOrderAndKeepWhetherTheyShow()
    {
        accounts();
        meetings.show("a1|train", false);
        meetings.show(CalendarMeetings.REMINDERS, false);
        meetings.show("a1|train", false);

        CalendarMeetings.Sources sources = meetings.sources();

        assertThat(sources.work()).isTrue();
        assertThat(sources.reminders()).isFalse();
        assertThat(sources.accounts()).extracting(CalendarMeetings.Account::email, CalendarMeetings.Account::state)
                .containsExactly(tuple("you@example.net", GoogleAccount.State.READY), tuple("you@example.com", GoogleAccount.State.EXPIRED));
        assertThat(sources.accounts().getFirst().calendars()).extracting(CalendarMeetings.Calendar::key, CalendarMeetings.Calendar::color, CalendarMeetings.Calendar::shown)
                .containsExactly(tuple("a1|you@example.net", "blue", true), tuple("a1|team", "teal", true), tuple("a1|train", "purple", false));
        assertThat(sources.accounts().getLast().calendars()).isEmpty();
        assertThat(sources.accounts().getLast().problem()).contains("Google ended the sign-in. Reconnect it in Settings.");

        meetings.show("a1|train", true);
        assertThat(meetings.sources().accounts().getFirst().calendars()).allMatch(CalendarMeetings.Calendar::shown);
    }

    @Test
    void readsTheShownCalendarsKeepingTheRestWhenOneFailsAndReusesAReadForTwoMinutes()
    {
        accounts();
        meetings.show("a1|train", false);
        when(calendars.events("p1", "you@example.net", FROM, TO)).thenReturn(ImmutableList.of(
                new GoogleEvent("e1", "you@example.net", "Design review", "2026-12-09T14:00:00+08:00", "2026-12-09T15:00:00+08:00", false, Optional.empty(), true),
                new GoogleEvent("e2", "you@example.net", "Vendor pitch", "2026-12-09T16:00:00+08:00", "2026-12-09T17:00:00+08:00", false,
                        Optional.of(GoogleReply.DECLINED), false),
                new GoogleEvent("e3", "you@example.net", "Roadmap sync", "2026-12-10T10:00:00+08:00", "2026-12-10T10:30:00+08:00", false,
                        Optional.of(GoogleReply.NEEDS_ACTION), false)));
        when(calendars.events("p1", "team", FROM, TO)).thenThrow(new IllegalStateException("Access to this calendar was denied."));

        CalendarMeetings.Meetings read = meetings.meetings(MONDAY, MONDAY.plusDays(6), false);

        assertThat(read.meetings()).extracting(CalendarMeetings.Meeting::title, CalendarMeetings.Meeting::color, CalendarMeetings.Meeting::profile,
                CalendarMeetings.Meeting::declined, CalendarMeetings.Meeting::invited).containsExactly(tuple("Design review", "blue", "p1", false, false),
                tuple("Vendor pitch", "blue", "p1", true, false), tuple("Roadmap sync", "blue", "p1", false, true));
        assertThat(read.problems()).containsExactly(
                new CalendarMeetings.Problem("you@example.com", Optional.empty(), "Google ended the sign-in. Reconnect it in Settings."),
                new CalendarMeetings.Problem("you@example.net", Optional.of("Team on-call"), "Access to this calendar was denied."));
        verify(calendars, never()).events(eq("p1"), eq("train"), any(), any());

        meetings.meetings(MONDAY, MONDAY.plusDays(6), false);
        verify(calendars, times(1)).events("p1", "you@example.net", FROM, TO);
        verify(calendars, times(1)).calendars("p1");
        meetings.meetings(MONDAY, MONDAY.plusDays(6), true);
        verify(calendars, times(2)).events("p1", "you@example.net", FROM, TO);
        verify(calendars, times(2)).calendars("p1");
    }

    private void accounts()
    {
        when(google.status()).thenReturn(new GoogleStatus(new GoogleStatus.Connector(GoogleStatus.ConnectorState.READY, 0, Optional.empty()), ImmutableList.of(
                new GoogleAccount("p1", "a1", "you@example.net", "You", GoogleAccount.State.READY, Optional.empty()),
                new GoogleAccount("p2", "a2", "you@example.com", "You", GoogleAccount.State.EXPIRED, Optional.empty())), Optional.empty()));
        when(calendars.calendars("p1")).thenReturn(ImmutableList.of(new GoogleCalendar("you@example.net", "Calendar", true), new GoogleCalendar("team", "Team on-call", false),
                new GoogleCalendar("train", "Release train", false)));
    }
}
