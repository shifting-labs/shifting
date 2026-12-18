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

import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.core.domain.HomeTaskStart;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class TestSqliteHomeTaskStartStore
        extends AbstractTestTransactionalSqliteStore
{
    private static final Instant MONDAY = Instant.parse("2026-11-16T09:00:00Z");

    @Autowired
    private SqliteHomeTaskStartStore store;

    @Test
    void keepsATasksFirstStartFromHome()
    {
        HomeTaskStart first = new HomeTaskStart("task-1", "add a metadata table for snapshot ids", MONDAY);
        store.save(first);
        store.save(new HomeTaskStart("task-1", "add a metadata table for snapshot ids", MONDAY.plusSeconds(60)));
        HomeTaskStart other = new HomeTaskStart("task-2", "fix #7", MONDAY);
        store.save(other);

        assertThat(store.findByTaskIds(ImmutableSet.of("task-1", "task-2", "task-3"))).containsExactlyInAnyOrder(first, other);
        assertThat(store.findByTaskIds(ImmutableSet.of())).isEmpty();
    }
}
