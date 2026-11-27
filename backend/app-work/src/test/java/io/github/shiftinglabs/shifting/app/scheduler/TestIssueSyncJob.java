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
package io.github.shiftinglabs.shifting.app.scheduler;

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.app.service.settings.AppSettingsService;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceIssueService;
import io.github.shiftinglabs.shifting.core.domain.RepoRef;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.domain.Workspace.Topology;
import io.github.shiftinglabs.shifting.core.hosting.HostingProvider;
import io.github.shiftinglabs.shifting.core.hosting.HostingServer;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TestIssueSyncJob
{
    @Test
    void scheduledSyncVisitsEachWorkspaceUsingItsSelectedAccount()
    {
        WorkspaceIssueService issues = mock(WorkspaceIssueService.class);
        WorkspaceStore workspaces = mock(WorkspaceStore.class);
        Workspace gitlab = workspace("gitlab", 1, new HostingServer(HostingProvider.GITLAB,
                URI.create("https://gitlab.com"), URI.create("https://gitlab.com/api/v4")));
        when(workspaces.findAll()).thenReturn(ImmutableList.of(gitlab, workspace("first", 1), workspace("second", 1), workspace("third", 2)));

        new IssueSyncJob(issues, workspaces, mock(AppSettingsService.class)).tick();

        // A full sync is due only after a few hours; the recent refresh keeps the stored issues current in between.
        verify(issues).refreshIssuesOlderThan("gitlab", Duration.ofHours(4));
        verify(issues).refreshIssuesOlderThan("first", Duration.ofHours(4));
        verify(issues).refreshIssuesOlderThan("second", Duration.ofHours(4));
        verify(issues).refreshIssuesOlderThan("third", Duration.ofHours(4));
        verify(issues, times(4)).refreshIssuesOlderThan(ArgumentMatchers.anyString(), ArgumentMatchers.any());
        verify(issues, never()).refreshIssues(ArgumentMatchers.anyString());
    }

    private static Workspace workspace(String id, long repositoryId)
    {
        return workspace(id, repositoryId, HostingServer.GITHUB_COM);
    }

    private static Workspace workspace(String id, long repositoryId, HostingServer server)
    {
        RepoRef repository = RepoRef.of("owner", "repo-" + repositoryId);
        Instant now = Instant.parse("2026-08-22T00:00:00Z");
        return new Workspace(
                id,
                id,
                repositoryId,
                repository,
                Optional.empty(),
                Optional.empty(),
                repositoryId,
                repository,
                Topology.DIRECT,
                "main",
                "https://github.com/" + repository.fullName() + ".git",
                Optional.empty(),
                Optional.empty(),
                "/tmp/shifting-issue-sync/" + id,
                Optional.of(now),
                Optional.of(now),
                0,
                now,
                now,
                server);
    }
}
