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

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.shifting.remote.protocol.GitHubUser;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame;
import io.github.shiftinglabs.shifting.support.JsonContracts;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.util.UriComponentsBuilder;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;

import static java.nio.charset.StandardCharsets.UTF_8;
import static java.util.Objects.requireNonNull;
import static java.util.stream.Collectors.joining;

/**
 * Who a person signs in with: the page where they pick their account there, and who the account the provider hands back a code for
 * belongs to. Both providers do it by OAuth's authorization code with PKCE; each vouches for the email in its own way. Nothing a
 * provider gives is kept besides {@link SignedIn}.
 */
abstract class SignInProvider
{
    static final Duration WAIT = Duration.ofSeconds(10);
    static final ObjectMapper MAPPER = JsonContracts.mapper();
    private static final Logger log = LoggerFactory.getLogger(SignInProvider.class);

    final HttpClient client = HttpClient.newBuilder().connectTimeout(WAIT).build();
    final String clientId;
    private final String name;
    private final String advice;
    private final String clientSecret;
    private final URI page;
    private final URI tokens;
    private final String scope;

    SignInProvider(String name, String advice, String clientId, String clientSecret, URI page, URI tokens, String scope)
    {
        this.name = requireNonNull(name, "name is null");
        this.advice = requireNonNull(advice, "advice is null");
        this.clientId = requireNonNull(clientId, "clientId is null");
        this.clientSecret = requireNonNull(clientSecret, "clientSecret is null");
        this.page = requireNonNull(page, "page is null");
        this.tokens = requireNonNull(tokens, "tokens is null");
        this.scope = requireNonNull(scope, "scope is null");
    }

    /** Its name, as people know it. */
    public String name()
    {
        return name;
    }

    /** What a person can do when it vouches for no email of theirs. */
    public String advice()
    {
        return advice;
    }

    /** This server is registered with it, so people may sign in with it here. */
    public boolean isSetUp()
    {
        return !clientId.isBlank();
    }

    /** Where the browser picks an account to sign in with: this sign-in's state, its PKCE challenge, and where the provider sends the answer. */
    public URI page(String state, String challenge, String returnAddress)
    {
        return page(state, challenge, returnAddress, scope);
    }

    URI page(String state, String challenge, String returnAddress, String scope)
    {
        return UriComponentsBuilder.fromUri(page)
                .queryParam("client_id", clientId)
                .queryParam("redirect_uri", returnAddress)
                .queryParam("response_type", "code")
                .queryParam("scope", scope)
                .queryParam("state", state)
                .queryParam("code_challenge", challenge)
                .queryParam("code_challenge_method", "S256")
                .queryParam("prompt", "select_account")
                .encode()
                .build()
                .toUri();
    }

    /** Whose account a code is for; empty when the provider turns the code down or vouches for no email. */
    public Optional<SignedIn> signedIn(String code, String verifier, String returnAddress)
    {
        return given(code, verifier, returnAddress, this::signedIn).filter(person -> ServerFrame.isEmail(person.email()));
    }

    /** What the provider's tokens for a code lead to; empty when it turns the code down. */
    <T> Optional<T> given(String code, String verifier, String returnAddress, Answer<T> answer)
    {
        Map<String, String> fields = ImmutableMap.of(
                "code", code,
                "client_id", clientId,
                "client_secret", clientSecret,
                "redirect_uri", returnAddress,
                "grant_type", "authorization_code",
                "code_verifier", verifier);
        String form = fields.entrySet().stream().map(field -> field.getKey() + "=" + URLEncoder.encode(field.getValue(), UTF_8)).collect(joining("&"));
        HttpRequest request = HttpRequest.newBuilder(tokens)
                .timeout(WAIT)
                .header("Accept", "application/json")
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form))
                .build();
        try {
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
            Tokens given = MAPPER.readValue(response.body(), Tokens.class);
            if (response.statusCode() != 200 || given.error().isPresent()) {
                log.warn("{} turned down a sign-in's code: {} {}", name, response.statusCode(), given.error().orElse(""));
                return Optional.empty();
            }
            return answer.of(given);
        }
        catch (IOException | IllegalArgumentException failed) {
            log.warn("Signing in with {} failed: {}", name, failed.toString());
            return Optional.empty();
        }
        catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        }
    }

    /** Whom the provider vouches for, by what it gave for the code; empty when it vouches for no email. */
    abstract Optional<SignedIn> signedIn(Tokens given)
            throws IOException, InterruptedException;

    interface Answer<T>
    {
        Optional<T> of(Tokens given)
                throws IOException, InterruptedException;
    }

    /**
     * Someone who signed in: their account at the provider, by the number it keeps for good, as in {@code github:1002}, an email the
     * provider verified, which may be another one next time, and who they are on GitHub when that's where they did.
     */
    public record SignedIn(String id, String email, Optional<GitHubUser> github)
    {
        public SignedIn
        {
            requireNonNull(id, "id is null");
            requireNonNull(email, "email is null");
            requireNonNull(github, "github is null");
        }
    }

    /** What a provider gives for a code, or why it gives nothing, which GitHub says in an answer that looks fine. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record Tokens(@JsonProperty("id_token") Optional<String> idToken, @JsonProperty("access_token") Optional<String> accessToken, Optional<String> error)
    {
        Tokens
        {
            requireNonNull(idToken, "idToken is null");
            requireNonNull(accessToken, "accessToken is null");
            requireNonNull(error, "error is null");
        }
    }
}
