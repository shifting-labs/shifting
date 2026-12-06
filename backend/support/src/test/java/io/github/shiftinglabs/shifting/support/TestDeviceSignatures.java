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
package io.github.shiftinglabs.shifting.support;

import org.junit.jupiter.api.Test;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;

import static io.github.shiftinglabs.shifting.support.DeviceSignatures.pairingKey;
import static io.github.shiftinglabs.shifting.support.DeviceSignatures.verifies;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TestDeviceSignatures
{
    @Test
    void aSignatureVerifiesOnlyForItsDomainAndPayload()
            throws Exception
    {
        KeyPair pair = keys("secp256r1");
        byte[] domain = "Shifting.test.v1\n".getBytes(UTF_8);
        byte[] payload = "payload".getBytes(UTF_8);
        Signature signer = Signature.getInstance("SHA256withECDSA");
        signer.initSign(pair.getPrivate());
        signer.update(domain);
        signer.update(payload);
        byte[] signature = signer.sign();
        ECPublicKey key = pairingKey(pair.getPublic().getEncoded());

        assertThat(verifies(key, domain, payload, signature)).isTrue();
        assertThat(verifies(key, "Shifting.other.v1\n".getBytes(UTF_8), payload, signature)).isFalse();
        assertThat(verifies(key, domain, "another".getBytes(UTF_8), signature)).isFalse();
        assertThat(verifies(pairingKey(keys("secp256r1").getPublic().getEncoded()), domain, payload, signature)).isFalse();
    }

    @Test
    void onlyP256KeysAreAccepted()
            throws Exception
    {
        byte[] p384 = keys("secp384r1").getPublic().getEncoded();
        assertThatThrownBy(() -> pairingKey(p384)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> pairingKey(new byte[] {1, 2, 3})).isInstanceOf(IllegalArgumentException.class);
    }

    private static KeyPair keys(String curve)
            throws Exception
    {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(new ECGenParameterSpec(curve));
        return generator.generateKeyPair();
    }
}
