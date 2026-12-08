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

import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.shifting.app.service.pr.AttentionPullRequest;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestBrief;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestRead;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestRefreshService;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestRoute;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestService;
import io.github.shiftinglabs.shifting.core.domain.DiffCommit;
import io.github.shiftinglabs.shifting.core.domain.DiffFile;
import io.github.shiftinglabs.shifting.core.domain.DiffFileContent;
import io.github.shiftinglabs.shifting.core.domain.MergeResult;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.domain.PullRequestCheckLog;
import io.github.shiftinglabs.shifting.core.domain.PullRequestDetail;
import io.github.shiftinglabs.shifting.core.domain.PullRequestDetailRefresh;
import io.github.shiftinglabs.shifting.core.domain.PullRequestPage;
import io.github.shiftinglabs.shifting.core.domain.RepoUser;
import io.github.shiftinglabs.shifting.core.domain.RepositoryLabel;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.request.WebRequest;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static com.google.common.base.Preconditions.checkArgument;
import static java.util.Objects.requireNonNull;

@RestController
public class PullRequestController
{
    private final PullRequestService pullRequests;
    private final PullRequestRefreshService refreshService;

    public PullRequestController(PullRequestService pullRequests, PullRequestRefreshService refreshService)
    {
        this.pullRequests = requireNonNull(pullRequests, "pullRequests is null");
        this.refreshService = requireNonNull(refreshService, "refreshService is null");
    }

