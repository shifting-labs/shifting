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
package com.bytequay.app.mcp;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.MissingNode;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSet;
import io.modelcontextprotocol.client.transport.McpHttpClientTransportAuthorizationException;
import io.modelcontextprotocol.client.transport.ServerParameters;
import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.json.jackson2.JacksonMcpJsonMapperSupplier;
import io.modelcontextprotocol.json.schema.JsonSchemaValidator;
import io.modelcontextprotocol.json.schema.jackson2.JacksonJsonSchemaValidatorSupplier;
import io.modelcontextprotocol.modern.McpException;
import io.modelcontextprotocol.modern.client.McpClient;
import io.modelcontextprotocol.modern.client.McpClientException;
import io.modelcontextprotocol.modern.client.McpResponseLostException;
import io.modelcontextprotocol.modern.client.McpSubscriptionLostException;
import io.modelcontextprotocol.modern.client.McpSyncClient;
import io.modelcontextprotocol.modern.client.McpTimeoutException;
import io.modelcontextprotocol.modern.client.transport.HttpClientMcpTransport;
import io.modelcontextprotocol.modern.client.transport.McpClientTransport;
import io.modelcontextprotocol.modern.client.transport.McpHttpRequestCustomizer;
import io.modelcontextprotocol.modern.client.transport.McpHttpStatusException;
import io.modelcontextprotocol.modern.client.transport.StdioMcpClientTransport;
import io.modelcontextprotocol.spec.McpError;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiFunction;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

import static com.google.common.base.Preconditions.checkArgument;
import static java.util.Locale.ROOT;

@Component
public class McpClientRuntime
{
    static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(20);
    static final Duration CALL_TIMEOUT = Duration.ofMinutes(2);
    static final int MAX_BYTES = 4 * 1024 * 1024;
    private static final Set<Integer> DISCOVERY_REJECTED = ImmutableSet.of(400, 404, 405, 406, 415);

    // OAuth callbacks can run on a JDK HTTP thread with no access to Boot's nested-jar service providers.
    static final McpJsonMapper WIRE_JSON = new JacksonMcpJsonMapperSupplier().get();
    static final JsonSchemaValidator SCHEMA_VALIDATOR = new JacksonJsonSchemaValidatorSupplier().get();

    private final ObjectMapper mapper;

    public McpClientRuntime(ObjectMapper mapper)
    {
        this.mapper = mapper;
    }

    public McpConnection connect(String transport, String target, List<String> args, Map<String, String> environment, Supplier<Optional<String>> bearerToken)
    {
        boolean local = switch (transport.toLowerCase(ROOT)) {
            case "http" -> false;
            case "stdio" -> true;
            default -> throw new IllegalArgumentException("Unknown MCP transport");
        };
        checkArgument(local || environment.isEmpty(), "Environment variables apply only to local commands");
        Optional<URI> uri = local ? Optional.empty() : Optional.of(McpOAuth.endpoint(URI.create(target)));
        // The SDK adds its defaults, such as PATH and HOME, to these variables.
        ServerParameters process = ServerParameters.builder(target).args(args).env(environment).build();
        try {
            return modern(uri, process, bearerToken);
        }
        catch (RuntimeException failure) {
            // Legacy servers reject the stateless protocol's discovery request. Only discovery is retried.
            if (!(failure instanceof McpException || failure instanceof McpTimeoutException
                    || failure instanceof McpHttpStatusException status && DISCOVERY_REJECTED.contains(status.statusCode()))) {
                throw sanitized(failure, "Could not discover the MCP server");
            }
        }
        try {
            return LegacyMcpClient.connect(this, uri, process, bearerToken);
        }
        catch (RuntimeException failure) {
            throw sanitized(failure, "Could not initialize the MCP server");
        }
    }

    /**
     * Starts a local server with only its own variables. The SDK would add them to the backend's environment, which
     * holds the desktop session token and provider credentials; passing them as arguments would show them in ps.
     */
    private static Process start(ServerParameters process)
    {
        ProcessBuilder builder = new ProcessBuilder(ImmutableList.<String>builder().add(process.getCommand()).addAll(process.getArgs()).build())
                .redirectError(ProcessBuilder.Redirect.DISCARD);
        builder.environment().clear();
        builder.environment().putAll(process.getEnv());
        try {
            return builder.start();
        }
        catch (IOException _) {
            throw new IllegalStateException("Could not start the MCP server command");
        }
    }

