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
package io.github.shiftinglabs.shifting.integration.google.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import com.google.common.io.MoreFiles;
import com.google.common.io.RecursiveDeleteOption;
import io.github.shiftinglabs.shifting.core.process.Utf8LineBuffer;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.IntConsumer;
import java.util.stream.Stream;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.base.Preconditions.checkState;
import static java.nio.charset.StandardCharsets.UTF_8;
import static java.util.Objects.requireNonNull;

/** Owns a local connector process, never a Gemini model session or OAuth credentials. */
public class WorkspaceConnector
{
    private static final String SOURCE = "https://github.com/gemini-cli-extensions/workspace";
    private static final String REVISION = "089927ead01433f38c65c12cdcd2ed9a18165277";
    private static final Set<String> TOOLS = ImmutableSet.of("people_getMe", "gmail_search", "gmail_get", "calendar_list", "calendar_listEvents",
            "gmail_modify", "gmail_send", "gmail_createDraft", "gmail_sendDraft", "gmail_downloadAttachment", "calendar_getEvent", "calendar_createEvent",
            "calendar_updateEvent", "calendar_deleteEvent", "calendar_respondToEvent");
    static final int LINE_LIMIT = 8 * 1024 * 1024;
    private static final int OUTPUT_LIMIT = 16 * 1024;
    private final ObjectMapper mapper;
    private final Path directory;
    private final String node;
    private final String npm;

    public WorkspaceConnector(ObjectMapper mapper, Path directory, String node, String npm)
    {
        this.mapper = requireNonNull(mapper, "mapper is null");
        this.directory = requireNonNull(directory, "directory is null").toAbsolutePath().normalize();
        this.node = requireNonNull(node, "node is null");
        this.npm = requireNonNull(npm, "npm is null");
    }

    public boolean installed()
    {
        return Files.isRegularFile(directory.resolve("workspace-server/dist/index.js"));
    }

    /**
     * Gets the extension when it is missing, installs its packages, and checks the build: the three steps that {@code step} is told
     * of as each starts. Running it on an installed connector repairs its packages in place; accounts stay signed in.
     */
    public void install(IntConsumer step)
    {
        step.accept(1);
        // Reuse the user's extension without replacing an existing checkout or changing its auto-update policy.
        if (!Files.isRegularFile(directory.resolve("gemini-extension.json"))) {
            // Git fetches the pinned revision directly, so the user needs no Gemini CLI. -f lets a retry overwrite a half-finished checkout.
            String error = "Could not download the Google connector. Check your network, then retry.";
            run(ImmutableList.of("git", "init", "-q", directory.toString()), Path.of(System.getProperty("user.home")), error);
            run(ImmutableList.of("git", "fetch", "-q", "--depth", "1", SOURCE, REVISION), directory, error);
            run(ImmutableList.of("git", "checkout", "-q", "-f", "FETCH_HEAD"), directory, error);
        }
        checkState(Files.isRegularFile(directory.resolve("gemini-extension.json")), "The Google Workspace extension was not found after installation.");
        step.accept(2);
        run(ImmutableList.of(npm, Files.isRegularFile(directory.resolve("package-lock.json")) ? "ci" : "install", "--no-audit", "--no-fund"),
                directory, "Connector setup failed. Check Node.js, npm and your network, then retry.");
        step.accept(3);
        checkState(installed(), "The Google connector did not finish building. Retry installation.");
    }

