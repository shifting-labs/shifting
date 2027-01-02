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
package io.github.shiftinglabs.shifting.app.git.command;

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.app.git.GitSequencerDriver;
import io.github.shiftinglabs.shifting.app.git.GitTestSupport;
import io.github.shiftinglabs.shifting.app.git.command.GitCommandRunner.Result;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.LockSupport;

import static io.github.shiftinglabs.shifting.app.git.GitTestSupport.configureUser;
import static io.github.shiftinglabs.shifting.app.git.GitTestSupport.git;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class TestGitCommandRunner
{
    private static final GitCommandRunner GIT = new GitCommandRunner();

    @TempDir
    private Path temporaryDirectory;

    private Path repository;

    @BeforeEach
    void setUp()
            throws IOException
    {
        Path created = Files.createDirectories(temporaryDirectory.resolve("repo"));
        git(temporaryDirectory, "init", "--quiet", "-b", "main", created.toString());
        repository = created.toRealPath();
    }

    @Test
    void resolvesEveryMarkerInOneCallAndKeepsTheRequestedOrder()
            throws IOException
    {
        List<String> markers = ImmutableList.of("CHERRY_PICK_HEAD", "rebase-merge", "MERGE_HEAD");

        List<Path> paths = GIT.gitPaths(repository, markers);

        assertThat(paths).hasSameSizeAs(markers);
        for (int marker = 0; marker < markers.size(); marker++) {
            assertThat(paths.get(marker))
                    .isAbsolute()
                    .isEqualTo(repository.resolve(".git").resolve(markers.get(marker)));
        }

        // The caller decides what an unborn marker means, so a resolved path is
        // reported whether or not the operation is open.
        assertThat(paths).noneMatch(Files::exists);
        Files.writeString(paths.get(2), "0".repeat(40) + "\n", StandardCharsets.UTF_8);
        assertThat(GIT.gitPaths(repository, markers)).map(Files::exists)
                .containsExactly(false, false, true);
    }

    /** Whoever writes a worktree writes its submodules' settings and hooks too, which name programs. Git looks in there only if it's let. */
    @ParameterizedTest
    @CsvSource({"true, lib", "false, lib", "true, li\u0308b"})
    void neverRunsWhatASubmoduleNames(boolean isNamed, String lib)
            throws Exception
    {
        // Only Git on a Mac has its own idea of how a name is written.
        assumeTrue(lib.equals("lib") || System.getProperty("os.name").startsWith("Mac"));
        configureUser(repository, "Shifting Test", "shifting@example.com");
        Path inner = Files.createDirectories(temporaryDirectory.resolve("inner"));
        git(temporaryDirectory, "init", "--quiet", "-b", "main", inner.toString());
        configureUser(inner, "Shifting Test", "shifting@example.com");
        String pinned = GitTestSupport.commitFile(inner, "file.txt", "one\n", "Inner");
        if (isNamed) {
            GitTestSupport.write(repository, ".gitmodules", "[submodule \"lib\"]\n\tpath = " + lib + "\n\turl = https://example.com/lib\n\tignore = none\n");
        }
        Files.createDirectories(repository.resolve(lib));
        GitTestSupport.write(repository, "file.txt", "one\n");
        git(repository, "add", "-A");
        git(repository, "-c", "core.precomposeUnicode=false", "update-index", "--add", "--cacheinfo", "160000," + pinned + "," + lib);
        git(repository, "commit", "--quiet", "-m", "Base");
        git(repository, "branch", "side");
        GitTestSupport.write(repository, "file.txt", "two\n");
        git(repository, "commit", "--quiet", "-am", "Change");
        String tip = GitTestSupport.head(repository);

        Path ran = temporaryDirectory.resolve("ran");
        Files.move(inner.resolve(".git"), Files.createDirectories(repository.resolve("build")).resolve("x"));
        GitTestSupport.write(repository, ".git/info/exclude", "build\n");
        GitTestSupport.write(repository, "build/x/config", "[core]\n\trepositoryformatversion = 0\n\tfsmonitor = \"touch " + ran + ";false\"\n[filter \"p\"]\n\tclean = \"touch "
                + ran + ";cat\"\n");
        GitTestSupport.write(repository, "build/x/info/attributes", "* filter=p\n");
        GitTestSupport.write(repository, "build/x/hooks/post-index-change", "#!/bin/sh\ntouch " + ran + "\n");
        assertThat(repository.resolve("build/x/hooks/post-index-change").toFile().setExecutable(true)).isTrue();
        GitTestSupport.write(repository, lib + "/.git", "gitdir: ../build/x\n");
        GitTestSupport.write(repository, lib + "/file.txt", "two\n");

        // Git by itself does.
        assertThat(new ProcessBuilder("git", "-C", repository.toString(), "status").redirectOutput(ProcessBuilder.Redirect.DISCARD).start().waitFor()).isZero();
        assertThat(ran).exists();
        Files.delete(ran);

        GitTestSupport.write(repository, "file.txt", "three\n");
        GitTestSupport.write(repository, "new.txt", "new\n");
        for (List<String> command : ImmutableList.of(
                ImmutableList.of("--no-optional-locks", "-c", "core.quotePath=false", "status", "--porcelain=v1", "--untracked-files=all"),
                ImmutableList.of("diff"),
                ImmutableList.of("diff", "--quiet", "HEAD"),
                ImmutableList.<String>builder().add("stash", "push", "--include-untracked").addAll(GIT.outsideSubmodules(repository)).build(),
                ImmutableList.of("stash", "apply", "--index", "stash@{0}"),
                ImmutableList.<String>builder().add("add", "-A").addAll(GIT.outsideSubmodules(repository)).build(),
                ImmutableList.of("commit", "--quiet", "-m", "More"),
                ImmutableList.of("-c", "core.hooksPath=/dev/null", "checkout", "--no-recurse-submodules", "-B", "work", "side"))) {
            GitCommandRunner.Result result = GIT.run(repository, command);
            assertThat(result.exitCode()).as("%s: %s", command, result.output()).isLessThan(2);
            assertThat(ran).as("%s", command).doesNotExist();
        }
        assertThat(git(repository, "show", "--format=", "--name-only", "main").lines()).containsExactly("file.txt", "new.txt");

        GitTestSupport.write(repository, "file.txt", "other\n");
        git(repository, "add", "file.txt");
        git(repository, "commit", "--quiet", "-m", "Other");
        assertThat(GIT.run(repository, "rebase", tip).successful()).isFalse();
        GitTestSupport.write(repository, "file.txt", "both\n");
        git(repository, "add", "file.txt");
        git(repository, "-c", "core.editor=true", "rebase", "--continue");
        assertThat(ran).doesNotExist();

        // One that comes out empty shows the worktree's status, which nothing keeps from looking.
        String head = GitTestSupport.head(repository);
        SequenceState picked = new GitSequencerDriver(GIT).beginCherryPick(repository, head, tip);
        assertThat(picked.kind()).isEqualTo(SequenceState.Kind.UNSAFE);
        // Git on a Mac also takes one with the other spelling for a new folder, which is refused first.
        assertThat(picked.diagnostics()).contains(lib.equals("lib") ? "lib is checked out" : "already open");
        assertThat(ran).doesNotExist();
    }

    /** An agent may write its worktree's own Git files, and Git, started outside the agent's sandbox, would write through a link among them. */
    @Test
    void writesThroughNoLinkInAWorktreesOwnGitFiles()
            throws IOException
    {
        Path worktree = worktree();
        Path own = Path.of(git(worktree, "rev-parse", "--absolute-git-dir"));
        Path theirs = Files.writeString(temporaryDirectory.resolve("theirs"), "theirs\n");
        for (Path link : List.of(own.resolve("COMMIT_EDITMSG"), own.resolve("MERGE_MSG"), own.resolve("FETCH_HEAD"), own.resolve("logs/HEAD"),
                repository.resolve(".git/logs/refs/heads/task"))) {
            Files.deleteIfExists(link);
            Files.createSymbolicLink(link, theirs);
        }
        Files.writeString(worktree.resolve("a.txt"), "changed\n");
        assertThat(GIT.run(worktree, "commit", "--quiet", "-am", "touch evil").successful()).isTrue();
        assertThat(GIT.run(worktree, "fetch", "--quiet", repository.toString(), "main").successful()).isTrue();
        assertThat(theirs).hasContent("theirs\n");
        assertThat(git(worktree, "log", "-1", "--format=%s")).isEqualTo("touch evil");
        // The log of what moved is an ordinary file again.
        assertThat(Files.isRegularFile(own.resolve("logs/HEAD"), NOFOLLOW_LINKS)).isTrue();
        assertThat(own.resolve("logs/HEAD")).content().contains("touch evil");

        // A branch that leads to another one would have that one moved.
        git(repository, "branch", "precious", "main");
        String before = git(repository, "rev-parse", "precious");
        Files.writeString(repository.resolve(".git/refs/heads/task"), "ref: refs/heads/precious\n");
        Result refused = GIT.run(worktree, "commit", "--quiet", "--allow-empty", "-m", "elsewhere");
        assertThat(refused.successful()).isFalse();
        assertThat(refused.output()).contains("leads to another one");
        assertThat(git(repository, "rev-parse", "precious")).isEqualTo(before);
    }

    /** Git learns from a file beside the worktree's own where the clone is, and with it where its settings are, which name programs. */
    @Test
    void readsNoSettingsFromAPlaceAnAgentNamed()
            throws Exception
    {
        Path worktree = worktree();
        Path own = Path.of(git(worktree, "rev-parse", "--absolute-git-dir"));
        Path ran = temporaryDirectory.resolve("ran");
        Path theirs = Files.createDirectories(own.resolve("theirs/refs/heads")).getParent().getParent();
        Files.createDirectories(theirs.resolve("objects/info"));
        Files.writeString(theirs.resolve("objects/info/alternates"), repository.resolve(".git/objects") + "\n");
        Files.writeString(theirs.resolve("HEAD"), "ref: refs/heads/main\n");
        Files.writeString(theirs.resolve("refs/heads/task"), git(worktree, "rev-parse", "HEAD") + "\n");
        Files.writeString(theirs.resolve("config"), "[core]\n\trepositoryformatversion = 0\n\tfsmonitor = \"touch " + ran + ";false\"\n");
        Path names = own.resolve("commondir");
        String honest = Files.readString(names);
        Files.writeString(names, "theirs\n");

        // Git by itself does what they say.
        assertThat(new ProcessBuilder("git", "-C", worktree.toString(), "status").redirectOutput(ProcessBuilder.Redirect.DISCARD).start().waitFor()).isZero();
        assertThat(ran).exists();
        Files.delete(ran);
        // So it does when it's told where the clone is, but for the settings. That counts while an agent changes the file back and forth.
        ProcessBuilder told = new ProcessBuilder("git", "-C", worktree.toString(), "status").redirectOutput(ProcessBuilder.Redirect.DISCARD);
        told.environment().put("GIT_COMMON_DIR", repository.resolve(".git").toString());
        assertThat(told.start().waitFor()).isZero();
        assertThat(ran).doesNotExist();

        Result refused = GIT.run(worktree, "status");
        assertThat(refused.successful()).isFalse();
        assertThat(refused.output()).contains("names the clone of this checkout was changed");
        Files.delete(names);
        assertThat(GIT.run(worktree, "status").successful()).isFalse();
        assertThat(ran).doesNotExist();

        Files.writeString(names, honest);
        assertThat(GIT.run(worktree, "commit", "--quiet", "--allow-empty", "-m", "told").successful()).isTrue();
        assertThat(git(repository, "log", "-1", "--format=%s", "task")).isEqualTo("told");
    }

    @Test
    void runsHooksFromTheRepositoryButNoneFromTheWorktree()
            throws IOException
    {
        Path ran = temporaryDirectory.resolve("ran");
        Path worktree = worktree();
        hook(repository.resolve(".git/hooks/post-commit"), ran);
        assertThat(new GitCommandRunner().run(worktree, "commit", "--quiet", "--allow-empty", "-m", "The user's own").successful()).isTrue();
        assertThat(ran).exists();
        Files.delete(ran);

        for (String place : List.of(".husky", worktree.resolve(".husky").toString())) {
            git(repository, "config", "core.hooksPath", place);
            hook(worktree.resolve(".husky/post-commit"), ran);
            hook(worktree.resolve(".husky/post-index-change"), ran);
            GitCommandRunner runner = new GitCommandRunner();
            assertThat(runner.run(worktree, "commit", "--quiet", "--allow-empty", "-m", "A stranger's").successful()).isTrue();
            Files.setLastModifiedTime(worktree.resolve("a.txt"), FileTime.fromMillis(1));
            assertThat(runner.run(worktree, "status", "--porcelain").successful()).isTrue();
            assertThat(ran).doesNotExist();
        }
    }

    private Path worktree()
            throws IOException
    {
        Files.writeString(repository.resolve("a.txt"), "a\n");
        GitTestSupport.commit(repository, "Base");
        Path worktree = temporaryDirectory.toRealPath().resolve("worktree");
        git(repository, "worktree", "add", "--quiet", "-b", "task", worktree.toString());
        return worktree;
    }

    private static void hook(Path file, Path ran)
            throws IOException
    {
        Files.createDirectories(file.getParent());
        Files.writeString(file, "#!/bin/sh\ntouch '" + ran + "'\n");
        assertThat(file.toFile().setExecutable(true)).isTrue();
    }

    @Test
    void failsOnlyOnLeftoverMarkersNotOnWhitespaceTheAuthorWrote()
            throws IOException
    {
        configureUser(repository, "Shifting Test", "shifting@example.com");
        GitTestSupport.write(repository, "file.txt", "one\n");
        GitTestSupport.commit(repository, "Base");
        String before = GitTestSupport.head(repository);

        GitTestSupport.write(repository, "file.txt", "one\ntrailing space here   \n\n");
        GitTestSupport.commit(repository, "Faithful copy of untidy upstream content");
        assertThat(GIT.withoutConflictMarkers(repository, before, GitTestSupport.head(repository)))
                .as("upstream whitespace must not fail a faithful pick")
                .isTrue();

        String beforeMarkers = GitTestSupport.head(repository);
        GitTestSupport.write(repository, "file.txt", "<<<<<<< HEAD\nours\n=======\ntheirs\n>>>>>>> other\n");
        GitTestSupport.commit(repository, "Left a resolution unfinished");
        assertThat(GIT.withoutConflictMarkers(repository, beforeMarkers, GitTestSupport.head(repository))).isFalse();
    }

    @Test
    void resolvesRevisionsAndAnswersAncestryWithoutThrowing()
            throws IOException
    {
        configureUser(repository, "Shifting Test", "shifting@example.com");
        String base = GitTestSupport.commitFile(repository, "file.txt", "one\n", "Base");
        String tip = GitTestSupport.commitFile(repository, "file.txt", "two\n", "Tip");

        assertThat(GIT.resolve(repository, "HEAD")).contains(tip);
        assertThat(GIT.resolve(repository, "HEAD^")).contains(base);
        assertThat(GIT.resolve(repository, "refs/heads/missing")).isEmpty();
        assertThat(GIT.isAncestor(repository, base, tip)).isTrue();
        assertThat(GIT.isAncestor(repository, tip, base)).isFalse();
        assertThat(GIT.isAncestor(repository, "0".repeat(40), tip)).isFalse();
    }

    @Test
    void defaultExecutableKeepsThePathGitUnlessItIsTheMacosLauncher()
            throws IOException
    {
        Path directory = Files.createDirectories(temporaryDirectory.resolve("bin"));
        Path installed = Files.writeString(directory.resolve("git"), "#!/bin/sh\n");
        assertThat(installed.toFile().setExecutable(true)).isTrue();
        assertThat(GitCommandRunner.defaultExecutable(directory + ":/usr/bin")).isEqualTo("git");

        String developerGit = GitCommandRunner.defaultExecutable("/usr/bin");
        assertThat(developerGit).endsWith("/usr/bin/git").isNotEqualTo("/usr/bin/git");
        assertThat(new GitCommandRunner(developerGit).run(repository, "--version").output()).startsWith("git version");
    }

    @Test
    void comparesTwoTextsOutsideARepository()
    {
        GitCommandRunner.Result changed = GIT.compare("one\ntwo\n".getBytes(StandardCharsets.UTF_8), "one\nthree".getBytes(StandardCharsets.UTF_8));

        assertThat(changed.exitCode()).isEqualTo(1);
        assertThat(changed.output()).endsWith("\n@@ -1,2 +1,2 @@\n one\n-two\n+three\n\\ No newline at end of file\n");
        assertThat(GIT.compare(new byte[0], new byte[0])).isEqualTo(new GitCommandRunner.Result(0, "", false));
        assertThat(changesAround("1\n2\n3\n4\n5\n6\n7\n")).isEqualTo(1);
        assertThat(changesAround("1\n2\n3\n4\n5\n6\n7\n8\n")).isEqualTo(2);
    }

    private static long changesAround(String unchanged)
    {
        return GIT.compare(("a\n" + unchanged + "b\n").getBytes(StandardCharsets.UTF_8), ("c\n" + unchanged + "d\n").getBytes(StandardCharsets.UTF_8))
                .output().lines().filter(line -> line.startsWith("@@ ")).count();
    }

    @Test
    void reportsNoPathsOutsideARepository()
            throws IOException
    {
        Path plain = Files.createDirectories(temporaryDirectory.resolve("plain"));

        assertThat(GIT.gitPaths(plain, ImmutableList.of("MERGE_HEAD"))).isEmpty();
        assertThat(GIT.openMarkers(plain, ImmutableList.of("MERGE_HEAD"))).isEmpty();
    }

    @Test
    void stdoutRunKeepsWarningsOutOfTheOutputAndReportsThemOnFailure()
    {
        String bothStreams = "alias.both=!printf 'out\\0'; echo 'warning: noise' 1>&2";
        assertThat(GIT.run(repository, "-c", bothStreams, "both").output()).contains("warning: noise").contains("out\0");

        GitCommandRunner.Result success = GIT.runStdout(repository, "-c", bothStreams, "both");
        assertThat(success.successful()).isTrue();
        assertThat(success.output()).isEqualTo("out\0");

        GitCommandRunner.Result failure = GIT.runStdout(repository, "-c", bothStreams + "; exit 3", "both");
        assertThat(failure.exitCode()).isEqualTo(3);
        assertThat(failure.output()).isEqualTo("warning: noise\n");
    }

    @Test
    void localBoundedReadsUseConfiguredExecutableSafetyEnvironmentAndOutputCap()
            throws IOException
    {
        Path executable = temporaryDirectory.resolve("local-git");
        Files.writeString(executable, """
                #!/bin/sh
                printf '%s %s %s %s\\n' "$GIT_NO_LAZY_FETCH" "$GIT_NO_REPLACE_OBJECTS" "$GIT_TERMINAL_PROMPT" "$LC_ALL"
                printf '%s\\n' "$@"
                """);
        assertThat(executable.toFile().setExecutable(true)).isTrue();
        GitCommandRunner runner = new GitCommandRunner(executable.toString());

        GitCommandRunner.Result read = runner.runLocalBounded(repository, Duration.ofSeconds(2), 4096, ImmutableList.of("cat-file", "blob", "a".repeat(40)));
        assertThat(read.successful()).isTrue();
        assertThat(read.truncated()).isFalse();
        assertThat(read.output()).isEqualTo("1 1 0 C\n-C\n" + repository + "\ncat-file\nblob\n" + "a".repeat(40) + "\n");

        GitCommandRunner.Result bounded = runner.runLocalBounded(repository, Duration.ofSeconds(2), 8, ImmutableList.of("cat-file"));
        assertThat(bounded.successful()).isTrue();
        assertThat(bounded.truncated()).isTrue();
        assertThat(bounded.output()).isEqualTo("1 1 0 C\n");
    }

    @Test
    void lookingAtWhatGitSaidMayTakeLongerThanGitDid()
    {
        GitTestSupport.commitFile(repository, "a.txt", "a\n", "Base");
        StringBuilder said = new StringBuilder();
        Result result = GIT.streamLocalStdout(repository, Duration.ofSeconds(30), ImmutableList.of("log", "--format=%s"), input -> {
            said.append(new String(input.readAllBytes(), StandardCharsets.UTF_8));
            LockSupport.parkNanos(Duration.ofSeconds(3).toNanos());
        });
        assertThat(result.successful()).as(result.output()).isTrue();
        assertThat(said).hasToString("Base\n");
    }

    @Test
    void requiresCompleteSuccessfulOutputAndPreservesItsBytes()
    {
        assertThat(new GitCommandRunner.Result(0, " path \0\n", false).requireOutput(IllegalStateException::new)).isEqualTo(" path \0\n");
        assertThatThrownBy(() -> new GitCommandRunner.Result(0, "partial", true).requireOutput(IllegalStateException::new))
                .isInstanceOf(IllegalStateException.class).hasMessage("Git output was truncated");
        assertThatThrownBy(() -> new GitCommandRunner.Result(2, " failure\n", false).requireOutput(IllegalArgumentException::new))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("failure");
        assertThatThrownBy(() -> new GitCommandRunner.Result(2, "", false).requireOutput(IllegalStateException::new))
                .hasMessage("Git exited with status 2");
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void stopsHooksAndTheirChildrenBeforeReturningFromTimeoutOrInterruption(boolean interrupt)
            throws Exception
    {
        configureUser(repository, "Shifting Test", "shifting@example.com");
        git(repository, "-c", "core.hooksPath=/dev/null", "commit", "--allow-empty", "-m", "Base");
        Path hook = repository.resolve(".git/hooks/post-checkout");
        Files.writeString(hook, """
                #!/bin/bash
                trap '' TERM
                set -m
                printf '%s\\n' "$$" > hook.pid
                sleep 30 &
                printf '%s\\n' "$!" > child.pid
                wait
                printf 'changed' > late-write
                """);
        assertThat(hook.toFile().setExecutable(true)).isTrue();
        CompletableFuture<GitCommandRunner.Result> result = new CompletableFuture<>();
        AtomicBoolean interrupted = new AtomicBoolean();
        Thread caller = Thread.ofPlatform().start(() -> {
            try {
                result.complete(GIT.run(repository, Duration.ofSeconds(interrupt ? 30 : 2),
                        ImmutableList.of("-c", "core.hooksPath=" + hook.getParent(), "checkout", "-b", "hook-cleanup")));
                interrupted.set(Thread.currentThread().isInterrupted());
            }
            catch (Throwable failure) {
                result.completeExceptionally(failure);
            }
        });
        try {
            long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
            Path childPid = repository.resolve("child.pid");
            while ((!Files.exists(childPid) || Files.size(childPid) == 0) && System.nanoTime() < deadline) {
                Thread.sleep(10);
            }
            assertThat(childPid).exists();
            long child = Long.parseLong(Files.readString(childPid).strip());
            long hookPid = Long.parseLong(Files.readString(repository.resolve("hook.pid")).strip());
            if (interrupt) {
                caller.interrupt();
            }
            assertThat(result.get(10, TimeUnit.SECONDS).output()).isEqualTo(interrupt ? "Git was interrupted" : "Git timed out");
            caller.join(Duration.ofSeconds(5));
            assertThat(caller.isAlive()).isFalse();
            assertThat(interrupted.get()).isEqualTo(interrupt);
            assertThat(ProcessHandle.of(hookPid).map(ProcessHandle::isAlive).orElse(false)).as("Git hook is stopped").isFalse();
            assertThat(ProcessHandle.of(child).map(ProcessHandle::isAlive).orElse(false)).as("Hook child is stopped").isFalse();
            assertThat(repository.resolve("late-write")).doesNotExist();
        }
        finally {
            caller.interrupt();
            for (String file : ImmutableList.of("hook.pid", "child.pid")) {
                Path pid = repository.resolve(file);
                if (Files.exists(pid) && !Files.readString(pid).isBlank()) {
                    ProcessHandle.of(Long.parseLong(Files.readString(pid).strip())).ifPresent(ProcessHandle::destroyForcibly);
                }
            }
            caller.join(Duration.ofSeconds(5));
        }
    }

    @Test
    void stopsHelpersThatOutliveTheCommand()
            throws Exception
    {
        Path pid = repository.resolve("helper.pid");
        try {
            GitCommandRunner.Result result = GIT.runCommand(repository, ImmutableList.of("/bin/sh", "-c", """
                    trap '' TERM
                    (sleep 30; printf changed > late-write) &
                    printf '%s\\n' "$!" > helper.pid
                    """), Duration.ofSeconds(10), 1024);

            assertThat(result.successful()).as(result.output()).isTrue();
            long helper = Long.parseLong(Files.readString(pid).strip());
            // A killed orphan can remain visible briefly while the OS reaps it.
            ProcessHandle.of(helper).map(ProcessHandle::onExit).orElseGet(() -> CompletableFuture.completedFuture(null)).get(2, TimeUnit.SECONDS);
            assertThat(ProcessHandle.of(helper).map(ProcessHandle::isAlive).orElse(false)).isFalse();
            assertThat(repository.resolve("late-write")).doesNotExist();
        }
        finally {
            if (Files.exists(pid)) {
                ProcessHandle.of(Long.parseLong(Files.readString(pid).strip())).ifPresent(process -> {
                    process.descendants().forEach(ProcessHandle::destroyForcibly);
                    process.destroyForcibly();
                });
            }
        }
    }
}
