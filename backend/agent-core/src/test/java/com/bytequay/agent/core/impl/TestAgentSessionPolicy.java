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
package com.bytequay.agent.core.impl;

import com.bytequay.agent.core.AgentTask;
import com.bytequay.agent.core.AgentTaskDefaults;
import com.bytequay.agent.core.AgentTurn;
import com.bytequay.agent.core.AgentTurnSettings;
import com.bytequay.agent.core.CodeQueryService;
import com.bytequay.agent.core.DevelopmentTurnOrigin;
import com.bytequay.agent.core.RepositoryIdentity;
import com.bytequay.agent.core.TaskId;
import com.bytequay.agent.core.TaskResources;
import com.bytequay.agent.core.TaskToolCatalog;
import com.bytequay.agent.core.TaskWorktree;
import com.bytequay.agent.core.TitleSource;
import com.bytequay.agent.core.TurnId;
import com.bytequay.agent.spi.AgentApprovalHandler;
import com.bytequay.agent.spi.AgentSessionContext;
import com.bytequay.agent.spi.AgentSessionRef;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.codej.Tool;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

import static com.bytequay.agent.spi.AgentLaneId.CODEX_CLI;
import static com.bytequay.agent.spi.AgentPermissionPolicy.AUTO;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class TestAgentSessionPolicy
{
    @ParameterizedTest
    @ValueSource(ints = {1, 3})
    void codexThreadOffersSelectedMcpToolsOnlyOnUserTurns(int contractVersion, @TempDir Path root)
    {
        Tool search = Tool.withSchema("mcp_search", "Search the selected server", "{\"type\":\"object\"}", _ -> "ok");
        TaskToolCatalog tools = TaskToolCatalog.builder().mcpTools((task, approvals) -> ImmutableList.of(search)).build();
        AgentSessionPolicy policy = new AgentSessionPolicy(mock(CodeQueryService.class), _ -> "Instructions", tools, ImmutableMap.of());
        TaskResources resources = new TaskResources(root, root.resolve("events"), root.resolve("blobs"), root.resolve("provider"));
        AgentApprovalHandler approvals = mock(AgentApprovalHandler.class);

        TaskId id = TaskId.random();
        TaskWorktree tree = new TaskWorktree(id, "workspace", RepositoryIdentity.valueOf("example/repo"), root.resolve(id.toString()), "bytequay/task/" + id, "a".repeat(40));
        AgentTaskDefaults defaults = AgentTaskDefaults.forPermission(AUTO);
        AgentTask task = AgentTask.created(id, true, Optional.empty(), "Development", TitleSource.USER, CODEX_CLI, tree, defaults, Instant.EPOCH)
                .withSessionReference(new AgentSessionRef(CODEX_CLI, contractVersion, "existing-thread"), Instant.EPOCH);
        AgentTurnSettings settings = new AgentTurnSettings(Optional.empty(), Optional.empty(), AUTO, Duration.ZERO, ImmutableList.of(), Optional.empty(), Optional.empty());
        AgentTurn user = AgentTurn.accepted(TurnId.random(), id, "user", settings, Instant.EPOCH);

        AgentSessionContext beforeSelection = policy.context(task, user, resources, approvals);
        assertThat(beforeSelection.sessionTools()).doesNotContain(search);
        assertThat(beforeSelection.scope().noSubagents()).isFalse();

        AgentTask selected = task.withDefaults(defaults.withMcpServerIds(ImmutableList.of("docs")), Instant.EPOCH);
        AgentSessionContext composer = policy.context(selected, user, resources, approvals);
        assertThat(composer.sessionTools()).contains(search);
        assertThat(composer.scope().noSubagents()).isEqualTo(contractVersion == 1);

        for (DevelopmentTurnOrigin.Kind kind : DevelopmentTurnOrigin.Kind.values()) {
            AgentTurn generated = AgentTurn.accepted(TurnId.random(), id, "generated", settings, Instant.EPOCH)
                    .withDevelopmentOrigin(new DevelopmentTurnOrigin(kind, user.id()));
            AgentSessionContext context = policy.context(selected, generated, resources, approvals);
            assertThat(context.sessionTools()).as("tools for %s", kind).doesNotContain(search);
            assertThat(context.scope().noSubagents()).as("legacy MCP isolation for %s", kind).isFalse();
        }
    }
}
