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

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.agent.core.AgentConflictException;
import io.github.shiftinglabs.shifting.agent.core.AgentEventEnvelope;
import io.github.shiftinglabs.shifting.agent.core.AgentEventPayload;
import io.github.shiftinglabs.shifting.agent.core.AgentEventPayload.MessageKind;
import io.github.shiftinglabs.shifting.agent.core.AgentEventPayload.MessagePhase;
import io.github.shiftinglabs.shifting.agent.core.AgentEventSource;
import io.github.shiftinglabs.shifting.agent.core.AgentMetrics;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskDefaults;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskNotFoundException;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskService;
import io.github.shiftinglabs.shifting.agent.core.AgentTurn;
import io.github.shiftinglabs.shifting.agent.core.AgentTurnService;
import io.github.shiftinglabs.shifting.agent.core.AgentTurnSettings;
import io.github.shiftinglabs.shifting.agent.core.AutomationLevel;
import io.github.shiftinglabs.shifting.agent.core.CreateInteractiveAgentTaskCommand;
import io.github.shiftinglabs.shifting.agent.core.DevelopmentAutomation;
import io.github.shiftinglabs.shifting.agent.core.EventId;
import io.github.shiftinglabs.shifting.agent.core.LogMark;
import io.github.shiftinglabs.shifting.agent.core.QueueAgentInputCommand;
import io.github.shiftinglabs.shifting.agent.core.RepositoryIdentity;
import io.github.shiftinglabs.shifting.agent.core.StartAgentTurnCommand;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TaskWorktree;
import io.github.shiftinglabs.shifting.agent.core.TitleSource;
import io.github.shiftinglabs.shifting.agent.core.TurnId;
import io.github.shiftinglabs.shifting.agent.core.TurnState;
import io.github.shiftinglabs.shifting.agent.core.store.AgentApprovalStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTurnStore;
import io.github.shiftinglabs.shifting.agent.core.store.TaskLogStore;
import io.github.shiftinglabs.shifting.agent.spi.AgentCapabilities;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.AgentPermissionPolicy;
import io.github.shiftinglabs.shifting.agent.spi.AgentProviderStatus;
import io.github.shiftinglabs.shifting.agent.spi.AgentSessionRef;
import io.github.shiftinglabs.shifting.agent.spi.AgentUnavailableException;
import io.github.shiftinglabs.shifting.agent.spi.ProviderTurnRef;
import io.github.shiftinglabs.shifting.app.agent.runtime.LaneAgents;
import io.github.shiftinglabs.shifting.app.backport.BackportChainService;
import io.github.shiftinglabs.shifting.app.git.command.GitCommandRunner;
import io.github.shiftinglabs.shifting.app.mcp.McpServerRegistry;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestService;
import io.github.shiftinglabs.shifting.app.service.settings.AgentModelSetting;
import io.github.shiftinglabs.shifting.app.service.settings.AgentModelType;
import io.github.shiftinglabs.shifting.app.service.settings.AppSettingsService;
import io.github.shiftinglabs.shifting.app.service.settings.ModelSettingsService;
import io.github.shiftinglabs.shifting.app.workspace.ManagedWorktreeService;
import io.github.shiftinglabs.shifting.app.workspace.TaskPullRequestOwnership;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceCodeSyncResult;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceHostingService;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceProvisioningService;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceRelationships;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceRepositoryContext;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceRepositoryService;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.domain.PullRequestDetail;
import io.github.shiftinglabs.shifting.core.domain.RepoRef;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.hosting.HostingServer;
import io.github.shiftinglabs.shifting.core.review.AgentReviewStore;
import io.github.shiftinglabs.shifting.core.store.AppSettingsStore;
import io.github.shiftinglabs.shifting.core.store.PullRequestStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.mockito.stubbing.Answer;
import org.springframework.beans.factory.ObjectProvider;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

