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
package com.bytequay.app.agent.runtime;

import com.bytequay.agent.Agent;
import com.bytequay.agent.AgentEvent;
import com.bytequay.agent.AgentException;
import com.bytequay.agent.AgentStatus;
import com.bytequay.agent.Capabilities;
import com.bytequay.agent.Input;
import com.bytequay.agent.Session;
import com.bytequay.agent.SessionOptions;
import com.bytequay.agent.SessionRef;
import com.bytequay.agent.Turn;
import com.bytequay.agent.TurnOptions;
import com.bytequay.agent.TurnResult;
import com.bytequay.agent.core.AgentLanes;
import com.bytequay.agent.core.AgentResourceService;
import com.bytequay.agent.core.AgentSetup;
import com.bytequay.agent.core.OneShotSession;
import com.bytequay.agent.core.TaskId;
import com.bytequay.agent.core.TaskResources;
import com.bytequay.agent.sdk.impl.DriverAgent;
import com.bytequay.agent.spi.AgentCapabilities;
import com.bytequay.agent.spi.AgentDriver;
import com.bytequay.agent.spi.AgentDriverRegistry;
import com.bytequay.agent.spi.AgentLaneId;
import com.bytequay.agent.spi.AgentPermissionPolicy;
import com.bytequay.agent.spi.AgentProviderStatus;
import com.bytequay.agent.spi.AgentSessionRef;
import com.bytequay.agent.spi.AgentUnavailableException;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSet;
import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;
import java.util.function.Function;

import static java.util.Objects.requireNonNull;

/**
 * The public API's agents, over each lane's own driver from the registry, so every session of a lane shares one driver, its processes
 * and their recovery. One agent per driver and setup, closed with the app.
 */
@Component
public class LaneAgents
        implements AgentLanes, AutoCloseable
{
    private static final System.Logger log = System.getLogger(LaneAgents.class.getName());

    private final AgentDriverRegistry drivers;
    private final AgentResourceService resources;
    private final Path state;
    private final Map<Lane, Agent> agents = new ConcurrentHashMap<>();
    // Each lane's last status check, so a capability read never waits for the CLI.
    private final Map<AgentLaneId, AgentProviderStatus> checked = new ConcurrentHashMap<>();

    public LaneAgents(AgentDriverRegistry drivers, AgentProperties properties, AgentResourceService resources)
    {
        this.drivers = requireNonNull(drivers, "drivers is null");
        this.resources = requireNonNull(resources, "resources is null");
        this.state = properties.runtimeRoot().resolve("agent-sdk");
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
        return agents.computeIfAbsent(new Lane(drivers.require(lane), setup), key -> DriverAgent.over(key.driver(), state, scope -> scope
                .withUnsandboxedCommands(setup.unsandboxedCommands())
                .withUnixSockets(setup.unixSockets())
                .withReviewer(setup.reviewerContext(), setup.reviewerRules(), setup.reviewSandboxedCommands())));
    }

    @Override
    public void checkWorkspaceAccess(AgentLaneId lane, Optional<String> workspaceId)
    {
        drivers.checkWorkspaceAccess(lane, workspaceId);
    }

    /** Every configured lane's status, in display order; a lane that could not be checked says so instead of hiding the others. */
    public List<AgentProviderStatus> statuses()
    {
        List<AgentProviderStatus> statuses = drivers.statuses();
        statuses.forEach(this::remember);
        return statuses;
    }

    @Override
    public AgentProviderStatus status(AgentLaneId lane)
    {
        return remember(status(lane, require(lane).status()));
    }

    @Override
    public AgentProviderStatus status(AgentLaneId lane, Optional<String> model)
    {
        return lane.value().startsWith(WorkflowAgentTasks.DEEPSEEK_LANE_PREFIX) ? remember(drivers.require(lane).probe(model)) : status(lane);
    }

    @Override
    public AgentCapabilities capabilities(AgentLaneId lane)
    {
        return Optional.ofNullable(checked.get(lane)).orElseGet(() -> status(lane)).capabilities();
    }

    /** The lane's name as Settings shows it. */
    public String label(AgentLaneId lane)
    {
        return drivers.require(lane).label();
    }

    private AgentProviderStatus remember(AgentProviderStatus status)
    {
        checked.put(status.laneId(), status);
        return status;
    }

    /** The API's status in the shape Settings and readiness errors show for a lane. */
    static AgentProviderStatus status(AgentLaneId lane, AgentStatus status)
    {
        Capabilities api = status.capabilities();
        boolean deepSeek = lane.value().startsWith(WorkflowAgentTasks.DEEPSEEK_LANE_PREFIX);
        AgentCapabilities capabilities = new AgentCapabilities(!deepSeek, api.subagents(), api.steering(), ImmutableSet.copyOf(AgentPermissionPolicy.values()),
                api.attachmentTypes());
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

    @Override
    public SessionRef ref(AgentSessionRef saved)
    {
        return DriverAgent.ref(saved);
    }

    @Override
    public AgentSessionRef reference(AgentLaneId lane, SessionRef ref)
    {
        return DriverAgent.reference(lane, ref);
    }

    private record Lane(AgentDriver driver, AgentSetup setup) {}

    /** How one turn ended, and the conversation it belongs to, to resume later; empty when the provider never saved it. */
    public record Answer(TurnResult result, Optional<SessionRef> reference) {}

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
        try {
            Agent agent = require(lane);
            Session session = resume.isPresent() ? agent.resumeSession(resume.orElseThrow(), options) : agent.startSession(options);
            try {
                Turn turn = session.start(Input.text(prompt), TurnOptions.defaults().withTimeLimit(limit), listener);
                started.accept(turn);
                return new Answer(await(turn, limit), session.ref());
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
     * As {@link #answer}, for a session that reads no repository: it works in an empty {@code folder} of its own scratch, which goes once
     * the session is shown stopped and stays while its process may still run.
     */
    public Answer answerInScratch(AgentLaneId lane, String folder, Function<Path, SessionOptions> options, String prompt, Duration limit, Consumer<Turn> started)
    {
        TaskId scratchId = TaskId.random();
        TaskResources scratch = resources.allocate(scratchId);
        boolean stopped = false;
        try {
            Answer answer = answer(lane, options.apply(OneShotSession.scratchWorktree(scratch, folder)), Optional.empty(), prompt, limit, started, _ -> {});
            stopped = true;
            return answer;
        }
        finally {
            if (stopped) {
                resources.delete(scratchId);
            }
            else {
                log.log(System.Logger.Level.WARNING, "Retaining one-shot scratch because its provider may still be running for " + scratchId);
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
        for (Lane lane : ImmutableList.copyOf(agents.keySet())) {
            Agent agent = agents.remove(lane);
            try {
                if (agent != null) {
                    agent.close();
                }
            }
            catch (RuntimeException failure) {
                log.log(System.Logger.Level.WARNING, "Could not confirm that " + lane.driver().id() + "'s sessions stopped", failure);
            }
        }
    }
}
