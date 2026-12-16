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
package io.github.shiftinglabs.shifting.app.jira;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.app.service.settings.AppSettingsService;
import io.github.shiftinglabs.shifting.app.workitem.WorkItemService;
import io.github.shiftinglabs.shifting.app.workitem.WorkItemView;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceException;
import io.github.shiftinglabs.shifting.core.domain.JiraIssueSource;
import io.github.shiftinglabs.shifting.core.domain.WorkItem;
import io.github.shiftinglabs.shifting.core.domain.WorkItemLink;
import io.github.shiftinglabs.shifting.core.store.JiraIssueTaskStore;
import io.github.shiftinglabs.shifting.core.store.WorkItemStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import io.github.shiftinglabs.shifting.integration.jira.JiraClient;
import io.github.shiftinglabs.shifting.integration.jira.JiraConnections;
import io.github.shiftinglabs.shifting.integration.jira.JiraDtos;
import io.github.shiftinglabs.shifting.integration.jira.JiraIssue;
import io.github.shiftinglabs.shifting.integration.jira.JiraIssueLocks;
import io.github.shiftinglabs.shifting.integration.jira.impl.JiraCache;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.net.URI;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static java.nio.charset.StandardCharsets.UTF_8;
import static java.util.Objects.requireNonNull;

/** Application workflows and scheduling around the independently compiled Jira connector. */
@Service
public class JiraService
{
    private static final Logger log = LoggerFactory.getLogger(JiraService.class);
    /** A ticket's key, or its browser address with its site's host before the key. */
    private static final Pattern MENTION = Pattern.compile("https://([^/\\s]+)/browse/([A-Z][A-Z0-9_]+-[1-9][0-9]*)|\\b([A-Z][A-Z0-9_]+-[1-9][0-9]*)\\b");
    private static final int LINKED_TICKETS = 10;

    private final JiraClient client;
    private final JiraIssueContextImpl context;
    private final JiraIssueTaskStore tasks;
    private final WorkspaceStore workspaces;
    private final ObjectProvider<AppSettingsService> appSettings;
    private final WorkItemStore workItems;
    private final JiraCache cache;
    // Work items depend on Jira tickets, so release an unmarked Epic's work only when needed.
    private final ObjectProvider<WorkItemService> work;
    private final JiraConnections connections;

    public JiraService(JiraClient client, JiraIssueContextImpl context, JiraIssueTaskStore tasks, WorkspaceStore workspaces,
            ObjectProvider<AppSettingsService> appSettings, WorkItemStore workItems, ObjectProvider<WorkItemService> work, JiraCache cache, JiraConnections connections)
    {
        this.client = requireNonNull(client, "client is null");
        this.context = requireNonNull(context, "context is null");
        this.tasks = requireNonNull(tasks, "tasks is null");
        this.workspaces = requireNonNull(workspaces, "workspaces is null");
        // Agent initialization reads Jira context and depends on settings; resolve settings only for refresh.
        this.appSettings = requireNonNull(appSettings, "appSettings is null");
        this.workItems = requireNonNull(workItems, "workItems is null");
        this.work = requireNonNull(work, "work is null");
        this.cache = requireNonNull(cache, "cache is null");
        this.connections = requireNonNull(connections, "connections is null");
    }

    public JiraDtos.Detail unlinkTask(String connectionId, String cloudId, String issueId, String taskId)
    {
        return JiraIssueLocks.withLock(cloudId, issueId, () -> {
            tasks.findBySource(cloudId, issueId).ifPresent(link -> {
                if (!link.taskId().equals(taskId)) {
                    throw new ResponseStatusException(HttpStatus.CONFLICT, "This ticket's task changed. Refresh before unlinking it.");
                }
                context.assignWorkspace(cloudId, issueId, link.workspaceId());
                tasks.retire(taskId);
            });
            return detail(connectionId, cloudId, issueId, false);
        });
    }

    /** The accepted Start development action also moves a To Do ticket into its workflow's working status. */
    public JiraIssue startDevelopment(JiraIssue issue)
    {
        return startDevelopment(issue, () -> {});
    }

