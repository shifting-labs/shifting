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

import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;

import static java.util.Objects.requireNonNull;

/** An agent account finished its browser sign-in to an MCP server, wherever the user was in the app by then. */
public record McpSignedIn(String serverId, AgentLaneId lane)
{
    public McpSignedIn
    {
        requireNonNull(serverId, "serverId is null");
        requireNonNull(lane, "lane is null");
    }
}
