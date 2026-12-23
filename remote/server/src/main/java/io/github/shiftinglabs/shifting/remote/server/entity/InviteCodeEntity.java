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
package io.github.shiftinglabs.shifting.remote.server.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import org.hibernate.annotations.ColumnDefault;

import java.util.Optional;
import java.util.OptionalLong;

import static com.google.common.base.Preconditions.checkState;
import static java.util.Objects.requireNonNull;

/**
 * An invite code: it makes one new account, once, for whoever has it and signs in. It's kept as it is, so an admin can send its link
 * again, and once used it says whose account it made. Whoever made it and whoever used it become friends in chat, once.
 */
@Entity
@Table(name = "invite_code", indexes = {
        @Index(name = "ix_invite_code_made_by", columnList = "made_by"),
        @Index(name = "ix_invite_code_used_by", columnList = "used_by")})
@Getter
public class InviteCodeEntity
{
    @Id
    private String code;

    @Column(name = "made_at", nullable = false)
    private long madeAt;

    /** The account of the admin who made it, as long as there's one; none for a code of the server's command line. */
    @Getter(AccessLevel.NONE)
    @Column(name = "made_by")
    private String madeBy;

    /** When an admin last copied it, to give it to someone. */
    @Getter(AccessLevel.NONE)
    @Column(name = "copied_at")
    private Long copiedAt;

    /** The email of the account it made. */
    @Getter(AccessLevel.NONE)
    @Column(name = "used_by")
    private String usedBy;

    @Getter(AccessLevel.NONE)
    @Column(name = "used_at")
    private Long usedAt;

    /** Whoever made it and whoever used it met in chat, so they're friends unless one of them ended that since. */
    @Column(nullable = false)
    @ColumnDefault("false")
    private boolean met;

    protected InviteCodeEntity() {}

    public InviteCodeEntity(String code, Optional<String> madeBy, long madeAt)
    {
        this.code = requireNonNull(code, "code is null");
        this.madeBy = madeBy.orElse(null);
        this.madeAt = madeAt;
    }

    public Optional<String> getMadeBy()
    {
        return Optional.ofNullable(madeBy);
    }

    public OptionalLong getCopiedAt()
    {
        return copiedAt == null ? OptionalLong.empty() : OptionalLong.of(copiedAt);
    }

    public Optional<String> getUsedBy()
    {
        return Optional.ofNullable(usedBy);
    }

    public OptionalLong getUsedAt()
    {
        return usedAt == null ? OptionalLong.empty() : OptionalLong.of(usedAt);
    }

    public void copied(long now)
    {
        copiedAt = now;
    }

    public void use(String email, long now)
    {
        checkState(usedAt == null, "An invite code is used once");
        usedBy = requireNonNull(email, "email is null");
        usedAt = now;
    }

    public void meet()
    {
        met = true;
    }
}
