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
import com.bytequay.core.domain.PrCheckRunState;
import com.bytequay.core.domain.PrDetailFreshness;
import com.bytequay.core.domain.PrRawDetail;
import com.bytequay.core.domain.PullRequest;
import com.bytequay.core.hosting.HostingPullRequest;
import com.bytequay.core.hosting.HostingPullRequestSnapshot;
import com.bytequay.core.hosting.WorkspaceHostingBinding;
import com.bytequay.core.store.PrDetailStore;
import com.bytequay.core.store.PullRequestStore;
import com.bytequay.core.store.WorkspaceStore;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;

import static com.bytequay.core.hosting.HostingPullRequestSnapshot.CONNECTED_ACCOUNT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TestCompanionPullRequestReader
{
    private static final Instant NOW = Instant.ofEpochSecond(1_800_000_000);
    private static final String HEAD = "a".repeat(40);
    private static final ObjectMapper MAPPER = new ObjectMapper().findAndRegisterModules();
    private final CompanionCatalogService catalog = mock(CompanionCatalogService.class);
    private final WorkspaceStore workspaces = mock(WorkspaceStore.class);
    private final WorkspaceHostingService hosting = mock(WorkspaceHostingService.class);
    private final PullRequestStore rows = mock(PullRequestStore.class);
    private final PrDetailStore details = mock(PrDetailStore.class);
    private final CompanionPullRequestReader reader = new CompanionPullRequestReader(catalog, workspaces, hosting, rows, details, MAPPER, Clock.fixed(NOW, ZoneOffset.UTC));
    private final PrRawDetail raw = new PrRawDetail("Change", "https://github.com/example/project/pull/7", "open", "alice", "", NOW, NOW, null,
            "Body", ImmutableList.of(), ImmutableMap.of(), ImmutableList.of(), null, false, null, null, 1, 1, 1, 1, ImmutableList.of("bob"), HEAD, "feature", "main");

    @BeforeEach
    void setup()
    {
        when(catalog.watchedWorkspace("workspace")).thenReturn(TestCompanionCatalogService.workspace("workspace", "Project"));
        when(workspaces.findHostingBinding("workspace")).thenReturn(Optional.of(new WorkspaceHostingBinding("workspace", 8, 70, Optional.empty())));
        when(hosting.cachedPullRequest("workspace", 7)).thenReturn(Optional.of(snapshot(8)));
        when(rows.findByHostingRepository(70, 7)).thenReturn(Optional.of(TestCompanionCatalogService.row(snapshot(8).pullRequest())));
    }

    @Test
    void exactAccountAndHeadMatchExposeOnlyCachedChecksAndPermission()
            throws Exception
    {
        when(details.findMetadata(42)).thenReturn(Optional.of(new CachedPrMetadata(raw, Optional.of("8:hosting-account:70"), Optional.of(true), ImmutableList.of())));
        when(details.findFreshness(42)).thenReturn(new PrDetailFreshness(Optional.of(NOW), Optional.empty(), Optional.of(NOW), Optional.empty()));
        when(details.findCheckRuns(ImmutableSet.of(42L))).thenReturn(ImmutableMap.of(42L,
                ImmutableList.of(new PrCheckRunState(9L, "Tests", "completed", "success", "https://example.com/private-log", "check", NOW, NOW))));
        var result = reader.detail("workspace", 7);
        assertThat(result.expectedHead()).contains(HEAD);
        assertThat(result.viewerCanWrite()).contains(true);
        assertThat(result.checks()).hasSize(1);
        assertThat(result.checksComplete()).isTrue();
        assertThat(result.requestedReviewers()).containsExactly("bob");
        assertThat(result.stale()).isFalse();
        assertThat(MAPPER.writeValueAsString(result)).doesNotContain("private-log", "timeline", "patch");
        verify(details, never()).find(42);
        verify(hosting, never()).readPullRequest("workspace", 7);
    }

    @Test
    void anotherAccountsDetailNeverClaimsPermissionOrChecks()
    {
        when(details.findMetadata(42)).thenReturn(Optional.of(new CachedPrMetadata(raw, Optional.of("9:hosting-account:70"), Optional.of(true), ImmutableList.of())));
        var result = reader.detail("workspace", 7);
        assertThat(result.expectedHead()).contains(HEAD);
        assertThat(result.viewerCanWrite()).isEmpty();
        assertThat(result.checksComplete()).isFalse();
        assertThat(result.checks()).isEmpty();
        verify(details, never()).findCheckRuns(anySet());
    }

    @Test
    void aSnapshotFromAnotherBindingIsRejectedBeforeReadingSharedDetail()
    {
        when(hosting.cachedPullRequest("workspace", 7)).thenReturn(Optional.of(snapshot(9)));
        assertThatThrownBy(() -> reader.detail("workspace", 7)).isInstanceOf(ResponseStatusException.class);
        verify(details, never()).findMetadata(42);
    }

    private HostingPullRequestSnapshot snapshot(long account)
    {
        FetchedPullRequest summary = new FetchedPullRequest(11L, "example/project", 7, "Change", "alice", "https://github.com/example/project/pull/7", NOW, NOW,
                PullRequest.Origin.AUTHORED, ImmutableList.of(), ImmutableMap.of(), false, "open", null, null, ImmutableList.of("bob"), null, null, "feature");
        return new HostingPullRequestSnapshot(new HostingPullRequest(12, 70, 7), account, CONNECTED_ACCOUNT, summary, raw, Optional.empty(), NOW);
    }
}
