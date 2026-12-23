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
package io.github.shiftinglabs.shifting.app.service.ai;

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.codej.Access;
import io.github.shiftinglabs.codej.SessionOptions;
import io.github.shiftinglabs.codej.Turn;
import io.github.shiftinglabs.codej.TurnResult;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.AgentUnavailableException;
import io.github.shiftinglabs.shifting.app.agent.runtime.LaneAgents;
import io.github.shiftinglabs.shifting.app.agent.runtime.LaneAgents.Picture;
import io.github.shiftinglabs.shifting.app.agent.runtime.StoppableTurn;
import io.github.shiftinglabs.shifting.app.service.settings.AgentModelSetting;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

import static com.google.common.base.Preconditions.checkState;
import static java.util.Objects.requireNonNull;

/** Runs one tool-free model turn in disposable scratch, with no task row or Git worktree, and returns its final answer. */
@Component
public class TextOnlyHelper
{
    /** For a read in the background, which nobody waits on; at Claude's highest effort one takes up to three minutes. */
    public static final Duration BACKGROUND_RUNTIME = Duration.ofMinutes(5);
    private static final Duration MAXIMUM_RUNTIME = Duration.ofSeconds(45);

    private final LaneAgents agents;
    private final Set<String> running = ConcurrentHashMap.newKeySet();

    public TextOnlyHelper(LaneAgents agents)
    {
        this.agents = requireNonNull(agents, "agents is null");
    }

    /**
     * The effort of a short read that settles whether the user is told of something: the one picked for their tasks, but Extra in place of
     * Claude's Max, which takes minutes over so short a read.
     */
    public static Optional<String> readEffort(Optional<String> picked)
    {
        return picked.map(effort -> effort.equals("Max") ? "Extra" : effort);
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
        return ask(laneId, model, effort, prompt, ImmutableList.of(), managedInstructions, failure, maximumRuntime, _ -> {});
    }

    /**
     * Returns the model's final answer to {@code prompt}, given as long as the answer needs.
     *
     * @param maximumRuntime when the turn stops unanswered
     * @param key names this answer; another answer under the same key is refused while it runs
     */
    public String answer(AgentModelSetting model, String prompt, String managedInstructions, String failure, Duration maximumRuntime, String key)
    {
        return answer(new AgentLaneId(model.configId()), Optional.of(model.model()), model.effort(), prompt, managedInstructions, failure, maximumRuntime, key);
    }

    /** Returns the model's final answer to {@code prompt} and the pictures beside it; another thread may stop {@code turn}, which throws here. */
    public String answer(AgentModelSetting model, String prompt, List<Picture> pictures, String failure, Duration maximumRuntime, StoppableTurn turn)
    {
        return ask(new AgentLaneId(model.configId()), Optional.of(model.model()), model.effort(), prompt, pictures, "", failure, maximumRuntime, turn::started);
    }

    private String answer(AgentLaneId laneId, Optional<String> model, Optional<String> effort, String prompt, String managedInstructions,
            String failure, Duration maximumRuntime, String key)
    {
        checkState(running.add(key), "An answer is already running for %s", key);
        try {
            return ask(laneId, model, effort, prompt, ImmutableList.of(), managedInstructions, failure, maximumRuntime, _ -> {});
        }
        finally {
            running.remove(key);
        }
    }

    private String ask(AgentLaneId laneId, Optional<String> model, Optional<String> effort, String prompt, List<Picture> pictures, String managedInstructions,
            String failure, Duration maximumRuntime, Consumer<Turn> started)
    {
        TurnResult result;
        try {
            result = agents.answerInScratch(laneId, "text-only-worktree", folder -> {
                SessionOptions.Builder options = SessionOptions.in(folder).access(Access.TOOLS_ONLY);
                model.ifPresent(options::model);
                effort.ifPresent(options::effort);
                if (!managedInstructions.isBlank()) {
                    options.instructions(managedInstructions);
                }
                return options.build();
            }, prompt, pictures, maximumRuntime, started, _ -> {}).result();
        }
        catch (AgentUnavailableException unavailable) {
            throw new AgentUnavailableException(failure + ": " + unavailable.getMessage(), unavailable);
        }
        return switch (result) {
            case TurnResult.Completed completed -> completed.finalText();
            case TurnResult.Failed failed -> throw new AgentUnavailableException(failure + ": "
                    + (failed.failure() == TurnResult.Failure.TIME_LIMIT ? "The model did not answer in time" : failed.message()));
            case TurnResult.Interrupted _ -> throw new AgentUnavailableException(failure + ": cancelled");
        };
    }
}
