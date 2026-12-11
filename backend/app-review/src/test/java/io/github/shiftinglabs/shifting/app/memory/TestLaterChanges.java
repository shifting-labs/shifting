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
package io.github.shiftinglabs.shifting.app.memory;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.app.git.command.GitCommandRunner;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubHarvestClient.PullDiscussion;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubHarvestClient.ReviewThread;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubHarvestClient.ThreadAnchor;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static io.github.shiftinglabs.shifting.app.memory.MemoryFixtures.NOW;
import static org.assertj.core.api.Assertions.assertThat;

class TestLaterChanges
{
    private final GitCommandRunner git = new GitCommandRunner();
    private final LaterChanges changes = new LaterChanges(git);

    @TempDir
    private Path repository;

    @Test
    void readsThePullRequestsFilesThatChangedAfterACommentAndTheHunksAtItsLines()
            throws IOException
    {
        git.run(repository, "init", "-q");
        write("A.java", IntStream.rangeClosed(1, 10).mapToObj(line -> "line " + line).collect(Collectors.joining("\n", "", "\n")));
        write("B.java", "class B {}\n");
        commit("Base");
        // The pull request's first head, where the maintainer commented.
        write("A.java", Files.readString(repository.resolve("A.java")).replace("line 5\n", "line five\n"));
        write("C.java", "class C {}\n");
        String commented = commit("First head");
        // The author's answer: next to the commented line, far below it, and a new test. B.java stands for a newer base merged in.
        write("A.java", Files.readString(repository.resolve("A.java")).replace("line 6\n", "line six\n").replace("line 10\n", "line ten\n"));
        write("TestA.java", "class TestA\n{\n}\n");
        write("B.java", "class B { int merged; }\n");
        String last = commit("Last head");

        PullDiscussion merged = discussion(true, last, ImmutableList.of(
                thread("near", "A.java", commented, 5), thread("far", "A.java", commented, 2), thread("untouched", "C.java", commented, 1),
                thread("latest", "A.java", last, 5), thread("gone", "A.java", "f".repeat(40), 5), thread("unasked", "A.java", commented, 5)));
        PullDiscussion closed = discussion(false, last, ImmutableList.of(thread("closed", "A.java", commented, 5)));

        Map<String, String> read = changes.read(repository, "origin", ImmutableList.of(merged, closed),
                ImmutableSet.of("near", "far", "untouched", "latest", "gone", "closed"));

        assertThat(read).containsOnlyKeys("near", "far", "untouched", "latest");
        assertThat(read.get("near")).startsWith("Changed after this comment: A.java +2 -2, TestA.java +3 -0.\nAt the commented lines:\n@@ -6 +6 @@")
                .contains("-line 6\n+line six").doesNotContain("line ten").doesNotContain("B.java");
        assertThat(read.get("far")).isEqualTo("Changed after this comment: A.java +2 -2, TestA.java +3 -0.\nThe commented lines did not change.");
        assertThat(read.get("untouched")).isEqualTo("Changed after this comment: A.java +2 -2, TestA.java +3 -0.\nThe commented file did not change.");
        assertThat(read.get("latest")).isEqualTo("No commits after this comment.");
    }

    private static PullDiscussion discussion(boolean merged, String last, List<ReviewThread> threads)
    {
        return new PullDiscussion(7, "Pull 7", "https://github.com/owner/repository/pull/7", merged, NOW, Optional.of(last),
                ImmutableList.of("A.java", "C.java", "TestA.java"), threads, ImmutableList.of(), ImmutableList.of());
    }

    private static ReviewThread thread(String id, String path, String commit, int line)
    {
        return new ReviewThread(id, false, false, Optional.of(path), Optional.of(new ThreadAnchor(commit, "RIGHT", Optional.empty(), Optional.of(line))),
                ImmutableList.of());
    }

    private void write(String path, String text)
            throws IOException
    {
        Files.writeString(repository.resolve(path), text);
    }

    private String commit(String message)
    {
        git.run(repository, "add", "-A");
        assertThat(git.run(repository, ImmutableList.of("-c", "user.name=Test", "-c", "user.email=test@example.com", "commit", "-q", "-m", message)).successful()).isTrue();
        return git.run(repository, "rev-parse", "HEAD").output().strip();
    }
}
