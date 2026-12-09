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
package io.github.shiftinglabs.shifting.integration.google;

import java.time.Instant;
import java.util.List;

/** Google Calendar for one signed-in account. Every change follows the user's review of it; nothing read here is stored. */
public interface GoogleCalendars
{
    List<GoogleCalendar> calendars(String profile);

    /** One calendar's events between two moments, recurring ones as their single times; cancelled ones are left out. */
    List<GoogleEvent> events(String profile, String calendarId, Instant from, Instant to);

    /** Reads the parts of one event the grid does not have: place, call link, organizer, guests and their answers. */
    GoogleEventDetail event(String profile, String calendarId, String eventId);

    /** Creates an event; Google emails its guests an invitation. */
    void create(String profile, GoogleEventDraft draft);

    /** Changes the user's own event; Google does not email its guests about the change. */
    void update(String profile, String eventId, GoogleEventDraft draft);

    /** Moves the user's own event to a new time, keeping everything else on it, its guests and rooms too; Google does not email its guests. */
    void move(String profile, String calendarId, String eventId, Instant start, Instant end);

    /** Deletes the user's own event; Google does not email its guests. */
    void delete(String profile, String calendarId, String eventId);

    /** Answers an invitation; the organizer is told. */
    void respond(String profile, String calendarId, String eventId, GoogleReply reply);
}
