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

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.codej.Tool;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskDefaults;
import io.github.shiftinglabs.shifting.agent.core.AgentTurn;
import io.github.shiftinglabs.shifting.agent.core.AgentTurnSettings;
import io.github.shiftinglabs.shifting.agent.core.DevelopmentTurnOrigin;
import io.github.shiftinglabs.shifting.agent.core.RepositoryIdentity;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TaskToolCatalog;
import io.github.shiftinglabs.shifting.agent.core.TaskWorktree;
import io.github.shiftinglabs.shifting.agent.core.TitleSource;
import io.github.shiftinglabs.shifting.agent.core.TurnId;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTurnStore;
import io.github.shiftinglabs.shifting.agent.spi.AgentApprovalHandler;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.AgentPermissionPolicy;
import io.github.shiftinglabs.shifting.agent.spi.AgentPermissionScope;
import io.github.shiftinglabs.shifting.agent.spi.ProviderApprovalDecision;
import io.github.shiftinglabs.shifting.agent.spi.SessionAccess;
import io.github.shiftinglabs.shifting.app.mcp.McpServerRegistry;
import io.github.shiftinglabs.shifting.app.mcp.McpServerView;
import io.github.shiftinglabs.shifting.app.mcp.McpServerView.Status;
import io.github.shiftinglabs.shifting.app.mcp.McpToolOffer;
import io.github.shiftinglabs.shifting.core.domain.McpServerConfig.Auth;
import io.github.shiftinglabs.shifting.core.domain.McpServerConfig.Transport;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

