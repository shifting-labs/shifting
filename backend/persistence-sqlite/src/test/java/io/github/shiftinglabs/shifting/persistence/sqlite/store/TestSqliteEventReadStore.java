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
import io.github.shiftinglabs.shifting.core.domain.EventRead;
import io.github.shiftinglabs.shifting.persistence.sqlite.NativeSql;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class TestSqliteEventReadStore
        extends AbstractTestTransactionalSqliteStore
{
    private static final Instant MONDAY = Instant.parse("2026-11-16T09:00:00Z");

    @Autowired
    private SqliteEventReadStore store;

    @Autowired
    private EntityManager entityManager;

    @Test
    void keepsTheNewestReadOfEachSubjectUntilItAgesOut()
    {
        EventRead first = read("pr:owner/repo#12", MONDAY, true);
        EventRead newer = read("pr:owner/repo#12", MONDAY.plusSeconds(3600), false);
        EventRead other = read("pr:owner/repo#34", MONDAY.plusSeconds(7200), true);

        store.save(first);
        store.save(newer);
        store.save(other);

        assertThat(store.find(ImmutableList.of("pr:owner/repo#12", "pr:owner/repo#34", "pr:owner/repo#56")))
                .containsExactlyInAnyOrderEntriesOf(ImmutableMap.of("pr:owner/repo#12", newer, "pr:owner/repo#34", other));
        assertThat(store.countAfter(MONDAY.plusSeconds(1800))).isEqualTo(2);
        assertThat(store.findAfter(MONDAY.plusSeconds(1800))).containsExactlyInAnyOrder(newer, other);
        assertThat(store.findAfter(MONDAY.plusSeconds(3600))).containsExactly(other);
        store.deleteBefore(MONDAY.plusSeconds(5400));
        assertThat(store.find(ImmutableList.of("pr:owner/repo#12", "pr:owner/repo#34"))).containsOnlyKeys("pr:owner/repo#34");
        store.delete(ImmutableList.of("pr:owner/repo#34", "pr:owner/repo#56"));
        assertThat(store.find(ImmutableList.of("pr:owner/repo#34"))).isEmpty();
    }

    @Test
    void readsARowSavedBeforeItsRulesVersion()
    {
        EventRead read = read("pr:owner/repo#12", MONDAY, true);
        store.save(read);
        entityManager.flush();
        NativeSql.update(entityManager, "UPDATE event_read SET event_read = json_remove(event_read, '$.rules')");
        entityManager.clear();

        // Such a read counts as made under the first rules, so the reader reads it again.
        assertThat(store.find(ImmutableList.of("pr:owner/repo#12")).get("pr:owner/repo#12").rules()).isZero();
    }

    private static EventRead read(String subject, Instant at, boolean needsYou)
    {
        return new EventRead(subject, at.minusSeconds(60), at, needsYou, "riley asks whether the retry limit also covers deletes.",
                needsYou ? "It answers your review comment." : "Only thanks; nothing is asked of you.",
                needsYou ? ImmutableList.of(new EventRead.Action(EventRead.Action.Kind.REPLY, Optional.of("Yes, deletes take the same path.")),
                        new EventRead.Action(EventRead.Action.Kind.REVIEW, Optional.empty())) : ImmutableList.of(), 1,
                // An intent survives the round trip, and a read without one stays without.
                needsYou ? Optional.of("Retries failed deletes like writes, so a flaky store no longer fails the query.") : Optional.empty());
    }
}
