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

import io.github.shiftinglabs.shifting.agent.core.AgentTask;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.Optional;

import static com.google.common.base.Preconditions.checkState;

/**
 * Keeps files and web pages' text attached to a task in its worktree, where its agent reads the parts it needs. The folder
 * carries its own {@code .gitignore} of everything, so git never sees the files and the agent can't commit them.
 */
public final class TaskFiles
{
    public static final String FOLDER = ".shifting-pages";

    private TaskFiles() {}

    /** As {@link #write(Path, TaskFile)}, in the folder of a task that still has one. */
    public static SavedTaskFile write(AgentTask task, TaskFile attached)
    {
        checkState(task.worktreeRemovedAt().isEmpty(), "This task's folder is gone, so the file can't be saved");
        return write(task.worktree(), attached);
    }

    /** Writes the file under its name, or the next free one ({@code log-2.txt}), and returns where it went. */
    public static SavedTaskFile write(Path worktree, TaskFile attached)
    {
        Path folder = worktree.resolve(FOLDER);
        // A repository could hold the folder's name as a link to somewhere else; the file never follows it there.
        checkState(!Files.isSymbolicLink(folder), "%s in this task's folder is a link, so %s wasn't saved", FOLDER, attached.name());
        try {
            Files.createDirectories(folder);
            // Ours each time: a repository can bring a rule of its own, or a link in its place, which would let git see every file here.
            Path ignore = folder.resolve(".gitignore");
            Path ours = Files.createTempFile(folder, "", ".tmp");
            Files.writeString(ours, "*\n");
            Files.move(ours, ignore, StandardCopyOption.ATOMIC_MOVE);
            Path file = free(folder, attached.name());
            Files.write(file, attached.bytes(), StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
            return new SavedTaskFile(FOLDER + "/" + file.getFileName(), attached.bytes().length);
        }
        catch (IOException e) {
            throw new UncheckedIOException("Unable to save the file in the task's folder", e);
        }
    }

    /**
     * The start of a text saved here; empty when it is no longer there. The task's agent may write in the folder, so a link is never followed.
     *
     * @param path as {@link #write} returned it
     */
    public static Optional<String> read(AgentTask task, String path, int maximumBytes)
    {
        Path folder = task.worktree().resolve(FOLDER);
        String name = path.substring(path.lastIndexOf('/') + 1);
        if (!path.equals(FOLDER + "/" + name) || !Files.isDirectory(folder, LinkOption.NOFOLLOW_LINKS) || !Files.isRegularFile(folder.resolve(name), LinkOption.NOFOLLOW_LINKS)) {
            return Optional.empty();
        }
        try (InputStream text = Files.newInputStream(folder.resolve(name), StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS)) {
            return Optional.of(new String(text.readNBytes(maximumBytes), StandardCharsets.UTF_8));
        }
        catch (IOException e) {
            return Optional.empty();
        }
    }

    private static Path free(Path folder, String name)
    {
        String stem = name.contains(".") ? name.substring(0, name.lastIndexOf('.')) : name;
        String extension = name.substring(stem.length());
        Path file = folder.resolve(name);
        for (int copy = 2; Files.exists(file, LinkOption.NOFOLLOW_LINKS); copy++) {
            file = folder.resolve(stem + "-" + copy + extension);
        }
        return file;
    }
}
