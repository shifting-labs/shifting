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

import io.github.shiftinglabs.shifting.core.domain.CompanionRequest;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.Getter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "companion_request", indexes = {
        @Index(name = "ix_companion_request_delivery", columnList = "state,updated_at"),
        @Index(name = "ix_companion_request_grant", columnList = "grant_id,cloud_published_at,updated_at,id"),
        @Index(name = "ix_companion_request_reconcile", columnList = "protected_outcome,state,id")})
public class CompanionRequestEntity
        extends AssignedIdEntity<String>
{
    @Id
    @Getter(onMethod_ = @Override)
    private String id;
    @Column(name = "grant_id", nullable = false)
    private String grantId;
    @Column(nullable = false)
    private String state;
    @Column(name = "updated_at", nullable = false)
    private long updatedAt;
    @Column(name = "request_expires_at", nullable = false)
    private long requestExpiresAt;
    @Column(name = "protected_outcome", nullable = false)
    private boolean protectedOutcome;
    @Column(nullable = false)
    private long revision;
    @Column(name = "cloud_revision", nullable = false)
    private long cloudRevision;
    @Column(name = "cloud_lease_expires_at", nullable = false)
    private long cloudLeaseExpiresAt;
    @Column(name = "cloud_published_at", nullable = false)
    private long cloudPublishedAt;
    @Column(nullable = false, columnDefinition = "TEXT")
    @JdbcTypeCode(SqlTypes.JSON)
    private CompanionRequest value;

    protected CompanionRequestEntity() {}

    public CompanionRequestEntity(CompanionRequest request)
    {
        id = request.id();
        update(request);
    }

    public void update(CompanionRequest request)
    {
        grantId = request.grantId();
        state = request.state().name();
        updatedAt = request.updatedAt();
        requestExpiresAt = request.requestExpiresAt();
        protectedOutcome = request.protectedOutcome();
        revision = request.revision();
        cloudRevision = request.cloudRevision();
        cloudLeaseExpiresAt = request.cloudLeaseExpiresAt();
        cloudPublishedAt = request.cloudPublishedAt();
        value = request;
    }

    public CompanionRequest toDomain()
    {
        return value;
    }
}
