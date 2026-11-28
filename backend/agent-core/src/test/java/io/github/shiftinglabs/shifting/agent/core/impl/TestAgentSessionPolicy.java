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
import io.github.shiftinglabs.codej.Tool;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskDefaults;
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
import io.github.shiftinglabs.shifting.agent.spi.AgentSessionRef;
import io.github.shiftinglabs.shifting.agent.spi.ReviewBridge;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

import static io.github.shiftinglabs.shifting.agent.spi.AgentLaneId.ANTIGRAVITY_CLI;
import static io.github.shiftinglabs.shifting.agent.spi.AgentLaneId.CODEX_CLI;
import static io.github.shiftinglabs.shifting.agent.spi.AgentPermissionPolicy.AUTO;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class TestAgentSessionPolicy
{
    @ParameterizedTest
    @ValueSource(ints = {1, 3})
    void selectedMcpToolsStayInTheSessionForFollowUpTurns(int contractVersion, @TempDir Path root)
    {
        Tool search = Tool.withSchema("mcp_search", "Search the selected server", "{\"type\":\"object\"}", _ -> "ok");
        TaskToolCatalog.SessionTools selectedTools = new TaskToolCatalog.SessionTools(ImmutableList.of(search), "Use the selected server.");
        TaskToolCatalog tools = TaskToolCatalog.builder().mcpTools((task, approvals) -> selectedTools).build();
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
        assertThat(beforeSelection.sessionTools()).doesNotContain(search);
        assertThat(beforeSelection.scope().noSubagents()).isFalse();

        AgentTask selected = task.withDefaults(defaults.withMcpServerIds(ImmutableList.of("docs")), Instant.EPOCH);
        AgentSessionContext composer = policy.context(selected, user, approvals);
        assertThat(composer.sessionTools()).contains(search);
        assertThat(composer.scope().noSubagents()).isEqualTo(contractVersion == 1);

        for (DevelopmentTurnOrigin.Kind kind : DevelopmentTurnOrigin.Kind.values()) {
            AgentTurn generated = AgentTurn.accepted(TurnId.random(), id, "generated", settings, Instant.EPOCH)
                    .withDevelopmentOrigin(new DevelopmentTurnOrigin(kind, user.id()));
            AgentSessionContext context = policy.context(selected, generated, approvals);
            // The tools refuse to run in these turns; keeping them keeps the session the user's turn opened.
            assertThat(TaskSessions.plan(context, ImmutableMap.of()).key()).as("session for %s", kind).isEqualTo(TaskSessions.plan(composer, ImmutableMap.of()).key());
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void antigravityReviewUsesTheAppropriateCheckoutAccess(boolean borrowed, @TempDir Path root)
    {
        Tool finding = Tool.withSchema("review_save_finding", "Record a finding", "{\"type\":\"object\"}", _ -> "ok");
        TaskToolCatalog tools = TaskToolCatalog.builder().reviews(_ -> Optional.of(new ReviewBridge(ImmutableList.of(finding), "Save findings."))).build();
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
            var options = TaskSessions.plan(context, ImmutableMap.of()).options();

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
