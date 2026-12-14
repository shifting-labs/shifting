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
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static java.util.Objects.requireNonNull;

/**
 * One day's Today list: the picks in the order they were first shown, which never changes, and what the user marked on them.
 *
 * @param since where "new" starts: the first look of the previous day with a list
 * @param filledAt when free slots were last filled; they fill again after a mark, a finish, or ten minutes
 * @param finished the picks already finished at that fill, so each later finish gets one Up next
 * @param marks the user's own marks by ref; whether a pick is done otherwise follows from stored facts
 * @param calendar how much of the day the user's calendar held when the list was first made, as times only
 * @param worth the user's own answer to the recap's optional "Worth it?"
 * @param stepUp one change a size above the user's usual, in an area they are strong in, for the week's look-back; kept once found
 */
public record AgendaDay(
        LocalDate day,
        Instant generatedAt,
        Instant since,
        Instant filledAt,
        Set<String> finished,
        List<AgendaItem> items,
        Map<String, Mark> marks,
        Optional<AgendaCalendar> calendar,
        Optional<Boolean> worth,
        Optional<AgendaItem> stepUp)
{
    /** Done by the user's word, set aside until tomorrow, or "less like this", which also sets it aside. */
    public enum Mark
    {
        DONE, TOMORROW, LESS
    }

    public AgendaDay
    {
        requireNonNull(day, "day is null");
        requireNonNull(generatedAt, "generatedAt is null");
        requireNonNull(since, "since is null");
        requireNonNull(filledAt, "filledAt is null");
        finished = ImmutableSet.copyOf(finished);
        items = ImmutableList.copyOf(items);
        marks = ImmutableMap.copyOf(marks);
        requireNonNull(calendar, "calendar is null");
        requireNonNull(worth, "worth is null");
        requireNonNull(stepUp, "stepUp is null");
    }

    public AgendaDay withMarks(Map<String, Mark> next)
    {
        // A changed mark can finish a pick, whose Up next the next read's fill places.
        return new AgendaDay(day, generatedAt, since, Instant.EPOCH, finished, items, next, calendar, worth, stepUp);
    }

    public AgendaDay filled(Instant at, Set<String> finishedNow, List<AgendaItem> next, Optional<AgendaItem> stepUpNow)
    {
        return new AgendaDay(day, generatedAt, since, at, finishedNow, next, marks, calendar, worth, stepUpNow);
    }

    public AgendaDay withWorth(Optional<Boolean> answer)
    {
        return new AgendaDay(day, generatedAt, since, filledAt, finished, items, marks, calendar, answer, stepUp);
    }
}
