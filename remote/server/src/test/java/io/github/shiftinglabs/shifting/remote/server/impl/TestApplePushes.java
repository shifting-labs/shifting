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
package io.github.shiftinglabs.shifting.remote.server.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableMap;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.ActivityUpdate;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Envelope;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.PushToken;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.PushToken.Environment;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Wake;
import io.github.shiftinglabs.shifting.remote.server.chat.Chats;
import io.github.shiftinglabs.shifting.support.JsonContracts;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.security.spec.ECGenParameterSpec;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

class TestApplePushes
{
    private static final ObjectMapper MAPPER = JsonContracts.mapper();
    private static final PushToken TOKEN = new PushToken(new byte[] {0x0A, 0x0B, (byte) 0xFF}, "io.github.shifting-labs.shifting.iphone", Environment.DEVELOPMENT);

    private final List<Asked> asked = new CopyOnWriteArrayList<>();
    private final AtomicReference<Answer> answer = new AtomicReference<>(new Answer(200, "", Duration.ZERO));
    private final List<PushToken> dropped = new CopyOnWriteArrayList<>();
    private final List<UUID> droppedActivities = new CopyOnWriteArrayList<>();
    private final MovingClock clock = new MovingClock();
    private KeyPair keys;
    private HttpServer apple;
    private ApplePushes pushes;

    /** What the stand-in for Apple was asked. */
    private record Asked(String method, String host, String path, Map<String, String> headers, JsonNode body) {}

    /** How the stand-in answers, and after how long. */
    private record Answer(int status, String body, Duration after) {}

    @BeforeEach
    void apple()
            throws Exception
    {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(new ECGenParameterSpec("secp256r1"));
        keys = generator.generateKeyPair();
        Path file = Files.createTempFile("apns", ".p8");
        Files.writeString(file, "-----BEGIN PRIVATE KEY-----\n" + Base64.getMimeEncoder().encodeToString(keys.getPrivate().getEncoded()) + "\n-----END PRIVATE KEY-----\n");
        apple = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        apple.createContext("/3/device/", this::answer);
        apple.start();
        int port = apple.getAddress().getPort();
        // The two Apple services, told apart by the host each request names.
        pushes = new ApplePushes(ApplePushes.readKey(file), "KEY1234567", "TEAM123456", ImmutableMap.of(
                Environment.DEVELOPMENT, URI.create("http://127.0.0.1:" + port),
                Environment.PRODUCTION, URI.create("http://localhost:" + port)), Duration.ofMillis(500), (phone, token) -> dropped.add(token),
                (activity, token) -> droppedActivities.add(activity), clock);
        Files.delete(file);
    }

    @AfterEach
    void stop()
    {
        apple.stop(0);
    }

    @Test
    void aPushCarriesTheSealedAlertAndAProviderTokenSignedWithThePushKey()
            throws Exception
    {
        UUID id = UUID.randomUUID();
        UUID mac = UUID.randomUUID();
        long before = clock.millis() / 1000;
        assertThat(pushes.alert(TOKEN, envelope(id, mac, new byte[] {1, 2, 3})).get()).isTrue();
        Asked push = asked.getFirst();
        assertThat(push.method()).isEqualTo("POST");
        assertThat(push.host()).startsWith("127.0.0.1:");
        assertThat(push.path()).isEqualTo("/3/device/0a0bff");
        assertThat(push.headers()).containsEntry("apns-push-type", "alert")
                .containsEntry("apns-topic", "io.github.shifting-labs.shifting.iphone")
                .containsEntry("apns-priority", "10")
                .containsEntry("apns-expiration", "2000000000")
                .containsEntry("apns-collapse-id", id.toString());
        assertThat(push.body().at("/aps/alert/body").asText()).isEqualTo("Shifting");
        assertThat(push.body().at("/aps/mutable-content").asInt()).isEqualTo(1);
        assertThat(push.body().at("/envelope/id").asText()).isEqualTo(id.toString());
        assertThat(push.body().at("/envelope/from").asText()).isEqualTo(mac.toString());
        assertThat(Base64.getDecoder().decode(push.body().at("/envelope/sealed").asText())).containsExactly(1, 2, 3);

        String[] parts = push.headers().get("authorization").substring("bearer ".length()).split("\\.");
        Base64.Decoder base64 = Base64.getUrlDecoder();
        JsonNode header = MAPPER.readTree(base64.decode(parts[0]));
        JsonNode claims = MAPPER.readTree(base64.decode(parts[1]));
        assertThat(header.path("alg").asText()).isEqualTo("ES256");
        assertThat(header.path("kid").asText()).isEqualTo("KEY1234567");
        assertThat(claims.path("iss").asText()).isEqualTo("TEAM123456");
        assertThat(claims.path("iat").asLong()).isBetween(before, clock.millis() / 1000);
        Signature verifier = Signature.getInstance("SHA256withECDSAinP1363Format");
        verifier.initVerify(keys.getPublic());
        verifier.update((parts[0] + "." + parts[1]).getBytes(UTF_8));
        assertThat(verifier.verify(base64.decode(parts[2]))).isTrue();

        // An App Store build's token goes to the production service.
        PushToken store = new PushToken(TOKEN.token(), TOKEN.topic(), Environment.PRODUCTION);
        assertThat(pushes.alert(store, envelope(UUID.randomUUID(), mac, new byte[] {1})).get()).isTrue();
        assertThat(asked.get(1).host()).startsWith("localhost:");
    }

