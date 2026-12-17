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
package io.github.shiftinglabs.shifting.app.review;

import com.google.common.base.Suppliers;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSet;
import com.google.common.util.concurrent.Striped;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestRead;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestService;
import io.github.shiftinglabs.shifting.core.domain.InlineReviewComment;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.domain.PullRequestDetail;
import io.github.shiftinglabs.shifting.core.hosting.WriteAuthorization;
import io.github.shiftinglabs.shifting.core.review.AgentReview;
import io.github.shiftinglabs.shifting.core.review.AgentReviewStore;
import io.github.shiftinglabs.shifting.core.review.ReviewAnchor;
import io.github.shiftinglabs.shifting.core.review.ReviewCandidateValidation;
import io.github.shiftinglabs.shifting.core.review.ReviewConflictException;
import io.github.shiftinglabs.shifting.core.review.ReviewDraft;
import io.github.shiftinglabs.shifting.core.review.ReviewDraftItem;
import io.github.shiftinglabs.shifting.core.review.ReviewDraftStore;
import io.github.shiftinglabs.shifting.core.review.ReviewFinding;
import io.github.shiftinglabs.shifting.core.review.ReviewInvalidRequestException;
import io.github.shiftinglabs.shifting.core.review.ReviewNotFoundException;
import io.github.shiftinglabs.shifting.core.review.ReviewPublication;
import io.github.shiftinglabs.shifting.core.review.ReviewRun;
import io.github.shiftinglabs.shifting.core.review.ReviewStep;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.Lock;
import java.util.function.Supplier;
import java.util.stream.Stream;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static io.github.shiftinglabs.shifting.app.utils.Locks.withLock;
import static java.util.Objects.requireNonNull;

/**
 * The user's local pending review for one pull request, and the only path from it to the remote.
 *
 * <p>Nothing here publishes by itself: every send is one explicit user action that revalidates the
 * pull request and the exact saved item payload before Shifting's hosting
 * write path is called.
 */
@Service
public class ReviewPublicationService
{
    private static final Logger log = LoggerFactory.getLogger(ReviewPublicationService.class);
    private static final List<String> EVENTS = ImmutableList.of("COMMENT", "APPROVE", "REQUEST_CHANGES");
    private static final int MAX_BODY = 60_000;
    // The server answers these before acting on a write, as do the checks before one; the work-item publish uses the same set.
    private static final Set<Integer> REFUSED = ImmutableSet.of(400, 401, 403, 404, 422, 429);
    private static final String UNCONFIRMED_COMMENT = "This comment may have been posted. Open Submit review to check delivery.";

    private final ReviewDraftStore drafts;
    private final AgentReviewStore reviews;
    private final PullRequestService pullRequests;
    private final Clock clock;
    private final Striped<Lock> locks = Striped.lock(32);
    // Attempts a send in this process still owns. A RESERVED item or review text outside it lost its
    // sender to a restart or a failed save, so nobody knows whether it landed: it reads as UNCERTAIN.
    private final Set<String> inFlight = ConcurrentHashMap.newKeySet();

