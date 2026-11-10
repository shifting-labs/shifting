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

import com.bytequay.app.service.hosting.HostingReadSession;
import com.bytequay.app.service.pr.PullRequestRead;
import com.bytequay.app.service.pr.PullRequestRefreshService;
import com.bytequay.app.service.pr.PullRequestService;
import com.bytequay.app.workspace.WorkspaceHostingService;
import com.bytequay.core.domain.CachedPrMetadata;
import com.bytequay.core.domain.FetchedPullRequest;
import com.bytequay.core.domain.PrDetailFreshness;
import com.bytequay.core.domain.PrRawDetail;
import com.bytequay.core.domain.PullRequest;
import com.bytequay.core.hosting.HostingAccess;
import com.bytequay.core.hosting.HostingFailure;
import com.bytequay.core.hosting.HostingInstance;
import com.bytequay.core.hosting.HostingPullRequest;
import com.bytequay.core.hosting.HostingPullRequestSnapshot;
import com.bytequay.core.hosting.HostingRepository;
import com.bytequay.core.hosting.WorkspaceHostingBinding;
import com.bytequay.core.store.PrDetailStore;
import com.bytequay.core.store.PrDiffStore;
import com.bytequay.core.store.PullRequestStore;
import com.bytequay.core.store.WorkspaceStore;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;

