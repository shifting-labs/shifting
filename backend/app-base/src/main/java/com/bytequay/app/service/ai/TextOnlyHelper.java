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
package com.bytequay.app.service.ai;

import com.bytequay.agent.Access;
import com.bytequay.agent.AgentException;
import com.bytequay.agent.Input;
import com.bytequay.agent.Session;
import com.bytequay.agent.SessionOptions;
import com.bytequay.agent.Turn;
import com.bytequay.agent.TurnOptions;
import com.bytequay.agent.TurnResult;
import com.bytequay.agent.core.AgentResourceService;
import com.bytequay.agent.core.OneShotSession;
import com.bytequay.agent.core.TaskId;
import com.bytequay.agent.core.TaskResources;
import com.bytequay.agent.spi.AgentLaneId;
import com.bytequay.agent.spi.AgentUnavailableException;
import com.bytequay.app.agent.runtime.LaneAgents;
import com.bytequay.app.service.settings.AgentModelSetting;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static java.util.Objects.requireNonNull;

/** Runs one tool-free model turn in disposable scratch, with no task row or Git worktree, and returns its final answer. */
@Component
public class TextOnlyHelper
{
    private static final Duration MAXIMUM_RUNTIME = Duration.ofSeconds(45);

    private static final System.Logger log = System.getLogger(TextOnlyHelper.class.getName());

    private final LaneAgents agents;
    private final AgentResourceService resources;
    private final Map<String, Running> running = new ConcurrentHashMap<>();

    /** A turn answering under a key, which {@link #cancel} stops from another thread whether it started yet or not. */
    private static final class Running
    {
        private Turn turn;
        private boolean cancelled;

        synchronized void started(Turn started)
        {
            turn = started;
            if (cancelled) {
                started.interrupt();
            }
        }

        synchronized void cancel()
        {
            cancelled = true;
            if (turn != null) {
                turn.interrupt();
            }
        }
    }

    public TextOnlyHelper(LaneAgents agents, AgentResourceService resources)
    {
        this.agents = requireNonNull(agents, "agents is null");
        this.resources = requireNonNull(resources, "resources is null");
    }

    /**
     * Returns the model's final answer to {@code prompt}, within the short time a rewrite takes.
     *
     * @param failure what the user is told when the model cannot answer, such as "The selected model could not write the comment"
     */
    public String answer(AgentModelSetting model, String prompt, String managedInstructions, String failure)
    {
        return answer(new AgentLaneId(model.configId()), Optional.of(model.model()), model.effort(), prompt, managedInstructions, failure);
    }

    /** Runs a short text request using the task's selected provider, model and effort. */
    public String answer(AgentLaneId laneId, Optional<String> model, Optional<String> effort, String prompt, String managedInstructions, String failure)
    {
        return answer(laneId, model, effort, prompt, managedInstructions, failure, MAXIMUM_RUNTIME);
    }

    /** Runs a text request using the task's selected provider, model and effort, with a caller-specific runtime limit. */
    public String answer(AgentLaneId laneId, Optional<String> model, Optional<String> effort, String prompt, String managedInstructions, String failure, Duration maximumRuntime)
    {
        return answer(laneId, model, effort, prompt, managedInstructions, failure, maximumRuntime, UUID.randomUUID().toString());
    }

    /**
     * Returns the model's final answer to {@code prompt}, given as long as the answer needs.
     *
     * @param maximumRuntime when the turn stops unanswered
     * @param key what {@link #cancel} names to stop this answer
     */
    public String answer(AgentModelSetting model, String prompt, String managedInstructions, String failure, Duration maximumRuntime, String key)
    {
        return answer(new AgentLaneId(model.configId()), Optional.of(model.model()), model.effort(), prompt, managedInstructions, failure, maximumRuntime, key);
    }

    private String answer(AgentLaneId laneId, Optional<String> model, Optional<String> effort, String prompt, String managedInstructions,
            String failure, Duration maximumRuntime, String key)
    {
        Running current = new Running();
        if (running.putIfAbsent(key, current) != null) {
            throw new IllegalStateException("An answer is already running for " + key);
        }
        try {
            return answer(laneId, model, effort, prompt, managedInstructions, failure, maximumRuntime, current);
        }
        finally {
            running.remove(key, current);
        }
    }

    /** Stops the answer running under the key; it ends cancelled, and its caller is told the model could not answer. */
    public void cancel(String key)
    {
        Running current = running.get(key);
        if (current != null) {
            current.cancel();
        }
    }

    private String answer(AgentLaneId laneId, Optional<String> model, Optional<String> effort, String prompt, String managedInstructions,
            String failure, Duration maximumRuntime, Running current)
    {
        TaskId scratchId = TaskId.random();
        TaskResources scratch = resources.allocate(scratchId);
        boolean stopped = false;
        TurnResult result;
        try {
            SessionOptions.Builder options = SessionOptions.in(OneShotSession.scratchWorktree(scratch, "text-only-worktree")).access(Access.TOOLS_ONLY);
            model.ifPresent(options::model);
            effort.ifPresent(options::effort);
            if (!managedInstructions.isBlank()) {
                options.instructions(managedInstructions);
            }
            Session session = agents.require(laneId).startSession(options.build());
            try {
                Turn turn = session.start(Input.text(prompt), TurnOptions.defaults().withTimeLimit(maximumRuntime), _ -> {});
                current.started(turn);
                result = await(turn, maximumRuntime);
            }
            finally {
                // Closing shows the process stopped, however the turn ended; only then is the scratch free to go.
                session.close();
                stopped = true;
            }
        }
        catch (AgentException | AgentUnavailableException unavailable) {
            throw new AgentUnavailableException(failure + ": " + unavailable.getMessage(), unavailable);
        }
        finally {
            if (stopped) {
                resources.delete(scratchId);
            }
            else {
                log.log(System.Logger.Level.WARNING, "Retaining text-only scratch because its provider may still be running for " + scratchId);
            }
        }
        return switch (result) {
            case TurnResult.Completed completed -> completed.finalText();
            case TurnResult.Failed failed -> throw new AgentUnavailableException(failure + ": "
                    + (failed.failure() == TurnResult.Failure.TIME_LIMIT ? "The model did not answer in time" : failed.message()));
            case TurnResult.Interrupted _ -> throw new AgentUnavailableException(failure + ": cancelled");
        };
    }

    /** The driver stops the turn at its limit; this wait is the backstop if that never reports. */
    private static TurnResult await(Turn turn, Duration maximumRuntime)
    {
        try {
            return turn.result().toCompletableFuture().get(maximumRuntime.toMillis(), TimeUnit.MILLISECONDS);
        }
        catch (TimeoutException timeout) {
            turn.interrupt();
            throw new AgentUnavailableException("The model did not answer in time", timeout);
        }
        catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            turn.interrupt();
            throw new AgentUnavailableException("Interrupted while the model answered", interrupted);
        }
        catch (ExecutionException impossible) {
            throw new IllegalStateException("A turn's result never fails", impossible);
        }
    }
}
