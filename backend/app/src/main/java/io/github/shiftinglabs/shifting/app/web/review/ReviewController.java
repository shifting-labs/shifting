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
import io.github.shiftinglabs.shifting.agent.core.AgentApprovalService;
import io.github.shiftinglabs.shifting.agent.core.AgentEventService;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTurn;
import io.github.shiftinglabs.shifting.agent.core.AgentTurnService;
import io.github.shiftinglabs.shifting.agent.core.QueuedInputId;
import io.github.shiftinglabs.shifting.agent.core.SendTiming;
import io.github.shiftinglabs.shifting.agent.core.SteerAgentTurnCommand;
import io.github.shiftinglabs.shifting.agent.core.TurnId;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.app.agent.runtime.AgentStartupRecovery;
import io.github.shiftinglabs.shifting.app.config.WriteVersion;
import io.github.shiftinglabs.shifting.app.memory.MemoryService;
import io.github.shiftinglabs.shifting.app.review.AgentReviewProjection;
import io.github.shiftinglabs.shifting.app.review.AgentReviewService;
import io.github.shiftinglabs.shifting.app.review.ReviewFindingService;
import io.github.shiftinglabs.shifting.app.review.ReviewPublicationService;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestRoute;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestService;
import io.github.shiftinglabs.shifting.app.web.agent.AgentHttpModels;
import io.github.shiftinglabs.shifting.app.web.agent.AgentStreamRegistry;
import io.github.shiftinglabs.shifting.app.web.agent.ResolveApprovalRequest;
import io.github.shiftinglabs.shifting.core.domain.PullRequestDetail;
import io.github.shiftinglabs.shifting.core.memory.MemorySource;
import io.github.shiftinglabs.shifting.core.review.ReviewDraftItem;
import io.github.shiftinglabs.shifting.core.review.ReviewDraftItem.CodeLine;
import io.github.shiftinglabs.shifting.core.review.ReviewFinding;
import io.github.shiftinglabs.shifting.core.review.ReviewInvalidRequestException;
import io.github.shiftinglabs.shifting.core.review.ReviewNotFoundException;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkText;
import static java.util.Objects.requireNonNull;

/**
 * The Agent review pane's routes.
 *
 * <p>Task operations resolve their review first, so a review's task can never be reached through this
 * controller by task id, and the interactive task routes stay closed to a workflow-owned task.
 */
@RestController
@RequestMapping("/api/agent-review")
public class ReviewController
{
    private static final int MAX_DRAFT_CODE_LINES = 200;
    private static final int MAX_DRAFT_CODE_TEXT = 50_000;

    private final AgentReviewService reviews;
    private final ReviewFindingService findings;
    private final ReviewPublicationService publications;
    private final PullRequestService pullRequests;
    private final AgentTurnService turns;
    private final AgentEventService events;
    private final AgentApprovalService approvals;
    private final AgentStartupRecovery startupRecovery;
    private final AgentStreamRegistry streams;
    private final MemoryService memories;
    private final WriteVersion writes;

    public ReviewController(
            AgentReviewService reviews,
            ReviewFindingService findings,
            ReviewPublicationService publications,
            PullRequestService pullRequests,
            AgentTurnService turns,
            AgentEventService events,
            AgentApprovalService approvals,
            AgentStartupRecovery startupRecovery,
            AgentStreamRegistry streams,
            MemoryService memories,
            WriteVersion writes)
    {
        this.reviews = requireNonNull(reviews, "reviews is null");
        this.findings = requireNonNull(findings, "findings is null");
        this.publications = requireNonNull(publications, "publications is null");
        this.pullRequests = requireNonNull(pullRequests, "pullRequests is null");
        this.turns = requireNonNull(turns, "turns is null");
        this.events = requireNonNull(events, "events is null");
        this.approvals = requireNonNull(approvals, "approvals is null");
        this.startupRecovery = requireNonNull(startupRecovery, "startupRecovery is null");
        this.streams = requireNonNull(streams, "streams is null");
        this.memories = requireNonNull(memories, "memories is null");
        this.writes = requireNonNull(writes, "writes is null");
    }

