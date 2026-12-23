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
package io.github.shiftinglabs.shifting.app.assistant;

import com.google.common.base.Splitter;
import com.google.common.base.Suppliers;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import com.google.common.collect.Sets;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TaskState;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.app.agenda.AgendaReader;
import io.github.shiftinglabs.shifting.app.agenda.AgendaRefs;
import io.github.shiftinglabs.shifting.app.agent.RunningTask;
import io.github.shiftinglabs.shifting.app.agent.RunningTaskReader;
import io.github.shiftinglabs.shifting.app.agent.TaskActivityReader;
import io.github.shiftinglabs.shifting.app.agent.TaskMessage;
import io.github.shiftinglabs.shifting.app.assistant.AssistantRow.Kind;
import io.github.shiftinglabs.shifting.app.assistant.AssistantRow.Latest;
import io.github.shiftinglabs.shifting.app.jira.JiraService;
import io.github.shiftinglabs.shifting.app.service.credentials.CredentialService;
import io.github.shiftinglabs.shifting.app.service.epic.EpicSources;
import io.github.shiftinglabs.shifting.app.service.settings.ModelSettingsService;
import io.github.shiftinglabs.shifting.core.domain.AgendaTarget;
import io.github.shiftinglabs.shifting.core.domain.Epic;
import io.github.shiftinglabs.shifting.core.domain.PrActivitySummary;
import io.github.shiftinglabs.shifting.core.domain.PrReviewState;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.domain.PullRequestDetail;
import io.github.shiftinglabs.shifting.core.domain.RepositoryIssue;
import io.github.shiftinglabs.shifting.core.domain.RepositoryIssuePage;
import io.github.shiftinglabs.shifting.core.domain.StoredPrDetail;
import io.github.shiftinglabs.shifting.core.domain.WorkItem;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.review.AgentReview;
import io.github.shiftinglabs.shifting.core.review.AgentReviewStore;
import io.github.shiftinglabs.shifting.core.store.EpicStore;
import io.github.shiftinglabs.shifting.core.store.PrDetailStore;
import io.github.shiftinglabs.shifting.core.store.PullRequestStore;
import io.github.shiftinglabs.shifting.core.store.RepositoryIssueStore;
import io.github.shiftinglabs.shifting.core.store.WorkItemStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import io.github.shiftinglabs.shifting.integration.jira.JiraActivity;
import io.github.shiftinglabs.shifting.integration.jira.JiraActivityReader;
import io.github.shiftinglabs.shifting.integration.jira.JiraIssue;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableMap.toImmutableMap;
import static io.github.shiftinglabs.shifting.app.utils.ContextText.ellipsize;
import static java.util.Objects.requireNonNull;

/**
 * Reads the items the assistant names from what Shifting stores: the rows of the lists it showed, and what a search finds among pull
 * requests, repository issues, cached Jira tickets, tasks, work items and Epics. No hosting, Jira or provider request is made here.
 */
@Component
class AssistantRows
{
    private static final Logger log = LoggerFactory.getLogger(AssistantRows.class);
    // About a hundred words, as a pull request's excerpt; the panel folds a quote's Markdown to one line and cuts that.
    private static final int QUOTE = 800;
    // ponytail: a search reads each source and filters here; a query in the store once one of them outgrows these bounds.
    private static final int ISSUE_PAGE = 200;
    private static final int ISSUE_PAGES = 5;
    private static final int TASKS = 500;
    private static final Pattern NUMBER = Pattern.compile("#?(\\d{1,9})");
    private static final Pattern TICKET_KEY = Pattern.compile("[A-Z][A-Z0-9_]+-[1-9][0-9]*");
    /** What a task does while its turn or its automation is still at work; a settled turn leaves the task idle. */
    private static final Set<RunningTask.Status> WORKING = Sets.immutableEnumSet(RunningTask.Status.RUNNING, RunningTask.Status.WAITING, RunningTask.Status.BLOCKED);
    /** A pull request's timeline events in the words Home's Needs attention uses for them (EVENT_VERBS in its attention model). */
    private static final Map<String, String> EVENT_WORDS = ImmutableMap.<String, String>builder()
            .put("commented", "commented")
            .put("review_thread", "left a review comment")
            .put("committed", "pushed a commit")
            .put("review_request_removed", "removed a review request")
            .put("labeled", "added a label")
            .put("unlabeled", "removed a label")
            .put("renamed", "changed the title")
            .put("cross-referenced", "mentioned this")
            .put("head_ref_force_pushed", "force-pushed")
            .put("closed", "closed this")
            .put("merged", "merged this")
            .put("reopened", "reopened this")
            .put("convert_to_draft", "converted this to a draft")
            .put("ready_for_review", "marked this ready for review")
            .put("milestoned", "set the milestone")
            .put("demilestoned", "removed the milestone")
            .put("assigned", "changed the assignees")
            .put("unassigned", "changed the assignees")
            .put("added_to_merge_queue", "queued this for merge")
            .put("removed_from_merge_queue", "removed this from the merge queue")
            .buildOrThrow();

