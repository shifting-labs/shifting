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

import io.github.shiftinglabs.shifting.core.discussion.TalkShare;
import io.github.shiftinglabs.shifting.core.discussion.TalkShareStore;
import io.github.shiftinglabs.shifting.persistence.sqlite.entity.TalkShareEntity;
import io.github.shiftinglabs.shifting.persistence.sqlite.repository.TalkShareJpaRepository;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static io.github.shiftinglabs.shifting.persistence.sqlite.store.StoreWrites.AGENT;
import static java.util.Objects.requireNonNull;

@Repository
@Transactional(readOnly = true)
public class SqliteTalkShareStore
        implements TalkShareStore
{
    private final TalkShareJpaRepository repository;

    public SqliteTalkShareStore(TalkShareJpaRepository repository)
    {
        this.repository = requireNonNull(repository, "repository is null");
    }

    @Override
    @Transactional
    public TalkShare insertOrGet(TalkShare share)
    {
        return StoreWrites.createOrGet(repository, share.id(), "Shared talk", () -> repository.findById(share.id()), () -> TalkShareEntity.fromDomain(share), AGENT).toDomain();
    }

    @Override
    public Optional<TalkShare> find(String id)
    {
        return repository.findById(id).map(TalkShareEntity::toDomain);
    }

    @Override
    public List<TalkShare> listByTask(String taskId)
    {
        return repository.findByTaskIdOrderByCreatedAtAsc(taskId).stream().map(TalkShareEntity::toDomain).collect(toImmutableList());
    }
}
