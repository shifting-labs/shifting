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

import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableMap;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.github.shiftinglabs.shifting.app.json.JsonContracts;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse.BodyHandlers;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Base64;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static java.nio.charset.StandardCharsets.UTF_8;
import static java.util.stream.Collectors.toMap;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TestMcpOAuth
{
    private static final ObjectMapper JSON = JsonContracts.mapper();

    @Test
    void registersAuthorizesAndRotatesTokensForTheirResource()
            throws Exception
    {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        URI issuer = URI.create("http://127.0.0.1:" + server.getAddress().getPort());
        URI resource = issuer.resolve("/mcp");
        var redirect = new AtomicReference<String>();
        var verifier = new AtomicReference<String>();
        server.createContext("/mcp", exchange -> {
            exchange.getResponseHeaders().set("WWW-Authenticate", "Bearer resource_metadata=\"" + issuer.resolve("/metadata") + "\", scope=\"docs.read\"");
            reply(exchange, 401, "{}");
        });
        server.createContext("/metadata", exchange -> reply(exchange, 200, """
                {"resource":"%s","authorization_servers":["%s"],"scopes_supported":["docs.read","docs.write"]}
                """.formatted(resource, issuer)));
        server.createContext("/.well-known/oauth-authorization-server", exchange -> reply(exchange, 200, """
                {"issuer":"%s","authorization_endpoint":"%s/login","token_endpoint":"%s/token","registration_endpoint":"%s/register","code_challenge_methods_supported":["S256"]}
                """.formatted(issuer, issuer, issuer, issuer)));
        server.createContext("/register", exchange -> {
            var data = JSON.readTree(exchange.getRequestBody());
            redirect.set(data.path("redirect_uris").get(0).asText());
            reply(exchange, 201, "{\"client_id\":\"registered-client\"}");
        });
        server.createContext("/token", exchange -> {
            var grant = query(new String(exchange.getRequestBody().readAllBytes(), UTF_8));
            if (!resource.toString().equals(grant.get("resource")) || !"registered-client".equals(grant.get("client_id"))) {
                reply(exchange, 400, "{}");
            }
            else if ("authorization_code".equals(grant.get("grant_type")) && redirect.get().equals(grant.get("redirect_uri")) && "valid".equals(grant.get("code"))) {
                verifier.set(grant.get("code_verifier"));
                reply(exchange, 200, "{\"access_token\":\"first\",\"refresh_token\":\"refresh\",\"token_type\":\"Bearer\",\"expires_in\":1}");
            }
            else if ("refresh_token".equals(grant.get("grant_type")) && "refresh".equals(grant.get("refresh_token"))) {
                reply(exchange, 200, "{\"access_token\":\"second\",\"refresh_token\":\"next-refresh\",\"token_type\":\"Bearer\",\"expires_in\":3600}");
            }
            else {
                reply(exchange, 400, "{}");
            }
        });
        server.start();
        var oauth = new McpOAuth(JSON);
        var credential = new AtomicReference<String>();
        try (var login = oauth.start(resource, Optional.empty(), Optional.empty(), credential::set);
                var browser = HttpClient.newHttpClient()) {
            var authorization = query(login.authorizationUrl().getRawQuery());
            assertThat(authorization).containsEntry("scope", "docs.read").containsEntry("code_challenge_method", "S256");
            String callback = redirect.get() + "?code=valid&state=";
            assertThat(browser.send(HttpRequest.newBuilder(URI.create(callback + "wrong")).build(), BodyHandlers.ofString()).statusCode()).isEqualTo(400);
            assertThat(credential.get()).isNull();
            assertThat(browser.send(HttpRequest.newBuilder(URI.create(callback + authorization.get("state"))).build(), BodyHandlers.ofString()).statusCode()).isEqualTo(200);
            assertThat(Base64.getUrlEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.get().getBytes(UTF_8))))
                    .isEqualTo(authorization.get("code_challenge"));
            assertThat(oauth.accessToken(resource, credential.get(), credential::set)).isEqualTo("second");
            assertThat(credential.get()).contains("next-refresh");
            assertThat(oauth.accessToken(resource, credential.get(), _ -> { throw new AssertionError("Unexpected refresh"); })).isEqualTo("second");
            assertThatThrownBy(() -> oauth.accessToken(issuer.resolve("/other"), credential.get(), credential::set)).isInstanceOf(McpAuthenticationException.class);

            int port;
            try (var socket = new ServerSocket(0, 0, InetAddress.getLoopbackAddress())) {
                port = socket.getLocalPort();
            }
            try (var fixed = oauth.start(resource, Optional.of("registered-client"), Optional.of(port), _ -> {})) {
                assertThat(query(fixed.authorizationUrl().getRawQuery())).containsEntry("redirect_uri", "http://127.0.0.1:" + port + "/oauth/callback");
                assertThatThrownBy(() -> oauth.start(resource, Optional.of("registered-client"), Optional.of(port), _ -> {})).hasMessageContaining("Port " + port + " is in use");
            }
        }
        finally {
            server.stop(0);
        }
    }

    @Test
    void anUnavailableTokenServiceKeepsTheSignIn()
            throws Exception
    {
        var status = new AtomicInteger(503);
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/token", exchange -> reply(exchange, status.get(), "{}"));
        server.start();
        URI issuer = URI.create("http://127.0.0.1:" + server.getAddress().getPort());
        URI resource = issuer.resolve("/mcp");
        String credential = credential(issuer, "refresh", 1);
        var oauth = new McpOAuth(JSON);
        try {
            assertThatThrownBy(() -> oauth.accessToken(resource, credential, _ -> {})).isInstanceOf(McpUnavailableException.class);
            status.set(400);
            assertThatThrownBy(() -> oauth.accessToken(resource, credential, _ -> {})).isInstanceOf(McpAuthenticationException.class);
        }
        finally {
            server.stop(0);
        }
        assertThatThrownBy(() -> oauth.accessToken(resource, credential, _ -> {})).isInstanceOf(McpUnavailableException.class);
    }

    @Test
    void aRejectedTokenWithoutAnExpiryIsRefreshedAfterExpiring()
            throws Exception
    {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/token", exchange -> reply(exchange, 200, "{\"access_token\":\"fresh\",\"token_type\":\"Bearer\"}"));
        server.start();
        URI issuer = URI.create("http://127.0.0.1:" + server.getAddress().getPort());
        var oauth = new McpOAuth(JSON);
        try {
            String credential = credential(issuer, "refresh", 0);
            assertThat(oauth.accessToken(issuer.resolve("/mcp"), credential, _ -> { throw new AssertionError("Unexpected refresh"); })).isEqualTo("saved");
            var rotated = new AtomicReference<String>();
            assertThat(oauth.accessToken(issuer.resolve("/mcp"), oauth.expire(credential).orElseThrow(), rotated::set)).isEqualTo("fresh");
            assertThat(rotated.get()).contains("\"refreshToken\":\"refresh\"");
            assertThat(oauth.expire(credential(issuer, "", 0))).isEmpty();
        }
        finally {
            server.stop(0);
        }
    }

    private static String credential(URI issuer, String refreshToken, long expires)
            throws Exception
    {
        return JSON.writeValueAsString(ImmutableMap.<String, Object>of("server", issuer.resolve("/mcp"), "resource", issuer.resolve("/mcp"), "tokenEndpoint", issuer.resolve("/token"),
                "clientId", "client", "accessToken", "saved", "refreshToken", refreshToken, "expires", expires));
    }

    private static Map<String, String> query(String raw)
    {
        return Arrays.stream(raw.split("&")).map(entry -> entry.split("=", 2)).collect(toMap(pair -> pair[0], pair -> URLDecoder.decode(pair[1], UTF_8)));
    }

    private static void reply(HttpExchange exchange, int status, String json)
            throws IOException
    {
        try (exchange) {
            var bytes = json.getBytes(UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
        }
    }
}
