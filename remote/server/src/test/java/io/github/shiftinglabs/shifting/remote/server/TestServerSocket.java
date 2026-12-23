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
import com.google.common.collect.ImmutableListMultimap;
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.remote.protocol.AccountEntry;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.Conversation.Member;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.Conversation.Status;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.Judge;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.Judge.Verdict;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.Notifications;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.Privacy;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.Report.Reason;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.Reported;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.Reported.Standing;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.Reports;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.Reports.Waiting.Subject;
import io.github.shiftinglabs.shifting.remote.protocol.GitHubUser;
import io.github.shiftinglabs.shifting.remote.protocol.SealingKey;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Account;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.ActivityEnded;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.ActivityToken;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.ActivityUpdate;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Asleep;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.CaughtUp;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Chat;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.ConnectGitHub;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Decide;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.DeleteAccount;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Delivered;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Envelope;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Exchange;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Full;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Hello;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Invitation;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Invited;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Join;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Key;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Leave;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Manage;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.People;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Presence;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.PushFailed;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.PushToken;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Pushed;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Received;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Request;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Revoke;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Taken;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Welcome;
import io.github.shiftinglabs.shifting.remote.server.chat.Chats;
import io.github.shiftinglabs.shifting.remote.server.chat.repository.ChatBlockRepository;
import io.github.shiftinglabs.shifting.remote.server.chat.repository.ChatConversationRepository;
import io.github.shiftinglabs.shifting.remote.server.chat.repository.ChatFriendRepository;
import io.github.shiftinglabs.shifting.remote.server.chat.repository.ChatGroupMemberRepository;
import io.github.shiftinglabs.shifting.remote.server.chat.repository.ChatGroupRepository;
import io.github.shiftinglabs.shifting.remote.server.chat.repository.ChatMemberRepository;
import io.github.shiftinglabs.shifting.remote.server.chat.repository.ChatMessageRepository;
import io.github.shiftinglabs.shifting.remote.server.chat.repository.ChatPersonRepository;
import io.github.shiftinglabs.shifting.remote.server.chat.repository.ChatReachRepository;
import io.github.shiftinglabs.shifting.remote.server.chat.repository.ChatReactionRepository;
import io.github.shiftinglabs.shifting.remote.server.chat.repository.ChatReportRepository;
import io.github.shiftinglabs.shifting.remote.server.chat.repository.ChatRequestRepository;
import io.github.shiftinglabs.shifting.remote.server.entity.AccountEntity;
import io.github.shiftinglabs.shifting.remote.server.entity.MacEntity;
import io.github.shiftinglabs.shifting.remote.server.repository.AccountEntryRepository;
import io.github.shiftinglabs.shifting.remote.server.repository.AccountRepository;
import io.github.shiftinglabs.shifting.remote.server.repository.ActivityTokenRepository;
import io.github.shiftinglabs.shifting.remote.server.repository.InviteRepository;
import io.github.shiftinglabs.shifting.remote.server.repository.JoinRequestRepository;
import io.github.shiftinglabs.shifting.remote.server.repository.MacRepository;
import io.github.shiftinglabs.shifting.remote.server.repository.MemberRepository;
import io.github.shiftinglabs.shifting.remote.server.repository.PushTokenRepository;
import io.github.shiftinglabs.shifting.remote.server.repository.SealingKeyRepository;
import io.github.shiftinglabs.shifting.remote.server.repository.SetupCodeRepository;
import io.github.shiftinglabs.shifting.remote.server.repository.WaitingEnvelopeRepository;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.IntStream;
import java.util.stream.LongStream;
import java.util.stream.Stream;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static io.github.shiftinglabs.shifting.support.DeviceSignatures.pairingKey;
import static java.nio.charset.StandardCharsets.ISO_8859_1;
import static java.nio.charset.StandardCharsets.UTF_8;
import static java.util.concurrent.CompletableFuture.completedFuture;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "shifting.server.host=" + TestServerSocket.HOST,
        "shifting.server.admin=" + TestServerSocket.ADMIN,
        "shifting.server.behind-proxy=true",
        "shifting.server.contact=admins@example.com",
        "shifting.server.hello-timeout=2s",
        "shifting.server.tick=100"})
@ExtendWith(OutputCaptureExtension.class)
class TestServerSocket
{
    static final String HOST = "test.example";
    static final String ADMIN = "admin@example.com";
    private static final String JANE = "jane@example.com";
    private static final String SAM = "sam@example.com";
    private static final GitHubUser ADMIN_GITHUB = new GitHubUser(1001, "admin-example");
    private static final GitHubUser JANE_GITHUB = new GitHubUser(1002, "jane-example");
    private static final GitHubUser SAM_GITHUB = new GitHubUser(1003, "sam-example");
    private static final GitHubUser LEE_GITHUB = new GitHubUser(1005, "lee-example");
    private static final Path DATA = temporaryFolder();
    private static final PushToken TOKEN = new PushToken(new byte[] {1, 2, 3}, "io.github.shifting-labs.shifting.iphone", PushToken.Environment.DEVELOPMENT);
    private static final String ACTIVITY_TOPIC = "io.github.shifting-labs.shifting.iphone.push-type.liveactivity";

