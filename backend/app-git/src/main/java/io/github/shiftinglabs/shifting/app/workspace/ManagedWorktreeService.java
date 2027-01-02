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
package io.github.shiftinglabs.shifting.app.workspace;

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.shifting.agent.core.AgentConflictException;
import io.github.shiftinglabs.shifting.agent.core.AgentStorageException;
import io.github.shiftinglabs.shifting.agent.core.InvalidAgentRequestException;
import io.github.shiftinglabs.shifting.agent.core.ProvisionWorktreeCommand;
import io.github.shiftinglabs.shifting.agent.core.RepositoryIdentity;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TaskWorktree;
import io.github.shiftinglabs.shifting.agent.core.WorktreeService;
import io.github.shiftinglabs.shifting.agent.core.WorktreeSnapshot;
import io.github.shiftinglabs.shifting.app.git.command.GitCommandRunner;
import io.github.shiftinglabs.shifting.app.git.command.GitCommandRunner.Result;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkSha;
import static java.util.Objects.requireNonNull;

/** Creates and removes deterministic task worktrees without owning workflow state. */
@Component
public final class ManagedWorktreeService
        implements WorktreeService
{
    private static final Logger log = LoggerFactory.getLogger(ManagedWorktreeService.class);
    // No REBASE_HEAD: a finished `rebase -i` squash or a `rebase --quit` leaves it behind, and Git itself reads only the rebase folders.
    private static final List<String> GIT_OPERATION_PATHS = ImmutableList.of(
            "MERGE_HEAD",
            "CHERRY_PICK_HEAD",
            "REVERT_HEAD",
            "BISECT_LOG",
            "BISECT_START",
            "rebase-merge",
            "rebase-apply");

    private final WorkspacePaths paths;
    private final WorkspaceStore workspaces;
    private final GitCommandRunner git;
    private final WorktreeProcesses processes;
    private final Cache<TaskWorktree, Path> shownCheckouts = CacheBuilder.newBuilder().maximumSize(100).expireAfterWrite(Duration.ofSeconds(30)).build();
    private final Cache<Workspace, Path> shownRepositories = CacheBuilder.newBuilder().maximumSize(100).expireAfterWrite(Duration.ofSeconds(30)).build();

    public ManagedWorktreeService(WorkspacePaths paths, WorkspaceStore workspaces, GitCommandRunner git, WorktreeProcesses processes)
    {
        this.paths = requireNonNull(paths, "paths is null");
        this.workspaces = requireNonNull(workspaces, "workspaces is null");
        this.git = requireNonNull(git, "git is null");
        this.processes = requireNonNull(processes, "processes is null");
    }

    @Override
    public TaskWorktree provision(ProvisionWorktreeCommand command)
    {
        requireNonNull(command, "command is null");
        return WorkspaceOperationLocks.withLock(command.workspaceId(), () -> {
            try {
                Workspace workspace = requireWorkspace(command.workspaceId());
                verifyPhysicalRepository(workspace, command.physicalRepository());
                Path repository = verifyManagedRepository(workspace);
                requireExactCommit(repository, command.startCommit(), "start commit");
                prepareWorktreeParent(workspace);

                Path requestedPath = paths.canonicalTaskWorktree(command.workspaceId(), command.taskId().toString());
                String branch = command.generatedBranch();
                if (Files.exists(requestedPath, LinkOption.NOFOLLOW_LINKS)) {
                    if (Files.isSymbolicLink(requestedPath)
                            || !Files.isDirectory(requestedPath, LinkOption.NOFOLLOW_LINKS)) {
                        throw conflict("The generated task worktree path is occupied");
                    }
                    TaskWorktree existing = recordedWorktree(command, requestedPath.toRealPath(), branch);
                    WorktreeSnapshot snapshot;
                    try {
                        snapshot = inspectVerified(workspace, repository, existing);
                    }
                    catch (InvalidAgentRequestException | AgentStorageException failure) {
                        throw new AgentConflictException("The generated task worktree path contains a mismatched or incomplete worktree", failure);
                    }
                    if (!snapshot.head().equals(command.startCommit())
                            || snapshot.dirty()
                            || snapshot.gitOperationInProgress()) {
                        throw conflict("The existing task worktree does not match the original clean start commit");
                    }
                    return existing;
                }
                if (!Files.notExists(requestedPath, LinkOption.NOFOLLOW_LINKS)) {
                    throw new AgentStorageException("Cannot determine whether the generated task worktree path exists");
                }
                if (registeredWorktreePaths(repository).contains(requestedPath.toAbsolutePath().normalize())) {
                    throw conflict("Git still registers the task worktree path");
                }
                if (branchExists(repository, branch)) {
                    throw conflict("The generated task branch already exists");
                }

                List<String> add = ImmutableList.of("worktree", "add", "--quiet", "-b", branch, requestedPath.toString(), command.startCommit());
                requireOutput(git.run(repository, add), "create task worktree");

                try {
                    TaskWorktree worktree = recordedWorktree(command, requestedPath.toRealPath(), branch);
                    WorktreeSnapshot snapshot = inspectVerified(workspace, repository, worktree);
                    if (!snapshot.head().equals(command.startCommit())
                            || snapshot.dirty()
                            || snapshot.gitOperationInProgress()) {
                        throw conflict("The created task worktree did not verify at the clean start commit");
                    }
                    return worktree;
                }
                catch (IOException failure) {
                    throw new AgentStorageException("Cannot resolve the created task worktree", failure);
                }
            }
            catch (IOException failure) {
                throw new InvalidAgentRequestException("Cannot resolve the existing task worktree", failure);
            }
        });
    }

    @Override
    public WorktreeSnapshot inspect(TaskWorktree worktree)
    {
        requireNonNull(worktree, "worktree is null");
        Workspace workspace = requireWorkspace(worktree.workspaceId());
        return inspectVerified(workspace, verifyManagedRepository(workspace), worktree);
    }

    /** Commits the task made that are on no remote, which a moved-away worktree would take with it; empty when Git cannot tell. */
    public OptionalLong unpushedCommits(TaskWorktree worktree)
    {
        requireNonNull(worktree, "worktree is null");
        try {
            Result count = git.run(ownedCheckout(worktree), "rev-list", "--count", "HEAD", "--not", worktree.startCommit(), "--remotes");
            return count.successful() && !count.truncated() ? OptionalLong.of(Long.parseLong(count.output().strip())) : OptionalLong.empty();
        }
        catch (RuntimeException unreadable) {
            return OptionalLong.empty();
        }
    }

    @Override
    public boolean hasUnpublishedCommits(WorktreeSnapshot snapshot, Set<String> publishedHeads)
    {
        requireNonNull(snapshot, "snapshot is null");
        Set<String> verifiedHeads = publishedHeads.stream().map(head -> checkSha(head, "published head")).collect(toImmutableSet());
        TaskWorktree worktree = snapshot.worktree();
        if (snapshot.head().equals(worktree.startCommit()) || verifiedHeads.contains(snapshot.head())) {
            return false;
        }
        List<String> arguments = ImmutableList.<String>builder()
                .add("rev-list", "--max-count=1", snapshot.head(), "--not", worktree.startCommit())
                .addAll(verifiedHeads)
                .build();
        Result result = git.run(ownedCheckout(worktree), arguments);
        // A published head may not have been fetched locally, so failed proof leaves the task open.
        return !result.successful() || result.truncated() || !result.output().isBlank();
    }

    /** Reads an interrupted task setup's branch before the creator checks for unrelated branch collisions. */
    public Optional<String> preparedBranch(ProvisionWorktreeCommand command)
    {
        requireNonNull(command, "command is null");
        try {
            Path path = paths.canonicalTaskWorktree(command.workspaceId(), command.taskId().toString());
            return currentBranch(recordedWorktree(command, path, command.generatedBranch()));
        }
        catch (IOException failure) {
            throw new InvalidAgentRequestException("Cannot resolve the prepared task worktree", failure);
        }
    }

    /**
     * Reads the branch for PR discovery without changing the task's immutable cleanup ownership. The name only says which pull request to
     * look at, and a page asks it of every open task, so the repository's proof stands for a while and each checkout answers in one Git
     * command. Whatever acts on the checkout proves it in full.
     */
    public Optional<String> currentBranch(TaskWorktree worktree)
    {
        requireNonNull(worktree, "worktree is null");
        return WorkspaceOperationLocks.withLock(worktree.workspaceId(), () -> {
            verifyDerivedPath(worktree);
            Path checkout = worktree.canonicalWorktree();
            if (Files.notExists(checkout, LinkOption.NOFOLLOW_LINKS)) {
                return Optional.empty();
            }
            if (!Files.isDirectory(checkout, LinkOption.NOFOLLOW_LINKS)) {
                throw invalid("Task worktree is not a directory");
            }
            // The repository may have been renamed since the task began, so its name is not compared.
            Workspace workspace = requireWorkspace(worktree.workspaceId());
            if (shownRepositories.getIfPresent(workspace) == null) {
                shownRepositories.put(workspace, verifyManagedRepository(workspace));
            }
            // Named outright, so a checkout that lost its .git never answers for a repository around it.
            Result result = git.run(checkout, "--git-dir=.git", "symbolic-ref", "--quiet", "HEAD");
            if (result.exitCode() == 1 && !result.truncated() && result.output().isBlank()) {
                return Optional.empty();
            }
            String reference = requireOutput(result, "read task worktree branch");
            if (!reference.startsWith("refs/heads/")) {
                throw invalid("Task worktree HEAD does not name a local branch");
            }
            return Optional.of(reference.substring("refs/heads/".length()));
        });
    }

    /**
     * What each listed checkout holds: uncommitted files, and commits since its start commit.
     *
     * <p>Only reads, so it skips the workspace lock, which would queue a workspace's checkouts behind
     * one another and behind any sync holding it, and it asks Git for no optional index lock that a
     * running agent's commit could collide with. A checkout that fails verification or disappears
     * mid-read, as cleanup may remove one, is left out instead of guessed.
     */
    public Map<TaskId, WorktreeChanges> changes(String workspaceId, List<TaskWorktree> worktrees)
    {
        requireNonNull(workspaceId, "workspaceId is null");
        List<TaskWorktree> checkouts = ImmutableList.copyOf(worktrees);
        if (checkouts.isEmpty()) {
            return ImmutableMap.of();
        }
        Workspace workspace = requireWorkspace(workspaceId);
        Path repository = verifyManagedRepository(workspace);
        Map<TaskId, WorktreeChanges> changes = new ConcurrentHashMap<>();
        // ponytail: four readers measured fastest on large checkouts, where status dominates; more only contend for the disk.
        try (ExecutorService readers = Executors.newFixedThreadPool(4)) {
            for (TaskWorktree worktree : checkouts) {
                readers.execute(() -> readChanges(workspace, repository, worktree).ifPresent(found -> changes.put(worktree.taskId(), found)));
            }
        }
        return ImmutableMap.copyOf(changes);
    }

    /** The task's checkout root for lock-free reads, after the same ownership checks as {@link #changes}. */
    @Override
    public Path ownedCheckout(TaskWorktree worktree)
    {
        requireNonNull(worktree, "worktree is null");
        Workspace workspace = requireWorkspace(worktree.workspaceId());
        return verifyOwnedWorktree(workspace, verifyManagedRepository(workspace), worktree);
    }

    /** The proof is five Git commands, and an open review asks for its file list and its working copy's state every few seconds. */
    @Override
    public Path shownCheckout(TaskWorktree worktree)
    {
        Path proven = shownCheckouts.getIfPresent(worktree);
        if (proven == null) {
            proven = ownedCheckout(worktree);
            shownCheckouts.put(worktree, proven);
        }
        return proven;
    }

    private Optional<WorktreeChanges> readChanges(Workspace workspace, Path repository, TaskWorktree worktree)
    {
        try {
            Path canonical = verifyOwnedWorktree(workspace, repository, worktree);
            Result status = git.run(canonical, "--no-optional-locks", "status", "--porcelain=v1");
            if (!status.successful()) {
                throw new AgentStorageException("Cannot read task worktree status: " + diagnostic(status));
            }
            String commits = requireOutput(git.run(canonical, "rev-list", "--count", worktree.startCommit() + "..HEAD"), "count task worktree commits");
            return Optional.of(new WorktreeChanges(status.truncated() || !status.output().isBlank(), Long.parseLong(commits)));
        }
        catch (RuntimeException failure) {
            log.debug("Left out the changes of task worktree {}: {}", worktree.taskId(), failure.getMessage());
            return Optional.empty();
        }
    }

    @Override
    public void cleanup(TaskWorktree worktree)
    {
        requireNonNull(worktree, "worktree is null");
        WorkspaceOperationLocks.withLock(worktree.workspaceId(), () -> {
            Workspace workspace = requireWorkspace(worktree.workspaceId());
            Path repository = verifyManagedRepository(workspace);
            verifyDerivedPath(worktree);
            processes.stopWorktree(worktree);

            if (Files.notExists(worktree.canonicalWorktree(), LinkOption.NOFOLLOW_LINKS)) {
                if (registeredWorktreePaths(repository).contains(worktree.canonicalWorktree())) {
                    throw conflict("Git still registers the missing task worktree");
                }
                processes.forgetWorktree(worktree);
                requireBranch(repository, worktree.generatedBranch());
                return;
            }
            if (!Files.exists(worktree.canonicalWorktree(), LinkOption.NOFOLLOW_LINKS)) {
                throw new AgentStorageException("Cannot determine whether the task worktree exists");
            }

            Path checkout = verifyOwnedWorktree(workspace, repository, worktree);
            deleteClaudeStagingFiles(checkout);
            WorktreeSnapshot snapshot = inspectVerified(workspace, repository, worktree);
            // Ignored files, such as build output, go with the worktree: git removes them and refuses the changes checked here.
            if (snapshot.uncommitted()) {
                throw conflict("Task worktree has tracked, staged, or untracked changes");
            }
            if (snapshot.gitOperationInProgress()) {
                throw conflict("Task worktree has an open Git operation");
            }

            requireOutput(git.run(repository, ImmutableList.of("worktree", "remove", worktree.canonicalWorktree().toString())), "remove task worktree");
            if (registeredWorktreePaths(repository).contains(worktree.canonicalWorktree())
                    || !Files.notExists(worktree.canonicalWorktree(), LinkOption.NOFOLLOW_LINKS)) {
                throw new AgentStorageException("Git did not fully remove the task worktree");
            }
            processes.forgetWorktree(worktree);
            requireBranch(repository, worktree.generatedBranch());
        });
    }

    @Override
    public void delete(TaskWorktree worktree)
    {
        requireNonNull(worktree, "worktree is null");
        WorkspaceOperationLocks.withLock(worktree.workspaceId(), () -> {
            Workspace workspace = requireWorkspace(worktree.workspaceId());
            Path repository = verifyManagedRepository(workspace);
            verifyDerivedPath(worktree);
            processes.stopWorktree(worktree);
            Path path = worktree.canonicalWorktree();
            if (Files.exists(path, LinkOption.NOFOLLOW_LINKS)) {
                // Deleting the task is deleting its work, so dirty files are no refusal; ownership still is.
                verifyOwnedWorktree(workspace, repository, worktree);
                requireOutput(git.run(repository, ImmutableList.of("worktree", "remove", "--force", path.toString())), "remove task worktree");
            }
            if (registeredWorktreePaths(repository).contains(path)) {
                requireOutput(git.run(repository, "worktree", "prune"), "prune task worktree");
            }
            if (registeredWorktreePaths(repository).contains(path) || Files.exists(path, LinkOption.NOFOLLOW_LINKS)) {
                throw new AgentStorageException("Git did not fully remove the task worktree");
            }
            processes.forgetWorktree(worktree);
            if (branchExists(repository, worktree.generatedBranch())) {
                log.info("Deleting generated branch {} of task {}", worktree.generatedBranch(), worktree.taskId());
                requireOutput(git.run(repository, ImmutableList.of("branch", "-D", worktree.generatedBranch())), "delete task branch");
            }
        });
    }

    /** The task's checkout, once every recorded ownership fact has been checked against the disk and Git. */
    private Path verifyOwnedWorktree(Workspace workspace, Path repository, TaskWorktree worktree)
    {
        verifyDerivedPath(worktree);
        requireExactCommit(repository, worktree.startCommit(), "recorded start commit");
        try {
            Path expectedParent = paths.worktrees(workspace.id()).toRealPath();
            Path requestedPath = worktree.canonicalWorktree();
            if (Files.isSymbolicLink(requestedPath)
                    || !Files.isDirectory(requestedPath, LinkOption.NOFOLLOW_LINKS)) {
                throw invalid("Task worktree is missing or is not a directory");
            }
            Path canonical = requestedPath.toRealPath();
            if (!canonical.equals(requestedPath) || !canonical.getParent().equals(expectedParent)) {
                throw invalid("Task worktree escaped its managed workspace");
            }
            List<Path> location = gitPaths(canonical, "--show-toplevel", "--git-common-dir");
            if (!location.get(0).equals(canonical)) {
                throw invalid("Task worktree is not the Git worktree root");
            }
            // Every caller verified this repository first, which proved Git's common directory is its own .git.
            if (!location.get(1).equals(repository.resolve(".git").toRealPath())) {
                throw invalid("Task worktree belongs to another managed repository");
            }
            requireOrigin(canonical, workspace.originCloneUrl());
            return canonical;
        }
        catch (IOException failure) {
            throw new InvalidAgentRequestException("Cannot verify task worktree ownership", failure);
        }
    }

    private WorktreeSnapshot inspectVerified(Workspace workspace, Path repository, TaskWorktree worktree)
    {
        Path canonical = verifyOwnedWorktree(workspace, repository, worktree);
        String branch = requireOutput(git.run(canonical, "symbolic-ref", "--quiet", "--short", "HEAD"), "read task worktree branch");
        if (!branch.equals(worktree.generatedBranch())) {
            throw invalid("Task worktree is on another branch");
        }
        String head = requireOutput(git.run(canonical, "rev-parse", "--verify", "HEAD^{commit}"), "read task worktree HEAD");
        String status = requireOutput(
                git.run(canonical, "status", "--porcelain=v1", "--untracked-files=all", "--ignored=matching"),
                "read task worktree status");
        boolean operationInProgress = !git.openMarkers(canonical, GIT_OPERATION_PATHS).orElseThrow(() -> invalid("Cannot read task worktree operation state")).isEmpty();
        boolean uncommitted = status.lines().anyMatch(line -> !line.startsWith("!!"));
        return new WorktreeSnapshot(worktree, head, !status.isEmpty(), operationInProgress, uncommitted);
    }

    /** The Claude CLI leaves a .claude/.cc-writes/ staging folder in each directory its shell visits; nothing in one is task work. */
    private void deleteClaudeStagingFiles(Path checkout)
    {
        String staged = requireOutput(git.runStdout(checkout, "ls-files", "-z", "--others", "--ignored", "--exclude=**/.claude/.cc-writes/"),
                "list the Claude CLI's staging files");
        try {
            for (String path : staged.split("\0")) {
                if (!path.isEmpty()) {
                    Files.deleteIfExists(checkout.resolve(path));
                }
            }
        }
        catch (IOException failure) {
            throw new AgentStorageException("Cannot delete the Claude CLI's staging files", failure);
        }
    }

    /** Status also lists ignored folders that hold no file, such as emptied staging folders; removing those deletes nothing. */
    private Path verifyManagedRepository(Workspace workspace)
    {
        Path repository = paths.repository(workspace);
        try {
            if (Files.isSymbolicLink(repository)
                    || !Files.isDirectory(repository, LinkOption.NOFOLLOW_LINKS)) {
                throw invalid("Managed repository is missing or is not a directory");
            }
            Path canonical = repository.toRealPath();
            Path workspaceDirectory = paths.workspace(workspace.id());
            Path marker = workspaceDirectory.resolve(ManagedWorkspaceGit.OWNERSHIP_FILE);
            if (Files.isSymbolicLink(workspaceDirectory)
                    || !canonical.getParent().equals(workspaceDirectory.toRealPath())
                    || !Files.isRegularFile(marker, LinkOption.NOFOLLOW_LINKS)
                    || !Files.readString(marker).equals(ManagedWorkspaceGit.ownership(workspace))) {
                throw invalid("Managed repository escaped its workspace");
            }
            List<Path> location = gitPaths(canonical, "--show-toplevel", "--git-common-dir");
            if (!location.get(0).equals(canonical)) {
                throw invalid("Managed repository is not the Git worktree root");
            }
            Path dotGit = canonical.resolve(".git");
            if (Files.isSymbolicLink(dotGit)
                    || !Files.isDirectory(dotGit, LinkOption.NOFOLLOW_LINKS)
                    || !location.get(1).equals(dotGit.toRealPath())) {
                throw invalid("Managed repository is not the owned primary checkout");
            }
            requireOrigin(canonical, workspace.originCloneUrl());
            return canonical;
        }
        catch (IOException failure) {
            throw new InvalidAgentRequestException("Cannot verify managed repository ownership", failure);
        }
    }

    private void prepareWorktreeParent(Workspace workspace)
    {
        Path parent = paths.worktrees(workspace.id());
        try {
            if (!Files.exists(parent, LinkOption.NOFOLLOW_LINKS)) {
                Files.createDirectory(parent);
            }
            if (Files.isSymbolicLink(parent)
                    || !Files.isDirectory(parent, LinkOption.NOFOLLOW_LINKS)
                    || !parent.toRealPath().getParent().equals(paths.workspace(workspace.id()).toRealPath())) {
                throw invalid("Managed worktree parent is invalid");
            }
        }
        catch (IOException failure) {
            throw new AgentStorageException("Cannot prepare managed worktree parent", failure);
        }
    }

    private void verifyDerivedPath(TaskWorktree worktree)
    {
        try {
            Path canonicalExpected = paths.canonicalTaskWorktree(worktree.workspaceId(), worktree.taskId().toString());
            if (!canonicalExpected.equals(worktree.canonicalWorktree())) {
                throw invalid("Recorded task worktree path is not task-derived");
            }
        }
        catch (IOException failure) {
            throw new InvalidAgentRequestException("Cannot verify recorded task worktree path", failure);
        }
    }

    /** Only of a new checkout. A repository can be renamed later, and then its origin, its owner and the checkout's path say what is whose. */
    private void verifyPhysicalRepository(Workspace workspace, RepositoryIdentity repository)
    {
        RepositoryIdentity expected = new RepositoryIdentity(workspace.selectedRepository().owner(), workspace.selectedRepository().repo());
        if (!expected.equals(repository)) {
            throw invalid("Task repository does not match the workspace origin");
        }
    }

    private void requireOrigin(Path repository, String expectedUrl)
    {
        // One read covers both keys; -z ends each value with NUL, so a line break inside one cannot pass as another entry.
        Result result = git.runStdout(repository, 1, "config", "-z", "--get-regexp", "^remote\\.origin\\.(url|pushurl)$");
        String routing = result.exitCode() == 1 ? "" : requireOutput(result, "read origin routing");
        List<String> urls = new ArrayList<>();
        boolean pushRouting = false;
        for (String entry : routing.split("\0")) {
            if (entry.isEmpty()) {
                continue;
            }
            int end = entry.indexOf('\n');
            if (entry.substring(0, end < 0 ? entry.length() : end).equals("remote.origin.url")) {
                urls.add(end < 0 ? "" : entry.substring(end + 1));
            }
            else {
                pushRouting = true;
            }
        }
        if (urls.size() != 1 || !urls.getFirst().equals(expectedUrl)) {
            throw invalid("Managed repository origin does not match the workspace");
        }
        if (pushRouting) {
            throw invalid("Managed repository origin has separate push routing");
        }
    }

    private void requireExactCommit(Path repository, String commit, String description)
    {
        Result result = git.run(repository, "cat-file", "-t", commit);
        if (!result.successful() || !result.output().strip().equals("commit")) {
            throw invalid("The exact " + description + " is not available in the managed repository");
        }
    }

    private void requireBranch(Path repository, String branch)
    {
        Result result = git.run(repository, "show-ref", "--verify", "--quiet", "refs/heads/" + branch);
        if (!result.successful()) {
            throw invalid("The generated task branch is not available in the managed repository");
        }
    }

    private boolean branchExists(Path repository, String branch)
    {
        Result result = git.run(repository, "show-ref", "--verify", "--quiet", "refs/heads/" + branch);
        if (result.exitCode() == 0) {
            return true;
        }
        if (result.exitCode() == 1) {
            return false;
        }
        throw new AgentStorageException("Cannot inspect generated task branch: " + diagnostic(result));
    }

    private Set<Path> registeredWorktreePaths(Path repository)
    {
        return registeredWorktrees(requireOutput(git.run(repository, "worktree", "list", "--porcelain", "-z"), "list registered worktrees"));
    }

    /** The paths in {@code worktree list --porcelain -z} output, which stays parseable when a path holds a line break. */
    static Set<Path> registeredWorktrees(String porcelain)
    {
        return Arrays.stream(porcelain.split("\0"))
                .filter(value -> value.startsWith("worktree "))
                .map(value -> Path.of(value.substring("worktree ".length())).toAbsolutePath().normalize())
                .collect(toImmutableSet());
    }

    /** The real path of each {@code rev-parse} path option, in order, read by one Git process. */
    private List<Path> gitPaths(Path workingDirectory, String... options)
    {
        String output = requireOutput(git.run(workingDirectory, ImmutableList.<String>builder().add("rev-parse").add(options).build()), "read Git path");
        List<String> lines = output.lines().toList();
        if (lines.size() != options.length) {
            throw invalid("Git reported an unexpected number of paths");
        }
        ImmutableList.Builder<Path> paths = ImmutableList.builderWithExpectedSize(lines.size());
        for (String line : lines) {
            Path path = Path.of(line);
            try {
                paths.add((path.isAbsolute() ? path : workingDirectory.resolve(path)).normalize().toRealPath());
            }
            catch (IOException failure) {
                throw new InvalidAgentRequestException("Git reported a path that cannot be resolved", failure);
            }
        }
        return paths.build();
    }

    private Workspace requireWorkspace(String workspaceId)
    {
        return workspaces.findById(workspaceId)
                .orElseThrow(() -> invalid("Workspace is not watched: " + workspaceId));
    }

    private static TaskWorktree recordedWorktree(ProvisionWorktreeCommand command, Path canonicalWorktree, String branch)
    {
        return new TaskWorktree(command.taskId(), command.workspaceId(), command.physicalRepository(), canonicalWorktree, branch, command.startCommit());
    }

    private static String requireOutput(Result result, String operation)
    {
        return result.requireOutput(message -> new AgentStorageException("Cannot " + operation + ": " + message)).strip();
    }

    private static String diagnostic(Result result)
    {
        String output = result.output().strip();
        return output.isEmpty() ? "Git exited with status " + result.exitCode() : output;
    }

    private static InvalidAgentRequestException invalid(String message)
    {
        return new InvalidAgentRequestException(message);
    }

    private static AgentConflictException conflict(String message)
    {
        return new AgentConflictException(message);
    }
}
