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
package io.github.shiftinglabs.shifting.agent.core.impl;

import io.github.shiftinglabs.shifting.agent.core.AgentConflictException;
import io.github.shiftinglabs.shifting.agent.core.AgentLanes;
import io.github.shiftinglabs.shifting.agent.core.AgentResourceService;
import io.github.shiftinglabs.shifting.agent.core.AgentSetup;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskDefaults;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskNotFoundException;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskService;
import io.github.shiftinglabs.shifting.agent.core.ArchiveAgentTaskCommand;
import io.github.shiftinglabs.shifting.agent.core.CreateAgentTaskCommand;
import io.github.shiftinglabs.shifting.agent.core.CreateInteractiveAgentTaskCommand;
import io.github.shiftinglabs.shifting.agent.core.InvalidAgentRequestException;
import io.github.shiftinglabs.shifting.agent.core.ProvisionWorktreeCommand;
import io.github.shiftinglabs.shifting.agent.core.RenameAgentTaskCommand;
import io.github.shiftinglabs.shifting.agent.core.SendTiming;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TaskNames;
import io.github.shiftinglabs.shifting.agent.core.TaskState;
import io.github.shiftinglabs.shifting.agent.core.TaskTitles;
import io.github.shiftinglabs.shifting.agent.core.TaskWorktree;
import io.github.shiftinglabs.shifting.agent.core.TitleSource;
import io.github.shiftinglabs.shifting.agent.core.UpdateAgentTaskDefaultsCommand;
import io.github.shiftinglabs.shifting.agent.core.WorktreeMutationClaim;
import io.github.shiftinglabs.shifting.agent.core.WorktreeService;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.AgentProviderStatus;
import io.github.shiftinglabs.shifting.agent.spi.AgentProviderUnavailableException;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

import static io.github.shiftinglabs.shifting.core.domain.Failures.suppressFailure;
import static java.util.Objects.requireNonNull;

