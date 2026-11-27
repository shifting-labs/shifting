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

import io.github.shiftinglabs.shifting.core.domain.DelegatedPick;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;

@Entity
@Table(name = "delegated_pick", indexes = @Index(name = "idx_delegated_pick_picked_at", columnList = "picked_at"))
public class DelegatedPickEntity
{
    @Id
    @Column(name = "approval_id")
    private String approvalId;

    @Column(name = "picked_at", nullable = false)
    private Instant pickedAt;

    // Kinds and picks live in the JSON rather than enum columns, so a new kind never meets an old CHECK constraint.
    @Column(name = "pick", nullable = false, columnDefinition = "TEXT")
    @JdbcTypeCode(SqlTypes.JSON)
    private DelegatedPick pick;

    public DelegatedPickEntity() {}

    public static DelegatedPickEntity of(DelegatedPick pick)
    {
        DelegatedPickEntity entity = new DelegatedPickEntity();
        entity.approvalId = pick.approvalId();
        entity.pickedAt = pick.at();
        entity.pick = pick;
        return entity;
    }

    public DelegatedPick toDomain()
    {
        return pick;
    }
}
