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
package io.github.shiftinglabs.shifting.app.discussion;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.agent.core.AgentConflictException;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskDefaults;
import io.github.shiftinglabs.shifting.agent.core.RepositoryIdentity;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TaskWorktree;
import io.github.shiftinglabs.shifting.agent.core.TitleSource;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.AgentPermissionPolicy;
import io.github.shiftinglabs.shifting.agent.spi.AgentUnavailableException;
import io.github.shiftinglabs.shifting.app.agent.runtime.LaneAgents;
import io.github.shiftinglabs.shifting.app.service.settings.AgentModelSetting;
import io.github.shiftinglabs.shifting.app.service.settings.AgentModelType;
import io.github.shiftinglabs.shifting.app.service.settings.ModelSettingsService;
import io.github.shiftinglabs.shifting.core.discussion.DiscussionMessage;
import io.github.shiftinglabs.shifting.core.discussion.TalkAgent;
import io.github.shiftinglabs.shifting.core.discussion.TalkExchange;
import io.github.shiftinglabs.shifting.core.discussion.TalkShare;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static io.github.shiftinglabs.shifting.agent.core.AgentTaskFixtures.created;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TestTalkShares
{
    private static final Instant NOW = Instant.parse("2026-12-01T00:00:00Z");
    private static final AgentTask REVIEWER = task();
    private static final AgentTask DEVELOPER = task();

    private final MemoryTalkShareStore store = new MemoryTalkShareStore();
    private final LaneAgents agents = mock(LaneAgents.class);
    private final ModelSettingsService models = mock(ModelSettingsService.class);
    private final TalkShares shares = new TalkShares(store, agents, models, Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void givesEachAgentOnlyWhatIsNewToIt()
    {
        TalkSide developer = side(TalkAgent.DEVELOPER, exchange("d1", "Why lock here?", "Two writers race."));
        assertThat(offered(developer, REVIEWER)).containsExactly("d1-q", "d1-a");
        shares.save("r1", REVIEWER, unseen(developer, REVIEWER), ImmutableList.of("d1-q", "d1-a"));

        // Staying with the reviewer shares nothing, and the developer gets the reviewer's side, which is new to it.
        assertThat(offered(developer, REVIEWER)).isEmpty();
        TalkSide reviewer = side(TalkAgent.REVIEWER, exchange("r1", "Do you agree?", "Only for the first writer."));
        assertThat(offered(reviewer, DEVELOPER)).containsExactly("r1-q", "r1-a");
        shares.save("d2", DEVELOPER, unseen(reviewer, DEVELOPER), ImmutableList.of("r1-a", "r1-q"));
        assertThat(offered(reviewer, DEVELOPER)).isEmpty();

        // Back to the reviewer: only what the developer said since.
        TalkSide later = side(TalkAgent.DEVELOPER, exchange("d1", "Why lock here?", "Two writers race."), exchange("d2", "Then narrow it?", "Done in my head only."));
        assertThat(offered(later, REVIEWER)).containsExactly("d2-q", "d2-a");
        // Another agent on the same talk was given nothing, and what was given in another talk does not count here.
        assertThat(offered(later, task())).hasSize(4);
        TalkSide elsewhere = new TalkSide("other talk", TalkAgent.DEVELOPER, developer.lanes(), developer.exchanges());
        assertThat(offered(elsewhere, REVIEWER)).hasSize(2);
    }

    @Test
    void countsACopyOnlyOnceItsQuestionIsAccepted()
    {
        TalkSide developer = side(TalkAgent.DEVELOPER, exchange("d1", "Why?", "Because."));
        shares.save("refused", REVIEWER, unseen(developer, REVIEWER), ImmutableList.of("d1-q", "d1-a"));

        TalkSide again = shares.unseen(developer, Optional.of(REVIEWER.id().toString()), copy -> !copy.id().equals("refused"));
        assertThat(shares.offer(again, Optional.of(REVIEWER), "w1").messages()).extracting(DiscussionMessage::id).containsExactly("d1-q", "d1-a");
        shares.save("next", REVIEWER, again, ImmutableList.of("d1-q", "d1-a"));
        assertThat(shares.saved(REVIEWER.id().toString())).extracting(TalkShare::id).containsExactly("refused", "next");
    }

    @Test
    void sendsTheSameCopyAgainForTheSameQuestion()
    {
        TalkSide first = side(TalkAgent.DEVELOPER, exchange("d1", "Why?", "Because."));
        TalkShare saved = shares.save("r1", REVIEWER, unseen(first, REVIEWER), ImmutableList.of("d1-q", "d1-a"));

        // By now there is more to share, and what was sent is no longer new. Sent again, the question keeps its copy.
        TalkSide more = side(TalkAgent.DEVELOPER, exchange("d1", "Why?", "Because."), exchange("d2", "And here?", "The same."));
        TalkSide unseen = unseen(more, REVIEWER);
        shares.check("r1", unseen, ImmutableList.of("d1-q", "d1-a"));
        assertThat(shares.save("r1", REVIEWER, unseen, ImmutableList.of("d1-q", "d1-a"))).isEqualTo(saved);
        assertThat(saved.messages()).extracting(DiscussionMessage::body).containsExactly("Why?", "Because.");

        assertThatThrownBy(() -> shares.save("r1", DEVELOPER, first, ImmutableList.of("d1-q", "d1-a")))
                .isInstanceOf(AgentConflictException.class).hasMessageContaining("another agent");
    }

    @Test
    void refusesMessagesTheAgentMayNotBeGiven()
    {
        TalkSide developer = side(TalkAgent.DEVELOPER, exchange("d1", "Why?", "Because."), exchange("d2", "And?", "Nothing more."));
        shares.save("r1", REVIEWER, unseen(developer, REVIEWER), ImmutableList.of("d1-q", "d1-a"));
        TalkSide unseen = unseen(developer, REVIEWER);

        // One from elsewhere or still being answered, one already given, half of an exchange, and none at all.
        for (List<String> ids : ImmutableList.of(ImmutableList.of("d2-q", "d2-a", "elsewhere"), ImmutableList.of("d1-q", "d1-a"),
                ImmutableList.of("d1-q", "d1-a", "d2-q", "d2-a"), ImmutableList.of("d2-a"), ImmutableList.<String>of())) {
            assertThatThrownBy(() -> shares.check("r2", unseen, ids)).isInstanceOf(AgentConflictException.class).hasMessageContaining("changed");
            assertThatThrownBy(() -> shares.save("r2", REVIEWER, unseen, ids)).isInstanceOf(AgentConflictException.class).hasMessageContaining("changed");
        }
        assertThat(shares.saved(REVIEWER.id().toString())).extracting(TalkShare::id).containsExactly("r1");
    }

    @Test
    void sharesTheNewestWholeExchangesThatFit()
            throws Exception
    {
        TalkSide developer = side(TalkAgent.DEVELOPER, exchange("d1", "First?", "a".repeat(2_000)), exchange("d2", "Second?", "b".repeat(5_000)),
                exchange("d3", "Third?", "\"".repeat(2_500)));
        TalkOffer offer = shares.offer(developer, Optional.of(REVIEWER), "w1");
        // The quotes take two characters each as JSON, so the first would no longer fit with them.
        assertThat(offer.messages()).extracting(DiscussionMessage::id).containsExactly("d2-q", "d2-a", "d3-q", "d3-a");
        assertThat(offer.total()).isEqualTo(6);
        assertThat(offer.messages().getLast().body()).hasSize(2_500);

        List<String> ids = offer.messages().stream().map(DiscussionMessage::id).collect(toImmutableList());
        shares.save("r1", REVIEWER, developer, ids);
        String text = TalkShares.read(store, REVIEWER.id().toString(), "r1").toString();
        assertThat(text).hasSizeLessThanOrEqualTo(TalkShares.LIMIT);
        List<String> all = developer.exchanges().stream().flatMap(TalkExchange::messages).map(DiscussionMessage::id).collect(toImmutableList());
        assertThatThrownBy(() -> shares.check("r2", developer, all))
                .isInstanceOf(AgentConflictException.class);
        // What was left out is still new to the agent.
        assertThat(offered(developer, REVIEWER)).containsExactly("d1-q", "d1-a");

        JsonNode copy = new ObjectMapper().readTree(text).get(0);
        assertThat(copy.get("talkWith").textValue()).isEqualTo("dev agent");
        assertThat(copy.get("checked").booleanValue()).isFalse();
        assertThat(copy.get("messages")).extracting(message -> message.get("from").textValue()).containsExactly("user", "dev agent", "user", "dev agent");
        assertThat(copy.get("messages").get(3).get("text").textValue()).isEqualTo("\"".repeat(2_500));

        // One too long alone shares nothing, and never a part of it.
        TalkOffer none = shares.offer(side(TalkAgent.DEVELOPER, exchange("d4", "Fourth?", "c".repeat(TalkShares.LIMIT))), Optional.of(REVIEWER), "w1");
        assertThat(none.messages()).isEmpty();
        assertThat(none.total()).isEqualTo(2);
    }

    @Test
    void showsACopyOnlyToItsOwnAgent()
    {
        TalkSide developer = side(TalkAgent.DEVELOPER, exchange("d1", "Why?", "Because."));
        TalkShare saved = shares.save("r1", REVIEWER, developer, ImmutableList.of("d1-q", "d1-a"));

        assertThat(shares.find(REVIEWER.id().toString(), "r1")).contains(saved);
        assertThat(shares.find(DEVELOPER.id().toString(), "r1")).isEmpty();
        assertThat(TalkShares.read(store, REVIEWER.id().toString(), "r1")).hasSize(1);
        assertThatThrownBy(() -> TalkShares.read(store, DEVELOPER.id().toString(), "r1")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> TalkShares.read(store, REVIEWER.id().toString(), "r2")).isInstanceOf(IllegalArgumentException.class);
        assertThat(shares.saved(DEVELOPER.id().toString())).isEmpty();
    }

    @Test
    void sharesNothingWithAnAccountTheRepositoryDoesNotAllow()
    {
        doThrow(new IllegalArgumentException("This account is kept to another repository")).when(agents).checkWorkspaceAccess(any(), any());
        TalkSide developer = side(TalkAgent.DEVELOPER, exchange("d1", "Why?", "Because."));

        assertThatThrownBy(() -> shares.save("r1", REVIEWER, developer, ImmutableList.of("d1-q", "d1-a"))).hasMessageContaining("another repository");
        assertThat(shares.saved(REVIEWER.id().toString())).isEmpty();
    }

    @Test
    void namesTheReceivingAccountWhereItIsAnother()
    {
        when(agents.label(AgentLaneId.CODEX_CLI)).thenReturn("Codex");
        TalkSide developer = side(TalkAgent.DEVELOPER, exchange("d1", "Why?", "Because."));

        assertThat(shares.offer(developer, Optional.of(REVIEWER), "w1")).satisfies(offer -> {
            assertThat(offer.to()).isEqualTo(TalkAgent.REVIEWER);
            assertThat(offer.receiver()).isEmpty();
        });
        // Without a task yet, it is the account the repository's next review runs on.
        when(models.agentModel(AgentModelType.REVIEW, Optional.of("w1")))
                .thenReturn(new AgentModelSetting(AgentModelType.REVIEW, false, AgentLaneId.CODEX_CLI.value(), "Codex", "model", "Model", Optional.empty()));
        assertThat(shares.offer(developer, Optional.empty(), "w1").receiver()).contains("Codex");
        when(agents.label(AgentLaneId.CODEX_CLI)).thenThrow(new AgentUnavailableException("The account was removed"));
        assertThat(shares.offer(developer, Optional.empty(), "w1").receiver()).isEmpty();
    }

    @Test
    void readsOnlyAnsweredQuestionsFromAThread()
    {
        DiscussionMessage answered = new DiscussionMessage("q1", DiscussionMessage.Author.USER, "Why?", NOW, Optional.empty());
        DiscussionMessage answer = new DiscussionMessage("a1", DiscussionMessage.Author.AGENT, "Because.", NOW, Optional.empty());
        DiscussionMessage failed = new DiscussionMessage("q2", DiscussionMessage.Author.USER, "And here?", NOW, Optional.of("The provider stopped"));
        DiscussionMessage waiting = new DiscussionMessage("q3", DiscussionMessage.Author.USER, "And there?", NOW, Optional.empty());

        assertThat(TalkExchange.of(ImmutableList.of(answered, answer, failed, waiting))).containsExactly(new TalkExchange(answered, answer));
        assertThat(TalkExchange.of(ImmutableList.of(answered))).isEmpty();
        assertThat(TalkExchange.of(ImmutableList.of())).isEmpty();
    }

    private List<String> offered(TalkSide side, AgentTask receiver)
    {
        return shares.offer(unseen(side, receiver), Optional.of(receiver), "w1").messages().stream().map(DiscussionMessage::id).collect(toImmutableList());
    }

    private TalkSide unseen(TalkSide side, AgentTask receiver)
    {
        return shares.unseen(side, Optional.of(receiver.id().toString()), copy -> true);
    }

    private static TalkSide side(TalkAgent from, TalkExchange... exchanges)
    {
        return new TalkSide("talk", from, ImmutableSet.of(REVIEWER.laneId().value()), ImmutableList.copyOf(exchanges));
    }

    private static TalkExchange exchange(String id, String question, String answer)
    {
        return new TalkExchange(new DiscussionMessage(id + "-q", DiscussionMessage.Author.USER, question, NOW, Optional.empty()),
                new DiscussionMessage(id + "-a", DiscussionMessage.Author.AGENT, answer, NOW.plusSeconds(1), Optional.empty()));
    }

    private static AgentTask task()
    {
        TaskId id = TaskId.random();
        return created(
                id,
                true,
                "A task",
                TitleSource.USER,
                AgentLaneId.CLAUDE_CLI,
                new TaskWorktree(id, "w1", new RepositoryIdentity("owner", "repo"), Path.of("/tmp/shifting-shares").resolve(id.toString()), "shifting/task/" + id, "a".repeat(40)),
                new AgentTaskDefaults(Optional.of("opus"), Optional.empty(), AgentPermissionPolicy.AUTO),
                NOW);
    }
}
