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

import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.remote.protocol.AccountEntry;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame;
import io.github.shiftinglabs.shifting.remote.protocol.SealingKey;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Account;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Ask;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.CaughtUp;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Challenge;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Chat;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Check;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Decide;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Envelope;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Hello;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Join;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Key;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Member;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.People;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Presence;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Welcome;
import io.github.shiftinglabs.shifting.remote.protocol.ServerHello;
import io.github.shiftinglabs.shifting.remote.protocol.ServerMember;
import io.github.shiftinglabs.shifting.remote.protocol.SignedPayload;
import io.github.shiftinglabs.shifting.support.JsonContracts;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.net.http.WebSocketHandshakeException;
import java.nio.ByteBuffer;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.security.spec.ECGenParameterSpec;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

import static java.nio.charset.StandardCharsets.UTF_8;
import static java.util.Objects.requireNonNull;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * A test Mac or phone: a P-256 pairing key, a WebSocket to the server, and every frame it gets, in order, with presence and
 * {@code caughtUp} apart; {@link #log} has them all.
 */
final class TestDevice
        implements WebSocket.Listener
{
    static final ObjectMapper MAPPER = JsonContracts.mapper();
    /** One for every device: each client of its own would start its own threads. */
    static final HttpClient CLIENT = HttpClient.newHttpClient();

    final UUID id;
    final KeyPair keys;
    final KeyPair sealing;
    private final BlockingQueue<ServerFrame> frames = new LinkedBlockingQueue<>();
    private final BlockingQueue<Presence> presences = new LinkedBlockingQueue<>();
    private final BlockingQueue<CaughtUp> caughtUps = new LinkedBlockingQueue<>();
    private final BlockingQueue<Account> accounts = new LinkedBlockingQueue<>();
    private final BlockingQueue<People> people = new LinkedBlockingQueue<>();
    private final BlockingQueue<ChatFrame.State> chats = new LinkedBlockingQueue<>();
    /** Conversations, messages and catch-ups, as they come. */
    private final BlockingQueue<ChatFrame> talk = new LinkedBlockingQueue<>();
    final List<ServerFrame> log = Collections.synchronizedList(new ArrayList<>());
    /** Each frame as the server wrote it. */
    final List<String> texts = Collections.synchronizedList(new ArrayList<>());
    private final CompletableFuture<Integer> closed = new CompletableFuture<>();
    private final StringBuilder partial = new StringBuilder();
    private final Semaphore pings = new Semaphore(0);
    private volatile boolean reading = true;
    private WebSocket socket;
    private byte[] nonce;
    /** What it asks to join as. */
    private Account.Device.Kind kind = Account.Device.Kind.MAC;
    /** What its hello says it speaks. */
    private List<String> features = ImmutableList.of();

    TestDevice()
            throws Exception
    {
        this(UUID.randomUUID());
    }

    /** One that chose its ID. */
    TestDevice(UUID id)
            throws Exception
    {
        this(id, keyPair(), keyPair());
    }

    private TestDevice(UUID id, KeyPair keys, KeyPair sealing)
    {
        this.id = id;
        this.keys = keys;
        this.sealing = sealing;
    }

    /** The same device, for a second connection. */
    TestDevice twin()
    {
        return new TestDevice(id, keys, sealing);
    }

    /** Another device claiming this one's ID. */
    TestDevice impostor()
            throws Exception
    {
        return new TestDevice(id, keyPair(), keyPair());
    }

    /** Opens a connection and takes the server's challenge. */
    TestDevice connect(int port)
            throws Exception
    {
        socket = CLIENT.newWebSocketBuilder().buildAsync(URI.create("ws://localhost:" + port + "/v1/connect"), this).get(5, TimeUnit.SECONDS);
        nonce = ((Challenge) next()).nonce();
        return this;
    }

    /** As if through the proxy, which forwards the address the connection comes from. */
    TestDevice connect(int port, String address)
            throws Exception
    {
        socket = CLIENT.newWebSocketBuilder()
                .header("X-Forwarded-For", address)
                .buildAsync(URI.create("ws://localhost:" + port + "/v1/connect"), this)
                .get(5, TimeUnit.SECONDS);
        nonce = ((Challenge) next()).nonce();
        return this;
    }

    /** A connection the server turns away before it opens: the status it answers with. */
    int refused(int port, String address)
            throws Exception
    {
        try {
            CLIENT.newWebSocketBuilder()
                    .header("X-Forwarded-For", address)
                    .buildAsync(URI.create("ws://localhost:" + port + "/v1/connect"), this)
                    .get(5, TimeUnit.SECONDS);
            throw new AssertionError("It opened");
        }
        catch (ExecutionException failed) {
            return ((WebSocketHandshakeException) failed.getCause()).getResponse().statusCode();
        }
    }

    /** Takes nothing more from its network, as when its app hangs; it may still send. */
    void stopReading()
    {
        reading = false;
    }

    void close()
            throws Exception
    {
        socket.sendClose(WebSocket.NORMAL_CLOSURE, "").get(5, TimeUnit.SECONDS);
    }

    SignedPayload hello(String server)
            throws Exception
    {
        return sign(ServerHello.PURPOSE, MAPPER.writeValueAsBytes(new ServerHello(1, server, id, nonce, 1, features)));
    }

    /** Joins as the first device of the account a setup line's or an invite's code makes. */
    Welcome join(String code, String server)
            throws Exception
    {
        joins(code, server);
        return (Welcome) next();
    }

    void joins(String code, String server)
            throws Exception
    {
        send(new Join(code, "Studio Mac", kind, keys.getPublic().getEncoded(), hello(server)));
    }

    /** What a code is for, or nothing for one nobody holds; the server closes the connection either way. */
    ServerFrame check(String code)
            throws Exception
    {
        send(new Check(code));
        return poll(2_000);
    }

    /** The request while it waits or once answered, or a {@link Welcome} once approved. */
    ServerFrame ask(String email, boolean again, String server)
            throws Exception
    {
        asks(email, again, server);
        return next();
    }

    void asks(String email, boolean again, String server)
            throws Exception
    {
        send(new Ask(email, name(email), kind, keys.getPublic().getEncoded(), hello(server), again, Optional.empty()));
    }

    /** Asks anew where anyone may sign up, with the code of a sign-in. */
    void asks(String email, String code, String server)
            throws Exception
    {
        send(new Ask(email, name(email), kind, keys.getPublic().getEncoded(), hello(server), true, Optional.of(code)));
    }

    /** It asks to join as a task host. */
    TestDevice asHost()
    {
        kind = Account.Device.Kind.HOST;
        return this;
    }

    /** It joins or asks to join as a client. */
    TestDevice asClient()
    {
        kind = Account.Device.Kind.CLIENT;
        return this;
    }

    /** Its hello lists chat, so it hears its person's chat. */
    TestDevice speaksChat()
    {
        features = ImmutableList.of(ChatFrame.FEATURE);
        return this;
    }

    /** The name a device asking with this email gives. */
    static String name(String email)
    {
        return email.replaceFirst("@.*", "") + "’s Mac";
    }

    /** This device's approval of one asking to join its account, signed as the account's first device's entry list holds it. */
    Decide approve(TestDevice asking, String name, UUID root, long now)
            throws Exception
    {
        AccountEntry entry = new AccountEntry(1, root, asking.id, name, asking.keys.getPublic().getEncoded(), id, now);
        return new Decide(asking.id, Decide.Choice.APPROVE, Optional.of(sign(AccountEntry.PURPOSE, MAPPER.writeValueAsBytes(entry))));
    }

    Welcome greet(String server)
            throws Exception
    {
        send(new Hello(hello(server)));
        return (Welcome) next();
    }

    Member member(TestDevice phone, long now)
            throws Exception
    {
        ServerMember note = new ServerMember(1, id, phone.id, "iPhone", phone.keys.getPublic().getEncoded(), now, now + 86_400_000);
        return new Member(sign(ServerMember.PURPOSE, MAPPER.writeValueAsBytes(note)));
    }

    Key sealingKey(long now)
            throws Exception
    {
        SealingKey note = new SealingKey(1, id, sealing.getPublic().getEncoded(), now, now + 7 * 86_400_000);
        return new Key(sign(SealingKey.PURPOSE, MAPPER.writeValueAsBytes(note)));
    }

    Envelope envelope(UUID id, TestDevice to, byte[] sealed)
    {
        return new Envelope(id, this.id, to.id, System.currentTimeMillis() + 3_600_000, ServerFrame.Wake.NONE, Optional.empty(), sealed);
    }

    /** One the server pushes to the phone through Apple rather than keeping it. */
    Envelope alert(UUID id, TestDevice to, byte[] sealed)
    {
        return new Envelope(id, this.id, to.id, System.currentTimeMillis() + 3_600_000, ServerFrame.Wake.ALERT, Optional.empty(), sealed);
    }

    /** One that a newer one with the same key replaces while it waits. */
    Envelope envelope(UUID id, TestDevice to, byte[] sealed, String collapse)
    {
        return new Envelope(id, this.id, to.id, System.currentTimeMillis() + 3_600_000, ServerFrame.Wake.NONE, Optional.of(collapse), sealed);
    }

    void send(ServerFrame frame)
            throws Exception
    {
        socket.sendText(MAPPER.writerFor(ServerFrame.class).writeValueAsString(frame), true).get(5, TimeUnit.SECONDS);
    }

    void sendText(String text)
            throws Exception
    {
        socket.sendText(text, true).get(5, TimeUnit.SECONDS);
    }

    /** The start of a message, or more of it, which never ends. */
    void sendPiece(String text)
    {
        var _ = socket.sendText(text, false);
    }

    /** Answers the server's next ping; it's still there. */
    void pinged()
            throws InterruptedException
    {
        assertThat(pings.tryAcquire(5, TimeUnit.SECONDS)).isTrue();
    }

    ServerFrame next()
            throws InterruptedException
    {
        return requireNonNull(frames.poll(5, TimeUnit.SECONDS), "no frame within 5 seconds");
    }

    /** The account as it stands once it matches, from what this device heard. */
    Account account(Predicate<Account> matches)
            throws InterruptedException
    {
        while (true) {
            Account account = requireNonNull(accounts.poll(5, TimeUnit.SECONDS), "no matching account within 5 seconds");
            if (matches.test(account)) {
                return account;
            }
        }
    }

    /** The people as they stand once they match, on an admin's device. */
    People people(Predicate<People> matches)
            throws InterruptedException
    {
        while (true) {
            People heard = requireNonNull(people.poll(5, TimeUnit.SECONDS), "no matching people within 5 seconds");
            if (matches.test(heard)) {
                return heard;
            }
        }
    }

    /** Its person's chat as it stands once it matches. */
    ChatFrame.State chat(Predicate<ChatFrame.State> matches)
            throws InterruptedException
    {
        while (true) {
            ChatFrame.State heard = requireNonNull(chats.poll(5, TimeUnit.SECONDS), "no matching chat within 5 seconds");
            if (matches.test(heard)) {
                return heard;
            }
        }
    }

    /** Null when no word of its person's chat arrives within the wait. */
    ChatFrame.State pollChat(long milliseconds)
            throws InterruptedException
    {
        return chats.poll(milliseconds, TimeUnit.MILLISECONDS);
    }

    /** The next conversation, messages or catch-up of this kind that matches, past the rest. */
    <T extends ChatFrame> T talk(Class<T> kind, Predicate<T> matches)
            throws InterruptedException
    {
        while (true) {
            ChatFrame heard = requireNonNull(talk.poll(5, TimeUnit.SECONDS), "no matching " + kind.getSimpleName() + " within 5 seconds");
            if (kind.isInstance(heard) && matches.test(kind.cast(heard))) {
                return kind.cast(heard);
            }
        }
    }

    /** Null when no conversation, messages or catch-up arrives within the wait. */
    ChatFrame pollTalk(long milliseconds)
            throws InterruptedException
    {
        return talk.poll(milliseconds, TimeUnit.MILLISECONDS);
    }

    /** The next word of where a peer is. */
    Presence presence()
            throws InterruptedException
    {
        return requireNonNull(presences.poll(5, TimeUnit.SECONDS), "no presence within 5 seconds");
    }

    /** Waits for the word that what waited has come. */
    void caughtUp()
            throws InterruptedException
    {
        requireNonNull(caughtUps.poll(5, TimeUnit.SECONDS), "not caught up within 5 seconds");
    }

    /** Null when no word of a peer arrives within the wait. */
    Presence pollPresence(long milliseconds)
            throws InterruptedException
    {
        return presences.poll(milliseconds, TimeUnit.MILLISECONDS);
    }

    /** Null when nothing arrives within the wait. */
    ServerFrame poll(long milliseconds)
            throws InterruptedException
    {
        return frames.poll(milliseconds, TimeUnit.MILLISECONDS);
    }

    int closeCode()
            throws Exception
    {
        return closed.get(5, TimeUnit.SECONDS);
    }

    CompletableFuture<Integer> closing()
    {
        return closed;
    }

    SignedPayload sign(String purpose, byte[] payload)
            throws Exception
    {
        Signature signer = Signature.getInstance("SHA256withECDSA");
        signer.initSign(keys.getPrivate());
        signer.update(("Shifting." + purpose + ".v1\n").getBytes(UTF_8));
        signer.update(payload);
        return new SignedPayload(payload, signer.sign());
    }

    @Override
    public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last)
    {
        partial.append(data);
        if (last) {
            texts.add(partial.toString());
            try {
                ServerFrame read = MAPPER.readValue(partial.toString(), ServerFrame.class);
                log.add(read);
                switch (read) {
                    case Presence presence -> presences.add(presence);
                    case CaughtUp caughtUp -> caughtUps.add(caughtUp);
                    case Account account -> accounts.add(account);
                    case People heard -> people.add(heard);
                    case Chat(ChatFrame.State state) -> chats.add(state);
                    case Chat(ChatFrame.Conversation conversation) -> talk.add(conversation);
                    case Chat(ChatFrame.Messages messages) -> talk.add(messages);
                    case Chat(ChatFrame.CaughtUp caughtUp) -> talk.add(caughtUp);
                    case Chat(ChatFrame.Group group) -> talk.add(group);
                    case Chat(ChatFrame.Gone gone) -> talk.add(gone);
                    case Chat(ChatFrame.Linked linked) -> talk.add(linked);
                    case ServerFrame frame -> frames.add(frame);
                }
            }
            catch (Exception unreadable) {
                closed.completeExceptionally(unreadable);
            }
            partial.setLength(0);
        }
        if (reading) {
            webSocket.request(1);
        }
        return null;
    }

    @Override
    public CompletionStage<?> onPing(WebSocket webSocket, ByteBuffer message)
    {
        pings.release();
        webSocket.request(1);
        return null;
    }

    @Override
    public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason)
    {
        closed.complete(statusCode);
        return null;
    }

    @Override
    public void onError(WebSocket webSocket, Throwable error)
    {
        closed.completeExceptionally(error);
    }

    static List<TestDevice> devices(int count)
            throws Exception
    {
        ImmutableList.Builder<TestDevice> devices = ImmutableList.builder();
        for (int index = 0; index < count; index++) {
            devices.add(new TestDevice());
        }
        return devices.build();
    }

    private static KeyPair keyPair()
            throws Exception
    {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(new ECGenParameterSpec("secp256r1"));
        return generator.generateKeyPair();
    }
}