    @Test
    void theProviderTokenLastsFortyMinutes()
            throws Exception
    {
        UUID mac = UUID.randomUUID();
        pushes.alert(TOKEN, envelope(UUID.randomUUID(), mac, new byte[] {1})).get();
        clock.advance(Duration.ofMinutes(39));
        pushes.alert(TOKEN, envelope(UUID.randomUUID(), mac, new byte[] {1})).get();
        clock.advance(Duration.ofMinutes(2));
        pushes.alert(TOKEN, envelope(UUID.randomUUID(), mac, new byte[] {1})).get();
        List<String> tokens = asked.stream().map(push -> push.headers().get("authorization")).toList();
        assertThat(tokens.get(1)).isEqualTo(tokens.get(0));
        assertThat(tokens.get(2)).isNotEqualTo(tokens.get(1));
    }

    @Test
    void applesRefusalsFailAndATokenItSaysIsWrongIsDropped()
            throws Exception
    {
        UUID mac = UUID.randomUUID();
        answer.set(new Answer(410, "{\"reason\":\"Unregistered\"}", Duration.ZERO));
        assertThat(pushes.alert(TOKEN, envelope(UUID.randomUUID(), mac, new byte[] {1})).get()).isFalse();
        answer.set(new Answer(400, "{\"reason\":\"BadDeviceToken\"}", Duration.ZERO));
        assertThat(pushes.alert(TOKEN, envelope(UUID.randomUUID(), mac, new byte[] {1})).get()).isFalse();
        assertThat(dropped).containsExactly(TOKEN, TOKEN);

        // Anything else fails without dropping the token: another refusal, Apple's own trouble, or no answer in time.
        answer.set(new Answer(429, "{\"reason\":\"TooManyRequests\"}", Duration.ZERO));
        assertThat(pushes.alert(TOKEN, envelope(UUID.randomUUID(), mac, new byte[] {1})).get()).isFalse();
        answer.set(new Answer(500, "", Duration.ZERO));
        assertThat(pushes.alert(TOKEN, envelope(UUID.randomUUID(), mac, new byte[] {1})).get()).isFalse();
        answer.set(new Answer(200, "", Duration.ofSeconds(2)));
        assertThat(pushes.alert(TOKEN, envelope(UUID.randomUUID(), mac, new byte[] {1})).get()).isFalse();
        assertThat(dropped).hasSize(2);

        // One too large for Apple isn't sent.
        int before = asked.size();
        assertThat(pushes.alert(TOKEN, envelope(UUID.randomUUID(), mac, new byte[4096])).get()).isFalse();
        assertThat(asked).hasSize(before);
    }

    @Test
    void aChatMessageGoesPlainPastThePhonesExtension()
            throws Exception
    {
        UUID phone = UUID.randomUUID();
        UUID conversation = UUID.randomUUID();
        UUID message = UUID.randomUUID();
        long before = clock.millis() / 1000;
        assertThat(pushes.chat(phone, TOKEN, new Chats.Alert("account", conversation, message, "jane-example", Optional.empty(), Optional.of("Ship it in 1.8?"))).get()).isTrue();
        Asked push = asked.getFirst();
        assertThat(push.headers()).containsEntry("apns-push-type", "alert")
                .containsEntry("apns-priority", "10")
                .containsEntry("apns-collapse-id", message.toString());
        assertThat(Long.parseLong(push.headers().get("apns-expiration"))).isBetween(before + 86_400, clock.millis() / 1000 + 86_400);
        assertThat(push.body()).isEqualTo(MAPPER.readTree("""
                {"aps": {"alert": {"title": "jane-example", "body": "Ship it in 1.8?"}, "sound": "default", "thread-id": "%s"},
                 "chat": {"conversation": "%s", "message": "%s"}}""".formatted(conversation, conversation, message)));

        // Without its text, it says only that a message came; a token Apple says is gone is dropped as the phone's.
        assertThat(pushes.chat(phone, TOKEN, new Chats.Alert("account", conversation, message, "jane-example", Optional.of("example/harbor"), Optional.empty())).get()).isTrue();
        assertThat(asked.get(1).body().at("/aps/alert/body").asText()).isEqualTo("New message");
        assertThat(asked.get(1).body().at("/aps/alert/title").asText()).isEqualTo("jane-example in example/harbor");
        answer.set(new Answer(410, "{\"reason\":\"Unregistered\"}", Duration.ZERO));
        assertThat(pushes.chat(phone, TOKEN, new Chats.Alert("account", conversation, message, "jane-example", Optional.empty(), Optional.empty())).get()).isFalse();
        assertThat(dropped).containsExactly(TOKEN);
    }

