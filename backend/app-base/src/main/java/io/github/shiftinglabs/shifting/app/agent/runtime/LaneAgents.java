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

import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.codej.Agent;
import io.github.shiftinglabs.codej.AgentEvent;
import io.github.shiftinglabs.codej.AgentException;
import io.github.shiftinglabs.codej.AgentStatus;
import io.github.shiftinglabs.codej.Antigravity;
import io.github.shiftinglabs.codej.Capabilities;
import io.github.shiftinglabs.codej.Claude;
import io.github.shiftinglabs.codej.Codex;
import io.github.shiftinglabs.codej.Input;
import io.github.shiftinglabs.codej.Session;
import io.github.shiftinglabs.codej.SessionOptions;
import io.github.shiftinglabs.codej.SessionRef;
import io.github.shiftinglabs.codej.Tool;
import io.github.shiftinglabs.codej.Turn;
import io.github.shiftinglabs.codej.TurnOptions;
import io.github.shiftinglabs.codej.TurnResult;
import io.github.shiftinglabs.codej.Usage;
import io.github.shiftinglabs.shifting.agent.core.AgentLanes;
import io.github.shiftinglabs.shifting.agent.core.AgentResourceService;
import io.github.shiftinglabs.shifting.agent.core.AgentSetup;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.StoreAgentAttachmentCommand;
import io.github.shiftinglabs.shifting.agent.core.StoredAgentAttachment;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TaskResources;
import io.github.shiftinglabs.shifting.agent.spi.AgentCapabilities;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.AgentPermissionPolicy;
import io.github.shiftinglabs.shifting.agent.spi.AgentProviderStatus;
import io.github.shiftinglabs.shifting.agent.spi.AgentProviderUnavailableException;
import io.github.shiftinglabs.shifting.agent.spi.AgentUnavailableException;
import io.github.shiftinglabs.shifting.app.access.RepositoryAccess;
import io.github.shiftinglabs.shifting.app.service.settings.AntigravityAccount;
import io.github.shiftinglabs.shifting.app.service.settings.AntigravityAccounts;
import io.github.shiftinglabs.shifting.app.service.settings.ClaudeAccount;
import io.github.shiftinglabs.shifting.app.service.settings.ClaudeAccounts;
import io.github.shiftinglabs.shifting.app.service.settings.CodexAccount;
import io.github.shiftinglabs.shifting.app.service.settings.CodexAccounts;
import io.github.shiftinglabs.shifting.app.utils.BackgroundWorker;
import io.github.shiftinglabs.shifting.core.domain.ModelApiKey;
import io.github.shiftinglabs.shifting.core.store.ModelApiKeyStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static io.github.shiftinglabs.shifting.app.access.WorkspaceAccessControl.Action.READ;
import static java.util.Objects.requireNonNull;

/**
 * The agents of Shifting's lanes: the configured CLIs, each saved Codex, Claude or Antigravity account, and
 * each DeepSeek key. One agent per lane and setup, built when first needed and closed with the app; Codex ignores setups, so a Codex
 * lane has one agent.
 */
