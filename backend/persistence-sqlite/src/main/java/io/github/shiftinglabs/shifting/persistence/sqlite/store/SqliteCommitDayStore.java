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

import io.github.shiftinglabs.shifting.core.domain.CommitDay;
import io.github.shiftinglabs.shifting.core.store.CommitDayStore;
import io.github.shiftinglabs.shifting.persistence.sqlite.entity.CommitDayEntity;
import io.github.shiftinglabs.shifting.persistence.sqlite.repository.CommitDayJpaRepository;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.List;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static java.util.Objects.requireNonNull;

@Repository
public class SqliteCommitDayStore
        implements CommitDayStore
{
    private final CommitDayJpaRepository days;

    public SqliteCommitDayStore(CommitDayJpaRepository days)
    {
        this.days = requireNonNull(days, "days is null");
    }

    @Override
    @Transactional
    public void saveAll(List<CommitDay> saved)
    {
        days.saveAll(saved.stream().map(CommitDayEntity::of).collect(toImmutableList()));
    }

    @Override
    public List<CommitDay> between(LocalDate first, LocalDate last)
    {
        return days.between(first.toString(), last.toString()).stream().map(CommitDayEntity::toDomain).collect(toImmutableList());
    }

    @Override
    @Transactional
    public void deleteBefore(LocalDate day)
    {
        days.deleteBefore(day.toString());
    }
}
