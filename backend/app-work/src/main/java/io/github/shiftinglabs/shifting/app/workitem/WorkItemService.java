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
package io.github.shiftinglabs.shifting.app.workitem;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentUnitOfWork;
import io.github.shiftinglabs.shifting.app.service.epic.EpicSources;
import io.github.shiftinglabs.shifting.core.domain.CloseRule;
import io.github.shiftinglabs.shifting.core.domain.GoalItem;
import io.github.shiftinglabs.shifting.core.domain.GoalItemKind;
import io.github.shiftinglabs.shifting.core.domain.PullRequestIdentity;
import io.github.shiftinglabs.shifting.core.domain.WorkItem;
import io.github.shiftinglabs.shifting.core.domain.WorkItemContextLink;
import io.github.shiftinglabs.shifting.core.domain.WorkItemEvent;
import io.github.shiftinglabs.shifting.core.domain.WorkItemLink;
import io.github.shiftinglabs.shifting.core.domain.WorkItemLink.PullRequestUpdates;
import io.github.shiftinglabs.shifting.core.store.EpicStore;
import io.github.shiftinglabs.shifting.core.store.WorkItemStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableMap.toImmutableMap;
import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static io.github.shiftinglabs.shifting.app.workspace.WorkspaceException.requireWorkspace;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkText;
import static java.util.Objects.requireNonNull;
import static java.util.stream.Collectors.joining;

@Service
public class WorkItemService
{
    /** History markers of the close rule: the rule set, and receipts of a close done, failed or put off. */
    static final String CLOSE_RULE = "CLOSE_RULE";
    static final String CLOSED = "closed:";
    static final String CLOSE_FAILED = "close-failed:";
    static final String CLOSE_DISMISSED = "close-dismissed:";

    private final WorkItemStore items;
    private final WorkspaceStore workspaces;
    private final GoalReferenceReader references;
    private final EpicSources epics;
    private final EpicStore epicRecords;
    private final AgentTaskStore tasks;
    private final AgentUnitOfWork unitOfWork;
    private final Clock clock;

