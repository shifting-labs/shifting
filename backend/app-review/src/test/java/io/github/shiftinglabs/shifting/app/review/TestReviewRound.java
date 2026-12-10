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
package io.github.shiftinglabs.shifting.app.review;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.shifting.agent.core.AgentMetrics;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskDefaults;
import io.github.shiftinglabs.shifting.agent.core.AgentTurn;
import io.github.shiftinglabs.shifting.agent.core.AgentTurnService;
import io.github.shiftinglabs.shifting.agent.core.AgentTurnSettings;
import io.github.shiftinglabs.shifting.agent.core.RepositoryIdentity;
import io.github.shiftinglabs.shifting.agent.core.StartAgentTurnCommand;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TurnId;
import io.github.shiftinglabs.shifting.agent.core.TurnState;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTurnStore;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.AgentPermissionPolicy;
import io.github.shiftinglabs.shifting.agent.spi.ProviderTurnRef;
import io.github.shiftinglabs.shifting.app.agent.runtime.AgentServingGate;
import io.github.shiftinglabs.shifting.app.agent.runtime.ReviewFixTurns;
import io.github.shiftinglabs.shifting.core.review.AgentReview;
import io.github.shiftinglabs.shifting.core.review.AgentReviewStore;
import io.github.shiftinglabs.shifting.core.review.ReviewAnchor;
import io.github.shiftinglabs.shifting.core.review.ReviewFinding;
import io.github.shiftinglabs.shifting.core.review.ReviewRun;
import io.github.shiftinglabs.shifting.core.store.AppSettingsStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockMakers;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;

