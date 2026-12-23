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
import com.google.common.collect.ImmutableSet;
import com.google.common.collect.ImmutableSetMultimap;
import com.google.common.collect.Multimaps;
import io.github.shiftinglabs.shifting.core.domain.IssueFilter;
import io.github.shiftinglabs.shifting.core.domain.OpenIssuePage;
import io.github.shiftinglabs.shifting.core.domain.RepoRef;
import io.github.shiftinglabs.shifting.core.domain.RepositoryIssue;
import io.github.shiftinglabs.shifting.core.domain.RepositoryIssuePage;
import io.github.shiftinglabs.shifting.core.store.RepositoryIssueStore;
import io.github.shiftinglabs.shifting.persistence.sqlite.entity.RepositoryIssueEntity;
import io.github.shiftinglabs.shifting.persistence.sqlite.entity.RepositoryIssueSyncEntity;
import io.github.shiftinglabs.shifting.persistence.sqlite.repository.RepositoryIssueRowJpaRepository;
import io.github.shiftinglabs.shifting.persistence.sqlite.repository.RepositoryIssueRowJpaRepository.IssueNumber;
import io.github.shiftinglabs.shifting.persistence.sqlite.repository.RepositoryIssueSyncJpaRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.collect.ImmutableSetMultimap.toImmutableSetMultimap;
import static java.util.Objects.requireNonNull;
import static java.util.function.Function.identity;
import static java.util.stream.Collectors.toMap;

