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
package io.github.shiftinglabs.shifting.app.story;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.shifting.agent.core.AgentApproval;
import io.github.shiftinglabs.shifting.agent.core.AgentAttention;
import io.github.shiftinglabs.shifting.agent.core.AgentEventEnvelope;
import io.github.shiftinglabs.shifting.agent.core.AgentEventPayload;
import io.github.shiftinglabs.shifting.agent.core.AgentEventSource;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTurn;
import io.github.shiftinglabs.shifting.agent.core.ApprovalDecision;
import io.github.shiftinglabs.shifting.agent.core.ApprovalId;
import io.github.shiftinglabs.shifting.agent.core.ApprovalRequest;
import io.github.shiftinglabs.shifting.agent.core.EventId;
import io.github.shiftinglabs.shifting.agent.core.LogMark;
import io.github.shiftinglabs.shifting.agent.core.RepositoryIdentity;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TurnId;
import io.github.shiftinglabs.shifting.agent.core.store.AgentApprovalStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentAttentionStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTurnStore;
import io.github.shiftinglabs.shifting.agent.core.store.TaskLogStore;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.AgentPermissionPolicy;
import io.github.shiftinglabs.shifting.agent.spi.ProviderAgentEventSource;
import io.github.shiftinglabs.shifting.agent.spi.ProviderApprovalRequest;
import io.github.shiftinglabs.shifting.app.agent.PullRequestTaskService;
import io.github.shiftinglabs.shifting.app.agent.runtime.TaskRequests;
import io.github.shiftinglabs.shifting.app.service.credentials.CredentialService;
import io.github.shiftinglabs.shifting.core.discussion.TaskDiscussionStore;
import io.github.shiftinglabs.shifting.core.domain.AssistantConversation;
import io.github.shiftinglabs.shifting.core.domain.AssistantItem;
import io.github.shiftinglabs.shifting.core.domain.Gain;
import io.github.shiftinglabs.shifting.core.domain.GainRecord;
import io.github.shiftinglabs.shifting.core.domain.PrRawDetail;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.domain.RepoRef;
import io.github.shiftinglabs.shifting.core.domain.ServedRef;
import io.github.shiftinglabs.shifting.core.domain.StoredPrDetail;
import io.github.shiftinglabs.shifting.core.domain.Story;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.memory.Memory;
import io.github.shiftinglabs.shifting.core.memory.MemorySource;
import io.github.shiftinglabs.shifting.core.memory.MemoryStore;
import io.github.shiftinglabs.shifting.core.review.AgentReviewStore;
import io.github.shiftinglabs.shifting.core.store.ActivityStore;
import io.github.shiftinglabs.shifting.core.store.ArtifactStore;
import io.github.shiftinglabs.shifting.core.store.AssistantStore;
import io.github.shiftinglabs.shifting.core.store.GainStore;
import io.github.shiftinglabs.shifting.core.store.PrDetailStore;
import io.github.shiftinglabs.shifting.core.store.PullRequestStore;
import io.github.shiftinglabs.shifting.core.store.WorkItemStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import org.junit.jupiter.api.Test;
import org.mockito.MockMakers;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static io.github.shiftinglabs.shifting.agent.core.AgentTaskFixtures.created;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class TestStoryFactsReader
{
    private static final ZoneId ZONE = ZoneId.systemDefault();
    private static final Instant NOW = at("2026-11-15T09:00");
    private static final String SHOWED = "6f1d2c3a-0000-4000-8000-000000000001";
    private static final String UNRELATED = "6f1d2c3a-0000-4000-8000-000000000002";

    private final PullRequestStore pullRequests = mock(PullRequestStore.class);
    private final PrDetailStore details = mock(PrDetailStore.class);
    private final GainStore gains = mock(GainStore.class);
    private final WorkspaceStore workspaces = mock(WorkspaceStore.class);
    private final PullRequestTaskService pullRequestTasks = mock(PullRequestTaskService.class);
    private final AgentTurnStore turns = mock(AgentTurnStore.class);
    private final TaskLogStore logs = mock(TaskLogStore.class);
    private final AgentAttentionStore attention = mock(AgentAttentionStore.class);
    private final AgentApprovalStore approvals = mock(AgentApprovalStore.class);
    private final MemoryStore memories = mock(MemoryStore.class);
    private final AssistantStore assistant = mock(AssistantStore.class);
    private final CredentialService credentials = mock(CredentialService.class);
    private final StoryFactsReader reader = new StoryFactsReader(pullRequests, details, gains, mock(ActivityStore.class), workspaces, mock(WorkItemStore.class),
            pullRequestTasks, mock(AgentTaskStore.class), new TaskRequests(turns, logs), attention, approvals, mock(TaskDiscussionStore.class), mock(AgentReviewStore.class),
            memories, assistant, mock(ArtifactStore.class), credentials, Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void tellsAChangeFromItsTaskWhatTheUserAskedAndDecidedTheLessonAndTheMerge()
    {
        Workspace workspace = mock(Workspace.class, withSettings().mockMaker(MockMakers.INLINE));
        when(workspace.id()).thenReturn("ws1");
        when(workspace.monitoredRepository()).thenReturn(RepoRef.of("owner", "repo"));
        when(workspaces.findAll()).thenReturn(ImmutableList.of(workspace));
        when(credentials.cachedLogin()).thenReturn(Optional.of("me"));
        PullRequest pr = mock(PullRequest.class, withSettings().mockMaker(MockMakers.INLINE));
        when(pr.id()).thenReturn(41L);
        when(pr.repo()).thenReturn("owner/repo");
        when(pr.number()).thenReturn(41);
        when(pr.title()).thenReturn("Push down LIKE predicates");
        when(pr.createdAt()).thenReturn(at("2026-11-02T09:00"));
        when(pr.mergedAt()).thenReturn(at("2026-11-14T10:00"));
        when(pr.mine(Optional.of("me"))).thenReturn(true);
        when(pullRequests.findIdByRepoAndNumber("owner/repo", 41)).thenReturn(Optional.of(41L));
        when(pullRequests.findById(41L)).thenReturn(Optional.of(pr));
        when(pullRequests.findCheckRepairs(41L)).thenReturn(ImmutableList.of(at("2026-11-10T12:00")));
        when(gains.all()).thenReturn(ImmutableList.of(new GainRecord("owner/repo:plugin/storage", new Gain(Gain.Kind.SHIPPED, at("2026-11-14T10:00"), "owner/repo#41",
                "Push down LIKE predicates", Optional.of("owner/repo"), 9, Optional.of(new Gain.Facts(640, 11, 2, 1)), Optional.empty()))));
        StoredPrDetail detail = mock(StoredPrDetail.class, withSettings().mockMaker(MockMakers.INLINE));
        PrRawDetail raw = mock(PrRawDetail.class, withSettings().mockMaker(MockMakers.INLINE));
        when(raw.headSha()).thenReturn("c0ffee");
        when(detail.raw()).thenReturn(raw);
        when(details.find(41L)).thenReturn(Optional.of(detail));

        AgentTask task = created(TaskId.random(), Optional.of("ws1"), true, "Pushdown for the connector", AgentLaneId.CODEX_CLI, new RepositoryIdentity("owner", "repo"),
                Path.of("/tmp/story-task"), AgentPermissionPolicy.AUTO, at("2026-11-02T10:00"));
        when(pullRequestTasks.find("ws1", "owner/repo", 41)).thenReturn(Optional.of(task));
        TurnId mine = TurnId.random();
        TurnId machine = TurnId.random();
        ImmutableList<AgentTurn> both = ImmutableList.of(turn(mine, "turn-1"), turn(machine, "review-fix:" + task.id() + ":7"));
        when(turns.list(task.id())).thenReturn(both);
        // The log's index reaches a turn however deep in the log it sits; the story once stopped after 20,000 events.
        List<AgentEventEnvelope> logged = ImmutableList.of(
                event(task.id(), mine, 1, "2026-11-03T09:00", new AgentEventPayload.UserMessage("Push LIKE down. Which joins can move?", ImmutableList.of(),
                        AgentEventPayload.DeliveryKind.TURN)),
                event(task.id(), mine, 25_000, "2026-11-03T09:30", new AgentEventPayload.AssistantMessage(AgentEventPayload.MessageKind.ANSWER,
                        AgentEventPayload.MessagePhase.FINAL, "Joins on equal keys can move.")),
                // Shifting's own fix turn speaks for itself, not for the user.
                event(task.id(), machine, 25_001, "2026-11-09T09:00", new AgentEventPayload.UserMessage("Fix the review comment", ImmutableList.of(),
                        AgentEventPayload.DeliveryKind.TURN)));
        when(logs.readMarked(eq(task.id()), any())).thenAnswer(invocation -> logged.stream()
                .filter(event -> LogMark.of(event).filter(invocation.<Set<LogMark>>getArgument(1)::contains).isPresent()).toList());
        ApprovalId question = ApprovalId.random();
        when(attention.answered(any(), any())).thenReturn(ImmutableList.of(new AgentAttention(question.toString(), AgentAttention.Kind.DECISION, "ws1", task.id(),
                Optional.of(mine), task.title(), at("2026-11-05T10:00"), Optional.empty(), Optional.of(at("2026-11-05T10:05")),
                Optional.of(AgentEventPayload.ApprovalOutcome.ALLOWED))));
        ProviderApprovalRequest asked = new ProviderApprovalRequest(ProviderApprovalRequest.Kind.TOOL, "Question",
                "{\"questions\":[{\"question\":\"Keep the old API?\",\"header\":\"API\",\"multiSelect\":false,\"options\":[]}]}",
                ImmutableList.of(ProviderApprovalRequest.QUESTION_TOOL), ImmutableList.of(ProviderApprovalRequest.Decision.ALLOW_ONCE, ProviderApprovalRequest.Decision.DENY),
                false, new ProviderAgentEventSource(Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty()), at("2026-11-05T10:00"));
        when(approvals.find(question)).thenReturn(Optional.of(new AgentApproval(new ApprovalRequest(question, task.id(), mine, asked, at("2026-11-05T10:00")),
                Optional.of(new ApprovalDecision(question, ApprovalDecision.Decision.ALLOW, false, ImmutableMap.of("Keep the old API?", "Keep it"),
                        at("2026-11-05T10:05"), false)),
                Optional.of(AgentEventPayload.ApprovalOutcome.ALLOWED))));
        when(memories.list("ws1")).thenReturn(ImmutableList.of(new Memory("m1", "ws1", Memory.Kind.RULE, "Pushdown", "Push down only what the server evaluates the same way.",
                ImmutableList.of(), ImmutableList.of(MemorySource.user("Push down only what the server evaluates the same way.", at("2026-11-14T11:00"),
                        new MemorySource.UserPart(MemorySource.Where.LESSON, "owner/repo#41", "Push down LIKE predicates"))),
                new Memory.Origin(true, "You, keeping a lesson", Optional.empty()), 1, Optional.empty(), 0, 0, ImmutableList.of(), at("2026-11-14T11:00"),
                at("2026-11-14T11:00"))));
        when(assistant.conversations(anyInt())).thenReturn(ImmutableList.of(
                new AssistantConversation(SHOWED, "What do other databases push down?", Optional.empty(), Optional.empty(), Optional.empty(),
                        ImmutableMap.of("pr:owner/repo#41", new ServedRef("pull", Optional.empty())), at("2026-11-04T15:00"), at("2026-11-04T15:01"), 0,
                        Optional.empty(), Optional.empty()),
                new AssistantConversation(UNRELATED, "Unrelated", Optional.empty(), Optional.empty(), Optional.empty(), ImmutableMap.of(), at("2026-11-04T15:00"),
                        at("2026-11-04T15:01"), 0, Optional.empty(), Optional.empty())));
        when(assistant.items(SHOWED)).thenReturn(ImmutableList.of(
                AssistantItem.user(SHOWED, at("2026-11-04T15:00"), "What do other databases push down?", ImmutableList.of(), Optional.empty(), "k1"),
                AssistantItem.reply(SHOWED, at("2026-11-04T15:01"), "Two connectors push LIKE down only with a known collation.", ImmutableMap.of())));

        StoryFactsReader.Read read = reader.read(Story.Kind.CHANGE, Optional.empty(), ImmutableList.of("owner/repo#41")).orElseThrow();

        assertThat(read.workspaceId()).isEqualTo("ws1");
        assertThat(read.commit()).isEqualTo("c0ffee");
        assertThat(read.items()).containsExactly(new Story.Item("owner/repo#41", "Push down LIKE predicates"));
        assertThat(read.facts().items()).singleElement().satisfies(item -> {
            // The area's first merge: its 9 and the first-merge 2, as its done card showed.
            assertThat(item.effort()).isEqualTo(11);
            assertThat(item.facts()).contains(new Gain.Facts(640, 11, 2, 1));
        });
        assertThat(read.facts().moments()).extracting(StoryFacts.Moment::kind, StoryFacts.Moment::text, StoryFacts.Moment::detail).containsExactly(
                tuple(StoryFacts.Kind.STARTED, "You opened #41, Push down LIKE predicates", Optional.empty()),
                tuple(StoryFacts.Kind.STARTED, "You started the agent task \"Pushdown for the connector\"", Optional.empty()),
                tuple(StoryFacts.Kind.ASKED, "You asked the agent: Push LIKE down. Which joins can move?", Optional.of("Joins on equal keys can move.")),
                tuple(StoryFacts.Kind.ASKED, "You asked the Assistant: What do other databases push down?",
                        Optional.of("Two connectors push LIKE down only with a known collation.")),
                tuple(StoryFacts.Kind.DECIDED, "The agent asked: Keep the old API?", Optional.of("You answered: Keep it")),
                tuple(StoryFacts.Kind.FIXED, "A failed check on #41 was fixed", Optional.empty()),
                tuple(StoryFacts.Kind.MERGED, "#41 merged", Optional.empty()),
                tuple(StoryFacts.Kind.LEARNED, "You kept a lesson: Push down only what the server evaluates the same way.", Optional.empty()));
    }

    @Test
    void keepsNoStoryOutsideAWatchedRepository()
    {
        when(workspaces.findAll()).thenReturn(ImmutableList.of());

        assertThat(reader.read(Story.Kind.CHANGE, Optional.empty(), ImmutableList.of("owner/repo#41"))).isEmpty();
    }

    @Test
    void pairsEachAnswerWithTheOldestQuestionStillOpen()
    {
        ImmutableList<String> thread = ImmutableList.of("Q: Why the cache?", "Q: And eviction?", "A: It keeps reads cheap.", "A: Oldest first.", "Q: Who owns it?");

        assertThat(StoryFactsReader.asked(thread, line -> line.startsWith("Q: "), line -> line.substring(3), line -> NOW, "You asked: "))
                .extracting(StoryFacts.Moment::text, StoryFacts.Moment::detail).containsExactly(
                        tuple("You asked: Why the cache?", Optional.of("It keeps reads cheap.")),
                        tuple("You asked: And eviction?", Optional.of("Oldest first.")),
                        tuple("You asked: Who owns it?", Optional.empty()));
        assertThat(StoryFactsReader.questions("{\"questions\":[{\"question\":\"Keep it?\"},{\"question\":\"\"}]}")).containsExactly("Keep it?");
        assertThat(StoryFactsReader.questions("not json")).isEmpty();
    }

    private static AgentTurn turn(TurnId id, String key)
    {
        AgentTurn turn = mock(AgentTurn.class, withSettings().mockMaker(MockMakers.INLINE));
        when(turn.id()).thenReturn(id);
        when(turn.idempotencyKey()).thenReturn(key);
        when(turn.developmentOrigin()).thenReturn(Optional.empty());
        return turn;
    }

    private static AgentEventEnvelope event(TaskId task, TurnId turn, long sequence, String at, AgentEventPayload payload)
    {
        return new AgentEventEnvelope(AgentEventEnvelope.CURRENT_SCHEMA_VERSION, EventId.random(), sequence, task, Optional.of(turn), AgentEventSource.root(), at(at), payload);
    }

    private static Instant at(String local)
    {
        return LocalDateTime.parse(local).atZone(ZONE).toInstant();
    }
}
