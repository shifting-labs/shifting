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
import com.google.common.collect.Maps;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.app.agent.runtime.AgentProperties;
import io.github.shiftinglabs.shifting.app.git.command.GitCommandRunner;
import io.github.shiftinglabs.shifting.app.review.IdeRuntimeService;
import io.github.shiftinglabs.shifting.app.utils.DirectorySize;
import io.github.shiftinglabs.shifting.app.workspace.OldWorkspaceFolder;
import io.github.shiftinglabs.shifting.app.workspace.OldWorkspaceFolderService;
import io.github.shiftinglabs.shifting.app.workspace.WorkspacePaths;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.FileStore;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.Stream;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.util.Objects.requireNonNull;

/**
 * Measures what each task and Shifting's own folders hold on disk, for the Resources page. A pass runs only while the
 * page asks, one folder at a time on one low-priority thread with {@code du} and Git at utility priority, and its
 * result is kept for half an hour, so measuring never competes with tasks for the disk.
 */
@Service
public class ResourceDiskService
{
    private static final Duration FRESH = Duration.ofMinutes(30);
    // The page asks every few seconds while it is open; a pass that nobody has asked about for this long stops.
    private static final Duration UNWATCHED = Duration.ofMinutes(1);
    private static final Duration GIT_TIMEOUT = Duration.ofMinutes(2);
    private static final int GIT_OUTPUT_BYTES = 4 * 1024 * 1024;

    private final AgentTaskStore tasks;
    private final WorkspaceStore workspaces;
    private final WorkspacePaths paths;
    private final IdeRuntimeService editors;
    private final OldWorkspaceFolderService oldFolders;
    private final GitCommandRunner git;
    private final Path runtimeRoot;
    private final Optional<Path> database;
    private final Clock clock;
    private final ExecutorService measurer = Executors.newSingleThreadExecutor(Thread.ofPlatform().name("resource-disk").daemon().priority(Thread.MIN_PRIORITY).factory());
    private final Map<String, TaskDisk> measured = new ConcurrentHashMap<>();
    private volatile Shared shared = new Shared(0, 0, 0, 0, 0);
    private volatile Instant askedAt = Instant.EPOCH;
    private volatile Optional<Instant> measuredAt = Optional.empty();
    private volatile boolean measuring;

    public ResourceDiskService(AgentTaskStore tasks, WorkspaceStore workspaces, WorkspacePaths paths, IdeRuntimeService editors, OldWorkspaceFolderService oldFolders,
            GitCommandRunner git, AgentProperties properties, @Value("${spring.datasource.url:}") String databaseUrl, Clock clock)
    {
        this.tasks = requireNonNull(tasks, "tasks is null");
        this.workspaces = requireNonNull(workspaces, "workspaces is null");
        this.paths = requireNonNull(paths, "paths is null");
        this.editors = requireNonNull(editors, "editors is null");
        this.oldFolders = requireNonNull(oldFolders, "oldFolders is null");
        this.git = requireNonNull(git, "git is null");
        this.runtimeRoot = properties.runtimeRoot();
        this.database = databaseFile(requireNonNull(databaseUrl, "databaseUrl is null"));
        this.clock = requireNonNull(clock, "clock is null");
    }

    /** What is measured so far; starts a pass when the last one is older than half an hour. */
    public synchronized ResourceDisk disk()
    {
        Instant now = clock.instant();
        askedAt = now;
        if (!measuring && measuredAt.map(at -> at.isBefore(now.minus(FRESH))).orElse(true)) {
            measuring = true;
            measurer.execute(this::measure);
        }
        Shared folders = shared;
        Optional<FileStore> volume = volume();
        return new ResourceDisk(measuring, measuredAt, ImmutableList.copyOf(measured.values()), folders.repositoryBytes(), folders.databaseBytes(), folders.appDataBytes(),
                folders.oldFolders(), folders.oldFolderBytes(), volume.map(ResourceDiskService::free).orElse(0L), volume.map(ResourceDiskService::total).orElse(0L));
    }

    /** Forgets the last pass after a clean-up, so the next read measures again. */
    public void invalidate()
    {
        measuredAt = Optional.empty();
    }

    @PreDestroy
    public void close()
    {
        measurer.shutdownNow();
    }

    private void measure()
    {
        try {
            List<Workspace> watched = workspaces.findAll();
            Map<String, Optional<Path>> found = Maps.newLinkedHashMap();
            for (Workspace workspace : watched) {
                for (AgentTask task : tasks.listByWorkspace(workspace.id())) {
                    if (task.ownsWorktree() && task.worktreeRemovedAt().isEmpty()) {
                        found.put(task.id().toString(), Optional.of(task.worktree()));
                    }
                }
            }
            Stream.concat(taskFolders(runtimeRoot).stream(), taskFolders(editors.profiles()).stream()).forEach(taskId -> found.putIfAbsent(taskId, Optional.empty()));
            Optional<String> build = editors.serverCommit();
            Set<TaskId> editing = editors.serverProcesses().keySet();
            for (Map.Entry<String, Optional<Path>> entry : found.entrySet()) {
                if (unwatched()) {
                    return;
                }
                measured.put(entry.getKey(), task(entry.getKey(), entry.getValue(), build, editing));
            }
            measured.keySet().retainAll(found.keySet());
            if (unwatched()) {
                return;
            }
            shared = shared(watched);
            measuredAt = Optional.of(clock.instant());
        }
        finally {
            measuring = false;
        }
    }