import static io.github.shiftinglabs.shifting.agent.core.AgentTaskFixtures.created;
import static io.github.shiftinglabs.shifting.app.git.GitTestSupport.configureUser;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.MockMakers.INLINE;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class TestRelatedWorkspaceWork
{
    @TempDir
    Path repository;
    private final AppSettingsStore settings = mock(AppSettingsStore.class);
    private final WorkspaceRelationships relationships = mock(WorkspaceRelationships.class);
    private final WorkspaceRepositoryService repositories = mock(WorkspaceRepositoryService.class);
    private final AgentTaskStore tasks = mock(AgentTaskStore.class);
    private final AgentTurnStore turns = mock(AgentTurnStore.class);
    private final TaskLogStore logs = mock(TaskLogStore.class);
    private InteractiveAgentTaskCreator creator;
    private final AgentTaskService taskService = mock(AgentTaskService.class);
    private final AgentTurnService turnService = mock(AgentTurnService.class);
    private final ModelSettingsService models = mock(ModelSettingsService.class);
    private final LaneAgents lanes = mock(LaneAgents.class);
    private final AppSettingsService appSettings = mock(AppSettingsService.class);
    private final GitCommandRunner git = new GitCommandRunner();
    private final TaskPullRequestOwnership ownership = mock(TaskPullRequestOwnership.class);
    private final PullRequestService pullRequests = mock(PullRequestService.class);
    private final PullRequestTaskService pullRequestTasks = mock(PullRequestTaskService.class, withSettings().mockMaker(INLINE));
    private final Map<String, AgentTurn> dispatched = new ConcurrentHashMap<>();
    private final Map<TaskId, AgentTask> taskData = new ConcurrentHashMap<>();
    private AgentTask source;
    private AgentTurn sourceTurn;
    private String oldCommit;
    private Workspace warehouse;
    private String newCommit;

    @BeforeEach
    void setUp()
            throws Exception
    {
        command("init", "-q");
        configureUser(repository, "Test", "test@example.com");
        Files.writeString(repository.resolve("API.txt"), "old API");
        command("add", ".");
        command("commit", "-qm", "Old API");
        oldCommit = command("rev-parse", "HEAD");
        Files.writeString(repository.resolve("API.txt"), "new API");
        command("commit", "-qam", "New API");
        newCommit = command("rev-parse", "HEAD");
        command("update-ref", "refs/remotes/origin/main", newCommit);
        Map<String, String> saved = new ConcurrentHashMap<>();
        when(settings.get(anyString())).thenAnswer(call -> Optional.ofNullable(saved.get(call.getArgument(0))));
        doAnswer(call -> {
            saved.put(call.getArgument(0), call.getArgument(1));
            return null;
        }).when(settings).put(anyString(), anyString());
        source = task(TaskId.random(), "repository", new AgentTaskDefaults(Optional.empty(), Optional.empty(), AgentPermissionPolicy.AUTO));
        sourceTurn = accepted(source.id(), "human-request");
        taskData.put(source.id(), source);
        // The source workspace is a fork: its tasks check out owner/repository, and their pull requests open in upstream/repository.
        when(ownership.repository("repository")).thenReturn(RepoRef.of("upstream", "repository"));
        when(ownership.repository("warehouse")).thenReturn(RepoRef.of("other", "project"));
        when(tasks.find(any())).thenAnswer(call -> Optional.ofNullable(taskData.get(call.getArgument(0))));
        when(turns.findActive(source.id())).thenReturn(Optional.of(sourceTurn));
        when(turns.findByIdempotencyKey(any(), anyString())).thenAnswer(call -> Optional.ofNullable(dispatched.get(call.getArgument(1))));
        warehouse = new Workspace("warehouse", "Warehouse", 2, RepoRef.of("other", "project"), Optional.empty(), Optional.empty(),
                2, RepoRef.of("other", "project"), Workspace.Topology.DIRECT, "main", "https://github.com/other/project.git",
                Optional.empty(), Optional.empty(), repository.toString(), Optional.empty(), Optional.empty(), 0, Instant.EPOCH, Instant.EPOCH, HostingServer.GITHUB_COM);
        when(relationships.requireRelated("repository", "warehouse")).thenReturn(warehouse);
        when(relationships.related("repository")).thenReturn(ImmutableList.of(
                new WorkspaceRelationships.Related("warehouse", WorkspaceRelationships.Position.DEPENDENCY, "Read core")));
        when(repositories.requireLocalRepository("warehouse")).thenReturn(new WorkspaceRepositoryContext("warehouse", repository, 2,
                RepoRef.of("other", "project"), OptionalLong.empty(), RepoRef.of("other", "project"), "origin", "origin", "main", ImmutableList.of()));
        when(models.agentModel(AgentModelType.DEVELOPMENT, Optional.of("warehouse"))).thenReturn(new AgentModelSetting(
                AgentModelType.DEVELOPMENT, true, "claude", "Claude", "destination-model", "Destination model", Optional.of("high")));
        when(appSettings.developmentAutomation()).thenReturn(new DevelopmentAutomation(true, AutomationLevel.CI_FIX, Optional.empty()));
        var ready = new AgentProviderStatus(AgentLaneId.CLAUDE_CLI, AgentProviderStatus.Readiness.READY, Optional.of("test"), "Ready", AgentCapabilities.none());
        when(lanes.status(eq(AgentLaneId.CLAUDE_CLI), any())).thenReturn(ready);
        var provisioning = mock(WorkspaceProvisioningService.class);
        when(provisioning.synchronizeCode("warehouse")).thenReturn(new WorkspaceCodeSyncResult(true, ImmutableSet.of()));
        var localRepository = repositories.requireLocalRepository("warehouse");
        when(repositories.requireReadyRepository("warehouse")).thenReturn(localRepository);
        var hosting = mock(WorkspaceHostingService.class);
        when(hosting.viewerLogin(anyString())).thenReturn(Optional.of("tester"));
        when(taskService.getInteractive(anyString(), any())).thenAnswer(call -> {
            AgentTask task = taskData.get(call.getArgument(1));
            if (task == null) {
                throw new AgentTaskNotFoundException(call.getArgument(1));
            }
            return task;
        });
        when(taskService.createInteractive(any())).thenAnswer(call -> {
            CreateInteractiveAgentTaskCommand command = call.getArgument(0);
            AgentTask target = AgentTask.created(command.taskId(), true, Optional.of(command.creationFingerprint()), "Investigation", TitleSource.USER,
                    command.laneId(), new TaskWorktree(command.taskId(), command.workspaceId(), command.physicalRepository(),
                            repository.resolve(command.taskId().toString()), command.generatedBranch(), command.startCommit()), command.defaults(), Instant.EPOCH);
            taskData.put(target.id(), target);
            return target;
        });
        creator = new InteractiveAgentTaskCreator(taskService, turnService, lanes, models, mock(McpServerRegistry.class), repositories, provisioning,
                mock(ManagedWorktreeService.class, withSettings().mockMaker(INLINE)), git, appSettings, new AgentTaskStartupProgress(), mock(PullRequestStore.class), hosting);
        when(turnService.start(any())).thenAnswer(call -> {
            StartAgentTurnCommand request = call.getArgument(0);
            AgentTurn turn = accepted(request.taskId(), request.idempotencyKey());
            dispatched.put(request.idempotencyKey(), turn);
            return turn;
        });
    }

    @Test
    void relatedWorkUsesTheDestinationClaudeAccountAndItsOwnWorktree()
    {
        AgentLaneId sourceAccount = new AgentLaneId("claude-account-source");
        AgentLaneId destinationAccount = new AgentLaneId("claude-account-destination");
        source = created(source.id(), Optional.of("repository"), true, source.title(), sourceAccount, source.repository(), repository, source.defaults(), Instant.EPOCH)
                .withSessionReference(new AgentSessionRef(sourceAccount, 1, "source-session"), Instant.EPOCH);
        taskData.put(source.id(), source);
        when(models.agentModel(AgentModelType.DEVELOPMENT, Optional.of("warehouse"))).thenReturn(new AgentModelSetting(
                AgentModelType.DEVELOPMENT, true, destinationAccount.value(), "Claude · Destination", "destination-model", "Destination model", Optional.of("high")));
        var ready = new AgentProviderStatus(destinationAccount, AgentProviderStatus.Readiness.READY, Optional.empty(), "Ready", AgentCapabilities.none());
        when(lanes.status(eq(destinationAccount), any())).thenReturn(ready);
        var view = service().start(source.id().toString(), sourceTurn.id(), request("different-account", oldCommit));
        AgentTask target = taskData.get(TaskId.valueOf(view.targetTaskId()));
        assertThat(target.laneId()).isEqualTo(destinationAccount);
        assertThat(target.worktree()).isNotEqualTo(source.worktree());
        assertThat(source.sessionReference().orElseThrow().laneId()).isEqualTo(sourceAccount);
        verify(lanes).status(eq(destinationAccount), any());
        when(lanes.status(eq(destinationAccount), any())).thenThrow(new AgentUnavailableException("Removed account"));
        assertThat(service().start(source.id().toString(), sourceTurn.id(), request("removed-account", oldCommit)).state()).isEqualTo("UNAVAILABLE");
        verify(lanes, never()).status(eq(sourceAccount), any());
    }

    @Test
    void startsOldAndNewInvestigationsWithFrozenLocalOnlySettingsAndNoSourceContext()
    {
        var service = service();
        command("tag", "v1", oldCommit);
        var oldRequest = request("old", command("rev-parse", "v1^{commit}"));
        var old = service.start(source.id().toString(), sourceTurn.id(), oldRequest);
        command("tag", "-f", "v1", newCommit);
        assertThat(service().start(source.id().toString(), sourceTurn.id(), oldRequest).commit()).contains(oldCommit);
        var next = service.start(source.id().toString(), sourceTurn.id(), request("new", newCommit));
        assertThat(old.targetTaskId()).isNotEqualTo(next.targetTaskId());
        assertThat(old.commit()).contains(oldCommit);
        assertThat(next.commit()).contains(newCommit);
        assertThat(command("rev-parse", "HEAD")).isEqualTo(newCommit);
        var created = ArgumentCaptor.forClass(CreateInteractiveAgentTaskCommand.class);
        verify(taskService, times(2)).createInteractive(created.capture());
        assertThat(created.getAllValues()).extracting(CreateInteractiveAgentTaskCommand::startCommit).containsExactly(oldCommit, newCommit);
        assertThat(created.getAllValues()).allSatisfy(value -> {
            assertThat(value.workspaceId()).isEqualTo("warehouse");
            assertThat(value.laneId()).isEqualTo(AgentLaneId.CLAUDE_CLI);
            assertThat(value.defaults().model()).contains("destination-model");
            assertThat(value.defaults().developmentAutomation()).contains(new DevelopmentAutomation(true, AutomationLevel.COMMIT, Optional.empty()));
            assertThat(value.message()).contains("Check API behavior", "commands and limitations").doesNotContain("Secret source title", "repository");
        });
        ArgumentCaptor<StartAgentTurnCommand> initial = ArgumentCaptor.forClass(StartAgentTurnCommand.class);
        verify(turnService, times(2)).start(initial.capture());
        assertThat(initial.getAllValues()).allSatisfy(value -> {
            assertThat(value.developmentAutomation()).isEqualTo(created.getValue().defaults().developmentAutomation());
            assertThat(value.attachments()).isEmpty();
        });
    }

    @Test
    void replaysOneTargetAcrossConcurrentCallsAndServiceRestartButRejectsChangedRequests()
    {
        var service = service();
        var request = request("same", oldCommit);
        var first = CompletableFuture.supplyAsync(() -> service.start(source.id().toString(), sourceTurn.id(), request));
        var second = CompletableFuture.supplyAsync(() -> service.start(source.id().toString(), sourceTurn.id(), request));
        assertThat(first.join().targetTaskId()).isEqualTo(second.join().targetTaskId());
        assertThat(service().start(source.id().toString(), sourceTurn.id(), request).targetTaskId()).isEqualTo(first.join().targetTaskId());
        verify(taskService).createInteractive(any());
        verify(turnService).start(any());
        assertThatThrownBy(() -> service.start(source.id().toString(), sourceTurn.id(), request("same", newCommit)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("changed");
        when(relationships.requireRelated("repository", "warehouse")).thenThrow(new IllegalArgumentException("Not related"));
        assertThatThrownBy(() -> service.start(source.id().toString(), sourceTurn.id(), request)).hasMessageContaining("Not related");
        assertThatThrownBy(() -> service.read(source.id().toString(), sourceTurn.id(), "same")).hasMessageContaining("Not related");
    }

    @Test
    void adoptsAnAcceptedTurnAfterItsResponseWasLost()
    {
        doAnswer(call -> {
            StartAgentTurnCommand command = call.getArgument(0);
            dispatched.put(command.idempotencyKey(), accepted(command.taskId(), command.idempotencyKey()));
            throw new IllegalStateException("Lost response");
        }).when(turnService).start(any());
        var request = request("uncertain", oldCommit);
        var first = service().start(source.id().toString(), sourceTurn.id(), request);
        assertThat(first.limitation()).contains("Lost response");
        var replay = service().start(source.id().toString(), sourceTurn.id(), request);
        assertThat(replay.targetTaskId()).isEqualTo(first.targetTaskId());
        assertThat(replay.state()).isEqualTo("RUNNING");
        assertThat(replay.limitation()).isEmpty();
        verify(taskService).createInteractive(any());
        verify(turnService).start(any());
    }

    @Test
    void missingRevisionDoesNotFallBackAndStaleTurnsCannotStartWork()
    {
        var service = service();
        var view = service.start(source.id().toString(), sourceTurn.id(), request("missing", "a".repeat(40)));
        assertThat(view.state()).isEqualTo("UNAVAILABLE");
        assertThat(view.limitation()).get().asString().contains("unavailable locally");
        verify(taskService, never()).createInteractive(any());
        assertThatThrownBy(() -> service.start(source.id().toString(), TurnId.random(), request("stale", oldCommit)))
                .isInstanceOf(AgentConflictException.class);
        assertThatThrownBy(() -> service.read(TaskId.random().toString(), sourceTurn.id(), "missing"))
                .isInstanceOf(AgentConflictException.class);
        when(relationships.requireRelated("repository", "warehouse")).thenThrow(new IllegalArgumentException("Not related"));
        assertThatThrownBy(() -> service.start(source.id().toString(), sourceTurn.id(), request("new", oldCommit)))
                .hasMessageContaining("Not related");
    }

    @Test
    void viewsNameTheDirectionAndEachSideStoredPullRequest()
    {
        var service = service();
        var request = new RelatedWorkspaceWork.Request("fix", "warehouse", RelatedWorkspaceWork.Purpose.FIX, "Add the connector test",
                Optional.empty(), Optional.empty(), Optional.empty());
        AgentTask target = taskData.get(TaskId.valueOf(service.start(source.id().toString(), sourceTurn.id(), request).targetTaskId()));
        when(ownership.linkedPullRequest(source)).thenReturn(Optional.of(row("upstream/repository", 912, false)));
        when(ownership.linkedPullRequest(target)).thenReturn(Optional.of(row("other/project", 210, true)));
        when(pullRequests.findPullRequestDetail("other/project", 210)).thenReturn(Optional.of(detail("Follow-up to #47755.",
                ImmutableList.of("successful", "failing", "pending", "skipped", "cancelled", "neutral"))));
        when(pullRequests.findPullRequestDetail("upstream/repository", 912)).thenReturn(Optional.of(detail(" ", ImmutableList.of())));

        var view = service.list("repository").getFirst();

        // The source pull request opens by this repository and its number, so it must name the upstream, not the fork the task checked out.
        assertThat(source.repository()).hasToString("owner/repository");
        assertThat(view.sourceRepository()).isEqualTo("upstream/repository");
        assertThat(view.direction()).contains("DEPENDENCY");
        assertThat(view.sourcePullRequest()).contains(new RelatedWorkspaceWork.LinkedPullRequest(912, "Pull request 912", "open", false,
                Optional.of(new RelatedWorkspaceWork.Checks(0, 0, 0, 0)), Optional.empty()));
        assertThat(view.pullRequest()).contains(new RelatedWorkspaceWork.LinkedPullRequest(210, "Pull request 210", "open", true,
                Optional.of(new RelatedWorkspaceWork.Checks(1, 1, 1, 3)), Optional.of("Follow-up to #47755.")));
        when(pullRequests.findPullRequestDetail("other/project", 210)).thenReturn(Optional.empty());
        assertThat(service.list("repository").getFirst().pullRequest().orElseThrow().checks()).isEmpty();
        when(relationships.related("repository")).thenReturn(ImmutableList.of());
        assertThat(service.list("repository").getFirst().direction()).isEmpty();
    }

    @Test
    void readsOnlyTheRequestedRootTurnAnswerWithoutWaitingForTaskCompletion()
    {
        var service = service();
        var view = service.start(source.id().toString(), sourceTurn.id(), request("result", oldCommit));
        String key = "related-work:" + view.targetTaskId();
        AgentTurn requested = dispatched.get(key).markDeliveryStarted(Instant.EPOCH).running(new ProviderTurnRef("provider-turn"), Optional.empty())
                .finish(TurnState.COMPLETED, AgentMetrics.empty(), Optional.empty(), Instant.EPOCH);
        dispatched.put(key, requested);
        var finalAnswer = event(requested, AgentEventSource.root(), MessagePhase.FINAL, "Revision " + oldCommit + ": upstream issue not reproduced; no fix needed");
        var child = new AgentEventSource(Optional.of("child"), Optional.of("root"), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty());
        when(logs.readMarked(eq(requested.taskId()), any())).thenAnswer(marked(ImmutableList.of(finalAnswer, event(requested, child, MessagePhase.FINAL, "Child answer"),
                event(requested, AgentEventSource.root(), MessagePhase.PARTIAL, "Still working"),
                event(accepted(requested.taskId(), "later"), AgentEventSource.root(), MessagePhase.FINAL, "Wrong turn"))));
        var answer = service.read(source.id().toString(), sourceTurn.id(), "result");
        assertThat(answer.state()).isEqualTo("FINISHED");
        assertThat(answer.result()).contains(finalAnswer.payload() instanceof AgentEventPayload.AssistantMessage message ? message.text() : "");
        verify(taskService).createInteractive(any());
        verify(turnService).start(any());
        doReturn(ImmutableList.of()).when(logs).readMarked(eq(requested.taskId()), any());
        assertThat(service.read(source.id().toString(), sourceTurn.id(), "result").limitation()).get().asString().contains("missing");
    }

    @Test
    @SuppressWarnings("unchecked")
    void providerBridgeBindsTheAcceptedTurnAndPreservesOlderCodexThreads()
    {
        var service = service();
        ObjectProvider<RelatedWorkspaceWork> provider = mock(ObjectProvider.class);
        when(provider.getObject()).thenReturn(service);
        ObjectProvider<BackportChainService> chainProvider = mock(ObjectProvider.class);
        var chainService = mock(BackportChainService.class);
        when(chainProvider.getObject()).thenReturn(chainService);
        var resolver = new RelatedWorkspaceBridgeResolverImpl(provider, turns, new ObjectMapper().findAndRegisterModules(), chainProvider);
        var bridge = resolver.resolve(source.id().toString()).orElseThrow();
        assertThat(bridge.call().apply("""
                {"action":"START","operationKey":"bridge","workspaceId":"warehouse","purpose":"INVESTIGATE",
                 "question":"Check API behavior","commit":"%s","revision":"v1"}
                """.formatted(oldCommit))).contains("RUNNING", oldCommit);
        assertThatThrownBy(() -> bridge.call().apply("{\"action\":\"READ\",\"operationKey\":\"bridge\",\"workspaceId\":\"other\"}"))
                .isInstanceOf(IllegalArgumentException.class);
        bridge.call().apply("{\"action\":\"SAVE_CHAIN\",\"operationKey\":\"backport\",\"destinations\":[\"test/internal-repository\"]}");
        verify(chainService).save(source.id().toString(), sourceTurn.id(), new BackportChainService.Request(
                "backport", Optional.of(source.id().toString()), Optional.empty(), ImmutableList.of("test/internal-repository"), Optional.empty(), Optional.empty()));
        bridge.call().apply("""
                {"action":"DISCOVER_BACKPORT","operationKey":"route-settings"}
                """);
        verify(chainService).discover(source.id().toString(), sourceTurn.id());
        bridge.call().apply("""
                {"action":"SAVE_CHAIN","operationKey":"existing-pr","sourcePullRequest":{"workspaceId":"oss","number":1234},
                 "destinations":["internal","private"],"sourceHops":[-1,-1]}
                """);
        verify(chainService).save(source.id().toString(), sourceTurn.id(), new BackportChainService.Request(
                "existing-pr", Optional.empty(), Optional.empty(), ImmutableList.of("internal", "private"),
                Optional.of(new BackportChainService.SourcePullRequest("oss", 1234)), Optional.of(ImmutableList.of(-1, -1))));
        for (String malformed : ImmutableList.of(
                "{\"action\":\"READ\",\"operationKey\":123}",
                "{\"action\":\"READ\",\"operationKey\":\"a\",\"action\":\"READ_CHAIN\",\"chainId\":\"c\"}",
                "{\"action\":\"READ\",\"operationKey\":\"a\"} {}",
                "{\"action\":\"READ_CHAIN\",\"operationKey\":\"a\",\"chainId\":1}",
                "{\"action\":\"SAVE_CHAIN\",\"operationKey\":\"a\",\"destinations\":[1]}",
                "{\"action\":\"SAVE_CHAIN\",\"operationKey\":\"a\",\"destinations\":[\"internal\"],\"sourceHops\":[0.5]}",
                "{\"action\":\"SAVE_CHAIN\",\"operationKey\":\"a\",\"destinations\":[\"internal\"],\"workspaceId\":\"other\"}",
                "{\"action\":\"DISCOVER_BACKPORT\",\"operationKey\":\"a\",\"destinations\":[]}",
                "{\"action\":\"UNKNOWN\",\"operationKey\":\"a\"}", "null")) {
            assertThatThrownBy(() -> bridge.call().apply(malformed)).isInstanceOf(IllegalArgumentException.class);
        }
        when(turns.findActive(source.id())).thenReturn(Optional.of(accepted(source.id(), "later-user-turn")));
        assertThatThrownBy(() -> bridge.call().apply("{\"action\":\"READ\",\"operationKey\":\"bridge\"}"))
                .isInstanceOf(AgentConflictException.class);
        taskData.put(source.id(), source.withSessionReference(new AgentSessionRef(AgentLaneId.CODEX_CLI, 1, "old-thread"), Instant.EPOCH));
        assertThat(resolver.resolve(source.id().toString())).isEmpty();
        taskData.put(source.id(), source.withSessionReference(new AgentSessionRef(AgentLaneId.CODEX_CLI, 2, "new-thread"), Instant.EPOCH));
        assertThat(resolver.resolve(source.id().toString())).isPresent();
    }

    @Test
    void deletedDestinationIsUnavailableInsteadOfPermanentlyStarting()
    {
        var service = service();
        var view = service.start(source.id().toString(), sourceTurn.id(), request("deleted", oldCommit));
        taskData.remove(TaskId.valueOf(view.targetTaskId()));
        dispatched.clear();
        when(turns.findActive(source.id())).thenReturn(Optional.empty());
        assertThat(service.list("repository")).singleElement().satisfies(work -> {
            assertThat(work.state()).isEqualTo("UNAVAILABLE");
            assertThat(work.targetTaskId()).isNull();
            assertThat(work.limitation()).get().asString().contains("unavailable");
        });
    }

    @Test
    void generatedRelatedRequestCannotStartAnotherHandoff()
    {
        var generated = accepted(source.id(), "related-work:" + source.id());
        when(turns.findActive(source.id())).thenReturn(Optional.of(generated));
        assertThatThrownBy(() -> service().start(source.id().toString(), generated.id(), request("recursive", oldCommit)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("automated turn");
        verify(turnService, never()).start(any());
    }

    @Test
    void separatelyRequestedFixUsesTheSavedSettingsHeldToTheSourceTasksLevel()
    {
        taskData.put(source.id(), task(source.id(), "repository", new AgentTaskDefaults(Optional.empty(), Optional.empty(), AgentPermissionPolicy.AUTO)
                .withDevelopmentAutomation(new DevelopmentAutomation(true, AutomationLevel.DRAFT_PR, Optional.empty()))));
        var request = new RelatedWorkspaceWork.Request("fix", "warehouse", RelatedWorkspaceWork.Purpose.FIX, "Fix this upstream issue",
                Optional.empty(), Optional.empty(), Optional.empty());
        var view = service().start(source.id().toString(), sourceTurn.id(), request);
        assertThat(view.state()).isEqualTo("RUNNING");
        var created = ArgumentCaptor.forClass(CreateInteractiveAgentTaskCommand.class);
        verify(taskService).createInteractive(created.capture());
        assertThat(created.getValue().startCommit()).isEqualTo(newCommit);
        // The saved settings reach CI_FIX, but the agent asked from a task the user accepted only up to a draft PR.
        assertThat(created.getValue().defaults().developmentAutomation()).contains(new DevelopmentAutomation(true, AutomationLevel.DRAFT_PR, Optional.empty()));
    }

    @Test
    void fixSplitFromACommitOnlyTaskStillOpensItsOwnDraftPr()
    {
        taskData.put(source.id(), task(source.id(), "repository", new AgentTaskDefaults(Optional.empty(), Optional.empty(), AgentPermissionPolicy.AUTO)
                .withDevelopmentAutomation(DevelopmentAutomation.COMMIT_ONLY)));
        var request = new RelatedWorkspaceWork.Request("fix", "warehouse", RelatedWorkspaceWork.Purpose.FIX, "Fix this upstream issue",
                Optional.empty(), Optional.empty(), Optional.empty());
        service().start(source.id().toString(), sourceTurn.id(), request);
        var created = ArgumentCaptor.forClass(CreateInteractiveAgentTaskCommand.class);
        verify(taskService).createInteractive(created.capture());
        assertThat(created.getValue().defaults().developmentAutomation()).contains(new DevelopmentAutomation(true, AutomationLevel.DRAFT_PR, Optional.empty()));
    }

    @Test
    @SuppressWarnings("unchecked")
    void splitsAFixIntoItsOwnTaskInTheSourceWorkspaceWhenNoWorkspaceIsNamed()
    {
        source = task(source.id(), "warehouse", source.defaults());
        taskData.put(source.id(), source);
        var service = service();
        ObjectProvider<RelatedWorkspaceWork> provider = mock(ObjectProvider.class);
        when(provider.getObject()).thenReturn(service);
        var bridge = new RelatedWorkspaceBridgeResolverImpl(provider, turns, new ObjectMapper().findAndRegisterModules(), mock(ObjectProvider.class))
                .resolve(source.id().toString()).orElseThrow();

        assertThat(bridge.call().apply("""
                {"action":"START","operationKey":"split","purpose":"FIX","question":"Move the logging change into its own pull request"}
                """)).contains("RUNNING");

        var view = service.read(source.id().toString(), sourceTurn.id(), "split");
        assertThat(view.targetWorkspaceId()).isEqualTo("warehouse");
        assertThat(view.repository()).isEqualTo("other/project");
        assertThat(view.kind()).isEqualTo("SAME");
        assertThat(view.direction()).isEmpty();
        AgentTask target = taskData.get(TaskId.valueOf(view.targetTaskId()));
        assertThat(target.workspaceId()).contains("warehouse");
        assertThat(target.worktree()).isNotEqualTo(source.worktree());
        verify(relationships, never()).requireRelated(anyString(), anyString());
        assertThatThrownBy(() -> bridge.call().apply("""
                {"action":"START","operationKey":"look","purpose":"INVESTIGATE","question":"Check API behavior","commit":"%s","revision":"v1"}
                """.formatted(oldCommit))).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("related workspace");
    }

    @Test
    @SuppressWarnings("unchecked")
    void aSplitTakesOverTheUsersOwnPullRequestInsteadOfOpeningAnother()
            throws Exception
    {
        splitHere();
        AgentTask pullRequestTask = task(TaskId.random(), "warehouse", new AgentTaskDefaults(Optional.of("model"), Optional.empty(), AgentPermissionPolicy.AUTO));
        taskData.put(pullRequestTask.id(), pullRequestTask);
        when(pullRequestTasks.assign(eq("warehouse"), eq("other/project"), eq(102), eq(false), any())).thenReturn(pullRequestTask);
        when(turns.list(pullRequestTask.id())).thenReturn(ImmutableList.of());
        var service = service();
        ObjectProvider<RelatedWorkspaceWork> provider = mock(ObjectProvider.class);
        when(provider.getObject()).thenReturn(service);
        var bridge = new RelatedWorkspaceBridgeResolverImpl(provider, turns, new ObjectMapper().findAndRegisterModules(), mock(ObjectProvider.class))
                .resolve(source.id().toString()).orElseThrow();
        String start = """
                {"action":"START","operationKey":"pr-102","purpose":"FIX","question":"Rebase onto main and get CI green","pullRequest":102}
                """;

        assertThat(bridge.call().apply(start)).contains("RUNNING");
        assertThat(bridge.call().apply(start)).contains("RUNNING");

        var view = service.read(source.id().toString(), sourceTurn.id(), "pr-102");
        assertThat(view.targetTaskId()).isEqualTo(pullRequestTask.id().toString());
        assertThat(service.list("warehouse")).singleElement().extracting(RelatedWorkspaceWork.View::targetTaskId).isEqualTo(pullRequestTask.id().toString());
        verify(taskService, never()).createInteractive(any());
        verify(pullRequestTasks, times(1)).assign(eq("warehouse"), eq("other/project"), eq(102), eq(false), any());
        var turn = ArgumentCaptor.forClass(StartAgentTurnCommand.class);
        verify(turnService, times(1)).start(turn.capture());
        assertThat(turn.getValue().taskId()).isEqualTo(pullRequestTask.id());
        assertThat(turn.getValue().message()).contains("takes over the user's pull request #102", "Rebase onto main and get CI green");

        when(pullRequestTasks.assign(eq("warehouse"), eq("other/project"), eq(103), eq(false), any()))
                .thenThrow(new IllegalArgumentException("This is someone else's pull request; confirm its task on the Mac first"));
        var refused = service.start(source.id().toString(), sourceTurn.id(), takeOver("pr-103", 103));
        assertThat(refused.state()).isEqualTo("UNAVAILABLE");
        assertThat(refused.limitation()).hasValueSatisfying(text -> assertThat(text).contains("someone else's pull request"));
        assertThatThrownBy(() -> service.suggest(source.id().toString(), sourceTurn.id(), takeOver("offer", 104)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("SUGGEST offers new work only");
        // Links saved before a split could take over a pull request still read.
        assertThat(new ObjectMapper().findAndRegisterModules().readValue("""
                {"operationKey":"k","workspaceId":"warehouse","purpose":"FIX","question":"q","commit":null,"revision":null}
                """, RelatedWorkspaceWork.Request.class).pullRequest()).isEmpty();
    }

    @Test
    void suggestedSplitWaitsForTheUsersClickThenStartsOnce()
    {
        splitHere();
        var service = service();
        var offered = service.suggest(source.id().toString(), sourceTurn.id(), split("offer"));
        assertThat(offered.state()).isEqualTo("SUGGESTED");
        assertThat(offered.targetTaskId()).isNull();
        verify(taskService, never()).createInteractive(any());
        verify(turnService, never()).start(any());

        // The card outlives the turn that suggested it.
        when(turns.findActive(source.id())).thenReturn(Optional.empty());
        assertThat(service.list("warehouse")).singleElement().extracting(RelatedWorkspaceWork.View::state).isEqualTo("SUGGESTED");
        assertThat(service.decline("warehouse", offered.linkId()).state()).isEqualTo("DECLINED");

        var choice = new RelatedWorkspaceWork.Choice(new AgentLaneId("claude"), "chosen-model", Optional.of("medium"), true, "Fix the parse on main, with a test");
        var started = service.startSuggested("warehouse", offered.linkId(), choice);
        assertThat(started.state()).isEqualTo("RUNNING");
        assertThat(started.targetTaskId()).isEqualTo(offered.linkId());
        assertThat(started.waiting()).isTrue();
        assertThat(started.question()).isEqualTo("Fix the parse on main, with a test");
        assertThat(taskData.get(TaskId.valueOf(offered.linkId())).workspaceId()).contains("warehouse");
        // A second click finds the task started and keeps what the first one chose.
        assertThat(service.startSuggested("warehouse", offered.linkId(), new RelatedWorkspaceWork.Choice(new AgentLaneId("claude"), "other-model", Optional.empty(),
                false, "Something else")).question()).isEqualTo("Fix the parse on main, with a test");
        var created = ArgumentCaptor.forClass(CreateInteractiveAgentTaskCommand.class);
        verify(taskService, times(1)).createInteractive(created.capture());
        assertThat(created.getValue().laneId()).isEqualTo(new AgentLaneId("claude"));
        assertThat(created.getValue().defaults().model()).contains("chosen-model");
        assertThat(created.getValue().defaults().effort()).contains("medium");
        var turn = ArgumentCaptor.forClass(StartAgentTurnCommand.class);
        verify(turnService, times(1)).start(turn.capture());
        assertThat(turn.getValue().message()).contains("Fix the parse on main, with a test");
        assertThatThrownBy(() -> service.decline("warehouse", offered.linkId())).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("already started");
    }

    @Test
    @SuppressWarnings("unchecked")
    void automatedTurnsMaySuggestButNotStart()
    {
        splitHere();
        var generated = accepted(source.id(), "related-work:" + source.id());
        when(turns.findActive(source.id())).thenReturn(Optional.of(generated));
        var service = service();
        ObjectProvider<RelatedWorkspaceWork> provider = mock(ObjectProvider.class);
        when(provider.getObject()).thenReturn(service);
        var bridge = new RelatedWorkspaceBridgeResolverImpl(provider, turns, new ObjectMapper().findAndRegisterModules(), mock(ObjectProvider.class))
                .resolve(source.id().toString()).orElseThrow();

        assertThat(bridge.call().apply("""
                {"action":"SUGGEST","operationKey":"offer","question":"Fix time-zone parsing on main","waits":true}
                """)).contains("SUGGESTED", "\"waits\":true");
        assertThatThrownBy(() -> service.start(source.id().toString(), generated.id(), split("now")))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("automated turn");
        verify(turnService, never()).start(any());
    }

    @Test
    void suggestionsAreOnlyFixesSplitInTheSameRepository()
    {
        assertThatThrownBy(() -> service().suggest(source.id().toString(), sourceTurn.id(),
                new RelatedWorkspaceWork.Request("upstream", "warehouse", RelatedWorkspaceWork.Purpose.FIX, "Fix it upstream",
                        Optional.empty(), Optional.empty(), Optional.empty())))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Suggest only");
    }

    @Test
    void clickDoesNotStartASuggestionWhoseTaskIsGone()
    {
        splitHere();
        var service = service();
        var offered = service.suggest(source.id().toString(), sourceTurn.id(), split("offer"));
        taskData.remove(source.id());

        var view = service.startSuggested("warehouse", offered.linkId(),
                new RelatedWorkspaceWork.Choice(new AgentLaneId("claude"), "destination-model", Optional.empty(), false, "Fix time-zone parsing on main"));
        assertThat(view.state()).isEqualTo("SUGGESTED");
        assertThat(view.limitation()).contains("The source conversation is unavailable");
        verify(taskService, never()).createInteractive(any());
    }

    @Test
    void readsLinksSavedBeforeSuggestions()
            throws Exception
    {
        splitHere();
        var service = service();
        service.start(source.id().toString(), sourceTurn.id(), split("saved"));
        ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
        String key = "workspace.linked-work.warehouse";
        ArrayNode saved = (ArrayNode) mapper.readTree(settings.get(key).orElseThrow());
        saved.forEach(link -> ((ObjectNode) link).remove(ImmutableList.of("suggestedAt", "declinedAt", "waits", "waitEnded")));
        settings.put(key, mapper.writeValueAsString(saved));

        assertThat(service.list("warehouse")).singleElement().satisfies(view -> {
            assertThat(view.state()).isEqualTo("RUNNING");
            assertThat(view.waits()).isFalse();
            assertThat(view.waitEnd()).isEmpty();
        });
    }

    @Test
    void waitingTaskRunsAgainOnceWhenItsSplitMerges()
    {
        splitHere();
        var service = service();
        var view = service.start(source.id().toString(), sourceTurn.id(), split("fix"), true);
        assertThat(view.waiting()).isTrue();
        assertThat(service.holds(source.id())).isTrue();
        when(turns.findActive(source.id())).thenReturn(Optional.empty());
        AgentTask child = taskData.get(TaskId.valueOf(view.linkId()));
        when(ownership.pullRequests(child)).thenReturn(ImmutableList.of(pullRequest(915, "merged")));
        when(ownership.linkedPullRequest(child)).thenReturn(Optional.of(pullRequest(915, "merged")));
        var follower = follower(service);

        follower.check();
        follower.check();
        // A restart reads the same saved link.
        follower(service()).check();

        var resumed = ArgumentCaptor.forClass(StartAgentTurnCommand.class);
        verify(turnService, times(2)).start(resumed.capture());
        assertThat(resumed.getAllValues().getLast().taskId()).isEqualTo(source.id());
        assertThat(resumed.getAllValues().getLast().idempotencyKey()).isEqualTo("split-resume:" + view.linkId());
        assertThat(resumed.getAllValues().getLast().message()).contains("#915 Pull request 915 merged", "Rebase this branch onto the updated default branch");
        var ended = view(service, view.linkId());
        assertThat(ended.waiting()).isFalse();
        assertThat(ended.waitEnd()).contains(RelatedWorkspaceWork.WaitEnd.MERGED);
        assertThat(service.holds(source.id())).isFalse();
    }

    @Test
    void busyTaskGetsTheResumeInItsQueue()
    {
        splitHere();
        var service = service();
        var view = service.start(source.id().toString(), sourceTurn.id(), split("fix"), true);
        AgentTask child = taskData.get(TaskId.valueOf(view.linkId()));
        when(ownership.pullRequests(child)).thenReturn(ImmutableList.of(pullRequest(915, "merged")));

        follower(service).check();

        var queued = ArgumentCaptor.forClass(QueueAgentInputCommand.class);
        verify(turnService).enqueue(queued.capture());
        assertThat(queued.getValue().idempotencyKey()).isEqualTo("split-resume:" + view.linkId());
        verify(turnService, times(1)).start(any());
    }

    @Test
    void closedUnmergedOrStoppedWaitsRunNothing()
    {
        splitHere();
        var service = service();
        var closed = service.start(source.id().toString(), sourceTurn.id(), split("closed"), true);
        var stopped = service.start(source.id().toString(), sourceTurn.id(), split("stopped"), true);
        when(turns.findActive(source.id())).thenReturn(Optional.empty());
        when(ownership.pullRequests(taskData.get(TaskId.valueOf(closed.linkId())))).thenReturn(ImmutableList.of(pullRequest(915, "closed")));
        assertThat(service.endWait("warehouse", stopped.linkId(), RelatedWorkspaceWork.WaitEnd.STOPPED).waitEnd()).contains(RelatedWorkspaceWork.WaitEnd.STOPPED);
        when(ownership.pullRequests(taskData.get(TaskId.valueOf(stopped.linkId())))).thenReturn(ImmutableList.of(pullRequest(916, "merged")));

        follower(service).check();

        assertThat(view(service, closed.linkId()).waitEnd()).contains(RelatedWorkspaceWork.WaitEnd.CLOSED);
        verify(turnService, times(2)).start(any());
        verify(turnService, never()).enqueue(any());
    }

    @Test
    void continueNowRunsTheTaskWithoutTheMerge()
    {
        splitHere();
        var service = service();
        var view = service.start(source.id().toString(), sourceTurn.id(), split("fix"), true);
        when(turns.findActive(source.id())).thenReturn(Optional.empty());

        assertThat(service.endWait("warehouse", view.linkId(), RelatedWorkspaceWork.WaitEnd.CONTINUED).waitEnd()).contains(RelatedWorkspaceWork.WaitEnd.CONTINUED);

        var resumed = ArgumentCaptor.forClass(StartAgentTurnCommand.class);
        verify(turnService, times(2)).start(resumed.capture());
        assertThat(resumed.getAllValues().getLast().message()).contains("continue now, without waiting");
    }

    @Test
    void onlyASplitHereCanMakeTheTaskWait()
    {
        var request = new RelatedWorkspaceWork.Request("fix", "warehouse", RelatedWorkspaceWork.Purpose.FIX, "Fix this upstream issue",
                Optional.empty(), Optional.empty(), Optional.empty());
        assertThatThrownBy(() -> service().start(source.id().toString(), sourceTurn.id(), request, true))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("make this task wait");
        verify(turnService, never()).start(any());
    }

    private static RelatedWorkspaceWork.View view(RelatedWorkspaceWork service, String linkId)
    {
        return service.list("warehouse").stream().filter(view -> view.linkId().equals(linkId)).findFirst().orElseThrow();
    }

    @SuppressWarnings("unchecked")
    private SplitMergeFollower follower(RelatedWorkspaceWork service)
    {
        WorkspaceStore workspaces = mock(WorkspaceStore.class);
        when(workspaces.findAllRetained()).thenReturn(ImmutableList.of(warehouse));
        return new SplitMergeFollower(workspaces, service, tasks, ownership, mock(ObjectProvider.class), Runnable::run);
    }

    private static PullRequest pullRequest(int number, String state)
    {
        return new PullRequest(number, "other/project", number, "Pull request " + number, "contributor", "https://github.com/other/project/pull/" + number,
                Instant.EPOCH, Instant.EPOCH, PullRequest.Origin.AUTHORED, ImmutableList.of(), ImmutableMap.of(), false, null, null, null, ImmutableList.of(),
                PullRequestDetail.CiStatus.PENDING, 1, 0, 0, state, null, null, true, "clean", null, "fix-branch", null, null, null, null);
    }

    private void splitHere()
    {
        source = task(source.id(), "warehouse", source.defaults());
        taskData.put(source.id(), source);
    }

    private static RelatedWorkspaceWork.Request split(String key)
    {
        return new RelatedWorkspaceWork.Request(key, "warehouse", RelatedWorkspaceWork.Purpose.FIX, "Fix time-zone parsing on main",
                Optional.empty(), Optional.empty(), Optional.empty());
    }

    private static RelatedWorkspaceWork.Request takeOver(String key, int number)
    {
        return new RelatedWorkspaceWork.Request(key, "warehouse", RelatedWorkspaceWork.Purpose.FIX, "Land it", Optional.empty(), Optional.empty(), Optional.of(number));
    }

    private RelatedWorkspaceWork service()
    {
        return new RelatedWorkspaceWork(settings, new ObjectMapper().findAndRegisterModules(), relationships, repositories, tasks, turns,
                mock(AgentApprovalStore.class), logs, mock(AgentReviewStore.class), creator, turnService, taskService, models, appSettings, git, mock(InteractiveTaskNaming.class),
                ownership, pullRequests, pullRequestTasks);
    }

    private static PullRequest row(String repo, int number, boolean draft)
    {
        return new PullRequest(number, repo, number, "Pull request " + number, "contributor", "https://github.com/" + repo + "/pull/" + number, Instant.EPOCH, Instant.EPOCH,
                PullRequest.Origin.AUTHORED, ImmutableList.of(), ImmutableMap.of(), draft, null, null, null, ImmutableList.of(), PullRequestDetail.CiStatus.PENDING, 1, 0, 0,
                "open", null, null, true, "clean", null, "feature-branch", null, null, null, null);
    }

    private static PullRequestDetail detail(String body, List<String> categories)
    {
        return new PullRequestDetail(1, "owner/repo", 1, "Title", "https://github.com/owner/repo/pull/1", "open", false, true, "clean",
                "contributor", "", Instant.EPOCH, Instant.EPOCH, null, "main", "feature-branch", "abc123", body, ImmutableList.of(), ImmutableList.of(), null,
                ImmutableList.of(), 1, 0, 1, 0, PullRequestDetail.CiStatus.PENDING, ImmutableList.of(),
                categories.stream()
                        .map(category -> new PullRequestDetail.CheckRun(1L, "ci / " + category, "completed", null, null, "actions", category, Instant.EPOCH, Instant.EPOCH))
                        .collect(ImmutableList.toImmutableList()),
                ImmutableList.of(), true);
    }

    private RelatedWorkspaceWork.Request request(String key, String commit)
    {
        return new RelatedWorkspaceWork.Request(key, "warehouse", RelatedWorkspaceWork.Purpose.INVESTIGATE, "Check API behavior",
                Optional.of(commit), Optional.of("v1"), Optional.empty());
    }

    private AgentTask task(TaskId id, String workspaceId, AgentTaskDefaults defaults)
    {
        return created(id, Optional.of(workspaceId), true, "Secret source title", AgentLaneId.CODEX_CLI,
                new RepositoryIdentity("owner", workspaceId), repository, defaults, Instant.EPOCH);
    }

    private static AgentTurn accepted(TaskId taskId, String key)
    {
        return AgentTurn.accepted(TurnId.random(), taskId, key, new AgentTurnSettings(Optional.empty(), Optional.empty(), AgentPermissionPolicy.AUTO,
                Duration.ofMinutes(5), ImmutableList.of(), Optional.empty(), Optional.empty()), Instant.EPOCH);
    }

    private static AgentEventEnvelope event(AgentTurn turn, AgentEventSource source, MessagePhase phase, String text)
    {
        return new AgentEventEnvelope(AgentEventEnvelope.CURRENT_SCHEMA_VERSION, EventId.random(), 1, turn.taskId(), Optional.of(turn.id()), source,
                Instant.EPOCH, new AgentEventPayload.AssistantMessage(MessageKind.ANSWER, phase, text));
    }

    private String command(String... args)
    {
        var result = git.run(repository, args);
        assertThat(result.successful()).as(result.output()).isTrue();
        return result.output().strip();
    }

    private static Answer<List<AgentEventEnvelope>> marked(List<AgentEventEnvelope> log)
    {
        return call -> {
            Set<LogMark> marks = call.getArgument(1);
            return log.stream().filter(event -> LogMark.of(event).filter(marks::contains).isPresent()).toList();
        };
    }
}
