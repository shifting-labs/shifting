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
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.app.agenda.AgendaSnapshot.Ask;
import io.github.shiftinglabs.shifting.app.agenda.AgendaSnapshot.Change;
import io.github.shiftinglabs.shifting.app.agenda.AgendaSnapshot.EpicEntry;
import io.github.shiftinglabs.shifting.app.agenda.AgendaSnapshot.Feedback;
import io.github.shiftinglabs.shifting.app.agenda.AgendaSnapshot.Findings;
import io.github.shiftinglabs.shifting.app.agenda.AgendaSnapshot.HistoryDay;
import io.github.shiftinglabs.shifting.app.agenda.AgendaSnapshot.HistoryItem;
import io.github.shiftinglabs.shifting.app.agenda.AgendaSnapshot.Last;
import io.github.shiftinglabs.shifting.app.agenda.AgendaSnapshot.Mine;
import io.github.shiftinglabs.shifting.app.agenda.AgendaSnapshot.Other;
import io.github.shiftinglabs.shifting.app.agenda.AgendaSnapshot.Ready;
import io.github.shiftinglabs.shifting.app.agenda.AgendaSnapshot.RefInfo;
import io.github.shiftinglabs.shifting.app.agenda.AgendaSnapshot.Review;
import io.github.shiftinglabs.shifting.app.agenda.AgendaSnapshot.Task;
import io.github.shiftinglabs.shifting.app.agenda.AgendaSnapshot.Working;
import io.github.shiftinglabs.shifting.app.agent.IssueDevelopmentService;
import io.github.shiftinglabs.shifting.app.jira.JiraService;
import io.github.shiftinglabs.shifting.app.localreview.AgentFinding;
import io.github.shiftinglabs.shifting.app.localreview.LocalReviewService;
import io.github.shiftinglabs.shifting.app.notices.AppNotice;
import io.github.shiftinglabs.shifting.app.notices.AppNoticeService;
import io.github.shiftinglabs.shifting.app.service.attention.AttentionMarkService;
import io.github.shiftinglabs.shifting.app.service.credentials.CredentialService;
import io.github.shiftinglabs.shifting.app.service.epic.EpicSources;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestRoute;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestService;
import io.github.shiftinglabs.shifting.app.service.recent.PrMovement;
import io.github.shiftinglabs.shifting.app.team.TeamCircle;
import io.github.shiftinglabs.shifting.app.team.TeamService;
import io.github.shiftinglabs.shifting.app.workitem.GoalItemView;
import io.github.shiftinglabs.shifting.app.workitem.WorkItemService;
import io.github.shiftinglabs.shifting.app.workitem.WorkItemView;
import io.github.shiftinglabs.shifting.app.workspace.TaskPullRequestOwnership;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceHostingService;
import io.github.shiftinglabs.shifting.core.domain.AgendaCalendar;
import io.github.shiftinglabs.shifting.core.domain.AgendaDay;
import io.github.shiftinglabs.shifting.core.domain.AgendaItem;
import io.github.shiftinglabs.shifting.core.domain.AgendaTarget;
import io.github.shiftinglabs.shifting.core.domain.Epic;
import io.github.shiftinglabs.shifting.core.domain.EpicChild;
import io.github.shiftinglabs.shifting.core.domain.GoalItemKind;
import io.github.shiftinglabs.shifting.core.domain.HandledAction;
import io.github.shiftinglabs.shifting.core.domain.IssueEpic;
import io.github.shiftinglabs.shifting.core.domain.PrActivitySummary;
import io.github.shiftinglabs.shifting.core.domain.PrCommitLine;
import io.github.shiftinglabs.shifting.core.domain.PrTimelineEvent;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.domain.PullRequestDetail;
import io.github.shiftinglabs.shifting.core.domain.RepositoryIssue;
import io.github.shiftinglabs.shifting.core.domain.StoredPrDetail;
import io.github.shiftinglabs.shifting.core.domain.WorkItem;
import io.github.shiftinglabs.shifting.core.domain.WorkItemLink;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.review.ReviewFinding;
import io.github.shiftinglabs.shifting.core.store.EpicStore;
import io.github.shiftinglabs.shifting.core.store.IssueDevelopmentStore;
import io.github.shiftinglabs.shifting.core.store.PrDetailStore;
import io.github.shiftinglabs.shifting.core.store.RepositoryIssueStore;
import io.github.shiftinglabs.shifting.core.store.WorkItemStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import io.github.shiftinglabs.shifting.integration.jira.JiraActivity;
import io.github.shiftinglabs.shifting.integration.jira.JiraActivityReader;
import io.github.shiftinglabs.shifting.integration.jira.JiraIssue;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Stream;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static io.github.shiftinglabs.shifting.app.utils.ContextText.clip;
import static io.github.shiftinglabs.shifting.core.review.ReviewFinding.SEVERITIES;
import static java.util.Objects.requireNonNull;

/**
 * Gathers one agenda run's pages from what Shifting already stores: the pull requests Needs attention ranks, the tasks app notices
 * describe, Epic work, assigned issues and tickets, and earlier agendas. No hosting, Jira or provider request is made here.
 */
@Component
public class AgendaReader
{
    private static final Logger log = LoggerFactory.getLogger(AgendaReader.class);

    private static final int TITLE = 80;
    private static final int LINE = 160;
    private static final int CHECKS = 3;
    private static final int READY = 3;
    private static final int HISTORY_DAYS = 5;
    private static final int NEWLY_WATCHED = 5;
    private static final int OTHERS = 100;
    private static final Set<String> REPLY_EVENTS = ImmutableSet.of("commented", "reviewed", "review_commented");
    // Someone's words on the user's own pull request: a comment, a review, or an inline review comment, as the timeline or a card names it.
    private static final Set<String> FEEDBACK = ImmutableSet.of("commented", "reviewed", "review_commented", "review_thread");

