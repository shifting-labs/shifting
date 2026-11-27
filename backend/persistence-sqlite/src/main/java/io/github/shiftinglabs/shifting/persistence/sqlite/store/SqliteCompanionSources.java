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
package io.github.shiftinglabs.shifting.persistence.sqlite.store;

import io.github.shiftinglabs.shifting.core.domain.CompanionSourceDeletion;
import io.github.shiftinglabs.shifting.core.domain.CompanionSourceRevision;
import io.github.shiftinglabs.shifting.persistence.sqlite.entity.CompanionSourceDeletionEntity;
import io.github.shiftinglabs.shifting.persistence.sqlite.entity.CompanionSourceStateEntity;
import io.github.shiftinglabs.shifting.persistence.sqlite.repository.CompanionSourceDeletionJpaRepository;
import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static com.google.common.base.Preconditions.checkState;
import static java.util.Objects.requireNonNull;

/** Called inside the source delete transaction; rollback must also remove its marker and sequence. */
@Component
public class SqliteCompanionSources
{
    private final EntityManager entities;
    private final CompanionSourceDeletionJpaRepository deletions;

    public SqliteCompanionSources(EntityManager entities, CompanionSourceDeletionJpaRepository deletions)
    {
        this.entities = requireNonNull(entities, "entities is null");
        this.deletions = requireNonNull(deletions, "deletions is null");
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void record(CompanionSourceDeletion.Kind kind, String sourceId, Optional<String> workspaceId)
    {
        initialize();
        checkState(entities.createNativeQuery("UPDATE companion_source_state SET revision = revision + 1 WHERE id = 'source' AND revision < 9007199254740991")
                .executeUpdate() == 1, "Source deletion sequence is exhausted");
        CompanionSourceRevision source = current();
        long now = Instant.now().toEpochMilli();
        deletions.saveAndFlush(new CompanionSourceDeletionEntity(new CompanionSourceDeletion(UUID.randomUUID(), source, kind, sourceId, workspaceId, now, 0, 0)));
        // Here too, not only while a phone publishes: a Mac without one would otherwise keep every marker, then send them all to
        // the first phone it pairs before that phone can read anything.
        deletions.prune(now - CompanionSourceDeletion.RETENTION_MILLIS, now);
    }

    void initialize()
    {
        entities.createNativeQuery("INSERT OR IGNORE INTO companion_source_state (id, epoch, revision) VALUES ('source', :epoch, 0)")
                .setParameter("epoch", UUID.randomUUID().toString()).executeUpdate();
    }

    CompanionSourceRevision current()
    {
        CompanionSourceStateEntity value = entities.find(CompanionSourceStateEntity.class, "source");
        entities.refresh(value);
        return value.toDomain();
    }
}
