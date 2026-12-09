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
import io.github.shiftinglabs.shifting.remote.protocol.SealingKey;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.ActivityEnded;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.ActivityToken;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.ActivityUpdate;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Asleep;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.CaughtUp;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Decide;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Delivered;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Envelope;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Full;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Hello;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Key;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Leave;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Offer;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Offered;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Pairing;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Presence;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.PushFailed;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.PushToken;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Pushed;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Received;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Request;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Revoke;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Roster;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Setup;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Taken;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Welcome;
import io.github.shiftinglabs.shifting.remote.server.repository.ActivityTokenRepository;
import io.github.shiftinglabs.shifting.remote.server.repository.JoinRequestRepository;
import io.github.shiftinglabs.shifting.remote.server.repository.MacRepository;
import io.github.shiftinglabs.shifting.remote.server.repository.MemberRepository;
import io.github.shiftinglabs.shifting.remote.server.repository.PushTokenRepository;
import io.github.shiftinglabs.shifting.remote.server.repository.SealingKeyRepository;
import io.github.shiftinglabs.shifting.remote.server.repository.SetupCodeRepository;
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
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static io.github.shiftinglabs.shifting.support.DeviceSignatures.pairingKey;
import static java.nio.charset.StandardCharsets.ISO_8859_1;
import static java.nio.charset.StandardCharsets.UTF_8;
import static java.util.concurrent.CompletableFuture.completedFuture;
import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "shifting.server.host=" + TestServerSocket.HOST,
        "shifting.server.admin=" + TestServerSocket.ADMIN,
        "shifting.server.behind-proxy=true",
        "shifting.server.hello-timeout=2s",
        "shifting.server.tick=100"})
