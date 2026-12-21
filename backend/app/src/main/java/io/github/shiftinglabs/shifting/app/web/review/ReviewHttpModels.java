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
package io.github.shiftinglabs.shifting.app.web.review;

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.app.review.AgentReviewProjection;
import io.github.shiftinglabs.shifting.app.review.AgentReviewProjection.TaskView;
import io.github.shiftinglabs.shifting.app.review.AgentReviewProjection.TurnView;
import io.github.shiftinglabs.shifting.app.review.AgentReviewProjection.WorktreeSyncView;
import io.github.shiftinglabs.shifting.app.review.ReviewConfiguration;
import io.github.shiftinglabs.shifting.app.review.ReviewDiffAnchors;
import io.github.shiftinglabs.shifting.app.review.ReviewMergeVerdict;
import io.github.shiftinglabs.shifting.app.review.ReviewPublicationService;
import io.github.shiftinglabs.shifting.core.review.AgentReview;
import io.github.shiftinglabs.shifting.core.review.ReviewAnchor;
import io.github.shiftinglabs.shifting.core.review.ReviewCommit;
import io.github.shiftinglabs.shifting.core.review.ReviewCoverage;
import io.github.shiftinglabs.shifting.core.review.ReviewDraft;
import io.github.shiftinglabs.shifting.core.review.ReviewDraftItem;
import io.github.shiftinglabs.shifting.core.review.ReviewDraftItem.CodeLine;
import io.github.shiftinglabs.shifting.core.review.ReviewEvidence;
import io.github.shiftinglabs.shifting.core.review.ReviewFinding;
import io.github.shiftinglabs.shifting.core.review.ReviewInvestigation;
import io.github.shiftinglabs.shifting.core.review.ReviewMessage;
import io.github.shiftinglabs.shifting.core.review.ReviewPublication;
import io.github.shiftinglabs.shifting.core.review.ReviewRun;
import io.github.shiftinglabs.shifting.core.review.ReviewStep;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkOptionalText;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkText;
import static java.util.Objects.requireNonNull;

/** The review pane's HTTP shapes. Nothing here carries a token, a filesystem path, or provider JSON. */
final class ReviewHttpModels
{
    /** Enough rows for the app to choose three unchanged lines on each side, past a few changed ones. */
    private static final int ROWS_AROUND = 8;
    /** As much as an answer to an agent's question takes. */
    private static final int MAX_FOCUS = 4000;

    private ReviewHttpModels() {}

    static ReviewResponse review(AgentReviewProjection projection)
    {
        requireNonNull(projection, "projection is null");
        return review(projection, projection.runs());
    }

    /** A review in its workspace's list, which is read every few seconds and shows no code, so its findings come without their rows. */
    static ReviewResponse listed(AgentReviewProjection projection)
    {
        requireNonNull(projection, "projection is null");
        return review(projection, ImmutableList.of());
    }

    private static ReviewResponse review(AgentReviewProjection projection, List<ReviewRun> diffs)
    {
        AgentReview review = projection.review();
        return new ReviewResponse(
                review.id(),
                review.workspaceId(),
                review.repo(),
                review.number(),
                review.sourceTaskId(),
                review.state().name(),
                review.followUpPaused(),
                review.observedHeadSha(),
                review.latestCompletedRunId(),
                review.version(),
                review.createdAt(),
                review.closedAt(),
                projection.runs().stream().map(ReviewHttpModels::run).collect(toImmutableList()),
                projection.findings().stream().map(finding -> finding(finding, diffs)).collect(toImmutableList()),
                projection.messages().stream().map(ReviewHttpModels::message).collect(toImmutableList()),
                projection.task(),
                projection.activeTurn(),
                projection.queuedInputIds(),
                projection.queuePause(),
                projection.pendingApprovals(),
                projection.shiftingTurnIds(),
                projection.draft().map(ReviewHttpModels::draft),
                // AgentReviewService.listedPullRequests versions these fields for the list.
                projection.pullRequest().map(pullRequest -> new PullRequestResponse(pullRequest.title(), pullRequest.state(), pullRequest.draft(), pullRequest.htmlUrl())),
                ReviewMergeVerdict.of(review, projection.runs(), projection.findings(), projection.pullRequest()),
                projection.worktreeSync(),
                review.replay());
    }

