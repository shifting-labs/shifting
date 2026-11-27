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
package io.github.shiftinglabs.shifting.app.agent.runtime;

import io.github.shiftinglabs.codej.Agent;
import io.github.shiftinglabs.shifting.agent.core.AgentSetup;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;

import java.util.function.Function;

import static java.util.Objects.requireNonNull;

/**
 * A lane the app's settings configure rather than a saved account or key: the Codex or Claude Code CLI on this Mac.
 *
 * @param lane the lane's id
 * @param label the lane's name as Settings shows it
 * @param agent builds the lane's agent for a setup
 */
public record CliLane(AgentLaneId lane, String label, Function<AgentSetup, Agent> agent)
{
    public CliLane
    {
        requireNonNull(lane, "lane is null");
        requireNonNull(label, "label is null");
        requireNonNull(agent, "agent is null");
    }
}
