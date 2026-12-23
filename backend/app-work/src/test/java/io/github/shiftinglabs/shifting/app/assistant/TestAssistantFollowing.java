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
import com.google.common.hash.Hashing;
import io.github.shiftinglabs.shifting.agent.core.AgentApproval;
import io.github.shiftinglabs.shifting.agent.core.AgentEventEnvelope;
import io.github.shiftinglabs.shifting.agent.core.AgentEventPayload;
import io.github.shiftinglabs.shifting.agent.core.AgentEventSource;
import io.github.shiftinglabs.shifting.agent.core.AgentHistoryPage;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskDefaults;
import io.github.shiftinglabs.shifting.agent.core.AgentTurn;
import io.github.shiftinglabs.shifting.agent.core.AgentTurnSettings;
import io.github.shiftinglabs.shifting.agent.core.ApprovalDecision;
import io.github.shiftinglabs.shifting.agent.core.ApprovalId;
import io.github.shiftinglabs.shifting.agent.core.ApprovalRequest;
import io.github.shiftinglabs.shifting.agent.core.EventId;
import io.github.shiftinglabs.shifting.agent.core.RepositoryIdentity;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TaskState;
import io.github.shiftinglabs.shifting.agent.core.TurnId;
import io.github.shiftinglabs.shifting.agent.core.TurnState;
import io.github.shiftinglabs.shifting.agent.core.store.AgentApprovalStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTurnStore;
import io.github.shiftinglabs.shifting.agent.core.store.TaskLogStore;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.AgentPermissionPolicy;
import io.github.shiftinglabs.shifting.agent.spi.DevelopmentResultReport;
import io.github.shiftinglabs.shifting.agent.spi.ProviderAgentEventSource;
import io.github.shiftinglabs.shifting.agent.spi.ProviderApprovalRequest;
import io.github.shiftinglabs.shifting.app.agent.TaskPublicationService;
import io.github.shiftinglabs.shifting.app.agent.runtime.LaneAgents;
import io.github.shiftinglabs.shifting.app.config.WriteVersion;
import io.github.shiftinglabs.shifting.app.git.command.GitCommandRunner;
import io.github.shiftinglabs.shifting.app.home.HomeDecisions;
import io.github.shiftinglabs.shifting.app.notices.AppNotice;
import io.github.shiftinglabs.shifting.app.notices.AppNoticeService;
import io.github.shiftinglabs.shifting.app.notices.HomeNotices;
import io.github.shiftinglabs.shifting.app.notices.PullFacts;
import io.github.shiftinglabs.shifting.app.notices.ToldTasks;
import io.github.shiftinglabs.shifting.app.notices.WaitingCards;
import io.github.shiftinglabs.shifting.app.service.InMemoryAppSettingsStore;
import io.github.shiftinglabs.shifting.app.service.ai.TextOnlyHelper;
import io.github.shiftinglabs.shifting.app.service.settings.SetupPreferences;
import io.github.shiftinglabs.shifting.app.service.settings.SetupSettingsService;
import io.github.shiftinglabs.shifting.app.workspace.TaskPullRequestOwnership;
import io.github.shiftinglabs.shifting.core.domain.AgendaTarget;
import io.github.shiftinglabs.shifting.core.domain.AssistantAssessment;
import io.github.shiftinglabs.shifting.core.domain.AssistantConversation;
import io.github.shiftinglabs.shifting.core.domain.AssistantFollow;
import io.github.shiftinglabs.shifting.core.domain.AssistantRead;
import io.github.shiftinglabs.shifting.core.domain.AssistantReport;
import io.github.shiftinglabs.shifting.core.domain.HomeDecision;
import io.github.shiftinglabs.shifting.core.domain.PrTimelineEvent;
import io.github.shiftinglabs.shifting.core.domain.PrTimelinePayload;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.domain.PullRequestDetail;
import io.github.shiftinglabs.shifting.core.domain.RuleAuthorization;
import io.github.shiftinglabs.shifting.core.domain.RuleRun;
import io.github.shiftinglabs.shifting.core.domain.StoredPrDetail;
import io.github.shiftinglabs.shifting.core.domain.WorkItem;
import io.github.shiftinglabs.shifting.core.review.AgentReview;
import io.github.shiftinglabs.shifting.core.review.AgentReviewStore;
import io.github.shiftinglabs.shifting.core.review.ReviewFinding;
import io.github.shiftinglabs.shifting.core.review.ReviewRun;
import io.github.shiftinglabs.shifting.core.store.AssistantFollowStore;
import io.github.shiftinglabs.shifting.core.store.DecisionEventStore;
import io.github.shiftinglabs.shifting.core.store.HomeDecisionStore;
import io.github.shiftinglabs.shifting.core.store.PrDetailStore;
import io.github.shiftinglabs.shifting.core.store.PullRequestStore;
import io.github.shiftinglabs.shifting.core.store.WorkItemStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;
import java.util.concurrent.ExecutorService;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static io.github.shiftinglabs.shifting.agent.core.AgentTaskFixtures.created;
import static io.github.shiftinglabs.shifting.app.service.ai.TextOnlyHelper.BACKGROUND_RUNTIME;
import static java.nio.charset.StandardCharsets.UTF_8;
import static java.util.Comparator.comparing;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.MockMakers.INLINE;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class TestAssistantFollowing
{
    private static final Instant NOW = Instant.parse("2026-10-17T01:00:00Z");
    private static final String CONVERSATION = UUID.randomUUID().toString();
    private static final TaskId TASK = TaskId.random();
    private static final TurnId TURN = TurnId.random();
    private static final String BUILD = "0123456789ab+changes";
    private static final String EVIDENCE = "Retained evidence (bounded, not a complete transcript):\n";
    private final MemoryAssistantStore conversations = new MemoryAssistantStore();
    private final MemoryFollows follows = new MemoryFollows();
    private final AgentTaskStore tasks = mock(AgentTaskStore.class);
    private final AgentTurnStore turns = mock(AgentTurnStore.class);
    private final TaskLogStore logs = mock(TaskLogStore.class);
    private final WorkItemStore workItems = mock(WorkItemStore.class);
    private final AgentApprovalStore approvals = mock(AgentApprovalStore.class);
    private final AgentReviewStore reviews = mock(AgentReviewStore.class);
    private final AssistantContinuation continuation = mock(AssistantContinuation.class);
    private final AppNoticeService notices = mock(AppNoticeService.class);
    private final SetupSettingsService setup = mock(SetupSettingsService.class);
    private final LaneAgents lanes = mock(LaneAgents.class);
    private final TextOnlyHelper textOnly = mock(TextOnlyHelper.class);
    private final TaskPullRequestOwnership ownership = mock(TaskPullRequestOwnership.class);
    private final ObjectProvider<TaskPublicationService> publications = mock();
    private final TaskPublicationService publication = mock(TaskPublicationService.class);
    private final ExecutorService executor = mock(ExecutorService.class);
    private final WriteVersion writes = new WriteVersion();
    private final PullRequestStore pullRequests = mock(PullRequestStore.class);
    private final PrDetailStore details = mock(PrDetailStore.class);
    private final PullFacts facts = new PullFacts(ownership, pullRequests, details, writes);
    private final TickingClock clock = new TickingClock();
    private final HomeNotices home = new HomeNotices(notices, new InMemoryAppSettingsStore(), clock);
    private final MemoryDecisions decided = new MemoryDecisions();
    private final WaitingCards cards = new WaitingCards(home, follows, tasks, turns, facts, mock(GitCommandRunner.class), new HomeDecisions(decided, clock),
            mock(DecisionEventStore.class), clock);
    private final List<Runnable> queued = new ArrayList<>();
    private final AgentTask task = mock(AgentTask.class, withSettings().mockMaker(INLINE));
    private final AgentTurn turn = mock(AgentTurn.class, withSettings().mockMaker(INLINE));
    private final ToldTasks toldTasks = new ToldTasks(new InMemoryAppSettingsStore(), tasks, follows, clock);
    private AssistantFollowing following;

    @TempDir
    private Path directory;

    @BeforeEach
    void setUp()
            throws Exception
    {
        when(task.id()).thenReturn(TASK);
        when(task.laneId()).thenReturn(new AgentLaneId("claude"));
        when(task.defaults()).thenReturn(new AgentTaskDefaults(Optional.of("sonnet"), Optional.empty(), AgentPermissionPolicy.AUTO));
        when(task.workspaceId()).thenReturn(Optional.of("workspace"));
        when(task.title()).thenReturn("Fix the test");
        when(task.state()).thenReturn(TaskState.OPEN);
        when(task.terminalReason()).thenReturn(Optional.empty());
        when(turn.id()).thenReturn(TURN);
        when(turn.state()).thenReturn(TurnState.COMPLETED);
        when(tasks.find(TASK)).thenReturn(Optional.of(task));
        when(turns.findLatest(any())).thenReturn(ImmutableMap.of(TASK, turn));
        when(logs.readAfter(any(), anyLong(), anyInt())).thenReturn(ImmutableList.of());
        when(logs.readHistory(any(), any(), any())).thenReturn(new AgentHistoryPage(ImmutableList.of(), OptionalLong.empty(), OptionalLong.empty(), 0));
        when(notices.current(anyCollection())).thenReturn(ImmutableList.of(notice(AppNotice.Kind.TURN_FINISHED, "Result ready")));
        SetupPreferences preferences = mock(SetupPreferences.class, withSettings().mockMaker(INLINE));
        when(preferences.assistantEnabled()).thenReturn(true);
        when(setup.preferences()).thenReturn(preferences);
        answering(answer("The observed checks passed.", true));
        doAnswer(call -> queued.add(call.getArgument(0))).when(executor).execute(any());
        when(publications.getObject()).thenReturn(publication);
        conversations.save(AssistantConversation.start(CONVERSATION, "Fix the test", NOW.minus(Duration.ofDays(40))));
        follows.save(new AssistantFollow(CONVERSATION, TASK.toString(), NOW.minus(Duration.ofDays(40)), 0, "Fix the test"));
        following = create();
    }

    private AssistantFollowing create()
    {
        return new AssistantFollowing(follows, conversations, tasks, turns, logs, workItems, approvals, reviews, continuation, new ObjectMapper(), notices, setup,
                lanes, textOnly, publications, clock, writes, executor, facts, cards, toldTasks, BUILD);
    }

    private AssistantRead.Input given()
    {
        return given(1);
    }

    /** What the one read so far was given, as the follower keeps it: hashes of the prompt and of its evidence, here an empty log's. */
    private AssistantRead.Input given(int tries)
    {
        ArgumentCaptor<String> prompt = ArgumentCaptor.forClass(String.class);
        verify(textOnly, times(tries)).answer(any(), any(), any(), prompt.capture(), any(), any(), eq(BACKGROUND_RUNTIME));
        assertThat(prompt.getAllValues()).containsOnly(prompt.getValue());
        return new AssistantRead.Input(sha256(prompt.getValue()), sha256(prompt.getValue().substring(prompt.getValue().indexOf(EVIDENCE) + EVIDENCE.length())),
                OptionalLong.empty());
    }

    private static String sha256(String text)
    {
        return Hashing.sha256().hashString(text, UTF_8).toString();
    }

    @Test
    void keepsEveryConversationFollowingAcrossRestartAndMoreThanFiftyChats()
    {
        when(notices.current(anyCollection())).thenReturn(ImmutableList.of(notice(AppNotice.Kind.APPROVAL, "Allow command")));
        for (int index = 0; index < 60; index++) {
            String id = UUID.randomUUID().toString();
            conversations.save(AssistantConversation.start(id, "Another conversation", NOW));
            follows.save(new AssistantFollow(id, TASK.toString(), NOW.minus(Duration.ofDays(2)), 0, "Watch this task"));
        }
        following.poll(conversations::add);
        assertThat(follows.jobs).hasSize(61);
        assertThat(conversations.items(CONVERSATION)).hasSize(1);
        assertThat(conversations.items(CONVERSATION).getFirst().report().orElseThrow().state()).isEqualTo(AssistantReport.State.APPROVAL_REQUIRED);

        create().poll(conversations::add);
        assertThat(conversations.items(CONVERSATION)).hasSize(1);
        assertThat(follows.jobs.values()).allMatch(job -> job.state() == AssistantAssessment.State.PUBLISHED);
        assertThat(queued).isEmpty();
    }

    @Test
    void replayAfterPublicationFailureDoesNotDuplicateTheCard()
    {
        when(notices.current(anyCollection())).thenReturn(ImmutableList.of(notice(AppNotice.Kind.APPROVAL, "Allow command")));
        assertThatThrownBy(() -> following.poll(item -> {
            conversations.add(item);
            throw new IllegalStateException("Stopped after publication");
        })).isInstanceOf(IllegalStateException.class);
        assertThat(follows.jobs.values()).singleElement().extracting(AssistantAssessment::state).isEqualTo(AssistantAssessment.State.QUEUED);

        create().poll(conversations::add);
        assertThat(conversations.items(CONVERSATION)).hasSize(1);
        assertThat(follows.jobs.values()).singleElement().extracting(AssistantAssessment::state).isEqualTo(AssistantAssessment.State.PUBLISHED);
    }

    @Test
    void boundsBackgroundConcurrencyAndLeavesTheRemainingJobsDurable()
    {
        for (int index = 0; index < 2; index++) {
            TaskId id = TaskId.random();
            AgentTask another = mock(AgentTask.class, withSettings().mockMaker(INLINE));
            when(another.id()).thenReturn(id);
            when(another.workspaceId()).thenReturn(Optional.of("workspace"));
            when(another.title()).thenReturn("Another result");
            when(another.state()).thenReturn(TaskState.COMPLETED);
            when(tasks.find(id)).thenReturn(Optional.of(another));
            follows.save(new AssistantFollow(CONVERSATION, id.toString(), NOW, 0, "Explain the result"));
        }
        following.poll(conversations::add);
        assertThat(queued).hasSize(2);
        assertThat(follows.queued()).hasSize(3);
        queued.removeFirst().run();
        following.poll(conversations::add);
        assertThat(queued).hasSize(2);
    }

    @Test
    void readsTheTasksPullRequestAsLastSyncedRatherThanOfferingToCheckIt()
    {
        when(ownership.linkedPullRequest(task)).thenReturn(Optional.of(pullRequest(true, PullRequestDetail.CiStatus.PASSING, null, ImmutableList.of("riley", "sam"))));
        following.poll(conversations::add);
        queued.removeFirst().run();

        ArgumentCaptor<String> prompt = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> instructions = ArgumentCaptor.forClass(String.class);
        verify(textOnly).answer(any(), any(), any(), prompt.capture(), instructions.capture(), any(), any());
        assertThat(prompt.getValue()).contains("Pull request facts (as last synced): owner/repo#4021: open, merges cleanly, checks pass, waiting on 2 requested reviewers");
        assertThat(instructions.getValue()).contains("Never offer a step that only checks or compares", "did not publish leaves nothing to the user");
    }

    @Test
    void saysThePullRequestsStateInPlainWords()
    {
        assertThat(AssistantFollowing.pullRequestFacts(pullRequest(false, PullRequestDetail.CiStatus.FAILING, "CHANGES_REQUESTED", ImmutableList.of())))
                .isEqualTo("owner/repo#4021: open, conflicts with its base, checks fail, changes requested");
        assertThat(AssistantFollowing.pullRequestFacts(pullRequest(null, null, "APPROVED", ImmutableList.of("riley"))))
                .isEqualTo("owner/repo#4021: open, mergeability unknown, checks unknown, approved");
        assertThat(AssistantFollowing.pullRequestFacts(pullRequest(true, PullRequestDetail.CiStatus.PENDING, null, ImmutableList.of("riley"))))
                .isEqualTo("owner/repo#4021: open, merges cleanly, checks running, waiting on 1 requested reviewer: riley");
    }

    @Test
    void interpretsInAnIndependentToolFreeSessionWithoutClaimingCompletion()
    {
        following.poll(conversations::add);
        assertThat(conversations.items(CONVERSATION)).isEmpty();
        assertThat(following.assessing(CONVERSATION)).isEqualTo(1);
        verify(textOnly, never()).answer(any(), any(), any(), any(), any(), any(), any());

        // A tool-free text answer, with no earlier conversation to resume.
        queued.removeFirst().run();
        verify(textOnly).answer(any(), any(), any(), any(), any(), any(), any());
        AssistantReport report = conversations.items(CONVERSATION).getFirst().report().orElseThrow();
        assertThat(report.state()).isEqualTo(AssistantReport.State.RESULT_READY);
        assertThat(report.assessment()).contains("The observed checks passed.");
        assertThat(following.assessing(CONVERSATION)).isZero();
        assertThat(follows.follows()).hasSize(1);
    }

    @Test
    void readsARecentFinishNoChatFollowsAndSuggestsWhatToSendNext()
    {
        follows.remove(CONVERSATION, TASK.toString());
        when(task.interactive()).thenReturn(true);
        when(task.archivedAt()).thenReturn(Optional.empty());
        when(tasks.listRecent(20)).thenReturn(ImmutableList.of(task));
        answering("```json\n{\"summary\":\"The description still shows the first numbers.\",\"options\":[\"Add the AI Disclosure block the repository asks for\","
                + "\"Update the description\",\" \",\"Update the description\",\"Leave it\",\"Open the pull request\",\"Close it\"],\"attention\":\"DECISION\","
                + "\"reason\":\"It stopped for the user's choice.\",\"nextStep\":\"NONE\"}\n```");
        following.poll(conversations::add);
        queued.removeFirst().run();
        // The inbox's own read: no chat item, and the stop asks the user with at most three distinct suggestions, the recommendation first,
        // never one asking for an AI disclosure.
        assertThat(conversations.items(CONVERSATION)).isEmpty();
        assertThat(follows.jobs.values()).singleElement().satisfies(job -> {
            assertThat(job.conversationId()).isEmpty();
            assertThat(job.state()).isEqualTo(AssistantAssessment.State.PUBLISHED);
            assertThat(job.report().delivery()).isEqualTo(AssistantReport.Delivery.INTERRUPT);
            assertThat(job.report().options()).containsExactly("Update the description", "Leave it", "Open the pull request");
            // The read is kept as the model gave it, with what ran it and what it was given, apart from the delivery the app made of it.
            assertThat(job.read()).contains(AssistantRead.answered(NOW, Optional.of("sonnet"), AssistantFollowing.READ_INSTRUCTIONS, AssistantRead.Attention.DECISION,
                    AssistantRead.HandBack.NONE, Optional.of("claude"), Optional.empty(), Optional.of(BUILD), given()));
        });

        // Nothing is read again until a turn, a task or a pull request changes.
        following.poll(conversations::add);
        verify(tasks, times(1)).listRecent(20);
    }

    @Test
    void leavesAFinishOutsideTheRecentWindowAndAnyFollowedTaskToItsOwnRead()
    {
        when(task.interactive()).thenReturn(true);
        when(task.archivedAt()).thenReturn(Optional.empty());
        when(tasks.listRecent(20)).thenReturn(ImmutableList.of(task));
        // The chat that follows the task reads it, not the inbox.
        following.poll(conversations::add);
        assertThat(follows.jobs.values()).allSatisfy(job -> assertThat(job.conversationId()).contains(CONVERSATION));

        follows.remove(CONVERSATION, TASK.toString());
        follows.jobs.clear();
        queued.clear();
        AppNotice old = notice(AppNotice.Kind.TURN_FINISHED, "Result ready");
        when(notices.current(anyCollection())).thenReturn(ImmutableList.of(new AppNotice(old.id(), old.kind(), old.taskId(), old.workspaceId(), old.turnId(),
                old.reviewId(), old.title(), old.pullRequest(), old.pullRequestTitle(), old.branch(), old.changes(), old.message(), old.repository(), old.laneId(),
                old.workItemId(), NOW.minus(Duration.ofHours(2)), old.expiresAt())));
        create().poll(conversations::add);
        assertThat(follows.jobs).isEmpty();
    }

    @Test
    void readsAFinishAgainOnceItsPullRequestsChecksFinishAfterTheFirstHour()
    {
        follows.remove(CONVERSATION, TASK.toString());
        when(task.interactive()).thenReturn(true);
        when(task.archivedAt()).thenReturn(Optional.empty());
        when(tasks.listRecent(20)).thenReturn(ImmutableList.of(task));
        when(notices.current(anyCollection())).thenReturn(ImmutableList.of(finished("PR #7 · checks running. The rebase is pushed.", NOW.minus(Duration.ofMinutes(5)))));
        following.poll(conversations::add);
        queued.removeFirst().run();
        assertThat(follows.queued()).isEmpty();

        // The checks pass after the first hour, and only the pull request changed: the card shows the read of the running checks until the
        // passing ones are read too.
        AppNotice passed = finished("PR #7 · checks passing. The rebase is pushed.", NOW.minus(Duration.ofMinutes(65)));
        when(notices.current(anyCollection())).thenReturn(ImmutableList.of(passed));
        writes.written("pull_requests");
        following.poll(conversations::add);
        assertThat(follows.queued()).singleElement().satisfies(job -> {
            assertThat(job.sourceLine()).isEqualTo(passed.summaryLine());
            assertThat(job.conversationId()).isEmpty();
        });
        queued.removeFirst().run();
        assertThat(follows.result(TASK.toString(), passed.id(), passed.summaryLine())).map(AssistantAssessment::sourceLine).contains(passed.summaryLine());

        // Read once, the line is not read again.
        writes.written("pull_requests");
        following.poll(conversations::add);
        assertThat(follows.queued()).isEmpty();
    }

    @Test
    void offersNothingToSendWhenTheReadLeavesNothingToTheUser()
    {
        follows.remove(CONVERSATION, TASK.toString());
        when(task.interactive()).thenReturn(true);
        when(task.archivedAt()).thenReturn(Optional.empty());
        when(tasks.listRecent(20)).thenReturn(ImmutableList.of(task));
        answering("{\"summary\":\"The pull request is ready and its checks pass.\",\"options\":[\"Mark the pull request ready for review\"],"
                + "\"attention\":\"NONE\",\"reason\":\"No user action is needed.\",\"nextStep\":\"NONE\"}");
        following.poll(conversations::add);
        queued.removeFirst().run();
        assertThat(follows.jobs.values()).singleElement().satisfies(job -> {
            assertThat(job.state()).isEqualTo(AssistantAssessment.State.QUIET);
            assertThat(job.report().options()).isEmpty();
        });

        // Asked what to send next, the Assistant's suggestions stand.
        following.request(CONVERSATION, "task:" + TASK, "What could I send it next?", conversations::add);
        queued.removeFirst().run();
        assertThat(conversations.items(CONVERSATION).getLast().report().orElseThrow().options()).containsExactly("Mark the pull request ready for review");
    }

    @Test
    void tellsTheUserOfAFinishLikeOneTheyAskedToHearAbout()
    {
        follows.remove(CONVERSATION, TASK.toString());
        when(task.interactive()).thenReturn(true);
        when(task.archivedAt()).thenReturn(Optional.empty());
        when(task.repository()).thenReturn(new RepositoryIdentity("owner", "repo"));
        when(tasks.listRecent(20)).thenReturn(ImmutableList.of(task));
        when(notices.current(anyCollection())).thenReturn(ImmutableList.of(finished("The weekly tests passed.", NOW)));
        answering("{\"summary\":\"Every weekly test passed.\",\"options\":[\"Run them again\"],\"attention\":\"TELL\",\"reason\":\"Nothing is left for you.\","
                + "\"nextStep\":\"NONE\"}");
        following.poll(conversations::add);
        queued.removeFirst().run();
        // They asked to hear about nothing, so the answer only means nothing is left.
        assertThat(follows.jobs.values()).singleElement().satisfies(job -> {
            assertThat(job.state()).isEqualTo(AssistantAssessment.State.QUIET);
            assertThat(job.report().deliveryReason()).isEqualTo("Nothing is left for you.");
        });

        // They asked for the next finish of another task of the repository, on a finish that had stayed quiet.
        AgentTask nightly = created(TaskId.random(), Optional.of("workspace"), true, "Run the nightly tests", new AgentLaneId("claude"),
                new RepositoryIdentity("owner", "repo"), directory, AgentTaskDefaults.forPermission(AgentPermissionPolicy.AUTO), NOW);
        when(tasks.find(nightly.id())).thenReturn(Optional.of(nightly));
        AssistantReport passed = new AssistantReport(AssistantReport.State.RESULT_READY, "finished:nightly", AgendaTarget.of(AgendaTarget.Kind.TASK, "workspace", "nightly"),
                Optional.of("nightly"), Optional.empty(), ImmutableList.of(), ImmutableList.of(), Optional.empty()).assessed("Every nightly test passed.")
                .delivered(AssistantReport.Delivery.PASSIVE, "Nothing is left for you.");
        follows.jobs.clear();
        follows.save(new AssistantAssessment("nightly", Optional.empty(), nightly.id().toString(), "fingerprint", NOW, "Tests passed", passed, "", true, false,
                AssistantAssessment.State.QUIET));
        toldTasks.change(nightly.id(), true);
        create().poll(conversations::add);
        queued.removeFirst().run();

        ArgumentCaptor<String> prompt = ArgumentCaptor.forClass(String.class);
        verify(textOnly, times(2)).answer(any(), any(), any(), prompt.capture(), any(), any(), any());
        String asked = "Finishes in this repository that stayed quiet until the user asked to be told, newest first:\n"
                + "- “Run the nightly tests”: Every nightly test passed. It stayed quiet because: Nothing is left for you.\n";
        assertThat(prompt.getAllValues().getFirst()).doesNotContain("until the user asked to be told");
        assertThat(prompt.getAllValues().getLast()).contains(asked);
        assertThat(follows.assessments(TASK.toString())).singleElement().satisfies(job -> {
            assertThat(job.state()).isEqualTo(AssistantAssessment.State.PUBLISHED);
            assertThat(job.report().delivery()).isEqualTo(AssistantReport.Delivery.ANNOUNCE);
            assertThat(job.report().deliveryReason()).isEqualTo("You asked to be told about work like this.");
            assertThat(job.report().assessment()).contains("Every weekly test passed.");
            assertThat(job.report().options()).isEmpty();
        });
    }

    @Test
    void readsAnAssessmentInACodeFence()
    {
        answering("```json\n" + answer("The observed checks passed.", false) + "\n```");
        following.poll(conversations::add);
        queued.removeFirst().run();
        assertThat(conversations.items(CONVERSATION).getFirst().report().orElseThrow().assessment()).contains("The observed checks passed.");
    }

    @Test
    void keepsWhatTheResultCheckedAndLeftUncheckedAsWritten()
    {
        String tooLong = "x".repeat(121);
        answering("{\"summary\":\"Done.\",\"attention\":\"NONE\",\"reason\":\"Nothing waits.\",\"nextStep\":\"NONE\","
                + "\"checked\":[\" Parser tests pass \",\"Parser tests pass\",\"\",\"" + tooLong + "\"],\"notChecked\":[\"Not run on Windows\"]}");
        following.poll(conversations::add);
        queued.removeFirst().run();
        AssistantReport report = conversations.items(CONVERSATION).getFirst().report().orElseThrow();
        // A repeated, blank or too long line is left out rather than cut.
        assertThat(report.checked()).containsExactly("Parser tests pass");
        assertThat(report.notChecked()).containsExactly("Not run on Windows");
    }

    @Test
    void leavesOutAnAssessmentWithoutItsAttention()
    {
        answering("{\"summary\":\"The observed checks passed.\",\"reason\":\"Delivery reflects the observed outcome.\",\"nextStep\":\"NONE\"}");
        following.poll(conversations::add);
        queued.removeFirst().run();
        assertThat(conversations.items(CONVERSATION).getFirst().report().orElseThrow().assessment()).isEmpty();
        assertThat(follows.jobs.values()).singleElement().satisfies(job -> assertThat(job.read()).contains(AssistantRead.unanswered(NOW, Optional.of("sonnet"),
                AssistantFollowing.READ_INSTRUCTIONS, AssistantRead.Outcome.UNREADABLE, Optional.of("claude"), Optional.empty(), Optional.of(BUILD), Optional.of(given(2)))));
    }

    @Test
    void tellsTheUserOnceOfAFinishTwoTriesCouldNotRead()
    {
        following.poll(conversations::add);
        failing();
        queued.removeFirst().run();
        assertThat(follows.jobs.values()).singleElement().satisfies(job -> {
            assertThat(job.state()).isEqualTo(AssistantAssessment.State.PUBLISHED);
            assertThat(job.report().delivery()).isEqualTo(AssistantReport.Delivery.ANNOUNCE);
            assertThat(job.read()).contains(AssistantRead.unanswered(NOW, Optional.of("sonnet"), AssistantFollowing.READ_INSTRUCTIONS, AssistantRead.Outcome.FAILED,
                    Optional.of("claude"), Optional.empty(), Optional.of(BUILD), Optional.of(given(2))));
        });

        // A question asked in chat is answered there, so its failure raises no alert.
        following.request(CONVERSATION, "task:" + TASK, "Explain the result", conversations::add);
        queued.removeFirst().run();
        assertThat(follows.jobs.values()).filteredOn(AssistantAssessment::requested).singleElement()
                .satisfies(job -> assertThat(job.report().delivery()).isEqualTo(AssistantReport.Delivery.PASSIVE));
    }

    @Test
    void aSecondTrysAnswerStands()
    {
        following.poll(conversations::add);
        when(textOnly.answer(any(), any(), any(), any(), any(), any(), any())).thenThrow(new IllegalStateException("The model did not answer in time"))
                .thenReturn(answer("No useful change", false));
        queued.removeFirst().run();
        assertThat(follows.jobs.values()).singleElement().satisfies(job -> {
            assertThat(job.state()).isEqualTo(AssistantAssessment.State.QUIET);
            assertThat(job.report().assessment()).contains("No useful change");
            assertThat(job.read()).map(AssistantRead::outcome).contains(AssistantRead.Outcome.ANSWERED);
        });
    }

    @Test
    void failingToReadAFinishAgainTellsTheUserNothing()
    {
        unfollowed();
        answering(answer("The rebase is pushed.", false));
        following.poll(conversations::add);
        queued.removeFirst().run();

        AppNotice passed = finished("PR #4021 · checks passing", NOW);
        when(notices.current(anyCollection())).thenReturn(ImmutableList.of(passed));
        writes.written("pull_requests");
        failing();
        following.poll(conversations::add);
        queued.removeFirst().run();
        assertThat(follows.result(TASK.toString(), passed.id(), passed.summaryLine()).orElseThrow()).satisfies(job -> {
            assertThat(job.sourceLine()).isEqualTo(passed.summaryLine());
            assertThat(job.state()).isEqualTo(AssistantAssessment.State.QUIET);
            assertThat(job.report().delivery()).isEqualTo(AssistantReport.Delivery.PASSIVE);
        });
    }

    @Test
    void readsATaskThatRunsAtMaxAtExtra()
    {
        when(task.defaults()).thenReturn(new AgentTaskDefaults(Optional.of("opus"), Optional.of("Max"), AgentPermissionPolicy.AUTO));
        following.poll(conversations::add);
        queued.removeFirst().run();
        verify(textOnly).answer(any(), eq(Optional.of("opus")), eq(Optional.of("Extra")), any(), any(), any(), any());
        assertThat(follows.jobs.values()).singleElement().satisfies(job -> assertThat(job.read()).flatMap(AssistantRead::effort).contains("Extra"));
    }

    @Test
    void discardsAnInterpretationWhenTheSourceChangesDuringInference()
    {
        following.poll(conversations::add);
        when(textOnly.answer(any(), any(), any(), any(), any(), any(), any())).thenAnswer(call -> {
            when(turn.version()).thenReturn(2L);
            return answer("Old result", true);
        });
        queued.removeFirst().run();
        assertThat(conversations.items(CONVERSATION)).isEmpty();
        // The stale answer is not shown, but what the read found about the finish is kept.
        assertThat(follows.jobs.values()).singleElement().satisfies(job -> {
            assertThat(job.state()).isEqualTo(AssistantAssessment.State.SUPERSEDED);
            assertThat(job.read()).contains(AssistantRead.answered(NOW, Optional.of("sonnet"), AssistantFollowing.READ_INSTRUCTIONS, AssistantRead.Attention.REQUESTED_NOTIFICATION,
                    AssistantRead.HandBack.NONE, Optional.of("claude"), Optional.empty(), Optional.of(BUILD), given()));
        });
        following.poll(conversations::add);
        assertThat(queued).hasSize(1);
    }

    @Test
    void directCompletionIsVisibleWithoutAnInterruptionAndExplicitQuestionsAreAnswered()
    {
        answering(answer("No useful change", false));
        following.poll(conversations::add);
        queued.removeFirst().run();
        assertThat(conversations.items(CONVERSATION)).singleElement().satisfies(item ->
                assertThat(item.report().orElseThrow().delivery()).isEqualTo(AssistantReport.Delivery.PASSIVE));
        assertThat(follows.jobs.values()).singleElement().extracting(AssistantAssessment::state).isEqualTo(AssistantAssessment.State.QUIET);

        following.request(CONVERSATION, "task:" + TASK, "Explain the result", conversations::add);
        queued.removeFirst().run();
        assertThat(conversations.items(CONVERSATION)).hasSize(2);
        assertThat(conversations.items(CONVERSATION).getFirst().report().orElseThrow().assessment()).contains("No useful change");
    }

    @Test
    void distinctQuestionsAboutTheSameResultHaveDistinctReadOnlyJobs()
    {
        following.request(CONVERSATION, "task:" + TASK, "Explain the tests", conversations::add);
        queued.removeFirst().run();
        following.request(CONVERSATION, "task:" + TASK, "Explain the tests", conversations::add);
        assertThat(queued).isEmpty();
        following.request(CONVERSATION, "task:" + TASK, "Explain the remaining limitations", conversations::add);
        assertThat(queued).hasSize(1);
        assertThat(follows.jobs).hasSize(2);
    }

    @Test
    void unresolvedRecoveryTakesPrecedenceOverAnOldTerminalTaskResult()
    {
        when(task.state()).thenReturn(TaskState.COMPLETED);
        when(notices.current(anyCollection())).thenReturn(ImmutableList.of(notice(AppNotice.Kind.RECOVERY, "Automatic action outcome is unknown")));
        following.poll(conversations::add);
        assertThat(queued).isEmpty();
        assertThat(conversations.items(CONVERSATION)).singleElement()
                .satisfies(item -> assertThat(item.report().orElseThrow().state()).isEqualTo(AssistantReport.State.ATTENTION));
    }

    @Test
    void aTaskEndingDoesNotClaimTheWorkIsComplete()
    {
        when(task.state()).thenReturn(TaskState.COMPLETED);
        WorkItem work = mock(WorkItem.class, withSettings().mockMaker(INLINE));
        when(work.id()).thenReturn("work-1");
        when(work.title()).thenReturn("Accepted outcome");
        when(work.state()).thenReturn(WorkItem.State.WORKING);
        when(workItems.findByIdentity(any())).thenReturn(Optional.of(work));
        following.poll(conversations::add);
        queued.removeFirst().run();
        assertThat(conversations.items(CONVERSATION).getFirst().report().orElseThrow().state()).isEqualTo(AssistantReport.State.RESULT_READY);
        assertThat(follows.follows()).hasSize(1);

        when(work.state()).thenReturn(WorkItem.State.DONE);
        when(work.revision()).thenReturn(1L);
        when(work.completionRule()).thenReturn(WorkItem.CompletionRule.ACCEPTED_RESULT);
        following.poll(conversations::add);
        assertThat(conversations.items(CONVERSATION).getLast().report().orElseThrow().state()).isEqualTo(AssistantReport.State.COMPLETED);
        assertThat(follows.follows()).isEmpty();
    }

    @Test
    void automaticApprovalsStayQuietAndTheirThreeReceiptsReachTheFinalResultAfterRestart()
    {
        RuleAuthorization authorization = new RuleAuthorization("rule-1", "Task documentation reads", 3);
        ImmutableList.Builder<AgentEventEnvelope> events = ImmutableList.builder();
        for (int index = 1; index <= 3; index++) {
            AgentEventPayload.ApprovalResolved resolved = new AgentEventPayload.ApprovalResolved(UUID.randomUUID().toString(), AgentEventPayload.ApprovalOutcome.ALLOWED,
                    false, Optional.of(authorization));
            events.add(new AgentEventEnvelope(AgentEventEnvelope.CURRENT_SCHEMA_VERSION, EventId.random(), index, TASK, Optional.of(TURN), AgentEventSource.root(), NOW, resolved));
        }
        when(logs.readAfter(TASK, 0, 200)).thenReturn(events.build());
        following.poll(conversations::add);
        assertThat(conversations.items(CONVERSATION)).isEmpty();
        assertThat(follows.ruleReceipts(Optional.of(CONVERSATION), TASK.toString())).hasSize(3)
                .allMatch(receipt -> receipt.state() == AssistantAssessment.State.QUIET);
        assertThat(follows.follows().getFirst().afterSequence()).isEqualTo(3);
        queued.clear();
        create().poll(conversations::add);
        assertThat(conversations.items(CONVERSATION)).isEmpty();
        queued.removeFirst().run();
        assertThat(conversations.items(CONVERSATION)).singleElement().satisfies(item -> {
            AssistantReport report = item.report().orElseThrow();
            assertThat(report.state()).isEqualTo(AssistantReport.State.RESULT_READY);
            assertThat(report.ruleActions()).hasSize(3).allSatisfy(action -> {
                assertThat(action.ruleName()).isEqualTo("Task documentation reads");
                assertThat(action.ruleVersion()).isEqualTo(3);
                assertThat(action.outcome()).isEqualTo("ALLOWED");
            });
            assertThat(report.ruleActions().stream().map(action -> action.detail()).distinct()).hasSize(3);
        });
        create().poll(conversations::add);
        assertThat(conversations.items(CONVERSATION)).hasSize(1);
    }

    @Test
    void aTerminalResultWaitsForBoundedReplayToReachItsLastApproval()
    {
        when(task.state()).thenReturn(TaskState.COMPLETED);
        ImmutableList.Builder<AgentEventEnvelope> firstPage = ImmutableList.builder();
        for (int index = 1; index <= 200; index++) {
            firstPage.add(new AgentEventEnvelope(AgentEventEnvelope.CURRENT_SCHEMA_VERSION, EventId.random(), index, TASK, Optional.of(TURN), AgentEventSource.root(), NOW,
                    new AgentEventPayload.Lifecycle(AgentEventPayload.LifecyclePhase.TURN_STARTED, "Working")));
        }
        AgentEventPayload.ApprovalResolved resolved = new AgentEventPayload.ApprovalResolved(UUID.randomUUID().toString(), AgentEventPayload.ApprovalOutcome.ALLOWED, false,
                Optional.of(new RuleAuthorization("rule-1", "Task documentation reads", 3)));
        AgentEventEnvelope last = new AgentEventEnvelope(AgentEventEnvelope.CURRENT_SCHEMA_VERSION, EventId.random(), 201, TASK, Optional.of(TURN),
                AgentEventSource.root(), NOW, resolved);
        when(logs.readAfter(TASK, 0, 200)).thenReturn(firstPage.build());
        when(logs.readAfter(TASK, 200, 200)).thenReturn(ImmutableList.of(last));
        following.poll(conversations::add);
        assertThat(conversations.items(CONVERSATION)).isEmpty();
        assertThat(queued).isEmpty();
        assertThat(follows.follows()).singleElement().extracting(AssistantFollow::afterSequence).isEqualTo(200L);
        following.poll(conversations::add);
        assertThat(queued).hasSize(1);
        queued.removeFirst().run();
        assertThat(conversations.items(CONVERSATION)).singleElement().satisfies(item -> {
            assertThat(item.report().orElseThrow().state()).isEqualTo(AssistantReport.State.RESULT_READY);
            assertThat(item.report().orElseThrow().ruleActions()).hasSize(1);
        });
        assertThat(follows.follows()).isEmpty();
    }

    @Test
    void disablingTheAssistantKeepsItsAppOwnedResultAndNeverStrandsAlerts()
    {
        when(setup.preferences().assistantEnabled()).thenReturn(false);
        following.poll(conversations::add);
        assertThat(queued).isEmpty();
        assertThat(conversations.items(CONVERSATION)).singleElement().satisfies(item -> {
            assertThat(item.report().orElseThrow().state()).isEqualTo(AssistantReport.State.RESULT_READY);
            assertThat(item.report().orElseThrow().assessment()).isEmpty();
        });
    }

    @Test
    void readsDurableRuleReviewEvidenceWithoutCreatingAChatAndKeepsTheReviewAccount()
    {
        ruleReview();
        following.poll(conversations::add);
        assertThat(follows.queued()).singleElement().satisfies(job -> assertThat(job.conversationId()).isEmpty());
        assertThat(conversations.items(CONVERSATION)).isEmpty();
        queued.removeFirst().run();

        ArgumentCaptor<String> prompt = ArgumentCaptor.forClass(String.class);
        verify(textOnly).answer(any(), any(), any(), prompt.capture(), any(), any(), any());
        assertThat(prompt.getValue()).contains("Accepted private review at head-a", "F-1 [OPEN; P1]", "Rows can be lost", "RESOLVED")
                .doesNotContain("Outdated finding");
        verify(logs, never()).readHistory(any(), any(), any());
        verify(setup, never()).requireUsableDevelopmentAgent();
        verify(lanes).checkWorkspaceAccess(new AgentLaneId("codex-account-review"), Optional.of("workspace"));
        verify(textOnly).answer(eq(new AgentLaneId("codex-account-review")), eq(Optional.of("review-model")), any(), any(), any(), any(), any());
        assertThat(follows.jobs.values()).singleElement().satisfies(job -> {
            assertThat(job.state()).isEqualTo(AssistantAssessment.State.PUBLISHED);
            assertThat(job.report().assessment()).contains("The observed checks passed.");
            assertThat(job.report().ruleActions()).singleElement().satisfies(action -> assertThat(action.ruleVersion()).isEqualTo(3));
        });
        assertThat(conversations.items(CONVERSATION)).isEmpty();
        create().poll(conversations::add);
        assertThat(queued).isEmpty();
        assertThat(follows.follows()).hasSize(1);
    }

    @Test
    void ordinaryDirectResultsStayPassiveEvenWhenAReaderRequestsARuleNotification()
    {
        following.poll(conversations::add);
        queued.removeFirst().run();
        assertThat(conversations.items(CONVERSATION)).singleElement().satisfies(item -> {
            assertThat(item.report().orElseThrow().delivery()).isEqualTo(AssistantReport.Delivery.PASSIVE);
            assertThat(item.report().orElseThrow().assessment()).contains("The observed checks passed.");
        });
        verify(continuation, never()).continueWork(any());
    }

    @Test
    void seriousResultsInterruptAndNeverAutomaticallyContinue()
    {
        answering(interpretation("Publication outcome is uncertain", "RISK", "SAFE_CONTINUE"));
        following.poll(conversations::add);
        queued.removeFirst().run();
        assertThat(conversations.items(CONVERSATION)).singleElement().satisfies(item ->
                assertThat(item.report().orElseThrow().delivery()).isEqualTo(AssistantReport.Delivery.INTERRUPT));
        verify(continuation, never()).continueWork(any());
    }

    @Test
    void aStepLeftToTheUserByHandIsABlockerThatShiftingOffersToDo()
    {
        answering(handedBack("Run git push to publish the branch", "PUSH"));
        when(publication.offered(TASK)).thenReturn(Optional.of(task));
        following.poll(conversations::add);
        queued.removeFirst().run();
        assertThat(conversations.items(CONVERSATION)).singleElement().satisfies(item -> {
            assertThat(item.report().orElseThrow().delivery()).isEqualTo(AssistantReport.Delivery.INTERRUPT);
            assertThat(item.report().orElseThrow().offer()).contains(AssistantReport.Offer.PUSH);
        });
        verify(continuation, never()).continueWork(any());
    }

    @Test
    void aHandedBackStepShiftingCannotDoStillInterruptsWithoutAnOffer()
    {
        answering(handedBack("Close the pull request with gh", "CLOSE"));
        when(publication.offered(TASK)).thenReturn(Optional.empty());
        following.poll(conversations::add);
        queued.removeFirst().run();
        AssistantReport report = conversations.items(CONVERSATION).getLast().report().orElseThrow();
        assertThat(report.delivery()).isEqualTo(AssistantReport.Delivery.INTERRUPT);
        assertThat(report.offer()).isEmpty();

        when(turn.version()).thenReturn(2L);
        answering(handedBack("Install the CLI and log in", "OTHER"));
        when(publication.offered(TASK)).thenReturn(Optional.of(task));
        following.poll(conversations::add);
        queued.removeFirst().run();
        report = conversations.items(CONVERSATION).getLast().report().orElseThrow();
        assertThat(report.delivery()).isEqualTo(AssistantReport.Delivery.INTERRUPT);
        assertThat(report.offer()).isEmpty();
        verify(continuation, never()).continueWork(any());
    }

    @Test
    void aQuestionThatNamesOneTaskToolOffersItsOneClickAnswer()
    {
        when(turns.find(TURN)).thenReturn(Optional.of(turn));
        when(publication.offered(TASK)).thenReturn(Optional.of(task));
        assertThat(askedOffer("Nothing changed. Should I push it with push_task_branch?")).contains(AssistantReport.Offer.PUSH);
        assertThat(askedOffer("Should I close it with close_task_pull_request?")).contains(AssistantReport.Offer.CLOSE);
        assertThat(askedOffer("Should I keep going?")).isEmpty();
        assertThat(askedOffer("Don't use push_task_branch yet; should I wait?")).isEmpty();
        assertThat(askedOffer("Should I use push_task_branch or close_task_pull_request?")).isEmpty();
        when(publication.offered(TASK)).thenReturn(Optional.empty());
        assertThat(askedOffer("Should I push it with push_task_branch?")).isEmpty();
        assertThat(queued).isEmpty();
    }

    @Test
    void routineUnfinishedWorkContinuesQuietlyAndExhaustedRecoveryNeedsAttention()
    {
        answering(interpretation("The requested regression check is still missing", "NONE", "SAFE_CONTINUE"));
        when(continuation.continueWork(any())).thenAnswer(_ -> {
            assertThat(Thread.holdsLock(following)).isFalse();
            return AssistantContinuation.Outcome.STARTED;
        });
        following.poll(conversations::add);
        queued.removeFirst().run();
        assertThat(conversations.items(CONVERSATION)).singleElement().satisfies(item -> {
            assertThat(item.report().orElseThrow().state()).isEqualTo(AssistantReport.State.PROGRESS);
            assertThat(item.report().orElseThrow().delivery()).isEqualTo(AssistantReport.Delivery.PASSIVE);
            assertThat(item.report().orElseThrow().outcome()).contains("CONTINUED");
        });
        assertThat(follows.jobs.values()).singleElement().extracting(AssistantAssessment::state).isEqualTo(AssistantAssessment.State.SUPERSEDED);
        when(turn.version()).thenReturn(2L);
        when(continuation.continueWork(any())).thenReturn(AssistantContinuation.Outcome.LIMIT_REACHED);
        following.poll(conversations::add);
        queued.removeFirst().run();
        AssistantReport latest = conversations.items(CONVERSATION).getLast().report().orElseThrow();
        assertThat(latest.state()).isEqualTo(AssistantReport.State.ATTENTION);
        assertThat(latest.delivery()).isEqualTo(AssistantReport.Delivery.INTERRUPT);
        assertThat(latest.outcome()).contains("RECOVERY_LIMIT");
    }

    @Test
    void disablingAssistantDuringAssessmentPreventsContinuation()
    {
        when(textOnly.answer(any(), any(), any(), any(), any(), any(), any())).thenAnswer(_ -> {
            when(setup.preferences().assistantEnabled()).thenReturn(false);
            return interpretation("A regression check remains", "NONE", "SAFE_CONTINUE");
        });
        following.poll(conversations::add);
        queued.removeFirst().run();
        verify(continuation, never()).continueWork(any());
        assertThat(conversations.items(CONVERSATION)).singleElement().satisfies(item ->
                assertThat(item.report().orElseThrow().assessment()).contains("A regression check remains"));
    }

    @Test
    void aTerminalTaskKeepsTheInboxSourceIdentityWhileLinkedWorkRemainsOpen()
    {
        when(task.state()).thenReturn(TaskState.COMPLETED);
        WorkItem work = mock(WorkItem.class, withSettings().mockMaker(INLINE));
        when(work.state()).thenReturn(WorkItem.State.WORKING);
        when(workItems.findByIdentity(any())).thenReturn(Optional.of(work));
        AppNotice notice = notices.current(ImmutableList.of(TASK)).getFirst();
        following.poll(conversations::add);
        queued.removeFirst().run();
        assertThat(follows.jobs.values()).singleElement().satisfies(job -> {
            assertThat(job.report().noticeId()).isEqualTo(notice.id());
            assertThat(job.sourceLine()).isEqualTo(notice.summaryLine());
            assertThat(job.report().assessment()).contains("The observed checks passed.");
        });
        assertThat(follows.follows()).hasSize(1);
    }

    @Test
    void keepsUnhelpfulRuleReviewsQuietAcrossRestartAndReplaysPendingAssessment()
    {
        ruleReview();
        answering(answer("No useful change since the previous review", false));
        following.poll(conversations::add);
        queued.clear();
        AssistantFollowing restarted = create();
        restarted.poll(conversations::add);
        queued.removeFirst().run();
        assertThat(follows.jobs.values()).singleElement().satisfies(job -> {
            assertThat(job.state()).isEqualTo(AssistantAssessment.State.QUIET);
            assertThat(job.report().assessment()).contains("No useful change since the previous review");
        });
        restarted.poll(conversations::add);
        assertThat(queued).isEmpty();
        assertThat(conversations.items(CONVERSATION)).isEmpty();
    }

    @Test
    void discardsRuleReviewSummaryIfANewerHeadArrivesDuringAssessment()
    {
        ruleReview();
        when(textOnly.answer(any(), any(), any(), any(), any(), any(), any())).thenAnswer(call -> {
            when(notices.current(anyCollection())).thenReturn(ImmutableList.of());
            return answer("This result belongs to the previous head", true);
        });
        following.poll(conversations::add);
        queued.removeFirst().run();
        assertThat(follows.jobs.values()).singleElement().extracting(AssistantAssessment::state).isEqualTo(AssistantAssessment.State.SUPERSEDED);
        create().poll(conversations::add);
        assertThat(queued).isEmpty();
    }

    @Test
    void retriesTheSameReviewIfAConversationTemporarilyHidItDuringAssessment()
    {
        ruleReview();
        AppNotice original = notices.current(ImmutableList.of(TASK)).getFirst();
        when(textOnly.answer(any(), any(), any(), any(), any(), any(), any())).thenAnswer(call -> {
            when(notices.current(anyCollection())).thenReturn(ImmutableList.of());
            return answer("Conversation is active", true);
        });
        following.poll(conversations::add);
        queued.removeFirst().run();
        answering(answer("Review findings need inspection", true));
        when(notices.current(anyCollection())).thenReturn(ImmutableList.of(original));
        create().poll(conversations::add);
        queued.removeFirst().run();
        assertThat(follows.jobs.values()).singleElement().satisfies(job -> {
            assertThat(job.state()).isEqualTo(AssistantAssessment.State.PUBLISHED);
            assertThat(job.report().assessment()).contains("Review findings need inspection");
        });
    }

    @Test
    void rechecksFindingStateBeforePublishingAndEnrolsRetainedStartsWithoutAChat()
    {
        ruleReview();
        RuleRun origin = follows.follow(TASK.toString()).orElseThrow().ruleRun().orElseThrow();
        follows.watching.clear();
        when(notices.ruleReviews()).thenReturn(ImmutableMap.of(TASK.toString(), origin));
        AppNotice original = notices.current(ImmutableList.of(TASK)).getFirst();
        ReviewFinding finding = reviews.listFindings("review-1").getFirst();
        when(textOnly.answer(any(), any(), any(), any(), any(), any(), any())).thenAnswer(call -> {
            when(finding.state()).thenReturn(ReviewFinding.State.RESOLVED);
            when(finding.version()).thenReturn(1L);
            AppNotice changed = new AppNotice(original.id() + ":resolved", original.kind(), original.taskId(), original.workspaceId(), original.turnId(), original.reviewId(),
                    original.title(), original.pullRequest(), original.pullRequestTitle(), original.branch(), original.changes(), original.message(), original.repository(),
                    original.laneId(), original.workItemId(), original.occurredAt(), original.expiresAt(), original.ruleRun());
            when(notices.current(anyCollection())).thenReturn(ImmutableList.of(changed));
            return answer("Inspect the open finding", true);
        });
        following.poll(conversations::add);
        assertThat(follows.follows()).singleElement().satisfies(follow -> assertThat(follow.conversationId()).isEmpty());
        queued.removeFirst().run();
        assertThat(follows.jobs.values()).singleElement().extracting(AssistantAssessment::state).isEqualTo(AssistantAssessment.State.SUPERSEDED);
        answering(answer("The finding was already resolved", false));
        following.poll(conversations::add);
        queued.removeFirst().run();
        assertThat(follows.jobs.values()).filteredOn(job -> job.state() == AssistantAssessment.State.QUIET).hasSize(1);
        assertThat(conversations.items(CONVERSATION)).isEmpty();
    }

    @Test
    void unavailableReviewAccountPublishesSourceFactsWithoutSendingEvidenceElsewhere()
    {
        ruleReview();
        doThrow(new IllegalArgumentException("The review account no longer permits this repository")).when(lanes).checkWorkspaceAccess(any(), any());
        following.poll(conversations::add);
        queued.removeFirst().run();
        verify(textOnly, never()).answer(any(), any(), any(), any(), any(), any(), any());
        verify(setup, never()).requireUsableDevelopmentAgent();
        assertThat(follows.jobs.values()).singleElement().satisfies(job -> {
            assertThat(job.state()).isEqualTo(AssistantAssessment.State.PUBLISHED);
            assertThat(job.report().assessment()).isEmpty();
            assertThat(job.sourceLine()).contains("The private review is ready");
            // Failing before the model, the read is still kept as failed, apart from a finish the Assistant was off for.
            assertThat(job.read()).contains(AssistantRead.unanswered(NOW, Optional.empty(), AssistantFollowing.READ_INSTRUCTIONS, AssistantRead.Outcome.FAILED,
                    Optional.empty(), Optional.empty(), Optional.of(BUILD), Optional.empty()));
        });
    }

    @Test
    void invalidRuleReviewAssessmentFallsBackAndDisabledAssistantDoesNotRunAModel()
    {
        ruleReview();
        answering("Invalid JSON");
        following.poll(conversations::add);
        queued.removeFirst().run();
        assertThat(follows.jobs.values()).singleElement().satisfies(job -> {
            assertThat(job.state()).isEqualTo(AssistantAssessment.State.PUBLISHED);
            assertThat(job.report().assessment()).isEmpty();
        });
        follows.jobs.clear();
        when(setup.preferences().assistantEnabled()).thenReturn(false);
        create().poll(conversations::add);
        assertThat(queued).isEmpty();
        assertThat(follows.jobs.values()).singleElement().extracting(AssistantAssessment::state).isEqualTo(AssistantAssessment.State.PUBLISHED);
    }

    private void ruleReview()
    {
        follows.watching.clear();
        RuleRun rule = RuleRun.automatic(new RuleAuthorization("rule-1", "Review changes to my lines", 3), "pr:1:head:head-a", "owner/repository#1", "Review joins", NOW)
                .started("review:review-1").finished(RuleRun.Outcome.STARTED);
        follows.save(AssistantFollow.ruleReview(TASK.toString(), NOW, "Read changes to my lines and summarize useful findings", rule));
        AgentReview review = mock(AgentReview.class, withSettings().mockMaker(INLINE));
        when(review.state()).thenReturn(AgentReview.State.OPEN);
        when(reviews.findReviewByTask(TASK.toString())).thenReturn(Optional.of(review));
        ReviewRun run = mock(ReviewRun.class, withSettings().mockMaker(INLINE));
        when(run.id()).thenReturn("review-run-1");
        when(run.reviewId()).thenReturn("review-1");
        when(run.headSha()).thenReturn("head-a");
        when(run.sourceRevision()).thenReturn("head-a");
        when(run.scope()).thenReturn(ReviewRun.Scope.INCREMENTAL);
        when(run.state()).thenReturn(ReviewRun.State.ACCEPTED);
        when(run.turnIds()).thenReturn(ImmutableList.of(TURN.toString()));
        when(reviews.listRuns("review-1")).thenReturn(ImmutableList.of(run));
        when(reviews.findRun("review-run-1")).thenReturn(Optional.of(run));
        ReviewFinding finding = mock(ReviewFinding.class, withSettings().mockMaker(INLINE));
        when(finding.label()).thenReturn("F-1");
        when(finding.state()).thenReturn(ReviewFinding.State.OPEN);
        when(finding.severity()).thenReturn(Optional.of("P1"));
        when(finding.title()).thenReturn("Rows can be lost");
        when(finding.body()).thenReturn("Null keys need preserving");
        when(finding.validatedHeadSha()).thenReturn("head-a");
        when(finding.runId()).thenReturn("previous-run");
        ReviewFinding outdated = mock(ReviewFinding.class, withSettings().mockMaker(INLINE));
        when(outdated.outdated()).thenReturn(true);
        when(outdated.title()).thenReturn("Outdated finding");
        when(reviews.listFindings("review-1")).thenReturn(ImmutableList.of(finding, outdated));
        when(task.laneId()).thenReturn(new AgentLaneId("codex-account-next"));
        when(task.defaults()).thenReturn(new AgentTaskDefaults(Optional.of("next-model"), Optional.empty(), AgentPermissionPolicy.AUTO));
        when(turns.find(TURN)).thenReturn(Optional.of(turn));
        when(turn.settings()).thenReturn(Optional.of(new AgentTurnSettings(Optional.of("review-model"), Optional.of("high"), AgentPermissionPolicy.AUTO, Duration.ZERO,
                ImmutableList.of(), Optional.empty(), Optional.empty()).withLaneId(new AgentLaneId("codex-account-review"))));
        AppNotice notice = new AppNotice("review-result:review-run-1:0", AppNotice.Kind.TURN_FINISHED, TASK.toString(), "workspace", Optional.of(TURN.toString()),
                Optional.of("review-1"), "Review joins", Optional.of("owner/repository#1"), Optional.of("Review joins"), Optional.empty(), Optional.empty(),
                "The private review is ready. Read the full review for its findings and verification.", "owner/repository", "codex-account-review", Optional.empty(), NOW,
                Optional.empty(), Optional.of(rule.finished(RuleRun.Outcome.RESULT_READY)));
        when(notices.current(anyCollection())).thenReturn(ImmutableList.of(notice));
    }

    @Test
    void aReadGetsTheActualAnswerEvenAfterTheQuestionLeftTheLastPage()
    {
        var request = new ProviderApprovalRequest(ProviderApprovalRequest.Kind.TOOL, "Question", "", ImmutableList.of(ProviderApprovalRequest.QUESTION_TOOL),
                ImmutableList.of(ProviderApprovalRequest.Decision.ALLOW_ONCE, ProviderApprovalRequest.Decision.DENY), false, ProviderAgentEventSource.root(), NOW);
        var id = ApprovalId.random();
        var decision = new ApprovalDecision(id, ApprovalDecision.Decision.ALLOW, false, ImmutableMap.of("Keep the alias?", "Keep it through the next release"), NOW, false);
        var answered = AgentApproval.pending(new ApprovalRequest(id, TASK, TURN, request, NOW)).resolve(decision, AgentEventPayload.ApprovalOutcome.ALLOWED);
        when(approvals.listResolved(TASK)).thenReturn(ImmutableList.of(answered));
        following.poll(conversations::add);
        queued.removeFirst().run();

        ArgumentCaptor<String> prompt = ArgumentCaptor.forClass(String.class);
        verify(textOnly).answer(any(), any(), any(), prompt.capture(), any(), any(), any());
        assertThat(prompt.getValue()).contains("Already answered: Keep the alias? → Keep it through the next release");
    }

    @Test
    void keepsTheEvidenceAndNewestEventAReadWasGivenByHashAlone()
    {
        AgentEventPayload.ApprovalResolved resolved = new AgentEventPayload.ApprovalResolved(UUID.randomUUID().toString(), AgentEventPayload.ApprovalOutcome.DENIED, false);
        List<AgentEventEnvelope> page = ImmutableList.of(7L, 9L).stream().map(sequence -> new AgentEventEnvelope(AgentEventEnvelope.CURRENT_SCHEMA_VERSION, EventId.random(),
                sequence, TASK, Optional.of(TURN), AgentEventSource.root(), NOW, resolved)).collect(toImmutableList());
        when(logs.readHistory(any(), any(), any())).thenReturn(new AgentHistoryPage(page, OptionalLong.empty(), OptionalLong.empty(), 0));
        when(task.defaults()).thenReturn(new AgentTaskDefaults(Optional.of("opus"), Optional.of("high"), AgentPermissionPolicy.AUTO));
        following.poll(conversations::add);
        queued.removeFirst().run();

        ArgumentCaptor<String> prompt = ArgumentCaptor.forClass(String.class);
        verify(textOnly).answer(any(), any(), any(), prompt.capture(), any(), any(), any());
        String evidence = prompt.getValue().substring(prompt.getValue().indexOf(EVIDENCE) + EVIDENCE.length());
        assertThat(evidence).startsWith("[event 7] Approval: DENIED").contains("[event 9] ");
        // The read keeps the model and effort the task names and no word of the task: only hashes, and the page's newest event.
        assertThat(follows.jobs.values()).singleElement().satisfies(job -> assertThat(job.read()).contains(AssistantRead.answered(NOW, Optional.of("opus"),
                AssistantFollowing.READ_INSTRUCTIONS, AssistantRead.Attention.REQUESTED_NOTIFICATION, AssistantRead.HandBack.NONE, Optional.of("claude"), Optional.of("high"),
                Optional.of(BUILD), new AssistantRead.Input(sha256(prompt.getValue()), sha256(evidence), OptionalLong.of(9)))));
    }

    @Test
    void manualApprovalOutcomesRemainVisibleImmediately()
    {
        AgentEventPayload.ApprovalResolved resolved = new AgentEventPayload.ApprovalResolved(UUID.randomUUID().toString(), AgentEventPayload.ApprovalOutcome.DENIED, false);
        AgentEventEnvelope event = new AgentEventEnvelope(AgentEventEnvelope.CURRENT_SCHEMA_VERSION, EventId.random(), 1, TASK, Optional.of(TURN),
                AgentEventSource.root(), NOW, resolved);
        when(logs.readAfter(TASK, 0, 200)).thenReturn(ImmutableList.of(event));
        following.poll(conversations::add);
        assertThat(conversations.items(CONVERSATION)).singleElement().satisfies(item -> {
            assertThat(item.report().orElseThrow().state()).isEqualTo(AssistantReport.State.PROGRESS);
            assertThat(item.report().orElseThrow().outcome()).contains("DENIED");
        });
    }

    @Test
    void replaysAnUnpublishedReadOnlyJobAfterRestart()
    {
        following.poll(conversations::add);
        assertThat(queued).hasSize(1);
        queued.clear();
        create().poll(conversations::add);
        assertThat(queued).hasSize(1);
        queued.removeFirst().run();
        create().poll(conversations::add);
        assertThat(conversations.items(CONVERSATION)).hasSize(1);
    }

    @Test
    void aWaitingQuestionIsReadOnceMoreWhenItsPullRequestMovedAndLeavesWithTheReason()
    {
        asked(NOW);
        // Three requests in three seconds are one step of the user's, so they cause one read, and a label causes none.
        List<String> all = ImmutableList.of("alex", "sam", "riley");
        for (int count = 0; count <= all.size(); count++) {
            List<String> reviewers = all.subList(0, count);
            clock.now = clock.now.plusSeconds(1);
            pull(reviewers, reviewers.stream().map(reviewer -> requested(reviewer, clock.now)).collect(toImmutableList()));
            following.poll(conversations::add);
        }
        assertThat(queued).isEmpty();
        assertThat(follows.queued()).singleElement().satisfies(job -> assertThat(job.context()).isEqualTo(AssistantFollowing.RECHECK));

        clock.now = clock.now.plusSeconds(31);
        answering(interpretation("Nothing is left.", "NONE", "NONE").replace("Delivery reflects the observed outcome.", "you requested reviews from alex, sam and riley."));
        following.poll(conversations::add);
        queued.removeFirst().run();
        ArgumentCaptor<String> prompt = ArgumentCaptor.forClass(String.class);
        verify(textOnly, times(2)).answer(any(), any(), any(), prompt.capture(), any(), any(), any());
        assertThat(prompt.getValue()).contains("waiting on 3 requested reviewers: alex, sam, riley", "Since this turn ended:", "you requested a review from sam",
                "Already asked, and still waiting on the user: Who should review it?", "Options it offered: [Ask alex, Ask sam]");
        assertThat(home.listed()).isEmpty();
        assertThat(decided.saved.values()).singleElement().satisfies(left -> {
            assertThat(left.outcome()).isEqualTo("No longer needed: you requested reviews from alex, sam and riley");
            assertThat(left.verdict()).isEqualTo("Who should review it?");
            assertThat(left.source()).isEqualTo(HomeDecision.Source.APP);
        });

        // The user can have it back, and nothing takes it away again.
        assertThat(cards.askAnyway("question:" + TURN)).isTrue();
        assertThat(decided.saved).isEmpty();
        clock.now = clock.now.plusSeconds(60);
        pull(ImmutableList.of(), ImmutableList.of());
        following.poll(conversations::add);
        assertThat(follows.queued()).isEmpty();
        assertThat(home.listed()).hasSize(1);
    }

    @Test
    void aPullRequestThatMovesDuringTheReadIsReadAgain()
    {
        unfollowed();
        pull(ImmutableList.of(), ImmutableList.of());
        answering(interpretation("Who should review it?", "DECISION", "NONE"));
        following.poll(conversations::add);
        clock.now = clock.now.plusSeconds(20);
        when(textOnly.answer(any(), any(), any(), any(), any(), any(), any())).thenAnswer(_ -> {
            pull(ImmutableList.of("alex"), ImmutableList.of(requested("alex", clock.now)));
            return interpretation("Who should review it?", "DECISION", "NONE");
        });
        queued.removeFirst().run();
        assertThat(follows.queued()).hasSize(1);

        answering(interpretation("It waits on alex.", "NONE", "NONE"));
        following.poll(conversations::add);
        queued.removeFirst().run();
        assertThat(follows.jobs.values()).singleElement().satisfies(job -> {
            assertThat(job.state()).isEqualTo(AssistantAssessment.State.QUIET);
            assertThat(job.report().assessment()).contains("It waits on alex.");
        });
    }

    @Test
    void aCheckThatFailsKeepsTheQuestionAndIsNotTriedAgainUntilThePullRequestMovesAgain()
    {
        asked(NOW);
        String read = follows.jobs.keySet().iterator().next();
        clock.now = clock.now.plusSeconds(1);
        pull(ImmutableList.of("alex"), ImmutableList.of(requested("alex", clock.now)));
        following.poll(conversations::add);
        clock.now = clock.now.plusSeconds(31);
        answering("The model is busy");
        following.poll(conversations::add);
        queued.removeFirst().run();
        assertThat(home.listed()).hasSize(1);
        assertThat(decided.saved).isEmpty();
        assertThat(follows.result(TASK.toString(), "finished:" + TURN, finished("PR #4021", NOW).summaryLine()).orElseThrow().report().options())
                .containsExactly("Ask alex", "Ask sam");
        // Nothing checked the question, so an answer to it is still told what moved.
        assertThat(cards.moved(read)).contains("Since this was asked, you requested a review from alex");
        clock.now = clock.now.plusSeconds(31);
        writes.written("pull_requests");
        following.poll(conversations::add);
        assertThat(follows.queued()).isEmpty();

        pull(ImmutableList.of("alex", "sam"), ImmutableList.of(requested("alex", clock.now), requested("sam", clock.now)));
        following.poll(conversations::add);
        assertThat(follows.queued()).hasSize(1);
    }

    @Test
    void aMergeSettlesTheQuestionWithoutAModelEvenWhenTheAssistantIsOff()
    {
        asked(NOW);
        when(setup.preferences().assistantEnabled()).thenReturn(false);
        when(ownership.linkedPullRequest(task)).thenReturn(Optional.of(merged(NOW.plusSeconds(5))));
        writes.written("pull_requests");
        following.poll(conversations::add);
        assertThat(home.listed()).isEmpty();
        assertThat(decided.saved.values()).extracting(HomeDecision::outcome).containsExactly("No longer needed: the pull request was merged");
        verify(textOnly, times(1)).answer(any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void theAgentsOwnQuestionIsCheckedTooAndKeepsItsWordsWhileItStands()
    {
        AppNotice question = new AppNotice("question:" + TURN, AppNotice.Kind.QUESTION, TASK.toString(), "workspace", Optional.of(TURN.toString()), Optional.empty(),
                "Fix the test", Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), "Who should review it?", "owner/repository", "claude", Optional.empty(),
                NOW, Optional.empty());
        unfollowed();
        when(notices.current(anyCollection())).thenReturn(ImmutableList.of(question));
        when(notices.alerts()).thenReturn(ImmutableList.of(question));
        pull(ImmutableList.of(), ImmutableList.of());
        following.poll(conversations::add);
        assertThat(follows.queued()).isEmpty();

        clock.now = clock.now.plusSeconds(60);
        pull(ImmutableList.of("alex"), ImmutableList.of(requested("alex", clock.now)));
        answering(interpretation("It still asks who else to add.", "DECISION", "NONE"));
        following.poll(conversations::add);
        clock.now = clock.now.plusSeconds(31);
        following.poll(conversations::add);
        queued.removeFirst().run();
        assertThat(home.listed()).containsExactly(question);

        clock.now = clock.now.plusSeconds(60);
        pull(ImmutableList.of("alex", "sam"), ImmutableList.of(requested("alex", NOW), requested("sam", clock.now)));
        answering(interpretation("Nothing is left.", "NONE", "NONE"));
        following.poll(conversations::add);
        clock.now = clock.now.plusSeconds(31);
        following.poll(conversations::add);
        queued.removeFirst().run();
        assertThat(home.listed()).isEmpty();
        assertThat(decided.saved).hasSize(1);
    }

    @Test
    void anAnswerToAQuestionThatMovedIsHeldBackWithWhatMoved()
    {
        asked(NOW);
        String read = follows.jobs.keySet().iterator().next();
        assertThat(cards.moved(read)).isEmpty();
        clock.now = clock.now.plusSeconds(60);
        pull(ImmutableList.of("alex", "sam"), ImmutableList.of(requested("alex", clock.now), requested("sam", clock.now)));
        assertThat(cards.moved(read)).contains("Since this was asked, you requested reviews from alex and sam");
        // The words of a card the user asked for anyway go through.
        home.want("question:" + TURN);
        assertThat(cards.moved(read)).isEmpty();
    }

    /** A finish the inbox read as a question that offers two answers, on Home since {@code at}. */
    private void asked(Instant at)
    {
        unfollowed();
        AppNotice result = finished("PR #4021", at);
        when(notices.current(anyCollection())).thenReturn(ImmutableList.of(result));
        pull(ImmutableList.of(), ImmutableList.of());
        answering("{\"summary\":\"Who should review it?\",\"options\":[\"Ask alex\",\"Ask sam\"],\"attention\":\"DECISION\",\"reason\":\"It waits for a choice.\","
                + "\"nextStep\":\"NONE\"}");
        following.poll(conversations::add);
        queued.removeFirst().run();
        AssistantReport read = follows.jobs.values().iterator().next().report();
        when(notices.alerts()).thenReturn(ImmutableList.of(new AppNotice("question:" + TURN, AppNotice.Kind.QUESTION, TASK.toString(), "workspace", Optional.of(TURN.toString()),
                Optional.empty(), "Fix the test", Optional.of("owner/repo#4021"), Optional.empty(), Optional.empty(), Optional.empty(), "Who should review it?", "owner/repo",
                "claude", Optional.empty(), at, Optional.empty()).withReport(read)));
    }

    private void unfollowed()
    {
        follows.remove(CONVERSATION, TASK.toString());
        when(task.interactive()).thenReturn(true);
        when(task.archivedAt()).thenReturn(Optional.empty());
        when(tasks.listRecent(20)).thenReturn(ImmutableList.of(task));
        when(turn.taskId()).thenReturn(TASK);
        when(turn.endedAt()).thenReturn(Optional.of(NOW));
        when(turns.find(TURN)).thenReturn(Optional.of(turn));
        when(notices.current(anyCollection())).thenReturn(ImmutableList.of(finished("PR #4021", NOW)));
    }

    /** The synced pull request and its stored history. */
    private void pull(List<String> reviewers, List<PrTimelineEvent> timeline)
    {
        when(ownership.linkedPullRequest(task)).thenReturn(Optional.of(pullRequest(true, PullRequestDetail.CiStatus.PASSING, null, reviewers)));
        StoredPrDetail detail = mock(StoredPrDetail.class, withSettings().mockMaker(INLINE));
        when(detail.timeline()).thenReturn(timeline);
        when(details.find(4021)).thenReturn(Optional.of(detail));
        writes.written("pull_requests");
    }

    private static PullRequest merged(Instant at)
    {
        return new PullRequest(4021, "owner/repo", 4021, "Fix the test", "viewer", "https://github.com/owner/repo/pull/4021", NOW, NOW, PullRequest.Origin.AUTHORED,
                ImmutableList.of(), ImmutableMap.of(), false, null, null, null, ImmutableList.of(), PullRequestDetail.CiStatus.PASSING, 1, 0, 0, "merged", at, at, null, null,
                NOW, "feature", null, null, null, null);
    }

    private static PrTimelineEvent requested(String reviewer, Instant at)
    {
        return new PrTimelineEvent(null, "review_requested", "viewer", at, null, PrTimelinePayload.builder().requestedReviewer(reviewer).build(), Optional.empty());
    }

    private static final class TickingClock
            extends Clock
    {
        private Instant now = NOW;

        @Override
        public ZoneId getZone()
        {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone)
        {
            return this;
        }

        @Override
        public Instant instant()
        {
            return now;
        }
    }

    private static final class MemoryDecisions
            implements HomeDecisionStore
    {
        private final Map<String, HomeDecision> saved = new LinkedHashMap<>();

        @Override
        public void save(HomeDecision decision)
        {
            saved.put(decision.id(), decision);
        }

        @Override
        public List<HomeDecision> listAfter(Instant since)
        {
            return ImmutableList.copyOf(saved.values());
        }

        @Override
        public void delete(String id)
        {
            saved.remove(id);
        }

        @Override
        public void deleteBefore(Instant before) {}
    }

    /** The task's own open pull request #4021, as synced. */
    private static PullRequest pullRequest(Boolean mergeable, PullRequestDetail.CiStatus ci, String decision, List<String> reviewers)
    {
        return new PullRequest(4021, "owner/repo", 4021, "Fix the test", "viewer", "https://github.com/owner/repo/pull/4021", NOW, NOW, PullRequest.Origin.AUTHORED,
                ImmutableList.of(), ImmutableMap.of(), false, null, null, null, reviewers, ci, 1, 0, 0, "open", null, null, mergeable, null, NOW, "feature", null, null,
                null, decision);
    }

    private void answering(String text)
    {
        when(textOnly.answer(any(), any(), any(), any(), any(), any(), any())).thenReturn(text);
    }

    private void failing()
    {
        when(textOnly.answer(any(), any(), any(), any(), any(), any(), any())).thenThrow(new IllegalStateException("The Assistant could not read the result"));
    }

    private static String interpretation(String text, String attention, String nextStep)
    {
        return "{\"summary\":\"" + text + "\",\"attention\":\"" + attention
                + "\",\"reason\":\"Delivery reflects the observed outcome.\",\"nextStep\":\"" + nextStep + "\"}";
    }

    // An assessor that misses the blocker rule still says NONE and SAFE_CONTINUE; the app treats the hand-back as the blocker itself.
    private static String handedBack(String text, String step)
    {
        return "{\"summary\":\"" + text + "\",\"attention\":\"NONE\","
                + "\"reason\":\"The result asks the user to act.\",\"nextStep\":\"SAFE_CONTINUE\",\"handBack\":\"" + step + "\"}";
    }

    private static String answer(String text, boolean notifyUser)
    {
        return "{\"summary\":\"" + text + "\",\"attention\":\""
                + (notifyUser ? "REQUESTED_NOTIFICATION" : "NONE") + "\",\"reason\":\"Result delivery follows the request.\",\"nextStep\":\"NONE\"}";
    }

    // A finished turn's question, as a report that is not ready for delivery asks it.
    private Optional<AssistantReport.Offer> askedOffer(String question)
    {
        when(turn.developmentResult()).thenReturn(Optional.of(new DevelopmentResultReport(false, Optional.of(question))));
        when(notices.current(anyCollection())).thenReturn(ImmutableList.of(new AppNotice("question:" + TURN, AppNotice.Kind.QUESTION, TASK.toString(), "workspace",
                Optional.of(TURN.toString()), Optional.empty(), "Fix the test", Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), question,
                "owner/repository", "claude", Optional.empty(), NOW, Optional.empty())));
        following.poll(conversations::add);
        AssistantReport report = conversations.items(CONVERSATION).getLast().report().orElseThrow();
        assertThat(report.state()).isEqualTo(AssistantReport.State.ANSWER_REQUIRED);
        return report.offer();
    }

    private static AppNotice finished(String message, Instant at)
    {
        return new AppNotice("finished:" + TURN, AppNotice.Kind.TURN_FINISHED, TASK.toString(), "workspace", Optional.of(TURN.toString()), Optional.empty(), "Fix the test",
                Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), message, "owner/repository", "claude", Optional.empty(), at, Optional.empty());
    }

    private static AppNotice notice(AppNotice.Kind kind, String message)
    {
        return new AppNotice("notice:" + kind, kind, TASK.toString(), "workspace", Optional.of(TURN.toString()), Optional.empty(), "Fix the test", Optional.empty(),
                Optional.empty(), Optional.empty(), Optional.empty(), message, "owner/repository", "claude", Optional.empty(), NOW, Optional.empty());
    }

    private static final class MemoryFollows
            implements AssistantFollowStore
    {
        private final Map<String, AssistantFollow> watching = new LinkedHashMap<>();
        private final Map<String, AssistantAssessment> jobs = new LinkedHashMap<>();

        @Override
        public List<AssistantFollow> follows()
        {
            return ImmutableList.copyOf(watching.values());
        }

        @Override
        public Optional<AssistantFollow> follow(String conversationId, String taskId)
        {
            return Optional.ofNullable(watching.get(conversationId + ":" + taskId));
        }

        @Override
        public Optional<AssistantFollow> follow(String taskId)
        {
            return Optional.ofNullable(watching.get("rule:" + taskId));
        }

        @Override
        public void remove(AssistantFollow follow)
        {
            watching.remove(follow.id());
        }

        @Override
        public void save(AssistantFollow follow)
        {
            watching.put(follow.id(), follow);
        }

        @Override
        public void remove(String conversationId, String taskId)
        {
            watching.remove(conversationId + ":" + taskId);
        }

        @Override
        public Optional<AssistantAssessment> assessment(String id)
        {
            return Optional.ofNullable(jobs.get(id));
        }

        @Override
        public List<AssistantAssessment> queued()
        {
            return jobs.values().stream().filter(job -> job.state() == AssistantAssessment.State.QUEUED).collect(toImmutableList());
        }

        @Override
        public boolean followsTask(String taskId)
        {
            return watching.values().stream().anyMatch(follow -> follow.taskId().equals(taskId));
        }

        // As the stored follows answer: a finished read of the shown line wins, and until it is read, the newest finished read of an earlier line.
        @Override
        public Optional<AssistantAssessment> result(String taskId, String noticeId, String sourceLine)
        {
            return jobs.values().stream().filter(job -> job.taskId().equals(taskId) && job.report().noticeId().equals(noticeId) && !job.requested()
                            && job.state() != AssistantAssessment.State.SUPERSEDED && (job.sourceLine().equals(sourceLine) || job.state() != AssistantAssessment.State.QUEUED))
                    .max(comparing((AssistantAssessment job) -> job.state() != AssistantAssessment.State.QUEUED).thenComparing(job -> job.sourceLine().equals(sourceLine))
                            .thenComparing(job -> job.state() == AssistantAssessment.State.PUBLISHED).thenComparing(AssistantAssessment::at));
        }

        @Override
        public List<AssistantAssessment> assessments(String taskId)
        {
            return jobs.values().stream().filter(job -> job.taskId().equals(taskId)).collect(toImmutableList());
        }

        @Override
        public List<AssistantAssessment> ruleReceipts(Optional<String> conversationId, String taskId)
        {
            return jobs.values().stream().filter(job -> job.conversationId().equals(conversationId) && job.taskId().equals(taskId) && job.ruleReceipt())
                    .collect(toImmutableList());
        }

        @Override
        public void save(AssistantAssessment job)
        {
            jobs.put(job.id(), job);
        }
    }
}
