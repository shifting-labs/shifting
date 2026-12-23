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
package io.github.shiftinglabs.shifting.app.web;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.shifting.app.agent.IssueDevelopmentService;
import io.github.shiftinglabs.shifting.app.agent.RepositorySignIn;
import io.github.shiftinglabs.shifting.app.config.WriteVersion;
import io.github.shiftinglabs.shifting.app.review.ReviewRound;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestRefreshService;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestService;
import io.github.shiftinglabs.shifting.app.service.settings.AgentModelSetting;
import io.github.shiftinglabs.shifting.app.service.settings.AgentModelType;
import io.github.shiftinglabs.shifting.app.service.settings.ModelSettingsService;
import io.github.shiftinglabs.shifting.app.workspace.OldWorkspaceFolder;
import io.github.shiftinglabs.shifting.app.workspace.OldWorkspaceFolderService;
import io.github.shiftinglabs.shifting.app.workspace.RelatedWorkspaceAvailability;
import io.github.shiftinglabs.shifting.app.workspace.WatchRepositoryCommand;
import io.github.shiftinglabs.shifting.app.workspace.WatchRepositoryPreview;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceCommitsSettingsService;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceCommitsTarget;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceDeletionService;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceIssueService;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceMetadataService;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceRelationships;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceRelationships.Relationship;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceRepositoryService;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceSummary;
import io.github.shiftinglabs.shifting.core.domain.HostedIssuePreview;
import io.github.shiftinglabs.shifting.core.domain.IssueFilter;
import io.github.shiftinglabs.shifting.core.domain.IssueStanding;
import io.github.shiftinglabs.shifting.core.domain.PrTimelineEvent;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.domain.PullRequestPage;
import io.github.shiftinglabs.shifting.core.domain.RemoteSource;
import io.github.shiftinglabs.shifting.core.domain.RepositoryIssueDetail;
import io.github.shiftinglabs.shifting.core.domain.RepositoryMetadataSnapshot;
import io.github.shiftinglabs.shifting.core.domain.Workspace.Topology;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.request.WebRequest;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static java.util.Objects.requireNonNull;

@RestController
@RequestMapping("/api/workspaces")
public class WorkspaceController
{
    // Every table the issue attention page reads, so agent and pull request writes leave its version alone. A new read needs its table here.
    private static final List<String> ISSUE_ATTENTION_TABLES =
            ImmutableList.of("hosting_issue_rows", "hosting_issue_sync", "issue_goal", "issue_task", "watched_repo_workspaces");

    private final WorkspaceRepositoryService repositories;
    private final WorkspaceDeletionService deletion;
    private final OldWorkspaceFolderService oldFolders;
    private final PullRequestService pullRequests;
    private final PullRequestRefreshService pullRequestRefresh;
    private final WorkspaceMetadataService metadata;
    private final WorkspaceIssueService issues;
    private final ModelSettingsService models;
    private final WorkspaceCommitsSettingsService commitsSettings;
    private final IssueDevelopmentService issueDevelopment;
    private final WorkspaceRelationships relationships;
    private final RelatedWorkspaceAvailability availability;
    private final WriteVersion writes;
    private final ReviewRound reviewRound;
    private final RepositorySignIn signIn;

