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
package io.github.shiftinglabs.shifting.app.resources;

import com.google.common.collect.ImmutableList;

import java.time.LocalDate;
import java.util.List;

import static java.util.Objects.requireNonNull;

/**
 * The Resources page's tasks, and the user's time on all tasks on each of the last seven local days, oldest first.
 */
public record ResourceTasks(List<ResourceTask> tasks, List<Day> days)
{
    public ResourceTasks
    {
        tasks = ImmutableList.copyOf(tasks);
        days = ImmutableList.copyOf(days);
    }

    public record Day(LocalDate day, long seconds)
    {
        public Day
        {
            requireNonNull(day, "day is null");
        }
    }

    /** The span the page's time, token and cost columns cover, in the user's local days. */
    public enum Period
    {
        TODAY(1),
        D7(7),
        D30(30),
        ALL(0);

        private final int days;

        Period(int days)
        {
            this.days = days;
        }

        public LocalDate firstDay(LocalDate today)
        {
            return days == 0 ? LocalDate.EPOCH : today.minusDays(days - 1);
        }
    }
}
