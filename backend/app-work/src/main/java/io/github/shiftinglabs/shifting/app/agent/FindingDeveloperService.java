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

import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.app.review.ReviewFindingService;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceHostingService;
import io.github.shiftinglabs.shifting.core.review.AgentReview;
import io.github.shiftinglabs.shifting.core.review.AgentReviewStore;
import io.github.shiftinglabs.shifting.core.store.PullRequestStore;
import org.springframework.stereotype.Service;

import static com.google.common.base.Preconditions.checkArgument;
import static java.util.Objects.requireNonNull;

/** Asks the development agent of the user's own pull request about a private comment of its review. */
@Service
public class FindingDeveloperService
{
    private final AgentReviewStore reviews;
    private final ReviewFindingService findings;
    private final PullRequestStore pullRequests;
    private final WorkspaceHostingService hosting;
    private final PullRequestTaskService tasks;

    public FindingDeveloperService(AgentReviewStore reviews, ReviewFindingService findings, PullRequestStore pullRequests, WorkspaceHostingService hosting,
            PullRequestTaskService tasks)
    {
        this.reviews = requireNonNull(reviews, "reviews is null");
        this.findings = requireNonNull(findings, "findings is null");
        this.pullRequests = requireNonNull(pullRequests, "pullRequests is null");
        this.hosting = requireNonNull(hosting, "hosting is null");
        this.tasks = requireNonNull(tasks, "tasks is null");
    }

    /**
     * The question joins the comment's discussion, and the agent answers there. It goes to the pull request's open task, or makes one.
     *
     * @throws IllegalArgumentException on someone else's pull request, or without one
     */
    public void ask(String reviewId, String findingId, int targetRevision, String message, String idempotencyKey)
    {
        AgentReview review = reviews.requireReview(reviewId);
        checkArgument(review.number().isPresent(), "This review has no pull request");
        int number = review.number().getAsInt();
        checkArgument(pullRequests.findIdByRepoAndNumber(review.repo(), number).flatMap(pullRequests::findById)
                .filter(row -> row.mine(hosting.viewerLogin(review.workspaceId()))).isPresent(),
                "The dev agent works on your own pull requests; on someone else's, ask the reviewer");
        AgentTask task = tasks.assign(review.workspaceId(), review.repo(), number, false);
        findings.askDeveloper(reviewId, findingId, targetRevision, message, idempotencyKey, task);
    }
}
