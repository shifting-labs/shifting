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

import io.github.shiftinglabs.shifting.core.domain.PickRead;
import io.github.shiftinglabs.shifting.core.store.PickReadStore;
import io.github.shiftinglabs.shifting.persistence.sqlite.entity.PickReadEntity;
import io.github.shiftinglabs.shifting.persistence.sqlite.repository.PickReadJpaRepository;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Collection;
import java.util.Map;

import static com.google.common.collect.ImmutableMap.toImmutableMap;
import static java.util.Objects.requireNonNull;

@Repository
public class SqlitePickReadStore
        implements PickReadStore
{
    private final PickReadJpaRepository reads;

    public SqlitePickReadStore(PickReadJpaRepository reads)
    {
        this.reads = requireNonNull(reads, "reads is null");
    }

    @Override
    @Transactional
    public void save(PickRead read)
    {
        reads.save(PickReadEntity.of(read));
    }

    @Override
    public Map<String, PickRead> find(Collection<String> subjects)
    {
        return reads.findAllById(subjects).stream().map(PickReadEntity::toDomain).collect(toImmutableMap(PickRead::subject, read -> read));
    }

    @Override
    public long countAfter(Instant since)
    {
        return reads.countByReadAtAfter(since);
    }

    @Override
    @Transactional
    public void deleteBefore(Instant cutoff)
    {
        reads.deleteBefore(cutoff);
    }
}
