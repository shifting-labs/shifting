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
package io.github.shiftinglabs.shifting.app.slack;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.shifting.agent.core.AgentApproval;
import io.github.shiftinglabs.shifting.agent.core.AgentEventPayload.PlanItem;
import io.github.shiftinglabs.shifting.agent.core.AgentEventPayload.PlanItemState;
import io.github.shiftinglabs.shifting.agent.core.AgentMetrics;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskDefaults;
import io.github.shiftinglabs.shifting.agent.core.AgentTurn;
import io.github.shiftinglabs.shifting.agent.core.AgentTurnSettings;
import io.github.shiftinglabs.shifting.agent.core.ApprovalId;
import io.github.shiftinglabs.shifting.agent.core.ApprovalRequest;
import io.github.shiftinglabs.shifting.agent.core.RepositoryIdentity;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TurnId;
import io.github.shiftinglabs.shifting.agent.core.TurnState;
import io.github.shiftinglabs.shifting.agent.core.store.AgentApprovalStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTurnStore;
import io.github.shiftinglabs.shifting.agent.core.store.TaskLogStore;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.AgentPermissionPolicy;
import io.github.shiftinglabs.shifting.agent.spi.AgentUnavailableException;
import io.github.shiftinglabs.shifting.agent.spi.ProviderApprovalRequest;
import io.github.shiftinglabs.shifting.agent.spi.ProviderTurnRef;
import io.github.shiftinglabs.shifting.app.agent.runtime.LaneAgents;
import io.github.shiftinglabs.shifting.app.slack.SlackHandoffView.Status;
import io.github.shiftinglabs.shifting.core.domain.SlackHandoff;
import io.github.shiftinglabs.shifting.core.store.SlackHandoffStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

