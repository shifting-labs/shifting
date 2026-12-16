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
package io.github.shiftinglabs.shifting.agent.core.impl;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.shifting.agent.core.AgentApproval;
import io.github.shiftinglabs.shifting.agent.core.AgentConflictException;
import io.github.shiftinglabs.shifting.agent.core.AgentEventEnvelope;
import io.github.shiftinglabs.shifting.agent.core.AgentEventOutboxEntry;
import io.github.shiftinglabs.shifting.agent.core.AgentEventOutboxPayload;
import io.github.shiftinglabs.shifting.agent.core.AgentEventPayload;
import io.github.shiftinglabs.shifting.agent.core.AgentEventService;
import io.github.shiftinglabs.shifting.agent.core.AgentEventTooLargeException;
import io.github.shiftinglabs.shifting.agent.core.AgentHistoryPage;
import io.github.shiftinglabs.shifting.agent.core.AgentStorageException;
import io.github.shiftinglabs.shifting.agent.core.AgentTurn;
import io.github.shiftinglabs.shifting.agent.core.AgentTurnSettings;
import io.github.shiftinglabs.shifting.agent.core.ApprovalDecision;
import io.github.shiftinglabs.shifting.agent.core.ApprovalId;
import io.github.shiftinglabs.shifting.agent.core.ApprovalRequest;
import io.github.shiftinglabs.shifting.agent.core.EventId;
import io.github.shiftinglabs.shifting.agent.core.LogMark;
import io.github.shiftinglabs.shifting.agent.core.ResolveApprovalCommand;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TurnId;
import io.github.shiftinglabs.shifting.agent.core.TurnState;
import io.github.shiftinglabs.shifting.agent.core.UnsequencedAgentEvent;
import io.github.shiftinglabs.shifting.agent.spi.AgentPermissionPolicy;
import io.github.shiftinglabs.shifting.agent.spi.DevelopmentQuestion;
import io.github.shiftinglabs.shifting.agent.spi.DevelopmentResultReport;
import io.github.shiftinglabs.shifting.agent.spi.ProviderAgentEventSource;
import io.github.shiftinglabs.shifting.agent.spi.ProviderApprovalRequest;
import io.github.shiftinglabs.shifting.agent.spi.ProviderApprovalScope;
import io.github.shiftinglabs.shifting.agent.spi.ProviderTurnRef;
import io.github.shiftinglabs.shifting.core.domain.RuleAuthorization;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.Flow;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static io.github.shiftinglabs.shifting.agent.spi.ProviderAgentEventSource.root;
import static io.github.shiftinglabs.shifting.agent.spi.ProviderApprovalRequest.Decision.ALLOW_FOR_TASK;
import static io.github.shiftinglabs.shifting.agent.spi.ProviderApprovalRequest.Decision.ALLOW_ONCE;
import static io.github.shiftinglabs.shifting.agent.spi.ProviderApprovalRequest.Decision.DENY;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.spy;

class TestDefaultAgentApprovalService
{
    private static final Instant NOW = Instant.parse("2026-08-16T00:00:00Z");

    private ScheduledExecutorService scheduler;
    private InMemoryAgentStores stores;
    private RecordingEventService eventService;
    private DefaultAgentApprovalService service;
    private final AtomicReference<Optional<RuleAuthorization>> authorization = new AtomicReference<>(Optional.empty());
    private final List<ApprovalRequest> waiting = new CopyOnWriteArrayList<>();

    @Test
    void providerApprovalMustOfferDeny()
    {
        assertThatThrownBy(() -> new ProviderApprovalRequest(
                ProviderApprovalRequest.Kind.COMMAND,
                "Run command",
                "git status",
                ImmutableList.of("command:git status"),
                ImmutableList.of(ALLOW_ONCE),
                false,
                root(),
                NOW))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("DENY");
    }

    @BeforeEach
    void setUp()
    {
        scheduler = Executors.newSingleThreadScheduledExecutor();
        stores = new InMemoryAgentStores();
        eventService = new RecordingEventService(stores);
        service = new DefaultAgentApprovalService(
                stores,
                stores,
                stores,
                stores,
                eventService,
                scheduler,
                Clock.fixed(NOW, ZoneOffset.UTC),
                new AgentRuntimeRegistry(stores, ignored -> {}, ignored -> false, true), ignored -> authorization.get(), waiting::add);
    }

    @AfterEach
    void tearDown()
    {
        scheduler.shutdownNow();
    }

