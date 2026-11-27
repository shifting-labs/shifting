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

import io.github.shiftinglabs.shifting.agent.core.ProvisionWorktreeCommand;
import io.github.shiftinglabs.shifting.agent.core.RepositoryIdentity;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TaskWorktree;
import io.github.shiftinglabs.shifting.app.git.command.GitCommandRunner;
import io.github.shiftinglabs.shifting.app.git.command.GitCommandRunner.Result;
import io.github.shiftinglabs.shifting.app.workspace.ManagedWorktreeService;
import io.github.shiftinglabs.shifting.app.workspace.WorkspacePaths;
import io.github.shiftinglabs.shifting.app.workspace.WorktreeProcesses;
import io.github.shiftinglabs.shifting.core.domain.RepoRef;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.hosting.HostingServer;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static com.google.common.base.Preconditions.checkState;
import static io.github.shiftinglabs.shifting.app.git.GitTestSupport.configureUser;
import static io.github.shiftinglabs.shifting.app.git.GitTestSupport.git;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

@Execution(ExecutionMode.CONCURRENT)
class TestReviewExperiments
{
    private static final String WORKSPACE_ID = "review-experiments";
    private static final String ORIGIN = "https://github.com/owner/repo.git";
    private static final RepoRef REPOSITORY = RepoRef.of("owner", "repo");
    private static final Instant NOW = Instant.parse("2026-09-01T00:00:00Z");

    @TempDir
    private Path directory;

    private final GitCommandRunner git = spy(new GitCommandRunner());
    private Path repository;
    private TaskWorktree worktree;
    private ManagedWorktreeService worktrees;
    private ReviewExperiments experiments;
    private String base;
    private String target;

    @BeforeEach
    void setUp()
            throws IOException
    {
        WorkspacePaths paths = new WorkspacePaths(directory.resolve("managed").toString());
        repository = paths.repository(WORKSPACE_ID);
        Files.createDirectories(repository);
        Files.writeString(paths.workspace(WORKSPACE_ID).resolve(".bytequay-workspace"), WORKSPACE_ID + "\n1\n");
        git(repository, "init", "--initial-branch=main");
        configureUser(repository, "ByteQuay Test", "test@example.invalid");
        git(repository, "config", "core.hooksPath", "/dev/null");
        git(repository, "remote", "add", "origin", ORIGIN);
        Files.writeString(repository.resolve("Code.java"), "original source\n");
        Files.writeString(repository.resolve("Other.java"), "other source\n");
        Files.writeString(repository.resolve(".gitignore"), "build/\n");
        git(repository, "add", ".");
        git(repository, "commit", "-m", "Reviewed revision");
        base = git(repository, "rev-parse", "HEAD");
        Files.writeString(repository.resolve("Remote.java"), "remote improvement\n");
        git(repository, "add", ".");
        git(repository, "commit", "-m", "Updated PR revision");
        target = git(repository, "rev-parse", "HEAD");
        Workspace workspace = new Workspace(WORKSPACE_ID, "Review experiments", 1, REPOSITORY, Optional.empty(), Optional.empty(),
                1, REPOSITORY, Workspace.Topology.DIRECT, "main", ORIGIN, Optional.empty(), Optional.empty(), repository.toString(),
                Optional.of(NOW), Optional.of(NOW), 0, NOW, NOW, HostingServer.GITHUB_COM);
        WorkspaceStore store = mock(WorkspaceStore.class);
        when(store.findById(WORKSPACE_ID)).thenReturn(Optional.of(workspace));
        worktrees = new ManagedWorktreeService(paths, store, git, mock(WorktreeProcesses.class));
        TaskId taskId = TaskId.random();
        worktree = worktrees.provision(new ProvisionWorktreeCommand(taskId, WORKSPACE_ID, RepositoryIdentity.valueOf(REPOSITORY.fullName()), base, "bytequay/task/" + taskId));
        experiments = new ReviewExperiments(git, worktrees);
    }

