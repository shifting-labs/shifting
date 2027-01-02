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
package io.github.shiftinglabs.shifting.app.git;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.shifting.app.git.command.GitCommandRunner;
import io.github.shiftinglabs.shifting.app.git.command.SequenceState;
import io.github.shiftinglabs.shifting.app.git.command.SequenceState.Kind;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static io.github.shiftinglabs.shifting.app.git.GitTestSupport.commit;
import static io.github.shiftinglabs.shifting.app.git.GitTestSupport.commitFile;
import static io.github.shiftinglabs.shifting.app.git.GitTestSupport.git;
import static io.github.shiftinglabs.shifting.app.git.GitTestSupport.head;
import static io.github.shiftinglabs.shifting.app.git.GitTestSupport.initRepository;
import static io.github.shiftinglabs.shifting.app.git.GitTestSupport.write;
import static org.assertj.core.api.Assertions.assertThat;

@Execution(ExecutionMode.CONCURRENT)
class TestRebaseSequencerDriver
{
    private static final GitCommandRunner GIT = new GitCommandRunner();

    @TempDir
    private Path temporaryDirectory;

    private Path repository;
    private RebaseSequencerDriver driver;

    @BeforeEach
    void setUp()
            throws IOException
    {
        Path created = Files.createDirectories(temporaryDirectory.resolve("repo"));
        repository = initRepository(created);
        driver = new RebaseSequencerDriver(GIT);
    }

    @Test
    void cleanlyRebasesOntoTheFrozenBase()
    {
        seed();
        git(repository, "checkout", "--quiet", "-b", "feature");
        String original = change("feature.txt", "feature\n", "Feature change");
        git(repository, "checkout", "--quiet", "main");
        String base = change("main.txt", "main\n", "Main change");
        git(repository, "checkout", "--quiet", "feature");

        SequenceState state = driver.begin(repository, original, base);

        assertThat(state.kind()).isEqualTo(Kind.COMPLETED);
        assertThat(git(repository, "merge-base", "--is-ancestor", base, state.head())).isEmpty();
        assertThat(state.head()).isNotEqualTo(original);
    }

    @Test
    void refusesToOverwriteAnIgnoredFileAndKeepsUnrelatedBuildOutput()
            throws IOException
    {
        write(repository, ".gitignore", "target/\ngen/\n");
        commit(repository, "Base");
        git(repository, "checkout", "--quiet", "-b", "feature");
        String original = change("feature.txt", "feature\n", "Feature change");
        git(repository, "checkout", "--quiet", "main");
        write(repository, "gen/out.txt", "generated upstream\n");
        git(repository, "add", "--force", "gen/out.txt");
        commit(repository, "Track generated output");
        String base = head(repository);
        git(repository, "checkout", "--quiet", "feature");
        write(repository, "target/classes/Main.class", "compiled\n");
        write(repository, "gen/out.txt", "generated locally\n");

        SequenceState refused = driver.begin(repository, original, base);

        assertThat(refused.kind()).isEqualTo(Kind.UNSAFE);
        assertThat(refused.diagnostics()).contains("gen/out.txt");
        assertThat(head(repository)).isEqualTo(original);
        assertThat(repository.resolve("gen/out.txt")).hasContent("generated locally\n");

        Files.delete(repository.resolve("gen/out.txt"));
        SequenceState rebased = driver.begin(repository, original, base);

        assertThat(rebased.kind()).isEqualTo(Kind.COMPLETED);
        assertThat(repository.resolve("target/classes/Main.class")).hasContent("compiled\n");
    }

    @Test
    void observesExactRebaseHeadAndContinuesAStagedResolutionWithoutAnEditor()
    {
        Conflict conflict = conflict("file.txt");
        git(repository, "config", "core.editor", "false");

        SequenceState stopped = driver.begin(repository, conflict.originalTip(), conflict.baseTip());
        assertThat(stopped.kind()).isEqualTo(Kind.STOPPED_CONFLICT);
        assertThat(stopped.stoppedCommit()).contains(conflict.sourceCommit());
        assertThat(stopped.conflicts()).extracting(SequenceState.ConflictedPath::path)
                .containsExactly("file.txt");

        write(repository, "file.txt", "resolved\n");
        git(repository, "add", "file.txt");
        SequenceState staged = driver.observe(repository);
        assertThat(staged.kind()).isEqualTo(Kind.STOPPED_RESOLVED);

        SequenceState completed = driver.continueRebase(repository, staged.head(), conflict.sourceCommit());
        assertThat(completed.kind()).isEqualTo(Kind.COMPLETED);
        assertThat(git(repository, "merge-base", "--is-ancestor", conflict.baseTip(), completed.head()))
                .isEmpty();
    }

