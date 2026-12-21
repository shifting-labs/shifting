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
import lombok.Getter;

import java.util.UUID;

import static java.util.Objects.requireNonNull;

/**
 * Two people's direct conversation, found by their pair of accounts. Each message takes its next number, and each message, edit,
 * deletion or reaction its next change, so a device asks for what changed since the last change it holds.
 */
@Entity
@Table(name = "chat_conversation", indexes = {
        @Index(name = "ux_chat_conversation_pair", columnList = "pair", unique = true),
        @Index(name = "ix_chat_conversation_started", columnList = "started_by, started_at")})
@Getter
public class ChatConversationEntity
{
    @Id
    private String id;

    @Column(nullable = false)
    private String pair;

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
        this.id = id.toString();
        this.pair = pair(startedBy, otherId);
        this.startedBy = requireNonNull(startedBy, "startedBy is null");
        this.startedAt = startedAt;
    }

    /** Two people's key, the same whoever starts. */
    public static String pair(String one, String other)
    {
        return one.compareTo(other) < 0 ? one + ":" + other : other + ":" + one;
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