import static io.github.shiftinglabs.shifting.agent.core.AgentTaskFixtures.created;
import static io.github.shiftinglabs.shifting.agent.spi.ProviderAgentEventSource.root;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TestSlackHandoffs
{
    private static final Instant NOW = Instant.ofEpochSecond(1796720300);
    private static final AgentTask TASK = created(TaskId.random(), Optional.of("ws1"), true, "Hive 403 setting", AgentLaneId.CODEX_CLI,
            new RepositoryIdentity("acme", "engine"), Path.of("/tmp/handoff-task"), AgentTaskDefaults.forPermission(AgentPermissionPolicy.AUTO), NOW);
    private static final SlackHandoff HANDOFF = new SlackHandoff("slack:C0SUPPORT:1796720000.000100", TASK.id().toString(), Optional.of("release-4.12"),
            ImmutableList.of("Is it the right setting?", "Is the 403 a bug?"), "Reproduce on release-4.12", Optional.of("Looking into it."), NOW, Optional.empty());
    private static final AgentTurn ACCEPTED = AgentTurn.accepted(TurnId.random(), TASK.id(), "handoff", new AgentTurnSettings(Optional.empty(), Optional.empty(),
            AgentPermissionPolicy.AUTO, Duration.ZERO, ImmutableList.of(), Optional.empty(), Optional.empty()), NOW);
    private static final AgentTurn RUNNING = ACCEPTED.markDeliveryStarted(NOW).running(new ProviderTurnRef("provider-turn"), Optional.empty());

    private final AgentTaskStore tasks = mock(AgentTaskStore.class);
    private final AgentTurnStore turns = mock(AgentTurnStore.class);
    private final AgentApprovalStore approvals = mock(AgentApprovalStore.class);
    private final LaneAgents lanes = mock(LaneAgents.class);
    private final SlackHandoffs handoffs = new SlackHandoffs(mock(SlackHandoffStore.class), tasks, turns, approvals, mock(TaskLogStore.class), lanes,
            mock(WorkspaceStore.class));

    @BeforeEach
    void setUp()
    {
        when(tasks.find(TASK.id())).thenReturn(Optional.of(TASK));
        when(turns.findLatest(any())).thenReturn(ImmutableMap.of());
        when(approvals.listPending(any(), eq(1))).thenReturn(ImmutableList.of());
        when(lanes.label(AgentLaneId.CODEX_CLI)).thenReturn("Codex CLI");
    }

    @Test
    void readsEachStatusFromTheTaskItsTurnAndItsApprovals()
    {
        assertThat(view().status()).isEqualTo(Status.STARTING);
        latest(ACCEPTED);
        assertThat(view().status()).isEqualTo(Status.STARTING);

        PlanItem done = new PlanItem("Reproduce the 403 — fails on 4.12 only", PlanItemState.COMPLETED);
        latest(RUNNING.withPlan(ImmutableList.of(done, new PlanItem("Time both versions", PlanItemState.IN_PROGRESS))));
        SlackHandoffView running = view();
        assertThat(running.status()).isEqualTo(Status.RUNNING);
        assertThat(running.steps()).hasSize(2).first().isEqualTo(done);
        assertThat(running.agent()).isEqualTo("Codex CLI");
        // No watched repository is found here, so the clone's name stands in.
        assertThat(running.repository()).isEqualTo("acme/engine");
        assertThat(running.branch()).contains("release-4.12");
        assertThat(running.questions()).hasSize(2);

        ApprovalId approval = ApprovalId.random();
        AgentApproval pending = AgentApproval.pending(new ApprovalRequest(approval, TASK.id(), RUNNING.id(), new ProviderApprovalRequest(
                ProviderApprovalRequest.Kind.COMMAND, "Run docker", "start a container for the repro", ImmutableList.of("docker"),
                ImmutableList.of(ProviderApprovalRequest.Decision.ALLOW_ONCE, ProviderApprovalRequest.Decision.DENY), Optional.empty(), false, root(), NOW,
                Optional.empty()), NOW));
        when(approvals.listPending(RUNNING.id(), 1)).thenReturn(ImmutableList.of(pending));
        assertThat(view().status()).isEqualTo(Status.NEEDS_YOU);
        assertThat(view().approvalId()).contains(approval.toString());
        assertThat(view().turnId()).contains(RUNNING.id().toString());
        when(approvals.listPending(RUNNING.id(), 1)).thenReturn(ImmutableList.of());

        latest(RUNNING.finish(TurnState.COMPLETED, AgentMetrics.empty(), Optional.empty(), NOW.plusSeconds(360)));
        assertThat(view().status()).isEqualTo(Status.ANSWERED);
        assertThat(view().endedAt()).contains(NOW.plusSeconds(360));

        latest(RUNNING.finish(TurnState.CANCELLED, AgentMetrics.empty(), Optional.of("Stopped by the user"), NOW.plusSeconds(60)));
        assertThat(view().status()).isEqualTo(Status.STOPPED);

        latest(RUNNING.finish(TurnState.FAILED, AgentMetrics.empty(), Optional.of("Codex is not signed in"), NOW.plusSeconds(5)));
        assertThat(view().status()).isEqualTo(Status.FAILED);
        assertThat(view().reason()).contains("Codex is not signed in");
    }

    @Test
    void namesAnAgentWhoseAccountWasRemovedPlainlyAndSkipsADeletedTask()
    {
        when(lanes.label(AgentLaneId.CODEX_CLI)).thenThrow(new AgentUnavailableException("Codex was removed"));
        assertThat(view().agent()).isEqualTo("Agent");

        when(tasks.find(TASK.id())).thenReturn(Optional.empty());
        assertThat(handoffs.view(HANDOFF)).isEmpty();
    }

    private void latest(AgentTurn turn)
    {
        when(turns.findLatest(any())).thenReturn(ImmutableMap.of(TASK.id(), turn));
    }

    private SlackHandoffView view()
    {
        return handoffs.view(HANDOFF).orElseThrow();
    }
}
