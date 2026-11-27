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

import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskDefaults;
import io.github.shiftinglabs.shifting.agent.core.AgentTurn;
import io.github.shiftinglabs.shifting.agent.core.AgentTurnSettings;
import io.github.shiftinglabs.shifting.agent.core.DevelopmentTurnOrigin;
import io.github.shiftinglabs.shifting.agent.core.RepositoryIdentity;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TurnId;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.AgentPermissionPolicy;
import io.github.shiftinglabs.shifting.app.git.command.GitCommandRunner;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceRelationships;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceRepositoryContext;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceRepositoryService;
import io.github.shiftinglabs.shifting.core.domain.RepoRef;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.hosting.HostingServer;
import io.github.shiftinglabs.shifting.core.review.AgentReview;
import io.github.shiftinglabs.shifting.core.review.AgentReviewStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;

import static io.github.shiftinglabs.shifting.agent.core.AgentTaskFixtures.created;
import static io.github.shiftinglabs.shifting.app.git.GitTestSupport.configureUser;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TestRelatedWorkspaceContext
{
    @TempDir
    Path repository;

    @Test
    void suppliesExactLocalCommitsAndVersionInstructionsWithoutMovingTheRelatedCheckout()
            throws Exception
    {
        GitCommandRunner git = new GitCommandRunner();
        command(git, "init", "-q");
        configureUser(repository, "Test", "test@example.com");
        Files.writeString(repository.resolve("API.txt"), "old API");
        command(git, "add", "API.txt");
        command(git, "commit", "-qm", "Old API");
        String old = command(git, "rev-parse", "HEAD");
        command(git, "tag", "v1");
        Files.writeString(repository.resolve("API.txt"), "new API");
        command(git, "commit", "-qam", "New API");
        String next = command(git, "rev-parse", "HEAD");
        command(git, "update-ref", "refs/remotes/origin/main", next);
        var relationships = mock(WorkspaceRelationships.class);
        var repositories = mock(WorkspaceRepositoryService.class);
        Workspace workspace = new Workspace("warehouse", "Warehouse", 2, RepoRef.of("upstream", "repository"), Optional.empty(), Optional.empty(),
                2, RepoRef.of("upstream", "repository"), Workspace.Topology.DIRECT, "main", "https://github.com/upstream/repository.git",
                Optional.empty(), Optional.empty(), "/managed/warehouse", Optional.empty(), Optional.empty(), 0, Instant.EPOCH, Instant.EPOCH, HostingServer.GITHUB_COM);
        when(relationships.related("repository")).thenReturn(ImmutableList.of(
                new WorkspaceRelationships.Related("warehouse", WorkspaceRelationships.Position.DEPENDENCY, "Version in pom.xml")));
        when(relationships.requireReadable("repository", "warehouse")).thenReturn(workspace);
        when(repositories.requireLocalRepository("warehouse")).thenReturn(new WorkspaceRepositoryContext("warehouse", repository, 2,
                RepoRef.of("upstream", "repository"), OptionalLong.empty(), RepoRef.of("upstream", "repository"), "origin", "origin", "main", ImmutableList.of()));
        var reviews = mock(AgentReviewStore.class);
        var context = new RelatedWorkspaceContext(relationships, repositories, reviews, git, new ObjectMapper());
        AgentTask task = created(TaskId.random(), Optional.of("repository"), true, "Upgrade Warehouse", new AgentLaneId("codex"),
                new RepositoryIdentity("owner", "repository"), repository,
                new AgentTaskDefaults(Optional.empty(), Optional.empty(), AgentPermissionPolicy.AUTO, Optional.empty(), Optional.empty()), Instant.EPOCH);
        AgentTurn turn = AgentTurn.accepted(TurnId.random(), task.id(), "user", new AgentTurnSettings(Optional.empty(), Optional.empty(),
                AgentPermissionPolicy.AUTO, Duration.ofHours(1), ImmutableList.of(), Optional.empty(), Optional.empty()), Instant.EPOCH);
        String input = context.append(task, turn, "Investigate the upgrade");
        assertThat(input).startsWith("Investigate the upgrade").contains(repository.toString(), next, "Version in pom.xml", "upstream/repository", "DEPENDENCY")
                .doesNotContain("SEARCH/READ");
        assertThat(context.instructions(task)).contains("NOT the version this project uses", "unknown mappings", "SEARCH/READ", "Memory is current advice", "verify its sources");
        // A generated follow-up continues the turn that already listed the links.
        AgentTurn followUp = turn.withDevelopmentOrigin(new DevelopmentTurnOrigin(DevelopmentTurnOrigin.Kind.AUTO_COMMIT, TurnId.random()));
        assertThat(context.append(task, followUp, "Commit the change")).isEqualTo("Commit the change");
        String mappedVersion = command(git, "rev-parse", "v1^{commit}");
        command(git, "tag", "-f", "v1", next);
        assertThat(command(git, "rev-parse", "v1^{commit}")).isEqualTo(next);
        assertThat(mappedVersion).isEqualTo(old);
        assertThat(command(git, "show", mappedVersion + ":API.txt")).isEqualTo("old API");
        assertThat(command(git, "diff", old, next, "--", "API.txt")).contains("-old API", "+new API");
        assertThat(command(git, "rev-parse", "HEAD")).isEqualTo(next);
        command(git, "update-ref", "-d", "refs/remotes/origin/main");
        assertThat(context.append(task, turn, "Investigate")).contains("unavailable", "synchronize").doesNotContain("\"commit\":");
        command(git, "update-ref", "refs/remotes/origin/main", next);
        when(relationships.related("repository")).thenReturn(ImmutableList.of());
        when(relationships.unrelatedWatched("repository")).thenReturn(ImmutableList.of(workspace));
        assertThat(context.append(task, turn, "Read another watched project")).contains("\"position\":\"WATCHED\"", next, "upstream/repository")
                .doesNotContain("guidance");
        assertThat(context.instructions(task)).contains("WATCHED has no link");
        // A review's own steps stay on its diff; a question asked in its conversation reads other projects too.
        AgentTask reviewer = created(TaskId.random(), Optional.of("repository"), false, "Review", new AgentLaneId("codex"),
                new RepositoryIdentity("owner", "repository"), repository,
                new AgentTaskDefaults(Optional.empty(), Optional.empty(), AgentPermissionPolicy.AUTO, Optional.empty(), Optional.empty()), Instant.EPOCH);
        when(reviews.findReviewByTask(reviewer.id().toString())).thenReturn(Optional.of(new AgentReview("review", "repository", "owner/repository", OptionalInt.of(1),
                OptionalLong.empty(), reviewer.id().toString(), Optional.empty(), AgentReview.State.OPEN, false, Optional.empty(), Optional.empty(), Optional.empty(), 0,
                Instant.EPOCH, Instant.EPOCH, Optional.empty(), Optional.empty())));
        AgentTurn question = AgentTurn.accepted(TurnId.random(), reviewer.id(), "user", turn.settings().orElseThrow(), Instant.EPOCH);
        AgentTurn step = AgentTurn.accepted(TurnId.random(), reviewer.id(), "review-step:run-1:1", turn.settings().orElseThrow(), Instant.EPOCH);
        assertThat(context.append(reviewer, question, "Compare with the internal fork")).contains("\"position\":\"WATCHED\"", next);
        assertThat(context.append(reviewer, step, "Review the diff")).isEqualTo("Review the diff");
        assertThat(context.instructions(reviewer)).contains("WATCHED has no link");
        AgentTask unattended = created(TaskId.random(), Optional.of("repository"), false, "Fix CI", new AgentLaneId("codex"),
                new RepositoryIdentity("owner", "repository"), repository,
                new AgentTaskDefaults(Optional.empty(), Optional.empty(), AgentPermissionPolicy.AUTO, Optional.empty(), Optional.empty()), Instant.EPOCH);
        AgentTurn repair = AgentTurn.accepted(TurnId.random(), unattended.id(), "ci", turn.settings().orElseThrow(), Instant.EPOCH);
        assertThat(context.append(unattended, repair, "Fix CI")).isEqualTo("Fix CI");
        when(relationships.unrelatedWatched("repository")).thenReturn(ImmutableList.of());
        assertThat(context.append(task, turn, "No related workspaces")).isEqualTo("No related workspaces");
        assertThat(context.instructions(task)).isEmpty();
    }

    private String command(GitCommandRunner git, String... args)
    {
        var result = git.run(repository, args);
        assertThat(result.successful()).as(result.output()).isTrue();
        return result.output().strip();
    }
}
