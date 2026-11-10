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
import com.bytequay.agent.AgentStatus;
import com.bytequay.agent.SessionRef;
import com.bytequay.agent.core.AgentLanes;
import com.bytequay.agent.core.AgentSetup;
import com.bytequay.agent.sdk.impl.DriverAgent;
import com.bytequay.agent.spi.AgentCapabilities;
import com.bytequay.agent.spi.AgentLaneId;
import com.bytequay.agent.spi.AgentPermissionPolicy;
import com.bytequay.agent.spi.AgentProviderStatus;
import com.bytequay.agent.spi.AgentSessionRef;
import com.bytequay.agent.spi.AgentUnavailableException;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;

/** Lanes over a test's own agents, one per lane, as the app's lanes hold the agents its settings build. */
public final class TestLanes
        implements AgentLanes
{
    private final Map<AgentLaneId, Agent> agents;
    private final Map<AgentLaneId, AgentProviderStatus> checked = new ConcurrentHashMap<>();
    private volatile BiConsumer<AgentLaneId, Optional<String>> workspaceAccess = (_, _) -> {};

    public TestLanes(Map<AgentLaneId, ? extends Agent> agents)
    {
        this.agents = ImmutableMap.copyOf(agents);
    }

    public TestLanes(AgentLaneId lane, Agent agent)
    {
        this(ImmutableMap.of(lane, agent));
    }

    /** Checks a lane's workspace access as the given check does, such as one that refuses another workspace's account. */
    public void workspaceAccess(BiConsumer<AgentLaneId, Optional<String>> check)
    {
        workspaceAccess = check;
    }

    @Override
    public Agent require(AgentLaneId lane, AgentSetup setup)
    {
        return Optional.ofNullable(agents.get(lane)).orElseThrow(() -> new AgentUnavailableException("Agent lane is not configured: " + lane));
    }

    @Override
    public void checkWorkspaceAccess(AgentLaneId lane, Optional<String> workspaceId)
    {
        workspaceAccess.accept(lane, workspaceId);
    }

    @Override
    public AgentProviderStatus status(AgentLaneId lane)
    {
        AgentStatus status = require(lane, AgentSetup.NONE).status();
        AgentCapabilities capabilities = new AgentCapabilities(true, status.capabilities().subagents(), status.capabilities().steering(),
                ImmutableSet.copyOf(AgentPermissionPolicy.values()), status.capabilities().attachmentTypes());
        AgentProviderStatus mapped = new AgentProviderStatus(lane, readiness(status.readiness()), status.version(), status.detail(), capabilities, status.signInCommand());
        checked.put(lane, mapped);
        return mapped;
    }

    @Override
    public AgentProviderStatus status(AgentLaneId lane, Optional<String> model)
    {
        AgentProviderStatus status = status(lane);
        if (require(lane, AgentSetup.NONE) instanceof FakeAgent agent && !agent.accepts(model)) {
            return new AgentProviderStatus(lane, AgentProviderStatus.Readiness.UNSUPPORTED, status.version(), "model unavailable", status.capabilities());
        }
        return status;
    }

    @Override
    public AgentCapabilities capabilities(AgentLaneId lane)
    {
        return Optional.ofNullable(checked.get(lane)).orElseGet(() -> status(lane)).capabilities();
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

    private static AgentProviderStatus.Readiness readiness(AgentStatus.Readiness readiness)
    {
        return switch (readiness) {
            case READY -> AgentProviderStatus.Readiness.READY;
            case SIGN_IN_REQUIRED -> AgentProviderStatus.Readiness.AUTHENTICATION_REQUIRED;
            case CLI_MISSING -> AgentProviderStatus.Readiness.CLI_MISSING;
            case UNSUPPORTED_VERSION -> AgentProviderStatus.Readiness.UNSUPPORTED;
            case TEMPORARILY_UNAVAILABLE, UNAVAILABLE -> AgentProviderStatus.Readiness.TEMPORARILY_UNAVAILABLE;
        };
    }
}
