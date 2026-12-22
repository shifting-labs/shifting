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
package io.github.shiftinglabs.shifting.app.ci;

import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskDefaults;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskNotFoundException;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskService;
import io.github.shiftinglabs.shifting.agent.core.AgentTurnService;
import io.github.shiftinglabs.shifting.agent.core.CreateAgentTaskCommand;
import io.github.shiftinglabs.shifting.agent.core.RepositoryIdentity;
import io.github.shiftinglabs.shifting.agent.core.TaskBranches;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TaskState;
import io.github.shiftinglabs.shifting.agent.core.TaskWorktree;
import io.github.shiftinglabs.shifting.agent.core.WorktreeService;
import io.github.shiftinglabs.shifting.agent.core.WorktreeSnapshot;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.AgentPermissionPolicy;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceException;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceRepositoryContext;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceRepositoryService;
import io.github.shiftinglabs.shifting.core.ci.CiAutofixConflictException;
import io.github.shiftinglabs.shifting.core.ci.CiAutofixRun;
import io.github.shiftinglabs.shifting.core.ci.CiAutofixStore;
import io.github.shiftinglabs.shifting.core.hosting.HostingServer;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;

import java.net.URI;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicReference;

import static io.github.shiftinglabs.shifting.app.agent.runtime.WorkflowAgentTasks.createOrGet;
import static io.github.shiftinglabs.shifting.app.agent.runtime.WorkflowAgentTasks.repositoryIdentity;
import static io.github.shiftinglabs.shifting.app.agent.runtime.WorkflowAgentTasks.requireSelectedRepository;
import static java.util.Objects.requireNonNull;

/** Finds and prepares the exact repair task and checkout owned by a CI run. */
final class CiRepairWorkspace
{
    private final CiAutofixStore store;
    private final AgentTaskService taskService;
    private final AgentTurnService turnService;
    private final WorktreeService worktreeService;
    private final WorkspaceRepositoryService repositories;
    private final WorkspaceStore workspaceStore;
    private final DevelopmentCiOwnership ownership;

    CiRepairWorkspace(CiAutofixStore store, AgentTaskService taskService, AgentTurnService turnService, WorktreeService worktreeService,
            WorkspaceRepositoryService repositories, WorkspaceStore workspaceStore, DevelopmentCiOwnership ownership)
    {
        this.store = requireNonNull(store, "store is null");
        this.taskService = requireNonNull(taskService, "taskService is null");
        this.turnService = requireNonNull(turnService, "turnService is null");
        this.worktreeService = requireNonNull(worktreeService, "worktreeService is null");
        this.repositories = requireNonNull(repositories, "repositories is null");
        this.workspaceStore = requireNonNull(workspaceStore, "workspaceStore is null");
        this.ownership = requireNonNull(ownership, "ownership is null");
    }

    AgentTask requireOpenTask(CiAutofixRun run)
    {
        AgentTask task = taskService.get(TaskId.valueOf(run.agentTaskId().orElseThrow()));
        if (task.state() != TaskState.OPEN
                || task.permissionPolicy() != AgentPermissionPolicy.CI_AUTOFIX
                || !task.id().toString().equals(run.agentTaskId().orElseThrow())) {
            throw new CiAutofixConflictException("CI Autofix agent task is not open for another turn");
        }
        return task;
    }

    AgentTask ensureAgentTask(CiAutofixRun run)
    {
        ownership.require(run);
        TaskId taskId = TaskId.valueOf(run.agentTaskId().orElseThrow());
        RepositoryIdentity selectedRepository = repositoryIdentity(repositories.requireReadyRepository(run.scope().workspaceId()).selectedRepository());
        RepositoryIdentity repository = repositoryIdentity(run.scope().physicalRepository());
        requireSelectedRepository(selectedRepository, repository, CiAutofixConflictException::new);
        AgentTask task;
        try {
            task = taskService.get(taskId);
        }
        catch (AgentTaskNotFoundException missing) {
            if (run.scope().parentTaskId().isPresent()) {
                // A development task's repair task works in that task's checkout and is never provisioned on its own.
                throw new CiAutofixConflictException("The development task's CI repair task is missing");
            }
            task = createOrGet(taskService, taskId, () -> taskService.create(repairTaskCommand(run, taskId, repository)));
        }
        return requireAgentTask(run, task, repository);
    }

    /** Gives a development run its task's repair task, created at the first failure that needs one and kept for later runs. */
    CiAutofixRun assignRepairTask(CiAutofixRun run, Instant now)
    {
        if (run.agentTaskId().isPresent() || run.scope().parentTaskId().isEmpty()) {
            return run;
        }
        ownership.require(run);
        TaskId parent = TaskId.valueOf(run.scope().parentTaskId().orElseThrow());
        RepositoryIdentity repository = repositoryIdentity(run.scope().physicalRepository());
        AtomicReference<AgentTask> repair = new AtomicReference<>();
        // Under the development task's lock, so one repair task is found or made.
        turnService.shareWorktree(parent, source -> repair.set(ownership.repairTasks(parent).stream()
                .filter(task -> task.state() == TaskState.OPEN)
                .findFirst()
                .orElseGet(() -> taskService.createShared(repairTaskCommand(run, TaskId.random(), repository), parent))));
        return store.update(run.assignAgentTask(repair.get().id().toString(), now));
    }

