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
import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.domain.PullRequestDetail.CiStatus;
import io.github.shiftinglabs.shifting.core.review.AgentReview;
import io.github.shiftinglabs.shifting.core.review.ReviewCandidateValidation;
import io.github.shiftinglabs.shifting.core.review.ReviewCoverage;
import io.github.shiftinglabs.shifting.core.review.ReviewFinding;
import io.github.shiftinglabs.shifting.core.review.ReviewInvestigation;
import io.github.shiftinglabs.shifting.core.review.ReviewReadiness;
import io.github.shiftinglabs.shifting.core.review.ReviewRun;
import io.github.shiftinglabs.shifting.core.review.ReviewStep;
import io.github.shiftinglabs.shifting.core.review.ReviewTestCheck;
import io.github.shiftinglabs.shifting.core.review.ReviewThreadVerdict;
import io.github.shiftinglabs.shifting.core.review.ReviewValidation;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static io.github.shiftinglabs.shifting.app.review.ReviewMergeVerdict.Verdict.NEEDS_YOUR_LOOK;
import static io.github.shiftinglabs.shifting.app.review.ReviewMergeVerdict.Verdict.NOT_YET;
import static io.github.shiftinglabs.shifting.app.review.ReviewMergeVerdict.Verdict.READY;
import static io.github.shiftinglabs.shifting.core.review.ReviewCandidateValidation.Outcome.REJECTED;
import static io.github.shiftinglabs.shifting.core.review.ReviewCandidateValidation.Outcome.SUPPORTED;
import static io.github.shiftinglabs.shifting.core.review.ReviewReadiness.Judgment.RISKY;
import static org.assertj.core.api.Assertions.assertThat;

class TestReviewMergeVerdict
{
    private static final Instant NOW = Instant.parse("2026-12-18T10:00:00Z");
    private static final String HEAD = "a".repeat(40);
    private static final AgentReview REVIEW = ReviewTestData.pullRequestReview("review-1", "workspace-1", "octo/widgets", 7, "task-1", NOW)
            .withObservedHead(HEAD, NOW);
    private static final Optional<ReviewReadiness> READY_JUDGMENT = Optional.of(new ReviewReadiness(ReviewReadiness.Judgment.READY, "The guard is tested both ways."));

    @Test
    void waitsForAFinishedRun()
    {
        assertThat(ReviewMergeVerdict.of(REVIEW, ImmutableList.of(run(ReviewRun.State.RUNNING, report(ImmutableList.of(), ImmutableList.of(), READY_JUDGMENT))),
                ImmutableList.of(), Optional.of(pull(CiStatus.PASSING, true)))).isEmpty();
    }

    @Test
    void readyOnlyWhenNothingBlocksAndTheReviewerJudgesItReady()
    {
        ReviewRun accepted = run(ReviewRun.State.ACCEPTED, report(ImmutableList.of("f-low"), ImmutableList.of(), READY_JUDGMENT));
        ReviewMergeVerdict verdict = ReviewMergeVerdict.of(REVIEW, ImmutableList.of(accepted), ImmutableList.of(finding("f-low", "Close the stream", "low")),
                Optional.of(pull(CiStatus.PASSING, true))).orElseThrow();
        assertThat(verdict).isEqualTo(new ReviewMergeVerdict(READY, ImmutableList.of(), Optional.of("The guard is tested both ways.")));

        // A report saved before the reviewer was asked for its judgment never reads as Ready.
        ReviewRun older = run(ReviewRun.State.ACCEPTED, report(ImmutableList.of(), ImmutableList.of(), Optional.empty()));
        assertThat(ReviewMergeVerdict.of(REVIEW, ImmutableList.of(older), ImmutableList.of(), Optional.empty()).orElseThrow())
                .isEqualTo(new ReviewMergeVerdict(NEEDS_YOUR_LOOK, ImmutableList.of("No judgment from the reviewer"), Optional.empty()));
    }

