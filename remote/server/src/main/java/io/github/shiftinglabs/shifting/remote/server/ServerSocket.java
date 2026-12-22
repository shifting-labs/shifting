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

import com.fasterxml.jackson.core.json.JsonWriteFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectWriter;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.Maps;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame;
import io.github.shiftinglabs.shifting.remote.protocol.SealingKey;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Account;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.AccountDeleted;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.ActivityEnded;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.ActivityToken;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.ActivityUpdate;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Ask;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Asleep;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.CaughtUp;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Challenge;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Chat;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Check;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.CloseCode;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Decide;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.DeleteAccount;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Delivered;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Envelope;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Exchange;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Full;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Hello;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Join;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Key;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Leave;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Manage;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Member;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.People;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Presence;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.PushFailed;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.PushToken;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Pushed;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Received;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Request;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Revoke;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Taken;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Wake;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Welcome;
import io.github.shiftinglabs.shifting.remote.protocol.ServerHello;
import io.github.shiftinglabs.shifting.remote.protocol.ServerMember;
import io.github.shiftinglabs.shifting.remote.protocol.SignedPayload;
import io.github.shiftinglabs.shifting.remote.server.Devices.Admitted;
import io.github.shiftinglabs.shifting.remote.server.Devices.Joining;
import io.github.shiftinglabs.shifting.remote.server.Devices.Role;
import io.github.shiftinglabs.shifting.remote.server.chat.Chats;
import io.github.shiftinglabs.shifting.remote.server.impl.MemoryMailboxes;
import io.github.shiftinglabs.shifting.support.JsonContracts;
import jakarta.websocket.CloseReason;
import jakarta.websocket.Endpoint;
import jakarta.websocket.EndpointConfig;
import jakarta.websocket.MessageHandler;
import jakarta.websocket.PongMessage;
import jakarta.websocket.Session;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.security.SecureRandom;
import java.security.interfaces.ECPublicKey;
import java.time.Clock;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.PROTOCOL;
import static io.github.shiftinglabs.shifting.support.DeviceSignatures.pairingKey;
import static java.util.Objects.requireNonNull;
import static java.util.concurrent.CompletableFuture.completedFuture;

/**
 * Each device's one connection. A new connection gets a challenge and has a few seconds to answer with one signed hello, or,
 * for a Mac the server doesn't know yet, with a setup or an ask; an asking Mac waits on its connection for the admin's answer.
 * Once in, a device sends notes and envelopes. The server passes envelopes only between a Mac and the phones its notes let in,
 * and never opens them. Each one waits in memory until its recipient confirms it, so a device that connects gets what waited, then
 * {@code caughtUp}, then live envelopes. Each device hears where its peers are, connected, asleep or away, when it's welcomed and
 * whenever that changes. Where anyone may sign up, {@link Limits} say how much each may send.
 */
