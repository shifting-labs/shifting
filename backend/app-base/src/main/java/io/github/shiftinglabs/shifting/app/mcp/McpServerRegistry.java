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
import io.github.shiftinglabs.shifting.app.json.JsonContracts;
import io.github.shiftinglabs.shifting.app.mcp.McpServerView.Status;
import io.github.shiftinglabs.shifting.core.domain.McpServerConfig;
import io.github.shiftinglabs.shifting.core.domain.McpServerConfig.Auth;
import io.github.shiftinglabs.shifting.core.domain.McpServerConfig.Transport;
import io.github.shiftinglabs.shifting.core.store.McpServerStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import jakarta.annotation.PreDestroy;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.BooleanSupplier;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.base.Preconditions.checkState;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static java.util.Comparator.comparing;
import static java.util.Objects.requireNonNull;

@Service
public class McpServerRegistry
{
    private static final ObjectMapper JSON = JsonContracts.mapper();

    private final McpServerStore store;
    private final WorkspaceStore workspaces;
    private final McpClientRuntime runtime;
    private final McpOAuth oauth;
    private final Map<String, Server> servers = new HashMap<>();
    private final ExecutorService workers = Executors.newVirtualThreadPerTaskExecutor();
    private boolean loaded;

    public McpServerRegistry(McpServerStore store, WorkspaceStore workspaces, McpClientRuntime runtime, McpOAuth oauth)
    {
        this.store = requireNonNull(store, "store is null");
        this.workspaces = requireNonNull(workspaces, "workspaces is null");
        this.runtime = requireNonNull(runtime, "runtime is null");
        this.oauth = requireNonNull(oauth, "oauth is null");
    }

    @EventListener(ApplicationReadyEvent.class)
    public synchronized void restore()
    {
        load();
        for (Server server : servers.values()) {
            if (server.enabled && server.status == Status.DISCONNECTED) {
                Attempt attempt = beginConnection(server);
                workers.execute(() -> open(attempt));
            }
        }
    }

    public synchronized List<McpServerView> list(Optional<String> workspaceId)
    {
        load();
        return servers.values().stream()
                .filter(server -> workspaceId.map(server.config::allows).orElse(true))
                .sorted(comparing(server -> server.config.name(), String.CASE_INSENSITIVE_ORDER))
                .map(this::view)
                .collect(toImmutableList());
    }

    /** A local command's saved secret is its environment; a bearer server's is its token. Either replaces the saved one when given. */
    public synchronized List<McpServerView> save(Optional<String> id, McpServerConfig config, Optional<String> token, Optional<Map<String, String>> environment)
    {
        load();
        checkArgument(token.isEmpty() || (config.auth() == Auth.BEARER && !token.orElseThrow().isBlank()), "Enter bearer tokens only for bearer authentication");
        checkArgument(environment.isEmpty() || config.transport() == Transport.STDIO, "Environment variables apply only to local commands");
        checkArgument(servers.values().stream().noneMatch(server -> id.filter(server.id::equals).isEmpty() && server.config.name().equalsIgnoreCase(config.name())),
                "An MCP server with this name already exists");
        Optional<Server> existing = id.map(this::requireServer);
        config.workspaceIds().stream()
                .filter(workspace -> existing.map(server -> !server.config.workspaceIds().contains(workspace)).orElse(true))
                .forEach(workspace -> checkArgument(workspaces.findById(workspace).isPresent(), "Unknown repository"));
        Server server = existing.orElseGet(() -> new Server(UUID.randomUUID().toString(), config, false, false));
        Optional<String> entered = token.or(() -> environment.map(McpServerRegistry::encode));
        boolean preserve = config.sameEndpoint(server.config) && entered.isEmpty();
        // A local command keeps its environment when only its command or arguments change; a remote server signs in again at a new address.
        boolean keep = id.isPresent() && entered.isEmpty() && (preserve || config.transport() == Transport.STDIO && server.config.transport() == Transport.STDIO);
        Optional<String> secret = keep ? store.credential(server.id) : entered;
        store.save(server.id, config, preserve && server.enabled, secret);
        if (!preserve) {
            server.retire(workers);
            server.enabled = false;
        }
        server.config = config;
        server.hasCredential = secret.isPresent();
        server.revision = UUID.randomUUID().toString();
        if (!preserve || id.isEmpty()) {
            server.status = server.idleStatus();
        }
        servers.put(server.id, server);
        return list(Optional.empty());
    }

