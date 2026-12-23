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

/** Someone a group's message reaches even with the group muted: it names them, answers them, or is in a thread they're in. */
@Entity
@Table(name = "chat_reach", indexes = {
        @Index(name = "ix_chat_reach_message", columnList = "message_id"),
        @Index(name = "ix_chat_reach_account", columnList = "account_id")})
@Getter
public class ChatReachEntity
{
    @Id
    private String id;

    @Column(name = "message_id", nullable = false)
    private String messageId;

    @Column(name = "account_id", nullable = false)
    private String accountId;

    protected ChatReachEntity() {}

    public ChatReachEntity(String messageId, String accountId)
    {
        this.id = id(messageId, accountId);
        this.messageId = requireNonNull(messageId, "messageId is null");
        this.accountId = requireNonNull(accountId, "accountId is null");
    }

    public static String id(String messageId, String accountId)
    {
        return messageId + ":" + accountId;
    }
}
