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
package io.github.shiftinglabs.shifting.persistence.sqlite.store;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.shifting.agent.core.AgentApproval;
import io.github.shiftinglabs.shifting.agent.core.AgentConflictException;
import io.github.shiftinglabs.shifting.agent.core.AgentEventOutboxEntry;
import io.github.shiftinglabs.shifting.agent.core.AgentEventOutboxPayload;
import io.github.shiftinglabs.shifting.agent.core.AgentEventPayload;
import io.github.shiftinglabs.shifting.agent.core.AgentEventSource;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskDefaults;
import io.github.shiftinglabs.shifting.agent.core.ApprovalDecision;
import io.github.shiftinglabs.shifting.agent.core.ApprovalId;
import io.github.shiftinglabs.shifting.agent.core.ApprovalRequest;
import io.github.shiftinglabs.shifting.agent.core.EventId;
import io.github.shiftinglabs.shifting.agent.core.RepositoryIdentity;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TurnId;
import io.github.shiftinglabs.shifting.agent.core.store.AgentApprovalStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentEventOutboxStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentUnitOfWork;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.AgentPermissionPolicy;
import io.github.shiftinglabs.shifting.agent.spi.ProviderAgentEventSource;
import io.github.shiftinglabs.shifting.agent.spi.ProviderApprovalRequest;
import io.github.shiftinglabs.shifting.core.domain.RuleAuthorization;
import io.github.shiftinglabs.shifting.persistence.sqlite.repository.AgentApprovalJpaRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.nio.file.Path;
import java.time.Instant;
import java.util.Optional;

