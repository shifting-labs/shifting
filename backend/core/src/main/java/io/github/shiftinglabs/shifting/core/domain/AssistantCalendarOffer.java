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
package io.github.shiftinglabs.shifting.core.domain;

import com.google.common.collect.ImmutableList;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static com.google.common.base.Preconditions.checkArgument;
import static java.util.Objects.requireNonNull;

/**
 * An event, a move or an email the assistant offers from the Calendar, in its exact values; only the user's click sends it to Google.
 *
 * @param profile the Google sign-in it goes out from
 * @param account that sign-in's address, as the card names it
 * @param calendarId the calendar the event goes to or is in; empty for an email alone
 * @param calendar that calendar's name, as the card names it
 * @param eventId the event a move changes
 * @param title the event's title, or an email's subject when the email goes alone
 * @param times a new event's times to choose from, soonest first, or a move's one new time
 * @param was the time a moved event had
 * @param guests who is invited, or who a moved event's guests are
 * @param description a new event's description
 * @param meet whether a new event gets a Google Meet link
 * @param remindMinutes a Shifting reminder this long before a new event, when the user leaves it switched on
 * @param about what a new event is about, such as owner/repo#12
 * @param mail an email to send: to a moved event's guests, or alone
 */
public record AssistantCalendarOffer(Kind kind, String profile, String account, Optional<String> calendarId, Optional<String> calendar, Optional<String> eventId,
        String title, List<Time> times, Optional<Time> was, List<Guest> guests, String description, boolean meet, Optional<Integer> remindMinutes,
        Optional<String> about, Optional<Mail> mail)
{
    public static final int TIMES = 3;

    public enum Kind
    {
        EVENT, MOVE, MAIL
    }

    public record Time(Instant start, Instant end)
    {
        public Time
        {
            requireNonNull(start, "start is null");
            checkArgument(requireNonNull(end, "end is null").isAfter(start), "A time ends after it starts");
        }
    }

    /**
     * @param free at each of the offer's times, whether the guest is free; empty when their calendar could not be read
     */
    public record Guest(String name, String email, Optional<List<Boolean>> free)
    {
        public Guest
        {
            requireNonNull(name, "name is null");
            requireNonNull(email, "email is null");
            free = requireNonNull(free, "free is null").map(ImmutableList::copyOf);
        }
    }

    public record Mail(List<String> to, String subject, String body)
    {
        public Mail
        {
            to = ImmutableList.copyOf(to);
            checkArgument(!to.isEmpty(), "An email goes to someone");
            requireNonNull(subject, "subject is null");
            requireNonNull(body, "body is null");
        }
    }

    public AssistantCalendarOffer
    {
        requireNonNull(kind, "kind is null");
        requireNonNull(profile, "profile is null");
        requireNonNull(account, "account is null");
        requireNonNull(calendarId, "calendarId is null");
        requireNonNull(calendar, "calendar is null");
        requireNonNull(eventId, "eventId is null");
        requireNonNull(title, "title is null");
        times = ImmutableList.copyOf(times);
        requireNonNull(was, "was is null");
        guests = ImmutableList.copyOf(guests);
        requireNonNull(description, "description is null");
        requireNonNull(remindMinutes, "remindMinutes is null");
        requireNonNull(about, "about is null");
        requireNonNull(mail, "mail is null");
        checkArgument(kind == Kind.MAIL || calendarId.isPresent(), "An event is in a calendar");
        checkArgument(kind != Kind.MOVE || eventId.isPresent() && was.isPresent() && times.size() == 1, "A move names its event, its time and the new one");
        checkArgument(kind != Kind.EVENT || !times.isEmpty() && times.size() <= TIMES, "A new event has one to %s times", TIMES);
        checkArgument(kind != Kind.MAIL || mail.isPresent() && times.isEmpty(), "An email alone has no times");
        for (Guest guest : guests) {
            checkArgument(guest.free().map(List::size).orElse(times.size()) == times.size(), "A guest is free or not at each time");
        }
    }
}
