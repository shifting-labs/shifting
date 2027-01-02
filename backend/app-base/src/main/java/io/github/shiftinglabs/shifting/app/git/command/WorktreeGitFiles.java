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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static java.nio.charset.StandardCharsets.ISO_8859_1;

/**
 * Git's own files of a linked worktree, which an agent's sandbox may write so that the agent can commit. Shifting's Git runs there outside every
 * sandbox, with the user's rights, so what an agent left in them must not lead it anywhere else.
 */
final class WorktreeGitFiles
{
    private static final Logger log = LoggerFactory.getLogger(WorktreeGitFiles.class);
    private static final String GIT_DIRECTORY = "gitdir: ";
    private static final String BRANCH = "ref: refs/heads/";
    /** A worktree's own folder has some twenty files, and few more while an operation is open. */
    private static final int MOST_FILES = 10_000;

    private WorktreeGitFiles() {}

    /** Where Git keeps a linked worktree's own files; empty for a checkout whose {@code .git} is a folder, which no agent writes. */
    static Optional<Path> directory(Path worktree)
    {
        Path pointer = worktree.resolve(".git");
        if (!Files.isRegularFile(pointer, LinkOption.NOFOLLOW_LINKS)) {
            return Optional.empty();
        }
        return read(pointer).filter(text -> text.startsWith(GIT_DIRECTORY)).map(text -> worktree.resolve(text.substring(GIT_DIRECTORY.length())).normalize());
    }

    /**
     * The clone's own Git folder, which has the settings that name programs. Git reads where it is from a file beside the worktree's own, so an agent
     * could name another one there. Git is told instead, and this says where: a linked worktree's folder always lies in the {@code worktrees} of that one.
     */
    static Optional<Path> common(Path directory)
    {
        Path worktrees = directory.getParent();
        return worktrees != null && worktrees.endsWith("worktrees") ? Optional.of(worktrees.getParent()) : Optional.empty();
    }

    /**
     * Takes the links out of a worktree's Git files. Git never puts one there, but writes through it: a commit's message and the log of what moved
     * would land in any file of the user's that the link names.
     *
     * @return why Git must not run here at all
     */
    static Optional<String> withoutLinks(Path directory)
    {
        List<Path> links;
        try (Stream<Path> files = Files.walk(directory)) {
            List<Path> all = files.limit(MOST_FILES + 1).collect(toImmutableList());
            if (all.size() > MOST_FILES) {
                return Optional.of("Git's own folder of this checkout holds too many files: " + directory);
            }
            links = all.stream().filter(Files::isSymbolicLink).collect(toImmutableList());
        }
        catch (IOException | RuntimeException gone) {
            // Cleanup may take the worktree away meanwhile; Git then says what is missing.
            return Optional.empty();
        }
        Optional<Path> clone = common(directory);
        // Told where the clone is, Git still looks for its branches where this says.
        if (clone.isPresent() && !read(directory.resolve("commondir")).map(shared -> directory.resolve(shared).normalize()).equals(clone)) {
            return Optional.of("The file that names the clone of this checkout was changed: " + directory.resolve("commondir"));
        }
        Optional<String> branch = read(directory.resolve("HEAD")).filter(head -> head.startsWith(BRANCH)).map(head -> head.substring("ref: ".length()));
        Path common = clone.orElse(directory);
        List<Path> branchLog = branch.map(ref -> common.resolve("logs").resolve(ref)).filter(Files::isSymbolicLink).stream().toList();
        for (Path link : ImmutableList.<Path>builder().addAll(links).addAll(branchLog).build()) {
            try {
                log.warn("Removing a link among Git's own files: {}", link);
                Files.delete(link);
            }
            catch (IOException failure) {
                return Optional.of("Git's own files of this checkout hold a link that cannot be removed: " + link);
            }
        }
        // A branch that only names another one would have that one moved in its place.
        return branch.map(common::resolve).filter(ref -> Files.isSymbolicLink(ref) || read(ref).filter(text -> text.startsWith("ref:")).isPresent())
                .map(ref -> "The branch of this checkout leads to another one: " + ref);
    }

    private static Optional<String> read(Path file)
    {
        try {
            return Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) ? Optional.of(Files.readString(file, ISO_8859_1).strip()) : Optional.empty();
        }
        catch (IOException unreadable) {
            return Optional.empty();
        }
    }
}
