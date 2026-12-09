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

import io.github.shiftinglabs.shifting.core.domain.Reminder;
import io.github.shiftinglabs.shifting.core.store.ReminderStore;
import io.github.shiftinglabs.shifting.persistence.sqlite.entity.ReminderEntity;
import io.github.shiftinglabs.shifting.persistence.sqlite.repository.ReminderJpaRepository;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static java.util.Objects.requireNonNull;

@Repository
public class SqliteReminderStore
        implements ReminderStore
{
    private final ReminderJpaRepository reminders;

    public SqliteReminderStore(ReminderJpaRepository reminders)
    {
        this.reminders = requireNonNull(reminders, "reminders is null");
    }

    @Override
    @Transactional
    public void save(Reminder reminder)
    {
        reminders.save(ReminderEntity.of(reminder));
    }

    @Override
    public Optional<Reminder> find(String id)
    {
        return reminders.findById(id).map(ReminderEntity::toDomain);
    }

    @Override
    public List<Reminder> all()
    {
        return reminders.findAll().stream().map(ReminderEntity::toDomain).collect(toImmutableList());
    }

    @Override
    public List<Reminder> open()
    {
        return reminders.open().stream().map(ReminderEntity::toDomain).collect(toImmutableList());
    }

    @Override
    @Transactional
    public void delete(String id)
    {
        reminders.deleteById(id);
    }
}
