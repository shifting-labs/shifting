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
package io.github.shiftinglabs.shifting.app.google;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.shifting.app.mcp.McpServerRegistry;
import io.github.shiftinglabs.shifting.app.mcp.McpServerView;
import io.github.shiftinglabs.shifting.core.domain.McpServerConfig;
import io.github.shiftinglabs.shifting.integration.google.GoogleAccount;
import io.github.shiftinglabs.shifting.integration.google.impl.WorkspaceConnector;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TestGoogleAgentServers
{
    private static final String ONE = "0d6c6a54-5d2b-4b8e-9a51-1d7f5e0e2c11";
    private static final String TWO = "7a1f0c2e-3b4d-4e5f-8a9b-0c1d2e3f4a5b";
    private static final Path SCRIPT = Path.of("/Users/me/Library/Application Support/Shifting/google-accounts/connector.cjs");
    private final McpServerRegistry registry = mock(McpServerRegistry.class);
    private final WorkspaceConnector connector = mock(WorkspaceConnector.class);
    private final List<McpServerView> servers = new ArrayList<>();
    private final GoogleAgentServers agents = new GoogleAgentServers(registry, connector);

    TestGoogleAgentServers()
    {
        when(connector.bootstrap()).thenReturn(SCRIPT);
        when(connector.agentCommand(anyString())).thenAnswer(call -> ImmutableList.of("/opt/homebrew/bin/node", SCRIPT.toString(), "/ext/index.js", "/root",
                call.getArgument(0)));
        when(registry.list(Optional.empty())).thenAnswer(call -> ImmutableList.copyOf(servers));
        when(registry.save(eq(Optional.empty()), any(), eq(Optional.empty()), any())).thenAnswer(call -> {
            McpServerConfig config = call.getArgument(1);
            servers.add(view("server-" + servers.size(), config.name(), config.target(), config.args()));
            return ImmutableList.copyOf(servers);
        });
    }

    @Test
    void addsOneServerPerAccountOnceTheRegistryIsReady()
    {
        agents.accountsChanged(ImmutableList.of(account(ONE, "jamie@example.com")));
        verify(registry, never()).save(any(), any(), any(), any());

        agents.start();

        verify(registry).save(eq(Optional.empty()), eq(new McpServerConfig("Google Workspace · jamie@example.com", McpServerConfig.Transport.STDIO, "/opt/homebrew/bin/node",
                ImmutableList.of(SCRIPT.toString(), "/ext/index.js", "/root", ONE), McpServerConfig.Auth.NONE, Optional.empty(), Optional.empty(), true, ImmutableList.of())),
                eq(Optional.empty()), eq(Optional.of(ImmutableMap.of("BROWSER", "www-browser"))));
        verify(registry, timeout(2000)).connect("server-0");
        assertThat(agents.serverId(ONE)).contains("server-0");

        agents.accountsChanged(ImmutableList.of(account(ONE, "jamie@example.com")));
        assertThat(servers).hasSize(1);
    }

    @Test
    void removesTheServerOfAnAccountThatLeftAndKeepsTheUsersOwn()
    {
        servers.add(view("mine", "Google Workspace · jamie@example.com", "/opt/homebrew/bin/node", ImmutableList.of(SCRIPT.toString(), "/ext/index.js", "/root", ONE)));
        servers.add(view("theirs", "Docs", "npx", ImmutableList.of("docs-mcp")));
        agents.start();

        agents.accountsChanged(ImmutableList.of(account(TWO, "jamie.lee@example.org")));

        verify(registry).remove("mine");
        verify(registry, never()).remove("theirs");
        assertThat(servers).extracting(McpServerView::name).contains("Google Workspace · jamie.lee@example.org");
    }

    private static GoogleAccount account(String profile, String email)
    {
        return new GoogleAccount(profile, "people/" + email, email, "Jamie Lee", GoogleAccount.State.READY, Optional.empty());
    }

    private static McpServerView view(String id, String name, String target, List<String> args)
    {
        return new McpServerView(id, name, McpServerConfig.Transport.STDIO, target, args, McpServerConfig.Auth.NONE, Optional.empty(), Optional.empty(), true, true,
                ImmutableList.of(), McpServerView.Status.DISCONNECTED, ImmutableList.of(), Optional.empty());
    }
}
