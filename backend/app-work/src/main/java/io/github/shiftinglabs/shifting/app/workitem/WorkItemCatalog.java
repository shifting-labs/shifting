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
import io.github.shiftinglabs.shifting.app.jira.JiraService;
import io.github.shiftinglabs.shifting.app.service.epic.EpicSources;
import io.github.shiftinglabs.shifting.core.domain.GoalItem;
import io.github.shiftinglabs.shifting.core.domain.GoalItemKind;
import io.github.shiftinglabs.shifting.core.domain.HostedIssueSource;
import io.github.shiftinglabs.shifting.core.domain.IssueEpic;
import io.github.shiftinglabs.shifting.core.domain.IssueFilter;
import io.github.shiftinglabs.shifting.core.domain.JiraIssueSource;
import io.github.shiftinglabs.shifting.core.domain.OpenIssuePage;
import io.github.shiftinglabs.shifting.core.domain.RepositoryIssue;
import io.github.shiftinglabs.shifting.core.domain.RepositoryIssuePage;
import io.github.shiftinglabs.shifting.core.domain.WorkItem;
import io.github.shiftinglabs.shifting.core.domain.WorkItemContextLink;
import io.github.shiftinglabs.shifting.core.domain.WorkItemLink;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.hosting.HostingProvider;
import io.github.shiftinglabs.shifting.core.store.IssueDevelopmentStore;
import io.github.shiftinglabs.shifting.core.store.RepositoryIssueStore;
import io.github.shiftinglabs.shifting.core.store.WorkItemStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import io.github.shiftinglabs.shifting.integration.jira.JiraClient.TicketId;
import io.github.shiftinglabs.shifting.integration.jira.JiraIssue;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static io.github.shiftinglabs.shifting.app.workspace.WorkspaceException.requireWorkspace;
import static io.github.shiftinglabs.shifting.integration.jira.JiraIdentifiers.segment;
import static java.util.Objects.requireNonNull;

/** Reads snapshots only. Browsing never adds work or writes to a remote service. */
@Service
public class WorkItemCatalog
{
    private final WorkspaceStore workspaces;
    private final RepositoryIssueStore issues;
    private final JiraService jira;
    private final WorkItemStore store;
    private final WorkItemService work;
    private final IssueDevelopmentStore markers;

    public WorkItemCatalog(WorkspaceStore workspaces, RepositoryIssueStore issues, JiraService jira, WorkItemStore store, WorkItemService work, IssueDevelopmentStore markers)
    {
        this.workspaces = requireNonNull(workspaces, "workspaces is null");
        this.issues = requireNonNull(issues, "issues is null");
        this.jira = requireNonNull(jira, "jira is null");
        this.store = requireNonNull(store, "store is null");
        this.work = requireNonNull(work, "work is null");
        this.markers = requireNonNull(markers, "markers is null");
    }

    public List<UnifiedWorkItem> list(String workspaceId)
    {
        return list(workspaceId, false);
    }

