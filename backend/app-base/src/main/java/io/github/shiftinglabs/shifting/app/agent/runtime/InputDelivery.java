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

import io.github.shiftinglabs.shifting.agent.core.AgentTurn;
import io.github.shiftinglabs.shifting.agent.core.QueuedAgentInput;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TurnState;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTurnStore;
import io.github.shiftinglabs.shifting.agent.core.store.QueuedInputStore;

import java.util.Optional;

import static java.util.Objects.requireNonNull;

/** What became of an input sent under a key: where it waits, and the turn it went into. */
public record InputDelivery(Optional<QueuedAgentInput> queued, Optional<AgentTurn> turn)
{
    public static final InputDelivery NONE = new InputDelivery(Optional.empty(), Optional.empty());

    public InputDelivery
    {
        requireNonNull(queued, "queued is null");
        requireNonNull(turn, "turn is null");
    }

    /**
     * A queued input runs under the queue's own turn key, so its turn is found through the queue row while that turn holds it; a paused,
     * uncertain or removed row outlived the turn that claimed it, so the row itself says what became of the input. A direct send's turn
     * is found by the input's key.
     */
    public static InputDelivery find(QueuedInputStore queue, AgentTurnStore turns, TaskId taskId, String key)
    {
        Optional<QueuedAgentInput> queued = queue.findQueuedByIdempotencyKey(taskId, key);
        Optional<AgentTurn> turn = queued.isPresent()
                ? queued.filter(input -> input.state() == QueuedAgentInput.State.STARTING || input.state() == QueuedAgentInput.State.STARTED)
                        .flatMap(QueuedAgentInput::turnId).flatMap(turns::find)
                : turns.findByIdempotencyKey(taskId, key);
        return new InputDelivery(queued, turn);
    }

    /** Waiting, running or answered: sending it again could run it twice. */
    public boolean live()
    {
        return turn.map(value -> !value.state().terminal() || value.state() == TurnState.COMPLETED)
                .orElseGet(() -> queued.filter(input -> input.state() == QueuedAgentInput.State.QUEUED || input.state() == QueuedAgentInput.State.STARTING
                        || input.state() == QueuedAgentInput.State.STARTED).isPresent());
    }

    /** Waiting or running: what it asks for is still to come. */
    public boolean waiting()
    {
        return turn.map(value -> !value.state().terminal()).orElseGet(this::live);
    }

    public Optional<String> state()
    {
        return turn.map(value -> value.state().name()).or(() -> queued.map(value -> value.state().name()));
    }

    /** Why an input that ended without an answer stopped, as its turn or queue row recorded it. */
    public Optional<String> reason()
    {
        return turn.flatMap(AgentTurn::terminalReason).or(() -> queued.flatMap(QueuedAgentInput::pauseReason));
    }
}
