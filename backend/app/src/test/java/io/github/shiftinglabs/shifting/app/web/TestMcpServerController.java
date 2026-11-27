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
import io.github.shiftinglabs.shifting.app.mcp.McpClientRuntime;
import io.github.shiftinglabs.shifting.app.mcp.McpOAuth;
import io.github.shiftinglabs.shifting.app.mcp.McpServerRegistry;
import io.github.shiftinglabs.shifting.core.domain.McpServerConfig;
import io.github.shiftinglabs.shifting.core.store.McpServerStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup;

class TestMcpServerController
{
    private final McpServerStore store = mock(McpServerStore.class);
    private final McpServerRegistry servers = new McpServerRegistry(store, mock(WorkspaceStore.class), mock(McpClientRuntime.class), mock(McpOAuth.class));
    private final MockMvc mvc = standaloneSetup(new McpServerController(servers))
            .setMessageConverters(new MappingJackson2HttpMessageConverter(new ObjectMapper().findAndRegisterModules()))
            .setControllerAdvice(new GlobalExceptionHandler())
            .build();

    @Test
    void addBearerServerWithoutLeakingTokenAndFilterByWorkspace()
            throws Exception
    {
        String body = mvc.perform(post("/api/settings/mcp-servers").contentType(MediaType.APPLICATION_JSON).content("""
                        {"name":"Docs","target":"https://docs.example.test/mcp","args":[],"transport":"HTTP","auth":"BEARER",
                        "allRepositories":false,"workspaceIds":[],"token":"secret-token"}
                        """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].status").value("DISCONNECTED"))
                .andReturn().getResponse().getContentAsString();
        assertThat(body).doesNotContain("secret-token");
        verify(store).save(anyString(), any(McpServerConfig.class), eq(false), eq(Optional.of("secret-token")));
        mvc.perform(get("/api/settings/mcp-servers").param("workspaceId", "work"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    void localServerEnvironmentIsSavedButNeverReturned()
            throws Exception
    {
        String body = mvc.perform(post("/api/settings/mcp-servers").contentType(MediaType.APPLICATION_JSON).content("""
                        {"name":"Database","target":"db-mcp","args":[],"transport":"STDIO","auth":"NONE",
                        "allRepositories":false,"workspaceIds":[],"environment":{"DB_PASSWORD":"secret-value"}}
                        """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].hasEnvironment").value(true))
                .andReturn().getResponse().getContentAsString();
        assertThat(body).doesNotContain("secret-value");
        verify(store).save(anyString(), any(McpServerConfig.class), eq(false), eq(Optional.of("{\"DB_PASSWORD\":\"secret-value\"}")));
        mvc.perform(post("/api/settings/mcp-servers").contentType(MediaType.APPLICATION_JSON).content("""
                        {"name":"Other","target":"db-mcp","args":[],"transport":"STDIO","auth":"NONE",
                        "allRepositories":false,"workspaceIds":[],"environment":{"DB PASSWORD":"secret-value"}}
                        """))
                .andExpect(status().isBadRequest());
    }

    @Test
    void malformedInputCannotBecomeAnAllRepositoryGrant()
            throws Exception
    {
        mvc.perform(post("/api/settings/mcp-servers").contentType(MediaType.APPLICATION_JSON).content("""
                        {"name":"Docs","target":"https://docs.example.test/mcp","allRepositories":true}
                        """))
                .andExpect(status().isBadRequest());
    }
}
