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
package io.github.shiftinglabs.shifting.app.agent;

import com.google.common.collect.ImmutableMap;
import com.google.common.hash.Hashing;
import io.github.shiftinglabs.codej.Tool;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.TaskToolCatalog;
import io.github.shiftinglabs.shifting.agent.core.TaskToolCatalog.SessionTools;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTurnStore;
import io.github.shiftinglabs.shifting.agent.spi.AgentApprovalHandler;
import io.github.shiftinglabs.shifting.app.mcp.McpServerRegistry;
import io.github.shiftinglabs.shifting.app.mcp.McpServerView.Status;
import io.github.shiftinglabs.shifting.app.mcp.McpToolOffer;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import static com.google.common.base.Preconditions.checkState;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static io.github.shiftinglabs.shifting.app.utils.ContextText.cut;
import static java.util.Objects.requireNonNull;
import static java.util.stream.Collectors.joining;

@Component
class TaskMcpTools
{
    private static final Map<Status, String> STATES = ImmutableMap.of(Status.AUTH_REQUIRED, "needs sign-in", Status.AUTHENTICATING, "waiting for browser sign-in",
            Status.CONNECTING, "still connecting", Status.DISCONNECTED, "disconnected", Status.ERROR, "failed to connect");

    private final AgentTaskStore tasks;
    private final AgentTurnStore turns;
    private final McpServerRegistry servers;

    TaskMcpTools(AgentTaskStore tasks, AgentTurnStore turns, McpServerRegistry servers)
    {
        this.tasks = requireNonNull(tasks, "tasks is null");
        this.turns = requireNonNull(turns, "turns is null");
        this.servers = requireNonNull(servers, "servers is null");
    }

    SessionTools forTask(AgentTask task, AgentApprovalHandler approvals)
    {
        String workspace = task.workspaceId().orElseThrow();
        List<String> selected = task.defaults().mcpServerIds();
        List<Tool> tools = servers.tools(workspace, selected).stream()
                .map(offer -> tool(task, offer, approvals))
                .collect(toImmutableList());
        // Without this the agent cannot tell a selected server that is still connecting from one that offers nothing.
        String unavailable = servers.list(Optional.of(workspace)).stream()
                .filter(server -> selected.contains(server.id()) && server.status() != Status.CONNECTED)
                .map(server -> server.name() + " (" + STATES.get(server.status()) + ")")
                .collect(joining(", "));
        StringBuilder instructions = new StringBuilder();
        if (!tools.isEmpty()) {
            instructions.append("The user selected external MCP tools for this conversation. Discover and use the relevant tools when needed; each call asks for approval.");
        }
        if (!unavailable.isEmpty()) {
            instructions.append(instructions.isEmpty() ? "" : "\n").append("These MCP servers the user selected have no tools in this conversation right now: ").append(unavailable)
                    .append(". If the request needs one, say so and point the user to Settings → MCP servers instead of working around it.");
        }
        return new SessionTools(tools, instructions.toString());
    }

    private Tool tool(AgentTask task, McpToolOffer offer, AgentApprovalHandler approvals)
    {
        String title = offer.serverName() + " · " + offer.name();
        String name = providerName(offer);
        return Tool.withSchema(name, title + ". " + offer.description(), offer.inputSchema(), arguments -> {
            // A follow-up turn such as a commit or draft pull request may publish what it reads, so the user's servers stay out of it.
            checkState(turns.findActive(task.id()).filter(turn -> turn.developmentOrigin().isEmpty()).isPresent(), "MCP tools run only in turns the user sends");
            if (!TaskToolCatalog.approveMcpCall(approvals, title, arguments, name)) {
                throw new IllegalStateException("MCP tool call was not approved");
            }
            // Scope, connection and selection may have changed while the approval card was open.
            AgentTask current = tasks.require(task.id());
            return servers.call(current.workspaceId().orElseThrow(), current.defaults().mcpServerIds(), offer.serverId(), offer.name(), offer.revision(), arguments);
        });
    }

    private static String providerName(McpToolOffer offer)
    {
        // The SDK requires short ASCII identifiers. The suffix also invalidates retained sessions after a reconnect.
        String label = offer.name().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_]", "_");
        String identity = offer.serverId() + "\n" + offer.revision() + "\n" + offer.name();
        String suffix = Hashing.sha256().hashString(identity, StandardCharsets.UTF_8).toString().substring(0, 16);
        return "mcp_" + cut(label, 43) + "_" + suffix;
    }
}
