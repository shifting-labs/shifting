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
import com.google.common.collect.Lists;
import io.github.shiftinglabs.shifting.agent.core.AgentApprovalService;
import io.github.shiftinglabs.shifting.agent.core.AgentAttachmentReference;
import io.github.shiftinglabs.shifting.agent.core.AgentCompletionService;
import io.github.shiftinglabs.shifting.agent.core.AgentConflictException;
import io.github.shiftinglabs.shifting.agent.core.AgentEventService;
import io.github.shiftinglabs.shifting.agent.core.AgentInputDelivery;
import io.github.shiftinglabs.shifting.agent.core.AgentMetrics;
import io.github.shiftinglabs.shifting.agent.core.AgentMetricsService;
import io.github.shiftinglabs.shifting.agent.core.AgentResourceService;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskDefaults;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskNotFoundException;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskService;
import io.github.shiftinglabs.shifting.agent.core.AgentTurn;
import io.github.shiftinglabs.shifting.agent.core.AgentTurnService;
import io.github.shiftinglabs.shifting.agent.core.ArchiveAgentTaskCommand;
import io.github.shiftinglabs.shifting.agent.core.CompleteAgentTaskCommand;
import io.github.shiftinglabs.shifting.agent.core.DevelopmentAutomation;
import io.github.shiftinglabs.shifting.agent.core.QueueAgentInputCommand;
import io.github.shiftinglabs.shifting.agent.core.QueuedAgentInput;
import io.github.shiftinglabs.shifting.agent.core.QueuedInputId;
import io.github.shiftinglabs.shifting.agent.core.RenameAgentTaskCommand;
import io.github.shiftinglabs.shifting.agent.core.SentWords;
import io.github.shiftinglabs.shifting.agent.core.StartAgentTurnCommand;
import io.github.shiftinglabs.shifting.agent.core.SteerAgentTurnCommand;
import io.github.shiftinglabs.shifting.agent.core.StoreAgentAttachmentCommand;
import io.github.shiftinglabs.shifting.agent.core.StoredAgentAttachment;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TaskWorktree;
import io.github.shiftinglabs.shifting.agent.core.TurnId;
import io.github.shiftinglabs.shifting.agent.core.UpdateAgentTaskDefaultsCommand;
import io.github.shiftinglabs.shifting.agent.core.WorktreeMutationClaim;
import io.github.shiftinglabs.shifting.agent.spi.AgentAttachment;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.AgentPermissionPolicy;
import io.github.shiftinglabs.shifting.agent.spi.AgentProviderStatus;
import io.github.shiftinglabs.shifting.app.agenda.ItemTaskStarter;
import io.github.shiftinglabs.shifting.app.agent.AgentTaskStartStoppedException;
import io.github.shiftinglabs.shifting.app.agent.AgentTaskStartupProgress;
import io.github.shiftinglabs.shifting.app.agent.InteractiveAgentTaskStarter;
import io.github.shiftinglabs.shifting.app.agent.InteractiveTaskNaming;
import io.github.shiftinglabs.shifting.app.agent.InteractiveTaskStart;
import io.github.shiftinglabs.shifting.app.agent.IssueDevelopmentService;
import io.github.shiftinglabs.shifting.app.agent.JiraSourceInput;
import io.github.shiftinglabs.shifting.app.agent.SavedTaskFile;
import io.github.shiftinglabs.shifting.app.agent.TaskFile;
import io.github.shiftinglabs.shifting.app.agent.TaskFiles;
import io.github.shiftinglabs.shifting.app.agent.runtime.AgentStartupRecovery;
import io.github.shiftinglabs.shifting.app.agent.runtime.LaneAgents;
import io.github.shiftinglabs.shifting.app.ci.CiAutofixService;
import io.github.shiftinglabs.shifting.app.context.ContextBuildService;
import io.github.shiftinglabs.shifting.app.discussion.HeldReply;
import io.github.shiftinglabs.shifting.app.discussion.ReviewFixService;
import io.github.shiftinglabs.shifting.app.mcp.McpServerRegistry;
import io.github.shiftinglabs.shifting.app.merge.AutoMergeService;
import io.github.shiftinglabs.shifting.app.review.ReviewRound;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestService;
import io.github.shiftinglabs.shifting.app.service.recent.RecentTouchRecorder;
import io.github.shiftinglabs.shifting.app.service.settings.AppSettingsService;
import io.github.shiftinglabs.shifting.app.service.settings.ModelCatalogs;
import io.github.shiftinglabs.shifting.app.service.settings.ModelSettingsService;
import io.github.shiftinglabs.shifting.app.web.DevelopmentAutomationDto;
import io.github.shiftinglabs.shifting.app.web.ci.CiAutofixHttpModels;
import io.github.shiftinglabs.shifting.app.workspace.ManagedWorktreeService;
import io.github.shiftinglabs.shifting.app.workspace.TaskPullRequestOwnership;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceOperationLocks;
import io.github.shiftinglabs.shifting.app.workspace.WorktreeChanges;
import io.github.shiftinglabs.shifting.core.ci.CiAutofixRun;
import io.github.shiftinglabs.shifting.core.ci.CiAutofixRunId;
import io.github.shiftinglabs.shifting.core.ci.CiAutofixStore;
import io.github.shiftinglabs.shifting.core.domain.AssistantAsk;
import io.github.shiftinglabs.shifting.core.domain.AssistantItem;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.domain.RepoRef;
import io.github.shiftinglabs.shifting.core.store.AssistantStore;
import io.github.shiftinglabs.shifting.core.store.PullRequestTaskStore;
import io.github.shiftinglabs.shifting.core.store.TaskListDetailsStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.nio.file.Files;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.UUID;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableMap.toImmutableMap;
import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static com.google.common.util.concurrent.Uninterruptibles.sleepUninterruptibly;
import static io.github.shiftinglabs.shifting.app.utils.ContextText.ellipsize;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkText;
import static java.util.Comparator.comparing;
import static java.util.Objects.requireNonNull;

@RestController
@RequestMapping("/agent")
public class AgentController
{
    public static final String SESSION_HEADER = "X-Shifting-Session";

    private static final Logger log = LoggerFactory.getLogger(AgentController.class);
    private static final Logger sendTiming = LoggerFactory.getLogger("io.github.shiftinglabs.shifting.agent.SendTiming");