@Repository
public class SqliteRepositoryIssueStore
        implements RepositoryIssueStore
{
    // The row id last, so issues of two repositories that share a number and a time keep one order across pages.
    private static final Sort NEWEST_FIRST = Sort.by(Sort.Order.desc("updatedAt"), Sort.Order.desc("number"), Sort.Order.asc("id"));

    private final RepositoryIssueSyncJpaRepository repository;
    private final RepositoryIssueRowJpaRepository issueRows;

    public SqliteRepositoryIssueStore(RepositoryIssueSyncJpaRepository repository, RepositoryIssueRowJpaRepository issueRows)
    {
        this.repository = requireNonNull(repository, "repository is null");
        this.issueRows = requireNonNull(issueRows, "issueRows is null");
    }

    @Override
    @Transactional(readOnly = true)
    public RepositoryIssuePage findPage(long repositoryId, RepoRef repositoryRef, IssueFilter filter, int page, int pageSize)
    {
        requireNonNull(repositoryRef, "repositoryRef is null");
        Optional<Instant> syncedAt = repository.findById(repositoryId).map(RepositoryIssueSyncEntity::getSyncedAt);
        if (!filter.isEmpty()) {
            List<OpenIssuePage.Row> found = matching(ImmutableSet.of(repositoryId), filter);
            List<RepositoryIssue> shown = slice(found, page, pageSize).stream().map(OpenIssuePage.Row::issue).collect(ImmutableList.toImmutableList());
            return new RepositoryIssuePage(repositoryId, repositoryRef, shown, page, pageSize, found.size(), (long) (page + 1) * pageSize < found.size(), syncedAt);
        }
        // A size this large asks for all of them; as a limit it would make Hibernate set aside 4 MB for the list, however few there are.
        Pageable shown = pageSize == Integer.MAX_VALUE ? Pageable.unpaged(NEWEST_FIRST) : PageRequest.of(page, pageSize, NEWEST_FIRST);
        var rows = issueRows.findByRepositoryId(repositoryId, shown);
        return new RepositoryIssuePage(
                repositoryId, repositoryRef, rows.stream().map(RepositoryIssueEntity::toDomain).collect(ImmutableList.toImmutableList()), page, pageSize, rows.getTotalElements(),
                rows.hasNext(), syncedAt);
    }

    @Override
    @Transactional(readOnly = true)
    public OpenIssuePage findPageAcross(Set<Long> repositoryIds, IssueFilter filter, int page, int pageSize)
    {
        checkArgument(pageSize > 0, "pageSize must be positive");
        if (repositoryIds.isEmpty()) {
            return new OpenIssuePage(ImmutableList.of(), page, 0, false, Optional.empty());
        }
        Optional<Instant> syncedAt = repository.findAllById(repositoryIds).stream().map(RepositoryIssueSyncEntity::getSyncedAt).min(Instant::compareTo);
        if (!filter.isEmpty()) {
            List<OpenIssuePage.Row> found = matching(repositoryIds, filter);
            return new OpenIssuePage(slice(found, page, pageSize), page, found.size(), (long) (page + 1) * pageSize < found.size(), syncedAt);
        }
        var rows = issueRows.findByRepositoryIdIn(repositoryIds, PageRequest.of(page, pageSize, NEWEST_FIRST));
        return new OpenIssuePage(rows.stream().map(row -> new OpenIssuePage.Row(row.getRepositoryId(), row.toDomain())).collect(ImmutableList.toImmutableList()),
                page, rows.getTotalElements(), rows.hasNext(), syncedAt);
    }

    // ponytail: a filter reads every stored open issue of these repositories and matches in memory, a few thousand rows at most;
    // move the match into SQL if one repository's open issues grow past that.
    private List<OpenIssuePage.Row> matching(Set<Long> repositoryIds, IssueFilter filter)
    {
        return issueRows.findByRepositoryIdIn(repositoryIds, NEWEST_FIRST).stream()
                .map(row -> new OpenIssuePage.Row(row.getRepositoryId(), row.toDomain()))
                .filter(row -> filter.matches(row.issue()))
                .collect(ImmutableList.toImmutableList());
    }

    private static <T> List<T> slice(List<T> rows, int page, int pageSize)
    {
        long from = Math.min((long) page * pageSize, rows.size());
        return rows.subList((int) from, (int) Math.min(from + pageSize, rows.size()));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<RepositoryIssue> find(long repositoryId, int issueNumber)
    {
        return issueRows.findByRepositoryIdAndNumber(repositoryId, issueNumber)
                .map(RepositoryIssueEntity::toDomain);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<RepositoryIssue> findByRemoteId(long repositoryId, long issueId)
    {
        return issueRows.findById(RepositoryIssueEntity.key(repositoryId, issueId)).map(RepositoryIssueEntity::toDomain);
    }

    @Override
    @Transactional(readOnly = true)
    public Map<Long, Set<Integer>> findNumbersOpenedBy(String login)
    {
        ImmutableSetMultimap<Long, Integer> numbers = issueRows.findNumbersByAuthor(requireNonNull(login, "login is null")).stream()
                .collect(toImmutableSetMultimap(IssueNumber::repositoryId, IssueNumber::number));
        return Multimaps.asMap(numbers);
    }

    @Override
    @Transactional
    public void saveSyncPage(long repositoryId, List<RepositoryIssue> issues)
    {
        List<RepositoryIssue> fresh = ImmutableList.copyOf(issues);
        // An unchanged issue leaves its loaded row clean, so Hibernate writes only the rows that changed.
        Map<Long, RepositoryIssueEntity> stored = issueRows.findAllById(fresh.stream().map(issue -> RepositoryIssueEntity.key(repositoryId, issue.id())).toList()).stream()
                .collect(toMap(RepositoryIssueEntity::getRemoteId, identity()));
        issueRows.saveAll(fresh.stream()
                .map(issue -> {
                    RepositoryIssueEntity entity = stored.get(issue.id());
                    if (entity == null) {
                        return new RepositoryIssueEntity(repositoryId, issue);
                    }
                    entity.update(repositoryId, issue);
                    return entity;
                })
                .collect(ImmutableList.toImmutableList()));
    }

    @Override
    @Transactional
    public void completeSync(long repositoryId, Set<Long> openIssueIds, Instant syncedAt)
    {
        requireNonNull(openIssueIds, "openIssueIds is null");
        List<Long> stale = issueRows.findIdsByRepositoryId(repositoryId).stream().filter(id -> !openIssueIds.contains(id)).collect(ImmutableList.toImmutableList());
        if (!stale.isEmpty()) {
            issueRows.deleteAllByIdInBatch(stale.stream().map(id -> RepositoryIssueEntity.key(repositoryId, id)).toList());
        }
        RepositoryIssueSyncEntity entity = repository.findById(repositoryId)
                .orElseGet(RepositoryIssueSyncEntity::new);
        entity.setRepositoryId(repositoryId);
        entity.setSyncedAt(requireNonNull(syncedAt, "syncedAt is null"));
        repository.save(entity);
    }

    @Override
    @Transactional
    public void updateMetadata(long repositoryId, int issueNumber, List<String> assignees, List<String> labels, Instant updatedAt)
    {
        RepositoryIssueEntity issue = issueRows.findByRepositoryIdAndNumber(repositoryId, issueNumber)
                .orElseThrow(() -> new IllegalArgumentException("issue is not stored: " + issueNumber));
        issue.updateMetadata(requireNonNull(assignees, "assignees is null"), requireNonNull(labels, "labels is null"), requireNonNull(updatedAt, "updatedAt is null"));
    }

    @Override
    @Transactional
    public void delete(long repositoryId, int issueNumber)
    {
        issueRows.findByRepositoryIdAndNumber(repositoryId, issueNumber)
                .ifPresent(issueRows::delete);
    }

    @Override
    @Transactional
    public void updateContent(long repositoryId, int issueNumber, String title, String body, Instant updatedAt)
    {
        requireNonNull(title, "title is null");
        requireNonNull(body, "body is null");
        requireNonNull(updatedAt, "updatedAt is null");
        issueRows.findByRepositoryIdAndNumber(repositoryId, issueNumber).ifPresent(issue -> issue.updateContent(title, body, updatedAt));
    }

    @Override
    @Transactional
    public void updateActivity(long repositoryId, int issueNumber, int commentCount, Instant updatedAt)
    {
        checkArgument(commentCount >= 0, "commentCount is negative");
        requireNonNull(updatedAt, "updatedAt is null");
        issueRows.findByRepositoryIdAndNumber(repositoryId, issueNumber).ifPresent(issue -> issue.updateActivity(commentCount, updatedAt));
    }
}
