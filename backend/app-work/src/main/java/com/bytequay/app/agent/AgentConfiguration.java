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
package com.bytequay.app.agent;

import com.bytequay.agent.core.AgentApprovalPolicy;
import com.bytequay.agent.core.AgentApprovalService;
import com.bytequay.agent.core.AgentCompletionService;
import com.bytequay.agent.core.AgentEventService;
import com.bytequay.agent.core.AgentMetricsService;
import com.bytequay.agent.core.AgentResourceService;
import com.bytequay.agent.core.AgentTask;
import com.bytequay.agent.core.AgentTaskService;
import com.bytequay.agent.core.AgentTurn;
import com.bytequay.agent.core.AgentTurnService;
import com.bytequay.agent.core.CodeQueryService;
import com.bytequay.agent.core.ReviewTurnInputResolver;
import com.bytequay.agent.core.TaskId;
import com.bytequay.agent.core.TaskToolCatalog;
import com.bytequay.agent.core.WorktreeService;
import com.bytequay.agent.core.impl.AgentMaintenance;
import com.bytequay.agent.core.impl.AgentRuntimeRegistry;
import com.bytequay.agent.core.impl.DefaultAgentApprovalService;
import com.bytequay.agent.core.impl.DefaultAgentCompletionService;
import com.bytequay.agent.core.impl.DefaultAgentEventService;
import com.bytequay.agent.core.impl.DefaultAgentMetricsService;
import com.bytequay.agent.core.impl.DefaultAgentTaskService;
import com.bytequay.agent.core.impl.DefaultAgentTurnService;
import com.bytequay.agent.core.impl.FileAgentResourceService;
import com.bytequay.agent.core.impl.FileTaskLogStore;
import com.bytequay.agent.core.store.AgentApprovalStore;
import com.bytequay.agent.core.store.AgentEventOutboxStore;
import com.bytequay.agent.core.store.AgentTaskStore;
import com.bytequay.agent.core.store.AgentTurnStore;
import com.bytequay.agent.core.store.AgentUnitOfWork;
import com.bytequay.agent.core.store.QueuedInputStore;
import com.bytequay.agent.core.store.SteerDeliveryStore;
import com.bytequay.agent.core.store.TaskLogStore;
import com.bytequay.agent.spi.AgentLaneId;
import com.bytequay.agent.spi.BridgeResolver;
import com.bytequay.agent.spi.DevelopmentResultBridge;
import com.bytequay.agent.spi.GoogleWorkspaceBridge;
import com.bytequay.agent.spi.IssueContextBridge;
import com.bytequay.agent.spi.LocalReviewBridge;
import com.bytequay.agent.spi.MemoryBridge;
import com.bytequay.agent.spi.PullRequestCiBridge;
import com.bytequay.agent.spi.PullRequestContextBridge;
import com.bytequay.agent.spi.PullRequestLookupBridge;
import com.bytequay.agent.spi.RelatedWorkspaceBridge;
import com.bytequay.agent.spi.ReviewBridge;
import com.bytequay.agent.spi.TaskPublicationBridge;
import com.bytequay.agent.spi.TaskPullRequestEditBridge;
import com.bytequay.agent.spi.TaskPullRequestReplacementBridge;
import com.bytequay.agent.spi.WorkItemBridge;
import com.bytequay.app.agent.runtime.AgentProperties;
import com.bytequay.app.agent.runtime.AgentStartupRecovery;
import com.bytequay.app.agent.runtime.CliLane;
import com.bytequay.app.agent.runtime.LaneAgents;
import com.bytequay.app.assistant.AssistantDecisions;
import com.bytequay.app.ci.CiAutofixService;
import com.bytequay.app.ci.CiMemoryService;
import com.bytequay.app.ci.DevelopmentCiOwnership;
import com.bytequay.app.composer.ComposerItems;
import com.bytequay.app.context.RepositoryGuidelineReader;
import com.bytequay.app.discussion.ReviewFixService;
import com.bytequay.app.git.command.GitCommandRunner;
import com.bytequay.app.jira.JiraService;
import com.bytequay.app.memory.MemoryDelivery;
import com.bytequay.app.memory.RecipeChecks;
import com.bytequay.app.process.LaunchIntentRecorder;
import com.bytequay.app.process.ProcessSupervisor;
import com.bytequay.app.process.impl.DefaultProcessSupervisor;
import com.bytequay.app.service.ai.TextOnlyHelper;
import com.bytequay.app.service.credentials.CredentialService;
import com.bytequay.app.service.hosting.HostingConnectionService;
import com.bytequay.app.service.hosting.HostingIntegrations;
import com.bytequay.app.service.pr.PullRequestService;
import com.bytequay.app.service.settings.AgentSkillService;
import com.bytequay.app.service.settings.AppSettingsService;
import com.bytequay.app.workspace.WorkspaceHostingService;
import com.bytequay.core.ci.CiAutofixStore;
import com.bytequay.core.review.AgentReview;
import com.bytequay.core.review.AgentReviewStore;
import com.bytequay.core.review.ReviewRun;
import com.bytequay.core.store.PullRequestReplacementStore;
import com.bytequay.core.store.PullRequestStore;
import com.bytequay.core.store.PullRequestTaskStore;
import com.bytequay.core.store.WorkspaceStore;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;

