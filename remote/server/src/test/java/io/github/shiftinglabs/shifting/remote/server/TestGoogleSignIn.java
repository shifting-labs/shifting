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

import io.github.shiftinglabs.shifting.remote.server.GoogleSignIn.IdToken;
import io.github.shiftinglabs.shifting.remote.server.SignInProvider.SignedIn;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.Base64;
import java.util.Optional;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TestGoogleSignIn
{
    private static final String CLIENT = "client.apps.googleusercontent.com";
    private static final long NOW = 2_000_000_000;

    @Test
    void readsTheClaimsOfAnIdToken()
            throws Exception
    {
        String claims = """
                {"iss":"https://accounts.google.com","azp":"%1$s","aud":"%1$s","sub":"1077","email":"jane@example.com","email_verified":true,
                "at_hash":"x","iat":1999999000,"exp":2000003600}""".formatted(CLIENT);
        assertThat(GoogleSignIn.idToken(token(claims)).signedIn(CLIENT, NOW)).hasValue(new SignedIn("google:1077", "jane@example.com", Optional.empty()));
        // Everyone without a number would be the same person here.
        assertThatThrownBy(() -> GoogleSignIn.idToken(token(claims.replace("\"sub\":\"1077\",", "")))).isInstanceOf(IOException.class);
        assertThatThrownBy(() -> GoogleSignIn.idToken(token(claims.replace("1077", "")))).isInstanceOf(IOException.class);
        assertThatThrownBy(() -> GoogleSignIn.idToken("one.two")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void onlyGooglesUnexpiredTokenForThisServerWithAVerifiedEmail()
    {
        assertThat(token("accounts.google.com", CLIENT, NOW + 1, "jane@example.com", true).signedIn(CLIENT, NOW)).isPresent();
        assertThat(token("https://evil.example", CLIENT, NOW + 1, "jane@example.com", true).signedIn(CLIENT, NOW)).isEmpty();
        assertThat(token("accounts.google.com", "other.apps.googleusercontent.com", NOW + 1, "jane@example.com", true).signedIn(CLIENT, NOW)).isEmpty();
        assertThat(token("accounts.google.com", CLIENT, NOW, "jane@example.com", true).signedIn(CLIENT, NOW)).isEmpty();
        assertThat(token("accounts.google.com", CLIENT, NOW + 1, "jane@example.com", false).signedIn(CLIENT, NOW)).isEmpty();
        assertThat(new IdToken("accounts.google.com", CLIENT, "1077", NOW + 1, Optional.empty(), true).signedIn(CLIENT, NOW)).isEmpty();
    }

    private static IdToken token(String issuer, String audience, long expiresAt, String email, boolean verified)
    {
        return new IdToken(issuer, audience, "1077", expiresAt, Optional.of(email), verified);
    }

    private static String token(String claims)
    {
        return "eyJhbGciOiJSUzI1NiJ9." + Base64.getUrlEncoder().withoutPadding().encodeToString(claims.getBytes(UTF_8)) + ".c2lnbmF0dXJl";
    }
}