import static com.bytequay.app.service.credentials.CredentialService.GITHUB_SERVER;
import static com.bytequay.core.hosting.HostingPullRequestSnapshot.CONNECTED_ACCOUNT;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class TestCompanionPullRequestRefresh
{
    private static final Instant NOW = Instant.ofEpochSecond(1_800_000_000);
    private static final String HEAD = "a".repeat(40);
    private static final String BASE = "b".repeat(40);
    private final CompanionCatalogService catalog = mock(CompanionCatalogService.class);
    private final WorkspaceStore workspaces = mock(WorkspaceStore.class);
    private final WorkspaceHostingService hosting = mock(WorkspaceHostingService.class);
    private final PullRequestStore rows = mock(PullRequestStore.class);
    private final PrDetailStore details = mock(PrDetailStore.class);
    private final PrDiffStore diffs = mock(PrDiffStore.class);
    private final PullRequestService requests = mock(PullRequestService.class);
    private final PullRequestRefreshService refresh = mock(PullRequestRefreshService.class);
    private final CompanionPullRequestRefresh reader = new CompanionPullRequestRefresh(catalog, workspaces, hosting, rows, details, diffs, requests, refresh,
            Clock.fixed(NOW, ZoneOffset.UTC));
    private final PrRawDetail raw = new PrRawDetail("Change", "https://github.com/example/project/pull/7", "open", "alice", "", NOW, NOW, null,
            "Body", ImmutableList.of(), ImmutableMap.of(), ImmutableList.of(), null, false, null, null, 1, 1, 1, 1, ImmutableList.of("bob"), HEAD, "feature", "main", BASE);
    private final PullRequestRead route = new PullRequestRead(new HostingReadSession(8, CONNECTED_ACCOUNT, new HostingAccess(
            new HostingInstance(1, GITHUB_SERVER.provider(), GITHUB_SERVER.webBaseUrl(), GITHUB_SERVER.apiBaseUrl()), "test-token")),
            new HostingRepository(70, 1, "42", "example/project", URI.create("https://github.com/example/project"), URI.create("https://github.com/example/project.git"),
                    Optional.empty(), Optional.of("main")), 7, "alice");

    @BeforeEach
    void setup()
    {
        when(catalog.watchedWorkspace("workspace")).thenReturn(TestCompanionCatalogService.workspace("workspace", "Project"));
        when(workspaces.findHostingBinding("workspace")).thenReturn(Optional.of(new WorkspaceHostingBinding("workspace", 8, 70, Optional.empty())));
        when(hosting.cachedPullRequest("workspace", 7)).thenReturn(Optional.of(snapshot(8)));
        when(rows.findByHostingRepository(70, 7)).thenReturn(Optional.of(TestCompanionCatalogService.row(snapshot(8).pullRequest())));
        when(details.findMetadata(42)).thenReturn(Optional.of(new CachedPrMetadata(raw, Optional.of("8:hosting-account:70"), Optional.of(true), ImmutableList.of())));
        when(details.findFreshness(42)).thenReturn(new PrDetailFreshness(Optional.of(NOW), Optional.of(NOW), Optional.of(NOW), Optional.of(NOW)));
        when(requests.prepareRead("workspace", "example/project", 7)).thenReturn(route);
    }

    @Test
    void freshSelectedOverviewNeedsNoProviderCallOrFullDetailHydration()
    {
        reader.ensure("workspace", 7, "overview", Optional.empty());
        verifyNoInteractions(requests, refresh);
        verify(details, never()).find(42);
    }

    @Test
    void aMissingSelectedSectionUsesOnlyTheCapturedRepositoryRead()
    {
        when(details.findFreshness(42)).thenReturn(new PrDetailFreshness(Optional.of(NOW), Optional.empty(), Optional.of(NOW), Optional.empty()));
        reader.ensure("workspace", 7, "discussion", Optional.of(HEAD));
        verify(refresh).refreshDetail(route);
        verify(refresh, never()).refreshChecks(any());
    }

    @Test
    void changedBindingDuringProviderReadNeverContinuesWithAnotherAccount()
    {
        when(details.findMetadata(42)).thenReturn(Optional.empty());
        doAnswer(ignored -> {
            when(workspaces.findHostingBinding("workspace")).thenReturn(Optional.of(new WorkspaceHostingBinding("workspace", 9, 70, Optional.empty())));
            return null;
        }).when(refresh).refreshDetail(route);
        assertThatThrownBy(() -> reader.ensure("workspace", 7, "overview", Optional.empty())).isInstanceOf(CompanionReadUnavailable.class);
        verify(refresh, never()).refreshChecks(any());
    }

    @Test
    void aChangedDisplayedHeadDoesNotReadTheRequestedDiff()
    {
        when(details.findMetadata(42)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> reader.ensure("workspace", 7, "files", Optional.of("c".repeat(40)))).isInstanceOf(CompanionReadUnavailable.class);
        verify(refresh, never()).refreshDiffFiles(any(), any(), any());
    }

    @Test
    void providerFailureIsNotReclassifiedAsUnavailableLocalScope()
    {
        when(details.findMetadata(42)).thenReturn(Optional.empty());
        HostingFailure failure = new HostingFailure(HostingFailure.Kind.MISSING_OR_INACCESSIBLE, "Provider unavailable");
        doThrow(failure).when(refresh).refreshDetail(route);
        assertThatThrownBy(() -> reader.ensure("workspace", 7, "overview", Optional.empty())).isSameAs(failure);
        verify(refresh, never()).refreshChecks(any());
    }

    @Test
    void absentCacheAfterRefreshDoesNotClaimTheDisplayedHeadChanged()
    {
        when(hosting.cachedPullRequest("workspace", 7)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> reader.ensure("workspace", 7, "files", Optional.of(HEAD))).isExactlyInstanceOf(ResponseStatusException.class);
        verify(refresh, never()).refreshDiffFiles(any(), any(), any());
    }

    @Test
    void anIncompleteCachedHeadDoesNotClaimTheDisplayedHeadChanged()
    {
        PrRawDetail incomplete = new PrRawDetail(raw.title(), raw.htmlUrl(), raw.state(), raw.author(), raw.authorAvatarUrl(), raw.createdAt(), raw.updatedAt(), raw.mergedAt(),
                raw.body(), raw.labels(), raw.labelColors(), raw.assignees(), raw.milestone(), raw.draft(), raw.mergeable(), raw.mergeableState(), raw.additions(),
                raw.deletions(), raw.changedFiles(), raw.requestedReviewerCount(), raw.requestedReviewers(), null, raw.headRef(), raw.baseRef(), raw.baseSha());
        HostingPullRequestSnapshot original = snapshot(8);
        when(hosting.cachedPullRequest("workspace", 7)).thenReturn(Optional.of(new HostingPullRequestSnapshot(original.request(), original.accountId(),
                original.credentialScope(), original.pullRequest(), incomplete, original.etag(), original.validatedAt())));
        assertThatThrownBy(() -> reader.ensure("workspace", 7, "files", Optional.of(HEAD))).isExactlyInstanceOf(ResponseStatusException.class);
        verify(refresh, never()).refreshDiffFiles(any(), any(), any());
    }

    private HostingPullRequestSnapshot snapshot(long account)
    {
        FetchedPullRequest summary = new FetchedPullRequest(11L, "example/project", 7, "Change", "alice", "https://github.com/example/project/pull/7", NOW, NOW,
                PullRequest.Origin.AUTHORED, ImmutableList.of(), ImmutableMap.of(), false, "open", null, null, ImmutableList.of("bob"), null, null, "feature");
        return new HostingPullRequestSnapshot(new HostingPullRequest(12, 70, 7), account, CONNECTED_ACCOUNT, summary, raw, Optional.empty(), NOW);
    }
}