    private final PullRequestStore pullRequests;
    private final PrDetailStore details;
    private final RepositoryIssueStore issues;
    private final JiraService jira;
    private final JiraActivityReader jiraActivity;
    private final AgentTaskStore tasks;
    private final AgentReviewStore reviews;
    private final RunningTaskReader running;
    private final TaskActivityReader activities;
    private final WorkItemStore workItems;
    private final EpicStore epics;
    private final WorkspaceStore workspaces;
    private final AgendaReader agenda;
    private final ModelSettingsService models;
    private final CredentialService credentials;

    AssistantRows(
            PullRequestStore pullRequests,
            PrDetailStore details,
            RepositoryIssueStore issues,
            JiraService jira,
            JiraActivityReader jiraActivity,
            AgentTaskStore tasks,
            AgentReviewStore reviews,
            RunningTaskReader running,
            TaskActivityReader activities,
            WorkItemStore workItems,
            EpicStore epics,
            WorkspaceStore workspaces,
            AgendaReader agenda,
            ModelSettingsService models,
            CredentialService credentials)
    {
        this.pullRequests = requireNonNull(pullRequests, "pullRequests is null");
        this.details = requireNonNull(details, "details is null");
        this.issues = requireNonNull(issues, "issues is null");
        this.jira = requireNonNull(jira, "jira is null");
        this.jiraActivity = requireNonNull(jiraActivity, "jiraActivity is null");
        this.tasks = requireNonNull(tasks, "tasks is null");
        this.reviews = requireNonNull(reviews, "reviews is null");
        this.running = requireNonNull(running, "running is null");
        this.activities = requireNonNull(activities, "activities is null");
        this.workItems = requireNonNull(workItems, "workItems is null");
        this.epics = requireNonNull(epics, "epics is null");
        this.workspaces = requireNonNull(workspaces, "workspaces is null");
        this.agenda = requireNonNull(agenda, "agenda is null");
        this.models = requireNonNull(models, "models is null");
        this.credentials = requireNonNull(credentials, "credentials is null");
    }

    /**
     * Each ref that still resolves, as the panel draws it. A ref missing from the answer is gone; one whose store cannot be read now is
     * left out the same way, and the next read tries again.
     */
    Map<String, AssistantRow> rows(Collection<String> refs)
    {
        Shared shared = new Shared();
        return resolved(refs, ref -> row(ref, shared));
    }

    /** The same for a list that shows only titles and states: a pull request's stored activity, the long part of its row, is not read. */
    Map<String, AssistantRow> titles(Collection<String> refs)
    {
        Shared shared = new Shared();
        return resolved(refs, ref -> AgendaRefs.kind(ref) == AgendaRefs.Kind.PR ? pull(ref).map(pr -> title(pr).build()) : row(ref, shared));
    }

    private static Map<String, AssistantRow> resolved(Collection<String> refs, Function<String, Optional<AssistantRow>> read)
    {
        Map<String, AssistantRow> rows = new LinkedHashMap<>();
        for (String ref : ImmutableSet.copyOf(refs)) {
            try {
                read.apply(ref).ifPresent(row -> rows.put(ref, row));
            }
            catch (RuntimeException failure) {
                log.warn("The assistant could not read {}: {}", ref, failure.getMessage());
            }
        }
        return ImmutableMap.copyOf(rows);
    }

