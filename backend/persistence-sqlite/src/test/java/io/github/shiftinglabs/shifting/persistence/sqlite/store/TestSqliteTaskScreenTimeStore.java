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
package io.github.shiftinglabs.shifting.persistence.sqlite.store;

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.core.domain.TaskScreenTime;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.LocalDate;

import static io.github.shiftinglabs.shifting.core.domain.TaskScreenTime.Surface.EDITOR;
import static io.github.shiftinglabs.shifting.core.domain.TaskScreenTime.Surface.PAGE;
import static org.assertj.core.api.Assertions.assertThat;

class TestSqliteTaskScreenTimeStore
        extends AbstractTestTransactionalSqliteStore
{
    private static final LocalDate MONDAY = LocalDate.parse("2026-12-07");

    @Autowired
    private SqliteTaskScreenTimeStore store;

    @Test
    void addsTimeToEachTaskDayAndSurface()
    {
        store.add(ImmutableList.of(new TaskScreenTime("t1", MONDAY, PAGE, 15), new TaskScreenTime("t1", MONDAY.minusDays(8), PAGE, 60)));
        store.add(ImmutableList.of(new TaskScreenTime("t1", MONDAY, PAGE, 30), new TaskScreenTime("t1", MONDAY, EDITOR, 15), new TaskScreenTime("t2", MONDAY, PAGE, 45)));

        assertThat(store.since(MONDAY.minusDays(6))).containsExactlyInAnyOrder(
                new TaskScreenTime("t1", MONDAY, PAGE, 45),
                new TaskScreenTime("t1", MONDAY, EDITOR, 15),
                new TaskScreenTime("t2", MONDAY, PAGE, 45));
        assertThat(store.since(MONDAY.minusDays(30))).hasSize(4);
    }
}
