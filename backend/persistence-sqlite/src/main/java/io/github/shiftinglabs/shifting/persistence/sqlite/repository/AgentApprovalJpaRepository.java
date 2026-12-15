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

import io.github.shiftinglabs.shifting.agent.core.AgentEventPayload;
import io.github.shiftinglabs.shifting.agent.core.ApprovalDecision;
import io.github.shiftinglabs.shifting.persistence.sqlite.entity.AgentApprovalEntity;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;

public interface AgentApprovalJpaRepository
        extends JpaRepository<AgentApprovalEntity, String>
{
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            UPDATE AgentApprovalEntity approval
            SET approval.decision = :decision,
                approval.forTask = :forTask,
                approval.resolvedAt = :resolvedAt,
                approval.timedOut = :timedOut,
                approval.authorizationJson = :authorizationJson,
                approval.answersJson = :answersJson,
                approval.outcome = :outcome
            WHERE approval.id = :id
                AND approval.decision IS NULL
            """)
    int resolvePending(
            String id,
            ApprovalDecision.Decision decision,
            boolean forTask,
            Instant resolvedAt,
            boolean timedOut,
            String authorizationJson,
            String answersJson,
            AgentEventPayload.ApprovalOutcome outcome);

    List<AgentApprovalEntity> findByTurnIdAndDecisionIsNullOrderByRequestedAtAscIdAsc(String turnId);

    List<AgentApprovalEntity> findByTurnIdAndDecisionIsNullOrderByRequestedAtAscIdAsc(String turnId, Pageable page);

    List<AgentApprovalEntity> findByDecisionIsNullOrderByRequestedAtAscIdAsc();

    List<AgentApprovalEntity> findByTaskIdAndDecisionIsNotNull(String taskId);

    List<AgentApprovalEntity> findByTaskIdAndDecisionAndForTask(String taskId, ApprovalDecision.Decision decision, boolean forTask);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("DELETE FROM AgentApprovalEntity approval WHERE approval.taskId = :taskId")
    void deleteByTaskId(@Param("taskId") String taskId);
}
