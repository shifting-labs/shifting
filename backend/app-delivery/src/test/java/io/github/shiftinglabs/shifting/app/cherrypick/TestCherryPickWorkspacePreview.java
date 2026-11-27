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
package io.github.shiftinglabs.shifting.app.cherrypick;

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.app.git.command.GitCommandRunner;
import io.github.shiftinglabs.shifting.app.service.credentials.CredentialService;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceException;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceHostingService;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceRelationships;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceRemoteSourceService;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceRepositoryContext;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceRepositoryService;
import io.github.shiftinglabs.shifting.core.cherrypick.MergedPullRequestRange;
import io.github.shiftinglabs.shifting.core.domain.PullRequestRef;
import io.github.shiftinglabs.shifting.core.domain.RemoteSource;
import io.github.shiftinglabs.shifting.core.domain.RepoRef;
import io.github.shiftinglabs.shifting.core.domain.Workspace.Topology;
import io.github.shiftinglabs.shifting.core.store.CommitHistoryStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.OptionalLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TestCherryPickWorkspacePreview
{
    private final WorkspaceRepositoryService workspaces = mock(WorkspaceRepositoryService.class);
    private final MergedPullRequestResolver mergedPullRequests = mock(MergedPullRequestResolver.class);
    private CherryPickPreviewService service;

    @BeforeEach
    void setUp()
    {
        when(workspaces.requireReadyRepository("workspace-id")).thenReturn(context("workspace-id", Path.of("/managed/workspace-id/repository"), Topology.FORK, "upstream"));
        GitCommandRunner git = mock(GitCommandRunner.class);
        // Only the command each workspace request builds is under test, so the range preview stops after receiving it.
        service = spy(new CherryPickPreviewService(git, new CherryPickConflictScout(git), mock(CommitHistoryStore.class), mock(CredentialService.class),
                mock(WorkspaceRemoteSourceService.class), mock(WorkspaceHostingService.class), Clock.systemUTC(), mock(WorkspaceRelationships.class),
                workspaces, mergedPullRequests));
        doThrow(new IllegalArgumentException("stop after capture")).when(service).preview(any());
    }

    @Test
    void derivesLinkedRoutingAndRejectsCherryPickWithoutAnUpstream()
    {
        when(workspaces.requireReadyRepository("direct-id")).thenReturn(context("direct-id", Path.of("/managed/direct-id/repository"), Topology.DIRECT, "origin"));

        assertThatThrownBy(() -> service.preview("workspace-id", Optional.empty(), "477", "478", "master")).hasMessage("stop after capture");
        assertThatThrownBy(() -> service.preview("direct-id", Optional.empty(), "477", "478", "master"))
                .isInstanceOfSatisfying(WorkspaceException.class, failure -> assertThat(failure.code()).isEqualTo("WORKSPACE_REMOTE_SOURCE_INVALID"));

        ArgumentCaptor<PreviewCherryPickRangeCommand> commands = ArgumentCaptor.forClass(PreviewCherryPickRangeCommand.class);
        verify(service).preview(commands.capture());
        assertThat(commands.getValue()).satisfies(command -> {
            assertThat(command.repository()).isEqualTo(Path.of("/managed/workspace-id/repository"));
            assertThat(command.workspaceId()).isEqualTo("workspace-id");
            assertThat(command.sourceRepositoryId()).hasValue(202);
            assertThat(command.sourceRemote()).isEqualTo("upstream");
            assertThat(command.targetRemote()).isEqualTo("upstream");
        });
    }

    @Test
    void rejectsAnUnconfiguredSourceRemoteAndAcceptsAConfiguredOne()
    {
        when(workspaces.requireReadyRepository("direct-id")).thenReturn(context(
                "direct-id",
                Path.of("/managed/direct-id/repository"),
                Topology.DIRECT,
                "origin",
                new RemoteSource("direct-id", "oss", "https://example.com/oss.git")));

        assertThatThrownBy(() -> service.preview("direct-id", Optional.of("injected"), "477", "478", "master"))
                .isInstanceOfSatisfying(WorkspaceException.class, failure -> assertThat(failure.code()).isEqualTo("WORKSPACE_REMOTE_SOURCE_INVALID"));
        assertThatThrownBy(() -> service.preview("direct-id", Optional.of("origin"), "477", "478", "master"))
                .isInstanceOf(WorkspaceException.class)
                .hasMessage("Choose a source other than this workspace's origin.");
        verify(service, never()).preview(any());

        assertThatThrownBy(() -> service.preview("direct-id", Optional.of("oss"), "477", "478", "master")).hasMessage("stop after capture");

        ArgumentCaptor<PreviewCherryPickRangeCommand> commands = ArgumentCaptor.forClass(PreviewCherryPickRangeCommand.class);
        verify(service).preview(commands.capture());
        assertThat(commands.getValue()).satisfies(command -> {
            assertThat(command.sourceRemote()).isEqualTo("oss");
            assertThat(command.sourceRepositoryId()).isEmpty();
            assertThat(command.targetRemote()).isEqualTo("origin");
        });
    }

    @Test
    void keepsTheLinkedUpstreamWhilePreviewingTheRequestedReleaseBranch()
    {
        assertThatThrownBy(() -> service.preview("workspace-id", Optional.empty(), "477", "478", "release/478")).hasMessage("stop after capture");

        ArgumentCaptor<PreviewCherryPickRangeCommand> commands = ArgumentCaptor.forClass(PreviewCherryPickRangeCommand.class);
        verify(service).preview(commands.capture());
        assertThat(commands.getValue()).satisfies(command -> {
            assertThat(command.targetRemote()).isEqualTo("upstream");
            assertThat(command.targetBranch()).isEqualTo("release/478");
            assertThat(command.remoteTrackingRef()).isEqualTo("upstream/release/478");
        });
    }

    @Test
    void previewsExactlyTheLandedCommitsOfAMergedPullRequestFromARepoLineSource()
    {
        when(workspaces.requireReadyRepository("direct-id")).thenReturn(context(
                "direct-id",
                Path.of("/managed/direct-id/repository"),
                Topology.DIRECT,
                "origin",
                new RemoteSource("direct-id", "backport-303", "https://github.com/owner/repository.git")
                        .withRepositoryIdentity(303, RepoRef.of("owner", "repository"))));
        String base = "a".repeat(40);
        String merge = "b".repeat(40);
        PullRequestRef pullRequest = PullRequestRef.of("owner", "repository", 28411);
        var range = new MergedPullRequestRange(pullRequest, 303, "master", Instant.EPOCH, merge, ImmutableList.of(merge), base, ImmutableList.of(merge));
        when(mergedPullRequests.resolve("direct-id", "backport-303", pullRequest)).thenReturn(range);
        doThrow(new IllegalArgumentException("stop after capture")).when(service).preview(any(), eq(range));

        assertThatThrownBy(() -> service.previewPullRequest("direct-id", Optional.of("backport-303"), pullRequest, "release/1")).hasMessage("stop after capture");

        ArgumentCaptor<PreviewCherryPickRangeCommand> commands = ArgumentCaptor.forClass(PreviewCherryPickRangeCommand.class);
        verify(service).preview(commands.capture(), eq(range));
        assertThat(commands.getValue()).satisfies(command -> {
            assertThat(command.sourceRemote()).isEqualTo("backport-303");
            assertThat(command.sourceRepositoryId()).hasValue(303);
            assertThat(command.sourceBaseRef()).isEqualTo(base);
            assertThat(command.sourceTipRef()).isEqualTo(merge);
            assertThat(command.targetBranch()).isEqualTo("release/1");
        });

        assertThatThrownBy(() -> service.previewPullRequest("direct-id", Optional.of("origin"), pullRequest, "release/1"))
                .isInstanceOfSatisfying(WorkspaceException.class, failure -> assertThat(failure.code()).isEqualTo("WORKSPACE_REMOTE_SOURCE_INVALID"));
    }

    @Test
    void passesAnIdentifiedCustomRemoteRepositoryToThePreview()
    {
        when(workspaces.requireReadyRepository("direct-id")).thenReturn(context(
                "direct-id",
                Path.of("/managed/direct-id/repository"),
                Topology.DIRECT,
                "origin",
                new RemoteSource("direct-id", "oss", "https://github.com/owner/repository.git")
                        .withRepositoryIdentity(303, RepoRef.of("owner", "repository"))));

        assertThatThrownBy(() -> service.preview("direct-id", Optional.of("oss"), "477", "478", "master")).hasMessage("stop after capture");

        ArgumentCaptor<PreviewCherryPickRangeCommand> commands = ArgumentCaptor.forClass(PreviewCherryPickRangeCommand.class);
        verify(service).preview(commands.capture());
        assertThat(commands.getValue().sourceRepositoryId()).hasValue(303);
    }

    private static WorkspaceRepositoryContext context(String workspaceId, Path repository, Topology topology, String sourceRemote, RemoteSource... extraRemotes)
    {
        RepoRef selected = RepoRef.of("contributor", "project");
        RepoRef monitored = topology == Topology.FORK ? RepoRef.of("upstream", "project") : selected;
        return new WorkspaceRepositoryContext(
                workspaceId,
                repository,
                101,
                selected,
                topology == Topology.FORK ? OptionalLong.of(202) : OptionalLong.empty(),
                monitored,
                sourceRemote,
                "origin",
                "main",
                ImmutableList.copyOf(extraRemotes));
    }
}
