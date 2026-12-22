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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Arrays;
import java.util.Optional;

import static java.util.Objects.requireNonNull;

/**
 * Signing in with GitHub: the account's primary email, once GitHub verified it, asked of GitHub's API with a token that reads email
 * addresses and nothing more. It proves the email only: who the person is on GitHub isn't kept, so it gives them no chat.
 */
@Component
public class GitHubSignIn
        extends SignInProvider
{
    private static final Logger log = LoggerFactory.getLogger(GitHubSignIn.class);

    private final URI emails;

    @Autowired
    public GitHubSignIn(RemoteServerProperties properties)
    {
        this(properties.githubClientId(), properties.githubClientSecret(), URI.create("https://github.com"), URI.create("https://api.github.com"));
    }

    GitHubSignIn(String clientId, String clientSecret, URI site, URI api)
    {
        super("GitHub", "Check that your primary email is verified on GitHub, then try again.", clientId, clientSecret,
                site.resolve("/login/oauth/authorize"), site.resolve("/login/oauth/access_token"), "user:email");
        emails = api.resolve("/user/emails?per_page=100");
    }

    @Override
    Optional<String> verifiedEmail(Tokens given)
            throws IOException, InterruptedException
    {
        if (given.accessToken().isEmpty()) {
            return Optional.empty();
        }
        HttpRequest request = HttpRequest.newBuilder(emails)
                .timeout(WAIT)
                .header("Accept", "application/vnd.github+json")
                .header("Authorization", "Bearer " + given.accessToken().get())
                .header("X-GitHub-Api-Version", "2026-03-10")
                .build();
        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200) {
            log.warn("GitHub didn't tell a sign-in's email: {}", response.statusCode());
            return Optional.empty();
        }
        return Arrays.stream(MAPPER.readValue(response.body(), Email[].class))
                .filter(email -> email.primary() && email.verified())
                .map(Email::email)
                .findFirst();
    }

    /** One of an account's email addresses, by the fields a sign-in needs. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record Email(String email, boolean primary, boolean verified)
    {
        Email
        {
            requireNonNull(email, "email is null");
        }
    }
}