    public List<UnifiedWorkItem> list(String workspaceId, boolean localOnly)
    {
        Workspace workspace = requireWorkspace(workspaces, workspaceId);
        Map<String, UnifiedWorkItem> result = new LinkedHashMap<>();
        Map<String, String> owners = new LinkedHashMap<>();
        List<WorkItem> items = store.list(workspaceId);
        for (WorkItem item : items) {
            item.links().forEach(link -> owners.put(link.identity(), item.id()));
            result.put(item.id(), local(workspace, item, Optional.of(work.view(item))));
        }
        // Work another workspace owns shows here too once it links one of this repository's pull requests.
        for (WorkItem item : store.linkingRepository(workspace.monitoredRepository().fullName())) {
            Optional<Workspace> owner = workspaces.findById(item.workspaceId());
            if (owner.isPresent() && !item.workspaceId().equals(workspaceId) && !result.containsKey(item.id())) {
                item.links().forEach(link -> owners.putIfAbsent(link.identity(), item.id()));
                result.put(item.id(), local(owner.orElseThrow(), item, Optional.of(work.view(item))));
            }
        }
        if (localOnly) {
            // Local rows need only their own remote references and parent Epics, not every cached issue and ticket.
            items.stream().flatMap(item -> item.links().stream()).map(WorkItemLink::reference).filter(reference -> reference.kind() == GoalItemKind.ISSUE)
                    .map(reference -> GoalReferenceReader.NumberedKey.parse(reference.key()))
                    .filter(reference -> reference.repo().equalsIgnoreCase(workspace.monitoredRepository().fullName()))
                    .forEach(reference -> issues.find(workspaces, workspace, reference.number())
                            .ifPresent(issue -> add(result, owners, issueItem(workspace, issue))));
            items.stream().flatMap(item -> item.links().stream()).filter(link -> link.reference().kind() == GoalItemKind.JIRA)
                    .flatMap(link -> EpicSources.ticket(link.identity()).stream())
                    .forEach(ticket -> jira.cachedIssue(ticket.cloudId(), ticket.issueId())
                            .filter(issue -> issue.workspace().filter(value -> value.id().equals(workspaceId)).isPresent())
                            .ifPresent(issue -> add(result, owners, jiraItem(issue, Optional.of(workspace)))));
            items.stream().flatMap(item -> item.epicId().stream()).distinct().filter(id -> id.startsWith("JIRA:") && !owners.containsKey(id))
                    .flatMap(id -> EpicSources.ticket(id).stream())
                    .forEach(ticket -> jira.cachedIssue(ticket.cloudId(), ticket.issueId())
                            .filter(issue -> issue.workspace().filter(value -> value.id().equals(workspaceId)).isPresent())
                            .ifPresent(issue -> add(result, owners, jiraItem(issue, Optional.of(workspace)))));
        }
        else {
            int page = 0;
            RepositoryIssuePage found;
            do {
                found = issues.findPage(workspaces, workspace, page++, 100);
                found.issues().forEach(issue -> add(result, owners, issueItem(workspace, issue)));
            }
            while (found.hasMore());
            for (JiraIssue issue : jira.cachedIssues()) {
                if (issue.workspace().filter(value -> value.id().equals(workspaceId)).isPresent()) {
                    add(result, owners, jiraItem(issue, Optional.of(workspace)));
                }
            }
        }
        // The issue cache may not hold an Epic's issue; its mark still names it by number, so work in it shows and opens its Epic.
        String repository = workspace.monitoredRepository().fullName().toLowerCase(Locale.ROOT);
        items.stream().flatMap(item -> item.epicId().stream()).distinct()
                .filter(epicId -> epicId.startsWith("ISSUE:" + workspace.issueHost() + ":") && !owners.containsKey(epicId) && !result.containsKey(epicId))
                .forEach(epicId -> markers.findEpic(workspace.issueHost(), EpicSources.issueId(epicId))
                        .filter(epic -> epic.isEpic() && epic.repo().equals(repository)).ifPresent(epic -> {
                            Optional<RepositoryIssue> cached = localOnly ? issues.find(workspaces, workspace, epic.number()) : Optional.empty();
                            if (cached.isPresent()) {
                                add(result, owners, issueItem(workspace, cached.orElseThrow()));
                                return;
                            }
                            result.put(epicId, placeholder(workspace, epicId, epic));
                        }));
        return result.values().stream().sorted(Comparator.comparing(UnifiedWorkItem::updatedAt).reversed()).collect(toImmutableList());
    }

    /**
     * Every workspace's work and the issues and tickets it tracks, then the user's cached Jira tickets that no work has yet, including tickets
     * no workspace has. A repository's other open issues stay on its own page.
     */
    public List<UnifiedWorkItem> listEverywhere()
    {
        Map<String, UnifiedWorkItem> rows = new LinkedHashMap<>();
        for (Workspace workspace : workspaces.findAll()) {
            list(workspace.id(), true).forEach(row -> rows.putIfAbsent(row.id(), row));
        }
        for (JiraIssue issue : jira.cachedIssues()) {
            if (store.findByIdentity(WorkItemLink.jiraIdentity(issue.cloudId(), issue.id())).isEmpty()) {
                Optional<Workspace> assigned = issue.workspace().flatMap(link -> workspaces.findById(link.id()));
                UnifiedWorkItem row = jiraItem(issue, assigned);
                rows.putIfAbsent(row.id(), row);
            }
        }
        return rows.values().stream().sorted(Comparator.comparing(UnifiedWorkItem::updatedAt).reversed()).collect(toImmutableList());
    }

