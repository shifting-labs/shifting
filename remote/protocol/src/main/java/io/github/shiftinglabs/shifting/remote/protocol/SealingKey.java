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
package io.github.shiftinglabs.shifting.remote.protocol;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.security.interfaces.ECPublicKey;
import java.util.UUID;

import static com.google.common.base.Preconditions.checkArgument;
import static io.github.shiftinglabs.shifting.support.DeviceSignatures.pairingKey;
import static java.util.Objects.requireNonNull;

/** A device's note naming the P-256 key-agreement key others seal envelopes to: renewed weekly and good for 14 days. */
public record SealingKey(int version, @JsonProperty("deviceID") UUID deviceId, byte[] key, long issuedAt, long expiresAt)
{
    public static final String PURPOSE = "sealingKey";
    public static final long MAX_LIFETIME = 14L * 86_400_000;

    public SealingKey
    {
        checkArgument(version == 1, "Unsupported sealing key version");
        requireNonNull(deviceId, "deviceId is null");
        pairingKey(requireNonNull(key, "key is null"));
        checkArgument(issuedAt >= 0 && expiresAt > issuedAt && expiresAt - issuedAt <= MAX_LIFETIME, "Invalid sealing key lifetime");
    }

    public static SealingKey open(SignedPayload signed, ECPublicKey key)
    {
        return signed.open(key, PURPOSE, SealingKey.class);
    }
}
