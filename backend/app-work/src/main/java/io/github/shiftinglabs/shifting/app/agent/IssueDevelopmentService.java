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
package io.github.shiftinglabs.shifting.app.agent;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.util.concurrent.Striped;
import io.github.shiftinglabs.shifting.agent.core.AgentConflictException;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskService;
import io.github.shiftinglabs.shifting.agent.core.AgentTurn;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTurnStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentUnitOfWork;
import io.github.shiftinglabs.shifting.app.config.WriteVersion;
import io.github.shiftinglabs.shifting.app.jira.JiraService;
import io.github.shiftinglabs.shifting.app.workitem.GoalReferenceReader;
import io.github.shiftinglabs.shifting.app.workitem.WorkItemService;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceException;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceIssueService;
import io.github.shiftinglabs.shifting.core.domain.HostedIssueSource;
import io.github.shiftinglabs.shifting.core.domain.IssueEpic;
import io.github.shiftinglabs.shifting.core.domain.IssueTask;
import io.github.shiftinglabs.shifting.core.domain.JiraIssueSource;
import io.github.shiftinglabs.shifting.core.domain.JiraIssueTask;
import io.github.shiftinglabs.shifting.core.domain.PullRequestIdentity;
import io.github.shiftinglabs.shifting.core.domain.RepositoryIssue;
import io.github.shiftinglabs.shifting.core.domain.RepositoryIssuePage;
import io.github.shiftinglabs.shifting.core.domain.WorkItem;
import io.github.shiftinglabs.shifting.core.domain.WorkItemLink;
import io.github.shiftinglabs.shifting.core.domain.WorkItemLink.PullRequestUpdates;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.store.IssueDevelopmentStore;
import io.github.shiftinglabs.shifting.core.store.JiraIssueTaskStore;
import io.github.shiftinglabs.shifting.core.store.RepositoryIssueStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import io.github.shiftinglabs.shifting.integration.jira.JiraIssue;
import io.github.shiftinglabs.shifting.integration.jira.JiraIssueLocks;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.Lock;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Supplier;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableMap.toImmutableMap;
import static io.github.shiftinglabs.shifting.app.utils.Locks.withLock;
import static java.nio.charset.StandardCharsets.UTF_8;
import static java.util.Objects.requireNonNull;
import static java.util.concurrent.TimeUnit.MILLISECONDS;
import static java.util.function.Function.identity;

/** Source-local admission for ordinary interactive tasks; execution stays in the existing task service. */
@Service
public class IssueDevelopmentService
{
    private static final Logger log = LoggerFactory.getLogger(IssueDevelopmentService.class);
    private static final Duration LINKED_READS = Duration.ofSeconds(5);
    private static final List<String> ISSUE_TABLES = ImmutableList.of("hosting_issue_rows", "hosting_issue_sync", "watched_repo_workspaces");

    private final IssueDevelopmentStore sources;
    private final JiraIssueTaskStore jiraSources;
    private final JiraService jira;
    private final RepositoryIssueStore issues;
    private final WorkspaceStore workspaces;
    private final AgentTaskService tasks;
    private final AgentTaskStore taskStore;
    private final AgentTurnStore turns;
    private final AgentUnitOfWork unitOfWork;
    private final WorkspaceIssueService remote;
    private final Clock clock;
    private final WorkItemService workItems;
    private final WriteVersion writes;
    private final Striped<Lock> sourceLocks = Striped.lock(64);
    private final Map<String, OpenIssues> openIssues = new ConcurrentHashMap<>();

    public IssueDevelopmentService(IssueDevelopmentStore sources, RepositoryIssueStore issues, WorkspaceStore workspaces,
            AgentTaskService tasks, AgentTaskStore taskStore, AgentUnitOfWork unitOfWork, WorkspaceIssueService remote,
            Clock clock, AgentTurnStore turns, WorkItemService workItems, JiraIssueTaskStore jiraSources, JiraService jira, WriteVersion writes)
    {
        this.writes = requireNonNull(writes, "writes is null");
        this.sources = requireNonNull(sources, "sources is null");
        this.jiraSources = requireNonNull(jiraSources, "jiraSources is null");
        this.jira = requireNonNull(jira, "jira is null");
        this.issues = requireNonNull(issues, "issues is null");
        this.workspaces = requireNonNull(workspaces, "workspaces is null");
        this.tasks = requireNonNull(tasks, "tasks is null");
        this.taskStore = requireNonNull(taskStore, "taskStore is null");
        this.unitOfWork = requireNonNull(unitOfWork, "unitOfWork is null");
        this.remote = requireNonNull(remote, "remote is null");
        this.clock = requireNonNull(clock, "clock is null");
        this.workItems = requireNonNull(workItems, "workItems is null");
        this.turns = requireNonNull(turns, "turns is null");
    }

