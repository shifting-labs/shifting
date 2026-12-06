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
package io.github.shiftinglabs.shifting.app.google;

import io.github.shiftinglabs.shifting.integration.google.GoogleCalendar;
import io.github.shiftinglabs.shifting.integration.google.GoogleCalendars;
import io.github.shiftinglabs.shifting.integration.google.GoogleEvent;
import io.github.shiftinglabs.shifting.integration.google.GoogleEventDetail;
import io.github.shiftinglabs.shifting.integration.google.GoogleEventDraft;
import io.github.shiftinglabs.shifting.integration.google.GoogleReply;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;

import static java.util.Objects.requireNonNull;

/** One account's Google Calendar. Every change here follows the user's review of it in the app. */
@RestController
@RequestMapping("/api/google/accounts/{profile}")
public class GoogleCalendarController
{
    private final GoogleCalendars calendars;

    public GoogleCalendarController(GoogleCalendars calendars)
    {
        this.calendars = requireNonNull(calendars, "calendars is null");
    }

    @GetMapping("/calendars")
    public List<GoogleCalendar> calendars(@PathVariable String profile)
    {
        return calendars.calendars(profile);
    }

    // Calendar ids are emails and group addresses, so they travel as parameters rather than path segments.
    @GetMapping("/events")
    public List<GoogleEvent> events(@PathVariable String profile, @RequestParam String calendarId, @RequestParam Instant from, @RequestParam Instant to)
    {
        return calendars.events(profile, calendarId, from, to);
    }

    @GetMapping("/events/{eventId}")
    public GoogleEventDetail event(@PathVariable String profile, @PathVariable String eventId, @RequestParam String calendarId)
    {
        return calendars.event(profile, calendarId, eventId);
    }

    @PostMapping("/events")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void create(@PathVariable String profile, @RequestBody GoogleEventDraft draft)
    {
        calendars.create(profile, draft);
    }

    @PutMapping("/events/{eventId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void update(@PathVariable String profile, @PathVariable String eventId, @RequestBody GoogleEventDraft draft)
    {
        calendars.update(profile, eventId, draft);
    }

    @DeleteMapping("/events/{eventId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable String profile, @PathVariable String eventId, @RequestParam String calendarId)
    {
        calendars.delete(profile, calendarId, eventId);
    }

    @PostMapping("/events/{eventId}/reply")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void reply(@PathVariable String profile, @PathVariable String eventId, @RequestParam String calendarId, @RequestBody Reply request)
    {
        calendars.respond(profile, calendarId, eventId, request.reply());
    }

    public record Reply(GoogleReply reply) {}
}
