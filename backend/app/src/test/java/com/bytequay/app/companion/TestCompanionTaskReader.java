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
import com.bytequay.agent.core.AgentTask;
import com.bytequay.agent.core.AgentTaskDefaults;
import com.bytequay.agent.core.AgentTurn;
import com.bytequay.agent.core.AgentTurnSettings;
import com.bytequay.agent.core.ApprovalId;
import com.bytequay.agent.core.ApprovalRequest;
import com.bytequay.agent.core.RepositoryIdentity;
import com.bytequay.agent.core.TaskId;
import com.bytequay.agent.core.TaskSummary;
import com.bytequay.agent.core.TurnId;
import com.bytequay.agent.core.store.AgentApprovalStore;
import com.bytequay.agent.core.store.AgentTaskStore;
import com.bytequay.agent.core.store.AgentTurnStore;
import com.bytequay.agent.core.store.QueuedInputStore;
import com.bytequay.agent.spi.AgentLaneId;
import com.bytequay.agent.spi.AgentPermissionPolicy;
import com.bytequay.agent.spi.DevelopmentResultReport;
import com.bytequay.agent.spi.ProviderAgentEventSource;
import com.bytequay.agent.spi.ProviderApprovalRequest;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import static com.bytequay.agent.core.AgentTaskFixtures.created;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TestCompanionTaskReader
{
    private static final Instant NOW = Instant.ofEpochSecond(1_800_000_000);
    private static final ObjectMapper MAPPER = new ObjectMapper().findAndRegisterModules();
    private final CompanionCatalogService catalog = mock(CompanionCatalogService.class);
    private final AgentTaskStore tasks = mock(AgentTaskStore.class);
    private final AgentTurnStore turns = mock(AgentTurnStore.class);
    private final AgentApprovalStore approvals = mock(AgentApprovalStore.class);
    private final QueuedInputStore queues = mock(QueuedInputStore.class);
    private final CompanionTaskReader reader = new CompanionTaskReader(catalog, tasks, turns, approvals, queues, MAPPER, Clock.fixed(NOW, ZoneOffset.UTC));
    private final TaskId id = TaskId.random();
    private final AgentTask task = created(id, Optional.of("workspace"), true, "Investigate the change", AgentLaneId.CODEX_CLI,
            RepositoryIdentity.valueOf("example/project"), Path.of("/tmp/private-worktree"), AgentTaskDefaults.forPermission(AgentPermissionPolicy.AUTO), NOW);
    private final AgentTurn active = turn("current");

    @Test
    void currentControlsNeverUseAHistoricalResultTurnAndOmitLocalState()
            throws Exception
    {
        when(tasks.find(id)).thenReturn(Optional.of(task));
        when(turns.findActive(id)).thenReturn(Optional.of(active));
        AgentTurn historical = turn("previous").withDevelopmentResult(new DevelopmentResultReport(true, Optional.of("Earlier result")));
        when(turns.findLatestDevelopmentResults(ImmutableSet.of(id))).thenReturn(ImmutableMap.of(id, historical));
        var result = reader.detail("workspace", id.toString());
        assertThat(result.currentTurn().orElseThrow().turnId()).isEqualTo(active.id().toString());
        assertThat(result.taskVersion()).isEqualTo(task.version());
        assertThat(result.interactive()).isTrue();
        assertThat(result.followUpAvailability()).isEqualTo("running");
        assertThat(result.latestResult().orElseThrow().turnId()).contains(historical.id().toString());
        assertThat(result.goal()).isEmpty();
        assertThat(result.currentPrompt()).isEmpty();
        assertThat(MAPPER.writeValueAsString(result)).doesNotContain("private-worktree", "permissionPolicy", "session", "providerTurn", "guidelines");
        verify(queues).pending(id, 33);
        verify(turns, never()).list(id);
        verify(queues, never()).listQueued(id);
    }

    @Test
    void completedSummaryDoesNotInventATurnOrReadinessClaim()
    {
        AgentTask completed = task.complete(new TaskSummary("Completed task result", Optional.empty(), task.metrics(), Optional.empty(), ImmutableList.of()),
                NOW, NOW.plus(Duration.ofDays(7)));
        when(tasks.find(id)).thenReturn(Optional.of(completed));
        var result = reader.detail("workspace", id.toString());
        assertThat(result.currentTurn()).isEmpty();
        assertThat(result.followUpAvailability()).isEqualTo("terminal");
        assertThat(result.latestResult()).get().satisfies(summary -> {
            assertThat(summary.text()).isEqualTo("Completed task result");
            assertThat(summary.turnId()).isEmpty();
            assertThat(summary.readyForDelivery()).isEmpty();
        });
    }

    @Test
    void refusesAnotherWorkspaceBeforeReadingTaskActivity()
    {
        when(tasks.find(id)).thenReturn(Optional.of(task));
        assertThatThrownBy(() -> reader.detail("other", id.toString())).isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        verify(turns, never()).findActive(id);
    }

    @Test
    void exposesIdleEligibilityWithoutClaimingProviderReadiness()
    {
        when(tasks.find(id)).thenReturn(Optional.of(task.withVersion(7)));
        var detail = reader.detail("workspace", id.toString());
        assertThat(detail.taskVersion()).isEqualTo(7);
        assertThat(detail.followUpAvailability()).isEqualTo("available");
        when(tasks.find(id)).thenReturn(Optional.of(task.withDevelopmentContinuation(true, NOW)));
        assertThat(reader.detail("workspace", id.toString()).followUpAvailability()).isEqualTo("automation");
    }

    @Test
    void exportsExactQuestionContextAndStableIdsForTheCurrentPendingCard()
    {
        when(tasks.find(id)).thenReturn(Optional.of(task));
        when(turns.findActive(id)).thenReturn(Optional.of(active));
        String detail = "{\"questions\":[{\"question\":\"Which option?\",\"header\":\"Choice\",\"multiSelect\":false,"
                + "\"options\":[{\"label\":\"One\",\"description\":\"First choice\"}]}]}";
        AgentApproval card = approval(detail, true, active.id());
        when(approvals.listPending(active.id(), 17)).thenReturn(ImmutableList.of(card));
        var result = reader.detail("workspace", id.toString());
        assertThat(result.decisionsUnavailable()).isFalse();
        assertThat(result.decisions()).singleElement().satisfies(value -> {
            assertThat(value.detail()).isEqualTo(detail);
            assertThat(value.sourceDeadline()).isEqualTo(card.request().expiresAt().toEpochMilli());
            assertThat(value.availableDecisions()).containsExactly("allowOnce", "deny");
            assertThat(value.questions()).singleElement().satisfies(question -> {
                assertThat(question.id()).isEqualTo(UUID.nameUUIDFromBytes("Which option?".getBytes(StandardCharsets.UTF_8)).toString());
                assertThat(question.options()).containsExactly(new CompanionTaskContract.Option("One", "First choice"));
                assertThat(question.required()).isTrue();
            });
        });
    }

    @Test
    void oversizedOrWrongTurnAuthorizationIsUnavailableInsteadOfShortened()
            throws Exception
    {
        when(tasks.find(id)).thenReturn(Optional.of(task));
        when(turns.findActive(id)).thenReturn(Optional.of(active));
        when(approvals.listPending(active.id(), 17)).thenReturn(ImmutableList.of(approval("x".repeat(70_000), false, active.id()),
                approval("Current authorization", false, TurnId.random())));
        var result = reader.detail("workspace", id.toString());
        assertThat(result.decisions()).isEmpty();
        assertThat(result.decisionsUnavailable()).isTrue();
        assertThat(result.truncated()).isTrue();
        assertThat(MAPPER.writeValueAsBytes(result).length).isLessThanOrEqualTo(128 * 1024);
    }

    private AgentTurn turn(String key)
    {
        return AgentTurn.accepted(TurnId.random(), id, key, new AgentTurnSettings(Optional.empty(), Optional.empty(), AgentPermissionPolicy.AUTO,
                Duration.ZERO, ImmutableList.of(), Optional.empty(), Optional.empty()), NOW.minusSeconds(20));
    }

    private AgentApproval approval(String detail, boolean question, TurnId turnId)
    {
        ProviderApprovalRequest card = new ProviderApprovalRequest(ProviderApprovalRequest.Kind.TOOL, "Approval", detail,
                question ? ImmutableList.of(ProviderApprovalRequest.QUESTION_TOOL) : ImmutableList.of("operation"),
                ImmutableList.of(ProviderApprovalRequest.Decision.ALLOW_ONCE, ProviderApprovalRequest.Decision.DENY), false, ProviderAgentEventSource.root(), NOW);
        return AgentApproval.pending(new ApprovalRequest(ApprovalId.random(), id, turnId, card, NOW));
    }
}
