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
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import com.google.common.collect.ListMultimap;
import com.google.common.collect.Maps;
import com.google.common.collect.Sets;
import com.google.common.util.concurrent.MoreExecutors;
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
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.ConnectGitHub;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Decide;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.DeleteAccount;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Delivered;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Envelope;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Exchange;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Full;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.GitHubConnected;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Hello;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.InviteCodes;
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
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.StartOver;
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
import io.github.shiftinglabs.shifting.support.JsonContracts;
import jakarta.websocket.CloseReason;
import jakarta.websocket.Endpoint;
import jakarta.websocket.EndpointConfig;
import jakarta.websocket.MessageHandler;
import jakarta.websocket.PongMessage;
import jakarta.websocket.Session;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.NestedRuntimeException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.security.SecureRandom;
import java.security.interfaces.ECPublicKey;
import java.time.Clock;
import java.time.Duration;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;

import static com.google.common.base.Suppliers.memoize;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableListMultimap.toImmutableListMultimap;
import static com.google.common.collect.ImmutableMap.toImmutableMap;
import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.PROTOCOL;
import static io.github.shiftinglabs.shifting.support.DeviceSignatures.pairingKey;
import static java.util.Objects.requireNonNull;
import static java.util.concurrent.CompletableFuture.completedFuture;
import static java.util.function.Function.identity;

/**
 * Each device's one connection. A new connection gets a challenge and has a few seconds to answer with one signed hello, or,
 * for a Mac the server doesn't know yet, with a setup or an ask; an asking Mac waits on its connection for the admin's answer.
 * Once in, a device sends notes and envelopes. The server passes envelopes only between a Mac and the phones its notes let in,
 * and never opens them. Each one waits in its recipient's mailbox until that confirms it, so a device that connects gets what waited,
 * then {@code caughtUp}, then live envelopes. Each device hears where its peers are, connected, asleep or away, when it's welcomed and
 * whenever that changes. What goes to a device goes out on a queue of its own, so one that reads slowly holds up nobody else, and
 * where people sign in, {@link Limits} say how much each may send.
 */
