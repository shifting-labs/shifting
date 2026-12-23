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
import static io.github.shiftinglabs.shifting.core.review.ReviewCandidateValidation.Outcome.UNRESOLVED;
import static java.util.Objects.requireNonNull;

/**
 * One assessment of an immutable investigation, including a concrete next check when evidence is missing.
 *
 * @param reason why a candidate was rejected; empty when it was not, or when the review saved none
 * @param sameAs for {@link Reason#REPEAT}, the candidate that says the same
 */
public record ReviewCandidateValidation(
        int candidate,
        Outcome outcome,
        String conclusion,
        List<String> evidenceRefs,
        String counterevidence,
        Optional<String> findingId,
        Optional<Integer> findingRevision,
        Optional<ReviewEvidenceRequest> request,
        Optional<Reason> reason,
        Optional<Integer> sameAs,
        Optional<ReviewAside> aside)
{
    public ReviewCandidateValidation
    {
        checkArgument(candidate > 0, "candidate is not positive");
        outcome = outcome == null ? UNRESOLVED : outcome;
        requireNonNull(conclusion, "conclusion is null");
        evidenceRefs = evidenceRefs == null ? ImmutableList.of() : ImmutableList.copyOf(evidenceRefs);
        counterevidence = counterevidence == null ? "" : counterevidence;
        requireNonNull(findingId, "findingId is null");
        requireNonNull(findingRevision, "findingRevision is null");
        checkArgument(findingRevision.map(value -> value > 0).orElse(true), "findingRevision is not positive");
        requireNonNull(request, "request is null");
        reason = reason == null ? Optional.empty() : reason;
        sameAs = sameAs == null ? Optional.empty() : sameAs;
        aside = aside == null ? Optional.empty() : aside;
        checkArgument(outcome == Outcome.REJECTED || (reason.isEmpty() && aside.isEmpty()), "only a rejected candidate has a reason or is set aside");
        checkArgument(sameAs.isPresent() == reason.equals(Optional.of(Reason.REPEAT)), "only a repeat names the candidate it repeats");
    }

    public ReviewCandidateValidation(int candidate, Outcome outcome, String conclusion, List<String> evidenceRefs, String counterevidence, Optional<String> findingId,
            Optional<Integer> findingRevision, Optional<ReviewEvidenceRequest> request)
    {
        this(candidate, outcome, conclusion, evidenceRefs, counterevidence, findingId, findingRevision, request, Optional.empty(), Optional.empty(), Optional.empty());
    }

    public enum Outcome
    {
        SUPPORTED,
        REJECTED,
        NEEDS_EVIDENCE,
        UNRESOLVED
    }

    public enum Reason
    {
        WRONG(false),
        NOT_THIS_CHANGE(false),
        REPEAT(false),
        ALREADY_ASKED(false),
        SMALL_COST(true),
        STYLE(true),
        TESTED(true),
        NOT_REACHABLE(true),
        INTENDED(true);

        private final boolean holds;

        Reason(boolean holds)
        {
            this.holds = holds;
        }

        /** Whether the claim is true, so leaving it out is a judgment and not a correction. */
        public boolean holds()
        {
            return holds;
        }
    }
}
