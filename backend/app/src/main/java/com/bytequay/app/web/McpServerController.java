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
package com.bytequay.app.web;

import com.bytequay.app.mcp.McpServerRegistry;
import com.bytequay.app.mcp.McpServerView;
import com.bytequay.core.domain.McpServerConfig;
import com.bytequay.core.domain.McpServerConfig.Auth;
import com.bytequay.core.domain.McpServerConfig.Transport;
import com.fasterxml.jackson.annotation.JsonProperty;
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
import java.util.Objects;
import java.util.Optional;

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
        return servers.save(Optional.empty(), request.config(), request.token());
    }

    @PutMapping("/{id}")
    public List<McpServerView> update(@PathVariable String id, @RequestBody ServerRequest request)
    {
        return servers.save(Optional.of(id), request.config(), request.token());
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
            boolean allRepositories, List<String> workspaceIds, @JsonProperty(access = JsonProperty.Access.WRITE_ONLY) Optional<String> token)
    {
        public ServerRequest
        {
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
