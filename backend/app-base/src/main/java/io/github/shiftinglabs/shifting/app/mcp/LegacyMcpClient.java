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
import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.client.transport.ServerParameters;
import io.modelcontextprotocol.client.transport.StdioClientTransport;
import io.modelcontextprotocol.spec.McpClientTransport;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;

import java.net.URI;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

import static com.google.common.base.Preconditions.checkState;
import static io.github.shiftinglabs.shifting.app.mcp.McpClientRuntime.CALL_TIMEOUT;
import static io.github.shiftinglabs.shifting.app.mcp.McpClientRuntime.CONNECT_TIMEOUT;
import static io.github.shiftinglabs.shifting.app.mcp.McpClientRuntime.MAX_BYTES;
import static io.github.shiftinglabs.shifting.app.mcp.McpClientRuntime.SCHEMA_VALIDATOR;
import static io.github.shiftinglabs.shifting.app.mcp.McpClientRuntime.WIRE_JSON;

final class LegacyMcpClient
{
    private LegacyMcpClient() {}

    static McpConnection connect(McpClientRuntime runtime, Optional<URI> uri, ServerParameters process, Supplier<Optional<String>> bearerToken)
    {
        McpClientTransport transport;
        Optional<StdioClientTransport> local = Optional.empty();
        if (uri.isPresent()) {
            URI endpointUri = uri.orElseThrow();
            transport = HttpClientStreamableHttpTransport.builder(endpointUri.resolve("/").toString()).endpoint(endpointUri.toString()).openConnectionOnStartup(false)
                    .jsonMapper(WIRE_JSON).connectTimeout(CONNECT_TIMEOUT).maxResponseSize(MAX_BYTES)
                    .httpRequestCustomizer((builder, method, endpoint, body, context) -> bearerToken.get().ifPresent(token -> builder.header("Authorization", "Bearer " + token)))
                    .build();
        }
        else {
            StdioClientTransport stdio = new StdioClientTransport(process, WIRE_JSON, MAX_BYTES)
            {
                // The SDK adds the server's variables to this builder; starting it empty keeps the backend's own environment out.
                @Override
                protected ProcessBuilder getProcessBuilder()
                {
                    ProcessBuilder builder = new ProcessBuilder();
                    builder.environment().clear();
                    return builder;
                }
            };
            stdio.setStdErrorHandler(_ -> {});
            transport = stdio;
            local = Optional.of(stdio);
        }
        McpSyncClient client = McpClient.sync(transport).jsonSchemaValidator(SCHEMA_VALIDATOR).requestTimeout(CALL_TIMEOUT).initializationTimeout(CONNECT_TIMEOUT).build();
        try {
            var capabilities = client.initialize().capabilities();
            ImmutableList.Builder<McpRemoteTool> tools = ImmutableList.builder();
            if (capabilities.tools() != null) {
                Set<String> cursors = new HashSet<>();
                var page = client.listTools();
                while (true) {
                    page.tools().forEach(tool -> tools.add(runtime.describe(tool.name(), tool.description(), tool.inputSchema())));
                    if (page.nextCursor() == null || page.nextCursor().isEmpty()) {
                        break;
                    }
                    checkState(cursors.size() < 100 && cursors.add(page.nextCursor()), "Invalid MCP tools pagination");
                    page = client.listTools(page.nextCursor());
                }
            }
            // A legacy call to an exited process waits out its whole timeout; closing the client fails it at once.
            AtomicBoolean exited = new AtomicBoolean();
            local.ifPresent(stdio -> Thread.startVirtualThread(() -> {
                stdio.awaitForExit();
                exited.set(true);
                client.closeGracefully();
            }));
            return runtime.connection(tools.build(), (name, arguments) -> client.callTool(new CallToolRequest(name, arguments)), client::closeGracefully, () -> !exited.get());
        }
        catch (RuntimeException failure) {
            client.close();
            throw failure;
        }
    }
}
