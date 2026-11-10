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
package io.github.shiftinglabs.codej.sdk.impl;

import com.google.common.collect.ImmutableMap;
import com.google.common.hash.Hashing;
import io.github.shiftinglabs.codej.AgentException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TestCodexBinary
{
    private static final String CLASSIFIER = "osx-aarch_64";

    @TempDir
    private Path jar;
    @TempDir
    private Path cache;

    @Test
    void unpacksTheBinaryOnceAndChecksEveryFile()
            throws IOException
    {
        Map<String, String> checksums = binary("codex");
        try (URLClassLoader loader = loader()) {
            Path codex = CodexBinary.unpack(loader, CLASSIFIER, checksums, cache).orElseThrow();
            assertThat(codex.getFileName().toString()).isEqualTo("codex");
            assertThat(Files.readString(codex)).isEqualTo("bin/codex of codex");
            assertThat(Files.isExecutable(codex)).isTrue();
            assertThat(codex.resolveSibling("../codex-path/rg").normalize()).exists();

            assertThat(CodexBinary.unpack(loader, CLASSIFIER, checksums, cache)).contains(codex);
            // A changed file in the cache is unpacked again rather than run.
            Files.setPosixFilePermissions(codex, PosixFilePermissions.fromString("rwx------"));
            Files.writeString(codex, "changed");
            assertThat(CodexBinary.unpack(loader, CLASSIFIER, checksums, cache)).contains(codex);
            assertThat(Files.readString(codex)).isEqualTo("bin/codex of codex");
        }
    }

    @Test
    void aFileThatDoesNotMatchItsChecksumIsRefused()
            throws IOException
    {
        Map<String, String> checksums = binary("codex");
        binary("tampered");
        try (URLClassLoader loader = loader()) {
            assertThatThrownBy(() -> CodexBinary.unpack(loader, CLASSIFIER, checksums, cache))
                    .isInstanceOf(AgentException.class)
                    .hasMessageContaining("does not match the checksum");
            assertThat(cache).isEmptyDirectory();
            assertThatThrownBy(() -> CodexBinary.unpack(loader, CLASSIFIER, ImmutableMap.of(), cache))
                    .isInstanceOf(AgentException.class)
                    .hasMessageContaining("records no checksums");
        }
    }

    @Test
    void withoutTheBinaryJarThereIsNothingToRun()
            throws IOException
    {
        try (URLClassLoader loader = loader()) {
            assertThat(CodexBinary.unpack(loader, CLASSIFIER, ImmutableMap.of(), cache)).isEmpty();
        }
    }

    @Test
    void aNewerReleaseIsToldApart()
    {
        assertThat(DriverAgent.newer("0.165.0", Optional.of("0.164.0"))).isTrue();
        assertThat(DriverAgent.newer("0.164.1-alpha.2", Optional.of("0.164.0"))).isTrue();
        assertThat(DriverAgent.newer("0.164.0", Optional.of("0.164.0"))).isFalse();
        assertThat(DriverAgent.newer("1.0", Optional.empty())).isFalse();
    }

    /** Writes the binary's files as its jar holds them, and returns their checksums. */
    private Map<String, String> binary(String content)
            throws IOException
    {
        ImmutableMap.Builder<String, String> checksums = ImmutableMap.builder();
        for (String file : CodexBinary.FILES) {
            String text = file + " of " + content;
            Path path = jar.resolve("codex").resolve(CLASSIFIER).resolve(file);
            Files.createDirectories(path.getParent());
            Files.writeString(path, text);
            checksums.put(CLASSIFIER + "/" + file, Hashing.sha256().hashString(text, StandardCharsets.UTF_8).toString());
        }
        return checksums.buildOrThrow();
    }

    private URLClassLoader loader()
            throws IOException
    {
        return new URLClassLoader(new URL[] {jar.toUri().toURL()}, null);
    }
}