    private final AgentTaskService taskService;
    private final ContextBuildService contextBuilds;
    private final ItemTaskStarter itemStarter;
    private final InteractiveAgentTaskStarter taskStarter;
    private final AgentStartupRecovery startupRecovery;
    private final AgentTurnService turnService;
    private final AgentEventService eventService;
    private final AgentApprovalService approvalService;
    private final AgentCompletionService completionService;
    private final AgentMetricsService metricsService;
    private final LaneAgents lanes;
    private final ModelSettingsService modelSettings;
    private final ModelCatalogs catalogs;
    private final McpServerRegistry mcpServers;
    private final AppSettingsService appSettings;
    private final AgentResourceService resourceService;
    private final RecentTouchRecorder recent;
    private final PullRequestTaskStore pullRequestTasks;
    private final ManagedWorktreeService worktrees;
    private final PullRequestService pullRequestCatalog;
    private final CiAutofixStore ciRuns;
    private final CiAutofixService ciAutofix;
    private final AgentTaskStartupProgress startupProgress;
    private final AgentStreamRegistry streams;
    private final IssueDevelopmentService issueDevelopment;
    private final TaskPullRequestOwnership ownership;
    private final ReviewFixService reviewFixes;
    private final AutoMergeService autoMerges;
    private final ReviewRound reviewRound;
    private final InteractiveTaskNaming naming;
    private final TaskListDetailsStore taskListDetails;
    private final AssistantStore assistant;

    public AgentController(
            AgentTaskService taskService,
            ContextBuildService contextBuilds,
            ItemTaskStarter itemStarter,
            InteractiveAgentTaskStarter taskStarter,
            AgentStartupRecovery startupRecovery,
            AgentTurnService turnService,
            AgentEventService eventService,
            AgentApprovalService approvalService,
            AgentCompletionService completionService,
            AgentMetricsService metricsService,
            LaneAgents lanes,
            ModelSettingsService modelSettings,
            ModelCatalogs catalogs,
            McpServerRegistry mcpServers,
            AgentResourceService resourceService,
            RecentTouchRecorder recent,
            PullRequestTaskStore pullRequestTasks,
            ManagedWorktreeService worktrees,
            PullRequestService pullRequestCatalog,
            AppSettingsService appSettings,
            CiAutofixStore ciRuns,
            CiAutofixService ciAutofix,
            AgentTaskStartupProgress startupProgress,
            AgentStreamRegistry streams,
            IssueDevelopmentService issueDevelopment,
            TaskPullRequestOwnership ownership,
            ReviewFixService reviewFixes,
            AutoMergeService autoMerges,
            InteractiveTaskNaming naming,
            TaskListDetailsStore taskListDetails,
            ReviewRound reviewRound,
            AssistantStore assistant)
    {
        this.taskService = requireNonNull(taskService, "taskService is null");
        this.contextBuilds = requireNonNull(contextBuilds, "contextBuilds is null");
        this.itemStarter = requireNonNull(itemStarter, "itemStarter is null");
        this.taskStarter = requireNonNull(taskStarter, "taskStarter is null");
        this.startupRecovery = requireNonNull(startupRecovery, "startupRecovery is null");
        this.turnService = requireNonNull(turnService, "turnService is null");
        this.eventService = requireNonNull(eventService, "eventService is null");
        this.approvalService = requireNonNull(approvalService, "approvalService is null");
        this.completionService = requireNonNull(completionService, "completionService is null");
        this.metricsService = requireNonNull(metricsService, "metricsService is null");
        this.lanes = requireNonNull(lanes, "lanes is null");
        this.mcpServers = requireNonNull(mcpServers, "mcpServers is null");
        this.modelSettings = requireNonNull(modelSettings, "modelSettings is null");
        this.catalogs = requireNonNull(catalogs, "catalogs is null");
        this.resourceService = requireNonNull(resourceService, "resourceService is null");
        this.recent = requireNonNull(recent, "recent is null");
        this.pullRequestTasks = requireNonNull(pullRequestTasks, "pullRequestTasks is null");
        this.worktrees = requireNonNull(worktrees, "worktrees is null");
        this.pullRequestCatalog = requireNonNull(pullRequestCatalog, "pullRequestCatalog is null");
        this.appSettings = requireNonNull(appSettings, "appSettings is null");
        this.ciRuns = requireNonNull(ciRuns, "ciRuns is null");
        this.ciAutofix = requireNonNull(ciAutofix, "ciAutofix is null");
        this.startupProgress = requireNonNull(startupProgress, "startupProgress is null");
        this.streams = requireNonNull(streams, "streams is null");
        this.issueDevelopment = requireNonNull(issueDevelopment, "issueDevelopment is null");
        this.ownership = requireNonNull(ownership, "ownership is null");
        this.reviewFixes = requireNonNull(reviewFixes, "reviewFixes is null");
        this.autoMerges = requireNonNull(autoMerges, "autoMerges is null");
        this.naming = requireNonNull(naming, "naming is null");
        this.taskListDetails = requireNonNull(taskListDetails, "taskListDetails is null");
        this.reviewRound = requireNonNull(reviewRound, "reviewRound is null");
        this.assistant = requireNonNull(assistant, "assistant is null");
    }

    /**
     * Task totals fold at turn end, so only a task whose worktree is claimed can have a turn
     * mid-flight and a row that lags it; the response sums the turns for that one.
     */
    private InteractiveAgentHttpContract.TaskResponse taskResponse(AgentTask task)
    {
        AgentMetrics metrics = task.worktreeMutationClaim().isPresent() ? metricsService.taskTotals(task.id()) : task.metrics();
        String taskId = task.id().toString();
        Optional<CiAutofixRun> latestCi = ciRuns.listByParentTaskId(taskId).stream().max(comparing(CiAutofixRun::createdAt));
        Optional<PullRequest> linked = ownership.linkedPullRequest(task);
        return taskResponse(task, metrics, latestCi.map(run -> developmentCi(run, ciAutofix.pullRequestUrl(run))), linked,
                reviewFixes.summary(taskId), autoMerges.summary(taskId, linked),
                reviewRound.summary(task),
                issueDevelopment.source(taskId).map(source ->
                        new InteractiveAgentHttpContract.IssueSourceResponse(source.issue(), source.initialTurnId(), source.instructions())),
                issueDevelopment.jiraSource(taskId).map(source ->
                        new InteractiveAgentHttpContract.JiraSourceResponse(source.issue(), source.initialTurnId(), source.instructions())));
    }

    private static InteractiveAgentHttpContract.TaskResponse taskResponse(AgentTask task, AgentMetrics metrics, Optional<CiAutofixHttpModels.DevelopmentResponse> developmentCi,
            Optional<PullRequest> linked,
            Optional<ReviewFixService.ReviewFixSummary> fixes, Optional<AutoMergeService.AutoMergeSummary> merge, Optional<ReviewRound.RoundSummary> round,
            Optional<InteractiveAgentHttpContract.IssueSourceResponse> issue, Optional<InteractiveAgentHttpContract.JiraSourceResponse> jira)
    {
        return InteractiveAgentHttpContract.task(task, metrics, developmentCi,
                linked.map(pr -> new InteractiveAgentHttpContract.TaskPullRequestResponse(pr.repo(), pr.number(), pr.title(), pr.state(), pr.draft())),
                fixes, merge, round, issue, jira);
    }

