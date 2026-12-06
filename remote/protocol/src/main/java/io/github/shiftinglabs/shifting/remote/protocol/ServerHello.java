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
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

import static com.google.common.base.Preconditions.checkArgument;
import static io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.checkFeatures;
import static java.util.Objects.requireNonNull;

/** What a device signs to prove itself to its server: the server's name and challenge, so a hello can't be replayed elsewhere. */
public record ServerHello(int version, String server, @JsonProperty("deviceID") UUID deviceId, byte[] nonce, int protocol, List<String> features)
{
    public static final String PURPOSE = "serverHello";
    private static final Pattern HOST = Pattern.compile("[a-z0-9.-]{1,253}(:[0-9]{1,5})?");

    public ServerHello
    {
        checkArgument(version == 1, "Unsupported hello version");
        checkArgument(server != null && HOST.matcher(server).matches(), "Invalid server name");
        requireNonNull(deviceId, "deviceId is null");
        checkArgument(nonce != null && nonce.length == 32, "A hello signs a 32-byte nonce");
        checkArgument(protocol >= 1, "Invalid protocol version");
        features = checkFeatures(features);
    }

    public static ServerHello open(SignedPayload signed, ECPublicKey key)
    {
        return signed.open(key, PURPOSE, ServerHello.class);
    }
}
