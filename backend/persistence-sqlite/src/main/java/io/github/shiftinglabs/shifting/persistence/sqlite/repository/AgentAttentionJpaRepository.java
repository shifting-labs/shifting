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
import io.github.shiftinglabs.shifting.persistence.sqlite.entity.AgentTaskEntity;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Set;

public interface AgentAttentionJpaRepository
        extends Repository<AgentTaskEntity, String>
{
    @Query("""
            SELECT approval.id AS id, task.workspaceId AS workspaceId, task.id AS taskId, approval.turnId AS turnId,
                task.title AS title, approval.requestedAt AS occurredAt, task.terminalAt AS terminalAt,
                approval.resolvedAt AS resolvedAt, approval.outcome AS outcome
            FROM AgentApprovalEntity approval JOIN AgentTaskEntity task ON task.id = approval.taskId
            WHERE task.workspaceId IN :workspaceIds AND
                ((approval.decision IS NULL AND approval.requestedAt >= :retainedSince) OR approval.resolvedAt >= :retainedSince)
            ORDER BY CASE WHEN approval.decision IS NULL AND approval.requestedAt > :pendingSince THEN 0 ELSE 1 END,
                COALESCE(approval.resolvedAt, approval.requestedAt) DESC, approval.id
            """)
    List<AgentAttentionHead> decisions(Set<String> workspaceIds, Instant pendingSince, Instant retainedSince, Pageable page);

    @Query("""
            SELECT approval.id AS id, task.workspaceId AS workspaceId, task.id AS taskId, approval.turnId AS turnId,
                task.title AS title, approval.requestedAt AS occurredAt, task.terminalAt AS terminalAt,
                approval.resolvedAt AS resolvedAt, approval.outcome AS outcome
            FROM AgentApprovalEntity approval JOIN AgentTaskEntity task ON task.id = approval.taskId
            WHERE task.workspaceId IN :workspaceIds AND approval.outcome = :allowed AND approval.authorizationJson IS NULL AND approval.resolvedAt >= :since
            ORDER BY approval.resolvedAt, approval.id
            """)
    List<AgentAttentionHead> answered(Set<String> workspaceIds, AgentEventPayload.ApprovalOutcome allowed, Instant since);

    @Query("""
            SELECT COALESCE(turn.id, task.id) AS id, task.workspaceId AS workspaceId, task.id AS taskId, turn.id AS turnId,
                task.title AS title, COALESCE(turn.endedAt, turn.createdAt, task.terminalAt) AS occurredAt,
                task.terminalAt AS terminalAt
            FROM AgentTaskEntity task LEFT JOIN AgentTurnEntity turn ON turn.taskId = task.id
                AND turn.developmentResult IS NOT NULL AND turn.endedAt IS NOT NULL AND turn.refinementParentUserTurnId IS NULL AND turn.privacyRepairParentUserTurnId IS NULL
                AND NOT EXISTS (SELECT newer.id FROM AgentTurnEntity newer WHERE newer.taskId = task.id
                    AND newer.developmentResult IS NOT NULL AND newer.endedAt IS NOT NULL
                    AND newer.refinementParentUserTurnId IS NULL AND newer.privacyRepairParentUserTurnId IS NULL
                    AND (newer.createdAt > turn.createdAt OR newer.createdAt = turn.createdAt AND newer.id > turn.id))
            WHERE task.workspaceId IN :workspaceIds AND (task.terminalAt IS NULL OR task.terminalAt >= :retainedSince)
                AND (turn.id IS NOT NULL OR task.summaryJson IS NOT NULL AND task.terminalAt IS NOT NULL)
            ORDER BY COALESCE(turn.endedAt, turn.createdAt, task.terminalAt) DESC, task.id
            """)
    List<AgentAttentionHead> results(Set<String> workspaceIds, Instant retainedSince, Pageable page);

    /** Reviews whose latest verdict run ended, as of their task's latest ended turn; review turns carry no development result. */
    @Query("""
            SELECT turn.id AS id, task.workspaceId AS workspaceId, task.id AS taskId, turn.id AS turnId,
                task.title AS title, run.endedAt AS occurredAt, task.terminalAt AS terminalAt
            FROM AgentReviewEntity review JOIN AgentTaskEntity task ON task.id = review.taskId
                JOIN AgentReviewRunEntity run ON run.id = review.latestCompletedRunId
                JOIN AgentTurnEntity turn ON turn.taskId = task.id AND turn.endedAt IS NOT NULL
                    AND NOT EXISTS (SELECT newer.id FROM AgentTurnEntity newer WHERE newer.taskId = task.id AND newer.endedAt IS NOT NULL
                        AND (newer.createdAt > turn.createdAt OR newer.createdAt = turn.createdAt AND newer.id > turn.id))
            WHERE task.workspaceId IN :workspaceIds AND run.endedAt >= :retainedSince AND (task.terminalAt IS NULL OR task.terminalAt >= :retainedSince)
            ORDER BY run.endedAt DESC, task.id
            """)
    List<AgentAttentionHead> reviewResults(Set<String> workspaceIds, Instant retainedSince, Pageable page);
}
