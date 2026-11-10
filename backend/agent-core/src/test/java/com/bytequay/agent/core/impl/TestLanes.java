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
package com.bytequay.agent.core.impl;

import com.bytequay.agent.Agent;
import com.bytequay.agent.SessionRef;
import com.bytequay.agent.core.AgentLanes;
import com.bytequay.agent.core.AgentSetup;
import com.bytequay.agent.sdk.impl.DriverAgent;
import com.bytequay.agent.spi.AgentCapabilities;
import com.bytequay.agent.spi.AgentDriver;
import com.bytequay.agent.spi.AgentDriverRegistry;
import com.bytequay.agent.spi.AgentLaneId;
import com.bytequay.agent.spi.AgentProviderStatus;
import com.bytequay.agent.spi.AgentSessionRef;

import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/** The agent API's agents over a test's own drivers, as the app's lanes are over its registry's, answering on the thread that drives them. */
public final class TestLanes
        implements AgentLanes
{
    private final AgentDriverRegistry drivers;
    private final Path state;
    private final Map<Lane, Agent> agents = new ConcurrentHashMap<>();

    public TestLanes(AgentDriverRegistry drivers, Path state)
    {
        this.drivers = drivers;
        this.state = state;
    }

    @Override
    public Agent require(AgentLaneId lane, AgentSetup setup)
    {
        return agents.computeIfAbsent(new Lane(drivers.require(lane), setup), key -> DriverAgent.overDirectly(key.driver(), state, scope -> scope
                .withUnsandboxedCommands(setup.unsandboxedCommands())
                .withUnixSockets(setup.unixSockets())
                .withReviewer(setup.reviewerContext(), setup.reviewerRules(), setup.reviewSandboxedCommands())));
    }

    @Override
    public void checkWorkspaceAccess(AgentLaneId lane, Optional<String> workspaceId)
    {
        drivers.checkWorkspaceAccess(lane, workspaceId);
    }

    @Override
    public AgentProviderStatus status(AgentLaneId lane)
    {
        return drivers.require(lane).probe();
    }

    @Override
    public AgentProviderStatus status(AgentLaneId lane, Optional<String> model)
    {
        return drivers.require(lane).probe(model);
    }

    @Override
    public AgentCapabilities capabilities(AgentLaneId lane)
    {
        return drivers.require(lane).capabilities();
    }

    @Override
    public SessionRef ref(AgentSessionRef saved)
    {
        return DriverAgent.ref(saved);
    }

    @Override
    public AgentSessionRef reference(AgentLaneId lane, SessionRef ref)
    {
        return DriverAgent.reference(lane, ref);
    }

    private record Lane(AgentDriver driver, AgentSetup setup) {}
}