    /** A page of the open issues stored for every watched repository this provider hosts that match the filter, the most recently updated first. */
    public WatchedIssuePage listOpenIssues(HostingProvider provider, IssueFilter filter, int page, int pageSize)
    {
        requireNonNull(provider, "provider is null");
        Map<Long, Workspace> watched = new LinkedHashMap<>();
        for (Workspace workspace : workspaces.findAll()) {
            if (workspace.provider() == provider) {
                workspaces.findHostingRepositoryId(workspace.id()).ifPresent(id -> watched.putIfAbsent(id, workspace));
            }
        }
        OpenIssuePage found = issues.findPageAcross(watched.keySet(), filter, page, pageSize);
        return new WatchedIssuePage(found.rows().stream().map(row -> new WatchedIssuePage.Row(watched.get(row.repositoryId()), row.issue())).collect(toImmutableList()),
                found.page(), found.totalIssues(), found.hasMore(), found.syncedAt());
    }

    private static UnifiedWorkItem local(Workspace owner, WorkItem item, Optional<WorkItemView> view)
    {
        Optional<WorkItemLink> source = WorkItemService.source(item);
        String body = source.flatMap(link -> link.issueSource().map(HostedIssueSource::body)
                .or(() -> link.jiraSource().map(JiraIssueSource::body))).orElse(item.acceptanceCriteria());
        UnifiedWorkItem.Source kind = source.map(link -> type(link.reference().kind())).orElse(UnifiedWorkItem.Source.LOCAL);
        List<String> touched = item.links().stream()
                .filter(link -> link.reference().kind() == GoalItemKind.PULL_REQUEST || link.reference().kind() == GoalItemKind.ISSUE)
                .map(link -> GoalReferenceReader.NumberedKey.parse(link.reference().key()).repo().toLowerCase(Locale.ROOT)).distinct().collect(toImmutableList());
        return new UnifiedWorkItem(item.id(), kind, item.title(), body, item.state().name(), item.state() == WorkItem.State.DONE || item.state() == WorkItem.State.DROPPED,
                item.updatedAt(), source.map(WorkItemLink::reference), view, Optional.of(item.workspaceId()), touched.isEmpty() ? repository(owner) : touched,
                kind == UnifiedWorkItem.Source.ISSUE ? Optional.of(owner.provider()) : Optional.empty());
    }

    private static UnifiedWorkItem issueItem(Workspace workspace, RepositoryIssue issue)
    {
        WorkItemLink link = GoalReferenceReader.issueLink(new HostedIssueSource(workspace.issueHost(), issue.id(), workspace.monitoredRepository().fullName(),
                issue.number(), issue.htmlUrl(), issue.title(), issue.body(), issue.updatedAt()), issue.updatedAt());
        return new UnifiedWorkItem(link.identity(), UnifiedWorkItem.Source.ISSUE, issue.title(), issue.body(), "Open", false, issue.updatedAt(),
                Optional.of(link.reference()), Optional.empty(), Optional.of(workspace.id()), repository(workspace), Optional.of(workspace.provider()));
    }

    private static UnifiedWorkItem jiraItem(JiraIssue issue, Optional<Workspace> workspace)
    {
        WorkItemLink link = GoalReferenceReader.jiraLink(new JiraIssueSource(issue.connectionId(), issue.cloudId(), issue.id(),
                issue.key(), issue.url(), issue.title(), issue.body(), issue.updatedAt()), issue.updatedAt());
        return new UnifiedWorkItem(link.identity(), UnifiedWorkItem.Source.JIRA, issue.title(), issue.body(), issue.status().name(), issue.status().category().equals("done"),
                issue.updatedAt(), Optional.of(link.reference()), Optional.empty(), workspace.map(Workspace::id),
                workspace.map(WorkItemCatalog::repository).orElse(ImmutableList.of()), Optional.empty());
    }

    private static UnifiedWorkItem placeholder(Workspace workspace, String id, IssueEpic epic)
    {
        GoalItem reference = new GoalItem(GoalItemKind.ISSUE, GoalItem.numberedKey(epic.repo(), epic.number()), "#" + epic.number(), "", epic.updatedAt());
        return new UnifiedWorkItem(id, UnifiedWorkItem.Source.ISSUE, "", "", "Epic", false, epic.updatedAt(), Optional.of(reference), Optional.empty(),
                Optional.of(workspace.id()), repository(workspace), Optional.of(workspace.provider()));
    }

