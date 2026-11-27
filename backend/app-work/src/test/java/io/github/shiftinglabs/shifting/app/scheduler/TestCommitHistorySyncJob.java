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
import io.github.shiftinglabs.shifting.app.git.CommitHistoryRef;
import io.github.shiftinglabs.shifting.app.git.CommitHistoryRef.Source;
import io.github.shiftinglabs.shifting.app.git.CommitHistoryService;
import io.github.shiftinglabs.shifting.app.service.settings.AppSettingsService;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceRepositoryService;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceSummary;
import io.github.shiftinglabs.shifting.core.domain.CommitRefreshStatus;
import io.github.shiftinglabs.shifting.core.domain.Workspace.Topology;
import io.github.shiftinglabs.shifting.core.hosting.HostingCapabilities;
import io.github.shiftinglabs.shifting.core.hosting.HostingServer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;

import static io.github.shiftinglabs.shifting.core.domain.CommitRefreshStatus.State.IDLE;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TestCommitHistorySyncJob
{
    private static final Instant NOW = Instant.parse("2026-08-23T00:00:00Z");

    private WorkspaceRepositoryService workspaces;
    private CommitHistoryService commits;
    private CommitHistorySyncJob job;

    @BeforeEach
    void setUp()
    {
        workspaces = mock(WorkspaceRepositoryService.class);
        commits = mock(CommitHistoryService.class);
        job = new CommitHistorySyncJob(workspaces, commits, mock(AppSettingsService.class), Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void scheduledTickRefreshesStaleAndUnsyncedWorkspacesAndExplicitUpstreams()
    {
        WorkspaceSummary linked = workspace("linked", true, true, 200);
        WorkspaceSummary direct = workspace("direct", true, false, 300);
        WorkspaceSummary fresh = workspace("fresh", true, false, 400);
        WorkspaceSummary recentFailure = workspace("recent-failure", true, false, 500);
        WorkspaceSummary unsynced = workspace("unsynced", false, false, 600);
        when(workspaces.listWorkspaces()).thenReturn(ImmutableList.of(linked, direct, fresh, recentFailure, unsynced));
        when(commits.getRefreshStatus("linked")).thenReturn(new CommitRefreshStatus("linked", CommitRefreshStatus.State.IDLE, Optional.empty(), Optional.empty(),
                Optional.empty()));
        when(commits.getRefreshStatus("direct")).thenReturn(failedAttempt("direct", NOW.minusSeconds(901)));
        when(commits.getRefreshStatus("fresh")).thenReturn(success("fresh", NOW.minusSeconds(60)));
        when(commits.getRefreshStatus("recent-failure"))
                .thenReturn(failedAttempt("recent-failure", NOW.minusSeconds(60)));
        when(commits.getRefreshStatus("unsynced")).thenReturn(new CommitRefreshStatus("unsynced", CommitRefreshStatus.State.IDLE, Optional.empty(), Optional.empty(),
                Optional.empty()));

        job.tick();

        Instant staleBefore = NOW.minusSeconds(900);
        verify(commits).refreshIfDue("linked", ImmutableList.of(
                new CommitHistoryRef(Source.WORKSPACE, "main"),
                new CommitHistoryRef(Source.UPSTREAM, "upstream-main")), staleBefore);
        verify(commits).refreshIfDue("direct", ImmutableList.of(new CommitHistoryRef(Source.WORKSPACE, "main")), staleBefore);
        verify(commits, never()).refreshIfDue("fresh", ImmutableList.of(new CommitHistoryRef(Source.WORKSPACE, "main")), staleBefore);
        verify(commits, never()).refreshIfDue("recent-failure", ImmutableList.of(new CommitHistoryRef(Source.WORKSPACE, "main")), staleBefore);
        verify(commits).refreshIfDue("unsynced", ImmutableList.of(new CommitHistoryRef(Source.WORKSPACE, "main")), staleBefore);
    }

    @Test
    void dueRefreshUsesTheSameDirectServicePath()
    {
        WorkspaceSummary due = workspace("due", true, false, 700);
        WorkspaceSummary recentFailure = workspace("recent-failure", true, false, 800);
        when(workspaces.listWorkspaces()).thenReturn(ImmutableList.of(due, recentFailure));
        when(commits.getRefreshStatus("due")).thenReturn(new CommitRefreshStatus("due", CommitRefreshStatus.State.IDLE, Optional.empty(), Optional.empty(), Optional.empty()));
        when(commits.getRefreshStatus("recent-failure"))
                .thenReturn(failedAttempt("recent-failure", NOW.minusSeconds(60)));

        job.refreshDue();

        Instant staleBefore = NOW.minusSeconds(900);
        verify(commits).refreshIfDue("due", ImmutableList.of(new CommitHistoryRef(Source.WORKSPACE, "main")), staleBefore);
        verify(commits, never()).refreshIfDue("recent-failure", ImmutableList.of(new CommitHistoryRef(Source.WORKSPACE, "main")), staleBefore);
    }

    @Test
    void missingWorkspaceDoesNotStopLaterRefreshes()
    {
        WorkspaceSummary removed = workspace("removed", true, false, 900);
        WorkspaceSummary due = workspace("due", true, false, 901);
        when(workspaces.listWorkspaces()).thenReturn(ImmutableList.of(removed, due));
        when(commits.getRefreshStatus("removed")).thenThrow(new IllegalArgumentException("workspace removed"));
        when(commits.getRefreshStatus("due")).thenReturn(new CommitRefreshStatus("due", CommitRefreshStatus.State.IDLE, Optional.empty(), Optional.empty(), Optional.empty()));

        job.refreshDue();

        verify(commits).refreshIfDue("due", ImmutableList.of(new CommitHistoryRef(Source.WORKSPACE, "main")), NOW.minusSeconds(900));
    }

    private static CommitRefreshStatus success(String workspaceId, Instant succeededAt)
    {
        return new CommitRefreshStatus(workspaceId, IDLE, Optional.of(succeededAt), Optional.of(succeededAt), Optional.empty());
    }

    private static CommitRefreshStatus failedAttempt(String workspaceId, Instant attemptedAt)
    {
        return new CommitRefreshStatus(
                workspaceId,
                CommitRefreshStatus.State.FAILED,
                Optional.of(attemptedAt),
                Optional.empty(),
                Optional.of("Refresh failed. Reference: example-reference"));
    }

    private static WorkspaceSummary workspace(String id, boolean codeAvailable, boolean linked, long repositoryId)
    {
        return new WorkspaceSummary(
                id,
                "Example " + id,
                repositoryId,
                "example-owner",
                "example-repository",
                linked ? 100L : null,
                linked ? "example-upstream" : null,
                linked ? "example-source" : null,
                linked ? 100L : repositoryId,
                linked ? "example-upstream" : "example-owner",
                linked ? "example-source" : "example-repository",
                linked ? Topology.FORK : Topology.DIRECT,
                "main",
                linked ? "upstream-main" : null,
                "/managed/" + id,
                codeAvailable ? NOW : null,
                NOW,
                0,
                HostingServer.GITHUB_COM,
                HostingCapabilities.ALL);
    }
}