    /** What several rows need, read once for all of them and only when one does. */
    private final class Shared
    {
        final Supplier<List<Workspace>> watched = Suppliers.memoize(workspaces::findAll);
        final Supplier<Map<String, RunningTask>> running = Suppliers.memoize(() -> AssistantRows.this.running.current().stream()
                .collect(toImmutableMap(RunningTask::id, task -> task, (first, second) -> first)));
        final Supplier<Map<String, String>> agents = Suppliers.memoize(() -> models.get().providers().stream()
                .collect(toImmutableMap(ModelSettingsService.Provider::id, ModelSettingsService.Provider::label, (first, second) -> first)));
    }

    private Optional<AssistantRow> row(String ref, Shared shared)
    {
        return switch (AgendaRefs.kind(ref)) {
            case PR -> pull(ref).map(this::pullRequest);
            case ISSUE -> AgendaRefs.numbered(ref).flatMap(number -> AgendaRefs.issueWorkspace(number, workspaces)
                    .flatMap(workspace -> issues.find(workspaces, workspace, number.number()).map(issue -> issue(workspace, issue))));
            case JIRA -> Optional.of(Splitter.on(':').limit(2).splitToList(AgendaRefs.id(ref))).filter(parts -> parts.size() == 2)
                    .flatMap(parts -> jira.cachedIssue(parts.get(0), parts.get(1))).map(this::ticket);
            case TASK -> taskId(AgendaRefs.id(ref)).flatMap(tasks::find).flatMap(task -> task(task, shared));
            case REVIEW -> reviews.findReview(AgendaRefs.id(ref)).flatMap(review -> taskId(review.taskId()).flatMap(tasks::find).map(task -> review(review, task, shared)));
            case WORK -> workItems.find(AgendaRefs.id(ref)).map(this::work);
            case EPIC -> epic(AgendaRefs.id(ref), shared);
            default -> Optional.empty();
        };
    }

    private Optional<PullRequest> pull(String ref)
    {
        return AgendaRefs.numbered(ref).flatMap(number -> pullRequests.findIdByRepoAndNumber(number.repo(), number.number())).flatMap(pullRequests::findById);
    }

    private AssistantRow.Draft title(PullRequest pr)
    {
        return AssistantRow.row(AgendaRefs.pull(pr.repo(), pr.number()), Kind.PULL, pr.title(), AgendaTarget.pull(pr.id(), pr.repo(), pr.number(), workspace(pr)))
                .key(Optional.of("#" + pr.number()))
                .state(Optional.of(state(pr)));
    }

    private AssistantRow pullRequest(PullRequest pr)
    {
        Optional<String> viewer = credentials.cachedLogin();
        Optional<StoredPrDetail> detail = details.find(pr.id());
        // Each reviewer's latest verdict, as the pull request's page counts approvals; none until its reviews have been read once.
        List<PrReviewState> approving = detail.map(stored -> PrReviewState.latestVerdicts(stored.reviews()).stream().filter(review -> review.state().equals("APPROVED"))
                .collect(toImmutableList())).orElse(ImmutableList.of());
        Optional<Integer> approvals = detail.map(stored -> approving.size());
        boolean youApproved = viewer.filter(login -> approving.stream().anyMatch(review -> login.equalsIgnoreCase(review.login()))).isPresent();
        Optional<Latest> latest = Optional.ofNullable(details.findLatestActivities(ImmutableSet.of(pr.id())).get(pr.id())).map(activity -> latest(activity, viewer));
        return title(pr)
                .ci(Optional.ofNullable(pr.ciStatus()).filter(ci -> ci != PullRequestDetail.CiStatus.NONE).map(ci -> lower(ci.name())))
                .review(Optional.ofNullable(pr.reviewDecision()).map(AssistantRows::lower))
                .approvals(approvals)
                .mine(pr.mine(viewer))
                .mergeBlocked(pr.mergeBlocked())
                .youApproved(youApproved)
                .head(detail.map(stored -> stored.raw().headSha()))
                .at(at(pr))
                .latest(latest)
                .build();
    }

