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
package io.github.shiftinglabs.shifting.app.artifact;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.codej.Access;
import io.github.shiftinglabs.codej.AgentEvent;
import io.github.shiftinglabs.codej.AgentException;
import io.github.shiftinglabs.codej.Approval;
import io.github.shiftinglabs.codej.Decision;
import io.github.shiftinglabs.codej.Question;
import io.github.shiftinglabs.codej.SessionOptions;
import io.github.shiftinglabs.codej.Source;
import io.github.shiftinglabs.codej.Tool;
import io.github.shiftinglabs.codej.TurnResult;
import io.github.shiftinglabs.codej.Usage;
import io.github.shiftinglabs.shifting.agent.core.AgentConflictException;
import io.github.shiftinglabs.shifting.agent.core.AgentEventEnvelope;
import io.github.shiftinglabs.shifting.agent.core.AgentEventJson;
import io.github.shiftinglabs.shifting.agent.core.AgentEventPayload;
import io.github.shiftinglabs.shifting.agent.core.AgentResourceService;
import io.github.shiftinglabs.shifting.agent.core.TaskResources;
import io.github.shiftinglabs.shifting.agent.core.impl.FakeAgent;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.app.agent.runtime.AgentProperties;
import io.github.shiftinglabs.shifting.app.agent.runtime.LaneAgents;
import io.github.shiftinglabs.shifting.app.agent.runtime.LaneFixtures;
import io.github.shiftinglabs.shifting.app.context.ContextBaseline;
import io.github.shiftinglabs.shifting.app.context.ContextBuildService;
import io.github.shiftinglabs.shifting.app.git.command.GitCommandRunner;
import io.github.shiftinglabs.shifting.app.service.settings.AgentModelSetting;
import io.github.shiftinglabs.shifting.app.service.settings.AgentModelType;
import io.github.shiftinglabs.shifting.app.service.settings.ModelSettingsService;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceRepositoryContext;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceRepositoryService;
import io.github.shiftinglabs.shifting.core.domain.Artifact;
import io.github.shiftinglabs.shifting.core.domain.ArtifactBrief;
import io.github.shiftinglabs.shifting.core.domain.ArtifactOffer;
import io.github.shiftinglabs.shifting.core.domain.ArtifactPage;
import io.github.shiftinglabs.shifting.core.domain.RepoRef;
import io.github.shiftinglabs.shifting.core.domain.Story;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.function.Function;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TestArtifactService
{
    private static final AgentLaneId LANE = new AgentLaneId("claude");
    private static final String WORKSPACE = "ws1";
    private static final String PAGE_HTML = "<!doctype html><link rel=\"stylesheet\" href=\"theme.css\"><h1>Deletes on read</h1>";
    private static final String QUESTION_INPUT = "{\"questions\":[{\"question\":\"Which path?\",\"header\":\"Path\",\"multiSelect\":false,"
            + "\"options\":[{\"label\":\"Read path\",\"description\":\"How a scan skips rows\"},{\"label\":\"Write path\",\"description\":\"How deletes are written\"}]}]}";
    private static final Source CHILD = new Source(Optional.empty(), Optional.of("parent"), Optional.empty());
    private static final Question QUESTION = new Question(Source.root(), ImmutableList.of(new Question.Item("Which path?", "Path", "Which path?",
            ImmutableList.of(new Question.Option("Read path", "How a scan skips rows"), new Question.Option("Write path", "How deletes are written")), false)));

    @TempDir
    private Path temporaryDirectory;

    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    private final MemoryArtifactStore store = new MemoryArtifactStore();
    private final ModelSettingsService models = mock(ModelSettingsService.class);
    private final FakeAgent fake = new FakeAgent("claude");
    private final AgentResourceService resources = mock(AgentResourceService.class);
    private final WorkspaceRepositoryService repositories = mock(WorkspaceRepositoryService.class);
    private final ContextBuildService builds = mock(ContextBuildService.class);
    private final GitCommandRunner git = new GitCommandRunner();
    private final List<String> prompts = new CopyOnWriteArrayList<>();
    private final List<FakeAgent.FakeTurn> turns = new CopyOnWriteArrayList<>();
    // What the agent does in each turn, in order; past the queue it only finishes.
    private final Queue<Function<Turn, CompletableFuture<TurnResult>>> agent = new ConcurrentLinkedQueue<>();
    private final AtomicBoolean conversationLost = new AtomicBoolean();
    private Path runtime;
    private String commit;
    private ArtifactService artifacts;
    private LaneAgents agents;

    /** What the fake agent does in a turn: its events, its session's tools and its questions. */
    private record Turn(FakeAgent.FakeTurn turn)
    {
        void say(String text)
        {
            turn.say(text);
        }

        /** A finished step as Claude reports one: its output as the summary, and a description only when the agent gave one. */
        void step(String name, String output, Optional<String> description)
        {
            turn.emit(new AgentEvent.ToolCall(Source.root(), UUID.randomUUID().toString(), name, AgentEvent.Activity.COMPLETED, Optional.of(output), description,
                    Optional.empty()));
        }

        void emit(AgentEvent event)
        {
            turn.emit(event);
        }

        String call(String name, String arguments)
        {
            try {
                return turn.call(name, arguments);
            }
            catch (RuntimeException failure) {
                throw failure;
            }
            catch (Exception failure) {
                throw new AssertionError(failure);
            }
        }

        boolean asksUser()
        {
            return turn.session().options().questions().isPresent();
        }

        Decision ask(Approval approval)
        {
            return turn.ask(approval).toCompletableFuture().join();
        }

        CompletableFuture<Map<String, List<String>>> question(Duration wait)
        {
            return turn.question(QUESTION, wait).toCompletableFuture();
        }
    }

    @BeforeEach
    void setUp()
            throws Exception
    {
        runtime = temporaryDirectory.resolve("runtime");
        Path repository = Files.createDirectories(temporaryDirectory.resolve("repository"));
        run(repository, "init", "--quiet", "--initial-branch=main");
        Files.writeString(repository.resolve("Deletes.java"), "class Deletes {}\n");
        run(repository, "add", "Deletes.java");
        run(repository, "-c", "user.name=Test", "-c", "user.email=test@example.com", "commit", "--quiet", "-m", "Add deletes");
        commit = git.run(repository, "rev-parse", "HEAD").output().strip();
        when(repositories.requireReadyRepository(WORKSPACE)).thenReturn(new WorkspaceRepositoryContext(WORKSPACE, repository, 1, RepoRef.of("fork", "repository"),
                OptionalLong.of(7), RepoRef.of("owner", "repository"), "upstream", "origin", "main", ImmutableList.of()));
        when(builds.baseline(WORKSPACE)).thenReturn(Optional.of(new ContextBaseline("main", commit)));
        when(models.agentModel(AgentModelType.DEVELOPMENT, Optional.of(WORKSPACE)))
                .thenReturn(new AgentModelSetting(AgentModelType.DEVELOPMENT, true, "claude", "Claude", "sonnet", "Sonnet", Optional.empty()));
        when(resources.allocate(any())).thenAnswer(call -> {
            Path scratch = runtime.resolve(call.getArgument(0).toString());
            Files.createDirectories(scratch.resolve("provider"));
            return new TaskResources(scratch, scratch.resolve("events.jsonl"), scratch.resolve("blobs"));
        });
        fake.beforeOpen(attempt -> {
            if (conversationLost.get() && attempt.resumed().isPresent()) {
                throw new AgentException("Codex App Server thread/resume failed: no rollout found for thread");
            }
        });
        fake.onStart(turn -> {
            prompts.add(turn.input().text());
            turns.add(turn);
            Optional.ofNullable(agent.poll()).orElse(ignored -> completed()).apply(new Turn(turn))
                    .thenAccept(result -> turn.result().toCompletableFuture().complete(result));
        });
        agents = LaneFixtures.lanes(properties(), resources, LaneFixtures.lane(LANE, fake));
        artifacts = new ArtifactService(store, models, agents, new ArtifactCheckouts(repositories, builds, git, properties()), new ObjectMapper(), Clock.systemUTC(), executor);
    }

    @AfterEach
    void stopWorkers()
    {
        executor.shutdownNow();
        executor.close();
        agents.close();
    }

    @Test
    void readsOnlyTheLatestWindowAndPagesBackWithoutReplayingTheLog()
            throws Exception
    {
        String id = artifacts.start(WORKSPACE, "Explain the repository").artifact().id();
        waitUntilAnswered(id);
        AgentEventEnvelope original = artifacts.events(WORKSPACE, id, OptionalLong.empty(), OptionalLong.empty()).events().getFirst();
        for (long sequence = store.lastEvent(WORKSPACE, id) + 1; sequence <= 5000; sequence++) {
            AgentEventEnvelope event = new AgentEventEnvelope(original.schemaVersion(), original.eventId(), sequence, original.taskId(), original.turnId(),
                    original.source(), original.occurredAt(), original.payload());
            store.addEvent(WORKSPACE, id, sequence, new String(AgentEventJson.write(event), UTF_8));
        }
        var latest = artifacts.events(WORKSPACE, id, OptionalLong.empty(), OptionalLong.empty());
        assertThat(latest.events()).hasSize(500);
        assertThat(latest.events().getFirst().sequence()).isEqualTo(4501);
        assertThat(latest.events().getLast().sequence()).isEqualTo(5000);
        assertThat(latest.beforeCursor()).hasValue(4501);
        assertThat(latest.afterCursor()).isEmpty();
        var older = artifacts.events(WORKSPACE, id, latest.beforeCursor(), OptionalLong.empty());
        assertThat(older.events()).hasSize(500);
        assertThat(older.events().getFirst().sequence()).isEqualTo(4001);
        assertThat(older.events().getLast().sequence()).isEqualTo(4500);
        assertThat(older.afterCursor()).hasValue(4500);
        assertThat(artifacts.events(WORKSPACE, id, OptionalLong.empty(), older.afterCursor()).events()).isEqualTo(latest.events());
        var first = artifacts.events(WORKSPACE, id, OptionalLong.of(5), OptionalLong.empty());
        assertThat(first.events()).hasSize(4);
        assertThat(first.beforeCursor()).isEmpty();
        assertThat(artifacts.events(WORKSPACE, id, OptionalLong.empty(), OptionalLong.of(5000)).events()).isEmpty();
        assertThatThrownBy(() -> artifacts.events(WORKSPACE, id, OptionalLong.of(5), OptionalLong.of(1))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> artifacts.events(WORKSPACE, id, OptionalLong.of(0), OptionalLong.empty())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> artifacts.events(WORKSPACE, id, OptionalLong.empty(), OptionalLong.of(-1))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void talksThenOffersThenMakesThePageBesideTheChat()
    {
        agent.add(turn -> {
            turn.step("Grep", "74:import com.example.warehouse.delete.DeleteManager;", Optional.of("Find where deletes are read"));
            // Codex's commentary is whole once its item completes, though not final: it is what Codex writes before it asks.
            turn.emit(new AgentEvent.Message(Source.root(), "note-1:completed", AgentEvent.MessageKind.ANSWER, "Deletes are read here."));
            turn.step("Read", "public class DeleteManager", Optional.empty());
            turn.emit(new AgentEvent.Message(CHILD, "child-1", AgentEvent.MessageKind.ANSWER, "a child's notes"));
            turn.emit(new AgentEvent.MessageDelta(Source.root(), "delta-1", AgentEvent.MessageKind.ANSWER, "They are"));
            turn.say("They are applied per data file at scan time. The read path or the write path?");
            return completed();
        });
        ArtifactView started = artifacts.start(WORKSPACE, "Teach me how Warehouse position deletes work");
        assertThat(started.artifact().working()).isTrue();
        String id = started.artifact().id();
        ArtifactView answered = waitUntilAnswered(id);

        // The turn reads as a task's turn does; streamed pieces stay out, and the reply event makes the final answer redundant.
        assertThat(transcript(id)).containsExactly(
                "user: Teach me how Warehouse position deletes work",
                "turn_started: Turn started",
                "tool Grep completed",
                "answer: Deletes are read here.",
                "tool Read completed",
                "child answer: a child's notes",
                "answer: They are applied per data file at scan time. The read path or the write path?",
                "turn_completed: Turn completed");
        List<AgentEventEnvelope> events = artifacts.events(WORKSPACE, id, OptionalLong.empty(), OptionalLong.of(0)).events();
        assertThat(events).extracting(AgentEventEnvelope::sequence).containsExactly(1L, 2L, 3L, 4L, 5L, 6L, 7L, 8L);
        assertThat(events).extracting(event -> event.taskId().toString()).containsOnly(id);
        assertThat(events).extracting(event -> event.turnId().orElseThrow()).containsOnly(events.getFirst().turnId().orElseThrow());
        assertThat(artifacts.events(WORKSPACE, id, OptionalLong.empty(), OptionalLong.of(5)).events()).extracting(AgentEventEnvelope::sequence).containsExactly(6L, 7L, 8L);
        SessionOptions first = fake.opened().getFirst().options();
        assertThat(first.access()).isEqualTo(Access.READ_ONLY);
        assertThat(first.workingDirectory()).isEqualTo(runtime.resolve("artifacts").resolve(WORKSPACE));
        assertThat(first.tools()).extracting(Tool::name, Tool::subagents)
                .containsExactly(tuple("artifact_offer", false), tuple("artifact_save", false));
        assertThat(prompts.getFirst()).contains("main at commit " + commit, "Teach me how Warehouse position deletes work").doesNotContain("Earlier in this conversation");
        assertThat(answered.offers()).isEmpty();

        agent.add(turn -> {
            turn.say("Then the read path it is.");
            assertThat(turn.call("artifact_offer", "{\"title\":\"Deletes on read\",\"covers\":\"How a scan skips deleted rows.\"}")).startsWith("Offered");
            return completed();
        });
        artifacts.send(WORKSPACE, id, "The read path, please");
        ArtifactView offered = waitUntilAnswered(id);
        ArtifactOffer offer = offered.offers().getFirst();
        // The offer belongs to the turn that made it, so it shows at the end of that turn.
        assertThat(offer).extracting(ArtifactOffer::title, ArtifactOffer::covers, ArtifactOffer::state, ArtifactOffer::turnId)
                .containsExactly("Deletes on read", "How a scan skips deleted rows.", ArtifactOffer.State.SHOWN, lastTurn(id));
        // The conversation goes on in the same session rather than starting over.
        assertThat(fake.opened().getLast().resumed().orElseThrow().id()).isEqualTo("1:session-1");

        agent.add(turn -> {
            assertThat(turn.call("artifact_save", "{\"title\":\"Deletes on read\",\"html\":" + quoted(PAGE_HTML) + "}")).startsWith("Saved page p1 version 1");
            turn.say("Here is the page.");
            return completed();
        });
        artifacts.answerOffer(WORKSPACE, id, offer.id(), true);
        ArtifactView made = waitUntilAnswered(id);
        assertThat(prompts.getLast()).contains(ArtifactService.MAKE_THE_PAGE);
        assertThat(made.offers()).extracting(ArtifactOffer::state).containsExactly(ArtifactOffer.State.ACCEPTED);
        assertThat(made.pages()).extracting(ArtifactPage::key, ArtifactPage::version, ArtifactPage::commit, ArtifactPage::turnId)
                .containsExactly(tuple("p1", 1, commit, Optional.of(lastTurn(id))));
        assertThat(made.artifact().title()).isEqualTo("Deletes on read");
        assertThat(transcript(id)).endsWith("user: Make the page.", "turn_started: Turn started", "answer: Here is the page.", "turn_completed: Turn completed");
        assertThat(artifacts.pageHtml(WORKSPACE, id, made.pages().getFirst().id())).contains(PAGE_HTML);

        agent.add(turn -> {
            assertThat(turn.call("artifact_save", "{\"title\":\"Deletes on read\",\"html\":" + quoted(PAGE_HTML) + ",\"page\":\"p1\"}")).startsWith("Saved page p1 version 2");
            assertThat(turn.call("artifact_save", "{\"title\":\"Nope\",\"html\":" + quoted(PAGE_HTML) + ",\"page\":\"p7\"}")).contains("there is no page p7");
            return completed();
        });
        artifacts.send(WORKSPACE, id, "Make the diagram simpler");
        ArtifactView changed = waitUntilAnswered(id);
        assertThat(changed.pages()).extracting(ArtifactPage::key, ArtifactPage::version).containsExactly(tuple("p1", 1), tuple("p1", 2));
        // Two versions of one page are one page in the list.
        assertThat(artifacts.list(WORKSPACE)).extracting(ArtifactRow::pages).containsExactly(1);
        // No reply event came, so the turn's final answer is the reply.
        assertThat(transcript(id)).endsWith("answer: Here is what I found.", "turn_completed: Turn completed");
    }

    @Test
    void asksWithATasksQuestionCardAndClosesAnOpenOneWithItsTurn()
    {
        CompletableFuture<Map<String, List<String>>> answered = new CompletableFuture<>();
        agent.add(turn -> {
            assertThat(turn.asksUser()).isTrue();
            // A read-only session grants nothing else, so any other request is refused at once.
            assertThat(turn.ask(command("rm -rf build")).kind()).isEqualTo(Decision.Kind.DENY);
            return turn.question(Duration.ofMinutes(1)).thenApply(answers -> {
                answered.complete(answers);
                return completed("Then the read path.");
            });
        });
        String id = artifacts.start(WORKSPACE, "Teach me position deletes").artifact().id();
        waitUntil(() -> !artifacts.view(WORKSPACE, id).questions().isEmpty());
        String question = artifacts.view(WORKSPACE, id).questions().getFirst().id().toString();

        // The question is the approval a task records for it, so the window draws the same card.
        AgentEventPayload.ApprovalRequested requested = (AgentEventPayload.ApprovalRequested) artifacts.events(WORKSPACE, id, OptionalLong.empty(), OptionalLong.of(0))
                .events().getLast().payload();
        assertThat(requested.approvalId()).isEqualTo(question);
        assertThat(requested.scope()).containsExactly("AskUserQuestion");
        assertThat(requested.detail()).isEqualTo(QUESTION_INPUT);
        assertThat(requested.actionable()).isTrue();

        artifacts.answerQuestion(WORKSPACE, id, question, true, ImmutableMap.of("Which path?", "Read path"));
        assertThat(answered.orTimeout(20, TimeUnit.SECONDS).join()).isEqualTo(ImmutableMap.of("Which path?", ImmutableList.of("Read path")));
        waitUntilAnswered(id);
        assertThat(transcript(id)).endsWith("approval_requested", "approval_resolved", "answer: Then the read path.", "turn_completed: Turn completed");
        assertThat(artifacts.view(WORKSPACE, id).questions()).isEmpty();
        assertThatThrownBy(() -> artifacts.answerQuestion(WORKSPACE, id, question, true, ImmutableMap.of())).isInstanceOf(IllegalArgumentException.class);

        agent.add(turn -> turn.question(Duration.ofMinutes(1)).thenApply(answers -> new TurnResult.Interrupted(Duration.ofSeconds(1))));
        artifacts.send(WORKSPACE, id, "And the write path?");
        waitUntil(() -> !artifacts.view(WORKSPACE, id).questions().isEmpty());
        artifacts.stop(WORKSPACE, id);
        waitUntilAnswered(id);
        // Stop ends the wait at once, and the open question is closed with its turn.
        List<AgentEventEnvelope> events = artifacts.events(WORKSPACE, id, OptionalLong.empty(), OptionalLong.of(0)).events();
        assertThat(events.get(events.size() - 2).payload()).isInstanceOfSatisfying(AgentEventPayload.ApprovalResolved.class,
                resolved -> assertThat(resolved.outcome()).isEqualTo(AgentEventPayload.ApprovalOutcome.CANCELLED));
        assertThat(transcript(id)).last().isEqualTo("interrupted: Stopped");
    }

    @Test
    void aQuestionNobodyAnswersExpiresAndStaysMissedUntilTheUserWritesAgain()
    {
        CompletableFuture<Map<String, List<String>>> decided = new CompletableFuture<>();
        agent.add(turn -> turn.question(Duration.ofMillis(50)).thenApply(answers -> {
            decided.complete(answers);
            return completed("Nobody answered, so I stop here.");
        }));
        String id = artifacts.start(WORKSPACE, "Teach me position deletes").artifact().id();
        ArtifactView ended = waitUntilAnswered(id);

        // The agent hears that nobody answered, and goes on.
        assertThat(decided.orTimeout(20, TimeUnit.SECONDS).join()).isEmpty();
        assertThat(transcript(id)).endsWith("approval_requested", "approval_resolved", "answer: Nobody answered, so I stop here.", "turn_completed: Turn completed");
        assertThat(artifacts.events(WORKSPACE, id, OptionalLong.empty(), OptionalLong.of(0)).events())
                .filteredOn(event -> event.payload() instanceof AgentEventPayload.ApprovalResolved)
                .singleElement().extracting(event -> ((AgentEventPayload.ApprovalResolved) event.payload()).outcome()).isEqualTo(AgentEventPayload.ApprovalOutcome.EXPIRED);
        assertThat(ended.artifact().missed()).hasValueSatisfying(missed -> {
            assertThat(missed.laneId()).isEqualTo(LANE.value());
            assertThat(missed.detail()).isEqualTo(QUESTION_INPUT);
        });
        assertThat(store.missed()).extracting(Artifact::id).containsExactly(id);

        artifacts.send(WORKSPACE, id, "Go on with the read path");
        waitUntilAnswered(id);
        assertThat(store.missed()).isEmpty();
    }

    @Test
    void keepsAnOpenQuestionAvailableOutsideTheLatestEventWindow()
    {
        agent.add(turn -> {
            CompletableFuture<Map<String, List<String>>> answer = turn.question(Duration.ofMinutes(1));
            for (int index = 0; index < 510; index++) {
                turn.step("Read", "Context " + index, Optional.empty());
            }
            return answer.thenApply(answers -> completed(""));
        });
        String id = artifacts.start(WORKSPACE, "Teach me position deletes").artifact().id();
        waitUntil(() -> artifacts.events(WORKSPACE, id, OptionalLong.empty(), OptionalLong.empty()).latestSequence() > 510);
        ArtifactView view = artifacts.view(WORKSPACE, id);
        assertThat(view.questions()).singleElement().satisfies(question -> {
            assertThat(question.taskId().toString()).isEqualTo(id);
            assertThat(question.providerRequest().detail()).isEqualTo(QUESTION_INPUT);
            assertThat(question.providerRequest().requestedPermissions()).containsExactly("AskUserQuestion");
            assertThat(artifacts.events(WORKSPACE, id, OptionalLong.empty(), OptionalLong.empty()).events())
                    .noneMatch(event -> event.payload() instanceof AgentEventPayload.ApprovalRequested);
            artifacts.answerQuestion(WORKSPACE, id, question.id().toString(), true, ImmutableMap.of("Which path?", "Read path"));
        });
        waitUntilAnswered(id);
        assertThat(artifacts.view(WORKSPACE, id).questions()).isEmpty();
    }

    @Test
    void aRestartClosesAQuestionItsTurnWasWaitingOn()
    {
        agent.add(turn -> turn.question(Duration.ofMinutes(1)).thenApply(answers -> completed("")));
        String id = artifacts.start(WORKSPACE, "Teach me position deletes").artifact().id();
        waitUntil(() -> !artifacts.view(WORKSPACE, id).questions().isEmpty());

        // Shifting starts again on the same store; the turn and its waiting question are gone.
        ArtifactService restarted = new ArtifactService(store, models, agents, new ArtifactCheckouts(repositories, builds, git, properties()), new ObjectMapper(),
                Clock.systemUTC(), executor);
        restarted.settleInterrupted();

        List<AgentEventEnvelope> events = restarted.events(WORKSPACE, id, OptionalLong.empty(), OptionalLong.of(0)).events();
        assertThat(events.get(events.size() - 2).payload()).isInstanceOfSatisfying(AgentEventPayload.ApprovalResolved.class,
                resolved -> assertThat(resolved.outcome()).isEqualTo(AgentEventPayload.ApprovalOutcome.CANCELLED));
        assertThat(transcript(id)).last().isEqualTo("interrupted: Stopped when Shifting closed");
        assertThat(restarted.view(WORKSPACE, id).artifact().working()).isFalse();
    }

    @Test
    void aLostConversationGoesOnFreshWithItsHistoryAndPages()
    {
        agent.add(turn -> {
            turn.call("artifact_save", "{\"title\":\"Deletes on read\",\"html\":" + quoted(PAGE_HTML) + "}");
            return completed();
        });
        String id = artifacts.start(WORKSPACE, "Make a page about position deletes").artifact().id();
        waitUntilAnswered(id);
        conversationLost.set(true);

        artifacts.send(WORKSPACE, id, "Add a quiz");
        waitUntilAnswered(id);

        assertThat(fake.opened().getLast().resumed()).isEmpty();
        assertThat(prompts.getLast()).contains("Earlier in this conversation", "[user] Make a page about position deletes", "[you] Here is what I found.",
                "Your page p1, version 1", "<page>\n" + PAGE_HTML + "\n</page>", "The user's message:\nAdd a quiz").doesNotContain("[user] Add a quiz");
        assertThat(transcript(id)).last().isEqualTo("turn_completed: Turn completed");
    }

    @Test
    void answersOneConversationAtATimeInAWorkspaceAndStopKeepsWhatWasSaid()
    {
        CompletableFuture<TurnResult> pending = new CompletableFuture<>();
        agent.add(turn -> {
            turn.say("Looking at the read path.");
            return pending;
        });
        String id = artifacts.start(WORKSPACE, "Teach me position deletes").artifact().id();
        waitUntil(() -> !turns.isEmpty());

        assertThatThrownBy(() -> artifacts.start(WORKSPACE, "Explain snapshots"))
                .isInstanceOf(AgentConflictException.class).hasMessageContaining("Wait for “Teach me position deletes” to finish");

        artifacts.stop(WORKSPACE, id);
        // A stop that comes before the runtime holds the turn interrupts it once it does, on the worker's thread.
        waitUntil(() -> fake.interrupts() == 1);
        pending.complete(new TurnResult.Interrupted(Duration.ofSeconds(1)));
        waitUntilAnswered(id);

        // A stopped turn ends as a task's interrupted turn does.
        assertThat(transcript(id)).endsWith("answer: Looking at the read path.", "interrupted: Stopped");
        waitUntilAnswered(artifacts.start(WORKSPACE, "Explain snapshots").artifact().id());
    }

    @Test
    void aFailedTurnSaysWhyAndAnOfferCanWait()
    {
        agent.add(turn -> {
            turn.call("artifact_offer", "{\"title\":\"Deletes on read\",\"covers\":\"How a scan skips deleted rows.\"}");
            // The provider stopped the turn itself.
            return CompletableFuture.completedFuture(new TurnResult.Failed(TurnResult.Failure.PROVIDER_ERROR, "Claude turn timed out", false, Duration.ofMinutes(20)));
        });
        String id = artifacts.start(WORKSPACE, "Teach me position deletes").artifact().id();
        ArtifactView failed = waitUntilAnswered(id);
        assertThat(transcript(id)).endsWith("error: Claude turn timed out", "turn_completed: Turn failed: Claude turn timed out");

        ArtifactOffer offer = failed.offers().getFirst();
        ArtifactView dismissed = artifacts.answerOffer(WORKSPACE, id, offer.id(), false);
        assertThat(dismissed.offers()).extracting(ArtifactOffer::state).containsExactly(ArtifactOffer.State.DISMISSED);
        assertThatThrownBy(() -> artifacts.answerOffer(WORKSPACE, id, offer.id(), true)).isInstanceOf(IllegalArgumentException.class);
        assertThat(dismissed.artifact().working()).isFalse();
    }

    @Test
    void savesABriefAsTheNextVersionOfItsWorksPageFromTheTaskToItsPullRequest()
    {
        String html = "<!doctype html><html><head><link rel=\"stylesheet\" href=\"theme.css\"></head><body><main><h1>Uploads <em>retry</em> &amp; back off</h1></main></body></html>";
        ArtifactBrief first = new ArtifactBrief(Optional.of("task-1"), Optional.empty(), OptionalInt.empty(), Optional.empty());
        ArtifactBrief pullRequest = new ArtifactBrief(Optional.empty(), Optional.of("owner/repo"), OptionalInt.of(128), Optional.empty());
        assertThat(artifacts.brief(WORKSPACE, first)).isEmpty();
        assertThat(ArtifactService.pageTitle(html)).contains("Uploads retry & back off");
        assertThat(ArtifactService.pageTitle("<p>no heading</p>")).isEmpty();

        ArtifactView saved = artifacts.saveBrief(WORKSPACE, "Uploads retry", html, "3f2a91c", first);

        assertThat(saved.artifact().brief()).contains(first);
        assertThat(saved.pages()).singleElement().satisfies(page -> {
            assertThat(page.key()).isEqualTo("p1");
            assertThat(page.version()).isEqualTo(1);
            assertThat(page.commit()).isEqualTo("3f2a91c");
            assertThat(page.turnId()).isEmpty();
        });

        assertThat(artifacts.brief(WORKSPACE, pullRequest)).isEmpty();

        // Once the task has a pull request, writing again keeps one conversation: the page's next version, named and judged by the newest.
        ArtifactBrief judged = new ArtifactBrief(Optional.of("task-1"), Optional.of("Owner/Repo"), OptionalInt.of(128), Optional.of(ArtifactBrief.Verdict.NOT_GOOD));
        ArtifactView again = artifacts.saveBrief(WORKSPACE, "Uploads retry three times", html, "9ab01cd", judged);

        assertThat(again.artifact().id()).isEqualTo(saved.artifact().id());
        assertThat(again.artifact().title()).isEqualTo("Uploads retry three times");
        assertThat(again.pages()).extracting(ArtifactPage::version, ArtifactPage::commit).containsExactly(tuple(1, "3f2a91c"), tuple(2, "9ab01cd"));
        assertThat(artifacts.brief(WORKSPACE, pullRequest)).hasValueSatisfying(found -> assertThat(found.brief()).contains(judged));
        assertThat(artifacts.brief(WORKSPACE, first)).hasValueSatisfying(found -> assertThat(found.brief()).contains(judged));

        // A write that names the pull request alone still lands there, and the conversation keeps its task.
        ArtifactView third = artifacts.saveBrief(WORKSPACE, "Uploads retry three times", html, "9ab01cd", pullRequest);

        assertThat(third.artifact().id()).isEqualTo(saved.artifact().id());
        assertThat(third.artifact().brief()).contains(new ArtifactBrief(Optional.of("task-1"), Optional.of("owner/repo"), OptionalInt.of(128), Optional.empty()));
        assertThat(third.pages()).extracting(ArtifactPage::version).containsExactly(1, 2, 3);
        assertThat(artifacts.brief(WORKSPACE, new ArtifactBrief(Optional.empty(), Optional.of("owner/repo"), OptionalInt.of(129), Optional.empty()))).isEmpty();
        assertThat(artifacts.brief(WORKSPACE, new ArtifactBrief(Optional.of("task-2"), Optional.empty(), OptionalInt.empty(), Optional.empty()))).isEmpty();
        assertThatThrownBy(() -> artifacts.saveBrief(WORKSPACE, "Uploads retry", "<p>no theme</p>", "3f2a91c", first)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void savesAStoryDraftedWithoutATurnAndHidesOneDiscarded()
    {
        Story story = new Story("change:owner/repo#41", Story.Kind.CHANGE, ImmutableList.of(new Story.Item("owner/repo#41", "Push down LIKE predicates")),
                Story.State.DRAFT);
        String html = "<!doctype html><html><head><link rel=\"stylesheet\" href=\"theme.css\"></head><body><main><h1>Pushdown</h1></main></body></html>";

        ArtifactView saved = artifacts.saveStory(WORKSPACE, "Pushdown", html, "0".repeat(40), story);

        String id = saved.artifact().id();
        assertThat(saved.artifact().story()).contains(story);
        assertThat(saved.pages()).singleElement().satisfies(page -> {
            assertThat(page.key()).isEqualTo("p1");
            assertThat(page.title()).isEqualTo("Pushdown");
            assertThat(page.turnId()).isEmpty();
        });
        assertThat(artifacts.pageHtml(WORKSPACE, id, saved.pages().getFirst().id())).contains(html);
        // A page that breaks the rules an agent's page follows is refused too.
        assertThatThrownBy(() -> artifacts.saveStory(WORKSPACE, "Pushdown", "<p>no theme</p>", "0".repeat(40), story)).isInstanceOf(IllegalArgumentException.class);
        assertThat(artifacts.decideStory(WORKSPACE, id, true).artifact().story().map(Story::state)).contains(Story.State.KEPT);
        assertThat(artifacts.list(WORKSPACE)).extracting(row -> row.artifact().id()).contains(id);
        artifacts.decideStory(WORKSPACE, id, false);
        assertThat(artifacts.list(WORKSPACE)).extracting(row -> row.artifact().id()).doesNotContain(id);
    }

    @Test
    void startupEndsTurnsARestartCutShortAndDeletionRemovesConversationsAndCheckout()
    {
        String id = artifacts.start(WORKSPACE, "Teach me position deletes").artifact().id();
        ArtifactView answered = waitUntilAnswered(id);
        String turn = lastTurn(id);
        // As if Shifting closed while the turn was still answering.
        store.save(answered.artifact().working(true, Instant.now()));
        // Conversation ids are UUIDs, as a task's are, since its events carry it as their task id.
        String cut = UUID.randomUUID().toString();
        store.save(Artifact.started(cut, WORKSPACE, "Explain snapshots", Instant.now()).working(true, Instant.now()));

        artifacts.settleInterrupted();
        assertThat(artifacts.view(WORKSPACE, id).artifact().working()).isFalse();
        assertThat(transcript(id)).last().isEqualTo("interrupted: Stopped when Shifting closed");
        assertThat(lastTurn(id)).isEqualTo(turn);
        assertThat(artifacts.view(WORKSPACE, cut).artifact().working()).isFalse();
        assertThat(transcript(cut)).containsExactly("interrupted: Stopped when Shifting closed");

        artifacts.deleteWorkspaceData(WORKSPACE);
        assertThat(artifacts.list(WORKSPACE)).isEmpty();
        assertThat(runtime.resolve("artifacts").resolve(WORKSPACE)).doesNotExist();
    }

    /** The conversation's events as short lines, in order: what its transcript shows. */
    private List<String> transcript(String id)
    {
        return artifacts.events(WORKSPACE, id, OptionalLong.empty(), OptionalLong.of(0)).events().stream()
                .map(event -> (event.source().parentProviderThreadId().isPresent() ? "child " : "") + switch (event.payload()) {
                    case AgentEventPayload.UserMessage message -> "user: " + message.text();
                    case AgentEventPayload.AssistantMessage message -> message.messageKind().name().toLowerCase(Locale.ROOT) + ": " + message.text();
                    case AgentEventPayload.ToolActivity tool -> "tool " + tool.name() + " " + tool.state().name().toLowerCase(Locale.ROOT);
                    case AgentEventPayload.Lifecycle lifecycle -> lifecycle.phase().name().toLowerCase(Locale.ROOT) + ": " + lifecycle.message();
                    case AgentEventPayload.Error error -> "error: " + error.message();
                    default -> event.type().name().toLowerCase(Locale.ROOT);
                })
                .collect(toImmutableList());
    }

    private AgentProperties properties()
    {
        return new AgentProperties(runtime, Duration.ZERO, "", "codex", temporaryDirectory.resolve("codex-home"), "claude", temporaryDirectory.resolve("claude-home"));
    }

    private static Approval command(String command)
    {
        return new Approval.Command(Source.root(), "Allow Claude Bash", ImmutableSet.of(Decision.Kind.ALLOW_ONCE, Decision.Kind.DENY), command, Path.of("."), false,
                ImmutableList.of());
    }

    private String lastTurn(String id)
    {
        return artifacts.events(WORKSPACE, id, OptionalLong.empty(), OptionalLong.of(0)).events().getLast().turnId().orElseThrow().toString();
    }

    private static CompletableFuture<TurnResult> completed()
    {
        return CompletableFuture.completedFuture(completed("Here is what I found."));
    }

    private static TurnResult completed(String answer)
    {
        return new TurnResult.Completed(answer, new Usage(0, 0, 0, Optional.empty()), Duration.ofSeconds(1));
    }

    private static String quoted(String text)
    {
        try {
            return new ObjectMapper().writeValueAsString(text);
        }
        catch (Exception failure) {
            throw new IllegalStateException(failure);
        }
    }

    private ArtifactView waitUntilAnswered(String id)
    {
        waitUntil(() -> !artifacts.view(WORKSPACE, id).artifact().working());
        return artifacts.view(WORKSPACE, id);
    }

    private static void waitUntil(BooleanSupplier condition)
    {
        long deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError("Timed out");
            }
            Thread.onSpinWait();
        }
    }

    private void run(Path directory, String... arguments)
    {
        assertThat(git.run(directory, arguments).successful()).as(String.join(" ", arguments)).isTrue();
    }
}
