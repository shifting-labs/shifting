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
package io.github.shiftinglabs.shifting.app.context;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jdk8.Jdk8Module;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.Lists;
import io.github.shiftinglabs.shifting.agent.core.AgentEventEnvelope;
import io.github.shiftinglabs.shifting.agent.core.AgentEventPayload;
import io.github.shiftinglabs.shifting.agent.core.AgentEventSource;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskDefaults;
import io.github.shiftinglabs.shifting.agent.core.EventId;
import io.github.shiftinglabs.shifting.agent.core.RepositoryIdentity;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TaskState;
import io.github.shiftinglabs.shifting.agent.core.TaskWorktree;
import io.github.shiftinglabs.shifting.agent.core.TitleSource;
import io.github.shiftinglabs.shifting.agent.core.TurnId;
import io.github.shiftinglabs.shifting.agent.core.WorktreeService;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.agent.core.store.TaskLogStore;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.AgentPermissionPolicy;
import io.github.shiftinglabs.shifting.app.context.ContextSpecCheck.Candidate;
import io.github.shiftinglabs.shifting.app.context.ContextSpecCheck.Duplicate;
import io.github.shiftinglabs.shifting.app.context.ContextSpecCheck.Predicted;
import io.github.shiftinglabs.shifting.app.context.ContextSpecCheck.Status;
import io.github.shiftinglabs.shifting.app.git.command.GitCommandRunner;
import io.github.shiftinglabs.shifting.app.memory.InMemoryMemoryStore;
import io.github.shiftinglabs.shifting.app.memory.MemoryService;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubRepoClient;
import io.github.shiftinglabs.shifting.app.service.InMemoryAppSettingsStore;
import io.github.shiftinglabs.shifting.app.service.credentials.CredentialService;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceRepositoryContext;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceRepositoryService;
import io.github.shiftinglabs.shifting.core.domain.RepoRef;
import io.github.shiftinglabs.shifting.core.memory.Memory;
import io.github.shiftinglabs.shifting.core.memory.MemorySource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.function.Predicate;

