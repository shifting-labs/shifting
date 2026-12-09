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
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.agent.core.AgentMetrics;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskDefaults;
import io.github.shiftinglabs.shifting.agent.core.RepositoryIdentity;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.AgentPermissionPolicy;
import io.github.shiftinglabs.shifting.app.agenda.AgendaService;
import io.github.shiftinglabs.shifting.app.service.credentials.CredentialService;
import io.github.shiftinglabs.shifting.app.service.done.DoneService;
import io.github.shiftinglabs.shifting.core.domain.Activity;
import io.github.shiftinglabs.shifting.core.domain.AgendaCalendar;
import io.github.shiftinglabs.shifting.core.domain.AgendaDay;
import io.github.shiftinglabs.shifting.core.domain.CommitDay;
import io.github.shiftinglabs.shifting.core.domain.DoneActivity;
import io.github.shiftinglabs.shifting.core.domain.DoneItem;
import io.github.shiftinglabs.shifting.core.domain.Gain;
import io.github.shiftinglabs.shifting.core.domain.GainRecord;
import io.github.shiftinglabs.shifting.core.domain.LessonDraft;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.domain.RepoRef;
import io.github.shiftinglabs.shifting.core.domain.TeamActivityEvent;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.store.ActivityStore;
import io.github.shiftinglabs.shifting.core.store.AgendaStore;
import io.github.shiftinglabs.shifting.core.store.CommitDayStore;
import io.github.shiftinglabs.shifting.core.store.GainStore;
import io.github.shiftinglabs.shifting.core.store.LessonDraftStore;
import io.github.shiftinglabs.shifting.core.store.PullRequestStore;
import io.github.shiftinglabs.shifting.core.store.TeamActivityStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import org.junit.jupiter.api.Test;
import org.mockito.MockMakers;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static io.github.shiftinglabs.shifting.agent.core.AgentTaskFixtures.created;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class TestCalendarService
{
    private static final Instant NOW = Instant.parse("2026-11-20T09:00:00Z");
    private static final ZoneId ZONE = ZoneId.systemDefault();
    private static final LocalDate TODAY = LocalDate.ofInstant(NOW, ZONE);

    private final ActivityStore activities = mock(ActivityStore.class);
    private final CommitDayStore commits = mock(CommitDayStore.class);
    private final DoneService done = mock(DoneService.class);
    private final GainStore gains = mock(GainStore.class);
    private final PullRequestStore pullRequests = mock(PullRequestStore.class);
    private final AgentTaskStore tasks = mock(AgentTaskStore.class);
    private final TeamActivityStore team = mock(TeamActivityStore.class);
    private final CredentialService credentials = mock(CredentialService.class);
    private final LessonDraftStore lessons = mock(LessonDraftStore.class);
    private final AgendaStore agenda = mock(AgendaStore.class);
    private final AgendaService agendaService = mock(AgendaService.class);
    private final WorkspaceStore workspaces = mock(WorkspaceStore.class);
    private final CalendarService calendar = new CalendarService(activities, commits, done, gains, pullRequests, tasks, team, credentials, lessons, agenda, agendaService,
            workspaces, Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void countsEachFinishedChangeOnceWithItsAuthorSizeAndAgent()
    {
        LocalDate yesterday = TODAY.minusDays(1);
        TaskId taskId = TaskId.random();
        when(credentials.cachedLogin()).thenReturn(Optional.of("you"));
        when(activities.since(any())).thenReturn(ImmutableList.of(
                activity(Activity.Verb.SHIPPED, yesterday, 10, "owner/repo#12", "Stream large uploads"),
                activity(Activity.Verb.MERGED, yesterday, 11, "owner/repo#12", "Stream large uploads"),
                activity(Activity.Verb.APPROVED, yesterday, 12, "owner/repo#40", "Add per-bucket quotas"),
                activity(Activity.Verb.COMMENTED, yesterday, 13, "owner/repo#40", "Add per-bucket quotas"),
                activity(Activity.Verb.TASK_DONE, yesterday, 14, "task:" + taskId.value(), "Write a regression test"),
                activity(Activity.Verb.LESSON_KEPT, yesterday, 15, "memory:9", "Size limits come before the first byte")));
        PullRequest mine = pullRequest(12, "you", 486, 120);
        PullRequest theirs = pullRequest(40, "sam", 302, 41);
        when(pullRequests.findMergedBetween(any(), any())).thenReturn(ImmutableList.of(mine));
        when(pullRequests.findDashboardVisible()).thenReturn(ImmutableList.of(theirs));
        AgentTask task = created(taskId, Optional.of("ws1"), true, "Write a regression test", AgentLaneId.CLAUDE_CLI, new RepositoryIdentity("owner", "repo"),
                Path.of("/tmp/calendar-task"), AgentTaskDefaults.forPermission(AgentPermissionPolicy.AUTO), NOW.minus(Duration.ofDays(1)))
                .withMetrics(new AgentMetrics(0, 0, 0, Optional.empty(), Duration.ofMinutes(38)), NOW.minus(Duration.ofDays(1)));
        when(tasks.find(taskId)).thenReturn(Optional.of(task));

        CalendarService.Day day = calendar.days(yesterday, yesterday).days().getFirst();

        assertThat(day.old()).isFalse();
        assertThat(day.finished()).extracting(CalendarService.Finished::kind).containsExactly("merged", "approved", "task", "lesson");
        CalendarService.Finished merged = day.finished().getFirst();
        assertThat(merged.author()).contains("you");
        assertThat(merged.additions()).contains(486);
        assertThat(merged.deletions()).contains(120);
        CalendarService.Finished approved = day.finished().get(1);
        assertThat(approved.author()).contains("sam");
        assertThat(approved.subject()).contains("owner/repo#40");
        CalendarService.Finished taskRow = day.finished().get(2);
        assertThat(taskRow.agent()).contains("Claude");
        assertThat(taskRow.minutes()).contains(38L);
        assertThat(taskRow.workspaceId()).contains("ws1");
        // Days before today never ask the host again.
        verify(done, never()).done(any(), any());
    }

    @Test
    void aChangeKeepsOneRowADayAtTheFurthestStepItReached()
    {
        LocalDate yesterday = TODAY.minusDays(1);
        when(credentials.cachedLogin()).thenReturn(Optional.of("you"));
        when(activities.since(any())).thenReturn(ImmutableList.of(
                activity(Activity.Verb.OPENED, yesterday, 9, "owner/repo#5", "Fix task aliases"),
                activity(Activity.Verb.APPROVED, yesterday, 10, "owner/repo#7", "Avoid passing the version"),
                activity(Activity.Verb.SHIPPED, yesterday, 11, "owner/repo#5", "Fix task aliases"),
                activity(Activity.Verb.PICK_FINISHED, yesterday, 11, "owner/repo#5", "Fix task aliases"),
                activity(Activity.Verb.MERGED, yesterday, 12, "owner/repo#7", "Avoid passing the version"),
                activity(Activity.Verb.APPROVED, yesterday, 13, "owner/repo#8", "Pin the runner image")));
        when(pullRequests.findMergedBetween(any(), any())).thenReturn(ImmutableList.of());
        when(pullRequests.findDashboardVisible()).thenReturn(ImmutableList.of());

        List<CalendarService.Finished> finished = calendar.days(yesterday, yesterday).days().getFirst().finished();

        assertThat(finished).extracting(row -> row.kind() + " " + row.subject().orElseThrow()).containsExactly("merged owner/repo#5", "merged owner/repo#7",
                "approved owner/repo#8");
        assertThat(finished.getFirst().at()).contains(yesterday.atTime(11, 0).atZone(ZONE).toInstant());
    }

    @Test
    void todayAddsWhatTheHostFinishedSinceTheLedgersDailyRead()
    {
        when(credentials.cachedLogin()).thenReturn(Optional.of("you"));
        when(activities.since(any())).thenReturn(ImmutableList.of(activity(Activity.Verb.APPROVED, TODAY, 8, "owner/repo#40", "Add per-bucket quotas")));
        when(pullRequests.findMergedBetween(any(), any())).thenReturn(ImmutableList.of());
        when(pullRequests.findDashboardVisible()).thenReturn(ImmutableList.of());
        when(workspaces.findAll()).thenReturn(ImmutableList.of());
        Instant merged = TODAY.atTime(8, 30).atZone(ZONE).toInstant();
        when(done.done(TODAY, TODAY)).thenReturn(new DoneActivity(ImmutableList.of(
                DoneItem.github(DoneItem.Kind.APPROVED, "Add per-bucket quotas", "owner/repo", 40, merged),
                DoneItem.github(DoneItem.Kind.MERGED, "Lower GC concurrency", "owner/repo", 41, merged)), ImmutableList.of(), true));

        CalendarService.Day day = calendar.days(TODAY, TODAY).days().getFirst();

        assertThat(day.finished()).extracting(CalendarService.Finished::title).containsExactlyInAnyOrder("Add per-bucket quotas", "Lower GC concurrency");
        assertThat(day.events()).isEmpty();
        assertThat(day.recap()).isEmpty();
    }

    @Test
    void eachDayCountsItsCommitsAndTheTasksStartedWithTodaysCommitsReadLive()
    {
        LocalDate yesterday = TODAY.minusDays(1);
        when(activities.since(any())).thenReturn(ImmutableList.of());
        when(pullRequests.findMergedBetween(any(), any())).thenReturn(ImmutableList.of());
        when(pullRequests.findDashboardVisible()).thenReturn(ImmutableList.of());
        when(gains.all()).thenReturn(ImmutableList.of());
        Workspace workspace = mock(Workspace.class, withSettings().mockMaker(MockMakers.INLINE));
        when(workspace.id()).thenReturn("ws1");
        when(workspace.monitoredRepository()).thenReturn(RepoRef.of("owner", "repo"));
        when(workspaces.findAll()).thenReturn(ImmutableList.of(workspace));
        Instant morning = yesterday.atTime(9, 0).atZone(ZONE).toInstant();
        when(tasks.listByWorkspace("ws1")).thenReturn(ImmutableList.of(task(true, morning), task(true, morning.plusSeconds(3600)), task(false, morning),
                task(true, morning.minus(Duration.ofDays(1)))));
        // The ledger's morning read saw one commit today; the live read since has four.
        when(commits.between(yesterday, TODAY)).thenReturn(ImmutableList.of(new CommitDay(yesterday, "owner/repo", 5), new CommitDay(yesterday, "owner/lib", 2),
                new CommitDay(TODAY, "owner/repo", 1)));
        when(done.done(TODAY, TODAY)).thenReturn(new DoneActivity(ImmutableList.of(), ImmutableList.of(new CommitDay(TODAY, "owner/repo", 4)), true));

        List<CalendarService.Day> days = calendar.days(yesterday, TODAY).days();

        assertThat(days).extracting(CalendarService.Day::commits).containsExactly(7, 4);
        assertThat(days).extracting(CalendarService.Day::tasksStarted).containsExactly(2, 0);
    }

    @Test
    void aFailedLiveReadKeepsTodaysStoredCommits()
    {
        when(activities.since(any())).thenReturn(ImmutableList.of());
        when(pullRequests.findMergedBetween(any(), any())).thenReturn(ImmutableList.of());
        when(pullRequests.findDashboardVisible()).thenReturn(ImmutableList.of());
        when(commits.between(TODAY, TODAY)).thenReturn(ImmutableList.of(new CommitDay(TODAY, "owner/repo", 3)));
        when(done.done(TODAY, TODAY)).thenThrow(new IllegalStateException("offline"));

        assertThat(calendar.days(TODAY, TODAY).days().getFirst().commits()).isEqualTo(3);
    }

    @Test
    void aDayOlderThanTheLedgerShowsItsFinishedWorkWithItsSizeAndItsLessons()
    {
        LocalDate old = TODAY.minusDays(120);
        Instant noon = old.atTime(12, 0).atZone(ZONE).toInstant();
        when(activities.since(any())).thenReturn(ImmutableList.of());
        when(pullRequests.findMergedBetween(any(), any())).thenReturn(ImmutableList.of());
        when(pullRequests.findDashboardVisible()).thenReturn(ImmutableList.of());
        when(gains.all()).thenReturn(ImmutableList.of(
                record(Gain.Kind.SHIPPED, noon, "owner/repo#7", "Remove the v1 upload endpoint", Optional.of(new Gain.Facts(915, 2, 1, 0))),
                record(Gain.Kind.LEARNED, noon.plusSeconds(60), "memory:3", "Ask for the failing log first", Optional.empty()),
                record(Gain.Kind.ASKED, noon.plusSeconds(120), "owner/repo#8", "A question someone asked", Optional.empty()),
                record(Gain.Kind.SHIPPED, noon.plus(Duration.ofDays(1)), "owner/repo#9", "The next day", Optional.empty())));

        CalendarService.Day day = calendar.days(old, old).days().getFirst();

        assertThat(day.old()).isTrue();
        assertThat(day.finished()).extracting(CalendarService.Finished::kind).containsExactly("finished", "lesson");
        assertThat(day.finished().getFirst().changedLines()).contains(915);
        assertThat(day.finished().getFirst().subject()).isEmpty();
        assertThat(day.recap()).isEmpty();
    }

    @Test
    void aPastDayShowsWhatOtherPeopleDidOnTheUsersOwnChangesOncePerPersonAndKind()
    {
        LocalDate yesterday = TODAY.minusDays(1);
        when(credentials.cachedLogin()).thenReturn(Optional.of("you"));
        when(credentials.configuredHostingAccountId()).thenReturn(Optional.of(5L));
        when(activities.since(any())).thenReturn(ImmutableList.of());
        when(pullRequests.findMergedBetween(any(), any())).thenReturn(ImmutableList.of());
        when(pullRequests.findDashboardVisible()).thenReturn(ImmutableList.of());
        when(gains.all()).thenReturn(ImmutableList.of());
        when(team.findSince(anyLong(), any())).thenReturn(ImmutableList.of(
                event("1", TeamActivityEvent.Kind.PR_REVIEW_COMMENT, "riley", yesterday, 9, "you"),
                event("2", TeamActivityEvent.Kind.PR_REVIEW_COMMENT, "riley", yesterday, 10, "you"),
                event("3", TeamActivityEvent.Kind.PR_REVIEWED, "sam", yesterday, 11, "you"),
                event("4", TeamActivityEvent.Kind.PR_COMMENT, "you", yesterday, 12, "you"),
                event("5", TeamActivityEvent.Kind.PR_COMMENT, "riley", yesterday, 13, "sam"),
                event("6", TeamActivityEvent.Kind.REVIEW_REQUESTED, "sam", yesterday, 14, "you")));

        CalendarService.Day day = calendar.days(yesterday, yesterday).days().getFirst();

        assertThat(day.events()).extracting(event -> event.kind() + " by " + event.actor()).containsExactly("comment by riley", "reviewed by sam");
        assertThat(day.events().getFirst().at()).isEqualTo(yesterday.atTime(10, 0).atZone(ZONE).toInstant());
        assertThat(day.events()).noneMatch(CalendarService.Event::issue);
    }

    @Test
    void aPastDayRecapsTheAreasItGrewItsLessonAndTheWorthAnswer()
    {
        LocalDate yesterday = TODAY.minusDays(1);
        Instant noon = yesterday.atTime(12, 0).atZone(ZONE).toInstant();
        when(activities.since(any())).thenReturn(ImmutableList.of());
        when(pullRequests.findMergedBetween(any(), any())).thenReturn(ImmutableList.of());
        when(pullRequests.findDashboardVisible()).thenReturn(ImmutableList.of());
        when(gains.all()).thenReturn(ImmutableList.of(
                record(Gain.Kind.SHIPPED, noon.minus(Duration.ofDays(3)), "owner/repo#1", "Earlier work", Optional.empty()),
                record(Gain.Kind.SHIPPED, noon, "owner/repo#2", "Stream large uploads", Optional.empty())));
        when(lessons.find(yesterday)).thenReturn(Optional.of(new LessonDraft(yesterday, noon, "owner/repo#2", "Stream large uploads", "owner/repo", Optional.empty(),
                "Streaming uploads need a size limit first", LessonDraft.State.DRAFTED, Optional.empty())));
        when(agenda.find(yesterday)).thenReturn(Optional.of(new AgendaDay(yesterday, noon, noon, noon, ImmutableSet.of(), ImmutableList.of(), ImmutableMap.of(),
                Optional.empty(), Optional.of(true), Optional.empty())));

        CalendarService.Recap recap = calendar.days(yesterday, yesterday).days().getFirst().recap().orElseThrow();

        assertThat(recap.grew()).extracting(CalendarService.Grew::area).containsExactly("owner/repo:plugin/storage");
        assertThat(recap.grew().getFirst().added()).isPositive();
        assertThat(recap.lesson()).contains("Streaming uploads need a size limit first");
        assertThat(recap.worth()).contains(true);
    }

    @Test
    void busyTimesStartAtTodayAndSpansStayWithinSixWeeks()
    {
        AgendaCalendar used = new AgendaCalendar("used", 1, false, ImmutableList.of(new AgendaCalendar.Block("09:30", "10:30")), ImmutableList.of());
        when(agendaService.busy(TODAY, TODAY.plusDays(2))).thenReturn(ImmutableMap.of(TODAY, used, TODAY.plusDays(1), used, TODAY.plusDays(2), used));

        CalendarService.Busy busy = calendar.busy(TODAY.minusDays(4), TODAY.plusDays(2));

        assertThat(busy.days()).containsOnlyKeys(TODAY.toString(), TODAY.plusDays(1).toString(), TODAY.plusDays(2).toString());
        assertThat(calendar.busy(TODAY.minusDays(9), TODAY.minusDays(3)).days()).isEmpty();
        // A month grid reaches past what one calendar read covers; the days beyond it go unread.
        calendar.busy(TODAY, TODAY.plusDays(40));
        verify(agendaService).busy(TODAY, TODAY.plusDays(30));
        assertThatThrownBy(() -> calendar.days(TODAY.minusDays(42), TODAY)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> calendar.days(TODAY, TODAY.minusDays(1))).isInstanceOf(IllegalArgumentException.class);
    }

    private static AgentTask task(boolean interactive, Instant createdAt)
    {
        return created(TaskId.random(), Optional.of("ws1"), interactive, "Task", AgentLaneId.CODEX_CLI, new RepositoryIdentity("owner", "repo"), Path.of("/tmp/calendar-task"),
                AgentTaskDefaults.forPermission(AgentPermissionPolicy.AUTO), createdAt);
    }

    private static Activity activity(Activity.Verb verb, LocalDate day, int hour, String subject, String title)
    {
        Instant at = day.atTime(hour, 0).atZone(ZONE).toInstant();
        Optional<String> repository = subject.contains("#") ? Optional.of(subject.substring(0, subject.indexOf('#'))) : Optional.of("owner/repo");
        return new Activity(verb + ":" + subject + "@" + day, at, verb, repository, subject, title);
    }

    private static PullRequest pullRequest(int number, String author, int additions, int deletions)
    {
        PullRequest pr = mock(PullRequest.class, withSettings().mockMaker(MockMakers.INLINE));
        when(pr.repo()).thenReturn("owner/repo");
        when(pr.number()).thenReturn(number);
        when(pr.author()).thenReturn(author);
        when(pr.additions()).thenReturn(additions);
        when(pr.deletions()).thenReturn(deletions);
        return pr;
    }

    private static GainRecord record(Gain.Kind kind, Instant at, String subject, String title, Optional<Gain.Facts> facts)
    {
        return new GainRecord("owner/repo:plugin/storage", new Gain(kind, at, subject, title, Optional.of("owner/repo"), 30, facts, Optional.empty()));
    }

    private static TeamActivityEvent event(String id, TeamActivityEvent.Kind kind, String actor, LocalDate day, int hour, String subjectAuthor)
    {
        return new TeamActivityEvent(id, kind, 7, actor, "owner/repo", 12, "Stream large uploads", "https://github.com/owner/repo/pull/12",
                day.atTime(hour, 0).atZone(ZONE).toInstant(), Optional.of(9L), Optional.of(subjectAuthor), TeamActivityEvent.Source.REPOSITORY, ImmutableList.of());
    }
}
