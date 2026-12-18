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

import io.github.shiftinglabs.shifting.core.domain.HomeTaskStart;
import io.github.shiftinglabs.shifting.core.store.HomeTaskStartStore;
import io.github.shiftinglabs.shifting.persistence.sqlite.entity.HomeTaskStartEntity;
import io.github.shiftinglabs.shifting.persistence.sqlite.repository.HomeTaskStartJpaRepository;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Set;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static java.util.Objects.requireNonNull;

// ponytail: rows are never pruned; one per task the user starts from Home, so they stay few.
@Repository
public class SqliteHomeTaskStartStore
        implements HomeTaskStartStore
{
    private final HomeTaskStartJpaRepository starts;

    public SqliteHomeTaskStartStore(HomeTaskStartJpaRepository starts)
    {
        this.starts = requireNonNull(starts, "starts is null");
    }

    @Override
    @Transactional(readOnly = true)
    public List<HomeTaskStart> findByTaskIds(Set<String> taskIds)
    {
        return starts.findAllById(taskIds).stream().map(HomeTaskStartEntity::toDomain).collect(toImmutableList());
    }

    @Override
    @Transactional
    public void save(HomeTaskStart start)
    {
        if (!starts.existsById(start.taskId())) {
            starts.save(new HomeTaskStartEntity(start));
        }
    }
}
