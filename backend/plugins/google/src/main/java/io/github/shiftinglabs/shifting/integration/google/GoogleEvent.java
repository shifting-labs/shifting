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

import java.util.Optional;

import static java.util.Objects.requireNonNull;

/**
 * An event as the week and day grids draw it.
 *
 * @param start an RFC 3339 time, or an ISO date for an all-day event
 * @param end the same, exclusive
 * @param myReply the user's answer when they are invited; empty when they are not on the guest list
 * @param mine the user organizes it
 */
public record GoogleEvent(String id, String calendarId, String title, String start, String end, boolean allDay, Optional<GoogleReply> myReply, boolean mine)
{
    public GoogleEvent
    {
        requireNonNull(id, "id is null");
        requireNonNull(calendarId, "calendarId is null");
        requireNonNull(title, "title is null");
        requireNonNull(start, "start is null");
        requireNonNull(end, "end is null");
        requireNonNull(myReply, "myReply is null");
    }
}
