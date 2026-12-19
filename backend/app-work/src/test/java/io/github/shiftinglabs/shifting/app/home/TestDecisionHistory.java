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
package io.github.shiftinglabs.shifting.app.home;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.agent.core.AgentApproval;
import io.github.shiftinglabs.shifting.agent.core.AgentEventPayload;
import io.github.shiftinglabs.shifting.agent.core.AgentStorageException;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTurn;
import io.github.shiftinglabs.shifting.agent.core.ApprovalDecision;
import io.github.shiftinglabs.shifting.agent.core.ApprovalId;
import io.github.shiftinglabs.shifting.agent.core.ApprovalRequest;
import io.github.shiftinglabs.shifting.agent.core.RepositoryIdentity;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TurnId;
import io.github.shiftinglabs.shifting.agent.core.store.AgentApprovalStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTurnStore;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.AgentPermissionPolicy;
import io.github.shiftinglabs.shifting.agent.spi.DevelopmentQuestion;
import io.github.shiftinglabs.shifting.agent.spi.DevelopmentResultReport;
import io.github.shiftinglabs.shifting.agent.spi.ProviderAgentEventSource;
import io.github.shiftinglabs.shifting.agent.spi.ProviderApprovalRequest;
import io.github.shiftinglabs.shifting.app.agent.runtime.TaskRequests;
import io.github.shiftinglabs.shifting.app.home.DecisionHistory.Entry;
import io.github.shiftinglabs.shifting.core.discussion.TaskDiscussionStore;
import io.github.shiftinglabs.shifting.core.review.AgentReview;
import io.github.shiftinglabs.shifting.core.review.AgentReviewStore;
import io.github.shiftinglabs.shifting.core.review.ReviewMessage;
import io.github.shiftinglabs.shifting.core.review.ReviewRun;
import io.github.shiftinglabs.shifting.core.store.PullRequestTaskStore;
import org.junit.jupiter.api.Test;
import org.mockito.MockMakers;

import java.nio.file.Path;
import java.time.Instant;
import java.util.Optional;
import java.util.OptionalInt;