    @Test
    void aRuleAllowanceIsDurableBeforeTheProviderProceedsAndNeverBecomesPending()
    {
        RuleAuthorization rule = new RuleAuthorization("rule-1", "Allow GitHub network access", 7);
        authorization.set(Optional.of(rule));
        ApprovalRequest request = networkRequest();
        eventService.approvalRequestCallback = () -> assertThat(stores.listPending()).isEmpty();

        ApprovalDecision decision = service.request(request, Duration.ofMinutes(1)).toCompletableFuture().join();

        assertThat(decision.decision()).isEqualTo(ApprovalDecision.Decision.ALLOW);
        assertThat(decision.authorization()).contains(rule);
        assertThat(decision.forTask()).isFalse();
        assertThat(stores.find(request.id()).orElseThrow().decision()).contains(decision);
        assertThat(service.listPending(request.turnId())).isEmpty();
        assertThat(eventService.events).hasSize(2);
        assertThat(eventService.events.getFirst().payload()).isInstanceOfSatisfying(AgentEventPayload.ApprovalRequested.class, event -> {
            assertThat(event.actionable()).isFalse();
            assertThat(event.availableDecisions()).isEmpty();
        });
        assertThat(eventService.events.getLast().payload()).isEqualTo(new AgentEventPayload.ApprovalResolved(
                request.id().toString(), AgentEventPayload.ApprovalOutcome.ALLOWED, false, Optional.of(rule)));
    }

    @Test
    void handsOnlyACardThatWaitsForTheUserToTheListener()
    {
        ApprovalRequest card = networkRequest();
        assertThat(service.request(card, Duration.ofMinutes(1)).toCompletableFuture()).isNotDone();
        assertThat(waiting).containsExactly(card);

        authorization.set(Optional.of(new RuleAuthorization("rule-1", "Network", 1)));
        assertThat(service.request(networkRequest(), Duration.ofMinutes(1)).toCompletableFuture()).isDone();
        assertThat(waiting).containsExactly(card);
        service.denyPending(card.turnId());
    }

    @Test
    void allowsAWaitingCardOnceUnderTheUsersGrantUnlessTheUserAnsweredFirst()
    {
        RuleAuthorization grant = new RuleAuthorization("decide-for-me", "Decide for me", 1, Optional.of("You asked to rebase onto the merged fix."));
        ApprovalRequest card = networkRequest();
        CompletableFuture<ApprovalDecision> answer = service.request(card, Duration.ofMinutes(1)).toCompletableFuture();

        assertThat(service.allowUnder(card.id(), grant)).hasValueSatisfying(decision -> assertThat(decision.authorization()).contains(grant));
        assertThat(answer.join().decision()).isEqualTo(ApprovalDecision.Decision.ALLOW);
        assertThat(eventService.events.getLast().payload()).isEqualTo(new AgentEventPayload.ApprovalResolved(
                card.id().toString(), AgentEventPayload.ApprovalOutcome.ALLOWED, false, Optional.of(grant)));
        assertThat(service.allowUnder(card.id(), grant)).isEmpty();

        ApprovalRequest denied = networkRequest();
        service.request(denied, Duration.ofMinutes(1));
        service.resolve(new ResolveApprovalCommand(denied.id(), ApprovalDecision.Decision.DENY, false, ImmutableMap.of()));
        assertThat(service.allowUnder(denied.id(), grant)).isEmpty();
        assertThat(stores.find(denied.id()).orElseThrow().decision().orElseThrow().decision()).isEqualTo(ApprovalDecision.Decision.DENY);
    }

    @Test
    void aRuleNeverAnswersAnUntypedRequestAndDoesNotCreateATaskWideGrant()
    {
        authorization.set(Optional.of(new RuleAuthorization("rule-1", "Network", 1)));
        ApprovalRequest untyped = request(TurnId.random());
        assertThat(service.request(untyped, Duration.ofMinutes(1)).toCompletableFuture()).isNotDone();
        service.denyPending(untyped.turnId());
        assertThat(service.request(networkRequest(), Duration.ofMinutes(1)).toCompletableFuture()).isDone();
        authorization.set(Optional.empty());
        ApprovalRequest afterPause = networkRequest();
        assertThat(service.request(afterPause, Duration.ofMinutes(1)).toCompletableFuture()).isNotDone();
        service.denyPending(afterPause.turnId());
    }

    @Test
    void aRuleCannotAllowARequestAfterCancellation()
    {
        authorization.set(Optional.of(new RuleAuthorization("rule-1", "Network", 1)));
        ApprovalRequest request = networkRequest();
        stores.update(stores.find(request.turnId()).orElseThrow().requestCancellation(NOW));
        assertThatThrownBy(() -> service.request(request, Duration.ofMinutes(1))).isInstanceOf(AgentConflictException.class)
                .hasMessageContaining("no longer accepts decisions");
        assertThat(stores.find(request.id())).isEmpty();
    }

