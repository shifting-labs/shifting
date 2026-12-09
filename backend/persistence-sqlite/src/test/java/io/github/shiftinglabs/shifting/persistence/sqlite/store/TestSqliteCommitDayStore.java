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
import io.github.shiftinglabs.shifting.core.domain.CommitDay;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

class TestSqliteCommitDayStore
        extends AbstractTestTransactionalSqliteStore
{
    @Autowired
    private SqliteCommitDayStore store;

    @Test
    void keepsOneCountPerDayAndRepositoryUntilItAgesOut()
    {
        LocalDate monday = LocalDate.parse("2026-12-07");
        store.saveAll(ImmutableList.of(new CommitDay(monday, "acme/warehouse", 3), new CommitDay(monday.plusDays(1), "acme/warehouse", 5),
                new CommitDay(monday.plusDays(1), "acme/ingest", 2)));
        store.saveAll(ImmutableList.of(new CommitDay(monday.plusDays(1), "acme/warehouse", 7)));

        assertThat(store.between(monday.plusDays(1), monday.plusDays(6)))
                .containsExactlyInAnyOrder(new CommitDay(monday.plusDays(1), "acme/warehouse", 7), new CommitDay(monday.plusDays(1), "acme/ingest", 2));

        store.deleteBefore(monday.plusDays(1));
        assertThat(store.between(monday, monday)).isEmpty();
        assertThat(store.between(monday, monday.plusDays(1))).hasSize(2);
    }
}
