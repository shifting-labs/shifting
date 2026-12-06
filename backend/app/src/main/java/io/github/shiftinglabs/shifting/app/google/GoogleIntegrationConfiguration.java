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
package io.github.shiftinglabs.shifting.app.google;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.shiftinglabs.shifting.app.mcp.McpServerRegistry;
import io.github.shiftinglabs.shifting.core.store.AppSettingsStore;
import io.github.shiftinglabs.shifting.integration.google.impl.DefaultGoogleCalendars;
import io.github.shiftinglabs.shifting.integration.google.impl.DefaultGoogleMailbox;
import io.github.shiftinglabs.shifting.integration.google.impl.DefaultGoogleWorkspace;
import io.github.shiftinglabs.shifting.integration.google.impl.WorkspaceConnector;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.nio.file.Path;

@Configuration(proxyBeanMethods = false)
public class GoogleIntegrationConfiguration
{
    @Bean
    public WorkspaceConnector workspaceConnector(ObjectMapper mapper,
            @Value("${shifting.google.extension-directory:${user.home}/.gemini/extensions/google-workspace}") Path directory,
            @Value("${shifting.google.node:node}") String node,
            @Value("${shifting.google.gemini:gemini}") String gemini,
            @Value("${shifting.google.npm:npm}") String npm)
    {
        return new WorkspaceConnector(mapper, directory, node, gemini, npm);
    }

    @Bean
    public GoogleAgentServers googleAgentServers(McpServerRegistry registry, WorkspaceConnector connector)
    {
        return new GoogleAgentServers(registry, connector);
    }

    @Bean(initMethod = "loadAccounts", destroyMethod = "close")
    public DefaultGoogleWorkspace googleWorkspace(WorkspaceConnector connector, AppSettingsStore settings, ObjectMapper mapper, GoogleAgentServers agents)
    {
        return new DefaultGoogleWorkspace(connector, settings, mapper, agents);
    }

    @Bean
    public DefaultGoogleCalendars googleCalendars(DefaultGoogleWorkspace accounts)
    {
        return new DefaultGoogleCalendars(accounts);
    }

    @Bean(destroyMethod = "close")
    public DefaultGoogleMailbox googleMailbox(DefaultGoogleWorkspace accounts)
    {
        // The user's own temporary folder; attachments wait there only until they are opened, saved or forwarded.
        return new DefaultGoogleMailbox(accounts, Path.of(System.getProperty("java.io.tmpdir"), "shifting-google-attachments"));
    }
}
