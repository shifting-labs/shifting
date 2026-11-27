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
package io.github.shiftinglabs.shifting.app.repository.github;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.shifting.core.ci.CiHeadSnapshot;
import io.github.shiftinglabs.shifting.core.ci.CiRerunResult;
import io.github.shiftinglabs.shifting.core.ci.CiRun;
import io.github.shiftinglabs.shifting.core.ci.RerunFailedJobsCommand;
import io.github.shiftinglabs.shifting.core.domain.CreatedPullRequest;
import io.github.shiftinglabs.shifting.core.domain.InlineReviewComment;
import io.github.shiftinglabs.shifting.core.domain.MergePullRequestCommand;
import io.github.shiftinglabs.shifting.core.domain.MergeResult;
import io.github.shiftinglabs.shifting.core.domain.PrReviewState;
import io.github.shiftinglabs.shifting.core.domain.PrTimelineComment;
import io.github.shiftinglabs.shifting.core.domain.PrTimelineEvent;
import io.github.shiftinglabs.shifting.core.domain.PullRequestRef;
import io.github.shiftinglabs.shifting.core.domain.RepoRef;
import io.github.shiftinglabs.shifting.core.hosting.CommentTarget;
import io.github.shiftinglabs.shifting.core.hosting.HostingTarget;
import io.github.shiftinglabs.shifting.core.hosting.MergeStrategy;
import io.github.shiftinglabs.shifting.core.hosting.PullRequestWriter;
import io.github.shiftinglabs.shifting.core.hosting.Reaction;
import io.github.shiftinglabs.shifting.core.hosting.ReviewVerdict;
import io.github.shiftinglabs.shifting.core.hosting.SubmittedReview;
import io.github.shiftinglabs.shifting.core.hosting.WriteAuthorization;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.function.Supplier;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static io.github.shiftinglabs.shifting.app.service.credentials.CredentialService.GITHUB_SERVER;
import static io.github.shiftinglabs.shifting.app.utils.PullRequestRefUtil.parseRef;
import static java.time.temporal.ChronoUnit.SECONDS;
import static java.util.Objects.requireNonNull;