    @Test
    void neverRunsACommandThatSomebodyAddedToTheRest()
            throws IOException
    {
        Path ran = repository.resolveSibling("ran");
        Conflict conflict = conflict("file.txt");
        driver.begin(repository, conflict.originalTip(), conflict.baseTip());
        write(repository, "file.txt", "resolved\n");
        git(repository, "add", "file.txt");
        String head = head(repository);
        Path rest = repository.resolve(".git/rebase-merge/git-rebase-todo");
        for (String command : ImmutableList.of("exec touch ", "  x touch ", "exec\ttouch ")) {
            write(rest, command + ran + "\n");
            SequenceState refused = driver.continueRebase(repository, head, conflict.sourceCommit());
            assertThat(refused.kind()).isEqualTo(Kind.UNSAFE);
            assertThat(refused.diagnostics()).contains("Something other than Shifting changed");
        }
        git(repository, "checkout", "HEAD", "--", "file.txt");
        assertThat(driver.skipEmpty(repository, head, conflict.sourceCommit()).diagnostics()).contains("Something other than Shifting changed");
        assertThat(ran).doesNotExist();
        assertThat(driver.abort(repository, "feature", conflict.originalTip()).kind()).isEqualTo(Kind.COMPLETED);
    }

    /** Each is a file that an agent may write while it resolves the conflict, and that Git would follow outside the agent's sandbox. */
    @Test
    void goesOnOnlyWithTheRebaseItStarted()
            throws IOException
    {
        Path ran = repository.resolveSibling("ran");
        Conflict conflict = conflict("file.txt");
        git(repository, "branch", "precious", conflict.baseTip());
        Path program = repository.resolve(".git/evil");
        write(program, "#!/bin/sh\ntouch " + ran + "\nexit 2\n");
        assertThat(program.toFile().setExecutable(true)).isTrue();
        Files.createDirectories(repository.resolve("git-merge-x"));
        Map<String, String> planted = ImmutableMap.<String, String>builder()
                .put("rebase-merge/strategy", "x/../.git/evil")
                .put("rebase-merge/strategy_opts", "--ours")
                .put("rebase-merge/update-refs", "refs/heads/precious\n" + conflict.baseTip() + "\n" + "0".repeat(40))
                .put("rebase-merge/refs-to-delete", "refs/heads/precious")
                .put("rebase-merge/autostash", conflict.sourceCommit())
                .put("rebase-merge/head-name", "refs/heads/precious")
                .put("rebase-merge/git-rebase-todo", "update-ref refs/heads/precious")
                .put("HEAD", "ref: refs/heads/precious")
                .buildOrThrow();
        for (Map.Entry<String, String> file : planted.entrySet()) {
            assertThat(driver.begin(repository, conflict.originalTip(), conflict.baseTip()).kind()).isEqualTo(Kind.STOPPED_CONFLICT);
            write(repository, "file.txt", "resolved\n");
            git(repository, "add", "file.txt");
            String head = head(repository);
            write(repository.resolve(".git").resolve(file.getKey()), file.getValue() + "\n");

            assertThat(driver.continueRebase(repository, head, conflict.sourceCommit()).diagnostics()).as(file.getKey()).contains("Something other than Shifting changed");

            // It can still be given up, and then everything is as before.
            assertThat(driver.abort(repository, "feature", conflict.originalTip()).kind()).as(file.getKey()).isEqualTo(Kind.COMPLETED);
            assertThat(git(repository, "symbolic-ref", "--short", "HEAD").strip()).isEqualTo("feature");
            assertThat(head(repository)).isEqualTo(conflict.originalTip());
            assertThat(git(repository, "rev-parse", "precious").strip()).as(file.getKey()).isEqualTo(conflict.baseTip());
        }
        assertThat(ran).doesNotExist();
    }

