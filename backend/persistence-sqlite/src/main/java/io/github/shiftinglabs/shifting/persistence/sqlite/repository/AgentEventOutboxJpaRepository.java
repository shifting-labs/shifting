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

import io.github.shiftinglabs.shifting.persistence.sqlite.entity.AgentEventOutboxEntity;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.Set;

public interface AgentEventOutboxJpaRepository
        extends JpaRepository<AgentEventOutboxEntity, Long>
{
    Optional<AgentEventOutboxEntity> findByEventId(String eventId);

    Optional<AgentEventOutboxEntity> findFirstByTaskIdAndPayloadKindOrderByIdAsc(String taskId, String payloadKind);

    Optional<AgentEventOutboxEntity> findFirstByTaskIdAndTurnIdAndPayloadKindOrderByIdAsc(String taskId, String turnId, String payloadKind);

    List<AgentEventOutboxEntity> findByEventSequenceIsNullOrderByIdAsc(Pageable pageable);

    List<AgentEventOutboxEntity> findByEventSequenceIsNullAndTaskIdNotInOrderByIdAsc(Set<String> excludedTasks, Pageable pageable);

    List<AgentEventOutboxEntity> findByTaskIdAndEventSequenceIsNullOrderByIdAsc(String taskId, Pageable pageable);

    boolean existsByTaskIdAndEventSequenceIsNull(String taskId);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("DELETE FROM AgentEventOutboxEntity entry WHERE entry.taskId = :taskId")
    void deleteByTaskId(@Param("taskId") String taskId);
}
