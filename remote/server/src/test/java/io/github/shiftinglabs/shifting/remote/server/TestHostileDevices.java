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
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Account;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Decide;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.DeleteAccount;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Manage;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Revoke;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Taken;
import io.github.shiftinglabs.shifting.remote.server.TestServerSocket.TestClock;
import io.github.shiftinglabs.shifting.remote.server.entity.AccountEntity;
import io.github.shiftinglabs.shifting.remote.server.entity.JoinRequestEntity;
import io.github.shiftinglabs.shifting.remote.server.entity.MacEntity;
import io.github.shiftinglabs.shifting.remote.server.repository.AccountRepository;
import io.github.shiftinglabs.shifting.remote.server.repository.JoinRequestRepository;
import io.github.shiftinglabs.shifting.remote.server.repository.MacRepository;
import io.github.shiftinglabs.shifting.remote.server.repository.SealingKeyRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import static java.nio.charset.StandardCharsets.ISO_8859_1;
import static org.assertj.core.api.Assertions.assertThat;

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
    private JoinRequestRepository requests;
    @Autowired
    private SealingKeyRepository sealingKeys;
    @Autowired
    private JdbcTemplate jdbc;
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
    void oneAccountsTroubleKeepsNobodyElseFromTheirChanges()
            throws Exception
    {
        TestDevice admin = member(TestServerSocket.ADMIN, true, new TestDevice());
        // The first the server gets to, by an ID it chose for that.
        TestDevice sam = member(SAM, false, new TestDevice(new UUID(7, 7)));
        TestDevice jane = member(JANE, false, new TestDevice());

        // However many devices it removes, an account keeps no more than its devices may hear of.
        for (int index = 0; index < Devices.MOST_REMOVED + 1; index++) {
            TestDevice phone = new TestDevice(UUID.randomUUID());
            sam.send(sam.member(phone, clock.millis()));
            sam.send(new Decide(phone.id, Decide.Choice.REMOVE, Optional.empty()));
        }
        assertThat(sam.account(account -> account.removed().size() == Devices.MOST_REMOVED)).isNotNull();
        await(() -> requests.count() == Devices.MOST_REMOVED);

        // One that couldn't be told all the same is cut off, and the others hear what's theirs.
        byte[] key = sam.keys.getPublic().getEncoded();
        for (int index = 0; index < 2; index++) {
            requests.save(JoinRequestEntity.removed(UUID.randomUUID(), key, SAM, "iPhone", Account.Device.Kind.PHONE, clock.millis()));
        }
        admin.send(new Manage(Manage.Action.REMOVE, JANE, Optional.empty()));
        assertThat(jane.closeCode()).isEqualTo(4403);
        assertThat(sam.closeCode()).isEqualTo(1013);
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
        // Four times, as it may have come in only after the first.
        for (int index = 0; index < 4; index++) {
            clock.advance(Duration.ofSeconds(26));
            sam.pinged();
        }
        assertThat(slow.closeCode()).isEqualTo(1001);
        assertThat(sam.closing()).isNotDone();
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
