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

import io.github.shiftinglabs.shifting.core.domain.DecisionEvent;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Getter;

import java.time.Instant;
import java.util.Optional;

@Entity
@Table(name = "decision_event", uniqueConstraints = @UniqueConstraint(columnNames = {"event_id", "work_key"}),
        indexes = {
                @Index(name = "idx_decision_event_history", columnList = "work_key, occurred_at, id"),
                @Index(name = "idx_decision_event_task", columnList = "task_id, workspace_id, work_key")})
@Getter
public class DecisionEventEntity
{
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "work_key", nullable = false, length = 1024)
    private String work;

    @Column(name = "workspace_id")
    private String workspaceId;

    @Column(name = "task_id")
    private String taskId;

    @Column(name = "review_id")
    private String reviewId;

    @Column(name = "event_id", nullable = false, length = 1500)
    private String eventId;

    @Column(nullable = false, length = 1000)
    private String title;

    @Column(nullable = false, length = 400)
    private String label;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String text;

    @Column(name = "occurred_at", nullable = false)
    private Instant occurredAt;

    public DecisionEventEntity() {}

    public DecisionEventEntity(String work, DecisionEvent event)
    {
        this.work = work;
        eventId = event.id();
        occurredAt = event.at();
        update(event);
    }

    public void update(DecisionEvent event)
    {
        workspaceId = event.workspaceId().orElse(workspaceId);
        taskId = event.taskId().orElse(taskId);
        reviewId = event.reviewId().orElse(reviewId);
        title = event.title();
        label = event.label();
        text = event.text();
    }

    public void moveTo(String work)
    {
        this.work = work;
    }

    public DecisionEvent toDomain()
    {
        return new DecisionEvent(work, Optional.ofNullable(workspaceId), Optional.ofNullable(taskId), Optional.ofNullable(reviewId), eventId, title, label, text, occurredAt);
    }
}
