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
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTurn;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTurnStore;
import io.github.shiftinglabs.shifting.app.companion.CompanionReadContract.FoundRepository;
import io.github.shiftinglabs.shifting.app.companion.CompanionReadContract.HostRepository;
import io.github.shiftinglabs.shifting.app.companion.CompanionReadContract.RepositoryPreview;
import io.github.shiftinglabs.shifting.app.companion.CompanionReadContract.RepositorySearch;
import io.github.shiftinglabs.shifting.app.service.credentials.CredentialService;
import io.github.shiftinglabs.shifting.app.workspace.RepositorySearchResult;
import io.github.shiftinglabs.shifting.app.workspace.WatchRepositoryPreview;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceRepositoryService;
import io.github.shiftinglabs.shifting.core.domain.RepoRef;
import io.github.shiftinglabs.shifting.core.domain.UserProfile;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import org.junit.jupiter.api.Test;
import org.mockito.MockMakers;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class TestCompanionRepositoryReader
{
    private final WorkspaceRepositoryService repositories = mock(WorkspaceRepositoryService.class);
    private final CredentialService credentials = mock(CredentialService.class);
    private final WorkspaceStore workspaces = mock(WorkspaceStore.class);
    private final AgentTaskStore tasks = mock(AgentTaskStore.class);
    private final AgentTurnStore turns = mock(AgentTurnStore.class);

    TestCompanionRepositoryReader()
    {
        UserProfile profile = mock(UserProfile.class, withSettings().mockMaker(MockMakers.INLINE));
        when(profile.login()).thenReturn("Owner");
        when(credentials.resolveGitHubCredential()).thenReturn(new CredentialService.GitHubCredential("token", profile));
    }

    @Test
    void aSearchSaysWhichRepositoriesAreYoursAndWhichAreAlreadyHere()
    {
        when(repositories.searchRepositories("site", CompanionRepositoryReader.LIMIT + 1)).thenReturn(IntStream.rangeClosed(1, CompanionRepositoryReader.LIMIT + 1)
                .mapToObj(id -> found(id, id == 2 ? "example-org" : "owner", id == 1 ? "public" : "private", id == 1 ? Optional.of("workspace-1") : Optional.empty()))
                .toList());

        RepositorySearch search = reader(5).search("site");

        assertThat(search.truncated()).isTrue();
        assertThat(search.repositories()).hasSize(CompanionRepositoryReader.LIMIT);
        assertThat(search.repositories().get(0)).isEqualTo(new FoundRepository(1, "owner/site-1", "owner", Optional.empty(), "public", true, Optional.of("workspace-1"),
                Optional.of(1_000L)));
        assertThat(search.repositories().get(1).yours()).isFalse();
        assertThat(search.generatedAt()).isEqualTo(5);
    }

    @Test
    void aPreviewNamesTheForkAddingCreates()
    {
        RepoRef upstream = RepoRef.of("example-org", "site-docs");
        RepoRef fork = RepoRef.of("owner", "site-docs");
        when(repositories.previewWatch(9, Optional.empty())).thenReturn(new WatchRepositoryPreview(9, upstream, "public", Workspace.Topology.FORK,
                Workspace.Topology.FORK, true, Optional.empty(), Optional.empty(), 9, upstream, "main", "upstream/main", "origin", false, fork, true, upstream, "fingerprint",
                Optional.empty()));

        RepositoryPreview preview = reader(5).preview(9);

        assertThat(preview).isEqualTo(new RepositoryPreview(1, 5, 9, "example-org/site-docs", "example-org", "public", false, Optional.of("owner/site-docs"), true,
                Optional.empty()));
    }

    @Test
    void theHostsRepositoriesCarryGitHubsVisibilityAskedAtMostHourly()
    {
        Workspace website = workspace("workspace-1", 11, "owner", "website");
        Workspace api = workspace("workspace-2", 12, "example-org", "site-api");
        when(workspaces.findAll()).thenReturn(ImmutableList.of(website, api));
        when(workspaces.isWatched("workspace-1")).thenReturn(true);
        when(workspaces.isWatched("workspace-2")).thenReturn(true);
        AgentTask running = task();
        List<AgentTask> apiTasks = ImmutableList.of(running, task(), task());
        when(tasks.listByWorkspace("workspace-2")).thenReturn(apiTasks);
        when(turns.findActive(running.id())).thenReturn(Optional.of(mock(AgentTurn.class, withSettings().mockMaker(MockMakers.INLINE))));
        when(repositories.searchRepositories("owner/website", 1)).thenReturn(ImmutableList.of(found(11, "owner", "public", Optional.of("workspace-1"))));
        when(repositories.searchRepositories("example-org/site-api", 1)).thenThrow(new IllegalStateException("GitHub is down"));

        List<HostRepository> first = reader(5).repositories().repositories();
        CompanionRepositoryReader reader = reader(5);
        reader.repositories();
        List<HostRepository> later = reader.repositories().repositories();

        assertThat(first).containsExactly(new HostRepository("workspace-1", "owner/website", "owner", true, "public", 0, 0),
                new HostRepository("workspace-2", "example-org/site-api", "example-org", false, "unknown", 3, 1));
        assertThat(later).isEqualTo(first);
        // Once for the first reader, once for the second, whose second read came from its hour.
        verify(repositories, times(2)).searchRepositories("owner/website", 1);
    }

    private CompanionRepositoryReader reader(long now)
    {
        return new CompanionRepositoryReader(repositories, credentials, workspaces, tasks, turns, Clock.fixed(Instant.ofEpochMilli(now), ZoneOffset.UTC));
    }

    private static Workspace workspace(String id, long repositoryId, String owner, String name)
    {
        Workspace workspace = mock(Workspace.class, withSettings().mockMaker(MockMakers.INLINE));
        when(workspace.id()).thenReturn(id);
        when(workspace.monitoredRepositoryId()).thenReturn(repositoryId);
        when(workspace.monitoredRepository()).thenReturn(RepoRef.of(owner, name));
        return workspace;
    }

    private static AgentTask task()
    {
        AgentTask task = mock(AgentTask.class, withSettings().mockMaker(MockMakers.INLINE));
        when(task.id()).thenReturn(new TaskId(UUID.randomUUID()));
        return task;
    }

    private static RepositorySearchResult found(long id, String owner, String visibility, Optional<String> workspace)
    {
        return new RepositorySearchResult(id, RepoRef.of(owner, "site-" + id), owner + "/site-" + id, Optional.empty(), visibility, false, "main",
                "https://github.com/" + owner + "/site-" + id + ".git", Optional.empty(), true, workspace, Optional.of(Instant.ofEpochMilli(1_000)));
    }
}
