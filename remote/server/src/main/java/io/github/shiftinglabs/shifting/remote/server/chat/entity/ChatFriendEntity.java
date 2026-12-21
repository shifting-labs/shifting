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

/** One side of a friendship: a friendship is two of these, one for each person, made when a request is accepted. */
@Entity
@Table(name = "chat_friend", indexes = @Index(name = "ix_chat_friend_account", columnList = "account_id, since"))
@Getter
public class ChatFriendEntity
{
    @Id
    private String id;

    @Column(name = "account_id", nullable = false)
    private String accountId;

    @Column(name = "friend_id", nullable = false)
    private String friendId;

    @Column(nullable = false)
    private long since;

    protected ChatFriendEntity() {}

    public ChatFriendEntity(String accountId, String friendId, long since)
    {
        this.id = id(accountId, friendId);
        this.accountId = requireNonNull(accountId, "accountId is null");
        this.friendId = requireNonNull(friendId, "friendId is null");
        this.since = since;
    }

    public static String id(String accountId, String friendId)
    {
        return accountId + ":" + friendId;
    }
}