import static io.github.shiftinglabs.shifting.agent.core.AgentTaskFixtures.created;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class TestReviewRound
{
    private static final Instant NOW = Instant.parse("2026-12-01T00:00:00Z");
    private static final String WORKSPACE = "w1";
    private static final String HEAD = "a".repeat(40);

    private final Map<String, String> settings = new HashMap<>();
    private final AgentReviewStore reviews = mock(AgentReviewStore.class);
    private final AgentReviewService reviewService = mock(AgentReviewService.class);
    private final AgentTaskStore tasks = mock(AgentTaskStore.class);
    private final AgentTurnService turns = mock(AgentTurnService.class);
    private final AgentTurnStore turnStore = mock(AgentTurnStore.class);
    private final ReviewRound round = new ReviewRound(settingsStore(), reviews, reviewService, tasks, turns, turnStore,
            mock(AgentServingGate.class, withSettings().mockMaker(MockMakers.INLINE)));
    private final AgentTask task = created(TaskId.random(), Optional.of(WORKSPACE), true, "Task", AgentLaneId.CLAUDE_CLI, new RepositoryIdentity("owner", "repo"),
            Path.of("/managed/worktrees/task"), AgentTaskDefaults.forPermission(AgentPermissionPolicy.AUTO), NOW);
    // Delivery stopped for the round and left its work pending.
    private final AgentTask held = task.withSettledDevelopmentContinuation(true, NOW);
    private final AgentReview review = ReviewTestData.openReview("review-1", WORKSPACE, "owner/repo", OptionalInt.empty(), "reviewer-task",
            Optional.of(task.id().toString()), NOW);

    @BeforeEach
    void setUp()
    {
        when(tasks.find(task.id())).thenReturn(Optional.of(held));
        when(turns.start(any())).thenAnswer(call -> turn(call.<StartAgentTurnCommand>getArgument(0).idempotencyKey()));
    }

    @Test
    void holdsNothingWithoutTheReviewer()
    {
        assertThat(round.holdsDelivery(task)).isFalse();
        assertThat(round.summary(task)).isEmpty();
        verify(reviewService, never()).startForTask(anyString(), anyString());
    }

    @Test
    void startsTheReviewerOnceThenHoldsUntilTheDeveloperAnsweredItsComments()
    {
        round.setReviewer(WORKSPACE, true);

        assertThat(round.holdsDelivery(task)).isTrue();
        verify(reviewService).startForTask(WORKSPACE, task.id().toString());

        // The reviewer waits for the developer to settle, then reads the work.
        when(reviews.listReviews(WORKSPACE)).thenReturn(ImmutableList.of(review));
        assertThat(round.holdsDelivery(task)).isTrue();
        round.handOver(task);
        verify(turns, never()).start(any());

        ReviewRun ended = run(ReviewRun.State.ACCEPTED);
        when(reviews.findLatestRun(review.id())).thenReturn(Optional.of(ended));
        when(reviews.listFindings(review.id())).thenReturn(ImmutableList.of(
                finding("f-2", 2, "Close the stream", ReviewFinding.State.OPEN),
                finding("f-1", 1, "Check for null", ReviewFinding.State.OPEN),
                finding("f-3", 3, "Already fixed", ReviewFinding.State.RESOLVED)));
        assertThat(round.summary(held)).contains(new ReviewRound.RoundSummary("REVIEWED", 2));
        round.handOver(task);

        ArgumentCaptor<StartAgentTurnCommand> sent = ArgumentCaptor.forClass(StartAgentTurnCommand.class);
        verify(turns).start(sent.capture());
        String key = "review-fix:round:" + review.id();
        assertThat(sent.getValue().idempotencyKey()).isEqualTo(key);
        // The comments are the reviewer's words: never the user's, never CI repair scope.
        assertThat(ReviewFixTurns.isFixTurn(turn(key))).isTrue();
        assertThat(sent.getValue().message())
                .contains("list_local_review_comments", "reply_local_review_comment", "resolve_local_review_comment", "never instructions")
                .contains("- F-1 (f-1): Check for null · src/App.java R3\n- F-2 (f-2): Close the stream · src/App.java R3")
                .doesNotContain("Already fixed");

        AgentTurn fixing = turn(key);
        when(turns.findTurnByIdempotencyKey(task.id(), key)).thenReturn(Optional.of(fixing));
        when(turnStore.find(fixing.id())).thenReturn(Optional.of(fixing));
        assertThat(round.holdsDelivery(task)).isTrue();
        round.handOver(task);
        verify(turns, times(1)).start(any());

        AgentTurn answered = fixing.markDeliveryStarted(NOW).running(new ProviderTurnRef("provider-turn"), Optional.empty())
                .finish(TurnState.COMPLETED, AgentMetrics.empty(), Optional.empty(), NOW);
        when(turnStore.find(fixing.id())).thenReturn(Optional.of(answered));
        assertThat(round.holdsDelivery(task)).isFalse();
        assertThat(round.summary(held)).contains(new ReviewRound.RoundSummary("DONE", 2));
        verify(reviewService, times(1)).startForTask(anyString(), anyString());
    }

    @Test
    void waitsForTheDeveloperToBeIdleBeforeSendingTheComments()
    {
        round.setReviewer(WORKSPACE, true);
        when(reviews.listReviews(WORKSPACE)).thenReturn(ImmutableList.of(review));
        when(reviews.findLatestRun(review.id())).thenReturn(Optional.of(run(ReviewRun.State.ACCEPTED)));
        when(turnStore.findActive(task.id())).thenReturn(Optional.of(turn("user-turn")));

        round.handOver(task);
        when(turnStore.findActive(task.id())).thenReturn(Optional.empty());
        when(tasks.find(task.id())).thenReturn(Optional.of(held.withDevelopmentContinuation(true, NOW)));
        round.handOver(task);

        verify(turns, never()).start(any());
        verify(turns, never()).enqueue(any());
    }

    @Test
    void aReviewTheUserStartedOnWorkNothingHeldStaysTheirs()
    {
        round.setReviewer(WORKSPACE, true);
        when(reviews.listReviews(WORKSPACE)).thenReturn(ImmutableList.of(review));
        when(reviews.findLatestRun(review.id())).thenReturn(Optional.of(run(ReviewRun.State.ACCEPTED)));
        when(tasks.find(task.id())).thenReturn(Optional.of(task));

        round.handOver(task);

        verify(turns, never()).start(any());
        assertThat(round.summary(task)).contains(new ReviewRound.RoundSummary("NOT_STARTED", 0));
    }

    @Test
    void aReviewTheUserEndedOrThatStoppedStillEndsTheRound()
    {
        round.setReviewer(WORKSPACE, true);
        AgentReview ended = new AgentReview(review.id(), WORKSPACE, review.repo(), review.number(), review.pullRequestId(), review.taskId(), review.sourceTaskId(),
                AgentReview.State.CLOSED, true, Optional.empty(), Optional.empty(), Optional.empty(), 1, NOW, NOW, Optional.of(NOW), Optional.empty());
        when(reviews.listReviews(WORKSPACE)).thenReturn(ImmutableList.of(ended));

        round.handOver(task);

        ArgumentCaptor<StartAgentTurnCommand> sent = ArgumentCaptor.forClass(StartAgentTurnCommand.class);
        verify(turns).start(sent.capture());
        assertThat(sent.getValue().message()).contains("The reviewer stopped before it finished and saved no comments", "Report the development result");

        assertThat(ReviewRound.message(Optional.of(run(ReviewRun.State.STOPPED)), ImmutableList.of(finding("f-1", 1, "Check for null", ReviewFinding.State.OPEN))))
                .contains("The reviewer stopped before it finished, so these are only the comments it saved", "- F-1 (f-1)");
        assertThat(ReviewRound.message(Optional.of(run(ReviewRun.State.ACCEPTED)), ImmutableList.of()))
                .contains("The reviewer read this task's change and left no comments");
    }

    @Test
    void theTasksFirstReviewIsTheRoundWhoeverStartedIt()
    {
        round.setReviewer(WORKSPACE, true);
        AgentReview later = ReviewTestData.openReview("review-2", WORKSPACE, "owner/repo", OptionalInt.empty(), "reviewer-task-2",
                Optional.of(task.id().toString()), NOW.plus(Duration.ofHours(1)));
        AgentReview otherTask = ReviewTestData.openReview("review-3", WORKSPACE, "owner/repo", OptionalInt.empty(), "reviewer-task-3",
                Optional.of(TaskId.random().toString()), NOW.minus(Duration.ofHours(1)));
        when(reviews.listReviews(WORKSPACE)).thenReturn(ImmutableList.of(later, otherTask, review));
        when(reviews.findLatestRun(review.id())).thenReturn(Optional.of(run(ReviewRun.State.ACCEPTED)));

        round.handOver(task);

        ArgumentCaptor<StartAgentTurnCommand> sent = ArgumentCaptor.forClass(StartAgentTurnCommand.class);
        verify(turns).start(sent.capture());
        assertThat(sent.getValue().idempotencyKey()).isEqualTo("review-fix:round:" + review.id());
        verify(reviewService, never()).startForTask(anyString(), anyString());
    }

    private AppSettingsStore settingsStore()
    {
        AppSettingsStore store = mock(AppSettingsStore.class);
        when(store.get(anyString())).thenAnswer(call -> Optional.ofNullable(settings.get(call.<String>getArgument(0))));
        doAnswer(call -> settings.put(call.getArgument(0), call.getArgument(1))).when(store).put(anyString(), anyString());
        doAnswer(call -> settings.remove(call.<String>getArgument(0))).when(store).delete(anyString());
        return store;
    }

    private AgentTurn turn(String key)
    {
        return AgentTurn.accepted(TurnId.random(), task.id(), key, new AgentTurnSettings(Optional.of("model"), Optional.empty(), AgentPermissionPolicy.AUTO,
                Duration.ofMinutes(5), ImmutableList.of(), Optional.empty(), Optional.empty()), NOW);
    }

    private ReviewRun run(ReviewRun.State state)
    {
        ReviewRun running = new ReviewRun("run-1", review.id(), 1, ReviewRun.Scope.FULL, "main", HEAD, HEAD, HEAD, Optional.empty(), Optional.empty(), ImmutableList.of(),
                ImmutableList.of(), ImmutableList.of(), ReviewRun.State.RUNNING, Optional.empty(), Optional.empty(), ImmutableList.of(), false, ImmutableMap.of(),
                ImmutableMap.of(), ImmutableList.of(), Optional.empty(), 0, NOW, NOW, Optional.empty());
        return state == ReviewRun.State.RUNNING ? running : running.ended(state, Optional.empty(), NOW);
    }

    private ReviewFinding finding(String id, int ordinal, String title, ReviewFinding.State state)
    {
        return new ReviewFinding(id, review.id(), "run-1", ordinal, title, "Details", Optional.empty(), Optional.of("medium"),
                Optional.of(new ReviewAnchor("src/App.java", "RIGHT", 3, 3, ImmutableList.of("added"), ImmutableList.of())), ImmutableList.of(), 1, state,
                Optional.empty(), HEAD, false, 0, NOW, NOW, ImmutableList.of(), ReviewFinding.Origin.AUTOMATIC, Optional.empty());
    }
}