    public WorkItemService(WorkItemStore items, WorkspaceStore workspaces, GoalReferenceReader references, EpicSources epics, EpicStore epicRecords,
            AgentTaskStore tasks, AgentUnitOfWork unitOfWork, Clock clock)
    {
        this.items = requireNonNull(items, "items is null");
        this.workspaces = requireNonNull(workspaces, "workspaces is null");
        this.references = requireNonNull(references, "references is null");
        this.epics = requireNonNull(epics, "epics is null");
        this.epicRecords = requireNonNull(epicRecords, "epicRecords is null");
        this.tasks = requireNonNull(tasks, "tasks is null");
        this.unitOfWork = requireNonNull(unitOfWork, "unitOfWork is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    public List<WorkItemView> list(String workspaceId)
    {
        requireWorkspace(workspaces, workspaceId);
        return items.list(workspaceId).stream().map(this::view).collect(toImmutableList());
    }

    List<WorkItemView> openForPullRequest(String workspaceId, String pullRequestKey)
    {
        return items.openForPullRequest(workspaceId, pullRequestKey).stream().map(this::view).collect(toImmutableList());
    }

    public WorkItemView create(String workspaceId, String id, String title, WorkItem.Kind kind, String criteria, WorkItem.CompletionRule rule)
    {
        requireWorkspace(workspaces, workspaceId);
        UUID.fromString(id);
        return insert(workspaceId, id, Optional.empty(), title, kind, criteria, rule, "");
    }

    /** New work at the end of an Epic's order. */
    public WorkItemView createInEpic(String workspaceId, String id, String epicId, String title, WorkItem.Kind kind, String criteria, WorkItem.CompletionRule rule)
    {
        requireWorkspace(workspaces, workspaceId);
        UUID.fromString(id);
        epics.require(workspaceId, epicId);
        checkArgument(!EpicSources.localEpicId(id).equals(epicId), "An Epic cannot be its own work");
        return insert(workspaceId, id, Optional.of(epicId), title, kind, criteria, rule, "epic:" + epicId + "|");
    }

    private WorkItemView insert(String workspaceId, String id, Optional<String> epicId, String title, WorkItem.Kind kind, String criteria,
            WorkItem.CompletionRule rule, String scope)
    {
        String name = checkText(title, "title", 500).trim();
        return unitOfWork.execute(() -> {
            Optional<WorkItem> existing = items.find(id);
            String fingerprint = scope + name + "|" + kind + "|" + criteria + "|" + rule;
            if (existing.isPresent()) {
                WorkItem item = requireItem(workspaceId, id);
                checkArgument(item.history().getFirst().fingerprint().equals(fingerprint), "Work item creation request changed");
                return view(item);
            }
            Instant now = clock.instant();
            WorkItem item = new WorkItem(id, workspaceId, name, kind, criteria, rule, WorkItem.State.PLANNED, 0, ImmutableList.of(),
                    ImmutableList.of(new WorkItemEvent(id, fingerprint, "CREATED",
                            "Work item accepted: " + name + "\nSuccess: " + criteria + "\nCompletion: " + completionText(rule), now)), now, now,
                    WorkItem.Priority.NORMAL, ImmutableList.of(), epicId, nextEpicRank(workspaceId, epicId), ImmutableList.of(), Optional.empty());
            items.insert(item);
            return view(item);
        });
    }

    /** Updates contextual references without changing source ownership, execution state or planning membership. */
    public WorkItemView changeContextLinks(String workspaceId, String itemId, long expectedRevision, List<WorkItemContextLink> links, String summary)
    {
        List<WorkItemContextLink> contextLinks = ImmutableList.copyOf(links);
        return unitOfWork.execute(() -> {
            WorkItem item = requireItem(workspaceId, itemId);
            if (item.contextLinks().equals(contextLinks)) {
                return view(item);
            }
            requireRevision(item, expectedRevision);
            Instant now = clock.instant();
            WorkItem next = item.withContextLinks(contextLinks).revised(now, new WorkItemEvent(UUID.randomUUID().toString(), "", "CONTEXT_UPDATED", summary, now));
            update(next, item.revision());
            return view(next);
        });
    }

    /**
     * Picks up what the work's tasks connect to now, such as the pull request a task published after the work was linked. Concluded work
     * keeps the evidence it was decided on, and a source or task another work item owns stays with it.
     */
    public WorkItemView linkRelated(String workspaceId, String id)
    {
        WorkItem current = requireItem(workspaceId, id);
        if (concluded(current)) {
            return view(current);
        }
        List<WorkItemLink> related = current.links().stream().filter(link -> link.reference().kind() == GoalItemKind.TASK)
                .flatMap(link -> references.related(workspaceId, link).stream()).collect(toImmutableList());
        return unitOfWork.execute(() -> {
            WorkItem item = requireItem(workspaceId, id);
            List<WorkItemLink> added = related.stream()
                    .filter(link -> item.links().stream().noneMatch(old -> old.identity().equals(link.identity())))
                    .filter(link -> items.findByIdentity(link.identity()).isEmpty())
                    .collect(toImmutableList());
            if (added.isEmpty() || concluded(item)) {
                return view(item);
            }
            return view(saveLinks(item, item.epicId(), added, "Linked what its task published"));
        });
    }

    /** Links a pull request or an agent task from any repository; the work's source, state and planning stay as they are. */
    public WorkItemView link(String workspaceId, String id, long expectedRevision, GoalItemKind kind, String key)
    {
        requireLinkable(kind);
        WorkItemLink link = references.requireLink(workspaceId, kind, key);
        return unitOfWork.execute(() -> {
            WorkItem item = requireItem(workspaceId, id);
            if (item.links().stream().anyMatch(old -> old.identity().equals(link.identity()))) {
                return view(item);
            }
            requireRevision(item, expectedRevision);
            // A pull request may cover several work items; a task is the work of one.
            Optional<WorkItem> owner = kind == GoalItemKind.TASK ? items.findByIdentity(link.identity()).filter(other -> !other.id().equals(id)) : Optional.empty();
            if (owner.isPresent()) {
                throw conflict("This task is the work of " + owner.orElseThrow().title() + ". Link its pull request instead.");
            }
            return view(saveLinks(item, item.epicId(), ImmutableList.of(link), "Linked " + linkName(link)));
        });
    }

    /** Removes a linked pull request or task; the issue or ticket the work comes from stays. */
    public WorkItemView unlink(String workspaceId, String id, long expectedRevision, GoalItemKind kind, String key)
    {
        requireLinkable(kind);
        return unitOfWork.execute(() -> {
            WorkItem item = requireItem(workspaceId, id);
            Optional<WorkItemLink> removed = item.links().stream().filter(link -> link.reference().kind() == kind && link.reference().key().equalsIgnoreCase(key)).findFirst();
            if (removed.isEmpty()) {
                return view(item);
            }
            requireRevision(item, expectedRevision);
            checkArgument(open(item), "Reopen before changing what concluded work links");
            Instant now = clock.instant();
            WorkItem next = item.withLinks(item.links().stream().filter(link -> link != removed.orElseThrow()).collect(toImmutableList()))
                    .revised(now, new WorkItemEvent(UUID.randomUUID().toString(), "", "UNLINKED", "Unlinked " + linkName(removed.orElseThrow()), now));
            update(next, item.revision());
            return view(next);
        });
    }

    private static void requireLinkable(GoalItemKind kind)
    {
        checkArgument(kind == GoalItemKind.PULL_REQUEST || kind == GoalItemKind.TASK, "Only a pull request or a task can be linked here");
    }

    private static String linkName(WorkItemLink link)
    {
        return link.reference().kind() == GoalItemKind.PULL_REQUEST ? link.reference().key() : "task " + link.reference().title();
    }

    private static boolean concluded(WorkItem item)
    {
        return item.state() == WorkItem.State.DONE || item.state() == WorkItem.State.DROPPED;
    }

    /**
     * Rejects a task for work that is concluded, belongs to another workspace, or has an issue or ticket, before preparing a worktree.
     * Published work starts through its source, which attaches the attempt to the same retained work item.
     */
    public void requireAttemptable(String workspaceId, String id)
    {
        requireAttemptable(requireItem(workspaceId, id), workspaceId);
    }

    /** Validates the observed work before preparation; the same check runs again with the task/source write. */
    public void requireNewAttempt(String workspaceId, String id, long expectedRevision)
    {
        WorkItem item = requireItem(workspaceId, id);
        requireRevision(item, expectedRevision);
        requireStartable(item, workspaceId);
        checkArgument(item.links().stream().filter(link -> link.reference().kind() == GoalItemKind.TASK)
                .map(link -> TaskId.valueOf(link.reference().key())).flatMap(taskId -> tasks.find(taskId).stream())
                .noneMatch(task -> !task.state().terminal()), "Open the work item's existing task instead of starting another");
    }

    /** The caller acquires expiring authorization before this short transaction; no Java lock is taken while holding SQLite. */
    public void admitAttempt(String workspaceId, String id, long expectedRevision, Runnable persist)
    {
        unitOfWork.execute(() -> {
            requireNewAttempt(workspaceId, id, expectedRevision);
            persist.run();
            return null;
        });
    }

    /** Save the user's choices in the same transaction as the new attempt. Opening an existing task never rewrites its choices. */
    public void admitConfiguredAttempt(TaskId taskId, String sourceId, Optional<Long> revision, WorkItem.CompletionRule completionRule,
            Optional<PullRequestUpdates> updates, Optional<CloseRule> rule, Runnable persist)
    {
        unitOfWork.execute(() -> {
            Optional<WorkItem> previous = updates.isPresent() ? items.findByIdentity(sourceId) : items.find(sourceId);
            checkArgument(previous.map(WorkItem::revision).equals(revision), "The work changed. Open Start again.");
            persist.run();
            String identity = WorkItemLink.taskIdentity(taskId.toString());
            WorkItem item = items.findByIdentity(identity).orElseThrow();
            checkArgument(source(item).map(WorkItemLink::identity).orElse(item.id()).equals(sourceId), "The work's source changed. Open Start again.");
            List<WorkItemLink> links = item.links().stream().map(link -> link.identity().equals(identity)
                    ? new WorkItemLink(identity, link.reference(), link.issueSource(), link.jiraSource(), updates) : link).collect(toImmutableList());
            WorkItem configured = item.withScope(item.title(), item.acceptanceCriteria(), completionRule).withCloseRule(rule).withLinks(links);
            if (!configured.equals(item)) {
                String detail = "Task started. " + completionText(completionRule) + "."
                        + updates.filter(PullRequestUpdates::commentOnPublish).map(value -> " Comment when published.").orElse("")
                        + updates.filter(PullRequestUpdates::commentOnClose).map(value -> " Comment on merge or close.").orElse("")
                        + rule.map(value -> value.mode() == CloseRule.Mode.AUTO ? " Close automatically." : " Ask before closing.").orElse("")
                        + rule.filter(CloseRule::includeUnmerged).map(value -> " Include PRs closed without merging.").orElse("");
                Instant now = clock.instant();
                update(configured.revised(now, new WorkItemEvent("start:" + taskId, "", CLOSE_RULE, detail, now)), item.revision());
            }
            return null;
        });
    }

    /** Called only after worktree preparation: the task and the attempt it is for commit together. */
    public void persistAttempt(AgentTask task, String id)
    {
        unitOfWork.execute(() -> {
            String workspaceId = task.workspaceId().orElseThrow();
            WorkItem item = requireItem(workspaceId, id);
            requireAttemptable(item, workspaceId);
            tasks.insert(task);
            saveLinks(item, item.epicId(), ImmutableList.of(GoalReferenceReader.taskLink(task)), "Execution attempt started");
            return null;
        });
    }

    private void requireAttemptable(WorkItem item, String workspaceId)
    {
        requireStartable(item, workspaceId);
        checkArgument(item.links().stream().noneMatch(link -> link.reference().kind() == GoalItemKind.ISSUE || link.reference().kind() == GoalItemKind.JIRA),
                "Start work with an issue or ticket from its source");
    }

    /** Rejects a new attempt on concluded or another workspace's work before task creation prepares a worktree. */
    public void requireStartable(String workspaceId, String sourceIdentity)
    {
        items.findByIdentity(sourceIdentity).ifPresent(item -> requireStartable(item, workspaceId));
    }

    /**
     * Called in the existing task/source transaction, before the first turn is admitted. It takes no Java lock:
     * the caller holds the only database connection, so waiting here would deadlock against a write waiting for it.
     */
    public void recordAttempt(AgentTask task, WorkItemLink source)
    {
        String workspaceId = task.workspaceId().orElseThrow();
        WorkItem item = items.findByIdentity(source.identity()).orElseGet(() -> newLinked(workspaceId, source));
        requireStartable(item, workspaceId);
        WorkItemLink taskLink = GoalReferenceReader.taskLink(task);
        WorkItemLink attempt = new WorkItemLink(taskLink.identity(), taskLink.reference(), source.issueSource(), source.jiraSource());
        saveLinks(item, item.epicId(), ImmutableList.of(source, attempt), "Execution attempt started");
    }

    public Optional<WorkItem> forTask(String taskId)
    {
        return items.findByIdentity(WorkItemLink.taskIdentity(taskId));
    }

    /** Only the verified publication path associates a PR with this attempt's permission to post updates. */
    public Optional<WorkItemLink> publishedPullRequest(String taskId, PullRequestIdentity pull)
    {
        String identity = WorkItemLink.taskIdentity(taskId);
        return unitOfWork.execute(() -> items.findByIdentity(identity).flatMap(item -> {
            WorkItemLink task = item.links().stream().filter(link -> link.identity().equals(identity)).findFirst().orElseThrow();
            if (task.updates().isEmpty() || !open(item)) {
                return Optional.of(task);
            }
            String key = GoalItem.numberedKey(pull.pullRequest().repoFullName(), pull.pullRequest().number());
            String operation = publication(taskId, key);
            if (item.history().stream().noneMatch(event -> event.operationId().equals(operation))) {
                var workspace = requireWorkspace(workspaces, item.workspaceId());
                checkArgument(workspace.monitoredRepository().fullName().equalsIgnoreCase(pull.baseRepository().fullName()), "The publication repository changed");
                Instant now = clock.instant();
                GoalItem ref = new GoalItem(GoalItemKind.PULL_REQUEST, key, "#" + pull.pullRequest().number(), key, now);
                WorkItemLink link = new WorkItemLink("PULL_REQUEST:" + workspace.issueHost() + ":" + key, ref);
                saveLinks(item, item.epicId(), ImmutableList.of(link), "Linked " + key);
                receipt(item.workspaceId(), item.id(), operation, "Task published " + key);
            }
            return Optional.of(task);
        }));
    }

    public static String publication(String taskId, String key)
    {
        return "published:" + taskId + ":" + key;
    }

    /** Atomically binds the previewed revision before any remote request. A lost response cannot silently publish twice. */
    public WorkItem beginPublication(String workspaceId, String id, long revision, String operationId, String destination)
    {
        return unitOfWork.execute(() -> {
            WorkItem item = requireItem(workspaceId, id);
            requireRevision(item, revision);
            checkArgument(item.history().stream().noneMatch(event -> event.action().equals("PUBLISH_STARTED")
                    && item.history().stream().noneMatch(done -> done.operationId().equals(event.operationId() + ":settled"))),
                    "A publication may already have succeeded. Link the existing issue or ticket before publishing again.");
            record(workspaceId, id, operationId, "PUBLISH_STARTED", destination);
            return item;
        });
    }

    public void publicationRejected(String workspaceId, String id, String operationId)
    {
        record(workspaceId, id, operationId + ":settled", "PUBLISH_REJECTED", "The destination rejected this publication; the item remains local.");
    }

    /** Publication preserves local identity, scope and attempts, even for work that has already finished. */
    public WorkItemView published(String workspaceId, String id, WorkItemLink source, String operationId)
    {
        return unitOfWork.execute(() -> {
            WorkItem item = requireItem(workspaceId, id);
            items.findByIdentity(source.identity()).ifPresent(owner -> checkArgument(owner.id().equals(id), "Source belongs to another work item"));
            if (item.links().stream().noneMatch(link -> link.identity().equals(source.identity()))) {
                Instant now = clock.instant();
                update(item.withLinks(ImmutableList.<WorkItemLink>builder().addAll(item.links()).add(source).build()).revised(now), item.revision());
            }
            record(workspaceId, id, operationId + ":settled", "PUBLISHED", "Linked " + source.reference().label());
            return view(requireItem(workspaceId, id));
        });
    }

    /** Records a task result in the work item's history, once per operation; it does not change the item's state. */
    public void receipt(String workspaceId, String id, String operationId, String detail)
    {
        record(workspaceId, id, operationId, "RECEIPT", detail);
    }

    /**
     * Concludes open work done on a merged delivery once a merge is recorded on it and its pull requests are settled, as accepting it would.
     * A merge the user reopened the work after does not conclude it again; the next one does.
     */
    public void deliver(String workspaceId, String id)
    {
        unitOfWork.execute(() -> {
            WorkItem item = requireItem(workspaceId, id);
            boolean merged = item.history().reversed().stream().takeWhile(event -> !event.action().equals("REOPEN"))
                    .anyMatch(event -> event.action().equals("RECEIPT") && event.operationId().startsWith("merged:"));
            if (!open(item) || item.completionRule() != WorkItem.CompletionRule.MERGED_DELIVERY || !merged) {
                return null;
            }
            List<GoalItemView> pulls = pulls(workspaceId, item);
            if (!delivered(pulls)) {
                return null;
            }
            Instant now = clock.instant();
            update(item.withState(WorkItem.State.DONE).revised(now, new WorkItemEvent("delivered:" + item.revision(), "", "DELIVERED", deliveryText(pulls), now)),
                    item.revision());
            return null;
        });
    }

    /** Reserve the send before contacting the host. A lost reply must not cause another post on refresh. */
    public boolean beginComment(WorkItem item, String operation, String detail)
    {
        return record(item.workspaceId(), item.id(), operation, "COMMENT_STARTED", detail);
    }

    private boolean record(String workspaceId, String id, String operationId, String action, String detail)
    {
        return unitOfWork.execute(() -> {
            WorkItem item = requireItem(workspaceId, id);
            if (item.history().stream().anyMatch(event -> event.operationId().equals(operationId))) {
                return false;
            }
            Instant now = clock.instant();
            update(item.revised(now, new WorkItemEvent(operationId, "", action, detail, now)), item.revision());
            return true;
        });
    }

    public WorkItemView change(String workspaceId, String id, WorkItemCommand command)
    {
        return unitOfWork.execute(() -> {
            WorkItem item = requireItem(workspaceId, id);
            Optional<WorkItemEvent> replay = item.history().stream().filter(event -> event.operationId().equals(command.operationId())).findFirst();
            if (replay.isPresent()) {
                checkArgument(replay.orElseThrow().fingerprint().equals(command.toString()), "Operation content changed");
                return view(item);
            }
            requireRevision(item, command.expectedRevision());
            WorkItem.State state = item.state();
            String title = item.title();
            String criteria = item.acceptanceCriteria();
            WorkItem.CompletionRule rule = item.completionRule();
            WorkItem.Priority priority = item.priority();
            List<String> blockedBy = item.blockedBy();
            List<WorkItem> released = ImmutableList.of();
            String detail = command.detail().trim();
            switch (command.action()) {
                case EDIT -> {
                    checkArgument(state != WorkItem.State.DONE && state != WorkItem.State.DROPPED, "Reopen before changing accepted scope");
                    title = command.title().map(String::trim).orElse(title);
                    criteria = command.acceptanceCriteria().map(String::trim).orElse(criteria);
                    rule = command.completionRule().orElse(rule);
                    detail = "Updated accepted scope: " + title + " · " + criteria + " · " + completionText(rule);
                }
                case BEGIN -> {
                    checkArgument(state == WorkItem.State.PLANNED, "Only planned work can begin");
                    state = WorkItem.State.WORKING;
                    detail = "Work started";
                }
                case ACCEPT -> {
                    checkArgument(state != WorkItem.State.DONE && state != WorkItem.State.DROPPED, "Work is already concluded");
                    // One click can settle what the user accepts against, as when quick-added work or a ticket closed upstream is accepted.
                    criteria = command.acceptanceCriteria().map(String::trim).orElse(criteria);
                    rule = command.completionRule().orElse(rule);
                    checkText(criteria, "acceptanceCriteria");
                    checkText(detail, "accepted result and scope coverage");
                    if (rule == WorkItem.CompletionRule.MERGED_DELIVERY) {
                        List<GoalItemView> pulls = pulls(workspaceId, item);
                        checkArgument(delivered(pulls), "Link a merged PR and refresh the others until each is merged or closed before accepting delivery");
                        detail += "\n" + deliveryText(pulls);
                    }
                    detail = "User accepted all criteria: " + criteria + "\n" + detail;
                    state = WorkItem.State.DONE;
                }
                case FINISH -> {
                    checkArgument(state != WorkItem.State.DONE, "Work is already finished");
                    state = WorkItem.State.DONE;
                    detail = "Marked finished by user";
                }
                case DROP -> {
                    checkArgument(state != WorkItem.State.DROPPED, "Work is already dropped");
                    checkText(detail, "reason");
                    // Dropped work is not done: the work waiting on it changes only through the user's decision.
                    released = dependents(workspaceId, id);
                    List<String> waiting = released.stream().filter(WorkItemService::open).map(WorkItem::title).collect(toImmutableList());
                    if (!waiting.isEmpty() && !command.releaseDependents()) {
                        throw conflict("Waiting on this work: " + String.join(", ", waiting) + ". Drop it and remove those dependencies, or keep it.");
                    }
                    state = WorkItem.State.DROPPED;
                }
                case REOPEN -> {
                    checkArgument(state == WorkItem.State.DONE || state == WorkItem.State.DROPPED, "Only concluded work can reopen");
                    checkText(detail, "reason");
                    state = WorkItem.State.WORKING;
                }
                case PRIORITIZE -> {
                    priority = command.priority().orElseThrow(() -> new IllegalArgumentException("priority is required"));
                    detail = "Priority set to " + words(priority);
                }
                case BLOCK -> {
                    checkArgument(open(item), "Reopen before changing what concluded work waits on");
                    String blocker = command.blocker().orElseThrow(() -> new IllegalArgumentException("blocker is required"));
                    WorkItem other = requireItem(workspaceId, blocker);
                    checkArgument(!blocker.equals(id), "Work cannot wait on itself");
                    checkArgument(item.epicId().isPresent() && other.epicId().equals(item.epicId()), "Work can wait only on work of its own Epic");
                    checkArgument(other.state() != WorkItem.State.DROPPED, "Dropped work cannot block anything");
                    checkArgument(!waitsOn(workspaceId, blocker, id), other.title() + " already waits on this work");
                    blockedBy = blockedBy.contains(blocker) ? blockedBy : ImmutableList.<String>builder().addAll(blockedBy).add(blocker).build();
                    detail = "Waits on " + other.title();
                }
                case UNBLOCK -> {
                    String blocker = command.blocker().orElseThrow(() -> new IllegalArgumentException("blocker is required"));
                    checkArgument(blockedBy.contains(blocker), "This work does not wait on that item");
                    blockedBy = blockedBy.stream().filter(value -> !value.equals(blocker)).collect(toImmutableList());
                    detail = "No longer waits on " + items.find(blocker).map(WorkItem::title).orElse("removed work");
                }
            }
            Instant now = clock.instant();
            WorkItem updated = item.withScope(title, criteria, rule).withState(state).withPriority(priority).withBlockedBy(blockedBy)
                    .revised(now, new WorkItemEvent(command.operationId(), command.toString(), command.action().name(), detail, now));
            update(updated, item.revision());
            for (WorkItem dependent : released) {
                update(dependent.withBlockedBy(dependent.blockedBy().stream().filter(value -> !value.equals(id)).collect(toImmutableList()))
                        .revised(now, new WorkItemEvent(command.operationId() + ":" + dependent.id(), "", "UNBLOCK",
                                "No longer waits on " + title + ", which was dropped: " + detail, now)), dependent.revision());
            }
            return view(updated);
        });
    }

    private List<WorkItemView> order(String workspaceId, String epicId, List<String> ids)
    {
        return unitOfWork.execute(() -> {
            Map<String, WorkItem> work = items.list(workspaceId).stream().filter(item -> item.epicId().filter(epicId::equals).isPresent())
                    .collect(toImmutableMap(WorkItem::id, item -> item));
            if (ids.size() != work.size() || !ImmutableSet.copyOf(ids).equals(work.keySet())) {
                throw conflict("The Epic's work changed. Order it again.");
            }
            Instant now = clock.instant();
            ImmutableList.Builder<WorkItemView> ordered = ImmutableList.builder();
            for (int rank = 0; rank < ids.size(); rank++) {
                WorkItem item = work.get(ids.get(rank));
                if (item.epicRank() != rank) {
                    WorkItem moved = item.withEpic(item.epicId(), rank).revised(now);
                    update(moved, item.revision());
                    item = moved;
                }
                ordered.add(view(item));
            }
            return ordered.build();
        });
    }

    private Optional<WorkItem> findOwner(String workspaceId, List<WorkItemLink> links)
    {
        LinkedHashMap<String, WorkItem> found = new LinkedHashMap<>();
        for (WorkItemLink link : links) {
            items.findByIdentity(link.identity()).ifPresent(item -> found.put(item.id(), item));
        }
        // Also recognize PRs connected to already retained task identities, including a later publication.
        for (WorkItem item : items.list(workspaceId)) {
            if (item.links().stream().flatMap(link -> references.related(workspaceId, link).stream())
                    .anyMatch(existing -> links.stream().anyMatch(link -> link.identity().equals(existing.identity())))) {
                found.put(item.id(), item);
            }
        }
        checkArgument(found.size() <= 1, "These references belong to different work items; link the intended PR explicitly");
        return found.values().stream().findFirst();
    }

    private WorkItem newLinked(String workspaceId, WorkItemLink source)
    {
        Instant now = clock.instant();
        String id = UUID.randomUUID().toString();
        WorkItem item = new WorkItem(id, workspaceId, source.reference().title(), WorkItem.Kind.DEVELOP, "",
                WorkItem.CompletionRule.MERGED_DELIVERY, WorkItem.State.PLANNED, 0, ImmutableList.of(source),
                ImmutableList.of(new WorkItemEvent(id, source.identity(), "CREATED", "Accepted work from " + source.reference().label(), now)), now, now,
                WorkItem.Priority.NORMAL, ImmutableList.of(), Optional.empty(), 0, ImmutableList.of(), Optional.empty());
        items.insert(item);
        return item;
    }

    private WorkItem saveLinks(WorkItem item, Optional<String> epicId, List<WorkItemLink> links, String reason)
    {
        if (epicId.isPresent()) {
            String parent = epicId.orElseThrow();
            checkArgument(!EpicSources.localEpicId(item.id()).equals(parent)
                    && item.links().stream().noneMatch(link -> link.identity().equals(parent))
                    && links.stream().noneMatch(link -> link.identity().equals(parent)), "An Epic cannot be its own work");
            checkArgument(!isLocalEpic(item), "Unmark this work item's Epic before adding it to another Epic");
        }
        LinkedHashMap<String, WorkItemLink> all = new LinkedHashMap<>();
        item.links().forEach(link -> all.put(link.identity(), link));
        links.forEach(link -> all.putIfAbsent(link.identity(), link));
        List<WorkItemLink> linked = ImmutableList.copyOf(all.values());
        if (item.links().equals(linked) && item.epicId().equals(epicId)) {
            return item;
        }
        WorkItem.State state = item.state();
        checkArgument(linked.equals(item.links()) || state != WorkItem.State.DONE && state != WorkItem.State.DROPPED, "Reopen before adding evidence to concluded work");
        if (state == WorkItem.State.PLANNED && linked.stream().anyMatch(link -> link.reference().kind() == GoalItemKind.TASK)) {
            state = WorkItem.State.WORKING;
        }
        long epicRank = item.epicRank();
        if (!epicId.equals(item.epicId())) {
            if (item.epicId().isPresent()) {
                requireNoDependencies(item.workspaceId(), item);
            }
            epicRank = nextEpicRank(item.workspaceId(), epicId);
        }
        Instant now = clock.instant();
        WorkItem next = item.withState(state).withLinks(linked).withEpic(epicId, epicRank)
                .revised(now, new WorkItemEvent(UUID.randomUUID().toString(), "", "LINKED", reason, now));
        update(next, item.revision());
        return next;
    }

    /**
     * Puts a source, task or pull request in an Epic: the work that already owns it joins, leaving any other Epic, or new work takes its title.
     * An Epic's own issue or ticket cannot be its work.
     */
    public EpicJoin joinEpic(String workspaceId, String epicId, GoalItemKind kind, String key)
    {
        epics.require(workspaceId, epicId);
        WorkItemLink requested = references.requireLink(workspaceId, kind, key);
        checkArgument(!requested.identity().equals(epicId), "An Epic cannot be its own work");
        List<WorkItemLink> links = references.related(workspaceId, requested);
        return unitOfWork.execute(() -> {
            WorkItem item = findOwner(workspaceId, links).orElseGet(() -> newLinked(workspaceId, requested));
            requireItemWorkspace(item, workspaceId);
            Optional<String> movedFrom = item.epicId().filter(other -> !other.equals(epicId));
            return new EpicJoin(view(saveLinks(item, Optional.of(epicId), links, movedFrom.isPresent() ? "Moved to another Epic" : "Added to Epic")), movedFrom);
        });
    }

    /** Assigns an existing local work item without manufacturing a source or task link. */
    public EpicJoin joinLocalEpic(String workspaceId, String epicId, String itemId)
    {
        epics.require(workspaceId, epicId);
        return unitOfWork.execute(() -> {
            WorkItem item = requireItem(workspaceId, itemId);
            Optional<String> movedFrom = item.epicId().filter(other -> !other.equals(epicId));
            return new EpicJoin(view(saveLinks(item, Optional.of(epicId), ImmutableList.of(),
                    movedFrom.isPresent() ? "Moved to another Epic" : "Added to Epic")), movedFrom);
        });
    }

    /** Puts a child the Epic's source reported in the Epic: the work that already owns it joins, or new work takes its title. */
    public WorkItemView joinEpic(String workspaceId, String epicId, WorkItemLink child)
    {
        epics.require(workspaceId, epicId);
        return unitOfWork.execute(() -> {
            WorkItem item = findOwner(workspaceId, ImmutableList.of(child)).orElseGet(() -> newLinked(workspaceId, child));
            requireItemWorkspace(item, workspaceId);
            return view(saveLinks(item, Optional.of(epicId), ImmutableList.of(child), "Synced from the Epic's children"));
        });
    }

    /** Rejects concluding an Epic until it has work and all of it is done; dropped work is counted apart. */
    public void requireEpicDone(String workspaceId, String epicId)
    {
        List<WorkItem> work = items.list(workspaceId).stream().filter(item -> item.epicId().filter(epicId::equals).isPresent())
                .filter(item -> item.state() != WorkItem.State.DROPPED).collect(toImmutableList());
        if (work.isEmpty() || work.stream().anyMatch(item -> item.state() != WorkItem.State.DONE)) {
            throw conflict("Conclude the Epic once all its work is done.");
        }
    }

    /** Saves the order the user gave an Epic's work, which names each of its items once. */
    public List<WorkItemView> orderEpic(String workspaceId, String epicId, List<String> ids)
    {
        epics.require(workspaceId, epicId);
        return order(workspaceId, epicId, ids);
    }

    /** Takes work out of its Epic while retaining its local identity, context and history. */
    public Optional<WorkItemView> removeFromEpic(String workspaceId, String id)
    {
        return unitOfWork.execute(() -> {
            WorkItem item = requireItem(workspaceId, id);
            checkArgument(item.epicId().isPresent(), "This work is not in an Epic");
            return release(workspaceId, ImmutableList.of(item), "Removed from its Epic; work and history retained").stream().findFirst().map(this::view);
        });
    }

    /** Removes an unmarked Epic's work the same way, and its record of children, in one transaction with the unmarking. */
    public void releaseEpic(String workspaceId, String epicId)
    {
        unitOfWork.execute(() -> {
            release(workspaceId, items.list(workspaceId).stream().filter(item -> item.epicId().filter(epicId::equals).isPresent()).collect(toImmutableList()),
                    "Left its Epic, which was unmarked; work and history retained");
            epicRecords.delete(epicId);
            return null;
        });
    }

    /**
     * Removes Epic membership while retaining every independent work item. Waiting that only a shared Epic allowed ends with it.
     *
     * @return the leaving work that stayed
     */
    private List<WorkItem> release(String workspaceId, List<WorkItem> leaving, String reason)
    {
        Set<String> leavingIds = leaving.stream().map(WorkItem::id).collect(toImmutableSet());
        Map<String, WorkItem> all = items.list(workspaceId).stream().collect(toImmutableMap(WorkItem::id, item -> item));
        Instant now = clock.instant();
        ImmutableList.Builder<WorkItem> kept = ImmutableList.builder();
        for (WorkItem item : all.values()) {
            boolean left = leavingIds.contains(item.id());
            Optional<String> epicId = left ? Optional.empty() : item.epicId();
            List<String> blockedBy = item.blockedBy().stream().filter(blocker -> {
                if (!left && !leavingIds.contains(blocker)) {
                    return true;
                }
                WorkItem other = all.get(blocker);
                return other != null && sharesWork(epicId, other, leavingIds);
            }).collect(toImmutableList());
            if (!left && blockedBy.equals(item.blockedBy())) {
                continue;
            }
            List<String> stopped = item.blockedBy().stream().filter(blocker -> !blockedBy.contains(blocker))
                    .map(blocker -> Optional.ofNullable(all.get(blocker)).map(WorkItem::title).orElse("removed work")).collect(toImmutableList());
            String detail = (left ? reason : "") + (stopped.isEmpty() ? "" : (left ? "\n" : "") + "No longer waits on " + String.join(", ", stopped) + ", which left the Epic");
            WorkItem next = item.withBlockedBy(blockedBy).withEpic(epicId, left ? 0 : item.epicRank())
                    .revised(now, new WorkItemEvent(UUID.randomUUID().toString(), "", left ? "LEFT_EPIC" : "UNBLOCK", detail, now));
            update(next, item.revision());
            if (left) {
                kept.add(next);
            }
        }
        return kept.build();
    }

    /** Whether waiting on {@code blocker} is still allowed once the leaving work is out of its Epic. */
    private static boolean sharesWork(Optional<String> epicId, WorkItem blocker, Set<String> leavingIds)
    {
        Optional<String> blockerEpic = leavingIds.contains(blocker.id()) ? Optional.empty() : blocker.epicId();
        return epicId.isPresent() && epicId.equals(blockerEpic);
    }

    public WorkItemView view(WorkItem item)
    {
        List<GoalItemView> links = item.links().stream().map(link -> references.view(item.workspaceId(), link.reference())).collect(toImmutableList());
        return new WorkItemView(item.id(), item.workspaceId(), item.title(), item.kind(), item.acceptanceCriteria(), item.completionRule(), item.state(),
                item.revision(), links, item.history(), item.createdAt(), item.updatedAt(), item.priority(), item.blockedBy(), item.epicId(), item.epicRank(),
                isLocalEpic(item), item.contextLinks(), closing(item, links));
    }

    /**
     * Where the close rule stands. The work must be done and none of its linked tasks running; a failure or a Not now counts until the rule is set
     * again, and a ticket already in a done status needs nothing.
     */
    private static Optional<WorkItemClosing> closing(WorkItem item, List<GoalItemView> links)
    {
        Optional<WorkItemLink> source = source(item);
        if (item.closeRule().isEmpty() || source.isEmpty() || item.state() == WorkItem.State.DROPPED) {
            return Optional.empty();
        }
        CloseRule rule = item.closeRule().orElseThrow();
        String label = source.orElseThrow().reference().label();
        Optional<WorkItemEvent> closed = item.history().reversed().stream().filter(event -> event.operationId().startsWith(CLOSED)).findFirst();
        if (closed.isPresent()) {
            return Optional.of(new WorkItemClosing(rule, label, WorkItemClosing.Stage.CLOSED, closed.orElseThrow().detail(), false));
        }
        List<WorkItemEvent> sinceRule = item.history().reversed().stream().takeWhile(event -> !event.action().equals(CLOSE_RULE)).collect(toImmutableList());
        boolean dismissed = sinceRule.stream().anyMatch(event -> event.operationId().startsWith(CLOSE_DISMISSED));
        Optional<WorkItemEvent> failed = sinceRule.stream().filter(event -> event.operationId().startsWith(CLOSE_FAILED)).findFirst();
        if (failed.isPresent()) {
            return Optional.of(new WorkItemClosing(rule, label, WorkItemClosing.Stage.FAILED, failed.orElseThrow().detail(), dismissed));
        }
        GoalItem reference = source.orElseThrow().reference();
        if (links.stream().anyMatch(link -> link.kind() == GoalItemKind.JIRA && link.key().equals(reference.key()) && link.state() == GoalItemState.ENDED)) {
            return Optional.of(new WorkItemClosing(rule, label, WorkItemClosing.Stage.CLOSED, label + " is already done", false));
        }
        List<String> waiting = links.stream()
                .filter(link -> link.state() == GoalItemState.WORKING && (link.kind() == GoalItemKind.PULL_REQUEST || link.kind() == GoalItemKind.TASK))
                .map(link -> link.kind() == GoalItemKind.PULL_REQUEST ? link.key() : "the task " + link.title()).collect(toImmutableList());
        if (!waiting.isEmpty()) {
            return Optional.of(new WorkItemClosing(rule, label, WorkItemClosing.Stage.WAITING, "Waiting on " + words(waiting) + ".", dismissed));
        }
        if (item.state() != WorkItem.State.DONE) {
            List<GoalItemView> pulls = links.stream().filter(link -> link.kind() == GoalItemKind.PULL_REQUEST).collect(toImmutableList());
            if (rule.includeUnmerged() && !pulls.isEmpty() && pulls.stream().allMatch(pull -> pull.state() == GoalItemState.ENDED)
                    && readyWithoutMerge(item, pulls)) {
                return Optional.of(new WorkItemClosing(rule, label, WorkItemClosing.Stage.READY, "All linked pull requests closed without merging.", dismissed));
            }
            return Optional.of(new WorkItemClosing(rule, label, WorkItemClosing.Stage.WAITING, "Waiting until the work is done.", dismissed));
        }
        return Optional.of(new WorkItemClosing(rule, label, WorkItemClosing.Stage.READY, "All linked work is done.", dismissed));
    }

    // Starting a task must not close its source on the strength of an older attempt's abandoned PR.
    private static boolean readyWithoutMerge(WorkItem item, List<GoalItemView> pulls)
    {
        Optional<String> start = item.history().reversed().stream().filter(event -> event.action().equals(CLOSE_RULE)).findFirst()
                .map(WorkItemEvent::operationId).filter(operation -> operation.startsWith("start:"));
        if (start.isEmpty()) {
            return true;
        }
        String taskId = start.orElseThrow().substring("start:".length());
        return pulls.stream().anyMatch(pull -> item.history().stream().anyMatch(event -> event.operationId().equals(publication(taskId, pull.key()))));
    }

    private static String words(List<String> parts)
    {
        return parts.size() == 1 ? parts.getFirst() : String.join(", ", parts.subList(0, parts.size() - 1)) + " and " + parts.getLast();
    }

    /** The issue or ticket the work comes from, if it has one. */
    static Optional<WorkItemLink> source(WorkItem item)
    {
        return item.links().stream().filter(link -> link.reference().kind() == GoalItemKind.ISSUE || link.reference().kind() == GoalItemKind.JIRA).findFirst();
    }

    /** Sets or removes what happens to the work's issue or ticket once the work is done. */
    public WorkItemView setCloseRule(String workspaceId, String id, long expectedRevision, Optional<CloseRule> rule)
    {
        return unitOfWork.execute(() -> {
            WorkItem item = requireItem(workspaceId, id);
            if (item.closeRule().equals(rule)) {
                return view(item);
            }
            requireRevision(item, expectedRevision);
            String label = source(item).orElseThrow(() -> new IllegalArgumentException("Only work with an issue or ticket can close it")).reference().label();
            String detail = rule.map(value -> value.mode() == CloseRule.Mode.AUTO ? "Closes " + label + " by itself once the work is done"
                    : "Asks before closing " + label + " once the work is done").orElse("No longer closes " + label);
            Instant now = clock.instant();
            WorkItem next = item.withCloseRule(rule).revised(now, new WorkItemEvent(UUID.randomUUID().toString(), "", CLOSE_RULE, detail, now));
            update(next, item.revision());
            return view(next);
        });
    }

    private boolean isLocalEpic(WorkItem item)
    {
        return epicRecords.find(EpicSources.localEpicId(item.id())).filter(epic -> epic.workspaceId().equals(item.workspaceId())).isPresent();
    }

    public WorkItem requireItem(String workspaceId, String id)
    {
        WorkItem item = items.find(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Work item not found"));
        requireItemWorkspace(item, workspaceId);
        return item;
    }

    private static void requireItemWorkspace(WorkItem item, String workspaceId)
    {
        if (!item.workspaceId().equals(workspaceId)) {
            throw conflict("Work item belongs to workspace " + item.workspaceId() + ". Open its existing workspace.");
        }
    }

    private void requireStartable(WorkItem item, String workspaceId)
    {
        requireItemWorkspace(item, workspaceId);
        if (isLocalEpic(item)) {
            throw conflict("An Epic organizes work. Start development on one of its work items instead.");
        }
        if (item.state() == WorkItem.State.DONE || item.state() == WorkItem.State.DROPPED) {
            throw conflict("Reopen the work item before starting another attempt.");
        }
    }

    private List<GoalItemView> pulls(String workspaceId, WorkItem item)
    {
        return item.links().stream().filter(link -> link.reference().kind() == GoalItemKind.PULL_REQUEST)
                .map(link -> references.view(workspaceId, link.reference())).collect(toImmutableList());
    }

    /** A merged pull request and every other one merged or closed. */
    private static boolean delivered(List<GoalItemView> pulls)
    {
        // A PR closed without merging is an abandoned attempt: never delivery, and never a blocker for the PR that replaced it.
        // ponytail: links are never removed, so a wrongly linked open PR blocks until it closes; add unlink if that bites.
        return pulls.stream().anyMatch(pull -> pull.state() == GoalItemState.MERGED)
                && pulls.stream().allMatch(pull -> pull.state() == GoalItemState.MERGED || pull.state() == GoalItemState.ENDED);
    }

    private static String deliveryText(List<GoalItemView> pulls)
    {
        String merged = "Observed merged PRs: " + urls(pulls, GoalItemState.MERGED);
        return pulls.stream().noneMatch(pull -> pull.state() == GoalItemState.ENDED) ? merged
                : merged + "\nAbandoned PRs, closed without merging: " + urls(pulls, GoalItemState.ENDED);
    }

    private static String urls(List<GoalItemView> pulls, GoalItemState state)
    {
        return pulls.stream().filter(pull -> pull.state() == state).map(pull -> pull.url().orElse(pull.key())).collect(joining(", "));
    }

    private static void requireRevision(WorkItem item, long revision)
    {
        if (item.revision() != revision) {
            throw conflict("Work item changed. Refresh before applying this decision.");
        }
    }

    private void update(WorkItem item, long expectedRevision)
    {
        if (!items.update(item, expectedRevision)) {
            throw conflict("Work item changed. Refresh before applying this decision.");
        }
    }

    /** New work joins the end of its Epic's order. */
    private long nextEpicRank(String workspaceId, Optional<String> epicId)
    {
        return epicId.map(epic -> items.list(workspaceId).stream().filter(item -> item.epicId().filter(epic::equals).isPresent())
                .mapToLong(item -> item.epicRank() + 1).max().orElse(0)).orElse(0L);
    }

    private List<WorkItem> dependents(String workspaceId, String id)
    {
        return items.list(workspaceId).stream().filter(item -> item.blockedBy().contains(id)).collect(toImmutableList());
    }

    /** Blockers stay within one Epic, so work leaves one only once it waits on nothing and nothing waits on it. */
    private void requireNoDependencies(String workspaceId, WorkItem item)
    {
        if (!item.blockedBy().isEmpty() || !dependents(workspaceId, item.id()).isEmpty()) {
            throw conflict("Remove what this work waits on and what waits on it before it leaves its Epic.");
        }
    }

    /** Whether {@code from} already waits on {@code target}, directly or through other work. */
    private boolean waitsOn(String workspaceId, String from, String target)
    {
        Map<String, List<String>> blockers = items.list(workspaceId).stream().collect(toImmutableMap(WorkItem::id, WorkItem::blockedBy));
        Deque<String> pending = new ArrayDeque<>(ImmutableList.of(from));
        Set<String> seen = new HashSet<>();
        while (!pending.isEmpty()) {
            String next = pending.pop();
            if (next.equals(target)) {
                return true;
            }
            if (seen.add(next)) {
                pending.addAll(blockers.getOrDefault(next, ImmutableList.of()));
            }
        }
        return false;
    }

    private static boolean open(WorkItem item)
    {
        return item.state() == WorkItem.State.PLANNED || item.state() == WorkItem.State.WORKING;
    }

    private static String words(WorkItem.Priority priority)
    {
        return priority.name().charAt(0) + priority.name().substring(1).toLowerCase(Locale.ROOT);
    }

    private static String completionText(WorkItem.CompletionRule rule)
    {
        return rule == WorkItem.CompletionRule.MERGED_DELIVERY ? "Merged delivery" : "User accepted result";
    }

    /** Work an Epic took in, and the other Epic it left, if any, so the view can say so. */
    public record EpicJoin(WorkItemView item, Optional<String> movedFrom)
    {
        public EpicJoin
        {
            requireNonNull(item, "item is null");
            requireNonNull(movedFrom, "movedFrom is null");
        }
    }

    private static ResponseStatusException conflict(String message)
    {
        return new ResponseStatusException(HttpStatus.CONFLICT, message);
    }
}
