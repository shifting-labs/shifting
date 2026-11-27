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
package io.github.shiftinglabs.shifting.core.domain;

import com.google.common.collect.ImmutableList;

import java.net.URI;
import java.util.List;
import java.util.Optional;

import static com.google.common.base.Preconditions.checkArgument;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkText;
import static java.util.Objects.requireNonNull;

public record McpServerConfig(String name, Transport transport, String target, List<String> args, Auth auth, Optional<String> clientId,
        Optional<Integer> callbackPort, boolean allRepositories, List<String> workspaceIds)
{
    public enum Transport { HTTP, STDIO }

    public enum Auth { NONE, BEARER, OAUTH }

    public McpServerConfig
    {
        name = checkText(name, "Server name", 100).strip();
        requireNonNull(transport, "transport is null");
        target = checkText(target, "Server address or command", 8192).strip();
        args = ImmutableList.copyOf(args);
        requireNonNull(auth, "auth is null");
        clientId = clientId.map(String::strip).filter(value -> !value.isEmpty());
        workspaceIds = ImmutableList.copyOf(workspaceIds);
        checkArgument(!allRepositories || workspaceIds.isEmpty(), "Choose all repositories or a repository list");
        workspaceIds.forEach(id -> checkText(id, "Repository ID", 200));
        checkArgument(workspaceIds.stream().distinct().count() == workspaceIds.size(), "Duplicate repository");
        checkArgument(auth == Auth.OAUTH || clientId.isEmpty(), "A client ID applies only to browser sign-in");
        requireNonNull(callbackPort, "callbackPort is null");
        checkArgument(auth == Auth.OAUTH || callbackPort.isEmpty(), "A callback port applies only to browser sign-in");
        callbackPort.ifPresent(port -> checkArgument(port > 0 && port <= 65535, "Use a callback port from 1 to 65535"));
        if (transport == Transport.STDIO) {
            checkArgument(auth == Auth.NONE, "Local commands use local authentication");
            checkArgument(target.indexOf(0) < 0 && args.stream().noneMatch(arg -> arg.indexOf(0) >= 0), "Invalid local command or argument");
        }
        else {
            URI uri;
            try {
                uri = URI.create(target);
            }
            catch (IllegalArgumentException _) {
                throw new IllegalArgumentException("Enter a valid MCP server URL");
            }
            checkArgument(args.isEmpty(), "A remote server does not take command arguments");
            checkArgument(uri.getHost() != null && uri.getUserInfo() == null && uri.getFragment() == null, "Enter a server URL without credentials or a fragment");
            checkArgument("https".equalsIgnoreCase(uri.getScheme()) || (loopback(uri) && "http".equalsIgnoreCase(uri.getScheme())), "Use HTTPS or a loopback HTTP address");
        }
    }

    /** Whether the address names this Mac, the only host a server may reach over plain HTTP. */
    public static boolean loopback(URI uri)
    {
        return "localhost".equalsIgnoreCase(uri.getHost()) || "127.0.0.1".equals(uri.getHost()) || "[::1]".equals(uri.getHost());
    }

    public boolean allows(String workspaceId)
    {
        return allRepositories || workspaceIds.contains(workspaceId);
    }

    public boolean sameEndpoint(McpServerConfig other)
    {
        return transport == other.transport && target.equals(other.target) && args.equals(other.args) && auth == other.auth && clientId.equals(other.clientId);
    }
}
