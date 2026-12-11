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

import com.google.common.collect.ImmutableList;
import com.google.common.hash.Hasher;
import com.google.common.hash.Hashing;
import io.github.shiftinglabs.shifting.agent.core.AgentResourceService;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskNotFoundException;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskService;
import io.github.shiftinglabs.shifting.agent.core.AgentTurnService;
import io.github.shiftinglabs.shifting.agent.core.SendTiming;
import io.github.shiftinglabs.shifting.agent.core.SentWords;
import io.github.shiftinglabs.shifting.agent.core.StartAgentTurnCommand;
import io.github.shiftinglabs.shifting.agent.core.StoreAgentAttachmentCommand;
import io.github.shiftinglabs.shifting.agent.core.StoredAgentAttachment;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.agent.spi.AgentAttachment;
import io.github.shiftinglabs.shifting.app.service.recent.RecentTouchRecorder;
import io.github.shiftinglabs.shifting.app.service.settings.ModelSettingsService;
import io.github.shiftinglabs.shifting.app.workitem.WorkItemService;
import io.github.shiftinglabs.shifting.core.domain.HostedIssueSource;
import io.github.shiftinglabs.shifting.core.domain.JiraIssueSource;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static io.github.shiftinglabs.shifting.agent.core.AgentEventJson.requireUserMessageFits;
import static java.util.Objects.requireNonNull;

/** Starts an interactive task: creates it from its source, then sends its first message as the first turn. */
@Component
public class InteractiveAgentTaskStarter
{
    private final InteractiveAgentTaskCreator taskCreator;
    private final IssueDevelopmentService issueDevelopment;
    private final WorkItemService workItems;
    private final AgentTaskService taskService;
    private final AgentTaskStore taskStore;
    private final AgentTurnService turnService;
    private final AgentResourceService resourceService;
    private final ModelSettingsService modelSettings;
    private final AgentTaskStartupProgress startupProgress;
    private final RecentTouchRecorder recent;
    private final InteractiveTaskNaming naming;

    public InteractiveAgentTaskStarter(
            InteractiveAgentTaskCreator taskCreator,
            IssueDevelopmentService issueDevelopment,
            WorkItemService workItems,
            AgentTaskService taskService,
            AgentTaskStore taskStore,
            AgentTurnService turnService,
            AgentResourceService resourceService,
            ModelSettingsService modelSettings,
            AgentTaskStartupProgress startupProgress,
            RecentTouchRecorder recent,
            InteractiveTaskNaming naming)
    {
        this.taskCreator = requireNonNull(taskCreator, "taskCreator is null");
        this.issueDevelopment = requireNonNull(issueDevelopment, "issueDevelopment is null");
        this.workItems = requireNonNull(workItems, "workItems is null");
        this.taskService = requireNonNull(taskService, "taskService is null");
        this.taskStore = requireNonNull(taskStore, "taskStore is null");
        this.turnService = requireNonNull(turnService, "turnService is null");
        this.resourceService = requireNonNull(resourceService, "resourceService is null");
        this.modelSettings = requireNonNull(modelSettings, "modelSettings is null");
        this.startupProgress = requireNonNull(startupProgress, "startupProgress is null");
        this.recent = requireNonNull(recent, "recent is null");
        this.naming = requireNonNull(naming, "naming is null");
    }

    public AgentTask start(InteractiveTaskStart start)
    {
        return start(start, Optional.empty());
    }

    /** Wraps only durable task/source admission; preparation and external-source reads stay outside that wrapper. */
    public AgentTask start(InteractiveTaskStart start, Consumer<Runnable> persistAdmission, Runnable authorizeTurn, Runnable beforeEffect)
    {
        return start(start, Optional.of(new Admission(persistAdmission, authorizeTurn, beforeEffect)));
    }

    private AgentTask start(InteractiveTaskStart start, Optional<Admission> admission)
    {
        requireNonNull(start, "start is null");
        requireUserMessageFits(start.taskId(), start.message(), ImmutableList.of());
        issueDevelopment.requireAttachedSources(start.taskId(), start.issueSource(), start.jiraSource());
        start.workItemId().ifPresent(id -> workItems.requireAttemptable(start.workspaceId(), id));
        return start.issueSource()
                .map(source -> issueDevelopment.start(start.workspaceId(), start.taskId(), source, start.message(),
                        accepted -> create(start, Optional.of(accepted), Optional.empty(), admission), admission.isPresent()))
                .or(() -> start.jiraSource().map(source -> issueDevelopment.start(start.workspaceId(), start.taskId(), source, start.message(),
                        accepted -> create(start, Optional.empty(), Optional.of(accepted), admission), admission.map(Admission::beforeEffect).orElse(() -> {}),
                        admission.isPresent())))
                .orElseGet(() -> create(start, Optional.empty(), Optional.empty(), admission));
    }