    private static List<String> repository(Workspace workspace)
    {
        return ImmutableList.of(workspace.monitoredRepository().fullName().toLowerCase(Locale.ROOT));
    }

    private static void add(Map<String, UnifiedWorkItem> result, Map<String, String> owners, UnifiedWorkItem remote)
    {
        String id = owners.getOrDefault(remote.id(), remote.id());
        UnifiedWorkItem item = result.get(id);
        if (item == null) {
            result.put(id, remote);
        }
        else if (item.reference().isEmpty() || item.source() == remote.source()) {
            result.put(id, overlay(item, remote));
        }
    }

    private static UnifiedWorkItem overlay(UnifiedWorkItem item, UnifiedWorkItem remote)
    {
        return new UnifiedWorkItem(item.id(), remote.source(), remote.title(), remote.description(), remote.status(), remote.closed(), remote.updatedAt(),
                remote.reference(), item.work(), item.workspaceId(), item.repositories(), remote.provider().or(item::provider));
    }

    public UnifiedWorkItem read(String workspaceId, String id)
    {
        Workspace workspace = requireWorkspace(workspaces, workspaceId);
        return find(workspaceId, workspace, id, true)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Work item not found in this workspace"));
    }

    private Optional<UnifiedWorkItem> find(String workspaceId, Workspace workspace, String id, boolean includeWork)
    {
        Optional<WorkItem> owner = store.findByIdentity(id).filter(item -> item.workspaceId().equals(workspaceId))
                .or(() -> store.find(id).filter(item -> item.workspaceId().equals(workspaceId)));
        if (owner.isPresent()) {
            WorkItem item = owner.orElseThrow();
            UnifiedWorkItem local = local(workspace, item, includeWork ? Optional.of(work.view(item)) : Optional.empty());
            List<String> aliases = item.links().stream().map(WorkItemLink::identity).collect(toImmutableList());
            return Optional.of(remote(workspaceId, workspace, local.source(), aliases).map(snapshot -> overlay(local, snapshot)).orElse(local));
        }
        return remote(workspaceId, workspace, sourceOf(id), ImmutableList.of(id))
                .or(() -> issueId(workspace, id)
                        .flatMap(issueId -> markers.findEpic(workspace.issueHost(), issueId))
                        .filter(epic -> epic.isEpic() && epic.repo().equals(workspace.monitoredRepository().fullName().toLowerCase(Locale.ROOT)))
                        .filter(epic -> store.hasEpicMember(workspaceId, id))
                        .map(epic -> placeholder(workspace, id, epic)));
    }

    private Optional<UnifiedWorkItem> remote(String workspaceId, Workspace workspace, UnifiedWorkItem.Source source, List<String> aliases)
    {
        return switch (source) {
            case LOCAL -> Optional.empty();
            // The catalog visits newer issues first. Its last matching alias supplies the displayed snapshot.
            case ISSUE -> workspaces.findHostingRepositoryId(workspaceId).flatMap(repositoryId -> aliases.stream()
                    .flatMap(alias -> issueId(workspace, alias).filter(value -> WorkItemLink.issueIdentity(workspace.issueHost(), value).equals(alias)).stream())
                    .flatMap(issueId -> issues.findByRemoteId(repositoryId, issueId).stream())
                    .min(Comparator.comparing(RepositoryIssue::updatedAt).thenComparingInt(RepositoryIssue::number))
                    .map(issue -> issueItem(workspace, issue)));
            case JIRA -> {
                Set<TicketId> tickets = aliases.stream().flatMap(alias -> ticketId(alias).stream()).collect(toImmutableSet());
                yield jira.cachedIssues(tickets).stream().filter(issue -> issue.workspace().filter(value -> value.id().equals(workspaceId)).isPresent())
                        .reduce((previous, next) -> next).map(issue -> jiraItem(issue, Optional.of(workspace)));
            }
        };
    }

    private static Optional<Long> issueId(Workspace workspace, String id)
    {
        if (id.startsWith("ISSUE:" + workspace.issueHost() + ":")) {
            try {
                return Optional.of(EpicSources.issueId(id));
            }
            catch (NumberFormatException ignored) {
                // A malformed catalog identity has no cached issue.
            }
        }
        return Optional.empty();
    }

