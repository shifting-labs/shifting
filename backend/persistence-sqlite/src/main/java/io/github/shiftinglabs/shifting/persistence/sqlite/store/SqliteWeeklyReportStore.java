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

import io.github.shiftinglabs.shifting.core.domain.WeeklyReport;
import io.github.shiftinglabs.shifting.core.store.WeeklyReportStore;
import io.github.shiftinglabs.shifting.persistence.sqlite.entity.WeeklyReportEntity;
import io.github.shiftinglabs.shifting.persistence.sqlite.repository.WeeklyReportJpaRepository;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static java.util.Objects.requireNonNull;

@Repository
public class SqliteWeeklyReportStore
        implements WeeklyReportStore
{
    private final WeeklyReportJpaRepository reports;

    public SqliteWeeklyReportStore(WeeklyReportJpaRepository reports)
    {
        this.reports = requireNonNull(reports, "reports is null");
    }

    @Override
    @Transactional
    public void save(WeeklyReport report)
    {
        reports.save(WeeklyReportEntity.of(report));
    }

    @Override
    public Optional<WeeklyReport> find(WeeklyReport.Span span, LocalDate start)
    {
        return reports.findById(WeeklyReportEntity.key(span, start)).map(WeeklyReportEntity::toDomain);
    }

    @Override
    public List<WeeklyReport> between(LocalDate first, LocalDate last)
    {
        return reports.findByWeekBetweenOrderByWeek(first.toString(), last.toString()).stream().map(WeeklyReportEntity::toDomain).collect(toImmutableList());
    }
}
