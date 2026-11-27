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
package io.github.shiftinglabs.shifting.persistence.sqlite.repository;

import io.github.shiftinglabs.shifting.persistence.sqlite.entity.HostingPullRequestSnapshotEntity;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface HostingPullRequestSnapshotJpaRepository
        extends JpaRepository<HostingPullRequestSnapshotEntity, Long>
{
    Optional<HostingPullRequestSnapshotEntity> findByAccountIdAndRequestHostingRepositoryIdAndRequestNumber(long accountId, long repositoryId, int number);

    List<HostingPullRequestSnapshotEntity> findByAccountIdAndRequestIdIn(long accountId, Collection<Long> requestIds);

    Slice<HostingPullRequestSnapshotEntity> findByAccountIdAndRequestHostingRepositoryIdAndCredentialScope(long accountId, long repositoryId, String scope, Pageable pageable);

    void deleteByRequestHostingRepositoryIdAndRequestNumber(long repositoryId, int number);

    @Query("SELECT s.request.id AS requestId, s.account.id AS accountId FROM HostingPullRequestSnapshotEntity s WHERE s.request.id IN :requestIds")
    List<ReadingAccount> findReadingAccounts(@Param("requestIds") Collection<Long> requestIds);

    // Records, not interfaces: Spring Data builds a proxy for each row of an interface projection, and Home's attention list reads thousands.
    record ReadingAccount(long requestId, long accountId) {}
}
