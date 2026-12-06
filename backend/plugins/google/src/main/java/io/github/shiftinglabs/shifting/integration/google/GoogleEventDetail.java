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
import java.util.Optional;

import static java.util.Objects.requireNonNull;

/**
 * An opened event: what the grid has, and what Calendar reads only for one event.
 *
 * @param video the call's link, from Meet or another conference the event names
 * @param editable the user may change or delete it
 * @param link the event in Google Calendar
 */
public record GoogleEventDetail(GoogleEvent event, String place, Optional<String> video, GoogleMailAddress organizer, List<GoogleAttendee> attendees,
        String description, boolean editable, Optional<String> link)
{
    public GoogleEventDetail
    {
        requireNonNull(event, "event is null");
        requireNonNull(place, "place is null");
        requireNonNull(video, "video is null");
        requireNonNull(organizer, "organizer is null");
        attendees = ImmutableList.copyOf(attendees);
        requireNonNull(description, "description is null");
        requireNonNull(link, "link is null");
    }
}