    public WorkspaceController(
            WorkspaceRepositoryService repositories,
            WorkspaceDeletionService deletion,
            OldWorkspaceFolderService oldFolders,
            PullRequestService pullRequests,
            PullRequestRefreshService pullRequestRefresh,
            WorkspaceMetadataService metadata,
            WorkspaceIssueService issues,
            ModelSettingsService models,
            WorkspaceCommitsSettingsService commitsSettings,
            IssueDevelopmentService issueDevelopment,
            WorkspaceRelationships relationships,
            RelatedWorkspaceAvailability availability,
            WriteVersion writes,
            ReviewRound reviewRound,
            RepositorySignIn signIn)
    {
        this.repositories = requireNonNull(repositories, "repositories is null");
        this.deletion = requireNonNull(deletion, "deletion is null");
        this.oldFolders = requireNonNull(oldFolders, "oldFolders is null");
        this.pullRequests = requireNonNull(pullRequests, "pullRequests is null");
        this.pullRequestRefresh = requireNonNull(pullRequestRefresh, "pullRequestRefresh is null");
        this.metadata = requireNonNull(metadata, "metadata is null");
        this.issues = requireNonNull(issues, "issues is null");
        this.models = requireNonNull(models, "models is null");
        this.commitsSettings = requireNonNull(commitsSettings, "commitsSettings is null");
        this.issueDevelopment = requireNonNull(issueDevelopment, "issueDevelopment is null");
        this.relationships = requireNonNull(relationships, "relationships is null");
        this.availability = requireNonNull(availability, "availability is null");
        this.writes = requireNonNull(writes, "writes is null");
        this.reviewRound = requireNonNull(reviewRound, "reviewRound is null");
        this.signIn = requireNonNull(signIn, "signIn is null");
    }

    @PostMapping
    public WorkspaceSummary watch(@RequestBody WatchRequest request)
    {
        return repositories.summary(repositories.watch(new WatchRepositoryCommand(
                request.selectedRepositoryId(),
                request.topology(),
                request.previewFingerprint(),
                request.name(),
                request.allowForkCreation())));
    }

    @PostMapping("/watch-preview")
    public WatchRepositoryPreview previewWatch(@RequestBody WatchPreviewRequest request)
    {
        return repositories.previewWatch(request.selectedRepositoryId(), request.topology());
    }

    @GetMapping
    public List<WorkspaceSummary> list()
    {
        return repositories.listWorkspaces();
    }

    @GetMapping("/retired")
    public List<WorkspaceSummary> retired()
    {
        return repositories.listRetiredWorkspaces();
    }

    @GetMapping("/old-folders")
    public List<OldWorkspaceFolder> oldFolders()
    {
        return oldFolders.list();
    }

    @GetMapping("/old-folders/{folderId}/path")
    public Map<String, String> oldFolderPath(@PathVariable String folderId)
    {
        return ImmutableMap.of("path", oldFolders.path(folderId).toString());
    }

    @GetMapping("/{workspaceId}")
    public WorkspaceSummary get(@PathVariable String workspaceId)
    {
        return repositories.getWorkspace(workspaceId);
    }