    public List<McpServerView> connect(String id)
    {
        Attempt attempt;
        synchronized (this) {
            Server server = requireServer(id);
            checkArgument(server.config.auth() == Auth.NONE || server.hasCredential, "Authenticate this server first");
            attempt = beginConnection(server);
        }
        open(attempt);
        return list(Optional.empty());
    }

    public synchronized List<McpServerView> disconnect(String id, boolean signOut)
    {
        Server server = requireServer(id);
        Optional<String> credential = signOut ? Optional.empty() : store.credential(id);
        store.save(id, server.config, false, credential);
        server.retire(workers);
        server.hasCredential = credential.isPresent();
        server.enabled = false;
        server.status = server.idleStatus();
        return list(Optional.empty());
    }

    public synchronized List<McpServerView> remove(String id)
    {
        Server server = requireServer(id);
        store.delete(id);
        server.retire(workers);
        servers.remove(id);
        return list(Optional.empty());
    }

    public URI authenticate(String id)
    {
        Attempt attempt;
        synchronized (this) {
            Server server = requireServer(id);
            checkArgument(server.config.auth() == Auth.OAUTH, "Browser authentication requires an OAuth server");
            server.retire(workers);
            server.status = Status.AUTHENTICATING;
            attempt = server.attempt();
        }
        McpOAuth.Login login;
        try {
            login = oauth.start(URI.create(attempt.config.target()), attempt.config.clientId(), attempt.config.callbackPort(), credential -> authenticated(attempt, credential));
        }
        catch (RuntimeException failure) {
            String message = failure instanceof McpAuthenticationException || failure instanceof McpUnavailableException ? failure.getMessage()
                    : "Could not start browser authentication. Check the server settings.";
            synchronized (this) {
                if (isCurrent(attempt)) {
                    attempt.server.status = Status.AUTH_REQUIRED;
                    attempt.server.error = Optional.of(message);
                }
            }
            throw new IllegalArgumentException(message);
        }
        synchronized (this) {
            if (isCurrent(attempt)) {
                attempt.server.login = Optional.of(login);
                return login.authorizationUrl();
            }
        }
        login.close();
        throw new IllegalArgumentException("This MCP sign-in has been cancelled");
    }

    private synchronized void authenticated(Attempt attempt, String credential)
    {
        checkState(isCurrent(attempt), "This MCP sign-in has been cancelled");
        Server server = attempt.server;
        store.save(server.id, server.config, true, Optional.of(credential));
        server.hasCredential = true;
        server.enabled = true;
        // The OAuth callback owns its listener until it has written the browser response.
        server.login = Optional.empty();
        Attempt next = beginConnection(server);
        workers.execute(() -> open(next));
    }

    /** New selections are admitted only for usable connections; old selections are filtered again at discovery and dispatch. */
    public synchronized void checkSelection(String workspaceId, List<String> selectedIds)
    {
        load();
        for (String id : selectedIds) {
            Server server = servers.get(id);
            checkArgument(server != null && allowed(server, workspaceId, selectedIds), "A selected MCP server is unavailable to this repository");
        }
    }

    public synchronized List<McpToolOffer> tools(String workspaceId, List<String> selectedIds)
    {
        load();
        return selectedIds.stream().distinct().map(servers::get)
                .filter(server -> server != null && allowed(server, workspaceId, selectedIds))
                .flatMap(server -> server.tools.stream()
                        .map(tool -> new McpToolOffer(server.id, server.config.name(), tool.name(), tool.description(), tool.inputSchema(), server.revision)))
                .collect(toImmutableList());
    }