    private final PullRequestService pullRequests;
    private final PrDetailStore details;
    private final CredentialService credentials;
    private final WorkspaceHostingService hosting;
    private final WorkspaceStore workspaces;
    private final AppNoticeService notices;
    private final AgentTaskStore tasks;
    private final TaskPullRequestOwnership ownership;
    private final LocalReviewService localReviews;
    private final WorkItemStore workItemStore;
    private final WorkItemService workItems;
    private final EpicStore epics;
    private final IssueDevelopmentStore markers;
    private final RepositoryIssueStore issues;
    private final IssueDevelopmentService issueDevelopment;
    private final ObjectProvider<JiraService> jira;
    private final JiraActivityReader jiraActivity;
    private final TeamService teams;
    private final AttentionMarkService marks;
    private final AgendaDone done;
    private final OwnWords words;

    AgendaReader(
            PullRequestService pullRequests,
            PrDetailStore details,
            CredentialService credentials, WorkspaceHostingService hosting,
            WorkspaceStore workspaces,
            AppNoticeService notices,
            AgentTaskStore tasks,
            TaskPullRequestOwnership ownership,
            LocalReviewService localReviews,
            WorkItemStore workItemStore,
            WorkItemService workItems,
            EpicStore epics,
            IssueDevelopmentStore markers,
            RepositoryIssueStore issues,
            IssueDevelopmentService issueDevelopment,
            ObjectProvider<JiraService> jira,
            JiraActivityReader jiraActivity,
            TeamService teams,
            AttentionMarkService marks,
            AgendaDone done,
            OwnWords words)
    {
        this.pullRequests = requireNonNull(pullRequests, "pullRequests is null");
        this.details = requireNonNull(details, "details is null");
        this.credentials = requireNonNull(credentials, "credentials is null");
        this.hosting = requireNonNull(hosting, "hosting is null");
        this.workspaces = requireNonNull(workspaces, "workspaces is null");
        this.notices = requireNonNull(notices, "notices is null");
        this.tasks = requireNonNull(tasks, "tasks is null");
        this.ownership = requireNonNull(ownership, "ownership is null");
        this.localReviews = requireNonNull(localReviews, "localReviews is null");
        this.workItemStore = requireNonNull(workItemStore, "workItemStore is null");
        this.workItems = requireNonNull(workItems, "workItems is null");
        this.epics = requireNonNull(epics, "epics is null");
        this.markers = requireNonNull(markers, "markers is null");
        this.issues = requireNonNull(issues, "issues is null");
        this.issueDevelopment = requireNonNull(issueDevelopment, "issueDevelopment is null");
        this.jira = requireNonNull(jira, "jira is null");
        this.jiraActivity = requireNonNull(jiraActivity, "jiraActivity is null");
        this.teams = requireNonNull(teams, "teams is null");
        this.marks = requireNonNull(marks, "marks is null");
        this.done = requireNonNull(done, "done is null");
        this.words = requireNonNull(words, "words is null");
    }

    /**
     * @param since where "new" starts: the previous day's first look
     * @param earlier the lists of earlier days, newest first
     * @param calendar today's busy time, already read
     */
    public AgendaSnapshot read(LocalDate today, Instant since, List<AgendaDay> earlier, AgendaCalendar calendar)
    {
        Map<String, RefInfo> refs = new LinkedHashMap<>();
        Optional<String> viewer = credentials.cachedLogin();
        List<Workspace> watched = workspaces.findAll();
        List<TeamCircle> circles = read("circles", teams::cachedCircles, ImmutableList.of());

        // A snoozed item stays out of the agenda and the assistant's answers until its snooze ends, as it stays out of Needs attention.
        Set<String> snoozed = read("snoozes", marks::snoozedKeys, ImmutableSet.of());
        Pulls pulls = pulls(viewer, snoozed, refs);
        List<PullRequest> candidates = pulls.candidates();
        Map<Long, PrActivitySummary> latest = pulls.latest();
        List<PullRequest> involved = pulls.involved();

        List<Task> taskEntries = read("tasks", () -> tasks(refs), ImmutableList.of());
        Map<String, String> taskByPull = new HashMap<>();
        taskEntries.forEach(task -> task.pr().ifPresent(pr -> taskByPull.putIfAbsent(pr, task.ref())));

        Map<String, List<WorkItemView>> workByWorkspace = new LinkedHashMap<>();
        for (Workspace workspace : watched) {
            workByWorkspace.put(workspace.id(), read("work of " + workspace.id(), () -> workItems.list(workspace.id()), ImmutableList.of()));
        }
        List<JiraIssue> tickets = tickets(snoozed);

        List<Change> changes = new ArrayList<>();
        changes.addAll(pullRequestChanges(involved, latest, since, viewer));
        changes.addAll(workChanges(workByWorkspace, since, refs));
        changes.addAll(read("Jira changes", () -> ticketChanges(tickets, since, refs), ImmutableList.of()));
        changes.sort(Comparator.comparing(Change::at).reversed());

        List<Mine> mine = mine(pulls, viewer, taskByPull, refs);
        List<Ask> asks = new ArrayList<>();
        asks.addAll(pullRequestAsks(involved, viewer, pulls.mentioned(), latest, pulls.afterReview(), circles));
        List<Other> issues = new ArrayList<>();
        for (Workspace workspace : watched) {
            Optional<String> login = read("viewer of " + workspace.id(), () -> hosting.viewerLogin(workspace.id()), Optional.<String>empty());
            List<RepositoryIssue> open = openIssues(workspace);
            asks.addAll(issueAsks(workspace, open, login, circles, refs, snoozed));
            issues.addAll(untaken(workspace, open, login, snoozed));
        }
        asks.addAll(ticketAsks(tickets, refs));
        asks.sort(Comparator.comparing((Ask ask) -> !ask.circle()).thenComparing(ask -> ask.since().orElse(Instant.MAX)));

        List<EpicEntry> epicEntries = new ArrayList<>();
        for (Workspace workspace : watched) {
            epicEntries.addAll(read("Epics of " + workspace.id(), () -> epics(workspace, workByWorkspace.get(workspace.id()), refs), ImmutableList.of()));
        }

        List<AgendaDay> days = earlier.stream().filter(day -> day.day().isBefore(today)).limit(HISTORY_DAYS).collect(toImmutableList());
        List<HistoryDay> history = history(days, refs);
        Set<Long> asked = involved.stream().map(PullRequest::id).collect(toImmutableSet());
        // ponytail: the newest hundred keep the reads small; a busy repository's older pull requests are rarely the next pick anyway.
        List<PullRequest> untouched = candidates.stream().filter(pr -> open(pr) && !pr.draft() && !pr.mine(viewer) && !asked.contains(pr.id())).limit(OTHERS)
                .collect(toImmutableList());
        Map<Long, String> workspaceIds = workspaceIds(untouched);
        List<Other> others = Stream.concat(untouched.stream()
                        .map(pr -> new Other(AgendaRefs.pull(pr.repo(), pr.number()),
                                AgendaTarget.pull(pr.id(), pr.repo(), pr.number(), Optional.ofNullable(workspaceIds.get(pr.id()))),
                                clip(pr.title(), TITLE), Optional.ofNullable(pr.author()), Optional.of(pr.additions() + pr.deletions()),
                                Optional.ofNullable(pr.activityAt()).or(() -> Optional.ofNullable(pr.updatedAt())), ImmutableList.of())),
                        issues.stream().sorted(Comparator.comparing((Other issue) -> issue.at().orElseThrow()).reversed()).limit(OTHERS))
                .collect(toImmutableList());

        List<String> newlyWatched = watched.stream().filter(workspace -> workspace.createdAt().isAfter(since))
                .map(workspace -> workspace.monitoredRepository().fullName()).limit(NEWLY_WATCHED).collect(toImmutableList());
        AgendaSnapshot.Overview overview = new AgendaSnapshot.Overview(today.toString(), today.getDayOfWeek().name(), since,
                new AgendaSnapshot.Counts(changes.size(), mine.size(), taskEntries.size(), asks.size(), epicEntries.size()), newlyWatched,
                Optional.of(AgendaSnapshot.Calendar.of(calendar)));
        return new AgendaSnapshot(overview, changes, mine, taskEntries, asks, epicEntries, history, others, refs);
    }

