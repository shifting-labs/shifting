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
package io.github.shiftinglabs.shifting.app.mcp;

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.codej.Agent;
import io.github.shiftinglabs.codej.AgentException;
import io.github.shiftinglabs.codej.McpServer;
import io.github.shiftinglabs.codej.McpServerStatus;
import io.github.shiftinglabs.codej.McpSignIn;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.AgentUnavailableException;
import io.github.shiftinglabs.shifting.app.agent.runtime.LaneAgents;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;

import java.net.URI;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TestMcpLanes
{
    private static final AgentLaneId WORK = new AgentLaneId(AgentLaneId.CLAUDE_ACCOUNT_PREFIX + "11111111-1111-4111-8111-111111111111");
    private static final AgentLaneId CODEX = AgentLaneId.CODEX_CLI;
    private static final McpServer DOCS = new McpServer.Remote("docs", URI.create("https://mcp.example.com/mcp"));

    private final McpServerRegistry servers = mock(McpServerRegistry.class);
    private final LaneAgents lanes = mock(LaneAgents.class);
    private final Agent claude = mock(Agent.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final McpLanes mcp = new McpLanes(servers, lanes, events);

    TestMcpLanes()
    {
        when(servers.definition("docs-id")).thenReturn(DOCS);
        when(lanes.lanes()).thenReturn(ImmutableList.of(WORK, CODEX));
        when(lanes.label(WORK)).thenReturn("Claude · Work");
        when(lanes.label(CODEX)).thenReturn("Codex CLI");
        when(lanes.require(WORK)).thenReturn(claude);
        when(lanes.require(CODEX)).thenThrow(new AgentUnavailableException("Codex is not installed"));
    }

    @Test
    void reportsEachAccountAndWhatItFoundAndWhyAnAccountCheckedNothing()
    {
        McpServerStatus connected = new McpServerStatus("docs", McpServerStatus.State.CONNECTED, Optional.empty(), ImmutableList.of("search"));
        when(claude.mcpStatus(List.of(DOCS))).thenReturn(ImmutableList.of(connected));

        List<McpLaneView> views = mcp.status(ImmutableList.of("docs-id"), Optional.empty());

        assertThat(views).containsExactly(
                new McpLaneView(WORK.value(), "Claude · Work", McpLaneView.Agent.CLAUDE, Optional.empty(),
                        ImmutableList.of(new McpLaneView.Server("docs-id", McpLaneView.State.CONNECTED, Optional.empty(), ImmutableList.of("search")))),
                new McpLaneView(CODEX.value(), "Codex CLI", McpLaneView.Agent.CODEX, Optional.of("Codex is not installed"), ImmutableList.of()));
        assertThat(mcp.status(ImmutableList.of("docs-id"), Optional.of(WORK))).extracting(McpLaneView::laneId).containsExactly(WORK.value());
    }

    @Test
    void aSignInWaitsForTheBrowserUntilTheAgentConnectsAndCanBeCancelled()
    {
        CompletableFuture<McpServerStatus> result = new CompletableFuture<>();
        AtomicBoolean cancelled = new AtomicBoolean();
        when(claude.mcpSignIn(DOCS)).thenReturn(signIn(result, cancelled));
        McpServerStatus connected = new McpServerStatus("docs", McpServerStatus.State.CONNECTED, Optional.empty(), ImmutableList.of("search"));
        McpServerStatus needed = new McpServerStatus("docs", McpServerStatus.State.SIGN_IN_NEEDED, Optional.empty(), ImmutableList.of());
        when(claude.mcpStatus(ImmutableList.of(DOCS))).thenReturn(ImmutableList.of(connected)).thenReturn(ImmutableList.of(needed));

        assertThat(mcp.signIn("docs-id", WORK)).isEqualTo(URI.create("https://mcp.example.com/authorize?state=1"));
        assertThat(state()).isEqualTo(McpLaneView.State.WAITING);
        verify(claude, never()).mcpStatus(any());
        verify(events, never()).publishEvent(any(Object.class));
        result.complete(connected);
        assertThat(server()).isEqualTo(new McpLaneView.Server("docs-id", McpLaneView.State.CONNECTED, Optional.empty(), ImmutableList.of("search")));
        verify(events).publishEvent(new McpSignedIn("docs-id", WORK));

        CompletableFuture<McpServerStatus> second = new CompletableFuture<>();
        when(claude.mcpSignIn(DOCS)).thenReturn(signIn(second, cancelled));
        mcp.signIn("docs-id", WORK);
        mcp.cancel("docs-id", WORK);
        assertThat(cancelled).isTrue();
        second.completeExceptionally(new IllegalStateException("cancelled"));
        verify(events, times(1)).publishEvent(any(Object.class));
        assertThat(state()).isEqualTo(McpLaneView.State.SIGN_IN_NEEDED);
    }

    @Test
    void finishingWhileOtherServersAreCheckedCannotReturnAnEarlierSignInPrompt()
    {
        McpServer other = new McpServer.Remote("other", URI.create("https://other.example.com/mcp"));
        when(servers.definition("other-id")).thenReturn(other);
        CompletableFuture<McpServerStatus> result = new CompletableFuture<>();
        when(claude.mcpSignIn(DOCS)).thenReturn(signIn(result, new AtomicBoolean()));
        McpServerStatus connected = new McpServerStatus("docs", McpServerStatus.State.CONNECTED, Optional.empty(), ImmutableList.of("search"));
        McpServerStatus otherStatus = new McpServerStatus("other", McpServerStatus.State.CONNECTED, Optional.empty(), ImmutableList.of("list"));
        when(claude.mcpStatus(any())).thenAnswer(call -> {
            List<McpServer> requested = call.getArgument(0);
            McpServerStatus docs = result.getNow(new McpServerStatus("docs", McpServerStatus.State.SIGN_IN_NEEDED, Optional.empty(), ImmutableList.of()));
            result.complete(connected);
            return requested.stream().map(server -> server.equals(DOCS) ? docs : otherStatus).toList();
        });

        mcp.signIn("docs-id", WORK);
        assertThat(mcp.status(ImmutableList.of("docs-id", "other-id"), Optional.of(WORK)).getFirst().servers()).containsExactly(
                new McpLaneView.Server("docs-id", McpLaneView.State.WAITING, Optional.empty(), ImmutableList.of()),
                new McpLaneView.Server("other-id", McpLaneView.State.CONNECTED, Optional.empty(), ImmutableList.of("list")));
        verify(claude).mcpStatus(ImmutableList.of(other));
        assertThat(state()).isEqualTo(McpLaneView.State.CONNECTED);
    }

    @Test
    void aSignInTheAgentGaveUpOnShowsWhyUntilTheNextOneStarts()
    {
        CompletableFuture<McpServerStatus> result = new CompletableFuture<>();
        when(claude.mcpSignIn(DOCS)).thenReturn(signIn(result, new AtomicBoolean()));
        McpServerStatus needed = new McpServerStatus("docs", McpServerStatus.State.SIGN_IN_NEEDED, Optional.empty(), ImmutableList.of());
        when(claude.mcpStatus(List.of(DOCS))).thenReturn(ImmutableList.of(needed));

        mcp.signIn("docs-id", WORK);
        result.completeExceptionally(new AgentException("Claude could not sign in to docs: client authentication failed"));
        assertThat(server()).isEqualTo(new McpLaneView.Server("docs-id", McpLaneView.State.SIGN_IN_NEEDED,
                Optional.of("Claude could not sign in to docs: client authentication failed"), ImmutableList.of()));

        when(claude.mcpSignIn(DOCS)).thenReturn(signIn(new CompletableFuture<>(), new AtomicBoolean()));
        mcp.signIn("docs-id", WORK);
        mcp.cancel("docs-id", WORK);
        assertThat(server().detail()).isEmpty();
    }

    @Test
    void signsOutAndShowsTheAgentsOwnWordsWhenItCannot()
    {
        mcp.signOut("docs-id", WORK);
        verify(claude).mcpSignOut(DOCS);

        when(claude.mcpSignIn(DOCS)).thenThrow(new AgentException("Claude has no browser sign-in to offer for docs"));
        assertThatThrownBy(() -> mcp.signIn("docs-id", WORK)).isInstanceOf(AgentUnavailableException.class).hasMessage("Claude has no browser sign-in to offer for docs");

        // Removing a server signs out wherever an agent can and keeps going past one that cannot.
        doThrow(new AgentException("busy")).when(claude).mcpSignOut(DOCS);
        mcp.signOutEverywhere("docs-id");
        verify(claude, times(2)).mcpSignOut(DOCS);
    }

    private McpLaneView.State state()
    {
        return server().state();
    }

    private McpLaneView.Server server()
    {
        return mcp.status(ImmutableList.of("docs-id"), Optional.of(WORK)).getFirst().servers().getFirst();
    }

    private static McpSignIn signIn(CompletableFuture<McpServerStatus> result, AtomicBoolean cancelled)
    {
        return new McpSignIn()
        {
            @Override
            public URI url()
            {
                return URI.create("https://mcp.example.com/authorize?state=1");
            }

            @Override
            public CompletionStage<McpServerStatus> result()
            {
                return result;
            }

            @Override
            public void cancel()
            {
                cancelled.set(true);
                result.completeExceptionally(new AgentException("cancelled"));
            }
        };
    }
}
