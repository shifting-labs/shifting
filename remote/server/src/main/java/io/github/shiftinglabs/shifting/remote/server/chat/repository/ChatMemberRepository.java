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

import io.github.shiftinglabs.shifting.remote.server.chat.entity.ChatConversationEntity;
import io.github.shiftinglabs.shifting.remote.server.chat.entity.ChatMemberEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.util.Collection;
import java.util.List;

public interface ChatMemberRepository
        extends JpaRepository<ChatMemberEntity, String>
{
    List<ChatMemberEntity> findByAccountId(String accountId);

    List<ChatMemberEntity> findByConversationId(String conversationId);

    /** The conversations on a person's list, topics too, the first one started first. */
    @Query("SELECT c FROM ChatMemberEntity m JOIN ChatConversationEntity c ON c.id = m.conversationId WHERE m.accountId = :accountId AND m.listed = true " +
            "ORDER BY c.startedAt, c.id")
    List<ChatConversationEntity> listed(String accountId);

    /** Someone new in a group, in each of its topics, with what was said before as read. */
    @Modifying(flushAutomatically = true)
    @Query("INSERT INTO ChatMemberEntity (id, conversationId, accountId, accepted, listed, muted, pinned, read) " +
            "SELECT CONCAT(c.id, ':', :accountId), c.id, :accountId, true, true, false, false, c.messages FROM ChatConversationEntity c WHERE c.groupId = :groupId")
    int enter(String groupId, String accountId);

    /** Everyone of a group in its new topic. */
    @Modifying(flushAutomatically = true)
    @Query("INSERT INTO ChatMemberEntity (id, conversationId, accountId, accepted, listed, muted, pinned, read) " +
            "SELECT CONCAT(:topicId, ':', p.accountId), :topicId, p.accountId, true, true, false, false, 0 FROM ChatGroupMemberEntity p WHERE p.groupId = :groupId")
    int open(String groupId, String topicId);

    /** Someone out of each of a group's topics. */
    @Modifying(flushAutomatically = true)
    @Query("DELETE FROM ChatMemberEntity m WHERE m.accountId = :accountId AND m.conversationId IN (SELECT c.id FROM ChatConversationEntity c WHERE c.groupId = :groupId)")
    int leave(String groupId, String accountId);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("DELETE FROM ChatMemberEntity m WHERE m.conversationId IN :conversationIds")
    int deleteIn(Collection<String> conversationIds);
}
