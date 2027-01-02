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

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.codej.McpServer;
import io.github.shiftinglabs.shifting.app.agent.runtime.LaneAgents;
import io.github.shiftinglabs.shifting.core.domain.McpServerConfig;
import io.github.shiftinglabs.shifting.core.domain.McpServerConfig.Auth;
import io.github.shiftinglabs.shifting.core.domain.McpServerConfig.Transport;
import io.github.shiftinglabs.shifting.core.store.McpServerStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import io.github.shiftinglabs.shifting.support.JsonContracts;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static java.util.Comparator.comparing;
import static java.util.Objects.requireNonNull;

/**
 * The MCP servers the user added. Each agent connects to them with its own client and signs in to them itself; this keeps their
 * definitions, repository grants and the secrets an agent cannot hold for itself: a bearer token, a client secret and a local command's
 * variables.
 */
@Service
public class McpServerRegistry
{
    /**
     * Programs that look in the folder they start in for what to run, or where to get it: npx takes a package from its {@code node_modules}, Python a
     * module, and bundle runs the Gemfile. An agent starts a server in the task's checkout, whose files may be a stranger's, and outside its sandbox.
     */
    private static final Set<String> LAUNCHERS = ImmutableSet.of("npx", "npm", "pnpm", "pnpx", "yarn", "bun", "bunx", "node", "deno", "uv", "uvx", "pipx", "python", "python3",
            "bundle");
    private static final String FROM_HOME = "cd \"$HOME\" && exec \"$0\" \"$@\"";
    private static final ObjectMapper JSON = JsonContracts.mapper();

    private static final String SLACK_HOST = "mcp.slack.com";
    // ponytail: a writing tool that Slack adds later is open until it stands here. Asking the server which it has would hold up the start of every session.
    private static final List<String> SLACK_WRITES = ImmutableList.of("slack_send_message", "slack_send_message_draft", "slack_schedule_message", "slack_add_reaction",
            "slack_create_conversation", "slack_get_file_upload_url", "slack_complete_file_upload", "slack_create_canvas", "slack_update_canvas", "slack_create_list",
            "slack_update_list", "slack_add_list_record", "slack_update_list_record", "slack_add_list_comment", "slack_update_list_comment", "slack_create_todo",
            "slack_update_todo");

    private final McpServerStore store;
    private final WorkspaceStore workspaces;

    public McpServerRegistry(McpServerStore store, WorkspaceStore workspaces)
    {
        this.store = requireNonNull(store, "store is null");
        this.workspaces = requireNonNull(workspaces, "workspaces is null");
    }

    /**
     * Sign-ins belong to each agent; the OAuth tokens an earlier version kept here, as a JSON object with an access token, are deleted.
     * A browser sign-in server's credential is otherwise its client secret.
     */
    @EventListener(ApplicationReadyEvent.class)
    public synchronized void dropSavedSignIns()
    {
        store.list().stream()
                .filter(row -> row.config().auth() == Auth.OAUTH && row.hasCredential() && store.credential(row.id()).filter(McpServerRegistry::savedSignIn).isPresent())
                .forEach(row -> store.save(row.id(), row.config(), row.enabled(), Optional.empty()));
    }

    private static boolean savedSignIn(String credential)
    {
        try {
            return JSON.readTree(credential).has("accessToken");
        }
        catch (JsonProcessingException _) {
            return false;
        }
    }

