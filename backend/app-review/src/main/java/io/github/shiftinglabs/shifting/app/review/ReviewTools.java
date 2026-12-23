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

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.cfg.JsonNodeFeature;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import com.google.common.collect.SetMultimap;
import com.google.common.hash.Hashing;
import io.github.shiftinglabs.codej.Tool;
import io.github.shiftinglabs.shifting.agent.core.TurnId;
import io.github.shiftinglabs.shifting.agent.spi.ReviewBridge;
import io.github.shiftinglabs.shifting.agent.spi.ToolArguments;
import io.github.shiftinglabs.shifting.app.memory.MemoryService;
import io.github.shiftinglabs.shifting.app.review.ReviewValidationPolicy.Reader;
import io.github.shiftinglabs.shifting.core.domain.DiffFile;
import io.github.shiftinglabs.shifting.core.memory.Memory;
import io.github.shiftinglabs.shifting.core.memory.MemoryStore;
import io.github.shiftinglabs.shifting.core.review.AgentReview;
import io.github.shiftinglabs.shifting.core.review.AgentReviewStore;
import io.github.shiftinglabs.shifting.core.review.LocalRun;
import io.github.shiftinglabs.shifting.core.review.LocalRunStore;
import io.github.shiftinglabs.shifting.core.review.ReviewAnchor;
import io.github.shiftinglabs.shifting.core.review.ReviewAside;
import io.github.shiftinglabs.shifting.core.review.ReviewCandidate;
import io.github.shiftinglabs.shifting.core.review.ReviewCandidateCheck;
import io.github.shiftinglabs.shifting.core.review.ReviewCandidateValidation;
import io.github.shiftinglabs.shifting.core.review.ReviewCandidateValidation.Reason;
import io.github.shiftinglabs.shifting.core.review.ReviewConflictException;
import io.github.shiftinglabs.shifting.core.review.ReviewCoverage;
import io.github.shiftinglabs.shifting.core.review.ReviewEvidence;
import io.github.shiftinglabs.shifting.core.review.ReviewEvidenceAnswer;
import io.github.shiftinglabs.shifting.core.review.ReviewEvidenceRequest;
import io.github.shiftinglabs.shifting.core.review.ReviewFinding;
import io.github.shiftinglabs.shifting.core.review.ReviewInvalidRequestException;
import io.github.shiftinglabs.shifting.core.review.ReviewInvestigation;
import io.github.shiftinglabs.shifting.core.review.ReviewMessage;
import io.github.shiftinglabs.shifting.core.review.ReviewOperation;
import io.github.shiftinglabs.shifting.core.review.ReviewPerspectiveAssessment;
import io.github.shiftinglabs.shifting.core.review.ReviewReadiness;
import io.github.shiftinglabs.shifting.core.review.ReviewRun;
import io.github.shiftinglabs.shifting.core.review.ReviewStep;
import io.github.shiftinglabs.shifting.core.review.ReviewTestCheck;
import io.github.shiftinglabs.shifting.core.review.ReviewThreadVerdict;
import io.github.shiftinglabs.shifting.core.review.ReviewValidation;
import io.github.shiftinglabs.shifting.core.review.ReviewVerification;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.locks.Lock;
import java.util.function.BiFunction;
import java.util.function.BooleanSupplier;
import java.util.function.Function;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableMap.toImmutableMap;
import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static io.github.shiftinglabs.shifting.app.review.ReviewContextReader.COMMAND_EVIDENCE_REF;
import static io.github.shiftinglabs.shifting.app.review.ReviewContextReader.COMMAND_EVIDENCE_SOURCE;
import static io.github.shiftinglabs.shifting.app.review.ReviewContextReader.FROZEN_SOURCE_PROVENANCE;
import static io.github.shiftinglabs.shifting.app.review.ReviewContextReader.bounded;
import static io.github.shiftinglabs.shifting.app.review.ReviewContextReader.discoveryDraft;
import static io.github.shiftinglabs.shifting.app.review.ReviewContextReader.lastValidation;
import static io.github.shiftinglabs.shifting.app.review.ReviewToolArguments.array;
import static io.github.shiftinglabs.shifting.app.review.ReviewToolArguments.choice;
import static io.github.shiftinglabs.shifting.app.review.ReviewToolArguments.integer;
import static io.github.shiftinglabs.shifting.app.review.ReviewToolArguments.optionalText;
import static io.github.shiftinglabs.shifting.app.review.ReviewToolArguments.strings;
import static io.github.shiftinglabs.shifting.app.review.ReviewToolArguments.text;
import static io.github.shiftinglabs.shifting.app.review.ReviewToolDefinitions.MAX_CANDIDATES;
import static io.github.shiftinglabs.shifting.app.review.ReviewToolDefinitions.MAX_CITED_MEMORIES;
import static io.github.shiftinglabs.shifting.app.review.ReviewToolDefinitions.MAX_EVIDENCE;
import static io.github.shiftinglabs.shifting.app.review.ReviewToolDefinitions.MAX_EVIDENCE_REF;
import static io.github.shiftinglabs.shifting.app.review.ReviewToolDefinitions.MAX_KEY;
import static io.github.shiftinglabs.shifting.app.review.ReviewToolDefinitions.MAX_READINESS_REASON;
import static io.github.shiftinglabs.shifting.app.review.ReviewToolDefinitions.MAX_SELECTED_QUESTIONS;
import static io.github.shiftinglabs.shifting.app.review.ReviewToolDefinitions.MAX_TEXT;
import static io.github.shiftinglabs.shifting.app.review.ReviewToolDefinitions.MAX_TITLE;
import static io.github.shiftinglabs.shifting.app.review.ReviewToolDefinitions.MAX_VERDICT_EXPLANATION;
import static io.github.shiftinglabs.shifting.app.review.ReviewToolDefinitions.MAX_WALKTHROUGH;
import static io.github.shiftinglabs.shifting.app.review.ReviewToolDefinitions.REJECTION_REASONS;
import static io.github.shiftinglabs.shifting.app.utils.Locks.withLock;
import static io.github.shiftinglabs.shifting.core.review.ReviewCandidateValidation.Outcome.NEEDS_EVIDENCE;
import static io.github.shiftinglabs.shifting.core.review.ReviewCandidateValidation.Outcome.REJECTED;
import static io.github.shiftinglabs.shifting.core.review.ReviewCandidateValidation.Outcome.SUPPORTED;
import static io.github.shiftinglabs.shifting.core.review.ReviewCandidateValidation.Outcome.UNRESOLVED;
import static io.github.shiftinglabs.shifting.core.review.ReviewCandidateValidation.Reason.REPEAT;
import static io.github.shiftinglabs.shifting.core.review.ReviewStep.Kind.COLLECT_EVIDENCE;
import static io.github.shiftinglabs.shifting.core.review.ReviewStep.Kind.INVESTIGATE;
import static io.github.shiftinglabs.shifting.core.review.ReviewStep.Kind.VALIDATE;
import static java.util.Objects.requireNonNull;

/**
 * The fixed review tools, bound to one review by the task token that calls them. Every write
 * is validated here against the bound run, replays by operation key, and commits its replay
 * record with the row it writes. The model never names a review, run, path root, or token.
 */
@Component
public class ReviewTools
{
    private static final Logger log = LoggerFactory.getLogger(ReviewTools.class);
    private static final int MAX_LOCAL_RUNS = 200;
    private static final List<String> SEVERITIES = ImmutableList.of("Critical", "High", "Medium", "Low");
    private static final List<String> CHECKER_CONTEXT = ImmutableList.of("scope", "diff", "source", "findings", "evidence");

    private final AgentReviewStore store;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final ReviewLocks locks;
    private final ReviewToolAssignment assignments;

    private final MemoryService memories;
    private final MemoryStore memoryStore;
    private final LocalRunStore localRuns;
    private final ReviewContextReader context;

    public ReviewTools(
            AgentReviewStore store,
            ReviewContextReader context,
            ObjectMapper objectMapper,
            ReviewLocks locks,
            ReviewToolAssignment assignments,
            MemoryService memories,
            MemoryStore memoryStore,
            LocalRunStore localRuns,
            Clock clock)
    {
        this.store = requireNonNull(store, "store is null");
        this.objectMapper = requireNonNull(objectMapper, "objectMapper is null");
        this.memories = requireNonNull(memories, "memories is null");
        this.memoryStore = requireNonNull(memoryStore, "memoryStore is null");
        this.localRuns = requireNonNull(localRuns, "localRuns is null");
        this.clock = requireNonNull(clock, "clock is null");
        this.locks = requireNonNull(locks, "locks is null");
        this.assignments = requireNonNull(assignments, "assignments is null");
        this.context = requireNonNull(context, "context is null");
    }

    /** The bridge for one review-owned task, or empty for any other task. */
    public Optional<ReviewBridge> bridge(String taskId)
    {
        return store.findReviewByTask(taskId)
                .filter(review -> review.state() == AgentReview.State.OPEN)
                .map(review -> bridge(review.id(), assignments.capture(taskId)));
    }

