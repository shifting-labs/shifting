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
import io.github.shiftinglabs.shifting.core.domain.PrTimelineComment;
import io.github.shiftinglabs.shifting.core.domain.PrTimelineEvent;
import io.github.shiftinglabs.shifting.core.domain.PrTimelinePayload;
import io.github.shiftinglabs.shifting.core.domain.StartedThread;
import io.github.shiftinglabs.shifting.core.review.AgentReviewStore;
import io.github.shiftinglabs.shifting.core.review.ReviewDraft;
import io.github.shiftinglabs.shifting.core.review.ReviewDraftItem;
import io.github.shiftinglabs.shifting.core.review.ReviewDraftStore;
import io.github.shiftinglabs.shifting.core.review.ReviewFinding;
import io.github.shiftinglabs.shifting.core.review.ReviewPublication;
import io.github.shiftinglabs.shifting.core.store.PrDetailStore;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.stream.IntStream;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TestReviewVoice
{
    private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");

    private final PrDetailStore details = mock(PrDetailStore.class);
    private final ReviewDraftStore drafts = mock(ReviewDraftStore.class);
    private final AgentReviewStore reviews = mock(AgentReviewStore.class);
    private final ReviewVoice voice = new ReviewVoice(details, drafts, reviews);

    @Test
    void keepsShortCommentsTheUserTypedInTheOrderGivenAndEachOnce()
    {
        when(details.findReviewThreadsStartedBy(12, "me", 200)).thenReturn(ImmutableList.of(
                thread(7, 1, 100, "static import"),
                // Said before, a kind label as the reviewer once wrote, too long to show a voice, and nothing at all.
                thread(7, 2, 200, "Static Import"),
                thread(7, 3, 300, "Nit: rename this"),
                thread(8, 4, 400, "word ".repeat(26)),
                thread(8, 5, 500, "  "),
                thread(8, 6, 600, "same here, why not throw\n```suggestion\nthrow new IllegalStateException();\n```")));

        assertThat(voice.samples(12, "me"))
                .containsExactly("static import", "same here, why not throw\n```suggestion\nthrow new IllegalStateException();\n```");
    }

    @Test
    void leavesOutWhatShiftingPostedFromAFindingUnlessTheUserRewroteIt()
    {
        when(details.findReviewThreadsStartedBy(12, "me", 200)).thenReturn(ImmutableList.of(
                thread(7, 1, 100, "Reset the buffer before it is reused"),
                thread(7, 2, 200, "why not reset the buffer here"),
                thread(7, 3, 300, "ditto"),
                thread(7, 4, 400, "use `ImmutableSet`"),
                thread(7, 5, 500, "this guard looks wrong")));
        when(drafts.find(12, 7)).thenReturn(Optional.of(new ReviewDraft("12#7", "acme/widgets", 7, "", ReviewDraft.DEFAULT_EVENT, Optional.empty(), ImmutableList.of(
                item(1, Optional.of("as-written"), "Reset the buffer before it is reused"),
                item(2, Optional.of("rewritten"), "why not reset the buffer here"),
                item(3, Optional.empty(), "ditto"),
                item(4, Optional.of("revised"), "use `ImmutableSet`")), ImmutableList.of(), ImmutableList.of(), ImmutableList.of(), Optional.empty(), 0, NOW)));
        when(reviews.findFinding("as-written")).thenReturn(Optional.of(finding("as-written", 1, "Reset the buffer before it is reused")));
        when(reviews.findFinding("rewritten")).thenReturn(Optional.of(finding("rewritten", 1, "Reset the buffer before it is reused, a second call returns stale rows")));
        // Revised since it was posted, so nobody can say whose words went out.
        when(reviews.findFinding("revised")).thenReturn(Optional.of(finding("revised", 2, "Use an immutable list")));

        // Rewritten before posting, typed in the pending review, and typed on the hosting service.
        assertThat(voice.samples(12, "me")).containsExactly("why not reset the buffer here", "ditto", "this guard looks wrong");
    }

    @Test
    void takesCommentsBornAtOneInstantOnAPullRequestForAPostedReview()
    {
        when(details.findReviewThreadsStartedBy(12, "me", 200)).thenReturn(ImmutableList.of(
                thread(7, 1, 100, "Add a guard above the loop"),
                thread(7, 2, 100, "Close the reader on the error path"),
                // Another pull request's comment at that instant stands alone, and so does a later one here.
                thread(8, 3, 100, "this guard looks wrong"),
                thread(7, 4, 101, "ditto")));

        assertThat(voice.samples(12, "me")).containsExactly("this guard looks wrong", "ditto");
    }

    @Test
    void stopsAtTwelveSamples()
    {
        when(details.findReviewThreadsStartedBy(12, "me", 200))
                .thenReturn(IntStream.rangeClosed(1, 20).mapToObj(index -> thread(index, index, index, "why " + index)).collect(toImmutableList()));

        assertThat(voice.samples(12, "me")).hasSize(ReviewVoice.MAX_SAMPLES).startsWith("why 1").endsWith("why 12");
    }

    private static StartedThread thread(int number, long remoteId, int seconds, String body)
    {
        Instant at = NOW.plusSeconds(seconds);
        PrTimelineComment opening = new PrTimelineComment(remoteId, "me", null, false, at, body, null, 7L, null, ImmutableList.of());
        return new StartedThread(number, new PrTimelineEvent(remoteId, "review_thread", "me", at, null,
                PrTimelinePayload.builder().path("src/App.java").line(12).comments(ImmutableList.of(opening)).build(), Optional.empty()));
    }

    private static ReviewDraftItem item(long remoteCommentId, Optional<String> findingId, String body)
    {
        return new ReviewDraftItem("item-" + remoteCommentId, findingId.isPresent() ? ReviewDraftItem.Source.AGENT_FINDING : ReviewDraftItem.Source.MANUAL, findingId,
                findingId.isPresent() ? OptionalInt.of(1) : OptionalInt.empty(), "src/App.java", "RIGHT", 12, OptionalInt.empty(), body, true,
                Optional.of(new ReviewPublication("attempt", ReviewPublication.State.PUBLISHED, OptionalLong.of(7), OptionalLong.of(remoteCommentId), Optional.empty(), NOW)),
                Optional.empty(), OptionalLong.empty());
    }

    private static ReviewFinding finding(String id, int revision, String body)
    {
        return new ReviewFinding(id, "review", "run", 1, "Stale rows", body, Optional.empty(), Optional.of("medium"), Optional.empty(), ImmutableList.of(), revision,
                ReviewFinding.State.RESOLVED, Optional.of(ReviewFinding.POSTED), "head", false, 0, NOW, NOW, ImmutableList.of(), ReviewFinding.Origin.AUTOMATIC, Optional.empty());
    }
}
