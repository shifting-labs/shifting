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

import io.github.shiftinglabs.shifting.core.domain.UsageReading;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;

import java.time.Instant;

@Entity
@Table(name = "usage_reading", indexes = {
        @Index(name = "idx_usage_reading_account", columnList = "account_id, read_at"),
        @Index(name = "idx_usage_reading_read_at", columnList = "read_at")})
public class UsageReadingEntity
{
    @Id
    private String id;

    @Column(name = "account_id", nullable = false)
    private String accountId;

    @Column(name = "window_id", nullable = false)
    private String windowId;

    @Column(name = "used_percent", nullable = false)
    private double usedPercent;

    @Column(name = "read_at", nullable = false)
    private Instant readAt;

    protected UsageReadingEntity() {}

    public static UsageReadingEntity of(UsageReading reading)
    {
        UsageReadingEntity entity = new UsageReadingEntity();
        // One reading per limit and moment, so saving the same read twice keeps one row.
        entity.id = reading.accountId() + "|" + reading.windowId() + "|" + reading.readAt().toEpochMilli();
        entity.accountId = reading.accountId();
        entity.windowId = reading.windowId();
        entity.usedPercent = reading.usedPercent();
        entity.readAt = reading.readAt();
        return entity;
    }

    public UsageReading toDomain()
    {
        return new UsageReading(accountId, windowId, usedPercent, readAt);
    }
}
