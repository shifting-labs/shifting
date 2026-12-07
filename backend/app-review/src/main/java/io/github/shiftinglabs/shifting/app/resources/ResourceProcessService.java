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
package io.github.shiftinglabs.shifting.app.resources;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TaskWorktree;
import io.github.shiftinglabs.shifting.agent.core.impl.AgentRuntimeRegistry;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.app.review.IdeRuntimeService;
import io.github.shiftinglabs.shifting.app.workspace.WorkspacePaths;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

import static com.google.common.collect.ImmutableMap.toImmutableMap;
import static java.util.Objects.requireNonNull;

/**
 * Finds the processes that work for each task, for the Resources page. A read costs a few in-memory lookups and one
 * system call per child process of this backend, so it never competes with the tasks it reports on.
 */
@Service
public class ResourceProcessService
{
    private final IdeRuntimeService editors;
    private final AgentRuntimeRegistry agents;
    private final AgentTaskStore tasks;
    private final WorkspacePaths workspaces;

    public ResourceProcessService(IdeRuntimeService editors, AgentRuntimeRegistry agents, AgentTaskStore tasks, WorkspacePaths workspaces)
    {
        this.editors = requireNonNull(editors, "editors is null");
        this.agents = requireNonNull(agents, "agents is null");
        this.tasks = requireNonNull(tasks, "tasks is null");
        this.workspaces = requireNonNull(workspaces, "workspaces is null");
    }

    public ResourceProcesses processes()
    {
        // Codex and Claude are started by the agent SDK, which reports no process ids, so they are found as this
        // backend's children working inside a task's worktree.
        Map<Long, Optional<Path>> children;
        try (Stream<ProcessHandle> handles = ProcessHandle.current().children()) {
            children = handles.collect(toImmutableMap(ProcessHandle::pid, child -> WorkingDirectories.of(child.pid()), (first, second) -> first));
        }
        List<ProcessRoot> roots = realRoot()
                .map(root -> attribute(editors.serverProcesses(), borrowers(), root, children))
                .orElseGet(ImmutableList::of);
        return new ResourceProcesses(ProcessHandle.current().pid(), roots);
    }

    /** Each readable process's memory footprint by process id, for the This Mac tab's per-app memory. */
    public Map<Long, Long> footprints()
    {
        return MemoryFootprints.all();
    }

    /**
     * Gives each editor server to its task, and each other child working in a task's worktree to that task, or to the
     * reviewer that borrows the worktree while it runs a turn and the owner does not.
     */
    static List<ProcessRoot> attribute(Map<TaskId, Long> servers, Map<TaskId, TaskId> borrowers, Path realRoot, Map<Long, Optional<Path>> children)
    {
        ImmutableList.Builder<ProcessRoot> roots = ImmutableList.builder();
        servers.forEach((task, pid) -> roots.add(new ProcessRoot(pid, task.toString(), ProcessRoot.Role.EDITOR)));
        children.forEach((pid, directory) -> {
            if (servers.containsValue(pid)) {
                return;
            }
            directory.flatMap(path -> worktreeOwner(realRoot, path))
                    .map(owner -> borrowers.getOrDefault(owner, owner))
                    .ifPresent(task -> roots.add(new ProcessRoot(pid, task.toString(), ProcessRoot.Role.AGENT)));
        });
        return roots.build();
    }

    private static Optional<TaskId> worktreeOwner(Path realRoot, Path directory)
    {
        if (!directory.startsWith(realRoot)) {
            return Optional.empty();
        }
        // Worktrees sit at <root>/<workspace>/worktrees/<task>, as WorkspacePaths lays them out.
        Path relative = realRoot.relativize(directory);
        if (relative.getNameCount() < 3 || !relative.getName(1).toString().equals("worktrees")) {
            return Optional.empty();
        }
        try {
            return Optional.of(TaskId.valueOf(relative.getName(2).toString()));
        }
        catch (IllegalArgumentException notATask) {
            return Optional.empty();
        }
    }

    private Map<TaskId, TaskId> borrowers()
    {
        Set<TaskId> running = agents.tasksWithRunningTurns();
        ImmutableMap.Builder<TaskId, TaskId> borrowers = ImmutableMap.builder();
        for (TaskId taskId : running) {
            tasks.find(taskId).flatMap(AgentTask::taskWorktree).map(TaskWorktree::taskId)
                    .filter(owner -> !owner.equals(taskId) && !running.contains(owner))
                    .ifPresent(owner -> borrowers.put(owner, taskId));
        }
        return borrowers.buildKeepingLast();
    }

    private Optional<Path> realRoot()
    {
        try {
            return Optional.of(workspaces.root().toRealPath());
        }
        catch (IOException missing) {
            return Optional.empty();
        }
    }
}
