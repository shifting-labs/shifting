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

import io.github.shiftinglabs.shifting.core.domain.AreaNaming;
import io.github.shiftinglabs.shifting.core.store.AreaNamingStore;
import io.github.shiftinglabs.shifting.persistence.sqlite.entity.AreaNamingEntity;
import io.github.shiftinglabs.shifting.persistence.sqlite.repository.AreaNamingJpaRepository;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.Optional;

import static java.util.Objects.requireNonNull;

@Repository
public class SqliteAreaNamingStore
        implements AreaNamingStore
{
    private final AreaNamingJpaRepository namings;

    public SqliteAreaNamingStore(AreaNamingJpaRepository namings)
    {
        this.namings = requireNonNull(namings, "namings is null");
    }

    @Override
    @Transactional
    public void save(AreaNaming naming)
    {
        namings.save(AreaNamingEntity.of(naming));
    }

    @Override
    public Optional<AreaNaming> latest()
    {
        return namings.findTopByOrderByDayDesc().map(AreaNamingEntity::toDomain);
    }

    @Override
    @Transactional
    public void deleteBefore(LocalDate cutoff)
    {
        namings.deleteBefore(cutoff.toString());
    }
}
