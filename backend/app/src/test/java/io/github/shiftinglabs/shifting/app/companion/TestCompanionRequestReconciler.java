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

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTurn;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TurnId;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTurnStore;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.AssistantContext;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.AssistantMessage;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.ContinueTask;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.PullRequestTarget;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.Request;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.StartReview;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.StartTask;
import io.github.shiftinglabs.shifting.core.domain.AssistantItem;
import io.github.shiftinglabs.shifting.core.domain.CompanionRequest;
import io.github.shiftinglabs.shifting.core.domain.GoalItemKind;
import io.github.shiftinglabs.shifting.core.domain.WorkItem;
import io.github.shiftinglabs.shifting.core.domain.WorkItemLink;
import io.github.shiftinglabs.shifting.core.store.AssistantDelivery;
import io.github.shiftinglabs.shifting.core.store.AssistantStore;
import io.github.shiftinglabs.shifting.core.store.WorkItemStore;
import org.junit.jupiter.api.Test;
import org.mockito.MockMakers;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static io.github.shiftinglabs.shifting.app.companion.CompanionRequestsFixture.ACCOUNT;
import static io.github.shiftinglabs.shifting.app.companion.CompanionRequestsFixture.ID;
import static io.github.shiftinglabs.shifting.app.companion.CompanionRequestsFixture.MAC;
import static io.github.shiftinglabs.shifting.app.companion.CompanionRequestsFixture.NOW;
import static io.github.shiftinglabs.shifting.app.companion.CompanionRequestsFixture.PHONE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class TestCompanionRequestReconciler
{
    private final WorkItemStore workItems = mock(WorkItemStore.class);
    private final AssistantStore assistant = mock(AssistantStore.class);
    private final AgentTaskStore tasks = mock(AgentTaskStore.class);
    private final AgentTurnStore turns = mock(AgentTurnStore.class);

    @Test
    void confirmsWorkStartOnlyWhenOriginalTurnAndOwnedWorkLinkBothCommitted()
            throws Exception
    {
        CompanionRequestsFixture test = new CompanionRequestsFixture();
        var operation = new CompanionRequestContract.StartWorkItem("workspace", "work", 7, new CompanionWorkItemContract.Local(), Optional.empty());
        test.service.accept(CompanionRequestsFixture.signed(new Request(1, ID, PHONE, MAC, ACCOUNT, NOW, NOW + 1000, operation)));
        test.ledger.settle(ID, CompanionRequest.State.UNCERTAIN, "Lost response after task creation", Optional.empty());
        CompanionRequestReconciler reconciler = reconciler(test);
        String key = "companion:" + ID;
        TaskId id = new TaskId(UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8)));
        AgentTask task = mock(AgentTask.class, withSettings().mockMaker(MockMakers.INLINE));
        when(task.id()).thenReturn(id);
        when(task.workspaceId()).thenReturn(Optional.of("workspace"));
        when(tasks.find(id)).thenReturn(Optional.of(task));
        AgentTurn turn = mock(AgentTurn.class, withSettings().mockMaker(MockMakers.INLINE));
        when(turn.taskId()).thenReturn(id);
        when(turns.findByIdempotencyKey(id, key)).thenReturn(Optional.of(turn));
        assertThat(reconciler.check(ID).state()).isEqualTo(CompanionRequest.State.UNCERTAIN);
        var link = TestCompanionWorkItemReader.link(GoalItemKind.TASK, id.toString(),
                WorkItemLink.taskIdentity(id.toString()));
        when(workItems.find("work")).thenReturn(Optional.of(TestCompanionWorkItemReader.item(WorkItem.State.WORKING, "Criteria",
                ImmutableList.of(link), ImmutableList.of(), ImmutableList.of())));
        assertThat(reconciler.check(ID).state()).isEqualTo(CompanionRequest.State.COMPLETED);
        assertThat(reconciler.check(ID).result().orElseThrow().id()).isEqualTo(id.toString());
        verifyNoInteractions(test.commands);
    }

    @Test
    void confirmsOriginalTaskKeyButNeverTreatsMissingHistoryAsNonExecution()
            throws Exception
    {
        CompanionRequestsFixture test = new CompanionRequestsFixture();
        test.service.accept(CompanionRequestsFixture.signed(new Request(1, ID, PHONE, MAC, ACCOUNT, NOW, NOW + 1000, new StartTask("workspace", "Start"))));
        test.ledger.settle(ID, CompanionRequest.State.UNCERTAIN, "Unknown", Optional.empty());
        CompanionRequestReconciler reconciler = reconciler(test);
        assertThat(reconciler.check(ID).state()).isEqualTo(CompanionRequest.State.UNCERTAIN);
        assertThat(reconciler.check(ID).protectedOutcome()).isTrue();
        String key = "companion:" + ID;
        TaskId id = new TaskId(UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8)));
        AgentTurn turn = mock(AgentTurn.class, withSettings().mockMaker(MockMakers.INLINE));
        when(turn.taskId()).thenReturn(id);
        AgentTask task = mock(AgentTask.class, withSettings().mockMaker(MockMakers.INLINE));
        when(task.id()).thenReturn(id);
        when(task.workspaceId()).thenReturn(Optional.of("workspace"));
        when(turns.findByIdempotencyKey(id, key)).thenReturn(Optional.of(turn));
        when(tasks.find(id)).thenReturn(Optional.of(task));
        CompanionRequest result = reconciler.check(ID);
        assertThat(result.state()).isEqualTo(CompanionRequest.State.COMPLETED);
        assertThat(result.result().orElseThrow().id()).isEqualTo(id.toString());
        assertThat(result.protectedOutcome()).isFalse();
        verifyNoInteractions(test.commands);
    }

    @Test
    void clearsFinishedReplyProtectionButRetainsUnconfirmedActionReservations()
            throws Exception
    {
        CompanionRequestsFixture test = new CompanionRequestsFixture();
        AssistantMessage operation = new AssistantMessage(ID, "Do the selected work", new AssistantContext(ImmutableList.of(), Optional.empty(), ImmutableList.of()));
        test.service.accept(CompanionRequestsFixture.signed(new Request(1, ID, PHONE, MAC, ACCOUNT, NOW, NOW + 1000, operation)));
        test.ledger.settle(ID, CompanionRequest.State.UNCERTAIN, "Unknown", Optional.empty());
        AssistantItem message = AssistantItem.user(ID, Instant.ofEpochMilli(NOW), operation.text(), ImmutableList.of(), Optional.empty(), "companion:" + ID);
        when(assistant.delivery(ID, "companion:" + ID)).thenReturn(Optional.of(new AssistantDelivery(message, true)));
        when(assistant.actions(anyString())).thenReturn(ImmutableList.of());
        CompanionRequestReconciler reconciler = reconciler(test);
        assertThat(reconciler.check(ID).state()).isEqualTo(CompanionRequest.State.COMPLETED);
        assertThat(test.rows.get(ID).protectedOutcome()).isTrue();
        test.ledger.change(ID, old -> old.actions(ImmutableMap.of("assistant-reply", "executing", "side-effect", "uncertain"), NOW));
        when(assistant.delivery(ID, "companion:" + ID)).thenReturn(Optional.of(new AssistantDelivery(message, false)));
        CompanionRequest checked = reconciler.check(ID);
        assertThat(checked.actions().get("assistant-reply")).isEqualTo("completed");
        assertThat(checked.protectedOutcome()).isTrue();
        verifyNoInteractions(tasks, turns, test.commands);
    }

    @Test
    void neverRepeatsOrGuessesAReviewStartDuringChecks()
            throws Exception
    {
        CompanionRequestsFixture test = new CompanionRequestsFixture();
        test.service.accept(CompanionRequestsFixture.signed(new Request(1, ID, PHONE, MAC, ACCOUNT, NOW, NOW + 1000,
                new StartReview(new PullRequestTarget("workspace", "1", 1, "a".repeat(40)), ImmutableList.of()))));
        test.ledger.settle(ID, CompanionRequest.State.UNCERTAIN, "Unknown", Optional.empty());
        assertThat(reconciler(test).check(ID).state()).isEqualTo(CompanionRequest.State.UNCERTAIN);
        verifyNoInteractions(assistant, tasks, turns, test.commands);
    }

    @Test
    void confirmsOnlyTheOriginalFollowUpTurnWithoutRepeatingItsDelivery()
            throws Exception
    {
        CompanionRequestsFixture test = new CompanionRequestsFixture();
        Request request = new Request(1, ID, PHONE, MAC, ACCOUNT, NOW, NOW + 1000, new ContinueTask("workspace", MAC, 7, "Follow up"));
        test.service.accept(CompanionRequestsFixture.signed(request));
        test.ledger.settle(ID, CompanionRequest.State.UNCERTAIN, "Lost response", Optional.empty());
        CompanionRequestReconciler reconciler = reconciler(test);
        AgentTask task = mock(AgentTask.class, withSettings().mockMaker(MockMakers.INLINE));
        when(task.workspaceId()).thenReturn(Optional.of("workspace"));
        when(tasks.find(TaskId.valueOf(MAC))).thenReturn(Optional.of(task));
        assertThat(reconciler.check(ID).state()).isEqualTo(CompanionRequest.State.UNCERTAIN);
        AgentTurn turn = mock(AgentTurn.class, withSettings().mockMaker(MockMakers.INLINE));
        when(turn.id()).thenReturn(TurnId.valueOf(PHONE));
        when(turn.taskId()).thenReturn(TaskId.valueOf(MAC));
        when(turns.findByIdempotencyKey(TaskId.valueOf(MAC), "companion:" + ID)).thenReturn(Optional.of(turn));
        when(task.workspaceId()).thenReturn(Optional.of("other"));
        assertThat(reconciler.check(ID).state()).isEqualTo(CompanionRequest.State.UNCERTAIN);
        when(task.workspaceId()).thenReturn(Optional.of("workspace"));
        CompanionRequest confirmed = reconciler.check(ID);
        assertThat(confirmed.state()).isEqualTo(CompanionRequest.State.COMPLETED);
        assertThat(confirmed.result()).contains(new CompanionRequest.Result("turn", PHONE, Optional.of("workspace")));
        assertThat(confirmed.protectedOutcome()).isFalse();
        assertThat(test.service.accept(CompanionRequestsFixture.signed(request)).status()).isEqualTo("completed");
        test.service.recover();
        test.service.dispatch();
        verifyNoInteractions(test.commands);
    }

    private CompanionRequestReconciler reconciler(CompanionRequestsFixture test)
    {
        when(turns.findByIdempotencyKey(any(), anyString())).thenReturn(Optional.empty());
        return new CompanionRequestReconciler(test.store, test.ledger, assistant, tasks, turns, workItems, test.clock);
    }
}
