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
import com.fasterxml.jackson.databind.ObjectWriter;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.Maps;
import io.github.shiftinglabs.shifting.remote.protocol.SealingKey;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.ActivityEnded;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.ActivityToken;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.ActivityUpdate;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Ask;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Asleep;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.CaughtUp;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Challenge;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.CloseCode;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Decide;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Delivered;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Envelope;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Full;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Hello;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Key;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Leave;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Member;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Offer;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Offered;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Pair;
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
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Wake;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Welcome;
import io.github.shiftinglabs.shifting.remote.protocol.ServerHello;
import io.github.shiftinglabs.shifting.remote.protocol.ServerMember;
import io.github.shiftinglabs.shifting.remote.protocol.SignedPayload;
import io.github.shiftinglabs.shifting.remote.server.Devices.Admitted;
import io.github.shiftinglabs.shifting.remote.server.Devices.Joining;
import io.github.shiftinglabs.shifting.remote.server.Devices.Role;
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
 * for a Mac the server doesn't know yet, with a setup or an ask; an asking Mac waits on its connection for the admin's answer. A
 * phone the server doesn't let in yet may pair with a host whose pairing offer is open, passing pairing documents to it alone
 * until the offer ends; the host's note then lets it in.
 * Once in, a device sends notes and envelopes. The server passes envelopes only between a Mac and the phones its notes let in,
 * and never opens them. Each one waits in memory until its recipient confirms it, so a device that connects gets what waited, then
 * {@code caughtUp}, then live envelopes. Each device hears where its peers are, connected, asleep or away, when it's welcomed and
 * whenever that changes.
 */
