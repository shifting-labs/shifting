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
package io.github.shiftinglabs.shifting.app.agent.runtime;

import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.agent.core.AgentConflictException;
import io.github.shiftinglabs.shifting.agent.core.AgentEventOutboxEntry;
import io.github.shiftinglabs.shifting.agent.core.AgentEventService;
import io.github.shiftinglabs.shifting.agent.core.AgentEventTooLargeException;
import io.github.shiftinglabs.shifting.agent.core.AgentProcessLaunch;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTurnService;
import io.github.shiftinglabs.shifting.agent.core.InvalidAgentRequestException;
import io.github.shiftinglabs.shifting.agent.core.LaunchOwnerKind;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TurnId;
import io.github.shiftinglabs.shifting.agent.core.WorktreeMutationClaim;
import io.github.shiftinglabs.shifting.agent.core.impl.AgentMaintenance;
import io.github.shiftinglabs.shifting.agent.core.store.AgentEventOutboxStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentProcessLaunchStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTurnStore;
import io.github.shiftinglabs.shifting.agent.spi.AgentUnavailableException;
import io.github.shiftinglabs.shifting.app.process.OwnedProcessRecovery;
import io.github.shiftinglabs.shifting.app.process.ProcessOwner;
import io.github.shiftinglabs.shifting.app.process.ProcessSupervisor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static java.util.Objects.requireNonNull;

