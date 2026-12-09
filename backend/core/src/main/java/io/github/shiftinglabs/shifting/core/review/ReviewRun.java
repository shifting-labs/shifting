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
package io.github.shiftinglabs.shifting.core.review;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.shifting.core.domain.DiffFile;
import lombok.AccessLevel;
import lombok.Builder;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static com.google.common.base.Preconditions.checkArgument;
import static java.util.Objects.requireNonNull;

/**
 * One attempt to review one frozen head. The diff is frozen with the run so anchors and snapshots keep
 * resolving after the pull request cache moves on.
 *
 * @param turnIds the review-request turns Shifting started for this run, in order; the transcript
 *        labels their input as Shifting's, not the user's
 * @param operations replay results by assignment, tool and operation key, committed with the write they name
 * @param evidence retained source excerpts by reference
 * @param checks the checker's verdicts on candidates, one per candidate, given while the investigation runs
 * @param helperTokens what the run's second reader and checker sessions used; they are not turns of the review's task, so its
 *        totals leave them out
 */
@Builder(builderClassName = "Draft", builderMethodName = "", toBuilder = true, access = AccessLevel.PRIVATE)
public record ReviewRun(
        String id,
        String reviewId,
        int ordinal,
        Scope scope,
        String baseRef,
        String baseSha,
        String mergeBaseSha,
        String headSha,
        Optional<String> worktreeTreeSha,
        Optional<String> priorHeadSha,
        List<ReviewCommit> commits,
        List<DiffFile> diff,
        List<String> turnIds,
        State state,
        Optional<ReviewCoverage> coverage,
        Optional<ReviewInvestigation> investigation,
        List<ReviewStep> steps,
        boolean completionRepairUsed,
        Map<String, ReviewOperation> operations,
        Map<String, ReviewEvidence> evidence,
        List<ReviewCandidateCheck> checks,
        ReviewTokens helperTokens,
        Optional<String> outcome,
        long version,
        Instant createdAt,
        Instant updatedAt,
        Optional<Instant> endedAt)
{
    /** A run whose helper sessions have used nothing yet. */
    public ReviewRun(String id, String reviewId, int ordinal, Scope scope, String baseRef, String baseSha, String mergeBaseSha, String headSha,
            Optional<String> worktreeTreeSha, Optional<String> priorHeadSha, List<ReviewCommit> commits, List<DiffFile> diff, List<String> turnIds, State state,
            Optional<ReviewCoverage> coverage, Optional<ReviewInvestigation> investigation, List<ReviewStep> steps, boolean completionRepairUsed,
            Map<String, ReviewOperation> operations, Map<String, ReviewEvidence> evidence, List<ReviewCandidateCheck> checks, Optional<String> outcome, long version,
            Instant createdAt, Instant updatedAt, Optional<Instant> endedAt)
    {
        this(id, reviewId, ordinal, scope, baseRef, baseSha, mergeBaseSha, headSha, worktreeTreeSha, priorHeadSha, commits, diff, turnIds, state, coverage,
                investigation, steps, completionRepairUsed, operations, evidence, checks, ReviewTokens.NONE, outcome, version, createdAt, updatedAt, endedAt);
    }

    public ReviewRun
    {
        requireNonNull(id, "id is null");
        requireNonNull(reviewId, "reviewId is null");
        checkArgument(ordinal > 0, "ordinal is not positive");
        requireNonNull(scope, "scope is null");
        requireNonNull(baseRef, "baseRef is null");
        requireNonNull(baseSha, "baseSha is null");
        requireNonNull(mergeBaseSha, "mergeBaseSha is null");
        requireNonNull(headSha, "headSha is null");
        requireNonNull(worktreeTreeSha, "worktreeTreeSha is null");
        requireNonNull(priorHeadSha, "priorHeadSha is null");
        commits = ImmutableList.copyOf(commits);
        diff = ImmutableList.copyOf(diff);
        turnIds = ImmutableList.copyOf(turnIds);
        requireNonNull(state, "state is null");
        requireNonNull(coverage, "coverage is null");
        requireNonNull(investigation, "investigation is null");
        steps = ImmutableList.copyOf(steps);
        for (int index = 0; index < steps.size(); index++) {
            checkArgument(steps.get(index).number() == index + 1, "step numbers must be consecutive");
        }
        operations = ImmutableMap.copyOf(operations);
        evidence = ImmutableMap.copyOf(evidence);
        checks = ImmutableList.copyOf(checks);
        checkArgument(checks.stream().map(ReviewCandidateCheck::candidate).distinct().count() == checks.size(), "a candidate has more than one check");
        requireNonNull(helperTokens, "helperTokens is null");
        requireNonNull(outcome, "outcome is null");
        checkArgument(version >= 0, "version is negative");
        requireNonNull(createdAt, "createdAt is null");
        requireNonNull(updatedAt, "updatedAt is null");
        requireNonNull(endedAt, "endedAt is null");
        checkArgument(state.terminal() == endedAt.isPresent(), "endedAt and state disagree");
    }

    /** Git tree for local edits, or the committed head for a clean review. */
    public String sourceRevision()
    {
        return worktreeTreeSha.orElse(headSha);
    }

    public boolean active()
    {
        return !state.terminal();
    }

    /** A run a released version saved that only explained the change. Nothing starts one; readers of findings skip it. */
    public boolean explanationOnly()
    {
        return !steps.isEmpty() && steps.getFirst().kind() == ReviewStep.Kind.EXPLAIN;
    }

    public ReviewRun withVersion(long updatedVersion)
    {
        return toBuilder().version(updatedVersion).build();
    }

    public ReviewRun withTurn(String turnId, Instant now)
    {
        List<String> nextTurnIds = ImmutableList.<String>builder().addAll(turnIds).add(turnId).build();
        return toBuilder().turnIds(nextTurnIds).updatedAt(now).build();
    }

    public ReviewRun withCoverage(ReviewCoverage updatedCoverage, Instant now)
    {
        return toBuilder().coverage(Optional.of(updatedCoverage)).updatedAt(now).build();
    }

    public ReviewRun withInvestigation(ReviewInvestigation updatedInvestigation, Instant now)
    {
        return toBuilder().investigation(Optional.of(updatedInvestigation)).updatedAt(now).build();
    }

    /** The immutable report and its assignment number must always be read together. */
    public Optional<ReviewStep> latestSealedInvestigation()
    {
        return steps.stream().filter(step -> step.investigation().isPresent()).reduce((first, last) -> last);
    }

    public Optional<ReviewStep> currentStep()
    {
        return steps.isEmpty() ? Optional.empty() : Optional.of(steps.getLast());
    }

    public ReviewRun withStep(ReviewStep step, Instant now)
    {
        checkArgument(step.number() == steps.size() + 1, "next step number must be consecutive");
        List<ReviewStep> next = ImmutableList.<ReviewStep>builder().addAll(steps).add(step).build();
        return toBuilder().coverage(Optional.empty()).steps(next).updatedAt(now).build();
    }

    public ReviewRun replaceCurrentStep(ReviewStep step, Instant now)
    {
        checkArgument(!steps.isEmpty() && step.number() == steps.size(), "only the current step can be replaced");
        List<ReviewStep> next = ImmutableList.<ReviewStep>builder().addAll(steps.subList(0, steps.size() - 1)).add(step).build();
        return toBuilder().steps(next).updatedAt(now).build();
    }

    public ReviewRun withOperation(String key, ReviewOperation operation, Instant now)
    {
        Map<String, ReviewOperation> nextOperations = ImmutableMap.<String, ReviewOperation>builder().putAll(operations).put(key, operation).buildOrThrow();
        return toBuilder().operations(nextOperations).updatedAt(now).build();
    }

    public ReviewRun withEvidence(String ref, ReviewEvidence item, Instant now)
    {
        Map<String, ReviewEvidence> nextEvidence = ImmutableMap.<String, ReviewEvidence>builder().putAll(evidence).put(ref, item).buildOrThrow();
        return toBuilder().evidence(nextEvidence).updatedAt(now).build();
    }

    /** The run with this verdict in place of any earlier one on the same candidate. */
    public ReviewRun withCheck(ReviewCandidateCheck check, Instant now)
    {
        List<ReviewCandidateCheck> next = ImmutableList.<ReviewCandidateCheck>builder()
                .addAll(checks.stream().filter(value -> !value.candidate().equals(check.candidate())).iterator()).add(check).build();
        return withChecks(next, now);
    }

    public ReviewRun withChecks(List<ReviewCandidateCheck> updatedChecks, Instant now)
    {
        return toBuilder().checks(updatedChecks).updatedAt(now).build();
    }

    /** The run with a helper session's tokens added; when the run was last changed stays as it was, since the review itself did not move. */
    public ReviewRun withHelperTokensAdded(ReviewTokens used)
    {
        return toBuilder().helperTokens(helperTokens.plus(used)).build();
    }

    public ReviewRun withCompletionRepairUsed(Instant now)
    {
        return toBuilder().completionRepairUsed(true).updatedAt(now).build();
    }

    public ReviewRun ended(State terminalState, Optional<String> terminalOutcome, Instant now)
    {
        checkArgument(terminalState.terminal(), "state is not terminal");
        return toBuilder().state(terminalState).outcome(terminalOutcome).updatedAt(now).endedAt(Optional.of(now)).build();
    }

    public enum Scope
    {
        FULL,
        INCREMENTAL,
        /** Only the consecutive commits the user chose, judged at the frozen head; they are the run's commits. */
        COMMITS
    }

    public enum State
    {
        RUNNING,
        /** The assigned report was recorded and every contributing turn settled successfully. */
        ACCEPTED,
        /** Turns settled without a valid report, or the report was refused and the repair budget is spent. */
        INCOMPLETE,
        /** The user stopped the run; what was saved stays provisional. */
        STOPPED, FAILED;

        public boolean terminal()
        {
            return this != RUNNING;
        }
    }
}
