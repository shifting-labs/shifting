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
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.agent.core.AgentConflictException;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskDefaults;
import io.github.shiftinglabs.shifting.agent.core.RepositoryIdentity;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.AgentPermissionPolicy;
import io.github.shiftinglabs.shifting.core.ci.CiAutofixAttempt;
import io.github.shiftinglabs.shifting.core.ci.CiAutofixAttemptId;
import io.github.shiftinglabs.shifting.core.ci.CiAutofixRun;
import io.github.shiftinglabs.shifting.core.ci.CiAutofixRunId;
import io.github.shiftinglabs.shifting.core.domain.DecisionEvent;
import io.github.shiftinglabs.shifting.core.domain.Epic;
import io.github.shiftinglabs.shifting.core.domain.FetchedPullRequest;
import io.github.shiftinglabs.shifting.core.domain.IssueFilter;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.domain.PullRequestRef;
import io.github.shiftinglabs.shifting.core.domain.RecentItemType;
import io.github.shiftinglabs.shifting.core.domain.RecentReason;
import io.github.shiftinglabs.shifting.core.domain.RecentText;
import io.github.shiftinglabs.shifting.core.domain.RecentTextKind;
import io.github.shiftinglabs.shifting.core.domain.RecentTouch;
import io.github.shiftinglabs.shifting.core.domain.RemoteSource;
import io.github.shiftinglabs.shifting.core.domain.RepoRef;
import io.github.shiftinglabs.shifting.core.domain.WorkItem;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.domain.Workspace.Topology;
import io.github.shiftinglabs.shifting.core.hosting.HostingAccount;
import io.github.shiftinglabs.shifting.core.hosting.HostingInstance;
import io.github.shiftinglabs.shifting.core.hosting.HostingProvider;
import io.github.shiftinglabs.shifting.core.hosting.HostingRepository;
import io.github.shiftinglabs.shifting.core.hosting.HostingServer;
import io.github.shiftinglabs.shifting.core.hosting.RemoteHostingAccount;
import io.github.shiftinglabs.shifting.core.hosting.RemoteHostingRepository;
import io.github.shiftinglabs.shifting.core.memory.Memory;
import io.github.shiftinglabs.shifting.core.memory.MemorySource;
import io.github.shiftinglabs.shifting.core.rebase.BranchRebase;
import io.github.shiftinglabs.shifting.core.rebase.BranchRebaseId;
import io.github.shiftinglabs.shifting.core.review.LocalRun;
import io.github.shiftinglabs.shifting.persistence.sqlite.NativeSql;
import io.github.shiftinglabs.shifting.persistence.sqlite.entity.BranchRebaseEntity;
import io.github.shiftinglabs.shifting.persistence.sqlite.entity.CiAutofixAttemptEntity;
import io.github.shiftinglabs.shifting.persistence.sqlite.entity.CiAutofixRunEntity;
import io.github.shiftinglabs.shifting.persistence.sqlite.entity.CommitEnrichmentEntity;
import io.github.shiftinglabs.shifting.persistence.sqlite.entity.CommitRefreshMetadataEntity;
import io.github.shiftinglabs.shifting.persistence.sqlite.entity.DecisionEventEntity;
import io.github.shiftinglabs.shifting.persistence.sqlite.entity.EpicEntity;
import io.github.shiftinglabs.shifting.persistence.sqlite.entity.MemoryEntity;
import io.github.shiftinglabs.shifting.persistence.sqlite.entity.RecentTextEntity;
import io.github.shiftinglabs.shifting.persistence.sqlite.entity.RecentTouchEntity;
import io.github.shiftinglabs.shifting.persistence.sqlite.entity.RemoteSourceEntity;
import io.github.shiftinglabs.shifting.persistence.sqlite.entity.WorkItemEntity;
import io.github.shiftinglabs.shifting.persistence.sqlite.entity.WorkItemIdentityEntity;
import io.github.shiftinglabs.shifting.persistence.sqlite.entity.WorkspaceEntity;
import io.github.shiftinglabs.shifting.persistence.sqlite.repository.WorkspaceJpaRepository;
import jakarta.persistence.EntityManager;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.net.URI;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.UUID;