    /**
     * What waits on the user, read on every look from what is stored, since it never waits for a free slot: the asks of people, the issues
     * and tickets assigned to the user, and the user's own open pull requests, with each pull request's row by ref. Tasks and Epics stay out.
     */
    Waiting waiting()
    {
        Map<String, RefInfo> refs = new LinkedHashMap<>();
        Optional<String> viewer = credentials.cachedLogin();
        Set<String> snoozed = read("snoozes", marks::snoozedKeys, ImmutableSet.of());
        Pulls pulls = pulls(viewer, snoozed, refs);
        Map<String, PullRequest> rows = pulls.involved().stream().collect(ImmutableMap.toImmutableMap(pr -> AgendaRefs.pull(pr.repo(), pr.number()), pr -> pr,
                (first, second) -> first));
        List<Ask> asks = new ArrayList<>(pullRequestAsks(pulls.involved(), viewer, pulls.mentioned(), pulls.latest(), pulls.afterReview(), ImmutableList.of()));
        for (Workspace workspace : workspaces.findAll()) {
            Optional<String> login = read("viewer of " + workspace.id(), () -> hosting.viewerLogin(workspace.id()), Optional.<String>empty());
            List<RepositoryIssue> open = openIssues(workspace);
            asks.addAll(issueAsks(workspace, open, login, ImmutableList.of(), refs, snoozed));
        }
        asks.addAll(ticketAsks(tickets(snoozed), refs));
        return new Waiting(asks, mine(pulls, viewer, ImmutableMap.of(), refs), refs, rows);
    }

    private List<RepositoryIssue> openIssues(Workspace workspace)
    {
        return read("issues of " + workspace.id(), () -> issueDevelopment.attentionWithoutBodies(workspace.id()).issues(), ImmutableList.of());
    }

    /** The Jira tickets assigned to the user, as the last read stored them, without the snoozed ones. */
    private List<JiraIssue> tickets(Set<String> snoozed)
    {
        return read("Jira tickets", () -> jira.getObject().attention().stream()
                .filter(ticket -> !snoozed.contains(("jira:" + ticket.cloudId() + ":" + ticket.id()).toLowerCase(Locale.ROOT))).collect(toImmutableList()), ImmutableList.of());
    }

    /** The asks of people and the user's own open pull requests, with the refs they open and the stored row of each pull request. */
    record Waiting(List<Ask> asks, List<Mine> mine, Map<String, RefInfo> refs, Map<String, PullRequest> pulls)
    {
        Waiting
        {
            asks = ImmutableList.copyOf(asks);
            mine = ImmutableList.copyOf(mine);
            refs = ImmutableMap.copyOf(refs);
            pulls = ImmutableMap.copyOf(pulls);
        }
    }

    /** The stored pull requests that involve the user, with what was cached about them, each one's ref added to {@code refs}. */
    private Pulls pulls(Optional<String> viewer, Set<String> snoozed, Map<String, RefInfo> refs)
    {
        List<PullRequest> candidates = read("pull requests", () -> pullRequests.listAttentionCandidates().stream()
                .filter(pr -> !snoozed.contains("pr:" + pr.id())).collect(toImmutableList()), ImmutableList.of());
        Set<Long> mentioned = read("mentions", () -> pullRequests.findMentioned(candidates), ImmutableSet.of());
        List<PullRequest> involved = candidates.stream()
                .filter(pr -> pr.mine(viewer) || requested(pr, viewer) || pr.reviewedAt() != null || pr.monitoredAt() != null || mentioned.contains(pr.id()))
                .collect(toImmutableList());
        // A re-review stays the user's while its newer activity waits for its details.
        Map<Long, List<PrCommitLine>> afterReview = read("commits", () -> pullRequests.findStoredCommitsSinceReview(involved), ImmutableMap.of());
        Map<Long, List<String>> failing = read("checks", () -> pullRequests.findCachedFailingChecks(involved), ImmutableMap.of());
        Map<Long, PrActivitySummary> latest = read("activity", () -> pullRequests.findCachedLatestActivities(involved), ImmutableMap.of());
        Map<Long, String> workspaceIds = workspaceIds(involved);
        for (PullRequest pr : involved) {
            Optional<String> workspace = Optional.ofNullable(workspaceIds.get(pr.id()));
            refs.putIfAbsent(AgendaRefs.pull(pr.repo(), pr.number()), new RefInfo(Optional.ofNullable(pr.activityAt()).or(() -> Optional.ofNullable(pr.updatedAt())),
                    workspace, AgendaTarget.pull(pr.id(), pr.repo(), pr.number(), workspace)));
        }
        Set<Long> own = involved.stream().filter(pr -> pr.mine(viewer)).map(PullRequest::id).collect(toImmutableSet());
        Set<Long> queued = read("merge queue", () -> details.findStates(own).entrySet().stream().filter(entry -> entry.getValue().queued()).map(Map.Entry::getKey)
                .collect(toImmutableSet()), ImmutableSet.of());
        Map<Long, Instant> checked = read("check times", () -> pullRequests.findCiStatusTimes(own), ImmutableMap.of());
        return new Pulls(candidates, involved, mentioned, afterReview, failing, latest, queued, checked);
    }