import static com.bytequay.app.config.AsyncConfig.IO_EXECUTOR;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(AgentProperties.class)
public class AgentConfiguration
{
    @Bean
    public ProcessSupervisor processSupervisor(AgentProperties properties, LaunchIntentRecorder intents)
    {
        return new DefaultProcessSupervisor(properties.runtimeRoot().resolve("_processes"), intents);
    }

    @Bean
    @ConditionalOnProperty(name = "bytequay.agent.codex-enabled", havingValue = "true")
    public CliLane codexLane(AgentProperties properties)
    {
        return new CliLane(AgentLaneId.CODEX_CLI, "Codex", _ -> LaneAgents.codex(properties, properties.codexHome()).build());
    }

    @Bean
    @ConditionalOnProperty(name = "bytequay.agent.claude-enabled", havingValue = "true")
    public CliLane claudeLane(AgentProperties properties)
    {
        return new CliLane(AgentLaneId.CLAUDE_CLI, "Claude Code", setup -> LaneAgents.claude(properties, properties.claudeHome(), setup).build());
    }

    @Bean
    @ConditionalOnClass(name = LaneAgents.ANTIGRAVITY_BUILDER)
    @ConditionalOnProperty(name = "bytequay.agent.antigravity-enabled", havingValue = "true")
    public CliLane antigravityLane(AgentProperties properties, @Value("${bytequay.agent.antigravity-executable:}") String executable)
    {
        return new CliLane(AgentLaneId.ANTIGRAVITY_CLI, "Antigravity", _ -> LaneAgents.antigravity(properties, executable));
    }

    @Bean
    public DevelopmentCiOwnership developmentCiOwnership(
            CiAutofixStore store, AgentTaskStore tasks, AgentTurnStore turns, PullRequestTaskStore assignments, PullRequestStore pullRequests,
            WorkspaceStore workspaces, AgentEventService events, AgentRuntimeRegistry runtimes)
    {
        return new DevelopmentCiOwnership(store, tasks, turns, assignments, pullRequests, workspaces, events, runtimes);
    }

    @Bean(destroyMethod = "close")
    public AgentRuntimeRegistry agentRuntimeRegistry(AgentTaskStore taskStore, ObjectProvider<DevelopmentCiOwnership> ciOwnership, AgentReviewStore reviews,
            @Value("${bytequay.agent.codex-process-reuse:true}") boolean processReuse)
    {
        // A review run moves through several turns; a developer turn started between two of them would fail the next one.
        return new AgentRuntimeRegistry(taskStore, task -> ciOwnership.getObject().requireSourceAdmission(task), task -> reviews.findReviewByTask(task.id().toString())
                .filter(review -> review.state() == AgentReview.State.OPEN && !review.followUpPaused())
                .filter(review -> reviews.listRuns(review.id()).stream().anyMatch(ReviewRun::active))
                .isPresent(), processReuse);
    }

