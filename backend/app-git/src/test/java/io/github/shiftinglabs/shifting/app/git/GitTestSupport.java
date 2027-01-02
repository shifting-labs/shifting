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

import io.github.shiftinglabs.shifting.app.access.RepositoryDisclosure;
import io.github.shiftinglabs.shifting.app.git.command.GitCommandRunner;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static com.google.common.base.Preconditions.checkArgument;
import static java.nio.file.StandardOpenOption.APPEND;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Plain git plumbing for tests that build throwaway repositories. */
public final class GitTestSupport
{
    private static final GitCommandRunner GIT = new GitCommandRunner();

    private GitTestSupport() {}

    public static GitPublicationCheck publicationBlocking(GitCommandRunner runner, String workspaceId, String reference)
    {
        RepositoryDisclosure disclosure = mock(RepositoryDisclosure.class);
        when(disclosure.forWorkspace(workspaceId)).thenReturn(text -> checkArgument(!text.contains(reference), "Private reference"));
        return new GitPublicationCheck(runner, disclosure);
    }

    public static String git(Path directory, String... arguments)
    {
        return gitOutput(directory, arguments).strip();
    }

    public static String gitOutput(Path directory, String... arguments)
    {
        GitCommandRunner.Result result = GIT.run(directory, arguments);
        assertThat(result.exitCode()).as("git %s: %s", String.join(" ", arguments), result.output()).isZero();
        assertThat(result.truncated()).isFalse();
        return result.output();
    }

    public static Path initRepository(Path root)
            throws IOException
    {
        git(root.getParent(), "init", "--quiet", "-b", "main", root.toString());
        configureUser(root, "Shifting Test", "shifting@example.com");
        return root.toRealPath();
    }

    /** Sets fixture identity without launching two more Git processes for each new repository. */
    public static void configureUser(Path repository, String name, String email)
            throws IOException
    {
        Files.writeString(repository.resolve(".git/config"), "\n[user]\n\tname = " + name + "\n\temail = " + email + "\n", StandardCharsets.UTF_8, APPEND);
    }

    public static Path cloneFork(Path source, Path root)
            throws IOException
    {
        git(root.getParent(), "clone", "--quiet", "--origin", "upstream",
                "--config", "user.name=Shifting Test", "--config", "user.email=shifting@example.com", source.toString(), root.toString());
        return root.toRealPath();
    }

    public static void write(Path repository, String path, String content)
    {
        write(repository.resolve(path), content);
    }

    public static void write(Path file, String content)
    {
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, content, StandardCharsets.UTF_8);
        }
        catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static void commit(Path repository, String subject)
    {
        git(repository, "add", "-A");
        git(repository, "commit", "--quiet", "-m", subject);
    }

    public static String commitFile(Path repository, String path, String content, String subject)
    {
        write(repository, path, content);
        commit(repository, subject);
        return head(repository);
    }

    /** Puts a commit on top with exactly these words, this name and this time zone, as anybody can write one; {@code git commit} tidies or refuses some. */
    public static String rawCommit(Path repository, String author, String zone, String message)
    {
        String who = author + " <someone@example.com> 1767000000 " + zone;
        Path commit = repository.resolve(".git/raw-commit");
        write(commit, "tree " + git(repository, "rev-parse", "HEAD^{tree}") + "\nparent " + head(repository) + "\nauthor " + who + "\ncommitter " + who + "\n\n" + message);
        String sha = git(repository, "hash-object", "-t", "commit", "-w", commit.toString());
        git(repository, "reset", "--quiet", "--hard", sha);
        return sha;
    }

    public static String head(Path repository)
    {
        return git(repository, "rev-parse", "HEAD");
    }
}