import static io.github.shiftinglabs.shifting.agent.core.AgentTaskFixtures.created;
import static io.github.shiftinglabs.shifting.core.hosting.HostingPullRequestSnapshot.CONNECTED_ACCOUNT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TestSqliteWorkspaceStore
        extends AbstractTestSqliteStore
{
    private static final String DATABASE_PATH = Path.of(System.getProperty("java.io.tmpdir"), "shifting-workspace-store-" + UUID.randomUUID() + ".db").toString();
    private static final Instant NOW = Instant.parse("2026-08-21T00:00:00Z");

    @Autowired
    private SqliteWorkspaceStore store;

    @Autowired
    private SqliteCompanionSourceStore companionSources;

    @Autowired
    private WorkspaceJpaRepository repository;

    @Autowired
    private EntityManager entities;

    @Autowired
    private SqliteAgentTaskStore tasks;

    @Autowired
    private SqliteAppSettingsStore settings;

    @Autowired
    private SqliteLocalRunStore localRuns;

    @Autowired
    private SqliteRepositoryIssueStore issueCache;

    @Autowired
    private SqliteHostingIdentityStore identities;

    @Autowired
    private SqliteHostingPullRequestStore hostingRequests;

    @DynamicPropertySource
    static void configureDatabase(DynamicPropertyRegistry registry)
    {
        createLegacyWorkspaceTable();
        registerSqliteProperties(registry, "jdbc:sqlite:" + DATABASE_PATH + "?foreign_keys=ON", "update");
    }

    @Test
    void keepsLegacyWorkspaceTableSeparate()
    {
        assertThat(NativeSql.list(entities, "SELECT COUNT(*) FROM workspaces", Long.class)).containsExactly(1L);
        assertThat(store.findAll()).isEmpty();
    }

    @Test
    void roundTripsUnlinkedAndLinkedRouting()
    {
        Workspace direct = create(direct("direct", 100, 0));
        Workspace fork = create(fork("fork", 200, 300, 1));

        assertThat(store.findById(direct.id())).contains(direct);
        assertThat(store.findById(fork.id())).contains(fork);
        assertThat(fork.upstreamRepositoryId()).contains(300L);
        assertThat(fork.upstreamRepository()).contains(RepoRef.of("upstream", "project"));
        assertThat(fork.monitoredRepositoryId()).isEqualTo(300);
        assertThat(fork.monitoredRepository()).isEqualTo(RepoRef.of("upstream", "project"));
    }

    @Test
    // Callers read outside a transaction, where each lookup of its own would be another statement.
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void findsTheWorkspaceOfARepositoryInOneRead()
    {
        create(direct("direct", 100, 0));
        Workspace fork = create(fork("fork", 200, 300, 1));
        try {
            long monitored = store.findHostingRepositoryId(fork.id()).orElseThrow();
            Statistics statistics = entities.getEntityManagerFactory().unwrap(SessionFactory.class).getStatistics();
            statistics.setStatisticsEnabled(true);
            statistics.clear();

            assertThat(store.findByHostingRepositoryId(monitored)).contains(fork);
            assertThat(statistics.getPrepareStatementCount()).isEqualTo(1);
        }
        finally {
            repository.deleteAll();
        }
    }

    @Test
    void repeatedStableRepositoryIdReturnsExistingWorkspace()
    {
        Workspace first = create(direct("first", 100, 0));
        Workspace repeated = create(direct("second", 100, 1));

        assertThat(repeated.id()).isEqualTo(first.id());
        assertThat(repository.count()).isEqualTo(1);
    }

    @Test
    void createRejectsAnIdOwnedByAnotherRepository()
    {
        Workspace original = create(direct("same-id", 100, 0));

        assertThatThrownBy(() -> create(direct("same-id", 200, 1)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Workspace already exists");

        entities.flush();
        entities.clear();
        assertThat(store.findById(original.id())).contains(original);
        assertThat(store.findBySelectedRepository(HostingServer.GITHUB_COM, 200)).isEmpty();
        assertThat(repository.count()).isEqualTo(1);
    }

    @Test
    void saveDoesNotCreateAMissingWorkspace()
    {
        assertThatThrownBy(() -> store.save(direct("missing", 100, 0)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Workspace not found");
        assertThat(repository.count()).isZero();
    }

    @Test
    void unwatchRetainsIdentityAndRoutingUntilExplicitlyWatchedAgain()
    {
        Workspace direct = create(direct("direct", 100, 0));
        Workspace fork = create(fork("fork", 200, 300, 1));
        assertThat(store.isWatched(fork.id())).isTrue();

        store.setWatched(fork.id(), false);

        assertThat(store.isWatched(fork.id())).isFalse();
        assertThat(entities.createQuery("SELECT w.watched FROM WorkspaceEntity w WHERE w.id = :id", Boolean.class).setParameter("id", fork.id()).getSingleResult()).isFalse();
        assertThat(store.findAll()).containsExactly(direct);
        assertThat(store.findAllRetained()).containsExactly(direct, fork);
        assertThat(store.findById(fork.id())).contains(fork);
        assertThat(store.findBySelectedRepository(HostingServer.GITHUB_COM, fork.selectedRepositoryId())).contains(fork);

        Workspace renamed = store.save(fork.withName("Retained local work", NOW.plusSeconds(60)));
        assertThat(store.findAll()).containsExactly(direct);
        assertThat(store.isWatched(fork.id())).isFalse();

        store.setWatched(fork.id(), true);

        assertThat(store.isWatched(fork.id())).isTrue();
        assertThat(store.findAll()).containsExactly(direct, renamed);
        assertThat(renamed.id()).isEqualTo(fork.id());
        assertThat(renamed.localRepositoryPath()).isEqualTo(fork.localRepositoryPath());
        assertThat(renamed.upstreamRepositoryId()).isEqualTo(fork.upstreamRepositoryId());
        assertThat(repository.count()).isEqualTo(2);
    }

    @Test
    void unknownWorkspaceCannotBeWatched()
    {
        assertThat(store.isWatched("missing")).isFalse();
        assertThatThrownBy(() -> store.setWatched("missing", true))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Workspace not found: missing");
        assertThat(store.findAllRetained()).isEmpty();
    }

    @Test
    void commitsTargetBranchSurvivesUnwatchAndRewatchUntilWorkspaceDeletion()
    {
        Workspace workspace = create(direct("target-settings", 100, 0));
        String key = "workspace.commitsTargetBranch." + workspace.id();
        settings.put(key, "release/next");

        store.setWatched(workspace.id(), false);
        entities.flush();
        entities.clear();
        assertThat(settings.get(key)).contains("release/next");

        store.setWatched(workspace.id(), true);
        entities.flush();
        entities.clear();
        assertThat(settings.get(key)).contains("release/next");

        store.delete(workspace.id());
        assertThat(settings.get(key)).isEmpty();
    }

    @Test
    void deletePurgesTheWorkspaceLocalRunsWithoutAReview()
    {
        Workspace removed = create(direct("runs-removed", 100, 0));
        Workspace retained = create(direct("runs-retained", 101, 1));
        for (Workspace workspace : ImmutableList.of(removed, retained)) {
            LocalRun run = localRuns.insert(new LocalRun("run-" + workspace.id(), "task-" + workspace.id(), workspace.id(), 1, LocalRun.Initiator.USER, LocalRun.Scope.CLASS,
                    Optional.of("src/test/java/TestCode.java"), Optional.of("TestCode"), Optional.empty(), Optional.empty(), "./mvnw -B -Dtest=TestCode test",
                    Optional.of("a".repeat(40)), ImmutableList.of(), Optional.of("fingerprint"), LocalRun.Status.RUNNING, NOW, Optional.empty(), OptionalInt.empty(),
                    Optional.empty(), false, OptionalLong.empty(), ImmutableList.of(), Optional.empty(), Optional.of("launch"), false, 0));
            localRuns.update(run.finished(LocalRun.Status.STOPPED, NOW, OptionalInt.empty(), Optional.empty(), ImmutableList.of(), false, OptionalLong.empty()), "output");
        }

        store.delete(removed.id());

        assertThat(companionSources.awaitingPublication("a".repeat(64), Instant.now().toEpochMilli(), 32)).singleElement().satisfies(marker -> {
            assertThat(marker.kind().name()).isEqualTo("WORKSPACE");
            assertThat(marker.sourceId()).isEqualTo(removed.id());
            assertThat(marker.workspaceId()).contains(removed.id());
        });
        assertThat(select("SELECT r.id FROM LocalRunEntity r", String.class)).containsExactly("run-" + retained.id());
        assertThat(select("SELECT o.id FROM LocalRunOutputEntity o", String.class)).containsExactly("run-" + retained.id());
    }

    @Test
    void deletePurgesOwnedDataAndPreservesRetainedSharedAndAccountData()
    {
        Workspace removed = create(fork("removed", 200, 300, 0));
        Workspace retained = create(workspace(
                "retained", 201, RepoRef.of("other", "project"), Optional.of(300L), Optional.of(RepoRef.of("upstream", "project")),
                300, RepoRef.of("upstream", "project"), Topology.FORK, Optional.of("https://github.com/upstream/project.git"), 1));
        store.setWatched(retained.id(), false);
        for (Workspace workspace : ImmutableList.of(removed, retained)) {
            String id = workspace.id();
            settings.put("workspace.agentModel." + id, "model");
            settings.put("workspace.commitsTargetBranch." + id, "release/next");
            CommitRefreshMetadataEntity metadata = new CommitRefreshMetadataEntity();
            metadata.setWorkspaceId(id);
            metadata.setError("retained");
            entities.persist(metadata);
            entities.persist(RemoteSourceEntity.fromDomain(new RemoteSource(id, "extra", "https://github.com/extra/project.git", Optional.empty(), Optional.empty())));
            entities.persist(new WorkItemEntity(new WorkItem(id + ":work", id, "Work", WorkItem.Kind.DEVELOP, "", WorkItem.CompletionRule.ACCEPTED_RESULT, WorkItem.State.PLANNED,
                    0, ImmutableList.of(), ImmutableList.of(), NOW, NOW, WorkItem.Priority.NORMAL, ImmutableList.of(), Optional.empty(), 0, ImmutableList.of(), Optional.empty())));
            entities.persist(new EpicEntity(Epic.of(id + ":epic", id)));
            String work = "pr:" + id + ":upstream/project#1";
            DecisionEvent event = new DecisionEvent(work, Optional.of(id), Optional.empty(), Optional.empty(), "review", "Title", "Review", "Ready", NOW);
            entities.persist(new DecisionEventEntity(work, event));
            entities.persist(new WorkItemIdentityEntity(id + ":source", id + ":work"));
            entities.persist(new MemoryEntity(new Memory(workspace == removed ? "m1" : "m2", id, Memory.Kind.RULE, "Rule", "Rule", ImmutableList.of(),
                    ImmutableList.of(MemorySource.page("https://github.com/owner/project", "", NOW, Optional.empty())), new Memory.Origin(true, "You", Optional.empty()), 1,
                    Optional.empty(), 0, 0, ImmutableList.of(), NOW, NOW)));
        }
        settings.put("workspace.linked-work." + removed.id(), "[]");
        settings.put("linked-work.source.target-task", removed.id());
        issueCache.completeSync(300, ImmutableSet.of(), NOW);
        HostingInstance gitHub = identities.upsertInstance(HostingServer.GITHUB_COM);
        HostingRepository fork = repository(gitHub, "200", "contributor/project");
        HostingRepository other = repository(gitHub, "201", "other/project");
        HostingRepository upstream = repository(gitHub, "300", "upstream/project");
        for (HostingRepository repository : ImmutableList.of(fork, other, upstream)) {
            insertCommitRow(repository.id());
        }

        store.delete(removed.id());

        assertThat(store.findById(removed.id())).isEmpty();
        assertThat(store.findAllRetained()).containsExactly(retained);
        assertThat(store.isWatched(retained.id())).isFalse();
        for (Class<?> type : ImmutableList.of(CommitRefreshMetadataEntity.class, RemoteSourceEntity.class, WorkItemEntity.class, EpicEntity.class, MemoryEntity.class,
                DecisionEventEntity.class)) {
            assertThat(select("SELECT e.workspaceId FROM " + type.getSimpleName() + " e", String.class)).containsExactly(retained.id());
        }
        assertThat(select("SELECT i.workItemId FROM WorkItemIdentityEntity i", String.class)).containsExactly(retained.id() + ":work");
        assertThat(select("SELECT s.key FROM AppSettingEntity s", String.class))
                .containsExactlyInAnyOrder("workspace.agentModel." + retained.id(), "workspace.commitsTargetBranch." + retained.id());
        assertThat(issueCache.findPage(300, RepoRef.of("upstream", "project"), IssueFilter.NONE, 0, 50).syncedAt()).contains(NOW);
        assertThat(select("SELECT c.id.hostingRepositoryId FROM CommitEnrichmentEntity c", Long.class)).containsExactlyInAnyOrder(other.id(), upstream.id());
    }

    @Test
    void deletingAGitLabWorkspaceDropsItsCommitRowsButNotAGitHubRepositoryWithTheSameNumber()
    {
        HostingServer server = new HostingServer(HostingProvider.GITLAB, URI.create("https://gitlab.example.com"), URI.create("https://gitlab.example.com/api/v4"));
        HostingInstance gitLab = identities.upsertInstance(server);
        Workspace removed = create(onServer(workspace("removed", 600, RepoRef.of("group", "project"), Optional.empty(), Optional.empty(), 600,
                RepoRef.of("group", "project"), Topology.DIRECT, Optional.empty(), 0), server));
        create(direct("github", 600, 1));
        HostingRepository project = repository(gitLab, "600", "group/project");
        HostingRepository gitHubRepository = repository(identities.upsertInstance(HostingServer.GITHUB_COM), "600", "owner/project");
        insertCommitRow(project.id());
        insertCommitRow(gitHubRepository.id());

        store.delete(removed.id());

        assertThat(select("SELECT c.id.hostingRepositoryId FROM CommitEnrichmentEntity c", Long.class)).containsExactly(gitHubRepository.id());
    }

    private void insertCommitRow(long hostingRepositoryId)
    {
        CommitEnrichmentEntity row = new CommitEnrichmentEntity();
        row.setId(new CommitEnrichmentEntity.Key(hostingRepositoryId, "sha"));
        row.setLastSeenAt(NOW);
        entities.persist(row);
    }

    @Test
    void extraRemoteProtectsRepositoryCacheWithoutResolvedProviderIdentity()
    {
        Workspace removed = create(fork("removed", 200, 300, 0));
        Workspace retained = create(direct("retained", 100, 1));
        entities.persist(RemoteSourceEntity.fromDomain(new RemoteSource(retained.id(), "extra", "git@github.com:contributor/project.git", Optional.empty(), Optional.empty())));
        issueCache.completeSync(200, ImmutableSet.of(), NOW);

        store.delete(removed.id());

        assertThat(issueCache.findPage(200, RepoRef.of("contributor", "project"), IssueFilter.NONE, 0, 50).syncedAt()).contains(NOW);
        assertThat(select("SELECT r.id FROM RemoteSourceEntity r", String.class)).containsExactly(RemoteSourceEntity.idOf(retained.id(), "extra"));
    }

    @Test
    void deleteDropsItsIssueRecentsAndMovesPullRequestTouchesToAnotherWorkspaceOnTheRepository()
    {
        HostingServer server = new HostingServer(HostingProvider.GITLAB, URI.create("https://gitlab.example.com"), URI.create("https://gitlab.example.com/api/v4"));
        // Three forks monitor the same upstream repository.
        Workspace removed = create(onServer(fork("removed", 100, 91, 0), server));
        Workspace unwatched = create(onServer(fork("unwatched", 101, 91, 1), server));
        Workspace watched = create(onServer(fork("watched", 102, 91, 2), server));
        store.setWatched(unwatched.id(), false);
        HostingInstance instance = identities.upsertInstance(server);
        HostingAccount account = identities.upsertAccount(instance.id(), new RemoteHostingAccount("1", "alice"));
        HostingRepository shared = repository(instance, "91", "group/project");
        HostingRepository alone = repository(instance, "92", "group/alone");
        String sharedRequest = "pr:" + pullRequest(account, shared, 7);
        String aloneRequest = "pr:" + pullRequest(account, alone, 8);
        insertRecent(sharedRequest, RecentItemType.PULL_REQUEST, "group/project", 7, removed.id());
        insertRecent(aloneRequest, RecentItemType.PULL_REQUEST, "group/alone", 8, removed.id());
        insertRecent(removed.issueKey(11), RecentItemType.ISSUE, "group/project", 11, removed.id());
        insertRecent(watched.issueKey(11), RecentItemType.ISSUE, "group/project", 11, watched.id());

        store.delete(removed.id());

        Map<String, String> touches = new HashMap<>();
        for (Object[] row : select("SELECT t.itemKey, t.workspaceId FROM RecentTouchEntity t", Object[].class)) {
            touches.put((String) row[0], (String) row[1]);
        }
        assertThat(touches).containsOnlyKeys(sharedRequest, aloneRequest, watched.issueKey(11))
                .containsEntry(sharedRequest, watched.id()).containsEntry(aloneRequest, null).containsEntry(watched.issueKey(11), watched.id());
        assertThat(select("SELECT DISTINCT t.itemKey FROM RecentTextEntity t", String.class)).containsExactlyInAnyOrder(sharedRequest, aloneRequest, watched.issueKey(11));
    }

    private Workspace create(Workspace workspace)
    {
        HostingInstance instance = identities.upsertInstance(workspace.server());
        HostingAccount account = identities.upsertAccount(instance.id(), new RemoteHostingAccount("1", "alice"));
        HostingRepository selected = repository(instance, Long.toString(workspace.selectedRepositoryId()), workspace.selectedRepository().fullName());
        Optional<Long> upstream = workspace.upstreamRepository()
                .map(path -> repository(instance, Long.toString(workspace.upstreamRepositoryId().orElseThrow()), path.fullName()).id());
        return store.createHosted(workspace, account.id(), selected.id(), upstream);
    }

    private HostingRepository repository(HostingInstance instance, String remoteId, String path)
    {
        return identities.upsertRepository(instance.id(), new RemoteHostingRepository(remoteId, path, URI.create(instance.webBaseUrl() + "/" + path),
                URI.create(instance.webBaseUrl() + "/" + path + ".git"), Optional.empty(), Optional.of("main")));
    }

    private long pullRequest(HostingAccount account, HostingRepository repository, int number)
    {
        hostingRequests.savePage(account.id(), repository.id(), CONNECTED_ACCOUNT, ImmutableList.of(new FetchedPullRequest((long) number, repository.fullPath(), number, "Title",
                "alice", repository.webUrl() + "/-/merge_requests/" + number, NOW.minusSeconds(60), NOW, PullRequest.Origin.AUTHORED, ImmutableList.of(), ImmutableMap.of(),
                false, "open", null, null, ImmutableList.of(), null, null, "feature")));
        entities.flush();
        return entities.createQuery("SELECT p.id FROM PullRequestEntity p WHERE p.hostingRepository.id = :repositoryId AND p.number = :number", Long.class)
                .setParameter("repositoryId", repository.id()).setParameter("number", number).getSingleResult();
    }

    private void insertRecent(String key, RecentItemType type, String repo, int number, String workspaceId)
    {
        entities.persist(RecentTouchEntity.of(new RecentTouch(key + "@2026-08-21", type, key, LocalDate.parse("2026-08-21"), NOW, NOW, RecentReason.COMMENTED, 1, number, "Title",
                repo, workspaceId, null, true, null, null)));
        for (RecentTextKind kind : ImmutableList.of(RecentTextKind.COMMENT, RecentTextKind.DRAFT)) {
            entities.persist(RecentTextEntity.of(new RecentText(key + ":" + kind, type, key, kind, "words", NOW, number, repo, null, null)));
        }
    }

    @Test
    void allWorkflowHistoryIsCheckedAndPurgedWithoutRecentListLimits()
    {
        Workspace workspace = create(direct("workflow", 100, 0));
        CiAutofixRun active = ciRun(workspace.id(), 0);
        entities.persist(CiAutofixRunEntity.fromDomain(active, active.scope().activeBranchSlot()));
        for (int index = 1; index <= 205; index++) {
            CiAutofixRun run = ciRun(workspace.id(), index).finish(CiAutofixRun.FinishReason.CANCELLED, "finished", NOW.plusSeconds(index));
            entities.persist(CiAutofixRunEntity.fromDomain(run, run.scope().activeBranchSlot()));
            CiAutofixAttempt attempt = CiAutofixAttempt.create(
                    CiAutofixAttemptId.random(), run.id(), 1, "a".repeat(40),
                    ImmutableList.of(new CiAutofixAttempt.FailureEvidence("failure", "Failed", 1, 1, 1, 1, Optional.empty())), NOW);
            entities.persist(CiAutofixAttemptEntity.fromDomain(attempt));
        }
        entities.flush();
        assertThat(store.hasActiveWorkflows(workspace.id())).isTrue();
        assertThatThrownBy(() -> store.delete(workspace.id())).isInstanceOf(IllegalStateException.class).hasMessageContaining("active workflow");
        assertThat(count(CiAutofixRunEntity.class)).isEqualTo(206);
        entities.createQuery("UPDATE CiAutofixRunEntity r SET r.terminalAt = :at, r.status = :status, r.activeBranchSlot = NULL WHERE r.id = :id")
                .setParameter("at", NOW).setParameter("status", CiAutofixRun.Status.FINISHED).setParameter("id", active.id().toString()).executeUpdate();
        entities.clear();
        assertThat(store.hasActiveWorkflows(workspace.id())).isFalse();

        store.delete(workspace.id());

        assertThat(count(CiAutofixRunEntity.class)).isZero();
        assertThat(count(CiAutofixAttemptEntity.class)).isZero();
        assertThat(store.findAllRetained()).isEmpty();
    }

    @Test
    void taskDeletionRejectsActiveRebasesAndRemovesFinishedRebaseAssociations()
    {
        Workspace workspace = create(direct("with-task", 100, 0));
        AgentTask task = created(TaskId.random(), Optional.of(workspace.id()), false, "Retained task", AgentLaneId.CODEX_CLI,
                new RepositoryIdentity("owner", "project"), Path.of("/tmp/task"), AgentTaskDefaults.forPermission(AgentPermissionPolicy.AUTO), NOW);
        tasks.insert(task);
        BranchRebase rebase = BranchRebase.create(BranchRebaseId.random(), "rebase", task.id().toString(), RepoRef.of("owner", "project"),
                task.worktree(), "feature", "main", "a".repeat(40), "b".repeat(40), NOW);
        entities.persist(BranchRebaseEntity.fromDomain(rebase));
        entities.flush();

        assertThat(store.hasActiveWorkflows(workspace.id())).isTrue();
        assertThatThrownBy(() -> tasks.requireDeletable(task.id())).isInstanceOf(AgentConflictException.class).hasMessageContaining("active branch rebase");
        assertThatThrownBy(() -> tasks.delete(task.id())).isInstanceOf(AgentConflictException.class).hasMessageContaining("active branch rebase");
        entities.createQuery("UPDATE BranchRebaseEntity r SET r.terminalAt = :at, r.status = :status WHERE r.id = :id")
                .setParameter("at", NOW).setParameter("status", BranchRebase.Status.FINISHED).setParameter("id", rebase.id().toString()).executeUpdate();
        entities.clear();
        assertThatThrownBy(() -> store.delete(workspace.id())).isInstanceOf(IllegalStateException.class).hasMessageContaining("agent tasks");

        tasks.delete(task.id());
        store.delete(workspace.id());

        assertThat(count(BranchRebaseEntity.class)).isZero();
        assertThat(tasks.find(task.id())).isEmpty();
        assertThat(store.findById(workspace.id())).isEmpty();
    }

    private static CiAutofixRun ciRun(String workspaceId, int index)
    {
        return CiAutofixRun.create(CiAutofixRunId.random(), "run-" + index,
                new CiAutofixRun.Scope(PullRequestRef.of("owner", "project", index + 1), RepoRef.of("owner", "project"), workspaceId, RepoRef.of("owner", "project"),
                        "author", "branch-" + index, "main", "codex", Optional.empty()),
                "a".repeat(40), "a".repeat(40), "b".repeat(40),
                new CiAutofixRun.Authorization(NOW), NOW);
    }

    private <T> List<T> select(String query, Class<T> type)
    {
        return entities.createQuery(query, type).getResultList();
    }

    private long count(Class<?> entity)
    {
        return entities.createQuery("SELECT COUNT(*) FROM " + entity.getSimpleName(), Long.class).getSingleResult();
    }

    @Test
    void databaseRejectsDuplicateSelectedRepositoryId()
    {
        repository.saveAndFlush(WorkspaceEntity.fromDomain(direct("first", 100, 0)));

        assertThatThrownBy(() ->
                repository.saveAndFlush(WorkspaceEntity.fromDomain(direct("second", 100, 1))))
                .isInstanceOf(DataAccessException.class);
    }

    @Test
    void multipleWorkspacesCanShareOneNonUniqueUpstream()
    {
        Workspace first = create(fork("first", 200, 300, 0));
        Workspace second = create(fork("second", 201, 300, 1));

        assertThat(first.upstreamRepositoryId()).contains(300L);
        assertThat(second.upstreamRepositoryId()).contains(300L);
        assertThat(repository.count()).isEqualTo(2);
    }

    private static Workspace direct(String id, long selectedId, int displayOrder)
    {
        RepoRef repository = RepoRef.of("owner", "project");
        return workspace(id, selectedId, repository, Optional.empty(), Optional.empty(), selectedId, repository, Topology.DIRECT, Optional.empty(), displayOrder);
    }

    private static void createLegacyWorkspaceTable()
    {
        try (var connection = DriverManager.getConnection("jdbc:sqlite:" + DATABASE_PATH);
                var statement = connection.createStatement()) {
            statement.execute("""
                    CREATE TABLE workspaces (
                        id INTEGER PRIMARY KEY AUTOINCREMENT,
                        created_at varchar(255) NOT NULL,
                        last_opened_at varchar(255),
                        name varchar(255) NOT NULL,
                        repos TEXT NOT NULL,
                        slug varchar(255) NOT NULL)
                    """);
            statement.execute("""
                    INSERT INTO workspaces (created_at, name, repos, slug)
                    VALUES ('2026-08-01T00:00:00Z', 'Legacy workspace', '[]', 'legacy-workspace')
                    """);
        }
        catch (SQLException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    private static Workspace fork(String id, long selectedId, long upstreamId, int displayOrder)
    {
        RepoRef selected = RepoRef.of("contributor", "project");
        RepoRef upstream = RepoRef.of("upstream", "project");
        return workspace(
                id, selectedId, selected, Optional.of(upstreamId), Optional.of(upstream), upstreamId,
                upstream, Topology.FORK, Optional.of("https://github.com/upstream/project.git"), displayOrder);
    }

    private static Workspace onServer(Workspace workspace, HostingServer server)
    {
        return new Workspace(workspace.id(), workspace.name(), workspace.selectedRepositoryId(), workspace.selectedRepository(), workspace.upstreamRepositoryId(),
                workspace.upstreamRepository(), workspace.monitoredRepositoryId(), workspace.monitoredRepository(), workspace.topology(), workspace.defaultBranch(),
                workspace.originCloneUrl(), workspace.upstreamDefaultBranch(), workspace.upstreamCloneUrl(), workspace.localRepositoryPath(), workspace.lastCodeSyncAt(),
                workspace.lastMetadataSyncAt(), workspace.displayOrder(), workspace.createdAt(), workspace.updatedAt(), server);
    }

    private static Workspace workspace(
            String id,
            long selectedId,
            RepoRef selected,
            Optional<Long> upstreamId,
            Optional<RepoRef> upstream,
            long monitoredId,
            RepoRef monitored,
            Topology topology,
            Optional<String> upstreamCloneUrl,
            int displayOrder)
    {
        return new Workspace(
                id,
                selected.fullName(),
                selectedId,
                selected,
                upstreamId,
                upstream,
                monitoredId,
                monitored,
                topology,
                "main",
                "https://github.com/" + selected.fullName() + ".git",
                upstreamId.map(ignored -> "main"),
                upstreamCloneUrl,
                "/tmp/workspaces/" + id + "/repository",
                Optional.empty(),
                Optional.empty(),
                displayOrder,
                NOW,
                NOW,
                HostingServer.GITHUB_COM);
    }
}
