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
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame;
import io.github.shiftinglabs.shifting.support.JsonContracts;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.util.UriComponentsBuilder;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Duration;
import java.util.Base64;
import java.util.Map;
import java.util.Optional;

import static com.google.common.base.Preconditions.checkArgument;
import static java.nio.charset.StandardCharsets.UTF_8;
import static java.util.Objects.requireNonNull;
import static java.util.stream.Collectors.joining;

/**
 * Google's half of signing in: the page where a person picks their Google account, and the verified email of the account Google
 * hands back a code for. The ID token comes straight from Google's token endpoint over HTTPS, in exchange for this server's client
 * secret, so its signature isn't checked again, as OpenID Connect allows; its issuer, audience, expiry and email are.
 */
@Component
public class GoogleSignIn
{
    private static final URI PAGE = URI.create("https://accounts.google.com/o/oauth2/v2/auth");
    private static final URI TOKEN = URI.create("https://oauth2.googleapis.com/token");
    private static final Duration WAIT = Duration.ofSeconds(10);
    private static final ObjectMapper MAPPER = JsonContracts.mapper();
    private static final Logger log = LoggerFactory.getLogger(GoogleSignIn.class);

    private final RemoteServerProperties properties;
    private final Clock clock;
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(WAIT).build();

    public GoogleSignIn(RemoteServerProperties properties, Clock clock)
    {
        this.properties = requireNonNull(properties, "properties is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    /** Where the browser picks a Google account: this sign-in's state, its PKCE challenge, and where Google sends the answer. */
    public URI page(String state, String challenge, String returnAddress)
    {
        return UriComponentsBuilder.fromUri(PAGE)
                .queryParam("client_id", properties.googleClientId())
                .queryParam("redirect_uri", returnAddress)
                .queryParam("response_type", "code")
                .queryParam("scope", "openid email")
                .queryParam("state", state)
                .queryParam("code_challenge", challenge)
                .queryParam("code_challenge_method", "S256")
                .queryParam("prompt", "select_account")
                .encode()
                .build()
                .toUri();
    }

    /** The verified email of the account Google's code is for; empty when Google turns the code down or vouches for no email. */
    public Optional<String> email(String code, String verifier, String returnAddress)
    {
        Map<String, String> fields = ImmutableMap.of(
                "code", code,
                "client_id", properties.googleClientId(),
                "client_secret", properties.googleClientSecret(),
                "redirect_uri", returnAddress,
                "grant_type", "authorization_code",
                "code_verifier", verifier);
        String form = fields.entrySet().stream().map(field -> field.getKey() + "=" + URLEncoder.encode(field.getValue(), UTF_8)).collect(joining("&"));
        HttpRequest request = HttpRequest.newBuilder(TOKEN)
                .timeout(WAIT)
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form))
                .build();
        try {
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                log.warn("Google turned down a sign-in's code: {}", response.statusCode());
                return Optional.empty();
            }
            return idToken(MAPPER.readValue(response.body(), Tokens.class).idToken()).verifiedEmail(properties.googleClientId(), clock.instant().getEpochSecond());
        }
        catch (IOException | IllegalArgumentException failed) {
            log.warn("A Google sign-in failed: {}", failed.toString());
            return Optional.empty();
        }
        catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        }
    }

    /** What an ID token says, read from its middle part. */
    static IdToken idToken(String token)
            throws IOException
    {
        String[] parts = token.split("\\.");
        checkArgument(parts.length == 3, "An ID token has three parts");
        return MAPPER.readValue(Base64.getUrlDecoder().decode(parts[1]), IdToken.class);
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Tokens(@JsonProperty("id_token") String idToken)
    {
        Tokens
        {
            requireNonNull(idToken, "idToken is null");
        }
    }

    /** The claims a sign-in needs, of the many Google puts in an ID token. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record IdToken(String iss, String aud, long exp, Optional<String> email, @JsonProperty("email_verified") boolean emailVerified)
    {
        IdToken
        {
            requireNonNull(email, "email is null");
        }

        /** The email, when Google issued this token for this server, it hasn't expired, and Google verified the email. */
        Optional<String> verifiedEmail(String clientId, long now)
        {
            boolean fromGoogle = "https://accounts.google.com".equals(iss) || "accounts.google.com".equals(iss);
            return email.filter(address -> fromGoogle && clientId.equals(aud) && exp > now && emailVerified && ServerFrame.isEmail(address));
        }
    }
}
