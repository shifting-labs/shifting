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
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.shifting.integration.google.GoogleAttendee;
import io.github.shiftinglabs.shifting.integration.google.GoogleBusyTime;
import io.github.shiftinglabs.shifting.integration.google.GoogleCalendar;
import io.github.shiftinglabs.shifting.integration.google.GoogleCalendars;
import io.github.shiftinglabs.shifting.integration.google.GoogleEvent;
import io.github.shiftinglabs.shifting.integration.google.GoogleEventDetail;
import io.github.shiftinglabs.shifting.integration.google.GoogleEventDraft;
import io.github.shiftinglabs.shifting.integration.google.GoogleMailAddress;
import io.github.shiftinglabs.shifting.integration.google.GoogleReply;

import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.base.Preconditions.checkState;
import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static java.util.Objects.requireNonNull;

public class DefaultGoogleCalendars
        implements GoogleCalendars
{
    private static final Pattern CALENDAR = Pattern.compile("[^\\p{Cntrl}\\s]{1,1000}");
    private static final Pattern EVENT = Pattern.compile("[A-Za-z0-9_-]{1,1024}");
    private static final Pattern EMAIL = Pattern.compile("[^\\s@<>(),;:\"]+@[^\\s@<>(),;:\"]+\\.[^\\s@<>(),;:\"]+");
    private final DefaultGoogleWorkspace accounts;

    public DefaultGoogleCalendars(DefaultGoogleWorkspace accounts)
    {
        this.accounts = requireNonNull(accounts, "accounts is null");
    }

    @Override
    public List<GoogleCalendar> calendars(String profile)
    {
        String email = accounts.require(profile).email();
        return accounts.withAccount(profile, session -> {
            JsonNode calendars = session.call("calendar_list", ImmutableMap.of());
            checkState(calendars.isArray(), "Unexpected calendar list.");
            ImmutableList.Builder<GoogleCalendar> list = ImmutableList.builder();
            for (JsonNode calendar : calendars) {
                String id = GoogleData.required(calendar, "id");
                list.add(new GoogleCalendar(id, GoogleData.text(calendar, "summary").isBlank() ? id : GoogleData.text(calendar, "summary"), id.equalsIgnoreCase(email)));
            }
            return list.build();
        });
    }

    @Override
    public List<GoogleEvent> events(String profile, String calendarId, Instant from, Instant to)
    {
        checkCalendar(calendarId);
        checkArgument(to.isAfter(from) && !to.isAfter(from.plus(42, ChronoUnit.DAYS)), "Choose a range of up to six weeks.");
        return accounts.withAccount(profile, session -> {
            JsonNode result = session.call("calendar_listEvents", ImmutableMap.of("calendarId", calendarId, "timeMin", from.toString(), "timeMax", to.toString()));
            checkState(result.isArray(), "Unexpected calendar response.");
            ImmutableList.Builder<GoogleEvent> events = ImmutableList.builder();
            for (JsonNode event : result) {
                if (!"cancelled".equals(event.path("status").asText())) {
                    events.add(event(calendarId, event));
                }
            }
            return events.build();
        });
    }

    @Override
    public GoogleEventDetail event(String profile, String calendarId, String eventId)
    {
        checkCalendar(calendarId);
        checkEvent(eventId);
        return accounts.withAccount(profile, session -> {
            JsonNode event = session.call("calendar_getEvent", ImmutableMap.of("eventId", eventId, "calendarId", calendarId));
            checkState(eventId.equals(GoogleData.required(event, "id")), "Google Calendar returned a different event.");
            JsonNode organizer = event.path("organizer");
            ImmutableList.Builder<GoogleAttendee> attendees = ImmutableList.builder();
            for (JsonNode attendee : event.path("attendees")) {
                // Rooms are on the guest list as resources; the place line names them.
                if (!attendee.path("resource").asBoolean(false)) {
                    attendees.add(new GoogleAttendee(GoogleData.text(attendee, "displayName"), GoogleData.text(attendee, "email"),
                            reply(GoogleData.text(attendee, "responseStatus")), attendee.path("organizer").asBoolean(false),
                            attendee.path("optional").asBoolean(false), attendee.path("self").asBoolean(false)));
                }
            }
            boolean editable = organizer.path("self").asBoolean(false) || event.path("creator").path("self").asBoolean(false)
                    || event.path("guestsCanModify").asBoolean(false);
            String link = GoogleData.text(event, "htmlLink");
            return new GoogleEventDetail(event(calendarId, event), GoogleData.text(event, "location"), video(event),
                    new GoogleMailAddress(GoogleData.text(organizer, "displayName"), GoogleData.text(organizer, "email")), attendees.build(),
                    GoogleData.text(event, "description"), editable, link.startsWith("https://") ? Optional.of(link) : Optional.empty());
        });
    }

    @Override
    public void create(String profile, GoogleEventDraft draft)
    {
        Map<String, Object> fields = fields(draft);
        ImmutableMap.Builder<String, Object> call = ImmutableMap.<String, Object>builder().putAll(fields).put("calendarId", draft.calendarId())
                .put("sendUpdates", draft.attendees().isEmpty() ? "none" : "all");
        if (draft.meet()) {
            call.put("addGoogleMeet", true);
        }
        accounts.withAccount(profile, session -> GoogleData.required(session.call("calendar_createEvent", call.buildOrThrow()), "id"));
    }

    @Override
    public void update(String profile, String eventId, GoogleEventDraft draft)
    {
        checkEvent(eventId);
        Map<String, Object> fields = fields(draft);
        accounts.withAccount(profile, session -> {
            // The editor knows the guests, not the rooms or the user's own place on the list, and the connector replaces the whole list
            // with bare addresses. So the list goes only when the guests changed, and then with the rooms and the user kept on it.
            JsonNode current = session.call("calendar_getEvent", ImmutableMap.of("eventId", eventId, "calendarId", draft.calendarId()));
            Set<String> guests = new HashSet<>();
            List<String> kept = new ArrayList<>();
            for (JsonNode attendee : current.path("attendees")) {
                String email = GoogleData.text(attendee, "email");
                if (attendee.path("resource").asBoolean(false) || attendee.path("self").asBoolean(false)) {
                    kept.add(email);
                }
                else {
                    guests.add(email.toLowerCase(Locale.ROOT));
                }
            }
            Map<String, Object> call = new LinkedHashMap<>(fields);
            call.put("calendarId", draft.calendarId());
            call.put("eventId", eventId);
            if (draft.attendees().stream().map(email -> email.toLowerCase(Locale.ROOT)).collect(toImmutableSet()).equals(guests)) {
                call.remove("attendees");
            }
            else {
                call.put("attendees", ImmutableList.builder().addAll(draft.attendees()).addAll(kept).build());
            }
            return session.call("calendar_updateEvent", call);
        });
    }

    @Override
    public void move(String profile, String calendarId, String eventId, Instant start, Instant end)
    {
        checkCalendar(calendarId);
        checkEvent(eventId);
        checkArgument(end.isAfter(start), "End the event after it starts.");
        // Only the times go: the connector keeps the fields a change leaves out, so the guest list keeps its rooms.
        accounts.withAccount(profile, session -> session.call("calendar_updateEvent", ImmutableMap.of("calendarId", calendarId, "eventId", eventId,
                "start", ImmutableMap.of("dateTime", start.toString()), "end", ImmutableMap.of("dateTime", end.toString()))));
    }

    @Override
    public void delete(String profile, String calendarId, String eventId)
    {
        checkCalendar(calendarId);
        checkEvent(eventId);
        accounts.withAccount(profile, session -> session.call("calendar_deleteEvent", ImmutableMap.of("eventId", eventId, "calendarId", calendarId)));
    }

    @Override
    public void respond(String profile, String calendarId, String eventId, GoogleReply reply)
    {
        checkCalendar(calendarId);
        checkEvent(eventId);
        checkArgument(reply != GoogleReply.NEEDS_ACTION, "Answer Yes, No or Maybe.");
        accounts.withAccount(profile, session -> session.call("calendar_respondToEvent", ImmutableMap.of("eventId", eventId, "calendarId", calendarId,
                "responseStatus", reply.name().toLowerCase(Locale.ROOT))));
    }

    private static Map<String, Object> fields(GoogleEventDraft draft)
    {
        checkCalendar(draft.calendarId());
        checkArgument(!draft.title().isBlank() && draft.title().length() <= 1024, "Give the event a title.");
        checkArgument(draft.description().length() <= 8000, "Keep the description under 8,000 characters.");
        checkArgument(draft.attendees().size() <= 100, "Invite at most 100 guests at once.");
        for (String guest : draft.attendees()) {
            checkArgument(guest != null && guest.length() <= 320 && EMAIL.matcher(guest).matches(), "%s is not an email address.", guest);
        }
        Map<String, String> start;
        Map<String, String> end;
        try {
            if (draft.allDay()) {
                checkArgument(LocalDate.parse(draft.end()).isAfter(LocalDate.parse(draft.start())), "End the event after it starts.");
                start = ImmutableMap.of("date", draft.start());
                end = ImmutableMap.of("date", draft.end());
            }
            else {
                checkArgument(OffsetDateTime.parse(draft.end()).isAfter(OffsetDateTime.parse(draft.start())), "End the event after it starts.");
                start = ImmutableMap.of("dateTime", draft.start());
                end = ImmutableMap.of("dateTime", draft.end());
            }
        }
        catch (DateTimeParseException failure) {
            throw new IllegalArgumentException("Choose a start and an end.");
        }
        return ImmutableMap.of("summary", draft.title().strip(), "description", draft.description(), "start", start, "end", end, "attendees", draft.attendees());
    }

    private static GoogleEvent event(String calendarId, JsonNode event)
    {
        GoogleBusyTime time = GoogleData.time(event);
        Optional<GoogleReply> answer = Optional.empty();
        // The grid's read has no organizer field; an event without guests is the calendar's own, and a guest list marks its organizer.
        boolean mine = event.path("attendees").isEmpty() || event.path("organizer").path("self").asBoolean(false);
        for (JsonNode attendee : event.path("attendees")) {
            if (attendee.path("self").asBoolean(false)) {
                answer = Optional.of(reply(GoogleData.text(attendee, "responseStatus")));
                mine |= attendee.path("organizer").asBoolean(false);
            }
        }
        return new GoogleEvent(GoogleData.required(event, "id"), calendarId, GoogleData.text(event, "summary"), time.start(), time.end(), time.allDay(), answer, mine);
    }

    private static Optional<String> video(JsonNode event)
    {
        String meet = GoogleData.text(event, "hangoutLink");
        if (meet.startsWith("https://")) {
            return Optional.of(meet);
        }
        for (JsonNode entry : event.path("conferenceData").path("entryPoints")) {
            String uri = entry.path("uri").asText("");
            if ("video".equals(entry.path("entryPointType").asText()) && uri.startsWith("https://")) {
                return Optional.of(uri);
            }
        }
        return Optional.empty();
    }

    private static GoogleReply reply(String status)
    {
        return switch (status) {
            case "accepted" -> GoogleReply.ACCEPTED;
            case "tentative" -> GoogleReply.TENTATIVE;
            case "declined" -> GoogleReply.DECLINED;
            default -> GoogleReply.NEEDS_ACTION;
        };
    }

    private static void checkCalendar(String calendarId)
    {
        checkArgument(calendarId != null && CALENDAR.matcher(calendarId).matches(), "Unknown calendar.");
    }

    private static void checkEvent(String eventId)
    {
        checkArgument(eventId != null && EVENT.matcher(eventId).matches(), "Unknown event.");
    }
}