    private static Optional<TicketId> ticketId(String id)
    {
        try {
            return EpicSources.ticket(id).filter(ticket -> WorkItemLink.jiraIdentity(ticket.cloudId(), ticket.issueId()).equals(id))
                    .map(ticket -> new TicketId(segment(ticket.cloudId()), segment(ticket.issueId())));
        }
        catch (IllegalArgumentException ignored) {
            return Optional.empty();
        }
    }

    public WorkItemView linkContext(String workspaceId, String id, long expectedRevision, String targetId)
    {
        requireContextRequest(expectedRevision, targetId);
        WorkItem item = work.requireItem(workspaceId, id);
        UnifiedWorkItem target = read(workspaceId, targetId);
        checkArgument(!target.id().equals(id), "A work item cannot reference itself");
        if (item.contextLinks().stream().anyMatch(link -> resolveId(workspaceId, link.targetId()).equals(target.id()))) {
            return work.changeContextLinks(workspaceId, id, expectedRevision, item.contextLinks(), "");
        }
        checkArgument(item.contextLinks().size() < 50, "A work item can have at most 50 context links");
        return work.changeContextLinks(workspaceId, id, expectedRevision, ImmutableList.<WorkItemContextLink>builder().addAll(item.contextLinks())
                .add(new WorkItemContextLink(target.id(), target.title())).build(), "Linked context: " + target.title());
    }

    public WorkItemView unlinkContext(String workspaceId, String id, long expectedRevision, String targetId)
    {
        requireContextRequest(expectedRevision, targetId);
        WorkItem item = work.requireItem(workspaceId, id);
        String resolved = resolveId(workspaceId, targetId);
        List<WorkItemContextLink> remaining = item.contextLinks().stream()
                .filter(link -> !link.targetId().equals(targetId) && !resolveId(workspaceId, link.targetId()).equals(resolved)).collect(toImmutableList());
        String title = item.contextLinks().stream().filter(link -> !remaining.contains(link)).map(WorkItemContextLink::title).findFirst().orElse(targetId);
        return work.changeContextLinks(workspaceId, id, expectedRevision, remaining, "Unlinked context: " + title);
    }

    /** Direct summaries only: cycles never recursively expand another item's private context. */
    public List<WorkItemContextView> contextLinks(String workspaceId, String id)
    {
        WorkItem item = work.requireItem(workspaceId, id);
        if (item.contextLinks().isEmpty()) {
            return ImmutableList.of();
        }
        Workspace workspace = requireWorkspace(workspaces, workspaceId);
        return item.contextLinks().stream().map(link -> {
            Optional<UnifiedWorkItem> found = find(workspaceId, workspace, link.targetId(), false);
            String resolved = found.map(UnifiedWorkItem::id).orElse(link.targetId());
            Optional<UnifiedWorkItem> target = found.filter(value -> !value.id().equals(id));
            return target.map(value -> new WorkItemContextView(link.targetId(), value.id(), value.source(), value.title(), value.status(), true, value.reference()))
                    .orElseGet(() -> new WorkItemContextView(link.targetId(), resolved, sourceOf(link.targetId()), link.title(),
                            resolved.equals(id) ? "Same work item" : "Unavailable", false, Optional.empty()));
        }).collect(toImmutableList());
    }

    private String resolveId(String workspaceId, String id)
    {
        return store.findByIdentity(id).filter(item -> item.workspaceId().equals(workspaceId)).map(WorkItem::id).orElse(id);
    }

    private static void requireContextRequest(long expectedRevision, String targetId)
    {
        checkArgument(expectedRevision >= 0 && targetId != null && !targetId.isBlank(), "Target work item and revision are required");
    }

    private static UnifiedWorkItem.Source sourceOf(String id)
    {
        if (id.startsWith("ISSUE:")) {
            return UnifiedWorkItem.Source.ISSUE;
        }
        return id.startsWith("JIRA:") ? UnifiedWorkItem.Source.JIRA : UnifiedWorkItem.Source.LOCAL;
    }

    private static UnifiedWorkItem.Source type(GoalItemKind kind)
    {
        return kind == GoalItemKind.ISSUE ? UnifiedWorkItem.Source.ISSUE : UnifiedWorkItem.Source.JIRA;
    }
}