    @Test
    void answeringInTheTaskSupersedesTheEarlierHoldButDoesNotGrantDeliveryOrClearANewerQuestion()
    {
        ApprovalRequest original = request(TurnId.random());
        TurnId id = original.turnId();
        var report = new DevelopmentResultReport(false, Optional.of("Two strategies."), ImmutableList.of(),
                Optional.of(new DevelopmentQuestion("Which retry strategy?", ImmutableList.of("Fixed", "Backoff"))));
        stores.update(stores.find(id).orElseThrow().withDevelopmentResult(report));
        var provider = new ProviderApprovalRequest(ProviderApprovalRequest.Kind.TOOL, "Question", "{\"questions\":[{\"question\":\"How should we retry?\"}]}",
                ImmutableList.of(ProviderApprovalRequest.QUESTION_TOOL), ImmutableList.of(ALLOW_ONCE, DENY), false, root(), NOW);
        var card = new ApprovalRequest(original.id(), original.taskId(), id, provider, NOW);
        var waiting = service.request(card, Duration.ofMinutes(1)).toCompletableFuture();
        var command = new ResolveApprovalCommand(card.id(), ApprovalDecision.Decision.ALLOW, false, ImmutableMap.of("How should we retry?", "Backoff"));
        var answer = service.resolve(command);
        assertThat(waiting).isCompletedWithValue(answer);
        assertThat(stores.find(card.id()).orElseThrow().decision()).contains(answer);
        assertThat(service.answered(card.taskId(), id, "How should we  retry")).isTrue();
        assertThat(service.answered(card.taskId(), id, "How many retries?")).isFalse();
        assertThat(stores.find(id).orElseThrow().developmentResult()).contains(new DevelopmentResultReport(false, report.message()));

        var next = new DevelopmentResultReport(false, Optional.of("Backoff selected."), ImmutableList.of(),
                Optional.of(new DevelopmentQuestion("How many retries?", ImmutableList.of("Three", "Five"))));
        stores.update(stores.find(id).orElseThrow().withDevelopmentResult(next));
        assertThat(service.resolve(command)).isEqualTo(answer);
        assertThat(stores.find(id).orElseThrow().developmentResult()).contains(next);
    }

    private ApprovalRequest networkRequest()
    {
        ApprovalRequest original = request(TurnId.random());
        ProviderApprovalRequest provider = original.providerRequest();
        return new ApprovalRequest(original.id(), original.taskId(), original.turnId(), new ProviderApprovalRequest(
                provider.kind(), provider.title(), provider.detail(), provider.requestedPermissions(), provider.availableDecisions(), provider.taskScope(),
                provider.sandboxed(), provider.source(), provider.requestedAt(), Optional.of(new ProviderApprovalScope(
                        ProviderApprovalScope.Operation.NETWORK_ACCESS, ImmutableList.of("api.github.com"), Optional.empty()))), original.requestedAt());
    }

    @Test
    void emitsAndIdempotentlyResolvesExplicitDecision()
    {
        ApprovalRequest request = request(TurnId.random());
        CompletableFuture<ApprovalDecision> future = service.request(request, Duration.ofMinutes(1))
                .toCompletableFuture();
        assertThat(stores.find(request.id())).contains(AgentApproval.pending(request));
        ResolveApprovalCommand command = new ResolveApprovalCommand(request.id(), ApprovalDecision.Decision.ALLOW, false, ImmutableMap.of());

        ApprovalDecision decision = service.resolve(command);

        assertThat(future).isCompletedWithValue(decision);
        assertThat(stores.find(request.id()).orElseThrow().decision()).contains(decision);
        assertThat(stores.outboxEntries()).allSatisfy(entry -> assertThat(entry.sequence()).isPresent());
        assertThat(service.resolve(command)).isEqualTo(decision);
        assertThat(eventService.events).hasSize(2);
        assertThat(eventService.events.getFirst()).satisfies(event -> {
            assertThat(event.taskId()).isEqualTo(request.taskId());
            assertThat(event.source().providerItemId())
                    .isEqualTo(request.providerRequest().source().providerItemId());
            assertThat(event.payload()).isInstanceOfSatisfying(
                    AgentEventPayload.ApprovalRequested.class,
                    approval -> {
                        assertThat(approval.approvalId()).isEqualTo(request.id().toString());
                        assertThat(approval.approvalKind()).isEqualTo(AgentEventPayload.ApprovalKind.COMMAND);
                        assertThat(approval.actionable()).isTrue();
                        assertThat(approval.availableDecisions()).isNotEmpty();
                    });
        });
        assertThat(eventService.events.getLast().payload()).isInstanceOfSatisfying(
                AgentEventPayload.ApprovalResolved.class,
                resolution -> {
                    assertThat(resolution.approvalId()).isEqualTo(request.id().toString());
                    assertThat(resolution.outcome()).isEqualTo(AgentEventPayload.ApprovalOutcome.ALLOWED);
                });
        assertThatThrownBy(() -> service.resolve(new ResolveApprovalCommand(request.id(), ApprovalDecision.Decision.DENY, false, ImmutableMap.of())))
                .isInstanceOf(AgentConflictException.class);
    }

