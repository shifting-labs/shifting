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

import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Invitation;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Welcome;
import io.github.shiftinglabs.shifting.remote.server.TestServerSocket.TestClock;
import io.github.shiftinglabs.shifting.remote.server.entity.AccountEntity;
import io.github.shiftinglabs.shifting.remote.server.repository.AccountRepository;
import io.github.shiftinglabs.shifting.remote.server.repository.MacRepository;
import io.github.shiftinglabs.shifting.remote.server.repository.SetupCodeRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.IOException;
import java.net.URI;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.google.common.collect.ImmutableMap.toImmutableMap;
import static java.nio.charset.StandardCharsets.US_ASCII;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "shifting.server.host=" + TestServerSocket.HOST,
        "shifting.server.admin=" + TestServerSocket.ADMIN,
        "shifting.server.signup=open",
        "shifting.server.max-accounts=2",
        "shifting.server.google-client-id=" + TestSignIn.CLIENT,
        "shifting.server.google-client-secret=secret",
        "shifting.server.tick=100"})
class TestSignIn
{
    static final String CLIENT = "test-client.apps.googleusercontent.com";
    private static final String JANE = "jane@example.com";
    private static final Pattern LINK = Pattern.compile("shifting://join\\?server=test\\.example&amp;invite=([A-Z2-9-]{19})");
    private static final Path DATA = folder();

