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
package io.github.shiftinglabs.shifting.app.artifact;

import com.google.common.io.MoreFiles;
import com.google.common.io.RecursiveDeleteOption;
import io.github.shiftinglabs.shifting.agent.spi.AgentUnavailableException;
import io.github.shiftinglabs.shifting.app.agent.runtime.AgentProperties;
import io.github.shiftinglabs.shifting.app.context.ContextBaseline;
import io.github.shiftinglabs.shifting.app.context.ContextBuildService;
import io.github.shiftinglabs.shifting.app.git.command.GitCommandRunner;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceRepositoryService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static io.github.shiftinglabs.shifting.app.utils.ContextText.ellipsize;
import static java.util.Objects.requireNonNull;

/** Each workspace's artifact checkout, which artifact conversations read the repository in. */
@Component
class ArtifactCheckouts
{
    private static final Logger log = LoggerFactory.getLogger(ArtifactCheckouts.class);
    private static final int REASON = 200;

    private final WorkspaceRepositoryService repositories;
    private final ContextBuildService builds;
    private final GitCommandRunner git;
    private final Path checkouts;

    ArtifactCheckouts(WorkspaceRepositoryService repositories, ContextBuildService builds, GitCommandRunner git, AgentProperties properties)
    {
        this.repositories = requireNonNull(repositories, "repositories is null");
        this.builds = requireNonNull(builds, "builds is null");
        this.git = requireNonNull(git, "git is null");
        // Beside each run's own directory, where the drivers treat it as no task's checkout.
        this.checkouts = properties.runtimeRoot().toAbsolutePath().normalize().resolve("artifacts");
    }

    record Checkout(Path folder, String branch, String commit) {}

    /**
     * The workspace's artifact checkout at the default branch's head: a shared clone of the workspace's repository, which borrows its
     * objects and, unlike a worktree, is not registered with it. Its path never changes, because Claude finds a saved conversation by its
     * working directory.
     */
    Checkout checkout(String workspaceId)
    {
        Path repository = repositories.requireReadyRepository(workspaceId).repository();
        ContextBaseline baseline = builds.baseline(workspaceId)
                .orElseThrow(() -> new AgentUnavailableException("The repository's default branch is not readable yet"));
        Path folder = checkouts.resolve(workspaceId);
        try {
            return moved(repository, folder, baseline);
        }
        catch (AgentUnavailableException failure) {
            // A clone left half-made, or one whose borrowed objects the repository has since pruned, is made again once.
            log.info("Making the artifact checkout of workspace {} again: {}", workspaceId, failure.getMessage());
            delete(workspaceId);
            return moved(repository, folder, baseline);
        }
    }

    private Checkout moved(Path repository, Path folder, ContextBaseline baseline)
    {
        try {
            if (Files.notExists(folder.resolve(".git"))) {
                Files.createDirectories(checkouts);
                git(checkouts, "clone", "--shared", "--no-checkout", "--quiet", repository.toString(), folder.toString());
            }
        }
        catch (IOException failure) {
            throw new AgentUnavailableException("Could not prepare the artifact checkout", failure);
        }
        git(folder, "checkout", "--detach", "--force", "--quiet", baseline.sha());
        return new Checkout(folder, baseline.branch(), baseline.sha());
    }

    private void git(Path directory, String... arguments)
    {
        GitCommandRunner.Result result = git.run(directory, arguments);
        if (!result.successful()) {
            throw new AgentUnavailableException("Could not prepare the artifact checkout: " + ellipsize(result.output().strip(), REASON));
        }
    }

    void delete(String workspaceId)
    {
        Path folder = checkouts.resolve(workspaceId);
        try {
            if (Files.exists(folder)) {
                MoreFiles.deleteRecursively(folder, RecursiveDeleteOption.ALLOW_INSECURE);
            }
        }
        catch (IOException failure) {
            log.warn("Could not remove the artifact checkout of workspace {}", workspaceId, failure);
        }
    }
}
