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
import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.shifting.core.domain.PickRead;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class TestSqlitePickReadStore
        extends AbstractTestTransactionalSqliteStore
{
    private static final Instant MONDAY = Instant.parse("2026-11-16T09:00:00Z");

    @Autowired
    private SqlitePickReadStore store;

    @Test
    void keepsTheNewestReadOfEachPickUntilItAgesOut()
    {
        PickRead moved = read("pr:owner/repo#12", "head-2", MONDAY.plusSeconds(3600));
        PickRead bare = new PickRead("pr:owner/repo#34", "", MONDAY.plusSeconds(7200), "It is small.", Optional.empty(), ImmutableList.of());
        store.save(read("pr:owner/repo#12", "head-1", MONDAY));
        store.save(moved);
        store.save(bare);

        assertThat(store.find(ImmutableList.of("pr:owner/repo#12", "pr:owner/repo#34", "pr:owner/repo#56")))
                .containsExactlyInAnyOrderEntriesOf(ImmutableMap.of("pr:owner/repo#12", moved, "pr:owner/repo#34", bare));
        assertThat(store.countAfter(MONDAY.plusSeconds(5400))).isEqualTo(1);
        store.deleteBefore(MONDAY.plusSeconds(5400));
        assertThat(store.find(ImmutableList.of("pr:owner/repo#12", "pr:owner/repo#34"))).containsOnlyKeys("pr:owner/repo#34");
    }

    private static PickRead read(String subject, String head, Instant at)
    {
        return new PickRead(subject, head, at, "Sort order is a part you have not touched, and this change stays inside it.", Optional.of("Keeps the order after a join."),
                ImmutableList.of(new PickRead.Note("planner/SortOrder.java", "Decides when two orders match")));
    }
}