    @GetMapping(params = {"!repo", "!number"})
    public List<ReviewHttpModels.ReviewResponse> list(@RequestParam String workspaceId, WebRequest request)
    {
        checkText(workspaceId, "workspaceId");
        // Home and Tasks poll this every five seconds, and each review carries its runs' evidence.
        // ponytail: a driver's nested-agent support, probed in memory, reaches a held copy only with the next write.
        if (request.checkNotModified(writes.current(AgentReviewService.LIST_TABLES) + "-" + reviews.listedPullRequests(workspaceId))) {
            return null;
        }
        return reviews.list(workspaceId).stream().map(ReviewHttpModels::listed).collect(toImmutableList());
    }

    /** A pull request's reviews, open and ended. Its page polls them, so no other pull request's are read. */
    @GetMapping("/pull-request")
    public List<ReviewHttpModels.ReviewResponse> list(@RequestParam String workspaceId, @RequestParam String repo, @RequestParam int number)
    {
        checkText(workspaceId, "workspaceId");
        return reviews.list(workspaceId, repo, number).stream().map(ReviewHttpModels::listed).collect(toImmutableList());
    }

    @GetMapping(params = {"repo", "number"})
    public ResponseEntity<ReviewHttpModels.ReviewResponse> find(@RequestParam String workspaceId, @RequestParam String repo, @RequestParam int number)
    {
        pullRequests.prepareRead(workspaceId, repo, number);
        return reviews.find(workspaceId, repo, number)
                .map(projection -> ResponseEntity.ok(ReviewHttpModels.review(projection)))
                .orElseGet(() -> ResponseEntity.noContent().build());
    }

    @PostMapping
    public ReviewHttpModels.ReviewResponse start(@RequestBody ReviewHttpModels.StartRequest request)
    {
        int number = request.number();
        pullRequests.prepareRead(request.workspaceId(), request.repo(), number);
        return ReviewHttpModels.review(reviews.start(request.workspaceId(), request.repo(), number, request.commits().orElse(ImmutableList.of()),
                request.configuration().map(ReviewHttpModels.ConfigurationRequest::selection), request.focus()));
    }

    @PostMapping("/worktree")
    public ReviewHttpModels.ReviewResponse prepare(@RequestBody ReviewHttpModels.StartRequest request)
    {
        int number = request.number();
        pullRequests.prepareRead(request.workspaceId(), request.repo(), number);
        return ReviewHttpModels.review(reviews.prepare(request.workspaceId(), request.repo(), number));
    }

    @GetMapping("/tasks/{sourceTaskId}")
    public ResponseEntity<ReviewHttpModels.ReviewResponse> findForTask(@PathVariable String sourceTaskId, @RequestParam String workspaceId)
    {
        checkText(workspaceId, "workspaceId");
        return reviews.findForTask(workspaceId, sourceTaskId)
                .map(projection -> ResponseEntity.ok(ReviewHttpModels.review(projection)))
                .orElseGet(() -> ResponseEntity.noContent().build());
    }

    @PostMapping("/tasks/{sourceTaskId}")
    public ReviewHttpModels.ReviewResponse startForTask(@PathVariable String sourceTaskId, @RequestParam String workspaceId)
    {
        checkText(workspaceId, "workspaceId");
        return ReviewHttpModels.review(reviews.startForTask(workspaceId, sourceTaskId));
    }

    @GetMapping("/{reviewId}")
    public ReviewHttpModels.ReviewResponse get(@PathVariable String reviewId)
    {
        return ReviewHttpModels.review(reviews.get(reviewId));
    }

    @PostMapping("/{reviewId}/stop")
    public ReviewHttpModels.ReviewResponse stop(@PathVariable String reviewId)
    {
        return ReviewHttpModels.review(reviews.stop(reviewId));
    }

