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
package io.github.shiftinglabs.shifting.app.slack;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.codej.AgentEvent;
import io.github.shiftinglabs.codej.Approval;
import io.github.shiftinglabs.codej.ApprovalHandler;
import io.github.shiftinglabs.codej.Decision;
import io.github.shiftinglabs.codej.McpServer;
import io.github.shiftinglabs.codej.SessionOptions;
import io.github.shiftinglabs.codej.Source;
import io.github.shiftinglabs.codej.TurnResult;
import io.github.shiftinglabs.codej.Usage;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.AgentUnavailableException;
import io.github.shiftinglabs.shifting.app.agent.runtime.LaneAgents;
import io.github.shiftinglabs.shifting.app.mcp.McpLaneView;
import io.github.shiftinglabs.shifting.app.mcp.McpLanes;
import io.github.shiftinglabs.shifting.app.mcp.McpServerRegistry;
import io.github.shiftinglabs.shifting.app.service.settings.AgentModelSetting;
import io.github.shiftinglabs.shifting.app.service.settings.AgentModelType;
import io.github.shiftinglabs.shifting.app.service.settings.ModelSettingsService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TestSlackTurns
{
    private static final AgentLaneId CLAUDE = new AgentLaneId("claude");
    private static final Set<String> READ = ImmutableSet.of("slack_read_user_profile");

    private final SlackServer server = mock(SlackServer.class);
    private final McpServerRegistry registry = mock(McpServerRegistry.class);
    private final McpLanes mcpLanes = mock(McpLanes.class);
    private final LaneAgents lanes = mock(LaneAgents.class);
    private final ModelSettingsService models = mock(ModelSettingsService.class);
    private final SlackAgents agents = mock(SlackAgents.class);
    private final List<Object> published = new ArrayList<>();
    private final SlackTurns turns = new SlackTurns(server, registry, mcpLanes, lanes, models, agents, published::add);

    @TempDir
    private Path folder;

    @BeforeEach
    void setUp()
    {
        when(server.ids()).thenReturn(ImmutableList.of("slack-1"));
        when(server.mcpIds()).thenReturn(ImmutableList.of("slack-1"));
        when(registry.definition("slack-1")).thenReturn(new McpServer.Remote("slack", URI.create("https://mcp.slack.com/mcp")));
        messagesModel("claude");
        when(models.efforts("claude", "haiku")).thenReturn(ImmutableList.of("low", "medium", "high"));
    }

    @Test
    void offersOnlyTheNamedToolsAndReturnsWhatSlackGaveThem()
    {
        connected(ImmutableList.of("slack_read_user_profile", "slack_send_message", "slack_search_public"));
        AtomicReference<SessionOptions> options = new AtomicReference<>();
        when(lanes.answerInScratch(eq(CLAUDE), eq("slack"), any(), any(), any(), any())).thenAnswer(invocation -> {
            Function<Path, SessionOptions> build = invocation.getArgument(2);
            options.set(build.apply(folder));
            Consumer<AgentEvent> listener = invocation.getArgument(5);
            listener.accept(call("mcp__slack__slack_read_user_profile", AgentEvent.Activity.STARTED, "ignored"));
            listener.accept(call("mcp__slack__slack_read_user_profile", AgentEvent.Activity.COMPLETED, "User ID: U0DEMO7"));
            listener.accept(call("mcp__slack__slack_search_public", AgentEvent.Activity.COMPLETED, "not asked for"));
            return new LaneAgents.Answer(new TurnResult.Completed("done", Usage.NONE, Duration.ZERO), Optional.empty(), Usage.NONE);
        });

        assertThat(turns.run(ImmutableList.of("slack-1"), READ, "Call slack_read_user_profile.", Duration.ofMinutes(1)))
                .containsExactly(new SlackTurns.Result("slack-1", "User ID: U0DEMO7"));
        assertThat(published).containsExactly(new SlackTurns.Read(ImmutableList.of(new SlackTurns.Result("slack-1", "User ID: U0DEMO7"))));

        assertThat(options.get().mcpServers()).singleElement().extracting(McpServer::deniedTools).isEqualTo(ImmutableList.of("slack_send_message", "slack_search_public"));
        // The turn only makes the calls it is given, so the model's lowest effort does.
        assertThat(options.get().effort()).contains("low");
        assertThat(options.get().approvals().decide(toolUse("mcp__slack__slack_read_user_profile")).toCompletableFuture().join()).isEqualTo(Decision.ALLOW_ONCE);
        assertThat(options.get().approvals().decide(toolUse("mcp__slack__slack_send_message")).toCompletableFuture().join()).isEqualTo(Decision.DENY);
    }

    @Test
    void readsSeveralWorkspacesInOneTurnAndLeavesOutOneWhoseSignInEnded()
    {
        when(registry.definition("slack-2")).thenReturn(new McpServer.Remote("slack-2", URI.create("https://mcp.slack.com/mcp")));
        McpLaneView.Server first = new McpLaneView.Server("slack-1", McpLaneView.State.CONNECTED, Optional.empty(), ImmutableList.of("slack_read_user_profile"));
        McpLaneView.Server second = new McpLaneView.Server("slack-2", McpLaneView.State.CONNECTED, Optional.empty(), ImmutableList.of("slack_read_user_profile"));
        McpLaneView.Server ended = new McpLaneView.Server("slack-3", McpLaneView.State.SIGN_IN_NEEDED, Optional.empty(), ImmutableList.of());
        when(mcpLanes.status(ImmutableList.of("slack-1", "slack-2", "slack-3"), Optional.of(CLAUDE)))
                .thenReturn(ImmutableList.of(new McpLaneView(CLAUDE.value(), "Claude", McpLaneView.Agent.CLAUDE, Optional.empty(), ImmutableList.of(first, second, ended))));
        AtomicReference<SessionOptions> options = new AtomicReference<>();
        when(lanes.answerInScratch(eq(CLAUDE), eq("slack"), any(), any(), any(), any())).thenAnswer(invocation -> {
            Function<Path, SessionOptions> build = invocation.getArgument(2);
            options.set(build.apply(folder));
            Consumer<AgentEvent> listener = invocation.getArgument(5);
            listener.accept(call("mcp__slack-2__slack_read_user_profile", AgentEvent.Activity.COMPLETED, "User ID: U0OTHER"));
            listener.accept(call("mcp__slack__slack_read_user_profile", AgentEvent.Activity.COMPLETED, "User ID: U0DEMO7"));
            listener.accept(call("mcp__docs__slack_read_user_profile", AgentEvent.Activity.COMPLETED, "not a Slack server of the turn"));
            return new LaneAgents.Answer(new TurnResult.Completed("done", Usage.NONE, Duration.ZERO), Optional.empty(), Usage.NONE);
        });

        assertThat(turns.run(ImmutableList.of("slack-1", "slack-2", "slack-3"), READ, "Call slack_read_user_profile through each.", Duration.ofMinutes(1)))
                .containsExactly(new SlackTurns.Result("slack-2", "User ID: U0OTHER"), new SlackTurns.Result("slack-1", "User ID: U0DEMO7"));
        assertThat(options.get().mcpServers()).extracting(McpServer::name).containsExactly("slack", "slack-2");
        assertThat(turns.tool("slack-2", "slack_search_public_and_private")).isEqualTo("mcp__slack-2__slack_search_public_and_private");
    }

    @Test
    void readingDeniesEveryToolThatWritesAndApprovesOnlyReads()
    {
        connected(ImmutableList.of("slack_search_public_and_private", "slack_read_thread", "slack_list_user_channels", "slack_send_message",
                "slack_send_message_draft", "slack_create_canvas", "slack_add_reaction"));

        assertThat(turns.reading()).singleElement().extracting(McpServer::deniedTools)
                .isEqualTo(ImmutableList.of("slack_send_message", "slack_send_message_draft", "slack_create_canvas", "slack_add_reaction"));
        ApprovalHandler approvals = SlackTurns.approvals(SlackTurns::reads);
        assertThat(approvals.decide(toolUse("mcp__slack__slack_read_thread")).toCompletableFuture().join()).isEqualTo(Decision.ALLOW_ONCE);
        assertThat(approvals.decide(toolUse("mcp__slack__slack_send_message")).toCompletableFuture().join()).isEqualTo(Decision.DENY);
        assertThat(approvals.decide(toolUse("Bash")).toCompletableFuture().join()).isEqualTo(Decision.DENY);
    }

    @Test
    void runsEachWorkspaceOnItsOwnAgentOneAgentATurn()
    {
        AgentModelSetting work = new AgentModelSetting(AgentModelType.MESSAGES, true, "claude-account-work", "Claude (work)", "sonnet", "Sonnet", Optional.empty());
        when(agents.model("slack-2")).thenReturn(work);
        when(agents.model("slack-3")).thenReturn(work);

        assertThat(turns.byAgent(ImmutableList.of("slack-1", "slack-2", "slack-3")))
                .containsExactly(ImmutableList.of("slack-1"), ImmutableList.of("slack-2", "slack-3"));
        assertThat(turns.lane("slack-2")).isEqualTo(new AgentLaneId("claude-account-work"));
        assertThatThrownBy(() -> turns.run(ImmutableList.of("slack-1", "slack-2"), READ, "Call slack_read_user_profile.", Duration.ofMinutes(1)))
                .hasMessageContaining("one agent");
    }

    @Test
    void findsTheSlackServerTheAgentNames()
    {
        assertThat(turns.serverId("")).contains("slack-1");
        assertThat(turns.serverId("slack")).contains("slack-1");
        assertThat(turns.serverId("docs")).isEmpty();

        when(server.mcpIds()).thenReturn(ImmutableList.of("slack-1", "slack-2"));
        when(registry.definition("slack-2")).thenReturn(new McpServer.Remote("slack-2", URI.create("https://mcp.slack.com/mcp")));
        assertThat(turns.serverId("slack-2")).contains("slack-2");
        assertThat(turns.serverId("")).isEmpty();
    }

    @Test
    void runsACodexWorkspaceThroughItsSlackAppWithOnlyTheNamedTools()
    {
        AgentLaneId codex = new AgentLaneId("codex-account-1");
        when(server.codex("codex-slack-1")).thenReturn(true);
        when(agents.model("codex-slack-1")).thenReturn(new AgentModelSetting(AgentModelType.MESSAGES, true, codex.value(), "Codex", "gpt-5.5", "GPT-5.5", Optional.empty()));
        when(models.efforts(codex.value(), "gpt-5.5")).thenReturn(ImmutableList.of("low", "high"));
        AtomicReference<SessionOptions> options = new AtomicReference<>();
        when(lanes.answerInScratch(eq(codex), eq("slack"), any(), any(), any(), any())).thenAnswer(invocation -> {
            Function<Path, SessionOptions> build = invocation.getArgument(2);
            options.set(build.apply(folder));
            Consumer<AgentEvent> listener = invocation.getArgument(5);
            listener.accept(call("codex_apps/slack.slack_read_user_profile", AgentEvent.Activity.COMPLETED, "codex_apps/slack.slack_read_user_profile"));
            listener.accept(call("codex_apps/slack.slack_read_user_profile", AgentEvent.Activity.COMPLETED, "{\"result\":\"User ID: U0DEMO7\"}"));
            listener.accept(call("codex_apps/slack.slack_send_message", AgentEvent.Activity.COMPLETED, "not asked for"));
            return new LaneAgents.Answer(new TurnResult.Completed("done", Usage.NONE, Duration.ZERO), Optional.empty(), Usage.NONE);
        });

        assertThat(turns.run(ImmutableList.of("codex-slack-1"), READ, "Call slack_read_user_profile.", Duration.ofMinutes(1)))
                .containsExactly(new SlackTurns.Result("codex-slack-1", "{\"result\":\"User ID: U0DEMO7\"}"));
        assertThat(options.get().mcpServers()).isEmpty();
        assertThat(options.get().appTools()).containsExactly(Map.entry(SlackTurns.CODEX_SLACK_APP, ImmutableList.of("slack.slack_read_user_profile")));
        assertThat(options.get().effort()).contains("low");
        assertThat(turns.tool("codex-slack-1", "slack_search_public_and_private")).isEqualTo("mcp__codex_apps__slack_slack_search_public_and_private");
        verify(mcpLanes, never()).status(any(), any());
    }

    @Test
    void refusesAnAccountThatIsNotClaude()
    {
        messagesModel("codex");

        assertThatThrownBy(() -> turns.run(ImmutableList.of("slack-1"), READ, "Call slack_read_user_profile.", Duration.ofMinutes(1)))
                .isInstanceOf(AgentUnavailableException.class)
                .hasMessageContaining("Slack works with Claude only");
        verify(mcpLanes, never()).status(any(), any());
    }

    @Test
    void asksForASignInBeforeAnyTurn()
    {
        status(McpLaneView.State.SIGN_IN_NEEDED, ImmutableList.of());

        assertThatThrownBy(() -> turns.run(ImmutableList.of("slack-1"), READ, "Call slack_read_user_profile.", Duration.ofMinutes(1)))
                .isInstanceOf(AgentUnavailableException.class)
                .hasMessage("Sign in to Slack in Settings → Slack");
        verify(lanes, never()).answerInScratch(any(), any(), any(), any(), any(), any());
    }

    @Test
    void saysWhyWhenTheTurnReadNothing()
    {
        connected(ImmutableList.of("slack_read_user_profile"));
        when(lanes.answerInScratch(eq(CLAUDE), eq("slack"), any(), any(), any(), any()))
                .thenReturn(new LaneAgents.Answer(
                        new TurnResult.Failed(TurnResult.Failure.TIME_LIMIT, "The model did not answer in time", false, Duration.ZERO), Optional.empty(), Usage.NONE));

        assertThatThrownBy(() -> turns.run(ImmutableList.of("slack-1"), READ, "Call slack_read_user_profile.", Duration.ofMinutes(1)))
                .isInstanceOf(AgentUnavailableException.class)
                .hasMessage("Slack could not be read: The model did not answer in time");
    }

    private void messagesModel(String lane)
    {
        AgentModelSetting messages = new AgentModelSetting(AgentModelType.MESSAGES, false, lane, "Agent", "haiku", "Haiku", Optional.empty());
        when(agents.messages()).thenReturn(messages);
        when(agents.model(any())).thenReturn(messages);
    }

    private void connected(List<String> tools)
    {
        status(McpLaneView.State.CONNECTED, tools);
    }

    private void status(McpLaneView.State state, List<String> tools)
    {
        McpLaneView.Server slack = new McpLaneView.Server("slack-1", state, Optional.empty(), tools);
        when(mcpLanes.status(ImmutableList.of("slack-1"), Optional.of(CLAUDE)))
                .thenReturn(ImmutableList.of(new McpLaneView(CLAUDE.value(), "Claude", McpLaneView.Agent.CLAUDE, Optional.empty(), ImmutableList.of(slack))));
    }

    private static AgentEvent.ToolCall call(String tool, AgentEvent.Activity activity, String summary)
    {
        return new AgentEvent.ToolCall(Source.root(), "call-1", tool, activity, Optional.of(summary), Optional.empty(), Optional.empty());
    }

    private static Approval.ToolUse toolUse(String tool)
    {
        return new Approval.ToolUse(Source.root(), "", ImmutableSet.of(Decision.Kind.ALLOW_ONCE, Decision.Kind.DENY), tool, "{}");
    }
}