    TaskDisk task(String taskId, Optional<Path> worktree, Optional<String> build, Set<TaskId> editing)
    {
        TaskId id = TaskId.valueOf(taskId);
        List<Path> profiles = children(editors.profiles().resolve(taskId));
        List<Path> current = profiles.stream().filter(profile -> build.map(profile.getFileName().toString()::equals).orElse(false)).collect(toImmutableList());
        List<Path> stale = profiles.stream().filter(profile -> !current.contains(profile)).collect(toImmutableList());
        return new TaskDisk(
                taskId,
                worktree.map(path -> size(ImmutableList.of(path))).orElse(0L),
                worktree.map(path -> size(ignored(path))).orElse(0L),
                size(current),
                size(stale),
                editing.contains(id) ? 0 : size(editors.rebuildableProfileParts(id)),
                size(ImmutableList.of(runtimeRoot.resolve(taskId))));
    }

    /** What Git ignores in a worktree: build output, installed packages and caches. Whole ignored folders come as one entry. */
    private List<Path> ignored(Path worktree)
    {
        GitCommandRunner.Result status = git.runLocalAtLowPriority(worktree, GIT_TIMEOUT, GIT_OUTPUT_BYTES, ImmutableList.of("status", "--ignored", "--porcelain=v1", "-z"));
        if (!status.successful() || status.truncated()) {
            return ImmutableList.of();
        }
        return Arrays.stream(status.output().split("\0"))
                .filter(entry -> entry.startsWith("!! "))
                .map(entry -> worktree.resolve(entry.substring(3)))
                .collect(toImmutableList());
    }

    private Shared shared(List<Workspace> watched)
    {
        long repositories = size(watched.stream().map(workspace -> paths.repository(workspace.id())).collect(toImmutableList()));
        long databaseBytes = database.map(file -> Stream.of("", "-wal", "-shm").mapToLong(suffix -> fileSize(Path.of(file + suffix))).sum()).orElse(0L);
        // Task folders and editor profiles count on their tasks; everything else the agents keep is the app's.
        List<Path> appData = children(runtimeRoot).stream()
                .filter(child -> !isTaskId(child.getFileName().toString()) && !child.equals(editors.profiles()))
                .collect(toImmutableList());
        List<OldWorkspaceFolder> old = oldFolders.list();
        return new Shared(repositories, databaseBytes, size(appData), old.size(), old.stream().mapToLong(OldWorkspaceFolder::sizeBytes).sum());
    }

    private boolean unwatched()
    {
        return clock.instant().isAfter(askedAt.plus(UNWATCHED));
    }

    private Optional<FileStore> volume()
    {
        Path existing = paths.root();
        while (existing != null && !Files.exists(existing)) {
            existing = existing.getParent();
        }
        try {
            return existing == null ? Optional.empty() : Optional.of(Files.getFileStore(existing));
        }
        catch (IOException unreadable) {
            return Optional.empty();
        }
    }

    private static long free(FileStore store)
    {
        try {
            return store.getUsableSpace();
        }
        catch (IOException unreadable) {
            return 0;
        }
    }

    private static long total(FileStore store)
    {
        try {
            return store.getTotalSpace();
        }
        catch (IOException unreadable) {
            return 0;
        }
    }

    private static long size(List<Path> paths)
    {
        return DirectorySize.bytes(paths).orElse(0);
    }

    private static long fileSize(Path file)
    {
        try {
            return Files.isRegularFile(file, NOFOLLOW_LINKS) ? Files.size(file) : 0;
        }
        catch (IOException unreadable) {
            return 0;
        }
    }

    private static List<String> taskFolders(Path directory)
    {
        return children(directory).stream().map(child -> child.getFileName().toString()).filter(ResourceDiskService::isTaskId).collect(toImmutableList());
    }

    private static boolean isTaskId(String name)
    {
        try {
            return UUID.fromString(name).toString().equals(name);
        }
        catch (IllegalArgumentException notATask) {
            return false;
        }
    }

    private static List<Path> children(Path directory)
    {
        if (!Files.isDirectory(directory, NOFOLLOW_LINKS)) {
            return ImmutableList.of();
        }
        try (Stream<Path> children = Files.list(directory)) {
            return children.collect(toImmutableList());
        }
        catch (IOException unreadable) {
            return ImmutableList.of();
        }
    }

    private static Optional<Path> databaseFile(String url)
    {
        String prefix = "jdbc:sqlite:";
        if (!url.startsWith(prefix)) {
            return Optional.empty();
        }
        String file = url.substring(prefix.length()).split("\\?", 2)[0];
        return file.isBlank() || file.startsWith(":memory:") ? Optional.empty() : Optional.of(Path.of(file));
    }

    private record Shared(long repositoryBytes, long databaseBytes, long appDataBytes, int oldFolders, long oldFolderBytes) {}
}
