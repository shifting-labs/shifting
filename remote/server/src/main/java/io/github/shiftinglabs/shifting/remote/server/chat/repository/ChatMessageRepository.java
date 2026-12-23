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
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.util.Collection;
import java.util.List;

/** A withheld message counts for its sender alone, one in a thread only for whom it reaches, and one in a group not for whoever blocked its sender. */
public interface ChatMessageRepository
        extends JpaRepository<ChatMessageEntity, String>, JpaSpecificationExecutor<ChatMessageEntity>
{
    String NOT_BLOCKED = "NOT EXISTS (SELECT 1 FROM ChatBlockEntity b WHERE b.blockerId = s.accountId AND b.blockedId = m.fromId)";

    boolean existsByConversationIdAndFromIdAndWithheldFalseAndEventNull(String conversationId, String fromId);

    @Query("SELECT COUNT(m) FROM ChatMessageEntity m WHERE m.conversationId = :conversationId AND m.number > :read AND m.fromId <> :viewerId " +
            "AND m.withheld = false AND m.event IS NULL AND m.deleted = false")
    long unread(String conversationId, String viewerId, long read);

    /** The unread messages of a group's topic outside its threads, for each of these people who has any. */
    @Query("SELECT s.accountId AS accountId, COUNT(m) AS messages FROM ChatMemberEntity s JOIN ChatMessageEntity m ON m.conversationId = s.conversationId " +
            "WHERE s.conversationId = :conversationId AND s.accountId IN :accountIds AND m.number > s.read AND m.fromId <> s.accountId " +
            "AND m.thread IS NULL AND m.event IS NULL AND m.deleted = false AND " + NOT_BLOCKED + " GROUP BY s.accountId")
    List<Unread> unread(String conversationId, Collection<String> accountIds);

    /** The unread messages of a group's topic that reach each of these people, in its threads or outside them. */
    @Query("SELECT s.accountId AS accountId, COUNT(m) AS messages FROM ChatMemberEntity s JOIN ChatMessageEntity m ON m.conversationId = s.conversationId " +
            "JOIN ChatReachEntity r ON r.messageId = m.id AND r.accountId = s.accountId " +
            "WHERE s.conversationId = :conversationId AND s.accountId IN :accountIds AND m.number > s.read AND m.deleted = false " +
            "AND (m.thread IS NOT NULL OR :threadsOnly = false) AND " + NOT_BLOCKED + " GROUP BY s.accountId")
    List<Unread> reached(String conversationId, Collection<String> accountIds, boolean threadsOnly);

    interface Unread
    {
        String getAccountId();

        long getMessages();
    }

    /** What the threads under these messages hold, without its words, the first reply first. */
    @Query("SELECT m.thread AS thread, m.fromId AS fromId, m.number AS number, m.sentAt AS sentAt FROM ChatMessageEntity m " +
            "WHERE m.thread IN :threads AND m.deleted = false ORDER BY m.number")
    List<Reply> replies(Collection<String> threads);

    interface Reply
    {
        String getThread();

        String getFromId();

        long getNumber();

        long getSentAt();
    }

    List<ChatMessageEntity> findByFromIdAndDeletedFalse(String fromId);

    /** The latest changes first. */
    @Query("SELECT m FROM ChatMessageEntity m WHERE m.conversationId = :conversationId AND m.change > :since AND (m.withheld = false OR m.fromId = :viewerId) " +
            "ORDER BY m.change DESC")
    List<ChatMessageEntity> changedSince(String conversationId, String viewerId, long since, Limit limit);

    /** The newest outside threads first. */
    @Query("SELECT m FROM ChatMessageEntity m WHERE m.conversationId = :conversationId AND m.number < :before AND (m.withheld = false OR m.fromId = :viewerId) " +
            "AND m.thread IS NULL ORDER BY m.number DESC")
    List<ChatMessageEntity> before(String conversationId, String viewerId, long before, Limit limit);

    /** The newest first. */
    @Query("SELECT m FROM ChatMessageEntity m WHERE m.conversationId = :conversationId AND m.thread = :thread AND m.number < :before ORDER BY m.number DESC")
    List<ChatMessageEntity> inThread(String conversationId, String thread, long before, Limit limit);

    /** The last pinned first. */
    @Query("SELECT m FROM ChatMessageEntity m WHERE m.conversationId = :conversationId AND m.pinnedAt IS NOT NULL ORDER BY m.pinnedAt DESC, m.number DESC")
    List<ChatMessageEntity> pinned(String conversationId);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("DELETE FROM ChatMessageEntity m WHERE m.conversationId IN :conversationIds")
    int deleteIn(Collection<String> conversationIds);
}
