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
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.Privacy;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.Report.Reason;
import io.github.shiftinglabs.shifting.remote.protocol.GitHubUser;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Account;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.ActivityToken;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Change;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Changes;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.ChangesAsked;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Chat;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.ConnectGitHub;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Decide;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.DeleteAccount;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Envelope;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Exchange;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Full;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.GitHubConnected;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Hello;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Leave;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Manage;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Paired;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Presence;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.PushToken;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Request;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Revoke;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Taken;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Welcome;
import io.github.shiftinglabs.shifting.remote.protocol.ServerMember;
import io.github.shiftinglabs.shifting.remote.protocol.SignedPayload;
import io.github.shiftinglabs.shifting.remote.server.SignInProvider.SignedIn;
import io.github.shiftinglabs.shifting.remote.server.TestServerSocket.TestClock;
import io.github.shiftinglabs.shifting.remote.server.chat.Chats;
import io.github.shiftinglabs.shifting.remote.server.entity.AccountEntity;
import io.github.shiftinglabs.shifting.remote.server.entity.BookChangeEntity;
import io.github.shiftinglabs.shifting.remote.server.entity.MacEntity;
import io.github.shiftinglabs.shifting.remote.server.entity.RemovalEntity;
import io.github.shiftinglabs.shifting.remote.server.repository.AccountRepository;
import io.github.shiftinglabs.shifting.remote.server.repository.ActivityTokenRepository;
import io.github.shiftinglabs.shifting.remote.server.repository.BookChangeRepository;
import io.github.shiftinglabs.shifting.remote.server.repository.KnownDeviceRepository;
import io.github.shiftinglabs.shifting.remote.server.repository.MacRepository;
import io.github.shiftinglabs.shifting.remote.server.repository.MemberRepository;
import io.github.shiftinglabs.shifting.remote.server.repository.PushTokenRepository;
import io.github.shiftinglabs.shifting.remote.server.repository.RemovalRepository;
import io.github.shiftinglabs.shifting.remote.server.repository.SealingKeyRepository;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.Limit;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.lang.management.ManagementFactory;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.interfaces.ECPublicKey;
import java.sql.Connection;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static java.nio.charset.StandardCharsets.ISO_8859_1;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** What someone may try who speaks the protocol by hand: none of it reaches another person's devices, or keeps the server from them. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "shifting.server.host=" + TestServerSocket.HOST,
        "shifting.server.admin=" + TestServerSocket.ADMIN,
        "shifting.server.behind-proxy=true",
        "shifting.server.signup=code",
        "shifting.server.google-client-id=google-client",
        "shifting.server.google-client-secret=secret",
        "shifting.server.tick=100"})
@Import(TestOpenSignUp.StandIns.class)
class TestHostileDevices
{
    private static final String JANE = "jane@example.com";
    private static final String SAM = "sam@example.com";
    private static final String KIM = "kim@example.com";
    private static final Path DATA = folder();