    private ReviewBridge bridge(String reviewId, Optional<TurnId> turnId)
    {
        return new ReviewBridge(ImmutableList.of(
                ReviewToolDefinitions.getContext(arguments -> call("review_get_context", reviewId, turnId, arguments, context::getContext)),
                ReviewToolDefinitions.recordDiscovery(arguments -> call("review_record_discovery", reviewId, turnId, arguments, this::recordDiscovery)),
                ReviewToolDefinitions.saveInvestigation(arguments -> call("review_save_investigation", reviewId, turnId, arguments, this::saveInvestigation)),
                ReviewToolDefinitions.saveFinding(arguments -> call("review_save_finding", reviewId, turnId, arguments, this::saveFinding)),
                ReviewToolDefinitions.reply(arguments -> call("review_reply", reviewId, turnId, arguments, this::reply)),
                ReviewToolDefinitions.withdraw(arguments -> call("review_withdraw_finding", reviewId, turnId, arguments, this::withdraw)),
                ReviewToolDefinitions.finish(arguments -> call("review_finish", reviewId, turnId, arguments, this::finish))), ReviewPrompts.INSTRUCTION);
    }

    /**
     * The checker's tools for one batch beside a running investigation: read its assignment and the run's frozen context, save a finding, and
     * record a verdict on one of the {@code batch} candidates. Every call is refused once {@code active} is false, which the checker makes it
     * when the batch is cancelled, and once the investigation has sealed.
     */
    List<Tool> checkerTools(String reviewId, String runId, JsonNode assignment, Set<String> batch, BooleanSupplier active)
    {
        Set<String> candidates = ImmutableSet.copyOf(batch);
        BiFunction<AgentReview, ObjectNode, ReviewToolCall> bind = (review, arguments) -> {
            if (!active.getAsBoolean()) {
                throw new ReviewConflictException("checker: this check was stopped; end now");
            }
            ReviewRun run = store.findRun(runId).filter(value -> value.reviewId().equals(reviewId)).filter(ReviewChecker::investigating)
                    .orElseThrow(() -> new ReviewConflictException("checker: the investigation has sealed and validation checks the rest; end now"));
            return new ReviewToolCall("", review, run, run.currentStep(), Optional.empty(), Optional.empty(), arguments, true);
        };
        return ImmutableList.of(
                ReviewToolDefinitions.getContext(arguments -> call("review_get_context", reviewId, arguments, bind, call -> checkerContext(call, assignment))),
                ReviewToolDefinitions.saveFinding(arguments -> call("review_save_finding", reviewId, arguments, bind, this::saveFinding)),
                ReviewToolDefinitions.checkCandidate(arguments -> call("review_check_candidate", reviewId, arguments, bind, call -> checkCandidate(call, candidates))));
    }

    private String call(String tool, String reviewId, Optional<TurnId> turnId, String arguments, Function<ReviewToolCall, JsonNode> handler)
    {
        return call(tool, reviewId, arguments, (review, parsed) -> {
            ReviewToolAssignment.Binding bound = assignments.resolve(reviewId, turnId);
            return new ReviewToolCall(tool, review, bound.run(), bound.step(), bound.discussion(), turnId, parsed, false);
        }, handler);
    }

    private String call(String tool, String reviewId, String arguments, BiFunction<AgentReview, ObjectNode, ReviewToolCall> bind, Function<ReviewToolCall, JsonNode> handler)
    {
        Optional<ObjectNode> input = ToolArguments.object(arguments);
        if (input.isEmpty()) {
            return error("arguments", "arguments must be a JSON object");
        }
        ObjectNode parsed = input.orElseThrow();
        Lock lock = locks.lock(reviewId);
        return withLock(lock, () -> {
            try {
                AgentReview review = store.requireReview(reviewId);
                if (review.state() != AgentReview.State.OPEN) {
                    return error("review", "this review has ended; nothing can be recorded");
                }
                ReviewToolCall bound = bind.apply(review, parsed);
                JsonNode result = handler.apply(new ReviewToolCall(tool, review, bound.run(), bound.step(), bound.discussion(), bound.turnId(), bound.arguments(),
                        bound.checker()));
                if (!(result instanceof ObjectNode object) || object.has("error")) {
                    return result.toString();
                }
                // A copy, so a stored result an operation replays is never changed.
                return object.deepCopy().put("activityLine", ReviewToolActivity.describe(tool, parsed, object)).toString();
            }
            catch (ReviewInvalidRequestException | ReviewConflictException e) {
                String message = Optional.ofNullable(e.getMessage()).orElse("invalid request");
                int colon = message.indexOf(": ");
                return colon > 0 && colon < 40 ? error(message.substring(0, colon), message.substring(colon + 2)) : error("request", message);
            }
        });
    }

    private String error(String field, String message)
    {
        ObjectNode node = objectMapper.createObjectNode();
        node.putObject("error").put("field", field).put("message", message);
        return node.toString();
    }

    // ---- writes ----

    private JsonNode recordDiscovery(ReviewToolCall call)
    {
        Replay replay = replay(call);
        if (replay.result().isPresent()) {
            return replay.result().orElseThrow();
        }
        assigned(call, INVESTIGATE, COLLECT_EVIDENCE);
        ReviewInvestigation draft = discoveryDraft(call);
        if (!array(call.arguments(), "candidates", candidateLimit(call.run())).isEmpty() || !array(call.arguments(), "perspectives", 3).isEmpty()) {
            requireChangeMap(call, draft.changeMap(), draft.contextEvidenceRefs());
        }
        boolean updateMap = call.arguments().has("changeMap");
        if (updateMap != call.arguments().has("contextEvidenceRefs")) {
            throw new ReviewInvalidRequestException("changeMap: supply changeMap and contextEvidenceRefs together, or omit both to retain the saved map");
        }
        String changeMap = updateMap ? text(call.arguments(), "changeMap", MAX_TEXT) : draft.changeMap();
        List<String> contextRefs = updateMap ? evidenceRefs(call, call.arguments(), "contextEvidenceRefs", 80) : draft.contextEvidenceRefs();
        requireChangeMap(call, changeMap, contextRefs);
        List<ReviewCandidate> added = candidates(call, "candidates", draft.candidates());
        List<ReviewPerspectiveAssessment> perspectives = new ArrayList<>(draft.perspectives());
        Set<ReviewPerspectiveAssessment.Perspective> assessed = new HashSet<>();
        for (JsonNode item : array(call.arguments(), "perspectives", 3)) {
            ReviewPerspectiveAssessment.Perspective perspective = perspective(item);
            if (!assessed.add(perspective)) {
                throw new ReviewInvalidRequestException("perspectives: assess each perspective at most once per checkpoint");
            }
            ReviewPerspectiveAssessment.Status status = choice(item, "status", ReviewPerspectiveAssessment.Status.class, "CHECKED, NOT_APPLICABLE, or BLOCKED");
            List<String> responsibilities = strings(item, "responsibilities", 30, 1000);
            List<String> paths = strings(item, "paths", 100, 1000);
            List<String> refs = evidenceRefs(call, item, "evidenceRefs", 80);
            if (responsibilities.isEmpty() || (status != ReviewPerspectiveAssessment.Status.BLOCKED && refs.isEmpty())) {
                throw new ReviewInvalidRequestException("perspectives: name assessed responsibilities and cite evidence, or explain a BLOCKED assessment");
            }
            ReviewPerspectiveAssessment assessment = new ReviewPerspectiveAssessment(perspective, text(item, "question", 2000), responsibilities,
                    paths, refs, status, text(item, "explanation", 2000));
            perspectives.removeIf(value -> value.perspective() == perspective);
            perspectives.add(assessment);
        }
        if (!updateMap && added.isEmpty() && assessed.isEmpty()) {
            throw new ReviewInvalidRequestException("discovery: record a change map, candidates, or perspective assessments");
        }
        List<ReviewCandidate> candidates = ImmutableList.<ReviewCandidate>builder().addAll(draft.candidates()).addAll(added).build();
        ReviewInvestigation updated = new ReviewInvestigation(changeMap, draft.reviewedFiles(), contextRefs, candidates,
                draft.validations(), draft.answers(), draft.verification(), perspectives, draft.testCheck());
        ObjectNode result = objectMapper.createObjectNode().put("status", "accepted").put("candidateCount", candidates.size());
        result.set("recordedCandidates", objectMapper.valueToTree(added));
        store.updateRun(replay.recordedOn(call.run().withInvestigation(updated, now()), result, now()));
        return result;
    }

