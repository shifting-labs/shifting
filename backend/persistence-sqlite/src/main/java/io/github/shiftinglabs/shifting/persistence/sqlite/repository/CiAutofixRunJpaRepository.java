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

import io.github.shiftinglabs.shifting.core.ci.CiAutofixRun.Status;
import io.github.shiftinglabs.shifting.core.hosting.HostingServer;
import io.github.shiftinglabs.shifting.persistence.sqlite.entity.CiAutofixRunEntity;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface CiAutofixRunJpaRepository
        extends JpaRepository<CiAutofixRunEntity, String>
{
    Optional<CiAutofixRunEntity> findByStartIdempotencyKey(String startIdempotencyKey);

    Optional<CiAutofixRunEntity> findByAgentTaskId(String agentTaskId);

    // The first inserted run wins a tie at the latest timestamp in both a task detail and a task list.
    @Query(value = "SELECT * FROM ci_autofix_run WHERE parent_task_id = :parentTaskId ORDER BY created_at, rowid", nativeQuery = true)
    List<CiAutofixRunEntity> findByParentTaskIdOrderByCreatedAtAsc(@Param("parentTaskId") String parentTaskId);

    @Query(value = """
            SELECT run.* FROM agent_task task JOIN ci_autofix_run run ON run.id = (
                SELECT latest.id FROM ci_autofix_run latest WHERE latest.parent_task_id = task.id
                ORDER BY latest.created_at DESC, latest.rowid LIMIT 1)
            WHERE task.id IN :ids
            """, nativeQuery = true)
    List<CiAutofixRunEntity> findLatestForParents(@Param("ids") Collection<String> ids);

    Optional<CiAutofixRunEntity> findByActiveBranchSlot(String activeBranchSlot);

    @Query("SELECT workspace.hostingServer FROM WorkspaceEntity workspace WHERE workspace.id = :workspaceId")
    Optional<Stored<HostingServer>> findWorkspaceServer(@Param("workspaceId") String workspaceId);

    List<CiAutofixRunEntity> findAllByOrderByUpdatedAtDesc(Pageable pageable);

    @Query("SELECT run.id FROM CiAutofixRunEntity run WHERE run.status IN :statuses AND run.id > :after ORDER BY run.id")
    List<String> findUnfinishedIds(@Param("statuses") Collection<Status> statuses, @Param("after") String after, Pageable pageable);
}
