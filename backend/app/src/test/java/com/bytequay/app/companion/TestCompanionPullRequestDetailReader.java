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
package com.bytequay.app.companion;

import com.bytequay.app.workspace.WorkspaceHostingService;
import com.bytequay.core.domain.CachedPrMetadata;
import com.bytequay.core.domain.FetchedPullRequest;
import com.bytequay.core.domain.PrDetailFreshness;
import com.bytequay.core.domain.PrDiffFileSummary;
import com.bytequay.core.domain.PrDiffPatch;
import com.bytequay.core.domain.PrRawDetail;
import com.bytequay.core.domain.PrTimelineEntry;
import com.bytequay.core.domain.PrTimelineEvent;
import com.bytequay.core.domain.PullRequest;
import com.bytequay.core.hosting.HostingPullRequest;
import com.bytequay.core.hosting.HostingPullRequestSnapshot;
import com.bytequay.core.hosting.WorkspaceHostingBinding;
import com.bytequay.core.review.AgentReview;
import com.bytequay.core.review.AgentReviewStore;
import com.bytequay.core.review.ReviewFinding;
import com.bytequay.core.store.PrDetailStore;
import com.bytequay.core.store.PrDiffStore;
import com.bytequay.core.store.PullRequestStore;
import com.bytequay.core.store.WorkspaceStore;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;

import static com.bytequay.core.hosting.HostingPullRequestSnapshot.CONNECTED_ACCOUNT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TestCompanionPullRequestDetailReader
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
    private final PrDiffStore diffs = mock(PrDiffStore.class);
    private final AgentReviewStore reviews = mock(AgentReviewStore.class);
    private final CompanionPullRequestDetailReader reader = new CompanionPullRequestDetailReader(catalog, workspaces, hosting, rows, details, diffs, reviews,
            MAPPER, Clock.fixed(NOW, ZoneOffset.UTC));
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
        when(details.findFreshness(42)).thenReturn(new PrDetailFreshness(Optional.of(NOW), Optional.of(NOW), Optional.empty(), Optional.of(NOW)));
        when(diffs.defaultValidatedAt(42, BASE, HEAD)).thenReturn(Optional.of(NOW));
    }

    @Test
    void refusesAnotherAccountOrHeadBeforeReadingAnyPatch()
    {
        assertThatThrownBy(() -> reader.patch("workspace", 7, "c".repeat(40), "one.txt")).isInstanceOf(CompanionReadUnavailable.class);
        when(details.findMetadata(42)).thenReturn(Optional.of(new CachedPrMetadata(raw, Optional.of("9:hosting-account:70"), Optional.of(true), ImmutableList.of())));
        assertThatThrownBy(() -> reader.patch("workspace", 7, HEAD, "one.txt")).isInstanceOf(CompanionReadUnavailable.class);
        verify(diffs, never()).defaultPatch(42, BASE, HEAD, "one.txt");
    }

    @Test
    void absentSnapshotOrSectionCacheDoesNotInvalidatePreviousData()
    {
        when(hosting.cachedPullRequest("workspace", 7)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> reader.files("workspace", 7, HEAD, 1, 2)).isExactlyInstanceOf(ResponseStatusException.class);
        when(hosting.cachedPullRequest("workspace", 7)).thenReturn(Optional.of(snapshot(8)));
        when(diffs.defaultValidatedAt(42, BASE, HEAD)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> reader.files("workspace", 7, HEAD, 1, 2)).isExactlyInstanceOf(ResponseStatusException.class);
        when(details.findFreshness(42)).thenReturn(PrDetailFreshness.unknown());
        assertThatThrownBy(() -> reader.discussion("workspace", 7, HEAD, 1, 2)).isExactlyInstanceOf(ResponseStatusException.class);
    }

    @Test
    void incompleteCachedHeadBaseOrCredentialIsNotAConfirmedIdentityChange()
    {
        when(hosting.cachedPullRequest("workspace", 7)).thenReturn(Optional.of(snapshot(8, coordinates(null, BASE))));
        assertThatThrownBy(() -> reader.files("workspace", 7, HEAD, 1, 2)).isExactlyInstanceOf(ResponseStatusException.class);
        when(hosting.cachedPullRequest("workspace", 7)).thenReturn(Optional.of(snapshot(8)));
        for (PrRawDetail incomplete : ImmutableList.of(coordinates(null, BASE), coordinates(HEAD, null))) {
            when(details.findMetadata(42)).thenReturn(Optional.of(new CachedPrMetadata(incomplete, Optional.of("8:hosting-account:70"), Optional.of(true), ImmutableList.of())));
            assertThatThrownBy(() -> reader.files("workspace", 7, HEAD, 1, 2)).isExactlyInstanceOf(ResponseStatusException.class);
        }
        when(details.findMetadata(42)).thenReturn(Optional.of(new CachedPrMetadata(raw, Optional.empty(), Optional.of(true), ImmutableList.of())));
        assertThatThrownBy(() -> reader.files("workspace", 7, HEAD, 1, 2)).isExactlyInstanceOf(ResponseStatusException.class);
    }

    @Test
    void selectedPatchPreservesExactProviderPathAndFitsEscapedJsonBudget()
            throws Exception
    {
        String path = "folder/../one.txt";
        when(diffs.defaultPatch(42, BASE, HEAD, path)).thenReturn(Optional.of(new PrDiffPatch(path, Optional.of("\u0001".repeat(65536)), false)));
        var patch = reader.patch("workspace", 7, HEAD, path);
        assertThat(patch.path()).isEqualTo(path);
        assertThat(patch.expectedHead()).isEqualTo(HEAD);
        assertThat(patch.truncated()).isTrue();
        assertThat(MAPPER.writeValueAsBytes(patch)).hasSizeLessThanOrEqualTo(128 * 1024);
        verify(diffs, never()).find(42, null, null);
    }

    @Test
    void pageUsesOnlyBoundedFileMetadataAndDetectsNextPage()
    {
        when(diffs.defaultFiles(42, BASE, HEAD, 2, 3)).thenReturn(ImmutableList.of(new PrDiffFileSummary("one.txt", "modified", 1, 1, true),
                new PrDiffFileSummary("two.txt", "added", 2, 0, false), new PrDiffFileSummary("three.txt", "added", 1, 0, true)));
        var page = reader.files("workspace", 7, HEAD, 2, 2);
        assertThat(page.files()).extracting(CompanionPullRequestDetailContract.File::path).containsExactly("one.txt", "two.txt");
        assertThat(page.hasNext()).isTrue();
        assertThat(page.truncated()).isFalse();
        verify(diffs, never()).find(42, null, null);
    }

    @Test
    void discussionBoundsLargeBodiesAndNeverLoadsFullDetail()
            throws Exception
    {
        when(details.timelinePage(42, 0, 2)).thenReturn(ImmutableList.of(new PrTimelineEntry(1, new PrTimelineEvent(5L, "commented", "alice", NOW,
                "界".repeat(10000), Optional.empty()))));
        var page = reader.discussion("workspace", 7, HEAD, 1, 2);
        assertThat(page.events()).hasSize(1);
        assertThat(page.truncated()).isTrue();
        assertThat(page.stale()).isFalse();
        assertThat(MAPPER.writeValueAsBytes(page)).hasSizeLessThanOrEqualTo(128 * 1024);
        verify(details, never()).find(42);
        verify(hosting, never()).readPullRequest(any(), anyInt());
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