    private List<ReviewCandidate> candidates(ReviewToolCall call, String field, List<ReviewCandidate> previous)
    {
        List<ReviewCandidate> candidates = new ArrayList<>();
        int previousCount = previous.size();
        long newClaims = previous.stream().filter(value -> value.carriedFindingId().isEmpty()).count();
        int limit = candidateLimit(call.run());
        for (JsonNode item : array(call.arguments(), field, limit)) {
            if (previousCount + candidates.size() >= limit) {
                throw new ReviewInvalidRequestException(field + ": candidate capacity exceeded");
            }
            List<String> refs = evidenceRefs(call, item, "evidenceRefs", MAX_EVIDENCE);
            if (refs.isEmpty()) {
                throw new ReviewInvalidRequestException("evidenceRefs: cite the concrete observation motivating this hypothesis");
            }
            Optional<String> carried = optionalText(item, "carriedFindingId", 100);
            carried.ifPresent(id -> store.findFinding(id).filter(value -> value.reviewId().equals(call.review().id()) && !value.runId().equals(call.run().id())
                            && value.state() != ReviewFinding.State.WITHDRAWN)
                    .orElseThrow(() -> new ReviewInvalidRequestException("carriedFindingId: must identify an earlier finding in this review")));
            if (carried.isEmpty() && ++newClaims > MAX_CANDIDATES) {
                throw new ReviewInvalidRequestException(field + ": at most " + MAX_CANDIDATES + " new hypotheses, apart from carried findings");
            }
            candidates.add(new ReviewCandidate(previousCount + candidates.size() + 1, perspective(item), text(item, "responsibility", 1000),
                    text(item, "hypothesis", 2000), refs, text(item, "nextCheck", 2000), carried, call.step().orElseThrow().number(),
                    call.turnId().orElseThrow().toString(), optionalText(item, "attributedSource", 200)));
        }
        return ImmutableList.copyOf(candidates);
    }

    private static ReviewPerspectiveAssessment.Perspective perspective(JsonNode item)
    {
        return choice(item, "perspective", ReviewPerspectiveAssessment.Perspective.class, "BEHAVIOR, INTERACTIONS, or DESIGN");
    }

    /**
     * The draft or the sealed report, with its candidates and their validations a page at a time: a run may hold more than
     * one tool result should carry. The first page also carries the rest of the report.
     */
    private JsonNode saveInvestigation(ReviewToolCall call)
    {
        Replay replay = replay(call);
        if (replay.result().isPresent()) {
            return replay.result().orElseThrow();
        }
        ReviewStep step = assigned(call, INVESTIGATE, COLLECT_EVIDENCE);
        List<String> files = strings(call.arguments(), "reviewedFiles", 1000, 1000);
        Set<String> allowedFiles = new HashSet<>(context.requiredFiles(call));
        call.run().diff().forEach(file -> allowedFiles.add(file.filename()));
        if (files.stream().distinct().count() != files.size() || !allowedFiles.containsAll(files)) {
            throw new ReviewInvalidRequestException("reviewedFiles: use distinct paths from this run's frozen diff or requiredReviewFiles");
        }
        int maxCandidates = candidateLimit(call.run());
        if (call.arguments().has("candidates")) {
            throw new ReviewInvalidRequestException("candidates: append hypotheses with review_record_discovery before sealing");
        }
        if (call.arguments().has("changeMap") || call.arguments().has("contextEvidenceRefs")) {
            throw new ReviewInvalidRequestException("changeMap: record the map and its evidence with review_record_discovery before sealing");
        }
        ReviewInvestigation draft = discoveryDraft(call);
        requireChangeMap(call, draft.changeMap(), draft.contextEvidenceRefs());
        if (draft.perspectives().size() != ReviewPerspectiveAssessment.Perspective.values().length) {
            throw new ReviewInvalidRequestException("perspectives: record BEHAVIOR, INTERACTIONS, and DESIGN assessments before sealing");
        }
        List<ReviewCandidate> candidates = draft.candidates();
        if (!ReviewValidationPolicy.carriesOpenFindings(call.run(), candidates, store.listFindings(call.review().id()))) {
            throw new ReviewInvalidRequestException("candidates: record a carriedFindingId hypothesis for every open finding from an earlier run");
        }
        Set<Integer> requested = new HashSet<>();
        if (step.kind() == COLLECT_EVIDENCE) {
            lastValidation(call.run()).orElseThrow().candidates().stream().filter(value -> value.outcome() == NEEDS_EVIDENCE)
                    .forEach(value -> requested.add(value.candidate()));
        }
        List<ReviewEvidenceAnswer> answers = new ArrayList<>();
        Set<Integer> answered = new HashSet<>();
        for (JsonNode item : array(call.arguments(), "answers", maxCandidates)) {
            int candidate = integer(item, "candidate").orElseThrow(() -> new ReviewInvalidRequestException("candidate: required positive number"));
            if (!requested.contains(candidate) || !answered.add(candidate)) {
                throw new ReviewInvalidRequestException("answers: answer each requested candidate once; use the numbers from assignment context");
            }
            List<String> answerRefs = evidenceRefs(call, item, "evidenceRefs", MAX_EVIDENCE);
            Optional<String> limitation = optionalText(item, "limitation", 2000);
            if (answerRefs.isEmpty() && limitation.isEmpty()) {
                throw new ReviewInvalidRequestException("answers: cite the result of the check or explain why evidence is unavailable in limitation");
            }
            answers.add(new ReviewEvidenceAnswer(candidate, text(item, "attempted", 2000), answerRefs, limitation));
        }
        if (!answered.equals(requested)) {
            throw new ReviewInvalidRequestException("answers: account for every requested check, including unavailable evidence");
        }
        Optional<ReviewVerification> verification = call.run().investigation().flatMap(ReviewInvestigation::verification);
        if (call.arguments().has("verification")) {
            JsonNode value = call.arguments().path("verification");
            if (!value.isObject()) {
                throw new ReviewInvalidRequestException("verification: expected a recipe and captured command evidence refs");
            }
            List<String> commandRefs = evidenceRefs(call, value, "commandEvidenceRefs", 10);
            if (commandRefs.isEmpty() || commandRefs.stream().anyMatch(ref -> !call.run().evidence().get(ref).source().startsWith(COMMAND_EVIDENCE_SOURCE))) {
                throw new ReviewInvalidRequestException("commandEvidenceRefs: cite commands actually executed in this run");
            }
            verification = Optional.of(new ReviewVerification(text(value, "recipe", 4000), commandRefs));
        }
        Optional<ReviewTestCheck> testCheck = call.arguments().has("testCheck") ? Optional.of(testCheck(call, candidates)) : draft.testCheck();
        if (testCheck.isEmpty() && context.testCheckRequired(call)) {
            throw new ReviewInvalidRequestException("testCheck: this change touches tests and other code. Run the test check from the review rules and report it, "
                    + "or report NOT_APPLICABLE or BLOCKED with the concrete reason");
        }
        ReviewInvestigation investigation = new ReviewInvestigation(draft.changeMap(), files, draft.contextEvidenceRefs(), candidates,
                ImmutableList.of(), answers, verification, draft.perspectives(), testCheck);
        ObjectNode result = objectMapper.createObjectNode().put("status", "accepted").put("candidates", candidates.size()).put("investigationStep", step.number())
                .put("next", "End this investigation turn; Shifting will start a separate validation turn");
        ReviewRun updated = call.run().withInvestigation(investigation, now()).replaceCurrentStep(step.withInvestigation(investigation), now());
        store.updateRun(replay.recordedOn(updated, result, now()));
        return result;
    }

    /** A change that touches tests and other code owes the test check while its investigation is open and holds none. */
    private ReviewTestCheck testCheck(ReviewToolCall call, List<ReviewCandidate> candidates)
    {
        JsonNode value = call.arguments().path("testCheck");
        if (!value.isObject()) {
            throw new ReviewInvalidRequestException("testCheck: expected an outcome and its explanation");
        }
        ReviewTestCheck.Outcome outcome = choice(value, "outcome", ReviewTestCheck.Outcome.class, "PROTECTS, DOES_NOT_PROTECT, NOT_APPLICABLE, or BLOCKED");
        Optional<String> head = commandRef(call, value, "headEvidenceRef");
        Optional<String> undone = commandRef(call, value, "undoneEvidenceRef");
        Optional<Integer> candidate = integer(value, "candidate");
        if (outcome.ran() && (head.isEmpty() || undone.isEmpty() || head.equals(undone))) {
            throw new ReviewInvalidRequestException("testCheck: " + outcome + " cites two captured runs of the same tests, "
                    + "headEvidenceRef on the unmodified head and undoneEvidenceRef with the change undone");
        }
        if ((outcome == ReviewTestCheck.Outcome.DOES_NOT_PROTECT) != candidate.isPresent() || candidate.filter(number -> number > candidates.size()).isPresent()) {
            throw new ReviewInvalidRequestException("candidate: only DOES_NOT_PROTECT names one. Record the hypothesis about the tests that still pass "
                    + "with review_record_discovery, then pass its number");
        }
        if (outcome.ran() && call.review().sourceTaskId().isPresent()) {
            throw new ReviewInvalidRequestException("testCheck: do not undo developer changes in the shared checkout; report BLOCKED with that reason");
        }
        if (outcome.ran()) {
            requireTestCheckRuns(call, head.orElseThrow(), undone.orElseThrow());
        }
        return new ReviewTestCheck(outcome, text(value, "explanation", 2000), head, undone, candidate);
    }

    private static Optional<String> commandRef(ReviewToolCall call, JsonNode value, String field)
    {
        Optional<String> ref = optionalText(value, field, MAX_EVIDENCE_REF);
        if (ref.isPresent()) {
            ReviewEvidence evidence = call.run().evidence().get(ref.orElseThrow());
            if (evidence == null || !evidence.source().startsWith(COMMAND_EVIDENCE_SOURCE)) {
                throw new ReviewInvalidRequestException(field + ": cite a command run in this review run, from review_get_context kind command_output");
            }
        }
        return ref;
    }