@Component
public class ServerSocket
        extends Endpoint
{
    public static final int MAX_FRAME_BYTES = 6 * 1024 * 1024;
    /** Where the handshake leaves the address a connection comes from, when the server sits behind its proxy. */
    static final String ADDRESS = "shifting.address";
    private static final int MAX_HELLO_BYTES = 16 * 1024;
    /** A waiting device's text: it passes on only short steps of comparing digits. */
    static final int MAX_WAITING_TEXT = 4 * 1024;
    /** Documents a waiting device may pass on in all: three for each comparison with a device of the account, and it takes part in 30. */
    static final int MAX_WAITING_EXCHANGES = 100;
    /** Connections open at once that haven't said which device they are. After a restart everyone's come together, each done in far less than a second. */
    static final int MOST_STRANGERS = 500;
    /** Characters of unfinished messages one account's devices may have here together: two of the longest. */
    static final int MOST_UNFINISHED = 2 * MAX_FRAME_BYTES;
    /** The same for everyone's: at two bytes each in a buffer half empty, at most half the memory. */
    private static final long MOST_UNFINISHED_IN_ALL = Runtime.getRuntime().maxMemory() / 8;
    private static final int DELIVERIES = 10_000;
    /** Characters that may wait to go out to one device, besides its envelopes, which wait in its mailbox; past them it isn't reading. */
    private static final int MOST_UNSENT = 8 * 1024 * 1024;
    /** How often every connected device is checked though nothing changed, for what runs out by itself, such as a phone's note. It reads all about everyone. */
    private static final Duration FULL_PASS = Duration.ofMinutes(10);
    /** How often what's over is deleted, and what was deleted leaves the disk. */
    private static final Duration TIDY = Duration.ofMinutes(1);
    private static final Executor SENDERS = Executors.newVirtualThreadPerTaskExecutor();
    private static final Logger log = LoggerFactory.getLogger(ServerSocket.class);
    private static final ObjectMapper MAPPER = JsonContracts.mapper();
    /** In ASCII: Linux's Foundation hands a device a frame in pieces, and stops the device's process on a piece that splits a character. */
    private static final ObjectWriter WRITER = MAPPER.writerFor(ServerFrame.class).with(JsonWriteFeature.ESCAPE_NON_ASCII);

    private final RemoteServerProperties properties;
    private final Devices devices;
    private final Chats chats;
    private final Presences presences;
    private final Mailboxes mailboxes;
    private final Pushes pushes;
    private final DailyCounts counts;
    private final Limits limits;
    private final Clock clock;
    /** Chat, for the devices that ask for it; not where anyone may sign up. */
    private final ImmutableList<String> features;
    private final UUID run = UUID.randomUUID();
    private final long startedAt;
    private final SecureRandom random = new SecureRandom();
    private final Map<String, Connection> connections = Maps.newConcurrentMap();
    private final Map<UUID, Connection> admitted = Maps.newConcurrentMap();
    /** Devices waiting on their requests to join, by device ID. */
    private final Map<UUID, Connection> asking = Maps.newConcurrentMap();
    /** Accounts that changed since the last tick, whose devices hear so with the next. */
    private final Set<String> changed = Sets.newConcurrentHashSet();
    /** When every connected device was last checked; 0 for with the next tick. */
    private volatile long passedAt;
    /** When what's over was last deleted; only the tick reads it. */
    private long tidiedAt;
    /** The database's version as the last tick found it. */
    private volatile long version;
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
    /** One per recipient, held while an envelope for it is kept, so one sent twice at once is kept once. ponytail: never dropped, a few bytes a device. */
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
        this.features = properties.anyoneMaySignUp() ? ImmutableList.of() : ImmutableList.of(ChatFrame.FEATURE);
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
        /** Held while the connection says who it is, waits to join or deletes its account, so the tick and its own frames don't cross; never while sending to others. */
        private final Object joining = new Object();
        private volatile long seenAt;
        private volatile long pingedAt;
        private volatile Admitted device;
        /** The devices it may pass envelopes to, and {@link #device}, as the last tick after a change of its account found them. */
        private volatile Set<UUID> peers = ImmutableSet.of();
        private volatile UUID askingFor;
        /** Runs what sends to it, in order; only {@link #send}, {@link #close} and its mailbox's envelopes go through here. */
        private final Executor outgoing = MoreExecutors.newSequentialExecutor(SENDERS);
        /** The characters waiting in {@link #outgoing}. */
        private final AtomicLong unsent = new AtomicLong();
        /** It's closing: nothing more is read from it or sent to it. */
        private volatile boolean closing;
        /** The position of the last envelope it was sent, or -1 until it may have any; touched only in {@link #outgoing}. */
        private long mailed = -1;
        /** The pieces of a message still coming in, and since when; 0 with none. */
        private volatile StringBuilder gathered = new StringBuilder();
        private volatile long gatheringSince;
        /** Documents it passed on while waiting. */
        private final AtomicInteger exchanges = new AtomicInteger();
        /** Phones whose pairing this Mac said ended: a note for one after that is from a new pairing. */
        private final Set<UUID> unpaired = Sets.newConcurrentHashSet();
        /** Its hello listed chat, so it hears its person's chat. */
        private volatile boolean chat;
        /** What it last asked to catch up on in chat, which takes the place of what it asked before. */
        private volatile CatchingUp catchingUp;
        /** Its account, for an admin's device the people, and its person's chat, as it last heard them, so it hears only changes. */
        private final Map<Class<?>, String> heard = new HashMap<>();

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

    /** The chats a device still has to hear as they stand, and the change it holds of each; {@code asked} when it waits to hear that those were all. */
    private record CatchingUp(Iterator<UUID> left, Map<UUID, Long> seen, boolean asked) {}

    /** Whether a connection from this address may open. Asked before it does: an open one costs memory until its other side has answered the close. */
    boolean mayOpen(Optional<String> address)
    {
        return connections.values().stream().filter(connection -> connection.device == null && connection.askingFor == null).count() < MOST_STRANGERS &&
                limits.mayConnect(address);
    }

    @Override
    public void onOpen(Session session, EndpointConfig config)
    {
        byte[] nonce = new byte[32];
        random.nextBytes(nonce);
        Connection connection = new Connection(session, nonce, clock.millis(), Optional.ofNullable((String) session.getUserProperties().get(ADDRESS)));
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
        int unfinished = connection.gathered.length();
        connection.gathered = new StringBuilder();
        if (connection.device != null) {
            if (unfinished > 0) {
                limits.sent(connection.device, unfinished);
            }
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

    /** Puts a message together from its pieces. One longer than any the connection may send closes it, as does a long one there's no room for now. */
    private void gather(Connection connection, String piece, boolean last)
    {
        if (connection.closing) {
            return;
        }
        int length = connection.gathered.length() + piece.length();
        if (length > (connection.device == null ? MAX_HELLO_BYTES : MAX_FRAME_BYTES)) {
            close(connection, CloseReason.CloseCodes.TOO_BIG);
            return;
        }
        if (length > MAX_HELLO_BYTES && !roomFor(connection, piece.length())) {
            close(connection, CloseReason.CloseCodes.TRY_AGAIN_LATER);
            return;
        }
        if (last && connection.gathered.isEmpty()) {
            receive(connection, piece);
            return;
        }
        if (connection.gathered.isEmpty()) {
            connection.gatheringSince = clock.millis();
        }
        connection.gathered.append(piece);
        if (last) {
            String text = connection.gathered.toString();
            connection.gathered = new StringBuilder();
            connection.gatheringSince = 0;
            receive(connection, text);
        }
    }

    /** Whether so much more of an unfinished message fits: each waits whole in memory, so an account has its share, and everyone's have theirs. */
    private boolean roomFor(Connection connection, int more)
    {
        String account = connection.device.accountId();
        long ofAccount = more;
        long inAll = more;
        for (Connection other : admitted.values()) {
            int unfinished = other.gathered.length();
            inAll += unfinished;
            if (other.device.accountId().equals(account)) {
                ofAccount += unfinished;
            }
        }
        return ofAccount <= MOST_UNFINISHED && inAll <= MOST_UNFINISHED_IN_ALL;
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
     * Closes connections that never said hello in time, went silent or never finish a message, and pings the rest. Then the devices of
     * each account that changed hear so, however often it changed; after a command changed anything, and every {@link #FULL_PASS},
     * everyone's do.
     */
    @Scheduled(fixedDelayString = "${shifting.server.tick:250}")
    public void tick()
    {
        long now = clock.millis();
        for (Connection connection : connections.values()) {
            if (connection.closing) {
                continue;
            }
            if (connection.device == null && connection.askingFor == null) {
                if (now - connection.openedAt > properties.helloTimeout().toMillis()) {
                    close(connection, CloseCode.BAD_HELLO);
                }
            }
            else if (now - connection.seenAt > properties.silenceLimit().toMillis() ||
                    connection.gatheringSince != 0 && now - connection.gatheringSince > properties.silenceLimit().toMillis()) {
                close(connection, CloseReason.CloseCodes.GOING_AWAY);
            }
            else if (now - connection.pingedAt >= properties.pingInterval().toMillis()) {
                connection.pingedAt = now;
                SENDERS.execute(() -> ping(connection));
            }
        }
        long current = devices.version();
        if (current != version || Math.abs(now - passedAt) >= FULL_PASS.toMillis()) {
            version = current;
            passedAt = now;
            changed.clear();
            asking.values().forEach(connection -> orClose(connection, () -> settle(connection)));
            refresh(device -> true);
        }
        Set<String> accounts = ImmutableSet.copyOf(changed);
        if (!accounts.isEmpty()) {
            changed.removeAll(accounts);
            // An admin's device shows everyone's changes: at once where admins invite the people, with the next pass where anyone may sign up.
            refresh(device -> accounts.contains(device.accountId()) || device.admin() && !properties.anyoneMaySignUp());
        }
        if (Math.abs(now - tidiedAt) >= TIDY.toMillis()) {
            tidiedAt = now;
            devices.tidy();
            mailboxes.tidy(now);
            synchronized (chatLock) {
                chats.tidy();
            }
            devices.emptyLog();
        }
    }

    private Object mailLock(UUID recipient)
    {
        return mailLocks.computeIfAbsent(recipient, ignored -> new Object());
    }

    private void hello(Connection connection, String text)
    {
        switch (read(text, CloseCode.BAD_HELLO)) {
            case Hello hello -> admit(connection, greet(connection, hello.signed()));
            case Check check -> checkCode(connection, check);
            case Join join -> {
                Admitted joined = join(connection, join);
                // An account started again leaves its old devices behind.
                changed.add(joined.accountId());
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
        Set<UUID> peers = devices.peers(device.id());
        connection.peers = peers;
        Connection previous;
        synchronized (presenceLock) {
            List<Presence> where = peers.stream().map(this::presence).collect(toImmutableList());
            send(connection, new Welcome(PROTOCOL, features, run, devices.sealingKeys(peers), where, device.admin()));
            // Only now can other threads find it, so nothing, such as its account's changes, reaches it before its Welcome.
            previous = admitted.put(device.id(), connection);
            present(device.id(), Presence.State.CONNECTED);
        }
        // Its account before what waited, so it knows its devices when their envelopes come.
        refresh(connection, devices::account, devices::people);
        if (previous != null && previous != connection) {
            close(previous, CloseCode.CONNECTED_ELSEWHERE);
        }
        connection.outgoing.execute(() -> {
            connection.mailed = 0;
            catchUp(connection);
        });
        counts.connected(device.id());
        log.info("{} {} connected", device.role(), device.id());
    }

    private Admitted greet(Connection connection, SignedPayload signed)
    {
        // Which device it claims to be decides the key its signature must check against.
        UUID claimed = parse(signed.payload()).deviceId();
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
        known(connection, claimed);
        return device.get();
    }

    /** This connection proved which device it is. One the server knows counts against that device's limits, no more against its address's. */
    private void known(Connection connection, UUID deviceId)
    {
        if (!limits.known(deviceId, connection.address)) {
            throw new Refused(CloseReason.CloseCodes.TRY_AGAIN_LATER);
        }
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
        Admitted joined = devices.join(hello.deviceId(), join.publicKey(), join.code(), join.name(), join.kind()).orElseThrow(() -> new Refused(CloseCode.NOT_ADMITTED));
        known(connection, joined.id());
        return joined;
    }

    private void ask(Connection connection, Ask ask)
    {
        ServerHello hello = open(ask.hello(), pairingKey(ask.publicKey()));
        check(connection, hello);
        Optional<Admitted> known = devices.admitted(hello.deviceId());
        if (known.isPresent()) {
            // A device approved while it wasn't connected.
            if (known.get().role() == Role.MAC && Arrays.equals(known.get().key().getEncoded(), ask.publicKey())) {
                known(connection, hello.deviceId());
                admit(connection, known.get());
                return;
            }
            throw new Refused(CloseCode.NOT_ADMITTED);
        }
        // Another key can't take over a device's request.
        if (devices.joining(hello.deviceId()).filter(joining -> !Arrays.equals(joining.key().getEncoded(), ask.publicKey())).isPresent()) {
            throw new Refused(CloseCode.NOT_ADMITTED);
        }
        // Where people sign in, only someone who hasn't just signed in with the email is turned away.
        Request request = devices.ask(hello.deviceId(), ask.publicKey(), ask.email(), ask.name(), ask.kind(), ask.again(), connection.address, ask.code())
                .orElseThrow(() -> new Refused(properties.peopleSignIn() ? CloseCode.NOT_ADMITTED : CloseCode.TOO_MANY_REQUESTS));
        send(connection, request);
        if (request.state() != Request.State.WAITING) {
            throw new Refused(CloseCode.NOT_ADMITTED);
        }
        known(connection, hello.deviceId());
        connection.askingFor = hello.deviceId();
        Connection previous = asking.put(hello.deviceId(), connection);
        if (previous != null && previous != connection) {
            close(previous, CloseCode.CONNECTED_ELSEWHERE);
        }
        devices.askingFor(hello.deviceId()).ifPresent(changed::add);
        // It may have been answered just before others could find it here.
        settle(connection);
    }

    /** A waiting device may only stop asking, start the account over, or pass a few documents to devices of the account it asks to join. */
    private void waiting(Connection connection, String text)
    {
        if (text.length() > MAX_WAITING_TEXT) {
            throw new Refused(CloseCode.BAD_FRAME);
        }
        switch (read(text, CloseCode.BAD_FRAME)) {
            case Leave ignored -> {
                Optional<String> asked = devices.askingFor(connection.askingFor);
                devices.leave(connection.askingFor);
                close(connection, CloseReason.CloseCodes.NORMAL_CLOSURE);
                asked.ifPresent(changed::add);
            }
            // One that may not start it over goes on waiting.
            case StartOver ignored -> devices.startOver(connection.askingFor).ifPresent(account -> {
                changed.add(account);
                settle(connection);
            });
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
            // Its request first: read after, one approved in between would look neither let in nor waiting.
            Optional<Request> request = devices.joining(macId).map(Joining::request);
            Optional<Admitted> approved = devices.admitted(macId);
            if (approved.isPresent()) {
                admit(connection, approved.get());
            }
            else if (request.isEmpty() || request.get().state() != Request.State.WAITING) {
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
        connection.chat = features.contains(ChatFrame.FEATURE) && hello.features().contains(ChatFrame.FEATURE);
    }

    private void frame(Connection connection, String text)
    {
        // Counted before anything is read, so a flood costs the others as little as it can.
        Limits.Verdict verdict = limits.sent(connection.device, text.length());
        if (verdict == Limits.Verdict.PAUSED) {
            throw new Refused(CloseReason.CloseCodes.TRY_AGAIN_LATER);
        }
        ServerFrame frame = read(text, CloseCode.BAD_FRAME);
        // A device removed meanwhile is cut off at its next frame; one that stays acts as its account stands now. Envelopes and their
        // receipts, nearly all that comes, go by what the last tick found instead, as asking the database for each costs most of what
        // passing one on does: they change nothing here, and their recipient trusts only what it can open.
        if (!(frame instanceof Envelope || frame instanceof Received)) {
            Optional<Admitted> current = devices.admitted(connection.device.id());
            if (current.isEmpty()) {
                cutOff(connection);
                return;
            }
            connection.device = current.get();
            // Each of the rest changes what's kept about the person, but for these, of which two have limits of their own.
            if (!(frame instanceof Chat || frame instanceof ActivityUpdate || frame instanceof Exchange) && !limits.mayChange(connection.device)) {
                throw new Refused(CloseReason.CloseCodes.TRY_AGAIN_LATER);
            }
        }
        Admitted sender = connection.device;
        switch (frame) {
            case Member member when sender.role() == Role.MAC -> member(connection, sender, member);
            case Revoke revoke when sender.role() == Role.MAC -> revoke(connection, sender, revoke);
            case Decide decide -> decide(sender, decide);
            case Manage manage when sender.admin() -> manage(connection, sender, manage);
            case InviteCodes codes when sender.admin() -> inviteCodes(sender, codes);
            case Chat chat when connection.chat && !(chat.frame() instanceof ChatFrame.FromServer) ->
                    chat(connection, sender, chat.frame(), verdict == Limits.Verdict.FINE && limits.mayChat(sender.accountId(), chat.frame(), text.length()));
            case Exchange exchange -> exchange(sender, exchange);
            case ConnectGitHub connect when sender.role() == Role.MAC -> connectGitHub(connection, sender, connect);
            case Leave ignored when sender.role() == Role.MAC -> leave(connection, sender);
            // Another device let it in just before it could start over.
            case StartOver ignored -> {}
            case DeleteAccount ignored when sender.role() == Role.MAC -> deleteAccount(connection, sender);
            case Asleep ignored when sender.role() == Role.MAC -> asleep(connection, sender);
            case Key key -> key(sender, key);
            case PushToken token when sender.role() == Role.PHONE -> devices.savePushToken(sender.id(), token, connection.chat);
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

    private void member(Connection connection, Admitted mac, Member member)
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
        // A note for a phone removed from the Mac's account is dropped; the Mac hears of the removal with its account.
        if (devices.saveMember(note, member.signed(), connection.unpaired.contains(note.phoneId()))) {
            changed.add(mac.accountId());
        }
    }

    private void revoke(Connection connection, Admitted mac, Revoke revoke)
    {
        if (connection.unpaired.size() < Devices.MOST_REMOVED) {
            connection.unpaired.add(revoke.phoneId());
        }
        devices.revoke(mac.id(), revoke.phoneId());
        changed.add(mac.accountId());
    }

    /** Approve or decline a device asking to join the sender's account, or remove a device; one it may not answer changes nothing. */
    private void decide(Admitted sender, Decide decide)
    {
        switch (decide.choice()) {
            case APPROVE -> devices.approve(sender, decide.deviceId(), decide.entry().orElseThrow());
            case DECLINE -> devices.decline(sender, decide.deviceId());
            case REMOVE -> {
                devices.remove(sender, decide.deviceId());
                if (sender.admin()) {
                    // It may have been someone else's.
                    passedAt = 0;
                }
            }
        }
        Optional.ofNullable(asking.get(decide.deviceId())).ifPresent(this::settle);
        changed.add(sender.accountId());
    }

    /** A Mac's person is whom GitHub named: its account says so before the answer does, so it can turn chat on right then. */
    private void connectGitHub(Connection connection, Admitted mac, ConnectGitHub connect)
    {
        GitHubConnected answer = devices.connect(mac, connect);
        changed.add(mac.accountId());
        refresh(connection, devices::account, devices::people);
        send(connection, answer);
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
            case REMOVE -> removePerson(manage.email());
        }
        passedAt = 0;
    }

    /** An admin makes invite codes, says they copied one, or deletes one; every admin's device then hears how the codes stand. */
    private void inviteCodes(Admitted admin, InviteCodes codes)
    {
        switch (codes.action()) {
            case MAKE -> devices.makeInviteCodes(codes.count().orElseThrow(), Optional.of(admin.accountId()));
            case COPIED -> devices.inviteCodeCopied(codes.code().orElseThrow());
            case DELETE -> devices.deleteInviteCode(codes.code().orElseThrow());
        }
        changed.add(admin.accountId());
    }

    /**
     * The device hears its answers, every chat device of each person concerned hears what changed for them, and each new message
     * goes to its recipient's phones that have chat on and aren't connected, as a push. Past its person's limits a frame is dropped,
     * and its device shows a message as not sent; only what it catches up on it would wait for, so it comes back for that.
     */
    private void chat(Connection connection, Admitted sender, ChatFrame frame, boolean within)
    {
        String accountId = sender.accountId();
        Chats.Handled handled;
        if (frame instanceof ChatFrame.CatchUp asked) {
            if (!within) {
                throw new Refused(CloseReason.CloseCodes.TRY_AGAIN_LATER);
            }
            // With chat on, someone meets who invited them, or whom they did, and then catches up on that too.
            synchronized (chatLock) {
                handled = chats.meet(accountId);
            }
            told(sender, 0, handled);
            Map<UUID, Long> seen = asked.seen().stream().collect(toImmutableMap(ChatFrame.CatchUp.Seen::conversation, ChatFrame.CatchUp.Seen::change, Math::max));
            chats.toCatchUp(accountId).ifPresent(ids -> {
                CatchingUp all = new CatchingUp(ids.iterator(), seen, true);
                connection.catchingUp = all;
                connection.outgoing.execute(() -> catchUp(connection, all));
            });
            return;
        }
        if (!within) {
            return;
        }
        synchronized (chatLock) {
            handled = chats.handle(accountId, frame);
        }
        if (frame instanceof ChatFrame.Send) {
            counts.message(accountId);
        }
        long answered = 0;
        for (ChatFrame answer : handled.answers()) {
            String text = text(new Chat(answer));
            send(connection, text);
            answered += text.length();
        }
        told(sender, answered, handled);
    }

    /** Everyone a person's chat concerns hears it, on their phones too; it counts as theirs, with the characters that went to their own device. */
    private void told(Admitted sender, long answered, Chats.Handled handled)
    {
        String accountId = sender.accountId();
        limits.toldInChat(accountId, answered + tell(handled));
        handled.alerts().stream().filter(alert -> limits.mayRing(accountId, alert.accountId())).forEach(alert -> chatPush(sender, alert));
    }

    /** Every connected chat device of the people concerned hears it; returns how many characters that sends. */
    private long tell(Chats.Handled handled)
    {
        changed.addAll(handled.changed());
        if (handled.tells().isEmpty() && handled.brings().isEmpty()) {
            return 0;
        }
        ListMultimap<String, Connection> chatting = admitted.values().stream()
                .filter(connection -> connection.chat)
                .collect(toImmutableListMultimap(connection -> connection.device.accountId(), identity()));
        // A whole group hears the same, written once.
        Map<ChatFrame, String> texts = new IdentityHashMap<>();
        long told = 0;
        for (Chats.Tell tell : handled.tells()) {
            for (Connection to : chatting.get(tell.accountId())) {
                String text = texts.computeIfAbsent(tell.frame(), frame -> text(new Chat(frame)));
                send(to, text);
                told += text.length();
            }
        }
        handled.brings().asMap().forEach((accountId, ids) ->
                chatting.get(accountId).forEach(to -> to.outgoing.execute(() -> catchUp(to, new CatchingUp(ids.iterator(), ImmutableMap.of(), false)))));
        return told;
    }

    /**
     * Sends a device the next chat as it stands, on its own queue, so each is read only once the one before has gone out: however many
     * its person is in and however long what others wrote there, no more is in memory, and everyone else's turn comes in between.
     */
    private void catchUp(Connection connection, CatchingUp chats)
    {
        if (connection.closing || chats.asked() && connection.catchingUp != chats) {
            return;
        }
        if (!chats.left().hasNext()) {
            if (chats.asked()) {
                send(connection, new Chat(new ChatFrame.CaughtUp()));
            }
            return;
        }
        orClose(connection, () -> {
            UUID id = chats.left().next();
            this.chats.catchUp(connection.device.accountId(), id, Optional.ofNullable(chats.seen().get(id)))
                    .forEach(frame -> write(connection, text(new Chat(frame))));
            connection.outgoing.execute(() -> catchUp(connection, chats));
        });
    }

    /** Everything kept about someone goes, and the others' chats hear it. False when there was nobody to take. */
    private boolean removePerson(String email)
    {
        synchronized (chatLock) {
            Optional<Chats.Handled> heard = devices.removePerson(email);
            heard.ifPresent(this::tell);
            return heard.isPresent();
        }
    }

    /** A plain push, which the phone shows as it comes; one the phone's chat is connected for would only repeat what it heard. */
    private void chatPush(Admitted sender, Chats.Alert alert)
    {
        devices.chatPushTokens(alert.accountId()).forEach((phoneId, token) -> {
            Connection phone = admitted.get(phoneId);
            if ((phone == null || !phone.chat) && limits.mayPush(sender)) {
                counts.push(sender.accountId());
                pushes.chat(phoneId, token, alert).exceptionally(failed -> false);
            }
        });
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
        changed.add(mac.accountId());
    }

    /** Everything kept about the person goes. This Mac hears so, before the tick finds it gone, and their other devices are cut off. */
    private void deleteAccount(Connection connection, Admitted mac)
    {
        synchronized (connection.joining) {
            if (!devices.email(mac.accountId()).map(this::removePerson).orElse(false)) {
                return;
            }
            send(connection, new AccountDeleted());
            close(connection, CloseReason.CloseCodes.NORMAL_CLOSURE);
        }
        changed.add(mac.accountId());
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
        // Only to the sender's own devices: a Mac's phones, or the Macs that let a phone in. One let in since the last tick isn't among its peers yet.
        if (!connection.peers.contains(envelope.to()) && !devices.peers(sender.id()).contains(envelope.to())) {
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
            if (!mailboxes.keep(envelope, clock.millis())) {
                send(connection, new Full(envelope.id()));
                return;
            }
            deliveries.put(envelope.id(), new Delivery(sender.id(), envelope.to()));
        }
        // Before the recipient has it, so its sender never hears it was delivered first.
        send(connection, new Taken(envelope.id()));
        Optional.ofNullable(admitted.get(envelope.to())).ifPresent(recipient -> recipient.outgoing.execute(() -> mail(recipient)));
    }

    /** Sends a device all that waits for it, reading each envelope only once the one before has gone out, then that it's caught up. */
    private void catchUp(Connection connection)
    {
        if (mail(connection)) {
            connection.outgoing.execute(() -> catchUp(connection));
            return;
        }
        send(connection, new CaughtUp());
    }

    /**
     * Sends a device the next envelope waiting in its mailbox, on its own queue. So however slowly it reads, only one of them is in
     * memory; false when there's none, or before it may have any.
     */
    private boolean mail(Connection connection)
    {
        if (connection.closing || connection.mailed < 0) {
            return false;
        }
        Optional<Mailboxes.Waiting> next;
        try {
            next = mailboxes.next(connection.device.id(), connection.mailed, clock.millis());
        }
        catch (NestedRuntimeException failed) {
            log.warn("A mailbox couldn't be read; its device gets what waits when it's back", failed);
            close(connection, CloseReason.CloseCodes.TRY_AGAIN_LATER);
            return false;
        }
        if (next.isEmpty()) {
            return false;
        }
        String text = text(next.get().envelope());
        if (!limits.mayGet(connection.device, text.length())) {
            close(connection, CloseReason.CloseCodes.TRY_AGAIN_LATER);
            return false;
        }
        connection.mailed = next.get().position();
        write(connection, text);
        return true;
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
        Optional<UUID> from = mailboxes.remove(recipient.id(), received.id())
                .or(() -> Optional.ofNullable(deliveries.get(received.id())).filter(delivery -> delivery.to().equals(recipient.id())).map(Delivery::from));
        from.map(admitted::get).ifPresent(sender -> send(sender, new Delivered(received.id())));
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

    /** Brings these connected devices up to date, reading each account and the people once. */
    private void refresh(Predicate<Admitted> concerned)
    {
        Map<String, Optional<Account>> accounts = new HashMap<>();
        Supplier<People> people = memoize(devices::people);
        for (Connection connection : admitted.values()) {
            if (concerned.test(connection.device)) {
                orClose(connection, () -> refresh(connection, id -> accounts.computeIfAbsent(id, devices::account), people));
            }
        }
    }

    /** One account's trouble is never the others': a connection this fails for is closed, as its device may not be let in any more, and the rest get theirs. */
    private static void orClose(Connection connection, Runnable step)
    {
        try {
            step.run();
        }
        catch (RuntimeException failed) {
            log.warn("{} couldn't hear its changes, so it's cut off: {}", connection.device == null ? connection.askingFor : connection.device.id(), failed.toString());
            close(connection, CloseReason.CloseCodes.TRY_AGAIN_LATER);
        }
    }

    /** Cuts off a device the server no longer lets in; any other hears its account, an admin's device the people too, and its person's chat. */
    private void refresh(Connection connection, Function<String, Optional<Account>> accounts, Supplier<People> people)
    {
        Optional<Admitted> device;
        synchronized (connection.joining) {
            device = devices.admitted(connection.device.id());
            if (device.isEmpty()) {
                cutOff(connection);
                return;
            }
        }
        connection.device = device.get();
        accounts.apply(device.get().accountId()).ifPresent(account -> {
            connection.peers = account.devices().stream().map(Account.Device::deviceId).filter(id -> !id.equals(device.get().id())).collect(toImmutableSet());
            tell(connection, account);
        });
        if (device.get().admin()) {
            tell(connection, people.get());
        }
        if (connection.chat) {
            chats.state(device.get().accountId()).map(Chat::new).ifPresent(chat -> tell(connection, chat));
        }
    }

    /** Sends a device what it hears again and again, such as its account, unless it's as it last heard it. */
    private static void tell(Connection connection, ServerFrame frame)
    {
        String text = text(frame);
        synchronized (connection.heard) {
            if (!text.equals(connection.heard.put(frame.getClass(), text))) {
                send(connection, text);
            }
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

    private static void send(Connection connection, ServerFrame frame)
    {
        send(connection, text(frame));
    }

    /** A frame goes out after those before it, and this never waits for the device. One that has stopped reading is cut off. */
    private static void send(Connection connection, String text)
    {
        if (connection.closing) {
            return;
        }
        if (connection.unsent.addAndGet(text.length()) > MOST_UNSENT) {
            // Not through its queue, which stands still.
            connection.closing = true;
            SENDERS.execute(() -> shut(connection, CloseReason.CloseCodes.TRY_AGAIN_LATER));
            return;
        }
        connection.outgoing.execute(() -> {
            write(connection, text);
            connection.unsent.addAndGet(-text.length());
        });
    }

    /** Waits until the device's network has taken the text, so only its own queue may call this. */
    private static void write(Connection connection, String text)
    {
        try {
            connection.session.getBasicRemote().sendText(text);
        }
        catch (IOException | IllegalStateException failed) {
            close(connection, CloseReason.CloseCodes.GOING_AWAY);
        }
    }

    /** Not through its queue: a ping gets in between the pieces of a long text, so a slow device still answers in time. */
    private static void ping(Connection connection)
    {
        try {
            connection.session.getBasicRemote().sendPing(ByteBuffer.allocate(0));
        }
        catch (IOException | IllegalStateException failed) {
            close(connection, CloseReason.CloseCodes.GOING_AWAY);
        }
    }

    private static void close(Connection connection, CloseCode code)
    {
        close(connection, CloseReason.CloseCodes.getCloseCode(code.code()));
    }

    /** Closes a connection once what was sent to it before has gone out. */
    private static void close(Connection connection, CloseReason.CloseCode code)
    {
        connection.closing = true;
        connection.outgoing.execute(() -> shut(connection, code));
    }

    private static void shut(Connection connection, CloseReason.CloseCode code)
    {
        try {
            connection.session.close(new CloseReason(code, ""));
        }
        catch (IOException | IllegalStateException ignored) {
            // The connection is gone either way.
        }
    }
}
