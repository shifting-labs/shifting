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

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jdk8.Jdk8Module;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.AgentPermissionPolicy;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class TestAgentTaskDefaults
{
    @Test
    void readsDefaultsSavedBeforeMcpServersCouldBeChosen()
            throws Exception
    {
        // As an earlier release saved them in app settings, read by a mapper with no rule for missing lists.
        String saved = """
                {"model":"model-a","effort":"high","permissionPolicy":"AUTO","serviceTier":null,"developmentAutomation":null,"laneId":{"value":"codex"}}""";

        AgentTaskDefaults defaults = new ObjectMapper().registerModule(new Jdk8Module()).readValue(saved, AgentTaskDefaults.class);

        assertThat(defaults).isEqualTo(new AgentTaskDefaults(Optional.of("model-a"), Optional.of("high"), AgentPermissionPolicy.AUTO).withLaneId(AgentLaneId.CODEX_CLI));
    }
}
