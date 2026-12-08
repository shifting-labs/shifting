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
package io.github.shiftinglabs.shifting.app.service.pr;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.app.service.hosting.HostingIntegrations;
import io.github.shiftinglabs.shifting.app.service.hosting.HostingPullRequestService;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestService.Posted;
import io.github.shiftinglabs.shifting.app.service.recent.RecentTouchRecorder;
import io.github.shiftinglabs.shifting.core.domain.HandledAction;
import io.github.shiftinglabs.shifting.core.domain.InlineReviewComment;
import io.github.shiftinglabs.shifting.core.domain.MergeResult;
import io.github.shiftinglabs.shifting.core.domain.PrReviewState;
import io.github.shiftinglabs.shifting.core.domain.PrTimelineComment;
import io.github.shiftinglabs.shifting.core.domain.PrTimelineEvent;
import io.github.shiftinglabs.shifting.core.domain.PrTimelinePayload;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.domain.PullRequestDetail;
import io.github.shiftinglabs.shifting.core.domain.RecentReason;
import io.github.shiftinglabs.shifting.core.domain.RecentTextKind;
import io.github.shiftinglabs.shifting.core.domain.StoredPrDetail;
import io.github.shiftinglabs.shifting.core.hosting.CommentTarget;
import io.github.shiftinglabs.shifting.core.hosting.MergeStrategy;
import io.github.shiftinglabs.shifting.core.hosting.Reaction;
import io.github.shiftinglabs.shifting.core.hosting.ReviewVerdict;
import io.github.shiftinglabs.shifting.core.hosting.SubmittedReview;
import io.github.shiftinglabs.shifting.core.hosting.WriteAuthorization;
import io.github.shiftinglabs.shifting.core.store.PrDetailStore;
import io.github.shiftinglabs.shifting.core.store.PrViewStateStore;
import io.github.shiftinglabs.shifting.core.store.PullRequestStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.function.Function;
import java.util.function.Supplier;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkText;
import static io.github.shiftinglabs.shifting.core.domain.Checks.normalizeNames;
import static java.util.Objects.requireNonNull;

/** Explicit hosting writes and the local bookkeeping that must not turn an accepted write into a failure. */
final class PullRequestActions
{
    private static final Logger log = LoggerFactory.getLogger(PullRequestActions.class);

    private final HostingIntegrations integrations;
    private final PullRequestStore store;
    private final PullRequestSnapshotService snapshots;
    private final PrDetailStore details;
    private final PrViewStateStore viewStateStore;
    private final RecentTouchRecorder recent;
    private final HostingPullRequestService requests;
    private final Function<PullRequestRead, PullRequestDetail> readDetail;
    private final Function<PullRequestRead, Optional<Long>> rowId;

    PullRequestActions(
            HostingIntegrations integrations,
            PullRequestStore store,
            PullRequestSnapshotService snapshots,
            PrDetailStore details,
            PrViewStateStore viewStateStore,
            RecentTouchRecorder recent,
            HostingPullRequestService requests,
            Function<PullRequestRead, PullRequestDetail> readDetail, Function<PullRequestRead, Optional<Long>> rowId)
    {
        this.integrations = requireNonNull(integrations, "integrations is null");
        this.store = requireNonNull(store, "store is null");
        this.snapshots = requireNonNull(snapshots, "snapshots is null");
        this.details = requireNonNull(details, "details is null");
        this.viewStateStore = requireNonNull(viewStateStore, "viewStateStore is null");
        this.recent = requireNonNull(recent, "recent is null");
        this.requests = requireNonNull(requests, "requests is null");
        this.readDetail = requireNonNull(readDetail, "readDetail is null");
        this.rowId = requireNonNull(rowId, "rowId is null");
    }

    boolean hasMergeQueue(PullRequestRead route, String baseRef)
    {
        checkText(baseRef, "baseRef");
        return integrations.of(route.target()).writer().hasMergeQueue(route.target(), baseRef);
    }

