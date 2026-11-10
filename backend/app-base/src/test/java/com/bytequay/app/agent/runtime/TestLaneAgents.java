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
import com.bytequay.agent.AgentStatus;
import com.bytequay.agent.Capabilities;
import com.bytequay.agent.core.AgentResourceService;
import com.bytequay.agent.spi.AgentCapabilities;
import com.bytequay.agent.spi.AgentDriver;
import com.bytequay.agent.spi.AgentDriverRegistry;
import com.bytequay.agent.spi.AgentLaneId;
import com.bytequay.agent.spi.AgentPermissionPolicy;
import com.bytequay.agent.spi.AgentProviderStatus;
import com.bytequay.agent.spi.AgentUnavailableException;
import com.google.common.collect.ImmutableSet;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Duration;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TestLaneAgents
{
    @TempDir
    private Path folder;

    private final AgentDriverRegistry drivers = mock(AgentDriverRegistry.class);
    private LaneAgents agents;

    @AfterEach
    void close()
    {
        agents.close();
    }

    @Test
    void eachLaneGetsOneAgentOverItsDriver()
    {
        agents = agents();
        AgentDriver codex = driver(AgentLaneId.CODEX_CLI);
        AgentDriver claude = driver(AgentLaneId.CLAUDE_CLI);
        Agent agent = agents.require(AgentLaneId.CODEX_CLI);
        assertThat(agents.require(AgentLaneId.CODEX_CLI)).isSameAs(agent);
        assertThat(agents.require(AgentLaneId.CLAUDE_CLI)).isNotSameAs(agent);
        assertThat(agent.status().readiness()).isEqualTo(AgentStatus.Readiness.SIGN_IN_REQUIRED);
        assertThat(agent.status().detail()).isEqualTo("Sign in to " + AgentLaneId.CODEX_CLI);
        assertThat(codex).isNotSameAs(claude);
    }

    @Test
    void aLaneTheRegistryRefusesGetsNoAgent()
    {
        agents = agents();
        AgentLaneId disabled = new AgentLaneId("claude-account-gone");
        when(drivers.require(disabled)).thenThrow(new AgentUnavailableException("Claude Code is disabled"));
        assertThatThrownBy(() -> agents.require(disabled))
                .isInstanceOf(AgentUnavailableException.class)
                .hasMessage("Claude Code is disabled");
    }

    @Test
    void aLaneStatusKeepsTheShapeSettingsShows()
    {
        agents = agents();
        Capabilities text = new Capabilities(true, false, ImmutableSet.of("text/plain"));
        AgentProviderStatus claude = LaneAgents.status(AgentLaneId.CLAUDE_CLI,
                new AgentStatus(AgentStatus.Readiness.READY, Optional.of("2.1.300"), "Signed in", Optional.empty(), text));
        assertThat(claude.readiness()).isEqualTo(AgentProviderStatus.Readiness.DEGRADED);
        assertThat(claude.capabilities()).isEqualTo(new AgentCapabilities(true, false, true, ImmutableSet.copyOf(AgentPermissionPolicy.values()), ImmutableSet.of("text/plain")));

        AgentProviderStatus failed = LaneAgents.status(AgentLaneId.CODEX_CLI,
                new AgentStatus(AgentStatus.Readiness.UNAVAILABLE, Optional.empty(), "HTTP 500: <html>gateway body</html>", Optional.empty(), text));
        assertThat(failed.readiness()).isEqualTo(AgentProviderStatus.Readiness.TEMPORARILY_UNAVAILABLE);
        assertThat(failed.diagnostic()).isEqualTo("Could not be checked. Try again.");

        AgentProviderStatus key = LaneAgents.status(new AgentLaneId("deepseek-key-1"),
                new AgentStatus(AgentStatus.Readiness.SIGN_IN_REQUIRED, Optional.of("0.164.0"), "DeepSeek key removed or unavailable", Optional.of("login"), text));
        assertThat(key.readiness()).isEqualTo(AgentProviderStatus.Readiness.AUTHENTICATION_REQUIRED);
        assertThat(key.capabilities().structuredPlans()).isFalse();
        assertThat(key.signInCommand()).contains("login");
    }

    @Test
    void capabilitiesComeFromTheLastStatusCheck()
    {
        agents = agents();
        AgentDriver codex = driver(AgentLaneId.CODEX_CLI);
        assertThat(agents.capabilities(AgentLaneId.CODEX_CLI).steering()).isFalse();
        assertThat(agents.capabilities(AgentLaneId.CODEX_CLI).steering()).isFalse();
        verify(codex, times(1)).probe();
        assertThat(agents.status(AgentLaneId.CODEX_CLI).readiness()).isEqualTo(AgentProviderStatus.Readiness.AUTHENTICATION_REQUIRED);
        verify(codex, times(2)).probe();
    }

    private AgentDriver driver(AgentLaneId lane)
    {
        AgentDriver driver = mock(AgentDriver.class);
        when(driver.id()).thenReturn(lane);
        when(driver.capabilities()).thenReturn(AgentCapabilities.none());
        when(driver.probe()).thenReturn(new AgentProviderStatus(lane, AgentProviderStatus.Readiness.AUTHENTICATION_REQUIRED, Optional.of("1.0"), "Sign in to " + lane,
                AgentCapabilities.none()));
        when(drivers.require(lane)).thenReturn(driver);
        return driver;
    }

    private LaneAgents agents()
    {
        return new LaneAgents(drivers, new AgentProperties(folder.resolve("runtime"), Duration.ZERO, "token", "codex", "0.164.0", folder.resolve("codex-home"),
                "claude", folder.resolve("claude-home")), mock(AgentResourceService.class));
    }
}
