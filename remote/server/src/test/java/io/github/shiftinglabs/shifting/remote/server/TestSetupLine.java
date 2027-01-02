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

import com.google.common.base.Joiner;
import com.google.common.base.Splitter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;

import static org.assertj.core.api.Assertions.assertThat;

class TestSetupLine
{
    @Test
    void aServerWithItsOwnKeyPutsTheKeysFingerprintInItsAddress(@TempDir Path folder)
            throws Exception
    {
        // The launch script makes the key the same way.
        Path store = folder.resolve("tls.p12");
        Process keytool = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "keytool").toString(), "-genkeypair", "-alias", "server", "-keyalg", "EC",
                "-groupname", "secp256r1", "-validity", "36500", "-dname", "CN=10.0.4.20", "-keystore", store.toString(), "-storetype", "PKCS12",
                "-storepass", "shifting", "-keypass", "shifting")
                .redirectErrorStream(true)
                .start();
        keytool.getInputStream().transferTo(System.out);
        assertThat(keytool.waitFor()).isZero();
        KeyStore loaded = KeyStore.getInstance("PKCS12");
        try (InputStream in = Files.newInputStream(store)) {
            loaded.load(in, "shifting".toCharArray());
        }
        String hex = HexFormat.of().withUpperCase().formatHex(MessageDigest.getInstance("SHA-256").digest(loaded.getCertificate("server").getPublicKey().getEncoded()));
        String address = "10.0.4.20 · " + Joiner.on('-').join(Splitter.fixedLength(4).split(hex.substring(0, 20)));

        Duration second = Duration.ofSeconds(1);
        RemoteServerProperties properties = new RemoteServerProperties("10.0.4.20", "", "admin@example.com", false, second, second, second, second, "", "", "",
                RemoteServerProperties.Signup.INVITE, "https://example.com/", "", "", 500, 3000, 120, "", 300, 0, "", "", "", "");
        assertThat(new SetupLine(properties, store.toString(), "shifting", "PKCS12").line("ABCD-EFGH-JKLM-NPQR")).isEqualTo(address + "/ABCD-EFGH-JKLM-NPQR");
        assertThat(new SetupLine(properties, "file:" + store, "shifting", "PKCS12").line("ABCD-EFGH-JKLM-NPQR")).isEqualTo(address + "/ABCD-EFGH-JKLM-NPQR");
        // A domain has its public certificate, and no fingerprint.
        assertThat(new SetupLine(properties, "", "", "PKCS12").line("ABCD-EFGH-JKLM-NPQR")).isEqualTo("10.0.4.20/ABCD-EFGH-JKLM-NPQR");
    }
}
