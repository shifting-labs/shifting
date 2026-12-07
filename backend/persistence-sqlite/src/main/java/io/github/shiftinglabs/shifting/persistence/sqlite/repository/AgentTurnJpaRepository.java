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

import io.github.shiftinglabs.shifting.persistence.sqlite.entity.AgentMetricsColumns;
import io.github.shiftinglabs.shifting.persistence.sqlite.entity.AgentTurnEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;

public interface AgentTurnJpaRepository
        extends JpaRepository<AgentTurnEntity, String>
{
    Optional<AgentTurnEntity> findByTaskIdAndIdempotencyKey(String taskId, String idempotencyKey);

    Optional<AgentTurnEntity> findByActiveTaskId(String taskId);

    List<AgentTurnEntity> findByTaskIdOrderByCreatedAtAsc(String taskId);

    @Query("""
            SELECT COUNT(turn) FROM AgentTurnEntity turn WHERE turn.taskId = :taskId AND turn.developmentOriginKind IS NULL
                AND turn.refinementParentUserTurnId IS NULL AND turn.privacyRepairParentUserTurnId IS NULL
            """)
    long countRequested(@Param("taskId") String taskId);

    @Query(value = """
            SELECT turn.* FROM agent_task task JOIN agent_turn turn ON turn.id = (
                SELECT latest.id FROM agent_turn latest WHERE latest.task_id = task.id
                ORDER BY latest.created_at DESC, latest.id DESC LIMIT 1)
            WHERE task.id IN :ids
            """, nativeQuery = true)
    List<AgentTurnEntity> findLatest(@Param("ids") Set<String> taskIds);

    @Query(value = """
            SELECT turn.* FROM agent_task task JOIN agent_turn turn ON turn.id = (
                SELECT latest.id FROM agent_turn latest WHERE latest.task_id = task.id
                    AND latest.development_result IS NOT NULL AND latest.refinement_parent_user_turn_id IS NULL
                ORDER BY latest.created_at DESC, latest.id DESC LIMIT 1)
            WHERE task.id IN :ids
            """, nativeQuery = true)
    List<AgentTurnEntity> findLatestDevelopmentResults(@Param("ids") Set<String> taskIds);

    interface TaskMetrics
    {
        String getTaskId();

        AgentMetricsColumns getMetrics();
    }

    @Query("SELECT turn.taskId AS taskId, turn.metrics AS metrics FROM AgentTurnEntity turn WHERE turn.taskId IN :ids")
    List<TaskMetrics> findMetricsForTasks(@Param("ids") Set<String> ids);

    @Query("SELECT turn.taskId AS taskId, turn.metrics AS metrics FROM AgentTurnEntity turn WHERE turn.endedAt >= :since")
    List<TaskMetrics> findMetricsEndedSince(@Param("since") Instant since);

    interface EndedTurn
    {
        Instant getEndedAt();

        String getModel();

        AgentMetricsColumns getMetrics();
    }

    // Providers rarely report the model they ran on, so a turn without one counts under the model it asked for.
    @Query("SELECT turn.endedAt AS endedAt, COALESCE(turn.model, turn.settings.requestedModel) AS model, turn.metrics AS metrics FROM AgentTurnEntity turn "
            + "WHERE turn.endedAt >= :since")
    List<EndedTurn> findEndedSince(@Param("since") Instant since);

    interface TurnIds
    {
        String getTaskId();

        String getTurnId();
    }

    @Query(value = """
            SELECT task.id AS taskId, turn.id AS turnId FROM agent_task task JOIN agent_turn turn ON turn.id = (
                SELECT first.id FROM agent_turn first WHERE first.task_id = task.id AND first.development_origin_kind IS NULL
                    AND first.parent_user_turn_id IS NULL AND first.refinement_parent_user_turn_id IS NULL AND first.privacy_repair_parent_user_turn_id IS NULL
                ORDER BY first.created_at, first.id LIMIT 1)
            WHERE task.id IN :ids
            """, nativeQuery = true)
    List<TurnIds> findInitialRequestedIds(@Param("ids") Set<String> ids);

    List<AgentTurnEntity> findByActiveTaskIdIsNotNullOrderByCreatedAtAsc();

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("DELETE FROM AgentTurnEntity turn WHERE turn.taskId = :taskId")
    void deleteByTaskId(@Param("taskId") String taskId);
}
