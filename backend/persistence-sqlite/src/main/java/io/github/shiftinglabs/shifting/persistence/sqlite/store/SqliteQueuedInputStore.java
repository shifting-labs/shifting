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

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.agent.core.QueuedAgentInput;
import io.github.shiftinglabs.shifting.agent.core.QueuedInputId;
import io.github.shiftinglabs.shifting.agent.core.QueuedInputNotFoundException;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.store.QueuedInputStore;
import io.github.shiftinglabs.shifting.persistence.sqlite.entity.AgentQueuedInputEntity;
import io.github.shiftinglabs.shifting.persistence.sqlite.repository.AgentQueuedInputJpaRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkText;
import static io.github.shiftinglabs.shifting.persistence.sqlite.store.StoreWrites.AGENT;
import static java.util.Objects.requireNonNull;

@Repository
@Transactional(readOnly = true)
public class SqliteQueuedInputStore
        implements QueuedInputStore
{
    private final AgentQueuedInputJpaRepository repository;

    public SqliteQueuedInputStore(AgentQueuedInputJpaRepository repository)
    {
        this.repository = requireNonNull(repository, "repository is null");
    }

    @Override
    @Transactional
    public void insert(QueuedAgentInput input)
    {
        requireNonNull(input, "input is null");
        StoreWrites.insert(repository, input.id().toString(), "Queued input", () -> AgentQueuedInputEntity.fromDomain(input), AGENT);
    }

    @Override
    public Optional<QueuedAgentInput> find(QueuedInputId inputId)
    {
        requireNonNull(inputId, "inputId is null");
        return repository.findById(inputId.toString()).map(AgentQueuedInputEntity::toDomain);
    }

    @Override
    public Optional<QueuedAgentInput> findQueuedByIdempotencyKey(TaskId taskId, String idempotencyKey)
    {
        requireNonNull(taskId, "taskId is null");
        checkText(idempotencyKey, "idempotencyKey");
        return repository.findByTaskIdAndIdempotencyKey(taskId.toString(), idempotencyKey)
                .map(AgentQueuedInputEntity::toDomain);
    }

    @Override
    public List<QueuedAgentInput> listQueued(TaskId taskId)
    {
        requireNonNull(taskId, "taskId is null");
        return repository.findByTaskIdOrderByPositionAsc(taskId.toString()).stream()
                .map(AgentQueuedInputEntity::toDomain)
                .collect(toImmutableList());
    }

    @Override
    public List<QueuedAgentInput> pending(TaskId taskId, int limit)
    {
        checkArgument(limit > 0 && limit <= 33, "Queue page limit must be between 1 and 33");
        return repository.findByTaskIdAndStateInOrderByPositionAsc(taskId.toString(),
                        ImmutableList.of(QueuedAgentInput.State.QUEUED, QueuedAgentInput.State.STARTING, QueuedAgentInput.State.PAUSED, QueuedAgentInput.State.UNCERTAIN),
                        PageRequest.of(0, limit)).stream().map(AgentQueuedInputEntity::toDomain).collect(toImmutableList());
    }

    @Override
    @Transactional
    public QueuedAgentInput update(QueuedAgentInput input)
    {
        requireNonNull(input, "input is null");
        return StoreWrites.update(
                repository, input.id().toString(), "Queued input", input.version(), AgentQueuedInputEntity::getVersion, entity -> entity.updateFrom(input),
                () -> new QueuedInputNotFoundException(input.id()), AGENT)
                .toDomain();
    }
}