import static io.github.shiftinglabs.shifting.agent.core.AgentTaskFixtures.created;
import static io.github.shiftinglabs.shifting.app.review.ReviewTestData.openReview;
import static io.github.shiftinglabs.shifting.app.review.ReviewTestData.pullRequestReview;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class TestDecisionHistory
{
    private static final Instant NOW = Instant.EPOCH;
    private static final String PULL = "pr:workspace:owner/repo#42";
    private static final Optional<String> WORKSPACE = Optional.of("workspace");

    private final PullRequestTaskStore pullTasks = mock(PullRequestTaskStore.class);
    private final AgentTaskStore tasks = mock(AgentTaskStore.class);
    private final AgentTurnStore turns = mock(AgentTurnStore.class);
    private final TaskRequests requests = mock(TaskRequests.class);
    private final AgentApprovalStore approvals = mock(AgentApprovalStore.class);
    private final TaskDiscussionStore discussions = mock(TaskDiscussionStore.class);
    private final AgentReviewStore reviews = mock(AgentReviewStore.class);
    private final DecisionHistory history = new DecisionHistory(pullTasks, tasks, turns, requests, approvals, discussions, reviews);
    private final AgentTask task = created(TaskId.random(), WORKSPACE, true, "Retry uploads", AgentLaneId.CODEX_CLI, new RepositoryIdentity("owner", "repo"),
            Path.of("/tmp/retry"), AgentPermissionPolicy.AUTO, NOW);

    @Test
    void combinesTheAssignedTaskWithAllPrivateReviewMessagesAndOneAnswerPerTurn()
    {
        when(pullTasks.taskIds("workspace", "owner/repo", 42)).thenReturn(ImmutableSet.of(task.id().toString()));
        when(tasks.find(task.id())).thenReturn(Optional.of(task));
        TurnId id = TurnId.random();
        AgentTurn turn = mock(AgentTurn.class, withSettings().mockMaker(MockMakers.INLINE));
        when(turn.id()).thenReturn(id);
        when(turn.taskId()).thenReturn(task.id());
        when(turn.endedAt()).thenReturn(Optional.of(NOW.plusSeconds(3)));
        when(turns.list(task.id())).thenReturn(ImmutableList.of(turn));
        when(requests.read(task.id())).thenReturn(ImmutableList.of(
                new TaskRequests.Request(id.toString(), NOW, "Retry uploads.", Optional.of("Done.")),
                new TaskRequests.Request(id.toString(), NOW.plusSeconds(2), "Limit to three.", Optional.of("Done."))));
        ApprovalId question = ApprovalId.random();
        ProviderApprovalRequest asked = new ProviderApprovalRequest(ProviderApprovalRequest.Kind.TOOL, "Question",
                """
                {"questions":[{"question":"Keep delays?","header":"Delays","multiSelect":false,
                    "options":[{"label":"Yes","description":"Give the server time to recover."},{"label":"No"}]}]}
                """,
                ImmutableList.of(ProviderApprovalRequest.QUESTION_TOOL), ImmutableList.of(ProviderApprovalRequest.Decision.ALLOW_ONCE, ProviderApprovalRequest.Decision.DENY),
                false, new ProviderAgentEventSource(Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty()), NOW);
        AgentApproval pending = AgentApproval.pending(new ApprovalRequest(question, task.id(), id, asked, NOW));
        ApprovalDecision answer = new ApprovalDecision(question, ApprovalDecision.Decision.ALLOW, false, ImmutableMap.of("Keep delays?", "Yes"), NOW.plusSeconds(1), false);
        ApprovalId followUp = ApprovalId.random();
        AgentApproval repeated = AgentApproval.pending(new ApprovalRequest(followUp, task.id(), id, asked, NOW.plusMillis(1100)));
        ApprovalDecision denied = new ApprovalDecision(followUp, ApprovalDecision.Decision.DENY, false, NOW.plusMillis(1500), false);
        when(approvals.listResolved(task.id())).thenReturn(ImmutableList.of(pending.resolve(answer, AgentEventPayload.ApprovalOutcome.ALLOWED),
                repeated.resolve(denied, AgentEventPayload.ApprovalOutcome.DENIED)));

        AgentReview review = pullRequestReview("review", "workspace", "Owner/Repo", 42, TaskId.random().toString(), NOW);
        when(reviews.listReviews("workspace")).thenReturn(ImmutableList.of(review));
        ReviewRun run = new ReviewRun("run", review.id(), 1, ReviewRun.Scope.FULL, "main", "base", "base", "head", Optional.empty(), Optional.empty(),
                ImmutableList.of(), ImmutableList.of(), ImmutableList.of("verdict"), ReviewRun.State.ACCEPTED, Optional.empty(), Optional.empty(), ImmutableList.of(), false,
                ImmutableMap.of(), ImmutableMap.of(), ImmutableList.of(), Optional.empty(), 0, NOW, NOW.plusSeconds(4), Optional.of(NOW.plusSeconds(4)));
        when(reviews.listRuns(review.id())).thenReturn(ImmutableList.of(run));
        when(reviews.listMessages(review.id())).thenReturn(ImmutableList.of(
                new ReviewMessage("q", review.id(), Optional.empty(), ReviewMessage.Author.USER, "Safe?", 1, "run", Optional.empty(), Optional.empty(), 0,
                        NOW.plusSeconds(5), Optional.empty()),
                new ReviewMessage("a", review.id(), Optional.empty(), ReviewMessage.Author.AGENT, "Yes.", 1, "run", Optional.empty(), Optional.empty(), 0,
                        NOW.plusSeconds(6), Optional.empty())));

        Optional<String> dev = Optional.of(task.id().toString());
        Optional<String> reviewer = Optional.of(review.taskId());
        String choices = "Keep delays?\n• Yes — Give the server time to recover.\n• No";
        assertThat(history.read(PULL, WORKSPACE, ImmutableSet.of(), ImmutableSet.of())).containsExactly(
                new Entry("approval:" + question, NOW, "Question", choices, dev),
                new Entry("request:" + id + ":1", NOW, "You asked the dev agent", "Retry uploads.", dev),
                new Entry("resolved:" + question, NOW.plusSeconds(1), "You answered", "Keep delays? Yes", dev),
                new Entry("approval:" + followUp, NOW.plusMillis(1100), "Question", choices, dev),
                new Entry("resolved:" + followUp, NOW.plusMillis(1500), "Denied", choices, dev),
                new Entry("request:" + id + ":2", NOW.plusSeconds(2), "You asked the dev agent", "Limit to three.", dev),
                new Entry("finished:" + id, NOW.plusSeconds(3), "Dev agent", "Done.", dev),
                new Entry("finished:verdict", NOW.plusSeconds(4), "Review finished", "No new findings.", reviewer, Optional.of(review.id())),
                new Entry("review-message:q", NOW.plusSeconds(5), "You asked privately", "Safe?", reviewer),
                new Entry("review-message:a", NOW.plusSeconds(6), "Reviewer", "Yes.", reviewer));
    }

    @Test
    void recoversTheFullQuestionAndReportEvenIfHomeMissedTheTurnAndItsLogIsGone()
    {
        when(tasks.find(task.id())).thenReturn(Optional.of(task));
        when(requests.read(task.id())).thenThrow(new AgentStorageException("Missing log"));
        AgentTurn turn = mock(AgentTurn.class, withSettings().mockMaker(MockMakers.INLINE));
        TurnId id = TurnId.random();
        when(turn.id()).thenReturn(id);
        when(turn.taskId()).thenReturn(task.id());
        when(turn.endedAt()).thenReturn(Optional.of(NOW));
        when(turn.developmentResult()).thenReturn(Optional.of(new DevelopmentResultReport(false, Optional.of("Two clients still depend on it."),
                ImmutableList.of(), Optional.of(new DevelopmentQuestion("Keep the alias?", ImmutableList.of("Keep", "Remove"))))));
        when(turns.list(task.id())).thenReturn(ImmutableList.of(turn));

        Optional<String> dev = Optional.of(task.id().toString());
        assertThat(history.read("task:" + task.id(), WORKSPACE, ImmutableSet.of(), ImmutableSet.of())).containsExactly(
                new Entry("question:" + id, NOW, "Question", "Keep the alias?\n• Keep\n• Remove", dev),
                new Entry("report:" + id, NOW, "Agent report", "Two clients still depend on it.", dev));
    }

    @Test
    void keepsAnEarlierTaskReviewAfterTheLogAndAssignmentDisappear()
    {
        when(tasks.find(task.id())).thenReturn(Optional.of(task));
        when(requests.read(task.id())).thenThrow(new AgentStorageException("Missing log"));
        AgentReview review = openReview("review", "workspace", "owner/repo", OptionalInt.empty(), TaskId.random().toString(), Optional.of(task.id().toString()), NOW);
        when(reviews.listReviews("workspace")).thenReturn(ImmutableList.of(review));
        when(reviews.listMessages(review.id())).thenReturn(ImmutableList.of(new ReviewMessage("q", review.id(), Optional.empty(), ReviewMessage.Author.USER,
                "Is the delay long enough?", 1, "run", Optional.empty(), Optional.empty(), 0, NOW, Optional.empty())));

        Entry question = new Entry("review-message:q", NOW, "You asked privately", "Is the delay long enough?", Optional.of(review.taskId()));
        assertThat(history.read("task:" + task.id(), WORKSPACE, ImmutableSet.of(), ImmutableSet.of())).containsExactly(question);
        assertThat(history.read(PULL, WORKSPACE, ImmutableSet.of(task.id().toString()), ImmutableSet.of())).containsExactly(question);
    }

    @Test
    void restrictsPrivateHistoryToTheWorkspaceAndPullRequest()
    {
        assertThat(history.read(PULL, Optional.empty(), ImmutableSet.of(), ImmutableSet.of())).isEmpty();
        assertThat(history.read(PULL, Optional.of("other"), ImmutableSet.of(), ImmutableSet.of())).isEmpty();
        verifyNoInteractions(pullTasks, tasks, reviews);

        when(tasks.find(task.id())).thenReturn(Optional.of(task));
        when(reviews.listReviews("workspace")).thenReturn(ImmutableList.of(
                pullRequestReview("other", "other", "owner/repo", 42, TaskId.random().toString(), NOW),
                pullRequestReview("different", "workspace", "owner/repo", 43, TaskId.random().toString(), NOW)));
        assertThat(history.read(PULL, WORKSPACE, ImmutableSet.of(), ImmutableSet.of("different"))).isEmpty();
        assertThat(history.read("task:" + task.id(), Optional.of("other"), ImmutableSet.of(), ImmutableSet.of())).isEmpty();
        verify(reviews, never()).listMessages("different");
        verify(reviews, never()).listMessages("other");
        verifyNoInteractions(requests, approvals, discussions);
    }
}
