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

import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.ActivityUpdate;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Envelope;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.PushToken;
import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.PushToken.Environment;
import io.github.shiftinglabs.shifting.remote.server.Pushes;
import io.github.shiftinglabs.shifting.remote.server.chat.Chats;
import io.github.shiftinglabs.shifting.support.JsonContracts;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Clock;
import java.time.Duration;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiConsumer;

import static java.nio.charset.StandardCharsets.UTF_8;
import static java.util.Objects.requireNonNull;
import static java.util.concurrent.CompletableFuture.completedFuture;

/**
 * Apple's push service over HTTP/2, with the JDK alone: one request per alert or Live Activity update, carrying a provider token
 * signed with the server's push key and renewed every 40 minutes. Apple shows "Shifting" until the phone's notification extension
 * opens the sealed alert, which rides in the payload with its ID and sender; a chat message and an activity's state go plain, for
 * Apple to draw. A token Apple says is gone or wrong is dropped. Tokens, envelopes and messages never reach a log line.
 */
public class ApplePushes
        implements Pushes
{
    public static final Map<Environment, URI> APPLE = ImmutableMap.of(
            Environment.DEVELOPMENT, URI.create("https://api.sandbox.push.apple.com"),
            Environment.PRODUCTION, URI.create("https://api.push.apple.com"));
    static final Duration TOKEN_LIFETIME = Duration.ofMinutes(40);
    static final int MOST_PAYLOAD_BYTES = 4096;
    /** An activity that ended stays on the lock screen this long. */
    static final Duration SHOWN_AFTER_END = Duration.ofMinutes(15);
    /** Apple keeps a chat push this long for a phone that's off. */
    static final Duration CHAT_KEPT = Duration.ofDays(1);
    /** Apple's reasons that mean this token won't work again; a 410 means the same. */
    private static final Set<String> WRONG_TOKEN = ImmutableSet.of("BadDeviceToken", "DeviceTokenNotForTopic");
    private static final Logger log = LoggerFactory.getLogger(ApplePushes.class);
    private static final ObjectMapper MAPPER = JsonContracts.mapper();

    private final PrivateKey key;
    private final String keyId;
    private final String teamId;
    private final Map<Environment, URI> apple;
    private final Duration answerWithin;
    private final BiConsumer<UUID, PushToken> dropToken;
    private final BiConsumer<UUID, PushToken> dropActivityToken;
    private final Clock clock;
    private final HttpClient client;
    private String providerToken;
    private long providerTokenAt;

    /** {@code dropToken} forgets a phone's token Apple says is gone or wrong, and {@code dropActivityToken} a Live Activity's. */
    public ApplePushes(PrivateKey key, String keyId, String teamId, Map<Environment, URI> apple, Duration answerWithin, BiConsumer<UUID, PushToken> dropToken,
            BiConsumer<UUID, PushToken> dropActivityToken, Clock clock)
    {
        this.key = requireNonNull(key, "key is null");
        this.keyId = requireNonNull(keyId, "keyId is null");
        this.teamId = requireNonNull(teamId, "teamId is null");
        this.apple = ImmutableMap.copyOf(apple);
        this.answerWithin = requireNonNull(answerWithin, "answerWithin is null");
        this.dropToken = requireNonNull(dropToken, "dropToken is null");
        this.dropActivityToken = requireNonNull(dropActivityToken, "dropActivityToken is null");
        this.clock = requireNonNull(clock, "clock is null");
        this.client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_2).connectTimeout(answerWithin).build();
    }

    /** The push key Apple gives as a .p8 file: a PKCS #8 P-256 key in PEM. */
    public static PrivateKey readKey(Path file)
    {
        try {
            String body = Files.readString(file).replaceAll("-----(BEGIN|END) PRIVATE KEY-----", "").replaceAll("\\s", "");
            return KeyFactory.getInstance("EC").generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(body)));
        }
        catch (IOException unreadable) {
            throw new UncheckedIOException("SHIFTING_APNS_KEY_FILE can't be read", unreadable);
        }
        catch (GeneralSecurityException | IllegalArgumentException wrong) {
            throw new IllegalArgumentException("SHIFTING_APNS_KEY_FILE isn't Apple's push key (.p8)", wrong);
        }
    }

    @Override
    public CompletableFuture<Boolean> alert(PushToken to, Envelope envelope)
    {
        byte[] payload = payload(envelope);
        if (payload.length > MOST_PAYLOAD_BYTES) {
            log.warn("An alert too large to push: {} bytes", payload.length);
            return completedFuture(false);
        }
        HttpRequest request = request(to, "alert", 10)
                .header("apns-expiration", Long.toString(envelope.expiresAt() / 1000))
                .header("apns-collapse-id", envelope.id().toString())
                .POST(BodyPublishers.ofByteArray(payload))
                .build();
        return send(request, "an alert", () -> dropToken.accept(envelope.to(), to));
    }

    /**
     * Without {@code mutable-content}, so the phone's notification extension, which opens sealed alerts and clears handled ones,
     * never sees it. Its {@code chat} key names the conversation and message for the app to open; its thread groups a conversation.
     */
    @Override
    public CompletableFuture<Boolean> chat(UUID phoneId, PushToken to, Chats.Alert alert)
    {
        byte[] payload;
        try {
            payload = MAPPER.writeValueAsBytes(ImmutableMap.of(
                    "aps", ImmutableMap.of(
                            "alert", ImmutableMap.of(
                                    "title", alert.group().map(group -> alert.from() + " in " + group).orElse(alert.from()),
                                    "body", alert.text().orElse("New message")),
                            "sound", "default",
                            "thread-id", alert.conversation().toString()),
                    "chat", ImmutableMap.of("conversation", alert.conversation().toString(), "message", alert.message().toString())));
        }
        catch (IOException impossible) {
            throw new UncheckedIOException(impossible);
        }
        HttpRequest request = request(to, "alert", 10)
                .header("apns-expiration", Long.toString(clock.millis() / 1000 + CHAT_KEPT.toSeconds()))
                .header("apns-collapse-id", alert.message().toString())
                .POST(BodyPublishers.ofByteArray(payload))
                .build();
        return send(request, "a chat message", () -> dropToken.accept(phoneId, to));
    }

    /**
     * A phase change at priority 10, a step count at 5. Apple's {@code timestamp} keeps an older update from replacing a newer one; an
     * end stays on the lock screen {@link #SHOWN_AFTER_END} more.
     */
    @Override
    public CompletableFuture<Boolean> activity(PushToken to, ActivityUpdate update)
    {
        long now = clock.millis() / 1000;
        Map<String, Object> aps = new LinkedHashMap<>();
        aps.put("timestamp", now);
        aps.put("event", update.state().phase().ends() ? "end" : "update");
        aps.put("content-state", MAPPER.convertValue(update.state(), Map.class));
        if (update.state().phase().ends()) {
            aps.put("dismissal-date", now + SHOWN_AFTER_END.toSeconds());
        }
        byte[] payload;
        try {
            payload = MAPPER.writeValueAsBytes(ImmutableMap.of("aps", aps));
        }
        catch (IOException impossible) {
            throw new UncheckedIOException(impossible);
        }
        HttpRequest request = request(to, "liveactivity", update.priority() == ActivityUpdate.Priority.HIGH ? 10 : 5)
                .POST(BodyPublishers.ofByteArray(payload))
                .build();
        return send(request, "an activity update", () -> dropActivityToken.accept(update.activityId(), to));
    }

    private HttpRequest.Builder request(PushToken to, String type, int priority)
    {
        return HttpRequest.newBuilder(apple.get(to.environment()).resolve("/3/device/" + HexFormat.of().formatHex(to.token())))
                .timeout(answerWithin)
                .header("authorization", "bearer " + providerToken())
                .header("apns-push-type", type)
                .header("apns-topic", to.topic())
                .header("apns-priority", Integer.toString(priority));
    }

    /** True once Apple took it; a token Apple says is gone or wrong is dropped. */
    private CompletableFuture<Boolean> send(HttpRequest request, String what, Runnable dropToken)
    {
        return client.sendAsync(request, BodyHandlers.ofString())
                .thenApply(response -> {
                    if (response.statusCode() == 200) {
                        log.debug("Pushed {}", what);
                        return true;
                    }
                    String reason = reason(response.body());
                    if (response.statusCode() == 410 || WRONG_TOKEN.contains(reason)) {
                        dropToken.run();
                    }
                    log.warn("Apple refused {} push: {} {}", what, response.statusCode(), reason);
                    return false;
                })
                .exceptionally(failed -> {
                    log.warn("Apple didn't answer {} push: {}", what, failed.getClass().getSimpleName());
                    return false;
                });
    }

    private static String reason(String body)
    {
        try {
            return MAPPER.readTree(body).path("reason").asText("");
        }
        catch (IOException | RuntimeException unreadable) {
            return "";
        }
    }

    /** "Shifting" until the phone's extension opens it; the sealed alert, its ID and its sender ride along. */
    private static byte[] payload(Envelope envelope)
    {
        try {
            return MAPPER.writeValueAsBytes(ImmutableMap.of(
                    "aps", ImmutableMap.of("alert", ImmutableMap.of("body", "Shifting"), "mutable-content", 1, "sound", "default"),
                    "envelope", ImmutableMap.of(
                            "id", envelope.id().toString(),
                            "from", envelope.from().toString(),
                            "sealed", Base64.getEncoder().encodeToString(envelope.sealed()))));
        }
        catch (IOException impossible) {
            throw new UncheckedIOException(impossible);
        }
    }

    /** Apple asks for a new provider token at most every 20 minutes and at least every hour. */
    private synchronized String providerToken()
    {
        long now = clock.millis();
        if (providerToken == null || now - providerTokenAt >= TOKEN_LIFETIME.toMillis()) {
            Base64.Encoder base64 = Base64.getUrlEncoder().withoutPadding();
            String header = base64.encodeToString(("{\"alg\":\"ES256\",\"kid\":\"" + keyId + "\"}").getBytes(UTF_8));
            String claims = base64.encodeToString(("{\"iss\":\"" + teamId + "\",\"iat\":" + now / 1000 + "}").getBytes(UTF_8));
            try {
                Signature signer = Signature.getInstance("SHA256withECDSAinP1363Format");
                signer.initSign(key);
                signer.update((header + "." + claims).getBytes(UTF_8));
                providerToken = header + "." + claims + "." + base64.encodeToString(signer.sign());
            }
            catch (GeneralSecurityException impossible) {
                throw new IllegalStateException(impossible);
            }
            providerTokenAt = now;
        }
        return providerToken;
    }
}
