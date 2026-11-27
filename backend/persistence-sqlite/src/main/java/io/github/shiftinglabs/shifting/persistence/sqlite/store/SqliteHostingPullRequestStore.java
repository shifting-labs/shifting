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
import com.google.common.collect.ImmutableSet;
import com.google.common.collect.Lists;
import io.github.shiftinglabs.shifting.core.domain.FetchedPullRequest;
import io.github.shiftinglabs.shifting.core.domain.PrRawDetail;
import io.github.shiftinglabs.shifting.core.hosting.HostingPullRequestSnapshot;
import io.github.shiftinglabs.shifting.core.hosting.PullRequestListPage;
import io.github.shiftinglabs.shifting.core.store.HostingPullRequestStore;
import io.github.shiftinglabs.shifting.persistence.sqlite.entity.HostingAccountEntity;
import io.github.shiftinglabs.shifting.persistence.sqlite.entity.HostingPullRequestSnapshotEntity;
import io.github.shiftinglabs.shifting.persistence.sqlite.entity.HostingRepositoryEntity;
import io.github.shiftinglabs.shifting.persistence.sqlite.entity.PullRequestEntity;
import io.github.shiftinglabs.shifting.persistence.sqlite.repository.HostingAccountJpaRepository;
import io.github.shiftinglabs.shifting.persistence.sqlite.repository.HostingPullRequestSnapshotJpaRepository;
import io.github.shiftinglabs.shifting.persistence.sqlite.repository.HostingPullRequestSnapshotJpaRepository.ReadingAccount;
import io.github.shiftinglabs.shifting.persistence.sqlite.repository.HostingRepositoryJpaRepository;
import io.github.shiftinglabs.shifting.persistence.sqlite.repository.PullRequestJpaRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkOptionalText;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkText;
import static java.util.Objects.requireNonNull;
import static java.util.stream.Collectors.groupingBy;
import static java.util.stream.Collectors.mapping;
import static java.util.stream.Collectors.toSet;

