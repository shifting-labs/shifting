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
package io.github.shiftinglabs.shifting.app.calendar;

import com.google.common.collect.ImmutableList;
import com.google.common.util.concurrent.MoreExecutors;
import io.github.shiftinglabs.shifting.app.agenda.AgendaSchedule;
import io.github.shiftinglabs.shifting.app.agenda.AgendaSettings;
import io.github.shiftinglabs.shifting.app.service.ai.TextOnlyHelper;
import io.github.shiftinglabs.shifting.app.service.credentials.CredentialService;
import io.github.shiftinglabs.shifting.app.service.settings.AgentModelSetting;
import io.github.shiftinglabs.shifting.app.service.settings.AgentSkillService;
import io.github.shiftinglabs.shifting.app.service.settings.SetupSettingsService;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.domain.PullRequestDetail;
import io.github.shiftinglabs.shifting.core.domain.Reminder;
import io.github.shiftinglabs.shifting.core.domain.WeeklyReport;
import io.github.shiftinglabs.shifting.core.domain.WeeklyReport.Span;
import io.github.shiftinglabs.shifting.core.domain.WorkItem;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.store.PullRequestStore;
import io.github.shiftinglabs.shifting.core.store.WeeklyReportStore;
import io.github.shiftinglabs.shifting.core.store.WorkItemStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockMakers;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.concurrent.ExecutorService;
import java.util.stream.IntStream;