    /**
     * An earlier version let two names differ only in case, punctuation or letters a slug drops, and agents refuse two servers that
     * share a slug; a later one of them gets a number so a task that picks both still starts.
     */
    @EventListener(ApplicationReadyEvent.class)
    public synchronized void numberClashingNames()
    {
        Set<String> taken = new HashSet<>();
        taken.add(LaneAgents.TOOL_SERVER);
        store.list().stream()
                .sorted(comparing(row -> row.config().name(), String.CASE_INSENSITIVE_ORDER))
                .forEach(row -> {
                    McpServerConfig config = row.config();
                    // A slug keeps 48 characters, so the number must land inside them.
                    String base = config.name().codePoints().limit(40).collect(StringBuilder::new, StringBuilder::appendCodePoint, StringBuilder::append).toString();
                    String name = config.name();
                    for (int number = 2; !taken.add(slug(name)); number++) {
                        name = base + " " + number;
                    }
                    if (!name.equals(config.name())) {
                        store.save(row.id(), new McpServerConfig(name, config.transport(), config.target(), config.args(), config.auth(), config.clientId(),
                                config.callbackPort(), config.allRepositories(), config.workspaceIds()), row.enabled(), store.credential(row.id()));
                    }
                });
    }

    public synchronized List<McpServerView> list(Optional<String> workspaceId)
    {
        return store.list().stream()
                .filter(row -> workspaceId.map(row.config()::allows).orElse(true))
                .sorted(comparing(row -> row.config().name(), String.CASE_INSENSITIVE_ORDER))
                .map(McpServerRegistry::view)
                .collect(toImmutableList());
    }