    private static Latest latest(PrActivitySummary activity, Optional<String> viewer)
    {
        String did = eventWords(activity, viewer);
        String text = activity.excerpt().filter(excerpt -> !excerpt.isBlank()).map(excerpt -> did + ": " + excerpt).orElse(did);
        // The user's own events read as theirs, the way a task's own messages do.
        Optional<String> by = activity.actor().map(actor -> viewer.filter(actor::equalsIgnoreCase).isPresent() ? "You" : actor);
        return new Latest(by, quote(text), activity.timestamp());
    }

    /** What a card quotes, its lines kept so the panel can fold its Markdown and HTML into one plain line. */
    private static String quote(String text)
    {
        return ellipsize(text.strip(), QUOTE);
    }

    /** What a pull request's latest event did, in the words Home's Needs attention uses; a review's verdict says more than that someone reviewed. */
    private static String eventWords(PrActivitySummary activity, Optional<String> viewer)
    {
        return switch (activity.event()) {
            case "reviewed" -> switch (activity.state().map(AssistantRows::lower).orElse("")) {
                case "approved" -> "approved these changes";
                case "changes_requested" -> "requested changes";
                default -> "reviewed";
            };
            case "review_requested" -> activity.requestedReviewer()
                    .map(reviewer -> viewer.filter(reviewer::equalsIgnoreCase).isPresent() ? "requested your review" : "requested review from " + reviewer)
                    .orElse("requested a review");
            default -> EVENT_WORDS.getOrDefault(activity.event(), "updated this pull request");
        };
    }

    private static AssistantRow issue(Workspace workspace, RepositoryIssue issue)
    {
        String repo = workspace.monitoredRepository().fullName();
        // The store keeps a repository's open issues only.
        return AssistantRow.row(AgendaRefs.issue(workspace, issue.number()), Kind.ISSUE, issue.title(), AgendaTarget.issue(repo, issue.number(), workspace.id()))
                .key(Optional.of("#" + issue.number()))
                .state(Optional.of("open"))
                .at(Optional.of(issue.updatedAt()))
                .build();
    }

    private AssistantRow ticket(JiraIssue ticket)
    {
        Optional<Latest> latest = jiraActivity.latest(ticket)
                .map(activity -> new Latest(activity.actor().map(person -> person.displayName()), quote(said(activity)), activity.at()));
        return AssistantRow.row(AgendaRefs.jira(ticket.cloudId(), ticket.id()), Kind.JIRA, ticket.title(),
                        AgendaTarget.jira(ticket.connectionId(), ticket.cloudId(), ticket.id(), ticket.workspace().map(link -> link.id())))
                .key(Optional.of(ticket.key()))
                .state(Optional.of(ticket.status().name()))
                .at(Optional.of(ticket.updatedAt()))
                .latest(latest)
                .build();
    }

    /** What a ticket's latest change did. */
    private static String said(JiraActivity activity)
    {
        return switch (activity.kind()) {
            case STATUS_CHANGED -> "moved to " + activity.to().map(status -> status.name()).orElse("another status");
            case COMMENTED -> activity.note().filter(note -> !note.isBlank()).map(note -> "commented: " + note).orElse("commented");
            case FIELDS_CHANGED -> "changed " + (activity.fields().isEmpty() ? "fields" : String.join(", ", activity.fields()));
        };
    }

    private Optional<AssistantRow> task(AgentTask task, Shared shared)
    {
        return task.workspaceId().map(workspace -> {
            Phase phase = phase(task, shared);
            return AssistantRow.row(AgendaRefs.task(task.id().toString()), Kind.TASK, task.title(), AgendaTarget.of(AgendaTarget.Kind.TASK, workspace, task.id().toString()))
                    .state(Optional.of(phase.name()))
                    .agent(Optional.of(phase.agent()))
                    .at(Optional.of(phase.since()))
                    .latest(phase.latest())
                    .build();
        });
    }

    private AssistantRow review(AgentReview review, AgentTask task, Shared shared)
    {
        Phase phase = phase(task, shared);
        return AssistantRow.row(AgendaRefs.review(review.id()), Kind.REVIEW, task.title(), AgendaTarget.of(AgendaTarget.Kind.REVIEW, review.workspaceId(), review.id()))
                .key(review.number().stream().mapToObj(number -> "#" + number).findFirst())
                .state(Optional.of(phase.name()))
                .agent(Optional.of(phase.agent()))
                .at(Optional.of(phase.since()))
                .latest(phase.latest())
                .build();
    }

