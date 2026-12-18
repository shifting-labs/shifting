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

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.domain.PullRequestDetail.CiStatus;
import io.github.shiftinglabs.shifting.core.review.AgentReview;
import io.github.shiftinglabs.shifting.core.review.ReviewCandidateValidation;
import io.github.shiftinglabs.shifting.core.review.ReviewCoverage;
import io.github.shiftinglabs.shifting.core.review.ReviewFinding;
import io.github.shiftinglabs.shifting.core.review.ReviewInvestigation;
import io.github.shiftinglabs.shifting.core.review.ReviewReadiness;
import io.github.shiftinglabs.shifting.core.review.ReviewRun;
import io.github.shiftinglabs.shifting.core.review.ReviewTestCheck;
import io.github.shiftinglabs.shifting.core.review.ReviewThreadVerdict;
import io.github.shiftinglabs.shifting.core.review.ReviewValidation;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static io.github.shiftinglabs.shifting.app.review.ReviewContextReader.lastValidation;
import static io.github.shiftinglabs.shifting.core.review.ReviewCandidateValidation.Outcome.REJECTED;
import static io.github.shiftinglabs.shifting.core.review.ReviewThreadVerdict.Verdict.AWAITING_REPLY;
import static io.github.shiftinglabs.shifting.core.review.ReviewThreadVerdict.Verdict.NOT_ADDRESSED;
import static io.github.shiftinglabs.shifting.core.review.ReviewThreadVerdict.Verdict.PARTLY_ADDRESSED;
import static java.util.Objects.requireNonNull;
import static java.util.stream.Collectors.joining;

/**
 * Whether the review says to merge, from what is stored: the latest finished run, the findings and the pull request's last synced
 * checks and conflicts. Only the reviewer's readiness judgment comes from the agent. It is read, never acted on: approving and
 * merging stay the user's click.
 *
 * @param reasons what blocks merging, then what needs a person's look, in words for the user
 * @param judgment the reviewer's own sentence, when its report gave one
 */
public record ReviewMergeVerdict(Verdict verdict, List<String> reasons, Optional<String> judgment)
{
    private static final int DEFECT = ReviewFinding.SEVERITIES.indexOf("medium");

    public ReviewMergeVerdict
    {
        requireNonNull(verdict, "verdict is null");
        reasons = ImmutableList.copyOf(reasons);
        requireNonNull(judgment, "judgment is null");
    }

    public enum Verdict
    {
        NOT_YET,
        NEEDS_YOUR_LOOK,
        READY
    }

