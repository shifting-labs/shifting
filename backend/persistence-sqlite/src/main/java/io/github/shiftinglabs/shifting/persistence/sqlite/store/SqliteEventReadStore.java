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

import io.github.shiftinglabs.shifting.core.domain.EventRead;
import io.github.shiftinglabs.shifting.core.store.EventReadStore;
import io.github.shiftinglabs.shifting.persistence.sqlite.entity.EventReadEntity;
import io.github.shiftinglabs.shifting.persistence.sqlite.repository.EventReadJpaRepository;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableMap.toImmutableMap;
import static java.util.Objects.requireNonNull;

@Repository
public class SqliteEventReadStore
        implements EventReadStore
{
    private final EventReadJpaRepository reads;

    public SqliteEventReadStore(EventReadJpaRepository reads)
    {
        this.reads = requireNonNull(reads, "reads is null");
    }

    @Override
    @Transactional
    public void save(EventRead read)
    {
        reads.save(EventReadEntity.of(read));
    }

    @Override
    public Map<String, EventRead> find(Collection<String> subjects)
    {
        return reads.findAllById(subjects).stream().map(EventReadEntity::toDomain).collect(toImmutableMap(EventRead::subject, read -> read));
    }

    @Override
    public List<EventRead> findAfter(Instant since)
    {
        return reads.findByReadAtAfter(since).stream().map(EventReadEntity::toDomain).collect(toImmutableList());
    }

    @Override
    public long countAfter(Instant since)
    {
        return reads.countByReadAtAfter(since);
    }

    @Override
    @Transactional
    public void delete(Collection<String> subjects)
    {
        reads.deleteAllById(subjects);
    }

    @Override
    @Transactional
    public void deleteBefore(Instant cutoff)
    {
        reads.deleteBefore(cutoff);
    }
}
