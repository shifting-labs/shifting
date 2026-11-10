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
package com.bytequay.agent.sdk.impl;

import com.bytequay.agent.Agent;
import com.bytequay.agent.AgentException;
import com.bytequay.agent.AgentStatus;
import com.bytequay.agent.Capabilities;
import com.bytequay.agent.Claude;
import com.bytequay.agent.Codex;
import com.bytequay.agent.Limits;
import com.bytequay.agent.Model;
import com.bytequay.agent.Session;
import com.bytequay.agent.SessionOptions;
import com.bytequay.agent.SessionRef;
import com.bytequay.agent.cli.claude.ClaudeCliDriver;
import com.bytequay.agent.cli.claude.ClaudeGateway;
import com.bytequay.agent.cli.claude.ClaudeHome;
import com.bytequay.agent.cli.codex.CodexCliDriver;
import com.bytequay.agent.cli.codex.CodexGateway;
import com.bytequay.agent.cli.codex.CodexHome;
import com.bytequay.agent.cli.mcp.PermissionBroker;
import com.bytequay.agent.spi.AgentCapabilities;
import com.bytequay.agent.spi.AgentDriver;
import com.bytequay.agent.spi.AgentLaneId;
import com.bytequay.agent.spi.AgentPermissionScope;
import com.bytequay.agent.spi.AgentProviderStatus;
import com.bytequay.agent.spi.AgentSessionRef;
import com.bytequay.agent.spi.ProviderModel;
import com.bytequay.agent.spi.ProviderQuotaSnapshot;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSet;
import com.google.common.hash.Hashing;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static java.util.Objects.requireNonNull;