import static io.github.shiftinglabs.shifting.agent.core.AgentTaskFixtures.created;
import static io.github.shiftinglabs.shifting.agent.spi.ProviderApprovalRequest.Decision.ALLOW_FOR_TASK;
import static io.github.shiftinglabs.shifting.agent.spi.ProviderApprovalRequest.Decision.ALLOW_ONCE;
import static io.github.shiftinglabs.shifting.agent.spi.ProviderApprovalRequest.Decision.DENY;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Transactional(propagation = Propagation.NOT_SUPPORTED)
class TestSqliteAgentApprovalStore
        extends AbstractTestSqliteStore
{
    private static final Instant NOW = Instant.parse("2026-09-01T00:00:00Z");

    @Autowired
    private AgentApprovalStore approvals;

    @Autowired
    private AgentEventOutboxStore outbox;

    @Autowired
    private AgentTaskStore tasks;

    @Autowired
    private AgentUnitOfWork unitOfWork;

    @Autowired
    private AgentApprovalJpaRepository repository;

    @DynamicPropertySource
    static void configureDatabase(DynamicPropertyRegistry registry)
    {
        registerSqliteProperties(registry, newDatabaseUrl("shifting-agent-approval-") + "?foreign_keys=ON", "create-drop");
    }

    @BeforeEach
    void clearApprovals()
    {
        repository.deleteAll();
    }

    @Test
    void roundTripsRequestAndResolution()
    {
        AgentApproval pending = approval(TurnId.random(), NOW, ApprovalId.random());
        approvals.insert(pending);

        assertThat(approvals.find(pending.request().id())).contains(pending);

        ApprovalDecision decision = decision(pending.request().id(), ApprovalDecision.Decision.ALLOW, NOW.plusSeconds(1));
        assertThat(approvals.resolve(pending.request().id(), decision, AgentEventPayload.ApprovalOutcome.ALLOWED)).isTrue();
        assertThat(approvals.find(pending.request().id()))
                .contains(pending.resolve(decision, AgentEventPayload.ApprovalOutcome.ALLOWED));
    }

    @Test
    void keepsWhatTheUserAnsweredAQuestionWith()
    {
        AgentApproval pending = approval(TurnId.random(), NOW, ApprovalId.random());
        approvals.insert(pending);
        ApprovalDecision answered = new ApprovalDecision(pending.request().id(), ApprovalDecision.Decision.ALLOW, false,
                ImmutableMap.of("Keep the old API?", "Keep it, and mark it deprecated"), NOW.plusSeconds(1), false);

        assertThat(approvals.resolve(pending.request().id(), answered, AgentEventPayload.ApprovalOutcome.ALLOWED)).isTrue();

        assertThat(approvals.find(pending.request().id()).flatMap(AgentApproval::decision).map(ApprovalDecision::answers))
                .contains(ImmutableMap.of("Keep the old API?", "Keep it, and mark it deprecated"));
    }

    @Test
    void retainsTheExactRuleRevisionOnInsertedAndResolvedAllowances()
    {
        for (boolean alreadyResolved : ImmutableList.of(false, true)) {
            AgentApproval pending = approval(TurnId.random(), NOW, ApprovalId.random());
            // The Assistant's own allow keeps its reason; a rule's has none.
            RuleAuthorization rule = alreadyResolved ? new RuleAuthorization("rule-1", "Allow GitHub network access", 4)
                    : new RuleAuthorization("decide-for-me", "Decide for me", 1, Optional.of("You asked to rebase onto the merged fix."));
            ApprovalDecision allowed = new ApprovalDecision(pending.request().id(), ApprovalDecision.Decision.ALLOW, false,
                    ImmutableMap.of(), NOW.plusSeconds(1), false, Optional.of(rule));
            AgentApproval resolved = pending.resolve(allowed, AgentEventPayload.ApprovalOutcome.ALLOWED);
            approvals.insert(alreadyResolved ? resolved : pending);
            if (!alreadyResolved) {
                assertThat(approvals.resolve(pending.request().id(), allowed, AgentEventPayload.ApprovalOutcome.ALLOWED)).isTrue();
            }
            assertThat(approvals.find(pending.request().id())).contains(resolved);
            assertThat(approvals.listPending(pending.request().turnId())).isEmpty();
        }
    }

    @Test
    void listsOnlyPendingApprovalsInStableOrder()
    {
        TurnId turnId = TurnId.random();
        AgentApproval second = approval(turnId, NOW.plusSeconds(2), ApprovalId.random());
        AgentApproval first = approval(turnId, NOW.plusSeconds(1), ApprovalId.random());
        AgentApproval resolved = approval(turnId, NOW, ApprovalId.random());
        AgentApproval otherTurn = approval(TurnId.random(), NOW, ApprovalId.random());
        approvals.insert(second);
        approvals.insert(first);
        approvals.insert(resolved);
        approvals.insert(otherTurn);
        ApprovalDecision denial = decision(resolved.request().id(), ApprovalDecision.Decision.DENY, NOW.plusSeconds(3));
        approvals.resolve(resolved.request().id(), denial, AgentEventPayload.ApprovalOutcome.DENIED);

        assertThat(approvals.listPending(turnId))
                .extracting(approval -> approval.request().id())
                .containsExactly(first.request().id(), second.request().id());
        assertThat(approvals.listPending(turnId, 1)).containsExactly(first);
        assertThat(approvals.listPending())
                .extracting(approval -> approval.request().id())
                .containsExactlyInAnyOrder(first.request().id(), second.request().id(), otherTurn.request().id());
    }

    @Test
    void onlyFirstResolutionWins()
    {
        AgentApproval pending = approval(TurnId.random(), NOW, ApprovalId.random());
        approvals.insert(pending);
        ApprovalDecision allowed = decision(pending.request().id(), ApprovalDecision.Decision.ALLOW, NOW.plusSeconds(1));
        ApprovalDecision denied = decision(pending.request().id(), ApprovalDecision.Decision.DENY, NOW.plusSeconds(2));

        assertThat(approvals.resolve(pending.request().id(), allowed, AgentEventPayload.ApprovalOutcome.ALLOWED)).isTrue();
        assertThat(approvals.resolve(pending.request().id(), allowed, AgentEventPayload.ApprovalOutcome.ALLOWED)).isFalse();
        assertThat(approvals.resolve(pending.request().id(), denied, AgentEventPayload.ApprovalOutcome.DENIED)).isFalse();
        assertThat(approvals.find(pending.request().id()).orElseThrow().decision()).contains(allowed);
    }

    @Test
    void rollsBackApprovalAndOutboxTogether()
    {
        AgentApproval pending = approval(TurnId.random(), NOW, ApprovalId.random());
        AgentTask task = task(pending.request().taskId());
        tasks.insert(task);
        AgentEventOutboxEntry event = requestEvent(pending, EventId.random());

        assertThatThrownBy(() -> unitOfWork.execute(() -> {
            approvals.insert(pending);
            outbox.insert(event);
            throw new IllegalStateException("failed");
        }))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("failed");

        assertThat(approvals.find(pending.request().id())).isEmpty();
        assertThat(outbox.find(event.eventId())).isEmpty();
    }

    @Test
    void rollsBackResolutionWhenOutboxInsertFails()
    {
        AgentApproval pending = approval(TurnId.random(), NOW, ApprovalId.random());
        tasks.insert(task(pending.request().taskId()));
        approvals.insert(pending);
        EventId eventId = EventId.random();
        outbox.insert(requestEvent(pending, eventId));
        ApprovalDecision decision = decision(pending.request().id(), ApprovalDecision.Decision.ALLOW, NOW.plusSeconds(1));

        assertThatThrownBy(() -> unitOfWork.execute(() -> {
            assertThat(approvals.resolve(pending.request().id(), decision, AgentEventPayload.ApprovalOutcome.ALLOWED)).isTrue();
            outbox.insert(requestEvent(pending, eventId));
            return null;
        }))
                .isInstanceOf(AgentConflictException.class)
                .hasMessageContaining(eventId.toString());

        assertThat(approvals.find(pending.request().id())).contains(pending);
    }

    @Test
    void findsATaskWideAllowOnlyForTheSameTaskAndScope()
    {
        TaskId taskId = TaskId.random();
        AgentApproval allowedForTask = scopedApproval(taskId, "git status", ApprovalId.random());
        AgentApproval stillPending = scopedApproval(taskId, "npm test", ApprovalId.random());
        AgentApproval allowedOnce = scopedApproval(taskId, "mvn verify", ApprovalId.random());
        AgentApproval otherTask = scopedApproval(TaskId.random(), "git status", ApprovalId.random());
        approvals.insert(allowedForTask);
        approvals.insert(stillPending);
        approvals.insert(allowedOnce);
        approvals.insert(otherTask);
        approvals.resolve(
                allowedForTask.request().id(),
                decision(allowedForTask.request().id(), ApprovalDecision.Decision.ALLOW, NOW.plusSeconds(1)),
                AgentEventPayload.ApprovalOutcome.ALLOWED);
        approvals.resolve(
                otherTask.request().id(),
                decision(otherTask.request().id(), ApprovalDecision.Decision.ALLOW, NOW.plusSeconds(1)),
                AgentEventPayload.ApprovalOutcome.ALLOWED);
        approvals.resolve(
                allowedOnce.request().id(),
                new ApprovalDecision(allowedOnce.request().id(), ApprovalDecision.Decision.ALLOW, false, NOW.plusSeconds(1), false),
                AgentEventPayload.ApprovalOutcome.ALLOWED);

        assertThat(approvals.hasTaskAllow(taskId, "git status")).isTrue();
        assertThat(approvals.hasTaskAllow(taskId, "npm test")).isFalse();
        assertThat(approvals.hasTaskAllow(taskId, "mvn verify")).isFalse();
        assertThat(approvals.hasTaskAllow(TaskId.random(), "git status")).isFalse();
        assertThat(approvals.listResolved(taskId)).extracting(approval -> approval.request().id())
                .containsExactlyInAnyOrder(allowedForTask.request().id(), allowedOnce.request().id());
    }

    private static AgentApproval scopedApproval(TaskId taskId, String scope, ApprovalId approvalId)
    {
        return AgentApproval.pending(new ApprovalRequest(
                approvalId,
                taskId,
                TurnId.random(),
                new ProviderApprovalRequest(
                        ProviderApprovalRequest.Kind.COMMAND,
                        "Run command",
                        scope,
                        ImmutableList.of("command:" + scope),
                        ImmutableList.of(ALLOW_ONCE, ALLOW_FOR_TASK, DENY),
                        Optional.of(scope),
                        false,
                        new ProviderAgentEventSource(Optional.of("thread-1"), Optional.empty(), Optional.empty(), Optional.of("turn-1"), Optional.of("item-1")),
                        NOW),
                NOW));
    }

    private static AgentApproval approval(TurnId turnId, Instant requestedAt, ApprovalId approvalId)
    {
        return AgentApproval.pending(new ApprovalRequest(
                approvalId,
                TaskId.random(),
                turnId,
                new ProviderApprovalRequest(
                        ProviderApprovalRequest.Kind.COMMAND,
                        "Run command",
                        "git status",
                        ImmutableList.of("command:git status"),
                        ImmutableList.of(ALLOW_ONCE, DENY),
                        false,
                        new ProviderAgentEventSource(Optional.of("thread-1"), Optional.empty(), Optional.empty(), Optional.of("turn-1"), Optional.of("item-1")),
                        requestedAt),
                requestedAt));
    }

    private static ApprovalDecision decision(ApprovalId approvalId, ApprovalDecision.Decision decision, Instant resolvedAt)
    {
        // Every allow here covers the task, so the round trip exercises the flag.
        return new ApprovalDecision(approvalId, decision, decision == ApprovalDecision.Decision.ALLOW, resolvedAt, false);
    }

    private static AgentEventOutboxEntry requestEvent(AgentApproval approval, EventId eventId)
    {
        return new AgentEventOutboxEntry(
                eventId,
                approval.request().taskId(),
                Optional.of(approval.request().turnId()),
                AgentEventSource.root(),
                new AgentEventOutboxPayload.Inline(new AgentEventPayload.ApprovalRequested(
                        approval.request().id().toString(),
                        AgentEventPayload.ApprovalKind.COMMAND,
                        "Run command",
                        "git status",
                        ImmutableList.of("run: git status"),
                        false,
                        true,
                        ImmutableList.of(AgentEventPayload.ApprovalOption.ALLOW_ONCE, AgentEventPayload.ApprovalOption.DENY))),
                NOW,
                Optional.empty());
    }

    private static AgentTask task(TaskId taskId)
    {
        return created(
                taskId,
                Optional.empty(),
                false,
                "Approval task",
                AgentLaneId.CODEX_CLI,
                new RepositoryIdentity("shifting", "sample"),
                Path.of("/tmp/shifting-approval-" + taskId),
                AgentTaskDefaults.forPermission(AgentPermissionPolicy.AUTO),
                NOW);
    }
}