@Component
public class LaneAgents
        implements AgentLanes, AutoCloseable
{
    private static final Logger log = LoggerFactory.getLogger(LaneAgents.class);
    /** The server name Shifting's tools have always had; its prompts, metrics and saved conversations name them by it. */
    public static final String TOOL_SERVER = "shifting";
    /** How long the CLIs keep a conversation's transcript after its last use; an older one can no longer be resumed. */
    public static final Duration KEEP_SESSIONS = Duration.ofDays(30);
    /** How long a passed check answers {@link #recentStatus} for its lane; Start review checks its lane just before creating its task. */
    private static final Duration READY_REUSE = Duration.ofMinutes(2);

    private final List<CliLane> cliLanes;
    private final ClaudeAccounts claudeAccounts;
    private final CodexAccounts codexAccounts;
    private final AntigravityAccounts antigravityAccounts;
    private final ModelApiKeyStore keys;
    private final AgentProperties properties;
    private final AgentResourceService resources;
    private final ClosedFiles closedFiles;
    private final RepositoryAccess access;
    private final ObjectMapper mapper;
    private final boolean codexEnabled;
    private final boolean claudeEnabled;
    private final boolean antigravityEnabled;
    private final String antigravityExecutable;
    private final Map<Lane, Agent> agents = new ConcurrentHashMap<>();
    private final BackgroundWorker forgetting = new BackgroundWorker("agent-conversations", log);
    // Each lane's last status check, so a capability read never waits for the CLI.
    private final Map<AgentLaneId, AgentProviderStatus> checked = new ConcurrentHashMap<>();
    // System.nanoTime() until which each lane's last passed check is reused. A failed check is never kept.
    private final Map<AgentLaneId, Long> readyUntil = new ConcurrentHashMap<>();

    public LaneAgents(
            List<CliLane> cliLanes,
            ClaudeAccounts claudeAccounts,
            CodexAccounts codexAccounts,
            AntigravityAccounts antigravityAccounts,
            ModelApiKeyStore keys,
            AgentProperties properties,
            AgentResourceService resources,
            ClosedFiles closedFiles,
            RepositoryAccess access,
            ObjectMapper mapper,
            @Value("${shifting.agent.codex-enabled:false}") boolean codexEnabled,
            @Value("${shifting.agent.claude-enabled:false}") boolean claudeEnabled,
            @Value("${shifting.agent.antigravity-enabled:false}") boolean antigravityEnabled,
            @Value("${shifting.agent.antigravity-executable:}") String antigravityExecutable)
    {
        this.cliLanes = ImmutableList.copyOf(cliLanes);
        this.claudeAccounts = requireNonNull(claudeAccounts, "claudeAccounts is null");
        this.codexAccounts = requireNonNull(codexAccounts, "codexAccounts is null");
        this.antigravityAccounts = requireNonNull(antigravityAccounts, "antigravityAccounts is null");
        this.keys = requireNonNull(keys, "keys is null");
        this.properties = requireNonNull(properties, "properties is null");
        this.resources = requireNonNull(resources, "resources is null");
        this.closedFiles = requireNonNull(closedFiles, "closedFiles is null");
        this.access = requireNonNull(access, "access is null");
        this.mapper = requireNonNull(mapper, "mapper is null");
        this.codexEnabled = codexEnabled;
        this.claudeEnabled = claudeEnabled;
        this.antigravityEnabled = antigravityEnabled;
        this.antigravityExecutable = requireNonNull(antigravityExecutable, "antigravityExecutable is null");
    }

    /** The SDK's pinned Codex or the executable supplied by the launcher, keeping transcripts in {@code home}. */
    public static Codex.Builder codex(AgentProperties properties, Path home)
    {
        Codex.Builder builder = Codex.builder().home(home).stateDirectory(state(properties)).keepSessionsFor(KEEP_SESSIONS).toolServerName(TOOL_SERVER);
        if (!properties.codexExecutable().isBlank()) {
            builder.executable(Path.of(properties.codexExecutable()));
        }
        return builder;
    }

    /** The Claude Code CLI the app's settings name, with its config in {@code home} and what {@code setup} gives every session. */
    public static Claude.Builder claude(AgentProperties properties, Path home, AgentSetup setup)
    {
        // Shifting checks nested subagent activity before expiring a Claude project. The SDK checks only its direct children.
        Claude.Builder claude = Claude.builder().executable(Path.of(properties.claudeExecutable())).configDir(home).stateDirectory(state(properties))
                .toolServerName(TOOL_SERVER)
                // ponytail: the setup names commands as patterns, such as `mvn *`; Claude takes the program.
                .runOutsideSandbox(setup.unsandboxedCommands().stream().map(command -> command.replaceFirst(" \\*$", "")).toArray(String[]::new));
        setup.unixSockets().forEach(socket -> claude.allowUnixSocket(Path.of(socket)));
        if (!setup.reviewerRules().isEmpty()) {
            claude.autoModeRules(setup.reviewerRules().toArray(String[]::new)).autoModeContext(setup.reviewerContext().toArray(String[]::new));
        }
        if (setup.reviewSandboxedCommands()) {
            claude.reviewSandboxedCommands();
        }
        return claude;
    }

    private static Path state(AgentProperties properties)
    {
        return properties.runtimeRoot().resolve("agent-sdk");
    }

    /** The installed {@code agy}, or the executable supplied by the launcher. */
    public static Antigravity.Builder antigravity(AgentProperties properties, String executable)
    {
        Antigravity.Builder builder = Antigravity.builder().stateDirectory(state(properties));
        if (!executable.isBlank()) {
            builder.executable(Path.of(executable));
        }
        return builder;
    }

    /**
     * @throws AgentUnavailableException when the lane is unknown, disabled, or its account or key was removed
     */
    public Agent require(AgentLaneId lane)
    {
        return require(lane, AgentSetup.NONE);
    }

    @Override
    public Agent require(AgentLaneId lane, AgentSetup setup)
    {
        Function<AgentSetup, Agent> source = source(lane);
        return agents.computeIfAbsent(new Lane(lane, lane.usesClaude() ? setup : AgentSetup.NONE), key -> source.apply(key.setup()));
    }

    /** How the lane's agent is built; checked on every use, so a removed account or key stops serving its lane. */
    private Function<AgentSetup, Agent> source(AgentLaneId lane)
    {
        Optional<CliLane> cli = cliLanes.stream().filter(value -> value.lane().equals(lane)).findFirst();
        if (cli.isPresent()) {
            return cli.orElseThrow().agent();
        }
        if (lane.value().startsWith(AgentLaneId.CLAUDE_ACCOUNT_PREFIX)) {
            ClaudeAccount account = claudeAccount(lane);
            return setup -> {
                Claude.Builder claude = claude(properties, properties.claudeHome().resolve("accounts").resolve(account.id()), setup);
                if (account.gatewayUrl().isPresent()) {
                    claude.gateway(URI.create(account.gatewayUrl().orElseThrow()), () -> keys.findSecretById(account.id())
                            .orElseThrow(() -> new AgentUnavailableException("This Claude gateway's token is missing; remove the account and add it again")));
                }
                else {
                    account.email().ifPresent(claude::account);
                }
                return claude.build();
            };
        }
        if (lane.value().startsWith(AgentLaneId.CODEX_ACCOUNT_PREFIX)) {
            CodexAccount account = codexAccount(lane);
            return _ -> {
                Codex.Builder codex = codex(properties, properties.codexHome().resolve("accounts").resolve(account.id()));
                if (account.gatewayUrl().isPresent()) {
                    codex.gateway(URI.create(account.gatewayUrl().orElseThrow()), () -> keys.findSecretById(account.id()).orElse(null));
                }
                else {
                    codex.account(account.email().orElseThrow());
                }
                return codex.build();
            };
        }
        if (lane.value().startsWith(AgentLaneId.ANTIGRAVITY_ACCOUNT_PREFIX)) {
            AntigravityAccount account = antigravityAccount(lane);
            // Beside the default profile, not inside it: that profile's sandbox may write anywhere within it.
            return _ -> antigravity(properties, antigravityExecutable).configDir(state(properties).resolve("antigravity-accounts").resolve(account.id())).build();
        }
        if (codexEnabled && lane.usesDeepSeekKey()) {
            ModelApiKey key = deepSeekKey(lane);
            Supplier<Optional<String>> secret = () -> keys.findSecretById(key.id());
            return _ -> new DeepSeekAgent(lane, codex(properties, properties.codexHome().resolve("deepseek").resolve(key.id()))
                    .deepSeek(() -> secret.get().orElse(null)).build(), secret, mapper);
        }
        throw new AgentUnavailableException("Agent lane is not configured: " + lane);
    }

    private ClaudeAccount claudeAccount(AgentLaneId lane)
    {
        if (!claudeEnabled) {
            throw new AgentUnavailableException("Claude Code is disabled");
        }
        return claudeAccounts.list().stream().filter(account -> account.laneId().equals(lane)).findFirst()
                .orElseThrow(() -> new AgentUnavailableException("This Claude account was removed or is unavailable; select an existing account for a new task"));
    }

    private CodexAccount codexAccount(AgentLaneId lane)
    {
        if (!codexEnabled) {
            throw new AgentUnavailableException("Codex is disabled");
        }
        return codexAccounts.list().stream().filter(account -> account.laneId().equals(lane)).findFirst()
                .orElseThrow(() -> new AgentUnavailableException("This Codex account was removed or is unavailable; select an existing account for a new task"));
    }

    private AntigravityAccount antigravityAccount(AgentLaneId lane)
    {
        if (!antigravityEnabled) {
            throw new AgentUnavailableException("Antigravity is disabled");
        }
        return antigravityAccounts.list().stream().filter(account -> account.laneId().equals(lane)).findFirst()
                .orElseThrow(() -> new AgentUnavailableException("This Antigravity account was removed or is unavailable; select an existing account for a new task"));
    }

    private ModelApiKey deepSeekKey(AgentLaneId lane)
    {
        return keys.findById(lane.value().substring(AgentLaneId.DEEPSEEK_KEY_PREFIX.length()))
                .filter(found -> found.provider().equals("DeepSeek"))
                .orElseThrow(() -> new AgentProviderUnavailableException(new AgentProviderStatus(lane, AgentProviderStatus.Readiness.AUTHENTICATION_REQUIRED, Optional.empty(),
                        "DeepSeek key removed. Add a new key for a new task; this task keeps its original key lane.", AgentCapabilities.none())));
    }

    @Override
    public void checkWorkspaceAccess(AgentLaneId lane, Optional<String> workspaceId)
    {
        claudeAccounts.checkWorkspaceAccess(lane.value(), workspaceId);
        codexAccounts.checkWorkspaceAccess(lane.value(), workspaceId);
        antigravityAccounts.checkWorkspaceAccess(lane.value(), workspaceId);
    }

    @Override
    public void checkRepositoryAccess(String workspaceId, TaskId taskId, boolean write)
    {
        access.checkTask(workspaceId, taskId, write);
    }

    /** An artifact can have its own checkout without belonging to a task. */
    public void checkWorkspaceRead(String workspaceId)
    {
        checkArgument(access.allows(access.actor(workspaceId, Optional.empty()), workspaceId, READ), RepositoryAccess.DENIED);
    }

    /**
     * Whether the account behind the lane may be used for the workspace: one that belongs to a repository serves only that one.
     *
     * @param workspaceId empty for a repository without a workspace
     */
    public boolean availableIn(AgentLaneId lane, Optional<String> workspaceId)
    {
        return claudeAccounts.availableIn(lane.value(), workspaceId) && codexAccounts.availableIn(lane.value(), workspaceId)
                && antigravityAccounts.availableIn(lane.value(), workspaceId);
    }

    /** Every configured lane's status, in display order; a lane that could not be checked says so instead of hiding the others. */
    public List<AgentProviderStatus> statuses()
    {
        return lanes().stream().map(lane -> checked(lane, failedCheck(lane))).collect(toImmutableList());
    }

    /** Every configured lane, in display order, without checking any. */
    public List<AgentLaneId> lanes()
    {
        ImmutableList.Builder<AgentLaneId> lanes = ImmutableList.builder();
        cliLanes.forEach(cli -> lanes.add(cli.lane()));
        if (claudeEnabled) {
            claudeAccounts.list().forEach(account -> lanes.add(account.laneId()));
        }
        if (codexEnabled) {
            codexAccounts.list().forEach(account -> lanes.add(account.laneId()));
            keys.findAll().stream().filter(key -> key.provider().equals("DeepSeek"))
                    .forEach(key -> lanes.add(new AgentLaneId(AgentLaneId.DEEPSEEK_KEY_PREFIX + key.id())));
        }
        if (antigravityEnabled) {
            antigravityAccounts.list().forEach(account -> lanes.add(account.laneId()));
        }
        return lanes.build();
    }

    private String failedCheck(AgentLaneId lane)
    {
        if (cliLanes.stream().anyMatch(cli -> cli.lane().equals(lane))) {
            return "Provider probe failed. Try again.";
        }
        return lane.usesClaude() ? "Claude account could not be checked. Try again."
                : lane.usesDeepSeekKey() ? "DeepSeek key lane could not be checked. Try again."
                : lane.usesAntigravity() ? "Antigravity account could not be checked. Try again."
                : "Codex account could not be checked. Try again.";
    }

    private AgentProviderStatus checked(AgentLaneId lane, String failed)
    {
        try {
            return status(lane);
        }
        catch (RuntimeException failure) {
            // A provider's failure can carry its raw response, which Settings never shows.
            return remember(new AgentProviderStatus(lane, AgentProviderStatus.Readiness.TEMPORARILY_UNAVAILABLE, Optional.empty(), failed, AgentCapabilities.none()));
        }
    }

    @Override
    public AgentProviderStatus status(AgentLaneId lane)
    {
        return probe(lane, require(lane));
    }

    @Override
    public AgentProviderStatus recentStatus(AgentLaneId lane)
    {
        // A removed account or key fails in require even while its last check is still reused.
        Agent agent = require(lane);
        Long until = readyUntil.get(lane);
        if (!(agent instanceof DeepSeekAgent) && until != null && until - System.nanoTime() > 0) {
            return checked.get(lane);
        }
        return probe(lane, agent);
    }

    private AgentProviderStatus probe(AgentLaneId lane, Agent agent)
    {
        return remember(agent instanceof DeepSeekAgent deepSeek ? deepSeek.check() : status(lane, agent.status()));
    }

    @Override
    public AgentProviderStatus status(AgentLaneId lane, Optional<String> model)
    {
        return require(lane) instanceof DeepSeekAgent deepSeek ? remember(deepSeek.check(model)) : status(lane);
    }

    @Override
    public AgentCapabilities capabilities(AgentLaneId lane)
    {
        return Optional.ofNullable(checked.get(lane)).orElseGet(() -> status(lane)).capabilities();
    }

    /**
     * The lane's name as Settings shows it.
     *
     * @throws AgentUnavailableException when the lane is unknown, disabled, or its account or key was removed
     */
    public String label(AgentLaneId lane)
    {
        Optional<CliLane> cli = cliLanes.stream().filter(value -> value.lane().equals(lane)).findFirst();
        if (cli.isPresent()) {
            return cli.orElseThrow().label();
        }
        if (lane.value().startsWith(AgentLaneId.CLAUDE_ACCOUNT_PREFIX)) {
            return "Claude · " + claudeAccount(lane).label();
        }
        if (lane.value().startsWith(AgentLaneId.CODEX_ACCOUNT_PREFIX)) {
            return "Codex · " + codexAccount(lane).label();
        }
        if (lane.value().startsWith(AgentLaneId.ANTIGRAVITY_ACCOUNT_PREFIX)) {
            return "Antigravity · " + antigravityAccount(lane).label();
        }
        if (codexEnabled && lane.usesDeepSeekKey()) {
            return "DeepSeek · " + deepSeekKey(lane).alias();
        }
        throw new AgentUnavailableException("Agent lane is not configured: " + lane);
    }

    /**
     * The working directories an agent process may still change: ones an earlier run left that could not be shown stopped, and ones of
     * this run whose stop failed. Each call checks the earlier run's again.
     */
    public Set<Path> unconfirmedDirectories()
    {
        ImmutableSet.Builder<Path> directories = ImmutableSet.builder();
        // Every lane's agent shares one state folder; building any of them stops what an earlier run left there.
        for (CliLane cli : cliLanes) {
            if (!agents.isEmpty()) {
                break;
            }
            try {
                if (cli.lane().equals(AgentLaneId.CODEX_CLI) && properties.codexExecutable().isBlank()) {
                    // Recovery opens SDK state without starting Codex, so it can run before the managed download.
                    try (Agent recovery = codex(properties, properties.codexHome()).executable(Path.of("codex")).build()) {
                        directories.addAll(recovery.unconfirmedDirectories());
                    }
                    break;
                }
                require(cli.lane());
            }
            catch (RuntimeException failure) {
                log.warn("Could not build {}'s agent to check for processes an earlier run left", cli.lane(), failure);
            }
        }
        agents.values().forEach(agent -> directories.addAll(agent.unconfirmedDirectories()));
        return directories.build();
    }

    private AgentProviderStatus remember(AgentProviderStatus status)
    {
        checked.put(status.laneId(), status);
        if (status.available()) {
            readyUntil.put(status.laneId(), System.nanoTime() + READY_REUSE.toNanos());
        }
        else {
            readyUntil.remove(status.laneId());
        }
        return status;
    }

    /** The API's status in the shape Settings and readiness errors show for a lane. */
    static AgentProviderStatus status(AgentLaneId lane, AgentStatus status)
    {
        Capabilities api = status.capabilities();
        boolean deepSeek = lane.usesDeepSeekKey();
        AgentCapabilities capabilities = new AgentCapabilities(!deepSeek && !lane.usesAntigravity(),
                api.subagents(), api.steering(), ImmutableSet.copyOf(AgentPermissionPolicy.values()), api.attachmentTypes());
        AgentProviderStatus.Readiness readiness = switch (status.readiness()) {
            // A Claude CLI that cannot forward subagent text runs, without its subagents' transcripts.
            case READY -> lane.usesClaude() && !api.subagents() ? AgentProviderStatus.Readiness.DEGRADED : AgentProviderStatus.Readiness.READY;
            case SIGN_IN_REQUIRED -> AgentProviderStatus.Readiness.AUTHENTICATION_REQUIRED;
            case CLI_MISSING -> AgentProviderStatus.Readiness.CLI_MISSING;
            case UNSUPPORTED_VERSION -> AgentProviderStatus.Readiness.UNSUPPORTED;
            case TEMPORARILY_UNAVAILABLE, UNAVAILABLE -> AgentProviderStatus.Readiness.TEMPORARILY_UNAVAILABLE;
        };
        // A failed check's message can carry a provider's raw response, which Settings never shows.
        String detail = status.readiness() == AgentStatus.Readiness.UNAVAILABLE || status.detail().isBlank() ? "Could not be checked. Try again." : status.detail();
        return new AgentProviderStatus(lane, readiness, status.version(), detail, capabilities, status.signInCommand());
    }

    private record Lane(AgentLaneId lane, AgentSetup setup) {}

    /**
     * How one turn ended, the conversation it belongs to, to resume later, and what it used.
     *
     * @param reference empty when the provider never saved the conversation
     * @param usage the root agent's running total, as a task's turns count theirs; it is kept from the turn's events, since a turn that fails
     *        or runs out of time carries none in its result
     */
    public record Answer(TurnResult result, Optional<SessionRef> reference, Usage usage) {}

    /**
     * Runs one turn on the lane's agent and closes its session, which shows its process stopped. The driver stops the turn at
     * {@code limit}, and this waits no longer either; {@code started} receives the turn, so another thread can interrupt it, and
     * {@code listener} its events. Every way a
     * turn ends is a result, so an exception means its process may still run.
     *
     * @throws AgentUnavailableException when the session cannot start, or its process cannot be shown stopped
     */
    public Answer answer(AgentLaneId lane, SessionOptions options, Optional<SessionRef> resume, String prompt, Duration limit, Consumer<Turn> started,
            Consumer<AgentEvent> listener)
    {
        return answer(lane, options, resume, Input.text(prompt), limit, started, listener);
    }

    /** As {@link #answer(AgentLaneId, SessionOptions, Optional, String, Duration, Consumer, Consumer)}, with pictures beside the words. */
    public Answer answer(AgentLaneId lane, SessionOptions options, Optional<SessionRef> resume, Input input, Duration limit, Consumer<Turn> started,
            Consumer<AgentEvent> listener)
    {
        try {
            Agent agent = require(lane);
            Session session = resume.isPresent() ? agent.resumeSession(resume.orElseThrow(), options) : agent.startSession(options);
            try {
                AtomicReference<Usage> used = new AtomicReference<>(Usage.NONE);
                Turn turn = session.start(input, TurnOptions.defaults().withTimeLimit(limit), event -> {
                    if (event instanceof AgentEvent.UsageUpdate update && update.source().isRoot()) {
                        used.set(update.usage());
                    }
                    listener.accept(event);
                });
                started.accept(turn);
                TurnResult result = await(turn, limit);
                return new Answer(result, session.ref(), used.get());
            }
            finally {
                session.close();
            }
        }
        catch (AgentException failure) {
            throw new AgentUnavailableException(failure.getMessage(), failure);
        }
    }

    /**
     * As {@link #answer}, for a disposable read-only session on the task's worktree, on its lane and with the workspace's access checked
     * first; approvals are denied and events discarded.
     */
    public Answer answerInWorktree(AgentTask task, String instructions, List<Tool> tools, Optional<String> model, Optional<SessionRef> resume, Input input,
            Duration limit, Consumer<Turn> started)
    {
        checkWorkspaceAccess(task.laneId(), task.workspaceId());
        access.checkTask(task, false);
        SessionOptions.Builder options = closedFiles.in(task.taskWorktree().orElseThrow().canonicalWorktree(), task.laneId()).instructions(instructions);
        tools.forEach(options::tool);
        model.ifPresent(options::model);
        return answer(task.laneId(), options.build(), resume, input, limit, started, _ -> {});
    }

    /** As {@link #answerInWorktree}, for a single question: nothing goes on with its conversation, so the agent's own copy goes. */
    public Answer answerOnceInWorktree(AgentTask task, String instructions, List<Tool> tools, Optional<String> model, String prompt, Duration limit, Consumer<Turn> started)
    {
        Answer answer = answerInWorktree(task, instructions, tools, model, Optional.empty(), Input.text(prompt), limit, started);
        answer.reference().ifPresent(ref -> forget(task.laneId(), ref));
        return answer;
    }

    /**
     * Deletes the agent's own copy of a conversation that nothing goes on with any more; Shifting's log is the one that lasts. It runs in the
     * background, since Codex starts a process for it, and a copy it could not delete goes by its age.
     */
    public void forget(AgentLaneId lane, SessionRef ref)
    {
        // agy offers no way to delete one.
        if (!lane.usesAntigravity()) {
            forgetting.run("Could not delete an agent's own copy of a conversation", () -> require(lane).deleteSession(ref));
        }
    }

    /**
     * As {@link #answer}, for a session that reads no repository: it works in an empty {@code folder} of its own scratch, which goes once
     * the session is shown stopped and stays while its process may still run. The turn's events go to {@code listener}.
     */
    public Answer answerInScratch(AgentLaneId lane, String folder, Function<Path, SessionOptions> options, String prompt, Duration limit,
            Consumer<AgentEvent> listener)
    {
        return answerInScratch(lane, folder, options, prompt, limit, _ -> {}, listener);
    }

    /** Exposes the live turn to a caller that offers Stop without giving it ownership of scratch cleanup. */
    public Answer answerInScratch(AgentLaneId lane, String folder, Function<Path, SessionOptions> options, String prompt, Duration limit,
            Consumer<Turn> started, Consumer<AgentEvent> listener)
    {
        return answerInScratch(lane, folder, options, _ -> Input.text(prompt), limit, started, listener);
    }

    /** A picture that goes with a prompt; its bytes are checked against {@code mediaType} before the model sees it. */
    public record Picture(String name, String mediaType, byte[] bytes)
    {
        public Picture
        {
            requireNonNull(name, "name is null");
            requireNonNull(mediaType, "mediaType is null");
            requireNonNull(bytes, "bytes is null");
        }
    }

    /** One validated image in the same disposable storage as the session that reads it. */
    public Answer inspectImage(AgentLaneId lane, Function<Path, SessionOptions> options, String prompt, String mediaType, byte[] bytes, Duration limit)
    {
        return answerInScratch(lane, "image", options, prompt, ImmutableList.of(new Picture("screenshot", mediaType, bytes)), limit, _ -> {}, _ -> {});
    }

    /** With pictures beside the words, kept in the same disposable storage as the session that reads them. */
    public Answer answerInScratch(AgentLaneId lane, String folder, Function<Path, SessionOptions> options, String prompt, List<Picture> pictures, Duration limit,
            Consumer<Turn> started, Consumer<AgentEvent> listener)
    {
        return answerInScratch(lane, folder, options, id -> {
            Input input = Input.text(prompt);
            for (Picture picture : pictures) {
                StoredAgentAttachment stored = resources.storeAttachment(new StoreAgentAttachmentCommand(id, picture.name(), picture.mediaType(), picture.bytes()));
                input = input.withAttachment(stored.path(), stored.mediaType());
            }
            return input;
        }, limit, started, listener);
    }

    private Answer answerInScratch(AgentLaneId lane, String folder, Function<Path, SessionOptions> options, Function<TaskId, Input> input, Duration limit,
            Consumer<Turn> started, Consumer<AgentEvent> listener)
    {
        TaskId scratchId = TaskId.random();
        TaskResources scratch = resources.allocate(scratchId);
        boolean stopped = true;
        try {
            Input request = input.apply(scratchId);
            SessionOptions session = options.apply(scratchWorktree(scratch, folder));
            stopped = false;
            Answer answer = answer(lane, session, Optional.empty(), request, limit, started, listener);
            stopped = true;
            answer.reference().ifPresent(ref -> forget(lane, ref));
            return answer;
        }
        finally {
            if (stopped) {
                resources.delete(scratchId);
            }
            else {
                log.warn("Retaining one-shot scratch because its provider may still be running for {}", scratchId);
            }
        }
    }

    private static TurnResult await(Turn turn, Duration limit)
    {
        try {
            return turn.result().toCompletableFuture().get(limit.toMillis(), TimeUnit.MILLISECONDS);
        }
        catch (TimeoutException timeout) {
            turn.interrupt();
            return new TurnResult.Failed(TurnResult.Failure.TIME_LIMIT, "The model did not answer in time", false, limit);
        }
        catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            turn.interrupt();
            return new TurnResult.Interrupted(Duration.ZERO);
        }
        catch (ExecutionException impossible) {
            throw new IllegalStateException("A turn's result never fails", impossible);
        }
    }

    @Override
    public void close()
    {
        forgetting.close();
        for (Lane lane : ImmutableList.copyOf(agents.keySet())) {
            Agent agent = agents.remove(lane);
            try {
                if (agent != null) {
                    agent.close();
                }
            }
            catch (RuntimeException failure) {
                log.warn("Could not confirm that {}'s sessions stopped", lane.lane(), failure);
            }
        }
    }

    private static Path scratchWorktree(TaskResources scratch, String name)
    {
        try {
            return Files.createDirectory(scratch.runtimeDirectory().resolve(name));
        }
        catch (IOException failure) {
            throw new AgentUnavailableException("Could not prepare the model session", failure);
        }
    }
}
