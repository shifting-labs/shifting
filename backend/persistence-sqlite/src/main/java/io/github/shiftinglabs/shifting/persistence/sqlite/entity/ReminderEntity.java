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

import io.github.shiftinglabs.shifting.core.domain.Reminder;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.Optional;

@Entity
@Table(name = "reminder")
public class ReminderEntity
{
    @Id
    private String id;

    @Column(name = "title", nullable = false)
    private String title;

    @Column(name = "note", nullable = false, columnDefinition = "TEXT")
    private String note;

    @Column(name = "link_kind")
    private String linkKind;

    @Column(name = "link_ref", columnDefinition = "TEXT")
    private String linkRef;

    @Column(name = "link_title")
    private String linkTitle;

    @Column(name = "remind_at", nullable = false)
    private String at;

    @Column(name = "alarm_minutes", nullable = false)
    private int alarmMinutes;

    // A plain name rather than an enum column, whose CHECK would refuse a repeat added later in a database made before it.
    @Column(name = "repeat_rule", nullable = false)
    private String repeat;

    @Column(name = "notify_mac", nullable = false)
    private boolean notifyMac;

    @Column(name = "notify_phone", nullable = false)
    private boolean notifyPhone;

    @Column(name = "snoozed_until")
    private String snoozedUntil;

    @Column(name = "done_at")
    private String doneAt;

    public ReminderEntity() {}

    public static ReminderEntity of(Reminder reminder)
    {
        ReminderEntity entity = new ReminderEntity();
        entity.id = reminder.id();
        entity.title = reminder.title();
        entity.note = reminder.note();
        entity.linkKind = reminder.link().map(Reminder.Link::kind).orElse(null);
        entity.linkRef = reminder.link().map(Reminder.Link::ref).orElse(null);
        entity.linkTitle = reminder.link().map(Reminder.Link::title).orElse(null);
        entity.at = reminder.at().toString();
        entity.alarmMinutes = reminder.alarmMinutes();
        entity.repeat = reminder.repeat().name();
        entity.notifyMac = reminder.notifyMac();
        entity.notifyPhone = reminder.notifyPhone();
        entity.snoozedUntil = reminder.snoozedUntil().map(Instant::toString).orElse(null);
        entity.doneAt = reminder.doneAt().map(Instant::toString).orElse(null);
        return entity;
    }

    public Reminder toDomain()
    {
        return new Reminder(id, title, note, Optional.ofNullable(linkKind).map(kind -> new Reminder.Link(kind, linkRef, linkTitle)), Instant.parse(at), alarmMinutes,
                Reminder.Repeat.valueOf(repeat), notifyMac, notifyPhone, Optional.ofNullable(snoozedUntil).map(Instant::parse), Optional.ofNullable(doneAt).map(Instant::parse));
    }
}
