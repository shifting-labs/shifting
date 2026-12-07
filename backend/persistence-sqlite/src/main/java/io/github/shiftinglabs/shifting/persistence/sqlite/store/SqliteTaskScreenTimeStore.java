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

import io.github.shiftinglabs.shifting.core.domain.TaskScreenTime;
import io.github.shiftinglabs.shifting.core.store.TaskScreenTimeStore;
import io.github.shiftinglabs.shifting.persistence.sqlite.entity.TaskScreenTimeEntity;
import io.github.shiftinglabs.shifting.persistence.sqlite.repository.TaskScreenTimeJpaRepository;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.List;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static java.util.Objects.requireNonNull;

@Repository
public class SqliteTaskScreenTimeStore
        implements TaskScreenTimeStore
{
    private final TaskScreenTimeJpaRepository times;

    public SqliteTaskScreenTimeStore(TaskScreenTimeJpaRepository times)
    {
        this.times = requireNonNull(times, "times is null");
    }

    @Override
    @Transactional
    public void add(List<TaskScreenTime> values)
    {
        for (TaskScreenTime value : values) {
            TaskScreenTimeEntity entity = times.findById(TaskScreenTimeEntity.idOf(value)).orElse(null);
            if (entity == null) {
                times.save(TaskScreenTimeEntity.of(value));
            }
            else {
                entity.add(value.seconds());
            }
        }
    }

    @Override
    public List<TaskScreenTime> since(LocalDate since)
    {
        return times.findSince(since.toString()).stream().map(TaskScreenTimeEntity::toDomain).collect(toImmutableList());
    }
}
