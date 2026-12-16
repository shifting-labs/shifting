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

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.codej.Agent;
import io.github.shiftinglabs.codej.AgentException;
import io.github.shiftinglabs.codej.McpServer;
import io.github.shiftinglabs.codej.McpServerStatus;
import io.github.shiftinglabs.codej.McpSignIn;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.AgentUnavailableException;
import io.github.shiftinglabs.shifting.app.agent.runtime.LaneAgents;
import jakarta.annotation.PreDestroy;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Supplier;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableMap.toImmutableMap;
import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static java.util.Objects.requireNonNull;
import static java.util.function.Function.identity;

/**
 * Each agent account's own view of the MCP servers: whether it connects and is signed in, and its sign-ins, which the agent makes and
 * keeps itself. Shifting only opens the page the agent returns and remembers which sign-ins are still waiting for the browser, and why
 * the agent gave up on one.
 */
@Service
public class McpLanes
{
    private final McpServerRegistry servers;
    private final LaneAgents lanes;
    private final ApplicationEventPublisher events;
    private final Map<SignInKey, McpSignIn> waiting = new ConcurrentHashMap<>();
    // Why an agent gave up on a sign-in, shown until the next sign-in, cancel or sign-out; a restart forgets it.
    private final Map<SignInKey, String> failed = new ConcurrentHashMap<>();
    private final ExecutorService checks = Executors.newVirtualThreadPerTaskExecutor();

    public McpLanes(McpServerRegistry servers, LaneAgents lanes, ApplicationEventPublisher events)
    {
        this.servers = requireNonNull(servers, "servers is null");
        this.lanes = requireNonNull(lanes, "lanes is null");
        this.events = requireNonNull(events, "events is null");
    }

    /** Every agent account's status for the servers, or for one account; accounts are checked side by side. */
    public List<McpLaneView> status(List<String> serverIds, Optional<AgentLaneId> only)
    {
        Map<String, McpServer> definitions = serverIds.stream().distinct().collect(toImmutableMap(identity(), servers::definition));
        List<AgentLaneId> checked = only.map(lane -> (List<AgentLaneId>) ImmutableList.of(lane)).orElseGet(lanes::lanes);
        List<Future<McpLaneView>> views = checked.stream().map(lane -> checks.submit(() -> view(lane, definitions))).collect(toImmutableList());
        return views.stream().map(McpLanes::join).collect(toImmutableList());
    }

    private McpLaneView view(AgentLaneId lane, Map<String, McpServer> definitions)
    {
        String label = lanes.label(lane);
        // A separate probe started during sign-in can return "needs auth" after the agent has connected, ending the browser poll too soon.
        Set<String> serverIds = definitions.keySet();
        Set<String> pending = serverIds.stream().filter(id -> waiting.containsKey(new SignInKey(id, lane))).collect(toImmutableSet());
        List<McpServer> toCheck = serverIds.stream().filter(id -> !pending.contains(id)).map(definitions::get).collect(toImmutableList());
        List<McpServerStatus> found;
        try {
            found = toCheck.isEmpty() ? ImmutableList.of() : lanes.require(lane).mcpStatus(toCheck);
        }
        catch (RuntimeException failure) {
            // An agent that is not installed or signed in checks nothing; Settings shows why instead of a row per server.
            return new McpLaneView(lane.value(), label, McpLaneView.agent(lane), Optional.of(failure.getMessage()), ImmutableList.of());
        }
        ImmutableList.Builder<McpLaneView.Server> rows = ImmutableList.builder();
        Iterator<McpServerStatus> statuses = found.iterator();
        for (String serverId : serverIds) {
            if (pending.contains(serverId)) {
                rows.add(new McpLaneView.Server(serverId, McpLaneView.State.WAITING, Optional.empty(), ImmutableList.of()));
                continue;
            }
            McpServerStatus status = statuses.next();
            SignInKey key = new SignInKey(serverId, lane);
            McpLaneView.State state = waiting.containsKey(key) && status.state() != McpServerStatus.State.CONNECTED
                    ? McpLaneView.State.WAITING : McpLaneView.State.valueOf(status.state().name());
            Optional<String> detail = state == McpLaneView.State.SIGN_IN_NEEDED ? Optional.ofNullable(failed.get(key)).or(status::detail) : status.detail();
            rows.add(new McpLaneView.Server(serverId, state, detail, status.tools()));
        }
        return new McpLaneView(lane.value(), label, McpLaneView.agent(lane), Optional.empty(), rows.build());
    }

    /** Starts the agent's own browser sign-in; an earlier one still waiting on the same account is cancelled. */
    public URI signIn(String serverId, AgentLaneId lane)
    {
        McpServer definition = servers.definition(serverId);
        cancel(serverId, lane);
        McpSignIn signIn = agentCall(() -> lanes.require(lane).mcpSignIn(definition));
        SignInKey key = new SignInKey(serverId, lane);
        waiting.put(key, signIn);
        signIn.result().whenComplete((status, failure) -> {
            if (!waiting.remove(key, signIn)) {
                return;
            }
            if (failure != null) {
                failed.put(key, (failure instanceof CompletionException && failure.getCause() != null ? failure.getCause() : failure).getMessage());
            }
            else if (status.state() == McpServerStatus.State.CONNECTED) {
                // Listeners can now check the saved sign-in, even if the page that started it is gone.
                events.publishEvent(new McpSignedIn(serverId, lane));
            }
        });
        return signIn.url();
    }

    public void cancel(String serverId, AgentLaneId lane)
    {
        failed.remove(new SignInKey(serverId, lane));
        Optional.ofNullable(waiting.remove(new SignInKey(serverId, lane))).ifPresent(McpSignIn::cancel);
    }

    public void signOut(String serverId, AgentLaneId lane)
    {
        cancel(serverId, lane);
        McpServer definition = servers.definition(serverId);
        agentCall(() -> {
            lanes.require(lane).mcpSignOut(definition);
            return null;
        });
    }

    /** The SDK words its failures for the user, such as a server that needs no sign-in; Settings shows them as an agent's own. */
    private static <T> T agentCall(Supplier<T> call)
    {
        try {
            return call.get();
        }
        catch (AgentException failure) {
            throw new AgentUnavailableException(failure.getMessage(), failure);
        }
    }

    /** Before a server is removed, every agent that can drops its sign-in; one that cannot, or fails, keeps nothing Shifting can reach. */
    public void signOutEverywhere(String serverId)
    {
        McpServer definition = servers.definition(serverId);
        if (!(definition instanceof McpServer.Remote)) {
            return;
        }
        for (AgentLaneId lane : lanes.lanes()) {
            cancel(serverId, lane);
            try {
                Agent agent = lanes.require(lane);
                agent.mcpSignOut(definition);
            }
            catch (RuntimeException _) {
                // Antigravity has no sign-in, and an account that is not ready has none Shifting can remove.
            }
        }
    }

    @PreDestroy
    void close()
    {
        waiting.values().forEach(McpSignIn::cancel);
        waiting.clear();
        checks.close();
    }

    private static McpLaneView join(Future<McpLaneView> view)
    {
        try {
            return view.get();
        }
        catch (InterruptedException _) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while agents checked their MCP servers");
        }
        catch (ExecutionException failure) {
            throw failure.getCause() instanceof RuntimeException runtime ? runtime : new IllegalStateException(failure.getCause());
        }
    }

    private record SignInKey(String serverId, AgentLaneId lane) {}
}
