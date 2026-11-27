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
package io.github.shiftinglabs.shifting.agent.core;

import io.github.shiftinglabs.codej.Agent;
import io.github.shiftinglabs.shifting.agent.spi.AgentCapabilities;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.AgentProviderStatus;
import io.github.shiftinglabs.shifting.agent.spi.AgentUnavailableException;

import java.util.Optional;

/** The agent API's agents that task turns run on: one for each lane and setup. */
public interface AgentLanes
{
    /**
     * @throws AgentUnavailableException when the lane is unknown, disabled, or its account or key was removed
     */
    Agent require(AgentLaneId lane, AgentSetup setup);

    /**
     * @throws AgentUnavailableException when the lane's account or key belongs to another workspace
     */
    void checkWorkspaceAccess(AgentLaneId lane, Optional<String> workspaceId);

    /**
     * Checks the lane's CLI and account. Never throws for an unready lane: the status says what is wrong.
     *
     * @throws AgentUnavailableException when the lane is unknown, disabled, or its account or key was removed
     */
    AgentProviderStatus status(AgentLaneId lane);

    /** As {@link #status(AgentLaneId)}; a DeepSeek key must also list {@code model}, or its default model when empty. */
    AgentProviderStatus status(AgentLaneId lane, Optional<String> model);

    /**
     * As {@link #status(AgentLaneId)}, but a check of the lane that passed moments ago may stand in. Only for a check that admits
     * no turn, such as creating a task: a turn's own check always asks the CLI, so a sign-out still stops the next turn.
     */
    AgentProviderStatus recentStatus(AgentLaneId lane);

    /** What the lane's last status check found it can do, checking it first when nothing has yet. */
    AgentCapabilities capabilities(AgentLaneId lane);
}
