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
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.core.domain.AgendaCalendar;
import io.github.shiftinglabs.shifting.core.domain.AgendaDay;
import io.github.shiftinglabs.shifting.core.domain.AgendaItem;
import io.github.shiftinglabs.shifting.core.domain.AgendaTarget;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class TestSqliteAgendaStore
        extends AbstractTestTransactionalSqliteStore
{
    private static final Instant MADE = Instant.parse("2026-10-16T01:02:00Z");

    @Autowired
    private SqliteAgendaStore store;

    @Autowired
    private EntityManager entities;

    @Test
    void keepsADayWithItsPicksAndMarks()
    {
        AgendaTarget pull = AgendaTarget.pull(1, "owner/repository", 31402, Optional.of("ws1"));
        AgendaItem item = new AgendaItem("pr:owner/repository#31402", AgendaItem.Reason.ASKED, AgendaItem.Action.RE_REVIEW, "Evict stale snapshot entries",
                "riley pushed 3 commits since your review", Optional.of(MADE.minusSeconds(3600)), Optional.of("ws1"), pull, Optional.of("owner/repository #31402"),
                Optional.of("owner/repository:plugin/storage"), Optional.of(AgendaItem.Size.M), Optional.of("riley"), Optional.empty(), Optional.empty());
        AgendaItem next = new AgendaItem("pr:owner/repository#31403", AgendaItem.Reason.FOCUS, AgendaItem.Action.REVIEW, "Cache tag lookups per connection",
                "In plugin/storage, your busiest area", Optional.empty(), Optional.of("ws1"), AgendaTarget.pull(2, "owner/repository", 31403, Optional.of("ws1")),
                Optional.empty(), Optional.of("owner/repository:plugin/storage"), Optional.of(AgendaItem.Size.S), Optional.of("sam"), Optional.of(item.ref()), Optional.empty());
        AgendaDay day = new AgendaDay(LocalDate.parse("2026-10-16"), MADE, MADE.minusSeconds(86400), MADE, ImmutableSet.of(item.ref()), ImmutableList.of(item, next),
                ImmutableMap.of(), Optional.of(new AgendaCalendar("used", 5.5, false, ImmutableList.of(new AgendaCalendar.Block("11:00", "12:30")),
                        ImmutableList.of(new AgendaCalendar.Block("12:30", "15:00")))), Optional.of(true), Optional.empty());
        store.save(day);
        store.save(day.withMarks(ImmutableMap.of(next.ref(), AgendaDay.Mark.LESS)));
        entities.flush();
        entities.clear();

        AgendaDay kept = store.find(LocalDate.parse("2026-10-16")).orElseThrow();
        assertThat(kept).isEqualTo(day.withMarks(ImmutableMap.of(next.ref(), AgendaDay.Mark.LESS)));
        // A mark frees or takes a slot, so the next read fills again.
        assertThat(kept.filledAt()).isEqualTo(Instant.EPOCH);
        assertThat(store.find(LocalDate.parse("2026-10-15"))).isEmpty();
    }

    @Test
    void listsTheNewestDaysFirstAndDropsOldDays()
    {
        for (String date : ImmutableList.of("2026-10-13", "2026-10-15", "2026-10-14")) {
            store.save(new AgendaDay(LocalDate.parse(date), MADE, MADE, MADE, ImmutableSet.of(), ImmutableList.of(), ImmutableMap.of(), Optional.empty(), Optional.empty(),
                    Optional.empty()));
        }
        entities.flush();
        entities.clear();

        assertThat(store.recent(2)).extracting(AgendaDay::day).containsExactly(LocalDate.parse("2026-10-15"), LocalDate.parse("2026-10-14"));

        store.deleteBefore(LocalDate.parse("2026-10-15"));
        entities.flush();
        entities.clear();

        assertThat(store.recent(5)).extracting(AgendaDay::day).containsExactly(LocalDate.parse("2026-10-15"));
    }
}
