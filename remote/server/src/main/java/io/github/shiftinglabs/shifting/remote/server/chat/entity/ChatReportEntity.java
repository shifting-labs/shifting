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
package io.github.shiftinglabs.shifting.remote.server.chat.entity;

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.Judge.Verdict;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.Report.Reason;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.Reports.Where;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ConstraintMode;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.ForeignKey;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import org.hibernate.annotations.BatchSize;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static java.util.Objects.requireNonNull;

/**
 * One message, or one person, that people reported to the server's admins. While it waits for one, it holds a copy of its words and of a few
 * before them, as they were then. An admin's verdict ends it; the same reported again after that is a new one.
 */
@Entity
@Table(name = "chat_report", indexes = {
        @Index(name = "ix_chat_report_about", columnList = "about_id"),
        @Index(name = "ix_chat_report_message", columnList = "message_id")})
@Getter
public class ChatReportEntity
{
    @Id
    private String id;

    @Column(name = "about_id", nullable = false)
    private String aboutId;

    @Getter(AccessLevel.NONE)
    @Column(name = "message_id")
    private String messageId;

    /** The group and topic the message was in, by their names then; none for a direct one. */
    @Getter(AccessLevel.NONE)
    @Column(name = "group_name")
    private String group;

    @Getter(AccessLevel.NONE)
    @Column(name = "topic_name")
    private String topic;

    /** The reported words last. */
    @ElementCollection
    @CollectionTable(name = "chat_report_line", joinColumns = @JoinColumn(name = "report_id"), foreignKey = @ForeignKey(ConstraintMode.NO_CONSTRAINT))
    @OrderColumn(name = "line_number")
    @BatchSize(size = 100)
    private List<Line> lines = new ArrayList<>();

    @ElementCollection
    @CollectionTable(name = "chat_report_by", joinColumns = @JoinColumn(name = "report_id"), foreignKey = @ForeignKey(ConstraintMode.NO_CONSTRAINT),
            indexes = @Index(name = "ix_chat_report_by_account", columnList = "account_id"))
    @OrderColumn(name = "by_number")
    @BatchSize(size = 100)
    private List<By> by = new ArrayList<>();

    @Column(name = "reported_at", nullable = false)
    private long reportedAt;

    @Getter(AccessLevel.NONE)
    @Enumerated(EnumType.STRING)
    @Column
    private Verdict verdict;

    @Column(name = "judged_by")
    private String judgedBy;

    @Column(name = "judged_at")
    private Long judgedAt;

    protected ChatReportEntity() {}

    public ChatReportEntity(String aboutId, Optional<String> messageId, Optional<Where> where, List<Line> lines, long now)
    {
        this.id = UUID.randomUUID().toString();
        this.aboutId = requireNonNull(aboutId, "aboutId is null");
        this.messageId = messageId.orElse(null);
        this.group = where.map(Where::group).orElse(null);
        this.topic = where.map(Where::topic).orElse(null);
        this.lines = new ArrayList<>(ImmutableList.copyOf(lines));
        this.reportedAt = now;
    }

    @Embeddable
    public record Line(@Column(name = "from_id", nullable = false) String fromId, @Column(nullable = false, length = ChatFrame.MAX_TEXT) String text,
            @Column(name = "sent_at", nullable = false) long sentAt) {}

    @Embeddable
    public record By(@Column(name = "account_id", nullable = false) String accountId, @Enumerated(EnumType.STRING) @Column(nullable = false) Reason reason,
            @Column(length = ChatFrame.MAX_NOTE) String note, @Column(name = "reported_at", nullable = false) long at) {}

    public Optional<String> getMessageId()
    {
        return Optional.ofNullable(messageId);
    }

    public Optional<Where> getWhere()
    {
        return Optional.ofNullable(group).map(name -> new Where(name, topic));
    }

    /** What an admin decided; none while it waits. */
    public Optional<Verdict> getVerdict()
    {
        return Optional.ofNullable(verdict);
    }

    /** Someone reports it, if they haven't yet. */
    public void add(By reporter)
    {
        if (by.stream().noneMatch(known -> known.accountId().equals(reporter.accountId()))) {
            by.add(reporter);
        }
    }

    /** What an admin decided, which nobody needs the words for any more. */
    public void judge(Verdict verdict, String adminId, long now)
    {
        this.verdict = requireNonNull(verdict, "verdict is null");
        this.judgedBy = requireNonNull(adminId, "adminId is null");
        this.judgedAt = now;
        lines.clear();
    }

    /** Takes out what someone wrote and that they reported it. */
    public void forget(String accountId)
    {
        lines.removeIf(line -> line.fromId().equals(accountId));
        by.removeIf(reporter -> reporter.accountId().equals(accountId));
    }

    /** Takes out who reported it. */
    public void forgetReporters()
    {
        by.clear();
    }
}
