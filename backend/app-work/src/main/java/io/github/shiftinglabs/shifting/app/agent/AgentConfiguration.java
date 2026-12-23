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

import io.github.shiftinglabs.shifting.agent.core.AgentApprovalPolicy;
import io.github.shiftinglabs.shifting.agent.core.AgentApprovalService;
import io.github.shiftinglabs.shifting.agent.core.AgentCompletionService;
import io.github.shiftinglabs.shifting.agent.core.AgentEventListener;
import io.github.shiftinglabs.shifting.agent.core.AgentEventService;
import io.github.shiftinglabs.shifting.agent.core.AgentEventSource;
import io.github.shiftinglabs.shifting.agent.core.AgentMetricsService;
import io.github.shiftinglabs.shifting.agent.core.AgentResourceService;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskService;
import io.github.shiftinglabs.shifting.agent.core.AgentTurn;
import io.github.shiftinglabs.shifting.agent.core.AgentTurnService;
import io.github.shiftinglabs.shifting.agent.core.CodeQueryService;
import io.github.shiftinglabs.shifting.agent.core.ReviewTurnInputResolver;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TaskToolCatalog;
import io.github.shiftinglabs.shifting.agent.core.WorktreeService;
import io.github.shiftinglabs.shifting.agent.core.impl.AgentMaintenance;
import io.github.shiftinglabs.shifting.agent.core.impl.AgentRuntimeRegistry;
import io.github.shiftinglabs.shifting.agent.core.impl.DefaultAgentApprovalService;
import io.github.shiftinglabs.shifting.agent.core.impl.DefaultAgentCompletionService;
import io.github.shiftinglabs.shifting.agent.core.impl.DefaultAgentEventService;
import io.github.shiftinglabs.shifting.agent.core.impl.DefaultAgentMetricsService;
import io.github.shiftinglabs.shifting.agent.core.impl.DefaultAgentTaskService;
import io.github.shiftinglabs.shifting.agent.core.impl.DefaultAgentTurnService;
import io.github.shiftinglabs.shifting.agent.core.impl.FileAgentResourceService;
import io.github.shiftinglabs.shifting.agent.core.impl.FileTaskLogStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentApprovalStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentEventOutboxStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTurnStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentUnitOfWork;
import io.github.shiftinglabs.shifting.agent.core.store.QueuedInputStore;
import io.github.shiftinglabs.shifting.agent.core.store.SteerDeliveryStore;
import io.github.shiftinglabs.shifting.agent.core.store.TaskLogStore;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.BridgeResolver;
import io.github.shiftinglabs.shifting.agent.spi.DevelopmentResultBridge;
import io.github.shiftinglabs.shifting.agent.spi.IssueContextBridge;
import io.github.shiftinglabs.shifting.agent.spi.LocalReviewBridge;
import io.github.shiftinglabs.shifting.agent.spi.MemoryBridge;
import io.github.shiftinglabs.shifting.agent.spi.PullRequestCiBridge;
import io.github.shiftinglabs.shifting.agent.spi.PullRequestContextBridge;
import io.github.shiftinglabs.shifting.agent.spi.PullRequestLookupBridge;
import io.github.shiftinglabs.shifting.agent.spi.RelatedWorkspaceBridge;
import io.github.shiftinglabs.shifting.agent.spi.ReviewBridge;
import io.github.shiftinglabs.shifting.agent.spi.TaskJiraBridge;
import io.github.shiftinglabs.shifting.agent.spi.TaskMailBridge;
import io.github.shiftinglabs.shifting.agent.spi.TaskPublicationBridge;
import io.github.shiftinglabs.shifting.agent.spi.TaskPullRequestEditBridge;
import io.github.shiftinglabs.shifting.agent.spi.TaskPullRequestReplacementBridge;
import io.github.shiftinglabs.shifting.agent.spi.WorkItemBridge;
import io.github.shiftinglabs.shifting.app.agent.runtime.AgentProperties;
import io.github.shiftinglabs.shifting.app.agent.runtime.AgentStartupRecovery;
import io.github.shiftinglabs.shifting.app.agent.runtime.CliLane;
import io.github.shiftinglabs.shifting.app.agent.runtime.LaneAgents;
import io.github.shiftinglabs.shifting.app.assistant.AssistantDecisions;
import io.github.shiftinglabs.shifting.app.ci.CiAutofixService;
import io.github.shiftinglabs.shifting.app.ci.CiMemoryService;
import io.github.shiftinglabs.shifting.app.ci.DevelopmentCiOwnership;
import io.github.shiftinglabs.shifting.app.composer.ComposerItems;
import io.github.shiftinglabs.shifting.app.context.RepositoryGuidelineReader;
import io.github.shiftinglabs.shifting.app.mcp.McpServerRegistry;
import io.github.shiftinglabs.shifting.app.memory.MemoryDelivery;
import io.github.shiftinglabs.shifting.app.memory.RecipeChecks;
import io.github.shiftinglabs.shifting.app.process.LaunchIntentRecorder;
import io.github.shiftinglabs.shifting.app.process.ProcessSupervisor;
import io.github.shiftinglabs.shifting.app.process.impl.DefaultProcessSupervisor;
import io.github.shiftinglabs.shifting.app.service.settings.AgentSkillService;
import io.github.shiftinglabs.shifting.app.service.settings.AppSettingsService;
import io.github.shiftinglabs.shifting.core.ci.CiAutofixStore;
import io.github.shiftinglabs.shifting.core.domain.TaskPullRequestLink;
import io.github.shiftinglabs.shifting.core.review.AgentReview;
import io.github.shiftinglabs.shifting.core.review.AgentReviewStore;
import io.github.shiftinglabs.shifting.core.review.ReviewRun;
import io.github.shiftinglabs.shifting.core.store.PullRequestStore;
import io.github.shiftinglabs.shifting.core.store.PullRequestTaskStore;
import io.github.shiftinglabs.shifting.core.store.TaskPullRequestLinkStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.nio.file.Path;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static io.github.shiftinglabs.shifting.app.config.AsyncConfig.IO_EXECUTOR;
import static java.util.stream.Collectors.joining;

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
    @ConditionalOnProperty(name = "shifting.agent.codex-enabled", havingValue = "true")
    public CliLane codexLane(AgentProperties properties)
    {
        return new CliLane(AgentLaneId.CODEX_CLI, "Codex", _ -> LaneAgents.codex(properties, properties.codexHome()).build());
    }

    @Bean
    @ConditionalOnProperty(name = "shifting.agent.claude-enabled", havingValue = "true")
    public CliLane claudeLane(AgentProperties properties)
    {
        return new CliLane(AgentLaneId.CLAUDE_CLI, "Claude Code", setup -> LaneAgents.claude(properties, properties.claudeHome(), setup).build());
    }

    @Bean
    @ConditionalOnProperty(name = "shifting.agent.antigravity-enabled", havingValue = "true")
    public CliLane antigravityLane(AgentProperties properties, @Value("${shifting.agent.antigravity-executable:}") String executable)
    {
        return new CliLane(AgentLaneId.ANTIGRAVITY_CLI, "Antigravity", _ -> LaneAgents.antigravity(properties, executable).build());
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
            @Value("${shifting.agent.codex-process-reuse:true}") boolean processReuse)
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
        return Executors.newSingleThreadScheduledExecutor(Thread.ofVirtual().name("shifting-agent-approval").factory());
    }

    @Bean
    public AgentEventService agentEventService(TaskLogStore logStore, AgentEventOutboxStore outboxStore, AgentTaskStore taskStore, Clock agentClock,
            ObjectProvider<AgentEventListener> listeners)
    {
        List<AgentEventListener> heard = listeners.orderedStream().collect(toImmutableList());
        return new DefaultAgentEventService(logStore, outboxStore, taskStore, agentClock, taskId -> heard.forEach(listener -> listener.appended(taskId)));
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
            TaskPullRequestLinkStore pullRequestLinks,
            ObjectProvider<DevelopmentFollowupCoordinator> development,
            ObjectProvider<AssistantDecisions> decisions,
            ObjectProvider<DevelopmentBranchService> branches,
            ObjectProvider<CiAutofixService> ciAutofix,
            DevelopmentCiOwnership ciOwnership,
            BridgeResolver<ReviewBridge> reviewBridges,
            BridgeResolver<IssueContextBridge> issueContexts,
            BridgeResolver<PullRequestContextBridge> pullRequestContexts,
            BridgeResolver<PullRequestLookupBridge> pullRequestLookups,
            BridgeResolver<WorkItemBridge> workItems,
            McpServerRegistry mcpServers,
            BridgeResolver<PullRequestCiBridge> pullRequestChecks,
            ObjectProvider<CiMemoryService> ciMemory,
            BridgeResolver<LocalReviewBridge> localReviews,
            BridgeResolver<MemoryBridge> memories,
            BridgeResolver<RelatedWorkspaceBridge> relatedWork,
            BridgeResolver<TaskPullRequestReplacementBridge> pullRequestReplacements,
            BridgeResolver<TaskJiraBridge> taskJira,
            BridgeResolver<TaskMailBridge> taskMail,
            BridgeResolver<TaskPublicationBridge> taskPublications,
            BridgeResolver<TaskPullRequestEditBridge> pullRequestEdits,
            BridgeResolver<DevelopmentResultBridge> developmentResults,
            RepositorySignIn signIn,
            @Qualifier(IO_EXECUTOR) Executor ioExecutor,
            @Value("${shifting.credentials.key-file}") String credentialKey)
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
                        .mcpServers(task -> mcpServers.sessionServers(task.workspaceId().orElseThrow(), task.defaults().mcpServerIds()))
                        .pullRequestChecks(pullRequestChecks)
                        .ciMemory((taskId, query) -> ciMemory.getObject().read(TaskId.valueOf(taskId), query))
                        .localReviews(localReviews)
                        .memories(memories)
                        .relatedWork(relatedWork)
                        .pullRequestReplacements(pullRequestReplacements)
                        .taskJira(taskJira)
                        .taskMail(taskMail)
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
                        // A linked ticket read from Jira shows as a step of this turn while the turn waits for it.
                        String expanded = composerItems.describe(TaskCommand.expand(message), (item, step) -> eventService.stream(task.id(), turn.id(),
                                new AgentEventSource(Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.of(item), Optional.empty()), step));
                        String input = task.sessionReference().isEmpty()
                                ? pullRequestTasks.findByTaskId(task.id().toString()).map(assignment -> PullRequestTaskService.appendContext(assignment, expanded)).orElse(expanded)
                                : expanded;
                        // A CI repair's brief goes with each turn, not the instructions, so it can grow only by what is new.
                        return ciOwnership.brief(task, turn) + relatedContext.append(task, turn, input) + linkedPullRequests(pullRequestLinks, task, turn);
                    }

                    @Override
                    public Reference reference(AgentTask task, AgentTurn turn)
                    {
                        // A repository whose builds need a recent browser sign-in gets it before anything else, shown as this turn's first step.
                        AgentEventSource signInStep = new AgentEventSource(Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(),
                                Optional.of("repository-sign-in"), Optional.empty());
                        signIn.beforeTurn(task, () -> turnStore.require(turn.id()).cancellationRequestedAt().isPresent(),
                                step -> eventService.stream(task.id(), turn.id(), signInStep, step));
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
                taskId -> ciAutofix.getObject().stopWriters(taskId),
                task -> branches.getObject().recover(task),
                System.getenv(),
                Path.of(credentialKey));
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
            ObjectProvider<CiAutofixService> ciAutofix,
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
                taskId -> ciAutofix.ifAvailable(service -> service.closeDevelopment(taskId)));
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

    /** The pull requests the user linked to a task by hand, named on each of their turns so "drive the linked PRs" has something to act on. */
    private static String linkedPullRequests(TaskPullRequestLinkStore links, AgentTask task, AgentTurn turn)
    {
        if (turn.developmentOrigin().isPresent()) {
            return "";
        }
        List<TaskPullRequestLink> linked = links.list(task.id().toString());
        return linked.isEmpty() ? "" : "\n\nPull requests the user linked to this task in Shifting: "
                + linked.stream().map(link -> link.repo() + "#" + link.number()).collect(joining(", ")) + ".";
    }
}
