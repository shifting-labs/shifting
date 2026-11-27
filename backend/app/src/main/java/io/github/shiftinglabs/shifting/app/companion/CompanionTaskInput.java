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
package io.github.shiftinglabs.shifting.app.companion;

import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.core.review.AgentReview;
import io.github.shiftinglabs.shifting.core.review.AgentReviewStore;

import java.util.Optional;

/** Display eligibility only; the turn service still checks readiness and ownership at admission. */
final class CompanionTaskInput
{
    private CompanionTaskInput() {}

    /** The open review that owns a non-interactive task; like the Reviewer composer, the phone writes to it through the review. */
    static Optional<AgentReview> openReview(AgentReviewStore reviews, AgentTask task)
    {
        return task.interactive() ? Optional.empty() : reviews.findReviewByTask(task.id().toString()).filter(review -> review.state() == AgentReview.State.OPEN);
    }

    static String availability(AgentTask task, boolean openReview, boolean active, boolean queued)
    {
        if (task.state().terminal()) {
            return "terminal";
        }
        if (!task.interactive() && !openReview) {
            return "nonInteractive";
        }
        if (active) {
            return "running";
        }
        if (task.developmentContinuationUnfinished()) {
            return "automation";
        }
        if (task.worktreeMutationClaim().isPresent()) {
            return "worktreeBusy";
        }
        if (queued) {
            return "queued";
        }
        return "available";
    }
}
