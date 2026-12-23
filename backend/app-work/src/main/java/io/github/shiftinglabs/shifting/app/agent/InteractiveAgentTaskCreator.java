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
package io.github.shiftinglabs.shifting.app.agent;

import com.google.common.hash.Hasher;
import com.google.common.hash.Hashing;
import com.google.common.primitives.Ints;
import com.google.common.util.concurrent.Striped;
import io.github.shiftinglabs.shifting.agent.core.AgentConflictException;
import io.github.shiftinglabs.shifting.agent.core.AgentStorageException;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskDefaults;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskNotFoundException;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskService;
import io.github.shiftinglabs.shifting.agent.core.AgentTurnService;
import io.github.shiftinglabs.shifting.agent.core.CreateInteractiveAgentTaskCommand;
import io.github.shiftinglabs.shifting.agent.core.DevelopmentAutomation;
import io.github.shiftinglabs.shifting.agent.core.ProvisionWorktreeCommand;
import io.github.shiftinglabs.shifting.agent.core.RepositoryIdentity;
import io.github.shiftinglabs.shifting.agent.core.SendTiming;
import io.github.shiftinglabs.shifting.agent.core.TaskBranches;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.AgentUnavailableException;
import io.github.shiftinglabs.shifting.app.agent.AgentTaskStartupProgress.Phase;
import io.github.shiftinglabs.shifting.app.agent.runtime.LaneAgents;
import io.github.shiftinglabs.shifting.app.git.command.GitCommandRunner;
import io.github.shiftinglabs.shifting.app.git.command.GitCommandRunner.Result;
import io.github.shiftinglabs.shifting.app.mcp.McpServerRegistry;
import io.github.shiftinglabs.shifting.app.service.settings.AppSettingsService;
import io.github.shiftinglabs.shifting.app.service.settings.ModelSettingsService;
import io.github.shiftinglabs.shifting.app.workspace.ManagedWorktreeService;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceHostingService;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceOperationLocks;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceProvisioningService;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceRepositoryContext;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceRepositoryService;
import io.github.shiftinglabs.shifting.core.domain.HostedIssueSource;
import io.github.shiftinglabs.shifting.core.domain.JiraIssueSource;
import io.github.shiftinglabs.shifting.core.store.PullRequestStore;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.concurrent.locks.Lock;
import java.util.function.Consumer;

import static com.google.common.base.Preconditions.checkArgument;
import static io.github.shiftinglabs.shifting.app.agent.runtime.WorkflowAgentTasks.repositoryIdentity;
import static io.github.shiftinglabs.shifting.app.agent.runtime.WorkflowAgentTasks.requireReady;
import static io.github.shiftinglabs.shifting.app.utils.Locks.withLock;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkText;
import static io.github.shiftinglabs.shifting.core.domain.Checks.isSha;
import static java.util.Objects.requireNonNull;

/** Resolves trusted workspace Git facts before core creates an interactive task. */
@Component
public final class InteractiveAgentTaskCreator
{
    private final AgentTaskService tasks;
    private final AgentTurnService turns;
    private final LaneAgents lanes;
    private final ModelSettingsService models;
    private final McpServerRegistry mcpServers;
    private final AppSettingsService settings;
    private final WorkspaceRepositoryService repositories;
    private final WorkspaceProvisioningService provisioning;
    private final ManagedWorktreeService worktrees;
    private final GitCommandRunner git;
    private final AgentTaskStartupProgress progress;
    private final PullRequestStore pullRequests;
    private final WorkspaceHostingService hosting;
    private final Striped<Lock> creationLocks = Striped.lock(64);

    public InteractiveAgentTaskCreator(
            AgentTaskService tasks,
            AgentTurnService turns,
            LaneAgents lanes,
            ModelSettingsService models,
            McpServerRegistry mcpServers,
            WorkspaceRepositoryService repositories,
            WorkspaceProvisioningService provisioning,
            ManagedWorktreeService worktrees,
            GitCommandRunner git,
            AppSettingsService settings,
            AgentTaskStartupProgress progress,
            PullRequestStore pullRequests,
            WorkspaceHostingService hosting)
    {
        this.tasks = requireNonNull(tasks, "tasks is null");
        this.turns = requireNonNull(turns, "turns is null");
        this.lanes = requireNonNull(lanes, "lanes is null");
        this.mcpServers = requireNonNull(mcpServers, "mcpServers is null");
        this.models = requireNonNull(models, "models is null");
        this.repositories = requireNonNull(repositories, "repositories is null");
        this.provisioning = requireNonNull(provisioning, "provisioning is null");
        this.worktrees = requireNonNull(worktrees, "worktrees is null");
        this.git = requireNonNull(git, "git is null");
        this.settings = requireNonNull(settings, "settings is null");
        this.progress = requireNonNull(progress, "progress is null");
        this.pullRequests = requireNonNull(pullRequests, "pullRequests is null");
        this.hosting = requireNonNull(hosting, "hosting is null");
    }