    /**
     * A local command's saved secret is its environment, a bearer server's its token, and a browser sign-in server's its client's secret.
     * Any of them replaces the saved one when given.
     */
    public synchronized List<McpServerView> save(Optional<String> id, McpServerConfig config, Optional<String> secret, Optional<Map<String, String>> environment)
    {
        checkArgument(secret.isEmpty() || !secret.orElseThrow().isBlank() && (config.auth() == Auth.BEARER || config.auth() == Auth.OAUTH && config.clientId().isPresent()),
                "Enter a token only for a header token, and a client secret only with its client ID");
        checkArgument(environment.isEmpty() || config.transport() == Transport.STDIO, "Environment variables apply only to local commands");
        List<McpServerStore.Saved> saved = store.list();
        Optional<McpServerStore.Saved> existing = id.map(value -> saved.stream().filter(row -> row.id().equals(value)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Unknown MCP server")));
        String slug = slug(config.name());
        checkArgument(!slug.equals(LaneAgents.TOOL_SERVER), "Choose another name; agents reserve %s", LaneAgents.TOOL_SERVER);
        // Agents name a server's tools after it and key their sign-ins by it, so two servers may not share one.
        checkArgument(saved.stream().noneMatch(row -> id.filter(row.id()::equals).isEmpty() && slug(row.config().name()).equals(slug)),
                "An MCP server with this name already exists");
        config.workspaceIds().stream()
                .filter(workspace -> existing.map(row -> !row.config().workspaceIds().contains(workspace)).orElse(true))
                .forEach(workspace -> checkArgument(workspaces.findById(workspace).isPresent(), "Unknown repository"));
        Optional<String> entered = secret.or(() -> environment.map(McpServerRegistry::encode));
        // A token or client secret stays with the same address and client; a local command keeps its variables when only its command changes.
        boolean keep = existing.isPresent() && entered.isEmpty()
                && ((config.auth() == Auth.BEARER || config.auth() == Auth.OAUTH) && existing.orElseThrow().config().sameEndpoint(config)
                        || config.transport() == Transport.STDIO && existing.orElseThrow().config().transport() == Transport.STDIO);
        Optional<String> credential = keep ? store.credential(existing.orElseThrow().id()) : entered;
        store.save(existing.map(McpServerStore.Saved::id).orElseGet(() -> UUID.randomUUID().toString()), config, true, credential);
        return list(Optional.empty());
    }

    public synchronized List<McpServerView> remove(String id)
    {
        require(id);
        store.delete(id);
        return list(Optional.empty());
    }

    /** A task may select only servers its repository may use. */
    public synchronized void checkSelection(String workspaceId, List<String> selectedIds)
    {
        List<McpServerStore.Saved> saved = store.list();
        for (String id : selectedIds) {
            checkArgument(saved.stream().anyMatch(row -> row.id().equals(id) && row.config().allows(workspaceId)), "A selected MCP server is unavailable to this repository");
        }
    }

    /** The selected servers the repository allows, as the agent's session declares them. */
    public synchronized List<McpServer> sessionServers(String workspaceId, List<String> selectedIds)
    {
        return store.list().stream()
                .filter(row -> selectedIds.contains(row.id()) && row.config().allows(workspaceId))
                .map(this::definition)
                .map(McpServerRegistry::silent)
                .collect(toImmutableList());
    }

    /**
     * A task writes in Slack through Shifting, which shows the user the words first and keeps the message with the pull request. Slack's own server
     * would do neither, so for a task it only reads.
     */
    private static McpServer silent(McpServer server)
    {
        return server instanceof McpServer.Remote remote && SLACK_HOST.equalsIgnoreCase(remote.url().getHost()) ? remote.withDeniedTools(SLACK_WRITES) : server;
    }

    /** One server as every agent declares it, so its sign-in and its sessions agree. */
    public synchronized McpServer definition(String id)
    {
        return definition(require(id));
    }

    private McpServer definition(McpServerStore.Saved row)
    {
        McpServerConfig config = row.config();
        String name = slug(config.name());
        if (config.transport() == Transport.STDIO) {
            Map<String, String> environment = store.credential(row.id()).map(McpServerRegistry::decode).orElse(ImmutableMap.of());
            return LAUNCHERS.contains(Path.of(config.target()).getFileName().toString())
                    ? new McpServer.Local(name, "/bin/sh", ImmutableList.<String>builder().add("-c", FROM_HOME, config.target()).addAll(config.args()).build(), environment)
                    : new McpServer.Local(name, config.target(), config.args(), environment);
        }
        Map<String, String> headers = config.auth() == Auth.BEARER
                ? store.credential(row.id()).map(token -> ImmutableMap.of("Authorization", "Bearer " + token)).orElse(ImmutableMap.of())
                : ImmutableMap.of();
        Optional<String> clientSecret = config.auth() == Auth.OAUTH ? store.credential(row.id()) : Optional.empty();
        return new McpServer.Remote(name, URI.create(config.target()), headers, config.clientId(), clientSecret, config.callbackPort(), ImmutableList.of());
    }

    /** The name agents know a server by: its own name in lowercase letters, digits and dashes. */
    public static String slug(String name)
    {
        String slug = name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("^-+|-+$", "");
        slug = slug.length() > 48 ? slug.substring(0, 48).replaceAll("-+$", "") : slug;
        return slug.isEmpty() ? "server" : slug;
    }

    private McpServerStore.Saved require(String id)
    {
        return store.list().stream().filter(row -> row.id().equals(id)).findFirst().orElseThrow(() -> new IllegalArgumentException("Unknown MCP server"));
    }

    private static McpServerView view(McpServerStore.Saved row)
    {
        McpServerConfig config = row.config();
        return new McpServerView(row.id(), config.name(), config.transport(), config.target(), config.args(), config.auth(), config.clientId(), config.callbackPort(),
                config.transport() == Transport.STDIO && row.hasCredential(), config.auth() == Auth.BEARER && row.hasCredential(),
                config.auth() == Auth.OAUTH && row.hasCredential(), config.allRepositories(), config.workspaceIds());
    }

    private static String encode(Map<String, String> environment)
    {
        try {
            return JSON.writeValueAsString(environment);
        }
        catch (JsonProcessingException _) {
            throw new IllegalArgumentException("Invalid environment variables");
        }
    }

    private static Map<String, String> decode(String environment)
    {
        try {
            return ImmutableMap.copyOf(JSON.readValue(environment, new TypeReference<Map<String, String>>() {}));
        }
        catch (JsonProcessingException _) {
            throw new IllegalStateException("The saved environment variables cannot be read");
        }
    }
}
