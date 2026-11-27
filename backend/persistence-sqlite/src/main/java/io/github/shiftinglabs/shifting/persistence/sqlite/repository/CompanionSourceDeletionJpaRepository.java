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

import io.github.shiftinglabs.shifting.persistence.sqlite.entity.CompanionSourceDeletionEntity;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.util.List;

public interface CompanionSourceDeletionJpaRepository
        extends JpaRepository<CompanionSourceDeletionEntity, String>
{
    @Query("FROM CompanionSourceDeletionEntity WHERE accountScope IS NULL OR accountScope <> :scope OR confirmedAt = 0 ORDER BY revision")
    List<CompanionSourceDeletionEntity> awaitingPublication(String scope, Pageable page);

    @Query("SELECT COUNT(*) > 0 FROM CompanionSourceDeletionEntity WHERE accountScope IS NULL OR accountScope <> :scope OR confirmedAt = 0")
    boolean hasUnpublished(String scope);

    List<CompanionSourceDeletionEntity> findTop32ByOrderByRevisionDesc();

    @Modifying
    @Query("UPDATE CompanionSourceDeletionEntity SET confirmedAt = :now WHERE id = :id AND revision = :revision AND accountScope = :scope"
            + " AND issuedAt = :issuedAt AND expiresAt = :expiresAt AND expiresAt > :now AND confirmedAt = 0")
    int acknowledge(String id, long revision, String scope, long issuedAt, long expiresAt, long now);

    @Modifying
    @Query("DELETE FROM CompanionSourceDeletionEntity WHERE expiresAt <= :now AND (confirmedAt = 0 AND deletedAt <= :before OR confirmedAt > 0 AND confirmedAt <= :before)")
    int prune(long before, long now);

    boolean existsByKindAndSourceIdAndDeletedAtGreaterThanEqual(String kind, String sourceId, long createdAt);
}
