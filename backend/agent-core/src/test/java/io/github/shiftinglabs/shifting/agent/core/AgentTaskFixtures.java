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
package io.github.shiftinglabs.shifting.agent.core;

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.agent.core.TaskToolCatalog.TaskToolCatalogBuilder;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.AgentPermissionPolicy;

import java.nio.file.Path;
import java.time.Instant;
import java.util.Optional;

public final class AgentTaskFixtures
{
    private AgentTaskFixtures() {}

    /** A catalog whose bridges find nothing; a test sets the ones it uses. */
    public static TaskToolCatalogBuilder toolCatalog()
    {
        return TaskToolCatalog.builder().reviews(_ -> Optional.empty()).issueContexts(_ -> Optional.empty()).pullRequestContexts(_ -> Optional.empty())
                .pullRequestLookups(_ -> Optional.empty()).workItems(_ -> Optional.empty()).pullRequestChecks(_ -> Optional.empty()).ciMemory((taskId, query) -> "")
                .localReviews(_ -> Optional.empty()).memories(_ -> Optional.empty()).relatedWork(_ -> Optional.empty()).pullRequestReplacements(_ -> Optional.empty())
                .taskJira(_ -> Optional.empty()).taskMail(_ -> Optional.empty()).taskPublications(_ -> Optional.empty()).pullRequestEdits(_ -> Optional.empty())
                .developments(_ -> Optional.empty()).mcpServers(_ -> ImmutableList.of())
                .draftPullRequests((taskId, title, body) -> {
                    throw new IllegalStateException("Draft pull request publication is unavailable");
                });
    }

    public static AgentTask created(
            TaskId id,
            Optional<String> workspaceId,
            boolean interactive,
            String title,
            AgentLaneId laneId,
            RepositoryIdentity repository,
            Path worktree,
            AgentTaskDefaults defaults,
            Instant now)
    {
        return new AgentTask(
                id,
                workspaceId,
                interactive,
                Optional.empty(),
                title,
                TitleSource.USER,
                laneId,
                repository,
                worktree,
                Optional.empty(),
                defaults,
                TaskState.OPEN,
                Optional.empty(),
                0,
                now,
                now,
                Optional.empty(),
                Optional.empty(),
                Optional.empty(),
                AgentMetrics.empty(),
                Optional.empty(),
                Optional.empty(),
                CleanupState.RETAINED,
                Optional.empty(),
                Optional.empty(),
                Optional.empty(),
                false,
                false);
    }

    public static AgentTask created(
            TaskId id,
            boolean interactive,
            String title,
            TitleSource titleSource,
            AgentLaneId laneId,
            TaskWorktree taskWorktree,
            AgentTaskDefaults defaults,
            Instant now)
    {
        return AgentTask.created(id, interactive, Optional.empty(), title, titleSource, laneId, taskWorktree, defaults, now);
    }

    public static AgentTask created(
            TaskId id,
            Optional<String> workspaceId,
            boolean interactive,
            String title,
            AgentLaneId laneId,
            RepositoryIdentity repository,
            Path worktree,
            AgentPermissionPolicy permissionPolicy,
            Instant now)
    {
        return created(id, workspaceId, interactive, title, laneId, repository, worktree, AgentTaskDefaults.forPermission(permissionPolicy), now);
    }
}