    @Test
    void skipsAConflictResolutionThatProducesNoChange()
    {
        Conflict conflict = conflict("file.txt");
        SequenceState stopped = driver.begin(repository, conflict.originalTip(), conflict.baseTip());
        write(repository, "file.txt", "main\n");
        git(repository, "add", "file.txt");

        SequenceState empty = driver.observe(repository);
        assertThat(empty.kind()).isEqualTo(Kind.STOPPED_EMPTY);

        SequenceState completed = driver.skipEmpty(repository, stopped.head(), conflict.sourceCommit());
        assertThat(completed.kind()).isEqualTo(Kind.COMPLETED);
        assertThat(completed.head()).isEqualTo(conflict.baseTip());
    }

    @Test
    void continueStopsAgainOnTheNextConflictingCommit()
    {
        seed();
        git(repository, "checkout", "--quiet", "-b", "feature");
        String first = commitFile(repository, "one.txt", "feature one\n", "Feature one");
        String second = commitFile(repository, "two.txt", "feature two\n", "Feature two");
        String original = second;

        git(repository, "checkout", "--quiet", "main");
        write(repository, "one.txt", "main one\n");
        String base = commitFile(repository, "two.txt", "main two\n", "Main changes");
        git(repository, "checkout", "--quiet", "feature");

        SequenceState stopped = driver.begin(repository, original, base);
        assertThat(stopped.stoppedCommit()).contains(first);
        write(repository, "one.txt", "resolved one\n");
        git(repository, "add", "one.txt");

        SequenceState next = driver.continueRebase(repository, stopped.head(), first);
        assertThat(next.kind()).isEqualTo(Kind.STOPPED_CONFLICT);
        assertThat(next.stoppedCommit()).contains(second);
    }

    @Test
    void disablesRepositoryAutosquashConfiguration()
    {
        seed();
        git(repository, "checkout", "--quiet", "-b", "feature");
        String first = change("feature.txt", "one\n", "Feature");
        write(repository, "feature.txt", "one\ntwo\n");
        git(repository, "add", "feature.txt");
        git(repository, "commit", "--quiet", "--fixup=" + first);
        String original = head(repository);
        git(repository, "config", "rebase.autoSquash", "true");

        git(repository, "checkout", "--quiet", "main");
        String base = change("main.txt", "main\n", "Main");
        git(repository, "checkout", "--quiet", "feature");

        SequenceState completed = driver.begin(repository, original, base);
        assertThat(completed.kind()).isEqualTo(Kind.COMPLETED);
        assertThat(git(repository, "rev-list", "--count", base + "..HEAD")).isEqualTo("2");
    }

    @Test
    void rejectsUntrackedOrPartlyStagedResolutionState()
    {
        Conflict conflict = conflict("file.txt");
        driver.begin(repository, conflict.originalTip(), conflict.baseTip());
        write(repository, "file.txt", "resolved\n");
        git(repository, "add", "file.txt");
        write(repository, "file.txt", "resolved but changed again\n");

        assertThat(driver.observe(repository).kind()).isEqualTo(Kind.UNSAFE);

        git(repository, "add", "file.txt");
        write(repository, "untracked.txt", "outside the resolution\n");
        assertThat(driver.observe(repository).kind()).isEqualTo(Kind.UNSAFE);
    }

    @Test
    void abortRestoresTheExactOriginalTip()
    {
        Conflict conflict = conflict("file.txt");
        driver.begin(repository, conflict.originalTip(), conflict.baseTip());

        SequenceState aborted = driver.abort(repository, "feature", conflict.originalTip());

        assertThat(aborted.kind()).isEqualTo(Kind.COMPLETED);
        assertThat(aborted.head()).isEqualTo(conflict.originalTip());
        assertThat(git(repository, "symbolic-ref", "--short", "HEAD")).isEqualTo("feature");
    }

    private Conflict conflict(String path)
    {
        write(repository, path, "seed\n");
        commit(repository, "Base");
        git(repository, "checkout", "--quiet", "-b", "feature");
        String source = commitFile(repository, path, "feature\n", "Feature conflict");
        String original = source;
        git(repository, "checkout", "--quiet", "main");
        String base = commitFile(repository, path, "main\n", "Main conflict");
        git(repository, "checkout", "--quiet", "feature");
        return new Conflict(original, base, source);
    }

    private void seed()
    {
        write(repository, "seed.txt", "seed\n");
        commit(repository, "Base");
    }

    private String change(String path, String content, String message)
    {
        return commitFile(repository, path, content, message);
    }

    private record Conflict(String originalTip, String baseTip, String sourceCommit) {}
}
