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
import io.github.shiftinglabs.shifting.core.domain.WeeklyReport;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class TestSqliteWeeklyReportStore
        extends AbstractTestTransactionalSqliteStore
{
    private static final Instant THURSDAY = Instant.parse("2026-11-19T10:12:00Z");

    @Autowired
    private SqliteWeeklyReportStore store;

    @Test
    void keepsEachWeeksLastSavedReport()
    {
        LocalDate week = LocalDate.parse("2026-11-16");
        WeeklyReport drafting = new WeeklyReport(week, "# Week of 16–20 Nov, so far\n", "# Week of 16–20 Nov, so far\n", Optional.empty(), Optional.empty(), true,
                ImmutableList.of("sam"), THURSDAY, THURSDAY);
        WeeklyReport edited = new WeeklyReport(week, "# Week of 16–20 Nov, so far\n\nShipped two fixes.\n", "# Week of 16–20 Nov, so far\n", Optional.empty(),
                Optional.of(WeeklyReport.Issue.FAILED), false, ImmutableList.of("sam"), THURSDAY, THURSDAY.plusSeconds(120));
        WeeklyReport earlier = new WeeklyReport(LocalDate.parse("2026-10-12"), "# Week of 12–16 Oct\n", "# Week of 12–16 Oct\n", Optional.of("Shipped retries."),
                Optional.empty(), false, ImmutableList.of(), THURSDAY.minusSeconds(86_400 * 34), THURSDAY.minusSeconds(86_400 * 34));

        store.save(drafting);
        assertThat(store.find(week)).contains(drafting);
        store.save(edited);
        store.save(earlier);

        assertThat(store.find(week)).contains(edited);
        assertThat(store.find(LocalDate.parse("2026-11-09"))).isEmpty();
        assertThat(store.between(LocalDate.parse("2026-10-01"), LocalDate.parse("2026-11-30"))).containsExactly(earlier, edited);
        assertThat(store.between(LocalDate.parse("2026-11-01"), LocalDate.parse("2026-11-16"))).containsExactly(edited);
    }
}
