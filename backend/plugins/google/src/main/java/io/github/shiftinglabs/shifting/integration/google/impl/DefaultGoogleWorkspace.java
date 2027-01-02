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
package io.github.shiftinglabs.shifting.integration.google.impl;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.shifting.core.store.AppSettingsStore;
import io.github.shiftinglabs.shifting.integration.google.GoogleAccount;
import io.github.shiftinglabs.shifting.integration.google.GoogleAccountsListener;
import io.github.shiftinglabs.shifting.integration.google.GoogleBusyTime;
import io.github.shiftinglabs.shifting.integration.google.GoogleFailure;
import io.github.shiftinglabs.shifting.integration.google.GoogleStatus;
import io.github.shiftinglabs.shifting.integration.google.GoogleStatus.Connector;
import io.github.shiftinglabs.shifting.integration.google.GoogleStatus.ConnectorState;
import io.github.shiftinglabs.shifting.integration.google.GoogleStatus.SignIn;
import io.github.shiftinglabs.shifting.integration.google.GoogleStatus.SignInState;
import io.github.shiftinglabs.shifting.integration.google.GoogleWorkspace;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.regex.Pattern;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.base.Preconditions.checkState;
import static java.util.Objects.requireNonNull;

public class DefaultGoogleWorkspace
        implements GoogleWorkspace
{
    private static final String KEY = "google.workspace.accounts";
    private static final Duration IDLE = Duration.ofMinutes(2);
    private static final Pattern EXPIRED = Pattern.compile(
            "(?i)invalid_grant|no refresh token|token has been expired or revoked|token refresh failed|waiting for authentication|no browser available for authentication");
    private static final Pattern REFUSED = Pattern.compile(
            "(?i)admin_policy_enforced|access_denied|org_internal|blocked by your administrator|not allowed by your administrator|google oauth error");
    private final WorkspaceConnector connector;
    private final AppSettingsStore settings;
    private final ObjectMapper mapper;
    private final GoogleAccountsListener listener;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    private final ScheduledExecutorService sweeper = Executors.newSingleThreadScheduledExecutor(Thread.ofVirtual().factory());
    private final Map<String, Live> sessions = new ConcurrentHashMap<>();
    private final Map<String, Stored> accounts = new LinkedHashMap<>();
    private final Map<String, Trouble> troubles = new HashMap<>();
    private int installStep;
    private Optional<String> installFailure = Optional.empty();
    private Optional<SignIn> signIn = Optional.empty();
    private Optional<Future<?>> signingIn = Optional.empty();
    private boolean cancelled;

    /** The saved shape of an account, as released versions wrote it. */
    record Stored(String profile, String accountId, String email, String name) {}

    private record Trouble(GoogleAccount.State state, String words) {}

    /** One account's connector process, kept between calls and closed when idle. Calls to it run one at a time. */
    private static final class Live
    {
        private Optional<WorkspaceConnector.Session> session = Optional.empty();
        private long used;
    }

    public DefaultGoogleWorkspace(WorkspaceConnector connector, AppSettingsStore settings, ObjectMapper mapper, GoogleAccountsListener listener)
    {
        this.connector = requireNonNull(connector, "connector is null");
        this.settings = requireNonNull(settings, "settings is null");
        this.mapper = requireNonNull(mapper, "mapper is null");
        this.listener = requireNonNull(listener, "listener is null");
        sweeper.scheduleWithFixedDelay(this::closeIdle, 30, 30, TimeUnit.SECONDS);
    }

    public void loadAccounts()
    {
        read();
        listener.accountsChanged(status().accounts());
    }

    private synchronized void read()
    {
        // Releases before this one kept a mail and calendar snapshot here; nothing reads it now.
        settings.delete("google.workspace.snapshot");
        settings.get(KEY).ifPresent(raw -> {
            try {
                for (Stored account : mapper.readValue(raw, Stored[].class)) {
                    accounts.put(account.profile(), account);
                }
            }
            catch (JsonProcessingException failure) {
                throw new IllegalStateException("Google account settings could not be read.");
            }
        });
    }

    @Override
    public synchronized GoogleStatus status()
    {
        ConnectorState state = installStep > 0 ? ConnectorState.INSTALLING
                : installFailure.isPresent() ? ConnectorState.FAILED
                : connector.installed() ? ConnectorState.READY : ConnectorState.MISSING;
        List<GoogleAccount> views = accounts.values().stream().map(account -> {
            Optional<Trouble> trouble = Optional.ofNullable(troubles.get(account.profile()));
            return new GoogleAccount(account.profile(), account.accountId(), account.email(), account.name(),
                    trouble.map(Trouble::state).orElse(GoogleAccount.State.READY), trouble.map(Trouble::words));
        }).collect(ImmutableList.toImmutableList());
        return new GoogleStatus(new Connector(state, installStep, installFailure), views, signIn);
    }

    @Override
    public synchronized GoogleStatus install()
    {
        checkState(installStep == 0, "The Google connector is already installing.");
        checkState(signingIn.isEmpty(), "Wait for the Google sign-in to finish.");
        installStep = 1;
        installFailure = Optional.empty();
        sessions.keySet().forEach(this::closeSession);
        executor.submit(() -> {
            try {
                connector.install(step -> {
                    synchronized (this) {
                        installStep = step;
                    }
                });
            }
            catch (RuntimeException failure) {
                synchronized (this) {
                    installFailure = Optional.of(Optional.ofNullable(failure.getMessage()).orElse("The Google connector could not be installed."));
                }
            }
            finally {
                synchronized (this) {
                    installStep = 0;
                }
            }
        });
        return status();
    }

    @Override
    public synchronized GoogleStatus addAccount()
    {
        return signIn(Optional.empty());
    }

    @Override
    public synchronized GoogleStatus reconnect(String profile)
    {
        require(profile);
        return signIn(Optional.of(profile));
    }

    private GoogleStatus signIn(Optional<String> existing)
    {
        checkState(connector.installed() && installStep == 0, "Install the Google connector first.");
        checkState(signingIn.isEmpty(), "Wait for the current Google sign-in to finish.");
        String target = existing.orElseGet(() -> UUID.randomUUID().toString());
        cancelled = false;
        signIn = Optional.of(new SignIn(existing, SignInState.CHECKING, Optional.empty()));
        signingIn = Optional.of(executor.submit(() -> {
            Optional<SignIn> shown = Optional.empty();
            try {
                if (existing.isPresent()) {
                    // A sign-in that Google ended cannot refresh, so the connector opens the browser only once it is cleared.
                    closeSession(target);
                    connector.forget(target);
                    synchronized (this) {
                        troubles.put(target, new Trouble(GoogleAccount.State.EXPIRED, "Signing in again."));
                    }
                }
                try (WorkspaceConnector.Session session = connector.open(target, true, this::waitingForBrowser)) {
                    // This profile holds no sign-in, so the first call opens Google's page; the connector does not say so itself.
                    waitingForBrowser();
                    JsonNode person = session.call("people_getMe", ImmutableMap.of());
                    signedIn(existing, target, person);
                }
            }
            catch (GoogleCallException failure) {
                shown = ended(existing, target, REFUSED.matcher(failure.google()).find() ? SignInState.REFUSED : SignInState.FAILED, failure.google());
            }
            catch (RuntimeException failure) {
                shown = ended(existing, target, SignInState.FAILED, Optional.ofNullable(failure.getMessage()).orElse("Google sign-in failed."));
            }
            finally {
                synchronized (this) {
                    signingIn = Optional.empty();
                    // Only here, so status never shows how a sign-in ended while Add, Remove and Dismiss still wait for it.
                    signIn = shown;
                }
            }
        }));
        return status();
    }

    private synchronized void waitingForBrowser()
    {
        if (!cancelled && signIn.isPresent()) {
            signIn = Optional.of(new SignIn(signIn.get().profile(), SignInState.WAITING, Optional.empty()));
        }
    }

    private void signedIn(Optional<String> existing, String target, JsonNode person)
    {
        String id = required(person, "resourceName");
        String email = person.path("emailAddresses").path(0).path("value").asText();
        checkState(!email.isBlank(), "Google did not return an email address for this account.");
        String name = person.path("names").path(0).path("displayName").asText(email);
        synchronized (this) {
            checkState(!cancelled, "Google sign-in cancelled.");
            existing.ifPresent(profile -> checkState(accounts.get(profile).accountId().equals(id),
                    "You signed in as %s, another Google account. Use Add account for it.", email));
            checkState(existing.isPresent() || accounts.values().stream().noneMatch(account -> account.accountId().equals(id)),
                    "%s is already signed in.", email);
            accounts.put(target, new Stored(target, id, email, name));
            troubles.remove(target);
            saveAccounts();
        }
        listener.accountsChanged(status().accounts());
    }

    /** Clears what a sign-in that did not finish left, and returns what to show of it: nothing if the user cancelled it. */
    private Optional<SignIn> ended(Optional<String> existing, String target, SignInState state, String words)
    {
        boolean quiet;
        synchronized (this) {
            quiet = cancelled;
            existing.ifPresent(profile -> troubles.put(profile, new Trouble(GoogleAccount.State.EXPIRED, "Sign in again with Reconnect.")));
        }
        // A sign-in that did not finish leaves nothing behind: no new account, and no other account's sign-in under this one.
        try {
            connector.forget(target);
        }
        catch (RuntimeException ignored) {
            // Nothing lists the profile's leftovers, and the next sign-in for it clears them first.
        }
        return quiet ? Optional.empty() : Optional.of(new SignIn(existing, state, Optional.of(words)));
    }

    @Override
    public synchronized GoogleStatus cancel()
    {
        if (signingIn.isPresent()) {
            cancelled = true;
            signingIn.get().cancel(true);
        }
        return status();
    }

    @Override
    public synchronized GoogleStatus dismiss()
    {
        if (signingIn.isEmpty()) {
            signIn = Optional.empty();
        }
        return status();
    }

    @Override
    public GoogleStatus remove(String profile)
    {
        synchronized (this) {
            checkState(signingIn.isEmpty(), "Wait for the Google sign-in to finish.");
            require(profile);
            accounts.remove(profile);
            troubles.remove(profile);
            saveAccounts();
        }
        closeSession(profile);
        connector.forget(profile);
        GoogleStatus status = status();
        listener.accountsChanged(status.accounts());
        return status;
    }

    /**
     * The busy times of an account's primary calendar between two moments. Events marked free, cancelled or declined are left
     * out, and only times are kept.
     */
    @Override
    public List<GoogleBusyTime> busyTimes(String accountId, Instant from, Instant to)
    {
        requireNonNull(accountId, "accountId is null");
        checkArgument(to.isAfter(from) && !to.isAfter(from.plus(31, ChronoUnit.DAYS)), "Choose a range of up to 31 days.");
        String profile;
        synchronized (this) {
            profile = accounts.values().stream().filter(account -> account.accountId().equals(accountId)).map(Stored::profile).findFirst()
                    .orElseThrow(() -> new IllegalStateException("That Google account is no longer signed in."));
        }
        return withAccount(profile, session -> {
            JsonNode result = session.call("calendar_listEvents", ImmutableMap.of("calendarId", "primary", "timeMin", from.toString(), "timeMax", to.toString()));
            checkState(result.isArray(), "Unexpected calendar response.");
            ImmutableList.Builder<GoogleBusyTime> busy = ImmutableList.builder();
            for (JsonNode event : result) {
                if (!free(event)) {
                    busy.add(GoogleData.time(event));
                }
            }
            return busy.build();
        });
    }

    /** An event marked free, cancelled, or declined by the user, which does not take their time. */
    private static boolean free(JsonNode event)
    {
        if ("transparent".equals(event.path("transparency").asText()) || "cancelled".equals(event.path("status").asText())) {
            return true;
        }
        for (JsonNode attendee : event.path("attendees")) {
            if (attendee.path("self").asBoolean(false) && "declined".equals(attendee.path("responseStatus").asText())) {
                return true;
            }
        }
        return false;
    }

    /**
     * Runs connector calls for one account on its kept process, one at a time. A call Google refuses because the sign-in ended or a
     * policy blocks the account marks the account, so Settings can say so; the next call that works clears the mark.
     */
    <T> T withAccount(String profile, Function<WorkspaceConnector.Session, T> action)
    {
        Stored account;
        synchronized (this) {
            account = require(profile);
            checkState(installStep == 0, "The Google connector is installing. Try again when it finishes.");
        }
        Live live = sessions.computeIfAbsent(profile, ignored -> new Live());
        synchronized (live) {
            try {
                if (live.session.isEmpty() || !live.session.get().alive()) {
                    live.session.ifPresent(WorkspaceConnector.Session::close);
                    live.session = Optional.empty();
                    WorkspaceConnector.Session opened = connector.open(profile, false, () -> {
                        // Reads never open the browser; a missing sign-in is an ended one.
                        throw new GoogleCallException("sign-in", "Waiting for authentication");
                    });
                    live.session = Optional.of(opened);
                    JsonNode person = opened.call("people_getMe", ImmutableMap.of());
                    checkState(account.accountId().equals(required(person, "resourceName")),
                            "The sign-in for %s now belongs to another Google account. Reconnect it in Settings.", account.email());
                }
                T result = action.apply(live.session.get());
                live.used = System.nanoTime();
                synchronized (this) {
                    troubles.remove(profile);
                }
                return result;
            }
            catch (RuntimeException failure) {
                live.session.ifPresent(WorkspaceConnector.Session::close);
                live.session = Optional.empty();
                throw switch (failure) {
                    case GoogleCallException refused -> marked(account, refused);
                    case GoogleFailure told -> told;
                    // The connector, and whoever reads its answer, says in a sentence what was wrong.
                    case IllegalStateException wrong -> new GoogleFailure(wrong.getMessage(), wrong);
                    default -> failure;
                };
            }
        }
    }

    /** Whether Google's words say that the account's sign-in ended or that a policy keeps the account out. */
    static boolean closed(String words)
    {
        return EXPIRED.matcher(words).find() || REFUSED.matcher(words).find();
    }

    private GoogleFailure marked(Stored account, GoogleCallException failure)
    {
        String words = failure.google();
        if (EXPIRED.matcher(words).find()) {
            synchronized (this) {
                troubles.put(account.profile(), new Trouble(GoogleAccount.State.EXPIRED, words));
            }
            return new GoogleFailure("The Google sign-in for " + account.email() + " ended. Reconnect it in Settings.", failure);
        }
        if (REFUSED.matcher(words).find()) {
            synchronized (this) {
                troubles.put(account.profile(), new Trouble(GoogleAccount.State.BLOCKED, words));
            }
        }
        return new GoogleFailure("Google: " + words, failure);
    }

    synchronized Stored require(String profile)
    {
        checkArgument(profile != null && accounts.containsKey(profile), "That Google account is no longer signed in.");
        return accounts.get(profile);
    }

    private void closeSession(String profile)
    {
        Live live = sessions.remove(profile);
        if (live != null) {
            synchronized (live) {
                live.session.ifPresent(WorkspaceConnector.Session::close);
                live.session = Optional.empty();
            }
        }
    }

    private void closeIdle()
    {
        long now = System.nanoTime();
        sessions.values().forEach(live -> {
            synchronized (live) {
                if (live.session.isPresent() && now - live.used > IDLE.toNanos()) {
                    live.session.get().close();
                    live.session = Optional.empty();
                }
            }
        });
    }

    private void saveAccounts()
    {
        try {
            settings.put(KEY, mapper.writeValueAsString(accounts.values()));
        }
        catch (JsonProcessingException failure) {
            throw new IllegalStateException("Unable to save Google accounts.");
        }
    }

    private static String required(JsonNode node, String field)
    {
        return GoogleData.required(node, field);
    }

    public void close()
    {
        executor.shutdownNow();
        sweeper.shutdownNow();
        sessions.keySet().forEach(this::closeSession);
    }
}