@Repository
@Transactional(readOnly = true)
public class SqliteHostingPullRequestStore
        implements HostingPullRequestStore
{
    private static final int PAGE_BATCH_SIZE = 500;

    private final HostingAccountJpaRepository accounts;
    private final HostingRepositoryJpaRepository repositories;
    private final PullRequestJpaRepository requests;
    private final HostingPullRequestSnapshotJpaRepository snapshots;

    public SqliteHostingPullRequestStore(HostingAccountJpaRepository accounts, HostingRepositoryJpaRepository repositories, PullRequestJpaRepository requests,
            HostingPullRequestSnapshotJpaRepository snapshots)
    {
        this.accounts = requireNonNull(accounts, "accounts is null");
        this.repositories = requireNonNull(repositories, "repositories is null");
        this.requests = requireNonNull(requests, "requests is null");
        this.snapshots = requireNonNull(snapshots, "snapshots is null");
    }

    @Override
    public Optional<HostingPullRequestSnapshot> find(long accountId, long repositoryId, int number)
    {
        checkArgument(number > 0, "number must be positive");
        target(accountId, repositoryId);
        return snapshots.findByAccountIdAndRequestHostingRepositoryIdAndRequestNumber(accountId, repositoryId, number).flatMap(HostingPullRequestSnapshotEntity::toDomain);
    }

    @Override
    @Transactional
    public HostingPullRequestSnapshot save(long accountId, long repositoryId, String credentialScope, FetchedPullRequest pullRequest, PrRawDetail detail,
            Optional<String> etag, Instant validatedAt)
    {
        requireNonNull(pullRequest, "pullRequest is null");
        requireNonNull(detail, "detail is null");
        checkOptionalText(etag, "etag");
        requireNonNull(validatedAt, "validatedAt is null");
        checkText(credentialScope, "credentialScope");
        Target target = target(accountId, repositoryId);
        Optional<PullRequestEntity> stored = requests.findByHostingRepositoryIdAndNumber(repositoryId, pullRequest.number());
        PullRequestEntity request = request(target, pullRequest, stored, validatedAt, validatedAt);
        HostingPullRequestSnapshotEntity snapshot = snapshots.findByAccountIdAndRequestHostingRepositoryIdAndRequestNumber(accountId, repositoryId, pullRequest.number())
                .orElseGet(() -> new HostingPullRequestSnapshotEntity(request, target.account()));
        snapshot.update(new HostingPullRequestSnapshot(request.hostingIdentity(), accountId, credentialScope, pullRequest, detail, etag, validatedAt));
        return snapshots.save(snapshot).toDomain().orElseThrow();
    }

    @Override
    public PullRequestListPage findPage(long accountId, long repositoryId, String credentialScope, int page, int pageSize)
    {
        target(accountId, repositoryId);
        checkText(credentialScope, "credentialScope");
        checkArgument(page > 0, "page must be positive");
        checkArgument(pageSize > 0 && pageSize <= 100, "pageSize must be between 1 and 100");
        var rows = snapshots.findByAccountIdAndRequestHostingRepositoryIdAndCredentialScope(accountId, repositoryId, credentialScope,
                PageRequest.of(page - 1, pageSize, Sort.by(Sort.Direction.DESC, "updatedAt", "id")));
        return new PullRequestListPage(rows.stream().map(HostingPullRequestSnapshotEntity::summary).collect(toImmutableList()), rows.hasNext());
    }

    @Override
    @Transactional
    public void savePage(long accountId, long repositoryId, String credentialScope, List<FetchedPullRequest> pullRequests)
    {
        Target target = target(accountId, repositoryId);
        checkText(credentialScope, "credentialScope");
        // The wall clock at storage time, which is all the stamp records; this store reads no other time.
        Instant storedAt = Instant.now();
        for (List<FetchedPullRequest> batch : Lists.partition(pullRequests, PAGE_BATCH_SIZE)) {
            saveBatch(target, credentialScope, batch, storedAt);
        }
    }

    private void saveBatch(Target target, String credentialScope, List<FetchedPullRequest> batch, Instant storedAt)
    {
        Set<Integer> numbers = batch.stream().map(FetchedPullRequest::number).collect(toImmutableSet());
        List<PullRequestEntity> stored = requests.findByHostingRepositoryIdAndNumberIn(target.repository().getId(), numbers);
        Map<Integer, PullRequestEntity> byNumber = new HashMap<>();
        stored.forEach(row -> byNumber.put(row.getNumber(), row));
        Map<Long, HostingPullRequestSnapshotEntity> byRequestId = new HashMap<>();
        if (!stored.isEmpty()) {
            List<Long> requestIds = stored.stream().map(PullRequestEntity::getId).collect(toImmutableList());
            snapshots.findByAccountIdAndRequestIdIn(target.account().getId(), requestIds)
                    .forEach(row -> byRequestId.put(row.requestId(), row));
        }
        for (FetchedPullRequest pullRequest : batch) {
            PullRequestEntity request = request(target, pullRequest, Optional.ofNullable(byNumber.get(pullRequest.number())), pullRequest.updatedAt(), storedAt);
            byNumber.put(pullRequest.number(), request);
            HostingPullRequestSnapshotEntity snapshot = byRequestId.computeIfAbsent(request.getId(), ignored -> new HostingPullRequestSnapshotEntity(request, target.account()));
            snapshot.updateSummary(credentialScope, pullRequest);
            snapshots.save(snapshot);
        }
    }

    @Override
    @Transactional
    public void evict(long accountId, long repositoryId, int number, String credentialScope)
    {
        checkText(credentialScope, "credentialScope");
        checkArgument(number > 0, "number must be positive");
        target(accountId, repositoryId);
        snapshots.findByAccountIdAndRequestHostingRepositoryIdAndRequestNumber(accountId, repositoryId, number)
                .filter(snapshot -> snapshot.credentialScope().equals(credentialScope)).ifPresent(snapshots::delete);
    }

    @Override
    @Transactional
    public void evictRepository(long repositoryId, int number)
    {
        checkArgument(repositoryId > 0, "repositoryId must be positive");
        checkArgument(number > 0, "number must be positive");
        snapshots.deleteByRequestHostingRepositoryIdAndRequestNumber(repositoryId, number);
    }

    @Override
    @Transactional(readOnly = true)
    public Map<Long, Set<Long>> findReadingAccounts(Set<Long> prIds)
    {
        if (prIds.isEmpty()) {
            return ImmutableMap.of();
        }
        return snapshots.findReadingAccounts(prIds).stream()
                .collect(groupingBy(ReadingAccount::requestId, mapping(ReadingAccount::accountId, toSet())));
    }

    private PullRequestEntity request(Target target, FetchedPullRequest pullRequest, Optional<PullRequestEntity> stored, Instant observedAt, Instant storedAt)
    {
        checkArgument(pullRequest.number() > 0, "number must be positive");
        Instant previousUpdatedAt = stored.map(PullRequestEntity::getUpdatedAt).orElse(null);
        PullRequestEntity request = stored.orElseGet(() -> {
            PullRequestEntity created = PullRequestEntity.from(pullRequest, observedAt);
            created.setHostingRepository(target.repository());
            created.setSyncedAt(storedAt);
            return requests.save(created);
        });
        if (request.getUpdatedAt() == null || !pullRequest.updatedAt().isBefore(request.getUpdatedAt())) {
            PullRequestEntity updated = PullRequestEntity.from(pullRequest, observedAt);
            updated.preserveEnrichmentFrom(request);
            boolean changed = !Objects.equals(request.getUpdatedAt(), updated.getUpdatedAt()) || !Objects.equals(request.getTitle(), updated.getTitle())
                    || !Objects.equals(request.getState(), updated.getState()) || request.isDraft() != updated.isDraft()
                    || !ImmutableSet.copyOf(request.getLabels()).equals(ImmutableSet.copyOf(updated.getLabels()));
            request.updateSummary(pullRequest, observedAt);
            request.preserveEnrichmentFrom(updated);
            if (changed) {
                request.setActivityAt(observedAt);
            }
            if ("merged".equalsIgnoreCase(request.getState())) {
                request.setMonitoredAt(null);
            }
            // This Mac's time, not the host's: when the copy first held this version, which is how late it arrived.
            if (!pullRequest.updatedAt().equals(previousUpdatedAt)) {
                request.setUpdateSeenAt(storedAt);
            }
        }
        return request;
    }

    private Target target(long accountId, long repositoryId)
    {
        checkArgument(accountId > 0, "accountId must be positive");
        checkArgument(repositoryId > 0, "repositoryId must be positive");
        HostingAccountEntity account = accounts.findById(accountId).orElseThrow(() -> new IllegalArgumentException("Hosting account does not exist"));
        HostingRepositoryEntity repository = repositories.findById(repositoryId).orElseThrow(() -> new IllegalArgumentException("Hosting repository does not exist"));
        checkArgument(account.toDomain().instanceId() == repository.toDomain().instanceId(), "Hosting account and repository belong to different instances");
        return new Target(account, repository);
    }

    private record Target(HostingAccountEntity account, HostingRepositoryEntity repository) {}
}
