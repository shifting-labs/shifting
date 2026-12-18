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

import java.util.List;
import java.util.Optional;

import static com.google.common.base.Preconditions.checkArgument;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkText;
import static io.github.shiftinglabs.shifting.core.review.ReviewCandidateValidation.Outcome.NEEDS_EVIDENCE;
import static java.util.Objects.requireNonNull;

/**
 * Assessments refer to the exact sealed investigation step that the validator received.
 *
 * @param threadVerdicts conclusions on the pull-request threads the user started
 * @param readiness whether the reviewer judges the change ready to merge; empty on a report saved before the reviewer was asked
 */
public record ReviewValidation(
        int investigationStep,
        List<ReviewCandidateValidation> candidates,
        ReviewCoverage coverage,
        List<ReviewCandidate> newCandidates,
        List<String> selectedFindingIds,
        String selectionExplanation,
        List<ReviewThreadVerdict> threadVerdicts,
        Optional<ReviewReadiness> readiness)
{
    /** The most findings one run presents; supported findings beyond it stay in the details. */
    public static final int MAX_SELECTED = 20;

    public ReviewValidation
    {
        checkArgument(investigationStep > 0, "investigationStep is not positive");
        candidates = ImmutableList.copyOf(candidates);
        checkArgument(candidates.stream().map(ReviewCandidateValidation::candidate).distinct().count() == candidates.size(), "candidate assessments are duplicated");
        requireNonNull(coverage, "coverage is null");
        newCandidates = ImmutableList.copyOf(newCandidates);
        selectedFindingIds = ImmutableList.copyOf(selectedFindingIds);
        checkArgument(selectedFindingIds.size() <= MAX_SELECTED && selectedFindingIds.stream().distinct().count() == selectedFindingIds.size(),
                "selectedFindingIds must contain at most %s unique findings", MAX_SELECTED);
        checkText(selectionExplanation, "selectionExplanation");
        threadVerdicts = ImmutableList.copyOf(threadVerdicts);
        checkArgument(threadVerdicts.stream().map(ReviewThreadVerdict::threadId).distinct().count() == threadVerdicts.size(), "thread verdicts are duplicated");
        requireNonNull(readiness, "readiness is null");
        // An unresolved candidate is an answer naming what could not be checked; only a pending evidence request leaves the report open.
        checkArgument(!coverage.complete() || candidates.stream().noneMatch(value -> value.outcome() == NEEDS_EVIDENCE),
                "complete coverage cannot contain candidates awaiting evidence");
    }

    public boolean needsEvidence()
    {
        return candidates.stream().anyMatch(candidate -> candidate.outcome() == NEEDS_EVIDENCE);
    }
}
