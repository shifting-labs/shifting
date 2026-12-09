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
package io.github.shiftinglabs.shifting.core.store;

import io.github.shiftinglabs.shifting.core.domain.WeeklyReport;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

public interface WeeklyReportStore
{
    /** Saves a span's report, replacing the one saved for that span before. */
    void save(WeeklyReport report);

    Optional<WeeklyReport> find(WeeklyReport.Span span, LocalDate start);

    /** The reports of the weeks that start from {@code first} to {@code last}, oldest first; no day's or month's. */
    List<WeeklyReport> between(LocalDate first, LocalDate last);
}
