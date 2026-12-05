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

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.shifting.app.service.hosting.HostingReadSession;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestRead;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestRefreshService;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestService;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceHostingService;
import io.github.shiftinglabs.shifting.core.domain.CachedPrMetadata;
import io.github.shiftinglabs.shifting.core.domain.FetchedPullRequest;
import io.github.shiftinglabs.shifting.core.domain.PrRawDetail;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.hosting.HostingAccess;
import io.github.shiftinglabs.shifting.core.hosting.HostingFailure;
import io.github.shiftinglabs.shifting.core.hosting.HostingInstance;
import io.github.shiftinglabs.shifting.core.hosting.HostingPullRequest;
import io.github.shiftinglabs.shifting.core.hosting.HostingPullRequestSnapshot;
import io.github.shiftinglabs.shifting.core.hosting.HostingRepository;
import io.github.shiftinglabs.shifting.core.hosting.WorkspaceHostingBinding;
import io.github.shiftinglabs.shifting.core.store.PrDetailStore;
import io.github.shiftinglabs.shifting.core.store.PullRequestStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.net.URI;
import java.time.Instant;
import java.util.Optional;

import static io.github.shiftinglabs.shifting.app.service.credentials.CredentialService.GITHUB_SERVER;
import static io.github.shiftinglabs.shifting.core.hosting.HostingPullRequestSnapshot.CONNECTED_ACCOUNT;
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
    private final PullRequestService requests = mock(PullRequestService.class);
    private final PullRequestRefreshService refresh = mock(PullRequestRefreshService.class);
    private final CompanionPullRequestRefresh reader = new CompanionPullRequestRefresh(catalog, workspaces, hosting, rows, details, requests, refresh);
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
        when(requests.prepareRead("workspace", "example/project", 7)).thenReturn(route);
    }

    @Test
    void freshCachedPullRequestNeedsNoProviderCallOrFullDetailHydration()
    {
        reader.ensure("workspace", 7, HEAD);
        verifyNoInteractions(requests, refresh);
        verify(details, never()).find(42);
    }

    @Test
    void anOldCachedCopyAtTheDisplayedHeadAnswersWithoutTheHost()
    {
        HostingPullRequestSnapshot original = snapshot(8);
        when(hosting.cachedPullRequest("workspace", 7)).thenReturn(Optional.of(new HostingPullRequestSnapshot(original.request(), original.accountId(),
                original.credentialScope(), original.pullRequest(), raw, original.etag(), NOW.minusSeconds(3600))));
        reader.ensure("workspace", 7, HEAD);
        verifyNoInteractions(requests, refresh);
    }

    @Test
    void aDifferentDisplayedHeadReadsTheHostFirst()
    {
        assertThatThrownBy(() -> reader.ensure("workspace", 7, "c".repeat(40))).isInstanceOf(CompanionReadUnavailable.class);
        verify(refresh).refreshDetail(route);
    }

    @Test
    void missingMetadataUsesOnlyTheCapturedRepositoryRead()
    {
        when(details.findMetadata(42)).thenReturn(Optional.empty());
        reader.ensure("workspace", 7, HEAD);
        verify(refresh).refreshDetail(route);
        verify(refresh, never()).refreshChecks(any());
        verify(refresh, never()).refreshDiffFiles(any(), any(), any());
    }

    @Test
    void changedBindingDuringProviderReadNeverContinuesWithAnotherAccount()
    {
        when(details.findMetadata(42)).thenReturn(Optional.empty());
        doAnswer(ignored -> {
            when(workspaces.findHostingBinding("workspace")).thenReturn(Optional.of(new WorkspaceHostingBinding("workspace", 9, 70, Optional.empty())));
            return null;
        }).when(refresh).refreshDetail(route);
        assertThatThrownBy(() -> reader.ensure("workspace", 7, HEAD)).isInstanceOf(CompanionReadUnavailable.class);
    }

    @Test
    void aChangedDisplayedHeadIsReportedAsAChange()
    {
        assertThatThrownBy(() -> reader.ensure("workspace", 7, "c".repeat(40))).isInstanceOf(CompanionReadUnavailable.class);
    }

    @Test
    void providerFailureIsNotReclassifiedAsUnavailableLocalScope()
    {
        when(details.findMetadata(42)).thenReturn(Optional.empty());
        HostingFailure failure = new HostingFailure(HostingFailure.Kind.MISSING_OR_INACCESSIBLE, "Provider unavailable");
        doThrow(failure).when(refresh).refreshDetail(route);
        assertThatThrownBy(() -> reader.ensure("workspace", 7, HEAD)).isSameAs(failure);
    }

    @Test
    void absentCacheAfterRefreshDoesNotClaimTheDisplayedHeadChanged()
    {
        when(hosting.cachedPullRequest("workspace", 7)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> reader.ensure("workspace", 7, HEAD)).isExactlyInstanceOf(ResponseStatusException.class);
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
        assertThatThrownBy(() -> reader.ensure("workspace", 7, HEAD)).isExactlyInstanceOf(ResponseStatusException.class);
    }

    private HostingPullRequestSnapshot snapshot(long account)
    {
        FetchedPullRequest summary = new FetchedPullRequest(11L, "example/project", 7, "Change", "alice", "https://github.com/example/project/pull/7", NOW, NOW,
                PullRequest.Origin.AUTHORED, ImmutableList.of(), ImmutableMap.of(), false, "open", null, null, ImmutableList.of("bob"), null, null, "feature");
        return new HostingPullRequestSnapshot(new HostingPullRequest(12, 70, 7), account, CONNECTED_ACCOUNT, summary, raw, Optional.empty(), NOW);
    }
}
