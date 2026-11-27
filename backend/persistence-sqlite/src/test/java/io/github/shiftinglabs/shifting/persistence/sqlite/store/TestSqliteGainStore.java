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
import io.github.shiftinglabs.shifting.core.domain.Gain;
import io.github.shiftinglabs.shifting.core.domain.GainRecord;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class TestSqliteGainStore
        extends AbstractTestTransactionalSqliteStore
{
    @Autowired
    private SqliteGainStore store;

    @Test
    void keepsOneRecordPerGainOfAnItemOldestFirst()
    {
        Instant time = Instant.parse("2026-11-03T08:00:00Z");
        GainRecord shipped = new GainRecord("owner/repo:plugin/storage", new Gain(Gain.Kind.SHIPPED, time.plusSeconds(60), "owner/repo#12", "Expose snapshot id",
                Optional.of("owner/repo"), 7, Optional.of(new Gain.Facts(640, 11, 2, 0)), Optional.empty()));
        GainRecord learned = new GainRecord("owner/repo", new Gain(Gain.Kind.LEARNED, time, "memory:m1", "Read snapshot ids from committed metadata",
                Optional.of("owner/repo"), 1, Optional.empty(), Optional.empty()));
        store.saveAll(ImmutableList.of(shipped, learned));
        store.saveAll(ImmutableList.of(shipped));

        assertThat(store.all()).containsExactly(learned, shipped);
    }
}