public final class DefaultAgentTaskService
        implements AgentTaskService
{
    private final AgentTaskStore taskStore;
    private final WorktreeService worktreeService;
    private final AgentResourceService resourceService;
    private final AgentLanes lanes;
    private final Clock clock;

    public DefaultAgentTaskService(AgentTaskStore taskStore, WorktreeService worktreeService, AgentResourceService resourceService, AgentLanes lanes, Clock clock)
    {
        this.taskStore = requireNonNull(taskStore, "taskStore is null");
        this.worktreeService = requireNonNull(worktreeService, "worktreeService is null");
        this.resourceService = requireNonNull(resourceService, "resourceService is null");
        this.lanes = requireNonNull(lanes, "lanes is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    @Override
    public AgentTask createInteractive(CreateInteractiveAgentTaskCommand command)
    {
        return createInteractive(command, taskStore::insert);
    }

    @Override
    public AgentTask createInteractive(CreateInteractiveAgentTaskCommand command, Consumer<AgentTask> persistTask)
    {
        requireNonNull(command, "command is null");
        requireNonNull(persistTask, "persistTask is null");
        lanes.checkWorkspaceAccess(command.laneId(), Optional.of(command.workspaceId()));
        SendTiming.mark("task.core_readiness.begin", command.taskId(), "-");
        if (command.useTrustedCreationReadiness()) {
            // Only the application creator supplies this after validating the same lane and defaults
            // before repository preparation. Workspace access still applies here.
            lanes.require(command.laneId(), AgentSetup.NONE);
        }
        else {
            requireReady(lanes.status(command.laneId()));
        }
        SendTiming.mark("task.core_readiness.end", command.taskId(), "-");
        if (taskStore.find(command.taskId()).isPresent()) {
            throw new AgentConflictException("Task already exists: " + command.taskId());
        }

        SendTiming.mark("task.worktree.begin", command.taskId(), "-");
        TaskWorktree worktree = worktreeService.provision(new ProvisionWorktreeCommand(
                command.taskId(),
                command.workspaceId(),
                command.physicalRepository(),
                command.startCommit(),
                command.generatedBranch()));
        SendTiming.mark("task.worktree.end", command.taskId(), "-");
        return createManaged(
                command.taskId(),
                true,
                command.names().map(TaskNames::title).orElseGet(() -> TaskTitles.provisional(command.message())),
                command.names().isPresent() ? TitleSource.AGENT : TitleSource.PROVISIONAL,
                command.laneId(),
                command.defaults(),
                Optional.of(command.creationFingerprint()),
                worktree,
                persistTask);
    }

    @Override
    public AgentTask create(CreateAgentTaskCommand command)
    {
        requireNonNull(command, "command is null");
        lanes.checkWorkspaceAccess(command.laneId(), Optional.of(command.workspaceId()));
        // The task has no turn yet; its first turn asks the CLI again.
        requireReady(lanes.recentStatus(command.laneId()));
        return prepare(command);
    }

    @Override
    public AgentTask prepare(CreateAgentTaskCommand command)
    {
        requireNonNull(command, "command is null");
        lanes.checkWorkspaceAccess(command.laneId(), Optional.of(command.workspaceId()));
        lanes.require(command.laneId(), AgentSetup.NONE);
        if (taskStore.find(command.taskId()).isPresent()) {
            throw new AgentConflictException("Task already exists: " + command.taskId());
        }
        TaskWorktree worktree = worktreeService.provision(new ProvisionWorktreeCommand(
                command.taskId(),
                command.workspaceId(),
                command.physicalRepository(),
                command.startCommit(),
                command.generatedBranch()));
        return createManaged(command.taskId(), false, command.title(), TitleSource.USER, command.laneId(), command.defaults(), Optional.empty(), worktree, taskStore::insert);
    }

    @Override
    public AgentTask createShared(CreateAgentTaskCommand command, TaskId sourceTaskId)
    {
        AgentTask source = getInteractive(command.workspaceId(), sourceTaskId);
        if (source.state() != TaskState.OPEN || source.worktreeRemovedAt().isPresent() || !source.ownsWorktree()) {
            throw new AgentConflictException("The development working copy is unavailable");
        }
        // A completion claim means the checkout is being removed; a turn or local run only delays the reviewer's first run.
        source.worktreeMutationClaim().filter(claim -> claim.kind() == WorktreeMutationClaim.Kind.COMPLETION).ifPresent(claim -> {
            throw new AgentConflictException(claim.conflictMessage());
        });
        if (!source.repository().equals(command.physicalRepository())) {
            throw new InvalidAgentRequestException("Shared task belongs to another repository");
        }
        lanes.checkWorkspaceAccess(command.laneId(), source.workspaceId());
        requireReady(lanes.recentStatus(command.laneId()));
        if (taskStore.find(command.taskId()).isPresent()) {
            throw new AgentConflictException("Task already exists: " + command.taskId());
        }
        return createManaged(command.taskId(), false, command.title(), TitleSource.USER, command.laneId(), command.defaults(), Optional.empty(),
                source.taskWorktree().orElseThrow(), taskStore::insert);
    }

    @Override
    public AgentTask get(TaskId taskId)
    {
        requireNonNull(taskId, "taskId is null");
        return taskStore.require(taskId);
    }

    @Override
    public Optional<AgentTask> find(TaskId taskId)
    {
        requireNonNull(taskId, "taskId is null");
        return taskStore.find(taskId);
    }

    @Override
    public AgentTask getInteractive(String workspaceId, TaskId taskId)
    {
        checkWorkspaceId(workspaceId);
        AgentTask task = get(taskId);
        if (!task.interactive() || task.workspaceId().stream().noneMatch(workspaceId::equals)) {
            throw new AgentTaskNotFoundException(taskId);
        }
        return task;
    }

    @Override
    public AgentTask updateDefaults(UpdateAgentTaskDefaultsCommand command)
    {
        requireNonNull(command, "command is null");
        AgentTask task = get(command.taskId()).requireVersion(command.expectedVersion());
        var lane = command.defaults().laneId().orElse(task.laneId());
        lanes.checkWorkspaceAccess(lane, task.workspaceId());
        lanes.require(lane, AgentSetup.NONE);
        return taskStore.update(task.withDefaults(command.defaults(), Instant.now(clock)));
    }

    @Override
    public AgentTask rename(RenameAgentTaskCommand command)
    {
        requireNonNull(command, "command is null");
        AgentTask task = get(command.taskId()).requireVersion(command.expectedVersion());
        return taskStore.update(task.withTitle(command.title().strip(), TitleSource.USER, Instant.now(clock)));
    }

    @Override
    public AgentTask archive(ArchiveAgentTaskCommand command)
    {
        requireNonNull(command, "command is null");
        AgentTask task = get(command.taskId()).requireVersion(command.expectedVersion());
        return taskStore.update(task.withArchived(command.archived(), Instant.now(clock)));
    }

    @Override
    public List<AgentTask> list(String workspaceId, int limit)
    {
        checkWorkspaceId(workspaceId);
        if (limit <= 0) {
            throw new InvalidAgentRequestException("limit must be positive");
        }
        return taskStore.listRecentInteractive(workspaceId, limit);
    }

    private static void checkWorkspaceId(String workspaceId)
    {
        if (workspaceId == null || workspaceId.isBlank()) {
            throw new InvalidAgentRequestException("workspaceId must not be blank");
        }
    }

    private static void requireReady(AgentProviderStatus status)
    {
        if (!status.available()) {
            throw new AgentProviderUnavailableException(status);
        }
    }

    private void rollbackManagedCreation(TaskId taskId, TaskWorktree worktree, RuntimeException failure)
    {
        try {
            if (taskStore.find(taskId).isPresent()) {
                return;
            }
        }
        catch (RuntimeException ownershipFailure) {
            failure.addSuppressed(ownershipFailure);
            return;
        }
        suppressFailure(failure, () -> resourceService.delete(taskId));
        if (worktree.taskId().equals(taskId)) {
            suppressFailure(failure, () -> worktreeService.cleanup(worktree));
        }
    }

    private AgentTask createManaged(
            TaskId taskId,
            boolean interactive,
            String title,
            TitleSource titleSource,
            AgentLaneId laneId,
            AgentTaskDefaults defaults,
            Optional<String> creationFingerprint,
            TaskWorktree worktree,
            Consumer<AgentTask> persistTask)
    {
        AgentTask task;
        try {
            SendTiming.mark("task.resources.begin", taskId, "-");
            resourceService.allocate(taskId);
            SendTiming.mark("task.resources.end", taskId, "-");
            task = AgentTask.created(taskId, interactive, creationFingerprint, title, titleSource, laneId, worktree, defaults, Instant.now(clock));
            SendTiming.mark("task.persist.begin", taskId, "-");
            persistTask.accept(task);
            SendTiming.mark("task.persist.end", taskId, "-");
        }
        catch (RuntimeException failure) {
            rollbackManagedCreation(taskId, worktree, failure);
            throw failure;
        }
        return task;
    }
}
