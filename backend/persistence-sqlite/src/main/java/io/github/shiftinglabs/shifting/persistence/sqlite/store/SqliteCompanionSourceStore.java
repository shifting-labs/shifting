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

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.core.domain.CompanionSourceDeletion;
import io.github.shiftinglabs.shifting.core.domain.CompanionSourceRevision;
import io.github.shiftinglabs.shifting.core.store.CompanionSourceStore;
import io.github.shiftinglabs.shifting.persistence.sqlite.entity.CompanionSourceDeletionEntity;
import io.github.shiftinglabs.shifting.persistence.sqlite.repository.CompanionSourceDeletionJpaRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static java.util.Objects.requireNonNull;

@Repository
public class SqliteCompanionSourceStore
        implements CompanionSourceStore
{
    private final SqliteCompanionSources sources;
    private final CompanionSourceDeletionJpaRepository deletions;

    public SqliteCompanionSourceStore(SqliteCompanionSources sources, CompanionSourceDeletionJpaRepository deletions)
    {
        this.sources = requireNonNull(sources, "sources is null");
        this.deletions = requireNonNull(deletions, "deletions is null");
    }

    @Override
    @Transactional
    public CompanionSourceRevision current()
    {
        sources.initialize();
        return sources.current();
    }

    @Override
    @Transactional
    public List<CompanionSourceDeletion> awaitingPublication(String accountScope, long now, int limit)
    {
        checkScope(accountScope);
        checkArgument(now >= 0 && limit > 0 && limit <= 32, "Invalid publication page");
        return deletions.awaitingPublication(accountScope, PageRequest.of(0, limit)).stream().map(value -> {
            value.prepare(accountScope, now);
            return value.toDomain();
        }).collect(toImmutableList());
    }

    @Override
    @Transactional
    public int acknowledge(String accountScope, List<Publication> publications, long now)
    {
        checkScope(accountScope);
        checkArgument(publications.size() <= 32 && now >= 0, "Invalid acknowledgement page");
        int acknowledged = 0;
        for (Publication value : publications) {
            acknowledged += deletions.acknowledge(value.id().toString(), value.revision(), accountScope, value.issuedAt(), value.expiresAt(), now);
        }
        return acknowledged;
    }

    @Override
    @Transactional
    public Optional<Checkpoint> checkpoint(String accountScope)
    {
        checkScope(accountScope);
        sources.initialize();
        if (deletions.hasUnpublished(accountScope)) {
            return Optional.empty();
        }
        List<CompanionSourceDeletion> recent = deletions.findTop32ByOrderByRevisionDesc().stream().map(CompanionSourceDeletionEntity::toDomain).collect(toImmutableList());
        return Optional.of(new Checkpoint(sources.current(), ImmutableList.copyOf(recent.reversed())));
    }

    @Override
    @Transactional
    public void prune(long now)
    {
        checkArgument(now >= 0, "Invalid cleanup time");
        deletions.prune(now - CompanionSourceDeletion.RETENTION_MILLIS, now);
    }

    @Override
    @Transactional(readOnly = true)
    public boolean deletedAfter(CompanionSourceDeletion.Kind kind, String sourceId, long createdAt)
    {
        return deletions.existsByKindAndSourceIdAndDeletedAtGreaterThanEqual(kind.name(), sourceId, createdAt);
    }

    private static void checkScope(String value)
    {
        checkArgument(value != null && value.matches("[0-9a-f]{64}"), "Invalid account scope");
    }
}
