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

import io.github.shiftinglabs.shifting.remote.protocol.GitHubUser;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;

import java.util.Optional;
import java.util.OptionalLong;

import static com.google.common.base.Preconditions.checkState;
import static java.util.Objects.requireNonNull;

/**
 * An admin's invite for one email, and who the admin says that person is on GitHub, by its code's SHA-256 only: good once, until
 * it expires. A used one stays a while, so admins see who used it and when.
 */
@Entity
@Table(name = "invite", indexes = @Index(name = "ix_invite_email", columnList = "email"))
@Getter
public class InviteEntity
{
    @Id
    private String hash;

    @Column(nullable = false)
    private String email;

    @Getter(AccessLevel.NONE)
    @Column(name = "github_id")
    private Long githubId;
    @Getter(AccessLevel.NONE)
    @Column(name = "github_login")
    private String githubLogin;
    @Getter(AccessLevel.NONE)
    @Column(name = "made_by")
    private String madeBy;

    @Column(name = "made_at", nullable = false)
    private long madeAt;

    @Column(name = "expires_at", nullable = false)
    private long expiresAt;

    @Getter(AccessLevel.NONE)
    @Column(name = "used_at")
    private Long usedAt;

    protected InviteEntity() {}

    /** {@code madeBy} is the admin's email, or empty for the server's command line. */
    public InviteEntity(String hash, String email, Optional<GitHubUser> github, Optional<String> madeBy, long madeAt, long expiresAt)
    {
        this.hash = requireNonNull(hash, "hash is null");
        this.email = AccountEntity.normalized(email);
        this.githubId = github.map(GitHubUser::id).orElse(null);
        this.githubLogin = github.map(GitHubUser::login).orElse(null);
        this.madeBy = madeBy.orElse(null);
        this.madeAt = madeAt;
        this.expiresAt = expiresAt;
    }

    public Optional<GitHubUser> getGitHub()
    {
        return githubId == null ? Optional.empty() : Optional.of(new GitHubUser(githubId, githubLogin));
    }

    public Optional<String> getMadeBy()
    {
        return Optional.ofNullable(madeBy);
    }

    public OptionalLong getUsedAt()
    {
        return usedAt == null ? OptionalLong.empty() : OptionalLong.of(usedAt);
    }

    public boolean open(long now)
    {
        return usedAt == null && expiresAt > now;
    }

    public void use(long now)
    {
        checkState(open(now), "Only an open invite is used");
        usedAt = now;
    }
}
