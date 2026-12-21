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
package io.github.shiftinglabs.shifting.app.mcp;

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.core.domain.McpServerConfig.Auth;
import io.github.shiftinglabs.shifting.core.domain.McpServerConfig.Transport;

import java.util.List;
import java.util.Optional;

/** A saved MCP server as Settings shows it: never its secrets, only whether they are saved. */
public record McpServerView(
        String id,
        String name,
        Transport transport,
        String target,
        List<String> args,
        Auth auth,
        Optional<String> clientId,
        Optional<Integer> callbackPort,
        boolean hasEnvironment,
        boolean hasToken,
        boolean hasClientSecret,
        boolean allRepositories,
        List<String> workspaceIds)
{
    public McpServerView
    {
        args = ImmutableList.copyOf(args);
        workspaceIds = ImmutableList.copyOf(workspaceIds);
    }
}
