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
package io.github.shiftinglabs.shifting.app.agenda;

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.app.agent.IssueDevelopmentService;
import io.github.shiftinglabs.shifting.app.jira.JiraService;
import io.github.shiftinglabs.shifting.core.domain.AgendaDay;
import io.github.shiftinglabs.shifting.core.domain.AgendaItem;
import io.github.shiftinglabs.shifting.core.domain.Epic;
import io.github.shiftinglabs.shifting.core.domain.EventRead;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.domain.PullRequestDetail;
import io.github.shiftinglabs.shifting.core.domain.RecentReason;
import io.github.shiftinglabs.shifting.core.domain.WorkItem;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.hosting.HostingRepository;
import io.github.shiftinglabs.shifting.core.store.EpicStore;
import io.github.shiftinglabs.shifting.core.store.EventReadStore;
import io.github.shiftinglabs.shifting.core.store.HostingIdentityStore;
import io.github.shiftinglabs.shifting.core.store.PullRequestStore;
import io.github.shiftinglabs.shifting.core.store.RecentStore;
import io.github.shiftinglabs.shifting.core.store.RepositoryIssueStore;
import io.github.shiftinglabs.shifting.core.store.WorkItemStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import io.github.shiftinglabs.shifting.integration.jira.JiraIssue;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static com.google.common.collect.ImmutableMap.toImmutableMap;
import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static java.util.Objects.requireNonNull;

/**
 * Whether each item of a day is done, from facts the app already stores; nothing here reaches a hosting server, Jira or a provider. The user's
 * own mark wins, and an item no fact can close stays open until the user marks it.
 */
@Component
class AgendaDone
{
    private final PullRequestStore pullRequests;
    private final WorkItemStore workItems;
    private final EpicStore epics;
    private final RecentStore recent;
    private final ObjectProvider<JiraService> jira;
    private final WorkspaceStore workspaces;
    private final HostingIdentityStore identities;
    private final RepositoryIssueStore issues;
    private final IssueDevelopmentService issueDevelopment;
    private final AgentTaskStore tasks;
    private final PickSettingsService picks;
    private final EventReadStore reads;
    private final OwnWords words;
    private final Clock clock;

