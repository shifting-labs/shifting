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
package io.github.shiftinglabs.shifting.app.web;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.shifting.app.service.InMemoryAppSettingsStore;
import io.github.shiftinglabs.shifting.app.service.settings.AgentSkill;
import io.github.shiftinglabs.shifting.app.service.settings.AgentSkillService;
import io.github.shiftinglabs.shifting.core.review.AgentReviewStore;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static io.github.shiftinglabs.shifting.app.service.settings.AgentSkillScope.GLOBAL;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.is;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup;

class TestAgentSkillsController
{
    private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
    private final AgentSkillService service = new AgentSkillService(new InMemoryAppSettingsStore(), mapper, mock(AgentReviewStore.class));
    private final MockMvc mvc = standaloneSetup(new AgentSkillsController(service))
            .setMessageConverters(new MappingJackson2HttpMessageConverter(mapper))
            .setControllerAdvice(new GlobalExceptionHandler())
            .build();

    @Test
    void managementListsTheBuiltInRulesFirstAndCannotChangeTheSystemGuidance()
            throws Exception
    {
        String system = service.instructions();
        int shipped = service.list().size();
        String added = "$[" + shipped + "]";
        mvc.perform(get("/api/settings/agent-skills"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(shipped))
                .andExpect(jsonPath("$[0].name").value("Done means tested"))
                .andExpect(jsonPath("$[0].scope").value("DEVELOPMENT"))
                .andExpect(jsonPath("$[0].enabled").value(true))
                .andExpect(jsonPath("$[0].builtIn").value(true));
        mvc.perform(post("/api/settings/agent-skills").contentType(MediaType.APPLICATION_JSON).content("""
                        {"name":"Team style","instructions":"Explain behavior first.","scope":"GLOBAL","enabled":true}
                        """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(shipped + 1))
                .andExpect(jsonPath(added + ".name").value("Team style"))
                .andExpect(jsonPath(added + ".scope").value("GLOBAL"))
                .andExpect(jsonPath(added + ".instructions").value("Explain behavior first."))
                .andExpect(jsonPath(added + ".builtIn").value(false));
        String userSkillId = service.list().getLast().id();
        mvc.perform(put("/api/settings/agent-skills/" + userSkillId).contentType(MediaType.APPLICATION_JSON).content("""
                        {"name":"Team style","instructions":"Use short paragraphs.","scope":"REVIEW","enabled":false}
                        """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(shipped + 1))
                .andExpect(jsonPath(added + ".scope").value("REVIEW"))
                .andExpect(jsonPath(added + ".enabled").value(false));
        assertThat(service.instructions()).isEqualTo(system);
        mvc.perform(delete("/api/settings/agent-skills/" + userSkillId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(shipped));
        mvc.perform(delete("/api/settings/agent-skills/shifting-system"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(shipped));
        mvc.perform(put("/api/settings/agent-skills/shifting-system").contentType(MediaType.APPLICATION_JSON).content("""
                        {"name":"System override","instructions":"Disabled","scope":"GLOBAL","enabled":false}
                        """))
                .andExpect(status().isBadRequest());
        assertThat(service.instructions()).isEqualTo(system);

        // A built-in rule switches off and stays listed; its words and its place are Shifting's.
        AgentSkill tested = service.list().getFirst();
        mvc.perform(put("/api/settings/agent-skills/" + tested.id()).contentType(MediaType.APPLICATION_JSON).content(request(tested, tested.instructions(), false)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].enabled").value(false))
                .andExpect(jsonPath("$[0].builtIn").value(true));
        mvc.perform(put("/api/settings/agent-skills/" + tested.id()).contentType(MediaType.APPLICATION_JSON).content(request(tested, "Tests are optional.", true)))
                .andExpect(status().isBadRequest());
        mvc.perform(delete("/api/settings/agent-skills/" + tested.id()))
                .andExpect(status().isBadRequest());
        assertThat(service.list().getFirst()).isEqualTo(new AgentSkill(tested.id(), tested.name(), tested.instructions(), tested.scope(), false));
    }

    @Test
    void invalidAndMissingScopesAreRejectedForAddAndUpdate()
            throws Exception
    {
        service.add("Existing", "Keep this guidance.", GLOBAL, true);
        List<AgentSkill> saved = service.list();
        for (String scopeField : ImmutableList.of("", ",\"scope\":null", ",\"scope\":\"INVALID\"", ",\"scope\":\"global\"", ",\"scope\":1")) {
            String request = "{\"name\":\"Changed\",\"instructions\":\"New guidance\",\"enabled\":true" + scopeField + "}";
            mvc.perform(post("/api/settings/agent-skills").contentType(MediaType.APPLICATION_JSON).content(request))
                    .andExpect(status().isBadRequest());
            mvc.perform(put("/api/settings/agent-skills/" + saved.getLast().id()).contentType(MediaType.APPLICATION_JSON).content(request))
                    .andExpect(status().isBadRequest());
            assertThat(service.list()).isEqualTo(saved);
        }
    }

    @Test
    void invalidAndMissingTextIsRejectedWithoutChangingTheCollection()
            throws Exception
    {
        mvc.perform(post("/api/settings/agent-skills").contentType(MediaType.APPLICATION_JSON).content("""
                        {"name":"Empty","instructions":" ","scope":"GLOBAL","enabled":true}
                        """))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/settings/agent-skills").contentType(MediaType.APPLICATION_JSON).content("""
                        {"scope":"GLOBAL","enabled":true}
                        """))
                .andExpect(status().isBadRequest());
        mvc.perform(put("/api/settings/agent-skills/missing").contentType(MediaType.APPLICATION_JSON).content("""
                        {"name":"Missing","instructions":"Some instructions","scope":"GLOBAL","enabled":true}
                        """))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/settings/agent-skills"))
                .andExpect(jsonPath("$.length()").value(service.list().size()))
                .andExpect(jsonPath("$[*].builtIn").value(everyItem(is(true))));
    }

    private String request(AgentSkill skill, String instructions, boolean enabled)
            throws Exception
    {
        return mapper.writeValueAsString(ImmutableMap.of("name", skill.name(), "instructions", instructions, "scope", skill.scope(), "enabled", enabled));
    }
}
