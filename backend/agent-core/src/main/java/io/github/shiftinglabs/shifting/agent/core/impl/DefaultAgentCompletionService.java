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

import io.github.shiftinglabs.shifting.agent.core.AgentCompletionService;
import io.github.shiftinglabs.shifting.agent.core.AgentConflictException;
import io.github.shiftinglabs.shifting.agent.core.AgentEventPayload;
import io.github.shiftinglabs.shifting.agent.core.AgentEventService;
import io.github.shiftinglabs.shifting.agent.core.AgentMetrics;
import io.github.shiftinglabs.shifting.agent.core.AgentMetricsService;
import io.github.shiftinglabs.shifting.agent.core.AgentResourceService;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.CleanupState;
import io.github.shiftinglabs.shifting.agent.core.CompleteAgentTaskCommand;
import io.github.shiftinglabs.shifting.agent.core.EventId;
import io.github.shiftinglabs.shifting.agent.core.InvalidAgentRequestException;
import io.github.shiftinglabs.shifting.agent.core.QueuedAgentInput;
import io.github.shiftinglabs.shifting.agent.core.TaskCompletion;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TaskState;
import io.github.shiftinglabs.shifting.agent.core.TaskSummary;
import io.github.shiftinglabs.shifting.agent.core.WorktreeMutationClaim;
import io.github.shiftinglabs.shifting.agent.core.WorktreeService;
import io.github.shiftinglabs.shifting.agent.core.WorktreeSnapshot;
import io.github.shiftinglabs.shifting.agent.core.store.AgentEventOutboxStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTurnStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentUnitOfWork;
import io.github.shiftinglabs.shifting.agent.core.store.QueuedInputStore;
import io.github.shiftinglabs.shifting.agent.core.store.TaskLogStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;

import static io.github.shiftinglabs.shifting.agent.core.AgentEventOutboxEntry.pendingLifecycle;
import static io.github.shiftinglabs.shifting.agent.core.impl.AgentEventOutboxDrainer.drainPending;
import static io.github.shiftinglabs.shifting.core.domain.Failures.message;
import static io.github.shiftinglabs.shifting.core.domain.Failures.suppressFailure;
import static java.util.Objects.requireNonNull;

