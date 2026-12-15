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

import io.github.shiftinglabs.shifting.core.domain.PullRequestTask;
import io.github.shiftinglabs.shifting.core.store.PullRequestTaskStore;
import io.github.shiftinglabs.shifting.persistence.sqlite.entity.PullRequestTaskEntity;
import io.github.shiftinglabs.shifting.persistence.sqlite.repository.PullRequestTaskJpaRepository;
import io.github.shiftinglabs.shifting.persistence.sqlite.repository.PullRequestTaskJpaRepository.AssignedNumber;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.collect.ImmutableMap.toImmutableMap;
import static java.util.Objects.requireNonNull;

@Repository
public class SqlitePullRequestTaskStore
        implements PullRequestTaskStore
{
    private final PullRequestTaskJpaRepository repository;

    public SqlitePullRequestTaskStore(PullRequestTaskJpaRepository repository)
    {
        this.repository = requireNonNull(repository, "repository is null");
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<PullRequestTask> find(String workspaceId, String repo, int number)
    {
        return repository.findLatest(workspaceId, repo.toLowerCase(Locale.ROOT), number, PageRequest.of(0, 1)).stream().findFirst().map(PullRequestTaskEntity::toDomain);
    }

    @Override
    @Transactional(readOnly = true)
    public Set<String> taskIds(String workspaceId, String repo, int number)
    {
        return repository.taskIds(workspaceId, repo.toLowerCase(Locale.ROOT), number);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<PullRequestTask> findByTaskId(String taskId)
    {
        return repository.findById(taskId).map(PullRequestTaskEntity::toDomain);
    }

    @Override
    public Map<String, Integer> findAssignedNumbers(String workspaceId, Set<String> taskIds)
    {
        return repository.findAssignedNumbers(workspaceId, taskIds).stream().collect(toImmutableMap(AssignedNumber::getTaskId, AssignedNumber::getNumber));
    }

    @Override
    @Transactional
    public void insert(PullRequestTask assignment)
    {
        repository.saveAndFlush(PullRequestTaskEntity.fromDomain(assignment));
    }

    @Override
    @Transactional
    public boolean reassign(PullRequestTask replacement, Optional<PullRequestTask> expected)
    {
        requireNonNull(replacement, "replacement is null");
        requireNonNull(expected, "expected is null");
        expected.ifPresent(previous -> checkArgument(previous.taskId().equals(replacement.taskId()) && previous.workspaceId().equals(replacement.workspaceId()),
                "replacement must stay in the same task and workspace"));
        Optional<PullRequestTaskEntity> current = repository.findById(replacement.taskId());
        if (!current.map(PullRequestTaskEntity::toDomain).equals(expected)) {
            return false;
        }
        PullRequestTaskEntity entity = current.orElseGet(() -> PullRequestTaskEntity.fromDomain(replacement));
        entity.update(replacement);
        repository.saveAndFlush(entity);
        return true;
    }
}