    AgendaDone(PullRequestStore pullRequests, WorkItemStore workItems, EpicStore epics, RecentStore recent, ObjectProvider<JiraService> jira,
            WorkspaceStore workspaces, HostingIdentityStore identities, RepositoryIssueStore issues, IssueDevelopmentService issueDevelopment, AgentTaskStore tasks,
            PickSettingsService picks, EventReadStore reads, OwnWords words, Clock clock)
    {
        this.pullRequests = requireNonNull(pullRequests, "pullRequests is null");
        this.workItems = requireNonNull(workItems, "workItems is null");
        this.epics = requireNonNull(epics, "epics is null");
        this.recent = requireNonNull(recent, "recent is null");
        this.jira = requireNonNull(jira, "jira is null");
        this.workspaces = requireNonNull(workspaces, "workspaces is null");
        this.identities = requireNonNull(identities, "identities is null");
        this.issues = requireNonNull(issues, "issues is null");
        this.issueDevelopment = requireNonNull(issueDevelopment, "issueDevelopment is null");
        this.tasks = requireNonNull(tasks, "tasks is null");
        this.picks = requireNonNull(picks, "picks is null");
        this.reads = requireNonNull(reads, "reads is null");
        this.words = requireNonNull(words, "words is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    /**
     * @param text what closed it, such as "Merged"; the page adds the time. An FYI's text is what its newest activity says.
     */
    record Status(State state, boolean byYou, Optional<String> text, Optional<Instant> at)
    {
        /** FYI: the newest activity asks nothing of the user. SEEN: the user's Got it, until the item is new again. Neither is a finish. */
        enum State
        {
            OPEN, DONE, TOMORROW, LESS, FYI, SEEN
        }

        static final Status OPEN = new Status(State.OPEN, false, Optional.empty(), Optional.empty());

        static Status done(String text, Optional<Instant> at)
        {
            return new Status(State.DONE, false, Optional.of(text), at);
        }

        boolean open()
        {
            return state == State.OPEN;
        }
    }

    Map<String, Status> statuses(AgendaDay day)
    {
        PickSettings settings = picks.get();
        Map<String, EventRead> read = reads.find(day.items().stream().map(AgendaItem::ref).collect(toImmutableSet()));
        return day.items().stream().collect(toImmutableMap(AgendaItem::ref, item -> status(day, item, settings, read), (first, second) -> first));
    }

    Status status(AgendaDay day, AgendaItem item)
    {
        return status(day, item, picks.get(), reads.find(ImmutableList.of(item.ref())));
    }

    private Status status(AgendaDay day, AgendaItem item, PickSettings settings, Map<String, EventRead> read)
    {
        AgendaDay.Mark mark = day.marks().get(item.ref());
        if (mark != null) {
            return switch (mark) {
                case DONE -> new Status(Status.State.DONE, true, Optional.of("Done"), Optional.empty());
                case TOMORROW -> new Status(Status.State.TOMORROW, true, Optional.empty(), Optional.empty());
                case LESS -> new Status(Status.State.LESS, true, Optional.empty(), Optional.empty());
            };
        }
        try {
            return automatic(item, day.generatedAt()).or(() -> quiet(item, settings, Optional.ofNullable(read.get(item.ref())))).orElse(Status.OPEN);
        }
        catch (RuntimeException unreadable) {
            // A row whose facts cannot be read stays open; the user can still mark it.
            return Status.OPEN;
        }
    }

    /**
     * An item of the queue, which no day's list holds: closed once a fact settles it after it became the user's, such as their review or
     * push, quiet after Got it or when its newest activity asks nothing, else open.
     */
    Status waiting(AgendaItem item, PickSettings settings, Optional<EventRead> read)
    {
        try {
            return automatic(item, item.at().orElse(Instant.EPOCH)).or(() -> quiet(item, settings, read)).orElse(Status.OPEN);
        }
        catch (RuntimeException unreadable) {
            return Status.OPEN;
        }
    }

    /**
     * A Got it holds until the item is new again, by its own time or by newer words there; what was read before it no longer tells what
     * waits. An ask whose newest activity asks nothing is an FYI.
     */
    private static Optional<Status> quiet(AgendaItem item, PickSettings settings, Optional<EventRead> read)
    {
        Optional<EventRead> words = read.filter(value -> !settings.cleared(item.ref(), value.newest()));
        boolean again = dated(item) ? item.at().filter(at -> !settings.cleared(item.ref(), at)).isPresent() : words.isPresent();
        Optional<Instant> seen = settings.seen(item.ref()).filter(_ -> !again);
        if (seen.isPresent()) {
            return Optional.of(new Status(Status.State.SEEN, true, Optional.of("Got it"), seen));
        }
        return words.filter(value -> !value.needsYou() && item.reason() == AgendaItem.Reason.ASKED)
                .map(value -> new Status(Status.State.FYI, false, Optional.of(value.happening()), Optional.of(value.newest())));
    }

    /**
     * Whether an item's own time tells that it came again: a review asked for, or a step of the user's own pull request, such as failed
     * checks, which no words change. For the rest that time is only the last change there, a label included, so newer words tell.
     */
    private static boolean dated(AgendaItem item)
    {
        return switch (item.reason()) {
            case ASKED -> item.action() == AgendaItem.Action.REVIEW || item.action() == AgendaItem.Action.RE_REVIEW;
            case UNFINISHED -> item.action() != AgendaItem.Action.MERGE;
            case FOCUS, EXPLORE -> false;
        };
    }

    private Optional<Status> automatic(AgendaItem item, Instant after)
    {
        String id = AgendaRefs.id(item.ref());
        return switch (AgendaRefs.kind(item.ref())) {
            case PR -> AgendaRefs.numbered(item.ref()).flatMap(this::pullRequest).flatMap(pr -> pullRequest(item, pr, after));
            case ISSUE -> AgendaRefs.numbered(item.ref()).flatMap(this::issue);
            case WORK -> workItems.find(id).flatMap(AgendaDone::work);
            case EPIC -> epics.find(id).flatMap(AgendaDone::epic);
            case JIRA -> jira(id);
            default -> Optional.empty();
        };
    }

    private Optional<Status> pullRequest(AgendaItem item, PullRequest pr, Instant after)
    {
        if (pr.mergedAt() != null) {
            return Optional.of(Status.done("Merged", Optional.of(pr.mergedAt())));
        }
        if (pr.closedAt() != null) {
            return Optional.of(Status.done("Closed", Optional.of(pr.closedAt())));
        }
        boolean mine = pr.origin() == PullRequest.Origin.AUTHORED;
        return switch (item.action()) {
            case REVIEW, RE_REVIEW -> after(pr.reviewedAt(), after).map(at -> Status.done("Review submitted", Optional.of(at)));
            case REPLY -> mine
                    ? after(pr.headPushedAt(), after).filter(_ -> answers(pr, item, after)).map(at -> Status.done("Pushed", Optional.of(at)))
                    : after(pr.reviewedAt(), after).map(at -> Status.done("Review submitted", Optional.of(at))).or(() -> commented(pr, after));
            case RERUN -> Optional.of(pr).filter(ignored -> pr.ciStatus() == PullRequestDetail.CiStatus.PASSING).map(ignored -> Status.done("Checks passed", Optional.empty()));
            case MARK_READY -> Optional.of(pr).filter(ignored -> !pr.draft()).map(ignored -> Status.done("Marked ready", Optional.empty()));
            case START, MERGE, OPEN -> Optional.empty();
        };
    }

    /** Whether the last push answers what was asked then: one a task made answers only what came before the task was asked. */
    private boolean answers(PullRequest pr, AgendaItem item, Instant asked)
    {
        return OwnWords.answeredUntil(pr, words.lastPush(pr, item.workspaceId(), words.recent())).isAfter(asked);
    }

    /** A comment the user wrote on someone else's pull request, as Recent recorded it. */
    private Optional<Status> commented(PullRequest pr, Instant after)
    {
        return recent.findTouches(LocalDate.ofInstant(after, clock.getZone()), LocalDate.now(clock)).stream()
                .filter(touch -> touch.prId() != null && touch.prId() == pr.id() && touch.reason() == RecentReason.COMMENTED && touch.touchedAt().isAfter(after))
                .map(touch -> touch.touchedAt())
                .min(Comparator.naturalOrder())
                .map(at -> Status.done("Replied", Optional.of(at)));
    }

    private static Optional<Status> work(WorkItem item)
    {
        return switch (item.state()) {
            case PLANNED -> Optional.empty();
            case WORKING -> Optional.of(Status.done("Started", Optional.of(item.updatedAt())));
            case DONE -> Optional.of(Status.done("Done", Optional.of(item.updatedAt())));
            case DROPPED -> Optional.of(Status.done("Dropped", Optional.of(item.updatedAt())));
        };
    }

    private static Optional<Status> epic(Epic epic)
    {
        return epic.concludedAt().map(at -> Status.done("Concluded", Optional.of(at)));
    }

    /**
     * An issue whose development task has started, from its row's Start or its own, or one closed since: its repository's sync keeps only
     * open issues, so a picked issue it no longer holds was closed.
     */
    private Optional<Status> issue(AgendaRefs.Numbered ref)
    {
        Optional<Workspace> workspace = AgendaRefs.issueWorkspace(ref, workspaces).filter(found -> workspaces.findHostingRepositoryId(found.id()).isPresent());
        if (workspace.isEmpty()) {
            return Optional.empty();
        }
        // ponytail: the store keeps no close time, so the line has none.
        return issues.find(workspaces, workspace.orElseThrow(), ref.number())
                .map(issue -> issueDevelopment.metadata(workspace.orElseThrow().id(), issue.id()).developmentTask().map(task -> Status.done("Started", created(task.taskId()))))
                .orElseGet(() -> Optional.of(Status.done("Closed", Optional.empty())));
    }

    private Optional<Status> jira(String id)
    {
        int colon = id.lastIndexOf(':');
        if (colon <= 0) {
            return Optional.empty();
        }
        Optional<JiraIssue> issue = jira.getObject().cachedIssue(id.substring(0, colon), id.substring(colon + 1));
        return issue.flatMap(ticket -> "done".equals(ticket.status().category())
                ? Optional.of(Status.done("Done in Jira", ticket.completedAt()))
                : ticket.task().map(task -> Status.done("Started", created(task.id()))));
    }

    /** When a started item's task was made, which is when its Start ran; unknown when the task is gone. */
    private Optional<Instant> created(String taskId)
    {
        try {
            return tasks.find(TaskId.valueOf(taskId)).map(AgentTask::createdAt);
        }
        catch (IllegalArgumentException malformed) {
            return Optional.empty();
        }
    }

    Optional<PullRequest> pullRequest(AgendaRefs.Numbered ref)
    {
        if (ref.workspaceId().isPresent()) {
            return ref.workspaceId().flatMap(workspaces::findById)
                    .flatMap(workspace -> repositoryId(workspace, ref.repo()))
                    .flatMap(repository -> pullRequests.findByHostingRepository(repository, ref.number()));
        }
        return pullRequests.findIdByRepoAndNumber(ref.repo(), ref.number()).flatMap(pullRequests::findById);
    }

    private Optional<Long> repositoryId(Workspace workspace, String repo)
    {
        String monitored = workspace.monitoredRepository().fullName();
        if (workspace.provider().pathsIgnoreCase() ? monitored.equalsIgnoreCase(repo) : monitored.equals(repo)) {
            return workspaces.findHostingRepositoryId(workspace.id());
        }
        List<HostingRepository> matches = identities.findRepositories(workspace.server(), repo);
        return matches.size() == 1 ? Optional.of(matches.getFirst().id()) : Optional.empty();
    }

    private static Optional<Instant> after(Instant value, Instant after)
    {
        return Optional.ofNullable(value).filter(at -> at.isAfter(after));
    }
}