    public Metadata metadata(String workspaceId, long issueId)
    {
        String host = workspace(workspaceId).issueHost();
        return metadata(host, issueId, sources.findEpic(host, issueId), sources.findTask(host, issueId));
    }

    /** {@link #metadata(String, long)} for a page of issues, with one read of each store. */
    public Map<Long, Metadata> metadata(String workspaceId, List<Long> issueIds)
    {
        String host = workspace(workspaceId).issueHost();
        Map<Long, IssueEpic> epics = sources.findEpics(host, issueIds);
        Map<Long, IssueTask> tasks = sources.findTasks(host, issueIds);
        return issueIds.stream().distinct().collect(toImmutableMap(identity(),
                issueId -> metadata(host, issueId, Optional.ofNullable(epics.get(issueId)), Optional.ofNullable(tasks.get(issueId)))));
    }

    private static Metadata metadata(String host, long issueId, Optional<IssueEpic> epic, Optional<IssueTask> task)
    {
        return new Metadata(WorkItemLink.issueIdentity(host, issueId), epic.map(IssueEpic::isEpic).orElse(false),
                task.map(link -> new TaskLink(link.taskId(), link.workspaceId())));
    }

    public Metadata setEpic(String workspaceId, int number, boolean epic)
    {
        Workspace workspace = WorkspaceException.requireWorkspace(workspaces, workspaceId);
        RepositoryIssue issue = issue(workspace, number);
        Lock lock = sourceLocks.get(workspace.issueHost() + ":" + issue.id());
        return withLock(lock, () -> {
            return unitOfWork.execute(() -> {
                sources.saveEpic(new IssueEpic(workspace.issueHost(), issue.id(), workspace.monitoredRepository().fullName(), number, epic, clock.instant()));
                if (!epic) {
                    workItems.releaseEpic(workspaceId, WorkItemLink.issueIdentity(workspace.issueHost(), issue.id()));
                }
                return metadata(workspaceId, issue.id());
            });
        });
    }

    public RepositoryIssuePage attention(String workspaceId)
    {
        Workspace workspace = WorkspaceException.requireWorkspace(workspaces, workspaceId);
        return issues.findPage(workspaces, workspace, 0, Integer.MAX_VALUE);
    }

    /**
     * The same issues without their text, about 90% of their size, kept until one of their tables is written: Today, the recap and Decide
     * each read every open issue as Home opens. {@link WorkspaceIssueService} reads one issue with its text.
     */
    public RepositoryIssuePage attentionWithoutBodies(String workspaceId)
    {
        String version = writes.current(ISSUE_TABLES);
        OpenIssues cached = openIssues.get(workspaceId);
        if (cached == null || !cached.version().equals(version)) {
            RepositoryIssuePage page = attention(workspaceId);
            List<RepositoryIssue> rows = page.issues().stream()
                    .map(issue -> new RepositoryIssue(issue.id(), issue.number(), issue.title(), "", issue.author(), issue.authorAvatarUrl(), issue.htmlUrl(),
                            issue.labels(), issue.assignees(), issue.commentCount(), issue.createdAt(), issue.updatedAt(), issue.status()))
                    .collect(toImmutableList());
            cached = new OpenIssues(version, new RepositoryIssuePage(page.repositoryId(), page.repository(), rows, page.page(), page.pageSize(), page.totalIssues(),
                    page.hasMore(), page.syncedAt()));
            openIssues.put(workspaceId, cached);
        }
        return cached.page();
    }

    private record OpenIssues(String version, RepositoryIssuePage page) {}

    public Optional<Source<HostedIssueSource>> source(String taskId)
    {
        return sources.findByTaskId(taskId).map(link -> source(taskId, link.source(), link.instructions().orElse("")));
    }

