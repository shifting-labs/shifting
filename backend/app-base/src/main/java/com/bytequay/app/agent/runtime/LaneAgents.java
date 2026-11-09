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
package com.bytequay.app.agent.runtime;

import com.bytequay.agent.Agent;
import com.bytequay.agent.sdk.impl.DriverAgent;
import com.bytequay.agent.spi.AgentDriver;
import com.bytequay.agent.spi.AgentDriverRegistry;
import com.bytequay.agent.spi.AgentLaneId;
import com.bytequay.agent.spi.AgentUnavailableException;
import com.google.common.collect.ImmutableList;
import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import static java.util.Objects.requireNonNull;

/**
 * The public API's agent for each lane, over the lane's own driver from the registry. Task turns still run on those drivers directly,
 * so both share one driver, its processes and their recovery. One agent per driver, closed with the app.
 */
@Component
public class LaneAgents
        implements AutoCloseable
{
    private final AgentDriverRegistry drivers;
    private final Path state;
    private final Map<AgentDriver, Agent> agents = new ConcurrentHashMap<>();

    public LaneAgents(AgentDriverRegistry drivers, AgentProperties properties)
    {
        this.drivers = requireNonNull(drivers, "drivers is null");
        this.state = properties.runtimeRoot().resolve("agent-sdk");
    }

    /**
     * @throws AgentUnavailableException when the lane is unknown, disabled, or its account or key was removed
     */
    public Agent require(AgentLaneId lane)
    {
        return agents.computeIfAbsent(drivers.require(lane), driver -> DriverAgent.over(driver, state));
    }

    @Override
    public void close()
    {
        for (AgentDriver driver : ImmutableList.copyOf(agents.keySet())) {
            Agent agent = agents.remove(driver);
            try {
                if (agent != null) {
                    agent.close();
                }
            }
            catch (RuntimeException failure) {
                System.getLogger(LaneAgents.class.getName()).log(System.Logger.Level.WARNING, "Could not confirm that " + driver.id() + "'s sessions stopped", failure);
            }
        }
    }
}
