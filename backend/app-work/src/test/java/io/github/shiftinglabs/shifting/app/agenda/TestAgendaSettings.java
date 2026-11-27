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
import io.github.shiftinglabs.shifting.app.service.InMemoryAppSettingsStore;
import org.junit.jupiter.api.Test;

import java.time.DayOfWeek;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class TestAgendaSettings
{
    @Test
    void keepsTheWorkingDaysAndCalendarAndReadsAnUnreadableValueAsTheDefault()
    {
        InMemoryAppSettingsStore store = new InMemoryAppSettingsStore();
        AgendaSettings settings = new AgendaSettings(store, AgendaFixtures.mapper());
        assertThat(settings.schedule()).isEqualTo(AgendaSchedule.DEFAULT);

        AgendaSchedule weekend = new AgendaSchedule(ImmutableList.of(DayOfWeek.SUNDAY, DayOfWeek.SATURDAY, DayOfWeek.SUNDAY), Optional.of("people/one"));
        assertThat(settings.save(weekend).days()).containsExactly(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY);
        assertThat(settings.schedule().calendarAccountId()).contains("people/one");

        store.put("agenda.schedule", "{not json");
        assertThat(settings.schedule()).isEqualTo(AgendaSchedule.DEFAULT);
    }
}