    public Optional<Source<JiraIssueSource>> jiraSource(String taskId)
    {
        return jiraSources.findByTaskId(taskId).map(link -> source(taskId, link.source(), link.instructions()));
    }

    private <T> Source<T> source(String taskId, T issue, String instructions)
    {
        return new Source<>(issue, turns.list(TaskId.valueOf(taskId)).stream().filter(turn -> turn.developmentOrigin().isEmpty())
                .findFirst().map(AgentTurn::id).map(Object::toString), instructions);
    }

    /** Publication is verified by the delivery coordinator. Only its original source may receive the update. */
    public void pullRequestPublished(String taskId, PullRequestIdentity pull)
    {
        workItems.publishedPullRequest(taskId, pull).ifPresent(attempt -> {
            if (attempt.jiraSource().isPresent() && attempt.updates().map(PullRequestUpdates::commentOnPublish).orElse(true)) {
                jira.pullRequestPublished(taskId, pull.url());
            }
            if (attempt.issueSource().isPresent() && attempt.updates().filter(PullRequestUpdates::commentOnPublish).isPresent()) {
                workItems.forTask(taskId).ifPresent(item -> comment(item, attempt, "published", pull.url()));
            }
        });
    }

    public void pullRequestEnded(String workspaceId, String id, String key, String url, boolean merged)
    {
        WorkItem item = workItems.requireItem(workspaceId, id);
        item.links().stream().filter(link -> link.updates().filter(PullRequestUpdates::commentOnClose).isPresent())
                .filter(link -> item.history().stream().anyMatch(event -> event.operationId().equals(WorkItemService.publication(link.reference().key(), key))))
                .forEach(link -> comment(item, link, merged ? "merged" : "closed without merging", url));
    }

    private void comment(WorkItem item, WorkItemLink attempt, String state, String url)
    {
        String id = attempt.reference().key();
        String operation = UUID.nameUUIDFromBytes((id + "\n" + state + "\n" + url).getBytes(UTF_8)).toString();
        String body = "Pull request " + state + ": " + url;
        if (item.history().stream().anyMatch(event -> event.operationId().equals(operation))) {
            return;
        }
        attempt.jiraSource().ifPresent(ticket -> JiraIssueLocks.withLock(ticket.cloudId(), ticket.issueId(), () -> {
            if (jiraSources.findBySource(ticket.cloudId(), ticket.issueId()).filter(link -> link.taskId().equals(id)).isPresent()) {
                send(item, operation, body, () -> jira.comment(ticket.connectionId(), ticket.cloudId(), ticket.issueId(), body, ImmutableMap.of(), operation, Optional.empty()));
            }
            return null;
        }));
        attempt.issueSource().ifPresent(issue -> withLock(sourceLocks.get(issue.host() + ":" + issue.issueId()), () -> {
            Workspace workspace = workspace(item.workspaceId());
            if (workspace.issueHost().equals(issue.host()) && workspace.monitoredRepository().fullName().equalsIgnoreCase(issue.repo())
                    && sources.findTask(issue.host(), issue.issueId()).filter(link -> link.taskId().equals(id)).isPresent()) {
                send(item, operation, body, () -> remote.comment(item.workspaceId(), issue.number(), body));
            }
            return null;
        }));
    }

    private void send(WorkItem item, String operation, String body, Runnable write)
    {
        if (!workItems.beginComment(item, operation, "Posting an update. " + body)) {
            return;
        }
        try {
            write.run();
            workItems.receipt(item.workspaceId(), item.id(), operation + ":posted", "Posted an update. " + body);
        }
        catch (RuntimeException failure) {
            workItems.receipt(item.workspaceId(), item.id(), operation + ":failed", "Could not confirm the update. Check the source before posting again. " + body);
            throw failure;
        }
    }

    public void requireAttachedSources(TaskId taskId, Optional<IssueSourceInput> issue, Optional<JiraSourceInput> jira)
    {
        if (issue.isEmpty() && sources.findByTaskId(taskId.toString()).isPresent()) {
            throw new AgentConflictException("Retry this task with its issue source attached.");
        }
        if (jira.isEmpty() && jiraSources.findByTaskId(taskId.toString()).isPresent()) {
            throw new AgentConflictException("Retry this task with its Jira source attached.");
        }
    }

