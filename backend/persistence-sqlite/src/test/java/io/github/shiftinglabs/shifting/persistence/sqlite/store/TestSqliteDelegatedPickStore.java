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

import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.shifting.core.domain.DelegatedPick;
import io.github.shiftinglabs.shifting.persistence.sqlite.converter.JsonColumns;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class TestSqliteDelegatedPickStore
        extends AbstractTestTransactionalSqliteStore
{
    private static final Instant MONDAY = Instant.parse("2026-11-16T09:00:00Z");

    @Autowired
    private SqliteDelegatedPickStore store;

    @Test
    void keepsOnePickPerCardInTheOrderTheyWereMade()
    {
        DelegatedPick push = new DelegatedPick("approval-1", "task-1", DelegatedPick.Kind.PUSH, DelegatedPick.Pick.ALLOW, ImmutableMap.of(),
                "You asked to rebase onto the merged fix.", true, true, true, MONDAY);
        DelegatedPick question = new DelegatedPick("approval-2", "task-1", DelegatedPick.Kind.QUESTION, DelegatedPick.Pick.ANSWER,
                ImmutableMap.of("Which test should change?", "Test only the log"), "You asked to keep the change small.", false, false, false, MONDAY.plusSeconds(60));
        DelegatedPick left = new DelegatedPick("approval-1", "task-1", DelegatedPick.Kind.PUSH, DelegatedPick.Pick.LEAVE, ImmutableMap.of(),
                "You said to wait before pushing.", true, false, false, MONDAY.plusSeconds(120));

        store.save(push);
        assertThat(store.find("approval-1")).contains(push);
        store.save(question);
        store.save(left);

        assertThat(store.find("approval-1")).contains(left);
        assertThat(store.find("approval-3")).isEmpty();
        assertThat(store.listAfter(MONDAY.minusSeconds(1))).containsExactly(question, left);
        assertThat(store.listAfter(MONDAY.plusSeconds(90))).containsExactly(left);
    }

    @Test
    void readsAPickSavedBeforeWrongMarksExistedAsNotWrong()
            throws Exception
    {
        DelegatedPick saved = JsonColumns.mapper().readValue("""
                {"approvalId":"approval-1","taskId":"task-1","kind":"PUSH","pick":"ALLOW","answers":{},"because":"You asked to rebase.","confident":true,
                "acted":true,"at":"2026-11-16T09:00:00Z"}
                """, DelegatedPick.class);

        assertThat(saved.acted()).isTrue();
        assertThat(saved.wrong()).isFalse();
    }
}