    public AgentTask create(
            TaskId taskId,
            String workspaceId,
            String message,
            AgentLaneId laneId,
            AgentTaskDefaults defaults,
            String idempotencyKey,
            Optional<String> attachmentDigest,
            Optional<DevelopmentAutomation> initialAutomation,
            Optional<HostedIssueSource> issueSource,
            Optional<JiraIssueSource> jiraSource,
            Optional<Consumer<AgentTask>> persistTask)
    {
        return create(taskId, workspaceId, message, laneId, defaults, idempotencyKey, attachmentDigest, initialAutomation, issueSource, jiraSource, persistTask, Optional.empty());
    }

    public AgentTask createRelated(TaskId taskId, String workspaceId, String message, AgentLaneId laneId, AgentTaskDefaults defaults,
            String idempotencyKey, Optional<String> startCommit)
    {
        startCommit.ifPresent(value -> checkArgument(isSha(value), "Investigation requires a full commit SHA"));
        try {
            return create(taskId, workspaceId, message, laneId, defaults, idempotencyKey, Optional.empty(), defaults.developmentAutomation(),
                    Optional.empty(), Optional.empty(), Optional.empty(), startCommit);
        }
        finally {
            progress.clear(taskId);
        }
    }

    private AgentTask create(TaskId taskId, String workspaceId, String message, AgentLaneId laneId, AgentTaskDefaults defaults,
            String idempotencyKey, Optional<String> attachmentDigest, Optional<DevelopmentAutomation> initialAutomation,
            Optional<HostedIssueSource> issueSource, Optional<JiraIssueSource> jiraSource, Optional<Consumer<AgentTask>> persistTask, Optional<String> startCommit)
    {
        requireNonNull(taskId, "taskId is null");
        requireNonNull(persistTask, "persistTask is null");
        requireNonNull(issueSource, "issueSource is null");
        requireNonNull(jiraSource, "jiraSource is null");
        checkArgument(issueSource.isEmpty() || jiraSource.isEmpty(), "Choose only one issue source");
        requireNonNull(initialAutomation, "initialAutomation is null");
        requireNonNull(attachmentDigest, "attachmentDigest is null");
        Lock lock = creationLocks.get(taskId);
        SendTiming.mark("task.creation_lock.wait", taskId, "-");
        return withLock(lock, () -> {
            SendTiming.mark("task.creation_lock.acquired", taskId, "-");
            checkText(workspaceId, "workspaceId");
            lanes.checkWorkspaceAccess(laneId, Optional.of(workspaceId));
            checkText(message, "message");
            requireNonNull(laneId, "laneId is null");
            requireNonNull(defaults, "defaults is null");
            checkText(idempotencyKey, "idempotencyKey");
            String baseFingerprint = fingerprint(workspaceId, message, laneId, defaults, idempotencyKey, attachmentDigest, initialAutomation,
                    issueSource.map(source -> source.host() + ":" + source.issueId()).or(() -> jiraSource.map(source -> "jira:" + source.identity())));
            String fingerprint = startCommit
                    .map(commit -> Hashing.sha256().hashString(baseFingerprint + ":commit=" + commit, StandardCharsets.UTF_8).toString()).orElse(baseFingerprint);
            Optional<AgentTask> replay = interactiveTask(workspaceId, taskId);
            if (replay.isPresent()) {
                AgentTask task = requireReplay(replay.orElseThrow(), fingerprint);
                if (turns.findTurnByIdempotencyKey(taskId, idempotencyKey).isEmpty()) {
                    requireReady(lanes, laneId, defaults.model());
                }
                return task;
            }
            mcpServers.checkSelection(workspaceId, defaults.mcpServerIds());
            DevelopmentAutomation automation = defaults.developmentAutomation().orElseGet(settings::developmentAutomation);
            settings.validateDevelopmentAutomation(automation);
            initialAutomation.ifPresent(settings::validateDevelopmentAutomation);
            progress.record(taskId, Phase.PROVIDER);
            SendTiming.mark("task.readiness.begin", taskId, "-");
            requireReady(lanes, laneId, defaults.model());
            models.validateSelection(
                    laneId.value(),
                    defaults.model().orElseThrow(() -> new IllegalArgumentException("model must not be blank")),
                    defaults.effort(),
                    defaults.serviceTier());
            SendTiming.mark("task.readiness.end", taskId, "-");
            progress.checkNotStopped(taskId);
            progress.record(taskId, Phase.REPOSITORY);
            SendTiming.mark("task.repository.begin", taskId, "-");
            if (!provisioning.synchronizeCode(workspaceId).successful()) {
                throw new AgentUnavailableException("Cannot start task: workspace repository synchronization failed. Check repository access and connectivity, then retry.");
            }
            WorkspaceRepositoryContext workspace = repositories.requireReadyRepository(workspaceId);
            String startRef = startCommit.orElse("refs/remotes/" + workspace.sourceRemote() + "/" + workspace.defaultBranch()) + "^{commit}";
            Result head = git.run(workspace.repository(), "rev-parse", "--verify", startRef);
            if (!head.successful() || head.truncated() || head.output().isBlank() || startCommit.filter(commit -> !commit.equals(head.output().strip())).isPresent()) {
                throw new AgentStorageException("Cannot resolve the workspace start commit");
            }
            SendTiming.mark("task.repository.end", taskId, "-");
            progress.record(taskId, Phase.WORKTREE);
            Lock workspaceLock = WorkspaceOperationLocks.get(workspaceId);
            SendTiming.mark("task.workspace_lock.wait", taskId, "-");
            return withLock(workspaceLock, () -> {
                SendTiming.mark("task.workspace_lock.acquired", taskId, "-");
                progress.checkNotStopped(taskId);
                String login = hosting.viewerLogin(workspaceId).orElseThrow(() -> new AgentUnavailableException("Select a hosting account for this workspace"));
                RepositoryIdentity repository = repositoryIdentity(workspace.selectedRepository());
                String commit = head.output().strip();
                try {
                    String branch = initialBranch(workspace, new ProvisionWorktreeCommand(taskId, workspaceId, repository, commit,
                            TaskBranches.generate(taskId, login, message)));
                    CreateInteractiveAgentTaskCommand command = new CreateInteractiveAgentTaskCommand(
                            taskId,
                            workspace.workspaceId(),
                            laneId,
                            repository,
                            commit,
                            branch,
                            message,
                            defaults.withDevelopmentAutomation(automation),
                            fingerprint,
                            Optional.empty(),
                            true);
                    return persistTask.map(writer -> tasks.createInteractive(command, writer)).orElseGet(() -> tasks.createInteractive(command));
                }
                catch (AgentConflictException conflict) {
                    return interactiveTask(workspaceId, taskId)
                            .map(task -> requireReplay(task, fingerprint))
                            .orElseThrow(() -> conflict);
                }
            });
        });
    }

