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

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.shiftinglabs.shifting.support.JsonContracts;

import java.io.IOException;
import java.security.GeneralSecurityException;
import java.security.interfaces.ECPublicKey;

import static com.google.common.base.Preconditions.checkArgument;
import static io.github.shiftinglabs.shifting.support.DeviceSignatures.verifies;
import static java.nio.charset.StandardCharsets.UTF_8;

/** A payload and its DER ECDSA signature, as devices make them: base64 of each in JSON, the payload canonical JSON. */
public record SignedPayload(byte[] payload, byte[] signature)
{
    private static final ObjectMapper MAPPER = JsonContracts.mapper();

    public SignedPayload
    {
        checkArgument(payload != null && payload.length > 0 && payload.length <= 256 * 1024, "Invalid signed payload");
        checkArgument(signature != null && signature.length >= 8 && signature.length <= 80, "Invalid signature");
    }

    /** The payload, read strictly as {@code type}, once its signature checks out for this purpose and key. */
    public <T> T open(ECPublicKey key, String purpose, Class<T> type)
    {
        try {
            checkArgument(verifies(key, ("Shifting." + purpose + ".v1\n").getBytes(UTF_8), payload, signature), "Invalid %s signature", purpose);
            return MAPPER.readValue(payload, type);
        }
        catch (GeneralSecurityException | IOException invalid) {
            throw new IllegalArgumentException("Invalid " + purpose, invalid);
        }
    }
}
