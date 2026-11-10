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
import com.bytequay.agent.core.AgentResourceService;
import com.bytequay.agent.sdk.impl.DriverAgent;
import com.bytequay.agent.spi.AgentDriver;
import com.bytequay.agent.spi.AgentLaneId;
import com.bytequay.app.service.settings.ClaudeAccounts;
import com.bytequay.app.service.settings.CodexAccounts;
import com.bytequay.core.store.ModelApiKeyStore;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;

import java.nio.file.Path;
import java.util.Arrays;
import java.util.Optional;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static org.mockito.Mockito.mock;

/** Lanes over a test's own drivers, as the app's are over its CLIs, with no saved accounts or keys. */
public final class LaneFixtures
{
    private LaneFixtures() {}

    /** The lanes, with no saved accounts or keys. */
    public static LaneAgents lanes(AgentProperties properties, AgentResourceService resources, CliLane... lanes)
    {
        return new LaneAgents(ImmutableList.copyOf(lanes), mock(ClaudeAccounts.class), mock(CodexAccounts.class), mock(ModelApiKeyStore.class), properties, resources,
                new ObjectMapper(), false, false);
    }

    /** A lane whose every setup runs on {@code agent}. */
    public static CliLane lane(AgentLaneId lane, Agent agent)
    {
        return new CliLane(lane, lane.value(), _ -> agent);
    }

    public static LaneAgents over(AgentProperties properties, AgentResourceService resources, AgentDriver... drivers)
    {
        Path state = properties.runtimeRoot().resolve("agent-sdk");
        return new LaneAgents(Arrays.stream(drivers).map(driver -> lane(driver, state)).collect(toImmutableList()), mock(ClaudeAccounts.class),
                mock(CodexAccounts.class), mock(ModelApiKeyStore.class), properties, resources, new ObjectMapper(), false, false);
    }

    /** The driver's lane, with what each setup gives its sessions. */
    public static CliLane lane(AgentDriver driver, Path state)
    {
        return new CliLane(driver.id(), Optional.ofNullable(driver.label()).orElse(driver.id().value()), setup -> DriverAgent.over(driver, state, scope -> scope
                .withUnsandboxedCommands(setup.unsandboxedCommands())
                .withUnixSockets(setup.unixSockets())
                .withReviewer(setup.reviewerContext(), setup.reviewerRules(), setup.reviewSandboxedCommands())));
    }
}