    /**
     * Compares the two cited runs with the working copy Shifting recorded when each Maven command started: the first ran the
     * reviewed head with the change's code unmodified, and the second ran with some file of the change altered. Test names
     * are guessed from paths, so only the first comparison leaves them out. A command with no such record is accepted.
     */
    private void requireTestCheckRuns(ReviewToolCall call, String headRef, String undoneRef)
    {
        String headSha = call.run().sourceRevision();
        Set<String> changed = call.run().diff().stream().map(DiffFile::filename).collect(toImmutableSet());
        List<LocalRun> mirrored = localRuns.listByTask(call.review().taskId(), MAX_LOCAL_RUNS);
        started(mirrored, headRef).ifPresent(run -> {
            List<String> local = run.localPaths().stream().filter(path -> changed.contains(path) && !ReviewTestPaths.test(path)).collect(toImmutableList());
            if (!run.sourceHeadSha().orElseThrow().equals(headSha) || !local.isEmpty()) {
                throw new ReviewInvalidRequestException("headEvidenceRef: that run did not test the reviewed head"
                        + (local.isEmpty() ? "" : ", because it started with local changes to " + bounded(String.join(", ", local), 500))
                        + ". Restore the files, confirm that git status is clean, and run the tests again");
            }
        });
        started(mirrored, undoneRef).ifPresent(run -> {
            if (run.sourceHeadSha().orElseThrow().equals(headSha) && run.localPaths().stream().noneMatch(changed::contains)) {
                throw new ReviewInvalidRequestException("undoneEvidenceRef: that run started with no local change to any file of this change, "
                        + "so nothing was undone. Undo the behavior the tests should protect and run them again");
            }
        });
    }

    /** The record mirrored for a cited command, when Shifting saw that command start. */
    private static Optional<LocalRun> started(List<LocalRun> mirrored, String ref)
    {
        Optional<String> eventId = Optional.of(ref).filter(value -> value.startsWith(COMMAND_EVIDENCE_REF)).map(value -> value.substring(COMMAND_EVIDENCE_REF.length()));
        return mirrored.stream().filter(run -> eventId.isPresent() && run.agentEventId().equals(eventId) && run.sourceHeadSha().isPresent()).findFirst();
    }

    private JsonNode saveFinding(ReviewToolCall call)
    {
        Replay replay = replay(call);
        if (replay.result().isPresent()) {
            return replay.result().orElseThrow();
        }
        writable(call);
        ObjectNode arguments = call.arguments();
        if (call.run().active() && !call.checker()) {
            assigned(call, VALIDATE);
        }
        String validation = text(arguments, "validation", 2000);
        String title = text(arguments, "title", MAX_TITLE);
        String body = text(arguments, "body", MAX_TEXT);
        ReviewCommentForm.check(title, body);
        Optional<String> walkthrough = optionalText(arguments, "walkthrough", MAX_WALKTHROUGH);
        Optional<String> severity = Optional.ofNullable(arguments.get("severity")).filter(JsonNode::isTextual).map(JsonNode::asText)
                .map(value -> SEVERITIES.stream().filter(candidate -> candidate.equalsIgnoreCase(value)).findFirst()
                        .orElseThrow(() -> new ReviewInvalidRequestException("severity: use critical, high, medium or low")));
        Optional<Boolean> wholePullRequest = Optional.ofNullable(arguments.get("scope")).filter(JsonNode::isTextual).map(JsonNode::asText).map(scope -> switch (scope) {
            case "lines" -> false;
            case "pull_request" -> true;
            default -> throw new ReviewInvalidRequestException("scope: use lines or pull_request");
        });
        List<ReviewEvidence> evidence = new ArrayList<>();
        for (JsonNode item : array(arguments, "evidence", MAX_EVIDENCE)) {
            String ref = text(item, "ref", MAX_EVIDENCE_REF);
            ReviewEvidence stored = call.run().evidence().get(ref);
            if (stored == null) {
                throw new ReviewInvalidRequestException("evidence: " + ref + " is not an evidence reference returned in this run; read the source or command output first");
            }
            String explanation = text(item, "explanation", 800) + (evidence.isEmpty() ? "\n\nValidation: " + validation : "");
            evidence.add(new ReviewEvidence(ref, stored.source(), stored.provenance(), stored.excerpt(), explanation));
        }
        if (evidence.isEmpty()) {
            throw new ReviewInvalidRequestException("evidence: at least one evidence reference is required");
        }
        List<ReviewFinding> findings = store.listFindings(call.review().id());
        ReviewFinding saved;
        boolean insert;
        Optional<String> findingId = Optional.ofNullable(arguments.get("findingId")).filter(JsonNode::isTextual).map(JsonNode::asText);
        ReviewCommentForm.checkOpening(body, findings.stream()
                .filter(finding -> finding.runId().equals(call.run().id()) && finding.state() != ReviewFinding.State.WITHDRAWN && !findingId.equals(Optional.of(finding.id())))
                .map(ReviewFinding::body).collect(toImmutableList()));
        if (findingId.isPresent()) {
            discussionTarget(call, findingId.orElseThrow());
            ReviewFinding existing = findings.stream().filter(finding -> finding.id().equals(findingId.orElseThrow())).findFirst()
                    .orElseThrow(() -> new ReviewInvalidRequestException("findingId: unknown finding " + findingId.orElseThrow()));
            int expected = integer(arguments, "expectedRevision").orElseThrow(() -> new ReviewInvalidRequestException("expectedRevision: required when revising a finding"));
            if (expected != existing.revision()) {
                throw new ReviewConflictException("expectedRevision: the finding is at revision " + existing.revision());
            }
            if (!call.run().active() && (existing.outdated() || !existing.validatedHeadSha().equals(call.run().sourceRevision()))) {
                throw new ReviewConflictException("findingId: reassess this finding in a review of its current head before revising it");
            }
            if (existing.state() == ReviewFinding.State.WITHDRAWN) {
                throw new ReviewConflictException("findingId: the finding was withdrawn");
            }
            if (call.checker() && !existing.runId().equals(call.run().id())) {
                throw new ReviewInvalidRequestException("findingId: the checker revises only findings of this run; validation reassesses carried findings");
            }
            if (wholePullRequest.filter(whole -> whole != existing.anchor().isEmpty()).isPresent()) {
                throw new ReviewInvalidRequestException("scope: a revision keeps the finding's scope; withdraw it and save a new finding to change it");
            }
            ReviewDiffAnchors anchors = ReviewDiffAnchors.of(call.run().diff());
            Optional<ReviewAnchor> updatedAnchor;
            if (arguments.hasNonNull("startAnchor")) {
                if (existing.anchor().isEmpty()) {
                    throw new ReviewInvalidRequestException("startAnchor: a revision keeps the finding's whole-pull-request scope");
                }
                updatedAnchor = Optional.of(anchors.range(text(arguments, "startAnchor", 20),
                        optionalText(arguments, "endAnchor", 20)));
            }
            else {
                if (arguments.hasNonNull("endAnchor")) {
                    throw new ReviewInvalidRequestException("startAnchor: required with endAnchor");
                }
                updatedAnchor = existing.anchor().map(anchor -> anchors.remap(anchor)
                        .orElseThrow(() -> new ReviewInvalidRequestException("startAnchor: the old location no longer maps; read the current diff and supply new anchors")));
            }
            saved = existing.revised(title, body, walkthrough, severity, updatedAnchor, ImmutableList.copyOf(evidence), call.run().sourceRevision(), now());
            insert = false;
        }
        else {
            if (!call.run().active() && call.run().state() != ReviewRun.State.ACCEPTED) {
                throw new ReviewInvalidRequestException("validation: new discussion findings require an accepted review; resume or update the review first");
            }
            Optional<ReviewAnchor> anchor;
            if (wholePullRequest.orElse(false)) {
                if (arguments.hasNonNull("startAnchor") || arguments.hasNonNull("endAnchor")) {
                    throw new ReviewInvalidRequestException("startAnchor: a pull_request finding has no lines; omit the anchors or use scope lines");
                }
                anchor = Optional.empty();
            }
            else {
                anchor = Optional.of(ReviewDiffAnchors.of(call.run().diff()).range(
                        text(arguments, "startAnchor", 20),
                        Optional.ofNullable(arguments.get("endAnchor")).filter(JsonNode::isTextual).map(JsonNode::asText)));
            }
            Optional<ReviewFinding> duplicate = findings.stream()
                    .filter(finding -> finding.state() != ReviewFinding.State.WITHDRAWN && finding.title().equalsIgnoreCase(title) && sameLines(finding.anchor(), anchor))
                    .findFirst();
            if (duplicate.isPresent()) {
                throw new ReviewConflictException((anchor.isPresent() ? "startAnchor" : "scope") + ": finding " + duplicate.orElseThrow().id()
                        + " already reports this " + (anchor.isPresent() ? "at the same lines" : "for the pull request") + "; revise it by findingId instead");
            }
            Instant now = now();
            saved = new ReviewFinding(
                    UUID.randomUUID().toString(),
                    call.review().id(),
                    call.run().id(),
                    findings.size() + 1,
                    title,
                    body,
                    walkthrough,
                    severity,
                    anchor,
                    ImmutableList.copyOf(evidence),
                    1,
                    ReviewFinding.State.OPEN,
                    Optional.empty(),
                    call.run().sourceRevision(),
                    false,
                    0,
                    now,
                    now,
                    ImmutableList.of(),
                    call.run().active() ? ReviewFinding.Origin.AUTOMATIC : ReviewFinding.Origin.DISCUSSION, Optional.empty());
            insert = true;
        }
        ReviewCommentForm.checkWalkthrough(title, saved.anchor().isPresent(), walkthrough);
        if (saved.anchor().isEmpty() && severity.isPresent()) {
            throw new ReviewInvalidRequestException("severity: a defect needs the lines it is in; a pull_request finding is a suggestion or a nit");
        }
        if (body.lines().anyMatch(line -> line.stripLeading().startsWith("```suggestion"))) {
            if (saved.anchor().isEmpty()) {
                throw new ReviewInvalidRequestException("body: a pull_request finding has no lines to replace; give the proposed wording as text");
            }
            if (!saved.anchor().orElseThrow().side().equals("RIGHT")) {
                throw new ReviewInvalidRequestException("startAnchor: a suggestion must replace current RIGHT-side lines, not deleted lines");
            }
            if (body.lines().anyMatch(line -> line.stripLeading().startsWith("```suggestion") && !line.strip().equals("```suggestion"))) {
                throw new ReviewInvalidRequestException("body: use a plain suggestion fence and startAnchor/endAnchor for the exact replacement range");
            }
        }
        Set<String> citedBefore = saved.memories().stream().map(ReviewFinding.MemoryCitation::id).collect(toImmutableSet());
        if (arguments.hasNonNull("memoryIds")) {
            saved = saved.withMemories(citedMemories(call, arguments));
        }
        if (insert) {
            long existing = findings.stream().filter(finding -> finding.runId().equals(call.run().id())).count();
            // The checker saves before the seal, so its bound is the run's capacity rather than the sealed pool.
            int limit = call.run().active() && !call.checker()
                    ? call.run().latestSealedInvestigation().orElseThrow().investigation().orElseThrow().candidates().size() : candidateLimit(call.run());
            if (existing >= limit) {
                throw new ReviewInvalidRequestException("finding: saved findings cannot exceed the candidate capacity; deduplicate shared root causes");
            }
        }
        ObjectNode result = objectMapper.createObjectNode()
                .put("findingId", saved.id())
                .put("label", saved.label())
                .put("revision", saved.revision())
                .put("location", ReviewPrompts.location(saved))
                .put("status", "accepted");
        store.saveFinding(saved, insert, replay.recordedOn(call.run(), result, now()));
        if (call.review().replay().isEmpty()) {
            memoryStore.countCited(saved.memories().stream().map(ReviewFinding.MemoryCitation::id).filter(id -> !citedBefore.contains(id)).collect(toImmutableSet()));
        }
        return result;
    }

