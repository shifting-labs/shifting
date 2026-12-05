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
package io.github.shiftinglabs.shifting.app.companion;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.app.agent.runtime.AgentProperties;
import io.github.shiftinglabs.shifting.app.agent.runtime.AgentServingGate;
import io.github.shiftinglabs.shifting.app.companion.CompanionHttpContract.Approval;
import io.github.shiftinglabs.shifting.app.companion.CompanionHttpContract.PhoneName;
import io.github.shiftinglabs.shifting.app.companion.CompanionHttpContract.Rename;
import io.github.shiftinglabs.shifting.app.companion.CompanionHttpContract.State;
import io.github.shiftinglabs.shifting.app.web.agent.AgentRequestFilter;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.file.Path;
import java.time.Duration;

import static io.github.shiftinglabs.shifting.app.agent.runtime.AgentServingGates.readyAgentServingGate;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup;

class TestCompanionController
{
    @Test
    void inheritsDesktopSessionOriginAndStartupRecoveryGuards()
            throws Exception
    {
        CompanionPairingService pairing = mock(CompanionPairingService.class);
        MockMvc mvc = mvc(pairing, readyAgentServingGate());
        mvc.perform(get("/agent/companion/state")).andExpect(status().isUnauthorized());
        mvc.perform(post("/agent/companion/disable").header("X-Shifting-Session", "session").header("Origin", "https://example.com"))
                .andExpect(status().isForbidden());
        mvc(pairing, new AgentServingGate()).perform(get("/agent/companion/state").header("X-Shifting-Session", "session"))
                .andExpect(status().isServiceUnavailable());
        verifyNoInteractions(pairing);
    }

    @Test
    void exposesCamelCaseIdentifiersAndKeepsApprovalAnExplicitPost()
            throws Exception
    {
        CompanionPairingService pairing = mock(CompanionPairingService.class);
        when(pairing.state()).thenReturn(State.empty());
        Approval approval = new Approval("aaaaaaaa-0000-0000-0000-000000000001", "aaaaaaaa-0000-0000-0000-000000000002");
        when(pairing.approve(approval)).thenReturn(State.empty());
        MockMvc mvc = mvc(pairing, readyAgentServingGate());
        mvc.perform(get("/agent/companion/state").header("X-Shifting-Session", "session"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.enabled").value(false)).andExpect(jsonPath("$.macID").isEmpty());
        mvc.perform(post("/agent/companion/approve").header("X-Shifting-Session", "session").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"invitationID\":\"AAAAAAAA-0000-0000-0000-000000000001\",\"claimID\":\"AAAAAAAA-0000-0000-0000-000000000002\"}"))
                .andExpect(status().isOk());
        verify(pairing).approve(approval);
    }

    @Test
    void renamesThisMacWithAnExplicitPost()
            throws Exception
    {
        CompanionPairingService pairing = mock(CompanionPairingService.class);
        when(pairing.rename(new Rename("Studio Mac"))).thenReturn(State.empty());
        mvc(pairing, readyAgentServingGate()).perform(post("/agent/companion/rename").header("X-Shifting-Session", "session")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"macName\":\"Studio Mac\"}"))
                .andExpect(status().isOk());
        verify(pairing).rename(new Rename("Studio Mac"));
    }

    @Test
    void namesAPhoneWithAnExplicitPost()
            throws Exception
    {
        CompanionPairingService pairing = mock(CompanionPairingService.class);
        PhoneName name = new PhoneName("aaaaaaaa-0000-0000-0000-000000000001", "Work iPhone");
        when(pairing.name(name)).thenReturn(ImmutableList.of());
        mvc(pairing, readyAgentServingGate()).perform(post("/agent/companion/phones/name").header("X-Shifting-Session", "session")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"grantID\":\"AAAAAAAA-0000-0000-0000-000000000001\",\"name\":\"Work iPhone\"}"))
                .andExpect(status().isOk());
        verify(pairing).name(name);
    }

    private static MockMvc mvc(CompanionPairingService pairing, AgentServingGate gate)
    {
        ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
        AgentProperties properties = new AgentProperties(Path.of("/tmp/companion-test"), Duration.ofMinutes(30), "session", "codex",
                Path.of("/tmp/companion-test/codex"), "claude", Path.of("/tmp/companion-test/claude"));
        return standaloneSetup(new CompanionController(pairing, new CompanionChanges())).setMessageConverters(new MappingJackson2HttpMessageConverter(mapper))
                .addFilters(new AgentRequestFilter(properties, mapper, gate)).build();
    }
}
