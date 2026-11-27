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

import io.github.shiftinglabs.shifting.agent.core.AgentConflictException;
import io.github.shiftinglabs.shifting.agent.core.AgentEventOutboxEntry;
import io.github.shiftinglabs.shifting.agent.core.AgentEventPayload;
import io.github.shiftinglabs.shifting.agent.core.AgentStorageException;
import io.github.shiftinglabs.shifting.agent.core.EventId;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TurnId;
import io.github.shiftinglabs.shifting.agent.core.store.AgentEventOutboxStore;
import io.github.shiftinglabs.shifting.persistence.sqlite.entity.AgentEventOutboxEntity;
import io.github.shiftinglabs.shifting.persistence.sqlite.repository.AgentEventOutboxJpaRepository;
import org.springframework.dao.DataAccessException;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static io.github.shiftinglabs.shifting.persistence.sqlite.store.SqliteStoreExceptions.mapConstraint;
import static java.util.Objects.requireNonNull;

@Repository
@Transactional(readOnly = true)
public class SqliteAgentEventOutboxStore
        implements AgentEventOutboxStore
{
    private final AgentEventOutboxJpaRepository repository;

    public SqliteAgentEventOutboxStore(AgentEventOutboxJpaRepository repository)
    {
        this.repository = requireNonNull(repository, "repository is null");
    }

    @Override
    @Transactional
    public void insert(AgentEventOutboxEntry entry)
    {
        requireNonNull(entry, "entry is null");
        try {
            repository.saveAndFlush(AgentEventOutboxEntity.fromDomain(entry));
        }
        catch (DataAccessException e) {
            throw mapConstraint("Event already exists in the outbox: " + entry.eventId(), e);
        }
    }

    @Override
    public Optional<AgentEventOutboxEntry> find(EventId eventId)
    {
        requireNonNull(eventId, "eventId is null");
        return repository.findByEventId(eventId.toString()).map(AgentEventOutboxEntity::toDomain);
    }

    @Override
    public Optional<AgentEventOutboxEntry> firstUserMessage(TaskId taskId)
    {
        requireNonNull(taskId, "taskId is null");
        return repository.findFirstByTaskIdAndPayloadKindOrderByIdAsc(taskId.toString(), AgentEventPayload.Kind.USER_MESSAGE.name())
                .map(AgentEventOutboxEntity::toDomain);
    }

    @Override
    public Optional<AgentEventOutboxEntry> firstUserMessage(TaskId taskId, TurnId turnId)
    {
        requireNonNull(taskId, "taskId is null");
        requireNonNull(turnId, "turnId is null");
        return repository.findFirstByTaskIdAndTurnIdAndPayloadKindOrderByIdAsc(taskId.toString(), turnId.toString(), AgentEventPayload.Kind.USER_MESSAGE.name())
                .map(AgentEventOutboxEntity::toDomain);
    }

    @Override
    public List<AgentEventOutboxEntry> listPending(int limit)
    {
        checkArgument(limit > 0, "limit must be positive");
        return repository.findByEventSequenceIsNullOrderByIdAsc(PageRequest.of(0, limit)).stream()
                .map(AgentEventOutboxEntity::toDomain)
                .collect(toImmutableList());
    }

    @Override
    public List<AgentEventOutboxEntry> listPendingExcluding(Set<TaskId> excludedTasks, int limit)
    {
        requireNonNull(excludedTasks, "excludedTasks is null");
        checkArgument(limit > 0, "limit must be positive");
        if (excludedTasks.isEmpty()) {
            return listPending(limit);
        }
        Set<String> ids = excludedTasks.stream().map(TaskId::toString).collect(toImmutableSet());
        return repository.findByEventSequenceIsNullAndTaskIdNotInOrderByIdAsc(ids, PageRequest.of(0, limit)).stream()
                .map(AgentEventOutboxEntity::toDomain)
                .collect(toImmutableList());
    }

    @Override
    public List<AgentEventOutboxEntry> listPending(TaskId taskId, int limit)
    {
        requireNonNull(taskId, "taskId is null");
        checkArgument(limit > 0, "limit must be positive");
        return repository.findByTaskIdAndEventSequenceIsNullOrderByIdAsc(taskId.toString(), PageRequest.of(0, limit)).stream()
                .map(AgentEventOutboxEntity::toDomain)
                .collect(toImmutableList());
    }

    @Override
    public boolean hasPending(TaskId taskId)
    {
        requireNonNull(taskId, "taskId is null");
        return repository.existsByTaskIdAndEventSequenceIsNull(taskId.toString());
    }

    @Override
    @Transactional
    public void markAppended(EventId eventId, long sequence)
    {
        requireNonNull(eventId, "eventId is null");
        checkArgument(sequence > 0, "sequence must be positive");
        AgentEventOutboxEntity entity = repository.findByEventId(eventId.toString())
                .orElseThrow(() -> new AgentStorageException("Event is absent from the outbox: " + eventId));
        Long existing = entity.getEventSequence();
        if (existing != null) {
            if (existing != sequence) {
                throw new AgentConflictException("Event already has a different sequence: " + eventId);
            }
            return;
        }
        entity.markAppended(sequence);
        repository.saveAndFlush(entity);
    }
}
