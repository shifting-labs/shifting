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

import io.github.shiftinglabs.shifting.core.domain.SlackMessage;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.Optional;

@Entity
@Table(name = "slack_message", indexes = @Index(name = "idx_slack_message_first_seen", columnList = "first_seen"))
public class SlackMessageEntity
{
    @Id
    @Column(length = 64)
    private String id;

    @Column(name = "server_id", nullable = false, length = 64)
    private String serverId;

    @Column(name = "channel_id", nullable = false, length = 32)
    private String channelId;

    @Column(name = "channel_name", nullable = false, columnDefinition = "TEXT")
    private String channelName;

    @Column(nullable = false, length = 32)
    private String ts;

    @Column(name = "thread_ts", length = 32)
    private String threadTs;

    @Column(name = "author_id", nullable = false, length = 32)
    private String authorId;

    @Column(name = "author_name", nullable = false, columnDefinition = "TEXT")
    private String authorName;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String text;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String permalink;

    // Plain text rather than an enum column: Hibernate's CHECK on an enum never takes a later kind.
    @Column(nullable = false, length = 16)
    private String kind;

    @Column(name = "group_handle", length = 96)
    private String groupHandle;

    @Column(name = "first_seen", nullable = false)
    private Instant firstSeen;

    @Column(columnDefinition = "TEXT")
    private String blocks;

    public SlackMessageEntity() {}

    public static SlackMessageEntity of(SlackMessage message)
    {
        SlackMessageEntity entity = new SlackMessageEntity();
        entity.id = message.channelId() + ":" + message.ts();
        entity.serverId = message.serverId();
        entity.channelId = message.channelId();
        entity.channelName = message.channelName();
        entity.ts = message.ts();
        entity.threadTs = message.threadTs().orElse(null);
        entity.authorId = message.authorId();
        entity.authorName = message.authorName();
        entity.text = message.text();
        entity.permalink = message.permalink();
        entity.kind = message.kind().name();
        entity.groupHandle = message.group().orElse(null);
        entity.firstSeen = message.firstSeen();
        entity.blocks = message.blocks().orElse(null);
        return entity;
    }

    public String id()
    {
        return id;
    }

    public SlackMessage toDomain()
    {
        return new SlackMessage(serverId, channelId, channelName, ts, Optional.ofNullable(threadTs), authorId, authorName, text, permalink, SlackMessage.Kind.valueOf(kind),
                Optional.ofNullable(groupHandle), firstSeen, Optional.ofNullable(blocks));
    }

    public void edit(String text, Optional<String> blocks)
    {
        this.text = text;
        this.blocks = blocks.orElse(null);
    }
}
