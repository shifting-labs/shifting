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

import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.Message.Event;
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
 * A message as it stands. One withheld goes to its sender's devices alone, now and later: the other had blocked the sender, takes
 * no messages from them, or hasn't accepted the request the sender already sent.
 */
@Entity
@Table(name = "chat_message", indexes = {
        @Index(name = "ux_chat_message_number", columnList = "conversation_id, number", unique = true),
        @Index(name = "ix_chat_message_change", columnList = "conversation_id, change_number"),
        @Index(name = "ix_chat_message_thread", columnList = "thread, number"),
        @Index(name = "ix_chat_message_pinned", columnList = "conversation_id, pinned_at")})
@Getter
public class ChatMessageEntity
{
    @Id
    private String id;

    @Column(name = "conversation_id", nullable = false)
    private String conversationId;

    @Column(nullable = false)
    private long number;

    @Column(name = "change_number", nullable = false)
    private long change;

    @Column(name = "from_id", nullable = false)
    private String fromId;

    @Column(nullable = false, length = ChatFrame.MAX_TEXT)
    private String text;

    @Getter(AccessLevel.NONE)
    @Column(name = "reply_to")
    private String replyTo;

    /** The message whose thread it's in. */
    @Getter(AccessLevel.NONE)
    @Column
    private String thread;

    /** The review comment on GitHub its sender also posted it as. */
    @Getter(AccessLevel.NONE)
    @Column
    private String posted;

    @Getter(AccessLevel.NONE)
    @Enumerated(EnumType.STRING)
    @Column
    private Event event;

    @Column(name = "sent_at", nullable = false)
    private long sentAt;

    @Getter(AccessLevel.NONE)
    @Column(name = "edited_at")
    private Long editedAt;

    @Column(nullable = false)
    private boolean deleted;

    @Column(nullable = false)
    private boolean withheld;

    /** Who pinned it for everyone in its conversation, and when. */
    @Getter(AccessLevel.NONE)
    @Column(name = "pinned_by")
    private String pinnedBy;

    @Getter(AccessLevel.NONE)
    @Column(name = "pinned_at")
    private Long pinnedAt;

    protected ChatMessageEntity() {}

    public ChatMessageEntity(UUID id, String conversationId, long number, long change, String fromId, String text, Optional<UUID> replyTo, long sentAt, boolean withheld)
    {
        this.id = id.toString();
        this.conversationId = requireNonNull(conversationId, "conversationId is null");
        this.number = number;
        this.change = change;
        this.fromId = requireNonNull(fromId, "fromId is null");
        this.text = requireNonNull(text, "text is null");
        this.replyTo = replyTo.map(UUID::toString).orElse(null);
        this.sentAt = sentAt;
        this.withheld = withheld;
    }

    /** What someone did to a group, in its General topic or the topic it's about, or to the message it's {@code about}. */
    public static ChatMessageEntity event(String conversationId, long number, long change, String fromId, Event event, String text, Optional<UUID> about, long now,
            boolean withheld)
    {
        ChatMessageEntity message = new ChatMessageEntity(UUID.randomUUID(), conversationId, number, change, fromId, text, about, now, withheld);
        message.event = requireNonNull(event, "event is null");
        return message;
    }

    public Optional<Event> getEvent()
    {
        return Optional.ofNullable(event);
    }

    public Optional<String> getThread()
    {
        return Optional.ofNullable(thread);
    }

    public void inThread(String thread)
    {
        this.thread = requireNonNull(thread, "thread is null");
    }

    public Optional<String> getPosted()
    {
        return Optional.ofNullable(posted);
    }

    public void posted(String url)
    {
        this.posted = requireNonNull(url, "url is null");
    }

    public Optional<UUID> getReplyTo()
    {
        return Optional.ofNullable(replyTo).map(UUID::fromString);
    }

    public Optional<Long> getEditedAt()
    {
        return Optional.ofNullable(editedAt);
    }

    /** The conversation's latest change touched it. */
    public void changed(long change)
    {
        this.change = change;
    }

    public void edit(String text, long now)
    {
        this.text = requireNonNull(text, "text is null");
        this.editedAt = now;
    }

    public void delete()
    {
        this.text = "";
        this.posted = null;
        this.deleted = true;
        unpin();
    }

    public record Pin(String byId, long at) {}

    public Optional<Pin> getPin()
    {
        return Optional.ofNullable(pinnedAt).map(at -> new Pin(pinnedBy, at));
    }

    public void pin(String byId, long now)
    {
        this.pinnedBy = requireNonNull(byId, "byId is null");
        this.pinnedAt = now;
    }

    public void unpin()
    {
        this.pinnedBy = null;
        this.pinnedAt = null;
    }
}