    Posted createReviewComment(PullRequestRead route, InlineReviewComment comment)
    {
        validateReviewComment(comment, true);
        Optional<Long> prId = rowId.apply(route);
        PullRequestDetail before = readDetail.apply(route);
        if (comment.replyToCommentId().isPresent()) {
            return new Posted(reply(route, comment.replyToCommentId().getAsLong(), comment.body(), before), OptionalLong.empty(), ImmutableList.of());
        }
        PrTimelineEvent created = integrations.of(route.target()).writer().createReviewComment(route.target(), route.number(), comment);
        PullRequestDetail detail = afterWrite(route, () -> {
            PullRequestDetail patched = patchCachedTimeline(route, prId, created);
            if (created.remoteId() != null) {
                prId.ifPresent(id -> markReviewed(id, ReviewVerdict.COMMENT, comment.commitId()));
                recordComment(route, "review-comment", created, comment.body());
            }
            return patched;
        }, before);
        return new Posted(detail, OptionalLong.empty(), created.remoteId() == null ? ImmutableList.of() : ImmutableList.of(created));
    }

    PullRequestDetail commentOnPullRequest(PullRequestRead route, String body)
    {
        checkText(body, "comment body");
        PullRequestDetail before = readDetail.apply(route);
        PrTimelineEvent created = integrations.of(route.target()).writer().comment(route.target(), route.number(), body);
        return afterWrite(route, () -> {
            PullRequestDetail detail = patchCachedTimeline(route, rowId.apply(route), created);
            if (created.remoteId() != null) {
                recordComment(route, "comment", created, body);
            }
            return detail;
        }, before);
    }

    /**
     * Runs a step after a remote write landed. Its failure must not fail the request: the caller would
     * take the write for failed and send it again. The next refresh repairs the local copy.
     *
     * <p>Writers read the detail they fall back to before writing, so a failed read sends nothing.
     */
    private <T> T afterWrite(PullRequestRead route, Supplier<T> step, T fallback)
    {
        try {
            requests.invalidateRepository(route.repository().id(), route.number());
            return step.get();
        }
        catch (RuntimeException failure) {
            log.warn("Remote write to {}#{} succeeded but its local update failed: {}", route.repository().fullPath(), route.number(), failure.toString());
            return fallback;
        }
    }

    private void afterWrite(PullRequestRead route, Runnable step)
    {
        afterWrite(route, () -> {
            step.run();
            return true;
        }, false);
    }

