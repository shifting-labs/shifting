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
import java.util.regex.Pattern;

import static com.google.common.base.Preconditions.checkArgument;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkText;
import static java.util.Objects.requireNonNull;

/**
 * The checker's verdict on one candidate, given while the investigation still runs. Validation reads it beside the candidate
 * and may reuse it; a verdict alone never settles a candidate.
 *
 * @param candidate an investigation candidate's number, or {@code L<n>} for the second reader's n-th lead until the seal numbers it
 * @param findingId for {@code SUPPORTED}, the finding the checker saved or revised
 */
public record ReviewCandidateCheck(
        String candidate,
        Outcome outcome,
        String conclusion,
        List<String> evidenceRefs,
        Optional<String> findingId,
        Optional<Integer> findingRevision)
{
    private static final Pattern IDENTITY = Pattern.compile("L?[1-9][0-9]*");

    public ReviewCandidateCheck
    {
        checkArgument(IDENTITY.matcher(checkText(candidate, "candidate")).matches(), "candidate is not a number or a lead");
        requireNonNull(outcome, "outcome is null");
        checkText(conclusion, "conclusion");
        evidenceRefs = ImmutableList.copyOf(evidenceRefs);
        requireNonNull(findingId, "findingId is null");
        requireNonNull(findingRevision, "findingRevision is null");
        checkArgument((outcome == Outcome.SUPPORTED) == findingId.isPresent() && findingId.isPresent() == findingRevision.isPresent(),
                "only a supported verdict names its finding and revision");
    }

    /** The lead identity of the second reader's n-th lead, one-based, before the seal gives it a number. */
    public static String lead(int position)
    {
        checkArgument(position > 0, "position is not positive");
        return "L" + position;
    }

    public boolean onLead()
    {
        return candidate.startsWith("L");
    }

    /** The same verdict, now on the candidate number the seal gave its lead. */
    public ReviewCandidateCheck numbered(int number)
    {
        checkArgument(number > 0, "number is not positive");
        return new ReviewCandidateCheck(Integer.toString(number), outcome, conclusion, evidenceRefs, findingId, findingRevision);
    }

    public enum Outcome
    {
        SUPPORTED,
        REJECTED,
        /** The checker could not settle it, such as a claim only a run can show; validation checks it as usual. */
        LEFT
    }
}
