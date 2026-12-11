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

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.CloseChange;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.CommentChange;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.DeleteBranchChange;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.IssueChange;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.IssueComment;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.IssueState;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.MergeChange;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.PullRequestChange;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.ReactChange;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.ReplyChange;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.RerunChange;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.ResolveChange;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.ReviewChange;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.UpdateBranchChange;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.ViewedChange;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubPullRequestWriteClient;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestRead;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestService;
import io.github.shiftinglabs.shifting.app.service.pr.UnsavedPullRequests;
import io.github.shiftinglabs.shifting.core.domain.MergeResult;
import io.github.shiftinglabs.shifting.core.domain.PullRequestRef;
import io.github.shiftinglabs.shifting.core.domain.RepoRef;
import io.github.shiftinglabs.shifting.core.hosting.HostingServer;
import io.github.shiftinglabs.shifting.core.hosting.HostingTarget;
import io.github.shiftinglabs.shifting.core.hosting.MergeStrategy;
import io.github.shiftinglabs.shifting.core.hosting.PullRequestWriter;
import io.github.shiftinglabs.shifting.core.hosting.ReviewVerdict;
import org.springframework.stereotype.Service;

import static io.github.shiftinglabs.shifting.app.utils.PullRequestRefUtil.parseRef;
import static java.util.Objects.requireNonNull;

/**
 * Makes the changes a phone asks for with this computer's own sign-in, as the phone would make them on GitHub itself: through the Mac's own
 * pull request actions where it has them, so its cache sees the change at once, and through GitHub's own calls for the rest. Each answer is
 * what happened, as the phone's receipt names it.
 */
@Service
public class CompanionHostingChanges
{
    private final PullRequestService pulls;
    private final GitHubPullRequestWriteClient github;
    private final UnsavedPullRequests unsaved;

    public CompanionHostingChanges(PullRequestService pulls, GitHubPullRequestWriteClient github, UnsavedPullRequests unsaved)
    {
        this.pulls = requireNonNull(pulls, "pulls is null");
        this.github = requireNonNull(github, "github is null");
        this.unsaved = requireNonNull(unsaved, "unsaved is null");
    }

    /** Whether the change acts at the head the phone showed, on an open pull request, so the computer reads it fresh first. */
    static boolean atHead(PullRequestChange change)
    {
        return change instanceof ReviewChange || change instanceof MergeChange || change instanceof UpdateBranchChange || change instanceof CloseChange;
    }

    /** {@code baseRef} is the branch the fresh read names; only a merge reads it. */
    String pullRequest(PullRequestRead route, String head, String baseRef, PullRequestChange change)
    {
        return switch (change) {
            case ReviewChange review -> {
                pulls.submitReview(route, pulls.storedPullRequestId(route), review.event(), review.body(), ImmutableList.of(), head);
                yield "reviewed";
            }
            case MergeChange _ -> merged(pulls.mergePullRequest(route, pulls.storedPullRequestId(route), pulls.automaticMergeStrategy(route, baseRef), head));
            case CloseChange _ -> {
                pulls.closePullRequest(route);
                yield "closed";
            }
            case UpdateBranchChange update -> {
                pulls.updateBranch(route, head, update.rebase());
                yield "branchUpdated";
            }
            case CommentChange comment -> {
                pulls.commentOnPullRequest(route, comment.body());
                yield "commented";
            }
            default -> githubOnly(route.target(), route.number(), change);
        };
    }