@Component
public class ServerSocket
        extends Endpoint
{
    public static final int MAX_FRAME_BYTES = 6 * 1024 * 1024;
    /** Where the handshake leaves the address a connection comes from, when the server sits behind its proxy. */
    static final String ADDRESS = "shifting.address";
    private static final int MAX_HELLO_BYTES = 16 * 1024;
    /** A pairing frame's text: its document, base64, and the rest. */
    private static final int MAX_PAIRING_TEXT = 32 * 1024;
    /** Pairing documents one pairing phone may send: five codes, a claim, and room to spare. */
    private static final int MAX_PAIRING_FRAMES = 8;
    private static final int MAX_PAIRING_PHONES = 4;
    /** How far ahead an offer may end: a pairing code lasts five minutes, and clocks differ a little. */
    private static final long MAX_OFFER_MILLIS = 5 * 60_000 + 30_000;
    private static final int DELIVERIES = 10_000;
    private static final Logger log = LoggerFactory.getLogger(ServerSocket.class);
    private static final ObjectMapper MAPPER = JsonContracts.mapper();
    private static final ObjectWriter WRITER = MAPPER.writerFor(ServerFrame.class);

    private final RemoteServerProperties properties;
    private final Devices devices;
    private final Presences presences;
    private final Mailboxes mailboxes;
    private final Pushes pushes;
    private final Clock clock;
    private final UUID run = UUID.randomUUID();
    private final long startedAt;
    private final SecureRandom random = new SecureRandom();
    private final Map<String, Connection> connections = Maps.newConcurrentMap();
    private final Map<UUID, Connection> admitted = Maps.newConcurrentMap();
    /** Macs waiting on their requests to join, by Mac ID. */
    private final Map<UUID, Connection> asking = Maps.newConcurrentMap();
    /** Each host's open pairing offer, by host ID; in memory only, like what waits for a device. */
    private final Map<UUID, Offer> offers = Maps.newConcurrentMap();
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
    /** The roster the admin's Macs have, so they hear only changes. */
    private Roster roster;

    public ServerSocket(RemoteServerProperties properties, Devices devices, Presences presences, Mailboxes mailboxes, Pushes pushes, Clock clock)
    {
        this.properties = requireNonNull(properties, "properties is null");
        this.devices = requireNonNull(devices, "devices is null");
        this.presences = requireNonNull(presences, "presences is null");
        this.mailboxes = requireNonNull(mailboxes, "mailboxes is null");
        this.pushes = requireNonNull(pushes, "pushes is null");
        this.clock = requireNonNull(clock, "clock is null");
        this.startedAt = clock.millis();
    }

    private record Delivery(UUID from, UUID to) {}

    /** A phone not let in yet, pairing with one host, and the pairing documents it sent. */
    private record PairingPhone(UUID phoneId, UUID hostId, AtomicInteger sent) {}

    /** Why a connection is closed; thrown while reading a frame. */
    private static final class Refused
            extends RuntimeException
    {
        private final CloseCode code;

        Refused(CloseCode code)
        {
            super(code.name(), null, false, false);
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
        private volatile PairingPhone pairing;
        /** What waited for it has been sent, so envelopes go to it as they come. */
        private volatile boolean caughtUp;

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
        session.setMaxTextMessageBufferSize(MAX_FRAME_BYTES);
        byte[] nonce = new byte[32];
        random.nextBytes(nonce);
        Connection connection = new Connection(session, nonce, clock.millis(), Optional.ofNullable((String) session.getUserProperties().get(ADDRESS)));
        connections.put(session.getId(), connection);
        session.addMessageHandler(String.class, (MessageHandler.Whole<String>) text -> receive(connection, text));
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

    private void receive(Connection connection, String text)
    {
        connection.seenAt = clock.millis();
        try {
            if (connection.device == null) {
                synchronized (connection.joining) {
                    if (connection.device == null) {
                        if (connection.pairing != null) {
                            pairing(connection, text);
                        }
                        else if (connection.askingFor == null) {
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
     * Closes connections that never said hello in time, went silent, or paired with an offer that ended, and pings the rest; moves
     * waiting Macs on once their requests are answered, from the command line too; and tells the admin's Macs when the roster
     * changes.
     */
    @Scheduled(fixedDelayString = "${shifting.server.tick:1000}")
    public void tick()
    {
        long now = clock.millis();
        offers.values().removeIf(offer -> offer.expiresAt() <= now);
        for (Connection connection : connections.values()) {
            if (connection.device == null && connection.askingFor == null && connection.pairing == null) {
                if (now - connection.openedAt > properties.helloTimeout().toMillis()) {
                    close(connection, CloseCode.BAD_HELLO);
                }
            }
            else if (connection.device == null && connection.pairing != null && !offers.containsKey(connection.pairing.hostId())) {
                close(connection, CloseReason.CloseCodes.NORMAL_CLOSURE);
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
        // ponytail: reads each waiting Mac's request and the roster every tick; fine for a personal or team server.
        asking.values().forEach(this::settle);
        shareRoster(Optional.empty());
        devices.tidy();
        mailboxes.tidy(now);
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
            case Setup setup -> admit(connection, setUp(connection, setup));
            case Ask ask -> ask(connection, ask);
            case Pair pair -> pair(connection, pair);
            default -> throw new Refused(CloseCode.BAD_HELLO);
        }
    }

    /** A phone not let in yet starts pairing with a host whose offer is open, and hears the offer at once. */
    private void pair(Connection connection, Pair pair)
    {
        ServerHello hello = open(pair.hello(), pairingKey(pair.publicKey()));
        check(connection, hello);
        Offer offer = openOffer(pair.hostId()).orElseThrow(() -> new Refused(CloseCode.NOT_ADMITTED));
        if (pairingWith(pair.hostId()).size() >= MAX_PAIRING_PHONES) {
            throw new Refused(CloseCode.TOO_MANY_REQUESTS);
        }
        connection.pairing = new PairingPhone(hello.deviceId(), pair.hostId(), new AtomicInteger());
        send(connection, new Offered(pair.hostId(), offer.document()));
    }

    /** A pairing phone may only pass a few pairing documents to its host, which gets each with the phone's ID. */
    private void pairing(Connection connection, String text)
    {
        PairingPhone phone = connection.pairing;
        if (text.length() > MAX_PAIRING_TEXT || !(read(text, CloseCode.BAD_FRAME) instanceof Pairing pairing)
                || !pairing.deviceId().equals(phone.hostId()) || phone.sent().incrementAndGet() > MAX_PAIRING_FRAMES) {
            throw new Refused(CloseCode.BAD_FRAME);
        }
        Connection host = admitted.get(phone.hostId());
        if (host != null && openOffer(phone.hostId()).isPresent()) {
            send(host, new Pairing(phone.phoneId(), pairing.document()));
        }
    }

    private Optional<Offer> openOffer(UUID hostId)
    {
        return Optional.ofNullable(offers.get(hostId)).filter(offer -> offer.expiresAt() > clock.millis());
    }

    private List<Connection> pairingWith(UUID hostId)
    {
        return connections.values().stream()
                .filter(connection -> connection.device == null && connection.pairing != null && connection.pairing.hostId().equals(hostId))
                .collect(toImmutableList());
    }

    private void admit(Connection connection, Admitted device)
    {
        if (connection.askingFor != null) {
            asking.remove(connection.askingFor, connection);
            connection.askingFor = null;
        }
        connection.device = device;
        Set<UUID> peers = devices.peers(device.id());
        Connection previous;
        synchronized (presenceLock) {
            List<Presence> where = peers.stream().map(this::presence).collect(toImmutableList());
            send(connection, new Welcome(PROTOCOL, ImmutableList.of(), run, devices.sealingKeys(peers), where, device.admin()));
            // Only now can other threads find it, so nothing, such as the roster each tick shares, reaches it before its Welcome.
            previous = admitted.put(device.id(), connection);
            present(device.id(), Presence.State.CONNECTED);
        }
        if (previous != null && previous != connection) {
            close(previous, CloseCode.CONNECTED_ELSEWHERE);
        }
        synchronized (mailLock(device.id())) {
            mailboxes.waiting(device.id(), clock.millis()).forEach(envelope -> send(connection, envelope));
            send(connection, new CaughtUp());
            connection.caughtUp = true;
        }
        if (device.admin()) {
            shareRoster(Optional.of(connection));
        }
        log.info("{} {} connected", device.role(), device.id());
    }

    private Admitted greet(Connection connection, SignedPayload signed)
    {
        // Which device it claims to be decides the key its signature must check against.
        UUID claimed = parse(signed.payload()).deviceId();
        Optional<Admitted> device = devices.admitted(claimed);
        if (device.isEmpty()) {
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

    private Admitted setUp(Connection connection, Setup setup)
    {
        ServerHello hello = open(setup.hello(), pairingKey(setup.publicKey()));
        check(connection, hello);
        return devices.setUp(hello.deviceId(), setup.publicKey(), setup.setupCode(), setup.email(), setup.name())
                .orElseThrow(() -> new Refused(CloseCode.NOT_ADMITTED));
    }

    private void ask(Connection connection, Ask ask)
    {
        ServerHello hello = open(ask.hello(), pairingKey(ask.publicKey()));
        check(connection, hello);
        Optional<Admitted> known = devices.admitted(hello.deviceId());
        if (known.isPresent()) {
            // An approved Mac that wasn't connected when it was let in.
            if (known.get().role() == Role.MAC && Arrays.equals(known.get().key().getEncoded(), ask.publicKey())) {
                admit(connection, known.get());
                return;
            }
            throw new Refused(CloseCode.NOT_ADMITTED);
        }
        // Another key can't take over a Mac's request.
        if (devices.joining(hello.deviceId()).filter(joining -> !Arrays.equals(joining.key().getEncoded(), ask.publicKey())).isPresent()) {
            throw new Refused(CloseCode.NOT_ADMITTED);
        }
        Request request = devices.ask(hello.deviceId(), ask.publicKey(), ask.email(), ask.name(), ask.again(), connection.address)
                .orElseThrow(() -> new Refused(CloseCode.TOO_MANY_REQUESTS));
        send(connection, request);
        if (request.state() != Request.State.WAITING) {
            throw new Refused(CloseCode.NOT_ADMITTED);
        }
        connection.askingFor = hello.deviceId();
        Connection previous = asking.put(hello.deviceId(), connection);
        if (previous != null && previous != connection) {
            close(previous, CloseCode.CONNECTED_ELSEWHERE);
        }
        shareRoster(Optional.empty());
    }

    /** A waiting Mac may only stop asking. */
    private void waiting(Connection connection, String text)
    {
        if (text.length() > MAX_HELLO_BYTES || !(read(text, CloseCode.BAD_FRAME) instanceof Leave)) {
            throw new Refused(CloseCode.BAD_FRAME);
        }
        devices.leave(connection.askingFor);
        close(connection, CloseReason.CloseCodes.NORMAL_CLOSURE);
        shareRoster(Optional.empty());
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
    }

    private void frame(Connection connection, String text)
    {
        Admitted sender = connection.device;
        // A Mac removed or a phone revoked meanwhile is cut off at its next frame.
        if (devices.admitted(sender.id()).isEmpty()) {
            cutOff(connection);
            return;
        }
        switch (read(text, CloseCode.BAD_FRAME)) {
            case Member member when sender.role() == Role.MAC -> member(sender, member);
            case Revoke revoke when sender.role() == Role.MAC -> revoke(sender, revoke);
            case Decide decide when sender.admin() -> decide(sender, decide);
            case Leave ignored when sender.role() == Role.MAC -> leave(connection, sender);
            case Asleep ignored when sender.role() == Role.MAC -> asleep(connection, sender);
            case Key key -> key(sender, key);
            case PushToken token when sender.role() == Role.PHONE -> devices.savePushToken(sender.id(), token);
            case ActivityToken token when sender.role() == Role.PHONE -> devices.saveActivityToken(sender.id(), token);
            case ActivityEnded ended when sender.role() == Role.PHONE -> devices.endActivity(sender.id(), ended.activityId());
            case ActivityUpdate update when sender.role() == Role.MAC -> activity(sender, update);
            case Offer offer when sender.role() == Role.MAC -> offer(sender, offer);
            case Pairing pairing when sender.role() == Role.MAC -> pairingFrom(sender, pairing);
            case Envelope envelope -> envelope(connection, sender, envelope);
            case Received received -> received(sender, received);
            default -> throw new Refused(CloseCode.BAD_FRAME);
        }
    }

    /** A host's offer, opened or replaced; the phones pairing with it hear the new one. */
    private void offer(Admitted host, Offer offer)
    {
        long now = clock.millis();
        if (offer.expiresAt() <= now || offer.expiresAt() > now + MAX_OFFER_MILLIS) {
            throw new Refused(CloseCode.BAD_FRAME);
        }
        offers.put(host.id(), offer);
        pairingWith(host.id()).forEach(phone -> send(phone, new Offered(host.id(), offer.document())));
    }

    /** A host's pairing document for one of the phones pairing with it. */
    private void pairingFrom(Admitted host, Pairing pairing)
    {
        pairingWith(host.id()).stream()
                .filter(phone -> phone.pairing.phoneId().equals(pairing.deviceId()))
                .forEach(phone -> send(phone, new Pairing(host.id(), pairing.document())));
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
        devices.saveMember(note);
    }

    private void revoke(Admitted mac, Revoke revoke)
    {
        devices.revoke(mac.id(), revoke.phoneId());
        sweep();
    }

    private void decide(Admitted admin, Decide decide)
    {
        switch (decide.choice()) {
            case APPROVE -> devices.approve(decide.macId());
            case DECLINE -> devices.decline(decide.macId());
            case REMOVE -> {
                // The admin's own Mac leaves with leave, never by removing itself.
                if (decide.macId().equals(admin.id())) {
                    throw new Refused(CloseCode.BAD_FRAME);
                }
                devices.remove(decide.macId());
                sweep();
            }
        }
        Optional.ofNullable(asking.get(decide.macId())).ifPresent(this::settle);
        shareRoster(Optional.empty());
    }

    private void leave(Connection connection, Admitted mac)
    {
        devices.leave(mac.id());
        close(connection, CloseReason.CloseCodes.NORMAL_CLOSURE);
        sweep();
        shareRoster(Optional.empty());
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
            push(connection, envelope);
            return;
        }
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
                .ifPresent(push -> pushes.activity(push.token(), update)
                        .exceptionally(failed -> false)
                        .thenAccept(pushed -> {
                            if (update.state().phase().ends()) {
                                devices.endActivity(push.phoneId(), update.activityId());
                            }
                        }));
    }

    private void received(Admitted recipient, Received received)
    {
        mailboxes.remove(recipient.id(), received.id());
        Delivery delivery = deliveries.get(received.id());
        if (delivery == null || !delivery.to().equals(recipient.id())) {
            return;
        }
        Connection sender = admitted.get(delivery.from());
        if (sender != null) {
            send(sender, new Delivered(received.id()));
        }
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

    /** A Mac the admin removed hears so before its connection closes. */
    private void cutOff(Connection connection)
    {
        devices.joining(connection.device.id()).map(Joining::request).ifPresent(request -> send(connection, request));
        close(connection, CloseCode.NOT_ADMITTED);
    }

    /** The admin's Macs hear the roster when it changes, and one that just connected hears it as it is. */
    private synchronized void shareRoster(Optional<Connection> connected)
    {
        List<Connection> admins = admitted.values().stream().filter(connection -> connection.device.admin()).collect(toImmutableList());
        if (admins.isEmpty()) {
            return;
        }
        Roster current = devices.roster();
        if (!current.equals(roster)) {
            roster = current;
            admins.forEach(admin -> send(admin, current));
        }
        else {
            connected.ifPresent(admin -> send(admin, current));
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
