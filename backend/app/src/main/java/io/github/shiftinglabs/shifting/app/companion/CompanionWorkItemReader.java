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
package io.github.shiftinglabs.shifting.app.companion;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.app.agenda.ItemTaskStarter;
import io.github.shiftinglabs.shifting.app.companion.CompanionWorkItemContract.Closing;
import io.github.shiftinglabs.shifting.app.companion.CompanionWorkItemContract.ContextLink;
import io.github.shiftinglabs.shifting.app.companion.CompanionWorkItemContract.Detail;
import io.github.shiftinglabs.shifting.app.companion.CompanionWorkItemContract.Link;
import io.github.shiftinglabs.shifting.app.companion.CompanionWorkItemContract.PullRequestLink;
import io.github.shiftinglabs.shifting.app.companion.CompanionWorkItemContract.Source;
import io.github.shiftinglabs.shifting.app.companion.CompanionWorkItemContract.TaskLink;
import io.github.shiftinglabs.shifting.app.jira.JiraService;
import io.github.shiftinglabs.shifting.app.service.epic.EpicSources;
import io.github.shiftinglabs.shifting.app.workitem.WorkItemService;
import io.github.shiftinglabs.shifting.app.workitem.WorkItemView;
import io.github.shiftinglabs.shifting.core.domain.GoalItemKind;
import io.github.shiftinglabs.shifting.core.domain.WorkItem;
import io.github.shiftinglabs.shifting.core.domain.WorkItemLink;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.store.IssueDevelopmentStore;
import io.github.shiftinglabs.shifting.core.store.JiraIssueTaskStore;
import io.github.shiftinglabs.shifting.core.store.RepositoryIssueStore;
import io.github.shiftinglabs.shifting.core.store.WorkItemStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

import static com.google.common.base.Preconditions.checkArgument;
import static io.github.shiftinglabs.shifting.app.companion.CompanionReadBounds.fits;
import static io.github.shiftinglabs.shifting.app.companion.CompanionReadBounds.identity;
import static io.github.shiftinglabs.shifting.app.companion.CompanionReadBounds.text;
import static java.nio.charset.StandardCharsets.UTF_8;
import static java.util.Objects.requireNonNull;

/** Reads only the selected work and bounded links. Source guards are never shortened or inferred from display text. */
@Service
public class CompanionWorkItemReader
{
    private final CompanionCatalogService catalog;
    private final CompanionIssueFacts facts;
    private final WorkItemStore items;
    private final WorkspaceStore workspaces;
    private final AgentTaskStore tasks;
    private final ItemTaskStarter starts;
    private final EpicSources epics;
    private final RepositoryIssueStore issues;
    private final IssueDevelopmentStore issueTasks;
    private final JiraIssueTaskStore jiraTasks;
    private final JiraService jira;
    private final WorkItemService work;
    private final ObjectMapper mapper;
    private final Clock clock;

