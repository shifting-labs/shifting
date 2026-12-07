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

import io.github.shiftinglabs.shifting.core.domain.TaskScreenTime;
import io.github.shiftinglabs.shifting.core.store.TaskScreenTimeStore;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.LocalDate;
import java.util.List;

import static com.google.common.base.Preconditions.checkArgument;
import static java.util.Objects.requireNonNull;

/** Keeps the time each task was in front of the user, as the desktop app counts it. */
@Service
public class ScreenTimeService
{
    // The app sends once a minute and keeps its count while the backend is away, so one entry can hold hours, never more than a day.
    private static final long MAXIMUM_SECONDS = 86_400;
    private static final int MAXIMUM_ENTRIES = 1_000;

    private final TaskScreenTimeStore store;
    private final Clock clock;

    public ScreenTimeService(TaskScreenTimeStore store, Clock clock)
    {
        this.store = requireNonNull(store, "store is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    public void add(List<TaskScreenTime> times)
    {
        checkArgument(times.size() <= MAXIMUM_ENTRIES, "too many entries");
        // The app names its own local day, which may be a day ahead of this clock's.
        LocalDate latest = LocalDate.now(clock).plusDays(1);
        for (TaskScreenTime time : times) {
            checkArgument(time.seconds() <= MAXIMUM_SECONDS, "seconds is more than a day");
            checkArgument(!time.day().isAfter(latest), "day is in the future");
        }
        store.add(times);
    }
}