    /**
     * Where a task's work stands, with what was said last: running, waiting or blocked while it works, idle while it waits for the user's
     * next message, and completed or failed once the task itself ended. Only an idle task can be completed.
     */
    private record Phase(String name, Instant since, String agent, Optional<Latest> latest) {}

    private Phase phase(AgentTask task, Shared shared)
    {
        Optional<RunningTask> now = Optional.ofNullable(shared.running.get().get(task.id().toString())).filter(value -> WORKING.contains(value.status()));
        // The sidebar keeps a turn that just completed or failed for a while; the task itself is open and idle until the user ends it.
        String name = task.state() == TaskState.OPEN ? now.map(value -> lower(value.status().name())).orElse("idle") : lower(task.state().name());
        String agent = shared.agents.get().getOrDefault(task.laneId().value(), task.laneId().value());
        Optional<Latest> latest = Optional.ofNullable(activities.read(ImmutableList.of(task)).get(task.id())).flatMap(activity -> activity.lastMessage())
                .map(message -> new Latest(Optional.of(message.author() == TaskMessage.Author.AGENT ? agent : "You"), quote(message.text()), message.at()));
        return new Phase(name, now.map(RunningTask::startedAt).orElse(task.updatedAt()), agent, latest);
    }

    private AssistantRow work(WorkItem item)
    {
        Optional<String> epic = item.epicId().flatMap(epicId -> workspaces.findById(item.workspaceId()).flatMap(workspace -> agenda.epicSource(workspace, epicId)))
                .map(AgendaReader.EpicSource::title);
        return AssistantRow.row(AgendaRefs.work(item.id()), Kind.WORK, item.title(), AgendaTarget.of(AgendaTarget.Kind.WORK, item.workspaceId(), item.id()))
                .state(Optional.of(lower(item.state().name())))
                .epic(epic)
                .at(Optional.of(item.updatedAt()))
                .build();
    }

    /**
     * The key Needs attention keeps an item's mark under, as the list builds it: a pull request by its row, an issue by its workspace's key,
     * and a ticket or a task by its ref. Empty for anything else, or an item Shifting does not have.
     */
    Optional<String> attentionKey(String ref)
    {
        return switch (AgendaRefs.kind(ref)) {
            case PR -> AgendaRefs.numbered(ref).flatMap(number -> pullRequests.findIdByRepoAndNumber(number.repo(), number.number())).map(id -> "pr:" + id);
            case ISSUE -> AgendaRefs.numbered(ref).flatMap(number -> AgendaRefs.issueWorkspace(number, workspaces).map(workspace -> workspace.issueKey(number.number())));
            case JIRA, TASK -> Optional.of(ref);
            default -> Optional.empty();
        };
    }

    /** The workspace an Epic belongs to: the one its record, its local work item, or any work in it names. */
    Optional<Workspace> epicWorkspace(String epicId)
    {
        return epicWorkspace(epicId, workspaces::findAll);
    }

    private Optional<Workspace> epicWorkspace(String epicId, Supplier<List<Workspace>> watched)
    {
        return epics.find(epicId).map(Epic::workspaceId).or(() -> EpicSources.localId(epicId).flatMap(workItems::find).map(WorkItem::workspaceId))
                .flatMap(workspaces::findById)
                .or(() -> watched.get().stream().filter(workspace -> workItems.list(workspace.id()).stream().anyMatch(item -> inEpic(item, epicId))).findFirst());
    }

    private Optional<AssistantRow> epic(String epicId, Shared shared)
    {
        return epicWorkspace(epicId, shared.watched).flatMap(found -> agenda.epicSource(found, epicId).map(source -> {
            List<WorkItem> work = workItems.list(found.id()).stream().filter(item -> inEpic(item, epicId)).collect(toImmutableList());
            int done = (int) work.stream().filter(item -> item.state() == WorkItem.State.DONE).count();
            int total = (int) work.stream().filter(item -> item.state() != WorkItem.State.DROPPED).count();
            Optional<String> state = epics.find(epicId).flatMap(Epic::concludedAt).map(ignored -> "concluded");
            return AssistantRow.row(AgendaRefs.epic(epicId), Kind.EPIC, source.title(), source.target())
                    .state(state)
                    .done(Optional.of(done))
                    .total(Optional.of(total))
                    .at(work.stream().map(WorkItem::updatedAt).max(Comparator.naturalOrder()))
                    .build();
        }));
    }