    private McpConnection modern(Optional<URI> uri, ServerParameters process, Supplier<Optional<String>> bearerToken)
    {
        McpClientTransport transport;
        Runnable close;
        BooleanSupplier alive = () -> true;
        if (uri.isPresent()) {
            transport = HttpClientMcpTransport.builder(uri.orElseThrow()).jsonMapper(WIRE_JSON).connectTimeout(CONNECT_TIMEOUT).maxResponseSize(MAX_BYTES)
                    .requestCustomizer(McpHttpRequestCustomizer.fromSync((request, headers, context) ->
                            bearerToken.get().ifPresent(token -> headers.set("Authorization", "Bearer " + token))))
                    .build();
            close = () -> {};
        }
        else {
            Process child = start(process);
            StdioMcpClientTransport stdio = StdioMcpClientTransport.builder(child.getInputStream(), child.getOutputStream()).jsonMapper(WIRE_JSON).inputMaxSize(MAX_BYTES).start();
            transport = stdio;
            close = () -> {
                try {
                    stdio.close();
                }
                finally {
                    child.destroy();
                }
            };
            alive = child::isAlive;
        }
        try {
            McpSyncClient client = McpClient.sync(transport).jsonMapper(WIRE_JSON).roundTimeout(CONNECT_TIMEOUT).callTimeout(CALL_TIMEOUT).build();
            var capabilities = client.discover().capabilities();
            List<McpRemoteTool> tools = capabilities.tools() == null ? ImmutableList.of() : client.listTools().callTimeout(CONNECT_TIMEOUT).list().tools().stream()
                    .map(tool -> describe(tool.name(), tool.description(), tool.inputSchema())).toList();
            return connection(tools, (name, arguments) -> client.tool(name).arguments(arguments).roundTimeout(CALL_TIMEOUT).call(), close, alive);
        }
        catch (RuntimeException failure) {
            close.run();
            throw failure;
        }
    }

    McpRemoteTool describe(String name, String description, Object inputSchema)
    {
        return new McpRemoteTool(name, Optional.ofNullable(description).orElse(""), json(inputSchema));
    }

    McpConnection connection(List<McpRemoteTool> tools, BiFunction<String, Map<String, Object>, Object> call, Runnable close, BooleanSupplier alive)
    {
        return new McpConnection()
        {
            private final List<McpRemoteTool> offered = ImmutableList.copyOf(tools);
            private final AtomicBoolean open = new AtomicBoolean(true);

            @Override
            public List<McpRemoteTool> tools()
            {
                return offered;
            }

            @Override
            public String call(String name, String argumentsJson)
            {
                checkArgument(offered.stream().anyMatch(tool -> tool.name().equals(name)), "The tool is unavailable");
                Map<String, Object> arguments;
                try {
                    arguments = mapper.readValue(argumentsJson, new TypeReference<>() {});
                    checkArgument(arguments != null, "Tool arguments must be a JSON object");
                }
                catch (JsonProcessingException _) {
                    throw new IllegalArgumentException("Tool arguments must be a JSON object");
                }
                Object response;
                try {
                    response = call.apply(name, arguments);
                }
                catch (RuntimeException failure) {
                    IllegalStateException sanitized = sanitized(failure, "The MCP tool call failed");
                    if (!(sanitized instanceof McpAuthenticationException) && !answered(failure)) {
                        open.set(false);
                    }
                    throw sanitized;
                }
                return result(response);
            }

            @Override
            public boolean isOpen()
            {
                return open.get() && alive.getAsBoolean();
            }

            @Override
            public void close()
            {
                open.set(false);
                close.run();
            }
        };
    }

    // The host-tool interface carries text. Preserve MCP's error flag, textual blocks and structured results,
    // without sending base64 images or resource blobs to the language model as text.
    String result(Object response)
    {
        var value = mapper.valueToTree(response);
        var result = mapper.createObjectNode();
        result.put("isError", value.path("isError").asBoolean());
        var content = result.putArray("content");
        value.path("content").forEach(block -> {
            // An embedded resource carries its text inside; its blob form stays out like an image.
            JsonNode text = switch (block.path("type").asText()) {
                case "text" -> block.path("text");
                case "resource" -> block.at("/resource/text");
                default -> MissingNode.getInstance();
            };
            content.add(text.isTextual() ? text.asText() : "[" + block.path("type").asText("non-text") + " content]");
        });
        if (value.hasNonNull("structuredContent")) {
            result.set("structuredContent", value.get("structuredContent"));
        }
        return json(result);
    }

    private String json(Object value)
    {
        try {
            return mapper.writeValueAsString(value);
        }
        catch (JsonProcessingException _) {
            throw new IllegalStateException("Invalid MCP response");
        }
    }

    // A server that replied, even with an error or after the call timed out, still has its transport; any other failure dropped it.
    private static boolean answered(RuntimeException failure)
    {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof McpResponseLostException || cause instanceof McpSubscriptionLostException) {
                return false;
            }
            if (cause instanceof McpException || cause instanceof McpError || cause instanceof McpClientException || cause instanceof TimeoutException) {
                return true;
            }
        }
        return false;
    }

    static IllegalStateException sanitized(RuntimeException failure, String fallback)
    {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof McpAuthenticationException authentication) {
                return authentication;
            }
            if (cause instanceof McpHttpClientTransportAuthorizationException
                    || cause instanceof McpHttpStatusException http && (http.statusCode() == 401 || http.statusCode() == 403)) {
                return new McpAuthenticationException("The MCP server requires authentication");
            }
        }
        return new IllegalStateException(fallback);
    }
}
