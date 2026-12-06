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

import io.github.shiftinglabs.shifting.core.domain.UsageReading;
import io.github.shiftinglabs.shifting.core.store.UsageReadingStore;
import io.github.shiftinglabs.shifting.persistence.sqlite.entity.UsageReadingEntity;
import io.github.shiftinglabs.shifting.persistence.sqlite.repository.UsageReadingJpaRepository;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static java.util.Objects.requireNonNull;

@Repository
public class SqliteUsageReadingStore
        implements UsageReadingStore
{
    private final UsageReadingJpaRepository readings;

    public SqliteUsageReadingStore(UsageReadingJpaRepository readings)
    {
        this.readings = requireNonNull(readings, "readings is null");
    }

    @Override
    @Transactional
    public void save(List<UsageReading> values, Instant keepSince)
    {
        readings.saveAll(values.stream().map(UsageReadingEntity::of).collect(toImmutableList()));
        readings.deleteReadBefore(keepSince);
    }

    @Override
    public List<UsageReading> forAccount(String accountId, Instant since)
    {
        return readings.findByAccountIdAndReadAtGreaterThanEqualOrderByReadAtAsc(accountId, since).stream()
                .map(UsageReadingEntity::toDomain)
                .collect(toImmutableList());
    }
}