    private CiAutofixHttpModels.DevelopmentResponse developmentCi(CiAutofixRun run, String url)
    {
        return CiAutofixHttpModels.development(run, url, ciAutofix.canMessage(run));
    }

    @PostMapping(value = "/tasks", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<InteractiveAgentHttpContract.TaskResponse> createTask(@RequestBody InteractiveAgentHttpContract.CreateTaskRequest request)
    {
        return createTask(request, ImmutableList.of());
    }

    @PostMapping(value = "/tasks", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<InteractiveAgentHttpContract.TaskResponse> createTaskWithFiles(
            @RequestPart("request") InteractiveAgentHttpContract.CreateTaskRequest request,
            @RequestPart(value = "images", required = false) List<MultipartFile> images,
            @RequestPart(value = "pages", required = false) List<MultipartFile> pages)
            throws IOException
    {
        List<MultipartFile> pictures = Optional.ofNullable(images).orElse(ImmutableList.of());
        List<MultipartFile> others = Optional.ofNullable(pages).orElse(ImmutableList.of());
        checkArgument(!pictures.isEmpty() || !others.isEmpty(), "Attach an image or a file");
        checkArgument(pictures.size() <= 8, "Attach up to 8 images");
        checkArgument(others.size() <= 8, "Attach up to 8 files");
        ImmutableList.Builder<StoreAgentAttachmentCommand> attachments = ImmutableList.builder();
        for (MultipartFile image : pictures) {
            checkArgument(image.getSize() <= 10L * 1024 * 1024, "Image must be under 10 MiB");
            attachments.add(new StoreAgentAttachmentCommand(
                    TaskId.valueOf(request.taskId()),
                    Optional.ofNullable(image.getOriginalFilename()).filter(name -> !name.isBlank()).orElse("image"),
                    Optional.ofNullable(image.getContentType()).orElse("application/octet-stream"),
                    image.getBytes()));
        }
        ImmutableList.Builder<TaskFile> files = ImmutableList.builder();
        for (MultipartFile file : others) {
            files.add(new TaskFile(Optional.ofNullable(file.getOriginalFilename()).orElse(""), file.getBytes()));
        }
        return createTask(request, attachments.build(), files.build());
    }

    private ResponseEntity<InteractiveAgentHttpContract.TaskResponse> createTask(InteractiveAgentHttpContract.CreateTaskRequest request, List<StoreAgentAttachmentCommand> uploads)
    {
        return createTask(request, uploads, ImmutableList.of());
    }

    private ResponseEntity<InteractiveAgentHttpContract.TaskResponse> createTask(InteractiveAgentHttpContract.CreateTaskRequest request, List<StoreAgentAttachmentCommand> uploads,
            List<TaskFile> files)
    {
        TaskId taskId = TaskId.valueOf(request.taskId());
        sendTiming.debug("send-timing phase=task.request.begin epochMs={} taskId={} turnId=-", System.currentTimeMillis(), taskId);
        InteractiveTaskStart start = new InteractiveTaskStart(
                taskId,
                request.workspaceId(),
                taskMessage(request, assistant),
                new AgentLaneId(request.laneId()),
                new AgentTaskDefaults(
                        request.defaults().model(),
                        request.defaults().effort(),
                        AgentPermissionPolicy.valueOf(request.defaults().permissionPolicy()),
                        request.defaults().serviceTier(),
                        request.defaults().developmentAutomation().map(DevelopmentAutomationDto::toDomain).map(DevelopmentAutomation::chosen))
                        .withMcpServerIds(request.defaults().mcpServerIds().orElse(ImmutableList.of())),
                request.idempotencyKey(),
                request.developmentAutomation().map(DevelopmentAutomationDto::toDomain).map(DevelopmentAutomation::chosen),
                request.issueSource(),
                request.jiraSource(),
                request.workItemId(),
                uploads,
                files);
        AgentTask task;
        try {
            task = request.itemSettings().map(item -> itemStarter.startConfigured(start, item)).orElseGet(() -> taskStarter.start(start));
        }
        catch (AgentTaskStartStoppedException stopped) {
            deleteStopped(taskId);
            throw stopped;
        }
        InteractiveAgentHttpContract.TaskResponse response = taskResponse(task);
        sendTiming.debug("send-timing phase=task.request.end epochMs={} taskId={} turnId=-", System.currentTimeMillis(), taskId);
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    static String taskMessage(InteractiveAgentHttpContract.CreateTaskRequest request, AssistantStore assistant)
    {
        if (request.browserNotes().isEmpty()) {
            return request.message();
        }
        var notes = request.browserNotes().orElseThrow();
        JiraSourceInput source = request.jiraSource().orElseThrow();
        List<AssistantItem> items = assistant.items(notes.conversationId());
        AssistantItem question = items.stream()
                .filter(item -> item.kind() == AssistantItem.Kind.USER && item.id().equals(notes.questionId()) && item.conversationId().equals(notes.conversationId()))
                .findFirst().orElseThrow(() -> new IllegalArgumentException("The browser question is unavailable for this Jira ticket."));
        checkArgument(question.ask().flatMap(AssistantAsk::jira)
                .filter(ticket -> ticket.connectionId().equals(source.connectionId()) && ticket.cloudId().equals(source.cloudId()) && ticket.issueId().equals(source.issueId()))
                .isPresent(), "The browser question does not match this Jira ticket.");
        // Another question may have been queued before this reply arrived.
        AssistantItem reply = items.stream()
                .filter(item -> item.kind() == AssistantItem.Kind.REPLY && item.id().equals(notes.replyId()) && item.conversationId().equals(notes.conversationId()))
                .filter(item -> item.questionId().filter(question.id()::equals).isPresent())
                .findFirst().orElseThrow(() -> new IllegalArgumentException("The browser reply is unavailable for this question."));
        String context = "Earlier question in the browser\n" + ellipsize(question.text(), 1000) + "\n\nAssistant reply\n" + ellipsize(reply.text(), 3000);
        return SentWords.briefed(notes.conversationId(), context, request.message());
    }

    @GetMapping("/tasks/start-options")
    public ItemTaskStarter.Options startOptions(@RequestParam String ref)
    {
        return itemStarter.options(checkText(ref, "ref"));
    }

    /** Which creation step an in-flight create request is in; the task may not exist yet, so no workspace scope applies. */
    @GetMapping("/tasks/{taskId}/startup")
    public AgentHttpModels.StartupProgressResponse taskStartup(@PathVariable String taskId)
    {
        return new AgentHttpModels.StartupProgressResponse(startupProgress.current(TaskId.valueOf(taskId)).map(Enum::name));
    }

    /** Stops a task that is still starting. Nothing of it stays unless the agent already has its message; then that turn is stopped. */
    @PostMapping("/tasks/{taskId}/startup/stop")
    public AgentHttpModels.StartupStopResponse stopTaskStartup(@PathVariable String taskId, @RequestHeader("Idempotency-Key") String idempotencyKey)
    {
        TaskId id = TaskId.valueOf(taskId);
        boolean sent = taskStarter.stop(id, checkText(idempotencyKey, "Idempotency-Key"));
        // The stopped request removes what it saved. Until then, sending again for the same issue would open that task.
        for (int attempt = 0; !sent && attempt < 50 && taskService.find(id).isPresent(); attempt++) {
            sleepUninterruptibly(Duration.ofMillis(100));
        }
        return new AgentHttpModels.StartupStopResponse(sent);
    }

    /**
     * Removes what a stopped start had saved. Development automation settles the cancelled turn on its own thread, which can move the
     * task between two steps of the removal, so a refused removal is tried again. The user is back at the composer by now: a task that
     * still cannot be removed stays in the list.
     */
    private void deleteStopped(TaskId taskId)
    {
        for (int attempt = 1; ; attempt++) {
            try {
                taskService.find(taskId).ifPresent(this::delete);
                return;
            }
            catch (RuntimeException failure) {
                if (attempt == 20 || !(failure instanceof AgentConflictException)) {
                    log.warn("Could not remove task {} after its start was stopped", taskId, failure);
                    return;
                }
            }
            sleepUninterruptibly(Duration.ofMillis(100));
        }
    }

    @GetMapping("/tasks/{taskId}")
    public InteractiveAgentHttpContract.TaskResponse getTask(@PathVariable String taskId, @RequestParam String workspaceId)
    {
        return taskResponse(taskService.getInteractive(workspaceId, TaskId.valueOf(taskId)));
    }

    @PutMapping("/tasks/{taskId}/defaults")
    public InteractiveAgentHttpContract.TaskResponse updateTaskDefaults(
            @PathVariable String taskId,
            @RequestParam String workspaceId,
            @RequestBody InteractiveAgentHttpContract.UpdateDefaultsRequest request)
    {
        TaskId id = TaskId.valueOf(taskId);
        // Resolve through the workspace first so one workspace cannot retune another's task.
        AgentTask task = taskService.getInteractive(workspaceId, id);
        modelSettings.validateSelection(
                task.laneId().value(),
                request.defaults().model().orElseThrow(() -> new IllegalArgumentException("model must not be blank")),
                request.defaults().effort(),
                request.defaults().serviceTier());
        // A started task keeps its original automation when the user changes models or MCP servers.
        Optional<DevelopmentAutomation> automation = task.defaults().developmentAutomation();
        checkArgument(request.defaults().developmentAutomation().map(DevelopmentAutomationDto::toDomain).or(() -> automation).equals(automation),
                "Automation settings cannot change after a task starts");
        List<String> selected = request.defaults().mcpServerIds().orElse(task.defaults().mcpServerIds());
        mcpServers.checkSelection(workspaceId, selected.stream().filter(idValue -> !task.defaults().mcpServerIds().contains(idValue)).collect(toImmutableList()));
        return taskResponse(taskService.updateDefaults(new UpdateAgentTaskDefaultsCommand(
                id,
                request.expectedVersion(),
                new AgentTaskDefaults(
                        request.defaults().model(),
                        request.defaults().effort(),
                        AgentPermissionPolicy.valueOf(request.defaults().permissionPolicy()),
                        request.defaults().serviceTier(),
                        automation).withMcpServerIds(selected))));
    }

    @PatchMapping("/tasks/{taskId}")
    public InteractiveAgentHttpContract.TaskResponse patchTask(
            @PathVariable String taskId,
            @RequestParam String workspaceId,
            @RequestBody InteractiveAgentHttpContract.PatchTaskRequest request)
    {
        TaskId id = TaskId.valueOf(taskId);
        taskService.getInteractive(workspaceId, id);
        AgentTask updated = request.title().isPresent()
                ? taskService.rename(new RenameAgentTaskCommand(id, request.expectedVersion(), request.title().orElseThrow()))
                : taskService.archive(new ArchiveAgentTaskCommand(id, request.expectedVersion(), request.archived().orElseThrow()));
        return taskResponse(updated);
    }

    /**
     * Removes a task and everything Shifting keeps for it, generated branch included: the one place
     * that branch may be destroyed. Delivery children stop first; repeating the request is a no-op.
     */
    @DeleteMapping("/tasks/{taskId}")
    public ResponseEntity<Void> deleteTask(@PathVariable String taskId, @RequestParam String workspaceId)
    {
        TaskId id = TaskId.valueOf(taskId);
        AgentTask task;
        try {
            task = taskService.getInteractive(workspaceId, id);
        }
        catch (AgentTaskNotFoundException alreadyGone) {
            return ResponseEntity.noContent().build();
        }
        delete(task);
        return ResponseEntity.noContent().build();
    }

    private void delete(AgentTask task)
    {
        TaskId id = task.id();
        String correlationId = UUID.randomUUID().toString();
        log.info("Deleting task {} with branch {} (correlation {})", id, task.taskWorktree().map(TaskWorktree::generatedBranch).orElse("none"), correlationId);
        if (task.developmentContinuationUnfinished()) {
            startupRecovery.stopRuntime(task, turnService.stopImpact(id).generation());
        }
        startupRecovery.deleteAfterVerifiedStop(id, () -> {
            ciAutofix.deleteDevelopment(id);
            completionService.delete(id);
        });
        log.info("Deleted task {} (correlation {})", id, correlationId);
    }

    /**
     * The pull requests on the generated branch and the verified checkout's current branch,
     * which may have been renamed by the agent while opening its pull request.
     */
    @GetMapping("/tasks/{taskId}/pull-requests")
    public List<PullRequest> taskPullRequests(@PathVariable String taskId, @RequestParam String workspaceId)
    {
        AgentTask task = taskService.getInteractive(workspaceId, TaskId.valueOf(taskId));
        return ownership.pullRequests(task);
    }

    /** What each listed task's live checkout holds, by task id; a checkout that cannot be read is absent. */
    @GetMapping("/tasks/changes")
    public Map<String, WorktreeChanges> taskChanges(@RequestParam String workspaceId, @RequestParam List<String> taskIds)
    {
        checkArgument(taskIds.size() <= 100, "At most 100 tasks can be inspected");
        List<TaskWorktree> checkouts = taskService.list(workspaceId, 100).stream()
                .filter(task -> taskIds.contains(task.id().toString()))
                .filter(task -> task.worktreeRemovedAt().isEmpty())
                .flatMap(task -> task.taskWorktree().stream())
                .collect(toImmutableList());
        return worktrees.changes(workspaceId, checkouts).entrySet().stream()
                .collect(toImmutableMap(entry -> entry.getKey().toString(), Map.Entry::getValue));
    }

    /** Stops the task's merge while it waits; a merge that started or ended stays as it is. */
    @PostMapping("/tasks/{taskId}/auto-merge/cancel")
    public InteractiveAgentHttpContract.TaskResponse cancelAutoMerge(@PathVariable String taskId, @RequestParam String workspaceId)
    {
        AgentTask task = taskService.getInteractive(workspaceId, TaskId.valueOf(taskId));
        autoMerges.cancel(task.id().toString());
        return taskResponse(task);
    }

    /** The replies Auto-Review fix holds for the user to check, with the comments they answer. */
    @GetMapping("/tasks/{taskId}/review-replies")
    public List<HeldReply> heldReviewReplies(@PathVariable String taskId, @RequestParam String workspaceId)
    {
        return reviewFixes.held(taskService.getInteractive(workspaceId, TaskId.valueOf(taskId)));
    }

    /** Posts the held replies now instead of when their hold ends. */
    @PostMapping("/tasks/{taskId}/review-replies/post")
    public List<HeldReply> postReviewReplies(@PathVariable String taskId, @RequestParam String workspaceId)
    {
        AgentTask task = taskService.getInteractive(workspaceId, TaskId.valueOf(taskId));
        reviewFixes.postNow(task);
        return reviewFixes.held(task);
    }

    /** Keeps the held replies off the pull request. */
    @PostMapping("/tasks/{taskId}/review-replies/keep")
    public List<HeldReply> keepReviewReplies(@PathVariable String taskId, @RequestParam String workspaceId)
    {
        AgentTask task = taskService.getInteractive(workspaceId, TaskId.valueOf(taskId));
        reviewFixes.keepBack(task);
        return reviewFixes.held(task);
    }

    @PostMapping("/tasks/{taskId}/pull-requests/sync")
    public List<PullRequest> refreshTaskPullRequests(@PathVariable String taskId, @RequestParam String workspaceId)
    {
        return WorkspaceOperationLocks.withLock(workspaceId, () -> {
            AgentTask task = taskService.getInteractive(workspaceId, TaskId.valueOf(taskId));
            var assignment = pullRequestTasks.findByTaskId(taskId);
            if (assignment.isPresent()) {
                var pr = assignment.orElseThrow();
                pullRequestCatalog.observeWorkspacePullRequest(workspaceId, pr.number());
                return ownership.assignedPullRequests(task).orElseThrow();
            }
            return task.taskWorktree().map(worktree -> {
                List<String> branches = ownership.branches(worktree);
                RepoRef repository = ownership.repository(workspaceId);
                branches.forEach(branch -> pullRequestCatalog.syncRepositoryBranch(workspaceId, worktree.physicalRepository().owner(), branch));
                return ownership.branchPullRequests(repository, worktree, branches);
            }).orElse(ImmutableList.of());
        });
    }

    /**
     * Refuses images for a model that does not advertise image input, so the catalog gates the
     * turn the same way it gates the composer's attach button.
     */
    private void requireImageInput(AgentTask task, Optional<String> selectedModel, List<AgentAttachment> attachments)
    {
        modelSettings.requireImageInput(task.laneId(), selectedModel, attachments.stream().map(AgentAttachment::mediaType).collect(toImmutableList()));
    }

    @PostMapping("/tasks/{taskId}/attachments")
    public ResponseEntity<AgentHttpModels.AttachmentResponse> storeAttachment(
            @PathVariable String taskId,
            @RequestParam String workspaceId,
            @RequestHeader("X-Attachment-Name") String name,
            @RequestHeader("Content-Type") String mediaType,
            @RequestBody byte[] bytes)
    {
        TaskId id = TaskId.valueOf(taskId);
        taskService.getInteractive(workspaceId, id);
        checkText(name, "X-Attachment-Name");
        StoredAgentAttachment stored = resourceService.storeAttachment(new StoreAgentAttachmentCommand(id, name, mediaType, bytes));
        return ResponseEntity.status(HttpStatus.CREATED).body(AgentHttpModels.attachment(stored));
    }

    /** A file or a web page's text for a running task: saved in its worktree, where the message names it for the agent to read. */
    @PostMapping("/tasks/{taskId}/pages")
    public ResponseEntity<SavedTaskFile> storeFile(
            @PathVariable String taskId,
            @RequestParam String workspaceId,
            @RequestHeader("X-Page-Name") String name,
            @RequestBody byte[] bytes)
    {
        AgentTask task = taskService.getInteractive(workspaceId, TaskId.valueOf(taskId));
        return ResponseEntity.status(HttpStatus.CREATED).body(TaskFiles.write(task, new TaskFile(name, bytes)));
    }

    @GetMapping("/tasks/{taskId}/attachments/{attachmentId}")
    public ResponseEntity<byte[]> readAttachment(@PathVariable String taskId, @PathVariable String attachmentId, @RequestParam String workspaceId)
            throws IOException
    {
        TaskId id = TaskId.valueOf(taskId);
        taskService.getInteractive(workspaceId, id);
        StoredAgentAttachment stored = resourceService.readAttachment(id, attachmentId);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(stored.mediaType()))
                .header("X-Attachment-Name", stored.name())
                .body(Files.readAllBytes(stored.path()));
    }

    @DeleteMapping("/tasks/{taskId}/attachments/{attachmentId}")
    public ResponseEntity<Void> deleteAttachment(@PathVariable String taskId, @PathVariable String attachmentId, @RequestParam String workspaceId)
    {
        TaskId id = TaskId.valueOf(taskId);
        taskService.getInteractive(workspaceId, id);
        resourceService.deleteAttachment(id, attachmentId);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/tasks")
    public List<InteractiveAgentHttpContract.TaskResponse> listTasks(@RequestParam String workspaceId, @RequestParam(defaultValue = "100") int limit)
    {
        ImmutableList.Builder<InteractiveAgentHttpContract.TaskResponse> result = ImmutableList.builder();
        // A caller may request more tasks than fit in one SQLite IN clause.
        for (List<AgentTask> page : Lists.partition(taskService.list(workspaceId, limit), 500)) {
            result.addAll(taskResponses(workspaceId, page));
        }
        return result.build();
    }

    private List<InteractiveAgentHttpContract.TaskResponse> taskResponses(String workspaceId, List<AgentTask> tasks)
    {
        Set<String> ids = tasks.stream().map(task -> task.id().toString()).collect(toImmutableSet());
        TaskListDetailsStore.Details details = taskListDetails.read(ids);
        Map<String, PullRequest> pulls = ownership.linkedPullRequests(workspaceId, tasks);
        Map<String, AutoMergeService.AutoMergeSummary> merges = autoMerges.summaries(details.autoMerges(), pulls);
        Set<TaskId> claimed = tasks.stream().filter(task -> task.worktreeMutationClaim().isPresent()).map(AgentTask::id).collect(toImmutableSet());
        Map<TaskId, AgentMetrics> running = metricsService.taskTotalsFor(claimed);
        Map<CiAutofixRunId, String> urls = ciAutofix.pullRequestUrls(details.latestCi().values());
        return tasks.stream().map(task -> {
            String id = task.id().toString();
            Optional<PullRequest> linked = Optional.ofNullable(pulls.get(id));
            Optional<String> initial = Optional.ofNullable(details.initialTurns().get(id));
            Optional<CiAutofixHttpModels.DevelopmentResponse> development = Optional.ofNullable(details.latestCi().get(id)).map(run -> developmentCi(run, urls.get(run.id())));
            return taskResponse(task, running.getOrDefault(task.id(), task.metrics()), development, linked,
                    ReviewFixService.summary(details.reviewFixes().getOrDefault(id, ImmutableList.of())),
                    Optional.ofNullable(merges.get(id)),
                    // The round reads each task's reviews, so the list leaves it to the task's own page.
                    Optional.empty(),
                    Optional.ofNullable(details.issues().get(id)).map(source ->
                            new InteractiveAgentHttpContract.IssueSourceResponse(source.source(), initial, source.instructions().orElse(""))),
                    Optional.ofNullable(details.jira().get(id)).map(source ->
                            new InteractiveAgentHttpContract.JiraSourceResponse(source.source(), initial, source.instructions())));
        }).collect(toImmutableList());
    }

    @PostMapping("/tasks/{taskId}/turns")
    public ResponseEntity<InteractiveAgentHttpContract.TurnResponse> startTurn(
            @PathVariable String taskId,
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @RequestBody InteractiveAgentHttpContract.InputRequest request)
    {
        checkText(idempotencyKey, "Idempotency-Key");
        checkArgument(request.expectedVersion().isPresent(), "expectedVersion is null");
        checkArgument(request.expectedVersion().getAsLong() >= 0, "expectedVersion is negative");
        TaskId id = TaskId.valueOf(taskId);
        sendTiming.debug("send-timing phase=turn.request.begin epochMs={} taskId={} turnId=-", System.currentTimeMillis(), id);
        checkArgument(taskService.get(id).interactive(), "Workflow-owned tasks cannot accept interactive input");
        boolean replay = turnService.findTurnByIdempotencyKey(id, idempotencyKey).isPresent();
        // A replay owns its persisted attachments. Re-enter core so its completion/outbox recovery
        // still runs, while mutable files and defaults cannot block the accepted request.
        List<AgentAttachment> attachments = replay || request.attachments().isEmpty() ? ImmutableList.of() : attachments(taskService.get(id), request.attachments());
        AgentTurn turn = turnService.start(new StartAgentTurnCommand(
                id,
                request.expectedVersion().getAsLong(),
                request.message(),
                attachments,
                idempotencyKey).withDevelopmentAutomation(replay ? Optional.empty() : submissionAutomation(taskService.get(id), request.developmentAutomation())));
        if (!replay) {
            recordPrompt(taskId, idempotencyKey, request.message());
            naming.retry(id, request.message());
        }
        sendTiming.debug("send-timing phase=turn.request.end epochMs={} taskId={} turnId={}", System.currentTimeMillis(), id, turn.id());
        return ResponseEntity.accepted().body(InteractiveAgentHttpContract.turn(turn));
    }

    private Optional<DevelopmentAutomation> submissionAutomation(AgentTask task, Optional<DevelopmentAutomationDto> requested)
    {
        if (!task.interactive()) {
            checkArgument(requested.isEmpty(), "Development automation requires an interactive task");
            return Optional.empty();
        }
        // The task's automation is the delivery scope the user accepted when it started: a message may ask for less, never more.
        Optional<DevelopmentAutomation> asked = requested.map(DevelopmentAutomationDto::toDomain);
        task.defaults().developmentAutomation().ifPresent(accepted -> checkArgument(asked
                        .filter(value -> !accepted.level().includes(value.level()) || value.autoCommit() && !accepted.autoCommit()).isEmpty(),
                "Automation cannot be widened after a task starts"));
        DevelopmentAutomation automation = asked
                .or(task.defaults()::developmentAutomation)
                .orElseGet(appSettings::developmentAutomation);
        appSettings.validateDevelopmentAutomation(automation);
        return Optional.of(automation);
    }

    /** The stored images a message names, resolved to the provider inputs only the backend may build. */
    private List<AgentAttachment> attachments(AgentTask task, List<String> attachmentIds)
    {
        List<AgentAttachment> attachments = resolveAttachments(task.id(), attachmentIds);
        if (!attachments.isEmpty()) {
            requireImageInput(task, task.defaults().model(), attachments);
        }
        return attachments;
    }

    /** Resolves steer images against the model snapshotted by that turn, not mutable task defaults. */
    private List<AgentAttachment> attachments(AgentTurn turn, List<String> attachmentIds)
    {
        List<AgentAttachment> attachments = resolveAttachments(turn.taskId(), attachmentIds);
        if (!attachments.isEmpty()) {
            requireImageInput(taskService.get(turn.taskId()), turn.settings().flatMap(settings -> settings.model()), attachments);
        }
        return attachments;
    }

    private List<AgentAttachment> resolveAttachments(TaskId taskId, List<String> attachmentIds)
    {
        return attachmentIds.stream()
                .map(attachmentId -> resourceService.readAttachment(taskId, attachmentId).input())
                .collect(toImmutableList());
    }

    /** Adds to the turn running now. Refused for any turn that is not the task's running one. */
    @PostMapping("/turns/{turnId}/steer")
    public ResponseEntity<InteractiveAgentHttpContract.InputDeliveryResponse> steerTurn(
            @PathVariable String turnId,
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @RequestBody InteractiveAgentHttpContract.InputRequest request)
    {
        checkText(idempotencyKey, "Idempotency-Key");
        checkArgument(request.developmentAutomation().isEmpty(), "Steering cannot change accepted automation settings");
        TurnId id = TurnId.valueOf(turnId);
        checkArgument(taskService.get(turnService.get(id).taskId()).interactive(), "Workflow-owned tasks cannot accept interactive input");
        var repeated = turnService.findSteerByIdempotencyKey(id, idempotencyKey);
        List<AgentAttachment> attachments = repeated.isPresent() ? ImmutableList.of() : attachments(turnService.get(id), request.attachments());
        AgentInputDelivery delivery = turnService.steer(new SteerAgentTurnCommand(id, request.message(), attachments, idempotencyKey));
        TaskId taskId = delivery.taskId();
        if (repeated.isEmpty()) {
            recordPrompt(taskId.toString(), idempotencyKey, request.message());
        }
        return ResponseEntity.accepted().body(InteractiveAgentHttpContract.delivery(delivery));
    }

    @PostMapping("/tasks/{taskId}/queue")
    public ResponseEntity<InteractiveAgentHttpContract.QueuedInputResponse> enqueue(
            @PathVariable String taskId,
            @RequestParam String workspaceId,
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @RequestBody InteractiveAgentHttpContract.InputRequest request)
    {
        checkText(idempotencyKey, "Idempotency-Key");
        checkArgument(request.expectedVersion().isPresent(), "expectedVersion is null");
        checkArgument(request.expectedVersion().getAsLong() >= 0, "expectedVersion is negative");
        TaskId id = TaskId.valueOf(taskId);
        AgentTask task = taskService.getInteractive(workspaceId, id);
        boolean replay = turnService.findQueuedByIdempotencyKey(id, idempotencyKey).isPresent();
        List<AgentAttachment> attachments = replay ? ImmutableList.of() : attachments(task, request.attachments());
        QueuedAgentInput queued = turnService.enqueue(new QueueAgentInputCommand(
                id,
                request.expectedVersion().getAsLong(),
                request.message(),
                attachments,
                idempotencyKey,
                replay ? Optional.empty() : submissionAutomation(task, request.developmentAutomation()),
                Optional.empty()));
        return ResponseEntity.status(HttpStatus.CREATED).body(InteractiveAgentHttpContract.queuedInput(queued));
    }

    @GetMapping("/tasks/{taskId}/queue")
    public List<InteractiveAgentHttpContract.QueuedInputResponse> queue(@PathVariable String taskId, @RequestParam String workspaceId)
    {
        TaskId id = TaskId.valueOf(taskId);
        taskService.getInteractive(workspaceId, id);
        return turnService.queued(id).stream()
                .map(InteractiveAgentHttpContract::queuedInput)
                .collect(toImmutableList());
    }

    /** Removes a waiting input, or records an uncertain one as abandoned; a consumed one cannot be removed. */
    @DeleteMapping("/tasks/{taskId}/queue/{queuedInputId}")
    public InteractiveAgentHttpContract.QueuedInputResponse removeQueued(@PathVariable String taskId, @PathVariable String queuedInputId, @RequestParam String workspaceId)
    {
        TaskId id = TaskId.valueOf(taskId);
        taskService.getInteractive(workspaceId, id);
        QueuedInputId inputId = QueuedInputId.valueOf(queuedInputId);
        var removed = turnService.removeQueued(id, inputId);
        return InteractiveAgentHttpContract.queuedInput(removed);
    }

    @PostMapping("/tasks/{taskId}/queue/{queuedInputId}/edit")
    public InteractiveAgentHttpContract.QueuedInputDraftResponse editQueued(@PathVariable String taskId, @PathVariable String queuedInputId, @RequestParam String workspaceId)
    {
        TaskId id = TaskId.valueOf(taskId);
        taskService.getInteractive(workspaceId, id);
        var draft = turnService.editQueued(id, QueuedInputId.valueOf(queuedInputId));
        return new InteractiveAgentHttpContract.QueuedInputDraftResponse(draft.message(), InteractiveAgentHttpContract.settings(draft.settings()),
                draft.attachments().stream().map(AgentHttpModels::attachment).collect(toImmutableList()));
    }

    @PostMapping("/tasks/{taskId}/queue/{queuedInputId}/steer")
    public ResponseEntity<InteractiveAgentHttpContract.InputDeliveryResponse> steerQueued(
            @PathVariable String taskId,
            @PathVariable String queuedInputId,
            @RequestParam String workspaceId,
            @RequestParam String turnId)
    {
        TaskId id = TaskId.valueOf(taskId);
        AgentTask task = taskService.getInteractive(workspaceId, id);
        AgentTurn turn = turnService.get(TurnId.valueOf(turnId));
        checkArgument(turn.taskId().equals(id), "Turn does not belong to task");
        QueuedInputId inputId = QueuedInputId.valueOf(queuedInputId);
        turnService.queued(id).stream().filter(input -> input.id().equals(inputId)).findFirst()
                .filter(input -> !input.settings().attachments().isEmpty())
                .ifPresent(input -> modelSettings.requireImageInput(task.laneId(), turn.settings().flatMap(settings -> settings.model()),
                        input.settings().attachments().stream().map(AgentAttachmentReference::mediaType).collect(toImmutableList())));
        return ResponseEntity.accepted().body(InteractiveAgentHttpContract.delivery(turnService.steerQueued(id, turn.id(), inputId)));
    }

    /** Starts the paused queue head on an idle task; a successful turn starts the next one by itself. */
    @PostMapping("/tasks/{taskId}/queue/resume")
    public ResponseEntity<InteractiveAgentHttpContract.TurnResponse> resumeQueue(@PathVariable String taskId, @RequestParam String workspaceId)
    {
        TaskId id = TaskId.valueOf(taskId);
        taskService.getInteractive(workspaceId, id);
        return ResponseEntity.accepted().body(InteractiveAgentHttpContract.turn(turnService.resumeQueued(id)));
    }

    /** Files the user's prompt in Recent. Never on the path that decides the response. */
    private void recordPrompt(String taskId, String requestId, String message)
    {
        try {
            AgentTask task = taskService.get(TaskId.valueOf(taskId));
            recent.taskPrompted(taskId, requestId, message, task.repository().toString(), task.laneId().value());
        }
        catch (RuntimeException failure) {
            log.debug("Prompt not recorded for task {}: {}", taskId, failure.toString());
        }
    }

    @GetMapping("/turns/{turnId}")
    public InteractiveAgentHttpContract.TurnResponse getTurn(@PathVariable String turnId)
    {
        return InteractiveAgentHttpContract.turn(turnService.get(TurnId.valueOf(turnId)));
    }

    @PostMapping("/turns/{turnId}/cancel")
    public InteractiveAgentHttpContract.TurnResponse cancelTurn(@PathVariable String turnId)
    {
        return InteractiveAgentHttpContract.turn(turnService.cancel(TurnId.valueOf(turnId)));
    }

    @GetMapping("/tasks/{taskId}/events")
    public List<AgentHttpModels.EventResponse> events(@PathVariable String taskId, @RequestParam(defaultValue = "0") long after, @RequestParam(defaultValue = "100") int limit)
    {
        return eventService.readAfter(TaskId.valueOf(taskId), after, limit).stream()
                .map(AgentHttpModels::event)
                .collect(toImmutableList());
    }

    @GetMapping(path = "/tasks/{taskId}/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream(@PathVariable String taskId, @RequestParam(defaultValue = "0") long after)
            throws IOException
    {
        return streams.open(eventService.subscribe(TaskId.valueOf(taskId), after));
    }

    @GetMapping("/tasks/{taskId}/history")
    public AgentHttpModels.HistoryResponse history(@PathVariable String taskId, @RequestParam Optional<Long> before, @RequestParam Optional<Long> after)
    {
        return AgentHttpModels.history(eventService.readHistory(
                TaskId.valueOf(taskId),
                before.map(OptionalLong::of).orElse(OptionalLong.empty()),
                after.map(OptionalLong::of).orElse(OptionalLong.empty())));
    }

    @GetMapping("/tasks/{taskId}/pending-approvals")
    public List<AgentHttpModels.PendingApprovalResponse> pendingApprovals(@PathVariable String taskId, @RequestParam String turnId)
    {
        AgentTurn turn = turnService.get(TurnId.valueOf(turnId));
        checkArgument(turn.taskId().equals(TaskId.valueOf(taskId)), "Turn does not belong to this task");
        return approvalService.listPending(turn.id()).stream()
                .map(AgentHttpModels::pendingApproval)
                .collect(toImmutableList());
    }

    @PostMapping("/approvals/{approvalId}")
    public AgentHttpModels.ApprovalResponse resolveApproval(@PathVariable String approvalId, @RequestBody ResolveApprovalRequest request)
    {
        return AgentHttpModels.approval(approvalService.resolve(request.command(approvalId)));
    }

    @PostMapping("/tasks/{taskId}/complete")
    public AgentHttpModels.CompletionResponse completeTask(
            @PathVariable String taskId,
            @RequestParam String workspaceId,
            @RequestBody Optional<CompleteTaskRequest> request)
    {
        TaskId id = TaskId.valueOf(taskId);
        taskService.getInteractive(workspaceId, id);
        var completion = completionService.complete(new CompleteAgentTaskCommand(id, request.flatMap(CompleteTaskRequest::notes)));
        try {
            completionService.cleanupWorktree(id);
        }
        catch (RuntimeException failure) {
            // The task is complete either way; a worktree holding ignored build output is shown as retained.
            log.warn("Task {} completed but its worktree was retained: {}", taskId, failure.toString());
        }
        return AgentHttpModels.completion(completion);
    }

    /**
     * Fails a task whose provider could not be shown to have stopped touching its worktree.
     *
     * <p>The retained claim deliberately blocks every later turn, and this is the way out. The
     * task's own provider process is stopped and verified first, so a live turn has to be stopped
     * before this is accepted. A clean worktree is then removed and its branch kept; dirty work
     * stays in place for inspection, and a worktree whose old process could never be verified
     * stopped is not touched at all.
     */
    @PostMapping("/tasks/{taskId}/mark-failed")
    public InteractiveAgentHttpContract.TaskResponse markTaskFailed(@PathVariable String taskId, @RequestParam String workspaceId, @RequestBody MarkTaskFailedRequest request)
    {
        checkText(request.reason(), "reason");
        TaskId id = TaskId.valueOf(taskId);
        AgentTask task = lifecycleTask(workspaceId, id);
        if (task.developmentContinuationUnfinished()) {
            throw new AgentConflictException("Stop development automation before marking the task failed; its linked CI writers must be verified stopped");
        }
        boolean processUnverified = task.worktreeMutationClaim()
                .map(claim -> claim.kind() == WorktreeMutationClaim.Kind.RECOVERY)
                .orElse(false);
        completionService.abandon(id, request.reason());
        if (!processUnverified) {
            try {
                completionService.cleanupWorktree(id);
            }
            catch (RuntimeException failure) {
                // The response shows the worktree as retained; nothing here discards work.
                log.warn("Task {} was marked failed but its worktree was retained: {}", taskId, failure.toString());
            }
        }
        return taskResponse(taskService.get(id));
    }

    /**
     * What stopping this task's provider runtime would interrupt, and the generation the stop must echo.
     */
    @GetMapping("/tasks/{taskId}/runtime/stop-impact")
    public AgentHttpModels.RuntimeStopImpactResponse runtimeStopImpact(@PathVariable String taskId, @RequestParam String workspaceId)
    {
        TaskId id = TaskId.valueOf(taskId);
        lifecycleTask(workspaceId, id);
        return AgentHttpModels.stopImpact(turnService.stopImpact(id));
    }

    /**
     * Stops this task's provider process, the last resort behind ordinary cancellation.
     *
     * <p>Development automation also stops its linked CI task. The generation is the one the
     * user confirmed, so a turn that started since cannot be stopped by a stale confirmation.
     */
    @PostMapping("/tasks/{taskId}/runtime/stop")
    public InteractiveAgentHttpContract.TaskResponse stopRuntime(@PathVariable String taskId, @RequestParam String workspaceId, @RequestBody StopRuntimeRequest request)
    {
        checkText(request.generation(), "generation");
        TaskId id = TaskId.valueOf(taskId);
        AgentTask task = lifecycleTask(workspaceId, id);
        return taskResponse(startupRecovery.stopRuntime(task, request.generation()));
    }

    private AgentTask lifecycleTask(String workspaceId, TaskId id)
    {
        return taskService.get(id).interactive() ? taskService.getInteractive(workspaceId, id) : contextBuilds.task(workspaceId, id.toString());
    }

    @PostMapping("/tasks/{taskId}/cleanup")
    public InteractiveAgentHttpContract.TaskResponse cleanupTask(@PathVariable String taskId, @RequestParam String workspaceId)
    {
        TaskId id = TaskId.valueOf(taskId);
        lifecycleTask(workspaceId, id);
        completionService.cleanupWorktree(id);
        return taskResponse(taskService.get(id));
    }

    /**
     * Probes every provider and reports its readiness.
     *
     * <p>A provider that has just become usable has no model catalog, because the catalog is only
     * probed at startup. Filling it here is what makes fixing a provider take effect without a
     * restart; a provider that already has one costs nothing.
     */
    @GetMapping("/providers/status")
    public List<AgentHttpModels.ProviderStatusResponse> providerStatuses()
    {
        List<AgentProviderStatus> statuses = lanes.statuses();
        catalogs.refreshMissingCatalogs(statuses);
        return statuses.stream()
                .map(AgentHttpModels::providerStatus)
                .collect(toImmutableList());
    }

    public record CompleteTaskRequest(Optional<String> notes) {}

    public record MarkTaskFailedRequest(String reason) {}

    public record StopRuntimeRequest(String generation) {}
}