    public ReviewPublicationService(ReviewDraftStore drafts, AgentReviewStore reviews, PullRequestService pullRequests, Clock clock)
    {
        this.drafts = requireNonNull(drafts, "drafts is null");
        this.reviews = requireNonNull(reviews, "reviews is null");
        this.pullRequests = requireNonNull(pullRequests, "pullRequests is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    public ReviewDraft draft(PullRequestRead route)
    {
        return draft(route, false);
    }

    /** Prepares eligible agent findings while opening a preview, before the user confirms what to submit. */
    public ReviewDraft previewDraft(PullRequestRead route)
    {
        return draft(route, true);
    }

    private ReviewDraft draft(PullRequestRead route, boolean offerFindings)
    {
        return withLock(locks.get(draftId(route)), () -> {
            Optional<ReviewDraft> saved = drafts.find(route.repository().id(), route.number());
            ReviewDraft stored = saved.map(this::effective)
                    .orElseGet(() -> ReviewDraft.empty(draftId(route), route.repository().fullPath(), route.number(), now()));
            Supplier<Optional<String>> head = Suppliers.memoize(() -> pullRequests.findHeadSha(route));
            ReviewDraft draft = !offerFindings ? stored : pullRequests.findStored(route).filter(request -> "open".equalsIgnoreCase(request.state()))
                    .flatMap(request -> reviews.findCompletedPullRequestReview(request.id()))
                    .filter(review -> review.repo().equalsIgnoreCase(route.repository().fullPath()) && review.number().orElse(0) == route.number())
                    .map(review -> offerFindings(stored, review, reviews.listFindings(review.id()), () -> review.latestCompletedRunId().flatMap(reviews::findRun), head))
                    .orElse(stored);
            if (draft.items().stream().noneMatch(item -> item.commitId().isEmpty() && item.publication().isEmpty())) {
                return draft == stored ? draft : savePreparedDraft(draft, saved.isPresent());
            }
            List<ReviewDraftItem> items = draft.items().stream().map(item -> {
                if (item.replyToCommentId().isPresent() || item.commitId().isPresent() || item.publication().isPresent()) {
                    return item;
                }
                Optional<String> commit = item.source() == ReviewDraftItem.Source.MANUAL ? head.get()
                        : item.findingId().flatMap(reviews::findFinding)
                                .filter(finding -> item.findingRevision().equals(OptionalInt.of(finding.revision())))
                                .map(ReviewFinding::validatedHeadSha);
                return commit.map(item::withCommitId).orElse(item);
            }).collect(toImmutableList());
            return items.equals(stored.items()) ? stored : savePreparedDraft(draft.withItems(items, now()), saved.isPresent());
        });
    }

    Optional<ReviewDraft> draftForReview(long repositoryId, AgentReview review, List<ReviewRun> runs, List<ReviewFinding> findings, Optional<PullRequest> request)
    {
        int number = review.number().orElseThrow();
        String id = repositoryId + "#" + number;
        return withLock(locks.get(id), () -> {
            Optional<ReviewDraft> saved = drafts.find(repositoryId, number).map(this::effective);
            if (request.filter(pull -> "open".equalsIgnoreCase(pull.state())
                    && (review.pullRequestId().isEmpty() || review.pullRequestId().getAsLong() == pull.id())).isEmpty()) {
                return saved;
            }
            ReviewDraft draft = saved.orElseGet(() -> ReviewDraft.empty(id, review.repo(), number, now()));
            ReviewDraft prepared = offerFindings(draft, review, findings,
                    () -> request.flatMap(pull -> reviews.findCompletedPullRequestReview(pull.id()))
                            .filter(current -> current.id().equals(review.id()) && current.observedHeadSha().equals(review.observedHeadSha()))
                            .flatMap(current -> runs.stream().filter(run -> current.latestCompletedRunId().filter(run.id()::equals).isPresent()).findFirst()),
                    () -> pullRequests.findWorkspacePullRequestDetail(review.workspaceId(), review.repo(), number).map(PullRequestDetail::headSha));
            return prepared == draft ? saved : Optional.of(savePreparedDraft(prepared, saved.isPresent()));
        });
    }

    private ReviewDraft offerFindings(ReviewDraft draft, AgentReview review, List<ReviewFinding> findings,
            Supplier<Optional<ReviewRun>> latest, Supplier<Optional<String>> currentHead)
    {
        if (review.state() != AgentReview.State.OPEN || review.sourceTaskId().isPresent() || review.latestCompletedRunId().isEmpty()) {
            return draft;
        }
        Set<String> offered = ImmutableSet.<String>builder().addAll(draft.offeredFindingIds())
                .addAll(draft.items().stream().flatMap(item -> item.findingId().stream()).iterator()).build();
        List<ReviewFinding> candidates = findings.stream()
                .filter(finding -> finding.state() == ReviewFinding.State.OPEN && finding.origin() == ReviewFinding.Origin.AUTOMATIC && !finding.outdated()
                        && finding.anchor().isPresent() && !offered.contains(finding.id())
                        && review.observedHeadSha().filter(finding.validatedHeadSha()::equals).isPresent())
                .collect(toImmutableList());
        if (candidates.isEmpty()) {
            return draft;
        }
        Optional<ReviewRun> accepted = latest.get().filter(run -> run.state() == ReviewRun.State.ACCEPTED && !run.explanationOnly()
                && run.worktreeTreeSha().isEmpty() && review.observedHeadSha().filter(run.headSha()::equals).isPresent()
                && run.coverage().filter(coverage -> coverage.complete() && coverage.omissions().isEmpty()).isPresent()
                && currentHead.get().filter(head -> !head.equals(run.headSha())).isEmpty());
        if (accepted.isEmpty()) {
            return draft;
        }
        ReviewRun run = accepted.orElseThrow();
        List<String> selectedIds = run.currentStep().flatMap(ReviewStep::validation).map(validation -> validation.selectedFindingIds()).orElse(ImmutableList.of());
        List<ReviewDraftItem> additions = candidates.stream()
                .filter(finding -> selectedIds.contains(finding.id()) && supportsRevision(run, finding))
                .filter(finding -> !finding.body().isBlank() && finding.body().strip().length() <= MAX_BODY)
                .map(finding -> findingItem(finding, finding.body().strip())).collect(toImmutableList());
        if (additions.isEmpty()) {
            return draft;
        }
        return draft.withItems(ImmutableList.<ReviewDraftItem>builder().addAll(draft.items()).addAll(additions).build(), now())
                .withOfferedFindings(ImmutableList.<String>builder().addAll(draft.offeredFindingIds())
                        .addAll(additions.stream().flatMap(item -> item.findingId().stream()).iterator()).build(), now());
    }

    private ReviewDraft savePreparedDraft(ReviewDraft draft, boolean alreadySaved)
    {
        if (!alreadySaved) {
            // An earlier empty preview also held version zero. Advancing it makes that preview stale before it can submit unseen comments.
            ReviewDraft blank = drafts.save(ReviewDraft.empty(draft.id(), draft.repo(), draft.number(), now()));
            return drafts.save(draft.withVersion(blank.version()));
        }
        return drafts.save(draft);
    }

    private static ReviewDraftItem findingItem(ReviewFinding finding, String text)
    {
        ReviewAnchor anchor = finding.anchor().orElseThrow();
        return new ReviewDraftItem(
                UUID.randomUUID().toString(),
                ReviewDraftItem.Source.AGENT_FINDING,
                Optional.of(finding.id()),
                OptionalInt.of(finding.revision()),
                anchor.path(),
                anchor.side(),
                anchor.endLine(),
                anchor.startLine() == anchor.endLine() ? OptionalInt.empty() : OptionalInt.of(anchor.startLine()),
                text,
                true,
                Optional.empty(),
                Optional.of(finding.validatedHeadSha()), OptionalLong.empty());
    }

    /** Adds a manual inline comment to the draft. */
    public ReviewDraft addManual(PullRequestRead route, long expectedVersion, ReviewDraftItem item)
    {
        return addManual(route, expectedVersion, item, Optional.empty());
    }

    public ReviewDraft addManual(PullRequestRead route, long expectedVersion, ReviewDraftItem item, Optional<String> expectedDraftId)
    {
        requireNonNull(item, "item is null");
        if (item.source() != ReviewDraftItem.Source.MANUAL) {
            throw new ReviewInvalidRequestException("A manual comment cannot claim a finding source");
        }
        return withLock(locks.get(draftId(route)), () -> {
            ReviewDraft draft = expect(route, expectedVersion);
            if (expectedDraftId.isPresent() && !draft.id().equals(expectedDraftId.orElseThrow())) {
                throw new ReviewConflictException("The pending review belongs to a different repository");
            }
            ReviewDraftItem manual = new ReviewDraftItem(
                    UUID.randomUUID().toString(),
                    ReviewDraftItem.Source.MANUAL,
                    Optional.empty(),
                    OptionalInt.empty(),
                    item.path(),
                    item.side(),
                    item.line(),
                    item.startLine(),
                    body(item.body()),
                    true,
                    Optional.empty(),
                    item.replyToCommentId().isPresent() ? Optional.empty() : item.commitId().or(() -> pullRequests.findHeadSha(route)),
                    item.replyToCommentId(),
                    item.codeLines());
            return drafts.save(draft.withItems(append(draft.items(), manual), now()));
        });
    }

    /**
     * Snapshots a finding into the draft as an editable outgoing comment. The finding keeps its own
     * identity and body; editing either side never changes the other. Confirmed publication resolves
     * the source finding locally.
     */
    public ReviewDraft addFinding(PullRequestRead route, long expectedVersion, String reviewId, String findingId)
    {
        return withLock(locks.get(draftId(route)), () -> {
            ReviewDraft draft = expect(route, expectedVersion);
            ReviewFinding finding = requireFinding(reviewId, findingId);
            if (publishedFindings(draft).contains(findingId)) {
                throw new ReviewConflictException("This finding was already posted to the remote");
            }
            requirePromotable(finding);
            requireAcceptedReview(route, finding);
            String text = body(finding.body().strip());
            if (finding.anchor().isEmpty()) {
                // A finding about the whole pull request has no line to comment on, so it joins the review's own text, which the user edits before submitting.
                if (draft.body().contains(body(finding.body()))) {
                    throw new ReviewConflictException("This finding is already in your review");
                }
                requireReviewEditable(draft);
                List<String> pending = draft.summaryFindingIds().contains(findingId)
                        ? draft.summaryFindingIds()
                        : append(draft.summaryFindingIds(), findingId);
                return drafts.save(draft.withReview(draft.body().isBlank() ? text : draft.body().stripTrailing() + "\n\n" + text, draft.event(), now())
                        .withSummaryFindings(pending, draft.postedSummaryFindingIds(), now()));
            }
            if (draft.items().stream().anyMatch(existing -> existing.findingId().equals(Optional.of(findingId)) && !existing.published())) {
                throw new ReviewConflictException("This finding is already in your review");
            }
            return drafts.save(draft.withItems(append(draft.items(), findingItem(finding, text)), now()));
        });
    }

    public ReviewDraft editItem(PullRequestRead route, long expectedVersion, String itemId, String body, boolean included)
    {
        return withLock(locks.get(draftId(route)), () -> {
            ReviewDraft draft = expect(route, expectedVersion);
            ReviewDraftItem item = requireItem(draft, itemId);
            if (item.publication().filter(value -> value.state() == ReviewPublication.State.RESERVED).isPresent()) {
                throw new ReviewConflictException("This comment is being sent; wait for the result before changing it");
            }
            if (item.published()) {
                throw new ReviewConflictException("This comment was already posted to the remote");
            }
            requireKnownOutcome(item);
            ReviewDraftItem edited = item.withBody(body(body)).withIncluded(included);
            return drafts.save(draft.withItems(replace(draft.items(), edited), now()));
        });
    }

    public ReviewDraft removeItem(PullRequestRead route, long expectedVersion, String itemId)
    {
        return withLock(locks.get(draftId(route)), () -> {
            ReviewDraft draft = expect(route, expectedVersion);
            ReviewDraftItem item = requireItem(draft, itemId);
            if (item.publication().filter(value -> value.state() == ReviewPublication.State.RESERVED).isPresent()) {
                throw new ReviewConflictException("This comment is being sent; wait for the result before changing it");
            }
            if (item.published()) {
                throw new ReviewConflictException("A posted comment cannot be removed from here; remote changes need a separate action on the remote");
            }
            requireKnownOutcome(item);
            List<ReviewDraftItem> remaining = draft.items().stream().filter(candidate -> !candidate.id().equals(itemId)).collect(toImmutableList());
            List<String> offered = item.findingId().filter(id -> !draft.offeredFindingIds().contains(id))
                    .map(id -> append(draft.offeredFindingIds(), id)).orElse(draft.offeredFindingIds());
            return drafts.save(draft.withItems(remaining, now()).withOfferedFindings(offered, now()));
        });
    }

    /** Only the review sheet asks for this read. Ordinary draft reads stay local, including while a send is running. */
    public DeliveryCheck checkDelivery(PullRequestRead route, long expectedVersion, String expectedDraftId, boolean restoreMissing, Optional<String> moveToHead)
    {
        Lock lock = locks.get(draftId(route));
        ReviewDraft draft = withLock(lock, () -> expect(route, expectedVersion));
        if (!draft.id().equals(expectedDraftId)) {
            throw new ReviewConflictException("The pending review belongs to a different repository");
        }
        List<ReviewDraftItem> uncertain = draft.items().stream().filter(ReviewDelivery::uncertain).collect(toImmutableList());
        if (draft.reviewPublication().isEmpty() && uncertain.isEmpty()) {
            return new DeliveryCheck(draft, false, Optional.empty());
        }
        if (Stream.concat(draft.reviewPublication().stream(), draft.items().stream().flatMap(item -> item.publication().stream()))
                .anyMatch(value -> value.state() == ReviewPublication.State.RESERVED)) {
            throw new ReviewConflictException("Wait for the current send before checking delivery");
        }

        // A second check just before restoring catches a late success. Never hold the draft lock across GitHub requests.
        ReviewDelivery delivery = ReviewDelivery.check(draft, route.login(), pullRequests.readGitHubReviews(route), now());
        return withLock(lock, () -> {
            ReviewDraft current = expect(route, expectedVersion);
            if (!current.equals(draft)) {
                throw new ReviewConflictException("Your pending review changed while checking delivery");
            }
            List<ReviewDraftItem> missing = uncertain.stream().filter(item -> !delivery.posted().containsKey(item.id())).collect(toImmutableList());
            Optional<String> replacement = delivery.canRestore() && draft.reviewPublication().isEmpty()
                    ? ReviewDraftReanchor.replacementHead(route, pullRequests, reviews, missing) : Optional.empty();
            boolean restore = restoreMissing && delivery.canRestore() && moveToHead.equals(replacement);
            if (delivery.posted().isEmpty() && !delivery.reviewPosted() && !restore) {
                return new DeliveryCheck(draft, delivery.canRestore(), replacement);
            }
            List<ReviewDraftItem> items = draft.items().stream().map(item -> {
                if (delivery.posted().containsKey(item.id())) {
                    return item.withPublication(Optional.of(delivery.posted().get(item.id())));
                }
                if (restore && ReviewDelivery.uncertain(item)) {
                    return replacement.map(item::withCommitId).orElse(item).withPublication(Optional.empty());
                }
                return item;
            }).collect(toImmutableList());
            ReviewDraft updated = draft.withItems(items, now());
            if (delivery.reviewPosted() || restore) {
                updated = updated.withReviewPublication(Optional.empty(), now());
            }
            if (delivery.reviewPosted()) {
                updated = submitted(updated, draft.body(), draft.event());
            }
            if (!restore && missing.isEmpty() && updated.reviewPublication().isEmpty() && items.stream().noneMatch(item -> item.included() && !item.published())) {
                Optional<ReviewPublication.Send> send = Stream.concat(draft.reviewPublication().stream(), uncertain.stream().flatMap(item -> item.publication().stream()))
                        .flatMap(value -> value.send().stream()).filter(value -> value.headSha().isPresent()).findFirst();
                if (send.isPresent()) {
                    updated = updated.withSubmission(send.orElseThrow().headSha().orElseThrow(), send.orElseThrow().startedAt());
                }
            }
            return new DeliveryCheck(savePublished(draft, updated), delivery.canRestore() && !restore, restore ? Optional.empty() : replacement);
        });
    }

    public record DeliveryCheck(ReviewDraft draft, boolean canRestore, Optional<String> moveToHead) {}

    /** The user checked the remote and confirmed this uncertain comment is absent; preparing it again never sends it. */
    public ReviewDraft confirmNotPosted(PullRequestRead route, long expectedVersion, String itemId)
    {
        return withLock(locks.get(draftId(route)), () -> {
            ReviewDraft draft = expect(route, expectedVersion);
            ReviewDraftItem item = requireUncertain(draft, itemId);
            return drafts.save(draft.withItems(replace(draft.items(), item.withPublication(Optional.empty())), now()));
        });
    }

    /** The user found this uncertain comment on the remote; it counts as posted and is never sent again. */
    public ReviewDraft confirmPosted(PullRequestRead route, long expectedVersion, String itemId)
    {
        return withLock(locks.get(draftId(route)), () -> {
            ReviewDraft draft = expect(route, expectedVersion);
            ReviewDraftItem item = requireUncertain(draft, itemId);
            ReviewPublication posted = new ReviewPublication(
                    item.publication().orElseThrow().attemptId(), ReviewPublication.State.PUBLISHED, OptionalLong.empty(), OptionalLong.empty(), Optional.empty(), now());
            return savePublished(draft, draft.withItems(replace(draft.items(), item.withPublication(Optional.of(posted))), now()));
        });
    }

    /**
     * The user checked the remote for review text whose send has an unknown outcome. Found, it counts as
     * submitted, the way a successful send leaves it; missing, it waits for an explicit Submit again.
     */
    public ReviewDraft confirmReview(PullRequestRead route, long expectedVersion, boolean posted)
    {
        return withLock(locks.get(draftId(route)), () -> {
            ReviewDraft draft = expect(route, expectedVersion);
            if (draft.reviewPublication().filter(value -> value.state() == ReviewPublication.State.UNCERTAIN).isEmpty()) {
                throw new ReviewConflictException("Only a review with unconfirmed delivery can be marked as posted or not posted");
            }
            ReviewDraft confirmed = draft.withReviewPublication(Optional.empty(), now());
            return posted ? savePublished(draft, submitted(confirmed, draft.body(), draft.event())) : drafts.save(confirmed);
        });
    }

    /** Persists the review text and event the sheet holds; new drafts default to COMMENT. */
    public ReviewDraft saveReview(PullRequestRead route, long expectedVersion, String body, String event)
    {
        String chosen = requireEvent(event);
        return withLock(locks.get(draftId(route)), () -> {
            ReviewDraft draft = expect(route, expectedVersion);
            requireReviewEditable(draft);
            return drafts.save(draft.withReview(body == null ? "" : body.strip(), chosen, now()));
        });
    }

    /** Publishes exactly one previewed item, reserving it first so no other route can send it twice. */
    public Publication publishItem(PullRequestRead route, long expectedVersion, String itemId)
    {
        Reservation reservation = withLock(locks.get(draftId(route)), () -> {
            ReviewDraft draft = expect(route, expectedVersion);
            ReviewDraftItem item = requireItem(draft, itemId);
            requireSendable(ImmutableList.of(item));
            String attemptId = UUID.randomUUID().toString();
            ReviewDraftItem reservedItem = item.withPublication(Optional.of(reserved(route, attemptId, Optional.empty())));
            ReviewDraft reserved = drafts.save(draft.withItems(replace(draft.items(), reservedItem), now()));
            inFlight.add(attemptId);
            return new Reservation(reservedItem.publication().orElseThrow(), reserved, ImmutableList.of(item));
        });
        try {
            PullRequestService.Posted posted;
            try {
                posted = pullRequests.createReviewComment(route, comment(reservation.items().getFirst(), route));
            }
            catch (RuntimeException failure) {
                return releaseAfterFailure(route, reservation, failure, false);
            }
            return withLock(locks.get(draftId(route)), () -> settle(route, reservation, posted, Optional.empty()));
        }
        finally {
            inFlight.remove(reservation.attemptId());
        }
    }

    /**
     * Posts one comment now under the key its comment box sent. The comment waits in this draft under
     * that key while it is sent, so a second click, another window or a restart meets this send
     * instead of making another: one still sending or with an unknown outcome is refused until the
     * user confirms it in the review sheet, and one already posted is not sent again.
     */
    public PullRequestDetail postComment(PullRequestRead route, String itemId, ReviewDraftItem comment)
    {
        requireNonNull(itemId, "itemId is null");
        requireNonNull(comment, "comment is null");
        Optional<Reservation> reservation = withLock(locks.get(draftId(route)), () -> {
            ReviewDraft draft = stored(route);
            Optional<ReviewDraftItem> earlier = draft.items().stream().filter(item -> item.id().equals(itemId)).findFirst();
            if (earlier.filter(ReviewDraftItem::published).isPresent()) {
                return Optional.empty();
            }
            earlier.ifPresent(ReviewPublicationService::requireRepostable);
            // Confirmed not posted left the earlier send pending; the box's current text replaces it.
            ReviewDraftItem item = new ReviewDraftItem(itemId, ReviewDraftItem.Source.MANUAL, Optional.empty(), OptionalInt.empty(), comment.path(), comment.side(),
                    comment.line(), comment.startLine(), body(comment.body()), true, Optional.empty(), comment.commitId(), comment.replyToCommentId(), comment.codeLines());
            requireSendable(ImmutableList.of(item));
            String attemptId = UUID.randomUUID().toString();
            ReviewDraftItem reserved = item.withPublication(Optional.of(reserved(route, attemptId, Optional.empty())));
            ReviewDraft saved = drafts.save(draft.withItems(earlier.isPresent() ? replace(draft.items(), reserved) : append(draft.items(), reserved), now()));
            inFlight.add(attemptId);
            return Optional.of(new Reservation(reserved.publication().orElseThrow(), saved, ImmutableList.of(item)));
        });
        if (reservation.isEmpty()) {
            return pullRequests.getPullRequestDetail(route);
        }
        Reservation sending = reservation.get();
        try {
            PullRequestService.Posted posted;
            try {
                posted = pullRequests.createReviewComment(route, comment(sending.items().getFirst(), route));
            }
            catch (RuntimeException failure) {
                throw failedPost(route, sending, failure);
            }
            withLock(locks.get(draftId(route)), () -> settle(route, sending, posted, Optional.empty()));
            return posted.detail();
        }
        finally {
            inFlight.remove(sending.attemptId());
        }
    }

    /**
     * A comment posted now whose send threw. The server refused it before acting, so nothing went out: it
     * leaves the draft and its box keeps the text. Any other failure may have landed, so it stays in
     * the draft as unconfirmed until the user checks the remote.
     */
    private RuntimeException failedPost(PullRequestRead route, Reservation reservation, RuntimeException failure)
    {
        log.warn("Comment {} for {}#{} failed: {}", reservation.attemptId(), route.repository().fullPath(), route.number(), failure.toString());
        boolean refused = refused(failure);
        String itemId = reservation.items().getFirst().id();
        withLock(locks.get(draftId(route)), () -> {
            ReviewDraft draft = stored(route);
            return drafts.save(draft.withItems(draft.items().stream()
                    .filter(item -> !refused || !item.id().equals(itemId))
                    .map(item -> item.id().equals(itemId) ? item.withPublication(item.publication().map(value -> uncertain(value, now()))) : item)
                    .collect(toImmutableList()), now()));
        });
        return refused ? failure : new ResponseStatusException(HttpStatus.BAD_GATEWAY, UNCONFIRMED_COMMENT, failure);
    }

    /** Publishes the included, eligible items with the user's chosen review text and event. */
    public Publication submit(PullRequestRead route, long expectedVersion, String body, String event, String headSha)
    {
        return submit(route, expectedVersion, body, event, headSha, Optional.empty());
    }

    /** Empty approval only: any existing draft content must be sent separately by its owner. */
    public Publication approve(PullRequestRead route, long expectedVersion, String headSha, WriteAuthorization authorization)
    {
        return submit(route, expectedVersion, "", "APPROVE", headSha, Optional.of(authorization));
    }

    private Publication submit(PullRequestRead route, long expectedVersion, String body, String event, String headSha, Optional<WriteAuthorization> authorization)
    {
        if (headSha == null || headSha.isBlank()) {
            throw new ReviewInvalidRequestException("Refresh the pull request before submitting a review");
        }
        String chosen = requireEvent(event);
        String text = body == null ? "" : body.strip();
        // Before reserving, so a failed lookup leaves nothing to reconcile.
        long prId = prId(route);
        Reservation reservation = withLock(locks.get(draftId(route)), () -> {
            ReviewDraft draft = expect(route, expectedVersion);
            if (draft.reviewPublication().isPresent()
                    || draft.items().stream().anyMatch(item -> item.publication().filter(value -> value.state() != ReviewPublication.State.PUBLISHED).isPresent())) {
                throw new ReviewConflictException("An earlier send is in flight or has an unknown outcome; check it on the remote before submitting again");
            }
            if (authorization.isPresent() && (!draft.body().isBlank() || !draft.items().isEmpty())) {
                throw new ReviewConflictException("Send or settle the existing review draft before approving here");
            }
            List<ReviewDraftItem> sending = draft.items().stream().filter(item -> item.included() && !item.published()).collect(toImmutableList());
            requireSendable(sending);
            if (sending.isEmpty() && text.isEmpty() && !chosen.equals("APPROVE")) {
                throw new ReviewInvalidRequestException("Add a comment or review text before submitting");
            }
            if (chosen.equals("REQUEST_CHANGES") && text.isEmpty()
                    && sending.stream().noneMatch(item -> item.replyToCommentId().isPresent() || item.commitId().filter(headSha::equals).isPresent())) {
                throw new ReviewInvalidRequestException("Add review text to request changes when your comments are on earlier commits");
            }
            String attemptId = UUID.randomUUID().toString();
            List<ReviewDraftItem> items = new ArrayList<>(draft.items());
            Optional<ReviewPublication> publication = Optional.of(reserved(route, attemptId, Optional.of(headSha)));
            sending.forEach(item -> items.set(indexOf(items, item.id()), item.withPublication(publication)));
            // A plain COMMENT without text adds nothing to the remote beyond its comments, which carry their own reservations.
            Optional<ReviewPublication> review = text.isEmpty() && chosen.equals("COMMENT") ? Optional.empty() : publication;
            ReviewDraft reserved = drafts.save(draft.withReview(text, chosen, now()).withReviewPublication(review, now()).withItems(items, now()));
            inFlight.add(attemptId);
            return new Reservation(publication.orElseThrow(), reserved, sending);
        });
        try {
            Map<String, List<ReviewDraftItem>> groups = new LinkedHashMap<>();
            for (ReviewDraftItem item : reservation.items()) {
                if (item.replyToCommentId().isPresent()) {
                    continue;
                }
                groups.computeIfAbsent(item.commitId().orElseThrow(), ignored -> new ArrayList<>()).add(item);
            }
            // A verdict belongs to the revision the user saw, even when all inline comments refer to older commits.
            List<ReviewDraftItem> current = groups.remove(headSha);
            if (current != null || !chosen.equals("COMMENT")) {
                groups.put(headSha, current == null ? ImmutableList.of() : current);
            }
            List<List<ReviewDraftItem>> batches = new ArrayList<>(groups.values());
            if (batches.isEmpty()) {
                batches.add(ImmutableList.of());
            }
            List<ReviewDraftItem> lastBatch = new ArrayList<>(batches.getLast());
            reservation.items().stream().filter(item -> item.replyToCommentId().isPresent()).forEach(lastBatch::add);
            batches.set(batches.size() - 1, lastBatch);
            List<String> published = new ArrayList<>();
            List<String> notices = new ArrayList<>();
            ReviewDraft settled = reservation.draft();
            for (int index = 0; index < batches.size(); index++) {
                List<ReviewDraftItem> batch = batches.get(index);
                boolean last = index == batches.size() - 1;
                Reservation group = new Reservation(reservation.publication(), reservation.draft(), batch);
                PullRequestService.Posted posted;
                try {
                    posted = authorization.map(value -> pullRequests.approveReview(route, prId, headSha, value))
                            .orElseGet(() -> pullRequests.submitReview(route, prId, last ? chosen : "COMMENT", last ? text : "",
                                    batch.stream().map(item -> comment(item, route)).collect(toImmutableList()),
                                    batch.stream().filter(item -> item.replyToCommentId().isEmpty()).flatMap(item -> item.commitId().stream()).findFirst().orElse(headSha)));
                }
                catch (RuntimeException failure) {
                    // The review text rides the last batch, so a failure before it leaves the text unsent too.
                    releaseUnsent(route, reservation, batches.subList(index + 1, batches.size()).stream().flatMap(List::stream).collect(toImmutableList()), !last);
                    return releaseAfterFailure(route, group, failure, last);
                }
                Optional<String> submittedHead = last ? Optional.of(headSha) : Optional.empty();
                Publication result = withLock(locks.get(draftId(route)), () -> settle(route, group, posted, submittedHead));
                published.addAll(result.publishedItemIds());
                result.uncertainReason().ifPresent(notices::add);
                settled = result.draft();
            }
            return new Publication(settled, ImmutableList.copyOf(published), notices.isEmpty() ? Optional.empty() : Optional.of(String.join("\n", notices)));
        }
        finally {
            inFlight.remove(reservation.attemptId());
        }
    }

    private void releaseUnsent(PullRequestRead route, Reservation reservation, List<ReviewDraftItem> unsent, boolean reviewUnsent)
    {
        if (unsent.isEmpty() && !reviewUnsent) {
            return;
        }
        withLock(locks.get(draftId(route)), () -> {
            ReviewDraft draft = stored(route);
            List<ReviewDraftItem> items = new ArrayList<>(draft.items());
            for (ReviewDraftItem item : unsent) {
                int index = indexOf(items, item.id());
                if (index >= 0 && items.get(index).publication().filter(value -> value.attemptId().equals(reservation.attemptId())).isPresent()) {
                    items.set(index, items.get(index).withPublication(Optional.empty()));
                }
            }
            ReviewDraft released = draft.withItems(items, now());
            return drafts.save(reviewUnsent ? withReviewOutcome(released, reservation.attemptId(), Optional.empty()) : released);
        });
    }

    /**
     * Records what the send established. A returned remote identity is stored; a send that
     * succeeded without an unambiguous per-comment mapping stays published without one rather than
     * being sent again. When the batch carried the review text, the same save clears it and records
     * the whole-pull-request findings it carried, so no restart in between can leave either to be
     * submitted twice.
     */
    private Publication settle(PullRequestRead route, Reservation reservation, PullRequestService.Posted posted, Optional<String> submittedHead)
    {
        ReviewDraft draft = stored(route);
        List<ReviewDraftItem> items = new ArrayList<>(draft.items());
        List<String> published = new ArrayList<>();
        List<String> ambiguous = new ArrayList<>();
        for (ReviewDraftItem sent : reservation.items()) {
            int index = indexOf(items, sent.id());
            if (index < 0) {
                continue;
            }
            ReviewDraftItem item = items.get(index);
            Optional<Remote> remote = match(posted, item);
            if (remote.isEmpty()) {
                ambiguous.add(item.id());
            }
            items.set(index, item.withPublication(Optional.of(new ReviewPublication(
                    reservation.attemptId(),
                    ReviewPublication.State.PUBLISHED,
                    posted.reviewId().isPresent() ? posted.reviewId() : remote.map(Remote::reviewId).orElse(OptionalLong.empty()),
                    remote.map(Remote::commentId).map(OptionalLong::of).orElse(OptionalLong.empty()),
                    remote.flatMap(Remote::url),
                    now()))));
            published.add(item.id());
        }
        Optional<String> uncertain = ambiguous.isEmpty()
                ? Optional.empty()
                : Optional.of(
                        ambiguous.size()
                                + (ambiguous.size() == 1 ? " comment was" : " comments were")
                                + " sent, but the server's reply did not identify them; they are not sent again");
        ReviewDraft settled = draft.withItems(items, now());
        if (submittedHead.isPresent()) {
            // A review run finishing during this send is a new decision, even on the same head.
            ReviewDraft sent = reservation.draft();
            settled = withReviewOutcome(submitted(settled, sent.body(), sent.event()), reservation.attemptId(), Optional.empty())
                    .withSubmission(submittedHead.orElseThrow(), sent.updatedAt());
        }
        return new Publication(savePublished(draft, settled), ImmutableList.copyOf(published), uncertain);
    }

    private ReviewDraft savePublished(ReviewDraft previous, ReviewDraft published)
    {
        Set<String> alreadyPublished = publishedFindings(previous);
        List<ReviewFinding> resolved = publishedFindings(published).stream()
                .filter(findingId -> !alreadyPublished.contains(findingId))
                .flatMap(findingId -> reviews.findFinding(findingId).stream())
                .filter(finding -> finding.state() != ReviewFinding.State.RESOLVED)
                .map(finding -> finding.withState(ReviewFinding.State.RESOLVED, Optional.of(ReviewFinding.POSTED), now()))
                .collect(toImmutableList());
        return drafts.savePublished(published, resolved);
    }

    private static Set<String> publishedFindings(ReviewDraft draft)
    {
        return Stream.concat(draft.postedSummaryFindingIds().stream(),
                draft.items().stream().filter(ReviewDraftItem::published).flatMap(item -> item.findingId().stream())).collect(toImmutableSet());
    }

    /**
     * The draft once a review carrying {@code sent} is on the remote: the whole-pull-request findings in
     * that text count as posted, and the text and event are cleared unless they changed since.
     */
    private ReviewDraft submitted(ReviewDraft draft, String sent, String sentEvent)
    {
        List<String> carried = draft.summaryFindingIds().stream()
                .filter(findingId -> reviews.findFinding(findingId).filter(finding -> sent.contains(body(finding.body()))).isPresent())
                .collect(toImmutableList());
        ReviewDraft settled = draft.withSummaryFindings(
                draft.summaryFindingIds().stream().filter(findingId -> !carried.contains(findingId)).collect(toImmutableList()),
                ImmutableList.<String>builder().addAll(draft.postedSummaryFindingIds()).addAll(carried).build(),
                now());
        return draft.body().equals(sent) && draft.event().equals(sentEvent) ? settled.withReview("", ReviewDraft.DEFAULT_EVENT, now()) : settled;
    }

    /**
     * A send that threw. A refusal the server answers before acting sent nothing, so those items, and the
     * review text when this batch carried it, return to the pending review. Any other failure may
     * have landed: they stay uncertain rather than released, nothing may resend them, and the user
     * sees why.
     */
    private Publication releaseAfterFailure(PullRequestRead route, Reservation reservation, RuntimeException failure, boolean carriedReview)
    {
        log.warn("Review publication {} for {}#{} failed: {}", reservation.attemptId(), route.repository().fullPath(), route.number(), failure.toString());
        Optional<ReviewPublication> outcome = refused(failure) ? Optional.empty() : Optional.of(uncertain(reservation.publication(), now()));
        return withLock(locks.get(draftId(route)), () -> {
            ReviewDraft draft = stored(route);
            List<ReviewDraftItem> items = new ArrayList<>(draft.items());
            for (ReviewDraftItem sent : reservation.items()) {
                int index = indexOf(items, sent.id());
                if (index >= 0) {
                    items.set(index, items.get(index).withPublication(outcome));
                }
            }
            ReviewDraft released = draft.withItems(items, now());
            drafts.save(carriedReview ? withReviewOutcome(released, reservation.attemptId(), outcome) : released);
            throw failure;
        });
    }

    /**
     * The remote comment for one sent item, only when its file, or the thread it answers, and its text
     * identify it unambiguously among what the send returned. Lines are not compared: the server reports a
     * thread's start line inconsistently.
     */
    private static Optional<Remote> match(PullRequestService.Posted posted, ReviewDraftItem item)
    {
        List<Remote> matches = posted.threads().stream()
                .filter(thread -> item.replyToCommentId().isPresent() || item.path().equals(thread.payload().path()))
                .flatMap(thread -> thread.payload().comments().stream())
                .filter(comment -> comment.remoteId() != null && item.body().equals(comment.body()))
                .filter(comment -> posted.reviewId().isEmpty() || Objects.equals(comment.reviewId(), posted.reviewId().getAsLong()))
                .filter(comment -> item.replyToCommentId().isEmpty() || Objects.equals(comment.inReplyToId(), item.replyToCommentId().getAsLong()))
                .map(comment -> new Remote(comment.remoteId(), comment.reviewId() == null ? OptionalLong.empty() : OptionalLong.of(comment.reviewId()),
                        Optional.ofNullable(comment.htmlUrl())))
                .collect(toImmutableList());
        return matches.size() == 1 ? Optional.of(matches.getFirst()) : Optional.empty();
    }

    private static void requireSendable(List<ReviewDraftItem> items)
    {
        for (ReviewDraftItem item : items) {
            reason(item).ifPresent(reason -> {
                throw new ReviewConflictException(reason);
            });
        }
        if (items.stream().anyMatch(ReviewDraftItem::published)) {
            throw new ReviewConflictException("A comment in this review was already posted to the remote");
        }
        if (items.stream().map(ReviewDraftItem::publication).anyMatch(publication -> publication.filter(value -> value.state() == ReviewPublication.State.RESERVED).isPresent())) {
            throw new ReviewConflictException("Another send of this review is already in flight");
        }
    }

    /** Review text in a send stays exactly as sent, so confirming that send later settles what went out. */
    private static void requireReviewEditable(ReviewDraft draft)
    {
        draft.reviewPublication().ifPresent(publication -> {
            throw new ReviewConflictException(publication.state() == ReviewPublication.State.RESERVED
                    ? "Your review is being sent; wait for the result before changing it"
                    : "An earlier send of your review has an unknown outcome; check the pull request on the remote before changing it");
        });
    }

    /** The server, or a check before the write, answered without acting, so nothing went out. */
    private static boolean refused(RuntimeException failure)
    {
        return failure instanceof WriteAuthorization.Refused || failure instanceof ResponseStatusException response && REFUSED.contains(response.getStatusCode().value());
    }

    /** An earlier send under the same comment box key may go again only once nothing about it is unknown. */
    private static void requireRepostable(ReviewDraftItem item)
    {
        if (item.source() != ReviewDraftItem.Source.MANUAL) {
            throw new ReviewConflictException("This comment key belongs to another comment in your review");
        }
        item.publication().ifPresent(publication -> {
            throw new ReviewConflictException(publication.state() == ReviewPublication.State.RESERVED
                    ? "This comment is being sent; wait for the result before sending it again"
                    : UNCONFIRMED_COMMENT);
        });
    }

    private static void requireKnownOutcome(ReviewDraftItem item)
    {
        uncertainReason(item).ifPresent(reason -> {
            throw new ReviewConflictException(reason);
        });
    }

    private static Optional<String> uncertainReason(ReviewDraftItem item)
    {
        return item.publication().filter(value -> value.state() == ReviewPublication.State.UNCERTAIN)
                .map(ignored -> "An earlier send of this comment has an unknown outcome; check the pull request on the remote before sending it again");
    }

    /** A saved comment belongs to the user; its source finding no longer controls publication. */
    private static Optional<String> reason(ReviewDraftItem item)
    {
        return uncertainReason(item).or(() -> item.replyToCommentId().isEmpty() && item.commitId().isEmpty()
                ? Optional.of("The comment's original commit is unknown; reopen the review preview before submitting")
                : Optional.empty());
    }

    private static void requirePromotable(ReviewFinding finding)
    {
        if (finding.state() == ReviewFinding.State.RESOLVED) {
            throw new ReviewConflictException("You resolved this finding locally; reopen it before adding it to your review");
        }
        if (finding.state() == ReviewFinding.State.WITHDRAWN) {
            throw new ReviewConflictException("The agent withdrew this finding");
        }
    }

    /** A provider without multi-line comments receives a range anchored on its last line. */
    private InlineReviewComment comment(ReviewDraftItem item, PullRequestRead route)
    {
        OptionalInt startLine = pullRequests.capabilities(route).multiLineComments() ? item.startLine() : OptionalInt.empty();
        return new InlineReviewComment(
                item.path(),
                item.body(),
                item.line(),
                item.side(),
                startLine.isPresent() ? startLine.getAsInt() : null,
                startLine.isPresent() ? item.side() : null,
                item.commitId().orElse(null), item.replyToCommentId());
    }

    private long prId(PullRequestRead route)
    {
        return pullRequests.getPullRequestDetail(route).id();
    }

    private ReviewFinding requireFinding(String reviewId, String findingId)
    {
        return reviews.findFinding(findingId)
                .filter(finding -> finding.reviewId().equals(reviewId))
                .orElseThrow(() -> new ReviewNotFoundException("Finding not found: " + findingId));
    }

    private void requireAcceptedReview(PullRequestRead route, ReviewFinding finding)
    {
        acceptedReviewProblem(route, finding, finding.validatedHeadSha()).ifPresent(reason -> {
            throw new ReviewConflictException(reason);
        });
        boolean validated = reviews.listRuns(finding.reviewId()).stream()
                .filter(run -> !run.explanationOnly() && run.state() == ReviewRun.State.ACCEPTED && run.worktreeTreeSha().isEmpty()
                        && run.headSha().equals(finding.validatedHeadSha()))
                .anyMatch(run -> supportsFinding(run, finding));
        if (!validated) {
            throw new ReviewConflictException("This finding needs an accepted review of its source revision before adding it");
        }
    }

    private static boolean supportsFinding(ReviewRun run, ReviewFinding finding)
    {
        return (run.id().equals(finding.runId()) && (finding.origin() == ReviewFinding.Origin.DISCUSSION
                        || run.currentStep().flatMap(ReviewStep::validation).filter(report -> report.selectedFindingIds().contains(finding.id())).isPresent()))
                || supportsRevision(run, finding);
    }

    private static boolean supportsRevision(ReviewRun run, ReviewFinding finding)
    {
        return run.currentStep().flatMap(ReviewStep::validation).stream()
                .flatMap(validation -> validation.candidates().stream())
                .anyMatch(candidate -> candidate.outcome() == ReviewCandidateValidation.Outcome.SUPPORTED
                        && candidate.findingId().equals(Optional.of(finding.id())) && candidate.findingRevision().equals(Optional.of(finding.revision())));
    }

    private Optional<String> acceptedReviewProblem(PullRequestRead route, ReviewFinding finding, String commit)
    {
        Optional<AgentReview> owner = reviews.findReview(finding.reviewId())
                .filter(review -> review.repo().equalsIgnoreCase(route.repository().fullPath()) && review.number().stream().anyMatch(value -> value == route.number())
                        && pullRequests.prepareRead(review.workspaceId(), review.repo(), review.number().orElseThrow()).repository().id() == route.repository().id());
        if (owner.isEmpty()) {
            return Optional.of("This finding belongs to a different pull request");
        }
        List<ReviewRun> runs = reviews.listRuns(finding.reviewId());
        if (runs.stream().noneMatch(run -> !run.explanationOnly() && run.state() == ReviewRun.State.ACCEPTED && run.worktreeTreeSha().isEmpty() && run.headSha().equals(commit))) {
            return Optional.of("This finding needs an accepted review of its source commit before publication");
        }
        return Optional.empty();
    }

    private static ReviewDraftItem requireItem(ReviewDraft draft, String itemId)
    {
        return draft.items().stream().filter(item -> item.id().equals(itemId)).findFirst()
                .orElseThrow(() -> new ReviewNotFoundException("Draft comment not found: " + itemId));
    }

    private static ReviewDraftItem requireUncertain(ReviewDraft draft, String itemId)
    {
        ReviewDraftItem item = requireItem(draft, itemId);
        if (item.publication().filter(value -> value.state() == ReviewPublication.State.UNCERTAIN).isEmpty()) {
            throw new ReviewConflictException("Only a comment with unconfirmed delivery can be marked as posted or not posted");
        }
        return item;
    }

    private ReviewPublication reserved(PullRequestRead route, String attemptId, Optional<String> headSha)
    {
        Instant startedAt = now();
        return new ReviewPublication(attemptId, ReviewPublication.State.RESERVED, OptionalLong.empty(), OptionalLong.empty(), Optional.empty(), startedAt,
                Optional.of(new ReviewPublication.Send(route.login(), headSha, startedAt)));
    }

    private static ReviewPublication uncertain(ReviewPublication reservation, Instant at)
    {
        return new ReviewPublication(reservation.attemptId(), ReviewPublication.State.UNCERTAIN,
                OptionalLong.empty(), OptionalLong.empty(), Optional.empty(), at, reservation.send());
    }

    /** Settles the review text's send when this attempt carries it; a COMMENT without text reserved none. */
    private ReviewDraft withReviewOutcome(ReviewDraft draft, String attemptId, Optional<ReviewPublication> outcome)
    {
        return draft.reviewPublication().filter(value -> value.attemptId().equals(attemptId)).isPresent() ? draft.withReviewPublication(outcome, now()) : draft;
    }

    private static <T> List<T> append(List<T> items, T item)
    {
        return ImmutableList.<T>builder().addAll(items).add(item).build();
    }

    private static List<ReviewDraftItem> replace(List<ReviewDraftItem> items, ReviewDraftItem item)
    {
        return items.stream().map(candidate -> candidate.id().equals(item.id()) ? item : candidate).collect(toImmutableList());
    }

    private static int indexOf(List<ReviewDraftItem> items, String itemId)
    {
        for (int index = 0; index < items.size(); index++) {
            if (items.get(index).id().equals(itemId)) {
                return index;
            }
        }
        return -1;
    }

    private static String requireEvent(String event)
    {
        String normalized = requireNonNull(event, "event is null").toUpperCase(Locale.ROOT);
        if (!EVENTS.contains(normalized)) {
            throw new ReviewInvalidRequestException("Unsupported review event: " + event);
        }
        return normalized;
    }

    private static String body(String body)
    {
        String text = requireNonNull(body, "body is null").strip();
        if (text.isEmpty()) {
            throw new ReviewInvalidRequestException("Comment text must not be blank");
        }
        if (text.length() > MAX_BODY) {
            throw new ReviewInvalidRequestException("Comment text is too long");
        }
        return text;
    }

    public Optional<ReviewDraft> findDraft(long repositoryId, int number)
    {
        return withLock(locks.get(repositoryId + "#" + number), () -> drafts.find(repositoryId, number).map(this::effective));
    }

    private static String draftId(PullRequestRead route)
    {
        return route.repository().id() + "#" + route.number();
    }

    private ReviewDraft stored(PullRequestRead route)
    {
        return effective(drafts.find(route.repository().id(), route.number())
                .orElseGet(() -> ReviewDraft.empty(draftId(route), route.repository().fullPath(), route.number(), now())));
    }

    private ReviewDraft effective(ReviewDraft draft)
    {
        List<ReviewDraftItem> items = draft.items().stream().map(item -> item.withPublication(effective(item.publication(), draft.updatedAt()))).collect(toImmutableList());
        return draft.withItems(items, draft.updatedAt()).withReviewPublication(effective(draft.reviewPublication(), draft.updatedAt()), draft.updatedAt());
    }

    private Optional<ReviewPublication> effective(Optional<ReviewPublication> publication, Instant at)
    {
        return publication.map(value -> value.state() == ReviewPublication.State.RESERVED && !inFlight.contains(value.attemptId()) ? uncertain(value, at) : value);
    }

    private ReviewDraft expect(PullRequestRead route, long expectedVersion)
    {
        ReviewDraft draft = stored(route);
        if (draft.version() != expectedVersion) {
            throw new ReviewConflictException("Your pending review changed in another window; reload it");
        }
        return draft;
    }

    private Instant now()
    {
        return Instant.now(clock);
    }

    private record Reservation(ReviewPublication publication, ReviewDraft draft, List<ReviewDraftItem> items)
    {
        private String attemptId()
        {
            return publication.attemptId();
        }
    }

    private record Remote(long commentId, OptionalLong reviewId, Optional<String> url) {}

    public record Publication(ReviewDraft draft, List<String> publishedItemIds, Optional<String> uncertainReason) {}
}