    @Bean
    public AgentResourceService agentResourceService(AgentProperties properties)
    {
        return new FileAgentResourceService(properties.runtimeRoot());
    }

    @Bean
    public TaskLogStore taskLogStore(AgentResourceService resourceService)
    {
        return new FileTaskLogStore(resourceService);
    }

    @Bean
    public Clock agentClock()
    {
        return Clock.systemUTC();
    }

    @Bean(destroyMethod = "shutdownNow")
    public ScheduledExecutorService agentApprovalScheduler()
    {
        return Executors.newSingleThreadScheduledExecutor(Thread.ofVirtual().name("bytequay-agent-approval").factory());
    }

    @Bean
    public AgentEventService agentEventService(TaskLogStore logStore, AgentEventOutboxStore outboxStore, AgentTaskStore taskStore, Clock agentClock)
    {
        return new DefaultAgentEventService(logStore, outboxStore, taskStore, agentClock);
    }

    @Bean
    public AgentMetricsService agentMetricsService(AgentTaskStore taskStore, AgentTurnStore turnStore, TaskLogStore logStore, Clock agentClock)
    {
        return new DefaultAgentMetricsService(taskStore, turnStore, logStore, agentClock);
    }

    @Bean
    public AgentApprovalService agentApprovalService(
            AgentApprovalStore approvalStore,
            AgentTurnStore turnStore,
            AgentUnitOfWork unitOfWork,
            AgentEventOutboxStore outboxStore,
            AgentEventService eventService,
            ScheduledExecutorService agentApprovalScheduler,
            Clock agentClock,
            AgentRuntimeRegistry runtimeRegistry,
            AgentApprovalPolicy approvalPolicy,
            ObjectProvider<AssistantDecisions> decisions)
    {
        // The Assistant reads each waiting card for the user; it is found when a card waits, after the approval service exists.
        return new DefaultAgentApprovalService(approvalStore, turnStore, unitOfWork, outboxStore, eventService,
                agentApprovalScheduler, agentClock, runtimeRegistry, approvalPolicy, request -> decisions.getObject().waiting(request));
    }

    @Bean
    public AgentTaskService agentTaskService(
            AgentTaskStore taskStore,
            WorktreeService worktreeService,
            AgentResourceService resourceService,
            LaneAgents laneAgents,
            Clock agentClock)
    {
        return new DefaultAgentTaskService(taskStore, worktreeService, resourceService, laneAgents, agentClock);
    }

