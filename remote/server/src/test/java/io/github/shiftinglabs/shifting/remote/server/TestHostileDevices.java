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
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Account;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Chat;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Decide;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.DeleteAccount;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Manage;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.PushToken;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Revoke;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Taken;
import io.github.shiftinglabs.shifting.remote.server.TestServerSocket.TestClock;
import io.github.shiftinglabs.shifting.remote.server.chat.Chats;
import io.github.shiftinglabs.shifting.remote.server.entity.AccountEntity;
import io.github.shiftinglabs.shifting.remote.server.entity.JoinRequestEntity;
import io.github.shiftinglabs.shifting.remote.server.entity.MacEntity;
import io.github.shiftinglabs.shifting.remote.server.repository.AccountRepository;
import io.github.shiftinglabs.shifting.remote.server.repository.JoinRequestRepository;
import io.github.shiftinglabs.shifting.remote.server.repository.MacRepository;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.lang.management.ManagementFactory;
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
import java.util.stream.IntStream;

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
    private Chats chats;
    @Autowired
    private Limits limits;
    @Autowired
    private EntityManagerFactory entities;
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
        assertThat(chats.handle(sam, new ChatFrame.Edit(first.id(), "Why did you do that?")).tells()).isEmpty();
        assertThat(chats.handle(sam, new ChatFrame.React(first.id(), "answer-me", true)).tells()).isEmpty();
        assertThat(told(chats.handle(sam, new ChatFrame.Delete(first.id())), jane, ChatFrame.Messages.class)).isNotEmpty();
        for (int index = 0; index < Chats.MOST_WITHHELD + 5; index++) {
            assertThat(told(chats.handle(sam, send(conversation, "Message " + index)), jane, ChatFrame.class)).isEmpty();
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM chat_message WHERE withheld = 1", Integer.class)).isEqualTo(Chats.MOST_WITHHELD);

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
        assertThat(chats.handle(sam, new ChatFrame.Edit(first.id(), "Answer me")).tells()).isEmpty();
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
        chats.handle(sam, new ChatFrame.Send(UUID.randomUUID(), Optional.of(topic), Optional.empty(), "Yes", Optional.empty(), Optional.of(first.id())));
        fill(topic, sam, 4_000, "Nightly run");
        long seen = jdbc.queryForObject("SELECT changes FROM chat_conversation WHERE id = ?", Long.class, topic.toString());
        assertThat(statements(() -> devices.removePerson("sam-example@example.com"))).isLessThan(60);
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
        return new ChatFrame.Send(UUID.randomUUID(), Optional.empty(), Optional.of(githubId), text, Optional.empty(), Optional.empty());
    }

    private static ChatFrame.Send send(UUID conversation, String text)
    {
        return new ChatFrame.Send(UUID.randomUUID(), Optional.of(conversation), Optional.empty(), text, Optional.empty(), Optional.empty());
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
