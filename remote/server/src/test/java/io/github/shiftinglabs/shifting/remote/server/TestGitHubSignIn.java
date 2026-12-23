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
package io.github.shiftinglabs.shifting.remote.server;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.github.shiftinglabs.shifting.remote.protocol.GitHubUser;
import io.github.shiftinglabs.shifting.remote.server.SignInProvider.SignedIn;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;

import static com.google.common.collect.ImmutableMap.toImmutableMap;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

/** Signing in against a web server that answers as GitHub's documentation says GitHub does. */
class TestGitHubSignIn
{
    private static final String TOKEN = "{\"access_token\":\"gho_test\",\"scope\":\"user:email\",\"token_type\":\"bearer\"}";
    private static final String EMAILS = """
            [{"email":"old@example.com","primary":false,"verified":true,"visibility":null},
            {"email":"jane@example.com","primary":true,"verified":true,"visibility":"private"}]""";

    private final List<Map<String, String>> forms = new CopyOnWriteArrayList<>();
    private final List<String> tokens = new CopyOnWriteArrayList<>();
    private HttpServer server;
    private String token = TOKEN;
    private int emailsStatus = 200;
    private String emails = EMAILS;
    private String user = "{\"login\":\"jane-example\",\"id\":1002,\"type\":\"User\"}";
    private int userStatus = 200;
    private boolean namesPeople;

    @BeforeEach
    void start()
            throws IOException
    {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/login/oauth/access_token", exchange -> {
            assertThat(exchange.getRequestHeaders().getFirst("Accept")).isEqualTo("application/json");
            forms.add(Arrays.stream(new String(exchange.getRequestBody().readAllBytes(), UTF_8).split("&"))
                    .map(field -> field.split("=", 2))
                    .collect(toImmutableMap(field -> field[0], field -> URLDecoder.decode(field[1], UTF_8))));
            answer(exchange, 200, token);
        });
        server.createContext("/user/emails", exchange -> {
            // GitHub turns away a request that doesn't say what sent it.
            assertThat(exchange.getRequestHeaders().getFirst("User-Agent")).isNotBlank();
            tokens.add(exchange.getRequestHeaders().getFirst("Authorization"));
            answer(exchange, emailsStatus, emails);
        });
        server.createContext("/user", exchange -> {
            tokens.add(exchange.getRequestHeaders().getFirst("Authorization"));
            answer(exchange, userStatus, user);
        });
        server.start();
    }

    @AfterEach
    void stop()
    {
        server.stop(0);
    }

    @Test
    void takesThePrimaryEmailGitHubVerified()
    {
        assertThat(signIn()).hasValue(new SignedIn("github:1002", "jane@example.com", Optional.empty()));
        assertThat(forms).containsExactly(ImmutableMap.of(
                "code", "a code",
                "client_id", "client",
                "client_secret", "a secret",
                "redirect_uri", "https://test.example/sign-in/github",
                "grant_type", "authorization_code",
                "code_verifier", "verifier"));
        assertThat(tokens).containsExactly("Bearer gho_test", "Bearer gho_test");
    }

    @Test
    void takesNobodyWithoutTheirNumber()
    {
        // Everyone without one would be the same person here.
        for (String unnumbered : ImmutableList.of("{\"login\":\"jane-example\"}", "{\"login\":\"jane-example\",\"id\":null}", "{\"login\":\"jane-example\",\"id\":0}")) {
            user = unnumbered;
            assertThat(signIn()).isEmpty();
        }
        userStatus = 503;
        assertThat(signIn()).isEmpty();
    }

    @Test
    void namesThePersonWherePeopleChat()
    {
        namesPeople = true;
        assertThat(signIn()).hasValue(new SignedIn("github:1002", "jane@example.com", Optional.of(new GitHubUser(1002, "jane-example"))));

        // A name chat can't show, as a company's own GitHub gives, keeps nobody out.
        user = "{\"login\":\"jane_example\",\"id\":1002}";
        assertThat(signIn()).hasValue(new SignedIn("github:1002", "jane@example.com", Optional.empty()));
    }

    @Test
    void saysWhoSomeoneIsWithoutTheirEmail()
    {
        emailsStatus = 403;
        assertThat(user()).hasValue(new GitHubUser(1002, "jane-example"));
        assertThat(tokens).containsExactly("Bearer gho_test");
        user = "{\"login\":\"jane_example\",\"id\":1002}";
        assertThat(user()).isEmpty();
        user = "{\"login\":\"jane-example\",\"id\":0}";
        assertThat(user()).isEmpty();
        token = "{\"error\":\"bad_verification_code\"}";
        assertThat(user()).isEmpty();
    }

    @Test
    void takesNoOtherEmail()
    {
        // Anyone can add an address that isn't theirs; only its owner can verify it.
        emails = """
                [{"email":"old@example.com","primary":false,"verified":true,"visibility":null},
                {"email":"jane@example.com","primary":true,"verified":false,"visibility":"public"}]""";
        assertThat(signIn()).isEmpty();
        emails = "[]";
        assertThat(signIn()).isEmpty();
        emails = EMAILS.replace("jane@example.com", "not an email");
        assertThat(signIn()).isEmpty();
    }

    @Test
    void takesNothingWhenGitHubTurnsItDown()
    {
        // GitHub says so in an answer that looks fine.
        token = "{\"error\":\"bad_verification_code\",\"error_description\":\"The code passed is incorrect or expired.\",\"error_uri\":\"https://docs.github.com\"}";
        assertThat(signIn()).isEmpty();
        token = "<html>Unicorn!</html>";
        assertThat(signIn()).isEmpty();
        token = "{}";
        assertThat(signIn()).isEmpty();
        assertThat(tokens).isEmpty();

        token = TOKEN;
        emailsStatus = 403;
        assertThat(signIn()).isEmpty();
        server.stop(0);
        assertThat(signIn()).isEmpty();
    }

    private Optional<SignedIn> signIn()
    {
        return gitHub().signedIn("a code", "verifier", "https://test.example/sign-in/github");
    }

    private Optional<GitHubUser> user()
    {
        return gitHub().user("a code", "verifier", "https://test.example/sign-in/github");
    }

    private GitHubSignIn gitHub()
    {
        URI address = URI.create("http://127.0.0.1:" + server.getAddress().getPort());
        return new GitHubSignIn("client", "a secret", address, address, namesPeople);
    }

    private static void answer(HttpExchange exchange, int status, String body)
            throws IOException
    {
        byte[] bytes = body.getBytes(UTF_8);
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }
}
