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
package io.github.shiftinglabs.shifting.app.assistant;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.shifting.agent.core.AgentApproval;
import io.github.shiftinglabs.shifting.agent.core.AgentApprovalService;
import io.github.shiftinglabs.shifting.agent.core.AgentEventEnvelope;
import io.github.shiftinglabs.shifting.agent.core.AgentEventPayload;
import io.github.shiftinglabs.shifting.agent.core.AgentEventSource;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskDefaults;
import io.github.shiftinglabs.shifting.agent.core.AgentTurn;
import io.github.shiftinglabs.shifting.agent.core.AgentTurnService;
import io.github.shiftinglabs.shifting.agent.core.ApprovalDecision;
import io.github.shiftinglabs.shifting.agent.core.ApprovalId;
import io.github.shiftinglabs.shifting.agent.core.ApprovalRequest;
import io.github.shiftinglabs.shifting.agent.core.DevelopmentTurnCompletion;
import io.github.shiftinglabs.shifting.agent.core.DevelopmentTurnOrigin;
import io.github.shiftinglabs.shifting.agent.core.EventId;
import io.github.shiftinglabs.shifting.agent.core.LogMark;
import io.github.shiftinglabs.shifting.agent.core.RepositoryIdentity;
import io.github.shiftinglabs.shifting.agent.core.SentWords;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TurnId;
import io.github.shiftinglabs.shifting.agent.core.TurnState;
import io.github.shiftinglabs.shifting.agent.core.store.AgentApprovalStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTurnStore;
import io.github.shiftinglabs.shifting.agent.core.store.TaskLogStore;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.AgentPermissionPolicy;
import io.github.shiftinglabs.shifting.agent.spi.DevelopmentQuestion;
import io.github.shiftinglabs.shifting.agent.spi.DevelopmentResultReport;
import io.github.shiftinglabs.shifting.agent.spi.ProviderAgentEventSource;
import io.github.shiftinglabs.shifting.agent.spi.ProviderApprovalRequest;
import io.github.shiftinglabs.shifting.app.agent.PullRequestTools;
import io.github.shiftinglabs.shifting.app.agent.TaskTurnWords;
import io.github.shiftinglabs.shifting.app.agent.runtime.LaneAgents;
import io.github.shiftinglabs.shifting.app.assistant.AssistantDecisions.KindRecord;
import io.github.shiftinglabs.shifting.app.assistant.AssistantDecisions.Level;
import io.github.shiftinglabs.shifting.app.notices.AppNoticeService;
import io.github.shiftinglabs.shifting.app.service.InMemoryAppSettingsStore;
import io.github.shiftinglabs.shifting.app.service.ai.TextOnlyHelper;
import io.github.shiftinglabs.shifting.app.service.settings.AgentSkillScope;
import io.github.shiftinglabs.shifting.app.service.settings.AgentSkillService;
import io.github.shiftinglabs.shifting.app.service.settings.SetupPreferences;
import io.github.shiftinglabs.shifting.app.service.settings.SetupSettingsService;
import io.github.shiftinglabs.shifting.core.domain.DelegatedPick;
import io.github.shiftinglabs.shifting.core.domain.DelegatedPick.Kind;
import io.github.shiftinglabs.shifting.core.domain.DelegatedPick.Pick;
import io.github.shiftinglabs.shifting.core.domain.RuleAuthorization;
import io.github.shiftinglabs.shifting.core.review.AgentReviewStore;
import io.github.shiftinglabs.shifting.core.store.DelegatedPickStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