    public String call(String workspaceId, List<String> selectedIds, String serverId, String name, String revision, String argumentsJson)
    {
        McpConnection connection;
        Server owner;
        synchronized (this) {
            owner = requireServer(serverId);
            checkArgument(allowed(owner, workspaceId, selectedIds) && owner.revision.equals(revision)
                            && owner.tools.stream().anyMatch(tool -> tool.name().equals(name)),
                    "This MCP tool is no longer available for this conversation");
            connection = owner.connection.orElseThrow();
        }
        // The tool's effect has happened by the time it returns, so its result goes back even if access changed meanwhile.
        for (boolean refreshed = false; ; refreshed = true) {
            try {
                return connection.call(name, argumentsJson);
            }
            catch (McpAuthenticationException failure) {
                // The server refused the request before running it, so a second request with a refreshed token is safe.
                if (!refreshed && expireAccessToken(owner, () -> servers.get(serverId) == owner && owner.connection.filter(current -> current == connection).isPresent())) {
                    continue;
                }
                synchronized (this) {
                    Server server = servers.get(serverId);
                    if (server != null && server.connection.filter(current -> current == connection).isPresent()) {
                        server.retire(workers);
                        server.status = Status.AUTH_REQUIRED;
                        server.error = Optional.of("The server rejected its credentials. Authenticate again.");
                    }
                }
                throw new IllegalStateException("The MCP server requires authentication");
            }
            catch (RuntimeException failure) {
                synchronized (this) {
                    Server server = servers.get(serverId);
                    if (server != null && server.connection.filter(current -> current == connection).isPresent() && !connected(server)) {
                        throw new IllegalStateException("The connection to the MCP server was lost");
                    }
                }
                throw failure;
            }
        }
    }

    /** Marks a rejected OAuth access token expired so the next request refreshes it; false when there is nothing to refresh. */
    private boolean expireAccessToken(Server server, BooleanSupplier current)
    {
        // Under the token lock, so a refresh in flight never has its credential replaced underneath it.
        synchronized (server.tokens) {
            synchronized (this) {
                if (!current.getAsBoolean() || server.config.auth() != Auth.OAUTH) {
                    return false;
                }
                Optional<String> expired = store.credential(server.id).flatMap(oauth::expire);
                expired.ifPresent(credential -> store.save(server.id, server.config, server.enabled, Optional.of(credential)));
                return expired.isPresent();
            }
        }
    }

    private boolean allowed(Server server, String workspaceId, List<String> selectedIds)
    {
        return connected(server) && server.config.allows(workspaceId) && selectedIds.contains(server.id);
    }

    /** Whether the server is connected, first retiring a connection whose server has gone away so it stops offering tools. */
    private boolean connected(Server server)
    {
        if (server.status == Status.CONNECTED && server.connection.filter(McpConnection::isOpen).isEmpty()) {
            server.retire(workers);
            server.status = Status.ERROR;
            server.error = Optional.of("The connection to the server was lost. Retry to reconnect.");
        }
        return server.status == Status.CONNECTED;
    }

    private Attempt beginConnection(Server server)
    {
        server.retire(workers);
        server.status = Status.CONNECTING;
        return server.attempt();
    }

    /** Launch, discover and close transports outside the registry lock. A retired attempt cannot install a late connection or write credentials. */
    private void open(Attempt attempt)
    {
        for (boolean refreshed = false; ; refreshed = true) {
            Optional<McpConnection> opened = Optional.empty();
            try {
                McpServerConfig config = attempt.config;
                McpConnection connection = runtime.connect(config.transport(), config.target(), config.args(), environment(attempt), () -> accessToken(attempt));
                opened = Optional.of(connection);
                List<McpRemoteTool> tools = ImmutableList.copyOf(connection.tools());
                synchronized (this) {
                    if (!isCurrent(attempt)) {
                        return;
                    }
                    Server server = attempt.server;
                    if (!server.enabled) {
                        store.save(server.id, server.config, true, store.credential(server.id));
                    }
                    server.enabled = true;
                    server.connection = opened;
                    opened = Optional.empty();
                    server.tools = tools;
                    server.status = Status.CONNECTED;
                }
                return;
            }
            catch (RuntimeException failure) {
                boolean auth = failure instanceof McpAuthenticationException;
                if (auth && !refreshed && expireAccessToken(attempt.server, () -> isCurrent(attempt))) {
                    continue;
                }
                synchronized (this) {
                    if (isCurrent(attempt)) {
                        attempt.server.status = auth ? Status.AUTH_REQUIRED : Status.ERROR;
                        attempt.server.error = Optional.of(auth ? "The server rejected its credentials. Authenticate again." :
                                "Could not connect or discover tools. Check the address or command and retry.");
                    }
                }
                return;
            }
            finally {
                opened.ifPresent(McpConnection::close);
            }
        }
    }