    @Test
    void listsOnlyTheRequestedTurnsDurableUnresolvedApprovals()
    {
        ApprovalRequest first = request(TurnId.random());
        ApprovalRequest second = request(first.turnId());
        ApprovalRequest other = request(TurnId.random());
        service.request(first, Duration.ofMinutes(1));
        service.request(second, Duration.ofMinutes(1));
        service.request(other, Duration.ofMinutes(1));

        assertThat(service.listPending(first.turnId())).containsExactlyInAnyOrder(first, second);
        assertThat(service.listPending(other.turnId())).containsExactly(other);
        assertThat(service.listPending(TurnId.random())).isEmpty();

        service.resolve(new ResolveApprovalCommand(first.id(), ApprovalDecision.Decision.DENY, false, ImmutableMap.of()));

        assertThat(service.listPending(first.turnId())).containsExactly(second);
        assertThat(stores.find(first.id()).orElseThrow().decision()).isPresent();
        assertThat(service.listPending(other.turnId())).containsExactly(other);

        service.resolve(new ResolveApprovalCommand(second.id(), ApprovalDecision.Decision.DENY, false, ImmutableMap.of()));
        assertThat(service.listPending(first.turnId())).isEmpty();
    }

    @Test
    void hidesPendingApprovalsAsSoonAsCancellationIsRequested()
    {
        ApprovalRequest request = request(TurnId.random());
        service.request(request, Duration.ofMinutes(1));
        assertThat(service.listPending(request.turnId())).containsExactly(request);

        stores.update(stores.find(request.turnId()).orElseThrow().requestCancellation(NOW));

        assertThat(service.listPending(request.turnId())).isEmpty();
        assertThat(stores.find(request.id()).orElseThrow().pending()).isTrue();
    }

    @ParameterizedTest
    @EnumSource(value = TurnState.class, names = {"COMPLETED", "FAILED", "CANCELLED", "INTERRUPTED"})
    void hidesUnresolvedApprovalsFromEveryTerminalTurn(TurnState state)
    {
        ApprovalRequest request = request(TurnId.random());
        service.request(request, Duration.ofMinutes(1));
        AgentTurn running = stores.find(request.turnId()).orElseThrow()
                .markDeliveryStarted(NOW)
                .running(new ProviderTurnRef("provider-turn"), Optional.empty());
        stores.update(running);
        assertThat(service.listPending(request.turnId())).containsExactly(request);

        stores.update(stores.find(request.turnId()).orElseThrow().finish(
                state, running.metrics(), state == TurnState.COMPLETED ? Optional.empty() : Optional.of("turn ended"), NOW));

        assertThat(service.listPending(request.turnId())).isEmpty();
        assertThat(stores.find(request.id()).orElseThrow().pending()).isTrue();
    }

    @Test
    void timesOutToDenial()
            throws Exception
    {
        ApprovalRequest request = request(TurnId.random());

        ApprovalDecision decision = service.request(request, Duration.ofMillis(10))
                .toCompletableFuture()
                .get(5, TimeUnit.SECONDS);

        assertThat(decision.decision()).isEqualTo(ApprovalDecision.Decision.DENY);
        assertThat(decision.timedOut()).isTrue();
        assertThat(eventService.events.getLast().payload()).isInstanceOfSatisfying(
                AgentEventPayload.ApprovalResolved.class,
                resolution -> assertThat(resolution.outcome())
                        .isEqualTo(AgentEventPayload.ApprovalOutcome.EXPIRED));
        assertThatThrownBy(() -> service.resolve(new ResolveApprovalCommand(request.id(), ApprovalDecision.Decision.ALLOW, false, ImmutableMap.of())))
                .isInstanceOf(AgentConflictException.class);
    }

    @Test
    void failsProviderCallbackWhenTimeoutCannotReadDurableApproval()
    {
        ApprovalRequest request = request(TurnId.random());
        eventService.onApprovalRequest(() -> stores.failApprovalFind(new AgentStorageException("blocked approval lookup")));
        CompletableFuture<ApprovalDecision> provider = service.request(request, Duration.ofMillis(1)).toCompletableFuture();

        assertThatThrownBy(() -> provider.get(5, TimeUnit.SECONDS))
                .hasCauseInstanceOf(AgentStorageException.class)
                .hasRootCauseMessage("blocked approval lookup");
        assertThat(stores.find(request.id()).orElseThrow().pending()).isTrue();
    }

    @Test
    void exposesAndAcceptsOnlyProviderOfferedProductDecisions()
    {
        ApprovalRequest request = request(TurnId.random(), ImmutableList.of(DENY));
        service.request(request, Duration.ofMinutes(1));

        assertThat(eventService.events.getFirst().payload()).isInstanceOfSatisfying(
                AgentEventPayload.ApprovalRequested.class,
                approval -> assertThat(approval.availableDecisions())
                        .containsExactly(AgentEventPayload.ApprovalOption.DENY));
        assertThatThrownBy(() -> service.resolve(new ResolveApprovalCommand(request.id(), ApprovalDecision.Decision.ALLOW, false, ImmutableMap.of())))
                .isInstanceOf(AgentConflictException.class)
                .hasMessageContaining("not offered");

        assertThat(service.resolve(new ResolveApprovalCommand(request.id(), ApprovalDecision.Decision.DENY, false, ImmutableMap.of())).decision())
                .isEqualTo(ApprovalDecision.Decision.DENY);
    }

