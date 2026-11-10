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

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.hash.Hashing;
import com.google.common.hash.HashingInputStream;
import com.google.common.io.MoreFiles;
import com.google.common.io.RecursiveDeleteOption;
import io.github.shiftinglabs.codej.AgentException;
import io.github.shiftinglabs.codej.Codex;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;

import static java.util.Objects.requireNonNull;

/**
 * The pinned Codex from the {@code shifting-codej-binary} jar for this Mac. It is unpacked once into a cache folder named by its
 * version and checksums, and every file is checked against the checksums this library records before Codex runs from there.
 */
final class CodexBinary
{
    static final String GROUP = "io.github.shifting-labs";
    static final String ARTIFACT = "shifting-codej-binary";
    /** The launcher reads its layout from {@code codex-package.json}: the binaries in {@code bin}, ripgrep in {@code codex-path}. */
    static final List<String> FILES = ImmutableList.of("codex-package.json", "bin/codex", "bin/codex-code-mode-host", "codex-path/rg");
    private static final Path CACHE = Path.of(System.getProperty("user.home"), "Library", "Caches", "shifting-codej", "codex");

    private CodexBinary() {}

    static String classifier()
    {
        return System.getProperty("os.arch").equals("aarch64") ? "osx-aarch_64" : "osx-x86_64";
    }

    static String coordinates()
    {
        return GROUP + ":" + ARTIFACT + ":" + Codex.VERSION + ":" + classifier();
    }

    /** The executable for this Mac, or empty when its binary jar is not on the classpath. */
    static Optional<Path> unpack()
    {
        return unpack(CodexBinary.class.getClassLoader(), classifier(), recordedChecksums(), CACHE);
    }

    /**
     * @throws AgentException when a file does not match its recorded checksum, or cannot be unpacked
     */
    static Optional<Path> unpack(ClassLoader loader, String classifier, Map<String, String> checksums, Path cache)
    {
        if (loader.getResource(resource(classifier, "bin/codex")) == null) {
            return Optional.empty();
        }
        if (!FILES.stream().allMatch(file -> checksums.containsKey(classifier + "/" + file))) {
            throw new AgentException("This library records no checksums of Codex " + Codex.VERSION + " for " + classifier);
        }
        List<String> expected = FILES.stream().map(file -> checksums.get(classifier + "/" + file)).collect(ImmutableList.toImmutableList());
        String folder = Codex.VERSION + "-" + Hashing.sha256().hashString(String.join("\n", expected), StandardCharsets.UTF_8).toString().substring(0, 12);
        Path target = cache.resolve(folder);
        try {
            if (!matches(target, expected)) {
                Files.createDirectories(cache);
                Path unpacked = Files.createTempDirectory(cache, folder + "-");
                try {
                    for (int index = 0; index < FILES.size(); index++) {
                        copy(loader, classifier, FILES.get(index), unpacked, expected.get(index));
                    }
                }
                catch (IOException | RuntimeException failure) {
                    MoreFiles.deleteRecursively(unpacked, RecursiveDeleteOption.ALLOW_INSECURE);
                    throw failure;
                }
                replace(unpacked, target);
                if (!matches(target, expected)) {
                    throw new AgentException("The unpacked Codex " + Codex.VERSION + " in " + target + " does not match its checksums");
                }
            }
        }
        catch (IOException failure) {
            throw new AgentException("Codex " + Codex.VERSION + " could not be unpacked into " + cache, failure);
        }
        return Optional.of(target.resolve("bin/codex"));
    }

    private static void copy(ClassLoader loader, String classifier, String file, Path unpacked, String checksum)
            throws IOException
    {
        Path destination = unpacked.resolve(file);
        Files.createDirectories(destination.getParent());
        try (InputStream source = requireNonNull(loader.getResourceAsStream(resource(classifier, file)), () -> "The binary jar has no " + file);
                HashingInputStream hashing = new HashingInputStream(Hashing.sha256(), source)) {
            Files.copy(hashing, destination);
            if (!hashing.hash().toString().equals(checksum)) {
                throw new AgentException("The binary jar's " + file + " does not match the checksum this library records for Codex " + Codex.VERSION);
            }
        }
        if (!file.endsWith(".json")) {
            Files.setPosixFilePermissions(destination, PosixFilePermissions.fromString("r-x------"));
        }
    }

    /** Another program may unpack the same release at once; whichever folder lands first is checked and kept. */
    private static void replace(Path unpacked, Path target)
            throws IOException
    {
        if (Files.exists(target)) {
            MoreFiles.deleteRecursively(target, RecursiveDeleteOption.ALLOW_INSECURE);
        }
        try {
            Files.move(unpacked, target, StandardCopyOption.ATOMIC_MOVE);
        }
        catch (FileAlreadyExistsException landed) {
            MoreFiles.deleteRecursively(unpacked, RecursiveDeleteOption.ALLOW_INSECURE);
        }
    }

    private static boolean matches(Path folder, List<String> expected)
            throws IOException
    {
        for (int index = 0; index < FILES.size(); index++) {
            Path file = folder.resolve(FILES.get(index));
            if (!Files.isRegularFile(file) || !MoreFiles.asByteSource(file).hash(Hashing.sha256()).toString().equals(expected.get(index))) {
                return false;
            }
        }
        return true;
    }

    private static String resource(String classifier, String file)
    {
        return "codex/" + classifier + "/" + file;
    }

    private static Map<String, String> recordedChecksums()
    {
        Properties properties = new Properties();
        try (InputStream recorded = requireNonNull(CodexBinary.class.getResourceAsStream("codex-checksums.properties"), "checksums are missing")) {
            properties.load(recorded);
        }
        catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
        return properties.stringPropertyNames().stream().collect(ImmutableMap.toImmutableMap(name -> name, properties::getProperty));
    }
}
