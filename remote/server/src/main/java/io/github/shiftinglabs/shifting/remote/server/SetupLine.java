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

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.cert.Certificate;
import java.util.Collections;
import java.util.HexFormat;
import java.util.Optional;

import static java.util.Objects.requireNonNull;

/**
 * The setup line the first admin's Mac takes, as {@code shifting.example.com/ABCD-EFGH-JKLM-NPQR}, and the link an invite sends,
 * as {@code shifting://join?server=shifting.example.com&invite=ABCD-EFGH-JKLM-NPQR}. A server on a private address serves TLS
 * with its own key instead of a public certificate, so both carry that key's fingerprint, as {@code 10.0.4.20 · 7F3A-91C2} in a
 * line and {@code key=7F3A-91C2} in a link, which a device checks on first contact.
 */
@Component
public class SetupLine
{
    private final String host;
    private final Optional<String> fingerprint;

    public SetupLine(
            RemoteServerProperties properties,
            @Value("${server.ssl.key-store:}") String keyStore,
            @Value("${server.ssl.key-store-password:}") String password,
            @Value("${server.ssl.key-store-type:PKCS12}") String type)
    {
        requireNonNull(properties, "properties is null");
        host = properties.host();
        fingerprint = keyStore.isEmpty() ? Optional.empty() : Optional.of(fingerprint(Path.of(keyStore.replaceFirst("^file:", "")), password, type));
    }

    public String line(String setupCode)
    {
        return host + fingerprint.map(key -> " · " + key).orElse("") + "/" + setupCode;
    }

    /** The page an invite code's link opens. */
    public String inviteCode(String code)
    {
        return "https://" + host + "/invite/" + code;
    }

    public String invite(String code)
    {
        return "shifting://join?server=" + host + fingerprint.map(key -> "&key=" + key).orElse("") + "&invite=" + code;
    }

    /**
     * The first four bytes of the SHA-256 of the server certificate's public key, as {@code 7F3A-91C2}.
     * ponytail: 32 bits guard only a Mac's first contact, after which it pins the whole hash; show more of it if first contacts
     * on hostile networks matter.
     */
    static String fingerprint(Path keyStore, String password, String type)
    {
        try (InputStream in = Files.newInputStream(keyStore)) {
            KeyStore store = KeyStore.getInstance(type);
            store.load(in, password.toCharArray());
            for (String alias : Collections.list(store.aliases())) {
                Certificate certificate = store.getCertificate(alias);
                if (certificate != null) {
                    String hex = HexFormat.of().withUpperCase().formatHex(MessageDigest.getInstance("SHA-256").digest(certificate.getPublicKey().getEncoded()), 0, 4);
                    return hex.substring(0, 4) + "-" + hex.substring(4);
                }
            }
            throw new IllegalStateException("The server's key store holds no certificate: " + keyStore);
        }
        catch (IOException | GeneralSecurityException unreadable) {
            throw new IllegalStateException("The server's key store can't be read: " + keyStore, unreadable);
        }
    }
}
