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

import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.app.jira.JiraService;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceIssueService;
import io.github.shiftinglabs.shifting.core.domain.JiraIssueSource;
import io.github.shiftinglabs.shifting.core.domain.WorkItem;
import io.github.shiftinglabs.shifting.core.domain.WorkItemEvent;
import io.github.shiftinglabs.shifting.core.domain.WorkItemLink;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.hosting.HostingFailure;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import io.github.shiftinglabs.shifting.integration.jira.JiraIssue;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static com.google.common.base.Preconditions.checkArgument;
import static io.github.shiftinglabs.shifting.app.workspace.WorkspaceException.requireWorkspace;
import static java.util.Objects.requireNonNull;

/** Publishes a local work item as an issue or a Jira ticket, on the user's click or, as an issue, on a task's authorized create_issue. */
@Service
public class WorkItemPublicationService
{
    // GitHub answers 410 when the repository has issues turned off.
    private static final Set<Integer> REFUSED = ImmutableSet.of(400, 401, 403, 404, 410, 422, 429);

    private final WorkItemService work;
    private final WorkspaceStore workspaces;
    private final WorkspaceIssueService issues;
    private final JiraService jira;
    private final Clock clock;

    public WorkItemPublicationService(WorkItemService work, WorkspaceStore workspaces, WorkspaceIssueService issues, JiraService jira, Clock clock)
    {
        this.work = requireNonNull(work, "work is null");
        this.workspaces = requireNonNull(workspaces, "workspaces is null");
        this.issues = requireNonNull(issues, "issues is null");
        this.jira = requireNonNull(jira, "jira is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    public WorkItemView publish(String workspaceId, String id, Publication request)
    {
        Workspace workspace = requireWorkspace(workspaces, workspaceId);
        WorkItem item = requirePublishable(workspaceId, id, request.source());
        if (request.source() == UnifiedWorkItem.Source.JIRA) {
            checkArgument(jira.publicationTypes(request.connectionId().orElseThrow(), request.cloudId().orElseThrow(), request.project().orElseThrow()).stream()
                    .anyMatch(type -> type.id().equals(request.issueTypeId().orElseThrow())), "Choose an available Jira work type");
        }
        String operation = "publication:" + UUID.randomUUID();
        // Use the accepted revision's content, never an edited draft supplied separately by the caller.
        item = work.beginPublication(workspaceId, id, request.expectedRevision(), operation, destination(workspace, request));
        WorkItemLink source;
        try {
            source = request.source() == UnifiedWorkItem.Source.ISSUE
                    ? GoalReferenceReader.issueLink(issues.create(workspaceId,
                            item.title(), item.acceptanceCriteria()), clock.instant())
                    : GoalReferenceReader.jiraLink(jira.publishWorkItem(request.connectionId().orElseThrow(), request.cloudId().orElseThrow(), request.project().orElseThrow(),
                            request.issueTypeId().orElseThrow(), item.title(), item.acceptanceCriteria()), clock.instant());
        }
        catch (RuntimeException failure) {
            if (refused(failure)) {
                work.publicationRejected(workspaceId, id, operation);
            }
            throw failure;
        }
        return work.published(workspaceId, id, source, operation);
    }

    /** The local item, when its title fits the destination and it has no source there yet. */
    public WorkItem requirePublishable(String workspaceId, String id, UnifiedWorkItem.Source source)
    {
        WorkItem item = work.requireItem(workspaceId, id);
        checkArgument(source == UnifiedWorkItem.Source.ISSUE || source == UnifiedWorkItem.Source.JIRA, "Choose an issue or a Jira ticket");
        checkArgument(item.links().stream().noneMatch(link -> source == UnifiedWorkItem.Source.ISSUE ? link.issueSource().isPresent()
                : link.jiraSource().isPresent()), "This work already has a source on that provider");
        checkArgument(item.title().length() <= (source == UnifiedWorkItem.Source.ISSUE ? 256 : 255), "Shorten the title before publishing");
        return item;
    }

    /** Whether the provider refused a create, so it made nothing; after any other failure it may have made one whose answer was lost. */
    public static boolean refused(RuntimeException failure)
    {
        if (failure instanceof HostingFailure hosting) {
            return hosting.kind() != HostingFailure.Kind.UNAVAILABLE && hosting.kind() != HostingFailure.Kind.INVALID_RESPONSE;
        }
        return failure instanceof ResponseStatusException response && REFUSED.contains(response.getStatusCode().value());
    }

    /** A user reconciles an uncertain outcome by naming the actual remote request. Never retries a remote create. */
    public WorkItemView reconcile(String workspaceId, String id, Publication request, String key)
    {
        Workspace workspace = requireWorkspace(workspaces, workspaceId);
        WorkItem item = work.requireItem(workspaceId, id);
        checkArgument(item.revision() == request.expectedRevision(), "Work changed; refresh before linking");
        Optional<WorkItemEvent> pending = item.history().stream().filter(event -> event.action().equals("PUBLISH_STARTED")
                && item.history().stream().noneMatch(done -> done.operationId().equals(event.operationId() + ":settled"))).findFirst();
        pending.ifPresent(event -> checkArgument(event.detail().equals(destination(workspace, request)),
                "Choose the same destination as the pending publication: " + event.detail()));
        WorkItemLink source;
        if (request.source() == UnifiedWorkItem.Source.ISSUE) {
            source = GoalReferenceReader.issueLink(issues.source(workspaceId, Integer.parseInt(key.replace("#", "")), false), clock.instant());
        }
        else {
            checkArgument(request.source() == UnifiedWorkItem.Source.JIRA, "Choose an issue or a Jira ticket");
            JiraIssue issue = jira.refreshIssueByKey(request.connectionId().orElseThrow(), request.cloudId().orElseThrow(), key);
            pending.ifPresent(event -> checkArgument(issue.key().startsWith(request.project().orElseThrow().toUpperCase(Locale.ROOT) + "-"),
                    "The ticket must belong to the project of the pending publication"));
            source = GoalReferenceReader.jiraLink(new JiraIssueSource(issue.connectionId(), issue.cloudId(), issue.id(), issue.key(), issue.url(),
                    issue.title(), issue.body(), issue.updatedAt()), clock.instant());
        }
        String operation = pending.map(WorkItemEvent::operationId).orElse("link:" + UUID.randomUUID());
        return work.published(workspaceId, id, source, operation);
    }

    private static String destination(Workspace workspace, Publication request)
    {
        return request.source() == UnifiedWorkItem.Source.ISSUE
                ? workspace.server().host() + " " + workspace.monitoredRepository().fullName().toLowerCase(Locale.ROOT)
                : "JIRA " + request.connectionId().orElseThrow() + "/" + request.cloudId().orElseThrow() + "/" + request.project().orElseThrow().toUpperCase(Locale.ROOT);
    }

    public record Publication(UnifiedWorkItem.Source source, long expectedRevision, Optional<String> connectionId, Optional<String> cloudId,
            Optional<String> project, Optional<String> issueTypeId) {}
}
