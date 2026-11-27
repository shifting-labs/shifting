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
import io.github.shiftinglabs.shifting.core.domain.AreaNaming;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class TestSqliteAreaNamingStore
        extends AbstractTestTransactionalSqliteStore
{
    @Autowired
    private SqliteAreaNamingStore store;

    @Test
    void keepsTheNewestNamingOfEachDayUntilItAgesOut()
    {
        LocalDate monday = LocalDate.parse("2026-11-16");
        AreaNaming first = new AreaNaming(monday, Instant.parse("2026-11-16T01:00:00Z"), Optional.of("Reviewing storage plugins."),
                ImmutableMap.of("owner/repo:plugin/storage", "Storage plugins"), ImmutableList.of());
        AreaNaming again = new AreaNaming(monday, Instant.parse("2026-11-16T02:00:00Z"), Optional.empty(), ImmutableMap.of(), ImmutableList.of());
        AreaNaming tuesday = new AreaNaming(monday.plusDays(1), Instant.parse("2026-11-17T01:00:00Z"), Optional.of("Finishing the catalog cache."),
                ImmutableMap.of("owner/repo:plugin/catalog", "Catalog"),
                ImmutableList.of(new AreaNaming.Explore("owner/repo:plugin/metastore", "Caching, like your storage work")));

        assertThat(store.latest()).isEmpty();
        store.save(first);
        store.save(again);
        assertThat(store.latest()).contains(again);
        store.save(tuesday);
        assertThat(store.latest()).contains(tuesday);
        store.deleteBefore(monday.plusDays(1));
        assertThat(store.latest()).contains(tuesday);
        store.deleteBefore(monday.plusDays(2));
        assertThat(store.latest()).isEmpty();
    }
}
