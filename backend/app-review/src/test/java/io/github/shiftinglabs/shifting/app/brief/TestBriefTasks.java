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
import io.github.shiftinglabs.shifting.agent.core.AgentTaskDefaults;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskService;
import io.github.shiftinglabs.shifting.agent.core.RepositoryIdentity;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTurnStore;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.AgentPermissionPolicy;
import io.github.shiftinglabs.shifting.app.agent.runtime.TaskRequests;
import io.github.shiftinglabs.shifting.app.review.ReviewCodeService;
import io.github.shiftinglabs.shifting.app.review.TaskCodeHost;
import io.github.shiftinglabs.shifting.app.workspace.TaskPullRequestOwnership;
import io.github.shiftinglabs.shifting.core.domain.RepoRef;
import io.github.shiftinglabs.shifting.core.review.AgentReview;
import io.github.shiftinglabs.shifting.core.review.AgentReviewStore;
import io.github.shiftinglabs.shifting.core.review.LocalRunStore;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.time.Instant;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;

import static io.github.shiftinglabs.shifting.agent.core.AgentTaskFixtures.created;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TestBriefTasks
{
    private static final Instant NOW = Instant.parse("2026-11-29T10:00:00Z");
    private static final String HEAD = "3f2a91c0aa".repeat(4);
    private static final AgentTask TASK = created(TaskId.random(), Optional.of("ws1"), true, "Retry failed uploads", new AgentLaneId("claude"),
            new RepositoryIdentity("owner", "repo"), Path.of("/tmp/brief-task"), AgentTaskDefaults.forPermission(AgentPermissionPolicy.AUTO), NOW);

    private final ReviewCodeService code = mock(ReviewCodeService.class);
    private final AgentReviewStore reviews = mock(AgentReviewStore.class);
    private final TaskPullRequestOwnership ownership = mock(TaskPullRequestOwnership.class);
    private final BriefTasks tasks = new BriefTasks(mock(AgentTaskService.class), mock(AgentTurnStore.class), mock(TaskRequests.class), code, mock(LocalRunStore.class), reviews,
            ownership);

    @Test
    void readsTheWorkingCopyOnlyWhereNoPullRequestTellsTheChanges()
    {
        ReviewCodeService.Changes changes = new ReviewCodeService.Changes("retry-uploads", HEAD, HEAD, "main", ReviewCodeService.ChangeScope.ALL, Optional.empty(),
                Optional.empty(), ImmutableList.of(), ImmutableList.of(), ImmutableList.of(), ImmutableList.of(), ImmutableList.of(), false);
        when(ownership.repository("ws1")).thenReturn(new RepoRef("owner", "repo"));
        when(code.changes(new TaskCodeHost("ws1", TASK.id().toString()), ReviewCodeService.ChangeScope.ALL, Optional.empty(), Optional.empty(), Optional.empty()))
                .thenReturn(changes);

        BriefTasks.Work alone = tasks.read("ws1", TASK, true);

        assertThat(alone.changes()).contains(changes);
        assertThat(alone.repository()).isEqualTo("owner/repo");
        assertThat(alone.working()).isFalse();
        assertThat(tasks.read("ws1", TASK, false).changes()).isEmpty();
        verify(code).changes(any(), any(), any(), any(), any());
    }

    @Test
    void findsTheTasksOwnReviewAndOwnsNoPullRequestOnceItsBranchesCannotBeRead()
    {
        AgentReview own = review("review-2", Optional.of(TASK.id().toString()));
        when(reviews.listReviews("ws1")).thenReturn(ImmutableList.of(review("review-1", Optional.of("another-task")), review("review-0", Optional.empty()), own));

        assertThat(tasks.review("ws1", TASK)).contains(own);

        when(ownership.owns(TASK, "owner/repo", 128, false)).thenReturn(true);
        when(ownership.owns(TASK, "owner/repo", 129, false)).thenThrow(new AgentConflictException("Task worktree is unavailable"));

        assertThat(tasks.owns(TASK, "owner/repo", 128)).isTrue();
        assertThat(tasks.owns(TASK, "owner/repo", 129)).isFalse();
    }

    private static AgentReview review(String id, Optional<String> sourceTaskId)
    {
        // A review is of a development task's changes, or of a pull request.
        return new AgentReview(id, "ws1", "owner/repo", sourceTaskId.isPresent() ? OptionalInt.empty() : OptionalInt.of(128),
                sourceTaskId.isPresent() ? OptionalLong.empty() : OptionalLong.of(12), "reviewer-" + id, sourceTaskId, AgentReview.State.OPEN, false, Optional.empty(),
                Optional.of(HEAD), Optional.empty(), 0, NOW, NOW, Optional.empty(), Optional.empty());
    }
}
