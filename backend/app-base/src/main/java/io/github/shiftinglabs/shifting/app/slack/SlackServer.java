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

import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.app.mcp.McpServerRegistry;
import io.github.shiftinglabs.shifting.app.mcp.McpServerView;
import io.github.shiftinglabs.shifting.app.service.settings.JsonSettings;
import io.github.shiftinglabs.shifting.core.domain.McpServerConfig;
import io.github.shiftinglabs.shifting.core.store.AppSettingsStore;
import io.github.shiftinglabs.shifting.support.JsonContracts;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static java.util.Objects.requireNonNull;

/**
 * The Slack workspaces the user adds, none until they add Slack. One reached through Claude is Slack's own MCP server, kept in the MCP
 * server list so Claude can sign in to it: Shifting registers no Slack app and holds no Slack token, Claude signs in as its own approved
 * Slack client and keeps each sign-in in its profile under the server's name, so a server keeps the name it was made with. One reached
 * through Codex is the Slack app the user connected to their ChatGPT account in the Codex app, so Shifting keeps only its id.
 */
@Service
public class SlackServer
{
    static final int MAX_WORKSPACES = 5;

    private static final String URL = "https://mcp.slack.com/mcp";
    // Claude Code's Slack client. Slack signs in only clients it approved, and returns only to this client's registered port.
    private static final String CLIENT_ID = "1601185624273.8899143856786";
    private static final int CALLBACK_PORT = 3118;
    private static final String NAME = "Slack";
    private static final String CODEX_KEY = "slack.codex";
    private static final String CODEX_PREFIX = "codex-slack-";
    private static final ObjectMapper JSON = JsonContracts.mapper();

    private final McpServerRegistry registry;
    private final AppSettingsStore settings;

    public SlackServer(McpServerRegistry registry, AppSettingsStore settings)
    {
        this.registry = requireNonNull(registry, "registry is null");
        this.settings = requireNonNull(settings, "settings is null");
    }

    /**
     * Adds a server for one more Slack workspace and returns its id: Slack, then Slack 2, Slack 3 and on, skipping names already taken. It
     * is offered to no repository's tasks, since other agents would sign in with a client not their own.
     */
    public synchronized String add()
    {
        checkArgument(ids().size() < MAX_WORKSPACES, "Add at most %s Slack workspaces", MAX_WORKSPACES);
        Set<String> taken = registry.list(Optional.empty()).stream().map(server -> McpServerRegistry.slug(server.name())).collect(toImmutableSet());
        String name = Stream.concat(Stream.of(NAME), IntStream.iterate(2, number -> number + 1).mapToObj(number -> NAME + " " + number))
                .filter(candidate -> !taken.contains(McpServerRegistry.slug(candidate)))
                .findFirst()
                .orElseThrow();
        return save(name).stream().filter(server -> server.name().equals(name)).findFirst().orElseThrow().id();
    }

    /** Adds one more Slack workspace reached through Codex and returns its id: {@code codex-slack-1}, then the next number not taken. */
    public synchronized String addCodex()
    {
        checkArgument(ids().size() < MAX_WORKSPACES, "Add at most %s Slack workspaces", MAX_WORKSPACES);
        List<String> codex = codexIds();
        String id = IntStream.iterate(1, number -> number + 1).mapToObj(number -> CODEX_PREFIX + number).filter(candidate -> !codex.contains(candidate))
                .findFirst()
                .orElseThrow();
        JsonSettings.write(settings, JSON, CODEX_KEY, ImmutableList.<String>builder().addAll(codex).add(id).build());
        return id;
    }

    /** Whether a Slack workspace is reached through Codex's Slack app rather than an MCP server Claude signs in to. */
    public synchronized boolean codex(String id)
    {
        return codexIds().contains(id);
    }

    /** Removes one Slack workspace; once the last one goes, Slack is off. */
    public synchronized void remove(String id)
    {
        checkArgument(ids().contains(id), "Unknown Slack workspace");
        if (codex(id)) {
            JsonSettings.write(settings, JSON, CODEX_KEY, codexIds().stream().filter(known -> !known.equals(id)).collect(toImmutableList()));
        }
        else {
            registry.remove(id);
        }
    }

    /** Every Slack workspace: the ones Claude signs in to, in the order they are named, then the ones reached through Codex. */
    public synchronized List<String> ids()
    {
        return ImmutableList.<String>builder().addAll(mcpIds()).addAll(codexIds()).build();
    }

    /** The saved servers that reach Slack's endpoint, one per Slack workspace Claude signs in to, in the order they are named. */
    public synchronized List<String> mcpIds()
    {
        return registry.list(Optional.empty()).stream()
                .filter(server -> server.transport() == McpServerConfig.Transport.HTTP && server.target().equals(URL))
                .map(McpServerView::id)
                .collect(toImmutableList());
    }

    private List<String> codexIds()
    {
        return ImmutableList.copyOf(JsonSettings.read(settings, JSON, CODEX_KEY, String[].class, new String[0]));
    }

    private List<McpServerView> save(String name)
    {
        return registry.save(Optional.empty(), new McpServerConfig(name, McpServerConfig.Transport.HTTP, URL, ImmutableList.of(), McpServerConfig.Auth.OAUTH,
                Optional.of(CLIENT_ID), Optional.of(CALLBACK_PORT), false, ImmutableList.of()), Optional.empty(), Optional.empty());
    }
}
