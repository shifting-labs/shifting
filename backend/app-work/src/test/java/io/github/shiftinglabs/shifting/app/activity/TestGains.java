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
import io.github.shiftinglabs.shifting.core.domain.Activity;
import io.github.shiftinglabs.shifting.core.domain.Gain;
import io.github.shiftinglabs.shifting.core.domain.PrReviewState;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.domain.StoredPrDetail;
import io.github.shiftinglabs.shifting.core.store.ActivityStore;
import io.github.shiftinglabs.shifting.core.store.PrDetailStore;
import io.github.shiftinglabs.shifting.core.store.PullRequestStore;
import org.junit.jupiter.api.Test;
import org.mockito.MockMakers;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class TestGains
{
    private static final Instant NOW = Instant.parse("2026-11-17T09:00:00Z");

    private final PullRequestStore pullRequests = mock(PullRequestStore.class);
    private final PrDetailStore details = mock(PrDetailStore.class);

    @Test
    void sizesFinishedWorkByItsEffortAndCountsAReviewOnceItsChangeMerges()
    {
        stored(pullRequest(12, "me", 600, 40, NOW.minus(Duration.ofDays(12)), Optional.of(NOW.minus(Duration.ofDays(1)))), review("riley", "c1"), review("riley", "c2"),
                review("sam", "c3"));
        stored(pullRequest(34, "riley", 100, 20, NOW.minus(Duration.ofDays(4)), Optional.of(NOW.minus(Duration.ofHours(2)))), review("me", "c1"), review("me", "c2"));
        stored(pullRequest(35, "sam", 10, 0, NOW.minus(Duration.ofDays(1)), Optional.empty()), review("me", "c1"));
        when(pullRequests.findCheckRepairs(12)).thenReturn(ImmutableList.of(NOW.minus(Duration.ofDays(2))));
        ActivityStore activities = mock(ActivityStore.class);
        when(activities.since(any())).thenReturn(ImmutableList.of(
                activity(Activity.Verb.ANSWERED, "task:7f3c", "Add a cache", 5),
                activity(Activity.Verb.ANSWERED, "task:7f3c", "Add a cache", 4),
                activity(Activity.Verb.APPROVED, "owner/repo#34", "Route reads by client tags", 3),
                activity(Activity.Verb.REVIEWED, "owner/repo#35", "Fix the cache key for views", 2),
                activity(Activity.Verb.LESSON_KEPT, "memory:m1", "Read snapshot ids from committed metadata", 2),
                activity(Activity.Verb.SHIPPED, "owner/repo#12", "Expose snapshot id in table metadata", 1),
                activity(Activity.Verb.MERGED, "owner/repo#12", "Expose snapshot id in table metadata", 1),
                activity(Activity.Verb.READ, "owner/repo#41", "Parallelize manifest reads", 1),
                activity(Activity.Verb.PICK_OPENED, "owner/repo#41", "Parallelize manifest reads", 1),
                activity(Activity.Verb.PICK_FINISHED, "owner/repo#34", "Route reads by client tags", 1)));
        CredentialService credentials = mock(CredentialService.class);
        when(credentials.cachedLogin()).thenReturn(Optional.of("me"));
        Gains gains = new Gains(activities, pullRequests, details, credentials, Clock.fixed(NOW, ZoneOffset.UTC));

        assertThat(gains.recent(Duration.ofDays(7))).containsExactly(
                // riley's change merged two hours ago after the user reviewed two of its commits.
                new Gain(Gain.Kind.UNBLOCKED, NOW.minus(Duration.ofHours(2)), "owner/repo#34", "Route reads by client tags", Optional.of("owner/repo"), 1 + 2,
                        Optional.of(new Gain.Facts(120, 3, 2, 0)), Optional.of("riley")),
                // 640 lines, open 11 days, three commits reviewed: two rounds after the first; one failed check fixed. Merging it is the same gain.
                new Gain(Gain.Kind.SHIPPED, NOW.minus(Duration.ofDays(1)), "owner/repo#12", "Expose snapshot id in table metadata", Optional.of("owner/repo"), 3 + 2 + 2 + 1,
                        Optional.of(new Gain.Facts(640, 11, 2, 1)), Optional.empty()),
                new Gain(Gain.Kind.LEARNED, NOW.minus(Duration.ofDays(2)), "memory:m1", "Read snapshot ids from committed metadata", Optional.of("owner/repo"), 1,
                        Optional.empty(), Optional.empty()),
                // An agent the user let go on is unblocked once, from the latest answer; a pick's feedback is no gain.
                new Gain(Gain.Kind.UNBLOCKED, NOW.minus(Duration.ofDays(4)), "task:7f3c", "Add a cache", Optional.of("owner/repo"), 1, Optional.empty(), Optional.empty()));
    }

    @Test
    void readsAMergeOlderThanTheLedgerFromItsStoredRowAlone()
    {
        PullRequest own = pullRequest(12, "me", 600, 40, NOW.minus(Duration.ofDays(130)), Optional.of(NOW.minus(Duration.ofDays(119))));
        stored(own, review("riley", "c1"), review("riley", "c2"), review("sam", "c3"));
        PullRequest reviewed = pullRequest(34, "riley", 100, 20, NOW.minus(Duration.ofDays(124)), Optional.of(NOW.minus(Duration.ofDays(121))));
        stored(reviewed, review("me", "c1"), review("me", "c2"));
        PullRequest other = pullRequest(35, "sam", 10, 0, NOW.minus(Duration.ofDays(125)), Optional.of(NOW.minus(Duration.ofDays(122))));
        stored(other, review("riley", "c1"));
        // A pass the app saw after the merge is no repair.
        when(pullRequests.findCheckRepairs(12)).thenReturn(ImmutableList.of(NOW.minus(Duration.ofDays(125)), NOW.minus(Duration.ofDays(124)),
                NOW.minus(Duration.ofDays(123)), NOW.minus(Duration.ofDays(100))));
        CredentialService credentials = mock(CredentialService.class);
        when(credentials.cachedLogin()).thenReturn(Optional.of("me"));
        Gains gains = new Gains(mock(ActivityStore.class), pullRequests, details, credentials, Clock.fixed(NOW, ZoneOffset.UTC));

        // Three failed checks fixed weigh two.
        assertThat(gains.merged(own)).contains(new Gain(Gain.Kind.SHIPPED, NOW.minus(Duration.ofDays(119)), "owner/repo#12", "Title", Optional.of("owner/repo"), 3 + 2 + 2 + 2,
                Optional.of(new Gain.Facts(640, 11, 2, 3)), Optional.empty()));
        assertThat(gains.merged(reviewed)).contains(new Gain(Gain.Kind.UNBLOCKED, NOW.minus(Duration.ofDays(121)), "owner/repo#34", "Title", Optional.of("owner/repo"), 1 + 2,
                Optional.of(new Gain.Facts(120, 3, 2, 0)), Optional.of("riley")));
        assertThat(gains.merged(other)).isEmpty();
    }

    private void stored(PullRequest pr, PrReviewState... reviews)
    {
        when(pullRequests.findIdByRepoAndNumber("owner/repo", pr.number())).thenReturn(Optional.of(pr.id()));
        when(pullRequests.findById(pr.id())).thenReturn(Optional.of(pr));
        StoredPrDetail detail = mock(StoredPrDetail.class, withSettings().mockMaker(MockMakers.INLINE));
        when(detail.reviews()).thenReturn(ImmutableList.copyOf(reviews));
        when(details.find(pr.id())).thenReturn(Optional.of(detail));
    }

    private static PullRequest pullRequest(int number, String author, int additions, int deletions, Instant created, Optional<Instant> merged)
    {
        return new PullRequest(number, "owner/repo", number, "Title", author, "https://github.com/owner/repo/pull/" + number, created, created,
                PullRequest.Origin.AUTHORED, ImmutableList.of(), null, false, null, null, null, ImmutableList.of(), null, additions, deletions, 0,
                merged.isPresent() ? "closed" : "open", merged.orElse(null), merged.orElse(null), null, null, null, null, null, null, null, null);
    }

    private static PrReviewState review(String login, String commit)
    {
        return new PrReviewState(1L, login, "", false, "COMMENTED", Instant.EPOCH, "", "", commit);
    }

    private static Activity activity(Activity.Verb verb, String subject, String title, int daysAgo)
    {
        return new Activity(verb + ":" + subject + "@" + daysAgo, NOW.minus(Duration.ofDays(daysAgo)), verb, Optional.of("owner/repo"), subject, title);
    }
}
