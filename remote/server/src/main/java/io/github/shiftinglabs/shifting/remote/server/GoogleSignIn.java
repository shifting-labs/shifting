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
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.time.Clock;
import java.util.Base64;
import java.util.Optional;

import static com.google.common.base.Preconditions.checkArgument;
import static java.util.Objects.requireNonNull;

/**
 * Signing in with Google: who the ID token it gives for a code is for. The token comes straight from Google's token endpoint over
 * HTTPS, in exchange for this server's client secret, so its signature isn't checked again, as OpenID Connect allows; its issuer,
 * audience, expiry and email are.
 */
@Component
public class GoogleSignIn
        extends SignInProvider
{
    private final Clock clock;

    public GoogleSignIn(RemoteServerProperties properties, Clock clock)
    {
        super("Google", "Try again, or choose another Google account.", properties.googleClientId(), properties.googleClientSecret(),
                URI.create("https://accounts.google.com/o/oauth2/v2/auth"), URI.create("https://oauth2.googleapis.com/token"), "openid email");
        this.clock = requireNonNull(clock, "clock is null");
    }

    @Override
    Optional<SignedIn> signedIn(Tokens given)
            throws IOException
    {
        return given.idToken().isEmpty() ? Optional.empty() : idToken(given.idToken().get()).signedIn(clientId, clock.instant().getEpochSecond());
    }

    /** What an ID token says, read from its middle part. */
    static IdToken idToken(String token)
            throws IOException
    {
        String[] parts = token.split("\\.");
        checkArgument(parts.length == 3, "An ID token has three parts");
        return MAPPER.readValue(Base64.getUrlDecoder().decode(parts[1]), IdToken.class);
    }

    /** The claims a sign-in needs, of the many Google puts in an ID token. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record IdToken(String iss, String aud, String sub, long exp, Optional<String> email, @JsonProperty("email_verified") boolean emailVerified)
    {
        IdToken
        {
            checkArgument(!requireNonNull(sub, "sub is null").isBlank(), "An ID token says whose it is");
            requireNonNull(email, "email is null");
        }

        /** Whose it is, when Google issued this token for this server, it hasn't expired, and Google verified the email. */
        Optional<SignedIn> signedIn(String clientId, long now)
        {
            boolean fromGoogle = "https://accounts.google.com".equals(iss) || "accounts.google.com".equals(iss);
            return email.filter(address -> fromGoogle && clientId.equals(aud) && exp > now && emailVerified)
                    .map(address -> new SignedIn("google:" + sub, address, Optional.empty()));
        }
    }
}
