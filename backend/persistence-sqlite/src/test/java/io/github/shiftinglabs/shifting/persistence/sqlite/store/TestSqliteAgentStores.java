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
import io.github.shiftinglabs.shifting.agent.core.AgentApprovalService;
import io.github.shiftinglabs.shifting.agent.core.AgentAttachmentReference;
import io.github.shiftinglabs.shifting.agent.core.AgentCompletionService;
import io.github.shiftinglabs.shifting.agent.core.AgentConflictException;
import io.github.shiftinglabs.shifting.agent.core.AgentEventOutboxEntry;
import io.github.shiftinglabs.shifting.agent.core.AgentEventPayload;
import io.github.shiftinglabs.shifting.agent.core.AgentInputDelivery;
import io.github.shiftinglabs.shifting.agent.core.AgentMetrics;
import io.github.shiftinglabs.shifting.agent.core.AgentProcessLaunch;
import io.github.shiftinglabs.shifting.agent.core.AgentStorageException;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskDefaults;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskFixtures;
import io.github.shiftinglabs.shifting.agent.core.AgentTurn;
import io.github.shiftinglabs.shifting.agent.core.AgentTurnSettings;
import io.github.shiftinglabs.shifting.agent.core.AutomationLevel;
import io.github.shiftinglabs.shifting.agent.core.BlobRef;
import io.github.shiftinglabs.shifting.agent.core.ChildSummary;
import io.github.shiftinglabs.shifting.agent.core.CleanupState;
import io.github.shiftinglabs.shifting.agent.core.DevelopmentAutomation;
import io.github.shiftinglabs.shifting.agent.core.DevelopmentTurnOrigin;
import io.github.shiftinglabs.shifting.agent.core.EndedTurnUsage;
import io.github.shiftinglabs.shifting.agent.core.EventId;
import io.github.shiftinglabs.shifting.agent.core.InputDeliveryId;
import io.github.shiftinglabs.shifting.agent.core.LaunchOwnerKind;
import io.github.shiftinglabs.shifting.agent.core.QueueAgentInputCommand;
import io.github.shiftinglabs.shifting.agent.core.QueuedAgentInput;
import io.github.shiftinglabs.shifting.agent.core.QueuedInputId;
import io.github.shiftinglabs.shifting.agent.core.RepositoryIdentity;
import io.github.shiftinglabs.shifting.agent.core.StartAgentTurnCommand;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TaskSummary;
import io.github.shiftinglabs.shifting.agent.core.TaskWorktree;
import io.github.shiftinglabs.shifting.agent.core.TitleSource;
import io.github.shiftinglabs.shifting.agent.core.ToolCounters;
import io.github.shiftinglabs.shifting.agent.core.TurnId;
import io.github.shiftinglabs.shifting.agent.core.TurnMemory;
import io.github.shiftinglabs.shifting.agent.core.TurnStart;
import io.github.shiftinglabs.shifting.agent.core.TurnState;
import io.github.shiftinglabs.shifting.agent.core.TurnSubagents;
import io.github.shiftinglabs.shifting.agent.core.WorktreeMutationClaim;
import io.github.shiftinglabs.shifting.agent.core.WorktreeSnapshot;
import io.github.shiftinglabs.shifting.agent.core.impl.AgentMaintenance;
import io.github.shiftinglabs.shifting.agent.core.impl.AgentRuntimeRegistry;
import io.github.shiftinglabs.shifting.agent.core.impl.DefaultAgentEventService;
import io.github.shiftinglabs.shifting.agent.core.impl.DefaultAgentMetricsService;
import io.github.shiftinglabs.shifting.agent.core.impl.DefaultAgentTurnService;
import io.github.shiftinglabs.shifting.agent.core.impl.FakeAgent;
import io.github.shiftinglabs.shifting.agent.core.impl.FileAgentResourceService;
import io.github.shiftinglabs.shifting.agent.core.impl.FileTaskLogStore;
import io.github.shiftinglabs.shifting.agent.core.impl.TestLanes;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.AgentPermissionPolicy;
import io.github.shiftinglabs.shifting.agent.spi.AgentSessionRef;
import io.github.shiftinglabs.shifting.agent.spi.AgentTurnFailureKind;
import io.github.shiftinglabs.shifting.agent.spi.DevelopmentResultReport;
import io.github.shiftinglabs.shifting.agent.spi.ProviderTurnRef;
import io.github.shiftinglabs.shifting.core.domain.Activity;
import io.github.shiftinglabs.shifting.core.domain.DecisionEvent;
import io.github.shiftinglabs.shifting.core.domain.PullRequestRef;
import io.github.shiftinglabs.shifting.core.domain.PullRequestStep;
import io.github.shiftinglabs.shifting.core.domain.PullRequestTask;
import io.github.shiftinglabs.shifting.core.domain.StepAction;
import io.github.shiftinglabs.shifting.core.domain.WorkLink;
import io.github.shiftinglabs.shifting.core.domain.WorkRef;
import io.github.shiftinglabs.shifting.core.memory.Memory;
import io.github.shiftinglabs.shifting.core.memory.MemorySource;
import io.github.shiftinglabs.shifting.core.review.AgentReview;
import io.github.shiftinglabs.shifting.core.review.LocalRun;
import io.github.shiftinglabs.shifting.persistence.sqlite.NativeSql;
import io.github.shiftinglabs.shifting.persistence.sqlite.entity.ActivityEntity;
import io.github.shiftinglabs.shifting.persistence.sqlite.entity.DecisionEventEntity;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Tuple;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.Iterables.getOnlyElement;
import static io.github.shiftinglabs.shifting.agent.core.AgentEventOutboxEntry.pendingLifecycle;
import static io.github.shiftinglabs.shifting.agent.core.AgentEventSource.root;
import static io.github.shiftinglabs.shifting.agent.core.AgentTaskFixtures.created;
import static io.github.shiftinglabs.shifting.agent.core.SentWords.typed;
import static java.util.stream.Collectors.joining;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.assertj.core.api.InstanceOfAssertFactories.STRING;
import static org.mockito.Mockito.mock;

