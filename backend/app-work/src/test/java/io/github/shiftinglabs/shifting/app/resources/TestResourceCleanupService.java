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
import com.google.common.io.MoreFiles;
import com.google.common.io.RecursiveDeleteOption;
import io.github.shiftinglabs.shifting.agent.core.AgentCompletionService;
import io.github.shiftinglabs.shifting.agent.core.AgentConflictException;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskDefaults;
import io.github.shiftinglabs.shifting.agent.core.RepositoryIdentity;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TaskWorktree;
import io.github.shiftinglabs.shifting.agent.core.TitleSource;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.AgentPermissionPolicy;
import io.github.shiftinglabs.shifting.app.git.command.GitCommandRunner;
import io.github.shiftinglabs.shifting.app.review.IdeRuntimeService;
import io.github.shiftinglabs.shifting.app.workspace.WorkspacePaths;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Optional;

import static io.github.shiftinglabs.shifting.agent.core.AgentTaskFixtures.created;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TestResourceCleanupService
{
    private static final Instant NOW = Instant.parse("2026-12-07T10:00:00Z");

    private final AgentTaskStore tasks = mock(AgentTaskStore.class);
    private final AgentCompletionService completion = mock(AgentCompletionService.class);
    private final IdeRuntimeService editors = mock(IdeRuntimeService.class);
    private final ResourceDiskService disk = mock(ResourceDiskService.class);
    private final GitCommandRunner git = new GitCommandRunner();

    @Test
    void movesAFinishedWorktreeOutThenLetsGitAndTheTaskForgetIt(@TempDir Path temporary)
            throws Exception
    {
        WorkspacePaths paths = new WorkspacePaths(temporary.toString());
        Path repository = Files.createDirectories(paths.repository("ws"));
        git.run(repository, "init", "-q", "-b", "main");
        git.run(repository, "-c", "user.name=Test", "-c", "user.email=test@example.com", "commit", "-q", "--allow-empty", "-m", "Start");
        TaskId taskId = TaskId.random();
        Path folder = paths.worktrees("ws").resolve(taskId.toString());
        git.run(repository, "worktree", "add", "-q", "-b", "shifting/task/" + taskId, folder.toString());
        AgentTask task = task(taskId, folder.toRealPath()).fail("stopped", NOW, NOW.plusSeconds(86_400));
        when(tasks.find(taskId)).thenReturn(Optional.of(task));
        when(tasks.listByWorkspace("ws")).thenReturn(ImmutableList.of(task));
        ResourceCleanupService service = new ResourceCleanupService(tasks, completion, paths, git, editors, disk);

        assertThat(service.prepareWorktreeTrash(taskId)).isEqualTo(folder.toRealPath());
        verify(editors).stopWorktree(task.taskWorktree().orElseThrow());
        assertThatThrownBy(() -> service.worktreeTrashed(taskId)).isInstanceOf(AgentConflictException.class).hasMessageContaining("still on disk");
        verify(completion, never()).cleanupWorktree(taskId);

        MoreFiles.deleteRecursively(folder, RecursiveDeleteOption.ALLOW_INSECURE);
        service.worktreeTrashed(taskId);

        verify(completion).cleanupWorktree(taskId);
        verify(disk).invalidate();
        assertThat(git.run(repository, "worktree", "list", "--porcelain").output()).doesNotContain(taskId.toString());
        assertThat(git.run(repository, "rev-parse", "--verify", "shifting/task/" + taskId).successful()).isTrue();
    }

    @Test
    void refusesOpenTasksAndWorktreesAReviewStillUses(@TempDir Path temporary)
            throws Exception
    {
        TaskId taskId = TaskId.random();
        Path folder = Files.createDirectories(temporary.resolve("ws/worktrees").resolve(taskId.toString()));
        AgentTask open = task(taskId, folder);
        when(tasks.find(taskId)).thenReturn(Optional.of(open));
        ResourceCleanupService service = new ResourceCleanupService(tasks, completion, new WorkspacePaths(temporary.toString()), git, editors, disk);
        assertThatThrownBy(() -> service.prepareWorktreeTrash(taskId)).isInstanceOf(AgentConflictException.class).hasMessageContaining("finished");

        AgentTask finished = open.fail("stopped", NOW, NOW.plusSeconds(86_400));
        AgentTask reviewer = created(TaskId.random(), false, "Review", TitleSource.USER, new AgentLaneId("claude"), finished.taskWorktree().orElseThrow(),
                AgentTaskDefaults.forPermission(AgentPermissionPolicy.AUTO), NOW);
        when(tasks.find(taskId)).thenReturn(Optional.of(finished));
        when(tasks.listByWorkspace("ws")).thenReturn(ImmutableList.of(finished, reviewer));
        assertThatThrownBy(() -> service.prepareWorktreeTrash(taskId)).isInstanceOf(AgentConflictException.class).hasMessageContaining("review");
        verify(editors, never()).stopWorktree(finished.taskWorktree().orElseThrow());
    }

    @Test
    void clearsEditorDataOfTasksWhoseEditorIsClosed(@TempDir Path temporary)
            throws Exception
    {
        TaskId closed = TaskId.random();
        TaskId editing = TaskId.random();
        Files.createDirectories(temporary.resolve(closed.toString()));
        Files.createDirectories(temporary.resolve(editing.toString()));
        Files.createDirectories(temporary.resolve("not-a-task"));
        when(editors.profiles()).thenReturn(temporary);
        when(editors.clearRebuildableProfileParts(closed)).thenReturn(true);
        when(editors.clearRebuildableProfileParts(editing)).thenReturn(false);
        ResourceCleanupService service = new ResourceCleanupService(tasks, completion, new WorkspacePaths(temporary.toString()), git, editors, disk);

        assertThat(service.clearEditorData()).containsExactly(closed.toString());
        verify(disk).invalidate();
    }

    private static AgentTask task(TaskId taskId, Path folder)
    {
        TaskWorktree worktree = new TaskWorktree(taskId, "ws", RepositoryIdentity.valueOf("acme/project"), folder, "shifting/task/" + taskId, "a".repeat(40));
        return created(taskId, true, "Fix it", TitleSource.USER, new AgentLaneId("claude"), worktree, AgentTaskDefaults.forPermission(AgentPermissionPolicy.AUTO),
                NOW.minusSeconds(3600));
    }
}
