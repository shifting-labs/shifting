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
import io.github.shiftinglabs.shifting.agent.spi.AgentUnavailableException;
import io.github.shiftinglabs.shifting.app.mcp.McpServerRegistry;
import io.github.shiftinglabs.shifting.app.mcp.McpServerView;
import io.github.shiftinglabs.shifting.core.domain.McpServerConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.IntStream;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static java.util.Objects.requireNonNull;

/**
 * Slack's own MCP server, one for each Slack workspace the user signs in to, kept in the MCP server list so Claude can sign in to it.
 * Shifting registers no Slack app and holds no Slack token: Claude signs in as its own approved Slack client and keeps each sign-in in its
 * profile under the server's name, so a server keeps the name it was made with.
 */
@Service
public class SlackServer
{
    static final int MAX_WORKSPACES = 5;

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

    /** Adds the first server once; it is offered to no repository's tasks, since other agents would sign in with a client not their own. */
    @EventListener(ApplicationReadyEvent.class)
    public synchronized void register()
    {
        if (!ids().isEmpty()) {
            return;
        }
        try {
            save(NAME);
        }
        catch (IllegalArgumentException failure) {
            // A server the user made under the same name stays theirs.
            log.warn("The Slack server was not added: {}", failure.getMessage());
        }
    }

    /** Adds a server for one more Slack workspace, named Slack 2, Slack 3 and on, and returns its id. */
    public synchronized String add()
    {
        checkArgument(ids().size() < MAX_WORKSPACES, "Add at most %s Slack workspaces", MAX_WORKSPACES);
        Set<String> taken = registry.list(Optional.empty()).stream().map(server -> McpServerRegistry.slug(server.name())).collect(toImmutableSet());
        String name = IntStream.iterate(2, number -> number + 1)
                .mapToObj(number -> NAME + " " + number)
                .filter(candidate -> !taken.contains(McpServerRegistry.slug(candidate)))
                .findFirst()
                .orElseThrow();
        return save(name).stream().filter(server -> server.name().equals(name)).findFirst().orElseThrow().id();
    }

    /** Removes one Slack workspace's server; the last one stays, so Slack can be signed in to again. */
    public synchronized void remove(String id)
    {
        List<String> ids = ids();
        checkArgument(ids.contains(id), "Unknown Slack workspace");
        checkArgument(ids.size() > 1, "The last Slack workspace stays");
        registry.remove(id);
    }

    /** The saved servers that reach Slack's endpoint, one per Slack workspace, in the order they are named. */
    public synchronized List<String> ids()
    {
        return registry.list(Optional.empty()).stream()
                .filter(server -> server.transport() == McpServerConfig.Transport.HTTP && server.target().equals(URL))
                .map(McpServerView::id)
                .collect(toImmutableList());
    }

    /** The first Slack workspace's server, which reading Slack and replying go through. */
    public String first()
    {
        return ids().stream().findFirst().orElseThrow(() -> new AgentUnavailableException("Slack is missing from Settings → MCP servers"));
    }

    private List<McpServerView> save(String name)
    {
        return registry.save(Optional.empty(), new McpServerConfig(name, McpServerConfig.Transport.HTTP, URL, ImmutableList.of(), McpServerConfig.Auth.OAUTH,
                Optional.of(CLIENT_ID), Optional.of(CALLBACK_PORT), false, ImmutableList.of()), Optional.empty(), Optional.empty());
    }
}
