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

import com.google.common.base.Strings;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TestTaskPageFiles
{
    @Test
    void savesThePageWhereGitNeverSeesIt(@TempDir Path worktree)
            throws Exception
    {
        git(worktree, "init", "-q");
        PageFile first = TaskPageFiles.write(worktree, new PageText("run-42.txt", "npm ERR! 403 Forbidden\nÜnïcode"));
        PageFile second = TaskPageFiles.write(worktree, new PageText("run-42.txt", "again"));
        assertThat(first).isEqualTo(new PageFile(".shifting-pages/run-42.txt", "npm ERR! 403 Forbidden\nÜnïcode".getBytes(UTF_8).length));
        assertThat(second.path()).isEqualTo(".shifting-pages/run-42-2.txt");
        assertThat(Files.readString(worktree.resolve(first.path()))).isEqualTo("npm ERR! 403 Forbidden\nÜnïcode");
        assertThat(Files.readString(worktree.resolve(".shifting-pages/.gitignore"))).isEqualTo("*\n");
        assertThat(git(worktree, "status", "--porcelain", "--untracked-files=all")).isEmpty();
    }

    @Test
    void neverFollowsALinkInPlaceOfTheFolder(@TempDir Path worktree, @TempDir Path elsewhere)
            throws IOException
    {
        Files.createSymbolicLink(worktree.resolve(TaskPageFiles.FOLDER), elsewhere);
        assertThatThrownBy(() -> TaskPageFiles.write(worktree, new PageText("run-42.txt", "text"))).hasMessageContaining("is a link");
        try (Stream<Path> files = Files.list(elsewhere)) {
            assertThat(files).isEmpty();
        }
    }

    @Test
    void refusesOddNamesAndTextOver20Megabytes()
    {
        assertThatThrownBy(() -> new PageText("../escape.txt", "text")).hasMessageContaining("file name");
        assertThatThrownBy(() -> new PageText("Run 42.txt", "text")).hasMessageContaining("file name");
        assertThatThrownBy(() -> new PageText("run-42.md", "text")).hasMessageContaining("file name");
        assertThatThrownBy(() -> new PageText("big.txt", Strings.repeat("a", PageText.MAX_BYTES + 1))).hasMessageContaining("20 MB");
        assertThat(new PageText("big.txt", Strings.repeat("a", PageText.MAX_BYTES)).name()).isEqualTo("big.txt");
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
