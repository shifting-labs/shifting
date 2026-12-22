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

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;

import java.util.Optional;
import java.util.UUID;

import static java.util.Objects.requireNonNull;

/** A group: its name, its General topic, which also tells what happens to the group, and its one link, kept as the hash of its code. */
@Entity
@Table(name = "chat_group", indexes = @Index(name = "ux_chat_group_link", columnList = "link_hash", unique = true))
@Getter
public class ChatGroupEntity
{
    @Id
    private String id;

    @Column(nullable = false)
    private String name;

    @Column(name = "general_id", nullable = false)
    private String generalId;

    @Getter(AccessLevel.NONE)
    @Column(name = "link_hash")
    private String linkHash;

    @Getter(AccessLevel.NONE)
    @Column(name = "link_by")
    private String linkBy;

    @Column(name = "link_expires_at", nullable = false)
    private long linkExpiresAt;

    /** How many more people the link lets in; null for as many as fit. */
    @Getter(AccessLevel.NONE)
    @Column(name = "link_uses")
    private Integer linkUses;

    protected ChatGroupEntity() {}

    public ChatGroupEntity(UUID id, String name, UUID generalId)
    {
        this.id = id.toString();
        this.name = requireNonNull(name, "name is null");
        this.generalId = generalId.toString();
    }

    public void rename(String name)
    {
        this.name = requireNonNull(name, "name is null");
    }

    /** Who made the link, while it works. */
    public Optional<String> getLinkBy(long now)
    {
        return linkHash == null || linkExpiresAt <= now ? Optional.empty() : Optional.of(linkBy);
    }

    public Optional<Integer> getLinkUses()
    {
        return Optional.ofNullable(linkUses);
    }

    public void link(String hash, String by, long expiresAt, Optional<Integer> uses)
    {
        this.linkHash = requireNonNull(hash, "hash is null");
        this.linkBy = requireNonNull(by, "by is null");
        this.linkExpiresAt = expiresAt;
        this.linkUses = uses.orElse(null);
    }

    /** One more person came in by the link, which stops with the last one it's for. */
    public void useLink()
    {
        if (linkUses != null && --linkUses == 0) {
            unlink();
        }
    }

    public void unlink()
    {
        linkHash = null;
        linkBy = null;
        linkExpiresAt = 0;
        linkUses = null;
    }
}