    @Bean
    public AgentTurnService agentTurnService(
            AgentTaskStore taskStore,
            AgentTurnStore turnStore,
            QueuedInputStore queueStore,
            SteerDeliveryStore steerStore,
            AgentUnitOfWork unitOfWork,
            AgentEventOutboxStore outboxStore,
            TaskLogStore logStore,
            AgentResourceService resourceService,
            LaneAgents laneAgents,
            AgentEventService eventService,
            AgentMetricsService metricsService,
            AgentApprovalService approvalService,
            AgentRuntimeRegistry runtimeRegistry,
            CodeQueryService codeQueries,
            AgentSkillService skills,
            RepositoryGuidelineReader guidelineReader,
            RelatedWorkspaceContext relatedContext,
            ComposerItems composerItems,
            MemoryDelivery memoryDelivery,
            RecipeChecks recipeChecks,
            TurnSnapshots turnSnapshots,
            Clock agentClock,
            AgentProperties properties,
            AgentReviewStore reviews,
            PullRequestTaskStore pullRequestTasks,
            ObjectProvider<DevelopmentFollowupCoordinator> development,
            ObjectProvider<AssistantDecisions> decisions,
            ObjectProvider<DevelopmentBranchService> branches,
            ObjectProvider<CiAutofixService> ci,
            DevelopmentCiOwnership ciOwnership,
            BridgeResolver<ReviewBridge> reviewBridges,
            BridgeResolver<IssueContextBridge> issueContexts,
            BridgeResolver<PullRequestContextBridge> pullRequestContexts,
            BridgeResolver<PullRequestLookupBridge> pullRequestLookups,
            BridgeResolver<WorkItemBridge> workItems,
            BridgeResolver<GoogleWorkspaceBridge> googleWorkspace,
            TaskMcpTools mcpTools,
            BridgeResolver<PullRequestCiBridge> pullRequestChecks,
            ObjectProvider<CiMemoryService> ciMemory,
            BridgeResolver<LocalReviewBridge> localReviews,
            BridgeResolver<MemoryBridge> memories,
            BridgeResolver<RelatedWorkspaceBridge> relatedWork,
            BridgeResolver<TaskPullRequestReplacementBridge> pullRequestReplacements,
            BridgeResolver<TaskPublicationBridge> taskPublications,
            BridgeResolver<TaskPullRequestEditBridge> pullRequestEdits,
            BridgeResolver<DevelopmentResultBridge> developmentResults,
            @Qualifier(IO_EXECUTOR) Executor ioExecutor)
    {
        return new DefaultAgentTurnService(
                taskStore,
                turnStore,
                queueStore,
                steerStore,
                unitOfWork,
                outboxStore,
                logStore,
                resourceService,
                laneAgents,
                eventService,
                metricsService,
                approvalService,
                runtimeRegistry,
                codeQueries,
                task -> skills.instructions(task) + relatedContext.instructions(task)
                        + pullRequestTasks.findByTaskId(task.id().toString()).map(PullRequestTaskService::instructions).orElse(""),
                TaskToolCatalog.builder()
                        .reviews(reviewBridges)
                        .issueContexts(issueContexts)
                        .pullRequestContexts(pullRequestContexts)
                        .pullRequestLookups(pullRequestLookups)
                        .workItems(workItems)
                        .googleWorkspace(googleWorkspace)
                        .mcpTools(mcpTools::forTask)
                        .pullRequestChecks(pullRequestChecks)
                        .ciMemory((taskId, query) -> ciMemory.getObject().read(TaskId.valueOf(taskId), query))
                        .localReviews(localReviews)
                        .memories(memories)
                        .relatedWork(relatedWork)
                        .pullRequestReplacements(pullRequestReplacements)
                        .taskPublications(taskPublications)
                        .pullRequestEdits(pullRequestEdits)
                        .developments(developmentResults)
                        .draftPullRequests((taskId, title, body) -> development.getObject().publishDraftPullRequest(taskId, title, body))
                        .build(),
                new ReviewTurnInputResolver()
                {
                    @Override
                    public String prepare(AgentTask task, AgentTurn turn, String message)
                    {
                        String expanded = composerItems.describe(TaskCommand.expand(message));
                        String input = task.sessionReference().isEmpty()
                                ? pullRequestTasks.findByTaskId(task.id().toString()).map(assignment -> PullRequestTaskService.appendContext(assignment, expanded)).orElse(expanded)
                                : expanded;
                        // A CI repair's brief goes with each turn, not the instructions, so it can grow only by what is new.
                        return ciOwnership.brief(task, turn) + relatedContext.append(task, turn, input);
                    }

                    @Override
                    public Reference reference(AgentTask task, AgentTurn turn)
                    {
                        // Every turn passes here before its provider starts, so its files are frozen before any edit.
                        turnSnapshots.started(task, turn);
                        return guidelineReader.read(task)
                                .plus(turn.developmentOrigin().isPresent() ? Reference.NONE : memoryDelivery.reference(task, turn));
                    }

                    @Override
                    public void delivered(AgentTask task, AgentTurn turn)
                    {
                        memoryDelivery.delivered(turn);
                    }

                    @Override
                    public void finished(AgentTask task, AgentTurn turn)
                    {
                        recipeChecks.finished(task, turn);
                        turnSnapshots.finished(task, turn);
                    }
                },
                agentClock,
                properties.maximumTurnRuntime(),
                // A queued turn starts from whatever thread ended the last one, which may be the
                // provider's own reader; it must not block that thread on a provider call.
                ioExecutor,
                task -> reviews.findReviewByTask(task.id().toString()).isEmpty(),
                (task, turn) -> development.getObject().accepted(task, turn),
                outcome -> {
                    // First, so a question the Assistant reads raises no alert in the meantime; it only queues its read.
                    decisions.getObject().finished(outcome);
                    development.getObject().completed(outcome);
                },
                taskId -> ci.getObject().stopWriters(taskId),
                task -> branches.getObject().recover(task),
                System.getenv());
    }