    @Test
    void automaticCleanUpdatePreservesIgnoredOutputAndUnrelatedStashes()
            throws IOException
    {
        Files.writeString(repository.resolve("Code.java"), "unrelated user edit\n");
        git(repository, "stash", "push", "--message", "User work in another checkout");
        String unrelated = git(repository, "rev-parse", "stash@{0}");
        Files.createDirectories(worktree.canonicalWorktree().resolve("build"));
        Files.writeString(worktree.canonicalWorktree().resolve("build/output"), "ignored result\n");

        experiments.synchronizeClean(worktree, base, target, () -> git(worktree.canonicalWorktree(), "merge", "--ff-only", "--no-overwrite-ignore", target));

        assertThat(head()).isEqualTo(target);
        assertThat(worktrees.inspect(worktree).uncommitted()).isFalse();
        assertThat(worktree.canonicalWorktree().resolve("Remote.java")).hasContent("remote improvement\n");
        assertThat(worktree.canonicalWorktree().resolve("build/output")).hasContent("ignored result\n");
        assertThat(git(repository, "stash", "list", "--format=%H")).isEqualTo(unrelated);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void explicitCatchUpDiscardsOnlyAfterTheRemoteHeadMoveSucceeds(boolean collision)
            throws IOException
    {
        Path checkout = worktree.canonicalWorktree();
        Files.writeString(checkout.resolve("Local.java"), "local commit\n");
        git(checkout, "add", "Local.java");
        git(checkout, "commit", "-m", "Local experiment");
        String localHead = head();
        Files.writeString(checkout.resolve("Code.java"), "staged experiment\n");
        git(checkout, "add", "Code.java");
        Files.writeString(checkout.resolve("Other.java"), "unstaged experiment\n");
        Files.writeString(checkout.resolve("Private.java"), "untracked experiment\n");
        Files.createDirectories(checkout.resolve("build"));
        Files.writeString(checkout.resolve("build/output"), "ignored result\n");

        if (collision) {
            Files.createDirectories(repository.resolve("build"));
            Files.writeString(repository.resolve("build/output"), "new remote source\n");
            git(repository, "add", "-f", "build/output");
            git(repository, "commit", "-m", "Track a build path");
            target = git(repository, "rev-parse", "HEAD");
        }
        Runnable move = () -> {
            Result result = git.run(checkout, "-c", "core.hooksPath=/dev/null", "checkout", "--no-overwrite-ignore",
                    "--no-recurse-submodules", "-B", worktree.generatedBranch(), target);
            checkState(result.successful(), "Move refused: %s", result.output());
        };
        if (collision) {
            assertThatThrownBy(() -> experiments.synchronize(worktree, localHead, target, move)).hasMessageContaining("would be overwritten");
            assertThat(head()).isEqualTo(localHead);
            assertThat(checkout.resolve("Local.java")).hasContent("local commit\n");
            assertThat(checkout.resolve("Code.java")).hasContent("staged experiment\n");
            assertThat(checkout.resolve("Other.java")).hasContent("unstaged experiment\n");
            assertThat(checkout.resolve("Private.java")).hasContent("untracked experiment\n");
            assertThat(checkout.resolve("build/output")).hasContent("ignored result\n");
            return;
        }
        experiments.synchronize(worktree, localHead, target, move);
        experiments.discard(worktree, target);

        assertThat(head()).isEqualTo(target);
        assertThat(worktrees.inspect(worktree).uncommitted()).isFalse();
        assertThat(checkout.resolve("Local.java")).doesNotExist();
        assertThat(checkout.resolve("Private.java")).doesNotExist();
        assertThat(checkout.resolve("Code.java")).hasContent("original source\n");
        assertThat(checkout.resolve("Other.java")).hasContent("other source\n");
        assertThat(checkout.resolve("Remote.java")).hasContent("remote improvement\n");
        assertThat(checkout.resolve("build/output")).hasContent("ignored result\n");
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void automaticRewritePreservesIgnoredOutputAndRefusesTrackedCollisions(boolean collision)
            throws IOException
    {
        moveToTarget();
        String previous = target;
        git(repository, "reset", "--hard", base);
        Files.writeString(repository.resolve("Code.java"), "rewritten remote source\n");
        if (collision) {
            Files.createDirectories(repository.resolve("build"));
            Files.writeString(repository.resolve("build/output"), "new tracked remote file\n");
            git(repository, "add", "-f", "build/output");
        }
        git(repository, "add", "Code.java");
        git(repository, "commit", "-m", "Rewritten PR");
        target = git(repository, "rev-parse", "HEAD");
        Files.createDirectories(worktree.canonicalWorktree().resolve("build"));
        Files.writeString(worktree.canonicalWorktree().resolve("build/output"), "private ignored output\n");
        assertThat(git.run(repository, "merge-base", "--is-ancestor", previous, target).exitCode()).isEqualTo(1);
        Runnable move = () -> {
            Result result = git.run(worktree.canonicalWorktree(), "-c", "core.hooksPath=/dev/null", "checkout",
                    "--no-overwrite-ignore", "--no-recurse-submodules", "-B", worktree.generatedBranch(), target);
            checkState(result.successful(), "Move refused: %s", result.output());
        };

        if (collision) {
            assertThatThrownBy(() -> experiments.synchronizeClean(worktree, previous, target, move)).hasMessageContaining("would be overwritten");
            assertThat(head()).isEqualTo(previous);
            assertThat(worktree.canonicalWorktree().resolve("Code.java")).hasContent("original source\n");
        }
        else {
            experiments.synchronizeClean(worktree, previous, target, move);
            assertThat(head()).isEqualTo(target);
            assertThat(worktree.canonicalWorktree().resolve("Code.java")).hasContent("rewritten remote source\n");
        }
        assertThat(worktree.canonicalWorktree().resolve("build/output")).hasContent("private ignored output\n");
        assertThat(worktrees.inspect(worktree).uncommitted()).isFalse();
        assertThat(git(repository, "stash", "list")).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"staged", "unstaged", "untracked"})
    void automaticUpdateRefusesPrivateChangesWithoutStashingOrMoving(String change)
            throws IOException
    {
        Path file = worktree.canonicalWorktree().resolve(change.equals("untracked") ? "TestPrivate.java" : "Code.java");
        Files.writeString(file, "private experiment\n");
        if (change.equals("staged")) {
            git(worktree.canonicalWorktree(), "add", "Code.java");
        }
        String status = git(worktree.canonicalWorktree(), "status", "--porcelain=v1");
        AtomicInteger moves = new AtomicInteger();

        assertThatThrownBy(() -> experiments.synchronizeClean(worktree, base, target, moves::incrementAndGet))
                .hasMessageContaining("experiments were preserved");

        assertThat(moves).hasValue(0);
        assertThat(head()).isEqualTo(base);
        assertThat(file).hasContent("private experiment\n");
        assertThat(git(worktree.canonicalWorktree(), "status", "--porcelain=v1")).isEqualTo(status);
        assertThat(git(repository, "stash", "list")).isEmpty();
    }

    @Test
    void automaticUpdateLeavesASavedPrivateExperimentForExplicitUpdate()
            throws IOException
    {
        Files.writeString(worktree.canonicalWorktree().resolve("TestPrivate.java"), "saved experiment\n");
        saveInterruptedExperiment();
        String saved = git(repository, "rev-parse", "stash@{0}");
        AtomicInteger moves = new AtomicInteger();
        assertThat(worktrees.inspect(worktree).uncommitted()).isFalse();

        assertThatThrownBy(() -> experiments.synchronizeClean(worktree, base, target, moves::incrementAndGet))
                .hasMessageContaining("Saved private experiments are waiting");

        assertThat(moves).hasValue(0);
        assertThat(head()).isEqualTo(base);
        assertThat(worktree.canonicalWorktree().resolve("TestPrivate.java")).doesNotExist();
        assertThat(git(repository, "stash", "list", "--format=%H")).isEqualTo(saved);
        assertThat(git(repository, "stash", "show", "--include-untracked", "-p", "stash@{0}")).contains("saved experiment");
    }

    @Test
    void cleanUpdateMovesOnlyToTheRequestedRevision()
    {
        assertThat(experiments.synchronize(worktree, base, target, this::moveToTarget)).isEmpty();
        assertThat(head()).isEqualTo(target);
        assertThat(worktree.canonicalWorktree().resolve("Remote.java")).hasContent("remote improvement\n");
        assertThat(git(repository, "stash", "list")).isEmpty();
        assertThat(git(worktree.canonicalWorktree(), "rev-list", "--count", base + "..HEAD")).isEqualTo("1");
    }

    @Test
    void dirtyUpdatePreservesStagedUnstagedAndUntrackedExperimentsIgnoredOutputAndUnrelatedStashes()
            throws IOException
    {
        Files.writeString(repository.resolve("Code.java"), "unrelated user's changes");
        git(repository, "stash", "push", "--message", "User stash from another worktree");
        String unrelated = git(repository, "rev-parse", "stash@{0}");
        Files.writeString(worktree.canonicalWorktree().resolve("Code.java"), "staged experiment");
        git(worktree.canonicalWorktree(), "add", "Code.java");
        Files.writeString(worktree.canonicalWorktree().resolve("Other.java"), "unstaged experiment");
        Files.writeString(worktree.canonicalWorktree().resolve("TestExperiment.java"), "private test");
        Files.createDirectories(worktree.canonicalWorktree().resolve("build"));
        Files.writeString(worktree.canonicalWorktree().resolve("build/output"), "ignored build output");

        assertThat(experiments.synchronize(worktree, base, target, this::moveToTarget)).isEmpty();

        assertThat(head()).isEqualTo(target);
        assertThat(worktree.canonicalWorktree().resolve("Code.java")).hasContent("staged experiment");
        assertThat(worktree.canonicalWorktree().resolve("Other.java")).hasContent("unstaged experiment");
        assertThat(worktree.canonicalWorktree().resolve("TestExperiment.java")).hasContent("private test");
        assertThat(worktree.canonicalWorktree().resolve("build/output")).hasContent("ignored build output");
        assertThat(git(worktree.canonicalWorktree(), "diff", "--cached", "--name-only")).isEqualTo("Code.java");
        assertThat(git(worktree.canonicalWorktree(), "diff", "--name-only")).isEqualTo("Other.java");
        assertThat(git(repository, "stash", "list", "--format=%H")).isEqualTo(unrelated);
        assertThat(git(repository, "stash", "show", "-p", "stash@{0}")).contains("unrelated user's changes");
    }

    @Test
    void alreadyUpdatedCheckoutKeepsExperimentsWithoutCallingTheMover()
            throws IOException
    {
        moveToTarget();
        Files.writeString(worktree.canonicalWorktree().resolve("TestExperiment.java"), "ongoing test");
        AtomicInteger moves = new AtomicInteger();

        assertThat(experiments.synchronize(worktree, base, target, moves::incrementAndGet)).isEmpty();

        assertThat(moves).hasValue(0);
        assertThat(worktree.canonicalWorktree().resolve("TestExperiment.java")).hasContent("ongoing test");
        assertThat(git(repository, "stash", "list")).isEmpty();
    }

    @Test
    void conflictingExperimentsAreDiscardedAtTheTargetWithoutPreventingTheNextUpdate()
            throws IOException
    {
        makeConflictingTarget();
        Files.writeString(worktree.canonicalWorktree().resolve("TestExperiment.java"), "private test");
        Files.createDirectories(worktree.canonicalWorktree().resolve("build"));
        Files.writeString(worktree.canonicalWorktree().resolve("build/output"), "ignored result");

        assertThat(experiments.synchronize(worktree, base, target, () -> {
            assertThat(git(repository, "stash", "list", "--format=%H").lines().count()).isEqualTo(1);
            moveToTarget();
        })).hasValueSatisfying(message -> assertThat(message).contains("discarded"));

        assertThat(head()).isEqualTo(target);
        assertThat(worktrees.inspect(worktree).uncommitted()).isFalse();
        assertThat(git(worktree.canonicalWorktree(), "ls-files", "--unmerged")).isEmpty();
        assertThat(worktree.canonicalWorktree().resolve("Code.java")).hasContent("remote code\n");
        assertThat(worktree.canonicalWorktree().resolve("TestExperiment.java")).doesNotExist();
        assertThat(worktree.canonicalWorktree().resolve("build/output")).hasContent("ignored result");
        assertThat(git(repository, "stash", "list")).isEmpty();
        String previous = target;
        Files.writeString(repository.resolve("Later.java"), "another remote improvement");
        git(repository, "add", ".");
        git(repository, "commit", "-m", "Another PR update");
        target = git(repository, "rev-parse", "HEAD");

        assertThat(experiments.synchronize(worktree, previous, target, this::moveToTarget)).isEmpty();
        assertThat(head()).isEqualTo(target);
        assertThat(git(repository, "stash", "list")).isEmpty();
    }

    @Test
    void nextExplicitUpdateRestoresAnInterruptedTemporaryStashBeforeUpdating()
            throws IOException
    {
        Files.writeString(worktree.canonicalWorktree().resolve("Code.java"), "staged experiment");
        git(worktree.canonicalWorktree(), "add", "Code.java");
        Files.writeString(worktree.canonicalWorktree().resolve("TestExperiment.java"), "private test");
        saveInterruptedExperiment();

        assertThat(experiments.synchronize(worktree, base, target, () -> {
            assertThat(git(repository, "stash", "list", "--format=%H").lines().count()).isEqualTo(1);
            moveToTarget();
        })).isEmpty();

        assertThat(head()).isEqualTo(target);
        assertThat(worktree.canonicalWorktree().resolve("Code.java")).hasContent("staged experiment");
        assertThat(worktree.canonicalWorktree().resolve("TestExperiment.java")).hasContent("private test");
        assertThat(git(worktree.canonicalWorktree(), "diff", "--cached", "--name-only")).isEqualTo("Code.java");
        assertThat(git(repository, "stash", "list")).isEmpty();
    }

    @Test
    void nextExplicitUpdateDiscardsInterruptedIndexConflictsEvenWhenTheTemporaryStashWasRemoved()
            throws IOException
    {
        makeConflictingTarget();
        saveInterruptedExperiment();
        moveToTarget();
        assertThat(git.run(worktree.canonicalWorktree(), "stash", "apply", "--index", "stash@{0}").successful()).isFalse();
        git(repository, "stash", "drop", "stash@{0}");
        assertThat(git(worktree.canonicalWorktree(), "ls-files", "--unmerged")).isNotEmpty();
        AtomicInteger moves = new AtomicInteger();

        assertThat(experiments.synchronize(worktree, base, target, moves::incrementAndGet)).hasValueSatisfying(message -> assertThat(message).contains("discarded"));

        assertThat(moves).hasValue(0);
        assertThat(head()).isEqualTo(target);
        assertThat(worktrees.inspect(worktree).uncommitted()).isFalse();
        assertThat(worktree.canonicalWorktree().resolve("Code.java")).hasContent("remote code\n");
        assertThat(git(repository, "stash", "list")).isEmpty();
    }

    @Test
    void refusesChangedHeadOrOpenGitOperationBeforeSavingOrMoving()
            throws IOException
    {
        Files.writeString(worktree.canonicalWorktree().resolve("TestExperiment.java"), "private test");
        AtomicInteger moves = new AtomicInteger();
        assertThatThrownBy(() -> experiments.synchronize(worktree, "a".repeat(40), target, moves::incrementAndGet)).hasMessageContaining("HEAD changed");
        Path marker = Path.of(git(worktree.canonicalWorktree(), "rev-parse", "--path-format=absolute", "--git-path", "MERGE_HEAD"));
        Files.writeString(marker, target);
        assertThatThrownBy(() -> experiments.synchronize(worktree, base, target, moves::incrementAndGet)).hasMessageContaining("open Git operation");
        assertThat(moves).hasValue(0);
        assertThat(git(repository, "stash", "list")).isEmpty();
        assertThat(worktree.canonicalWorktree().resolve("TestExperiment.java")).hasContent("private test");
    }

    @Test
    void failedMoveRestoresExperimentsAtTheOldRevision()
            throws IOException
    {
        Files.writeString(worktree.canonicalWorktree().resolve("Code.java"), "staged experiment");
        git(worktree.canonicalWorktree(), "add", "Code.java");
        Files.writeString(worktree.canonicalWorktree().resolve("TestExperiment.java"), "private test");

        assertThatThrownBy(() -> experiments.synchronize(worktree, base, target, () -> {
            assertThat(worktrees.inspect(worktree).uncommitted()).isFalse();
            throw new IllegalStateException("Remote move failed");
        })).hasMessageContaining("Remote move failed");

        assertThat(head()).isEqualTo(base);
        assertThat(worktree.canonicalWorktree().resolve("Code.java")).hasContent("staged experiment");
        assertThat(worktree.canonicalWorktree().resolve("TestExperiment.java")).hasContent("private test");
        assertThat(git(worktree.canonicalWorktree(), "diff", "--cached", "--name-only")).isEqualTo("Code.java");
        assertThat(git(repository, "stash", "list")).isEmpty();
    }

    @Test
    void failedMoveWithAnUnexpectedHeadPreservesTheBackupWithoutApplyingToUnknownCode()
            throws IOException
    {
        Files.writeString(repository.resolve("Later.java"), "later remote revision");
        git(repository, "add", ".");
        git(repository, "commit", "-m", "Unexpected revision");
        String unexpected = git(repository, "rev-parse", "HEAD");
        Files.writeString(worktree.canonicalWorktree().resolve("TestExperiment.java"), "private test");

        assertThatThrownBy(() -> experiments.synchronize(worktree, base, target, () -> {
            git(worktree.canonicalWorktree(), "reset", "--hard", unexpected);
            throw new IllegalStateException("Move outcome uncertain");
        })).hasMessageContaining("experiments remain saved");

        assertThat(head()).isEqualTo(unexpected);
        assertThat(worktree.canonicalWorktree().resolve("TestExperiment.java")).doesNotExist();
        assertThat(git(repository, "stash", "show", "--include-untracked", "-p", "stash@{0}")).contains("private test");
    }

    @Test
    void explicitDiscardClearsCurrentAndInterruptedExperimentsButPreservesUnrelatedStashesAndIgnoredOutput()
            throws IOException
    {
        Files.writeString(repository.resolve("Other.java"), "unrelated experiment");
        git(repository, "stash", "push", "--message", "User work");
        String unrelated = git(repository, "rev-parse", "stash@{0}");
        makeConflictingTarget();
        saveInterruptedExperiment();
        moveToTarget();
        assertThat(git.run(worktree.canonicalWorktree(), "stash", "apply", "--index", "stash@{0}").successful()).isFalse();
        assertThat(git(worktree.canonicalWorktree(), "ls-files", "--unmerged")).isNotEmpty();
        Files.writeString(worktree.canonicalWorktree().resolve("AnotherTest.java"), "another private test");
        Files.createDirectories(worktree.canonicalWorktree().resolve("build"));
        Files.writeString(worktree.canonicalWorktree().resolve("build/output"), "ignored result");

        experiments.discard(worktree, target);

        assertThat(head()).isEqualTo(target);
        assertThat(worktrees.inspect(worktree).uncommitted()).isFalse();
        assertThat(worktree.canonicalWorktree().resolve("Code.java")).hasContent("remote code\n");
        assertThat(worktree.canonicalWorktree().resolve("AnotherTest.java")).doesNotExist();
        assertThat(worktree.canonicalWorktree().resolve("build/output")).hasContent("ignored result");
        assertThat(git(repository, "stash", "list", "--format=%H")).isEqualTo(unrelated);
    }

    @Test
    void failedTemporaryStashDropThrowsAndTheNextExplicitUpdateDiscardsConflictingExperiments()
            throws IOException
    {
        Files.writeString(worktree.canonicalWorktree().resolve("TestExperiment.java"), "private test");
        doReturn(Result.failed("simulated drop failure")).when(git).run(worktree.canonicalWorktree(), "stash", "drop", "stash@{0}");

        assertThatThrownBy(() -> experiments.synchronize(worktree, base, target, this::moveToTarget)).hasMessageContaining("simulated drop failure");

        assertThat(head()).isEqualTo(target);
        assertThat(worktree.canonicalWorktree().resolve("TestExperiment.java")).hasContent("private test");
        assertThat(git(repository, "stash", "list", "--format=%H").lines().count()).isEqualTo(1);
        doCallRealMethod().when(git).run(worktree.canonicalWorktree(), "stash", "drop", "stash@{0}");
        AtomicInteger moves = new AtomicInteger();

        assertThat(experiments.synchronize(worktree, base, target, moves::incrementAndGet)).hasValueSatisfying(message -> assertThat(message).contains("discarded"));

        assertThat(moves).hasValue(0);
        assertThat(head()).isEqualTo(target);
        assertThat(worktrees.inspect(worktree).uncommitted()).isFalse();
        assertThat(git(repository, "stash", "list")).isEmpty();
        assertThat(worktree.canonicalWorktree().resolve("TestExperiment.java")).doesNotExist();
    }

    @Test
    void failedDiscardDoesNotCreateAnotherStashOrDeleteTheSavedExperiment()
            throws IOException
    {
        Files.writeString(worktree.canonicalWorktree().resolve("TestExperiment.java"), "saved test");
        saveInterruptedExperiment();
        String saved = git(repository, "rev-parse", "stash@{0}");
        Files.writeString(worktree.canonicalWorktree().resolve("AnotherTest.java"), "current test");
        doReturn(Result.failed("simulated clean failure")).when(git).run(worktree.canonicalWorktree(), "clean", "-fd");

        assertThatThrownBy(() -> experiments.discard(worktree, base)).hasMessageContaining("simulated clean failure");

        assertThat(head()).isEqualTo(base);
        assertThat(worktree.canonicalWorktree().resolve("AnotherTest.java")).hasContent("current test");
        assertThat(git(repository, "stash", "list", "--format=%H")).isEqualTo(saved);
    }

    private void saveInterruptedExperiment()
    {
        git(worktree.canonicalWorktree(), "stash", "push", "--include-untracked", "--message", "bytequay-review-experiment:" + worktree.taskId() + ":sync:interrupted");
    }

    private void makeConflictingTarget()
            throws IOException
    {
        Files.writeString(repository.resolve("Code.java"), "remote code\n");
        git(repository, "add", ".");
        git(repository, "commit", "-m", "Change reviewed code");
        target = git(repository, "rev-parse", "HEAD");
        Files.writeString(worktree.canonicalWorktree().resolve("Code.java"), "experiment code\n");
    }

    private String head()
    {
        return git(worktree.canonicalWorktree(), "rev-parse", "HEAD");
    }

    private void moveToTarget()
    {
        git(worktree.canonicalWorktree(), "reset", "--hard", target);
    }
}