    @GetMapping("/{reviewId}/runtime/stop-impact")
    public AgentHttpModels.RuntimeStopImpactResponse runtimeStopImpact(@PathVariable String reviewId)
    {
        return AgentHttpModels.stopImpact(turns.stopImpact(reviews.task(reviewId).id()));
    }

    /** Retries provider cleanup without ending the review or replaying its interrupted input. */
    @PostMapping("/{reviewId}/runtime/stop")
    public ReviewHttpModels.ReviewResponse stopRuntime(@PathVariable String reviewId, @RequestBody ReviewHttpModels.StopRuntimeRequest request)
    {
        checkText(request.generation(), "generation");
        AgentTask task = reviews.task(reviewId);
        startupRecovery.stopRuntime(task, request.generation());
        return ReviewHttpModels.review(reviews.get(reviewId));
    }

    @PostMapping("/{reviewId}/resume")
    public ReviewHttpModels.ReviewResponse resume(@PathVariable String reviewId)
    {
        return ReviewHttpModels.review(reviews.resume(reviewId));
    }

    @PostMapping("/{reviewId}/settings")
    public ReviewHttpModels.ReviewResponse configure(@PathVariable String reviewId, @RequestBody ReviewHttpModels.ConfigureRequest request)
    {
        return ReviewHttpModels.review(reviews.configure(reviewId, request.expectedVersion(),
                new AgentLaneId(request.laneId()), request.model(), request.effort(), request.serviceTier()));
    }

    /** A body is optional: its focus words reach the run this update starts. */
    @PostMapping("/{reviewId}/update")
    public ReviewHttpModels.ReviewResponse update(@PathVariable String reviewId, @RequestBody Optional<ReviewHttpModels.UpdateRequest> request)
    {
        return ReviewHttpModels.review(reviews.update(reviewId, request.flatMap(ReviewHttpModels.UpdateRequest::focus)));
    }

    @PostMapping("/{reviewId}/catch-up")
    public ReviewHttpModels.ReviewResponse catchUp(@PathVariable String reviewId)
    {
        return ReviewHttpModels.review(reviews.catchUp(reviewId));
    }

    @PostMapping("/{reviewId}/end")
    public ReviewHttpModels.ReviewResponse end(@PathVariable String reviewId)
    {
        return ReviewHttpModels.review(reviews.end(reviewId));
    }

    @PostMapping("/{reviewId}/questions")
    public ReviewHttpModels.ReviewResponse ask(
            @PathVariable String reviewId,
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @RequestBody ReviewHttpModels.AskRequest request)
    {
        checkText(idempotencyKey, "Idempotency-Key");
        findings.ask(
                reviewId,
                request.findingId().filter(id -> !id.isBlank()),
                request.targetRevision(),
                request.message(),
                idempotencyKey);
        return ReviewHttpModels.review(reviews.get(reviewId));
    }

    /**
     * A free-form message to the review agent from the Activity composer. Steering is refused by
     * core when the lane does not support it, so an unsupported control is never simulated here.
     */
    @PostMapping("/{reviewId}/messages")
    public ReviewHttpModels.ReviewResponse message(
            @PathVariable String reviewId,
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @RequestBody ReviewHttpModels.MessageRequest request)
    {
        checkText(idempotencyKey, "Idempotency-Key");
        checkText(request.message(), "message");
        AgentTask task = reviews.task(reviewId);
        SendTiming.mark("review.request.begin", task.id(), "-", reviewId);
        String delivery = request.delivery().orElse("TURN").toUpperCase(Locale.ROOT);
        switch (delivery) {
            case "TURN" -> findings.sendMessage(reviewId, task.version(), request.message(), idempotencyKey, ReviewFindingService.Delivery.TURN);
            case "STEER" -> turns.steer(new SteerAgentTurnCommand(steeredTurn(task, request.turnId()), request.message(), ImmutableList.of(), idempotencyKey));
            case "QUEUE" -> findings.sendMessage(reviewId, task.version(), request.message(), idempotencyKey, ReviewFindingService.Delivery.QUEUE);
            default -> throw new ReviewInvalidRequestException("delivery must be TURN, STEER or QUEUE");
        }
        ReviewHttpModels.ReviewResponse response = ReviewHttpModels.review(reviews.get(reviewId));
        SendTiming.mark("review.request.end", task.id(), "-", reviewId);
        return response;
    }

