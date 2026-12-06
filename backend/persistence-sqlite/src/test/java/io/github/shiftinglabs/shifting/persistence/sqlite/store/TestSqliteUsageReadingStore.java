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
import io.github.shiftinglabs.shifting.core.domain.UsageReading;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class TestSqliteUsageReadingStore
        extends AbstractTestTransactionalSqliteStore
{
    @Autowired
    private SqliteUsageReadingStore store;

    @Test
    void keepsOneAccountsRecentReadingsOldestFirstAndDropsOldOnes()
    {
        Instant now = Instant.parse("2026-12-06T10:00:00Z");
        UsageReading old = new UsageReading("codex", "weekly", 5, now.minusSeconds(9 * 86_400));
        UsageReading earlier = new UsageReading("codex", "five_hour", 12, now.minusSeconds(3_600));
        UsageReading later = new UsageReading("codex", "five_hour", 20.5, now);
        UsageReading other = new UsageReading("claude", "five_hour", 40, now);
        store.save(ImmutableList.of(old), old.readAt());
        store.save(ImmutableList.of(later, other, earlier), now.minusSeconds(8 * 86_400));
        store.save(ImmutableList.of(later), now.minusSeconds(8 * 86_400));

        assertThat(store.forAccount("codex", now.minusSeconds(30 * 86_400))).containsExactly(earlier, later);
        assertThat(store.forAccount("codex", now)).containsExactly(later);
        assertThat(store.forAccount("claude", now.minusSeconds(60))).containsExactly(other);
    }
}
