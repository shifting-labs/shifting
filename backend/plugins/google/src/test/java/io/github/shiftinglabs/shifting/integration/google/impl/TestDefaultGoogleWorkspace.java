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

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.core.store.AppSettingsStore;
import io.github.shiftinglabs.shifting.integration.google.GoogleAccount;
import io.github.shiftinglabs.shifting.integration.google.GoogleAccountsListener;
import io.github.shiftinglabs.shifting.integration.google.GoogleStatus;
import io.github.shiftinglabs.shifting.integration.google.GoogleStatus.ConnectorState;
import io.github.shiftinglabs.shifting.integration.google.GoogleStatus.SignInState;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.IntConsumer;
import java.util.function.Predicate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TestDefaultGoogleWorkspace
{
    private static final String ME = "{\"resourceName\":\"people/one\",\"emailAddresses\":[{\"value\":\"one@example.com\"}],\"names\":[{\"displayName\":\"One\"}]}";
    private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
    private final WorkspaceConnector connector = mock(WorkspaceConnector.class);
    private final WorkspaceConnector.Session session = mock(WorkspaceConnector.Session.class);
    private final WorkspaceConnector.Session signInSession = mock(WorkspaceConnector.Session.class);
    private final AppSettingsStore settings = mock(AppSettingsStore.class);
    private final Map<String, String> saved = new ConcurrentHashMap<>();
    private final DefaultGoogleWorkspace google = new DefaultGoogleWorkspace(connector, settings, mapper, GoogleAccountsListener.NONE);

    @BeforeEach
    void setup()
            throws Exception
    {
        when(settings.get(anyString())).thenAnswer(call -> Optional.ofNullable(saved.get(call.getArgument(0))));
        doAnswer(call -> saved.put(call.getArgument(0), call.getArgument(1))).when(settings).put(anyString(), anyString());
        doAnswer(call -> saved.remove(call.getArgument(0))).when(settings).delete(anyString());
        when(connector.installed()).thenReturn(true);
        when(connector.open(anyString(), eq(false), any(Runnable.class))).thenReturn(session);
        when(connector.open(anyString(), eq(true), any(Runnable.class))).thenReturn(signInSession);
        when(session.alive()).thenReturn(true);
        when(session.call(eq("people_getMe"), anyMap())).thenReturn(json(ME));
        when(signInSession.call(eq("people_getMe"), anyMap())).thenReturn(json(ME));
        when(session.call(eq("calendar_listEvents"), anyMap())).thenReturn(json("[]"));
        google.loadAccounts();
    }

    @AfterEach
    void cleanup()
    {
        google.close();
    }

    @Test
    void signsInANewAccountAndSavesOnlyWhoItIs()
            throws Exception
    {
        assertThat(google.addAccount().signIn()).map(GoogleStatus.SignIn::state).contains(SignInState.CHECKING);
        GoogleStatus status = await(done());

        assertThat(status.signIn()).isEmpty();
        GoogleAccount account = status.accounts().getFirst();
        assertThat(account.email()).isEqualTo("one@example.com");
        assertThat(account.name()).isEqualTo("One");
        assertThat(account.state()).isEqualTo(GoogleAccount.State.READY);
        JsonNode stored = mapper.readTree(saved.get("google.workspace.accounts")).get(0);
        assertThat(stored.properties()).extracting(Map.Entry::getKey).containsExactlyInAnyOrder("profile", "accountId", "email", "name");
    }

    @Test
    void readsAccountsThatEarlierReleasesSaved()
    {
        saved.put("google.workspace.accounts",
                "[{\"profile\":\"0d6c6a54-5d2b-4b8e-9a51-1d7f5e0e2c11\",\"accountId\":\"people/one\",\"email\":\"one@example.com\",\"name\":\"One\"}]");
        saved.put("google.workspace.snapshot", "{}");
        DefaultGoogleWorkspace restarted = new DefaultGoogleWorkspace(connector, settings, mapper, GoogleAccountsListener.NONE);
        try {
            restarted.loadAccounts();
            assertThat(restarted.status().accounts()).extracting(GoogleAccount::email).containsExactly("one@example.com");
            assertThat(saved).doesNotContainKey("google.workspace.snapshot");
        }
        finally {
            restarted.close();
        }
    }

    @Test
    void saysWaitingOnceTheBrowserStepStarts()
            throws Exception
    {
        CountDownLatch opening = new CountDownLatch(1);
        CountDownLatch opened = new CountDownLatch(1);
        CountDownLatch asked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        when(connector.open(anyString(), eq(true), any(Runnable.class))).thenAnswer(call -> {
            opening.countDown();
            assertThat(opened.await(5, TimeUnit.SECONDS)).isTrue();
            return signInSession;
        });
        when(signInSession.call(eq("people_getMe"), anyMap())).thenAnswer(call -> {
            asked.countDown();
            assertThat(release.await(5, TimeUnit.SECONDS)).isTrue();
            return json(ME);
        });
        google.addAccount();
        assertThat(opening.await(5, TimeUnit.SECONDS)).isTrue();
        try {
            assertThat(google.status().signIn()).map(GoogleStatus.SignIn::state).contains(SignInState.CHECKING);
            opened.countDown();
            assertThat(asked.await(5, TimeUnit.SECONDS)).isTrue();
            // The pinned connector never sends its waiting message, so the browser step is known from the call it waits on.
            assertThat(google.status().signIn()).map(GoogleStatus.SignIn::state).contains(SignInState.WAITING);
        }
        finally {
            opened.countDown();
            release.countDown();
        }
        assertThat(await(done()).accounts()).hasSize(1);
    }

    @Test
    void keepsGooglesWordsWhenItRefusesASignInAndLeavesNothingBehind()
            throws Exception
    {
        String refusal = "Google OAuth error: admin_policy_enforced. Your administrator has not allowed this app.";
        when(signInSession.call(eq("people_getMe"), anyMap())).thenThrow(new GoogleCallException("people_getMe", refusal));
        // The Keychain takes a moment. The refusal shows only after it, when it can be dismissed.
        doAnswer(call -> {
            Thread.sleep(100);
            return null;
        }).when(connector).forget(anyString());
        google.addAccount();
        GoogleStatus status = await(done());

        assertThat(status.accounts()).isEmpty();
        GoogleStatus.SignIn signIn = status.signIn().orElseThrow();
        assertThat(signIn.state()).isEqualTo(SignInState.REFUSED);
        assertThat(signIn.message()).contains(refusal);
        verify(connector).forget(anyString());
        assertThat(google.dismiss().signIn()).isEmpty();
    }

    @Test
    void refusesTheSameAccountTwice()
            throws Exception
    {
        signIn();
        google.addAccount();
        GoogleStatus status = await(done());
        assertThat(status.accounts()).hasSize(1);
        assertThat(status.signIn().orElseThrow().message()).contains("one@example.com is already signed in.");
    }

    @Test
    void cancellingASignInEndsItQuietly()
            throws Exception
    {
        CountDownLatch opened = new CountDownLatch(1);
        when(connector.open(anyString(), eq(true), any(Runnable.class))).thenAnswer(call -> {
            opened.countDown();
            try {
                Thread.sleep(10_000);
            }
            catch (InterruptedException interrupted) {
                throw new IllegalStateException("Google sign-in was interrupted.");
            }
            return signInSession;
        });
        google.addAccount();
        assertThat(opened.await(5, TimeUnit.SECONDS)).isTrue();
        google.cancel();
        GoogleStatus status = await(done());
        assertThat(status.signIn()).isEmpty();
        assertThat(status.accounts()).isEmpty();
    }

    @Test
    void reconnectClearsTheSignInBeforeOpeningTheBrowserAndKeepsTheAccount()
            throws Exception
    {
        String profile = signIn();
        google.reconnect(profile);
        GoogleStatus status = await(done());

        var order = inOrder(connector);
        order.verify(connector).forget(profile);
        order.verify(connector).open(eq(profile), eq(true), any(Runnable.class));
        assertThat(status.accounts()).extracting(GoogleAccount::profile).containsExactly(profile);
        assertThat(status.accounts().getFirst().state()).isEqualTo(GoogleAccount.State.READY);
    }

    @Test
    void reconnectRefusesAnotherGoogleAccount()
            throws Exception
    {
        String profile = signIn();
        when(signInSession.call(eq("people_getMe"), anyMap())).thenReturn(json("{\"resourceName\":\"people/two\",\"emailAddresses\":[{\"value\":\"two@example.com\"}]}"));
        google.reconnect(profile);
        GoogleStatus status = await(done());
        assertThat(status.signIn().orElseThrow().message()).contains("You signed in as two@example.com, another Google account. Use Add account for it.");
        assertThat(status.accounts().getFirst().state()).isEqualTo(GoogleAccount.State.EXPIRED);
        // The other account's sign-in is not left under this one.
        verify(connector, times(2)).forget(profile);
    }

    @Test
    void marksAnAccountExpiredWhenGoogleEndsItsSignInAndClearsTheMarkOnTheNextGoodRead()
            throws Exception
    {
        signIn();
        when(session.call(eq("calendar_listEvents"), anyMap()))
                .thenThrow(new GoogleCallException("calendar_listEvents", "Token refresh failed: 400 {\"error\":\"invalid_grant\"}"))
                .thenReturn(json("[]"));
        Instant from = Instant.parse("2026-12-07T00:00:00Z");
        assertThatThrownBy(() -> google.busyTimes("people/one", from, from.plus(1, ChronoUnit.DAYS)))
                .hasMessage("The Google sign-in for one@example.com ended. Reconnect it in Settings.");
        assertThat(google.status().accounts().getFirst().state()).isEqualTo(GoogleAccount.State.EXPIRED);

        assertThat(google.busyTimes("people/one", from, from.plus(1, ChronoUnit.DAYS))).isEmpty();
        assertThat(google.status().accounts().getFirst().state()).isEqualTo(GoogleAccount.State.READY);
    }

    @Test
    void treatsTheConnectorsHeadlessRefusalAsAnEndedSignIn()
            throws Exception
    {
        signIn();
        when(session.call(eq("calendar_listEvents"), anyMap())).thenThrow(new GoogleCallException("calendar_listEvents",
                "No browser available for authentication. Please run: node dist/headless-login.js (from the workspace-server directory)"));
        Instant from = Instant.parse("2026-12-07T00:00:00Z");
        assertThatThrownBy(() -> google.busyTimes("people/one", from, from.plus(1, ChronoUnit.DAYS)))
                .hasMessage("The Google sign-in for one@example.com ended. Reconnect it in Settings.");
        assertThat(google.status().accounts().getFirst().state()).isEqualTo(GoogleAccount.State.EXPIRED);
    }

    @Test
    void marksAnAccountBlockedWithGooglesWords()
            throws Exception
    {
        signIn();
        String words = "Request had insufficient authentication scopes: admin_policy_enforced";
        when(session.call(eq("calendar_listEvents"), anyMap())).thenThrow(new GoogleCallException("calendar_listEvents", words));
        Instant from = Instant.parse("2026-12-07T00:00:00Z");
        assertThatThrownBy(() -> google.busyTimes("people/one", from, from.plus(1, ChronoUnit.DAYS))).hasMessage("Google: " + words);
        GoogleAccount account = google.status().accounts().getFirst();
        assertThat(account.state()).isEqualTo(GoogleAccount.State.BLOCKED);
        assertThat(account.problem()).contains(words);
    }

    @Test
    void keepsOneConnectorProcessPerAccountAndChecksWhoItIsOnce()
            throws Exception
    {
        signIn();
        Instant from = Instant.parse("2026-12-07T00:00:00Z");
        google.busyTimes("people/one", from, from.plus(1, ChronoUnit.DAYS));
        google.busyTimes("people/one", from, from.plus(1, ChronoUnit.DAYS));
        verify(connector, times(1)).open(anyString(), eq(false), any(Runnable.class));
        verify(session, times(2)).call(eq("calendar_listEvents"), anyMap());
    }

    @Test
    void refusesAReadWhenTheSignInBelongsToAnotherAccount()
            throws Exception
    {
        signIn();
        when(session.call(eq("people_getMe"), anyMap())).thenReturn(json("{\"resourceName\":\"people/two\"}"));
        Instant from = Instant.parse("2026-12-07T00:00:00Z");
        assertThatThrownBy(() -> google.busyTimes("people/one", from, from.plus(1, ChronoUnit.DAYS)))
                .hasMessage("The sign-in for one@example.com now belongs to another Google account. Reconnect it in Settings.");
        verify(session, never()).call(eq("calendar_listEvents"), anyMap());
    }

    @Test
    void removeForgetsTheAccountAndClearsItsSignIn()
            throws Exception
    {
        String profile = signIn();
        Instant from = Instant.parse("2026-12-07T00:00:00Z");
        google.busyTimes("people/one", from, from.plus(1, ChronoUnit.DAYS));

        assertThat(google.remove(profile).accounts()).isEmpty();
        verify(session).close();
        verify(connector).forget(profile);
        assertThat(mapper.readTree(saved.get("google.workspace.accounts"))).isEmpty();
        assertThatThrownBy(() -> google.busyTimes("people/one", from, from.plus(1, ChronoUnit.DAYS))).hasMessage("That Google account is no longer signed in.");
    }

    @Test
    void tellsItsListenerWhenAnAccountArrivesOrLeaves()
            throws Exception
    {
        List<List<String>> told = new CopyOnWriteArrayList<>();
        DefaultGoogleWorkspace watched = new DefaultGoogleWorkspace(connector, settings, mapper,
                accounts -> told.add(accounts.stream().map(GoogleAccount::email).collect(ImmutableList.toImmutableList())));
        try {
            watched.loadAccounts();
            watched.addAccount();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (watched.status().signIn().isPresent() && System.nanoTime() < deadline) {
                Thread.sleep(10);
            }
            watched.remove(watched.status().accounts().getFirst().profile());
            assertThat(told).containsExactly(List.of(), List.of("one@example.com"), List.of());
        }
        finally {
            watched.close();
        }
    }

    @Test
    void aSignInShowsUntilItsSessionHasClosed()
            throws Exception
    {
        CountDownLatch closing = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        doAnswer(call -> {
            closing.countDown();
            release.await(5, TimeUnit.SECONDS);
            return null;
        }).when(signInSession).close();
        google.addAccount();
        assertThat(closing.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(google.status().accounts()).hasSize(1);
        assertThat(google.status().signIn()).isPresent();
        release.countDown();
        assertThat(await(done()).signIn()).isEmpty();
    }

    @Test
    void installShowsEachStepAndKeepsTheFailureOutput()
            throws Exception
    {
        CountDownLatch second = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        doAnswer(call -> {
            IntConsumer step = call.getArgument(0);
            step.accept(1);
            step.accept(2);
            second.countDown();
            assertThat(release.await(5, TimeUnit.SECONDS)).isTrue();
            throw new IllegalStateException("Connector setup failed. Check Node.js, npm and your network, then retry.\nnpm error code EACCES");
        }).when(connector).install(any());
        when(connector.installed()).thenReturn(false);

        assertThat(google.install().connector().state()).isEqualTo(ConnectorState.INSTALLING);
        assertThat(second.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(google.status().connector().step()).isEqualTo(2);
        release.countDown();
        GoogleStatus status = await(current -> current.connector().state() != ConnectorState.INSTALLING);
        assertThat(status.connector().state()).isEqualTo(ConnectorState.FAILED);
        assertThat(status.connector().failure().orElseThrow()).endsWith("npm error code EACCES");
        assertThatThrownBy(google::addAccount).hasMessage("Install the Google connector first.");
    }

    private String signIn()
            throws Exception
    {
        google.addAccount();
        return await(done()).accounts().getFirst().profile();
    }

    private static Predicate<GoogleStatus> done()
    {
        return status -> status.signIn().map(signIn -> signIn.state() == SignInState.REFUSED || signIn.state() == SignInState.FAILED).orElse(true);
    }

    private GoogleStatus await(Predicate<GoogleStatus> condition)
            throws InterruptedException
    {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (System.nanoTime() < deadline) {
            GoogleStatus status = google.status();
            if (condition.test(status)) {
                return status;
            }
            Thread.sleep(10);
        }
        throw new AssertionError("Google status did not settle: " + google.status());
    }

    private JsonNode json(String value)
            throws Exception
    {
        return mapper.readTree(value);
    }
}