    private static CreateAgentTaskCommand repairTaskCommand(CiAutofixRun run, TaskId taskId, RepositoryIdentity repository)
    {
        String title = "CI Autofix " + run.scope().pullRequest().fullName();
        return new CreateAgentTaskCommand(
                taskId,
                run.scope().workspaceId(),
                new AgentLaneId(run.scope().laneId()),
                repository,
                run.taskStartCommit(),
                TaskBranches.generate(taskId, run.scope().author(), title),
                title,
                AgentTaskDefaults.forPermission(AgentPermissionPolicy.CI_AUTOFIX));
    }

    private static AgentTask requireAgentTask(CiAutofixRun run, AgentTask task, RepositoryIdentity repository)
    {
        TaskId taskId = TaskId.valueOf(run.agentTaskId().orElseThrow());
        TaskWorktree worktree = task.taskWorktree().orElseThrow(() -> new CiAutofixConflictException("CI Autofix agent task has no managed worktree"));
        // A development task's repair task serves each of its runs in that task's checkout, keeping the model it started with.
        boolean scoped = run.scope().parentTaskId()
                .map(parent -> worktree.taskId().toString().equals(parent))
                .orElseGet(() -> task.laneId().equals(new AgentLaneId(run.scope().laneId())) && worktree.startCommit().equals(run.taskStartCommit()));
        if (!task.id().equals(taskId)
                || task.interactive()
                || task.workspaceId().stream().noneMatch(run.scope().workspaceId()::equals)
                || task.permissionPolicy() != AgentPermissionPolicy.CI_AUTOFIX
                || !task.repository().equals(repository)
                || !worktree.workspaceId().equals(run.scope().workspaceId())
                || !worktree.physicalRepository().equals(repository)
                || !scoped) {
            throw new CiAutofixConflictException("CI Autofix agent task does not match the run");
        }
        return task;
    }

    WorktreeSnapshot inspectWorktree(AgentTask task, CiAutofixRun run)
    {
        TaskWorktree worktree = requireTaskWorktree(task, run);
        return worktreeService.inspect(worktree);
    }

    /** The checkout the run repairs in: a development run's is its task's own, needed before the run has a repair task. */
    TaskWorktree worktree(CiAutofixRun run)
    {
        if (run.scope().parentTaskId().isEmpty()) {
            return requireTaskWorktree(requireOpenTask(run), run);
        }
        TaskWorktree worktree = ownership.parentWorktree(run);
        if (!worktree.workspaceId().equals(run.scope().workspaceId()) || !worktree.physicalRepository().equals(repositoryIdentity(run.scope().physicalRepository()))) {
            throw new CiAutofixConflictException("The development task's checkout does not match the CI Autofix run");
        }
        return worktree;
    }

    WorktreeSnapshot inspectWorktree(CiAutofixRun run)
    {
        return worktreeService.inspect(worktree(run));
    }

    /** The run's checkout from {@code baseSha} to the head it expects to push over. */
    CiWorktreeRange worktreeRange(CiAutofixRun run, String baseSha)
    {
        TaskWorktree worktree = inspectWorktree(run).worktree();
        return new CiWorktreeRange(worktree.canonicalWorktree(), worktree.physicalRepository(), webBaseUrl(run), worktree.generatedBranch(), baseSha, run.expectedRemoteHead());
    }

    WorkspaceRepositoryContext requireWorkspace(CiAutofixRun run)
    {
        WorkspaceRepositoryContext workspace = repositories.requireReadyRepository(run.scope().workspaceId());
        TaskWorktree worktree = worktree(run);
        if (!workspace.monitoredRepository().owner().equalsIgnoreCase(run.scope().pullRequest().owner())
                || !workspace.monitoredRepository().repo().equalsIgnoreCase(run.scope().pullRequest().repo())
                || !workspace.selectedRepository().owner().equalsIgnoreCase(worktree.physicalRepository().owner())
                || !workspace.selectedRepository().repo().equalsIgnoreCase(worktree.physicalRepository().name())
                || (!run.scope().headRepository().fullName().equalsIgnoreCase(run.scope().pullRequest().repoFullName())
                        && !run.scope().headRepository().fullName().equalsIgnoreCase(workspace.selectedRepository().fullName()))) {
            throw new CiAutofixConflictException("Workspace repository routing no longer matches the CI Autofix run");
        }
        return workspace;
    }

    private TaskWorktree requireTaskWorktree(AgentTask task, CiAutofixRun run)
    {
        TaskWorktree worktree = task.taskWorktree().orElseThrow(() -> new CiAutofixConflictException("CI Autofix agent task has no managed worktree"));
        if (!worktree.workspaceId().equals(run.scope().workspaceId())
                || !worktree.physicalRepository().equals(task.repository())
                || !task.id().toString().equals(run.agentTaskId().orElseThrow())
                || run.scope().parentTaskId().filter(parent -> !worktree.taskId().toString().equals(parent)).isPresent()) {
            throw new CiAutofixConflictException("CI Autofix task worktree does not match the run");
        }
        // The repair task's record copies its development task's checkout; the development task's own record is the current one.
        return run.scope().parentTaskId().isPresent() ? worktree(run) : worktree;
    }

    HostingServer server(CiAutofixRun run)
    {
        return WorkspaceException.requireWorkspace(workspaceStore, run.scope().workspaceId()).server();
    }

    URI webBaseUrl(CiAutofixRun run)
    {
        return server(run).webBaseUrl();
    }
}
