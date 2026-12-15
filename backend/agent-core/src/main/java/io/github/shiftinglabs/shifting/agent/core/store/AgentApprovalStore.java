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
package io.github.shiftinglabs.shifting.agent.core.store;

import io.github.shiftinglabs.shifting.agent.core.AgentApproval;
import io.github.shiftinglabs.shifting.agent.core.AgentEventPayload;
import io.github.shiftinglabs.shifting.agent.core.ApprovalDecision;
import io.github.shiftinglabs.shifting.agent.core.ApprovalId;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TurnId;

import java.util.List;
import java.util.Optional;

public interface AgentApprovalStore
{
    void insert(AgentApproval approval);

    Optional<AgentApproval> find(ApprovalId approvalId);

    /** Resolves only a still-pending row and returns whether this call won. */
    boolean resolve(ApprovalId approvalId, ApprovalDecision decision, AgentEventPayload.ApprovalOutcome outcome);

    List<AgentApproval> listPending(TurnId turnId);

    /** Bounded current cards for a display projection, oldest first. */
    List<AgentApproval> listPending(TurnId turnId, int limit);

    List<AgentApproval> listPending();

    /** The task's settled requests, including questions, denials and automatic decisions. */
    List<AgentApproval> listResolved(TaskId taskId);

    /** Whether an earlier "allow for this task" decision on the task covers {@code taskScope}. */
    boolean hasTaskAllow(TaskId taskId, String taskScope);
}
