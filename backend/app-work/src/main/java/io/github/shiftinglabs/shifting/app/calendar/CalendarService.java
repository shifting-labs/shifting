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
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.app.activity.ActivityCollector;
import io.github.shiftinglabs.shifting.app.activity.AreaGrowth;
import io.github.shiftinglabs.shifting.app.activity.Growth;
import io.github.shiftinglabs.shifting.app.agenda.AgendaService;
import io.github.shiftinglabs.shifting.app.agent.RunningTask;
import io.github.shiftinglabs.shifting.app.service.credentials.CredentialService;
import io.github.shiftinglabs.shifting.app.service.done.DoneService;
import io.github.shiftinglabs.shifting.core.domain.Activity;
import io.github.shiftinglabs.shifting.core.domain.AgendaCalendar;
import io.github.shiftinglabs.shifting.core.domain.AgendaDay;
import io.github.shiftinglabs.shifting.core.domain.CommitDay;
import io.github.shiftinglabs.shifting.core.domain.DoneActivity;
import io.github.shiftinglabs.shifting.core.domain.Gain;
import io.github.shiftinglabs.shifting.core.domain.GainRecord;
import io.github.shiftinglabs.shifting.core.domain.LessonDraft;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableMap.toImmutableMap;
import static java.util.Comparator.comparing;
import static java.util.Comparator.comparingInt;
import static java.util.Objects.requireNonNull;
import static java.util.stream.Collectors.groupingBy;

/**
 * Any span of days as the Calendar page shows it, read from what Shifting already keeps: what the user finished, what other people
 * did on the user's own changes, and a past day's recap. Only today asks the host again, so today counts what Done counted.
 */
@Service
public class CalendarService
{
    /** Six weeks, the most a month grid shows. */
    public static final int MAXIMUM_DAYS = 42;

    private static final Logger log = LoggerFactory.getLogger(CalendarService.class);
    private static final Map<Activity.Verb, String> KINDS = ImmutableMap.<Activity.Verb, String>builder()
            .put(Activity.Verb.SHIPPED, "merged")
            .put(Activity.Verb.MERGED, "merged")
            .put(Activity.Verb.APPROVED, "approved")
            .put(Activity.Verb.CHANGES_REQUESTED, "changes")
            .put(Activity.Verb.REVIEWED, "reviewed")
            .put(Activity.Verb.OPENED, "opened")
            .put(Activity.Verb.CLOSED, "closed")
            .put(Activity.Verb.TASK_DONE, "task")
            .put(Activity.Verb.WORK_DONE, "work")
            .put(Activity.Verb.PICK_FINISHED, "pick")
            .put(Activity.Verb.LESSON_KEPT, "lesson")
            .buildOrThrow();
    // How far a change got, the furthest first; a change keeps one row a day, at the furthest of these it reached.
    private static final List<String> STEPS = ImmutableList.of("merged", "closed", "approved", "changes", "reviewed", "opened", "pick");
    // The user's own changes: the row names the user when the stored change doesn't name its author.
    private static final Set<Activity.Verb> OWN = ImmutableSet.of(Activity.Verb.SHIPPED, Activity.Verb.OPENED);
    private static final Map<TeamActivityEvent.Kind, String> EVENTS = ImmutableMap.of(
            TeamActivityEvent.Kind.PR_REVIEWED, "reviewed",
            TeamActivityEvent.Kind.PR_COMMENT, "comment",
            TeamActivityEvent.Kind.PR_REVIEW_COMMENT, "comment",
            TeamActivityEvent.Kind.ISSUE_COMMENT, "comment",
            TeamActivityEvent.Kind.PR_MERGED, "merged",
            TeamActivityEvent.Kind.ISSUE_CLOSED, "closed");

    private final ActivityStore activities;
    private final CommitDayStore commits;
    private final DoneService done;
    private final GainStore gains;
    private final PullRequestStore pullRequests;
    private final AgentTaskStore tasks;
    private final TeamActivityStore team;
    private final CredentialService credentials;
    private final LessonDraftStore lessons;
    private final AgendaStore agenda;
    private final AgendaService agendaService;
    private final WorkspaceStore workspaces;
    private final Clock clock;

