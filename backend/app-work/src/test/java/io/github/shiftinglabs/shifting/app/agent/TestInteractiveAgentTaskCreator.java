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
package io.github.shiftinglabs.shifting.app.agent;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.agent.core.AgentConflictException;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskDefaults;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskNotFoundException;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskService;
import io.github.shiftinglabs.shifting.agent.core.AgentTurnService;
import io.github.shiftinglabs.shifting.agent.core.AutomationLevel;
import io.github.shiftinglabs.shifting.agent.core.CreateInteractiveAgentTaskCommand;
import io.github.shiftinglabs.shifting.agent.core.DevelopmentAutomation;
import io.github.shiftinglabs.shifting.agent.core.RepositoryIdentity;
import io.github.shiftinglabs.shifting.agent.core.TaskBranches;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TaskWorktree;
import io.github.shiftinglabs.shifting.agent.core.TitleSource;
import io.github.shiftinglabs.shifting.agent.spi.AgentCapabilities;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.AgentPermissionPolicy;
import io.github.shiftinglabs.shifting.agent.spi.AgentProviderStatus;
import io.github.shiftinglabs.shifting.agent.spi.AgentProviderUnavailableException;
import io.github.shiftinglabs.shifting.agent.spi.AgentUnavailableException;
import io.github.shiftinglabs.shifting.app.agent.runtime.LaneAgents;
import io.github.shiftinglabs.shifting.app.git.command.GitCommandRunner;
import io.github.shiftinglabs.shifting.app.mcp.McpServerRegistry;
import io.github.shiftinglabs.shifting.app.service.settings.AppSettingsService;
import io.github.shiftinglabs.shifting.app.service.settings.ModelSettingsService;
import io.github.shiftinglabs.shifting.app.workspace.ManagedWorktreeService;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceCodeSyncResult;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceHostingService;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceProvisioningService;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceRepositoryContext;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceRepositoryService;
import io.github.shiftinglabs.shifting.core.domain.HostedIssueSource;
import io.github.shiftinglabs.shifting.core.domain.JiraIssueSource;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.domain.RepoRef;
import io.github.shiftinglabs.shifting.core.store.PullRequestStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.time.Instant;
import java.util.Optional;
import java.util.OptionalLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.MockMakers.INLINE;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class TestInteractiveAgentTaskCreator
{
    private static final String START_COMMIT = "0123456789012345678901234567890123456789";
    private static final TaskId TASK_ID = TaskId.valueOf("11111111-1111-1111-1111-111111111111");

    @TempDir
    private Path temporaryDirectory;

    private AgentTaskService tasks;
    private AgentTurnService turns;
    private LaneAgents lanes;
    private ModelSettingsService models;
    private AppSettingsService settings;
    private WorkspaceRepositoryService workspaces;
    private WorkspaceProvisioningService provisioning;
    private ManagedWorktreeService worktrees;
    private GitCommandRunner git;
    private AgentTaskStartupProgress progress;
    private InteractiveAgentTaskCreator creator;
    private PullRequestStore pullRequests;

    @BeforeEach
    void setUp()
    {
        tasks = mock(AgentTaskService.class);
        turns = mock(AgentTurnService.class);
        lanes = mock(LaneAgents.class);
        models = mock(ModelSettingsService.class);
        settings = mock(AppSettingsService.class);
        when(settings.developmentAutomation()).thenReturn(DevelopmentAutomation.DEFAULT);
        workspaces = mock(WorkspaceRepositoryService.class);
        provisioning = mock(WorkspaceProvisioningService.class);
        worktrees = mock(ManagedWorktreeService.class, withSettings().mockMaker(INLINE));
        when(provisioning.synchronizeCode("workspace-1")).thenReturn(new WorkspaceCodeSyncResult(true, ImmutableSet.of()));
        git = mock(GitCommandRunner.class);
        when(tasks.getInteractive(eq("workspace-1"), any())).thenAnswer(invocation -> {
            throw new AgentTaskNotFoundException(invocation.getArgument(1));
        });
        ready();
        progress = new AgentTaskStartupProgress();
        pullRequests = mock(PullRequestStore.class);
        when(git.run(any(Path.class), eq("for-each-ref"), eq("--format=%(refname)"), any(String.class), any(String.class), any(String.class)))
                .thenReturn(new GitCommandRunner.Result(0, "", false));
        WorkspaceHostingService hosting = mock(WorkspaceHostingService.class);
        when(hosting.viewerLogin(anyString())).thenReturn(Optional.of("Contributor"));
        creator = new InteractiveAgentTaskCreator(tasks, turns, lanes, models, mock(McpServerRegistry.class), workspaces, provisioning,
                worktrees, git, settings, progress, pullRequests, hosting);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void reusesAnAlreadyPreparedCheckoutBranch(boolean hadCollision)
    {
        Path repository = temporaryDirectory.resolve("repository");
        when(workspaces.requireReadyRepository("workspace-1")).thenReturn(workspace(repository));
        when(git.run(repository, "rev-parse", "--verify", "refs/remotes/origin/main^{commit}"))
                .thenReturn(new GitCommandRunner.Result(0, START_COMMIT, false));
        String firstChoice = TaskBranches.generate(TASK_ID, "Contributor", "Review");
        String branch = hadCollision ? firstChoice + "-11111111" : firstChoice;
        when(worktrees.preparedBranch(any())).thenReturn(Optional.of(branch));

        create(defaults());

        ArgumentCaptor<CreateInteractiveAgentTaskCommand> command = ArgumentCaptor.forClass(CreateInteractiveAgentTaskCommand.class);
        verify(tasks).createInteractive(command.capture());
        assertThat(command.getValue().generatedBranch()).isEqualTo(branch);
        verify(git, never()).run(eq(repository), eq("for-each-ref"), anyString(), anyString(), anyString(), anyString());
    }

    @Test
    void timingIsOptInAndContainsOnlyPhaseTimestampsAndTaskIds()
    {
        Path repository = temporaryDirectory.resolve("repository");
        when(workspaces.requireReadyRepository("workspace-1")).thenReturn(workspace(repository));
        when(git.run(repository, "rev-parse", "--verify", "refs/remotes/origin/main^{commit}"))
                .thenReturn(new GitCommandRunner.Result(0, START_COMMIT, false));
        Logger timing = (Logger) LoggerFactory.getLogger("io.github.shiftinglabs.shifting.agent.SendTiming");
        Level previousLevel = timing.getLevel();
        boolean previousAdditive = timing.isAdditive();
        ListAppender<ILoggingEvent> captured = new ListAppender<>();
        captured.start();
        timing.addAppender(captured);
        timing.setAdditive(false);
        try {
            timing.setLevel(Level.INFO);
            create(defaults());
            assertThat(captured.list).isEmpty();

            timing.setLevel(Level.DEBUG);
            creator.create(TASK_ID, "workspace-1", "private prompt token=do-not-log", AgentLaneId.CODEX_CLI, defaults(), "private-request-key",
                    Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty());
            assertThat(captured.list).isNotEmpty().allSatisfy(event -> {
                assertThat(event.getLevel()).isEqualTo(Level.DEBUG);
                assertThat(event.getFormattedMessage()).matches("send-timing phase=[a-z_.]+ epochMs=\\d+ taskId=" + TASK_ID + " turnId=-");
            });
            assertThat(captured.list.stream().map(ILoggingEvent::getFormattedMessage))
                    .anyMatch(line -> line.startsWith("send-timing phase=task.repository.begin "))
                    .anyMatch(line -> line.startsWith("send-timing phase=task.repository.end "));
        }
        finally {
            timing.detachAppender(captured);
            captured.stop();
            timing.setLevel(previousLevel);
            timing.setAdditive(previousAdditive);
        }
    }

    @Test
    void keepsThePersistedCreationFingerprintLayout()
    {
        String fingerprint = InteractiveAgentTaskCreator.fingerprint(
                "workspace-1",
                "Fix the bug",
                new AgentLaneId("codex-cli"),
                new AgentTaskDefaults(Optional.of("gpt-5"), Optional.of("high"), AgentPermissionPolicy.AUTO, Optional.of("fast")),
                "key-1",
                Optional.of("attachments-digest"),
                Optional.empty(),
                Optional.of("owner/repo#7"));

        assertThat(fingerprint).isEqualTo("a72d5dcc35062057b813e16e1d1c7867d1a599563d83d5aa86020e3510fb6c70");
    }

    @Test
    void relatedInvestigationUsesExactCommitAndPreservesLocalOnlyAutomation()
    {
        Path repository = temporaryDirectory.resolve("repository");
        when(workspaces.requireReadyRepository("workspace-1")).thenReturn(workspace(repository));
        when(git.run(repository, "rev-parse", "--verify", START_COMMIT + "^{commit}"))
                .thenReturn(new GitCommandRunner.Result(0, START_COMMIT + "\n", false));
        var automation = new DevelopmentAutomation(true, AutomationLevel.COMMIT, Optional.empty());
        var defaults = new AgentTaskDefaults(Optional.of("model-a"), Optional.empty(), AgentPermissionPolicy.AUTO).withDevelopmentAutomation(automation);
        creator.createRelated(TASK_ID, "workspace-1", "Investigate", AgentLaneId.CODEX_CLI, defaults, "request-1", Optional.of(START_COMMIT));
        var command = ArgumentCaptor.forClass(CreateInteractiveAgentTaskCommand.class);
        verify(tasks).createInteractive(command.capture());
        assertThat(command.getValue().startCommit()).isEqualTo(START_COMMIT);
        assertThat(command.getValue().defaults().developmentAutomation()).contains(automation);
        assertThat(progress.current(TASK_ID)).isEmpty();
        verify(git, never()).run(repository, "rev-parse", "--verify", "refs/remotes/origin/main^{commit}");
        when(git.run(repository, "rev-parse", "--verify", START_COMMIT + "^{commit}"))
                .thenReturn(new GitCommandRunner.Result(0, "f".repeat(40), false));
        assertThatThrownBy(() -> creator.createRelated(TASK_ID, "workspace-1", "Investigate", AgentLaneId.CODEX_CLI, defaults, "request-1", Optional.of(START_COMMIT)))
                .isInstanceOf(RuntimeException.class);
        verify(tasks).createInteractive(any());
    }

    @Test
    void resolvesSelectedOriginDefaultBranchAndCreatesManagedTask()
    {
        Path repository = temporaryDirectory.resolve("repository");
        WorkspaceRepositoryContext workspace = workspace(repository);
        when(workspaces.requireReadyRepository("workspace-1")).thenReturn(workspace);
        when(git.run(repository, "rev-parse", "--verify", "refs/remotes/origin/main^{commit}"))
                .thenReturn(new GitCommandRunner.Result(0, START_COMMIT + "\n", false));

        create(new AgentTaskDefaults(Optional.of("model-a"), Optional.of("high"), AgentPermissionPolicy.AUTO));

        ArgumentCaptor<CreateInteractiveAgentTaskCommand> command = ArgumentCaptor.forClass(CreateInteractiveAgentTaskCommand.class);
        verify(tasks).createInteractive(command.capture());
        assertThat(command.getValue().workspaceId()).isEqualTo("workspace-1");
        assertThat(command.getValue().physicalRepository())
                .isEqualTo(new RepositoryIdentity("selected", "fork"));
        assertThat(command.getValue().startCommit()).isEqualTo(START_COMMIT);
        assertThat(command.getValue().generatedBranch()).isEqualTo("contributor/shifting/11111111/review-11111111");
        assertThat(command.getValue().defaults().developmentAutomation()).contains(DevelopmentAutomation.DEFAULT);
        InOrder order = inOrder(provisioning, workspaces, git, tasks);
        order.verify(provisioning).synchronizeCode("workspace-1");
        order.verify(workspaces).requireReadyRepository("workspace-1");
        order.verify(git).run(repository, "rev-parse", "--verify", "refs/remotes/origin/main^{commit}");
        order.verify(tasks).createInteractive(any());
        // The controller clears the phase once its request returns; the creator leaves its last step behind.
        assertThat(progress.current(TASK_ID)).contains(AgentTaskStartupProgress.Phase.WORKTREE);
    }

    @Test
    void resolvesUpstreamDefaultBranchWhileKeepingTheForkAsPhysicalRepository()
    {
        Path repository = temporaryDirectory.resolve("repository");
        WorkspaceRepositoryContext workspace = new WorkspaceRepositoryContext(
                "workspace-1",
                repository,
                1,
                RepoRef.of("selected", "fork"),
                OptionalLong.of(2),
                RepoRef.of("upstream", "project"),
                "upstream",
                "origin",
                "master",
                ImmutableList.of());
        when(workspaces.requireReadyRepository("workspace-1")).thenReturn(workspace);
        when(git.run(repository, "rev-parse", "--verify", "refs/remotes/upstream/master^{commit}"))
                .thenReturn(new GitCommandRunner.Result(0, START_COMMIT + "\n", false));

        create(new AgentTaskDefaults(Optional.of("model-a"), Optional.of("high"), AgentPermissionPolicy.AUTO));

        ArgumentCaptor<CreateInteractiveAgentTaskCommand> command = ArgumentCaptor.forClass(CreateInteractiveAgentTaskCommand.class);
        verify(tasks).createInteractive(command.capture());
        assertThat(command.getValue().physicalRepository()).isEqualTo(new RepositoryIdentity("selected", "fork"));
        assertThat(command.getValue().startCommit()).isEqualTo(START_COMMIT);
        assertThat(command.getValue().defaults().developmentAutomation()).contains(DevelopmentAutomation.DEFAULT);
        InOrder order = inOrder(provisioning, workspaces, git, tasks);
        order.verify(provisioning).synchronizeCode("workspace-1");
        order.verify(workspaces).requireReadyRepository("workspace-1");
        order.verify(git).run(repository, "rev-parse", "--verify", "refs/remotes/upstream/master^{commit}");
        order.verify(tasks).createInteractive(any());
        verify(git, never()).run(repository, "rev-parse", "--verify", "refs/remotes/origin/main^{commit}");
    }

    @Test
    void failedFetchDoesNotUsePreviouslySynchronizedRefOrCreateTask()
    {
        when(provisioning.synchronizeCode("workspace-1")).thenReturn(new WorkspaceCodeSyncResult(false, ImmutableSet.of()));

        assertThatThrownBy(() -> create(defaults()))
                .isInstanceOf(AgentUnavailableException.class)
                .hasMessageContaining("synchronization failed");

        verifyNoInteractions(workspaces, git);
        verify(tasks, never()).createInteractive(any());
    }

    @Test
    void firstTurnOverrideDoesNotReplaceSavedDefaultsAndReplayKeepsTheOriginalPolicy()
    {
        Path repository = temporaryDirectory.resolve("repository");
        when(workspaces.requireReadyRepository("workspace-1")).thenReturn(workspace(repository));
        when(git.run(repository, "rev-parse", "--verify", "refs/remotes/origin/main^{commit}"))
                .thenReturn(new GitCommandRunner.Result(0, START_COMMIT, false));
        when(tasks.createInteractive(any())).thenAnswer(invocation -> {
            CreateInteractiveAgentTaskCommand command = invocation.getArgument(0);
            return AgentTask.created(
                    command.taskId(),
                    true,
                    Optional.of(command.creationFingerprint()),
                    "Task",
                    TitleSource.USER,
                    command.laneId(),
                    new TaskWorktree(command.taskId(), command.workspaceId(), command.physicalRepository(),
                            temporaryDirectory.resolve(command.taskId().toString()), command.generatedBranch(), START_COMMIT),
                    command.defaults(),
                    Instant.parse("2026-09-01T00:00:00Z"));
        });
        TaskId taskId = TaskId.random();
        AgentTask created = creator.create(taskId, "workspace-1", "Task", AgentLaneId.CODEX_CLI, defaults(), "create-key", Optional.empty(),
                Optional.of(DevelopmentAutomation.LOCAL_ONLY), Optional.empty(), Optional.empty(), Optional.empty());

        assertThat(created.defaults().developmentAutomation()).contains(DevelopmentAutomation.DEFAULT);
        when(settings.developmentAutomation()).thenReturn(DevelopmentAutomation.LOCAL_ONLY);
        doReturn(created).when(tasks).getInteractive("workspace-1", taskId);

        assertThat(creator.create(taskId, "workspace-1", "Task", AgentLaneId.CODEX_CLI, defaults(), "create-key", Optional.empty(),
                Optional.of(DevelopmentAutomation.LOCAL_ONLY), Optional.empty(), Optional.empty(), Optional.empty()))
                .isSameAs(created);
        verify(settings, times(1)).developmentAutomation();
        verify(tasks, times(1)).createInteractive(any());
        JiraIssueSource jira = new JiraIssueSource("connection", "cloud", "10001", "APP-7", "https://company.atlassian.net/browse/APP-7",
                "Jira title", "Jira description", Instant.EPOCH);
        assertThatThrownBy(() -> creator.create(taskId, "workspace-1", "Task", AgentLaneId.CODEX_CLI, defaults(), "create-key", Optional.empty(),
                Optional.of(DevelopmentAutomation.LOCAL_ONLY), Optional.empty(), Optional.of(jira), Optional.empty()))
                .isInstanceOf(AgentConflictException.class).hasMessageContaining("creation request changed");
        assertThatThrownBy(() -> creator.create(taskId, "workspace-1", "Task", AgentLaneId.CODEX_CLI, defaults(), "create-key", Optional.empty(),
                Optional.of(DevelopmentAutomation.LOCAL_ONLY), Optional.of(issue()), Optional.empty(), Optional.empty()))
                .isInstanceOf(AgentConflictException.class).hasMessageContaining("creation request changed");
        assertThatThrownBy(() -> creator.create(taskId, "workspace-1", "Task", AgentLaneId.CODEX_CLI, defaults(), "create-key", Optional.empty(),
                Optional.of(DevelopmentAutomation.DEFAULT), Optional.empty(), Optional.empty(), Optional.empty()))
                .isInstanceOf(AgentConflictException.class)
                .hasMessageContaining("creation request changed");
    }

    @Test
    void deepSeekCreationKeepsAcceptedCommitAndCiSettings()
    {
        AgentLaneId lane = new AgentLaneId("deepseek-key-11111111-1111-1111-1111-111111111111");
        DevelopmentAutomation automation = new DevelopmentAutomation(true, AutomationLevel.CI_FIX, Optional.of(AgentLaneId.CODEX_CLI));
        Path repository = temporaryDirectory.resolve("repository");
        when(workspaces.requireReadyRepository("workspace-1")).thenReturn(workspace(repository));
        when(git.run(repository, "rev-parse", "--verify", "refs/remotes/origin/main^{commit}"))
                .thenReturn(new GitCommandRunner.Result(0, START_COMMIT, false));
        when(tasks.createInteractive(any())).thenAnswer(invocation -> {
            CreateInteractiveAgentTaskCommand command = invocation.getArgument(0);
            return AgentTask.created(command.taskId(), true, Optional.of(command.creationFingerprint()), "Task", TitleSource.USER,
                    command.laneId(), new TaskWorktree(command.taskId(), command.workspaceId(), command.physicalRepository(),
                    temporaryDirectory.resolve(command.taskId().toString()), command.generatedBranch(), START_COMMIT),
                    command.defaults(), Instant.parse("2026-09-01T00:00:00Z"));
        });

        AgentTask created = creator.create(TASK_ID, "workspace-1", "Task", lane, defaults().withDevelopmentAutomation(automation), "create-key",
                Optional.empty(), Optional.of(automation), Optional.empty(), Optional.empty(), Optional.empty());

        ArgumentCaptor<CreateInteractiveAgentTaskCommand> command = ArgumentCaptor.forClass(CreateInteractiveAgentTaskCommand.class);
        verify(tasks).createInteractive(command.capture());
        assertThat(command.getValue().defaults().developmentAutomation()).contains(automation);
        doReturn(created).when(tasks).getInteractive("workspace-1", TASK_ID);
        assertThat(creator.create(TASK_ID, "workspace-1", "Task", lane, defaults().withDevelopmentAutomation(automation), "create-key", Optional.empty(),
                Optional.of(automation), Optional.empty(), Optional.empty(), Optional.empty())).isSameAs(created);
        assertThatThrownBy(() -> creator.create(TASK_ID, "workspace-1", "Task", lane, defaults().withDevelopmentAutomation(automation), "create-key",
                Optional.empty(), Optional.of(new DevelopmentAutomation(true, AutomationLevel.COMMIT, Optional.empty())), Optional.empty(), Optional.empty(),
                Optional.empty()))
                .isInstanceOf(AgentConflictException.class).hasMessageContaining("creation request changed");
        verify(lanes, times(2)).status(lane, Optional.of("model-a"));
        verify(settings, never()).developmentAutomation();
        verify(settings, times(2)).validateDevelopmentAutomation(automation);
    }

    @Test
    void deepSeekRejectsInvalidSelectedCiLaneBeforeRepositoryWork()
    {
        AgentLaneId lane = new AgentLaneId("deepseek-key-11111111-1111-1111-1111-111111111111");
        DevelopmentAutomation invalid = new DevelopmentAutomation(true, AutomationLevel.CI_FIX, Optional.of(new AgentLaneId("unsupported")));
        doThrow(new IllegalArgumentException("Agent lane unsupported does not support CI Autofix"))
                .when(settings).validateDevelopmentAutomation(invalid);

        assertThatThrownBy(() -> creator.create(TASK_ID, "workspace-1", "Task", lane, defaults(), "create-key", Optional.empty(), Optional.of(invalid),
                Optional.empty(), Optional.empty(), Optional.empty()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("does not support CI Autofix");

        verifyNoInteractions(provisioning, workspaces, git);
        verify(tasks, never()).createInteractive(any());
    }

    @Test
    void readinessFailureDoesNotResolveWorkspaceOrGit()
    {
        when(lanes.status(any(), any())).thenReturn(new AgentProviderStatus(
                AgentLaneId.CODEX_CLI,
                AgentProviderStatus.Readiness.AUTHENTICATION_REQUIRED,
                Optional.empty(),
                "login required",
                AgentCapabilities.none()));

        assertThatThrownBy(() -> create(defaults()))
                .isInstanceOfSatisfying(AgentProviderUnavailableException.class, failure ->
                        assertThat(failure.status().readiness())
                                .isEqualTo(AgentProviderStatus.Readiness.AUTHENTICATION_REQUIRED));

        verifyNoInteractions(provisioning, workspaces, git);
    }

    @ParameterizedTest
    @CsvSource({"unknown-model, high, unknown model", "model-a, unsupported, unknown effort"})
    void invalidSelectionDoesNotResolveWorkspaceAfterReadinessProbe(String model, String effort, String message)
    {
        AgentTaskDefaults defaults = new AgentTaskDefaults(Optional.of(model), Optional.of(effort), AgentPermissionPolicy.AUTO);
        doThrow(new IllegalArgumentException(message))
                .when(models)
                .validateSelection("codex", model, Optional.of(effort), Optional.empty());

        assertThatThrownBy(() -> create(defaults))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining(message);

        verify(lanes).status(eq(AgentLaneId.CODEX_CLI), any());
        verifyNoInteractions(provisioning, workspaces, git);
    }

    @Test
    void missingRemoteDefaultBranchDoesNotCreateTask()
    {
        Path repository = temporaryDirectory.resolve("repository");
        when(workspaces.requireReadyRepository("workspace-1")).thenReturn(workspace(repository));
        when(git.run(repository, "rev-parse", "--verify", "refs/remotes/origin/main^{commit}"))
                .thenReturn(GitCommandRunner.Result.failed("missing ref"));

        assertThatThrownBy(() -> create(defaults()))
                .hasMessageContaining("start commit");

        verify(tasks, never()).createInteractive(any());
    }

    @Test
    void provisionsImmediatelyWithLocalNamesAndTheAlreadyCheckedProvider()
    {
        Path repository = temporaryDirectory.resolve("repository");
        when(workspaces.requireReadyRepository("workspace-1")).thenReturn(workspace(repository));
        when(git.run(repository, "rev-parse", "--verify", "refs/remotes/origin/main^{commit}"))
                .thenReturn(new GitCommandRunner.Result(0, START_COMMIT, false));
        creator.create(TASK_ID, "workspace-1", "Develop the following GitHub issue", AgentLaneId.CODEX_CLI, defaults(), "create-key", Optional.empty(),
                Optional.empty(), Optional.of(issue()), Optional.empty(), Optional.empty());

        ArgumentCaptor<CreateInteractiveAgentTaskCommand> command = ArgumentCaptor.forClass(CreateInteractiveAgentTaskCommand.class);
        verify(tasks).createInteractive(command.capture());
        assertThat(command.getValue().names()).isEmpty();
        assertThat(command.getValue().generatedBranch()).isEqualTo("contributor/shifting/11111111/develop-the-following-github-11111111");
        assertThat(command.getValue().useTrustedCreationReadiness()).isTrue();
        verify(lanes, times(1)).status(eq(AgentLaneId.CODEX_CLI), any());
    }

    @Test
    void avoidsProvisionalBranchesRetainedByGitOrAPullRequest()
    {
        Path repository = temporaryDirectory.resolve("repository");
        when(workspaces.requireReadyRepository("workspace-1")).thenReturn(workspace(repository));
        when(git.run(repository, "rev-parse", "--verify", "refs/remotes/origin/main^{commit}"))
                .thenReturn(new GitCommandRunner.Result(0, START_COMMIT, false));
        when(git.run(repository, "for-each-ref", "--format=%(refname)",
                "refs/heads/contributor/shifting/11111111/review-11111111", "refs/remotes/origin/contributor/shifting/11111111/review-11111111",
                "refs/remotes/upstream/contributor/shifting/11111111/review-11111111"))
                .thenReturn(new GitCommandRunner.Result(0, "refs/remotes/origin/contributor/shifting/11111111/review-11111111\n", false));
        create(defaults());
        ArgumentCaptor<CreateInteractiveAgentTaskCommand> command = ArgumentCaptor.forClass(CreateInteractiveAgentTaskCommand.class);
        verify(tasks).createInteractive(command.capture());
        assertThat(command.getValue().generatedBranch()).isEqualTo("contributor/shifting/11111111/review-11111111-11111111");

        when(git.run(repository, "for-each-ref", "--format=%(refname)",
                "refs/heads/contributor/shifting/11111111/review-11111111", "refs/remotes/origin/contributor/shifting/11111111/review-11111111",
                "refs/remotes/upstream/contributor/shifting/11111111/review-11111111"))
                .thenReturn(new GitCommandRunner.Result(0, "", false));
        PullRequest previous = new PullRequest(1, "selected/fork", 1, "Fix samples", "user", "https://github.com/selected/fork/pull/1",
                Instant.EPOCH, Instant.EPOCH, PullRequest.Origin.AUTHORED, ImmutableList.of(), ImmutableMap.of(), false, null, null, null,
                ImmutableList.of(), null, 0, 0, 0, "closed", Instant.EPOCH, null, null, null, null, "contributor/shifting/11111111/review-11111111", null, null, null, null);
        when(pullRequests.findByHeadRef("selected/fork", "contributor/shifting/11111111/review-11111111")).thenReturn(ImmutableList.of(previous));
        create(defaults());
        verify(tasks, times(2)).createInteractive(command.capture());
        assertThat(command.getValue().generatedBranch()).isEqualTo("contributor/shifting/11111111/review-11111111-11111111");
    }

    private static HostedIssueSource issue()
    {
        return new HostedIssueSource("github.com", 70, "selected/fork", 4012, "https://github.com/selected/fork/issues/4012",
                "Duplicate table samples", "Sampling produces duplicates", Instant.parse("2026-09-01T00:00:00Z"));
    }

    private void ready()
    {
        AgentProviderStatus ready = new AgentProviderStatus(AgentLaneId.CODEX_CLI, AgentProviderStatus.Readiness.READY, Optional.of("test"), "ready", AgentCapabilities.none());
        when(lanes.status(any(), any())).thenReturn(ready);
    }

    private AgentTask create(AgentTaskDefaults defaults)
    {
        return creator.create(TASK_ID, "workspace-1", "Review", AgentLaneId.CODEX_CLI, defaults, "create-key", Optional.empty(), Optional.empty(),
                Optional.empty(), Optional.empty(), Optional.empty());
    }

    private static AgentTaskDefaults defaults()
    {
        return new AgentTaskDefaults(Optional.of("model-a"), Optional.of("high"), AgentPermissionPolicy.AUTO);
    }

    private WorkspaceRepositoryContext workspace(Path repository)
    {
        return new WorkspaceRepositoryContext(
                "workspace-1",
                repository,
                1,
                RepoRef.of("selected", "fork"),
                OptionalLong.empty(),
                RepoRef.of("selected", "fork"),
                "origin",
                "origin",
                "main",
                ImmutableList.of());
    }
}
