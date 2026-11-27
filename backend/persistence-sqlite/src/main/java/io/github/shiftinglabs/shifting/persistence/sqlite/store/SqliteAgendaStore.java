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

import io.github.shiftinglabs.shifting.core.domain.AgendaDay;
import io.github.shiftinglabs.shifting.core.store.AgendaStore;
import io.github.shiftinglabs.shifting.persistence.sqlite.entity.AgendaDayEntity;
import io.github.shiftinglabs.shifting.persistence.sqlite.repository.AgendaDayJpaRepository;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static java.util.Objects.requireNonNull;

@Repository
public class SqliteAgendaStore
        implements AgendaStore
{
    private final AgendaDayJpaRepository days;

    public SqliteAgendaStore(AgendaDayJpaRepository days)
    {
        this.days = requireNonNull(days, "days is null");
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<AgendaDay> find(LocalDate day)
    {
        return days.findById(day.toString()).map(AgendaDayEntity::toDomain);
    }

    @Override
    @Transactional(readOnly = true)
    public List<AgendaDay> recent(int limit)
    {
        return days.findAllByOrderByIdDesc(Limit.of(limit)).stream().map(AgendaDayEntity::toDomain).collect(toImmutableList());
    }

    @Override
    @Transactional
    public void save(AgendaDay day)
    {
        AgendaDayEntity entity = days.findById(day.day().toString()).orElseGet(() -> new AgendaDayEntity(day));
        entity.update(day);
        days.save(entity);
    }

    @Override
    @Transactional
    public void deleteBefore(LocalDate day)
    {
        days.deleteByIdLessThan(day.toString());
    }
}
