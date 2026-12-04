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
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.review.AgentReview;
import io.github.shiftinglabs.shifting.core.review.AgentReviewStore;
import io.github.shiftinglabs.shifting.core.store.PullRequestStore;
import org.junit.jupiter.api.Test;
import org.mockito.MockMakers;

import java.util.Optional;
import java.util.OptionalInt;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class TestFindingDeveloperService
{
    private final AgentReviewStore reviews = mock(AgentReviewStore.class);
    private final ReviewFindingService findings = mock(ReviewFindingService.class);
    private final PullRequestStore pullRequests = mock(PullRequestStore.class);
    private final WorkspaceHostingService hosting = mock(WorkspaceHostingService.class);
    private final PullRequestTaskService tasks = mock(PullRequestTaskService.class);
    private final AgentReview review = mock(AgentReview.class, withSettings().mockMaker(MockMakers.INLINE));
    private final PullRequest row = mock(PullRequest.class, withSettings().mockMaker(MockMakers.INLINE));
    private final FindingDeveloperService service = new FindingDeveloperService(reviews, findings, pullRequests, hosting, tasks);

    @Test
    void asksOnlyTheDeveloperOfTheUsersOwnPullRequest()
    {
        when(reviews.requireReview("review-1")).thenReturn(review);
        when(review.workspaceId()).thenReturn("w1");
        when(review.repo()).thenReturn("owner/repo");
        when(review.number()).thenReturn(OptionalInt.of(7));
        when(pullRequests.findIdByRepoAndNumber("owner/repo", 7)).thenReturn(Optional.of(5L));
        when(pullRequests.findById(5)).thenReturn(Optional.of(row));
        when(hosting.viewerLogin("w1")).thenReturn(Optional.of("viewer"));

        // Someone else's, one that isn't stored, and a review without one never make a task.
        when(row.mine(Optional.of("viewer"))).thenReturn(false);
        assertThatThrownBy(() -> service.ask("review-1", "finding-1", 1, "Is it real?", "k1")).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("on someone else's, ask the reviewer");
        when(pullRequests.findById(5)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.ask("review-1", "finding-1", 1, "Is it real?", "k1")).isInstanceOf(IllegalArgumentException.class);
        when(review.number()).thenReturn(OptionalInt.empty());
        assertThatThrownBy(() -> service.ask("review-1", "finding-1", 1, "Is it real?", "k1")).isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(tasks, findings);

        when(review.number()).thenReturn(OptionalInt.of(7));
        when(pullRequests.findById(5)).thenReturn(Optional.of(row));
        when(row.mine(Optional.of("viewer"))).thenReturn(true);
        AgentTask task = mock(AgentTask.class, withSettings().mockMaker(MockMakers.INLINE));
        when(tasks.assign("w1", "owner/repo", 7, false)).thenReturn(task);
        service.ask("review-1", "finding-1", 1, "Is it real?", "k1");
        verify(findings).askDeveloper("review-1", "finding-1", 1, "Is it real?", "k1", task);
    }
}
