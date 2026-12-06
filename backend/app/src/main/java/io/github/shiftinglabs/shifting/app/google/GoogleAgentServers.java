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
import io.github.shiftinglabs.shifting.integration.google.GoogleAccountsListener;
import io.github.shiftinglabs.shifting.integration.google.impl.WorkspaceConnector;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

import static com.google.common.collect.ImmutableMap.toImmutableMap;
import static java.util.Objects.requireNonNull;

/**
 * Keeps one MCP server per signed-in Google account, "Google Workspace · email", so a task the user picks it for can use Gmail,
 * Calendar, Docs, Drive, Sheets, Slides and Chat with that account's sign-in. Each call still asks for approval, as every MCP call does.
 */
public class GoogleAgentServers
        implements GoogleAccountsListener
{
    private static final Logger log = LoggerFactory.getLogger(GoogleAgentServers.class);
    static final String NAME = "Google Workspace · ";

    private final McpServerRegistry registry;
    private final WorkspaceConnector connector;
    private Optional<List<GoogleAccount>> pending = Optional.empty();
    private boolean ready;

    public GoogleAgentServers(McpServerRegistry registry, WorkspaceConnector connector)
    {
        this.registry = requireNonNull(registry, "registry is null");
        this.connector = requireNonNull(connector, "connector is null");
    }

    // The registry restores its servers when the application is ready; accounts read before that wait for it.
    @EventListener(ApplicationReadyEvent.class)
    public synchronized void start()
    {
        ready = true;
        pending.ifPresent(this::reconcile);
        pending = Optional.empty();
    }

    @Override
    public synchronized void accountsChanged(List<GoogleAccount> accounts)
    {
        if (ready) {
            reconcile(accounts);
        }
        else {
            pending = Optional.of(ImmutableList.copyOf(accounts));
        }
    }

    /** The MCP server that runs as this account, for a task that should use it. */
    public synchronized Optional<String> serverId(String profile)
    {
        return Optional.ofNullable(servers().get(profile)).map(McpServerView::id);
    }

    private void reconcile(List<GoogleAccount> accounts)
    {
        Map<String, McpServerView> existing = servers();
        for (GoogleAccount account : accounts) {
            if (!existing.containsKey(account.profile())) {
                add(account);
            }
        }
        existing.forEach((profile, server) -> {
            if (accounts.stream().noneMatch(account -> account.profile().equals(profile))) {
                registry.remove(server.id());
            }
        });
    }

    private void add(GoogleAccount account)
    {
        List<String> command = connector.agentCommand(account.profile());
        try {
            List<McpServerView> saved = registry.save(Optional.empty(), new McpServerConfig(NAME + account.email(), McpServerConfig.Transport.STDIO, command.getFirst(),
                    command.subList(1, command.size()), McpServerConfig.Auth.NONE, Optional.empty(), Optional.empty(), true, ImmutableList.of()), Optional.empty(),
                    // A task never opens a sign-in window; an ended sign-in shows in Settings, where Reconnect fixes it.
                    Optional.of(ImmutableMap.of("BROWSER", "www-browser")));
            saved.stream().filter(server -> ours(server).filter(account.profile()::equals).isPresent()).findFirst()
                    .ifPresent(server -> Thread.startVirtualThread(() -> connect(server.id())));
        }
        catch (IllegalArgumentException failure) {
            // A server the user made under the same name stays theirs.
            log.warn("No agent server was added for a Google account: {}", failure.getMessage());
        }
    }

    private void connect(String id)
    {
        try {
            registry.connect(id);
        }
        catch (RuntimeException failure) {
            log.warn("The Google agent server could not connect: {}", failure.getMessage());
        }
    }

    private Map<String, McpServerView> servers()
    {
        return registry.list(Optional.empty()).stream()
                .filter(server -> ours(server).isPresent())
                .collect(toImmutableMap(server -> ours(server).orElseThrow(), Function.identity(), (first, second) -> first));
    }

    /** The profile a server runs as, when it is one this class added: Shifting's connector script with the account's profile last. */
    private Optional<String> ours(McpServerView server)
    {
        List<String> args = server.args();
        return server.transport() == McpServerConfig.Transport.STDIO && args.size() == 4 && args.getFirst().equals(connector.bootstrap().toString())
                ? Optional.of(args.getLast()) : Optional.empty();
    }
}
