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

import io.github.shiftinglabs.shifting.remote.protocol.SealingKey;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Away;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Delivered;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Envelope;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Hello;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Key;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Received;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Register;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Revoke;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Taken;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Welcome;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.UUID;
import java.util.function.BooleanSupplier;

import static io.github.shiftinglabs.shifting.support.DeviceSignatures.pairingKey;
import static java.nio.charset.StandardCharsets.ISO_8859_1;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "shifting.server.host=" + TestServerSocket.HOST,
        "shifting.server.hello-timeout=2s",
        "shifting.server.tick=100"})
@ExtendWith(OutputCaptureExtension.class)
class TestServerSocket
{
    static final String HOST = "test.example";
    private static final Path DATA = temporaryFolder();

    @LocalServerPort
    private int port;
    @Autowired
    private Devices devices;
    @Autowired
    private Commands commands;
    @Autowired
    private JdbcTemplate jdbc;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry)
    {
        registry.add("spring.datasource.url", () -> "jdbc:sqlite:" + DATA.resolve("server.db") + "?journal_mode=WAL&busy_timeout=30000");
    }

    @Test
    void aPhoneAndAMacPassSealedEnvelopesThatTheServerNeverKeeps(CapturedOutput output)
            throws Exception
    {
        long now = System.currentTimeMillis();
        String invite = devices.invite();
        TestDevice mac = new TestDevice().connect(port);
        assertThat(mac.register(invite, HOST).keys()).isEmpty();
        mac.send(mac.sealingKey(now));
        TestDevice phone = new TestDevice();
        mac.send(mac.member(phone, now));
        await(() -> devices.admitted(phone.id).isPresent());

        Welcome welcome = phone.connect(port).greet(HOST);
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

        // A resend is passed on once.
        phone.send(phone.envelope(id, mac, sealed));
        assertThat(phone.next()).isEqualTo(new Taken(id));
        assertThat(mac.poll(300)).isNull();

        // A recipient that isn't connected: the sender hears at once, and uses iCloud.
        TestDevice away = new TestDevice();
        mac.send(mac.member(away, now));
        await(() -> devices.admitted(away.id).isPresent());
        UUID lost = UUID.randomUUID();
        phone.send(phone.envelope(lost, away, sealed));
        assertThat(phone.next()).isEqualTo(new Away(lost));

        // Neither its database nor its log holds any of what was sealed.
        String encoded = Base64.getEncoder().encodeToString(sealed);
        assertThat(database()).doesNotContain("words the server must never keep").doesNotContain(encoded);
        assertThat(output.getAll()).doesNotContain("words the server must never keep").doesNotContain(encoded);
    }

    @Test
    void hellosThatDontCheckOutCloseTheConnection()
            throws Exception
    {
        String unused = devices.invite();
        TestDevice elsewhere = new TestDevice().connect(port);
        elsewhere.send(new Register(unused, elsewhere.keys.getPublic().getEncoded(), elsewhere.hello("elsewhere.example")));
        assertThat(elsewhere.closeCode()).isEqualTo(4401);

        TestDevice stranger = new TestDevice().connect(port);
        stranger.send(new Hello(stranger.hello(HOST)));
        assertThat(stranger.closeCode()).isEqualTo(4403);

        String invite = devices.invite();
        TestDevice first = new TestDevice().connect(port);
        first.register(invite, HOST);
        TestDevice second = new TestDevice().connect(port);
        second.send(new Register(invite, second.keys.getPublic().getEncoded(), second.hello(HOST)));
        assertThat(second.closeCode()).isEqualTo(4403);

        TestDevice silent = new TestDevice().connect(port);
        assertThat(silent.closeCode()).isEqualTo(4401);

        TestDevice early = new TestDevice().connect(port);
        early.send(new Received(UUID.randomUUID()));
        assertThat(early.closeCode()).isEqualTo(4401);

        first.sendText("not a frame");
        assertThat(first.closeCode()).isEqualTo(4400);
    }

    @Test
    void theNewestConnectionWinsAndARevokedOrRemovedDeviceIsCutOff()
            throws Exception
    {
        long now = System.currentTimeMillis();
        String invite = devices.invite();
        TestDevice mac = new TestDevice().connect(port);
        mac.register(invite, HOST);
        TestDevice phone = new TestDevice();
        mac.send(mac.member(phone, now));
        await(() -> devices.admitted(phone.id).isPresent());
        phone.connect(port).greet(HOST);

        TestDevice again = phone.twin().connect(port);
        again.greet(HOST);
        assertThat(phone.closeCode()).isEqualTo(4409);

        mac.send(new Revoke(phone.id));
        assertThat(again.closeCode()).isEqualTo(4403);

        ByteArrayOutputStream printed = new ByteArrayOutputStream();
        PrintStream out = new PrintStream(printed, true, UTF_8);
        assertThat(commands.run(new String[] {"invite"}, out)).isZero();
        assertThat(printed.toString(UTF_8)).matches(HOST + "/[A-HJ-NP-Z2-9]{4}(-[A-HJ-NP-Z2-9]{4}){3}\\s*");
        printed.reset();
        assertThat(commands.run(new String[] {"devices"}, out)).isZero();
        assertThat(printed.toString(UTF_8)).contains(mac.id.toString());
        assertThat(commands.run(new String[] {"remove", mac.id.toString()}, out)).isZero();
        mac.send(mac.sealingKey(now));
        assertThat(mac.closeCode()).isEqualTo(4403);
        assertThat(commands.run(new String[] {"remove", "not-an-id"}, out)).isEqualTo(2);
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