    /** The cited memories as the reviewer received them; each must be a memory of the review's workspace. */
    private List<ReviewFinding.MemoryCitation> citedMemories(ReviewToolCall call, ObjectNode arguments)
    {
        List<ReviewFinding.MemoryCitation> cited = new ArrayList<>();
        for (JsonNode value : array(arguments, "memoryIds", MAX_CITED_MEMORIES)) {
            String id = value.asText("");
            Memory memory;
            try {
                memory = memories.get(call.review().workspaceId(), id);
            }
            catch (ResponseStatusException missing) {
                throw new ReviewInvalidRequestException("memoryIds: " + id + " is not a memory of this workspace");
            }
            if (MemoryService.seenBy(call.review().replay(), memory).isEmpty()) {
                throw new ReviewInvalidRequestException("memoryIds: " + id + " is not a memory of this workspace");
            }
            if (cited.stream().noneMatch(citation -> citation.id().equals(id))) {
                cited.add(new ReviewFinding.MemoryCitation(id, memory.text() + " (" + MemoryService.sourceLabel(memory) + ")"));
            }
        }
        return ImmutableList.copyOf(cited);
    }

    /** The checker's own assignment, or one of the few context kinds that read the frozen change and the review's findings. */
    private JsonNode checkerContext(ReviewToolCall call, JsonNode assignment)
    {
        String kind = text(call.arguments(), "kind", 30).toLowerCase(Locale.ROOT);
        if (kind.equals("assignment")) {
            JsonNode own = assignment.deepCopy();
            if (own instanceof ObjectNode node) {
                context.putVoice(call, node);
            }
            return own;
        }
        if (!CHECKER_CONTEXT.contains(kind)) {
            throw new ReviewInvalidRequestException("kind: the checker reads only assignment, " + String.join(", ", CHECKER_CONTEXT));
        }
        return context.getContext(call);
    }

    private JsonNode checkCandidate(ReviewToolCall call, Set<String> batch)
    {
        Replay replay = replay(call);
        if (replay.result().isPresent()) {
            return replay.result().orElseThrow();
        }
        ObjectNode arguments = call.arguments();
        String candidate = text(arguments, "candidate", 10);
        if (!batch.contains(candidate)) {
            throw new ReviewInvalidRequestException("candidate: check only the candidates of your assignment, " + String.join(", ", batch));
        }
        ReviewCandidateCheck.Outcome outcome = choice(arguments, "outcome", ReviewCandidateCheck.Outcome.class, "SUPPORTED, REJECTED, or LEFT");
        List<String> refs = evidenceRefs(call, arguments, "evidenceRefs", MAX_EVIDENCE);
        if (outcome != ReviewCandidateCheck.Outcome.LEFT && refs.isEmpty()) {
            throw new ReviewInvalidRequestException("evidenceRefs: cite the frozen source you read for this verdict");
        }
        Optional<String> findingId = optionalText(arguments, "findingId", 100);
        Optional<Integer> findingRevision = integer(arguments, "findingRevision");
        boolean supported = outcome == ReviewCandidateCheck.Outcome.SUPPORTED;
        if (supported != findingId.isPresent() || supported != findingRevision.isPresent()) {
            throw new ReviewInvalidRequestException("findingId: only SUPPORTED names the finding you saved, with its findingRevision");
        }
        findingId.ifPresent(id -> ReviewValidationPolicy.findingProblem(call.run(), store.findFinding(id), findingRevision, refs).ifPresent(problem -> {
            throw switch (problem) {
                case MISSING_OR_FOREIGN -> new ReviewInvalidRequestException("findingId: must belong to this review");
                case NOT_CURRENT -> new ReviewInvalidRequestException("findingId: the finding must be current and not withdrawn");
                case CHANGED_REVISION -> new ReviewConflictException("findingRevision: the finding is at revision " + store.findFinding(id).orElseThrow().revision());
                case MISSING_EVIDENCE -> new ReviewInvalidRequestException("evidenceRefs: cite every evidence ref the finding cites");
            };
        }));
        ReviewCandidateCheck check = new ReviewCandidateCheck(candidate, outcome, text(arguments, "conclusion", 2000), refs, findingId, findingRevision);
        ObjectNode result = objectMapper.createObjectNode().put("candidate", candidate).put("status", "accepted");
        store.updateRun(replay.recordedOn(call.run().withCheck(check, now()), result, now()));
        return result;
    }

    private JsonNode reply(ReviewToolCall call)
    {
        ObjectNode arguments = call.arguments();
        String target = text(arguments, "target", 200);
        discussionTarget(call, target);
        Replay replay = replay(call);
        if (replay.result().isPresent()) {
            return replay.result().orElseThrow();
        }
        String body = text(arguments, "body", MAX_TEXT);
        // The whole review is one thread; it has no revisions of its own.
        Optional<ReviewFinding> finding = target.equalsIgnoreCase("summary") ? Optional.empty()
                : Optional.of(store.listFindings(call.review().id()).stream().filter(candidate -> candidate.id().equals(target)).findFirst()
                        .orElseThrow(() -> new ReviewInvalidRequestException("target: unknown finding " + target + "; use \"summary\" or a findingId")));
        ReviewMessage message = new ReviewMessage(
                UUID.randomUUID().toString(),
                call.review().id(),
                finding.map(ReviewFinding::id),
                ReviewMessage.Author.AGENT,
                body,
                finding.map(ReviewFinding::revision).orElse(1),
                call.run().id(),
                Optional.empty(),
                Optional.empty(),
                0,
                now(), Optional.empty());
        ObjectNode result = objectMapper.createObjectNode().put("messageId", message.id()).put("status", "accepted");
        store.insertMessage(message, replay.recordedOn(call.run(), result, now()));
        return result;
    }