    /** Clears one account's sign-in on this Mac: its Keychain items and its encrypted-file fallback. Google keeps the grant. */
    public void forget(String profile)
    {
        checkArgument(profile != null && profile.matches("[a-f0-9-]{36}"), "Invalid Google profile.");
        String service = "io.github.shifting-labs.shifting.google." + profile;
        // keytar keeps one item per stored key under the service; the security tool deletes one match a call.
        for (int attempt = 0; attempt < 8; attempt++) {
            try {
                Process process = new ProcessBuilder("/usr/bin/security", "delete-generic-password", "-s", service)
                        .redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start();
                if (!process.waitFor(10, TimeUnit.SECONDS) || process.exitValue() != 0) {
                    process.destroyForcibly();
                    break;
                }
            }
            catch (IOException failure) {
                break;
            }
            catch (InterruptedException failure) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        deleteTree(accountRoot(profile));
    }

    private static Path accountRoot(String profile)
    {
        return Path.of(System.getProperty("user.home"), "Library", "Application Support", "Shifting", "google-accounts", profile);
    }

    private static void deleteTree(Path root)
    {
        if (!Files.exists(root, LinkOption.NOFOLLOW_LINKS)) {
            return;
        }
        try {
            MoreFiles.deleteRecursively(root, RecursiveDeleteOption.ALLOW_INSECURE);
        }
        catch (IOException failure) {
            throw new IllegalStateException("Could not clear this account's sign-in files. Remove them from " + root + " and retry.");
        }
    }

    // The upstream extension hard-codes one credential namespace. Isolate both Keychain and its encrypted-file fallback without editing the installation.
    // Its import() of keytar would resolve from the profile path and miss, dropping to the fallback, whose key includes the hostname, which changes with the network.
    static final String PROFILE_BOOTSTRAP = """
            const fs = require('node:fs'), path = require('node:path'), Module = require('node:module');
            const [entry, root, profile] = process.argv.slice(-3);
            const allowed = new Set(['PATH', 'HOME', 'TMPDIR', 'LANG', 'LC_ALL', 'BROWSER', 'HTTP_PROXY', 'HTTPS_PROXY', 'NO_PROXY']);
            for (const key of Object.keys(process.env)) if (!allowed.has(key)) delete process.env[key];
            if (!/^[a-f0-9-]{36}$/.test(profile)) throw new Error('Invalid Google profile');
            let source = fs.readFileSync(entry, 'utf8');
            const marker = '"gemini-cli-workspace-oauth"';
            if (source.split(marker).length !== 2) throw new Error('Unsupported Workspace connector credential layout. Repair connector.');
            source = source.replace(marker, JSON.stringify('io.github.shifting-labs.shifting.google.' + profile));
            const emailScope = '"userinfo.profile"';
            if (source.split(emailScope).length !== 2) throw new Error('Unsupported Workspace connector identity scope layout. Repair connector.');
            source = source.replace(emailScope, '"userinfo.profile","userinfo.email"').replace('import("keytar")', 'require("keytar")');
            const filename = path.join(root, 'workspace-server/dist/index.js');
            fs.mkdirSync(path.dirname(filename), { recursive: true, mode: 0o700 });
            fs.writeFileSync(path.join(root, 'gemini-extension.json'), '{}', { mode: 0o600 });
            const mod = new Module(filename);
            mod.filename = filename;
            mod.paths = Module._nodeModulePaths(path.dirname(entry));
            mod._compile(source, filename);
            """;

    /** Shifting's connector script on disk, which agent tasks run with an account's profile. */
    public Path bootstrap()
    {
        return Path.of(System.getProperty("user.home"), "Library", "Application Support", "Shifting", "google-accounts", "connector.cjs");
    }

    /**
     * The command that runs the connector as one account, for an MCP server an agent task uses. The script is written beside the profiles
     * so the server's arguments stay short; it is the same one Shifting runs inline.
     */
    public List<String> agentCommand(String profile)
    {
        checkArgument(profile != null && profile.matches("[a-f0-9-]{36}"), "Invalid Google profile.");
        Path script = bootstrap();
        try {
            Files.createDirectories(script.getParent(), PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
            if (!Files.isRegularFile(script, LinkOption.NOFOLLOW_LINKS) || !Files.readString(script).equals(PROFILE_BOOTSTRAP)) {
                Files.writeString(script, PROFILE_BOOTSTRAP);
                Files.setPosixFilePermissions(script, PosixFilePermissions.fromString("rw-------"));
            }
        }
        catch (IOException failure) {
            throw new IllegalStateException("Could not write the Google connector script for agents.");
        }
        return ImmutableList.<String>builder().add(command(ImmutableList.of(node), System.getenv()).command().getFirst())
                .add(script.toString(), directory.resolve("workspace-server/dist/index.js").toString(), accountRoot(profile).toString(), profile).build();
    }

    public List<String> profileCommand(String profile)
    {
        checkArgument(profile != null && profile.matches("[a-f0-9-]{36}"), "Invalid Google profile.");
        Path root = accountRoot(profile);
        return command(ImmutableList.of(node, "-e", PROFILE_BOOTSTRAP, directory.resolve("workspace-server/dist/index.js").toString(), root.toString(), profile),
                System.getenv()).command();
    }

    public Session open(String profile, boolean interactive)
    {
        return open(profile, interactive, () -> {});
    }

    public Session open(String profile, boolean interactive, Runnable authenticationRequired)
    {
        checkState(installed(), "Install the Google connector in Settings first.");
        try {
            ProcessBuilder builder = command(profileCommand(profile), System.getenv());
            builder.directory(directory.toFile()).redirectError(ProcessBuilder.Redirect.DISCARD);
            if (!interactive) {
                // Refresh and agent reads must never open an unexpected login window.
                builder.environment().put("BROWSER", "www-browser");
            }
            return new Session(builder.start(), mapper, interactive ? Duration.ofMinutes(6) : Duration.ofSeconds(45), authenticationRequired);
        }
        catch (IOException failure) {
            throw new IllegalStateException("Cannot start the Google connector. Check that Node.js is installed.");
        }
    }

    private static void run(List<String> command, Path cwd, String error)
    {
        Process process = null;
        try {
            process = command(command, System.getenv()).directory(cwd.toFile()).redirectErrorStream(true).start();
            process.getOutputStream().close();
            Process started = process;
            // The tail of the output is the reason shown when setup fails; the rest is dropped as it arrives.
            StringBuilder tail = new StringBuilder();
            Thread reader = Thread.ofVirtual().start(() -> {
                try (var input = started.getInputStream()) {
                    byte[] bytes = new byte[8192];
                    int length;
                    while ((length = input.read(bytes)) != -1) {
                        synchronized (tail) {
                            tail.append(new String(bytes, 0, length, UTF_8));
                            if (tail.length() > OUTPUT_LIMIT) {
                                tail.delete(0, tail.length() - OUTPUT_LIMIT);
                            }
                        }
                    }
                }
                catch (IOException ignored) {
                    // The exit code decides; a closed stream only ends the tail early.
                }
            });
            boolean finished = process.waitFor(10, TimeUnit.MINUTES);
            reader.join(Duration.ofSeconds(2));
            if (!finished || process.exitValue() != 0) {
                String output;
                synchronized (tail) {
                    output = tail.toString().strip();
                }
                throw new IllegalStateException(output.isEmpty() ? error : error + "\n" + output);
            }
        }
        catch (IOException failure) {
            throw new IllegalStateException(error);
        }
        catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Google connector setup was interrupted.");
        }
        finally {
            if (process != null) {
                stop(process);
            }
        }
    }

    private static void stop(Process process)
    {
        try {
            process.descendants().forEach(ProcessHandle::destroyForcibly);
        }
        finally {
            process.destroyForcibly();
        }
    }

    static ProcessBuilder command(List<String> arguments, Map<String, String> environment)
    {
        // Finder does not inherit Homebrew's PATH. Resolve the executable as well as the PATH used by npm's Node shebang.
        String path = environment.getOrDefault("PATH", "/usr/bin:/bin") + ":/opt/homebrew/bin:/usr/local/bin";
        String executable = arguments.getFirst();
        if (!executable.contains("/")) {
            executable = Stream.of(path.split(":"))
                    .filter(value -> !value.isBlank() && Path.of(value).isAbsolute())
                    .map(value -> Path.of(value).resolve(arguments.getFirst()))
                    .filter(value -> Files.isRegularFile(value) && Files.isExecutable(value))
                    .map(Path::toString).findFirst().orElse(executable);
        }
        ProcessBuilder builder = new ProcessBuilder(ImmutableList.<String>builder().add(executable).addAll(arguments.subList(1, arguments.size())).build());
        // The sidecar's desktop token and model credentials must not become connector or npm environment variables.
        builder.environment().clear();
        builder.environment().putAll(environment);
        builder.environment().keySet().retainAll(ImmutableSet.of("PATH", "HOME", "TMPDIR", "TMP", "TEMP", "LANG", "LC_ALL",
                "HTTP_PROXY", "HTTPS_PROXY", "NO_PROXY", "http_proxy", "https_proxy", "no_proxy", "SSL_CERT_FILE", "NODE_EXTRA_CA_CERTS"));
        builder.environment().put("PATH", path);
        return builder;
    }

    public static class Session
            implements AutoCloseable
    {
        private final Process process;
        private final ObjectMapper mapper;
        private final Duration timeout;
        private final Runnable authenticationRequired;
        private static final int MOST_CALLS = 32;
        private final ArrayBlockingQueue<JsonNode> responses = new ArrayBlockingQueue<>(2 * MOST_CALLS);
        private int sequence;

        Session(Process process, ObjectMapper mapper, Duration timeout, Runnable authenticationRequired)
        {
            this.process = requireNonNull(process, "process is null");
            this.mapper = requireNonNull(mapper, "mapper is null");
            this.timeout = requireNonNull(timeout, "timeout is null");
            this.authenticationRequired = requireNonNull(authenticationRequired, "authenticationRequired is null");
            Thread.ofVirtual().name("google-workspace-output").start(this::read);
            try {
                JsonNode initialized = request("initialize", ImmutableMap.of("protocolVersion", "2024-11-05", "capabilities", ImmutableMap.of(),
                        "clientInfo", ImmutableMap.of("name", "Shifting", "version", "1")));
                checkState(initialized.path("capabilities").has("tools"), "The Google connector does not provide tools.");
                send(ImmutableMap.of("jsonrpc", "2.0", "method", "notifications/initialized"));
            }
            catch (RuntimeException failure) {
                close();
                throw failure;
            }
        }

        public boolean alive()
        {
            return process.isAlive();
        }

        public JsonNode call(String tool, Map<String, Object> arguments)
        {
            return calls(ImmutableList.of(new Call(tool, arguments))).getFirst();
        }

        /**
         * Sends every call before reading any answer, so the connector runs them together instead of one after another. The results
         * come back in the calls' order.
         */
        public List<JsonNode> calls(List<Call> calls)
        {
            checkArgument(calls.size() <= MOST_CALLS, "Too many Google calls at once.");
            for (Call call : calls) {
                checkArgument(TOOLS.contains(call.tool()), "This Google tool is not available in Shifting.");
            }
            List<JsonNode> results = requests("tools/call", calls.stream()
                    .map(call -> (Map<String, Object>) ImmutableMap.<String, Object>of("name", call.tool(), "arguments", call.arguments()))
                    .toList());
            ImmutableList.Builder<JsonNode> data = ImmutableList.builder();
            for (int index = 0; index < calls.size(); index++) {
                data.add(data(calls.get(index).tool(), results.get(index)));
            }
            return data.build();
        }

        private JsonNode data(String tool, JsonNode result)
        {
            String text = "";
            for (JsonNode content : result.path("content")) {
                if (content.path("type").asText().equals("text")) {
                    text = content.path("text").asText();
                    break;
                }
            }
            if (result.path("isError").asBoolean()) {
                throw new GoogleCallException(tool, text);
            }
            JsonNode data;
            try {
                data = text.isEmpty() ? null : mapper.readTree(text);
            }
            catch (IOException failure) {
                throw new IllegalStateException("The Google connector returned an unreadable result.");
            }
            checkState(data != null, "The Google connector returned no data.");
            // Some upstream tools return errors as ordinary JSON text instead of MCP isError.
            if (data.has("error")) {
                JsonNode error = data.path("error");
                throw new GoogleCallException(tool, error.isTextual() ? error.asText() : error.toString());
            }
            return data;
        }

        private JsonNode request(String method, Map<String, Object> params)
        {
            return requests(method, ImmutableList.of(params)).getFirst();
        }

        private List<JsonNode> requests(String method, List<Map<String, Object>> params)
        {
            Map<Integer, Integer> positions = new HashMap<>();
            for (Map<String, Object> each : params) {
                int id = ++sequence;
                positions.put(id, positions.size());
                send(ImmutableMap.of("jsonrpc", "2.0", "id", id, "method", method, "params", each));
            }
            JsonNode[] results = new JsonNode[params.size()];
            long deadline = System.nanoTime() + timeout.toNanos();
            try {
                while (!positions.isEmpty() && System.nanoTime() < deadline) {
                    JsonNode response = responses.poll(Math.min(TimeUnit.SECONDS.toNanos(1), deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
                    if (response != null && response.path("method").asText().equals("notifications/message")) {
                        authenticationRequired.run();
                    }
                    Integer position = response == null ? null : positions.remove(response.path("id").asInt(-1));
                    if (position != null) {
                        checkState(!response.has("error") && response.has("result"), "Google connector request failed. Reconnect in Settings.");
                        results[position] = response.path("result");
                    }
                    checkState(process.isAlive() || !responses.isEmpty() || positions.isEmpty(), "The Google connector stopped. Reinstall it in Settings and try again.");
                }
                if (positions.isEmpty()) {
                    return Arrays.asList(results);
                }
                throw new IllegalStateException("Google did not respond in time. Complete browser sign-in or try again.");
            }
            catch (InterruptedException failure) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Google request was interrupted.");
            }
        }

        private void send(Map<String, Object> message)
        {
            try {
                process.getOutputStream().write((mapper.writeValueAsString(message) + "\n").getBytes(UTF_8));
                process.getOutputStream().flush();
            }
            catch (IOException failure) {
                throw new IllegalStateException("The Google connector connection closed.");
            }
        }

        private void read()
        {
            Utf8LineBuffer lines = new Utf8LineBuffer(LINE_LIMIT, line -> {
                try {
                    JsonNode value = mapper.readTree(line);
                    if (value != null && (value.has("id") || value.path("method").asText().equals("notifications/message")
                            && value.path("params").path("data").asText().equals("Waiting for authentication... Check your browser."))) {
                        checkState(responses.offer(value), "Too many Google connector responses.");
                    }
                }
                catch (IOException failure) {
                    throw new IllegalStateException("Invalid Google connector response.");
                }
            });
            try (var input = process.getInputStream()) {
                byte[] bytes = new byte[8192];
                int length;
                while ((length = input.read(bytes)) != -1) {
                    lines.accept(ByteBuffer.wrap(bytes, 0, length));
                }
                lines.finish();
            }
            catch (IOException | RuntimeException failure) {
                stop(process);
            }
        }

        @Override
        public void close()
        {
            stop(process);
        }

        /** One connector tool call. */
        public record Call(String tool, Map<String, Object> arguments)
        {
            public Call
            {
                requireNonNull(tool, "tool is null");
                arguments = ImmutableMap.copyOf(requireNonNull(arguments, "arguments is null"));
            }
        }
    }
}
