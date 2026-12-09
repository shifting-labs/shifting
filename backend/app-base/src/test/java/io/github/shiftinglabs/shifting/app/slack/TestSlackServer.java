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
import io.github.shiftinglabs.shifting.core.domain.McpServerConfig;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TestSlackServer
{
    private final McpServerRegistry registry = mock(McpServerRegistry.class);
    private final SlackServer server = new SlackServer(registry);

    @Test
    void addsSlackOnceAsClaudesOwnClientForNoRepository()
    {
        when(registry.list(Optional.empty())).thenReturn(ImmutableList.of());

        server.register();

        verify(registry).save(Optional.empty(), new McpServerConfig("Slack", McpServerConfig.Transport.HTTP, "https://mcp.slack.com/mcp", ImmutableList.of(),
                McpServerConfig.Auth.OAUTH, Optional.of("1601185624273.8899143856786"), Optional.of(3118), false, ImmutableList.of()), Optional.empty(), Optional.empty());
    }

    @Test
    void keepsTheServerThatAlreadyReachesSlack()
    {
        McpServerView existing = new McpServerView("slack-1", "Work Slack", McpServerConfig.Transport.HTTP, "https://mcp.slack.com/mcp", ImmutableList.of(),
                McpServerConfig.Auth.OAUTH, Optional.empty(), Optional.empty(), false, false, false, ImmutableList.of());
        when(registry.list(Optional.empty())).thenReturn(ImmutableList.of(existing));

        server.register();

        verify(registry, never()).save(any(), any(), any(), any());
        assertThat(server.id()).contains("slack-1");
    }

    @Test
    void leavesAUsersServerOfTheSameNameAlone()
    {
        when(registry.list(Optional.empty())).thenReturn(ImmutableList.of());
        when(registry.save(any(), any(), any(), any())).thenThrow(new IllegalArgumentException("An MCP server with this name already exists"));

        server.register();

        assertThat(server.id()).isEmpty();
    }
}
