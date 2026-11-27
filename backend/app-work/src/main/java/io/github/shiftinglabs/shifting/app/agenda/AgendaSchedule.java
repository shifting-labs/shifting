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
package io.github.shiftinglabs.shifting.app.agenda;

import com.google.common.collect.ImmutableList;

import java.time.DayOfWeek;
import java.util.List;
import java.util.Optional;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.collect.ImmutableList.toImmutableList;

/**
 * The user's working days, on which picks are made from everything, and days off, which keep only asks.
 *
 * @param calendarAccountId the Google account whose busy times size the day's list; empty keeps the calendar out. It is saved apart
 *         from task agent access, which resets on every restart, because the list is made on first look.
 */
public record AgendaSchedule(List<DayOfWeek> days, Optional<String> calendarAccountId)
{
    public static final AgendaSchedule DEFAULT = new AgendaSchedule(
            ImmutableList.of(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY), Optional.empty());

    public AgendaSchedule
    {
        days = days == null ? ImmutableList.of() : days.stream().distinct().sorted().collect(toImmutableList());
        calendarAccountId = calendarAccountId == null ? Optional.empty() : calendarAccountId;
        calendarAccountId.ifPresent(account -> checkArgument(!account.isBlank(), "Choose a Google account for the calendar"));
    }

    public boolean workingDay(DayOfWeek day)
    {
        return days.contains(day);
    }
}