@ExtendWith(OutputCaptureExtension.class)
class TestServerSocket
{
    static final String HOST = "test.example";
    static final String ADMIN = "admin@example.com";
    private static final String JANE = "jane@example.com";
    private static final String SAM = "sam@example.com";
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
    private JdbcTemplate jdbc;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry)
    {
        registry.add("spring.datasource.url", () -> "jdbc:sqlite:" + DATA.resolve("server.db") + "?journal_mode=WAL&busy_timeout=30000");
    }

    /** The system clock, moved on by tests that need a day to pass. */
    static final class TestClock
            extends Clock
    {
        private final AtomicLong ahead = new AtomicLong();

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

        @Override
        public CompletableFuture<Boolean> alert(PushToken to, Envelope envelope)
        {
            asked.add(envelope.id());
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
        macs.deleteAllInBatch();
        setupCodes.deleteAllInBatch();
        joins.deleteAllInBatch();
        members.deleteAllInBatch();
        sealingKeys.deleteAllInBatch();
        pushTokens.deleteAllInBatch();
        activityTokens.deleteAllInBatch();
    }

    @AfterEach
    void now()
    {
        clock.ahead.set(0);
        pushes.takes.set(false);
        pushes.asked.clear();
        pushes.activities.clear();
    }

    @Test
    void aPhoneAndAMacPassSealedEnvelopesThatTheServerNeverKeeps(CapturedOutput output)
            throws Exception
    {
        long now = System.currentTimeMillis();
        TestDevice mac = admin();
        mac.send(mac.sealingKey(now));
        TestDevice phone = new TestDevice();
        mac.send(mac.member(phone, now));
        await(() -> devices.admitted(phone.id).isPresent());

        Welcome welcome = phone.connect(port).greet(HOST);
        assertThat(welcome.admin()).isFalse();
        assertThat(welcome.keys()).hasSize(1);
        assertThat(SealingKey.open(welcome.keys().getFirst(), pairingKey(mac.keys.getPublic().getEncoded())).deviceId()).isEqualTo(mac.id);
        phone.send(phone.sealingKey(now));
        assertThat(mac.nextBesidesRoster()).isInstanceOf(Key.class);

        byte[] sealed = "words the server must never keep".getBytes(UTF_8);
        UUID id = UUID.randomUUID();
        phone.send(phone.envelope(id, mac, sealed));
        assertThat(phone.next()).isEqualTo(new Taken(id));
        Envelope arrived = (Envelope) mac.nextBesidesRoster();
        assertThat(arrived.sealed()).isEqualTo(sealed);
        assertThat(arrived.from()).isEqualTo(phone.id);
        mac.send(new Received(id));
        assertThat(phone.next()).isEqualTo(new Delivered(id));

        // A resend is passed on once.
        phone.send(phone.envelope(id, mac, sealed));
        assertThat(phone.next()).isEqualTo(new Taken(id));
        assertThat(mac.poll(300)).isNull();

        // One for a recipient that isn't connected waits for it in memory.
        TestDevice away = new TestDevice();
        mac.send(mac.member(away, now));
        await(() -> devices.admitted(away.id).isPresent());
        UUID waiting = UUID.randomUUID();
        mac.send(mac.envelope(waiting, away, sealed));
        assertThat(mac.nextBesidesRoster()).isEqualTo(new Taken(waiting));

        // Neither its database nor its log holds any of what was sealed.
        String encoded = Base64.getEncoder().encodeToString(sealed);
        assertThat(database()).doesNotContain("words the server must never keep").doesNotContain(encoded);
        assertThat(output.getAll()).doesNotContain("words the server must never keep").doesNotContain(encoded);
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
            assertThat(mac.nextBesidesRoster()).isEqualTo(new Taken(id));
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
        assertThat(mac.nextBesidesRoster()).isEqualTo(new Taken(live));
        assertThat(mac.nextBesidesRoster()).isEqualTo(new Delivered(receipt));
        phone.close();
        TestDevice again = phone.twin().connect(port);
        again.greet(HOST);
        again.caughtUp();
        assertThat(ids(again.log)).containsExactly(status, live);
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
            assertThat(mac.nextBesidesRoster()).isInstanceOf(Taken.class);
        }
        UUID refused = UUID.randomUUID();
        mac.send(mac.envelope(refused, phone, new byte[] {1}));
        assertThat(mac.nextBesidesRoster()).isEqualTo(new Full(refused));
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

        // Said again six days on, it lasts a week from then; then, unrenewed, it's gone and tidied away.
        clock.advance(Duration.ofDays(6));
        devices.savePushToken(phone.id, TOKEN);
        clock.advance(Duration.ofDays(6));
        assertThat(devices.pushToken(phone.id)).isPresent();
        clock.advance(Duration.ofDays(2));
        assertThat(devices.pushToken(phone.id)).isEmpty();
        devices.tidy();
        assertThat(pushTokens.count()).isZero();

        // A token Apple says is wrong goes, but not one the phone has sent since.
        PushToken newer = new PushToken(new byte[] {4, 5, 6}, TOKEN.topic(), TOKEN.environment());
        devices.savePushToken(phone.id, newer);
        devices.dropPushToken(phone.id, TOKEN);
        assertThat(devices.pushToken(phone.id)).isPresent();
        devices.dropPushToken(phone.id, newer);
        assertThat(devices.pushToken(phone.id)).isEmpty();

        // A removed phone's token goes with it, and a Mac has none to give.
        devices.savePushToken(phone.id, TOKEN);
        assertThat(devices.remove(phone.id)).isTrue();
        assertThat(pushTokens.count()).isZero();
        mac.send(TOKEN);
        assertThat(mac.closeCode()).isEqualTo(4400);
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
        TestDevice jane = member(mac, JANE);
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
        assertThat(mac.nextBesidesRoster()).isEqualTo(new PushFailed(untokened));
        assertThat(pushes.asked).isEmpty();

        // With its token, Apple's answer decides, whether or not the phone is connected; the alert never reaches it here.
        phone.connect(port).greet(HOST);
        phone.send(TOKEN);
        await(() -> devices.pushToken(phone.id).isPresent());
        UUID refused = UUID.randomUUID();
        mac.send(mac.alert(refused, phone, new byte[] {1}));
        assertThat(mac.nextBesidesRoster()).isEqualTo(new PushFailed(refused));
        pushes.takes.set(true);
        UUID pushed = UUID.randomUUID();
        mac.send(mac.alert(pushed, phone, new byte[] {1}));
        assertThat(mac.nextBesidesRoster()).isEqualTo(new Pushed(pushed));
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
    void theAdminsMacSetsUpOnceWithTheSetupLinesCodeAndTheAdminsEmail()
            throws Exception
    {
        String code = devices.setupCode();
        TestDevice elsewhere = new TestDevice().connect(port);
        elsewhere.send(new Setup(code, ADMIN, "Studio Mac", elsewhere.keys.getPublic().getEncoded(), elsewhere.hello("elsewhere.example")));
        assertThat(elsewhere.closeCode()).isEqualTo(4401);
        TestDevice someoneElse = new TestDevice().connect(port);
        someoneElse.send(new Setup(code, JANE, "Studio Mac", someoneElse.keys.getPublic().getEncoded(), someoneElse.hello(HOST)));
        assertThat(someoneElse.closeCode()).isEqualTo(4403);
        TestDevice guessing = new TestDevice().connect(port);
        guessing.send(new Setup("ABCD-EFGH-JKLM-NPQR", ADMIN, "Studio Mac", guessing.keys.getPublic().getEncoded(), guessing.hello(HOST)));
        assertThat(guessing.closeCode()).isEqualTo(4403);
        assertThat(devices.hasAdmin()).isFalse();

        TestDevice admin = new TestDevice().connect(port);
        assertThat(admin.setUp(code, "Admin@Example.com", HOST).admin()).isTrue();
        Roster roster = admin.roster();
        assertThat(roster.requests()).isEmpty();
        assertThat(roster.members()).singleElement().satisfies(mac -> {
            assertThat(mac.macId()).isEqualTo(admin.id);
            assertThat(mac.email()).isEqualTo(ADMIN);
            assertThat(mac.name()).isEqualTo("Studio Mac");
            assertThat(mac.admin()).isTrue();
        });

        // The code works once, and a new line cancels the one before.
        TestDevice second = new TestDevice().connect(port);
        second.send(new Setup(code, ADMIN, "Studio Mac", second.keys.getPublic().getEncoded(), second.hello(HOST)));
        assertThat(second.closeCode()).isEqualTo(4403);
        String replaced = devices.setupCode();
        devices.setupCode();
        TestDevice stale = new TestDevice().connect(port);
        stale.send(new Setup(replaced, ADMIN, "Studio Mac", stale.keys.getPublic().getEncoded(), stale.hello(HOST)));
        assertThat(stale.closeCode()).isEqualTo(4403);

        // The admin's Mac comes back with a plain hello.
        TestDevice back = admin.twin().connect(port);
        assertThat(back.greet(HOST).admin()).isTrue();
        assertThat(admin.closeCode()).isEqualTo(4409);
        assertThat(run("setup")).matches(HOST + "/[A-HJ-NP-Z2-9]{4}(-[A-HJ-NP-Z2-9]{4}){3}\\s*");
    }

    @Test
    void aMacAsksAndTheAdminApprovesItOnTheConnectionItWaitsOn(CapturedOutput output)
            throws Exception
    {
        TestDevice admin = admin();
        TestDevice jane = new TestDevice().connect(port, "203.0.113.7");
        Request waiting = (Request) jane.ask(JANE, true, HOST);
        assertThat(waiting.state()).isEqualTo(Request.State.WAITING);
        assertThat(waiting.expiresAt().orElseThrow()).isGreaterThan(clock.millis() + Devices.REQUEST_LIFETIME - 60_000);
        assertThat(joins.findById(jane.id.toString()).orElseThrow().getAddress()).contains("203.0.113.7");

        Roster asked = admin.roster();
        assertThat(asked.requests()).singleElement().satisfies(request -> {
            assertThat(request.macId()).isEqualTo(jane.id);
            assertThat(request.code()).isEqualTo(waiting.code().orElseThrow());
            assertThat(request.email()).isEqualTo(JANE);
            assertThat(request.name()).isEqualTo("jane’s Mac");
        });
        admin.send(new Decide(jane.id, Decide.Choice.APPROVE));
        assertThat(((Welcome) jane.next()).admin()).isFalse();
        Roster approved = admin.roster();
        assertThat(approved.requests()).isEmpty();
        assertThat(approved.members()).extracting(Roster.Joined::email).containsExactly(ADMIN, JANE);

        // Emails and names are kept for the admin, never logged.
        assertThat(output.getAll()).doesNotContain(JANE).doesNotContain("jane’s Mac").doesNotContain(ADMIN);
    }

    @Test
    void anAnswerFromTheCommandLineReachesAMacThatWaitsOrComesBack()
            throws Exception
    {
        TestDevice jane = new TestDevice().connect(port);
        String code = ((Request) jane.ask(JANE, true, HOST)).code().orElseThrow();
        assertThat(run("requests")).contains(code).contains(JANE);
        assertThat(run("approve", code.substring(0, 3) + " " + code.substring(3))).startsWith("Approved jane’s Mac (jane@example.com)");
        assertThat(jane.next()).isInstanceOf(Welcome.class);

        // A Mac approved while it was away gets in when it comes back.
        TestDevice sam = new TestDevice().connect(port);
        Request asked = (Request) sam.ask(SAM, true, HOST);
        sam.close();
        assertThat(run("approve", asked.code().orElseThrow())).startsWith("Approved");
        assertThat(sam.twin().connect(port).ask(SAM, false, HOST)).isInstanceOf(Welcome.class);

        TestDevice lee = new TestDevice().connect(port);
        assertThat(run("decline", ((Request) lee.ask("lee@example.com", true, HOST)).code().orElseThrow())).startsWith("Declined");
        assertThat(lee.next()).isEqualTo(Request.answered(Request.State.DECLINED));
        assertThat(lee.closeCode()).isEqualTo(4403);
        assertThat(commands.run(new String[] {"approve", "12345"}, quiet())).isEqualTo(1);
        assertThat(commands.run(new String[] {"invite"}, quiet())).isEqualTo(2);
    }

    @Test
    void declinedRemovedAndExpiredMacsHearHowTheirRequestsEnded()
            throws Exception
    {
        TestDevice admin = admin();
        TestDevice jane = new TestDevice().connect(port);
        jane.ask(JANE, true, HOST);
        admin.roster();
        admin.send(new Decide(jane.id, Decide.Choice.DECLINE));
        assertThat(jane.next()).isEqualTo(Request.answered(Request.State.DECLINED));
        assertThat(jane.closeCode()).isEqualTo(4403);
        admin.roster();

        // Coming back, it hears the answer again; asking again starts a new request.
        TestDevice back = jane.twin().connect(port);
        assertThat(back.ask(JANE, false, HOST)).isEqualTo(Request.answered(Request.State.DECLINED));
        assertThat(back.closeCode()).isEqualTo(4403);
        TestDevice again = jane.twin().connect(port);
        assertThat(((Request) again.ask(JANE, true, HOST)).state()).isEqualTo(Request.State.WAITING);
        admin.roster();

        // A removed Mac and its phones are cut off at once, and the Mac hears why when it comes back.
        TestDevice sam = member(admin, SAM);
        TestDevice phone = new TestDevice();
        sam.send(sam.member(phone, System.currentTimeMillis()));
        await(() -> devices.admitted(phone.id).isPresent());
        phone.connect(port).greet(HOST);
        admin.send(new Decide(sam.id, Decide.Choice.REMOVE));
        assertThat(sam.next()).isEqualTo(Request.answered(Request.State.REMOVED));
        assertThat(sam.closeCode()).isEqualTo(4403);
        assertThat(phone.closeCode()).isEqualTo(4403);
        TestDevice returning = sam.twin().connect(port);
        returning.send(new Hello(returning.hello(HOST)));
        assertThat(returning.next()).isEqualTo(Request.answered(Request.State.REMOVED));
        assertThat(returning.closeCode()).isEqualTo(4403);

        // The admin's own Mac can't remove itself.
        admin.send(new Decide(admin.id, Decide.Choice.REMOVE));
        assertThat(admin.closeCode()).isEqualTo(4400);

        // Unanswered for 24 hours, a request expires.
        clock.advance(Duration.ofHours(25));
        TestDevice late = jane.twin().connect(port);
        assertThat(late.ask(JANE, false, HOST)).isEqualTo(Request.answered(Request.State.EXPIRED));
        assertThat(late.closeCode()).isEqualTo(4403);
    }

    @Test
    void askingIsLimitedAndAWaitingMacMayOnlyLeave()
            throws Exception
    {
        List<TestDevice> waiting = new ArrayList<>();
        for (int index = 0; index < Devices.ASKS_PER_ADDRESS_HOUR; index++) {
            TestDevice mac = new TestDevice().connect(port, "198.51.100.9");
            assertThat(((Request) mac.ask("mac" + index + "@example.com", true, HOST)).state()).isEqualTo(Request.State.WAITING);
            waiting.add(mac);
        }
        TestDevice sixth = new TestDevice().connect(port, "198.51.100.9");
        sixth.asks("sixth@example.com", true, HOST);
        assertThat(sixth.closeCode()).isEqualTo(4429);

        // Other addresses ask until 20 wait in all.
        for (int index = waiting.size(); index < Devices.MOST_WAITING; index++) {
            TestDevice mac = new TestDevice().connect(port, "198.51.100." + (100 + index));
            assertThat(((Request) mac.ask("mac" + index + "@example.com", true, HOST)).state()).isEqualTo(Request.State.WAITING);
            waiting.add(mac);
        }
        TestDevice tooMany = new TestDevice().connect(port, "192.0.2.1");
        tooMany.asks("late@example.com", true, HOST);
        assertThat(tooMany.closeCode()).isEqualTo(4429);

        // Another key can't take over a Mac's request.
        TestDevice impostor = waiting.getFirst().impostor().connect(port, "192.0.2.2");
        impostor.asks("mac0@example.com", false, HOST);
        assertThat(impostor.closeCode()).isEqualTo(4403);

        // A waiting Mac may only leave, which ends its request.
        TestDevice leaving = waiting.get(1);
        leaving.send(new Leave());
        assertThat(leaving.closeCode()).isEqualTo(1000);
        await(() -> devices.joining(leaving.id).isEmpty());
        TestDevice chatty = waiting.get(2);
        chatty.send(new Received(UUID.randomUUID()));
        assertThat(chatty.closeCode()).isEqualTo(4400);
    }

    @Test
    void notesAndEnvelopesStayWithinOnePersonsDevices()
            throws Exception
    {
        long now = System.currentTimeMillis();
        TestDevice admin = admin();
        TestDevice jane = member(admin, JANE);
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

        // Only the admin's Mac decides.
        TestDevice admin = admin();
        TestDevice jane = member(admin, JANE);
        jane.send(new Decide(admin.id, Decide.Choice.REMOVE));
        assertThat(jane.closeCode()).isEqualTo(4400);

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

        assertThat(run("devices")).contains(mac.id.toString()).contains(ADMIN).contains("admin");
        assertThat(run("remove", mac.id.toString())).startsWith("Removed");
        mac.send(mac.sealingKey(now));
        assertThat(mac.nextBesidesRoster()).isEqualTo(Request.answered(Request.State.REMOVED));
        assertThat(mac.closeCode()).isEqualTo(4403);
        assertThat(commands.run(new String[] {"remove", "not-an-id"}, quiet())).isEqualTo(2);
    }

    @Test
    void aPhoneNotLetInPairsWithAHostWhileItsOfferIsOpenThenTheHostsNoteLetsItIn()
            throws Exception
    {
        TestDevice host = admin();
        byte[] offer = "an offer".getBytes(UTF_8);
        host.send(new Offer(offer, clock.millis() + 300_000));
        TestDevice phone = new TestDevice().connect(port);
        assertDocument(phone.pair(host.id, HOST), host.id, offer);

        // What the phone sends reaches the host with the phone's ID, and the host's answer reaches that phone alone.
        byte[] exchange = "an exchange".getBytes(UTF_8);
        phone.send(new Pairing(host.id, exchange));
        assertDocument(host.nextBesidesRoster(), phone.id, exchange);
        TestDevice other = new TestDevice().connect(port);
        assertThat(other.pair(host.id, HOST)).isInstanceOf(Offered.class);
        byte[] response = "a response".getBytes(UTF_8);
        host.send(new Pairing(phone.id, response));
        assertDocument(phone.next(), host.id, response);
        assertThat(other.poll(300)).isNull();

        // A new offer, as after a wrong code, reaches every phone pairing with the host.
        byte[] again = "a new offer".getBytes(UTF_8);
        host.send(new Offer(again, clock.millis() + 300_000));
        assertDocument(phone.next(), host.id, again);
        assertDocument(other.next(), host.id, again);

        // Approved, the phone is let in by the host's note, like any phone.
        host.send(host.member(phone, clock.millis()));
        await(() -> devices.admitted(phone.id).isPresent());
        assertThat(phone.twin().connect(port).greet(HOST)).isInstanceOf(Welcome.class);
    }

    @Test
    void pairingNeedsAnOpenOfferAndStaysWithinItsHostAndLimits()
            throws Exception
    {
        TestDevice host = admin();
        TestDevice early = new TestDevice().connect(port);
        assertThat(early.pair(host.id, HOST)).isNull();
        assertThat(early.closeCode()).isEqualTo(4403);
        // An offer that ends too far ahead is refused.
        host.send(new Offer("too long".getBytes(UTF_8), clock.millis() + 3_600_000));
        assertThat(host.closeCode()).isEqualTo(4400);

        TestDevice again = host.twin().connect(port);
        again.greet(HOST);
        again.send(new Offer("an offer".getBytes(UTF_8), clock.millis() + 300_000));
        TestDevice elsewhere = new TestDevice().connect(port);
        assertThat(elsewhere.pair(again.id, HOST)).isInstanceOf(Offered.class);
        elsewhere.send(new Pairing(UUID.randomUUID(), "to someone else".getBytes(UTF_8)));
        assertThat(elsewhere.closeCode()).isEqualTo(4400);

        TestDevice envelope = new TestDevice().connect(port);
        assertThat(envelope.pair(again.id, HOST)).isInstanceOf(Offered.class);
        envelope.send(envelope.envelope(UUID.randomUUID(), again, "sealed".getBytes(UTF_8)));
        assertThat(envelope.closeCode()).isEqualTo(4400);

        TestDevice chatty = new TestDevice().connect(port);
        assertThat(chatty.pair(again.id, HOST)).isInstanceOf(Offered.class);
        for (int sent = 0; sent < 9; sent++) {
            chatty.send(new Pairing(again.id, "a document".getBytes(UTF_8)));
        }
        assertThat(chatty.closeCode()).isEqualTo(4400);

        // Four at once at most.
        List<TestDevice> pairing = new ArrayList<>();
        for (int count = 0; count < 4; count++) {
            TestDevice phone = new TestDevice().connect(port);
            assertThat(phone.pair(again.id, HOST)).isInstanceOf(Offered.class);
            pairing.add(phone);
        }
        TestDevice fifth = new TestDevice().connect(port);
        assertThat(fifth.pair(again.id, HOST)).isNull();
        assertThat(fifth.closeCode()).isEqualTo(4429);

        // When the offer ends, so does pairing with it.
        clock.advance(Duration.ofMinutes(6));
        for (TestDevice phone : pairing) {
            assertThat(phone.closeCode()).isEqualTo(1000);
        }
    }

    /** An offer the server handed on, or a pairing document: whom it names and the bytes as they were sent. */
    private static void assertDocument(ServerFrame frame, UUID device, byte[] document)
    {
        switch (frame) {
            case Offered offered -> {
                assertThat(offered.hostId()).isEqualTo(device);
                assertThat(offered.document()).isEqualTo(document);
            }
            case Pairing pairing -> {
                assertThat(pairing.deviceId()).isEqualTo(device);
                assertThat(pairing.document()).isEqualTo(document);
            }
            case null, default -> throw new AssertionError("Not a pairing frame: " + frame);
        }
    }

    /** The admin's Mac, set up with a new setup line, with the roster it hears first taken. */
    private TestDevice admin()
            throws Exception
    {
        TestDevice mac = new TestDevice().connect(port);
        assertThat(mac.setUp(devices.setupCode(), ADMIN, HOST).admin()).isTrue();
        mac.roster();
        return mac;
    }

    /** A Mac the admin approved, with the rosters that brought the admin taken. */
    private TestDevice member(TestDevice admin, String email)
            throws Exception
    {
        TestDevice mac = new TestDevice().connect(port);
        assertThat(((Request) mac.ask(email, true, HOST)).state()).isEqualTo(Request.State.WAITING);
        admin.roster();
        admin.send(new Decide(mac.id, Decide.Choice.APPROVE));
        assertThat(((Welcome) mac.next()).admin()).isFalse();
        admin.roster();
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
        ByteArrayOutputStream printed = new ByteArrayOutputStream();
        assertThat(commands.run(arguments, new PrintStream(printed, true, UTF_8))).isZero();
        return printed.toString(UTF_8);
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

    private static void await(BooleanSupplier condition)
            throws InterruptedException
    {
        for (int attempt = 0; attempt < 100 && !condition.getAsBoolean(); attempt++) {
            Thread.sleep(50);
        }
        assertThat(condition.getAsBoolean()).isTrue();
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