    @LocalServerPort
    private int port;
    @Autowired
    private Devices devices;
    @Autowired
    private Commands commands;
    @Autowired
    private TestClock clock;
    @Autowired
    private AccountRepository accounts;
    @Autowired
    private InviteRepository invites;
    @Autowired
    private AccountEntryRepository entries;
    @Autowired
    private MacRepository macs;
    @Autowired
    private SetupCodeRepository setupCodes;
    @Autowired
    private JoinRequestRepository joins;
    @Autowired
    private MemberRepository members;
    @Autowired
    private SealingKeyRepository sealingKeys;
    @Autowired
    private PushTokenRepository pushTokens;
    @Autowired
    private ActivityTokenRepository activityTokens;
    @Autowired
    private TestPushes pushes;
    @Autowired
    private WaitingEnvelopeRepository waitingEnvelopes;
    @Autowired
    private Chats chats;
    @Autowired
    private ChatPersonRepository chatPeople;
    @Autowired
    private ChatFriendRepository chatFriends;
    @Autowired
    private ChatRequestRepository chatRequests;
    @Autowired
    private ChatBlockRepository chatBlocks;
    @Autowired
    private ChatConversationRepository chatConversations;
    @Autowired
    private ChatGroupMemberRepository chatGroupMembers;
    @Autowired
    private ChatGroupRepository chatGroups;
    @Autowired
    private ChatReachRepository chatReaches;
    @Autowired
    private ChatMemberRepository chatMembers;
    @Autowired
    private ChatMessageRepository chatMessages;
    @Autowired
    private ChatReactionRepository chatReactions;
    @Autowired
    private ChatReportRepository chatReports;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private EntityManagerFactory entities;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry)
    {
        registry.add("spring.datasource.url", () -> "jdbc:sqlite:" + DATA.resolve("server.db") + "?journal_mode=WAL&busy_timeout=30000");
    }

    /** The system clock, moved on by tests that need a day to pass. */
    static final class TestClock
            extends Clock
    {
        final AtomicLong ahead = new AtomicLong();

        void advance(Duration duration)
        {
            ahead.addAndGet(duration.toMillis());
        }

        @Override
        public long millis()
        {
            return System.currentTimeMillis() + ahead.get();
        }

        @Override
        public Instant instant()
        {
            return Instant.ofEpochMilli(millis());
        }

        @Override
        public ZoneId getZone()
        {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone)
        {
            throw new UnsupportedOperationException();
        }
    }

    /** Apple, as far as these tests need it: takes or refuses each push, and remembers which envelopes it was asked to push. */
    static final class TestPushes
            implements Pushes
    {
        private final AtomicBoolean takes = new AtomicBoolean();
        private final List<UUID> asked = new CopyOnWriteArrayList<>();
        private final List<ActivityUpdate> activities = new CopyOnWriteArrayList<>();
        private final List<Chats.Alert> chats = new CopyOnWriteArrayList<>();

        @Override
        public CompletableFuture<Boolean> alert(PushToken to, Envelope envelope)
        {
            asked.add(envelope.id());
            return completedFuture(takes.get());
        }

        @Override
        public CompletableFuture<Boolean> chat(UUID phoneId, PushToken to, Chats.Alert alert)
        {
            chats.add(alert);
            return completedFuture(takes.get());
        }

        @Override
        public CompletableFuture<Boolean> activity(PushToken to, ActivityUpdate update)
        {
            activities.add(update);
            return completedFuture(takes.get());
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
        TestPushes testPushes()
        {
            return new TestPushes();
        }
    }

    @BeforeEach
    void empty()
    {
        accounts.deleteAllInBatch();
        invites.deleteAllInBatch();
        entries.deleteAllInBatch();
        macs.deleteAllInBatch();
        setupCodes.deleteAllInBatch();
        joins.deleteAllInBatch();
        members.deleteAllInBatch();
        sealingKeys.deleteAllInBatch();
        pushTokens.deleteAllInBatch();
        activityTokens.deleteAllInBatch();
        chatPeople.deleteAllInBatch();
        chatFriends.deleteAllInBatch();
        chatRequests.deleteAllInBatch();
        chatBlocks.deleteAllInBatch();
        chatReactions.deleteAllInBatch();
        chatReports.deleteAll();
        chatReaches.deleteAllInBatch();
        chatMessages.deleteAllInBatch();
        chatMembers.deleteAllInBatch();
        chatConversations.deleteAllInBatch();
        chatGroupMembers.deleteAllInBatch();
        chatGroups.deleteAllInBatch();
    }

    @AfterEach
    void now()
    {
        clock.ahead.set(0);
        pushes.takes.set(false);
        pushes.asked.clear();
        pushes.activities.clear();
        pushes.chats.clear();
    }

    @Test
    void aPhoneAndAMacPassSealedEnvelopesThatTheServerKeepsOnlyUntilTheyArrive(CapturedOutput output)
            throws Exception
    {
        long now = System.currentTimeMillis();
        TestDevice mac = admin();
        mac.send(mac.sealingKey(now));
        TestDevice phone = new TestDevice();
        mac.send(mac.member(phone, now));
        await(() -> devices.admitted(phone.id).isPresent());

        // A phone of an admin's account is an admin's device too.
        Welcome welcome = phone.connect(port).greet(HOST);
        assertThat(welcome.admin()).isTrue();
        assertThat(welcome.keys()).hasSize(1);
        assertThat(SealingKey.open(welcome.keys().getFirst(), pairingKey(mac.keys.getPublic().getEncoded())).deviceId()).isEqualTo(mac.id);
        phone.send(phone.sealingKey(now));
        assertThat(mac.next()).isInstanceOf(Key.class);

        byte[] sealed = "words the server must never keep".getBytes(UTF_8);
        UUID id = UUID.randomUUID();
        phone.send(phone.envelope(id, mac, sealed));
        assertThat(phone.next()).isEqualTo(new Taken(id));
        Envelope arrived = (Envelope) mac.next();
        assertThat(arrived.sealed()).isEqualTo(sealed);
        assertThat(arrived.from()).isEqualTo(phone.id);
        mac.send(new Received(id));
        assertThat(phone.next()).isEqualTo(new Delivered(id));
        assertThat(waitingEnvelopes.findById(id.toString())).isEmpty();

        // A resend is passed on once.
        phone.send(phone.envelope(id, mac, sealed));
        assertThat(phone.next()).isEqualTo(new Taken(id));
        assertThat(mac.poll(300)).isNull();

        // One for a recipient that isn't connected waits for it on the server's disk, as sealed as it came.
        TestDevice away = new TestDevice();
        mac.send(mac.member(away, now));
        await(() -> devices.admitted(away.id).isPresent());
        UUID waiting = UUID.randomUUID();
        byte[] kept = "sealed for a phone that's away".getBytes(UTF_8);
        mac.send(mac.envelope(waiting, away, kept));
        assertThat(mac.next()).isEqualTo(new Taken(waiting));
        assertThat(waitingEnvelopes.findById(waiting.toString())).hasValueSatisfying(row -> assertThat(row.getSealed()).isEqualTo(kept));

        // Its database holds only what still waits, and its log none of what was sealed.
        String encoded = Base64.getEncoder().encodeToString(sealed);
        assertThat(database()).doesNotContain("words the server must never keep").doesNotContain(encoded);
        assertThat(output.getAll()).doesNotContain("words the server must never keep").doesNotContain(encoded)
                .doesNotContain("sealed for a phone that's away").doesNotContain(Base64.getEncoder().encodeToString(kept));
    }

    @Test
    void passingAnEnvelopeOnAsksTheDatabaseLittle()
            throws Exception
    {
        long now = System.currentTimeMillis();
        TestDevice mac = admin();
        TestDevice phone = new TestDevice();
        mac.send(mac.member(phone, now));
        await(() -> devices.admitted(phone.id).isPresent());
        phone.connect(port).greet(HOST);
        Statistics statistics = entities.unwrap(SessionFactory.class).getStatistics();
        statistics.setStatisticsEnabled(true);
        statistics.clear();
        for (int sent = 0; sent < 50; sent++) {
            UUID id = UUID.randomUUID();
            phone.send(phone.envelope(id, mac, "sealed".getBytes(UTF_8)));
            ServerFrame heard = mac.next();
            while (!(heard instanceof Envelope)) {
                heard = mac.next();
            }
            mac.send(new Received(id));
        }
        // Who sent it and to whom it may go would be a dozen more each time.
        assertThat(statistics.getPrepareStatementCount() / 50).isLessThan(12);
    }

    @Test
    void peersHearWhenADeviceConnectsGoesToSleepOrGoesAway()
            throws Exception
    {
        long now = System.currentTimeMillis();
        TestDevice mac = admin();
        TestDevice phone = new TestDevice();
        mac.send(mac.member(phone, now));
        await(() -> devices.admitted(phone.id).isPresent());

        // Welcomed, the phone hears its Mac is connected, and the Mac hears the phone is.
        assertThat(phone.connect(port).greet(HOST).peers()).singleElement().satisfies(presence -> {
            assertThat(presence.deviceId()).isEqualTo(mac.id);
            assertThat(presence.state()).isEqualTo(Presence.State.CONNECTED);
        });
        Presence connected = mac.presence();
        assertThat(connected.deviceId()).isEqualTo(phone.id);
        assertThat(connected.state()).isEqualTo(Presence.State.CONNECTED);
        assertThat(connected.since()).isBetween(now, clock.millis());

        // On its way to sleep the Mac says so, and stays asleep once its connection closes.
        mac.send(new Asleep());
        Presence asleep = phone.presence();
        assertThat(asleep.deviceId()).isEqualTo(mac.id);
        assertThat(asleep.state()).isEqualTo(Presence.State.ASLEEP);
        mac.close();
        assertThat(phone.pollPresence(300)).isNull();

        // Back, it hears the phone is there, and the phone hears it at once; closing without a word is away.
        TestDevice back = mac.twin().connect(port);
        assertThat(back.greet(HOST).peers()).singleElement().isEqualTo(connected);
        assertThat(phone.presence().state()).isEqualTo(Presence.State.CONNECTED);
        back.close();
        Presence away = phone.presence();
        assertThat(away.state()).isEqualTo(Presence.State.AWAY);

        // A phone that comes later hears where its Mac went and since when; only a Mac goes to sleep.
        phone.close();
        TestDevice later = phone.twin().connect(port);
        assertThat(later.greet(HOST).peers()).containsExactly(away);
        later.send(new Asleep());
        assertThat(later.closeCode()).isEqualTo(4400);
        // Nor does it say who its person is on GitHub.
        TestDevice again = phone.twin().connect(port);
        again.greet(HOST);
        again.send(new ConnectGitHub("K7QF-2M9D-XW4H-PT6R", "s".repeat(43)));
        assertThat(again.closeCode()).isEqualTo(4400);
    }

    @Test
    void aDeviceThatConnectsGetsWhatWaitedThenCatchesUp()
            throws Exception
    {
        long now = System.currentTimeMillis();
        TestDevice mac = admin();
        TestDevice phone = new TestDevice();
        mac.send(mac.member(phone, now));
        await(() -> devices.admitted(phone.id).isPresent());

        // While the phone is away, the Mac's envelopes wait; a newer status replaces the older one, and a resend is kept once.
        UUID receipt = UUID.randomUUID();
        UUID oldStatus = UUID.randomUUID();
        UUID status = UUID.randomUUID();
        mac.send(mac.envelope(receipt, phone, "receipt".getBytes(UTF_8)));
        mac.send(mac.envelope(oldStatus, phone, "old status".getBytes(UTF_8), "status"));
        mac.send(mac.envelope(status, phone, "status".getBytes(UTF_8), "status"));
        mac.send(mac.envelope(receipt, phone, "receipt".getBytes(UTF_8)));
        for (UUID id : ImmutableList.of(receipt, oldStatus, status, receipt)) {
            assertThat(mac.next()).isEqualTo(new Taken(id));
        }

        // Connecting, it gets them in order, then caughtUp, then live envelopes.
        phone.connect(port).greet(HOST);
        phone.caughtUp();
        assertThat(ids(phone.log)).containsExactly(receipt, status);
        assertThat(phone.log.getLast()).isInstanceOf(CaughtUp.class);
        UUID live = UUID.randomUUID();
        mac.send(mac.envelope(live, phone, "live".getBytes(UTF_8)));
        assertThat(((Envelope) phone.next()).id()).isEqualTo(receipt);
        assertThat(((Envelope) phone.next()).id()).isEqualTo(status);
        assertThat(((Envelope) phone.next()).id()).isEqualTo(live);

        // Confirmed, an envelope stops waiting; what wasn't confirmed comes again on the next connection.
        phone.send(new Received(receipt));
        assertThat(mac.next()).isEqualTo(new Taken(live));
        assertThat(mac.next()).isEqualTo(new Delivered(receipt));
        phone.close();
        TestDevice again = phone.twin().connect(port);
        again.greet(HOST);
        again.caughtUp();
        assertThat(ids(again.log)).containsExactly(status, live);
    }

    @Test
    void aDeviceThatStopsReadingHoldsUpNobodyElse()
            throws Exception
    {
        long now = System.currentTimeMillis();
        TestDevice mac = admin();
        TestDevice phone = new TestDevice();
        mac.send(mac.member(phone, now));
        await(() -> devices.admitted(phone.id).isPresent());
        phone.connect(port).greet(HOST);
        phone.caughtUp();
        assertThat(mac.presence().state()).isEqualTo(Presence.State.CONNECTED);

        // Its network takes the first few megabytes. The rest waits in its mailbox, while its Mac goes on.
        phone.stopReading();
        List<UUID> sent = new ArrayList<>();
        for (int index = 0; index < 8; index++) {
            sent.add(UUID.randomUUID());
            mac.send(mac.envelope(sent.getLast(), phone, new byte[3 * 1024 * 1024]));
            assertThat(mac.next()).isEqualTo(new Taken(sent.getLast()));
        }

        // Its Mac's comings and goings, which it's told of, hold up nobody else's.
        TestDevice back = mac.twin().connect(port);
        back.greet(HOST);
        TestDevice jane = new TestDevice().connect(port);
        jane.join(devices.invite(Optional.of(ADMIN), JANE, Optional.empty()).orElseThrow().code(), HOST);
        jane.caughtUp();

        // Past what may wait for it in memory it's cut off, which its Mac hears.
        for (int index = 0; index < 600; index++) {
            back.send(new Exchange(phone.id, new byte[ServerFrame.MAX_EXCHANGE_BYTES]));
        }
        assertThat(back.presence().state()).isEqualTo(Presence.State.AWAY);

        // Reading again, it gets everything, in order.
        TestDevice again = phone.twin().connect(port);
        again.greet(HOST);
        again.caughtUp();
        assertThat(ids(again.log)).containsExactlyElementsOf(sent);
    }

    @Test
    void whatWaitsIsOnDiskSoItOutlivesARestart()
            throws Exception
    {
        long now = System.currentTimeMillis();
        TestDevice mac = admin();
        TestDevice phone = new TestDevice();
        mac.send(mac.member(phone, now));
        await(() -> devices.admitted(phone.id).isPresent());
        TestDevice host = new TestDevice().asHost().connect(port);
        assertThat(((Request) host.ask(ADMIN, true, HOST)).state()).isEqualTo(Request.State.WAITING);
        mac.account(account -> !account.waiting().isEmpty());
        mac.send(mac.approve(host, TestDevice.name(ADMIN), mac.id, now));
        assertThat(host.next()).isInstanceOf(Welcome.class);
        host.close();

        // The Mac's status for its phone waits on disk, so a new server process finds it, and so does a call to the host.
        UUID status = UUID.randomUUID();
        UUID call = UUID.randomUUID();
        mac.send(mac.envelope(status, phone, "status".getBytes(UTF_8), "status"));
        assertThat(mac.next()).isEqualTo(new Taken(status));
        mac.send(mac.envelope(call, host, "call".getBytes(UTF_8)));
        assertThat(mac.next()).isEqualTo(new Taken(call));
        assertThat(waitingEnvelopes.findById(status.toString()).orElseThrow().getRecipient()).isEqualTo(phone.id.toString());
        assertThat(waitingEnvelopes.findById(call.toString()).orElseThrow().getRecipient()).isEqualTo(host.id.toString());

        // Each reaches its device when it connects; the phone's receipt tells the Mac, read from what waited on disk.
        TestDevice back = host.twin().connect(port);
        back.greet(HOST);
        back.caughtUp();
        assertThat(ids(back.log)).containsExactly(call);
        phone.connect(port).greet(HOST);
        phone.caughtUp();
        assertThat(ids(phone.log)).containsExactly(status);
        phone.send(new Received(status));
        assertThat(mac.next()).isEqualTo(new Delivered(status));
        assertThat(waitingEnvelopes.findById(status.toString())).isEmpty();
    }

    @Test
    void aFullMailboxRefusesTheNextEnvelope()
            throws Exception
    {
        long now = System.currentTimeMillis();
        TestDevice mac = admin();
        TestDevice phone = new TestDevice();
        mac.send(mac.member(phone, now));
        await(() -> devices.admitted(phone.id).isPresent());
        for (int index = 0; index < Mailboxes.MOST_ENVELOPES; index++) {
            mac.send(mac.envelope(UUID.randomUUID(), phone, new byte[] {1}));
            assertThat(mac.next()).isInstanceOf(Taken.class);
        }
        UUID refused = UUID.randomUUID();
        mac.send(mac.envelope(refused, phone, new byte[] {1}));
        assertThat(mac.next()).isEqualTo(new Full(refused));
    }

    @Test
    void aPhonesPushTokenLastsAWeekFromItsLastWordAndGoesWithThePhone()
            throws Exception
    {
        long now = System.currentTimeMillis();
        TestDevice mac = admin();
        TestDevice phone = new TestDevice();
        mac.send(mac.member(phone, now));
        await(() -> devices.admitted(phone.id).isPresent());
        phone.connect(port).greet(HOST);
        phone.send(TOKEN);
        await(() -> devices.pushToken(phone.id).isPresent());
        PushToken kept = devices.pushToken(phone.id).orElseThrow();
        assertThat(kept.token()).isEqualTo(TOKEN.token());
        assertThat(kept.topic()).isEqualTo(TOKEN.topic());
        assertThat(kept.environment()).isEqualTo(PushToken.Environment.DEVELOPMENT);
        // A Mac has none to give. Asked before the clock moves on, which lets the server's tick close the Mac as silent.
        mac.send(TOKEN);
        assertThat(mac.closeCode()).isEqualTo(4400);

        // Said again six days on, it lasts a week from then; then, unrenewed, it's gone and tidied away.
        clock.advance(Duration.ofDays(6));
        devices.savePushToken(phone.id, TOKEN, false);
        clock.advance(Duration.ofDays(6));
        assertThat(devices.pushToken(phone.id)).isPresent();
        clock.advance(Duration.ofDays(2));
        assertThat(devices.pushToken(phone.id)).isEmpty();
        devices.tidy();
        assertThat(pushTokens.count()).isZero();

        // A token Apple says is wrong goes, but not one the phone has sent since.
        PushToken newer = new PushToken(new byte[] {4, 5, 6}, TOKEN.topic(), TOKEN.environment());
        devices.savePushToken(phone.id, newer, false);
        devices.dropPushToken(phone.id, TOKEN);
        assertThat(devices.pushToken(phone.id)).isPresent();
        devices.dropPushToken(phone.id, newer);
        assertThat(devices.pushToken(phone.id)).isEmpty();

        // A removed phone's token goes with it.
        devices.savePushToken(phone.id, TOKEN, false);
        assertThat(devices.remove(phone.id)).isTrue();
        assertThat(pushTokens.count()).isZero();
    }

    @Test
    void aLiveActivitysTokenLastsUntilItEndsAtMostTwelveHours()
            throws Exception
    {
        long now = System.currentTimeMillis();
        TestDevice mac = admin();
        TestDevice phone = new TestDevice();
        mac.send(mac.member(phone, now));
        await(() -> devices.admitted(phone.id).isPresent());
        phone.connect(port).greet(HOST);
        UUID activity = UUID.randomUUID();
        phone.send(activityToken(activity, 1));
        await(() -> devices.activityToken(activity).isPresent());
        Devices.ActivityPush kept = devices.activityToken(activity).orElseThrow();
        assertThat(kept.phoneId()).isEqualTo(phone.id);
        assertThat(kept.token().token()).containsExactly(1);
        assertThat(kept.token().topic()).isEqualTo(ACTIVITY_TOPIC);
        assertThat(kept.token().environment()).isEqualTo(PushToken.Environment.DEVELOPMENT);

        // Another phone can neither take nor end it; its own phone ends it, and the token goes at once. A Mac has none to give.
        UUID stranger = UUID.randomUUID();
        devices.saveActivityToken(stranger, activityToken(activity, 4));
        devices.endActivity(stranger, activity);
        assertThat(devices.activityToken(activity).orElseThrow().token().token()).containsExactly(1);
        phone.send(new ActivityEnded(activity));
        await(() -> devices.activityToken(activity).isEmpty());
        // Its updates come from a Mac only.
        ActivityUpdate update = new ActivityUpdate(phone.id, activity, new ActivityUpdate.State(ActivityUpdate.Phase.WORKING, Optional.of(3), now),
                ActivityUpdate.Priority.LOW);
        mac.send(update);
        phone.send(update);
        assertThat(phone.closeCode()).isEqualTo(4400);
        mac.send(activityToken(activity, 1));
        assertThat(mac.closeCode()).isEqualTo(4400);

        // A newer token replaces the old one but not its time: twelve hours from the first, then it's gone and tidied away.
        devices.saveActivityToken(phone.id, activityToken(activity, 1));
        clock.advance(Duration.ofHours(11));
        devices.saveActivityToken(phone.id, activityToken(activity, 2));
        assertThat(devices.activityToken(activity).orElseThrow().token().token()).containsExactly(2);
        clock.advance(Duration.ofHours(1));
        assertThat(devices.activityToken(activity)).isEmpty();
        devices.tidy();
        assertThat(activityTokens.count()).isZero();

        // A phone keeps sixteen at most, and a removed phone's go with it.
        for (int i = 0; i < 17; i++) {
            devices.saveActivityToken(phone.id, activityToken(UUID.randomUUID(), i));
        }
        assertThat(activityTokens.count()).isEqualTo(16);
        assertThat(devices.remove(phone.id)).isTrue();
        assertThat(activityTokens.count()).isZero();
    }

    @Test
    void anActivityUpdateGoesToAppleOnlyFromItsPhonesMacAndAnEndForgetsTheToken()
            throws Exception
    {
        long now = System.currentTimeMillis();
        TestDevice mac = admin();
        TestDevice jane = member(JANE);
        TestDevice phone = new TestDevice();
        mac.send(mac.member(phone, now));
        await(() -> devices.admitted(phone.id).isPresent());
        phone.connect(port).greet(HOST);
        UUID activity = UUID.randomUUID();
        phone.send(activityToken(activity, 1));
        await(() -> devices.activityToken(activity).isPresent());

        // From the Mac that lets the phone in, as that phone's, it goes to Apple.
        ActivityUpdate working = activityUpdate(phone.id, activity, ActivityUpdate.Phase.WORKING);
        mac.send(working);
        await(() -> pushes.activities.size() == 1);
        assertThat(pushes.activities).containsExactly(working);

        // Not from a Mac that doesn't let the phone in, nor named as another phone's.
        jane.send(working);
        mac.send(activityUpdate(UUID.randomUUID(), activity, ActivityUpdate.Phase.WORKING));
        ActivityUpdate done = activityUpdate(phone.id, activity, ActivityUpdate.Phase.DONE);
        mac.send(done);
        await(() -> pushes.activities.size() == 2);
        Thread.sleep(200);
        assertThat(pushes.activities).containsExactly(working, done);
        // Pushed or not, an end forgets the token: nothing more goes.
        await(() -> devices.activityToken(activity).isEmpty());
        mac.send(working);
        Thread.sleep(200);
        assertThat(pushes.activities).hasSize(2);
    }

    private static ActivityUpdate activityUpdate(UUID phone, UUID activity, ActivityUpdate.Phase phase)
    {
        return new ActivityUpdate(phone, activity, new ActivityUpdate.State(phase, Optional.of(4), 1_000), ActivityUpdate.Priority.HIGH);
    }

    private static ActivityToken activityToken(UUID activity, int token)
    {
        return new ActivityToken(activity, new byte[] {(byte) token}, ACTIVITY_TOPIC, PushToken.Environment.DEVELOPMENT);
    }

    @Test
    void anAlertIsPushedThroughAppleAndNeverKept()
            throws Exception
    {
        long now = System.currentTimeMillis();
        TestDevice mac = admin();
        TestDevice phone = new TestDevice();
        mac.send(mac.member(phone, now));
        await(() -> devices.admitted(phone.id).isPresent());

        // A phone with no token can't be pushed, so its Mac uses iCloud.
        UUID untokened = UUID.randomUUID();
        mac.send(mac.alert(untokened, phone, new byte[] {1}));
        assertThat(mac.next()).isEqualTo(new PushFailed(untokened));
        assertThat(pushes.asked).isEmpty();

        // With its token, Apple's answer decides, whether or not the phone is connected; the alert never reaches it here.
        phone.connect(port).greet(HOST);
        phone.send(TOKEN);
        await(() -> devices.pushToken(phone.id).isPresent());
        UUID refused = UUID.randomUUID();
        mac.send(mac.alert(refused, phone, new byte[] {1}));
        assertThat(mac.next()).isEqualTo(new PushFailed(refused));
        pushes.takes.set(true);
        UUID pushed = UUID.randomUUID();
        mac.send(mac.alert(pushed, phone, new byte[] {1}));
        assertThat(mac.next()).isEqualTo(new Pushed(pushed));
        assertThat(pushes.asked).containsExactly(refused, pushed);
        assertThat(phone.poll(300)).isNull();

        // Nor does one wait for it later.
        phone.close();
        TestDevice back = phone.twin().connect(port);
        back.greet(HOST);
        back.caughtUp();
        assertThat(back.poll(300)).isNull();
    }

    @Test
    void theFirstAdminJoinsWithTheSetupLineOnceAndALineForAnAdminStartsTheirAccountAgain()
            throws Exception
    {
        String code = devices.setupCode();
        TestDevice elsewhere = new TestDevice().connect(port);
        elsewhere.send(new Join(code, "Studio Mac", Account.Device.Kind.MAC, elsewhere.keys.getPublic().getEncoded(), elsewhere.hello("elsewhere.example")));
        assertThat(elsewhere.closeCode()).isEqualTo(4401);
        TestDevice guessing = new TestDevice().connect(port);
        guessing.joins("ABCD-EFGH-JKLM-NPQR", HOST);
        assertThat(guessing.closeCode()).isEqualTo(4403);
        assertThat(devices.hasAdmin()).isFalse();

        TestDevice admin = new TestDevice().connect(port);
        assertThat(admin.join(code, HOST).admin()).isTrue();
        Account account = admin.account(any -> true);
        assertThat(account.email()).isEqualTo(ADMIN);
        assertThat(account.admin()).isTrue();
        assertThat(account.rootId()).isEqualTo(admin.id);
        assertThat(account.devices()).singleElement().satisfies(device -> {
            assertThat(device.deviceId()).isEqualTo(admin.id);
            assertThat(device.kind()).isEqualTo(Account.Device.Kind.MAC);
        });
        assertThat(admin.people(any -> true).people()).extracting(People.Person::email).containsExactly(ADMIN);

        // The code works once, and a new line cancels the one before.
        TestDevice second = new TestDevice().connect(port);
        second.joins(code, HOST);
        assertThat(second.closeCode()).isEqualTo(4403);
        String replaced = devices.setupCode();
        devices.setupCode();
        TestDevice stale = new TestDevice().connect(port);
        stale.joins(replaced, HOST);
        assertThat(stale.closeCode()).isEqualTo(4403);

        // The admin's Mac comes back with a plain hello.
        TestDevice back = admin.twin().connect(port);
        assertThat(back.greet(HOST).admin()).isTrue();
        assertThat(admin.closeCode()).isEqualTo(4409);

        // An admin who lost every device starts their account again with a line for their email; the Mac it had hears it's out.
        TestDevice replacement = new TestDevice().connect(port);
        assertThat(replacement.join(devices.setupCodeFor(ADMIN).orElseThrow(), HOST).admin()).isTrue();
        assertThat(back.next()).isEqualTo(Request.answered(Request.State.REMOVED));
        assertThat(back.closeCode()).isEqualTo(4403);
        assertThat(replacement.account(any -> true).rootId()).isEqualTo(replacement.id);
        assertThat(run("setup")).matches(HOST + "/[A-HJ-NP-Z2-9]{4}(-[A-HJ-NP-Z2-9]{4}){3}\\s*");
    }

    @Test
    void aCheckSaysWhatACodeIsForWithoutUsingItUp()
            throws Exception
    {
        admin();
        Invited invited = devices.invite(Optional.of(ADMIN), "Jane@Example.com", Optional.of(JANE_GITHUB)).orElseThrow();
        assertThat(new TestDevice().connect(port).check(invited.code()))
                .isEqualTo(new Invitation(JANE, false, Optional.of(ADMIN), OptionalLong.of(invited.expiresAt()), Optional.of(JANE_GITHUB), false));
        assertThat(new TestDevice().connect(port).check(devices.setupCode()))
                .isEqualTo(new Invitation(ADMIN, true, Optional.empty(), OptionalLong.empty(), Optional.empty(), false));
        TestDevice guessing = new TestDevice().connect(port);
        assertThat(guessing.check("ABCD-EFGH-JKLM-NPQR")).isNull();
        assertThat(guessing.closeCode()).isEqualTo(4403);

        // Checking used nothing up.
        assertThat(new TestDevice().connect(port).join(invited.code(), HOST).admin()).isFalse();
    }

    @Test
    void anInviteLetsOnePersonInOnceWithinItsTime()
            throws Exception
    {
        TestDevice admin = admin();
        admin.send(new Manage(Manage.Action.INVITE, JANE));
        Invited invited = (Invited) admin.next();
        assertThat(invited.email()).isEqualTo(JANE);
        assertThat(admin.people(heard -> !heard.invites().isEmpty()).invites()).singleElement().satisfies(invite -> {
            assertThat(invite.email()).isEqualTo(JANE);
            assertThat(invite.usedAt()).isEmpty();
        });

        TestDevice jane = new TestDevice().connect(port);
        assertThat(jane.join(invited.code(), HOST).admin()).isFalse();
        Account account = jane.account(any -> true);
        assertThat(account.email()).isEqualTo(JANE);
        assertThat(account.admin()).isFalse();
        assertThat(account.rootId()).isEqualTo(jane.id);
        assertThat(admin.people(heard -> heard.people().size() == 2).invites()).singleElement().satisfies(invite -> assertThat(invite.usedAt()).isPresent());

        // It works once, and someone with devices adds one by asking instead.
        TestDevice again = new TestDevice().connect(port);
        again.joins(invited.code(), HOST);
        assertThat(again.closeCode()).isEqualTo(4403);
        admin.send(new Manage(Manage.Action.INVITE, JANE));
        assertThat(admin.poll(300)).isNull();

        // After 7 days it's no good.
        Invited sam = devices.invite(Optional.of(ADMIN), SAM, Optional.empty()).orElseThrow();
        clock.advance(Duration.ofDays(8));
        TestDevice late = new TestDevice().connect(port);
        late.joins(sam.code(), HOST);
        assertThat(late.closeCode()).isEqualTo(4403);
    }

    @Test
    void anInviteNamesWhoSomeoneIsOnGitHubAndOnePersonHasEachGitHubUser()
            throws Exception
    {
        TestDevice admin = admin();
        admin.send(new Manage(Manage.Action.INVITE, JANE, Optional.of(JANE_GITHUB)));
        Invited invited = (Invited) admin.next();
        assertThat(admin.people(heard -> !heard.invites().isEmpty()).invites()).singleElement()
                .satisfies(invite -> assertThat(invite.github()).contains(JANE_GITHUB));

        // Joining with it makes the account that GitHub user's, which a rename on GitHub doesn't change.
        TestDevice jane = new TestDevice().connect(port);
        jane.join(invited.code(), HOST);
        assertThat(jane.account(any -> true).github()).contains(JANE_GITHUB);
        assertThat(admin.people(heard -> heard.people().size() == 2).people()).extracting(People.Person::github)
                .containsExactly(Optional.empty(), Optional.of(JANE_GITHUB));

        // Nobody else gets the same GitHub user, by invite or by an admin saying so.
        GitHubUser renamed = new GitHubUser(JANE_GITHUB.id(), "jane-renamed");
        admin.send(new Manage(Manage.Action.INVITE, SAM, Optional.of(renamed)));
        assertThat(admin.poll(300)).isNull();
        admin.send(new Manage(Manage.Action.GITHUB, ADMIN, Optional.of(renamed)));
        admin.send(new Manage(Manage.Action.INVITE, SAM, Optional.of(SAM_GITHUB)));
        assertThat(admin.next()).isInstanceOf(Invited.class);
        assertThat(devices.people().people()).extracting(People.Person::github).containsExactly(Optional.empty(), Optional.of(JANE_GITHUB));

        // The setup line names nobody, so an admin says who they are themselves; only an admin may.
        admin.send(new Manage(Manage.Action.GITHUB, ADMIN, Optional.of(ADMIN_GITHUB)));
        assertThat(admin.account(account -> account.github().isPresent()).github()).contains(ADMIN_GITHUB);
        jane.send(new Manage(Manage.Action.GITHUB, JANE, Optional.of(SAM_GITHUB)));
        assertThat(jane.closeCode()).isEqualTo(4400);
        assertThat(run("people")).contains(ADMIN + "  github " + ADMIN_GITHUB.login() + "  admin");
    }

    @Test
    void aClientJoinsAsAClientWithACodeOrByAsking()
            throws Exception
    {
        TestDevice first = new TestDevice().asClient().connect(port);
        assertThat(first.join(devices.setupCode(), HOST).admin()).isTrue();
        assertThat(first.account(any -> true).devices()).extracting(Account.Device::kind).containsExactly(Account.Device.Kind.CLIENT);

        TestDevice next = new TestDevice().asClient().connect(port);
        assertThat(((Request) next.ask(ADMIN, true, HOST)).state()).isEqualTo(Request.State.WAITING);
        assertThat(first.account(account -> !account.waiting().isEmpty()).waiting()).extracting(Account.Waiting::kind)
                .containsExactly(Account.Device.Kind.CLIENT);
        first.send(first.approve(next, TestDevice.name(ADMIN), first.id, System.currentTimeMillis()));
        assertThat(((Welcome) next.next()).admin()).isTrue();
        assertThat(first.account(account -> account.devices().size() == 2).devices()).extracting(Account.Device::kind)
                .containsExactly(Account.Device.Kind.CLIENT, Account.Device.Kind.CLIENT);
    }

    @Test
    void framesComeInAsciiSoNoPieceALinuxDeviceGetsSplitsACharacter()
            throws Exception
    {
        TestDevice admin = admin();
        new TestDevice().connect(port).ask(ADMIN, true, HOST);
        // The asking device's name, admin’s Mac, comes escaped and reads as it was.
        assertThat(admin.account(account -> !account.waiting().isEmpty()).waiting()).extracting(Account.Waiting::name).containsExactly(TestDevice.name(ADMIN));
        assertThat(admin.texts).isNotEmpty().allSatisfy(text -> assertThat(text).matches("\\p{ASCII}*"));
    }

    @Test
    void aNextDeviceWaitsUntilADeviceOfItsAccountApprovesItWithASignedEntry(CapturedOutput output)
            throws Exception
    {
        long now = System.currentTimeMillis();
        TestDevice admin = admin();
        TestDevice host = new TestDevice().asHost().connect(port, "203.0.113.7");
        Request waiting = (Request) host.ask(ADMIN, true, HOST);
        assertThat(waiting.state()).isEqualTo(Request.State.WAITING);
        assertThat(waiting.expiresAt().orElseThrow()).isGreaterThan(clock.millis() + Devices.REQUEST_LIFETIME - 60_000);
        assertThat(admin.account(account -> !account.waiting().isEmpty()).waiting()).singleElement().satisfies(asking -> {
            assertThat(asking.deviceId()).isEqualTo(host.id);
            assertThat(asking.name()).isEqualTo(TestDevice.name(ADMIN));
            assertThat(asking.kind()).isEqualTo(Account.Device.Kind.HOST);
            assertThat(asking.publicKey()).isEqualTo(host.keys.getPublic().getEncoded());
            assertThat(asking.address()).contains("203.0.113.7");
        });

        // The two pass their approval's documents through the server, which passes them on as they are.
        byte[] document = "commitment".getBytes(UTF_8);
        host.send(new Exchange(admin.id, document));
        Exchange passed = (Exchange) admin.next();
        assertThat(passed.deviceId()).isEqualTo(host.id);
        assertThat(passed.document()).isEqualTo(document);
        admin.send(new Exchange(host.id, "nonce".getBytes(UTF_8)));
        assertThat(((Exchange) host.next()).deviceId()).isEqualTo(admin.id);

        // An entry that doesn't check out lets nothing in: another signer, another first device, another key.
        String name = TestDevice.name(ADMIN);
        admin.send(new Decide(host.id, Decide.Choice.APPROVE, new TestDevice().approve(host, name, admin.id, now).entry()));
        admin.send(admin.approve(host, name, UUID.randomUUID(), now));
        admin.send(admin.approve(host.impostor(), name, admin.id, now));
        assertThat(host.poll(300)).isNull();
        assertThat(devices.admitted(host.id)).isEmpty();

        admin.send(admin.approve(host, name, admin.id, now));
        assertThat(((Welcome) host.next()).admin()).isTrue();
        Account approved = admin.account(account -> account.devices().size() == 2);
        assertThat(approved.waiting()).isEmpty();
        assertThat(approved.devices()).extracting(Account.Device::kind).containsExactly(Account.Device.Kind.MAC, Account.Device.Kind.HOST);
        assertThat(approved.entries()).singleElement()
                .satisfies(entry -> assertThat(AccountEntry.open(entry, pairingKey(admin.keys.getPublic().getEncoded())).deviceId()).isEqualTo(host.id));
        assertThat(host.account(any -> true).rootId()).isEqualTo(admin.id);

        // Emails and names are kept for the account's devices, never logged.
        assertThat(output.getAll()).doesNotContain(ADMIN).doesNotContain(name);
    }

    @Test
    void declinedRemovedAndExpiredDevicesHearHowTheirRequestsEnded()
            throws Exception
    {
        long now = System.currentTimeMillis();
        TestDevice admin = admin();
        TestDevice travel = new TestDevice().connect(port);
        travel.ask(ADMIN, true, HOST);
        admin.account(account -> !account.waiting().isEmpty());
        admin.send(new Decide(travel.id, Decide.Choice.DECLINE, Optional.empty()));
        assertThat(travel.next()).isEqualTo(Request.declined(Optional.of("Studio Mac")));
        assertThat(travel.closeCode()).isEqualTo(4403);

        // Coming back, it hears the answer again; asking again starts a new request.
        TestDevice back = travel.twin().connect(port);
        assertThat(back.ask(ADMIN, false, HOST)).isEqualTo(Request.declined(Optional.of("Studio Mac")));
        assertThat(back.closeCode()).isEqualTo(4403);
        TestDevice again = travel.twin().connect(port);
        assertThat(((Request) again.ask(ADMIN, true, HOST)).state()).isEqualTo(Request.State.WAITING);

        // A device of the account removes another, whose phones go with it; the removed Mac hears why when it comes back.
        TestDevice second = nextDevice(admin, ADMIN);
        TestDevice phone = new TestDevice();
        second.send(second.member(phone, now));
        await(() -> devices.admitted(phone.id).isPresent());
        phone.connect(port).greet(HOST);
        admin.send(new Decide(second.id, Decide.Choice.REMOVE, Optional.empty()));
        assertThat(second.next()).isEqualTo(Request.answered(Request.State.REMOVED));
        assertThat(second.closeCode()).isEqualTo(4403);
        assertThat(phone.closeCode()).isEqualTo(4403);
        TestDevice returning = second.twin().connect(port);
        returning.send(new Hello(returning.hello(HOST)));
        assertThat(returning.next()).isEqualTo(Request.answered(Request.State.REMOVED));
        assertThat(returning.closeCode()).isEqualTo(4403);

        // A phone another device removed stays out though its Mac notes it again, and its Mac hears of the removal.
        TestDevice third = nextDevice(admin, ADMIN);
        TestDevice adminPhone = new TestDevice();
        admin.send(admin.member(adminPhone, now));
        await(() -> devices.admitted(adminPhone.id).isPresent());
        third.send(new Decide(adminPhone.id, Decide.Choice.REMOVE, Optional.empty()));
        admin.account(account -> account.removed().contains(adminPhone.id));
        admin.send(admin.member(adminPhone, now));
        admin.send(admin.sealingKey(now));
        await(() -> sealingKeys.existsById(admin.id.toString()));
        assertThat(devices.admitted(adminPhone.id)).isEmpty();

        // Unanswered for 24 hours, a request expires.
        clock.advance(Duration.ofHours(25));
        TestDevice late = travel.twin().connect(port);
        assertThat(late.ask(ADMIN, false, HOST)).isEqualTo(Request.answered(Request.State.EXPIRED));
        assertThat(late.closeCode()).isEqualTo(4403);
    }

    @Test
    void askingIsLimitedAndAWaitingDeviceMayOnlyLeaveOrPassAFewDocumentsWithinItsAccount()
            throws Exception
    {
        TestDevice admin = admin();
        TestDevice jane = member(JANE);
        List<TestDevice> waiting = new ArrayList<>();
        for (int index = 0; index < Devices.ASKS_PER_ADDRESS_HOUR; index++) {
            TestDevice mac = new TestDevice().connect(port, "198.51.100.9");
            assertThat(((Request) mac.ask("mac" + index + "@example.com", true, HOST)).state()).isEqualTo(Request.State.WAITING);
            waiting.add(mac);
        }
        TestDevice sixth = new TestDevice().connect(port, "198.51.100.9");
        sixth.asks("sixth@example.com", true, HOST);
        assertThat(sixth.closeCode()).isEqualTo(4429);

        // Five wait for one account at most, and 20 in all.
        for (int index = 0; index < Devices.MOST_WAITING_FOR_ONE; index++) {
            TestDevice mac = new TestDevice().connect(port, "198.51.100." + (100 + index));
            assertThat(((Request) mac.ask(ADMIN, true, HOST)).state()).isEqualTo(Request.State.WAITING);
            waiting.add(mac);
        }
        TestDevice oneMore = new TestDevice().connect(port, "192.0.2.3");
        oneMore.asks(ADMIN, true, HOST);
        assertThat(oneMore.closeCode()).isEqualTo(4429);
        for (int index = waiting.size(); index < Devices.MOST_WAITING; index++) {
            TestDevice mac = new TestDevice().connect(port, "198.51.100." + (100 + index));
            assertThat(((Request) mac.ask("mac" + index + "@example.com", true, HOST)).state()).isEqualTo(Request.State.WAITING);
            waiting.add(mac);
        }
        TestDevice tooMany = new TestDevice().connect(port, "192.0.2.1");
        tooMany.asks("late@example.com", true, HOST);
        assertThat(tooMany.closeCode()).isEqualTo(4429);

        // Another key can't take over a device's request.
        TestDevice impostor = waiting.getFirst().impostor().connect(port, "192.0.2.2");
        impostor.asks("mac0@example.com", false, HOST);
        assertThat(impostor.closeCode()).isEqualTo(4403);

        // Its documents reach only the account it asks to join, and only so many, each a short one.
        TestDevice asking = waiting.get(Devices.ASKS_PER_ADDRESS_HOUR);
        asking.send(new Exchange(jane.id, "nonce".getBytes(UTF_8)));
        assertThat(jane.poll(300)).isNull();
        for (int index = 1; index < ServerSocket.MAX_WAITING_EXCHANGES; index++) {
            asking.send(new Exchange(admin.id, "nonce".getBytes(UTF_8)));
            assertThat(((Exchange) admin.next()).deviceId()).isEqualTo(asking.id);
        }
        asking.send(new Exchange(admin.id, "nonce".getBytes(UTF_8)));
        assertThat(asking.closeCode()).isEqualTo(4400);
        TestDevice wordy = waiting.get(Devices.ASKS_PER_ADDRESS_HOUR + 1);
        wordy.send(new Exchange(admin.id, new byte[ServerSocket.MAX_WAITING_TEXT]));
        assertThat(wordy.closeCode()).isEqualTo(4400);

        // A waiting device may leave, which ends its request, and do nothing else.
        TestDevice leaving = waiting.get(1);
        leaving.send(new Leave());
        assertThat(leaving.closeCode()).isEqualTo(1000);
        await(() -> devices.joining(leaving.id).isEmpty());
        TestDevice chatty = waiting.get(2);
        chatty.send(new Received(UUID.randomUUID()));
        assertThat(chatty.closeCode()).isEqualTo(4400);
    }

    @Test
    void adminsInviteMakeAdminsAndRemovePeopleAndTheLastAdminStaysOne()
            throws Exception
    {
        TestDevice admin = admin();
        TestDevice jane = member(JANE);

        // Only an admin manages.
        TestDevice sam = member(SAM);
        sam.send(new Manage(Manage.Action.INVITE, "lee@example.com"));
        assertThat(sam.closeCode()).isEqualTo(4400);

        admin.send(new Manage(Manage.Action.ADMIN, JANE));
        assertThat(jane.account(Account::admin).admin()).isTrue();
        assertThat(jane.people(heard -> heard.people().size() == 3).people()).filteredOn(People.Person::admin).extracting(People.Person::email)
                .containsExactlyInAnyOrder(ADMIN, JANE);

        // Either admin may step down while another stays; the last one stays an admin and on the server.
        jane.send(new Manage(Manage.Action.MEMBER, ADMIN));
        assertThat(admin.account(account -> !account.admin()).admin()).isFalse();
        jane.send(new Manage(Manage.Action.MEMBER, JANE));
        jane.send(new Manage(Manage.Action.REMOVE, JANE));
        jane.send(new Manage(Manage.Action.INVITE, "lee@example.com"));
        Invited lee = (Invited) jane.next();
        assertThat(devices.people().people()).filteredOn(People.Person::admin).extracting(People.Person::email).containsExactly(JANE);

        // Cancelling an invite ends it, and removing a person cuts off their devices.
        jane.send(new Manage(Manage.Action.UNINVITE, "lee@example.com"));
        jane.send(new Manage(Manage.Action.REMOVE, ADMIN));
        assertThat(admin.closeCode()).isEqualTo(4403);
        TestDevice tooLate = new TestDevice().connect(port);
        tooLate.joins(lee.code(), HOST);
        assertThat(tooLate.closeCode()).isEqualTo(4403);
        assertThat(devices.people().people()).extracting(People.Person::email).containsExactly(JANE, SAM);
    }

    @Test
    void anAdminsMacHearsOfTheNewestPeopleAndTheCommandLineListsThemAll()
            throws Exception
    {
        TestDevice admin = admin();
        long now = clock.millis();
        accounts.saveAll(IntStream.range(0, People.MOST + 10)
                .mapToObj(index -> new AccountEntity(UUID.randomUUID(), "person" + index + "@example.com", false, UUID.randomUUID(), now + index))
                .collect(toImmutableList()));

        TestDevice back = admin.twin().connect(port);
        back.greet(HOST);
        People heard = back.people(any -> true);
        assertThat(heard.total()).isEqualTo(People.MOST + 11);
        // Where admins invite the people, nobody needs a code.
        assertThat(heard.codes()).isEmpty();
        assertThat(heard.people()).hasSize(People.MOST)
                .satisfies(newest -> assertThat(newest.getFirst().email()).isEqualTo("person10@example.com"))
                .satisfies(newest -> assertThat(newest.getLast().email()).isEqualTo("person" + (People.MOST + 9) + "@example.com"));
        assertThat(run("people")).contains(ADMIN).contains("person0@example.com").contains("person" + (People.MOST + 9) + "@example.com");
    }

    @Test
    void theCommandLineMakesLinesAndInvitesListsPeopleAndRemovesThem()
            throws Exception
    {
        admin();
        String invite = run("invite", JANE);
        Matcher link = Pattern.compile("shifting://join\\?server=test\\.example&invite=([A-HJ-NP-Z2-9]{4}(-[A-HJ-NP-Z2-9]{4}){3})\\R").matcher(invite);
        assertThat(link.lookingAt()).isTrue();
        assertThat(invite).contains("Works once, for 7 days, for jane@example.com.");
        TestDevice jane = new TestDevice().connect(port);
        jane.join(link.group(1), HOST);
        assertThat(run("invites")).contains(JANE).contains("used");
        assertThat(run("people")).contains(ADMIN + "  admin").contains(JANE).contains(jane.id.toString());
        assertThat(run(1, "invite", JANE)).contains("already has devices");
        assertThat(run(1, "setup", JANE)).contains("isn't an admin");

        assertThat(run("remove", jane.id.toString())).startsWith("Removed");
        assertThat(jane.closeCode()).isEqualTo(4403);
        assertThat(run("remove", JANE)).startsWith("Removed");
        assertThat(run(1, "remove", ADMIN)).startsWith("Nothing removed");
        assertThat(commands.run(new String[] {"invite"}, quiet())).isEqualTo(2);
        assertThat(commands.run(new String[] {"remove", "not an id"}, quiet())).isEqualTo(2);
        assertThat(commands.run(new String[] {"approve", "482913"}, quiet())).isEqualTo(2);
    }

    @Test
    void notesAndEnvelopesStayWithinOnePersonsDevices()
            throws Exception
    {
        long now = System.currentTimeMillis();
        TestDevice admin = admin();
        TestDevice jane = member(JANE);
        TestDevice adminPhone = new TestDevice();
        TestDevice janePhone = new TestDevice();
        admin.send(admin.sealingKey(now));
        admin.send(admin.member(adminPhone, now));
        jane.send(jane.sealingKey(now));
        jane.send(jane.member(janePhone, now));
        await(() -> devices.admitted(adminPhone.id).isPresent() && devices.admitted(janePhone.id).isPresent());

        Welcome welcome = janePhone.connect(port).greet(HOST);
        assertThat(welcome.keys()).singleElement()
                .satisfies(note -> assertThat(SealingKey.open(note, pairingKey(jane.keys.getPublic().getEncoded())).deviceId()).isEqualTo(jane.id));
        adminPhone.connect(port).greet(HOST);
        janePhone.send(janePhone.sealingKey(now));
        assertThat(jane.next()).isInstanceOf(Key.class);
        assertThat(admin.poll(300)).isNull();

        janePhone.send(janePhone.envelope(UUID.randomUUID(), admin, "sealed".getBytes(UTF_8)));
        jane.send(jane.envelope(UUID.randomUUID(), adminPhone, "sealed".getBytes(UTF_8)));
        assertThat(janePhone.poll(300)).isNull();
        assertThat(jane.poll(300)).isNull();
        assertThat(admin.poll(300)).isNull();
        assertThat(adminPhone.poll(300)).isNull();

        // Their approvals' documents stay apart too.
        jane.send(new Exchange(admin.id, "nonce".getBytes(UTF_8)));
        assertThat(admin.poll(300)).isNull();
    }

    @Test
    void hellosAndFramesThatDontCheckOutCloseTheConnection()
            throws Exception
    {
        TestDevice stranger = new TestDevice().connect(port);
        stranger.send(new Hello(stranger.hello(HOST)));
        assertThat(stranger.closeCode()).isEqualTo(4403);

        TestDevice silent = new TestDevice().connect(port);
        assertThat(silent.closeCode()).isEqualTo(4401);

        TestDevice early = new TestDevice().connect(port);
        early.send(new Received(UUID.randomUUID()));
        assertThat(early.closeCode()).isEqualTo(4401);

        // Only another of its account's devices, or an admin, removes a device; anything else changes nothing.
        TestDevice admin = admin();
        TestDevice jane = member(JANE);
        jane.send(new Decide(admin.id, Decide.Choice.REMOVE, Optional.empty()));
        admin.send(new Decide(admin.id, Decide.Choice.REMOVE, Optional.empty()));
        jane.send(jane.sealingKey(System.currentTimeMillis()));
        await(() -> sealingKeys.existsById(jane.id.toString()));
        assertThat(devices.admitted(admin.id)).isPresent();

        admin.sendText("not a frame");
        assertThat(admin.closeCode()).isEqualTo(4400);
    }

    @Test
    void theNewestConnectionWinsAndARevokedOrRemovedDeviceIsCutOff()
            throws Exception
    {
        long now = System.currentTimeMillis();
        TestDevice mac = admin();
        TestDevice phone = new TestDevice();
        mac.send(mac.member(phone, now));
        await(() -> devices.admitted(phone.id).isPresent());
        phone.connect(port).greet(HOST);

        TestDevice again = phone.twin().connect(port);
        again.greet(HOST);
        assertThat(phone.closeCode()).isEqualTo(4409);

        mac.send(new Revoke(phone.id));
        assertThat(again.closeCode()).isEqualTo(4403);

        assertThat(run("people")).contains(mac.id.toString()).contains(ADMIN + "  admin");
        assertThat(run("remove", mac.id.toString())).startsWith("Removed");
        mac.send(mac.sealingKey(now));
        assertThat(mac.next()).isEqualTo(Request.answered(Request.State.REMOVED));
        assertThat(mac.closeCode()).isEqualTo(4403);
        assertThat(commands.run(new String[] {"remove", "not-an-id"}, quiet())).isEqualTo(2);
        assertThat(run(1, "remove", UUID.randomUUID().toString())).startsWith("Nothing removed");
    }

    /** The first admin's Mac, joined with a new setup line. */
    private TestDevice admin()
            throws Exception
    {
        TestDevice mac = new TestDevice().connect(port);
        assertThat(mac.join(devices.setupCode(), HOST).admin()).isTrue();
        return mac;
    }

    /** Someone else's first Mac, joined with an admin's invite. */
    private TestDevice member(String email)
            throws Exception
    {
        TestDevice mac = new TestDevice().connect(port);
        assertThat(mac.join(devices.invite(Optional.of(ADMIN), email, Optional.empty()).orElseThrow().code(), HOST).admin()).isFalse();
        return mac;
    }

    @Test
    void aFriendRequestBecomesAFriendshipOnTheirChatDevices()
            throws Exception
    {
        admin();
        TestDevice jane = chatter(JANE, JANE_GITHUB);
        TestDevice sam = chatter(SAM, SAM_GITHUB);
        assertThat(sam.chat(any -> true))
                .isEqualTo(new ChatFrame.State(Privacy.DEFAULT, Notifications.DEFAULT, ImmutableList.of(), ImmutableList.of(), ImmutableList.of(), ImmutableList.of(),
                        ImmutableList.of(), Optional.of("admins@example.com"), ImmutableList.of(), Optional.empty()));

        // A search finds people by the start of their username, letter case aside.
        jane.send(new Chat(new ChatFrame.Find("SAM")));
        assertThat(((Chat) jane.next()).frame()).isEqualTo(new ChatFrame.Found("SAM", ImmutableList.of(new ChatFrame.Found.Match(SAM_GITHUB, 0, true))));
        jane.send(new Chat(new ChatFrame.Ask(SAM_GITHUB.id(), Optional.of("Hi Sam, about example/harbor#482."))));
        ChatFrame.Request asked = sam.chat(state -> !state.incoming().isEmpty()).incoming().getFirst();
        assertThat(asked.person().github()).isEqualTo(JANE_GITHUB);
        assertThat(asked.note()).contains("Hi Sam, about example/harbor#482.");
        assertThat(jane.chat(state -> !state.outgoing().isEmpty()).outgoing()).extracting(ChatFrame.Request::id).containsExactly(asked.id());

        sam.send(new Chat(new ChatFrame.Answer(asked.id(), ChatFrame.Answer.Choice.ACCEPT)));
        ChatFrame.State janes = jane.chat(state -> !state.friends().isEmpty());
        assertThat(janes.friends()).extracting(ChatFrame.Person::github).containsExactly(SAM_GITHUB);
        assertThat(janes.outgoing()).isEmpty();
        assertThat(sam.chat(state -> !state.friends().isEmpty()).incoming()).isEmpty();

        // Either may end it; asking someone who asked first accepts theirs.
        sam.send(new Chat(new ChatFrame.Unfriend(JANE_GITHUB.id())));
        jane.chat(state -> state.friends().isEmpty());
        jane.send(new Chat(new ChatFrame.Ask(SAM_GITHUB.id(), Optional.empty())));
        sam.chat(state -> !state.incoming().isEmpty());
        sam.send(new Chat(new ChatFrame.Ask(JANE_GITHUB.id(), Optional.empty())));
        assertThat(jane.chat(state -> !state.friends().isEmpty()).outgoing()).isEmpty();

        // A device whose hello doesn't list chat hears none of it, and may say none of it; nor may anyone say what only the server says.
        TestDevice lee = member("lee@example.com");
        assertThat(lee.pollChat(300)).isNull();
        lee.send(new Chat(new ChatFrame.Find("sam")));
        assertThat(lee.closeCode()).isEqualTo(4400);
        jane.send(new Chat(new ChatFrame.Found("sam", ImmutableList.of())));
        assertThat(jane.closeCode()).isEqualTo(4400);
    }

    @Test
    void aBlockDropsWhatTheyAskWithoutTellingThemAndHidesFromTheirSearches()
    {
        String jane = chatAccount(JANE, JANE_GITHUB);
        String sam = chatAccount(SAM, SAM_GITHUB);
        chats.handle(sam, new ChatFrame.Block(JANE_GITHUB.id()));
        assertThat(chatState(sam).blocked()).extracting(ChatFrame.Person::github).containsExactly(JANE_GITHUB);
        assertThat(chats.handle(jane, new ChatFrame.Find("sam")).answers()).containsExactly(new ChatFrame.Found("sam", ImmutableList.of()));

        // Jane's request waits as far as she can tell, and never reaches Sam, even once he unblocks her.
        chats.handle(jane, new ChatFrame.Ask(SAM_GITHUB.id(), Optional.of("Hi")));
        assertThat(chatState(jane).outgoing()).extracting(request -> request.person().github()).containsExactly(SAM_GITHUB);
        chats.handle(sam, new ChatFrame.Unblock(JANE_GITHUB.id()));
        assertThat(chatState(sam).incoming()).isEmpty();
        assertThat(chatState(sam).blocked()).isEmpty();

        // A request from someone Jane blocks after it came stops showing, and asking him back, which would accept it, does nothing.
        chats.handle(sam, new ChatFrame.Ask(JANE_GITHUB.id(), Optional.empty()));
        assertThat(chatState(jane).friends()).isEmpty();
        assertThat(chatState(jane).incoming()).hasSize(1);
        chats.handle(jane, new ChatFrame.Block(SAM_GITHUB.id()));
        assertThat(chatState(jane).incoming()).isEmpty();
        chats.handle(jane, new ChatFrame.Ask(SAM_GITHUB.id(), Optional.empty()));
        assertThat(chatState(sam).friends()).isEmpty();
    }

    @Test
    void someoneAsksThirtyTimesADayAndAgainAWeekAfterADecline()
    {
        String jane = chatAccount(JANE, JANE_GITHUB);
        for (int index = 0; index < 31; index++) {
            GitHubUser other = new GitHubUser(2000 + index, "person-" + index);
            chatAccount("person" + index + "@example.com", other);
            chats.handle(jane, new ChatFrame.Ask(other.id(), Optional.empty()));
        }
        assertThat(chatState(jane).outgoing()).hasSize(30);

        // A decline tells Jane nothing; she may ask again once her request is a week old.
        String sam = chatAccount(SAM, SAM_GITHUB);
        clock.advance(Duration.ofDays(1));
        chats.handle(jane, new ChatFrame.Ask(SAM_GITHUB.id(), Optional.empty()));
        chats.handle(sam, new ChatFrame.Answer(chatState(sam).incoming().getFirst().id(), ChatFrame.Answer.Choice.DECLINE));
        assertThat(chatState(sam).incoming()).isEmpty();
        assertThat(chatState(jane).outgoing()).filteredOn(request -> request.person().github().equals(SAM_GITHUB)).hasSize(1);
        chats.handle(jane, new ChatFrame.Ask(SAM_GITHUB.id(), Optional.empty()));
        assertThat(chatState(sam).incoming()).isEmpty();
        clock.advance(Duration.ofDays(7));
        assertThat(chatState(jane).outgoing()).isEmpty();
        chats.handle(jane, new ChatFrame.Ask(SAM_GITHUB.id(), Optional.empty()));
        assertThat(chatState(sam).incoming()).extracting(request -> request.person().github()).containsExactly(JANE_GITHUB);
    }

    @Test
    void privacyDecidesWhoFindsAndAsksSomeone()
    {
        String jane = chatAccount(JANE, JANE_GITHUB);
        String sam = chatAccount(SAM, SAM_GITHUB);
        String lee = chatAccount("lee@example.com", new GitHubUser(1005, "lee-example"));
        Privacy shared = new Privacy(Privacy.Who.FRIENDS, Privacy.Who.SHARED, true, true, true);
        chats.handle(sam, new ChatFrame.Settings(shared, Notifications.DEFAULT));
        chats.handle(sam, new ChatFrame.Repositories(ImmutableList.of("example/harbor", "example/lighthouse")));
        chats.handle(jane, new ChatFrame.Repositories(ImmutableList.of("example/harbor")));
        assertThat(chatState(sam).privacy()).isEqualTo(shared);

        // Sam takes requests only from people who share a repository with him: Lee's is dropped, Jane's arrives.
        assertThat(chats.handle(lee, new ChatFrame.Find("sam")).answers())
                .containsExactly(new ChatFrame.Found("sam", ImmutableList.of(new ChatFrame.Found.Match(SAM_GITHUB, 0, false))));
        assertThat(chats.handle(jane, new ChatFrame.Find("sam")).answers())
                .containsExactly(new ChatFrame.Found("sam", ImmutableList.of(new ChatFrame.Found.Match(SAM_GITHUB, 1, true))));
        chats.handle(lee, new ChatFrame.Ask(SAM_GITHUB.id(), Optional.empty()));
        chats.handle(jane, new ChatFrame.Ask(SAM_GITHUB.id(), Optional.empty()));
        assertThat(chatState(sam).incoming()).extracting(ChatFrame.Request::person).containsExactly(new ChatFrame.Person(JANE_GITHUB, 1));

        // Turned off, searches don't find him.
        chats.handle(sam, new ChatFrame.Settings(new Privacy(Privacy.Who.FRIENDS, Privacy.Who.SHARED, false, true, true), Notifications.DEFAULT));
        assertThat(chats.handle(jane, new ChatFrame.Find("s")).answers()).containsExactly(new ChatFrame.Found("s", ImmutableList.of()));

        // Someone without a GitHub user here has no chat, and someone removed takes theirs along.
        String kim = accounts.save(new AccountEntity(UUID.randomUUID(), "kim@example.com", false, UUID.randomUUID(), clock.millis())).getId();
        assertThat(chats.state(kim)).isEmpty();
        assertThat(chats.handle(kim, new ChatFrame.Find("sam")).answers()).isEmpty();
        assertThat(devices.removePerson(SAM)).isPresent();
        assertThat(chatState(jane).outgoing()).isEmpty();
        assertThat(chatState(lee).outgoing()).isEmpty();
    }

    @Test
    void aMessageReachesBothPeoplesDevicesInOrderAndADeviceBackFromADropCatchesUp()
            throws Exception
    {
        admin();
        TestDevice jane = chatter(JANE, JANE_GITHUB);
        TestDevice sam = chatter(SAM, SAM_GITHUB);
        befriend(chatId(JANE_GITHUB), chatId(SAM_GITHUB));

        // A first message to a friend starts their conversation; both hear it, numbered by the server.
        ChatFrame.Send hi = send(SAM_GITHUB, "Hi Sam, about example/harbor#482.");
        jane.send(new Chat(hi));
        ChatFrame.Conversation started = sam.talk(ChatFrame.Conversation.class, any -> true);
        assertThat(started.status()).isEqualTo(Status.OPEN);
        assertThat(started.unread()).isEqualTo(1);
        assertThat(started.members()).extracting(Member::github).containsExactly(SAM_GITHUB, JANE_GITHUB);
        ChatFrame.Message first = sam.talk(ChatFrame.Messages.class, any -> true).messages().getFirst();
        assertThat(first).isEqualTo(new ChatFrame.Message(hi.id(), 1, 1, JANE_GITHUB, hi.text(), false, Optional.empty(), Optional.empty(), Optional.empty(),
                ImmutableList.of(), Optional.empty(), Optional.empty(), first.sentAt(), Optional.empty(), false, ImmutableList.of()));
        assertThat(jane.talk(ChatFrame.Messages.class, any -> true).messages()).containsExactly(first);

        // A resend, as after a dropped connection, is kept once: only its sender's devices hear it again.
        jane.send(new Chat(hi));
        assertThat(jane.talk(ChatFrame.Messages.class, any -> true).messages()).containsExactly(first);
        assertThat(sam.pollTalk(300)).isNull();

        // Replies keep the order the server took them in.
        UUID conversation = started.id();
        for (int index = 1; index <= 3; index++) {
            sam.send(new Chat(new ChatFrame.Send(UUID.randomUUID(), Optional.of(conversation), Optional.empty(), "Reply " + index, Optional.of(hi.id()), Optional.empty())));
        }
        List<ChatFrame.Message> replies = new ArrayList<>();
        while (replies.size() < 3) {
            replies.addAll(jane.talk(ChatFrame.Messages.class, any -> true).messages());
        }
        assertThat(replies).extracting(ChatFrame.Message::number).containsExactly(2L, 3L, 4L);
        assertThat(replies).extracting(ChatFrame.Message::text).containsExactly("Reply 1", "Reply 2", "Reply 3");
        assertThat(replies).extracting(ChatFrame.Message::replyTo).containsOnly(Optional.of(hi.id()));

        // Jane's Mac drops; back, it hears what changed since the last change it holds, and how far the others read.
        jane.close();
        sam.send(new Chat(new ChatFrame.Edit(replies.getFirst().id(), "Reply 1, edited")));
        sam.send(new Chat(new ChatFrame.React(hi.id(), "👍", true)));
        sam.send(new Chat(new ChatFrame.Read(conversation, 4)));
        sam.talk(ChatFrame.Conversation.class, view -> view.unread() == 0);
        TestDevice back = jane.twin().speaksChat().connect(port);
        back.greet(HOST);
        back.send(new Chat(new ChatFrame.CatchUp(ImmutableList.of(new ChatFrame.CatchUp.Seen(conversation, 4)))));
        ChatFrame.Conversation caught = back.talk(ChatFrame.Conversation.class, any -> true);
        assertThat(caught.unread()).isEqualTo(3);
        assertThat(caught.members()).containsExactly(new Member(JANE_GITHUB, Optional.of(0L)), new Member(SAM_GITHUB, Optional.of(4L)));
        ChatFrame.Messages changed = back.talk(ChatFrame.Messages.class, any -> true);
        assertThat(changed.gap()).isFalse();
        assertThat(changed.messages()).extracting(ChatFrame.Message::number).containsExactly(1L, 2L);
        assertThat(changed.messages().getFirst().reactions()).containsExactly(new ChatFrame.Message.Reaction("👍", ImmutableList.of(SAM_GITHUB)));
        assertThat(changed.messages().get(1).text()).isEqualTo("Reply 1, edited");
        assertThat(changed.messages().get(1).editedAt()).isPresent();
        back.talk(ChatFrame.CaughtUp.class, any -> true);

        // Jane reads up to the end and takes back her first message; Sam hears both, and her deleted message keeps its place.
        back.send(new Chat(new ChatFrame.Read(conversation, 99)));
        assertThat(sam.talk(ChatFrame.Conversation.class, view -> view.members().contains(new Member(JANE_GITHUB, Optional.of(4L)))).unread()).isZero();
        back.send(new Chat(new ChatFrame.Delete(hi.id())));
        ChatFrame.Message deleted = sam.talk(ChatFrame.Messages.class, any -> true).messages().getFirst();
        assertThat(deleted.number()).isEqualTo(1);
        assertThat(deleted.deleted()).isTrue();
        assertThat(deleted.text()).isEmpty();
        assertThat(deleted.reactions()).isEmpty();

        // Only the server says how a conversation stands.
        back.send(new Chat(caught));
        assertThat(back.closeCode()).isEqualTo(4400);
    }

    @Test
    void aMessagePushesTheirPhonesThatArentConnectedWithItsTextOnlyWhenTheyShowIt()
            throws Exception
    {
        admin();
        TestDevice jane = chatter(JANE, JANE_GITHUB);
        TestDevice sam = chatter(SAM, SAM_GITHUB);
        befriend(chatId(JANE_GITHUB), chatId(SAM_GITHUB));
        TestDevice phone = new TestDevice().speaksChat();
        sam.send(sam.member(phone, System.currentTimeMillis()));
        await(() -> devices.admitted(phone.id).isPresent());
        phone.connect(port).greet(HOST);
        phone.send(TOKEN);
        await(() -> devices.pushToken(phone.id).isPresent());

        // Connected for chat, Sam's phone hears the message itself, so nothing is pushed.
        jane.send(new Chat(send(SAM_GITHUB, "Hi Sam")));
        UUID conversation = phone.talk(ChatFrame.Messages.class, any -> true).conversation();
        Thread.sleep(200);
        assertThat(pushes.chats).isEmpty();

        // Closed, it's pushed: who it's from, and "New message" unless Sam shows message text.
        phone.close();
        Presence gone;
        do {
            gone = sam.presence();
        }
        while (!gone.deviceId().equals(phone.id) || gone.state() != Presence.State.AWAY);
        ChatFrame.Send plain = new ChatFrame.Send(UUID.randomUUID(), Optional.of(conversation), Optional.empty(), "Ship it in 1.8?", Optional.empty(), Optional.empty());
        jane.send(new Chat(plain));
        await(() -> pushes.chats.size() == 1);
        assertThat(pushes.chats).containsExactly(new Chats.Alert(chatId(SAM_GITHUB), conversation, plain.id(), "jane-example", Optional.empty(), Optional.empty()));
        sam.send(new Chat(new ChatFrame.Settings(Privacy.DEFAULT, new Notifications(true, true, false, true))));
        sam.chat(state -> state.notifications().showText());
        ChatFrame.Send shown = new ChatFrame.Send(UUID.randomUUID(), Optional.of(conversation), Optional.empty(), "x".repeat(600), Optional.empty(), Optional.empty());
        jane.send(new Chat(shown));
        await(() -> pushes.chats.size() == 2);
        assertThat(pushes.chats.get(1).text()).contains("x".repeat(500) + "…");

        // Muted, or with direct messages off, nothing is pushed.
        sam.send(new Chat(new ChatFrame.Mute(conversation, true)));
        sam.talk(ChatFrame.Conversation.class, ChatFrame.Conversation::muted);
        jane.send(new Chat(new ChatFrame.Send(UUID.randomUUID(), Optional.of(conversation), Optional.empty(), "Muted", Optional.empty(), Optional.empty())));
        sam.talk(ChatFrame.Messages.class, heard -> heard.messages().getFirst().text().equals("Muted"));
        sam.send(new Chat(new ChatFrame.Mute(conversation, false)));
        sam.send(new Chat(new ChatFrame.Settings(Privacy.DEFAULT, new Notifications(false, true, false, true))));
        sam.chat(state -> !state.notifications().direct());
        jane.send(new Chat(new ChatFrame.Send(UUID.randomUUID(), Optional.of(conversation), Optional.empty(), "Off", Optional.empty(), Optional.empty())));
        sam.talk(ChatFrame.Messages.class, heard -> heard.messages().getFirst().text().equals("Off"));
        Thread.sleep(200);
        assertThat(pushes.chats).hasSize(2);
    }

    @Test
    void aMessageDoesntPushAPhoneWithoutChat()
            throws Exception
    {
        admin();
        TestDevice jane = chatter(JANE, JANE_GITHUB);
        TestDevice sam = chatter(SAM, SAM_GITHUB);
        befriend(chatId(JANE_GITHUB), chatId(SAM_GITHUB));
        TestDevice plain = new TestDevice();
        TestDevice chatting = new TestDevice().speaksChat();
        for (TestDevice phone : List.of(plain, chatting)) {
            sam.send(sam.member(phone, System.currentTimeMillis()));
            await(() -> devices.admitted(phone.id).isPresent());
            phone.connect(port).greet(HOST);
            phone.send(TOKEN);
            await(() -> devices.pushToken(phone.id).isPresent());
        }
        assertThat(devices.chatPushTokens(chatId(SAM_GITHUB))).containsOnlyKeys(chatting.id);

        // Neither the connected phone without chat nor, once it's closed, that one is pushed; the one with chat is.
        chatting.close();
        Presence gone;
        do {
            gone = sam.presence();
        }
        while (!gone.deviceId().equals(chatting.id) || gone.state() != Presence.State.AWAY);
        jane.send(new Chat(send(SAM_GITHUB, "Hi Sam")));
        await(() -> !pushes.chats.isEmpty());
        plain.close();
        jane.send(new Chat(send(SAM_GITHUB, "Are you there?")));
        await(() -> pushes.chats.size() == 2);
        Thread.sleep(200);
        assertThat(pushes.chats).hasSize(2);

        // So is a phone that signed in itself, which no Mac's note names.
        TestDevice own = new TestDevice();
        macs.save(new MacEntity(own.id, own.keys.getPublic().getEncoded(), "Sam's phone", Account.Device.Kind.PHONE, chatId(SAM_GITHUB), System.currentTimeMillis()));
        devices.savePushToken(own.id, TOKEN, true);
        assertThat(devices.chatPushTokens(chatId(SAM_GITHUB))).containsOnlyKeys(chatting.id, own.id);
    }

    @Test
    void aFirstMessageFromSomeoneNotAFriendWaitsAsARequestAndWhatTheyMayNotSendIsWithheld()
    {
        String jane = chatAccount(JANE, JANE_GITHUB);
        String sam = chatAccount(SAM, SAM_GITHUB);
        GitHubUser leeGitHub = new GitHubUser(1005, "lee-example");
        String lee = chatAccount("lee@example.com", leeGitHub);
        chats.handle(sam, new ChatFrame.Settings(new Privacy(Privacy.Who.ANYONE, Privacy.Who.ANYONE, true, true, true), Notifications.DEFAULT));

        // Jane's first message waits under Sam's requests, pushes nothing, and she can't add to it until he accepts or writes back.
        Chats.Handled asked = chats.handle(jane, send(SAM_GITHUB, "Hi Sam"));
        assertThat(told(asked, sam, ChatFrame.Conversation.class).getLast().status()).isEqualTo(Status.REQUEST);
        assertThat(told(asked, jane, ChatFrame.Conversation.class).getLast().status()).isEqualTo(Status.WAITING);
        assertThat(asked.alerts()).isEmpty();
        UUID conversation = told(asked, jane, ChatFrame.Conversation.class).getLast().id();
        Chats.Handled more = chats.handle(jane, send(conversation, "Are you there?"));
        assertThat(more.tells()).extracting(Chats.Tell::accountId).doesNotContain(sam);
        assertThat(told(more, jane, ChatFrame.Messages.class)).isNotEmpty();
        Chats.Handled reply = chats.handle(sam, send(conversation, "Hi Jane"));
        assertThat(told(reply, jane, ChatFrame.Conversation.class).getLast().status()).isEqualTo(Status.OPEN);
        assertThat(reply.alerts()).extracting(Chats.Alert::accountId).containsExactly(jane);
        assertThat(texts(caughtUp(sam))).containsExactly("Hi Sam", "Hi Jane");
        assertThat(texts(caughtUp(jane))).containsExactly("Hi Sam", "Are you there?", "Hi Jane");

        // Sam blocked Lee: Lee's message looks sent to him, and Sam never hears of it, even once he unblocks Lee.
        chats.handle(sam, new ChatFrame.Block(leeGitHub.id()));
        Chats.Handled blocked = chats.handle(lee, send(SAM_GITHUB, "Hello?"));
        assertThat(blocked.tells()).extracting(Chats.Tell::accountId).containsOnly(lee);
        assertThat(told(blocked, lee, ChatFrame.Conversation.class).getLast().status()).isEqualTo(Status.WAITING);
        chats.handle(sam, new ChatFrame.Unblock(leeGitHub.id()));
        assertThat(caughtUp(sam).answers()).filteredOn(ChatFrame.Conversation.class::isInstance).hasSize(1);

        // Taking messages from friends only, Lee's first message to Jane is withheld too; accepted friends talk freely.
        chats.handle(jane, new ChatFrame.Settings(new Privacy(Privacy.Who.FRIENDS, Privacy.Who.ANYONE, true, true, true), Notifications.DEFAULT));
        assertThat(chats.handle(lee, send(JANE_GITHUB, "Hi Jane")).tells()).extracting(Chats.Tell::accountId).containsOnly(lee);
        befriend(jane, lee);
        Chats.Handled friendly = chats.handle(lee, send(JANE_GITHUB, "Now we're friends"));
        assertThat(told(friendly, jane, ChatFrame.Conversation.class).getLast().status()).isEqualTo(Status.OPEN);
        assertThat(texts(caughtUp(jane))).containsExactlyInAnyOrder("Hi Sam", "Are you there?", "Hi Jane", "Now we're friends");

        // A request hidden from the list stays hidden; someone removed takes their conversations along.
        chats.handle(sam, new ChatFrame.Settings(new Privacy(Privacy.Who.ANYONE, Privacy.Who.ANYONE, true, true, true), Notifications.DEFAULT));
        UUID fromLee = told(chats.handle(lee, send(SAM_GITHUB, "One more?")), lee, ChatFrame.Conversation.class).getLast().id();
        assertThat(told(chats.handle(sam, new ChatFrame.Hide(fromLee)), sam, ChatFrame.Conversation.class).getLast().status()).isEqualTo(Status.HIDDEN);
        assertThat(caughtUp(sam).answers()).filteredOn(ChatFrame.Conversation.class::isInstance).hasSize(1);
        // Lee hears that his is over, and so does a device that writes there without having heard.
        Chats.Handled removed = devices.removePerson(SAM).orElseThrow();
        assertThat(told(removed, lee, ChatFrame.Conversation.class)).extracting(ChatFrame.Conversation::id, ChatFrame.Conversation::status)
                .containsExactly(tuple(fromLee, Status.HIDDEN));
        Chats.Handled late = chats.handle(lee, send(fromLee, "Still there?"));
        assertThat(only(late, ChatFrame.Conversation.class).status()).isEqualTo(Status.HIDDEN);
        assertThat(late.tells()).isEmpty();
        assertThat(texts(caughtUp(jane))).containsExactly("Now we're friends");
    }

    @Test
    void someoneStartsThirtyConversationsADayAndACatchUpBringsAPageOfFifty()
    {
        String jane = chatAccount(JANE, JANE_GITHUB);
        for (int index = 0; index < 31; index++) {
            GitHubUser other = new GitHubUser(2000 + index, "person-" + index);
            chatAccount("person" + index + "@example.com", other);
            assertThat(chats.handle(jane, send(other, "Hi")).tells()).hasSize(index < 30 ? 2 : 0);
        }
        clock.advance(Duration.ofDays(1));
        assertThat(chats.handle(jane, send(new GitHubUser(2030, "person-30"), "Hi")).tells()).hasSize(2);

        // A conversation longer than a page catches up to its newest 50, with a gap before them; older pages come on request.
        String sam = chatAccount(SAM, SAM_GITHUB);
        befriend(jane, sam);
        UUID conversation = told(chats.handle(jane, send(SAM_GITHUB, "Message 1")), jane, ChatFrame.Conversation.class).getLast().id();
        for (int index = 2; index <= 120; index++) {
            chats.handle(jane, send(conversation, "Message " + index));
        }
        ChatFrame.Messages newest = only(caughtUp(sam), ChatFrame.Messages.class);
        assertThat(newest.gap()).isTrue();
        assertThat(newest.before()).isEmpty();
        assertThat(newest.messages()).extracting(ChatFrame.Message::number).containsExactlyElementsOf(LongStream.rangeClosed(71, 120).boxed().toList());
        ChatFrame.Messages older = only(chats.handle(sam, new ChatFrame.Older(conversation, Optional.empty(), 71)), ChatFrame.Messages.class);
        assertThat(older.before()).contains(71L);
        assertThat(older.messages()).extracting(ChatFrame.Message::number).containsExactlyElementsOf(LongStream.rangeClosed(21, 70).boxed().toList());

        // A device that holds the latest change hears only what changed since; one too far behind hears the newest page again.
        chats.handle(jane, new ChatFrame.Edit(older.messages().getFirst().id(), "Message 21, edited"));
        ChatFrame.CatchUp.Seen held = new ChatFrame.CatchUp.Seen(conversation, 120);
        ChatFrame.Messages changed = only(caughtUp(sam, held), ChatFrame.Messages.class);
        assertThat(changed.gap()).isFalse();
        assertThat(changed.messages()).extracting(ChatFrame.Message::text).containsExactly("Message 21, edited");
        ChatFrame.CatchUp.Seen behind = new ChatFrame.CatchUp.Seen(conversation, 60);
        assertThat(only(caughtUp(sam, behind), ChatFrame.Messages.class).gap()).isTrue();
    }

    @Test
    void aGroupTakesInAnAdminsFriendsAndWhoeverItsLinkLetsIn()
    {
        String jane = chatAccount(JANE, JANE_GITHUB);
        String sam = chatAccount(SAM, SAM_GITHUB);
        GitHubUser leeGitHub = new GitHubUser(1005, "lee-example");
        String lee = chatAccount("lee@example.com", leeGitHub);
        befriend(jane, sam);

        // Jane is its admin; Sam, her friend, is in it, and Lee, who isn't her friend, is not.
        UUID group = UUID.randomUUID();
        Chats.Handled started = chats.handle(jane, new ChatFrame.NewGroup(group, "example/harbor", ImmutableList.of(SAM_GITHUB.id(), leeGitHub.id())));
        ChatFrame.Group known = told(started, sam, ChatFrame.Group.class).getLast();
        assertThat(known.people()).containsExactly(new ChatFrame.Group.Member(JANE_GITHUB, true), new ChatFrame.Group.Member(SAM_GITHUB, false));
        assertThat(started.tells()).extracting(Chats.Tell::accountId).doesNotContain(lee);
        ChatFrame.Conversation general = told(started, sam, ChatFrame.Conversation.class).getLast();
        assertThat(general.id()).isEqualTo(known.general());
        assertThat(general.topic()).contains(new ChatFrame.Conversation.Topic(group, "General", 0));

        // Only an admin adds people, names it, makes others admins, or makes its link, whose code the server keeps only the hash of.
        assertThat(chats.handle(sam, new ChatFrame.Link(group, 7, Optional.of(1))).answers()).isEmpty();
        assertThat(chats.handle(sam, new ChatFrame.Rename(group, "Harbor")).tells()).isEmpty();
        assertThat(chats.handle(sam, new ChatFrame.Admin(group, SAM_GITHUB.id(), true)).tells()).isEmpty();
        Chats.Handled linked = chats.handle(jane, new ChatFrame.Link(group, 7, Optional.of(1)));
        String code = only(linked, ChatFrame.Linked.class).code();
        assertThat(database()).doesNotContain(code);
        assertThat(told(linked, jane, ChatFrame.Group.class).getLast().link()).isPresent();
        assertThat(told(linked, sam, ChatFrame.Group.class).getLast().link()).isEmpty();

        // Lee sees what the link joins before joining; joined, Lee may read what was said before, with nothing of it unread.
        chats.handle(jane, send(general.id(), "Hi all"));
        ChatFrame.Looked.Invite invite = only(chats.handle(lee, new ChatFrame.Look(code)), ChatFrame.Looked.class).invite().orElseThrow();
        assertThat(invite.name()).isEqualTo("example/harbor");
        assertThat(invite.people()).isEqualTo(2);
        assertThat(invite.friends()).isEmpty();
        assertThat(invite.admins()).containsExactly(JANE_GITHUB);
        assertThat(invite.joined()).isFalse();
        Chats.Handled joined = chats.handle(lee, new ChatFrame.Join(code));
        assertThat(told(joined, lee, ChatFrame.Conversation.class).getFirst().unread()).isZero();
        assertThat(told(joined, lee, ChatFrame.Messages.class).getLast().messages()).extracting(ChatFrame.Message::text).startsWith("Hi all");
        ChatFrame.Message line = told(joined, sam, ChatFrame.Messages.class).getLast().messages().getFirst();
        assertThat(line.event()).contains(ChatFrame.Message.Event.JOINED);
        assertThat(line.from()).isEqualTo(leeGitHub);
        assertThat(line.text()).isEqualTo("jane-example");

        // It let in the one person it was for; a new one ends in time, and stops when its maker takes someone out.
        String kim = chatAccount("kim@example.com", new GitHubUser(1006, "kim-example"));
        assertThat(only(chats.handle(kim, new ChatFrame.Look(code)), ChatFrame.Looked.class).invite()).isEmpty();
        assertThat(only(chats.handle(kim, new ChatFrame.Join(code)), ChatFrame.Looked.class).invite()).isEmpty();
        String second = only(chats.handle(jane, new ChatFrame.Link(group, 1, Optional.empty())), ChatFrame.Linked.class).code();
        assertThat(only(chats.handle(kim, new ChatFrame.Look(second)), ChatFrame.Looked.class).invite()).isPresent();
        clock.advance(Duration.ofDays(1));
        assertThat(only(chats.handle(kim, new ChatFrame.Look(second)), ChatFrame.Looked.class).invite()).isEmpty();
        String third = only(chats.handle(jane, new ChatFrame.Link(group, 1, Optional.empty())), ChatFrame.Linked.class).code();
        Chats.Handled removed = chats.handle(jane, new ChatFrame.RemovePerson(group, leeGitHub.id()));
        assertThat(told(removed, lee, ChatFrame.Gone.class)).containsExactly(new ChatFrame.Gone(group));
        assertThat(only(chats.handle(lee, new ChatFrame.Join(third)), ChatFrame.Looked.class).invite()).isEmpty();
        // Out of the group, Lee neither writes to it nor hears it.
        assertThat(chats.handle(lee, send(general.id(), "Still here?")).tells()).isEmpty();
        assertThat(chats.handle(lee, new ChatFrame.Older(general.id(), Optional.empty(), 100)).answers()).isEmpty();
        assertThat(caughtUp(lee).answers()).isEmpty();

        // The last admin stays one; once Jane leaves, Sam is the admin, and the group goes with its last person.
        chats.handle(jane, new ChatFrame.Admin(group, JANE_GITHUB.id(), false));
        assertThat(told(chats.handle(jane, new ChatFrame.RemovePerson(group, JANE_GITHUB.id())), sam, ChatFrame.Group.class).getLast().people())
                .containsExactly(new ChatFrame.Group.Member(SAM_GITHUB, true));
        chats.handle(sam, new ChatFrame.RemovePerson(group, SAM_GITHUB.id()));
        for (String table : List.of("chat_group", "chat_group_member", "chat_conversation", "chat_member", "chat_message")) {
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Long.class)).isZero();
        }
    }

    @Test
    void aThreadStaysOutOfItsTopicAndReachesThoseInItEvenInAMutedGroup()
    {
        String jane = chatAccount(JANE, JANE_GITHUB);
        String sam = chatAccount(SAM, SAM_GITHUB);
        GitHubUser leeGitHub = new GitHubUser(1005, "lee-example");
        String lee = chatAccount("lee@example.com", leeGitHub);
        befriend(jane, sam);
        befriend(jane, lee);
        UUID group = UUID.randomUUID();
        chats.handle(jane, new ChatFrame.NewGroup(group, "example/harbor", ImmutableList.of(SAM_GITHUB.id(), leeGitHub.id())));

        // Anyone in the group starts a topic; the same name again finds it, letter case aside.
        UUID topic = UUID.randomUUID();
        assertThat(told(chats.handle(sam, new ChatFrame.NewTopic(topic, group, "example/harbor#482")), lee, ChatFrame.Conversation.class).getLast().id()).isEqualTo(topic);
        Chats.Handled same = chats.handle(lee, new ChatFrame.NewTopic(UUID.randomUUID(), group, "Example/Harbor#482"));
        assertThat(told(same, lee, ChatFrame.Conversation.class).getLast().id()).isEqualTo(topic);

        // Sam muted the group and hears nothing of a plain message; one that names him reaches him, and an address doesn't.
        chats.handle(sam, new ChatFrame.Mute(group, true));
        ChatFrame.Send first = send(topic, "Retries are capped now. Mail sam@sam-example.com");
        Chats.Handled plain = chats.handle(jane, first);
        assertThat(plain.alerts()).isEmpty();
        assertThat(told(plain, sam, ChatFrame.Conversation.class).getLast())
                .extracting(ChatFrame.Conversation::unread, ChatFrame.Conversation::mentions, ChatFrame.Conversation::muted)
                .containsExactly(1, 0, true);
        Chats.Handled named = chats.handle(jane, send(topic, "@Sam-Example, can you look?"));
        assertThat(named.alerts()).containsExactly(new Chats.Alert(sam, topic, told(named, sam, ChatFrame.Messages.class).getLast().messages().getLast().id(), "jane-example",
                Optional.of("example/harbor"), Optional.empty()));
        assertThat(told(named, sam, ChatFrame.Conversation.class).getLast().mentions()).isEqualTo(1);
        assertThat(told(named, sam, ChatFrame.Messages.class).getLast().messages().getLast().reaches()).containsExactly(SAM_GITHUB.id());

        // A reply in the thread shows under its first message, counts for Jane, who wrote that, and leaves Lee's unread count alone.
        ChatFrame.Send reply = new ChatFrame.Send(UUID.randomUUID(), Optional.of(topic), Optional.empty(), "Looks right.", Optional.empty(), Optional.of(first.id()));
        Chats.Handled replied = chats.handle(sam, reply);
        assertThat(told(replied, jane, ChatFrame.Conversation.class).getLast()).extracting(ChatFrame.Conversation::unread, ChatFrame.Conversation::mentions).containsExactly(1, 1);
        assertThat(told(replied, lee, ChatFrame.Conversation.class).getLast().unread()).isEqualTo(2);
        assertThat(replied.alerts()).extracting(Chats.Alert::accountId).containsExactly(jane);
        List<ChatFrame.Message> heard = told(replied, lee, ChatFrame.Messages.class).getLast().messages();
        assertThat(heard.getFirst().replies()).contains(new ChatFrame.Message.Replies(1, 3, heard.getLast().sentAt(), ImmutableList.of(SAM_GITHUB)));
        assertThat(heard.getLast().thread()).contains(first.id());

        // Under a reply it goes to the same thread, which now reaches Sam too; a topic's older messages leave the thread out, and the thread has its own.
        Chats.Handled again = chats.handle(jane, new ChatFrame.Send(UUID.randomUUID(), Optional.of(topic), Optional.empty(), "Thanks", Optional.empty(), Optional.of(reply.id())));
        assertThat(again.alerts()).extracting(Chats.Alert::accountId).containsExactly(sam);
        assertThat(only(chats.handle(lee, new ChatFrame.Older(topic, Optional.empty(), 100)), ChatFrame.Messages.class).messages())
                .extracting(ChatFrame.Message::number).containsExactly(1L, 2L);
        ChatFrame.Messages thread = only(chats.handle(lee, new ChatFrame.Older(topic, Optional.of(first.id()), 100)), ChatFrame.Messages.class);
        assertThat(thread.thread()).contains(first.id());
        assertThat(thread.messages()).extracting(ChatFrame.Message::text).containsExactly("Looks right.", "Thanks");

        // Sam's app says it posted his reply on GitHub too; nobody else can say so.
        String url = "https://github.com/example/harbor/pull/482#discussion_r2100000001";
        assertThat(chats.handle(jane, new ChatFrame.Posted(reply.id(), url)).tells()).isEmpty();
        assertThat(told(chats.handle(sam, new ChatFrame.Posted(reply.id(), url)), lee, ChatFrame.Messages.class).getLast().messages().getLast().posted()).contains(url);

        // Lee, no admin, can't take back Sam's reply; Jane can, and the thread's count follows.
        assertThat(chats.handle(lee, new ChatFrame.Delete(reply.id())).tells()).isEmpty();
        Chats.Handled deleted = chats.handle(jane, new ChatFrame.Delete(reply.id()));
        assertThat(told(deleted, lee, ChatFrame.Messages.class).getLast().messages().getFirst().replies().orElseThrow().count()).isEqualTo(1);

        // Every message of a group pushes only to who asked for it, but for a thread they aren't in, and mentions can be off.
        chats.handle(lee, new ChatFrame.Settings(Privacy.DEFAULT, new Notifications(true, false, true, false)));
        assertThat(chats.handle(jane, send(topic, "Shipping today")).alerts()).extracting(Chats.Alert::accountId).containsExactly(lee);
        assertThat(chats.handle(jane, send(topic, "@lee-example?")).alerts()).isEmpty();

        // Sam removed: his words go, their places stay, and the group goes on without him.
        chats.handle(sam, send(topic, "I'm off"));
        assertThat(told(devices.removePerson(SAM).orElseThrow(), lee, ChatFrame.Group.class).getLast().people()).extracting(ChatFrame.Group.Member::github)
                .containsExactly(JANE_GITHUB, leeGitHub);
        Chats.Handled caught = caughtUp(jane);
        assertThat(only(caught, ChatFrame.Group.class).people()).extracting(ChatFrame.Group.Member::github).containsExactly(JANE_GITHUB, leeGitHub);
        assertThat(texts(caught)).doesNotContain("I'm off").contains("Shipping today");
        ChatFrame.Message gone = caught.answers().stream().filter(ChatFrame.Messages.class::isInstance).flatMap(answer -> ((ChatFrame.Messages) answer).messages().stream())
                .filter(message -> message.deleted()).findFirst().orElseThrow();
        assertThat(gone.from().login()).isEqualTo("ghost");
    }

    @Test
    void aPinnedMessageShowsForEveryoneThereAndAPinnedChatOnlyForWhoPinnedIt()
    {
        String jane = chatAccount(JANE, JANE_GITHUB);
        String sam = chatAccount(SAM, SAM_GITHUB);
        befriend(jane, sam);
        ChatFrame.Send first = send(SAM_GITHUB, "Ship the retry fix in 1.8");
        UUID conversation = told(chats.handle(jane, first), jane, ChatFrame.Conversation.class).getLast().id();

        // Sam pins Jane's message: both see it, with a line that says so and counts as unread for nobody.
        Chats.Handled pinned = chats.handle(sam, new ChatFrame.Pin(first.id(), true));
        ChatFrame.Pins.Pinned pin = told(pinned, jane, ChatFrame.Pins.class).getLast().pins().getFirst();
        assertThat(pin.message().text()).isEqualTo("Ship the retry fix in 1.8");
        assertThat(pin.by()).isEqualTo(SAM_GITHUB);
        assertThat(told(pinned, sam, ChatFrame.Pins.class).getLast().pins()).containsExactly(pin);
        ChatFrame.Message line = told(pinned, jane, ChatFrame.Messages.class).getLast().messages().getFirst();
        assertThat(line.event()).contains(ChatFrame.Message.Event.PINNED);
        assertThat(line.replyTo()).contains(first.id());
        assertThat(chats.handle(sam, new ChatFrame.Pin(first.id(), true)).tells()).isEmpty();
        assertThat(chats.handle(sam, new ChatFrame.Edit(line.id(), "Not words")).tells()).isEmpty();
        Chats.Handled caught = caughtUp(jane);
        assertThat(only(caught, ChatFrame.Pins.class).pins()).containsExactly(pin);
        assertThat(only(caught, ChatFrame.Conversation.class).unread()).isZero();

        // The chat stays at the top of Jane's list alone, on each of her devices.
        Chats.Handled kept = chats.handle(jane, new ChatFrame.PinChat(conversation, true));
        assertThat(told(kept, jane, ChatFrame.Conversation.class).getLast().pinned()).isTrue();
        assertThat(told(kept, sam, ChatFrame.class)).isEmpty();

        // One deleted is pinned no more; what someone Sam blocked pins stays from him.
        chats.handle(jane, new ChatFrame.Delete(first.id()));
        assertThat(only(caughtUp(sam), ChatFrame.Pins.class).pins()).isEmpty();
        ChatFrame.Send second = send(conversation, "Release notes are up");
        chats.handle(sam, second);
        chats.handle(sam, new ChatFrame.Block(JANE_GITHUB.id()));
        Chats.Handled unheard = chats.handle(jane, new ChatFrame.Pin(second.id(), true));
        assertThat(told(unheard, jane, ChatFrame.Pins.class).getLast().pins()).hasSize(1);
        assertThat(told(unheard, sam, ChatFrame.Pins.class).getLast().pins()).isEmpty();
        assertThat(told(unheard, sam, ChatFrame.Messages.class)).isEmpty();

        // In a group too, whoever is in it: someone new hears the pins, and a topic that comes back to a list brings them. A thread's reply can't be one.
        chats.handle(sam, new ChatFrame.Unblock(JANE_GITHUB.id()));
        UUID group = UUID.randomUUID();
        UUID topic = UUID.randomUUID();
        chats.handle(jane, new ChatFrame.NewGroup(group, "example/harbor", ImmutableList.of()));
        chats.handle(jane, new ChatFrame.NewTopic(topic, group, "Release 1.8"));
        ChatFrame.Send cut = send(topic, "The cut is tomorrow at 10:00 UTC");
        chats.handle(jane, cut);
        ChatFrame.Send reply = new ChatFrame.Send(UUID.randomUUID(), Optional.of(topic), Optional.empty(), "Got it", Optional.empty(), Optional.of(cut.id()));
        chats.handle(jane, reply);
        assertThat(chats.handle(jane, new ChatFrame.Pin(reply.id(), true)).tells()).isEmpty();
        chats.handle(jane, new ChatFrame.Pin(cut.id(), true));
        Chats.Handled added = chats.handle(jane, new ChatFrame.AddPeople(group, ImmutableList.of(SAM_GITHUB.id())));
        assertThat(told(added, sam, ChatFrame.Pins.class).stream().flatMap(pins -> pins.pins().stream())).extracting(known -> known.message().id()).containsExactly(cut.id());
        chats.handle(sam, new ChatFrame.Hide(topic));
        assertThat(told(chats.handle(jane, send(topic, "Notes are up")), sam, ChatFrame.Pins.class).getLast().pins()).hasSize(1);
        assertThat(told(chats.handle(sam, new ChatFrame.PinChat(group, true)), sam, ChatFrame.Group.class).getLast().pinned()).isTrue();
        assertThat(told(chats.handle(sam, new ChatFrame.Pin(cut.id(), false)), jane, ChatFrame.Pins.class).getLast().pins()).isEmpty();
    }

    @Test
    void aSearchFindsEveryWordInTheChatsOnThePersonsListAlone()
    {
        String jane = chatAccount(JANE, JANE_GITHUB);
        String sam = chatAccount(SAM, SAM_GITHUB);
        GitHubUser leeGitHub = new GitHubUser(1005, "lee-example");
        String lee = chatAccount("lee@example.com", leeGitHub);
        befriend(jane, sam);
        befriend(jane, lee);
        UUID withSam = told(chats.handle(jane, send(SAM_GITHUB, "The backoff waits 100% too long")), jane, ChatFrame.Conversation.class).getLast().id();
        clock.advance(Duration.ofMinutes(1));
        chats.handle(lee, send(JANE_GITHUB, "Is the Backoff per mirror?"));
        clock.advance(Duration.ofMinutes(1));
        UUID group = UUID.randomUUID();
        UUID topic = UUID.randomUUID();
        chats.handle(jane, new ChatFrame.NewGroup(group, "example/harbor", ImmutableList.of(SAM_GITHUB.id())));
        chats.handle(jane, new ChatFrame.NewTopic(topic, group, "backoff"));
        ChatFrame.Send first = send(topic, "Two ways to wait");
        chats.handle(sam, first);
        chats.handle(sam, new ChatFrame.Send(UUID.randomUUID(), Optional.of(topic), Optional.empty(), "A backoff with jitter", Optional.empty(), Optional.of(first.id())));

        // The newest first, letter case aside, and where a reply's thread is.
        ChatFrame.Searched found = search(jane, "backoff", Optional.empty(), 0);
        assertThat(found.hits()).extracting(hit -> hit.message().text())
                .containsExactly("A backoff with jitter", "Is the Backoff per mirror?", "The backoff waits 100% too long");
        assertThat(found.hits().getFirst().under()).contains(1L);
        assertThat(found.more()).isFalse();
        assertThat(search(sam, "backoff", Optional.empty(), 0).hits()).extracting(ChatFrame.Searched.Hit::conversation).containsExactly(topic, withSam);

        // Every word, as it is typed; in one chat, or a whole group.
        assertThat(search(jane, " long  backoff ", Optional.empty(), 0).hits()).hasSize(1);
        assertThat(search(jane, "0% t", Optional.empty(), 0).hits()).hasSize(1);
        assertThat(search(jane, "1_0", Optional.empty(), 0).hits()).isEmpty();
        assertThat(search(jane, "backoff", Optional.of(withSam), 0).hits()).hasSize(1);
        assertThat(search(jane, "backoff", Optional.of(group), 0).hits()).hasSize(1);
        assertThat(search(lee, "backoff", Optional.of(group), 0).hits()).isEmpty();

        // Not what's deleted or in a chat off the list, nor what the other's block keeps from them; a page at a time.
        chats.handle(sam, new ChatFrame.Hide(withSam));
        assertThat(search(sam, "backoff", Optional.empty(), 0).hits()).extracting(ChatFrame.Searched.Hit::conversation).containsExactly(topic);
        chats.handle(jane, new ChatFrame.Block(leeGitHub.id()));
        ChatFrame.Send withheld = send(JANE_GITHUB, "Still about the backoff");
        chats.handle(lee, withheld);
        assertThat(search(jane, "still about", Optional.empty(), 0).hits()).isEmpty();
        assertThat(search(lee, "still about", Optional.empty(), 0).hits()).hasSize(1);
        chats.handle(lee, new ChatFrame.Delete(withheld.id()));
        assertThat(search(lee, "still about", Optional.empty(), 0).hits()).isEmpty();
        for (int index = 0; index <= ChatFrame.MAX_HITS; index++) {
            chats.handle(jane, send(topic, "Nightly run " + index));
        }
        assertThat(search(jane, "nightly", Optional.empty(), 0)).extracting(page -> page.hits().size(), ChatFrame.Searched::more).containsExactly(ChatFrame.MAX_HITS, true);
        assertThat(search(jane, "nightly", Optional.empty(), 1)).extracting(page -> page.hits().getFirst().message().text(), ChatFrame.Searched::more)
                .containsExactly("Nightly run 0", false);
    }

    private ChatFrame.Searched search(String accountId, String query, Optional<UUID> in, int page)
    {
        return only(chats.handle(accountId, new ChatFrame.Search(query, in, page)), ChatFrame.Searched.class);
    }

    @Test
    void aGroupsFramesReachDevicesThroughTheSocket()
            throws Exception
    {
        admin();
        TestDevice jane = chatter(JANE, JANE_GITHUB);
        TestDevice sam = chatter(SAM, SAM_GITHUB);
        befriend(chatId(JANE_GITHUB), chatId(SAM_GITHUB));
        UUID group = UUID.randomUUID();
        jane.send(new Chat(new ChatFrame.NewGroup(group, "example/harbor", ImmutableList.of(SAM_GITHUB.id()))));
        UUID general = sam.talk(ChatFrame.Group.class, any -> true).general();
        jane.send(new Chat(new ChatFrame.Link(group, 7, Optional.empty())));
        assertThat(jane.talk(ChatFrame.Linked.class, any -> true).group()).isEqualTo(group);
        sam.send(new Chat(send(general, "Hi all")));
        assertThat(jane.talk(ChatFrame.Messages.class, any -> true).messages().getFirst().text()).isEqualTo("Hi all");
        jane.send(new Chat(new ChatFrame.RemovePerson(group, SAM_GITHUB.id())));
        assertThat(sam.talk(ChatFrame.Gone.class, any -> true).group()).isEqualTo(group);

        // Only the server says how a group stands.
        jane.send(new Chat(new ChatFrame.Gone(group)));
        assertThat(jane.closeCode()).isEqualTo(4400);
    }

    @Test
    void anAdminHearsAReportWithTheWordsBeforeItAndDeletesWhatItsAboutForEveryone()
            throws Exception
    {
        TestDevice admin = chatAdmin();
        TestDevice jane = chatter(JANE, JANE_GITHUB);
        TestDevice sam = chatter(SAM, SAM_GITHUB);
        befriend(chatId(JANE_GITHUB), chatId(SAM_GITHUB));
        assertThat(jane.chat(state -> !state.friends().isEmpty()).admins()).containsExactly(ADMIN_GITHUB.id());
        UUID group = UUID.randomUUID();
        jane.send(new Chat(new ChatFrame.NewGroup(group, "example/harbor", ImmutableList.of(SAM_GITHUB.id()))));
        UUID general = sam.talk(ChatFrame.Group.class, any -> true).general();
        for (int index = 1; index <= 6; index++) {
            jane.send(new Chat(send(general, "Message " + index)));
        }
        ChatFrame.Send rude = send(general, "You only waste our time.");
        sam.talk(ChatFrame.Messages.class, heard -> heard.messages().getLast().text().equals("Message 6"));
        sam.send(new Chat(rude));
        jane.talk(ChatFrame.Messages.class, heard -> heard.messages().getLast().id().equals(rude.id()));

        // The admin, who isn't in the group, hears it with the five messages before it; Jane, that it waits. Sam hears nothing.
        jane.send(new Chat(report(rude.id(), "Second time this week.", true)));
        ChatFrame.State reported = jane.chat(state -> !state.reported().isEmpty());
        assertThat(reported.reported()).containsExactly(new Reported(rude.id(), Standing.WAITING));
        assertThat(reported.blocked()).extracting(ChatFrame.Person::github).containsExactly(SAM_GITHUB);
        assertThat(reported.reports()).isEmpty();
        Reports.Waiting waiting = admin.chat(state -> !state.reports().orElseThrow().waiting().isEmpty()).reports().orElseThrow().waiting().getFirst();
        assertThat(waiting.about()).isEqualTo(SAM_GITHUB);
        assertThat(waiting.groups()).isEqualTo(1);
        assertThat(waiting.where()).contains(new Reports.Where("example/harbor", "General"));
        assertThat(waiting.subject()).isEqualTo(Subject.MESSAGE);
        assertThat(waiting.said()).extracting(Reports.Said::text).containsExactly("Message 2", "Message 3", "Message 4", "Message 5", "Message 6", rude.text());
        assertThat(waiting.by()).extracting(Reports.By::github, Reports.By::reason, Reports.By::note)
                .containsExactly(tuple(JANE_GITHUB, Reason.INSULT, Optional.of("Second time this week.")));
        // Friends still, however Jane sees Sam, so nothing of what he hears changed.
        assertThat(sam.chat(state -> !state.friends().isEmpty()).reported()).isEmpty();
        assertThat(sam.pollChat(300)).isNull();

        // Only an admin decides. Deleted, it's gone for everyone, and the words with it.
        jane.send(new Chat(new Judge(waiting.id(), Verdict.DELETE)));
        admin.send(new Chat(new Judge(waiting.id(), Verdict.DELETE)));
        assertThat(sam.talk(ChatFrame.Messages.class, heard -> heard.messages().getLast().id().equals(rude.id()) && heard.messages().getLast().deleted())).isNotNull();
        assertThat(jane.chat(any -> true).reported()).isEmpty();
        Reports done = admin.chat(any -> true).reports().orElseThrow();
        assertThat(done.waiting()).isEmpty();
        assertThat(done.done()).extracting(Reports.Done::about, Reports.Done::verdict, Reports.Done::by, Reports.Done::suspended)
                .containsExactly(tuple(SAM_GITHUB, Verdict.DELETE, ADMIN_GITHUB, false));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM chat_report_line", Long.class)).isZero();
    }

    @Test
    void someoneSuspendedIsOffTheServerOnEveryDeviceUntilAnAdminLetsThemBackIn()
            throws Exception
    {
        TestDevice admin = chatAdmin();
        TestDevice jane = chatter(JANE, JANE_GITHUB);
        TestDevice sam = chatter(SAM, SAM_GITHUB);
        befriend(chatId(JANE_GITHUB), chatId(SAM_GITHUB));
        ChatFrame.Send first = send(JANE_GITHUB, "Join at fastcoin.example");
        ChatFrame.Send second = send(JANE_GITHUB, "Last chance");
        sam.send(new Chat(first));
        sam.send(new Chat(second));
        jane.talk(ChatFrame.Messages.class, heard -> heard.messages().getLast().id().equals(second.id()));
        jane.send(new Chat(report(first.id(), "", false)));
        jane.send(new Chat(report(second.id(), "", false)));
        List<Reports.Waiting> waiting = admin.chat(state -> state.reports().orElseThrow().waiting().size() == 2).reports().orElseThrow().waiting();
        assertThat(waiting).allSatisfy(report -> assertThat(report.where()).isEmpty());

        // Suspending ends every report of them, and what they wrote stays.
        admin.send(new Chat(new Judge(waiting.getFirst().id(), Verdict.SUSPEND)));
        assertThat(sam.closeCode()).isEqualTo(4423);
        assertThat(jane.chat(state -> state.reported().stream().anyMatch(known -> known.standing() == Standing.SUSPENDED)).reported())
                .containsExactlyInAnyOrder(new Reported(first.id(), Standing.SUSPENDED), new Reported(second.id(), Standing.SUSPENDED));
        Reports suspended = admin.chat(state -> state.reports().orElseThrow().waiting().isEmpty()).reports().orElseThrow();
        assertThat(suspended.done()).singleElement().satisfies(done -> assertThat(done.suspended()).isTrue());
        assertThat(texts(caughtUp(chatId(JANE_GITHUB)))).containsExactly(first.text(), second.text());
        TestDevice again = sam.twin().speaksChat().connect(port);
        again.send(new Hello(again.hello(HOST)));
        assertThat(again.closeCode()).isEqualTo(4423);
        assertThat(devices.chatPushTokens(chatId(SAM_GITHUB))).isEmpty();

        admin.send(new Chat(new Judge(suspended.done().getFirst().id(), Verdict.LET_IN)));
        assertThat(admin.chat(any -> true).reports().orElseThrow().done()).singleElement().satisfies(done -> assertThat(done.suspended()).isFalse());
        TestDevice back = sam.twin().speaksChat().connect(port);
        back.greet(HOST);
        assertThat(back.chat(any -> true).friends()).hasSize(1);
    }

    @Test
    void aReportReachesTheOtherAdminsAloneAndGoesNinetyDaysAfterItsVerdict()
    {
        String jane = chatAccount(JANE, JANE_GITHUB);
        String sam = chatAccount(SAM, SAM_GITHUB);
        String lee = chatAccount("lee@example.com", LEE_GITHUB);
        befriend(jane, sam);
        befriend(lee, sam);

        // With nobody to judge it, or only whoever it's about, there's no report.
        chats.handle(jane, reportPerson(SAM_GITHUB, "Spam"));
        String admin = chatAccount(ADMIN, ADMIN_GITHUB);
        accounts.findById(admin).ifPresent(account -> {
            account.admin(true);
            accounts.save(account);
        });
        chats.handle(jane, reportPerson(ADMIN_GITHUB, "Spam"));
        assertThat(chatReports.count()).isZero();

        // What two people report is one report, whose words stay as they were; the same person's again changes nothing.
        UUID group = UUID.randomUUID();
        chats.handle(sam, new ChatFrame.NewGroup(group, "example/harbor", ImmutableList.of(JANE_GITHUB.id(), LEE_GITHUB.id())));
        UUID topic = UUID.randomUUID();
        chats.handle(sam, new ChatFrame.NewTopic(topic, group, "example/harbor#482"));
        ChatFrame.Send first = send(topic, "Two ways to wait");
        chats.handle(jane, first);
        ChatFrame.Send rude = new ChatFrame.Send(UUID.randomUUID(), Optional.of(topic), Optional.empty(), "Nobody asked you.", Optional.empty(), Optional.of(first.id()));
        chats.handle(sam, rude);
        chats.handle(jane, report(rude.id(), "", false));
        chats.handle(sam, new ChatFrame.Edit(rude.id(), "Thanks!"));
        chats.handle(lee, report(rude.id(), "", false));
        chats.handle(lee, report(rude.id(), "", false));
        chats.handle(sam, report(rude.id(), "", false));
        Reports.Waiting waiting = reports(admin).waiting().getFirst();
        assertThat(waiting.said()).extracting(Reports.Said::text).containsExactly("Two ways to wait", "Nobody asked you.");
        assertThat(waiting.by()).extracting(Reports.By::github).containsExactly(JANE_GITHUB, LEE_GITHUB);

        // Someone who asked to be a friend is reported with their note; whoever left takes what they wrote and reported along.
        GitHubUser kimGitHub = new GitHubUser(1006, "kim-example");
        String kim = chatAccount("kim@example.com", kimGitHub);
        chats.handle(kim, new ChatFrame.Ask(JANE_GITHUB.id(), Optional.of("Earn 3x this week")));
        chats.handle(jane, reportPerson(kimGitHub, "A bot?"));
        assertThat(reports(admin).waiting()).extracting(Reports.Waiting::about).containsExactly(kimGitHub, SAM_GITHUB);
        assertThat(reports(admin).waiting()).extracting(Reports.Waiting::subject).containsExactly(Subject.REQUEST, Subject.MESSAGE);
        assertThat(reports(admin).waiting().getFirst().said()).extracting(Reports.Said::text).containsExactly("Earn 3x this week");
        devices.removePerson(JANE);
        assertThat(reports(admin).waiting()).singleElement().satisfies(report -> {
            assertThat(report.said()).extracting(Reports.Said::text).containsExactly("Nobody asked you.");
            assertThat(report.by()).extracting(Reports.By::github).containsExactly(LEE_GITHUB);
        });

        // Another admin sees it too, but never one about themself, nor may they be suspended.
        accounts.findById(sam).ifPresent(account -> {
            account.admin(true);
            accounts.save(account);
        });
        assertThat(reports(sam).waiting()).isEmpty();
        assertThat(chatState(lee).admins()).containsExactlyInAnyOrder(ADMIN_GITHUB.id(), SAM_GITHUB.id());
        chats.handle(sam, new Judge(waiting.id(), Verdict.DISMISS));
        chats.handle(admin, new Judge(waiting.id(), Verdict.SUSPEND));
        assertThat(chats.handle(sam, new ChatFrame.Delete(rude.id())).changed()).contains(admin);
        assertThat(reports(admin).waiting()).extracting(Reports.Waiting::subject).containsExactly(Subject.DELETED);
        chats.handle(admin, new Judge(waiting.id(), Verdict.DISMISS));
        assertThat(reports(admin).waiting()).isEmpty();
        assertThat(chatState(lee).reported()).containsExactly(new Reported(rude.id(), Standing.LEFT));

        // A done one goes after 90 days, but someone still suspended can be let back in by theirs; a person reports at most thirty times a day.
        chats.handle(lee, reportPerson(kimGitHub, "Again"));
        chats.handle(admin, new Judge(reports(admin).waiting().getFirst().id(), Verdict.SUSPEND));
        clock.advance(Duration.ofDays(91));
        chats.tidy();
        assertThat(chatState(lee).reported()).isEmpty();
        assertThat(reports(admin).done()).extracting(Reports.Done::about).containsExactly(kimGitHub);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM chat_report_by", Long.class)).isZero();
        for (int index = 0; index < 31; index++) {
            GitHubUser other = new GitHubUser(2000 + index, "person-" + index);
            chatAccount("person" + index + "@example.com", other);
            chats.handle(lee, reportPerson(other, "Spam"));
        }
        assertThat(reports(admin).waiting()).hasSize(30);
    }

    @Test
    void offensiveWordsAreMarkedAndAPushShowsThemOnlyFromAFriend()
    {
        String jane = chatAccount(JANE, JANE_GITHUB);
        String sam = chatAccount(SAM, SAM_GITHUB);
        String lee = chatAccount("lee@example.com", LEE_GITHUB);
        befriend(jane, sam);
        befriend(jane, lee);
        UUID group = UUID.randomUUID();
        UUID general = told(chats.handle(jane, new ChatFrame.NewGroup(group, "example/harbor", ImmutableList.of(SAM_GITHUB.id(), LEE_GITHUB.id()))), jane, ChatFrame.Group.class)
                .getLast().general();
        for (String person : List.of(jane, sam)) {
            chats.handle(person, new ChatFrame.Settings(Privacy.DEFAULT, new Notifications(true, true, true, true)));
        }

        // Lee is Jane's friend and not Sam's. Plain words that sound rough are fine.
        ChatFrame.Send fine = send(general, "Kill the process and abort the cockpit build");
        assertThat(told(chats.handle(lee, fine), sam, ChatFrame.Messages.class).getLast().messages().getLast().offensive()).isFalse();
        ChatFrame.Send offensive = send(general, "Free PORN at example.com");
        Chats.Handled sent = chats.handle(lee, offensive);
        assertThat(told(sent, sam, ChatFrame.Messages.class).getLast().messages().getLast().offensive()).isTrue();
        assertThat(sent.alerts()).extracting(Chats.Alert::accountId, Chats.Alert::text)
                .containsExactlyInAnyOrder(tuple(jane, Optional.of(offensive.text())), tuple(sam, Optional.empty()));
        assertThat(told(chats.handle(lee, new ChatFrame.Edit(offensive.id(), "Free tea at example.com")), sam, ChatFrame.Messages.class).getLast().messages().getLast().offensive())
                .isFalse();
        chats.handle(lee, new ChatFrame.Ask(SAM_GITHUB.id(), Optional.of("Porn inside")));
        assertThat(chatState(sam).incoming()).singleElement().satisfies(request -> assertThat(request.offensive()).isTrue());

        // With covering off, the push shows it too. Someone who blocked its sender isn't pushed it, nor is it unread for them.
        chats.handle(sam, new ChatFrame.Settings(new Privacy(Privacy.Who.ANYONE, Privacy.Who.ANYONE, true, true, false), new Notifications(true, true, true, true)));
        assertThat(chats.handle(lee, send(general, "More porn")).alerts()).extracting(Chats.Alert::text).containsOnly(Optional.of("More porn"));
        chats.handle(sam, new ChatFrame.Read(general, 100));
        chats.handle(sam, new ChatFrame.Block(LEE_GITHUB.id()));
        Chats.Handled blocked = chats.handle(lee, send(general, "@sam-example are you there?"));
        assertThat(blocked.alerts()).extracting(Chats.Alert::accountId).containsExactly(jane);
        assertThat(told(blocked, sam, ChatFrame.Conversation.class).getLast().unread()).isZero();
        assertThat(told(blocked, jane, ChatFrame.Conversation.class).getLast().unread()).isPositive();
    }

    @Test
    void whatADeviceHearsFirstAsksTheDatabaseLittle()
    {
        String jane = chatAccount(JANE, JANE_GITHUB);
        for (int index = 0; index < 20; index++) {
            befriend(jane, chatAccount("friend" + index + "@example.com", new GitHubUser(2000 + index, "friend-" + index)));
        }
        Statistics statistics = entities.unwrap(SessionFactory.class).getStatistics();
        statistics.setStatisticsEnabled(true);
        // The least of a few, as the server's own tick asks in between.
        assertThat(IntStream.range(0, 5).mapToLong(_ -> {
            statistics.clear();
            assertThat(chatState(jane).friends()).hasSize(20);
            return statistics.getPrepareStatementCount();
        }).min().orElseThrow())
                // Each friend asked for alone would be twenty more, and every device hears this when the server is back.
                .isLessThan(15);
    }

    @Test
    void someoneWhoDeletesTheirAccountLeavesTheOthersChatsAtOnce()
            throws Exception
    {
        admin();
        TestDevice jane = chatter(JANE, JANE_GITHUB);
        TestDevice sam = chatter(SAM, SAM_GITHUB);
        befriend(chatId(JANE_GITHUB), chatId(SAM_GITHUB));
        jane.send(new Chat(send(SAM_GITHUB, "Hi Sam")));
        UUID conversation = sam.talk(ChatFrame.Messages.class, any -> true).conversation();
        jane.send(new Chat(new ChatFrame.Repositories(ImmutableList.of("example/harbor"))));
        jane.chat(state -> !state.friends().isEmpty());

        sam.send(new DeleteAccount());
        assertThat(jane.talk(ChatFrame.Conversation.class, stands -> stands.status() == Status.HIDDEN).id()).isEqualTo(conversation);
        jane.chat(state -> state.friends().isEmpty());
    }

    /** Someone else's first Mac, speaking chat, joined with an admin's invite that names their GitHub user. */
    private TestDevice chatter(String email, GitHubUser github)
            throws Exception
    {
        TestDevice mac = new TestDevice().speaksChat().connect(port);
        assertThat(mac.join(devices.invite(Optional.of(ADMIN), email, Optional.of(github)).orElseThrow().code(), HOST).features()).containsExactly(ChatFrame.FEATURE);
        return mac;
    }

    /** The first admin's Mac, speaking chat, with a GitHub user. */
    private TestDevice chatAdmin()
            throws Exception
    {
        TestDevice mac = new TestDevice().speaksChat().connect(port);
        mac.join(devices.setupCode(), HOST);
        mac.send(new Manage(Manage.Action.GITHUB, ADMIN, Optional.of(ADMIN_GITHUB)));
        mac.chat(state -> state.reports().isPresent());
        return mac;
    }

    private static ChatFrame.Report report(UUID message, String note, boolean block)
    {
        return new ChatFrame.Report(Optional.of(message), Optional.empty(), Reason.INSULT, Optional.of(note).filter(words -> !words.isEmpty()), block);
    }

    private static ChatFrame.Report reportPerson(GitHubUser person, String note)
    {
        return new ChatFrame.Report(Optional.empty(), Optional.of(person.id()), Reason.SPAM, Optional.of(note), false);
    }

    private Reports reports(String adminId)
    {
        return chatState(adminId).reports().orElseThrow();
    }

    /** Someone with a GitHub user and no devices, for the rules of chat alone. */
    private String chatAccount(String email, GitHubUser github)
    {
        AccountEntity account = new AccountEntity(UUID.randomUUID(), email, false, UUID.randomUUID(), clock.millis());
        account.github(github);
        return accounts.save(account).getId();
    }

    /** The account of someone with this GitHub user. */
    private String chatId(GitHubUser github)
    {
        return accounts.findByGithubId(github.id()).orElseThrow().getId();
    }

    /** Each asks the other, which makes them friends. */
    private void befriend(String one, String other)
    {
        chats.handle(one, new ChatFrame.Ask(accounts.findById(other).orElseThrow().getGitHub().orElseThrow().id(), Optional.empty()));
        chats.handle(other, new ChatFrame.Ask(accounts.findById(one).orElseThrow().getGitHub().orElseThrow().id(), Optional.empty()));
    }

    private static ChatFrame.Send send(GitHubUser to, String text)
    {
        return new ChatFrame.Send(UUID.randomUUID(), Optional.empty(), Optional.of(to.id()), text, Optional.empty(), Optional.empty());
    }

    private static ChatFrame.Send send(UUID conversation, String text)
    {
        return new ChatFrame.Send(UUID.randomUUID(), Optional.of(conversation), Optional.empty(), text, Optional.empty(), Optional.empty());
    }

    /** What every chat device of this person heard, of this kind, with what it caught up on after. */
    private <T extends ChatFrame> List<T> told(Chats.Handled handled, String accountId, Class<T> kind)
    {
        return Stream.concat(
                        handled.tells().stream().filter(tell -> tell.accountId().equals(accountId)).map(Chats.Tell::frame),
                        handled.brings().get(accountId).stream().flatMap(id -> chats.catchUp(accountId, id, Optional.empty()).stream()))
                .filter(kind::isInstance)
                .map(kind::cast)
                .toList();
    }

    /** What a device of this person hears of every chat when it catches up, holding these changes. */
    private Chats.Handled caughtUp(String accountId, ChatFrame.CatchUp.Seen... seen)
    {
        return new Chats.Handled(chats.toCatchUp(accountId).orElseThrow().stream()
                .map(id -> chats.catchUp(accountId, id, Stream.of(seen).filter(held -> held.conversation().equals(id)).map(ChatFrame.CatchUp.Seen::change).findFirst()))
                .flatMap(List::stream)
                .toList(), ImmutableList.of(), ImmutableListMultimap.of(), ImmutableList.of(), ImmutableSet.of());
    }

    /** The one answer of this kind. */
    private static <T extends ChatFrame> T only(Chats.Handled handled, Class<T> kind)
    {
        List<T> found = handled.answers().stream().filter(kind::isInstance).map(kind::cast).toList();
        assertThat(found).hasSize(1);
        return found.getFirst();
    }

    /** The words of every message a catch-up brought. */
    private static List<String> texts(Chats.Handled caughtUp)
    {
        return caughtUp.answers().stream()
                .filter(ChatFrame.Messages.class::isInstance)
                .flatMap(answer -> ((ChatFrame.Messages) answer).messages().stream())
                .map(ChatFrame.Message::text)
                .toList();
    }

    private ChatFrame.State chatState(String accountId)
    {
        return chats.state(accountId).orElseThrow();
    }

    /** A person's next Mac, approved by one of their devices. */
    private TestDevice nextDevice(TestDevice approver, String email)
            throws Exception
    {
        TestDevice mac = new TestDevice().connect(port);
        assertThat(((Request) mac.ask(email, true, HOST)).state()).isEqualTo(Request.State.WAITING);
        UUID root = approver.account(account -> account.waiting().stream().anyMatch(asking -> asking.deviceId().equals(mac.id))).rootId();
        approver.send(approver.approve(mac, TestDevice.name(email), root, System.currentTimeMillis()));
        assertThat(mac.next()).isInstanceOf(Welcome.class);
        return mac;
    }

    private static List<UUID> ids(List<ServerFrame> frames)
    {
        synchronized (frames) {
            return frames.stream().filter(Envelope.class::isInstance).map(frame -> ((Envelope) frame).id()).collect(toImmutableList());
        }
    }

    private String run(String... arguments)
    {
        return run(0, arguments);
    }

    private String run(int status, String... arguments)
    {
        ByteArrayOutputStream printed = new ByteArrayOutputStream();
        assertThat(commands.run(arguments, new PrintStream(printed, true, UTF_8))).isEqualTo(status);
        writtenElsewhere(DATA);
        return printed.toString(UTF_8);
    }

    /** What the server sees of a command, which its terminal runs in a process of its own: another connection wrote to the database. */
    static void writtenElsewhere(Path data)
    {
        try (Connection other = DriverManager.getConnection("jdbc:sqlite:" + data.resolve("server.db") + "?busy_timeout=30000");
                Statement statement = other.createStatement()) {
            statement.execute("PRAGMA user_version = 1");
        }
        catch (SQLException failed) {
            throw new IllegalStateException(failed);
        }
    }

    private static PrintStream quiet()
    {
        return new PrintStream(new ByteArrayOutputStream(), true, UTF_8);
    }

    /** Every value in every table, blobs both as text and as base64. */
    private String database()
    {
        StringBuilder all = new StringBuilder();
        for (String table : jdbc.queryForList("SELECT name FROM sqlite_master WHERE type = 'table'", String.class)) {
            jdbc.query("SELECT * FROM \"" + table + "\"", row -> {
                for (int column = 1; column <= row.getMetaData().getColumnCount(); column++) {
                    Object value = row.getObject(column);
                    if (value instanceof byte[] bytes) {
                        all.append(new String(bytes, ISO_8859_1)).append(Base64.getEncoder().encodeToString(bytes));
                    }
                    else {
                        all.append(value);
                    }
                    all.append('\n');
                }
            });
        }
        return all.toString();
    }

    static void await(BooleanSupplier condition)
            throws InterruptedException
    {
        for (int attempt = 0; attempt < 100 && !condition.getAsBoolean(); attempt++) {
            Thread.sleep(50);
        }
        assertThat(condition.getAsBoolean()).isTrue();
    }

    @Test
    void invitesOnlyServerHasNoSignIn()
            throws Exception
    {
        TestDevice mac = new TestDevice();
        URI page = URI.create("http://localhost:" + port + "/sign-in?key=" + Devices.keyHash(mac.keys.getPublic().getEncoded()));
        assertThat(HttpClient.newHttpClient().send(HttpRequest.newBuilder(page).build(), HttpResponse.BodyHandlers.discarding()).statusCode()).isEqualTo(404);
    }

    private static Path temporaryFolder()
    {
        try {
            return Files.createTempDirectory("shifting-server-test");
        }
        catch (IOException failed) {
            throw new IllegalStateException(failed);
        }
    }
}
