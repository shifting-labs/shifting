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

import io.github.shiftinglabs.shifting.core.domain.Activity;
import io.github.shiftinglabs.shifting.core.store.ActivityStore;
import io.github.shiftinglabs.shifting.persistence.sqlite.entity.ActivityEntity;
import io.github.shiftinglabs.shifting.persistence.sqlite.repository.ActivityJpaRepository;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Collection;
import java.util.List;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static java.util.Objects.requireNonNull;

@Repository
public class SqliteActivityStore
        implements ActivityStore
{
    private final ActivityJpaRepository activities;

    public SqliteActivityStore(ActivityJpaRepository activities)
    {
        this.activities = requireNonNull(activities, "activities is null");
    }

    @Override
    @Transactional
    public void saveAll(List<Activity> saved)
    {
        activities.saveAll(saved.stream().map(ActivityEntity::of).collect(toImmutableList()));
    }

    @Override
    public List<Activity> since(Instant from)
    {
        return activities.findByOccurredAtGreaterThanEqualOrderByOccurredAtAsc(from).stream().map(ActivityEntity::toDomain).collect(toImmutableList());
    }

    @Override
    @Transactional
    public void deleteBefore(Instant cutoff)
    {
        activities.deleteBefore(cutoff);
    }

    @Override
    @Transactional
    public void delete(Collection<String> keys)
    {
        if (!keys.isEmpty()) {
            activities.deleteIds(keys);
        }
    }
}
