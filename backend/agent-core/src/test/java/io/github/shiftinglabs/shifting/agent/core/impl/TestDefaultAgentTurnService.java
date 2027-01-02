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
package io.github.shiftinglabs.shifting.agent.core.impl;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.codej.Access;
import io.github.shiftinglabs.codej.AgentEvent;
import io.github.shiftinglabs.codej.AgentStatus;
import io.github.shiftinglabs.codej.Approval;
import io.github.shiftinglabs.codej.ApprovalHandler;
import io.github.shiftinglabs.codej.Decision;
import io.github.shiftinglabs.codej.Input;
import io.github.shiftinglabs.codej.SessionOptions;
import io.github.shiftinglabs.codej.Source;
import io.github.shiftinglabs.codej.Tool;
import io.github.shiftinglabs.codej.Usage;
import io.github.shiftinglabs.shifting.agent.core.AgentApprovalService;
import io.github.shiftinglabs.shifting.agent.core.AgentConflictException;
import io.github.shiftinglabs.shifting.agent.core.AgentEventEnvelope;
import io.github.shiftinglabs.shifting.agent.core.AgentEventOutboxEntry;
import io.github.shiftinglabs.shifting.agent.core.AgentEventOutboxPayload;
import io.github.shiftinglabs.shifting.agent.core.AgentEventPayload;
import io.github.shiftinglabs.shifting.agent.core.AgentEventService;
import io.github.shiftinglabs.shifting.agent.core.AgentHistoryPage;
import io.github.shiftinglabs.shifting.agent.core.AgentInputDelivery;
import io.github.shiftinglabs.shifting.agent.core.AgentMetrics;
import io.github.shiftinglabs.shifting.agent.core.AgentQueuedInputDraft;
import io.github.shiftinglabs.shifting.agent.core.AgentRuntimeStopImpact;
import io.github.shiftinglabs.shifting.agent.core.AgentStorageException;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskDefaults;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskFixtures;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskNotFoundException;
import io.github.shiftinglabs.shifting.agent.core.AgentTurn;
import io.github.shiftinglabs.shifting.agent.core.AgentTurnSettings;
import io.github.shiftinglabs.shifting.agent.core.ApprovalDecision;
import io.github.shiftinglabs.shifting.agent.core.ApprovalId;
import io.github.shiftinglabs.shifting.agent.core.ApprovalRequest;
import io.github.shiftinglabs.shifting.agent.core.AutomationLevel;
import io.github.shiftinglabs.shifting.agent.core.BlobRef;
import io.github.shiftinglabs.shifting.agent.core.BuildCacheRoots;
import io.github.shiftinglabs.shifting.agent.core.CompleteAgentTaskCommand;
import io.github.shiftinglabs.shifting.agent.core.CreateAgentTaskCommand;
import io.github.shiftinglabs.shifting.agent.core.CreateInteractiveAgentTaskCommand;
import io.github.shiftinglabs.shifting.agent.core.DevelopmentAutomation;
import io.github.shiftinglabs.shifting.agent.core.DevelopmentResultTool;
import io.github.shiftinglabs.shifting.agent.core.DevelopmentTurnCompletion;
import io.github.shiftinglabs.shifting.agent.core.DevelopmentTurnOrigin;
import io.github.shiftinglabs.shifting.agent.core.EventId;
import io.github.shiftinglabs.shifting.agent.core.InputDeliveryId;
import io.github.shiftinglabs.shifting.agent.core.InvalidAgentRequestException;
import io.github.shiftinglabs.shifting.agent.core.LogMark;
import io.github.shiftinglabs.shifting.agent.core.ProvisionWorktreeCommand;
import io.github.shiftinglabs.shifting.agent.core.QueueAgentInputCommand;
import io.github.shiftinglabs.shifting.agent.core.QueuedAgentInput;
import io.github.shiftinglabs.shifting.agent.core.QueuedInputId;
import io.github.shiftinglabs.shifting.agent.core.QueuedInputNotFoundException;
import io.github.shiftinglabs.shifting.agent.core.RenameAgentTaskCommand;
import io.github.shiftinglabs.shifting.agent.core.RepositoryIdentity;
import io.github.shiftinglabs.shifting.agent.core.ResolveApprovalCommand;
import io.github.shiftinglabs.shifting.agent.core.ReviewTurnInputResolver;
import io.github.shiftinglabs.shifting.agent.core.SentWords;
import io.github.shiftinglabs.shifting.agent.core.StartAgentTurnCommand;
import io.github.shiftinglabs.shifting.agent.core.SteerAgentTurnCommand;
import io.github.shiftinglabs.shifting.agent.core.StoreAgentAttachmentCommand;
import io.github.shiftinglabs.shifting.agent.core.TaskBranches;
import io.github.shiftinglabs.shifting.agent.core.TaskCompletion;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TaskState;
import io.github.shiftinglabs.shifting.agent.core.TaskWorktree;
import io.github.shiftinglabs.shifting.agent.core.TemporaryRoots;
import io.github.shiftinglabs.shifting.agent.core.TitleSource;
import io.github.shiftinglabs.shifting.agent.core.TurnId;
import io.github.shiftinglabs.shifting.agent.core.TurnMemory;
import io.github.shiftinglabs.shifting.agent.core.TurnStart;
import io.github.shiftinglabs.shifting.agent.core.TurnState;
import io.github.shiftinglabs.shifting.agent.core.TurnSubagents;
import io.github.shiftinglabs.shifting.agent.core.UnsequencedAgentEvent;
import io.github.shiftinglabs.shifting.agent.core.UpdateAgentTaskDefaultsCommand;
import io.github.shiftinglabs.shifting.agent.core.WorktreeMutationClaim;
import io.github.shiftinglabs.shifting.agent.core.WorktreeService;
import io.github.shiftinglabs.shifting.agent.core.WorktreeSnapshot;
import io.github.shiftinglabs.shifting.agent.core.store.TaskLogStore;
import io.github.shiftinglabs.shifting.agent.spi.AgentAttachment;
import io.github.shiftinglabs.shifting.agent.spi.AgentCommandPolicy;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.AgentPermissionPolicy;
import io.github.shiftinglabs.shifting.agent.spi.AgentPermissionScope;
import io.github.shiftinglabs.shifting.agent.spi.AgentProviderUnavailableException;
import io.github.shiftinglabs.shifting.agent.spi.AgentSessionRef;
import io.github.shiftinglabs.shifting.agent.spi.AgentTurnFailureKind;
import io.github.shiftinglabs.shifting.agent.spi.AgentUnavailableException;
import io.github.shiftinglabs.shifting.agent.spi.CodeQueryBridge;
import io.github.shiftinglabs.shifting.agent.spi.DevelopmentQuestion;
import io.github.shiftinglabs.shifting.agent.spi.DevelopmentResultReport;
import io.github.shiftinglabs.shifting.agent.spi.ProviderApprovalRequest;
import io.github.shiftinglabs.shifting.agent.spi.ProviderTurnRef;
import io.github.shiftinglabs.shifting.agent.spi.ReviewBridge;
import io.github.shiftinglabs.shifting.agent.spi.ReviewTool;
import io.github.shiftinglabs.shifting.agent.spi.SessionAccess;
import io.github.shiftinglabs.shifting.agent.spi.ToolGroup;
import io.github.shiftinglabs.shifting.core.domain.RuleAuthorization;
import io.github.shiftinglabs.shifting.core.domain.WorkRef;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.Flow;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.util.concurrent.Uninterruptibles.awaitUninterruptibly;
import static com.google.common.util.concurrent.Uninterruptibles.sleepUninterruptibly;
import static io.github.shiftinglabs.shifting.agent.core.AgentTaskFixtures.created;
import static io.github.shiftinglabs.shifting.agent.core.AgentTaskFixtures.tool;
import static io.github.shiftinglabs.shifting.agent.core.SentWords.typed;
import static io.github.shiftinglabs.shifting.agent.core.SentWords.untyped;
import static io.github.shiftinglabs.shifting.agent.spi.ProviderAgentEventSource.root;
import static io.github.shiftinglabs.shifting.agent.spi.ProviderApprovalRequest.Decision.DENY;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

