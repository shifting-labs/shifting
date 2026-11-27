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
package io.github.shiftinglabs.shifting.app.companion;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.shifting.app.review.ReviewPublicationService;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceHostingService;
import io.github.shiftinglabs.shifting.core.domain.CachedPrMetadata;
import io.github.shiftinglabs.shifting.core.domain.FetchedPullRequest;
import io.github.shiftinglabs.shifting.core.domain.PrRawDetail;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.hosting.HostingPullRequest;
import io.github.shiftinglabs.shifting.core.hosting.HostingPullRequestSnapshot;
import io.github.shiftinglabs.shifting.core.hosting.WorkspaceHostingBinding;
import io.github.shiftinglabs.shifting.core.review.AgentReview;
import io.github.shiftinglabs.shifting.core.review.AgentReviewStore;
import io.github.shiftinglabs.shifting.core.review.ReviewAnchor;
import io.github.shiftinglabs.shifting.core.review.ReviewDraft;
import io.github.shiftinglabs.shifting.core.review.ReviewDraftItem;
import io.github.shiftinglabs.shifting.core.review.ReviewFinding;
import io.github.shiftinglabs.shifting.core.review.ReviewMessage;
import io.github.shiftinglabs.shifting.core.review.ReviewPublication;
import io.github.shiftinglabs.shifting.core.store.PrDetailStore;
import io.github.shiftinglabs.shifting.core.store.PullRequestStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;

