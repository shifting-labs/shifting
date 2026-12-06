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

import java.security.AlgorithmParameters;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.Signature;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECParameterSpec;
import java.security.spec.X509EncodedKeySpec;

import static com.google.common.base.Preconditions.checkArgument;

/** A device's P-256 pairing key and its signatures, as the phone and the Mac's helper make them: ECDSA with SHA-256 over a purpose's domain line, then the payload. */
public final class DeviceSignatures
{
    private DeviceSignatures() {}

    /** A pairing key in X.509 DER; any curve but P-256 is refused. */
    public static ECPublicKey pairingKey(byte[] der)
    {
        try {
            var key = KeyFactory.getInstance("EC").generatePublic(new X509EncodedKeySpec(der));
            checkArgument(key instanceof ECPublicKey, "Pairing key must use P-256");
            ECPublicKey ec = (ECPublicKey) key;
            AlgorithmParameters parameters = AlgorithmParameters.getInstance("EC");
            parameters.init(new ECGenParameterSpec("secp256r1"));
            ECParameterSpec expected = parameters.getParameterSpec(ECParameterSpec.class);
            ECParameterSpec actual = ec.getParams();
            checkArgument(expected.getCurve().equals(actual.getCurve()) && expected.getGenerator().equals(actual.getGenerator())
                    && expected.getOrder().equals(actual.getOrder()) && expected.getCofactor() == actual.getCofactor(), "Pairing key must use P-256");
            return ec;
        }
        catch (GeneralSecurityException invalid) {
            throw new IllegalArgumentException("Invalid P-256 pairing key");
        }
    }

    /** Whether the DER ECDSA {@code signature} signs {@code domain} followed by {@code payload} under {@code key}. */
    public static boolean verifies(ECPublicKey key, byte[] domain, byte[] payload, byte[] signature)
            throws GeneralSecurityException
    {
        Signature verifier = Signature.getInstance("SHA256withECDSA");
        verifier.initVerify(key);
        verifier.update(domain);
        verifier.update(payload);
        return verifier.verify(signature);
    }
}
