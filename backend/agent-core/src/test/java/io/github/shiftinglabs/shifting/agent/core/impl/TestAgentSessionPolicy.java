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
package io.github.shiftinglabs.shifting.agent.core.impl;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.codej.Access;
import io.github.shiftinglabs.codej.McpServer;
import io.github.shiftinglabs.codej.Tool;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskDefaults;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskFixtures;
import io.github.shiftinglabs.shifting.agent.core.AgentTurn;
import io.github.shiftinglabs.shifting.agent.core.AgentTurnSettings;
import io.github.shiftinglabs.shifting.agent.core.CodeQueryService;
import io.github.shiftinglabs.shifting.agent.core.DevelopmentTurnOrigin;
import io.github.shiftinglabs.shifting.agent.core.RepositoryIdentity;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TaskToolCatalog;
import io.github.shiftinglabs.shifting.agent.core.TaskWorktree;
import io.github.shiftinglabs.shifting.agent.core.TitleSource;
import io.github.shiftinglabs.shifting.agent.core.TurnId;
import io.github.shiftinglabs.shifting.agent.spi.AgentApprovalHandler;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.AgentPermissionPolicy;
import io.github.shiftinglabs.shifting.agent.spi.AgentSessionRef;
import io.github.shiftinglabs.shifting.agent.spi.CodeQuery;
import io.github.shiftinglabs.shifting.agent.spi.ReviewBridge;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.concurrent.atomic.AtomicBoolean;

