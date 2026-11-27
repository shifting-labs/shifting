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

import io.github.shiftinglabs.shifting.persistence.sqlite.entity.AssistantItemEntity;
import io.github.shiftinglabs.shifting.persistence.sqlite.entity.AssistantItemEntity.Delivery;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface AssistantItemJpaRepository
        extends JpaRepository<AssistantItemEntity, String>
{
    List<AssistantItemEntity> findByConversationIdOrderByOrdinalAsc(String conversationId);

    List<AssistantItemEntity> findByConversationIdOrderByOrdinalDesc(String conversationId, Pageable pageable);

    List<AssistantItemEntity> findByDeliveryOrderByConversationIdAscOrdinalAsc(Delivery delivery);

    List<AssistantItemEntity> findByConversationIdAndDelivery(String conversationId, Delivery delivery);

    @Query(value = "SELECT * FROM assistant_conversation_item WHERE conversation_id = :conversationId "
            + "AND json_extract(value, '$.kind') = 'USER' AND json_extract(value, '$.key') = :key ORDER BY ordinal ASC LIMIT 1", nativeQuery = true)
    Optional<AssistantItemEntity> findDelivery(String conversationId, String key);

    boolean existsByConversationIdAndDeliveryIsNotNull(String conversationId);

    long countByConversationId(String conversationId);

    void deleteByConversationIdIn(Collection<String> conversationIds);
}
