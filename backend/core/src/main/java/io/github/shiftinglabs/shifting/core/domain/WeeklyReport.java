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
package io.github.shiftinglabs.shifting.core.domain;

import com.google.common.collect.ImmutableList;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static com.google.common.base.Preconditions.checkArgument;
import static java.util.Objects.requireNonNull;
import static java.util.Objects.requireNonNullElse;

/**
 * A day's, a week's or a month's status update for the user's team, as the user last saved it. The app only keeps it; the user copies it to share it.
 *
 * @param span whether it reports a day, a week or a month
 * @param week the span's first day: the day, the week's Monday or the month's first; named for the week, the only span reports first had
 * @param text the report as Markdown, as last saved
 * @param drafted the report as the app drafted it, so the user's changes show
 * @param summary the bullet points the Assistant drafted; empty while it writes, or when it drafted none
 * @param issue why the Assistant drafted no summary
 * @param drafting whether the Assistant is still writing the summary
 * @param people the logins the report names, which the Calendar shows with their avatars
 */
public record WeeklyReport(Span span, LocalDate week, String text, String drafted, Optional<String> summary, Optional<Issue> issue, boolean drafting, List<String> people,
        Instant draftedAt, Instant savedAt)
{
    public enum Span
    {
        DAY, WEEK, MONTH;

        /** The first day of the span that holds {@code day}. */
        public LocalDate start(LocalDate day)
        {
            return switch (this) {
                case DAY -> day;
                case WEEK -> day.with(DayOfWeek.MONDAY);
                case MONTH -> day.withDayOfMonth(1);
            };
        }

        /** The span's last day, from its first. */
        public LocalDate end(LocalDate start)
        {
            return switch (this) {
                case DAY -> start;
                case WEEK -> start.plusDays(6);
                case MONTH -> start.withDayOfMonth(start.lengthOfMonth());
            };
        }
    }

    public enum Issue
    {
        /** No model is signed in to draft with. */
        NO_MODEL,
        FAILED
    }

    public WeeklyReport
    {
        // Reports saved before day and month reports existed name no span.
        span = requireNonNullElse(span, Span.WEEK);
        requireNonNull(week, "week is null");
        checkArgument(span.start(week).equals(week), "A report starts on its span's first day");
        requireNonNull(text, "text is null");
        requireNonNull(drafted, "drafted is null");
        requireNonNull(summary, "summary is null");
        requireNonNull(issue, "issue is null");
        people = ImmutableList.copyOf(people);
        requireNonNull(draftedAt, "draftedAt is null");
        requireNonNull(savedAt, "savedAt is null");
    }
}