import static io.github.shiftinglabs.shifting.agent.spi.AgentLaneId.ANTIGRAVITY_CLI;
import static io.github.shiftinglabs.shifting.agent.spi.AgentLaneId.CODEX_CLI;
import static io.github.shiftinglabs.shifting.agent.spi.AgentPermissionPolicy.AUTO;
import static io.github.shiftinglabs.shifting.agent.spi.AgentPermissionPolicy.CI_AUTOFIX;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TestAgentSessionPolicy
{
    private static final List<Path> CLOSED_FILES = ImmutableList.of(Path.of("/data/credentials.key"));

    @ParameterizedTest
    @ValueSource(ints = {1, 3})
    void selectedMcpServersStayInTheSessionForFollowUpTurns(int contractVersion, @TempDir Path root)
    {
        McpServer docs = new McpServer.Remote("docs", URI.create("https://mcp.example.com/mcp"));
        TaskToolCatalog tools = AgentTaskFixtures.toolCatalog().mcpServers(task -> task.defaults().mcpServerIds().isEmpty() ? ImmutableList.of() : ImmutableList.of(docs)).build();
        AgentSessionPolicy policy = new AgentSessionPolicy(mock(CodeQueryService.class), _ -> "Instructions", tools, ImmutableMap.of());
        AgentApprovalHandler approvals = mock(AgentApprovalHandler.class);

        TaskId id = TaskId.random();
        TaskWorktree tree = new TaskWorktree(id, "workspace", RepositoryIdentity.valueOf("example/repo"), root.resolve(id.toString()), "shifting/task/" + id, "a".repeat(40));
        AgentTaskDefaults defaults = AgentTaskDefaults.forPermission(AUTO);
        AgentTask task = AgentTask.created(id, true, Optional.empty(), "Development", TitleSource.USER, CODEX_CLI, tree, defaults, Instant.EPOCH)
                .withSessionReference(new AgentSessionRef(CODEX_CLI, contractVersion, "existing-thread"), Instant.EPOCH);
        AgentTurnSettings settings = new AgentTurnSettings(Optional.empty(), Optional.empty(), AUTO, Duration.ZERO, ImmutableList.of(), Optional.empty(), Optional.empty());
        AgentTurn user = AgentTurn.accepted(TurnId.random(), id, "user", settings, Instant.EPOCH);

        AgentSessionContext beforeSelection = policy.context(task, user, approvals);
        assertThat(beforeSelection.mcpServers()).isEmpty();

        AgentTask selected = task.withDefaults(defaults.withMcpServerIds(ImmutableList.of("docs")), Instant.EPOCH);
        AgentSessionContext composer = policy.context(selected, user, approvals);
        // The agent connects to the server itself, so its subagents keep working beside it.
        assertThat(composer.mcpServers()).containsExactly(docs);
        assertThat(composer.scope().noSubagents()).isFalse();
        assertThat(TaskSessions.plan(composer, ImmutableMap.of(), CLOSED_FILES).options().mcpServers()).containsExactly(docs);
        assertThat(TaskSessions.plan(composer, ImmutableMap.of(), CLOSED_FILES).key()).isNotEqualTo(TaskSessions.plan(beforeSelection, ImmutableMap.of(), CLOSED_FILES).key());

        for (DevelopmentTurnOrigin.Kind kind : DevelopmentTurnOrigin.Kind.values()) {
            AgentTurn generated = AgentTurn.accepted(TurnId.random(), id, "generated", settings, Instant.EPOCH)
                    .withDevelopmentOrigin(new DevelopmentTurnOrigin(kind, user.id()));
            AgentSessionContext context = policy.context(selected, generated, approvals);
            // Keeping the servers keeps the session the user's turn opened; the agent's own reviewer decides their calls.
            assertThat(TaskSessions.plan(context, ImmutableMap.of(), CLOSED_FILES).key()).as("session for %s", kind)
                    .isEqualTo(TaskSessions.plan(composer, ImmutableMap.of(), CLOSED_FILES).key());
        }
    }

    @Test
    void aTaskThatHoldsSomethingPrivateInAPublicRepositoryPublishesOnlyThroughShifting(@TempDir Path root)
    {
        TaskId id = TaskId.random();
        TaskWorktree tree = new TaskWorktree(id, "workspace", RepositoryIdentity.valueOf("example/repo"), root.resolve(id.toString()), "shifting/task/" + id, "a".repeat(40));
        AgentTask task = AgentTask.created(id, true, Optional.empty(), "Development", TitleSource.USER, CODEX_CLI, tree, AgentTaskDefaults.forPermission(AUTO), Instant.EPOCH);

        AgentSessionContext open = context(AgentTaskFixtures.toolCatalog().build(), task);
        assertThat(open.scope().githubCommands()).isTrue();
        assertThat(open.scope().holdsPrivate()).isFalse();

        AgentSessionContext closed = context(AgentTaskFixtures.toolCatalog().privateGiven(task::equals).build(), task);
        assertThat(closed.scope().holdsPrivate()).isTrue();
        assertThat(closed.scope().reviewSandboxedCommands()).isTrue();
        assertThat(closed.scope().standingInstructions()).contains("never push, create or edit PRs");
        assertThat(closed.managedInstructions()).contains("its own\nrepository is public");
        var options = TaskSessions.plan(closed, ImmutableMap.of("HOME", "/home/ana"), CLOSED_FILES).options();
        assertThat(options.deniedCommands()).contains("gh", "glab", "git push");
        assertThat(options.deniedReads()).contains(Path.of("/home/ana/.config/gh"), Path.of("/home/ana/.config/glab-cli"), Path.of("/home/ana/.ssh"));

        // A task from an issue publishes through Shifting too, and its commands stay as they are.
        AgentSessionContext issue = context(AgentTaskFixtures.toolCatalog().issueBound(_ -> true).build(), task);
        assertThat(issue.scope().publicationProtected()).isTrue();
        assertThat(issue.scope().holdsPrivate()).isFalse();
        assertThat(issue.scope().reviewSandboxedCommands()).isFalse();
        assertThat(issue.scope().deniedCommands()).contains("gh").doesNotContain("glab");

        // One side of an early backport: no way to the host, and no look into the other side's folders.
        Path fork = Path.of("/managed/fork");
        AgentSessionContext side = context(AgentTaskFixtures.toolCatalog().hostClosed(task::equals).closedFolders(_ -> ImmutableList.of(fork)).build(), task);
        assertThat(side.scope().publicationProtected()).isTrue();
        assertThat(side.managedInstructions()).doesNotContain("This task holds something private");
        var walled = TaskSessions.plan(side, ImmutableMap.of("HOME", "/home/ana"), CLOSED_FILES).options();
        assertThat(walled.deniedCommands()).contains("gh", "glab", "git push");
        assertThat(walled.deniedReads()).contains(fork, Path.of("/home/ana/.config/gh"), Path.of("/home/ana/.ssh"));
    }

    @Test
    void workHeldForTheUserHasNoWayOutOfThisMac(@TempDir Path root)
    {
        TaskId id = TaskId.random();
        TaskWorktree tree = new TaskWorktree(id, "workspace", RepositoryIdentity.valueOf("example/repo"), root.resolve(id.toString()), "shifting/task/" + id, "a".repeat(40));
        AgentTask task = AgentTask.created(id, true, Optional.empty(), "Development", TitleSource.USER, CODEX_CLI, tree, AgentTaskDefaults.forPermission(AUTO), Instant.EPOCH);
        TaskToolCatalog tools = AgentTaskFixtures.toolCatalog().mcpServers(_ -> ImmutableList.of(new McpServer.Remote("docs", URI.create("https://mcp.example.com/mcp")))).build();
        assertThat(context(tools, task).scope().githubCommands()).isTrue();

        AgentSessionContext held = context(tools, task, AUTO, AgentTurn.HELD_PREFIX + "prepare:1");

        assertThat(held.scope().githubCommands()).isFalse();
        assertThat(held.mcpServers()).isEmpty();
        // Its question is on the card with the answers.
        assertThat(held.asksUser()).isFalse();
        var options = TaskSessions.plan(held, ImmutableMap.of("HOME", "/home/ana"), CLOSED_FILES).options();
        assertThat(options.deniedCommands()).contains("gh", "git push", "git credential");
        assertThat(options.deniedReads()).contains(Path.of("/home/ana/.config/gh"), Path.of("/home/ana/.ssh"));
    }

    @Test
    void aRepairKeepsItsOwnOrdersWhenTheUserNamesSomethingPrivate(@TempDir Path root)
    {
        TaskId id = TaskId.random();
        TaskWorktree tree = new TaskWorktree(id, "workspace", RepositoryIdentity.valueOf("example/repo"), root.resolve(id.toString()), "shifting/task/" + id, "a".repeat(40));
        AgentTask task = AgentTask.created(id, false, Optional.empty(), "Repair", TitleSource.USER, CODEX_CLI, tree, AgentTaskDefaults.forPermission(CI_AUTOFIX), Instant.EPOCH);
        AtomicBoolean asked = new AtomicBoolean();

        AgentSessionContext context = context(AgentTaskFixtures.toolCatalog().privateGiven(_ -> asked.compareAndSet(false, true)).build(), task, CI_AUTOFIX);

        // The tools ask the gate, so it has to hear of the turn.
        assertThat(asked).isTrue();
        assertThat(context.scope().standingInstructions()).contains("Shifting CI Repair Scope");
        assertThat(context.scope().reviewerRules()).isEmpty();
        assertThat(context.scope().deniedCommands()).contains("gh", "git push");
    }

    @Test
    void aReviewInTheDevelopersCheckoutIsAskedToo(@TempDir Path root)
    {
        TaskId developer = TaskId.random();
        TaskWorktree tree = new TaskWorktree(developer, "workspace", RepositoryIdentity.valueOf("example/repo"), root.resolve(developer.toString()),
                "shifting/task/" + developer, "a".repeat(40));
        AgentTask task = AgentTask.created(TaskId.random(), false, Optional.empty(), "Review", TitleSource.USER, CODEX_CLI, tree, AgentTaskDefaults.forPermission(AUTO),
                Instant.EPOCH);
        AtomicBoolean asked = new AtomicBoolean();

        AgentSessionContext context = context(AgentTaskFixtures.toolCatalog().privateGiven(_ -> asked.compareAndSet(false, true)).build(), task);

        // What it was given is kept for the developer's next turn. It has no command line of the host anyway.
        assertThat(asked).isTrue();
        assertThat(context.scope().holdsPrivate()).isFalse();
        assertThat(context.scope().deniedCommands()).contains("gh", "git push");
    }

    @Test
    void aReviewThatHoldsSomethingPrivateKeepsItsOwnOrdersWithoutTheHostsCommandLine(@TempDir Path root)
    {
        TaskId id = TaskId.random();
        TaskWorktree tree = new TaskWorktree(id, "workspace", RepositoryIdentity.valueOf("example/repo"), root.resolve(id.toString()), "shifting/task/" + id, "a".repeat(40));
        AgentTask task = AgentTask.created(id, false, Optional.empty(), "Review", TitleSource.USER, CODEX_CLI, tree, AgentTaskDefaults.forPermission(AUTO), Instant.EPOCH);
        Tool read = Tool.withSchema("review_get_context", "Read", "{\"type\":\"object\"}", _ -> "{}").forSubagents();
        TaskToolCatalog tools = AgentTaskFixtures.toolCatalog().reviews(_ -> Optional.of(new ReviewBridge(ImmutableList.of(read), "Save findings."))).privateGiven(_ -> true)
                .build();

        AgentSessionContext context = context(tools, task);

        assertThat(context.scope().noSubagents()).isFalse();
        assertThat(context.scope().readOnlySubagents()).isTrue();

        assertThat(context.scope().standingInstructions()).contains("This is a private code review",
                "gh, glab and every saved login are closed to this review", "says out of everything that is published").doesNotContain("Route publication");
        assertThat(context.scope().reviewerRules()).hasSizeGreaterThan(1);
        assertThat(context.managedInstructions()).doesNotContain("This task holds something private");
        var options = TaskSessions.plan(context, ImmutableMap.of("HOME", "/home/ana"), CLOSED_FILES).options();
        assertThat(options.deniedCommands()).contains("gh", "glab", "git push", "git commit");
        assertThat(options.deniedReads()).contains(Path.of("/home/ana/.config/gh"));
    }

    private static AgentSessionContext context(TaskToolCatalog tools, AgentTask task)
    {
        return context(tools, task, AUTO);
    }

    private static AgentSessionContext context(TaskToolCatalog tools, AgentTask task, AgentPermissionPolicy policy)
    {
        return context(tools, task, policy, "user");
    }

    private static AgentSessionContext context(TaskToolCatalog tools, AgentTask task, AgentPermissionPolicy policy, String key)
    {
        AgentTurnSettings settings = new AgentTurnSettings(Optional.empty(), Optional.empty(), policy, Duration.ZERO, ImmutableList.of(), Optional.empty(), Optional.empty());
        return new AgentSessionPolicy(mock(CodeQueryService.class), _ -> "Instructions", tools, ImmutableMap.of())
                .context(task, AgentTurn.accepted(TurnId.random(), task.id(), key, settings, Instant.EPOCH), mock(AgentApprovalHandler.class));
    }

    /** What a pull request builds runs in the sandbox only, so nothing of it may lie where a build outside finds it. */
    @Test
    void codeUnderReviewReachesNeitherTheEditorNorAnySharedBuildCache(@TempDir Path home)
            throws IOException
    {
        Path root = home.toRealPath();
        TaskId id = TaskId.random();
        TaskWorktree tree = new TaskWorktree(id, "workspace", RepositoryIdentity.valueOf("example/repo"), root.resolve(id.toString()), "shifting/task/" + id, "a".repeat(40));
        AgentTask task = AgentTask.created(id, false, Optional.empty(), "Review", TitleSource.USER, CODEX_CLI, tree, AgentTaskDefaults.forPermission(AUTO), Instant.EPOCH);
        AgentTurnSettings settings = new AgentTurnSettings(Optional.empty(), Optional.empty(), AUTO, Duration.ZERO, ImmutableList.of(), Optional.empty(), Optional.empty());
        AgentTurn turn = AgentTurn.accepted(TurnId.random(), task.id(), "user", settings, Instant.EPOCH);
        for (boolean review : new boolean[] {true, false}) {
            CodeQueryService queries = mock(CodeQueryService.class);
            when(queries.query(any(), any(), anyBoolean())).thenReturn("{}");
            TaskToolCatalog tools = review ? AgentTaskFixtures.toolCatalog().reviews(_ -> Optional.of(new ReviewBridge(ImmutableList.of(), "Save findings."))).build()
                    : AgentTaskFixtures.toolCatalog().build();
            AgentSessionContext context = new AgentSessionPolicy(queries, _ -> "Instructions", tools, ImmutableMap.of("HOME", root.toString()))
                    .context(task, turn, mock(AgentApprovalHandler.class));
            CodeQuery query = new CodeQuery(CodeQuery.Operation.SYMBOLS, "Main.java", Optional.of("Main"), OptionalInt.empty(), OptionalInt.empty(), 20);
            context.codeQueries().orElseThrow().query().apply(query);
            verify(queries).query(tree, query, !review);
            // A review writes none of the shared build caches; development keeps them all.
            for (String cache : new String[] {".m2/repository", ".gradle/caches", ".npm/_cacache"}) {
                assertThat(context.scope().writableRoots().contains(root.resolve(cache))).as(cache).isEqualTo(!review);
            }
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void antigravityReviewUsesTheAppropriateCheckoutAccess(boolean borrowed, @TempDir Path root)
    {
        Tool finding = Tool.withSchema("review_save_finding", "Record a finding", "{\"type\":\"object\"}", _ -> "ok");
        TaskToolCatalog tools = AgentTaskFixtures.toolCatalog().reviews(_ -> Optional.of(new ReviewBridge(ImmutableList.of(finding), "Save findings."))).build();
        AgentSessionPolicy policy = new AgentSessionPolicy(mock(CodeQueryService.class), _ -> "Instructions", tools, ImmutableMap.of());
        for (AgentLaneId lane : ImmutableList.of(ANTIGRAVITY_CLI, new AgentLaneId(AgentLaneId.ANTIGRAVITY_ACCOUNT_PREFIX + "11111111-1111-4111-8111-111111111111"))) {
            TaskId id = TaskId.random();
            TaskId owner = borrowed ? TaskId.random() : id;
            TaskWorktree tree = new TaskWorktree(owner, "workspace", RepositoryIdentity.valueOf("example/repo"), root.resolve(owner.toString()),
                    "shifting/task/" + owner, "a".repeat(40));
            AgentTask task = AgentTask.created(id, false, Optional.empty(), "Review", TitleSource.USER, lane, tree,
                    AgentTaskDefaults.forPermission(AUTO), Instant.EPOCH);
            AgentTurnSettings settings = new AgentTurnSettings(Optional.empty(), Optional.empty(), AUTO, Duration.ZERO, ImmutableList.of(), Optional.empty(), Optional.empty());
            AgentTurn turn = AgentTurn.accepted(TurnId.random(), id, "user", settings, Instant.EPOCH);
            var context = policy.context(task, turn, mock(AgentApprovalHandler.class));
            var options = TaskSessions.plan(context, ImmutableMap.of(), CLOSED_FILES).options();

            assertThat(options.access()).isEqualTo(borrowed ? Access.READ_ONLY : Access.WORKSPACE_WRITE);
            assertThat(options.approveEveryCommand()).isEqualTo(!borrowed);
            assertThat(options.approveEveryEdit()).isEqualTo(!borrowed);
            assertThat(options.webSearch()).isFalse();
            assertThat(options.commits()).isFalse();
            assertThat(options.deniedReads()).isNotEmpty();
            assertThat(options.deniedCommands()).contains("git commit", "git push");
            assertThat(options.tools()).anyMatch(tool -> tool.name().equals(finding.name()));
        }
    }
}
