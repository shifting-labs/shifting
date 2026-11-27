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
                // Open on code that changed since says nothing, and four unrated findings are too few to go on.
                times(1, () -> finding("Low", ReviewFinding.State.OPEN, Optional.empty(), Optional.empty()).pendingReassessment(NOW)),
                times(4, () -> finding(null, ReviewFinding.State.RESOLVED, Optional.of(ReviewFinding.POSTED), Optional.empty())),
                // One raised before the window.
                times(1, () -> finding("Low", ReviewFinding.State.RESOLVED, Optional.of(ReviewFinding.POSTED), Optional.empty(), NOW.minus(Duration.ofDays(91))))));
        // A replay reviews code from before, and an old review is out of the window.
        List<ReviewFinding> posted = times(9, () -> finding("Low", ReviewFinding.State.RESOLVED, Optional.of(ReviewFinding.POSTED), Optional.empty()));
        when(reviews.listFindings("replay")).thenReturn(posted);
        when(reviews.listFindings("old")).thenReturn(posted);

        List<Note> notes = outcomes.notes("workspace");

        assertThat(notes).containsExactly(new Note("findings:medium:KEEP", Kind.KEEP, "medium", 6, 6, false), new Note("findings:low:CHANGE", Kind.CHANGE, "low", 1, 7, false));
        assertThat(notes).extracting(Note::line)
                .containsExactly("Keep doing · medium findings: the user used 6 of 6.", "Change · low findings: the user used 1 of 7.");
    }

    @Test
    void aNoteTheUserHidStaysOnThePageButLeavesReviewsUntilShownAgain()
    {
        when(reviews.listReviews("workspace")).thenReturn(ImmutableList.of(review("open", AgentReview.State.OPEN, false, RECENT)));
        when(reviews.listFindings("open")).thenReturn(findings(times(5, () -> finding(null, ReviewFinding.State.RESOLVED, Optional.of(ReviewFinding.POSTED), Optional.empty()))));

        notes.hide("workspace", "findings:unrated:KEEP", true);
        assertThat(outcomes.notes("workspace")).containsExactly(new Note("findings:unrated:KEEP", Kind.KEEP, "unrated", 5, 5, true));
        assertThat(outcomes.visible("workspace")).isEmpty();
        assertThat(outcomes.visible("other")).isEmpty();

        notes.hide("workspace", "findings:unrated:KEEP", false);
        assertThat(outcomes.visible("workspace")).extracting(Note::key).containsExactly("findings:unrated:KEEP");
        assertThatThrownBy(() -> notes.hide("workspace", " ", true)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> notes.hide("workspace", "x".repeat(513), true)).isInstanceOf(IllegalArgumentException.class);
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
