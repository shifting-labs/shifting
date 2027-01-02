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
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.File;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.ListFiles;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.ListFiles.Which;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.ListedFiles;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.ListedFiles.Sent;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.Message;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.Reports.Said;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.Room;
import io.github.shiftinglabs.shifting.remote.protocol.GitHubUser;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Account;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Chat;
import io.github.shiftinglabs.shifting.remote.server.TestServerSocket.TestClock;
import io.github.shiftinglabs.shifting.remote.server.chat.ChatFileController;
import io.github.shiftinglabs.shifting.remote.server.chat.ChatFiles;
import io.github.shiftinglabs.shifting.remote.server.chat.Chats;
import io.github.shiftinglabs.shifting.remote.server.entity.AccountEntity;
import io.github.shiftinglabs.shifting.remote.server.entity.MacEntity;
import io.github.shiftinglabs.shifting.remote.server.repository.AccountRepository;
import io.github.shiftinglabs.shifting.remote.server.repository.MacRepository;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.tomcat.servlet.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

/** The pictures and files of chat: how they reach the server and the others in a chat, who gets none, and that they go. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "shifting.server.host=" + TestServerSocket.HOST,
        "shifting.server.admin=" + TestServerSocket.ADMIN,
        "shifting.server.megabytes-per-person=2",
        "shifting.server.chat-days=90",
        "shifting.server.tick=100"})
@Import(TestOpenSignUp.StandIns.class)
class TestChatFiles
{
    private static final Path DATA = folder();
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n', 0, 0, 0, 13};
    private static final int PIECE = 256 * 1024;

    @LocalServerPort
    private int port;
    @Autowired
    private Devices devices;
    @Autowired
    private AccountRepository accounts;
    @Autowired
    private MacRepository macs;
    @Autowired
    private Chats chats;
    @Autowired
    private ChatFiles files;
    @Autowired
    private ChatFileController uploads;
    @Autowired
    private EntityManagerFactory entities;
    @Autowired
    private FilePasses passes;
    @Autowired
    private Limits limits;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private TestClock clock;

    @TestConfiguration
    static class ShortLine
    {
        /** What isn't read soon waits here, as over a network, and isn't all taken in by this computer. */
        @Bean
        static WebServerFactoryCustomizer<TomcatServletWebServerFactory> shortLine()
        {
            return factory -> factory.addConnectorCustomizers(connector -> connector.setProperty("socket.txBufSize", "65536"));
        }
    }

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
        files.sweep();
        aside().forEach(name -> assertThat(DATA.resolve("files-unknown").resolve(name).toFile().delete()).isTrue());
        assertThat(onDisk()).isEmpty();
    }

    @AfterEach
    void now()
    {
        clock.ahead.set(0);
    }

    /** Someone with an account and a connected device that shows a pass. */
    private final class Person
    {
        private final TestDevice device = new TestDevice().speaksChat();
        private final String id;
        private final GitHubUser github;
        private final String pass;

        Person(String login, long githubId, boolean admin)
                throws Exception
        {
            github = new GitHubUser(githubId, login);
            AccountEntity account = new AccountEntity(UUID.randomUUID(), login + "@example.com", admin, device.id, clock.millis());
            account.github(github);
            id = accounts.save(account).getId();
            macs.save(new MacEntity(device.id, device.keys.getPublic().getEncoded(), "Studio Mac", Account.Device.Kind.MAC, id, clock.millis()));
            device.connect(port).greet(TestServerSocket.HOST);
            pass = pass();
        }

        String pass()
                throws Exception
        {
            device.send(new Chat(new ChatFrame.Pass()));
            return device.talk(ChatFrame.Passed.class, any -> true).token();
        }

        HttpResponse<byte[]> get(UUID file, String rest)
                throws Exception
        {
            return ask(pass, "GET", file + rest, new byte[0]);
        }

        HttpResponse<byte[]> put(UUID file, long size, long at, byte[] piece)
                throws Exception
        {
            return ask(pass, "PUT", file + "?size=" + size + "&at=" + at, piece);
        }

        /** Sends a whole file as an app does, with a small picture where it is one. */
        File sends(String name, byte[] bytes)
                throws Exception
        {
            UUID file = UUID.randomUUID();
            for (int at = 0; at < bytes.length; at += PIECE) {
                byte[] piece = Arrays.copyOfRange(bytes, at, Math.min(at + PIECE, bytes.length));
                assertThat(text(put(file, bytes.length, at, piece))).isEqualTo("" + (at + piece.length));
            }
            boolean picture = name.endsWith(".png");
            if (picture) {
                assertThat(ask(pass, "PUT", file + "/small", PNG).statusCode()).isEqualTo(200);
            }
            return new File(file, name, bytes.length, picture ? Optional.of(new File.Picture(640, 480)) : Optional.empty(), Optional.empty());
        }

        Chats.Handled says(UUID conversation, String text, File... files)
        {
            return chats.handle(id, send(conversation, text, files));
        }

        Room room()
        {
            return chats.state(id).orElseThrow().room().orElseThrow();
        }

        List<Sent> lists(Which which, Optional<UUID> in)
        {
            return ((ListedFiles) chats.handle(id, new ListFiles(which, in, 0)).answers().getFirst()).files();
        }
    }

    @Test
    void aFileGoesPieceByPieceAndReachesWhoeverSeesItsMessage()
            throws Exception
    {
        Person jane = new Person("jane-example", 1002, false);
        Person sam = new Person("sam-example", 1003, false);
        Person kim = new Person("kim-example", 1004, false);
        UUID talk = talk(jane, sam);
        byte[] bytes = random(600_000);
        UUID id = UUID.randomUUID();
        assertThat(text(jane.put(id, bytes.length, 0, new byte[0]))).isEqualTo("0");
        assertThat(text(jane.put(id, bytes.length, 0, Arrays.copyOf(bytes, PIECE)))).isEqualTo("" + PIECE);
        // One that comes twice, since its answer was lost, and one too far on, change nothing: each answer says where to go on.
        assertThat(text(jane.put(id, bytes.length, 0, Arrays.copyOf(bytes, PIECE)))).isEqualTo("" + PIECE);
        assertThat(text(jane.put(id, bytes.length, 2 * PIECE, new byte[] {1}))).isEqualTo("" + PIECE);

        // Until all of it is here no message takes it, and only its sender may ask for it.
        File log = new File(id, "ci-retry.log", bytes.length, Optional.empty(), Optional.of(new File.Words("try 1  503", 214)));
        assertThat(jane.says(talk, "The run", log).tells()).isEmpty();
        assertThat(sam.get(id, "").statusCode()).isEqualTo(404);
        assertThat(text(jane.put(id, bytes.length, PIECE, Arrays.copyOfRange(bytes, PIECE, 2 * PIECE)))).isEqualTo("" + 2 * PIECE);
        assertThat(text(jane.put(id, bytes.length, 2 * PIECE, Arrays.copyOfRange(bytes, 2 * PIECE, bytes.length)))).isEqualTo("" + bytes.length);
        assertThat(text(jane.put(id, bytes.length, bytes.length, new byte[] {1}))).isEqualTo("" + bytes.length);

        ChatFrame.Send send = send(talk, "The run", log);
        jane.device.send(new Chat(send));
        assertThat(sam.device.talk(ChatFrame.Messages.class, page -> page.messages().getFirst().text().equals("The run")).messages().getFirst().files()).containsExactly(log);
        assertThat(jane.device.chat(state -> state.room().orElseThrow().used() > 0).room()).contains(new Room(bytes.length, 2_000_000));
        // Sent again, as its answer was lost, it's the same message, and its file is still all here.
        assertThat(text(jane.put(id, bytes.length, 0, new byte[0]))).isEqualTo("" + bytes.length);
        assertThat(heard(chats.handle(jane.id, send), jane)).extracting(Message::files).containsExactly(ImmutableList.of(log));
        // A file is in one message.
        assertThat(jane.says(talk, "Once more", log).tells()).isEmpty();

        HttpResponse<byte[]> first = sam.get(id, "");
        assertThat(first.headers().firstValue("Content-Disposition")).contains("attachment");
        assertThat(first.headers().firstValue("X-Content-Type-Options")).contains("nosniff");
        assertThat(first.headers().firstValue("Content-Type")).contains("application/octet-stream");
        assertThat(first.body()).isEqualTo(Arrays.copyOf(bytes, 512 * 1024));
        assertThat(sam.get(id, "?at=" + 512 * 1024).body()).isEqualTo(Arrays.copyOfRange(bytes, 512 * 1024, bytes.length));
        assertThat(sam.get(id, "?at=" + bytes.length).body()).isEmpty();
        assertThat(sam.get(id, "/small").statusCode()).isEqualTo(404);
        // One read for the device, one for its account, one for the file and membership.
        assertThat(statements(() -> {
            MockHttpServletResponse response = new MockHttpServletResponse();
            uploads.give("Bearer " + sam.pass, id, bytes.length - 1, response);
            assertThat(response.getContentAsByteArray()).containsExactly(bytes[bytes.length - 1]);
        })).isEqualTo(3);
        for (HttpResponse<byte[]> refused : List.of(kim.get(id, ""), kim.put(id, bytes.length, 0, new byte[0]), sam.put(id, bytes.length, 0, new byte[0]))) {
            assertThat(refused.statusCode()).isEqualTo(404);
        }
    }

    @Test
    void onlyADeviceThatIsStillLetInGetsAnything()
            throws Exception
    {
        Person jane = new Person("jane-example", 1002, false);
        Person sam = new Person("sam-example", 1003, false);
        UUID talk = talk(jane, sam);
        File file = jane.sends("notes.zip", random(1_000));
        jane.says(talk, "", file);
        for (String wrong : List.of("", "Bearer ", "Bearer " + "x".repeat(43), sam.pass, "Basic " + sam.pass)) {
            assertThat(send(HttpRequest.newBuilder(at(file.id() + "")).header("Authorization", wrong).build()).statusCode()).isEqualTo(401);
        }
        assertThat(send(HttpRequest.newBuilder(at(file.id() + "")).build()).statusCode()).isEqualTo(401);

        // A pass ends after an hour, and with its device or its person's account.
        clock.advance(FilePasses.LIFETIME);
        assertThat(sam.get(file.id(), "").statusCode()).isEqualTo(401);
        String pass = passes.give(devices.admitted(sam.device.id).orElseThrow());
        assertThat(ask(pass, "GET", file.id() + "", new byte[0]).statusCode()).isEqualTo(200);
        devices.suspend("sam-example@example.com");
        assertThat(ask(pass, "GET", file.id() + "", new byte[0]).statusCode()).isEqualTo(401);
        String janes = passes.give(devices.admitted(jane.device.id).orElseThrow());
        assertThat(ask(janes, "GET", file.id() + "", new byte[0]).statusCode()).isEqualTo(200);
        devices.remove(jane.device.id);
        assertThat(ask(janes, "GET", file.id() + "", new byte[0]).statusCode()).isEqualTo(401);
        macs.save(new MacEntity(jane.device.id, new TestDevice().keys.getPublic().getEncoded(), "Replacement Mac", Account.Device.Kind.MAC, jane.id, clock.millis()));
        assertThat(ask(janes, "GET", file.id() + "", new byte[0]).statusCode()).isEqualTo(401);
    }

    @Test
    void rejoiningWithTheSameKeyRequiresANewFilePass()
            throws Exception
    {
        Person jane = new Person("jane-example", 1002, false);
        UUID file = UUID.randomUUID();
        assertThat(devices.remove(jane.device.id)).isTrue();
        macs.save(new MacEntity(jane.device.id, jane.device.keys.getPublic().getEncoded(), "Studio Mac", Account.Device.Kind.MAC, jane.id, clock.millis()));
        assertThat(jane.put(file, PNG.length, 0, PNG).statusCode()).isEqualTo(401);
        assertThat(onDisk()).isEmpty();

        String fresh = passes.give(devices.admitted(jane.device.id).orElseThrow());
        assertThat(ask(fresh, "PUT", file + "?size=" + PNG.length, PNG).statusCode()).isEqualTo(200);
        assertThat(jane.get(file, "").statusCode()).isEqualTo(401);
    }

    @Test
    void aDeviceRemovedWhileSendingAFileLeavesNothingOnDisk()
            throws Exception
    {
        Person jane = new Person("jane-example", 1002, false);
        ByteArrayInputStream delayed = new ByteArrayInputStream(PNG)
        {
            @Override
            public byte[] readNBytes(int length)
                    throws IOException
            {
                devices.remove(jane.device.id);
                return super.readNBytes(length);
            }
        };
        assertThat(uploads.take("Bearer " + jane.pass, UUID.randomUUID(), PNG.length, 0, new MockHttpServletRequest(), delayed).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(onDisk()).isEmpty();
    }

    @Test
    void nobodyHoldsUpTheOthersBySendingSlowly()
            throws Exception
    {
        Person jane = new Person("jane-example", 1002, false);
        Person sam = new Person("sam-example", 1003, false);
        UUID talk = talk(jane, sam);
        File file = jane.sends("notes.zip", random(1_000));
        jane.says(talk, "", file);
        // More than the web server has threads, from strangers and from one person here, and each stops after a byte.
        List<Socket> slow = new ArrayList<>();
        try {
            for (int index = 0; index < 300; index++) {
                Socket socket = new Socket("localhost", port);
                slow.add(socket);
                OutputStream out = socket.getOutputStream();
                out.write(("PUT /v1/files/" + UUID.randomUUID() + "?size=9 HTTP/1.1\r\nHost: localhost\r\nAuthorization: Bearer " + (index < 250 ? "none" : jane.pass) +
                        "\r\nContent-Length: 9\r\n\r\n1").getBytes(UTF_8));
                out.flush();
            }
            // The answer says that the connection is over, or a proxy would send the next one's request there.
            assertThat(new String(slow.getFirst().getInputStream().readAllBytes(), UTF_8)).startsWith("HTTP/1.1 401").containsIgnoringCase("connection: close");
            TestServerSocket.await(() -> status(() -> jane.get(file.id(), "")) == 429);
            assertThat(sam.get(file.id(), "").statusCode()).isEqualTo(200);
        }
        finally {
            for (Socket socket : slow) {
                socket.close();
            }
        }
        TestServerSocket.await(() -> status(() -> jane.get(file.id(), "")) == 200);
    }

    @Test
    void nobodyHoldsUpTheOthersByReadingNothing()
            throws Exception
    {
        Person jane = new Person("jane-example", 1002, false);
        Person sam = new Person("sam-example", 1003, false);
        UUID talk = talk(jane, sam);
        File file = jane.sends("notes.zip", random(1_900_000));
        jane.says(talk, "", file);
        List<Socket> slow = new ArrayList<>();
        try {
            for (int index = 0; index < 20; index++) {
                Socket socket = new Socket();
                socket.setReceiveBufferSize(4096);
                socket.connect(new InetSocketAddress("localhost", port));
                slow.add(socket);
                OutputStream out = socket.getOutputStream();
                out.write(("GET /v1/files/" + file.id() + " HTTP/1.1\r\nHost: localhost\r\nAuthorization: Bearer " + jane.pass + "\r\n\r\n").getBytes(UTF_8));
                out.flush();
                // What's behind the status stays unread, so it's still on its way, and one person has only so many of those.
                assertThat(new String(socket.getInputStream().readNBytes(12), UTF_8)).isEqualTo("HTTP/1.1 " + (index < 12 ? 200 : 429));
            }
            assertThat(sam.get(file.id(), "").statusCode()).isEqualTo(200);
            assertThat(jane.get(file.id(), "").headers().firstValue("Retry-After")).contains("1");
        }
        finally {
            for (Socket socket : slow) {
                socket.close();
            }
        }
        TestServerSocket.await(() -> status(() -> jane.get(file.id(), "")) == 200);

        // More than anyone gets in a day is another no, and asking again soon doesn't change it.
        assertThat(IntStream.range(0, 1_000).allMatch(times -> limits.mayGetPiece(jane.id, Integer.MAX_VALUE))).isFalse();
        HttpResponse<byte[]> enough = jane.get(file.id(), "");
        assertThat(enough.statusCode()).isEqualTo(429);
        assertThat(enough.headers().firstValue("Retry-After")).isEmpty();
    }

    @Test
    void whoeverHasNothingOnItsWayStillGetsOne()
    {
        List<String> busy = Stream.generate(() -> UUID.randomUUID().toString()).limit(5).toList();
        busy.forEach(id -> IntStream.range(0, 12).forEach(piece -> assertThat(limits.mayStartPiece(id)).isTrue()));
        String jane = UUID.randomUUID().toString();
        assertThat(limits.mayStartPiece(busy.getFirst())).isFalse();
        assertThat(limits.mayStartPiece(jane)).isTrue();
        assertThat(limits.mayStartPiece(jane)).isFalse();
        limits.pieceDone(jane, Duration.ZERO);
        busy.forEach(id -> IntStream.range(0, 12).forEach(piece -> limits.pieceDone(id, Duration.ZERO)));
    }

    @Test
    void whoeverKeepsTheServerBusyWithFilesWaitsAndStillWrites()
            throws Exception
    {
        clock.advance(Duration.ofMillis(60_000 - clock.millis() % 60_000));
        Person jane = new Person("jane-example", 1002, false);
        Person sam = new Person("sam-example", 1003, false);
        UUID talk = talk(jane, sam);
        File file = jane.sends("notes.zip", random(900));
        jane.says(talk, "", file);
        ListFiles list = new ListFiles(Which.OTHERS, Optional.of(talk), 0);
        // What asks for something that isn't there takes as long as anything else.
        assertThat(jane.get(UUID.randomUUID(), "").statusCode()).isEqualTo(404);
        limits.workedInChat(Limits.share(jane.id, list), Limits.CHAT_WORK_A_MINUTE.minusNanos(1));
        HttpResponse<byte[]> busy = jane.get(file.id(), "");
        assertThat(busy.statusCode()).isEqualTo(429);
        assertThat(busy.headers().firstValue("Retry-After")).contains("1");
        assertThat(limits.mayChat(jane.id, list, 100)).isFalse();
        assertThat(limits.mayChat(jane.id, send(talk, "Hello"), 100)).isTrue();
        assertThat(sam.get(file.id(), "").statusCode()).isEqualTo(200);
        clock.advance(Duration.ofMinutes(1));
        assertThat(jane.get(file.id(), "").statusCode()).isEqualTo(200);
        // Nor does what their apps hear about files, which is up to others, take from what they may write.
        limits.toldInChat(Limits.share(jane.id, list), Limits.CHAT_TOLD_A_DAY);
        assertThat(limits.mayChat(jane.id, list, 100)).isFalse();
        assertThat(limits.mayChat(jane.id, send(talk, "Hello"), 100)).isTrue();
    }

    @Test
    void aFileHasAMostAndAPersonHasRoom()
            throws Exception
    {
        Person jane = new Person("jane-example", 1002, false);
        Person sam = new Person("sam-example", 1003, false);
        UUID talk = talk(jane, sam);
        for (String wrong : List.of("?size=0", "?size=-1", "?size=" + (ChatFrame.MAX_FILE + 1), "?size=9&at=-1", "", "?size=x")) {
            assertThat(ask(jane.pass, "PUT", UUID.randomUUID() + wrong, new byte[0]).statusCode()).isEqualTo(400);
        }
        assertThat(ask(jane.pass, "PUT", "..%2Fserver.db?size=9", new byte[0]).statusCode()).isEqualTo(400);
        assertThat(jane.put(UUID.randomUUID(), PIECE + 1, 0, new byte[PIECE + 1]).statusCode()).isEqualTo(400);
        assertThat(ask(jane.pass, "PUT", UUID.randomUUID() + "/small", PNG).statusCode()).isEqualTo(404);
        assertThat(onDisk()).isEmpty();

        // What a file will take counts from its start, so ten at once don't fit where one does.
        File first = jane.sends("heap.zip", random(1_200_000));
        assertThat(jane.put(UUID.randomUUID(), 900_000, 0, new byte[0]).statusCode()).isEqualTo(413);
        assertThat(sam.put(UUID.randomUUID(), 900_000, 0, new byte[0]).statusCode()).isEqualTo(200);
        jane.says(talk, "The heap", first);
        assertThat(jane.room()).isEqualTo(new Room(1_200_000, 2_000_000));
        // A second size for the same file isn't more of it.
        assertThat(jane.put(first.id(), 700, 0, new byte[0]).statusCode()).isEqualTo(404);

        // However small they are, there are only so many of a person. Started now, as the server's own tidying takes old ones at any moment.
        jdbc.batchUpdate("INSERT INTO chat_file (id, account_id, size, small_size, started_at, place) VALUES (?, ?, 1, 0, ?, 0)",
                IntStream.range(2, ChatFiles.MOST_OF_PERSON).mapToObj(index -> new Object[] {UUID.randomUUID().toString(), sam.id, clock.millis()}).toList());
        assertThat(sam.put(UUID.randomUUID(), 1, 0, new byte[0]).statusCode()).isEqualTo(200);
        assertThat(sam.put(UUID.randomUUID(), 1, 0, new byte[0]).statusCode()).isEqualTo(413);

        // One no message named goes after a day, and its room is free again.
        jane.sends("later.zip", random(700_000));
        chats.tidy();
        assertThat(jane.room().used()).isEqualTo(1_900_000);
        clock.advance(Duration.ofHours(25));
        chats.tidy();
        assertThat(jane.room().used()).isEqualTo(1_200_000);
        assertThat(onDisk()).containsExactly(first.id().toString());
    }

    @Test
    void onlyWhatStartsLikeAPictureIsOne()
            throws Exception
    {
        Person jane = new Person("jane-example", 1002, false);
        Person sam = new Person("sam-example", 1003, false);
        UUID talk = talk(jane, sam);
        File picture = jane.sends("chart.png", PNG);
        File page = jane.sends("page.png", "<svg onload=alert(1)>".getBytes(UTF_8));
        List<File> files = heard(jane.says(talk, "", picture, page), sam).getFirst().files();
        assertThat(files).extracting(File::picture).containsExactly(picture.picture(), Optional.empty());
        assertThat(sam.get(picture.id(), "/small").body()).isEqualTo(PNG);
        assertThat(sam.get(page.id(), "/small").statusCode()).isEqualTo(404);
        assertThat(sam.get(page.id(), "").statusCode()).isEqualTo(200);
        assertThat(jane.room().used()).isEqualTo(4L * PNG.length - PNG.length + "<svg onload=alert(1)>".length());
        // Once it's in a message its small picture stays as they saw it.
        assertThat(ask(jane.pass, "PUT", picture.id() + "/small", new byte[] {1}).statusCode()).isEqualTo(200);
        assertThat(sam.get(picture.id(), "/small").body()).isEqualTo(PNG);
        // Nor is one a picture that opens as something else once it's saved.
        for (Map.Entry<String, Boolean> name : ImmutableMap.of("Photo.JPG", true, "holiday", true, "holiday.png.dmg", false).entrySet()) {
            File sent = jane.sends("a.png", PNG);
            Chats.Handled handled = jane.says(talk, "", new File(sent.id(), name.getKey(), sent.size(), sent.picture(), Optional.empty()));
            assertThat(heard(handled, sam).getFirst().files().getFirst().picture().isPresent()).as(name.getKey()).isEqualTo(name.getValue());
        }
    }

    @Test
    void aFileGoesWithItsMessageOrByItselfAndOffTheDisk()
            throws Exception
    {
        Person jane = new Person("jane-example", 1002, false);
        Person sam = new Person("sam-example", 1003, false);
        UUID group = UUID.randomUUID();
        UUID topic = UUID.randomUUID();
        UUID talk = talk(jane, sam);
        chats.handle(jane.id, new ChatFrame.NewGroup(group, "example/harbor", ImmutableList.of(sam.github.id())));
        chats.handle(jane.id, new ChatFrame.NewTopic(topic, group, "Release 1.8"));

        // Two pictures and a file: one goes, then the next, then all that's left, with a message that has no words.
        List<File> three = ImmutableList.of(jane.sends("a.png", PNG), jane.sends("b.png", PNG), jane.sends("c.zip", random(500)));
        Message sent = heard(jane.says(talk, "", three.toArray(File[]::new)), sam).getFirst();
        assertThat(onDisk()).hasSize(5);
        chats.handle(sam.id, new ChatFrame.DropFile(three.get(0).id()));
        assertThat(onDisk()).hasSize(5);
        Message left = heard(chats.handle(jane.id, new ChatFrame.DropFile(three.get(0).id())), sam).getFirst();
        assertThat(left.files()).containsExactly(three.get(1), three.get(2));
        assertThat(left.change()).isGreaterThan(sent.change());
        assertThat(onDisk()).hasSize(3);
        assertThat(sam.get(three.get(0).id(), "").statusCode()).isEqualTo(404);
        chats.handle(jane.id, new ChatFrame.DropFile(three.get(1).id()));
        Chats.Handled last = chats.handle(jane.id, new ChatFrame.DropFile(three.get(2).id()));
        assertThat(heard(last, sam)).extracting(Message::deleted).containsExactly(true);
        assertThat(last.tells().stream().filter(tell -> tell.accountId().equals(sam.id)).map(Chats.Tell::frame)
                .filter(ChatFrame.Conversation.class::isInstance).map(ChatFrame.Conversation.class::cast)).extracting(ChatFrame.Conversation::unread).containsExactly(1);
        assertThat(onDisk()).isEmpty();
        assertThat(jane.room().used()).isZero();

        // A message with words stays; an admin of a group takes back others' messages with all in them; and one that waits goes too.
        ChatFrame.Send worded = send(topic, "The heap", sam.sends("heap.zip", random(500)));
        chats.handle(sam.id, worded);
        assertThat(heard(chats.handle(sam.id, new ChatFrame.DropFile(worded.files().getFirst().id())), jane)).extracting(Message::deleted, Message::text)
                .containsExactly(tuple(false, "The heap"));
        ChatFrame.Send rude = send(topic, "", sam.sends("rude.png", PNG));
        chats.handle(sam.id, rude);
        assertThat(heard(chats.handle(jane.id, new ChatFrame.Delete(rude.id())), sam).getFirst().files()).isEmpty();
        chats.handle(sam.id, new ChatFrame.DropFile(sam.sends("unsent.zip", random(500)).id()));
        assertThat(onDisk()).isEmpty();
        assertThat(sam.room().used()).isZero();

        // Someone out of a group gets none of its files; theirs stay there, and are still theirs to take back.
        File hers = jane.sends("hers.zip", random(500));
        File his = sam.sends("his.zip", random(500));
        jane.says(topic, "", hers);
        sam.says(topic, "", his);
        chats.handle(sam.id, new ChatFrame.RemovePerson(group, sam.github.id()));
        assertThat(sam.get(hers.id(), "").statusCode()).isEqualTo(404);
        assertThat(sam.get(his.id(), "").statusCode()).isEqualTo(200);
        assertThat(sam.lists(Which.MINE, Optional.empty())).extracting(Sent::file).containsExactly(his);
        assertThat(heard(chats.handle(sam.id, new ChatFrame.DropFile(his.id())), jane)).extracting(Message::deleted).containsExactly(true);

        // What someone sent goes with their account, and a group's with the last person in it.
        ChatFrame.Send earlier = send(topic, "For the group", sam.sends("notes.txt", random(500)));
        chats.handle(jane.id, new ChatFrame.AddPeople(group, ImmutableList.of(sam.github.id())));
        chats.handle(sam.id, earlier);
        sam.says(talk, "", sam.sends("last.zip", random(500)));
        assertThat(heard(devices.removePerson("sam-example@example.com").orElseThrow(), jane)).filteredOn(message -> message.id().equals(earlier.id()))
                .singleElement().satisfies(message -> {
                    assertThat(message.deleted()).isTrue();
                    assertThat(message.files()).isEmpty();
                });
        assertThat(onDisk()).containsExactly(hers.id().toString());
        chats.handle(jane.id, new ChatFrame.RemovePerson(group, jane.github.id()));
        assertThat(onDisk()).isEmpty();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM chat_file", Integer.class)).isZero();
    }

    @Test
    void whatWasSaidGoesAfterItsDaysWithItsFilesButNotWhatIsPinnedOrInAMemoOrInAThreadThatGoesOn()
            throws Exception
    {
        long day = 24 * 3_600_000L;
        Person jane = new Person("jane-example", 1002, false);
        Person sam = new Person("sam-example", 1003, false);
        assertThat(chats.state(jane.id).orElseThrow().chatDays()).hasValue(90);
        UUID talk = talk(jane, sam);
        jane.says(talk, "Pinned", jane.sends("pinned.png", PNG));
        Message pinned = said(jane, talk).getLast();
        chats.handle(sam.id, new ChatFrame.Pin(pinned.id(), true));
        jane.says(talk, "Old", jane.sends("old.png", PNG));
        chats.handle(sam.id, new ChatFrame.React(said(jane, talk).getLast().id(), "👍", true));

        UUID group = UUID.randomUUID();
        UUID topic = UUID.randomUUID();
        chats.handle(jane.id, new ChatFrame.NewGroup(group, "example/harbor", ImmutableList.of(sam.github.id())));
        chats.handle(jane.id, new ChatFrame.NewTopic(topic, group, "Release 1.8"));
        ChatFrame.Send quiet = send(topic, "A quiet thread, @sam-example");
        ChatFrame.Send lively = send(topic, "A thread that goes on");
        chats.handle(jane.id, quiet);
        chats.handle(jane.id, lively);
        chats.handle(sam.id, under(topic, "Its answer", quiet.id()));
        chats.handle(sam.id, under(topic, "An early answer", lively.id()));

        chats.meet(jane.id);
        UUID memo = chats.state(jane.id).orElseThrow().memo().orElseThrow().conversation();
        File kept = new File(jane.sends("kept.zip", random(9)).id(), "sealed", 9, Optional.empty(), Optional.empty());
        chats.handle(jane.id, new ChatFrame.Send(UUID.randomUUID(), Optional.of(memo), Optional.empty(), "", Optional.empty(), Optional.empty(), ImmutableList.of(kept),
                Optional.of("c2VhbGVk")));

        jane.says(talk, "Not that old", jane.sends("later.png", PNG));
        chats.handle(jane.id, under(topic, "And another", lively.id()));
        jdbc.update("UPDATE chat_message SET sent_at = sent_at + ? WHERE text IN ('Not that old', 'And another')", 60 * day);

        // Nothing goes a day early.
        clock.ahead.set(89 * day);
        tidies();
        assertThat(texts(jane, talk)).contains("Pinned", "Old", "Not that old");
        clock.ahead.set(91 * day);
        tidies();
        assertThat(texts(jane, talk)).containsExactly("Pinned", "Not that old");
        assertThat(texts(jane, topic)).containsExactly("A thread that goes on");
        assertThat(only(jane, new ChatFrame.Older(topic, Optional.of(lively.id()), 100))).extracting(Message::text).containsExactly("An early answer", "And another");
        assertThat(only(jane, new ChatFrame.Older(topic, Optional.of(quiet.id()), 100))).isEmpty();
        assertThat(only(jane, new ChatFrame.Older(memo, Optional.empty(), 100))).hasSize(1);
        assertThat(onDisk()).hasSize(5).contains(kept.id().toString());
        assertThat(aside()).isEmpty();
        assertThat(count("chat_reaction")).isZero();
        assertThat(count("chat_reach")).isEqualTo(count("chat_reach WHERE message_id IN (SELECT id FROM chat_message)")).isPositive();

        // The thread goes with its last answer, and what was pinned once it isn't any more.
        chats.handle(sam.id, new ChatFrame.Pin(pinned.id(), false));
        clock.ahead.set(151 * day);
        tidies();
        assertThat(texts(jane, topic)).isEmpty();
        assertThat(texts(jane, talk)).doesNotContain("Pinned", "Not that old");
        assertThat(onDisk()).containsExactly(kept.id().toString());
        assertThat(only(jane, new ChatFrame.Older(memo, Optional.empty(), 100))).hasSize(1);
    }

    @Test
    void aLotThatIsOldGoesInRoundsAndAThreadFromItsAnswers()
            throws Exception
    {
        Person jane = new Person("jane-example", 1002, false);
        Person sam = new Person("sam-example", 1003, false);
        UUID group = UUID.randomUUID();
        UUID topic = UUID.randomUUID();
        chats.handle(jane.id, new ChatFrame.NewGroup(group, "example/harbor", ImmutableList.of(sam.github.id())));
        chats.handle(jane.id, new ChatFrame.NewTopic(topic, group, "Release 1.8"));
        ChatFrame.Send first = send(topic, "A long thread");
        chats.handle(jane.id, first);
        for (int index = 0; index < 700; index++) {
            chats.handle(jane.id, under(topic, "Answer " + index, first.id()));
            chats.handle(jane.id, send(topic, "Word " + index));
        }
        clock.ahead.set(91 * 24 * 3_600_000L);
        List<Integer> left = new ArrayList<>();
        do {
            chats.tidy();
            assertThat(count("chat_message WHERE thread IS NOT NULL AND thread NOT IN (SELECT id FROM chat_message)")).isZero();
            left.add(count("chat_message"));
        }
        while (left.getLast() > 0 && left.size() < 6);
        // The server does a round of its own meanwhile.
        assertThat(left.getFirst()).isGreaterThanOrEqualTo(400);
        assertThat(left.getLast()).isZero();
    }

    private List<Message> said(Person by, UUID conversation)
    {
        return only(by, new ChatFrame.Older(conversation, Optional.empty(), 100_000));
    }

    /** What people wrote there, as this person sees it, without the lines that say who joined or pinned what. */
    private List<String> texts(Person by, UUID conversation)
    {
        return said(by, conversation).stream().filter(message -> message.event().isEmpty()).map(Message::text).collect(toImmutableList());
    }

    private List<Message> only(Person by, ChatFrame asked)
    {
        return ((ChatFrame.Messages) chats.handle(by.id, asked).answers().getFirst()).messages();
    }

    /** All the server's rounds: a thread's first message goes once its answers have. */
    private void tidies()
    {
        for (int round = 0; round < 3; round++) {
            chats.tidy();
        }
    }

    private int count(String of)
    {
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + of, Integer.class);
    }

    private static ChatFrame.Send under(UUID topic, String text, UUID first)
    {
        return new ChatFrame.Send(UUID.randomUUID(), Optional.of(topic), Optional.empty(), text, Optional.empty(), Optional.of(first), ImmutableList.of(), Optional.empty());
    }

    @Test
    void whatTheDatabaseKnowsNothingOfWaitsBeforeItGoes()
            throws Exception
    {
        Person jane = new Person("jane-example", 1002, false);
        // A picture, and its small one.
        jane.sends("kept.png", PNG);
        List<String> kept = onDisk();
        jdbc.update("UPDATE chat_file SET started_at = started_at + ?", 30 * 24 * 3_600_000L);
        // What a stop left on the disk, and what isn't the server's at all.
        String left = UUID.randomUUID().toString();
        String theirs = "Copy of " + left;
        for (String name : ImmutableList.of(left, left + ".small", theirs)) {
            Files.write(DATA.resolve("files").resolve(name), PNG);
        }
        files.sweep();
        assertThat(onDisk()).hasSize(3).contains(theirs).containsAll(kept);
        assertThat(aside()).containsExactlyInAnyOrder(left, left + ".small");
        assertThat(jane.put(UUID.fromString(left), PNG.length, 0, PNG).statusCode()).isEqualTo(404);

        // Started with an older copy of the database, it loses nothing: with the right one all of it is back.
        jdbc.update("UPDATE chat_file SET id = '-' || id");
        files.sweep();
        assertThat(onDisk()).containsExactly(theirs);
        jdbc.update("UPDATE chat_file SET id = SUBSTR(id, 2)");
        clock.ahead.set(6 * 24 * 3_600_000L);
        chats.tidy();
        files.sweep();
        assertThat(onDisk()).hasSize(3).contains(theirs).containsAll(kept);
        assertThat(aside()).containsExactlyInAnyOrder(left, left + ".small");

        clock.ahead.set(8 * 24 * 3_600_000L);
        chats.tidy();
        assertThat(aside()).isEmpty();
        assertThat(onDisk()).hasSize(3).contains(theirs).containsAll(kept);
        Files.delete(DATA.resolve("files").resolve(theirs));
    }

    @Test
    void aRequestHoldsOnlyWordsAndAPushSaysWhatCame()
            throws Exception
    {
        Person jane = new Person("jane-example", 1002, false);
        Person sam = new Person("sam-example", 1003, false);
        chats.handle(sam.id, new ChatFrame.Settings(new ChatFrame.Privacy(ChatFrame.Privacy.Who.ANYONE, ChatFrame.Privacy.Who.ANYONE, true, true, true),
                new ChatFrame.Notifications(true, true, true, true)));
        ChatFrame.Send first = new ChatFrame.Send(UUID.randomUUID(), Optional.empty(), Optional.of(sam.github.id()), "Look", Optional.empty(), Optional.empty(),
                ImmutableList.of(jane.sends("a.png", PNG)), Optional.empty());
        Chats.Handled handled = chats.handle(jane.id, first);
        // Its sender sees it sent, as anything else someone doesn't take.
        assertThat(heard(handled, jane)).hasSize(1);
        assertThat(heard(handled, sam)).isEmpty();
        assertThat(sam.get(first.files().getFirst().id(), "").statusCode()).isEqualTo(404);
        assertThat(jane.get(first.files().getFirst().id(), "").statusCode()).isEqualTo(200);

        UUID talk = talk(jane, sam);
        assertThat(sam.lists(Which.PICTURES, Optional.of(talk))).isEmpty();
        assertThat(jane.lists(Which.PICTURES, Optional.of(talk))).hasSize(1);
        assertThat(Stream.of(
                jane.says(talk, "Both", jane.sends("a.png", PNG)),
                jane.says(talk, "", jane.sends("a.png", PNG)),
                jane.says(talk, "", jane.sends("ci-retry.log", PNG)),
                jane.says(talk, "", jane.sends("a.png", PNG), jane.sends("b.png", PNG), jane.sends("ci-retry.log", PNG)),
                jane.says(talk, "", jane.sends("a.zip", PNG), jane.sends("b.zip", PNG))).map(said -> said.alerts().getFirst().text().orElseThrow()))
                .containsExactly("Both", "Picture", "ci-retry.log", "2 pictures and a file", "2 files");
    }

    @Test
    void aChatListsItsPicturesAndFilesAndAPersonWhatTheySent()
            throws Exception
    {
        Person jane = new Person("jane-example", 1002, false);
        Person sam = new Person("sam-example", 1003, false);
        Person kim = new Person("kim-example", 1004, false);
        UUID talk = talk(jane, sam);
        UUID group = UUID.randomUUID();
        UUID topic = UUID.randomUUID();
        befriend(jane, kim);
        chats.handle(jane.id, new ChatFrame.NewGroup(group, "example/harbor", ImmutableList.of(sam.github.id(), kim.github.id())));
        chats.handle(jane.id, new ChatFrame.NewTopic(topic, group, "Release 1.8"));
        UUID general = chats.toCatchUp(jane.id).orElseThrow().stream().filter(id -> !List.of(talk, group, topic).contains(id)).findFirst().orElseThrow();

        ChatFrame.Send start = send(general, "", jane.sends("a.png", PNG), jane.sends("notes.zip", random(900)), jane.sends("b.png", PNG));
        chats.handle(jane.id, start);
        clock.advance(Duration.ofSeconds(1));
        File reply = sam.sends("c.png", PNG);
        chats.handle(sam.id, new ChatFrame.Send(UUID.randomUUID(), Optional.of(general), Optional.empty(), "", Optional.empty(), Optional.of(start.id()),
                ImmutableList.of(reply), Optional.empty()));
        clock.advance(Duration.ofSeconds(1));
        File other = kim.sends("d.png", PNG);
        kim.says(topic, "", other);
        jane.says(talk, "", jane.sends("heap.zip", random(5_000)));
        File log = sam.sends("ci.log", random(700));
        sam.says(topic, "", new File(log.id(), log.name(), log.size(), Optional.empty(), Optional.of(new File.Words("Step 1 of 9", 9))));

        // In all of a group's topics, or one; the newest first, and those of one message from its last.
        assertThat(sam.lists(Which.PICTURES, Optional.of(group))).extracting(sent -> sent.file().name()).containsExactly("d.png", "c.png", "b.png", "a.png");
        assertThat(sam.lists(Which.PICTURES, Optional.of(general))).extracting(Sent::thread, Sent::under)
                .containsExactly(tuple(Optional.of(start.id()), Optional.of(1L)), tuple(Optional.empty(), Optional.empty()), tuple(Optional.empty(), Optional.empty()));
        // That a file is words is there, and not the words.
        assertThat(sam.lists(Which.OTHERS, Optional.of(group))).extracting(sent -> sent.file().name(), sent -> sent.file().words())
                .containsExactly(tuple("ci.log", Optional.of(new File.Words("…", 9))), tuple("notes.zip", Optional.empty()));
        assertThat(kim.lists(Which.OTHERS, Optional.of(talk))).isEmpty();
        chats.handle(sam.id, new ChatFrame.Block(kim.github.id()));
        assertThat(sam.lists(Which.PICTURES, Optional.of(group))).extracting(sent -> sent.file().name()).containsExactly("c.png", "b.png", "a.png");

        // The largest first, each with whom it went to.
        assertThat(jane.lists(Which.MINE, Optional.empty())).extracting(sent -> sent.file().name() + " " + sent.to().orElseThrow())
                .startsWith("heap.zip sam-example", "notes.zip example/harbor").hasSize(4);

        // The name of a group is its people's alone.
        chats.handle(kim.id, new ChatFrame.RemovePerson(group, kim.github.id()));
        chats.handle(jane.id, new ChatFrame.Rename(group, "example/secret"));
        assertThat(kim.lists(Which.MINE, Optional.empty())).extracting(Sent::to).containsExactly(Optional.empty());

        // A hundred a page, however many there are.
        jdbc.batchUpdate("INSERT INTO chat_file (id, account_id, size, small_size, started_at, message_id, conversation_id, place, name, width, height) " +
                "VALUES (?, ?, 9, 9, 0, ?, ?, ?, 'more.png', 640, 480)", IntStream.range(0, 250)
                .mapToObj(index -> new Object[] {UUID.randomUUID().toString(), jane.id, start.id().toString(), general.toString(), 10 + index}).toList());
        ListedFiles last = (ListedFiles) chats.handle(sam.id, new ListFiles(Which.PICTURES, Optional.of(general), 2)).answers().getFirst();
        assertThat(last.count()).isEqualTo(253);
        assertThat(last.files()).hasSize(53).last().satisfies(oldest -> assertThat(oldest.file().name()).isEqualTo("a.png"));

        // Sent files read the destinations for the page together.
        assertThat(statements(() -> assertThat(jane.lists(Which.MINE, Optional.empty())).hasSize(100).extracting(Sent::to)
                .containsOnly(Optional.of("sam-example"), Optional.of("example/secret")))).isLessThan(15);
    }

    /** A background tick can also ask the database, so take the least of a few calls. */
    private long statements(Runnable read)
    {
        Statistics statistics = entities.unwrap(SessionFactory.class).getStatistics();
        statistics.setStatisticsEnabled(true);
        try {
            return IntStream.range(0, 3).mapToLong(_ -> {
                statistics.clear();
                read.run();
                return statistics.getPrepareStatementCount();
            }).min().orElseThrow();
        }
        finally {
            statistics.setStatisticsEnabled(false);
        }
    }

    @Test
    void aReportKeepsASmallPictureForTheAdminsAlone()
            throws Exception
    {
        Person admin = new Person("admin-example", 1001, true);
        Person jane = new Person("jane-example", 1002, false);
        Person sam = new Person("sam-example", 1003, false);
        UUID talk = talk(jane, sam);
        sam.says(talk, "", sam.sends("invoice.exe", random(800)));
        ChatFrame.Send rude = send(talk, "", sam.sends("rude.png", PNG), sam.sends("rude.zip", random(700)));
        chats.handle(sam.id, rude);
        chats.handle(jane.id, new ChatFrame.Report(Optional.of(rude.id()), Optional.empty(), ChatFrame.Report.Reason.SEXUAL, Optional.empty(), false));

        // Outside the message, too, the reporter doesn't see what they reported. The other files and the sender's own list stay.
        ListedFiles pictures = (ListedFiles) chats.handle(jane.id, new ListFiles(Which.PICTURES, Optional.of(talk), 0)).answers().getFirst();
        assertThat(pictures.files()).isEmpty();
        assertThat(pictures.count()).isZero();
        assertThat(jane.lists(Which.OTHERS, Optional.of(talk))).extracting(sent -> sent.file().name()).containsExactly("invoice.exe");
        assertThat(sam.lists(Which.PICTURES, Optional.of(talk))).extracting(Sent::file).containsExactly(rude.files().getFirst());

        List<Said> said = chats.state(admin.id).orElseThrow().reports().orElseThrow().waiting().getFirst().said();
        assertThat(said).extracting(each -> each.files().stream().map(File::name).toList()).endsWith(List.of("invoice.exe"), List.of("rude.png", "rude.zip"));
        UUID copy = said.getLast().files().getFirst().id();
        assertThat(copy).isNotEqualTo(rude.files().getFirst().id());
        assertThat(sam.put(copy, PNG.length, 0, PNG).statusCode()).isEqualTo(404);
        // The picture outlives its message until the report is decided; the files themselves are never an admin's to get.
        chats.handle(sam.id, new ChatFrame.Delete(rude.id()));
        assertThat(admin.get(copy, "/small").body()).isEqualTo(PNG);
        assertThat(admin.get(copy, "").statusCode()).isEqualTo(404);
        assertThat(admin.get(said.getLast().files().getLast().id(), "/small").statusCode()).isEqualTo(404);
        for (Person other : List.of(jane, sam)) {
            assertThat(other.get(copy, "/small").statusCode()).isEqualTo(404);
        }
        chats.handle(admin.id, new ChatFrame.Judge(chats.state(admin.id).orElseThrow().reports().orElseThrow().waiting().getFirst().id(), ChatFrame.Judge.Verdict.DISMISS));
        assertThat(admin.get(copy, "/small").statusCode()).isEqualTo(404);
        assertThat(onDisk()).hasSize(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM chat_report_file", Integer.class)).isZero();
    }

    @Test
    void whatAReportKeepsGoesWithTheLastWhoIsBehindItAndIsOnlySoMuch()
            throws Exception
    {
        Person admin = new Person("admin-example", 1001, true);
        Person jane = new Person("jane-example", 1002, false);
        Person kim = new Person("kim-example", 1004, false);
        Person sam = new Person("sam-example", 1003, false);
        ChatFrame.Send rude = send(talk(jane, sam), "", sam.sends("rude.png", PNG));
        ChatFrame.Send ruder = send(talk(kim, sam), "", sam.sends("ruder.png", PNG));
        chats.handle(sam.id, rude);
        chats.handle(sam.id, ruder);
        chats.handle(jane.id, new ChatFrame.Report(Optional.of(rude.id()), Optional.empty(), ChatFrame.Report.Reason.SEXUAL, Optional.empty(), false));
        assertThat(onDisk()).hasSize(5);
        devices.removePerson("jane-example@example.com");
        assertThat(onDisk()).hasSize(2);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM chat_report_file", Integer.class)).isZero();

        // One person's reports have a share of the room, which goes to the reported message's own pictures first.
        Person dana = new Person("dana-example", 1005, false);
        UUID talk = talk(dana, sam);
        sam.says(talk, "", sam.sends("before.png", PNG));
        ChatFrame.Send first = send(talk, "", sam.sends("first.png", PNG));
        ChatFrame.Send second = send(talk, "", sam.sends("second.png", PNG));
        chats.handle(sam.id, first);
        chats.handle(sam.id, second);
        chats.handle(dana.id, new ChatFrame.Report(Optional.of(first.id()), Optional.empty(), ChatFrame.Report.Reason.SEXUAL, Optional.empty(), false));
        String waiting = jdbc.queryForObject("SELECT DISTINCT report_id FROM chat_report_file", String.class);
        copied(waiting, ChatFiles.MOST_COPIED_FOR_ONE - 3);
        chats.handle(dana.id, new ChatFrame.Report(Optional.of(second.id()), Optional.empty(), ChatFrame.Report.Reason.SEXUAL, Optional.empty(), false));
        assertThat(jdbc.queryForList("SELECT name FROM chat_report_file WHERE report_id <> ? AND width IS NOT NULL", String.class, waiting)).containsExactly("second.png");
        devices.removePerson("dana-example@example.com");
        jdbc.update("DELETE FROM chat_report_file");

        // Once the waiting ones keep as many pictures as they may, one more keeps their names.
        copied("other", ChatFiles.MOST_COPIED);
        chats.handle(kim.id, new ChatFrame.Report(Optional.of(ruder.id()), Optional.empty(), ChatFrame.Report.Reason.SEXUAL, Optional.empty(), false));
        assertThat(chats.state(admin.id).orElseThrow().reports().orElseThrow().waiting().getFirst().said().getLast().files())
                .extracting(File::name, File::picture).containsExactly(tuple("ruder.png", Optional.empty()));
        assertThat(onDisk()).hasSize(2);
    }

    @Test
    void theFilesOfAMessageShareTheirFirstWordsAndPinsHaveNone()
            throws Exception
    {
        Person jane = new Person("jane-example", 1002, false);
        Person sam = new Person("sam-example", 1003, false);
        List<File> logs = new ArrayList<>();
        for (int index = 0; index < 6; index++) {
            File sent = jane.sends(index + ".log", random(9));
            logs.add(new File(sent.id(), sent.name(), sent.size(), Optional.empty(), Optional.of(new File.Words("x".repeat(ChatFrame.MAX_START), 9))));
        }
        ChatFrame.Send send = send(talk(jane, sam), "", logs.toArray(File[]::new));
        assertThat(heard(chats.handle(jane.id, send), sam).getFirst().files()).extracting(file -> file.words().isPresent()).containsExactly(true, true, true, true, false, false);

        List<ChatFrame.Pins> pins = chats.handle(jane.id, new ChatFrame.Pin(send.id(), true)).tells().stream().map(Chats.Tell::frame).filter(ChatFrame.Pins.class::isInstance)
                .map(ChatFrame.Pins.class::cast).toList();
        assertThat(pins).hasSize(2).allSatisfy(each -> assertThat(each.pins().getFirst().message().files()).hasSize(6).allMatch(file -> file.words().isEmpty()));
    }

    @Test
    void aMemosFileIsItsPersonsAlone()
            throws Exception
    {
        Person jane = new Person("jane-example", 1002, false);
        Person sam = new Person("sam-example", 1003, false);
        talk(jane, sam);
        chats.meet(jane.id);
        UUID memo = chats.state(jane.id).orElseThrow().memo().orElseThrow().conversation();
        File log = new File(jane.sends("ci-retry.log", random(9)).id(), "sealed", 9, Optional.empty(), Optional.empty());
        File heap = new File(jane.sends("heap.zip", random(9)).id(), "sealed", 9, Optional.empty(), Optional.empty());
        byte[] preview = random(40);
        assertThat(ask(jane.pass, "PUT", heap.id() + "/small", preview).statusCode()).isEqualTo(200);
        ChatFrame.Send note = new ChatFrame.Send(UUID.randomUUID(), Optional.of(memo), Optional.empty(), "", Optional.empty(), Optional.empty(), ImmutableList.of(log, heap),
                Optional.of("bm90ZQ=="));
        assertThat(heard(chats.handle(jane.id, note), jane).getFirst().files()).containsExactly(log, heap);
        assertThat(jane.get(log.id(), "").statusCode()).isEqualTo(200);
        assertThat(sam.get(log.id(), "").statusCode()).isEqualTo(404);
        assertThat(jane.get(heap.id(), "/small").body()).isEqualTo(preview);
        assertThat(sam.get(heap.id(), "/small").statusCode()).isEqualTo(404);
        assertThat(sam.lists(Which.OTHERS, Optional.of(memo))).isEmpty();
        // It takes their room as any file they sent does, and says only that it's sealed.
        assertThat(jane.lists(Which.MINE, Optional.empty())).extracting(Sent::file, Sent::to)
                .containsExactlyInAnyOrder(tuple(log, Optional.empty()), tuple(heap, Optional.empty()));

        // Without its files the note stays: only its person's devices know whether it says more.
        chats.handle(jane.id, new ChatFrame.DropFile(heap.id()));
        assertThat(heard(chats.handle(jane.id, new ChatFrame.DropFile(log.id())), jane)).singleElement().satisfies(left -> {
            assertThat(left.files()).isEmpty();
            assertThat(left.sealed()).isEqualTo(note.sealed());
        });
        assertThat(onDisk()).isEmpty();
        File last = new File(jane.sends("last.zip", random(9)).id(), "sealed", 9, Optional.empty(), Optional.empty());
        ChatFrame.Send another = new ChatFrame.Send(UUID.randomUUID(), Optional.of(memo), Optional.empty(), "", Optional.empty(), Optional.empty(), ImmutableList.of(last),
                Optional.of("bm90ZQ=="));
        chats.handle(jane.id, another);
        chats.handle(jane.id, new ChatFrame.Delete(another.id()));
        assertThat(onDisk()).isEmpty();
        assertThat(jane.room().used()).isZero();
    }

    /** So many pictures more that a report keeps. */
    private void copied(String report, int count)
    {
        jdbc.batchUpdate("INSERT INTO chat_report_file (id, report_id, message_id, from_id, place, name, size, width, height) " +
                        "VALUES (?, ?, 'other', 'other', 0, 'a.png', 9, 640, 480)",
                IntStream.range(0, count).mapToObj(index -> new Object[] {UUID.randomUUID().toString(), report}).toList());
    }

    private static ChatFrame.Send send(UUID conversation, String text, File... files)
    {
        return new ChatFrame.Send(UUID.randomUUID(), Optional.of(conversation), Optional.empty(), text, Optional.empty(), Optional.empty(), ImmutableList.copyOf(files),
                Optional.empty());
    }

    /** The messages someone's devices heard. */
    private static List<Message> heard(Chats.Handled handled, Person person)
    {
        return handled.tells().stream().filter(tell -> tell.accountId().equals(person.id)).map(Chats.Tell::frame).filter(ChatFrame.Messages.class::isInstance)
                .flatMap(frame -> ((ChatFrame.Messages) frame).messages().stream()).toList();
    }

    private void befriend(Person one, Person other)
    {
        chats.handle(one.id, new ChatFrame.Ask(other.github.id(), Optional.empty()));
        chats.handle(other.id, new ChatFrame.Ask(one.github.id(), Optional.empty()));
    }

    /** Two friends' conversation. */
    private UUID talk(Person one, Person other)
    {
        befriend(one, other);
        ChatFrame.Send hi = new ChatFrame.Send(UUID.randomUUID(), Optional.empty(), Optional.of(other.github.id()), "Hi", Optional.empty(), Optional.empty(),
                ImmutableList.of(), Optional.empty());
        return chats.handle(one.id, hi).tells().stream().map(Chats.Tell::frame).filter(ChatFrame.Conversation.class::isInstance)
                .map(frame -> ((ChatFrame.Conversation) frame).id()).findFirst().orElseThrow();
    }

    private URI at(String rest)
    {
        return URI.create("http://localhost:" + port + "/v1/files/" + rest);
    }

    private HttpResponse<byte[]> ask(String pass, String method, String rest, byte[] body)
            throws Exception
    {
        return send(HttpRequest.newBuilder(at(rest)).header("Authorization", "Bearer " + pass)
                .method(method, body.length == 0 ? BodyPublishers.noBody() : BodyPublishers.ofByteArray(body)).build());
    }

    private static HttpResponse<byte[]> send(HttpRequest request)
            throws Exception
    {
        return TestDevice.CLIENT.send(request, BodyHandlers.ofByteArray());
    }

    private static int status(Callable<HttpResponse<byte[]>> asked)
    {
        try {
            return asked.call().statusCode();
        }
        catch (Exception failed) {
            throw new AssertionError(failed);
        }
    }

    private static String text(HttpResponse<byte[]> response)
    {
        assertThat(response.statusCode()).isEqualTo(200);
        return new String(response.body(), UTF_8);
    }

    private static byte[] random(int size)
    {
        byte[] bytes = new byte[size];
        new Random(size).nextBytes(bytes);
        return bytes;
    }

    private static List<String> onDisk()
    {
        return names("files");
    }

    private static List<String> aside()
    {
        return names("files-unknown");
    }

    private static List<String> names(String folder)
    {
        try (Stream<Path> there = Files.list(DATA.resolve(folder))) {
            return there.map(path -> path.getFileName().toString()).sorted().collect(toImmutableList());
        }
        catch (IOException failed) {
            throw new UncheckedIOException(failed);
        }
    }

    private static Path folder()
    {
        try {
            return Files.createTempDirectory("shifting-server-files");
        }
        catch (IOException failed) {
            throw new UncheckedIOException(failed);
        }
    }
}