import static java.util.stream.Collectors.joining;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class TestWeeklyReports
{
    private static final LocalDate MONDAY = LocalDate.parse("2026-11-16");
    private static final LocalDate THURSDAY = LocalDate.parse("2026-11-19");
    private static final Instant NOW = Instant.parse("2026-11-19T12:00:00Z");
    private static final String SUMMARY = "- Shipped the content-addressed layout.\n- Reviewed two changes for sam and riley.";

    private final CalendarService calendar = mock(CalendarService.class);
    private final CalendarMeetings meetings = mock(CalendarMeetings.class);
    private final ReminderService reminders = mock(ReminderService.class);
    private final PullRequestStore pullRequests = mock(PullRequestStore.class);
    private final WorkspaceStore workspaces = mock(WorkspaceStore.class);
    private final WorkItemStore workItems = mock(WorkItemStore.class);
    private final CredentialService credentials = mock(CredentialService.class);
    private final AgendaSettings agenda = mock(AgendaSettings.class);
    private final SetupSettingsService setup = mock(SetupSettingsService.class);
    private final TextOnlyHelper textOnly = mock(TextOnlyHelper.class);
    private final AgentSkillService skills = mock(AgentSkillService.class);
    private final MemoryReports stored = new MemoryReports();
    private final AgentModelSetting model = mock(AgentModelSetting.class, withSettings().mockMaker(MockMakers.INLINE));

    @BeforeEach
    void setUp()
    {
        when(credentials.cachedLogin()).thenReturn(Optional.of("alex"));
        when(agenda.schedule()).thenReturn(new AgendaSchedule(ImmutableList.of(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY,
                DayOfWeek.FRIDAY), Optional.empty()));
        when(setup.requireUsableDevelopmentAgent()).thenReturn(model);
        when(textOnly.answer(eq(model), anyString(), anyString(), anyString())).thenReturn("```\n" + SUMMARY.replace("- ", "* ") + "\n```");
        when(meetings.meetings(any(), any(), eq(false))).thenReturn(new CalendarMeetings.Meetings(ImmutableList.of(), ImmutableList.of()));
        when(calendar.days(any(), any())).thenReturn(new CalendarService.Range(THURSDAY.toString(), ImmutableList.of()));
        when(calendar.days(MONDAY, THURSDAY)).thenReturn(new CalendarService.Range(THURSDAY.toString(), ImmutableList.of(
                day("2026-11-16", finished("opened", "Move blob storage to a content-addressed layout", "owner/repo#2184", "alex"),
                        finished("reviewed", "Rename StorageBackend.put to write", "owner/repo#2190", "sam"),
                        finished("lesson", "Keep migrations idempotent", "memory:1", "alex")),
                day("2026-11-17", finished("merged", "Move blob storage to a content-addressed layout", "owner/repo#2184", "alex"),
                        finished("approved", "Rename StorageBackend.put to write", "owner/repo#2190", "sam"),
                        finished("merged", "Bump the runner image", "owner/ci-workflows#80", "sam")),
                day("2026-11-18", finished("changes", "Cache the dependency graph between workflow jobs", "owner/ci-workflows#77", "riley")))));
        PullRequest failing = pullRequest(415, "owner/storage-plugins", "Expire snapshots after the retention window", "alex", "2026-11-19T09:00:00Z");
        when(failing.ciStatus()).thenReturn(PullRequestDetail.CiStatus.FAILING);
        PullRequest draft = pullRequest(2203, "owner/repo", "Rebuild the manifest index in the background", "alex", "2026-11-18T09:00:00Z");
        when(draft.draft()).thenReturn(true);
        PullRequest waiting = pullRequest(2180, "owner/repo", "Move retention settings into the repository config", "alex", "2026-11-17T09:00:00Z");
        when(waiting.requestedReviewers()).thenReturn(ImmutableList.of("sam"));
        when(waiting.headPushedAt()).thenReturn(Instant.parse("2026-11-17T12:00:00Z"));
        PullRequest theirs = pullRequest(2199, "owner/repo", "Add per-bucket storage quotas", "riley", "2026-11-19T08:00:00Z");
        PullRequest closed = pullRequest(2170, "owner/repo", "Try a second index format", "alex", "2026-11-19T07:00:00Z");
        when(closed.state()).thenReturn("closed");
        PullRequest reviewed = pullRequest(2190, "owner/repo", "Rename StorageBackend.put to write", "sam", "2026-11-17T10:00:00Z");
        when(pullRequests.findDashboardVisible()).thenReturn(ImmutableList.of(draft, waiting, failing, theirs, closed, reviewed));
        PullRequest shipped = pullRequest(2184, "owner/repo", "Move blob storage", "alex", "2026-11-17T10:00:00Z");
        when(pullRequests.findMergedBetween(any(), any())).thenReturn(ImmutableList.of(shipped));
        Workspace workspace = mock(Workspace.class, withSettings().mockMaker(MockMakers.INLINE));
        when(workspace.id()).thenReturn("ws1");
        when(workspaces.findAll()).thenReturn(ImmutableList.of(workspace));
        List<WorkItem> items = ImmutableList.of(
                workItem("Document the quota headers for plugin authors", WorkItem.State.PLANNED, WorkItem.Priority.NORMAL, "2026-11-01T09:00:00Z"),
                workItem("Release notes for 3.4", WorkItem.State.WORKING, WorkItem.Priority.NORMAL, "2026-11-10T09:00:00Z"),
                workItem("Add a retry budget to registry calls", WorkItem.State.PLANNED, WorkItem.Priority.HIGH, "2026-11-12T09:00:00Z"),
                workItem("Retire the old metrics dashboard", WorkItem.State.DONE, WorkItem.Priority.LOW, "2026-11-02T09:00:00Z"));
        when(workItems.list("ws1")).thenReturn(items);
    }

    @Test
    void writesTheWeeksListsAndSummaryAndKeepsTheUsersChanges()
    {
        WeeklyReports reports = reports(MoreExecutors.newDirectExecutorService(), NOW);

        reports.write(Span.WEEK, MONDAY);

        WeeklyReports.Report written = reports.find(Span.WEEK, MONDAY).orElseThrow();
        assertThat(written.text()).isEqualTo("""
                # Week of 16–20 Nov, so far

                - Shipped the content-addressed layout.
                - Reviewed two changes for sam and riley.

                ## Shipped
                - Move blob storage to a content-addressed layout ([owner/repo#2184](https://github.com/owner/repo/pull/2184))

                ## Reviewed for others
                - Approved: Rename StorageBackend.put to write ([owner/repo#2190](https://github.com/owner/repo/pull/2190), sam)
                - Requested changes: Cache the dependency graph between workflow jobs (owner/ci-workflows#77, riley)

                ## In progress
                - Checks failing: Expire snapshots after the retention window ([owner/storage-plugins#415](https://github.com/owner/storage-plugins/pull/415))
                - Draft: Rebuild the manifest index in the background ([owner/repo#2203](https://github.com/owner/repo/pull/2203))
                - Working on: Release notes for 3.4

                ## Next
                - Move retention settings into the repository config ([owner/repo#2180](https://github.com/owner/repo/pull/2180)), waiting on review from sam since Tue
                - Add a retry budget to registry calls (high priority)
                - Document the quota headers for plugin authors (normal priority)
                """);
        assertThat(written.drafted()).isEqualTo(written.text());
        assertThat(written.summary()).contains(SUMMARY);
        assertThat(written.issue()).isEmpty();
        assertThat(written.drafting()).isFalse();
        assertThat(written.people()).containsExactly("sam", "riley");
        assertThat(written.past()).isFalse();
        ArgumentCaptor<String> prompt = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> instructions = ArgumentCaptor.forClass(String.class);
        verify(textOnly).answer(eq(model), prompt.capture(), instructions.capture(), anyString());
        assertThat(prompt.getValue()).startsWith("The week's record").contains("## Shipped", "Cache the dependency graph between workflow jobs")
                .doesNotContain("Shipped the content-addressed layout.", "In numbers");
        assertThat(instructions.getValue()).startsWith(WeeklyReports.instructions(Span.WEEK)).contains("three or four", "what is in progress or waiting");

        WeeklyReports.Report edited = reports(MoreExecutors.newDirectExecutorService(), NOW.plusSeconds(120))
                .save(Span.WEEK, MONDAY, written.text().replace("riley.", "riley.\n- Most of next week goes to the migration."));
        assertThat(edited.text()).contains("Most of next week goes to the migration.");
        assertThat(edited.drafted()).isEqualTo(written.drafted());
        assertThat(edited.savedAt()).isEqualTo(NOW.plusSeconds(120));
        assertThat(reports.marks(LocalDate.parse("2026-10-26"), LocalDate.parse("2026-11-30"))).containsExactly(new WeeklyReports.Mark("2026-11-16", false));

        // A week from long ago reads as it was written, and a week that ended says so; one that hasn't started can't be written.
        assertThat(reports(MoreExecutors.newDirectExecutorService(), Instant.parse("2026-12-08T12:00:00Z")).find(Span.WEEK, MONDAY).orElseThrow().past()).isTrue();
        // In progress and Next stand as they do now, whichever week the report is for.
        assertThat(reports(MoreExecutors.newDirectExecutorService(), Instant.parse("2026-12-08T12:00:00Z")).write(Span.WEEK, LocalDate.parse("2026-11-30")).text())
                .startsWith("# Week of 30 Nov – 4 Dec\n\n## In progress\n- Checks failing: ");
        assertThatThrownBy(() -> reports.write(Span.WEEK, LocalDate.parse("2026-11-23"))).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("That week hasn't started yet");
        assertThatThrownBy(() -> reports.write(Span.WEEK, THURSDAY)).isInstanceOf(IllegalArgumentException.class).hasMessage("That isn't the first day of a week");
    }

    @Test
    void keepsTheListsWhenNoSummaryCouldBeDrafted()
    {
        doThrow(new IllegalStateException("Sign in to Claude")).when(setup).requireUsableDevelopmentAgent();
        WeeklyReports.Report signedOut = reports(MoreExecutors.newDirectExecutorService(), NOW).write(Span.WEEK, MONDAY);
        assertThat(signedOut.issue()).contains(WeeklyReport.Issue.NO_MODEL);
        assertThat(signedOut.drafting()).isFalse();
        assertThat(signedOut.text()).startsWith("# Week of 16–20 Nov, so far\n\n## Shipped\n");

        doReturn(model).when(setup).requireUsableDevelopmentAgent();
        doThrow(new IllegalStateException("The model timed out")).when(textOnly).answer(eq(model), anyString(), anyString(), anyString());
        WeeklyReports reports = reports(MoreExecutors.newDirectExecutorService(), NOW);
        reports.write(Span.WEEK, MONDAY);
        WeeklyReports.Report failed = reports.find(Span.WEEK, MONDAY).orElseThrow();
        assertThat(failed.issue()).contains(WeeklyReport.Issue.FAILED);
        assertThat(failed.text()).isEqualTo(signedOut.text());

        // While the summary is written, the report can be neither saved nor written again; a run lost to a restart reads as failed.
        WeeklyReports busy = reports(mock(ExecutorService.class), NOW);
        assertThat(busy.write(Span.WEEK, MONDAY).drafting()).isTrue();
        assertThat(busy.marks(MONDAY, MONDAY)).containsExactly(new WeeklyReports.Mark("2026-11-16", true));
        assertThatThrownBy(() -> busy.save(Span.WEEK, MONDAY, "# Mine\n")).isInstanceOf(IllegalArgumentException.class).hasMessage("The summary is still being written");
        assertThatThrownBy(() -> busy.write(Span.WEEK, MONDAY)).isInstanceOf(IllegalArgumentException.class).hasMessage("The summary is still being written");
        WeeklyReports.Report restarted = reports(MoreExecutors.newDirectExecutorService(), NOW).find(Span.WEEK, MONDAY).orElseThrow();
        assertThat(restarted.drafting()).isFalse();
        assertThat(restarted.issue()).contains(WeeklyReport.Issue.FAILED);
    }

    @Test
    void writesADayAndAMonthFromTheirOwnRecord()
    {
        when(calendar.days(THURSDAY, THURSDAY)).thenReturn(new CalendarService.Range(THURSDAY.toString(), ImmutableList.of(new CalendarService.Day("2026-11-19", false,
                ImmutableList.of(finished("merged", "Expire snapshots after the retention window", "owner/storage-plugins#415", "alex")), ImmutableList.of(), Optional.empty(),
                14, 3))));
        // Meetings count once they began and the user didn't decline them; an offset time reads as the same instant.
        when(meetings.meetings(THURSDAY, THURSDAY, false)).thenReturn(new CalendarMeetings.Meetings(ImmutableList.of(
                meeting("2026-11-19T09:00:00Z", "2026-11-19T10:30:00Z", false),
                meeting("2026-11-19T11:00:00+01:00", "2026-11-19T11:30:00+01:00", false),
                meeting("2026-11-19T11:00:00Z", "2026-11-19T12:00:00Z", true),
                meeting("2026-11-19T15:00:00Z", "2026-11-19T16:00:00Z", false)), ImmutableList.of()));
        when(reminders.between(THURSDAY, THURSDAY)).thenReturn(ImmutableList.of(reminder("a", Optional.of(NOW)), reminder("b", Optional.empty())));
        when(textOnly.answer(eq(model), startsWith("The month's record"), anyString(), anyString()))
                .thenReturn(IntStream.rangeClosed(1, 8).mapToObj(index -> index + ". Point " + index).collect(joining("\n")));
        WeeklyReports reports = reports(MoreExecutors.newDirectExecutorService(), NOW);

        reports.write(Span.DAY, THURSDAY);

        WeeklyReports.Report day = reports.find(Span.DAY, THURSDAY).orElseThrow();
        assertThat(day.span()).isEqualTo("day");
        assertThat(day.start()).isEqualTo("2026-11-19");
        // A day says what it did; what is in progress and next belongs to a week's or a month's report.
        assertThat(day.text()).isEqualTo("""
                # Thu 19 Nov, so far

                - Shipped the content-addressed layout.
                - Reviewed two changes for sam and riley.

                ## Shipped
                - Expire snapshots after the retention window ([owner/storage-plugins#415](https://github.com/owner/storage-plugins/pull/415))
                """);
        ArgumentCaptor<String> prompt = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> instructions = ArgumentCaptor.forClass(String.class);
        verify(textOnly).answer(eq(model), prompt.capture(), instructions.capture(), anyString());
        assertThat(prompt.getValue()).startsWith("The day's record").endsWith("\n\nIn numbers: 14 commits; 3 tasks started; 1 reminder done; 2 meetings, 2 h.");
        assertThat(instructions.getValue()).startsWith(WeeklyReports.instructions(Span.DAY)).doesNotContain("in progress");
        assertThat(reports.marks(MONDAY, MONDAY)).isEmpty();

        reports.write(Span.MONTH, LocalDate.parse("2026-11-01"));
        WeeklyReports.Report month = reports.find(Span.MONTH, LocalDate.parse("2026-11-01")).orElseThrow();
        assertThat(month.text()).startsWith("# November 2026, so far\n\n- Point 1\n").contains("- Point 6\n\n## In progress\n").doesNotContain("Point 7");
        assertThat(month.past()).isFalse();
        assertThat(WeeklyReports.instructions(Span.MONTH)).contains("up to six");

        assertThatThrownBy(() -> reports.write(Span.MONTH, THURSDAY)).isInstanceOf(IllegalArgumentException.class).hasMessage("That isn't the first day of a month");
        assertThatThrownBy(() -> reports.write(Span.DAY, THURSDAY.plusDays(1))).isInstanceOf(IllegalArgumentException.class).hasMessage("That day hasn't started yet");
    }

    private WeeklyReports reports(ExecutorService executor, Instant now)
    {
        return new WeeklyReports(calendar, meetings, reminders, pullRequests, workspaces, workItems, credentials, agenda, setup, textOnly, skills, stored,
                Clock.fixed(now, ZoneOffset.UTC), executor);
    }

    private static CalendarMeetings.Meeting meeting(String start, String end, boolean declined)
    {
        return new CalendarMeetings.Meeting("a1|primary", "blue", "p1", "primary", start, "Sync", start, end, false, declined, false, true);
    }

    private static Reminder reminder(String id, Optional<Instant> doneAt)
    {
        return new Reminder(id, "Cut release notes", "", Optional.empty(), NOW.minusSeconds(3600), 0, Reminder.Repeat.NEVER, true, true, Optional.empty(), doneAt);
    }

    private static CalendarService.Day day(String day, CalendarService.Finished... finished)
    {
        return new CalendarService.Day(day, false, ImmutableList.copyOf(finished), ImmutableList.of(), Optional.empty(), 0, 0);
    }

    private static CalendarService.Finished finished(String kind, String title, String subject, String author)
    {
        return new CalendarService.Finished(kind, title, Optional.of(subject), Optional.empty(), Optional.empty(), Optional.of(author), Optional.empty(), Optional.empty(),
                Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty());
    }

    private static PullRequest pullRequest(int number, String repo, String title, String author, String updatedAt)
    {
        PullRequest pr = mock(PullRequest.class, withSettings().mockMaker(MockMakers.INLINE));
        when(pr.repo()).thenReturn(repo);
        when(pr.number()).thenReturn(number);
        when(pr.title()).thenReturn(title);
        when(pr.author()).thenReturn(author);
        when(pr.htmlUrl()).thenReturn("https://github.com/" + repo + "/pull/" + number);
        when(pr.state()).thenReturn("open");
        when(pr.createdAt()).thenReturn(Instant.parse("2026-11-10T09:00:00Z"));
        when(pr.updatedAt()).thenReturn(Instant.parse(updatedAt));
        when(pr.requestedReviewers()).thenReturn(ImmutableList.of());
        when(pr.mine(any())).thenAnswer(invocation -> invocation.<Optional<String>>getArgument(0).map(author::equalsIgnoreCase).orElse(false));
        return pr;
    }

    private static WorkItem workItem(String title, WorkItem.State state, WorkItem.Priority priority, String createdAt)
    {
        WorkItem item = mock(WorkItem.class, withSettings().mockMaker(MockMakers.INLINE));
        when(item.title()).thenReturn(title);
        when(item.state()).thenReturn(state);
        when(item.priority()).thenReturn(priority);
        when(item.createdAt()).thenReturn(Instant.parse(createdAt));
        return item;
    }

    private static final class MemoryReports
            implements WeeklyReportStore
    {
        private final Map<String, WeeklyReport> reports = new TreeMap<>();

        @Override
        public void save(WeeklyReport report)
        {
            reports.put(report.span() + ":" + report.week(), report);
        }

        @Override
        public Optional<WeeklyReport> find(Span span, LocalDate start)
        {
            return Optional.ofNullable(reports.get(span + ":" + start));
        }

        @Override
        public List<WeeklyReport> between(LocalDate first, LocalDate last)
        {
            return new ArrayList<>(reports.values().stream()
                    .filter(report -> report.span() == Span.WEEK && !report.week().isBefore(first) && !report.week().isAfter(last)).toList());
        }
    }
}
