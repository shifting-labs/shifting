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

import io.github.shiftinglabs.shifting.agent.core.CleanupState;
import io.github.shiftinglabs.shifting.agent.core.TaskState;
import io.github.shiftinglabs.shifting.agent.spi.AgentPermissionPolicy;
import io.github.shiftinglabs.shifting.persistence.sqlite.entity.AgentTaskEntity;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Set;

public interface AgentTaskJpaRepository
        extends JpaRepository<AgentTaskEntity, String>
{
    List<AgentTaskEntity> findAllByOrderByUpdatedAtDesc(Pageable pageable);

    List<AgentTaskEntity> findByWorkspaceIdAndInteractiveTrueOrderByUpdatedAtDesc(String workspaceId, Pageable pageable);

    List<AgentTaskEntity> findByWorkspaceIdOrderByCreatedAtAsc(String workspaceId);

    List<AgentTaskEntity> findByStateNotInOrderByCreatedAtAsc(Collection<TaskState> states);

    interface WorkflowPull
    {
        String getTaskId();

        int getNumber();

        Instant getUpdatedAt();
    }

    @Query("""
            SELECT review.taskId AS taskId, review.number AS number, review.updatedAt AS updatedAt
            FROM AgentReviewEntity review WHERE review.taskId IN :ids AND review.number IS NOT NULL
            UNION ALL
            SELECT pick.agentTaskId, pick.providerPullRequestNumber, pick.updatedAt
            FROM CherryPickExecutionEntity pick WHERE pick.agentTaskId IN :ids AND pick.providerPullRequestNumber IS NOT NULL
            UNION ALL
            SELECT run.agentTaskId, run.pullRequestNumber, run.updatedAt
            FROM CiAutofixRunEntity run WHERE run.agentTaskId IN :ids AND run.parentTaskId IS NULL
            """)
    List<WorkflowPull> findWorkflowPulls(@Param("ids") Set<String> taskIds);

    @Query("""
            FROM AgentTaskEntity task
            WHERE task.state IN :terminalStates
              AND task.permissionPolicy = :permissionPolicy
              AND task.generatedBranch IS NOT NULL
              AND task.worktreeRemovedAt IS NULL
              AND task.cleanupState <> :deleted
              AND task.updatedAt <= :retryBefore
            ORDER BY task.updatedAt ASC
            """)
    List<AgentTaskEntity> findPendingWorktreeCleanup(
            @Param("terminalStates") Collection<TaskState> terminalStates,
            @Param("permissionPolicy") AgentPermissionPolicy permissionPolicy,
            @Param("deleted") CleanupState deleted,
            @Param("retryBefore") Instant retryBefore);

    @Query("""
            FROM AgentTaskEntity task
            WHERE task.state IN :terminalStates
              AND task.cleanupState <> :deleted
              AND task.deleteAfter <= :now
              AND (task.cleanupState <> :retryPending OR task.updatedAt <= :retryBefore)
              AND (
                    task.interactive = true
                    OR task.generatedBranch IS NULL
                    OR task.worktreeRemovedAt IS NOT NULL
                    OR task.permissionPolicy NOT IN :workflowPolicies
              )
            ORDER BY task.updatedAt ASC
            """)
    List<AgentTaskEntity> findCleanupDue(
            @Param("terminalStates") Collection<TaskState> terminalStates,
            @Param("deleted") CleanupState deleted,
            @Param("retryPending") CleanupState retryPending,
            @Param("workflowPolicies") Collection<AgentPermissionPolicy> workflowPolicies,
            @Param("now") Instant now,
            @Param("retryBefore") Instant retryBefore,
            Pageable pageable);

    @Query("""
            FROM AgentTaskEntity task
            WHERE task.interactive = true
              AND task.state = :completed
              AND task.archivedAt IS NULL
              AND task.terminalAt <= :completedBefore
            ORDER BY task.terminalAt ASC
            """)
    List<AgentTaskEntity> findArchiveDue(@Param("completed") TaskState completed, @Param("completedBefore") Instant completedBefore, Pageable pageable);
}
