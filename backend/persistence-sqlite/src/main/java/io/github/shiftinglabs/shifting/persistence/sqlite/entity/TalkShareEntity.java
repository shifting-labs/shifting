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

import io.github.shiftinglabs.shifting.core.discussion.TalkShare;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.Getter;

import java.time.Instant;

import static io.github.shiftinglabs.shifting.persistence.sqlite.entity.JsonGuard.AGENT;

/** One saved copy. The whole record lives in the JSON payload; the real columns exist only to find, order and delete rows. */
@Entity
@Table(name = "talk_share", indexes = {
        @Index(name = "idx_talk_share_task", columnList = "task_id"),
        @Index(name = "idx_talk_share_talk", columnList = "talk")})
public class TalkShareEntity
        extends AssignedIdEntity<String>
{
    @Id
    @Getter(onMethod_ = @Override)
    private String id;

    @Column(name = "task_id", nullable = false)
    private String taskId;

    @Column(nullable = false)
    private String talk;

    @Column(name = "created_at", nullable = false)
    @Convert(disableConversion = true)
    private Instant createdAt;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String payload;

    public TalkShareEntity() {}

    public static TalkShareEntity fromDomain(TalkShare share)
    {
        TalkShareEntity entity = new TalkShareEntity();
        entity.id = share.id();
        entity.taskId = share.taskId();
        entity.talk = share.talk();
        entity.createdAt = share.createdAt();
        entity.payload = AGENT.write(share, "talk share");
        return entity;
    }

    public TalkShare toDomain()
    {
        return AGENT.read(payload, TalkShare.class, "talk share");
    }
}
