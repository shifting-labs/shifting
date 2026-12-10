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

/**
 * A Mac's note that one phone, by this name and pairing key, may use the server, for at most 30 days. The phone belongs to the
 * Mac's account, and the note is the phone's entry in that account's list.
 */
public record ServerMember(
        int version,
        @JsonProperty("macID") UUID macId,
        @JsonProperty("phoneID") UUID phoneId,
        String phoneName,
        byte[] phonePublicKey,
        long issuedAt,
        long expiresAt)
{
    public static final String PURPOSE = "serverMember";
    public static final long MAX_LIFETIME = 30L * 86_400_000;

    public ServerMember
    {
        checkArgument(version == 1, "Unsupported member version");
        requireNonNull(macId, "macId is null");
        requireNonNull(phoneId, "phoneId is null");
        ServerFrame.checkName(phoneName);
        pairingKey(requireNonNull(phonePublicKey, "phonePublicKey is null"));
        checkArgument(issuedAt >= 0 && expiresAt > issuedAt && expiresAt - issuedAt <= MAX_LIFETIME, "Invalid member lifetime");
    }

    public static ServerMember open(SignedPayload signed, ECPublicKey macKey)
    {
        return signed.open(macKey, PURPOSE, ServerMember.class);
    }
}