    private Map<String, String> environment(Attempt attempt)
    {
        if (attempt.config.transport() != Transport.STDIO) {
            return ImmutableMap.of();
        }
        Optional<String> saved;
        synchronized (this) {
            checkState(isCurrent(attempt), "MCP connection has been closed");
            saved = store.credential(attempt.server.id);
        }
        return saved.map(McpServerRegistry::decode).orElse(ImmutableMap.of());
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

    private Optional<String> accessToken(Attempt attempt)
    {
        // A rotating OAuth refresh token can be spent once; serialize requests for this connection only.
        synchronized (attempt.server.tokens) {
            Optional<String> credential;
            synchronized (this) {
                checkState(isCurrent(attempt), "MCP connection has been closed");
                if (attempt.config.auth() == Auth.NONE) {
                    return Optional.empty();
                }
                credential = store.credential(attempt.server.id);
            }
            if (attempt.config.auth() == Auth.BEARER) {
                return credential;
            }
            String token = oauth.accessToken(URI.create(attempt.config.target()), credential.orElseThrow(), rotated -> {
                synchronized (this) {
                    Server server = attempt.server;
                    // A refresh can finish during a reconnect. Keep its replacement token only for the same saved credential.
                    checkState(servers.get(server.id) == server && attempt.config.sameEndpoint(server.config) && store.credential(server.id).equals(credential),
                            "MCP credential changed");
                    store.save(server.id, server.config, server.enabled, Optional.of(rotated));
                }
            });
            synchronized (this) {
                checkState(isCurrent(attempt), "MCP connection has been closed");
            }
            return Optional.of(token);
        }
    }

    private McpServerView view(Server server)
    {
        connected(server);
        if (server.status == Status.AUTHENTICATING) {
            server.login.flatMap(McpOAuth.Login::failure).ifPresent(failure -> {
                server.retire(workers);
                server.status = Status.AUTH_REQUIRED;
                server.error = Optional.of(failure);
            });
        }
        McpServerConfig config = server.config;
        return new McpServerView(server.id, config.name(), config.transport(), config.target(), config.args(), config.auth(), config.clientId(), config.callbackPort(),
                config.transport() == Transport.STDIO && server.hasCredential,
                config.allRepositories(), config.workspaceIds(), server.status, server.tools.stream().map(McpRemoteTool::name).collect(toImmutableList()), server.error);
    }

    private boolean isCurrent(Attempt attempt)
    {
        return servers.get(attempt.server.id) == attempt.server && attempt.server.binding == attempt.binding;
    }

    private Server requireServer(String id)
    {
        load();
        Server server = servers.get(id);
        checkArgument(server != null, "Unknown MCP server");
        return server;
    }

    private void load()
    {
        if (!loaded) {
            store.list().forEach(row -> servers.put(row.id(), new Server(row.id(), row.config(), row.enabled(), row.hasCredential())));
            loaded = true;
        }
    }

    @PreDestroy
    void close()
    {
        synchronized (this) {
            servers.values().forEach(server -> server.retire(workers));
            servers.clear();
        }
        workers.close();
    }

    private record Attempt(Server server, Object binding, McpServerConfig config) {}

    private static final class Server
    {
        private final String id;
        private McpServerConfig config;
        private boolean enabled;
        private boolean hasCredential;
        private Status status;
        private String revision = UUID.randomUUID().toString();
        private Object binding = new Object();
        private final Object tokens = new Object();
        private List<McpRemoteTool> tools = ImmutableList.of();
        private Optional<String> error = Optional.empty();
        private Optional<McpOAuth.Login> login = Optional.empty();
        private Optional<McpConnection> connection = Optional.empty();

        private Server(String id, McpServerConfig config, boolean enabled, boolean hasCredential)
        {
            this.id = id;
            this.config = config;
            this.enabled = enabled;
            this.hasCredential = hasCredential;
            status = idleStatus();
        }

        private Status idleStatus()
        {
            return config.auth() != Auth.NONE && !hasCredential ? Status.AUTH_REQUIRED : Status.DISCONNECTED;
        }

        private Attempt attempt()
        {
            return new Attempt(this, binding, config);
        }

        private void retire(ExecutorService workers)
        {
            revision = UUID.randomUUID().toString();
            binding = new Object();
            tools = ImmutableList.of();
            error = Optional.empty();
            connection.ifPresent(current -> workers.execute(current::close));
            login.ifPresent(current -> workers.execute(current::close));
            connection = Optional.empty();
            login = Optional.empty();
        }
    }
}