import static io.github.shiftinglabs.shifting.agent.spi.ProviderApprovalRequest.Decision.ALLOW_ONCE;
import static io.github.shiftinglabs.shifting.agent.spi.ProviderApprovalRequest.Decision.DENY;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class TestTaskMcpTools
{
    private static final String WORKSPACE = "repo-a";
    private static final List<String> SELECTED = ImmutableList.of("server");
    private static final McpToolOffer SEARCH = new McpToolOffer("server", "Team docs", "Search.Documents", "Search docs", "{\"type\":\"object\"}", "rev");
    private static final AgentPermissionScope ATTENDED = new AgentPermissionScope(AgentPermissionPolicy.AUTO, SessionAccess.FULL, false, false);
    private final AgentTaskStore tasks = mock(AgentTaskStore.class);
    private final McpServerRegistry servers = mock(McpServerRegistry.class);
    private final AgentTurnStore turns = mock(AgentTurnStore.class);
    private final TaskToolCatalog catalog = TaskToolCatalog.builder().mcpTools(new TaskMcpTools(tasks, turns, servers)::forTask).build();
    private final AgentTurnSettings settings = new AgentTurnSettings(Optional.empty(), Optional.empty(), AgentPermissionPolicy.AUTO, Duration.ZERO, ImmutableList.of(),
            Optional.empty(), Optional.empty());
    private final AgentTurn userTurn = AgentTurn.accepted(TurnId.random(), TaskId.random(), "user", settings, Instant.EPOCH);

    TestTaskMcpTools()
    {
        when(turns.findActive(any())).thenReturn(Optional.of(userTurn));
    }

    @ParameterizedTest
    @ValueSource(strings = {"claude", "codex", "deepseek-key-test"})
    void offersTheSelectedToolAndUsesTheSameApprovalAcrossLanes(String lane)
            throws Exception
    {
        AgentTask task = task(lane);
        when(servers.tools(WORKSPACE, SELECTED)).thenReturn(ImmutableList.of(SEARCH));
        when(tasks.require(task.id())).thenReturn(task);
        when(servers.call(WORKSPACE, SELECTED, "server", SEARCH.name(), "rev", "{}")).thenReturn("found");
        AgentApprovalHandler approve = (request, timeout) -> {
            assertThat(request.title()).isEqualTo("Team docs · Search.Documents");
            assertThat(request.detail()).isEqualTo("{}");
            assertThat(request.availableDecisions()).containsExactly(ALLOW_ONCE, DENY);
            return CompletableFuture.completedFuture(ProviderApprovalDecision.allow());
        };
        Tool tool = catalog.forSession(task, ATTENDED, approve).tools().getFirst();
        assertThat(tool.name()).matches("mcp_search_documents_[a-f0-9]{16}");
        assertThat(tool.subagents()).isFalse();
        assertThat(tool.inputSchema()).isEqualTo(SEARCH.inputSchema());
        assertThat(tool.call("{}")).isEqualTo("found");
    }

    @Test
    void denialAndChangesWhileAnApprovalIsOpen()
            throws Exception
    {
        AgentTask task = task("codex");
        when(servers.tools(WORKSPACE, SELECTED)).thenReturn(ImmutableList.of(SEARCH));
        AgentApprovalHandler deny = (request, timeout) -> CompletableFuture.completedFuture(ProviderApprovalDecision.deny());
        Tool tool = catalog.forSession(task, ATTENDED, deny).tools().getFirst();
        assertThatThrownBy(() -> tool.call("{}")).hasMessageContaining("not approved");
        verifyNoInteractions(tasks);

        List<String> cleared = ImmutableList.of();
        AgentApprovalHandler deselectThenApprove = (request, timeout) -> {
            when(tasks.require(task.id())).thenReturn(task.withDefaults(task.defaults().withMcpServerIds(cleared), Instant.now()));
            return CompletableFuture.completedFuture(ProviderApprovalDecision.allow());
        };
        when(servers.call(WORKSPACE, cleared, "server", SEARCH.name(), "rev", "{}")).thenThrow(new IllegalArgumentException("Selection revoked"));
        Tool stale = catalog.forSession(task, ATTENDED, deselectThenApprove).tools().getFirst();
        assertThatThrownBy(() -> stale.call("{}")).hasMessageContaining("Selection revoked");
        verify(servers).call(WORKSPACE, cleared, "server", SEARCH.name(), "rev", "{}");
    }

    @Test
    void followUpTurnsCannotCallTheUsersServers()
    {
        AgentTask task = task("codex");
        when(servers.tools(WORKSPACE, SELECTED)).thenReturn(ImmutableList.of(SEARCH));
        AgentTurn draft = AgentTurn.accepted(TurnId.random(), task.id(), "draft", settings, Instant.EPOCH)
                .withDevelopmentOrigin(new DevelopmentTurnOrigin(DevelopmentTurnOrigin.Kind.CREATE_DRAFT_PR, userTurn.id()));
        when(turns.findActive(task.id())).thenReturn(Optional.of(draft));
        AgentApprovalHandler approvals = mock(AgentApprovalHandler.class);
        Tool tool = catalog.forSession(task, ATTENDED, approvals).tools().getFirst();
        assertThatThrownBy(() -> tool.call("{}")).hasMessage("MCP tools run only in turns the user sends");
        verifyNoInteractions(approvals);
        verify(servers, never()).call(any(), any(), any(), any(), any(), any());
    }

    @Test
    void namesSelectedServersThatHaveNoToolsYet()
    {
        AgentTask task = task("claude");
        McpServerView connecting = new McpServerView("server", "Team docs", Transport.HTTP, "https://example.test/mcp", ImmutableList.of(),
                Auth.OAUTH, Optional.empty(), Optional.empty(), false, false, ImmutableList.of(WORKSPACE), Status.CONNECTING, ImmutableList.of(), Optional.empty());
        when(servers.list(Optional.of(WORKSPACE))).thenReturn(ImmutableList.of(connecting));
        AgentApprovalHandler deny = (request, timeout) -> CompletableFuture.completedFuture(ProviderApprovalDecision.deny());
        TaskToolCatalog.SessionTools offered = catalog.forSession(task, ATTENDED, deny);
        assertThat(offered.tools()).noneMatch(tool -> tool.name().startsWith("mcp_"));
        assertThat(offered.instructions()).contains("Team docs (still connecting)");
    }

    @Test
    void backgroundTasksAndReviewsDoNotDiscoverExternalTools()
    {
        AgentTask task = task("codex");
        AgentApprovalHandler deny = (request, timeout) -> CompletableFuture.completedFuture(ProviderApprovalDecision.deny());
        catalog.forSession(task, new AgentPermissionScope(AgentPermissionPolicy.CI_AUTOFIX, SessionAccess.FULL, false, false), deny);
        catalog.forSession(task, new AgentPermissionScope(AgentPermissionPolicy.AUTO, SessionAccess.REVIEW_READ_ONLY, true, false), deny);
        catalog.forSession(task.withDefaults(task.defaults().withMcpServerIds(ImmutableList.of()), Instant.now()), ATTENDED, deny);
        verifyNoInteractions(servers);
    }

    private static AgentTask task(String lane)
    {
        TaskId id = TaskId.random();
        TaskWorktree tree = new TaskWorktree(id, WORKSPACE, new RepositoryIdentity("owner", "repo"),
                Path.of("/tmp", id.toString()), "bytequay/task/" + id, "a".repeat(40));
        return AgentTask.created(id, true, Optional.empty(), "Task", TitleSource.USER, new AgentLaneId(lane), tree,
                AgentTaskDefaults.forPermission(AgentPermissionPolicy.AUTO).withMcpServerIds(SELECTED), Instant.EPOCH);
    }
}
