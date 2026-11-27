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
package io.github.shiftinglabs.shifting.persistence.sqlite.repository;

import io.github.shiftinglabs.shifting.core.domain.CompanionRequest;
import io.github.shiftinglabs.shifting.persistence.sqlite.entity.CompanionRequestEntity;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.util.List;

public interface CompanionRequestJpaRepository
        extends JpaRepository<CompanionRequestEntity, String>
{
    List<CompanionRequestEntity> findByStateInOrderByUpdatedAtAsc(List<String> states, Pageable page);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE CompanionRequestEntity r SET r.value = :value, r.state = :state, r.updatedAt = :updatedAt, r.revision = :nextRevision, "
            + "r.protectedOutcome = :protectedOutcome, r.cloudRevision = :cloudRevision, r.cloudLeaseExpiresAt = :cloudLeaseExpiresAt, "
            + "r.cloudPublishedAt = :cloudPublishedAt WHERE r.id = :id AND r.revision = :expectedRevision")
    int replace(String id, long expectedRevision, long nextRevision, String state, long updatedAt, boolean protectedOutcome, long cloudRevision,
            long cloudLeaseExpiresAt, long cloudPublishedAt, CompanionRequest value);

    @Query("SELECT r FROM CompanionRequestEntity r WHERE r.grantId IN :grantIds AND (r.revision > r.cloudRevision "
            + "OR (r.protectedOutcome = true AND r.cloudLeaseExpiresAt < :protectedLeaseExpiresAt)) "
            + "ORDER BY r.cloudPublishedAt ASC, r.updatedAt ASC, r.id ASC")
    List<CompanionRequestEntity> awaitingPublication(List<String> grantIds, long protectedLeaseExpiresAt, Pageable page);

    @Query("SELECT r FROM CompanionRequestEntity r WHERE r.protectedOutcome = true AND r.state IN ('UNCERTAIN', 'COMPLETED') "
            + "AND r.id > :afterId ORDER BY r.id ASC")
    List<CompanionRequestEntity> unresolvedAfter(String afterId, Pageable page);

    long countByStateIn(List<String> states);

    void deleteByProtectedOutcomeFalseAndUpdatedAtLessThanAndRequestExpiresAtLessThan(long updatedBefore, long now);

    void deleteByUpdatedAtLessThan(long updatedBefore);
}
