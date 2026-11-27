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
import io.github.shiftinglabs.shifting.app.team.TeamCircle;
import io.github.shiftinglabs.shifting.app.team.TeamDirectory;
import io.github.shiftinglabs.shifting.app.team.TeamMember;
import io.github.shiftinglabs.shifting.app.team.TeamService;
import io.github.shiftinglabs.shifting.core.domain.FetchedPullRequest;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.domain.RepoRef;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.hosting.HostingAccount;
import io.github.shiftinglabs.shifting.core.hosting.WorkspaceHostingBinding;
import io.github.shiftinglabs.shifting.core.store.HostingIdentityStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.stream.IntStream;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static io.github.shiftinglabs.shifting.core.hosting.HostingServer.GITHUB_COM;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TestCompanionCatalogService
{
    private static final Instant NOW = Instant.ofEpochSecond(1_800_000_000);
    private static final ObjectMapper MAPPER = new ObjectMapper().findAndRegisterModules();
    private final WorkspaceStore workspaces = mock(WorkspaceStore.class);
    private final TeamService teams = mock(TeamService.class);
    private final HostingIdentityStore identities = mock(HostingIdentityStore.class);
    private final CompanionCatalogService service = new CompanionCatalogService(workspaces, identities, teams, MAPPER, Clock.fixed(NOW, ZoneOffset.UTC));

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
    }

    @Test
    void refusesUnwatchedRepositories()
    {
        assertThatThrownBy(() -> service.watchedWorkspace("not-watched")).isInstanceOf(CompanionReadUnavailable.class);
        when(workspaces.isWatched("watched")).thenReturn(true);
        when(workspaces.findById("watched")).thenReturn(Optional.of(workspace("watched", "Project")));
        assertThat(service.watchedWorkspace("watched").id()).isEqualTo("watched");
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
}
