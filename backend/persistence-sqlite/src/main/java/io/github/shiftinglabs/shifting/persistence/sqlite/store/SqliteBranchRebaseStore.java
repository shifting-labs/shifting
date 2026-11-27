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

import io.github.shiftinglabs.shifting.agent.spi.AgentPermissionPolicy;
import io.github.shiftinglabs.shifting.core.rebase.BranchRebase;
import io.github.shiftinglabs.shifting.core.rebase.BranchRebase.Status;
import io.github.shiftinglabs.shifting.core.rebase.BranchRebaseId;
import io.github.shiftinglabs.shifting.core.rebase.BranchRebaseNotFoundException;
import io.github.shiftinglabs.shifting.core.rebase.BranchRebaseStore;
import io.github.shiftinglabs.shifting.core.store.StorageException;
import io.github.shiftinglabs.shifting.persistence.sqlite.entity.BranchRebaseEntity;
import io.github.shiftinglabs.shifting.persistence.sqlite.repository.BranchRebaseJpaRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static io.github.shiftinglabs.shifting.persistence.sqlite.store.SqliteStoreExceptions.read;
import static io.github.shiftinglabs.shifting.persistence.sqlite.store.StoreWrites.BRANCH_REBASE;
import static java.util.Objects.requireNonNull;

@Repository
@Transactional(readOnly = true)
public class SqliteBranchRebaseStore
        implements BranchRebaseStore
{
    private final BranchRebaseJpaRepository repository;

    public SqliteBranchRebaseStore(BranchRebaseJpaRepository repository)
    {
        this.repository = requireNonNull(repository, "repository is null");
    }

    @Override
    @Transactional
    public BranchRebase createOrGet(BranchRebase rebase)
    {
        requireNonNull(rebase, "rebase is null");
        checkArgument(rebase.version() == 0, "new rebase version must be zero");
        return StoreWrites.createOrGet(
                repository,
                rebase.id().toString(),
                "Branch rebase",
                () -> repository.findByStartIdempotencyKey(rebase.startIdempotencyKey()),
                () -> BranchRebaseEntity.fromDomain(rebase),
                BRANCH_REBASE)
                .toRebase();
    }

    @Override
    public Optional<BranchRebase> findByIdempotencyKey(String idempotencyKey)
    {
        requireNonNull(idempotencyKey, "idempotencyKey is null");
        return read("Cannot read branch rebase idempotency key",
                () -> repository.findByStartIdempotencyKey(idempotencyKey).map(BranchRebaseEntity::toRebase),
                StorageException::new);
    }

    @Override
    public Optional<BranchRebase> find(BranchRebaseId rebaseId)
    {
        requireNonNull(rebaseId, "rebaseId is null");
        return read("Cannot read branch rebase " + rebaseId, () -> repository.findById(rebaseId.toString()).map(BranchRebaseEntity::toRebase), StorageException::new);
    }

    @Override
    public List<BranchRebase> listRunning(int limit)
    {
        checkArgument(limit >= 1 && limit <= MAX_LIST_LIMIT, "limit must be between 1 and " + MAX_LIST_LIMIT);
        return read("Cannot list running branch rebases",
                () -> repository.findByStatusOrderByUpdatedAtAsc(Status.RUNNING, PageRequest.of(0, limit)).stream()
                        .map(BranchRebaseEntity::toRebase)
                        .collect(toImmutableList()),
                StorageException::new);
    }

    @Override
    public List<BranchRebase> listIndependentlyRunning(int limit)
    {
        checkArgument(limit >= 1 && limit <= MAX_LIST_LIMIT, "limit must be between 1 and " + MAX_LIST_LIMIT);
        return read("Cannot list independently scheduled branch rebases",
                () -> repository.findIndependentlyRunning(Status.RUNNING, AgentPermissionPolicy.CI_AUTOFIX, PageRequest.of(0, limit)).stream()
                        .map(BranchRebaseEntity::toRebase)
                        .collect(toImmutableList()),
                StorageException::new);
    }

    @Override
    @Transactional
    public BranchRebase save(BranchRebase rebase)
    {
        requireNonNull(rebase, "rebase is null");
        return StoreWrites.update(
                repository, rebase.id().toString(), "Branch rebase", rebase.version(), BranchRebaseEntity::getVersion, entity -> entity.updateFrom(rebase),
                () -> new BranchRebaseNotFoundException(rebase.id()), BRANCH_REBASE)
                .toRebase();
    }
}