@Component
public class ServerSocket
        extends Endpoint
{
    public static final int MAX_FRAME_BYTES = 6 * 1024 * 1024;
    /** Where the handshake leaves the address a connection comes from, when the server sits behind its proxy. */
    static final String ADDRESS = "shifting.address";
    private static final int MAX_HELLO_BYTES = 16 * 1024;
    /** An exchange's text: its document, base64, and the rest. */
    private static final int MAX_EXCHANGE_TEXT = 32 * 1024;
    /** Documents a waiting device may pass on in all: an approval takes four. */
    private static final int MAX_WAITING_EXCHANGES = 16;
    private static final int DELIVERIES = 10_000;
    private static final Logger log = LoggerFactory.getLogger(ServerSocket.class);
    private static final ObjectMapper MAPPER = JsonContracts.mapper();
    /** In ASCII: Linux's Foundation hands a device a frame in pieces, and stops the device's process on a piece that splits a character. */
    private static final ObjectWriter WRITER = MAPPER.writerFor(ServerFrame.class).with(JsonWriteFeature.ESCAPE_NON_ASCII);

    private final RemoteServerProperties properties;
    private final Devices devices;
    private final Chats chats;
    private final Presences presences;
    private final Mailboxes mailboxes;
    /** Backend calls between two computers, which fail after a minute without an answer: they wait in memory, not on disk. */
    private final Mailboxes calls = new MemoryMailboxes();
    private final Pushes pushes;
    private final DailyCounts counts;
    private final Limits limits;
    private final Clock clock;
    private final UUID run = UUID.randomUUID();
    private final long startedAt;
    private final SecureRandom random = new SecureRandom();
    private final Map<String, Connection> connections = Maps.newConcurrentMap();
    private final Map<UUID, Connection> admitted = Maps.newConcurrentMap();
    /** Devices waiting on their requests to join, by device ID. */
    private final Map<UUID, Connection> asking = Maps.newConcurrentMap();
    /** Envelopes taken, by ID, so a resent one is kept once and its recipient's {@code received} reaches its sender. */
    private final Map<UUID, Delivery> deliveries = Collections.synchronizedMap(new LinkedHashMap<>(16, 0.75f, false)
    {
        @Override
        protected boolean removeEldestEntry(Map.Entry<UUID, Delivery> eldest)
        {
            return size() > DELIVERIES;
        }
    });
    /** Held while a device's presence changes, and {@link #admitted} with it, so its peers hear its changes in the order they happened. */
    private final Object presenceLock = new Object();
    /**
     * One per recipient, held while an envelope for it is kept and sent or while it catches up, so nothing waiting is skipped or
     * sent twice. ponytail: never dropped; fine for a personal or team server.
     */
    private final Map<UUID, Object> mailLocks = Maps.newConcurrentMap();
    /**
     * Held while a chat frame changes what's kept, so two messages to a conversation never take one number. ponytail: one lock for
     * every person's chat; per-conversation locks if a server gets busy.
     */
    private final Object chatLock = new Object();

    public ServerSocket(RemoteServerProperties properties, Devices devices, Chats chats, Presences presences, Mailboxes mailboxes, Pushes pushes, DailyCounts counts,
            Limits limits, Clock clock)
    {
        this.properties = requireNonNull(properties, "properties is null");
        this.devices = requireNonNull(devices, "devices is null");
        this.chats = requireNonNull(chats, "chats is null");
        this.presences = requireNonNull(presences, "presences is null");
        this.mailboxes = requireNonNull(mailboxes, "mailboxes is null");
        this.pushes = requireNonNull(pushes, "pushes is null");
        this.counts = requireNonNull(counts, "counts is null");
        this.limits = requireNonNull(limits, "limits is null");
        this.clock = requireNonNull(clock, "clock is null");
        this.startedAt = clock.millis();
    }

    private record Delivery(UUID from, UUID to) {}

    /** Why a connection is closed; thrown while reading a frame. */
    private static final class Refused
            extends RuntimeException
    {
        private final CloseReason.CloseCode code;

        Refused(CloseCode code)
        {
            this(CloseReason.CloseCodes.getCloseCode(code.code()));
        }

        /** With a code of WebSocket's own, after which a device tries again by itself. */
        Refused(CloseReason.CloseCode code)
        {
            super("" + code.getCode(), null, false, false);
            this.code = code;
        }
    }

    private static final class Connection
    {
        private final Session session;
        private final byte[] nonce;
        private final long openedAt;
        private final Optional<String> address;
        /** Held while the connection says who it is or waits to join, so the tick and its own frames don't cross; never while sending to others. */
        private final Object joining = new Object();
        private volatile long seenAt;
        private volatile long pingedAt;
        private volatile Admitted device;
        private volatile UUID askingFor;
        /** What waited for it has been sent, so envelopes go to it as they come. */
        private volatile boolean caughtUp;
        /** The pieces of a message still coming in. */
        private StringBuilder gathered = new StringBuilder();
        /** Documents it passed on while waiting. */
        private final AtomicInteger exchanges = new AtomicInteger();
        /** Its hello listed chat, so it hears its person's chat. */
        private volatile boolean chat;
        /** Its account, for an admin's device the people, and its person's chat, as it last heard them, so it hears only changes. */
        private volatile String account;
        private volatile String people;
        private volatile String chatState;

        Connection(Session session, byte[] nonce, long now, Optional<String> address)
        {
            this.session = session;
            this.nonce = nonce;
            this.openedAt = now;
            this.address = address;
            this.seenAt = now;
            this.pingedAt = now;
        }
    }

    @Override
    public void onOpen(Session session, EndpointConfig config)
    {
        byte[] nonce = new byte[32];
        random.nextBytes(nonce);
        Connection connection = new Connection(session, nonce, clock.millis(), Optional.ofNullable((String) session.getUserProperties().get(ADDRESS)));
        if (!limits.mayConnect(connection.address)) {
            close(connection, CloseReason.CloseCodes.TRY_AGAIN_LATER);
            return;
        }
        connections.put(session.getId(), connection);
        // In pieces: whole, each connection would hold memory for the longest message all the time.
        session.addMessageHandler(String.class, (MessageHandler.Partial<String>) (piece, last) -> gather(connection, piece, last));
        session.addMessageHandler(PongMessage.class, (MessageHandler.Whole<PongMessage>) pong -> connection.seenAt = clock.millis());
        send(connection, new Challenge(nonce));
    }

    @Override
    public void onClose(Session session, CloseReason reason)
    {
        Connection connection = connections.remove(session.getId());
        if (connection == null) {
            return;
        }
        if (connection.device != null) {
            UUID id = connection.device.id();
            synchronized (presenceLock) {
                // A replaced connection changes nothing, and a Mac that said it was going to sleep stays asleep.
                if (admitted.remove(id, connection) && presence(id).state() != Presence.State.ASLEEP) {
                    present(id, Presence.State.AWAY);
                }
            }
        }
        if (connection.askingFor != null) {
            asking.remove(connection.askingFor, connection);
        }
    }

    /** Puts a message together from its pieces; one longer than any the connection may send closes it. */
    private void gather(Connection connection, String piece, boolean last)
    {
        if (!connection.session.isOpen()) {
            return;
        }
        if (connection.gathered.length() + piece.length() > (connection.device == null ? MAX_EXCHANGE_TEXT : MAX_FRAME_BYTES)) {
            close(connection, CloseReason.CloseCodes.TOO_BIG);
            return;
        }
        connection.gathered.append(piece);
        if (last) {
            String text = connection.gathered.toString();
            connection.gathered = new StringBuilder();
            receive(connection, text);
        }
    }

    private void receive(Connection connection, String text)
    {
        connection.seenAt = clock.millis();
        try {
            if (connection.device == null) {
                synchronized (connection.joining) {
                    if (connection.device == null) {
                        if (connection.askingFor == null) {
                            hello(connection, text);
                        }
                        else {
                            waiting(connection, text);
                        }
                        return;
                    }
                }
            }
            frame(connection, text);
        }
        catch (Refused refused) {
            close(connection, refused.code);
        }
    }

    /**
     * Closes connections that never said hello in time or went silent, and pings the rest; moves waiting devices on once their
     * requests are answered; cuts off removed devices; and tells each device when its account changes, from the command line too,
     * and admins' devices when the people do.
     */
    @Scheduled(fixedDelayString = "${shifting.server.tick:1000}")
    public void tick()
    {
        long now = clock.millis();
        for (Connection connection : connections.values()) {
            if (connection.device == null && connection.askingFor == null) {
                if (now - connection.openedAt > properties.helloTimeout().toMillis()) {
                    close(connection, CloseCode.BAD_HELLO);
                }
            }
            else if (now - connection.seenAt > properties.silenceLimit().toMillis()) {
                close(connection, CloseReason.CloseCodes.GOING_AWAY);
            }
            else if (now - connection.pingedAt >= properties.pingInterval().toMillis()) {
                connection.pingedAt = now;
                try {
                    synchronized (connection) {
                        connection.session.getBasicRemote().sendPing(ByteBuffer.allocate(0));
                    }
                }
                catch (IOException | IllegalStateException failed) {
                    close(connection, CloseReason.CloseCodes.GOING_AWAY);
                }
            }
        }
        // ponytail: reads each waiting device's request and every connected device's account each tick; fine for a personal or team server.
        asking.values().forEach(this::settle);
        sweep();
        share();
        devices.tidy();
        mailboxes.tidy(now);
        calls.tidy(now);
    }

    private Object mailLock(UUID recipient)
    {
        return mailLocks.computeIfAbsent(recipient, ignored -> new Object());
    }

    private void hello(Connection connection, String text)
    {
        if (text.length() > MAX_HELLO_BYTES) {
            throw new Refused(CloseCode.BAD_HELLO);
        }
        switch (read(text, CloseCode.BAD_HELLO)) {
            case Hello hello -> admit(connection, greet(connection, hello.signed()));
            case Check check -> checkCode(connection, check);
            case Join join -> {
                Admitted joined = join(connection, join);
                // An account started again leaves its old devices behind.
                sweep();
                admit(connection, joined);
            }
            case Ask ask -> ask(connection, ask);
            default -> throw new Refused(CloseCode.BAD_HELLO);
        }
    }

    private void admit(Connection connection, Admitted device)
    {
        if (connection.askingFor != null) {
            asking.remove(connection.askingFor, connection);
            connection.askingFor = null;
        }
        connection.device = device;
        limits.known(connection.address);
        Set<UUID> peers = devices.peers(device.id());
        Connection previous;
        synchronized (presenceLock) {
            List<Presence> where = peers.stream().map(this::presence).collect(toImmutableList());
            send(connection, new Welcome(PROTOCOL, ImmutableList.of(ChatFrame.FEATURE), run, devices.sealingKeys(peers), where, device.admin()));
            // Only now can other threads find it, so nothing, such as the roster each tick shares, reaches it before its Welcome.
            previous = admitted.put(device.id(), connection);
            present(device.id(), Presence.State.CONNECTED);
        }
        // Its account before what waited, so it knows its devices when their envelopes come.
        share(connection);
        if (previous != null && previous != connection) {
            close(previous, CloseCode.CONNECTED_ELSEWHERE);
        }
        synchronized (mailLock(device.id())) {
            mailboxes.waiting(device.id(), clock.millis()).forEach(envelope -> send(connection, envelope));
            calls.waiting(device.id(), clock.millis()).forEach(envelope -> send(connection, envelope));
            send(connection, new CaughtUp());
            connection.caughtUp = true;
        }
        counts.connected(device.id());
        log.info("{} {} connected", device.role(), device.id());
    }

    private Admitted greet(Connection connection, SignedPayload signed)
    {
        // Which device it claims to be decides the key its signature must check against.
        UUID claimed = parse(signed.payload()).deviceId();
        if (limits.isPaused(claimed)) {
            throw new Refused(CloseReason.CloseCodes.TRY_AGAIN_LATER);
        }
        Optional<Admitted> device = devices.admitted(claimed);
        if (device.isEmpty()) {
            Optional<Admitted> suspended = devices.suspended(claimed);
            if (suspended.isPresent()) {
                check(connection, open(signed, suspended.get().key()));
                throw new Refused(CloseCode.SUSPENDED);
            }
            // A Mac the admin removed hears so, once its hello checks out against the key it had.
            Optional<Joining> joining = devices.joining(claimed);
            if (joining.isPresent()) {
                check(connection, open(signed, joining.get().key()));
                send(connection, joining.get().request());
            }
            throw new Refused(CloseCode.NOT_ADMITTED);
        }
        check(connection, open(signed, device.get().key()));
        return device.get();
    }

    /** Says what a code is for, then closes; a code nobody holds closes it as not admitted. */
    private void checkCode(Connection connection, Check check)
    {
        send(connection, devices.invitation(check.code()).orElseThrow(() -> new Refused(CloseCode.NOT_ADMITTED)));
        close(connection, CloseReason.CloseCodes.NORMAL_CLOSURE);
    }

    private Admitted join(Connection connection, Join join)
    {
        ServerHello hello = open(join.hello(), pairingKey(join.publicKey()));
        check(connection, hello);
        return devices.join(hello.deviceId(), join.publicKey(), join.code(), join.name(), join.kind()).orElseThrow(() -> new Refused(CloseCode.NOT_ADMITTED));
    }

    private void ask(Connection connection, Ask ask)
    {
        ServerHello hello = open(ask.hello(), pairingKey(ask.publicKey()));
        check(connection, hello);
        Optional<Admitted> known = devices.admitted(hello.deviceId());
        if (known.isPresent()) {
            // A device approved while it wasn't connected.
            if (known.get().role() == Role.MAC && Arrays.equals(known.get().key().getEncoded(), ask.publicKey())) {
                admit(connection, known.get());
                return;
            }
            throw new Refused(CloseCode.NOT_ADMITTED);
        }
        // Another key can't take over a device's request.
        if (devices.joining(hello.deviceId()).filter(joining -> !Arrays.equals(joining.key().getEncoded(), ask.publicKey())).isPresent()) {
            throw new Refused(CloseCode.NOT_ADMITTED);
        }
        // Where anyone may sign up, only someone who hasn't just signed in with the email is turned away.
        Request request = devices.ask(hello.deviceId(), ask.publicKey(), ask.email(), ask.name(), ask.kind(), ask.again(), connection.address, ask.code())
                .orElseThrow(() -> new Refused(properties.anyoneMaySignUp() ? CloseCode.NOT_ADMITTED : CloseCode.TOO_MANY_REQUESTS));
        send(connection, request);
        if (request.state() != Request.State.WAITING) {
            throw new Refused(CloseCode.NOT_ADMITTED);
        }
        limits.known(connection.address);
        connection.askingFor = hello.deviceId();
        Connection previous = asking.put(hello.deviceId(), connection);
        if (previous != null && previous != connection) {
            close(previous, CloseCode.CONNECTED_ELSEWHERE);
        }
        share();
    }

    /** A waiting device may only stop asking, or pass a few documents to devices of the account it asks to join. */
    private void waiting(Connection connection, String text)
    {
        if (text.length() > MAX_EXCHANGE_TEXT) {
            throw new Refused(CloseCode.BAD_FRAME);
        }
        switch (read(text, CloseCode.BAD_FRAME)) {
            case Leave ignored -> {
                devices.leave(connection.askingFor);
                close(connection, CloseReason.CloseCodes.NORMAL_CLOSURE);
                share();
            }
            case Exchange exchange when connection.exchanges.incrementAndGet() <= MAX_WAITING_EXCHANGES -> {
                UUID asker = connection.askingFor;
                Connection to = admitted.get(exchange.deviceId());
                if (to != null && devices.askingFor(asker).filter(to.device.accountId()::equals).isPresent()) {
                    send(to, new Exchange(asker, exchange.document()));
                }
            }
            default -> throw new Refused(CloseCode.BAD_FRAME);
        }
    }

    /** Moves a waiting Mac on once its request is answered: in when approved, told and closed otherwise. */
    private void settle(Connection connection)
    {
        synchronized (connection.joining) {
            UUID macId = connection.askingFor;
            if (macId == null || connection.device != null) {
                return;
            }
            Optional<Admitted> approved = devices.admitted(macId);
            if (approved.isPresent()) {
                admit(connection, approved.get());
                return;
            }
            Optional<Request> request = devices.joining(macId).map(Joining::request);
            if (request.isEmpty() || request.get().state() != Request.State.WAITING) {
                request.ifPresent(answered -> send(connection, answered));
                close(connection, CloseCode.NOT_ADMITTED);
            }
        }
    }

    private void check(Connection connection, ServerHello hello)
    {
        if (!hello.server().equals(properties.host()) || !Arrays.equals(hello.nonce(), connection.nonce)) {
            throw new Refused(CloseCode.BAD_HELLO);
        }
        if (hello.protocol() != PROTOCOL) {
            throw new Refused(CloseCode.UPDATE_NEEDED);
        }
        connection.chat = hello.features().contains(ChatFrame.FEATURE);
    }

    private void frame(Connection connection, String text)
    {
        // Counted before anything is read, so a flood costs the others as little as it can.
        Limits.Verdict verdict = limits.sent(connection.device, text.length());
        if (verdict == Limits.Verdict.PAUSED) {
            throw new Refused(CloseReason.CloseCodes.TRY_AGAIN_LATER);
        }
        // A device removed meanwhile is cut off at its next frame; one that stays acts as its account stands now.
        Optional<Admitted> current = devices.admitted(connection.device.id());
        if (current.isEmpty()) {
            cutOff(connection);
            return;
        }
        Admitted sender = current.get();
        connection.device = sender;
        switch (read(text, CloseCode.BAD_FRAME)) {
            case Member member when sender.role() == Role.MAC -> member(sender, member);
            case Revoke revoke when sender.role() == Role.MAC -> revoke(sender, revoke);
            case Decide decide -> decide(sender, decide);
            case Manage manage when sender.admin() -> manage(connection, sender, manage);
            case Chat chat when connection.chat && !(chat.frame() instanceof ChatFrame.FromServer) -> chat(connection, sender, chat.frame());
            case Exchange exchange -> exchange(sender, exchange);
            case Leave ignored when sender.role() == Role.MAC -> leave(connection, sender);
            case DeleteAccount ignored when sender.role() == Role.MAC -> deleteAccount(connection, sender);
            case Asleep ignored when sender.role() == Role.MAC -> asleep(connection, sender);
            case Key key -> key(sender, key);
            case PushToken token when sender.role() == Role.PHONE -> devices.savePushToken(sender.id(), token);
            case ActivityToken token when sender.role() == Role.PHONE -> devices.saveActivityToken(sender.id(), token);
            case ActivityEnded ended when sender.role() == Role.PHONE -> devices.endActivity(sender.id(), ended.activityId());
            case ActivityUpdate update when sender.role() == Role.MAC -> activity(sender, update);
            case Envelope envelope when verdict == Limits.Verdict.OVER ->
                    send(connection, envelope.wake() == Wake.ALERT ? new PushFailed(envelope.id()) : new Full(envelope.id()));
            case Envelope envelope -> envelope(connection, sender, envelope);
            case Received received -> received(sender, received);
            default -> throw new Refused(CloseCode.BAD_FRAME);
        }
    }

    private void member(Admitted mac, Member member)
    {
        ServerMember note;
        try {
            note = ServerMember.open(member.signed(), mac.key());
        }
        catch (IllegalArgumentException invalid) {
            throw new Refused(CloseCode.BAD_FRAME);
        }
        if (!note.macId().equals(mac.id()) || note.expiresAt() <= clock.millis()) {
            throw new Refused(CloseCode.BAD_FRAME);
        }
        // A note for a phone someone removed from the Mac's account is dropped; the Mac hears of the removal with its account.
        if (devices.saveMember(note, member.signed())) {
            share();
        }
    }

    private void revoke(Admitted mac, Revoke revoke)
    {
        devices.revoke(mac.id(), revoke.phoneId());
        sweep();
        share();
    }

    /** Approve or decline a device asking to join the sender's account, or remove a device; one it may not answer changes nothing. */
    private void decide(Admitted sender, Decide decide)
    {
        switch (decide.choice()) {
            case APPROVE -> devices.approve(sender, decide.deviceId(), decide.entry().orElseThrow());
            case DECLINE -> devices.decline(sender, decide.deviceId());
            case REMOVE -> {
                devices.remove(sender, decide.deviceId());
                sweep();
            }
        }
        Optional.ofNullable(asking.get(decide.deviceId())).ifPresent(this::settle);
        share();
    }

    /** An admin invites someone, cancels an invite, makes someone an admin or a member, or removes them. */
    private void manage(Connection connection, Admitted admin, Manage manage)
    {
        switch (manage.action()) {
            case INVITE -> devices.invite(devices.email(admin.accountId()), manage.email(), manage.github()).ifPresent(invited -> send(connection, invited));
            case UNINVITE -> devices.uninvite(manage.email());
            case GITHUB -> devices.setGitHub(manage.email(), manage.github().orElseThrow());
            case ADMIN -> devices.setAdmin(manage.email(), true);
            case MEMBER -> devices.setAdmin(manage.email(), false);
            case REMOVE -> {
                devices.removePerson(manage.email());
                sweep();
            }
        }
        share();
    }

    /**
     * The device hears its answers, every chat device of each person concerned hears what changed for them, and each new message
     * goes to its recipient's phones that aren't connected, as a push.
     */
    private void chat(Connection connection, Admitted sender, ChatFrame frame)
    {
        Chats.Handled handled;
        synchronized (chatLock) {
            handled = chats.handle(sender.accountId(), frame);
        }
        if (frame instanceof ChatFrame.Send) {
            counts.message(sender.accountId());
        }
        handled.answers().forEach(answer -> send(connection, new Chat(answer)));
        for (Chats.Tell tell : handled.tells()) {
            admitted.values().stream()
                    .filter(to -> to.chat && to.device.accountId().equals(tell.accountId()))
                    .forEach(to -> send(to, new Chat(tell.frame())));
        }
        handled.alerts().forEach(alert -> chatPush(sender, alert));
        if (handled.stateChanged()) {
            share();
        }
    }

    /** A plain push, which the phone shows as it comes; one the phone's chat is connected for would only repeat what it heard. */
    private void chatPush(Admitted sender, Chats.Alert alert)
    {
        devices.account(alert.accountId()).stream()
                .flatMap(account -> account.devices().stream())
                .filter(device -> device.kind() == Account.Device.Kind.PHONE && Optional.ofNullable(admitted.get(device.deviceId())).filter(to -> to.chat).isEmpty())
                .forEach(phone -> devices.pushToken(phone.deviceId()).filter(token -> limits.mayPush(sender)).ifPresent(token -> {
                    counts.push(sender.accountId());
                    pushes.chat(phone.deviceId(), token, alert).exceptionally(failed -> false);
                }));
    }

    /** A document for a device waiting to join the sender's account, or for another device of that account. */
    private void exchange(Admitted sender, Exchange exchange)
    {
        Connection waiting = asking.get(exchange.deviceId());
        if (waiting != null) {
            if (devices.askingFor(exchange.deviceId()).filter(sender.accountId()::equals).isPresent()) {
                send(waiting, new Exchange(sender.id(), exchange.document()));
            }
            return;
        }
        Connection to = admitted.get(exchange.deviceId());
        if (to != null && to.device.accountId().equals(sender.accountId())) {
            send(to, new Exchange(sender.id(), exchange.document()));
        }
    }

    private void leave(Connection connection, Admitted mac)
    {
        devices.leave(mac.id());
        close(connection, CloseReason.CloseCodes.NORMAL_CLOSURE);
        sweep();
        share();
    }

    /** Everything kept about the person goes. This Mac hears so, and their other devices are cut off. */
    private void deleteAccount(Connection connection, Admitted mac)
    {
        if (!devices.email(mac.accountId()).map(devices::removePerson).orElse(false)) {
            return;
        }
        send(connection, new AccountDeleted());
        close(connection, CloseReason.CloseCodes.NORMAL_CLOSURE);
        sweep();
        share();
    }

    /** The Mac closes its connection next; its phones hear it's asleep now rather than away once that closes. */
    private void asleep(Connection connection, Admitted mac)
    {
        synchronized (presenceLock) {
            if (admitted.get(mac.id()) == connection) {
                present(mac.id(), Presence.State.ASLEEP);
            }
        }
    }

    private Presence presence(UUID id)
    {
        return presences.find(id).orElseGet(() -> new Presence(id, Presence.State.AWAY, startedAt));
    }

    /** Where a device is from now on, which its connected peers hear; callers hold {@link #presenceLock}. */
    private void present(UUID id, Presence.State state)
    {
        // ponytail: sends to the peers while holding the one lock, so a slow peer holds up others' changes; fine for a personal or
        // team server, per-device locks if it serves many people.
        Presence presence = new Presence(id, state, clock.millis());
        presences.save(presence);
        for (UUID peer : devices.peers(id)) {
            Optional.ofNullable(admitted.get(peer)).ifPresent(connection -> send(connection, presence));
        }
    }

    private void key(Admitted sender, Key key)
    {
        SealingKey note;
        try {
            note = SealingKey.open(key.signed(), sender.key());
        }
        catch (IllegalArgumentException invalid) {
            throw new Refused(CloseCode.BAD_FRAME);
        }
        if (!note.deviceId().equals(sender.id()) || note.expiresAt() <= clock.millis()) {
            throw new Refused(CloseCode.BAD_FRAME);
        }
        devices.saveSealingKey(note, key.signed());
        for (UUID peer : devices.peers(sender.id())) {
            Optional.ofNullable(admitted.get(peer)).ifPresent(connection -> send(connection, key));
        }
    }

    private void envelope(Connection connection, Admitted sender, Envelope envelope)
    {
        if (!envelope.from().equals(sender.id()) || envelope.expiresAt() <= clock.millis()) {
            throw new Refused(CloseCode.BAD_FRAME);
        }
        // Only to the sender's own devices: a Mac's phones, or the Macs that let a phone in.
        if (!devices.peers(sender.id()).contains(envelope.to())) {
            return;
        }
        if (envelope.wake() == Wake.ALERT) {
            if (!limits.mayPush(sender)) {
                send(connection, new PushFailed(envelope.id()));
                return;
            }
            counts.push(sender.accountId());
            push(connection, envelope);
            return;
        }
        counts.message(sender.accountId());
        synchronized (mailLock(envelope.to())) {
            Delivery known = deliveries.get(envelope.id());
            if (known != null) {
                // Kept once; a resend only hears that the server has it.
                if (known.from().equals(sender.id())) {
                    send(connection, new Taken(envelope.id()));
                }
                return;
            }
            if (!(betweenComputers(sender, envelope.to()) ? calls : mailboxes).keep(envelope, clock.millis())) {
                send(connection, new Full(envelope.id()));
                return;
            }
            deliveries.put(envelope.id(), new Delivery(sender.id(), envelope.to()));
            Connection recipient = admitted.get(envelope.to());
            if (recipient != null && recipient.caughtUp) {
                send(recipient, envelope);
            }
        }
        send(connection, new Taken(envelope.id()));
    }

    /** An alert isn't kept: Apple's push is its delivery, and its sender falls back to iCloud when there's none. */
    private void push(Connection sender, Envelope envelope)
    {
        devices.pushToken(envelope.to())
                .map(token -> pushes.alert(token, envelope))
                .orElse(completedFuture(false))
                .exceptionally(failed -> false)
                .thenAccept(pushed -> send(sender, pushed ? new Pushed(envelope.id()) : new PushFailed(envelope.id())));
    }

    /**
     * A Live Activity's state goes to Apple only from a Mac the activity's phone is let in by, and only as that phone's. Which task it
     * follows is sealed between the two, so the server can't check that. Nothing goes back to the Mac: the next update replaces a
     * lost one. Once an end is pushed, the token is forgotten.
     */
    private void activity(Admitted mac, ActivityUpdate update)
    {
        devices.activityToken(update.activityId())
                .filter(push -> push.phoneId().equals(update.phoneId()) && devices.peers(mac.id()).contains(push.phoneId()))
                .filter(push -> limits.mayPush(mac))
                .ifPresent(push -> {
                    counts.push(mac.accountId());
                    pushes.activity(push.token(), update)
                            .exceptionally(failed -> false)
                            .thenAccept(pushed -> {
                                if (update.state().phase().ends()) {
                                    devices.endActivity(push.phoneId(), update.activityId());
                                }
                            });
                });
    }

    private void received(Admitted recipient, Received received)
    {
        // What waited on disk names its sender after a restart too, which the deliveries in memory forget.
        Optional<UUID> from = mailboxes.remove(recipient.id(), received.id()).or(() -> calls.remove(recipient.id(), received.id()))
                .or(() -> Optional.ofNullable(deliveries.get(received.id())).filter(delivery -> delivery.to().equals(recipient.id())).map(Delivery::from));
        from.map(admitted::get).ifPresent(sender -> send(sender, new Delivered(received.id())));
    }

    /** A Mac, task host or client sending to another of them: only backend calls and their answers go that way. */
    private boolean betweenComputers(Admitted sender, UUID to)
    {
        return sender.role() == Role.MAC && Optional.ofNullable(admitted.get(to)).map(connection -> connection.device).or(() -> devices.admitted(to))
                .filter(device -> device.role() == Role.MAC).isPresent();
    }

    /** Cuts off every connection whose device the server no longer lets in. */
    private void sweep()
    {
        for (Connection connection : admitted.values()) {
            if (devices.admitted(connection.device.id()).isEmpty()) {
                cutOff(connection);
            }
        }
    }

    /** A Mac the admin removed hears so before its connection closes; a suspended person's devices hear that by its code. */
    private void cutOff(Connection connection)
    {
        if (devices.suspended(connection.device.id()).isPresent()) {
            close(connection, CloseCode.SUSPENDED);
            return;
        }
        devices.joining(connection.device.id()).map(Joining::request).ifPresent(request -> send(connection, request));
        close(connection, CloseCode.NOT_ADMITTED);
    }

    /** Every connected device hears its account when it changed since it last heard, and an admin's devices the people too. */
    private synchronized void share()
    {
        admitted.values().forEach(this::share);
    }

    /** One device hears its account, and the people for an admin's device, as they stand, unless it heard them so already. */
    private synchronized void share(Connection connection)
    {
        Optional<Admitted> device = devices.admitted(connection.device.id());
        if (device.isEmpty()) {
            return;
        }
        devices.account(device.get().accountId()).ifPresent(account -> {
            String text = text(account);
            if (!text.equals(connection.account)) {
                connection.account = text;
                send(connection, account);
            }
        });
        if (device.get().admin()) {
            People people = devices.people();
            String text = text(people);
            if (!text.equals(connection.people)) {
                connection.people = text;
                send(connection, people);
            }
        }
        // ponytail: every change works out every chat device's whole state again; per-person updates once a server has thousands.
        if (connection.chat) {
            chats.state(device.get().accountId()).map(Chat::new).ifPresent(chat -> {
                String text = text(chat);
                if (!text.equals(connection.chatState)) {
                    connection.chatState = text;
                    send(connection, chat);
                }
            });
        }
    }

    private static ServerFrame read(String text, CloseCode refusal)
    {
        try {
            return MAPPER.readValue(text, ServerFrame.class);
        }
        catch (IOException | IllegalArgumentException invalid) {
            throw new Refused(refusal);
        }
    }

    private static ServerHello parse(byte[] payload)
    {
        try {
            return MAPPER.readValue(payload, ServerHello.class);
        }
        catch (IOException | IllegalArgumentException invalid) {
            throw new Refused(CloseCode.BAD_HELLO);
        }
    }

    private static ServerHello open(SignedPayload signed, ECPublicKey key)
    {
        try {
            return ServerHello.open(signed, key);
        }
        catch (IllegalArgumentException invalid) {
            throw new Refused(CloseCode.BAD_HELLO);
        }
    }

    private static String text(ServerFrame frame)
    {
        try {
            return WRITER.writeValueAsString(frame);
        }
        catch (IOException impossible) {
            throw new UncheckedIOException(impossible);
        }
    }

    /** One send at a time per connection, which the container requires. */
    private static void send(Connection connection, ServerFrame frame)
    {
        try {
            String text = WRITER.writeValueAsString(frame);
            synchronized (connection) {
                connection.session.getBasicRemote().sendText(text);
            }
        }
        catch (IOException | IllegalStateException failed) {
            close(connection, CloseReason.CloseCodes.GOING_AWAY);
        }
    }

    private static void close(Connection connection, CloseCode code)
    {
        close(connection, CloseReason.CloseCodes.getCloseCode(code.code()));
    }

    private static void close(Connection connection, CloseReason.CloseCode code)
    {
        try {
            connection.session.close(new CloseReason(code, ""));
        }
        catch (IOException | IllegalStateException ignored) {
            // The connection is gone either way.
        }
    }
}
