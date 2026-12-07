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
package io.github.shiftinglabs.shifting.app.memory;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.app.memory.FindingOutcomes.Note;
import io.github.shiftinglabs.shifting.app.memory.OutcomeNotes.Kind;
import io.github.shiftinglabs.shifting.app.service.InMemoryAppSettingsStore;
import io.github.shiftinglabs.shifting.core.review.AgentReview;
import io.github.shiftinglabs.shifting.core.review.AgentReviewStore;
import io.github.shiftinglabs.shifting.core.review.ReviewFinding;
import io.github.shiftinglabs.shifting.core.review.ReviewThreadVerdict.Verdict;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.function.Supplier;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TestFindingOutcomes
{
    private static final Instant NOW = Instant.parse("2026-11-25T09:00:00Z");
    private static final Instant RECENT = NOW.minus(Duration.ofDays(3));

    private final AgentReviewStore reviews = mock(AgentReviewStore.class);
    private final OutcomeNotes notes = new OutcomeNotes(new InMemoryAppSettingsStore(), new ObjectMapper());
    private final FindingOutcomes outcomes = new FindingOutcomes(reviews, notes, Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void countsEachSeverityTheUserUsedOutOfThoseTheyDecided()
    {
        when(reviews.listReviews("workspace")).thenReturn(ImmutableList.of(review("open", AgentReview.State.OPEN, false, RECENT),
                review("closed", AgentReview.State.CLOSED, false, RECENT), review("replay", AgentReview.State.CLOSED, true, RECENT),
                review("old", AgentReview.State.CLOSED, false, NOW.minus(Duration.ofDays(91)))));
        when(reviews.listFindings("open")).thenReturn(findings(
                // Medium: posted, in any letter case, or fixed by a task, so all six were used.
                times(4, () -> finding("Medium", ReviewFinding.State.RESOLVED, Optional.of(ReviewFinding.POSTED), Optional.empty())),
                times(2, () -> finding("medium", ReviewFinding.State.RESOLVED, Optional.empty(), Optional.of("fix-task"))),
                // Not decided yet: still open on an open review, or withdrawn by the reviewer.
                times(3, () -> finding("low", ReviewFinding.State.OPEN, Optional.empty(), Optional.empty())),
                times(3, () -> finding("low", ReviewFinding.State.WITHDRAWN, Optional.of("Not a bug"), Optional.empty())),
                // High: three of five used, which leans neither way.
                times(3, () -> finding("High", ReviewFinding.State.RESOLVED, Optional.of(ReviewFinding.POSTED), Optional.empty())),
                times(2, () -> finding("High", ReviewFinding.State.RESOLVED, Optional.of(""), Optional.empty()))));
        when(reviews.listFindings("closed")).thenReturn(findings(
                // Low: one posted, four resolved without posting or a fix, and two left open when the review closed.
                times(1, () -> finding("Low", ReviewFinding.State.RESOLVED, Optional.of(ReviewFinding.POSTED), Optional.empty())),
                times(4, () -> finding("Low", ReviewFinding.State.RESOLVED, Optional.of("Too small to mention"), Optional.empty())),
                times(2, () -> finding("Low", ReviewFinding.State.OPEN, Optional.empty(), Optional.empty())),
                // Open on code that changed since says nothing, and four suggestions are too few to go on.
                times(1, () -> finding("Low", ReviewFinding.State.OPEN, Optional.empty(), Optional.empty()).pendingReassessment(NOW)),
                times(4, () -> finding(null, ReviewFinding.State.RESOLVED, Optional.of(ReviewFinding.POSTED), Optional.empty())),
                // One raised before the window.
                times(1, () -> finding("Low", ReviewFinding.State.RESOLVED, Optional.of(ReviewFinding.POSTED), Optional.empty(), NOW.minus(Duration.ofDays(91))))));
        // A replay reviews code from before, and an old review is out of the window.
        List<ReviewFinding> posted = times(9, () -> finding("Low", ReviewFinding.State.RESOLVED, Optional.of(ReviewFinding.POSTED), Optional.empty()));
        when(reviews.listFindings("replay")).thenReturn(posted);
        when(reviews.listFindings("old")).thenReturn(posted);

        List<Note> notes = outcomes.notes("workspace");

        assertThat(notes).containsExactly(
                new Note("findings:medium:KEEP", Kind.KEEP, "medium", 6, 6, 0, 0, false), new Note("findings:low:CHANGE", Kind.CHANGE, "low", 1, 7, 0, 0, false));
        assertThat(notes).extracting(Note::line)
                .containsExactly("Keep doing · medium findings: the user used 6 of 6.", "Change · low findings: the user used 1 of 7.");
    }

    @Test
    void countsAFindingWithoutSeverityByItsKind()
    {
        when(reviews.listReviews("workspace")).thenReturn(ImmutableList.of(review("closed", AgentReview.State.CLOSED, false, RECENT)));
        when(reviews.listFindings("closed")).thenReturn(findings(
                // The title alone says nit or question; anything else saved without a severity is a suggestion.
                times(5, () -> titled("nit: static import", ReviewFinding.State.RESOLVED, Optional.of("Skipped"))),
                times(5, () -> titled("Question: why a second lock", ReviewFinding.State.RESOLVED, Optional.of(ReviewFinding.POSTED))),
                times(4, () -> titled("Reuse the shared reader", ReviewFinding.State.RESOLVED, Optional.of(ReviewFinding.POSTED))),
                times(1, () -> titled("Reuse the shared reader", ReviewFinding.State.OPEN, Optional.empty()))));

        assertThat(outcomes.notes("workspace")).extracting(Note::line).containsExactly(
                "Keep doing · suggestions: the user used 4 of 5.", "Change · nits: the user used 0 of 5.", "Keep doing · questions: the user used 5 of 5.");
    }

    @Test
    void theAuthorsAnswerOutweighsTheUsersClickOnceFivePostedFindingsHaveOne()
    {
        when(reviews.listReviews("workspace")).thenReturn(
                ImmutableList.of(review("open", AgentReview.State.OPEN, false, RECENT), review("closed", AgentReview.State.CLOSED, false, RECENT)));
        when(reviews.listFindings("open")).thenReturn(findings(
                // High, on a review still open: two acted on, and two nothing settles yet, which says nothing while the author may still act.
                times(1, () -> posted("High", Verdict.ADDRESSED)),
                times(1, () -> posted("High", Verdict.PARTLY_ADDRESSED)),
                times(1, () -> posted("High", Verdict.NOT_ADDRESSED)),
                times(1, () -> posted("High", Verdict.AWAITING_REPLY)),
                times(1, () -> finding("High", ReviewFinding.State.RESOLVED, Optional.of(ReviewFinding.POSTED), Optional.empty()))));
        when(reviews.listFindings("closed")).thenReturn(findings(
                // Low, on a closed review: the user posted all six, and the author acted on one of the five a later review judged.
                times(1, () -> posted("Low", Verdict.ADDRESSED)),
                times(3, () -> posted("Low", Verdict.NOT_ADDRESSED)),
                times(1, () -> posted("Low", Verdict.AWAITING_REPLY)),
                times(1, () -> finding("Low", ReviewFinding.State.RESOLVED, Optional.of(ReviewFinding.POSTED), Optional.empty()))));

        List<Note> notes = outcomes.notes("workspace");

        assertThat(notes).containsExactly(
                new Note("findings:high:KEEP", Kind.KEEP, "high", 5, 5, 2, 2, false), new Note("findings:low:CHANGE", Kind.CHANGE, "low", 6, 6, 1, 5, false));
        assertThat(notes).extracting(Note::line).containsExactly("Keep doing · high findings: the user used 5 of 5; the author acted on 2 of the 2 a later review judged.",
                "Change · low findings: the user used 6 of 6; the author acted on 1 of the 5 a later review judged.");
    }

    @Test
    void aNoteTheUserHidStaysOnThePageButLeavesReviewsUntilShownAgain()
    {
        when(reviews.listReviews("workspace")).thenReturn(ImmutableList.of(review("open", AgentReview.State.OPEN, false, RECENT)));
        when(reviews.listFindings("open")).thenReturn(findings(times(5, () -> finding(null, ReviewFinding.State.RESOLVED, Optional.of(ReviewFinding.POSTED), Optional.empty()))));

        notes.hide("workspace", "findings:suggestion:KEEP", true);
        assertThat(outcomes.notes("workspace")).containsExactly(new Note("findings:suggestion:KEEP", Kind.KEEP, "suggestion", 5, 5, 0, 0, true));
        assertThat(outcomes.visible("workspace")).isEmpty();
        assertThat(outcomes.visible("other")).isEmpty();

        notes.hide("workspace", "findings:suggestion:KEEP", false);
        assertThat(outcomes.visible("workspace")).extracting(Note::key).containsExactly("findings:suggestion:KEEP");
        assertThatThrownBy(() -> notes.hide("workspace", " ", true)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> notes.hide("workspace", "x".repeat(513), true)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aNoteHiddenBeforeUnratedFindingsWereSplitStaysHiddenInEachGroup()
    {
        InMemoryAppSettingsStore settings = new InMemoryAppSettingsStore();
        // What 0.5.8 saved when the user hid the note on findings without a severity.
        settings.put("workspace.outcomes.hidden.workspace", "[\"findings:unrated:CHANGE\",\"findings:low:KEEP\"]");
        OutcomeNotes upgraded = new OutcomeNotes(settings, new ObjectMapper());

        assertThat(upgraded.hidden("workspace"))
                .containsExactlyInAnyOrder("findings:suggestion:CHANGE", "findings:nit:CHANGE", "findings:question:CHANGE", "findings:low:KEEP");

        upgraded.hide("workspace", "findings:nit:CHANGE", false);
        assertThat(upgraded.hidden("workspace")).containsExactlyInAnyOrder("findings:suggestion:CHANGE", "findings:question:CHANGE", "findings:low:KEEP");
    }

    @SafeVarargs
    private static List<ReviewFinding> findings(List<ReviewFinding>... groups)
    {
        return Stream.of(groups).flatMap(List::stream).collect(toImmutableList());
    }

    private static List<ReviewFinding> times(int count, Supplier<ReviewFinding> finding)
    {
        return IntStream.range(0, count).mapToObj(ignored -> finding.get()).collect(toImmutableList());
    }

    private static ReviewFinding titled(String title, ReviewFinding.State state, Optional<String> reason)
    {
        return new ReviewFinding("finding", "review", "run", 1, title, "why not throw here", Optional.empty(), Optional.empty(),
                Optional.empty(), ImmutableList.of(), 1, state, reason, "head", false, 0, RECENT, RECENT, ImmutableList.of(), ReviewFinding.Origin.AUTOMATIC, Optional.empty());
    }

    private static ReviewFinding posted(String severity, Verdict verdict)
    {
        return finding(severity, ReviewFinding.State.RESOLVED, Optional.of(ReviewFinding.POSTED), Optional.empty()).withThreadVerdict(verdict);
    }

    private static ReviewFinding finding(String severity, ReviewFinding.State state, Optional<String> reason, Optional<String> fixedBy)
    {
        return finding(severity, state, reason, fixedBy, RECENT);
    }

    private static ReviewFinding finding(String severity, ReviewFinding.State state, Optional<String> reason, Optional<String> fixedBy, Instant created)
    {
        return new ReviewFinding("finding", "review", "run", 1, "Close the reader", "The reader leaks on the error path.", Optional.empty(), Optional.ofNullable(severity),
                Optional.empty(), ImmutableList.of(), 1, state, reason, "head", false, 0, created, created, ImmutableList.of(), ReviewFinding.Origin.AUTOMATIC, fixedBy);
    }

    private static AgentReview review(String id, AgentReview.State state, boolean replay, Instant updated)
    {
        Optional<Instant> closed = state == AgentReview.State.CLOSED ? Optional.of(updated) : Optional.empty();
        Optional<AgentReview.Replay> replayed = replay ? Optional.of(new AgentReview.Replay("replay", 4021, true, updated)) : Optional.empty();
        return new AgentReview(id, "workspace", "owner/repo", replay ? OptionalInt.empty() : OptionalInt.of(4021), OptionalLong.empty(), "task-" + id, Optional.empty(),
                state, false, Optional.empty(), Optional.empty(), Optional.empty(), 0, updated, updated, closed, replayed);
    }
}