class TestDefaultAgentTurnService
{
    private static final Instant NOW = Instant.parse("2026-08-16T00:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    @TempDir
    private Path temporaryDirectory;

    private InMemoryAgentStores stores;
    private FileAgentResourceService resources;
    private TaskLogStore logs;
    private DefaultAgentEventService events;
    private DefaultAgentMetricsService metrics;
    private RecordingApprovalService approvals;
    private ScheduledExecutorService scheduler;
    private DeterministicAgent driver;
    private AgentTask task;
    private DefaultAgentTaskService taskService;
    private DefaultAgentTurnService service;
    private Optional<TestLanes> scopedLanes = Optional.empty();
    private AgentRuntimeRegistry runtimeRegistry;
    private FixedWorktreeService worktrees;
    private final AtomicReference<String> managedInstructions = new AtomicReference<>("");
    private final List<AgentTask> instructionTasks = new CopyOnWriteArrayList<>();
    private final Set<String> reviewTasks = ConcurrentHashMap.newKeySet();
    private final Set<String> issueBoundTasks = ConcurrentHashMap.newKeySet();
    private final Set<String> memoryTasks = ConcurrentHashMap.newKeySet();
    private final Set<String> contextlessReviewTasks = ConcurrentHashMap.newKeySet();
    private boolean codeQueryUnavailable;
    private TaskWorktree queriedWorktree;
    private Optional<Consumer<DevelopmentTurnCompletion>> developmentListener = Optional.empty();
    private Consumer<TaskId> stopChildren = ignored -> {};
    private BiConsumer<AgentTask, AgentTurn> developmentAccepted = (acceptedTask, turn) -> {};
    private ReviewTurnInputResolver reviewTurnInput = (task, turn, message, _) -> message;
    private UnaryOperator<AgentTask> idleWorktreePreparation = task -> task;

    @BeforeEach
    void setUp()
    {
        stores = new InMemoryAgentStores();
        resources = new FileAgentResourceService(temporaryDirectory.resolve("runtime"));
        driver = new DeterministicAgent();
        Path worktree = temporaryDirectory.resolve("worktree").toAbsolutePath();
        worktrees = new FixedWorktreeService(worktree);
        taskService = new DefaultAgentTaskService(stores, worktrees, resources, lanes(driver), CLOCK);
        TaskId taskId = TaskId.random();
        task = taskService.create(new CreateAgentTaskCommand(
                taskId,
                "workspace-a",
                DeterministicAgent.LANE_ID,
                new RepositoryIdentity("shifting", "shifting"),
                "0123456789012345678901234567890123456789",
                TaskBranches.generate(taskId, "user", "Lifecycle test"),
                "Lifecycle test",
                new AgentTaskDefaults(Optional.of("model-a"), Optional.of("low"), AgentPermissionPolicy.AUTO)));
        logs = new InMemoryTaskLogStore();
        events = new DefaultAgentEventService(logs, stores, stores, CLOCK);
        metrics = new DefaultAgentMetricsService(stores, stores, logs, CLOCK);
        approvals = new RecordingApprovalService();
        scheduler = Executors.newSingleThreadScheduledExecutor();
        runtimeRegistry = new AgentRuntimeRegistry(stores, ignored -> {}, ignored -> false, true);
        service = service(driver, runtimeRegistry);
    }

    @Test
    void requiresRepositoryWritePermissionBeforePreparingADevelopmentTurn()
    {
        useScopedLanes().repositoryAccess((subject, write) -> {
            assertThat(subject).isEqualTo(task.id());
            assertThat(write).isTrue();
            throw new AgentUnavailableException("Repository write access denied");
        });
        idleWorktreePreparation = _ -> {
            throw new AssertionError("Must check repository access before preparing the worktree");
        };

        assertThatThrownBy(() -> service.start(command("first", "key-1")))
                .isInstanceOf(AgentUnavailableException.class)
                .hasMessage("Repository write access denied");
        assertThat(stores.list(task.id())).isEmpty();
    }

    @Test
    void sharedCheckoutClaimsExcludeDeveloperAndReviewerInBothDirections()
    {
        TaskId reviewerId = TaskId.random();
        AgentTask reviewer = created(reviewerId, false, "Reviewer", TitleSource.USER, task.laneId(),
                task.taskWorktree().orElseThrow(), task.defaults(), NOW);
        stores.insert(reviewer);
        resources.allocate(reviewerId);
        assertThat(runtimeRegistry.taskLock(reviewerId)).isSameAs(runtimeRegistry.taskLock(task.id()));
        service.claimLocalRun(task.id(), "developer-build");
        assertThatThrownBy(() -> service.claimLocalRun(reviewerId, "review-build")).isInstanceOf(AgentConflictException.class).hasMessageContaining("shared working copy");
        service.releaseLocalRun(task.id(), "developer-build");
        service.claimLocalRun(reviewerId, "review-build");
        AgentRuntimeRegistry restarted = new AgentRuntimeRegistry(stores, ignored -> {}, ignored -> false, true);
        assertThat(restarted.taskLock(reviewerId)).isSameAs(restarted.taskLock(task.id()));
        assertThatThrownBy(() -> service(driver, restarted).claimLocalRun(task.id(), "developer-build"))
                .isInstanceOf(AgentConflictException.class).hasMessageContaining("shared working copy");
        service.releaseLocalRun(reviewerId, "review-build");
        service.start(new StartAgentTurnCommand(reviewerId, typed("Review the edits"), ImmutableList.of(), "shared-review"));
        assertThat(planned(reviewerId).scope().access()).isEqualTo(SessionAccess.REVIEW_READ_ONLY);
    }

    @Test
    void aReviewSessionCarriesTheScopeShiftingFinds()
    {
        TaskId reviewerId = TaskId.random();
        stores.insert(created(reviewerId, false, "Reviewer", TitleSource.USER, task.laneId(), task.taskWorktree().orElseThrow(), task.defaults(), NOW));
        resources.allocate(reviewerId);
        reviewTasks.add(reviewerId.toString());
        // A borrowed checkout never publishes, so an issue binding protects nothing there.
        issueBoundTasks.add(reviewerId.toString());
        List<Boolean> writes = new CopyOnWriteArrayList<>();
        useScopedLanes().repositoryAccess((subject, write) -> {
            assertThat(subject).isEqualTo(reviewerId);
            writes.add(write);
        });

        service.start(new StartAgentTurnCommand(reviewerId, typed("Review the edits"), ImmutableList.of(), "shared-review"));

        assertThat(writes).containsOnly(false);
        assertThat(planned(reviewerId).scope())
                .isEqualTo(AgentCommandPolicy.apply(new AgentPermissionScope(AgentPermissionPolicy.AUTO, SessionAccess.REVIEW_READ_ONLY, true, false)
                        .withReadOnlySubagents(true).withNoSubagents(true).withApproveEveryEdit(true)));
        // Claude's own reviewer checks every command of a review, against the review's rules.
        assertThat(planned(reviewerId).scope().reviewSandboxedCommands()).isTrue();
        // A reviewer in a borrowed checkout keeps its review tools and the code query, which only reads, and nothing else.
        assertThat(driver.openedContexts().getLast().options().tools()).extracting(Tool::name).containsExactly("review_get_context", CodeQueryBridge.TOOL_NAME);
        assertThat(driver.openedContexts().getLast().options().instructions().orElse("")).contains("Review privately");
        // Nobody answers a review's questions, and a borrowed checkout gets no network. A review in a borrowed checkout
        // works alone; one in its own checkout may start helpers, which only read.
        assertThat(driver.openedContexts().getLast().options().questions().isPresent()).isFalse();
        assertThat(driver.openedContexts().getLast().options().network()).isFalse();
        // A push is refused before any card, with the reason the agent is told; an experiment still asks.
        ApprovalHandler reviewApprovals = driver.openedContexts().getLast().options().approvals();
        Decision push = reviewApprovals.decide(command("git push origin HEAD")).toCompletableFuture().join();
        assertThat(push.kind()).isEqualTo(Decision.Kind.DENY);
        assertThat(push.reason()).hasValueSatisfying(reason -> assertThat(reason).contains("cannot push"));
        assertThat(approvals.requests).isEmpty();
        reviewApprovals.decide(command("git add TestExperiment.java"));
        assertThat(approvals.requests).hasSize(1);
    }

    /** What Shifting planned for the task's open session; the agent gives its driver only what the agent API carries. */
    private TaskSessions.Key planned(TaskId taskId)
    {
        return runtimeRegistry.session(taskId).orElseThrow().key();
    }

    private static Approval command(String command)
    {
        return new Approval.Command(Source.root(), "Allow command", ImmutableSet.of(Decision.Kind.ALLOW_ONCE, Decision.Kind.DENY), command, Path.of("/work"), true,
                ImmutableList.of());
    }

    /** A request the provider would make while a turn runs; it offers only a denial. */
    private static Approval statusApproval()
    {
        return new Approval.Command(Source.root(), "Run command", ImmutableSet.of(Decision.Kind.DENY), "git status", Path.of("/work"), false, ImmutableList.of());
    }

    @Test
    void aReviewInItsOwnCheckoutStartsOnlyReadOnlyHelpers()
    {
        reviewTasks.add(task.id().toString());

        service.start(new StartAgentTurnCommand(task.id(), typed("Review the change"), ImmutableList.of(), "own-review"));

        AgentPermissionScope scope = planned(task.id()).scope();
        assertThat(scope.access()).isEqualTo(SessionAccess.FULL);
        assertThat(scope.readOnlySubagents()).isTrue();
        assertThat(scope.noSubagents()).isFalse();
        // Its experiments stay uncommitted, and the code under review builds inside the sandbox.
        assertThat(scope.commits()).isFalse();
        assertThat(scope.unsandboxedCommands()).isEmpty();
        assertThat(scope.unixSockets()).isNotEmpty();
    }

    @Test
    void aReviewWithoutContextForItsHelpersWorksAlone()
    {
        reviewTasks.add(task.id().toString());
        contextlessReviewTasks.add(task.id().toString());

        service.start(new StartAgentTurnCommand(task.id(), typed("Review the change"), ImmutableList.of(), "contextless-review"));

        assertThat(driver.openedContexts().getLast().options().subagents()).isEqualTo(SessionOptions.Subagents.NONE);
    }

    @Test
    void anIssueBoundTaskPublishesOnlyThroughShifting()
    {
        issueBoundTasks.add(task.id().toString());

        service.start(new StartAgentTurnCommand(task.id(), typed("Fix the bug"), ImmutableList.of(), "issue-turn"));

        FakeAgent.Opened context = driver.openedContexts().getLast();
        assertThat(planned(task.id()).scope())
                .isEqualTo(AgentCommandPolicy.apply(new AgentPermissionScope(AgentPermissionPolicy.AUTO, SessionAccess.FULL, false, true).withNetwork(true).withWebSearch(true)
                        .withCommits(true)
                        .withUnsandboxedCommands(ImmutableList.of("mvn *", "./mvnw *", "mvnd *"))
                        .withUnixSockets(ImmutableList.of("/var/run/docker.sock", "~/.docker/run/docker.sock", "~/.orbstack/run/docker.sock"))
                        .withWritableRoots(ImmutableList.<Path>builder()
                                .addAll(BuildCacheRoots.writableRoots(ImmutableMap.of("HOME", temporaryDirectory.toString())))
                                .addAll(TemporaryRoots.temporary(ImmutableMap.of()))
                                .build())));
        // An issue-bound task's reviewer refuses publication, but its sandboxed commands run unchecked.
        assertThat(planned(task.id()).scope().reviewSandboxedCommands()).isFalse();
        // The user attends their own task's turn, so the agent may ask them; its builds may download dependencies.
        assertThat(context.options().questions().isPresent()).isTrue();
        assertThat(context.options().network()).isTrue();
        assertThat(context.options().instructions().orElse("")).contains("Request publication\nthrough Shifting, including when the user asks you to push");
    }

    @Test
    void aCiRepairInTheSharedCheckoutCanWriteIt()
    {
        TaskId repairId = TaskId.random();
        stores.insert(created(repairId, false, "CI Autofix", TitleSource.USER, task.laneId(), task.taskWorktree().orElseThrow(),
                AgentTaskDefaults.forPermission(AgentPermissionPolicy.CI_AUTOFIX), NOW));
        resources.allocate(repairId);

        service.start(new StartAgentTurnCommand(repairId, typed("Fix CI"), ImmutableList.of(), "ci-repair"));

        assertThat(driver.openedContexts().getLast().options().access()).isEqualTo(Access.WORKSPACE_WRITE);
        // An unattended repair has nobody to answer a question, but it builds.
        assertThat(driver.openedContexts().getLast().options().questions().isPresent()).isFalse();
        assertThat(driver.openedContexts().getLast().options().network()).isTrue();
        assertThat(driver.openedContexts().getLast().options().webSearch()).isFalse();
        assertThat(driver.openedContexts().getLast().options().subagents()).isEqualTo(SessionOptions.Subagents.NONE);
        assertThat(driver.openedContexts().getLast().options().fixedSandbox()).isTrue();
        // Nobody attends it, so it leaves nothing in the host's temporary folders for a later build to run.
        assertThat(driver.openedContexts().getLast().options().writableRoots())
                .containsExactlyElementsOf(BuildCacheRoots.writableRoots(ImmutableMap.of("HOME", temporaryDirectory.toString())));
    }

    @Test
    void aCherryPickHasItsRuleAnswerEveryCommandWithoutACard()
    {
        TaskId cherryPickId = TaskId.random();
        stores.insert(created(cherryPickId, false, "Cherry-pick", TitleSource.USER, task.laneId(), task.taskWorktree().orElseThrow(),
                AgentTaskDefaults.forPermission(AgentPermissionPolicy.CHERRY_PICK), NOW));
        resources.allocate(cherryPickId);

        service.start(new StartAgentTurnCommand(cherryPickId, typed("Resolve the conflict"), ImmutableList.of(), "cherry-pick"));

        FakeAgent.Opened context = driver.openedContexts().getLast();
        assertThat(context.options().approveEveryCommand()).isTrue();
        // It downloads nothing, so no build cache is writable.
        assertThat(context.options().writableRoots()).isEmpty();
        Decision push = context.options().approvals().decide(command("git push")).toCompletableFuture().join();
        assertThat(push.kind()).isEqualTo(Decision.Kind.DENY);
        assertThat(push.reason()).contains("Cherry-pick tasks allow only the expected fixup-shaped history change");
        assertThat(approvals.requests).isEmpty();
    }

    @Test
    void aReviewBetweenItsTurnsKeepsTheSharedCheckoutFromTheDeveloper()
    {
        TaskId reviewerId = TaskId.random();
        stores.insert(created(reviewerId, false, "Reviewer", TitleSource.USER, task.laneId(), task.taskWorktree().orElseThrow(), task.defaults(), NOW));
        resources.allocate(reviewerId);
        AtomicBoolean reviewing = new AtomicBoolean(true);
        runtimeRegistry = new AgentRuntimeRegistry(stores, ignored -> {}, other -> other.id().equals(reviewerId) && reviewing.get(), true);
        service = service(driver, runtimeRegistry);

        assertThatThrownBy(() -> service.start(command("Fix the finding", "fix-1")))
                .isInstanceOf(AgentConflictException.class).hasMessageContaining("shared working copy is in use by Reviewer");
        // The review's own next step still starts.
        service.start(new StartAgentTurnCommand(reviewerId, typed("Validate"), ImmutableList.of(), "review-step"));
        driver.complete("validated");
        reviewing.set(false);

        assertThat(service.start(command("Fix the finding", "fix-1")).state()).isEqualTo(TurnState.RUNNING);
    }

    @Test
    void inputQueuedBehindAReviewStartsWhenTheReviewLetsGo()
    {
        TaskId reviewerId = TaskId.random();
        stores.insert(created(reviewerId, false, "Reviewer", TitleSource.USER, task.laneId(), task.taskWorktree().orElseThrow(), task.defaults(), NOW));
        resources.allocate(reviewerId);
        AtomicBoolean reviewing = new AtomicBoolean(true);
        runtimeRegistry = new AgentRuntimeRegistry(stores, ignored -> {}, other -> other.id().equals(reviewerId) && reviewing.get(), true);
        service = service(driver, runtimeRegistry);

        service.enqueue(new QueueAgentInputCommand(task.id(), taskService.get(task.id()).version(), typed("Fix the finding"), ImmutableList.of(), "fix-1", Optional.empty()));
        service.startQueuedAfterReview(task.id());
        assertThat(driver.commands()).isEmpty();
        reviewing.set(false);
        service.startQueuedAfterReview(task.id());
        assertThat(driver.commands()).extracting(started -> started.input().text()).containsExactly("Fix the finding");

        // Input behind the developer's own turn keeps waiting, rather than pausing, for a review that took the copy in between.
        service.enqueue(new QueueAgentInputCommand(task.id(), taskService.get(task.id()).version(), typed("Then this"), ImmutableList.of(), "fix-2", Optional.empty()));
        reviewing.set(true);
        driver.complete("fixed");
        assertThat(service.queued(task.id())).extracting(QueuedAgentInput::state).containsExactly(QueuedAgentInput.State.QUEUED);
        reviewing.set(false);
        service.startQueuedAfterReview(task.id());
        assertThat(driver.commands()).extracting(started -> started.input().text()).containsExactly("Fix the finding", "Then this");
    }

    @AfterEach
    void tearDown()
    {
        scheduler.shutdownNow();
    }

    private static final class FixedWorktreeService
            implements WorktreeService
    {
        private final Path worktree;
        private int cleanupCalls;
        private boolean dirty;
        private Consumer<TaskWorktree> onCleanup = ignored -> {
            throw new UnsupportedOperationException();
        };
        private Consumer<TaskWorktree> onDelete = ignored -> {
            throw new UnsupportedOperationException();
        };

        private FixedWorktreeService(Path worktree)
        {
            this.worktree = worktree;
        }

        @Override
        public Path ownedCheckout(TaskWorktree worktree)
        {
            return worktree.canonicalWorktree();
        }

        @Override
        public TaskWorktree provision(ProvisionWorktreeCommand command)
        {
            return new TaskWorktree(
                    command.taskId(),
                    command.workspaceId(),
                    command.physicalRepository(),
                    worktree.resolve(command.taskId().toString()),
                    command.generatedBranch(),
                    command.startCommit());
        }

        @Override
        public WorktreeSnapshot inspect(TaskWorktree worktree)
        {
            return new WorktreeSnapshot(worktree, worktree.startCommit(), dirty, false, dirty);
        }

        @Override
        public boolean hasUnpublishedCommits(WorktreeSnapshot snapshot, Set<String> publishedHeads)
        {
            throw new UnsupportedOperationException();
        }

        @Override
        public void delete(TaskWorktree worktree)
        {
            onDelete.accept(worktree);
        }

        @Override
        public void cleanup(TaskWorktree worktree)
        {
            cleanupCalls++;
            onCleanup.accept(worktree);
        }
    }

    @Test
    void describesTheSettingsAStartedTurnActuallyRecords()
    {
        AgentTurnSettings described = service.effectiveSettings(task.id());
        AgentTurn started = service.start(command("first", "key-1"));

        // The surface that shows the user what is about to run must not be able to disagree with
        // what starting it snapshots, so both go through one derivation.
        AgentTurnSettings recorded = started.settings().orElseThrow();
        assertThat(described.model()).isEqualTo(recorded.model());
        assertThat(described.effort()).isEqualTo(recorded.effort());
        assertThat(described.permissionPolicy()).isEqualTo(recorded.permissionPolicy());
        assertThat(described.maximumRuntime()).isEqualTo(recorded.maximumRuntime());
        // Attachments belong to a message, so a described turn carries none.
        assertThat(described.attachments()).isEmpty();
    }

    @Test
    void refusesToDescribeSettingsForATaskThatDoesNotExist()
    {
        assertThatThrownBy(() -> service.effectiveSettings(TaskId.random()))
                .isInstanceOf(AgentTaskNotFoundException.class);
    }

    @Test
    void trustsCreationReadinessOnlyForTheFreshInteractiveFirstTurn()
    {
        AgentTask interactive = interactiveTask("First request");
        int probesAfterCreation = driver.probeCount();
        driver.readiness(AgentStatus.Readiness.SIGN_IN_REQUIRED);

        AgentTurn first = service.start(StartAgentTurnCommand.trustedInitialInteractiveTurn(interactive.id(), typed("First request"), ImmutableList.of(), "create-key"));

        assertThat(first.state()).isEqualTo(TurnState.RUNNING);
        assertThat(driver.probeCount()).isEqualTo(probesAfterCreation);
        driver.complete("done");

        assertThatThrownBy(() -> service.start(new StartAgentTurnCommand(interactive.id(), typed("Later request"), ImmutableList.of(), "later-key")))
                .isInstanceOf(AgentProviderUnavailableException.class);
        assertThat(driver.probeCount()).isEqualTo(probesAfterCreation + 1);
    }

    @Test
    void rejectsTaskCreationReadinessForANonInteractiveTask()
    {
        int probesBeforeStart = driver.probeCount();

        assertThatThrownBy(() -> service.start(StartAgentTurnCommand.trustedInitialInteractiveTurn(task.id(), typed("First request"), ImmutableList.of(), "create-key")))
                .isInstanceOf(InvalidAgentRequestException.class)
                .hasMessageContaining("fresh interactive task");

        assertThat(driver.probeCount()).isEqualTo(probesBeforeStart);
        assertThat(stores.list(task.id())).isEmpty();
    }

    @Test
    void anOldCodexConversationKeepsItsReadToolsButNotRootOnlyOnes()
    {
        memoryTasks.add(task.id().toString());
        service.start(command("first", "key-1"));
        assertThat(driver.openedContexts().getLast().options().tools()).extracting(Tool::name)
                .containsExactly("read_memory", "save_memory", CodeQueryBridge.TOOL_NAME);
        driver.complete("first done");

        // This lane's saved conversation uses Codex's first tool contract, which cannot gain a root-only tool.
        service.start(command("second", "key-2"));
        assertThat(driver.resumed()).hasValueSatisfying(reference -> assertThat(reference.contractVersion()).isEqualTo(1));
        assertThat(driver.openedContexts().getLast().options().tools()).extracting(Tool::name).containsExactly("read_memory", CodeQueryBridge.TOOL_NAME);
    }

    @Test
    void reusesAPassedReadinessCheckForASendButNeverAFailedOne()
    {
        AdvancingClock clock = new AdvancingClock(NOW.plusMillis(1));
        metrics = new DefaultAgentMetricsService(stores, stores, logs, clock);
        service = service(driver, runtimeRegistry, events, approvals, clock);
        int probesBefore = driver.probeCount();

        service.start(command("first", "key-1"));
        driver.complete("first done");
        service.start(command("second", "key-2"));
        driver.complete("second done");
        assertThat(driver.probeCount()).isEqualTo(probesBefore + 1);

        clock.advance(Duration.ofMinutes(10));
        driver.readiness(AgentStatus.Readiness.SIGN_IN_REQUIRED);
        assertThatThrownBy(() -> service.start(command("third", "key-3"))).isInstanceOf(AgentProviderUnavailableException.class);
        driver.readiness(AgentStatus.Readiness.READY);
        assertThat(service.start(command("third", "key-3")).state()).isEqualTo(TurnState.RUNNING);
        assertThat(driver.probeCount()).isEqualTo(probesBefore + 3);
    }

    @Test
    void checksReadinessBeforeTakingTheTaskLock()
            throws Exception
    {
        CountDownLatch checking = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        driver.beforeProbe(() -> {
            checking.countDown();
            awaitUninterruptibly(release);
        });
        CompletableFuture<AgentTurn> started = CompletableFuture.supplyAsync(() -> service.start(command("first", "key-1")));
        assertThat(checking.await(5, TimeUnit.SECONDS)).isTrue();

        // A retry looks its key up under the task lock first; a slow provider check must not hold that lock.
        assertThat(CompletableFuture.supplyAsync(() -> service.findTurnByIdempotencyKey(task.id(), "key-1")).get(5, TimeUnit.SECONDS)).isEmpty();

        release.countDown();
        assertThat(started.get(5, TimeUnit.SECONDS).state()).isEqualTo(TurnState.RUNNING);
    }

    @Test
    void checksExpiringCallerAuthorityAfterReadinessBeforeAcceptingATurn()
            throws Exception
    {
        CountDownLatch checking = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicBoolean allowed = new AtomicBoolean(true);
        driver.beforeProbe(() -> {
            checking.countDown();
            awaitUninterruptibly(release);
        });
        CompletableFuture<AgentTurn> started = CompletableFuture.supplyAsync(() -> service.start(command("follow-up", "phone-key"), () -> {
            if (!allowed.get()) {
                throw new IllegalStateException("Caller authority expired");
            }
        }));
        try {
            assertThat(checking.await(5, TimeUnit.SECONDS)).isTrue();
            allowed.set(false);
        }
        finally {
            release.countDown();
        }
        assertThatThrownBy(() -> started.get(5, TimeUnit.SECONDS)).hasCauseInstanceOf(IllegalStateException.class);
        assertThat(service.findTurnByIdempotencyKey(task.id(), "phone-key")).isEmpty();
        assertThat(driver.commands()).isEmpty();
    }

    @Test
    void alreadyAcceptedKeyDoesNotRequireRenewedCallerAuthority()
    {
        AgentTurn accepted = service.start(command("follow-up", "phone-key"));
        assertThat(service.start(command("follow-up", "phone-key"), () -> {
            throw new IllegalStateException("Caller authority expired");
        }).id()).isEqualTo(accepted.id());
        assertThat(driver.commands()).hasSize(1);
    }

    @Test
    void aKeyNamesOneMessageWhicheverWayItIsSent()
    {
        AgentTurn sent = service.start(command("first", "draft-1"));

        // Queue or Steer after a Send whose answer was lost must not run the same message twice.
        assertThatThrownBy(() -> service.enqueue(new QueueAgentInputCommand(
                task.id(), taskService.get(task.id()).version(), typed("first"), ImmutableList.of(), "draft-1", Optional.empty())))
                .isInstanceOf(AgentConflictException.class).hasMessage(DefaultAgentTurnService.ALREADY_SENT);
        assertThatThrownBy(() -> service.steer(new SteerAgentTurnCommand(sent.id(), typed("first"), ImmutableList.of(), "draft-1")))
                .isInstanceOf(AgentConflictException.class).hasMessage(DefaultAgentTurnService.ALREADY_SENT);
        service.enqueue(new QueueAgentInputCommand(task.id(), taskService.get(task.id()).version(), typed("second"), ImmutableList.of(), "draft-2", Optional.empty()));
        assertThatThrownBy(() -> service.start(command("second", "draft-2")))
                .isInstanceOf(AgentConflictException.class).hasMessage(DefaultAgentTurnService.ALREADY_SENT);
        driver.complete("first done");
        driver.complete("second done");
        assertThat(driver.commands()).extracting(started -> started.input().text()).containsExactly("first", "second");

        // Input known never to have reached the agent frees its key.
        driver.failNextStart();
        assertThatThrownBy(() -> service.start(command("third", "draft-3"))).isInstanceOf(AgentUnavailableException.class);
        service.start(command("fourth", "draft-4"));
        assertThat(service.enqueue(new QueueAgentInputCommand(task.id(), taskService.get(task.id()).version(), typed("third"), ImmutableList.of(), "draft-3",
                Optional.empty())).state())
                .isEqualTo(QueuedAgentInput.State.QUEUED);
    }

    @Test
    void pausesAQueuedInputThatNothingWillStart()
    {
        List<Runnable> queueStarts = new ArrayList<>();
        service = service(driver, runtimeRegistry, events, approvals, CLOCK, queueStarts::add);
        TaskId reviewerId = TaskId.random();
        stores.insert(created(reviewerId, false, "Reviewer", TitleSource.USER, task.laneId(), task.taskWorktree().orElseThrow(), task.defaults(), NOW));
        resources.allocate(reviewerId);
        service.start(command("first", "key-1"));
        QueuedAgentInput queued = service.enqueue(new QueueAgentInputCommand(
                task.id(), taskService.get(task.id()).version(), typed("Next"), ImmutableList.of(), "queued", Optional.empty()));
        driver.complete("first done");

        // A run on the shared working copy took it between the turn's end and the queue start; its end starts nothing.
        service.claimLocalRun(reviewerId, "review-build");
        queueStarts.forEach(Runnable::run);

        QueuedAgentInput paused = stores.find(queued.id()).orElseThrow();
        assertThat(paused.state()).isEqualTo(QueuedAgentInput.State.PAUSED);
        assertThat(paused.pauseReason().orElseThrow()).startsWith("Not started: ").contains("shared working copy");
        service.releaseLocalRun(reviewerId, "review-build");
        assertThat(service.resumeQueued(task.id()).state()).isEqualTo(TurnState.RUNNING);
    }

    @Test
    void runsMultipleTurnsInOneSessionAndRoutesSynchronousUsage()
    {
        // The first turn's usage arrives while the agent takes the turn.
        driver.afterStart(() -> driver.emitUsage(usage(4, 1, 2)));
        AgentTurn first = service.start(command("first", "key-1"));
        driver.afterStart(() -> {});
        assertThat(first.state()).isEqualTo(TurnState.RUNNING);
        assertThat(events.readAfter(task.id(), 0, 100))
                .filteredOn(event -> event.type() == AgentEventPayload.Kind.USAGE)
                .hasSize(1);
        assertThat(metrics.taskTotals(task.id()).inputTokens()).isEqualTo(4);
        driver.complete("first response");
        assertThat(service.get(first.id()).state()).isEqualTo(TurnState.COMPLETED);
        assertThat(stores.find(task.id()).orElseThrow().worktreeMutationClaim()).isEmpty();
        assertThat(stores.outboxEntries())
                .filteredOn(entry -> entry.turnId().equals(Optional.of(first.id())))
                .filteredOn(entry -> entry.payload() instanceof AgentEventOutboxPayload.Inline inline
                        && inline.payload() instanceof AgentEventPayload.Lifecycle lifecycle
                        && lifecycle.phase() == AgentEventPayload.LifecyclePhase.TURN_COMPLETED)
                .hasSize(1);

        AgentTurn repeated = service.start(command("ignored", "key-1"));
        assertThat(repeated.id()).isEqualTo(first.id());

        AgentTurn second = service.start(command("second", "key-2"));
        driver.complete("second response");

        assertThat(service.get(second.id()).state()).isEqualTo(TurnState.COMPLETED);
        assertThat(driver.openedReferences())
                .hasSize(2)
                .allSatisfy(reference -> assertThat(reference).isEqualTo(driver.openedReferences().getFirst()));
        assertThat(driver.commands())
                .extracting(started -> started.input().text())
                .containsExactly("first", "second");
        assertThat(stores.find(task.id()).orElseThrow().metrics().inputTokens()).isEqualTo(4);
        assertThat(events.readAfter(task.id(), 0, 100))
                .filteredOn(event -> event.type() == AgentEventPayload.Kind.USER_MESSAGE)
                .extracting(event -> ((AgentEventPayload.UserMessage) event.payload()).text())
                .containsExactly("first", "second");
        assertThat(events.readAfter(task.id(), 0, 100))
                .filteredOn(event -> event.type() == AgentEventPayload.Kind.ASSISTANT_MESSAGE)
                .extracting(event -> ((AgentEventPayload.AssistantMessage) event.payload()).text())
                .containsExactly("first response", "second response");
    }

    @Test
    void recoversTheIdleBranchBeforeAcceptingTheNextTurnAndBuildingItsProviderContext()
    {
        service.start(command("First", "first"));
        driver.complete("Done");
        String branch = "user/shifting/recovered-branch";
        AtomicInteger preparations = new AtomicInteger();
        idleWorktreePreparation = current -> {
            assertThat(stores.findActive(current.id())).isEmpty();
            assertThat(current.worktreeMutationClaim()).isEmpty();
            assertThat(runtimeRegistry.unverifiedClose(current.id())).isEmpty();
            assertThat(driver.commands()).hasSize(1);
            preparations.incrementAndGet();
            managedInstructions.set("Current branch: " + branch);
            return stores.update(current.withBranch(branch, NOW));
        };

        long expectedVersion = stores.find(task.id()).orElseThrow().version();
        AgentTurn next = service.start(new StartAgentTurnCommand(task.id(), expectedVersion, typed("Continue"), ImmutableList.of(), "second"));

        assertThat(next.state()).isEqualTo(TurnState.RUNNING);
        assertThat(preparations).hasValue(1);
        assertThat(instructionTasks.getLast().taskWorktree().orElseThrow().generatedBranch()).isEqualTo(branch);
        assertThat(stores.find(task.id()).orElseThrow().taskWorktree().orElseThrow().generatedBranch()).isEqualTo(branch);
        assertThat(driver.openedContexts().getLast().options().workingDirectory()).isEqualTo(task.worktree());
        assertThat(driver.openedContexts().getLast().options().instructions().orElse("")).contains("Current branch: " + branch);
        assertThat(driver.commands()).extracting(started -> started.input().text()).containsExactly("First", "Continue");
        driver.complete("Done again");
    }

    @Test
    void rejectsAnExternallyStaleTaskVersionBeforeAttemptingIdleBranchRecovery()
    {
        long staleVersion = task.version();
        stores.update(task.withUpdatedAt(NOW));
        idleWorktreePreparation = current -> {
            throw new AssertionError("A stale caller must not repair or mutate this task");
        };

        assertThatThrownBy(() -> service.start(new StartAgentTurnCommand(task.id(), staleVersion, typed("Stale request"), ImmutableList.of(), "stale")))
                .isInstanceOf(AgentConflictException.class).hasMessageContaining("Task version changed");
        assertThat(stores.list(task.id())).isEmpty();
        assertThat(driver.openedContexts()).isEmpty();
    }

    @Test
    void neverPreparesTheIdleWorktreeWhileItsProviderTurnOrUnverifiedWriterStillOwnsIt()
    {
        AtomicInteger preparations = new AtomicInteger();
        idleWorktreePreparation = current -> {
            preparations.incrementAndGet();
            return current;
        };
        service.start(command("First", "first"));
        assertThat(preparations).hasValue(1);

        assertThatThrownBy(() -> service.start(command("While active", "second")))
                .isInstanceOf(AgentConflictException.class).hasMessageContaining("active turn");
        assertThat(preparations).hasValue(1);
        // The agent stops a process its turn left working before it reports; this one cannot be shown stopped.
        driver.failNextCloseVerification();
        driver.completeUnverified("Provider result without stop proof");

        assertThatThrownBy(() -> service.start(command("While unverified", "second")))
                .isInstanceOf(AgentConflictException.class).hasMessageContaining("claimed by TURN");
        assertThat(preparations).hasValue(1);
        assertThat(driver.commands()).hasSize(1);
    }

    @Test
    void aComposerProviderChangeAppliesOnlyToTheNextTurnWithAFreshSession()
    {
        DeterministicAgent nextDriver = new DeterministicAgent(new AgentLaneId("next-provider"));
        TestLanes both = lanes(driver, nextDriver);
        scopedLanes = Optional.of(both);
        taskService = new DefaultAgentTaskService(stores, worktrees, resources, both, CLOCK);
        service = service(driver, runtimeRegistry);
        AgentTurn first = service.start(command("Investigate", "first"));
        AgentTask running = taskService.get(task.id());
        AgentTaskDefaults selected = new AgentTaskDefaults(Optional.of("model-b"), Optional.of("high"), AgentPermissionPolicy.AUTO).withLaneId(nextDriver.id());
        taskService.updateDefaults(new UpdateAgentTaskDefaultsCommand(task.id(), running.version(), selected));

        assertThat(service.get(first.id()).settings().orElseThrow().model()).contains("model-a");
        assertThat(taskService.get(task.id()).laneId()).isEqualTo(driver.id());
        assertThat(nextDriver.openedContexts()).isEmpty();
        driver.complete("Investigation saved");
        AgentTurn second = service.start(command("Validate saved findings", "second"));

        assertThat(second.settings().orElseThrow().laneId()).contains(nextDriver.id());
        assertThat(second.settings().orElseThrow().model()).contains("model-b");
        assertThat(nextDriver.openedContexts()).singleElement().satisfies(context -> {
            assertThat(driver.resumed(context)).isEmpty();
            assertThat(context.options().workingDirectory()).isEqualTo(task.worktree());
            assertThat(context.options().model()).contains("model-b");
        });
        assertThat(taskService.get(task.id()).laneId()).isEqualTo(nextDriver.id());
        assertThat(service.get(first.id()).settings().orElseThrow().laneId()).contains(driver.id());
        assertThat(service.start(command("Duplicate", "second")).id()).isEqualTo(second.id());
        nextDriver.complete("Validated");
        service.start(command("Continue", "third"));
        assertThat(nextDriver.openedReferences()).hasSize(2).allSatisfy(reference -> assertThat(reference).isEqualTo(nextDriver.openedReferences().getFirst()));
    }

    @Test
    void referenceReuseStopsAtAProviderHandoff()
    {
        AgentTurn first = service.start(command("First", "first"));
        driver.complete("Done");
        AgentTurn previous = service.get(first.id());
        AgentTurn current = AgentTurn.accepted(TurnId.random(), task.id(), "second", previous.settings().orElseThrow().withLaneId(new AgentLaneId("different-provider")), NOW);
        assertThat(ReviewTurnInputResolver.stillInConversation(ImmutableList.of(previous, current), turn -> true)).isEmpty();
        AgentTurn sameProvider = AgentTurn.accepted(TurnId.random(), task.id(), "same", previous.settings().orElseThrow(), NOW);
        assertThat(ReviewTurnInputResolver.stillInConversation(ImmutableList.of(previous, sameProvider), turn -> true)).contains(previous);
    }

    @Test
    void queuedInputKeepsItsSelectedProviderWhenTheComposerChangesAgain()
    {
        DeterministicAgent nextDriver = new DeterministicAgent(new AgentLaneId("queued-provider"));
        TestLanes both = lanes(driver, nextDriver);
        scopedLanes = Optional.of(both);
        taskService = new DefaultAgentTaskService(stores, worktrees, resources, both, CLOCK);
        service = service(driver, runtimeRegistry);
        service.start(command("First", "first"));
        taskService.updateDefaults(new UpdateAgentTaskDefaultsCommand(task.id(), taskService.get(task.id()).version(), task.defaults().withLaneId(nextDriver.id())));
        QueuedAgentInput queued = service.enqueue(new QueueAgentInputCommand(
                task.id(), taskService.get(task.id()).version(), typed("Next"), ImmutableList.of(), "queued", Optional.empty()));
        taskService.updateDefaults(new UpdateAgentTaskDefaultsCommand(task.id(), taskService.get(task.id()).version(), task.defaults().withLaneId(driver.id())));
        driver.complete("First done");

        assertThat(nextDriver.commands()).singleElement().satisfies(started -> assertThat(started.input().text()).isEqualTo("Next"));
        assertThat(queued.settings().laneId()).contains(nextDriver.id());
        nextDriver.complete("Next done");
        service.start(command("Third", "third"));
        assertThat(driver.resumed()).isEmpty();
        assertThat(taskService.get(task.id()).laneId()).isEqualTo(driver.id());
    }

    @Test
    void persistsTypedProviderFailureOnTheTerminalTurn()
    {
        AgentTurn turn = service.start(command("first", "key-1"));

        driver.fail("Claude sign-in required", AgentTurnFailureKind.AUTHENTICATION_REQUIRED);

        AgentTurn failed = service.get(turn.id());
        assertThat(failed.state()).isEqualTo(TurnState.FAILED);
        assertThat(failed.failureKind()).contains(AgentTurnFailureKind.AUTHENTICATION_REQUIRED);
        assertThat(stores.find(task.id()).orElseThrow().worktreeMutationClaim()).isEmpty();
    }

    @Test
    void retriesAPassingProviderFailureInTheSameTurn()
    {
        List<Duration> waits = new ArrayList<>();
        service.retryWait((wait, retry) -> {
            waits.add(wait);
            retry.run();
        });
        AgentTurn turn = service.start(command("first", "key-1"));
        AgentSessionRef thread = taskService.get(task.id()).sessionReference().orElseThrow();

        driver.failTransiently("Selected model is at capacity.");

        // The turn carries on in a fresh session on the same thread, without a second copy of the user's message.
        assertThat(service.get(turn.id()).state()).isEqualTo(TurnState.RUNNING);
        assertThat(driver.resumed()).contains(thread);
        assertThat(driver.commands()).hasSize(2);
        assertThat(stores.list(task.id())).singleElement().extracting(AgentTurn::id).isEqualTo(turn.id());
        assertThat(driver.commands().getLast().input().text()).contains("Continue from where you stopped").doesNotContain("first");
        assertThat(waits).containsExactly(Duration.ofSeconds(10));
        assertThat(lifecycleMessages(AgentEventPayload.LifecyclePhase.RETRYING)).containsExactly("Retrying in 10 s (1 of 3)");

        driver.complete("done");

        assertThat(service.get(turn.id()).state()).isEqualTo(TurnState.COMPLETED);
        assertThat(stores.find(task.id()).orElseThrow().worktreeMutationClaim()).isEmpty();
    }

    @Test
    void retriesAddEachAttemptsReportedUsageOnceToTheTurnAndTranscript()
    {
        service.retryWait((wait, retry) -> retry.run());
        AgentTurn turn = service.start(command("first", "key-1"));
        driver.emitUsage(new Usage(100, 5, 20, Optional.of(new BigDecimal("0.10"))));
        driver.failTransiently("At capacity");
        driver.emitUsage(new Usage(20, 1, 3, Optional.of(new BigDecimal("0.02"))));
        driver.emitUsage(new Usage(40, 2, 6, Optional.of(new BigDecimal("0.04"))));
        driver.failTransiently("At capacity");
        driver.emitUsage(new Usage(2, 0, 1, Optional.of(new BigDecimal("0.01"))));
        driver.complete("done");

        AgentMetrics total = service.get(turn.id()).metrics();
        assertThat(total.inputTokens()).isEqualTo(142);
        assertThat(total.cachedInputTokens()).isEqualTo(7);
        assertThat(total.outputTokens()).isEqualTo(27);
        assertThat(total.cost()).contains(new BigDecimal("0.15"));
        assertThat(metrics.taskTotals(task.id()).inputTokens()).isEqualTo(142);
        assertThat(events.readAfter(task.id(), 0, 100)).extracting(AgentEventEnvelope::payload)
                .filteredOn(AgentEventPayload.UsageUpdated.class::isInstance)
                .extracting(value -> ((AgentEventPayload.UsageUpdated) value).inputTokens())
                .containsExactly(100L, 120L, 140L, 142L);
    }

    @Test
    void failsWithAHintAfterThreeRetriesOfAPassingFailure()
    {
        List<Duration> waits = new ArrayList<>();
        service.retryWait((wait, retry) -> {
            waits.add(wait);
            retry.run();
        });
        AgentTurn turn = service.start(command("first", "key-1"));

        for (int attempt = 0; attempt < 4; attempt++) {
            driver.failTransiently("Selected model is at capacity.");
        }

        AgentTurn failed = service.get(turn.id());
        assertThat(failed.state()).isEqualTo(TurnState.FAILED);
        assertThat(failed.terminalReason()).contains("Selected model is at capacity. Still failing after 3 retries. Send a message to try again, or pick another model.");
        assertThat(failed.failureKind()).isEmpty();
        assertThat(waits).containsExactly(Duration.ofSeconds(10), Duration.ofSeconds(30), Duration.ofSeconds(90));
        assertThat(driver.commands()).hasSize(4);
        assertThat(lifecycleMessages(AgentEventPayload.LifecyclePhase.RETRYING))
                .containsExactly("Retrying in 10 s (1 of 3)", "Retrying in 30 s (2 of 3)", "Retrying in 90 s (3 of 3)");
        assertThat(stores.find(task.id()).orElseThrow().worktreeMutationClaim()).isEmpty();
    }

    @Test
    void cancelEndsATurnWaitingToRetryAndSteeringIsRefused()
    {
        List<Runnable> pending = new ArrayList<>();
        service.retryWait((wait, retry) -> pending.add(retry));
        AgentTurn turn = service.start(command("first", "key-1"));
        driver.failTransiently("Selected model is at capacity.");

        AgentInputDelivery steer = service.steer(new SteerAgentTurnCommand(turn.id(), typed("more"), ImmutableList.of(), "steer-1"));
        AgentTurn cancelled = service.cancel(turn.id());
        pending.forEach(Runnable::run);

        assertThat(steer.state()).isEqualTo(AgentInputDelivery.State.FAILED);
        assertThat(steer.failure()).hasValueSatisfying(failure -> assertThat(failure).contains("waiting to retry"));
        assertThat(cancelled.state()).isEqualTo(TurnState.CANCELLED);
        assertThat(cancelled.terminalReason()).contains("Stopped while waiting to retry");
        assertThat(driver.commands()).hasSize(1);
        assertThat(driver.steers()).isEmpty();
        assertThat(stores.find(task.id()).orElseThrow().worktreeMutationClaim()).isEmpty();
    }

    @Test
    void stoppingTheRuntimeEndsATurnWaitingToRetry()
    {
        List<Runnable> pending = new ArrayList<>();
        service.retryWait((wait, retry) -> pending.add(retry));
        AgentTurn turn = service.start(command("first", "key-1"));
        driver.failTransiently("Selected model is at capacity.");

        AgentTask stopped = service.stopRuntime(task.id(), service.stopImpact(task.id()).generation());
        pending.forEach(Runnable::run);

        assertThat(stopped.worktreeMutationClaim()).isEmpty();
        assertThat(service.get(turn.id()).state()).isEqualTo(TurnState.CANCELLED);
        assertThat(driver.commands()).hasSize(1);
    }

    private List<String> lifecycleMessages(AgentEventPayload.LifecyclePhase phase)
    {
        return events.readAfter(task.id(), 0, 100).stream()
                .map(AgentEventEnvelope::payload)
                .filter(payload -> payload instanceof AgentEventPayload.Lifecycle lifecycle && lifecycle.phase() == phase)
                .map(payload -> ((AgentEventPayload.Lifecycle) payload).message())
                .collect(toImmutableList());
    }

    @Test
    void snapshotsSubmissionAutomationWithoutChangingTaskDefaultsOrQueuedWork()
    {
        AgentTask interactive = interactiveTask("Implement the change");
        DevelopmentAutomation automation = new DevelopmentAutomation(true, AutomationLevel.CI_FIX, Optional.of(AgentLaneId.CLAUDE_CLI));
        AgentTask configured = taskService.updateDefaults(new UpdateAgentTaskDefaultsCommand(
                interactive.id(), interactive.version(), interactive.defaults().withDevelopmentAutomation(automation)));
        AgentTurn first = service.start(new StartAgentTurnCommand(configured.id(), configured.version(), typed("first"), ImmutableList.of(), "automation-1")
                .withDevelopmentAutomation(Optional.of(DevelopmentAutomation.LOCAL_ONLY.forDevelopment())));
        QueuedAgentInput queued = service.enqueue(new QueueAgentInputCommand(
                configured.id(), taskService.get(configured.id()).version(), typed("second"), ImmutableList.of(), "automation-queue", Optional.empty()));
        AgentTask current = taskService.get(configured.id());
        taskService.updateDefaults(new UpdateAgentTaskDefaultsCommand(
                current.id(), current.version(), current.defaults().withDevelopmentAutomation(DevelopmentAutomation.LOCAL_ONLY)));

        assertThat(first.settings().orElseThrow().developmentAutomation()).contains(DevelopmentAutomation.LOCAL_ONLY.forDevelopment());
        assertThat(queued.settings().developmentAutomation()).contains(automation);
        AgentTurn replay = service.start(new StartAgentTurnCommand(configured.id(), typed("different text"), ImmutableList.of(), "automation-1")
                .withDevelopmentAutomation(Optional.of(automation)));
        assertThat(replay.settings()).isEqualTo(first.settings());
        driver.complete("first done");

        assertThat(stores.findActive(configured.id()).orElseThrow().settings().orElseThrow().developmentAutomation()).contains(automation);
        assertThat(taskService.get(configured.id()).defaults().developmentAutomation()).contains(DevelopmentAutomation.LOCAL_ONLY);
        driver.complete("second done");
    }

    @Test
    void deepSeekTurnsUseNormalAutomationAndPreserveQueuedSettings()
    {
        AgentLaneId lane = new AgentLaneId("deepseek-key-11111111-1111-1111-1111-111111111111");
        driver = new DeterministicAgent(lane);
        taskService = new DefaultAgentTaskService(stores, worktrees, resources, lanes(driver), CLOCK);
        service = service(driver, runtimeRegistry);
        TaskId taskId = TaskId.random();
        AgentTask deepSeek = taskService.createInteractive(new CreateInteractiveAgentTaskCommand(
                taskId, "workspace-a", lane, new RepositoryIdentity("shifting", "shifting"),
                "0123456789012345678901234567890123456789",
                TaskBranches.generate(taskId, "user", "DeepSeek task"), "DeepSeek task",
                new AgentTaskDefaults(Optional.of("deepseek-flash"), Optional.of("high"), AgentPermissionPolicy.AUTO)
                        .withDevelopmentAutomation(DevelopmentAutomation.DEFAULT),
                "deepseek-fingerprint", Optional.empty(), false));

        assertThat(service.effectiveSettings(deepSeek.id()).developmentAutomation()).contains(DevelopmentAutomation.DEFAULT);

        AgentTurn first = service.start(new StartAgentTurnCommand(
                deepSeek.id(), typed("first"), ImmutableList.of(), "deepseek-first")
                .withDevelopmentAutomation(Optional.of(DevelopmentAutomation.LOCAL_ONLY.forDevelopment())));
        assertThat(first.settings().orElseThrow().developmentAutomation()).contains(DevelopmentAutomation.LOCAL_ONLY.forDevelopment());
        assertThat(driver.openedContexts().getLast().options().tools()).extracting(Tool::name).doesNotContain(CodeQueryBridge.TOOL_NAME);
        assertThat(driver.openedContexts().getLast().options().instructions().orElse(""))
                .contains("Commit finished development work: true", "Auto draft PR: false")
                .doesNotContain("Private local review");
        long version = taskService.get(deepSeek.id()).version();
        QueuedAgentInput queued = service.enqueue(new QueueAgentInputCommand(
                deepSeek.id(), version, typed("queued"), ImmutableList.of(), "deepseek-queue",
                Optional.of(DevelopmentAutomation.DEFAULT)));
        assertThat(queued.settings().developmentAutomation()).contains(DevelopmentAutomation.DEFAULT);

        AgentTask current = taskService.get(deepSeek.id());
        taskService.updateDefaults(new UpdateAgentTaskDefaultsCommand(
                deepSeek.id(), current.version(),
                new AgentTaskDefaults(Optional.of("deepseek-v4-pro"), current.defaults().effort(),
                        current.defaults().permissionPolicy(), current.defaults().serviceTier(),
                        current.defaults().developmentAutomation())));
        driver.unsupportedModel(Optional.of("deepseek-flash"));
        driver.complete("first done");
        assertThat(stores.find(queued.id()).orElseThrow().state()).isEqualTo(QueuedAgentInput.State.PAUSED);
        assertThat(stores.findActive(deepSeek.id())).isEmpty();
        assertThatThrownBy(() -> service.resumeQueued(deepSeek.id()))
                .isInstanceOf(AgentProviderUnavailableException.class).hasMessageContaining("model unavailable");
        driver.unsupportedModel(Optional.empty());
        AgentTurn resumed = service.resumeQueued(deepSeek.id());
        assertThat(resumed.settings().orElseThrow().model()).contains("deepseek-flash");
    }

    @Test
    void workflowTurnsCannotAcquireAnInteractiveAutomationOverride()
    {
        assertThatThrownBy(() -> service.start(command("first", "workflow-automation")
                .withDevelopmentAutomation(Optional.of(DevelopmentAutomation.DEFAULT))))
                .isInstanceOf(InvalidAgentRequestException.class).hasMessageContaining("interactive task");
        assertThat(stores.findActive(task.id())).isEmpty();
    }

    @Test
    void doesNotUseTheFirstAnswerAsTheTaskTitle()
    {
        AgentTask interactive = interactiveTask("Investigate the flaky cherry-pick preview test and fix the root cause.");
        assertThat(interactive.title()).isEqualTo("Investigate the flaky cherry-pick…");
        assertThat(interactive.titleSource()).isEqualTo(TitleSource.PROVISIONAL);

        service.start(new StartAgentTurnCommand(interactive.id(), typed("first"), ImmutableList.of(), "key-1"));
        driver.complete("The preview reads every commit body. Trimming it to the selection fixes the flake.");

        AgentTask afterFirstAnswer = stores.find(interactive.id()).orElseThrow();
        assertThat(afterFirstAnswer.title()).isEqualTo(interactive.title());
        assertThat(afterFirstAnswer.titleSource()).isEqualTo(TitleSource.PROVISIONAL);
        assertThat(afterFirstAnswer.worktreeMutationClaim()).isEmpty();

        service.start(new StartAgentTurnCommand(interactive.id(), typed("second"), ImmutableList.of(), "key-2"));
        driver.complete("Done. Nothing else to rename.");

        assertThat(stores.find(interactive.id()).orElseThrow().title()).isEqualTo(interactive.title());
    }

    @Test
    void keepsAUserChosenTitleAcrossTurnCompletion()
    {
        AgentTask interactive = interactiveTask("Fix the flaky preview");
        service.start(new StartAgentTurnCommand(interactive.id(), typed("first"), ImmutableList.of(), "key-1"));
        long version = stores.find(interactive.id()).orElseThrow().version();
        taskService.rename(new RenameAgentTaskCommand(interactive.id(), version, "Preview flake"));

        driver.complete("The preview reads every commit body.");

        AgentTask after = stores.find(interactive.id()).orElseThrow();
        assertThat(after.title()).isEqualTo("Preview flake");
        assertThat(after.titleSource()).isEqualTo(TitleSource.USER);
    }

    @Test
    void worktreeSynchronizationHoldsMutationOwnershipAgainstConcurrentTurnAdmission()
            throws Exception
    {
        CompletableFuture<Void> attempted = new CompletableFuture<>();
        AtomicReference<CompletableFuture<AgentTurn>> competing = new AtomicReference<>();

        service.synchronizeWorktree(task.id(), task.version(), claimed -> {
            assertThat(claimed.worktreeMutationClaim()).hasValueSatisfying(claim -> assertThat(claim.kind()).isEqualTo(WorktreeMutationClaim.Kind.COMPLETION));
            assertThat(stores.find(task.id()).orElseThrow().worktreeMutationClaim()).isEqualTo(claimed.worktreeMutationClaim());
            assertThatThrownBy(() -> service.start(new StartAgentTurnCommand(task.id(), typed("Nested start"), ImmutableList.of(), "nested-sync-start")))
                    .isInstanceOf(AgentConflictException.class).hasMessageContaining("claimed");
            competing.set(CompletableFuture.supplyAsync(() -> {
                attempted.complete(null);
                return service.start(new StartAgentTurnCommand(task.id(), typed("Concurrent start"), ImmutableList.of(), "concurrent-sync-start"));
            }));
            attempted.orTimeout(5, TimeUnit.SECONDS).join();
            assertThatThrownBy(() -> competing.get().get(100, TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);
            assertThat(stores.findActive(task.id())).isEmpty();
        });

        assertThat(competing.get().get(5, TimeUnit.SECONDS).state()).isEqualTo(TurnState.RUNNING);
        driver.complete("Started after synchronization");
        assertThat(stores.find(task.id()).orElseThrow().worktreeMutationClaim()).isEmpty();
    }

    @Test
    void worktreeUpdatesRefreshTheTaskWithoutRevivingItsPreviousTurn()
    {
        service.start(command("First request", "before-worktree-save"));
        driver.complete("Done");
        AgentTask before = taskService.get(task.id());

        service.synchronizeWorktree(task.id(), before.version(), claimed -> {
            assertThat(worktreeEvents(task.id())).hasSize(1);
            assertThat(taskService.get(task.id()).version()).isEqualTo(claimed.version());
            assertThat(claimed.worktreeMutationClaim()).isPresent();
        });

        AgentTask after = taskService.get(task.id());
        assertThat(after.version()).isEqualTo(before.version() + 2);
        assertThat(worktreeEvents(task.id())).hasSize(2).allSatisfy(event -> assertThat(event.turnId()).isEmpty());
        assertThatThrownBy(() -> service.start(new StartAgentTurnCommand(task.id(), before.version(), typed("Amend and force push"), ImmutableList.of(), "after-save")))
                .isInstanceOf(AgentConflictException.class).hasMessageContaining("Task version changed");
        assertThat(service.findTurnByIdempotencyKey(task.id(), "after-save")).isEmpty();

        AgentTurn accepted = service.start(new StartAgentTurnCommand(task.id(), after.version(), typed("Amend and force push"), ImmutableList.of(), "after-save"));
        assertThat(service.start(new StartAgentTurnCommand(task.id(), before.version(), typed("Amend and force push"), ImmutableList.of(), "after-save"))).isEqualTo(accepted);
        assertThat(driver.commands()).extracting(started -> started.input().text()).containsExactly("First request", "Amend and force push");
    }

    @Test
    void failedWorktreeActionStillPublishesItsReleasedVersion()
    {
        assertThatThrownBy(() -> service.synchronizeWorktree(task.id(), task.version(), claimed -> {
            assertThat(worktreeEvents(task.id())).hasSize(1);
            throw new IllegalStateException("Cannot save this file");
        })).hasMessage("Cannot save this file");

        assertThat(taskService.get(task.id()).worktreeMutationClaim()).isEmpty();
        assertThat(taskService.get(task.id()).version()).isEqualTo(task.version() + 2);
        assertThat(worktreeEvents(task.id())).hasSize(2).allSatisfy(event -> assertThat(event.turnId()).isEmpty());
    }

    @Test
    void worktreeClaimAndRefreshRollBackTogetherBeforeTheAction()
    {
        stores.failOutboxInsert(AgentEventPayload.Kind.LIFECYCLE, new AgentStorageException("Cannot record refresh"));
        AtomicInteger writes = new AtomicInteger();

        assertThatThrownBy(() -> service.synchronizeWorktree(task.id(), task.version(), claimed -> writes.incrementAndGet()))
                .isInstanceOf(AgentStorageException.class).hasMessage("Cannot record refresh");

        assertThat(writes).hasValue(0);
        assertThat(taskService.get(task.id())).isEqualTo(task);
        assertThat(worktreeEvents(task.id())).isEmpty();
    }

    @Test
    void failedReleaseOutboxWriteKeepsTheOriginalErrorAndRetriesClaimCleanup()
    {
        assertThatThrownBy(() -> service.synchronizeWorktree(task.id(), task.version(), claimed ->
                stores.failOutboxInsert(AgentEventPayload.Kind.LIFECYCLE, new AgentStorageException("Cannot record released version"))))
                .isInstanceOf(AgentStorageException.class).hasMessage("Cannot record released version");

        assertThat(taskService.get(task.id()).worktreeMutationClaim()).isEmpty();
        assertThat(taskService.get(task.id()).version()).isEqualTo(task.version() + 2);
        assertThat(worktreeEvents(task.id())).hasSize(2);
    }

    @Test
    void failedLocalRunOutboxWriteDoesNotLeaveAnUnreportedClaim()
    {
        stores.failOutboxInsert(AgentEventPayload.Kind.LIFECYCLE, new AgentStorageException("Cannot record run claim"));
        assertThatThrownBy(() -> service.claimLocalRun(task.id(), "run-1"))
                .isInstanceOf(AgentStorageException.class).hasMessage("Cannot record run claim");
        assertThat(taskService.get(task.id())).isEqualTo(task);
        assertThat(worktreeEvents(task.id())).isEmpty();

        service.claimLocalRun(task.id(), "run-1");
        stores.failOutboxInsert(AgentEventPayload.Kind.LIFECYCLE, new AgentStorageException("Cannot record run release"));
        assertThatThrownBy(() -> service.releaseLocalRun(task.id(), "run-1"))
                .isInstanceOf(AgentStorageException.class).hasMessage("Cannot record run release");
        assertThat(taskService.get(task.id()).worktreeMutationClaim()).contains(WorktreeMutationClaim.localRun("run-1", NOW));
        assertThat(worktreeEvents(task.id())).hasSize(1);

        service.releaseLocalRun(task.id(), "run-1");
        assertThat(taskService.get(task.id()).worktreeMutationClaim()).isEmpty();
        assertThat(worktreeEvents(task.id())).hasSize(2);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void failedLocalRunRefreshDrainPreservesTheCommittedOwnershipAndCanReplay(boolean failRelease)
    {
        FailOnceDrainEventService failing = failLifecycleDrain(AgentEventPayload.LifecyclePhase.WORKTREE_UPDATED, !failRelease);
        service = service(driver, runtimeRegistry, failing);
        AgentTask claimed = service.claimLocalRun(task.id(), "run-1");
        assertThat(taskService.get(task.id()).worktreeMutationClaim()).isEqualTo(claimed.worktreeMutationClaim());
        assertThatThrownBy(() -> service.start(command("While running", "during-refresh-failure")))
                .isInstanceOf(AgentConflictException.class).hasMessage("A run is using this working copy");
        if (failRelease) {
            failing.failNextDrain();
        }
        service.releaseLocalRun(task.id(), "run-1");
        AgentTask released = taskService.get(task.id());
        assertThat(released.worktreeMutationClaim()).isEmpty();

        // A task request drains pending notifications before accepting a new turn.
        service.start(new StartAgentTurnCommand(task.id(), released.version(), typed("After the local run"), ImmutableList.of(), "after-local-run"));

        assertThat(worktreeEvents(task.id())).hasSize(2).allSatisfy(event -> assertThat(event.turnId()).isEmpty());
        assertThat(stores.outboxEntries()).allSatisfy(event -> assertThat(event.sequence()).isPresent());
        assertThat(driver.commands()).extracting(started -> started.input().text()).containsExactly("After the local run");
    }

    @Test
    void worktreeActionRetainsItsDurableClaimWhenTheRefreshCannotDrain()
    {
        FailOnceDrainEventService failing = failLifecycleDrain(AgentEventPayload.LifecyclePhase.WORKTREE_UPDATED, true);
        service = service(driver, runtimeRegistry, failing);
        AtomicInteger writes = new AtomicInteger();
        service.synchronizeWorktree(task.id(), task.version(), claimed -> {
            assertThat(taskService.get(task.id()).worktreeMutationClaim()).isEqualTo(claimed.worktreeMutationClaim());
            writes.incrementAndGet();
            failing.failNextDrain();
        });

        AgentTask saved = taskService.get(task.id());
        assertThat(writes).hasValue(1);
        assertThat(saved.worktreeMutationClaim()).isEmpty();
        assertThat(saved.version()).isEqualTo(task.version() + 2);
        service.start(new StartAgentTurnCommand(task.id(), saved.version(), typed("Continue"), ImmutableList.of(), "after-save-refresh-failure"));
        assertThat(worktreeEvents(task.id())).hasSize(2).allSatisfy(event -> assertThat(event.turnId()).isEmpty());
    }

    private List<AgentEventEnvelope> worktreeEvents(TaskId taskId)
    {
        return events.readAfter(taskId, 0, 100).stream()
                .filter(event -> event.payload() instanceof AgentEventPayload.Lifecycle lifecycle && lifecycle.phase() == AgentEventPayload.LifecyclePhase.WORKTREE_UPDATED)
                .collect(toImmutableList());
    }

    @Test
    void worktreeSynchronizationRejectsActiveQueuedAndClaimedTasks()
    {
        AtomicInteger calls = new AtomicInteger();
        Consumer<AgentTask> action = ignored -> calls.incrementAndGet();
        service.start(new StartAgentTurnCommand(task.id(), typed("Run review"), ImmutableList.of(), "sync-active"));
        assertThatThrownBy(() -> service.synchronizeWorktree(task.id(), taskService.get(task.id()).version(), action))
                .isInstanceOf(AgentConflictException.class).hasMessageContaining("active turn");
        service.enqueue(new QueueAgentInputCommand(task.id(), taskService.get(task.id()).version(), typed("Queued review"), ImmutableList.of(), "sync-queued", Optional.empty()));
        driver.fail("Stopped review", AgentTurnFailureKind.AUTHENTICATION_REQUIRED);
        assertThatThrownBy(() -> service.synchronizeWorktree(task.id(), taskService.get(task.id()).version(), action))
                .isInstanceOf(AgentConflictException.class).hasMessageContaining("queued input");
        service.removeQueued(task.id(), service.queued(task.id()).getFirst().id());
        WorktreeMutationClaim owner = new WorktreeMutationClaim(WorktreeMutationClaim.Kind.COMPLETION, "other-owner", NOW);
        AgentTask claimed = stores.update(taskService.get(task.id()).claimWorktreeMutation(owner, NOW));
        assertThatThrownBy(() -> service.synchronizeWorktree(task.id(), claimed.version(), action))
                .isInstanceOf(AgentConflictException.class).hasMessageContaining("claimed");
        assertThat(calls).hasValue(0);
        stores.update(claimed.releaseWorktreeMutation(owner, NOW));
    }

    @Test
    void localRunClaimExcludesTurnsQueuedInputAndOtherWritersUntilItsOwnerReleasesIt()
    {
        AgentTask claimed = service.claimLocalRun(task.id(), "run-1");
        assertThat(claimed.worktreeMutationClaim()).contains(WorktreeMutationClaim.localRun("run-1", NOW));
        assertThat(stores.find(task.id()).orElseThrow().worktreeMutationClaim()).isEqualTo(claimed.worktreeMutationClaim());

        assertThatThrownBy(() -> service.start(command("While running", "local-run-start")))
                .isInstanceOf(AgentConflictException.class).hasMessage("A run is using this working copy");
        assertThatThrownBy(() -> service.enqueue(new QueueAgentInputCommand(task.id(), claimed.version(), typed("Later"), ImmutableList.of(), "local-run-queue", Optional.empty())))
                .isInstanceOf(AgentConflictException.class).hasMessage("A run is using this working copy");
        assertThatThrownBy(() -> service.synchronizeWorktree(task.id(), claimed.version(), ignored -> {}))
                .isInstanceOf(AgentConflictException.class).hasMessage("A run is using this working copy");
        assertThatThrownBy(() -> service.claimLocalRun(task.id(), "run-2"))
                .isInstanceOf(AgentConflictException.class).hasMessage("A run is using this working copy");

        // Only the run that holds the claim releases it, and releasing twice is harmless.
        service.releaseLocalRun(task.id(), "run-2");
        assertThat(taskService.get(task.id()).worktreeMutationClaim()).isEqualTo(claimed.worktreeMutationClaim());
        service.releaseLocalRun(task.id(), "run-1");
        service.releaseLocalRun(task.id(), "run-1");
        assertThat(taskService.get(task.id()).worktreeMutationClaim()).isEmpty();
        assertThat(worktreeEvents(task.id())).hasSize(2).allSatisfy(event -> assertThat(event.turnId()).isEmpty());
    }

    @Test
    void localRunClaimFollowsTheTurnStartRulesWithoutProviderReadiness()
    {
        service.start(command("Run review", "local-run-active"));
        assertThatThrownBy(() -> service.claimLocalRun(task.id(), "run-1"))
                .isInstanceOf(AgentConflictException.class).hasMessageContaining("active turn");
        service.enqueue(new QueueAgentInputCommand(task.id(), taskService.get(task.id()).version(), typed("Queued review"), ImmutableList.of(), "local-run-queued",
                Optional.empty()));
        driver.fail("Stopped review", AgentTurnFailureKind.AUTHENTICATION_REQUIRED);
        assertThatThrownBy(() -> service.claimLocalRun(task.id(), "run-1"))
                .isInstanceOf(AgentConflictException.class).hasMessage("Remove or resume the queued question");
        service.removeQueued(task.id(), service.queued(task.id()).getFirst().id());
        WorktreeMutationClaim completion = new WorktreeMutationClaim(WorktreeMutationClaim.Kind.COMPLETION, "other-owner", NOW);
        AgentTask held = stores.update(taskService.get(task.id()).claimWorktreeMutation(completion, NOW));
        assertThatThrownBy(() -> service.claimLocalRun(task.id(), "run-1"))
                .isInstanceOf(AgentConflictException.class).hasMessage("Task worktree is claimed by COMPLETION");
        // A LOCAL_RUN release never touches another kind of claim.
        service.releaseLocalRun(task.id(), "other-owner");
        assertThat(taskService.get(task.id()).worktreeMutationClaim()).contains(completion);
        stores.update(held.releaseWorktreeMutation(completion, NOW));

        driver.failProbe(new IllegalStateException("A local run never probes the provider"));
        assertThat(service.claimLocalRun(task.id(), "run-1").worktreeMutationClaim().map(WorktreeMutationClaim::kind)).contains(WorktreeMutationClaim.Kind.LOCAL_RUN);
    }

    @Test
    void worktreeSynchronizationAcceptsItsRequestedVersionBeforeRecoveringTheBranch()
    {
        long expectedVersion = task.version();
        String branch = "user/shifting/recovered-review-branch";
        AtomicInteger preparations = new AtomicInteger();
        idleWorktreePreparation = current -> {
            assertThat(current.version()).isEqualTo(expectedVersion);
            assertThat(current.worktreeMutationClaim()).isEmpty();
            preparations.incrementAndGet();
            return stores.update(current.withBranch(branch, NOW));
        };
        AtomicBoolean inspected = new AtomicBoolean();

        service.synchronizeWorktree(task.id(), expectedVersion, claimed -> {
            assertThat(claimed.version()).isGreaterThan(expectedVersion);
            assertThat(claimed.taskWorktree().orElseThrow().generatedBranch()).isEqualTo(branch);
            assertThat(claimed.worktreeMutationClaim().orElseThrow().kind()).isEqualTo(WorktreeMutationClaim.Kind.COMPLETION);
            inspected.set(true);
        });

        assertThat(preparations).hasValue(1);
        assertThat(inspected).isTrue();
        AgentTask current = taskService.get(task.id());
        assertThat(current.worktreeMutationClaim()).isEmpty();
        assertThat(current.taskWorktree().orElseThrow().generatedBranch()).isEqualTo(branch);
    }

    @Test
    void worktreeSynchronizationRejectsAStaleCallerBeforeRecoveringOrClaimingTheBranch()
    {
        long staleVersion = task.version();
        AgentTask changed = stores.update(task.withUpdatedAt(NOW));
        idleWorktreePreparation = current -> {
            throw new AssertionError("A stale worktree request must not perform internal recovery");
        };

        assertThatThrownBy(() -> service.synchronizeWorktree(task.id(), staleVersion, claimed -> {
            throw new AssertionError("A stale worktree request must not run its action");
        })).isInstanceOf(AgentConflictException.class).hasMessageContaining("Task version changed");
        assertThat(taskService.get(task.id())).isEqualTo(changed);
        assertThat(changed.worktreeMutationClaim()).isEmpty();
    }

    @Test
    void worktreeSynchronizationReleasesClaimOnSuccessAndFailure()
    {
        service.synchronizeWorktree(task.id(), task.version(), ignored -> {});
        AgentTask synchronizedTask = taskService.get(task.id());
        assertThat(synchronizedTask.worktreeMutationClaim()).isEmpty();
        assertThatThrownBy(() -> service.synchronizeWorktree(task.id(), task.version(), ignored -> {}))
                .isInstanceOf(AgentConflictException.class).hasMessageContaining("version changed");

        AgentTask development = interactiveTask("Develop a feature");
        assertThatThrownBy(() -> service.synchronizeWorktree(development.id(), development.version(), claimed -> {
            assertThat(claimed.worktreeMutationClaim()).isPresent();
            throw new IllegalStateException("Git move failed");
        })).hasMessage("Git move failed");
        AgentTask retained = taskService.get(development.id());
        assertThat(retained.worktreeMutationClaim()).isEmpty();
    }

    @Test
    void worktreeSynchronizationRejectsActiveAndQueuedWork()
    {
        AgentTask development = interactiveTask("Develop a feature");
        service.start(new StartAgentTurnCommand(development.id(), typed("Run tests"), ImmutableList.of(), "private-running"));
        assertThatThrownBy(() -> service.synchronizeWorktree(development.id(), taskService.get(development.id()).version(), ignored -> {}))
                .isInstanceOf(AgentConflictException.class).hasMessageContaining("active turn");
        service.enqueue(new QueueAgentInputCommand(development.id(), taskService.get(development.id()).version(), typed("Later"), ImmutableList.of(), "private-later",
                Optional.empty()));
        driver.fail("Test execution failed", AgentTurnFailureKind.AUTHENTICATION_REQUIRED);
        assertThatThrownBy(() -> service.synchronizeWorktree(development.id(), taskService.get(development.id()).version(), ignored -> {}))
                .isInstanceOf(AgentConflictException.class).hasMessageContaining("queued input");
        QueuedAgentInput queued = service.queued(development.id()).getFirst();
        service.removeQueued(development.id(), queued.id());
        service.synchronizeWorktree(development.id(), taskService.get(development.id()).version(), ignored -> {});
        assertThat(service.effectiveSettings(development.id()).developmentAutomation()).contains(DevelopmentAutomation.DEFAULT);
    }

    private AgentTask interactiveTask(String firstMessage)
    {
        TaskId taskId = TaskId.random();
        return taskService.createInteractive(new CreateInteractiveAgentTaskCommand(
                taskId,
                "workspace-a",
                DeterministicAgent.LANE_ID,
                new RepositoryIdentity("shifting", "shifting"),
                "0123456789012345678901234567890123456789",
                TaskBranches.generate(taskId, "user", firstMessage),
                firstMessage,
                new AgentTaskDefaults(Optional.of("model-a"), Optional.of("low"), AgentPermissionPolicy.AUTO),
                "test-creation-fingerprint", Optional.empty(), false));
    }

    @Test
    void handlesProviderCompletionThatPrecedesStartReturn()
    {
        approvals.beforeDeny(() -> awaitTaskLock(runtimeRegistry));
        driver.completeNextStart();

        AgentTurn completed = service.start(command("first", "key-1"));

        assertThat(completed.state()).isEqualTo(TurnState.COMPLETED);
        assertThat(completed.terminalReason()).isEmpty();
        assertThat(approvals.deniedTurns).containsExactly(completed.id());
        assertThat(runtimeRegistry.running(completed.id())).isEmpty();
    }

    @Test
    void commitsUsageMetricsWithTheirEventAndTheNextRunningTotalCoversAFailedWrite()
    {
        AgentTurn running = service.start(command("first", "key-1"));
        AgentTask taskBefore = stores.find(task.id()).orElseThrow();
        AgentTurn turnBefore = stores.find(running.id()).orElseThrow();
        stores.failOutboxInsert(AgentEventPayload.Kind.USAGE, new AgentStorageException("blocked usage outbox"));

        driver.emitUsage(usage(4, 1, 2));

        assertThat(stores.find(task.id())).contains(taskBefore);
        assertThat(stores.find(running.id())).contains(turnBefore);
        assertThat(events.readAfter(task.id(), 0, 100))
                .filteredOn(event -> event.type() == AgentEventPayload.Kind.USAGE)
                .isEmpty();

        // Each update is the turn's running total, so the next one carries what the failed write lost.
        driver.emitUsage(usage(7, 1, 3));

        assertThat(metrics.taskTotals(task.id()).inputTokens()).isEqualTo(7);
        assertThat(stores.find(running.id()).orElseThrow().metrics().inputTokens()).isEqualTo(7);
        assertThat(events.readAfter(task.id(), 0, 100))
                .filteredOn(event -> event.type() == AgentEventPayload.Kind.USAGE)
                .hasSize(1);
        driver.complete("done");
    }

    @Test
    void aStoppedSessionsUsageCannotChangeTheReplacementTurn()
    {
        AgentTurn first = service.start(command("First request", "usage-first"));
        FakeAgent.FakeTurn oldTurn = driver.turn();
        driver.emitUsage(usage(4, 1, 2));
        service.stopRuntime(task.id(), service.stopImpact(task.id()).generation());
        AgentTurn next = service.start(command("Next request", "usage-next"));
        AgentTask taskBefore = stores.find(task.id()).orElseThrow();
        AgentTurn firstBefore = stores.find(first.id()).orElseThrow();
        var eventsBefore = events.readAfter(task.id(), 0, 100);

        oldTurn.emit(new AgentEvent.UsageUpdate(Source.root(), usage(10, 3, 6)));

        assertThat(stores.find(task.id())).contains(taskBefore);
        assertThat(stores.find(first.id())).contains(firstBefore);
        assertThat(stores.find(next.id())).contains(next);
        assertThat(events.readAfter(task.id(), 0, 100)).isEqualTo(eventsBefore);

        driver.emitUsage(usage(7, 2, 3));
        assertThat(metrics.taskTotals(task.id()).inputTokens()).isEqualTo(11);
        assertThat(stores.find(next.id()).orElseThrow().metrics().inputTokens()).isEqualTo(7);
        driver.complete("Current request finished");
    }

    @Test
    void savesChildLifecycleAtomicallyBeforeAcknowledgementAndDoesNotLeakIntoTheNextTurn()
    {
        Source child = new Source(Optional.of("child"), Optional.empty(), Optional.of("Reviewer"));
        AgentEvent.Subagent started = new AgentEvent.Subagent(child, AgentEvent.Activity.STARTED);
        driver.afterStart(() -> driver.emit(started));
        AgentTurn first = service.start(command("Check changes", "children-1"));
        driver.afterStart(() -> {});
        FakeAgent.FakeTurn previous = driver.turn();
        assertThat(first.subagents().orElseThrow().children().getFirst().state()).isEqualTo(TurnSubagents.State.RUNNING);
        stores.failOutboxInsert(AgentEventPayload.Kind.LIFECYCLE, new AgentStorageException("blocked child outbox"));
        driver.emit(new AgentEvent.Subagent(child, AgentEvent.Activity.COMPLETED));
        assertThat(stores.find(first.id()).orElseThrow().subagents()).isEqualTo(first.subagents());
        driver.emit(new AgentEvent.Subagent(child, AgentEvent.Activity.COMPLETED));
        assertThat(stores.find(first.id()).orElseThrow().subagents().orElseThrow().children().getFirst().state()).isEqualTo(TurnSubagents.State.COMPLETED);
        driver.emit(started);
        driver.complete("Finished");
        assertThat(stores.find(first.id()).orElseThrow().subagents().orElseThrow().children().getFirst().state()).isEqualTo(TurnSubagents.State.UNKNOWN);
        AgentTurn next = service.start(command("Next request", "children-2"));
        assertThat(next.subagents()).isEmpty();
        previous.emit(started);
        assertThat(stores.find(next.id()).orElseThrow().subagents()).isEmpty();
        driver.complete("Finished");
    }

    @Test
    void replayedChildrenRemainTranscriptOnlyWhileAnotherChildCanReportLiveProgress()
    {
        AgentTurn running = service.start(command("Check changes", "child-replay"));
        Source child = new Source(Optional.of("old-child"), Optional.empty(), Optional.of("Old reviewer"));
        Source live = new Source(Optional.of("live-child"), Optional.empty(), Optional.of("Current reviewer"));
        driver.emit(new AgentEvent.Replay(Source.root(), AgentEvent.Activity.STARTED));
        driver.emit(new AgentEvent.Subagent(child, AgentEvent.Activity.STARTED));
        driver.emit(new AgentEvent.Subagent(child, AgentEvent.Activity.COMPLETED));
        driver.emit(new AgentEvent.Replay(Source.root(), AgentEvent.Activity.COMPLETED));
        assertThat(stores.find(running.id()).orElseThrow().subagents()).isEmpty();
        driver.emit(new AgentEvent.Replay(child, AgentEvent.Activity.STARTED));
        driver.emit(new AgentEvent.Subagent(child, AgentEvent.Activity.STARTED));
        driver.emit(new AgentEvent.Subagent(live, AgentEvent.Activity.STARTED));
        driver.emit(new AgentEvent.Replay(child, AgentEvent.Activity.COMPLETED));
        assertThat(stores.find(running.id()).orElseThrow().subagents().orElseThrow().children()).extracting(TurnSubagents.Child::id).containsExactly("live-child");
        driver.emit(new AgentEvent.Subagent(child, AgentEvent.Activity.STARTED));
        assertThat(stores.find(running.id()).orElseThrow().subagents().orElseThrow().children()).extracting(TurnSubagents.Child::id).containsExactly("live-child", "old-child");
        assertThat(events.readAfter(task.id(), 0, 100)).anySatisfy(event -> assertThat(event.source().providerThreadId()).contains("old-child"));
        driver.complete("Finished");
    }

    @Test
    void acceptsRootPlanBeforeProviderStartAcknowledgement()
    {
        List<AgentEvent.Step> items = ImmutableList.of(new AgentEvent.Step("Implement", AgentEvent.StepStatus.IN_PROGRESS));
        driver.afterStart(() -> {
            AgentTurn accepted = stores.findActive(task.id()).orElseThrow();
            assertThat(accepted.providerTurnReference()).isEmpty();
            driver.emit(new AgentEvent.Plan(Source.root(), items));
        });
        AgentTurn running = service.start(command("Implement", "early-plan"));
        assertThat(running.state()).isEqualTo(TurnState.RUNNING);
        assertThat(running.plan()).contains(saved(items));
        driver.complete("Finished");
    }

    @Test
    void persistsRootPlanProgressAtomicallyAndStartsTheNextTurnWithoutAPlan()
    {
        AgentTurn running = service.start(command("Implement and verify", "plan-1"));
        List<AgentEvent.Step> initial = ImmutableList.of(new AgentEvent.Step("Implement", AgentEvent.StepStatus.IN_PROGRESS));
        AgentEvent.Plan update = new AgentEvent.Plan(Source.root(), initial);
        stores.failOutboxInsert(AgentEventPayload.Kind.PLAN_UPDATED, new AgentStorageException("blocked plan outbox"));
        driver.emit(update);
        assertThat(stores.find(running.id()).orElseThrow().plan()).isEmpty();
        assertThat(events.readAfter(task.id(), 0, 100)).filteredOn(event -> event.type() == AgentEventPayload.Kind.PLAN_UPDATED).isEmpty();

        driver.emit(update);
        assertThat(stores.find(running.id()).orElseThrow().plan()).contains(saved(initial));
        List<AgentEvent.Step> completed = ImmutableList.of(new AgentEvent.Step("Implement", AgentEvent.StepStatus.COMPLETED));
        driver.emit(new AgentEvent.Plan(Source.root(), completed));
        assertThat(stores.find(running.id()).orElseThrow().plan()).contains(saved(completed));
        driver.emit(new AgentEvent.Plan(Source.root(), ImmutableList.of()));
        assertThat(stores.find(running.id()).orElseThrow().plan()).contains(ImmutableList.of());
        assertThat(events.readAfter(task.id(), 0, 100)).filteredOn(event -> event.type() == AgentEventPayload.Kind.PLAN_UPDATED).hasSize(3);
        driver.complete("Finished");
        assertThat(stores.find(running.id()).orElseThrow().plan()).contains(ImmutableList.of());
        AgentTurn next = service.start(command("Next request", "plan-2"));
        assertThat(next.plan()).isEmpty();
        driver.complete("Finished");
    }

    @Test
    void childPlansRemainScopedEventsAndStaleRootPlansCannotOverwriteTheSnapshot()
    {
        AgentTurn running = service.start(command("Implement and verify", "plan-scope"));
        List<AgentEvent.Step> rootItems = ImmutableList.of(new AgentEvent.Step("Implement", AgentEvent.StepStatus.IN_PROGRESS));
        driver.emit(new AgentEvent.Plan(Source.root(), rootItems));
        Source child = new Source(Optional.of("child-thread"), Optional.of("root-thread"), Optional.of("/reviewer"));
        List<AgentEvent.Step> childItems = ImmutableList.of(new AgentEvent.Step("Review", AgentEvent.StepStatus.PENDING));
        driver.emit(new AgentEvent.Plan(child, childItems));
        assertThat(stores.find(running.id()).orElseThrow().plan()).contains(saved(rootItems));
        assertThat(events.readAfter(task.id(), 0, 100)).filteredOn(event -> event.type() == AgentEventPayload.Kind.PLAN_UPDATED)
                .anySatisfy(event -> assertThat(event.source().parentProviderThreadId()).contains("root-thread"));

        driver.complete("Finished");
        assertThat(stores.find(running.id()).orElseThrow().plan()).contains(saved(rootItems));
    }

    @Test
    void commitsDevelopmentReadinessWithItsEventAndIgnoresAnOlderDuplicate()
    {
        AgentTask development = interactiveTask("Development");
        AgentTurn running = service.start(new StartAgentTurnCommand(development.id(), typed("Make the change"), ImmutableList.of(), "development")
                .withDevelopmentAutomation(Optional.of(DevelopmentAutomation.DEFAULT)));
        DevelopmentResultReport question = new DevelopmentResultReport(false, Optional.of("Which implementation?"));
        AgentEvent.ToolCall first = developmentReport(running, "report-1", question, Optional.empty());
        stores.failOutboxInsert(AgentEventPayload.Kind.DEVELOPMENT_RESULT, new AgentStorageException("blocked report outbox"));

        driver.emit(first);
        assertThat(stores.find(running.id()).orElseThrow().developmentResult()).isEmpty();
        assertThat(events.readAfter(development.id(), 0, 100)).filteredOn(event -> event.type() == AgentEventPayload.Kind.DEVELOPMENT_RESULT).isEmpty();

        driver.emit(first);
        driver.emit(first);
        assertThat(stores.find(running.id()).orElseThrow().developmentResult()).contains(question);
        assertThat(events.readAfter(development.id(), 0, 100)).filteredOn(event -> event.type() == AgentEventPayload.Kind.DEVELOPMENT_RESULT).hasSize(1);

        DevelopmentResultReport ready = new DevelopmentResultReport(true, Optional.empty());
        driver.emit(developmentReport(running, "report-2", ready, Optional.empty()));
        driver.emit(first);
        driver.complete("Finished");

        assertThat(stores.find(running.id()).orElseThrow().developmentResult()).contains(ready);
        assertThat(events.readAfter(development.id(), 0, 100)).filteredOn(event -> event.type() == AgentEventPayload.Kind.DEVELOPMENT_RESULT).hasSize(2);
    }

    @Test
    void ignoresDevelopmentReportsFromChildrenAndOtherTurns()
    {
        AgentTask development = interactiveTask("Development");
        AgentTurn running = service.start(new StartAgentTurnCommand(development.id(), typed("Make the change"), ImmutableList.of(), "development")
                .withDevelopmentAutomation(Optional.of(DevelopmentAutomation.DEFAULT)));
        DevelopmentResultReport ready = new DevelopmentResultReport(true, Optional.empty());
        // Each is shown as the tool call it was; none is this turn's report.
        driver.emit(developmentReport(running, "child-report", ready, Optional.of("root-thread")));
        driver.emit(reportCall(DevelopmentResultTool.receipt("another-turn", ready), Source.root(), "report-2"));
        assertThat(stores.find(running.id()).orElseThrow().developmentResult()).isEmpty();
        assertThat(events.readAfter(development.id(), 0, 100)).filteredOn(event -> event.type() == AgentEventPayload.Kind.TOOL).hasSize(2);
        driver.complete("Finished");
    }

    @Test
    void aReadyReportWithdrawsTheWarmSession()
    {
        driver.enableReuse();
        AgentTask development = interactiveTask("Development");
        AgentTurn question = service.start(new StartAgentTurnCommand(development.id(), typed("Which design?"), ImmutableList.of(), "warm-question")
                .withDevelopmentAutomation(Optional.of(DevelopmentAutomation.DEFAULT)));
        driver.emit(developmentReport(question, "question", new DevelopmentResultReport(false, Optional.of("Which design?")), Optional.empty()));
        driver.complete("Which design?");
        assertThat(runtimeRegistry.retained(development.id())).isTrue();

        AgentTurn ready = service.start(new StartAgentTurnCommand(development.id(), typed("The first one"), ImmutableList.of(), "warm-ready")
                .withDevelopmentAutomation(Optional.of(DevelopmentAutomation.DEFAULT)));
        driver.emit(developmentReport(service.get(ready.id()), "ready", new DevelopmentResultReport(true, Optional.empty()), Optional.empty()));
        driver.complete("Done");

        assertThat(stores.find(ready.id()).orElseThrow().developmentResult()).hasValueSatisfying(report -> assertThat(report.readyForDelivery()).isTrue());
        assertThat(runtimeRegistry.retained(development.id())).isFalse();
    }

    @Test
    void ordinaryTurnsCannotAcquireReadinessFromProviderEvents()
    {
        AgentTurn running = service.start(command("Discuss the code", "ordinary"));
        AgentEvent.ToolCall report = developmentReport(running, "report-1", new DevelopmentResultReport(true, Optional.empty()), Optional.empty());
        driver.emit(report);
        assertThat(stores.find(running.id()).orElseThrow().developmentResult()).isEmpty();
        driver.complete("Finished");
    }

    @Test
    void keepsATrustedReadOnlyQuestionFromCommittingWhenStartedOrQueued()
    {
        AgentTask development = interactiveTask("Development");
        AgentTurn question = service.start(new StartAgentTurnCommand(development.id(), typed("Why this design?"), ImmutableList.of(), "learning-question")
                .withDevelopmentAutomation(Optional.of(DevelopmentAutomation.LOCAL_ONLY)));
        QueuedAgentInput queued = service.enqueue(new QueueAgentInputCommand(development.id(), taskService.get(development.id()).version(),
                typed("And this test?"), ImmutableList.of(), "learning-queue", Optional.of(DevelopmentAutomation.LOCAL_ONLY)));

        assertThat(question.settings().orElseThrow().developmentAutomation()).contains(DevelopmentAutomation.LOCAL_ONLY);
        assertThat(queued.settings().developmentAutomation()).contains(DevelopmentAutomation.LOCAL_ONLY);
        assertThat(driver.openedContexts().getFirst().options().instructions().orElse(""))
                .contains("No automatic delivery is enabled for this turn").doesNotContain("Commit finished development work");
        driver.complete("Because");
        driver.complete("It covers the edge");
    }

    @Test
    void localOnlyInstructionsUseTheAcceptedSelectionWithoutRequiringAReportingTool()
    {
        AgentTask development = interactiveTask("Development");
        service.start(new StartAgentTurnCommand(development.id(), typed("Make the change"), ImmutableList.of(), "development")
                .withDevelopmentAutomation(Optional.of(DevelopmentAutomation.LOCAL_ONLY)));

        assertThat(driver.openedContexts().getFirst().options().instructions().orElse(""))
                .contains("No automatic delivery is enabled for this turn", "unless the user explicitly requests a commit, push, or PR update",
                        "does not change the task's development scope")
                .doesNotContain("report_development_result", "Private local review", "NEVER commit", "return to development");
        driver.complete("Finished");
    }

    @Test
    void localOnlyFeedbackDoesNotRestrictLaterDevelopmentOrQueuedPublication()
    {
        AgentTask development = interactiveTask("Development");
        service.start(new StartAgentTurnCommand(development.id(), typed("Explain this change"), ImmutableList.of(), "feedback")
                .withDevelopmentAutomation(Optional.of(DevelopmentAutomation.LOCAL_ONLY)));
        driver.complete("Explained");
        Optional<AgentSessionRef> reference = taskService.get(development.id()).sessionReference();

        AgentTurn publish = service.start(new StartAgentTurnCommand(development.id(), typed("Push and update the PR"), ImmutableList.of(), "publish"));
        QueuedAgentInput queued = service.enqueue(new QueueAgentInputCommand(development.id(), taskService.get(development.id()).version(),
                typed("Update the PR description too"), ImmutableList.of(), "publish-description", Optional.empty()));

        assertThat(publish.settings().orElseThrow().developmentAutomation()).contains(DevelopmentAutomation.DEFAULT);
        assertThat(queued.settings().developmentAutomation()).contains(DevelopmentAutomation.DEFAULT);
        assertThat(driver.resumed()).isEqualTo(reference);
        assertThat(driver.openedContexts().getLast().options().instructions().orElse(""))
                .contains("Commit finished development work: true").doesNotContain("Private local review", "NEVER commit", "return to development");
        reportReady(publish);
        driver.complete("Published");
        AgentTurn next = stores.findActive(development.id()).orElseThrow();
        assertThat(next.settings().orElseThrow().developmentAutomation()).contains(DevelopmentAutomation.DEFAULT);
        reportReady(next);
        driver.complete("Description updated");
    }

    @Test
    void automationInstructionsExplainFixedSettingsWhenUserTextConflicts()
    {
        AgentTask development = interactiveTask("Development");
        service.start(new StartAgentTurnCommand(development.id(), typed("Make the change but skip CI"), ImmutableList.of(), "development")
                .withDevelopmentAutomation(Optional.of(new DevelopmentAutomation(true, AutomationLevel.CI_FIX, Optional.empty()))));

        assertThat(driver.openedContexts().getFirst().options().instructions().orElse(""))
                .contains("Commit finished development work: true", "Auto draft PR: true", "Auto CI fix: true",
                        "accepted settings alone control subsequent delivery", "readyForDelivery=false",
                        "Preserve unfinished work and wait for the user's decision", "do not execute the conflicting step",
                        "review-before-publication hold does not prohibit authorized local commits", "Do not commit solely to enable review",
                        "Keep readyForDelivery=false until the publication hold is lifted",
                        "not a user instruction to skip later enabled steps")
                .doesNotContain("must change before resubmitting");
        driver.complete("Auto CI fix conflicts with skipping CI");
    }

    @Test
    void ownsDevelopmentAdmissionUntilSettledAndNeverDispatchesFromReplay()
    {
        List<DevelopmentTurnCompletion> completed = new ArrayList<>();
        enableDevelopment(completed::add);
        AgentTurn source = service.start(command("Change the code", "delivery-source"));
        reportReady(source);
        driver.complete("Done");

        assertThat(completed).hasSize(1);
        assertThat(completed.getFirst().providerQuiescent()).isTrue();
        assertThat(service.ownsDevelopmentContinuation(task.id(), source.id())).isTrue();
        assertThat(taskService.get(task.id()).developmentContinuationUnfinished()).isTrue();
        assertThatThrownBy(() -> service.start(command("Another change", "delivery-race"))).isInstanceOf(AgentConflictException.class);
        assertThatThrownBy(() -> service.enqueue(new QueueAgentInputCommand(
                task.id(), taskService.get(task.id()).version(), typed("Later"), ImmutableList.of(), "delivery-queue", Optional.empty())))
                .isInstanceOf(AgentConflictException.class);
        assertThatThrownBy(() -> completionService().complete(new CompleteAgentTaskCommand(task.id(), Optional.empty()))).isInstanceOf(AgentConflictException.class);
        assertThat(service.start(command("Replay", "delivery-source")).id()).isEqualTo(source.id());
        service.get(source.id());
        assertThat(completed).hasSize(1);

        service.finishDevelopmentContinuation(task.id(), source.id());

        assertThat(taskService.get(task.id()).developmentContinuationUnfinished()).isFalse();
        assertThat(runtimeRegistry.hasDevelopmentOwner(task.id())).isFalse();
        assertThat(events.readAfter(task.id(), 0, 100).getLast().payload())
                .isEqualTo(new AgentEventPayload.Lifecycle(AgentEventPayload.LifecyclePhase.DEVELOPMENT_AUTOMATION_UPDATED, "Development automation settled"));
        service.start(command("Local follow-up", "local-only").withDevelopmentAutomation(Optional.of(DevelopmentAutomation.LOCAL_ONLY.forDevelopment())));
        driver.complete("Done locally");
        assertThat(completed).hasSize(2);
        service.finishDevelopmentContinuation(task.id(), completed.getLast().turn().id());
    }

    @Test
    void heldContinuationLeavesItsWorkForTheNextDevelopmentTurn()
    {
        List<DevelopmentTurnCompletion> completed = new ArrayList<>();
        enableDevelopment(completed::add);
        AgentTurn source = service.start(command("Change the code", "held-source"));
        reportReady(source);
        driver.complete("Done");

        service.holdDevelopmentContinuation(task.id(), source.id(), "Waiting for the reviewer");

        AgentTask held = taskService.get(task.id());
        assertThat(held.developmentContinuationUnfinished()).isFalse();
        assertThat(held.developmentDeliveryPending()).isTrue();
        assertThat(runtimeRegistry.hasDevelopmentOwner(task.id())).isFalse();
        assertThat(events.readAfter(task.id(), 0, 100).getLast().payload())
                .isEqualTo(new AgentEventPayload.Lifecycle(AgentEventPayload.LifecyclePhase.DEVELOPMENT_AUTOMATION_UPDATED, "Waiting for the reviewer"));

        AgentTurn next = service.start(command("Answer the review", "held-next"));
        reportReady(next);
        driver.complete("Fixed");
        service.finishDevelopmentContinuation(task.id(), next.id());

        assertThat(taskService.get(task.id()).developmentDeliveryPending()).isFalse();
    }

    @Test
    void capturesUserAndQueuedTurnsBeforeProviderStartWithoutRecapturingGeneratedTurns()
    {
        List<TurnId> captured = new ArrayList<>();
        developmentAccepted = (acceptedTask, turn) -> {
            awaitTaskLock(runtimeRegistry);
            assertThat(driver.commands()).hasSize(captured.size());
            assertThat(stores.find(turn.id())).contains(turn);
            assertThat(acceptedTask.worktreeMutationClaim()).contains(WorktreeMutationClaim.turn(turn.id(), turn.createdAt()));
            assertThat(acceptedTask.developmentContinuationUnfinished()).isTrue();
            assertThat(events.readAfter(task.id(), 0, 100)).filteredOn(event -> event.turnId().equals(Optional.of(turn.id())))
                    .extracting(AgentEventEnvelope::payload).hasAtLeastOneElementOfType(AgentEventPayload.UserMessage.class);
            captured.add(turn.id());
        };
        enableDevelopment(ignored -> {});
        AgentTurn source = service.start(command("First", "capture-source"));
        assertThat(taskService.get(task.id()).developmentContinuationUnfinished()).isFalse();
        service.enqueue(new QueueAgentInputCommand(task.id(), taskService.get(task.id()).version(), typed("Second"), ImmutableList.of(), "capture-queue", Optional.empty()));
        assertThat(captured).containsExactly(source.id());
        reportReady(source);
        driver.complete("First done");

        assertThat(service.handoffDevelopmentContinuationToQueue(task.id(), source.id())).isTrue();
        AgentTurn queued = stores.findActive(task.id()).orElseThrow();
        assertThat(captured).containsExactly(source.id(), queued.id());
        reportReady(queued);
        driver.complete("Second done");
        service.startGeneratedTurn(task.id(), new DevelopmentTurnOrigin(DevelopmentTurnOrigin.Kind.AUTO_COMMIT, queued.id()), "Commit");
        reportReady(stores.findActive(task.id()).orElseThrow());
        driver.complete("Committed");

        assertThat(captured).containsExactly(source.id(), queued.id());
        assertThat(driver.commands()).hasSize(3);
        service.finishDevelopmentContinuation(task.id(), queued.id());
    }

    @ParameterizedTest
    @EnumSource(value = AgentTurnResult.State.class, names = {"FAILED", "INTERRUPTED", "CANCELLED"})
    void unsuccessfulDevelopmentTurnKeepsFilesAndHistoryAndAcceptsFreshWork(AgentTurnResult.State outcome)
            throws IOException
    {
        List<DevelopmentTurnCompletion> completed = new ArrayList<>();
        enableDevelopment(completed::add);
        Path file = Files.createDirectories(task.taskWorktree().orElseThrow().canonicalWorktree()).resolve("change.txt");
        Files.writeString(file, "Uncommitted work");
        worktrees.dirty = true;
        AgentTurn source = service.start(command("Change the code", "failed-development"));
        runtimeRegistry.running(source.id()).orElseThrow().completion().toCompletableFuture().complete(new AgentTurnResult(
                outcome, Optional.of("Request could not finish"), true));

        AgentTask retained = service.failDevelopmentContinuation(task.id(), source.id(), "Request could not finish");

        assertThat(retained.state()).isEqualTo(TaskState.OPEN);
        assertThat(retained.developmentContinuationUnfinished()).isFalse();
        assertThat(retained.worktreeMutationClaim()).isEmpty();
        assertThat(retained.worktreeRemovedAt()).isEmpty();
        assertThat(Files.readString(file)).isEqualTo("Uncommitted work");
        assertThat(worktrees.cleanupCalls).isZero();
        assertThat(events.readAfter(task.id(), 0, 100)).extracting(AgentEventEnvelope::payload)
                .contains(new AgentEventPayload.Lifecycle(AgentEventPayload.LifecyclePhase.DEVELOPMENT_AUTOMATION_UPDATED, "Automation stopped. Request could not finish"));
        assertThat(service.start(command("Do not replay", "failed-development")).id()).isEqualTo(source.id());
        assertThat(completed).hasSize(1);
        assertThat(driver.commands()).hasSize(1);

        developmentAccepted = (acceptedTask, turn) -> assertThatThrownBy(() ->
                service.failDevelopmentContinuation(task.id(), source.id(), "Late failure from the old request"))
                .isInstanceOf(AgentConflictException.class).hasMessageContaining("owner changed");
        AgentTurn next = service.start(command("Continue with these files", "fresh-development"));
        reportReady(next);
        driver.complete("Ready");

        assertThat(service.ownsDevelopmentContinuation(task.id(), next.id())).isTrue();
        assertThat(service.ownsDevelopmentContinuation(task.id(), source.id())).isFalse();
        assertThat(driver.openedContexts().getLast().options().workingDirectory()).isEqualTo(task.taskWorktree().orElseThrow().canonicalWorktree());
        assertThat(events.readAfter(task.id(), 0, 100)).filteredOn(event -> event.payload() instanceof AgentEventPayload.UserMessage)
                .extracting(event -> ((AgentEventPayload.UserMessage) event.payload()).text())
                .containsExactly("Change the code", "Continue with these files");
        assertThat(Files.readString(file)).isEqualTo("Uncommitted work");
        service.finishDevelopmentContinuation(task.id(), next.id());
    }

    @Test
    void deliveryFailureAfterSuccessfulTurnDoesNotStartItsQueuedInput()
    {
        enableDevelopment(completion -> service.failDevelopmentContinuation(task.id(), completion.turn().id(), "Publication failed"));
        AgentTurn source = service.start(command("Change the code", "publication-failure"));
        QueuedAgentInput queued = service.enqueue(new QueueAgentInputCommand(
                task.id(), taskService.get(task.id()).version(), typed("Queued follow-up"), ImmutableList.of(), "paused-followup", Optional.empty()));
        reportReady(source);

        driver.complete("Development done");

        assertThat(taskService.get(task.id()).state()).isEqualTo(TaskState.OPEN);
        assertThat(stores.find(queued.id()).orElseThrow().state()).isEqualTo(QueuedAgentInput.State.PAUSED);
        assertThat(driver.commands()).hasSize(1);
        assertThat(runtimeRegistry.hasDevelopmentOwner(task.id())).isFalse();
        assertThat(worktrees.cleanupCalls).isZero();
        assertThat(taskService.get(task.id()).developmentDeliveryPending()).isTrue();
        AgentTurn resumed = service.resumeQueued(task.id());
        developmentListener = Optional.of(ignored -> {});
        reportReady(resumed);
        driver.complete("Queued request finished");
        assertThat(service.ownsDevelopmentContinuation(task.id(), resumed.id())).isTrue();
        service.finishDevelopmentContinuation(task.id(), resumed.id());
        assertThat(taskService.get(task.id()).developmentDeliveryPending()).isFalse();
    }

    @Test
    void aStopWaitingForAnotherShutdownCannotStopTheNextRequest()
            throws Exception
    {
        enableDevelopment(ignored -> {});
        AgentTurn first = service.start(command("First request", "first-before-stop"));
        String generation = service.stopImpact(task.id()).generation();
        CompletableFuture<Void> secondEntered = new CompletableFuture<>();
        CompletableFuture<AgentTask> secondStop;
        AgentTurn next;
        synchronized (runtimeRegistry.stopLock(task.id())) {
            secondStop = CompletableFuture.supplyAsync(() -> {
                secondEntered.complete(null);
                return service.stopRuntime(task.id(), generation);
            });
            secondEntered.get(5, TimeUnit.SECONDS);
            assertThatThrownBy(() -> secondStop.get(100, TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);

            service.stopRuntime(task.id(), generation);
            next = service.start(command("Continue after Stop", "new-request-before-waiter"));
        }

        assertThatThrownBy(() -> secondStop.get(5, TimeUnit.SECONDS))
                .hasCauseInstanceOf(AgentConflictException.class).hasRootCauseMessage("Task runtime changed since the stop was confirmed: " + task.id());
        assertThat(service.get(first.id()).state()).isEqualTo(TurnState.INTERRUPTED);
        assertThat(service.get(next.id()).state()).isEqualTo(TurnState.RUNNING);
        assertThat(runtimeRegistry.session(task.id())).isPresent();
        reportReady(next);
        driver.complete("Done");
        assertThat(service.ownsDevelopmentContinuation(task.id(), next.id())).isTrue();
        service.finishDevelopmentContinuation(task.id(), next.id());
    }

    @Test
    void preparesReviewInputOnlyForTheProviderAfterAcceptance()
    {
        List<TurnId> prepared = new ArrayList<>();
        String reference = "\n<repository-context>Frozen reference ✓</repository-context>";
        reviewTurnInput = (acceptedTask, turn, message, _) -> {
            awaitTaskLock(runtimeRegistry);
            assertThat(turn.state()).isEqualTo(TurnState.ACCEPTED);
            assertThat(stores.find(turn.id())).contains(turn);
            assertThat(acceptedTask.worktreeMutationClaim()).contains(WorktreeMutationClaim.turn(turn.id(), turn.createdAt()));
            assertThat(driver.openedContexts()).isEmpty();
            assertThat(events.readAfter(task.id(), 0, 100))
                    .filteredOn(event -> event.type() == AgentEventPayload.Kind.USER_MESSAGE)
                    .extracting(event -> ((AgentEventPayload.UserMessage) event.payload()).text())
                    .containsExactly(message);
            prepared.add(turn.id());
            return message + reference;
        };

        AgentTurn accepted = service.start(command("Review this change", "context-input"));

        assertThat(driver.commands()).extracting(started -> started.input().text()).containsExactly("Review this change" + reference);
        assertThat(events.readAfter(task.id(), 0, 100))
                .filteredOn(event -> event.type() == AgentEventPayload.Kind.USER_MESSAGE)
                .extracting(event -> ((AgentEventPayload.UserMessage) event.payload()).text())
                .containsExactly("Review this change");
        assertThat(accepted.providerTurnReference()).isPresent();
        assertThat(service.start(command("Ignored duplicate", "context-input")).id()).isEqualTo(accepted.id());
        assertThat(prepared).containsExactly(accepted.id());
        assertThat(driver.commands()).hasSize(1);
    }

    @Test
    void sendsTheRepositoryReferenceOnlyToTheProviderAndRecordsItOnTheTurn()
    {
        TurnStart start = new TurnStart(ImmutableList.of(WorkRef.of(WorkRef.TICKET, "DEMO-7", "Uploads fail over 10 MB")), ImmutableList.of(), 0, ImmutableList.of(),
                ImmutableList.of(), false);
        reviewTurnInput = new ReviewTurnInputResolver()
        {
            @Override
            public String prepare(AgentTask acceptedTask, AgentTurn turn, String message, String words)
            {
                return message + "\n<review-reference/>";
            }

            @Override
            public Reference reference(AgentTask acceptedTask, AgentTurn turn)
            {
                return new Reference(ImmutableList.of("CONTRIBUTING.md"), ImmutableList.of(), "Repository guidelines: keep commits small.")
                        .plus(new Reference(ImmutableList.of(), ImmutableList.of(new TurnMemory("m12", "Document every new table property.")),
                                "Repository memory: [m12] Document every new table property."))
                        .plus(new Reference(Optional.of(start), "Started from\n- DEMO-7"));
            }
        };

        AgentTurn accepted = service.start(command("Fix the flaky test", "guided-input"));

        // What the work started from stands first; guidelines, then memory, precede the review reference. The transcript keeps the user's own words.
        assertThat(driver.commands()).extracting(started -> started.input().text())
                .containsExactly("Started from\n- DEMO-7\n\nFix the flaky test\n\nRepository guidelines: keep commits small.\n\n"
                        + "Repository memory: [m12] Document every new table property.\n<review-reference/>");
        assertThat(events.readAfter(task.id(), 0, 100))
                .filteredOn(event -> event.type() == AgentEventPayload.Kind.USER_MESSAGE)
                .extracting(event -> ((AgentEventPayload.UserMessage) event.payload()).text())
                .containsExactly("Fix the flaky test");
        assertThat(stores.find(accepted.id()).orElseThrow().guidelines()).containsExactly("CONTRIBUTING.md");
        assertThat(stores.find(accepted.id()).orElseThrow().memories()).containsExactly(new TurnMemory("m12", "Document every new table property."));
        assertThat(stores.find(accepted.id()).orElseThrow().start()).contains(start);
    }

    @Test
    void tellsTheResolverOnceATurnHasEndedWithItsEventsLogged()
    {
        List<AgentTurn> finished = new ArrayList<>();
        reviewTurnInput = new ReviewTurnInputResolver()
        {
            @Override
            public String prepare(AgentTask acceptedTask, AgentTurn turn, String message, String words)
            {
                return message;
            }

            @Override
            public void finished(AgentTask endedTask, AgentTurn turn)
            {
                finished.add(turn);
            }
        };

        AgentTurn accepted = service.start(command("Fix the flaky test", "finished-input"));
        assertThat(finished).isEmpty();
        driver.complete("done");

        assertThat(finished).singleElement().satisfies(turn -> {
            assertThat(turn.id()).isEqualTo(accepted.id());
            assertThat(turn.state()).isEqualTo(TurnState.COMPLETED);
        });
    }

    @Test
    void shutdownWaitsUntilATurnsEndIsSaved()
            throws Exception
    {
        CountDownLatch ending = new CountDownLatch(1);
        AtomicBoolean saved = new AtomicBoolean();
        reviewTurnInput = new ReviewTurnInputResolver()
        {
            @Override
            public String prepare(AgentTask acceptedTask, AgentTurn turn, String message, String words)
            {
                return message;
            }

            @Override
            public void finished(AgentTask endedTask, AgentTurn turn)
            {
                // The last thing a turn's end saves, after its state and its log.
                ending.countDown();
                sleepUninterruptibly(Duration.ofMillis(300));
                saved.set(true);
            }
        };
        service.start(command("Change", "shutdown-while-ending"));
        // A provider reports its turn's end on a thread of its own.
        Thread provider = Thread.startVirtualThread(() -> driver.complete("Done"));
        assertThat(ending.await(5, TimeUnit.SECONDS)).isTrue();

        runtimeRegistry.close();

        assertThat(saved).isTrue();
        provider.join();
    }

    @Test
    void shutdownDoesNotWaitForATurnThatWaitsToRetry()
    {
        service.retryWait((wait, retry) -> {});
        AgentTurn turn = service.start(command("Change", "shutdown-while-waiting"));
        driver.failTransiently("Selected model is at capacity.");

        long started = System.nanoTime();
        runtimeRegistry.close();

        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(2));
        // It stays open, so the next start settles it like every turn the app closed on.
        assertThat(service.get(turn.id()).state()).isEqualTo(TurnState.RUNNING);
    }

    @Test
    void reviewPreparationFailureSettlesAsKnownUnsentBeforeOpeningTheProvider()
    {
        reviewTurnInput = (acceptedTask, turn, message, _) -> {
            throw new AgentStorageException("Cannot persist required review reference");
        };

        assertThatThrownBy(() -> service.start(command("Review", "context-failure")))
                .isInstanceOf(AgentStorageException.class).hasMessageContaining("required review reference");

        assertThat(stores.list(task.id())).singleElement().satisfies(turn -> {
            assertThat(turn.state()).isEqualTo(TurnState.FAILED);
            assertThat(turn.knownUnsent()).isTrue();
            assertThat(turn.startedAt()).isEmpty();
            assertThat(turn.providerTurnReference()).isEmpty();
        });
        assertThat(driver.commands()).isEmpty();
        assertThat(driver.openedContexts()).isEmpty();
        assertThat(taskService.get(task.id()).worktreeMutationClaim()).isEmpty();
    }

    @Test
    void stopDuringReviewPreparationPreventsProviderLaunch()
    {
        reviewTurnInput = (acceptedTask, turn, message, _) -> {
            CompletableFuture.runAsync(() -> service.stopRuntime(acceptedTask.id(), "turn:" + turn.id())).orTimeout(5, TimeUnit.SECONDS).join();
            return message + "\nFrozen reference";
        };

        assertThatThrownBy(() -> service.start(command("Review", "context-stop"))).isInstanceOf(AgentConflictException.class);

        assertThat(stores.list(task.id())).singleElement().satisfies(turn -> {
            assertThat(turn.state()).isEqualTo(TurnState.INTERRUPTED);
            assertThat(turn.startedAt()).isEmpty();
            assertThat(turn.providerTurnReference()).isEmpty();
        });
        assertThat(driver.commands()).isEmpty();
        assertThat(driver.openedContexts()).isEmpty();
        assertThat(taskService.get(task.id()).worktreeMutationClaim()).isEmpty();
    }

    @Test
    void replacedTurnCannotLaunchItsPreparedReviewInput()
    {
        AtomicBoolean replace = new AtomicBoolean(true);
        reviewTurnInput = (acceptedTask, turn, message, _) -> {
            if (replace.getAndSet(false)) {
                CompletableFuture.runAsync(() -> {
                    service.stopRuntime(acceptedTask.id(), "turn:" + turn.id());
                    service.start(command("Replacement", "context-replacement"));
                }).orTimeout(5, TimeUnit.SECONDS).join();
            }
            return message + "\nFrozen reference";
        };

        assertThatThrownBy(() -> service.start(command("Original", "context-original"))).isInstanceOf(AgentConflictException.class);

        assertThat(driver.commands()).extracting(started -> started.input().text()).containsExactly("Replacement\nFrozen reference");
        assertThat(stores.findByIdempotencyKey(task.id(), "context-original").orElseThrow().state()).isEqualTo(TurnState.INTERRUPTED);
        assertThat(stores.findByIdempotencyKey(task.id(), "context-replacement").orElseThrow().state()).isEqualTo(TurnState.RUNNING);
    }

    @Test
    void preparesQueuedAndResumedReviewInputsWhenTheirTurnsActuallyStart()
    {
        List<TurnId> prepared = new ArrayList<>();
        reviewTurnInput = (acceptedTask, turn, message, _) -> {
            prepared.add(turn.id());
            return message + "\nReference for accepted turn " + turn.id();
        };
        AgentTurn first = service.start(command("First", "context-first"));
        service.enqueue(new QueueAgentInputCommand(task.id(), taskService.get(task.id()).version(), typed("Second"), ImmutableList.of(), "context-second", Optional.empty()));
        QueuedAgentInput third = service.enqueue(new QueueAgentInputCommand(
                task.id(), taskService.get(task.id()).version(), typed("Third"), ImmutableList.of(), "context-third", Optional.empty()));
        assertThat(prepared).containsExactly(first.id());

        driver.complete("First finished");
        AgentTurn second = stores.findActive(task.id()).orElseThrow();
        assertThat(prepared).containsExactly(first.id(), second.id());
        service.cancel(second.id());
        assertThat(stores.find(third.id()).orElseThrow().state()).isEqualTo(QueuedAgentInput.State.PAUSED);
        assertThat(prepared).containsExactly(first.id(), second.id());

        AgentTurn resumed = service.resumeQueued(task.id());

        assertThat(prepared).containsExactly(first.id(), second.id(), resumed.id());
        assertThat(driver.commands()).extracting(started -> started.input().text()).containsExactly(
                "First\nReference for accepted turn " + first.id(),
                "Second\nReference for accepted turn " + second.id(),
                "Third\nReference for accepted turn " + resumed.id());
        assertThat(events.readAfter(task.id(), 0, 100))
                .filteredOn(event -> event.type() == AgentEventPayload.Kind.USER_MESSAGE)
                .extracting(event -> ((AgentEventPayload.UserMessage) event.payload()).text())
                .containsExactly("First", "Second", "Third");
    }

    @Test
    void baselineCaptureFailureSettlesTheAcceptedTurnWithoutStartingTheProvider()
    {
        List<DevelopmentTurnCompletion> completed = new ArrayList<>();
        developmentAccepted = (acceptedTask, turn) -> {
            throw new AgentStorageException("Cannot inspect accepted Git baseline");
        };
        enableDevelopment(completed::add);

        assertThatThrownBy(() -> service.start(command("Change", "capture-failure")))
                .isInstanceOf(AgentStorageException.class).hasMessageContaining("Git baseline");

        AgentTurn failed = stores.list(task.id()).getLast();
        assertThat(failed.state()).isEqualTo(TurnState.FAILED);
        assertThat(failed.knownUnsent()).isTrue();
        assertThat(failed.startedAt()).isEmpty();
        assertThat(driver.commands()).isEmpty();
        assertThat(taskService.get(task.id()).worktreeMutationClaim()).isEmpty();
        assertThat(completed).hasSize(1);
        service.failDevelopmentContinuation(task.id(), failed.id(), "Capture failed");
    }

    @Test
    void stopDuringBaselineCaptureCannotLaunchTheAcceptedTurnAfterward()
    {
        developmentAccepted = (acceptedTask, turn) -> CompletableFuture.runAsync(() ->
                service.stopRuntime(acceptedTask.id(), "turn:" + turn.id())).orTimeout(5, TimeUnit.SECONDS).join();
        enableDevelopment(ignored -> {});

        assertThatThrownBy(() -> service.start(command("Change", "capture-stop"))).isInstanceOf(AgentConflictException.class);

        assertThat(taskService.get(task.id()).state()).isEqualTo(TaskState.OPEN);
        assertThat(stores.list(task.id()).getLast().state()).isEqualTo(TurnState.INTERRUPTED);
        assertThat(driver.commands()).isEmpty();
        assertThat(runtimeRegistry.hasDevelopmentOwner(task.id())).isFalse();
    }

    @Test
    void cancelWhileTheAcceptedTurnIsPreparedEndsItWithoutLaunching()
    {
        List<AgentTurn> cancelled = new ArrayList<>();
        reviewTurnInput = new ReviewTurnInputResolver()
        {
            @Override
            public String prepare(AgentTask acceptedTask, AgentTurn turn, String message, String words)
            {
                cancelled.add(CompletableFuture.supplyAsync(() -> service.cancel(turn.id())).orTimeout(5, TimeUnit.SECONDS).join());
                return message;
            }
        };

        assertThatThrownBy(() -> service.start(command("Change", "prepare-cancel"))).isInstanceOf(AgentConflictException.class);

        assertThat(cancelled).singleElement().satisfies(turn -> assertThat(turn.state()).isEqualTo(TurnState.CANCELLED));
        assertThat(stores.list(task.id()).getLast().state()).isEqualTo(TurnState.CANCELLED);
        assertThat(driver.commands()).isEmpty();
        assertThat(taskService.get(task.id()).worktreeMutationClaim()).isEmpty();
    }

    @Test
    void shutdownDuringBaselineCapturePreservesTheAcceptedClaimWithoutLaunching()
    {
        developmentAccepted = (acceptedTask, turn) -> runtimeRegistry.close();
        enableDevelopment(ignored -> {});

        assertThatThrownBy(() -> service.start(command("Change", "capture-shutdown")))
                .isInstanceOf(AgentConflictException.class).hasMessageContaining("shutting down");

        assertThat(stores.list(task.id()).getLast().state()).isEqualTo(TurnState.ACCEPTED);
        assertThat(taskService.get(task.id()).worktreeMutationClaim()).isPresent();
        assertThat(taskService.get(task.id()).developmentContinuationUnfinished()).isTrue();
        assertThat(driver.commands()).isEmpty();
    }

    @Test
    void nativeCompletionOwnsWorkEvenWhenAReaderPersistsItsTerminalResultFirst()
    {
        List<DevelopmentTurnCompletion> completed = new ArrayList<>();
        enableDevelopment(completed::add);
        AgentTurn source = service.start(command("Change", "reader-race"));
        reportReady(source);
        CompletionStage<?> reader = runtimeRegistry.running(source.id()).orElseThrow().completion().whenComplete((result, failure) -> {
            assertThat(service.get(source.id()).state()).isEqualTo(TurnState.COMPLETED);
            assertThat(completed).isEmpty();
            assertThat(taskService.get(task.id()).developmentContinuationUnfinished()).isTrue();
            assertThatThrownBy(() -> service.start(command("Racing Send", "reader-send"))).isInstanceOf(AgentConflictException.class);
        });

        driver.complete("Done");
        reader.toCompletableFuture().join();

        assertThat(completed).hasSize(1);
        assertThat(service.ownsDevelopmentContinuation(task.id(), source.id())).isTrue();
        service.finishDevelopmentContinuation(task.id(), source.id());
    }

    @Test
    void generatedTurnsPrepareReferencesOutsideTheLockWithoutRecapturingTheDevelopmentBaseline()
    {
        List<TurnId> baselines = new ArrayList<>();
        developmentAccepted = (acceptedTask, turn) -> baselines.add(turn.id());
        reviewTurnInput = new ReviewTurnInputResolver()
        {
            @Override
            public String prepare(AgentTask acceptedTask, AgentTurn turn, String message, String words)
            {
                assertThat(Thread.holdsLock(runtimeRegistry.taskLock(acceptedTask.id()))).isFalse();
                return message;
            }

            @Override
            public Reference reference(AgentTask acceptedTask, AgentTurn turn)
            {
                assertThat(Thread.holdsLock(runtimeRegistry.taskLock(acceptedTask.id()))).isFalse();
                return new Reference(ImmutableList.of("AGENTS.md"), ImmutableList.of(), "Guidelines for " + turn.id());
            }
        };
        enableDevelopment(ignored -> {});
        AgentTurn source = service.start(command("Change", "shared-reference"));
        reportReady(source);
        driver.complete("Done");
        CompletionStage<DevelopmentTurnCompletion> completion = service.startGeneratedTurn(
                task.id(), new DevelopmentTurnOrigin(DevelopmentTurnOrigin.Kind.AUTO_COMMIT, source.id()), "Commit");
        AgentTurn generated = stores.findActive(task.id()).orElseThrow();

        assertThat(driver.commands().getLast().input().text()).isEqualTo("Commit\n\nGuidelines for " + generated.id());
        assertThat(generated.guidelines()).containsExactly("AGENTS.md");
        assertThat(baselines).containsExactly(source.id());
        assertThat(taskService.get(task.id()).developmentContinuationUnfinished()).isTrue();
        assertThat(service.ownsDevelopmentContinuation(task.id(), source.id())).isTrue();
        driver.complete("Committed");
        assertThat(completion.toCompletableFuture().join().providerQuiescent()).isTrue();
        service.finishDevelopmentContinuation(task.id(), source.id());
    }

    @Test
    void stoppingDuringGeneratedInputPreparationCannotLaunchTheTurnAfterward()
    {
        enableDevelopment(ignored -> {});
        AgentTurn source = service.start(command("Change", "generated-stop"));
        reportReady(source);
        driver.complete("Done");
        reviewTurnInput = (acceptedTask, turn, message, _) -> {
            CompletableFuture.runAsync(() -> service.stopRuntime(acceptedTask.id(), service.stopImpact(acceptedTask.id()).generation()))
                    .orTimeout(5, TimeUnit.SECONDS).join();
            return message;
        };

        service.startGeneratedTurn(task.id(), new DevelopmentTurnOrigin(DevelopmentTurnOrigin.Kind.AUTO_COMMIT, source.id()), "Commit");

        assertThat(stores.list(task.id())).filteredOn(turn -> turn.developmentOrigin().isPresent())
                .singleElement().satisfies(turn -> assertThat(turn.state()).isEqualTo(TurnState.INTERRUPTED));
        assertThat(driver.commands()).hasSize(1);
        assertThat(runtimeRegistry.hasDevelopmentOwner(task.id())).isFalse();
    }

    @Test
    void assistantCompletionKeepsOriginalRequestAndAuthorityAndHasOneDurableAttempt()
    {
        enableDevelopment(ignored -> {});
        AgentTurn source = service.start(command("Fix the parser and verify the boundary cases", "completion-source"));
        reportReady(source);
        driver.complete("Implemented");
        service.finishDevelopmentContinuation(task.id(), source.id());
        AgentTask settled = taskService.get(task.id());
        taskService.updateDefaults(new UpdateAgentTaskDefaultsCommand(task.id(), settled.version(),
                new AgentTaskDefaults(Optional.of("model-b"), Optional.of("high"), AgentPermissionPolicy.AUTO,
                        Optional.empty(), Optional.of(new DevelopmentAutomation(true, AutomationLevel.MERGE, Optional.empty())))));

        AgentTurn continuation = service.continueDevelopment(task.id(), taskService.get(task.id()).version(), source.id());

        assertThat(continuation.settings()).isEqualTo(source.settings());
        assertThat(driver.commands().getLast().input().text()).contains("Fix the parser and verify the boundary cases", "one automatic completion attempt",
                "Do not expand scope", "retry an uncertain external operation");
        assertThat(service.continueDevelopment(task.id(), settled.version(), source.id()).id()).isEqualTo(continuation.id());
        reportReady(continuation);
        driver.complete("Verified");
        service.finishDevelopmentContinuation(task.id(), continuation.id());
        assertThatThrownBy(() -> service.continueDevelopment(task.id(), taskService.get(task.id()).version(), continuation.id()))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("one attempt");

        DefaultAgentTurnService restarted = service(driver, new AgentRuntimeRegistry(stores, ignored -> {}, ignored -> false, true));
        assertThat(restarted.continueDevelopment(task.id(), settled.version(), source.id()).id()).isEqualTo(continuation.id());
        assertThat(driver.commands()).hasSize(2);
    }

    @Test
    void assistantAnswersAQuestionOnceWithAnOfferedOptionAndNeverAgainInItsOwnTurn()
    {
        enableDevelopment(ignored -> {});
        AgentTurn asked = service.start(command("Fix the failing check", "asked-source"));
        driver.emit(developmentReport(asked, "question", new DevelopmentResultReport(false, Optional.empty(), ImmutableList.of(),
                Optional.of(new DevelopmentQuestion("The fix is merged on main. Rebase onto it now?", ImmutableList.of("Rebase now", "Wait")))), Optional.empty()));
        driver.complete("Asked");
        service.finishDevelopmentContinuation(task.id(), asked.id());

        assertThatThrownBy(() -> service.answerForUser(task.id(), taskService.get(task.id()).version(), asked.id(), "Merge instead", "You asked to fix it."))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("options");
        AgentTurn answer = service.answerForUser(task.id(), taskService.get(task.id()).version(), asked.id(), "Rebase now", "You asked to fix the failing check.");

        assertThat(answer.idempotencyKey()).isEqualTo(AgentTurn.ASSISTANT_CONTINUATION_PREFIX + asked.id());
        assertThat(answer.settings()).isEqualTo(asked.settings());
        assertThat(driver.commands().getLast().input().text()).contains("Decided for the user: Rebase now", "Rebase onto it now?",
                "You asked to fix the failing check.", "Go on with that answer only");
        assertThat(service.answerForUser(task.id(), taskService.get(task.id()).version(), asked.id(), "Rebase now", "Again.").id()).isEqualTo(answer.id());
        assertThat(driver.commands()).hasSize(2);

        driver.emit(developmentReport(answer, "question-again", new DevelopmentResultReport(false, Optional.empty(), ImmutableList.of(),
                Optional.of(new DevelopmentQuestion("Push it now?", ImmutableList.of("Push", "Wait")))), Optional.empty()));
        driver.complete("Asked again");
        assertThatThrownBy(() -> service.answerForUser(task.id(), taskService.get(task.id()).version(), answer.id(), "Push", "You asked to fix it."))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("user's own request");
    }

    @Test
    void assistantCompletionRefusesChangedTaskOrNewerRequest()
    {
        enableDevelopment(ignored -> {});
        AgentTurn source = service.start(command("Fix the parser", "completion-stale"));
        reportReady(source);
        driver.complete("Implemented");
        service.finishDevelopmentContinuation(task.id(), source.id());
        long version = taskService.get(task.id()).version();
        assertThatThrownBy(() -> service.continueDevelopment(task.id(), version - 1, source.id()))
                .isInstanceOf(AgentConflictException.class).hasMessageContaining("changed");

        AgentTurn newer = service.start(command("Only explain the implementation now", "completion-newer"));
        reportReady(newer);
        driver.complete("Explanation");
        service.finishDevelopmentContinuation(task.id(), newer.id());
        assertThatThrownBy(() -> service.continueDevelopment(task.id(), taskService.get(task.id()).version(), source.id()))
                .isInstanceOf(AgentConflictException.class).hasMessageContaining("superseded");
        assertThat(driver.commands()).hasSize(2);
    }

    @Test
    void assistantCompletionDoesNotReleaseAQuestionOrMissingReadinessReport()
    {
        enableDevelopment(ignored -> {});
        AgentTurn source = service.start(command("Fix the parser", "completion-question"));
        driver.emit(developmentReport(source, "question", new DevelopmentResultReport(false, Optional.of("Which behavior should change?")), Optional.empty()));
        driver.complete("Which behavior should change?");
        service.finishDevelopmentContinuation(task.id(), source.id());
        assertThatThrownBy(() -> service.continueDevelopment(task.id(), taskService.get(task.id()).version(), source.id()))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("user answer");

        AgentTurn missing = service.start(command("Keep existing behavior", "completion-missing-report"));
        driver.complete("Done");
        service.finishDevelopmentContinuation(task.id(), missing.id());
        assertThatThrownBy(() -> service.continueDevelopment(task.id(), taskService.get(task.id()).version(), missing.id()))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("readiness report");
        assertThat(driver.commands()).hasSize(2);
    }

    @Test
    void assistantCompletionCannotResumeStoppedDeliveryAfterRestart()
    {
        enableDevelopment(ignored -> {});
        AgentTurn source = service.start(command("Fix the parser", "completion-stop"));
        reportReady(source);
        driver.complete("Implemented");
        service.stopRuntime(task.id(), service.stopImpact(task.id()).generation());

        assertThatThrownBy(() -> service.continueDevelopment(task.id(), taskService.get(task.id()).version(), source.id()))
                .isInstanceOf(AgentConflictException.class);
        DefaultAgentTurnService restarted = service(driver, new AgentRuntimeRegistry(stores, ignored -> {}, ignored -> false, true));
        assertThatThrownBy(() -> restarted.continueDevelopment(task.id(), taskService.get(task.id()).version(), source.id()))
                .isInstanceOf(AgentConflictException.class).hasMessageContaining("did not settle");
        assertThat(driver.commands()).hasSize(1);
    }

    @Test
    void stoppingAnIdleResultRevokesPendingAssistantCompletionAcrossRestart()
    {
        enableDevelopment(ignored -> {});
        AgentTurn source = service.start(command("Fix the parser", "completion-idle-stop"));
        reportReady(source);
        driver.complete("Implemented");
        service.finishDevelopmentContinuation(task.id(), source.id());
        long assessedVersion = taskService.get(task.id()).version();
        service.stopRuntime(task.id(), service.stopImpact(task.id()).generation());

        assertThat(taskService.get(task.id()).version()).isGreaterThan(assessedVersion);
        assertThatThrownBy(() -> service.continueDevelopment(task.id(), assessedVersion, source.id())).isInstanceOf(AgentConflictException.class);
        DefaultAgentTurnService restarted = service(driver, new AgentRuntimeRegistry(stores, ignored -> {}, ignored -> false, true));
        assertThatThrownBy(() -> restarted.continueDevelopment(task.id(), taskService.get(task.id()).version(), source.id()))
                .isInstanceOf(AgentConflictException.class).hasMessageContaining("did not settle");
        assertThat(driver.commands()).hasSize(1);
    }

    @Test
    void assistantCompletionCannotRetryAnUncertainPublication()
    {
        enableDevelopment(ignored -> {});
        AgentTurn source = service.start(command("Fix the parser", "completion-uncertain"));
        reportReady(source);
        driver.complete("Implemented");
        service.failDevelopmentContinuation(task.id(), source.id(), "Remote publication outcome is uncertain");

        assertThatThrownBy(() -> service.continueDevelopment(task.id(), taskService.get(task.id()).version(), source.id()))
                .isInstanceOf(AgentConflictException.class).hasMessageContaining("delivery is held");
        assertThat(driver.commands()).hasSize(1);
    }

    @Test
    void assistantCompletionLeavesQueuedInputInControl()
    {
        enableDevelopment(ignored -> {});
        AgentTurn source = service.start(command("Fix the parser", "completion-queue"));
        service.enqueue(new QueueAgentInputCommand(task.id(), taskService.get(task.id()).version(), typed("Keep these changes local"),
                ImmutableList.of(), "completion-queued-user", Optional.empty()));
        reportReady(source);
        driver.complete("Implemented");
        service.finishDevelopmentContinuation(task.id(), source.id());

        assertThatThrownBy(() -> service.continueDevelopment(task.id(), taskService.get(task.id()).version(), source.id()))
                .isInstanceOf(AgentConflictException.class).hasMessageContaining("superseded");
        assertThat(driver.commands()).hasSize(1);
    }

    @Test
    void generatedTurnsKeepTheWholeSourceSnapshotAndTheirQuestionBlocksFurtherWork()
    {
        List<DevelopmentTurnCompletion> completed = new ArrayList<>();
        enableDevelopment(completed::add);
        // The follow-up's question must be newer than the source's ready result.
        Clock clock = new AdvancingClock(NOW);
        taskService = new DefaultAgentTaskService(stores, worktrees, resources, lanes(driver), clock);
        metrics = new DefaultAgentMetricsService(stores, stores, logs, clock);
        service = service(driver, runtimeRegistry, events, approvals, clock);
        AgentTurn source = service.start(command("Change", "generated-source"));
        reportReady(source);
        driver.complete("Done");
        AgentTask current = taskService.get(task.id());
        taskService.updateDefaults(new UpdateAgentTaskDefaultsCommand(task.id(), current.version(),
                new AgentTaskDefaults(Optional.of("model-b"), Optional.of("high"), AgentPermissionPolicy.AUTO, Optional.empty(), Optional.of(DevelopmentAutomation.LOCAL_ONLY))));
        DevelopmentTurnOrigin origin = new DevelopmentTurnOrigin(DevelopmentTurnOrigin.Kind.AUTO_COMMIT, source.id());

        CompletionStage<DevelopmentTurnCompletion> generated = service.startGeneratedTurn(task.id(), origin, "Commit the finished changes");
        assertThat(service.startGeneratedTurn(task.id(), origin, "Duplicate request")).isSameAs(generated);
        AgentTurn followup = stores.findActive(task.id()).orElseThrow();
        assertThat(followup.settings()).isEqualTo(source.settings());
        assertThat(followup.developmentOrigin()).contains(origin);
        assertThat(driver.commands().getLast().options().model()).isEqualTo(source.settings().orElseThrow().model());
        assertThat(driver.commands().getLast().options().effort()).isEqualTo(source.settings().orElseThrow().effort());
        assertThat(planned(task.id()).scope().policy()).isEqualTo(source.settings().orElseThrow().permissionPolicy());
        driver.emit(developmentReport(followup, "commit-question", new DevelopmentResultReport(false, Optional.of("Which change should be committed?")), Optional.empty()));
        driver.complete("Choose a change");

        assertThat(generated.toCompletableFuture().join().turn().developmentResult().orElseThrow().readyForDelivery()).isFalse();
        assertThat(completed).hasSize(1);
        assertThatThrownBy(() -> service.startGeneratedTurn(task.id(), new DevelopmentTurnOrigin(DevelopmentTurnOrigin.Kind.CREATE_DRAFT_PR, source.id()), "Publish"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("user answer");
        service.finishDevelopmentContinuation(task.id(), source.id());
    }

    @Test
    void aStepThatFinishesHeldWorkIsHeldToo()
    {
        enableDevelopment(ignored -> {});
        AgentTurn source = service.start(command("Answer the reviewers", AgentTurn.HELD_PREFIX + "prepare:1"));
        reportReady(source);
        driver.complete("Done");

        service.startGeneratedTurn(task.id(), new DevelopmentTurnOrigin(DevelopmentTurnOrigin.Kind.AUTO_COMMIT, source.id()), "Commit");

        assertThat(stores.findActive(task.id()).orElseThrow().publicationHeld()).isTrue();
        assertThat(planned(task.id()).scope().githubCommands()).isFalse();
        // A queued input's turn has a key of its own, which would not say so.
        assertThatThrownBy(() -> service.enqueue(new QueueAgentInputCommand(task.id(), taskService.get(task.id()).version(), typed("Answer another"), ImmutableList.of(),
                AgentTurn.HELD_PREFIX + "change:1", Optional.empty()))).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("cannot wait in the queue");
        driver.complete("Committed");
        service.finishDevelopmentContinuation(task.id(), source.id());
    }

    @Test
    void noAutomationSettingStartsASummaryTurn()
    {
        enableDevelopment(ignored -> {});
        AgentTurn source = service.start(command("Change", "summary-source"));
        reportReady(source);
        driver.complete("Done");
        assertThatThrownBy(() -> service.startGeneratedTurn(task.id(), new DevelopmentTurnOrigin(DevelopmentTurnOrigin.Kind.REFINE_SUMMARY, source.id()), "Refine the summary"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("accepted automation settings");
        service.finishDevelopmentContinuation(task.id(), source.id());
    }

    @Test
    void aStoredSummaryTurnAndLocalQuestionsPreserveHeldDelivery()
    {
        enableDevelopment(ignored -> {});
        AgentTurn source = service.start(command("Change but ask first", "held-source"));
        driver.emit(developmentReport(source, "held", new DevelopmentResultReport(false, Optional.of("Two implementations fit."), ImmutableList.of(),
                Optional.of(new DevelopmentQuestion("Which implementation?", ImmutableList.of()))), Optional.empty()));
        driver.complete("Please choose");
        service.finishDevelopmentContinuation(task.id(), source.id());
        // A summary turn a released version stored after the question reported readiness for its summary alone.
        stores.insert(AgentTurn.accepted(TurnId.random(), task.id(), "summary-refresh:stored", source.settings().orElseThrow(), NOW.plusSeconds(1))
                .withDevelopmentOrigin(new DevelopmentTurnOrigin(DevelopmentTurnOrigin.Kind.REFINE_SUMMARY, source.id()))
                .markDeliveryStarted(NOW.plusSeconds(1)).running(new ProviderTurnRef("summary"), Optional.empty())
                .withDevelopmentResult(new DevelopmentResultReport(true, Optional.empty()))
                .finish(TurnState.COMPLETED, AgentMetrics.empty(), Optional.empty(), NOW.plusSeconds(2)));

        AgentTurn question = service.start(command("Explain this card", "local-question")
                .withDevelopmentAutomation(Optional.of(DevelopmentAutomation.LOCAL_ONLY)));
        driver.complete("Explanation");
        // A read-only question is no development turn, so the delivery stays held for the user's answer.
        assertThat(service.ownsDevelopmentContinuation(task.id(), question.id())).isFalse();
        assertThatThrownBy(() -> service.resumeQueued(task.id()))
                .isInstanceOf(AgentConflictException.class).hasMessageContaining("Answer the development question");
    }

    @Test
    void aReportedQuestionAlreadyAnsweredInTheTaskDoesNotStrandQueuedInput()
    {
        enableDevelopment(ignored -> {});
        AgentTurn source = service.start(command("Check the build", "held-answered"));
        service.enqueue(new QueueAgentInputCommand(task.id(), taskService.get(task.id()).version(), typed("Then run the tests"), ImmutableList.of(), "after-answer",
                Optional.empty()));
        approvals.answered.add("Which implementation?");
        driver.emit(developmentReport(source, "held", new DevelopmentResultReport(false, Optional.empty(), ImmutableList.of(),
                Optional.of(new DevelopmentQuestion("Which implementation?", ImmutableList.of()))), Optional.empty()));
        driver.complete("Checked.");
        service.finishDevelopmentContinuation(task.id(), source.id());
        assertThat(service.resumeQueued(task.id()).state()).isEqualTo(TurnState.RUNNING);
    }

    @Test
    void aHeldReportThatAsksNothingLetsQueuedInputResume()
    {
        enableDevelopment(ignored -> {});
        AgentTurn source = service.start(command("Check the build; change nothing", "held-nothing"));
        service.enqueue(new QueueAgentInputCommand(task.id(), taskService.get(task.id()).version(), typed("Then run the tests"), ImmutableList.of(), "after-held",
                Optional.empty()));
        driver.emit(developmentReport(source, "held", new DevelopmentResultReport(false, Optional.of("Nothing changed, so there is nothing to deliver.")), Optional.empty()));
        driver.complete("Nothing to deliver");
        service.finishDevelopmentContinuation(task.id(), source.id());
        // Holding delivery asks nothing, so the queued message waits on no answer.
        assertThat(service.resumeQueued(task.id()).state()).isEqualTo(TurnState.RUNNING);
    }

    @Test
    void generatedReadinessCannotEnableDraftPublicationDisabledAtAcceptance()
    {
        enableDevelopment(ignored -> {});
        task = taskService.updateDefaults(new UpdateAgentTaskDefaultsCommand(task.id(), task.version(),
                task.defaults().withDevelopmentAutomation(new DevelopmentAutomation(true, AutomationLevel.COMMIT, Optional.empty()))));
        AgentTurn source = service.start(command("Commit only", "limited-source"));
        reportReady(source);
        driver.complete("Done");
        CompletionStage<DevelopmentTurnCompletion> generated = service.startGeneratedTurn(
                task.id(), new DevelopmentTurnOrigin(DevelopmentTurnOrigin.Kind.AUTO_COMMIT, source.id()), "Commit");
        reportReady(stores.findActive(task.id()).orElseThrow());
        driver.complete("Committed");
        generated.toCompletableFuture().join();

        assertThatThrownBy(() -> service.startGeneratedTurn(task.id(), new DevelopmentTurnOrigin(DevelopmentTurnOrigin.Kind.CREATE_DRAFT_PR, source.id()), "Publish"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("accepted automation settings");
        service.finishDevelopmentContinuation(task.id(), source.id());
    }

    @Test
    void readinessAndUpdatedDefaultsCannotEnableAnOperationDisabledAtAcceptance()
    {
        enableDevelopment(ignored -> {});
        DevelopmentAutomation commitOnly = new DevelopmentAutomation(true, AutomationLevel.COMMIT, Optional.empty());
        task = taskService.updateDefaults(new UpdateAgentTaskDefaultsCommand(task.id(), task.version(), task.defaults().withDevelopmentAutomation(commitOnly)));
        AgentTurn source = service.start(command("Commit my changes locally", "disabled-publish-source"));
        reportReady(source);
        driver.complete("Ready to publish");
        AgentTask current = taskService.get(task.id());
        taskService.updateDefaults(new UpdateAgentTaskDefaultsCommand(task.id(), current.version(), current.defaults().withDevelopmentAutomation(DevelopmentAutomation.DEFAULT)));

        assertThatThrownBy(() -> service.startGeneratedTurn(task.id(), new DevelopmentTurnOrigin(DevelopmentTurnOrigin.Kind.CREATE_DRAFT_PR, source.id()), "Publish"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("accepted automation settings");

        assertThat(stores.list(task.id())).extracting(AgentTurn::id).containsExactly(source.id());
        assertThat(driver.commands()).hasSize(1);
        service.finishDevelopmentContinuation(task.id(), source.id());
    }

    @Test
    void aFailedQueuedLaunchOwnsItsFailureAfterAtomicHandoff()
    {
        List<DevelopmentTurnCompletion> completed = new ArrayList<>();
        enableDevelopment(completed::add);
        AgentTurn source = service.start(command("First", "handoff-source"));
        service.enqueue(new QueueAgentInputCommand(task.id(), taskService.get(task.id()).version(), typed("Queued"), ImmutableList.of(), "handoff-queue", Optional.empty()));
        reportReady(source);
        driver.complete("Done");
        driver.failNextStart();

        assertThatThrownBy(() -> service.handoffDevelopmentContinuationToQueue(task.id(), source.id())).isInstanceOf(AgentUnavailableException.class);

        assertThat(completed).hasSize(2);
        AgentTurn failed = completed.getLast().turn();
        assertThat(failed.id()).isNotEqualTo(source.id());
        assertThat(failed.state()).isEqualTo(TurnState.FAILED);
        assertThat(failed.knownUnsent()).isTrue();
        assertThat(service.ownsDevelopmentContinuation(task.id(), failed.id())).isTrue();
        assertThat(service.ownsDevelopmentContinuation(task.id(), source.id())).isFalse();
        assertThat(service.failDevelopmentContinuation(task.id(), failed.id(), "Queued development failed").state()).isEqualTo(TaskState.OPEN);
    }

    @Test
    void terminalPersistenceFailureStopsAutomationAndPreservesTheOpenTask()
    {
        List<DevelopmentTurnCompletion> completed = new ArrayList<>();
        enableDevelopment(completed::add);
        AgentTurn source = service.start(command("Change", "storage-source"));
        reportReady(source);
        stores.failOutboxInsert(AgentEventPayload.Kind.LIFECYCLE, new AgentStorageException("blocked terminal outbox"));

        driver.complete("Done");

        assertThat(completed).isEmpty();
        assertThat(taskService.get(task.id()).state()).isEqualTo(TaskState.OPEN);
        assertThat(taskService.get(task.id()).developmentContinuationUnfinished()).isFalse();
        assertThat(runtimeRegistry.hasDevelopmentOwner(task.id())).isFalse();
    }

    @Test
    void settlesAFinishedTurnByItselfAfterItsFirstSettlementFails()
            throws InterruptedException
    {
        AgentTurn running = service.start(command("first", "key-1"));
        stores.failTurnUpdate(TurnState.COMPLETED, new AgentStorageException("database busy"));

        driver.complete("done");

        // Read the store, not the service: a service read would itself retry the settlement.
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while ((stores.find(running.id()).orElseThrow().state() != TurnState.COMPLETED || runtimeRegistry.running(running.id()).isPresent()) && System.nanoTime() < deadline) {
            Thread.sleep(20);
        }
        assertThat(stores.find(running.id()).orElseThrow().state()).isEqualTo(TurnState.COMPLETED);
        assertThat(runtimeRegistry.running(running.id())).isEmpty();
    }

    @Test
    void stopStillClosesTheProviderWhenApprovalCleanupFails()
    {
        enableDevelopment(ignored -> {});
        AgentTurn source = service.start(command("Change", "stop-source"));
        approvals.failNextDeny(new AgentStorageException("approval cleanup failed"));

        assertThatThrownBy(() -> service.stopRuntime(task.id(), "turn:" + source.id())).isInstanceOf(AgentStorageException.class);

        assertThat(runtimeRegistry.session(task.id())).isEmpty();
        assertThat(stores.find(source.id()).orElseThrow().state()).isEqualTo(TurnState.INTERRUPTED);
        assertThat(taskService.get(task.id()).developmentContinuationUnfinished()).isTrue();
        assertThat(runtimeRegistry.hasDevelopmentOwner(task.id())).isFalse();
        assertThat(service.stopRuntime(task.id(), service.stopImpact(task.id()).generation()).state()).isEqualTo(TaskState.OPEN);
    }

    @Test
    void stopsChildrenWithoutAuthorityBeforeReleasingParentOwnership()
    {
        enableDevelopment(ignored -> {});
        AgentTurn source = service.start(command("Change", "child-stop-source"));
        reportReady(source);
        driver.complete("Done");
        CompletionStage<DevelopmentTurnCompletion> generated = service.startGeneratedTurn(
                task.id(), new DevelopmentTurnOrigin(DevelopmentTurnOrigin.Kind.AUTO_COMMIT, source.id()), "Commit");
        stopChildren = stoppedTask -> {
            awaitTaskLock(runtimeRegistry);
            assertThat(stoppedTask).isEqualTo(task.id());
            assertThat(service.ownsDevelopmentContinuation(task.id(), source.id())).isFalse();
            assertThat(runtimeRegistry.hasDevelopmentOwner(task.id())).isTrue();
            assertThat(taskService.get(task.id()).developmentContinuationUnfinished()).isTrue();
            assertThat(runtimeRegistry.session(task.id())).isPresent();
            assertThatThrownBy(() -> completionService().delete(task.id())).isInstanceOf(AgentConflictException.class);
        };

        AgentTask stopped = service.stopRuntime(task.id(), service.stopImpact(task.id()).generation());

        assertThat(stopped.state()).isEqualTo(TaskState.OPEN);
        assertThat(stopped.developmentContinuationUnfinished()).isFalse();
        assertThat(runtimeRegistry.hasDevelopmentOwner(task.id())).isFalse();
        assertThat(runtimeRegistry.session(task.id())).isEmpty();
        assertThat(generated.toCompletableFuture()).isCompletedExceptionally();
        assertThat(worktrees.cleanupCalls).isZero();
        stopChildren = ignored -> {};
        AgentTurn next = service.start(command("Continue after Stop", "after-stop"));
        reportReady(next);
        driver.complete("Done");
        assertThat(service.ownsDevelopmentContinuation(task.id(), next.id())).isTrue();
        service.finishDevelopmentContinuation(task.id(), next.id());
    }

    @Test
    void childAndSourceStopFailuresKeepTheParentExcludedUntilBothCanStop()
    {
        enableDevelopment(ignored -> {});
        AgentTurn source = service.start(command("Change", "child-stop-failure"));
        reportReady(source);
        driver.complete("Done");
        service.startGeneratedTurn(task.id(), new DevelopmentTurnOrigin(DevelopmentTurnOrigin.Kind.AUTO_COMMIT, source.id()), "Commit");
        AgentStorageException childFailure = new AgentStorageException("Child writer could not be verified stopped");
        stopChildren = ignored -> {
            throw childFailure;
        };
        driver.failNextCloseVerification();

        assertThatThrownBy(() -> service.failDevelopmentContinuation(task.id(), source.id(), "Stop failed"))
                .isSameAs(childFailure).satisfies(failure -> assertThat(failure.getSuppressed()).hasSize(1));

        assertThat(runtimeRegistry.unverifiedClose(task.id())).isPresent();
        assertThat(taskService.get(task.id()).worktreeMutationClaim()).isPresent();
        assertThat(runtimeRegistry.hasDevelopmentOwner(task.id())).isTrue();
        assertThat(service.ownsDevelopmentContinuation(task.id(), source.id())).isFalse();
        assertThat(taskService.get(task.id()).developmentContinuationUnfinished()).isTrue();
        assertThatThrownBy(() -> service.start(command("Competing change", "blocked-source"))).isInstanceOf(AgentConflictException.class);
        assertThatThrownBy(() -> completionService().delete(task.id())).isInstanceOf(AgentConflictException.class);

        assertThatThrownBy(() -> service.stopRuntime(task.id(), service.stopImpact(task.id()).generation())).isSameAs(childFailure);
        assertThat(runtimeRegistry.session(task.id())).isEmpty();
        assertThat(runtimeRegistry.hasDevelopmentOwner(task.id())).isTrue();
        assertThat(taskService.get(task.id()).developmentContinuationUnfinished()).isTrue();
        stopChildren = ignored -> {};
        assertThat(service.stopRuntime(task.id(), service.stopImpact(task.id()).generation()).state()).isEqualTo(TaskState.OPEN);
        assertThat(runtimeRegistry.hasDevelopmentOwner(task.id())).isFalse();
    }

    @Test
    void lostContinuationStopsChildrenEvenWhenItsSourceRecoveryClaimRemains()
    {
        enableDevelopment(ignored -> {});
        WorktreeMutationClaim recovery = WorktreeMutationClaim.recovery("lost-source", NOW);
        task = stores.update(task.withDevelopmentContinuation(true, NOW).claimWorktreeMutation(recovery, NOW));
        List<TaskId> stoppedChildren = new ArrayList<>();
        stopChildren = stoppedTask -> {
            awaitTaskLock(runtimeRegistry);
            stoppedChildren.add(stoppedTask);
        };

        AgentTask retained = service.failLostDevelopmentContinuation(task.id());

        assertThat(stoppedChildren).containsExactly(task.id());
        assertThat(retained.state()).isEqualTo(TaskState.OPEN);
        assertThat(retained.worktreeMutationClaim()).contains(recovery);
        assertThat(retained.developmentContinuationUnfinished()).isTrue();
        stores.update(retained.releaseWorktreeMutation(recovery, NOW));
        stopChildren = ignored -> {
            throw new AgentStorageException("Child is still unverified");
        };
        assertThatThrownBy(() -> service.failLostDevelopmentContinuation(task.id())).hasMessageContaining("Child is still unverified");
        assertThat(taskService.get(task.id()).developmentContinuationUnfinished()).isTrue();
        stopChildren = stoppedChildren::add;
        AgentTask stopped = service.failLostDevelopmentContinuation(task.id());
        assertThat(stopped.state()).isEqualTo(TaskState.OPEN);
        assertThat(stopped.developmentContinuationUnfinished()).isFalse();
        assertThat(stopped.developmentDeliveryPending()).isTrue();
        assertThat(stoppedChildren).containsExactly(task.id(), task.id());
        assertThat(worktrees.cleanupCalls).isZero();
        AgentTurn next = service.start(command("Continue after restart", "after-lost-continuation"));
        assertThat(taskService.get(task.id()).developmentDeliveryPending()).isTrue();
        reportReady(next);
        driver.complete("Done");
        service.finishDevelopmentContinuation(task.id(), next.id());
        assertThat(taskService.get(task.id()).developmentDeliveryPending()).isFalse();
    }

    @Test
    void userTurnOnAnIdleInteractiveTaskStopsChildWritersOutsideTheLockOnce()
    {
        task = interactiveTask("Development");
        List<TaskId> stopped = new ArrayList<>();
        stopChildren = stoppedTask -> {
            assertThat(Thread.holdsLock(runtimeRegistry.taskLock(stoppedTask))).isFalse();
            stopped.add(stoppedTask);
        };

        AgentTurn turn = service.start(command("Change", "children-first"));
        assertThat(service.start(command("Change", "children-first")).id()).isEqualTo(turn.id());

        assertThat(stopped).containsExactly(task.id());
    }

    @Test
    void sharedBranchAdmissionBlocksSourceStartCompleteAndDelete()
    {
        runtimeRegistry = new AgentRuntimeRegistry(stores, candidate -> {
            assertThat(Thread.holdsLock(runtimeRegistry.taskLock(candidate.id()))).isTrue();
            throw new AgentConflictException("CI owns the source branch");
        }, ignored -> false, true);
        service = service(driver, runtimeRegistry);

        assertThatThrownBy(() -> service.start(command("Change", "ci-reserved-start"))).hasMessageContaining("CI owns");
        assertThatThrownBy(() -> completionService().complete(new CompleteAgentTaskCommand(task.id(), Optional.empty()))).hasMessageContaining("CI owns");
        assertThatThrownBy(() -> completionService().delete(task.id())).hasMessageContaining("CI owns");

        assertThat(stores.list(task.id())).isEmpty();
        assertThat(driver.commands()).isEmpty();
        assertThat(taskService.get(task.id()).worktreeMutationClaim()).isEmpty();
    }

    @Test
    void rechecksSharedBranchAdmissionAfterCapturingTheAcceptedBaseline()
    {
        AtomicBoolean reserved = new AtomicBoolean();
        runtimeRegistry = new AgentRuntimeRegistry(stores, candidate -> {
            assertThat(Thread.holdsLock(runtimeRegistry.taskLock(candidate.id()))).isTrue();
            if (reserved.get()) {
                throw new AgentConflictException("CI owns the source branch");
            }
        }, ignored -> false, true);
        enableDevelopment(ignored -> {});
        developmentAccepted = (acceptedTask, turn) -> reserved.set(true);

        assertThatThrownBy(() -> service.start(command("Change", "ci-reserved-after-capture"))).hasMessageContaining("CI owns");

        assertThat(driver.commands()).isEmpty();
        assertThat(stores.list(task.id()).getLast().knownUnsent()).isTrue();
        assertThat(taskService.get(task.id()).developmentContinuationUnfinished()).isTrue();
        service.failDevelopmentContinuation(task.id(), stores.list(task.id()).getLast().id(), "CI admission changed");
    }

    @Test
    void shutdownRevokesAContinuationWithoutClearingItsUnfinishedMarker()
    {
        enableDevelopment(ignored -> {});
        AgentTurn source = service.start(command("Change", "shutdown-source"));
        reportReady(source);
        driver.complete("Done");

        runtimeRegistry.close();

        assertThat(service.ownsDevelopmentContinuation(task.id(), source.id())).isFalse();
        assertThat(taskService.get(task.id()).developmentContinuationUnfinished()).isTrue();
        assertThatThrownBy(() -> service.startGeneratedTurn(task.id(), new DevelopmentTurnOrigin(DevelopmentTurnOrigin.Kind.AUTO_COMMIT, source.id()), "Commit"))
                .isInstanceOf(AgentConflictException.class);
    }

    @Test
    void successfulProviderCompletionAfterCancellationCannotAuthorizeGeneratedWork()
    {
        enableDevelopment(ignored -> {});
        driver.beforeCancel(() -> driver.complete("Completed while cancellation was arriving"));
        AgentTurn source = service.start(command("Change", "cancel-success"));
        reportReady(source);

        assertThat(service.cancel(source.id()).state()).isEqualTo(TurnState.COMPLETED);

        assertThatThrownBy(() -> service.startGeneratedTurn(task.id(), new DevelopmentTurnOrigin(DevelopmentTurnOrigin.Kind.AUTO_COMMIT, source.id()), "Commit"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("cancelled");
        service.failDevelopmentContinuation(task.id(), source.id(), "Cancelled");
    }

    @Test
    void cancellingACompletedGeneratedTurnRevokesItsLiveContinuation()
    {
        enableDevelopment(ignored -> {});
        AgentTurn source = service.start(command("Change", "cancel-generated"));
        reportReady(source);
        driver.complete("Done");
        service.startGeneratedTurn(task.id(), new DevelopmentTurnOrigin(DevelopmentTurnOrigin.Kind.AUTO_COMMIT, source.id()), "Commit");
        AgentTurn generated = stores.findActive(task.id()).orElseThrow();
        reportReady(generated);
        driver.complete("Committed");

        assertThat(service.cancel(generated.id()).state()).isEqualTo(TurnState.COMPLETED);

        assertThat(taskService.get(task.id()).state()).isEqualTo(TaskState.OPEN);
        assertThat(taskService.get(task.id()).developmentDeliveryPending()).isFalse();
        assertThat(runtimeRegistry.hasDevelopmentOwner(task.id())).isFalse();
        assertThat(runtimeRegistry.session(task.id())).isEmpty();
    }

    @Test
    void cancellationThatSettlesTheProviderResultPreventsItsPendingLiveCallback()
    {
        List<DevelopmentTurnCompletion> completed = new ArrayList<>();
        enableDevelopment(completed::add);
        AgentTurn source = service.start(command("Change", "cancel-before-native-callback"));
        reportReady(source);
        CompletionStage<?> cancellation = runtimeRegistry.running(source.id()).orElseThrow().completion().whenComplete((result, failure) -> service.cancel(source.id()));

        driver.complete("Finished before cancellation reached the provider");
        cancellation.toCompletableFuture().join();

        assertThat(completed).isEmpty();
        assertThat(taskService.get(task.id()).state()).isEqualTo(TaskState.OPEN);
        assertThat(runtimeRegistry.hasDevelopmentOwner(task.id())).isFalse();
    }

    @Test
    void cancellingAnOldCompletedTurnDoesNotRevokeANewerContinuation()
    {
        enableDevelopment(ignored -> {});
        AgentTurn old = service.start(command("First", "cancel-old"));
        reportReady(old);
        driver.complete("Done");
        service.finishDevelopmentContinuation(task.id(), old.id());
        AgentTurn current = service.start(command("Second", "cancel-current"));
        reportReady(current);
        driver.complete("Done again");

        service.cancel(old.id());

        assertThat(service.ownsDevelopmentContinuation(task.id(), current.id())).isTrue();
        assertThat(taskService.get(task.id()).state()).isEqualTo(TaskState.OPEN);
        service.finishDevelopmentContinuation(task.id(), current.id());
    }

    @Test
    void cancelActiveStopsNothingOnceItsTurnEnded()
    {
        enableDevelopment(ignored -> {});
        AgentTurn source = service.start(command("Change", "cancel-active"));
        reportReady(source);
        driver.complete("Done");

        assertThat(service.cancelActive(source.id())).isEmpty();
        assertThat(service.ownsDevelopmentContinuation(task.id(), source.id())).isTrue();

        service.startGeneratedTurn(task.id(), new DevelopmentTurnOrigin(DevelopmentTurnOrigin.Kind.AUTO_COMMIT, source.id()), "Commit");
        AgentTurn following = stores.findActive(task.id()).orElseThrow();

        assertThat(service.cancelActive(source.id())).isEmpty();
        assertThat(stores.findActive(task.id())).contains(following);
        assertThat(service.ownsDevelopmentContinuation(task.id(), source.id())).isTrue();

        // Cancelling the same ended turn stops the one that follows it.
        service.cancel(source.id());
        assertThat(stores.require(following.id()).cancellationRequestedAt()).isPresent();
        assertThat(stores.findActive(task.id())).isEmpty();
    }

    @Test
    void cancelActiveStopsARunningTurn()
    {
        AgentTurn turn = service.start(command("first", "cancel-running"));

        assertThat(service.cancelActive(turn.id()).flatMap(AgentTurn::cancellationRequestedAt)).contains(NOW);
        assertThat(stores.findActive(task.id())).isEmpty();
    }

    private void enableDevelopment(Consumer<DevelopmentTurnCompletion> listener)
    {
        developmentListener = Optional.of(listener);
        service = service(driver, runtimeRegistry);
        AgentTask interactive = interactiveTask("Development");
        task = taskService.updateDefaults(new UpdateAgentTaskDefaultsCommand(interactive.id(), interactive.version(),
                interactive.defaults().withDevelopmentAutomation(DevelopmentAutomation.DEFAULT)));
    }

    private void reportReady(AgentTurn turn)
    {
        driver.emit(developmentReport(turn, "ready-" + turn.id(), new DevelopmentResultReport(true, Optional.empty()), Optional.empty()));
    }

    /** The report tool's completed call, carrying the receipt the tool returned for this turn. */
    /** The report call of {@code turn}'s root agent, or of a helper of {@code parentAgentId}. */
    private static AgentEvent.ToolCall developmentReport(AgentTurn turn, String callId, DevelopmentResultReport report, Optional<String> parentAgentId)
    {
        Source source = parentAgentId.map(parent -> new Source(Optional.of("helper"), Optional.of(parent), Optional.empty())).orElse(Source.root());
        return reportCall(DevelopmentResultTool.receipt(turn.id().toString(), report), source, callId);
    }

    private static AgentEvent.ToolCall reportCall(String receipt, Source source, String callId)
    {
        return new AgentEvent.ToolCall(source, callId, "shifting/" + DevelopmentResultTool.TOOL_NAME, AgentEvent.Activity.COMPLETED,
                Optional.of(DevelopmentResultTool.TOOL_NAME), Optional.empty(), Optional.of(receipt));
    }

    @Test
    void keepsTheWorktreeClaimWhenAProviderCannotBeShownStopped()
    {
        AgentTurn running = service.start(command("first", "key-1"));

        driver.failNextCloseVerification();
        driver.completeUnverified("done");

        // A turn that cannot prove nothing it started is still running keeps the claim, so no later
        // turn edits a worktree something may still be writing to.
        AgentTask task = stores.find(this.task.id()).orElseThrow();
        assertThat(task.worktreeMutationClaim()).isPresent();
        assertThat(stores.find(running.id()).orElseThrow().state()).isEqualTo(TurnState.FAILED);
        assertThatThrownBy(() -> service.start(command("second", "key-2")))
                .isInstanceOf(AgentConflictException.class);
    }

    @Test
    void releasesTheWorktreeClaimWhenAProviderIsShownStopped()
    {
        service.start(command("first", "key-1"));

        driver.complete("done");

        assertThat(stores.find(task.id()).orElseThrow().worktreeMutationClaim()).isEmpty();
        assertThat(service.start(command("second", "key-2"))).isNotNull();
        driver.complete("done again");
    }

    @Test
    void stopsTheTasksProcessAndInterruptsItsTurn()
    {
        AgentTurn running = service.start(command("first", "key-1"));
        AgentRuntimeStopImpact impact = service.stopImpact(task.id());
        assertThat(impact.activeTurnId()).contains(running.id());
        assertThat(impact.liveProcess()).isTrue();

        AgentTask stopped = service.stopRuntime(task.id(), impact.generation());

        // The process is gone and verified so, which is what releases the worktree.
        assertThat(stores.find(running.id()).orElseThrow().state()).isEqualTo(TurnState.INTERRUPTED);
        assertThat(stopped.worktreeMutationClaim()).isEmpty();
        assertThat(service.stopImpact(task.id()).liveProcess()).isFalse();
        // A later turn opens a fresh process rather than the one that was stopped.
        assertThat(service.start(command("second", "key-2"))).isNotNull();
        assertThat(driver.openedReferences()).hasSize(2);
        driver.complete("done");
    }

    @Test
    void refusesToStopARuntimeTheUserDidNotConfirm()
    {
        AgentRuntimeStopImpact confirmedEarlier = service.stopImpact(task.id());
        service.start(command("first", "key-1"));

        // The confirmation predates the turn, so it must not be able to stop it.
        assertThatThrownBy(() -> service.stopRuntime(task.id(), confirmedEarlier.generation()))
                .isInstanceOf(AgentConflictException.class)
                .hasMessageContaining("changed");
        driver.complete("done");
    }

    @Test
    void keepsTheClaimWhenTheStoppedProcessTreeCannotBeVerified()
    {
        service.start(command("first", "key-1"));
        driver.failNextCloseVerification();
        String generation = service.stopImpact(task.id()).generation();

        assertThatThrownBy(() -> service.stopRuntime(task.id(), generation))
                .isInstanceOf(AgentUnavailableException.class);

        // The turn is over, but something it started may still be writing, so nothing else may.
        assertThat(stores.find(task.id()).orElseThrow().worktreeMutationClaim()).isPresent();
        assertThatThrownBy(() -> service.start(command("second", "key-2")))
                .isInstanceOf(AgentConflictException.class);

        // A later close that does verify the tree is what releases the task again.
        AgentTask released = service.stopRuntime(task.id(), service.stopImpact(task.id()).generation());
        assertThat(released.worktreeMutationClaim()).isEmpty();
        assertThat(service.start(command("second", "key-2"))).isNotNull();
        driver.complete("done");
    }

    @Test
    void stopReleasesAClaimLeftByATurnWhoseProviderCouldNotBeShownQuiet()
    {
        service.start(command("first", "key-1"));
        driver.failNextCloseVerification();
        driver.completeUnverified("done");
        assertThat(stores.find(task.id()).orElseThrow().worktreeMutationClaim()).isPresent();

        AgentTask stopped = service.stopRuntime(task.id(), service.stopImpact(task.id()).generation());

        // The only thing that could still have been writing was the process, and it is now gone.
        assertThat(stopped.worktreeMutationClaim()).isEmpty();
        assertThat(service.start(command("second", "key-2"))).isNotNull();
        driver.complete("done again");
    }

    @Test
    void settlesATurnThatFailedBeforeReachingTheProvider()
    {
        driver.failNextStart();
        assertThatThrownBy(() -> service.start(command("first", "key-1"))).isInstanceOf(AgentUnavailableException.class);

        // The provider refused the start, so the turn is known unsent and its stopped process releases the task.
        AgentTurn failed = stores.list(task.id()).getFirst();
        assertThat(failed.state()).isEqualTo(TurnState.FAILED);
        assertThat(failed.knownUnsent()).isTrue();
        assertThat(failed.startedAt()).isPresent();
        assertThat(stores.find(task.id()).orElseThrow().worktreeMutationClaim()).isEmpty();
        assertThat(service.start(command("second", "key-2"))).isNotNull();
        driver.complete("done");
    }

    @Test
    void persistsTheThreadReferenceOnlyOnceATurnHasRunOnIt()
    {
        driver.failNextStart();
        assertThatThrownBy(() -> service.start(command("first", "key-1"))).isInstanceOf(AgentUnavailableException.class);

        // A thread that never ran a turn has nothing to resume after a restart; remembering it
        // would make every later turn fail at resume.
        assertThat(stores.find(task.id()).orElseThrow().sessionReference()).isEmpty();
        service.stopRuntime(task.id(), service.stopImpact(task.id()).generation());

        service.start(command("second", "key-2"));

        assertThat(stores.find(task.id()).orElseThrow().sessionReference()).isPresent();
        driver.complete("done");
    }

    @ParameterizedTest(name = "terminal transaction rollback (outbox failure: {0})")
    @ValueSource(booleans = {false, true})
    void retainsCompletedProviderHandleUntilTerminalTransactionCanRetry(boolean failOutbox)
    {
        AgentTurn running = service.start(command("first", "key-1"));
        AgentTask taskBefore = stores.find(task.id()).orElseThrow();
        AgentTurn turnBefore = stores.find(running.id()).orElseThrow();
        if (failOutbox) {
            stores.failOutboxInsert(AgentEventPayload.Kind.LIFECYCLE, new AgentStorageException("blocked terminal outbox"));
        }
        else {
            stores.failTurnUpdate(TurnState.COMPLETED, new AgentStorageException("blocked terminal transaction"));
        }

        driver.complete("done");

        assertThat(stores.find(task.id())).contains(taskBefore);
        assertThat(stores.find(running.id())).contains(turnBefore);
        assertThat(runtimeRegistry.running(running.id())).isPresent();
        assertThat(stores.find(task.id()).orElseThrow().worktreeMutationClaim()).isPresent();
        assertThat(stores.outboxEntries())
                .filteredOn(entry -> entry.turnId().equals(Optional.of(running.id())))
                .filteredOn(entry -> entry.payload() instanceof AgentEventOutboxPayload.Inline inline
                        && inline.payload() instanceof AgentEventPayload.Lifecycle lifecycle
                        && lifecycle.phase() == AgentEventPayload.LifecyclePhase.TURN_COMPLETED)
                .isEmpty();

        assertThat(service.get(running.id()).state()).isEqualTo(TurnState.COMPLETED);
        assertThat(runtimeRegistry.running(running.id())).isEmpty();
        assertThat(stores.find(task.id()).orElseThrow().worktreeMutationClaim()).isEmpty();
        assertThat(stores.outboxEntries())
                .filteredOn(entry -> entry.turnId().equals(Optional.of(running.id())))
                .filteredOn(entry -> entry.payload() instanceof AgentEventOutboxPayload.Inline inline
                        && inline.payload() instanceof AgentEventPayload.Lifecycle lifecycle
                        && lifecycle.phase() == AgentEventPayload.LifecyclePhase.TURN_COMPLETED)
                .hasSize(1);
    }

    @Test
    void retainsCompletedProviderHandleUntilTerminalEventCanDrain()
    {
        FailOnceDrainEventService configuredEvents = new FailOnceDrainEventService(events, false);
        service = service(driver, runtimeRegistry, configuredEvents);
        AgentTurn running = service.start(command("first", "key-1"));
        configuredEvents.failNextDrain();

        driver.complete("done");

        assertThat(stores.find(running.id()).orElseThrow().state()).isEqualTo(TurnState.COMPLETED);
        assertThat(runtimeRegistry.running(running.id())).isPresent();
        assertThat(stores.listPending(task.id(), 100)).hasSize(1);

        assertThat(service.get(running.id()).state()).isEqualTo(TurnState.COMPLETED);
        assertThat(runtimeRegistry.running(running.id())).isEmpty();
        assertThat(stores.listPending(task.id(), 100)).isEmpty();
    }

    @Test
    void retriesTerminalApprovalCleanupBeforeStartingAnotherTurn()
    {
        AgentTurn first = service.start(command("first", "key-1"));
        approvals.failNextDeny(new AgentStorageException("blocked approval store"));

        driver.complete("done");

        assertThat(stores.find(first.id()).orElseThrow().state()).isEqualTo(TurnState.COMPLETED);
        assertThat(runtimeRegistry.running(first.id())).isPresent();

        AgentTurn second = service.start(command("second", "key-2"));
        assertThat(runtimeRegistry.running(first.id())).isEmpty();
        assertThat(second.state()).isEqualTo(TurnState.RUNNING);
        driver.complete("done");
    }

    @Test
    void terminalizesWithAnAdvancingClock()
    {
        Clock clock = new AdvancingClock(NOW.plusMillis(1));
        metrics = new DefaultAgentMetricsService(stores, stores, logs, clock);
        service = service(driver, runtimeRegistry, events, approvals, clock);
        AgentTurn running = service.start(command("first", "key-1"));

        driver.complete("done");

        assertThat(service.get(running.id()).state()).isEqualTo(TurnState.COMPLETED);
        assertThat(runtimeRegistry.running(running.id())).isEmpty();
        assertThat(stores.find(task.id()).orElseThrow().worktreeMutationClaim()).isEmpty();
    }

    @Test
    void retainsTheClaimForAnExceptionalProviderCompletionUntilExplicitStop()
    {
        AgentTurn running = service.start(command("first", "key-1"));

        // The agent stops the process of a turn that failed outside a result; this one cannot be shown stopped.
        driver.failNextCloseVerification();
        driver.failCompletion(new AgentStorageException("provider future failed"));

        assertThat(service.get(running.id())).satisfies(turn -> {
            assertThat(turn.state()).isEqualTo(TurnState.FAILED);
            assertThat(turn.terminalReason()).contains("provider future failed");
        });
        assertThat(runtimeRegistry.running(running.id())).isEmpty();
        assertThat(stores.find(task.id()).orElseThrow().worktreeMutationClaim()).isPresent();
        assertThatThrownBy(() -> service.start(command("second", "key-2")))
                .isInstanceOf(AgentConflictException.class);

        AgentTask stopped = service.stopRuntime(task.id(), service.stopImpact(task.id()).generation());
        assertThat(stopped.worktreeMutationClaim()).isEmpty();
    }

    @Test
    void persistsUserMessageBeforeStartingProvider()
    {
        driver.beforeStart(() -> {
            assertThat(events.readAfter(task.id(), 0, 100))
                    .filteredOn(event -> event.type() == AgentEventPayload.Kind.USER_MESSAGE)
                    .singleElement()
                    .satisfies(event -> assertThat(((AgentEventPayload.UserMessage) event.payload()).text()).isEqualTo("first"));
            assertThat(stores.outboxEntries())
                    .filteredOn(entry -> entry.payload() instanceof AgentEventOutboxPayload.UserMessageBlob)
                    .singleElement()
                    .satisfies(entry -> {
                        assertThat(entry.sequence()).contains(1L);
                        assertThat(entry.payload()).isInstanceOf(AgentEventOutboxPayload.UserMessageBlob.class);
                    });
            assertThat(stores.list(task.id())).singleElement().satisfies(turn -> {
                assertThat(turn.state()).isEqualTo(TurnState.ACCEPTED);
                assertThat(turn.startedAt()).isPresent();
                assertThat(turn.providerTurnReference()).isEmpty();
            });
            assertThat(events.readAfter(task.id(), 0, 100))
                    .filteredOn(event -> event.payload() instanceof AgentEventPayload.Lifecycle lifecycle
                            && lifecycle.phase() == AgentEventPayload.LifecyclePhase.TURN_STARTED)
                    .hasSize(1);
        });

        AgentTurn turn = service.start(command("first", "key-1"));

        assertThat(turn.state()).isEqualTo(TurnState.RUNNING);
        assertThat(turn.startedAt()).isPresent();
        assertThat(turn.providerTurnReference()).isPresent();
        assertThat(events.readAfter(task.id(), 0, 100))
                .filteredOn(event -> event.payload() instanceof AgentEventPayload.Lifecycle lifecycle
                        && lifecycle.phase() == AgentEventPayload.LifecyclePhase.TURN_STARTED)
                .hasSize(1);
        driver.complete("done");
        assertThat(service.get(turn.id()).state()).isEqualTo(TurnState.COMPLETED);
    }

    @Test
    void doesNotStartProviderWhenUserMessageCannotDrain()
    {
        service = service(driver, new AgentRuntimeRegistry(stores, ignored -> {}, ignored -> false, true), new FailOnceDrainEventService(events));

        assertThatThrownBy(() -> service.start(command("first", "key-1")))
                .isInstanceOf(AgentStorageException.class)
                .hasMessage("blocked event log");

        assertThat(driver.openedReferences()).isEmpty();
        assertThat(stores.list(task.id()))
                .singleElement()
                .satisfies(turn -> assertThat(turn.state()).isEqualTo(TurnState.FAILED));
        assertThat(stores.outboxEntries())
                .hasSize(2)
                .allSatisfy(entry -> assertThat(entry.sequence()).isPresent());
        assertThat(stores.list(task.id())).singleElement().satisfies(turn -> assertThat(turn.startedAt()).isEmpty());
    }

    @Test
    void retainsTheClaimWhenAKnownUnsentSessionCannotBeVerifiedClosed()
    {
        FailOnceDrainEventService failingEvents = failLifecycleDrain(AgentEventPayload.LifecyclePhase.TURN_STARTED, true);
        service = service(driver, runtimeRegistry, failingEvents);
        driver.failNextCloseVerification();

        assertThatThrownBy(() -> service.start(command("first", "key-1")))
                .isInstanceOf(AgentStorageException.class)
                .hasMessage("blocked lifecycle event")
                .satisfies(failure -> assertThat(failure.getSuppressed())
                        .singleElement()
                        .satisfies(suppressed -> {
                            assertThat(suppressed).isInstanceOf(AgentUnavailableException.class);
                            assertThat(suppressed.getMessage())
                                    .isEqualTo("The session's process could not be shown to have exited");
                        }));

        assertThat(driver.commands()).isEmpty();
        assertThat(stores.list(task.id())).singleElement().satisfies(turn -> {
            assertThat(turn.state()).isEqualTo(TurnState.FAILED);
            assertThat(turn.knownUnsent()).isTrue();
        });
        assertThat(stores.find(task.id()).orElseThrow().worktreeMutationClaim()).isPresent();
        assertThat(runtimeRegistry.session(task.id())).isPresent();
        assertThat(runtimeRegistry.unverifiedClose(task.id())).isPresent();
        assertThatThrownBy(() -> service.start(command("do not overlap", "key-2")))
                .isInstanceOf(AgentConflictException.class);

        AgentTask stopped = service.stopRuntime(task.id(), service.stopImpact(task.id()).generation());

        assertThat(stopped.worktreeMutationClaim()).isEmpty();
        assertThat(runtimeRegistry.session(task.id())).isEmpty();
        AgentTurn next = service.start(command("second", "key-2"));
        driver.complete("done");
        assertThat(service.get(next.id()).state()).isEqualTo(TurnState.COMPLETED);
    }

    @Test
    void drainsPendingUserMessageBeforeReturningIdempotentTurnOrStartingAnother()
    {
        service = service(driver, new AgentRuntimeRegistry(stores, ignored -> {}, ignored -> false, true), new FailOnceDrainEventService(events));

        assertThatThrownBy(() -> service.start(command("first", "key-1")))
                .isInstanceOf(AgentStorageException.class)
                .hasMessage("blocked event log");

        AgentTurn repeated = service.start(command("ignored", "key-1"));

        assertThat(repeated.state()).isEqualTo(TurnState.FAILED);
        assertThat(driver.openedReferences()).isEmpty();
        assertThat(stores.outboxEntries())
                .hasSize(2)
                .allSatisfy(entry -> assertThat(entry.sequence()).isPresent());

        AgentTurn next = service.start(command("second", "key-2"));
        driver.complete("done");

        assertThat(service.get(next.id()).state()).isEqualTo(TurnState.COMPLETED);
        assertThat(events.readAfter(task.id(), 0, 100))
                .filteredOn(event -> event.type() == AgentEventPayload.Kind.USER_MESSAGE)
                .extracting(event -> ((AgentEventPayload.UserMessage) event.payload()).text())
                .containsExactly("first", "second");
    }

    @Test
    void aRestrictedAccountCannotResumeAnExistingTaskInAnotherRepository()
    {
        service.start(command("first", "key-1"));
        driver.complete("done");
        useScopedLanes().workspaceAccess((lane, workspaceId) -> {
            if (lane.equals(driver.id()) && workspaceId.equals(task.workspaceId())) {
                throw new AgentUnavailableException("Account belongs to another repository");
            }
        });
        assertThatThrownBy(() -> service.start(command("second", "key-2")))
                .isInstanceOf(AgentUnavailableException.class).hasMessageContaining("another repository");
        assertThat(driver.commands()).hasSize(1);
        assertThat(stores.list(task.id())).hasSize(1);
    }

    @Test
    void rejectsUnavailableProviderBeforePersistingTurnOrUserMessage()
    {
        driver.unavailable();

        assertThatThrownBy(() -> service.start(command("first", "key-1")))
                .isInstanceOf(AgentUnavailableException.class)
                .hasMessageContaining("unavailable");

        assertThat(stores.list(task.id())).isEmpty();
        assertThat(events.readAfter(task.id(), 0, 100)).isEmpty();
        assertThat(stores.find(task.id()).orElseThrow().state()).isEqualTo(TaskState.OPEN);
        assertThat(driver.openedReferences()).isEmpty();
    }

    @Test
    void returnsIdempotentTurnWithoutRequiringProviderAgain()
    {
        AgentTurn first = service.start(command("first", "key-1"));
        driver.complete("done");
        driver.unavailable();

        assertThat(service.start(command("ignored", "key-1"))).isEqualTo(service.get(first.id()));
        assertThat(driver.commands()).hasSize(1);
    }

    @Test
    void recordsASessionReferenceOnlyOnceTheProviderHasSavedTheSession()
    {
        driver.sessionSaved(false);
        service.start(command("first", "key-1"));
        assertThat(taskService.get(task.id()).sessionReference()).isEmpty();

        driver.sessionSaved(true);
        driver.complete("done");

        assertThat(taskService.get(task.id()).sessionReference()).isPresent();
    }

    @Test
    void forgetsASessionTheProviderNeverSaved()
    {
        driver.sessionSaved(false);
        service.start(command("first", "key-1"));

        driver.complete("done");

        // Resuming it would fail on every later turn, so the next turn starts a fresh session instead.
        assertThat(taskService.get(task.id()).sessionReference()).isEmpty();
    }

    @Test
    void rejectsConcurrentTurnAndCancelsTheLiveProviderRun()
    {
        AgentTurn running = service.start(command("first", "key-1"));
        driver.beforeCancel(() -> assertThat(approvals.deniedTurns).contains(running.id()));

        assertThatThrownBy(() -> service.start(command("second", "key-2")))
                .isInstanceOf(AgentConflictException.class)
                .hasMessageContaining("active turn");

        AgentTurn cancelled = service.cancel(running.id());
        assertThat(cancelled.state()).isEqualTo(TurnState.CANCELLED);
        assertThat(cancelled.cancellationRequestedAt()).contains(NOW);
        assertThat(approvals.deniedTurns).contains(running.id());
    }

    @Test
    void stillCancelsProviderWhenDurableApprovalDenialFails()
    {
        AgentTurn running = service.start(command("first", "key-1"));
        approvals.failNextDeny(new AgentStorageException("blocked approval store"));

        assertThatThrownBy(() -> service.cancel(running.id()))
                .isInstanceOf(AgentStorageException.class)
                .hasMessageContaining("blocked approval store");

        assertThat(service.get(running.id()).state()).isEqualTo(TurnState.CANCELLED);
    }

    @Test
    void releasesTaskLockBeforeCallingProviderCancellation()
    {
        AgentTurn running = service.start(command("first", "key-1"));
        // A request while the turn stops is refused, as a handler failure is.
        driver.beforeCancel(() -> CompletableFuture.runAsync(() -> assertThat(driver.requestApproval(statusApproval(), Duration.ofSeconds(10))
                .toCompletableFuture().join()).isEqualTo(Decision.DENY))
                .orTimeout(5, TimeUnit.SECONDS)
                .join());

        assertThat(service.cancel(running.id()).state()).isEqualTo(TurnState.CANCELLED);
    }

    @Test
    void releasesTaskLockBeforeDenyingApprovalsAfterCompletion()
    {
        approvals.beforeDeny(() -> awaitTaskLock(runtimeRegistry));
        AgentTurn running = service.start(command("first", "key-1"));

        driver.complete("done");

        assertThat(service.get(running.id()).state()).isEqualTo(TurnState.COMPLETED);
        assertThat(approvals.deniedTurns).contains(running.id());
    }

    @Test
    void releasesTaskLockBeforeDenyingApprovalsAfterStartFailure()
    {
        approvals.beforeDeny(() -> awaitTaskLock(runtimeRegistry));
        driver.failNextStart();

        assertThatThrownBy(() -> service.start(command("fail", "key-1")))
                .isInstanceOf(AgentUnavailableException.class)
                .hasMessageContaining("start failed");

        assertThat(stores.list(task.id())).singleElement().satisfies(turn -> assertThat(turn.state()).isEqualTo(TurnState.FAILED));
    }

    @Test
    void aProviderWithdrawsAnApprovalItSettledItself()
    {
        DefaultAgentApprovalService durableApprovals = durableApprovals(runtimeRegistry);
        service = service(driver, runtimeRegistry, events, durableApprovals);
        AgentTurn running = service.start(command("Inspect", "approval-withdrawn"));
        CompletableFuture<Decision> pending = driver.requestApproval(statusApproval(), Duration.ofMinutes(5)).toCompletableFuture();
        assertThat(stores.listPending(running.id())).hasSize(1);

        pending.cancel(false);

        assertThat(stores.listPending(running.id())).isEmpty();
        assertThat(events.readAfter(task.id(), 0, 100)).anySatisfy(event -> assertThat(event.payload())
                .isInstanceOfSatisfying(AgentEventPayload.ApprovalResolved.class,
                        resolved -> assertThat(resolved.outcome()).isEqualTo(AgentEventPayload.ApprovalOutcome.CANCELLED)));
        driver.complete("The agent that asked was closed");
    }

    @Test
    void anApprovalPastItsWaitIsDeniedAndTheAgentCarriesOn()
            throws Exception
    {
        DefaultAgentApprovalService durableApprovals = durableApprovals(runtimeRegistry);
        service = service(driver, runtimeRegistry, events, durableApprovals);
        AgentTurn running = service.start(command("Inspect", "approval-timeout"));

        Decision expired = driver.requestApproval(statusApproval(), Duration.ofMillis(20))
                .toCompletableFuture().get(5, TimeUnit.SECONDS);

        assertThat(expired).isEqualTo(Decision.DENY);
        // The agent stopped waiting, so the card closes.
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!stores.listPending(running.id()).isEmpty() && System.nanoTime() < deadline) {
            Thread.sleep(1);
        }
        assertThat(stores.listPending(running.id())).isEmpty();
        CompletableFuture<Decision> next = driver.requestApproval(statusApproval(), Duration.ofMinutes(1)).toCompletableFuture();
        ApprovalId approvalId = stores.listPending(running.id()).getFirst().request().id();
        durableApprovals.resolve(new ResolveApprovalCommand(approvalId, ApprovalDecision.Decision.DENY, false, ImmutableMap.of()));
        assertThat(next.join()).isEqualTo(Decision.DENY);
        driver.complete("Denied action was skipped");
    }

    @Test
    void aStoppedSessionsApprovalCallbackCannotCreateAGateForTheNextTurn()
    {
        DefaultAgentApprovalService durableApprovals = durableApprovals(runtimeRegistry);
        service = service(driver, runtimeRegistry, events, durableApprovals);
        AgentTurn first = service.start(command("First request", "approval-first"));
        FakeAgent.FakeTurn oldTurn = driver.turn();
        service.stopRuntime(task.id(), service.stopImpact(task.id()).generation());
        AgentTurn next = service.start(command("Next request", "approval-next"));

        // The stopped session asks nobody, so its late request gets no card under the next turn.
        assertThat(oldTurn.ask(statusApproval(), Duration.ofMinutes(1)).toCompletableFuture().join())
                .isEqualTo(Decision.DENY);

        assertThat(stores.listPending(first.id())).isEmpty();
        assertThat(stores.listPending(next.id())).isEmpty();
        assertThat(events.readAfter(task.id(), 0, 100)).noneMatch(event -> event.payload() instanceof AgentEventPayload.ApprovalRequested);
        assertThat(driver.openedContexts()).hasSize(2);
        CompletableFuture<Decision> current = driver.openedContexts().getLast().options().approvals()
                .decide(statusApproval()).toCompletableFuture();
        ApprovalId approvalId = stores.listPending(next.id()).getFirst().request().id();
        durableApprovals.resolve(new ResolveApprovalCommand(approvalId, ApprovalDecision.Decision.DENY, false, ImmutableMap.of()));
        assertThat(current.join()).isEqualTo(Decision.DENY);
        driver.complete("Current request finished");
    }

    @Test
    void nextReadClosesApprovalWhenCompletionDenialCouldNotPersist()
    {
        DefaultAgentApprovalService durableApprovals = durableApprovals(runtimeRegistry);
        service = service(driver, runtimeRegistry, events, durableApprovals);
        AgentTurn running = service.start(command("first", "key-1"));
        Approval providerRequest = statusApproval();
        CompletableFuture<Decision> provider = driver.requestApproval(providerRequest, Duration.ofMinutes(1))
                .toCompletableFuture();
        ApprovalRequest approval = stores.listPending(running.id()).getFirst().request();
        stores.failApprovalResolve(new AgentStorageException("blocked approval resolution"));

        driver.complete("done");

        assertThat(stores.find(approval.id()).orElseThrow().pending()).isTrue();
        assertThat(provider).isCompletedWithValue(Decision.DENY);

        assertThat(service.get(running.id()).state()).isEqualTo(TurnState.COMPLETED);
        assertThat(stores.find(approval.id()).orElseThrow().pending()).isFalse();
        assertThat(runtimeRegistry.running(running.id())).isEmpty();
    }

    @Test
    void restartClosesApprovalWhenFailedStartDenialCouldNotPersist()
    {
        DefaultAgentApprovalService durableApprovals = durableApprovals(runtimeRegistry);
        service = service(driver, runtimeRegistry, events, durableApprovals);
        ApprovalId approvalId = ApprovalId.random();
        driver.beforeStart(() -> {
            AgentTurn accepted = stores.findActive(task.id()).orElseThrow();
            durableApprovals.request(new ApprovalRequest(approvalId, task.id(), accepted.id(), approvalRequest("start-approval"), NOW), Duration.ofMinutes(1));
            stores.failApprovalResolve(new AgentStorageException("blocked approval resolution"));
            // A provider that already asked for approval may have started the turn.
            throw new AgentDeliveryUncertainException("start failed after approval", null);
        });

        assertThatThrownBy(() -> service.start(command("fail", "key-1")))
                .isInstanceOf(AgentDeliveryUncertainException.class)
                .hasMessage("start failed after approval");

        assertThat(stores.list(task.id())).singleElement().satisfies(turn -> assertThat(turn.state()).isEqualTo(TurnState.INTERRUPTED));
        assertThat(stores.find(approvalId).orElseThrow().pending()).isTrue();

        durableApprovals(new AgentRuntimeRegistry(stores, ignored -> {}, ignored -> false, true)).denyAllPending();

        assertThat(stores.find(approvalId).orElseThrow().pending()).isFalse();
    }

    @Test
    void routesProviderApprovalForTheCurrentTurn()
    {
        AgentTurn running = service.start(command("approval", "key-1"));
        Approval request = new Approval.Command(Source.root(), "Run command", ImmutableSet.of(Decision.Kind.ALLOW_ONCE, Decision.Kind.DENY), "Run tests", Path.of("/work"),
                false, ImmutableList.of());

        Decision decision = driver.requestApproval(request, Duration.ofSeconds(10))
                .toCompletableFuture()
                .join();

        assertThat(decision.kind()).isEqualTo(Decision.Kind.ALLOW_ONCE);
        assertThat(approvals.requests).singleElement().satisfies(approval -> {
            assertThat(approval.taskId()).isEqualTo(task.id());
            assertThat(approval.turnId()).isEqualTo(running.id());
            assertThat(approval.providerRequest().kind()).isEqualTo(ProviderApprovalRequest.Kind.COMMAND);
            assertThat(approval.providerRequest().detail()).isEqualTo("Run tests");
            assertThat(approval.providerRequest().command()).contains("Run tests");
        });
        driver.complete("approved");
    }

    @Test
    void rejectsProviderApprovalAfterTurnFinishes()
    {
        AgentTurn running = service.start(command("approval", "key-1"));
        FakeAgent.FakeTurn turn = driver.turn();
        driver.complete("done");

        assertThat(service.get(running.id()).state()).isEqualTo(TurnState.COMPLETED);
        // A request after the turn ended belongs to no turn, so it is denied without a card.
        assertThat(turn.ask(statusApproval(), Duration.ofSeconds(10)).toCompletableFuture().join())
                .isEqualTo(Decision.DENY);
        assertThat(approvals.requests).isEmpty();
    }

    @Test
    void warmTurnsKeepOneSessionAndRenameRetiresItBeforeChangingTheBranch()
    {
        driver.enableReuse();
        AgentTurn first = service.start(command("first", "warm-first"));
        driver.complete("first answer");
        assertThat(runtimeRegistry.retained(task.id())).isTrue();
        AgentTurn second = service.start(command("second", "warm-second"));
        driver.complete("second answer");
        assertThat(driver.openedContexts()).hasSize(1);
        assertThat(service.get(first.id()).state()).isEqualTo(TurnState.COMPLETED);
        assertThat(service.get(second.id()).state()).isEqualTo(TurnState.COMPLETED);

        String renamed = TaskBranches.generate(task.id(), "user", "Renamed task");
        service.synchronizeWorktree(task.id(), taskService.get(task.id()).version(), current -> {
            assertThat(runtimeRegistry.session(task.id())).isEmpty();
            stores.update(current.withBranch(renamed, NOW));
        });
        service.start(command("after rename", "warm-renamed"));
        assertThat(driver.openedContexts()).hasSize(2);
        assertThat(driver.openedReferences().getLast()).isEqualTo(driver.openedReferences().getFirst());
        assertThat(instructionTasks.getLast().taskWorktree().orElseThrow().generatedBranch()).isEqualTo(renamed);
        driver.complete("renamed answer");
        assertThat(runtimeRegistry.retained(task.id())).isTrue();
        completionService().complete(new CompleteAgentTaskCommand(task.id(), Optional.empty()));
        assertThat(runtimeRegistry.session(task.id())).isEmpty();
        worktrees.onCleanup = checkout -> {
            assertThat(checkout.generatedBranch()).isEqualTo(renamed);
            assertThat(runtimeRegistry.session(task.id())).isEmpty();
        };
        completionService().cleanupWorktree(task.id());
        worktrees.onDelete = checkout -> assertThat(checkout.generatedBranch()).isEqualTo(renamed);
        completionService().delete(task.id());
        assertThat(stores.find(task.id())).isEmpty();
    }

    @Test
    void warmSessionCloseFailurePreventsWorktreeMutationAndIsRetryable()
    {
        driver.enableReuse();
        service.start(command("first", "warm-failed-close"));
        driver.complete("answer");
        driver.failNextCloseVerification();
        AtomicBoolean mutated = new AtomicBoolean();
        long version = taskService.get(task.id()).version();
        assertThatThrownBy(() -> service.synchronizeWorktree(task.id(), version, current -> mutated.set(true))).hasMessageContaining("could not be shown");
        assertThat(mutated).isFalse();
        assertThat(runtimeRegistry.unverifiedClose(task.id())).isPresent();
        assertThatThrownBy(() -> service.start(command("blocked", "warm-blocked"))).hasMessageContaining("not verified stopped");
        service.stopRuntime(task.id(), "task:" + taskService.get(task.id()).version());
        service.synchronizeWorktree(task.id(), taskService.get(task.id()).version(), current -> mutated.set(true));
        assertThat(mutated).isTrue();
    }

    @Test
    void changedInstructionsRestartWarmSessionWithoutChangingConversationIdentity()
    {
        driver.enableReuse();
        service.start(command("first", "warm-instructions-first"));
        driver.complete("answer");
        managedInstructions.set("New instructions");
        service.start(command("second", "warm-instructions-second"));
        assertThat(driver.openedContexts()).hasSize(2);
        assertThat(driver.openedReferences().getLast()).isEqualTo(driver.openedReferences().getFirst());
        driver.complete("answer");
    }

    @Test
    void resumesPersistedSessionAfterRuntimeRegistryIsLost()
    {
        driver.enableReuse();
        AgentTurn first = service.start(command("first", "key-1"));
        driver.complete("first response");
        assertThat(service.get(first.id()).state()).isEqualTo(TurnState.COMPLETED);
        assertThat(runtimeRegistry.retained(task.id())).isTrue();
        AgentSessionRef reference = stores.find(task.id()).orElseThrow().sessionReference().orElseThrow();

        DeterministicAgent resumedDriver = new DeterministicAgent();
        DefaultAgentTurnService resumedService = service(resumedDriver, new AgentRuntimeRegistry(stores, ignored -> {}, ignored -> false, true));
        AgentTurn second = resumedService.start(command("second", "key-2"));

        assertThat(resumedDriver.openedReferences()).containsExactly(reference);
        resumedDriver.complete("second response");
        assertThat(resumedService.get(second.id()).state()).isEqualTo(TurnState.COMPLETED);
    }

    @Test
    void resolvesManagedInstructionsWithInteractiveAndWorkflowTaskIdentity()
    {
        AgentTask interactive = interactiveTask("Implement the change");

        for (AgentTask candidate : ImmutableList.of(task, interactive)) {
            AgentTurn running = service.start(new StartAgentTurnCommand(candidate.id(), typed("first"), ImmutableList.of(), "identity"));
            assertThat(instructionTasks.getLast()).isEqualTo(candidate
                    .claimWorktreeMutation(WorktreeMutationClaim.turn(running.id(), running.createdAt()), running.createdAt()).withVersion(candidate.version() + 1));
            driver.complete("done");
        }
        assertThat(instructionTasks).extracting(AgentTask::interactive).containsExactly(false, true);
        assertThat(instructionTasks).extracting(AgentTask::permissionPolicy).containsExactly(AgentPermissionPolicy.AUTO, AgentPermissionPolicy.AUTO);
    }

    @Test
    void refreshesManagedInstructionsForNewResumedAndQueuedTurns()
    {
        managedInstructions.set("Lead with the next action.");
        AgentTurn first = service.start(command("first", "key-1"));
        FakeAgent.Opened firstContext = driver.openedContexts().getFirst();
        assertThat(firstContext.options().instructions().orElse("")).contains("Lead with the next action.");
        assertThat(instructionTasks).containsExactly(task
                .claimWorktreeMutation(WorktreeMutationClaim.turn(first.id(), first.createdAt()), first.createdAt()).withVersion(task.version() + 1));

        managedInstructions.set("Keep each explanation short.");
        assertThat(firstContext.options().instructions().orElse("")).contains("Lead with the next action.");
        driver.complete("first response");
        AgentSessionRef reference = stores.find(task.id()).orElseThrow().sessionReference().orElseThrow();

        DeterministicAgent resumedDriver = new DeterministicAgent();
        DefaultAgentTurnService resumedService = service(resumedDriver, new AgentRuntimeRegistry(stores, ignored -> {}, ignored -> false, true));
        resumedService.start(command("second", "key-2"));
        assertThat(resumedDriver.openedContexts()).singleElement().satisfies(context -> {
            assertThat(driver.resumed(context)).contains(reference);
            assertThat(context.options().instructions().orElse("")).contains("Keep each explanation short.");
        });

        resumedService.enqueue(new QueueAgentInputCommand(task.id(), taskService.get(task.id()).version(), typed("third"), ImmutableList.of(), "queue-1", Optional.empty()));
        managedInstructions.set("");
        resumedDriver.complete("second response");

        // The agent's instructions lead with the task's standing rules; the user's own instructions follow them.
        assertThat(resumedDriver.openedContexts()).extracting(opened -> opened.options().instructions().orElse("")).satisfiesExactly(
                instructions -> assertThat(instructions).contains("Keep each explanation short."),
                instructions -> assertThat(instructions).doesNotContain("Keep each explanation short."));
        assertThat(resumedDriver.commands()).extracting(started -> started.input().text()).containsExactly("second", "third");
        assertThat(instructionTasks).hasSize(3).allSatisfy(instructionTask -> {
            assertThat(instructionTask.id()).isEqualTo(task.id());
            assertThat(instructionTask.interactive()).isFalse();
            assertThat(instructionTask.permissionPolicy()).isEqualTo(AgentPermissionPolicy.AUTO);
        });
        assertThat(instructionTasks.get(1).sessionReference()).contains(reference);
        assertThat(instructionTasks.get(2).sessionReference()).contains(reference);
        resumedDriver.complete("third response");
    }

    @Test
    void stopsAnUncertainStartWithoutResendingIt()
    {
        driver.failNextStartUncertainly();

        assertThatThrownBy(() -> service.start(command("fail", "key-1")))
                .isInstanceOf(AgentDeliveryUncertainException.class)
                .hasMessageContaining("not acknowledged");
        // The provider may have taken the turn, so it ends interrupted rather than unsent, and its process is stopped.
        assertThat(stores.list(task.id())).singleElement().satisfies(turn -> {
            assertThat(turn.state()).isEqualTo(TurnState.INTERRUPTED);
            assertThat(turn.knownUnsent()).isFalse();
            assertThat(turn.startedAt()).isPresent();
            assertThat(turn.providerTurnReference()).isEmpty();
            assertThat(turn.terminalReason()).isPresent();
        });
        assertThat(stores.find(task.id()).orElseThrow().state()).isEqualTo(TaskState.OPEN);
        assertThat(stores.find(task.id()).orElseThrow().worktreeMutationClaim()).isEmpty();
        assertThat(stores.findActive(task.id())).isEmpty();
        assertThat(driver.commands()).isEmpty();
        // Nothing resends it; the user's next message is a turn of its own.
        assertThat(service.start(command("next request", "key-2"))).isNotNull();
        driver.complete("done");
    }

    @Test
    void cancelsProviderWhenRunningTurnCannotPersist()
    {
        boolean[] cancelled = {false};
        driver.beforeCancel(() -> cancelled[0] = true);
        stores.failTurnUpdate(TurnState.RUNNING, new AgentStorageException("blocked turn store"));

        assertThatThrownBy(() -> service.start(command("fail", "key-1")))
                .isInstanceOf(AgentStorageException.class)
                .hasMessage("blocked turn store");

        assertThat(cancelled[0]).isTrue();
        assertThat(stores.find(task.id()).orElseThrow().state()).isEqualTo(TaskState.OPEN);
        assertThat(stores.list(task.id())).singleElement().satisfies(turn -> {
            assertThat(turn.state()).isEqualTo(TurnState.CANCELLED);
            assertThat(turn.startedAt()).isPresent();
            assertThat(turn.providerTurnReference()).isEmpty();
            assertThat(turn.knownUnsent()).isFalse();
        });

        AgentTurn repeated = service.start(command("do not resend", "key-1"));
        assertThat(repeated.id()).isEqualTo(stores.list(task.id()).getFirst().id());
        assertThat(driver.commands()).hasSize(1);
    }

    @Test
    void preservesEachTurnsEffectiveSettingsAndOpaqueAttachmentReferences()
    {
        Path attachmentPath = temporaryDirectory.resolve("image.png").toAbsolutePath();
        AgentAttachment attachment = new AgentAttachment(UUID.randomUUID().toString(), "image.png", "image/png", attachmentPath);
        AgentTurn first = service.start(new StartAgentTurnCommand(task.id(), typed("first"), ImmutableList.of(attachment), "key-1"));
        AgentTurnSettings firstSettings = first.settings().orElseThrow();
        assertThat(firstSettings.model()).contains("model-a");
        assertThat(firstSettings.effort()).contains("low");
        assertThat(firstSettings.permissionPolicy()).isEqualTo(AgentPermissionPolicy.AUTO);
        assertThat(firstSettings.maximumRuntime()).isEqualTo(Duration.ofMinutes(5));
        assertThat(firstSettings.attachments()).singleElement().satisfies(reference -> {
            assertThat(reference.id()).isNotBlank();
            assertThat(reference.name()).isEqualTo("image.png");
            assertThat(reference.mediaType()).isEqualTo("image/png");
            assertThat(reference.id()).doesNotContain(attachmentPath.toString());
        });
        assertThat(events.readAfter(task.id(), 0, 100))
                .filteredOn(event -> event.type() == AgentEventPayload.Kind.USER_MESSAGE)
                .singleElement()
                .satisfies(event -> assertThat(((AgentEventPayload.UserMessage) event.payload()).attachments())
                        .isEqualTo(firstSettings.attachments()));
        driver.complete("first response");

        AgentTask current = taskService.get(task.id());
        taskService.updateDefaults(new UpdateAgentTaskDefaultsCommand(
                task.id(),
                current.version(),
                new AgentTaskDefaults(Optional.of("model-b"), Optional.of("high"), AgentPermissionPolicy.AUTO)));
        AgentTurn second = service.start(command("second", "key-2"));
        driver.complete("second response");

        assertThat(stores.find(first.id()).orElseThrow().settings()).contains(firstSettings);
        AgentTurnSettings secondSettings = stores.find(second.id()).orElseThrow().settings().orElseThrow();
        assertThat(secondSettings.model()).contains("model-b");
        assertThat(secondSettings.effort()).contains("high");
        assertThat(secondSettings.permissionPolicy()).isEqualTo(AgentPermissionPolicy.AUTO);
        assertThat(secondSettings.maximumRuntime()).isEqualTo(Duration.ofMinutes(5));
        assertThat(secondSettings.attachments()).isEmpty();
        assertThat(driver.commands().getFirst().input().attachments())
                .extracting(Input.Attachment::file)
                .containsExactly(attachmentPath);
        assertThat(driver.openedContexts()).satisfiesExactly(
                firstContext -> {
                    assertThat(driver.resumed(firstContext)).isEmpty();
                    assertThat(firstContext.options().model()).contains("model-a");
                    assertThat(firstContext.options().effort()).contains("low");
                },
                secondContext -> {
                    assertThat(driver.resumed(secondContext)).contains(driver.openedReferences().getFirst());
                    assertThat(secondContext.options().model()).contains("model-b");
                    assertThat(secondContext.options().effort()).contains("high");
                });
        assertThat(driver.openedReferences())
                .hasSize(2)
                .allSatisfy(reference -> assertThat(reference).isEqualTo(driver.openedReferences().getFirst()));
    }

    @Test
    void revokedAccessPreventsSteeringQueueingAndProviderRetries()
    {
        TestLanes restricted = useScopedLanes();
        service.retryWait((_, retry) -> retry.run());
        AgentTurn first = service.start(command("first", "key-1"));
        restricted.repositoryAccess((_, _) -> {
            throw new IllegalArgumentException("Repository access denied");
        });

        assertThatThrownBy(() -> service.steer(new SteerAgentTurnCommand(first.id(), typed("also this"), ImmutableList.of(), "steer-1")))
                .hasMessage("Repository access denied");
        assertThat(driver.steers()).isEmpty();
        assertThat(service.findSteerByIdempotencyKey(first.id(), "steer-1")).isEmpty();
        QueueAgentInputCommand next = new QueueAgentInputCommand(task.id(), taskService.get(task.id()).version(), typed("next"), ImmutableList.of(), "queue-1", Optional.empty());
        assertThatThrownBy(() -> service.enqueue(next)).hasMessage("Repository access denied");
        assertThat(stores.listQueued(task.id())).isEmpty();

        driver.failTransiently("Selected model is at capacity.");
        assertThat(service.get(first.id()).terminalReason()).hasValueSatisfying(reason -> assertThat(reason).contains("Repository access denied"));
        assertThat(driver.commands()).hasSize(1);
    }

    @Test
    void steersTheRunningTurnAndRecordsTheDelivery()
    {
        AgentTurn first = service.start(command("first", "key-1"));

        AgentInputDelivery delivery = service.steer(new SteerAgentTurnCommand(first.id(), typed("also this"), ImmutableList.of(), "steer-1"));

        assertThat(delivery.state()).isEqualTo(AgentInputDelivery.State.DELIVERED);
        assertThat(driver.steers()).extracting(Input::text).containsExactly("also this");
        // The message was durable before the send, as a steer into the same turn.
        assertThat(events.readAfter(task.id(), 0, 100))
                .filteredOn(event -> event.type() == AgentEventPayload.Kind.USER_MESSAGE)
                .extracting(event -> ((AgentEventPayload.UserMessage) event.payload()).deliveryKind())
                .containsExactly(AgentEventPayload.DeliveryKind.TURN, AgentEventPayload.DeliveryKind.STEER);
        assertThat(events.readAfter(task.id(), 0, 100))
                .filteredOn(event -> event.type() == AgentEventPayload.Kind.USER_MESSAGE)
                .allSatisfy(event -> assertThat(event.turnId()).contains(first.id()));
        // A repeated key is the same delivery, not a second send.
        assertThat(service.steer(new SteerAgentTurnCommand(first.id(), typed("ignored"), ImmutableList.of(), "steer-1")).id()).isEqualTo(delivery.id());
        assertThat(driver.steers()).hasSize(1);

        driver.complete("done");
        // The turn the user was looking at has ended: a steer for it is stale, never delivered to the next one.
        assertThatThrownBy(() -> service.steer(new SteerAgentTurnCommand(first.id(), typed("late"), ImmutableList.of(), "steer-2")))
                .isInstanceOf(AgentConflictException.class)
                .hasMessageContaining("not running");
        assertThat(driver.steers()).hasSize(1);
    }

    @Test
    void whatTheUserAddsToARunningTurnIsReportedOnceTheAgentHasItAndNeverWhenItWasRefused()
    {
        List<String> added = new ArrayList<>();
        reviewTurnInput = new ReviewTurnInputResolver()
        {
            @Override
            public String prepare(AgentTask acceptedTask, AgentTurn turn, String message, String words)
            {
                return message;
            }

            @Override
            public void added(AgentTask runningTask, SentWords message)
            {
                assertThat(driver.steers()).extracting(Input::text).contains(message.text());
                assertThat(events.readAfter(runningTask.id(), 0, 100)).filteredOn(event -> event.type() == AgentEventPayload.Kind.USER_MESSAGE)
                        .extracting(event -> ((AgentEventPayload.UserMessage) event.payload()).text()).endsWith(message.text());
                added.add(message.words());
                throw new IllegalStateException("The database is locked");
            }
        };
        AgentTurn first = service.start(command("first", "key-1"));
        SentWords page = typed("Follow this").followedBy("\n\nText of “Limits” from https://wiki.demo.example/limits:\n```\n10 MB\n```");
        SteerAgentTurnCommand steer = new SteerAgentTurnCommand(first.id(), page, ImmutableList.of(), "steer-1");

        assertThat(service.steer(steer).state()).isEqualTo(AgentInputDelivery.State.DELIVERED);
        // The same key is the same message.
        service.steer(steer);
        QueuedAgentInput waiting = service.enqueue(new QueueAgentInputCommand(task.id(), taskService.get(task.id()).version(), typed("And this now"), ImmutableList.of(),
                "queue-1", Optional.empty()));
        service.steerQueued(task.id(), first.id(), waiting.id());
        assertThat(added).containsExactly("Follow this", "And this now");

        driver.failNextSteer(new AgentUnavailableException("provider refused the input"));
        assertThat(service.steer(new SteerAgentTurnCommand(first.id(), typed("Refused"), ImmutableList.of(), "steer-2")).state()).isEqualTo(AgentInputDelivery.State.FAILED);
        assertThat(added).hasSize(2);
    }

    @Test
    void steersTheFullQueuedInputOnceWithoutStartingItAgain()
    {
        AgentTurn first = service.start(command("first", "key-1"));
        var attachment = resources.storeAttachment(new StoreAgentAttachmentCommand(task.id(), "queued.png", "image/png",
                Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=")));
        String message = "Full queued instructions\n".repeat(30);
        QueuedAgentInput input = service.enqueue(new QueueAgentInputCommand(
                task.id(), taskService.get(task.id()).version(), typed(message), ImmutableList.of(attachment.input()), "queue-steer", Optional.empty()));
        driver.beforeSteer(() -> {
            assertThat(service.queued(task.id())).isEmpty();
            assertThat(stores.find(input.id()).orElseThrow().state()).isEqualTo(QueuedAgentInput.State.STARTED);
        });

        AgentInputDelivery delivery = service.steerQueued(task.id(), first.id(), input.id());

        assertThat(delivery.state()).isEqualTo(AgentInputDelivery.State.DELIVERED);
        assertThat(driver.steers()).singleElement().satisfies(steer -> {
            assertThat(steer.text()).isEqualTo(message);
            assertThat(steer.attachments()).extracting(Input.Attachment::mediaType, Input.Attachment::file)
                    .containsExactly(tuple(attachment.input().mediaType(), attachment.input().path()));
        });
        assertThat(stores.find(input.id())).hasValueSatisfying(queued -> {
            assertThat(queued.turnId()).contains(first.id());
            assertThat(queued.messageEventId()).contains(EventId.steerMessage(delivery.id()));
        });
        assertThat(service.steerQueued(task.id(), first.id(), input.id()).id()).isEqualTo(delivery.id());
        assertThat(driver.steers()).hasSize(1);
        assertThat(events.readAfter(task.id(), 0, 100))
                .filteredOn(event -> event.type() == AgentEventPayload.Kind.USER_MESSAGE)
                .extracting(event -> ((AgentEventPayload.UserMessage) event.payload()).text()).containsExactly("first", message);
        driver.complete("done");
        assertThat(stores.findActive(task.id())).isEmpty();
        assertThat(service.steerQueued(task.id(), first.id(), input.id()).id()).isEqualTo(delivery.id());
    }

    @Test
    void neverRequeuesAnUncertainQueuedSteer()
    {
        AgentTurn first = service.start(command("first", "key-1"));
        QueuedAgentInput input = service.enqueue(new QueueAgentInputCommand(
                task.id(), taskService.get(task.id()).version(), typed("queued uncertain"), ImmutableList.of(), "uncertain", Optional.empty()));
        driver.failNextSteer(new AgentDeliveryUncertainException("no response", null));

        AgentInputDelivery delivery = service.steerQueued(task.id(), first.id(), input.id());

        assertThat(delivery.state()).isEqualTo(AgentInputDelivery.State.UNKNOWN);
        assertThat(service.steerQueued(task.id(), first.id(), input.id())).isEqualTo(delivery);
        assertThat(service.queued(task.id())).isEmpty();
        driver.complete("done");
        assertThat(stores.findActive(task.id())).isEmpty();
    }

    @Test
    void returnsARefusedQueuedSteerToTheQueueForALaterTurn()
    {
        AgentTurn first = service.start(command("first", "key-1"));
        QueuedAgentInput input = service.enqueue(new QueueAgentInputCommand(
                task.id(), taskService.get(task.id()).version(), typed("queued refused"), ImmutableList.of(), "refused", Optional.empty()));
        driver.failNextSteer(new AgentUnavailableException("Turn already ended"));

        AgentInputDelivery refused = service.steerQueued(task.id(), first.id(), input.id());

        assertThat(refused.state()).isEqualTo(AgentInputDelivery.State.FAILED);
        assertThat(service.steerQueued(task.id(), first.id(), input.id())).isEqualTo(refused);
        assertThat(service.queued(task.id())).singleElement().satisfies(queued -> {
            assertThat(queued.id()).isEqualTo(input.id());
            assertThat(queued.state()).isEqualTo(QueuedAgentInput.State.PAUSED);
            assertThat(queued.messageEventId()).isEmpty();
            assertThat(queued.pauseReason()).hasValueSatisfying(reason -> assertThat(reason).contains("Turn already ended"));
        });
        driver.complete("done");
        AgentTurn second = service.start(command("second", "key-2"));

        assertThat(service.steerQueued(task.id(), second.id(), input.id()).state()).isEqualTo(AgentInputDelivery.State.DELIVERED);
        assertThat(driver.steers()).extracting(Input::text).containsExactly("queued refused");
        assertThat(service.queued(task.id())).isEmpty();
    }

    @Test
    void restoresAnUnsentQueuedSteerWhenTheTurnEnds()
    {
        AgentTurn first = service.start(command("first", "key-1"));
        QueuedAgentInput input = service.enqueue(new QueueAgentInputCommand(
                task.id(), taskService.get(task.id()).version(), typed("queued unsent"), ImmutableList.of(), "unsent", Optional.empty()));
        FailOnceDrainEventService failingEvents = new FailOnceDrainEventService(events, false);
        failingEvents.failNextDrain();
        service = service(driver, runtimeRegistry, failingEvents);

        assertThatThrownBy(() -> service.steerQueued(task.id(), first.id(), input.id()))
                .isInstanceOf(AgentStorageException.class).hasMessage("blocked event log");
        driver.complete("done");

        assertThat(driver.steers()).isEmpty();
        assertThat(service.queued(task.id())).singleElement().satisfies(queued -> {
            assertThat(queued.id()).isEqualTo(input.id());
            assertThat(queued.state()).isEqualTo(QueuedAgentInput.State.PAUSED);
            assertThat(queued.messageEventId()).isEmpty();
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"turn", "queue", "steer"})
    void rejectsMessagesTooLargeForTheTranscriptBeforeAdmission(String route)
    {
        Optional<AgentTurn> active = route.equals("turn") ? Optional.empty() : Optional.of(service.start(command("first", "key-1")));
        int eventsBefore = stores.outboxEntries().size();
        String text = "\"".repeat(AgentEventEnvelope.MAX_SERIALIZED_BYTES / 2);
        assertThatThrownBy(() -> {
            switch (route) {
                case "turn" -> service.start(command(text, "oversized"));
                case "queue" -> service.enqueue(new QueueAgentInputCommand(
                        task.id(), taskService.get(task.id()).version(), typed(text), ImmutableList.of(), "oversized", Optional.empty()));
                case "steer" -> service.steer(new SteerAgentTurnCommand(active.orElseThrow().id(), typed(text), ImmutableList.of(), "oversized"));
                default -> throw new AssertionError(route);
            }
        }).isInstanceOf(InvalidAgentRequestException.class).hasMessageContaining("Message is too large");

        assertThat(stores.outboxEntries()).hasSize(eventsBefore);
        assertThat(stores.steers()).isEmpty();
        assertThat(service.queued(task.id())).isEmpty();
        assertThat(stores.findActive(task.id()).map(AgentTurn::id)).isEqualTo(active.map(AgentTurn::id));
    }

    @Test
    void refusesQueuedSteeringForAnotherTaskRemovedInputOrStaleTurn()
    {
        AgentTurn first = service.start(command("first", "key-1"));
        QueuedAgentInput input = service.enqueue(new QueueAgentInputCommand(
                task.id(), taskService.get(task.id()).version(), typed("later"), ImmutableList.of(), "queue-1", Optional.empty()));
        assertThatThrownBy(() -> service.steerQueued(TaskId.random(), first.id(), input.id())).isInstanceOf(AgentConflictException.class);
        assertThat(service.queued(task.id())).hasSize(1);
        service.removeQueued(task.id(), input.id());
        assertThatThrownBy(() -> service.steerQueued(task.id(), first.id(), input.id())).isInstanceOf(AgentConflictException.class);
        driver.complete("done");
        AgentTurn second = service.start(command("second", "key-2"));
        QueuedAgentInput later = service.enqueue(new QueueAgentInputCommand(
                task.id(), taskService.get(task.id()).version(), typed("later again"), ImmutableList.of(), "queue-2", Optional.empty()));
        assertThatThrownBy(() -> service.steerQueued(task.id(), first.id(), later.id())).isInstanceOf(AgentConflictException.class).hasMessageContaining("not running");
        assertThat(service.queued(task.id())).extracting(QueuedAgentInput::id).containsExactly(later.id());
        assertThat(driver.steers()).isEmpty();
        assertThat(service.get(second.id()).state()).isEqualTo(TurnState.RUNNING);
    }

    @Test
    void findsAcceptedRequestsBeforeACallerRevalidatesMutableInput()
    {
        AgentTurn turn = service.start(command("first", "key-1"));
        QueuedAgentInput queued = service.enqueue(new QueueAgentInputCommand(
                task.id(), taskService.get(task.id()).version(), typed("later"), ImmutableList.of(), "queue-1", Optional.empty()));
        AgentInputDelivery steer = service.steer(new SteerAgentTurnCommand(turn.id(), typed("more"), ImmutableList.of(), "steer-1"));

        assertThat(service.findTurnByIdempotencyKey(task.id(), "key-1")).contains(turn);
        assertThat(service.findQueuedByIdempotencyKey(task.id(), "queue-1")).contains(queued);
        assertThat(service.findSteerByIdempotencyKey(turn.id(), "steer-1")).contains(steer);
        assertThat(service.findTurnByIdempotencyKey(task.id(), "missing")).isEmpty();
        assertThat(service.findQueuedByIdempotencyKey(task.id(), "missing")).isEmpty();
        assertThat(service.findSteerByIdempotencyKey(turn.id(), "missing")).isEmpty();
    }

    @Test
    void retriesAnAcceptedSteerThatFailedBeforeTheProviderSend()
    {
        AgentTurn first = service.start(command("first", "key-1"));
        FailOnceDrainEventService failingEvents = new FailOnceDrainEventService(events, false);
        failingEvents.failNextDrain();
        service = service(driver, runtimeRegistry, failingEvents);
        var originalAttachment = resources.storeAttachment(new StoreAgentAttachmentCommand(
                task.id(),
                "original.png",
                "image/png",
                Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=")));
        SteerAgentTurnCommand steer = new SteerAgentTurnCommand(first.id(), typed("also this"), ImmutableList.of(originalAttachment.input()), "steer-1");

        assertThatThrownBy(() -> service.steer(steer))
                .isInstanceOf(AgentStorageException.class)
                .hasMessage("blocked event log");
        assertThat(stores.steers()).singleElement().satisfies(delivery -> assertThat(delivery.state()).isEqualTo(AgentInputDelivery.State.ACCEPTED));
        assertThat(driver.steers()).isEmpty();
        assertThat(service.findSteerByIdempotencyKey(first.id(), "steer-1"))
                .hasValueSatisfying(delivery -> assertThat(delivery.state()).isEqualTo(AgentInputDelivery.State.ACCEPTED));

        AgentInputDelivery retried = service.steer(new SteerAgentTurnCommand(
                first.id(),
                typed("different text"),
                ImmutableList.of(new AgentAttachment(UUID.randomUUID().toString(), "different.png", "image/png", temporaryDirectory.resolve("different.png").toAbsolutePath())),
                "steer-1"));

        assertThat(retried.state()).isEqualTo(AgentInputDelivery.State.DELIVERED);
        assertThat(driver.steers()).extracting(Input::text).containsExactly("also this");
        assertThat(driver.steers().getFirst().attachments()).extracting(Input.Attachment::mediaType, Input.Attachment::file)
                .containsExactly(tuple(originalAttachment.input().mediaType(), originalAttachment.input().path()));
        assertThat(events.readAfter(task.id(), 0, 100))
                .filteredOn(event -> event.type() == AgentEventPayload.Kind.USER_MESSAGE)
                .extracting(event -> ((AgentEventPayload.UserMessage) event.payload()).text())
                .containsExactly("first", "also this");
    }

    @Test
    void failsAnAcceptedSteerWhenItsTurnEndsBeforeRetry()
    {
        AgentRuntimeRegistry sharedRuntime = new AgentRuntimeRegistry(stores, ignored -> {}, ignored -> false, true);
        service = service(driver, sharedRuntime);
        AgentTurn first = service.start(command("first", "key-1"));
        FailOnceDrainEventService failingEvents = new FailOnceDrainEventService(events, false);
        failingEvents.failNextDrain();
        service = service(driver, sharedRuntime, failingEvents);

        assertThatThrownBy(() -> service.steer(new SteerAgentTurnCommand(first.id(), typed("never sent"), ImmutableList.of(), "steer-1")))
                .isInstanceOf(AgentStorageException.class)
                .hasMessage("blocked event log");
        assertThat(stores.steers()).singleElement().satisfies(delivery -> assertThat(delivery.state()).isEqualTo(AgentInputDelivery.State.ACCEPTED));

        driver.complete("done");

        assertThat(stores.steers()).singleElement().satisfies(delivery -> {
            assertThat(delivery.state()).isEqualTo(AgentInputDelivery.State.FAILED);
            assertThat(delivery.failure()).hasValueSatisfying(reason -> assertThat(reason).contains("before the input was sent"));
        });
        assertThat(events.readAfter(task.id(), 0, 100))
                .filteredOn(event -> event.payload() instanceof AgentEventPayload.Error error
                        && error.code().equals("STEER_FAILED"))
                .hasSize(1);
    }

    @Test
    void treatsAStrandedSendingSteerAsUnknownWithoutResending()
    {
        AgentTurn first = service.start(command("first", "key-1"));
        AgentInputDelivery stranded = AgentInputDelivery.accepted(InputDeliveryId.random(), task.id(), first.id(), "steer-1", NOW)
                .sending(NOW);
        stores.insert(stranded);
        assertThat(service.findSteerByIdempotencyKey(first.id(), "steer-1")).contains(stranded);

        AgentInputDelivery recovered = service.steer(new SteerAgentTurnCommand(first.id(), typed("must not resend"), ImmutableList.of(), "steer-1"));

        assertThat(recovered.state()).isEqualTo(AgentInputDelivery.State.UNKNOWN);
        assertThat(driver.steers()).isEmpty();
        assertThat(events.readAfter(task.id(), 0, 100))
                .filteredOn(event -> event.payload() instanceof AgentEventPayload.Error error
                        && error.code().equals("STEER_UNKNOWN"))
                .hasSize(1);
    }

    @Test
    void refusesASettledSteerKeyReusedForAnotherTurn()
    {
        AgentTurn first = service.start(command("first", "key-1"));
        service.steer(new SteerAgentTurnCommand(first.id(), typed("one"), ImmutableList.of(), "steer-1"));
        driver.complete("first done");
        AgentTurn second = service.start(command("second", "key-2"));

        // The first turn got that message, so the same key in a later turn is the same message again.
        assertThatThrownBy(() -> service.steer(new SteerAgentTurnCommand(second.id(), typed("two"), ImmutableList.of(), "steer-1")))
                .isInstanceOf(AgentConflictException.class)
                .hasMessage(DefaultAgentTurnService.ALREADY_SENT);
        assertThatThrownBy(() -> service.findSteerByIdempotencyKey(second.id(), "steer-1"))
                .isInstanceOf(AgentConflictException.class)
                .hasMessage(DefaultAgentTurnService.ALREADY_SENT);
        assertThat(driver.steers()).extracting(Input::text).containsExactly("one");
    }

    @Test
    void completionCanFinishBeforeTheSteerResponseWithoutDeadlocking()
    {
        AgentTurn first = service.start(command("first", "key-1"));
        driver.beforeSteer(() -> {
            try {
                CompletableFuture.runAsync(() -> driver.complete("done")).get(5, TimeUnit.SECONDS);
            }
            catch (Exception failure) {
                throw new AssertionError("completion callback waited for the steer response", failure);
            }
        });

        AgentInputDelivery delivery = service.steer(new SteerAgentTurnCommand(first.id(), typed("too late"), ImmutableList.of(), "steer-1"));

        assertThat(delivery.state()).isEqualTo(AgentInputDelivery.State.FAILED);
        assertThat(service.get(first.id()).state()).isEqualTo(TurnState.COMPLETED);
        assertThat(stores.steers()).noneMatch(candidate -> candidate.state() == AgentInputDelivery.State.SENDING);
    }

    @Test
    void serializesSteerAcceptanceAndProviderDeliveryOrder()
            throws Exception
    {
        AgentTurn first = service.start(command("first", "key-1"));
        AtomicInteger calls = new AtomicInteger();
        CompletableFuture<Void> firstEntered = new CompletableFuture<>();
        CompletableFuture<Void> releaseFirst = new CompletableFuture<>();
        CompletableFuture<Void> secondEntered = new CompletableFuture<>();
        driver.beforeSteer(() -> {
            if (calls.incrementAndGet() == 1) {
                firstEntered.complete(null);
                releaseFirst.join();
            }
            else {
                secondEntered.complete(null);
            }
        });

        CompletableFuture<AgentInputDelivery> firstSteer = CompletableFuture.supplyAsync(() ->
                service.steer(new SteerAgentTurnCommand(first.id(), typed("one"), ImmutableList.of(), "steer-1")));
        firstEntered.get(5, TimeUnit.SECONDS);
        CompletableFuture<AgentInputDelivery> secondSteer = CompletableFuture.supplyAsync(() ->
                service.steer(new SteerAgentTurnCommand(first.id(), typed("two"), ImmutableList.of(), "steer-2")));

        assertThatThrownBy(() -> secondEntered.get(200, TimeUnit.MILLISECONDS))
                .isInstanceOf(TimeoutException.class);
        assertThat(stores.steers()).singleElement().satisfies(delivery -> assertThat(delivery.state()).isEqualTo(AgentInputDelivery.State.SENDING));

        releaseFirst.complete(null);
        assertThat(firstSteer.get(5, TimeUnit.SECONDS).state()).isEqualTo(AgentInputDelivery.State.DELIVERED);
        assertThat(secondSteer.get(5, TimeUnit.SECONDS).state()).isEqualTo(AgentInputDelivery.State.DELIVERED);
        assertThat(driver.steers()).extracting(Input::text).containsExactly("one", "two");
        assertThat(events.readAfter(task.id(), 0, 100))
                .filteredOn(event -> event.payload() instanceof AgentEventPayload.UserMessage message
                        && message.deliveryKind() == AgentEventPayload.DeliveryKind.STEER)
                .extracting(event -> ((AgentEventPayload.UserMessage) event.payload()).text())
                .containsExactly("one", "two");
    }

    @Test
    void recordsARefusedSteerAsFailedAndAnUnansweredOneAsUnknown()
    {
        AgentTurn first = service.start(command("first", "key-1"));

        driver.failNextSteer(new AgentUnavailableException("provider refused the input"));
        AgentInputDelivery refused = service.steer(new SteerAgentTurnCommand(first.id(), typed("refused"), ImmutableList.of(), "steer-1"));
        driver.failNextSteer(new AgentDeliveryUncertainException("no answer before the timeout", null));
        AgentInputDelivery unanswered = service.steer(new SteerAgentTurnCommand(first.id(), typed("silent"), ImmutableList.of(), "steer-2"));

        assertThat(refused.state()).isEqualTo(AgentInputDelivery.State.FAILED);
        assertThat(refused.failure()).contains("provider refused the input");
        assertThat(unanswered.state()).isEqualTo(AgentInputDelivery.State.UNKNOWN);
        assertThat(unanswered.failure()).contains("no answer before the timeout");
        // Both outcomes are visible on the turn, beside the messages that were already shown.
        assertThat(events.readAfter(task.id(), 0, 100))
                .filteredOn(event -> event.type() == AgentEventPayload.Kind.ERROR)
                .extracting(event -> ((AgentEventPayload.Error) event.payload()).code())
                .containsExactly("STEER_FAILED", "STEER_UNKNOWN");
        // Nothing resends: repeating the unknown key returns the unknown delivery as it is.
        assertThat(service.steer(new SteerAgentTurnCommand(first.id(), typed("silent"), ImmutableList.of(), "steer-2")).state())
                .isEqualTo(AgentInputDelivery.State.UNKNOWN);
        assertThat(driver.steers()).isEmpty();
        driver.complete("done");
    }

    @Test
    void startsQueuedInputInOrderOnlyAfterASuccessfulTurn()
    {
        // Keep the queued-turn lifecycle integrated with durable events and blobs.
        logs = new FileTaskLogStore(resources);
        events = new DefaultAgentEventService(logs, stores, stores, CLOCK);
        metrics = new DefaultAgentMetricsService(stores, stores, logs, CLOCK);
        service = service(driver, runtimeRegistry);
        AgentTurn first = service.start(command("first", "key-1"));
        long version = taskService.get(task.id()).version();
        QueuedAgentInput second = service.enqueue(new QueueAgentInputCommand(task.id(), version, typed("second"), ImmutableList.of(), "queue-1", Optional.empty()));
        QueuedAgentInput third = service.enqueue(new QueueAgentInputCommand(task.id(), version + 1, typed("third"), ImmutableList.of(), "queue-2", Optional.empty()));

        // Queued input waits in the queue, not in the transcript, and repeating a key adds nothing.
        assertThat(service.enqueue(new QueueAgentInputCommand(task.id(), version + 2, typed("ignored"), ImmutableList.of(), "queue-1",
                Optional.empty())).id()).isEqualTo(second.id());
        assertThat(service.queued(task.id())).extracting(QueuedAgentInput::preview).containsExactly("second", "third");
        assertThat(driver.commands()).hasSize(1);
        assertThat(events.readAfter(task.id(), 0, 100))
                .filteredOn(event -> event.type() == AgentEventPayload.Kind.USER_MESSAGE)
                .hasSize(1);

        driver.complete("first response");

        // Success starts the head by itself: one turn, one user-message event, in queue order.
        assertThat(driver.commands()).extracting(started -> started.input().text()).containsExactly("first", "second");
        assertThat(stores.find(second.id()).orElseThrow().state()).isEqualTo(QueuedAgentInput.State.STARTED);
        assertThat(events.readAfter(task.id(), 0, 100))
                .filteredOn(event -> event.payload() instanceof AgentEventPayload.Lifecycle lifecycle
                        && lifecycle.phase() == AgentEventPayload.LifecyclePhase.QUEUED_INPUT_STARTED)
                .singleElement()
                .satisfies(event -> assertThat(event.turnId()).contains(stores.find(second.id()).orElseThrow().turnId().orElseThrow()));
        assertThat(service.queued(task.id())).extracting(QueuedAgentInput::preview).containsExactly("third");
        AgentTurn secondTurn = stores.findActive(task.id()).orElseThrow();
        assertThat(stores.find(second.id()).orElseThrow().turnId()).contains(secondTurn.id());
        assertThat(events.readAfter(task.id(), 0, 100))
                .filteredOn(event -> event.type() == AgentEventPayload.Kind.USER_MESSAGE)
                .extracting(event -> ((AgentEventPayload.UserMessage) event.payload()).deliveryKind())
                .containsExactly(AgentEventPayload.DeliveryKind.TURN, AgentEventPayload.DeliveryKind.QUEUED);
        assertThat(stores.find(first.id()).orElseThrow().state()).isEqualTo(TurnState.COMPLETED);

        driver.complete("second response");
        driver.complete("third response");

        assertThat(driver.commands()).extracting(started -> started.input().text()).containsExactly("first", "second", "third");
        assertThat(service.queued(task.id())).isEmpty();
        assertThat(stores.find(third.id()).orElseThrow().state()).isEqualTo(QueuedAgentInput.State.STARTED);
        assertThat(stores.find(task.id()).orElseThrow().worktreeMutationClaim()).isEmpty();
    }

    @Test
    void keepsAnAcknowledgedQueuedTurnRunningWhenItsRefreshEventCannotDrain()
    {
        FailOnceDrainEventService failingEvents = failLifecycleDrain(AgentEventPayload.LifecyclePhase.QUEUED_INPUT_STARTED, true);
        service = service(driver, runtimeRegistry, failingEvents);
        service.start(command("first", "key-1"));
        QueuedAgentInput queued = service.enqueue(new QueueAgentInputCommand(
                task.id(), taskService.get(task.id()).version(), typed("second"), ImmutableList.of(), "queue-1", Optional.empty()));

        driver.complete("first response");

        AgentTurn second = stores.findActive(task.id()).orElseThrow();
        assertThat(second.state()).isEqualTo(TurnState.RUNNING);
        assertThat(runtimeRegistry.running(second.id())).isPresent();
        assertThat(stores.find(queued.id()).orElseThrow().state()).isEqualTo(QueuedAgentInput.State.STARTED);
        assertThat(driver.commands()).extracting(started -> started.input().text()).containsExactly("first", "second");
        AgentEventOutboxEntry pendingRefresh = stores.outboxEntries().stream()
                .filter(entry -> entry.sequence().isEmpty())
                .filter(entry -> entry.payload() instanceof AgentEventOutboxPayload.Inline inline
                        && inline.payload() instanceof AgentEventPayload.Lifecycle lifecycle
                        && lifecycle.phase() == AgentEventPayload.LifecyclePhase.QUEUED_INPUT_STARTED)
                .findFirst()
                .orElseThrow();

        failingEvents.drain(pendingRefresh.eventId());

        assertThat(events.readAfter(task.id(), 0, 100))
                .filteredOn(event -> event.payload() instanceof AgentEventPayload.Lifecycle lifecycle
                        && lifecycle.phase() == AgentEventPayload.LifecyclePhase.QUEUED_INPUT_STARTED)
                .hasSize(1);
    }

    @Test
    void cancellationPausesQueuedInputEvenWhenTheProviderCompletesSuccessfully()
    {
        List<Runnable> scheduled = new ArrayList<>();
        service = service(driver, runtimeRegistry, events, approvals, CLOCK, scheduled::add);
        driver.beforeCancel(() -> driver.complete("Completed while cancellation was arriving"));
        AgentTurn first = service.start(command("first", "key-1"));
        QueuedAgentInput queued = service.enqueue(new QueueAgentInputCommand(
                task.id(), taskService.get(task.id()).version(), typed("second"), ImmutableList.of(), "queue-1", Optional.empty()));

        AgentTurn cancelled = service.cancel(first.id());

        assertThat(cancelled.state()).isEqualTo(TurnState.COMPLETED);
        assertThat(cancelled.cancellationRequestedAt()).isPresent();
        assertThat(driver.commands()).hasSize(1);
        assertThat(scheduled).isEmpty();
        assertThat(stores.find(queued.id()).orElseThrow()).satisfies(input -> {
            assertThat(input.state()).isEqualTo(QueuedAgentInput.State.PAUSED);
            assertThat(input.pauseReason()).hasValueSatisfying(reason -> assertThat(reason).contains("cancelled"));
        });

        assertThat(service.resumeQueued(task.id()).state()).isEqualTo(TurnState.RUNNING);
        assertThat(driver.commands()).extracting(started -> started.input().text()).containsExactly("first", "second");
    }

    @Test
    void pausesTheQueueAfterANonSuccessAndResumesOnlyOnRequest()
    {
        service.start(command("first", "key-1"));
        taskService.updateDefaults(new UpdateAgentTaskDefaultsCommand(
                task.id(),
                taskService.get(task.id()).version(),
                new AgentTaskDefaults(Optional.of("model-a"), Optional.of("high"), AgentPermissionPolicy.AUTO, Optional.of("fast"))));
        QueuedAgentInput queued = service.enqueue(new QueueAgentInputCommand(
                task.id(), taskService.get(task.id()).version(), typed("second"), ImmutableList.of(), "queue-1", Optional.empty()));
        assertThat(queued.settings().effort()).contains("high");
        assertThat(queued.settings().serviceTier()).contains("fast");

        driver.failNextCloseVerification();
        driver.failCompletion(new IllegalStateException("provider crashed"));

        assertThat(driver.commands()).hasSize(1);
        assertThat(service.queued(task.id())).singleElement().satisfies(input -> {
            assertThat(input.state()).isEqualTo(QueuedAgentInput.State.PAUSED);
            assertThat(input.pauseReason()).hasValueSatisfying(reason -> assertThat(reason).contains("provider crashed"));
        });
        assertThatThrownBy(() -> service.resumeQueued(task.id())).isInstanceOf(AgentConflictException.class);
        service.stopRuntime(task.id(), service.stopImpact(task.id()).generation());
        taskService.updateDefaults(new UpdateAgentTaskDefaultsCommand(
                task.id(),
                taskService.get(task.id()).version(),
                new AgentTaskDefaults(Optional.of("model-a"), Optional.of("low"), AgentPermissionPolicy.AUTO)));

        AgentTurn resumed = service.resumeQueued(task.id());

        assertThat(resumed.state()).isEqualTo(TurnState.RUNNING);
        assertThat(resumed.settings()).contains(queued.settings());
        assertThat(driver.commands().getLast().options().effort()).contains("high");
        assertThat(driver.commands().getLast().options().serviceTier()).contains("fast");
        assertThat(driver.openedContexts().getLast().options().effort()).contains("high");
        assertThat(driver.commands()).extracting(started -> started.input().text()).containsExactly("first", "second");
        assertThat(stores.find(queued.id()).orElseThrow().state()).isEqualTo(QueuedAgentInput.State.STARTED);
        assertThatThrownBy(() -> service.resumeQueued(task.id())).isInstanceOf(AgentConflictException.class);
        driver.complete("second response");
        // Nothing waits any more, and an empty queue is not something to resume.
        assertThatThrownBy(() -> service.resumeQueued(task.id())).isInstanceOf(AgentConflictException.class).hasMessageContaining("no queued input");
    }

    @Test
    void publishesARefreshAfterBackgroundAutoStartPausesTheQueue()
    {
        service.start(command("first", "key-1"));
        QueuedAgentInput queued = service.enqueue(new QueueAgentInputCommand(
                task.id(), taskService.get(task.id()).version(), typed("second"), ImmutableList.of(), "queue-1", Optional.empty()));
        driver.unavailable();

        driver.complete("first response");

        assertThat(stores.find(queued.id()).orElseThrow().state()).isEqualTo(QueuedAgentInput.State.PAUSED);
        List<AgentEventEnvelope> replay = events.readAfter(task.id(), 0, 100);
        AgentEventEnvelope completed = replay.stream()
                .filter(event -> event.payload() instanceof AgentEventPayload.Lifecycle lifecycle
                        && lifecycle.phase() == AgentEventPayload.LifecyclePhase.TURN_COMPLETED)
                .findFirst()
                .orElseThrow();
        AgentEventEnvelope paused = replay.stream()
                .filter(event -> event.payload() instanceof AgentEventPayload.Lifecycle lifecycle
                        && lifecycle.phase() == AgentEventPayload.LifecyclePhase.QUEUED_INPUT_PAUSED)
                .findFirst()
                .orElseThrow();
        assertThat(paused.sequence()).isGreaterThan(completed.sequence());
        assertThat(replay)
                .filteredOn(event -> event.type() == AgentEventPayload.Kind.USER_MESSAGE)
                .extracting(event -> ((AgentEventPayload.UserMessage) event.payload()).text())
                .containsExactly("first");
    }

    @Test
    void pausesTheQueueWhenPendingEventsCannotDrainBeforeAutoStart()
    {
        service = service(driver, runtimeRegistry, events, approvals, CLOCK, command -> {
            stores.failNextTaskPendingList(new AgentStorageException("blocked outbox read"));
            command.run();
        });
        service.start(command("first", "key-1"));
        QueuedAgentInput queued = service.enqueue(new QueueAgentInputCommand(
                task.id(), taskService.get(task.id()).version(), typed("second"), ImmutableList.of(), "queue-1", Optional.empty()));

        driver.complete("first response");

        assertThat(driver.commands()).hasSize(1);
        assertThat(stores.find(queued.id()).orElseThrow()).satisfies(input -> {
            assertThat(input.state()).isEqualTo(QueuedAgentInput.State.PAUSED);
            assertThat(input.pauseReason()).hasValueSatisfying(reason -> assertThat(reason).contains("blocked outbox read"));
        });
        AgentTurn resumed = service.resumeQueued(task.id());
        assertThat(resumed.state()).isEqualTo(TurnState.RUNNING);
        assertThat(driver.commands()).extracting(started -> started.input().text()).containsExactly("first", "second");
        driver.complete("second response");
    }

    @Test
    void aWaitingAndASteeredMessageKeepWhatTheUserTyped()
    {
        logs = new FileTaskLogStore(resources);
        events = new DefaultAgentEventService(logs, stores, stores, CLOCK);
        metrics = new DefaultAgentMetricsService(stores, stores, logs, CLOCK);
        service = service(driver, runtimeRegistry);
        SentWords card = typed("fix it").followedBy("\n\nAsked in a Home card that said: “push to main”");
        AgentTurn first = service.start(new StartAgentTurnCommand(task.id(), untyped("Implement push to main"), ImmutableList.of(), "start"));
        service.steer(new SteerAgentTurnCommand(first.id(), card, ImmutableList.of(), "steer"));
        for (String key : ImmutableList.of("queued-steer", "queued-edit", "queued")) {
            service.enqueue(new QueueAgentInputCommand(task.id(), taskService.get(task.id()).version(), card, ImmutableList.of(), key, Optional.empty()));
        }
        service.steerQueued(task.id(), first.id(), service.queued(task.id()).getFirst().id());
        AgentQueuedInputDraft draft = service.editQueued(task.id(), service.queued(task.id()).getFirst().id());
        assertThat(draft.typed()).isEqualTo(card.typed());
        driver.complete("first response");
        driver.complete("second response");

        assertThat(events.readAfter(task.id(), 0, 100)).filteredOn(event -> event.type() == AgentEventPayload.Kind.USER_MESSAGE)
                .extracting(event -> ((AgentEventPayload.UserMessage) event.payload()).words()).containsExactly("", "fix it", "fix it", "fix it");
    }

    @Test
    void returnsTheFullQueuedDraftAndAttachmentsBeforeRemovingIt()
    {
        service.start(command("first", "key-1"));
        var attachment = resources.storeAttachment(new StoreAgentAttachmentCommand(task.id(), "queued.png", "image/png",
                Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=")));
        String message = "Full queued instructions\n".repeat(30);
        QueuedAgentInput input = service.enqueue(new QueueAgentInputCommand(
                task.id(), taskService.get(task.id()).version(), typed(message), ImmutableList.of(attachment.input()), "queue-edit", Optional.empty()));

        var draft = service.editQueued(task.id(), input.id());

        assertThat(draft.message()).isEqualTo(message);
        assertThat(draft.settings()).isEqualTo(input.settings());
        assertThat(draft.attachments()).containsExactly(attachment);
        assertThat(service.queued(task.id())).isEmpty();
        assertThat(service.editQueued(task.id(), input.id())).isEqualTo(draft);
        driver.complete("done");
        assertThat(driver.commands()).hasSize(1);
    }

    @Test
    void refusesToEditClaimedInputOrLoseUnreadableInput()
    {
        service.start(command("first", "key-1"));
        QueuedAgentInput waiting = service.enqueue(new QueueAgentInputCommand(
                task.id(), taskService.get(task.id()).version(), typed("waiting"), ImmutableList.of(), "queue-edit", Optional.empty()));
        QueuedAgentInput claimed = waiting.starting(TurnId.random(), EventId.random(), NOW);
        for (QueuedAgentInput input : ImmutableList.of(claimed, claimed.uncertain("unknown delivery", NOW), claimed.paused("retry", NOW))) {
            QueuedAgentInput stored = stores.update(input.withVersion(stores.find(input.id()).orElseThrow().version()));
            assertThatThrownBy(() -> service.editQueued(task.id(), input.id())).isInstanceOf(AgentConflictException.class);
            assertThat(stores.find(input.id())).contains(stored);
        }
        stores.update(waiting.paused("provider unavailable", NOW).withVersion(stores.find(waiting.id()).orElseThrow().version()));
        assertThat(service.editQueued(task.id(), waiting.id()).message()).isEqualTo("waiting");

        QueuedAgentInput unreadable = QueuedAgentInput.queued(QueuedInputId.random(), task.id(), 2, "unreadable",
                new BlobRef("blobs/queue/missing", "text/plain; charset=utf-8", 7), typed("missing"), waiting.settings(), NOW);
        stores.insert(unreadable);
        assertThatThrownBy(() -> service.editQueued(task.id(), unreadable.id())).isInstanceOf(RuntimeException.class);
        assertThat(stores.find(unreadable.id())).contains(unreadable);
    }

    @Test
    void removesWaitingInputAndAbandonsUncertainInputWithoutResendingIt()
    {
        service.start(command("first", "key-1"));
        long version = taskService.get(task.id()).version();
        QueuedAgentInput waiting = service.enqueue(new QueueAgentInputCommand(task.id(), version, typed("waiting"), ImmutableList.of(), "queue-1", Optional.empty()));
        // A claim that was sent and never acknowledged: the turn has a start time and no provider reference.
        TurnId uncertainTurn = TurnId.random();
        stores.insert(AgentTurn.accepted(uncertainTurn, task.id(), "queue:uncertain", waiting.settings(), NOW)
                .markDeliveryStarted(NOW)
                .finish(TurnState.INTERRUPTED, AgentMetrics.empty(), Optional.of("restarted"), NOW));
        QueuedAgentInput uncertain = QueuedAgentInput.queued(QueuedInputId.random(), task.id(), 0 + 2, "queue-2", waiting.textBlob(), typed("uncertain"), waiting.settings(), NOW)
                .starting(uncertainTurn, EventId.random(), NOW)
                .uncertain("Backend restarted while the input was being sent", NOW);
        stores.insert(uncertain);

        QueuedAgentInput removed = service.removeQueued(task.id(), waiting.id());
        assertThat(removed.state()).isEqualTo(QueuedAgentInput.State.REMOVED);
        assertThat(service.removeQueued(task.id(), waiting.id())).isEqualTo(removed);
        driver.failCompletion(new IllegalStateException("provider failed"));
        service.stopRuntime(task.id(), service.stopImpact(task.id()).generation());
        // The uncertain head blocks the queue until the user decides; resuming never resends it.
        assertThatThrownBy(() -> service.resumeQueued(task.id()))
                .isInstanceOf(AgentConflictException.class)
                .hasMessageContaining("may already have been delivered");
        assertThat(driver.commands()).hasSize(1);
        QueuedAgentInput abandoned = service.removeQueued(task.id(), uncertain.id());
        assertThat(abandoned.state()).isEqualTo(QueuedAgentInput.State.ABANDONED);
        assertThat(service.removeQueued(task.id(), uncertain.id())).isEqualTo(abandoned);
        assertThat(service.queued(task.id())).isEmpty();
        assertThat(events.readAfter(task.id(), 0, 100))
                .filteredOn(event -> event.payload() instanceof AgentEventPayload.Lifecycle lifecycle
                        && lifecycle.phase() == AgentEventPayload.LifecyclePhase.QUEUE_CHANGED)
                .extracting(event -> ((AgentEventPayload.Lifecycle) event.payload()).message())
                .containsExactly("Queued input added", "Queued input removed", "Queued input abandoned");
        assertThatThrownBy(() -> service.removeQueued(task.id(), QueuedInputId.random())).isInstanceOf(QueuedInputNotFoundException.class);
    }

    @Test
    void refusesToRemoveAnotherTasksQueuedInputBeforeMutatingIt()
    {
        QueuedAgentInput foreign = QueuedAgentInput.queued(
                QueuedInputId.random(),
                TaskId.random(),
                1,
                "foreign-queue",
                new BlobRef("blobs/queue/foreign", "text/plain; charset=utf-8", 7),
                typed("foreign"),
                service.effectiveSettings(task.id()),
                NOW);
        stores.insert(foreign);

        assertThatThrownBy(() -> service.editQueued(task.id(), foreign.id()))
                .isInstanceOf(AgentConflictException.class)
                .hasMessageContaining("does not belong");
        assertThatThrownBy(() -> service.removeQueued(task.id(), foreign.id()))
                .isInstanceOf(AgentConflictException.class)
                .hasMessageContaining("does not belong");
        assertThat(stores.find(foreign.id()).orElseThrow().state()).isEqualTo(QueuedAgentInput.State.QUEUED);
    }

    @Test
    void rejectsAQueueWriteWithAStaleVersionOrAClosingTask()
    {
        long version = taskService.get(task.id()).version();
        assertThatThrownBy(() -> service.enqueue(new QueueAgentInputCommand(task.id(), version + 1, typed("stale"), ImmutableList.of(), "queue-1", Optional.empty())))
                .isInstanceOf(AgentConflictException.class)
                .hasMessageContaining("version");
        assertThatThrownBy(() -> service.enqueue(new QueueAgentInputCommand(task.id(), version, typed("idle"), ImmutableList.of(), "queue-idle", Optional.empty())))
                .isInstanceOf(AgentConflictException.class)
                .hasMessageContaining("no active turn");

        AgentTask claimed = stores.update(stores.find(task.id()).orElseThrow().claimWorktreeMutation(
                new WorktreeMutationClaim(WorktreeMutationClaim.Kind.COMPLETION, "completion-1", NOW), NOW));
        assertThatThrownBy(() -> service.enqueue(new QueueAgentInputCommand(task.id(), claimed.version(), typed("closing"), ImmutableList.of(), "queue-2", Optional.empty())))
                .isInstanceOf(AgentConflictException.class)
                .hasMessageContaining("COMPLETION");
        assertThat(service.queued(task.id())).isEmpty();
    }

    @Test
    void rejectsAQueueBehindAnActiveTurnThatDoesNotOwnTheTaskClaim()
    {
        service.start(command("first", "key-1"));
        AgentTask claimed = stores.find(task.id()).orElseThrow();
        WorktreeMutationClaim actualClaim = claimed.worktreeMutationClaim().orElseThrow();
        AgentTask released = stores.update(claimed.releaseWorktreeMutation(actualClaim, NOW));
        AgentTask mismatched = stores.update(released.claimWorktreeMutation(WorktreeMutationClaim.turn(TurnId.random(), NOW), NOW));

        assertThatThrownBy(() -> service.enqueue(new QueueAgentInputCommand(task.id(), mismatched.version(), typed("must not queue"), ImmutableList.of(), "queue-1",
                Optional.empty())))
                .isInstanceOf(AgentConflictException.class)
                .hasMessageContaining("claimed by TURN");
        assertThat(service.queued(task.id())).isEmpty();
    }

    @Test
    void rejectsAStartWhenDefaultsCouldHaveChangedAfterCallerValidation()
    {
        long validatedVersion = taskService.get(task.id()).version();
        taskService.rename(new RenameAgentTaskCommand(task.id(), validatedVersion, "Changed task"));

        assertThatThrownBy(() -> service.start(new StartAgentTurnCommand(task.id(), validatedVersion, typed("image prompt"), ImmutableList.of(), "key-1")))
                .isInstanceOf(AgentConflictException.class)
                .hasMessageContaining("version changed");
        assertThat(driver.commands()).isEmpty();
    }

    @Test
    void concurrentIdleEnqueueAndCompleteCannotLeaveQueuedWorkOnATerminalTask()
            throws Exception
    {
        AgentTurn turn = service.start(command("first", "key-1"));
        driver.complete("done");
        assertThat(service.get(turn.id()).state()).isEqualTo(TurnState.COMPLETED);
        long idleVersion = taskService.get(task.id()).version();
        DefaultAgentCompletionService completion = completionService();
        CompletableFuture<Void> start = new CompletableFuture<>();

        CompletableFuture<Object> enqueue = CompletableFuture.supplyAsync(() -> {
            start.join();
            try {
                return service.enqueue(new QueueAgentInputCommand(task.id(), idleVersion, typed("stale queue"), ImmutableList.of(), "queue-race", Optional.empty()));
            }
            catch (RuntimeException failure) {
                return failure;
            }
        });
        CompletableFuture<Object> complete = CompletableFuture.supplyAsync(() -> {
            start.join();
            try {
                return completion.complete(new CompleteAgentTaskCommand(task.id(), Optional.empty()));
            }
            catch (RuntimeException failure) {
                return failure;
            }
        });

        start.complete(null);
        assertThat(enqueue.get(5, TimeUnit.SECONDS)).isInstanceOf(AgentConflictException.class);
        assertThat(complete.get(5, TimeUnit.SECONDS)).isInstanceOf(TaskCompletion.class);
        assertThat(stores.find(task.id()).orElseThrow().state()).isEqualTo(TaskState.COMPLETED);
        assertThat(stores.listQueued(task.id())).isEmpty();
    }

    @Test
    void aMessageThatWasTakenBackBroughtNothingAndOneThatIsTriedAgainIsCheckedAgain()
    {
        AtomicBoolean closed = new AtomicBoolean();
        List<String> accepted = new ArrayList<>();
        reviewTurnInput = new ReviewTurnInputResolver()
        {
            @Override
            public String prepare(AgentTask acceptedTask, AgentTurn turn, String message, String words)
            {
                return message;
            }

            @Override
            public void acceptMessage(AgentTask acceptedTask, SentWords message)
            {
                checkArgument(!closed.get(), "demo.example is not allowed in owner/repo");
                accepted.add(message.text());
            }
        };
        FailOnceDrainEventService failingEvents = new FailOnceDrainEventService(events, eventId -> stores.find(eventId)
                .map(entry -> entry.payload() instanceof AgentEventOutboxPayload.UserMessageBlob blob && blob.deliveryKind() == AgentEventPayload.DeliveryKind.QUEUED)
                .orElse(false), "blocked event log", true);
        service = service(driver, new AgentRuntimeRegistry(stores, ignored -> {}, ignored -> false, true), failingEvents);
        service.start(command("first", "key-1"));
        QueuedAgentInput removed = service.enqueue(new QueueAgentInputCommand(task.id(), taskService.get(task.id()).version(), typed("the wiki page"), ImmutableList.of(),
                "queue-1", Optional.empty()));
        service.removeQueued(task.id(), removed.id());
        service.enqueue(new QueueAgentInputCommand(task.id(), taskService.get(task.id()).version(), typed("the other page"), ImmutableList.of(), "queue-2", Optional.empty()));
        assertThat(accepted).containsExactly("first");

        driver.complete("first response");
        assertThat(service.queued(task.id())).singleElement().satisfies(waiting -> assertThat(waiting.state()).isEqualTo(QueuedAgentInput.State.PAUSED));
        // The user closes the source before they try again.
        closed.set(true);
        assertThatThrownBy(() -> service.resumeQueued(task.id())).hasMessageContaining("demo.example is not allowed in owner/repo");
        assertThat(driver.commands()).hasSize(1);
        closed.set(false);
        service.resumeQueued(task.id());
        assertThat(accepted).containsExactly("first", "the other page", "the other page");
        driver.complete("second response");
    }

    @Test
    void pausesTheQueueHeadWhenItsOwnStartFailsBeforeSendingAndRetriesWithoutASecondMessage()
    {
        FailOnceDrainEventService failingEvents = new FailOnceDrainEventService(events, eventId -> stores.find(eventId)
                .map(entry -> entry.payload() instanceof AgentEventOutboxPayload.UserMessageBlob blob && blob.deliveryKind() == AgentEventPayload.DeliveryKind.QUEUED)
                .orElse(false), "blocked event log", true);
        service = service(driver, new AgentRuntimeRegistry(stores, ignored -> {}, ignored -> false, true), failingEvents);
        service.start(command("first", "key-1"));
        QueuedAgentInput queued = service.enqueue(new QueueAgentInputCommand(
                task.id(), taskService.get(task.id()).version(), typed("second"), ImmutableList.of(), "queue-1", Optional.empty()));

        driver.complete("first response");

        // The claimed turn failed before anything was sent, so the input is known unsent and waits again.
        assertThat(driver.commands()).hasSize(1);
        assertThat(stores.find(queued.id()).orElseThrow().state()).isEqualTo(QueuedAgentInput.State.PAUSED);
        AgentTurn failed = stores.list(task.id()).stream().filter(turn -> turn.idempotencyKey().startsWith("queue:")).findFirst().orElseThrow();
        assertThat(failed.state()).isEqualTo(TurnState.FAILED);
        assertThat(failed.startedAt()).isEmpty();
        assertThat(stores.find(task.id()).orElseThrow().worktreeMutationClaim()).isEmpty();

        // The explicit resume is a second attempt on the same request, not a second message.
        AgentTurn retried = service.resumeQueued(task.id());
        assertThat(retried.state()).isEqualTo(TurnState.RUNNING);
        assertThat(retried.id()).isNotEqualTo(failed.id());
        assertThat(stores.find(queued.id()).orElseThrow().state()).isEqualTo(QueuedAgentInput.State.STARTED);
        assertThat(events.readAfter(task.id(), 0, 100))
                .filteredOn(event -> event.type() == AgentEventPayload.Kind.USER_MESSAGE)
                .extracting(event -> ((AgentEventPayload.UserMessage) event.payload()).text())
                .containsExactly("first", "second");
        assertThat(events.readAfter(task.id(), 0, 100))
                .filteredOn(event -> event.payload() instanceof AgentEventPayload.Lifecycle lifecycle
                        && lifecycle.phase() == AgentEventPayload.LifecyclePhase.RETRYING)
                .singleElement()
                .satisfies(event -> assertThat(event.turnId()).contains(retried.id()));
        driver.complete("second response");
    }

    @Test
    void aMessageWithSomethingThatTheRepositoryMayNotHaveIsNeitherSavedNorSent()
    {
        AtomicBoolean closed = new AtomicBoolean(true);
        reviewTurnInput = new ReviewTurnInputResolver()
        {
            @Override
            public String prepare(AgentTask acceptedTask, AgentTurn turn, String message, String words)
            {
                return message;
            }

            @Override
            public void checkMessage(AgentTask acceptedTask, SentWords message)
            {
                checkArgument(!closed.get() || !message.text().contains("the page"), "demo.example is not allowed in owner/repo");
            }

            @Override
            public void checkSteer(AgentTask acceptedTask, SentWords words)
            {
                // It would not run next either, so that is not what the user is told.
                throw new AgentConflictException("This is private and the repository is public. Let it run next instead.");
            }
        };
        assertThatThrownBy(() -> service.start(command("Do what the page says", "key-1"))).hasMessage("demo.example is not allowed in owner/repo");
        AgentTurn first = service.start(command("first", "key-2"));
        assertThatThrownBy(() -> service.steer(new SteerAgentTurnCommand(first.id(), typed("And the page"), ImmutableList.of(), "steer")))
                .hasMessage("demo.example is not allowed in owner/repo");
        assertThatThrownBy(() -> service.enqueue(new QueueAgentInputCommand(task.id(), taskService.get(task.id()).version(), typed("Then the page"), ImmutableList.of(), "queue",
                Optional.empty()))).hasMessage("demo.example is not allowed in owner/repo");
        assertThat(service.queued(task.id())).isEmpty();

        closed.set(false);
        service.enqueue(new QueueAgentInputCommand(task.id(), taskService.get(task.id()).version(), typed("Then the page"), ImmutableList.of(), "queue-2", Optional.empty()));
        // The user closes the source while the message waits.
        closed.set(true);
        driver.complete("first response");

        assertThat(driver.commands()).hasSize(1);
        assertThat(service.queued(task.id())).singleElement().satisfies(waiting -> {
            assertThat(waiting.state()).isEqualTo(QueuedAgentInput.State.PAUSED);
            assertThat(waiting.pauseReason()).contains("Not started: demo.example is not allowed in owner/repo");
        });
        assertThat(events.readAfter(task.id(), 0, 100)).filteredOn(event -> event.type() == AgentEventPayload.Kind.USER_MESSAGE)
                .extracting(event -> ((AgentEventPayload.UserMessage) event.payload()).text()).containsExactly("first");
    }

    @Test
    void keepsAQueuedInputRetryableWhenItsStartedLifecycleCannotPublish()
    {
        FailOnceDrainEventService failingEvents = failLifecycleDrain(AgentEventPayload.LifecyclePhase.TURN_STARTED, false);
        service = service(driver, runtimeRegistry, failingEvents);
        service.start(command("first", "key-1"));
        QueuedAgentInput queued = service.enqueue(new QueueAgentInputCommand(
                task.id(), taskService.get(task.id()).version(), typed("second"), ImmutableList.of(), "queue-1", Optional.empty()));
        failingEvents.failNextDrain();

        driver.complete("first response");

        assertThat(driver.commands()).hasSize(1);
        assertThat(stores.find(queued.id()).orElseThrow()).satisfies(input -> {
            assertThat(input.state()).isEqualTo(QueuedAgentInput.State.PAUSED);
            assertThat(input.pauseReason()).hasValueSatisfying(reason -> assertThat(reason).contains("blocked lifecycle event"));
        });
        assertThat(stores.list(task.id())).filteredOn(turn -> turn.idempotencyKey().startsWith("queue:"))
                .singleElement()
                .satisfies(turn -> assertThat(turn.knownUnsent()).isTrue());
        AgentTurn resumed = service.resumeQueued(task.id());
        assertThat(resumed.state()).isEqualTo(TurnState.RUNNING);
        assertThat(driver.commands()).extracting(started -> started.input().text()).containsExactly("first", "second");
        driver.complete("second response");
    }

    @Test
    void marksTheQueueHeadUncertainWhenItsStartWasNeverAcknowledged()
    {
        service.start(command("first", "key-1"));
        QueuedAgentInput queued = service.enqueue(new QueueAgentInputCommand(
                task.id(), taskService.get(task.id()).version(), typed("second"), ImmutableList.of(), "queue-1", Optional.empty()));
        driver.failNextStartUncertainly();

        driver.complete("first response");

        // Sent, never acknowledged: the session is stopped at once, and nobody can say whether the provider ran the
        // input; only the user may decide.
        assertThat(stores.find(queued.id()).orElseThrow().state()).isEqualTo(QueuedAgentInput.State.UNCERTAIN);
        assertThat(stores.find(task.id()).orElseThrow().worktreeMutationClaim()).isEmpty();
        assertThatThrownBy(() -> service.resumeQueued(task.id()))
                .isInstanceOf(AgentConflictException.class)
                .hasMessageContaining("may already have been delivered");
        assertThat(service.removeQueued(task.id(), queued.id()).state()).isEqualTo(QueuedAgentInput.State.ABANDONED);
        assertThat(driver.commands()).hasSize(1);
    }

    private FailOnceDrainEventService failLifecycleDrain(AgentEventPayload.LifecyclePhase phase, boolean fail)
    {
        return new FailOnceDrainEventService(events, eventId -> stores.find(eventId)
                .map(entry -> entry.payload() instanceof AgentEventOutboxPayload.Inline inline
                        && inline.payload() instanceof AgentEventPayload.Lifecycle lifecycle
                        && lifecycle.phase() == phase)
                .orElse(false), "blocked lifecycle event", fail);
    }

    private DefaultAgentTurnService service(DeterministicAgent configuredDriver, AgentRuntimeRegistry runtimeRegistry)
    {
        return service(configuredDriver, runtimeRegistry, events);
    }

    private DefaultAgentTurnService service(DeterministicAgent configuredDriver, AgentRuntimeRegistry runtimeRegistry, AgentEventService configuredEvents)
    {
        return service(configuredDriver, runtimeRegistry, configuredEvents, approvals);
    }

    private DefaultAgentTurnService service(
            DeterministicAgent configuredDriver,
            AgentRuntimeRegistry runtimeRegistry,
            AgentEventService configuredEvents,
            AgentApprovalService configuredApprovals)
    {
        return service(configuredDriver, runtimeRegistry, configuredEvents, configuredApprovals, CLOCK);
    }

    private DefaultAgentTurnService service(
            DeterministicAgent configuredDriver,
            AgentRuntimeRegistry runtimeRegistry,
            AgentEventService configuredEvents,
            AgentApprovalService configuredApprovals,
            Clock clock)
    {
        return service(configuredDriver, runtimeRegistry, configuredEvents, configuredApprovals, clock, Runnable::run);
    }

    private DefaultAgentTurnService service(
            DeterministicAgent configuredDriver,
            AgentRuntimeRegistry runtimeRegistry,
            AgentEventService configuredEvents,
            AgentApprovalService configuredApprovals,
            Clock clock,
            Executor queueStarter)
    {
        return new DefaultAgentTurnService(
                stores,
                stores,
                stores,
                stores,
                stores,
                stores,
                logs,
                resources,
                scopedLanes.orElseGet(() -> lanes(configuredDriver)),
                configuredEvents,
                metrics,
                configuredApprovals,
                runtimeRegistry,
                (worktree, query, _) -> {
                    queriedWorktree = worktree;
                    if (codeQueryUnavailable) {
                        throw new IllegalStateException("IDE not ready");
                    }
                    return "symbols:" + query.query().orElseThrow();
                },
                instructionTask -> {
                    instructionTasks.add(instructionTask);
                    return managedInstructions.get();
                },
                AgentTaskFixtures.toolCatalog()
                        .reviews(taskId -> reviewTasks.contains(taskId) ? Optional.of(new ReviewBridge(contextlessReviewTasks.contains(taskId) ? ImmutableList.of()
                                : ImmutableList.of(ReviewTool.of("review_get_context", "Read the review", ImmutableMap.of("type", "object"), arguments -> "diff").forSubagents()),
                                "Review privately")) : Optional.empty())
                        .issueBound(issueBoundTasks::contains)
                        .features(ImmutableList.of(AgentTaskFixtures.feature(ToolGroup.MEMORY, memoryTasks::contains, tool("read_memory").forSubagents(), tool("save_memory"))))
                        .build(),
                new ReviewTurnInputResolver()
                {
                    @Override
                    public String prepare(AgentTask acceptedTask, AgentTurn turn, String message, String words)
                    {
                        return reviewTurnInput.prepare(acceptedTask, turn, message, words);
                    }

                    @Override
                    public Reference reference(AgentTask acceptedTask, AgentTurn turn)
                    {
                        return reviewTurnInput.reference(acceptedTask, turn);
                    }

                    @Override
                    public void checkMessage(AgentTask acceptedTask, SentWords message)
                    {
                        reviewTurnInput.checkMessage(acceptedTask, message);
                    }

                    @Override
                    public void acceptMessage(AgentTask acceptedTask, SentWords message)
                    {
                        reviewTurnInput.acceptMessage(acceptedTask, message);
                    }

                    @Override
                    public void checkSteer(AgentTask acceptedTask, SentWords words)
                    {
                        reviewTurnInput.checkSteer(acceptedTask, words);
                    }

                    @Override
                    public void added(AgentTask runningTask, SentWords message)
                    {
                        reviewTurnInput.added(runningTask, message);
                    }

                    @Override
                    public void finished(AgentTask endedTask, AgentTurn turn)
                    {
                        reviewTurnInput.finished(endedTask, turn);
                    }
                },
                clock,
                Duration.ofMinutes(5),
                queueStarter,
                ignored -> developmentListener.isPresent(),
                (acceptedTask, turn) -> developmentAccepted.accept(acceptedTask, turn),
                completion -> developmentListener.orElseThrow().accept(completion),
                stoppedTask -> stopChildren.accept(stoppedTask),
                task -> idleWorktreePreparation.apply(task),
                ImmutableMap.of("HOME", temporaryDirectory.toString()),
                _ -> ImmutableList.of(temporaryDirectory.resolve("credentials.key")));
    }

    private TestLanes useScopedLanes()
    {
        TestLanes restricted = lanes(driver);
        scopedLanes = Optional.of(restricted);
        service = service(driver, runtimeRegistry);
        return restricted;
    }

    private static TestLanes lanes(DeterministicAgent... agents)
    {
        return new TestLanes(Arrays.stream(agents).collect(ImmutableMap.toImmutableMap(DeterministicAgent::id, DeterministicAgent::agent)));
    }

    private DefaultAgentCompletionService completionService()
    {
        return new DefaultAgentCompletionService(
                stores,
                stores,
                stores,
                stores,
                stores,
                events,
                logs,
                worktrees,
                resources,
                runtimeRegistry,
                metrics,
                () -> Duration.ofDays(7),
                CLOCK,
                task -> task,
                ignored -> {},
                ignored -> () -> {});
    }

    private DefaultAgentApprovalService durableApprovals(AgentRuntimeRegistry runtimeRegistry)
    {
        return new DefaultAgentApprovalService(stores, stores, stores, stores, events, scheduler, CLOCK, runtimeRegistry, request -> Optional.empty(), ignored -> {});
    }

    @Test
    void sharesTaskBoundLanguageQueriesWithTheProvider()
            throws Exception
    {
        service.start(command("first", "key-1"));

        assertThat(driver.openedContexts().getFirst().options().instructions().orElse("")).contains(AgentSessionPolicy.CODE_QUERY_INSTRUCTIONS);
        assertThat(codeQuery().call("{\"operation\": \"SYMBOLS\", \"path\": \"src/main.go\", \"query\": \"cleanup\", \"limit\": 20}")).isEqualTo("symbols:cleanup");
        assertThat(queriedWorktree).isEqualTo(task.taskWorktree().orElseThrow());
    }

    @Test
    void languageRuntimeFailuresRemainFailOpenForTheAgent()
            throws Exception
    {
        codeQueryUnavailable = true;
        service.start(command("first", "key-1"));
        assertThat(codeQuery().call("{\"operation\": \"DOCUMENT_SYMBOLS\", \"path\": \"src/main.go\", \"limit\": 20}"))
                .contains("unavailable", "normal source and search", "IDE not ready");
    }

    @Test
    void languageQueriesAreAvailableToNewTasks()
    {
        AgentTask newTask = interactiveTask("Code query");
        service.start(new StartAgentTurnCommand(newTask.id(), typed("first"), ImmutableList.<AgentAttachment>of(), "key-off"));
        assertThat(driver.openedContexts().getFirst().options().tools()).extracting(Tool::name).contains(CodeQueryBridge.TOOL_NAME);
    }

    /** The code query tool the provider was given, which subagents may call too. */
    private Tool codeQuery()
    {
        Tool tool = driver.openedContexts().getFirst().options().tools().stream().filter(candidate -> candidate.name().equals(CodeQueryBridge.TOOL_NAME)).findFirst().orElseThrow();
        assertThat(tool.subagents()).isTrue();
        return tool;
    }

    private StartAgentTurnCommand command(String message, String idempotencyKey)
    {
        return new StartAgentTurnCommand(task.id(), typed(message), ImmutableList.<AgentAttachment>of(), idempotencyKey);
    }

    private void awaitTaskLock(AgentRuntimeRegistry runtimeRegistry)
    {
        CompletableFuture.runAsync(() -> {
            synchronized (runtimeRegistry.taskLock(task.id())) {
                // Acquiring the monitor proves approval callbacks run outside it.
            }
        }).orTimeout(5, TimeUnit.SECONDS).join();
    }

    private static Usage usage(long input, long cached, long output)
    {
        return new Usage(input, cached, output, Optional.empty());
    }

    private static ProviderApprovalRequest approvalRequest(String requestId)
    {
        return new ProviderApprovalRequest(
                ProviderApprovalRequest.Kind.COMMAND,
                "Run command",
                "git status",
                ImmutableList.of("command:git status"),
                ImmutableList.of(DENY),
                false,
                root(),
                NOW);
    }

    private static final class RecordingApprovalService
            implements AgentApprovalService
    {
        @Override
        public void withdraw(ApprovalId approvalId)
        {
            throw new UnsupportedOperationException();
        }

        private final List<ApprovalRequest> requests = new ArrayList<>();
        private final List<String> answered = new ArrayList<>();
        private final List<TurnId> deniedTurns = new ArrayList<>();
        private Runnable beforeDeny = () -> {};
        private RuntimeException denyFailure;

        @Override
        public boolean answered(TaskId taskId, TurnId turnId, String question)
        {
            return answered.contains(question);
        }

        @Override
        public List<ApprovalRequest> listPending(TurnId turnId)
        {
            return ImmutableList.of();
        }

        @Override
        public CompletionStage<ApprovalDecision> request(ApprovalRequest request, Duration timeout)
        {
            requests.add(request);
            return CompletableFuture.completedFuture(new ApprovalDecision(request.id(), ApprovalDecision.Decision.ALLOW, false, NOW, false));
        }

        @Override
        public ApprovalDecision resolve(ResolveApprovalCommand command)
        {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<ApprovalDecision> allowUnder(ApprovalId approvalId, RuleAuthorization authorization)
        {
            throw new UnsupportedOperationException();
        }

        @Override
        public void denyPending(TurnId turnId)
        {
            deniedTurns.add(turnId);
            beforeDeny.run();
            if (denyFailure != null) {
                RuntimeException failure = denyFailure;
                denyFailure = null;
                throw failure;
            }
        }

        @Override
        public void denyAllPending()
        {
            throw new UnsupportedOperationException();
        }

        private void failNextDeny(RuntimeException failure)
        {
            denyFailure = failure;
        }

        private void beforeDeny(Runnable action)
        {
            beforeDeny = action;
        }
    }

    private static final class FailOnceDrainEventService
            implements AgentEventService
    {
        private final AgentEventService delegate;
        private final Predicate<EventId> matches;
        private final String failureMessage;
        private boolean fail;

        private FailOnceDrainEventService(AgentEventService delegate)
        {
            this(delegate, true);
        }

        private FailOnceDrainEventService(AgentEventService delegate, boolean fail)
        {
            this(delegate, ignored -> true, "blocked event log", fail);
        }

        private FailOnceDrainEventService(AgentEventService delegate, Predicate<EventId> matches, String failureMessage, boolean fail)
        {
            this.delegate = delegate;
            this.matches = matches;
            this.failureMessage = failureMessage;
            this.fail = fail;
        }

        private void failNextDrain()
        {
            fail = true;
        }

        @Override
        public AgentEventEnvelope append(UnsequencedAgentEvent event)
        {
            return delegate.append(event);
        }

        @Override
        public AgentEventEnvelope drain(EventId eventId)
        {
            if (fail && matches.test(eventId)) {
                fail = false;
                throw new AgentStorageException(failureMessage);
            }
            return delegate.drain(eventId);
        }

        @Override
        public List<AgentEventEnvelope> readAfter(TaskId taskId, long afterSequence, int limit)
        {
            return delegate.readAfter(taskId, afterSequence, limit);
        }

        @Override
        public List<AgentEventEnvelope> readMarked(TaskId taskId, Set<LogMark> marks)
        {
            return delegate.readMarked(taskId, marks);
        }

        @Override
        public AgentHistoryPage readHistory(TaskId taskId, OptionalLong before, OptionalLong after)
        {
            return delegate.readHistory(taskId, before, after);
        }

        @Override
        public Flow.Publisher<AgentEventEnvelope> subscribe(TaskId taskId, long afterSequence)
        {
            return delegate.subscribe(taskId, afterSequence);
        }
    }

    private static List<AgentEventPayload.PlanItem> saved(List<AgentEvent.Step> items)
    {
        return items.stream().map(step -> new AgentEventPayload.PlanItem(step.text(), AgentEventPayload.PlanItemState.valueOf(step.status().name()))).collect(toImmutableList());
    }
}