    @Test
    void anActivityUpdateGoesPlainAtItsPriorityAndAnEndStaysFifteenMinutes()
            throws Exception
    {
        PushToken activity = new PushToken(new byte[] {0x01, 0x02}, "io.github.shifting-labs.shifting.iphone.push-type.liveactivity", Environment.DEVELOPMENT);
        UUID id = UUID.randomUUID();
        long before = clock.millis() / 1000;
        ActivityUpdate steps = new ActivityUpdate(UUID.randomUUID(), id, new ActivityUpdate.State(ActivityUpdate.Phase.WORKING, Optional.of(12), 1_000),
                ActivityUpdate.Priority.LOW);
        assertThat(pushes.activity(activity, steps).get()).isTrue();
        Asked update = asked.getFirst();
        assertThat(update.path()).isEqualTo("/3/device/0102");
        assertThat(update.headers()).containsEntry("apns-push-type", "liveactivity")
                .containsEntry("apns-topic", "io.github.shifting-labs.shifting.iphone.push-type.liveactivity")
                .containsEntry("apns-priority", "5")
                .doesNotContainKey("apns-collapse-id");
        assertThat(update.headers().get("authorization")).startsWith("bearer ");
        assertThat(update.body().at("/aps/event").asText()).isEqualTo("update");
        assertThat(update.body().at("/aps/timestamp").asLong()).isBetween(before, clock.millis() / 1000);
        assertThat(update.body().at("/aps/content-state")).isEqualTo(MAPPER.readTree("{\"phase\":\"working\",\"steps\":12,\"startedAt\":1000}"));
        assertThat(update.body().at("/aps/dismissal-date").isMissingNode()).isTrue();
        // Only Apple's own fields: nothing of the task, and nothing else the server knows.
        assertThat(update.body().fieldNames()).toIterable().containsExactly("aps");

        // A phase change goes at priority 10; done ends it, and it stays on the lock screen fifteen minutes.
        ActivityUpdate done = new ActivityUpdate(steps.phoneId(), id, new ActivityUpdate.State(ActivityUpdate.Phase.DONE, Optional.empty(), 1_000),
                ActivityUpdate.Priority.HIGH);
        assertThat(pushes.activity(activity, done).get()).isTrue();
        Asked end = asked.get(1);
        assertThat(end.headers()).containsEntry("apns-priority", "10");
        assertThat(end.body().at("/aps/event").asText()).isEqualTo("end");
        assertThat(end.body().at("/aps/content-state/phase").asText()).isEqualTo("done");
        assertThat(end.body().at("/aps/dismissal-date").asLong()).isEqualTo(end.body().at("/aps/timestamp").asLong() + 900);

        // An activity's token Apple says is gone is dropped as the activity's, not the phone's.
        answer.set(new Answer(410, "{\"reason\":\"Unregistered\"}", Duration.ZERO));
        assertThat(pushes.activity(activity, steps).get()).isFalse();
        assertThat(droppedActivities).containsExactly(id);
        assertThat(dropped).isEmpty();
    }

    private static Envelope envelope(UUID id, UUID from, byte[] sealed)
    {
        return new Envelope(id, from, UUID.randomUUID(), 2_000_000_000_000L, Wake.ALERT, Optional.empty(), sealed);
    }

    private void answer(HttpExchange exchange)
            throws IOException
    {
        Map<String, String> headers = exchange.getRequestHeaders().entrySet().stream()
                .collect(ImmutableMap.toImmutableMap(entry -> entry.getKey().toLowerCase(), entry -> entry.getValue().getFirst()));
        asked.add(new Asked(exchange.getRequestMethod(), headers.get("host"), exchange.getRequestURI().getPath(), headers,
                MAPPER.readTree(exchange.getRequestBody().readAllBytes())));
        Answer now = answer.get();
        try {
            Thread.sleep(now.after());
        }
        catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
        byte[] body = now.body().getBytes(UTF_8);
        exchange.sendResponseHeaders(now.status(), body.length == 0 ? -1 : body.length);
        exchange.getResponseBody().write(body);
        exchange.close();
    }

    /** The system clock, moved on by a test. */
    private static final class MovingClock
            extends Clock
    {
        private final AtomicLong ahead = new AtomicLong();

        void advance(Duration duration)
        {
            ahead.addAndGet(duration.toMillis());
        }

        @Override
        public long millis()
        {
            return System.currentTimeMillis() + ahead.get();
        }

        @Override
        public Instant instant()
        {
            return Instant.ofEpochMilli(millis());
        }

        @Override
        public ZoneId getZone()
        {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone)
        {
            throw new UnsupportedOperationException();
        }
    }
}