    @Test
    void listsWhatBlocksBeforeWhatNeedsALook()
    {
        List<ReviewFinding> findings = ImmutableList.of(
                finding("f-high", "Leaks the parser", "High"),
                finding("f-medium", "Retries forever", "medium"),
                finding("f-medium-2", "Drops the last row", "MEDIUM"),
                finding("f-question", "Question: why a new pool?", ""),
                finding("f-unselected", "Repeats f-high", "critical"));
        ReviewRun accepted = run(ReviewRun.State.ACCEPTED, report(ImmutableList.of("f-high", "f-medium", "f-medium-2", "f-question"),
                ImmutableList.of(thread("1", ReviewThreadVerdict.Verdict.NOT_ADDRESSED), thread("2", ReviewThreadVerdict.Verdict.PARTLY_ADDRESSED),
                        thread("3", ReviewThreadVerdict.Verdict.AWAITING_REPLY), thread("4", ReviewThreadVerdict.Verdict.ADDRESSED)),
                Optional.of(new ReviewReadiness(RISKY, "The lock order changed in three places."))));
        ReviewMergeVerdict verdict = ReviewMergeVerdict.of(REVIEW.withObservedHead("b".repeat(40), NOW), ImmutableList.of(accepted), findings,
                Optional.of(pull(CiStatus.FAILING, false))).orElseThrow();
        assertThat(verdict.verdict()).isEqualTo(NOT_YET);
        assertThat(verdict.reasons()).containsExactly(
                "1 High, 2 Medium findings open",
                "2 of your comments not addressed",
                "Checks failing",
                "Conflicts with the base branch",
                "1 question for the author open",
                "Your reply awaited on 1 comment",
                "New commits since this review",
                "The reviewer judges it risky");
        assertThat(verdict.judgment()).contains("The lock order changed in three places.");

        ReviewRun incomplete = run(ReviewRun.State.INCOMPLETE, report(ImmutableList.of(), ImmutableList.of(), READY_JUDGMENT));
        assertThat(ReviewMergeVerdict.of(REVIEW, ImmutableList.of(accepted, incomplete), ImmutableList.of(), Optional.of(pull(CiStatus.PENDING, true))).orElseThrow())
                .isEqualTo(new ReviewMergeVerdict(NEEDS_YOUR_LOOK, ImmutableList.of("Review incomplete", "Checks running"), Optional.of("The guard is tested both ways.")));
    }

    @Test
    void testsThatMissTheChangeBlockUntilSettled()
    {
        ReviewFinding testDefect = finding("f-tests", "The new test passes without the fix", "low");
        Optional<ReviewMergeVerdict> unvalidated = ReviewMergeVerdict.of(REVIEW, ImmutableList.of(testCheckRun(Optional.empty())), ImmutableList.of(testDefect), Optional.empty());
        assertThat(unvalidated.orElseThrow().reasons()).contains("Its tests still pass with the change undone");

        ReviewRun supported = testCheckRun(Optional.of(new ReviewCandidateValidation(1, SUPPORTED, "The undo kept the test green", ImmutableList.of("E1"), "None",
                Optional.of("f-tests"), Optional.of(1), Optional.empty())));
        assertThat(ReviewMergeVerdict.of(REVIEW, ImmutableList.of(supported), ImmutableList.of(testDefect), Optional.empty()).orElseThrow().verdict()).isEqualTo(NOT_YET);
        ReviewFinding resolved = testDefect.withState(ReviewFinding.State.RESOLVED, Optional.empty(), NOW);
        assertThat(ReviewMergeVerdict.of(REVIEW, ImmutableList.of(supported), ImmutableList.of(resolved), Optional.empty()).orElseThrow().verdict()).isEqualTo(READY);

        ReviewRun rejected = testCheckRun(Optional.of(new ReviewCandidateValidation(1, REJECTED, "The undo left the guard in place", ImmutableList.of("E1"), "None",
                Optional.empty(), Optional.empty(), Optional.empty())));
        assertThat(ReviewMergeVerdict.of(REVIEW, ImmutableList.of(rejected), ImmutableList.of(testDefect), Optional.empty()).orElseThrow().verdict()).isEqualTo(READY);
    }

