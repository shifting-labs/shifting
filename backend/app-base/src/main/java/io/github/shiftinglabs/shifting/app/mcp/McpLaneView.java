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
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;

import java.util.List;
import java.util.Optional;

import static java.util.Objects.requireNonNull;

/**
 * One agent account and what it found for each MCP server.
 *
 * @param unavailable why this account checked nothing, such as an agent that is not installed or signed in
 */
public record McpLaneView(String laneId, String label, Agent agent, Optional<String> unavailable, List<Server> servers)
{
    public enum Agent { CLAUDE, CODEX, DEEPSEEK, ANTIGRAVITY }

    /** Whether the account can use a server; {@code WAITING} while its sign-in waits for the browser. */
    public enum State { CONNECTED, SIGN_IN_NEEDED, WAITING, FAILED, UNKNOWN }

    public record Server(String serverId, State state, Optional<String> detail, List<String> tools)
    {
        public Server
        {
            requireNonNull(serverId, "serverId is null");
            requireNonNull(state, "state is null");
            requireNonNull(detail, "detail is null");
            tools = ImmutableList.copyOf(tools);
        }
    }

    public McpLaneView
    {
        requireNonNull(laneId, "laneId is null");
        requireNonNull(label, "label is null");
        requireNonNull(agent, "agent is null");
        requireNonNull(unavailable, "unavailable is null");
        servers = ImmutableList.copyOf(servers);
    }

    static Agent agent(AgentLaneId lane)
    {
        return lane.usesClaude() ? Agent.CLAUDE : lane.usesAntigravity() ? Agent.ANTIGRAVITY : lane.usesDeepSeekKey() ? Agent.DEEPSEEK : Agent.CODEX;
    }
}
