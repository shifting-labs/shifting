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
package io.github.shiftinglabs.shifting.agent.core.impl;

import io.github.shiftinglabs.shifting.agent.core.AgentEventPayload;
import io.github.shiftinglabs.shifting.agent.core.AgentInputDelivery;
import io.github.shiftinglabs.shifting.agent.core.EventId;
import io.github.shiftinglabs.shifting.agent.core.QueuedAgentInput;
import io.github.shiftinglabs.shifting.agent.core.QueuedInputId;
import io.github.shiftinglabs.shifting.agent.core.TurnId;
import io.github.shiftinglabs.shifting.agent.core.store.AgentEventOutboxStore;
import io.github.shiftinglabs.shifting.agent.core.store.QueuedInputStore;
import io.github.shiftinglabs.shifting.agent.core.store.SteerDeliveryStore;

import java.time.Instant;
import java.util.Optional;

import static io.github.shiftinglabs.shifting.agent.core.AgentEventOutboxEntry.pendingInline;
import static io.github.shiftinglabs.shifting.agent.core.AgentEventOutboxEntry.pendingLifecycle;
import static io.github.shiftinglabs.shifting.agent.core.AgentEventSource.root;

final class SteerSettlement
{
    private static final String QUEUE_STEER_PREFIX = "queue-steer:";

    private SteerSettlement() {}

    static String queueSteerKey(QueuedInputId inputId, TurnId turnId)
    {
        return QUEUE_STEER_PREFIX + inputId + ":" + turnId;
    }

    /** Records the provider outcome and restores any definitely unsent queued input inside the caller's transaction. */
    static AgentInputDelivery recordSteer(AgentInputDelivery settled, SteerDeliveryStore steers, QueuedInputStore queue, AgentEventOutboxStore outbox, Instant now)
    {
        AgentInputDelivery recorded = steers.update(settled);
        if (settled.state() == AgentInputDelivery.State.FAILED || settled.state() == AgentInputDelivery.State.UNKNOWN) {
            String code = settled.state() == AgentInputDelivery.State.FAILED ? "STEER_FAILED" : "STEER_UNKNOWN";
            outbox.insert(pendingInline(EventId.random(), settled.taskId(), Optional.of(settled.turnId()), root(),
                    new AgentEventPayload.Error(code, settled.failure().orElseThrow(), false), now));
        }
        if (settled.state() == AgentInputDelivery.State.FAILED && settled.idempotencyKey().startsWith(QUEUE_STEER_PREFIX)) {
            queue.listQueued(settled.taskId()).stream()
                    .filter(input -> settled.idempotencyKey().equals(queueSteerKey(input.id(), settled.turnId())))
                    .findFirst().ifPresent(input -> restoreRefusedSteer(input, settled, queue, outbox, now));
        }
        return recorded;
    }

    static void restoreRefusedSteer(QueuedAgentInput input, AgentInputDelivery refused, QueuedInputStore queue, AgentEventOutboxStore outbox, Instant now)
    {
        EventId message = EventId.steerMessage(refused.id());
        if (input.state() != QueuedAgentInput.State.STARTED || !input.messageEventId().equals(Optional.of(message))) {
            return;
        }
        queue.update(input.steerRefused(message, "Could not add it to the running turn: " + refused.failure().orElseThrow(), now));
        outbox.insert(pendingLifecycle(EventId.random(), refused.taskId(), Optional.of(refused.turnId()),
                AgentEventPayload.LifecyclePhase.QUEUE_CHANGED, "Queued input returned after its steer failed", now));
    }
}
