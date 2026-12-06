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
import io.github.shiftinglabs.shifting.remote.protocol.SealingKey;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Challenge;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Envelope;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Hello;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Key;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Member;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Register;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Welcome;
import io.github.shiftinglabs.shifting.remote.protocol.ServerHello;
import io.github.shiftinglabs.shifting.remote.protocol.ServerMember;
import io.github.shiftinglabs.shifting.remote.protocol.SignedPayload;
import io.github.shiftinglabs.shifting.support.JsonContracts;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.security.spec.ECGenParameterSpec;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static java.nio.charset.StandardCharsets.UTF_8;
import static java.util.Objects.requireNonNull;

/** A test Mac or phone: a P-256 pairing key, a WebSocket to the server, and every frame it gets, in order. */
final class TestDevice
        implements WebSocket.Listener
{
    static final ObjectMapper MAPPER = JsonContracts.mapper();

    final UUID id;
    final KeyPair keys;
    final KeyPair sealing;
    private final BlockingQueue<ServerFrame> frames = new LinkedBlockingQueue<>();
    private final CompletableFuture<Integer> closed = new CompletableFuture<>();
    private final StringBuilder partial = new StringBuilder();
    private WebSocket socket;
    private byte[] nonce;

    TestDevice()
            throws Exception
    {
        id = UUID.randomUUID();
        keys = keyPair();
        sealing = keyPair();
    }

    private TestDevice(TestDevice same)
    {
        id = same.id;
        keys = same.keys;
        sealing = same.sealing;
    }

    /** The same device, for a second connection. */
    TestDevice twin()
    {
        return new TestDevice(this);
    }

    /** Opens a connection and takes the server's challenge. */
    TestDevice connect(int port)
            throws Exception
    {
        socket = HttpClient.newHttpClient().newWebSocketBuilder().buildAsync(URI.create("ws://localhost:" + port + "/v1/connect"), this).get(5, TimeUnit.SECONDS);
        nonce = ((Challenge) next()).nonce();
        return this;
    }

    SignedPayload hello(String server)
            throws Exception
    {
        return sign(ServerHello.PURPOSE, MAPPER.writeValueAsBytes(new ServerHello(1, server, id, nonce, 1, ImmutableList.of())));
    }

    Welcome register(String invite, String server)
            throws Exception
    {
        send(new Register(invite, keys.getPublic().getEncoded(), hello(server)));
        return (Welcome) next();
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
        ServerMember note = new ServerMember(1, id, phone.id, phone.keys.getPublic().getEncoded(), now, now + 86_400_000);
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
        return new Envelope(id, this.id, to.id, System.currentTimeMillis() + 60_000, ServerFrame.Wake.NONE, sealed);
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

    ServerFrame next()
            throws InterruptedException
    {
        return requireNonNull(frames.poll(5, TimeUnit.SECONDS), "no frame within 5 seconds");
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
            try {
                frames.add(MAPPER.readValue(partial.toString(), ServerFrame.class));
            }
            catch (Exception unreadable) {
                closed.completeExceptionally(unreadable);
            }
            partial.setLength(0);
        }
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
