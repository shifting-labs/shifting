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
import com.google.common.collect.Streams;
import io.github.shiftinglabs.codej.SessionOptions;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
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
    private static final List<String> BESIDE_THE_KEY = ImmutableList.of("desktop-session-token", "session-token", "host-link", "claude-token", "google-accounts",
            "browser-passwords.json", "Cookies", "Partitions", "chat-unsent.json");
    /** Folders with a home for each account. An agent's tools work with the rest of its own home, such as long outputs kept there, so only the sign-ins are closed. */
    private static final List<String> ACCOUNTS = ImmutableList.of("codex-home/accounts", "codex-home/deepseek", "claude-home/accounts");
    /** An agent's own sign-in, and those of the tool servers it's connected to. */
    private static final List<String> SIGN_INS = ImmutableList.of("auth.json", ".credentials.json");
    /** Antigravity's own homes, which nothing else works with. */
    private static final List<String> ANTIGRAVITY_HOMES = ImmutableList.of("agent-runtime/agent-sdk/antigravity", "agent-runtime/agent-sdk/antigravity-accounts");
    private final Path key;
    private final List<Path> paths;

    public ClosedFiles(@Value("${shifting.credentials.key-file}") String credentialKey, @Value("${spring.datasource.url}") String databaseUrl)
    {
        this.key = Path.of(credentialKey);
        this.paths = Streams.concat(Stream.of(key), BESIDE_THE_KEY.stream().map(key::resolveSibling), databaseFile(databaseUrl).stream()
                .flatMap(file -> Stream.of("", "-wal", "-shm").map(end -> Path.of(file + end)))).collect(toImmutableList());
    }

    /** What's closed to a session on this lane that starts now, with the sign-in of each account there is now. */
    public List<Path> paths(AgentLaneId lane)
    {
        ImmutableList.Builder<Path> closed = ImmutableList.<Path>builder().addAll(paths);
        Stream.concat(Stream.of("codex-home", "claude-home").map(key::resolveSibling), ACCOUNTS.stream().flatMap(folder -> homes(key.resolveSibling(folder)).stream()))
                .forEach(home -> SIGN_INS.forEach(file -> closed.add(home.resolve(file))));
        // Antigravity's sandbox holds the whole agent, which reads its own sign-in there. It opens no other account's home to begin with.
        if (!lane.usesAntigravity()) {
            ANTIGRAVITY_HOMES.forEach(home -> closed.add(key.resolveSibling(home)));
        }
        return closed.build();
    }

    private static List<Path> homes(Path folder)
    {
        try (DirectoryStream<Path> homes = Files.newDirectoryStream(folder)) {
            return ImmutableList.copyOf(homes);
        }
        catch (IOException none) {
            return ImmutableList.of();
        }
    }

    /** Options for a session on this lane in a checkout, with these files closed to it. */
    public SessionOptions.Builder in(Path checkout, AgentLaneId lane)
    {
        SessionOptions.Builder options = SessionOptions.in(checkout);
        paths(lane).forEach(options::denyRead);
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
