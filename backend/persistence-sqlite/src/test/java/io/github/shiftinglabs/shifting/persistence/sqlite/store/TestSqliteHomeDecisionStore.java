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
import io.github.shiftinglabs.shifting.core.domain.HomeDecision;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class TestSqliteHomeDecisionStore
        extends AbstractTestTransactionalSqliteStore
{
    private static final Instant MONDAY = Instant.parse("2026-11-16T09:00:00Z");

    @Autowired
    private SqliteHomeDecisionStore store;

    @Test
    void listsTheNewestFirstAndForgetsTheOldOnes()
    {
        HomeDecision phone = new HomeDecision("d-1", "decision:a1", "Sent: Only the 4 recent tables", Optional.of("choice.0"), "success",
                "Backfill all 18 tables, or only the 4 written this month?", "Backfill manifest stats", ImmutableList.of("Only the 4 recent tables", "All 18 tables"),
                Optional.of(0), HomeDecision.Source.PHONE, Optional.empty(), Optional.empty(), MONDAY);
        HomeDecision mac = new HomeDecision("d-2", "approval:a2", "Approved", Optional.empty(), "success", "Run the schema migration?", "repo#41",
                ImmutableList.of(), Optional.empty(), HomeDecision.Source.MAC, Optional.of("The decision expired"), Optional.of("[{\"kind\":\"pr\"}]"), MONDAY.plusSeconds(60));

        store.save(phone);
        store.save(mac);

        assertThat(store.listAfter(MONDAY.minusSeconds(1))).containsExactly(mac, phone);
        store.deleteBefore(MONDAY.plusSeconds(30));
        assertThat(store.listAfter(MONDAY.minusSeconds(1))).containsExactly(mac);
    }

    @Test
    void forgetsTheReceiptOfACardTheUserAskedForAnyway()
    {
        HomeDecision left = new HomeDecision("left:question:t-1", "question:t-1", "No longer needed: the pull request was merged", Optional.empty(), "neutral",
                "Who should review it?", "repo#41", ImmutableList.of("sam", "riley"), Optional.empty(), HomeDecision.Source.APP, Optional.empty(), Optional.empty(), MONDAY);
        store.save(left);
        assertThat(store.listAfter(MONDAY.minusSeconds(1))).containsExactly(left);

        store.delete(left.id());
        store.delete(left.id());

        assertThat(store.listAfter(MONDAY.minusSeconds(1))).isEmpty();
    }
}