    /** The workspace each pull request opens in, for those that have one. */
    private Map<Long, String> workspaceIds(List<PullRequest> pulls)
    {
        ImmutableMap.Builder<Long, String> ids = ImmutableMap.builder();
        read("workspaces", () -> pullRequests.attentionRoutes(pulls), ImmutableMap.<Long, PullRequestRoute>of())
                .forEach((id, route) -> route.workspaceId().ifPresent(workspace -> ids.put(id, workspace)));
        return ids.buildOrThrow();
    }

    private record Pulls(List<PullRequest> candidates, List<PullRequest> involved, Set<Long> mentioned, Map<Long, List<PrCommitLine>> afterReview,
            Map<Long, List<String>> failing, Map<Long, PrActivitySummary> latest, Set<Long> queued, Map<Long, Instant> checked) {}

    private List<Change> pullRequestChanges(List<PullRequest> involved, Map<Long, PrActivitySummary> latest, Instant since, Optional<String> viewer)
    {
        ImmutableList.Builder<Change> changes = ImmutableList.builder();
        for (PullRequest pr : involved) {
            List<String> facts = new ArrayList<>();
            Optional<PrMovement> movement = read("detail of " + pr.id(), () -> details.find(pr.id()), Optional.<StoredPrDetail>empty())
                    .map(detail -> PrMovement.since(detail, since, viewer));
            movement.ifPresent(moved -> {
                if (moved.replies() > 0) {
                    facts.add(moved.replies() + (moved.replies() == 1 ? " new reply" : " new replies"));
                }
                if (moved.commits() > 0) {
                    facts.add(moved.commits() + (moved.commits() == 1 ? " new commit" : " new commits"));
                }
                if (moved.ciRed()) {
                    facts.add("CI went red");
                }
            });
            if (movement.isEmpty() && after(pr.headPushedAt(), since)) {
                facts.add("new commits");
            }
            Optional<PrActivitySummary> activity = Optional.ofNullable(latest.get(pr.id())).filter(value -> value.timestamp().isAfter(since));
            activity.filter(value -> value.event().equals("reviewed")).filter(value -> value.actor().isPresent() && !self(value.actor().orElseThrow(), viewer))
                    .flatMap(value -> verdict(value).map(verdict -> value.actor().orElseThrow() + " " + verdict))
                    .ifPresent(facts::add);
            if (after(pr.mergedAt(), since)) {
                facts.add("merged");
            }
            else if (after(pr.closedAt(), since)) {
                facts.add("closed");
            }
            if (facts.isEmpty()) {
                continue;
            }
            Optional<Last> last = activity.filter(value -> REPLY_EVENTS.contains(value.event()))
                    .filter(value -> value.actor().filter(actor -> !PrMovement.bot(actor) && !self(actor, viewer)).isPresent())
                    .flatMap(value -> value.excerpt().filter(text -> !text.isBlank()).map(text -> new Last(value.actor().orElseThrow(), clip(text, LINE))));
            Instant at = Stream.of(pr.activityAt(), pr.mergedAt(), pr.closedAt(), pr.headPushedAt(), pr.updatedAt())
                    .filter(Objects::nonNull).max(Comparator.naturalOrder()).orElse(since);
            changes.add(new Change(AgendaRefs.pull(pr.repo(), pr.number()), clip(pr.title(), TITLE), facts, last, at));
        }
        return changes.build();
    }

    private static Optional<String> verdict(PrActivitySummary review)
    {
        String state = review.state().orElse("").toLowerCase(Locale.ROOT);
        return switch (state) {
            case "approved" -> Optional.of("approved");
            case "changes_requested" -> Optional.of("requested changes");
            default -> Optional.empty();
        };
    }

    private static List<Change> workChanges(Map<String, List<WorkItemView>> workByWorkspace, Instant since, Map<String, RefInfo> refs)
    {
        ImmutableList.Builder<Change> changes = ImmutableList.builder();
        workByWorkspace.forEach((workspaceId, items) -> {
            for (WorkItemView item : items) {
                item.history().stream()
                        .filter(event -> event.action().equals("RECEIPT") && event.operationId().startsWith("merged:") && event.at().isAfter(since))
                        .max(Comparator.comparing(event -> event.at()))
                        .ifPresent(event -> {
                            String ref = AgendaRefs.work(item.id());
                            refs.putIfAbsent(ref, new RefInfo(Optional.of(event.at()), Optional.of(workspaceId), AgendaTarget.of(AgendaTarget.Kind.WORK, workspaceId, item.id())));
                            changes.add(new Change(ref, clip(item.title(), TITLE), ImmutableList.of("work item merged"), Optional.empty(), event.at()));
                        });
            }
        });
        return changes.build();
    }

    private List<Change> ticketChanges(List<JiraIssue> tickets, Instant since, Map<String, RefInfo> refs)
    {
        ImmutableList.Builder<Change> changes = ImmutableList.builder();
        for (JiraIssue ticket : tickets) {
            Optional<JiraActivity> activity = jiraActivity.latest(ticket).filter(value -> value.at().isAfter(since));
            if (activity.isEmpty()) {
                continue;
            }
            JiraActivity moved = activity.orElseThrow();
            String fact = switch (moved.kind()) {
                case STATUS_CHANGED -> "Jira status: " + moved.from().map(status -> status.name()).orElse("?") + " → " + moved.to().map(status -> status.name()).orElse("?");
                case COMMENTED -> "new Jira comment";
                case FIELDS_CHANGED -> "Jira fields changed";
            };
            Optional<Last> last = moved.kind() == JiraActivity.Kind.COMMENTED
                    ? moved.note().filter(text -> !text.isBlank()).map(text -> new Last(moved.actor().map(person -> person.displayName()).orElse("someone"), clip(text, LINE)))
                    : Optional.empty();
            String ref = ticketRef(ticket, refs);
            changes.add(new Change(ref, clip(ticket.key() + " " + ticket.title(), TITLE), ImmutableList.of(fact), last, moved.at()));
        }
        return changes.build();
    }

