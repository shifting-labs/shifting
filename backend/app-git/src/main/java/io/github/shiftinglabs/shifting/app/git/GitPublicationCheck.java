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
import io.github.shiftinglabs.shifting.app.access.RepositoryDisclosure;
import io.github.shiftinglabs.shifting.app.agent.TaskFiles;
import io.github.shiftinglabs.shifting.app.git.command.GitCommandRunner;
import io.github.shiftinglabs.shifting.app.git.command.GitCommandRunner.Result;
import io.github.shiftinglabs.shifting.app.git.command.GitText;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.time.Duration;
import java.util.function.Consumer;
import java.util.regex.Pattern;

import static com.google.common.base.Preconditions.checkArgument;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkSha;
import static java.nio.charset.StandardCharsets.UTF_8;
import static java.util.Objects.requireNonNull;

/** Checks the exact objects a managed branch push adds, while its checkout may already have moved on. */
@Component
public class GitPublicationCheck
{
    // A deletion and its hunk's function context may contain the very value a cleanup removes.
    // Only LF delimits patch lines. A bare CR inside an added line must not hide the following text.
    private static final Pattern REMOVED_OR_CONTEXT = Pattern.compile("^(?:-|@@).*", Pattern.MULTILINE | Pattern.UNIX_LINES);
    private static final int BATCH_BYTES = 256 * 1024;
    private static final int MAXIMUM_RECORD_BYTES = 16 * 1024 * 1024;

    private final GitCommandRunner git;
    private final RepositoryDisclosure disclosure;

    public GitPublicationCheck(GitCommandRunner git, RepositoryDisclosure disclosure)
    {
        this.git = requireNonNull(git, "git is null");
        this.disclosure = requireNonNull(disclosure, "disclosure is null");
    }

    /** A lookup can send a new branch name to the provider before Git has published it. */
    public void checkBranch(String workspaceId, String branch)
    {
        disclosure.forWorkspace(workspaceId).accept(branch);
    }

    public void check(String workspaceId, Path repository, String branch, String baseSha, String headSha, String... accompanyingText)
    {
        Consumer<String> inspect = disclosure.forWorkspace(workspaceId);
        inspect.accept(branch);
        for (String text : accompanyingText) {
            inspect.accept(text);
        }
        checkSha(baseSha, "baseSha");
        checkSha(headSha, "headSha");
        // What was attached to a task is for its agent alone. Git ignores it, but another rule can come with a commit, and force passes any.
        // A Mac takes another spelling for the same folder, and Git keeps the spelling of the repository.
        Result attached = git.runLocalBoundedStdout(repository, Duration.ofMinutes(1), GitCommandRunner.MAXIMUM_OUTPUT_BYTES, ImmutableList.of(
                "log", "--no-show-signature", "--format=", "--name-only", "--no-renames", "--cc", "--diff-filter=d",
                baseSha + ".." + headSha, "--not", "--remotes", "--", ":(icase)" + TaskFiles.FOLDER));
        checkArgument(attached.successful() && !attached.truncated(), "Push blocked because the complete outgoing history could not be checked");
        GitText.lines(attached.output()).stream().filter(path -> !path.isEmpty() && !path.equalsIgnoreCase(TaskFiles.FOLDER + "/.gitignore")).findFirst().ifPresent(path -> {
            throw new IllegalArgumentException("Push blocked because a commit holds a file that was attached to the task: " + path + ". Take it out of the commits first.");
        });
        // A later commit may remove a disclosure that remains in history. Include merges and force a text diff
        // even for paths marked binary, without running any configured text converters or external diff drivers.
        Result history = git.streamLocalStdout(repository, Duration.ofMinutes(1), ImmutableList.of(
                "-c", "core.quotePath=false", "log", "--format=raw", "--no-notes", "--no-show-signature", "--no-decorate", "--encoding=none",
                "--patch", "--diff-merges=first-parent", "--root", "--no-color", "--text", "--no-textconv", "--no-ext-diff", "--no-renames",
                "--ignore-submodules=none", "--unified=0", "--inter-hunk-context=0", baseSha + ".." + headSha, "--"), input -> inspectHistory(input, inspect));
        checkArgument(history.successful() && !history.truncated(), "Push blocked because the complete outgoing history could not be checked");
    }

    private static void inspectHistory(InputStream input, Consumer<String> inspect)
            throws IOException
    {
        // Split only between complete patch lines. Git indents every line of a raw commit message, so a wrapped
        // title or credential stays together even if Git writes it in several chunks.
        ByteArrayOutputStream batch = new ByteArrayOutputStream();
        byte[] bytes = new byte[8192];
        boolean lineStart = true;
        int recordBytes = 0;
        int read;
        while ((read = input.read(bytes)) >= 0) {
            int start = 0;
            for (int i = 0; i < read; i++) {
                if (lineStart && bytes[i] != ' ') {
                    recordBytes = 0;
                    if (batch.size() + i - start >= BATCH_BYTES) {
                        batch.write(bytes, start, i - start);
                        inspect.accept(REMOVED_OR_CONTEXT.matcher(batch.toString(UTF_8)).replaceAll(""));
                        batch.reset();
                        start = i;
                    }
                }
                recordBytes++;
                checkArgument(recordBytes <= MAXIMUM_RECORD_BYTES, "Push blocked because a single patch line or commit message is too large to inspect");
                lineStart = bytes[i] == '\n';
            }
            batch.write(bytes, start, read - start);
        }
        inspect.accept(REMOVED_OR_CONTEXT.matcher(batch.toString(UTF_8)).replaceAll(""));
    }
}