    private static RunResponse run(ReviewRun run)
    {
        return new RunResponse(
                run.id(),
                run.ordinal(),
                run.scope().name(),
                run.baseRef(),
                run.baseSha(),
                run.mergeBaseSha(),
                run.headSha(),
                run.worktreeTreeSha(),
                run.priorHeadSha(),
                run.commits(),
                run.diff().size(),
                run.turnIds(),
                run.state().name(),
                run.coverage(),
                run.investigation(),
                run.steps(),
                ImmutableList.copyOf(run.evidence().values()),
                run.outcome(),
                run.createdAt(),
                run.endedAt());
    }

    private static FindingResponse finding(ReviewFinding finding, List<ReviewRun> diffs)
    {
        Optional<ReviewAnchor> anchor = finding.anchor();
        return new FindingResponse(
                finding.id(),
                finding.label(),
                finding.runId(),
                finding.title(),
                finding.body(),
                finding.walkthrough(),
                finding.severity(),
                anchor.map(ReviewAnchor::path),
                anchor.map(ReviewAnchor::side),
                anchor.map(ReviewAnchor::startLine),
                anchor.map(ReviewAnchor::endLine),
                anchor.map(ReviewAnchor::label),
                anchor.map(ReviewAnchor::excerpt).orElse(ImmutableList.of()),
                anchor.map(ReviewAnchor::addedLines).orElse(ImmutableList.of()),
                anchor.map(value -> rows(value, finding.validatedHeadSha(), diffs)).orElse(ImmutableList.of()),
                finding.evidence(),
                finding.revision(),
                finding.state().name(),
                finding.stateReason(),
                finding.outdated(),
                finding.validatedHeadSha(),
                finding.version(),
                finding.updatedAt(),
                finding.memories(),
                finding.origin().name(),
                finding.resolvedByTaskId());
    }

    /** A comment's rows as the diff it was last validated against has them. Another head can hold other code around the same lines. */
    private static List<DiffRowResponse> rows(ReviewAnchor anchor, String validatedHeadSha, List<ReviewRun> diffs)
    {
        return diffs.reversed().stream()
                .filter(run -> validatedHeadSha.equals(run.sourceRevision()))
                // Only the comment's own file: a review is read often, and its whole diff can be large.
                .map(run -> ReviewDiffAnchors.of(run.diff().stream().filter(file -> file.filename().equals(anchor.path())).collect(toImmutableList()))
                        .rows(anchor, ROWS_AROUND))
                .filter(rows -> !rows.isEmpty())
                .findFirst()
                .orElse(ImmutableList.of()).stream()
                .map(row -> new DiffRowResponse(
                        switch (row.kind()) {
                            case '+' -> "add";
                            case '-' -> "del";
                            default -> "context";
                        },
                        row.oldLine(),
                        row.side().equals("RIGHT") ? OptionalInt.of(row.line()) : OptionalInt.empty(),
                        row.text()))
                .collect(toImmutableList());
    }

    private static MessageResponse message(AgentReviewProjection.MessageView view)
    {
        ReviewMessage message = view.message();
        return new MessageResponse(
                message.id(),
                message.findingId(),
                message.runId(),
                message.author().name(),
                message.body(),
                message.targetRevision(),
                view.turnId(),
                message.queuedInputId(),
                view.messageEventId(),
                message.createdAt(),
                message.developerTaskId(),
                view.developerAnswering());
    }

    static DraftResponse draft(ReviewDraft draft)
    {
        return new DraftResponse(
                draft.id(),
                draft.repo(),
                draft.number(),
                draft.body(),
                draft.event(),
                draft.reviewPublication().map(ReviewHttpModels::publication),
                draft.items().stream().map(ReviewHttpModels::item).collect(toImmutableList()),
                draft.postedSummaryFindingIds(),
                draft.version(),
                draft.updatedAt());
    }

    private static PublicationResponse publication(ReviewPublication publication)
    {
        return new PublicationResponse(publication.state().name(), publication.remoteReviewId(), publication.remoteCommentId(), publication.url(), publication.at());
    }