    private List<Mine> mine(Pulls pulls, Optional<String> viewer, Map<String, String> taskByPull, Map<String, RefInfo> refs)
    {
        Map<Long, PrActivitySummary> latest = pulls.latest();
        List<AgentTask> recent = read("recent tasks", words::recent, ImmutableList.of());
        return pulls.involved().stream()
                .filter(pr -> pr.mine(viewer) && open(pr))
                .map(pr -> {
                    String ref = AgendaRefs.pull(pr.repo(), pr.number());
                    List<String> by = Optional.ofNullable(latest.get(pr.id())).filter(activity -> activity.event().equals("reviewed"))
                            .flatMap(PrActivitySummary::actor).map(ImmutableList::of).orElse(ImmutableList.of());
                    Optional<String> decision = Optional.ofNullable(pr.reviewDecision()).map(AgendaReader::lower);
                    Standing standing = standing(pr, decision, Optional.ofNullable(latest.get(pr.id())), viewer,
                            Optional.ofNullable(refs.get(ref)).flatMap(RefInfo::workspaceId), recent);
                    Review review = new Review(decision, by, pr.requestedReviewers(), standing.answered());
                    return new Mine(ref, clip(pr.title(), TITLE), pr.draft(), review,
                            Optional.ofNullable(pr.ciStatus()).map(status -> lower(status.name())),
                            pulls.failing().getOrDefault(pr.id(), ImmutableList.of()).stream().limit(CHECKS).collect(toImmutableList()),
                            Optional.ofNullable(pr.mergeable()), pr.mergeBlocked(), pulls.queued().contains(pr.id()),
                            since(pr, decision, Optional.ofNullable(pulls.checked().get(pr.id()))),
                            Optional.ofNullable(taskByPull.get(ref)), pr.additions() + pr.deletions(), standing.feedback());
                })
                .sorted(Comparator.comparingInt(AgendaReader::mineOrder))
                .collect(toImmutableList());
    }

    /**
     * When the user's own pull request came to the step it waits on: when its checks came to their result, or its last push until the app has
     * seen that. An approval is stored without its time, so an approved one also goes by the host's last change, unless its checks fail.
     */
    private static Optional<Instant> since(PullRequest pr, Optional<String> decision, Optional<Instant> checked)
    {
        Optional<Instant> result = checked.or(() -> Optional.ofNullable(pr.headPushedAt()));
        boolean approved = decision.filter("approved"::equals).isPresent() && pr.ciStatus() != PullRequestDetail.CiStatus.FAILING;
        return approved ? Stream.concat(result.stream(), Stream.ofNullable(pr.updatedAt())).max(Comparator.naturalOrder()) : result;
    }

    private record Standing(Optional<Feedback> feedback, boolean answered) {}

    /**
     * What others said on the user's own pull request that still waits on them. The newest activity answers most of them at once; the stored
     * timeline is read only for who else waits, for a formal request, and for what came while a task worked on its last push.
     */
    private Standing standing(PullRequest pr, Optional<String> decision, Optional<PrActivitySummary> latest, Optional<String> viewer, Optional<String> workspaceId,
            List<AgentTask> recent)
    {
        Optional<Feedback> newest = feedback(pr, latest, viewer);
        boolean formal = decision.filter("changes_requested"::equals).isPresent();
        Optional<OwnWords.Run> push = read("last push of " + pr.id(), () -> words.lastPush(pr, workspaceId, recent), Optional.<OwnWords.Run>empty());
        if (viewer.isEmpty() || newest.isEmpty() && !formal && push.isEmpty()) {
            return new Standing(newest, false);
        }
        List<PrTimelineEvent> timeline = read("timeline of " + pr.id(), () -> details.find(pr.id()).map(StoredPrDetail::timeline), Optional.<List<PrTimelineEvent>>empty())
                .orElse(ImmutableList.of());
        List<OwnWords.Words> waiting = OwnWords.unanswered(timeline, pr, push, viewer.orElseThrow());
        Optional<Feedback> found = newest.map(value -> new OwnWords.Words(value.from(), value.at())).or(() -> waiting.stream().findFirst())
                .map(first -> new Feedback(first.from(), first.at(), waiting.stream().map(OwnWords.Words::from).filter(name -> !name.equalsIgnoreCase(first.from()))
                        .collect(toImmutableList())));
        return new Standing(found, formal && found.isEmpty() && OwnWords.askedForChanges(timeline));
    }

    /**
     * Someone else's newest review or comment on the user's own pull request, when the user has neither replied nor pushed since, as My
     * work's "Feedback received" reads it. Many reviewers ask for changes in a plain comment review; an approval asks for nothing.
     */
    private static Optional<Feedback> feedback(PullRequest pr, Optional<PrActivitySummary> latest, Optional<String> viewer)
    {
        return latest.filter(activity -> FEEDBACK.contains(activity.event()) && activity.state().filter("approved"::equalsIgnoreCase).isEmpty())
                .filter(activity -> pr.headPushedAt() == null || activity.timestamp().isAfter(pr.headPushedAt()))
                .flatMap(activity -> activity.actor().filter(actor -> !PrMovement.bot(actor) && !self(actor, viewer))
                        .map(actor -> new Feedback(actor, activity.timestamp(), ImmutableList.of())));
    }

