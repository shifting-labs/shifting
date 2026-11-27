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

import io.github.shiftinglabs.shifting.core.domain.CardThread;
import io.github.shiftinglabs.shifting.core.store.CardThreadStore;
import io.github.shiftinglabs.shifting.persistence.sqlite.entity.CardThreadEntity;
import io.github.shiftinglabs.shifting.persistence.sqlite.repository.CardThreadJpaRepository;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Optional;

import static java.util.Objects.requireNonNull;

@Repository
public class SqliteCardThreadStore
        implements CardThreadStore
{
    private final CardThreadJpaRepository threads;

    public SqliteCardThreadStore(CardThreadJpaRepository threads)
    {
        this.threads = requireNonNull(threads, "threads is null");
    }

    @Override
    public Optional<CardThread> find(String card)
    {
        return threads.findById(card).map(CardThreadEntity::toDomain);
    }

    @Override
    @Transactional
    public void save(CardThread thread)
    {
        threads.save(CardThreadEntity.of(thread));
    }

    @Override
    @Transactional
    public void deleteBefore(Instant before)
    {
        threads.deleteByCreatedAtBefore(before);
    }
}
