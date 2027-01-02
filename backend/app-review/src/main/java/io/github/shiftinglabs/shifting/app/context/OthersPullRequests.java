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
package io.github.shiftinglabs.shifting.app.context;

import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.TaskWorktree;
import io.github.shiftinglabs.shifting.app.workspace.TaskPullRequestOwnership;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceHostingService;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.review.AgentReview;
import io.github.shiftinglabs.shifting.core.review.AgentReviewStore;
import io.github.shiftinglabs.shifting.core.store.PullRequestStore;
import io.github.shiftinglabs.shifting.core.store.PullRequestTaskStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import org.springframework.stereotype.Component;

import java.util.Optional;

import static java.util.Objects.requireNonNull;

/** Tells when a task works on somebody else's pull request, whose files may say whatever its author wants. Reads stored rows alone. */
@Component
public class OthersPullRequests
{
    private final AgentReviewStore reviews;
    private final PullRequestTaskStore assignments;
    private final WorkspaceStore workspaces;
    private final PullRequestStore pullRequests;
    private final TaskPullRequestOwnership ownership;
    private final WorkspaceHostingService hosting;

    public OthersPullRequests(AgentReviewStore reviews, PullRequestTaskStore assignments, WorkspaceStore workspaces, PullRequestStore pullRequests,
            TaskPullRequestOwnership ownership, WorkspaceHostingService hosting)
    {
        this.reviews = requireNonNull(reviews, "reviews is null");
        this.assignments = requireNonNull(assignments, "assignments is null");
        this.workspaces = requireNonNull(workspaces, "workspaces is null");
        this.pullRequests = requireNonNull(pullRequests, "pullRequests is null");
        this.ownership = requireNonNull(ownership, "ownership is null");
        this.hosting = requireNonNull(hosting, "hosting is null");
    }

    /**
     * The pull request that the task reviews, or that began the task, the one it reviews or the one whose checkout it works in, when the user
     * did not open it.
     *
     * @throws IllegalStateException when there is one that is not stored, so nobody can tell whose it is
     */
    public Optional<PullRequest> of(AgentTask task)
    {
        Optional<AgentReview> review = reviews.findReviewByTask(task.id().toString());
        Optional<Integer> reviewed = review.flatMap(value -> value.number().stream().boxed().findFirst());
        String owner = review.flatMap(AgentReview::sourceTaskId).orElseGet(() -> task.taskWorktree().map(TaskWorktree::taskId).orElse(task.id()).toString());
        Optional<Integer> number = reviewed.or(() -> assignments.findByTaskId(owner).map(assigned -> {
            // A fork and its upstream use the same numbers.
            if (!ownership.names(assigned.workspaceId(), assigned.repo())) {
                throw unknown();
            }
            return assigned.number();
        }));
        return number.map(known -> {
            String workspaceId = task.workspaceId().orElseThrow();
            return workspaces.findHostingRepositoryId(workspaceId).flatMap(repository -> pullRequests.findByHostingRepository(repository, known))
                    .orElseThrow(OthersPullRequests::unknown);
        }).filter(pr -> !pr.mine(hosting.viewerLogin(task.workspaceId().orElseThrow())));
    }

    private static IllegalStateException unknown()
    {
        return new IllegalStateException("The pull request of this task is not stored, so whose it is stays open");
    }
}