import static io.github.shiftinglabs.shifting.agent.core.AgentEventPayload.ApprovalOutcome.ALLOWED;
import static io.github.shiftinglabs.shifting.agent.core.AgentEventPayload.ApprovalOutcome.EXPIRED;
import static io.github.shiftinglabs.shifting.agent.core.SentWords.typed;
import static io.github.shiftinglabs.shifting.agent.core.SentWords.untyped;
import static io.github.shiftinglabs.shifting.agent.spi.ProviderApprovalRequest.Decision.ALLOW_ONCE;
import static io.github.shiftinglabs.shifting.agent.spi.ProviderApprovalRequest.Decision.DENY;
import static io.github.shiftinglabs.shifting.app.service.ai.TextOnlyHelper.BACKGROUND_RUNTIME;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.entry;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.MockMakers.INLINE;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class TestAssistantDecisions
{
    private static final Instant NOW = Instant.parse("2026-11-22T09:00:00Z");
    private static final TaskId TASK = TaskId.random();
    private static final TurnId TURN = TurnId.random();
    private static final String QUESTIONS = "{\"questions\":[{\"question\":\"Which test should change?\",\"header\":\"Test\",\"multiSelect\":false,"
            + "\"options\":[{\"label\":\"Test only the log\",\"description\":\"Smaller\"},{\"label\":\"Keep both\",\"description\":\"Wider\"}]}]}";

    private final AgentTaskStore tasks = mock(AgentTaskStore.class);
    private final AgentTurnStore turns = mock(AgentTurnStore.class);
    private final TaskLogStore logs = mock(TaskLogStore.class);
    private final AgentApprovalStore approvals = mock(AgentApprovalStore.class);
    private final AgentApprovalService approvalService = mock(AgentApprovalService.class);
    private final AgentTurnService turnService = mock(AgentTurnService.class);
    private final AppNoticeService notices = mock(AppNoticeService.class);
    private final MemoryPicks picks = new MemoryPicks();
    private final TextOnlyHelper textOnly = mock(TextOnlyHelper.class);
    private final SetupSettingsService setup = mock(SetupSettingsService.class);
    private final InMemoryAppSettingsStore stored = new InMemoryAppSettingsStore();
    private final AssistantSettings settings = new AssistantSettings(stored, new ObjectMapper().findAndRegisterModules());
    private final AgentSkillService skills = new AgentSkillService(stored, new ObjectMapper(), mock(AgentReviewStore.class));
    private final AgentTask task = mock(AgentTask.class, withSettings().mockMaker(INLINE));
    private final AgentTurn turn = mock(AgentTurn.class, withSettings().mockMaker(INLINE));
    private final AssistantDecisions decisions = new AssistantDecisions(tasks, turns, logs, approvals, picks, approvalService, turnService, notices,
            mock(LaneAgents.class), textOnly, settings, skills, setup, new ObjectMapper(), Clock.fixed(NOW, ZoneOffset.UTC),
            new TaskTurnWords(turns, mock(), logs, mock(), mock(), mock(), mock()));

    @Test
    void readsNoCardOfATurnThatBeganWithSomebodyElsesWords()
    {
        reading("{\"pick\":\"ALLOW\",\"answers\":{},\"because\":\"The work needs it.\",\"confident\":true}");
        for (String key : ImmutableList.of("rule:issue-rule:issue:41:github.com", "slack-handoff:conversation:key")) {
            when(turn.idempotencyKey()).thenReturn(key);
            ApprovalRequest push = card(DevelopmentResultReport.PUSH_TOOL_NAME, "Push task branch", "Push bbbbbbbbbbbb");
            decisions.decide(push);
            assertThat(picks.find(push.id().toString())).as(key).isEmpty();
        }
    }

    @BeforeEach
    void setUp()
    {
        when(task.id()).thenReturn(TASK);
        when(task.version()).thenReturn(7L);
        when(task.interactive()).thenReturn(true);
        when(task.title()).thenReturn("Fix the flaky retry test");
        when(task.laneId()).thenReturn(new AgentLaneId("claude"));
        when(task.defaults()).thenReturn(new AgentTaskDefaults(Optional.of("sonnet"), Optional.empty(), AgentPermissionPolicy.AUTO));
        when(task.workspaceId()).thenReturn(Optional.of("workspace"));
        when(task.repository()).thenReturn(new RepositoryIdentity("owner", "repo"));
        when(turn.settings()).thenReturn(Optional.empty());
        when(turn.developmentOrigin()).thenReturn(Optional.empty());
        when(turn.idempotencyKey()).thenReturn("user-turn");
        when(turn.id()).thenReturn(TURN);
        when(turn.taskId()).thenReturn(TASK);
        when(turn.state()).thenReturn(TurnState.COMPLETED);
        when(tasks.find(TASK)).thenReturn(Optional.of(task));
        when(turns.find(TURN)).thenReturn(Optional.of(turn));
        logged(
                event(1, new AgentEventPayload.UserMessage("The fix is merged on main now, so yes, rebase it.", ImmutableList.of(), AgentEventPayload.DeliveryKind.TURN,
                        Optional.empty())));
        SetupPreferences preferences = mock(SetupPreferences.class, withSettings().mockMaker(INLINE));
        when(preferences.assistantEnabled()).thenReturn(true);
        when(setup.preferences()).thenReturn(preferences);
    }

    @Test
    void keepsWhatItWouldDecideFromTheUsersOwnWords()
    {
        reading("{\"pick\":\"ALLOW\",\"answers\":{},\"because\":\"You asked to rebase onto the merged fix.\",\"confident\":true}");
        ApprovalRequest push = card(DevelopmentResultReport.PUSH_TOOL_NAME, "Push task branch", "Push bbbbbbbbbbbb to contributor/repo:fix-retry, moving it from cccccccccccc");
        skills.add("Pushing", "Never force-push a branch someone else pushed to.", AgentSkillScope.GLOBAL, true);
        skills.add("Tests", "Run the whole suite before a commit.", AgentSkillScope.DEVELOPMENT, true);
        skills.add("Old habit", "Squash every branch to one commit.", AgentSkillScope.GLOBAL, false);

        decisions.decide(push);

        assertThat(picks.find(push.id().toString())).contains(new DelegatedPick(push.id().toString(), TASK.toString(), Kind.PUSH, Pick.ALLOW, ImmutableMap.of(),
                "You asked to rebase onto the merged fix.", true, false, false, NOW));
        ArgumentCaptor<String> prompt = ArgumentCaptor.forClass(String.class);
        verify(textOnly).answer(eq(new AgentLaneId("claude")), eq(Optional.of("sonnet")), eq(Optional.empty()), prompt.capture(), eq(AssistantDecisions.INSTRUCTIONS),
                any(), eq(BACKGROUND_RUNTIME));
        assertThat(prompt.getValue()).contains("Fix the flaky retry test", "- The fix is merged on main now, so yes, rebase it.", "Push task branch",
                "moving it from cccccccccccc", "which count as their requests:\n## Pushing\nNever force-push a branch someone else pushed to.")
                // Only the user's enabled Global skills: implementation and review skills are about other work.
                .doesNotContain("Run the whole suite", "Squash every branch", "Earlier cards");
    }

    @Test
    void readsTheLatestCardsLikeThisOneTheUserDecidedOtherwiseInTheSameRepository()
    {
        reading("{\"pick\":\"LEAVE\",\"answers\":{},\"because\":\"It is yours to decide.\",\"confident\":false}");
        corrected("Push to the release branch", Kind.PUSH, Pick.ALLOW, false, AgentEventPayload.ApprovalOutcome.DENIED, NOW.minus(Duration.ofDays(2)));
        corrected("Push the rebased branch", Kind.PUSH, Pick.ALLOW, true, ALLOWED, NOW.minus(Duration.ofDays(1)));
        corrected("Push the docs branch", Kind.PUSH, Pick.ALLOW, false, AgentEventPayload.ApprovalOutcome.DENIED, NOW.minus(Duration.ofDays(3)));
        corrected("Push the tools branch", Kind.PUSH, Pick.ALLOW, false, AgentEventPayload.ApprovalOutcome.DENIED, NOW.minus(Duration.ofDays(4)));
        // Not corrections: an answer that agreed, another kind, a card the Assistant left, one older than 30 days, and another repository's.
        corrected("Push the agreed branch", Kind.PUSH, Pick.ALLOW, false, ALLOWED, NOW.minus(Duration.ofHours(1)));
        corrected("Run the build", Kind.COMMAND, Pick.ALLOW, false, AgentEventPayload.ApprovalOutcome.DENIED, NOW.minus(Duration.ofHours(2)));
        corrected("Push the left branch", Kind.PUSH, Pick.LEAVE, false, AgentEventPayload.ApprovalOutcome.DENIED, NOW.minus(Duration.ofHours(3)));
        corrected("Push the stale branch", Kind.PUSH, Pick.ALLOW, false, AgentEventPayload.ApprovalOutcome.DENIED, NOW.minus(Duration.ofDays(31)));
        TaskId elsewhere = TaskId.random();
        AgentTask other = mock(AgentTask.class, withSettings().mockMaker(INLINE));
        when(other.repository()).thenReturn(new RepositoryIdentity("owner", "other"));
        when(tasks.find(elsewhere)).thenReturn(Optional.of(other));
        ApprovalRequest otherRepository = card(DevelopmentResultReport.PUSH_TOOL_NAME, "Push in the other repository", "Push");
        picks.save(new DelegatedPick(otherRepository.id().toString(), elsewhere.toString(), Kind.PUSH, Pick.ALLOW, ImmutableMap.of(), "You asked for it.", true, false,
                false, NOW.minus(Duration.ofHours(4))));
        answered(otherRepository, AgentEventPayload.ApprovalOutcome.DENIED, ImmutableMap.of());

        decisions.decide(card(DevelopmentResultReport.PUSH_TOOL_NAME, "Push task branch", "Push bbbbbbbbbbbb"));

        ArgumentCaptor<String> prompt = ArgumentCaptor.forClass(String.class);
        verify(textOnly).answer(any(), any(), any(), prompt.capture(), eq(AssistantDecisions.INSTRUCTIONS), any(), any());
        assertThat(prompt.getValue()).contains("""
                Earlier cards like this one in this repository that the user decided otherwise, newest first:
                - Push the rebased branch: you allowed it for the user, and they marked it wrong.
                - Push to the release branch: you would have allowed it; the user denied it.
                - Push the docs branch: you would have allowed it; the user denied it.

                The card the agent raised: Push task branch""")
                .doesNotContain("tools branch", "agreed branch", "Run the build", "left branch", "stale branch", "other repository");
    }

    @Test
    void readsTheUsersOwnRepliesToEarlierQuestionsTheyDecidedOtherwise()
    {
        TurnId asked = TurnId.random();
        AgentTurn earlier = mock(AgentTurn.class, withSettings().mockMaker(INLINE));
        when(earlier.id()).thenReturn(asked);
        when(earlier.createdAt()).thenReturn(NOW.minusSeconds(300));
        when(earlier.developmentOrigin()).thenReturn(Optional.empty());
        when(earlier.idempotencyKey()).thenReturn("user-earlier");
        when(earlier.developmentResult()).thenReturn(Optional.of(new DevelopmentResultReport(false, Optional.empty(), ImmutableList.of(),
                Optional.of(new DevelopmentQuestion("Keep the old parser or replace it?", ImmutableList.of("Keep it", "Replace it"))))));
        AgentTurn reply = mock(AgentTurn.class, withSettings().mockMaker(INLINE));
        TurnId replyTurn = TurnId.random();
        when(reply.id()).thenReturn(replyTurn);
        when(reply.createdAt()).thenReturn(NOW.minusSeconds(200));
        when(reply.developmentOrigin()).thenReturn(Optional.empty());
        when(reply.idempotencyKey()).thenReturn("user-reply");
        when(turn.createdAt()).thenReturn(NOW.minusSeconds(100));
        when(turns.list(TASK)).thenReturn(ImmutableList.of(earlier, reply, turn));
        logged(
                event(1, Optional.of(replyTurn), new AgentEventPayload.UserMessage("Replace it.", ImmutableList.of(), AgentEventPayload.DeliveryKind.TURN, Optional.empty())));
        picks.save(pick("question:" + asked, Kind.CHOICE, Pick.ANSWER, ImmutableMap.of("Keep the old parser or replace it?", "Keep it"), false, NOW.minusSeconds(250)));
        reading("{\"pick\":\"LEAVE\",\"answer\":\"\",\"goOn\":false,\"prDescription\":false,\"because\":\"It is yours to choose.\",\"confident\":false}");

        decisions.answer(TASK, TURN, new DevelopmentQuestion("Rename the flag now?", ImmutableList.of("Rename it", "Keep the name")));

        ArgumentCaptor<String> prompt = ArgumentCaptor.forClass(String.class);
        verify(textOnly).answer(any(), any(), any(), prompt.capture(), eq(AssistantDecisions.QUESTION_INSTRUCTIONS), any(), any());
        assertThat(prompt.getValue()).contains("""
                Earlier questions like this one in this repository that the user decided otherwise, newest first:
                - Keep the old parser or replace it?: you would have answered “Keep it”; the user answered “Replace it”.
                """);
    }

    /** An earlier card in the task's repository, its pick, and how the user answered it. */
    private void corrected(String title, Kind kind, Pick pick, boolean wrong, AgentEventPayload.ApprovalOutcome outcome, Instant at)
    {
        ApprovalRequest request = card(DevelopmentResultReport.PUSH_TOOL_NAME, title, "Push");
        picks.save(new DelegatedPick(request.id().toString(), TASK.toString(), kind, pick, ImmutableMap.of(), "You asked for it.", true, wrong, wrong, at));
        answered(request, outcome, ImmutableMap.of());
    }

    @Test
    void answersAPushTheUsersWordsAskForAndSaysWhy()
    {
        reading("{\"pick\":\"ALLOW\",\"answers\":{},\"because\":\"You asked to rebase onto the merged fix.\",\"confident\":true}");
        ApprovalRequest push = card(DevelopmentResultReport.PUSH_TOOL_NAME, "Push task branch", "Push bbbbbbbbbbbb");
        RuleAuthorization grant = new RuleAuthorization("decide-for-me", "Decide for me", 1, Optional.of("You asked to rebase onto the merged fix."));
        when(approvalService.allowUnder(push.id(), grant)).thenReturn(Optional.of(new ApprovalDecision(push.id(), ApprovalDecision.Decision.ALLOW, false,
                ImmutableMap.of(), NOW, false, Optional.of(grant))));

        decisions.decide(push);

        assertThat(picks.find(push.id().toString()).orElseThrow().acted()).isTrue();
    }

    @Test
    void theAssistantCannotApprovePublishingFromATaskWithPrivateInput()
    {
        reading("{\"pick\":\"ALLOW\",\"answers\":{},\"because\":\"You asked to push.\",\"confident\":true}");
        ApprovalRequest publication = card("review_public_task_publication", "Publish to a public repository?", "Push bbbbbbbbbbbb to the public repository");

        decisions.decide(publication);

        assertThat(AssistantDecisions.cap(AssistantDecisions.kind(publication.providerRequest()))).isNotEqualTo(Level.ACT);
        verify(approvalService, never()).allowUnder(any(), any());
    }

    @Test
    void actsOnlyOnAConfidentAllowOfAKindAtAct()
    {
        reading("{\"pick\":\"ALLOW\",\"answers\":{},\"because\":\"You asked for replies to the review.\",\"confident\":true}");
        decisions.decide(card(PullRequestTools.THREADS_TOOL_NAME, "Reply on task pull request", "Reply to riley"));
        reading("{\"pick\":\"ALLOW\",\"answers\":{},\"because\":\"You asked to rebase.\",\"confident\":false}");
        decisions.decide(card(DevelopmentResultReport.PUSH_TOOL_NAME, "Push task branch", "Push bbbbbbbbbbbb"));
        reading("{\"pick\":\"LEAVE\",\"answers\":{},\"because\":\"You said to wait before pushing.\",\"confident\":true}");
        decisions.decide(card(DevelopmentResultReport.PUSH_TOOL_NAME, "Push task branch", "Push bbbbbbbbbbbb"));

        verify(approvalService, never()).allowUnder(any(), any());
        assertThat(picks.saved.values()).hasSize(3).noneMatch(DelegatedPick::acted);
    }

    @Test
    void holdsTheAlertOfACardItMayAnswerUntilTheReadEnds()
    {
        reading("{\"pick\":\"LEAVE\",\"answers\":{},\"because\":\"You said to wait before pushing.\",\"confident\":true}");
        ApprovalRequest push = card(DevelopmentResultReport.PUSH_TOOL_NAME, "Push task branch", "Push bbbbbbbbbbbb");
        decisions.waiting(push);
        verify(notices).hold(push.id());
        verify(notices, timeout(5_000)).release(push.id());

        ApprovalRequest question = card(ProviderApprovalRequest.QUESTION_TOOL, "Question", QUESTIONS);
        decisions.waiting(question);
        verify(notices, timeout(5_000)).release(question.id());
        verify(notices, never()).hold(question.id());
    }

    @Test
    void leavesAQuestionTheUserAlreadyAnsweredInTheTaskAlone()
    {
        DevelopmentQuestion question = new DevelopmentQuestion("Rebase now?", ImmutableList.of("Rebase", "Wait"));
        when(approvalService.answered(TASK, TURN, question.text())).thenReturn(true);

        decisions.answer(TASK, TURN, question);

        verify(turnService, never()).answerForUser(any(), anyLong(), any(), any(), any());
        assertThat(picks.find("question:" + TURN)).isEmpty();
    }

    @Test
    void answersAGoOnQuestionTheUsersRequestSettlesAndKeepsAChoiceForTheUser()
    {
        DevelopmentQuestion rebase = new DevelopmentQuestion("The fix is merged on main. Rebase onto it now?", ImmutableList.of("Rebase now", "Wait"));
        reading("{\"pick\":\"ANSWER\",\"answer\":\"rebase NOW\",\"goOn\":true,\"because\":\"You asked to make the failing check pass.\",\"confident\":true}");

        decisions.answer(TASK, TURN, rebase);

        verify(turnService).answerForUser(TASK, 7L, TURN, "Rebase now", "You asked to make the failing check pass.");
        assertThat(picks.find("question:" + TURN)).contains(new DelegatedPick("question:" + TURN, TASK.toString(), Kind.GO_ON, Pick.ANSWER,
                ImmutableMap.of(rebase.text(), "Rebase now"), "You asked to make the failing check pass.", true, true, false, NOW));

        TurnId other = TurnId.random();
        when(turns.find(other)).thenReturn(Optional.of(turn));
        DevelopmentQuestion design = new DevelopmentQuestion("Keep the old parser or replace it?", ImmutableList.of("Keep it", "Replace it"));
        reading("{\"pick\":\"ANSWER\",\"answer\":\"Keep it\",\"goOn\":false,\"because\":\"You asked for a small change.\",\"confident\":true}");
        decisions.answer(TASK, other, design);
        verify(turnService, never()).answerForUser(any(), anyLong(), eq(other), any(), any());
        assertThat(picks.find("question:" + other).orElseThrow()).satisfies(pick -> {
            assertThat(pick.kind()).isEqualTo(Kind.CHOICE);
            assertThat(pick.acted()).isFalse();
        });
    }

    @Test
    void answersAQuestionToUpdateTheTasksOwnPullRequestAtThatKindsLevel()
    {
        DevelopmentQuestion update = new DevelopmentQuestion("The pull request's title and description still describe the old change. Should I update them?",
                ImmutableList.of("Update them", "Leave them as they are"));
        String sure = "{\"pick\":\"ANSWER\",\"answer\":\"Update them\",\"goOn\":false,\"prDescription\":true,\"because\":\"You asked for the cleanup on this pull request.\",";
        reading(sure + "\"confident\":true}");

        decisions.answer(TASK, TURN, update);

        verify(turnService).answerForUser(TASK, 7L, TURN, "Update them", "You asked for the cleanup on this pull request.");
        assertThat(picks.find("question:" + TURN)).contains(new DelegatedPick("question:" + TURN, TASK.toString(), Kind.PR_DESCRIPTION, Pick.ANSWER,
                ImmutableMap.of(update.text(), "Update them"), "You asked for the cleanup on this pull request.", true, true, false, NOW));

        // An unsure read, or the kind moved down to Suggest, only shows the pick on the question.
        TurnId unsure = TurnId.random();
        TurnId suggested = TurnId.random();
        when(turns.find(unsure)).thenReturn(Optional.of(turn));
        when(turns.find(suggested)).thenReturn(Optional.of(turn));
        reading(sure + "\"confident\":false}");
        decisions.answer(TASK, unsure, update);
        decisions.move(Kind.PR_DESCRIPTION, Level.SUGGEST);
        reading(sure + "\"confident\":true}");
        decisions.answer(TASK, suggested, update);
        verify(turnService, never()).answerForUser(any(), anyLong(), eq(unsure), any(), any());
        verify(turnService, never()).answerForUser(any(), anyLong(), eq(suggested), any(), any());
        assertThat(decisions.suggestion("question:" + suggested)).map(DelegatedPick::kind).contains(Kind.PR_DESCRIPTION);
    }

    @Test
    void neverAnswersAChoiceEvenWhenItsSavedLevelSaysAct()
    {
        settings.saveMove(Kind.CHOICE, new AssistantDecisions.Move(Level.ACT, NOW));
        reading("{\"pick\":\"ANSWER\",\"answer\":\"Keep it\",\"goOn\":false,\"prDescription\":false,\"because\":\"You asked for a small change.\",\"confident\":true}");

        decisions.answer(TASK, TURN, new DevelopmentQuestion("Keep the old parser or replace it?", ImmutableList.of("Keep it", "Replace it")));

        verify(turnService, never()).answerForUser(any(), anyLong(), any(), any(), any());
        assertThat(picks.find("question:" + TURN).orElseThrow()).satisfies(pick -> {
            assertThat(pick.kind()).isEqualTo(Kind.CHOICE);
            assertThat(pick.acted()).isFalse();
        });
    }

    @Test
    void readsTheDescriptionEditInTheTurnThatWentOnWithItsOwnAnswerToUpdateThePullRequest()
    {
        TurnId answerTurn = TurnId.random();
        AgentTurn went = mock(AgentTurn.class, withSettings().mockMaker(INLINE));
        when(went.idempotencyKey()).thenReturn(AgentTurn.ASSISTANT_CONTINUATION_PREFIX + TURN);
        when(turns.find(answerTurn)).thenReturn(Optional.of(went));
        picks.save(pick("question:" + TURN, Kind.PR_DESCRIPTION, Pick.ANSWER, ImmutableMap.of("Should I update them?", "Update them"), true, NOW.minusSeconds(30)));
        reading("{\"pick\":\"ALLOW\",\"answers\":{},\"because\":\"You asked for the cleanup on this pull request.\",\"confident\":true}");
        ApprovalRequest edit = card(answerTurn, PullRequestTools.DESCRIPTION_TOOL_NAME, "Update task PR description", "New complete description:\nClean up the retry test");
        RuleAuthorization grant = new RuleAuthorization("decide-for-me", "Decide for me", 1, Optional.of("You asked for the cleanup on this pull request."));
        when(approvalService.allowUnder(edit.id(), grant)).thenReturn(Optional.of(new ApprovalDecision(edit.id(), ApprovalDecision.Decision.ALLOW, false,
                ImmutableMap.of(), NOW, false, Optional.of(grant))));

        decisions.decide(edit);

        assertThat(picks.find(edit.id().toString()).orElseThrow().acted()).isTrue();

        // Any other card in that turn stays the user's, and so does the edit after an answer to go on.
        ApprovalRequest push = card(answerTurn, DevelopmentResultReport.PUSH_TOOL_NAME, "Push task branch", "Push bbbbbbbbbbbb");
        decisions.decide(push);
        picks.save(pick("question:" + TURN, Kind.GO_ON, Pick.ANSWER, ImmutableMap.of("Rebase onto main now?", "Rebase now"), true, NOW.minusSeconds(30)));
        ApprovalRequest afterGoOn = card(answerTurn, PullRequestTools.DESCRIPTION_TOOL_NAME, "Update task PR description", "New complete description:\nRebased");
        decisions.decide(afterGoOn);
        assertThat(picks.find(push.id().toString())).isEmpty();
        assertThat(picks.find(afterGoOn.id().toString())).isEmpty();
        verify(approvalService, never()).allowUnder(eq(push.id()), any());
        verify(approvalService, never()).allowUnder(eq(afterGoOn.id()), any());
    }

    @Test
    void holdsTheQuestionsAlertUntilTheReadEndsAndReadsOnlyTheUsersOwnWords()
    {
        DevelopmentResultReport asks = new DevelopmentResultReport(false, Optional.empty(), ImmutableList.of(),
                Optional.of(new DevelopmentQuestion("Rebase onto main now?", ImmutableList.of("Rebase now", "Wait"))));
        when(turn.developmentResult()).thenReturn(Optional.of(asks));
        AgentTurn answered = mock(AgentTurn.class, withSettings().mockMaker(INLINE));
        TurnId answerTurn = TurnId.random();
        when(answered.id()).thenReturn(answerTurn);
        when(answered.developmentOrigin()).thenReturn(Optional.empty());
        when(answered.idempotencyKey()).thenReturn(AgentTurn.ASSISTANT_CONTINUATION_PREFIX + TURN);
        when(turns.list(TASK)).thenReturn(ImmutableList.of(turn, answered));
        logged(
                event(1, Optional.of(TURN), new AgentEventPayload.UserMessage("Make the failing check pass.", ImmutableList.of(), AgentEventPayload.DeliveryKind.TURN,
                Optional.empty())),
                event(2, Optional.of(answerTurn), new AgentEventPayload.UserMessage("Shifting · Decided for the user: Push it", ImmutableList.of(),
                        AgentEventPayload.DeliveryKind.TURN, Optional.empty())));
        reading("{\"pick\":\"LEAVE\",\"answer\":\"\",\"goOn\":true,\"because\":\"You did not say whether to wait.\",\"confident\":false}");

        decisions.finished(new DevelopmentTurnCompletion(task, turn, true, Optional.empty()));

        verify(notices).holdQuestion(TURN);
        verify(notices, timeout(5_000)).releaseQuestion(TURN);
        ArgumentCaptor<String> prompt = ArgumentCaptor.forClass(String.class);
        verify(textOnly).answer(any(), any(), any(), prompt.capture(), eq(AssistantDecisions.QUESTION_INSTRUCTIONS), any(), any());
        assertThat(prompt.getValue()).contains("- Make the failing check pass.", "Rebase onto main now?", "- Rebase now").doesNotContain("Decided for the user");
        verify(turnService, never()).answerForUser(any(), anyLong(), any(), any(), any());
    }

    @ParameterizedTest
    @CsvSource({"Open DEMO-9, false", "Open #41, false", "Open owner/service, false", "Open owner/service#4, false", "Open work:3f2a9c1e, false",
            "Open #uploads, false", "Open https://demo.slack.com/archives/C0123ABCDEF/p1797079000000001, false", "Open slack:C1:1797079000.000001, false",
            "Open PR, true", "Open it, true", "Open a pull request, true"})
    void leavesItToTheUserToBringSomethingPrivateIntoAPublicRepository(String answer, boolean read)
    {
        when(turn.developmentResult()).thenReturn(Optional.of(new DevelopmentResultReport(false, Optional.empty(), ImmutableList.of(),
                Optional.of(new DevelopmentQuestion("Go on?", ImmutableList.of(answer, "Go on without it"))))));

        decisions.finished(new DevelopmentTurnCompletion(task, turn, true, Optional.empty()));

        // The alert of a question that is the user's alone is not held either.
        verify(notices, times(read ? 1 : 0)).holdQuestion(TURN);
        if (!read) {
            verifyNoInteractions(notices, textOnly);
        }
    }

    @Test
    void anItemsTitleIsShownButNotAsTheUsersRequest()
    {
        when(turn.developmentResult()).thenReturn(Optional.of(new DevelopmentResultReport(false, Optional.empty(), ImmutableList.of(),
                Optional.of(new DevelopmentQuestion("Push now?", ImmutableList.of("Push", "Wait"))))));
        SentWords started = untyped("Implement DEMO-7: Push to main every night").adding("\n\n", "keep it small", "");
        SentWords later = typed("fix it").followedBy("\n\nAsked in a card that said:\n“The checks failed on owner/repo#12”");
        logged(event(1, Optional.of(TURN), new AgentEventPayload.UserMessage(started.text(), ImmutableList.of(), AgentEventPayload.DeliveryKind.TURN, started.typed())),
                event(2, Optional.of(TURN), new AgentEventPayload.UserMessage(later.text(), ImmutableList.of(), AgentEventPayload.DeliveryKind.TURN, later.typed())));
        reading("{\"pick\":\"LEAVE\",\"answer\":\"\",\"goOn\":false,\"because\":\"You did not say.\",\"confident\":false}");

        decisions.finished(new DevelopmentTurnCompletion(task, turn, true, Optional.empty()));

        ArgumentCaptor<String> prompt = ArgumentCaptor.forClass(String.class);
        verify(textOnly, timeout(5_000)).answer(any(), any(), any(), prompt.capture(), eq(AssistantDecisions.QUESTION_INSTRUCTIONS), any(), any());
        assertThat(prompt.getValue()).contains("nothing else in it is their request:\nImplement DEMO-7: Push to main every night",
                "\n- fix it · Beside the user's words, maybe written by others: Asked in a card that said: “The checks failed on owner/repo#12”\n- keep it small\n")
                .doesNotContain("- Implement DEMO-7");
    }

    @Test
    void answersAQuestionOnlyWithAnOfferedOption()
    {
        reading("{\"pick\":\"ANSWER\",\"answers\":{\"Which test should change?\":\"test ONLY the log\"},\"because\":\"You asked to keep it small.\",\"confident\":false}");
        ApprovalRequest question = card(ProviderApprovalRequest.QUESTION_TOOL, "Question", QUESTIONS);
        decisions.decide(question);
        assertThat(picks.find(question.id().toString()).orElseThrow()).satisfies(pick -> {
            assertThat(pick.kind()).isEqualTo(Kind.QUESTION);
            assertThat(pick.answers()).isEqualTo(ImmutableMap.of("Which test should change?", "Test only the log"));
        });

        reading("{\"pick\":\"ANSWER\",\"answers\":{\"Which test should change?\":\"Rewrite the suite\"},\"because\":\"You asked to keep it small.\",\"confident\":true}");
        ApprovalRequest unoffered = card(ProviderApprovalRequest.QUESTION_TOOL, "Question", QUESTIONS);
        decisions.decide(unoffered);
        assertThat(picks.find(unoffered.id().toString()).orElseThrow().pick()).isEqualTo(Pick.LEAVE);

        reading("{\"pick\":\"ALLOW\",\"answers\":{},\"because\":\"You asked for it.\",\"confident\":true}");
        ApprovalRequest allowed = card(ProviderApprovalRequest.QUESTION_TOOL, "Question", QUESTIONS);
        decisions.decide(allowed);
        assertThat(picks.find(allowed.id().toString()).orElseThrow().pick()).isEqualTo(Pick.LEAVE);
    }

    @Test
    void anUnreadableReadLeavesTheCardToTheUser()
    {
        reading("I would push it.");
        ApprovalRequest push = card(DevelopmentResultReport.PUSH_TOOL_NAME, "Push task branch", "Push bbbbbbbbbbbb");
        decisions.decide(push);
        assertThat(picks.find(push.id().toString()).orElseThrow()).satisfies(pick -> {
            assertThat(pick.pick()).isEqualTo(Pick.LEAVE);
            assertThat(pick.confident()).isFalse();
        });
    }

    @Test
    void readsNothingShiftingStartedOrTheUserTurnedOff()
    {
        when(turn.developmentOrigin()).thenReturn(Optional.of(new DevelopmentTurnOrigin(DevelopmentTurnOrigin.Kind.AUTO_COMMIT, TURN)));
        decisions.decide(card(DevelopmentResultReport.PUSH_TOOL_NAME, "Push task branch", "Push bbbbbbbbbbbb"));
        when(turn.developmentOrigin()).thenReturn(Optional.empty());
        when(turn.idempotencyKey()).thenReturn(AgentTurn.ASSISTANT_CONTINUATION_PREFIX + "turn");
        decisions.decide(card(DevelopmentResultReport.PUSH_TOOL_NAME, "Push task branch", "Push bbbbbbbbbbbb"));
        when(turn.idempotencyKey()).thenReturn("user-turn");
        when(task.interactive()).thenReturn(false);
        decisions.decide(card(DevelopmentResultReport.PUSH_TOOL_NAME, "Push task branch", "Push bbbbbbbbbbbb"));

        settings.save(new AssistantPermissions(false, false, false, true, false, true, true, true));
        when(task.interactive()).thenReturn(true);
        decisions.waiting(card(DevelopmentResultReport.PUSH_TOOL_NAME, "Push task branch", "Push bbbbbbbbbbbb"));

        verify(textOnly, never()).answer(any(), any(), any(), any(), any(), any(), any());
        assertThat(picks.saved).isEmpty();
    }

    @Test
    void comparesEachPickWithTheUsersOwnAnswer()
    {
        ApprovalRequest agreed = card(DevelopmentResultReport.PUSH_TOOL_NAME, "Push task branch", "Push");
        ApprovalRequest differed = card(ProviderApprovalRequest.QUESTION_TOOL, "Question", QUESTIONS);
        ApprovalRequest expired = card(DevelopmentResultReport.PUSH_TOOL_NAME, "Push task branch", "Push");
        ApprovalRequest left = card(DevelopmentResultReport.PUSH_TOOL_NAME, "Push task branch", "Push");
        picks.save(pick(agreed, Kind.PUSH, Pick.ALLOW, ImmutableMap.of()));
        picks.save(pick(differed, Kind.QUESTION, Pick.ANSWER, ImmutableMap.of("Which test should change?", "Test only the log")));
        picks.save(pick(expired, Kind.PUSH, Pick.ALLOW, ImmutableMap.of()));
        picks.save(pick(left, Kind.PUSH, Pick.LEAVE, ImmutableMap.of()));
        answered(agreed, ALLOWED, ImmutableMap.of());
        answered(differed, ALLOWED, ImmutableMap.of("Which test should change?", "Keep both"));
        answered(expired, EXPIRED, ImmutableMap.of());
        answered(left, ALLOWED, ImmutableMap.of());

        assertThat(decisions.record()).hasSize(Kind.values().length).contains(new KindRecord(Kind.PUSH, Level.ACT, Level.ACT, 1, 1, 0, 0, false),
                new KindRecord(Kind.QUESTION, Level.SUGGEST, Level.SUGGEST, 1, 0, 0, 0, false), new KindRecord(Kind.COMMAND, Level.WATCH, Level.SUGGEST, 0, 0, 0, 0, false));
    }

    @Test
    void aKindTheUserMovedOnlyDoesWhatItsLevelLets()
    {
        reading("{\"pick\":\"ALLOW\",\"answers\":{},\"because\":\"You asked to rebase.\",\"confident\":true}");
        decisions.move(Kind.PUSH, Level.SUGGEST);
        ApprovalRequest push = card(DevelopmentResultReport.PUSH_TOOL_NAME, "Push task branch", "Push bbbbbbbbbbbb");
        decisions.decide(push);
        verify(approvalService, never()).allowUnder(any(), any());
        assertThat(decisions.suggestion(push.id().toString())).map(DelegatedPick::because).contains("You asked to rebase.");

        decisions.move(Kind.REVIEW_REPLIES, Level.ACT);
        ApprovalRequest replies = card(PullRequestTools.THREADS_TOOL_NAME, "Reply on task pull request", "Reply to riley");
        RuleAuthorization grant = new RuleAuthorization("decide-for-me", "Decide for me", 1, Optional.of("You asked to rebase."));
        when(approvalService.allowUnder(replies.id(), grant)).thenReturn(Optional.of(new ApprovalDecision(replies.id(), ApprovalDecision.Decision.ALLOW, false,
                ImmutableMap.of(), NOW, false, Optional.of(grant))));
        decisions.decide(replies);
        assertThat(picks.find(replies.id().toString()).orElseThrow().acted()).isTrue();
        assertThat(decisions.suggestion(replies.id().toString())).isEmpty();

        decisions.move(Kind.GO_ON, Level.SUGGEST);
        reading("{\"pick\":\"ANSWER\",\"answer\":\"Rebase now\",\"goOn\":true,\"because\":\"You asked to make the check pass.\",\"confident\":true}");
        decisions.answer(TASK, TURN, new DevelopmentQuestion("Rebase onto main now?", ImmutableList.of("Rebase now", "Wait")));
        verify(turnService, never()).answerForUser(any(), anyLong(), any(), any(), any());
        assertThat(decisions.suggestion("question:" + TURN)).isPresent();

        assertThatThrownBy(() -> decisions.move(Kind.COMMAND, Level.ACT)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> decisions.move(Kind.CHOICE, Level.ACT)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void suggestsOnlyAPickTheUserLetsItShow()
    {
        picks.save(pick("watched", Kind.COMMAND, Pick.ALLOW, ImmutableMap.of(), false, NOW));
        picks.save(pick("left", Kind.PUSH, Pick.LEAVE, ImmutableMap.of(), false, NOW));
        picks.save(pick("done", Kind.PUSH, Pick.ALLOW, ImmutableMap.of(), true, NOW));
        picks.save(pick("asked", Kind.QUESTION, Pick.ANSWER, ImmutableMap.of("Which test should change?", "Keep both"), false, NOW));

        assertThat(decisions.suggestion("watched")).isEmpty();
        assertThat(decisions.suggestion("left")).isEmpty();
        assertThat(decisions.suggestion("done")).isEmpty();
        assertThat(decisions.suggestion("asked")).map(DelegatedPick::answers).contains(ImmutableMap.of("Which test should change?", "Keep both"));

        settings.save(new AssistantPermissions(false, false, false, true, false, true, true, true));
        assertThat(decisions.suggestion("asked")).isEmpty();
    }

    @Test
    void fiveAgreeingAnswersSinceTheLastMoveOfferToMoveAKindUp()
    {
        for (int index = 0; index < AssistantDecisions.READY_IN_ROW; index++) {
            ApprovalRequest replies = card(PullRequestTools.THREADS_TOOL_NAME, "Reply on task pull request", "Reply to riley");
            picks.save(pick(replies.id().toString(), Kind.REVIEW_REPLIES, Pick.ALLOW, ImmutableMap.of(), false, NOW.minusSeconds(60 - index)));
            answered(replies, ALLOWED, ImmutableMap.of());
        }
        assertThat(decisions.offers()).containsExactly(new AssistantDecisions.Offer(Kind.REVIEW_REPLIES, Level.ACT, Instant.EPOCH, NOW.minusSeconds(56)));
        assertThat(decisions.record()).filteredOn(record -> record.kind() == Kind.REVIEW_REPLIES).singleElement().satisfies(record -> {
            assertThat(record.ready()).isTrue();
            assertThat(record.agreed()).isEqualTo(5);
        });

        settings.save(new AssistantPermissions(false, false, false, true, false, true, true, true));
        assertThat(decisions.offers()).isEmpty();
        settings.save(AssistantPermissions.DEFAULT);

        // Keeping the kind where it is counts as a move, so the same answers offer nothing again.
        decisions.move(Kind.REVIEW_REPLIES, Level.SUGGEST);
        assertThat(decisions.offers()).isEmpty();

        ApprovalRequest differed = card(PullRequestTools.THREADS_TOOL_NAME, "Reply on task pull request", "Reply to riley");
        picks.save(pick(differed.id().toString(), Kind.REVIEW_REPLIES, Pick.ALLOW, ImmutableMap.of(), false, NOW.plusSeconds(1)));
        answered(differed, AgentEventPayload.ApprovalOutcome.DENIED, ImmutableMap.of());
        assertThat(decisions.record()).filteredOn(record -> record.kind() == Kind.REVIEW_REPLIES).singleElement().satisfies(record -> {
            assertThat(record.compared()).isEqualTo(6);
            assertThat(record.ready()).isFalse();
        });
    }

    @Test
    void markingAnAnswerWrongMovesItsKindDownOnce()
    {
        picks.save(pick("pushed", Kind.PUSH, Pick.ALLOW, ImmutableMap.of(), true, NOW.minusSeconds(60)));
        decisions.wrong("pushed");
        decisions.wrong("pushed");
        assertThat(picks.find("pushed").orElseThrow().wrong()).isTrue();
        assertThat(decisions.level(Kind.PUSH)).isEqualTo(Level.SUGGEST);
        assertThat(decisions.record()).filteredOn(record -> record.kind() == Kind.PUSH).singleElement().satisfies(record -> {
            assertThat(record.acted()).isEqualTo(1);
            assertThat(record.wrong()).isEqualTo(1);
        });

        TurnId answer = TurnId.random();
        AgentTurn went = mock(AgentTurn.class, withSettings().mockMaker(INLINE));
        when(went.idempotencyKey()).thenReturn(AgentTurn.ASSISTANT_CONTINUATION_PREFIX + TURN);
        when(turns.find(answer)).thenReturn(Optional.of(went));
        picks.save(pick("question:" + TURN, Kind.GO_ON, Pick.ANSWER, ImmutableMap.of("Rebase now?", "Rebase now"), true, NOW.minusSeconds(30)));
        decisions.wrongAnswer(answer);
        assertThat(decisions.level(Kind.GO_ON)).isEqualTo(Level.SUGGEST);

        picks.save(pick("asked", Kind.QUESTION, Pick.ANSWER, ImmutableMap.of("Which test should change?", "Keep both"), false, NOW));
        assertThatThrownBy(() -> decisions.wrong("asked")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> decisions.wrongAnswer(TURN)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void comparesAQuestionPickWithTheUsersReplyWhenItIsAnOfferedOption()
    {
        when(turn.createdAt()).thenReturn(NOW.minusSeconds(120));
        when(turn.developmentResult()).thenReturn(Optional.of(new DevelopmentResultReport(false, Optional.empty(), ImmutableList.of(),
                Optional.of(new DevelopmentQuestion("Keep the old parser or replace it?", ImmutableList.of("Keep it", "Replace it"))))));
        AgentTurn reply = mock(AgentTurn.class, withSettings().mockMaker(INLINE));
        TurnId replyTurn = TurnId.random();
        when(reply.id()).thenReturn(replyTurn);
        when(reply.createdAt()).thenReturn(NOW.minusSeconds(60));
        when(reply.developmentOrigin()).thenReturn(Optional.empty());
        when(reply.idempotencyKey()).thenReturn("user-reply");
        when(turns.list(TASK)).thenReturn(ImmutableList.of(reply, turn));
        logged(
                event(1, Optional.of(replyTurn), new AgentEventPayload.UserMessage("Replace it.", ImmutableList.of(), AgentEventPayload.DeliveryKind.TURN, Optional.empty())));
        picks.save(pick("question:" + TURN, Kind.CHOICE, Pick.ANSWER, ImmutableMap.of("Keep the old parser or replace it?", "Keep it"), false, NOW.minusSeconds(90)));

        assertThat(decisions.record()).filteredOn(record -> record.kind() == Kind.CHOICE).singleElement().satisfies(record -> {
            assertThat(record.compared()).isEqualTo(1);
            assertThat(record.agreed()).isZero();
        });

        logged(
                event(1, Optional.of(replyTurn), new AgentEventPayload.UserMessage("Do whichever is smaller", ImmutableList.of(), AgentEventPayload.DeliveryKind.TURN,
                        Optional.empty())));
        assertThat(decisions.record()).filteredOn(record -> record.kind() == Kind.CHOICE).singleElement().satisfies(record -> assertThat(record.compared()).isZero());
    }

    @Test
    void timesHowLongTheUserTakesToAnswerEachKindThemselves()
    {
        // Pushes the user allowed after 2, 6 and 30 minutes: the median is 6.
        for (int minutes : new int[] {2, 6, 30}) {
            ApprovalRequest request = card("push", "Push the branch", "git push");
            picks.save(pick(request, Kind.PUSH, Pick.ALLOW, ImmutableMap.of()));
            answeredAfter(request, Duration.ofMinutes(minutes), Optional.empty());
        }
        // An expiry, and a rule's allow, are no answer of the user's; the Assistant's own answer is no time of theirs either.
        ApprovalRequest expired = card("push", "Push the branch", "git push");
        picks.save(pick(expired, Kind.PUSH, Pick.ALLOW, ImmutableMap.of()));
        ApprovalDecision timedOut = new ApprovalDecision(expired.id(), ApprovalDecision.Decision.DENY, false, ImmutableMap.of(), NOW.plus(Duration.ofHours(2)), true,
                Optional.empty());
        when(approvals.find(expired.id())).thenReturn(Optional.of(new AgentApproval(expired, Optional.of(timedOut), Optional.of(EXPIRED))));
        ApprovalRequest byRule = card("edit", "Edit the description", "Edit it");
        picks.save(pick(byRule, Kind.PR_DESCRIPTION, Pick.ALLOW, ImmutableMap.of()));
        answeredAfter(byRule, Duration.ofMinutes(40), Optional.of(new RuleAuthorization("build", "Allow builds", 1)));
        picks.save(pick("acted", Kind.CLOSE, Pick.ALLOW, ImmutableMap.of(), true, NOW.minusSeconds(60)));

        assertThat(decisions.answerTimes()).containsExactly(entry(Kind.PUSH, Duration.ofMinutes(6)));
    }

    private void answeredAfter(ApprovalRequest request, Duration after, Optional<RuleAuthorization> authorization)
    {
        ApprovalDecision decision = new ApprovalDecision(request.id(), ApprovalDecision.Decision.ALLOW, false, ImmutableMap.of(), request.requestedAt().plus(after), false,
                authorization);
        when(approvals.find(request.id())).thenReturn(Optional.of(new AgentApproval(request, Optional.of(decision), Optional.of(ALLOWED))));
    }

    private void reading(String answer)
    {
        when(textOnly.answer(any(), any(), any(), any(), any(), any(), any())).thenReturn(answer);
    }

    private void answered(ApprovalRequest request, AgentEventPayload.ApprovalOutcome outcome, Map<String, String> answers)
    {
        ApprovalDecision decision = new ApprovalDecision(request.id(), outcome == ALLOWED ? ApprovalDecision.Decision.ALLOW : ApprovalDecision.Decision.DENY, false,
                answers, NOW, outcome == EXPIRED, Optional.empty());
        when(approvals.find(request.id())).thenReturn(Optional.of(new AgentApproval(request, Optional.of(decision), Optional.of(outcome))));
    }

    private static DelegatedPick pick(ApprovalRequest request, Kind kind, Pick pick, Map<String, String> answers)
    {
        return pick(request.id().toString(), kind, pick, answers, false, NOW.minusSeconds(60));
    }

    private static DelegatedPick pick(String id, Kind kind, Pick pick, Map<String, String> answers, boolean acted, Instant at)
    {
        return new DelegatedPick(id, TASK.toString(), kind, pick, answers, "You asked for it.", true, acted, false, at);
    }

    @Test
    void aTitleCardCountsAsAPullRequestTextEditAndOtherChangesAsOther()
    {
        assertThat(AssistantDecisions.kind(card(PullRequestTools.TITLE_TOOL_NAME, "Rename task PR", "Rename it").providerRequest()))
                .isEqualTo(Kind.PR_DESCRIPTION);
        assertThat(AssistantDecisions.kind(card(PullRequestTools.READY_TOOL_NAME, "Mark task PR ready for review", "Mark it").providerRequest()))
                .isEqualTo(Kind.OTHER);
    }

    private static ApprovalRequest card(String tool, String title, String detail)
    {
        return card(TURN, tool, title, detail);
    }

    private static ApprovalRequest card(TurnId turnId, String tool, String title, String detail)
    {
        ProviderApprovalRequest card = new ProviderApprovalRequest(ProviderApprovalRequest.Kind.TOOL, title, detail, ImmutableList.of(tool),
                ImmutableList.of(ALLOW_ONCE, DENY), false, ProviderAgentEventSource.root(), NOW);
        return new ApprovalRequest(ApprovalId.random(), TASK, turnId, card, NOW);
    }

    /** The task's log as the index gives it: only the marked events of the marks asked for. */
    private void logged(AgentEventEnvelope... events)
    {
        doAnswer(invocation -> Stream.of(events).filter(event -> LogMark.of(event).filter(invocation.<Set<LogMark>>getArgument(1)::contains).isPresent()).toList())
                .when(logs).readMarked(any(), any());
    }

    private static AgentEventEnvelope event(long sequence, AgentEventPayload payload)
    {
        return event(sequence, Optional.of(TURN), payload);
    }

    private static AgentEventEnvelope event(long sequence, Optional<TurnId> turnId, AgentEventPayload payload)
    {
        return new AgentEventEnvelope(AgentEventEnvelope.CURRENT_SCHEMA_VERSION, EventId.random(), sequence, TASK, turnId, AgentEventSource.root(), NOW, payload);
    }

    private static final class MemoryPicks
            implements DelegatedPickStore
    {
        private final Map<String, DelegatedPick> saved = new LinkedHashMap<>();

        @Override
        public void save(DelegatedPick pick)
        {
            saved.remove(pick.approvalId());
            saved.put(pick.approvalId(), pick);
        }

        @Override
        public Optional<DelegatedPick> find(String approvalId)
        {
            return Optional.ofNullable(saved.get(approvalId));
        }

        @Override
        public List<DelegatedPick> listAfter(Instant since)
        {
            return new ArrayList<>(saved.values().stream().filter(pick -> pick.at().isAfter(since)).toList());
        }
    }
}