@Component
public class GitHubPullRequestWriter
        implements PullRequestWriter
{
    private static final Logger log = LoggerFactory.getLogger(GitHubPullRequestWriter.class);
    private final GitHubPullRequestReadClient reads;
    private final GitHubPullRequestWriteClient writes;
    private final GitHubActionsClient actions;
    private final GitHubAccountClient accounts;
    private final Clock clock;

    public GitHubPullRequestWriter(GitHubPullRequestReadClient reads, GitHubPullRequestWriteClient writes, GitHubActionsClient actions, GitHubAccountClient accounts, Clock clock)
    {
        this.actions = requireNonNull(actions, "actions is null");
        this.reads = requireNonNull(reads, "reads is null");
        this.writes = requireNonNull(writes, "writes is null");
        this.accounts = requireNonNull(accounts, "accounts is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    private static PullRequestRef ref(HostingTarget target, int number)
    {
        checkArgument(target.access().server().equals(GITHUB_SERVER), "This adapter requires GitHub.com");
        return parseRef(target.repository().fullPath(), number);
    }

    @Override
    public PrTimelineEvent comment(HostingTarget target, int number, String body)
    {
        return writes.createIssueComment(target.access().token(), ref(target, number), body);
    }

    @Override
    public PrTimelineEvent createReviewComment(HostingTarget target, int number, InlineReviewComment comment)
    {
        return writes.createReviewComment(target.access().token(), ref(target, number), comment);
    }

    @Override
    public Optional<PrTimelineComment> replyToReviewComment(HostingTarget target, int number, long commentId, String body)
    {
        return Optional.of(writes.replyToReviewComment(target.access().token(), ref(target, number), commentId, body));
    }

    @Override
    public void updateTitle(HostingTarget target, int number, String title)
    {
        writes.updatePullRequestTitle(target.access().token(), ref(target, number), title);
    }

    @Override
    public void updateDescription(HostingTarget target, int number, String description)
    {
        writes.updatePullRequestDescription(target.access().token(), ref(target, number), description);
    }

    @Override
    public void close(HostingTarget target, int number)
    {
        writes.closePullRequest(target.access().token(), ref(target, number));
    }

    @Override
    public void close(HostingTarget target, int number, WriteAuthorization authorization)
    {
        writes.closePullRequest(target.access().token(), ref(target, number), authorization);
    }

    @Override
    public SubmittedReview approve(HostingTarget target, int number, String commitId, WriteAuthorization authorization)
    {
        String token = target.access().token();
        PullRequestRef ref = ref(target, number);
        return sendApproval(token, ref, commitId, () -> writes.approve(token, ref, commitId, authorization));
    }

    @Override
    public void reopen(HostingTarget target, int number)
    {
        writes.reopenPullRequest(target.access().token(), ref(target, number));
    }

    @Override
    public void markReady(HostingTarget target, int number)
    {
        writes.markReadyForReview(target.access().token(), node(target, number));
    }

    @Override
    public void markDraft(HostingTarget target, int number)
    {
        writes.convertToDraft(target.access().token(), node(target, number));
    }

    @Override
    public void updateBranch(HostingTarget target, int number, String headSha, boolean rebase)
    {
        writes.updatePullRequestBranch(target.access().token(), node(target, number), headSha, rebase);
    }

    @Override
    public void updateMetadata(HostingTarget target, int number, Optional<List<String>> assignees, Optional<List<String>> labels)
    {
        writes.updateIssueMetadata(target.access().token(), ref(target, number), assignees, labels);
    }

    @Override
    public void updateReviewer(HostingTarget target, int number, String login, boolean requested)
    {
        writes.updateReviewerRequest(target.access().token(), ref(target, number), login, requested);
    }

    @Override
    public void resolveThread(HostingTarget target, int number, long commentId, boolean resolved)
    {
        writes.setReviewThreadResolved(target.access().token(), reads.findReviewThreadId(target.access().token(), ref(target, number), commentId), resolved);
    }

    @Override
    public void editComment(HostingTarget target, int number, CommentTarget comment, long commentId, String body)
    {
        PullRequestRef ref = ref(target, number);
        switch (comment) {
            case ISSUE_COMMENT -> writes.updateIssueComment(target.access().token(), ref, commentId, body);
            case REVIEW_COMMENT -> writes.updateReviewComment(target.access().token(), ref, commentId, body);
            case REVIEW -> writes.updateReviewBody(target.access().token(), ref, commentId, body);
            case PULL_REQUEST -> throw new IllegalArgumentException("Unsupported comment target");
        }
    }

    @Override
    public boolean toggleReaction(HostingTarget target, int number, CommentTarget comment, Long commentId, Reaction reaction, Boolean viewerHasReacted)
    {
        PullRequestRef ref = ref(target, number);
        // The app spells reactions as GitHub's API does.
        String content = reaction.value();
        return switch (comment) {
            case PULL_REQUEST -> writes.togglePullRequestReaction(target.access().token(), ref, content, viewerHasReacted);
            case ISSUE_COMMENT -> writes.toggleIssueCommentReaction(target.access().token(), ref, commentId, content, viewerHasReacted);
            case REVIEW_COMMENT -> writes.toggleReviewCommentReaction(target.access().token(), ref, commentId, content, viewerHasReacted);
            case REVIEW -> throw new IllegalArgumentException("Unsupported reaction target");
        };
    }

    @Override
    public SubmittedReview submitReview(HostingTarget target, int number, ReviewVerdict verdict, String body,
            List<InlineReviewComment> comments, String commitId)
    {
        PullRequestRef ref = ref(target, number);
        String token = target.access().token();
        // GitHub's review events carry the verdict names.
        String event = verdict.name();
        if (verdict == ReviewVerdict.APPROVE && comments.isEmpty() && (body == null || body.isBlank())) {
            return sendApproval(token, ref, commitId, () -> writes.submitReview(token, ref, event, body, comments, commitId));
        }
        Set<Long> targets = comments.stream().map(InlineReviewComment::replyToCommentId).filter(OptionalLong::isPresent)
                .map(OptionalLong::getAsLong).collect(toImmutableSet());
        // One scan of the threads finds every reply's thread, however many replies the review holds.
        Map<Long, String> replies = targets.isEmpty() ? ImmutableMap.of() : reads.findReviewThreadIds(token, ref, targets);
        PrReviewState created = replies.isEmpty() ? writes.submitReview(token, ref, event, body, comments, commitId)
                : writes.submitReviewWithReplies(token, ref, event, body, comments, replies, commitId);
        List<PrTimelineEvent> threads = ImmutableList.of();
        if (!comments.isEmpty() && created.remoteId() != null) {
            try {
                threads = replies.isEmpty() ? reads.fetchReviewComments(token, ref, created.remoteId()) : reads.fetchPrReviewThreads(token, ref);
            }
            catch (RuntimeException failure) {
                log.warn("Review was posted but its threads could not be read: {}", failure.toString());
            }
        }
        return new SubmittedReview(Optional.of(created), threads);
    }

    private SubmittedReview sendApproval(String token, PullRequestRef ref, String commitId, Supplier<PrReviewState> send)
    {
        // GitHub reports submission times at whole-second precision.
        Instant startedAt = clock.instant().truncatedTo(SECONDS);
        PrReviewState approval;
        try {
            approval = send.get();
        }
        catch (ResponseStatusException failure) {
            if (!failure.getStatusCode().is5xxServerError()) {
                throw failure;
            }
            // A server error can follow a saved approval. Look for the receipt without repeating the write.
            Optional<PrReviewState> confirmed;
            try {
                String login = accounts.fetchUserIdentity(token, Optional.empty()).login();
                confirmed = PrReviewState.latestVerdicts(reads.fetchPrReviews(token, ref)).stream()
                        .filter(review -> login.equalsIgnoreCase(review.login()) && "APPROVED".equals(review.state()) && "".equals(review.body())
                                && commitId.equals(review.commitId()) && review.remoteId() != null && review.remoteId() > 0
                                && review.submittedAt() != null && !review.submittedAt().isBefore(startedAt))
                        .findFirst();
            }
            catch (RuntimeException lookupFailure) {
                failure.addSuppressed(lookupFailure);
                throw failure;
            }
            approval = confirmed.orElseThrow(() -> failure);
        }
        return new SubmittedReview(Optional.of(approval), ImmutableList.of());
    }

    @Override
    public String defaultMergeStrategy(HostingTarget target, int number)
    {
        return writes.mergeMethod(target.access().token(), ref(target, number));
    }

    @Override
    public MergeResult merge(HostingTarget target, int number, MergeStrategy strategy, String headSha)
    {
        return merge(target, number, strategy, headSha, Optional.empty());
    }

    @Override
    public MergeResult merge(HostingTarget target, int number, MergeStrategy strategy, String headSha, WriteAuthorization authorization)
    {
        return merge(target, number, strategy, headSha, Optional.of(authorization));
    }

    private MergeResult merge(HostingTarget target, int number, MergeStrategy strategy, String headSha, Optional<WriteAuthorization> authorization)
    {
        PullRequestRef ref = ref(target, number);
        String token = target.access().token();
        if (strategy == MergeStrategy.WHEN_READY) {
            String nodeId = node(target, number);
            return authorization.map(value -> writes.enablePullRequestAutoMerge(token, nodeId, headSha, value))
                    .orElseGet(() -> writes.enablePullRequestAutoMerge(token, nodeId, headSha));
        }
        if (strategy == MergeStrategy.QUEUE) {
            String nodeId = node(target, number);
            return authorization.map(value -> writes.enqueuePullRequest(token, nodeId, headSha, value)).orElseGet(() -> writes.enqueuePullRequest(token, nodeId, headSha));
        }
        // The default GitHub merge is a rebase, unless the repository allows only other methods.
        String method = switch (strategy) {
            case SQUASH -> "squash";
            case MERGE -> "merge";
            case REBASE -> "rebase";
            default -> defaultMergeStrategy(target, number);
        };
        try {
            MergePullRequestCommand command = new MergePullRequestCommand(method, Optional.empty(), Optional.empty(), Optional.of(headSha));
            return authorization.map(value -> writes.mergePullRequest(token, ref, command, value)).orElseGet(() -> writes.mergePullRequest(token, ref, command));
        }
        catch (ResponseStatusException failure) {
            if (failure.getStatusCode().value() == 405 && failure.getReason() != null && failure.getReason().toLowerCase(Locale.ROOT).contains("merge queue")) {
                String nodeId = node(target, number);
                return authorization.map(value -> writes.enqueuePullRequest(token, nodeId, headSha, value)).orElseGet(() -> writes.enqueuePullRequest(token, nodeId, headSha));
            }
            throw failure;
        }
    }

    @Override
    public void removeFromMergeQueue(HostingTarget target, int number, boolean autoMerge)
    {
        String nodeId = node(target, number);
        if (autoMerge) {
            writes.disablePullRequestAutoMerge(target.access().token(), nodeId);
        }
        else {
            writes.dequeuePullRequest(target.access().token(), nodeId);
        }
    }

    @Override
    public boolean hasMergeQueue(HostingTarget target, String baseRef)
    {
        PullRequestRef ref = ref(target, 1);
        return writes.hasMergeQueue(target.access().token(), RepoRef.of(ref.owner(), ref.repo()), baseRef);
    }

    @Override
    public void createBranch(HostingTarget target, RepoRef repository, String branch, String sha)
    {
        ref(target, 1);
        Optional<String> existing = writes.branchHead(target.access().token(), repository, branch);
        if (existing.isPresent()) {
            if (!existing.orElseThrow().equals(sha)) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, repository.fullName() + " already has a branch " + branch + " at another commit");
            }
            return;
        }
        writes.createBranch(target.access().token(), repository, branch, sha);
    }

    @Override
    public CreatedPullRequest create(HostingTarget target, RepoRef headRepository, String branch, String base, String title, String body, boolean draft)
    {
        PullRequestRef ref = ref(target, 1);
        // GitHub names a fork's branch owner:branch.
        String head = headRepository.fullName().equalsIgnoreCase(ref.repoFullName()) ? branch : headRepository.owner() + ":" + branch;
        return writes.createPullRequest(target.access().token(), RepoRef.of(ref.owner(), ref.repo()), head, base, title, body, draft);
    }

    @Override
    public void rerunFailedChecks(HostingTarget target, int number)
    {
        CiHeadSnapshot head = actions.inspect(target, number);
        List<CiRun> failedRuns = head.runs().stream()
                .filter(run -> run.jobs().stream().anyMatch(job -> job.actionableFailure()))
                .collect(ImmutableList.toImmutableList());
        if (failedRuns.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "No failed GitHub Actions jobs are available to rerun");
        }
        int accepted = 0;
        String rejection = "GitHub did not accept the failed-job rerun";
        for (CiRun run : failedRuns) {
            CiRerunResult result = actions.rerunFailedJobs(target, number, new RerunFailedJobsCommand(run.id(), head.headSha(), run.attempt(), true));
            if (result.outcome() == CiRerunResult.Outcome.ACCEPTED) {
                accepted++;
            }
            else {
                rejection = result.reason();
            }
        }
        if (accepted == 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, rejection);
        }
    }

    private String node(HostingTarget target, int number)
    {
        return writes.pullRequestNodeId(target.access().token(), ref(target, number))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_GATEWAY, "GitHub returned no pull request node ID"));
    }
}