    public CompanionWorkItemReader(CompanionCatalogService catalog, CompanionIssueFacts facts, WorkItemStore items, WorkspaceStore workspaces, AgentTaskStore tasks,
            ItemTaskStarter starts, EpicSources epics, RepositoryIssueStore issues, IssueDevelopmentStore issueTasks, JiraIssueTaskStore jiraTasks,
            JiraService jira, WorkItemService work, ObjectMapper mapper, Clock clock)
    {
        this.catalog = requireNonNull(catalog, "catalog is null");
        this.facts = requireNonNull(facts, "facts is null");
        this.items = requireNonNull(items, "items is null");
        this.workspaces = requireNonNull(workspaces, "workspaces is null");
        this.tasks = requireNonNull(tasks, "tasks is null");
        this.starts = requireNonNull(starts, "starts is null");
        this.epics = requireNonNull(epics, "epics is null");
        this.issues = requireNonNull(issues, "issues is null");
        this.issueTasks = requireNonNull(issueTasks, "issueTasks is null");
        this.jiraTasks = requireNonNull(jiraTasks, "jiraTasks is null");
        this.jira = requireNonNull(jira, "jira is null");
        this.work = requireNonNull(work, "work is null");
        this.mapper = requireNonNull(mapper, "mapper is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    public Detail detail(String workspaceId, String id)
    {
        checkArgument(identity(workspaceId) && identity(id), "Invalid work item identity");
        Workspace workspace = catalog.watchedWorkspace(workspaceId);
        WorkItem item = items.find(id).filter(value -> value.workspaceId().equals(workspaceId))
                .orElseThrow(() -> new CompanionReadUnavailable(HttpStatus.NOT_FOUND, "Work item unavailable"));
        SourceView source = source(workspace, item);
        CompanionIssueFacts.Facts origin = facts.of(workspace, item);
        List<TaskLink> taskLinks = new ArrayList<>();
        List<PullRequestLink> pullLinks = new ArrayList<>();
        List<ContextLink> context = new ArrayList<>();
        List<String> blocked = new ArrayList<>();
        boolean truncated = item.links().size() > 128 || item.contextLinks().size() > 16 || item.blockedBy().size() > 16;
        // Display tails do not remove start authority; only an unverified link beyond the bounded scan does.
        boolean taskUnavailable = item.links().size() > 128;
        boolean openTask = false;
        for (WorkItemLink link : item.links().stream().limit(128).toList()) {
            if (link.reference().kind() == GoalItemKind.TASK) {
                Optional<AgentTask> task = task(workspaceId, link.reference().key());
                if (task.isPresent()) {
                    AgentTask found = task.orElseThrow();
                    openTask |= !found.state().terminal();
                    if (taskLinks.size() == 32 && !found.state().terminal()) {
                        truncated = true;
                        taskLinks.stream().filter(value -> !value.state().equals("OPEN")).findFirst().ifPresent(taskLinks::remove);
                    }
                    if (taskLinks.size() < 32) {
                        taskLinks.add(new TaskLink(found.id().toString(), text(found.title(), 2000), found.state().name()));
                    }
                    else {
                        truncated = true;
                    }
                    truncated |= !text(found.title(), 2000).equals(found.title());
                }
                else {
                    truncated = true;
                    taskUnavailable = true;
                }
            }
            if (link.reference().kind() == GoalItemKind.PULL_REQUEST) {
                Optional<PullRequestLink> pull = pullRequest(workspace, link);
                if (pull.isPresent() && pullLinks.size() < 32) {
                    pullLinks.add(pull.orElseThrow());
                    truncated |= !pull.orElseThrow().title().equals(link.reference().title());
                }
                else {
                    truncated = true;
                }
            }
        }
        for (var link : item.contextLinks().stream().limit(16).toList()) {
            Optional<WorkItem> target = linkedItem(workspaceId, link.targetId());
            if (target.isPresent()) {
                context.add(new ContextLink(target.orElseThrow().id(), text(target.orElseThrow().title(), 2000)));
            }
            else {
                truncated = true;
            }
        }
        for (String target : item.blockedBy().stream().limit(16).toList()) {
            if (linkedItem(workspaceId, target).isPresent()) {
                blocked.add(target);
            }
            else {
                truncated = true;
            }
        }
        Optional<String> epic = item.epicId().filter(CompanionReadBounds::identity).filter(value -> epics.marked(workspaceId, value));
        truncated |= !epic.equals(item.epicId());
        boolean isEpic = source.epic() || epics.marked(workspaceId, EpicSources.localEpicId(id));
        String availability = item.state() == WorkItem.State.DONE || item.state() == WorkItem.State.DROPPED ? "terminal"
                : isEpic ? "epic" : openTask ? "existingTask"
                : taskUnavailable ? "sourceUnavailable" : source.availability();
        String criteria = text(item.acceptanceCriteria(), 16384);
        String body = text(source.body(), 16384);
        String sourceTitle = text(source.title(), 2000);
        String label = text(source.label(), 256);
        String title = text(item.title(), 2000);
        boolean sourceTruncated = !body.equals(source.body()) || !sourceTitle.equals(source.title()) || !label.equals(source.label());
        truncated |= sourceTruncated || !criteria.equals(item.acceptanceCriteria()) || !title.equals(item.title());
        WorkItemView view = work.view(item);
        List<Link> links = new ArrayList<>(view.links().stream()
                .filter(link -> link.kind() == GoalItemKind.PULL_REQUEST || link.kind() == GoalItemKind.TASK)
                .limit(32)
                .map(link -> new Link(link.kind().name(), link.key(), text(link.title(), 2000), link.state().name(), text(link.status(), 256)))
                .toList());
        Optional<Closing> closing = view.closing().map(value -> new Closing(value.rule().mode().name(), value.rule().status(), value.rule().comment(),
                value.source(), value.stage().name(), text(value.detail(), 2000), value.dismissed()));
        while (true) {
            Detail result = new Detail(1, clock.millis(), workspaceId, id, title, item.kind().name(), item.state().name(), item.priority().name(), item.revision(),
                    item.updatedAt().toEpochMilli(), criteria, item.completionRule().name(), isEpic, source.source(), label, sourceTitle, body, sourceTruncated,
                    origin.author(), origin.labels(), availability, taskLinks, pullLinks, context, epic, blocked, truncated, links, closing);
            if (fits(mapper, result)) {
                return result;
            }
            truncated = true;
            if (!taskLinks.isEmpty()) {
                taskLinks.remove(taskLinks.stream().filter(value -> !value.state().equals("OPEN")).findFirst().orElse(taskLinks.getLast()));
            }
            else if (!pullLinks.isEmpty()) {
                pullLinks.removeLast();
            }
            else if (!links.isEmpty()) {
                links.removeLast();
            }
            else if (!context.isEmpty()) {
                context.removeLast();
            }
            else {
                criteria = text(criteria, criteria.getBytes(UTF_8).length / 2);
                body = text(body, body.getBytes(UTF_8).length / 2);
                sourceTruncated = true;
            }
        }
    }

    public ItemTaskStarter.Start start(String workspaceId, String id, long revision, Source expected)
    {
        Detail current = detail(workspaceId, id);
        checkArgument(current.revision() == revision && current.source().filter(expected::equals).isPresent(), "Work item or source changed; refresh before starting");
        checkArgument(current.startAvailability().equals("available"), "This work item cannot start another task from the phone");
        ItemTaskStarter.Start start = starts.workItem(workspaceId, id);
        checkArgument(source(start).equals(expected), "Work source changed; refresh before starting");
        return start;
    }

    private SourceView source(Workspace workspace, WorkItem item)
    {
        var owned = item.links().stream().filter(link -> link.reference().kind() == GoalItemKind.ISSUE || link.reference().kind() == GoalItemKind.JIRA).toList();
        if (owned.size() > 1) {
            return new SourceView(Optional.empty(), "Source needs attention", "", "", false, "sourceAmbiguous");
        }
        try {
            ItemTaskStarter.Start start = starts.workItem(workspace.id(), item.id());
            Source source = source(start);
            boolean epic = !owned.isEmpty() && epics.marked(workspace.id(), owned.getFirst().identity());
            if (source instanceof CompanionWorkItemContract.Issue issue) {
                var cached = issues.find(workspaces, workspace, issue.number()).orElseThrow();
                checkArgument(cached.id() == issue.issueId() && cached.updatedAt().toEpochMilli() == issue.updatedAt(), "Issue changed");
                String availability = issueTasks.findTask(workspace.issueHost(), issue.issueId())
                        .map(link -> attempt(workspace.id(), link.workspaceId(), link.taskId())).orElse("available");
                return new SourceView(Optional.of(source), "Issue #" + issue.number(), cached.title(), cached.body(), epic, availability);
            }
            if (source instanceof CompanionWorkItemContract.Jira ticket) {
                var cached = jira.issue(ticket.connectionId(), ticket.cloudId(), ticket.issueId());
                checkArgument(cached.updatedAt().toEpochMilli() == ticket.updatedAt(), "Jira issue changed");
                String availability = jiraTasks.findBySource(ticket.cloudId(), ticket.issueId())
                        .map(link -> attempt(workspace.id(), link.workspaceId(), link.taskId())).orElse("available");
                if (cached.hasChildren() || "done".equalsIgnoreCase(cached.status().category())) {
                    availability = "sourceUnavailable";
                }
                return new SourceView(Optional.of(source), cached.key(), cached.title(), cached.body(), epic || cached.isEpic(), availability);
            }
            return new SourceView(Optional.of(source), "Local work", item.title(), "", false, "available");
        }
        catch (RuntimeException unavailable) {
            return new SourceView(Optional.empty(), "Source unavailable", "", "", false, "sourceUnavailable");
        }
    }

    static Source source(ItemTaskStarter.Start start)
    {
        if (start.issue().isPresent()) {
            var issue = start.issue().orElseThrow();
            return new CompanionWorkItemContract.Issue(issue.issueId(), issue.number(), issue.updatedAt().toEpochMilli());
        }
        if (start.jira().isPresent()) {
            var ticket = start.jira().orElseThrow();
            return new CompanionWorkItemContract.Jira(ticket.connectionId(), ticket.cloudId(), ticket.issueId(), ticket.updatedAt().toEpochMilli());
        }
        return new CompanionWorkItemContract.Local();
    }

    private String attempt(String workspaceId, String linkedWorkspace, String taskId)
    {
        if (!workspaceId.equals(linkedWorkspace)) {
            return "sourceUnavailable";
        }
        return task(workspaceId, taskId).map(task -> task.state().terminal() ? "sourceAttemptEnded" : "existingTask").orElse("sourceUnavailable");
    }

    private Optional<AgentTask> task(String workspaceId, String id)
    {
        try {
            return tasks.find(TaskId.valueOf(id)).filter(task -> task.workspaceId().filter(workspaceId::equals).isPresent());
        }
        catch (IllegalArgumentException malformed) {
            return Optional.empty();
        }
    }

    private Optional<WorkItem> linkedItem(String workspaceId, String id)
    {
        return identity(id) ? items.find(id).filter(item -> item.workspaceId().equals(workspaceId)) : Optional.empty();
    }

    private Optional<PullRequestLink> pullRequest(Workspace workspace, WorkItemLink link)
    {
        try {
            String key = link.reference().key();
            int separator = key.lastIndexOf('#');
            if (separator <= 0 || !key.substring(0, separator).equalsIgnoreCase(workspace.monitoredRepository().fullName())
                    || !link.identity().equals("PULL_REQUEST:" + workspace.issueHost() + ":" + key.toLowerCase(Locale.ROOT))) {
                return Optional.empty();
            }
            int number = Integer.parseInt(key.substring(separator + 1));
            return number <= 0 ? Optional.empty() : workspaces.findHostingBinding(workspace.id()).map(binding ->
                    new PullRequestLink(binding.accountId(), binding.monitoredRepositoryId(), number, text(link.reference().title(), 2000)));
        }
        catch (IllegalArgumentException malformed) {
            return Optional.empty();
        }
    }

    private record SourceView(Optional<Source> source, String label, String title, String body, boolean epic, String availability) {}
}
