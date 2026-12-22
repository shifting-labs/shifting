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
import io.github.shiftinglabs.shifting.remote.protocol.GitHubUser;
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
 * addresses and nothing more. Where people chat, by their GitHub names, it asks whose account it is too.
 */
@Component
public class GitHubSignIn
        extends SignInProvider
{
    private static final Logger log = LoggerFactory.getLogger(GitHubSignIn.class);

    private final URI emails;
    private final URI user;
    private final boolean namesPeople;

    @Autowired
    public GitHubSignIn(RemoteServerProperties properties)
    {
        this(properties.githubClientId(), properties.githubClientSecret(), URI.create("https://github.com"), URI.create("https://api.github.com"),
                !properties.anyoneMaySignUp());
    }

    GitHubSignIn(String clientId, String clientSecret, URI site, URI api, boolean namesPeople)
    {
        super("GitHub", "Check that your primary email is verified on GitHub, then try again.", clientId, clientSecret,
                site.resolve("/login/oauth/authorize"), site.resolve("/login/oauth/access_token"), "user:email");
        emails = api.resolve("/user/emails?per_page=100");
        user = api.resolve("/user");
        this.namesPeople = namesPeople;
    }

    @Override
    Optional<SignedIn> signedIn(Tokens given)
            throws IOException, InterruptedException
    {
        if (given.accessToken().isEmpty()) {
            return Optional.empty();
        }
        Optional<String> email = ask(emails, given.accessToken().get(), Email[].class).stream()
                .flatMap(Arrays::stream)
                .filter(found -> found.primary() && found.verified())
                .map(Email::email)
                .findFirst();
        if (email.isEmpty() || !namesPeople) {
            return email.map(address -> new SignedIn(address, Optional.empty()));
        }
        Optional<User> whose = ask(user, given.accessToken().get(), User.class);
        // Without the name they'd be in and couldn't chat, which only an admin could mend; signing in again may bring it.
        return whose.map(found -> new SignedIn(email.get(), GitHubUser.isLogin(found.login()) ? Optional.of(new GitHubUser(found.id(), found.login())) : Optional.empty()));
    }

    private <T> Optional<T> ask(URI address, String token, Class<T> type)
            throws IOException, InterruptedException
    {
        HttpRequest request = HttpRequest.newBuilder(address)
                .timeout(WAIT)
                .header("Accept", "application/vnd.github+json")
                .header("Authorization", "Bearer " + token)
                .header("X-GitHub-Api-Version", "2026-03-10")
                .build();
        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200) {
            log.warn("GitHub didn't answer a sign-in at {}: {}", address.getPath(), response.statusCode());
            return Optional.empty();
        }
        return Optional.of(MAPPER.readValue(response.body(), type));
    }

    /** Whose account it is, by the fields a sign-in needs. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record User(long id, String login)
    {
        User
        {
            requireNonNull(login, "login is null");
        }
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
