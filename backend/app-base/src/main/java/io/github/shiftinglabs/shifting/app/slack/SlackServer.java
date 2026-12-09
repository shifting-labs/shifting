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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

import java.util.Optional;

import static java.util.Objects.requireNonNull;

/**
 * Slack's own MCP server, kept in the MCP server list so Claude can sign in to it. Shifting registers no Slack app and holds no Slack
 * token: Claude signs in as its own approved Slack client and keeps the sign-in in its profile.
 */
@Service
public class SlackServer
{
    private static final Logger log = LoggerFactory.getLogger(SlackServer.class);
    private static final String URL = "https://mcp.slack.com/mcp";
    // Claude Code's Slack client. Slack signs in only clients it approved, and returns only to this client's registered port.
    private static final String CLIENT_ID = "1601185624273.8899143856786";
    private static final int CALLBACK_PORT = 3118;
    private static final String NAME = "Slack";

    private final McpServerRegistry registry;

    public SlackServer(McpServerRegistry registry)
    {
        this.registry = requireNonNull(registry, "registry is null");
    }

    /** Adds the server once; it is offered to no repository's tasks, since other agents would sign in with a client not their own. */
    @EventListener(ApplicationReadyEvent.class)
    public synchronized void register()
    {
        if (id().isPresent()) {
            return;
        }
        try {
            registry.save(Optional.empty(), new McpServerConfig(NAME, McpServerConfig.Transport.HTTP, URL, ImmutableList.of(), McpServerConfig.Auth.OAUTH,
                    Optional.of(CLIENT_ID), Optional.of(CALLBACK_PORT), false, ImmutableList.of()), Optional.empty(), Optional.empty());
        }
        catch (IllegalArgumentException failure) {
            // A server the user made under the same name stays theirs.
            log.warn("The Slack server was not added: {}", failure.getMessage());
        }
    }

    /** The saved server that reaches Slack's endpoint. */
    public synchronized Optional<String> id()
    {
        return registry.list(Optional.empty()).stream()
                .filter(server -> server.transport() == McpServerConfig.Transport.HTTP && server.target().equals(URL))
                .map(McpServerView::id)
                .findFirst();
    }
}
