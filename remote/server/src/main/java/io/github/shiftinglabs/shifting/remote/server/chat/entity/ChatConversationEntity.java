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
package io.github.shiftinglabs.shifting.remote.server.chat.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;

import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

import static java.util.Objects.requireNonNull;

/**
 * Two people's direct conversation, found by their pair of accounts, or a topic of a group, found by its name there. Each message
 * takes its next number, and each message, edit, deletion or reaction its next change, so a device asks for what changed since the
 * last change it holds.
 */
@Entity
@Table(name = "chat_conversation", indexes = {
        @Index(name = "ux_chat_conversation_found_by", columnList = "found_by", unique = true),
        @Index(name = "ix_chat_conversation_group", columnList = "group_id"),
        @Index(name = "ix_chat_conversation_started", columnList = "started_by, started_at")})
@Getter
public class ChatConversationEntity
{
    @Id
    private String id;

    @Column(name = "found_by", nullable = false)
    private String foundBy;

    @Getter(AccessLevel.NONE)
    @Column(name = "group_id")
    private String groupId;

    /** A topic's name; empty for a direct conversation. */
    @Column(nullable = false)
    private String name;

    @Column(name = "started_by", nullable = false)
    private String startedBy;

    @Column(name = "started_at", nullable = false)
    private long startedAt;

    /** The last message's number. */
    @Column(nullable = false)
    private long messages;

    /** The last change's number. */
    @Column(nullable = false)
    private long changes;

    protected ChatConversationEntity() {}

    public ChatConversationEntity(UUID id, String startedBy, String otherId, long startedAt)
    {
        this(id, pair(startedBy, otherId), null, "", startedBy, startedAt);
    }

    private ChatConversationEntity(UUID id, String foundBy, String groupId, String name, String startedBy, long startedAt)
    {
        this.id = id.toString();
        this.foundBy = requireNonNull(foundBy, "foundBy is null");
        this.groupId = groupId;
        this.name = requireNonNull(name, "name is null");
        this.startedBy = requireNonNull(startedBy, "startedBy is null");
        this.startedAt = startedAt;
    }

    public static ChatConversationEntity topic(UUID id, String groupId, String name, String startedBy, long startedAt)
    {
        return new ChatConversationEntity(id, topic(groupId, name), requireNonNull(groupId, "groupId is null"), name, startedBy, startedAt);
    }

    /** Two people's key, the same whoever starts. */
    public static String pair(String one, String other)
    {
        return one.compareTo(other) < 0 ? one + ":" + other : other + ":" + one;
    }

    /** A topic's key: its name in its group, letter case aside. */
    public static String topic(String groupId, String name)
    {
        return groupId + ":" + name.toLowerCase(Locale.ROOT);
    }

    public Optional<String> getGroupId()
    {
        return Optional.ofNullable(groupId);
    }

    public void rename(String name)
    {
        this.name = requireNonNull(name, "name is null");
        this.foundBy = topic(groupId, name);
    }

    public long nextNumber()
    {
        return ++messages;
    }

    public long nextChange()
    {
        return ++changes;
    }
}