    @LocalServerPort
    private int port;
    @Autowired
    private Devices devices;
    @Autowired
    private AccountRepository accounts;
    @Autowired
    private MacRepository macs;
    @Autowired
    private MemberRepository members;
    @Autowired
    private RemovalRepository removals;
    @Autowired
    private KnownDeviceRepository knownDevices;
    @Autowired
    private BookChangeRepository changes;
    @Autowired
    private SealingKeyRepository sealingKeys;
    @Autowired
    private PushTokenRepository pushTokens;
    @Autowired
    private ActivityTokenRepository activityTokens;
    @Autowired
    private Presences presences;
    @Autowired
    private Chats chats;
    @Autowired
    private Limits limits;
    @Autowired
    private EntityManagerFactory entities;
    @Autowired
    private DataSource database;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PlatformTransactionManager transactions;
    @Autowired
    private TestClock clock;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry)
    {
        registry.add("SHIFTING_SERVER_DATA", DATA::toString);
    }

    @BeforeEach
    void empty()
    {
        jdbc.queryForList("SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%'", String.class)
                .forEach(table -> jdbc.update("DELETE FROM " + table));
    }

    @AfterEach
    void now()
    {
        clock.ahead.set(0);
    }

    @Test
    void aConnectionCannotActForANewEnrollmentOfTheSameMac()
            throws Exception
    {
        TestDevice mac = member(JANE, false, new TestDevice());
        mac.account(any -> true);
        Devices.Admitted first = devices.admitted(mac.id).orElseThrow();
        macs.save(new MacEntity(mac.id, mac.keys.getPublic().getEncoded(), "Studio Mac", Account.Device.Kind.MAC, first.accountId(), clock.millis()));

        mac.sendUnlessCutOff(new Leave());
        assertThat(mac.closeCode()).isEqualTo(1013);
        assertThat(devices.isCurrentMember(first)).isFalse();
        assertThat(mac.twin().connect(port).greet(TestServerSocket.HOST)).isNotNull();
    }

    @Test
    void renewedPhoneNotesKeepTheEnrollmentOnlyUntilRemoval()
            throws Exception
    {
        TestDevice mac = member(JANE, false, new TestDevice());
        TestDevice phone = new TestDevice();
        assertThat(notesNow(mac, phone)).isTrue();
        Devices.Admitted first = devices.admitted(phone.id).orElseThrow();
        clock.advance(Duration.ofSeconds(1));
        assertThat(notesNow(mac, phone)).isTrue();
        assertThat(devices.isCurrentMember(first)).isTrue();

        assertThat(devices.remove(phone.id)).isTrue();
        assertThat(notesNow(mac, phone)).isTrue();
        assertThat(devices.isCurrentMember(first)).isFalse();
        assertThat(devices.isCurrentMember(devices.admitted(phone.id).orElseThrow())).isTrue();
    }

    @Test
    void knowingADevicesIdGivesNoHoldOverIt()
            throws Exception
    {
        TestDevice jane = member(JANE, false, new TestDevice());
        TestDevice phone = phoneOf(jane);
        TestDevice sam = member(SAM, false, new TestDevice());
        String janes = devices.admitted(jane.id).orElseThrow().accountId();

        // Whoever names them as phones of theirs neither gets them nor takes them along when they go.
        long now = clock.millis();
        sam.send(sam.member(jane, now));
        sam.send(sam.member(phone, now + 60_000));
        sam.send(new DeleteAccount());
        assertThat(sam.closeCode()).isEqualTo(1000);
        assertThat(devices.admitted(jane.id).orElseThrow().accountId()).isEqualTo(janes);
        assertThat(devices.admitted(phone.id).orElseThrow().accountId()).isEqualTo(janes);
        jane.send(jane.envelope(UUID.randomUUID(), phone, new byte[] {1}));
        assertThat(jane.next()).isInstanceOf(Taken.class);

        // Nor does a computer get in by a phone's ID, even with a code of its own.
        TestDevice impostor = phone.impostor();
        assertThat(devices.join(phone.id, impostor.keys.getPublic().getEncoded(), devices.setupCode(), "Studio Mac", Account.Device.Kind.MAC)).isEmpty();
    }

    @Test
    void aRemovedPhoneStaysOutUntilItsPairedAgain()
            throws Exception
    {
        TestDevice jane = member(JANE, false, new TestDevice());
        TestDevice phone = phoneOf(jane);
        phone.connect(port).greet(TestServerSocket.HOST);
        long removedAt = clock.millis();
        jane.send(new Decide(phone.id, Decide.Choice.REMOVE, Optional.empty()));
        assertThat(phone.closeCode()).isEqualTo(4403);
        Account told = jane.account(account -> account.removed().equals(ImmutableList.of(phone.id)));
        assertThat(told.removedAt()).singleElement().satisfies(at -> assertThat(at).isBetween(removedAt, clock.millis()));

        // Its Mac goes on noting it, and hears so again each time it comes back, however long after.
        clock.advance(Duration.ofDays(30));
        TestDevice back = jane.twin().connect(port);
        back.greet(TestServerSocket.HOST);
        assertThat(back.account(account -> true).removed()).containsExactly(phone.id);
        back.send(back.member(phone, clock.millis()));
        back.send(back.sealingKey(clock.millis()));
        await(() -> sealingKeys.existsById(back.id.toString()));
        assertThat(devices.admitted(phone.id)).isEmpty();

        // Once it ended that pairing, a note is from a new one.
        back.send(new Revoke(phone.id));
        back.send(back.member(phone, clock.millis()));
        assertThat(back.account(account -> account.devices().size() == 2).removed()).isEmpty();
        assertThat(phone.twin().connect(port).greet(TestServerSocket.HOST)).isNotNull();
    }

    @Test
    void aMacNotesOnlySoManyPhones()
            throws Exception
    {
        TestDevice sam = member(SAM, false, new TestDevice());
        // Phones whose notes ran out are forgotten each minute.
        assertThat(notesBriefly(sam, new TestDevice())).isTrue();
        clock.advance(Duration.ofMinutes(2));
        await(() -> members.count() == 0);
        // Until then they're none of the account's devices, so how many there may be of those doesn't stop them. The server's next minute may come in between.
        int noted = 0;
        while (noted <= 2 * Devices.MOST_NOTED && notesBriefly(sam, new TestDevice())) {
            noted++;
        }
        assertThat(noted).isBetween(Devices.MOST_NOTED, 2 * Devices.MOST_NOTED);
    }

    @Test
    void aPhonesNoteTakesNoComputerAlong()
            throws Exception
    {
        TestDevice sam = member(SAM, false, new TestDevice());
        TestDevice jane = new TestDevice();
        TestDevice janesPhone = new TestDevice();
        // Sam knows the IDs of her Mac and her iPhone, and names them phones of his before they ever came.
        notesBriefly(sam, jane);
        notesBriefly(sam, janesPhone);
        assertThat(devices.join(jane.id, jane.keys.getPublic().getEncoded(), devices.setupCode(), "Studio Mac", Account.Device.Kind.MAC)).isPresent();
        SignedPayload note = jane.member(janesPhone, clock.millis()).signed();
        assertThat(devices.saveMember(ServerMember.open(note, (ECPublicKey) jane.keys.getPublic()), note, false, Optional.empty())).isNotEmpty();

        devices.tidy();
        assertThat(devices.removePerson(SAM)).isPresent();
        assertThat(devices.admitted(jane.id)).isPresent();
        assertThat(devices.admitted(janesPhone.id)).isPresent();
    }

    @Test
    void nothingStaysOfAPhoneOnceItsMacEndedThePairingOrLeft()
            throws Exception
    {
        TestDevice sam = member(SAM, false, new TestDevice());
        ImmutableList.Builder<UUID> phones = ImmutableList.builder();
        for (boolean isLeaving : new boolean[] {false, true}) {
            TestDevice phone = phoneOf(sam);
            phone.connect(port).greet(TestServerSocket.HOST);
            phone.send(phone.sealingKey(clock.millis()));
            PushToken token = new PushToken(new byte[] {1, 2, 3}, "io.github.shifting-labs.shifting.iphone", PushToken.Environment.PRODUCTION);
            phone.send(token);
            phone.send(new ActivityToken(UUID.randomUUID(), token.token(), token.topic(), token.environment()));
            await(() -> sealingKeys.count() == 1 && pushTokens.count() == 1 && activityTokens.count() == 1);
            sam.send(isLeaving ? new Leave() : new Revoke(phone.id));
            await(() -> devices.admitted(phone.id).isEmpty());
            devices.tidy();
            assertThat(sealingKeys.count() + pushTokens.count() + activityTokens.count()).isZero();
            assertThat(phone.closeCode()).isEqualTo(4403);
            phones.add(phone.id);
        }
        // Nor in memory, which one Mac could fill by naming one phone after another.
        clock.advance(Duration.ofMinutes(2));
        await(() -> phones.build().stream().allMatch(phone -> presences.find(phone).isEmpty()));
    }

    @Test
    void whoeverStopsAskingTakesNobodyElseOff()
            throws Exception
    {
        // Sam asked by the ID of Jane's Mac before that one ever came.
        TestDevice jane = new TestDevice();
        TestDevice sam = jane.impostor().connect(port);
        sam.asks(SAM, signInCode(sam, SAM), TestServerSocket.HOST);
        assertThat(((Request) sam.next()).state()).isEqualTo(Request.State.WAITING);
        jane.connect(port).join(devices.setupCode(), TestServerSocket.HOST);

        sam.sendUnlessCutOff(new Leave());
        // A server still busy with his asking when her Mac comes in finds his request gone, and turns him down before it reads this.
        assertThat(sam.closeCode()).isIn(1000, 4403);
        assertThat(devices.admitted(jane.id)).isPresent();
    }

    @Test
    void anAccountKeepsOnlySoManyIds()
            throws Exception
    {
        TestDevice sam = member(SAM, false, new TestDevice());
        String account = devices.admitted(sam.id).orElseThrow().accountId();
        while (knownDevices.countByAccountId(account) < Devices.MOST_KNOWN) {
            // Whoever has one of its Macs leaves room for the others'.
            TestDevice mac = nextMac(account);
            for (int index = 0; index < Devices.MOST_KNOWN_BY_ONE; index++) {
                assertThat(notesBriefly(mac, new TestDevice())).isTrue();
            }
            assertThat(knownDevices.countByMacId(mac.id.toString())).isLessThanOrEqualTo(Devices.MOST_KNOWN_BY_ONE);
            devices.leave(mac.id);
        }
        assertThat(notesBriefly(nextMac(account), new TestDevice())).isTrue();
        assertThat(knownDevices.countByAccountId(account)).isEqualTo(Devices.MOST_KNOWN);

        // Those of another account that a phone moves to count there.
        TestDevice jane = member(JANE, false, new TestDevice());
        String janes = devices.admitted(jane.id).orElseThrow().accountId();
        TestDevice phone = phoneOf(jane);
        phone.at(UUID.fromString(janes), UUID.randomUUID(), 0).connect(port).greet(TestServerSocket.HOST);
        jane.send(new Revoke(phone.id));
        await(() -> devices.admitted(phone.id).isEmpty());
        assertThat(notesNow(sam, phone)).isTrue();
        devices.seen(devices.admitted(phone.id).orElseThrow(), Optional.of(UUID.fromString(account)));
        assertThat(knownDevices.countByAccountId(account)).isEqualTo(Devices.MOST_KNOWN);
        assertThat(devices.phones(phone.id).values()).containsExactly(janes);

        assertThat(devices.removePerson(SAM)).isPresent();
        assertThat(knownDevices.countByAccountId(account)).isZero();
        clock.advance(Duration.ofMillis(Devices.KNOWN_KEPT + 1));
        devices.tidy();
        assertThat(knownDevices.count()).isZero();
    }

    /** Whoever has a stolen Mac of someone's, and an account of their own. */
    @Test
    void nobodyComesByAPhonesIdWithAnotherKey()
            throws Exception
    {
        TestDevice jane = member(JANE, false, new TestDevice());
        String janes = devices.admitted(jane.id).orElseThrow().accountId();
        TestDevice stolen = nextMac(janes);
        TestDevice sam = member(SAM, false, new TestDevice());
        TestDevice phone = phoneOf(jane);
        for (int round = 0; round < 2; round++) {
            stolen.send(new Decide(phone.id, Decide.Choice.REMOVE, Optional.empty()));
            await(() -> devices.admitted(phone.id).isEmpty());
            for (TestDevice mac : ImmutableList.of(sam, stolen)) {
                TestDevice fake = phone.impostor();
                assertThat(notesNow(mac, fake)).isFalse();
                fake.connect(port).send(new Hello(fake.hello(TestServerSocket.HOST)));
                assertThat(fake.closeCode()).isEqualTo(4403);
            }
            assertThat(notesNow(jane, phone)).isTrue();
            // Also one that never came yet has its ID for itself.
            phone.twin().connect(port).greet(TestServerSocket.HOST);
        }

        // Where the stolen one said first which key an ID has, it's right no longer than it's in.
        TestDevice next = new TestDevice();
        TestDevice before = next.impostor();
        assertThat(notesNow(stolen, before)).isTrue();
        before.speaksChat().connect(port).greet(TestServerSocket.HOST);
        before.send(new PushToken(new byte[] {1, 2, 3}, "io.github.shifting-labs.shifting.iphone", PushToken.Environment.PRODUCTION));
        await(() -> devices.pushToken(next.id).isPresent());
        assertThat(notesNow(jane, next)).isFalse();
        assertThat(notesNow(sam, next)).isFalse();
        assertThat(devices.remove(devices.admitted(jane.id).orElseThrow(), stolen.id)).isTrue();
        assertThat(notesNow(sam, next)).isFalse();
        assertThat(notesNow(jane, next)).isTrue();
        // Nor does anything go on to where that one was.
        assertThat(devices.pushToken(next.id)).isEmpty();
        next.connect(port).greet(TestServerSocket.HOST);
        // From then on that's what hers says.
        TestDevice other = nextMac(janes);
        for (TestDevice one : ImmutableList.of(phone, next)) {
            assertThat(notesNow(other, one.impostor())).isFalse();
        }
        assertThat(notesNow(other, phone)).isTrue();
        assertThat(devices.remove(devices.admitted(other.id).orElseThrow(), jane.id)).isTrue();
        assertThat(notesNow(other, phone)).isTrue();
        assertThat(notesNow(nextMac(janes), phone.impostor())).isFalse();
    }

    /** One person has two accounts, or gives an iPhone to somebody else. */
    @Test
    void aPhoneMovesToTheAccountThatItSaysIsItsOwn()
            throws Exception
    {
        TestDevice sam = member(SAM, false, new TestDevice());
        TestDevice jane = member(JANE, false, new TestDevice());
        String janes = devices.admitted(jane.id).orElseThrow().accountId();
        TestDevice phone = phoneOf(sam);
        assertThat(notesNow(jane, phone)).isFalse();
        devices.revoke(sam.id, phone.id);
        assertThat(notesNow(jane, phone)).isTrue();
        // Until it says so it's still his.
        phone.connect(port).greet(TestServerSocket.HOST);
        assertThat(notesNow(sam, phone)).isTrue();
        devices.revoke(sam.id, phone.id);
        assertThat(notesNow(jane, phone)).isTrue();
        phone.twin().at(UUID.fromString(janes), UUID.randomUUID(), 0).connect(port).greet(TestServerSocket.HOST);
        assertThat(notesNow(sam, phone)).isFalse();
        assertThat(devices.phones(phone.id).values()).containsExactly(janes);
        devices.revoke(jane.id, phone.id);
        assertThat(notesNow(sam, phone)).isTrue();
        assertThat(notesNow(jane, phone)).isTrue();
    }

    /** Its person has two accounts here and pairs their iPhone with a Mac of the other one: the iPhone's own word counts, and for that Mac alone. */
    @Test
    void aPhoneGoesWhereItsPersonPairedIt()
            throws Exception
    {
        TestDevice sam = member(SAM, false, new TestDevice());
        TestDevice jane = member(JANE, false, new TestDevice());
        TestDevice kim = member(KIM, false, new TestDevice());
        String janes = devices.admitted(jane.id).orElseThrow().accountId();
        TestDevice phone = phoneOf(sam);
        String sams = devices.admitted(sam.id).orElseThrow().accountId();
        UUID book = UUID.randomUUID();
        phone.at(UUID.fromString(sams), book, 0).connect(port).greet(TestServerSocket.HOST);
        // Nobody says that for it, not even by its ID.
        TestDevice fake = phone.impostor();
        fake.connect(port).send(new Hello(fake.hello(TestServerSocket.HOST)));
        assertThat(fake.closeCode()).isEqualTo(4401);
        jane.send(jane.member(phone, clock.millis()));
        // Refused before the phone says anything: that comes over another connection, and could be read first.
        jane.send(new ChangesAsked(UUID.randomUUID(), 0));
        assertThat(jane.next()).isInstanceOf(Changes.class);
        long before = accountsHeard(jane);
        phone.send(new Paired(jane.id));
        // That Mac hears its account anew, and notes whom it doesn't find there.
        await(() -> accountsHeard(jane) > before);
        kim.send(kim.member(phone, clock.millis()));
        jane.send(jane.member(fake, clock.millis()));
        jane.send(new ChangesAsked(UUID.randomUUID(), 0));
        assertThat(jane.next()).isInstanceOf(Changes.class);
        assertThat(devices.admitted(phone.id).orElseThrow().accountId()).isNotEqualTo(janes);
        jane.send(jane.member(phone, clock.millis()));
        assertThat(phone.closeCode()).isEqualTo(1013);
        assertThat(devices.admitted(phone.id).orElseThrow().accountId()).isEqualTo(janes);
        // Until it goes by that account itself it hears who was taken off in the other, whose Macs don't get it back meanwhile.
        sam.send(sam.member(phone, clock.millis()));
        sam.send(new ChangesAsked(UUID.randomUUID(), 0));
        assertThat(sam.next()).isInstanceOf(Changes.class);
        assertThat(devices.change(sams, TestDevice.going(book, 1))).isTrue();
        TestDevice between = phone.twin().at(UUID.fromString(sams), book, 0).connect(port);
        between.greet(TestServerSocket.HOST);
        await(() -> ImmutableList.copyOf(between.log).stream().anyMatch(frame -> frame instanceof Changes changes && changes.last() == 1));
        assertThat(devices.admitted(phone.id).orElseThrow().accountId()).isEqualTo(janes);
        assertThat(devices.phones(phone.id).values()).containsExactly(sams);
        phone.twin().at(UUID.fromString(janes), UUID.randomUUID(), 0).connect(port).greet(TestServerSocket.HOST);
        assertThat(devices.phones(phone.id).values()).containsExactly(janes);
        // It's hers from now on.
        assertThat(notesNow(sam, phone)).isFalse();
        // Whoever knows a Mac's ID may say so for a phone of theirs, but not make that Mac read its account without end.
        TestDevice stranger = phoneOf(sam);
        stranger.connect(port).greet(TestServerSocket.HOST);
        // From the beginning of a minute on, as they're counted by it.
        clock.advance(Duration.ofMillis(60_000 - clock.millis() % 60_000));
        long most = accountsHeard(kim) + Limits.PAIRED_A_MINUTE;
        while (accountsHeard(kim) < most) {
            long heard = accountsHeard(kim);
            stranger.send(new Paired(kim.id));
            await(() -> accountsHeard(kim) > heard);
        }
        stranger.send(new Paired(kim.id));
        handled(stranger);
        assertThat(kim.poll(300)).isNull();
        assertThat(accountsHeard(kim)).isEqualTo(most);
        jane.send(new Paired(sam.id));
        assertThat(jane.closeCode()).isEqualTo(4400);
    }

    /** She paired it with a Mac just now that's out of her account by the next minute, as it was stolen, or signed out: nobody gets the iPhone with it. */
    @Test
    void aMacTakesNoPhoneAlongToAnotherAccount()
            throws Exception
    {
        for (boolean isStolen : new boolean[] {true, false}) {
            empty();
            TestDevice studio = member(JANE, false, new TestDevice());
            String janes = accountOf(studio);
            TestDevice travel = nextMac(janes);
            TestDevice phone = phoneOf(studio);
            notes(travel, phone);
            phone.at(UUID.fromString(janes), UUID.randomUUID(), 0).connect(port).greet(TestServerSocket.HOST);
            phone.send(new Paired(travel.id));
            handled(phone);
            if (isStolen) {
                studio.send(new Decide(travel.id, Decide.Choice.REMOVE, Optional.empty()));
            }
            else {
                travel.send(new Leave());
            }
            await(() -> devices.admitted(travel.id).isEmpty());
            TestDevice elsewhere = travel.twin().connect(port);
            elsewhere.join(signInCode(travel, SAM), TestServerSocket.HOST);
            notes(elsewhere, phone);
            assertThat(accountOf(phone)).as("stolen: " + isStolen).isEqualTo(janes).isNotEqualTo(accountOf(elsewhere));
        }
    }

    /** She paired it with Mini, which sleeps. A stolen Mac takes the iPhone off the list, and the thief's account notes it: once that Mac is out, hers has it back. */
    @Test
    void aPhoneComesBackThoughItWaitsForAMac()
            throws Exception
    {
        TestDevice studio = member(JANE, false, new TestDevice());
        String janes = accountOf(studio);
        TestDevice mini = nextMac(janes);
        TestDevice stolen = nextMac(janes);
        TestDevice phone = phoneOf(studio);
        TestDevice old = member(KIM, false, new TestDevice());
        phone.at(UUID.fromString(janes), UUID.randomUUID(), 0).connect(port).greet(TestServerSocket.HOST);
        // One in another account that it was paired with before is over with the next pairing.
        phone.send(new Paired(old.id));
        phone.send(new Paired(mini.id));
        handled(phone);
        mini.close();
        stolen.send(new Decide(phone.id, Decide.Choice.REMOVE, Optional.empty()));
        await(() -> devices.admitted(phone.id).isEmpty());
        TestDevice thiefs = member(SAM, false, new TestDevice());
        notes(thiefs, phone);
        assertThat(accountOf(phone)).isEqualTo(accountOf(thiefs));
        TestDevice again = phone.twin().at(UUID.fromString(janes), UUID.randomUUID(), 0).connect(port);
        again.greet(TestServerSocket.HOST);
        again.send(new Paired(mini.id));
        handled(again);
        notes(old, phone);
        assertThat(accountOf(phone)).isEqualTo(accountOf(thiefs));
        studio.send(new Decide(stolen.id, Decide.Choice.REMOVE, Optional.empty()));
        await(() -> devices.admitted(stolen.id).isEmpty());
        studio.send(new Revoke(phone.id));
        notes(studio, phone);
        assertThat(accountOf(phone)).isEqualTo(janes);
    }

    /** The thief has both of an iPhone's Macs, of which one is taken off first. */
    @Test
    void aPhoneHearsOfItsLastMacThoughThatOneNamedAnotherByItsId()
            throws Exception
    {
        TestDevice jane = member(JANE, false, new TestDevice());
        String janes = devices.admitted(jane.id).orElseThrow().accountId();
        UUID own = UUID.fromString(janes);
        UUID book = UUID.randomUUID();
        TestDevice travel = nextMac(janes);
        TestDevice old = nextMac(janes);
        TestDevice phone = phoneOf(travel);
        assertThat(notesNow(old, phone)).isTrue();
        assertThat(devices.change(janes, TestDevice.going(book, 1))).isTrue();
        assertThat(devices.remove(devices.admitted(jane.id).orElseThrow(), travel.id)).isTrue();
        TestDevice fake = phone.impostor();
        assertThat(notesNow(old, fake)).isTrue();
        fake.connect(port).greet(TestServerSocket.HOST);
        for (int number = 1; number <= 2; number++) {
            TestDevice again = phone.twin().at(own, book, number - 1).connect(port);
            again.send(new Hello(again.hello(TestServerSocket.HOST)));
            assertThat(((Changes) again.next()).last()).isEqualTo(number);
            assertThat(again.closeCode()).isEqualTo(4403);
            devices.change(janes, TestDevice.going(book, 2));
            devices.remove(devices.admitted(jane.id).orElseThrow(), old.id);
        }
    }

    @Test
    void aMacsIdIsItsOwnWhileItIsOut()
            throws Exception
    {
        TestDevice jane = member(JANE, false, new TestDevice());
        TestDevice sam = member(SAM, false, new TestDevice());
        jane.send(new Leave());
        assertThat(jane.closeCode()).isEqualTo(1000);
        TestDevice fake = jane.impostor();
        for (int time = 0; time < 2; time++) {
            assertThat(notesNow(sam, fake)).isFalse();
            // Its key is no secret either.
            assertThat(notesNow(sam, jane)).isFalse();
            assertThat(joins(fake)).isFalse();
            assertThat(joins(jane)).isTrue();
            // An admin takes it off, or a command does.
            assertThat(devices.remove(jane.id)).isTrue();
            assertThat(joins(jane)).isTrue();
            devices.leave(jane.id);
        }
        // From when it was last here.
        assertThat(joins(jane)).isTrue();
        clock.advance(Duration.ofMillis(Devices.KNOWN_KEPT / 2));
        jane.twin().connect(port).greet(TestServerSocket.HOST);
        devices.leave(jane.id);
        clock.advance(Duration.ofMillis(Devices.KNOWN_KEPT - 60_000));
        devices.tidy();
        assertThat(joins(fake)).isFalse();
        clock.advance(Duration.ofMinutes(2));
        devices.tidy();
        assertThat(notesNow(sam, fake)).isTrue();
        // Somebody has it now, until an admin sees that and takes it off.
        assertThat(joins(jane)).isFalse();
        assertThat(devices.remove(jane.id)).isTrue();
        // Also when they took the note back, so that it's on nobody's list.
        assertThat(devices.remove(devices.admitted(sam.id).orElseThrow(), jane.id)).isFalse();
        assertThat(notesNow(sam, fake)).isTrue();
        devices.revoke(sam.id, jane.id);
        assertThat(joins(jane)).isFalse();
        assertThat(devices.remove(devices.admitted(member("root@example.com", true, new TestDevice()).id).orElseThrow(), jane.id)).isTrue();
        // With its own key that's no matter: it shows itself that it has that.
        TestDevice next = new TestDevice();
        for (TestDevice mac : ImmutableList.of(jane, next)) {
            assertThat(notesNow(sam, mac)).isTrue();
            assertThat(joins(mac)).isTrue();
        }
    }

    /** Nobody else's phone can be this Mac: it shows itself that it has the key. */
    @Test
    void aMacThatSomebodyNotedAsAPhoneAsksToJoinAllTheSame()
            throws Exception
    {
        TestDevice jane = member(JANE, false, new TestDevice());
        TestDevice sam = member(SAM, false, new TestDevice());
        TestDevice travel = new TestDevice();
        assertThat(notesNow(sam, travel)).isTrue();
        travel.connect(port).asks(JANE, signInCode(travel, JANE), TestServerSocket.HOST);
        assertThat(((Request) travel.next()).state()).isEqualTo(Request.State.WAITING);
        assertThat(notesNow(sam, travel)).isFalse();
        jane.send(jane.approve(travel, TestDevice.name(JANE), jane.id, clock.millis()));
        await(() -> devices.admitted(travel.id).filter(device -> device.role() == Devices.Role.MAC).isPresent());

        // With another key it's somebody else's.
        TestDevice other = new TestDevice();
        assertThat(notesNow(sam, other.impostor())).isTrue();
        other.connect(port).asks(JANE, signInCode(other, JANE), TestServerSocket.HOST);
        assertThat(other.closeCode()).isEqualTo(4403);
    }

    /** Its Mac left for another account and noted it there, all within a moment; or the ID is another key's by now. */
    @Test
    void aPhoneThatIsSomebodyElsesByNowComesAgain()
            throws Exception
    {
        TestDevice jane = member(JANE, false, new TestDevice());
        String janes = devices.admitted(jane.id).orElseThrow().accountId();
        TestDevice stolen = nextMac(janes);
        TestDevice sam = member(SAM, false, new TestDevice());
        TestDevice phone = phoneOf(stolen).at(UUID.fromString(janes), UUID.randomUUID(), 0).connect(port);
        phone.greet(TestServerSocket.HOST);
        assertThat(leavesAndNotes(stolen, sam, phone)).isTrue();
        phone.sendUnlessCutOff(new ChangesAsked(UUID.randomUUID(), 0));
        assertThat(phone.closeCode()).isEqualTo(1013);

        TestDevice travel = nextMac(janes);
        TestDevice next = new TestDevice();
        TestDevice fake = next.impostor();
        assertThat(notesNow(travel, fake)).isTrue();
        fake.connect(port).greet(TestServerSocket.HOST);
        assertThat(leavesAndNotes(travel, jane, next)).isTrue();
        fake.sendUnlessCutOff(new ChangesAsked(UUID.randomUUID(), 0));
        assertThat(fake.closeCode()).isEqualTo(1013);
    }

    /** One Mac is gone and another one has noted a phone before the server looks again. */
    private boolean leavesAndNotes(TestDevice leaving, TestDevice noting, TestDevice phone)
            throws Exception
    {
        SignedPayload note = noting.member(phone, clock.millis()).signed();
        return new TransactionTemplate(transactions).execute(ignored -> {
            devices.leave(leaving.id);
            return !devices.saveMember(ServerMember.open(note, (ECPublicKey) noting.keys.getPublic()), note, true, Optional.empty()).isEmpty();
        });
    }

    @Test
    void aPhoneStaysItsAccountsWhileOneOfItsMacsNotesIt()
            throws Exception
    {
        TestDevice work = member(JANE, false, new TestDevice());
        TestDevice home = member(SAM, false, new TestDevice());
        TestDevice phone = phoneOf(work);
        for (int days = 0; days < 100; days += 25) {
            clock.advance(Duration.ofDays(25));
            assertThat(notesNow(work, phone)).isTrue();
            devices.tidy();
        }
        devices.revoke(work.id, phone.id);
        assertThat(notesNow(home, phone)).isTrue();
        assertThat(notesNow(work, phone)).isTrue();
    }

    private boolean joins(TestDevice computer)
            throws Exception
    {
        return devices.join(computer.id, computer.keys.getPublic().getEncoded(), devices.setupCode(), "Studio Mac", Account.Device.Kind.MAC).isPresent();
    }

    /** Whoever put an iPhone out, however long before its Mac was taken off, and whoever has it by then: it hears that. */
    @Test
    void aPhoneOutsideItsAccountHearsWhoWasTakenOff()
            throws Exception
    {
        for (String way : ImmutableList.of("nothing", "its note was taken back once", "its note ran out once", "its Mac put it out", "its Mac left",
                "another account has it", "its other Mac is in another account", "the server no longer keeps what comes next")) {
            clock.ahead.set(0);
            empty();
            TestDevice jane = member(JANE, false, new TestDevice());
            String janes = devices.admitted(jane.id).orElseThrow().accountId();
            UUID own = UUID.fromString(janes);
            UUID book = UUID.randomUUID();
            TestDevice travel = nextMac(janes);
            TestDevice phone = phoneOf(travel);
            phone.at(own, book, 0).connect(port).greet(TestServerSocket.HOST);
            phone.close();
            switch (way) {
                case "its note was taken back once" -> {
                    devices.revoke(travel.id, phone.id);
                    devices.tidy();
                    assertThat(notesNow(travel, phone)).isTrue();
                }
                case "its note ran out once" -> {
                    clock.advance(Duration.ofDays(2));
                    devices.tidy();
                    assertThat(devices.admitted(phone.id)).isEmpty();
                    assertThat(notesNow(travel, phone)).isTrue();
                }
                case "its Mac put it out" -> assertThat(devices.remove(devices.admitted(travel.id).orElseThrow(), phone.id)).isTrue();
                case "its Mac left" -> devices.leave(travel.id);
                default -> {}
            }
            clock.advance(Duration.ofHours(3));
            devices.tidy();
            TestDevice studio = jane.twin().connect(port);
            studio.greet(TestServerSocket.HOST);
            TestDevice outside = phone.twin();
            boolean isElsewhere = way.startsWith("another account") || way.startsWith("its other Mac");
            assertThat(devices.change(janes, TestDevice.change(book, 1))).isTrue();
            if (isElsewhere) {
                devices.leave(travel.id);
                TestDevice sam = member(SAM, false, new TestDevice());
                assertThat(notesNow(sam, phone)).isTrue();
                outside.speaksChat().at(own, book, 0).connect(port).greet(TestServerSocket.HOST);
                // Nobody there rings it.
                outside.send(new PushToken(new byte[] {1, 2, 3}, "io.github.shifting-labs.shifting.iphone", PushToken.Environment.PRODUCTION));
                await(() -> devices.pushToken(phone.id).isPresent());
                assertThat(devices.chatPushTokens(devices.admitted(sam.id).orElseThrow().accountId())).isEmpty();
                // Nobody went yet.
                outside.send(new ChangesAsked(book, 1));
                assertThat(outside.next()).isEqualTo(new Changes(book, 1, 1, ImmutableList.of()));
            }
            // Jane takes that Mac off on her other one, and lets one in after that.
            Change gone = TestDevice.going(book, 2);
            studio.send(gone);
            studio.send(new Decide(travel.id, Decide.Choice.REMOVE, Optional.empty()));
            studio.send(TestDevice.change(book, 3));
            if (isElsewhere) {
                assertThat(outside.closeCode()).isEqualTo(1013);
            }
            await(() -> devices.changes(janes, book, 0).last() == 3 && devices.admitted(travel.id).isEmpty());
            boolean isKept = !way.startsWith("the server no longer");
            if (!isKept) {
                changes.deleteAll(changes.findByAccountIdAndBookAndNumberGreaterThanOrderByNumber(janes, book.toString(), 0, Limit.of(1)));
            }

            TestDevice again = phone.twin().at(own, book, 0).connect(port);
            again.send(new Hello(again.hello(TestServerSocket.HOST)));
            if (isElsewhere) {
                assertThat(again.next()).isInstanceOf(Welcome.class);
            }
            assertThat(again.next()).as(way).isInstanceOfSatisfying(Changes.class, heard -> {
                assertThat(heard.last()).isEqualTo(2);
                if (isKept) {
                    assertThat(heard.changes()).hasSize(2).last().usingRecursiveComparison().isEqualTo(gone.signed());
                }
                else {
                    // Then it knows that it missed something.
                    assertThat(heard.changes()).isEmpty();
                }
            });
            if (isElsewhere) {
                // Before it hears which account this is.
                assertThat(ImmutableList.copyOf(again.log).stream().filter(frame -> frame instanceof Changes || frame instanceof Account).findFirst())
                        .containsInstanceOf(Changes.class);
            }
            else {
                assertThat(again.closeCode()).isEqualTo(4403);
            }
        }
    }

    @Test
    void whoeverWasTakenOffHearsOfNobodyWhoComesLater()
            throws Exception
    {
        TestDevice jane = member(JANE, false, new TestDevice());
        String janes = devices.admitted(jane.id).orElseThrow().accountId();
        UUID own = UUID.fromString(janes);
        UUID book = UUID.randomUUID();
        TestDevice stolen = phoneOf(jane);
        stolen.at(own, book, 0).connect(port).greet(TestServerSocket.HOST);
        TestDevice mac = nextMac(janes);
        assertThat(devices.change(janes, TestDevice.going(book, 1))).isTrue();
        assertThat(devices.remove(devices.admitted(jane.id).orElseThrow(), stolen.id)).isTrue();
        assertThat(devices.remove(devices.admitted(jane.id).orElseThrow(), mac.id)).isTrue();
        for (int number = 2; number <= 5; number++) {
            assertThat(devices.change(janes, TestDevice.change(book, number))).isTrue();
        }
        // Nor by an account of the thief's own; and one that was never in hears nothing at all.
        TestDevice sam = member(SAM, false, new TestDevice());
        for (TestDevice one : ImmutableList.of(stolen, new TestDevice(), mac)) {
            for (boolean isNoted : new boolean[] {false, true, false}) {
                if (isNoted) {
                    assertThat(notesNow(sam, one)).isEqualTo(one != mac);
                }
                else {
                    devices.revoke(sam.id, one.id);
                }
                for (long after : new long[] {0, 1}) {
                    TestDevice again = one.twin().at(own, book, after).connect(port);
                    again.send(new Hello(again.hello(TestServerSocket.HOST)));
                    if (devices.admitted(one.id).isPresent()) {
                        UUID last = UUID.randomUUID();
                        again.send(new ChangesAsked(book, after));
                        again.send(new ChangesAsked(last, 0));
                        await(() -> ImmutableList.copyOf(again.log).stream().anyMatch(frame -> frame instanceof Changes changes && changes.book().equals(last)));
                    }
                    else {
                        assertThat(again.closeCode()).isIn(4401, 4403);
                    }
                    // The one change by which it went itself.
                    assertThat(ImmutableList.copyOf(again.log).stream().filter(Changes.class::isInstance).mapToInt(changes -> ((Changes) changes).changes().size()).sum())
                            .isLessThanOrEqualTo(one == stolen && after == 0 ? 2 : 0);
                }
            }
        }
        // Nor once somebody else goes: only when that's who took it off, who may have been a thief.
        clock.advance(Duration.ofDays(2));
        assertThat(devices.change(janes, TestDevice.going(book, 6))).isTrue();
        assertThat(heardOutside(stolen, own, book)).isEqualTo(1);
        TestDevice studio = nextMac(janes);
        assertThat(devices.change(janes, TestDevice.change(book, 7))).isTrue();
        assertThat(devices.change(janes, TestDevice.going(book, 8))).isTrue();
        assertThat(devices.remove(devices.admitted(studio.id).orElseThrow(), jane.id)).isTrue();
        clock.advance(Duration.ofDays(2));
        assertThat(devices.change(janes, TestDevice.change(book, 9))).isTrue();
        assertThat(devices.change(janes, TestDevice.going(book, 10))).isTrue();
        assertThat(heardOutside(stolen, own, book)).isEqualTo(8);
    }

    /** How far into its account's book a phone hears that isn't in any more. */
    private long heardOutside(TestDevice phone, UUID account, UUID book)
            throws Exception
    {
        TestDevice again = phone.twin().at(account, book, 0).connect(port);
        again.send(new Hello(again.hello(TestServerSocket.HOST)));
        assertThat(again.closeCode()).isEqualTo(4403);
        return ImmutableList.copyOf(again.log).stream().filter(Changes.class::isInstance).mapToLong(changes -> ((Changes) changes).last()).max().orElse(0);
    }

    /** Whoever runs it stays within what one device may send a minute, until the day's share of the whole account would be used up. */
    @Test
    void aTaskHostTakesNothingFromWhatItsPersonSends()
            throws Exception
    {
        TestDevice jane = chatter(JANE, "jane-example", 1002);
        String account = accountOf(jane);
        TestDevice phone = phoneOf(jane);
        TestDevice host = new TestDevice();
        macs.save(new MacEntity(host.id, host.keys.getPublic().getEncoded(), "My server", Account.Device.Kind.HOST, account, clock.millis()));
        jane.close();
        Devices.Admitted busy = devices.admitted(host.id).orElseThrow();
        clock.advance(Duration.ofMillis(86_400_000 - clock.millis() % 86_400_000));
        long sent = 0;
        while (limits.sent(busy, 4 * 1024 * 1024) == Limits.Verdict.FINE || sent < Limits.ACCOUNT_BYTES_A_DAY) {
            sent += 4 * 1024 * 1024;
            clock.advance(Duration.ofSeconds(4));
        }
        TestDevice back = jane.twin().speaksChat().connect(port);
        back.greet(TestServerSocket.HOST);
        back.send(envelopeNow(back, phone));
        assertThat(back.next()).isInstanceOf(Taken.class);
        back.send(new Chat(new ChatFrame.Find("sam")));
        assertThat(back.next()).isInstanceOf(Chat.class);
        // It has used up its own.
        host.connect(port).greet(TestServerSocket.HOST);
        host.send(envelopeNow(host, phone));
        assertThat(host.next()).isInstanceOf(Full.class);
    }

    /** One that lasts by the test's clock. */
    private Envelope envelopeNow(TestDevice from, TestDevice to)
    {
        return new Envelope(UUID.randomUUID(), from.id, to.id, clock.millis() + 3_600_000, ServerFrame.Wake.NONE, Optional.empty(), new byte[] {1});
    }

    private String accountOf(TestDevice device)
    {
        return devices.admitted(device.id).orElseThrow().accountId();
    }

    /** A Mac's own note, as it comes over its connection, once the server is done with it. */
    private void notes(TestDevice mac, TestDevice phone)
            throws Exception
    {
        mac.send(mac.member(phone, clock.millis()));
        handled(mac);
    }

    private static void handled(TestDevice device)
            throws Exception
    {
        UUID asked = UUID.randomUUID();
        device.send(new ChangesAsked(asked, 0));
        await(() -> ImmutableList.copyOf(device.log).stream().anyMatch(frame -> frame instanceof Changes changes && changes.book().equals(asked)));
    }

    private static long accountsHeard(TestDevice device)
    {
        return ImmutableList.copyOf(device.log).stream().filter(Account.class::isInstance).count();
    }

    /** A Mac's note for a phone, and whether the server took it. */
    private boolean notesNow(TestDevice mac, TestDevice phone)
            throws Exception
    {
        SignedPayload note = mac.member(phone, clock.millis()).signed();
        return !devices.saveMember(ServerMember.open(note, (ECPublicKey) mac.keys.getPublic()), note, true, Optional.empty()).isEmpty();
    }

    private TestDevice nextMac(String accountId)
            throws Exception
    {
        TestDevice mac = new TestDevice();
        macs.save(new MacEntity(mac.id, mac.keys.getPublic().getEncoded(), "Travel Mac", Account.Device.Kind.MAC, accountId, clock.millis()));
        mac.connect(port).greet(TestServerSocket.HOST);
        return mac;
    }

    /** A Mac's note for a phone, which runs out as soon as the server has it. */
    private boolean notesBriefly(TestDevice mac, TestDevice phone)
            throws Exception
    {
        SignedPayload note = mac.member(phone, clock.millis() - 86_400_000).signed();
        return !devices.saveMember(ServerMember.open(note, (ECPublicKey) mac.keys.getPublic()), note, false, Optional.empty()).isEmpty();
    }

    @Test
    void nobodyAnswersForAnAccountAComputerDidntAsk()
            throws Exception
    {
        TestDevice jane = member(JANE, false, new TestDevice());
        TestDevice sam = member(SAM, false, new TestDevice());
        // Jane's next Mac waits for her others. Sam knows its ID, and its key too.
        TestDevice next = new TestDevice();
        next.connect(port).asks(JANE, signInCode(next, JANE), TestServerSocket.HOST);
        assertThat(((Request) next.next()).state()).isEqualTo(Request.State.WAITING);
        for (Decide.Choice choice : ImmutableList.of(Decide.Choice.DECLINE, Decide.Choice.REMOVE)) {
            sam.send(sam.member(next, clock.millis()));
            sam.send(new Decide(next.id, choice, Optional.empty()));
        }
        sam.send(new DeleteAccount());
        assertThat(sam.closeCode()).isEqualTo(1000);

        jane.send(jane.approve(next, TestDevice.name(JANE), jane.id, clock.millis()));
        assertThat(next.next()).isInstanceOf(Welcome.class);
        assertThat(devices.admitted(next.id).orElseThrow().accountId()).isEqualTo(devices.admitted(jane.id).orElseThrow().accountId());
    }

    @Test
    void aRemovedPhoneCantTakeItsRemovalBack()
            throws Exception
    {
        TestDevice jane = member(JANE, false, new TestDevice());
        TestDevice lost = phoneOf(jane);
        jane.send(new Decide(lost.id, Decide.Choice.REMOVE, Optional.empty()));
        jane.account(account -> account.removed().equals(ImmutableList.of(lost.id)));

        // Whoever has it signs in as themself with its ID and key, and stops asking again.
        TestDevice thief = lost.twin().connect(port);
        thief.asks(SAM, signInCode(lost, SAM), TestServerSocket.HOST);
        assertThat(((Request) thief.next()).state()).isEqualTo(Request.State.WAITING);
        thief.send(new Leave());
        assertThat(thief.closeCode()).isEqualTo(1000);

        // Her Mac hasn't heard yet that it was taken off, and notes it once more.
        jane.send(jane.member(lost, clock.millis()));
        jane.send(jane.sealingKey(clock.millis()));
        await(() -> sealingKeys.existsById(jane.id.toString()));
        assertThat(devices.admitted(lost.id)).isEmpty();
    }

    @Test
    void aSuspendedPersonsComputerStaysTheirs()
            throws Exception
    {
        TestDevice jane = member(JANE, false, new TestDevice());
        assertThat(devices.suspend(JANE)).isTrue();
        TestDevice impostor = jane.impostor().connect(port);
        impostor.asks(SAM, signInCode(impostor, SAM), TestServerSocket.HOST);
        assertThat(impostor.closeCode()).isEqualTo(4403);
        assertThat(devices.unsuspend(JANE)).isTrue();
        assertThat(devices.admitted(jane.id)).isPresent();
    }

    @Test
    void oneAccountsTroubleKeepsNobodyElseFromTheirChanges()
            throws Exception
    {
        TestDevice admin = member(TestServerSocket.ADMIN, true, new TestDevice());
        // The first the server gets to, by an ID it chose for that.
        TestDevice sam = member(SAM, false, new TestDevice(new UUID(7, 7)));
        TestDevice jane = member(JANE, false, new TestDevice());

        // However many devices it removes, an account keeps no more than its devices may hear of.
        List<UUID> phones = Stream.generate(UUID::randomUUID).limit(Devices.MOST_REMOVED + 1).toList();
        for (UUID phone : phones) {
            sam.send(sam.member(new TestDevice(phone), clock.millis()));
            sam.send(new Decide(phone, Decide.Choice.REMOVE, Optional.empty()));
        }
        assertThat(sam.account(account -> account.removed().contains(phones.getLast())).removed()).hasSize(Devices.MOST_REMOVED);
        assertThat(removals.count()).isEqualTo(Devices.MOST_REMOVED);

        // One that couldn't be told all the same is cut off, and the others hear what's theirs.
        String account = devices.admitted(sam.id).orElseThrow().accountId();
        for (int index = 0; index < 2; index++) {
            removals.save(new RemovalEntity(account, UUID.randomUUID(), clock.millis(), Optional.empty()));
        }
        admin.send(new Manage(Manage.Action.REMOVE, JANE, Optional.empty()));
        assertThat(jane.closeCode()).isEqualTo(4403);
        assertThat(sam.closeCode()).isEqualTo(1013);
    }

    /** Whoever has one of a person's devices makes changes of their book without end, and books of their own. */
    @Test
    void nobodyKeepsAPersonsOtherDevicesFromTheirBook()
            throws Exception
    {
        TestDevice thief = member(JANE, false, new TestDevice());
        TestDevice phone = phoneOf(thief).connect(port);
        phone.greet(TestServerSocket.HOST);
        UUID book = UUID.randomUUID();
        for (int number = 1; number <= Limits.BOOK_CHANGES_AN_HOUR + 1; number++) {
            thief.send(TestDevice.change(book, number));
        }
        for (int number = 1; number <= Limits.BOOK_CHANGES_AN_HOUR; number++) {
            assertThat(((Change) phone.next()).number()).isEqualTo(number);
        }
        // What's more is dropped, which the other device's isn't.
        phone.send(TestDevice.change(book, Limits.BOOK_CHANGES_AN_HOUR + 1));
        assertThat(((Change) phone.next()).number()).isEqualTo(Limits.BOOK_CHANGES_AN_HOUR + 1);
        assertThat(changes.count()).isEqualTo(Limits.BOOK_CHANGES_AN_HOUR + 1);
        // One that read too much of it today reads no more, unlike the other.
        for (int number = 1; number <= Limits.BOOK_CHANGES_AN_HOUR + 1; number++) {
            assertThat(((Change) thief.next()).number()).isEqualTo(number);
        }
        assertThat(limits.mayReadBook(thief.id, (int) Limits.BOOK_BYTES_A_DAY)).isTrue();
        for (TestDevice device : ImmutableList.of(thief, phone)) {
            device.send(new ChangesAsked(book, 0));
        }
        assertThat(((Changes) phone.next()).changes()).hasSize(Changes.MOST);
        assertThat(thief.poll(300)).isNull();

        // With no more room, those of the book that was begun last go.
        String account = devices.admitted(thief.id).orElseThrow().accountId();
        changes.saveAllAndFlush(IntStream.range(Limits.BOOK_CHANGES_AN_HOUR + 1, Devices.MOST_CHANGES)
                .mapToObj(number -> new BookChangeEntity(account, TestDevice.change(new UUID(0, number), 1), clock.millis() + number)).toList());
        for (int index = 0; index < 3; index++) {
            assertThat(devices.change(account, TestDevice.change(UUID.randomUUID(), 1))).isTrue();
            assertThat(changes.count()).isEqualTo(Devices.MOST_CHANGES);
        }
        assertThat(devices.changes(account, book, 0).changes()).hasSize(Changes.MOST);
        // Of the person's own, when there are no others, the oldest.
        changes.deleteAll();
        changes.saveAllAndFlush(IntStream.rangeClosed(1, Devices.MOST_CHANGES)
                .mapToObj(number -> new BookChangeEntity(account, TestDevice.change(book, number), clock.millis())).toList());
        assertThat(devices.change(account, TestDevice.change(book, Devices.MOST_CHANGES + 1))).isTrue();
        assertThat(devices.changes(account, book, 0)).isEqualTo(new Changes(book, 0, Devices.MOST_CHANGES + 1, ImmutableList.of()));
        assertThat(devices.changes(account, book, 1).changes()).hasSize(Changes.MOST);
    }

    @Test
    void messagesThatNeverFinishAreGivenUp()
            throws Exception
    {
        TestDevice jane = member(JANE, false, new TestDevice());
        List<TestDevice> phones = ImmutableList.of(phoneOf(jane), phoneOf(jane), phoneOf(jane));
        for (TestDevice phone : phones) {
            phone.connect(port).greet(TestServerSocket.HOST);
        }
        // Two of the longest may come in at once for one account, whichever of its devices they're from.
        String most = "x".repeat(ServerSocket.MAX_FRAME_BYTES);
        for (TestDevice phone : phones) {
            phone.sendPiece(most);
        }
        assertThat(CompletableFuture.anyOf(phones.stream().map(TestDevice::closing).toArray(CompletableFuture[]::new)).get(10, TimeUnit.SECONDS)).isEqualTo(1013);

        // A shorter one gets as long as a silent device, though this one goes on answering pings.
        TestDevice sam = member(SAM, false, new TestDevice());
        TestDevice slow = phoneOf(sam);
        slow.connect(port).greet(TestServerSocket.HOST);
        slow.sendPiece("x".repeat(20_000));
        // As often as it takes, since it may have come in only after the first few.
        for (int index = 0; index < 20 && !slow.closing().isDone(); index++) {
            clock.advance(Duration.ofSeconds(26));
            sam.pinged();
        }
        assertThat(slow.closeCode()).isEqualTo(1001);
        assertThat(sam.closing()).isNotDone();
    }

    @Test
    void aMessageOfCountlessPartsIsntRead()
            throws Exception
    {
        TestDevice jane = chatter(JANE, "jane-example", 1002);
        // A list of chats like any other, but reading one takes thirty times its size: two of the longest at once filled the server's memory.
        String chat = "{\"conversation\":\"%s\",\"change\":1}".formatted(UUID.randomUUID());
        jane.sendText("{\"frame\":{\"seen\":[" + String.join(",", Collections.nCopies(ServerSocket.MOST_PARTS / 6, chat)) + "],\"kind\":\"catchUp\"},\"type\":\"chat\"}");
        assertThat(jane.closeCode()).isEqualTo(4400);
    }

    @Test
    void devicesThatReadNothingHaveOnlySoMuchWaitingTogether()
            throws Exception
    {
        TestDevice jane = member(JANE, false, new TestDevice());
        List<TestDevice> phones = ImmutableList.of(phoneOf(jane), phoneOf(jane));
        for (TestDevice phone : phones) {
            phone.connect(port).greet(TestServerSocket.HOST);
            phone.caughtUp();
        }
        // As if other people's had all there is: whoever has much to get is cut off, and little still comes.
        ServerSocket.UNSENT.addAndGet(ServerSocket.MOST_UNSENT_IN_ALL);
        try {
            jane.send(jane.envelope(UUID.randomUUID(), phones.getFirst(), new byte[ServerSocket.FEW_UNSENT]));
            assertThat(phones.getFirst().closeCode()).isEqualTo(1013);
            Envelope little = jane.envelope(UUID.randomUUID(), phones.getLast(), new byte[1_000]);
            jane.send(little);
            assertThat(phones.getLast().next()).isInstanceOfSatisfying(Envelope.class, came -> assertThat(came.id()).isEqualTo(little.id()));
        }
        finally {
            ServerSocket.UNSENT.addAndGet(-ServerSocket.MOST_UNSENT_IN_ALL);
        }
    }

    @Test
    void whoReadsNothingLeavesRoomForTheOthers()
            throws Exception
    {
        TestDevice jane = member(JANE, false, new TestDevice());
        TestDevice sam = member(SAM, false, new TestDevice());
        TestDevice silent = phoneOf(jane);
        TestDevice janes = phoneOf(jane);
        TestDevice sams = phoneOf(sam);
        for (TestDevice phone : ImmutableList.of(silent, janes, sams)) {
            phone.connect(port).greet(TestServerSocket.HOST);
            phone.caughtUp();
        }
        // The networks take the first few, and the next one waits here.
        silent.stopReading();
        byte[] large = new byte[3 * 1024 * 1024];
        for (int index = 0; index < 5; index++) {
            jane.send(jane.envelope(UUID.randomUUID(), silent, large));
        }
        await(() -> ServerSocket.UNSENT.get() > large.length);
        Thread.sleep(500);
        long waits = ServerSocket.UNSENT.get();
        assertThat(waits).isGreaterThan(large.length);
        // Others leave room for one more and a half, which isn't for whoever has one waiting already.
        long others = ServerSocket.MOST_UNSENT_IN_ALL - waits * 5 / 2;
        ServerSocket.UNSENT.addAndGet(others);
        try {
            jane.send(jane.envelope(UUID.randomUUID(), janes, large));
            assertThat(janes.closeCode()).isEqualTo(1013);
            Envelope another = sam.envelope(UUID.randomUUID(), sams, large);
            sam.send(another);
            assertThat(sams.next()).isInstanceOfSatisfying(Envelope.class, came -> assertThat(came.id()).isEqualTo(another.id()));

            // Cut off, the silent one still counts, as what was on its way to it stays in memory a while.
            for (int index = 0; index < 200; index++) {
                jane.send(new Exchange(silent.id, new byte[ServerFrame.MAX_EXCHANGE_BYTES]));
            }
            Presence seen = jane.presence();
            while (!seen.deviceId().equals(silent.id) || seen.state() != Presence.State.AWAY) {
                seen = jane.presence();
            }
            // On a busy computer its network may take a bit more just then, which ends it at once: nothing is left to count.
            assumeTrue(ServerSocket.UNSENT.get() - others > large.length);
            TestDevice again = janes.twin().connect(port);
            again.greet(TestServerSocket.HOST);
            assertThat(again.closeCode()).isEqualTo(1013);
        }
        finally {
            ServerSocket.UNSENT.addAndGet(-others);
        }
    }

    @Test
    void nothingComesInCompressed()
            throws Exception
    {
        try (Socket raw = new Socket("localhost", port)) {
            raw.setSoTimeout(5_000);
            raw.getOutputStream().write("""
                    GET /v1/connect HTTP/1.1\r
                    Host: localhost\r
                    Upgrade: websocket\r
                    Connection: Upgrade\r
                    Sec-WebSocket-Version: 13\r
                    Sec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==\r
                    Sec-WebSocket-Extensions: permessage-deflate; client_max_window_bits\r
                    \r
                    """.getBytes(ISO_8859_1));
            BufferedReader answer = new BufferedReader(new InputStreamReader(raw.getInputStream(), ISO_8859_1));
            assertThat(answer.readLine()).contains("101");
            assertThat(answer.lines().takeWhile(line -> !line.isEmpty())).noneMatch(line -> line.toLowerCase(Locale.ROOT).startsWith("sec-websocket-extensions"));
        }
    }

    @Test
    void aSearchHoldsNobodyUpAndFindsTheRest()
    {
        String jane = person("jane-example", 1002);
        String sam = person("sam-example", 1003);
        String kim = person("kim-example", 1004);
        befriend(jane, sam);
        befriend(jane, kim);
        UUID filled = talk(jane, sam);
        chats.handle(kim, send(1002, "The harbor retries twice"));
        chats.handle(sam, send(filled, "The harbor is quiet"));
        // The longest messages, each of which nearly has the words everywhere.
        fill(filled, sam, 1_500, "中".repeat(ChatFrame.MAX_TEXT));

        assertThat(cost(() -> assertThat(search(jane, "中".repeat(ChatFrame.MAX_SEARCH - 1) + "x").hits()).isEmpty())).isLessThan(Duration.ofMillis(500));
        // It doesn't go back through all of that, and finds what others wrote all the same.
        assertThat(search(jane, "HARBOR").hits()).extracting(hit -> hit.message().text()).containsExactly("The harbor retries twice");
        assertThat(search(jane, "中").more()).isTrue();
    }

    @Test
    void aMessageTakesOnlySoManyDifferentEmoji()
    {
        String jane = person("jane-example", 1002);
        String sam = person("sam-example", 1003);
        befriend(jane, sam);
        ChatFrame.Send words = send(talk(jane, sam), "See you there");
        chats.handle(jane, words);
        jdbc.batchUpdate("INSERT INTO chat_reaction (id, message_id, account_id, emoji, at) VALUES (?, ?, ?, ?, 0)", IntStream.range(0, 20)
                .mapToObj(index -> new Object[] {words.id() + ":" + index, words.id().toString(), "" + index, "emoji-" + index}).toList());
        assertThat(chats.handle(sam, new ChatFrame.React(words.id(), "👍", true)).tells()).isEmpty();
        assertThat(chats.handle(sam, new ChatFrame.React(words.id(), "emoji-3", true)).tells()).isNotEmpty();
    }

    @Test
    void aGroupsChatAsksTheDatabaseLittleHoweverManyAreInIt()
    {
        String jane = person("jane-example", 1002);
        List<String> others = IntStream.range(0, 150).mapToObj(index -> person("person-" + index, 2000 + index)).toList();
        others.forEach(other -> befriend(other, jane));
        UUID group = UUID.randomUUID();
        chats.handle(jane, new ChatFrame.NewGroup(group, "example/harbor", IntStream.range(0, 150).mapToObj(index -> 2000L + index).toList()));
        UUID topic = UUID.randomUUID();
        assertThat(statements(() -> chats.handle(jane, new ChatFrame.NewTopic(topic, group, "Release 1.8")))).isLessThan(40);
        // Nobody else has read any of it.
        fill(topic, jane, 3_000, "Nightly run");

        ChatFrame.Send words = send(topic, "@person-3 can you look?");
        Chats.Handled handled = chats.handle(jane, words);
        assertThat(handled.tells()).filteredOn(tell -> tell.frame() instanceof ChatFrame.Conversation).hasSize(151);
        assertThat(told(handled, others.get(3), ChatFrame.Conversation.class)).singleElement()
                .satisfies(stands -> assertThat(ImmutableList.of(stands.unread() > 99, stands.mentions() == 1)).containsOnly(true));
        assertThat(statements(() -> chats.handle(jane, send(topic, "@person-4 or you?")))).isLessThan(40);
        assertThat(statements(() -> chats.handle(others.getFirst(), new ChatFrame.React(words.id(), "👍", true)))).isLessThan(40);
        assertThat(statements(() -> chats.handle(jane, new ChatFrame.Rename(group, "example/quay")))).isLessThan(40);
        assertThat(statements(() -> chats.handle(others.getFirst(), new ChatFrame.RemovePerson(group, 2000)))).isLessThan(40);
    }

    @Test
    void chatsFullOfTheLongestWordsKeepNobodyOut()
            throws Exception
    {
        TestDevice jane = chatter(JANE, "jane-example", 1002);
        TestDevice sam = chatter(SAM, "sam-example", 1003);
        String janes = account(1002);
        befriend(janes, account(1003));
        UUID group = UUID.randomUUID();
        chats.handle(janes, new ChatFrame.NewGroup(group, "example/harbor", ImmutableList.of()));
        // More than may wait in memory for one device, several times over.
        for (int index = 0; index < 5; index++) {
            UUID topic = UUID.randomUUID();
            chats.handle(janes, new ChatFrame.NewTopic(topic, group, "Topic " + index));
            fill(topic, janes, ChatFrame.MAX_PAGE, "中".repeat(ChatFrame.MAX_TEXT));
            jdbc.update("UPDATE chat_message SET pinned_by = from_id, pinned_at = number WHERE conversation_id = ?", topic.toString());
        }

        // Someone put in that group hears all of it, as does a device that's back, and neither is cut off.
        jane.send(new Chat(new ChatFrame.AddPeople(group, ImmutableList.of(1003L))));
        for (int index = 0; index < 5; index++) {
            assertThat(sam.talk(ChatFrame.Messages.class, page -> page.messages().size() == ChatFrame.MAX_PAGE)).isNotNull();
        }
        await(() -> pins(sam).size() == 5);
        assertThat(pins(sam)).allSatisfy(pins -> assertThat(pins.pins()).hasSize(ChatFrame.MAX_PINS).allSatisfy(pin -> assertThat(pin.message().text()).hasSizeLessThan(600)));
        TestDevice back = sam.twin().speaksChat().connect(port);
        back.greet(TestServerSocket.HOST);
        back.send(new Chat(new ChatFrame.CatchUp(ImmutableList.of())));
        for (int index = 0; index < 5; index++) {
            assertThat(back.talk(ChatFrame.Messages.class, page -> page.messages().size() == ChatFrame.MAX_PAGE)).isNotNull();
        }
        assertThat(back.talk(ChatFrame.CaughtUp.class, any -> true)).isNotNull();
        assertThat(back.closing()).isNotDone();
    }

    @Test
    void whatOnePersonWritesAMinuteAndHasSentIsLimited()
            throws Exception
    {
        // At the start of an hour, so that none of what's counted by the minute or hour starts again in between.
        clock.advance(Duration.ofMillis(3_600_000 - clock.millis() % 3_600_000));
        TestDevice jane = chatter(JANE, "jane-example", 1002);
        TestDevice sam = chatter(SAM, "sam-example", 1003);
        UUID conversation = talk(account(1002), account(1003));
        for (int index = 0; index <= Limits.CHAT_WRITES_A_MINUTE; index++) {
            jane.send(new Chat(send(conversation, "Message " + index)));
        }
        sam.talk(ChatFrame.Messages.class, page -> page.messages().getLast().text().equals("Message " + (Limits.CHAT_WRITES_A_MINUTE - 1)));
        // The next one goes unheard, while Sam still writes; a minute later Jane does again.
        jane.send(new Chat(send(conversation, "Too much")));
        sam.send(new Chat(send(conversation, "Slow down")));
        assertThat(jane.talk(ChatFrame.Messages.class, page -> page.messages().getLast().text().equals("Slow down"))).isNotNull();
        aMinutePasses(jane, sam);
        jane.send(new Chat(send(conversation, "Better")));
        assertThat(sam.talk(ChatFrame.Messages.class, page -> !page.messages().getLast().from().login().equals("sam-example")).messages().getLast().text()).isEqualTo("Better");

        // What goes out because of someone counts too, however little they send for it.
        String janes = account(1002);
        ChatFrame lookup = new ChatFrame.Older(conversation, Optional.empty(), 100);
        assertThat(limits.mayChat(janes, lookup, 100)).isTrue();
        limits.toldInChat(janes, Limits.CHAT_TOLD_A_MINUTE);
        assertThat(limits.mayChat(janes, lookup, 100)).isFalse();
        assertThat(limits.mayChat(janes, new ChatFrame.Read(conversation, 1), 100)).isTrue();
        aMinutePasses(jane, sam);
        assertThat(limits.mayChat(janes, lookup, 100)).isTrue();
        // Nor does anyone's phone ring for everything one person writes, and it does for the others.
        assertThat(limits.mayRing(janes, account(1003))).isFalse();
        assertThat(limits.mayRing(account(1003), janes)).isTrue();

        // A device that changes what's kept again and again is in a loop.
        for (int index = 0; index <= Limits.CHANGES_A_MINUTE; index++) {
            jane.send(new Revoke(UUID.randomUUID()));
        }
        assertThat(jane.closeCode()).isEqualTo(1013);
    }

    @Test
    void aProgramThatNeverStopsWritingIsStoppedForTheDay()
    {
        clock.advance(Duration.ofMillis(86_400_000 - clock.millis() % 86_400_000));
        ChatFrame message = send(1003, "Hi");
        for (int index = 0; index < Limits.CHAT_WRITES_A_DAY; index++) {
            if (index % Limits.CHAT_WRITES_A_MINUTE == 0) {
                clock.advance(Duration.ofMinutes(1));
            }
            assertThat(limits.mayChat(JANE, message, 100)).isTrue();
        }
        clock.advance(Duration.ofMinutes(1));
        assertThat(limits.mayChat(JANE, message, 100)).isFalse();
        assertThat(limits.mayChat(JANE, new ChatFrame.Read(UUID.randomUUID(), 1), 100)).isTrue();
        assertThat(limits.mayChat(SAM, message, 100)).isTrue();
        clock.advance(Duration.ofDays(1));
        assertThat(limits.mayChat(JANE, message, 100)).isTrue();
    }

    @Test
    void howFarWorkIsNeverUsesUpWhatItsPersonMayWrite()
            throws Exception
    {
        clock.advance(Duration.ofMillis(86_400_000 - clock.millis() % 86_400_000));
        ChatFrame.Work work = TestDevice.MAPPER.readValue("""
                {"kind": "task", "pull": "owner/repo#41", "comments": [], "whom": [], "agent": true, "again": false,
                 "steps": [{"what": "start", "at": 1}], "now": {"what": "read", "since": 1}}""", ChatFrame.Work.class);
        ChatFrame share = new ChatFrame.Share(UUID.randomUUID(), UUID.randomUUID(), work);
        for (int index = 0; index < Limits.WORK_A_DAY; index++) {
            if (index % Limits.WORK_A_MINUTE == 0) {
                clock.advance(Duration.ofMinutes(1));
            }
            assertThat(limits.mayChat("lee@example.com", share, 100)).isTrue();
        }
        // What went out because of it counts apart, too.
        limits.toldInChat(Limits.share("lee@example.com", share), Limits.CHAT_TOLD_A_DAY);
        clock.advance(Duration.ofMinutes(1));
        assertThat(limits.mayChat("lee@example.com", share, 100)).isFalse();
        assertThat(limits.mayChat("lee@example.com", send(1003, "Hi"), 100)).isTrue();
    }

    @Test
    void aPageGoesPastALongThreadAtOnce()
    {
        // By the numbers alone it went through each of a thread's replies: 100 ms for 300,000 of them, while everyone else's chat waited.
        assertThat(jdbc.queryForList("EXPLAIN QUERY PLAN SELECT * FROM chat_message WHERE conversation_id = '' AND number < 100 AND thread IS NULL ORDER BY number DESC LIMIT 50"))
                .singleElement().asString().contains("(conversation_id=? AND thread=? AND number<?)");
    }

    @Test
    void aPersonsDevicesTakeTurnsInChatAndShareItsTime()
            throws Exception
    {
        clock.advance(Duration.ofMillis(3_600_000 - clock.millis() % 3_600_000));
        TestDevice jane = chatter(JANE, "jane-example", 1002);
        String janes = account(1002);
        ImmutableList.Builder<TestDevice> all = ImmutableList.<TestDevice>builder().add(jane);
        for (int index = 1; index < 10; index++) {
            TestDevice another = new TestDevice().speaksChat();
            macs.save(new MacEntity(another.id, another.keys.getPublic().getEncoded(), "Studio Mac", Account.Device.Kind.MAC, janes, clock.millis()));
            another.connect(port).greet(TestServerSocket.HOST);
            all.add(another);
        }

        // All but a moment of what they may take a minute is gone: the first search ends it for the rest, however many come at once.
        limits.workedInChat(janes, Limits.CHAT_WORK_A_MINUTE.minusNanos(1));
        for (TestDevice device : all.build()) {
            device.send(new Chat(new ChatFrame.Search("harbor", Optional.empty(), 0)));
            device.send(new ConnectGitHub("K7QF-2M9D-XW4H-PT6R", "s".repeat(43)));
        }
        int answered = 0;
        for (TestDevice device : all.build()) {
            // That its code is over comes after what it found, if it was let to search.
            ServerFrame heard = device.next();
            if (heard instanceof Chat) {
                answered++;
                heard = device.next();
            }
            assertThat(heard).isInstanceOf(GitHubConnected.class);
        }
        assertThat(answered).isEqualTo(1);
    }

    @Test
    void howeverManyChatsSomeoneIsInTheirDeviceHearsThem()
            throws Exception
    {
        clock.advance(Duration.ofMillis(3_600_000 - clock.millis() % 3_600_000));
        TestDevice jane = chatter(JANE, "jane-example", 1002);
        TestDevice sam = chatter(SAM, "sam-example", 1003);
        talk(account(1002), account(1003));
        jane.send(new Chat(new ChatFrame.CatchUp(IntStream.range(0, 5_000).mapToObj(index -> new ChatFrame.CatchUp.Seen(UUID.randomUUID(), 1)).toList())));
        assertThat(jane.talk(ChatFrame.CaughtUp.class, any -> true)).isNotNull();

        // So many with so much in them, or more of them than a person's devices may hear in a minute, wait until it's over.
        String share = Limits.share(account(1002), new ChatFrame.CatchUp(ImmutableList.of()));
        limits.toldInChat(share, Limits.CHAT_TOLD_A_MINUTE);
        assertThat(limits.mayCatchUp(share)).isFalse();
        // What others wrote is no reason to keep them from writing, or from leaving and blocking those who did.
        assertThat(limits.mayChat(account(1002), new ChatFrame.Block(1003), 100)).isTrue();
        aMinutePasses(jane, sam);
        IntStream.range(0, Limits.CHATS_CAUGHT_UP_A_MINUTE).forEach(ignored -> limits.mayCatchUp(share));
        jane.send(new Chat(new ChatFrame.CatchUp(ImmutableList.of())));
        assertThat(jane.pollTalk(300)).isNull();
        aMinutePasses(jane, sam);
        assertThat(jane.talk(ChatFrame.CaughtUp.class, any -> true)).isNotNull();
    }

    @Test
    void catchingUpCountsAsWorkAndNamesAsWords()
            throws Exception
    {
        clock.advance(Duration.ofMillis(3_600_000 - clock.millis() % 3_600_000));
        TestDevice jane = chatter(JANE, "jane-example", 1002);
        TestDevice sam = chatter(SAM, "sam-example", 1003);
        befriend(account(1002), account(1003));
        talk(account(1002), account(1003));
        // All but a moment of what it may take a minute is gone, so her chats wait. What she writes doesn't.
        limits.workedInChat(Limits.share(account(1002), new ChatFrame.CatchUp(ImmutableList.of())), Limits.CHAT_WORK_A_MINUTE.minusNanos(1));
        jane.send(new Chat(new ChatFrame.CatchUp(ImmutableList.of())));
        jane.send(new Chat(send(1003, "Are you there?")));
        assertThat(sam.talk(ChatFrame.Messages.class, heard -> heard.messages().getLast().text().equals("Are you there?"))).isNotNull();
        for (ChatFrame heard = jane.pollTalk(300); heard != null; heard = jane.pollTalk(300)) {
            assertThat(heard).isNotInstanceOf(ChatFrame.CaughtUp.class);
        }
        aMinutePasses(jane, sam);
        assertThat(jane.talk(ChatFrame.CaughtUp.class, any -> true)).isNotNull();

        // Each person whom a message reaches takes room here, as words do.
        UUID group = UUID.randomUUID();
        chats.handle(account(1002), new ChatFrame.NewGroup(group, "example/harbor", ImmutableList.of(1003L)));
        ChatFrame.Send named = send(UUID.fromString(jdbc.queryForObject("SELECT general_id FROM chat_group", String.class)), "@sam-example look");
        assertThat(chats.handle(account(1002), named).reached()).isEqualTo(1);
        assertThat(limits.mayChat(account(1002), named, 100)).isTrue();
        limits.reachedInChat(account(1002), (int) (Limits.CHAT_BYTES_A_DAY / Limits.REACHED_BYTES));
        assertThat(limits.mayChat(account(1002), named, 100)).isFalse();
    }

    @Test
    void whoeverWaitsForTheDatabaseComesBeforeWhoeverJustHadIt()
            throws Exception
    {
        for (int round = 0; round < 10; round++) {
            List<String> turns = Collections.synchronizedList(new ArrayList<>());
            Thread other = new Thread(() -> jdbc.execute((ConnectionCallback<Boolean>) ignored -> turns.add("whoever waited")));
            try (Connection ignored = database.getConnection()) {
                other.start();
                await(() -> other.getState() == Thread.State.WAITING || other.getState() == Thread.State.TIMED_WAITING);
            }
            jdbc.execute((ConnectionCallback<Boolean>) ignored -> turns.add("whoever just had it"));
            other.join();
            assertThat(turns).containsExactly("whoever waited", "whoever just had it");
        }
    }

    @Test
    void onlyADeletionTellsTheAdmins()
    {
        String admin = person("admin-example", 1001);
        accounts.findById(admin).ifPresent(account -> {
            account.admin(true);
            accounts.save(account);
        });
        String jane = person("jane-example", 1002);
        String sam = person("sam-example", 1003);
        befriend(jane, sam);
        ChatFrame.Send rude = send(talk(jane, sam), "You only waste our time");
        chats.handle(sam, rude);
        chats.handle(jane, new ChatFrame.Report(Optional.of(rude.id()), Optional.empty(), ChatFrame.Report.Reason.INSULT, Optional.empty(), false));
        assertThat(chats.handle(person("kim-example", 1004), new ChatFrame.Delete(rude.id())).changed()).isEmpty();
        assertThat(chats.handle(jane, new ChatFrame.Delete(rude.id())).changed()).doesNotContain(admin);
        assertThat(chats.handle(sam, new ChatFrame.Delete(rude.id())).changed()).contains(admin);
        assertThat(chats.handle(sam, new ChatFrame.Delete(rude.id())).changed()).isEmpty();
    }

    @Test
    void whatAnAdminHearsAgainCountsForWhoeverChangedIt()
            throws Exception
    {
        clock.advance(Duration.ofMillis(3_600_000 - clock.millis() % 3_600_000));
        TestDevice admin = chatter("root@example.com", "root-example", 1001);
        accounts.findById(account(1001)).ifPresent(account -> {
            account.admin(true);
            accounts.save(account);
        });
        TestDevice jane = chatter(JANE, "jane-example", 1002);
        String sam = person("sam-example", 1003);
        String kim = person("kim-example", 1004);
        befriend(sam, kim);
        fill(talk(sam, kim), sam, 20, "中".repeat(ChatFrame.MAX_TEXT));
        jdbc.queryForList("SELECT id FROM chat_message WHERE length(text) = ?", String.class, ChatFrame.MAX_TEXT)
                .forEach(id -> chats.handle(kim, new ChatFrame.Report(Optional.of(UUID.fromString(id)), Optional.empty(), ChatFrame.Report.Reason.SPAM, Optional.empty(), false)));

        // Jane's first words to the admin ask to be friends. Each time she changes them the admin hears a megabyte of reports again.
        ChatFrame.Send asks = send(1001, "Hi");
        jane.send(new Chat(asks));
        admin.chat(state -> !state.incoming().isEmpty());
        limits.toldInChat(account(1002), Limits.CHAT_TOLD_A_MINUTE - 1_000_000);
        assertThat(limits.mayChat(account(1002), asks, 100)).isTrue();
        jane.send(new Chat(new ChatFrame.Edit(asks.id(), "Hi there", Optional.empty())));
        admin.chat(state -> state.incoming().getFirst().note().equals(Optional.of("Hi there")));
        await(() -> !limits.mayChat(account(1002), asks, 100));

        // What others do brings none of it, though it says in how many groups the one they reported is, nor does a stranger who takes back no friendship.
        chats.handle(sam, new ChatFrame.NewGroup(UUID.randomUUID(), "example/harbor", ImmutableList.of()));
        aMinutePasses(admin, jane);
        jane.send(new Chat(new ChatFrame.Cancel(UUID.randomUUID())));
        assertThat(admin.pollChat(500)).isNull();
        assertThat(chats.handle(kim, new ChatFrame.Unfriend(1001)).changed()).isEmpty();
    }

    @Test
    void aBlockHoldsWhateverTheyTry()
    {
        String jane = person("jane-example", 1002);
        String sam = person("sam-example", 1003);
        befriend(jane, sam);
        UUID conversation = talk(jane, sam);
        ChatFrame.Send first = send(conversation, "See you there");
        chats.handle(sam, first);
        chats.handle(jane, new ChatFrame.Block(1003));

        // Words put into an old message, or into a reaction, reach her no more than new ones; taking his own back he still may.
        assertThat(chats.handle(sam, new ChatFrame.Edit(first.id(), "Why did you do that?", Optional.empty())).tells()).isEmpty();
        assertThat(chats.handle(sam, new ChatFrame.React(first.id(), "answer-me", true)).tells()).isEmpty();
        assertThat(told(chats.handle(sam, new ChatFrame.Delete(first.id())), jane, ChatFrame.Messages.class)).isNotEmpty();
        for (int index = 0; index < Chats.MOST_WITHHELD + 5; index++) {
            assertThat(told(chats.handle(sam, send(conversation, "Message " + index)), jane, ChatFrame.class)).isEmpty();
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM chat_message WHERE withheld = 1", Integer.class)).isEqualTo(Chats.MOST_WITHHELD);
        // Nor can he pin those, which would leave her no place for a pin and not show her why.
        for (String id : jdbc.queryForList("SELECT id FROM chat_message WHERE withheld = 1", String.class)) {
            assertThat(chats.handle(sam, new ChatFrame.Pin(UUID.fromString(id), true)).tells()).isEmpty();
        }
        chats.handle(jane, new ChatFrame.Unblock(1003));
        ChatFrame.Send hers = send(conversation, "See you then");
        chats.handle(jane, hers);
        assertThat(told(chats.handle(jane, new ChatFrame.Pin(hers.id(), true)), jane, ChatFrame.Pins.class)).isNotEmpty();
        chats.handle(jane, new ChatFrame.Block(1003));

        // Nor with a new account.
        devices.removePerson("sam-example@example.com");
        assertThat(chats.state(jane).orElseThrow().blocked()).isEmpty();
        String again = person("sam-example", 1003);
        assertThat(chats.state(jane).orElseThrow().blocked()).extracting(who -> who.github().login()).containsExactly("sam-example");
        assertThat(told(chats.handle(again, send(1002, "It's me")), jane, ChatFrame.class)).isEmpty();
        chats.handle(again, new ChatFrame.Ask(1002, Optional.empty()));
        assertThat(chats.state(jane).orElseThrow().incoming()).isEmpty();
        chats.handle(jane, new ChatFrame.Unblock(1003));
        assertThat(chats.state(jane).orElseThrow().blocked()).isEmpty();
    }

    @Test
    void aRequestStaysOneMessageAndOneAsk()
    {
        String jane = person("jane-example", 1002);
        String sam = person("sam-example", 1003);
        chats.handle(jane, new ChatFrame.Settings(new Privacy(Privacy.Who.ANYONE, Privacy.Who.ANYONE, true, true, true), ChatFrame.Notifications.DEFAULT));
        ChatFrame.Send first = send(1002, "Hi Jane");
        assertThat(told(chats.handle(sam, first), jane, ChatFrame.Messages.class)).hasSize(1);
        assertThat(chats.handle(sam, new ChatFrame.Edit(first.id(), "Answer me", Optional.empty())).tells()).isEmpty();
        for (int index = 0; index < Chats.ASKS_PER_PERSON; index++) {
            chats.handle(sam, new ChatFrame.Ask(1002, Optional.of("Note " + index)));
            chats.handle(sam, new ChatFrame.Cancel(chats.state(sam).orElseThrow().outgoing().getFirst().id()));
        }
        chats.handle(sam, new ChatFrame.Ask(1002, Optional.of("One more")));
        assertThat(chats.state(jane).orElseThrow().incoming()).isEmpty();
    }

    @Test
    void anAdminsMacTakesTheReportsHoweverLongTheirWordsAre()
    {
        String admin = person("admin-example", 1001);
        accounts.findById(admin).ifPresent(account -> {
            account.admin(true);
            accounts.save(account);
        });
        String sam = person("sam-example", 1003);
        for (int index = 0; index < 4; index++) {
            String reporter = person("person-" + index, 1100 + index);
            befriend(reporter, sam);
            UUID conversation = talk(reporter, sam);
            fill(conversation, sam, 30, "\ud83d\ude00".repeat(ChatFrame.MAX_TEXT / 2));
            jdbc.queryForList("SELECT id FROM chat_message WHERE conversation_id = ? AND number > 2", String.class, conversation.toString())
                    .forEach(id -> chats.handle(reporter, new ChatFrame.Report(Optional.of(UUID.fromString(id)), Optional.empty(), Reason.SPAM, Optional.empty(), false)));
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM chat_report", Integer.class)).isEqualTo(120);

        // Each of these characters goes out as six, and a device takes 6 MB at once. The rest follow once these are decided.
        List<ChatFrame.Reports.Waiting> waiting = chats.state(admin).orElseThrow().reports().orElseThrow().waiting();
        assertThat(waiting).isNotEmpty();
        assertThat(waiting.stream().flatMap(report -> report.said().stream()).mapToLong(said -> said.text().length()).sum()).isLessThan(1024 * 1024);
        waiting.forEach(report -> chats.handle(admin, new ChatFrame.Judge(report.id(), ChatFrame.Judge.Verdict.DISMISS)));
        assertThat(chats.state(admin).orElseThrow().reports().orElseThrow().waiting()).isNotEmpty().doesNotContainAnyElementsOf(waiting);
    }

    @Test
    void whatSomeoneTurnedOffStaysTheirs()
    {
        String jane = person("jane-example", 1002);
        String sam = person("sam-example", 1003);
        String kim = person("kim-example", 1004);
        chats.handle(sam, new ChatFrame.Settings(new Privacy(Privacy.Who.ANYONE, Privacy.Who.ANYONE, false, false, true), ChatFrame.Notifications.DEFAULT));

        // Nobody learns that he's here by trying his GitHub user.
        chats.handle(jane, new ChatFrame.Block(1003));
        chats.handle(jane, new ChatFrame.Report(Optional.empty(), Optional.of(1003L), Reason.SPAM, Optional.empty(), true));
        chats.handle(jane, new ChatFrame.Ask(1003, Optional.empty()));
        assertThat(chats.handle(jane, send(1003, "Are you here?")).tells()).isEmpty();
        assertThat(chats.state(jane).orElseThrow()).satisfies(state -> assertThat(ImmutableList.of(state.blocked().isEmpty(), state.outgoing().isEmpty())).containsOnly(true));

        // In a group they know each other, and he may be asked.
        UUID group = UUID.randomUUID();
        befriend(kim, jane);
        chats.handle(kim, new ChatFrame.NewGroup(group, "example/harbor", ImmutableList.of(1002L)));
        String code = chats.handle(kim, new ChatFrame.Link(group, 1, Optional.empty())).answers().stream()
                .map(ChatFrame.Linked.class::cast).findFirst().orElseThrow().code();
        chats.handle(sam, new ChatFrame.Join(code));
        chats.handle(jane, new ChatFrame.Ask(1003, Optional.empty()));
        chats.handle(sam, new ChatFrame.Ask(1002, Optional.empty()));
        assertThat(chats.state(jane).orElseThrow().friends()).extracting(who -> who.github().login()).contains("sam-example");

        // With receipts off, the other hears nothing when he reads.
        UUID conversation = talk(jane, sam);
        assertThat(chats.handle(sam, new ChatFrame.Read(conversation, 99)).tells()).extracting(Chats.Tell::accountId).containsOnly(sam);
        assertThat(chats.handle(jane, new ChatFrame.Read(conversation, 99)).tells()).extracting(Chats.Tell::accountId).contains(sam);

        // Kim can't tell from what her words reach that he blocked her, and what she named him in before waits for him no more.
        UUID general = UUID.fromString(jdbc.queryForObject("SELECT general_id FROM chat_group", String.class));
        assertThat(told(chats.handle(kim, send(general, "@sam-example hey")), sam, ChatFrame.Conversation.class).getLast().mentions()).isEqualTo(1);
        chats.handle(sam, new ChatFrame.Block(1004));
        assertThat(chats.catchUp(sam, general, Optional.empty())).filteredOn(ChatFrame.Conversation.class::isInstance).singleElement()
                .satisfies(view -> assertThat(ImmutableList.of(((ChatFrame.Conversation) view).unread(), ((ChatFrame.Conversation) view).mentions())).containsOnly(0));
        Chats.Handled named = chats.handle(kim, send(general, "@sam-example @jane-example look"));
        assertThat(told(named, kim, ChatFrame.Messages.class).getFirst().messages().getFirst().reaches()).isEmpty();
        assertThat(told(named, sam, ChatFrame.Messages.class).getFirst().messages().getFirst().reaches()).isEmpty();
        assertThat(told(named, jane, ChatFrame.Messages.class).getFirst().messages().getFirst().reaches()).containsExactly(1002L);
    }

    @Test
    void someoneWhoWroteALotLeavesAtOnceAndASuspendedPersonsPhoneStaysQuiet()
            throws Exception
    {
        String jane = person("jane-example", 1002);
        String sam = person("sam-example", 1003);
        befriend(jane, sam);
        UUID group = UUID.randomUUID();
        UUID topic = UUID.randomUUID();
        chats.handle(jane, new ChatFrame.NewGroup(group, "example/harbor", ImmutableList.of(1003L)));
        chats.handle(jane, new ChatFrame.NewTopic(topic, group, "Release 1.8"));
        ChatFrame.Send first = send(topic, "Shall we cut it?");
        chats.handle(jane, first);
        chats.handle(sam, new ChatFrame.Send(UUID.randomUUID(), Optional.of(topic), Optional.empty(), "Yes", Optional.empty(), Optional.of(first.id()),
                ImmutableList.of(), Optional.empty()));
        fill(topic, sam, 4_000, "Nightly run");
        long seen = jdbc.queryForObject("SELECT changes FROM chat_conversation WHERE id = ?", Long.class, topic.toString());
        // Not one for each message; what the server's own round asks meanwhile counts too.
        assertThat(statements(() -> devices.removePerson("sam-example@example.com"))).isLessThan(100);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM chat_message WHERE from_id = ? AND deleted = 0 AND event IS NULL", Integer.class, sam)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM chat_message WHERE text = 'Nightly run'", Integer.class)).isZero();
        // Whoever was away hears of it, and that nobody answers in the thread any more.
        assertThat(jdbc.queryForObject("SELECT change_number FROM chat_message WHERE id = ?", Long.class, first.id().toString())).isGreaterThan(seen);
        assertThat(chats.catchUp(jane, topic, Optional.of(seen))).filteredOn(ChatFrame.Messages.class::isInstance).isNotEmpty();

        TestDevice kim = chatter("kim@example.com", "kim-example", 1004);
        TestDevice phone = new TestDevice().speaksChat();
        kim.send(kim.member(phone, clock.millis()));
        await(() -> devices.admitted(phone.id).isPresent());
        phone.connect(port).greet(TestServerSocket.HOST);
        phone.send(new PushToken(new byte[] {1, 2, 3}, "io.github.shifting-labs.shifting.iphone", PushToken.Environment.DEVELOPMENT));
        await(() -> !devices.chatPushTokens(account(1004)).isEmpty());
        devices.suspend("kim@example.com");
        assertThat(devices.chatPushTokens(account(1004))).isEmpty();
    }

    /** Someone with a GitHub user and no devices, for the rules of chat alone. */
    private String person(String login, long githubId)
    {
        AccountEntity account = new AccountEntity(UUID.randomUUID(), login + "@example.com", false, UUID.randomUUID(), clock.millis());
        account.github(new GitHubUser(githubId, login));
        return accounts.save(account).getId();
    }

    /** The same with a device, connected, that speaks chat. */
    private TestDevice chatter(String email, String login, long githubId)
            throws Exception
    {
        TestDevice device = member(email, false, new TestDevice().speaksChat());
        AccountEntity account = accounts.findByEmail(email).orElseThrow();
        account.github(new GitHubUser(githubId, login));
        accounts.save(account);
        return device;
    }

    private String account(long githubId)
    {
        return accounts.findByGithubId(githubId).orElseThrow().getId();
    }

    private void befriend(String one, String other)
    {
        chats.handle(one, new ChatFrame.Ask(accounts.findById(other).orElseThrow().getGitHub().orElseThrow().id(), Optional.empty()));
        chats.handle(other, new ChatFrame.Ask(accounts.findById(one).orElseThrow().getGitHub().orElseThrow().id(), Optional.empty()));
    }

    /** Two people's conversation, open to both. */
    private UUID talk(String one, String other)
    {
        Chats.Handled first = chats.handle(one, send(accounts.findById(other).orElseThrow().getGitHub().orElseThrow().id(), "Hi"));
        UUID conversation = told(first, one, ChatFrame.Conversation.class).getLast().id();
        chats.handle(other, send(conversation, "Hello"));
        return conversation;
    }

    private static ChatFrame.Send send(long githubId, String text)
    {
        return new ChatFrame.Send(UUID.randomUUID(), Optional.empty(), Optional.of(githubId), text, Optional.empty(), Optional.empty(), ImmutableList.of(), Optional.empty());
    }

    private static ChatFrame.Send send(UUID conversation, String text)
    {
        return new ChatFrame.Send(UUID.randomUUID(), Optional.of(conversation), Optional.empty(), text, Optional.empty(), Optional.empty(), ImmutableList.of(), Optional.empty());
    }

    private static <T extends ChatFrame> List<T> told(Chats.Handled handled, String accountId, Class<T> kind)
    {
        return handled.tells().stream().filter(tell -> tell.accountId().equals(accountId)).map(Chats.Tell::frame).filter(kind::isInstance).map(kind::cast).toList();
    }

    /** The pins a device heard of each chat that has any. */
    private static List<ChatFrame.Pins> pins(TestDevice device)
    {
        return ImmutableList.copyOf(device.log).stream()
                .filter(Chat.class::isInstance)
                .map(frame -> ((Chat) frame).frame())
                .filter(frame -> frame instanceof ChatFrame.Pins pins && !pins.pins().isEmpty())
                .map(ChatFrame.Pins.class::cast)
                .toList();
    }

    private ChatFrame.Searched search(String accountId, String query)
    {
        return (ChatFrame.Searched) chats.handle(accountId, new ChatFrame.Search(query, Optional.empty(), 0)).answers().getFirst();
    }

    /** So many messages of someone's after those a conversation has, as if sent one after another. */
    private void fill(UUID conversation, String from, int count, String text)
    {
        long last = jdbc.queryForObject("SELECT MAX(messages, changes) FROM chat_conversation WHERE id = ?", Long.class, conversation.toString());
        jdbc.batchUpdate("INSERT INTO chat_message (id, conversation_id, number, change_number, from_id, text, sent_at, deleted, withheld) VALUES (?, ?, ?, ?, ?, ?, ?, 0, 0)",
                IntStream.rangeClosed(1, count)
                        .mapToObj(index -> new Object[] {UUID.randomUUID().toString(), conversation.toString(), last + index, last + index, from, text, clock.millis() + index})
                        .toList());
        jdbc.update("UPDATE chat_conversation SET messages = ?, changes = ? WHERE id = ?", last + count, last + count, conversation.toString());
    }

    /** How many statements something takes, which is what makes everyone else wait: the database does one after another. */
    private long statements(Runnable something)
    {
        Statistics statistics = entities.unwrap(SessionFactory.class).getStatistics();
        statistics.setStatisticsEnabled(true);
        statistics.clear();
        something.run();
        return statistics.getPrepareStatementCount();
    }

    /** The processor time something takes, the database's too, however busy the computer is with other things. */
    private static Duration cost(Runnable something)
    {
        long before = ManagementFactory.getThreadMXBean().getCurrentThreadCpuTime();
        something.run();
        return Duration.ofNanos(ManagementFactory.getThreadMXBean().getCurrentThreadCpuTime() - before);
    }

    /** Someone with an account here, and its first device, connected. */
    private TestDevice member(String email, boolean admin, TestDevice device)
            throws Exception
    {
        AccountEntity account = accounts.save(new AccountEntity(UUID.randomUUID(), email, admin, device.id, clock.millis()));
        macs.save(new MacEntity(device.id, device.keys.getPublic().getEncoded(), "Studio Mac", Account.Device.Kind.MAC, account.getId(), clock.millis()));
        device.connect(port).greet(TestServerSocket.HOST);
        return device;
    }

    private TestDevice phoneOf(TestDevice mac)
            throws Exception
    {
        TestDevice phone = new TestDevice();
        mac.send(mac.member(phone, clock.millis()));
        await(() -> devices.admitted(phone.id).isPresent());
        return phone;
    }

    /** A minute and a bit, in steps that each device answers a ping in: the server cuts off whoever says nothing for a minute. */
    private void aMinutePasses(TestDevice... connected)
            throws InterruptedException
    {
        for (int index = 0; index < 3; index++) {
            clock.advance(Duration.ofSeconds(26));
            for (TestDevice device : connected) {
                device.pinged();
            }
        }
    }

    /** What signing in with this email gives this device, without the pages. */
    private String signInCode(TestDevice device, String email)
    {
        // Their account is one that this sign-in opened, or none yet.
        SignedIn person = new SignedIn("google:" + email, email, Optional.empty());
        String code = devices.makeInviteCodes(1, Optional.empty()).getFirst();
        assertThat(devices.register(person, Optional.of(code))).isNotNull();
        return ((Devices.Code) devices.signIn(person, Devices.keyHash(device.keys.getPublic().getEncoded()))).code();
    }

    private static void await(BooleanSupplier done)
            throws InterruptedException
    {
        for (int tries = 0; !done.getAsBoolean(); tries++) {
            assertThat(tries).isLessThan(100);
            Thread.sleep(50);
        }
    }

    private static Path folder()
    {
        try {
            return Files.createTempDirectory("shifting-server-hostile");
        }
        catch (IOException failed) {
            throw new UncheckedIOException(failed);
        }
    }
}