/** An {@link Agent} over one of the provider drivers. Not public API: {@code Codex} and {@code Claude} build it. */
public final class DriverAgent
        implements Agent
{
    private static final Path DEFAULT_STATE = Path.of(System.getProperty("user.home"), "Library", "Application Support", "shifting-codej");
    private static final Executor VIRTUAL_THREADS = command -> Thread.ofVirtual().start(command);
    private static final Executor DIRECT = Runnable::run;

    private final AgentDriver driver;
    private final String provider;
    private final StateFolder state;
    /** This run's sessions whose process could not be shown stopped, until a later close shows it; the next run's recovery checks the rest. */
    private final Set<DriverSession> unstopped = ConcurrentHashMap.newKeySet();
    /** What closing the agent closes after its sessions: the driver and broker it built, never a driver its caller keeps. */
    private final List<AutoCloseable> owned;
    private final Executor callbacks;
    /** Where a finished driver turn is settled: off the driver's thread, since settling takes the session's lock. */
    private final Executor settling;
    private final UnaryOperator<AgentPermissionScope> sandbox;
    /** Why no session can start, when the agent has no CLI to run. */
    private final Optional<String> unavailable;
    /** The release this library is tested with, for a CLI the caller chose that may be newer. */
    private final Optional<String> testedVersion;
    private final Set<DriverSession> sessions = ConcurrentHashMap.newKeySet();
    private volatile Optional<List<Model>> models = Optional.empty();
    /** Whether the CLI was found ready: a driver learns what its CLI supports, such as Claude's steering, only by checking it. */
    private volatile boolean checked;

    /** A gateway's address, and its secret, read as the provider's settings say. */
    public record Gateway(URI baseUrl, Supplier<String> token)
    {
        public Gateway
        {
            requireNonNull(baseUrl, "baseUrl is null");
            requireNonNull(token, "token is null");
        }
    }

    public record CodexSettings(
            Optional<Path> executable,
            Optional<Path> home,
            Optional<Path> stateDirectory,
            Optional<String> account,
            Optional<Gateway> gateway,
            Optional<Supplier<String>> deepSeekKey,
            Optional<Executor> callbackExecutor) {}

    public record ClaudeSettings(
            Optional<Path> executable,
            Optional<Path> configDir,
            Optional<Path> stateDirectory,
            Optional<String> account,
            Optional<Gateway> gateway,
            List<String> outsideSandbox,
            List<Path> unixSockets,
            List<String> autoModeContext,
            List<String> autoModeRules,
            boolean reviewSandboxedCommands,
            Optional<Executor> callbackExecutor) {}

    DriverAgent(AgentDriver driver, String provider, StateFolder state, PermissionBroker broker, Executor callbacks, UnaryOperator<AgentPermissionScope> sandbox)
    {
        this(driver, provider, state, owned(driver, broker), callbacks, sandbox, Optional.empty(), Optional.empty(), false);
    }

    private DriverAgent(AgentDriver driver, String provider, StateFolder state, List<AutoCloseable> owned, Executor callbacks, UnaryOperator<AgentPermissionScope> sandbox,
            Optional<String> unavailable, Optional<String> testedVersion, boolean checked)
    {
        this.checked = checked;
        this.unavailable = requireNonNull(unavailable, "unavailable is null");
        this.testedVersion = requireNonNull(testedVersion, "testedVersion is null");
        this.driver = requireNonNull(driver, "driver is null");
        this.provider = requireNonNull(provider, "provider is null");
        this.state = requireNonNull(state, "state is null");
        this.owned = ImmutableList.copyOf(owned);
        this.callbacks = requireNonNull(callbacks, "callbacks is null");
        this.settling = callbacks == DIRECT ? DIRECT : VIRTUAL_THREADS;
        this.sandbox = requireNonNull(sandbox, "sandbox is null");
    }

    /**
     * An agent over a driver its caller built and keeps: closing the agent closes its sessions, not the driver. ByteQuay's lanes use this
     * until they build their agents with the public builders.
     */
    public static Agent over(AgentDriver driver, Path stateDirectory)
    {
        return over(driver, stateDirectory, UnaryOperator.identity());
    }

    /** As {@link #over(AgentDriver, Path)}, with what every session's scope gets besides its options, as {@link Claude.Builder}'s extras. */
    public static Agent over(AgentDriver driver, Path stateDirectory, UnaryOperator<AgentPermissionScope> setup)
    {
        // The caller keeps the driver and checks it before sessions start.
        return new DriverAgent(driver, provider(driver.id()), StateFolder.open(stateDirectory), ImmutableList.of(), VIRTUAL_THREADS, setup, Optional.empty(),
                Optional.empty(), true);
    }

    /**
     * As {@link #over(AgentDriver, Path, UnaryOperator)}, running every callback and settlement on the thread that caused it, for a test
     * whose driver answers on the test's own thread.
     */
    public static Agent overDirectly(AgentDriver driver, Path stateDirectory, UnaryOperator<AgentPermissionScope> setup)
    {
        return new DriverAgent(driver, provider(driver.id()), StateFolder.open(stateDirectory), ImmutableList.of(), DIRECT, setup, Optional.empty(), Optional.empty(), true);
    }

    /** How {@link #over} names a conversation its lane's driver saved, for a caller that stores the driver's parts. */
    public static SessionRef ref(AgentSessionRef reference)
    {
        return DriverSession.ref(provider(reference.laneId()), reference);
    }

    /** The driver's parts of a conversation an agent from {@link #over} names. */
    public static AgentSessionRef reference(AgentLaneId lane, SessionRef ref)
    {
        return DriverSession.reference(lane, provider(lane), ref);
    }

    private static String provider(AgentLaneId lane)
    {
        return lane.usesClaude() ? "claude" : "codex";
    }

    private static List<AutoCloseable> owned(AgentDriver driver, PermissionBroker broker)
    {
        return driver instanceof AutoCloseable closeable ? ImmutableList.of(closeable, broker) : ImmutableList.of(broker);
    }

    public static Agent codex(CodexSettings settings)
    {
        StateFolder state = StateFolder.open(settings.stateDirectory().orElse(DEFAULT_STATE));
        Path home = settings.home().orElse(state.root().resolve("codex")).toAbsolutePath();
        Optional<String> unavailable = Optional.empty();
        Optional<Path> chosen = settings.executable();
        if (chosen.isEmpty()) {
            try {
                chosen = CodexBinary.unpack();
                if (chosen.isEmpty()) {
                    unavailable = Optional.of("Codex " + Codex.VERSION + " is not on the classpath: add " + CodexBinary.coordinates()
                            + ", or set Codex.builder().executable(path)");
                }
            }
            catch (AgentException failure) {
                unavailable = Optional.of(failure.getMessage());
            }
        }
        // ponytail: without the binary the driver still needs a name; status() reports why before it would run.
        String executable = chosen.map(Path::toString).orElse("codex");
        ObjectMapper mapper = new ObjectMapper();
        PermissionBroker broker = new PermissionBroker(mapper);
        CodexCliDriver driver;
        try {
            if (settings.deepSeekKey().isPresent()) {
                Supplier<String> key = settings.deepSeekKey().orElseThrow();
                driver = CodexCliDriver.deepSeek(executable, Codex.VERSION, mapper, state.supervisor(), home, broker, lane("deepseek-key-", home), "DeepSeek",
                        () -> Optional.ofNullable(key.get()));
            }
            else if (settings.gateway().isPresent()) {
                Gateway gateway = settings.gateway().orElseThrow();
                CodexGateway codexGateway = new CodexGateway(gateway.baseUrl().toString(), () -> Optional.ofNullable(gateway.token().get()));
                driver = CodexCliDriver.gateway(executable, Codex.VERSION, mapper, state.supervisor(), CodexHome.prepare(home), broker,
                        lane(AgentLaneId.CODEX_ACCOUNT_PREFIX, home), "Codex gateway", codexGateway);
            }
            else if (settings.account().isPresent()) {
                String email = settings.account().orElseThrow();
                driver = CodexCliDriver.account(executable, Codex.VERSION, mapper, state.supervisor(), CodexHome.prepare(home), broker,
                        lane(AgentLaneId.CODEX_ACCOUNT_PREFIX, home), "Codex · " + email, email);
            }
            else {
                driver = new CodexCliDriver(executable, Codex.VERSION, mapper, state.supervisor(), CodexHome.prepare(home), broker);
            }
        }
        catch (IOException failure) {
            throw new AgentException("Codex's home could not be prepared: " + home, failure);
        }
        return new DriverAgent(driver, "codex", state, owned(driver, broker), settings.callbackExecutor().orElse(VIRTUAL_THREADS), UnaryOperator.identity(), unavailable,
                settings.executable().map(_ -> Codex.VERSION), false);
    }

    public static Agent claude(ClaudeSettings settings)
    {
        StateFolder state = StateFolder.open(settings.stateDirectory().orElse(DEFAULT_STATE));
        Path home = settings.configDir().orElse(state.root().resolve("claude")).toAbsolutePath();
        String executable = settings.executable().map(Path::toString).orElse("claude");
        ObjectMapper mapper = new ObjectMapper();
        PermissionBroker broker = new PermissionBroker(mapper);
        Optional<ClaudeGateway> gateway = settings.gateway().map(value -> new ClaudeGateway(value.baseUrl().toString(), value.token().get()));
        AgentLaneId lane = settings.account().isPresent() || gateway.isPresent() ? lane(AgentLaneId.CLAUDE_ACCOUNT_PREFIX, home) : AgentLaneId.CLAUDE_CLI;
        String label = settings.account().map(email -> "Claude · " + email).orElse(gateway.isPresent() ? "Claude gateway" : "Claude Code");
        ClaudeCliDriver driver;
        try {
            driver = new ClaudeCliDriver(executable, mapper, broker, state.supervisor(), ClaudeHome.prepare(home), lane, label, settings.account(), gateway);
        }
        catch (IOException failure) {
            throw new AgentException("Claude's config folder could not be prepared: " + home, failure);
        }
        List<String> outside = settings.outsideSandbox().stream().map(program -> program + " *").collect(toImmutableList());
        List<String> sockets = settings.unixSockets().stream().map(Path::toString).collect(toImmutableList());
        UnaryOperator<AgentPermissionScope> sandbox = scope -> {
            AgentPermissionScope reviewed = scope.withReviewer(settings.autoModeContext(), settings.autoModeRules(), settings.reviewSandboxedCommands());
            // These reach past the sandbox, so only a session that may use the network gets them.
            return reviewed.network() ? reviewed.withUnsandboxedCommands(outside).withUnixSockets(sockets) : reviewed;
        };
        return new DriverAgent(driver, "claude", state, broker, settings.callbackExecutor().orElse(VIRTUAL_THREADS), sandbox);
    }

    /** Lanes of one kind differ by home, so a ref saved under one account is told apart from another's. */
    private static AgentLaneId lane(String prefix, Path home)
    {
        return new AgentLaneId(prefix + Hashing.sha256().hashString(home.toString(), StandardCharsets.UTF_8).toString().substring(0, 12));
    }

    @Override
    public AgentStatus status()
    {
        if (unavailable.isPresent()) {
            return new AgentStatus(AgentStatus.Readiness.CLI_MISSING, Optional.empty(), unavailable.orElseThrow(), Optional.empty(), capabilities(driver.capabilities()));
        }
        try {
            AgentProviderStatus status = driver.probe();
            AgentStatus.Readiness readiness = switch (status.readiness()) {
                case READY, DEGRADED -> AgentStatus.Readiness.READY;
                case AUTHENTICATION_REQUIRED -> AgentStatus.Readiness.SIGN_IN_REQUIRED;
                case CLI_MISSING -> AgentStatus.Readiness.CLI_MISSING;
                case UNSUPPORTED -> AgentStatus.Readiness.UNSUPPORTED_VERSION;
                case TEMPORARILY_UNAVAILABLE -> AgentStatus.Readiness.TEMPORARILY_UNAVAILABLE;
            };
            String detail = status.diagnostic();
            if (readiness == AgentStatus.Readiness.READY && status.version().filter(version -> newer(version, testedVersion)).isPresent()) {
                detail += " This library is tested with Codex " + testedVersion.orElseThrow() + "; " + status.version().orElseThrow() + " is newer and untested.";
            }
            if (readiness == AgentStatus.Readiness.READY) {
                checked = true;
            }
            return new AgentStatus(readiness, status.version(), detail, status.signInCommand(), capabilities(status.capabilities()));
        }
        catch (RuntimeException failure) {
            return new AgentStatus(AgentStatus.Readiness.UNAVAILABLE, Optional.empty(), DriverSession.message(failure), Optional.empty(),
                    capabilities(driver.capabilities()));
        }
    }

    @Override
    public List<Model> models()
    {
        requireAvailable();
        try {
            List<Model> listed = driver.models().stream().map(DriverAgent::model).collect(toImmutableList());
            models = Optional.of(listed);
            return listed;
        }
        catch (RuntimeException failure) {
            throw DriverSession.agentException(failure);
        }
    }

    @Override
    public Limits limits()
    {
        if (unavailable.isPresent()) {
            return new Limits(Optional.empty(), ImmutableList.of(), unavailable);
        }
        try {
            return limits(driver.quota());
        }
        catch (RuntimeException failure) {
            return new Limits(Optional.empty(), ImmutableList.of(), Optional.of(DriverSession.message(failure)));
        }
    }

    @Override
    public Session startSession(SessionOptions options)
    {
        requireChecked();
        return remember(DriverSession.start(this, requireNonNull(options, "options is null"), Optional.empty()));
    }

    @Override
    public Session resumeSession(SessionRef ref, SessionOptions options)
    {
        requireNonNull(options, "options is null");
        requireChecked();
        return remember(DriverSession.start(this, options, Optional.of(DriverSession.reference(driver.id(), provider, requireNonNull(ref, "ref is null")))));
    }

    @Override
    public Set<Path> unconfirmedDirectories()
    {
        return ImmutableSet.<Path>builder()
                .addAll(state.unconfirmedDirectories())
                .addAll(unstopped.stream().map(DriverSession::workingDirectory).iterator())
                .build();
    }

    /** A session of this run whose process could not be shown stopped. */
    void unconfirmed(DriverSession session)
    {
        unstopped.add(session);
    }

    /** A session whose process a later close showed stopped. */
    void stopped(DriverSession session)
    {
        unstopped.remove(session);
    }

    @Override
    public void close()
    {
        Optional<AgentException> failure = Optional.empty();
        for (DriverSession session : ImmutableList.copyOf(sessions)) {
            try {
                session.close();
            }
            catch (RuntimeException closing) {
                failure = failure.or(() -> Optional.of(DriverSession.agentException(closing)));
            }
        }
        for (AutoCloseable resource : owned) {
            try {
                resource.close();
            }
            catch (Exception closing) {
                failure = failure.or(() -> Optional.of(DriverSession.agentException(closing)));
            }
        }
        if (failure.isPresent()) {
            throw failure.orElseThrow();
        }
    }

    AgentDriver driver()
    {
        return driver;
    }

    String provider()
    {
        return provider;
    }

    StateFolder state()
    {
        return state;
    }

    Executor settling()
    {
        return settling;
    }

    Executor callbacks()
    {
        return callbacks;
    }

    UnaryOperator<AgentPermissionScope> sandbox()
    {
        return sandbox;
    }

    /** The model sessions use when none is named, once the catalog has been read. */
    Optional<String> defaultModel()
    {
        return models.or(() -> Optional.of(models())).orElseThrow().stream().filter(Model::isDefault).map(Model::id).findFirst();
    }

    void forget(DriverSession session)
    {
        sessions.remove(session);
    }

    private Session remember(DriverSession session)
    {
        sessions.add(session);
        return session;
    }

    /** The first session waits for a check of the CLI, which tells the driver what the CLI supports. */
    private void requireChecked()
    {
        requireAvailable();
        if (!checked) {
            AgentStatus status = status();
            if (!status.ready()) {
                throw new AgentException(status.detail());
            }
        }
    }

    private void requireAvailable()
    {
        if (unavailable.isPresent()) {
            throw new AgentException(unavailable.orElseThrow());
        }
    }

    /** Whether {@code version}'s release numbers come after {@code tested}'s; a suffix such as {@code -alpha} is ignored. */
    static boolean newer(String version, Optional<String> tested)
    {
        if (tested.isEmpty()) {
            return false;
        }
        int[] reported = release(version);
        int[] pinned = release(tested.orElseThrow());
        return Arrays.compare(reported, pinned) > 0;
    }

    private static int[] release(String version)
    {
        return Arrays.stream(version.split("[^0-9.]", 2)[0].split("\\."))
                .filter(part -> !part.isEmpty())
                .mapToInt(Integer::parseInt)
                .toArray();
    }

    private static Capabilities capabilities(AgentCapabilities capabilities)
    {
        return new Capabilities(capabilities.steering(), capabilities.nestedAgentActivity(), capabilities.attachmentMediaTypes());
    }

    private static Model model(ProviderModel model)
    {
        List<Model.ServiceTier> tiers = model.serviceTiers().stream()
                .map(tier -> new Model.ServiceTier(tier.id(), tier.name(), tier.description()))
                .collect(toImmutableList());
        return new Model(model.id(), model.label(), model.description(), model.efforts(), model.defaultEffort(), model.isDefault(), tiers,
                model.inputModalities().contains("image"));
    }

    private static Limits limits(ProviderQuotaSnapshot quota)
    {
        return new Limits(quota.plan(), quota.windows().stream()
                .map(window -> new Limits.Window(window.id(), window.label(), window.usedPercent(), window.startsAt(), window.resetsAt(),
                        window.amount().map(amount -> new Limits.Amount(amount.used(), amount.total(), amount.currency()))))
                .collect(toImmutableList()), quota.message());
    }
}