    private JsonNode withdraw(ReviewToolCall call)
    {
        Replay replay = replay(call);
        if (replay.result().isPresent()) {
            return replay.result().orElseThrow();
        }
        writable(call);
        ObjectNode arguments = call.arguments();
        String findingId = text(arguments, "findingId", 100);
        discussionTarget(call, findingId);
        if (call.run().active()) {
            assigned(call, VALIDATE);
        }
        ReviewFinding finding = store.listFindings(call.review().id()).stream().filter(candidate -> candidate.id().equals(findingId)).findFirst()
                .orElseThrow(() -> new ReviewInvalidRequestException("findingId: unknown finding " + findingId));
        int expected = integer(arguments, "expectedRevision").orElseThrow(() -> new ReviewInvalidRequestException("expectedRevision: required"));
        if (expected != finding.revision()) {
            throw new ReviewConflictException("expectedRevision: the finding is at revision " + finding.revision());
        }
        String explanation = text(arguments, "explanation", 2000);
        List<String> refs = call.run().active() || arguments.has("evidenceRefs") ? evidenceRefs(call, arguments, "evidenceRefs", MAX_EVIDENCE) : ImmutableList.of();
        if (call.run().active() && refs.isEmpty()) {
            throw new ReviewInvalidRequestException("evidenceRefs: cite current evidence for withdrawing the finding");
        }
        Instant now = now();
        // A user's local resolution stands; the withdrawal then lives in the discussion, not the state.
        ReviewFinding updated = finding.state() == ReviewFinding.State.OPEN ? finding.withState(ReviewFinding.State.WITHDRAWN, Optional.of(explanation), now) : finding;
        ReviewMessage message = new ReviewMessage(UUID.randomUUID().toString(), call.review().id(), Optional.of(finding.id()), ReviewMessage.Author.AGENT,
                "Withdrawn: " + explanation + (refs.isEmpty() ? "" : "\n\nEvidence: " + String.join(", ", refs)),
                finding.revision(), call.run().id(), Optional.empty(), Optional.empty(), 0, now, Optional.empty());
        ObjectNode result = objectMapper.createObjectNode().put("findingId", finding.id()).put("state", updated.state().name()).put("status", "accepted");
        store.withdrawFinding(updated, message, replay.recordedOn(call.run(), result, now));
        return result;
    }

    private JsonNode finish(ReviewToolCall call)
    {
        Replay replay = replay(call);
        if (replay.result().isPresent()) {
            return replay.result().orElseThrow();
        }
        writable(call);
        ObjectNode arguments = call.arguments();
        JsonNode complete = arguments.get("complete");
        if (complete == null || !complete.isBoolean()) {
            throw new ReviewInvalidRequestException("complete: required boolean");
        }
        List<String> omissions = strings(arguments, "omissions", 50, 500);
        if (complete.asBoolean() && !omissions.isEmpty()) {
            throw new ReviewInvalidRequestException("complete: a complete review cannot list omissions");
        }
        if (!complete.asBoolean() && omissions.isEmpty()) {
            throw new ReviewInvalidRequestException("omissions: explain unreviewed scope or candidates awaiting evidence; an UNRESOLVED conclusion names its own limit, "
                    + "and unavailable checks alone belong in warnings");
        }
        ReviewStep step = call.step().filter(value -> call.run().active())
                .orElseThrow(() -> new ReviewInvalidRequestException("validation: only the assigned review turn can report completion"));
        List<String> warnings = arguments.has("warnings") ? warnings(call, arguments) : ImmutableList.of();
        ReviewCoverage coverage = new ReviewCoverage(complete.asBoolean(), omissions, warnings, now());
        ObjectNode result = objectMapper.createObjectNode().put("status", "accepted").put("next", "End this turn; Shifting decides the next assignment");
        // An inaccessible initial scope can stop without inventing an investigation or a validation result.
        int maxCandidates = candidateLimit(call.run());
        if (step.kind() != VALIDATE) {
            if (complete.asBoolean() || !array(arguments, "validations", maxCandidates).isEmpty()) {
                throw new ReviewInvalidRequestException("validation: finish investigation before submitting a validated report");
            }
            store.updateRun(replay.recordedOn(call.run().withCoverage(coverage, now()), result, now()));
            return result;
        }
        int investigationStep = integer(arguments, "investigationStep")
                .orElseThrow(() -> new ReviewInvalidRequestException("investigationStep: required from assignment context"));
        if (investigationStep != investigationStep(call.run())) {
            throw new ReviewConflictException("investigationStep: the report must validate investigation " + investigationStep(call.run()));
        }
        ReviewInvestigation investigation = call.run().latestSealedInvestigation().orElseThrow().investigation().orElseThrow();
        List<ReviewCandidate> newCandidates = arguments.has("newCandidates") ? candidates(call, "newCandidates", investigation.candidates()) : ImmutableList.of();
        int candidateCount = investigation.candidates().size() + newCandidates.size();
        if (candidateCount > maxCandidates) {
            throw new ReviewInvalidRequestException("newCandidates: at most " + maxCandidates + " total candidates, including capacity for carried findings");
        }
        boolean evidenceRoundRemains = ReviewValidationPolicy.evidenceRoundsRemaining(call.run()) > 0;
        List<ReviewCandidateValidation> validations = new ArrayList<>();
        Set<Integer> candidates = new HashSet<>();
        Set<String> retained = new HashSet<>();
        for (JsonNode item : array(arguments, "validations", maxCandidates)) {
            int candidate = integer(item, "candidate").orElseThrow(() -> new ReviewInvalidRequestException("candidate: required positive number"));
            if (candidate > candidateCount || !candidates.add(candidate)) {
                throw new ReviewInvalidRequestException("validations: include each investigation candidate once, using its one-based number");
            }
            ReviewCandidateValidation.Outcome outcome = choice(item, "outcome", ReviewCandidateValidation.Outcome.class, "SUPPORTED, REJECTED, NEEDS_EVIDENCE, or UNRESOLVED");
            if (ReviewValidationPolicy.settlesNewCandidate(call.run(), investigation, candidate, outcome)) {
                throw new ReviewInvalidRequestException(evidenceRoundRemains ? "newCandidates: new hypotheses require NEEDS_EVIDENCE so Shifting can assign investigation"
                        : "newCandidates: no evidence round remains, so a new hypothesis is UNRESOLVED, its conclusion naming what could not be checked");
            }
            if (outcome == NEEDS_EVIDENCE && !evidenceRoundRemains) {
                throw new ReviewInvalidRequestException("outcome: no evidence round remains; assess a candidate the evidence at hand cannot settle as UNRESOLVED, "
                        + "its conclusion naming what could not be checked and why");
            }
            List<String> refs = evidenceRefs(call, item, "evidenceRefs", MAX_EVIDENCE);
            if (outcome != UNRESOLVED && refs.isEmpty()) {
                throw new ReviewInvalidRequestException("evidenceRefs: cite the evidence supporting the verdict or identifying the remaining gap");
            }
            Optional<String> findingId = optionalText(item, "findingId", 100);
            Optional<Integer> findingRevision = integer(item, "findingRevision");
            if ((outcome == SUPPORTED) != findingId.isPresent() || (outcome == SUPPORTED) != findingRevision.isPresent()) {
                throw new ReviewInvalidRequestException("findingId: only SUPPORTED requires both findingId and findingRevision");
            }
            if (outcome == SUPPORTED && ReviewValidationPolicy.changesCarriedFinding(investigation, candidate, findingId)) {
                throw new ReviewInvalidRequestException("findingId: a carried hypothesis must assess its original finding");
            }
            findingId.ifPresent(id -> {
                Optional<ReviewFinding> finding = store.findFinding(id);
                ReviewValidationPolicy.findingProblem(call.run(), finding, findingRevision, refs).ifPresent(problem -> {
                    throw switch (problem) {
                        case MISSING_OR_FOREIGN -> new ReviewInvalidRequestException("findingId: must belong to this review");
                        case NOT_CURRENT -> new ReviewInvalidRequestException("findingId: supported findings must be current and not withdrawn");
                        case CHANGED_REVISION -> new ReviewConflictException("findingRevision: reassess the current finding revision " + finding.orElseThrow().revision());
                        case MISSING_EVIDENCE -> new ReviewInvalidRequestException("evidenceRefs: assess all evidence cited by the supported finding");
                    };
                });
                retained.add(id);
            });
            Optional<ReviewEvidenceRequest> request = Optional.empty();
            if (outcome == NEEDS_EVIDENCE) {
                JsonNode value = item.path("request");
                request = Optional.of(new ReviewEvidenceRequest(text(value, "question", 2000), text(value, "check", 2000), text(value, "resolvesWhen", 2000)));
            }
            else if (item.hasNonNull("request")) {
                throw new ReviewInvalidRequestException("request: only NEEDS_EVIDENCE may request another check");
            }
            if (complete.asBoolean() && outcome == NEEDS_EVIDENCE) {
                throw new ReviewInvalidRequestException("complete: candidates awaiting evidence require complete=false and explicit omissions");
            }
            Optional<Reason> reason = outcome == REJECTED ? Optional.of(choice(item, "reason", Reason.class, String.join(", ", REJECTION_REASONS))) : Optional.empty();
            Optional<Integer> sameAs = reason.filter(REPEAT::equals).map(_ -> integer(item, "sameAs").filter(number -> number <= candidateCount)
                    .orElseThrow(() -> new ReviewInvalidRequestException("sameAs: a REPEAT names the candidate that says the same")));
            Optional<ReviewAside> aside = Optional.empty();
            if (item.hasNonNull("aside")) {
                if (reason.filter(Reason::holds).isEmpty()) {
                    throw new ReviewInvalidRequestException("aside: only a REJECTED candidate whose reason says that the claim holds is set aside");
                }
                JsonNode value = item.path("aside");
                Optional<String> startAnchor = optionalText(value, "startAnchor", 20);
                Optional<String> endAnchor = optionalText(value, "endAnchor", 20);
                if (startAnchor.isEmpty() && endAnchor.isPresent()) {
                    throw new ReviewInvalidRequestException("startAnchor: required with endAnchor");
                }
                aside = Optional.of(new ReviewAside(startAnchor.map(start -> ReviewDiffAnchors.of(call.run().diff()).range(start, endAnchor)),
                        text(value, "comment", 1000), text(value, "why", 300)));
            }
            validations.add(new ReviewCandidateValidation(candidate, outcome, text(item, "conclusion", 2000), refs,
                    text(item, "counterevidence", 2000), findingId, findingRevision, request, reason, sameAs, aside));
        }
        if (validations.size() != candidateCount) {
            throw new ReviewInvalidRequestException("validations: assess every candidate, including rejected and unresolved hypotheses; this report holds "
                    + candidateCount + ", listed across the pages of review_get_context kind investigation");
        }
        List<String> selected = strings(arguments, "selectedFindingIds", ReviewValidation.MAX_SELECTED, 100);
        if (selected.stream().distinct().count() != selected.size()) {
            throw new ReviewInvalidRequestException("selectedFindingIds: select each finding once");
        }
        int questions = 0;
        for (String id : selected) {
            ReviewFinding finding = store.findFinding(id).filter(value -> value.reviewId().equals(call.review().id()))
                    .orElseThrow(() -> new ReviewInvalidRequestException("selectedFindingIds: unknown finding"));
            if (!ReviewValidationPolicy.supportedSelection(call.run(), finding, validations)) {
                throw new ReviewInvalidRequestException("selectedFindingIds: select only current-run automatic findings supported at their current revision");
            }
            // The title is all that marks a finding as a question.
            questions += finding.title().strip().regionMatches(true, 0, "Question:", 0, 9) ? 1 : 0;
        }
        if (questions > MAX_SELECTED_QUESTIONS) {
            throw new ReviewInvalidRequestException("selectedFindingIds: at most " + MAX_SELECTED_QUESTIONS + " selected findings may be questions, and " + questions
                    + " are. Revise a question that shows a consequence into a defect or a suggestion that says what should change, "
                    + "or leave it unselected; it stays supported");
        }
        requirePointsKept(investigation.candidates(), call.run().checks(), validations, selected.size() == ReviewValidation.MAX_SELECTED);
        String selectionExplanation = text(arguments, "selectionExplanation", 2000);
        ThreadVerdicts judged = threadVerdicts(call, complete.asBoolean());
        List<ReviewThreadVerdict> threadVerdicts = judged.verdicts();
        if (complete.asBoolean()) {
            List<ReviewFinding> findings = store.listFindings(call.review().id());
            if (!ReviewValidationPolicy.carriesOpenFindings(call.run(), investigation.candidates(), findings)) {
                throw new ReviewInvalidRequestException("validations: an open carried finding needs a structured hypothesis; request its investigation");
            }
            if (!investigation.completePerspectives()) {
                throw new ReviewInvalidRequestException("perspectives: complete review requires all perspectives without blocked assessments");
            }
            if (!investigation.reviewedFiles().containsAll(context.requiredFiles(call))) {
                throw new ReviewInvalidRequestException("reviewedFiles: account for every required changed file or finish with complete=false and omissions");
            }
            if (!ReviewValidationPolicy.supportsOpenFindings(call.run(), retained, findings)) {
                throw new ReviewInvalidRequestException("validations: assess every open finding, including carried findings, as supported or withdraw it with current evidence");
            }
        }
        ReviewValidation validation = new ReviewValidation(investigationStep, validations, coverage, newCandidates, selected, selectionExplanation, threadVerdicts,
                readiness(arguments));
        ReviewRun run = call.run().withInvestigation(investigation.withValidations(validations), now()).replaceCurrentStep(step.withValidation(validation), now());
        if (validations.stream().noneMatch(value -> value.outcome() == NEEDS_EVIDENCE)) {
            run = run.withCoverage(coverage, now());
        }
        store.updateRun(replay.recordedOn(run, result, now()));
        answerPostedFindings(call, judged);
        return result;
    }