    /** Changes asked for first, in a review's decision or its words, then red or in conflict, then ready to merge, then waiting. */
    private static int mineOrder(Mine pr)
    {
        if (pr.review().decision().filter("changes_requested"::equals).isPresent() && !pr.review().answered() || pr.feedback().isPresent()) {
            return 0;
        }
        if (pr.ci().filter("failing"::equals).isPresent() || pr.mergeable().filter(mergeable -> !mergeable).isPresent()) {
            return 1;
        }
        if (pr.review().decision().filter("approved"::equals).isPresent() && !pr.mergeBlocked() && !pr.queued()) {
            return 2;
        }
        return 3;
    }

    private List<Task> tasks(Map<String, RefInfo> refs)
    {
        ImmutableList.Builder<Task> entries = ImmutableList.builder();
        for (AppNotice notice : notices.current()) {
            boolean review = notice.reviewId().isPresent();
            String ref = review ? AgendaRefs.review(notice.reviewId().orElseThrow()) : AgendaRefs.task(notice.taskId());
            Optional<AgendaRefs.Numbered> linked = review
                    ? notice.pullRequest().flatMap(AgendaReader::numbered)
                    : tasks.find(TaskId.valueOf(notice.taskId())).flatMap(ownership::linkedPullRequest).map(pull -> new AgendaRefs.Numbered(pull.repo(), pull.number()));
            Optional<String> pr = linked.map(value -> AgendaRefs.pull(value.repo(), value.number()));
            refs.putIfAbsent(ref, new RefInfo(Optional.of(notice.occurredAt()), Optional.of(notice.workspaceId()),
                    review ? AgendaTarget.of(AgendaTarget.Kind.REVIEW, notice.workspaceId(), notice.reviewId().orElseThrow())
                            : AgendaTarget.of(AgendaTarget.Kind.TASK, notice.workspaceId(), notice.taskId()),
                    linked.map(value -> value.repo() + " #" + value.number())));
            Optional<String> work = review ? Optional.empty()
                    : workItemStore.findByIdentity(WorkItemLink.taskIdentity(notice.taskId())).map(item -> AgendaRefs.work(item.id()));
            work.ifPresent(workRef -> workItemStore.findByIdentity(WorkItemLink.taskIdentity(notice.taskId()))
                    .ifPresent(item -> refs.putIfAbsent(workRef, new RefInfo(Optional.of(item.updatedAt()), Optional.of(item.workspaceId()),
                            AgendaTarget.of(AgendaTarget.Kind.WORK, item.workspaceId(), item.id())))));
            Optional<Findings> findings = review ? Optional.empty() : findings(notice.taskId());
            String state = switch (notice.kind()) {
                case QUESTION, APPROVAL, RECOVERY, STUCK, QUEUE_PAUSED, CI_ATTENTION -> "waiting_on_you";
                case FAILURE, TURN_FINISHED, NEXT_WORK -> "idle";
            };
            Optional<String> waitingFor = waitingFor(notice);
            Optional<String> lastTurn = switch (notice.kind()) {
                case FAILURE -> Optional.of("failed");
                case TURN_FINISHED -> Optional.of("completed");
                default -> Optional.empty();
            };
            Optional<String> question = notice.kind() == AppNotice.Kind.QUESTION ? Optional.of(clip(notice.message(), LINE)) : Optional.empty();
            entries.add(new Task(ref, review ? "review" : "development", clip(notice.title(), TITLE), state, waitingFor, question, lastTurn,
                    Optional.of(notice.occurredAt()), pr, work, findings));
        }
        return entries.build().stream().sorted(Comparator.comparing((Task task) -> !task.state().equals("waiting_on_you"))
                .thenComparing(task -> task.lastTurn().filter("failed"::equals).isEmpty())).collect(toImmutableList());
    }

    /** What a task's notice says it waits on the user for; nothing once its turn has settled. */
    public static Optional<String> waitingFor(AppNotice notice)
    {
        return switch (notice.kind()) {
            case QUESTION -> Optional.of(notice.id().startsWith("question:") ? "result" : "question");
            case APPROVAL -> Optional.of("approval");
            case RECOVERY -> Optional.of("recovery");
            case STUCK -> Optional.of("stuck");
            case QUEUE_PAUSED -> Optional.of("queue");
            case CI_ATTENTION -> Optional.of("ci");
            case FAILURE, TURN_FINISHED, NEXT_WORK -> Optional.empty();
        };
    }

    private Optional<Findings> findings(String taskId)
    {
        // A finished task keeps its notice, but its agent can no longer read or answer findings.
        List<AgentFinding> found = read("findings of " + taskId,
                () -> localReviews.availableForAgent(taskId) ? localReviews.findingsForAgent(taskId) : ImmutableList.of(), ImmutableList.of());
        List<ReviewFinding> open = found.stream().map(AgentFinding::finding).filter(finding -> finding.state() == ReviewFinding.State.OPEN)
                .collect(toImmutableList());
        if (open.isEmpty()) {
            return Optional.empty();
        }
        long unanswered = found.stream()
                .filter(finding -> finding.finding().state() == ReviewFinding.State.OPEN)
                .filter(finding -> finding.messages().stream().noneMatch(message -> message.developerTaskId().filter(taskId::equals).isPresent()))
                .count();
        Optional<String> highest = open.stream().flatMap(finding -> finding.severity().stream()).map(AgendaReader::lower)
                .filter(SEVERITIES::contains).min(Comparator.comparingInt(SEVERITIES::indexOf));
        return Optional.of(new Findings(open.size(), (int) unanswered, highest));
    }