    @GetMapping("/{workspaceId}/pull-requests")
    public PullRequestPage pullRequests(@PathVariable String workspaceId, @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "50") int size)
    {
        return pullRequests.listWorkspacePullRequests(workspaceId, page, size, "");
    }

    @GetMapping("/{workspaceId}/pull-requests/merged")
    public List<PullRequest> mergedPullRequests(@PathVariable String workspaceId, @RequestParam(defaultValue = "") String search, @RequestParam(defaultValue = "50") int limit)
    {
        return pullRequests.listMergedPullRequests(workspaceId, search, limit);
    }

    @PostMapping("/{workspaceId}/pull-requests/sync")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void syncPullRequests(@PathVariable String workspaceId)
    {
        pullRequestRefresh.refreshWorkspace(workspaceId);
    }

    @GetMapping("/{workspaceId}/metadata")
    public RepositoryMetadataSnapshot metadata(@PathVariable String workspaceId)
    {
        return metadata.getSnapshot(workspaceId);
    }

    @GetMapping("/{workspaceId}/issues")
    public WorkspaceIssueHttpContract.Page issues(@PathVariable String workspaceId, @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "50") int size,
            @RequestParam(defaultValue = "") String q, @RequestParam Optional<String> label, @RequestParam Optional<String> assignee)
    {
        return WorkspaceIssueHttpContract.page(workspaceId, issues.list(workspaceId, IssueFilter.of(q, label, assignee), page, size), issueDevelopment);
    }

    @GetMapping("/{workspaceId}/issues/{issueNumber}")
    public Optional<WorkspaceIssueHttpContract.Issue> issue(@PathVariable String workspaceId, @PathVariable int issueNumber)
    {
        return issues.find(workspaceId, issueNumber).map(issue -> WorkspaceIssueHttpContract.issue(workspaceId, issue, issueDevelopment));
    }

    @GetMapping("/{workspaceId}/issues/{issueNumber}/preview")
    public HostedIssuePreview issuePreview(@PathVariable String workspaceId, @PathVariable int issueNumber)
    {
        return issues.preview(workspaceId, issueNumber);
    }

    @PostMapping("/{workspaceId}/issues/refresh")
    public WorkspaceIssueHttpContract.Page refreshIssues(@PathVariable String workspaceId)
    {
        return WorkspaceIssueHttpContract.page(workspaceId, issues.refreshIssues(workspaceId), issueDevelopment);
    }

    @GetMapping("/{workspaceId}/issues/attention")
    public WorkspaceIssueHttpContract.Page attentionIssues(@PathVariable String workspaceId, WebRequest request)
    {
        // Home re-reads every open issue on a timer; this page is built from stored rows alone, without the issues' text.
        if (request.checkNotModified(writes.current(ISSUE_ATTENTION_TABLES))) {
            return null;
        }
        return WorkspaceIssueHttpContract.page(workspaceId, issueDevelopment.attentionWithoutBodies(workspaceId), issueDevelopment);
    }

    @PatchMapping("/{workspaceId}/issues/{issueNumber}/epic")
    public IssueDevelopmentService.Metadata updateIssueEpic(@PathVariable String workspaceId, @PathVariable int issueNumber, @RequestBody IssueEpicRequest request)
    {
        return issueDevelopment.setEpic(workspaceId, issueNumber, request.isEpic());
    }

    @GetMapping("/{workspaceId}/issues/{issueNumber}/detail")
    public RepositoryIssueDetail issueDetail(@PathVariable String workspaceId, @PathVariable int issueNumber)
    {
        return issues.detail(workspaceId, issueNumber);
    }

    @PostMapping("/{workspaceId}/issues/{issueNumber}/detail/refresh")
    public RepositoryIssueDetail refreshIssueDetail(@PathVariable String workspaceId, @PathVariable int issueNumber)
    {
        return issues.refreshDetail(workspaceId, issueNumber);
    }

    @PostMapping("/{workspaceId}/issues/{issueNumber}/comments")
    public PrTimelineEvent commentOnIssue(@PathVariable String workspaceId, @PathVariable int issueNumber, @RequestBody IssueCommentRequest request)
    {
        return issues.comment(workspaceId, issueNumber, request.body());
    }

    @PostMapping("/{workspaceId}/issues/{issueNumber}/close")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void closeIssue(@PathVariable String workspaceId, @PathVariable int issueNumber)
    {
        issues.close(workspaceId, issueNumber);
    }

    @PutMapping("/{workspaceId}/issues/{issueNumber}/status")
    public IssueStanding updateIssueStatus(@PathVariable String workspaceId, @PathVariable int issueNumber, @RequestBody IssueStatusRequest request)
    {
        return issues.updateStatus(workspaceId, issueNumber, request.status(), request.duplicateOf());
    }

    @PatchMapping("/{workspaceId}/issues/{issueNumber}/type")
    public WorkspaceIssueService.IssueTypeOptions updateIssueType(@PathVariable String workspaceId, @PathVariable int issueNumber, @RequestBody IssueTypeRequest request)
    {
        return issues.updateIssueType(workspaceId, issueNumber, request.type());
    }

    @PatchMapping("/{workspaceId}/issues/{issueNumber}/metadata")
    public WorkspaceIssueService.IssueMetadata updateIssueMetadata(@PathVariable String workspaceId, @PathVariable int issueNumber, @RequestBody IssueMetadataRequest request)
    {
        return issues.updateMetadata(workspaceId, issueNumber, request.assignees(), request.labels());
    }

    @PostMapping("/{workspaceId}/sync")
    public WorkspaceSummary sync(@PathVariable String workspaceId)
    {
        return repositories.summary(repositories.requestSync(workspaceId));
    }

    @DeleteMapping("/{workspaceId}/upstream")
    public WorkspaceSummary unlinkUpstream(@PathVariable String workspaceId)
    {
        return repositories.summary(repositories.unlinkUpstream(workspaceId));
    }

    @DeleteMapping("/{workspaceId}")
    public Map<String, String> unwatch(@PathVariable String workspaceId)
    {
        repositories.unwatch(workspaceId);
        return ImmutableMap.of("result", "removed");
    }

    @DeleteMapping("/{workspaceId}/data")
    public void delete(@PathVariable String workspaceId, @RequestBody DeleteWorkspaceRequest request)
    {
        deletion.delete(workspaceId, request.confirmed(), request.repositoryName());
    }

    @PatchMapping("/{workspaceId}")
    public WorkspaceSummary rename(@PathVariable String workspaceId, @RequestBody RenameRequest request)
    {
        return repositories.summary(repositories.rename(workspaceId, request.name()));
    }

    @GetMapping("/{workspaceId}/settings")
    public WorkspaceSettingsResponse settings(@PathVariable String workspaceId)
    {
        return new WorkspaceSettingsResponse(
                ModelSettingsService.workspaceTypes().stream()
                        .map(type -> models.agentModel(type, Optional.of(workspaceId)))
                        .collect(toImmutableList()),
                commitsSettings.get(workspaceId),
                reviewRound.reviewerOn(workspaceId),
                signIn.setting(workspaceId)
                        .map(setting -> new SignInResponse(setting.command(), setting.hours(), setting.signedInAt().map(Object::toString).orElse(null)))
                        .orElse(null));
    }

    /** Saves the command a task runs before its agent when the repository's last sign-in is too old; a blank command turns it off. */
    @PutMapping("/{workspaceId}/sign-in")
    public WorkspaceSettingsResponse setSignIn(@PathVariable String workspaceId, @RequestBody SignInRequest request)
    {
        signIn.save(workspaceId, request.command(), request.hours());
        return settings(workspaceId);
    }

    /** Runs the sign-in now; the request waits until the browser login finishes or the command gives up. */
    @PostMapping("/{workspaceId}/sign-in/run")
    public WorkspaceSettingsResponse runSignIn(@PathVariable String workspaceId)
    {
        signIn.runNow(workspaceId);
        return settings(workspaceId);
    }

    /** Turns the repository's Reviewer on or off: with it on, each task gets one review before it publishes. */
    @PutMapping("/{workspaceId}/reviewer")
    public WorkspaceSettingsResponse setReviewer(@PathVariable String workspaceId, @RequestBody ReviewerRequest request)
    {
        repositories.getWorkspace(workspaceId);
        reviewRound.setReviewer(workspaceId, request.on());
        return settings(workspaceId);
    }

    @GetMapping("/{workspaceId}/relationships")
    public RelationshipsResponse relationships(@PathVariable String workspaceId)
    {
        Map<String, RemoteSource> remotes = relationships.lineRemotes(workspaceId);
        return new RelationshipsResponse(
                relationships.list(workspaceId).stream()
                        .map(link -> new RelationshipResponse(link.workspaceId(), link.kind(), link.guidance(), link.backportByDefault(),
                                availability.unavailableReason(workspaceId, link.workspaceId()).orElse(null)))
                        .collect(toImmutableList()),
                relationships.related(workspaceId).stream()
                        .map(related -> new RelatedResponse(related.workspaceId(), related.position(),
                                Optional.ofNullable(remotes.get(related.workspaceId())).map(RemoteSource::name).orElse(null),
                                availability.unavailableReason(workspaceId, related.workspaceId()).orElse(null)))
                        .collect(toImmutableList()),
                relationships.line(workspaceId).stream()
                        .map(node -> new LineNodeResponse(node.workspaceId(), node.parentWorkspaceId().orElse(null)))
                        .collect(toImmutableList()));
    }

    public record RelationshipsResponse(List<RelationshipResponse> links, List<RelatedResponse> related, List<LineNodeResponse> line) {}

    public record RelationshipResponse(String workspaceId, WorkspaceRelationships.Kind kind, String guidance, boolean backportByDefault, String unavailableReason) {}

    public record RelatedResponse(String workspaceId, WorkspaceRelationships.Position position, String remote, String unavailableReason) {}

    public record LineNodeResponse(String workspaceId, String parentWorkspaceId) {}

    @PutMapping("/{workspaceId}/relationships")
    public List<Relationship> saveRelationship(@PathVariable String workspaceId, @RequestBody Relationship relationship)
    {
        return relationships.save(workspaceId, relationship);
    }

    @DeleteMapping("/{workspaceId}/relationships/{destinationId}")
    public List<Relationship> removeRelationship(@PathVariable String workspaceId, @PathVariable String destinationId)
    {
        return relationships.remove(workspaceId, destinationId);
    }

    @PutMapping("/{workspaceId}/commits-target")
    public WorkspaceCommitsTarget setCommitsTarget(@PathVariable String workspaceId, @RequestBody CommitsTargetRequest request)
    {
        return commitsSettings.save(workspaceId, request.branch());
    }

    @DeleteMapping("/{workspaceId}/commits-target")
    public WorkspaceCommitsTarget resetCommitsTarget(@PathVariable String workspaceId)
    {
        return commitsSettings.reset(workspaceId);
    }

    @PutMapping("/{workspaceId}/agent-model/{type}")
    public AgentModelSetting setAgentModel(@PathVariable String workspaceId, @PathVariable AgentModelType type, @RequestBody AgentModelRequest request)
    {
        repositories.getWorkspace(workspaceId);
        return models.setWorkspaceOverride(workspaceId, type, request.configId(), request.model(), request.effort());
    }

    @DeleteMapping("/{workspaceId}/agent-model/{type}")
    public AgentModelSetting clearAgentModel(@PathVariable String workspaceId, @PathVariable AgentModelType type)
    {
        return models.clearWorkspaceOverride(workspaceId, type);
    }

    public record DeleteWorkspaceRequest(boolean confirmed, String repositoryName) {}

    public record WatchRequest(long selectedRepositoryId, Topology topology, String previewFingerprint, Optional<String> name, boolean allowForkCreation) {}

    public record WatchPreviewRequest(long selectedRepositoryId, Optional<Topology> topology) {}

    public record IssueCommentRequest(String body) {}

    /** A duplicate names the issue it repeats. */
    public record IssueStatusRequest(String status, Optional<Integer> duplicateOf) {}

    public record IssueTypeRequest(String type) {}

    public record IssueEpicRequest(boolean isEpic) {}

    public record IssueMetadataRequest(List<String> assignees, List<String> labels) {}

    public record RenameRequest(String name) {}

    public record AgentModelRequest(String configId, String model, Optional<String> effort) {}

    public record CommitsTargetRequest(String branch) {}

    public record ReviewerRequest(boolean on) {}

    public record SignInRequest(String command, int hours)
    {
        public SignInRequest
        {
            requireNonNull(command, "command is null");
        }
    }

    /**
     * The repository's sign-in command, as Settings shows it.
     *
     * @param signedInAt when the command last succeeded, or null before it has
     */
    public record SignInResponse(String command, int hours, String signedInAt) {}

    /**
     * @param reviewer each task gets one review before it publishes
     * @param signIn the repository's sign-in command, or null when it has none
     */
    public record WorkspaceSettingsResponse(
            List<AgentModelSetting> agents,
            WorkspaceCommitsTarget commitsTarget,
            boolean reviewer,
            SignInResponse signIn) {}
}