    /**
     * Validation is the investigation's own session and undervalues what the others saw, so on its own it drops a claim that holds only when nobody
     * else raised it. One that two readers said yes to becomes a finding, or is set aside once the selection is full, and one that only the second
     * reader raised is set aside. Every such claim is named at once, since each refusal costs the agent a whole report.
     */
    private static void requirePointsKept(List<ReviewCandidate> candidates, List<ReviewCandidateCheck> checks, List<ReviewCandidateValidation> validations, boolean full)
    {
        Map<Integer, Integer> sameAs = validations.stream().filter(value -> value.sameAs().isPresent())
                .collect(toImmutableMap(ReviewCandidateValidation::candidate, value -> value.sameAs().orElseThrow()));
        if (sameAs.keySet().stream().anyMatch(candidate -> ReviewValidationPolicy.original(candidate, sameAs).isEmpty())) {
            throw new ReviewInvalidRequestException("sameAs: candidates that only repeat each other lose the claim; assess one of them on its own");
        }
        SetMultimap<Integer, Reader> readers = ReviewValidationPolicy.readers(candidates, checks, sameAs);
        List<String> outvoted = new ArrayList<>();
        List<String> unseen = new ArrayList<>();
        for (ReviewCandidateValidation validation : validations) {
            Set<Reader> raised = readers.get(validation.candidate());
            if (validation.reason().filter(Reason::holds).isEmpty() || raised.equals(ImmutableSet.of(Reader.INVESTIGATION))) {
                continue;
            }
            if (raised.size() > 1 && !full) {
                outvoted.add(Integer.toString(validation.candidate()));
            }
            else if (validation.aside().isEmpty()) {
                unseen.add(Integer.toString(validation.candidate()));
            }
        }
        if (!outvoted.isEmpty() || !unseen.isEmpty()) {
            throw new ReviewInvalidRequestException("validations: these claims hold, so they are not dropped."
                    + (outvoted.isEmpty() ? "" : " Two readers said yes to candidates " + String.join(", ", outvoted)
                            + ": save each as a Low defect or a nit and report it SUPPORTED, or reject it as WRONG with what disproves it.")
                    + (unseen.isEmpty() ? "" : " The user has not seen candidates " + String.join(", ", unseen) + ": give each an aside with the comment it would be."));
        }
    }

    /** The schema asks for it; a report without one is still kept, and its merge verdict then cannot be Ready. */
    private static Optional<ReviewReadiness> readiness(JsonNode arguments)
    {
        JsonNode value = arguments.path("readiness");
        if (value.isMissingNode() || value.isNull()) {
            return Optional.empty();
        }
        return Optional.of(new ReviewReadiness(choice(value, "judgment", ReviewReadiness.Judgment.class, "READY or RISKY"), text(value, "reason", MAX_READINESS_REASON)));
    }

    /**
     * Keeps, on each finding whose posted text opened one of the judged threads, what this report concluded about that thread, so
     * later reviews learn whether authors act on such findings.
     */
    private void answerPostedFindings(ReviewToolCall call, ThreadVerdicts judged)
    {
        for (ReviewThreadVerdict verdict : judged.verdicts()) {
            Optional<ReviewFinding> posted = Optional.ofNullable(judged.findings().get(verdict.threadId())).flatMap(store::findFinding)
                    .filter(finding -> finding.reviewId().equals(call.review().id()) && !finding.threadVerdict().equals(Optional.of(verdict.verdict())));
            try {
                posted.ifPresent(finding -> store.updateFinding(finding.withThreadVerdict(verdict.verdict())));
            }
            catch (ReviewConflictException changed) {
                // The user changed the finding meanwhile. The report is already stored, and the next review judges the thread again.
                log.debug("Finding {} changed while its thread verdict was kept", posted.orElseThrow().id(), changed);
            }
        }
    }

    /**
     * @param findings the finding whose posted text opened a judged thread, by thread id
     */
    private record ThreadVerdicts(List<ReviewThreadVerdict> verdicts, Map<String, String> findings)
    {
        static final ThreadVerdicts NONE = new ThreadVerdicts(ImmutableList.of(), ImmutableMap.of());
    }

