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

import com.fasterxml.jackson.annotation.JsonProperty;
import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.shifting.app.mcp.McpServerRegistry;
import io.github.shiftinglabs.shifting.app.mcp.McpServerView;
import io.github.shiftinglabs.shifting.core.domain.McpServerConfig;
import io.github.shiftinglabs.shifting.core.domain.McpServerConfig.Auth;
import io.github.shiftinglabs.shifting.core.domain.McpServerConfig.Transport;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;

import static com.google.common.base.Preconditions.checkArgument;
import static java.util.Objects.requireNonNull;

@RestController
@RequestMapping("/api/settings/mcp-servers")
public class McpServerController
{
    private final McpServerRegistry servers;

    public McpServerController(McpServerRegistry servers)
    {
        this.servers = requireNonNull(servers, "servers is null");
    }

    @GetMapping
    public List<McpServerView> list(@RequestParam Optional<String> workspaceId)
    {
        return servers.list(workspaceId);
    }

    @PostMapping
    public List<McpServerView> add(@RequestBody ServerRequest request)
    {
        return servers.save(Optional.empty(), request.config(), request.token(), request.environment());
    }

    @PutMapping("/{id}")
    public List<McpServerView> update(@PathVariable String id, @RequestBody ServerRequest request)
    {
        return servers.save(Optional.of(id), request.config(), request.token(), request.environment());
    }

    @PostMapping("/{id}/connect")
    public List<McpServerView> connect(@PathVariable String id)
    {
        return servers.connect(id);
    }

    @PostMapping("/{id}/authenticate")
    public Authentication authenticate(@PathVariable String id)
    {
        return new Authentication(servers.authenticate(id));
    }

    @PostMapping("/{id}/disconnect")
    public List<McpServerView> disconnect(@PathVariable String id)
    {
        return servers.disconnect(id, false);
    }

    @PostMapping("/{id}/sign-out")
    public List<McpServerView> signOut(@PathVariable String id)
    {
        return servers.disconnect(id, true);
    }

    @DeleteMapping("/{id}")
    public List<McpServerView> remove(@PathVariable String id)
    {
        return servers.remove(id);
    }

    public record Authentication(URI authorizationUrl) {}

    public record ServerRequest(String name, Transport transport, String target, List<String> args, Auth auth, Optional<String> clientId, Optional<Integer> callbackPort,
            boolean allRepositories, List<String> workspaceIds, @JsonProperty(access = JsonProperty.Access.WRITE_ONLY) Optional<String> token,
            @JsonProperty(access = JsonProperty.Access.WRITE_ONLY) Optional<Map<String, String>> environment)
    {
        private static final Pattern VARIABLE = Pattern.compile("[A-Za-z_][A-Za-z0-9_]{0,199}");

        public ServerRequest
        {
            environment = environment.map(ImmutableMap::copyOf);
            environment.ifPresent(values -> checkArgument(values.size() <= 100 && values.entrySet().stream()
                            .allMatch(entry -> VARIABLE.matcher(entry.getKey()).matches() && entry.getValue().length() <= 8192 && entry.getValue().indexOf(0) < 0),
                    "Enter environment variables as NAME=value, with letters, digits and underscores in each name"));
            checkArgument(transport != null && auth != null, "Choose a transport and authentication method");
            checkArgument(args != null && args.stream().noneMatch(Objects::isNull), "An argument list is required");
            checkArgument(workspaceIds != null && workspaceIds.stream().noneMatch(Objects::isNull), "A repository list is required");
        }

        McpServerConfig config()
        {
            return new McpServerConfig(name, transport, target, args, auth, clientId, callbackPort, allRepositories, workspaceIds);
        }

        @Override
        public String toString()
        {
            return "MCP server settings request";
        }
    }
}