    private static ReviewRun testCheckRun(Optional<ReviewCandidateValidation> assessment)
    {
        ReviewInvestigation investigation = new ReviewInvestigation("Guard the parser", ImmutableList.of("src/App.java"), ImmutableList.of(),
                ImmutableList.of(ReviewTestData.discoveryCandidate(1, "The new test passes without the fix")), ImmutableList.of(), ImmutableList.of(), Optional.empty(),
                ReviewTestData.perspectives(), Optional.of(new ReviewTestCheck(ReviewTestCheck.Outcome.DOES_NOT_PROTECT, "The test stays green", Optional.of("E1"),
                        Optional.of("E2"), Optional.of(1))));
        ReviewStep sealed = ReviewStep.initial().withInvestigation(investigation);
        ReviewValidation validation = new ReviewValidation(1, assessment.stream().collect(ImmutableList.toImmutableList()), complete(), ImmutableList.of(),
                ImmutableList.of(), "Nothing selected", ImmutableList.of(), READY_JUDGMENT);
        return run(ReviewRun.State.ACCEPTED, ImmutableList.of(sealed, sealed.next(ReviewStep.Kind.VALIDATE).withValidation(validation)));
    }

    private static List<ReviewStep> report(List<String> selected, List<ReviewThreadVerdict> threads, Optional<ReviewReadiness> readiness)
    {
        ReviewInvestigation investigation = new ReviewInvestigation("Guard the parser", ImmutableList.of("src/App.java"), ImmutableList.of(), ImmutableList.of(),
                ImmutableList.of(), ImmutableList.of(), Optional.empty(), ReviewTestData.perspectives(), Optional.empty());
        ReviewStep sealed = ReviewStep.initial().withInvestigation(investigation);
        return ImmutableList.of(sealed, sealed.next(ReviewStep.Kind.VALIDATE).withValidation(new ReviewValidation(1, ImmutableList.of(), complete(), ImmutableList.of(),
                selected, "Ranked by consequence", threads, readiness)));
    }

    private static ReviewRun run(ReviewRun.State state, List<ReviewStep> steps)
    {
        Optional<ReviewCoverage> coverage = state == ReviewRun.State.ACCEPTED ? Optional.of(complete()) : Optional.empty();
        return new ReviewRun("run-" + state, REVIEW.id(), state == ReviewRun.State.ACCEPTED ? 1 : 2, ReviewRun.Scope.FULL, "main", "c".repeat(40), "c".repeat(40), HEAD,
                Optional.empty(), Optional.empty(), ImmutableList.of(), ImmutableList.of(), ImmutableList.of(), state, coverage, Optional.empty(), steps, false,
                ImmutableMap.of(), ImmutableMap.of(), ImmutableList.of(), Optional.empty(), 0, NOW, NOW, state.terminal() ? Optional.of(NOW) : Optional.empty());
    }

    private static ReviewCoverage complete()
    {
        return new ReviewCoverage(true, ImmutableList.of(), ImmutableList.of(), NOW);
    }

    private static ReviewFinding finding(String id, String title, String severity)
    {
        return new ReviewFinding(id, REVIEW.id(), "run-ACCEPTED", 1, title, "Body", Optional.empty(), Optional.of(severity).filter(value -> !value.isEmpty()),
                Optional.empty(), ImmutableList.of(), 1, ReviewFinding.State.OPEN, Optional.empty(), HEAD, false, 0, NOW, NOW, ImmutableList.of(),
                ReviewFinding.Origin.AUTOMATIC, Optional.empty());
    }

    private static ReviewThreadVerdict thread(String id, ReviewThreadVerdict.Verdict verdict)
    {
        return new ReviewThreadVerdict(id, verdict, "Read the thread", ImmutableList.of("E1"), "src/App.java", Optional.of(3), "Why here?", false);
    }

    private static PullRequest pull(CiStatus checks, boolean mergeable)
    {
        return new PullRequest(7, "octo/widgets", 7, "Guard the parser", "alice", "https://example.com/7", NOW, NOW, PullRequest.Origin.REVIEW_REQUESTED,
                ImmutableList.of(), ImmutableMap.of(), false, null, null, null, ImmutableList.of(), checks, 1, 0, 0, "open", null, null, mergeable, null, null, null, null,
                null, null, null);
    }
}
