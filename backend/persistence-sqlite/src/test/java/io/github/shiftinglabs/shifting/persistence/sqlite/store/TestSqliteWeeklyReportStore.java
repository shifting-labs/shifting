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
import io.github.shiftinglabs.shifting.persistence.sqlite.NativeSql;
import jakarta.persistence.EntityManager;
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

    @Autowired
    private EntityManager entities;

    @Test
    void keepsEachWeeksLastSavedReport()
    {
        LocalDate week = LocalDate.parse("2026-11-16");
        WeeklyReport drafting = new WeeklyReport(WeeklyReport.Span.WEEK, week, "# Week of 16–20 Nov, so far\n", "# Week of 16–20 Nov, so far\n", Optional.empty(),
                Optional.empty(), true, ImmutableList.of("sam"), THURSDAY, THURSDAY);
        WeeklyReport edited = new WeeklyReport(WeeklyReport.Span.WEEK, week, "# Week of 16–20 Nov, so far\n\nShipped two fixes.\n", "# Week of 16–20 Nov, so far\n",
                Optional.empty(), Optional.of(WeeklyReport.Issue.FAILED), false, ImmutableList.of("sam"), THURSDAY, THURSDAY.plusSeconds(120));
        WeeklyReport earlier = new WeeklyReport(WeeklyReport.Span.WEEK, LocalDate.parse("2026-10-12"), "# Week of 12–16 Oct\n", "# Week of 12–16 Oct\n",
                Optional.of("Shipped retries."), Optional.empty(), false, ImmutableList.of(), THURSDAY.minusSeconds(86_400 * 34), THURSDAY.minusSeconds(86_400 * 34));

        store.save(drafting);
        assertThat(store.find(WeeklyReport.Span.WEEK, week)).contains(drafting);
        store.save(edited);
        store.save(earlier);

        assertThat(store.find(WeeklyReport.Span.WEEK, week)).contains(edited);
        assertThat(store.find(WeeklyReport.Span.WEEK, LocalDate.parse("2026-11-09"))).isEmpty();
        assertThat(store.between(LocalDate.parse("2026-10-01"), LocalDate.parse("2026-11-30"))).containsExactly(earlier, edited);
        assertThat(store.between(LocalDate.parse("2026-11-01"), LocalDate.parse("2026-11-16"))).containsExactly(edited);
    }

    @Test
    void keepsADaysAndAMonthsReportApartFromTheWeeks()
    {
        LocalDate monday = LocalDate.parse("2026-11-16");
        WeeklyReport day = report(WeeklyReport.Span.DAY, monday, "# Mon 16 Nov\n");
        WeeklyReport month = report(WeeklyReport.Span.MONTH, LocalDate.parse("2026-11-01"), "# November 2026, so far\n");
        WeeklyReport week = report(WeeklyReport.Span.WEEK, monday, "# Week of 16–20 Nov, so far\n");
        store.save(day);
        store.save(month);
        store.save(week);

        assertThat(store.find(WeeklyReport.Span.DAY, monday)).contains(day);
        assertThat(store.find(WeeklyReport.Span.MONTH, LocalDate.parse("2026-11-01"))).contains(month);
        assertThat(store.find(WeeklyReport.Span.WEEK, monday)).contains(week);
        assertThat(store.between(LocalDate.parse("2026-11-01"), LocalDate.parse("2026-11-30"))).containsExactly(week);

        // A week's report saved before reports had spans names none, and reads as the week it is.
        assertThat(NativeSql.update(entities, "UPDATE weekly_report SET report = json_remove(report, '$.span') WHERE week = '2026-11-16'")).isEqualTo(1);
        entities.clear();
        assertThat(store.find(WeeklyReport.Span.WEEK, monday)).contains(week);
    }

    private static WeeklyReport report(WeeklyReport.Span span, LocalDate start, String text)
    {
        return new WeeklyReport(span, start, text, text, Optional.of("- Shipped retries."), Optional.empty(), false, ImmutableList.of(), THURSDAY, THURSDAY);
    }
}
