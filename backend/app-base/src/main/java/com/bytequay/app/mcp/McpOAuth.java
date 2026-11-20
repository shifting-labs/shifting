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

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.regex.Pattern;

import static com.google.common.base.Preconditions.checkArgument;
import static java.nio.charset.StandardCharsets.US_ASCII;
import static java.nio.charset.StandardCharsets.UTF_8;
import static java.util.concurrent.TimeUnit.MINUTES;
import static java.util.stream.Collectors.joining;

@Component
public class McpOAuth
{
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Pattern RESOURCE_METADATA = Pattern.compile("(?i)\\bresource_metadata\\s*=\\s*\"([^\"]+)\"");
    private static final Pattern SCOPE = Pattern.compile("(?i)\\bscope\\s*=\\s*\"([^\"]+)\"");
    private static final Duration TIMEOUT = Duration.ofSeconds(15);

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(TIMEOUT).followRedirects(HttpClient.Redirect.NEVER).build();
    private final ObjectMapper json;

    public McpOAuth(ObjectMapper json)
    {
        this.json = json;
    }

    public Login start(URI server, Optional<String> clientId, Optional<Integer> callbackPort, Consumer<String> onCredential)
    {
        URI resource = endpoint(server);
        var challenge = send(HttpRequest.newBuilder(resource).timeout(TIMEOUT).header("Accept", "application/json, text/event-stream").header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("""
                        {"jsonrpc":"2.0","id":1,"method":"initialize","params":{
                          "protocolVersion":"2025-11-25","capabilities":{},"clientInfo":{"name":"ByteQuay","version":"1"}}}
                        """)).build(),
                BodyHandlers.ofInputStream());
        try (var ignored = challenge.body()) {
            String bearer = challenge.headers().allValues("WWW-Authenticate").stream().filter(value -> value.regionMatches(true, 0, "Bearer ", 0, 7)).findFirst().orElse("");
            var metadataHint = RESOURCE_METADATA.matcher(bearer);
            List<URI> metadataUrls = metadataHint.find()
                    ? ImmutableList.of(discovered(resource, URI.create(metadataHint.group(1))))
                    : ImmutableList.of(wellKnown(resource, "oauth-protected-resource"), resource.resolve("/.well-known/oauth-protected-resource"));
            Resource metadata = discover(resource, metadataUrls, Resource.class);
            checkResource(resource, metadata.resource());
            URI issuer = discovered(resource, Optional.ofNullable(metadata.authorizationServers()).orElse(ImmutableList.of()).stream().findFirst()
                    .orElseThrow(() -> failed("The MCP server did not advertise an authorization server")));
            var as = discover(resource, ImmutableList.of(wellKnown(issuer, "oauth-authorization-server"), wellKnown(issuer, "openid-configuration"),
                    URI.create(issuer.toString().replaceFirst("/$", "") + "/.well-known/openid-configuration")), AuthorizationServer.class);
            if (!issuer.equals(as.issuer()) || !Optional.ofNullable(as.challenges()).orElse(ImmutableList.of()).contains("S256")) {
                throw failed("The authorization server must advertise its issuer and S256 PKCE support");
            }
            var scopeHint = SCOPE.matcher(bearer);
            String scope = scopeHint.find() ? scopeHint.group(1) : String.join(" ", Optional.ofNullable(metadata.scopes()).orElse(ImmutableList.of()));
            return listen(resource, metadata.resource(), as, clientId, callbackPort, scope, onCredential);
        }
        catch (IOException _) {
            throw failed("Could not contact the MCP authorization service");
        }
    }

    public String accessToken(URI server, String credential, Consumer<String> onRotation)
    {
        Credential saved = read(credential, Credential.class);
        if (!endpoint(server).equals(saved.server())) {
            throw failed("Sign in to the configured MCP server");
        }
        if (saved.expires() <= 0 || Instant.now().plusSeconds(30).getEpochSecond() < saved.expires()) {
            return saved.accessToken();
        }
        if (saved.refreshToken() == null || saved.refreshToken().isEmpty()) {
            throw failed("The MCP sign-in expired. Authenticate again");
        }
        var rotated = token(saved.server(), saved.resource(), saved.tokenEndpoint(), saved.clientId(),
                ImmutableMap.of("grant_type", "refresh_token", "refresh_token", saved.refreshToken()), saved.refreshToken());
        onRotation.accept(write(rotated));
        return rotated.accessToken();
    }

    /** The saved sign-in with its access token marked expired, so the next request refreshes it; empty when it cannot be refreshed. */
    public Optional<String> expire(String credential)
    {
        Credential saved;
        try {
            saved = read(credential, Credential.class);
        }
        catch (McpAuthenticationException _) {
            return Optional.empty();
        }
        if (saved.refreshToken() == null || saved.refreshToken().isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(write(new Credential(saved.server(), saved.resource(), saved.tokenEndpoint(), saved.clientId(), saved.accessToken(), saved.refreshToken(), 1)));
    }

    private Login listen(URI server, URI resource, AuthorizationServer as, Optional<String> providedClientId, Optional<Integer> callbackPort, String scope, Consumer<String> onCredential)
    {
        URI authorization = discovered(server, as.authorizationEndpoint());
        URI tokenEndpoint = discovered(server, as.tokenEndpoint());
        HttpServer listener;
        try {
            // A pre-registered client is allowed one exact redirect address, so its port must not change.
            listener = HttpServer.create(new InetSocketAddress("127.0.0.1", callbackPort.orElse(0)), 4);
        }
        catch (IOException _) {
            throw failed(callbackPort.map(port -> "Port " + port + " is in use. Close the app that uses it or choose another callback port")
                    .orElse("Could not open a local browser sign-in callback"));
        }
        listener.setExecutor(command -> Thread.startVirtualThread(command));
        listener.start();
        try {
            URI redirect = URI.create("http://127.0.0.1:" + listener.getAddress().getPort() + "/oauth/callback");
            String clientId = providedClientId.filter(id -> !id.isBlank()).orElseGet(() -> register(server, as.registrationEndpoint(), redirect));
            String verifier = random();
            String state = random();
            Map<String, String> params = new LinkedHashMap<>(ImmutableMap.of("response_type", "code", "client_id", clientId, "redirect_uri", redirect.toString(),
                    "code_challenge_method", "S256", "code_challenge", challenge(verifier), "state", state, "resource", resource.toString()));
            if (!scope.isBlank()) {
                params.put("scope", scope);
            }
            Login login = new Login(listener, URI.create(authorization + (authorization.getQuery() == null ? "?" : "&") + form(params)));
            listener.createContext(redirect.getPath(), exchange -> {
                try (exchange) {
                    var query = query(exchange.getRequestURI().getRawQuery());
                    boolean valid = exchange.getRequestMethod().equals("GET") && exchange.getRequestURI().getPath().equals(redirect.getPath())
                            && redirect.getAuthority().equals(exchange.getRequestHeaders().getFirst("Host")) && state.equals(query.get("state"));
                    if (!valid || !login.claimed.compareAndSet(false, true)) {
                        reply(exchange, 400, "Invalid sign-in callback.");
                        return;
                    }
                    try {
                        if (query.containsKey("error") || !query.containsKey("code")) {
                            throw failed("Browser sign-in was declined");
                        }
                        if ((Boolean.TRUE.equals(as.returnIssuer()) || query.containsKey("iss")) && !as.issuer().toString().equals(query.get("iss"))) {
                            throw failed("The authorization server did not match this sign-in");
                        }
                        var tokens = token(server, resource, tokenEndpoint, clientId, ImmutableMap.of("grant_type", "authorization_code", "code", query.get("code"),
                                "redirect_uri", redirect.toString(), "code_verifier", verifier), "");
                        if (!login.closed.get()) {
                            onCredential.accept(write(tokens));
                        }
                        reply(exchange, 200, "Sign-in complete. You can return to ByteQuay.");
                    }
                    catch (RuntimeException failure) {
                        login.error = failure instanceof McpAuthenticationException || failure instanceof McpUnavailableException ? failure.getMessage() : "Could not finish the MCP sign-in";
                        reply(exchange, 400, "Sign-in failed. Return to ByteQuay for details.");
                    }
                    finally {
                        login.close();
                    }
                }
            });
            CompletableFuture.delayedExecutor(5, MINUTES).execute(() -> {
                if (login.claimed.compareAndSet(false, true)) {
                    login.error = "Browser sign-in expired. Authenticate again";
                    login.close();
                }
            });
            return login;
        }
        catch (RuntimeException failure) {
            listener.stop(0);
            throw failure;
        }
    }

    private String register(URI server, URI register, URI redirect)
    {
        if (register == null) {
            throw failed("This authorization server requires a registered OAuth client ID. Add it in MCP settings");
        }
        var body = ImmutableMap.of("client_name", "ByteQuay", "redirect_uris", ImmutableList.of(redirect.toString()), "token_endpoint_auth_method", "none",
                "grant_types", ImmutableList.of("authorization_code", "refresh_token"), "response_types", ImmutableList.of("code"));
        var response = post(discovered(server, register), "application/json", write(body), Registered.class);
        if (response.id() == null || response.id().isBlank()) {
            throw failed("The authorization server did not return a client ID");
        }
        return response.id();
    }

    private Credential token(URI server, URI resource, URI tokenEndpoint, String clientId, Map<String, String> grant, String previousRefresh)
    {
        var body = ImmutableMap.<String, String>builder().putAll(grant).put("client_id", clientId).put("resource", resource.toString()).buildOrThrow();
        var tokens = post(discovered(server, tokenEndpoint), "application/x-www-form-urlencoded", form(body), Tokens.class);
        if (tokens.access() == null || tokens.access().isBlank() || !"Bearer".equalsIgnoreCase(tokens.type())) {
            throw failed("The authorization server did not return a bearer token");
        }
        long expires = tokens.expiresIn() == null ? 0 : Instant.now().plusSeconds(tokens.expiresIn()).getEpochSecond();
        return new Credential(server, resource, tokenEndpoint, clientId, tokens.access(), Optional.ofNullable(tokens.refresh()).orElse(previousRefresh), expires);
    }

    private <T> T post(URI uri, String contentType, String body, Class<T> type)
    {
        var request = HttpRequest.newBuilder(uri).timeout(TIMEOUT).header("Content-Type", contentType).header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build();
        var response = send(request, BodyHandlers.limiting(BodyHandlers.ofString(), 1024 * 1024));
        int status = response.statusCode();
        if (status / 100 != 2) {
            // OAuth reports a rejected grant or client with a 4xx answer; anything else may pass on a retry with the same credential.
            if (status / 100 == 4 && status != 408 && status != 429) {
                throw failed("The authorization server rejected the request (HTTP " + status + ")");
            }
            throw new McpUnavailableException("The authorization server is unavailable (HTTP " + status + ")");
        }
        return read(response.body(), type);
    }

    private <T> T discover(URI configured, List<URI> candidates, Class<T> type)
    {
        for (URI candidate : candidates.stream().distinct().toList()) {
            var request = HttpRequest.newBuilder(discovered(configured, candidate)).timeout(TIMEOUT).header("Accept", "application/json").GET().build();
            var response = send(request, BodyHandlers.limiting(BodyHandlers.ofString(), 1024 * 1024));
            if (response.statusCode() == 200) {
                return read(response.body(), type);
            }
        }
        throw failed("Could not discover the MCP authorization metadata");
    }

    private static void checkResource(URI requested, URI advertised)
    {
        if (advertised == null || !advertised.isAbsolute() || !requested.resolve("/").equals(advertised.resolve("/"))
                || advertised.getRawQuery() != null && !advertised.getRawQuery().equals(requested.getRawQuery())) {
            throw failed("Authorization metadata describes a different server");
        }
        String path = requested.normalize().getPath();
        String declared = advertised.normalize().getPath().replaceFirst("/$", "");
        if (!(path.equals(declared) || path.startsWith(declared + "/") || path.isEmpty() && declared.isEmpty())) {
            throw failed("Authorization metadata describes a different resource");
        }
    }

    static URI endpoint(URI value)
    {
        checkArgument(value != null && value.getHost() != null && value.getRawUserInfo() == null && value.getRawFragment() == null
                && ("https".equalsIgnoreCase(value.getScheme()) || "http".equalsIgnoreCase(value.getScheme()) && loopback(value)), "MCP requires HTTPS or a loopback HTTP address");
        return value;
    }

    private static URI discovered(URI server, URI value)
    {
        endpoint(value);
        if (loopback(value) && !loopback(server)) {
            throw failed("A remote MCP server cannot direct authentication to a loopback address");
        }
        return value;
    }

    private static boolean loopback(URI value)
    {
        return "localhost".equalsIgnoreCase(value.getHost()) || "127.0.0.1".equals(value.getHost()) || "[::1]".equals(value.getHost());
    }

    private static URI wellKnown(URI uri, String name)
    {
        return uri.resolve("/.well-known/" + name + uri.getRawPath().replaceFirst("/$", ""));
    }

    private <T> HttpResponse<T> send(HttpRequest request, HttpResponse.BodyHandler<T> handler)
    {
        try {
            return http.send(request, handler);
        }
        catch (IOException _) {
            throw new McpUnavailableException("Could not reach the MCP authorization service");
        }
        catch (InterruptedException _) {
            Thread.currentThread().interrupt();
            throw new McpUnavailableException("MCP authorization was interrupted");
        }
    }

    private <T> T read(String body, Class<T> type)
    {
        try {
            return json.readValue(body, type);
        }
        catch (JsonProcessingException _) {
            throw failed("The MCP authorization service returned invalid JSON");
        }
    }

    private String write(Object value)
    {
        try {
            return json.writeValueAsString(value);
        }
        catch (JsonProcessingException _) {
            throw failed("Could not encode the MCP authorization request");
        }
    }

    private static String form(Map<String, String> values)
    {
        return values.entrySet().stream().map(entry -> URLEncoder.encode(entry.getKey(), UTF_8) + "=" + URLEncoder.encode(entry.getValue(), UTF_8)).collect(joining("&"));
    }

    private static Map<String, String> query(String raw)
    {
        var params = new LinkedHashMap<String, String>();
        if (raw != null) {
            for (String part : raw.split("&")) {
                String[] kv = part.split("=", 2);
                if (kv.length == 2) {
                    params.put(URLDecoder.decode(kv[0], UTF_8), URLDecoder.decode(kv[1], UTF_8));
                }
            }
        }
        return params;
    }

    private static void reply(HttpExchange exchange, int code, String message)
            throws IOException
    {
        byte[] body = message.getBytes(UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "text/plain; charset=utf-8");
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        exchange.getResponseHeaders().set("Referrer-Policy", "no-referrer");
        exchange.sendResponseHeaders(code, body.length);
        exchange.getResponseBody().write(body);
        exchange.getResponseBody().close();
    }

    private static String random()
    {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static String challenge(String verifier)
    {
        try {
            return Base64.getUrlEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(US_ASCII)));
        }
        catch (NoSuchAlgorithmException failure) {
            throw new AssertionError(failure);
        }
    }

    private static McpAuthenticationException failed(String message)
    {
        return new McpAuthenticationException(message);
    }

    public static final class Login
            implements AutoCloseable
    {
        private final HttpServer listener;
        private final URI authorizationUrl;
        private final AtomicBoolean claimed = new AtomicBoolean();
        private final AtomicBoolean closed = new AtomicBoolean();
        private volatile String error;

        private Login(HttpServer listener, URI authorizationUrl)
        {
            this.listener = listener;
            this.authorizationUrl = authorizationUrl;
        }

        public URI authorizationUrl()
        {
            return authorizationUrl;
        }

        public Optional<String> failure()
        {
            return Optional.ofNullable(error);
        }

        @Override
        public void close()
        {
            if (closed.compareAndSet(false, true)) {
                claimed.set(true);
                listener.stop(0);
            }
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record Resource(URI resource, @JsonProperty("authorization_servers") List<URI> authorizationServers, @JsonProperty("scopes_supported") List<String> scopes) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record AuthorizationServer(URI issuer, @JsonProperty("authorization_endpoint") URI authorizationEndpoint, @JsonProperty("token_endpoint") URI tokenEndpoint,
            @JsonProperty("registration_endpoint") URI registrationEndpoint, @JsonProperty("code_challenge_methods_supported") List<String> challenges,
            @JsonProperty("authorization_response_iss_parameter_supported") Boolean returnIssuer) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record Registered(@JsonProperty("client_id") String id) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record Tokens(@JsonProperty("access_token") String access, @JsonProperty("refresh_token") String refresh,
            @JsonProperty("token_type") String type, @JsonProperty("expires_in") Long expiresIn) {}

    private record Credential(URI server, URI resource, URI tokenEndpoint, String clientId, String accessToken, String refreshToken, long expires) {}
}
