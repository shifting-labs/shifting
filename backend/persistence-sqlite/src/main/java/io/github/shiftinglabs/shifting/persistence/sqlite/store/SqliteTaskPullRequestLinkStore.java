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

import io.github.shiftinglabs.shifting.core.domain.TaskPullRequestLink;
import io.github.shiftinglabs.shifting.core.store.TaskPullRequestLinkStore;
import io.github.shiftinglabs.shifting.persistence.sqlite.entity.TaskPullRequestLinkEntity;
import io.github.shiftinglabs.shifting.persistence.sqlite.repository.TaskPullRequestLinkJpaRepository;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Locale;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static java.util.Objects.requireNonNull;

@Repository
public class SqliteTaskPullRequestLinkStore
        implements TaskPullRequestLinkStore
{
    private final TaskPullRequestLinkJpaRepository repository;

    public SqliteTaskPullRequestLinkStore(TaskPullRequestLinkJpaRepository repository)
    {
        this.repository = requireNonNull(repository, "repository is null");
    }

    @Override
    @Transactional(readOnly = true)
    public List<TaskPullRequestLink> list(String taskId)
    {
        return repository.findByTaskIdOrderByLinkedAtAsc(taskId).stream().map(TaskPullRequestLinkEntity::toDomain).collect(toImmutableList());
    }

    @Override
    @Transactional
    public void add(TaskPullRequestLink link)
    {
        if (!repository.existsById(TaskPullRequestLinkEntity.key(link.taskId(), link.repo(), link.number()))) {
            repository.saveAndFlush(TaskPullRequestLinkEntity.fromDomain(link));
        }
    }

    @Override
    @Transactional
    public void remove(String taskId, String repo, int number)
    {
        repository.deleteById(TaskPullRequestLinkEntity.key(taskId, repo.toLowerCase(Locale.ROOT), number));
    }
}