import static io.github.shiftinglabs.shifting.core.hosting.HostingPullRequestSnapshot.CONNECTED_ACCOUNT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TestCompanionPullRequestReviewReader
{
    private static final Instant NOW = Instant.ofEpochSecond(1_800_000_000);
    private static final String HEAD = "a".repeat(40);
    private static final String BASE = "b".repeat(40);
    private static final ObjectMapper MAPPER = new ObjectMapper().findAndRegisterModules();
    private final CompanionCatalogService catalog = mock(CompanionCatalogService.class);
    private final WorkspaceStore workspaces = mock(WorkspaceStore.class);
    private final WorkspaceHostingService hosting = mock(WorkspaceHostingService.class);
    private final PullRequestStore rows = mock(PullRequestStore.class);
    private final PrDetailStore details = mock(PrDetailStore.class);
    private final AgentReviewStore reviews = mock(AgentReviewStore.class);
    private final ReviewPublicationService publications = mock(ReviewPublicationService.class);
    private final CompanionPullRequestReviewReader reader = new CompanionPullRequestReviewReader(catalog, workspaces, hosting, rows, details, reviews,
            MAPPER, Clock.fixed(NOW, ZoneOffset.UTC), publications);
    private final PrRawDetail raw = new PrRawDetail("Change", "https://github.com/example/project/pull/7", "open", "alice", "", NOW, NOW, null,
            "Body", ImmutableList.of(), ImmutableMap.of(), ImmutableList.of(), null, false, null, null, 1, 1, 1, 1, ImmutableList.of("bob"), HEAD, "feature", "main", BASE);

    @BeforeEach
    void setup()
    {
        when(catalog.watchedWorkspace("workspace")).thenReturn(TestCompanionCatalogService.workspace("workspace", "Project"));
        when(workspaces.findHostingBinding("workspace")).thenReturn(Optional.of(new WorkspaceHostingBinding("workspace", 8, 70, Optional.empty())));
        when(hosting.cachedPullRequest("workspace", 7)).thenReturn(Optional.of(snapshot(8)));
        when(rows.findByHostingRepository(70, 7)).thenReturn(Optional.of(TestCompanionCatalogService.row(snapshot(8).pullRequest())));
        when(details.findMetadata(42)).thenReturn(Optional.of(new CachedPrMetadata(raw, Optional.of("8:hosting-account:70"), Optional.of(true), ImmutableList.of())));
    }

    @Test
    void refusesAnotherAccountOrHeadBeforeReadingFindings()
    {
        assertThatThrownBy(() -> reader.review("workspace", 7, "c".repeat(40), 1, 2)).isInstanceOf(CompanionReadUnavailable.class);
        when(details.findMetadata(42)).thenReturn(Optional.of(new CachedPrMetadata(raw, Optional.of("9:hosting-account:70"), Optional.of(true), ImmutableList.of())));
        assertThatThrownBy(() -> reader.review("workspace", 7, HEAD, 1, 2)).isInstanceOf(CompanionReadUnavailable.class);
        verify(reviews, never()).findOpenReview(any(), any(), anyInt());
    }

    @Test
    void absentOrIncompleteCacheIsNotAConfirmedIdentityChange()
    {
        when(hosting.cachedPullRequest("workspace", 7)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> reader.review("workspace", 7, HEAD, 1, 2)).isExactlyInstanceOf(ResponseStatusException.class);
        when(hosting.cachedPullRequest("workspace", 7)).thenReturn(Optional.of(snapshot(8, coordinates(null, BASE))));
        assertThatThrownBy(() -> reader.review("workspace", 7, HEAD, 1, 2)).isExactlyInstanceOf(ResponseStatusException.class);
        when(hosting.cachedPullRequest("workspace", 7)).thenReturn(Optional.of(snapshot(8)));
        for (PrRawDetail incomplete : ImmutableList.of(coordinates(null, BASE), coordinates(HEAD, null))) {
            when(details.findMetadata(42)).thenReturn(Optional.of(new CachedPrMetadata(incomplete, Optional.of("8:hosting-account:70"), Optional.of(true), ImmutableList.of())));
            assertThatThrownBy(() -> reader.review("workspace", 7, HEAD, 1, 2)).isExactlyInstanceOf(ResponseStatusException.class);
        }
        when(details.findMetadata(42)).thenReturn(Optional.of(new CachedPrMetadata(raw, Optional.empty(), Optional.of(true), ImmutableList.of())));
        assertThatThrownBy(() -> reader.review("workspace", 7, HEAD, 1, 2)).isExactlyInstanceOf(ResponseStatusException.class);
        verify(reviews, never()).findOpenReview(any(), any(), anyInt());
    }

    @Test
    void privateFindingRetainsItsOldHeadAndDoesNotPublishInvestigation()
            throws Exception
    {
        AgentReview review = new AgentReview("review", "workspace", "example/project", OptionalInt.of(7), OptionalLong.of(42), "task", Optional.empty(),
                AgentReview.State.OPEN, false, Optional.empty(), Optional.of(HEAD), Optional.of(HEAD), 0, NOW, NOW, Optional.empty(), Optional.empty());
        when(reviews.findOpenReview("workspace", "example/project", 7)).thenReturn(Optional.of(review));
        when(reviews.pageFindings("review", 0, 2)).thenReturn(ImmutableList.of(new ReviewFinding("finding", "review", "run", 1, "Check retry", "Result summary",
                Optional.of("private-investigation"), Optional.of("P2"), Optional.empty(), ImmutableList.of(), 1, ReviewFinding.State.OPEN, Optional.empty(),
                "c".repeat(40), false, 0, NOW, NOW, ImmutableList.of(new ReviewFinding.MemoryCitation("memory", "private-memory")),
                ReviewFinding.Origin.AUTOMATIC, Optional.empty())));
        var result = reader.review("workspace", 7, HEAD, 1, 2);
        assertThat(result.findings()).singleElement().satisfies(finding -> {
            assertThat(finding.outdated()).isTrue();
            assertThat(finding.validatedHead()).isEqualTo("c".repeat(40));
        });
        assertThat(MAPPER.writeValueAsString(result)).doesNotContain("private-investigation", "private-memory", "walkthrough", "evidence");
        verify(reviews, never()).listFindings("review");
        verify(reviews, never()).listRuns("review");
    }

    @Test
    void findingCarriesTheFirstLineOfItsCode()
    {
        AgentReview review = new AgentReview("review", "workspace", "example/project", OptionalInt.of(7), OptionalLong.of(42), "task", Optional.empty(),
                AgentReview.State.OPEN, false, Optional.empty(), Optional.of(HEAD), Optional.of(HEAD), 0, NOW, NOW, Optional.empty(), Optional.empty());
        when(reviews.findOpenReview("workspace", "example/project", 7)).thenReturn(Optional.of(review));
        ReviewAnchor anchor = new ReviewAnchor("src/tax/cache.ts", "RIGHT", 41, 43, ImmutableList.of("", "    const key = region.code", "    return key"), ImmutableList.of(42));
        when(reviews.pageFindings("review", 0, 2)).thenReturn(ImmutableList.of(new ReviewFinding("finding", "review", "run", 1, "Cache key ignores currency", "Body",
                Optional.empty(), Optional.of("medium"), Optional.of(anchor), ImmutableList.of(), 1, ReviewFinding.State.OPEN, Optional.empty(),
                HEAD, false, 0, NOW, NOW, ImmutableList.of(), ReviewFinding.Origin.AUTOMATIC, Optional.empty())));
        assertThat(reader.review("workspace", 7, HEAD, 1, 2).findings()).singleElement()
                .satisfies(finding -> assertThat(finding.code()).contains("const key = region.code"));
    }

    /** The PR page shows what a finding's actions need: its revision and version, where it stands in your review, and its questions. */
    @Test
    void findingCarriesItsReviewDraftStateAndQuestions()
    {
        AgentReview review = new AgentReview("review", "workspace", "example/project", OptionalInt.of(7), OptionalLong.of(42), "task", Optional.empty(),
                AgentReview.State.OPEN, false, Optional.empty(), Optional.of(HEAD), Optional.of(HEAD), 0, NOW, NOW, Optional.empty(), Optional.empty());
        when(reviews.findOpenReview("workspace", "example/project", 7)).thenReturn(Optional.of(review));
        ReviewAnchor anchor = new ReviewAnchor("src/tax/cache.ts", "RIGHT", 41, 43, ImmutableList.of("    const key = region.code"), ImmutableList.of(42));
        when(reviews.pageFindings("review", 0, 2)).thenReturn(ImmutableList.of(new ReviewFinding("finding", "review", "run", 1, "Cache key ignores currency", "Body",
                Optional.empty(), Optional.of("medium"), Optional.of(anchor), ImmutableList.of(), 3, ReviewFinding.State.OPEN, Optional.empty(),
                HEAD, false, 5, NOW, NOW, ImmutableList.of(), ReviewFinding.Origin.AUTOMATIC, Optional.empty())));
        when(reviews.listMessages("review")).thenReturn(ImmutableList.of(
                new ReviewMessage("m1", "review", Optional.of("finding"), Optional.empty(), ReviewMessage.Author.USER, "Does this break imports?", 3, "run",
                        Optional.empty(), Optional.empty(), 0, NOW.minusSeconds(120), Optional.empty()),
                new ReviewMessage("m2", "review", Optional.of("finding"), Optional.empty(), ReviewMessage.Author.AGENT, "No, the import retries.", 3, "run",
                        Optional.empty(), Optional.empty(), 0, NOW.minusSeconds(60), Optional.empty())));
        ReviewDraftItem item = new ReviewDraftItem("item", ReviewDraftItem.Source.AGENT_FINDING, Optional.of("finding"), OptionalInt.of(3), "src/tax/cache.ts", "RIGHT", 43,
                OptionalInt.of(41), "Body", true, Optional.empty(), Optional.of(HEAD), OptionalLong.empty());
        when(publications.findDraft(70, 7)).thenReturn(Optional.of(ReviewDraft.empty("draft", "example/project", 7, NOW).withItems(ImmutableList.of(item), NOW)));
        assertThat(reader.review("workspace", 7, HEAD, 1, 2).findings()).singleElement().satisfies(finding -> {
            assertThat(finding.revision()).isEqualTo(3);
            assertThat(finding.version()).isEqualTo(5);
            assertThat(finding.draft()).contains("included");
            assertThat(finding.messages()).extracting(CompanionHomeContract.Message::mine).containsExactly(true, false);
            assertThat(finding.replying()).isFalse();
        });
        // Being sent, then sent: the draft's publication says which.
        ReviewPublication sent = new ReviewPublication("attempt", ReviewPublication.State.PUBLISHED, OptionalLong.empty(), OptionalLong.of(9), Optional.empty(), NOW);
        ReviewDraft posted = ReviewDraft.empty("draft", "example/project", 7, NOW).withItems(ImmutableList.of(item.withPublication(Optional.of(sent))), NOW);
        assertThat(CompanionPullRequestReviewReader.drafted(posted, "finding")).contains("posted");
        assertThat(CompanionPullRequestReviewReader.drafted(posted, "other")).isEmpty();
    }

    private HostingPullRequestSnapshot snapshot(long account)
    {
        return snapshot(account, raw);
    }

    private HostingPullRequestSnapshot snapshot(long account, PrRawDetail detail)
    {
        FetchedPullRequest summary = new FetchedPullRequest(11L, "example/project", 7, "Change", "alice", "https://github.com/example/project/pull/7", NOW, NOW,
                PullRequest.Origin.AUTHORED, ImmutableList.of(), ImmutableMap.of(), false, "open", null, null, ImmutableList.of("bob"), null, null, "feature");
        return new HostingPullRequestSnapshot(new HostingPullRequest(12, 70, 7), account, CONNECTED_ACCOUNT, summary, detail, Optional.empty(), NOW);
    }

    private PrRawDetail coordinates(String head, String base)
    {
        return new PrRawDetail(raw.title(), raw.htmlUrl(), raw.state(), raw.author(), raw.authorAvatarUrl(), raw.createdAt(), raw.updatedAt(), raw.mergedAt(), raw.body(),
                raw.labels(), raw.labelColors(), raw.assignees(), raw.milestone(), raw.draft(), raw.mergeable(), raw.mergeableState(), raw.additions(), raw.deletions(),
                raw.changedFiles(), raw.requestedReviewerCount(), raw.requestedReviewers(), head, raw.headRef(), raw.baseRef(), base);
    }
}