    @PostMapping("/{reviewId}/queue/resume")
    public ReviewHttpModels.ReviewResponse resumeQueue(@PathVariable String reviewId)
    {
        turns.resumeQueued(reviews.task(reviewId).id());
        return ReviewHttpModels.review(reviews.get(reviewId));
    }

    @PostMapping("/{reviewId}/queue/{queuedInputId}/steer")
    public ReviewHttpModels.ReviewResponse steerQueued(@PathVariable String reviewId, @PathVariable String queuedInputId, @RequestParam String turnId)
    {
        turns.steerQueued(reviews.task(reviewId).id(), TurnId.valueOf(turnId), QueuedInputId.valueOf(queuedInputId));
        return ReviewHttpModels.review(reviews.get(reviewId));
    }

    @DeleteMapping("/{reviewId}/queue/{queuedInputId}")
    public ReviewHttpModels.ReviewResponse removeQueued(@PathVariable String reviewId, @PathVariable String queuedInputId)
    {
        turns.removeQueued(reviews.task(reviewId).id(), QueuedInputId.valueOf(queuedInputId));
        return ReviewHttpModels.review(reviews.get(reviewId));
    }

    @PostMapping("/{reviewId}/findings/{findingId}/resolve")
    public ReviewHttpModels.ReviewResponse resolveFinding(
            @PathVariable String reviewId,
            @PathVariable String findingId,
            @RequestBody ReviewHttpModels.ResolveFindingRequest request)
    {
        String reason = request.reason().orElse("");
        // Checked before resolving, so a reason that cannot be remembered leaves the finding open.
        Optional<ReviewFinding> remembered = request.remember().orElse(false) ? Optional.of(rememberedFinding(reviewId, findingId, reason)) : Optional.empty();
        findings.resolveFinding(reviewId, findingId, request.expectedVersion(), reason);
        AgentReviewProjection resolved = reviews.get(reviewId);
        remembered.ifPresent(finding -> memories.rememberReason(resolved.review().workspaceId(), finding.title(), reason, finding.anchor().orElseThrow().path(),
                new MemorySource.UserPart(MemorySource.Where.RESOLVE, reviewId, findingId)));
        return ReviewHttpModels.review(resolved);
    }

    /** The finding whose reason is remembered, titled by it and for its file; a finding about the whole change has no file. */
    private ReviewFinding rememberedFinding(String reviewId, String findingId, String reason)
    {
        MemoryService.checkReason(reason);
        return reviews.get(reviewId).findings().stream().filter(finding -> finding.id().equals(findingId) && finding.anchor().isPresent()).findFirst()
                .orElseThrow(() -> new ReviewInvalidRequestException("A finding about the whole change has no file to remember its reason for"));
    }

    @PostMapping("/{reviewId}/runs/{runId}/aside/{candidate}")
    public ReviewHttpModels.ReviewResponse takeAside(
            @PathVariable String reviewId,
            @PathVariable String runId,
            @PathVariable int candidate,
            @RequestBody ReviewHttpModels.TakeAsideRequest request)
    {
        findings.takeAside(reviewId, runId, candidate, request.keep());
        return ReviewHttpModels.review(reviews.get(reviewId));
    }

    @PostMapping("/{reviewId}/findings/{findingId}/reopen")
    public ReviewHttpModels.ReviewResponse reopenFinding(
            @PathVariable String reviewId,
            @PathVariable String findingId,
            @RequestBody Optional<ReviewHttpModels.ResolveFindingRequest> request)
    {
        findings.reopenFinding(reviewId, findingId, required(request.map(ReviewHttpModels.ResolveFindingRequest::expectedVersion), "expectedVersion"));
        return ReviewHttpModels.review(reviews.get(reviewId));
    }

