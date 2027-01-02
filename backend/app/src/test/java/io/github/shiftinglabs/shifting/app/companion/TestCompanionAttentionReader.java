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

import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.agent.core.AgentApproval;
import io.github.shiftinglabs.shifting.agent.core.AgentAttention;
import io.github.shiftinglabs.shifting.agent.core.AgentEventPayload.ApprovalOutcome;
import io.github.shiftinglabs.shifting.agent.core.ApprovalId;
import io.github.shiftinglabs.shifting.agent.core.ApprovalRequest;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TurnId;
import io.github.shiftinglabs.shifting.agent.core.store.AgentApprovalStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentAttentionStore;
import io.github.shiftinglabs.shifting.agent.spi.AgentApprovalHandler;
import io.github.shiftinglabs.shifting.agent.spi.ProviderApprovalRequest;
import io.github.shiftinglabs.shifting.agent.spi.ProviderApprovalScope;
import io.github.shiftinglabs.shifting.app.companion.CompanionAttentionContract.Approval;
import io.github.shiftinglabs.shifting.app.companion.CompanionAttentionContract.Entry;
import io.github.shiftinglabs.shifting.app.companion.CompanionAttentionContract.Index;
import io.github.shiftinglabs.shifting.app.home.PullDecisions;
import io.github.shiftinglabs.shifting.app.notices.AppNotice;
import io.github.shiftinglabs.shifting.app.notices.AppNoticeService;
import io.github.shiftinglabs.shifting.app.notices.HomeNotices;
import io.github.shiftinglabs.shifting.app.notices.PullFacts;
import io.github.shiftinglabs.shifting.app.service.InMemoryAppSettingsStore;
import io.github.shiftinglabs.shifting.core.domain.AssistantReport;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import org.junit.jupiter.api.Test;
import org.mockito.MockMakers;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.IntStream;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static io.github.shiftinglabs.shifting.app.companion.TestCompanionCatalogService.workspace;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class TestCompanionAttentionReader
{
    private static final Instant NOW = Instant.parse("2026-09-01T12:00:00Z");
    private static final ObjectMapper MAPPER = new ObjectMapper().findAndRegisterModules();
    private final AgentAttentionStore source = mock(AgentAttentionStore.class);
    private final WorkspaceStore workspaces = mock(WorkspaceStore.class);
    private final AgentApprovalStore approvals = mock(AgentApprovalStore.class);
    private final AppNoticeService notices = mock(AppNoticeService.class);
    private final PullDecisions pullDecisions = mock(PullDecisions.class);
    private final CompanionHomeTaskCards taskCards = mock(CompanionHomeTaskCards.class);
    private final InMemoryAppSettingsStore settings = new InMemoryAppSettingsStore();
    private final ObjectMapper mapper = spy(MAPPER);

    @Test
    void usesOnlyWatchedSourceScopeAndAuthoritativeDecisionTimes()
    {
        AgentAttention pending = decision(Optional.empty(), Optional.empty(), NOW.minusSeconds(30));
        AgentAttention answered = decision(Optional.of(NOW.minusSeconds(1)), Optional.of(ApprovalOutcome.ALLOWED), NOW.minusSeconds(60));
        when(source.decisions(any(), any(), any(), eq(201))).thenReturn(ImmutableList.of(answered, pending));
        when(source.results(any(), any(), eq(201))).thenReturn(ImmutableList.of());
        Index index = reader().current();
        assertThat(index.entries()).extracting(Entry::status).containsExactly("pending", "resolved");
        assertThat(index.entries().getFirst().deadline()).contains(pending.occurredAt().plus(AgentApprovalHandler.WAIT).toEpochMilli());
        assertThat(index.entries().get(1).revision()).isEqualTo(answered.resolvedAt().orElseThrow().toEpochMilli());
        assertThat(index.entries()).extracting(Entry::ask).containsExactly(Optional.of("approval"), Optional.empty());
        verify(source).decisions(eq(ImmutableSet.of("watched")), eq(NOW.minus(AgentApprovalHandler.WAIT)), any(), eq(201));
        assertThat(index.truncated()).isFalse();
    }

    @Test
    void keepsResultIdentityStableAcrossDailyLeaseRenewalAndExpiresTerminalResults()
    {
        AgentAttention result = result("Task", Optional.empty());
        AgentAttention expired = result("Old", Optional.of(NOW.minus(Duration.ofDays(8))));
        when(source.decisions(any(), any(), any(), eq(201))).thenReturn(ImmutableList.of());
        when(source.results(any(), any(), eq(201))).thenReturn(ImmutableList.of(result, expired));
        Entry row = reader().current().entries().getFirst();
        assertThat(row.id()).isEqualTo(result.id());
        assertThat(row.revision()).isZero();
        assertThat(row.expiresAt()).isEqualTo(Instant.parse("2026-10-01T00:00:00Z").toEpochMilli());
        assertThat(reader().current().entries()).hasSize(1);
    }

    @Test
    void marksAResultClearedFromHomeWithTheClearsTime()
    {
        AgentAttention seen = result("Seen", Optional.empty());
        AgentAttention open = result("Open", Optional.empty());
        AgentAttention later = new AgentAttention(seen.taskId().toString(), AgentAttention.Kind.RESULT, "watched", seen.taskId(), Optional.empty(), "Later",
                NOW.minusSeconds(30), Optional.of(NOW.minusSeconds(30)), Optional.empty(), Optional.empty());
        when(source.decisions(any(), any(), any(), eq(201))).thenReturn(ImmutableList.of());
        when(source.results(any(), any(), eq(201))).thenReturn(ImmutableList.of(seen, open, later));
        CompanionAttentionReader reader = reader();
        // Cleared a minute ago, on the Mac or a phone: the results it saw carry that time, and one that came after it stays open.
        new HomeNotices(notices, settings, mock(PullFacts.class), Clock.fixed(NOW.minusSeconds(60), ZoneOffset.UTC)).clear("finished:" + seen.taskId(), Optional.empty());
        assertThat(reader.current().entries()).extracting(Entry::title, Entry::clearedAt)
                .containsExactlyInAnyOrder(tuple("Seen", Optional.of(NOW.minusSeconds(60).toEpochMilli())), tuple("Open", Optional.empty()), tuple("Later", Optional.empty()));
    }

    @Test
    void carriesALonePendingQuestionSoThePhoneCanAnswerItAtOnce()
    {
        String lone = "{\"questions\":[{\"question\":\"Which color?\",\"options\":[{\"label\":\"Red\"},{\"label\":\"Blue\"}]}]}";
        Entry entry = pendingQuestion(lone);
        assertThat(entry.ask()).contains("question");
        assertThat(entry.question()).contains(new CompanionAttentionContract.Question(
                UUID.nameUUIDFromBytes("Which color?".getBytes(StandardCharsets.UTF_8)).toString(), "Which color?", ImmutableList.of("Red", "Blue")));
        // Two questions need the task read, as do cards that do not parse; both still name a question.
        String two = "{\"questions\":[{\"question\":\"A?\",\"options\":[]},{\"question\":\"B?\",\"options\":[]}]}";
        for (String detail : ImmutableList.of(two, "not json", "{\"questions\":[{\"question\":\"Which?\",\"options\":[{\"label\":\"Red\"},{\"label\":\"Red\"}]}]}")) {
            Entry other = pendingQuestion(detail);
            assertThat(other.ask()).contains("question");
            assertThat(other.question()).isEmpty();
        }
    }

    @Test
    void carriesAPendingApprovalsCommandSoThePhoneCanAnswerItAtOnce()
    {
        ProviderApprovalScope scope = new ProviderApprovalScope(ProviderApprovalScope.Operation.NETWORK_ACCESS, ImmutableList.of("example.com"), Optional.of("owner/repo"));
        Entry entry = pendingDecision(ImmutableList.of(), "", Optional.of("npm install"), Optional.of(scope));
        assertThat(entry.ask()).contains("approval");
        assertThat(entry.question()).isEmpty();
        assertThat(entry.approval()).contains(new Approval(Optional.of("npm install"), Optional.of("owner/repo"), ImmutableList.of("example.com")));
        assertThat(pendingDecision(ImmutableList.of(), "", Optional.of("echo \u202Ehs"), Optional.empty()).approval().orElseThrow().command()).contains("echo ⟨U+202E⟩hs");
        // A command too long to carry waits for the task read, which shows it whole; the card still names an approval.
        Entry oversized = pendingDecision(ImmutableList.of(), "", Optional.of("x".repeat(2049)), Optional.empty());
        assertThat(oversized.ask()).contains("approval");
        assertThat(oversized.approval()).isEmpty();
        assertThat(pendingQuestion("not json").approval()).isEmpty();
    }

    private Entry pendingQuestion(String detail)
    {
        return pendingDecision(ImmutableList.of(ProviderApprovalRequest.QUESTION_TOOL), detail, Optional.empty(), Optional.empty());
    }

    private Entry pendingDecision(List<String> permissions, String detail, Optional<String> command, Optional<ProviderApprovalScope> scope)
    {
        AgentAttention pending = decision(Optional.empty(), Optional.empty(), NOW.minusSeconds(30));
        AgentApproval question = mock(AgentApproval.class, withSettings().mockMaker(MockMakers.INLINE));
        ApprovalRequest request = mock(ApprovalRequest.class, withSettings().mockMaker(MockMakers.INLINE));
        ProviderApprovalRequest card = mock(ProviderApprovalRequest.class, withSettings().mockMaker(MockMakers.INLINE));
        when(question.request()).thenReturn(request);
        when(request.id()).thenReturn(ApprovalId.valueOf(pending.id()));
        when(request.providerRequest()).thenReturn(card);
        when(card.requestedPermissions()).thenReturn(permissions);
        when(card.detail()).thenReturn(detail);
        when(card.command()).thenReturn(command);
        when(card.scope()).thenReturn(scope);
        when(approvals.listPending()).thenReturn(ImmutableList.of(question));
        when(source.decisions(any(), any(), any(), eq(201))).thenReturn(ImmutableList.of(pending));
        when(source.results(any(), any(), eq(201))).thenReturn(ImmutableList.of());
        return reader().current().entries().getFirst();
    }

    @Test
    void expiredDecisionIsNotReportedAsAnAnswer()
    {
        when(source.decisions(any(), any(), any(), eq(201))).thenReturn(ImmutableList.of(decision(Optional.empty(), Optional.empty(), NOW.minusSeconds(301))));
        when(source.results(any(), any(), eq(201))).thenReturn(ImmutableList.of());
        assertThat(reader().current().entries().getFirst().status()).isEqualTo("expired");
    }

    @Test
    void boundsEscapedMetadataAndRetainsPendingAheadOfResults()
            throws Exception
    {
        when(source.decisions(any(), any(), any(), eq(201))).thenReturn(ImmutableList.of(decision(Optional.empty(), Optional.empty(), NOW.minusSeconds(30))));
        when(source.results(any(), any(), eq(201))).thenReturn(IntStream.range(0, 201)
                .mapToObj(index -> result("\u0001".repeat(1000), Optional.empty())).collect(toImmutableList()));
        Index index = reader().current();
        assertThat(index.entries().getFirst().status()).isEqualTo("pending");
        assertThat(index.truncated()).isTrue();
        assertThat(index.entries()).hasSizeLessThan(200);
        assertThat(MAPPER.writeValueAsBytes(index.entries())).hasSizeLessThanOrEqualTo(64 * 1024);
        assertThat(MAPPER.writeValueAsString(index)).doesNotContain("body", "requestJson", "logs", "command", "answers");
    }

    @Test
    void fillsTheBoundEncodingEachEntryOnce()
            throws Exception
    {
        when(source.decisions(any(), any(), any(), eq(201))).thenReturn(ImmutableList.of());
        when(source.results(any(), any(), eq(201))).thenReturn(IntStream.range(0, 201)
                .mapToObj(index -> result("\u0001".repeat(256), Optional.empty())).collect(toImmutableList()));
        List<Entry> entries = reader().current().entries();
        // Entries of one size: as many as fit are kept, and one more would not fit.
        assertThat(MAPPER.writeValueAsBytes(entries)).hasSizeLessThanOrEqualTo(CompanionAttentionReader.MAX_BYTES);
        assertThat(MAPPER.writeValueAsBytes(ImmutableList.builder().addAll(entries).add(entries.getLast()).build())).hasSizeGreaterThan(CompanionAttentionReader.MAX_BYTES);
        verify(mapper, never()).writeValueAsBytes(argThat(value -> value instanceof List<?> list && !list.isEmpty()));
    }

    @Test
    void sendsOnlyResultsThatReachTheUserOnTheMac()
    {
        AgentAttention delivered = result("Opened a pull request", Optional.empty());
        AgentAttention quiet = result("Ran a check", Optional.empty());
        when(source.decisions(any(), any(), any(), eq(201))).thenReturn(ImmutableList.of());
        when(source.results(any(), any(), eq(201))).thenReturn(ImmutableList.of(delivered, quiet));
        CompanionAttentionReader reader = reader(ImmutableMap.of(quiet.taskId(), AssistantReport.Delivery.PASSIVE));
        assertThat(reader.current().entries()).extracting(Entry::id).containsExactly(delivered.id());
    }

    @Test
    void carriesTheHomeVerdictOfPendingDecisionsAndResultsOnly()
            throws Exception
    {
        AgentAttention pending = decision(Optional.empty(), Optional.empty(), NOW.minusSeconds(30));
        AgentAttention answered = decision(Optional.of(NOW.minusSeconds(1)), Optional.of(ApprovalOutcome.ALLOWED), NOW.minusSeconds(60));
        AgentAttention delivered = result("Opened a pull request", Optional.empty());
        when(source.decisions(any(), any(), any(), eq(201))).thenReturn(ImmutableList.of(answered, pending));
        when(source.results(any(), any(), eq(201))).thenReturn(ImmutableList.of(delivered));
        when(taskCards.decisionVerdict(any())).thenReturn(Optional.of("Claude wants to run the catalog tests."));
        when(taskCards.resultVerdict(any())).thenReturn("Draft PR owner/repo#58 is ready: checks pass.");
        Index index = reader().current();
        assertThat(index.entries()).extracting(Entry::verdict).containsExactly(Optional.of("Claude wants to run the catalog tests."), Optional.empty(),
                Optional.of("Draft PR owner/repo#58 is ready: checks pass."));
        verify(taskCards).decisionVerdict(pending.id());
        // A verdict the card cannot give leaves the entry without one, not the snapshot without the entry.
        when(taskCards.decisionVerdict(any())).thenThrow(new IllegalStateException("unreadable card"));
        assertThat(reader().current().entries()).hasSize(3);
        assertThat(MAPPER.writeValueAsString(reader().current().entries().getFirst())).doesNotContain("verdict");
    }

    /** A review's verdict announces itself on the Mac, findings or not; a review whose latest turn isn't its verdict stays quiet there and here. */
    @Test
    void sendsAReviewResultOnlyWhenItsVerdictNoticeReachesTheUser()
    {
        AgentAttention verdict = result("Review owner/repo#62", Optional.empty());
        AgentAttention explained = result("Review owner/repo#63", Optional.empty());
        when(source.decisions(any(), any(), any(), eq(201))).thenReturn(ImmutableList.of());
        when(source.results(any(), any(), eq(201))).thenReturn(ImmutableList.of(verdict, explained));
        CompanionAttentionReader reader = reader(ImmutableMap.of(explained.taskId(), AssistantReport.Delivery.PASSIVE), Optional.of("review"));
        assertThat(reader.current().entries()).extracting(Entry::id, Entry::turnId).containsExactly(tuple(verdict.id(), verdict.turnId().map(TurnId::toString)));
    }

    @Test
    void disclosesSaturatedSourcePagesEvenWhenTheExpiryBoundaryIsFiltered()
    {
        when(source.decisions(any(), any(), any(), eq(201))).thenReturn(ImmutableList.of());
        when(source.results(any(), any(), eq(201))).thenReturn(ImmutableList.<AgentAttention>builder()
                .addAll(IntStream.range(0, 200).mapToObj(index -> result("", Optional.empty())).collect(toImmutableList()))
                .add(result("", Optional.of(NOW.minus(Duration.ofDays(7))))).build());
        Index index = reader().current();
        assertThat(index.entries()).hasSize(200);
        assertThat(index.truncated()).isTrue();
    }

    private CompanionAttentionReader reader()
    {
        return reader(ImmutableMap.of());
    }

    /** A reader whose tasks' results were delivered, except those given another delivery. */
    @SuppressWarnings("unchecked")
    private CompanionAttentionReader reader(Map<TaskId, AssistantReport.Delivery> deliveries)
    {
        return reader(deliveries, Optional.empty());
    }

    /** As above, each notice naming this review. */
    @SuppressWarnings("unchecked")
    private CompanionAttentionReader reader(Map<TaskId, AssistantReport.Delivery> deliveries, Optional<String> reviewId)
    {
        when(workspaces.findAll()).thenReturn(ImmutableList.of(workspace("watched", "Project")));
        doAnswer(call -> ((Collection<TaskId>) call.getArgument(0)).stream().map(task -> new AppNotice("finished:" + task,
                AppNotice.Kind.TURN_FINISHED, task.toString(), "watched", Optional.empty(), reviewId, "Task", Optional.empty(), Optional.empty(), Optional.empty(),
                Optional.empty(), "Done", "owner/repo", "claude", Optional.empty(), NOW, Optional.empty())
                .delivered(deliveries.getOrDefault(task, AssistantReport.Delivery.ANNOUNCE), "The turn delivered its work.")).collect(toImmutableList()))
                .when(notices).taskAlerts(any());
        when(pullDecisions.quiet(any())).thenAnswer(call -> call.getArgument(0));
        return new CompanionAttentionReader(source, approvals, workspaces, notices,
                new HomeNotices(notices, settings, mock(PullFacts.class), Clock.fixed(NOW, ZoneOffset.UTC)), taskCards, pullDecisions, mapper,
                Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private static AgentAttention decision(Optional<Instant> resolvedAt, Optional<ApprovalOutcome> outcome, Instant requestedAt)
    {
        return new AgentAttention(UUID.randomUUID().toString(), AgentAttention.Kind.DECISION, "watched", TaskId.random(), Optional.of(TurnId.random()),
                "Decision needed", requestedAt, Optional.empty(), resolvedAt, outcome);
    }

    private static AgentAttention result(String title, Optional<Instant> terminalAt)
    {
        TurnId turnId = TurnId.random();
        return new AgentAttention(turnId.toString(), AgentAttention.Kind.RESULT, "watched", TaskId.random(), Optional.of(turnId), title,
                NOW.minus(Duration.ofDays(9)), terminalAt, Optional.empty(), Optional.empty());
    }
}
