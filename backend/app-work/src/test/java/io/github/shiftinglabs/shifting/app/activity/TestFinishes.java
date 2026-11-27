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
package io.github.shiftinglabs.shifting.app.activity;

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.app.service.credentials.CredentialService;
import io.github.shiftinglabs.shifting.core.domain.Gain;
import io.github.shiftinglabs.shifting.core.domain.GainRecord;
import io.github.shiftinglabs.shifting.core.domain.PrReviewState;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.domain.StoredPrDetail;
import io.github.shiftinglabs.shifting.core.store.GainStore;
import io.github.shiftinglabs.shifting.core.store.PrDetailStore;
import io.github.shiftinglabs.shifting.core.store.PullRequestStore;
import org.junit.jupiter.api.Test;
import org.mockito.MockMakers;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class TestFinishes
{
    private static final Instant OPENED = Instant.parse("2026-11-02T09:00:00Z");
    private static final Instant MERGED = OPENED.plus(Duration.ofDays(11));
    private static final String STORAGE = "owner/repo:plugin/storage";

    private final PullRequestStore pullRequests = mock(PullRequestStore.class);
    private final PrDetailStore details = mock(PrDetailStore.class);
    private final GainStore gains = mock(GainStore.class);
    private final CredentialService credentials = mock(CredentialService.class);
    private final Finishes finishes = new Finishes(pullRequests, details, gains, credentials);

    @Test
    void aLargeChangeOfTheUsersOwnKeepsItsStoryAndGrowsItsArea()
    {
        when(credentials.cachedLogin()).thenReturn(Optional.of("you"));
        // 640 lines, reviewed on three commits, open 11 days: 3 + 2 + 2 = 7; the first merge in the area adds two.
        stored(pullRequest(12, "you", 600, 40), ImmutableList.of(review("riley", "c1", 1), review("riley", "c2", 4), review("sam", "c3", 8), review("you", "c4", 9)));
        when(gains.all()).thenReturn(ImmutableList.of(record(STORAGE, Gain.Kind.UNBLOCKED, "owner/repo#30", 34)));

        Finishes.Finish finish = finishes.of("owner/repo", 12, Optional.of(STORAGE)).orElseThrow();

        assertThat(finish.kind()).isEqualTo("shipped");
        assertThat(finish.effort()).isEqualTo(9);
        assertThat(finish.story()).extracting(Finishes.Step::kind, Finishes.Step::round)
                .containsExactly(tuple("opened", 0), tuple("round", 1), tuple("round", 2), tuple("round", 3), tuple("merged", 0));
        // 34 before, 9 added: Contributor becomes Regular at 40.
        assertThat(finish.area()).contains(new Finishes.Grown(STORAGE, 34, 9, "regular", true));
    }

    @Test
    void failedChecksFixedBeforeTheMergeWeighAndTakeTheirPlaceInTheStory()
    {
        when(credentials.cachedLogin()).thenReturn(Optional.of("you"));
        stored(pullRequest(12, "you", 600, 40), ImmutableList.of(review("riley", "c1", 1), review("riley", "c2", 4), review("sam", "c3", 8)));
        // Fixed on days 3 and 6; a pass the app saw after the merge is no repair.
        when(pullRequests.findCheckRepairs(12)).thenReturn(ImmutableList.of(OPENED.plus(Duration.ofDays(3)), OPENED.plus(Duration.ofDays(6)), MERGED.plus(Duration.ofHours(2))));

        Finishes.Finish finish = finishes.of("owner/repo", 12, Optional.empty()).orElseThrow();

        // 3 + 2 + 2, and two repairs: 9 keeps its story.
        assertThat(finish.repairs()).isEqualTo(2);
        assertThat(finish.effort()).isEqualTo(9);
        assertThat(finish.story()).extracting(Finishes.Step::kind).containsExactly("opened", "round", "fixed", "round", "fixed", "round", "merged");
    }

    @Test
    void aReviewCountsForTheOneItUnblockedAndAChangeMergedWithoutTheUserCountsNothing()
    {
        when(credentials.cachedLogin()).thenReturn(Optional.of("you"));
        stored(pullRequest(34, "riley", 200, 20), ImmutableList.of(review("you", "c1", 1), review("you", "c2", 3)));
        when(gains.all()).thenReturn(ImmutableList.of());

        Finishes.Finish finish = finishes.of("owner/repo", 34, Optional.of(STORAGE)).orElseThrow();

        assertThat(finish.kind()).isEqualTo("review");
        assertThat(finish.unblocked()).contains("riley");
        // Half the change's size, rounded up, and the two commits the user reviewed.
        assertThat(finish.effort()).isEqualTo(3);
        assertThat(finish.story()).isEmpty();
        assertThat(finish.area()).contains(new Finishes.Grown(STORAGE, 0, 3, "new", false));

        stored(pullRequest(35, "sam", 10, 0), ImmutableList.of());
        assertThat(finishes.of("owner/repo", 35, Optional.of(STORAGE))).isEmpty();
    }

    private void stored(PullRequest pr, List<PrReviewState> reviews)
    {
        when(pullRequests.findIdByRepoAndNumber("owner/repo", pr.number())).thenReturn(Optional.of(pr.id()));
        when(pullRequests.findById(pr.id())).thenReturn(Optional.of(pr));
        StoredPrDetail detail = mock(StoredPrDetail.class, withSettings().mockMaker(MockMakers.INLINE));
        when(detail.reviews()).thenReturn(ImmutableList.copyOf(reviews));
        when(details.find(pr.id())).thenReturn(Optional.of(detail));
    }

    private static PullRequest pullRequest(int number, String author, int additions, int deletions)
    {
        return new PullRequest(number, "owner/repo", number, "Title", author, "https://github.com/owner/repo/pull/" + number, OPENED, OPENED,
                PullRequest.Origin.AUTHORED, ImmutableList.of(), null, false, null, null, null, ImmutableList.of(), null, additions, deletions, 0,
                "closed", MERGED, MERGED, null, null, null, null, null, null, null, null);
    }

    private static PrReviewState review(String login, String commit, int day)
    {
        return new PrReviewState(1L, login, "", false, "COMMENTED", OPENED.plus(Duration.ofDays(day)), "", "", commit);
    }

    private static GainRecord record(String area, Gain.Kind kind, String subject, int effort)
    {
        return new GainRecord(area, new Gain(kind, OPENED.minus(Duration.ofDays(30)), subject, "Earlier", Optional.of("owner/repo"), effort, Optional.empty(), Optional.empty()));
    }
}
