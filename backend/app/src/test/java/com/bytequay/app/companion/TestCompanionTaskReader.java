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
import com.bytequay.agent.core.AgentEventEnvelope;
import com.bytequay.agent.core.AgentEventOutboxEntry;
import com.bytequay.agent.core.AgentEventOutboxPayload;
import com.bytequay.agent.core.AgentEventPayload;
import com.bytequay.agent.core.AgentEventPayload.ActivityState;
import com.bytequay.agent.core.AgentEventPayload.ChangeKind;
import com.bytequay.agent.core.AgentEventPayload.DeliveryKind;
import com.bytequay.agent.core.AgentEventPayload.PlanItem;
import com.bytequay.agent.core.AgentEventPayload.PlanItemState;
import com.bytequay.agent.core.AgentEventSource;
import com.bytequay.agent.core.AgentHistoryPage;
import com.bytequay.agent.core.AgentInputDelivery;
import com.bytequay.agent.core.AgentStorageException;
import com.bytequay.agent.core.AgentTask;
import com.bytequay.agent.core.AgentTaskDefaults;
import com.bytequay.agent.core.AgentTurn;
import com.bytequay.agent.core.AgentTurnSettings;
import com.bytequay.agent.core.ApprovalId;
import com.bytequay.agent.core.ApprovalRequest;
import com.bytequay.agent.core.BlobRef;
import com.bytequay.agent.core.EventId;
import com.bytequay.agent.core.InputDeliveryId;
import com.bytequay.agent.core.QueuedAgentInput;
import com.bytequay.agent.core.QueuedInputId;
import com.bytequay.agent.core.RepositoryIdentity;
import com.bytequay.agent.core.TaskId;
import com.bytequay.agent.core.TaskSummary;
import com.bytequay.agent.core.TitleSource;
import com.bytequay.agent.core.TurnId;
import com.bytequay.agent.core.TurnSubagents;
import com.bytequay.agent.core.store.AgentApprovalStore;
import com.bytequay.agent.core.store.AgentEventOutboxStore;
import com.bytequay.agent.core.store.AgentTaskStore;
import com.bytequay.agent.core.store.AgentTurnStore;
import com.bytequay.agent.core.store.QueuedInputStore;
import com.bytequay.agent.core.store.SteerDeliveryStore;
import com.bytequay.agent.core.store.TaskLogStore;
import com.bytequay.agent.spi.AgentLaneId;
import com.bytequay.agent.spi.AgentPermissionPolicy;
import com.bytequay.agent.spi.DevelopmentQuestion;
import com.bytequay.agent.spi.DevelopmentResultReport;
import com.bytequay.agent.spi.ProviderAgentEventSource;
import com.bytequay.agent.spi.ProviderApprovalRequest;
import com.bytequay.app.agent.RelatedPullRequests;
import com.bytequay.app.agent.RelatedPullRequests.Item;
import com.bytequay.app.agent.RelatedPullRequests.Relation;
import com.bytequay.app.agent.RelatedPullRequests.TaskRef;
import com.bytequay.app.agent.RelatedWorkspaceWork.LinkedPullRequest;
import com.bytequay.app.companion.CompanionTaskContract.RelatedPullRequest;
import com.bytequay.app.notices.AppNotice;
import com.bytequay.app.notices.AppNoticeService;
import com.bytequay.core.domain.AgendaTarget;
import com.bytequay.core.domain.AssistantReport;
import com.bytequay.core.review.AgentReview;
import com.bytequay.core.review.AgentReviewStore;
import com.bytequay.core.review.ReviewRun;
import com.bytequay.core.review.ReviewStep;
import com.bytequay.core.review.ReviewSummary;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.UUID;
import java.util.stream.IntStream;

