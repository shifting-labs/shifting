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
package io.github.shiftinglabs.shifting.persistence.sqlite.entity;

import io.github.shiftinglabs.shifting.core.domain.CardThread;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;

import java.time.Instant;

@Entity
@Table(name = "card_thread", indexes = @Index(name = "idx_card_thread_created_at", columnList = "created_at"))
public class CardThreadEntity
{
    @Id
    @Column(length = 512)
    private String card;

    @Column(name = "conversation_id", nullable = false)
    private String conversationId;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    public CardThreadEntity() {}

    public static CardThreadEntity of(CardThread thread)
    {
        CardThreadEntity entity = new CardThreadEntity();
        entity.card = thread.card();
        entity.conversationId = thread.conversationId();
        entity.createdAt = thread.at();
        return entity;
    }

    public CardThread toDomain()
    {
        return new CardThread(card, conversationId, createdAt);
    }
}
