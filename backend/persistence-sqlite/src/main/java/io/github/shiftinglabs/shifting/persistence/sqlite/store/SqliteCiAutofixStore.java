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
import io.github.shiftinglabs.shifting.core.ci.CiAutofixAttempt;
import io.github.shiftinglabs.shifting.core.ci.CiAutofixConflictException;
import io.github.shiftinglabs.shifting.core.ci.CiAutofixNotFoundException;
import io.github.shiftinglabs.shifting.core.ci.CiAutofixRun;
import io.github.shiftinglabs.shifting.core.ci.CiAutofixRun.Status;
import io.github.shiftinglabs.shifting.core.ci.CiAutofixRunId;
import io.github.shiftinglabs.shifting.core.ci.CiAutofixStore;
import io.github.shiftinglabs.shifting.core.hosting.HostingServer;
import io.github.shiftinglabs.shifting.core.store.StorageException;
import io.github.shiftinglabs.shifting.persistence.sqlite.entity.CiAutofixAttemptEntity;
import io.github.shiftinglabs.shifting.persistence.sqlite.entity.CiAutofixRunEntity;
import io.github.shiftinglabs.shifting.persistence.sqlite.repository.CiAutofixAttemptJpaRepository;
import io.github.shiftinglabs.shifting.persistence.sqlite.repository.CiAutofixRunJpaRepository;
import io.github.shiftinglabs.shifting.persistence.sqlite.repository.Stored;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableMap.toImmutableMap;
import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkText;
import static io.github.shiftinglabs.shifting.persistence.sqlite.store.SqliteStoreExceptions.mapConstraint;
import static io.github.shiftinglabs.shifting.persistence.sqlite.store.SqliteStoreExceptions.read;
import static java.util.Objects.requireNonNull;