    /** Holds the same canonical issue lock as Epic changes through task creation and initial-turn admission. */
    public AgentTask start(String workspaceId, TaskId taskId, IssueSourceInput input, String instructions,
            Function<HostedIssueSource, AgentTask> create, boolean requireObservedVersion)
    {
        Workspace workspace = WorkspaceException.requireWorkspace(workspaces, workspaceId);
        Lock lock = sourceLocks.get(workspace.issueHost() + ":" + input.issueId());
        return withLock(lock, () -> {
            Optional<IssueTask> linked = sources.findTask(workspace.issueHost(), input.issueId());
            if (linked.isPresent()) {
                IssueTask link = linked.orElseThrow();
                checkArgument(link.source().number() == input.number()
                        && link.source().repo().equalsIgnoreCase(workspace.monitoredRepository().fullName()), "Issue does not belong to this workspace");
                Optional<AgentTask> resumed = resume(workspaceId, taskId, input.replaces(), instructions,
                        new Attempt(link.taskId(), link.workspaceId(), link.instructions(), "issue"),
                        () -> metadata(workspaceId, input.issueId()).isEpic(), () -> create.apply(link.source()));
                if (resumed.isPresent()) {
                    return resumed.orElseThrow();
                }
            }
            RepositoryIssue cached = issue(workspace, input.number());
            checkArgument(cached.id() == input.issueId(), "Issue identity changed");
            if (metadata(workspaceId, input.issueId()).isEpic()) {
                throw new AgentConflictException("This issue is an Epic. Unmark it before starting development.");
            }
            workItems.requireStartable(workspaceId, WorkItemLink.issueIdentity(workspace.issueHost(), input.issueId()));
            if (!cached.updatedAt().equals(input.updatedAt())) {
                throw changed();
            }
            HostedIssueSource fresh = remote.source(workspaceId, input.number(), true);
            checkArgument(fresh.issueId() == input.issueId() && fresh.host().equals(workspace.issueHost())
                    && fresh.repo().equalsIgnoreCase(workspace.monitoredRepository().fullName()), "Issue identity changed");
            if (!fresh.title().equals(cached.title()) || !fresh.body().equals(cached.body()) || requireObservedVersion && !fresh.updatedAt().equals(input.updatedAt())) {
                workspaces.findHostingRepositoryId(workspaceId).ifPresent(id -> issues.updateContent(id, input.number(), fresh.title(), fresh.body(), fresh.updatedAt()));
                throw changed();
            }
            if (taskStore.find(taskId).isPresent()) {
                throw new AgentConflictException("Task already exists without this issue source: " + taskId);
            }
            return create.apply(fresh);
        });
    }

    /** Called only after worktree preparation; these two durable facts commit together. */
    public void persistTask(AgentTask task, HostedIssueSource source, String instructions)
    {
        unitOfWork.execute(() -> {
            Workspace current = workspace(task.workspaceId().orElseThrow());
            if (!current.issueHost().equals(source.host()) || !current.monitoredRepository().fullName().equalsIgnoreCase(source.repo())) {
                throw new AgentConflictException("Workspace issue repository changed. Refresh the issue before starting development.");
            }
            taskStore.insert(task);
            workItems.recordAttempt(task, GoalReferenceReader.issueLink(source, clock.instant()));
            // Another attempt takes the issue from the ended one, which keeps its source and stays the work item's earlier attempt.
            sources.findTask(source.host(), source.issueId()).filter(previous -> !previous.taskId().equals(task.id().toString()))
                    .ifPresent(previous -> sources.retireTask(previous.taskId()));
            sources.insertTask(new IssueTask(task.id().toString(), task.workspaceId().orElseThrow(), source, Optional.of(instructions), clock.instant()));
            return null;
        });
    }

