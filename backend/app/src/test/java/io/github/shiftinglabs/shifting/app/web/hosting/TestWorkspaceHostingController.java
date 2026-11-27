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
package io.github.shiftinglabs.shifting.app.web.hosting;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jdk8.Jdk8Module;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import io.github.shiftinglabs.shifting.app.agent.runtime.AgentProperties;
import io.github.shiftinglabs.shifting.app.agent.runtime.AgentServingGate;
import io.github.shiftinglabs.shifting.app.web.GlobalExceptionHandler;
import io.github.shiftinglabs.shifting.app.web.agent.AgentRequestFilter;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceException;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceHostingService;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceRepositoryService;
import io.github.shiftinglabs.shifting.core.hosting.WorkspaceHostingBinding;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.file.Path;
import java.time.Duration;
import java.util.Optional;

import static io.github.shiftinglabs.shifting.app.web.agent.AgentController.SESSION_HEADER;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup;

class TestWorkspaceHostingController
{
    private static final String SESSION = "desktop-session";
    private static final String BASE = "/api/workspaces/workspace/hosting";
    private static final WorkspaceHostingBinding BINDING = new WorkspaceHostingBinding("workspace", 20, 30, Optional.of(31L));
    private final WorkspaceHostingService hosting = mock(WorkspaceHostingService.class);
    private final WorkspaceRepositoryService repositories = mock(WorkspaceRepositoryService.class);

    @ParameterizedTest
    @CsvSource({"GET,/api/workspaces/workspace/hosting", "POST,/api/workspaces/workspace/hosting"})
    void requiresLocalDesktopSession(String method, String path)
            throws Exception
    {
        mvc().perform(request(HttpMethod.valueOf(method), path).contentType(MediaType.APPLICATION_JSON).content("{\"accountId\":20}"))
                .andExpect(status().isUnauthorized());
        mvc().perform(request(HttpMethod.valueOf(method), path).header(SESSION_HEADER, SESSION).header("Origin", "https://example.com")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"accountId\":20}"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(hosting);
    }

    @Test
    void bindsOnlyTheExplicitAccountAndReturnsRetainedIdentities()
            throws Exception
    {
        when(hosting.bind("workspace", 20)).thenReturn(BINDING);
        mvc().perform(post(BASE).header(SESSION_HEADER, SESSION).contentType(MediaType.APPLICATION_JSON).content("{\"accountId\":20}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.workspaceId").value("workspace"))
                .andExpect(jsonPath("$.accountId").value(20))
                .andExpect(jsonPath("$.selectedRepositoryId").value(30))
                .andExpect(jsonPath("$.upstreamRepositoryId").value(31));
        verify(hosting).bind("workspace", 20);
        verify(repositories).requestSyncAfterConfigurationChange("workspace");
    }

    @Test
    void readsRetainedBinding()
            throws Exception
    {
        when(hosting.findBinding("workspace")).thenReturn(Optional.of(BINDING));
        mvc().perform(get(BASE).header(SESSION_HEADER, SESSION)).andExpect(status().isOk()).andExpect(jsonPath("$.accountId").value(20));
    }

    @Test
    void mapsInvalidAccountSelectionToBadRequest()
            throws Exception
    {
        when(hosting.bind("workspace", 0)).thenThrow(new IllegalArgumentException("accountId must be positive"));
        mvc().perform(post(BASE).header(SESSION_HEADER, SESSION).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void retainsExistingWorkspaceNotFoundResponse()
            throws Exception
    {
        when(hosting.findBinding("workspace")).thenThrow(WorkspaceException.notFound("workspace"));
        mvc().perform(get(BASE).header(SESSION_HEADER, SESSION)).andExpect(status().isNotFound());
    }

    private MockMvc mvc()
    {
        AgentProperties properties = new AgentProperties(Path.of("/tmp/agent-runtime"), Duration.ofMinutes(30), SESSION, "codex",
                Path.of("/tmp/agent-codex-home"), "claude", Path.of("/tmp/agent-claude-home"));
        ObjectMapper mapper = Jackson2ObjectMapperBuilder.json().modules(new Jdk8Module(), new JavaTimeModule()).build();
        return standaloneSetup(new WorkspaceHostingController(hosting, repositories))
                .setControllerAdvice(new GlobalExceptionHandler(), new HostingExceptionHandler())
                .setMessageConverters(new MappingJackson2HttpMessageConverter(mapper))
                .addFilters(new AgentRequestFilter(properties, mapper, new AgentServingGate()))
                .build();
    }
}
