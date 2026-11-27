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

import io.github.shiftinglabs.shifting.core.domain.EventRead;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;

@Entity
@Table(name = "event_read", indexes = @Index(name = "idx_event_read_read_at", columnList = "read_at"))
public class EventReadEntity
{
    @Id
    private String subject;

    @Column(name = "read_at", nullable = false)
    private Instant readAt;

    // Action kinds live in the JSON rather than an enum column, so a new kind never meets an old CHECK constraint.
    @Column(name = "event_read", nullable = false, columnDefinition = "TEXT")
    @JdbcTypeCode(SqlTypes.JSON)
    private EventRead read;

    public EventReadEntity() {}

    public static EventReadEntity of(EventRead read)
    {
        EventReadEntity entity = new EventReadEntity();
        entity.subject = read.subject();
        entity.readAt = read.at();
        entity.read = read;
        return entity;
    }

    public EventRead toDomain()
    {
        return read;
    }
}
