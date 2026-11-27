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
package io.github.shiftinglabs.shifting.persistence.sqlite.repository;

import io.github.shiftinglabs.shifting.agent.core.AgentEventPayload.ApprovalOutcome;

import java.time.Instant;

/** Scalar projection deliberately excludes request_json, summary_json and development_result. */
public interface AgentAttentionHead
{
    String getId();

    String getWorkspaceId();

    String getTaskId();

    String getTurnId();

    String getTitle();

    Instant getOccurredAt();

    Instant getTerminalAt();

    Instant getResolvedAt();

    ApprovalOutcome getOutcome();
}
