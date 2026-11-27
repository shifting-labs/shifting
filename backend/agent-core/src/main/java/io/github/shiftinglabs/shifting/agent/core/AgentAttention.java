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

import java.time.Instant;
import java.util.Optional;

import static java.util.Objects.requireNonNull;

/** Source identities and lifecycle times only; no result, approval, prompt, or transcript body. */
public record AgentAttention(String id, Kind kind, String workspaceId, TaskId taskId, Optional<TurnId> turnId, String title,
        Instant occurredAt, Optional<Instant> terminalAt, Optional<Instant> resolvedAt, Optional<AgentEventPayload.ApprovalOutcome> outcome)
{
    public AgentAttention
    {
        requireNonNull(id, "id is null");
        requireNonNull(kind, "kind is null");
        requireNonNull(workspaceId, "workspaceId is null");
        requireNonNull(taskId, "taskId is null");
        requireNonNull(turnId, "turnId is null");
        requireNonNull(title, "title is null");
        requireNonNull(occurredAt, "occurredAt is null");
        requireNonNull(terminalAt, "terminalAt is null");
        requireNonNull(resolvedAt, "resolvedAt is null");
        requireNonNull(outcome, "outcome is null");
    }

    public enum Kind
    {
        RESULT,
        DECISION
    }
}