class TestSqliteAgentStores
        extends AbstractTestSqliteStore
{
    @Autowired
    private SqliteAgentTaskStore taskStore;

    @Autowired
    private SqlitePullRequestTaskStore pullRequestTasks;

    @Autowired
    private SqliteWorkLinkStore links;

    @Autowired
    private SqliteDecisionEventStore decisionEvents;

    @Autowired
    private SqlitePullRequestStepStore steps;

    @Autowired
    private SqliteMemoryStore memories;

    @Autowired
    private SqliteAgentTurnStore turnStore;

    @Autowired
    private SqliteQueuedInputStore queueStore;

    @Autowired
    private SqliteSteerDeliveryStore steerStore;

    @Autowired
    private SqliteAgentEventOutboxStore outboxStore;

    @Autowired
    private SqliteAgentProcessLaunchStore launchStore;

    @Autowired
    private SqliteAgentUnitOfWork unitOfWork;

    @Autowired
    private EntityManager entityManager;

    @TempDir
    private Path runtimeDirectory;

    @DynamicPropertySource
    static void configureDatabase(DynamicPropertyRegistry registry)
    {
        // Match production startup: create fresh tables and their unique indexes through schema update.
        registerSqliteProperties(registry, newDatabaseUrl("shifting-agent-store-") + "?foreign_keys=ON", "update");
    }

    @Test
    void roundTripsTaskSummarySessionMetricsAndCleanupFacts()
    {
        Instant now = Instant.parse("2026-08-16T00:00:00Z");
        // A sum of turn costs with more digits than the REAL cost column keeps.
        AgentMetrics metrics = new AgentMetrics(10, 2, 5, Optional.of(new BigDecimal("24.44559499999999")), Duration.ofSeconds(3), new ToolCounters(4, 2, 1));
        TaskId taskId = TaskId.random();
        TaskWorktree worktree = new TaskWorktree(
                taskId,
                "workspace-a",
                new RepositoryIdentity("shifting", "sample"),
                Path.of("/tmp/shifting-worktrees").resolve(taskId.toString()),
                "shifting/task/" + taskId,
                "0123456789012345678901234567890123456789");
        // Ignored build output leaves a completed worktree dirty without uncommitted work.
        WorktreeSnapshot snapshot = new WorktreeSnapshot(worktree, "1123456789012345678901234567890123456789", true, false, false);
        TaskSummary summary = new TaskSummary("finished", Optional.of(snapshot), metrics, Optional.of("reviewed"), ImmutableList.of(
                new ChildSummary("child", Optional.of("parent"), "Review", Optional.of("Check changes"), ChildSummary.Outcome.COMPLETED,
                        Optional.of("All checked"), Optional.of(now), Optional.of(now.plusSeconds(1))),
                new ChildSummary("other", Optional.empty(), "Explore", Optional.empty(), ChildSummary.Outcome.UNKNOWN,
                        Optional.empty(), Optional.empty(), Optional.empty())));
        AgentTask task = created(
                        taskId,
                        true,
                        "Agent task",
                        TitleSource.USER,
                        AgentLaneId.CODEX_CLI,
                        worktree,
                        AgentTaskDefaults.forPermission(AgentPermissionPolicy.AUTO).withMcpServerIds(ImmutableList.of("server-b", "server-a")),
                        now)
                .withSessionReference(new AgentSessionRef(AgentLaneId.CODEX_CLI, 1, "session-1"), now.plusSeconds(3))
                .complete(summary, now.plusSeconds(5), now.plus(Duration.ofDays(7)));

        taskStore.insert(task);
        entityManager.clear();

        assertThat(taskStore.find(task.id())).contains(task);
        Instant cleanupNow = now.plus(Duration.ofDays(8));
        assertThat(taskStore.listCleanupDue(cleanupNow, cleanupNow, 10)).containsExactly(task);
        assertThat(taskStore.listLive()).isEmpty();
        assertThat(taskStore.listPendingWorktreeCleanup(AgentPermissionPolicy.AUTO, now.plusSeconds(5))).containsExactly(task);

        AgentTask removed = taskStore.update(task.withWorktreeRemovedAt(now.plusSeconds(6)));

        assertThat(taskStore.find(task.id())).contains(removed);
        assertThat(removed.worktreeRemovedAt()).contains(now.plusSeconds(6));
        assertThat(taskStore.listPendingWorktreeCleanup(AgentPermissionPolicy.AUTO, now.plusSeconds(6))).isEmpty();
    }

    @Test
    void taskAndTurnMetricsKeepExistingColumnsAndDefaultMissingCounters()
    {
        Instant now = Instant.parse("2026-08-16T00:00:00Z");
        AgentMetrics metrics = new AgentMetrics(10, 2, 5, Optional.of(new BigDecimal("0.1873740")), Duration.ofMillis(3123), new ToolCounters(4, 2, 1));
        AgentTask task = newTask(now).withMetrics(metrics, now);
        taskStore.insert(task);
        AgentTurn turn = AgentTurn.accepted(TurnId.random(), task.id(), "metrics", turnSettings(), now).withMetrics(metrics);
        turnStore.insert(turn);
        entityManager.clear();
        assertThat(taskStore.find(task.id()).orElseThrow().metrics()).isEqualTo(metrics);
        assertThat(turnStore.find(turn.id()).orElseThrow().metrics()).isEqualTo(metrics);
        ImmutableMap.of("agent_task", "AgentTaskEntity", "agent_turn", "AgentTurnEntity").forEach((table, entity) -> {
            Tuple row = getOnlyElement(NativeSql.list(entityManager,
                    "SELECT input_tokens, cached_input_tokens, output_tokens, elapsed_millis, tool_calls, explore_actions, context_compactions FROM " + table, Tuple.class));
            assertThat(row.toArray()).containsExactly(10L, 2L, 5L, 3123L, 4L, 2L, 1L);
            entityManager.createQuery("update " + entity + " t set t.metrics.toolCalls = null, t.metrics.exploreActions = null, t.metrics.contextCompactions = null")
                    .executeUpdate();
        });
        entityManager.clear();
        AgentMetrics legacy = new AgentMetrics(10, 2, 5, metrics.cost(), metrics.elapsed());
        assertThat(taskStore.find(task.id()).orElseThrow().metrics()).isEqualTo(legacy);
        assertThat(turnStore.find(turn.id()).orElseThrow().metrics()).isEqualTo(legacy);
    }

    @Test
    void countsOnlyTheTurnsSomeoneAskedFor()
    {
        Instant now = Instant.parse("2026-08-16T00:00:00Z");
        AgentTask task = newTask(now);
        taskStore.insert(task);
        AgentTurn asked = finished(AgentTurn.accepted(TurnId.random(), task.id(), "first", turnSettings(), now), now);
        turnStore.insert(asked);
        turnStore.insert(finished(AgentTurn.accepted(TurnId.random(), task.id(), "second", turnSettings(), now.plusSeconds(1)), now.plusSeconds(1)));
        for (DevelopmentTurnOrigin.Kind kind : ImmutableList.of(DevelopmentTurnOrigin.Kind.AUTO_COMMIT, DevelopmentTurnOrigin.Kind.REFINE_SUMMARY,
                DevelopmentTurnOrigin.Kind.PRIVACY_REPAIR)) {
            turnStore.insert(finished(AgentTurn.accepted(TurnId.random(), task.id(), kind.name(), turnSettings(), now.plusSeconds(2))
                    .withDevelopmentOrigin(new DevelopmentTurnOrigin(kind, asked.id())), now.plusSeconds(2)));
        }
        assertThat(turnStore.countRequested(task.id())).isEqualTo(2);
        assertThat(turnStore.countRequested(TaskId.random())).isZero();
    }

    @Test
    void listsWhatTurnsThatEndedSinceATimeUsed()
    {
        Instant now = Instant.parse("2026-08-16T00:00:00Z");
        AgentTask task = newTask(now);
        taskStore.insert(task);
        AgentMetrics metrics = new AgentMetrics(10, 4, 5, Optional.empty(), Duration.ofSeconds(3));
        turnStore.insert(finished(AgentTurn.accepted(TurnId.random(), task.id(), "before", turnSettings(), now.minusSeconds(60)), now.minusSeconds(1)));
        turnStore.insert(AgentTurn.accepted(TurnId.random(), task.id(), "ended", turnSettings(), now).markDeliveryStarted(now)
                .running(new ProviderTurnRef("ref"), Optional.of("model")).finish(TurnState.COMPLETED, metrics, Optional.empty(), now.plusMillis(1)));
        turnStore.insert(AgentTurn.accepted(TurnId.random(), task.id(), "running", turnSettings(), now.plusSeconds(1)));
        // No reported model: the turn counts under the one it asked for.
        turnStore.insert(finished(AgentTurn.accepted(TurnId.random(), task.id(), "unreported", turnSettings(), now.plusSeconds(2)), now.plusSeconds(3)));

        assertThat(turnStore.endedSince(now)).containsExactlyInAnyOrder(new EndedTurnUsage(now.plusMillis(1), Optional.of("model"), 15),
                new EndedTurnUsage(now.plusSeconds(3), Optional.of("model"), 0));
    }

    private static AgentTurn finished(AgentTurn turn, Instant at)
    {
        return turn.markDeliveryStarted(at).running(new ProviderTurnRef(at.toString()), Optional.empty()).finish(TurnState.COMPLETED, AgentMetrics.empty(), Optional.empty(), at);
    }

    @Test
    void backsOffFailedWorktreeCleanupSoAnotherTaskCanProgress()
    {
        Instant now = Instant.parse("2026-08-16T00:00:00Z");
        AgentTask oldest = managedTask(now).fail("failed", now.plusSeconds(1), now.plus(Duration.ofDays(7)));
        AgentTask newer = managedTask(now).fail("failed", now.plusSeconds(2), now.plus(Duration.ofDays(7)));
        taskStore.insert(oldest);
        taskStore.insert(newer);

        assertThat(taskStore.listPendingWorktreeCleanup(AgentPermissionPolicy.AUTO, now.plusSeconds(9)))
                .containsExactly(oldest, newer);

        taskStore.update(oldest.withWorktreeCleanupAttemptAt(now.plusSeconds(10)));

        assertThat(taskStore.listPendingWorktreeCleanup(AgentPermissionPolicy.AUTO, now.plusSeconds(9)))
                .containsExactly(newer);
    }

    @Test
    void backsOffFailedRetentionCleanupSoAnotherDueTaskCanProgressWithABoundedBatch()
    {
        Instant now = Instant.parse("2026-08-24T00:00:00Z");
        Instant terminalAt = now.minus(Duration.ofDays(8));
        AgentTask retryPending = managedTask(terminalAt.minusSeconds(1))
                .fail("failed", terminalAt, terminalAt.plus(Duration.ofDays(7)))
                .withCleanupState(CleanupState.RETRY_PENDING, Optional.of("still dirty"), now.minusSeconds(30));
        AgentTask due = managedTask(terminalAt)
                .fail("failed", terminalAt.plusSeconds(1), terminalAt.plus(Duration.ofDays(7)).plusSeconds(1));
        taskStore.insert(retryPending);
        taskStore.insert(due);

        assertThat(taskStore.listCleanupDue(now, now.minus(Duration.ofMinutes(1)), 1)).containsExactly(due);
        assertThat(taskStore.listCleanupDue(now.plus(Duration.ofMinutes(1)), now, 2)).containsExactly(due, retryPending);
    }

    @Test
    void keepsWorkflowWorktreeOutOfGenericRetentionUntilWorkflowCleanupFinishes()
    {
        Instant now = Instant.parse("2026-08-24T00:00:00Z");
        Instant terminalAt = now.minus(Duration.ofDays(8));
        AgentTask workflowTask = managedTask(terminalAt, AgentPermissionPolicy.CI_AUTOFIX)
                .fail("workflow finished", terminalAt, terminalAt.plus(Duration.ofDays(7)));
        taskStore.insert(workflowTask);

        assertThat(taskStore.listCleanupDue(now, now, 10)).isEmpty();

        AgentTask worktreeRemoved = taskStore.update(workflowTask.withWorktreeRemovedAt(now.plusSeconds(1)));

        assertThat(taskStore.listCleanupDue(now.plusSeconds(1), now.plusSeconds(1), 10))
                .containsExactly(worktreeRemoved);
    }

    @Test
    void keepsLegacyWorkflowTaskWithoutManagedWorktreeEligibleForRetention()
    {
        Instant now = Instant.parse("2026-08-24T00:00:00Z");
        Instant terminalAt = now.minus(Duration.ofDays(8));
        AgentTask legacy = created(
                        TaskId.random(),
                        Optional.empty(),
                        false,
                        "Legacy workflow task",
                        AgentLaneId.CODEX_CLI,
                        new RepositoryIdentity("shifting", "sample"),
                        Path.of("/tmp/shifting-legacy-workflow"),
                        AgentPermissionPolicy.CI_AUTOFIX,
                        terminalAt)
                .fail("legacy workflow finished", terminalAt, terminalAt.plus(Duration.ofDays(7)));
        taskStore.insert(legacy);

        assertThat(taskStore.listCleanupDue(now, now, 10)).containsExactly(legacy);
    }

    @Test
    void enforcesOptimisticTaskUpdates()
    {
        Instant now = Instant.parse("2026-08-16T00:00:00Z");
        AgentTask original = newTask(now);
        taskStore.insert(original);

        AgentTask updated = taskStore.update(original.withMetrics(AgentMetrics.empty(), now.plusSeconds(1)));

        assertThat(updated.version()).isEqualTo(1);
        assertThat(taskStore.find(original.id())).contains(updated);
        assertThatThrownBy(() -> taskStore.update(original.withMetrics(AgentMetrics.empty(), now.plusSeconds(2))))
                .isInstanceOf(AgentConflictException.class)
                .hasMessageContaining("version changed");
    }

    @Test
    void aTaskThatWasGivenSomethingPrivateKeepsThatMark()
    {
        Instant now = Instant.parse("2026-08-16T00:00:00Z");
        AgentTask original = newTask(now);
        taskStore.insert(original);
        assertThat(taskStore.markedPrivate(original.id())).isFalse();

        taskStore.markPrivate(original.id());
        // The task's own next write neither fails nor takes the mark away.
        taskStore.update(original.withMetrics(AgentMetrics.empty(), now.plusSeconds(1)));
        entityManager.flush();
        entityManager.clear();
        assertThat(taskStore.markedPrivate(original.id())).isTrue();
    }

    @Test
    void roundTripsWorktreeMutationClaim()
    {
        Instant now = Instant.parse("2026-08-16T00:00:00Z");
        AgentTask original = managedTask(now);
        WorktreeMutationClaim claim = WorktreeMutationClaim.turn(TurnId.random(), now.plusSeconds(1));
        taskStore.insert(original.claimWorktreeMutation(claim, now.plusSeconds(1)));
        entityManager.clear();

        assertThat(taskStore.find(original.id()).orElseThrow().worktreeMutationClaim()).contains(claim);
    }

    @Test
    void optimisticTaskRowAdmitsOnlyOneConcurrentSendOrCompletionClaim()
    {
        Instant now = Instant.parse("2026-08-16T00:00:00Z");
        AgentTask original = managedTask(now);
        taskStore.insert(original);
        AgentTask observedBySend = taskStore.find(original.id()).orElseThrow();
        AgentTask observedByCompletion = taskStore.find(original.id()).orElseThrow();
        WorktreeMutationClaim turnClaim = WorktreeMutationClaim.turn(TurnId.random(), now.plusSeconds(1));
        WorktreeMutationClaim completionClaim = new WorktreeMutationClaim(WorktreeMutationClaim.Kind.COMPLETION, UUID.randomUUID().toString(), now.plusSeconds(1));

        taskStore.update(observedBySend.claimWorktreeMutation(turnClaim, now.plusSeconds(1)));

        assertThatThrownBy(() -> taskStore.update(observedByCompletion.claimWorktreeMutation(completionClaim, now.plusSeconds(1))))
                .isInstanceOf(AgentConflictException.class)
                .hasMessageContaining("version changed");
        assertThat(taskStore.find(original.id()).orElseThrow().worktreeMutationClaim()).contains(turnClaim);
    }

    @Test
    void readsLegacySummaryWithoutInventingManagedWorktreeFacts()
    {
        Instant now = Instant.parse("2026-08-16T00:00:00Z");
        TaskSummary summary = new TaskSummary("finished", Optional.empty(), AgentMetrics.empty(), Optional.empty(), ImmutableList.of());
        AgentTask task = newTask(now).complete(summary, now.plusSeconds(1), now.plus(Duration.ofDays(7)));
        taskStore.insert(task);
        entityManager.clear();

        assertThat(taskStore.find(task.id()).orElseThrow().summary().orElseThrow().worktree()).isEmpty();
    }

    @Test
    void rejectsDuplicateTaskIdentifierInsteadOfMerging()
    {
        AgentTask task = newTask(Instant.parse("2026-08-16T00:00:00Z"));
        taskStore.insert(task);

        assertThatThrownBy(() -> taskStore.insert(task))
                .isInstanceOf(AgentConflictException.class);
    }

    @Test
    void listsOnlyInteractiveTasksInTheRequestedWorkspace()
    {
        Instant now = Instant.parse("2026-08-16T00:00:00Z");
        AgentTask expected = newTask(now, Optional.of("workspace-a"), true);
        AgentTask otherWorkspace = newTask(now.plusSeconds(1), Optional.of("workspace-b"), true);
        AgentTask internal = newTask(now.plusSeconds(2), Optional.of("workspace-a"), false).withArchived(true, now.plusSeconds(3));
        taskStore.insert(expected);
        taskStore.insert(otherWorkspace);
        taskStore.insert(internal);

        assertThat(taskStore.listRecentInteractive("workspace-a", 10)).containsExactly(expected);
        assertThat(taskStore.listByWorkspace("workspace-a")).containsExactly(expected, internal);
        assertThat(taskStore.listByWorkspace("workspace-b")).containsExactly(otherWorkspace);
    }

    @Test
    void findsTheInteractiveTasksThatWereMadeOnABranch()
    {
        Instant now = Instant.parse("2026-08-16T00:00:00Z");
        TaskId id = TaskId.random();
        TaskWorktree worktree = new TaskWorktree(id, "workspace-a", new RepositoryIdentity("owner", "repo"), Path.of("/managed/worktrees", id.toString()),
                "ana/shifting/raise-limit", "a".repeat(40));
        AgentTaskDefaults defaults = AgentTaskDefaults.forPermission(AgentPermissionPolicy.AUTO);
        taskStore.insert(created(id, true, "Raise the limit", TitleSource.USER, AgentLaneId.CODEX_CLI, worktree, defaults, now));
        // A repair that shares the worktree is the task's own work, not a task of the pull request beside it.
        taskStore.insert(created(TaskId.random(), false, "Repair", TitleSource.USER, AgentLaneId.CODEX_CLI, worktree, defaults, now));

        assertThat(taskStore.findIdsByGeneratedBranch("workspace-a", "ana/shifting/raise-limit")).containsExactly(id.toString());
        assertThat(taskStore.findIdsByGeneratedBranch("workspace-b", "ana/shifting/raise-limit")).isEmpty();
        assertThat(taskStore.findIdsByGeneratedBranch("workspace-a", "main")).isEmpty();
    }

    @Test
    void readsLegacyNullOwnershipAsInternal()
    {
        AgentTask task = newTask(Instant.parse("2026-08-16T00:00:00Z"));
        taskStore.insert(task);
        entityManager.createQuery("update AgentTaskEntity t set t.workspaceId = null, t.interactive = null where t.id = :id")
                .setParameter("id", task.id().toString()).executeUpdate();
        entityManager.clear();

        AgentTask restored = taskStore.find(task.id()).orElseThrow();
        assertThat(restored.workspaceId()).isEmpty();
        assertThat(restored.interactive()).isFalse();
        assertThat(restored.taskWorktree()).isEmpty();
        assertThat(taskStore.listRecentInteractive("workspace-a", 10)).isEmpty();
    }

    @Test
    void roundTripsManagedTaskWorktreeFacts()
    {
        Instant now = Instant.parse("2026-08-16T00:00:00Z");
        TaskId taskId = TaskId.random();
        RepositoryIdentity repository = new RepositoryIdentity("shifting", "sample");
        TaskWorktree worktree = new TaskWorktree(
                taskId,
                "workspace-a",
                repository,
                Path.of("/tmp/shifting-worktrees").resolve(taskId.toString()),
                "shifting/task/" + taskId,
                "0123456789abcdef0123456789abcdef01234567");
        AgentTask task = AgentTask.created(
                taskId,
                true,
                Optional.of("creation-fingerprint"),
                "Managed agent task",
                TitleSource.USER,
                AgentLaneId.CODEX_CLI,
                worktree,
                AgentTaskDefaults.forPermission(AgentPermissionPolicy.AUTO),
                now);

        taskStore.insert(task);
        entityManager.clear();

        AgentTask restored = taskStore.find(taskId).orElseThrow();
        assertThat(restored.creationFingerprint()).contains("creation-fingerprint");
        assertThat(restored.taskWorktree()).contains(worktree);
        AgentTask reviewer = created(TaskId.random(), false, "Shared reviewer", TitleSource.USER, task.laneId(), worktree, task.defaults(), now);
        taskStore.insert(reviewer);
        entityManager.clear();
        AgentTask restoredReviewer = taskStore.require(reviewer.id());
        assertThat(restoredReviewer.taskWorktree()).contains(worktree);
        assertThat(restoredReviewer.ownsWorktree()).isFalse();
        assertThat(restoredReviewer.worktree()).isEqualTo(task.worktree());
    }

    @Test
    void readsLegacyNullTaskDefaultsAndTurnSnapshot()
    {
        Instant now = Instant.parse("2026-08-16T00:00:00Z");
        AgentTask task = newTask(now);
        taskStore.insert(task);
        AgentTurn turn = AgentTurn.accepted(TurnId.random(), task.id(), "request-1", turnSettings(), now);
        turnStore.insert(turn);
        entityManager.createQuery("update AgentTaskEntity t set t.defaultModel = null, t.defaultEffort = null where t.id = :id")
                .setParameter("id", task.id().toString()).executeUpdate();
        entityManager.createQuery("""
                update AgentTurnEntity t
                set t.settings.requestedModel = null, t.settings.effort = null, t.settings.permissionPolicy = null,
                    t.settings.maximumRuntimeMillis = null, t.settings.attachmentsJson = null,
                    t.knownUnsent = null
                where t.id = :id
                """).setParameter("id", turn.id().toString()).executeUpdate();
        entityManager.clear();

        assertThat(taskStore.find(task.id()).orElseThrow().defaults())
                .isEqualTo(AgentTaskDefaults.forPermission(AgentPermissionPolicy.AUTO));
        assertThat(turnStore.find(turn.id()).orElseThrow()).satisfies(restored -> {
            assertThat(restored.settings()).isEmpty();
            assertThat(restored.knownUnsent()).isFalse();
        });
    }

    @Test
    void readsLegacyProviderModelWithoutTurnSettings()
    {
        Instant now = Instant.parse("2026-08-16T00:00:00Z");
        AgentTask task = newTask(now);
        taskStore.insert(task);
        AgentTurn turn = AgentTurn.accepted(TurnId.random(), task.id(), "request-1", turnSettings(), now)
                .markDeliveryStarted(now.plusSeconds(1))
                .running(new ProviderTurnRef("provider-turn-1"), Optional.of("model"));
        turnStore.insert(turn);
        entityManager.createQuery("""
                update AgentTurnEntity t
                set t.settings.requestedModel = null, t.settings.effort = null, t.settings.permissionPolicy = null,
                    t.settings.maximumRuntimeMillis = null, t.settings.attachmentsJson = null
                where t.id = :id
                """).setParameter("id", turn.id().toString()).executeUpdate();
        entityManager.clear();

        AgentTurn restored = turnStore.find(turn.id()).orElseThrow();
        assertThat(restored.model()).contains("model");
        assertThat(restored.settings()).isEmpty();
    }

    @Test
    void roundTripsRequestedTurnSettings()
    {
        Instant now = Instant.parse("2026-08-16T00:00:00Z");
        AgentTask task = newTask(now).withDefaults(new AgentTaskDefaults(Optional.of("model"), Optional.of("high"), AgentPermissionPolicy.AUTO, Optional.of("priority"))
                .withLaneId(AgentLaneId.CLAUDE_CLI), now);
        taskStore.insert(task);
        AgentTurn turn = AgentTurn.accepted(TurnId.random(), task.id(), "request-1", turnSettings().withLaneId(AgentLaneId.CODEX_CLI), now);
        turnStore.insert(turn);
        entityManager.clear();

        assertThat(turnStore.find(turn.id())).contains(turn);
        assertThat(taskStore.find(task.id()).orElseThrow().defaults().serviceTier()).contains("priority");
        assertThat(taskStore.find(task.id()).orElseThrow().defaults().laneId()).contains(AgentLaneId.CLAUDE_CLI);
    }

    @ParameterizedTest
    @EnumSource(DevelopmentTurnOrigin.Kind.class)
    void retainsUnfinishedContinuationAndTrustedTurnOriginAcrossReload(DevelopmentTurnOrigin.Kind kind)
    {
        assertThat(NativeSql.list(entityManager, "SELECT dflt_value FROM pragma_table_info('agent_task') WHERE name = 'development_continuation_unfinished'", String.class))
                .containsExactly("false");
        Instant now = Instant.parse("2026-08-16T00:00:00Z");
        AgentTask task = newTask(now).withDevelopmentContinuation(true, now);
        taskStore.insert(task);
        DevelopmentTurnOrigin origin = new DevelopmentTurnOrigin(kind, TurnId.random());
        AgentTurn turn = AgentTurn.accepted(TurnId.random(), task.id(), "generated-turn",
                        new AgentTurnSettings(
                                Optional.of("model"), Optional.empty(), AgentPermissionPolicy.AUTO, Duration.ofMinutes(5), ImmutableList.of(), Optional.empty(),
                                Optional.empty()), now)
                .withDevelopmentOrigin(origin);
        turnStore.insert(turn);
        entityManager.clear();
        assertThat(turnStore.find(turn.id())).contains(turn);

        AgentTurn completed = turnStore.update(turn.markDeliveryStarted(now.plusSeconds(1))
                .running(new ProviderTurnRef("generated-native-turn"), Optional.of("model"))
                .withDevelopmentResult(new DevelopmentResultReport(true, Optional.empty()))
                .finish(TurnState.COMPLETED, AgentMetrics.empty(), Optional.empty(), now.plusSeconds(2)));
        entityManager.clear();

        AgentTask restored = taskStore.find(task.id()).orElseThrow();
        assertThat(restored.developmentContinuationUnfinished()).isTrue();
        assertThat(restored.withDefaults(restored.defaults(), now.plusSeconds(3)).developmentContinuationUnfinished()).isTrue();
        assertThat(turnStore.find(turn.id())).contains(completed);
        taskStore.update(restored.withSettledDevelopmentContinuation(true, now.plusSeconds(4)));
        entityManager.clear();
        AgentTask lost = taskStore.find(task.id()).orElseThrow();
        assertThat(lost.developmentContinuationUnfinished()).isFalse();
        assertThat(lost.developmentDeliveryPending()).isTrue();
        // The next turn's launch clears only the continuation marker.
        AgentTask launched = taskStore.update(lost.withDevelopmentContinuation(true, now.plusSeconds(5)).withDevelopmentContinuation(false, now.plusSeconds(6)));
        assertThat(launched.developmentDeliveryPending()).isTrue();
        taskStore.update(launched.withSettledDevelopmentContinuation(false, now.plusSeconds(7)));
        entityManager.clear();
        assertThat(taskStore.find(task.id()).orElseThrow().developmentDeliveryPending()).isFalse();
    }

    @Test
    void ignoresStoredDeveloperReviewModeAndPreservesSessionAndInputSettings()
    {
        Instant now = Instant.parse("2026-08-16T00:00:00Z");
        AgentTask task = newTask(now, Optional.of("workspace-a"), true)
                .withSessionReference(new AgentSessionRef(AgentLaneId.CODEX_CLI, 3, "existing-developer-session"), now);
        NativeSql.update(entityManager, "ALTER TABLE agent_task ADD COLUMN local_review_head varchar(255)");
        taskStore.insert(task);
        AgentTurnSettings settings = new AgentTurnSettings(Optional.of("model"), Optional.empty(), AgentPermissionPolicy.AUTO,
                Duration.ZERO, ImmutableList.of(), Optional.empty(), Optional.of(DevelopmentAutomation.LOCAL_ONLY));
        NativeSql.update(entityManager, "UPDATE agent_task SET local_review_head = ? WHERE id = ?", "a".repeat(40), task.id().toString());
        AgentTurn turn = AgentTurn.accepted(TurnId.random(), task.id(), "private-review", settings, now);
        turnStore.insert(turn);
        QueuedAgentInput queued = QueuedAgentInput.queued(QueuedInputId.random(), task.id(), 1, "private-review-next",
                new BlobRef("queue/input", "text/plain", 5), typed("later"), settings, now);
        queueStore.insert(queued);
        entityManager.clear();

        AgentTask restored = taskStore.find(task.id()).orElseThrow();
        assertThat(restored.interactive()).isTrue();
        assertThat(restored.permissionPolicy()).isEqualTo(AgentPermissionPolicy.AUTO);
        assertThat(restored.sessionReference()).isEqualTo(task.sessionReference());
        assertThat(restored.taskWorktree()).isEqualTo(task.taskWorktree());
        assertThat(turnStore.find(turn.id()).orElseThrow().settings()).contains(settings);
        assertThat(queueStore.find(queued.id()).orElseThrow().settings()).isEqualTo(settings);
        taskStore.update(restored.withDefaults(restored.defaults(), now.plusSeconds(2)));
        entityManager.clear();
        assertThat(taskStore.find(task.id()).orElseThrow().sessionReference()).isEqualTo(task.sessionReference());
        assertThat(NativeSql.list(entityManager, "SELECT local_review_head FROM agent_task WHERE id = ?", String.class, task.id().toString())).containsExactly("a".repeat(40));
    }

    @Test
    void persistsBoundedSubagentFactsAndRestartUnknownWithoutHistory()
    {
        Instant now = Instant.parse("2026-08-16T00:00:00Z");
        AgentTask task = newTask(now);
        taskStore.insert(task);
        AgentTurn turn = AgentTurn.accepted(TurnId.random(), task.id(), "children", turnSettings(), now);
        turnStore.insert(turn);
        entityManager.clear();
        assertThat(turnStore.find(turn.id()).orElseThrow().subagents()).isEmpty();
        TurnSubagents snapshot = new TurnSubagents(ImmutableList.of(
                new TurnSubagents.Child("reviewer", Optional.empty(), "Review", TurnSubagents.State.RUNNING, now),
                new TurnSubagents.Child("checks", Optional.of("reviewer"), "Check", TurnSubagents.State.COMPLETED, now)), true);
        AgentTurn updated = turnStore.update(turn.withSubagents(snapshot));
        entityManager.clear();
        assertThat(turnStore.find(turn.id()).orElseThrow().subagents()).contains(snapshot);
        turnStore.update(updated.finish(TurnState.INTERRUPTED, AgentMetrics.empty(), Optional.of(AgentTurn.RESTART_REASON), now.plusSeconds(1)));
        entityManager.clear();
        assertThat(turnStore.find(turn.id()).orElseThrow().subagents()).contains(snapshot.finish(now.plusSeconds(1)));
        entityManager.createQuery("update AgentTurnEntity t set t.subagentsJson = :json where t.id = :id")
                .setParameter("json", "{\"children\":[],\"truncated\":false,\"unknown\":true}").setParameter("id", turn.id().toString()).executeUpdate();
        entityManager.clear();
        assertThatThrownBy(() -> turnStore.find(turn.id())).isInstanceOf(AgentStorageException.class);
    }

    @Test
    void persistsTurnPlanSnapshotsIncludingExplicitClearAndPreservesThemThroughCompletion()
    {
        Instant now = Instant.parse("2026-08-16T00:00:00Z");
        AgentTask task = newTask(now);
        taskStore.insert(task);
        AgentTurnSettings settings = new AgentTurnSettings(
                Optional.of("model"), Optional.empty(), AgentPermissionPolicy.AUTO, Duration.ofMinutes(5), ImmutableList.of(), Optional.empty(), Optional.empty());
        AgentTurn turn = AgentTurn.accepted(TurnId.random(), task.id(), "plan", settings, now);
        turnStore.insert(turn);
        entityManager.clear();
        assertThat(turnStore.find(turn.id()).orElseThrow().plan()).isEmpty();
        assertThat(turnStore.find(turn.id()).orElseThrow().guidelines()).isEmpty();
        assertThat(turnStore.find(turn.id()).orElseThrow().memories()).isEmpty();
        assertThat(turnStore.find(turn.id()).orElseThrow().start()).isEmpty();

        TurnStart start = new TurnStart(ImmutableList.of(new WorkRef(WorkRef.TICKET, "DEMO-7", "Uploads fail over 10 MB", "In progress · 6 comments", "",
                Optional.of("https://demo.atlassian.net/browse/DEMO-7"), Optional.empty())), ImmutableList.of(), 81, ImmutableList.of(),
                ImmutableList.of(WorkRef.of(WorkRef.TICKET, "DEMO-9", "")), false);
        List<AgentEventPayload.PlanItem> items = ImmutableList.of(new AgentEventPayload.PlanItem("Verify", AgentEventPayload.PlanItemState.IN_PROGRESS));
        AgentTurn running = turnStore.update(turnStore.find(turn.id()).orElseThrow().markDeliveryStarted(now)
                .withReference(ImmutableList.of("CONTRIBUTING.md"), ImmutableList.of(new TurnMemory("m12", "Document every new table property."))).withStart(Optional.of(start))
                .running(new ProviderTurnRef("provider-plan"), Optional.of("model")).withPlan(items));
        entityManager.clear();
        assertThat(turnStore.find(turn.id()).orElseThrow().plan()).contains(items);
        // The guideline files and memories that went with the input stay with the turn through later updates.
        assertThat(turnStore.find(turn.id()).orElseThrow().guidelines()).containsExactly("CONTRIBUTING.md");
        assertThat(turnStore.find(turn.id()).orElseThrow().memories()).containsExactly(new TurnMemory("m12", "Document every new table property."));
        assertThat(turnStore.find(turn.id()).orElseThrow().start()).contains(start);
        AgentTurn cleared = turnStore.update(running.withPlan(ImmutableList.of()));
        entityManager.clear();
        assertThat(turnStore.find(turn.id()).orElseThrow().plan()).contains(ImmutableList.of());
        turnStore.update(cleared.withPlan(items).finish(TurnState.COMPLETED, AgentMetrics.empty(), Optional.empty(), now.plusSeconds(1)));
        entityManager.clear();
        assertThat(turnStore.find(turn.id()).orElseThrow().plan()).contains(items);
        assertThat(turnStore.find(turn.id()).orElseThrow().withVersion(99).plan()).contains(items);
    }

    @Test
    void retainsAutomationSnapshotsAndReadinessIndependentlyOfFutureDefaults()
    {
        Instant now = Instant.parse("2026-08-16T00:00:00Z");
        DevelopmentAutomation selected = new DevelopmentAutomation(false, AutomationLevel.CI_FIX, Optional.of(AgentLaneId.CLAUDE_CLI));
        AgentTask original = newTask(now);
        AgentTask task = original.withDefaults(original.defaults().withDevelopmentAutomation(selected), now);
        taskStore.insert(task);
        AgentTurnSettings settings = new AgentTurnSettings(
                Optional.of("model"), Optional.of("high"), AgentPermissionPolicy.AUTO, Duration.ofMinutes(5),
                ImmutableList.of(), Optional.of("fast"), Optional.of(selected), false, Optional.of(AgentLaneId.CLAUDE_CLI));
        DevelopmentResultReport question = new DevelopmentResultReport(false, Optional.of("Which implementation should I use?"));
        AgentTurn turn = AgentTurn.accepted(TurnId.random(), task.id(), "automation-1", settings, now)
                .markDeliveryStarted(now.plusSeconds(1))
                .running(new ProviderTurnRef("provider-automation"), Optional.of("model"))
                .withDevelopmentResult(question)
                .finish(TurnState.COMPLETED, AgentMetrics.empty(), Optional.empty(), now.plusSeconds(2));
        turnStore.insert(turn);
        QueuedAgentInput queued = QueuedAgentInput.queued(
                QueuedInputId.random(), task.id(), 1, "automation-queue", new BlobRef("queue/input", "text/plain", 5), typed("later"), settings, now);
        queueStore.insert(queued);
        taskStore.update(task.withDefaults(task.defaults().withDevelopmentAutomation(DevelopmentAutomation.LOCAL_ONLY), now.plusSeconds(3)));
        NativeSql.update(entityManager, "UPDATE agent_turn SET development_result = ? WHERE id = ?",
                "{\"readyForDelivery\":false,\"message\":\"Which implementation should I use?\",\"stopAfter\":\"COMMITS\"}", turn.id().toString());
        entityManager.clear();

        assertThat(taskStore.find(task.id()).orElseThrow().defaults().developmentAutomation()).contains(DevelopmentAutomation.LOCAL_ONLY);
        assertThat(turnStore.find(turn.id()).orElseThrow()).satisfies(restored -> {
            assertThat(restored.settings()).contains(settings);
            assertThat(restored.developmentResult()).contains(question);
            assertThat(restored.withVersion(restored.version() + 1).developmentResult()).contains(question);
        });
        assertThat(queueStore.find(queued.id()).orElseThrow().settings()).isEqualTo(settings);
        ImmutableMap.of("AgentTurnEntity", turn.id().toString(), "AgentQueuedInputEntity", queued.id().toString()).forEach((entity, id) -> {
            Object[] stored = entityManager.createQuery("select t.settings.requestedModel, t.settings.effort, t.settings.serviceTier, t.settings.maximumRuntimeMillis, "
                    + "t.settings.useRepositoryContext from " + entity + " t where t.id = :id", Object[].class).setParameter("id", id).getSingleResult();
            assertThat(stored).containsExactly("model", "high", "fast", 300000L, false);
            entityManager.createQuery("update " + entity + " t set t.settings.useRepositoryContext = null where t.id = :id").setParameter("id", id).executeUpdate();
        });
        entityManager.clear();
        assertThat(turnStore.find(turn.id()).orElseThrow().settings()).contains(settings.withRepositoryContext(true));
        assertThat(queueStore.find(queued.id()).orElseThrow().settings()).isEqualTo(settings.withRepositoryContext(true));
    }

    @Test
    void persistsDevelopmentResultsWithoutAnEnumCheckConstraint()
    {
        Instant now = Instant.parse("2026-08-16T00:00:00Z");
        AgentTask task = newTask(now);
        taskStore.insert(task);
        AgentEventOutboxEntry lifecycle = pendingLifecycle(EventId.random(), task.id(), Optional.empty(), AgentEventPayload.LifecyclePhase.TURN_STARTED, "started", now);
        AgentEventOutboxEntry development = AgentEventOutboxEntry.pendingInline(
                EventId.random(), task.id(), Optional.empty(), root(),
                new AgentEventPayload.DevelopmentResult(false, Optional.of("Which implementation should I use?")), now);

        outboxStore.insert(lifecycle);
        outboxStore.insert(development);
        entityManager.clear();

        assertThat(outboxStore.find(lifecycle.eventId())).contains(lifecycle);
        assertThat(outboxStore.find(development.eventId())).contains(development);
        assertThat(entityManager.createQuery("select e.payloadKind from AgentEventOutboxEntity e where e.eventId = :eventId", String.class)
                .setParameter("eventId", development.eventId().toString()).getSingleResult())
                .isEqualTo("DEVELOPMENT_RESULT");
        assertThat(NativeSql.list(entityManager, "SELECT sql FROM sqlite_schema WHERE type = 'table' AND name = 'agent_event_outbox'", String.class))
                .singleElement(STRING).doesNotContainPattern("(?i)check\\s*\\([^)]*\\bpayload_kind\\b");
    }

    @Test
    void roundTripsKnownUnsentDelivery()
    {
        Instant now = Instant.parse("2026-08-16T00:00:00Z");
        AgentTask task = newTask(now);
        taskStore.insert(task);
        AgentTurn turn = AgentTurn.accepted(TurnId.random(), task.id(), "request-1", turnSettings(), now)
                .markDeliveryStarted(now.plusSeconds(1))
                .finishKnownUnsent(AgentMetrics.empty(), "not sent", now.plusSeconds(2));
        turnStore.insert(turn);
        entityManager.clear();

        assertThat(turnStore.find(turn.id()).orElseThrow()).satisfies(restored -> {
            assertThat(restored.knownUnsent()).isTrue();
            assertThat(restored.startedAt()).isPresent();
            assertThat(restored.providerTurnReference()).isEmpty();
        });
    }

    @Test
    void roundTripsTypedTurnFailure()
    {
        Instant now = Instant.parse("2026-08-16T00:00:00Z");
        AgentTask task = newTask(now);
        taskStore.insert(task);
        AgentTurn turn = AgentTurn.accepted(TurnId.random(), task.id(), "request-1", turnSettings(), now)
                .markDeliveryStarted(now.plusSeconds(1))
                .running(new ProviderTurnRef("provider-turn-1"), Optional.of("model"))
                .finish(
                        TurnState.FAILED,
                        AgentMetrics.empty(),
                        Optional.of("Claude sign-in required"),
                        Optional.of(AgentTurnFailureKind.AUTHENTICATION_REQUIRED),
                        now.plusSeconds(2));
        turnStore.insert(turn);
        entityManager.clear();

        assertThat(turnStore.find(turn.id()).orElseThrow().failureKind())
                .contains(AgentTurnFailureKind.AUTHENTICATION_REQUIRED);
    }

    @Test
    void enforcesSingleActiveTurnAndIdempotencyInSqlite()
    {
        Instant now = Instant.parse("2026-08-16T00:00:00Z");
        AgentTask task = newTask(now);
        taskStore.insert(task);
        AgentTurn first = AgentTurn.accepted(TurnId.random(), task.id(), "request-1", turnSettings(), now);
        turnStore.insert(first);

        assertThat(turnStore.findActive(task.id())).contains(first);
        assertThat(turnStore.findByIdempotencyKey(task.id(), "request-1")).contains(first);
        assertThat(turnStore.listRecoverable()).containsExactly(first);
        assertThatThrownBy(() -> turnStore.insert(AgentTurn.accepted(TurnId.random(), task.id(), "request-2", turnSettings(), now.plusSeconds(1))))
                .isInstanceOf(AgentConflictException.class);
    }

    @Test
    void releasesActiveSlotWhenTurnBecomesTerminal()
    {
        Instant now = Instant.parse("2026-08-16T00:00:00Z");
        AgentTask task = newTask(now);
        taskStore.insert(task);
        AgentTurn first = AgentTurn.accepted(TurnId.random(), task.id(), "request-1", turnSettings(), now)
                .markDeliveryStarted(now.plusSeconds(1))
                .running(new ProviderTurnRef("provider-turn-1"), Optional.of("model"));
        turnStore.insert(first);

        AgentTurn terminal = turnStore.update(first.finish(
                TurnState.COMPLETED,
                new AgentMetrics(1, 0, 1, Optional.of(new BigDecimal("0.1873740")), Duration.ofSeconds(2)),
                Optional.empty(),
                now.plusSeconds(2)));
        AgentTurn second = AgentTurn.accepted(TurnId.random(), task.id(), "request-2", turnSettings(), now.plusSeconds(3));
        turnStore.insert(second);
        entityManager.clear();

        assertThat(terminal.version()).isEqualTo(1);
        assertThat(turnStore.find(terminal.id())).contains(terminal);
        assertThat(turnStore.findActive(task.id())).contains(second);
        assertThat(turnStore.list(task.id())).containsExactly(terminal, second);
        assertThatThrownBy(() -> turnStore.update(first.withMetrics(AgentMetrics.empty())))
                .isInstanceOf(AgentConflictException.class);
    }

    @Test
    void batchesLatestTurnsAndDevelopmentResultsWithoutSummaryRefinements()
    {
        Instant now = Instant.parse("2026-08-16T00:00:00Z");
        AgentTask task = newTask(now);
        AgentTask other = newTask(now);
        AgentTask excluded = newTask(now);
        taskStore.insert(task);
        taskStore.insert(other);
        taskStore.insert(excluded);
        AgentTurn asked = AgentTurn.accepted(TurnId.random(), task.id(), "question", turnSettings(), now)
                .markDeliveryStarted(now).running(new ProviderTurnRef("question"), Optional.empty())
                .withDevelopmentResult(new DevelopmentResultReport(false, Optional.of("Continue?")))
                .finish(TurnState.COMPLETED, AgentMetrics.empty(), Optional.empty(), now);
        AgentTurn ready = AgentTurn.accepted(TurnId.random(), task.id(), "ready", turnSettings(), now.plusMillis(123))
                .markDeliveryStarted(now.plusMillis(123)).running(new ProviderTurnRef("ready"), Optional.empty())
                .withDevelopmentResult(new DevelopmentResultReport(true, Optional.empty()))
                .finish(TurnState.COMPLETED, AgentMetrics.empty(), Optional.empty(), now.plusMillis(123));
        AgentTurn refinement = AgentTurn.accepted(TurnId.random(), task.id(), "summary", turnSettings(), now.plusNanos(123001000))
                .withDevelopmentOrigin(new DevelopmentTurnOrigin(DevelopmentTurnOrigin.Kind.REFINE_SUMMARY, ready.id()))
                .markDeliveryStarted(now.plusNanos(123001000)).running(new ProviderTurnRef("summary"), Optional.empty())
                .withDevelopmentResult(new DevelopmentResultReport(false, Optional.of("Summary only")))
                .finish(TurnState.COMPLETED, AgentMetrics.empty(), Optional.empty(), now.plusNanos(123001000));
        AgentTurn latest = AgentTurn.accepted(TurnId.random(), task.id(), "latest", turnSettings(), now.plusMillis(200));
        AgentTurn otherTurn = AgentTurn.accepted(TurnId.random(), other.id(), "other", turnSettings(), now);
        AgentTurn excludedTurn = AgentTurn.accepted(TurnId.random(), excluded.id(), "excluded", turnSettings(), now);
        for (AgentTurn turn : ImmutableList.of(asked, ready, refinement, latest, otherTurn, excludedTurn)) {
            turnStore.insert(turn);
        }
        entityManager.clear();

        Set<TaskId> ids = ImmutableSet.of(task.id(), other.id(), TaskId.random());
        assertThat(turnStore.findLatest(ids)).containsExactlyInAnyOrderEntriesOf(ImmutableMap.of(task.id(), latest, other.id(), otherTurn));
        assertThat(turnStore.findLatestDevelopmentResults(ids)).containsExactlyInAnyOrderEntriesOf(ImmutableMap.of(task.id(), ready));
        assertThat(turnStore.list(task.id())).containsExactly(asked, ready, refinement, latest);
        assertThat(turnStore.findLatest(ImmutableSet.of())).isEmpty();
        assertThat(turnStore.findLatestDevelopmentResults(ImmutableSet.of())).isEmpty();
    }

    @Test
    void enforcesIdempotencyAfterActiveSlotIsReleased()
    {
        Instant now = Instant.parse("2026-08-16T00:00:00Z");
        AgentTask task = newTask(now);
        taskStore.insert(task);
        AgentTurn terminal = AgentTurn.accepted(TurnId.random(), task.id(), "same-request", turnSettings(), now)
                .finish(TurnState.CANCELLED, AgentMetrics.empty(), Optional.of("cancelled"), now.plusSeconds(1));
        turnStore.insert(terminal);

        assertThatThrownBy(() -> turnStore.insert(AgentTurn.accepted(TurnId.random(), task.id(), "same-request", turnSettings(), now.plusSeconds(2))))
                .isInstanceOf(AgentConflictException.class);
    }

    @Test
    void keepsEarlierPrConversationsAndFindsTheNewestAfterReload()
    {
        Instant now = Instant.parse("2026-08-16T00:00:00Z");
        AgentTask earlier = completedTask(TaskId.random(), "workspace", true, new RepositoryIdentity("owner", "repo"), now);
        AgentTask latest = newTask(now.plusSeconds(1), Optional.of("workspace"), true);
        taskStore.insert(earlier);
        taskStore.insert(latest);
        PullRequestTask oldLink = new PullRequestTask(earlier.id().toString(), "workspace", "owner/repo", 7, "Old snapshot");
        PullRequestTask newLink = new PullRequestTask(latest.id().toString(), "workspace", "owner/repo", 7, "New snapshot");
        pullRequestTasks.insert(oldLink);
        pullRequestTasks.insert(newLink);
        taskStore.update(earlier.withArchived(true, now.plusSeconds(2)));
        entityManager.flush();
        entityManager.clear();

        assertThat(pullRequestTasks.find("workspace", "OWNER/REPO", 7)).contains(newLink);
        assertThat(pullRequestTasks.findAll("workspace", 7)).containsExactlyInAnyOrder(oldLink, newLink);
        assertThat(pullRequestTasks.findAll("other-workspace", 7)).isEmpty();
        assertThat(pullRequestTasks.findByTaskId(earlier.id().toString())).contains(oldLink);
        assertThat(pullRequestTasks.findByTaskId(latest.id().toString())).contains(newLink);
        assertThat(pullRequestTasks.find("other-workspace", "owner/repo", 7)).isEmpty();
        assertThat(pullRequestTasks.find("workspace", "other/repo", 7)).isEmpty();
        assertThat(pullRequestTasks.find("workspace", "owner/repo", 8)).isEmpty();

        taskStore.delete(earlier.id());
        entityManager.clear();
        assertThat(pullRequestTasks.find("workspace", "owner/repo", 7)).contains(newLink);
        assertThat(pullRequestTasks.findByTaskId(earlier.id().toString())).isEmpty();
        assertThat(taskStore.find(latest.id())).isPresent();
    }

    @Test
    void deletesATaskWithEveryRowThatHangsOffIt()
    {
        Instant now = Instant.parse("2026-08-16T00:00:00Z");
        AgentTask task = newTask(now);
        taskStore.insert(task);
        AgentTurn turn = AgentTurn.accepted(TurnId.random(), task.id(), "request-1", turnSettings(), now);
        turnStore.insert(turn);
        queueStore.insert(queuedInput(task.id(), 1, "queue-1", now));
        steerStore.insert(AgentInputDelivery.accepted(InputDeliveryId.random(), task.id(), turn.id(), "steer-1", now));
        outboxStore.insert(pendingLifecycle(EventId.random(), task.id(), Optional.of(turn.id()), AgentEventPayload.LifecyclePhase.TURN_STARTED, "started", now));
        launchStore.insert(new AgentProcessLaunch("launch-task", LaunchOwnerKind.APP_SERVER, task.id().toString(), true, "/usr/bin/codex", "digest", now));
        launchStore.insert(new AgentProcessLaunch("launch-turn", LaunchOwnerKind.CLAUDE_TURN, turn.id().toString(), true, "/usr/bin/claude", "digest", now));
        AgentTask other = newTask(now);
        taskStore.insert(other);
        launchStore.insert(new AgentProcessLaunch("launch-other", LaunchOwnerKind.APP_SERVER, other.id().toString(), true, "/usr/bin/codex", "digest", now));
        entityManager.clear();
        // GitLab puts projects into groups of groups.
        PullRequestTask assignment = new PullRequestTask(task.id().toString(), "workspace", "Group/Platform/Repo", 7, "Load PR context");
        pullRequestTasks.insert(assignment);
        entityManager.clear();
        assertThat(pullRequestTasks.find("workspace", "GROUP/PLATFORM/REPO", 7)).contains(assignment);
        assertThat(pullRequestTasks.findByTaskId(task.id().toString())).contains(assignment);
        assertThat(pullRequestTasks.find("another-workspace", "group/platform/repo", 7)).isEmpty();
        assertThat(pullRequestTasks.findAssigned("workspace", ImmutableSet.of(task.id().toString(), other.id().toString())))
                .isEqualTo(ImmutableMap.of(task.id().toString(), PullRequestRef.of("group", "platform/repo", 7)));
        assertThat(pullRequestTasks.findAssigned("another-workspace", ImmutableSet.of(task.id().toString()))).isEmpty();

        // A development task's local runs go with it; a review task's runs stay with the review.
        insertLocalRun("run-task", task.id().toString());
        insertLocalRun("run-review", other.id().toString());
        entityManager.createQuery("""
                insert into AgentReviewEntity (id, workspaceId, repo, number, taskId, state, followUpPaused, version, createdAt, updatedAt)
                values ('review-other', 'workspace', 'owner/repo', 8, :taskId, :state, false, 0, :at, :at)
                """)
                .setParameter("taskId", other.id().toString())
                .setParameter("state", AgentReview.State.OPEN)
                .setParameter("at", now)
                .executeUpdate();

        // What the task came from and what came from the task go with it, but not another task's link to the same ticket.
        String ticket = WorkLink.jira("cloud", "10042");
        links.save(new WorkLink(WorkLink.task(task.id().toString()), WorkLink.Kind.CAME_FROM, ticket, "workspace", now, "DEMO-7", Optional.empty()));
        links.save(new WorkLink(ticket, WorkLink.Kind.CAME_FROM, WorkLink.task(task.id().toString()), "workspace", now, "task “Task”", Optional.empty()));
        WorkLink others = new WorkLink(WorkLink.task(other.id().toString()), WorkLink.Kind.CAME_FROM, ticket, "workspace", now, "DEMO-7", Optional.empty());
        links.save(others);

        taskStore.delete(task.id());
        entityManager.clear();

        assertThat(links.to(ticket)).containsExactly(others);
        assertThat(links.from(ticket)).isEmpty();
        assertThat(entityManager.createQuery("select r.id from LocalRunEntity r", String.class).getResultList()).containsExactly("run-review");
        assertThat(entityManager.createQuery("select o.id from LocalRunOutputEntity o", String.class).getResultList()).containsExactly("run-review");
        assertThat(taskStore.find(task.id())).isEmpty();
        assertThat(pullRequestTasks.findByTaskId(task.id().toString())).isEmpty();
        assertThat(turnStore.find(turn.id())).isEmpty();
        for (String entity : ImmutableList.of("AgentTurnEntity", "AgentQueuedInputEntity", "AgentInputDeliveryEntity", "AgentEventOutboxEntity")) {
            assertThat(entityManager.createQuery("select count(*) from " + entity + " e where e.taskId = :taskId", Long.class)
                    .setParameter("taskId", task.id().toString()).getSingleResult())
                    .as(entity).isZero();
        }
        assertThat(launchStore.list()).extracting(AgentProcessLaunch::launchId).containsExactly("launch-other");
        assertThat(taskStore.find(other.id())).isPresent();

        taskStore.delete(task.id());
        assertThat(taskStore.find(other.id())).isPresent();

        taskStore.delete(other.id());
        assertThat(entityManager.createQuery("select r.id from LocalRunEntity r", String.class).getResultList()).containsExactly("run-review");
        assertThat(entityManager.createQuery("select o.id from LocalRunOutputEntity o", String.class).getResultList()).containsExactly("run-review");
    }

    @Test
    void aDeletedTaskLeavesOnlyWhatWasKeptForItsPullRequest()
    {
        Instant now = Instant.parse("2026-08-16T00:00:00Z");
        AgentTask kept = newTask(now);
        AgentTask other = newTask(now);
        AgentTask next = newTask(now);
        String ticket = WorkLink.jira("cloud", "10042");
        String pull = WorkLink.pullRequest(42, 7);
        for (AgentTask task : ImmutableList.of(kept, other, next)) {
            taskStore.insert(task);
        }
        for (AgentTask task : ImmutableList.of(kept, other)) {
            String id = task.id().toString();
            for (WorkLink.Kind kind : WorkLink.Kind.values()) {
                links.save(new WorkLink(WorkLink.task(id), kind, kind == WorkLink.Kind.WORKS_ON ? pull : ticket, "workspace", now, "DEMO-7", Optional.empty()));
            }
            links.save(new WorkLink(WorkLink.task(next.id().toString()), WorkLink.Kind.CAME_FROM, WorkLink.task(id), "workspace", now, "task “Task”", Optional.empty()));
            links.save(new WorkLink(WorkLink.task(next.id().toString()), WorkLink.Kind.READ, WorkLink.task(id), "workspace", now, "task:1 Task", Optional.empty()));
            decisionEvents.save(ImmutableList.of(
                    new DecisionEvent("pr:workspace:owner/repo#7", Optional.of("workspace"), Optional.of(id), Optional.empty(), "approval:" + id, "Title", "Approval requested",
                            "mvn verify", now),
                    // Saved while nobody knew its pull request.
                    new DecisionEvent("task:" + id, Optional.of("elsewhere"), Optional.of(id), Optional.empty(), "question:" + id, "Title", "Question", "Which one?", now)));
            entityManager.createQuery("""
                    insert into TaskDiscussionEntity (id, taskId, turnId, quoteHash, createdAt, payload, version) values (:id, :id, 'turn', 'hash', :at, '{}', 0)
                    """).setParameter("id", id).setParameter("at", now).executeUpdate();
            entityManager.createQuery("insert into TalkShareEntity (id, taskId, talk, createdAt, payload) values (:id, :id, 'talk', :at, '{}')")
                    .setParameter("id", id).setParameter("at", now).executeUpdate();
            entityManager.createNativeQuery("insert into assistant_assessment (id, state, conversation_id, task_id, notice_id, rule_receipt, value)"
                    + " values (:id, 'READY', '', :id, 'question:1', 0, '{}')").setParameter("id", id).executeUpdate();
            entityManager.createQuery("insert into HomeTaskStartEntity (taskId, prompt, createdAt) values (:id, 'Raise the limit', :at)")
                    .setParameter("id", id).setParameter("at", now).executeUpdate();
            steps.insertIfAbsent(sent("before-" + id, id, Optional.empty(), now));
            steps.insertIfAbsent(sent("of-its-pull-request-" + id, id, Optional.of(pull), now));
        }
        DecisionEvent worked = new DecisionEvent("pr:workspace:owner/repo#7", Optional.of("workspace"), Optional.of(kept.id().toString()), Optional.empty(),
                DecisionEvent.workedOn(kept.id().toString()), "Task", "Worked on", "codex", now);
        decisionEvents.keep(kept.id().toString(), ImmutableList.of(worked));

        taskStore.delete(kept.id());
        taskStore.delete(other.id());
        entityManager.clear();

        String left = WorkLink.task(kept.id().toString());
        assertThat(links.from(left)).extracting(WorkLink::kind).containsExactly(WorkLink.Kind.CAME_FROM, WorkLink.Kind.TOLD, WorkLink.Kind.WORKS_ON);
        assertThat(links.from(WorkLink.task(other.id().toString()))).isEmpty();
        assertThat(links.from(WorkLink.task(next.id().toString()))).extracting(WorkLink::kind, WorkLink::to).containsExactly(tuple(WorkLink.Kind.CAME_FROM, left));
        assertThat(entityManager.createQuery("select e from DecisionEventEntity e", DecisionEventEntity.class).getResultList()).extracting(DecisionEventEntity::toDomain)
                .containsExactly(worked);
        for (String entity : ImmutableList.of("TaskDiscussionEntity", "TalkShareEntity", "AssistantAssessmentEntity", "HomeTaskStartEntity")) {
            assertThat(entityManager.createQuery("select count(*) from " + entity, Long.class).getSingleResult()).as(entity).isZero();
        }
        assertThat(steps.listByTask(kept.id().toString())).hasSize(2);
        // Nothing shows the words of this one any more.
        assertThat(steps.listByTask(other.id().toString())).extracting(PullRequestStep::id).containsExactly("of-its-pull-request-" + other.id());
    }

    @Test
    void aDeletedTaskTakesItsLinesOfTheActivityLedgerAlong()
    {
        Instant now = Instant.parse("2026-08-16T00:00:00Z");
        AgentTask deleted = newTask(now);
        AgentTask other = newTask(now);
        taskStore.insert(deleted);
        taskStore.insert(other);
        String kept = "PROMPTED:task:" + other.id() + "@2026-08-16";
        for (Activity.Verb verb : ImmutableList.of(Activity.Verb.PROMPTED, Activity.Verb.ANSWERED, Activity.Verb.TASK_DONE)) {
            entityManager.persist(activity(verb + ":task:" + deleted.id() + "@2026-08-16", verb, "task:" + deleted.id(), now));
        }
        entityManager.persist(activity(kept, Activity.Verb.PROMPTED, "task:" + other.id(), now));
        entityManager.persist(activity("REVIEWED:owner/repo#7@2026-08-16", Activity.Verb.REVIEWED, "owner/repo#7", now));
        entityManager.flush();

        taskStore.delete(deleted.id());

        assertThat(entityManager.createQuery("select e.id from ActivityEntity e", String.class).getResultList())
                .containsExactlyInAnyOrder(kept, "REVIEWED:owner/repo#7@2026-08-16");
    }

    private static ActivityEntity activity(String key, Activity.Verb verb, String subject, Instant now)
    {
        return ActivityEntity.of(new Activity(key, now, verb, Optional.of("owner/repo"), subject, "Raise the limit"));
    }

    private static PullRequestStep sent(String id, String taskId, Optional<String> pull, Instant now)
    {
        return new PullRequestStep(id, "workspace", pull, Optional.of(taskId), Optional.of("turn"), PullRequestStep.Moment.NOW,
                new StepAction.TicketComment("connection", "cloud", "10042", "DEMO-7", "Ready to test."), PullRequestStep.Author.AGENT, Optional.empty(),
                PullRequestStep.State.DONE, Optional.empty(), 1, Optional.empty(), Optional.empty(), 0, now, now);
    }

    @Test
    void aMemoryKeepsTheLinksThatSayHowFarItMayGo()
    {
        Instant now = Instant.parse("2026-08-16T00:00:00Z");
        AgentTask task = newTask(now);
        String id = task.id().toString();
        taskStore.insert(task);
        for (WorkLink.Kind kind : WorkLink.Kind.values()) {
            links.save(new WorkLink(WorkLink.task(id), kind, WorkLink.jira("cloud", "10042"), "workspace", now, "DEMO-7", Optional.empty()));
        }
        memories.save(new Memory("m1", "workspace", Memory.Kind.RULE, "Upload limits", "Read the limit from the settings.", ImmutableList.of(),
                ImmutableList.of(MemorySource.user("the limit is a setting", now, new MemorySource.UserPart(MemorySource.Where.TASK_MESSAGE, id, "1"))),
                new Memory.Origin(false, "Remembered in a task", Optional.of(id)), 1, Optional.empty(), 0, 0, ImmutableList.of(), now, now));
        entityManager.flush();
        entityManager.clear();

        taskStore.delete(task.id());
        entityManager.clear();

        assertThat(links.from(WorkLink.task(id))).extracting(WorkLink::kind)
                .containsExactlyInAnyOrder(WorkLink.Kind.CAME_FROM, WorkLink.Kind.WORKS_ON, WorkLink.Kind.TOLD);
    }

    private void insertLocalRun(String id, String taskId)
    {
        entityManager.createQuery("""
                insert into LocalRunEntity (id, command, initiator, localPathsJson, ordinal, outputTruncated, resultsJson, scope, startedAt, status, taskId,
                    treeUnverified, version, workspaceId)
                values (:id, './mvnw test', :initiator, '[]', 1, false, '[]', :scope, :startedAt, :status, :taskId, false, 0, 'workspace')
                """)
                .setParameter("id", id)
                .setParameter("initiator", LocalRun.Initiator.USER)
                .setParameter("scope", LocalRun.Scope.CLASS)
                .setParameter("startedAt", Instant.parse("2026-08-16T00:00:00Z"))
                .setParameter("status", LocalRun.Status.PASSED)
                .setParameter("taskId", taskId)
                .executeUpdate();
        entityManager.createQuery("insert into LocalRunOutputEntity (id, output) values (:id, 'output')").setParameter("id", id).executeUpdate();
    }

    @Test
    void roundTripsTheArchiveShelf()
    {
        Instant now = Instant.parse("2026-08-16T00:00:00Z");
        AgentTask task = newTask(now);
        taskStore.insert(task);

        AgentTask archived = taskStore.update(task.withArchived(true, now.plusSeconds(5)));
        entityManager.clear();

        assertThat(taskStore.find(task.id())).contains(archived);
        assertThat(archived.archivedAt()).contains(now.plusSeconds(5));
        assertThat(archived.updatedAt()).isEqualTo(task.updatedAt());
    }

    @Test
    void roundTripsQueuedInputInQueueOrderAndEnforcesItsIdempotencyKey()
    {
        Instant now = Instant.parse("2026-08-16T00:00:00Z");
        AgentTask task = newTask(now);
        taskStore.insert(task);
        QueuedAgentInput second = queuedInput(task.id(), 2, "queue-2", now.plusSeconds(1));
        QueuedAgentInput first = queuedInput(task.id(), 1, "queue-1", now)
                .starting(TurnId.random(), EventId.random(), now.plusSeconds(2))
                .uncertain("Backend restarted while the input was being sent", now.plusSeconds(3));
        queueStore.insert(second);
        queueStore.insert(first);
        entityManager.clear();

        assertThat(queueStore.listQueued(task.id())).extracting(QueuedAgentInput::id).containsExactly(first.id(), second.id());
        assertThat(queueStore.find(first.id())).hasValueSatisfying(stored -> {
            assertThat(stored.state()).isEqualTo(first.state());
            assertThat(stored.preview()).isEqualTo("Queued input");
        });
        assertThat(queueStore.findQueuedByIdempotencyKey(task.id(), "queue-2"))
                .hasValueSatisfying(stored -> assertThat(stored.id()).isEqualTo(second.id()));
        assertThat(NativeSql.list(entityManager, "SELECT * FROM agent_queued_input", Tuple.class).stream().map(row -> Arrays.toString(row.toArray())).collect(joining()))
                .doesNotContain("later  on", "later on");

        QueuedAgentInput removed = queueStore.update(second.removed(now.plusSeconds(4)));
        assertThat(removed.version()).isEqualTo(1);
        assertThat(removed.state()).isEqualTo(QueuedAgentInput.State.REMOVED);
        assertThat(queueStore.pending(task.id(), 1)).extracting(QueuedAgentInput::id).containsExactly(first.id());
        assertThatThrownBy(() -> queueStore.update(second.removed(now.plusSeconds(5))))
                .isInstanceOf(AgentConflictException.class);
        // Last, because the rejected row stays in the persistence context and would be flushed again.
        assertThatThrownBy(() -> queueStore.insert(queuedInput(task.id(), 3, "queue-2", now)))
                .isInstanceOf(AgentConflictException.class);
    }

    @Test
    void roundTripsSteerDeliveriesAndListsOnlyUnsettledOnes()
    {
        Instant now = Instant.parse("2026-08-16T00:00:00Z");
        AgentTask task = newTask(now);
        taskStore.insert(task);
        TurnId turnId = TurnId.random();
        AgentInputDelivery sending = AgentInputDelivery.accepted(InputDeliveryId.random(), task.id(), turnId, "steer-1", now).sending(now.plusSeconds(1));
        AgentInputDelivery unknown = AgentInputDelivery.accepted(InputDeliveryId.random(), task.id(), turnId, "steer-2", now)
                .sending(now.plusSeconds(1))
                .unknown("no answer", now.plusSeconds(2));
        steerStore.insert(sending);
        steerStore.insert(unknown);
        entityManager.clear();

        assertThat(steerStore.findSteerByIdempotencyKey(task.id(), "steer-2")).contains(unknown);
        assertThat(steerStore.listUnsettled()).containsExactly(sending);

        AgentInputDelivery delivered = steerStore.update(sending.delivered(now.plusSeconds(3)));
        assertThat(delivered.state()).isEqualTo(AgentInputDelivery.State.DELIVERED);
        assertThat(steerStore.listUnsettled()).isEmpty();
        assertThatThrownBy(() -> steerStore.update(sending.delivered(now.plusSeconds(4))))
                .isInstanceOf(AgentConflictException.class);
        assertThatThrownBy(() -> steerStore.insert(AgentInputDelivery.accepted(InputDeliveryId.random(), task.id(), turnId, "steer-1", now)))
                .isInstanceOf(AgentConflictException.class);
    }

    @Test
    void latestConfirmedGuidanceIsBoundedAndIndexedByExactTaskTurnAndState()
    {
        Instant now = Instant.parse("2026-08-16T00:00:00Z");
        AgentTask task = newTask(now);
        taskStore.insert(task);
        TurnId turn = TurnId.random();
        for (int index = 0; index < 4; index++) {
            Instant at = now.plusSeconds(index);
            steerStore.insert(AgentInputDelivery.accepted(InputDeliveryId.random(), task.id(), turn, "delivered-" + index, at).sending(at).delivered(at));
        }
        steerStore.insert(AgentInputDelivery.accepted(InputDeliveryId.random(), task.id(), turn, "unknown", now.plusSeconds(5))
                .sending(now.plusSeconds(5)).unknown("No reply", now.plusSeconds(5)));
        steerStore.insert(AgentInputDelivery.accepted(InputDeliveryId.random(), task.id(), turn, "failed", now.plusSeconds(6)).failed("Refused", now.plusSeconds(6)));
        steerStore.insert(AgentInputDelivery.accepted(InputDeliveryId.random(), task.id(), turn, "accepted", now.plusSeconds(7)));
        steerStore.insert(AgentInputDelivery.accepted(InputDeliveryId.random(), task.id(), TurnId.random(), "other-turn", now.plusSeconds(8))
                .sending(now.plusSeconds(8)).delivered(now.plusSeconds(8)));
        entityManager.flush();
        entityManager.clear();
        assertThat(steerStore.latestDelivered(task.id(), turn)).extracting(AgentInputDelivery::idempotencyKey).containsExactly("delivered-3", "delivered-2");
        assertThat(steerStore.latestDelivered(TaskId.random(), turn)).isEmpty();
        List<String> plan = NativeSql.list(entityManager, "EXPLAIN QUERY PLAN SELECT * FROM agent_input_delivery WHERE task_id = ? AND turn_id = ? AND state = 'DELIVERED' "
                        + "ORDER BY created_at DESC, updated_at DESC LIMIT 2", Tuple.class, task.id().toString(), turn.toString())
                .stream().map(row -> row.get("detail", String.class)).collect(toImmutableList());
        assertThat(plan).anyMatch(detail -> detail.contains("idx_agent_delivery_turn_state"));
        assertThat(plan).noneMatch(detail -> detail.contains("TEMP B-TREE") || detail.contains("SCAN agent_input_delivery"));
    }

    @Test
    void resumesPersistedQueueInFifoOrderExactlyOnceAfterRestart()
    {
        Instant now = Instant.parse("2026-08-16T00:00:00Z");
        Clock clock = Clock.fixed(now, ZoneOffset.UTC);
        AgentTask task = managedTask(now);
        taskStore.insert(task);
        FileAgentResourceService resources = new FileAgentResourceService(runtimeDirectory);
        resources.allocate(task.id());
        FileTaskLogStore logs = new FileTaskLogStore(resources);
        AgentApprovalService approvals = mock(AgentApprovalService.class);
        DefaultAgentMetricsService metrics = new DefaultAgentMetricsService(taskStore, turnStore, logs, clock);

        FakeAgent firstProcess = new FakeAgent("codex");
        DefaultAgentTurnService beforeRestart = turnService(
                firstProcess,
                new AgentRuntimeRegistry(taskStore, ignored -> {}, ignored -> false, true),
                new DefaultAgentEventService(logs, outboxStore, taskStore, clock),
                logs,
                resources,
                metrics,
                approvals,
                clock);
        beforeRestart.start(new StartAgentTurnCommand(task.id(), typed("current"), ImmutableList.of(), "turn-1"));
        QueuedAgentInput first = beforeRestart.enqueue(new QueueAgentInputCommand(
                task.id(), taskStore.find(task.id()).orElseThrow().version(), typed("queued one"), ImmutableList.of(), "queue-1", Optional.empty()));
        QueuedAgentInput second = beforeRestart.enqueue(new QueueAgentInputCommand(
                task.id(), taskStore.find(task.id()).orElseThrow().version(), typed("queued two"), ImmutableList.of(), "queue-2", Optional.empty()));
        entityManager.flush();
        entityManager.clear();

        AgentRuntimeRegistry restartedRuntime = new AgentRuntimeRegistry(taskStore, ignored -> {}, ignored -> false, true);
        AgentMaintenance maintenance = new AgentMaintenance(
                taskStore,
                turnStore,
                queueStore,
                steerStore,
                unitOfWork,
                outboxStore,
                approvals,
                metrics,
                mock(AgentCompletionService.class),
                restartedRuntime,
                clock);
        maintenance.recover();
        maintenance.settleAfterProcessRecovery(ImmutableMap.of(), ImmutableSet.of(), true);
        entityManager.flush();
        entityManager.clear();

        assertThat(queueStore.listQueued(task.id())).extracting(QueuedAgentInput::state)
                .containsExactly(QueuedAgentInput.State.PAUSED, QueuedAgentInput.State.PAUSED);
        FakeAgent restartedAgent = new FakeAgent("codex");
        DefaultAgentEventService restartedEvents = new DefaultAgentEventService(logs, outboxStore, taskStore, clock);
        DefaultAgentTurnService afterRestart = turnService(restartedAgent, restartedRuntime, restartedEvents, logs, resources, metrics, approvals, clock);

        afterRestart.resumeQueued(task.id());
        restartedAgent.complete("done");
        afterRestart.resumeQueued(task.id());
        restartedAgent.complete("done");
        entityManager.flush();
        entityManager.clear();

        assertThat(restartedAgent.started()).extracting(started -> started.input().text())
                .containsExactly("queued one", "queued two");
        assertThat(queueStore.listQueued(task.id())).satisfiesExactly(
                queued -> {
                    assertThat(queued.id()).isEqualTo(first.id());
                    assertThat(queued.state()).isEqualTo(QueuedAgentInput.State.STARTED);
                },
                queued -> {
                    assertThat(queued.id()).isEqualTo(second.id());
                    assertThat(queued.state()).isEqualTo(QueuedAgentInput.State.STARTED);
                });
        assertThat(restartedEvents.readAfter(task.id(), 0, 100))
                .filteredOn(event -> event.payload() instanceof AgentEventPayload.UserMessage message
                        && message.deliveryKind() == AgentEventPayload.DeliveryKind.QUEUED)
                .extracting(event -> ((AgentEventPayload.UserMessage) event.payload()).text())
                .containsExactly("queued one", "queued two");
    }

    private DefaultAgentTurnService turnService(
            FakeAgent agent,
            AgentRuntimeRegistry runtimeRegistry,
            DefaultAgentEventService events,
            FileTaskLogStore logs,
            FileAgentResourceService resources,
            DefaultAgentMetricsService metrics,
            AgentApprovalService approvals,
            Clock clock)
    {
        return new DefaultAgentTurnService(
                taskStore,
                turnStore,
                queueStore,
                steerStore,
                unitOfWork,
                outboxStore,
                logs,
                resources,
                new TestLanes(AgentLaneId.CODEX_CLI, agent),
                events,
                metrics,
                approvals,
                runtimeRegistry,
                (worktree, query, _) -> "IDE unavailable in this storage test",
                task -> "",
                AgentTaskFixtures.toolCatalog().build(),
                (task, turn, message, _) -> message,
                clock,
                Duration.ofMinutes(5),
                Runnable::run,
                task -> false,
                (task, turn) -> {},
                outcome -> {},
                ignored -> {},
                task -> task,
                ImmutableMap.of(),
                _ -> ImmutableList.of(Path.of("/data/credentials.key")));
    }

    private static QueuedAgentInput queuedInput(TaskId taskId, long position, String idempotencyKey, Instant now)
    {
        return QueuedAgentInput.queued(
                QueuedInputId.random(),
                taskId,
                position,
                idempotencyKey,
                new BlobRef("blobs/queue-" + position, "text/plain; charset=utf-8", 5),
                typed("later  on"),
                turnSettings(),
                now);
    }

    private static AgentTask newTask(Instant now)
    {
        return newTask(now, Optional.empty(), false);
    }

    private static AgentTask managedTask(Instant now)
    {
        return managedTask(now, AgentPermissionPolicy.AUTO);
    }

    private static AgentTask managedTask(Instant now, AgentPermissionPolicy permissionPolicy)
    {
        TaskId taskId = TaskId.random();
        TaskWorktree worktree = new TaskWorktree(
                taskId,
                "workspace-a",
                new RepositoryIdentity("shifting", "sample"),
                Path.of("/tmp/shifting-worktrees").resolve(taskId.toString()),
                "shifting/task/" + taskId,
                "0123456789012345678901234567890123456789");
        return created(taskId, false, "Agent task", TitleSource.USER, AgentLaneId.CODEX_CLI, worktree, AgentTaskDefaults.forPermission(permissionPolicy), now);
    }

    private static AgentTask newTask(Instant now, Optional<String> workspaceId, boolean interactive)
    {
        return created(
                TaskId.random(),
                workspaceId,
                interactive,
                "Agent task",
                AgentLaneId.CODEX_CLI,
                new RepositoryIdentity("shifting", "sample"),
                Path.of("/tmp/shifting-worktree"),
                new AgentTaskDefaults(Optional.of("model"), Optional.of("medium"), AgentPermissionPolicy.AUTO),
                now);
    }

    private static AgentTask completedTask(TaskId id, String workspaceId, boolean interactive, RepositoryIdentity repository, Instant now)
    {
        return created(id, Optional.of(workspaceId), interactive, "Task conclusion", AgentLaneId.CODEX_CLI, repository,
                        Path.of("/tmp/shifting-worktree"), AgentPermissionPolicy.AUTO, now)
                .complete(new TaskSummary("Retained agent conclusion", Optional.empty(), AgentMetrics.empty(), Optional.empty(),
                        ImmutableList.of()), now, now.plus(Duration.ofDays(7)));
    }

    private static AgentTurnSettings turnSettings()
    {
        return new AgentTurnSettings(
                Optional.of("model"),
                Optional.of("medium"),
                AgentPermissionPolicy.AUTO,
                Duration.ofMinutes(5),
                ImmutableList.of(new AgentAttachmentReference("attachment-1", "image.png", "image/png")),
                Optional.of("priority"),
                Optional.empty());
    }
}