    @Bean
    public DevelopmentFollowupCoordinator developmentFollowupCoordinator(AgentTurnService turns, AgentTurnStore turnStore,
            DevelopmentGitInspector git,
            CiAutofixService ci, WorkspaceHostingService hosting, HostingIntegrations integrations, Clock agentClock, DevelopmentBranchService branches,
            @Qualifier(IO_EXECUTOR) Executor ioExecutor, ReviewFixService reviewFixes, HostingConnectionService connections, PullRequestReplacementStore replacements,
            JiraService jira, TextOnlyHelper helper)
    {
        return new DevelopmentFollowupCoordinator(turns, turnStore, git, ioExecutor, ci, hosting, integrations, agentClock, branches, reviewFixes, connections, replacements, jira,
                helper);
    }

    @Bean
    public DevelopmentGitInspector developmentGitInspector(WorktreeService worktrees, WorkspaceStore workspaces, GitCommandRunner git,
            CredentialService credentials, HostingIntegrations integrations, WorkspaceHostingService hosting,
            PullRequestTaskStore assignments, PullRequestService cachedPullRequests)
    {
        return new DevelopmentGitInspector(worktrees, workspaces, git, credentials, integrations, hosting, assignments, cachedPullRequests);
    }

    @Bean
    public AgentCompletionService agentCompletionService(
            AgentTaskStore taskStore,
            AgentTurnStore turnStore,
            QueuedInputStore queueStore,
            AgentUnitOfWork unitOfWork,
            AgentEventOutboxStore outboxStore,
            AgentEventService eventService,
            TaskLogStore logStore,
            WorktreeService worktreeService,
            AgentResourceService resourceService,
            AgentRuntimeRegistry runtimeRegistry,
            AgentMetricsService metricsService,
            AppSettingsService appSettings,
            ObjectProvider<DevelopmentBranchService> branches,
            ObjectProvider<AgentStartupRecovery> recovery,
            ObjectProvider<CiAutofixService> ci,
            Clock agentClock)
    {
        return new DefaultAgentCompletionService(
                taskStore,
                turnStore,
                queueStore,
                unitOfWork,
                outboxStore,
                eventService,
                logStore,
                worktreeService,
                resourceService,
                runtimeRegistry,
                metricsService,
                appSettings::taskRuntimeRetention,
                agentClock,
                task -> {
                    // Marking a blocked task failed keeps its checkout and must remain possible before its old process stops.
                    if (task.state().terminal()) {
                        recovery.getObject().requireRecoveredRuntimeStopped(task.id());
                    }
                    return branches.getObject().recover(task);
                },
                taskId -> ci.ifAvailable(service -> service.closeDevelopment(taskId)));
    }

    @Bean
    public AgentMaintenance agentMaintenance(
            AgentTaskStore taskStore,
            AgentTurnStore turnStore,
            QueuedInputStore queueStore,
            SteerDeliveryStore steerStore,
            AgentUnitOfWork unitOfWork,
            AgentEventOutboxStore outboxStore,
            AgentApprovalService approvalService,
            AgentMetricsService metricsService,
            AgentCompletionService completionService,
            AgentRuntimeRegistry runtimeRegistry,
            Clock agentClock)
    {
        return new AgentMaintenance(
                taskStore,
                turnStore,
                queueStore,
                steerStore,
                unitOfWork,
                outboxStore,
                approvalService,
                metricsService,
                completionService,
                runtimeRegistry,
                agentClock);
    }
}
