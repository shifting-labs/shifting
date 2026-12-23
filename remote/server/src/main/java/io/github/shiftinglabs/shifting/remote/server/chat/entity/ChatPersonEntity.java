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

import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.Notifications;
import io.github.shiftinglabs.shifting.remote.protocol.ChatFrame.Privacy;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import org.hibernate.annotations.ColumnDefault;

import java.util.List;
import java.util.Set;

import static java.util.Objects.requireNonNull;

/** One person's chat settings: their privacy and notifications, and the repositories their app says they work in, one owner/name a line. */
@Entity
@Table(name = "chat_person")
@Getter
public class ChatPersonEntity
{
    @Id
    @Column(name = "account_id")
    private String accountId;

    @Getter(AccessLevel.NONE)
    @Column(nullable = false)
    private String repositories;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Privacy.Who messages;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Privacy.Who requests;

    @Column(nullable = false)
    private boolean findable;

    @Column(nullable = false)
    private boolean receipts;

    @Column(nullable = false)
    @ColumnDefault("true")
    private boolean cover;

    @Column(nullable = false)
    private boolean direct;

    @Column(nullable = false)
    private boolean mentions;

    @Column(name = "every_group_message", nullable = false)
    private boolean groups;

    @Column(name = "show_text", nullable = false)
    private boolean showText;

    protected ChatPersonEntity() {}

    public ChatPersonEntity(String accountId)
    {
        this.accountId = requireNonNull(accountId, "accountId is null");
        this.repositories = "";
        settings(Privacy.DEFAULT, Notifications.DEFAULT);
    }

    public Privacy privacy()
    {
        return new Privacy(messages, requests, findable, receipts, cover);
    }

    public Notifications notifications()
    {
        return new Notifications(direct, mentions, groups, showText);
    }

    public void settings(Privacy privacy, Notifications notifications)
    {
        this.messages = privacy.messages();
        this.requests = privacy.requests();
        this.findable = privacy.findable();
        this.receipts = privacy.receipts();
        this.cover = privacy.cover();
        this.direct = notifications.direct();
        this.mentions = notifications.mentions();
        this.groups = notifications.groups();
        this.showText = notifications.showText();
    }

    public Set<String> repositories()
    {
        return repositories.isEmpty() ? ImmutableSet.of() : ImmutableSet.copyOf(repositories.split("\n"));
    }

    /** False when they're as they were. */
    public boolean repositories(List<String> repositories)
    {
        String before = this.repositories;
        this.repositories = String.join("\n", ImmutableSet.copyOf(repositories));
        return !this.repositories.equals(before);
    }
}