    /**
     * One item a search found.
     *
     * @param exact whether the query is its number or key, which ranks it first
     */
    record Found(String ref, String title, Optional<String> state, Optional<Instant> at, AgendaTarget target, boolean exact) {}

    /**
     * The items whose title holds every word of the query, or whose number or key is the query: exact numbers and keys first, then
     * the newest.
     */
    List<Found> search(String query)
    {
        String asked = query.strip();
        List<String> words = Splitter.on(Pattern.compile("\\s+")).omitEmptyStrings().splitToList(asked.toLowerCase(Locale.ROOT));
        Matcher numbered = NUMBER.matcher(asked);
        Optional<Integer> number = numbered.matches() ? Optional.of(Integer.parseInt(numbered.group(1))) : Optional.empty();
        List<Workspace> watched = workspaces.findAll();
        Map<String, Found> found = new LinkedHashMap<>();
        for (PullRequest pr : pullRequests.findAttentionCandidates()) {
            boolean exact = number.filter(value -> value == pr.number()).isPresent();
            if (exact || matches(pr.title(), words)) {
                add(found, new Found(AgendaRefs.pull(pr.repo(), pr.number()), pr.title(), Optional.of(state(pr)), at(pr),
                        AgendaTarget.pull(pr.id(), pr.repo(), pr.number(), workspace(pr)), exact));
            }
        }
        for (Workspace workspace : watched) {
            issues(workspace, words, number, found);
            List<WorkItem> items = workItems.list(workspace.id());
            for (WorkItem item : items) {
                if (matches(item.title(), words)) {
                    add(found, new Found(AgendaRefs.work(item.id()), item.title(), Optional.of(lower(item.state().name())), Optional.of(item.updatedAt()),
                            AgendaTarget.of(AgendaTarget.Kind.WORK, workspace.id(), item.id()), false));
                }
            }
            epics(workspace, items, words, found);
        }
        boolean savedKey = false;
        for (JiraIssue ticket : jira.searchableCachedIssues()) {
            boolean exact = ticket.key().equalsIgnoreCase(asked);
            savedKey |= exact;
            if (exact || matches(ticket.key() + " " + ticket.title(), words)) {
                add(found, found(ticket, exact));
            }
        }
        String key = asked.toUpperCase(Locale.ROOT);
        if (!savedKey && TICKET_KEY.matcher(key).matches()) {
            unsaved(key).ifPresent(ticket -> add(found, found(ticket, true)));
        }
        for (AgentTask task : tasks.listRecent(TASKS)) {
            // A review task is found by its pull request; only the user's own tasks are found by title.
            if (task.interactive() && task.workspaceId().isPresent() && matches(task.title(), words)) {
                add(found, new Found(AgendaRefs.task(task.id().toString()), task.title(), Optional.of(lower(task.state().name())), Optional.of(task.updatedAt()),
                        AgendaTarget.of(AgendaTarget.Kind.TASK, task.workspaceId().orElseThrow(), task.id().toString()), false));
            }
        }
        return found.values().stream()
                .sorted(Comparator.comparing((Found item) -> !item.exact()).thenComparing(item -> item.at().orElse(Instant.MIN), Comparator.reverseOrder()))
                .collect(toImmutableList());
    }

    /** The repository's open issues that match, the most recently updated first, and the issue the query numbers wherever it is. */
    private void issues(Workspace workspace, List<String> words, Optional<Integer> number, Map<String, Found> found)
    {
        String repo = workspace.monitoredRepository().fullName();
        number.flatMap(value -> issues.find(workspaces, workspace, value)).ifPresent(issue -> add(found, found(workspace, repo, issue, true)));
        for (int page = 0; page < ISSUE_PAGES; page++) {
            RepositoryIssuePage read = issues.findPage(workspaces, workspace, page, ISSUE_PAGE);
            read.issues().stream().filter(issue -> matches(issue.title(), words)).forEach(issue -> add(found, found(workspace, repo, issue, false)));
            if (!read.hasMore()) {
                return;
            }
        }
    }