    private static DraftItemResponse item(ReviewDraftItem item)
    {
        return new DraftItemResponse(
                item.id(),
                item.replyToCommentId(),
                item.source().name(),
                item.findingId(),
                item.findingRevision(),
                item.commitId(),
                item.path(),
                item.side(),
                item.line(),
                item.startLine(),
                item.body(),
                item.included(),
                item.published(),
                item.publication().map(ReviewHttpModels::publication),
                item.codeLines());
    }

    static PublishResponse publish(ReviewPublicationService.Publication publication)
    {
        return new PublishResponse(draft(publication.draft()), publication.publishedItemIds(), publication.uncertainReason());
    }

    record ReviewResponse(
            String id,
            String workspaceId,
            String repo,
            OptionalInt number,
            Optional<String> sourceTaskId,
            String state,
            boolean followUpPaused,
            Optional<String> observedHeadSha,
            Optional<String> latestCompletedRunId,
            long version,
            Instant createdAt,
            Optional<Instant> closedAt,
            List<RunResponse> runs,
            List<FindingResponse> findings,
            List<MessageResponse> messages,
            TaskView task,
            Optional<TurnView> activeTurn,
            List<String> queuedInputIds,
            Optional<String> queuePause,
            int pendingApprovals,
            List<String> shiftingTurnIds,
            Optional<DraftResponse> draft,
            Optional<PullRequestResponse> pullRequest,
            Optional<ReviewMergeVerdict> mergeVerdict,
            Optional<WorktreeSyncView> worktreeSync,
            Optional<AgentReview.Replay> replay) {}

    record RunResponse(
            String id,
            int ordinal,
            String scope,
            String baseRef,
            String baseSha,
            String mergeBaseSha,
            String headSha,
            Optional<String> worktreeTreeSha,
            Optional<String> priorHeadSha,
            List<ReviewCommit> commits,
            int changedFiles,
            List<String> turnIds,
            String state,
            Optional<ReviewCoverage> coverage,
            Optional<ReviewInvestigation> investigation,
            List<ReviewStep> steps,
            List<ReviewEvidence> evidence,
            Optional<String> outcome,
            Instant createdAt,
            Optional<Instant> endedAt) {}

    record FindingResponse(
            String id,
            String label,
            String runId,
            String title,
            String body,
            Optional<String> walkthrough,
            Optional<String> severity,
            Optional<String> path,
            Optional<String> side,
            Optional<Integer> startLine,
            Optional<Integer> endLine,
            Optional<String> range,
            List<String> excerpt,
            List<Integer> addedLines,
            List<DiffRowResponse> rows,
            List<ReviewEvidence> evidence,
            int revision,
            String state,
            Optional<String> stateReason,
            boolean outdated,
            String validatedHeadSha,
            long version,
            Instant updatedAt,
            List<ReviewFinding.MemoryCitation> memories,
            String origin,
            Optional<String> resolvedByTaskId) {}

    /** One row of the diff a comment is about; {@code kind} is add, del or context, and a row has no number on a side it is not on. */
    record DiffRowResponse(String kind, OptionalInt oldLine, OptionalInt newLine, String content) {}

    record MessageResponse(
            String id,
            Optional<String> findingId,
            String runId,
            String author,
            String body,
            int targetRevision,
            Optional<String> turnId,
            Optional<String> queuedInputId,
            Optional<String> messageEventId,
            Instant createdAt,
            Optional<String> developerTaskId,
            boolean developerAnswering) {}

    record ConfigureRequest(Long expectedVersion, String laneId, String model, Optional<String> effort, Optional<String> serviceTier)
    {
        ConfigureRequest
        {
            checkText(laneId, "laneId");
            checkText(model, "model");
            checkArgument(expectedVersion != null, "expectedVersion is required");
        }
    }

    record PullRequestResponse(String title, String state, boolean draft, String htmlUrl) {}

    record DraftResponse(
            String id,
            String repo,
            int number,
            String body,
            String event,
            Optional<PublicationResponse> reviewPublication,
            List<DraftItemResponse> items,
            List<String> postedSummaryFindingIds,
            long version,
            Instant updatedAt) {}

