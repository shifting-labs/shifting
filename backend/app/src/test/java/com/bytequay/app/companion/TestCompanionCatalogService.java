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

import com.bytequay.app.team.TeamCircle;
import com.bytequay.app.team.TeamDirectory;
import com.bytequay.app.team.TeamMember;
import com.bytequay.app.team.TeamService;
import com.bytequay.app.workspace.WorkspaceHostingService;
import com.bytequay.app.workspace.WorkspacePullRequestPage;
import com.bytequay.app.workspace.WorkspacePullRequestRow;
import com.bytequay.core.domain.FetchedPullRequest;
import com.bytequay.core.domain.PrActivitySummary;
import com.bytequay.core.domain.PullRequest;
import com.bytequay.core.domain.RepoRef;
import com.bytequay.core.domain.Workspace;
import com.bytequay.core.hosting.HostingAccount;
import com.bytequay.core.hosting.WorkspaceHostingBinding;
import com.bytequay.core.store.HostingIdentityStore;
import com.bytequay.core.store.PrDetailStore;
import com.bytequay.core.store.WorkspaceStore;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.stream.IntStream;

import static com.bytequay.core.hosting.HostingServer.GITHUB_COM;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class TestCompanionCatalogService
{
    private static final Instant NOW = Instant.ofEpochSecond(1_800_000_000);
    private static final ObjectMapper MAPPER = new ObjectMapper().findAndRegisterModules();
    private final WorkspaceStore workspaces = mock(WorkspaceStore.class);
    private final WorkspaceHostingService hosting = mock(WorkspaceHostingService.class);
    private final PrDetailStore details = mock(PrDetailStore.class);
    private final TeamService teams = mock(TeamService.class);
    private final HostingIdentityStore identities = mock(HostingIdentityStore.class);
    private final CompanionCatalogService service = new CompanionCatalogService(workspaces, hosting, identities, teams, details, MAPPER, Clock.fixed(NOW, ZoneOffset.UTC));

    @ParameterizedTest
    @CsvSource({"closed,-1", "closed,0", "closed,1", "merged,0", "merged,1"})
    void terminalCardsUseSourceEndTimeAndKeepPageContinuation(String state, long millisecondsUntilExpiry)
    {
        when(workspaces.isWatched("workspace")).thenReturn(true);
        when(workspaces.findById("workspace")).thenReturn(Optional.of(workspace("workspace", "Project")));
        when(workspaces.findHostingBinding("workspace")).thenReturn(Optional.of(new WorkspaceHostingBinding("workspace", 8, 70, Optional.empty())));
        Instant endedAt = NOW.minus(Duration.ofDays(30)).plusMillis(millisecondsUntilExpiry);
        FetchedPullRequest summary = summary("Renamed recently", state, endedAt, state.equals("merged") ? endedAt : null);
        when(hosting.cachedPullRequests("workspace", 2, 20)).thenReturn(new WorkspacePullRequestPage(ImmutableList.of(new WorkspacePullRequestRow(summary, row(summary))), true));
        var page = service.pullRequests("workspace", 2, 20);
        assertThat(page.page()).isEqualTo(2);
        assertThat(page.hasNext()).isTrue();
        assertThat(page.truncated()).isFalse();
        if (millisecondsUntilExpiry > 0) {
            assertThat(page.pullRequests()).singleElement().satisfies(value -> assertThat(value.expiresAt()).contains(NOW.toEpochMilli() + millisecondsUntilExpiry));
        }
        else {
            assertThat(page.pullRequests()).isEmpty();
        }
        FetchedPullRequest unknown = summary("Unverifiable close time", state, null, null);
        when(hosting.cachedPullRequests("workspace", 2, 20)).thenReturn(new WorkspacePullRequestPage(ImmutableList.of(new WorkspacePullRequestRow(unknown, row(unknown))), true));
        assertThat(service.pullRequests("workspace", 2, 20)).satisfies(value -> {
            assertThat(value.pullRequests()).isEmpty();
            assertThat(value.truncated()).isTrue();
            assertThat(value.hasNext()).isTrue();
        });
    }

    @Test
    void retainsAccountScopesForIdenticalRepositoryAndCircleNames()
    {
        when(workspaces.findAll()).thenReturn(ImmutableList.of(workspace("first", "Project"), workspace("second", "Project")));
        when(workspaces.findHostingBinding("first")).thenReturn(Optional.of(new WorkspaceHostingBinding("first", 7, 70, Optional.empty())));
        when(workspaces.findHostingBinding("second")).thenReturn(Optional.of(new WorkspaceHostingBinding("second", 8, 70, Optional.empty())));
        TeamCircle circle = new TeamCircle("same-circle", "Reviewers", "private description", TeamCircle.Avatar.DEFAULT, ImmutableList.of("example/project"),
                ImmutableList.of(new TeamMember(1, "alice", "Alice", "https://example.com/avatar")));
        when(teams.cachedDirectories()).thenReturn(ImmutableList.of(new TeamDirectory(7, "first", GITHUB_COM, ImmutableList.of(circle)),
                new TeamDirectory(8, "second", GITHUB_COM, ImmutableList.of(circle))));
        when(identities.findAccount(7)).thenReturn(Optional.of(new HostingAccount(7, 1, "500", "first-user")));

        var catalog = service.catalog();
        assertThat(catalog.workspaces()).extracting(CompanionReadContract.Workspace::hostingLogin).containsExactly(Optional.of("first-user"), Optional.empty());
        assertThat(catalog.circles()).extracting(CompanionReadContract.Circle::hostingLogin).containsExactly(Optional.of("first-user"), Optional.empty());
        assertThat(catalog.workspaces()).extracting(value -> value.hostingAccountId().orElseThrow()).containsExactly(7L, 8L);
        assertThat(catalog.workspaces()).allMatch(CompanionReadContract.Workspace::watched);
        assertThat(catalog.circles()).extracting(CompanionReadContract.Circle::hostingAccountId).containsExactly(7L, 8L);
        assertThat(catalog.circles().getFirst().repositories()).containsExactly("example/project");
        assertThat(catalog.circles().getFirst().memberLogins()).containsExactly("alice");
        assertThat(catalog.truncated()).isFalse();
        verify(teams, never()).directories();
        verifyNoInteractions(hosting);
    }

    @Test
    void onlyReadsTheRequestedBoundAccountPageAndNeverInfersActionHead()
    {
        Workspace workspace = workspace("second", "Project");
        when(workspaces.isWatched("second")).thenReturn(true);
        when(workspaces.findById("second")).thenReturn(Optional.of(workspace));
        when(workspaces.findHostingBinding("second")).thenReturn(Optional.of(new WorkspaceHostingBinding("second", 8, 70, Optional.empty())));
        FetchedPullRequest summary = summary("Current cached title");
        PullRequest durable = row(summary);
        when(hosting.cachedPullRequests("second", 3, 20)).thenReturn(new WorkspacePullRequestPage(ImmutableList.of(new WorkspacePullRequestRow(summary, durable)), true));

        when(details.findCredentialScope(42)).thenReturn(Optional.of("8:hosting-account:70"));
        when(hosting.viewerLogin("second")).thenReturn(Optional.of("alice"));
        when(details.findLatestActivities(ImmutableSet.of(42L))).thenReturn(ImmutableMap.of(42L, new PrActivitySummary("review_requested", Optional.of("requester"),
                NOW, Optional.empty(), Optional.empty(), Optional.of("ALICE"), Optional.empty(), Optional.empty(), OptionalInt.empty())));
        var page = service.pullRequests("second", 3, 20);
        assertThat(page.hostingAccountId()).isEqualTo(8);
        assertThat(page.hostingRepositoryId()).isEqualTo(70);
        assertThat(page.lastMetadataSyncAt()).contains(NOW.minusSeconds(3600).toEpochMilli());
        assertThat(page.hasNext()).isTrue();
        assertThat(page.pullRequests().getFirst().title()).isEqualTo("Current cached title");
        assertThat(page.pullRequests().getFirst().repository()).isEqualTo("example/project");
        assertThat(page.pullRequests().getFirst().requestedReviewers()).containsExactly("alice", "example/reviewers");
        assertThat(page.pullRequests().getFirst().expectedHead()).isEmpty();
        assertThat(page.pullRequests().getFirst().reviewRequester()).contains("requester");
        when(hosting.viewerLogin("second")).thenReturn(Optional.of("another-viewer"));
        assertThat(service.pullRequests("second", 3, 20).pullRequests().getFirst().reviewRequester()).isEmpty();
        verify(hosting, times(2)).cachedPullRequests("second", 3, 20);
        verifyNoInteractions(teams);
    }

    @Test
    void refusesUnwatchedAndUnboundRepositoriesWithoutProviderReads()
    {
        assertThatThrownBy(() -> service.pullRequests("not-watched", 1, 40)).isInstanceOf(CompanionReadUnavailable.class);
        when(workspaces.isWatched("unbound")).thenReturn(true);
        when(workspaces.findById("unbound")).thenReturn(Optional.of(workspace("unbound", "Project")));
        when(workspaces.findHostingBinding("unbound")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.pullRequests("unbound", 1, 40)).isInstanceOf(CompanionReadUnavailable.class);
        assertThatThrownBy(() -> service.pullRequests("unbound", 1, 101)).isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(hosting);
    }

    @Test
    void escapedJsonStaysBoundedAndOversizedCirclePredicatesAreOmittedIntact()
            throws Exception
    {
        when(workspaces.findAll()).thenReturn(IntStream.range(0, 100).mapToObj(index -> workspace("workspace-" + index, "\u0001".repeat(2000)))
                .collect(toImmutableList()));
        TeamCircle large = new TeamCircle("large", "Large", "", TeamCircle.Avatar.DEFAULT, ImmutableList.of("example/project"),
                IntStream.range(1, 202).mapToObj(index -> new TeamMember(index, "person" + index, "", "")).collect(toImmutableList()));
        when(teams.cachedDirectories()).thenReturn(ImmutableList.of(new TeamDirectory(7, "alice", GITHUB_COM, ImmutableList.of(large))));
        var catalog = service.catalog();
        assertThat(MAPPER.writeValueAsBytes(catalog).length).isLessThanOrEqualTo(128 * 1024);
        assertThat(catalog.workspaces()).hasSizeLessThan(100);
        assertThat(catalog.circles()).isEmpty();
        assertThat(catalog.truncated()).isTrue();
    }

    static Workspace workspace(String id, String name)
    {
        return new Workspace(id, name, 10, RepoRef.of("example", "project"), Optional.empty(), Optional.empty(), 10, RepoRef.of("example", "project"),
                Workspace.Topology.DIRECT, "main", "https://example.com/project.git", Optional.empty(), Optional.empty(), "/private/checkouts/project",
                Optional.empty(), Optional.of(NOW.minusSeconds(3600)), 0, NOW, NOW, GITHUB_COM);
    }

    static PullRequest row(FetchedPullRequest summary)
    {
        return new PullRequest(42, summary.repo(), summary.number(), summary.title(), summary.author(), summary.htmlUrl(), NOW, NOW,
                summary.origin(), ImmutableList.of(), ImmutableMap.of(), false, null, null, null, ImmutableList.of(), null, 1, 1, 0,
                summary.state(), summary.closedAt(), summary.mergedAt(),
                null, null, null, "feature", NOW, null, null, null);
    }

    private static FetchedPullRequest summary(String title)
    {
        return summary(title, "open", null, null);
    }

    private static FetchedPullRequest summary(String title, String state, Instant closedAt, Instant mergedAt)
    {
        return new FetchedPullRequest(11L, "example/project", 7, title, "bob", "https://github.com/example/project/pull/7", NOW, NOW,
                PullRequest.Origin.REVIEW_REQUESTED, ImmutableList.of(), ImmutableMap.of(), false, state, closedAt, mergedAt,
                ImmutableList.of("alice", "example/reviewers"), null, null, "branch");
    }
}
