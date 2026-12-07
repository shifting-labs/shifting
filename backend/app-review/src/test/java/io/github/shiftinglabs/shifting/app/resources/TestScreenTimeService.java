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
import io.github.shiftinglabs.shifting.core.domain.TaskScreenTime;
import io.github.shiftinglabs.shifting.core.store.TaskScreenTimeStore;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;

import static io.github.shiftinglabs.shifting.core.domain.TaskScreenTime.Surface.PAGE;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

class TestScreenTimeService
{
    private static final LocalDate TODAY = LocalDate.parse("2026-12-07");

    private final TaskScreenTimeStore store = mock(TaskScreenTimeStore.class);
    private final ScreenTimeService service = new ScreenTimeService(store, Clock.fixed(Instant.parse("2026-12-07T23:00:00Z"), ZoneOffset.UTC));

    @Test
    void keepsTimeFromZonesAheadAndRefusesImpossibleEntries()
    {
        List<TaskScreenTime> times = ImmutableList.of(new TaskScreenTime("t1", TODAY.plusDays(1), PAGE, 3_600));
        service.add(times);
        verify(store).add(times);

        TaskScreenTimeStore untouched = mock(TaskScreenTimeStore.class);
        ScreenTimeService strict = new ScreenTimeService(untouched, Clock.fixed(Instant.parse("2026-12-07T23:00:00Z"), ZoneOffset.UTC));
        assertThatThrownBy(() -> strict.add(ImmutableList.of(new TaskScreenTime("t1", TODAY.plusDays(2), PAGE, 15)))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> strict.add(ImmutableList.of(new TaskScreenTime("t1", TODAY, PAGE, 86_401)))).isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(untouched);
    }
}