public final class DefaultAgentCompletionService
        implements AgentCompletionService
{
    private static final Logger log = LoggerFactory.getLogger(DefaultAgentCompletionService.class);

    private final AgentTaskStore taskStore;
    private final AgentTurnStore turnStore;
    private final QueuedInputStore queueStore;
    private final AgentUnitOfWork unitOfWork;
    private final AgentEventOutboxStore outboxStore;
    private final AgentEventService eventService;
    private final AgentEventCommitter eventCommitter;
    private final AgentFinalResponseReader finalResponseReader;
    private final WorktreeService worktreeService;
    private final AgentResourceService resourceService;
    private final AgentRuntimeRegistry runtimeRegistry;
    private final AgentMetricsService metricsService;
    private final Supplier<Duration> retentionPeriod;
    private final Clock clock;
    private final UnaryOperator<AgentTask> idleWorktreePreparation;
    private final Consumer<TaskId> closeAutomatedBorrowers;

    public DefaultAgentCompletionService(
            AgentTaskStore taskStore,
            AgentTurnStore turnStore,
            QueuedInputStore queueStore,
            AgentUnitOfWork unitOfWork,
            AgentEventOutboxStore outboxStore,
            AgentEventService eventService,
            TaskLogStore logStore,
            WorktreeService worktreeService,
            AgentResourceService resourceService,
            AgentRuntimeRegistry runtimeRegistry,
            AgentMetricsService metricsService,
            Supplier<Duration> retentionPeriod,
            Clock clock,
            UnaryOperator<AgentTask> idleWorktreePreparation,
            Consumer<TaskId> closeAutomatedBorrowers)
    {
        this.taskStore = requireNonNull(taskStore, "taskStore is null");
        this.turnStore = requireNonNull(turnStore, "turnStore is null");
        this.queueStore = requireNonNull(queueStore, "queueStore is null");
        this.unitOfWork = requireNonNull(unitOfWork, "unitOfWork is null");
        this.outboxStore = requireNonNull(outboxStore, "outboxStore is null");
        this.eventService = requireNonNull(eventService, "eventService is null");
        this.eventCommitter = new AgentEventCommitter(unitOfWork, outboxStore, eventService);
        this.finalResponseReader = new AgentFinalResponseReader(logStore);
        this.worktreeService = requireNonNull(worktreeService, "worktreeService is null");
        this.resourceService = requireNonNull(resourceService, "resourceService is null");
        this.runtimeRegistry = requireNonNull(runtimeRegistry, "runtimeRegistry is null");
        this.metricsService = requireNonNull(metricsService, "metricsService is null");
        this.retentionPeriod = requireNonNull(retentionPeriod, "retentionPeriod is null");
        this.clock = requireNonNull(clock, "clock is null");
        this.idleWorktreePreparation = requireNonNull(idleWorktreePreparation, "idleWorktreePreparation is null");
        this.closeAutomatedBorrowers = requireNonNull(closeAutomatedBorrowers, "closeAutomatedBorrowers is null");
    }

    @Override
    public TaskCompletion complete(CompleteAgentTaskCommand command)
    {
        requireNonNull(command, "command is null");
        closeAutomatedBorrowers(command.taskId());
        runtimeRegistry.retireIdleSessions(command.taskId(), true);
        drainPending(outboxStore, eventService, command.taskId());
        return completion(finishCompletion(claimCompletion(command.taskId()), command.notes(), false));
    }

    private AgentTask finishCompletion(ClaimedCompletion claimed, Optional<String> notes, boolean archive)
    {
        AgentTask task = claimed.task();
        if (task.state() == TaskState.COMPLETED) {
            return task;
        }
        WorktreeMutationClaim claim = task.worktreeMutationClaim().orElseThrow();

        try {
            runtimeRegistry.closeSession(task.id());
            TaskSummary summary = summarize(task, claimed.worktree(), notes);
            AgentTask completed = persistCompletion(task.id(), claim, summary, archive);
            drainPending(outboxStore, eventService, task.id());
            return completed;
        }
        catch (RuntimeException failure) {
            releaseCompletionClaim(task.id(), claim, failure);
            throw failure;
        }
    }

    private ClaimedCompletion claimCompletion(TaskId taskId)
    {
        synchronized (runtimeRegistry.taskLock(taskId)) {
            AgentTask task = taskStore.require(taskId);
            if (task.state() == TaskState.COMPLETED) {
                return new ClaimedCompletion(task, Optional.empty());
            }
            if (task.state() != TaskState.OPEN) {
                throw new AgentConflictException("Task cannot complete in state " + task.state());
            }
            requireIdleForCompletion(task);
            AgentTask prepared = prepareIdleWorktree(task);
            queueStore.listQueued(task.id()).stream().filter(input -> input.state().live()).findFirst().ifPresent(input -> {
                throw new AgentConflictException("Task still has queued input: " + input.id());
            });
            // Inspect before writing the claim so a refusal preserves the version for the user's next action.
            return saveCompletionClaim(prepared, cleanWorktree(prepared));
        }
    }

    private ClaimedCompletion saveCompletionClaim(AgentTask task, Optional<WorktreeSnapshot> worktree)
    {
        Instant claimedAt = Instant.now(clock);
        WorktreeMutationClaim claim = new WorktreeMutationClaim(WorktreeMutationClaim.Kind.COMPLETION, UUID.randomUUID().toString(), claimedAt);
        return new ClaimedCompletion(taskStore.update(task.claimWorktreeMutation(claim, claimedAt)), worktree);
    }

    private record ClaimedCompletion(AgentTask task, Optional<WorktreeSnapshot> worktree) {}

    @Override
    public boolean completeAndArchiveIdleTask(TaskId taskId, long expectedVersion, Set<String> publishedHeads)
    {
        requireNonNull(taskId, "taskId is null");
        requireNonNull(publishedHeads, "publishedHeads is null");
        try {
            return claimIdleCompletion(taskId, expectedVersion, publishedHeads)
                    .map(claimed -> finishCompletion(claimed, Optional.of("Automatically completed after inactivity"), true))
                    .isPresent();
        }
        catch (AgentConflictException refused) {
            log.debug("Idle task {} was not completed: {}", taskId, refused.getMessage());
            return false;
        }
    }

    private Optional<ClaimedCompletion> claimIdleCompletion(TaskId taskId, long expectedVersion, Set<String> publishedHeads)
    {
        synchronized (runtimeRegistry.taskLock(taskId)) {
            Optional<AgentTask> eligible = taskStore.find(taskId).filter(task -> task.version() == expectedVersion
                    && task.state() == TaskState.OPEN && task.interactive() && task.archivedAt().isEmpty()
                    && task.ownsWorktree() && task.worktreeRemovedAt().isEmpty());
            if (eligible.isEmpty()) {
                return Optional.empty();
            }
            AgentTask task = eligible.orElseThrow();
            requireIdleForCompletion(task);
            runtimeRegistry.requireStoppedSession(taskId);
            if (runtimeRegistry.session(taskId).filter(TaskSessions.TaskSession::keepsUnwantedProcess).isPresent()
                    || queueStore.listQueued(taskId).stream().anyMatch(input -> !input.state().historical())) {
                return Optional.empty();
            }
            Optional<WorktreeSnapshot> worktree = cleanWorktree(task);
            if (worktreeService.hasUnpublishedCommits(worktree.orElseThrow(), publishedHeads)) {
                return Optional.empty();
            }
            drainPending(outboxStore, eventService, taskId);
            return Optional.of(saveCompletionClaim(task, worktree));
        }
    }

    private void requireIdleForCompletion(AgentTask task)
    {
        requireNoDevelopmentContinuation(task);
        runtimeRegistry.requireNoWorktreeBorrowers(task);
        if (task.ownsWorktree()) {
            runtimeRegistry.checkBranchAdmission(task);
        }
        turnStore.findActive(task.id()).ifPresent(turn -> {
            throw new AgentConflictException("Task has an active turn: " + turn.id());
        });
        task.worktreeMutationClaim().ifPresent(owner -> {
            throw new AgentConflictException(owner.conflictMessage());
        });
    }

    /** The idle worktree the summary keeps, none for a borrowed checkout; refused while it holds uncommitted work or a git operation. */
    private Optional<WorktreeSnapshot> cleanWorktree(AgentTask task)
    {
        if (!task.ownsWorktree() && task.taskWorktree().isPresent()) {
            return Optional.empty();
        }
        WorktreeSnapshot worktree = worktreeService.inspect(task.taskWorktree()
                .orElseThrow(() -> new AgentConflictException("Task has no managed worktree: " + task.id())));
        // Ignored build output does not count as unfinished work.
        if (worktree.uncommitted() || worktree.gitOperationInProgress()) {
            throw new AgentConflictException("Task worktree is not clean: " + task.id());
        }
        return Optional.of(worktree);
    }

    private TaskSummary summarize(AgentTask task, Optional<WorktreeSnapshot> worktree, Optional<String> notes)
    {
        AgentMetrics metrics = metricsService.taskTotals(task.id());
        AgentFinalResponseReader.FinalResponse finalResponse = finalResponseReader.read(task.id());
        return new TaskSummary(finalResponse.response(), worktree, metrics, notes, finalResponse.children());
    }

    private AgentTask persistCompletion(TaskId taskId, WorktreeMutationClaim claim, TaskSummary summary, boolean archive)
    {
        Instant completedAt = Instant.now(clock);
        Instant deleteAfter = completedAt.plus(retentionPeriod.get());
        return unitOfWork.execute(() -> {
            AgentTask completed = taskStore.require(taskId).complete(summary, completedAt, deleteAfter, claim);
            AgentTask terminal = taskStore.update(archive ? completed.withArchived(true, completedAt) : completed);
            queueStore.listQueued(taskId).stream()
                    .filter(input -> input.state() == QueuedAgentInput.State.UNCERTAIN)
                    .forEach(input -> queueStore.update(input.abandoned("Task completed without resending it", completedAt)));
            outboxStore.insert(pendingLifecycle(EventId.random(), terminal.id(), Optional.empty(), AgentEventPayload.LifecyclePhase.TASK_COMPLETED, "Task completed", completedAt));
            return terminal;
        });
    }

    @Override
    public AgentTask abandon(TaskId taskId, String reason)
    {
        requireNonNull(taskId, "taskId is null");
        if (reason == null || reason.isBlank()) {
            throw new InvalidAgentRequestException("reason must not be blank");
        }
        runtimeRegistry.retireIdleSessions(taskId, true);
        synchronized (runtimeRegistry.taskLock(taskId)) {
            requireAbandonable(taskId);
        }
        // Closing the session stops the process this backend runs for the task and returns only
        // once that process tree is verified stopped. It runs outside the task lock because the
        // provider's own callbacks take that lock to record what the close interrupted.
        runtimeRegistry.closeSession(taskId);
        synchronized (runtimeRegistry.taskLock(taskId)) {
            requireAbandonable(taskId);
            AgentTask idle = taskStore.require(taskId);
            if (idle.worktreeMutationClaim().filter(claim -> claim.kind() != WorktreeMutationClaim.Kind.RECOVERY).isEmpty()) {
                prepareIdleWorktree(idle);
            }
            Instant failedAt = Instant.now(clock);
            Duration retention = retentionPeriod.get();
            return eventCommitter.commit(
                    pendingLifecycle(EventId.random(), taskId, Optional.empty(), AgentEventPayload.LifecyclePhase.TASK_FAILED, reason, failedAt),
                    () -> {
                        AgentTask current = taskStore.require(taskId);
                        settleQueueForFailedTask(taskId, failedAt);
                        // The worktree is kept, not cleaned: the reason this task is stuck is that
                        // something may still have been writing to it, and that evidence is the point.
                        return taskStore.update(current.worktreeMutationClaim()
                                .map(claim -> current.fail(reason, failedAt, failedAt.plus(retention), claim))
                                .orElseGet(() -> current.fail(reason, failedAt, failedAt.plus(retention))));
                    });
        }
    }

    /**
     * A terminal task cannot retain work that still looks resumable. An input mid-claim is first
     * settled by what its turn proves, and then discarded the way its settled state is discarded.
     */
    private void settleQueueForFailedTask(TaskId taskId, Instant failedAt)
    {
        for (QueuedAgentInput input : queueStore.listQueued(taskId)) {
            QueuedAgentInput settled = input.state() == QueuedAgentInput.State.STARTING
                    ? queueStore.update(input.settledBy(
                            turnStore.find(input.turnId().orElseThrow()).orElseThrow(),
                            "Task was marked failed before the input was sent",
                            "Task was marked failed while input delivery was unresolved",
                            failedAt))
                    : input;
            switch (settled.state()) {
                case QUEUED, PAUSED -> queueStore.update(settled.removed(failedAt));
                case UNCERTAIN -> queueStore.update(settled.abandoned("Task was marked failed without resending it", failedAt));
                case STARTING, STARTED, REMOVED, ABANDONED -> {}
            }
        }
    }

    /**
     * A task can be given up on only once nothing of its own is still running.
     *
     * <p>A live turn is refused rather than interrupted here, because stopping it is a separate
     * user action with its own confirmation; failing the task underneath a turn would also leave
     * that turn's completion unable to record itself.
     */
    private void requireAbandonable(TaskId taskId)
    {
        AgentTask task = taskStore.require(taskId);
        if (task.state().terminal()) {
            throw new AgentConflictException("Task is already terminal: " + taskId);
        }
        if (runtimeRegistry.hasDevelopmentOwner(taskId)
                || task.developmentContinuationUnfinished() && task.worktreeMutationClaim().isPresent()) {
            throw new AgentConflictException("Development automation must stop its writers before marking the task failed: " + taskId);
        }
        turnStore.findActive(taskId).ifPresent(turn -> {
            throw new AgentConflictException("Task has an active turn; stop it before marking the task failed: " + turn.id());
        });
    }

    private void releaseCompletionClaim(TaskId taskId, WorktreeMutationClaim claim, RuntimeException failure)
    {
        synchronized (runtimeRegistry.taskLock(taskId)) {
            suppressFailure(failure, () -> unitOfWork.execute(() -> {
                AgentTask task = taskStore.require(taskId);
                if (!task.state().terminal() && task.worktreeMutationClaim().equals(Optional.of(claim))) {
                    taskStore.update(task.releaseWorktreeMutation(claim, Instant.now(clock)));
                }
                return null;
            }));
        }
    }

    @Override
    public void cleanupWorktree(TaskId taskId)
    {
        requireNonNull(taskId, "taskId is null");
        closeAutomatedBorrowers(taskId);
        runtimeRegistry.retireIdleSessions(taskId, true);
        synchronized (runtimeRegistry.taskLock(taskId)) {
            AgentTask task = taskStore.require(taskId);
            if (!task.state().terminal()) {
                throw new AgentConflictException("Cannot clean up a live task worktree: " + taskId);
            }
            try {
                drainPending(outboxStore, eventService, taskId);
                removeWorktree(task);
            }
            catch (RuntimeException failure) {
                recordFailedWorktreeCleanup(taskId, failure);
                throw failure;
            }
        }
    }

    private void recordFailedWorktreeCleanup(TaskId taskId, RuntimeException failure)
    {
        suppressFailure(failure, () -> {
            AgentTask current = taskStore.require(taskId);
            if (current.worktreeRemovedAt().isEmpty()) {
                taskStore.update(current.withWorktreeCleanupAttemptAt(Instant.now(clock)));
            }
        });
    }

    @Override
    public void cleanup(TaskId taskId)
    {
        requireNonNull(taskId, "taskId is null");
        closeAutomatedBorrowers(taskId);
        runtimeRegistry.retireIdleSessions(taskId, true);
        synchronized (runtimeRegistry.taskLock(taskId)) {
            AgentTask task = taskStore.require(taskId);
            if (!task.state().terminal()) {
                throw new AgentConflictException("Cannot clean up a live task: " + taskId);
            }
            if (task.cleanupState() == CleanupState.DELETED) {
                return;
            }
            if (task.deleteAfter().orElseThrow().isAfter(Instant.now(clock))) {
                throw new AgentConflictException("Task retention deadline has not passed: " + taskId);
            }
            try {
                drainPending(outboxStore, eventService, taskId);
                task = removeWorktree(task);
                // The transcript stays, so the finished task's conversation still opens; deleting the task removes it.
                resourceService.deleteExceptTranscript(taskId);
            }
            catch (RuntimeException failure) {
                taskStore.update(task.withCleanupState(CleanupState.RETRY_PENDING, Optional.of(message(failure)), Instant.now(clock)));
                log.warn("Agent runtime cleanup remains pending for task {}: {}", taskId, message(failure));
                return;
            }
            taskStore.update(task.withCleanupState(CleanupState.DELETED, Optional.empty(), Instant.now(clock)));
        }
    }

    @Override
    public void delete(TaskId taskId)
    {
        requireNonNull(taskId, "taskId is null");
        if (taskStore.find(taskId).isPresent()) {
            runtimeRegistry.retireIdleSessions(taskId, true);
        }
        synchronized (runtimeRegistry.taskLock(taskId)) {
            if (!deletable(taskId)) {
                return;
            }
        }
        // As for abandon: the provider's own callbacks take the task lock while the close runs.
        runtimeRegistry.closeSession(taskId);
        synchronized (runtimeRegistry.taskLock(taskId)) {
            if (!deletable(taskId)) {
                return;
            }
            AgentTask task = taskStore.require(taskId);
            resourceService.pathsForDeletion(taskId);
            runtimeRegistry.requireNoWorktreeBorrowers(task);
            // Refused here, not by the row delete below: by then the checkout and transcript would already be gone.
            taskStore.requireDeletable(taskId);
            AgentTask prepared = prepareIdleWorktree(task);
            prepared.taskWorktree().filter(ignored -> prepared.ownsWorktree()).ifPresent(worktreeService::delete);
            resourceService.delete(taskId);
            unitOfWork.execute(() -> {
                taskStore.delete(taskId);
                return null;
            });
        }
    }

    /** False once there is nothing left to delete; refuses a task whose work may still be moving. */
    private boolean deletable(TaskId taskId)
    {
        Optional<AgentTask> found = taskStore.find(taskId);
        if (found.isEmpty()) {
            return false;
        }
        requireNoDevelopmentContinuation(found.orElseThrow());
        runtimeRegistry.requireNoWorktreeBorrowers(found.orElseThrow());
        if (found.orElseThrow().ownsWorktree()) {
            runtimeRegistry.checkBranchAdmission(found.orElseThrow());
        }
        turnStore.findActive(taskId).ifPresent(turn -> {
            throw new AgentConflictException("Task has an active turn; stop it before deleting: " + turn.id());
        });
        // A recovery claim is not a writer: it holds a worktree whose launch could not be shown
        // stopped, and a task wearing one is otherwise stuck for good. Deleting closes the session
        // and forces the checkout out, which is what the claim is waiting for.
        found.orElseThrow().worktreeMutationClaim()
                .filter(claim -> claim.kind() != WorktreeMutationClaim.Kind.RECOVERY)
                .ifPresent(claim -> {
                    throw new AgentConflictException("Task worktree is claimed by " + claim.kind() + "; it cannot be deleted yet");
                });
        return true;
    }

    /**
     * Automation working in a task's checkout, such as its CI repair, closes before the task completes or gives the checkout up, so
     * it never blocks either. Called outside the task lock: closing completes those tasks, which takes the same lock.
     */
    private void closeAutomatedBorrowers(TaskId taskId)
    {
        if (taskStore.find(taskId).filter(AgentTask::ownsWorktree).filter(task -> task.worktreeRemovedAt().isEmpty()).isPresent()) {
            closeAutomatedBorrowers.accept(taskId);
        }
    }

    private void requireNoDevelopmentContinuation(AgentTask task)
    {
        if (task.developmentContinuationUnfinished() || runtimeRegistry.hasDevelopmentOwner(task.id())) {
            throw new AgentConflictException("Development automation is running; stop it before completing or deleting the task: " + task.id());
        }
    }

    private AgentTask removeWorktree(AgentTask task)
    {
        if (task.worktreeRemovedAt().isPresent()) {
            return task;
        }
        runtimeRegistry.requireNoWorktreeBorrowers(task);
        AgentTask prepared = prepareIdleWorktree(task);
        prepared.taskWorktree().filter(ignored -> prepared.ownsWorktree()).ifPresent(worktreeService::cleanup);
        resourceService.deleteWorktreeCache(task.id());
        return taskStore.update(prepared.withWorktreeRemovedAt(Instant.now(clock)));
    }

    private AgentTask prepareIdleWorktree(AgentTask task)
    {
        runtimeRegistry.requireStoppedSession(task.id());
        turnStore.findActive(task.id()).ifPresent(turn -> {
            throw new AgentConflictException("Task has an active turn: " + turn.id());
        });
        task.worktreeMutationClaim().filter(claim -> claim.kind() != WorktreeMutationClaim.Kind.RECOVERY).ifPresent(claim -> {
            throw new AgentConflictException(claim.conflictMessage());
        });
        runtimeRegistry.unverifiedClose(task.id()).ifPresent(failure -> {
            throw new AgentConflictException("Task provider process is not verified stopped: " + message(failure));
        });
        return idleWorktreePreparation.apply(task);
    }

    private static TaskCompletion completion(AgentTask task)
    {
        return new TaskCompletion(task.id(), task.summary().orElseThrow(), task.terminalAt().orElseThrow(), task.deleteAfter().orElseThrow());
    }
}