    public JiraIssue startDevelopment(JiraIssue issue, Runnable beforeWrite)
    {
        return JiraIssueLocks.withLock(issue.cloudId(), issue.id(), () -> {
            JiraDtos.Detail detail = detail(issue.connectionId(), issue.cloudId(), issue.id(), true);
            if (detail.error().isPresent() || !detail.issue().updatedAt().equals(issue.updatedAt())) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Jira issue changed or could not be refreshed. Refresh it before starting development.");
            }
            if (!"new".equalsIgnoreCase(detail.issue().status().category())) {
                return detail.issue();
            }
            List<JiraDtos.Transition> working = detail.transitions().stream()
                    .filter(transition -> "indeterminate".equalsIgnoreCase(transition.to().category())).collect(ImmutableList.toImmutableList());
            List<JiraDtos.Transition> named = working.stream()
                    .filter(transition -> "In Progress".equalsIgnoreCase(transition.to().name())).collect(ImmutableList.toImmutableList());
            List<JiraDtos.Transition> candidates = named.isEmpty() ? working : named;
            if (candidates.size() != 1 || candidates.getFirst().fields().stream().anyMatch(JiraDtos.Field::required)) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "Jira needs a status choice or required fields. Move this ticket to In Progress, then start development again.");
            }
            JiraDtos.Detail moved = client.transition(issue.connectionId(), issue.cloudId(), issue.id(), issue.updatedAt(), candidates.getFirst().id(),
                    ImmutableMap.of(), _ -> beforeWrite.run());
            if (moved.error().isPresent() || !"indeterminate".equalsIgnoreCase(moved.issue().status().category())) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Jira's status change could not be confirmed. Refresh the ticket before starting development again.");
            }
            return moved.issue();
        });
    }

    /**
     * Moves a ticket into its workflow's done status for its finished work, after the comment if there is one. The status named wins among done
     * statuses; with none named there must be exactly one. A ticket already done is left as it is.
     */
    public JiraIssue closeWork(JiraIssueSource source, Optional<String> status, Optional<String> comment, String operationId)
    {
        return JiraIssueLocks.withLock(source.cloudId(), source.issueId(), () -> {
            JiraDtos.Detail detail = detail(source.connectionId(), source.cloudId(), source.issueId(), true);
            if (detail.error().isPresent()) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Jira could not be refreshed. Try again once " + source.key() + " opens in Jira.");
            }
            if ("done".equalsIgnoreCase(detail.issue().status().category())) {
                return detail.issue();
            }
            comment.ifPresent(body -> client.comment(source.connectionId(), source.cloudId(), source.issueId(), body, ImmutableMap.of(), operationId, Optional.empty()));
            List<JiraDtos.Transition> done = detail.transitions().stream()
                    .filter(transition -> "done".equalsIgnoreCase(transition.to().category())).collect(ImmutableList.toImmutableList());
            List<JiraDtos.Transition> named = done.stream()
                    .filter(transition -> status.filter(name -> name.equalsIgnoreCase(transition.to().name())).isPresent()).collect(ImmutableList.toImmutableList());
            List<JiraDtos.Transition> candidates = named.isEmpty() ? done : named;
            if (candidates.size() != 1 || candidates.getFirst().fields().stream().anyMatch(JiraDtos.Field::required)) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Jira needs a status choice or required fields. Move " + source.key() + " to Done in Jira.");
            }
            JiraDtos.Detail moved = client.transition(source.connectionId(), source.cloudId(), source.issueId(), detail.issue().updatedAt(), candidates.getFirst().id(),
                    ImmutableMap.of());
            if (moved.error().isPresent() || !"done".equalsIgnoreCase(moved.issue().status().category())) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Jira's status change could not be confirmed. Refresh " + source.key() + " and check it.");
            }
            return moved.issue();
        });
    }

    /** Uses only published PR text; detached attempts retain context but can no longer write to the ticket. */
    public void pullRequestPublished(String taskId, String url, Supplier<String> description)
    {
        tasks.findByTaskId(taskId).ifPresent(link -> JiraIssueLocks.withLock(link.source().cloudId(), link.source().issueId(), () -> {
            JiraIssueSource source = link.source();
            if (tasks.findBySource(source.cloudId(), source.issueId()).filter(current -> current.taskId().equals(taskId)).isEmpty()) {
                return null;
            }
            String operationId = UUID.nameUUIDFromBytes((source.identity() + "\n" + url).getBytes(UTF_8)).toString();
            String key = "development-comment." + operationId;
            PullRequestComment comment = cache.read(key, PullRequestComment.class).orElseGet(() -> {
                String summary = description.get().strip();
                if (summary.length() > 2000) {
                    summary = summary.substring(0, 2000).stripTrailing() + "…\nSee the PR for the full description.";
                }
                String body = "A pull request is available to address " + source.key() + ":\n" + url
                        + (summary.isEmpty() ? "\n\nSee the pull request for the implementation details."
                                : "\n\nPlan and approach (from the PR description):\n" + summary);
                PullRequestComment pending = new PullRequestComment(body, false);
                cache.write(key, pending);
                return pending;
            });
            if (!comment.completed()) {
                client.comment(source.connectionId(), source.cloudId(), source.issueId(), comment.body(), ImmutableMap.of(), operationId, Optional.empty());
                cache.write(key, new PullRequestComment(comment.body(), true));
            }
            return null;
        }));
    }

    private record PullRequestComment(String body, boolean completed) {}

    public boolean isEpic(String cloudId, String issueId)
    {
        return context.isEpic(cloudId, issueId);
    }

    public Optional<String> assignedWorkspace(String cloudId, String issueId)
    {
        return context.assignedWorkspace(cloudId, issueId);
    }

    public void recordRead(String connectionId, String cloudId, String issueId, int dwellSeconds)
    {
        context.recordRead(issue(connectionId, cloudId, issueId), dwellSeconds);
    }

    @Scheduled(fixedDelay = 600000, initialDelay = 60000, scheduler = "repositorySyncScheduler")
    public void poll()
    {
        if (!appSettings.getObject().inQuietHours()) {
            client.refreshWatched();
        }
    }

    public JiraDtos.Detail epic(String connectionId, String cloudId, String issueId, boolean epic)
    {
        return JiraIssueLocks.withLock(cloudId, issueId, () -> {
            JiraIssue issue = issue(connectionId, cloudId, issueId);
            if (epic && tasks.findBySource(cloudId, issueId).isPresent()) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "This ticket already has a development task.");
            }
            if (epic && issue.workspace().isEmpty()) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Assign a Shifting workspace before marking this ticket as an Epic.");
            }
            if (!epic) {
                // Unmarking removes the Epic's view first: a failure then leaves the ticket marked, and retrying unmarks it again.
                issue.workspace().ifPresent(workspace -> work.getObject().releaseEpic(workspace.id(), WorkItemLink.jiraIdentity(cloudId, issueId)));
            }
            context.setEpic(cloudId, issueId, epic);
            return detail(connectionId, cloudId, issueId, false);
        });
    }

    public JiraDtos.Detail assignWorkspace(String connectionId, String cloudId, String issueId, String workspaceId)
    {
        checkArgument(workspaceId != null && !workspaceId.isBlank(), "Workspace is required");
        return JiraIssueLocks.withLock(cloudId, issueId, () -> {
            JiraIssue issue = issue(connectionId, cloudId, issueId);
            WorkspaceException.requireWorkspace(workspaces, workspaceId);
            if (issue.task().filter(task -> !task.workspaceId().equals(workspaceId)).isPresent()) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "This ticket's development task belongs to another workspace.");
            }
            // A launch must match both this assignment and the work item's workspace; moving only one strands the ticket.
            if (workItems.findByIdentity(WorkItemLink.jiraIdentity(cloudId, issueId)).filter(item -> !item.workspaceId().equals(workspaceId)).isPresent()) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "This ticket's work item belongs to another workspace.");
            }
            context.assignWorkspace(cloudId, issueId, workspaceId);
            return detail(connectionId, cloudId, issueId, false);
        });
    }

    public WorkItemView createLocalChild(String connectionId, String cloudId, String issueId, String id, String title, String description)
    {
        JiraIssue parent = issue(connectionId, cloudId, issueId);
        String workspaceId = parent.workspace().orElseThrow(() -> new IllegalArgumentException("Assign a Shifting workspace before adding local work")).id();
        if (!parent.isEpic()) {
            epic(connectionId, cloudId, issueId, true);
        }
        return work.getObject().createInEpic(workspaceId, id, WorkItemLink.jiraIdentity(cloudId, issueId), title,
                WorkItem.Kind.DEVELOP, description, WorkItem.CompletionRule.MERGED_DELIVERY);
    }

    public JiraDtos.Detail refreshDetail(String connectionId, String cloudId, String issueId, boolean automatic)
    {
        return detail(connectionId, cloudId, issueId, !automatic || !appSettings.getObject().inQuietHours());
    }

    public List<JiraDtos.Board> boards(String connectionId, String cloudId, boolean refresh)
    {
        return client.boards(connectionId, cloudId, refresh);
    }

    public List<JiraDtos.Sprint> sprints(String connectionId, String cloudId, Optional<Long> boardId, boolean refresh)
    {
        return client.sprints(connectionId, cloudId, boardId, refresh);
    }

    public JiraDtos.IssuePage issues(String connectionId, String cloudId, Optional<Long> boardId, Optional<Long> sprintId, boolean mine, boolean coassigned, boolean completed,
            boolean refresh, Optional<String> nextPageToken)
    {
        return client.issues(connectionId, cloudId, boardId, sprintId, mine, coassigned, completed, refresh, nextPageToken);
    }

    public JiraIssue issue(String connectionId, String cloudId, String issueId)
    {
        return client.issue(connectionId, cloudId, issueId);
    }

    public JiraDtos.IssuePage workspaceIssues(String workspaceId, boolean refresh)
    {
        WorkspaceException.requireWorkspace(workspaces, workspaceId);
        List<JiraIssue> assigned = client.cachedIssues().stream()
                .filter(issue -> issue.workspace().filter(workspace -> workspace.id().equals(workspaceId)).isPresent())
                .sorted(Comparator.comparing(JiraIssue::updatedAt).reversed()).collect(ImmutableList.toImmutableList());
        List<JiraIssue> result = new ArrayList<>();
        Optional<String> error = Optional.empty();
        for (JiraIssue issue : assigned) {
            if (refresh) {
                try {
                    issue = client.refreshIssue(issue.connectionId(), issue.cloudId(), issue.id());
                }
                catch (RuntimeException failure) {
                    error = Optional.of("Some tickets could not be refreshed. Showing saved tickets. Refresh to try again.");
                }
            }
            result.add(issue);
        }
        return new JiraDtos.IssuePage(result, refresh && error.isEmpty() ? Optional.of(Instant.now()) : Optional.empty(), error, Optional.empty());
    }

    public Optional<JiraIssue> cachedIssue(String cloudId, String issueId)
    {
        return client.cachedIssue(cloudId, issueId);
    }

    public JiraIssue refreshIssue(String connectionId, String cloudId, String issueId)
    {
        return client.refreshIssue(connectionId, cloudId, issueId);
    }

    public JiraIssue refreshIssueByKey(String connectionId, String cloudId, String key)
    {
        return client.refreshIssueByKey(connectionId, cloudId, key);
    }

    /**
     * The ticket with this key as Jira has it now, saved like any other read. With a host, only the connected site there is asked; without one,
     * each connected site in turn, first those with a saved ticket from the key's project, until one has it. {@code reading} runs once, before
     * the first request. Empty when no connected site matches; when every site asked fails, the last failure is thrown.
     */
    public Optional<JiraIssue> readByKey(String key, Optional<String> host, Runnable reading)
    {
        Set<String> known = host.isPresent() ? ImmutableSet.of() : client.searchableCachedIssues().stream()
                .filter(ticket -> project(ticket.key()).equals(project(key))).map(JiraIssue::cloudId).collect(toImmutableSet());
        List<SiteAccount> sites = connections.list().stream().filter(connection -> connection.state().equals("connected"))
                .flatMap(connection -> connection.sites().stream().filter(site -> host.map(value -> on(site, value)).orElse(true))
                        .map(site -> new SiteAccount(connection.id(), site.id())))
                .sorted(Comparator.comparing(site -> !known.contains(site.siteId())))
                .collect(toImmutableList());
        if (sites.isEmpty()) {
            return Optional.empty();
        }
        reading.run();
        RuntimeException failure = new IllegalStateException("No connected Jira site has " + key);
        for (SiteAccount site : sites) {
            try {
                return Optional.of(client.refreshIssueByKey(site.connectionId(), site.siteId(), key));
            }
            catch (RuntimeException next) {
                failure = next;
            }
        }
        throw failure;
    }

    /** A ticket another one points to, and how: its Jira link's relation, "parent", or "mentioned in description". */
    public record LinkedTicket(String key, String relation) {}

    /**
     * The tickets a saved ticket points to, one level deep, from what Shifting saved: its parent, its Jira links either way, then the tickets its
     * description names on its own site, each once and at most ten. A bare key counts only from a project Shifting has a ticket of on that site,
     * so "UTF-8" is no ticket.
     */
    public List<LinkedTicket> linkedTickets(String connectionId, String cloudId, String issueId)
    {
        JiraDtos.Detail detail = client.detail(connectionId, cloudId, issueId, false);
        JiraIssue issue = detail.issue();
        Map<String, String> linked = new LinkedHashMap<>();
        issue.parent().ifPresent(parent -> linked.put(parent.key(), "parent"));
        detail.links().forEach(link -> linked.putIfAbsent(link.issue().key(), link.relation()));
        Optional<String> site = host(issue.url());
        Set<String> projects = client.searchableCachedIssues().stream().filter(ticket -> ticket.cloudId().equals(cloudId)).map(ticket -> project(ticket.key()))
                .collect(toImmutableSet());
        MENTION.matcher(issue.body()).results()
                .flatMap(mention -> mention.group(3) != null
                        ? Stream.of(mention.group(3)).filter(key -> projects.contains(project(key)))
                        : Stream.of(mention.group(2)).filter(key -> site.filter(mention.group(1)::equalsIgnoreCase).isPresent()))
                .forEach(key -> linked.putIfAbsent(key, "mentioned in description"));
        linked.remove(issue.key());
        return linked.entrySet().stream().limit(LINKED_TICKETS).map(entry -> new LinkedTicket(entry.getKey(), entry.getValue())).collect(toImmutableList());
    }

    /**
     * Reads a ticket again, then the tickets {@link #linkedTickets} names, from Jira, saving each so a task's agent can read them from what
     * Shifting saved. A linked ticket that can't be read is left out.
     */
    public void readLinkedTickets(String connectionId, String cloudId, String issueId)
    {
        client.detail(connectionId, cloudId, issueId, true);
        try (ExecutorService reads = Executors.newVirtualThreadPerTaskExecutor()) {
            linkedTickets(connectionId, cloudId, issueId).forEach(ticket -> reads.execute(() -> {
                try {
                    client.refreshIssueByKey(connectionId, cloudId, ticket.key());
                }
                catch (RuntimeException failure) {
                    log.debug("Linked Jira ticket {} not read: {}", ticket.key(), failure.toString());
                }
            }));
        }
    }

    private static String project(String key)
    {
        return key.substring(0, key.lastIndexOf('-')).toUpperCase(Locale.ROOT);
    }

    private static Optional<String> host(String url)
    {
        try {
            return Optional.ofNullable(URI.create(url).getHost());
        }
        catch (IllegalArgumentException malformed) {
            return Optional.empty();
        }
    }

    private static boolean on(JiraDtos.Site site, String host)
    {
        return (site.url().toLowerCase(Locale.ROOT) + "/").startsWith("https://" + host.toLowerCase(Locale.ROOT) + "/");
    }

    private record SiteAccount(String connectionId, String siteId) {}

    public JiraDtos.Detail detail(String connectionId, String cloudId, String issueId, boolean refresh)
    {
        return client.detail(connectionId, cloudId, issueId, refresh);
    }

    public List<JiraDtos.Choice> publicationTypes(String connectionId, String cloudId, String project)
    {
        return client.publicationTypes(connectionId, cloudId, project);
    }

    public JiraIssueSource publishWorkItem(String connectionId, String cloudId, String project, String type, String title, String body)
    {
        return client.publishWorkItem(connectionId, cloudId, project, type, title, body);
    }

    public List<JiraDtos.LinkType> linkTypes(String connectionId, String cloudId)
    {
        return client.linkTypes(connectionId, cloudId);
    }

    public JiraDtos.Detail link(String connectionId, String cloudId, String issueId, String typeId, boolean outward, String key)
    {
        return client.link(connectionId, cloudId, issueId, typeId, outward, key);
    }

    public JiraDtos.Detail update(String connectionId, String cloudId, String issueId, Instant expected, Map<String, Object> fields)
    {
        return client.update(connectionId, cloudId, issueId, expected, fields);
    }

    public JiraDtos.Detail transition(String connectionId, String cloudId, String issueId, Instant expected, String transitionId, Map<String, Object> fields)
    {
        return client.transition(connectionId, cloudId, issueId, expected, transitionId, fields);
    }

    public JiraDtos.Detail move(String connectionId, String cloudId, String issueId, Instant expected, Optional<Long> sprintId)
    {
        return client.move(connectionId, cloudId, issueId, expected, sprintId);
    }

    public JiraDtos.Detail comment(String connectionId, String cloudId, String issueId, String body, Map<String, String> mentions, String operationId, Optional<String> parentId)
    {
        return client.comment(connectionId, cloudId, issueId, body, mentions, operationId, parentId);
    }

    public JiraDtos.Detail editComment(String connectionId, String cloudId, String issueId, String commentId, String body, Map<String, String> mentions, String expectedUpdated)
    {
        return client.editComment(connectionId, cloudId, issueId, commentId, body, mentions, expectedUpdated);
    }

    public List<JiraIssue> cachedIssues(Set<JiraClient.TicketId> tickets)
    {
        return client.cachedIssues(tickets);
    }

    public List<JiraIssue> cachedIssues()
    {
        return client.cachedIssues();
    }

    public List<JiraIssue> searchableCachedIssues()
    {
        return client.searchableCachedIssues();
    }

    public List<JiraIssue> attention()
    {
        return client.attention();
    }
}
