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

import io.github.shiftinglabs.shifting.core.domain.CompanionSourceDeletion;
import io.github.shiftinglabs.shifting.core.domain.CompanionSourceRevision;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.Getter;

import java.util.Optional;
import java.util.UUID;

@Entity
@Table(name = "companion_source_deletion", indexes = {
        @Index(name = "ix_companion_source_revision", columnList = "revision", unique = true),
        @Index(name = "ix_companion_source_target", columnList = "kind,source_id,deleted_at"),
        @Index(name = "ix_companion_source_expiry", columnList = "confirmed_at")})
public class CompanionSourceDeletionEntity
        extends AssignedIdEntity<String>
{
    @Id
    @Getter(onMethod_ = @Override)
    private String id;
    @Column(nullable = false)
    private String epoch;
    @Column(nullable = false)
    private long revision;
    @Column(nullable = false)
    private String kind;
    @Column(name = "source_id", nullable = false)
    private String sourceId;
    @Column(name = "workspace_id")
    private String workspaceId;
    @Column(name = "deleted_at", nullable = false)
    private long deletedAt;
    @Column(name = "account_scope")
    private String accountScope;
    @Column(name = "issued_at", nullable = false)
    private long issuedAt;
    @Column(name = "expires_at", nullable = false)
    private long expiresAt;
    @Column(name = "confirmed_at", nullable = false)
    private long confirmedAt;

    protected CompanionSourceDeletionEntity() {}

    public CompanionSourceDeletionEntity(CompanionSourceDeletion value)
    {
        id = value.id().toString();
        epoch = value.source().epoch().toString();
        revision = value.source().revision();
        kind = value.kind().name();
        sourceId = value.sourceId();
        workspaceId = value.workspaceId().orElse(null);
        deletedAt = value.deletedAt();
    }

    public void prepare(String scope, long now)
    {
        if (!scope.equals(accountScope) || expiresAt <= now) {
            accountScope = scope;
            issuedAt = Math.max(now, deletedAt);
            expiresAt = Math.addExact(issuedAt, CompanionSourceDeletion.RETENTION_MILLIS);
            confirmedAt = 0;
        }
    }

    public CompanionSourceDeletion toDomain()
    {
        return new CompanionSourceDeletion(UUID.fromString(id), new CompanionSourceRevision(UUID.fromString(epoch), revision),
                CompanionSourceDeletion.Kind.valueOf(kind), sourceId, Optional.ofNullable(workspaceId), deletedAt, issuedAt, expiresAt);
    }
}