    private static List<Ask> pullRequestAsks(List<PullRequest> involved, Optional<String> viewer, Set<Long> mentioned, Map<Long, PrActivitySummary> latest,
            Map<Long, List<PrCommitLine>> afterReview, List<TeamCircle> circles)
    {
        ImmutableList.Builder<Ask> asks = ImmutableList.builder();
        for (PullRequest pr : involved) {
            if (pr.mine(viewer) || !open(pr)) {
                continue;
            }
            Optional<String> why = Optional.empty();
            Optional<Instant> since = Optional.empty();
            Optional<Integer> commits = Optional.empty();
            if (!pr.draft() && requested(pr, viewer) && (pr.reviewedAt() == null || pr.reviewRequestedAt() != null && pr.reviewedAt().isBefore(pr.reviewRequestedAt()))) {
                why = Optional.of("review_requested");
                since = Optional.ofNullable(pr.reviewRequestedAt());
            }
            // An approval is the user's last word until someone asks again or dismisses it, however often the author pushes.
            else if (pr.reviewedAt() != null && pr.handledAction() != HandledAction.APPROVED && afterReview.containsKey(pr.id())) {
                why = Optional.of("re_review");
                List<PrCommitLine> pushed = afterReview.get(pr.id());
                // It became the user's again with the first commit after their review, or with a re-request after that: one more push asks nothing new.
                // ponytail: the store keeps the newest 20 of them, so past that each push still dates the ask anew.
                since = Stream.of(pushed.getLast().committedAt(), pr.reviewRequestedAt()).filter(Objects::nonNull).max(Comparator.naturalOrder());
                commits = Optional.of(pushed.size());
            }
            // A mention the user answered is no ask until someone writes after them.
            else if (mentioned.contains(pr.id()) && Optional.ofNullable(latest.get(pr.id())).flatMap(PrActivitySummary::actor).filter(actor -> self(actor, viewer)).isEmpty()) {
                why = Optional.of("mentioned");
                // GitHub's mention search has no time; the newest activity, by someone other than the user, is when the thread last turned to them.
                since = Optional.ofNullable(latest.get(pr.id())).map(PrActivitySummary::timestamp);
            }
            if (why.isEmpty()) {
                continue;
            }
            asks.add(new Ask(AgendaRefs.pull(pr.repo(), pr.number()), why.orElseThrow(), clip(pr.title(), TITLE), Optional.ofNullable(pr.author()),
                    circle(circles, pr.repo(), pr.author()), since, Optional.of(pr.additions() + pr.deletions()),
                    Optional.ofNullable(pr.ciStatus()).map(status -> lower(status.name())), commits, Optional.empty()));
        }
        return asks.build();
    }

    private static List<Ask> issueAsks(Workspace workspace, List<RepositoryIssue> open, Optional<String> viewer, List<TeamCircle> circles, Map<String, RefInfo> refs,
            Set<String> snoozed)
    {
        if (viewer.isEmpty()) {
            return ImmutableList.of();
        }
        String repo = workspace.monitoredRepository().fullName();
        ImmutableList.Builder<Ask> asks = ImmutableList.builder();
        for (RepositoryIssue issue : open) {
            String ref = AgendaRefs.issue(workspace, issue.number());
            if (issue.assignees().stream().noneMatch(viewer.orElseThrow()::equalsIgnoreCase) || snoozed.contains(lower(ref))) {
                continue;
            }
            refs.putIfAbsent(ref, new RefInfo(Optional.of(issue.updatedAt()), Optional.of(workspace.id()), AgendaTarget.issue(repo, issue.number(), workspace.id())));
            asks.add(new Ask(ref, "assigned_issue", clip(issue.title(), TITLE), Optional.of(issue.author()), circle(circles, repo, issue.author()),
                    Optional.of(issue.updatedAt()), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty()));
        }
        return asks.build();
    }

    /** Open issues nobody has taken and the user did not open, for a focus pick when one falls in an area of theirs. */
    private static List<Other> untaken(Workspace workspace, List<RepositoryIssue> open, Optional<String> viewer, Set<String> snoozed)
    {
        String repo = workspace.monitoredRepository().fullName();
        return open.stream()
                .filter(issue -> issue.assignees().isEmpty() && viewer.filter(issue.author()::equalsIgnoreCase).isEmpty())
                .filter(issue -> !snoozed.contains(lower(AgendaRefs.issue(workspace, issue.number()))))
                .map(issue -> new Other(AgendaRefs.issue(workspace, issue.number()), AgendaTarget.issue(repo, issue.number(), workspace.id()), clip(issue.title(), TITLE),
                        Optional.of(issue.author()), Optional.empty(), Optional.of(issue.updatedAt()), issue.labels()))
                .collect(toImmutableList());
    }

    private static List<Ask> ticketAsks(List<JiraIssue> tickets, Map<String, RefInfo> refs)
    {
        return tickets.stream()
                .filter(ticket -> !"done".equals(ticket.status().category()))
                .map(ticket -> new Ask(ticketRef(ticket, refs), "assigned_jira", clip(ticket.key() + " " + ticket.title(), TITLE), Optional.empty(), false,
                        Optional.of(ticket.updatedAt()), Optional.empty(), Optional.empty(), Optional.empty(), Optional.of(ticket.status().name())))
                .collect(toImmutableList());
    }

    private static String ticketRef(JiraIssue ticket, Map<String, RefInfo> refs)
    {
        String ref = AgendaRefs.jira(ticket.cloudId(), ticket.id());
        refs.putIfAbsent(ref, new RefInfo(Optional.of(ticket.updatedAt()), ticket.workspace().map(workspace -> workspace.id()),
                AgendaTarget.jira(ticket.connectionId(), ticket.cloudId(), ticket.id(), ticket.workspace().map(workspace -> workspace.id())), Optional.of(ticket.key())));
        return ref;
    }