    // ---- activity, scoped to the review's own task ----

    @GetMapping("/{reviewId}/history")
    public AgentHttpModels.HistoryResponse history(@PathVariable String reviewId, @RequestParam Optional<Long> before, @RequestParam Optional<Long> after)
    {
        return AgentHttpModels.history(events.readHistory(
                reviews.task(reviewId).id(),
                before.map(OptionalLong::of).orElse(OptionalLong.empty()),
                after.map(OptionalLong::of).orElse(OptionalLong.empty())));
    }

    /** Events after a sequence number; history cursors are log offsets, which a caught-up reader never receives. */
    @GetMapping("/{reviewId}/events")
    public List<AgentHttpModels.EventResponse> events(@PathVariable String reviewId, @RequestParam(defaultValue = "0") long after, @RequestParam(defaultValue = "100") int limit)
    {
        return events.readAfter(reviews.task(reviewId).id(), after, limit).stream()
                .map(AgentHttpModels::event)
                .collect(toImmutableList());
    }

    @GetMapping(path = "/{reviewId}/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream(@PathVariable String reviewId, @RequestParam(defaultValue = "0") long after)
            throws IOException
    {
        return streams.open(events.subscribe(reviews.task(reviewId).id(), after));
    }

    @GetMapping("/{reviewId}/pending-approvals")
    public List<AgentHttpModels.PendingApprovalResponse> pendingApprovals(@PathVariable String reviewId)
    {
        AgentTask task = reviews.task(reviewId);
        return task.claimingTurnId()
                .map(turnId -> approvals.listPending(turnId).stream()
                        .map(AgentHttpModels::pendingApproval)
                        .collect(toImmutableList()))
                .orElse(ImmutableList.of());
    }

    /** Resolves one approval, only when it belongs to the turn this review's task is running. */
    @PostMapping("/{reviewId}/approvals/{approvalId}")
    public AgentHttpModels.ApprovalResponse resolveApproval(@PathVariable String reviewId, @PathVariable String approvalId, @RequestBody ResolveApprovalRequest request)
    {
        AgentTask task = reviews.task(reviewId);
        TurnId turnId = task.claimingTurnId().orElseThrow(() -> new ReviewNotFoundException("This review has no turn awaiting approval"));
        if (approvals.listPending(turnId).stream().noneMatch(pending -> pending.id().toString().equals(approvalId))) {
            throw new ReviewNotFoundException("Approval not found for this review: " + approvalId);
        }
        return AgentHttpModels.approval(approvals.resolve(request.command(approvalId)));
    }

    // ---- the user's local pending review ----

    @GetMapping("/drafts")
    public ReviewHttpModels.DraftResponse draft(@RequestParam String repo, @RequestParam int number, PullRequestRoute route)
    {
        return ReviewHttpModels.draft(publications.previewDraft(pullRequests.prepareRead(route, repo, number)));
    }

    @PostMapping("/drafts/items")
    public ReviewHttpModels.DraftResponse addManual(
            @RequestParam String repo,
            @RequestParam int number,
            @RequestBody ReviewHttpModels.DraftItemRequest request,
            PullRequestRoute route)
    {
        return ReviewHttpModels.draft(publications.addManual(
                pullRequests.prepareRead(route, repo, number), required(request.expectedVersion(), "expectedVersion"), manual(request), request.expectedDraftId()));
    }

    @PostMapping("/drafts/findings")
    public ReviewHttpModels.DraftResponse addFinding(
            @RequestParam String repo,
            @RequestParam int number,
            @RequestBody ReviewHttpModels.PromoteFindingRequest request,
            PullRequestRoute route)
    {
        return ReviewHttpModels.draft(publications.addFinding(pullRequests.prepareRead(route, repo, number), request.expectedVersion(), request.reviewId(), request.findingId()));
    }

    @PutMapping("/drafts/items/{itemId}")
    public ReviewHttpModels.DraftResponse editItem(
            @RequestParam String repo,
            @RequestParam int number,
            @PathVariable String itemId,
            @RequestBody ReviewHttpModels.DraftItemRequest request,
            PullRequestRoute route)
    {
        checkText(request.body(), "body");
        return ReviewHttpModels.draft(publications.editItem(
                pullRequests.prepareRead(route, repo, number),
                required(request.expectedVersion(), "expectedVersion"),
                itemId,
                request.body(),
                request.included().orElse(true)));
    }

    @DeleteMapping("/drafts/items/{itemId}")
    public ReviewHttpModels.DraftResponse removeItem(
            @RequestParam String repo,
            @RequestParam int number,
            @RequestParam long expectedVersion,
            @PathVariable String itemId,
            PullRequestRoute route)
    {
        return ReviewHttpModels.draft(publications.removeItem(pullRequests.prepareRead(route, repo, number), expectedVersion, itemId));
    }

    @PostMapping("/drafts/check-delivery")
    public ReviewHttpModels.DeliveryResponse checkDelivery(@RequestParam String repo, @RequestParam int number, @RequestParam long expectedVersion,
            @RequestParam String expectedDraftId, @RequestParam boolean restoreMissing, @RequestParam Optional<String> moveToHead, PullRequestRoute route)
    {
        ReviewPublicationService.DeliveryCheck check = publications.checkDelivery(
                pullRequests.prepareRead(route, repo, number), expectedVersion, expectedDraftId, restoreMissing, moveToHead);
        return new ReviewHttpModels.DeliveryResponse(ReviewHttpModels.draft(check.draft()), check.canRestore(), check.moveToHead());
    }

    @PostMapping("/drafts/items/{itemId}/confirm-not-posted")
    public ReviewHttpModels.DraftResponse confirmNotPosted(
            @RequestParam String repo,
            @RequestParam int number,
            @RequestParam long expectedVersion,
            @PathVariable String itemId,
            PullRequestRoute route)
    {
        return ReviewHttpModels.draft(publications.confirmNotPosted(pullRequests.prepareRead(route, repo, number), expectedVersion, itemId));
    }

    @PostMapping("/drafts/items/{itemId}/confirm-posted")
    public ReviewHttpModels.DraftResponse confirmPosted(
            @RequestParam String repo,
            @RequestParam int number,
            @RequestParam long expectedVersion,
            @PathVariable String itemId,
            PullRequestRoute route)
    {
        return ReviewHttpModels.draft(publications.confirmPosted(pullRequests.prepareRead(route, repo, number), expectedVersion, itemId));
    }

    @PostMapping("/drafts/review/confirm")
    public ReviewHttpModels.DraftResponse confirmReview(
            @RequestParam String repo,
            @RequestParam int number,
            @RequestParam long expectedVersion,
            @RequestParam boolean posted,
            PullRequestRoute route)
    {
        return ReviewHttpModels.draft(publications.confirmReview(pullRequests.prepareRead(route, repo, number), expectedVersion, posted));
    }

    @PutMapping("/drafts/review")
    public ReviewHttpModels.DraftResponse saveReview(
            @RequestParam String repo,
            @RequestParam int number,
            @RequestBody ReviewHttpModels.DraftReviewRequest request,
            PullRequestRoute route)
    {
        return ReviewHttpModels.draft(publications.saveReview(
                pullRequests.prepareRead(route, repo, number),
                request.expectedVersion(),
                request.body(),
                request.event().orElse("COMMENT")));
    }

    @PostMapping("/drafts/items/{itemId}/publish")
    public ReviewHttpModels.PublishResponse publishItem(
            @RequestParam String repo,
            @RequestParam int number,
            @RequestParam long expectedVersion,
            @PathVariable String itemId,
            PullRequestRoute route)
    {
        return ReviewHttpModels.publish(publications.publishItem(pullRequests.prepareRead(route, repo, number), expectedVersion, itemId));
    }

    /** Posts one comment now; its comment box's key names it in the draft, so a retry after an unknown outcome cannot post it twice. */
    @PostMapping("/drafts/items/{itemId}/post")
    public PullRequestDetail postComment(
            @RequestParam String repo,
            @RequestParam int number,
            @PathVariable String itemId,
            @RequestBody ReviewHttpModels.DraftItemRequest request,
            PullRequestRoute route)
    {
        if (!itemId.matches("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")) {
            throw new ReviewInvalidRequestException("The comment key must be a UUID");
        }
        return publications.postComment(pullRequests.prepareRead(route, repo, number), itemId, manual(request));
    }

    @PostMapping("/drafts/submit")
    public ReviewHttpModels.PublishResponse submit(
            @RequestParam String repo,
            @RequestParam int number,
            @RequestBody ReviewHttpModels.DraftSubmitRequest request,
            PullRequestRoute route)
    {
        return ReviewHttpModels.publish(publications.submit(
                pullRequests.prepareRead(route, repo, number),
                request.expectedVersion(),
                request.body(),
                request.event().orElse("COMMENT"),
                request.headSha()));
    }

    /** The turn the user saw running; core refuses it once it has ended rather than steering whatever runs next. */
    private TurnId steeredTurn(AgentTask task, String turnId)
    {
        if (turnId == null || turnId.isBlank()) {
            throw new ReviewInvalidRequestException("turnId is required to steer");
        }
        AgentTurn turn = turns.get(TurnId.valueOf(turnId));
        if (!turn.taskId().equals(task.id())) {
            throw new ReviewInvalidRequestException("The turn does not belong to this review");
        }
        return turn.id();
    }

    private static ReviewDraftItem manual(ReviewHttpModels.DraftItemRequest request)
    {
        checkText(request.path(), "path");
        checkText(request.body(), "body");
        String side = side(request.side());
        int line = required(request.line(), "line");
        return new ReviewDraftItem(
                "new",
                ReviewDraftItem.Source.MANUAL,
                Optional.empty(),
                OptionalInt.empty(),
                request.path(),
                side,
                line,
                request.startLine(),
                request.body(),
                true,
                Optional.empty(),
                request.commitId(),
                request.replyToCommentId(),
                draftCodeLines(request, side, line));
    }

    private static List<CodeLine> draftCodeLines(ReviewHttpModels.DraftItemRequest request, String side, int endLine)
    {
        List<CodeLine> lines = request.codeLines().orElse(ImmutableList.of());
        int startLine = request.startLine().orElse(endLine);
        if (request.replyToCommentId().isPresent() || lines.size() > MAX_DRAFT_CODE_LINES || lines.size() != (long) endLine - startLine + 1) {
            return ImmutableList.of();
        }
        String changed = side.equals("LEFT") ? "-" : "+";
        long length = 0;
        for (int index = 0; index < lines.size(); index++) {
            CodeLine line = lines.get(index);
            if (line == null || line.lineNumber() != startLine + index
                    || (!" ".equals(line.prefix()) && !changed.equals(line.prefix())) || line.text() == null || line.text().indexOf('\n') >= 0) {
                return ImmutableList.of();
            }
            length += line.text().length();
            if (length > MAX_DRAFT_CODE_TEXT) {
                return ImmutableList.of();
            }
        }
        return lines;
    }

    private static String side(Optional<String> side)
    {
        String value = side.orElse("RIGHT").toUpperCase(Locale.ROOT);
        if (!value.equals("LEFT") && !value.equals("RIGHT")) {
            throw new ReviewInvalidRequestException("side must be LEFT or RIGHT");
        }
        return value;
    }

    private static <T> T required(Optional<T> value, String field)
    {
        return value.orElseThrow(() -> new ReviewInvalidRequestException(field + " is required"));
    }
}
