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

import io.github.shiftinglabs.shifting.core.domain.Reminder;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class TestSqliteReminderStore
        extends AbstractTestTransactionalSqliteStore
{
    @Autowired
    private SqliteReminderStore store;

    @Test
    void keepsEveryFieldAndListsOnlyOpenOnesAsOpen()
    {
        Reminder linked = new Reminder("r1", "Reply on retry backoff", "Does it reset after a partial upload?",
                Optional.of(new Reminder.Link("pr", "acme/warehouse#412", "Retry partial uploads")), Instant.parse("2026-12-09T03:30:00Z"), 10,
                Reminder.Repeat.WEEKDAYS, true, false, Optional.of(Instant.parse("2026-12-09T03:40:00Z")), Optional.empty());
        Reminder done = new Reminder("r2", "Cut release notes", "", Optional.empty(), Instant.parse("2026-12-08T09:00:00Z"), 0, Reminder.Repeat.NEVER, true, true,
                Optional.empty(), Optional.of(Instant.parse("2026-12-08T09:05:00Z")));
        store.save(linked);
        store.save(done);

        assertThat(store.find("r1")).contains(linked);
        assertThat(store.all()).containsExactlyInAnyOrder(linked, done);
        assertThat(store.open()).containsExactly(linked);

        store.delete("r1");
        assertThat(store.find("r1")).isEmpty();
    }
}
