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

import io.github.shiftinglabs.shifting.core.domain.TurnSnapshot;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "turn_snapshot")
public class TurnSnapshotEntity
        extends AssignedIdEntity<String>
{
    @Id
    @Column(name = "turn_id")
    @Getter(onMethod_ = @Override)
    private String id;

    @Column(name = "task_id", nullable = false)
    private String taskId;

    @Column(nullable = false, columnDefinition = "TEXT")
    @JdbcTypeCode(SqlTypes.JSON)
    private TurnSnapshot value;

    protected TurnSnapshotEntity() {}

    public TurnSnapshotEntity(TurnSnapshot snapshot)
    {
        id = snapshot.turnId();
        taskId = snapshot.taskId();
        update(snapshot);
    }

    public void update(TurnSnapshot snapshot)
    {
        value = snapshot;
    }

    public TurnSnapshot toDomain()
    {
        return value;
    }
}
