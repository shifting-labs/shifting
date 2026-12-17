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
import io.github.shiftinglabs.shifting.agent.core.AgentStorageException;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskDefaults;
import io.github.shiftinglabs.shifting.agent.core.RepositoryIdentity;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TaskWorktree;
import io.github.shiftinglabs.shifting.agent.core.TitleSource;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.AgentPermissionPolicy;
import io.github.shiftinglabs.shifting.core.ci.CiAutofixAttempt;
import io.github.shiftinglabs.shifting.core.ci.CiAutofixAttempt.CiResult;
import io.github.shiftinglabs.shifting.core.ci.CiAutofixAttempt.FailureEvidence;
import io.github.shiftinglabs.shifting.core.ci.CiAutofixAttempt.GitResult;
import io.github.shiftinglabs.shifting.core.ci.CiAutofixAttempt.LogReference;
import io.github.shiftinglabs.shifting.core.ci.CiAutofixAttemptId;
import io.github.shiftinglabs.shifting.core.ci.CiAutofixConflictException;
import io.github.shiftinglabs.shifting.core.ci.CiAutofixRun;
import io.github.shiftinglabs.shifting.core.ci.CiAutofixRun.Authorization;
import io.github.shiftinglabs.shifting.core.ci.CiAutofixRun.CheckResult;
import io.github.shiftinglabs.shifting.core.ci.CiAutofixRun.FinalFixupCheck;
import io.github.shiftinglabs.shifting.core.ci.CiAutofixRun.FinishReason;
import io.github.shiftinglabs.shifting.core.ci.CiAutofixRun.PauseReason;
import io.github.shiftinglabs.shifting.core.ci.CiAutofixRun.PushJournal;
import io.github.shiftinglabs.shifting.core.ci.CiAutofixRun.RerunJournal;
import io.github.shiftinglabs.shifting.core.ci.CiAutofixRun.Scope;
import io.github.shiftinglabs.shifting.core.ci.CiAutofixRun.Warning;
import io.github.shiftinglabs.shifting.core.ci.CiAutofixRunId;
import io.github.shiftinglabs.shifting.core.ci.CiDescriptionChange;
import io.github.shiftinglabs.shifting.core.ci.CiRerunAssessment;
import io.github.shiftinglabs.shifting.core.domain.PullRequestRef;
import io.github.shiftinglabs.shifting.core.domain.RepoRef;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.hosting.HostingServer;
import io.github.shiftinglabs.shifting.core.rebase.BranchRebase;
import io.github.shiftinglabs.shifting.core.rebase.BranchRebaseId;
import io.github.shiftinglabs.shifting.core.rebase.BranchRebaseStore;
import io.github.shiftinglabs.shifting.core.store.StorageException;
import io.github.shiftinglabs.shifting.core.store.TaskListDetailsStore;
import io.github.shiftinglabs.shifting.core.store.TaskListDetailsStore.WorkflowPull;
import io.github.shiftinglabs.shifting.persistence.sqlite.entity.CiAutofixAttemptEntity;
import io.github.shiftinglabs.shifting.persistence.sqlite.entity.CiAutofixRunEntity;
import io.github.shiftinglabs.shifting.persistence.sqlite.entity.WorkspaceEntity;
import io.github.shiftinglabs.shifting.persistence.sqlite.repository.CiAutofixAttemptJpaRepository;
import io.github.shiftinglabs.shifting.persistence.sqlite.repository.CiAutofixRunJpaRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.net.URI;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static io.github.shiftinglabs.shifting.agent.core.AgentTaskFixtures.created;
import static io.github.shiftinglabs.shifting.core.hosting.HostingProvider.GITLAB;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TestSqliteCiAutofixStore
        extends AbstractTestSqliteStore
{
    private static final Instant NOW = Instant.parse("2026-08-17T00:00:00Z");
    private static final String HEAD = "a".repeat(40);
    private static final String BASE = "b".repeat(40);
    private static final String FIXED_HEAD = "c".repeat(40);

    @Autowired
    private SqliteCiAutofixStore store;

    @Autowired
    private TaskListDetailsStore details;

    @Autowired
    private BranchRebaseStore rebases;

    @Autowired
    private SqliteAgentTaskStore taskStore;

    @Autowired
    private CiAutofixAttemptJpaRepository attemptRepository;

    @Autowired
    private CiAutofixRunJpaRepository runRepository;

    @Autowired
    private EntityManager entityManager;

    @DynamicPropertySource
    static void configureDatabase(DynamicPropertyRegistry registry)
    {
        // Match production startup: create fresh tables and their unique indexes through schema update.
        registerSqliteProperties(registry, newDatabaseUrl("shifting-ci-autofix-store-") + "?foreign_keys=ON", "update");
    }

    @ParameterizedTest
    @ValueSource(strings = {"[SQLITE_BUSY] database is locked", "[SQLITE_CONSTRAINT_CHECK] invalid row"})
    void storageFailuresRemainStorageFailuresForInsertsAndUpdates(String reason)
    {
        CiAutofixRunJpaRepository runs = mock(CiAutofixRunJpaRepository.class);
        SqliteCiAutofixStore failing = new SqliteCiAutofixStore(runs, mock(CiAutofixAttemptJpaRepository.class));
        CiAutofixRun run = newRun("storage-failure", "feature", NOW);
        DataIntegrityViolationException failure = new DataIntegrityViolationException("Write failed", new SQLException(reason));
        when(runs.saveAndFlush(any(CiAutofixRunEntity.class))).thenThrow(failure);

        assertThatThrownBy(() -> failing.insert(run)).isInstanceOf(StorageException.class).hasCause(failure);

        when(runs.findById(run.id().toString())).thenReturn(Optional.of(CiAutofixRunEntity.fromDomain(run, run.scope().activeBranchSlot())));
        assertThatThrownBy(() -> failing.update(run)).isInstanceOf(StorageException.class).hasCause(failure);
    }

    @Test
    void preservesTheExplicitRerunAssessmentAcrossPersistenceAndAttemptUpdates()
    {
        CiAutofixRun run = newRun("rerun-assessment", "feature", NOW).assignAgentTask("task-rerun", NOW);
        CiAutofixAttempt attempt = newAttempt(run, 1, NOW)
                .withRerunAssessment(new CiRerunAssessment(123, "Runner lost its connection before tests started"), NOW)
                .withAgentNote("Requested one retry", NOW)
                .withCiResult(CiResult.PENDING, NOW);
        run = run.addAttempt(attempt, NOW).linkAttemptTurn(attempt.id(), "turn-rerun", NOW);
        store.insert(run);
        entityManager.flush();
        entityManager.clear();
        assertThat(store.find(run.id()).orElseThrow().attempts().getFirst().rerunAssessment()).isEqualTo(attempt.rerunAssessment());
    }

    @Test
    void roundTripsCompleteRunAttemptJournalsAndWarnings()
    {
        CiAutofixRun run = newRun("round-trip", "feature", NOW)
                .assignAgentTask("task-1", NOW.plusSeconds(1));
        CiAutofixAttempt attempt = newAttempt(run, 1, NOW.plusSeconds(2));
        run = run.addAttempt(attempt, NOW.plusSeconds(2))
                .linkAttemptTurn(attempt.id(), "turn-1", NOW.plusSeconds(3))
                .clearCurrentTurn("turn-1", NOW.plusSeconds(4));

        CiAutofixAttempt completed = run.attempts().getFirst()
                .withAgentNote("Untrusted explanation", NOW.plusSeconds(5))
                .withDescriptionChange(new CiDescriptionChange("Fixes #1.", "- Fixes #1.", 80, 900,
                        Optional.of(NOW.plusSeconds(5)), Optional.of(NOW.plusSeconds(5))), NOW.plusSeconds(5))
                .withGitResult(new GitResult(FIXED_HEAD, "fingerprint-1", ImmutableList.of("src/Main.java"), ImmutableList.of("Fix feature")), NOW.plusSeconds(6))
                .withPushResult(HEAD, FIXED_HEAD, NOW.plusSeconds(7), NOW.plusSeconds(7))
                .withCiResult(CiResult.PASSED, NOW.plusSeconds(8))
                .withTimelineEvent("ci-autofix:push:1", NOW.plusSeconds(9));
        run = run.updateAttempt(completed, NOW.plusSeconds(9))
                .recordPushJournal(new PushJournal(attempt.id(), HEAD, FIXED_HEAD, "fingerprint-1", NOW.plusSeconds(10), 1), NOW.plusSeconds(10))
                .recordRerunJournal(new RerunJournal(attempt.id(), 100, HEAD, 1, NOW.plusSeconds(11), Optional.of(2)), NOW.plusSeconds(11))
                .withFinalFixupCheck(new FinalFixupCheck(FIXED_HEAD, CheckResult.VALID, "", NOW.plusSeconds(12)), NOW.plusSeconds(12))
                .addWarning(new Warning("MEMORY", "memory unavailable", NOW.plusSeconds(13)), NOW.plusSeconds(13))
                .pause(PauseReason.RERUN_UNAVAILABLE, "waiting for user", NOW.plusSeconds(14));

        store.insert(run);
        entityManager.flush();
        entityManager.clear();

        SqliteCiAutofixStore restartedStore = new SqliteCiAutofixStore(runRepository, attemptRepository);
        assertThat(restartedStore.find(run.id())).contains(run);
        assertThat(restartedStore.findByIdempotencyKey("round-trip")).contains(run);
        assertThat(restartedStore.findByAgentTaskId("task-1")).contains(run);
        assertThat(restartedStore.findByAgentTaskId("missing-task")).isEmpty();
    }

    @Test
    void preservesStoredWarningAndFailureJson()
    {
        String warningsJson = "[{\"code\":\"MEMORY\",\"message\":\"memory unavailable\",\"occurredAt\":\"2026-08-17T00:00:00.123456789Z\"}]";
        String failuresJson = "[{\"signature\":\"compile\",\"summary\":\"compile failed\",\"runId\":100,\"runAttempt\":1,\"jobId\":200,\"jobAttempt\":1,\"log\":null},"
                + "{\"signature\":\"test\",\"summary\":\"test failed\",\"runId\":101,\"runAttempt\":2,\"jobId\":201,\"jobAttempt\":2,"
                + "\"log\":{\"path\":\"blobs/log\",\"mediaType\":\"text/plain\",\"size\":10,\"truncated\":true}}]";
        Instant warningAt = NOW.plusNanos(123456789);
        CiAutofixRun run = newRun("stored-json", "stored-json", NOW)
                .addWarning(new Warning("MEMORY", "memory unavailable", warningAt), warningAt);
        List<FailureEvidence> failures = ImmutableList.of(
                new FailureEvidence("compile", "compile failed", 100, 1, 200, 1, Optional.empty()),
                new FailureEvidence("test", "test failed", 101, 2, 201, 2, Optional.of(new LogReference("blobs/log", "text/plain", 10, true))));
        CiAutofixAttempt attempt = CiAutofixAttempt.create(CiAutofixAttemptId.random(), run.id(), 1, HEAD, failures, NOW.plusSeconds(1));
        run = run.addAttempt(attempt, NOW.plusSeconds(1));
        store.insert(run);
        entityManager.flush();

        assertThat(entityManager.createQuery("select r.warningsJson from CiAutofixRunEntity r where r.id = :id", String.class)
                .setParameter("id", run.id().toString()).getSingleResult()).isEqualTo(warningsJson);
        assertThat(entityManager.createQuery("select a.failuresJson from CiAutofixAttemptEntity a where a.id = :id", String.class)
                .setParameter("id", attempt.id().toString()).getSingleResult()).isEqualTo(failuresJson);
        entityManager.createQuery("update CiAutofixRunEntity r set r.warningsJson = :json where r.id = :id")
                .setParameter("json", warningsJson).setParameter("id", run.id().toString()).executeUpdate();
        entityManager.createQuery("update CiAutofixAttemptEntity a set a.failuresJson = :json where a.id = :id")
                .setParameter("json", failuresJson).setParameter("id", attempt.id().toString()).executeUpdate();
        entityManager.clear();

        assertThat(store.find(run.id())).contains(run);
    }

    @Test
    void enforcesOptimisticUpdates()
    {
        CiAutofixRun original = newRun("optimistic", "feature-opt", NOW);
        store.insert(original);

        CiAutofixRun updated = store.update(original.assignAgentTask("task-1", NOW.plusSeconds(1)));

        assertThat(updated.version()).isEqualTo(1);
        assertThat(store.find(original.id())).contains(updated);
        assertThatThrownBy(() -> store.update(original.assignAgentTask("task-2", NOW.plusSeconds(2))))
                .isInstanceOf(CiAutofixConflictException.class)
                .hasMessageContaining("version changed");
    }

    @Test
    void roundTripsAPausedBranchRebaseLink()
    {
        CiAutofixRun run = newRun("rebase-link", "feature-rebase", NOW)
                .assignAgentTask("task-rebase", NOW.plusSeconds(1))
                .linkBranchRebase("rebase-1", NOW.plusSeconds(2))
                .pause(PauseReason.REBASE_PAUSED, "rebase paused", NOW.plusSeconds(3));

        store.insert(run);
        entityManager.flush();
        entityManager.clear();

        assertThat(store.find(run.id())).contains(run);
    }

    @Test
    void rejectsDuplicateStartIdempotencyKey()
    {
        store.insert(newRun("same-key", "feature-a", NOW));

        assertThatThrownBy(() -> store.insert(newRun("same-key", "feature-b", NOW.plusSeconds(1))))
                .isInstanceOf(CiAutofixConflictException.class);
    }

    @Test
    void rejectsSecondNonFinishedRunForHeadBranch()
    {
        store.insert(newRun("branch-1", "same-feature", NOW));

        assertThatThrownBy(() -> store.insert(newRun("branch-2", "same-feature", NOW.plusSeconds(1))))
                .isInstanceOf(CiAutofixConflictException.class);
    }

    @Test
    void preservesForkRoutingAndReservesTheHeadBranchIndependentlyOfTheBase()
    {
        RepoRef fork = RepoRef.of("author", "sample");
        PullRequestRef base = PullRequestRef.of("upstream", "sample", 1);
        CiAutofixRun first = newRun("fork-head", "feature", base, fork, NOW);
        CiAutofixRun anotherFork = newRun("another-fork", "feature", base, RepoRef.of("another-author", "sample"), NOW);
        store.insert(first);
        store.insert(anotherFork);
        entityManager.flush();
        entityManager.clear();

        assertThat(store.find(first.id())).contains(first);
        assertThat(store.find(anotherFork.id())).contains(anotherFork);
        assertThat(store.findByActiveBranch(first.scope().workspaceId(), "AUTHOR/SAMPLE", "feature")).contains(first);
        assertThat(store.findByActiveBranch(first.scope().workspaceId(), "upstream/sample", "feature")).isEmpty();
        assertThat(entityManager.createQuery("select r.forkRepositoryOwner from CiAutofixRunEntity r where r.id = :id", String.class)
                .setParameter("id", first.id().toString()).getSingleResult()).isEqualTo("author");
        assertThat(first.scope().physicalRepository()).isEqualTo(RepoRef.of("shifting", "physical"));
        assertThatThrownBy(() -> store.insert(newRun("same-fork-head", "feature", PullRequestRef.of("another-upstream", "sample", 2), fork, NOW)))
                .isInstanceOf(CiAutofixConflictException.class);
    }

    @Test
    void representsSameRepositoryHeadsWithoutForkColumnsAndRejectsPartialForkIdentity()
    {
        CiAutofixRun run = newRun("same-repository-head", "feature", NOW);
        store.insert(run);
        entityManager.flush();
        entityManager.clear();
        assertThat(entityManager.createQuery("select r.forkRepositoryOwner, r.forkRepositoryName from CiAutofixRunEntity r where r.id = :id", Object[].class)
                .setParameter("id", run.id().toString()).getSingleResult()).containsExactly(null, null);
        assertThat(store.find(run.id())).contains(run);
        entityManager.createQuery("update CiAutofixRunEntity r set r.forkRepositoryOwner = 'author' where r.id = :id").setParameter("id", run.id().toString()).executeUpdate();
        entityManager.clear();

        assertThatThrownBy(() -> store.find(run.id())).isInstanceOf(StorageException.class)
                .hasRootCauseInstanceOf(AgentStorageException.class).hasStackTraceContaining("head repository is incomplete");
    }

    @Test
    void reservesABranchOnlyWithinItsHostingServerIncludingExistingReservations()
    {
        CiAutofixRun original = newRun("original", "shared-branch", NOW);
        CiAutofixRun otherServer = newRun("other-server", "shared-branch", NOW);
        CiAutofixRun sameServer = newRun("same-server", "shared-branch", NOW);
        persistWorkspace(original, 1L, HostingServer.GITHUB_COM);
        persistWorkspace(sameServer, 2L, HostingServer.GITHUB_COM);
        persistWorkspace(otherServer, 1L, new HostingServer(GITLAB, URI.create("https://git.example.test"), URI.create("https://git.example.test/api/v4")));
        runRepository.saveAndFlush(CiAutofixRunEntity.fromDomain(original, original.scope().activeBranchSlot()));

        store.insert(otherServer);

        assertThat(store.findByActiveBranch(otherServer.scope().workspaceId(), otherServer.scope().headRepository().fullName(), "shared-branch")).contains(otherServer);
        assertThat(store.findByActiveBranch(sameServer.scope().workspaceId(), sameServer.scope().headRepository().fullName(), "shared-branch")).contains(original);
        assertThatThrownBy(() -> store.insert(sameServer)).isInstanceOf(CiAutofixConflictException.class);
    }

    private void persistWorkspace(CiAutofixRun run, long remoteId, HostingServer server)
    {
        String id = run.scope().workspaceId();
        RepoRef repository = run.scope().headRepository();
        entityManager.persist(WorkspaceEntity.fromDomain(new Workspace(id, id, remoteId, repository, Optional.empty(), Optional.empty(), remoteId, repository,
                Workspace.Topology.DIRECT, "main", server.webBaseUrl() + "/" + repository.fullName() + ".git", Optional.empty(), Optional.empty(),
                "/tmp/workspaces/" + id, Optional.empty(), Optional.empty(), 0, NOW, NOW, server)));
    }

    @Test
    void allowsSamePullRequestNumberAndBranchInDifferentRepositories()
    {
        CiAutofixRun first = newRun("repository-1", "same-feature", PullRequestRef.of("owner-1", "sample", 2234), NOW);
        CiAutofixRun second = newRun("repository-2", "same-feature", PullRequestRef.of("owner-2", "sample", 2234), NOW);

        store.insert(first);
        store.insert(second);

        assertThat(store.find(first.id())).contains(first);
        assertThat(store.find(second.id())).contains(second);
    }

    @Test
    void releasesActiveBranchSlotAfterFinish()
    {
        CiAutofixRun first = newRun("finished-1", "reusable", NOW);
        store.insert(first);
        store.update(first.finish(FinishReason.CANCELLED, "cancelled", NOW.plusSeconds(1)));

        CiAutofixRun second = newRun("finished-2", "reusable", NOW.plusSeconds(2));
        store.insert(second);

        assertThat(store.find(second.id())).contains(second);
    }

    @Test
    void enforcesAttemptNumberUniquenessInSqlite()
    {
        CiAutofixRun run = newRun("attempt-slot", "attempt-feature", NOW);
        CiAutofixAttempt first = newAttempt(run, 1, NOW.plusSeconds(1));
        store.insert(run.addAttempt(first, NOW.plusSeconds(1)));
        CiAutofixAttempt duplicateNumber = newAttempt(run, 1, NOW.plusSeconds(2));

        assertThatThrownBy(() -> attemptRepository.saveAndFlush(CiAutofixAttemptEntity.fromDomain(duplicateNumber)))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("UNIQUE constraint failed");
    }

    @Test
    void listsCompleteProjectionsInDeterministicOrder()
    {
        CiAutofixRun oldest = newRun("list-1", "list-a", NOW);
        CiAutofixRun paused = newRun("list-2", "list-b", NOW.plusSeconds(1))
                .pause(PauseReason.ERROR, "paused", NOW.plusSeconds(2));
        CiAutofixRun finished = newRun("list-3", "list-c", NOW.plusSeconds(3))
                .finish(FinishReason.ERROR, "finished", NOW.plusSeconds(4));
        store.insert(oldest);
        store.insert(paused);
        store.insert(finished);

        assertThat(store.listRecent(10)).containsExactly(finished, paused, oldest);
        assertThatThrownBy(() -> store.listRecent(0)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void persistsParentAndListsOwnedRunsForTheMonitorButNotTheirRebases()
    {
        CiAutofixRun prototype = newRun("owned", "owned-feature", NOW);
        Scope scope = prototype.scope();
        TaskId parent = TaskId.random();
        TaskWorktree checkout = new TaskWorktree(parent, scope.workspaceId(), new RepositoryIdentity("shifting", "physical"), Path.of("/tmp/ci-store").resolve(parent.toString()),
                "shifting/task/" + parent, HEAD);
        TaskId repair = TaskId.random();
        taskStore.insert(created(parent, true, "Development", TitleSource.USER, AgentLaneId.CODEX_CLI, checkout, AgentTaskDefaults.forPermission(AgentPermissionPolicy.AUTO), NOW));
        taskStore.insert(created(repair, false, "CI Autofix", TitleSource.USER, AgentLaneId.CODEX_CLI, checkout,
                AgentTaskDefaults.forPermission(AgentPermissionPolicy.CI_AUTOFIX), NOW));
        CiAutofixRun owned = CiAutofixRun.create(prototype.id(), prototype.startIdempotencyKey(),
                new Scope(scope.pullRequest(), scope.headRepository(), scope.workspaceId(), scope.physicalRepository(), scope.author(),
                        scope.headRef(), scope.baseRef(), scope.laneId(), Optional.of(parent.toString())), HEAD, HEAD, BASE, prototype.authorization(), NOW)
                .assignAgentTask(repair.toString(), NOW);
        store.insert(owned);
        CiAutofixRun standalone = newRun("standalone", "standalone-feature", NOW.plusSeconds(1)).assignAgentTask("standalone-task", NOW.plusSeconds(2));
        store.insert(standalone);
        BranchRebase rebase = rebases.createOrGet(BranchRebase.create(BranchRebaseId.random(), "owned-rebase", repair.toString(), RepoRef.of("shifting", "physical"),
                checkout.canonicalWorktree(), "owned-feature", "main", HEAD, BASE, NOW));

        assertThat(store.listByParentTaskId(parent.toString())).containsExactly(owned);
        assertThat(details.workflowPulls(ImmutableSet.of(repair.toString(), "standalone-task"))).hasSize(1)
                .containsEntry("standalone-task", new WorkflowPull(7, NOW.plusSeconds(2)));
        assertThat(store.findByActiveBranch(scope.workspaceId(), "SHIFTING/SAMPLE", "owned-feature")).contains(owned);
        List<CiAutofixRunId> polled = store.listNonFinishedIds(Optional.empty(), 10);
        assertThat(polled).containsExactlyInAnyOrder(owned.id(), standalone.id());
        assertThat(store.listNonFinishedIds(Optional.empty(), 1)).containsExactly(polled.getFirst());
        assertThat(store.listNonFinishedIds(Optional.of(polled.getFirst()), 1)).containsExactly(polled.getLast());
        assertThat(rebases.listRunning(10)).contains(rebase);
        assertThat(rebases.listIndependentlyRunning(10)).doesNotContain(rebase);

        // The finished run releases its development task's repair task, whose rebases still advance only through a run.
        CiAutofixRun terminal = store.update(owned.finish(FinishReason.CANCELLED, "Source deleted local child", NOW.plusSeconds(2)));
        assertThat(terminal.agentTaskId()).isEmpty();
        assertThat(store.listByParentTaskId(parent.toString())).containsExactly(terminal);
        assertThat(store.findByActiveBranch(scope.workspaceId(), "shifting/sample", "owned-feature")).isEmpty();
        assertThat(rebases.listIndependentlyRunning(10)).doesNotContain(rebase);
    }

    private static CiAutofixRun newRun(String key, String headRef, Instant now)
    {
        return newRun(key, headRef, PullRequestRef.of("shifting", "sample", 7), now);
    }

    private static CiAutofixRun newRun(String key, String headRef, PullRequestRef pullRequest, Instant now)
    {
        return newRun(key, headRef, pullRequest, RepoRef.of(pullRequest.owner(), pullRequest.repo()), now);
    }

    private static CiAutofixRun newRun(String key, String headRef, PullRequestRef pullRequest, RepoRef headRepository, Instant now)
    {
        return CiAutofixRun.create(
                CiAutofixRunId.random(),
                key,
                new Scope(pullRequest, headRepository, "workspace-" + key, RepoRef.of("shifting", "physical"), "author", headRef, "main", "codex", Optional.empty()),
                HEAD,
                HEAD,
                BASE,
                new Authorization(now),
                now);
    }

    private static CiAutofixAttempt newAttempt(CiAutofixRun run, int number, Instant now)
    {
        return CiAutofixAttempt.create(
                CiAutofixAttemptId.random(),
                run.id(),
                number,
                HEAD,
                ImmutableList.of(new FailureEvidence(
                        "compile-" + number,
                        "compile failed",
                        100,
                        1,
                        200,
                        1,
                        Optional.of(new LogReference("blobs/log-" + number, "text/plain", 10, false)))),
                now);
    }
}