@Component
public final class AgentStartupRecovery
        implements SmartInitializingSingleton
{
    private static final Logger log = LoggerFactory.getLogger(AgentStartupRecovery.class);
    private static final Set<String> CONTROL_APP_SERVER_OWNERS = ImmutableSet.of("codex-model-catalog", "codex-usage");
    private static final int OUTBOX_BATCH_SIZE = 100;
    /** What a recovery claim names for an agent process left in the task's worktree, which the agent API supervises. */
    private static final String AGENT_DIRECTORY = "agent-directory:";

    private final AgentEventOutboxStore outboxStore;
    private final AgentEventService eventService;
    private final AgentMaintenance maintenance;
    private final ProcessSupervisor supervisor;
    private final AgentServingGate servingGate;
    private final AgentProcessLaunchStore launchStore;
    private final AgentTaskStore taskStore;
    private final AgentTurnStore turnStore;
    private final AgentTurnService turns;
    private final LaneAgents lanes;

    public AgentStartupRecovery(
            AgentEventOutboxStore outboxStore,
            AgentEventService eventService,
            AgentMaintenance maintenance,
            ProcessSupervisor supervisor,
            AgentServingGate servingGate,
            AgentProcessLaunchStore launchStore,
            AgentTaskStore taskStore,
            AgentTurnStore turnStore,
            AgentTurnService turns,
            LaneAgents lanes)
    {
        this.outboxStore = requireNonNull(outboxStore, "outboxStore is null");
        this.eventService = requireNonNull(eventService, "eventService is null");
        this.maintenance = requireNonNull(maintenance, "maintenance is null");
        this.supervisor = requireNonNull(supervisor, "supervisor is null");
        this.servingGate = requireNonNull(servingGate, "servingGate is null");
        this.launchStore = requireNonNull(launchStore, "launchStore is null");
        this.taskStore = requireNonNull(taskStore, "taskStore is null");
        this.turnStore = requireNonNull(turnStore, "turnStore is null");
        this.turns = requireNonNull(turns, "turns is null");
        this.lanes = requireNonNull(lanes, "lanes is null");
    }

    @Override
    public void afterSingletonsInstantiated()
    {
        Set<TaskId> unreadableTasks = new HashSet<>();
        try {
            drainPendingEvents(unreadableTasks);
            maintenance.recover();
            drainPendingEvents(unreadableTasks);
            boolean attributable = recoverOwnedProcesses();
            // Settling a restarted turn records its interruption, which must reach the log before
            // anything can be served.
            drainPendingEvents(unreadableTasks);
            if (!attributable) {
                log.error("Agent operations remain unavailable: an owned provider process could not be verified stopped, so a worktree may still have a live writer");
                return;
            }
            taskStore.listLive().stream()
                    .filter(AgentTask::developmentContinuationUnfinished)
                    .map(AgentTask::id)
                    .forEach(taskId -> {
                        try {
                            turns.failLostDevelopmentContinuation(taskId);
                        }
                        catch (RuntimeException failure) {
                            // The retained parent marker blocks its writers while leaving explicit Stop available.
                            log.error("Lost development task {} could not stop its owned work; its task remains blocked", taskId, failure);
                        }
                    });
            drainPendingEvents(unreadableTasks);
            servingGate.open();
        }
        catch (RuntimeException failure) {
            log.error("Agent startup recovery failed; agent operations remain unavailable", failure);
        }
    }

    /**
     * Explicitly retries process verification for a task blocked during startup recovery.
     *
     * <p>All durable launches attributable to the task are checked, not only the launch currently
     * named by its single recovery claim. Safe markers are acknowledged only after the claim is
     * released or moved to another unverifiable launch. The operation derives everything from
     * durable task, turn, launch, and marker facts and adds no in-memory recovery state.
     *
     * @param taskId task whose retained provider processes should be stopped and verified
     * @param generation task generation returned by the stop-impact endpoint
     * @return task after its recovery claim is released
     */
    /** Stops a task's provider runtime: through {@link #stopRecoveredRuntime} while startup holds its recovery claim, else through the turn service. */
    public AgentTask stopRuntime(AgentTask task, String generation)
    {
        return task.worktreeMutationClaim().filter(claim -> claim.kind() == WorktreeMutationClaim.Kind.RECOVERY).isPresent()
                ? stopRecoveredRuntime(task.id(), generation)
                : turns.stopRuntime(task.id(), generation);
    }

    public AgentTask stopRecoveredRuntime(TaskId taskId, String generation)
    {
        requireNonNull(taskId, "taskId is null");
        if (generation == null || generation.isBlank()) {
            throw new InvalidAgentRequestException("generation must not be blank");
        }
        AgentTask task = taskStore.require(taskId);
        if (task.state().terminal()) {
            throw new AgentConflictException("Task is already terminal: " + taskId);
        }
        if (!generation.equals("task:" + task.version())) {
            throw new AgentConflictException("Task runtime changed since the stop was confirmed: " + taskId);
        }
        if (turnStore.findActive(taskId).isPresent()) {
            throw new AgentConflictException("Task has an active turn: " + taskId);
        }
        WorktreeMutationClaim claim = task.worktreeMutationClaim()
                .filter(held -> held.kind() == WorktreeMutationClaim.Kind.RECOVERY)
                .orElseThrow(() -> new AgentConflictException("Task has no recovered provider runtime to stop: " + taskId));

        AgentTask settled;
        try {
            settled = stopRecoveredProvider(task, claim);
        }
        catch (RuntimeException sourceFailure) {
            if (task.developmentContinuationUnfinished()) {
                try {
                    turns.failLostDevelopmentContinuation(taskId);
                }
                catch (RuntimeException childFailure) {
                    if (sourceFailure != childFailure) {
                        sourceFailure.addSuppressed(childFailure);
                    }
                }
            }
            throw sourceFailure;
        }
        return settled.developmentContinuationUnfinished() ? turns.failLostDevelopmentContinuation(taskId) : settled;
    }

    /**
     * Deletes a task only once no process an earlier backend started for it can still be running.
     *
     * <p>Deleting the task removes the durable facts that attribute such a process to it, and a process that names no task
     * blocks every agent operation at the next startup. So an unverifiable launch refuses the delete, and verified ones are
     * acknowledged only after the delete has committed. This backend's own launches are left to the delete, which stops them.
     *
     * @param taskId task to delete
     * @param delete the deletion itself
     */
    public void deleteAfterVerifiedStop(TaskId taskId, Runnable delete)
    {
        requireNonNull(taskId, "taskId is null");
        requireNonNull(delete, "delete is null");
        List<OwnedProcessRecovery> recoveries = verifiedRecoveredProcesses(taskId);
        delete.run();
        recoveries.forEach(recovery -> supervisor.acknowledge(recovery.launchId()));
    }

    /** Verifies durable launches before cleanup, including failed tasks whose recovery claim was cleared. */
    public void requireRecoveredRuntimeStopped(TaskId taskId)
    {
        requireNonNull(taskId, "taskId is null");
        verifiedRecoveredProcesses(taskId).forEach(recovery -> supervisor.acknowledge(recovery.launchId()));
    }

    private List<OwnedProcessRecovery> verifiedRecoveredProcesses(TaskId taskId)
    {
        ImmutableSet.Builder<String> launchIds = ImmutableSet.builder();
        taskStore.find(taskId).flatMap(AgentTask::worktreeMutationClaim)
                .filter(claim -> claim.kind() == WorktreeMutationClaim.Kind.RECOVERY && !claim.ownerId().startsWith(AGENT_DIRECTORY))
                .ifPresent(claim -> launchIds.add(claim.ownerId()));
        launchStore.list().stream()
                .filter(launch -> ownerTask(owner(launch)).filter(taskId::equals).isPresent())
                .map(AgentProcessLaunch::launchId)
                .forEach(launchIds::add);
        List<OwnedProcessRecovery> recoveries = launchIds.build().stream()
                .filter(launchId -> !supervisor.launchedHere(launchId))
                .map(supervisor::recoverOwnedProcess)
                .collect(toImmutableList());
        recoveries.stream()
                .filter(recovery -> recovery.outcome() == OwnedProcessRecovery.Outcome.UNVERIFIABLE)
                .findFirst()
                .ifPresent(unresolved -> {
                    throw new AgentConflictException("Task " + taskId + " cannot remove its runtime while its provider process " + unresolved.launchId()
                            + " from before the restart is not verified stopped (" + unresolved.detail() + ")");
                });
        taskStore.find(taskId).flatMap(this::unconfirmedAgentDirectory).ifPresent(directory -> {
            throw new AgentConflictException("Task " + taskId + " cannot remove its runtime while an agent process in " + directory + " is not verified stopped");
        });
        return recoveries;
    }

    private AgentTask stopRecoveredProvider(AgentTask task, WorktreeMutationClaim claim)
    {
        TaskId taskId = task.id();
        Map<String, AgentProcessLaunch> launches = new LinkedHashMap<>();
        launchStore.list().forEach(launch -> launches.put(launch.launchId(), launch));
        ImmutableSet.Builder<String> launchIds = ImmutableSet.builder();
        if (!claim.ownerId().startsWith(AGENT_DIRECTORY)) {
            launchIds.add(claim.ownerId());
        }
        // A launch of this backend, such as the task's open IDE, is live work its own owner stops; it is not a leftover.
        launches.values().stream()
                .filter(launch -> ownerTask(owner(launch)).filter(taskId::equals).isPresent())
                .map(AgentProcessLaunch::launchId)
                .filter(launchId -> !supervisor.launchedHere(launchId))
                .forEach(launchIds::add);
        List<OwnedProcessRecovery> recoveries = launchIds.build().stream()
                .map(supervisor::recoverOwnedProcess)
                .collect(toImmutableList());
        for (OwnedProcessRecovery recovery : recoveries) {
            AgentProcessLaunch launch = launches.get(recovery.launchId());
            Optional<TaskId> owner = ownerTask(recovery, launch);
            // An already-verified claimed receipt may outlive its launch row and marker owner.
            boolean ownedByTask = owner.filter(taskId::equals).isPresent()
                    || recovery.owner().isEmpty() && launch == null && claim.ownerId().equals(recovery.launchId());
            if (!ownerFactsAgree(recovery.owner(), launch) || !ownedByTask) {
                throw new AgentConflictException("Provider process " + recovery.launchId() + " has conflicting recovery ownership for task " + taskId);
            }
        }
        Optional<OwnedProcessRecovery> blocking = recoveries.stream()
                .filter(recovery -> recovery.outcome() == OwnedProcessRecovery.Outcome.UNVERIFIABLE)
                .findFirst();
        // Reading the agents' directories checks their processes from before the restart again.
        Optional<Path> agentDirectory = blocking.isPresent() ? Optional.empty() : unconfirmedAgentDirectory(task);
        AgentTask settled = maintenance.settleRecoveryClaim(taskId, task.version(), claim.ownerId(),
                blocking.map(OwnedProcessRecovery::launchId).or(() -> agentDirectory.map(directory -> AGENT_DIRECTORY + directory)));
        recoveries.stream()
                .filter(recovery -> recovery.outcome() != OwnedProcessRecovery.Outcome.UNVERIFIABLE)
                .map(OwnedProcessRecovery::launchId)
                .forEach(supervisor::acknowledge);
        if (blocking.isPresent()) {
            OwnedProcessRecovery unresolved = blocking.orElseThrow();
            throw new AgentUnavailableException("Provider process " + unresolved.launchId() + " could not be verified stopped: " + unresolved.detail());
        }
        if (agentDirectory.isPresent()) {
            throw new AgentUnavailableException("An agent process in " + agentDirectory.orElseThrow() + " could not be verified stopped");
        }
        return settled;
    }

    /**
     * Stops provider process trees left by an earlier backend instance.
     *
     * <p>An unverifiable tree that can be attributed to one live task holds that task's worktree
     * mutation claim, so only that task is blocked. One whose task the user has since failed
     * blocks nothing more than that task did. One that cannot be attributed blocks every
     * agent operation, because something may still be writing somewhere nobody can name. The only
     * exception is a launch durably identified as non-worktree control work or the model-catalog or
     * usage App Server: none receives a task worktree, so its retained receipt cannot represent a stray writer.
     * An unverifiable launch marker is never acknowledged, so the evidence survives a restart. A
     * control-only launch whose marker is gone is dropped, because nothing is left to verify.
     *
     * <p>Classification runs before any write. A task can leak more than one launch and can hold
     * only one claim, so deciding per launch as it is read would release a block that another
     * launch still needs. Once every launch is classified, the turns that were mid-flight at the
     * crash are settled by that verdict: a verified stop releases the turn's worktree, an
     * unverifiable one reserves it until a later startup can verify it.
     *
     * @return true when every unverifiable launch is task-attributable or known not to own a task worktree
     */
    private boolean recoverOwnedProcesses()
    {
        // Snapshotted first: acknowledging a launch deletes its row, and an unverifiable launch
        // whose marker is missing can only be attributed through that row.
        Map<String, AgentProcessLaunch> launches = new HashMap<>();
        launchStore.list().forEach(launch -> launches.put(launch.launchId(), launch));

        Map<TaskId, String> blockedTasks = new LinkedHashMap<>();
        List<String> resolved = new ArrayList<>();
        List<String> dropped = new ArrayList<>();
        boolean attributable = true;
        for (OwnedProcessRecovery recovery : supervisor.recoverOwnedProcesses()) {
            AgentProcessLaunch launch = launches.get(recovery.launchId());
            if (!ownerFactsAgree(recovery.owner(), launch)) {
                log.error("Owned provider process {} has conflicting marker and launch-row owners, "
                                + "so agent operations remain unavailable: marker={}, row={}",
                        recovery.launchId(),
                        recovery.owner().orElse(null), launch);
                attributable = false;
                continue;
            }
            if (recovery.outcome() != OwnedProcessRecovery.Outcome.UNVERIFIABLE) {
                log.info("Owned provider process {} recovered as {}: {}", recovery.launchId(), recovery.outcome(), recovery.detail());
                resolved.add(recovery.launchId());
                continue;
            }
            if (knownControlOnly(recovery.owner(), launch) && recovery.owner().isEmpty()) {
                // Without a marker there is no process identity left to check, so no later startup
                // could ever resolve it, and the launch never had a task worktree to protect.
                log.warn("Owned control-only provider process {} has no usable launch marker; its launch record is dropped: {}", recovery.launchId(), recovery.detail());
                dropped.add(recovery.launchId());
                continue;
            }
            if (knownControlOnly(recovery.owner(), launch)) {
                log.warn("Owned control-only provider process {} is unverifiable; its recovery evidence "
                                + "is retained without blocking task worktrees: {}",
                        recovery.launchId(), recovery.detail());
                continue;
            }
            Optional<TaskId> owner = blockableTask(recovery, launch);
            if (owner.isEmpty() && namesEndedTask(recovery, launch)) {
                // Failing a blocked task is how the user gives it up. The launch could only ever have reserved that
                // task's worktree, so it keeps its evidence for a later check without blocking every other task.
                log.warn("Owned provider process {} is unverifiable, but the task it belongs to has ended; its recovery evidence is retained: {}",
                        recovery.launchId(), recovery.detail());
                continue;
            }
            if (owner.isEmpty()) {
                log.error("Owned provider process {} owned by {} is unverifiable and belongs to no "
                                + "live task, so agent operations remain unavailable: {}",
                        recovery.launchId(), recovery.owner().orElse(null), recovery.detail());
                attributable = false;
                continue;
            }
            log.error("Owned provider process {} is unverifiable; task {} keeps its worktree: {}", recovery.launchId(), owner.orElseThrow(), recovery.detail());
            blockedTasks.putIfAbsent(owner.orElseThrow(), recovery.launchId());
        }

        // Agent CLIs run under the agent API's own supervisor, which stops what an earlier run left once an agent is built. A process it
        // could not show stopped keeps the worktree it worked in; one outside every live task's worktree can reach nothing a task is given.
        for (Path directory : lanes.unconfirmedDirectories()) {
            List<AgentTask> owners = taskStore.listLive().stream().filter(task -> worksIn(task, directory)).collect(toImmutableList());
            if (owners.isEmpty()) {
                log.warn("An agent process in {} from before the restart could not be verified stopped; no live task works there", directory);
            }
            for (AgentTask owner : owners) {
                log.error("An agent process in {} from before the restart could not be verified stopped; task {} keeps its worktree", directory, owner.id());
                blockedTasks.putIfAbsent(owner.id(), AGENT_DIRECTORY + directory);
            }
        }

        maintenance.settleAfterProcessRecovery(ImmutableMap.copyOf(blockedTasks), ImmutableSet.copyOf(resolved), attributable);
        resolved.forEach(supervisor::acknowledge);
        dropped.forEach(supervisor::acknowledge);
        return attributable;
    }

    /** The directory the task's sessions work in, when an agent process may still change it. */
    private Optional<Path> unconfirmedAgentDirectory(AgentTask task)
    {
        return lanes.unconfirmedDirectories().stream().filter(directory -> worksIn(task, directory)).findFirst();
    }

    private static boolean worksIn(AgentTask task, Path directory)
    {
        return directory.toAbsolutePath().normalize().equals(task.worktree().toAbsolutePath().normalize());
    }

    private static boolean ownerFactsAgree(Optional<ProcessOwner> markerOwner, AgentProcessLaunch launch)
    {
        return markerOwner
                .map(owner -> launch == null || owner.equals(owner(launch)))
                .orElse(true);
    }

    private static boolean knownControlOnly(Optional<ProcessOwner> markerOwner, AgentProcessLaunch launch)
    {
        return knownOwner(markerOwner, launch).filter(AgentStartupRecovery::controlOnly).isPresent();
    }

    /** The marker's owner when it survived, otherwise the durable launch row's. */
    private static Optional<ProcessOwner> knownOwner(Optional<ProcessOwner> markerOwner, AgentProcessLaunch launch)
    {
        return markerOwner.or(() -> Optional.ofNullable(launch).map(AgentStartupRecovery::owner));
    }

    private static ProcessOwner owner(AgentProcessLaunch launch)
    {
        return new ProcessOwner(launch.ownerKind(), launch.ownerId());
    }

    private static boolean controlOnly(ProcessOwner owner)
    {
        return owner.kind() == LaunchOwnerKind.CLI_PROBE
                || owner.kind() == LaunchOwnerKind.APP_SERVER && CONTROL_APP_SERVER_OWNERS.contains(owner.id());
    }

    /**
     * Resolves the one live task an unverifiable launch can be pinned to.
     *
     * <p>The owner is read from the launch marker when it survived and from the durable launch row
     * when it did not, which is the case that most needs attributing. An App Server launch names a
     * task directly; a Claude launch names a durable turn whose task is resolved here. A task that
     * is gone or already terminal cannot hold a claim; {@link #namesEndedTask} decides those.
     *
     * @param recovery what the supervisor reported
     * @param launch the durable row for that launch, when it still exists
     * @return the task to block, or empty when nothing can be
     */
    private Optional<TaskId> blockableTask(OwnedProcessRecovery recovery, AgentProcessLaunch launch)
    {
        return ownerTask(recovery, launch).flatMap(taskStore::find)
                .filter(task -> !task.state().terminal())
                .map(AgentTask::id);
    }

    /** Whether a launch names a task that still exists and has ended; a missing task is not known to have been given up. */
    private boolean namesEndedTask(OwnedProcessRecovery recovery, AgentProcessLaunch launch)
    {
        return ownerTask(recovery, launch).flatMap(taskStore::find).filter(task -> task.state().terminal()).isPresent();
    }

    private Optional<TaskId> ownerTask(OwnedProcessRecovery recovery, AgentProcessLaunch launch)
    {
        return recovery.owner().flatMap(this::ownerTask)
                .or(() -> Optional.ofNullable(launch).map(AgentStartupRecovery::owner).flatMap(this::ownerTask));
    }

    private Optional<TaskId> ownerTask(ProcessOwner owner)
    {
        return switch (owner.kind()) {
            case APP_SERVER, DISCUSSION, IDE -> parseTaskId(owner.id());
            case CLAUDE_TURN -> parseTurnTask(owner.id());
            case LOCAL_RUN -> parseRunTask(owner.id());
            case CLI_PROBE -> Optional.empty();
        };
    }

    private Optional<TaskId> parseTaskId(String ownerId)
    {
        try {
            return Optional.of(TaskId.valueOf(ownerId));
        }
        catch (IllegalArgumentException notATask) {
            // Recognized non-task App Server owners are classified before task attribution.
            // Every other malformed owner stays unattributable and therefore fails closed.
            return Optional.empty();
        }
    }

    /** A local run launch is owned by {@code <taskId>/<runId>}. */
    private Optional<TaskId> parseRunTask(String ownerId)
    {
        int separator = ownerId.indexOf('/');
        return separator < 0 ? Optional.empty() : parseTaskId(ownerId.substring(0, separator));
    }

    private Optional<TaskId> parseTurnTask(String ownerId)
    {
        try {
            return turnStore.find(TurnId.valueOf(ownerId)).map(turn -> turn.taskId());
        }
        catch (IllegalArgumentException notATurn) {
            return Optional.empty();
        }
    }

    private void drainPendingEvents(Set<TaskId> unreadableTasks)
    {
        while (true) {
            var pending = unreadableTasks.isEmpty()
                    ? outboxStore.listPending(OUTBOX_BATCH_SIZE)
                    : outboxStore.listPendingExcluding(unreadableTasks, OUTBOX_BATCH_SIZE);
            if (pending.isEmpty()) {
                return;
            }
            for (AgentEventOutboxEntry entry : pending) {
                if (unreadableTasks.contains(entry.taskId())) {
                    continue;
                }
                try {
                    eventService.drain(entry.eventId());
                }
                catch (AgentEventTooLargeException failure) {
                    // Leave this task's events in their original order for diagnosis without holding up every other task.
                    unreadableTasks.add(entry.taskId());
                    log.error("Skipping pending events for task {}: event {} exceeds the log record limit", entry.taskId(), entry.eventId());
                }
            }
        }
    }
}
