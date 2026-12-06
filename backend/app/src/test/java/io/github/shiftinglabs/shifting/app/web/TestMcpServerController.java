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
import io.github.shiftinglabs.shifting.app.mcp.McpServerRegistry;
import io.github.shiftinglabs.shifting.core.domain.McpServerConfig;
import io.github.shiftinglabs.shifting.core.store.McpServerStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup;

class TestMcpServerController
{
    private final MemoryStore store = new MemoryStore();
    private final McpServerRegistry servers = new McpServerRegistry(store, mock(WorkspaceStore.class));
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
                .andExpect(jsonPath("$[0].hasToken").value(true))
                .andReturn().getResponse().getContentAsString();
        assertThat(body).doesNotContain("secret-token");
        assertThat(store.credentials.values()).containsExactly("secret-token");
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
        assertThat(store.credentials.values()).containsExactly("{\"DB_PASSWORD\":\"secret-value\"}");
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

    private static final class MemoryStore
            implements McpServerStore
    {
        private final Map<String, Saved> rows = new LinkedHashMap<>();
        private final Map<String, String> credentials = new LinkedHashMap<>();

        @Override
        public synchronized List<Saved> list()
        {
            return ImmutableList.copyOf(rows.values());
        }

        @Override
        public synchronized Optional<String> credential(String id)
        {
            return Optional.ofNullable(credentials.get(id));
        }

        @Override
        public synchronized void save(String id, McpServerConfig config, boolean enabled, Optional<String> credential)
        {
            rows.put(id, new Saved(id, config, enabled, credential.isPresent()));
            credential.ifPresentOrElse(value -> credentials.put(id, value), () -> credentials.remove(id));
        }

        @Override
        public synchronized void delete(String id)
        {
            rows.remove(id);
            credentials.remove(id);
        }
    }
}
