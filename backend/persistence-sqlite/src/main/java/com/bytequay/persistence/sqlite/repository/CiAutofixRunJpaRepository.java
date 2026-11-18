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
package com.bytequay.persistence.sqlite.repository;

import com.bytequay.core.ci.CiAutofixRun.Status;
import com.bytequay.core.hosting.HostingServer;
import com.bytequay.persistence.sqlite.entity.CiAutofixRunEntity;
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

    List<CiAutofixRunEntity> findByParentTaskIdOrderByCreatedAtAsc(String parentTaskId);

    Optional<CiAutofixRunEntity> findByActiveBranchSlot(String activeBranchSlot);

    @Query("SELECT workspace.hostingServer FROM WorkspaceEntity workspace WHERE workspace.id = :workspaceId")
    Optional<HostingServer> findWorkspaceServer(@Param("workspaceId") String workspaceId);

    List<CiAutofixRunEntity> findAllByOrderByUpdatedAtDesc(Pageable pageable);

    @Query("SELECT run.id FROM CiAutofixRunEntity run WHERE run.status IN :statuses AND run.id > :after ORDER BY run.id")
    List<String> findUnfinishedIds(@Param("statuses") Collection<Status> statuses, @Param("after") String after, Pageable pageable);
}
