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
import io.github.shiftinglabs.shifting.core.domain.SlackHandoff;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class TestSqliteSlackHandoffStore
        extends AbstractTestTransactionalSqliteStore
{
    private static final Instant MONDAY = Instant.parse("2026-11-16T09:00:00Z");
    private static final String CARD = "slack:C0SUPPORT:1796724964.417239";

    @Autowired
    private SqliteSlackHandoffStore store;

    @Test
    void keepsOneHandoffPerCardWithItsQuestionsInOrder()
    {
        SlackHandoff first = new SlackHandoff(CARD, "task-1", Optional.of("release-4.12"), ImmutableList.of("Is hive.s3.max-connections the right setting?",
                "Why is it slower than 4.11?", "Is the 403 a bug?"), "Reproduce on release-4.12 and time both versions", Optional.of("Looking into it now."), MONDAY,
                Optional.empty());
        SlackHandoff again = new SlackHandoff(CARD, "task-2", Optional.empty(), ImmutableList.of("Is the 403 fixed?"), "Rerun the repro", Optional.empty(),
                MONDAY.plusSeconds(600), Optional.empty());

        store.save(first);
        assertThat(store.find(CARD)).contains(first);
        store.save(again);
        assertThat(store.all()).containsExactly(again);
        SlackHandoff filed = again.withTicket(new SlackHandoff.Ticket("conn-1", "cloud-1", "10042", "DEMO-31", "S3 list calls retry 403 until the query times out"));
        store.save(filed);
        assertThat(store.find(CARD)).contains(filed);
        assertThat(store.find("slack:C0OTHER:1796724964.417239")).isEmpty();
    }
}
