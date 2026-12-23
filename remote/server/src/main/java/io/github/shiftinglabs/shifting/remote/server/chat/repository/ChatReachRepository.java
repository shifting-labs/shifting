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

import io.github.shiftinglabs.shifting.remote.server.chat.entity.ChatReachEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.util.Collection;
import java.util.List;

public interface ChatReachRepository
        extends JpaRepository<ChatReachEntity, String>
{
    List<ChatReachEntity> findByMessageIdIn(Collection<String> messageIds);

    void deleteByMessageId(String messageId);

    /** Those of someone, and those of what they wrote. */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("DELETE FROM ChatReachEntity r WHERE r.accountId = :accountId OR r.messageId IN (SELECT m.id FROM ChatMessageEntity m WHERE m.fromId = :accountId)")
    int deleteNaming(String accountId);

    /** Those of someone by what another wrote. */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("DELETE FROM ChatReachEntity r WHERE r.accountId = :accountId AND EXISTS (SELECT 1 FROM ChatMessageEntity m WHERE m.id = r.messageId AND m.fromId = :fromId)")
    int deleteBetween(String accountId, String fromId);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("DELETE FROM ChatReachEntity r WHERE r.messageId IN (SELECT m.id FROM ChatMessageEntity m WHERE m.conversationId IN :conversationIds)")
    int deleteIn(Collection<String> conversationIds);
}