    @Test
    void allowForTaskAnswersTheTasksLaterRequestsWithTheSameScope()
    {
        List<ProviderApprovalRequest.Decision> decisions = ImmutableList.of(ALLOW_ONCE, ALLOW_FOR_TASK, DENY);
        ApprovalRequest first = request(TurnId.random(), decisions, Optional.of("gh issue list"));
        service.request(first, Duration.ofMinutes(1));
        assertThat(eventService.events.getFirst().payload()).isInstanceOfSatisfying(
                AgentEventPayload.ApprovalRequested.class,
                approval -> assertThat(approval.availableDecisions()).containsExactly(
                        AgentEventPayload.ApprovalOption.ALLOW_ONCE,
                        AgentEventPayload.ApprovalOption.ALLOW_FOR_TASK,
                        AgentEventPayload.ApprovalOption.DENY));

        ApprovalDecision decision = service.resolve(new ResolveApprovalCommand(first.id(), ApprovalDecision.Decision.ALLOW, true, ImmutableMap.of()));
        assertThat(decision.forTask()).isTrue();
        assertThat(eventService.events.getLast().payload()).isEqualTo(new AgentEventPayload.ApprovalResolved(
                first.id().toString(),
                AgentEventPayload.ApprovalOutcome.ALLOWED,
                true));

        // The same scope in the same task needs no card decision, and is recorded as allowed for the task.
        ApprovalRequest second = request(first.turnId(), decisions, Optional.of("gh issue list"));
        assertThat(service.request(second, Duration.ofMinutes(1)).toCompletableFuture())
                .isCompletedWithValueMatching(ApprovalDecision::forTask);
        assertThat(eventService.events.getLast().payload()).isEqualTo(new AgentEventPayload.ApprovalResolved(
                second.id().toString(),
                AgentEventPayload.ApprovalOutcome.ALLOWED,
                true));

        // Another scope, or another task, still waits on the user.
        ApprovalRequest other = request(first.turnId(), decisions, Optional.of("gh pr create"));
        assertThat(service.request(other, Duration.ofMinutes(1)).toCompletableFuture()).isNotDone();
        ApprovalRequest elsewhere = request(TurnId.random(), decisions, Optional.of("gh issue list"));
        assertThat(service.request(elsewhere, Duration.ofMinutes(1)).toCompletableFuture()).isNotDone();
        service.denyPending(first.turnId());
        service.denyPending(elsewhere.turnId());
    }

    @Test
    void rejectsAllowForTaskThatWasNotOffered()
    {
        ApprovalRequest request = request(TurnId.random());
        service.request(request, Duration.ofMinutes(1));

        assertThatThrownBy(() -> service.resolve(new ResolveApprovalCommand(request.id(), ApprovalDecision.Decision.ALLOW, true, ImmutableMap.of())))
                .isInstanceOf(AgentConflictException.class)
                .hasMessageContaining("not offered");
        service.denyPending(request.turnId());
    }

    @Test
    void rejectsUserDecisionAfterTurnCancellation()
    {
        ApprovalRequest request = request(TurnId.random());
        CompletableFuture<ApprovalDecision> provider = service.request(request, Duration.ofMinutes(1))
                .toCompletableFuture();
        AgentTurn turn = stores.find(request.turnId()).orElseThrow();
        stores.update(turn.requestCancellation(NOW));

        assertThatThrownBy(() -> service.resolve(new ResolveApprovalCommand(request.id(), ApprovalDecision.Decision.ALLOW, false, ImmutableMap.of())))
                .isInstanceOf(AgentConflictException.class)
                .hasMessageContaining("no longer accepts decisions");

        service.denyPending(request.turnId());
        assertThat(provider.join().decision()).isEqualTo(ApprovalDecision.Decision.DENY);
    }

