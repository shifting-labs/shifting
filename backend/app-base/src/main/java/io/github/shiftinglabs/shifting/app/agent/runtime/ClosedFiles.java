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
package io.github.shiftinglabs.shifting.app.agent.runtime;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.Iterables;
import com.google.common.collect.Streams;
import io.github.shiftinglabs.codej.SessionOptions;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import static com.google.common.collect.ImmutableList.toImmutableList;

/**
 * Files no agent's session may read: the key opens every credential Shifting saves, the database holds every saved ticket and page, a
 * session token speaks for the person, a task host's folder has the keys it's known by, and the rest are the person's sign-ins: with their agents,
 * with Google and on the web, and what they wrote in chat and haven't sent.
 */
@Component
public class ClosedFiles
{
    /** Beside the key in the data folder: the token {@code dev.sh} leaves for its shell, and a task host's own with the folder of its phone part. */
    private static final List<String> BESIDE_THE_KEY = ImmutableList.of("desktop-session-token", "session-token", "host-link", "claude-token", "claude-home/.credentials.json",
            "codex-home/auth.json", "google-accounts", "browser-passwords.json", "Cookies", "Partitions", "chat-unsent.json");
    private final Path codexAccounts;
    private final List<Path> paths;

    public ClosedFiles(@Value("${shifting.credentials.key-file}") String credentialKey, @Value("${spring.datasource.url}") String databaseUrl)
    {
        Path key = Path.of(credentialKey);
        this.codexAccounts = key.resolveSibling("codex-home/accounts");
        this.paths = Streams.concat(Stream.of(key), BESIDE_THE_KEY.stream().map(key::resolveSibling), databaseFile(databaseUrl).stream()
                .flatMap(file -> Stream.of("", "-wal", "-shm").map(end -> Path.of(file + end)))).collect(toImmutableList());
    }

    /** With the sign-in of each Codex account there is now: the rest of its folder is what Codex itself works with. */
    public List<Path> paths()
    {
        try (DirectoryStream<Path> accounts = Files.newDirectoryStream(codexAccounts)) {
            return ImmutableList.<Path>builder().addAll(paths).addAll(Iterables.transform(accounts, account -> account.resolve("auth.json"))).build();
        }
        catch (IOException none) {
            return paths;
        }
    }

    /** Options for a session in a checkout, with these files closed to it. */
    public SessionOptions.Builder in(Path checkout)
    {
        SessionOptions.Builder options = SessionOptions.in(checkout);
        paths().forEach(options::denyRead);
        return options;
    }

    /** The database's own file; empty for one in memory. */
    public static Optional<Path> databaseFile(String url)
    {
        String prefix = "jdbc:sqlite:";
        if (!url.startsWith(prefix)) {
            return Optional.empty();
        }
        String file = url.substring(prefix.length()).split("\\?", 2)[0];
        return file.isBlank() || file.startsWith(":memory:") ? Optional.empty() : Optional.of(Path.of(file));
    }
}
