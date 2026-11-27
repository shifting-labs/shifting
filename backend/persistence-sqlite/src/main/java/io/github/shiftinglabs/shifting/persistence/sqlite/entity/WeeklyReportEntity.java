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
package io.github.shiftinglabs.shifting.persistence.sqlite.entity;

import io.github.shiftinglabs.shifting.core.domain.WeeklyReport;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "weekly_report")
public class WeeklyReportEntity
{
    // The week's Monday as yyyy-MM-dd, which sorts as the dates do.
    @Id
    @Column(name = "week")
    private String week;

    // Issues live in the JSON rather than an enum column, so a new one never meets an old CHECK constraint.
    @Column(name = "report", nullable = false, columnDefinition = "TEXT")
    @JdbcTypeCode(SqlTypes.JSON)
    private WeeklyReport report;

    public WeeklyReportEntity() {}

    public static WeeklyReportEntity of(WeeklyReport report)
    {
        WeeklyReportEntity entity = new WeeklyReportEntity();
        entity.week = report.week().toString();
        entity.report = report;
        return entity;
    }

    public WeeklyReport toDomain()
    {
        return report;
    }
}