    private String initialBranch(WorkspaceRepositoryContext workspace, ProvisionWorktreeCommand worktree)
    {
        String branch = worktree.generatedBranch();
        String alternate = branch + "-" + worktree.taskId().toString().substring(0, 8);
        Optional<String> prepared = worktrees.preparedBranch(worktree);
        if (prepared.isPresent()) {
            String current = prepared.orElseThrow();
            if (!current.equals(branch) && !current.equals(alternate)) {
                throw new AgentConflictException("The prepared task worktree is on an unexpected branch. Inspect the working copy before retrying.");
            }
            return current;
        }
        Result existing = git.run(workspace.repository(), "for-each-ref", "--format=%(refname)",
                "refs/heads/" + branch, "refs/remotes/origin/" + branch, "refs/remotes/upstream/" + branch);
        if (!existing.successful() || existing.truncated()) {
            throw new AgentStorageException("Cannot check the generated task branch");
        }
        Optional<Long> repositoryId = hosting.cachedRepositoryId(workspace.workspaceId());
        boolean published = !(repositoryId.isPresent()
                ? pullRequests.findByHostingHeadRef(repositoryId.orElseThrow(), branch)
                : pullRequests.findByHeadRef(workspace.monitoredRepository().fullName(), branch)).isEmpty();
        return !existing.output().isBlank() || published ? alternate : branch;
    }

    private Optional<AgentTask> interactiveTask(String workspaceId, TaskId taskId)
    {
        try {
            return Optional.of(tasks.getInteractive(workspaceId, taskId));
        }
        catch (AgentTaskNotFoundException ignored) {
            return Optional.empty();
        }
    }

    private static AgentTask requireReplay(AgentTask task, String fingerprint)
    {
        if (!task.creationFingerprint().equals(Optional.of(fingerprint))) {
            throw new AgentConflictException("Task creation request changed: " + task.id());
        }
        return task;
    }

    static String fingerprint(
            String workspaceId,
            String message,
            AgentLaneId laneId,
            AgentTaskDefaults defaults,
            String idempotencyKey,
            Optional<String> attachmentDigest,
            Optional<DevelopmentAutomation> initialAutomation,
            Optional<String> issueIdentity)
    {
        Hasher digest = Hashing.sha256().newHasher();
        add(digest, workspaceId);
        add(digest, message);
        add(digest, laneId.value());
        add(digest, defaults.model().orElse(""));
        add(digest, defaults.effort().orElse(""));
        defaults.serviceTier().ifPresent(value -> add(digest, "serviceTier=" + value));
        add(digest, defaults.permissionPolicy().name());
        defaults.developmentAutomation().ifPresent(value -> add(digest, "defaults.automation=" + value));
        initialAutomation.ifPresent(value -> add(digest, "initial.automation=" + value));
        issueIdentity.ifPresent(value -> add(digest, "issueSource=" + value));
        defaults.mcpServerIds().forEach(id -> add(digest, "mcpServer=" + id));
        add(digest, idempotencyKey);
        attachmentDigest.ifPresent(value -> add(digest, value));
        return digest.hash().toString();
    }

    private static void add(Hasher digest, String value)
    {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        // Big-endian length prefix: persisted fingerprints depend on this exact layout.
        digest.putBytes(Ints.toByteArray(bytes.length)).putBytes(bytes);
    }
}