    /**
     * The same changes on a repository the request names, which this host watches nowhere: made through GitHub's own calls with its
     * sign-in, so nothing of the repository is kept. {@code baseRef} is the branch GitHub names now; only a merge reads it.
     */
    String named(UnsavedPullRequests.Repository repository, int number, String head, String baseRef, PullRequestChange change)
    {
        HostingTarget target = repository.target();
        PullRequestWriter writer = unsaved.writer(repository);
        return switch (change) {
            case ReviewChange review -> {
                ReviewVerdict verdict = ReviewVerdict.parse(review.event()).orElseThrow(() -> new CompanionCommandExecutor.Refused("GitHub takes no such review"));
                writer.submitReview(target, number, verdict, review.body(), ImmutableList.of(), head);
                yield "reviewed";
            }
            case MergeChange _ -> {
                MergeStrategy strategy = baseRef != null && writer.hasMergeQueue(target, baseRef) ? MergeStrategy.QUEUE
                        : MergeStrategy.parse(writer.defaultMergeStrategy(target, number)).orElse(MergeStrategy.DEFAULT);
                yield merged(writer.merge(target, number, strategy, head));
            }
            case CloseChange _ -> {
                writer.close(target, number);
                yield "closed";
            }
            case UpdateBranchChange update -> {
                writer.updateBranch(target, number, head, update.rebase());
                yield "branchUpdated";
            }
            case CommentChange comment -> {
                writer.comment(target, number, comment.body());
                yield "commented";
            }
            default -> githubOnly(target, number, change);
        };
    }

    /** What only GitHub's own calls make, for a repository watched here or not. */
    private String githubOnly(HostingTarget target, int number, PullRequestChange change)
    {
        PullRequestRef pullRequest = parseRef(target.repository().fullPath(), number);
        return switch (change) {
            case DeleteBranchChange _ -> {
                github.deleteHeadBranch(token(target), pullRequest);
                yield "branchDeleted";
            }
            case RerunChange rerun -> {
                github.rerunJob(token(target), RepoRef.of(pullRequest.owner(), pullRequest.repo()), rerun.job());
                yield "rerun";
            }
            case ResolveChange resolve -> {
                github.setReviewThreadResolved(token(target), resolve.thread(), resolve.resolved());
                yield resolve.resolved() ? "resolved" : "unresolved";
            }
            case ReplyChange reply -> {
                github.replyToReviewThread(token(target), reply.thread(), reply.body());
                yield "replied";
            }
            case ViewedChange viewed -> {
                String token = token(target);
                String id = github.pullRequestNodeId(token, pullRequest).orElseThrow(() -> new CompanionCommandExecutor.Refused("GitHub no longer shows this pull request"));
                github.setFileViewed(token, id, viewed.path(), viewed.viewed());
                yield viewed.viewed() ? "viewed" : "unviewed";
            }
            case ReactChange react -> {
                github.setReaction(token(target), react.subject(), react.content(), react.add());
                yield react.add() ? "reacted" : "unreacted";
            }
            case ReviewChange _, MergeChange _, CloseChange _, UpdateBranchChange _, CommentChange _ ->
                    throw new IllegalStateException("Made through the pull request's own actions");
        };
    }

    String issue(HostingTarget target, int number, IssueChange change)
    {
        PullRequestRef issue = parseRef(target.repository().fullPath(), number);
        return switch (change) {
            case IssueComment comment -> {
                github.createIssueComment(token(target), issue, comment.body());
                yield "commented";
            }
            case IssueState state -> {
                github.setIssueState(token(target), issue, state.close());
                yield state.close().isPresent() ? "closed" : "reopened";
            }
        };
    }

    private static String merged(MergeResult result)
    {
        if (result.merged()) {
            return "merged";
        }
        if (result.queued()) {
            return "mergeQueued";
        }
        if (result.autoMergeEnabled()) {
            return "autoMergeEnabled";
        }
        throw new CompanionCommandExecutor.Refused(result.message() == null ? "GitHub didn't merge it" : result.message());
    }

    // ponytail: GitHub.com only, as the phone's own changes are; GitLab repositories keep changing from the phone until the Mac can rerun a
    // GitLab job and reopen a GitLab issue.
    private static String token(HostingTarget target)
    {
        if (!target.access().server().equals(HostingServer.GITHUB_COM)) {
            throw new CompanionCommandExecutor.Refused("Make this change from the phone; the Mac makes it only on GitHub");
        }
        return target.access().token();
    }
}
