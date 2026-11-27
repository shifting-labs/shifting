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

import io.github.shiftinglabs.shifting.core.domain.GainRecord;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;

@Entity
@Table(name = "gain", indexes = @Index(name = "idx_gain_occurred_at", columnList = "occurred_at"))
public class GainEntity
{
    @Id
    private String id;

    @Column(name = "occurred_at", nullable = false)
    private Instant occurredAt;

    // The kind lives in the JSON rather than an enum column, so a new kind never meets an old CHECK constraint.
    @Column(name = "gain_record", nullable = false, columnDefinition = "TEXT")
    @JdbcTypeCode(SqlTypes.JSON)
    private GainRecord record;

    public GainEntity() {}

    public static GainEntity of(GainRecord record)
    {
        GainEntity entity = new GainEntity();
        entity.id = record.key();
        entity.occurredAt = record.gain().at();
        entity.record = record;
        return entity;
    }

    public GainRecord toDomain()
    {
        return record;
    }
}
