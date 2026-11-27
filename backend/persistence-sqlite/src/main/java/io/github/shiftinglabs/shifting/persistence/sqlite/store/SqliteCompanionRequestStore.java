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
import io.github.shiftinglabs.shifting.core.domain.CompanionRequest;
import io.github.shiftinglabs.shifting.core.store.CompanionRequestStore;
import io.github.shiftinglabs.shifting.persistence.sqlite.entity.CompanionRequestEntity;
import io.github.shiftinglabs.shifting.persistence.sqlite.repository.CompanionRequestJpaRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static java.util.Objects.requireNonNull;

@Repository
public class SqliteCompanionRequestStore
        implements CompanionRequestStore
{
    private final CompanionRequestJpaRepository requests;

    public SqliteCompanionRequestStore(CompanionRequestJpaRepository requests)
    {
        this.requests = requireNonNull(requests, "requests is null");
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<CompanionRequest> find(String id)
    {
        return requests.findById(id).map(CompanionRequestEntity::toDomain);
    }

    @Override
    @Transactional
    public void insert(CompanionRequest request)
    {
        requests.saveAndFlush(new CompanionRequestEntity(request));
    }

    @Override
    @Transactional
    public boolean replace(CompanionRequest request, long expectedRevision)
    {
        return requests.replace(request.id(), expectedRevision, request.revision(), request.state().name(), request.updatedAt(), request.protectedOutcome(),
                request.cloudRevision(), request.cloudLeaseExpiresAt(), request.cloudPublishedAt(), request) == 1;
    }

    @Override
    @Transactional(readOnly = true)
    public List<CompanionRequest> pending(int limit)
    {
        return requests.findByStateInOrderByUpdatedAtAsc(ImmutableList.of("ACCEPTED", "EXECUTING"), PageRequest.of(0, limit)).stream()
                .map(CompanionRequestEntity::toDomain).collect(toImmutableList());
    }

    @Override
    @Transactional(readOnly = true)
    public List<CompanionRequest> awaitingPublication(List<String> grantIds, long protectedLeaseExpiresAt, int limit)
    {
        return grantIds.isEmpty() ? ImmutableList.of() : requests.awaitingPublication(grantIds, protectedLeaseExpiresAt, PageRequest.of(0, limit)).stream()
                .map(CompanionRequestEntity::toDomain).collect(toImmutableList());
    }

    @Override
    @Transactional(readOnly = true)
    public List<CompanionRequest> unresolvedAfter(String id, int limit)
    {
        return requests.unresolvedAfter(id, PageRequest.of(0, limit)).stream().map(CompanionRequestEntity::toDomain).collect(toImmutableList());
    }

    @Override
    @Transactional(readOnly = true)
    public long countActive()
    {
        return requests.countByStateIn(ImmutableList.of("ACCEPTED", "EXECUTING"));
    }

    @Override
    @Transactional
    public void deleteSettledBefore(long updatedBefore, long now)
    {
        requests.deleteByProtectedOutcomeFalseAndUpdatedAtLessThanAndRequestExpiresAtLessThan(updatedBefore, now);
    }

    @Override
    @Transactional
    public void deleteChangedBefore(long updatedBefore)
    {
        requests.deleteByUpdatedAtLessThan(updatedBefore);
    }
}
