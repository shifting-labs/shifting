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
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Away;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Challenge;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.CloseCode;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Delivered;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Envelope;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Hello;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Key;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Member;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Received;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Register;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Revoke;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Taken;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Welcome;
import io.github.shiftinglabs.shifting.remote.protocol.ServerHello;
import io.github.shiftinglabs.shifting.remote.protocol.ServerMember;
import io.github.shiftinglabs.shifting.remote.protocol.SignedPayload;
import io.github.shiftinglabs.shifting.remote.server.Devices.Admitted;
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
import java.time.Clock;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.PROTOCOL;
import static io.github.shiftinglabs.shifting.support.DeviceSignatures.pairingKey;
import static java.util.Objects.requireNonNull;

/**
 * Each device's one connection. A new connection gets a challenge and has a few seconds to answer with one signed hello; after
 * that it sends notes and envelopes. The server passes envelopes on to the recipient's connection and never opens or stores them:
 * a recipient that isn't connected gets nothing, and the sender hears {@code away}.
 */
@Component
public class ServerSocket
        extends Endpoint
{
    public static final int MAX_FRAME_BYTES = 6 * 1024 * 1024;
    private static final int MAX_HELLO_BYTES = 16 * 1024;
    private static final int DELIVERIES = 10_000;
    private static final Logger log = LoggerFactory.getLogger(ServerSocket.class);
    private static final ObjectMapper MAPPER = JsonContracts.mapper();
    private static final ObjectWriter WRITER = MAPPER.writerFor(ServerFrame.class);

    private final RemoteServerProperties properties;
    private final Devices devices;
    private final Clock clock;
    private final UUID run = UUID.randomUUID();
    private final SecureRandom random = new SecureRandom();
    private final Map<String, Connection> connections = Maps.newConcurrentMap();
    private final Map<UUID, Connection> admitted = Maps.newConcurrentMap();
    /** Envelopes passed on, by ID, so a resent one goes once and its recipient's {@code received} reaches its sender. */
    private final Map<UUID, Delivery> deliveries = Collections.synchronizedMap(new LinkedHashMap<>(16, 0.75f, false)
    {
        @Override
        protected boolean removeEldestEntry(Map.Entry<UUID, Delivery> eldest)
        {
            return size() > DELIVERIES;
        }
    });

    public ServerSocket(RemoteServerProperties properties, Devices devices, Clock clock)
    {
        this.properties = requireNonNull(properties, "properties is null");
        this.devices = requireNonNull(devices, "devices is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    private record Delivery(UUID from, UUID to) {}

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
        private volatile long seenAt;
        private volatile long pingedAt;
        private volatile Admitted device;

        Connection(Session session, byte[] nonce, long now)
        {
            this.session = session;
            this.nonce = nonce;
            this.openedAt = now;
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
        Connection connection = new Connection(session, nonce, clock.millis());
        connections.put(session.getId(), connection);
        session.addMessageHandler(String.class, (MessageHandler.Whole<String>) text -> receive(connection, text));
        session.addMessageHandler(PongMessage.class, (MessageHandler.Whole<PongMessage>) pong -> connection.seenAt = clock.millis());
        send(connection, new Challenge(nonce));
    }

    @Override
    public void onClose(Session session, CloseReason reason)
    {
        Connection connection = connections.remove(session.getId());
        if (connection != null && connection.device != null) {
            admitted.remove(connection.device.id(), connection);
        }
    }

    private void receive(Connection connection, String text)
    {
        connection.seenAt = clock.millis();
        try {
            if (connection.device == null) {
                hello(connection, text);
            }
            else {
                frame(connection, text);
            }
        }
        catch (Refused refused) {
            close(connection, refused.code);
        }
    }

    /** Closes connections that never said hello in time or went silent, and pings the rest. */
    @Scheduled(fixedDelayString = "${shifting.server.tick:1000}")
    public void tick()
    {
        long now = clock.millis();
        for (Connection connection : connections.values()) {
            if (connection.device == null) {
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
    }

    private void hello(Connection connection, String text)
    {
        if (text.length() > MAX_HELLO_BYTES) {
            throw new Refused(CloseCode.BAD_HELLO);
        }
        Admitted device = switch (read(text, CloseCode.BAD_HELLO)) {
            case Hello hello -> greet(connection, hello.signed());
            case Register register -> register(connection, register);
            default -> throw new Refused(CloseCode.BAD_HELLO);
        };
        connection.device = device;
        Connection previous = admitted.put(device.id(), connection);
        if (previous != null && previous != connection) {
            close(previous, CloseCode.CONNECTED_ELSEWHERE);
        }
        send(connection, new Welcome(PROTOCOL, ImmutableList.of(), run, devices.sealingKeys(device.id())));
        log.info("{} {} connected", device.role(), device.id());
    }

    private Admitted greet(Connection connection, SignedPayload signed)
    {
        // Which device it claims to be decides the key its signature must check against.
        UUID claimed = parse(signed.payload()).deviceId();
        Admitted device = devices.admitted(claimed).orElseThrow(() -> new Refused(CloseCode.NOT_ADMITTED));
        check(connection, open(signed, device));
        return device;
    }

    private Admitted register(Connection connection, Register register)
    {
        ServerHello hello;
        try {
            hello = ServerHello.open(register.hello(), pairingKey(register.publicKey()));
        }
        catch (IllegalArgumentException invalid) {
            throw new Refused(CloseCode.BAD_HELLO);
        }
        check(connection, hello);
        Optional<Admitted> known = devices.admitted(hello.deviceId());
        if (known.isPresent()) {
            // A registered Mac connecting again with its own key needs no new code.
            if (known.get().role() == Role.MAC && Arrays.equals(known.get().key().getEncoded(), register.publicKey())) {
                return known.get();
            }
            throw new Refused(CloseCode.NOT_ADMITTED);
        }
        if (!devices.takeInvite(register.invite())) {
            throw new Refused(CloseCode.NOT_ADMITTED);
        }
        devices.register(hello.deviceId(), register.publicKey());
        return devices.admitted(hello.deviceId()).orElseThrow();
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
            throw new Refused(CloseCode.NOT_ADMITTED);
        }
        switch (read(text, CloseCode.BAD_FRAME)) {
            case Member member when sender.role() == Role.MAC -> member(sender, member);
            case Revoke revoke when sender.role() == Role.MAC -> revoke(sender, revoke);
            case Key key -> key(sender, key);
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
        devices.saveMember(note);
    }

    private void revoke(Admitted mac, Revoke revoke)
    {
        devices.revoke(mac.id(), revoke.phoneId());
        Connection phone = admitted.get(revoke.phoneId());
        if (phone != null && devices.admitted(revoke.phoneId()).isEmpty()) {
            close(phone, CloseCode.NOT_ADMITTED);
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
        admitted.forEach((id, peer) -> {
            if (!id.equals(sender.id())) {
                send(peer, key);
            }
        });
    }

    private void envelope(Connection connection, Admitted sender, Envelope envelope)
    {
        if (!envelope.from().equals(sender.id()) || envelope.expiresAt() <= clock.millis()) {
            throw new Refused(CloseCode.BAD_FRAME);
        }
        Delivery known = deliveries.get(envelope.id());
        if (known != null) {
            // Passed on once; a resend only hears that the server has it.
            if (known.from().equals(sender.id())) {
                send(connection, new Taken(envelope.id()));
            }
            return;
        }
        Connection recipient = admitted.get(envelope.to());
        if (recipient == null || devices.admitted(envelope.to()).isEmpty()) {
            send(connection, new Away(envelope.id()));
            return;
        }
        deliveries.put(envelope.id(), new Delivery(sender.id(), envelope.to()));
        send(recipient, envelope);
        send(connection, new Taken(envelope.id()));
    }

    private void received(Admitted recipient, Received received)
    {
        Delivery delivery = deliveries.get(received.id());
        if (delivery == null || !delivery.to().equals(recipient.id())) {
            return;
        }
        Connection sender = admitted.get(delivery.from());
        if (sender != null) {
            send(sender, new Delivered(received.id()));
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

    private static ServerHello open(SignedPayload signed, Admitted device)
    {
        try {
            return ServerHello.open(signed, device.key());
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
