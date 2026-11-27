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

import io.github.shiftinglabs.shifting.core.domain.GainRecord;
import io.github.shiftinglabs.shifting.core.store.GainStore;
import io.github.shiftinglabs.shifting.persistence.sqlite.entity.GainEntity;
import io.github.shiftinglabs.shifting.persistence.sqlite.repository.GainJpaRepository;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static java.util.Objects.requireNonNull;

@Repository
public class SqliteGainStore
        implements GainStore
{
    private final GainJpaRepository gains;

    public SqliteGainStore(GainJpaRepository gains)
    {
        this.gains = requireNonNull(gains, "gains is null");
    }

    @Override
    @Transactional
    public void saveAll(List<GainRecord> records)
    {
        gains.saveAll(records.stream().map(GainEntity::of).collect(toImmutableList()));
    }

    @Override
    public List<GainRecord> all()
    {
        return gains.findAllByOrderByOccurredAtAsc().stream().map(GainEntity::toDomain).collect(toImmutableList());
    }
}
