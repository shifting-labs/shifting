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
package io.github.shiftinglabs.shifting.app.service.github;

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.app.git.command.GitCommandRunner;
import io.github.shiftinglabs.shifting.app.process.Executables;
import io.github.shiftinglabs.shifting.app.service.hosting.HostingCli;
import io.github.shiftinglabs.shifting.app.service.hosting.HostingConnectionService;
import io.github.shiftinglabs.shifting.core.hosting.HostingProvider;
import io.github.shiftinglabs.shifting.core.hosting.HostingServer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatusCode;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static com.google.common.base.Preconditions.checkArgument;
import static java.util.Objects.requireNonNull;

/**
 * Third way to fill the GitHub credential slot: borrow the token the
 * {@code gh} CLI already holds. Useful when an org blocks classic /
 * fine-grained PATs but has approved the GitHub CLI OAuth app — the
 * user's {@code gh} works, so the app can work off the same bearer.
 *
 * It is GitHub's hosting CLI: a GitHub account connected through it saves
 * the CLI as its source, and {@link HostingConnectionService} reads the
 * live token through here.
 */
@Service
public class GhCliService
        implements HostingCli
{
    private static final Logger log = LoggerFactory.getLogger(GhCliService.class);

    /** How long a live token read is reused. Short enough that a
     *  {@code gh auth login} rotation heals within a coffee break, long
     *  enough that one dashboard refresh reads the keychain once. */
    private static final Duration TOKEN_TTL = Duration.ofMinutes(5);

    /** {@code gh auth token} reads the keychain; 20 s covers a slow keychain
     *  prompt without hanging a click. */
    private static final Duration TIMEOUT = Duration.ofSeconds(20);
    private static final int MAX_OUTPUT_BYTES = 8 * 1024;

    /** A packaged Electron app inherits the GUI's minimal PATH
     *  (/usr/bin:/bin:/usr/sbin:/sbin), so the usual install locations are
     *  probed explicitly before falling back to PATH. */
    private static final String PREFERRED_DIRECTORIES = "/opt/homebrew/bin:/usr/local/bin:";

    private final GitCommandRunner processRunner;
    private final AtomicReference<CachedToken> cached = new AtomicReference<>();

    public GhCliService(GitCommandRunner processRunner)
    {
        this.processRunner = requireNonNull(processRunner, "processRunner is null");
    }

    @Override
    public HostingProvider provider()
    {
        return HostingProvider.GITHUB;
    }

    /** Shifting does not drive {@code gh auth login}; connecting needs a {@code gh} that is already signed in to github.com. */
    @Override
    public void login(HostingServer server)
    {
        readToken(server);
    }

    @Override
    public String readToken(HostingServer server)
    {
        checkArgument(server.equals(HostingServer.GITHUB_COM), "The GitHub CLI signs in to github.com only");
        return readToken();
    }

    /** Absolute path to the {@code gh} binary, or empty when it isn't installed. */
    public Optional<String> findBinary()
    {
        return Executables.onPath("gh", PREFERRED_DIRECTORIES + System.getenv().getOrDefault("PATH", "")).map(Path::toString);
    }

    /**
     * Reads {@code gh}'s current token. Throws 503 when {@code gh}
     * isn't installed, or 502 when it is installed but not logged in.
     */
    public String readToken()
    {
        return readToken(findBinary().orElseThrow(() -> new ResponseStatusException(
                HttpStatusCode.valueOf(503),
                "The GitHub CLI (gh) isn't installed, or isn't in a location Shifting looks in "
                        + "(/opt/homebrew/bin, /usr/local/bin, or PATH).")));
    }

    /**
     * Binary-path seam so the read is testable without a real gh on disk. A read is cached for {@link #TOKEN_TTL}, so a dashboard
     * refresh of dozens of API calls doesn't start a keychain-reading process for each; a failed read is not cached.
     */
    String readToken(String executable)
    {
        CachedToken hit = cached.get();
        if (hit != null && Duration.between(hit.readAt(), Instant.now()).compareTo(TOKEN_TTL) < 0) {
            return hit.token();
        }
        String token = run(ImmutableList.of(executable, "auth", "token"));
        cached.set(new CachedToken(token, Instant.now()));
        return token;
    }

    /** Runs one gh subcommand and returns its trimmed stdout. */
    private String run(List<String> argv)
    {
        GitCommandRunner.Result result;
        try {
            // gh resolves its config from HOME; the home dir is also a working
            // dir that always exists, unlike any repo path.
            result = processRunner.runCommand(Path.of(System.getProperty("user.home")), argv, TIMEOUT, MAX_OUTPUT_BYTES);
        }
        catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ResponseStatusException(HttpStatusCode.valueOf(503), "gh invocation interrupted", e);
        }
        String output = result.output().strip();
        if (result.truncated()) {
            output += "\n…[truncated]";
        }
        if (result.exitCode() != 0) {
            // The runner folds stderr into stdout, so `output` carries gh's own
            // guidance ("To get started with GitHub CLI, please run: gh auth login").
            String detail = !output.isEmpty() ? output : "exit code " + result.exitCode();
            log.warn("gh {} failed: {}", argv.subList(1, argv.size()), detail);
            throw new ResponseStatusException(HttpStatusCode.valueOf(502), "The GitHub CLI couldn't provide a token: " + detail);
        }
        if (output.isEmpty()) {
            throw new ResponseStatusException(HttpStatusCode.valueOf(502), "The GitHub CLI returned nothing for `gh " + String.join(" ", argv.subList(1, argv.size())) + "`.");
        }
        return output;
    }

    private record CachedToken(String token, Instant readAt) {}
}
