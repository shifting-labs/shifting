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
package io.github.shiftinglabs.shifting.app.notices;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTurn;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TaskWorktree;
import io.github.shiftinglabs.shifting.agent.core.TurnId;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTurnStore;
import io.github.shiftinglabs.shifting.app.git.command.GitCommandRunner;
import io.github.shiftinglabs.shifting.app.home.HomeDecisions;
import io.github.shiftinglabs.shifting.app.notices.PullFacts.Standing;
import io.github.shiftinglabs.shifting.app.service.InMemoryAppSettingsStore;
import io.github.shiftinglabs.shifting.core.domain.AgendaTarget;
import io.github.shiftinglabs.shifting.core.domain.AssistantAssessment;
import io.github.shiftinglabs.shifting.core.domain.AssistantReport;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.domain.PullRequestDetail;
import io.github.shiftinglabs.shifting.core.store.AssistantFollowStore;
import io.github.shiftinglabs.shifting.core.store.DecisionEventStore;
import io.github.shiftinglabs.shifting.core.store.HomeDecisionStore;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.MockMakers.INLINE;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class TestWaitingCards
{
    private static final Instant ASKED = Instant.parse("2026-11-10T15:00:00Z");
    private static final TaskId TASK = TaskId.random();
    private static final TurnId TURN = TurnId.random();
    private static final String FAILING = "open|2026-11-10T14:00:00Z|clean|failing|||";
    private static final String PASSING = "open|2026-11-10T14:00:00Z|clean|passing|||";

    private final AppNoticeService notices = mock(AppNoticeService.class);
    private final AssistantFollowStore follows = mock(AssistantFollowStore.class);
    private final AgentTurnStore turns = mock(AgentTurnStore.class);
    private final PullFacts facts = mock(PullFacts.class);
    private final GitCommandRunner git = mock(GitCommandRunner.class);
    private final AgentTask task = mock(AgentTask.class, withSettings().mockMaker(INLINE));
    private final Clock clock = Clock.fixed(ASKED, ZoneOffset.UTC);
    private final HomeNotices home = new HomeNotices(notices, new InMemoryAppSettingsStore(), clock);
    private final WaitingCards cards = new WaitingCards(home, follows, mock(AgentTaskStore.class), turns, facts, git,
            new HomeDecisions(mock(HomeDecisionStore.class), clock), mock(DecisionEventStore.class), clock);

    @Test
    void aMergeSettlesQuestionsRepairsAndStoppedWorkAndACloseLeavesStoppedWork()
    {
        Standing merged = new Standing(pull(ASKED.plusSeconds(60), ASKED.plusSeconds(60)), "merged");
        Standing closed = new Standing(pull(ASKED.plusSeconds(60), null), "closed");
        for (AppNotice card : ImmutableList.of(card("question:" + TURN, AppNotice.Kind.QUESTION), card("ci:run:attempts", AppNotice.Kind.CI_ATTENTION),
                card("failed:" + TURN, AppNotice.Kind.FAILURE))) {
            assertThat(cards.settled(card, task, merged, Optional.empty())).contains("the pull request was merged");
            assertThat(cards.settled(card, task, closed, Optional.empty())).isEqualTo(card.kind() == AppNotice.Kind.FAILURE ? Optional.empty()
                    : Optional.of("the pull request was closed"));
        }
        // What an agent asks once its pull request is merged is about what comes next.
        Standing before = new Standing(pull(ASKED.minusSeconds(60), ASKED.minusSeconds(60)), "merged");
        assertThat(cards.settled(card("question:" + TURN, AppNotice.Kind.QUESTION), task, before, Optional.empty())).isEmpty();
    }

    @Test
    void passingChecksSettleARepairOnlyOnceTheyFailedOrRanWhenItAsked()
    {
        AppNotice repair = card("ci:run:attempts", AppNotice.Kind.CI_ATTENTION);
        Standing passing = new Standing(pull(null, null), PASSING);
        assertThat(cards.settled(repair, task, passing, Optional.of(FAILING))).contains("the checks pass now");
        assertThat(cards.settled(repair, task, passing, Optional.of(PASSING))).isEmpty();
        assertThat(cards.settled(card("question:" + TURN, AppNotice.Kind.QUESTION), task, passing, Optional.of(FAILING))).isEmpty();
    }

    @Test
    void aPushOfferGoesOnceThePullRequestIsAtTheTasksOwnCommit()
    {
        AppNotice offer = card("question:" + TURN, AppNotice.Kind.QUESTION).withReport(report("finished:" + TURN).offering(AssistantReport.Offer.PUSH));
        Standing standing = new Standing(pull(null, null), PASSING);
        TaskWorktree worktree = mock(TaskWorktree.class, withSettings().mockMaker(INLINE));
        when(worktree.canonicalWorktree()).thenReturn(Path.of("/worktree"));
        when(task.taskWorktree()).thenReturn(Optional.of(worktree));
        when(facts.head(any())).thenReturn(Optional.of("a1"));
        when(git.resolve(Path.of("/worktree"), "HEAD")).thenReturn(Optional.of("b2"));
        assertThat(cards.settled(offer, task, standing, Optional.empty())).isEmpty();
        when(git.resolve(Path.of("/worktree"), "HEAD")).thenReturn(Optional.of("a1"));
        assertThat(cards.settled(offer, task, standing, Optional.empty())).contains("the branch is already pushed");
    }

    @Test
    void askingAnywaySetsAsideTheReadThatFoundNothing()
    {
        AgentTurn turn = mock(AgentTurn.class, withSettings().mockMaker(INLINE));
        when(turn.taskId()).thenReturn(TASK);
        when(turns.find(TURN)).thenReturn(Optional.of(turn));
        AssistantAssessment question = read("asked", AssistantAssessment.State.PUBLISHED);
        AssistantAssessment nothing = read("nothing", AssistantAssessment.State.QUIET);
        when(follows.assessments(TASK.toString())).thenReturn(ImmutableList.of(question, nothing));
        AppNotice card = card("question:" + TURN, AppNotice.Kind.QUESTION);
        when(notices.alerts()).thenReturn(ImmutableList.of(card));
        cards.leave(card, "you requested a review from sam.");
        assertThat(home.listed()).isEmpty();
        assertThat(home.takenBack(card.id())).isTrue();

        assertThat(cards.askAnyway(card.id())).isTrue();
        assertThat(cards.waiting()).isEmpty();
        ArgumentCaptor<AssistantAssessment> saved = ArgumentCaptor.forClass(AssistantAssessment.class);
        verify(follows).save(saved.capture());
        assertThat(saved.getValue().id()).isEqualTo("nothing");
        assertThat(saved.getValue().state()).isEqualTo(AssistantAssessment.State.SUPERSEDED);

        // A task that moved on has no card to bring back.
        when(notices.alerts()).thenReturn(ImmutableList.of());
        assertThat(cards.askAnyway(card.id())).isFalse();
    }

    private static AssistantAssessment read(String id, AssistantAssessment.State state)
    {
        return new AssistantAssessment(id, Optional.empty(), TASK.toString(), "fingerprint", ASKED, "line", report("finished:" + TURN), "context", true, false, state);
    }

    private static AssistantReport report(String notice)
    {
        return new AssistantReport(AssistantReport.State.ANSWER_REQUIRED, notice,
                AgendaTarget.of(AgendaTarget.Kind.TASK, "workspace", TASK.toString()),
                Optional.of(TURN.toString()), Optional.empty(), ImmutableList.of("task:" + TASK), ImmutableList.of(), Optional.empty());
    }

    private static AppNotice card(String id, AppNotice.Kind kind)
    {
        return new AppNotice(id, kind, TASK.toString(), "workspace", Optional.of(TURN.toString()), Optional.empty(), "Fix the test", Optional.of("owner/repo#41"),
                Optional.empty(), Optional.empty(), Optional.empty(), "Who should review it?", "owner/repo", "claude", Optional.empty(), ASKED, Optional.empty());
    }

    private static PullRequest pull(Instant closed, Instant merged)
    {
        return new PullRequest(41, "owner/repo", 41, "Fix the test", "viewer", "https://github.com/owner/repo/pull/41", ASKED, ASKED, PullRequest.Origin.AUTHORED,
                ImmutableList.of(), ImmutableMap.of(), false, null, null, null, ImmutableList.of(), PullRequestDetail.CiStatus.PASSING, 1, 0, 0,
                merged != null ? "merged" : closed != null ? "closed" : "open", closed, merged, true, null, ASKED, "feature", null, null, null, null);
    }
}
