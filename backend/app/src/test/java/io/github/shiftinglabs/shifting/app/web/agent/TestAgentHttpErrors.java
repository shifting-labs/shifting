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
package io.github.shiftinglabs.shifting.app.web.agent;

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.agent.core.AgentApprovalService;
import io.github.shiftinglabs.shifting.agent.core.AgentCompletionService;
import io.github.shiftinglabs.shifting.agent.core.AgentConflictException;
import io.github.shiftinglabs.shifting.agent.core.AgentEventEnvelope;
import io.github.shiftinglabs.shifting.agent.core.AgentEventPayload;
import io.github.shiftinglabs.shifting.agent.core.AgentEventService;
import io.github.shiftinglabs.shifting.agent.core.AgentEventSource;
import io.github.shiftinglabs.shifting.agent.core.AgentHistoryPage;
import io.github.shiftinglabs.shifting.agent.core.AgentMetricsService;
import io.github.shiftinglabs.shifting.agent.core.AgentResourceService;
import io.github.shiftinglabs.shifting.agent.core.AgentRuntimeStopImpact;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskDefaults;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskNotFoundException;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskService;
import io.github.shiftinglabs.shifting.agent.core.AgentTurnService;
import io.github.shiftinglabs.shifting.agent.core.DevelopmentAutomation;
import io.github.shiftinglabs.shifting.agent.core.EventId;
import io.github.shiftinglabs.shifting.agent.core.RepositoryIdentity;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TaskWorktree;
import io.github.shiftinglabs.shifting.agent.core.TitleSource;
import io.github.shiftinglabs.shifting.agent.core.WorktreeMutationClaim;
import io.github.shiftinglabs.shifting.agent.core.impl.AgentMaintenance;
import io.github.shiftinglabs.shifting.agent.core.impl.AgentRuntimeRegistry;
import io.github.shiftinglabs.shifting.agent.core.store.AgentEventOutboxStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentProcessLaunchStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTurnStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentUnitOfWork;
import io.github.shiftinglabs.shifting.agent.core.store.QueuedInputStore;
import io.github.shiftinglabs.shifting.agent.core.store.SteerDeliveryStore;
import io.github.shiftinglabs.shifting.agent.spi.AgentCapabilities;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.AgentPermissionPolicy;
import io.github.shiftinglabs.shifting.agent.spi.AgentProviderStatus;
import io.github.shiftinglabs.shifting.agent.spi.AgentUnavailableException;
import io.github.shiftinglabs.shifting.app.agenda.ItemTaskStarter;
import io.github.shiftinglabs.shifting.app.agent.AgentTaskStartupProgress;
import io.github.shiftinglabs.shifting.app.agent.InteractiveAgentTaskCreator;
import io.github.shiftinglabs.shifting.app.agent.InteractiveAgentTaskStarter;
import io.github.shiftinglabs.shifting.app.agent.InteractiveTaskNaming;
import io.github.shiftinglabs.shifting.app.agent.IssueDevelopmentService;
import io.github.shiftinglabs.shifting.app.agent.runtime.AgentServingGate;
import io.github.shiftinglabs.shifting.app.agent.runtime.AgentStartupRecovery;
import io.github.shiftinglabs.shifting.app.agent.runtime.LaneAgents;
import io.github.shiftinglabs.shifting.app.ci.CiAutofixService;
import io.github.shiftinglabs.shifting.app.context.ContextBuildService;
import io.github.shiftinglabs.shifting.app.discussion.ReviewFixService;
import io.github.shiftinglabs.shifting.app.git.command.GitCommandRunner;
import io.github.shiftinglabs.shifting.app.mcp.McpServerRegistry;
import io.github.shiftinglabs.shifting.app.merge.AutoMergeService;
import io.github.shiftinglabs.shifting.app.process.ProcessSupervisor;
import io.github.shiftinglabs.shifting.app.review.ReviewRound;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestService;
import io.github.shiftinglabs.shifting.app.service.recent.RecentTouchRecorder;
import io.github.shiftinglabs.shifting.app.service.settings.AppSettingsService;
import io.github.shiftinglabs.shifting.app.service.settings.ModelCatalogs;
import io.github.shiftinglabs.shifting.app.service.settings.ModelSettingsService;
import io.github.shiftinglabs.shifting.app.web.GlobalExceptionHandler;
import io.github.shiftinglabs.shifting.app.workitem.WorkItemService;
import io.github.shiftinglabs.shifting.app.workspace.ManagedWorktreeService;
import io.github.shiftinglabs.shifting.app.workspace.TaskPullRequestOwnership;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceHostingService;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceProvisioningService;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceRepositoryService;
import io.github.shiftinglabs.shifting.core.ci.CiAutofixRun;
import io.github.shiftinglabs.shifting.core.ci.CiAutofixRunId;
import io.github.shiftinglabs.shifting.core.ci.CiAutofixStore;
import io.github.shiftinglabs.shifting.core.domain.PullRequestRef;
import io.github.shiftinglabs.shifting.core.domain.RepoRef;
import io.github.shiftinglabs.shifting.core.store.AssistantStore;
import io.github.shiftinglabs.shifting.core.store.PullRequestStore;
import io.github.shiftinglabs.shifting.core.store.PullRequestTaskStore;
import io.github.shiftinglabs.shifting.core.store.TaskListDetailsStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockMakers;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.OptionalLong;