    @Test
    void rejectsApprovalWithNoProductDecision()
    {
        assertThatThrownBy(() -> request(TurnId.random(), ImmutableList.of()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("availableDecisions is empty");
    }

    @Test
    void deniesOnlyPendingApprovalsForTerminalTurn()
    {
        TurnId terminalTurn = TurnId.random();
        ApprovalRequest terminalRequest = request(terminalTurn);
        ApprovalRequest liveRequest = request(TurnId.random());
        CompletableFuture<ApprovalDecision> terminal = service.request(terminalRequest, Duration.ofMinutes(1))
                .toCompletableFuture();
        CompletableFuture<ApprovalDecision> live = service.request(liveRequest, Duration.ofMinutes(1))
                .toCompletableFuture();

        service.denyPending(terminalTurn);

        assertThat(terminal.join().decision()).isEqualTo(ApprovalDecision.Decision.DENY);
        assertThat(live).isNotDone();
        assertThat(eventService.events.getLast().payload()).isInstanceOfSatisfying(
                AgentEventPayload.ApprovalResolved.class,
                resolution -> {
                    assertThat(resolution.approvalId()).isEqualTo(terminalRequest.id().toString());
                    assertThat(resolution.outcome()).isEqualTo(AgentEventPayload.ApprovalOutcome.CANCELLED);
                });
        service.denyPending(liveRequest.turnId());
    }

    @Test
    void attemptsEveryPendingDenialWhenOneEventDrainFails()
    {
        TurnId turnId = TurnId.random();
        ApprovalRequest firstRequest = request(turnId);
        ApprovalRequest secondRequest = request(turnId);
        CompletableFuture<ApprovalDecision> first = service.request(firstRequest, Duration.ofMinutes(1))
                .toCompletableFuture();
        CompletableFuture<ApprovalDecision> second = service.request(secondRequest, Duration.ofMinutes(1))
                .toCompletableFuture();
        eventService.failNextResolutionDrain();

        assertThatThrownBy(() -> service.denyPending(turnId))
                .isInstanceOf(AgentStorageException.class)
                .hasMessageContaining("blocked resolution event");

        assertThat(first.isCompletedExceptionally() ^ second.isCompletedExceptionally()).isTrue();
        assertThat(first).isDone();
        assertThat(second).isDone();
        CompletableFuture<ApprovalDecision> completed = first.isCompletedExceptionally() ? second : first;
        assertThat(completed.join().decision()).isEqualTo(ApprovalDecision.Decision.DENY);
        assertThat(stores.find(firstRequest.id()).orElseThrow().pending()).isFalse();
        assertThat(stores.find(secondRequest.id()).orElseThrow().pending()).isFalse();
        assertThat(stores.outboxEntries()).allSatisfy(entry -> assertThat(entry.sequence()).isPresent());
    }

    @Test
    void settlesEveryLiveCallbackWhenTheTaskChannelKeepsFailing()
    {
        TurnId turnId = TurnId.random();
        ApprovalRequest firstRequest = request(turnId);
        ApprovalRequest secondRequest = request(turnId);
        CompletableFuture<ApprovalDecision> first = service.request(firstRequest, Duration.ofMinutes(1))
                .toCompletableFuture();
        CompletableFuture<ApprovalDecision> second = service.request(secondRequest, Duration.ofMinutes(1))
                .toCompletableFuture();
        AgentStorageException channelFailure = new AgentStorageException("blocked task channel");
        eventService.failResolutionDrains(channelFailure);

        assertThatThrownBy(() -> service.denyPending(turnId)).isSameAs(channelFailure);

        assertThat(first).isCompletedExceptionally();
        assertThat(second).isCompletedExceptionally();
        assertThat(stores.find(firstRequest.id()).orElseThrow().pending()).isFalse();
        assertThat(stores.find(secondRequest.id()).orElseThrow().pending()).isFalse();
    }

    @Test
    void persistsResolutionBeforeContinuingProvider()
    {
        ApprovalRequest request = request(TurnId.random());
        CompletableFuture<ApprovalDecision> provider = service.request(request, Duration.ofMinutes(1)).toCompletableFuture();
        CompletableFuture<Void> continuation = provider.thenAccept(decision -> {
            assertThat(stores.find(request.id()).orElseThrow().decision()).contains(decision);
            assertThat(stores.outboxEntries().getLast().sequence()).isPresent();
            assertThat(eventService.events.getLast().payload()).isInstanceOf(AgentEventPayload.ApprovalResolved.class);
        });

        ApprovalDecision resolved = service.resolve(new ResolveApprovalCommand(request.id(), ApprovalDecision.Decision.ALLOW, false, ImmutableMap.of()));

        assertThat(resolved.decision()).isEqualTo(ApprovalDecision.Decision.ALLOW);
        assertThat(provider).isCompletedWithValue(resolved);
        assertThat(continuation).isCompletedWithValue(null);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void reloadDeniesDurablePendingApprovalWithoutAProviderCallback(boolean oversizedEvent)
    {
        ApprovalRequest request = request(TurnId.random());
        CompletableFuture<ApprovalDecision> abandonedProvider = service.request(request, Duration.ofMinutes(1))
                .toCompletableFuture();
        RecordingEventService restartedEvents = spy(new RecordingEventService(stores));
        if (oversizedEvent) {
            doThrow(new AgentEventTooLargeException()).when(restartedEvents).drain(any());
        }
        DefaultAgentApprovalService restarted = new DefaultAgentApprovalService(
                stores,
                stores,
                stores,
                stores,
                restartedEvents,
                scheduler,
                Clock.fixed(NOW, ZoneOffset.UTC),
                new AgentRuntimeRegistry(stores, ignored -> {}, ignored -> false, true), ignored -> authorization.get(), waiting::add);

        restarted.denyAllPending();

        AgentApproval resolved = stores.find(request.id()).orElseThrow();
        assertThat(resolved.pending()).isFalse();
        assertThat(resolved.decision().orElseThrow().decision()).isEqualTo(ApprovalDecision.Decision.DENY);
        assertThat(resolved.outcome()).contains(AgentEventPayload.ApprovalOutcome.CANCELLED);
        assertThat(restartedEvents.events).hasSize(oversizedEvent ? 0 : 1)
                .allSatisfy(event -> assertThat(event.payload()).isInstanceOf(AgentEventPayload.ApprovalResolved.class));
        assertThat(abandonedProvider).isNotDone();
    }

    @Test
    void retriesResolutionEventAfterItsStateWasCommitted()
    {
        ApprovalRequest request = request(TurnId.random());
        CompletableFuture<ApprovalDecision> provider = service.request(request, Duration.ofMinutes(1))
                .toCompletableFuture();
        ResolveApprovalCommand command = new ResolveApprovalCommand(request.id(), ApprovalDecision.Decision.ALLOW, false, ImmutableMap.of());
        eventService.failNextResolutionDrain();

        assertThatThrownBy(() -> service.resolve(command))
                .isInstanceOf(AgentStorageException.class)
                .hasMessageContaining("blocked resolution event");

        assertThat(provider).isCompletedExceptionally();
        assertThat(stores.find(request.id()).orElseThrow().decision())
                .get()
                .extracting(ApprovalDecision::decision)
                .isEqualTo(ApprovalDecision.Decision.ALLOW);
        assertThat(stores.outboxEntries().getLast().sequence()).isEmpty();

        RecordingEventService restartedEvents = new RecordingEventService(stores);
        DefaultAgentApprovalService restarted = new DefaultAgentApprovalService(
                stores,
                stores,
                stores,
                stores,
                restartedEvents,
                scheduler,
                Clock.fixed(NOW, ZoneOffset.UTC),
                new AgentRuntimeRegistry(stores, ignored -> {}, ignored -> false, true), ignored -> authorization.get(), waiting::add);
        assertThat(restarted.resolve(command).decision()).isEqualTo(ApprovalDecision.Decision.ALLOW);
        assertThat(stores.outboxEntries().getLast().sequence()).isPresent();
        assertThat(restartedEvents.events).singleElement().satisfies(event -> assertThat(event.payload()).isInstanceOf(AgentEventPayload.ApprovalResolved.class));
    }

    @Test
    void resumesProviderWithoutReadingBackACommittedResolution()
    {
        ApprovalRequest request = request(TurnId.random());
        CompletableFuture<ApprovalDecision> provider = service.request(request, Duration.ofMinutes(1))
                .toCompletableFuture();
        stores.failApprovalFindAfterResolve(new AgentStorageException("blocked approval readback"));

        ApprovalDecision decision = service.resolve(new ResolveApprovalCommand(request.id(), ApprovalDecision.Decision.ALLOW, false, ImmutableMap.of()));

        assertThat(provider).isCompletedWithValue(decision);
        stores.clearApprovalFindFailure();
        assertThat(stores.find(request.id()).orElseThrow().decision()).contains(decision);
    }

    @Test
    void recordsCancellationWhenTimeoutSchedulingFails()
    {
        ApprovalRequest request = request(TurnId.random());
        scheduler.shutdownNow();

        assertThatThrownBy(() -> service.request(request, Duration.ofMinutes(1)))
                .isInstanceOf(RejectedExecutionException.class);

        assertThat(eventService.events)
                .extracting(event -> event.payload().kind())
                .containsExactly(AgentEventPayload.Kind.APPROVAL_REQUESTED, AgentEventPayload.Kind.APPROVAL_RESOLVED);
        assertThat(eventService.events.getLast().payload()).isInstanceOfSatisfying(
                AgentEventPayload.ApprovalResolved.class,
                resolution -> assertThat(resolution.outcome())
                        .isEqualTo(AgentEventPayload.ApprovalOutcome.CANCELLED));
    }

    @Test
    void doesNotCancelApprovalResolvedWhileTimeoutSchedulingFails()
    {
        ApprovalRequest request = request(TurnId.random());
        scheduler.shutdownNow();
        eventService.onApprovalRequest(() -> {
            assertThat(stores.find(request.id())).contains(AgentApproval.pending(request));
            service.resolve(new ResolveApprovalCommand(request.id(), ApprovalDecision.Decision.ALLOW, false, ImmutableMap.of()));
        });

        ApprovalDecision decision = service.request(request, Duration.ofMinutes(1))
                .toCompletableFuture()
                .join();

        assertThat(decision.decision()).isEqualTo(ApprovalDecision.Decision.ALLOW);
        assertThat(eventService.events).hasSize(2);
        assertThat(eventService.events.getLast().payload()).isInstanceOfSatisfying(
                AgentEventPayload.ApprovalResolved.class,
                resolution -> assertThat(resolution.outcome())
                        .isEqualTo(AgentEventPayload.ApprovalOutcome.ALLOWED));
    }

    private ApprovalRequest request(TurnId turnId)
    {
        return request(turnId, ImmutableList.of(ALLOW_ONCE, DENY));
    }

    private ApprovalRequest request(TurnId turnId, List<ProviderApprovalRequest.Decision> availableDecisions)
    {
        return request(turnId, availableDecisions, Optional.empty());
    }

    private ApprovalRequest request(TurnId turnId, List<ProviderApprovalRequest.Decision> availableDecisions, Optional<String> taskScope)
    {
        Optional<AgentTurn> existingTurn = stores.find(turnId);
        TaskId taskId = existingTurn.map(AgentTurn::taskId).orElseGet(TaskId::random);
        ApprovalRequest request = new ApprovalRequest(
                ApprovalId.random(),
                taskId,
                turnId,
                new ProviderApprovalRequest(
                        ProviderApprovalRequest.Kind.COMMAND,
                        "Run command",
                        "git status",
                        ImmutableList.of("command:git status"),
                        availableDecisions,
                        taskScope,
                        false,
                        new ProviderAgentEventSource(
                                Optional.of("provider-thread"),
                                Optional.empty(),
                                Optional.empty(),
                                Optional.of("provider-turn"),
                                Optional.of("provider-item")),
                        NOW),
                NOW);
        if (existingTurn.isEmpty()) {
            stores.insert(AgentTurn.accepted(
                    turnId,
                    taskId,
                    "approval-" + request.id(),
                    new AgentTurnSettings(
                            Optional.empty(), Optional.empty(), AgentPermissionPolicy.AUTO, Duration.ofMinutes(1), ImmutableList.of(), Optional.empty(), Optional.empty()),
                    NOW));
        }
        return request;
    }

    private static final class RecordingEventService
            implements AgentEventService
    {
        private final InMemoryAgentStores stores;
        private final List<UnsequencedAgentEvent> events = new CopyOnWriteArrayList<>();
        private volatile boolean failNextResolutionDrain;
        private volatile RuntimeException resolutionDrainFailure;
        private volatile Runnable approvalRequestCallback = () -> {};

        private RecordingEventService(InMemoryAgentStores stores)
        {
            this.stores = stores;
        }

        @Override
        public AgentEventEnvelope append(UnsequencedAgentEvent event)
        {
            return record(event, events.size() + 1, NOW);
        }

        @Override
        public AgentEventEnvelope drain(EventId eventId)
        {
            AgentEventOutboxEntry entry = stores.find(eventId).orElseThrow();
            AgentEventPayload payload = switch (entry.payload()) {
                case AgentEventOutboxPayload.Inline inline -> inline.payload();
                case AgentEventOutboxPayload.UserMessageBlob ignored -> throw new AssertionError("unexpected blob event");
            };
            if (failNextResolutionDrain && payload instanceof AgentEventPayload.ApprovalResolved) {
                failNextResolutionDrain = false;
                throw new AgentStorageException("blocked resolution event");
            }
            if (resolutionDrainFailure != null && payload instanceof AgentEventPayload.ApprovalResolved) {
                throw resolutionDrainFailure;
            }
            long sequence = entry.sequence().orElseGet(() -> stores.outboxEntries().stream()
                    .map(AgentEventOutboxEntry::sequence)
                    .flatMap(Optional::stream)
                    .mapToLong(Long::longValue)
                    .max()
                    .orElse(0) + 1);
            if (entry.sequence().isEmpty()) {
                stores.markAppended(eventId, sequence);
            }
            UnsequencedAgentEvent event = new UnsequencedAgentEvent(entry.eventId(), entry.taskId(), entry.turnId(), entry.source(), payload);
            if (events.stream().noneMatch(existing -> existing.eventId().equals(eventId))) {
                return record(event, sequence, entry.occurredAt());
            }
            return new AgentEventEnvelope(
                    AgentEventEnvelope.CURRENT_SCHEMA_VERSION,
                    event.eventId(),
                    sequence,
                    event.taskId(),
                    event.turnId(),
                    event.source(),
                    entry.occurredAt(),
                    event.payload());
        }

        private AgentEventEnvelope record(UnsequencedAgentEvent event, long sequence, Instant occurredAt)
        {
            events.add(event);
            if (event.payload() instanceof AgentEventPayload.ApprovalRequested) {
                approvalRequestCallback.run();
            }
            return new AgentEventEnvelope(
                    AgentEventEnvelope.CURRENT_SCHEMA_VERSION,
                    event.eventId(),
                    sequence,
                    event.taskId(),
                    event.turnId(),
                    event.source(),
                    occurredAt,
                    event.payload());
        }

        @Override
        public List<AgentEventEnvelope> readAfter(TaskId taskId, long afterSequence, int limit)
        {
            return ImmutableList.of();
        }

        @Override
        public List<AgentEventEnvelope> readMarked(TaskId taskId, Set<LogMark> marks)
        {
            return ImmutableList.of();
        }

        @Override
        public AgentHistoryPage readHistory(TaskId taskId, OptionalLong before, OptionalLong after)
        {
            throw new UnsupportedOperationException("history is not part of this test");
        }

        @Override
        public Flow.Publisher<AgentEventEnvelope> subscribe(TaskId taskId, long afterSequence)
        {
            throw new UnsupportedOperationException();
        }

        private void failNextResolutionDrain()
        {
            failNextResolutionDrain = true;
        }

        private void failResolutionDrains(RuntimeException failure)
        {
            resolutionDrainFailure = failure;
        }

        private void onApprovalRequest(Runnable callback)
        {
            approvalRequestCallback = callback;
        }
    }
}
