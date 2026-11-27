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

import io.github.shiftinglabs.shifting.core.domain.CardThread;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class TestSqliteCardThreadStore
        extends AbstractTestTransactionalSqliteStore
{
    private static final Instant MONDAY = Instant.parse("2026-11-16T09:00:00Z");

    @Autowired
    private SqliteCardThreadStore store;

    @Test
    void keepsOneConversationPerCardUntilItIsOld()
    {
        CardThread pick = new CardThread("pick:pr:owner/repo#44", "4f6c2f0e-6f1d-4b8e-9d3a-1c2b3d4e5f60", MONDAY);
        CardThread notice = new CardThread("approval:a1", "0a1b2c3d-4e5f-4a6b-8c7d-9e0f1a2b3c4d", MONDAY.plusSeconds(60));

        store.save(pick);
        store.save(notice);

        assertThat(store.find("pick:pr:owner/repo#44")).contains(pick);
        assertThat(store.find("pick:pr:owner/repo#45")).isEmpty();
        store.deleteBefore(MONDAY.plusSeconds(30));
        assertThat(store.find("pick:pr:owner/repo#44")).isEmpty();
        assertThat(store.find("approval:a1")).contains(notice);
    }
}
