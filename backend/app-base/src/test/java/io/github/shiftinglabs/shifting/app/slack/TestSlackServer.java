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
import io.github.shiftinglabs.shifting.app.mcp.McpServerRegistry;
import io.github.shiftinglabs.shifting.app.mcp.McpServerView;
import io.github.shiftinglabs.shifting.app.service.InMemoryAppSettingsStore;
import io.github.shiftinglabs.shifting.core.domain.McpServerConfig;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TestSlackServer
{
    private static final String URL = "https://mcp.slack.com/mcp";

    private final McpServerRegistry registry = mock(McpServerRegistry.class);
    private final InMemoryAppSettingsStore settings = new InMemoryAppSettingsStore();
    private final SlackServer server = new SlackServer(registry, settings);

    @Test
    void keepsCodexWorkspacesAfterTheMcpOnesAndRemovesOnlyTheOneNamed()
    {
        when(registry.list(Optional.empty())).thenReturn(ImmutableList.of(view("slack-1", "Slack", URL)));

        assertThat(server.addCodex()).isEqualTo("codex-slack-1");
        assertThat(server.addCodex()).isEqualTo("codex-slack-2");
        server.remove("codex-slack-1");

        assertThat(server.ids()).containsExactly("slack-1", "codex-slack-2");
        assertThat(server.mcpIds()).containsExactly("slack-1");
        assertThat(server.codex("codex-slack-2")).isTrue();
        assertThat(server.codex("slack-1")).isFalse();
        assertThat(server.addCodex()).isEqualTo("codex-slack-1");
        verify(registry, never()).remove(any());
    }

    @Test
    void addsNothingUntilTheUserAddsSlackThenNamesItSlackAsClaudesOwnClient()
    {
        when(registry.list(Optional.empty())).thenReturn(ImmutableList.of());
        assertThat(server.ids()).isEmpty();
        verify(registry, never()).save(any(), any(), any(), any());

        when(registry.save(Optional.empty(), slack("Slack"), Optional.empty(), Optional.empty())).thenReturn(ImmutableList.of(view("slack-1", "Slack", URL)));

        assertThat(server.add()).isEqualTo("slack-1");
    }

    @Test
    void leavesAUsersServerNamedSlackAlone()
    {
        McpServerView docs = view("docs-1", "Slack", "https://docs.example.com/mcp");
        when(registry.list(Optional.empty())).thenReturn(ImmutableList.of(docs));
        when(registry.save(Optional.empty(), slack("Slack 2"), Optional.empty(), Optional.empty())).thenReturn(ImmutableList.of(docs, view("slack-2", "Slack 2", URL)));

        assertThat(server.add()).isEqualTo("slack-2");
    }

    @Test
    void namesEachAddedWorkspaceAfterTheNamesTaken()
    {
        // A server of the user's already goes by "slack_2", which agents would know by the same name as "Slack 2".
        McpServerView docs = view("docs-1", "slack_2", "https://docs.example.com/mcp");
        when(registry.list(Optional.empty())).thenReturn(ImmutableList.of(docs, view("slack-1", "Slack", URL)));
        when(registry.save(Optional.empty(), slack("Slack 3"), Optional.empty(), Optional.empty()))
                .thenReturn(ImmutableList.of(docs, view("slack-1", "Slack", URL), view("slack-3", "Slack 3", URL)));

        assertThat(server.add()).isEqualTo("slack-3");
        assertThat(server.ids()).containsExactly("slack-1");
    }

    @Test
    void holdsAtMostFiveWorkspacesAndRemovesAnyOfThem()
    {
        when(registry.list(Optional.empty())).thenReturn(ImmutableList.of(view("slack-1", "Slack", URL), view("slack-2", "Slack 2", URL), view("slack-3", "Slack 3", URL),
                view("slack-4", "Slack 4", URL), view("slack-5", "Slack 5", URL)));

        assertThatThrownBy(server::add).hasMessageContaining("at most 5");
        server.remove("slack-2");
        verify(registry).remove("slack-2");

        when(registry.list(Optional.empty())).thenReturn(ImmutableList.of(view("slack-1", "Slack", URL)));
        server.remove("slack-1");
        verify(registry).remove("slack-1");
        assertThatThrownBy(() -> server.remove("docs-1")).hasMessageContaining("Unknown Slack workspace");
    }

    private static McpServerConfig slack(String name)
    {
        return new McpServerConfig(name, McpServerConfig.Transport.HTTP, URL, ImmutableList.of(), McpServerConfig.Auth.OAUTH, Optional.of("1601185624273.8899143856786"),
                Optional.of(3118), false, ImmutableList.of());
    }

    private static McpServerView view(String id, String name, String url)
    {
        return new McpServerView(id, name, McpServerConfig.Transport.HTTP, url, ImmutableList.of(), McpServerConfig.Auth.OAUTH, Optional.empty(), Optional.empty(), false,
                false, false, false, ImmutableList.of());
    }
}