    record DraftItemResponse(
            String id,
            OptionalLong replyToCommentId,
            String source,
            Optional<String> findingId,
            OptionalInt findingRevision,
            Optional<String> commitId,
            String path,
            String side,
            int line,
            OptionalInt startLine,
            String body,
            boolean included,
            boolean published,
            Optional<PublicationResponse> publication,
            List<CodeLine> codeLines) {}

    record PublicationResponse(
            String state,
            OptionalLong remoteReviewId,
            OptionalLong remoteCommentId,
            Optional<String> url,
            Instant at) {}

    record DeliveryResponse(DraftResponse draft, boolean canRestore, Optional<String> moveToHead) {}

    record PublishResponse(DraftResponse draft, List<String> publishedItemIds, Optional<String> uncertainReason) {}

    /** A review start; {@code commits} are the consecutive commits, oldest first, its first run covers, and absent or empty means the whole pull request. */
    /** {@code focus} is the user's own words on what the review should look at. */
    record StartRequest(String workspaceId, String repo, Integer number, Optional<List<String>> commits, Optional<ConfigurationRequest> configuration,
            Optional<String> focus)
    {
        StartRequest
        {
            checkText(workspaceId, "workspaceId");
            checkText(repo, "repo");
            checkArgument(number != null, "number is required");
            checkOptionalText(focus, "focus", MAX_FOCUS);
        }
    }

    /** {@code focus} is the user's own words on what the next run should check. */
    record UpdateRequest(Optional<String> focus)
    {
        UpdateRequest
        {
            checkOptionalText(focus, "focus", MAX_FOCUS);
        }
    }

    record ConfigurationRequest(String laneId, String model, Optional<String> effort, Optional<String> serviceTier)
    {
        ReviewConfiguration selection()
        {
            return new ReviewConfiguration(new AgentLaneId(laneId), model, effort, serviceTier);
        }
    }

    record StopRuntimeRequest(String generation) {}

    /** A private question on the whole review or one finding, with the revision the user was looking at. */
    record AskRequest(Optional<String> findingId, Integer targetRevision, String message)
    {
        AskRequest
        {
            checkText(message, "message");
            checkArgument(targetRevision != null, "targetRevision is required");
        }
    }

    /** A free-form message to the review agent: TURN starts one, STEER joins the running one, QUEUE runs next. */
    /**
     * @param turnId the running turn a STEER is for, as the user saw it
     */
    record MessageRequest(String message, Optional<String> delivery, String turnId) {}

    /** Keep makes the point a comment; otherwise it is dropped. */
    record TakeAsideRequest(boolean keep) {}

    /**
     * @param remember also save the reason as the user's rule for the finding's file
     */
    record ResolveFindingRequest(Long expectedVersion, Optional<String> reason, Optional<Boolean> remember)
    {
        ResolveFindingRequest
        {
            checkArgument(expectedVersion != null, "expectedVersion is required");
        }
    }

    record DraftItemRequest(
            Optional<Long> expectedVersion,
            Optional<String> expectedDraftId,
            String path,
            Optional<String> side,
            Optional<Integer> line,
            OptionalInt startLine,
            String body,
            Optional<Boolean> included,
            Optional<String> commitId,
            OptionalLong replyToCommentId,
            Optional<List<CodeLine>> codeLines) {}

    record PromoteFindingRequest(Long expectedVersion, String reviewId, String findingId)
    {
        PromoteFindingRequest
        {
            checkText(reviewId, "reviewId");
            checkText(findingId, "findingId");
            checkArgument(expectedVersion != null, "expectedVersion is required");
        }
    }

    record DraftReviewRequest(Long expectedVersion, String body, Optional<String> event)
    {
        DraftReviewRequest
        {
            checkArgument(expectedVersion != null, "expectedVersion is required");
        }
    }

    record DraftSubmitRequest(Long expectedVersion, String body, Optional<String> event, String headSha)
    {
        DraftSubmitRequest
        {
            checkArgument(expectedVersion != null, "expectedVersion is required");
        }
    }
}
