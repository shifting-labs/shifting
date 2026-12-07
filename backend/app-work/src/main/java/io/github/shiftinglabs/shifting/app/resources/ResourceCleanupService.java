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
import io.github.shiftinglabs.shifting.agent.core.AgentCompletionService;
import io.github.shiftinglabs.shifting.agent.core.AgentConflictException;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskNotFoundException;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TaskWorktree;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.app.git.command.GitCommandRunner;
import io.github.shiftinglabs.shifting.app.review.IdeRuntimeService;
import io.github.shiftinglabs.shifting.app.workspace.WorkspacePaths;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.util.Objects.requireNonNull;

/**
 * What the Resources page frees on the user's click. A finished task's worktree goes to the Trash in two steps around
 * the desktop app's move, so its uncommitted work stays recoverable; the task then records the removal as cleanup does.
 */
@Service
public class ResourceCleanupService
{
    private final AgentTaskStore tasks;
    private final AgentCompletionService completion;
    private final WorkspacePaths paths;
    private final GitCommandRunner git;
    private final IdeRuntimeService editors;
    private final ResourceDiskService disk;

    public ResourceCleanupService(AgentTaskStore tasks, AgentCompletionService completion, WorkspacePaths paths, GitCommandRunner git, IdeRuntimeService editors,
            ResourceDiskService disk)
    {
        this.tasks = requireNonNull(tasks, "tasks is null");
        this.completion = requireNonNull(completion, "completion is null");
        this.paths = requireNonNull(paths, "paths is null");
        this.git = requireNonNull(git, "git is null");
        this.editors = requireNonNull(editors, "editors is null");
        this.disk = requireNonNull(disk, "disk is null");
    }

    /** Checks a finished task's own worktree may go, stops its editor, and names the folder for the app to move to the Trash. */
    public Path prepareWorktreeTrash(TaskId taskId)
    {
        TaskWorktree worktree = finishedWorktree(taskId);
        boolean borrowed = tasks.listByWorkspace(worktree.workspaceId()).stream()
                .anyMatch(other -> !other.id().equals(taskId) && !other.state().terminal()
                        && other.taskWorktree().map(TaskWorktree::taskId).filter(taskId::equals).isPresent());
        if (borrowed) {
            throw new AgentConflictException("End the review that uses this worktree first");
        }
        if (!Files.isDirectory(worktree.canonicalWorktree(), NOFOLLOW_LINKS)) {
            throw new AgentConflictException("The worktree is no longer on disk");
        }
        editors.stopWorktree(worktree);
        return worktree.canonicalWorktree();
    }

    /** After the app moved the folder to the Trash: Git forgets the worktree, and the task records its removal. The branch stays. */
    public void worktreeTrashed(TaskId taskId)
    {
        TaskWorktree worktree = finishedWorktree(taskId);
        if (!Files.notExists(worktree.canonicalWorktree(), NOFOLLOW_LINKS)) {
            throw new AgentConflictException("The worktree is still on disk");
        }
        GitCommandRunner.Result pruned = git.run(paths.repository(worktree.workspaceId()), "worktree", "prune");
        if (!pruned.successful()) {
            throw new AgentConflictException("Git could not forget the worktree: " + pruned.output().strip());
        }
        completion.cleanupWorktree(taskId);
        disk.invalidate();
    }

    /** Clears the rebuildable editor data of every task whose editor is closed; returns the tasks it cleared. */
    public List<String> clearEditorData()
    {
        List<String> cleared = taskFolders(editors.profiles()).stream()
                .filter(taskId -> editors.clearRebuildableProfileParts(TaskId.valueOf(taskId)))
                .collect(toImmutableList());
        disk.invalidate();
        return cleared;
    }

    public void refreshDisk()
    {
        disk.invalidate();
    }

    private TaskWorktree finishedWorktree(TaskId taskId)
    {
        AgentTask task = tasks.find(taskId).orElseThrow(() -> new AgentTaskNotFoundException(taskId));
        if (!task.state().terminal()) {
            throw new AgentConflictException("Only a finished task's worktree can go to the Trash");
        }
        if (!task.ownsWorktree() || task.worktreeRemovedAt().isPresent() || task.taskWorktree().isEmpty()) {
            throw new AgentConflictException("The task has no worktree of its own");
        }
        return task.taskWorktree().orElseThrow();
    }

    private static List<String> taskFolders(Path directory)
    {
        if (!Files.isDirectory(directory, NOFOLLOW_LINKS)) {
            return ImmutableList.of();
        }
        try (Stream<Path> children = Files.list(directory)) {
            return children.map(child -> child.getFileName().toString()).filter(ResourceCleanupService::isTaskId).collect(toImmutableList());
        }
        catch (IOException unreadable) {
            return ImmutableList.of();
        }
    }

    private static boolean isTaskId(String name)
    {
        try {
            return UUID.fromString(name).toString().equals(name);
        }
        catch (IllegalArgumentException notATask) {
            return false;
        }
    }
}
