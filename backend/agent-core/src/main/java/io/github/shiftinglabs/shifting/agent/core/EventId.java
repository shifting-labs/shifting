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
package io.github.shiftinglabs.shifting.agent.core;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

import static io.github.shiftinglabs.shifting.core.domain.Checks.checkText;
import static java.util.Objects.requireNonNull;

public record EventId(UUID value)
{
    public EventId
    {
        requireNonNull(value, "value is null");
    }

    public static EventId random()
    {
        return new EventId(UUID.randomUUID());
    }

    public static EventId valueOf(String value)
    {
        return new EventId(UUID.fromString(value));
    }

    /** One readiness report for a completed native tool item in its bound turn. */
    public static EventId developmentResult(TaskId taskId, TurnId turnId, String providerItemId)
    {
        requireNonNull(taskId, "taskId is null");
        requireNonNull(turnId, "turnId is null");
        requireNonNull(providerItemId, "providerItemId is null");
        checkText(providerItemId, "providerItemId");
        String key = "shifting-development-result:" + taskId + ":" + turnId + ":" + providerItemId;
        return new EventId(UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8)));
    }

    /** Stable identity for the user-message event coupled to one steer delivery. */
    public static EventId steerMessage(InputDeliveryId deliveryId)
    {
        requireNonNull(deliveryId, "deliveryId is null");
        String key = "shifting-agent-steer-message-v2:" + deliveryId;
        return new EventId(UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8)));
    }

    @Override
    public String toString()
    {
        return value.toString();
    }
}