    public CalendarService(ActivityStore activities, CommitDayStore commits, DoneService done, GainStore gains, PullRequestStore pullRequests, AgentTaskStore tasks,
            TeamActivityStore team, CredentialService credentials, LessonDraftStore lessons, AgendaStore agenda, AgendaService agendaService, WorkspaceStore workspaces,
            Clock clock)
    {
        this.activities = requireNonNull(activities, "activities is null");
        this.commits = requireNonNull(commits, "commits is null");
        this.done = requireNonNull(done, "done is null");
        this.gains = requireNonNull(gains, "gains is null");
        this.pullRequests = requireNonNull(pullRequests, "pullRequests is null");
        this.tasks = requireNonNull(tasks, "tasks is null");
        this.team = requireNonNull(team, "team is null");
        this.credentials = requireNonNull(credentials, "credentials is null");
        this.lessons = requireNonNull(lessons, "lessons is null");
        this.agenda = requireNonNull(agenda, "agenda is null");
        this.agendaService = requireNonNull(agendaService, "agendaService is null");
        this.workspaces = requireNonNull(workspaces, "workspaces is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    /**
     * @param today the user's local day, which the page counts the rest from
     */
    public record Range(String today, List<Day> days)
    {
        public Range
        {
            requireNonNull(today, "today is null");
            days = ImmutableList.copyOf(days);
        }
    }

    /**
     * @param old whether the day is older than the activity ledger, so only finished work with its size, and lessons, are known
     * @param finished what the user finished, in the order it happened
     * @param events what other people did on the user's own changes
     * @param recap a past day's recap, when the day has one
     * @param commits the commits GitHub credits the user with that day, in every repository
     * @param tasksStarted the agent tasks the user started that day
     */
    public record Day(String day, boolean old, List<Finished> finished, List<Event> events, Optional<Recap> recap, int commits, int tasksStarted)
    {
        public Day
        {
            requireNonNull(day, "day is null");
            finished = ImmutableList.copyOf(finished);
            events = ImmutableList.copyOf(events);
            requireNonNull(recap, "recap is null");
        }
    }

    /**
     * @param kind merged, approved, changes, reviewed, opened, closed, task, work, pick, lesson, or finished for a day older than the ledger
     * @param subject what the row opens: owner/repo#number, task:id, work:id or memory:id
     * @param workspaceId the workspace a task or work item opens in, or the change's repository is watched in
     * @param author the change's author: the other person for a review, the user for their own change
     * @param changedLines the size of a finished change on a day older than the ledger, which keeps no additions and deletions
     * @param agent the agent that did a task, Claude or Codex
     * @param minutes how long the task's agent worked
     */
    public record Finished(String kind, String title, Optional<String> subject, Optional<String> repository, Optional<String> workspaceId, Optional<String> author,
            Optional<Integer> additions, Optional<Integer> deletions, Optional<Integer> changedLines, Optional<String> agent, Optional<Long> minutes, Optional<Instant> at)
    {
        public Finished
        {
            requireNonNull(kind, "kind is null");
            requireNonNull(title, "title is null");
            requireNonNull(subject, "subject is null");
            requireNonNull(repository, "repository is null");
            requireNonNull(workspaceId, "workspaceId is null");
            requireNonNull(author, "author is null");
            requireNonNull(additions, "additions is null");
            requireNonNull(deletions, "deletions is null");
            requireNonNull(changedLines, "changedLines is null");
            requireNonNull(agent, "agent is null");
            requireNonNull(minutes, "minutes is null");
            requireNonNull(at, "at is null");
        }
    }

    /**
     * @param kind reviewed, comment, merged or closed
     * @param actor who did it
     * @param issue whether the subject is an issue rather than a pull request
     */
    public record Event(String kind, String actor, String title, String subject, String repository, boolean issue, Instant at)
    {
        public Event
        {
            requireNonNull(kind, "kind is null");
            requireNonNull(actor, "actor is null");
            requireNonNull(title, "title is null");
            requireNonNull(subject, "subject is null");
            requireNonNull(repository, "repository is null");
            requireNonNull(at, "at is null");
        }
    }

    /**
     * @param grew each area the day strengthened, the most first
     * @param lesson the lesson drafted that day, or else the first one kept
     * @param worth the user's answer to "Worth it?"
     */
    public record Recap(List<Grew> grew, Optional<String> lesson, Optional<Boolean> worth)
    {
        public Recap
        {
            grew = ImmutableList.copyOf(grew);
            requireNonNull(lesson, "lesson is null");
            requireNonNull(worth, "worth is null");
        }
    }

    /**
     * @param area the area key, such as "owner/repo:plugin/storage"
     * @param added the effort the day added to it
     */
    public record Grew(String area, int added)
    {
        public Grew
        {
            requireNonNull(area, "area is null");
        }
    }

    /**
     * @param days each day's calendar from today on, by its yyyy-MM-dd date
     */
    public record Busy(Map<String, AgendaCalendar> days)
    {
        public Busy
        {
            days = ImmutableMap.copyOf(days);
        }
    }

    public Range days(LocalDate first, LocalDate last)
    {
        checkSpan(first, last);
        ZoneId zone = ZoneId.systemDefault();
        Instant now = clock.instant();
        LocalDate today = LocalDate.ofInstant(now, zone);
        // The ledger forgets by the instant, so its oldest day is only partly kept and counts as older.
        LocalDate oldest = LocalDate.ofInstant(now.minus(ActivityCollector.KEPT), zone);
        Instant start = first.atStartOfDay(zone).toInstant();
        Instant end = last.plusDays(1).atStartOfDay(zone).toInstant();
        Optional<String> viewer = credentials.cachedLogin();
        List<Workspace> watched = workspaces.findAll();
        Map<String, Activity> found = new LinkedHashMap<>();
        activities.since(start).stream().filter(activity -> activity.at().isBefore(end)).forEach(activity -> found.put(activity.key(), activity));
        Map<LocalDate, Integer> committed = new HashMap<>();
        commits.between(first, last).forEach(count -> committed.merge(count.day(), count.commits(), Integer::sum));
        if (!today.isBefore(first) && !today.isAfter(last)) {
            DoneActivity live = finishedToday(today);
            Map<String, String> repositories = watched.stream()
                    .collect(toImmutableMap(Workspace::id, workspace -> workspace.monitoredRepository().fullName(), (kept, ignored) -> kept));
            live.items().stream().map(item -> ActivityCollector.finished(item, repositories, zone)).forEach(activity -> found.putIfAbsent(activity.key(), activity));
            // The ledger saw today's commits at its first read of the day; a live answer replaces that count, a failed read keeps it.
            if (live.complete() || !live.commits().isEmpty()) {
                committed.put(today, live.commits().stream().filter(count -> count.day().equals(today)).mapToInt(CommitDay::commits).sum());
            }
        }
        Map<LocalDate, Integer> started = new HashMap<>();
        watched.forEach(workspace -> tasks.listByWorkspace(workspace.id()).stream()
                .filter(task -> task.interactive() && !task.createdAt().isBefore(start) && task.createdAt().isBefore(end))
                .forEach(task -> started.merge(LocalDate.ofInstant(task.createdAt(), zone), 1, Integer::sum)));
        Map<String, PullRequest> changes = changes(start, end);
        Map<String, String> workspaceOf = watched.stream()
                .collect(toImmutableMap(workspace -> workspace.monitoredRepository().fullName(), Workspace::id, (kept, ignored) -> kept));
        Map<LocalDate, List<Activity>> ledger = found.values().stream().collect(groupingBy(activity -> LocalDate.ofInstant(activity.at(), zone)));
        List<GainRecord> records = first.isBefore(today) ? gains.all() : ImmutableList.of();
        Map<LocalDate, List<Event>> others = first.isBefore(today) ? others(viewer, start, end, zone) : ImmutableMap.of();
        ImmutableList.Builder<Day> days = ImmutableList.builder();
        for (LocalDate day = first; !day.isAfter(last); day = day.plusDays(1)) {
            if (!day.isAfter(oldest)) {
                days.add(new Day(day.toString(), true, older(day, records, zone), ImmutableList.of(), Optional.empty(), committed.getOrDefault(day, 0),
                        started.getOrDefault(day, 0)));
                continue;
            }
            List<Finished> finished = ledger.getOrDefault(day, ImmutableList.of()).stream()
                    .sorted(comparing(Activity::at))
                    .flatMap(activity -> finished(activity, changes, workspaceOf, viewer).stream())
                    .collect(toImmutableList());
            List<Finished> once = once(finished);
            boolean past = day.isBefore(today);
            days.add(new Day(day.toString(), false, once, past ? others.getOrDefault(day, ImmutableList.of()) : ImmutableList.of(),
                    past ? recap(day, records, once, zone) : Optional.empty(), committed.getOrDefault(day, 0), started.getOrDefault(day, 0)));
        }
        return new Range(today.toString(), days.build());
    }

    /**
     * Each day's busy times from today on, for at most 31 days, as one read of the calendar may cover; earlier days are left out, since
     * what the calendar held then no longer matters.
     */
    public Busy busy(LocalDate first, LocalDate last)
    {
        checkSpan(first, last);
        LocalDate today = LocalDate.ofInstant(clock.instant(), ZoneId.systemDefault());
        LocalDate from = first.isBefore(today) ? today : first;
        if (from.isAfter(last)) {
            return new Busy(ImmutableMap.of());
        }
        LocalDate until = last.isAfter(from.plusDays(30)) ? from.plusDays(30) : last;
        return new Busy(agendaService.busy(from, until).entrySet().stream().collect(toImmutableMap(entry -> entry.getKey().toString(), Map.Entry::getValue)));
    }

    private static void checkSpan(LocalDate first, LocalDate last)
    {
        checkArgument(!last.isBefore(first) && first.plusDays(MAXIMUM_DAYS).isAfter(last), "Choose up to %s days, from before to", MAXIMUM_DAYS);
    }

    /** Today's finished work and commits from the host, which the ledger reads only once a day. */
    private DoneActivity finishedToday(LocalDate today)
    {
        try {
            return done.done(today, today);
        }
        catch (RuntimeException failure) {
            log.info("Today's finished work could not be read for the calendar: {}", failure.getMessage());
            return new DoneActivity(ImmutableList.of(), ImmutableList.of(), false);
        }
    }

    /** The stored changes a row can name its author and size from: those merged in the span, and those the dashboard shows. */
    private Map<String, PullRequest> changes(Instant start, Instant end)
    {
        Map<String, PullRequest> changes = new HashMap<>();
        Stream.concat(pullRequests.findMergedBetween(start, end).stream(), pullRequests.findDashboardVisible().stream())
                .forEach(pr -> changes.putIfAbsent(pr.repo() + "#" + pr.number(), pr));
        return changes;
    }

    private Optional<Finished> finished(Activity activity, Map<String, PullRequest> changes, Map<String, String> workspaceOf, Optional<String> viewer)
    {
        String kind = KINDS.get(activity.verb());
        if (kind == null) {
            return Optional.empty();
        }
        Optional<String> subject = Optional.of(activity.subject());
        if (activity.verb() == Activity.Verb.TASK_DONE) {
            Optional<AgentTask> task = task(activity.subject());
            return Optional.of(new Finished(kind, activity.title(), subject, activity.repository(), task.flatMap(AgentTask::workspaceId), Optional.empty(), Optional.empty(),
                    Optional.empty(), Optional.empty(),
                    task.map(found -> RunningTask.agent(found.laneId())), task.map(found -> found.metrics().elapsed().toMinutes()).filter(minutes -> minutes > 0),
                    Optional.of(activity.at())));
        }
        Optional<PullRequest> change = Optional.ofNullable(changes.get(activity.subject()));
        Optional<String> author = change.map(PullRequest::author).or(() -> OWN.contains(activity.verb()) ? viewer : Optional.empty());
        Optional<PullRequest> sized = change.filter(pr -> pr.additions() + pr.deletions() > 0);
        return Optional.of(new Finished(kind, activity.title(), subject, activity.repository(), activity.repository().map(workspaceOf::get), author,
                sized.map(PullRequest::additions), sized.map(PullRequest::deletions), Optional.empty(), Optional.empty(), Optional.empty(), Optional.of(activity.at())));
    }

    private Optional<AgentTask> task(String subject)
    {
        if (!subject.startsWith("task:")) {
            return Optional.empty();
        }
        try {
            return tasks.find(TaskId.valueOf(subject.substring("task:".length())));
        }
        catch (IllegalArgumentException malformed) {
            return Optional.empty();
        }
    }

    /**
     * One row per change a day, at the furthest step it reached: opened and merged the same day is one merge, and so is a review the
     * user then merged. The row takes the furthest step's place in the day.
     */
    private static List<Finished> once(List<Finished> finished)
    {
        Map<String, Finished> rows = new LinkedHashMap<>();
        for (Finished row : finished) {
            String change = row.subject().filter(subject -> subject.contains("#")).orElse(row.kind() + ":" + row.subject().orElse(row.title()));
            Finished kept = rows.get(change);
            if (kept == null || STEPS.indexOf(row.kind()) < STEPS.indexOf(kept.kind())) {
                rows.remove(change);
                rows.put(change, row);
            }
        }
        return ImmutableList.copyOf(rows.values());
    }

    /** What other people did on the user's own pull requests and issues, one row per person, kind and change a day. */
    private Map<LocalDate, List<Event>> others(Optional<String> viewer, Instant start, Instant end, ZoneId zone)
    {
        Optional<Long> account = credentials.configuredHostingAccountId();
        if (viewer.isEmpty() || account.isEmpty()) {
            return ImmutableMap.of();
        }
        String login = viewer.orElseThrow();
        Map<String, Event> latest = new LinkedHashMap<>();
        team.findSince(account.orElseThrow(), start).stream()
                .filter(event -> event.occurredAt().isBefore(end) && EVENTS.containsKey(event.kind()))
                .filter(event -> event.subjectAuthorLogin().filter(login::equalsIgnoreCase).isPresent() && !event.actorLogin().equalsIgnoreCase(login))
                .sorted(comparing(TeamActivityEvent::occurredAt))
                .forEach(event -> {
                    Event row = new Event(EVENTS.get(event.kind()), event.actorLogin(), event.title(), event.repository() + "#" + event.number(), event.repository(),
                            event.kind().issue(), event.occurredAt());
                    latest.put(row.kind() + ":" + row.actor() + ":" + row.subject() + "@" + LocalDate.ofInstant(row.at(), zone), row);
                });
        return latest.values().stream().collect(groupingBy(event -> LocalDate.ofInstant(event.at(), zone)));
    }

    /** A day older than the ledger: the finished work it gained from, with its size, and the lessons it kept. */
    private static List<Finished> older(LocalDate day, List<GainRecord> records, ZoneId zone)
    {
        return records.stream().map(GainRecord::gain)
                .filter(gain -> LocalDate.ofInstant(gain.at(), zone).equals(day) && gain.kind() != Gain.Kind.ASKED)
                .sorted(comparing(Gain::at))
                .map(gain -> new Finished(gain.kind() == Gain.Kind.LEARNED ? "lesson" : "finished", gain.title(), Optional.empty(), Optional.empty(), Optional.empty(),
                        Optional.empty(), Optional.empty(), Optional.empty(), gain.facts().map(Gain.Facts::changedLines).filter(lines -> lines > 0), Optional.empty(),
                        Optional.empty(), Optional.empty()))
                .collect(toImmutableList());
    }

    private Optional<Recap> recap(LocalDate day, List<GainRecord> records, List<Finished> finished, ZoneId zone)
    {
        Instant start = day.atStartOfDay(zone).toInstant();
        Instant end = day.plusDays(1).atStartOfDay(zone).toInstant();
        Map<String, Integer> before = mastery(records, start);
        List<Grew> grew = mastery(records, end).entrySet().stream()
                .filter(area -> area.getValue() > before.getOrDefault(area.getKey(), 0))
                .map(area -> new Grew(area.getKey(), area.getValue() - before.getOrDefault(area.getKey(), 0)))
                .sorted(comparingInt(Grew::added).reversed())
                .collect(toImmutableList());
        Optional<String> lesson = lessons.find(day).filter(draft -> draft.state() != LessonDraft.State.DISCARDED).map(LessonDraft::text)
                .or(() -> finished.stream().filter(row -> row.kind().equals("lesson")).findFirst().map(Finished::title));
        Optional<Boolean> worth = agenda.find(day).flatMap(AgendaDay::worth);
        if (grew.isEmpty() && lesson.isEmpty() && worth.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new Recap(grew, lesson, worth));
    }

    private static Map<String, Integer> mastery(List<GainRecord> records, Instant at)
    {
        return Growth.grow(records.stream().filter(record -> record.gain().at().isBefore(at)).collect(toImmutableList()), at).stream()
                .collect(toImmutableMap(AreaGrowth::area, AreaGrowth::mastery));
    }
}
