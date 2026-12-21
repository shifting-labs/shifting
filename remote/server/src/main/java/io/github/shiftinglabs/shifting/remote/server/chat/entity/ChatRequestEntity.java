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
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;

import java.util.Optional;
import java.util.UUID;

import static java.util.Objects.requireNonNull;

/**
 * A friend request, from one person to another, with its note: waiting for an answer for a week, then accepted, declined, cancelled
 * by its sender, or dropped on arrival because its recipient blocked the sender or takes requests only from people who share a
 * repository. Its sender sees it waiting all week unless it's accepted, so a decline or a drop never tells them.
 */
@Entity
@Table(name = "chat_request", indexes = {
        @Index(name = "ix_chat_request_from", columnList = "from_id, asked_at"),
        @Index(name = "ix_chat_request_to", columnList = "to_id, state, asked_at")})
@Getter
public class ChatRequestEntity
{
    @Id
    private String id;

    @Column(name = "from_id", nullable = false)
    private String fromId;

    @Column(name = "to_id", nullable = false)
    private String toId;

    @Getter(AccessLevel.NONE)
    private String note;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private State state;

    @Column(name = "asked_at", nullable = false)
    private long askedAt;

    protected ChatRequestEntity() {}

    public ChatRequestEntity(UUID id, String fromId, String toId, Optional<String> note, State state, long askedAt)
    {
        this.id = id.toString();
        this.fromId = requireNonNull(fromId, "fromId is null");
        this.toId = requireNonNull(toId, "toId is null");
        this.note = note.orElse(null);
        this.state = requireNonNull(state, "state is null");
        this.askedAt = askedAt;
    }

    public Optional<String> getNote()
    {
        return Optional.ofNullable(note);
    }

    public void state(State state)
    {
        this.state = requireNonNull(state, "state is null");
    }

    public enum State
    {
        WAITING, ACCEPTED, DECLINED, CANCELLED, DROPPED
    }
}