    private AgentTask create(InteractiveTaskStart start, Optional<HostedIssueSource> source, Optional<JiraIssueSource> jiraSource,
            Optional<Admission> admission)
    {
        TaskId taskId = start.taskId();
        List<StoreAgentAttachmentCommand> uploads = start.uploads();
        try {
            boolean replay = initialTurnExists(taskId, start.idempotencyKey());
            if (!replay && !uploads.isEmpty()) {
                uploads.forEach(resourceService::validateAttachment);
                modelSettings.requireImageInput(start.laneId(), start.defaults().model(), uploads.stream().map(StoreAgentAttachmentCommand::mediaType).collect(toImmutableList()));
            }
            taskCreator.create(
                    taskId,
                    start.workspaceId(),
                    start.message(),
                    start.laneId(),
                    start.defaults(),
                    start.idempotencyKey(),
                    uploads.isEmpty() ? Optional.empty() : Optional.of(attachmentDigest(uploads)),
                    start.initialAutomation(),
                    source,
                    jiraSource,
                    source.<Consumer<AgentTask>>map(accepted -> prepared -> issueDevelopment.persistTask(prepared, accepted, start.message()))
                            .or(() -> jiraSource.map(accepted -> prepared -> issueDevelopment.persistTask(prepared, accepted, start.message())))
                            .or(() -> start.workItemId().map(id -> prepared -> workItems.persistAttempt(prepared, id)))
                            // Core still prepares resources and rolls them back on refusal; this replaces only its default task insert.
                            .or(() -> admission.map(ignored -> taskStore::insert))
                            .map(writer -> admission.<Consumer<AgentTask>>map(guard -> prepared -> guard.persist().accept(() -> {
                                source.ifPresent(value -> issueDevelopment.requireCurrent(start.workspaceId(), value));
                                jiraSource.ifPresent(value -> issueDevelopment.requireCurrent(start.workspaceId(), value));
                                guard.beforeEffect().run();
                                writer.accept(prepared);
                            })).orElse(writer)));
            if (!replay && !uploads.isEmpty()) {
                startupProgress.record(taskId, AgentTaskStartupProgress.Phase.ATTACHMENTS);
            }
            SendTiming.mark("task.attachments.begin", taskId, "-");
            List<AgentAttachment> attachments = replay ? ImmutableList.of() : uploads.stream()
                    .map(resourceService::storeAttachment)
                    .map(StoredAgentAttachment::input)
                    .collect(toImmutableList());
            SendTiming.mark("task.attachments.end", taskId, "-");
            if (!replay && !start.pages().isEmpty()) {
                Path worktree = taskService.get(taskId).worktree();
                start.pages().forEach(page -> TaskPageFiles.write(worktree, page));
            }
            startupProgress.record(taskId, AgentTaskStartupProgress.Phase.SESSION);
            StartAgentTurnCommand command = StartAgentTurnCommand.trustedInitialInteractiveTurn(
                    taskId,
                    start.message(),
                    attachments,
                    start.idempotencyKey()).withDevelopmentAutomation(start.initialAutomation());
            if (admission.isPresent()) {
                turnService.start(command, admission.orElseThrow().authorizeTurn());
            }
            else {
                turnService.start(command);
            }
            AgentTask task = taskService.get(taskId);
            if (!replay) {
                // A task is named, and its prompt filed, by the user's words, never by notes it reads before them.
                String words = SentWords.of(start.message());
                String context = source.map(issue -> "Issue #" + issue.number() + ": " + issue.title() + "\n" + issue.body()
                                + "\n\nUser request:\n" + words)
                        .or(() -> jiraSource.map(issue -> "Jira " + issue.key() + ": " + issue.title() + "\n" + issue.body()
                                + "\n\nUser request:\n" + words)).orElse(words);
                naming.schedule(taskId, start.laneId(), start.defaults(), context);
                // Recent swallows its own failures, so filing the prompt never decides the response.
                recent.taskPrompted(taskId.toString(), start.idempotencyKey(), words, task.repository().toString(), task.laneId().value());
            }
            return task;
        }
        finally {
            // The screen polling this is about to get the answer or the error; a phase must not outlive either.
            startupProgress.clear(taskId);
        }
    }

    private record Admission(Consumer<Runnable> persist, Runnable authorizeTurn, Runnable beforeEffect) {}

    private boolean initialTurnExists(TaskId taskId, String idempotencyKey)
    {
        try {
            return turnService.findTurnByIdempotencyKey(taskId, idempotencyKey).isPresent();
        }
        catch (AgentTaskNotFoundException ignored) {
            return false;
        }
    }

    private static String attachmentDigest(List<StoreAgentAttachmentCommand> uploads)
    {
        Hasher digest = Hashing.sha256().newHasher();
        for (StoreAgentAttachmentCommand upload : uploads) {
            byte[] name = upload.name().getBytes(StandardCharsets.UTF_8);
            byte[] mediaType = upload.mediaType().getBytes(StandardCharsets.UTF_8);
            digest.putInt(name.length).putBytes(name);
            digest.putInt(mediaType.length).putBytes(mediaType);
            digest.putInt(upload.bytes().length).putBytes(upload.bytes());
        }
        return digest.hash().toString();
    }
}
