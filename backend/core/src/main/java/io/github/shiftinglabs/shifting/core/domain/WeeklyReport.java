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

/**
 * One week's status update for the user's team, as the user last saved it. The app only keeps it; the user copies it to share it.
 *
 * @param week the week's Monday
 * @param text the report as Markdown, as last saved
 * @param drafted the report as the app drafted it, so the user's changes show
 * @param summary the sentences the Assistant drafted; empty while it writes, or when it drafted none
 * @param issue why the Assistant drafted no summary
 * @param drafting whether the Assistant is still writing the summary
 * @param people the logins the report names, which the Calendar shows with their avatars
 */
public record WeeklyReport(LocalDate week, String text, String drafted, Optional<String> summary, Optional<Issue> issue, boolean drafting, List<String> people,
        Instant draftedAt, Instant savedAt)
{
    public enum Issue
    {
        /** No model is signed in to draft with. */
        NO_MODEL,
        FAILED
    }

    public WeeklyReport
    {
        requireNonNull(week, "week is null");
        checkArgument(week.getDayOfWeek() == DayOfWeek.MONDAY, "A report's week starts on a Monday");
        requireNonNull(text, "text is null");
        requireNonNull(drafted, "drafted is null");
        requireNonNull(summary, "summary is null");
        requireNonNull(issue, "issue is null");
        people = ImmutableList.copyOf(people);
        requireNonNull(draftedAt, "draftedAt is null");
        requireNonNull(savedAt, "savedAt is null");
    }
}