import static io.github.shiftinglabs.shifting.agent.core.AgentTaskFixtures.created;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TestContextSpecCheckService
{
    private static final String WORKSPACE = "workspace";
    private static final TaskId TASK = TaskId.valueOf("11111111-1111-4111-8111-111111111111");
    private static final TurnId TURN = TurnId.random();
    private static final String SHA = "a".repeat(40);
    private static final RepoRef REPO = RepoRef.of("owner", "repository");
    private static final String SPEC = "https://github.com/other/project/blob/master/PROTOCOL.md";
    private static final String GUIDE = "https://docs.example.com/latest/batch.html";
    private static final String TEST = "plugin/storage/src/test/java/TestCheckpointKeys.java";
    private static final String COMMAND = "./mvnw -pl plugin/storage test -Dtest=TestCheckpointKeys";
    private static final Instant NOW = Instant.parse("2026-10-01T00:00:00Z");

    @TempDir
    Path worktree;
    private final ObjectMapper mapper = new ObjectMapper().registerModule(new Jdk8Module()).registerModule(new JavaTimeModule());
    private final ContextSpecCheckStore store = new ContextSpecCheckStore(new InMemoryAppSettingsStore(), mapper);
    private final ContextBuildService builds = mock(ContextBuildService.class);
    private final ContextBuildStore buildStore = mock(ContextBuildStore.class);
    private final WorkspaceRepositoryService workspaces = mock(WorkspaceRepositoryService.class);
    private final GitCommandRunner git = mock(GitCommandRunner.class);
    private final AgentTaskStore tasks = mock(AgentTaskStore.class);
    private final TaskLogStore logs = mock(TaskLogStore.class);
    private final WorktreeService worktrees = mock(WorktreeService.class);
    private final List<AgentEventEnvelope> events = new ArrayList<>();
    private final InMemoryMemoryStore memoryStore = new InMemoryMemoryStore();
    private final MemoryService memories = new MemoryService(memoryStore, new InMemoryAppSettingsStore(), mapper, Clock.fixed(NOW, ZoneOffset.UTC));
    private final ConfirmedFindingWorkItems localWork = mock(ConfirmedFindingWorkItems.class);
    private final ContextSpecCheckService service = new ContextSpecCheckService(workspaces, git, store, builds, buildStore, mock(GitHubRepoClient.class),
            mock(CredentialService.class), tasks, logs, worktrees, memories, Clock.fixed(NOW, ZoneOffset.UTC), specWorkItems());

    private ObjectProvider<ConfirmedFindingWorkItems> specWorkItems()
    {
        DefaultListableBeanFactory factory = new DefaultListableBeanFactory();
        factory.registerSingleton("specWorkItems", localWork);
        return factory.getBeanProvider(ConfirmedFindingWorkItems.class);
    }

    @BeforeEach
    void setUp()
    {
        when(logs.findLatest(eq(TASK), any(), anyInt())).thenAnswer(call -> {
            Predicate<AgentEventEnvelope> matches = call.getArgument(1);
            return Lists.reverse(events).stream().filter(matches).findFirst();
        });
        TaskWorktree tree = new TaskWorktree(TASK, WORKSPACE, new RepositoryIdentity("owner", "repository"), Path.of("/tmp/shifting-context", TASK.toString()),
                "shifting/task/" + TASK, SHA);
        when(tasks.find(TASK)).thenReturn(Optional.of(created(TASK, false, "Check owner/repository", TitleSource.USER, AgentLaneId.CODEX_CLI, tree,
                AgentTaskDefaults.forPermission(AgentPermissionPolicy.AUTO), NOW)));
        when(worktrees.ownedCheckout(tree)).thenReturn(worktree);
    }

    @Test
    void aCheckStartsFromADirectoryOnTheMonitoredBranchHeadAndKeepsItsEarlierFindings()
    {
        Path repository = Path.of("/tmp/shifting-repository");
        when(workspaces.requireReadyRepository(WORKSPACE)).thenReturn(new WorkspaceRepositoryContext(WORKSPACE, repository, 1, REPO, OptionalLong.empty(), REPO,
                "origin", "origin", "main", ImmutableList.of()));
        when(builds.baseline(WORKSPACE)).thenReturn(Optional.of(new ContextBaseline("main", SHA)));
        when(git.run(repository, "cat-file", "-t", SHA + ":plugin/storage")).thenReturn(new GitCommandRunner.Result(0, "tree\n", false));
        when(git.run(repository, "cat-file", "-t", SHA + ":plugin/missing")).thenReturn(new GitCommandRunner.Result(128, "", false));
        when(git.runLocalBoundedStdout(eq(repository), any(), anyInt(), any()))
                .thenReturn(new GitCommandRunner.Result(0, SPEC + "#checkpoints\n" + SPEC + "#checkpoints\n", false));
        store.save(WORKSPACE, Optional.empty(), check(ContextSpecCheck.State.DONE, ImmutableList.of(candidate("c1", 3, Status.CONFIRMED),
                candidate("c2", 2, Status.NOT_REPRODUCED))));
        when(builds.check(eq(WORKSPACE), any(), any(), any())).thenReturn(new ContextBuildView(1, false, Optional.empty()));

        assertThat(service.sources(WORKSPACE, "plugin/storage/")).extracting(ContextSpecSource::url, ContextSpecSource::links).containsExactly(tuple(SPEC, 2));
        assertThatThrownBy(() -> service.sources(WORKSPACE, "plugin/missing/")).hasMessageContaining("plugin/missing/ is not a directory on main");

        ContextSpecCheckService.Started started = service.start(WORKSPACE,
                new ContextSpecCheckService.StartRequest("start-key", 0, "plugin/storage/", ImmutableList.of(SPEC), 3));

        assertThat(started.check().directory()).isEqualTo("plugin/storage/");
        assertThat(started.check().state()).isEqualTo(ContextSpecCheck.State.CHECKING);
        assertThat(started.check().candidates()).extracting(Candidate::id).containsExactly("c1");
        assertThat(store.find(WORKSPACE)).hasSize(1);
        verify(builds).check(eq(WORKSPACE), argThat(request -> request.requestKey().equals("start-key") && request.expectedBuildSequence() == 0), eq(SHA),
                argThat(check -> check.directory().equals("plugin/storage/") && check.reproduction().isEmpty()
                        && check.brief().contains("Directory: plugin/storage/")));
    }

    @Test
    void candidatesAreTypedByTheirPredictionAndAnOpenReportIsLinkedInsteadOfReproduced()
    {
        store.save(WORKSPACE, Optional.empty(), check(ContextSpecCheck.State.CHECKING, ImmutableList.of()));

        ContextSpecCheckService.Saved saved = service.saveCandidates(build(Optional.empty()), ImmutableList.of(
                found(Predicted.SKIPS_SHOULD, "Checkpoint omits the recommended stats", 1, Optional.of(100)),
                found(Predicted.DIVERGES, "Checkpoints key removes by path only", 3, Optional.empty()),
                found(Predicted.REFUSES, "Writes to catalog-managed tables are refused", 2, Optional.of(31252))),
                Optional.of(ImmutableList.of(SPEC)), ImmutableList.of("Deletion Vectors"), ImmutableList.of("Column Mapping"), this::searched);

        assertThat(saved.saved()).containsExactly("c1", "c2", "c3");
        assertThat(saved.pending()).isEqualTo(2);
        assertThat(saved.alreadyReported()).isEqualTo(1);
        ContextSpecCheck check = current();
        assertThat(check.candidates()).extracting(Candidate::type).containsExactly(ContextSpecCheck.Type.IMPROVEMENT, ContextSpecCheck.Type.BUG,
                ContextSpecCheck.Type.FEATURE_REQUEST);
        assertThat(check.candidates()).extracting(Candidate::status).containsExactly(Status.PENDING, Status.PENDING, Status.ALREADY_REPORTED);
        assertThat(check.candidate("c1").duplicate()).map(Duplicate::number).contains(100);
        assertThat(check.checkedAgainst()).containsExactly(SPEC);
        assertThat(check.covered()).containsExactly("Deletion Vectors");
        assertThat(check.next()).containsExactly("Column Mapping");
        assertThat(check.nextToReproduce()).map(Candidate::id).contains("c2");

        ContextSpecCheckService.Saved again = service.saveCandidates(build(Optional.empty()),
                ImmutableList.of(found(Predicted.DIVERGES, "checkpoints key removes by path only", 3, Optional.empty())), Optional.empty(), ImmutableList.of(),
                ImmutableList.of(), this::searched);
        assertThat(again.saved()).isEmpty();
        assertThat(again.skipped()).hasSize(1);
        assertThat(current().covered()).containsExactly("Deletion Vectors");
        assertThat(current().checkedAgainst()).containsExactly(SPEC);

        assertThat(memories.list(WORKSPACE)).singleElement().satisfies(memory -> {
            assertThat(memory.kind()).isEqualTo(Memory.Kind.SPEC);
            assertThat(memory.text()).isEqualTo("Implements the specification at " + SPEC + ".");
            assertThat(memory.scope()).containsExactly(current().directory());
            assertThat(memory.sources()).extracting(MemorySource::url).containsExactly(Optional.of(SPEC));
            assertThat(memory.origin().taskId()).contains(TASK.toString());
        });
        service.saveCandidates(build(Optional.empty()), ImmutableList.of(), Optional.of(ImmutableList.of(SPEC)), ImmutableList.of(), ImmutableList.of(), this::searched);
        assertThat(memories.list(WORKSPACE)).hasSize(1);
    }

    @Test
    void candidatesCiteTheCheckedSpecsTheDirectorysCodeAndOnlyReportsTheTurnFound()
    {
        store.save(WORKSPACE, Optional.empty(), check(ContextSpecCheck.State.CHECKING, ImmutableList.of()));
        ContextBuild build = build(Optional.empty());

        assertThatThrownBy(() -> service.saveCandidates(build, ImmutableList.of(new ContextSpecCheckService.Found(Predicted.DIVERGES, "Other spec", "MUST x",
                "https://docs.example.com/spec/#manifests", ImmutableList.of("plugin/storage/src/Writer.java:1-2"), "why", 2, Optional.empty())),
                Optional.empty(), ImmutableList.of(), ImmutableList.of(), this::searched))
                .hasMessageContaining("is not a spec of this check");
        assertThatThrownBy(() -> service.saveCandidates(build, ImmutableList.of(new ContextSpecCheckService.Found(Predicted.DIVERGES, "Elsewhere", "MUST x",
                SPEC + "#checkpoints", ImmutableList.of("core/main/src/Planner.java:1-2"), "why", 2, Optional.empty())),
                Optional.empty(), ImmutableList.of(), ImmutableList.of(), this::searched))
                .hasMessageContaining("cite at least one location in plugin/storage/");
        assertThatThrownBy(() -> service.saveCandidates(build, ImmutableList.of(new ContextSpecCheckService.Found(Predicted.DIVERGES, "No lines", "MUST x",
                SPEC + "#checkpoints", ImmutableList.of("plugin/storage/src/Writer.java"), "why", 2, Optional.empty())),
                Optional.empty(), ImmutableList.of(), ImmutableList.of(), this::searched))
                .hasMessageContaining("path:start-end");
        assertThatThrownBy(() -> service.saveCandidates(build, ImmutableList.of(found(Predicted.DIVERGES, "Unknown report", 2, Optional.of(7))),
                Optional.empty(), ImmutableList.of(), ImmutableList.of(), this::searched))
                .hasMessageContaining("#7 was not returned by this turn's report search");
        assertThatThrownBy(() -> service.saveCandidates(build, ImmutableList.of(), Optional.of(ImmutableList.of("https://docs.example.com/spec/")),
                ImmutableList.of(), ImmutableList.of(), this::searched))
                .hasMessageContaining("specs: https://docs.example.com/spec/ is not a page of this check");
        assertThat(current().candidates()).isEmpty();
    }

    @Test
    void aCheckMayProposeAtMostTwoSpecificationsTheCodeDoesNotLinkOnceItReadThem()
    {
        String tableFormat = "https://docs.example.com/spec/";
        String fileFormat = "https://formats.example.com/docs/file-format/";
        String schemaFormat = "https://schemas.example.com/docs/1.11.1/specification/";
        store.save(WORKSPACE, Optional.empty(), check(ContextSpecCheck.State.CHECKING, ImmutableList.of()));
        ContextBuild read = build(Optional.empty(), new ContextBuild.Capture(ImmutableMap.of("page:" + tableFormat, "capture-1", "page:" + fileFormat, "capture-2",
                "page:" + schemaFormat, "capture-3"), ImmutableList.of(), ImmutableList.of()));

        assertThatThrownBy(() -> service.saveCandidates(read, ImmutableList.of(), Optional.of(ImmutableList.of(SPEC, tableFormat, fileFormat, schemaFormat)), ImmutableList.of(),
                ImmutableList.of(), this::searched)).hasMessage("specs: propose at most 2 specifications the code doesn't link");
        service.saveCandidates(read, ImmutableList.of(), Optional.of(ImmutableList.of(SPEC, tableFormat, fileFormat)), ImmutableList.of(), ImmutableList.of(), this::searched);
        assertThat(current().checkedAgainst()).containsExactly(SPEC, tableFormat, fileFormat);
        // A directory whose code links no page still starts a check, which proposes the specification.
        assertThat(new ContextSpecCheckService.StartRequest("key", 0, "plugin/catalog/", ImmutableList.of(), 3).specs()).isEmpty();
    }

    @Test
    void aCheckReproducesNoMoreCandidatesThanTheUserAllowed()
    {
        ContextSpecCheck limited = new ContextSpecCheck("check-1", "plugin/storage/", SHA, "check-request", ImmutableList.of(SPEC), ImmutableList.of(),
                ImmutableList.of(), ContextSpecCheck.State.CHECKING, ImmutableList.of(candidate("c1", 3, Status.PENDING), candidate("c2", 2, Status.PENDING)),
                ImmutableList.of(), ImmutableList.of(), 0, 1, Optional.empty(), NOW, Optional.empty());

        ContextSpecCheck reproducing = limited.reproducing(limited.nextToReproduce().orElseThrow());
        assertThat(reproducing.candidate("c1").status()).isEqualTo(Status.REPRODUCING);
        assertThat(reproducing.nextToReproduce()).isEmpty();
        assertThat(reproducing.ended(ContextSpecCheck.State.DONE, Optional.empty(), NOW).candidate("c2").reason())
                .contains("Not reached: this check reproduces at most 1 candidate, most severe first");
        assertThatThrownBy(() -> new ContextSpecCheckService.StartRequest("key", 0, "plugin/storage/", ImmutableList.of(SPEC), 9))
                .hasMessage("A check reproduces 1 to 8 candidates");
    }

    @Test
    void aConfirmedGapNeedsAFailingRunOfItsTestInThisTurnAndDraftsTheIssueFromIt()
            throws Exception
    {
        reproducing();
        Files.createDirectories(worktree.resolve(TEST).getParent());
        Files.writeString(worktree.resolve(TEST), "class TestCheckpointKeys { @Test void keysByDeletionVector() {} }\n");
        ContextBuild build = build(Optional.of(new ContextBuild.Reproduction("c1", "Checkpoints key removes by path only")));
        ran(TurnId.random(), "/bin/zsh -lc '" + COMMAND + "'", 1, "from another turn");
        ran(TURN, "/bin/zsh -lc '" + COMMAND + "'", 0, "BUILD SUCCESS");

        assertThatThrownBy(() -> service.saveResult(build, TURN, confirmed(COMMAND, ImmutableList.of())))
                .hasMessageContaining("The test passed (exit 0)");
        assertThatThrownBy(() -> service.saveResult(build, TURN, confirmed(COMMAND + " | tail -50", ImmutableList.of())))
                .hasMessageContaining("run the test as one command");
        assertThatThrownBy(() -> service.saveResult(build, TURN, confirmed("./mvnw -pl plugin/storage test", ImmutableList.of())))
                .hasMessageContaining("does not name the test");
        ran(TURN, COMMAND, 1, "[ERROR] COMPILATION ERROR : cannot find symbol");
        assertThatThrownBy(() -> service.saveResult(build, TURN, confirmed(COMMAND, ImmutableList.of())))
                .hasMessageContaining("failed before the test ran");
        ran(TURN, COMMAND, 1, "[ERROR] Failures:\n[ERROR]   TestCheckpointKeys.keysByDeletionVector expected: 2 but was: 1\nBUILD FAILURE");
        assertThatThrownBy(() -> service.saveResult(build, TURN, confirmed(COMMAND, ImmutableList.of("performance"))))
                .hasMessageContaining("[performance] are not labels of this repository");
        assertThat(current().candidate("c1").status()).isEqualTo(Status.REPRODUCING);

        Candidate settled = service.saveResult(build, TURN, confirmed(COMMAND, ImmutableList.of("table-format")));

        assertThat(settled.status()).isEqualTo(Status.CONFIRMED);
        verify(localWork).record(WORKSPACE, "plugin/storage/", settled);
        assertThat(settled.test().orElseThrow().exitCode()).isEqualTo(1);
        assertThat(settled.test().orElseThrow().command()).isEqualTo(COMMAND);
        assertThat(settled.test().orElseThrow().source()).contains("keysByDeletionVector");
        ContextSpecCheck.Draft draft = settled.draft().orElseThrow();
        assertThat(draft.title()).isEqualTo("Checkpoints key removes by path only");
        assertThat(draft.labels()).containsExactly("table-format");
        assertThat(draft.body())
                .startsWith("A checkpoint keeps one of two removes.")
                .contains("> The checkpoint MUST contain the remove actions keyed by path and deletion vector.")
                .contains(SPEC + "#checkpoints")
                .contains("- [`plugin/storage/src/Writer.java:10-20`](https://github.com/owner/repository/blob/" + SHA
                        + "/plugin/storage/src/Writer.java#L10-L20)")
                .contains("### Impact\n\nReaders see a deleted row again.")
                .contains("```java\nclass TestCheckpointKeys")
                .contains("`" + COMMAND + "` exits with 1:")
                .contains("expected: 2 but was: 1")
                .contains("### Proposed fix\n\nKey removes by path and deletion vector.");
        assertThat(current().candidate("c1")).isEqualTo(settled);
        assertThatThrownBy(() -> service.saveResult(build, TURN, confirmed(COMMAND, ImmutableList.of())))
                .hasMessageContaining("already has its result");
    }

    @Test
    void aRefutedRuleNeedsAPassingRun()
            throws Exception
    {
        reproducing();
        Files.createDirectories(worktree.resolve(TEST).getParent());
        Files.writeString(worktree.resolve(TEST), "class TestCheckpointKeys {}\n");
        ContextBuild build = build(Optional.of(new ContextBuild.Reproduction("c1", "Checkpoints key removes by path only")));
        ran(TURN, COMMAND, 1, "Tests run: 1, Failures: 1");

        assertThatThrownBy(() -> service.saveResult(build, TURN, refuted()))
                .hasMessageContaining("The test failed (exit 1)");

        ran(TURN, COMMAND, 0, "Tests run: 1, Failures: 0\nBUILD SUCCESS");
        Candidate settled = service.saveResult(build, TURN, refuted());

        assertThat(settled.status()).isEqualTo(Status.REFUTED);
        assertThat(settled.draft()).isEmpty();
    }

    @Test
    void neverReadsATestBehindADirectoryLinkedOutOfTheWorktree(@TempDir Path outside)
            throws Exception
    {
        reproducing();
        Files.writeString(outside.resolve("TestCheckpointKeys.java"), "oauth_token: gho_secret\n");
        Path tests = worktree.resolve(TEST).getParent();
        Files.createDirectories(tests.getParent());
        Files.createSymbolicLink(tests, outside);
        ContextBuild build = build(Optional.of(new ContextBuild.Reproduction("c1", "Checkpoints key removes by path only")));
        ran(TURN, COMMAND, 0, "Tests run: 1, Failures: 0\nBUILD SUCCESS");

        assertThatThrownBy(() -> service.saveResult(build, TURN, refuted()))
                .hasMessageContaining("is not a file in the worktree");
        assertThat(current().candidate("c1").status()).isEqualTo(Status.REPRODUCING);
    }

    @Test
    void aNotReproducedCandidateNeedsOnlyItsReason()
    {
        reproducing();

        Candidate settled = service.saveResult(build(Optional.of(new ContextBuild.Reproduction("c1", "Checkpoints key removes by path only"))), TURN,
                new ContextSpecCheckService.Result(Status.NOT_REPRODUCED, "Needs a database container", Optional.empty(), Optional.empty(),
                        Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), ImmutableList.of()));

        assertThat(settled.status()).isEqualTo(Status.NOT_REPRODUCED);
        assertThat(settled.reason()).contains("Needs a database container");
        assertThat(settled.test()).isEmpty();
    }

    @Test
    void theCheckReproducesTheMostSevereCandidateNextAndEndsWhenNoneIsLeft()
    {
        store.save(WORKSPACE, Optional.empty(), check(ContextSpecCheck.State.CHECKING, ImmutableList.of(
                candidate("c1", 1, Status.PENDING), candidate("c2", 3, Status.PENDING), candidate("c3", 3, Status.ALREADY_REPORTED))));
        turnEnded(build(Optional.empty()), ContextBuildService.Outcome.SAVED);

        service.continueCheck(WORKSPACE);

        verify(builds).check(eq(WORKSPACE), argThat(request -> request.requestKey().equals("check-request:1") && request.expectedBuildSequence() == 1), eq(SHA),
                argThat(check -> check.reproduction().map(ContextBuild.Reproduction::candidateId).equals(Optional.of("c2")) && check.directory().equals("plugin/storage/")
                        && check.brief().contains("Rule: \"The checkpoint MUST contain")));
        assertThat(current().state()).isEqualTo(ContextSpecCheck.State.REPRODUCING);
        assertThat(current().candidate("c2").status()).isEqualTo(Status.REPRODUCING);
        assertThat(current().reproductions()).isEqualTo(1);

        // The reproduction turn ended without reporting: its candidate is not reproduced and the check moves on.
        turnEnded(build(Optional.of(new ContextBuild.Reproduction("c2", "Gap c2"))), ContextBuildService.Outcome.FAILED);
        service.continueCheck(WORKSPACE);

        assertThat(current().candidate("c2").status()).isEqualTo(Status.NOT_REPRODUCED);
        assertThat(current().candidate("c2").reason().orElseThrow()).startsWith("The reproduction turn ended without a result");
        assertThat(current().candidate("c1").status()).isEqualTo(Status.REPRODUCING);

        ContextSpecCheck reproduced = current();
        store.save(WORKSPACE, Optional.of(reproduced), reproduced.withCandidate(reproduced.candidate("c1").withResult(Status.REFUTED, Optional.empty(),
                Optional.of("Follows the rule"), Optional.empty())));
        turnEnded(build(Optional.of(new ContextBuild.Reproduction("c1", "Gap c1"))), ContextBuildService.Outcome.SAVED);
        service.continueCheck(WORKSPACE);

        assertThat(current().state()).isEqualTo(ContextSpecCheck.State.DONE);
        assertThat(current().endedAt()).contains(NOW);
        assertThat(current().candidate("c3").status()).isEqualTo(Status.ALREADY_REPORTED);
    }

    @Test
    void aPlanningTurnThatSavedNothingFailsTheCheckAndARunningTurnChangesNothing()
    {
        store.save(WORKSPACE, Optional.empty(), check(ContextSpecCheck.State.CHECKING, ImmutableList.of()));
        turnEnded(build(Optional.empty()), ContextBuildService.Outcome.RUNNING);

        service.continueCheck(WORKSPACE);
        assertThat(current().state()).isEqualTo(ContextSpecCheck.State.CHECKING);

        turnEnded(build(Optional.empty()), ContextBuildService.Outcome.FAILED);
        service.continueCheck(WORKSPACE);

        assertThat(current().state()).isEqualTo(ContextSpecCheck.State.FAILED);
        assertThat(current().detail().orElseThrow()).startsWith("The check turn ended without saving candidates");
        verify(builds, never()).check(any(), any(), any(), any());
    }

    @Test
    void dismissingCanRememberTheUsersRuleForTheFindingsFileInTheDirectory()
    {
        store.save(WORKSPACE, Optional.empty(), check(ContextSpecCheck.State.DONE, ImmutableList.of(candidate("c1", 3, Status.CONFIRMED), candidate("c2", 2, Status.CONFIRMED))));

        ContextSpecCheck dismissed = service.dismiss(WORKSPACE, "check-1", "c1", "Not a real gap",
                Optional.of("The writer keys removes by path on purpose until deletion vectors are enabled."));
        assertThat(dismissed.candidate("c1").dismissed()).contains("Not a real gap");
        assertThat(memories.list(WORKSPACE)).singleElement().satisfies(memory -> {
            assertThat(memory.title()).isEqualTo("Checkpoints key removes by path only");
            assertThat(memory.text()).isEqualTo("The writer keys removes by path on purpose until deletion vectors are enabled.");
            assertThat(memory.scope()).containsExactly("plugin/storage/src/Writer.java");
            assertThat(memory.origin().user()).isTrue();
            assertThat(memory.sources().getFirst().user()).contains(new MemorySource.UserPart(MemorySource.Where.DISMISS, "check-1", "c1"));
        });

        assertThatThrownBy(() -> service.dismiss(WORKSPACE, "check-1", "c2", "Not a real gap", Optional.of(" "))).hasMessage("Write the reason to remember it");
        assertThat(current().candidate("c2").dismissed()).isEmpty();
        service.dismiss(WORKSPACE, "check-1", "c2", "Not worth filing", Optional.empty());
        assertThat(memories.list(WORKSPACE)).hasSize(1);
    }

    @Test
    void anEndedCheckKeepsItsFindingsAndSaysWhyTheRestWasNotReproduced()
    {
        ContextSpecCheck check = check(ContextSpecCheck.State.REPRODUCING, ImmutableList.of(candidate("c1", 3, Status.CONFIRMED),
                candidate("c2", 2, Status.REPRODUCING), candidate("c3", 1, Status.PENDING), candidate("c4", 1, Status.REFUTED)));

        ContextSpecCheck stopped = check.ended(ContextSpecCheck.State.STOPPED, Optional.of("Stopped"), NOW);

        assertThat(stopped.candidates()).extracting(Candidate::status).containsExactly(Status.CONFIRMED, Status.NOT_REPRODUCED, Status.NOT_REPRODUCED, Status.REFUTED);
        assertThat(stopped.candidate("c3").reason()).contains("The check was stopped before reproducing it");
        assertThat(stopped.kept()).extracting(Candidate::id).containsExactly("c1", "c4");
    }

    @Test
    void thePlanningBriefAsksTheCheckToFindTheSpecsAmongTheLinkedPages()
    {
        ContextSpecCheck check = check(ContextSpecCheck.State.CHECKING, ImmutableList.of());
        String scala = "https://github.com/other/project/blob/f5ebfbb/engine/src/main/scala/Checkpoints.scala";
        ContextSpecCheck earlier = new ContextSpecCheck("check-0", "plugin/storage/", SHA, "old",
                ImmutableList.of(SPEC), ImmutableList.of(SPEC), ImmutableList.of(), ContextSpecCheck.State.DONE, ImmutableList.of(), ImmutableList.of(), ImmutableList.of(), 0,
                8, Optional.empty(), NOW, Optional.of(NOW));
        ContextSpecCheck withCode = new ContextSpecCheck(check.id(), check.directory(), check.baselineSha(), check.requestKey(), ImmutableList.of(SPEC, GUIDE, scala),
                ImmutableList.of(), check.labels(), check.state(), check.candidates(),
                check.covered(), check.next(), 0, 8, Optional.empty(), NOW, Optional.empty());

        String brief = ContextSpecCheckService.planningBrief(withCode, Optional.of(earlier), ImmutableList.of(
                new ContextSpecSource(SPEC, ContextSpecSource.Kind.PAGE, 32, ImmutableList.of("checkpoints", "deletion-vectors")),
                new ContextSpecSource(scala, ContextSpecSource.Kind.REFERENCE_CODE, 3, ImmutableList.of())));

        String propose = "The directory may implement a public specification its code never links, such as a table or file format, a protocol or an RFC. "
                + "Propose up to 2 such addresses: read each with PAGE, and pass it in specs only when its text states rules the code must follow, never for a guide.\n";
        assertThat(brief).startsWith("Pages the user kept from the links in the directory's code, most cited first. Decide which are specifications "
                + "the code implements; open a page only when its address and citations do not settle that, and read the most cited specification first:\n"
                + "- " + SPEC + " · cited 32 times · sections the code links: #checkpoints, #deletion-vectors\n"
                + "- " + GUIDE + " · added by the user\n"
                + "Reference implementations in another engine, for comparison only and never rules:\n- " + scala + " · cited 3 times\n"
                + propose
                + "The last check used these as specifications: " + SPEC + "\n"
                + "Directory: plugin/storage/\n");
        ContextSpecCheck unlinked = new ContextSpecCheck("check-2", "plugin/catalog/", SHA, "key", ImmutableList.of(), ImmutableList.of(), ImmutableList.of(),
                ContextSpecCheck.State.CHECKING, ImmutableList.of(), ImmutableList.of(), ImmutableList.of(), 0, 8, Optional.empty(), NOW, Optional.empty());
        assertThat(ContextSpecCheckService.planningBrief(unlinked, Optional.empty(), ImmutableList.of()))
                .startsWith("Pages the user kept from the links in the directory's code, most cited first. Decide which are specifications "
                    + "the code implements; open a page only when its address and citations do not settle that, and read the most cited specification first:\n(none)\n" + propose);
    }

    private Optional<Duplicate> searched(int number)
    {
        return switch (number) {
            case 100 -> Optional.of(new Duplicate(100, "Old stats report", "closed", "https://github.com/owner/repository/issues/100"));
            case 31252 -> Optional.of(new Duplicate(31252, "Support catalog-managed tables", "open", "https://github.com/owner/repository/issues/31252"));
            default -> Optional.empty();
        };
    }

    private void reproducing()
    {
        store.save(WORKSPACE, Optional.empty(), check(ContextSpecCheck.State.REPRODUCING, ImmutableList.of(candidate("c1", 3, Status.REPRODUCING))));
    }

    private void ran(TurnId turn, String command, int exitCode, String output)
    {
        events.add(new AgentEventEnvelope(AgentEventEnvelope.CURRENT_SCHEMA_VERSION, EventId.random(), events.size() + 1, TASK, Optional.of(turn),
                AgentEventSource.root(), NOW, new AgentEventPayload.CommandActivity(exitCode == 0 ? AgentEventPayload.ActivityState.COMPLETED
                : AgentEventPayload.ActivityState.FAILED, ImmutableList.of(command), Optional.of(output), Optional.of(exitCode), false, Optional.empty(),
                Optional.empty(), ImmutableList.of(), false, Optional.empty())));
    }

    private void turnEnded(ContextBuild build, ContextBuildService.Outcome outcome)
    {
        when(buildStore.find(WORKSPACE)).thenReturn(Optional.of(build));
        when(builds.get(WORKSPACE)).thenReturn(new ContextBuildView(build.sequence(), false, Optional.of(new ContextBuildService.BuildView("CHECK", build.requestKey(),
                TASK.toString(), "check-1", Optional.of(new ContextBuildService.TaskView(TASK.toString(), WORKSPACE, TaskState.OPEN, Optional.empty(), Optional.empty())),
                Optional.empty(), 0, outcome, Optional.empty(), ImmutableList.of()))));
    }

    private static ContextSpecCheckService.Result confirmed(String command, List<String> labels)
    {
        return new ContextSpecCheckService.Result(Status.CONFIRMED, "The checkpoint dropped the second remove", Optional.of(TEST), Optional.of(command),
                Optional.empty(), Optional.of("A checkpoint keeps one of two removes."), Optional.of("Readers see a deleted row again."),
                Optional.of("Key removes by path and deletion vector."), labels);
    }

    private static ContextSpecCheckService.Result refuted()
    {
        return new ContextSpecCheckService.Result(Status.REFUTED, "The writer keys both", Optional.of(TEST), Optional.of(COMMAND), Optional.empty(),
                Optional.empty(), Optional.empty(), Optional.empty(), ImmutableList.of());
    }

    private ContextSpecCheck current()
    {
        return store.find(WORKSPACE, "check-1").orElseThrow();
    }

    private static ContextSpecCheckService.Found found(Predicted predicted, String title, int severity, Optional<Integer> duplicate)
    {
        return new ContextSpecCheckService.Found(predicted, title, "The checkpoint MUST contain the remove actions keyed by path and deletion vector.",
                SPEC + "#checkpoints", ImmutableList.of("plugin/storage/src/Writer.java:10-20"), "Log replay keys by both; the writer by path.",
                severity, duplicate);
    }

    private static Candidate candidate(String id, int severity, Status status)
    {
        Predicted predicted = Predicted.DIVERGES;
        return new Candidate(id, predicted.type(), predicted, id.equals("c1") ? "Checkpoints key removes by path only" : "Gap " + id,
                "The checkpoint MUST contain the remove actions keyed by path and deletion vector.", SPEC + "#checkpoints",
                ImmutableList.of("plugin/storage/src/Writer.java:10-20"), "Log replay keys by both; the writer by path.", severity, Optional.empty(), status,
                Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty());
    }

    private static ContextSpecCheck check(ContextSpecCheck.State state, List<Candidate> candidates)
    {
        return new ContextSpecCheck("check-1", "plugin/storage/", SHA, "check-request", ImmutableList.of(SPEC, GUIDE), ImmutableList.of(),
                ImmutableList.of("table-format", "correctness"), state, candidates, ImmutableList.of(),
                ImmutableList.of(), 0, 8, Optional.empty(), NOW, state.active() ? Optional.empty() : Optional.of(NOW));
    }

    private static ContextBuild build(Optional<ContextBuild.Reproduction> reproduction)
    {
        return build(reproduction, ContextBuild.Capture.empty());
    }

    private static ContextBuild build(Optional<ContextBuild.Reproduction> reproduction, ContextBuild.Capture capture)
    {
        return new ContextBuild(
                reproduction.isPresent() ? 2 : 1,
                "check-request",
                "sha256:" + "b".repeat(64),
                WORKSPACE,
                TASK.toString(),
                new RepositoryIdentity(
                        "owner",
                        "repository"),
                1,
                REPO,
                SHA,
                "shifting/check",
                "codex",
                AgentTaskDefaults.forPermission(AgentPermissionPolicy.AUTO),
                NOW,
                capture,
                new ContextBuild.Check(
                        "check-1",
                        "plugin/storage/",
                        reproduction,
                        "brief"));
    }
}
