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
package com.bytequay.agent.core;

import com.bytequay.agent.Agent;
import com.bytequay.agent.SessionRef;
import com.bytequay.agent.spi.AgentCapabilities;
import com.bytequay.agent.spi.AgentLaneId;
import com.bytequay.agent.spi.AgentProviderStatus;
import com.bytequay.agent.spi.AgentSessionRef;
import com.bytequay.agent.spi.AgentUnavailableException;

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

    /** What the lane's last status check found it can do, checking it first when nothing has yet. */
    AgentCapabilities capabilities(AgentLaneId lane);

    /** The API's name for a conversation ByteQuay saved by its lane, contract version and provider id. */
    SessionRef ref(AgentSessionRef saved);

    /** The lane, contract version and provider id ByteQuay saves for a conversation an agent of {@code lane} named. */
    AgentSessionRef reference(AgentLaneId lane, SessionRef ref);
}
