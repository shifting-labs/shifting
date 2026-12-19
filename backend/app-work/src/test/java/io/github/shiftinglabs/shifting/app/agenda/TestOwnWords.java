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
package io.github.shiftinglabs.shifting.app.agenda;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTurn;
import io.github.shiftinglabs.shifting.agent.core.DevelopmentTurnOrigin;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TurnId;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTurnStore;
import io.github.shiftinglabs.shifting.app.workspace.TaskPullRequestOwnership;
import io.github.shiftinglabs.shifting.core.domain.PrTimelineComment;
import io.github.shiftinglabs.shifting.core.domain.PrTimelineEvent;
import io.github.shiftinglabs.shifting.core.domain.PrTimelinePayload;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.store.PullRequestTaskStore;
import org.junit.jupiter.api.Test;
import org.mockito.MockMakers;

import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class TestOwnWords
{
    private static final Instant ASKED = Instant.parse("2026-12-18T18:40:00Z");
    private static final Instant PUSHED = ASKED.plusSeconds(3300);
    private static final Instant ENDED = ASKED.plusSeconds(3600);
    private static final Optional<OwnWords.Run> TASK = Optional.of(new OwnWords.Run(ASKED, Optional.of(ENDED)));

    private final AgentTaskStore tasks = mock(AgentTaskStore.class);
    private final AgentTurnStore turns = mock(AgentTurnStore.class);
    private final PullRequestTaskStore assignments = mock(PullRequestTaskStore.class);
    private final TaskPullRequestOwnership ownership = mock(TaskPullRequestOwnership.class);
    private final OwnWords words = new OwnWords(tasks, turns, assignments, ownership);

    @Test
    void aPushByATaskNeverAnswersWhatCameWhileItWorked()
    {
        PrTimelineEvent before = said("commented", "riley", ASKED.minusSeconds(600), "Please fix this", null);
        PrTimelineEvent during = said("commented", "sam", ASKED.plusSeconds(600), "This breaks too", null);

        assertThat(OwnWords.unanswered(ImmutableList.of(before, during), pull(PUSHED), TASK, "me")).containsExactly(new OwnWords.Words("sam", during.timestamp()));
        // The user's own push answers both.
        assertThat(OwnWords.unanswered(ImmutableList.of(before, during), pull(PUSHED), Optional.empty(), "me")).isEmpty();
    }

    @Test
    void anAgentsReplyAnswersOnlyItsThreadAndTheUsersAnyEarlierWords()
    {
        PrTimelineEvent during = said("commented", "sam", ASKED.plusSeconds(600), "This breaks too", null);
        PrTimelineEvent agents = said("commented", "me", ASKED.plusSeconds(900), "Fixed the first one.", null);
        assertThat(OwnWords.unanswered(ImmutableList.of(during, agents), pull(PUSHED), TASK, "me")).hasSize(1);

        PrTimelineEvent thread = thread(false, comment(1, "sam", ASKED.plusSeconds(600)), comment(2, "me", ASKED.plusSeconds(900)));
        assertThat(OwnWords.unanswered(ImmutableList.of(thread), pull(PUSHED), TASK, "me")).isEmpty();

        PrTimelineEvent users = said("commented", "me", ENDED.plusSeconds(60), "Thanks, looking.", null);
        assertThat(OwnWords.unanswered(ImmutableList.of(during, users), pull(PUSHED), TASK, "me")).isEmpty();
    }

    @Test
    void namesEachPersonOnceNewestFirstAndLeavesOutWhatAsksNothing()
    {
        assertThat(OwnWords.unanswered(ImmutableList.of(
                said("commented", "riley", PUSHED.plusSeconds(10), "One", null),
                said("reviewed", "sam", PUSHED.plusSeconds(20), "", "CHANGES_REQUESTED"),
                said("commented", "riley", PUSHED.plusSeconds(30), "Two", null),
                said("reviewed", "alex", PUSHED.plusSeconds(40), "Nice", "APPROVED"),
                said("reviewed", "kim", PUSHED.plusSeconds(45), "", "COMMENTED"),
                said("commented", "codecov[bot]", PUSHED.plusSeconds(50), "Coverage", null),
                thread(true, comment(1, "lee", PUSHED.plusSeconds(60)))), pull(PUSHED), Optional.empty(), "me"))
                .containsExactly(new OwnWords.Words("riley", PUSHED.plusSeconds(30)), new OwnWords.Words("sam", PUSHED.plusSeconds(20)));
    }

    @Test
    void aStepShiftingRanItselfBelongsToTheTurnTheUserAskedFor()
    {
        TaskId taskId = TaskId.random();
        AgentTask task = mock(AgentTask.class, withSettings().mockMaker(MockMakers.INLINE));
        when(task.id()).thenReturn(taskId);
        when(task.workspaceId()).thenReturn(Optional.of("ws1"));
        PullRequest pull = pull(ENDED.plusSeconds(30));
        AgentTurn asked = turn(ASKED, Optional.of(ENDED), Optional.empty());
        AgentTurn published = turn(ENDED.plusSeconds(5), Optional.of(ENDED.plusSeconds(200)),
                Optional.of(new DevelopmentTurnOrigin(DevelopmentTurnOrigin.Kind.CREATE_DRAFT_PR, asked.id())));
        when(turns.list(taskId)).thenReturn(ImmutableList.of(asked, published));
        when(assignments.taskIds("ws1", "owner/repo", 41)).thenReturn(ImmutableSet.of());
        when(ownership.linkedPullRequests(eq("ws1"), any())).thenReturn(ImmutableMap.of(taskId.toString(), pull));

        assertThat(words.lastPush(pull, Optional.of("ws1"), ImmutableList.of(task))).map(OwnWords.Run::asked).contains(ASKED);
        // A push with no turn running at the time is the user's own.
        assertThat(words.lastPush(pull(ENDED.plusSeconds(900)), Optional.of("ws1"), ImmutableList.of(task))).isEmpty();
        assertThat(words.lastPush(pull, Optional.empty(), ImmutableList.of(task))).isEmpty();
    }

    private static AgentTurn turn(Instant created, Optional<Instant> ended, Optional<DevelopmentTurnOrigin> origin)
    {
        AgentTurn turn = mock(AgentTurn.class, withSettings().mockMaker(MockMakers.INLINE));
        TurnId id = TurnId.random();
        when(turn.id()).thenReturn(id);
        when(turn.createdAt()).thenReturn(created);
        when(turn.endedAt()).thenReturn(ended);
        when(turn.developmentOrigin()).thenReturn(origin);
        return turn;
    }

    private static PullRequest pull(Instant pushed)
    {
        PullRequest pull = mock(PullRequest.class, withSettings().mockMaker(MockMakers.INLINE));
        when(pull.id()).thenReturn(7L);
        when(pull.repo()).thenReturn("owner/repo");
        when(pull.number()).thenReturn(41);
        when(pull.headPushedAt()).thenReturn(pushed);
        return pull;
    }

    private static PrTimelineEvent said(String event, String actor, Instant at, String body, String state)
    {
        return new PrTimelineEvent(1L, event, actor, at, body, PrTimelinePayload.empty().toBuilder().state(state).build(), Optional.empty());
    }

    private static PrTimelineEvent thread(boolean resolved, PrTimelineComment... comments)
    {
        return new PrTimelineEvent(1L, "review_thread", comments[0].actor(), comments[0].timestamp(), "",
                PrTimelinePayload.empty().toBuilder().resolved(resolved).comments(ImmutableList.copyOf(comments)).build(), Optional.empty());
    }

    private static PrTimelineComment comment(long id, String actor, Instant at)
    {
        return new PrTimelineComment(id, actor, null, false, at, "Words", null, null, null, ImmutableList.of());
    }
}