    boolean toggleReaction(PullRequestRead route, String target, Optional<Long> commentId, String content, Optional<Boolean> viewerHasReacted)
    {
        checkText(target, "reaction target");
        checkText(content, "reaction content");
        Reaction reaction = Reaction.parse(content).orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "unsupported reaction content"));
        CommentTarget comment = CommentTarget.parse(target).orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "unsupported reaction target"));
        switch (comment) {
            case PULL_REQUEST -> {
                if (commentId.isPresent()) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "pull request reaction must not include a comment id");
                }
            }
            case ISSUE_COMMENT, REVIEW_COMMENT -> {
                if (commentId.filter(id -> id > 0).isEmpty()) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "comment reaction requires a positive comment id");
                }
            }
            case REVIEW -> throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "unsupported reaction target");
        }

        try {
            return integrations.of(route.target()).writer().toggleReaction(route.target(), route.number(),
                    comment, commentId.orElse(null), reaction, viewerHasReacted.orElse(null));
        }
        finally {
            afterWrite(route, () -> invalidatePullRequestDetail(route));
        }
    }

    void updateTitle(PullRequestRead route, String title)
    {
        checkText(title, "pull request title");
        String normalizedTitle = title.trim();
        integrations.of(route.target()).writer().updateTitle(route.target(), route.number(), normalizedTitle);
        afterWrite(route, () -> {
            rowId.apply(route).ifPresent(prId -> {
                snapshots.patchDetail(route, prId, cached -> new StoredPrDetail(cached.raw().withTitle(normalizedTitle), cached.reviews(), cached.timeline(),
                        cached.checkRuns(), cached.unavailableSections(), cached.viewerCanWrite()));
                store.updateTitle(prId, normalizedTitle);
            });
            recent.pullRequestAction(rowId.apply(route).orElseThrow(), RecentReason.EDITED, 0);
            invalidatePullRequestDetail(route);
        });
    }

    void updateDescription(PullRequestRead route, String description)
    {
        String body = requireNonNull(description, "description is null");
        integrations.of(route.target()).writer().updateDescription(route.target(), route.number(), body);
        afterWrite(route, () -> {
            recent.pullRequestAction(rowId.apply(route).orElseThrow(), RecentReason.EDITED, 0);
            invalidatePullRequestDetail(route);
        });
    }

    void closePullRequest(PullRequestRead route)
    {
        closePullRequest(route, Optional.empty());
    }

    void closePullRequest(PullRequestRead route, Optional<WriteAuthorization> authorization)
    {
        if (authorization.isPresent()) {
            integrations.of(route.target()).writer().close(route.target(), route.number(), authorization.orElseThrow());
        }
        else {
            integrations.of(route.target()).writer().close(route.target(), route.number());
        }
        afterWrite(route, () -> {
            recent.pullRequestAction(rowId.apply(route).orElseThrow(), RecentReason.EDITED, 0);
            invalidatePullRequestCaches(route);
        });
    }

    void reopenPullRequest(PullRequestRead route)
    {
        integrations.of(route.target()).writer().reopen(route.target(), route.number());
        afterWrite(route, () -> {
            recent.pullRequestAction(rowId.apply(route).orElseThrow(), RecentReason.EDITED, 0);
            invalidatePullRequestCaches(route);
        });
    }

    void markDraft(PullRequestRead route)
    {
        try {
            integrations.of(route.target()).writer().markDraft(route.target(), route.number());
        }
        finally {
            // A lost response may still have made it a draft; refresh without repeating the write.
            afterWrite(route, () -> invalidatePullRequestDetail(route));
        }
        afterWrite(route, () -> recent.pullRequestAction(rowId.apply(route).orElseThrow(), RecentReason.EDITED, 0));
    }

    void updateBranch(PullRequestRead route, String headSha, boolean rebase)
    {
        try {
            integrations.of(route.target()).writer().updateBranch(route.target(), route.number(), headSha, rebase);
        }
        finally {
            afterWrite(route, () -> invalidatePullRequestDetail(route));
        }
        afterWrite(route, () -> recent.pullRequestAction(rowId.apply(route).orElseThrow(), RecentReason.EDITED, 0));
    }

    void markReadyForReview(PullRequestRead route)
    {
        try {
            integrations.of(route.target()).writer().markReady(route.target(), route.number());
        }
        finally {
            // A lost response may still have promoted the draft; refresh without repeating the write.
            afterWrite(route, () -> invalidatePullRequestDetail(route));
        }
        afterWrite(route, () -> recent.pullRequestAction(rowId.apply(route).orElseThrow(), RecentReason.EDITED, 0));
    }

    void updateMetadata(PullRequestRead route, Optional<List<String>> assignees, Optional<List<String>> labels)
    {
        checkArgument(assignees.isPresent() || labels.isPresent(), "assignees or labels must be provided");
        integrations.of(route.target()).writer().updateMetadata(
                route.target(), route.number(),
                assignees.map(values -> normalizeNames(values, "assignees")),
                labels.map(values -> normalizeNames(values, "labels")));
        afterWrite(route, () -> {
            recent.pullRequestAction(rowId.apply(route).orElseThrow(), RecentReason.EDITED, 0);
            invalidatePullRequestDetail(route);
        });
    }

    void updateReviewerRequest(PullRequestRead route, String login, boolean requested)
    {
        checkText(login, "reviewer login");
        integrations.of(route.target()).writer().updateReviewer(route.target(), route.number(), login.trim(), requested);
        afterWrite(route, () -> {
            recent.pullRequestAction(rowId.apply(route).orElseThrow(), RecentReason.EDITED, 0);
            invalidatePullRequestDetail(route);
        });
    }

    /** Posts a reply and returns the pull request with it in its thread, from the host's answer when the thread is stored here. */
    PullRequestDetail replyToReviewComment(PullRequestRead route, long commentId, String body)
    {
        checkText(body, "reply body");
        return reply(route, commentId, body, readDetail.apply(route));
    }

    private PullRequestDetail reply(PullRequestRead route, long commentId, String body, PullRequestDetail before)
    {
        Optional<Long> prId = rowId.apply(route);
        Optional<PrTimelineComment> reply = integrations.of(route.target()).writer().replyToReviewComment(route.target(), route.number(), commentId, body);
        return afterWrite(route, () -> {
            recent.pullRequestAction(prId.orElseThrow(), RecentReason.COMMENTED, 0);
            recent.wroteOnPullRequest(prId.orElseThrow(), RecentTextKind.COMMENT, "reply:" + commentId, body);
            return reply.flatMap(posted -> patchThreadReply(route, prId, commentId, posted)).orElseGet(() -> {
                // Without the reply or its stored thread, only the host's own copy shows the reply in place.
                invalidatePullRequestCaches(route);
                return readDetail.apply(route);
            });
        }, before);
    }

    /** Adds a posted reply to the stored thread holding the comment it answers; empty when no stored thread holds it. */
    private Optional<PullRequestDetail> patchThreadReply(PullRequestRead route, Optional<Long> prId, long repliedTo, PrTimelineComment reply)
    {
        boolean[] found = new boolean[1];
        Optional<StoredPrDetail> patched = prId.flatMap(id -> snapshots.patchDetail(route, id, cached -> {
            List<PrTimelineEvent> timeline = cached.timeline().stream().map(event -> {
                List<PrTimelineComment> comments = event.payload().comments();
                if (!"review_thread".equals(event.event()) || comments.stream().noneMatch(comment -> Long.valueOf(repliedTo).equals(comment.remoteId()))) {
                    return event;
                }
                found[0] = true;
                List<PrTimelineComment> withReply = ImmutableList.<PrTimelineComment>builder()
                        .addAll(comments.stream().filter(comment -> !Objects.equals(comment.remoteId(), reply.remoteId())).toList())
                        .add(reply)
                        .build();
                return new PrTimelineEvent(event.remoteId(), event.event(), event.actor(), event.timestamp(), event.body(),
                        event.payload().toBuilder().comments(withReply).build(), event.localEventKey());
            }).collect(toImmutableList());
            return new StoredPrDetail(cached.raw(), cached.reviews(), timeline, cached.checkRuns(), cached.unavailableSections(), cached.viewerCanWrite());
        }));
        if (!found[0]) {
            return Optional.empty();
        }
        // The stored copy stays readable with the reply in place; its next refresh still asks the host.
        invalidatePullRequestDetail(route);
        return patched.map(detail -> PullRequestDetailMapper.toPullRequestDetail(prId.orElseThrow(), route.repository().fullPath(), route.number(), detail,
                detail.viewerCanWrite(), storedCiStatus(prId.orElseThrow())));
    }

    /** Edits a posted comment or review body remotely, then patches the cached copies of that body. */
    PullRequestDetail editComment(PullRequestRead route, String target, long commentId, String body)
    {
        checkText(target, "comment target");
        CommentTarget comment = CommentTarget.parse(target).orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "unsupported comment target"));
        // The keys the create paths index, so an edit replaces the written text instead of adding a copy.
        String textKey = switch (comment) {
            case ISSUE_COMMENT -> "comment:" + commentId;
            case REVIEW_COMMENT -> "review-comment:" + commentId;
            case REVIEW -> "review:" + commentId;
            case PULL_REQUEST -> throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "unsupported comment target");
        };
        if (commentId <= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "comment edit requires a positive comment id");
        }
        checkText(body, "comment body");

        PullRequestDetail before = readDetail.apply(route);
        integrations.of(route.target()).writer().editComment(route.target(), route.number(), comment, commentId, body);
        Optional<PullRequestDetail> patched = afterWrite(route, () -> {
            Optional<Long> prId = rowId.apply(route);
            return prId.flatMap(id -> snapshots.patchDetail(route, id, cached -> withEditedBody(cached, comment, commentId, body)))
                    .map(stored -> PullRequestDetailMapper.toPullRequestDetail(prId.orElseThrow(), route.repository().fullPath(), route.number(), stored, stored.viewerCanWrite(),
                            storedCiStatus(prId.orElseThrow())));
        }, Optional.empty());
        afterWrite(route, () -> {
            recent.pullRequestAction(rowId.apply(route).orElseThrow(), RecentReason.EDITED, 0);
            recent.wroteOnPullRequest(rowId.apply(route).orElseThrow(), comment == CommentTarget.REVIEW ? RecentTextKind.REVIEW_BODY : RecentTextKind.COMMENT, textKey, body);
        });
        return patched.orElse(before);
    }

    /** Remote ids are unique only within one resource type, so each target patches only its own kind of copy. */
    private static StoredPrDetail withEditedBody(StoredPrDetail cached, CommentTarget target, Long commentId, String body)
    {
        List<PrReviewState> reviews = cached.reviews().stream()
                .map(review -> target == CommentTarget.REVIEW && commentId.equals(review.remoteId()) ? withBody(review, body) : review)
                .collect(toImmutableList());
        List<PrTimelineEvent> timeline = cached.timeline().stream()
                .map(event -> switch (target) {
                    case ISSUE_COMMENT -> "commented".equals(event.event()) && commentId.equals(event.remoteId()) ? withBody(event, body) : event;
                    case REVIEW -> "reviewed".equals(event.event()) && commentId.equals(event.remoteId()) ? withBody(event, body) : event;
                    case REVIEW_COMMENT -> "review_thread".equals(event.event()) ? withThreadCommentBody(event, commentId, body) : event;
                    case PULL_REQUEST -> throw new IllegalStateException("unsupported comment target: " + target);
                })
                .collect(toImmutableList());
        return new StoredPrDetail(cached.raw(), reviews, timeline, cached.checkRuns(), cached.unavailableSections(), cached.viewerCanWrite());
    }

    private static PrReviewState withBody(PrReviewState review, String body)
    {
        return new PrReviewState(
                review.remoteId(), review.login(), review.avatarUrl(), review.bot(), review.state(), review.submittedAt(), body, review.htmlUrl(), review.commitId());
    }

    private static PrTimelineEvent withBody(PrTimelineEvent event, String body)
    {
        return new PrTimelineEvent(event.remoteId(), event.event(), event.actor(), event.timestamp(), body, event.payload(), event.localEventKey());
    }

    private static PrTimelineEvent withThreadCommentBody(PrTimelineEvent thread, Long commentId, String body)
    {
        List<PrTimelineComment> comments = thread.payload().comments().stream()
                .map(comment -> commentId.equals(comment.remoteId())
                        ? new PrTimelineComment(
                                comment.remoteId(), comment.actor(), comment.actorAvatarUrl(), comment.actorBot(), comment.timestamp(),
                                body, comment.htmlUrl(), comment.reviewId(), comment.inReplyToId(), comment.reactions())
                        : comment)
                .collect(toImmutableList());
        return new PrTimelineEvent(
                thread.remoteId(),
                thread.event(),
                thread.actor(),
                thread.timestamp(),
                thread.body(),
                PrTimelinePayload.builder(thread.payload()).comments(comments).build(),
                thread.localEventKey());
    }

    void setReviewThreadResolved(PullRequestRead route, long rootCommentId, boolean resolved)
    {
        integrations.of(route.target()).writer().resolveThread(route.target(), route.number(), rootCommentId, resolved);
        afterWrite(route, () -> invalidatePullRequestDetail(route));
    }

    /**
     * Submits a review, with any inline comments, for the given pull request and
     * records a local reviewed state.
     */
    Posted submitReview(PullRequestRead route, long prId, String event, String body, List<InlineReviewComment> comments, String commitId)
    {
        return submitReview(route, prId, event, body, comments, commitId, Optional.empty());
    }

    Posted submitReview(PullRequestRead route, long prId, String event, String body, List<InlineReviewComment> comments, String commitId,
            Optional<WriteAuthorization> authorization)
    {
        checkText(commitId, "review commit");
        checkText(event, "review event");
        ReviewVerdict verdict = ReviewVerdict.parse(event).orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "unsupported review event"));
        List<InlineReviewComment> reviewComments = ImmutableList.copyOf(comments);
        reviewComments.forEach(comment -> validateReviewComment(comment, false));
        // GitHub anchors a whole review at one commit and resolves every comment's path and line
        // against it, so a mixed batch would land on the wrong lines — or, for a file that commit
        // does not have yet, be rejected outright. Callers split such a batch into one review each.
        if (reviewComments.stream().map(InlineReviewComment::commitId).filter(commit -> commit != null && !commit.isBlank()).distinct().count() > 1) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "one review carries comments written on one commit");
        }
        if (reviewComments.stream().filter(comment -> comment.replyToCommentId().isEmpty())
                .anyMatch(comment -> !commitId.equals(comment.commitId()))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "review comments must match the review commit");
        }
        String reviewBody = body.trim();
        if (verdict != ReviewVerdict.APPROVE && reviewBody.isBlank() && reviewComments.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "review body or inline comment must not be blank");
        }

        PullRequestDetail before = readDetail.apply(route);
        SubmittedReview submitted = authorization.map(value -> integrations.of(route.target()).writer().approve(route.target(), route.number(), commitId, value))
                .orElseGet(() -> integrations.of(route.target()).writer().submitReview(route.target(), route.number(), verdict, reviewBody, reviewComments, commitId));
        Optional<PrReviewState> created = submitted.review();
        List<PrTimelineEvent> events = submitted.events();
        PullRequestDetail detail = afterWrite(route, () -> {
            PullRequestDetail patched = patchCachedReview(route, prId, created, events);
            if (created.isEmpty() && events.stream().allMatch(item -> item.remoteId() == null)) {
                return patched;
            }
            markReviewed(prId, verdict, commitId);
            recordReview(route, verdict, reviewBody, created.orElse(null));
            reviewComments.forEach(inline -> recent.wroteOnPullRequest(
                    rowId.apply(route).orElseThrow(),
                    RecentTextKind.COMMENT,
                    "review-comment:" + created.map(PrReviewState::remoteId).map(Object::toString).orElse("latest") + ":" + inline.path() + ":" + inline.line(),
                    inline.body()));
            return patched;
        }, before);
        OptionalLong reviewId = created.map(PrReviewState::remoteId).map(OptionalLong::of).orElse(OptionalLong.empty());
        return new Posted(detail, reviewId, events.stream().filter(item -> "review_thread".equals(item.event())).collect(toImmutableList()));
    }

    /**
     * Splices a submitted review, and any inline comments it carried, into the
     * cached detail. Approving cannot change the diff or the checks, so nothing
     * else is invalidated and the poll picks up whatever else moved.
     */
    private PullRequestDetail patchCachedReview(PullRequestRead route, long prId, Optional<PrReviewState> created, List<PrTimelineEvent> events)
    {
        requireNonNull(created, "created is null");
        if (events.stream().anyMatch(event -> event.remoteId() == null)) {
            invalidatePullRequestCaches(route);
            return readDetail.apply(route);
        }
        Optional<StoredPrDetail> patched = snapshots.patchDetail(route, prId, cached -> {
            List<PrReviewState> reviews = new ArrayList<>(cached.reviews());
            created.ifPresent(value -> {
                reviews.removeIf(review -> Objects.equals(review.remoteId(), value.remoteId())
                        && (value.remoteId() != null || review.login().equalsIgnoreCase(value.login())));
                reviews.add(value);
            });
            List<PrTimelineEvent> timeline = new ArrayList<>(cached.timeline());
            created.filter(review -> review.remoteId() != null && review.submittedAt() != null).ifPresent(review -> {
                PrTimelineEvent reviewed = reviewedTimelineEvent(review, cached.viewerCanWrite());
                timeline.removeIf(event -> Objects.equals(event.remoteId(), reviewed.remoteId()) && reviewed.event().equals(event.event()));
                timeline.add(reviewed);
            });
            for (PrTimelineEvent thread : events) {
                timeline.removeIf(event -> Objects.equals(event.remoteId(), thread.remoteId())
                        && thread.event().equals(event.event()));
                timeline.add(thread);
            }
            return new StoredPrDetail(cached.raw(), reviews, timeline, cached.checkRuns(), cached.unavailableSections(), cached.viewerCanWrite());
        });
        return patched
                .map(detail -> PullRequestDetailMapper.toPullRequestDetail(prId, route.repository().fullPath(), route.number(), detail, detail.viewerCanWrite(),
                        storedCiStatus(prId)))
                .orElseGet(() -> readDetail.apply(route));
    }

    private Optional<PullRequestDetail.CiStatus> storedCiStatus(long prId)
    {
        return store.findById(prId).map(PullRequest::ciStatus);
    }

    private static PrTimelineEvent reviewedTimelineEvent(PrReviewState review, boolean viewerCanWrite)
    {
        return new PrTimelineEvent(
                review.remoteId(),
                "reviewed",
                review.login(),
                review.submittedAt(),
                review.body(),
                PrTimelinePayload.builder()
                        .actorAvatarUrl(review.avatarUrl())
                        .actorBot(review.bot())
                        .authorCanPush(viewerCanWrite)
                        .state(review.state())
                        .htmlUrl(review.htmlUrl())
                        .build(),
                Optional.empty());
    }

    private void markReviewed(long prId, ReviewVerdict verdict, String commitId)
    {
        HandledAction action = switch (verdict) {
            case APPROVE -> HandledAction.APPROVED;
            case REQUEST_CHANGES -> HandledAction.CHANGES_REQUESTED;
            case COMMENT -> HandledAction.COMMENTED;
        };
        viewStateStore.markReviewed(prId, action, commitId, Instant.now());
    }

    private void recordComment(PullRequestRead route, String kind, PrTimelineEvent created, String body)
    {
        recent.pullRequestAction(rowId.apply(route).orElseThrow(), RecentReason.COMMENTED, 0);
        recent.wroteOnPullRequest(rowId.apply(route).orElseThrow(), RecentTextKind.COMMENT, textKey(kind, created), body);
    }

    private void recordReview(PullRequestRead route, ReviewVerdict verdict, String body, PrReviewState created)
    {
        RecentReason reason = switch (verdict) {
            case APPROVE -> RecentReason.APPROVED;
            case REQUEST_CHANGES -> RecentReason.CHANGES_REQUESTED;
            case COMMENT -> RecentReason.COMMENTED;
        };
        recent.pullRequestAction(rowId.apply(route).orElseThrow(), reason, 0);
        recent.wroteOnPullRequest(rowId.apply(route).orElseThrow(), RecentTextKind.REVIEW_BODY,
                "review:" + Objects.toString(created == null ? null : created.remoteId(), "latest"), body);
    }

    /** Stable id for one written body, so re-posting cannot pile up duplicates. */
    private static String textKey(String kind, PrTimelineEvent created)
    {
        Long remoteId = created == null ? null : created.remoteId();
        return kind + ":" + (remoteId != null ? remoteId : Objects.toString(created == null ? null : created.timestamp(), "local"));
    }

    private static void validateReviewComment(InlineReviewComment comment, boolean requireCommit)
    {
        if (comment == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "review comment must not be null");
        }
        checkText(comment.body(), "review comment body");
        if (comment.replyToCommentId().isPresent()) {
            if (comment.replyToCommentId().getAsLong() <= 0) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "reply requires a positive comment id");
            }
            return;
        }
        checkText(comment.path(), "review comment path");
        checkText(comment.side(), "review comment side");
        String side = comment.side().toUpperCase(Locale.ROOT);
        if (!ImmutableSet.of("LEFT", "RIGHT").contains(side)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "review comment side must be LEFT or RIGHT");
        }
        if (comment.line() < 1 || comment.startLine() != null && (comment.startLine() < 1 || comment.startLine() > comment.line())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "invalid review comment line range");
        }
        if (comment.startLine() != null && !side.equalsIgnoreCase(comment.startSide())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "review comment range must stay on one side");
        }
        if (requireCommit) {
            checkText(comment.commitId(), "review comment commit");
        }
    }

    MergeResult mergePullRequest(PullRequestRead route, long prId, String strategy, String headSha)
    {
        return mergePullRequest(route, prId, strategy, headSha, Optional.empty());
    }

    MergeResult mergePullRequest(PullRequestRead route, long prId, String strategy, String headSha, Optional<WriteAuthorization> authorization)
    {
        checkText(headSha, "pull request head commit");
        MergeStrategy method = MergeStrategy.parse(strategy).orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "unsupported merge strategy"));
        if (rowId.apply(route).filter(id -> id == prId).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Pull request identity does not match; reopen it before merging");
        }
        MergeResult result;
        try {
            result = authorization.map(value -> integrations.of(route.target()).writer().merge(route.target(), route.number(), method, headSha, value))
                    .orElseGet(() -> integrations.of(route.target()).writer().merge(route.target(), route.number(), method, headSha));
        }
        finally {
            afterWrite(route, () -> invalidatePullRequestDetail(route));
        }
        afterWrite(route, () -> {
            if (result.merged()) {
                store.setMonitored(prId, false);
                viewStateStore.markReviewed(prId, HandledAction.MERGED, headSha, Instant.now());
                recent.pullRequestAction(prId, RecentReason.MERGED, 0);
            }
        });
        return result;
    }

    void removeFromMergeQueue(PullRequestRead route, boolean autoMerge)
    {
        try {
            integrations.of(route.target()).writer().removeFromMergeQueue(route.target(), route.number(), autoMerge);
        }
        finally {
            afterWrite(route, () -> invalidatePullRequestDetail(route));
        }
        afterWrite(route, () -> recent.pullRequestAction(rowId.apply(route).orElseThrow(), RecentReason.EDITED, 0));
    }

    private void invalidatePullRequestDetail(PullRequestRead route)
    {
        // Keep locally patched data readable while requiring the next refresh to revalidate it.
        route.withSnapshot(() -> {
            rowId.apply(route).ifPresent(prId -> details.updateEtag(prId, Optional.empty()));
            return null;
        });
    }

    private void invalidatePullRequestCaches(PullRequestRead route)
    {
        route.withSnapshot(() -> {
            rowId.apply(route).ifPresent(snapshots::clearRemote);
            return null;
        });
    }

    private PullRequestDetail patchCachedTimeline(PullRequestRead route, Optional<Long> prId, PrTimelineEvent created)
    {
        requireNonNull(created, "created is null");
        if (created.remoteId() == null) {
            // A command-only comment changes remote state without creating a note.
            invalidatePullRequestCaches(route);
            return readDetail.apply(route);
        }
        Optional<StoredPrDetail> patched = prId.flatMap(id -> snapshots.patchDetail(route, id, cached -> {
            List<PrTimelineEvent> timeline = new ArrayList<>(cached.timeline());
            timeline.removeIf(event -> created.remoteId().equals(event.remoteId())
                    && created.event().equals(event.event()));
            timeline.add(created);
            return new StoredPrDetail(cached.raw(), cached.reviews(), timeline, cached.checkRuns(), cached.unavailableSections(), cached.viewerCanWrite());
        }));
        return patched
                .map(detail -> PullRequestDetailMapper.toPullRequestDetail(prId.orElseThrow(), route.repository().fullPath(), route.number(), detail, detail.viewerCanWrite(),
                        storedCiStatus(prId.orElseThrow())))
                .orElseGet(() -> readDetail.apply(route));
    }
}