    /** Empty until a findings run of the review has finished, accepted or incomplete. */
    public static Optional<ReviewMergeVerdict> of(AgentReview review, List<ReviewRun> runs, List<ReviewFinding> findings, Optional<PullRequest> pullRequest)
    {
        Optional<ReviewRun> finished = runs.stream()
                .filter(run -> !run.explanationOnly() && (run.state() == ReviewRun.State.ACCEPTED || run.state() == ReviewRun.State.INCOMPLETE))
                .max(Comparator.comparingInt(ReviewRun::ordinal));
        if (finished.isEmpty()) {
            return Optional.empty();
        }
        ReviewRun run = finished.orElseThrow();
        Optional<ReviewValidation> validation = lastValidation(run);
        // An incomplete run's selection is not accepted, but a defect it supported still blocks.
        List<ReviewFinding> open = findings.stream()
                .filter(finding -> finding.state() == ReviewFinding.State.OPEN && (finding.origin() == ReviewFinding.Origin.DISCUSSION || ReviewSelection.selected(finding, runs)
                        || validation.filter(report -> report.selectedFindingIds().contains(finding.id())).isPresent()))
                .collect(toImmutableList());
        List<ReviewThreadVerdict> threads = validation.map(ReviewValidation::threadVerdicts).orElse(ImmutableList.of());
        Optional<CiStatus> checks = pullRequest.flatMap(pull -> Optional.ofNullable(pull.ciStatus()));

        ImmutableList.Builder<String> blocking = ImmutableList.builder();
        List<ReviewFinding> defects = open.stream().filter(finding -> finding.severityRank() <= DEFECT).collect(toImmutableList());
        if (!defects.isEmpty()) {
            String counts = IntStream.rangeClosed(0, DEFECT)
                    .mapToObj(rank -> defects.stream().filter(finding -> finding.severityRank() == rank).count() + " " + capitalized(ReviewFinding.SEVERITIES.get(rank)))
                    .filter(text -> !text.startsWith("0 "))
                    .collect(joining(", "));
            blocking.add(counts + (defects.size() == 1 ? " finding open" : " findings open"));
        }
        long unanswered = threads.stream().filter(thread -> thread.verdict() == NOT_ADDRESSED || thread.verdict() == PARTLY_ADDRESSED).count();
        if (unanswered > 0) {
            blocking.add(unanswered + " of your comments not addressed");
        }
        if (checks.filter(CiStatus.FAILING::equals).isPresent()) {
            blocking.add("Checks failing");
        }
        if (pullRequest.map(PullRequest::mergeable).filter(Boolean.FALSE::equals).isPresent()) {
            blocking.add("Conflicts with the base branch");
        }
        if (testsMissTheChange(run, validation, findings)) {
            blocking.add("Its tests still pass with the change undone");
        }

        ImmutableList.Builder<String> looking = ImmutableList.builder();
        if (run.state() == ReviewRun.State.INCOMPLETE || run.coverage().filter(ReviewCoverage::complete).isEmpty()) {
            looking.add("Review incomplete");
        }
        long questions = open.stream().filter(finding -> finding.title().strip().regionMatches(true, 0, "Question:", 0, 9)).count();
        if (questions > 0) {
            looking.add(plural(questions, "question") + " for the author open");
        }
        long awaiting = threads.stream().filter(thread -> thread.verdict() == AWAITING_REPLY).count();
        if (awaiting > 0) {
            looking.add("Your reply awaited on " + plural(awaiting, "comment"));
        }
        if (checks.filter(CiStatus.PENDING::equals).isPresent()) {
            looking.add("Checks running");
        }
        if (review.state() == AgentReview.State.OPEN && review.observedHeadSha().filter(head -> !head.equals(run.headSha())).isPresent()) {
            looking.add("New commits since this review");
        }
        Optional<ReviewReadiness> readiness = validation.flatMap(ReviewValidation::readiness);
        if (readiness.isEmpty()) {
            looking.add("No judgment from the reviewer");
        }
        else if (readiness.orElseThrow().judgment() == ReviewReadiness.Judgment.RISKY) {
            looking.add("The reviewer judges it risky");
        }

        List<String> blockers = blocking.build();
        List<String> looks = looking.build();
        Verdict verdict = !blockers.isEmpty() ? Verdict.NOT_YET : !looks.isEmpty() ? Verdict.NEEDS_YOUR_LOOK : Verdict.READY;
        return Optional.of(new ReviewMergeVerdict(verdict, ImmutableList.<String>builder().addAll(blockers).addAll(looks).build(),
                readiness.map(ReviewReadiness::reason)));
    }

    /**
     * Whether the test check found tests that pass with the change undone, and nothing settled it since: validation did not reject
     * it, and the finding it became is still open. Parts-check candidates are not marked as such; the rules save a supported one as a
     * defect in the tests, Medium by default, so it blocks as an open finding.
     */
    private static boolean testsMissTheChange(ReviewRun run, Optional<ReviewValidation> validation, List<ReviewFinding> findings)
    {
        // A test check names a candidate only when its tests do not protect the change.
        Optional<Integer> candidate = run.steps().stream().flatMap(step -> step.investigation().flatMap(ReviewInvestigation::testCheck).stream())
                .reduce((first, last) -> last).flatMap(ReviewTestCheck::candidate);
        if (candidate.isEmpty()) {
            return false;
        }
        Optional<ReviewCandidateValidation> assessed = validation.flatMap(report -> report.candidates().stream()
                .filter(value -> value.candidate() == candidate.orElseThrow()).findFirst());
        if (assessed.filter(value -> value.outcome() == REJECTED).isPresent()) {
            return false;
        }
        return assessed.flatMap(ReviewCandidateValidation::findingId)
                .map(id -> findings.stream().anyMatch(finding -> finding.id().equals(id) && finding.state() == ReviewFinding.State.OPEN))
                .orElse(true);
    }

    private static String plural(long count, String noun)
    {
        return count + " " + noun + (count == 1 ? "" : "s");
    }

    private static String capitalized(String severity)
    {
        return Character.toUpperCase(severity.charAt(0)) + severity.substring(1);
    }
}
