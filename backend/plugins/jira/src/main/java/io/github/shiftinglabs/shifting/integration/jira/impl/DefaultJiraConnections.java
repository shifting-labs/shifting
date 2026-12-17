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
package io.github.shiftinglabs.shifting.integration.jira.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.shifting.core.store.JiraConnectionStore;
import io.github.shiftinglabs.shifting.integration.jira.JiraConnections;
import io.github.shiftinglabs.shifting.integration.jira.JiraDtos;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static io.github.shiftinglabs.shifting.integration.jira.JiraIdentifiers.segment;
import static java.util.Objects.requireNonNull;

public class DefaultJiraConnections
        implements JiraConnections
{
    private static final String TOKEN_EXPIRED = "Jira authorization expired or was revoked. Replace the API token in Jira settings.";
    private final JiraConnectionStore store;
    private final JiraCache json;
    private final JiraHttpClient http;
    private final Optional<URI> authOrigin;
    private final Clock clock;
    // Guarded by this; credentials stay in memory and are scoped to the authorized site.
    private final Map<TokenKey, AccessToken> accessTokens = new HashMap<>();
    // Guarded by this; bumped by every change to a saved connection.
    // ponytail: one count for all connections, so another account's change leaves a concurrent failure for the next request to record; count per connection if that lag matters.
    private long changes;

    public DefaultJiraConnections(JiraConnectionStore store, JiraCache json, JiraHttpClient http, String authUrl)
    {
        this(store, json, http, authUrl, Clock.systemUTC());
    }

    DefaultJiraConnections(JiraConnectionStore store, JiraCache json, JiraHttpClient http, String authUrl, Clock clock)
    {
        this.store = requireNonNull(store, "store is null");
        this.json = requireNonNull(json, "json is null");
        this.http = requireNonNull(http, "http is null");
        this.authOrigin = Optional.of(requireNonNull(authUrl, "authUrl is null").strip()).filter(value -> !value.isEmpty()).map(DefaultJiraConnections::broker);
        this.clock = requireNonNull(clock, "clock is null");
    }

    @Override
    public boolean configured()
    {
        return authOrigin.isPresent();
    }

    @Override
    public List<JiraDtos.Connection> list()
    {
        List<JiraDtos.Connection> connections = snapshots();
        return connections.stream().map(connection -> duplicates(connection, connections)).collect(toImmutableList());
    }

    @Override
    public JiraDtos.Connection get(String id)
    {
        return duplicates(view(stored(id)), snapshots());
    }

    @Override
    public synchronized JiraDtos.Connection connect()
    {
        URI base = authOrigin.orElseThrow(() -> new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Jira sign-in is not configured for this installation."));
        PairingRow result = JiraMapping.row(http.request(base.resolve("/v1/connections"), "POST", Optional.empty(), Optional.of(ImmutableMap.of())), PairingRow.class);
        String id = segment(result.id().orElse(""));
        checkArgument(store.find(id).isEmpty(), "Jira sign-in returned an existing connection id");
        String secret = result.pairingToken().orElse("");
        checkArgument(secret.length() >= 32 && secret.length() <= 1024, "Invalid Jira pairing response");
        JiraDtos.Connection pending = pending(id, base, result, Optional.empty(), ImmutableList.of());
        store.save(new JiraConnectionStore.Connection(id, base.toString(), secret, json.encode(pending)));
        return pending;
    }

    @Override
    public synchronized JiraDtos.Connection connectToken(String site, String email, String token)
    {
        String origin = siteUrl(site);
        String authenticationEmail = tokenEmail(email);
        validateToken(token);
        String cloudId = JiraMapping.row(http.request(URI.create(origin + "/_edge/tenant_info"), "GET", Optional.empty(), Optional.empty()), TenantRow.class).cloudId().orElse("");
        checkArgument(cloudId.matches("[a-fA-F0-9]{8}-(?:[a-fA-F0-9]{4}-){3}[a-fA-F0-9]{12}"), "Jira returned an invalid site identity");
        JiraDtos.Site target = new JiraDtos.Site(cloudId.toLowerCase(Locale.ROOT), URI.create(origin).getHost(), origin);
        String id = UUID.randomUUID().toString();
        JiraDtos.Connection connected = verifyToken(id, target, authenticationEmail, token, Optional.empty());
        store.save(new JiraConnectionStore.Connection(id, origin, token, json.encode(connected)));
        return duplicates(connected, snapshots());
    }

    @Override
    public synchronized JiraDtos.Connection replaceToken(String id, String site, String email, String token)
    {
        JiraConnectionStore.Connection saved = stored(id);
        JiraDtos.Connection previous = view(saved);
        JiraDtos.Site target = tokenSite(previous);
        if (!target.url().equals(siteUrl(site))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Use the original Jira site, or add a separate account.");
        }
        JiraDtos.Connection connected = verifyToken(id, target, tokenEmail(email), token, previous.account());
        store.save(new JiraConnectionStore.Connection(id, saved.authUrl(), token, json.encode(connected)));
        changes++;
        return duplicates(connected, snapshots());
    }

    private JiraDtos.Connection verifyToken(String id, JiraDtos.Site site, String email, String token, Optional<JiraDtos.Account> expected)
    {
        validateToken(token);
        UserRow user = JiraMapping.row(http.basicRequest(apiUri(site.id(), "/rest/api/3/myself"), "GET", email, token, Optional.empty()), UserRow.class);
        if (!user.active().orElse(false) || !user.accountType().orElse("").equals("atlassian")) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Use an API token belonging to your active Atlassian account.");
        }
        JiraDtos.Account account = account(user.accountId(), user.displayName(), user.emailAddress());
        if (expected.isPresent() && !expected.orElseThrow().accountId().equals(account.accountId())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Use an API token for the original Jira account, or add a separate account.");
        }
        return new JiraDtos.Connection(id, "connected", ImmutableList.of(site), Optional.empty(), Optional.empty(), Optional.empty(), Optional.of(account), Optional.empty(),
                "api_token", Optional.of(email));
    }

    private static JiraDtos.Site tokenSite(JiraDtos.Connection connection)
    {
        if (!connection.authType().equals("api_token")) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Reconnect this account using browser sign-in.");
        }
        checkArgument(connection.sites().size() == 1 && connection.tokenEmail().isPresent() && connection.account().isPresent(), "Invalid Jira token connection");
        return connection.sites().getFirst();
    }

    private static String tokenEmail(String value)
    {
        checkArgument(value != null && value.length() <= 320, "Enter your Atlassian account email");
        String email = value.strip();
        checkArgument(email.matches("[^\\s:@]+@[^\\s:@]+") && email.chars().allMatch(character -> character > 32 && character < 127), "Enter your Atlassian account email");
        return email;
    }

    private static void validateToken(String token)
    {
        checkArgument(token != null && !token.isEmpty() && token.length() <= 16384 && token.chars().allMatch(character -> character > 32 && character < 127),
                "Enter a valid Jira API token");
    }

    @Override
    public synchronized JiraDtos.Connection reconnect(String id)
    {
        JiraConnectionStore.Connection saved = stored(id);
        JiraDtos.Connection previous = view(saved);
        if (previous.authType().equals("api_token")) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Replace the API token in Jira settings to reconnect this account.");
        }
        URI base = broker(saved.authUrl());
        // The broker may replace the grant even when its reconnect response never reaches us.
        accessTokens.keySet().removeIf(key -> key.connectionId().equals(id));
        changes++;
        PairingRow result;
        try {
            result = JiraMapping.row(http.request(base.resolve("/v1/connections/" + segment(id) + "/reconnect"), "POST", Optional.of(saved.credential()),
                    Optional.of(ImmutableMap.of())), PairingRow.class);
        }
        catch (ResponseStatusException failure) {
            if (failure.getStatusCode().value() == 401 || failure.getStatusCode().value() == 404
                    || failure.getStatusCode().value() == 409 && previous.account().isEmpty()) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "This connection cannot be restored. Remove it and add the Jira account again. Existing tasks will remain.");
            }
            throw failure;
        }
        checkArgument(id.equals(result.id().orElse("")), "Jira reconnect changed connection identity");
        return save(saved, pending(id, base, result, previous.account(), previous.sites()));
    }

    @Override
    public synchronized JiraDtos.Connection refresh(String id)
    {
        JiraConnectionStore.Connection saved = stored(id);
        JiraDtos.Connection previous = view(saved);
        if (previous.authType().equals("api_token")) {
            try {
                return save(saved, verifyToken(id, tokenSite(previous), previous.tokenEmail().orElseThrow(), saved.credential(), previous.account()));
            }
            catch (ResponseStatusException failure) {
                if (failure.getStatusCode().value() == 401) {
                    return save(saved, error(previous, TOKEN_EXPIRED));
                }
                if (failure.getStatusCode().value() == 409) {
                    return save(saved, error(previous, "The API token no longer identifies the original Jira account. Replace it in Jira settings."));
                }
                throw failure;
            }
        }
        StatusRow status;
        try {
            status = JiraMapping.row(http.request(broker(saved.authUrl()).resolve("/v1/connections/" + segment(id)), "GET", Optional.of(saved.credential()), Optional.empty()),
                    StatusRow.class);
        }
        catch (ResponseStatusException failure) {
            if (failure.getStatusCode().value() == 401 || failure.getStatusCode().value() == 404) {
                return save(saved, error(previous, "This Jira connection is no longer available. Remove it and add the account again. Existing tasks will remain."));
            }
            throw failure;
        }
        String state = status.state().orElse("");
        checkArgument(ImmutableList.of("pending", "connected", "error").contains(state), "Invalid Jira connection state");
        Optional<JiraDtos.Account> account = status.account().map(row -> account(row.accountId(), row.displayName(), row.email()));
        if (state.equals("connected") && (account.isEmpty() || previous.account().isPresent()
                && !previous.account().orElseThrow().accountId().equals(account.orElseThrow().accountId()))) {
            return save(saved, error(previous, "This sign-in did not match the original Jira account. Reconnect with that account, or add a separate account."));
        }
        List<JiraDtos.Site> sites = state.equals("connected") ? status.sites().stream()
                .map(site -> new JiraDtos.Site(segment(site.id().orElse("")), site.name().orElse(""), siteUrl(site.url().orElse(""))))
                .collect(toImmutableList()) : previous.sites();
        Optional<String> error = state.equals("error") ? Optional.of("Jira sign-in failed. Reconnect this account.") : status.error().filter(value -> !value.isBlank())
                .map(ignored -> "Sign-in did not change this account. Reconnect with the original account, or add another account.");
        return save(saved, new JiraDtos.Connection(id, state, sites, state.equals("pending") ? previous.authorizationUrl() : Optional.empty(),
                state.equals("pending") ? previous.pairingCode() : Optional.empty(), error, account.or(previous::account), Optional.empty(), "oauth", Optional.empty()));
    }

    @Override
    public synchronized void disconnect(String id)
    {
        JiraConnectionStore.Connection saved = stored(id);
        accessTokens.keySet().removeIf(key -> key.connectionId().equals(id));
        changes++;
        if (view(saved).authType().equals("api_token")) {
            store.delete(id);
            return;
        }
        try {
            http.request(broker(saved.authUrl()).resolve("/v1/connections/" + segment(id)), "DELETE", Optional.of(saved.credential()), Optional.empty());
        }
        catch (ResponseStatusException failure) {
            if (failure.getStatusCode().value() != 401 && failure.getStatusCode().value() != 404) {
                throw failure;
            }
        }
        store.delete(id);
    }

    public JiraDtos.Site site(String id, String cloudId)
    {
        JiraDtos.Connection connection = get(id);
        if (!connection.state().equals("connected")) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, connection.authType().equals("api_token") ? TOKEN_EXPIRED
                    : "Reconnect this Jira account before refreshing or editing tickets.");
        }
        return connection.sites().stream().filter(site -> site.id().equals(segment(cloudId))).findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN, "This Jira site is not connected."));
    }

    /** Requests run concurrently outside the monitor, so a failure is recorded only if no reconnect, token change or removal happened meanwhile. */
    public JsonNode request(String connectionId, String cloudId, String path, String method, Optional<Object> body)
    {
        return request(connectionId, cloudId, path, method, body, () -> {});
    }

    public JsonNode request(String connectionId, String cloudId, String path, String method, Optional<Object> body, Runnable beforeRequest)
    {
        return authorized(connectionId, cloudId, path, beforeRequest, (uri, email, token) -> email.isPresent()
                ? http.basicRequest(uri, method, email.orElseThrow(), token, body)
                : http.request(uri, method, Optional.of(token), body));
    }

    byte[] attachment(String connectionId, String cloudId, String attachmentId)
    {
        return authorized(connectionId, cloudId, "/rest/api/3/attachment/content/" + segment(attachmentId) + "?redirect=false", () -> {}, http::attachment);
    }

    private interface AuthorizedRequest<T>
    {
        T send(URI uri, Optional<String> email, String token);
    }

    private <T> T authorized(String connectionId, String cloudId, String path, Runnable beforeRequest, AuthorizedRequest<T> request)
    {
        requireNonNull(beforeRequest, "beforeRequest is null");
        URI uri;
        JiraConnectionStore.Connection saved;
        long seen;
        synchronized (this) {
            site(connectionId, cloudId);
            uri = apiUri(cloudId, path);
            saved = stored(connectionId);
            seen = changes;
        }
        JiraDtos.Connection connection = view(saved);
        boolean tokenAccepted = false;
        boolean requestStarted = false;
        try {
            if (connection.authType().equals("api_token")) {
                tokenSite(connection);
                tokenAccepted = true;
                beforeRequest.run();
                requestStarted = true;
                return request.send(uri, connection.tokenEmail(), saved.credential());
            }
            String accessToken = accessToken(saved, cloudId, seen);
            tokenAccepted = true;
            beforeRequest.run();
            requestStarted = true;
            return request.send(uri, Optional.empty(), accessToken);
        }
        catch (ResponseStatusException failure) {
            if (tokenAccepted && !requestStarted) {
                throw failure;
            }
            synchronized (this) {
                if (changes != seen) {
                    throw failure;
                }
                if (failure.getStatusCode().value() == 403) {
                    accessTokens.remove(new TokenKey(connectionId, cloudId));
                }
                if (failure.getStatusCode().value() == 401 || !tokenAccepted && failure.getStatusCode().value() == 404) {
                    save(saved, error(connection, connection.authType().equals("api_token") ? TOKEN_EXPIRED
                            : "Jira authorization expired or was revoked. Reconnect this account."));
                }
                else if (!tokenAccepted && failure.getStatusCode().value() == 403) {
                    try {
                        refresh(connectionId);
                    }
                    catch (ResponseStatusException ignored) {
                        // Keep the original site-authorization error if its status cannot be refreshed.
                    }
                }
            }
            throw failure;
        }
    }

    private synchronized String accessToken(JiraConnectionStore.Connection saved, String cloudId, long seen)
    {
        TokenKey key = new TokenKey(saved.id(), cloudId);
        AccessToken cached = accessTokens.get(key);
        if (changes == seen && cached != null && clock.instant().plusSeconds(30).isBefore(cached.expiresAt())) {
            return cached.value();
        }
        TokenRow token = JiraMapping.row(http.request(broker(saved.authUrl()).resolve("/v1/connections/" + segment(saved.id()) + "/token"),
                "POST", Optional.of(saved.credential()), Optional.of(ImmutableMap.of("cloudId", cloudId))), TokenRow.class);
        String value = token.accessToken().orElse("");
        checkArgument(!value.isBlank() && value.length() <= 16384, "Invalid Jira access token response");
        Instant expiresAt = Instant.parse(token.expiresAt().orElse(""));
        checkArgument(expiresAt.isAfter(clock.instant()), "Jira returned an expired access token");
        if (changes == seen) {
            accessTokens.put(key, new AccessToken(value, expiresAt));
        }
        return value;
    }

    private record TokenKey(String connectionId, String cloudId) {}

    private record AccessToken(String value, Instant expiresAt) {}

    private static URI apiUri(String cloudId, String path)
    {
        checkArgument(path != null && path.startsWith("/rest/") && !path.contains("..") && !path.contains("\\"), "Invalid Jira API path");
        URI uri = URI.create("https://api.atlassian.com/ex/jira/" + segment(cloudId) + path);
        checkArgument(uri.getFragment() == null && !uri.getPath().contains("..") && !uri.getPath().contains("\\"), "Invalid Jira API path");
        return uri;
    }

    private JiraDtos.Connection pending(String id, URI base, PairingRow result, Optional<JiraDtos.Account> account, List<JiraDtos.Site> sites)
    {
        String authorization = result.authorizationUrl().orElse("");
        URI target = URI.create(authorization);
        checkArgument(base.getScheme().equals(target.getScheme()) && base.getAuthority().equals(target.getAuthority()), "Unexpected Jira sign-in origin");
        String code = result.pairingCode().orElse("");
        checkArgument(code.matches("[A-Fa-f0-9]{8}"), "Invalid Jira pairing code");
        return new JiraDtos.Connection(id, "pending", sites, Optional.of(authorization), Optional.of(code), Optional.empty(), account, Optional.empty(), "oauth", Optional.empty());
    }

    private static JiraDtos.Connection error(JiraDtos.Connection previous, String message)
    {
        return new JiraDtos.Connection(previous.id(), "error", previous.sites(), Optional.empty(), Optional.empty(), Optional.of(message), previous.account(), Optional.empty(),
                previous.authType(), previous.tokenEmail());
    }

    private static JiraDtos.Account account(Optional<String> accountId, Optional<String> displayName, Optional<String> email)
    {
        String id = accountId.orElse("");
        String name = displayName.orElse("");
        checkArgument(!id.isBlank() && id.length() <= 256 && !name.isBlank() && name.length() <= 512, "Invalid Jira account identity");
        return new JiraDtos.Account(id, name, email.filter(value -> !value.isBlank()));
    }

    private List<JiraDtos.Connection> snapshots()
    {
        return store.ids().stream().map(id -> view(stored(id))).collect(toImmutableList());
    }

    private JiraDtos.Connection view(JiraConnectionStore.Connection stored)
    {
        return json.decode(stored.stateJson(), JiraDtos.Connection.class);
    }

    private JiraDtos.Connection save(JiraConnectionStore.Connection stored, JiraDtos.Connection view)
    {
        store.save(new JiraConnectionStore.Connection(stored.id(), stored.authUrl(), stored.credential(), json.encode(view)));
        accessTokens.keySet().removeIf(key -> key.connectionId().equals(stored.id()));
        changes++;
        return duplicates(view, snapshots());
    }

    private static JiraDtos.Connection duplicates(JiraDtos.Connection connection, List<JiraDtos.Connection> connections)
    {
        Optional<String> duplicate = connection.state().equals("connected") && connection.account().isPresent() ? connections.stream()
                .filter(other -> other.state().equals("connected") && other.id().compareTo(connection.id()) < 0)
                .filter(other -> other.account().map(JiraDtos.Account::accountId).equals(connection.account().map(JiraDtos.Account::accountId)))
                .filter(other -> other.sites().stream().map(JiraDtos.Site::id).collect(toImmutableSet())
                        .equals(connection.sites().stream().map(JiraDtos.Site::id).collect(toImmutableSet())))
                .map(JiraDtos.Connection::id).sorted().findFirst() : Optional.empty();
        return new JiraDtos.Connection(connection.id(), connection.state(), connection.sites(), connection.authorizationUrl(), connection.pairingCode(), connection.error(),
                connection.account(), duplicate, connection.authType(), connection.tokenEmail());
    }

    static URI broker(String value)
    {
        URI uri = URI.create(requireNonNull(value, "brokerUrl is null").strip());
        boolean local = "http".equals(uri.getScheme()) && ("localhost".equals(uri.getHost()) || "127.0.0.1".equals(uri.getHost()));
        checkArgument(("https".equals(uri.getScheme()) || local) && uri.getHost() != null && uri.getUserInfo() == null
                && uri.getQuery() == null && uri.getFragment() == null && (uri.getPath().isEmpty() || uri.getPath().equals("/")),
                "Use the HTTPS origin of your Jira sign-in service.");
        return URI.create(uri.getScheme() + "://" + uri.getAuthority());
    }

    private static String siteUrl(String value)
    {
        try {
            URI uri = URI.create(requireNonNull(value, "siteUrl is null").strip());
            checkArgument("https".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null
                    && uri.getHost().toLowerCase(Locale.ROOT).matches("[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\\.atlassian\\.net")
                    && uri.getPort() == -1 && uri.getUserInfo() == null && uri.getQuery() == null && uri.getFragment() == null
                    && (uri.getPath().isEmpty() || uri.getPath().equals("/")));
            return "https://" + uri.getHost().toLowerCase(Locale.ROOT);
        }
        catch (IllegalArgumentException | NullPointerException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Enter the HTTPS origin of your Jira Cloud site, such as https://example.atlassian.net.");
        }
    }

    private JiraConnectionStore.Connection stored(String id)
    {
        return store.find(segment(id)).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Jira connection not found."));
    }

    /** The sign-in service's answer to a new connection or a reconnect; only a new connection carries a pairing token. */
    private record PairingRow(Optional<String> id, Optional<String> pairingToken, Optional<String> authorizationUrl, Optional<String> pairingCode) {}

    private record TenantRow(Optional<String> cloudId) {}

    private record UserRow(Optional<Boolean> active, Optional<String> accountType, Optional<String> accountId, Optional<String> displayName, Optional<String> emailAddress) {}

    private record StatusRow(Optional<String> state, Optional<AccountRow> account, List<SiteRow> sites, Optional<String> error)
    {
        private StatusRow
        {
            sites = Optional.ofNullable(sites).map(ImmutableList::copyOf).orElse(ImmutableList.of());
        }
    }

    private record AccountRow(Optional<String> accountId, Optional<String> displayName, Optional<String> email) {}

    private record SiteRow(Optional<String> id, Optional<String> name, Optional<String> url) {}

    private record TokenRow(Optional<String> accessToken, Optional<String> expiresAt) {}
}
