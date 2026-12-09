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

import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.app.workspace.WorkspacePaths;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

import static io.github.shiftinglabs.shifting.app.resources.ProcessRoot.Role.AGENT;
import static io.github.shiftinglabs.shifting.app.resources.ProcessRoot.Role.EDITOR;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.condition.OS.MAC;

final class TestResourceProcessService
{
    private static final TaskId OWNER = TaskId.random();
    private static final TaskId OTHER = TaskId.random();
    private static final TaskId REVIEWER = TaskId.random();

    @Test
    void givesChildrenToTheTaskWhoseWorktreeTheyWorkIn(@TempDir Path temporary)
            throws Exception
    {
        WorkspacePaths paths = new WorkspacePaths(temporary.toString());
        Path root = temporary.toRealPath();
        Path owner = worktree(paths, OWNER);
        Path other = worktree(paths, OTHER);
        Map<Long, Optional<Path>> children = ImmutableMap.of(
                11L, Optional.of(owner),
                12L, Optional.of(other.resolve("core/module")),
                13L, Optional.of(root.resolve("ws/repository")),
                14L, Optional.of(Path.of("/tmp")),
                15L, Optional.empty(),
                16L, Optional.of(root.resolve("ws/worktrees/not-a-task")),
                20L, Optional.of(owner));

        assertThat(ResourceProcessService.attribute(ImmutableMap.of(OWNER, 20L), ImmutableMap.of(), root, children)).containsExactlyInAnyOrder(
                new ProcessRoot(20, OWNER.toString(), EDITOR),
                new ProcessRoot(11, OWNER.toString(), AGENT),
                new ProcessRoot(12, OTHER.toString(), AGENT));
    }

    @Test
    void givesABorrowedWorktreesWorkToTheReviewerRunningATurn(@TempDir Path temporary)
            throws Exception
    {
        Path owner = worktree(new WorkspacePaths(temporary.toString()), OWNER);

        assertThat(ResourceProcessService.attribute(ImmutableMap.of(), ImmutableMap.of(OWNER, REVIEWER), temporary.toRealPath(), ImmutableMap.of(11L, Optional.of(owner))))
                .containsExactly(new ProcessRoot(11, REVIEWER.toString(), AGENT));
    }

    // The readers call macOS libproc, which other systems lack; there they find nothing.
    @Test
    @EnabledOnOs(MAC)
    void readsAnotherProcessWorkingDirectory(@TempDir Path temporary)
            throws Exception
    {
        Process sleeper = new ProcessBuilder("sleep", "30").directory(temporary.toFile()).start();
        try {
            assertThat(WorkingDirectories.of(sleeper.pid())).contains(temporary.toRealPath());
        }
        finally {
            sleeper.destroy();
            sleeper.waitFor(5, TimeUnit.SECONDS);
        }
        assertThat(WorkingDirectories.of(Long.MAX_VALUE)).isEmpty();
    }

    // The readers call macOS libproc, which other systems lack; there they find nothing.
    @Test
    @EnabledOnOs(MAC)
    void readsMemoryFootprintsOfThisUsersProcesses()
            throws Exception
    {
        Process sleeper = new ProcessBuilder("sleep", "30").start();
        try {
            Map<Long, Long> footprints = MemoryFootprints.all();
            assertThat(footprints).containsKey(sleeper.pid());
            assertThat(footprints.get(ProcessHandle.current().pid())).isGreaterThan(footprints.get(sleeper.pid())).isGreaterThan(0L);
        }
        finally {
            sleeper.destroy();
            sleeper.waitFor(5, TimeUnit.SECONDS);
        }
    }

    private static Path worktree(WorkspacePaths paths, TaskId task)
            throws Exception
    {
        Files.createDirectories(paths.workspace("ws"));
        Path worktree = paths.canonicalTaskWorktree("ws", task.toString());
        Files.createDirectories(worktree.resolve("core/module"));
        return worktree;
    }
}
