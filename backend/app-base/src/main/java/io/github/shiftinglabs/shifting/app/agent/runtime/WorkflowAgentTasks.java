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

import io.github.shiftinglabs.shifting.agent.core.AgentConflictException;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskNotFoundException;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskService;
import io.github.shiftinglabs.shifting.agent.core.RepositoryIdentity;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.AgentProviderStatus;
import io.github.shiftinglabs.shifting.agent.spi.AgentProviderUnavailableException;
import io.github.shiftinglabs.shifting.agent.spi.AgentUnavailableException;
import io.github.shiftinglabs.shifting.core.domain.RepoRef;

import java.util.Optional;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Provisioning steps shared by the durable workflows that own an agent task.
 *
 * <p>Each workflow keeps its own task validation, because the facts a run
 * freezes about its worktree differ. Only the steps that are identical live
 * here, parameterized by the workflow's own conflict exception.
 */
public final class WorkflowAgentTasks
{
    private WorkflowAgentTasks() {}

    /**
     * Creates the task, tolerating a concurrent creator that won the race.
     *
     * <p>A conflict is only survivable if the task now exists; otherwise the
     * conflict describes a real problem and is rethrown.
     */
    public static AgentTask createOrGet(AgentTaskService tasks, TaskId taskId, Supplier<AgentTask> create)
    {
        try {
            return create.get();
        }
        catch (AgentConflictException conflict) {
            try {
                return tasks.get(taskId);
            }
            catch (AgentTaskNotFoundException missing) {
                throw conflict;
            }
        }
    }

    public static RepositoryIdentity repositoryIdentity(RepoRef repository)
    {
        return new RepositoryIdentity(repository.owner(), repository.repo());
    }

    /** Rejects provisioning against a repository the workspace no longer selects. */
    public static void requireSelectedRepository(RepositoryIdentity selectedRepository, RepositoryIdentity expectedRepository, Function<String, RuntimeException> conflict)
    {
        if (!selectedRepository.equals(expectedRepository)) {
            throw conflict.apply("Workspace repository selection changed before task provisioning");
        }
    }

    /**
     * Requires a lane that is available now; a DeepSeek key must also list {@code model}.
     *
     * @throws AgentUnavailableException when the lane is unknown, disabled, or its account or key was removed
     */
    public static void requireReady(LaneAgents lanes, AgentLaneId laneId, Optional<String> model)
    {
        AgentProviderStatus status = lanes.status(laneId, model);
        if (!status.available()) {
            throw new AgentProviderUnavailableException(status);
        }
    }

    public static void requireReady(LaneAgents lanes, AgentLaneId laneId)
    {
        requireReady(lanes, laneId, Optional.empty());
    }
}
