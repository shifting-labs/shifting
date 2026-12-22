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

import static java.util.Objects.requireNonNull;

/**
 * One person in a conversation: the last message they read, whether they muted or pinned it, whether they accepted it, and whether
 * it's on their list. Its starter accepts it by starting it; the other by accepting the request or writing back. The other's list shows
 * it once a message reaches them. Everyone in a group is in each of its topics, and mutes or pins the group instead.
 */
@Entity
@Table(name = "chat_member", indexes = {
        @Index(name = "ix_chat_member_account", columnList = "account_id"),
        @Index(name = "ix_chat_member_conversation", columnList = "conversation_id")})
@Getter
public class ChatMemberEntity
{
    @Id
    private String id;

    @Column(name = "conversation_id", nullable = false)
    private String conversationId;

    @Column(name = "account_id", nullable = false)
    private String accountId;

    @Column(name = "read_up_to", nullable = false)
    private long read;

    @Column(nullable = false)
    private boolean muted;

    @Column(nullable = false)
    private boolean pinned;

    @Column(nullable = false)
    private boolean accepted;

    @Column(nullable = false)
    private boolean listed;

    protected ChatMemberEntity() {}

    public ChatMemberEntity(String conversationId, String accountId, boolean accepted, boolean listed)
    {
        this.id = id(conversationId, accountId);
        this.conversationId = requireNonNull(conversationId, "conversationId is null");
        this.accountId = requireNonNull(accountId, "accountId is null");
        this.accepted = accepted;
        this.listed = listed;
    }

    public static String id(String conversationId, String accountId)
    {
        return conversationId + ":" + accountId;
    }

    public void read(long number)
    {
        read = Math.max(read, number);
    }

    public void mute(boolean muted)
    {
        this.muted = muted;
    }

    public void pin(boolean pinned)
    {
        this.pinned = pinned;
    }

    public void accept()
    {
        accepted = true;
    }

    public void list(boolean listed)
    {
        this.listed = listed;
    }
}
