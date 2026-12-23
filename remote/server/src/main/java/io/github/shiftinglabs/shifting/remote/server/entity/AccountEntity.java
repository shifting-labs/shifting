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

import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

import static java.util.Objects.requireNonNull;

/**
 * One person on this server, by email: who an admin said they are on GitHub, whether they're an admin, since when they're suspended,
 * and their account's first device, which every entry in the account's list leads back to. Starting the account again, from an
 * invite or the setup line, makes a new first device.
 */
@Entity
@Table(name = "account", indexes = {
        @Index(name = "ux_account_email", columnList = "email", unique = true),
        @Index(name = "ux_account_github", columnList = "github_id", unique = true)})
@Getter
public class AccountEntity
{
    @Id
    private String id;

    @Column(nullable = false)
    private String email;

    @Getter(AccessLevel.NONE)
    @Column(name = "github_id")
    private Long githubId;
    @Getter(AccessLevel.NONE)
    @Column(name = "github_login")
    private String githubLogin;
    @Column(nullable = false)
    private boolean admin;

    @Column(name = "root_id", nullable = false)
    private String rootId;

    @Column(name = "joined_at", nullable = false)
    private long joinedAt;

    @Getter(AccessLevel.NONE)
    @Column(name = "suspended_at")
    private Long suspendedAt;

    protected AccountEntity() {}

    public AccountEntity(UUID id, String email, boolean admin, UUID rootId, long joinedAt)
    {
        this.id = id.toString();
        this.email = normalized(email);
        this.admin = admin;
        this.rootId = rootId.toString();
        this.joinedAt = joinedAt;
    }

    /** Emails match whatever their letter case. */
    public static String normalized(String email)
    {
        return requireNonNull(email, "email is null").toLowerCase(Locale.ROOT);
    }

    public void email(String email)
    {
        this.email = normalized(email);
    }

    public Optional<GitHubUser> getGitHub()
    {
        return githubId == null ? Optional.empty() : Optional.of(new GitHubUser(githubId, githubLogin));
    }

    public void github(GitHubUser github)
    {
        this.githubId = github.id();
        this.githubLogin = github.login();
    }

    public void admin(boolean admin)
    {
        this.admin = admin;
    }

    /** None of its devices are let in, and its email can't sign in. */
    public boolean isSuspended()
    {
        return suspendedAt != null;
    }

    public void suspend(long now)
    {
        this.suspendedAt = now;
    }

    public void unsuspend()
    {
        this.suspendedAt = null;
    }

    /** The account starts again with this device first; the caller removes the devices it had. */
    public void restart(UUID rootId)
    {
        this.rootId = rootId.toString();
    }
}
