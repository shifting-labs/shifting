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
package io.github.shiftinglabs.shifting.integration.google.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.core.store.AppSettingsStore;
import io.github.shiftinglabs.shifting.integration.google.GoogleAccountsListener;
import io.github.shiftinglabs.shifting.integration.google.GoogleCalendar;
import io.github.shiftinglabs.shifting.integration.google.GoogleEvent;
import io.github.shiftinglabs.shifting.integration.google.GoogleEventDetail;
import io.github.shiftinglabs.shifting.integration.google.GoogleEventDraft;
import io.github.shiftinglabs.shifting.integration.google.GoogleReply;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TestDefaultGoogleCalendars
{
    private static final Instant MONDAY = Instant.parse("2026-12-07T00:00:00Z");
    private final ObjectMapper mapper = new ObjectMapper();
    private final WorkspaceConnector connector = mock(WorkspaceConnector.class);
    private final WorkspaceConnector.Session session = mock(WorkspaceConnector.Session.class);
    private final AppSettingsStore settings = mock(AppSettingsStore.class);
    private final DefaultGoogleWorkspace accounts = new DefaultGoogleWorkspace(connector, settings, mapper, GoogleAccountsListener.NONE);
    private final DefaultGoogleCalendars calendars = new DefaultGoogleCalendars(accounts);
    private String profile;

    @BeforeEach
    void setup()
            throws Exception
    {
        when(settings.get(anyString())).thenReturn(Optional.empty());
        when(connector.installed()).thenReturn(true);
        when(connector.open(anyString(), any(Boolean.class), any(Runnable.class))).thenReturn(session);
        when(session.alive()).thenReturn(true);
        when(session.call(eq("people_getMe"), anyMap())).thenReturn(json("{\"resourceName\":\"people/one\",\"emailAddresses\":[{\"value\":\"jamie@example.com\"}]}"));
        accounts.addAccount();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (accounts.status().accounts().isEmpty() && System.nanoTime() < deadline) {
            Thread.sleep(10);
        }
        profile = accounts.status().accounts().getFirst().profile();
    }

    @AfterEach
    void cleanup()
    {
        accounts.close();
    }

    @Test
    void marksTheAccountsOwnCalendar()
            throws Exception
    {
        when(session.call(eq("calendar_list"), anyMap())).thenReturn(json("""
                [{"id":"jamie@example.com","summary":"Jamie Lee"},{"id":"team@group.calendar.google.com","summary":"Team owner/repo"},{"id":"x@group.calendar.google.com"}]"""));
        assertThat(calendars.calendars(profile)).extracting(GoogleCalendar::name, GoogleCalendar::primary)
                .containsExactly(tuple("Jamie Lee", true), tuple("Team owner/repo", false), tuple("x@group.calendar.google.com", false));
    }

    @Test
    void readsEventsWithMyAnswerAndLeavesCancelledOnesOut()
            throws Exception
    {
        when(session.call(eq("calendar_listEvents"), anyMap())).thenReturn(json("""
                [{"id":"e1","summary":"Design review","start":{"dateTime":"2026-12-10T14:00:00+08:00"},"end":{"dateTime":"2026-12-10T14:45:00+08:00"},
                  "attendees":[{"email":"casey@example.com","organizer":true,"responseStatus":"accepted"},{"email":"jamie@example.com","self":true,"responseStatus":"needsAction"}]},
                 {"id":"e2","summary":"Release week","start":{"date":"2026-12-07"},"end":{"date":"2026-12-12"}},
                 {"id":"e3","summary":"Moved","status":"cancelled","start":{"date":"2026-12-08"},"end":{"date":"2026-12-09"}},
                 {"id":"e4","summary":"Go/no-go","start":{"dateTime":"2026-12-10T10:00:00+08:00"},"end":{"dateTime":"2026-12-10T10:30:00+08:00"},
                  "attendees":[{"email":"jamie@example.com","self":true,"organizer":true,"responseStatus":"accepted"},
                   {"email":"riley@example.com","responseStatus":"accepted"}]}]"""));
        List<GoogleEvent> events = calendars.events(profile, "primary", MONDAY, MONDAY.plusSeconds(7 * 86400));
        assertThat(events).extracting(GoogleEvent::id).containsExactly("e1", "e2", "e4");
        assertThat(events.get(0).myReply()).contains(GoogleReply.NEEDS_ACTION);
        assertThat(events.get(0).mine()).isFalse();
        assertThat(events.get(1).allDay()).isTrue();
        assertThat(events.get(1).mine()).isTrue();
        assertThat(events.get(2).mine()).isTrue();
        assertThatThrownBy(() -> calendars.events(profile, "primary", MONDAY, MONDAY.plusSeconds(60L * 86400))).hasMessage("Choose a range of up to six weeks.");
    }

    @Test
    void readsAnEventsPlaceCallGuestsAndWhetherICanChangeIt()
            throws Exception
    {
        when(session.call(eq("calendar_getEvent"), anyMap())).thenReturn(json("""
                {"id":"e1","summary":"Design review","location":"Room 4B","hangoutLink":"https://meet.google.com/abc-defg-hij","htmlLink":"https://www.google.com/calendar/event?eid=x",
                 "organizer":{"email":"casey@example.com","displayName":"Casey Nguyen"},"description":"Mockups",
                 "start":{"dateTime":"2026-12-10T14:00:00+08:00"},"end":{"dateTime":"2026-12-10T14:45:00+08:00"},
                 "attendees":[{"email":"casey@example.com","displayName":"Casey Nguyen","organizer":true,"responseStatus":"accepted"},
                  {"email":"room-4b@resource.calendar.google.com","resource":true,"responseStatus":"accepted"},
                  {"email":"jamie@example.com","self":true,"responseStatus":"needsAction"},{"email":"sam@example.com","optional":true,"responseStatus":"declined"}]}"""));
        GoogleEventDetail detail = calendars.event(profile, "primary", "e1");
        assertThat(detail.place()).isEqualTo("Room 4B");
        assertThat(detail.video()).contains("https://meet.google.com/abc-defg-hij");
        assertThat(detail.organizer().name()).isEqualTo("Casey Nguyen");
        assertThat(detail.attendees()).extracting(guest -> guest.email() + " " + guest.reply())
                .containsExactly("casey@example.com ACCEPTED", "jamie@example.com NEEDS_ACTION", "sam@example.com DECLINED");
        assertThat(detail.editable()).isFalse();
        assertThat(detail.link()).isPresent();
    }

    @Test
    void createsInvitesGuestsAndChangesWithoutEmails()
            throws Exception
    {
        when(session.call(eq("calendar_createEvent"), anyMap())).thenReturn(json("{\"id\":\"new\"}"));
        when(session.call(eq("calendar_updateEvent"), anyMap())).thenReturn(json("{\"id\":\"new\"}"));
        GoogleEventDraft draft = new GoogleEventDraft("primary", " Design review ", "2026-12-10T06:00:00.000Z", "2026-12-10T06:45:00.000Z", false,
                ImmutableList.of("riley@example.com"), "Walk through");
        calendars.create(profile, draft);
        verify(session).call(eq("calendar_createEvent"), argThat(args -> "Design review".equals(args.get("summary")) && "all".equals(args.get("sendUpdates"))
                && Map.of("dateTime", "2026-12-10T06:00:00.000Z").equals(args.get("start"))));
        when(session.call(eq("calendar_getEvent"), anyMap())).thenReturn(json("""
                {"id":"new","attendees":[{"email":"you@example.com","self":true,"organizer":true,"responseStatus":"accepted"},
                 {"email":"Riley@example.com","responseStatus":"accepted"},{"email":"room-4b@resource.calendar.google.com","resource":true}]}"""));
        // The same guests leave the list alone, so their answers and the room stay.
        calendars.update(profile, "new", draft);
        verify(session).call(eq("calendar_updateEvent"), argThat(args -> "new".equals(args.get("eventId")) && !args.containsKey("sendUpdates")
                && !args.containsKey("attendees") && "Design review".equals(args.get("summary"))));
        // A new guest sends the list, with the room and the user still on it.
        calendars.update(profile, "new", new GoogleEventDraft("primary", "Design review", "2026-12-10T06:00:00.000Z", "2026-12-10T06:45:00.000Z", false,
                ImmutableList.of("riley@example.com", "sam@example.com"), "Walk through"));
        verify(session).call(eq("calendar_updateEvent"), argThat(args -> ImmutableList.of("riley@example.com", "sam@example.com", "you@example.com",
                "room-4b@resource.calendar.google.com").equals(args.get("attendees"))));
        calendars.create(profile, new GoogleEventDraft("primary", "Focus", "2026-12-11", "2026-12-12", true, ImmutableList.of(), ""));
        verify(session).call(eq("calendar_createEvent"), argThat(args -> ImmutableMap.of("date", "2026-12-11").equals(args.get("start")) && "none".equals(args.get("sendUpdates"))
                && !args.containsKey("addGoogleMeet")));
        calendars.create(profile, new GoogleEventDraft("primary", "Retry backoff", "2026-12-10T02:30:00Z", "2026-12-10T03:00:00Z", false, ImmutableList.of(), "", true));
        verify(session).call(eq("calendar_createEvent"), argThat(args -> "Retry backoff".equals(args.get("summary")) && Boolean.TRUE.equals(args.get("addGoogleMeet"))));
    }

    @Test
    void movesAnEventWithItsTimesAlone()
            throws Exception
    {
        when(session.call(eq("calendar_updateEvent"), anyMap())).thenReturn(json("{\"id\":\"e1\"}"));
        calendars.move(profile, "primary", "e1", Instant.parse("2026-12-10T08:00:00Z"), Instant.parse("2026-12-10T09:00:00Z"));
        verify(session).call(eq("calendar_updateEvent"), argThat(args -> args.keySet().equals(ImmutableSet.of("calendarId", "eventId", "start", "end"))
                && ImmutableMap.of("dateTime", "2026-12-10T08:00:00Z").equals(args.get("start"))));
        assertThatThrownBy(() -> calendars.move(profile, "primary", "e1", Instant.parse("2026-12-10T09:00:00Z"), Instant.parse("2026-12-10T08:00:00Z")))
                .hasMessage("End the event after it starts.");
    }

    @Test
    void refusesEventsThatCannotBeSaved()
    {
        assertThatThrownBy(() -> calendars.create(profile, new GoogleEventDraft("primary", " ", "2026-12-10T06:00:00Z", "2026-12-10T07:00:00Z", false, ImmutableList.of(), "")))
                .hasMessage("Give the event a title.");
        assertThatThrownBy(() -> calendars.create(profile, new GoogleEventDraft("primary", "Sync", "2026-12-10T07:00:00Z", "2026-12-10T06:00:00Z", false, ImmutableList.of(), "")))
                .hasMessage("End the event after it starts.");
        assertThatThrownBy(() -> calendars.create(profile, new GoogleEventDraft("primary", "Sync", "2026-12-10T06:00:00Z", "2026-12-10T07:00:00Z", false,
                ImmutableList.of("riley"), ""))).hasMessage("riley is not an email address.");
        assertThatThrownBy(() -> calendars.respond(profile, "primary", "e1", GoogleReply.NEEDS_ACTION)).hasMessage("Answer Yes, No or Maybe.");
        assertThatThrownBy(() -> calendars.delete(profile, "primary", "../e1")).hasMessage("Unknown event.");
    }

    @Test
    void answersAndDeletesOnlyTheNamedEvent()
            throws Exception
    {
        when(session.call(eq("calendar_respondToEvent"), anyMap())).thenReturn(json("{}"));
        when(session.call(eq("calendar_deleteEvent"), anyMap())).thenReturn(json("{}"));
        calendars.respond(profile, "primary", "e1", GoogleReply.TENTATIVE);
        verify(session).call(eq("calendar_respondToEvent"), argThat(args -> "tentative".equals(args.get("responseStatus")) && "e1".equals(args.get("eventId"))));
        calendars.delete(profile, "primary", "e2");
        verify(session).call(eq("calendar_deleteEvent"), argThat(args -> "e2".equals(args.get("eventId")) && "primary".equals(args.get("calendarId"))));
    }

    private JsonNode json(String value)
            throws Exception
    {
        return mapper.readTree(value);
    }
}
