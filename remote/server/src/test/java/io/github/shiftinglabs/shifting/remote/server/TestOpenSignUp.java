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

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame;
import io.github.shiftinglabs.shifting.remote.protocol.GitHubUser;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Account;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.AccountDeleted;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.ActivityToken;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Chat;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Decide;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.DeleteAccount;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Envelope;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Full;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Hello;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Invitation;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Leave;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.PushFailed;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.PushToken;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Request;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.StartOver;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Taken;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Welcome;
import io.github.shiftinglabs.shifting.remote.server.SignInProvider.SignedIn;
import io.github.shiftinglabs.shifting.remote.server.TestServerSocket.TestClock;
import io.github.shiftinglabs.shifting.remote.server.chat.Chats;
import io.github.shiftinglabs.shifting.remote.server.entity.AccountEntity;
import io.github.shiftinglabs.shifting.remote.server.entity.InviteEntity;
import io.github.shiftinglabs.shifting.remote.server.entity.JoinRequestEntity;
import io.github.shiftinglabs.shifting.remote.server.entity.MacEntity;
import io.github.shiftinglabs.shifting.remote.server.repository.AccountRepository;
import io.github.shiftinglabs.shifting.remote.server.repository.InviteRepository;
import io.github.shiftinglabs.shifting.remote.server.repository.JoinRequestRepository;
import io.github.shiftinglabs.shifting.remote.server.repository.MacRepository;
import io.github.shiftinglabs.shifting.remote.server.repository.MemberRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.URLDecoder;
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
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableMap.toImmutableMap;
import static io.github.shiftinglabs.shifting.remote.server.TestServerSocket.await;
import static java.nio.charset.StandardCharsets.US_ASCII;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "shifting.server.host=" + TestServerSocket.HOST,
        "shifting.server.admin=" + TestServerSocket.ADMIN,
        "shifting.server.behind-proxy=true",
        "shifting.server.signup=open",
        "shifting.server.max-accounts=2",
        "shifting.server.messages-per-minute=" + TestOpenSignUp.MESSAGES,
        "shifting.server.megabytes-per-minute=1",
        "shifting.server.google-client-id=google-client",
        "shifting.server.google-client-secret=secret",
        "shifting.server.github-client-id=github-client",
        "shifting.server.github-client-secret=secret",
        "shifting.server.tick=100"})
class TestOpenSignUp
{
    static final int MESSAGES = 40;
    private static final String JANE = "jane@example.com";
    private static final String SAM = "sam@example.com";
    private static final Pattern LINK = Pattern.compile("shifting://join\\?server=test\\.example&amp;invite=([A-Z2-9-]{19})");
    private static final Path DATA = folder();

