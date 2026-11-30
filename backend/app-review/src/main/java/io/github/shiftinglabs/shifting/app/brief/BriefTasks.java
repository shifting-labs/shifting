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
package io.github.shiftinglabs.shifting.app.brief;

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.agent.core.AgentConflictException;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskService;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTurnStore;
import io.github.shiftinglabs.shifting.app.agent.runtime.TaskRequests;
import io.github.shiftinglabs.shifting.app.review.ReviewCodeService;
import io.github.shiftinglabs.shifting.app.review.TaskCodeHost;
import io.github.shiftinglabs.shifting.app.workspace.TaskPullRequestOwnership;
import io.github.shiftinglabs.shifting.core.review.AgentReview;
import io.github.shiftinglabs.shifting.core.review.AgentReviewStore;
import io.github.shiftinglabs.shifting.core.review.LocalRun;
import io.github.shiftinglabs.shifting.core.review.LocalRunStore;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Optional;

import static java.util.Objects.requireNonNull;

/** Reads what a brief's writer is told about a development task: what the user asked of it, its working copy, and what was run there. */
@Component
class BriefTasks
{
    private static final int RUNS = 20;

    private final AgentTaskService tasks;
    private final AgentTurnStore turns;
    private final TaskRequests requests;
    private final ReviewCodeService code;
    private final LocalRunStore runs;
    private final AgentReviewStore reviews;
    private final TaskPullRequestOwnership ownership;

    BriefTasks(AgentTaskService tasks, AgentTurnStore turns, TaskRequests requests, ReviewCodeService code, LocalRunStore runs, AgentReviewStore reviews,
            TaskPullRequestOwnership ownership)
    {
        this.tasks = requireNonNull(tasks, "tasks is null");
        this.turns = requireNonNull(turns, "turns is null");
        this.requests = requireNonNull(requests, "requests is null");
        this.code = requireNonNull(code, "code is null");
        this.runs = requireNonNull(runs, "runs is null");
        this.reviews = requireNonNull(reviews, "reviews is null");
        this.ownership = requireNonNull(ownership, "ownership is null");
    }

    /**
     * A task's work as its brief tells it.
     *
     * @param repository the repository the work is for, such as "owner/repo"
     * @param working whether the agent is on a turn now
     * @param requests the user's messages, oldest first; none once the task's log is no longer kept
     * @param changes the working copy against the task's base; empty where a pull request's own changes are told instead
     * @param runs what was run in the working copy, newest first
     */
    record Work(AgentTask task, String repository, boolean working, List<TaskRequests.Request> requests, Optional<ReviewCodeService.Changes> changes, List<LocalRun> runs)
    {
        Work
        {
            requireNonNull(task, "task is null");
            requireNonNull(repository, "repository is null");
            requests = ImmutableList.copyOf(requests);
            requireNonNull(changes, "changes is null");
            runs = ImmutableList.copyOf(runs);
        }
    }

    /** The workspace's development task; a task of another workspace is not found. */
    AgentTask task(String workspaceId, String taskId)
    {
        return tasks.getInteractive(workspaceId, TaskId.valueOf(taskId));
    }

    /** Whether the pull request is this task's: assigned to it, or on its branch. A task whose branches can no longer be read owns none. */
    boolean owns(AgentTask task, String repository, int number)
    {
        try {
            return ownership.owns(task, repository, number, false);
        }
        catch (AgentConflictException unreadable) {
            return false;
        }
    }

    /**
     * Reads the task's work.
     *
     * @param withChanges whether to read the working copy; the read fails with the reason once the task's worktree was removed
     */
    Work read(String workspaceId, AgentTask task, boolean withChanges)
    {
        String taskId = task.id().toString();
        Optional<ReviewCodeService.Changes> changes = withChanges
                ? Optional.of(code.changes(new TaskCodeHost(workspaceId, taskId), ReviewCodeService.ChangeScope.ALL, Optional.empty(), Optional.empty(), Optional.empty()))
                : Optional.empty();
        return new Work(task, ownership.repository(workspaceId).fullName(), turns.findActive(task.id()).isPresent(), requests.read(task.id()), changes,
                runs.listByTask(taskId, RUNS));
    }

    /** The newest review of the task's own changes. */
    Optional<AgentReview> review(String workspaceId, AgentTask task)
    {
        return reviews.listReviews(workspaceId).stream().filter(review -> review.sourceTaskId().equals(Optional.of(task.id().toString()))).findFirst();
    }
}