    public AgentTask start(String workspaceId, TaskId taskId, JiraSourceInput input, String instructions,
            Function<JiraIssueSource, AgentTask> create, Runnable beforeTransition, boolean requireObservedVersion)
    {
        workspace(workspaceId);
        AtomicBoolean created = new AtomicBoolean();
        AgentTask started = JiraIssueLocks.withLock(input.cloudId(), input.issueId(), () -> {
            Optional<JiraIssueTask> linked = jiraSources.findBySource(input.cloudId(), input.issueId());
            if (linked.isPresent()) {
                JiraIssueTask link = linked.orElseThrow();
                Optional<AgentTask> resumed = resume(workspaceId, taskId, input.replaces(), instructions,
                        new Attempt(link.taskId(), link.workspaceId(), Optional.of(link.instructions()), "ticket"),
                        () -> false, () -> create.apply(link.source()));
                if (resumed.isPresent()) {
                    return resumed.orElseThrow();
                }
            }
            requireRunnable(jira.issue(input.connectionId(), input.cloudId(), input.issueId()), input, workspaceId);
            workItems.requireStartable(workspaceId, WorkItemLink.jiraIdentity(input.cloudId(), input.issueId()));
            JiraIssue fresh = jira.refreshIssue(input.connectionId(), input.cloudId(), input.issueId());
            requireRunnable(fresh, input, workspaceId);
            checkArgument(!requireObservedVersion || fresh.updatedAt().equals(input.updatedAt()), "Jira issue changed; refresh before starting development");
            if (taskStore.find(taskId).isPresent()) {
                throw new AgentConflictException("Task already exists without this Jira source: " + taskId);
            }
            if ("new".equalsIgnoreCase(fresh.status().category())) {
                fresh = requireObservedVersion ? jira.startDevelopment(fresh, beforeTransition) : jira.startDevelopment(fresh);
                requireRunnable(fresh, input, workspaceId);
            }
            created.set(true);
            return create.apply(new JiraIssueSource(input.connectionId(), fresh.cloudId(), fresh.id(), fresh.key(), fresh.url(), fresh.title(), fresh.body(), fresh.updatedAt()));
        });
        // A retry of the same start, or another attempt from the accepted source, keeps what the first start saved and needs no Jira.
        if (created.get()) {
            readLinkedTickets(input);
        }
        return started;
    }

