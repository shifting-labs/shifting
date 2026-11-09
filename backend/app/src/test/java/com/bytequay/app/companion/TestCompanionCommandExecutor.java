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
package com.bytequay.app.companion;

import com.bytequay.agent.core.AgentApproval;
import com.bytequay.agent.core.AgentApprovalService;
import com.bytequay.agent.core.AgentTurn;
import com.bytequay.agent.core.AgentTurnService;
import com.bytequay.agent.core.ApprovalId;
import com.bytequay.agent.core.ApprovalRequest;
import com.bytequay.agent.core.ResolveApprovalCommand;
import com.bytequay.agent.core.TaskId;
import com.bytequay.agent.core.TurnId;
import com.bytequay.agent.core.store.AgentApprovalStore;
import com.bytequay.agent.spi.ProviderApprovalRequest;
import com.bytequay.app.agenda.ItemTaskStarter;
import com.bytequay.app.assistant.AssistantService;
import com.bytequay.app.companion.CompanionRequestContract.ApprovalAnswer;
import com.bytequay.app.companion.CompanionRequestContract.AssistantContext;
import com.bytequay.app.companion.CompanionRequestContract.AssistantMessage;
import com.bytequay.app.companion.CompanionRequestContract.Operation;
import com.bytequay.app.companion.CompanionRequestContract.QuestionAnswer;
import com.bytequay.app.companion.CompanionRequestContract.ReplyTarget;
import com.bytequay.app.companion.CompanionRequestContract.ReplyToDecision;
import com.bytequay.app.companion.CompanionRequestContract.Request;
import com.bytequay.app.companion.CompanionRequestContract.Stop;
import com.bytequay.app.companion.CompanionRequestContract.TaskTarget;
import com.bytequay.app.review.AgentReviewService;
import com.bytequay.app.review.ReviewPublicationService;
import com.bytequay.app.service.pr.PullRequestService;
import com.bytequay.app.service.settings.SetupPreferences;
import com.bytequay.app.service.settings.SetupSettingsService;
import com.bytequay.app.workspace.WorkspaceHostingService;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockMakers;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static com.bytequay.app.companion.CompanionRequestsFixture.ACCOUNT;
import static com.bytequay.app.companion.CompanionRequestsFixture.ID;
import static com.bytequay.app.companion.CompanionRequestsFixture.MAC;
import static com.bytequay.app.companion.CompanionRequestsFixture.NOW;
import static com.bytequay.app.companion.CompanionRequestsFixture.PHONE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class TestCompanionCommandExecutor
{
    private final AssistantService assistant = mock(AssistantService.class);
    private final SetupSettingsService setup = mock(SetupSettingsService.class);
    private final AgentTurnService turns = mock(AgentTurnService.class);
    private final AgentApprovalStore approvals = mock(AgentApprovalStore.class);
    private final AgentApprovalService decisions = mock(AgentApprovalService.class);

    @Test
    void sendsAssistantWithPersistedOriginKeyAndExactPhoneContext()
            throws Exception
    {
        CompanionRequestsFixture test = new CompanionRequestsFixture();
        AssistantMessage operation = new AssistantMessage(ID, "Start the selected task", new AssistantContext(ImmutableList.of("ws:workspace"), Optional.of("ws:workspace"),
                ImmutableList.of()));
        Request request = request(operation);
        test.service.accept(CompanionRequestsFixture.signed(request));
        when(setup.preferences()).thenReturn(new SetupPreferences(SetupPreferences.Step.COMPLETE, true));
        when(assistant.send(anyString(), anyString(), any(), any(), anyString())).thenReturn("message-id");
        assertThat(executor(test).execute(request, test.rows.get(ID)).result().id()).isEqualTo("message-id");
        verify(assistant).send(ID, operation.text(), operation.context().visibleReferences(), operation.context().onScreenReference(), "companion:" + ID);
    }

    @Test
    void disabledAssistantIsRefusedBeforeAnyMessageIsAccepted()
            throws Exception
    {
        CompanionRequestsFixture test = new CompanionRequestsFixture();
        Request request = request(new AssistantMessage(ID, "Hello", new AssistantContext(ImmutableList.of(), Optional.empty(), ImmutableList.of())));
        test.service.accept(CompanionRequestsFixture.signed(request));
        when(setup.preferences()).thenReturn(new SetupPreferences(SetupPreferences.Step.COMPLETE, false));
        assertThatThrownBy(() -> executor(test).execute(request, test.rows.get(ID))).isInstanceOf(CompanionCommandExecutor.Refused.class)
                .hasMessage("Enable Assistant on the Mac before sending a message");
        verifyNoInteractions(assistant);
    }

    @Test
    void stopsOnlyTheNamedAssistantReplyAndRejectsAnotherTasksTurn()
            throws Exception
    {
        CompanionRequestsFixture test = new CompanionRequestsFixture();
        Request request = request(new Stop(new ReplyTarget(ID, "observed-message")));
        test.service.accept(CompanionRequestsFixture.signed(request));
        executor(test).execute(request, test.rows.get(ID));
        verify(assistant).stopReply(ID, "observed-message");
        verify(assistant, never()).stop(anyString());
        AgentTurn turn = mock(AgentTurn.class, withSettings().mockMaker(MockMakers.INLINE));
        when(turn.taskId()).thenReturn(TaskId.valueOf(PHONE));
        when(turns.get(any())).thenReturn(turn);
        assertThatThrownBy(() -> executor(test).execute(request(new Stop(new TaskTarget(ID, MAC))), test.rows.get(ID)))
                .isInstanceOf(CompanionCommandExecutor.Refused.class);
        verify(turns, never()).cancel(any());
    }

    @Test
    void answersOnlyTheExactLiveDecisionAndMapsStableQuestionIdsToCurrentText()
            throws Exception
    {
        CompanionRequestsFixture test = new CompanionRequestsFixture();
        ProviderApprovalRequest card = mock(ProviderApprovalRequest.class, withSettings().mockMaker(MockMakers.INLINE));
        when(card.requestedPermissions()).thenReturn(ImmutableList.of(ProviderApprovalRequest.QUESTION_TOOL));
        when(card.availableDecisions()).thenReturn(ImmutableList.of(ProviderApprovalRequest.Decision.ALLOW_ONCE, ProviderApprovalRequest.Decision.DENY));
        when(card.detail()).thenReturn("{\"questions\":[{\"question\":\"Which option?\",\"multiSelect\":false,\"options\":[{\"label\":\"First\"}]}]}");
        ApprovalRequest source = new ApprovalRequest(ApprovalId.valueOf(ID), TaskId.valueOf(MAC), TurnId.valueOf(PHONE), card, Instant.ofEpochMilli(NOW));
        when(approvals.find(any())).thenReturn(Optional.of(AgentApproval.pending(source)));
        String question = UUID.nameUUIDFromBytes("Which option?".getBytes(StandardCharsets.UTF_8)).toString();
        ReplyToDecision reply = new ReplyToDecision(ID, MAC, PHONE, source.expiresAt().toEpochMilli(), new QuestionAnswer(ImmutableMap.of(question, "First")));
        Request request = request(reply);
        test.service.accept(CompanionRequestsFixture.signed(request));
        executor(test).execute(request, test.rows.get(ID));
        ArgumentCaptor<ResolveApprovalCommand> command = ArgumentCaptor.forClass(ResolveApprovalCommand.class);
        verify(decisions).resolve(command.capture());
        assertThat(command.getValue().answers()).containsExactlyEntriesOf(ImmutableMap.of("Which option?", "First"));
        assertThat(command.getValue().forTask()).isFalse();
        ReplyToDecision stale = new ReplyToDecision(ID, MAC, PHONE, source.expiresAt().toEpochMilli() + 1, new ApprovalAnswer("deny"));
        assertThatThrownBy(() -> executor(test).execute(request(stale), test.rows.get(ID))).isInstanceOf(CompanionCommandExecutor.Refused.class);
    }

    @Test
    void rejectsIncompleteQuestionsBeforeResolvingAnything()
            throws Exception
    {
        CompanionRequestsFixture test = new CompanionRequestsFixture();
        ProviderApprovalRequest card = mock(ProviderApprovalRequest.class, withSettings().mockMaker(MockMakers.INLINE));
        when(card.requestedPermissions()).thenReturn(ImmutableList.of(ProviderApprovalRequest.QUESTION_TOOL));
        when(card.detail()).thenReturn("{\"questions\":[{\"question\":\"Current question?\"}]}");
        ApprovalRequest source = new ApprovalRequest(ApprovalId.valueOf(ID), TaskId.valueOf(MAC), TurnId.valueOf(PHONE), card, Instant.ofEpochMilli(NOW));
        when(approvals.find(any())).thenReturn(Optional.of(AgentApproval.pending(source)));
        Request request = request(new ReplyToDecision(ID, MAC, PHONE, source.expiresAt().toEpochMilli(), new QuestionAnswer(ImmutableMap.of("unknown", "Yes"))));
        test.service.accept(CompanionRequestsFixture.signed(request));
        assertThatThrownBy(() -> executor(test).execute(request, test.rows.get(ID))).isInstanceOf(CompanionCommandExecutor.Refused.class);
        verifyNoInteractions(decisions);
    }

    @Test
    void rechecksRevocationAndDeadlineAfterTurnLookupBeforeStopping()
            throws Exception
    {
        CompanionRequestsFixture test = new CompanionRequestsFixture();
        Request request = request(new Stop(new TaskTarget(MAC, PHONE)));
        test.service.accept(CompanionRequestsFixture.signed(request));
        AgentTurn turn = mock(AgentTurn.class, withSettings().mockMaker(MockMakers.INLINE));
        when(turn.taskId()).thenReturn(TaskId.valueOf(MAC));
        when(turn.id()).thenReturn(TurnId.valueOf(PHONE));
        when(turns.get(any())).thenAnswer(call -> {
            doThrow(new IllegalStateException("revoked during lookup")).when(test.pairing).authorized(anyString(), any());
            return turn;
        });
        assertThatThrownBy(() -> executor(test).execute(request, test.rows.get(ID))).isInstanceOf(CompanionCommandExecutor.Refused.class);
        verify(turns, never()).cancel(any());
        CompanionRequestsFixture expired = new CompanionRequestsFixture();
        expired.service.accept(CompanionRequestsFixture.signed(request));
        Clock clock = mock(Clock.class);
        when(clock.millis()).thenReturn(NOW);
        doAnswer(call -> {
            when(clock.millis()).thenReturn(NOW + 2000);
            return turn;
        }).when(turns).get(any());
        assertThatThrownBy(() -> executor(expired, clock).execute(request, expired.rows.get(ID))).isInstanceOf(CompanionCommandExecutor.Refused.class);
        verify(turns, never()).cancel(any());
    }

    private CompanionCommandExecutor executor(CompanionRequestsFixture test)
    {
        return executor(test, test.clock);
    }

    private CompanionCommandExecutor executor(CompanionRequestsFixture test, Clock clock)
    {
        return new CompanionCommandExecutor(assistant, setup, mock(ItemTaskStarter.class), mock(AgentReviewService.class), turns, approvals, decisions,
                mock(WorkspaceHostingService.class), mock(PullRequestService.class), mock(ReviewPublicationService.class), test.pairing,
                CompanionRequestsFixture.MAPPER, clock);
    }

    private static Request request(Operation operation)
    {
        return new Request(1, ID, PHONE, MAC, ACCOUNT, NOW, NOW + 1000, operation);
    }
}