import static com.bytequay.agent.core.AgentTaskFixtures.created;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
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
    private final AgentReviewStore reviews = mock(AgentReviewStore.class);
    private final AgentTurnStore turns = mock(AgentTurnStore.class);
    private final AgentApprovalStore approvals = mock(AgentApprovalStore.class);
    private final QueuedInputStore queues = mock(QueuedInputStore.class);
    private final AgentEventOutboxStore outbox = mock(AgentEventOutboxStore.class);
    private final SteerDeliveryStore deliveries = mock(SteerDeliveryStore.class);
    private final TaskLogStore logs = mock(TaskLogStore.class);
    private final AppNoticeService notices = mock(AppNoticeService.class);
    private final RelatedPullRequests related = mock(RelatedPullRequests.class);
    private final CompanionResultEvidence evidence = mock(CompanionResultEvidence.class,
            call -> call.getMethod().getReturnType() == Optional.class ? Optional.empty()
                    : new CompanionResultEvidence.Evidence(Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty()));
    private final CompanionTaskReader reader = new CompanionTaskReader(
            catalog, evidence, tasks, reviews, turns, approvals, queues, outbox, deliveries, logs, notices, related, MAPPER, Clock.fixed(NOW, ZoneOffset.UTC));
    private final TaskId id = TaskId.random();
    private final AgentTask task = created(id, Optional.of("workspace"), true, "Investigate the change", AgentLaneId.CODEX_CLI,
            RepositoryIdentity.valueOf("example/project"), Path.of("/tmp/private-worktree"), AgentTaskDefaults.forPermission(AgentPermissionPolicy.AUTO), NOW);
    private final AgentTurn active = turn("current");

    {
        when(logs.readHistory(any(), any(), any())).thenReturn(new AgentHistoryPage(ImmutableList.of(), OptionalLong.empty(), OptionalLong.empty(), 0));
    }

    @Test
    void runningTurnNamesItsNewestStepsFromTheLogWithoutOutputOrDiffs()
            throws Exception
    {
        when(tasks.find(id)).thenReturn(Optional.of(task));
        when(turns.findActive(id)).thenReturn(Optional.of(active));
        AgentEventSource root = AgentEventSource.root();
        AgentEventSource read = new AgentEventSource(Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.of("read-1"), Optional.empty());
        AgentEventSource child = new AgentEventSource(Optional.of("child"), Optional.of("root"), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty());
        ImmutableList<AgentEventEnvelope> events = ImmutableList.of(
                event(1, active.id(), read, new AgentEventPayload.ToolActivity("Read", ActivityState.STARTED, "src/Index.java", Optional.empty(), Optional.empty())),
                event(2, active.id(), read, new AgentEventPayload.ToolActivity("Read", ActivityState.COMPLETED, "src/Index.java", Optional.empty(), Optional.empty())),
                event(3, active.id(), root, new AgentEventPayload.FileActivity(ActivityState.COMPLETED, "src/Batch.java", ChangeKind.MODIFIED, Optional.of("secret diff"))),
                event(4, TurnId.random(), root, new AgentEventPayload.FileActivity(ActivityState.COMPLETED, "other/Turn.java", ChangeKind.ADDED, Optional.empty())),
                event(5, active.id(), child, new AgentEventPayload.FileActivity(ActivityState.COMPLETED, "child/Step.java", ChangeKind.ADDED, Optional.empty())),
                event(6, active.id(), root, new AgentEventPayload.CommandActivity(ActivityState.STARTED, ImmutableList.of("/bin/zsh", "-lc", "mvn -pl engine test"),
                        Optional.of("BUILD OUTPUT"), Optional.empty(), false, Optional.empty(), Optional.empty(), ImmutableList.of(), false, Optional.empty())));
        when(logs.readHistory(id, OptionalLong.empty(), OptionalLong.empty())).thenReturn(new AgentHistoryPage(events, OptionalLong.empty(), OptionalLong.empty(), 6));
        CompanionTaskContract.CurrentTurn current = reader.detail("workspace", id.toString()).currentTurn().orElseThrow();
        assertThat(current.activity()).containsExactly(
                new CompanionTaskContract.ActivityStep("run", "mvn -pl engine test", "running", NOW.toEpochMilli() + 6),
                new CompanionTaskContract.ActivityStep("edit", "src/Batch.java", "done", NOW.toEpochMilli() + 3),
                new CompanionTaskContract.ActivityStep("read", "src/Index.java", "done", NOW.toEpochMilli() + 1));
        assertThat(current.activityCount()).isEqualTo(3);
        assertThat(MAPPER.writeValueAsString(current)).doesNotContain("BUILD OUTPUT", "secret diff", "other/Turn.java", "child/Step.java");
    }

    private AgentEventEnvelope event(long sequence, TurnId turn, AgentEventSource source, AgentEventPayload payload)
    {
        return new AgentEventEnvelope(AgentEventEnvelope.CURRENT_SCHEMA_VERSION, EventId.random(), sequence, id, Optional.of(turn), source, NOW.plusMillis(sequence), payload);
    }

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
        assertThat(result.originalRequest()).isEmpty();
        assertThat(result.currentTurn().orElseThrow().request()).isEmpty();
        assertThat(MAPPER.writeValueAsString(result)).doesNotContain("private-worktree", "permissionPolicy", "session", "providerTurn", "guidelines");
        verify(queues).pending(id, 33);
        verify(turns, never()).list(id);
        verify(queues, never()).listQueued(id);
    }

    @Test
    void continueOffersTheQuestionsAnswersOrElseTheAssistantsSuggestions()
    {
        when(tasks.find(id)).thenReturn(Optional.of(task));
        AgentTurn asked = turn("asked").withDevelopmentResult(new DevelopmentResultReport(false, Optional.of("Two callers still read the old name."), Optional.empty(),
                ImmutableList.of(), Optional.of(new DevelopmentQuestion("Keep the old name working?", ImmutableList.of("Keep it", "Remove it")))));
        when(turns.findLatestDevelopmentResults(ImmutableSet.of(id))).thenReturn(ImmutableMap.of(id, asked));
        when(turns.find(asked.id())).thenReturn(Optional.of(asked));
        CompanionTaskContract.Result question = reader.detail("workspace", id.toString()).latestResult().orElseThrow();
        assertThat(question.summary()).contains("Keep the old name working?");
        assertThat(question.suggestions()).containsExactly("Keep it", "Remove it");

        // Without a question, Continue takes the Assistant's read of the finish: its first sentence and its suggestions.
        AgentTurn delivered = turn("delivered").withDevelopmentResult(new DevelopmentResultReport(true, Optional.of("Opened the draft pull request.")));
        when(turns.findLatestDevelopmentResults(ImmutableSet.of(id))).thenReturn(ImmutableMap.of(id, delivered));
        when(turns.find(delivered.id())).thenReturn(Optional.of(delivered));
        AssistantReport read = new AssistantReport(AssistantReport.State.RESULT_READY, "finished:" + delivered.id(), AgendaTarget.of(AgendaTarget.Kind.TASK, "workspace",
                id.toString()), Optional.empty(), Optional.empty(), ImmutableList.of(), ImmutableList.of(), Optional.empty())
                .assessed("It opened a draft pull request for the parser. Checks are running.")
                .suggesting(ImmutableList.of("Add a test for empty input", "Mark it ready"));
        when(notices.taskAlerts(ImmutableList.of(id))).thenReturn(ImmutableList.of(new AppNotice("finished:" + delivered.id(), AppNotice.Kind.TURN_FINISHED, id.toString(),
                "workspace", Optional.of(delivered.id().toString()), Optional.empty(), "Investigate the change", Optional.empty(), Optional.empty(), Optional.empty(),
                Optional.empty(), "It opened a draft pull request for the parser.", "example/project", "codex", Optional.empty(), NOW, Optional.empty()).withReport(read)));
        CompanionTaskContract.Result result = reader.detail("workspace", id.toString()).latestResult().orElseThrow();
        assertThat(result.summary()).contains("It opened a draft pull request for the parser.");
        assertThat(result.suggestions()).containsExactly("Add a test for empty input", "Mark it ready");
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
    void resultCarriesItsEvidenceAndTheTaskNamesItsAgent()
    {
        AgentTask completed = task.complete(new TaskSummary("Fixed the test", Optional.empty(), task.metrics(), Optional.empty(), ImmutableList.of()),
                NOW, NOW.plus(Duration.ofDays(7)));
        when(tasks.find(id)).thenReturn(Optional.of(completed));
        when(evidence.of(completed)).thenReturn(new CompanionResultEvidence.Evidence(Optional.of(new CompanionTaskContract.Checks(3, 0, 3)),
                Optional.of(new CompanionTaskContract.Lines(42, 11)), Optional.of(1), Optional.of(new CompanionTaskContract.PullRequestRef("owner/repo", 62, "Fix the test")),
                Optional.empty()));
        when(turns.countRequested(id)).thenReturn(1);
        var result = reader.detail("workspace", id.toString());
        assertThat(result.agent()).isEqualTo("Codex");
        assertThat(result.latestResult()).get().satisfies(summary -> {
            assertThat(summary.checks()).contains(new CompanionTaskContract.Checks(3, 0, 3));
            assertThat(summary.lines()).contains(new CompanionTaskContract.Lines(42, 11));
            assertThat(summary.commits()).contains(1);
            assertThat(summary.pullRequest()).contains(new CompanionTaskContract.PullRequestRef("owner/repo", 62, "Fix the test"));
            assertThat(summary.turns()).isEqualTo(1);
            assertThat(summary.findings()).isEmpty();
        });
    }

    @ParameterizedTest
    @ValueSource(longs = {-1, 0, 1})
    void terminalResultDeadlineDoesNotRenewWithMetadataOrFallback(long millisecondsUntilExpiry)
    {
        AgentTask old = created(id, Optional.of("workspace"), true, "Task", AgentLaneId.CODEX_CLI,
                RepositoryIdentity.valueOf("example/project"), Path.of("/tmp/project"), task.defaults(), NOW.minus(Duration.ofDays(30)));
        Instant terminalAt = NOW.minus(Duration.ofDays(7)).plusMillis(millisecondsUntilExpiry);
        AgentTask completed = old.complete(new TaskSummary("Stored final result", Optional.empty(), old.metrics(), Optional.empty(), ImmutableList.of()),
                terminalAt, NOW.plus(Duration.ofDays(30))).withTitle("Renamed task", TitleSource.USER, NOW);
        when(tasks.find(id)).thenReturn(Optional.of(completed));
        var detail = reader.detail("workspace", id.toString());
        assertThat(detail.taskId()).isEqualTo(id.toString());
        assertThat(detail.state()).isEqualTo("COMPLETED");
        assertThat(detail.latestResult().map(CompanionTaskContract.Result::text)).isEqualTo(millisecondsUntilExpiry > 0 ? Optional.of("Stored final result") : Optional.empty());
        if (millisecondsUntilExpiry > 0) {
            assertThat(detail.latestResult().orElseThrow().expiresAt()).isEqualTo(NOW.toEpochMilli() + millisecondsUntilExpiry);
        }
        else {
            verify(turns, never()).findLatestDevelopmentResults(ImmutableSet.of(id));
        }
    }

    @Test
    void oldResultOfActiveTaskRenewsWithoutChangingItsCurrentTurn()
    {
        Instant oldTime = NOW.minus(Duration.ofDays(30));
        AgentTask old = created(id, Optional.of("workspace"), true, "Task", AgentLaneId.CODEX_CLI,
                RepositoryIdentity.valueOf("example/project"), Path.of("/tmp/project"), task.defaults(), oldTime);
        AgentTurn result = AgentTurn.accepted(TurnId.random(), id, "old-result", active.settings().orElseThrow(), oldTime)
                .withDevelopmentResult(new DevelopmentResultReport(true, Optional.of("Still the latest result")));
        when(tasks.find(id)).thenReturn(Optional.of(old));
        when(turns.findActive(id)).thenReturn(Optional.of(active));
        when(turns.findLatestDevelopmentResults(ImmutableSet.of(id))).thenReturn(ImmutableMap.of(id, result));
        var first = reader.detail("workspace", id.toString());
        var later = new CompanionTaskReader(catalog, evidence, tasks, reviews, turns, approvals, queues, outbox, deliveries, logs, notices, related, MAPPER,
                Clock.fixed(NOW.plus(Duration.ofHours(2)), ZoneOffset.UTC)).detail("workspace", id.toString());
        assertThat(first.latestResult().orElseThrow().text()).isEqualTo("Still the latest result");
        assertThat(first.latestResult().orElseThrow().expiresAt()).isEqualTo(NOW.plus(Duration.ofDays(1)).toEpochMilli());
        assertThat(later.latestResult().orElseThrow().expiresAt()).isEqualTo(NOW.plus(Duration.ofHours(26)).toEpochMilli());
        assertThat(later.currentTurn().orElseThrow().turnId()).isEqualTo(active.id().toString());
    }

    @Test
    void subagentsRemainBoundToCurrentTurnWithoutSubstitutingHistoricalSummaries()
    {
        when(tasks.find(id)).thenReturn(Optional.of(task));
        TurnSubagents snapshot = new TurnSubagents(ImmutableList.of(
                new TurnSubagents.Child("reviewer", Optional.empty(), "Review", TurnSubagents.State.RUNNING, NOW),
                new TurnSubagents.Child("checks", Optional.of("reviewer"), "Check", TurnSubagents.State.COMPLETED, NOW)), true);
        when(turns.findActive(id)).thenReturn(Optional.of(active.withSubagents(snapshot)));
        var detail = reader.detail("workspace", id.toString());
        assertThat(detail.currentTurn().orElseThrow().subagents()).contains(ImmutableList.of(
                new CompanionTaskContract.CurrentSubagent("reviewer", Optional.empty(), "Review", "RUNNING", NOW.toEpochMilli()),
                new CompanionTaskContract.CurrentSubagent("checks", Optional.of("reviewer"), "Check", "COMPLETED", NOW.toEpochMilli())));
        assertThat(detail.currentTurn().orElseThrow().subagentsTruncated()).isTrue();
        assertThat(detail.truncated()).isTrue();
        assertThat(detail.subagents()).isEmpty();
        when(turns.findActive(id)).thenReturn(Optional.of(turn("next")));
        assertThat(reader.detail("workspace", id.toString()).currentTurn().orElseThrow().subagents()).isEmpty();
        when(turns.findActive(id)).thenReturn(Optional.empty());
        assertThat(reader.detail("workspace", id.toString()).currentTurn()).isEmpty();
        verify(turns, never()).list(id);
    }

    @Test
    void dropsCurrentSubagentTailsBeforeCompleteDecisionsUnderEnvelopePressure()
            throws Exception
    {
        when(tasks.find(id)).thenReturn(Optional.of(task));
        TurnSubagents snapshot = new TurnSubagents(IntStream.range(0, 32)
                .mapToObj(index -> new TurnSubagents.Child("child-" + index, Optional.empty(), "\"".repeat(2000), TurnSubagents.State.RUNNING, NOW))
                .collect(toImmutableList()), false);
        when(turns.findActive(id)).thenReturn(Optional.of(active.withSubagents(snapshot)));
        String authorization = "Exact authorization ".repeat(1000);
        when(approvals.listPending(active.id(), 17)).thenReturn(ImmutableList.of(approval(authorization, false, active.id())));
        var detail = reader.detail("workspace", id.toString());
        assertThat(detail.currentTurn().orElseThrow().subagents().orElseThrow()).hasSizeLessThan(32);
        assertThat(detail.currentTurn().orElseThrow().subagentsTruncated()).isTrue();
        assertThat(detail.truncated()).isTrue();
        assertThat(detail.decisions()).singleElement().satisfies(decision -> assertThat(decision.detail()).isEqualTo(authorization));
        assertThat(detail.decisionsUnavailable()).isFalse();
        assertThat(MAPPER.writeValueAsBytes(detail).length).isLessThanOrEqualTo(128 * 1024);
    }

    @Test
    void planBelongsOnlyToTheActiveTurnAndClearsWithoutFallingBackToHistory()
    {
        when(tasks.find(id)).thenReturn(Optional.of(task));
        AgentTurn historical = turn("previous").withPlan(ImmutableList.of(new PlanItem("Old plan", PlanItemState.IN_PROGRESS)))
                .withDevelopmentResult(new DevelopmentResultReport(true, Optional.of("Earlier result")));
        when(turns.findLatestDevelopmentResults(ImmutableSet.of(id))).thenReturn(ImmutableMap.of(id, historical));
        AgentTurn planned = active.withPlan(ImmutableList.of(new PlanItem("Inspect the change", PlanItemState.COMPLETED),
                new PlanItem("Check the result", PlanItemState.IN_PROGRESS), new PlanItem("Report the result", PlanItemState.PENDING)));
        when(turns.findActive(id)).thenReturn(Optional.of(planned));
        var current = reader.detail("workspace", id.toString()).currentTurn().orElseThrow();
        assertThat(current.turnId()).isEqualTo(active.id().toString());
        assertThat(current.plan()).contains(ImmutableList.of(new CompanionTaskContract.PlanStep("Inspect the change", "COMPLETED"),
                new CompanionTaskContract.PlanStep("Check the result", "IN_PROGRESS"), new CompanionTaskContract.PlanStep("Report the result", "PENDING")));
        assertThat(current.planTruncated()).isFalse();
        when(turns.findActive(id)).thenReturn(Optional.of(active));
        assertThat(reader.detail("workspace", id.toString()).currentTurn().orElseThrow().plan()).isEmpty();
        when(turns.findActive(id)).thenReturn(Optional.of(active.withPlan(ImmutableList.of())));
        assertThat(reader.detail("workspace", id.toString()).currentTurn().orElseThrow().plan()).contains(ImmutableList.of());
        when(turns.findActive(id)).thenReturn(Optional.empty());
        assertThat(reader.detail("workspace", id.toString()).currentTurn()).isEmpty();
        verify(turns, never()).list(id);
    }

    @Test
    void boundsPlanRowsAndUnicodeTextWithExplicitOmissionFlags()
    {
        when(tasks.find(id)).thenReturn(Optional.of(task));
        when(turns.findActive(id)).thenReturn(Optional.of(active.withPlan(IntStream.range(0, 33)
                .mapToObj(index -> new PlanItem(index == 0 ? "🧭".repeat(501) : "Step " + index, PlanItemState.PENDING)).collect(toImmutableList()))));
        var detail = reader.detail("workspace", id.toString());
        var current = detail.currentTurn().orElseThrow();
        assertThat(current.plan().orElseThrow()).hasSize(32);
        assertThat(current.plan().orElseThrow().getFirst().text()).isEqualTo("🧭".repeat(500));
        assertThat(current.planTruncated()).isTrue();
        assertThat(detail.truncated()).isTrue();
    }

    @Test
    void dropsPlanTailsBeforeExactDecisionsWhenTheSerializedBudgetIsFull()
            throws Exception
    {
        when(tasks.find(id)).thenReturn(Optional.of(task));
        when(turns.findActive(id)).thenReturn(Optional.of(active.withPlan(IntStream.range(0, 32)
                .mapToObj(index -> new PlanItem("\"".repeat(2000), PlanItemState.IN_PROGRESS)).collect(toImmutableList()))));
        AgentEventOutboxEntry request = message(active, "\"".repeat(16 * 1024), DeliveryKind.TURN);
        when(outbox.firstUserMessage(id)).thenReturn(Optional.of(request));
        when(outbox.firstUserMessage(id, active.id())).thenReturn(Optional.of(request));
        String authorization = "Exact authorization ".repeat(1000);
        when(approvals.listPending(active.id(), 17)).thenReturn(ImmutableList.of(approval(authorization, false, active.id())));
        var detail = reader.detail("workspace", id.toString());
        assertThat(detail.originalRequest()).isEmpty();
        assertThat(detail.currentTurn().orElseThrow().request()).isEmpty();
        assertThat(detail.currentTurn().orElseThrow().plan().orElseThrow()).hasSizeLessThan(32);
        assertThat(detail.currentTurn().orElseThrow().planTruncated()).isTrue();
        assertThat(detail.decisions()).singleElement().satisfies(decision -> assertThat(decision.detail()).isEqualTo(authorization));
        assertThat(detail.decisionsUnavailable()).isFalse();
        assertThat(detail.truncated()).isTrue();
        assertThat(MAPPER.writeValueAsBytes(detail).length).isLessThanOrEqualTo(128 * 1024);
    }

    @Test
    void refusesAnotherWorkspaceBeforeReadingTaskActivity()
    {
        when(tasks.find(id)).thenReturn(Optional.of(task));
        assertThatThrownBy(() -> reader.detail("other", id.toString())).isInstanceOf(CompanionReadUnavailable.class);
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
    void aReviewsVerdictIsItsResultOnceTheRunEnded()
    {
        AgentTask reviewTask = created(id, Optional.of("workspace"), false, "Review owner/repo#62", AgentLaneId.CODEX_CLI,
                RepositoryIdentity.valueOf("example/project"), Path.of("/tmp/review-worktree"), task.defaults(), NOW);
        when(tasks.find(id)).thenReturn(Optional.of(reviewTask));
        AgentReview review = new AgentReview("review", "workspace", "owner/repo", OptionalInt.of(62), OptionalLong.empty(), id.toString(), Optional.empty(),
                AgentReview.State.OPEN, false, Optional.empty(), Optional.empty(), Optional.empty(), 0, NOW, NOW, Optional.empty(), Optional.empty());
        when(reviews.findReviewByTask(id.toString())).thenReturn(Optional.of(review));
        when(evidence.of(reviewTask)).thenReturn(new CompanionResultEvidence.Evidence(Optional.empty(), Optional.empty(), Optional.empty(),
                Optional.of(new CompanionTaskContract.PullRequestRef("owner/repo", 62, "Fix the test")), Optional.of(new CompanionTaskContract.Findings(2, 0, 1, 1, 0))));
        // Before a verdict there is no result to show.
        assertThat(reader.detail("workspace", id.toString()).latestResult()).isEmpty();

        TurnId verdictTurn = TurnId.random();
        ReviewRun run = new ReviewRun("verdict", "review", 1, ReviewRun.Scope.FULL, "main", "0".repeat(40), "1".repeat(40), "3".repeat(40), Optional.empty(),
                Optional.empty(), ImmutableList.of(), ImmutableList.of(), ImmutableList.of(TurnId.random().toString(), verdictTurn.toString()), ReviewRun.State.ACCEPTED,
                Optional.of(new ReviewSummary(1, "Fix the test", ImmutableList.of(), "Two findings need fixes before merge.", Optional.empty(), ImmutableList.of())),
                Optional.empty(), Optional.empty(), ImmutableList.of(ReviewStep.initial()), false, ImmutableMap.of(), ImmutableMap.of(), ImmutableList.of(),
                Optional.empty(), 0, NOW.minusSeconds(60), NOW.minusSeconds(5), Optional.of(NOW.minusSeconds(5)));
        when(reviews.findReviewByTask(id.toString())).thenReturn(Optional.of(review.withLatestCompletedRun(run.id(), NOW)));
        when(reviews.findRun("verdict")).thenReturn(Optional.of(run));
        assertThat(reader.detail("workspace", id.toString()).latestResult()).get().satisfies(result -> {
            assertThat(result.turnId()).contains(verdictTurn.toString());
            assertThat(result.text()).isEqualTo("Two findings need fixes before merge.");
            assertThat(result.updatedAt()).isEqualTo(NOW.minusSeconds(5).toEpochMilli());
            assertThat(result.readyForDelivery()).isEmpty();
            assertThat(result.findings()).contains(new CompanionTaskContract.Findings(2, 0, 1, 1, 0));
            assertThat(result.pullRequest()).contains(new CompanionTaskContract.PullRequestRef("owner/repo", 62, "Fix the test"));
        });
    }

    @Test
    void onlyAnOpenReviewTakesFollowUpsAmongNonInteractiveTasks()
    {
        AgentTask reviewTask = created(id, Optional.of("workspace"), false, "Review owner/repo#62", AgentLaneId.CODEX_CLI,
                RepositoryIdentity.valueOf("example/project"), Path.of("/tmp/review-worktree"), task.defaults(), NOW);
        when(tasks.find(id)).thenReturn(Optional.of(reviewTask));
        // A CI fix or cherry-pick has no review.
        var other = reader.detail("workspace", id.toString());
        assertThat(other.interactive()).isFalse();
        assertThat(other.followUpAvailability()).isEqualTo("nonInteractive");
        AgentReview review = new AgentReview("review", "workspace", "owner/repo", OptionalInt.of(62), OptionalLong.empty(), id.toString(), Optional.empty(),
                AgentReview.State.OPEN, false, Optional.empty(), Optional.empty(), Optional.empty(), 0, NOW, NOW, Optional.empty(), Optional.empty());
        when(reviews.findReviewByTask(id.toString())).thenReturn(Optional.of(review));
        var open = reader.detail("workspace", id.toString());
        assertThat(open.interactive()).isTrue();
        assertThat(open.followUpAvailability()).isEqualTo("available");
        when(turns.findActive(id)).thenReturn(Optional.of(active));
        assertThat(reader.detail("workspace", id.toString()).followUpAvailability()).isEqualTo("running");
        when(turns.findActive(id)).thenReturn(Optional.empty());
        when(reviews.findReviewByTask(id.toString())).thenReturn(Optional.of(review.closed(NOW)));
        var ended = reader.detail("workspace", id.toString());
        assertThat(ended.interactive()).isFalse();
        assertThat(ended.followUpAvailability()).isEqualTo("nonInteractive");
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

    @Test
    void originalAndCurrentInputsUseOnlyTheirIndexedTaskOwnedBlobs()
    {
        when(tasks.find(id)).thenReturn(Optional.of(task));
        when(turns.findActive(id)).thenReturn(Optional.of(active));
        AgentEventOutboxEntry original = message(turn("first"), "Original user request", DeliveryKind.TURN);
        AgentEventOutboxEntry current = message(active, "Current turn initial input", DeliveryKind.TURN);
        when(outbox.firstUserMessage(id)).thenReturn(Optional.of(original));
        when(outbox.firstUserMessage(id, active.id())).thenReturn(Optional.of(current));
        var detail = reader.detail("workspace", id.toString());
        assertThat(detail.originalRequest())
                .contains(new CompanionTaskContract.OriginalRequest(original.turnId().orElseThrow().toString(), "Original user request", false, Optional.empty()));
        assertThat(detail.currentTurn().orElseThrow().request()).contains(new CompanionTaskContract.CurrentRequest("turn", "Current turn initial input", false));
        when(turns.findActive(id)).thenReturn(Optional.empty());
        assertThat(reader.detail("workspace", id.toString()).currentTurn()).isEmpty();
    }

    @Test
    void onlyLatestConfirmedGuidanceReplacesCurrentInputAndMissingTextDoesNotFallBack()
    {
        when(tasks.find(id)).thenReturn(Optional.of(task));
        when(turns.findActive(id)).thenReturn(Optional.of(active));
        AgentInputDelivery delivered = AgentInputDelivery.accepted(InputDeliveryId.random(), id, active.id(), "guidance", NOW.minusSeconds(3))
                .sending(NOW.minusSeconds(2)).delivered(NOW.minusSeconds(1));
        when(deliveries.latestDelivered(id, active.id())).thenReturn(ImmutableList.of(delivered));
        AgentEventOutboxEntry guidance = message(active, "Confirmed guidance", DeliveryKind.STEER);
        when(outbox.find(EventId.steerMessage(delivered.id()))).thenReturn(Optional.of(guidance));
        assertThat(reader.detail("workspace", id.toString()).currentTurn().orElseThrow().request())
                .contains(new CompanionTaskContract.CurrentRequest("steer", "Confirmed guidance", false));
        when(outbox.find(EventId.steerMessage(delivered.id()))).thenReturn(Optional.empty());
        assertThat(reader.detail("workspace", id.toString()).currentTurn().orElseThrow().request()).isEmpty();
        verify(outbox, never()).firstUserMessage(id, active.id());
        AgentInputDelivery tied = AgentInputDelivery.accepted(InputDeliveryId.random(), id, active.id(), "tied", delivered.createdAt())
                .sending(delivered.createdAt()).delivered(delivered.updatedAt());
        when(deliveries.latestDelivered(id, active.id())).thenReturn(ImmutableList.of(delivered, tied));
        assertThat(reader.detail("workspace", id.toString()).currentTurn().orElseThrow().request()).isEmpty();
    }

    @Test
    void rejectsWrongTaskTurnSourceAndUnconfirmedSteering()
    {
        when(tasks.find(id)).thenReturn(Optional.of(task));
        when(turns.findActive(id)).thenReturn(Optional.of(active));
        BlobRef blob = new BlobRef("blobs/input.txt", "text/plain", 3);
        AgentEventOutboxEntry wrongTurn = AgentEventOutboxEntry.pendingUserMessage(EventId.random(), id, TurnId.random(), blob, ImmutableList.of(), DeliveryKind.TURN, NOW);
        when(outbox.firstUserMessage(id, active.id())).thenReturn(Optional.of(wrongTurn));
        assertThat(reader.detail("workspace", id.toString()).currentTurn().orElseThrow().request()).isEmpty();
        AgentEventOutboxEntry wrongTask = AgentEventOutboxEntry.pendingUserMessage(
                EventId.random(), TaskId.random(), active.id(), blob, ImmutableList.of(), DeliveryKind.TURN, NOW);
        when(outbox.firstUserMessage(id)).thenReturn(Optional.of(wrongTask));
        assertThat(reader.detail("workspace", id.toString()).originalRequest()).isEmpty();
        AgentEventOutboxEntry steer = AgentEventOutboxEntry.pendingUserMessage(EventId.random(), id, active.id(), blob, ImmutableList.of(), DeliveryKind.STEER, NOW);
        when(outbox.firstUserMessage(id, active.id())).thenReturn(Optional.of(steer));
        assertThat(reader.detail("workspace", id.toString()).currentTurn().orElseThrow().request()).isEmpty();
        AgentEventOutboxEntry child = new AgentEventOutboxEntry(EventId.random(), id, Optional.of(active.id()),
                new AgentEventSource(Optional.of("child"), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty()),
                wrongTurn.payload(), NOW, Optional.empty());
        when(outbox.firstUserMessage(id, active.id())).thenReturn(Optional.of(child));
        assertThat(reader.detail("workspace", id.toString()).currentTurn().orElseThrow().request()).isEmpty();
        for (AgentInputDelivery.State state : ImmutableList.of(AgentInputDelivery.State.FAILED, AgentInputDelivery.State.UNKNOWN, AgentInputDelivery.State.SENDING)) {
            AgentInputDelivery invalid = new AgentInputDelivery(InputDeliveryId.random(), id, active.id(), "not-confirmed", state, NOW, NOW,
                    state == AgentInputDelivery.State.SENDING ? Optional.empty() : Optional.of("not confirmed"), 0);
            when(deliveries.latestDelivered(id, active.id())).thenReturn(ImmutableList.of(invalid));
            assertThat(reader.detail("workspace", id.toString()).currentTurn().orElseThrow().request()).isEmpty();
        }
        when(deliveries.latestDelivered(id, active.id())).thenReturn(ImmutableList.of());
        AgentEventOutboxEntry oversized = AgentEventOutboxEntry.pendingUserMessage(EventId.random(), id, active.id(),
                new BlobRef("blobs/too-large.txt", "text/plain", 1024 * 1024 + 1), ImmutableList.of(), DeliveryKind.TURN, NOW);
        when(outbox.firstUserMessage(id, active.id())).thenReturn(Optional.of(oversized));
        assertThat(reader.detail("workspace", id.toString()).currentTurn().orElseThrow().request()).isEmpty();
        verify(logs, never()).readBlob(any(), any());
    }

    @Test
    void queueRetryRequiresTheCurrentClaimAndOriginalQueuedMessage()
    {
        when(tasks.find(id)).thenReturn(Optional.of(task));
        QueuedInputId queuedId = QueuedInputId.random();
        TurnId retryId = TurnId.random();
        AgentTurn retry = AgentTurn.accepted(retryId, id, "queue:" + queuedId + ":" + retryId, active.settings().orElseThrow(), NOW);
        when(turns.findActive(id)).thenReturn(Optional.of(retry));
        AgentEventOutboxEntry earlier = message(turn("known-unsent"), "Queued request", DeliveryKind.QUEUED);
        BlobRef blob = ((AgentEventOutboxPayload.UserMessageBlob) earlier.payload()).textBlob();
        QueuedAgentInput claim = QueuedAgentInput.queued(queuedId, id, 1, "queued", blob, "Queued request", active.settings().orElseThrow(), NOW)
                .starting(retryId, earlier.eventId(), NOW);
        when(queues.find(queuedId)).thenReturn(Optional.of(claim));
        when(outbox.find(earlier.eventId())).thenReturn(Optional.of(earlier));
        assertThat(reader.detail("workspace", id.toString()).currentTurn().orElseThrow().request())
                .contains(new CompanionTaskContract.CurrentRequest("turn", "Queued request", false));
        when(queues.find(queuedId)).thenReturn(Optional.of(claim.paused("not current", NOW)));
        assertThat(reader.detail("workspace", id.toString()).currentTurn().orElseThrow().request()).isEmpty();
        when(queues.find(queuedId)).thenReturn(Optional.of(claim.paused("retry", NOW).starting(TurnId.random(), earlier.eventId(), NOW)));
        assertThat(reader.detail("workspace", id.toString()).currentTurn().orElseThrow().request()).isEmpty();
    }

    @Test
    void boundedUtf8InputDisclosesShorteningAndMissingOrMalformedBlobsStayUnavailable()
    {
        when(tasks.find(id)).thenReturn(Optional.of(task));
        when(turns.findActive(id)).thenReturn(Optional.of(active));
        AgentEventOutboxEntry message = message(active, "🧭".repeat(5000), DeliveryKind.TURN);
        when(outbox.firstUserMessage(id)).thenReturn(Optional.of(message));
        when(outbox.firstUserMessage(id, active.id())).thenReturn(Optional.of(message));
        var detail = reader.detail("workspace", id.toString());
        assertThat(detail.originalRequest().orElseThrow().text().getBytes(StandardCharsets.UTF_8)).hasSize(16 * 1024);
        assertThat(detail.originalRequest().orElseThrow().truncated()).isTrue();
        assertThat(detail.currentTurn().orElseThrow().request().orElseThrow().truncated()).isTrue();
        assertThat(detail.truncated()).isTrue();
        BlobRef blob = ((AgentEventOutboxPayload.UserMessageBlob) message.payload()).textBlob();
        when(logs.readBlob(id, blob)).thenReturn(ByteBuffer.wrap(new byte[] {(byte) 0xFF}));
        assertThat(reader.detail("workspace", id.toString()).originalRequest()).isEmpty();
        when(logs.readBlob(id, blob)).thenThrow(new AgentStorageException("Missing owned blob"));
        assertThat(reader.detail("workspace", id.toString()).currentTurn().orElseThrow().request()).isEmpty();
    }

    @Test
    void listsRelatedPullRequestsInTheMacsOrderWithNullsForAStartedTaskWithoutOne()
    {
        when(tasks.find(id)).thenReturn(Optional.of(task));
        String started = TaskId.random().toString();
        Optional<String> none = Optional.empty();
        when(related.list("workspace", id.toString())).thenReturn(ImmutableList.of(
                new Item(Relation.THIS, none, "example/project", pull(12, "Fix the parser", "MERGED", true), Optional.empty()),
                new Item(Relation.STARTED_FROM_HERE, Optional.of("UPSTREAM"), "example/client", Optional.empty(),
                        Optional.of(new TaskRef("client", started, "Update the client", "RUNNING"))),
                new Item(Relation.LINKED, none, "example/other", pull(7, "example/other#7", "unknown", false), Optional.empty())));
        var detail = reader.detail("workspace", id.toString());
        assertThat(detail.relatedPullRequests()).containsExactly(
                new RelatedPullRequest("THIS", "example/project", Optional.of(12), "Fix the parser", Optional.of("merged"), true, none, none, none),
                new RelatedPullRequest("STARTED_FROM_HERE", "example/client", Optional.empty(), "Update the client", none, false, Optional.of(started), Optional.of("client"),
                        Optional.of("RUNNING")),
                new RelatedPullRequest("LINKED", "example/other", Optional.of(7), "example/other#7", Optional.of("unknown"), false, none, none, none));
        JsonNode encoded = MAPPER.valueToTree(detail).path("relatedPullRequests").get(1);
        assertThat(ImmutableList.copyOf(encoded.fieldNames()))
                .containsExactlyInAnyOrder("relation", "repository", "number", "title", "state", "draft", "taskID", "taskWorkspaceID", "taskState");
        assertThat(encoded.get("number").isNull()).isTrue();
        assertThat(encoded.get("state").isNull()).isTrue();
    }

    @Test
    void leavesRelatedPullRequestsOutOfANonInteractiveTaskOrAFailedRead()
    {
        when(tasks.find(id)).thenReturn(Optional.of(created(id, Optional.of("workspace"), false, "Fix CI", AgentLaneId.CODEX_CLI,
                RepositoryIdentity.valueOf("example/project"), Path.of("/tmp/ci-worktree"), task.defaults(), NOW)));
        assertThat(reader.detail("workspace", id.toString()).relatedPullRequests()).isEmpty();
        verify(related, never()).list(any(), any());
        when(tasks.find(id)).thenReturn(Optional.of(task));
        when(related.list("workspace", id.toString())).thenThrow(new IllegalStateException("Cannot read linked work"));
        assertThat(reader.detail("workspace", id.toString()).relatedPullRequests()).isEmpty();
    }

    @Test
    void cutsRelatedPullRequestsAtThirtyAndBeforeTheResultUnderEnvelopePressure()
            throws Exception
    {
        TaskSummary summary = new TaskSummary("Completed task result", Optional.empty(), task.metrics(), Optional.empty(), ImmutableList.of());
        when(tasks.find(id)).thenReturn(Optional.of(task.complete(summary, NOW, NOW.plus(Duration.ofDays(7)))));
        when(related.list("workspace", id.toString())).thenReturn(mentioned(35, "Change"));
        assertThat(reader.detail("workspace", id.toString()).relatedPullRequests()).extracting(RelatedPullRequest::number)
                .containsExactlyElementsOf(IntStream.rangeClosed(1, 30).mapToObj(Optional::of).collect(toImmutableList()));
        // Each control character is escaped to six bytes, so thirty full titles overflow the envelope.
        when(related.list("workspace", id.toString())).thenReturn(mentioned(30, "\0".repeat(3000)));
        var detail = reader.detail("workspace", id.toString());
        assertThat(detail.relatedPullRequests()).isNotEmpty().hasSizeLessThan(30);
        assertThat(detail.relatedPullRequests().getFirst().title()).hasSize(2000);
        assertThat(detail.latestResult()).isPresent();
        assertThat(detail.truncated()).isTrue();
        assertThat(MAPPER.writeValueAsBytes(detail).length).isLessThanOrEqualTo(128 * 1024);
    }

    private static ImmutableList<Item> mentioned(int count, String title)
    {
        return IntStream.rangeClosed(1, count).mapToObj(number -> new Item(Relation.MENTIONED, Optional.empty(), "example/project", pull(number, title, "open", false),
                Optional.empty())).collect(toImmutableList());
    }

    private static Optional<LinkedPullRequest> pull(int number, String title, String state, boolean draft)
    {
        return Optional.of(new LinkedPullRequest(number, title, state, draft, Optional.empty(), Optional.empty()));
    }

    private AgentEventOutboxEntry message(AgentTurn turn, String text, DeliveryKind kind)
    {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        BlobRef blob = new BlobRef("blobs/" + UUID.randomUUID() + ".txt", "text/plain", bytes.length);
        when(logs.readBlob(turn.taskId(), blob)).thenAnswer(ignored -> ByteBuffer.wrap(bytes));
        return AgentEventOutboxEntry.pendingUserMessage(EventId.random(), turn.taskId(), turn.id(), blob, ImmutableList.of(), kind, NOW);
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
