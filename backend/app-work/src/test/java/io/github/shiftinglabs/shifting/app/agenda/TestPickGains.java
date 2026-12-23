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
package io.github.shiftinglabs.shifting.app.agenda;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.app.activity.AreaProfiles;
import io.github.shiftinglabs.shifting.app.activity.Growth;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestService;
import io.github.shiftinglabs.shifting.core.domain.AgendaItem;
import io.github.shiftinglabs.shifting.core.domain.AgendaTarget;
import io.github.shiftinglabs.shifting.core.domain.PrReviewState;
import io.github.shiftinglabs.shifting.core.domain.PrTimelineEvent;
import io.github.shiftinglabs.shifting.core.domain.StoredPrDetail;
import io.github.shiftinglabs.shifting.core.store.PrDetailStore;
import io.github.shiftinglabs.shifting.core.store.PullRequestStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockMakers;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class TestPickGains
{
    private static final Instant NOW = AgendaFixtures.NOW;

    private final PullRequestStore rows = mock(PullRequestStore.class);
    private final PullRequestService catalog = mock(PullRequestService.class);
    private final PrDetailStore details = mock(PrDetailStore.class);
    private final AreaProfiles profiles = mock(AreaProfiles.class);
    private final AimProgress progress = mock(AimProgress.class);
    private final Growth growth = mock(Growth.class);
    private final PickGains gains = new PickGains(rows, catalog, details, profiles, progress, growth, Clock.fixed(NOW, ZoneId.systemDefault()));

    @BeforeEach
    void setUp()
    {
        when(rows.findById(41)).thenReturn(Optional.of(AgendaFixtures.pullRequest(41, "owner/repo", 41)));
        when(catalog.listAttentionCandidates()).thenReturn(ImmutableList.of(AgendaFixtures.pullRequest(41, "owner/repo", 41)));
        when(details.find(41)).thenReturn(Optional.empty());
        when(growth.reviewed(any())).thenReturn(ImmutableMap.of());
        when(progress.ownFiles("owner/repo")).thenReturn(ImmutableSet.of("planner/SortOrder.java", "planner/TestSortOrder.java"));
    }

    @Test
    void countsTheFilesTheUserChangedBeforeWithoutTests()
    {
        when(profiles.changedFiles("owner/repo#41")).thenReturn(ImmutableList.of("planner/SortOrder.java", "planner/JoinPlanner.java", "planner/TestSortOrder.java"));
        assertThat(texts()).first().isEqualTo("You changed 1 of its 2 files before");
        when(profiles.changedFiles("owner/repo#41")).thenReturn(ImmutableList.of("planner/SortOrder.java"));
        assertThat(texts()).first().isEqualTo("You changed its file before");
        when(profiles.changedFiles("owner/repo#41")).thenReturn(ImmutableList.of("docs/guide.md"));
        assertThat(texts()).containsExactly("Your first review for leo-brandt in 90 days");
    }

    @Test
    void saysWhoWaitsForAFirstReviewAndSinceWhen()
    {
        detail(ImmutableList.of(), ImmutableList.of(), ImmutableList.of());
        assertThat(texts()).containsExactly("leo-brandt has waited 6 days for a review");
        // A draft waits from the day it was ready, and a bot's review is no answer.
        detail(ImmutableList.of(review("check-bot", true)), ImmutableList.of(new PrTimelineEvent(1L, "ready_for_review", "leo-brandt", NOW.minus(Duration.ofHours(30)), "",
                Optional.empty())), ImmutableList.of());
        assertThat(texts()).containsExactly("leo-brandt has waited 1 day for a review");
        // Someone reviewed it, or the reviews could not be read: nobody is said to wait.
        detail(ImmutableList.of(review("ana-silva", false)), ImmutableList.of(), ImmutableList.of());
        assertThat(texts()).containsExactly("Your first review for leo-brandt in 90 days");
        detail(ImmutableList.of(), ImmutableList.of(), ImmutableList.of(StoredPrDetail.REVIEWS));
        when(growth.reviewed(any())).thenReturn(ImmutableMap.of("leo-brandt", 2));
        assertThat(texts()).isEmpty();
    }

    private void detail(List<PrReviewState> reviews, List<PrTimelineEvent> timeline, List<String> unavailable)
    {
        StoredPrDetail detail = mock(StoredPrDetail.class, withSettings().mockMaker(MockMakers.INLINE));
        when(detail.reviews()).thenReturn(reviews);
        when(detail.timeline()).thenReturn(timeline);
        when(detail.reviewsComplete()).thenReturn(!unavailable.contains(StoredPrDetail.REVIEWS));
        when(detail.timelineComplete()).thenReturn(true);
        when(details.find(41)).thenReturn(Optional.of(detail));
    }

    private static PrReviewState review(String login, boolean bot)
    {
        return new PrReviewState(1L, login, "", bot, "COMMENTED", NOW, "", "", "head");
    }

    private List<String> texts()
    {
        return gains.of(new AgendaItem("pr:owner/repo#41", AgendaItem.Reason.FOCUS, AgendaItem.Action.REVIEW, "PR 41", "", Optional.empty(), Optional.empty(),
                AgendaTarget.pull(41, "owner/repo", 41, Optional.empty()), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(),
                Optional.empty())).stream().map(PickGain::text).toList();
    }
}
