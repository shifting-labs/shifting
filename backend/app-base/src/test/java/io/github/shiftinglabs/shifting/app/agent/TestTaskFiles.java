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
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TestTaskFiles
{
    @Test
    void savesTheFileWhereGitNeverSeesIt(@TempDir Path worktree)
            throws Exception
    {
        git(worktree, "init", "-q");
        byte[] log = "npm ERR! 403 Forbidden\nÜnïcode".getBytes(UTF_8);
        byte[] report = {0x25, 0x50, 0x44, 0x46, 0, (byte) 0xFF};
        assertThat(TaskFiles.write(worktree, new TaskFile("run-42.txt", log))).isEqualTo(new SavedTaskFile(".shifting-pages/run-42.txt", log.length));
        assertThat(TaskFiles.write(worktree, new TaskFile("run-42.txt", report)).path()).isEqualTo(".shifting-pages/run-42-2.txt");
        assertThat(TaskFiles.write(worktree, new TaskFile("Report_v1.2.pdf", report)).path()).isEqualTo(".shifting-pages/Report_v1.2.pdf");
        assertThat(TaskFiles.write(worktree, new TaskFile("Report_v1.2.pdf", log)).path()).isEqualTo(".shifting-pages/Report_v1.2-2.pdf");
        assertThat(TaskFiles.write(worktree, new TaskFile("Makefile", log)).path()).isEqualTo(".shifting-pages/Makefile");
        assertThat(TaskFiles.write(worktree, new TaskFile("Makefile", log)).path()).isEqualTo(".shifting-pages/Makefile-2");
        assertThat(Files.readAllBytes(worktree.resolve(".shifting-pages/run-42.txt"))).isEqualTo(log);
        assertThat(Files.readAllBytes(worktree.resolve(".shifting-pages/Report_v1.2.pdf"))).isEqualTo(report);
        assertThat(Files.readString(worktree.resolve(".shifting-pages/.gitignore"))).isEqualTo("*\n");
        assertThat(git(worktree, "status", "--porcelain", "--untracked-files=all")).isEmpty();
    }

    @Test
    void itsOwnRuleTakesThePlaceOfTheRepositorys(@TempDir Path worktree, @TempDir Path elsewhere)
            throws Exception
    {
        git(worktree, "init", "-q");
        Path folder = Files.createDirectory(worktree.resolve(TaskFiles.FOLDER));
        Files.writeString(folder.resolve(".gitignore"), "!*\n");
        Files.writeString(folder.resolve("earlier.txt"), "attached before");
        TaskFiles.write(worktree, new TaskFile("run-42.txt", new byte[1]));
        assertThat(git(worktree, "status", "--porcelain", "--untracked-files=all")).isEmpty();

        Path outside = Files.writeString(elsewhere.resolve("rule"), "!*\n");
        Files.delete(folder.resolve(".gitignore"));
        Files.createSymbolicLink(folder.resolve(".gitignore"), outside);
        TaskFiles.write(worktree, new TaskFile("run-43.txt", new byte[1]));
        assertThat(git(worktree, "status", "--porcelain", "--untracked-files=all")).isEmpty();
        assertThat(outside).hasContent("!*");
    }

    @Test
    void neverFollowsALinkInPlaceOfTheFolder(@TempDir Path worktree, @TempDir Path elsewhere)
            throws IOException
    {
        Files.createSymbolicLink(worktree.resolve(TaskFiles.FOLDER), elsewhere);
        assertThatThrownBy(() -> TaskFiles.write(worktree, new TaskFile("run-42.txt", new byte[1]))).hasMessageContaining("is a link");
        try (Stream<Path> files = Files.list(elsewhere)) {
            assertThat(files).isEmpty();
        }
    }

    @Test
    void refusesNamesThatCouldLeaveTheFolderAndFilesOver20Megabytes()
    {
        for (String name : ImmutableList.of("", "../escape.txt", "a/b.txt", "a\\b.txt", ".gitignore", "..", "Run 42.txt", "name.", "a".repeat(101))) {
            assertThatThrownBy(() -> new TaskFile(name, new byte[1])).as(name).hasMessageContaining("file name");
        }
        assertThatThrownBy(() -> new TaskFile("big.zip", new byte[TaskFile.MAX_BYTES + 1])).hasMessageContaining("20 MB");
        assertThat(new TaskFile("big.zip", new byte[TaskFile.MAX_BYTES]).name()).isEqualTo("big.zip");
    }

    private static String git(Path directory, String... arguments)
            throws IOException, InterruptedException
    {
        String[] command = new String[arguments.length + 1];
        command[0] = "git";
        System.arraycopy(arguments, 0, command, 1, arguments.length);
        Process process = new ProcessBuilder(command).directory(directory.toFile()).redirectErrorStream(true).start();
        String output = new String(process.getInputStream().readAllBytes(), UTF_8);
        assertThat(process.waitFor()).as(output).isZero();
        return output;
    }
}
