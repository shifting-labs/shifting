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

import com.google.common.collect.ImmutableSetMultimap;
import com.google.common.collect.SetMultimap;
import io.github.shiftinglabs.shifting.core.review.ReviewCandidate;
import io.github.shiftinglabs.shifting.core.review.ReviewCandidateCheck;
import io.github.shiftinglabs.shifting.core.review.ReviewCandidateValidation;
import io.github.shiftinglabs.shifting.core.review.ReviewEvidence;
import io.github.shiftinglabs.shifting.core.review.ReviewFinding;
import io.github.shiftinglabs.shifting.core.review.ReviewInvestigation;
import io.github.shiftinglabs.shifting.core.review.ReviewRun;
import io.github.shiftinglabs.shifting.core.review.ReviewStep;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static io.github.shiftinglabs.shifting.core.review.ReviewCandidateValidation.Outcome.NEEDS_EVIDENCE;
import static io.github.shiftinglabs.shifting.core.review.ReviewCandidateValidation.Outcome.UNRESOLVED;

/** Evaluated against fresh findings both when a report is submitted and when its turn finishes. */
final class ReviewValidationPolicy
{
    private ReviewValidationPolicy() {}

    static Optional<FindingProblem> findingProblem(ReviewRun run, Optional<ReviewFinding> finding, Optional<Integer> revision, List<String> evidenceRefs)
    {
        if (finding.isEmpty() || !finding.orElseThrow().reviewId().equals(run.reviewId())) {
            return Optional.of(FindingProblem.MISSING_OR_FOREIGN);
        }
        ReviewFinding current = finding.orElseThrow();
        if (current.state() == ReviewFinding.State.WITHDRAWN || current.outdated() || !current.validatedHeadSha().equals(run.sourceRevision())) {
            return Optional.of(FindingProblem.NOT_CURRENT);
        }
        if (!revision.equals(Optional.of(current.revision()))) {
            return Optional.of(FindingProblem.CHANGED_REVISION);
        }
        if (!current.evidence().stream().map(ReviewEvidence::ref).allMatch(evidenceRefs::contains)) {
            return Optional.of(FindingProblem.MISSING_EVIDENCE);
        }
        return Optional.empty();
    }

    static boolean selectable(ReviewRun run, ReviewFinding finding)
    {
        return finding.reviewId().equals(run.reviewId()) && finding.runId().equals(run.id()) && finding.origin() == ReviewFinding.Origin.AUTOMATIC;
    }

    /**
     * A hypothesis added during validation is settled only once its own evidence has been collected; once no evidence round remains, it
     * stays unresolved.
     */
    static boolean settlesNewCandidate(ReviewRun run, ReviewInvestigation report, int candidate, ReviewCandidateValidation.Outcome outcome)
    {
        return candidate > report.candidates().size() && outcome != (evidenceRoundsRemaining(run) > 0 ? NEEDS_EVIDENCE : UNRESOLVED);
    }

    /** A run collects requested evidence at most twice; after that, validation settles what it can and names the rest unresolved. */
    static long evidenceRoundsRemaining(ReviewRun run)
    {
        return 2 - run.steps().stream().filter(step -> step.kind() == ReviewStep.Kind.COLLECT_EVIDENCE).count();
    }

    /** A hypothesis carried from an earlier finding can only be supported as that same finding. */
    static boolean changesCarriedFinding(ReviewInvestigation report, int candidate, Optional<String> findingId)
    {
        return candidate <= report.candidates().size()
                && report.candidates().get(candidate - 1).carriedFindingId().filter(carried -> !findingId.equals(Optional.of(carried))).isPresent();
    }

    /** A selected finding is an automatic finding of this run that the report supports at its current revision. */
    static boolean supportedSelection(ReviewRun run, ReviewFinding finding, List<ReviewCandidateValidation> validations)
    {
        return selectable(run, finding) && validations.stream().anyMatch(candidate -> candidate.outcome() == ReviewCandidateValidation.Outcome.SUPPORTED
                && candidate.findingId().equals(Optional.of(finding.id())) && candidate.findingRevision().equals(Optional.of(finding.revision())));
    }

    /** The candidate that carries a claim, at the end of any chain of repeats; empty when the chain has no end. */
    static Optional<Integer> original(int candidate, Map<Integer, Integer> sameAs)
    {
        int original = candidate;
        for (int hop = 0; hop < sameAs.size(); hop++) {
            original = sameAs.getOrDefault(original, original);
        }
        return sameAs.containsKey(original) ? Optional.empty() : Optional.of(original);
    }

    /** Who said yes to each claim: whoever recorded it, and the checker when it supported it. A repeat counts for the candidate it repeats. */
    static SetMultimap<Integer, Reader> readers(List<ReviewCandidate> candidates, List<ReviewCandidateCheck> checks, Map<Integer, Integer> sameAs)
    {
        Set<String> supported = checks.stream().filter(check -> check.outcome() == ReviewCandidateCheck.Outcome.SUPPORTED)
                .map(ReviewCandidateCheck::candidate).collect(toImmutableSet());
        ImmutableSetMultimap.Builder<Integer, Reader> readers = ImmutableSetMultimap.builder();
        for (ReviewCandidate candidate : candidates) {
            int original = original(candidate.number(), sameAs).orElseThrow();
            readers.put(original, candidate.originTurnId().equals(ReviewSweep.ORIGIN) ? Reader.SECOND_READER : Reader.INVESTIGATION);
            if (supported.contains(Integer.toString(candidate.number()))) {
                readers.put(original, Reader.CHECKER);
            }
        }
        return readers.build();
    }

    /** A complete report carries every finding still open from an earlier run into a hypothesis. */
    static boolean carriesOpenFindings(ReviewRun run, List<ReviewCandidate> candidates, List<ReviewFinding> findings)
    {
        Set<String> carried = candidates.stream().flatMap(candidate -> candidate.carriedFindingId().stream()).collect(toImmutableSet());
        return findings.stream()
                .filter(finding -> !finding.runId().equals(run.id()) && finding.state() == ReviewFinding.State.OPEN)
                .allMatch(finding -> carried.contains(finding.id()));
    }

    /** A complete report supports every open finding and every automatic finding this run has not withdrawn. */
    static boolean supportsOpenFindings(ReviewRun run, Set<String> supported, List<ReviewFinding> findings)
    {
        return findings.stream()
                .filter(finding -> finding.state() == ReviewFinding.State.OPEN
                        || (finding.runId().equals(run.id()) && finding.origin() == ReviewFinding.Origin.AUTOMATIC && finding.state() != ReviewFinding.State.WITHDRAWN))
                .allMatch(finding -> supported.contains(finding.id()));
    }

    enum Reader
    {
        INVESTIGATION,
        SECOND_READER,
        CHECKER
    }

    enum FindingProblem
    {
        MISSING_OR_FOREIGN,
        NOT_CURRENT,
        CHANGED_REVISION,
        MISSING_EVIDENCE
    }
}
