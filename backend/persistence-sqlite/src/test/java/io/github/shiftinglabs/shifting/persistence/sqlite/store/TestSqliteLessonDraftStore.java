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

import io.github.shiftinglabs.shifting.core.domain.LessonDraft;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class TestSqliteLessonDraftStore
        extends AbstractTestTransactionalSqliteStore
{
    @Autowired
    private SqliteLessonDraftStore store;

    @Test
    void keepsOneDraftADayAndItsOutcome()
    {
        LocalDate monday = LocalDate.parse("2026-11-16");
        LessonDraft draft = new LessonDraft(monday, Instant.parse("2026-11-16T09:00:00Z"), "owner/repo#12", "Cache snapshot reads", "owner/repo",
                Optional.of("owner/repo:plugin/storage"), "Read snapshot ids from committed metadata, not the staged copy.", LessonDraft.State.DRAFTED, Optional.empty());

        assertThat(store.find(monday)).isEmpty();
        store.save(draft);
        assertThat(store.find(monday)).contains(draft);
        LessonDraft kept = draft.kept("Read snapshot ids from committed metadata.", "m7");
        store.save(kept);
        assertThat(store.find(monday)).contains(kept);
        assertThat(store.find(monday.plusDays(1))).isEmpty();
    }
}
