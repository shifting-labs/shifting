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

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.core.domain.SlackHandoff;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.Optional;

@Entity
@Table(name = "slack_handoff")
public class SlackHandoffEntity
{
    @Id
    @Column(length = 512)
    private String card;

    @Column(name = "task_id", nullable = false, length = 64)
    private String taskId;

    @Column(length = 255)
    private String branch;

    // One question a line.
    @Column(nullable = false, columnDefinition = "TEXT")
    private String questions;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String plan;

    @Column(name = "let_them_know", columnDefinition = "TEXT")
    private String letThemKnow;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "ticket_connection", length = 128)
    private String ticketConnection;

    @Column(name = "ticket_cloud", length = 128)
    private String ticketCloud;

    @Column(name = "ticket_issue", length = 64)
    private String ticketIssue;

    @Column(name = "ticket_key", length = 64)
    private String ticketKey;

    @Column(name = "ticket_title", length = 500)
    private String ticketTitle;

    public SlackHandoffEntity() {}

    public static SlackHandoffEntity of(SlackHandoff handoff)
    {
        SlackHandoffEntity entity = new SlackHandoffEntity();
        entity.card = handoff.card();
        entity.taskId = handoff.taskId();
        entity.branch = handoff.branch().orElse(null);
        entity.questions = String.join("\n", handoff.questions());
        entity.plan = handoff.plan();
        entity.letThemKnow = handoff.letThemKnow().orElse(null);
        entity.createdAt = handoff.at();
        handoff.ticket().ifPresent(ticket -> {
            entity.ticketConnection = ticket.connectionId();
            entity.ticketCloud = ticket.cloudId();
            entity.ticketIssue = ticket.issueId();
            entity.ticketKey = ticket.key();
            entity.ticketTitle = ticket.title();
        });
        return entity;
    }

    public SlackHandoff toDomain()
    {
        return new SlackHandoff(card, taskId, Optional.ofNullable(branch), ImmutableList.copyOf(questions.split("\n")), plan, Optional.ofNullable(letThemKnow), createdAt,
                Optional.ofNullable(ticketKey).map(key -> new SlackHandoff.Ticket(ticketConnection, ticketCloud, ticketIssue, key, ticketTitle)));
    }
}
