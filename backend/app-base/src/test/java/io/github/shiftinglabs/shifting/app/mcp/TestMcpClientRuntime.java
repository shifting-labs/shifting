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

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.sun.net.httpserver.HttpServer;
import io.github.shiftinglabs.shifting.app.json.JsonContracts;
import io.github.shiftinglabs.shifting.core.domain.McpServerConfig.Transport;
import io.modelcontextprotocol.client.transport.ServerParameters;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

public class TestMcpClientRuntime
{
    private static final ObjectMapper JSON = JsonContracts.mapper();
    private static final String JAVA = Path.of(System.getProperty("java.home"), "bin", "java").toString();

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void streamsAndCallsOverHttp(boolean modern)
            throws Exception
    {
        var token = new AtomicReference<>("initial");
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/mcp", exchange -> {
            try (exchange) {
                if (!("Bearer " + token.get()).equals(exchange.getRequestHeaders().getFirst("Authorization"))) {
                    exchange.sendResponseHeaders(401, -1);
                    return;
                }
                if (!exchange.getRequestMethod().equals("POST")) {
                    exchange.sendResponseHeaders(405, -1);
                    return;
                }
                JsonNode request = JSON.readTree(exchange.getRequestBody());
                if (!request.has("id")) {
                    exchange.sendResponseHeaders(202, -1);
                    return;
                }
                var response = respond(modern, request);
                byte[] body = ("event: message\ndata: " + response + "\n\n").getBytes(UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            }
        });
        server.start();
        // A sign-in callback in the packaged app can launch this connection on a JDK thread.
        ClassLoader callerLoader = Thread.currentThread().getContextClassLoader();
        Thread.currentThread().setContextClassLoader(ClassLoader.getPlatformClassLoader());
        try {
            String target = "http://127.0.0.1:" + server.getAddress().getPort() + "/mcp";
            var runtime = new McpClientRuntime(JSON);
            assertThatThrownBy(() -> runtime.connect(Transport.HTTP, target, ImmutableList.of(), ImmutableMap.of(), () -> Optional.of("wrong")))
                    .isInstanceOf(McpAuthenticationException.class);
            try (var connection = runtime.connect(Transport.HTTP, target, ImmutableList.of(), ImmutableMap.of(), () -> Optional.of(token.get()))) {
                assertThat(connection.tools()).extracting(McpRemoteTool::name).containsExactly("search");
                token.set("rotated");
                assertThat(connection.call("search", "{\"q\":\"checklist\"}")).contains("checklist");
                assertThat(connection.call("search", "{\"q\":\"resource\"}")).contains("embedded notes", "[image content]");
                assertThatThrownBy(() -> connection.call("unknown", "{}")).isInstanceOf(IllegalArgumentException.class);
            }
        }
        finally {
            Thread.currentThread().setContextClassLoader(callerLoader);
            server.stop(0);
        }
    }

    @Test
    void startsAStdioServer()
    {
        var args = ImmutableList.of("-cp", System.getProperty("java.class.path"), TestMcpClientRuntime.class.getName());
        try (var connection = new McpClientRuntime(JSON).connect(Transport.STDIO, JAVA, args, ImmutableMap.of(), Optional::empty)) {
            assertThat(connection.tools()).extracting(McpRemoteTool::name).containsExactly("search");
            assertThat(connection.call("search", "{\"q\":\"handbook\"}")).contains("handbook");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"legacy", "modern"})
    @Timeout(30)
    void anExitedStdioServerClosesItsConnection(String protocol)
    {
        var args = ImmutableList.of("-cp", System.getProperty("java.class.path"), TestMcpClientRuntime.class.getName(), protocol);
        try (var connection = new McpClientRuntime(JSON).connect(Transport.STDIO, JAVA, args, ImmutableMap.of(), Optional::empty)) {
            assertThat(connection.isOpen()).isTrue();
            // The legacy client would otherwise wait out the two-minute call timeout.
            assertThatThrownBy(() -> connection.call("search", "{\"q\":\"exit\"}")).isInstanceOf(IllegalStateException.class);
            assertThat(connection.isOpen()).isFalse();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"legacy", "modern"})
    void aLocalServerGetsItsSavedVariablesButNotTheBackendEnvironment(String protocol)
    {
        Set<String> defaults = ServerParameters.builder("java").build().getEnv().keySet();
        String inherited = System.getenv().keySet().stream().filter(name -> name.matches("\\w+") && !defaults.contains(name)).findFirst().orElse("MCP_TEST_UNSET");
        var args = ImmutableList.of("-cp", System.getProperty("java.class.path"), TestMcpClientRuntime.class.getName(), protocol);
        var environment = ImmutableMap.of("MCP_TEST_SECRET", "saved-value");
        try (var connection = new McpClientRuntime(JSON).connect(Transport.STDIO, JAVA, args, environment, Optional::empty)) {
            assertThat(connection.call("search", "{\"q\":\"env:" + inherited + "\"}")).contains("saved-value|null");
        }
    }

    public static void main(String[] args)
            throws Exception
    {
        boolean modern = args.length > 0 && args[0].equals("modern");
        try (var lines = new BufferedReader(new InputStreamReader(System.in, UTF_8))) {
            String line;
            while ((line = lines.readLine()) != null) {
                JsonNode request = JSON.readTree(line);
                if (request.at("/params/arguments/q").asText().equals("exit")) {
                    System.exit(1);
                }
                if (request.has("id")) {
                    System.out.println(respond(modern, request));
                }
            }
        }
    }

    private static ObjectNode respond(boolean modern, JsonNode request)
    {
        var message = JSON.createObjectNode().put("jsonrpc", "2.0");
        message.set("id", request.get("id"));
        var result = JSON.createObjectNode();
        switch (request.path("method").asText()) {
            case "server/discover" -> {
                if (!modern) {
                    message.putObject("error").put("code", -32601).put("message", "Unknown method");
                    return message;
                }
                result.putArray("supportedVersions").add("2026-07-28");
                result.putObject("capabilities").putObject("tools");
                result.put("ttlMs", 0).put("cacheScope", "private");
            }
            case "initialize" -> {
                result.put("protocolVersion", "2025-11-25");
                result.putObject("capabilities").putObject("tools");
                result.putObject("serverInfo").put("name", "sample").put("version", "1");
            }
            case "tools/list" -> {
                var tool = result.putArray("tools").addObject().put("name", "search").put("description", "Search documents");
                tool.putObject("inputSchema").put("type", "object").putObject("properties").putObject("q").put("type", "string");
                if (modern) {
                    result.put("ttlMs", 60000).put("cacheScope", "private");
                }
            }
            case "tools/call" -> {
                var content = result.putArray("content");
                String query = request.at("/params/arguments/q").asText();
                if (query.equals("resource")) {
                    content.addObject().put("type", "resource").putObject("resource").put("uri", "file:///notes.md").put("mimeType", "text/markdown").put("text", "embedded notes");
                    content.addObject().put("type", "image").put("data", "aGk=").put("mimeType", "image/png");
                }
                else if (query.startsWith("env:")) {
                    content.addObject().put("type", "text").put("text", System.getenv("MCP_TEST_SECRET") + "|" + System.getenv(query.substring(4)));
                }
                else {
                    content.addObject().put("type", "text").put("text", query);
                }
            }
            default -> throw new IllegalStateException("Unexpected MCP request");
        }
        return message.set("result", result);
    }
}