    @GetMapping("/prs")
    public PullRequestPage list(@RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "50") int size)
    {
        return pullRequests.listPullRequests(page, size);
    }

    @GetMapping("/prs/attention")
    public List<AttentionPullRequest> attention(WebRequest request, @RequestParam Optional<String> workspaceId)
    {
        // Electron polls this every few seconds, and most polls find nothing new: answer those without rebuilding every row.
        if (workspaceId.isEmpty() && request.checkNotModified(pullRequests.attentionVersion())) {
            return null;
        }
        return pullRequests.attention(workspaceId);
    }

    @GetMapping("/prs/stored")
    public Optional<PullRequest> stored(@RequestParam("repo") String repo, @RequestParam("number") int number, PullRequestRoute route)
    {
        return pullRequests.findStored(pullRequests.prepareRead(route, repo, number));
    }

    @GetMapping("/prs/lookup")
    public PullRequest lookup(@RequestParam("repo") String repo, @RequestParam("number") int number, PullRequestRoute route)
    {
        return pullRequests.lookupPullRequest(pullRequests.prepareRead(route, repo, number));
    }

    /** For a hover card, which must neither reach the provider nor mark the pull request viewed the way opening its detail does. */
    @GetMapping("/prs/stored/description")
    public StoredDescription storedDescription(@RequestParam("repo") String repo, @RequestParam("number") int number, PullRequestRoute route)
    {
        Optional<PullRequestBrief> brief = pullRequests.findStoredBrief(pullRequests.prepareRead(route, repo, number));
        return new StoredDescription(brief.map(PullRequestBrief::description), brief.flatMap(PullRequestBrief::changedFiles), brief.flatMap(PullRequestBrief::commits));
    }

    /** Empty until a detail read has stored the pull request; an empty body is a pull request with no description. */
    public record StoredDescription(Optional<String> body, Optional<Integer> changedFiles, Optional<Integer> commits) {}

    /** For a card on Home, which must neither reach the provider nor mark the pull request viewed. */
    @GetMapping("/prs/stored/threads")
    public List<PullRequestDetail.ActivityItem> storedReviewThreads(@RequestParam("repo") String repo, @RequestParam("number") int number, PullRequestRoute route)
    {
        return pullRequests.findStoredReviewThreads(pullRequests.prepareRead(route, repo, number));
    }

    /** For a card on Home, which must neither reach the provider nor mark the pull request viewed. */
    @GetMapping("/prs/stored/comments")
    public List<PullRequestDetail.ActivityItem> storedComments(@RequestParam("repo") String repo, @RequestParam("number") int number, PullRequestRoute route)
    {
        return pullRequests.findStoredComments(pullRequests.prepareRead(route, repo, number));
    }

    @PatchMapping("/prs/{prId}/monitor")
    public PullRequest monitor(@PathVariable long prId, @RequestBody MonitorRequest request, PullRequestRoute route)
    {
        return pullRequests.setMonitored(prId, request.monitored(), route);
    }

    public record MonitorRequest(Boolean monitored)
    {
        public MonitorRequest
        {
            checkArgument(monitored != null, "monitored is required");
        }
    }

    @GetMapping("/prs/users")
    public List<RepoUser> users(@RequestParam("repo") String repo, PullRequestRoute route)
    {
        return pullRequests.listRepositoryUsers(repo, route);
    }

    @GetMapping("/prs/teams")
    public List<String> teams(@RequestParam("repo") String repo, PullRequestRoute route)
    {
        return pullRequests.listRepositoryTeams(repo, route);
    }

    @GetMapping("/prs/labels")
    public List<RepositoryLabel> labels(@RequestParam("repo") String repo, PullRequestRoute route)
    {
        return pullRequests.listRepositoryLabels(repo, route);
    }

    @PostMapping("/api/settings/sync/trigger")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void triggerSync(@RequestParam(defaultValue = "false") boolean listOnly)
    {
        if (listOnly) {
            refreshService.refreshDashboardRows();
            return;
        }
        refreshService.refreshDashboard();
    }

    /** {@code preview} is a link's card, which must not date the reader's last look the way opening the pull request does. */
    @GetMapping("/prs/detail")
    public PullRequestDetail detail(@RequestParam("repo") String repo, @RequestParam("number") int number,
            @RequestParam(value = "preview", defaultValue = "false") boolean preview, PullRequestRoute route)
    {
        PullRequestRead read = pullRequests.prepareRead(route, repo, number);
        return preview ? pullRequests.getPullRequestDetail(read) : pullRequests.openPullRequestDetail(read);
    }

    @PostMapping("/prs/detail/refresh")
    public PullRequestDetailRefresh refreshDetail(
            @RequestParam("repo") String repo,
            @RequestParam("number") int number,
            @RequestParam(value = "checksOnly", defaultValue = "false") boolean checksOnly,
            @RequestParam(value = "opened", defaultValue = "false") boolean opened,
            PullRequestRoute route)
    {
        if (opened) {
            return refreshService.refreshOpenedDetail(pullRequests.prepareRead(route, repo, number));
        }
        return checksOnly ? refreshService.refreshChecks(pullRequests.prepareRead(route, repo, number))
                : refreshService.refreshDetail(pullRequests.prepareRead(route, repo, number));
    }

    @PostMapping("/prs/detail/refresh-all")
    public PullRequestDetail refreshAllDetail(@RequestParam("repo") String repo, @RequestParam("number") int number, PullRequestRoute route)
    {
        return refreshService.refreshAllDetail(pullRequests.prepareRead(route, repo, number));
    }

    @GetMapping("/prs/diffFiles")
    public List<DiffFile> diffFiles(
            @RequestParam("repo") String repo,
            @RequestParam("number") int number,
            @RequestParam(value = "base", required = false) String baseSha,
            @RequestParam(value = "head", required = false) String headSha,
            PullRequestRoute route)
    {
        return pullRequests.getPullRequestDiffFiles(pullRequests.prepareRead(route, repo, number), baseSha, headSha);
    }

    @GetMapping("/prs/diffCommits")
    public List<DiffCommit> diffCommits(@RequestParam("repo") String repo, @RequestParam("number") int number, PullRequestRoute route)
    {
        return pullRequests.getPullRequestDiffCommits(pullRequests.prepareRead(route, repo, number));
    }

    @PostMapping("/prs/diffFiles/refresh")
    public List<DiffFile> refreshDiffFiles(
            @RequestParam("repo") String repo,
            @RequestParam("number") int number,
            @RequestParam(value = "base", required = false) String baseSha,
            @RequestParam(value = "head", required = false) String headSha,
            PullRequestRoute route)
    {
        return refreshService.refreshDiffFiles(pullRequests.prepareRead(route, repo, number), baseSha, headSha);
    }

    @PostMapping("/prs/diffContent/refresh")
    public DiffFileContent refreshDiffContent(
            @RequestParam("repo") String repo,
            @RequestParam("number") int number,
            @RequestParam("path") String path,
            @RequestParam(value = "base", required = false) String baseSha,
            @RequestParam(value = "head", required = false) String headSha,
            PullRequestRoute route)
    {
        return refreshService.refreshDiffFileContent(pullRequests.prepareRead(route, repo, number), path, baseSha, headSha);
    }

    @GetMapping("/prs/merge-mode")
    public Map<String, Boolean> mergeMode(@RequestParam("repo") String repo, @RequestParam("branch") String branch, PullRequestRoute route)
    {
        return ImmutableMap.of("mergeQueue", pullRequests.hasMergeQueue(repo, branch, route));
    }

    public record CommentRequest(String body) {}

    public record DescriptionRequest(String body) {}

    public record TitleRequest(String title) {}

    public record ResolutionRequest(boolean resolved) {}

    public record MetadataRequest(Optional<List<String>> assignees, Optional<List<String>> labels) {}

    public record ReviewerRequest(String login, boolean requested) {}

    public record ReactionRequest(
            String target,
            Optional<Long> commentId,
            String content,
            Optional<Boolean> viewerHasReacted) {}

    public record ReactionResponse(boolean viewerHasReacted) {}

    public record CommentEditRequest(String target, Long commentId, String body)
    {
        public CommentEditRequest
        {
            checkArgument(commentId != null, "commentId is required");
        }
    }

    @PatchMapping("/prs/title")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void updateTitle(
            @RequestParam("repo") String repo,
            @RequestParam("number") int number,
            @RequestBody TitleRequest request,
            PullRequestRoute route)
    {
        pullRequests.updateTitle(pullRequests.prepareRead(route, repo, number), request.title());
    }

    @PatchMapping("/prs/description")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void updateDescription(
            @RequestParam("repo") String repo,
            @RequestParam("number") int number,
            @RequestBody DescriptionRequest request,
            PullRequestRoute route)
    {
        pullRequests.updateDescription(pullRequests.prepareRead(route, repo, number), request.body());
    }

    @PatchMapping("/prs/metadata")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void updateMetadata(
            @RequestParam("repo") String repo,
            @RequestParam("number") int number,
            @RequestBody MetadataRequest request,
            PullRequestRoute route)
    {
        pullRequests.updateMetadata(pullRequests.prepareRead(route, repo, number), request.assignees(), request.labels());
    }

    @PatchMapping("/prs/reviewers")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void updateReviewer(
            @RequestParam("repo") String repo,
            @RequestParam("number") int number,
            @RequestBody ReviewerRequest request,
            PullRequestRoute route)
    {
        pullRequests.updateReviewerRequest(pullRequests.prepareRead(route, repo, number), request.login(), request.requested());
    }

    @PostMapping("/prs/comment")
    public PullRequestDetail comment(
            @RequestParam("repo") String repo,
            @RequestParam("number") int number,
            @RequestBody CommentRequest request,
            PullRequestRoute route)
    {
        return pullRequests.commentOnPullRequest(pullRequests.prepareRead(route, repo, number), request.body());
    }

    @PatchMapping("/prs/comments")
    public PullRequestDetail editComment(
            @RequestParam("repo") String repo,
            @RequestParam("number") int number,
            @RequestBody CommentEditRequest request,
            PullRequestRoute route)
    {
        return pullRequests.editComment(pullRequests.prepareRead(route, repo, number), request.target(), request.commentId(), request.body());
    }

    @PostMapping("/prs/reactions")
    public ReactionResponse toggleReaction(
            @RequestParam("repo") String repo,
            @RequestParam("number") int number,
            @RequestBody ReactionRequest request,
            PullRequestRoute route)
    {
        return new ReactionResponse(pullRequests.toggleReaction(
                pullRequests.prepareRead(route, repo, number),
                request.target(), request.commentId(), request.content(), request.viewerHasReacted()));
    }

    @PostMapping("/prs/close")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void close(@RequestParam("repo") String repo, @RequestParam("number") int number, PullRequestRoute route)
    {
        pullRequests.closePullRequest(pullRequests.prepareRead(route, repo, number));
    }

    @PostMapping("/prs/ready-for-review")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void readyForReview(@RequestParam("repo") String repo, @RequestParam("number") int number, PullRequestRoute route)
    {
        pullRequests.markReadyForReview(pullRequests.prepareRead(route, repo, number));
    }

    @PostMapping("/prs/draft")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void convertToDraft(@RequestParam("repo") String repo, @RequestParam("number") int number, PullRequestRoute route)
    {
        pullRequests.markDraft(pullRequests.prepareRead(route, repo, number));
    }

    @GetMapping("/prs/checks/log")
    public PullRequestCheckLog readCheckLog(
            @RequestParam("repo") String repo,
            @RequestParam("number") int number,
            @RequestParam("jobId") long jobId,
            PullRequestRoute route)
    {
        return pullRequests.readCheckLog(pullRequests.prepareRead(route, repo, number), jobId);
    }

    @PostMapping("/prs/checks/rerun-failed")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void rerunFailedChecks(@RequestParam("repo") String repo, @RequestParam("number") int number, PullRequestRoute route)
    {
        pullRequests.rerunFailedChecks(pullRequests.prepareRead(route, repo, number));
    }

    @PostMapping("/prs/review-comments/{commentId}/replies")
    public PullRequestDetail replyToReviewComment(
            @RequestParam("repo") String repo,
            @RequestParam("number") int number,
            @PathVariable("commentId") long commentId,
            @RequestBody CommentRequest request,
            PullRequestRoute route)
    {
        return pullRequests.replyToReviewComment(pullRequests.prepareRead(route, repo, number), commentId, request.body());
    }

    @PostMapping("/prs/review-comments/{commentId}/resolution")
    public Map<String, String> setReviewThreadResolved(
            @RequestParam("repo") String repo,
            @RequestParam("number") int number,
            @PathVariable("commentId") long commentId,
            @RequestBody ResolutionRequest request,
            PullRequestRoute route)
    {
        pullRequests.setReviewThreadResolved(pullRequests.prepareRead(route, repo, number), commentId, request.resolved());
        return ImmutableMap.of("result", request.resolved() ? "resolved" : "unresolved");
    }

    @DeleteMapping("/prs/merge-queue")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void removeFromMergeQueue(
            @RequestParam("repo") String repo,
            @RequestParam("number") int number,
            @RequestParam(value = "autoMerge", defaultValue = "false") boolean autoMerge,
            PullRequestRoute route)
    {
        pullRequests.removeFromMergeQueue(pullRequests.prepareRead(route, repo, number), autoMerge);
    }

    @PostMapping("/prs/merge")
    public MergeResult merge(
            @RequestParam("repo") String repo,
            @RequestParam("number") int number,
            @RequestParam("id") long prId,
            @RequestParam("headSha") String headSha,
            @RequestParam(value = "strategy", required = false) String strategy,
            PullRequestRoute route)
    {
        return pullRequests.mergePullRequest(pullRequests.prepareRead(route, repo, number), prId, strategy, headSha);
    }
}
