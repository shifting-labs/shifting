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
import io.github.shiftinglabs.shifting.core.domain.Activity;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Instant;
import java.util.Optional;

import static io.github.shiftinglabs.shifting.core.domain.Activity.Verb.APPROVED;
import static io.github.shiftinglabs.shifting.core.domain.Activity.Verb.READ;
import static org.assertj.core.api.Assertions.assertThat;

class TestSqliteActivityStore
        extends AbstractTestTransactionalSqliteStore
{
    @Autowired
    private SqliteActivityStore store;

    @Test
    void keepsOneActivityPerKeyOldestFirstUntilItAgesOut()
    {
        Instant time = Instant.parse("2026-11-03T08:00:00Z");
        Activity approved = new Activity("APPROVED:owner/repo#7@2026-11-03", time, APPROVED, Optional.of("owner/repo"), "owner/repo#7", "Fix the flaky test");
        Activity read = new Activity("READ:owner/repo#8@2026-11-03", time.plusSeconds(60), READ, Optional.of("owner/repo"), "owner/repo#8", "Add a cache");
        store.saveAll(ImmutableList.of(read, approved));
        store.saveAll(ImmutableList.of(approved));

        assertThat(store.since(time.minusSeconds(60))).containsExactly(approved, read);
        assertThat(store.since(time.plusSeconds(1))).containsExactly(read);
        store.deleteBefore(time.plusSeconds(1));
        assertThat(store.since(time.minusSeconds(60))).containsExactly(read);
    }
}
