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
 * Someone a person blocked: what they send is dropped without telling them, and searches don't show them the person. By their GitHub
 * user, so it holds when they come back with a new account.
 */
@Entity
@Table(name = "chat_block", indexes = {
        @Index(name = "ix_chat_block_blocker", columnList = "blocker_id, blocked_at"),
        @Index(name = "ix_chat_block_blocked", columnList = "blocked_id")})
@Getter
public class ChatBlockEntity
{
    @Id
    private String id;

    @Column(name = "blocker_id", nullable = false)
    private String blockerId;

    @Column(name = "blocked_id", nullable = false)
    private long githubId;

    @Column(name = "blocked_at", nullable = false)
    private long blockedAt;

    protected ChatBlockEntity() {}

    public ChatBlockEntity(String blockerId, long githubId, long blockedAt)
    {
        this.id = id(blockerId, githubId);
        this.blockerId = requireNonNull(blockerId, "blockerId is null");
        this.githubId = githubId;
        this.blockedAt = blockedAt;
    }

    public static String id(String blockerId, long githubId)
    {
        return blockerId + ":" + githubId;
    }
}
