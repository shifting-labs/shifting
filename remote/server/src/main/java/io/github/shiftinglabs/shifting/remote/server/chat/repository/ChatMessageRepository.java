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
import java.util.stream.Stream;

/** A withheld message counts for its sender alone, and one in a thread only for whom it reaches. */
public interface ChatMessageRepository
        extends JpaRepository<ChatMessageEntity, String>
{
    boolean existsByConversationIdAndFromIdAndWithheldFalseAndEventNull(String conversationId, String fromId);

    /** The latest messages of someone in a conversation that only they see. */
    @Query("SELECT m.number FROM ChatMessageEntity m WHERE m.conversationId = :conversationId AND m.fromId = :fromId AND m.withheld = true ORDER BY m.number DESC")
    List<Long> withheld(String conversationId, String fromId, Limit limit);

    /**
     * What someone hasn't read of a direct conversation, by its numbers, as far as the limit: the more waits unread, the longer counting all of
     * it takes. That the other came with their invite is news; what one pinned isn't.
     */
    @Query("SELECT m.number FROM ChatMessageEntity m WHERE m.conversationId = :conversationId AND m.number > :read AND m.fromId <> :viewerId " +
            "AND m.withheld = false AND (m.event IS NULL OR m.event = JOINED) AND m.deleted = false")
    List<Long> unread(String conversationId, String viewerId, long read, Limit limit);

    /** The newest messages of a group's topic outside its threads, without their words. */
    @Query("SELECT m.number AS number, m.fromId AS fromId FROM ChatMessageEntity m WHERE m.conversationId = :conversationId " +
            "AND m.thread IS NULL AND m.event IS NULL AND m.deleted = false ORDER BY m.number DESC")
    List<Newest> newest(String conversationId, Limit limit);

    /** Records, as each value read through an interface would cost as much as a query's row. */
    record Newest(long number, String fromId) {}

    /**
     * Whom the messages in a group's topic after this one reach who haven't read them: how many, and how many of those are in threads.
     * It names each seat by its ID, so SQLite goes from the messages to whom they reach, not through everyone for each message.
     */
    @Query("SELECT r.accountId AS accountId, COUNT(m) AS messages, COUNT(m.thread) AS inThreads FROM ChatMessageEntity m JOIN ChatReachEntity r ON r.messageId = m.id " +
            "JOIN ChatMemberEntity s ON s.id = CONCAT(m.conversationId, ':', r.accountId) " +
            "WHERE m.conversationId = :conversationId AND m.number > :after AND m.number > s.read AND m.deleted = false GROUP BY r.accountId")
    List<Reached> reached(String conversationId, long after);

    record Reached(String accountId, long messages, long inThreads) {}

    /** Who wrote in the threads under these messages: how often, and what last. ponytail: counts every reply each time; kept with the first message once threads get long. */
    @Query("SELECT m.thread AS thread, m.fromId AS fromId, COUNT(m) AS messages, MAX(m.number) AS lastNumber, MAX(m.sentAt) AS lastAt FROM ChatMessageEntity m " +
            "WHERE m.thread IN :threads AND m.deleted = false GROUP BY m.thread, m.fromId")
    List<Replies> replies(Collection<String> threads);

    record Replies(String thread, String fromId, long messages, long lastNumber, long lastAt) {}

    /** What a person sees in a conversation, the newest first, read as it's asked for. */
    @Query("SELECT m.id AS id, m.number AS number, m.sentAt AS sentAt, m.text AS text FROM ChatMessageEntity m WHERE m.conversationId = :conversationId " +
            "AND (m.withheld = false OR m.fromId = :viewerId) AND m.event IS NULL AND m.deleted = false ORDER BY m.number DESC")
    Stream<Words> words(String conversationId, String viewerId, Limit limit);

    record Words(String id, long number, long sentAt, String text) {}

    /** The conversations someone wrote in. */
    @Query("SELECT DISTINCT m.conversationId FROM ChatMessageEntity m WHERE m.fromId = :fromId AND m.event IS NULL AND m.deleted = false")
    List<String> writtenIn(String fromId);

    /** The first messages of the threads someone wrote in change with a conversation's change, as what their threads hold does. */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE ChatMessageEntity m SET m.change = :change WHERE m.conversationId = :conversationId " +
            "AND m.id IN (SELECT r.thread FROM ChatMessageEntity r WHERE r.conversationId = :conversationId AND r.fromId = :fromId AND r.deleted = false)")
    int threadsChanged(String conversationId, String fromId, long change);

    /** Takes back all someone wrote in a conversation, as one change of it. */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE ChatMessageEntity m SET m.text = '', m.posted = NULL, m.deleted = true, m.pinnedBy = NULL, m.pinnedAt = NULL, m.change = :change " +
            "WHERE m.conversationId = :conversationId AND m.fromId = :fromId AND m.event IS NULL AND m.deleted = false")
    int takeBack(String conversationId, String fromId, long change);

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
