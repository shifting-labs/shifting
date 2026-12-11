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
import io.github.shiftinglabs.shifting.core.domain.MergeResult;
import io.github.shiftinglabs.shifting.core.domain.PullRequestRef;
import io.github.shiftinglabs.shifting.core.domain.RepoRef;
import io.github.shiftinglabs.shifting.core.hosting.HostingServer;
import io.github.shiftinglabs.shifting.core.hosting.HostingTarget;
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

    public CompanionHostingChanges(PullRequestService pulls, GitHubPullRequestWriteClient github)
    {
        this.pulls = requireNonNull(pulls, "pulls is null");
        this.github = requireNonNull(github, "github is null");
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
            case DeleteBranchChange _ -> {
                github.deleteHeadBranch(token(route.target()), ref(route));
                yield "branchDeleted";
            }
            case RerunChange rerun -> {
                PullRequestRef pullRequest = ref(route);
                github.rerunJob(token(route.target()), RepoRef.of(pullRequest.owner(), pullRequest.repo()), rerun.job());
                yield "rerun";
            }
            case ResolveChange resolve -> {
                github.setReviewThreadResolved(token(route.target()), resolve.thread(), resolve.resolved());
                yield resolve.resolved() ? "resolved" : "unresolved";
            }
            case ReplyChange reply -> {
                github.replyToReviewThread(token(route.target()), reply.thread(), reply.body());
                yield "replied";
            }
            case ViewedChange viewed -> {
                String token = token(route.target());
                String id = github.pullRequestNodeId(token, ref(route)).orElseThrow(() -> new CompanionCommandExecutor.Refused("GitHub no longer shows this pull request"));
                github.setFileViewed(token, id, viewed.path(), viewed.viewed());
                yield viewed.viewed() ? "viewed" : "unviewed";
            }
            case ReactChange react -> {
                github.setReaction(token(route.target()), react.subject(), react.content(), react.add());
                yield react.add() ? "reacted" : "unreacted";
            }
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

    private static PullRequestRef ref(PullRequestRead route)
    {
        return parseRef(route.repository().fullPath(), route.number());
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
