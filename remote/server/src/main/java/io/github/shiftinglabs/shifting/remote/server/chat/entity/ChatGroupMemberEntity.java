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

/** One person in a group: whether they're an admin, and whether they muted or pinned it. */
@Entity
@Table(name = "chat_group_member", indexes = {
        @Index(name = "ix_chat_group_member_group", columnList = "group_id, joined_at"),
        @Index(name = "ix_chat_group_member_account", columnList = "account_id")})
@Getter
public class ChatGroupMemberEntity
{
    @Id
    private String id;

    @Column(name = "group_id", nullable = false)
    private String groupId;

    @Column(name = "account_id", nullable = false)
    private String accountId;

    @Column(name = "joined_at", nullable = false)
    private long joinedAt;

    @Column(nullable = false)
    private boolean admin;

    @Column(nullable = false)
    private boolean muted;

    @Column(nullable = false)
    private boolean pinned;

    protected ChatGroupMemberEntity() {}

    public ChatGroupMemberEntity(String groupId, String accountId, boolean admin, long joinedAt)
    {
        this.id = id(groupId, accountId);
        this.groupId = requireNonNull(groupId, "groupId is null");
        this.accountId = requireNonNull(accountId, "accountId is null");
        this.admin = admin;
        this.joinedAt = joinedAt;
    }

    public static String id(String groupId, String accountId)
    {
        return groupId + ":" + accountId;
    }

    public void admin(boolean admin)
    {
        this.admin = admin;
    }

    public void mute(boolean muted)
    {
        this.muted = muted;
    }

    public void pin(boolean pinned)
    {
        this.pinned = pinned;
    }
}
