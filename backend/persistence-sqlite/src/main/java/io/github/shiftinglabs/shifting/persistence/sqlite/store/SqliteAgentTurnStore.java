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

import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.shifting.agent.core.AgentMetrics;
import io.github.shiftinglabs.shifting.agent.core.AgentTurn;
import io.github.shiftinglabs.shifting.agent.core.AgentTurnNotFoundException;
import io.github.shiftinglabs.shifting.agent.core.EndedTurnUsage;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TurnId;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTurnStore;
import io.github.shiftinglabs.shifting.persistence.sqlite.entity.AgentTurnEntity;
import io.github.shiftinglabs.shifting.persistence.sqlite.repository.AgentTurnJpaRepository;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableMap.toImmutableMap;
import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkText;
import static io.github.shiftinglabs.shifting.persistence.sqlite.store.StoreWrites.AGENT;
import static java.lang.Math.toIntExact;
import static java.util.Objects.requireNonNull;
import static java.util.function.Function.identity;
import static java.util.stream.Collectors.groupingBy;
import static java.util.stream.Collectors.mapping;

@Repository
@Transactional(readOnly = true)
public class SqliteAgentTurnStore
        implements AgentTurnStore
{
    private final AgentTurnJpaRepository repository;

    public SqliteAgentTurnStore(AgentTurnJpaRepository repository)
    {
        this.repository = requireNonNull(repository, "repository is null");
    }

    @Override
    @Transactional
    public void insert(AgentTurn turn)
    {
        requireNonNull(turn, "turn is null");
        StoreWrites.insert(repository, turn.id().toString(), "Turn", () -> AgentTurnEntity.fromDomain(turn), AGENT);
    }

    @Override
    public Optional<AgentTurn> find(TurnId turnId)
    {
        requireNonNull(turnId, "turnId is null");
        return repository.findById(turnId.toString()).map(AgentTurnEntity::toDomain);
    }

    @Override
    public Optional<AgentTurn> findByIdempotencyKey(TaskId taskId, String idempotencyKey)
    {
        requireNonNull(taskId, "taskId is null");
        checkText(idempotencyKey, "idempotencyKey");
        return repository.findByTaskIdAndIdempotencyKey(taskId.toString(), idempotencyKey)
                .map(AgentTurnEntity::toDomain);
    }

    @Override
    public Optional<AgentTurn> findActive(TaskId taskId)
    {
        requireNonNull(taskId, "taskId is null");
        return repository.findByActiveTaskId(taskId.toString()).map(AgentTurnEntity::toDomain);
    }

    @Override
    @Transactional
    public AgentTurn update(AgentTurn turn)
    {
        requireNonNull(turn, "turn is null");
        return StoreWrites.update(
                repository, turn.id().toString(), "Turn", turn.version(), AgentTurnEntity::getVersion, entity -> entity.updateFrom(turn),
                () -> new AgentTurnNotFoundException(turn.id()), AGENT)
                .toDomain();
    }

    @Override
    public List<AgentTurn> list(TaskId taskId)
    {
        requireNonNull(taskId, "taskId is null");
        return repository.findByTaskIdOrderByCreatedAtAsc(taskId.toString()).stream()
                .map(AgentTurnEntity::toDomain)
                .collect(toImmutableList());
    }

    @Override
    public int countRequested(TaskId taskId)
    {
        requireNonNull(taskId, "taskId is null");
        return toIntExact(repository.countRequested(taskId.toString()));
    }

    @Override
    public Map<TaskId, List<AgentMetrics>> metricsForTasks(Set<TaskId> taskIds)
    {
        if (taskIds.isEmpty()) {
            return ImmutableMap.of();
        }
        return ImmutableMap.copyOf(repository.findMetricsForTasks(taskIds.stream().map(TaskId::toString).collect(toImmutableSet())).stream()
                .collect(groupingBy(row -> TaskId.valueOf(row.getTaskId()), mapping(row -> row.getMetrics().toDomain(), toImmutableList()))));
    }

    @Override
    public Map<TaskId, AgentTurn> findLatest(Set<TaskId> taskIds)
    {
        requireNonNull(taskIds, "taskIds is null");
        if (taskIds.isEmpty()) {
            return ImmutableMap.of();
        }
        return repository.findLatest(taskIds.stream().map(TaskId::toString).collect(toImmutableSet())).stream()
                .map(AgentTurnEntity::toDomain).collect(toImmutableMap(AgentTurn::taskId, identity()));
    }

    @Override
    public Map<TaskId, AgentTurn> findLatestDevelopmentResults(Set<TaskId> taskIds)
    {
        requireNonNull(taskIds, "taskIds is null");
        if (taskIds.isEmpty()) {
            return ImmutableMap.of();
        }
        return repository.findLatestDevelopmentResults(taskIds.stream().map(TaskId::toString).collect(toImmutableSet())).stream()
                .map(AgentTurnEntity::toDomain).collect(toImmutableMap(AgentTurn::taskId, identity()));
    }

    @Override
    public List<AgentTurn> listRecoverable()
    {
        return repository.findByActiveTaskIdIsNotNullOrderByCreatedAtAsc().stream()
                .map(AgentTurnEntity::toDomain)
                .collect(toImmutableList());
    }

    @Override
    public List<EndedTurnUsage> endedSince(Instant since)
    {
        requireNonNull(since, "since is null");
        return repository.findEndedSince(since).stream()
                .map(row -> {
                    AgentMetrics metrics = row.getMetrics().toDomain();
                    return new EndedTurnUsage(row.getEndedAt(), Optional.ofNullable(row.getModel()), metrics.inputTokens() + metrics.outputTokens());
                })
                .collect(toImmutableList());
    }

    @Override
    public Map<TaskId, List<AgentMetrics>> metricsEndedSince(Instant since)
    {
        requireNonNull(since, "since is null");
        return ImmutableMap.copyOf(repository.findMetricsEndedSince(since).stream()
                .collect(groupingBy(row -> TaskId.valueOf(row.getTaskId()), mapping(row -> row.getMetrics().toDomain(), toImmutableList()))));
    }
}
