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
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.app.agent.runtime.AgentProperties;
import io.github.shiftinglabs.shifting.app.git.command.GitCommandRunner;
import io.github.shiftinglabs.shifting.app.review.IdeRuntimeService;
import io.github.shiftinglabs.shifting.app.workspace.OldWorkspaceFolder;
import io.github.shiftinglabs.shifting.app.workspace.OldWorkspaceFolderService;
import io.github.shiftinglabs.shifting.app.workspace.WorkspacePaths;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

final class TestResourceDiskService
{
    private static final String TASK = UUID.randomUUID().toString();
    private static final int KB = 1024;

    @Test
    void measuresAWorktreeItsBuildOutputEditorProfilesAndAgentFiles(@TempDir Path temporary)
            throws Exception
    {
        Path worktree = Files.createDirectories(temporary.resolve("worktree"));
        new GitCommandRunner().run(worktree, "init", "-q");
        Files.writeString(worktree.resolve(".gitignore"), "target/\n");
        write(worktree.resolve("src/Main.java"), 16);
        write(worktree.resolve("target/classes/Main.class"), 200);
        write(temporary.resolve("runtime/ide").resolve(TASK).resolve("abc/data/index"), 48);
        write(temporary.resolve("runtime/ide").resolve(TASK).resolve("old/data/index"), 32);
        write(temporary.resolve("runtime").resolve(TASK).resolve("events.jsonl"), 8);

        TaskDisk disk = service(temporary, Clock.systemUTC()).task(TASK, Optional.of(worktree), Optional.of("abc"), ImmutableSet.of());

        assertThat(disk.buildBytes()).isBetween(200L * KB, 220L * KB);
        assertThat(disk.worktreeBytes()).isGreaterThan(disk.buildBytes() + 16 * KB);
        assertThat(disk.editorBytes()).isBetween(48L * KB, 60L * KB);
        assertThat(disk.staleEditorBytes()).isBetween(32L * KB, 44L * KB);
        assertThat(disk.runtimeBytes()).isBetween(8L * KB, 16L * KB);
        assertThat(disk.clearableEditorBytes()).isBetween(32L * KB, 44L * KB);
        assertThat(service(temporary, Clock.systemUTC()).task(TASK, Optional.empty(), Optional.empty(), ImmutableSet.of(TaskId.valueOf(TASK))))
                .satisfies(noWorktree -> {
                    assertThat(noWorktree.worktreeBytes()).isZero();
                    assertThat(noWorktree.editorBytes()).isZero();
                    assertThat(noWorktree.staleEditorBytes()).isGreaterThanOrEqualTo(80L * KB);
                    assertThat(noWorktree.clearableEditorBytes()).isZero();
                });
    }

    @Test
    void measuresInTheBackgroundOnceAndKeepsTheResult(@TempDir Path temporary)
            throws Exception
    {
        write(temporary.resolve("runtime").resolve(TASK).resolve("events.jsonl"), 8);
        write(temporary.resolve("runtime/agent-sdk/state.json"), 24);
        write(temporary.resolve("shifting.db"), 12);
        write(temporary.resolve("shifting.db-wal"), 4);
        ResourceDiskService service = service(temporary, Clock.fixed(Instant.parse("2026-12-07T10:00:00Z"), ZoneOffset.UTC));
        try {
            assertThat(service.disk().measuring()).isTrue();
            ResourceDisk disk = service.disk();
            for (int attempt = 0; disk.measuring() && attempt < 300; attempt++) {
                Thread.sleep(100);
                disk = service.disk();
            }

            assertThat(disk.measuring()).isFalse();
            assertThat(disk.measuredAt()).contains(Instant.parse("2026-12-07T10:00:00Z"));
            assertThat(disk.tasks()).extracting(TaskDisk::taskId).containsExactly(TASK);
            assertThat(disk.databaseBytes()).isEqualTo(16L * KB);
            assertThat(disk.appDataBytes()).isBetween(24L * KB, 32L * KB);
            assertThat(disk.oldFolders()).isEqualTo(1);
            assertThat(disk.oldFolderBytes()).isEqualTo(5000);
            assertThat(disk.freeBytes()).isPositive();
            assertThat(disk.volumeBytes()).isGreaterThanOrEqualTo(disk.freeBytes());
            assertThat(service.disk().measuring()).isFalse();
        }
        finally {
            service.close();
        }
    }

    private static ResourceDiskService service(Path temporary, Clock clock)
    {
        IdeRuntimeService editors = mock(IdeRuntimeService.class);
        when(editors.profiles()).thenReturn(temporary.resolve("runtime/ide"));
        when(editors.serverCommit()).thenReturn(Optional.of("abc"));
        when(editors.rebuildableProfileParts(TaskId.valueOf(TASK))).thenReturn(ImmutableList.of(temporary.resolve("runtime/ide").resolve(TASK).resolve("old")));
        WorkspaceStore workspaces = mock(WorkspaceStore.class);
        when(workspaces.findAll()).thenReturn(ImmutableList.of());
        OldWorkspaceFolderService oldFolders = mock(OldWorkspaceFolderService.class);
        when(oldFolders.list()).thenReturn(ImmutableList.of(new OldWorkspaceFolder("old", temporary.resolve("old").toString(), Optional.empty(), 5000, Instant.EPOCH, 0)));
        AgentProperties properties = new AgentProperties(temporary.resolve("runtime"), Duration.ofHours(1), "test-session", "codex", temporary.resolve("codex"), "claude",
                temporary.resolve("claude"));
        return new ResourceDiskService(mock(AgentTaskStore.class), workspaces, new WorkspacePaths(temporary.resolve("workspaces").toString()), editors, oldFolders,
                new GitCommandRunner(), properties, "jdbc:sqlite:" + temporary.resolve("shifting.db") + "?journal_mode=WAL", clock);
    }

    private static void write(Path file, int kilobytes)
            throws Exception
    {
        Files.createDirectories(file.getParent());
        Files.write(file, new byte[kilobytes * KB]);
    }
}