import static io.github.shiftinglabs.shifting.agent.core.AgentTaskFixtures.created;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup;

class TestAgentHttpErrors
{
    private MockMvc mvc;
    private final ContextBuildService contextBuilds = mock(ContextBuildService.class);
    private AgentTaskService taskService;
    private AgentTurnService turnService;
    private final AgentEventService events = mock(AgentEventService.class);
    private AgentStartupRecovery startupRecovery;
    private LaneAgents lanes;
    private WorkspaceRepositoryService workspaces;
    private GitCommandRunner git;
    private AgentCompletionService completionService;
    private CiAutofixStore ciRuns;
    private CiAutofixService ci;
    private final ManagedWorktreeService managedWorktrees = mock(ManagedWorktreeService.class, withSettings().mockMaker(MockMakers.INLINE));

    @BeforeEach
    void setUp()
    {
        taskService = mock(AgentTaskService.class);
        turnService = mock(AgentTurnService.class);
        startupRecovery = startupRecovery(turnService);
        lanes = mock(LaneAgents.class);
        workspaces = mock(WorkspaceRepositoryService.class);
        git = mock(GitCommandRunner.class);
        completionService = mock(AgentCompletionService.class);
        ciRuns = mock(CiAutofixStore.class);
        ci = mock(CiAutofixService.class);
        AppSettingsService appSettings = mock(AppSettingsService.class);
        when(appSettings.developmentAutomation()).thenReturn(DevelopmentAutomation.DEFAULT);
        AgentTaskStartupProgress startupProgress = new AgentTaskStartupProgress();
        AgentController controller = new AgentController(
                taskService,
                contextBuilds,
                mock(ItemTaskStarter.class),
                new InteractiveAgentTaskStarter(new InteractiveAgentTaskCreator(
                        taskService,
                        turnService,
                        lanes,
                        mock(ModelSettingsService.class),
                        mock(McpServerRegistry.class),
                        workspaces,
                        mock(WorkspaceProvisioningService.class),
                        managedWorktrees,
                        git,
                        appSettings,
                        startupProgress,
                        mock(PullRequestStore.class),
                        mock(WorkspaceHostingService.class)),
                        mock(IssueDevelopmentService.class),
                        mock(WorkItemService.class),
                        taskService,
                        mock(AgentTaskStore.class),
                        turnService,
                        mock(AgentResourceService.class),
                        mock(ModelSettingsService.class),
                        startupProgress,
                        mock(RecentTouchRecorder.class),
                        mock(InteractiveTaskNaming.class)),
                startupRecovery,
                turnService,
                events,
                mock(AgentApprovalService.class),
                completionService,
                mock(AgentMetricsService.class),
                lanes,
                mock(ModelSettingsService.class),
                mock(ModelCatalogs.class),
                mock(McpServerRegistry.class),
                mock(AgentResourceService.class),
                mock(RecentTouchRecorder.class),
                mock(PullRequestTaskStore.class),
                managedWorktrees,
                mock(PullRequestService.class),
                appSettings,
                ciRuns,
                ci,
                startupProgress,
                new AgentStreamRegistry(),
                mock(IssueDevelopmentService.class),
                mock(TaskPullRequestOwnership.class),
                mock(ReviewFixService.class),
                mock(AutoMergeService.class),
                mock(InteractiveTaskNaming.class),
                mock(TaskListDetailsStore.class),
                mock(ReviewRound.class),
                mock(AssistantStore.class));
        mvc = standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void mapsHistoryPagesAndForwardsTheirCursors()
            throws Exception
    {
        TaskId id = TaskId.random();
        var message = new AgentEventPayload.AssistantMessage(AgentEventPayload.MessageKind.ANSWER, AgentEventPayload.MessagePhase.FINAL, "hello");
        var event = new AgentEventEnvelope(AgentEventEnvelope.CURRENT_SCHEMA_VERSION, EventId.random(), 2, id, Optional.empty(), AgentEventSource.root(), Instant.EPOCH, message);
        AgentHistoryPage latest = new AgentHistoryPage(ImmutableList.of(event), OptionalLong.of(120), OptionalLong.empty(), 2);
        AgentHistoryPage older = new AgentHistoryPage(ImmutableList.of(), OptionalLong.empty(), OptionalLong.of(120), 2);
        when(events.readHistory(id, OptionalLong.empty(), OptionalLong.empty())).thenReturn(latest);
        when(events.readHistory(id, OptionalLong.of(120), OptionalLong.empty())).thenReturn(older);
        when(events.readHistory(id, OptionalLong.empty(), OptionalLong.of(120))).thenReturn(latest);

        String history = "/agent/tasks/{id}/history";
        mvc.perform(get(history, id).queryParam("limit", "1000000"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.latestSequence").value(2))
                .andExpect(jsonPath("$.events[0].sequence").value(2))
                .andExpect(jsonPath("$.events[0].type").value("assistant_message"))
                .andExpect(jsonPath("$.events[0].payload.text").value("hello"))
                .andExpect(jsonPath("$.beforeCursor").value("120"))
                .andExpect(jsonPath("$.afterCursor").isEmpty());
        mvc.perform(get(history, id).queryParam("before", "120"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.beforeCursor").isEmpty())
                .andExpect(jsonPath("$.afterCursor").value("120"));
        mvc.perform(get(history, id).queryParam("after", "120"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.events[0].sequence").value(2));
        verify(events).readHistory(id, OptionalLong.empty(), OptionalLong.of(120));
    }

    @Test
    void returnsTypedProviderFailureBeforeInteractiveAllocation()
            throws Exception
    {
        AgentLaneId claude = new AgentLaneId("claude");
        when(taskService.getInteractive(any(), any())).thenAnswer(invocation -> {
            throw new AgentTaskNotFoundException(invocation.getArgument(1));
        });
        when(lanes.status(eq(claude), any())).thenReturn(new AgentProviderStatus(
                claude,
                AgentProviderStatus.Readiness.AUTHENTICATION_REQUIRED,
                Optional.of("2.1.259"),
                "Claude sign-in required",
                AgentCapabilities.none(),
                Optional.of("claude auth login")));

        mvc.perform(post("/agent/tasks")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"taskId":"11111111-1111-1111-1111-111111111111",
                                "workspaceId":"workspace-1","message":"Review this",
                                "laneId":"claude","defaults":{"model":"opus","effort":"High",
                                "permissionPolicy":"AUTO"},"idempotencyKey":"create-1"}
                                """))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("AGENT_PROVIDER_UNAVAILABLE"))
                .andExpect(jsonPath("$.laneId").value("claude"))
                .andExpect(jsonPath("$.readiness").value("AUTHENTICATION_REQUIRED"))
                .andExpect(jsonPath("$.diagnostic").value("Claude sign-in required"))
                .andExpect(jsonPath("$.signInCommand").value("claude auth login"));

        verify(taskService, never()).createInteractive(any());
        verify(turnService, never()).start(any());
        verifyNoInteractions(workspaces, git);
    }

    @Test
    void refusesToDeleteARunningTaskAndTreatsAnAbsentOneAsDeleted()
            throws Exception
    {
        TaskId taskId = TaskId.random();
        TaskWorktree worktree = new TaskWorktree(
                taskId,
                "workspace-1",
                new RepositoryIdentity("shifting", "sample"),
                Path.of("/tmp/shifting-worktrees").resolve(taskId.toString()),
                "shifting/task/" + taskId,
                "0123456789012345678901234567890123456789");
        AgentTask task = created(
                taskId,
                true,
                "Delete me",
                TitleSource.USER,
                AgentLaneId.CODEX_CLI,
                worktree,
                AgentTaskDefaults.forPermission(AgentPermissionPolicy.AUTO),
                Instant.parse("2026-08-16T00:00:00Z"));
        when(taskService.getInteractive("workspace-1", taskId)).thenReturn(task);
        doThrow(new AgentConflictException("Task has an active turn")).when(completionService).delete(taskId);

        mvc.perform(delete("/agent/tasks/{taskId}", taskId.toString()).queryParam("workspaceId", "workspace-1"))
                .andExpect(status().isConflict());
        // A patch must say what changes; neither or both is a bad request, not a guess.
        mvc.perform(patch("/agent/tasks/{taskId}", taskId.toString())
                        .queryParam("workspaceId", "workspace-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedVersion\":0}"))
                .andExpect(status().isBadRequest());

        when(taskService.getInteractive("workspace-1", taskId)).thenThrow(new AgentTaskNotFoundException(taskId));
        mvc.perform(delete("/agent/tasks/{taskId}", taskId.toString()).queryParam("workspaceId", "workspace-1"))
                .andExpect(status().isNoContent());
        verify(completionService).delete(taskId);
    }

    @Test
    void mapsDomainFailuresToStableHttpStatuses()
            throws Exception
    {
        String taskId = TaskId.random().toString();
        when(taskService.getInteractive(any(), any()))
                .thenThrow(new AgentTaskNotFoundException(TaskId.valueOf(taskId)));
        mvc.perform(get("/agent/tasks/{taskId}", taskId)
                        .queryParam("workspaceId", "workspace-1"))
                .andExpect(status().isNotFound());
        mvc.perform(get("/agent/tasks/{taskId}", taskId))
                .andExpect(status().isBadRequest());

        when(turnService.start(any())).thenThrow(new AgentConflictException("active turn"));
        when(taskService.get(TaskId.valueOf(taskId))).thenReturn(created(
                TaskId.valueOf(taskId),
                Optional.of("workspace-1"),
                true,
                "Active task",
                AgentLaneId.CODEX_CLI,
                new RepositoryIdentity("shifting", "sample"),
                Path.of("/tmp/shifting-worktrees").resolve(taskId),
                AgentTaskDefaults.forPermission(AgentPermissionPolicy.AUTO),
                Instant.parse("2026-08-16T00:00:00Z")));
        mvc.perform(post("/agent/tasks/{taskId}/turns", taskId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"message\":\"hello\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/agent/tasks/{taskId}/turns", taskId)
                        .header("Idempotency-Key", "request-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"message\":\"hello\",\"expectedVersion\":0}"))
                .andExpect(status().isConflict());

        when(lanes.statuses()).thenThrow(new AgentUnavailableException("provider unavailable"));
        mvc.perform(get("/agent/providers/status"))
                .andExpect(status().isServiceUnavailable());
    }

    @Test
    void taskReadsExposeLinkedCiWithoutDrivingItOrInspectingGit()
            throws Exception
    {
        AgentTask task = deliveryTask();
        Instant now = task.createdAt();
        String head = "a".repeat(40);
        CiAutofixRun run = CiAutofixRun.create(CiAutofixRunId.random(), "owned-ci",
                new CiAutofixRun.Scope(new PullRequestRef("shifting", "sample", 42), RepoRef.of("shifting", "sample"), "workspace-1", RepoRef.of("shifting", "sample"), "author",
                        task.taskWorktree().orElseThrow().generatedBranch(), "main", "claude-cli", Optional.of(task.id().toString())),
                head, head, head, new CiAutofixRun.Authorization(now), now);
        when(taskService.getInteractive("workspace-1", task.id())).thenReturn(task);
        when(ciRuns.listByParentTaskId(task.id().toString())).thenReturn(ImmutableList.of(run));
        when(ci.canMessage(run)).thenReturn(false);
        when(ci.pullRequestUrl(run)).thenReturn("https://git.example.com/shifting/sample/-/merge_requests/42");

        mvc.perform(get("/agent/tasks/{taskId}", task.id()).queryParam("workspaceId", "workspace-1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.developmentCi.runId").value(run.id().toString()))
                .andExpect(jsonPath("$.developmentCi.activity").value("WATCHING_CI"))
                .andExpect(jsonPath("$.developmentCi.attemptsUsed").value(0))
                .andExpect(jsonPath("$.developmentCi.maxAttempts").value(3))
                .andExpect(jsonPath("$.developmentCi.canMessage").value(false))
                .andExpect(jsonPath("$.developmentCi.pullRequestUrl").value("https://git.example.com/shifting/sample/-/merge_requests/42"));
        verify(ci).canMessage(run);
        verify(ci).pullRequestUrl(run);
        verifyNoMoreInteractions(ci);
        verifyNoInteractions(turnService, completionService, git);
    }

    @Test
    void deleteStopsDeliveryAndRemovesLinkedLocalWorkBeforeTheParent()
            throws Exception
    {
        AgentTask task = deliveryTask();
        when(taskService.getInteractive("workspace-1", task.id())).thenReturn(task);
        when(turnService.stopImpact(task.id())).thenReturn(new AgentRuntimeStopImpact(task.id(), "owner-generation", Optional.empty(), false));

        mvc.perform(delete("/agent/tasks/{taskId}", task.id()).queryParam("workspaceId", "workspace-1"))
                .andExpect(status().isNoContent());
        var order = inOrder(turnService, ci, completionService);
        order.verify(turnService).stopImpact(task.id());
        order.verify(turnService).stopRuntime(task.id(), "owner-generation");
        order.verify(ci).deleteDevelopment(task.id());
        order.verify(completionService).delete(task.id());
    }

    @Test
    void unknownCiWriterPreventsParentDeletion()
            throws Exception
    {
        AgentTask task = deliveryTask().withDevelopmentContinuation(false, Instant.EPOCH);
        when(taskService.getInteractive("workspace-1", task.id())).thenReturn(task);
        doThrow(new AgentConflictException("CI repair agent stop is unproven")).when(ci).deleteDevelopment(task.id());

        mvc.perform(delete("/agent/tasks/{taskId}", task.id()).queryParam("workspaceId", "workspace-1"))
                .andExpect(status().isConflict());
        verify(completionService, never()).delete(any());
    }

    @Test
    void markedRecoveredParentUsesRecoveryProofBeforeDelete()
            throws Exception
    {
        AgentTask task = deliveryTask().claimWorktreeMutation(WorktreeMutationClaim.recovery("unverified-provider", Instant.EPOCH), Instant.EPOCH);
        when(taskService.getInteractive("workspace-1", task.id())).thenReturn(task);
        when(turnService.stopImpact(task.id())).thenReturn(new AgentRuntimeStopImpact(task.id(), "task:0", Optional.empty(), false));

        // The separate recovery store cannot establish ownership; Delete must propagate that refusal.
        mvc.perform(delete("/agent/tasks/{taskId}", task.id()).queryParam("workspaceId", "workspace-1"))
                .andExpect(status().isNotFound());
        verify(turnService, never()).stopRuntime(any(), any());
        verifyNoInteractions(ci, completionService);
    }

    @Test
    void markingFailedCannotBypassLinkedWriterShutdown()
            throws Exception
    {
        AgentTask task = deliveryTask();
        when(taskService.get(task.id())).thenReturn(task);
        when(taskService.getInteractive("workspace-1", task.id())).thenReturn(task);

        mvc.perform(post("/agent/tasks/{taskId}/mark-failed", task.id()).queryParam("workspaceId", "workspace-1")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"Start over\"}"))
                .andExpect(status().isConflict());
        verifyNoInteractions(completionService);
    }

    @Test
    void contextLifecycleRequiresTheCurrentBuildInItsWorkspace()
            throws Exception
    {
        AgentTask task = created(TaskId.random(), Optional.of("workspace-1"), false, "Check", AgentLaneId.CODEX_CLI,
                new RepositoryIdentity("shifting", "sample"), Path.of("/tmp/context-check"),
                AgentTaskDefaults.forPermission(AgentPermissionPolicy.AUTO), Instant.EPOCH);
        when(taskService.get(task.id())).thenReturn(task);
        when(contextBuilds.task("workspace-1", task.id().toString())).thenReturn(task);
        when(contextBuilds.task("other", task.id().toString())).thenThrow(new AgentTaskNotFoundException(task.id()));
        when(turnService.stopImpact(task.id())).thenReturn(new AgentRuntimeStopImpact(task.id(), "generation", Optional.empty(), false));
        when(turnService.stopRuntime(task.id(), "generation")).thenReturn(task);

        mvc.perform(get("/agent/tasks/{taskId}/runtime/stop-impact", task.id()).queryParam("workspaceId", "workspace-1"))
                .andExpect(status().isOk());
        mvc.perform(get("/agent/tasks/{taskId}/runtime/stop-impact", task.id()).queryParam("workspaceId", "other"))
                .andExpect(status().isNotFound());
        mvc.perform(post("/agent/tasks/{taskId}/runtime/stop", task.id()).queryParam("workspaceId", "workspace-1")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"generation\":\"generation\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.interactive").value(false));
        mvc.perform(post("/agent/tasks/{taskId}/mark-failed", task.id()).queryParam("workspaceId", "workspace-1")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"Start over\"}"))
                .andExpect(status().isOk());
        mvc.perform(post("/agent/tasks/{taskId}/cleanup", task.id()).queryParam("workspaceId", "workspace-1"))
                .andExpect(status().isOk());
        verify(turnService).stopImpact(task.id());
        verify(turnService).stopRuntime(task.id(), "generation");
        verify(completionService).abandon(task.id(), "Start over");
        verify(completionService, times(2)).cleanupWorktree(task.id());
        verify(taskService, never()).getInteractive(any(), any());
    }

    @Test
    void inspectsOnlyRequestedTaskCheckouts()
            throws Exception
    {
        AgentTask selected = deliveryTask();
        AgentTask hidden = deliveryTask();
        when(taskService.list("workspace-1", 100)).thenReturn(ImmutableList.of(selected, hidden));

        mvc.perform(get("/agent/tasks/changes").queryParam("workspaceId", "workspace-1").queryParam("taskIds", selected.id().toString()))
                .andExpect(status().isOk());

        verify(managedWorktrees).changes("workspace-1", ImmutableList.of(selected.taskWorktree().orElseThrow()));
        verifyNoMoreInteractions(managedWorktrees);
    }

    private static AgentTask deliveryTask()
    {
        TaskId id = TaskId.random();
        TaskWorktree worktree = new TaskWorktree(id, "workspace-1", new RepositoryIdentity("shifting", "sample"),
                Path.of("/tmp/shifting-worktrees").resolve(id.toString()), "shifting/task/" + id, "a".repeat(40));
        return created(id, true, "Delivery", TitleSource.USER, AgentLaneId.CODEX_CLI, worktree,
                AgentTaskDefaults.forPermission(AgentPermissionPolicy.AUTO), Instant.EPOCH).withDevelopmentContinuation(true, Instant.EPOCH);
    }

    private static AgentStartupRecovery startupRecovery(AgentTurnService turns)
    {
        AgentTaskStore taskStore = mock(AgentTaskStore.class, CALLS_REAL_METHODS);
        AgentTurnStore turnStore = mock(AgentTurnStore.class);
        AgentEventOutboxStore outboxStore = mock(AgentEventOutboxStore.class);
        AgentEventService eventService = mock(AgentEventService.class);
        AgentMaintenance maintenance = new AgentMaintenance(
                taskStore,
                turnStore,
                mock(QueuedInputStore.class),
                mock(SteerDeliveryStore.class),
                mock(AgentUnitOfWork.class),
                outboxStore,
                mock(AgentApprovalService.class),
                mock(AgentMetricsService.class),
                mock(AgentCompletionService.class),
                new AgentRuntimeRegistry(mock(AgentTaskStore.class), ignored -> {}, ignored -> false, true),
                Clock.systemUTC());
        return new AgentStartupRecovery(
                outboxStore,
                eventService,
                maintenance,
                mock(ProcessSupervisor.class),
                new AgentServingGate(),
                mock(AgentProcessLaunchStore.class),
                taskStore,
                turnStore, turns, mock(LaneAgents.class));
    }
}
