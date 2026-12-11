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

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

import static com.google.common.base.Preconditions.checkState;
import static java.nio.charset.StandardCharsets.UTF_8;

/**
 * Keeps the text of web pages attached to a task in its worktree, where its agent reads the parts it needs. The folder
 * carries its own {@code .gitignore} of everything, so git never sees the files and the agent can't commit them.
 */
public final class TaskPageFiles
{
    public static final String FOLDER = ".shifting-pages";

    private TaskPageFiles() {}

    /** Writes the page under its name, or the next free one ({@code log-2.txt}), and returns where it went. */
    public static PageFile write(Path worktree, PageText page)
    {
        Path folder = worktree.resolve(FOLDER);
        // A repository could hold the folder's name as a link to somewhere else; the text never follows it there.
        checkState(!Files.isSymbolicLink(folder), "%s in this task's folder is a link, so the page wasn't saved", FOLDER);
        byte[] bytes = page.text().getBytes(UTF_8);
        try {
            Files.createDirectories(folder);
            Path ignore = folder.resolve(".gitignore");
            if (!Files.exists(ignore, LinkOption.NOFOLLOW_LINKS)) {
                Files.writeString(ignore, "*\n");
            }
            Path file = free(folder, page.name());
            Files.write(file, bytes, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
            return new PageFile(FOLDER + "/" + file.getFileName(), bytes.length);
        }
        catch (IOException e) {
            throw new UncheckedIOException("Unable to save the page in the task's folder", e);
        }
    }

    private static Path free(Path folder, String name)
    {
        String stem = name.substring(0, name.length() - ".txt".length());
        Path file = folder.resolve(name);
        for (int copy = 2; Files.exists(file, LinkOption.NOFOLLOW_LINKS); copy++) {
            file = folder.resolve(stem + "-" + copy + ".txt");
        }
        return file;
    }
}