    @LocalServerPort
    private int port;
    @Autowired
    private Devices devices;
    @Autowired
    private StandInGoogle google;
    @Autowired
    private TestClock clock;
    @Autowired
    private AccountRepository accounts;
    @Autowired
    private MacRepository macs;
    @Autowired
    private SetupCodeRepository setupCodes;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry)
    {
        registry.add("spring.datasource.url", () -> "jdbc:sqlite:" + DATA.resolve("server.db") + "?journal_mode=WAL&busy_timeout=30000");
    }

    /** Google, as far as this server sees it: the account a person picks, and the verifiers the server sends back with codes. */
    static final class StandInGoogle
            extends GoogleSignIn
    {
        final AtomicReference<String> picked = new AtomicReference<>();
        final List<String> verifiers = new CopyOnWriteArrayList<>();
        final List<String> returnAddresses = new CopyOnWriteArrayList<>();

        StandInGoogle(RemoteServerProperties properties, Clock clock)
        {
            super(properties, clock);
        }

        @Override
        public Optional<String> email(String code, String verifier, String returnAddress)
        {
            verifiers.add(verifier);
            returnAddresses.add(returnAddress);
            return Optional.ofNullable(picked.get());
        }
    }

    @TestConfiguration
    static class StandIns
    {
        @Bean
        @Primary
        TestClock testClock()
        {
            return new TestClock();
        }

        @Bean
        @Primary
        StandInGoogle standInGoogle(RemoteServerProperties properties, Clock clock)
        {
            return new StandInGoogle(properties, clock);
        }
    }

    @BeforeEach
    void empty()
    {
        macs.deleteAllInBatch();
        accounts.deleteAllInBatch();
        setupCodes.deleteAllInBatch();
    }

    @AfterEach
    void now()
    {
        clock.ahead.set(0);
        google.picked.set(null);
    }

    @Test
    void signingInMakesTheAccountWithTheMacThatAsked()
            throws Exception
    {
        TestDevice mac = new TestDevice();
        String code = signIn(mac, "Jane@Example.com");

        // An app that caught the link learns whose it is, but can't join with another key.
        TestDevice catcher = new TestDevice();
        Invitation invitation = (Invitation) catcher.connect(port).check(code);
        assertThat(invitation.email()).isEqualTo(JANE);
        assertThat(invitation.admin()).isFalse();
        assertThat(invitation.invitedBy()).isEmpty();
        assertThat(invitation.nextDevice()).isFalse();
        TestDevice thief = new TestDevice().connect(port);
        thief.joins(code, TestServerSocket.HOST);
        assertThat(thief.closeCode()).isEqualTo(4403);

        assertThat(mac.connect(port).join(code, TestServerSocket.HOST)).isInstanceOf(Welcome.class);
        AccountEntity account = accounts.findByEmail(JANE).orElseThrow();
        assertThat(account.isAdmin()).isFalse();
        assertThat(account.getRootId()).isEqualTo(mac.id.toString());
        assertThat(macs.findByAccountIdOrderByJoinedAt(account.getId())).extracting(found -> found.getId()).containsExactly(mac.id.toString());

        // The code is used up.
        assertThat(new TestDevice().connect(port).check(code)).isNull();
    }

    @Test
    void aKnownEmailAsksOneOfItsDevices()
            throws Exception
    {
        TestDevice first = new TestDevice();
        first.connect(port).join(signIn(first, JANE), TestServerSocket.HOST);

        TestDevice second = new TestDevice();
        String code = signIn(second, "JANE@example.com");
        Invitation invitation = (Invitation) new TestDevice().connect(port).check(code);
        assertThat(invitation.nextDevice()).isTrue();
        second.connect(port).joins(code, TestServerSocket.HOST);
        assertThat(second.closeCode()).isEqualTo(4403);
    }

    @Test
    void fullSignUpLetsInOnlyPeopleWithAccounts()
            throws Exception
    {
        new TestDevice().connect(port).join(devices.setupCode(), TestServerSocket.HOST);
        TestDevice jane = new TestDevice();
        jane.connect(port).join(signIn(jane, JANE), TestServerSocket.HOST);

        google.picked.set("sam@example.com");
        HttpResponse<String> full = callBack(start(new TestDevice()));
        assertThat(full.statusCode()).isEqualTo(200);
        assertThat(full.body()).contains("Sign-up is full for now").doesNotContain("shifting://");

        // Jane's next Mac still gets a code, to ask her devices with.
        assertThat(signIn(new TestDevice(), JANE)).isNotEmpty();
    }

    @Test
    void aCodeWorksForFiveMinutes()
            throws Exception
    {
        TestDevice mac = new TestDevice();
        String code = signIn(mac, JANE);
        clock.advance(Duration.ofMillis(Devices.SIGN_IN_LIFETIME));
        assertThat(new TestDevice().connect(port).check(code)).isNull();
        mac.connect(port).joins(code, TestServerSocket.HOST);
        assertThat(mac.closeCode()).isEqualTo(4403);
        assertThat(accounts.findByEmail(JANE)).isEmpty();
    }

    @Test
    void aKeyHashIsTheSameAsTheMacsOwn()
    {
        byte[] bytes = new byte[256];
        for (int index = 0; index < bytes.length; index++) {
            bytes[index] = (byte) index;
        }
        // The Mac's tests check the same answer for these bytes.
        assertThat(Devices.keyHash(bytes)).isEqualTo("QK_y6dLYki5Hr9RkjmlnSXFYeF-9Hahw5xECZr-USIA");
    }

    @Test
    void pagesSayWhatHappened()
            throws Exception
    {
        assertThat(get("/sign-in?key=short").statusCode()).isEqualTo(400);
        HttpResponse<String> unknown = get("/sign-in/google?state=unknown&code=4/0Ab");
        assertThat(unknown.statusCode()).isEqualTo(400);
        assertThat(unknown.body()).contains("This sign-in has ended");

        Map<String, String> cancelled = start(new TestDevice());
        HttpResponse<String> back = get("/sign-in/google?state=" + cancelled.get("state") + "&error=access_denied");
        assertThat(back.body()).contains("You’re not signed in");
        // Each sign-in comes back once.
        assertThat(get("/sign-in/google?state=" + cancelled.get("state") + "&code=4/0Ab").statusCode()).isEqualTo(400);

        // Google vouched for no email.
        assertThat(callBack(start(new TestDevice())).statusCode()).isEqualTo(502);
    }

    /** Signs in through the page as the Google account with this email, for this device's key: the code the page hands Shifting. */
    private String signIn(TestDevice device, String email)
            throws Exception
    {
        google.picked.set(email);
        HttpResponse<String> back = callBack(start(device));
        assertThat(back.statusCode()).isEqualTo(200);
        assertThat(back.headers().firstValue("Cache-Control")).hasValue("no-store");
        Matcher link = LINK.matcher(back.body());
        assertThat(link.find()).isTrue();
        return link.group(1);
    }

    /** Opens the sign-in page for this device's key, which sends the browser to Google: what it asks Google for. */
    private Map<String, String> start(TestDevice device)
            throws Exception
    {
        HttpResponse<String> started = get("/sign-in?key=" + Devices.keyHash(device.keys.getPublic().getEncoded()));
        assertThat(started.statusCode()).isEqualTo(302);
        URI google = URI.create(started.headers().firstValue("Location").orElseThrow());
        assertThat(google.getHost()).isEqualTo("accounts.google.com");
        Map<String, String> query = Arrays.stream(google.getRawQuery().split("&"))
                .map(field -> field.split("=", 2))
                .collect(toImmutableMap(field -> field[0], field -> URLDecoder.decode(field[1], UTF_8)));
        assertThat(query).containsAllEntriesOf(ImmutableMap.of(
                "client_id", CLIENT,
                "redirect_uri", "https://test.example/sign-in/google",
                "response_type", "code",
                "scope", "openid email",
                "code_challenge_method", "S256"));
        return query;
    }

    /** Google sends the browser back with a code; the verifier the server gives Google must hash to the challenge it sent. */
    private HttpResponse<String> callBack(Map<String, String> asked)
            throws Exception
    {
        HttpResponse<String> back = get("/sign-in/google?state=" + asked.get("state") + "&code=4/0Ab");
        String verifier = google.verifiers.getLast();
        assertThat(Base64.getUrlEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(US_ASCII))))
                .isEqualTo(asked.get("code_challenge"));
        assertThat(google.returnAddresses.getLast()).isEqualTo("https://test.example/sign-in/google");
        return back;
    }

    private HttpResponse<String> get(String path)
            throws Exception
    {
        return HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).build(), HttpResponse.BodyHandlers.ofString());
    }

    private static Path folder()
    {
        try {
            return Files.createTempDirectory("shifting-sign-in-test");
        }
        catch (IOException failed) {
            throw new IllegalStateException(failed);
        }
    }
}