    /**
     * Saves the tickets the ticket points to for read_issue_context, waiting at most {@link #LINKED_READS}; reads still running then save when
     * they finish. It runs once the ticket's lock is free: saving each linked ticket takes that ticket's lock stripe, which this one may share.
     */
    private void readLinkedTickets(JiraSourceInput input)
    {
        FutureTask<Void> read = new FutureTask<>(() -> {
            jira.readLinkedTickets(input.connectionId(), input.cloudId(), input.issueId());
            return null;
        });
        Thread.ofVirtual().name("jira-linked-tickets").start(read);
        try {
            read.get(LINKED_READS.toMillis(), MILLISECONDS);
        }
        catch (TimeoutException slow) {
            log.debug("Linked Jira tickets of {} still reading", input.key());
        }
        catch (ExecutionException failure) {
            log.debug("Linked Jira tickets of {} not read: {}", input.key(), failure.getCause().toString());
        }
        catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    /** Cache-only check while the guarded task/source transaction is admitted; source fetching remains outside it. */
    public void requireCurrent(String workspaceId, HostedIssueSource source)
    {
        Workspace workspace = workspace(workspaceId);
        RepositoryIssue cached = issue(workspace, source.number());
        checkArgument(workspace.issueHost().equals(source.host()) && workspace.monitoredRepository().fullName().equalsIgnoreCase(source.repo())
                && cached.id() == source.issueId() && cached.updatedAt().equals(source.updatedAt()) && cached.title().equals(source.title())
                && cached.body().equals(source.body()), "Issue changed before task admission");
    }

    public void requireCurrent(String workspaceId, JiraIssueSource source)
    {
        JiraIssue cached = jira.issue(source.connectionId(), source.cloudId(), source.issueId());
        requireRunnable(cached, new JiraSourceInput(source.connectionId(), source.cloudId(), source.issueId(), source.key(), source.title(), source.body(),
                source.updatedAt(), Optional.empty()), workspaceId);
        checkArgument(cached.updatedAt().equals(source.updatedAt()), "Jira issue changed before task admission");
    }

    private void requireRunnable(JiraIssue issue, JiraSourceInput input, String workspaceId)
    {
        checkArgument(issue.connectionId().equals(input.connectionId()) && issue.cloudId().equals(input.cloudId()) && issue.id().equals(input.issueId()),
                "Jira issue identity changed");
        if (issue.workspace().isEmpty()) {
            throw new AgentConflictException("Assign a Shifting workspace before starting development.");
        }
        if (!issue.workspace().orElseThrow().id().equals(workspaceId)) {
            throw new AgentConflictException("This Jira ticket is assigned to another workspace. Refresh it before starting development.");
        }
        if (issue.isEpic() || jira.isEpic(input.cloudId(), input.issueId())) {
            throw new AgentConflictException("This Jira issue is an Epic. Unmark it before starting development.");
        }
        if (issue.hasChildren()) {
            throw new AgentConflictException("This Jira issue has children. Start development from a leaf issue.");
        }
        if ("done".equalsIgnoreCase(issue.status().category())) {
            throw new AgentConflictException("This Jira issue is done. Refresh it before starting development.");
        }
        if (!issue.key().equals(input.key()) || !issue.title().equals(input.title()) || !issue.body().equals(input.body())) {
            throw new AgentConflictException("Jira issue changed. Refresh it before starting development.");
        }
    }

    /** The prepared task and accepted Jira association commit before the first turn can start. */
    public void persistTask(AgentTask task, JiraIssueSource source, String instructions)
    {
        unitOfWork.execute(() -> {
            String workspaceId = task.workspaceId().orElseThrow();
            workspace(workspaceId);
            taskStore.insert(task);
            workItems.recordAttempt(task, GoalReferenceReader.jiraLink(source, clock.instant()));
            // Another attempt takes the ticket from the ended one, which keeps its source and stays the work item's earlier attempt.
            jiraSources.findBySource(source.cloudId(), source.issueId()).filter(previous -> !previous.taskId().equals(task.id().toString()))
                    .ifPresent(previous -> jiraSources.retire(previous.taskId()));
            jiraSources.insert(new JiraIssueTask(task.id().toString(), workspaceId, source, instructions, clock.instant()));
            return null;
        });
    }

    /** Empty means a replacement may proceed through the source's current eligibility checks. */
    private Optional<AgentTask> resume(String workspaceId, TaskId taskId, Optional<String> replaces, String instructions,
            Attempt previous, BooleanSupplier reopenOnly, Supplier<AgentTask> retry)
    {
        boolean another = replaces.filter(previous.taskId()::equals).isPresent() && !previous.taskId().equals(taskId.toString());
        if (!another) {
            if (!previous.taskId().equals(taskId.toString()) || reopenOnly.getAsBoolean()) {
                return Optional.of(tasks.getInteractive(previous.workspaceId(), TaskId.valueOf(previous.taskId())));
            }
            checkArgument(previous.workspaceId().equals(workspaceId), "Task belongs to another workspace");
            if (previous.instructions().filter(instructions::equals).isEmpty()) {
                throw new AgentConflictException("Task creation request changed: " + taskId);
            }
            return Optional.of(retry.get());
        }
        checkArgument(previous.workspaceId().equals(workspaceId), "Task belongs to another workspace");
        // An idle open task is still the attempt, and a delivery still under way belongs to it.
        AgentTask current = taskStore.find(TaskId.valueOf(previous.taskId()))
                .orElseThrow(() -> new AgentConflictException("The " + previous.subject() + "'s task is gone."));
        if (!current.state().terminal() || current.developmentContinuationUnfinished()) {
            throw new AgentConflictException("The " + previous.subject() + "'s task has not ended. Continue it, or end it before starting another attempt.");
        }
        return Optional.empty();
    }

    private record Attempt(String taskId, String workspaceId, Optional<String> instructions, String subject) {}

    private static AgentConflictException changed()
    {
        return new AgentConflictException("Issue changed. Refresh the issue before starting development.");
    }

    private Workspace workspace(String id)
    {
        return workspaces.findById(id).orElseThrow(() -> WorkspaceException.notFound(id));
    }

    private RepositoryIssue issue(Workspace workspace, int number)
    {
        return issues.find(workspaces, workspace, number)
                .orElseThrow(() -> new AgentConflictException("Issue is no longer available locally. Refresh issues before starting development."));
    }

    public record Source<T>(T issue, Optional<String> initialTurnId, String instructions) {}

    public record TaskLink(String taskId, String workspaceId) {}

    /** {@code epicId} is the identity work items name this issue by once it is an Epic. */
    public record Metadata(String epicId, boolean isEpic, Optional<TaskLink> developmentTask) {}
}