    private List<EpicEntry> epics(Workspace workspace, List<WorkItemView> work, Map<String, RefInfo> refs)
    {
        Map<String, List<WorkItemView>> byEpic = new LinkedHashMap<>();
        for (WorkItemView item : work) {
            item.epicId().ifPresent(epicId -> byEpic.computeIfAbsent(epicId, ignored -> new ArrayList<>()).add(item));
        }
        ImmutableList.Builder<EpicEntry> entries = ImmutableList.builder();
        byEpic.forEach((epicId, items) -> {
            Optional<Epic> epic = epics.find(epicId);
            if (epic.flatMap(Epic::concludedAt).isPresent()) {
                return;
            }
            Optional<EpicSource> source = epicSource(workspace, epicId);
            if (source.isEmpty()) {
                return;
            }
            int proposals = epic.map(value -> value.proposals().size()).orElse(0);
            int newChildren = epic.map(AgendaReader::newChildren).orElse(0);
            if (items.stream().noneMatch(ReadyWork::open) && proposals == 0 && newChildren == 0) {
                return;
            }
            String ref = AgendaRefs.epic(epicId);
            int doneCount = (int) items.stream().filter(item -> item.state() == WorkItem.State.DONE).count();
            int total = (int) items.stream().filter(item -> item.state() != WorkItem.State.DROPPED).count();
            String title = clip(source.orElseThrow().title(), TITLE);
            Optional<Instant> touched = items.stream().map(WorkItemView::updatedAt).max(Comparator.naturalOrder());
            refs.putIfAbsent(ref, new RefInfo(touched, Optional.of(workspace.id()), source.orElseThrow().target(), Optional.of("Epic · " + doneCount + "/" + total)));
            for (WorkItemView item : items) {
                // Work a task or receipt named first is still best named by its Epic.
                refs.put(AgendaRefs.work(item.id()), new RefInfo(Optional.of(item.updatedAt()), Optional.of(workspace.id()),
                        AgendaTarget.of(AgendaTarget.Kind.WORK, workspace.id(), item.id()), Optional.of(title + " · " + doneCount + "/" + total)));
            }
            List<Working> working = items.stream().filter(item -> item.state() == WorkItem.State.WORKING)
                    .map(item -> new Working(AgendaRefs.work(item.id()), clip(item.title(), TITLE), pullLink(item), ReadyWork.unblocks(item, items)))
                    .collect(toImmutableList());
            List<Ready> ready = ReadyWork.ready(items).stream().limit(READY)
                    .map(item -> new Ready(AgendaRefs.work(item.id()), clip(item.title(), TITLE), item.priority().name(), ReadyWork.unblocks(item, items)))
                    .collect(toImmutableList());
            int blocked = (int) items.stream().filter(item -> ReadyWork.open(item) && ReadyWork.waiting(item, items)).count();
            entries.add(new EpicEntry(ref, title, doneCount, total, blocked, proposals, newChildren, working, ready));
        });
        return entries.build();
    }

    /** What an Epic is called and where it opens: the work item, ticket or issue marked as the Epic. */
    public record EpicSource(String title, AgendaTarget target) {}

    /** An Epic of the workspace by its source, from the stores only; empty when the source is gone. */
    public Optional<EpicSource> epicSource(Workspace workspace, String epicId)
    {
        Optional<String> local = EpicSources.localId(epicId);
        if (local.isPresent()) {
            return workItemStore.find(local.orElseThrow()).filter(item -> item.workspaceId().equals(workspace.id()))
                    .map(item -> new EpicSource(item.title(), AgendaTarget.of(AgendaTarget.Kind.WORK, workspace.id(), item.id())));
        }
        Optional<EpicSources.Ticket> ticket = EpicSources.ticket(epicId);
        if (ticket.isPresent()) {
            return jira.getObject().cachedIssue(ticket.orElseThrow().cloudId(), ticket.orElseThrow().issueId())
                    .map(issue -> new EpicSource(issue.key() + " " + issue.title(), AgendaTarget.jira(issue.connectionId(), issue.cloudId(), issue.id(),
                            Optional.of(workspace.id()))));
        }
        Optional<IssueEpic> marker = markers.findEpic(workspace.issueHost(), EpicSources.issueId(epicId));
        return marker.map(found -> new EpicSource(issues.find(workspaces, workspace, found.number()).map(RepositoryIssue::title).orElse("#" + found.number()),
                AgendaTarget.issue(found.repo(), found.number(), workspace.id())));
    }

    private static int newChildren(Epic epic)
    {
        Set<String> synced = epic.synced().stream().map(EpicChild::identity).collect(toImmutableSet());
        return (int) epic.children().stream().filter(child -> !synced.contains(child.identity()) && !epic.dismissed().contains(child.identity())).count();
    }

    private static Optional<String> pullLink(WorkItemView item)
    {
        return item.links().stream().filter(link -> link.kind() == GoalItemKind.PULL_REQUEST).map(GoalItemView::key).findFirst().map(key -> "pr:" + key);
    }

    private List<HistoryDay> history(List<AgendaDay> days, Map<String, RefInfo> refs)
    {
        ImmutableList.Builder<HistoryDay> history = ImmutableList.builder();
        for (AgendaDay day : days) {
            Map<String, AgendaDone.Status> statuses = done.statuses(day);
            ImmutableList.Builder<HistoryItem> items = ImmutableList.builder();
            for (AgendaItem item : day.items()) {
                refs.putIfAbsent(item.ref(), new RefInfo(item.at(), item.workspaceId(), item.target(), item.where()));
                AgendaDone.Status status = statuses.getOrDefault(item.ref(), AgendaDone.Status.OPEN);
                items.add(new HistoryItem(item.ref(), lower(item.action().name()), lower(status.state().name())));
            }
            history.add(new HistoryDay(day.day().toString(), items.build()));
        }
        return history.build();
    }

    private static boolean circle(List<TeamCircle> circles, String repo, String login)
    {
        return login != null && circles.stream()
                .filter(circle -> circle.repositories().isEmpty() || circle.repositories().contains(lower(repo)))
                .anyMatch(circle -> circle.members().stream().anyMatch(member -> member.login().equalsIgnoreCase(login)));
    }

    private static Optional<AgendaRefs.Numbered> numbered(String key)
    {
        return AgendaRefs.numbered("pr:" + key);
    }

    private static boolean open(PullRequest pr)
    {
        return pr.mergedAt() == null && pr.closedAt() == null && (pr.state() == null || pr.state().equalsIgnoreCase("open"));
    }

    private static boolean requested(PullRequest pr, Optional<String> viewer)
    {
        return viewer.filter(login -> pr.requestedReviewers().stream().anyMatch(login::equalsIgnoreCase)).isPresent();
    }

    private static boolean self(String login, Optional<String> viewer)
    {
        return viewer.filter(login::equalsIgnoreCase).isPresent();
    }

    private static boolean after(Instant value, Instant since)
    {
        return value != null && value.isAfter(since);
    }

    private static String lower(String value)
    {
        return value.toLowerCase(Locale.ROOT);
    }

    /** One source's facts, or nothing when they cannot be read: a missing source narrows the agenda instead of failing it. */
    private static <T> T read(String what, Supplier<T> source, T fallback)
    {
        try {
            return source.get();
        }
        catch (RuntimeException failure) {
            log.warn("Agenda could not read {}: {}", what, failure.getMessage());
            return fallback;
        }
    }
}