@Repository
@Transactional(readOnly = true)
public class SqliteCiAutofixStore
        implements CiAutofixStore
{
    private static final List<Status> NON_FINISHED = ImmutableList.of(Status.ACTIVE, Status.PAUSED);

    private final CiAutofixRunJpaRepository runRepository;
    private final CiAutofixAttemptJpaRepository attemptRepository;

    public SqliteCiAutofixStore(CiAutofixRunJpaRepository runRepository, CiAutofixAttemptJpaRepository attemptRepository)
    {
        this.runRepository = requireNonNull(runRepository, "runRepository is null");
        this.attemptRepository = requireNonNull(attemptRepository, "attemptRepository is null");
    }

    @Override
    @Transactional
    public void insert(CiAutofixRun run)
    {
        requireNonNull(run, "run is null");
        checkArgument(run.version() == 0, "new run version must be zero");
        if (runRepository.existsById(run.id().toString())) {
            throw new CiAutofixConflictException("CI Autofix run already exists: " + run.id());
        }
        try {
            Optional<HostingServer> server = runRepository.findWorkspaceServer(run.scope().workspaceId()).map(Stored::value);
            String branch = run.scope().activeBranchSlot();
            if (run.status() != Status.FINISHED && findLegacyReservation(server, branch).isPresent()) {
                throw new CiAutofixConflictException("CI Autofix already owns this repository branch");
            }
            runRepository.saveAndFlush(CiAutofixRunEntity.fromDomain(run, server.map(value -> branchSlot(value, branch)).orElse(branch)));
            attemptRepository.saveAllAndFlush(run.attempts().stream()
                    .map(CiAutofixAttemptEntity::fromDomain)
                    .collect(toImmutableList()));
        }
        catch (DataAccessException e) {
            throw mapConstraint("CI Autofix run conflicts with durable state: " + run.id(), e, CiAutofixConflictException::new, StorageException::new);
        }
    }

    @Override
    public Optional<CiAutofixRun> find(CiAutofixRunId runId)
    {
        requireNonNull(runId, "runId is null");
        return read("Cannot read CI Autofix run " + runId, () -> runRepository.findById(runId.toString()).map(this::toProjection), StorageException::new);
    }

    @Override
    public Optional<CiAutofixRun> findByIdempotencyKey(String key)
    {
        requireNonNull(key, "key is null");
        checkArgument(!key.isBlank() && key.length() <= 200, "key must contain between 1 and 200 characters");
        return read("Cannot read CI Autofix idempotency key", () -> runRepository.findByStartIdempotencyKey(key).map(this::toProjection), StorageException::new);
    }

    @Override
    public Optional<CiAutofixRun> findByAgentTaskId(String taskId)
    {
        requireNonNull(taskId, "taskId is null");
        checkArgument(!taskId.isBlank() && taskId.length() <= 128, "taskId must contain between 1 and 128 characters");
        return read("Cannot read CI Autofix agent task", () -> runRepository.findByAgentTaskId(taskId).map(this::toProjection), StorageException::new);
    }

    @Override
    public List<CiAutofixRun> listByParentTaskId(String parentTaskId)
    {
        requireNonNull(parentTaskId, "parentTaskId is null");
        checkText(parentTaskId, "parentTaskId");
        return read("Cannot list development-owned CI Autofix runs",
                () -> runRepository.findByParentTaskIdOrderByCreatedAtAsc(parentTaskId).stream().map(this::toProjection).collect(toImmutableList()),
                StorageException::new);
    }

    @Override
    public Optional<CiAutofixRun> findByActiveBranch(String workspaceId, String headRepositoryFullName, String headRef)
    {
        requireNonNull(workspaceId, "workspaceId is null");
        requireNonNull(headRepositoryFullName, "headRepositoryFullName is null");
        requireNonNull(headRef, "headRef is null");
        return read("Cannot read CI Autofix branch reservation", () -> {
            Optional<HostingServer> server = runRepository.findWorkspaceServer(workspaceId).map(Stored::value);
            String branch = headRepositoryFullName.toLowerCase(Locale.ROOT) + ":" + headRef;
            return server.flatMap(value -> runRepository.findByActiveBranchSlot(branchSlot(value, branch)))
                    .or(() -> findLegacyReservation(server, branch)).map(this::toProjection);
        }, StorageException::new);
    }

    private Optional<CiAutofixRunEntity> findLegacyReservation(Optional<HostingServer> server, String branch)
    {
        // Existing reservations have only a path. Their workspace still identifies the server.
        return runRepository.findByActiveBranchSlot(branch).filter(run -> server.isEmpty()
                || runRepository.findWorkspaceServer(run.getWorkspaceId()).map(Stored::value).map(server.orElseThrow()::equals).orElse(true));
    }

    private static String branchSlot(HostingServer server, String branch)
    {
        return server.provider() + "\n" + server.webBaseUrl() + "\n" + server.apiBaseUrl() + "\n" + branch;
    }

    @Override
    public List<CiAutofixRun> listRecent(int limit)
    {
        checkLimit(limit);
        return read("Cannot list recent CI Autofix runs",
                () -> runRepository.findAllByOrderByUpdatedAtDesc(PageRequest.of(0, limit)).stream()
                        .map(this::toProjection)
                        .collect(toImmutableList()),
                StorageException::new);
    }

    @Override
    public List<CiAutofixRunId> listNonFinishedIds(Optional<CiAutofixRunId> after, int limit)
    {
        requireNonNull(after, "after is null");
        checkLimit(limit);
        return read("Cannot list unfinished CI Autofix runs",
                () -> runRepository.findUnfinishedIds(NON_FINISHED, after.map(CiAutofixRunId::toString).orElse(""), PageRequest.of(0, limit)).stream()
                        .map(CiAutofixRunId::valueOf)
                        .collect(toImmutableList()),
                StorageException::new);
    }

    @Override
    @Transactional
    public CiAutofixRun update(CiAutofixRun run)
    {
        requireNonNull(run, "run is null");
        CiAutofixRunEntity entity = runRepository.findById(run.id().toString())
                .orElseThrow(() -> new CiAutofixNotFoundException(run.id()));
        if (entity.getVersion() != run.version()) {
            throw new CiAutofixConflictException("CI Autofix run version changed: " + run.id());
        }

        List<CiAutofixAttemptEntity> existing = attemptRepository.findByRunIdOrderByAttemptNumberAsc(run.id().toString());
        Set<String> requestedIds = run.attempts().stream()
                .map(attempt -> attempt.id().toString())
                .collect(toImmutableSet());
        if (existing.stream().anyMatch(attempt -> !requestedIds.contains(attempt.getId()))) {
            throw new CiAutofixConflictException("Existing CI Autofix attempts cannot be removed");
        }
        Map<String, CiAutofixAttemptEntity> existingById = existing.stream()
                .collect(toImmutableMap(CiAutofixAttemptEntity::getId, value -> value));
        List<CiAutofixAttemptEntity> updatedAttempts = run.attempts().stream()
                .map(attempt -> updateAttempt(existingById, attempt))
                .collect(toImmutableList());

        entity.updateFrom(run);
        try {
            runRepository.saveAndFlush(entity);
            attemptRepository.saveAllAndFlush(updatedAttempts);
            return toProjection(entity);
        }
        catch (OptimisticLockingFailureException e) {
            throw new CiAutofixConflictException("CI Autofix run version changed: " + run.id(), e);
        }
        catch (DataAccessException e) {
            throw mapConstraint("CI Autofix run conflicts with durable state: " + run.id(), e, CiAutofixConflictException::new, StorageException::new);
        }
    }

    private CiAutofixAttemptEntity updateAttempt(Map<String, CiAutofixAttemptEntity> existingById, CiAutofixAttempt attempt)
    {
        CiAutofixAttemptEntity entity = existingById.get(attempt.id().toString());
        if (entity == null) {
            return CiAutofixAttemptEntity.fromDomain(attempt);
        }
        if (!entity.getRunId().equals(attempt.runId().toString())
                || entity.getAttemptNumber() != attempt.number()) {
            throw new CiAutofixConflictException("CI Autofix attempt identity changed: " + attempt.id());
        }
        entity.updateFrom(attempt);
        return entity;
    }

    private CiAutofixRun toProjection(CiAutofixRunEntity entity)
    {
        try {
            List<CiAutofixAttempt> attempts = attemptRepository.findByRunIdOrderByAttemptNumberAsc(entity.getId())
                    .stream()
                    .map(CiAutofixAttemptEntity::toDomain)
                    .collect(toImmutableList());
            return entity.toDomain(attempts);
        }
        catch (StorageException e) {
            throw e;
        }
        catch (RuntimeException e) {
            throw new StorageException("Cannot reconstruct CI Autofix run " + entity.getId(), e);
        }
    }

    private static void checkLimit(int limit)
    {
        checkArgument(limit > 0, "limit must be positive");
    }
}