    /** The workspace's Epics, named by their sources, with the work that belongs to them. */
    private void epics(Workspace workspace, List<WorkItem> items, List<String> words, Map<String, Found> found)
    {
        Set<String> epicIds = new LinkedHashSet<>();
        epics.list(workspace.id()).forEach(epic -> epicIds.add(epic.id()));
        items.forEach(item -> item.epicId().ifPresent(epicIds::add));
        for (String epicId : epicIds) {
            agenda.epicSource(workspace, epicId).filter(source -> matches(source.title(), words)).ifPresent(source -> {
                Optional<Instant> touched = items.stream().filter(item -> inEpic(item, epicId)).map(WorkItem::updatedAt).max(Comparator.naturalOrder());
                Optional<String> state = epics.find(epicId).flatMap(Epic::concludedAt).map(ignored -> "concluded");
                add(found, new Found(AgendaRefs.epic(epicId), source.title(), state, touched, source.target(), false));
            });
        }
    }

    private static Found found(Workspace workspace, String repo, RepositoryIssue issue, boolean exact)
    {
        // The store keeps a repository's open issues only.
        return new Found(AgendaRefs.issue(workspace, issue.number()), issue.title(), Optional.of("open"), Optional.of(issue.updatedAt()),
                AgendaTarget.issue(repo, issue.number(), workspace.id()), exact);
    }

    /** The first source to find an item names it; a match by its number or key ranks it first wherever it was found. */
    private static void add(Map<String, Found> found, Found item)
    {
        found.merge(item.ref(), item, (first, again) -> again.exact() && !first.exact() ? again : first);
    }

    private static Found found(JiraIssue ticket, boolean exact)
    {
        return new Found(AgendaRefs.jira(ticket.cloudId(), ticket.id()), ticket.key() + " " + ticket.title(), Optional.of(ticket.status().name()),
                Optional.of(ticket.updatedAt()), AgendaTarget.jira(ticket.connectionId(), ticket.cloudId(), ticket.id(), ticket.workspace().map(link -> link.id())), exact);
    }

    /** A key no saved ticket has, read from Jira now. Each Jira request has its own timeout, which bounds the wait. */
    private Optional<JiraIssue> unsaved(String key)
    {
        try {
            return jira.readByKey(key, Optional.empty(), () -> {});
        }
        catch (RuntimeException failure) {
            log.debug("Jira ticket {} not read: {}", key, failure.toString());
            return Optional.empty();
        }
    }

    private static boolean matches(String title, List<String> words)
    {
        String text = title.toLowerCase(Locale.ROOT);
        return !words.isEmpty() && words.stream().allMatch(text::contains);
    }

    private static boolean inEpic(WorkItem item, String epicId)
    {
        return item.epicId().filter(epicId::equals).isPresent();
    }

    static String state(PullRequest pr)
    {
        if (pr.mergedAt() != null) {
            return "merged";
        }
        if (pr.closedAt() != null || "closed".equalsIgnoreCase(pr.state())) {
            return "closed";
        }
        return pr.draft() ? "draft" : "open";
    }

    private static Optional<Instant> at(PullRequest pr)
    {
        return Optional.ofNullable(pr.activityAt()).or(() -> Optional.ofNullable(pr.updatedAt()));
    }

    /** The workspace on the request's repository, a watched one first. */
    private Optional<String> workspace(PullRequest pr)
    {
        return pullRequests.findHostingIdentity(pr.id()).flatMap(identity -> workspaces.findByHostingRepositoryId(identity.repositoryId())).map(Workspace::id);
    }

    static Optional<TaskId> taskId(String id)
    {
        try {
            return Optional.of(TaskId.valueOf(id));
        }
        catch (IllegalArgumentException notATask) {
            return Optional.empty();
        }
    }

    private static String lower(String value)
    {
        return value.toLowerCase(Locale.ROOT);
    }
}
