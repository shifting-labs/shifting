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
package io.github.shiftinglabs.shifting.persistence.sqlite.store;

import io.github.shiftinglabs.shifting.agent.core.AgentApproval;
import io.github.shiftinglabs.shifting.agent.core.AgentEventPayload;
import io.github.shiftinglabs.shifting.agent.core.AgentStorageException;
import io.github.shiftinglabs.shifting.agent.core.ApprovalDecision;
import io.github.shiftinglabs.shifting.agent.core.ApprovalId;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TurnId;
import io.github.shiftinglabs.shifting.agent.core.store.AgentApprovalStore;
import io.github.shiftinglabs.shifting.persistence.sqlite.entity.AgentApprovalEntity;
import io.github.shiftinglabs.shifting.persistence.sqlite.repository.AgentApprovalJpaRepository;
import org.springframework.dao.DataAccessException;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static io.github.shiftinglabs.shifting.persistence.sqlite.store.StoreWrites.AGENT;
import static java.util.Objects.requireNonNull;

@Repository
@Transactional(readOnly = true)
public class SqliteAgentApprovalStore
        implements AgentApprovalStore
{
    private final AgentApprovalJpaRepository repository;

    public SqliteAgentApprovalStore(AgentApprovalJpaRepository repository)
    {
        this.repository = requireNonNull(repository, "repository is null");
    }

    @Override
    @Transactional
    public void insert(AgentApproval approval)
    {
        requireNonNull(approval, "approval is null");
        StoreWrites.insert(repository, approval.request().id().toString(), "Approval", () -> AgentApprovalEntity.fromDomain(approval), AGENT);
    }

    @Override
    public Optional<AgentApproval> find(ApprovalId approvalId)
    {
        requireNonNull(approvalId, "approvalId is null");
        return repository.findById(approvalId.toString()).map(AgentApprovalEntity::toDomain);
    }

    @Override
    @Transactional
    public boolean resolve(ApprovalId approvalId, ApprovalDecision decision, AgentEventPayload.ApprovalOutcome outcome)
    {
        requireNonNull(approvalId, "approvalId is null");
        requireNonNull(decision, "decision is null");
        requireNonNull(outcome, "outcome is null");
        checkArgument(decision.approvalId().equals(approvalId), "decision belongs to another approval");
        checkArgument(AgentApproval.matches(decision, outcome), "decision and outcome do not match");
        try {
            return repository.resolvePending(
                    approvalId.toString(),
                    decision.decision(),
                    decision.forTask(),
                    decision.resolvedAt(),
                    decision.timedOut(),
                    AgentApprovalEntity.authorizationJson(decision),
                    AgentApprovalEntity.answersJson(decision),
                    outcome) == 1;
        }
        catch (DataAccessException e) {
            throw new AgentStorageException("Cannot resolve approval " + approvalId, e);
        }
    }

    @Override
    public List<AgentApproval> listPending(TurnId turnId)
    {
        requireNonNull(turnId, "turnId is null");
        return repository.findByTurnIdAndDecisionIsNullOrderByRequestedAtAscIdAsc(turnId.toString()).stream()
                .map(AgentApprovalEntity::toDomain)
                .collect(toImmutableList());
    }

    @Override
    public List<AgentApproval> listPending(TurnId turnId, int limit)
    {
        checkArgument(limit > 0 && limit <= 17, "Decision page limit must be between 1 and 17");
        return repository.findByTurnIdAndDecisionIsNullOrderByRequestedAtAscIdAsc(turnId.toString(), PageRequest.of(0, limit)).stream()
                .map(AgentApprovalEntity::toDomain).collect(toImmutableList());
    }

    @Override
    public List<AgentApproval> listPending()
    {
        return repository.findByDecisionIsNullOrderByRequestedAtAscIdAsc().stream()
                .map(AgentApprovalEntity::toDomain)
                .collect(toImmutableList());
    }

    @Override
    public List<AgentApproval> listResolved(TaskId taskId)
    {
        requireNonNull(taskId, "taskId is null");
        return repository.findByTaskIdAndDecisionIsNotNull(taskId.toString()).stream().map(AgentApprovalEntity::toDomain).collect(toImmutableList());
    }

    @Override
    public boolean hasTaskAllow(TaskId taskId, String taskScope)
    {
        requireNonNull(taskId, "taskId is null");
        requireNonNull(taskScope, "taskScope is null");
        // The scope lives inside the request JSON, so the row filter narrows to the task's allows and Java matches the scope.
        return repository.findByTaskIdAndDecisionAndForTask(taskId.toString(), ApprovalDecision.Decision.ALLOW, true).stream()
                .map(AgentApprovalEntity::toDomain)
                .anyMatch(approval -> approval.request().providerRequest().taskScope().equals(Optional.of(taskScope)));
    }
}
