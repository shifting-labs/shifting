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
package io.github.shiftinglabs.shifting.remote.server.chat.repository;

import io.github.shiftinglabs.shifting.remote.server.chat.entity.ChatMessageEntity;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.util.Collection;
import java.util.List;

/** A withheld message counts for its sender alone. */
public interface ChatMessageRepository
        extends JpaRepository<ChatMessageEntity, String>
{
    boolean existsByConversationIdAndFromIdAndWithheldFalse(String conversationId, String fromId);

    @Query("SELECT COUNT(m) FROM ChatMessageEntity m WHERE m.conversationId = :conversationId AND m.number > :read AND m.fromId <> :viewerId " +
            "AND m.withheld = false AND m.deleted = false")
    long unread(String conversationId, String viewerId, long read);

    /** The latest changes first. */
    @Query("SELECT m FROM ChatMessageEntity m WHERE m.conversationId = :conversationId AND m.change > :since AND (m.withheld = false OR m.fromId = :viewerId) " +
            "ORDER BY m.change DESC")
    List<ChatMessageEntity> changedSince(String conversationId, String viewerId, long since, Limit limit);

    /** The newest first. */
    @Query("SELECT m FROM ChatMessageEntity m WHERE m.conversationId = :conversationId AND m.number < :before AND (m.withheld = false OR m.fromId = :viewerId) " +
            "ORDER BY m.number DESC")
    List<ChatMessageEntity> before(String conversationId, String viewerId, long before, Limit limit);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("DELETE FROM ChatMessageEntity m WHERE m.conversationId IN :conversationIds")
    int deleteIn(Collection<String> conversationIds);
}
