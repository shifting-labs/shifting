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
package io.github.shiftinglabs.shifting.app.assistant;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.codej.Tool;
import io.github.shiftinglabs.shifting.app.calendar.CalendarMeetings;
import io.github.shiftinglabs.shifting.app.calendar.ReminderService;
import io.github.shiftinglabs.shifting.core.domain.AssistantCalendarOffer;
import io.github.shiftinglabs.shifting.core.domain.AssistantItem;
import io.github.shiftinglabs.shifting.core.domain.AssistantReceipt;
import io.github.shiftinglabs.shifting.core.domain.Reminder;
import io.github.shiftinglabs.shifting.integration.google.GoogleAccount;
import io.github.shiftinglabs.shifting.integration.google.GoogleAttendee;
import io.github.shiftinglabs.shifting.integration.google.GoogleCalendar;
import io.github.shiftinglabs.shifting.integration.google.GoogleCalendars;
import io.github.shiftinglabs.shifting.integration.google.GoogleEvent;
import io.github.shiftinglabs.shifting.integration.google.GoogleEventDetail;
import io.github.shiftinglabs.shifting.integration.google.GoogleEventDraft;
import io.github.shiftinglabs.shifting.integration.google.GoogleMailAddress;
import io.github.shiftinglabs.shifting.integration.google.GoogleMailPage;
import io.github.shiftinglabs.shifting.integration.google.GoogleMailSummary;
import io.github.shiftinglabs.shifting.integration.google.GoogleMailbox;
import io.github.shiftinglabs.shifting.integration.google.GoogleOutgoingMail;
import io.github.shiftinglabs.shifting.integration.google.GoogleReply;
import io.github.shiftinglabs.shifting.integration.google.UnconfirmedMailException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class TestAssistantCalendar
{
    private static final Instant NOW = Instant.parse("2026-12-10T02:00:00Z");
    private static final String C1 = "c1";
    private static final GoogleCalendar PRIMARY = new GoogleCalendar("you@example.net", "Calendar", true);
    private static final GoogleCalendar TEAM = new GoogleCalendar("team@example.net", "Team on-call", false);

    private final CalendarMeetings meetings = mock(CalendarMeetings.class);
    private final GoogleCalendars calendars = mock(GoogleCalendars.class);
    private final GoogleMailbox mailbox = mock(GoogleMailbox.class);
    private final ReminderService reminders = mock(ReminderService.class);
    private final ObjectMapper mapper = new ObjectMapper();
    private final List<AssistantItem> added = new ArrayList<>();
    private final AssistantItem message = AssistantItem.user(C1, NOW, "arrange a meeting with Dana", ImmutableList.of(), Optional.of("calendar:week:2026-12-10"), "k1");
    private AssistantCalendar calendar;
    private Tool tool;

    @BeforeEach
    void setUp()
    {
        when(meetings.places()).thenReturn(ImmutableList.of(new CalendarMeetings.Place("p1", "you@example.net", ImmutableList.of(PRIMARY, TEAM))));
        when(meetings.meetings(any(), any(), eq(false))).thenReturn(new CalendarMeetings.Meetings(ImmutableList.of(
                meeting("standup", "Standup", "2026-12-10T10:00:00+08:00", "2026-12-10T10:30:00+08:00", false),
                meeting("pitch", "Vendor pitch", "2026-12-10T16:00:00+08:00", "2026-12-10T17:00:00+08:00", true)), ImmutableList.of()));
        // Dana's calendar is shared with the user; Robin's isn't.
        when(calendars.events(eq("p1"), eq("dana@example.net"), any(), any())).thenReturn(ImmutableList.of(
                new GoogleEvent("d1", "dana@example.net", "Dentist", "2026-12-10T15:00:00+08:00", "2026-12-10T16:00:00+08:00", false, Optional.empty(), true)));
        when(calendars.events(eq("p1"), eq("robin@example.net"), any(), any())).thenThrow(new IllegalStateException("Not found"));
        calendar = new AssistantCalendar(meetings, calendars, mailbox, reminders, mapper, Clock.fixed(NOW, ZoneOffset.UTC));
        tool = calendar.tool(AssistantCalendar.Mode.FULL, message, added::add);
    }

    @Test
    void onlyExplicitCalendarRequestsUseCalendarHistory()
    {
        assertThat(AssistantCalendar.asked(ImmutableList.of(message))).isTrue();
        assertThat(AssistantCalendar.asked(ImmutableList.of(AssistantItem.user(C1, NOW, "@Calendar what's on Friday?", ImmutableList.of(), Optional.empty(), "k")))).isTrue();
        assertThat(AssistantCalendar.asked(ImmutableList.of(AssistantItem.user(C1, NOW, "what's on my calendar?", ImmutableList.of(), Optional.of("pr:o/r#1"), "k")))).isFalse();
    }

    @Test
    void aMeetingQuestionAllowsOnlyEventListsUntilTheUserExplicitlyAsksForCalendar()
            throws Exception
    {
        for (String question : ImmutableList.of("Do I have meeting today", "ANY MEETINGS TODAY?", "When's my next meeting?", "What's on my calendar?",
                "Show me my meetings tomorrow", "Am I free at 3?", "What's my schedule this week?")) {
            AssistantItem ask = AssistantItem.user(C1, NOW, question, ImmutableList.of(), Optional.of("pr:o/r#1"), "k");
            assertThat(AssistantCalendar.Mode.NONE.including(ask)).as(question).isEqualTo(AssistantCalendar.Mode.MEETINGS);
        }
        AssistantItem ask = AssistantItem.user(C1, NOW, "Do I have meetings today?", ImmutableList.of(), Optional.empty(), "k");
        tool = calendar.tool(AssistantCalendar.Mode.MEETINGS, ask, added::add);
        assertThat(tool.inputSchema()).doesNotContain("people", "offer_", "remind", "availability", "summary");
        assertThat(call("{\"op\":\"events\",\"first\":\"2026-12-10\",\"last\":\"2026-12-10\"}").path("events")).hasSize(2);
        for (String op : ImmutableList.of("event", "people", "availability", "offer_event", "offer_change", "offer_mail", "remind", "summary")) {
            assertThat(call("{\"op\":\"" + op + "\"}").path("message").asText()).isEqualTo("op must be one of events");
        }
        assertThat(added).isEmpty();
        verifyNoInteractions(mailbox, calendars, reminders);
        assertThat(AssistantCalendar.Mode.MEETINGS.including(message)).isEqualTo(AssistantCalendar.Mode.FULL);
    }

    @Test
    void unrelatedWorkRepliesAndExplicitTaskRequestsDoNotEnableCalendar()
    {
        for (String words : ImmutableList.of("Fix meeting reminders", "What needs my attention today?", "How does the calendar widget work?", "Start a task on meeting notes",
                "What is a stand-up meeting?", "Can you fix the meeting scheduler?", "What does the meeting function do?")) {
            assertThat(AssistantCalendar.Mode.NONE.including(AssistantItem.user(C1, NOW, words, ImmutableList.of(), Optional.empty(), "k")))
                    .as(words).isEqualTo(AssistantCalendar.Mode.NONE);
        }
        String words = "Show me my meetings";
        assertThat(AssistantCalendar.Mode.NONE.including(AssistantItem.reply(C1, NOW, words, ImmutableMap.of()))).isEqualTo(AssistantCalendar.Mode.NONE);
        for (AssistantItem.Intent intent : ImmutableList.of(AssistantItem.Intent.TASK, AssistantItem.Intent.THIS_TASK, AssistantItem.Intent.BRIEF)) {
            AssistantItem request = AssistantItem.user(C1, NOW, words, ImmutableList.of(), Optional.empty(), "k", Optional.empty(), Optional.of(intent));
            assertThat(AssistantCalendar.Mode.NONE.including(request)).isEqualTo(AssistantCalendar.Mode.NONE);
        }
    }

    @Test
    void distinguishesAnEmptyDayFromMissingHiddenOrUnreadCalendars()
            throws Exception
    {
        String request = "{\"op\":\"events\",\"first\":\"2026-12-10\",\"last\":\"2026-12-10\"}";
        when(meetings.meetings(any(), any(), eq(false))).thenReturn(new CalendarMeetings.Meetings(ImmutableList.of(), ImmutableList.of()));
        when(meetings.sources()).thenReturn(new CalendarMeetings.Sources(true, true, ImmutableList.of()));
        assertThat(call(request).path("message").asText()).contains("Google Workspace");
        for (boolean shown : ImmutableList.of(false, true)) {
            CalendarMeetings.Calendar source = new CalendarMeetings.Calendar("a1|primary", "primary", "Calendar", true, "blue", shown);
            CalendarMeetings.Account account = new CalendarMeetings.Account("a1", "you@example.net", GoogleAccount.State.READY, Optional.empty(), ImmutableList.of(source));
            when(meetings.sources()).thenReturn(new CalendarMeetings.Sources(true, true, ImmutableList.of(account)));
            if (shown) {
                assertThat(call(request).toString()).isEqualTo("{\"events\":[],\"unread\":[]}");
            }
            else {
                assertThat(call(request).path("message").asText()).contains("Select a calendar");
            }
        }
        CalendarMeetings.Problem problem = new CalendarMeetings.Problem("you@example.net", Optional.empty(), "Reconnect in Settings");
        when(meetings.meetings(any(), any(), eq(false))).thenReturn(new CalendarMeetings.Meetings(ImmutableList.of(), ImmutableList.of(problem)));
        assertThat(call(request).path("unread").get(0).asText()).contains("Reconnect in Settings");
    }

    @Test
    void readsTheShownCalendarsAndWhenGuestsAreBusyOnlyWhereTheirCalendarIsShared()
            throws Exception
    {
        JsonNode events = call("{\"op\":\"events\",\"first\":\"2026-12-10\",\"last\":\"2026-12-11\",\"query\":\"stand\"}");
        assertThat(events.path("events")).hasSize(1);
        assertThat(events.path("events").get(0).path("id").asText()).isEqualTo("p1|you@example.net|standup");
        assertThat(events.path("events").get(0).path("calendar").asText()).isEqualTo("Calendar");
        assertThat(call("{\"op\":\"events\",\"first\":\"2026-12-10\",\"last\":\"2026-12-31\"}").path("message").asText()).isEqualTo("Choose up to 14 days, from before to");

        JsonNode free = call("{\"op\":\"availability\",\"emails\":[\"dana@example.net\",\"robin@example.net\"],\"start\":\"2026-12-10T09:00:00+08:00\","
                + "\"end\":\"2026-12-10T18:00:00+08:00\"}");
        assertThat(OffsetDateTime.parse(free.path("guests").path("dana@example.net").get(0).path("start").asText()).toInstant()).isEqualTo(Instant.parse("2026-12-10T07:00:00Z"));
        assertThat(free.path("guests").path("robin@example.net").asText()).isEqualTo("unknown");
        // The user's own busy times leave out what they declined.
        assertThat(free.path("you")).hasSize(1);
    }

    @Test
    void offersAnEventWithEachGuestsFreeTimeAndAtMostThreeOffersAReply()
            throws Exception
    {
        String offer = "{\"op\":\"offer_event\",\"title\":\"Retry backoff on timeouts\",\"times\":[{\"start\":\"2026-12-10T15:30:00+08:00\",\"end\":\"2026-12-10T16:00:00+08:00\"},"
                + "{\"start\":\"2026-12-10T10:30:00+08:00\",\"end\":\"2026-12-10T11:00:00+08:00\"}],\"guests\":[{\"email\":\"dana@example.net\",\"name\":\"Dana Reyes\"},"
                + "{\"email\":\"robin@example.net\"}],\"meet\":true,\"remind_before\":10,\"about\":\"acme/warehouse#412\",\"calendar\":\"Team on-call\"}";
        assertThat(call(offer).path("outcome").asText()).isEqualTo("done");

        AssistantCalendarOffer offered = added.getFirst().calendar().orElseThrow();
        assertThat(offered.kind()).isEqualTo(AssistantCalendarOffer.Kind.EVENT);
        assertThat(offered.calendarId()).contains("team@example.net");
        // Soonest first; Dana is free at 10:30 and busy at 15:30, and Robin's calendar can't be read.
        assertThat(offered.times()).extracting(AssistantCalendarOffer.Time::start).containsExactly(Instant.parse("2026-12-10T02:30:00Z"), Instant.parse("2026-12-10T07:30:00Z"));
        assertThat(offered.guests().getFirst().free()).contains(ImmutableList.of(true, false));
        // The card shows where the invitation goes, not what the agent calls that person.
        assertThat(offered.guests()).extracting(AssistantCalendarOffer.Guest::name).containsOnly("");
        assertThat(offered.guests().getLast().free()).isEmpty();
        assertThat(offered.meet()).isTrue();
        assertThat(offered.remindMinutes()).contains(10);

        call(offer);
        call(offer);
        assertThat(call(offer).path("message").asText()).isEqualTo("Offer at most 3 things in one reply");
        assertThat(mapper.readTree(calendar.tool(AssistantCalendar.Mode.FULL, message, added::add).call(offer.replace("2026-12-10T15:30:00+08:00", "2026-12-09T15:30:00+08:00")))
                .path("message").asText()).isEqualTo("Offer times from now on");
    }

    @Test
    void offersANewTimeOnlyForTheUsersOwnEventWithAnEmailToItsGuests()
            throws Exception
    {
        when(calendars.event("p1", "you@example.net", "review")).thenReturn(detail("review", true));
        when(calendars.event("p1", "you@example.net", "theirs")).thenReturn(detail("theirs", false));

        assertThat(call("{\"op\":\"offer_change\",\"id\":\"p1|you@example.net|theirs\",\"start\":\"2026-12-10T16:00:00+08:00\",\"end\":\"2026-12-10T17:00:00+08:00\"}")
                .path("message").asText()).isEqualTo("That event is someone else's; only its organizer can move it");
        call("{\"op\":\"offer_change\",\"id\":\"p1|you@example.net|review\",\"start\":\"2026-12-10T16:00:00+08:00\",\"end\":\"2026-12-10T17:00:00+08:00\","
                + "\"subject\":\"Design review moves to 4 pm\",\"body\":\"I have to step out.\"}");

        AssistantCalendarOffer moved = added.getFirst().calendar().orElseThrow();
        assertThat(moved.kind()).isEqualTo(AssistantCalendarOffer.Kind.MOVE);
        assertThat(moved.was()).contains(new AssistantCalendarOffer.Time(Instant.parse("2026-12-10T06:00:00Z"), Instant.parse("2026-12-10T07:00:00Z")));
        // The user isn't their own guest; Dana is free at the new time.
        assertThat(moved.guests()).extracting(AssistantCalendarOffer.Guest::email).containsExactly("dana@example.net");
        assertThat(moved.guests().getFirst().free()).contains(ImmutableList.of(true));
        assertThat(moved.mail().orElseThrow().to()).containsExactly("dana@example.net");
    }

    @Test
    void setsAReminderAtOnceAndOpensASummary()
            throws Exception
    {
        when(reminders.create(any())).thenAnswer(invocation -> {
            ReminderService.Draft draft = invocation.getArgument(0);
            return new Reminder("r1", draft.title(), draft.note(), draft.link(), draft.at(), draft.alarmMinutes(), draft.repeat(), true, true, Optional.empty(), Optional.empty());
        });
        assertThat(call("{\"op\":\"remind\",\"title\":\"Cut release notes\",\"at\":\"2026-12-10T17:00:00+08:00\",\"alarm\":10}").path("outcome").asText()).isEqualTo("done");
        AssistantItem receipt = added.getFirst();
        assertThat(receipt.key()).contains(AssistantCalendar.REMINDER + "r1");
        assertThat(receipt.receipt().orElseThrow().operation()).isEqualTo(AssistantReceipt.Operation.REMIND);
        assertThat(call("{\"op\":\"remind\",\"title\":\"Too late\",\"at\":\"2026-12-09T17:00:00+08:00\"}").path("message").asText()).isEqualTo("A reminder rings from now on");

        call("{\"op\":\"summary\",\"span\":\"week\",\"start\":\"2026-12-10\"}");
        assertThat(added.getLast().receipt().orElseThrow().page()).contains("calendar/summary/week/2026-12-07");
    }

    @Test
    void sendsAnInviteAtTheChosenTimeAndAMoveBeforeItsEmail()
    {
        AssistantCalendarOffer invite = new AssistantCalendarOffer(AssistantCalendarOffer.Kind.EVENT, "p1", "you@example.net", Optional.of("you@example.net"),
                Optional.of("Calendar"), Optional.empty(), "Retry backoff", ImmutableList.of(time("02:30", "03:00"), time("07:00", "07:30")), Optional.empty(),
                ImmutableList.of(new AssistantCalendarOffer.Guest("Dana", "dana@example.net", Optional.empty())), "Walk through the timeout path", true, Optional.of(10),
                Optional.of("acme/warehouse#412"), Optional.empty());
        AssistantCalendar.Sent sent = calendar.send(invite, new AssistantCalendar.Answer(true, 1, true, Optional.empty(), Optional.empty(), false));
        ArgumentCaptor<GoogleEventDraft> draft = ArgumentCaptor.forClass(GoogleEventDraft.class);
        verify(calendars).create(eq("p1"), draft.capture());
        assertThat(draft.getValue().start()).isEqualTo("2026-12-10T07:00:00Z");
        assertThat(draft.getValue().meet()).isTrue();
        assertThat(draft.getValue().attendees()).containsExactly("dana@example.net");
        verify(reminders).create(any());
        assertThat(sent.text()).matches("Invite sent · Retry backoff · [A-Z][a-z]{2}, Dec \\d{1,2}, \\d{2}:\\d{2} · reminder set");

        AssistantCalendarOffer move = new AssistantCalendarOffer(AssistantCalendarOffer.Kind.MOVE, "p1", "you@example.net", Optional.of("you@example.net"), Optional.of("Calendar"),
                Optional.of("review"), "Design review", ImmutableList.of(time("08:00", "09:00")), Optional.of(time("06:00", "07:00")), ImmutableList.of(), "", false,
                Optional.empty(), Optional.empty(), Optional.of(new AssistantCalendarOffer.Mail(ImmutableList.of("dana@example.net"), "Moves to 4 pm", "Sorry.")));
        sent = calendar.send(move, new AssistantCalendar.Answer(true, 0, false, Optional.of("Design review moves to 4 pm"), Optional.empty(), false));
        verify(calendars).move("p1", "you@example.net", "review", Instant.parse("2026-12-10T08:00:00Z"), Instant.parse("2026-12-10T09:00:00Z"));
        ArgumentCaptor<GoogleOutgoingMail> mail = ArgumentCaptor.forClass(GoogleOutgoingMail.class);
        verify(mailbox).send(eq("p1"), mail.capture());
        assertThat(mail.getValue().subject()).isEqualTo("Design review moves to 4 pm");
        assertThat(mail.getValue().body()).isEqualTo("Sorry.");
        assertThat(sent.outcome()).isEqualTo(AssistantReceipt.Outcome.DONE);

        // The event moved, so the receipt says so, and that the email didn't go.
        doThrow(new IllegalStateException("Gmail refused it")).when(mailbox).send(anyString(), any());
        sent = calendar.send(move, new AssistantCalendar.Answer(true, 0, false, Optional.empty(), Optional.empty(), false));
        assertThat(sent.outcome()).isEqualTo(AssistantReceipt.Outcome.FAILED);
        assertThat(sent.text()).contains("Moved Design review").endsWith("but the email didn't go: Gmail refused it");
        doThrow(new UnconfirmedMailException()).when(mailbox).send(anyString(), any());
        assertThat(calendar.send(move, new AssistantCalendar.Answer(true, 0, false, Optional.empty(), Optional.empty(), false)).text())
                .contains("but the email may not have gone: Sending could not be confirmed.");

        // A move Google refuses sends no email.
        doThrow(new IllegalStateException("Forbidden")).when(calendars).move(anyString(), anyString(), anyString(), any(), any());
        assertThatThrownBy(() -> calendar.send(move, new AssistantCalendar.Answer(true, 0, false, Optional.empty(), Optional.empty(), false))).hasMessage("Forbidden");
        verify(mailbox, times(3)).send(anyString(), any());
        verify(reminders, never()).delete(anyString());
    }

    @Test
    void findsAnAddressByNameInTheUsersMail()
            throws Exception
    {
        when(mailbox.search("p1", "from:\"Dana\"", "")).thenReturn(new GoogleMailPage(ImmutableList.of(
                new GoogleMailSummary("m1", "t1", new GoogleMailAddress("Dana Reyes", "dana@example.net"), "Retries", "", Optional.empty(), false, false, false),
                new GoogleMailSummary("m2", "t2", new GoogleMailAddress("Dana Reyes", "DANA@example.net"), "Re: Retries", "", Optional.empty(), false, false, false)),
                Optional.empty()));
        JsonNode people = call("{\"op\":\"people\",\"name\":\"Dana\"}");
        assertThat(people.path("people")).hasSize(1);
        assertThat(people.path("people").get(0).path("email").asText()).isEqualTo("dana@example.net");
    }

    private JsonNode call(String arguments)
            throws Exception
    {
        return mapper.readTree(tool.call(arguments));
    }

    private static AssistantCalendarOffer.Time time(String start, String end)
    {
        return new AssistantCalendarOffer.Time(Instant.parse("2026-12-10T" + start + ":00Z"), Instant.parse("2026-12-10T" + end + ":00Z"));
    }

    private static CalendarMeetings.Meeting meeting(String id, String title, String start, String end, boolean declined)
    {
        return new CalendarMeetings.Meeting("a1|you@example.net", "blue", "p1", "you@example.net", id, title, start, end, false, declined, false, true);
    }

    private static GoogleEventDetail detail(String id, boolean editable)
    {
        GoogleEvent event = new GoogleEvent(id, "you@example.net", "Design review", "2026-12-10T14:00:00+08:00", "2026-12-10T15:00:00+08:00", false, Optional.empty(), editable);
        return new GoogleEventDetail(event, "Room 4B", Optional.empty(), new GoogleMailAddress("You", "you@example.net"), ImmutableList.of(
                new GoogleAttendee("You", "you@example.net", GoogleReply.ACCEPTED, true, false, true),
                new GoogleAttendee("Dana Reyes", "dana@example.net", GoogleReply.ACCEPTED, false, false, false)), "", editable, Optional.empty());
    }
}