    /**
     * The verdicts this report gives on the threads the user started, each stored with its thread's place and opening words.
     * A complete review owes one for every thread Shifting lists; when the pull request cannot be read, none can be checked or kept.
     */
    private ThreadVerdicts threadVerdicts(ReviewToolCall call, boolean complete)
    {
        List<JsonNode> items = call.arguments().has("threadVerdicts") ? array(call.arguments(), "threadVerdicts", ReviewOwnThreads.MAX_THREADS) : ImmutableList.of();
        if (items.isEmpty() && !complete) {
            return ThreadVerdicts.NONE;
        }
        List<ReviewOwnThreads.Thread> threads;
        try {
            threads = context.ownThreads(call).map(ReviewContextReader.OwnThreads::listed).orElse(ImmutableList.of());
        }
        catch (RuntimeException unreadable) {
            if (items.isEmpty()) {
                return ThreadVerdicts.NONE;
            }
            throw new ReviewInvalidRequestException("threadVerdicts: the pull request's threads cannot be read now, so no verdict can be recorded; omit them");
        }
        Map<String, ReviewThreadVerdict> verdicts = new LinkedHashMap<>();
        for (JsonNode item : items) {
            String id = text(item, "threadId", 30);
            ReviewOwnThreads.Thread thread = threads.stream().filter(value -> value.id().equals(id)).findFirst()
                    .orElseThrow(() -> new ReviewInvalidRequestException("threadVerdicts: " + id
                            + " is not a thread the user started; use the ids from review_get_context kind own_threads"));
            ReviewThreadVerdict.Verdict verdict = choice(item, "verdict", ReviewThreadVerdict.Verdict.class, "ADDRESSED, PARTLY_ADDRESSED, NOT_ADDRESSED, or AWAITING_REPLY");
            List<String> refs = evidenceRefs(call, item, "evidenceRefs", MAX_EVIDENCE);
            if (refs.isEmpty()) {
                throw new ReviewInvalidRequestException("threadVerdicts: cite what was read for thread " + id
                        + ", such as its review_get_context kind thread ref and the current source");
            }
            if (verdicts.put(id, new ReviewThreadVerdict(id, verdict, text(item, "explanation", MAX_VERDICT_EXPLANATION), refs,
                    thread.path(), thread.line(), thread.opening(), thread.resolved())) != null) {
                throw new ReviewInvalidRequestException("threadVerdicts: give thread " + id + " one verdict");
            }
        }
        List<String> missing = threads.stream().map(ReviewOwnThreads.Thread::id).filter(id -> !verdicts.containsKey(id)).collect(toImmutableList());
        if (complete && !missing.isEmpty()) {
            throw new ReviewInvalidRequestException("threadVerdicts: a complete review gives a verdict for every thread the user started; missing "
                    + String.join(", ", missing) + ". Read review_get_context kind own_threads");
        }
        return new ThreadVerdicts(ImmutableList.copyOf(verdicts.values()), threads.stream().filter(thread -> thread.findingId().isPresent())
                .collect(toImmutableMap(ReviewOwnThreads.Thread::id, thread -> thread.findingId().orElseThrow())));
    }

    private static boolean sameLines(Optional<ReviewAnchor> first, Optional<ReviewAnchor> second)
    {
        if (first.isEmpty() || second.isEmpty()) {
            return first.isEmpty() && second.isEmpty();
        }
        ReviewAnchor left = first.orElseThrow();
        ReviewAnchor right = second.orElseThrow();
        return left.path().equals(right.path()) && left.side().equals(right.side()) && left.startLine() == right.startLine() && left.endLine() == right.endLine();
    }

    /** A warning reports a check that was run and stopped, so it cites the captured output of that command; the refs stay visible in its text. */
    private static List<String> warnings(ReviewToolCall call, JsonNode arguments)
    {
        ImmutableList.Builder<String> warnings = ImmutableList.builder();
        for (JsonNode item : array(arguments, "warnings", 50)) {
            if (!item.isObject() || !item.path("evidenceRefs").isArray()) {
                throw new ReviewInvalidRequestException("warnings: each warning is an object with text and evidenceRefs");
            }
            String text = text(item, "text", 500);
            List<String> refs = evidenceRefs(call, item, "evidenceRefs", MAX_EVIDENCE);
            if (refs.stream().noneMatch(ref -> call.run().evidence().get(ref).source().startsWith(COMMAND_EVIDENCE_SOURCE))) {
                throw new ReviewInvalidRequestException("warnings: cite the captured output of the command that was run and stopped; "
                        + "run the check, then read review_get_context kind command_output for its evidence ref");
            }
            warnings.add(text + " (" + String.join(", ", refs) + ")");
        }
        return warnings.build();
    }

    private static int investigationStep(ReviewRun run)
    {
        return run.latestSealedInvestigation().orElseThrow().number();
    }

    private static void writable(ReviewToolCall call)
    {
        if (call.step().filter(ReviewStep::sealed).isPresent() || (call.run().active() && call.run().coverage().isPresent())) {
            throw new ReviewConflictException("assignment: the result is sealed; end this turn and wait for Shifting");
        }
        if (call.run().active() && call.step().isEmpty()) {
            throw new ReviewConflictException("assignment: this discussion cannot change the running review report");
        }
    }

    private static ReviewStep assigned(ReviewToolCall call, ReviewStep.Kind... kinds)
    {
        writable(call);
        return call.step().filter(step -> call.run().active() && Arrays.asList(kinds).contains(step.kind()))
                .orElseThrow(() -> new ReviewInvalidRequestException("validation: this tool is unavailable for the current assignment"));
    }

    private static void discussionTarget(ReviewToolCall call, String target)
    {
        if (call.discussion().isEmpty() && target.equalsIgnoreCase("summary")) {
            throw new ReviewInvalidRequestException("target: summary replies require a question about the whole review; use review_save_finding for findings or answer in chat");
        }
        call.discussion().ifPresent(message -> {
            String expected = message.findingId().orElse("summary");
            if (!expected.equals(target)) {
                throw new ReviewInvalidRequestException("target: this discussion is assigned to " + expected);
            }
        });
    }

    private static void requireChangeMap(ReviewToolCall call, String changeMap, List<String> refs)
    {
        if (changeMap.isBlank()) {
            throw new ReviewInvalidRequestException("changeMap: save a source-backed map-only checkpoint before recording candidates or perspective assessments");
        }
        for (String ref : refs) {
            ReviewEvidence evidence = call.run().evidence().get(ref);
            if (evidence != null && evidence.provenance().startsWith(FROZEN_SOURCE_PROVENANCE)) {
                return;
            }
        }
        throw new ReviewInvalidRequestException("contextEvidenceRefs: cite review_get_context kind source from this run; metadata or discussion alone is insufficient");
    }

    private static List<String> evidenceRefs(ReviewToolCall call, JsonNode arguments, String field, int maximum)
    {
        List<String> refs = strings(arguments, field, maximum, MAX_EVIDENCE_REF);
        if (refs.stream().distinct().count() != refs.size() || refs.stream().anyMatch(ref -> !call.run().evidence().containsKey(ref))) {
            throw new ReviewInvalidRequestException(field + ": use distinct evidence refs returned in this run");
        }
        return refs;
    }

    // ---- helpers ----

    private int candidateLimit(ReviewRun run)
    {
        return candidateLimit(store, run);
    }

    /** The most candidates a run may hold: the cap on new hypotheses plus room for every finding carried from an earlier run. */
    static int candidateLimit(AgentReviewStore store, ReviewRun run)
    {
        // Count every prior-origin finding so resolution or withdrawal cannot shrink this run's capacity.
        return MAX_CANDIDATES + (int) store.listFindings(run.reviewId()).stream().filter(finding -> !finding.runId().equals(run.id())).count();
    }

    private Replay replay(ReviewToolCall call)
    {
        String operationKey = text(call.arguments(), "operationKey", MAX_KEY);
        String scope = call.checker() ? "review-check:" + call.run().id() + ":" : call.step().map(step -> "review-step:" + call.run().id() + ":" + step.number() + ":").orElse("");
        String key = scope + call.tool() + ":" + operationKey;
        String digest = Hashing.sha256().hashString(canonical(call.arguments()), StandardCharsets.UTF_8).toString();
        ReviewOperation stored = call.run().operations().get(key);
        if (stored == null) {
            return new Replay(key, digest, Optional.empty());
        }
        if (!stored.payloadDigest().equals(digest)) {
            throw new ReviewConflictException("operationKey: " + operationKey + " was already used with different content; choose a new key for a new write");
        }
        try {
            return new Replay(key, digest, Optional.of(objectMapper.readTree(stored.result())));
        }
        catch (JsonProcessingException e) {
            throw new ReviewConflictException("operationKey: stored result is unreadable");
        }
    }

    private String canonical(JsonNode node)
    {
        try {
            return objectMapper.writer().with(JsonNodeFeature.WRITE_PROPERTIES_SORTED).writeValueAsString(node);
        }
        catch (JsonProcessingException e) {
            throw new UncheckedIOException(e);
        }
    }

    private Instant now()
    {
        return Instant.now(clock);
    }

    private record Replay(String key, String digest, Optional<JsonNode> result)
    {
        /** The run with this call's result stored under its key, so a retry returns it instead of writing again. */
        ReviewRun recordedOn(ReviewRun run, JsonNode result, Instant now)
        {
            return run.withOperation(key, new ReviewOperation(digest, result.toString()), now);
        }
    }
}
