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

import com.google.common.collect.ImmutableList;

import java.util.List;

import static java.util.Objects.requireNonNull;

/**
 * An event the user reviewed and chose to save.
 *
 * @param start an RFC 3339 time with its offset, or an ISO date for an all-day event
 * @param end the same, exclusive
 * @param attendees guests' emails; Google invites them by email when the event is created
 */
/**
 * @param meet whether a new event gets a Google Meet link
 */
public record GoogleEventDraft(String calendarId, String title, String start, String end, boolean allDay, List<String> attendees, String description, boolean meet)
{
    public GoogleEventDraft
    {
        requireNonNull(calendarId, "calendarId is null");
        requireNonNull(title, "title is null");
        requireNonNull(start, "start is null");
        requireNonNull(end, "end is null");
        attendees = ImmutableList.copyOf(attendees);
        requireNonNull(description, "description is null");
    }

    public GoogleEventDraft(String calendarId, String title, String start, String end, boolean allDay, List<String> attendees, String description)
    {
        this(calendarId, title, start, end, allDay, attendees, description, false);
    }
}
