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
package io.github.shiftinglabs.shifting.app.companion;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.shiftinglabs.shifting.core.domain.CompanionRequest;
import io.github.shiftinglabs.shifting.core.store.CompanionRequestStore;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.function.UnaryOperator;

import static com.google.common.base.Preconditions.checkState;
import static io.github.shiftinglabs.shifting.app.companion.CompanionHttpContract.base64;
import static io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.MESSAGE_PREFIX;
import static java.util.Objects.requireNonNull;

@Component
public class CompanionRequestLedger
{
    private final CompanionRequestStore store;
    private final ObjectMapper mapper;
    private final Clock clock;
    private final CompanionChanges changes;

    public CompanionRequestLedger(CompanionRequestStore store, ObjectMapper mapper, Clock clock, CompanionChanges changes)
    {
        this.store = requireNonNull(store, "store is null");
        this.changes = requireNonNull(changes, "changes is null");
        this.mapper = requireNonNull(mapper, "mapper is null").copy()
                .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, DeserializationFeature.FAIL_ON_TRAILING_TOKENS, DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
                .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
                .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
                .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION);
        this.clock = requireNonNull(clock, "clock is null");
    }

    <T> T decode(byte[] bytes, Class<T> type)
    {
        try {
            return requireNonNull(mapper.readValue(bytes, type), "Remote payload is null");
        }
        catch (IOException | NullPointerException failure) {
            throw new IllegalArgumentException("Invalid remote request encoding");
        }
    }

    CompanionRequestContract.Request request(CompanionRequest value)
    {
        return decode(base64(value.request(), 64 * 1024), CompanionRequestContract.Request.class);
    }

    Optional<CompanionRequest> origin(String messageKey)
    {
        if (!messageKey.startsWith(MESSAGE_PREFIX)) {
            return Optional.empty();
        }
        String id = CompanionRequestContract.uuid(messageKey.substring(MESSAGE_PREFIX.length()));
        return Optional.of(store.find(id).orElseThrow(() -> new IllegalStateException("The phone authorization is no longer available; send a new message")));
    }

    synchronized CompanionRequest change(String id, UnaryOperator<CompanionRequest> update)
    {
        for (int attempt = 0; attempt < 8; attempt++) {
            CompanionRequest old = store.find(id).orElseThrow();
            CompanionRequest next = update.apply(old);
            if (next.equals(old)) {
                return old;
            }
            if (store.replace(next, old.revision())) {
                // Its receipt goes to the phone now, not at the next sync.
                changes.changed(CompanionChanges.Kind.REQUESTS);
                return next;
            }
        }
        throw new IllegalStateException("The request changed; check its receipt before retrying");
    }

    CompanionRequest settle(String id, CompanionRequest.State state, String message, Optional<CompanionRequest.Result> result)
    {
        return change(id, old -> {
            CompanionRequest current = old;
            if (state == CompanionRequest.State.REJECTED && old.actions().containsKey("assistant-reply")) {
                Map<String, String> actions = new LinkedHashMap<>(old.actions());
                actions.put("assistant-reply", "completed");
                current = old.actions(actions, clock.millis());
            }
            return current.outcome(state, message, result, clock.millis());
        });
    }

    static String hash(byte[] bytes)
    {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        }
        catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    static String actionHash(String key)
    {
        return hash(key.getBytes(StandardCharsets.UTF_8));
    }

    static void same(CompanionRequest existing, String hash, String grantId)
    {
        checkState(existing.wireHash().equals(hash) && existing.grantId().equals(grantId), "This request identifier already names different input");
    }
}