    @LocalServerPort
    private int port;
    @Autowired
    private Devices devices;
    @Autowired
    private Commands commands;
    @Autowired
    private Chats chats;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private StandInGoogle google;
    @Autowired
    private TestClock clock;
    @Autowired
    private AccountRepository accounts;
    @Autowired
    private MacRepository macs;
    @Autowired
    private MemberRepository members;
    @Autowired
    private InviteRepository invites;
    @Autowired
    private JoinRequestRepository requests;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry)
    {
        registry.add("SHIFTING_SERVER_DATA", DATA::toString);
    }

    /** Google, as far as this server sees it: the account a person picks, by its email, and the verifiers the server sends back with codes. */
    static final class StandInGoogle
            extends GoogleSignIn
    {
        final AtomicReference<String> picked = new AtomicReference<>();
        /** Who that person is on GitHub, for a server that asks. */
        final AtomicReference<GitHubUser> onGitHub = new AtomicReference<>();
        final List<String> verifiers = new CopyOnWriteArrayList<>();
        final List<String> returnAddresses = new CopyOnWriteArrayList<>();

        StandInGoogle(RemoteServerProperties properties, Clock clock)
        {
            super(properties, clock);
        }

        @Override
        public Optional<SignedIn> signedIn(String code, String verifier, String returnAddress)
        {
            verifiers.add(verifier);
            returnAddresses.add(returnAddress);
            return Optional.ofNullable(picked.get()).map(email -> new SignedIn("google:" + email, email, Optional.empty()));
        }
    }

    @TestConfiguration
    static class StandIns
    {
        /** GitHub, where a person picks the same email as at Google. */
        @Bean
        @Primary
        GitHubSignIn standInGitHub(RemoteServerProperties properties, StandInGoogle google)
        {
            return new GitHubSignIn(properties)
            {
                @Override
                public Optional<SignedIn> signedIn(String code, String verifier, String returnAddress)
                {
                    Optional<GitHubUser> user = Optional.ofNullable(google.onGitHub.get());
                    return google.signedIn(code, verifier, returnAddress)
                            .map(person -> new SignedIn("github:" + user.map(found -> "" + found.id()).orElse(person.email()), person.email(), user));
                }

                @Override
                public Optional<GitHubUser> user(String code, String verifier, String returnAddress)
                {
                    return Optional.ofNullable(google.onGitHub.get());
                }
            };
        }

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
        tables().forEach(table -> jdbc.update("DELETE FROM " + table));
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

        // The same email is the same person, whoever they sign in with.
        TestDevice second = new TestDevice();
        String code = signIn(second, "github", "JANE@example.com");
        Invitation invitation = (Invitation) new TestDevice().connect(port).check(code);
        assertThat(invitation.nextDevice()).isTrue();
        TestDevice early = second.twin().connect(port);
        early.joins(code, TestServerSocket.HOST);
        assertThat(early.closeCode()).isEqualTo(4403);

        // Without a sign-in of its own, or for another email than it signed in with, a device never shows on the person's screens.
        TestDevice stranger = new TestDevice().connect(port);
        stranger.asks(JANE, true, TestServerSocket.HOST);
        assertThat(stranger.closeCode()).isEqualTo(4403);
        TestDevice catcher = new TestDevice().connect(port);
        catcher.asks(JANE, code, TestServerSocket.HOST);
        assertThat(catcher.closeCode()).isEqualTo(4403);
        TestDevice other = new TestDevice();
        String sams = signIn(other, SAM);
        other.connect(port).asks(JANE, sams, TestServerSocket.HOST);
        assertThat(other.closeCode()).isEqualTo(4403);

        second.connect(port).asks(JANE, code, TestServerSocket.HOST);
        assertThat(((Request) second.next()).state()).isEqualTo(Request.State.WAITING);
        assertThat(first.account(account -> !account.waiting().isEmpty()).waiting()).extracting(Account.Waiting::deviceId).containsExactly(second.id);

        // Back from a drop it waits on the same request; turned down, it needs a new sign-in to ask again.
        TestDevice back = second.twin().connect(port);
        assertThat(((Request) back.ask(JANE, false, TestServerSocket.HOST)).state()).isEqualTo(Request.State.WAITING);
        first.send(new Decide(second.id, Decide.Choice.DECLINE, Optional.empty()));
        assertThat(back.next()).isEqualTo(Request.declined(Optional.of("Studio Mac")));
        TestDevice again = second.twin().connect(port);
        again.asks(JANE, code, TestServerSocket.HOST);
        assertThat(again.closeCode()).isEqualTo(4403);
        TestDevice signedIn = second.twin();
        String fresh = signIn(signedIn, JANE);
        signedIn.connect(port).asks(JANE, fresh, TestServerSocket.HOST);
        assertThat(((Request) signedIn.next()).state()).isEqualTo(Request.State.WAITING);
        first.send(first.approve(second, TestDevice.name(JANE), first.id, System.currentTimeMillis()));
        assertThat(signedIn.next()).isInstanceOf(Welcome.class);
    }

    @Test
    void anAccountHasTenDevicesAtMost()
            throws Exception
    {
        TestDevice mac = signedUp(JANE);
        long now = System.currentTimeMillis();
        TestDevice phone = new TestDevice();
        mac.send(mac.member(phone, now));
        await(() -> devices.admitted(phone.id).isPresent());
        String accountId = accounts.findByEmail(JANE).orElseThrow().getId();
        for (int index = 2; index < Devices.MOST_DEVICES - 1; index++) {
            macs.save(new MacEntity(UUID.randomUUID(), new TestDevice().keys.getPublic().getEncoded(), "Mac " + index, Account.Device.Kind.MAC, accountId, now));
        }
        // Two more ask while there's room for one.
        TestDevice tenth = asking(JANE);
        TestDevice eleventh = asking(JANE);
        mac.send(mac.approve(tenth, TestDevice.name(JANE), mac.id, now));
        assertThat(tenth.next()).isInstanceOf(Welcome.class);
        mac.send(mac.approve(eleventh, TestDevice.name(JANE), mac.id, now));
        TestDevice latePhone = new TestDevice();
        mac.send(mac.member(latePhone, now));
        // Its own phone's note is still renewed.
        mac.send(mac.member(phone, now + 1));
        await(() -> members.findByPhoneIdAndExpiresAtGreaterThan(phone.id.toString(), now + 86_400_000).size() == 1);
        assertThat(devices.admitted(eleventh.id)).isEmpty();
        assertThat(devices.admitted(latePhone.id)).isEmpty();

        // Each device hears how many there may be, so it says why it can't let the next one in; that one still signs in and asks.
        assertThat(mac.account(account -> account.devices().size() == Devices.MOST_DEVICES).mostDevices()).hasValue(Devices.MOST_DEVICES);
        assertThat(signIn(new TestDevice(), JANE)).isNotEmpty();
    }

    @Test
    void startingOverLeavesTheAccountWithTheDeviceThatWaited()
            throws Exception
    {
        long now = System.currentTimeMillis();
        TestDevice mac = signedUp(JANE);
        String accountId = accounts.findByEmail(JANE).orElseThrow().getId();
        TestDevice second = asking(JANE);
        mac.send(mac.approve(second, TestDevice.name(JANE), mac.id, now));
        assertThat(second.next()).isInstanceOf(Welcome.class);
        TestDevice phone = phoneOf(mac);
        phone.connect(port).greet(TestServerSocket.HOST);
        phone.send(new PushToken(new byte[] {1, 2, 3}, "topic", PushToken.Environment.DEVELOPMENT));
        phone.send(phone.sealingKey(now));
        await(() -> rows().keySet().containsAll(ImmutableSet.of("push_token", "sealing_key")));

        // Signed in to ask, it hears which devices can let it in.
        TestDevice next = new TestDevice();
        next.connect(port).asks(JANE, code(next, JANE), TestServerSocket.HOST);
        assertThat(((Request) next.next()).devices()).contains(ImmutableList.of("Studio Mac", TestDevice.name(JANE), "iPhone"));

        next.send(new StartOver());
        assertThat(next.next()).isInstanceOf(Welcome.class);
        Account account = next.account(any -> true);
        assertThat(account.rootId()).isEqualTo(next.id);
        assertThat(account.devices()).extracting(Account.Device::deviceId).containsExactly(next.id);
        assertThat(account.entries()).isEmpty();
        assertThat(accounts.findByEmail(JANE).orElseThrow().getId()).isEqualTo(accountId);

        // The others are cut off at once, and each Mac hears why.
        for (TestDevice lost : ImmutableList.of(mac, second)) {
            assertThat(lost.closeCode()).isEqualTo(4403);
            assertThat(lost.log.getLast()).isEqualTo(Request.answered(Request.State.REMOVED));
        }
        assertThat(phone.closeCode()).isEqualTo(4403);
        assertThat(rows()).doesNotContainKeys("push_token", "sealing_key", "member", "account_entry");
        // One of their phones that turns up again gets in with the new Mac's note.
        next.send(next.member(phone, now));
        await(() -> devices.admitted(phone.id).isPresent());
        assertThat(phone.twin().connect(port).greet(TestServerSocket.HOST)).isInstanceOf(Welcome.class);
    }

    @Test
    void onlyADeviceThatSignedInStartsOverAndNeverAnAdminsOrABlockedAccount()
            throws Exception
    {
        // With an admin's email anyone could become an admin, so theirs needs the setup line.
        TestDevice admin = new TestDevice();
        admin.connect(port).join(devices.setupCode(), TestServerSocket.HOST);
        TestDevice second = new TestDevice();
        second.connect(port).asks(TestServerSocket.ADMIN, code(second, TestServerSocket.ADMIN), TestServerSocket.HOST);
        assertThat(((Request) second.next()).devices()).isEmpty();
        assertStartsNothingOver(second, admin);

        TestDevice jane = signedUp(JANE);
        // It asked before anyone could sign up here, so nothing says it's Jane's.
        TestDevice stranger = new TestDevice();
        long now = System.currentTimeMillis();
        requests.save(JoinRequestEntity.waiting(stranger.id, stranger.keys.getPublic().getEncoded(), JANE, "Mac", Account.Device.Kind.MAC, now, now + 86_400_000,
                Optional.empty(), Optional.empty()));
        assertThat(stranger.connect(port).ask(JANE, false, TestServerSocket.HOST)).isEqualTo(Request.waiting(now + 86_400_000, Optional.empty()));
        assertStartsNothingOver(stranger, jane);

        TestDevice waiting = asking(JANE);
        run(0, "suspend", JANE);
        assertThat(jane.closeCode()).isEqualTo(4423);
        assertStartsNothingOver(waiting, jane);
    }

    /** Asking to start over does nothing: this Mac isn't let in, and that one is still in its account. */
    private void assertStartsNothingOver(TestDevice waiting, TestDevice still)
            throws Exception
    {
        waiting.send(new StartOver());
        // Read after it, on the same connection.
        waiting.send(new Leave());
        assertThat(waiting.closeCode()).isEqualTo(1000);
        assertThat(waiting.log).noneMatch(Welcome.class::isInstance);
        assertThat(macs.findById(still.id.toString())).isPresent();
    }

    @Test
    void aDeviceThatFloodsIsSlowedThenPausedAndOthersNoticeNothing()
            throws Exception
    {
        startOf(Duration.ofMinutes(1));
        TestDevice loud = signedUp(JANE);
        TestDevice loudPhone = phoneOf(loud);
        TestDevice quiet = signedUp(SAM);
        TestDevice quietPhone = phoneOf(quiet);

        // Over its messages for the minute, each goes by iCloud, as for a full mailbox; the phone's note was its first.
        for (int index = 1; index < MESSAGES; index++) {
            loud.send(loud.envelope(UUID.randomUUID(), loudPhone, new byte[] {1}));
            assertThat(loud.next()).isInstanceOf(Taken.class);
        }
        UUID over = UUID.randomUUID();
        loud.send(loud.envelope(over, loudPhone, new byte[] {1}));
        assertThat(loud.next()).isEqualTo(new Full(over));
        UUID alert = UUID.randomUUID();
        loud.send(loud.alert(alert, loudPhone, new byte[] {1}));
        assertThat(loud.next()).isEqualTo(new PushFailed(alert));

        // At twice that it's cut off, and stays out for ten minutes, while everyone else goes on.
        for (int index = MESSAGES + 2; index <= 2 * MESSAGES; index++) {
            loud.send(loud.envelope(UUID.randomUUID(), loudPhone, new byte[] {1}));
        }
        assertThat(loud.closeCode()).isEqualTo(1013);
        TestDevice back = loud.twin().connect(port);
        back.send(new Hello(back.hello(TestServerSocket.HOST)));
        assertThat(back.closeCode()).isEqualTo(1013);
        UUID fine = UUID.randomUUID();
        quiet.send(quiet.envelope(fine, quietPhone, new byte[] {1}));
        assertThat(quiet.next()).isEqualTo(new Taken(fine));

        // A few messages may be as much as many.
        TestDevice heavy = quietPhone.connect(port);
        heavy.greet(TestServerSocket.HOST);
        assertThat(((Envelope) heavy.next()).id()).isEqualTo(fine);
        for (int index = 0; index < 2; index++) {
            heavy.send(heavy.envelope(UUID.randomUUID(), quiet, new byte[600_000]));
        }
        assertThat(heavy.next()).isInstanceOf(Taken.class);
        assertThat(heavy.next()).isInstanceOf(Full.class);

        clock.advance(Limits.PAUSE.plusSeconds(1));
        assertThat(loud.twin().connect(port).greet(TestServerSocket.HOST)).isInstanceOf(Welcome.class);
    }

    @Test
    void anAccountsDevicesTogetherMaySendThreeTimesWhatOneMay()
            throws Exception
    {
        startOf(Duration.ofMinutes(1));
        TestDevice mac = signedUp(JANE);
        for (int index = 1; index <= 4; index++) {
            TestDevice phone = phoneOf(mac).connect(port);
            phone.greet(TestServerSocket.HOST);
            // Each stays within what one may send, but three of them and the Mac's notes for them use up what the account may.
            for (int sent = 1; sent < MESSAGES; sent++) {
                phone.send(phone.envelope(UUID.randomUUID(), mac, new byte[] {1}));
                assertThat(phone.next()).isInstanceOf(index < 4 ? Taken.class : Full.class);
            }
        }
    }

    @Test
    void aDeviceThatComesBackInALoopOrForTheSameAgainAndAgainIsPaused()
            throws Exception
    {
        startOf(Duration.ofMinutes(1));
        TestDevice mac = signedUp(JANE);
        for (int index = 1; index < Limits.RETURNS_A_MINUTE; index++) {
            mac.twin().connect(port).greet(TestServerSocket.HOST);
        }
        TestDevice again = mac.twin().connect(port);
        again.send(new Hello(again.hello(TestServerSocket.HOST)));
        assertThat(again.closeCode()).isEqualTo(1013);

        // Never confirming what it gets, a device gets it again each time, up to twice what it may send.
        TestDevice sam = signedUp(SAM);
        TestDevice phone = phoneOf(sam);
        sam.send(sam.envelope(UUID.randomUUID(), phone, new byte[700_000]));
        assertThat(sam.next()).isInstanceOf(Taken.class);
        for (int index = 0; index < 2; index++) {
            TestDevice back = phone.twin().connect(port);
            back.greet(TestServerSocket.HOST);
            back.caughtUp();
        }
        TestDevice greedy = phone.twin().connect(port);
        greedy.greet(TestServerSocket.HOST);
        assertThat(greedy.closeCode()).isEqualTo(1013);
    }

    @Test
    void oneAddressMayTryOnlySoOften()
            throws Exception
    {
        startOf(Duration.ofHours(1));
        // Devices this server knows don't count, however often they come back.
        TestDevice mac = signedUp(JANE);
        for (int index = 0; index < 5; index++) {
            mac.twin().connect(port, "2001:db8:1:2::" + index).greet(TestServerSocket.HOST);
        }
        for (int index = 0; index < Limits.STRANGERS_A_MINUTE; index++) {
            new TestDevice().connect(port, "2001:db8:1:2::" + Integer.toHexString(index)).close();
        }
        // One customer has the whole /64, and the next one has its own.
        assertThat(new TestDevice().refused(port, "2001:db8:1:2:3::1")).isEqualTo(429);
        new TestDevice().connect(port, "2001:db8:1:3::1");
        clock.advance(Duration.ofMinutes(1));
        new TestDevice().connect(port, "2001:db8:1:2::1");

        String page = page(mac) + "&with=google";
        for (int index = 0; index < Limits.SIGN_INS_AN_HOUR; index++) {
            assertThat(get(page, "10.0.0.1, 203.0.113.7").statusCode()).isEqualTo(302);
        }
        HttpResponse<String> refused = get(page, "10.0.0.2, 203.0.113.7");
        assertThat(refused.statusCode()).isEqualTo(429);
        assertThat(refused.body()).contains("Too many sign-ins from your network");
        assertThat(get(page, "203.0.113.8").statusCode()).isEqualTo(302);
        // Looking at the page starts nothing, so it isn't counted.
        assertThat(get(page(mac), "10.0.0.2, 203.0.113.7").statusCode()).isEqualTo(200);
    }

    @Test
    void nobodyChatsWhereStrangersSignUp()
            throws Exception
    {
        TestDevice mac = signedUp(JANE).twin().speaksChat().connect(port);
        assertThat(mac.greet(TestServerSocket.HOST).features()).isEmpty();
        mac.send(new Chat(new ChatFrame.Repositories(ImmutableList.of("example/harbor"))));
        assertThat(mac.closeCode()).isEqualTo(4400);
    }

    @Test
    void deletingAnAccountLeavesNothingOfIt()
            throws Exception
    {
        TestDevice sam = signedUp(SAM);
        TestDevice samPhone = phoneOf(sam);
        sam.send(sam.envelope(UUID.randomUUID(), samPhone, new byte[] {1}));
        assertThat(sam.next()).isInstanceOf(Taken.class);
        await(() -> !rows().isEmpty());
        Map<String, List<Map<String, Object>>> before = rows();

        // Everything the server keeps about a person: devices, keys, tokens, requests, invites, waiting messages and chat.
        TestDevice jane = signedUp(JANE);
        long now = System.currentTimeMillis();
        TestDevice second = asking(JANE);
        jane.send(jane.approve(second, TestDevice.name(JANE), jane.id, now));
        assertThat(second.next()).isInstanceOf(Welcome.class);
        TestDevice phone = phoneOf(jane);
        phone.connect(port).greet(TestServerSocket.HOST);
        phone.send(new PushToken(new byte[] {1, 2, 3}, "topic", PushToken.Environment.DEVELOPMENT));
        phone.send(new ActivityToken(UUID.randomUUID(), new byte[] {4, 5, 6}, "topic", PushToken.Environment.DEVELOPMENT));
        phone.send(phone.sealingKey(now));
        jane.send(jane.sealingKey(now));
        TestDevice removed = asking(JANE);
        jane.send(jane.approve(removed, TestDevice.name(JANE), jane.id, now));
        assertThat(removed.next()).isInstanceOf(Welcome.class);
        jane.send(new Decide(removed.id, Decide.Choice.REMOVE, Optional.empty()));
        assertThat(removed.closeCode()).isEqualTo(4403);
        asking(JANE);
        TestDevice lostPhone = phoneOf(jane);
        jane.send(jane.envelope(UUID.randomUUID(), lostPhone, new byte[] {1}));
        invites.save(new InviteEntity("used", JANE, Optional.empty(), Optional.empty(), now, now + 1));
        accounts.findByEmail(JANE).ifPresent(account -> {
            account.github(new GitHubUser(1002, "jane-example"));
            accounts.save(account);
        });
        chats.handle(accounts.findByEmail(JANE).orElseThrow().getId(), new ChatFrame.Repositories(ImmutableList.of("example/harbor")));
        await(() -> rows().keySet().containsAll(ImmutableSet.of(
                "push_token", "activity_token", "sealing_key", "join_request", "waiting_envelope", "account_entry", "invite", "chat_person")));

        // The pass after a change finds the account gone, and still this Mac hears that it's deleted.
        jane.send(jane.sealingKey(now + 1));
        jane.send(new DeleteAccount());
        assertThat(jane.closeCode()).isEqualTo(1000);
        assertThat(jane.log.getLast()).isEqualTo(new AccountDeleted());
        assertThat(second.closeCode()).isEqualTo(4403);
        assertThat(phone.closeCode()).isEqualTo(4403);
        assertThat(rows()).isEqualTo(before);

        // Nor does it stay readable in the database's files, once the next pass is over.
        assertThat(files()).contains(JANE);
        clock.advance(Duration.ofMinutes(1));
        await(() -> !files().contains(JANE) && !files().contains(TestDevice.name(JANE)));
        assertThat(files()).contains(SAM);

        // Coming back, a device of theirs isn't let in and hears nothing about whose it was; the person may sign up again.
        TestDevice back = second.twin().connect(port);
        back.send(new Hello(back.hello(TestServerSocket.HOST)));
        assertThat(back.closeCode()).isEqualTo(4403);
        assertThat(back.log).noneMatch(Request.class::isInstance);
        assertThat(signedUp(JANE).account(any -> true).devices()).hasSize(1);
    }

    @Test
    void theLastAdminsAccountStaysAndTheOthersDevicesDontNotice()
            throws Exception
    {
        TestDevice admin = new TestDevice();
        admin.connect(port).join(devices.setupCode(), TestServerSocket.HOST);
        admin.send(new DeleteAccount());
        TestDevice phone = phoneOf(admin);
        admin.send(admin.envelope(UUID.randomUUID(), phone, new byte[] {1}));
        assertThat(admin.next()).isInstanceOf(Taken.class);
        assertThat(accounts.findByEmail(TestServerSocket.ADMIN)).isPresent();
    }

    @Test
    void aSignInNeverMakesAnAdmin()
            throws Exception
    {
        TestDevice admin = new TestDevice();
        admin.connect(port).join(devices.setupCode(), TestServerSocket.HOST);
        assertThat(accounts.findByEmail(TestServerSocket.ADMIN).orElseThrow().isAdmin()).isTrue();
        admin.send(new Leave());
        assertThat(admin.closeCode()).isEqualTo(1000);

        // With no device left there, an email is all it takes to come back, so it comes back as anyone's account.
        TestDevice mac = signedUp(TestServerSocket.ADMIN);
        assertThat(devices.admitted(mac.id).orElseThrow().admin()).isFalse();
        assertThat(devices.hasAdmin()).isFalse();

        new TestDevice().connect(port).join(devices.setupCode(), TestServerSocket.HOST);
        assertThat(accounts.findByEmail(TestServerSocket.ADMIN).orElseThrow().isAdmin()).isTrue();
    }

    @Test
    void aSuspendedPersonIsOutUntilUnsuspended()
            throws Exception
    {
        TestDevice jane = signedUp(JANE);
        TestDevice phone = phoneOf(jane);
        phone.connect(port).greet(TestServerSocket.HOST);

        // As from the server's terminal, beside the running server.
        assertThat(run(0, "suspend", "Jane@Example.com")).startsWith("Suspended");
        assertThat(jane.closeCode()).isEqualTo(4423);
        assertThat(phone.closeCode()).isEqualTo(4423);
        TestDevice back = jane.twin().connect(port);
        back.send(new Hello(back.hello(TestServerSocket.HOST)));
        assertThat(back.closeCode()).isEqualTo(4423);
        // Only the device itself hears why.
        TestDevice impostor = jane.impostor().connect(port);
        impostor.send(new Hello(impostor.hello(TestServerSocket.HOST)));
        assertThat(impostor.closeCode()).isEqualTo(4401);
        google.picked.set(JANE);
        assertThat(callBack(start(new TestDevice(), "google")).body()).contains("This account is blocked").doesNotContain("shifting://");
        assertThat(run(0, "people")).contains(JANE + "  suspended");

        assertThat(run(0, "unsuspend", JANE)).startsWith("Unsuspended");
        assertThat(jane.twin().connect(port).greet(TestServerSocket.HOST)).isInstanceOf(Welcome.class);

        assertThat(run(1, "suspend", SAM)).startsWith("Nobody suspended");
        assertThat(run(1, "unsuspend", SAM)).startsWith("No sam@example.com");
        assertThat(run(2, "suspend")).startsWith("Usage");
        assertThat(run(2, "suspned", JANE)).startsWith("Usage");
        new TestDevice().connect(port).join(devices.setupCode(), TestServerSocket.HOST);
        assertThat(run(1, "suspend", TestServerSocket.ADMIN)).startsWith("Nobody suspended");
    }

    @Test
    void fullSignUpLetsInOnlyPeopleWithAccounts()
            throws Exception
    {
        new TestDevice().connect(port).join(devices.setupCode(), TestServerSocket.HOST);
        TestDevice jane = new TestDevice();
        jane.connect(port).join(signIn(jane, JANE), TestServerSocket.HOST);

        google.picked.set("sam@example.com");
        HttpResponse<String> full = callBack(start(new TestDevice(), "google"));
        assertThat(full.statusCode()).isEqualTo(200);
        assertThat(full.body()).contains("Sign-up is full for now").doesNotContain("shifting://");

        // Jane's next Mac still gets a code, to ask her devices with.
        assertThat(signIn(new TestDevice(), JANE)).isNotEmpty();
    }

    @Test
    void aPageStandsAloneAndNoneReadsAFile()
            throws Exception
    {
        assertThat(get(page(new TestDevice())).headers().map())
                .containsEntry("content-security-policy", ImmutableList.of("default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; img-src data:; "
                        + "form-action 'self'; base-uri 'none'; frame-ancestors 'none'"))
                .containsEntry("x-content-type-options", ImmutableList.of("nosniff"));

        // A server that reads files would stumble over this one, which has no parts; this one only finds no such page.
        HttpRequest file = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/no-such-page")).header("Content-Type", "multipart/form-data")
                .POST(HttpRequest.BodyPublishers.ofString("a file")).build();
        assertThat(TestDevice.CLIENT.send(file, HttpResponse.BodyHandlers.discarding()).statusCode()).isEqualTo(404);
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
        // A link that was cut, and one that's over.
        for (String path : ImmutableList.of("/sign-in", "/sign-in?key=short", "/sign-in/google", "/sign-in/google?state=unknown&code=4/0Ab")) {
            HttpResponse<String> ended = get(path);
            assertThat(ended.statusCode()).isEqualTo(400);
            assertThat(ended.body()).contains("<title>This sign-in has ended</title>", "Go back to Shifting and choose Sign in again.");
        }

        TestDevice mac = new TestDevice();
        HttpResponse<String> choice = get(page(mac));
        assertThat(choice.statusCode()).isEqualTo(200);
        assertThat(choice.body()).contains("<title>Sign in to test.example</title>", "New here? Either one makes your account.")
                .doesNotContain("class=\"tile", "What we keep about you");
        assertThat(get(page(mac) + "&with=elsewhere").body()).isEqualTo(choice.body());
        assertThat(get("/sign-in/elsewhere?state=unknown&code=4/0Ab").statusCode()).isEqualTo(404);
        assertThat(get("/invite/ABCD-EFGH-JKLM-NPQR").statusCode()).isEqualTo(404);

        String again = "href=\"" + page(mac) + "\">Try again</a>";
        Map<String, String> cancelled = start(mac, "google");
        HttpResponse<String> back = get("/sign-in/google?state=" + cancelled.get("state") + "&error=access_denied");
        assertThat(back.body()).contains("You’re not signed in", again);
        // Each sign-in comes back once, and only from where it was sent.
        assertThat(get("/sign-in/google?state=" + cancelled.get("state") + "&code=4/0Ab").statusCode()).isEqualTo(400);
        assertThat(get("/sign-in/github?state=" + start(mac, "google").get("state") + "&code=4/0Ab").statusCode()).isEqualTo(400);

        // Nobody vouched for an email.
        HttpResponse<String> unconfirmed = callBack(start(mac, "google"));
        assertThat(unconfirmed.statusCode()).isEqualTo(502);
        assertThat(unconfirmed.body()).contains("Google didn’t confirm your email", "choose another Google account", again);
        assertThat(callBack(start(mac, "github")).body()).contains("GitHub didn’t confirm your email", "primary email is verified on GitHub", again);

        // An email can hold what HTML can't.
        google.picked.set("jane&o'hara@example.com");
        assertThat(callBack(start(mac, "google")).body()).contains("As jane&amp;o&#39;hara@example.com. Shifting opens by itself").doesNotContain("jane&o'hara");
    }

    /** Moves the clock to the next minute or hour, so a test's counts all land in one. */
    private void startOf(Duration stretch)
    {
        clock.advance(Duration.ofMillis(stretch.toMillis() - clock.millis() % stretch.toMillis()));
    }

    /** Someone new on this Mac, signed in and joined. */
    private TestDevice signedUp(String email)
            throws Exception
    {
        TestDevice mac = new TestDevice();
        mac.connect(port).join(code(mac, email), TestServerSocket.HOST);
        return mac;
    }

    /** A person's next Mac, signed in and waiting for one of their devices to approve it. */
    private TestDevice asking(String email)
            throws Exception
    {
        TestDevice mac = new TestDevice();
        mac.connect(port).asks(email, code(mac, email), TestServerSocket.HOST);
        assertThat(((Request) mac.next()).state()).isEqualTo(Request.State.WAITING);
        return mac;
    }

    /** A phone its Mac's note lets in, not connected yet. */
    private TestDevice phoneOf(TestDevice mac)
            throws Exception
    {
        TestDevice phone = new TestDevice();
        mac.send(mac.member(phone, System.currentTimeMillis()));
        await(() -> devices.admitted(phone.id).isPresent());
        return phone;
    }

    /** What signing in with this email gives this device, without the pages. */
    private String code(TestDevice device, String email)
    {
        SignedIn person = new SignedIn("google:" + email, email, Optional.empty());
        return ((Devices.Code) devices.signIn(person, Devices.keyHash(device.keys.getPublic().getEncoded()), Optional.empty())).code();
    }

    private String run(int status, String... arguments)
    {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        assertThat(commands.run(arguments, new PrintStream(out, true, UTF_8))).isEqualTo(status);
        TestServerSocket.writtenElsewhere(DATA);
        return out.toString(UTF_8);
    }

    private List<String> tables()
    {
        return jdbc.queryForList("SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%'", String.class);
    }

    /** Every row of every table that has some: whatever the server comes to keep, a deletion must clear. */
    private Map<String, List<Map<String, Object>>> rows()
    {
        return tables().stream()
                .map(table -> Map.entry(table, jdbc.queryForList("SELECT * FROM " + table).stream().map(TestOpenSignUp::readable).collect(toImmutableList())))
                .filter(table -> !table.getValue().isEmpty())
                .collect(toImmutableMap(Map.Entry::getKey, Map.Entry::getValue));
    }

    /** All of the database and the log beside it as text, deleted rows that are still in there too. */
    private static String files()
    {
        try {
            return new String(Files.readAllBytes(DATA.resolve("server.db")), UTF_8) + new String(Files.readAllBytes(DATA.resolve("server.db-wal")), UTF_8);
        }
        catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Bytes as text, so equal rows compare equal. */
    private static Map<String, Object> readable(Map<String, Object> row)
    {
        return row.entrySet().stream().filter(column -> column.getValue() != null).collect(toImmutableMap(Map.Entry::getKey,
                column -> column.getValue() instanceof byte[] bytes ? Base64.getEncoder().encodeToString(bytes) : column.getValue()));
    }

    private String signIn(TestDevice device, String email)
            throws Exception
    {
        return signIn(device, "google", email);
    }

    /** Signs in through the page with the account there that has this email, for this device's key: the code the page hands Shifting. */
    private String signIn(TestDevice device, String with, String email)
            throws Exception
    {
        google.picked.set(email);
        HttpResponse<String> back = callBack(start(device, with));
        assertThat(back.statusCode()).isEqualTo(200);
        assertThat(back.headers().firstValue("Cache-Control")).hasValue("no-store, no-transform");
        Matcher link = LINK.matcher(back.body());
        assertThat(link.find()).isTrue();
        return link.group(1);
    }

    /** The page to sign in on for this device's key. */
    private static String page(TestDevice device)
    {
        return "/sign-in?key=" + Devices.keyHash(device.keys.getPublic().getEncoded());
    }

    /** Opens the page and picks whom to sign in with, which sends the browser there: what it asks them for. */
    private Map<String, String> start(TestDevice device, String with)
            throws Exception
    {
        assertThat(get(page(device)).body()).contains("href=\"" + page(device) + "&amp;with=" + with + "\"");
        HttpResponse<String> started = get(page(device) + "&with=" + with);
        assertThat(started.statusCode()).isEqualTo(302);
        String there = started.headers().firstValue("Location").orElseThrow();
        assertThat(there).startsWith(with.equals("google") ? "https://accounts.google.com/o/oauth2/v2/auth?" : "https://github.com/login/oauth/authorize?");
        Map<String, String> query = Arrays.stream(URI.create(there).getRawQuery().split("&"))
                .map(field -> field.split("=", 2))
                .collect(toImmutableMap(field -> field[0], field -> URLDecoder.decode(field[1], UTF_8)));
        assertThat(query).containsAllEntriesOf(ImmutableMap.of(
                "client_id", with + "-client",
                "redirect_uri", "https://test.example/sign-in/" + with,
                "response_type", "code",
                "scope", with.equals("google") ? "openid email" : "user:email",
                "code_challenge_method", "S256"));
        return query;
    }

    /** The browser comes back with a code; the verifier the server gives with it must hash to the challenge it sent. */
    private HttpResponse<String> callBack(Map<String, String> asked)
            throws Exception
    {
        HttpResponse<String> back = get(URI.create(asked.get("redirect_uri")).getPath() + "?state=" + asked.get("state") + "&code=4/0Ab");
        String verifier = google.verifiers.getLast();
        assertThat(Base64.getUrlEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(US_ASCII))))
                .isEqualTo(asked.get("code_challenge"));
        assertThat(google.returnAddresses.getLast()).isEqualTo(asked.get("redirect_uri"));
        return back;
    }

    private HttpResponse<String> get(String path)
            throws Exception
    {
        return get(path, "198.51.100." + (1 + ThreadLocalRandom.current().nextInt(250)));
    }

    /** As the proxy forwards it, from this address. */
    private HttpResponse<String> get(String path, String address)
            throws Exception
    {
        return TestDevice.CLIENT.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).header("X-Forwarded-For", address).build(),
                HttpResponse.BodyHandlers.ofString());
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
