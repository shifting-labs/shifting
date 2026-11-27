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

import io.github.shiftinglabs.shifting.core.domain.Activity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;

@Entity
@Table(name = "activity", indexes = @Index(name = "idx_activity_occurred_at", columnList = "occurred_at"))
public class ActivityEntity
{
    @Id
    private String id;

    @Column(name = "occurred_at", nullable = false)
    private Instant occurredAt;

    // The verb lives in the JSON rather than an enum column, so a new verb never meets an old CHECK constraint.
    @Column(name = "activity", nullable = false, columnDefinition = "TEXT")
    @JdbcTypeCode(SqlTypes.JSON)
    private Activity activity;

    public ActivityEntity() {}

    public static ActivityEntity of(Activity activity)
    {
        ActivityEntity entity = new ActivityEntity();
        entity.id = activity.key();
        entity.occurredAt = activity.at();
        entity.activity = activity;
        return entity;
    }

    public Activity toDomain()
    {
        return activity;
    }
}
