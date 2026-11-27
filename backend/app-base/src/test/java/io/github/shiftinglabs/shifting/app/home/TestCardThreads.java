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
package io.github.shiftinglabs.shifting.app.home;

import io.github.shiftinglabs.shifting.core.domain.CardThread;
import io.github.shiftinglabs.shifting.core.store.CardThreadStore;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class TestCardThreads
{
    private static final Instant MONDAY = Instant.parse("2026-11-16T09:00:00Z");

    @Test
    void opensOneConversationPerCardAndAWeekOldOneIsNoLongerTheCards()
    {
        Map<String, CardThread> saved = new HashMap<>();
        CardThreadStore store = new CardThreadStore()
        {
            @Override
            public Optional<CardThread> find(String card)
            {
                return Optional.ofNullable(saved.get(card));
            }

            @Override
            public void save(CardThread thread)
            {
                saved.put(thread.card(), thread);
            }

            @Override
            public void deleteBefore(Instant before)
            {
                saved.values().removeIf(thread -> thread.at().isBefore(before));
            }
        };

        CardThreads monday = new CardThreads(store, Clock.fixed(MONDAY, ZoneOffset.UTC));
        assertThat(monday.find("pick:pr:owner/repo#44")).isEmpty();
        String id = monday.open("pick:pr:owner/repo#44");
        assertThat(monday.open("pick:pr:owner/repo#44")).isEqualTo(id);
        assertThat(monday.find("pick:pr:owner/repo#44")).contains(id);

        CardThreads nextWeek = new CardThreads(store, Clock.fixed(MONDAY.plus(Duration.ofDays(8)), ZoneOffset.UTC));
        assertThat(nextWeek.find("pick:pr:owner/repo#44")).isEmpty();
        assertThat(nextWeek.open("pick:pr:owner/repo#44")).isNotEqualTo(id);
    }
}
