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
import io.github.shiftinglabs.shifting.agent.core.AgentEventEnvelope;
import io.github.shiftinglabs.shifting.agent.core.AgentEventPayload;
import io.github.shiftinglabs.shifting.agent.core.AgentEventPayload.ActivityState;
import io.github.shiftinglabs.shifting.agent.core.AgentEventPayload.ApprovalKind;
import io.github.shiftinglabs.shifting.agent.core.AgentEventPayload.ApprovalOption;
import io.github.shiftinglabs.shifting.agent.core.AgentEventPayload.ApprovalOutcome;
import io.github.shiftinglabs.shifting.agent.core.AgentEventPayload.ChangeKind;
import io.github.shiftinglabs.shifting.agent.core.AgentEventPayload.DeliveryKind;
import io.github.shiftinglabs.shifting.agent.core.AgentEventPayload.LifecyclePhase;
import io.github.shiftinglabs.shifting.agent.core.AgentEventPayload.MessageKind;
import io.github.shiftinglabs.shifting.agent.core.AgentEventPayload.MessagePhase;
import io.github.shiftinglabs.shifting.agent.core.AgentEventSource;
import io.github.shiftinglabs.shifting.agent.core.AgentMetrics;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskDefaults;
import io.github.shiftinglabs.shifting.agent.core.AgentTurn;
import io.github.shiftinglabs.shifting.agent.core.AgentTurnSettings;
import io.github.shiftinglabs.shifting.agent.core.EventId;
import io.github.shiftinglabs.shifting.agent.core.LogMark;
import io.github.shiftinglabs.shifting.agent.core.RepositoryIdentity;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TurnId;
import io.github.shiftinglabs.shifting.agent.core.TurnState;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTurnStore;
import io.github.shiftinglabs.shifting.agent.core.store.TaskLogStore;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.AgentPermissionPolicy;
import io.github.shiftinglabs.shifting.agent.spi.ProviderTurnRef;
import io.github.shiftinglabs.shifting.app.agent.TurnSnapshots;
import io.github.shiftinglabs.shifting.app.companion.CompanionTaskContract.RequestLabel;
import io.github.shiftinglabs.shifting.app.companion.CompanionTaskTurnContract.FileChange;
import io.github.shiftinglabs.shifting.app.companion.CompanionTaskTurnContract.Line;
import io.github.shiftinglabs.shifting.app.companion.CompanionTaskTurnContract.Step;
import io.github.shiftinglabs.shifting.app.companion.CompanionTaskTurnContract.StepDetail;
import io.github.shiftinglabs.shifting.app.companion.CompanionTaskTurnContract.Turn;
import io.github.shiftinglabs.shifting.app.companion.CompanionTaskTurnContract.Turns;
import io.github.shiftinglabs.shifting.core.domain.TurnSnapshot;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static io.github.shiftinglabs.shifting.agent.core.AgentTaskFixtures.created;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TestCompanionTaskTurnReader
{
    private static final Instant NOW = Instant.ofEpochSecond(1_800_000_000);
    private static final ObjectMapper MAPPER = new ObjectMapper().findAndRegisterModules();
    private final CompanionTaskReader tasks = mock(CompanionTaskReader.class);
    private final CompanionResultEvidence evidence = mock(CompanionResultEvidence.class);
    private final AgentTurnStore turns = mock(AgentTurnStore.class);
    private final TaskLogStore logs = mock(TaskLogStore.class);
    private final TurnSnapshots snapshots = mock(TurnSnapshots.class);
    private final CompanionTaskTurnReader reader = new CompanionTaskTurnReader(tasks, evidence, turns, logs, MAPPER, Clock.fixed(NOW, ZoneOffset.UTC), snapshots);
    private final TaskId id = TaskId.random();
    private final AgentTask task = created(id, Optional.of("workspace"), true, "Parallelize manifest reads", AgentLaneId.CODEX_CLI,
            RepositoryIdentity.valueOf("owner/repo"), Path.of("/tmp/worktree"), AgentTaskDefaults.forPermission(AgentPermissionPolicy.AUTO), NOW);
    private final List<AgentEventEnvelope> log = new ArrayList<>();

    {
        when(tasks.task("workspace", id.toString())).thenReturn(task);
        when(evidence.label(any(), any(), any())).thenReturn(Optional.empty());
        when(logs.readMarked(eq(id), any())).thenAnswer(call -> log.stream().filter(event -> LogMark.of(event).isPresent()).collect(toImmutableList()));
        when(logs.readAfter(eq(id), anyLong(), anyInt())).thenAnswer(call -> {
            long after = call.getArgument(1);
            int limit = call.getArgument(2);
            return log.stream().filter(event -> event.sequence() > after).limit(limit).collect(toImmutableList());
        });
    }

    @Test
    void aTurnShowsItsRequestStepsFinalMessageAndTheFilesItChanged()
    {
        AgentTurn done = finished(turn(0), TurnState.COMPLETED);
        AgentTurn running = turn(1);
        when(turns.list(id)).thenReturn(ImmutableList.of(running, done));
        user(done, "Parallelize manifest reads in plugin/storage.");
        started(done);
        tool(done, "read-1", "Read", ActivityState.STARTED, "Read", Optional.of("plugin/storage/README.md"));
        tool(done, "read-1", "Read", ActivityState.COMPLETED, "     1\t# plugin/storage", Optional.of("plugin/storage/README.md"));
        tool(done, "hook-1", "hook/PreToolUse:Read", ActivityState.COMPLETED, "ok", Optional.empty());
        file(done, "edit-1", "plugin/storage/CatalogCache.java", "@@ -41,3 +41,4 @@\n   a\n-  b\n+  c\n+  d\n");
        command(done, "run-1", ActivityState.STARTED, Optional.empty(), Optional.empty());
        command(done, "run-1", ActivityState.COMPLETED, Optional.of("BUILD SUCCESS\n"), Optional.of(0));
        answer(done, "Manifest reads now run in parallel. `readAll` keeps its signature.");
        ended(done);
        user(running, "Add a benchmark for large tables.");
        started(running);
        tool(running, "read-2", "Read", ActivityState.COMPLETED, "     1\t# plugin/storage", Optional.of("plugin/storage/README.md"));
        file(running, "edit-2", "plugin/storage/CatalogCache.java", "@@ -41,3 +41,4 @@\n   a\n-  b\n+  c\n+  d\n");
        command(running, "run-2", ActivityState.STARTED, Optional.empty(), Optional.empty());

        Turns page = reader.turns("workspace", id.toString(), Optional.empty());

        assertThat(page.earlier()).isFalse();
        assertThat(page.turns()).extracting(Turn::turnId).containsExactly(done.id().toString(), running.id().toString());
        Turn first = page.turns().getFirst();
        assertThat(first.state()).isEqualTo("completed");
        assertThat(first.request().orElseThrow().text()).isEqualTo("Parallelize manifest reads in plugin/storage.");
        assertThat(first.steps()).isEmpty();
        assertThat(first.stepCount()).isEqualTo(3);
        assertThat(first.files()).containsExactly(new FileChange("plugin/storage/CatalogCache.java", 2, 1));
        assertThat(first.answer()).contains("Manifest reads now run in parallel. `readAll` keeps its signature.");
        Turn last = page.turns().getLast();
        assertThat(last.state()).isEqualTo("running");
        assertThat(last.endedAt()).isEmpty();
        assertThat(last.steps()).extracting(step -> step.kind() + " " + step.target() + " " + step.state())
                .containsExactly("read plugin/storage/README.md done", "edit plugin/storage/CatalogCache.java done", "run ./mvnw test -pl :catalog running");
        assertThat(last.steps().get(1).added()).contains(2);
        assertThat(last.steps().get(1).removed()).contains(1);
        assertThat(last.answer()).isEmpty();
    }

    @Test
    void aGeneratedRequestCarriesTheMacsLabel()
    {
        AgentTurn review = finished(turn(0), TurnState.COMPLETED);
        when(turns.list(id)).thenReturn(ImmutableList.of(review));
        user(review, "# Merge conflict fix request");
        RequestLabel label = new RequestLabel("Fix conflicts", "owner/repo#12 · onto main");
        when(evidence.label(id, review.id().toString(), "# Merge conflict fix request")).thenReturn(Optional.of(label));

        assertThat(reader.turns("workspace", id.toString(), Optional.empty()).turns().getFirst().request().orElseThrow().label()).contains(label);
    }

    @Test
    void earlierTurnsPageBackFromTheOldestShown()
    {
        List<AgentTurn> all = IntStream.range(0, 7).mapToObj(index -> finished(turn(index), TurnState.COMPLETED)).toList();
        when(turns.list(id)).thenReturn(all);

        Turns newest = reader.turns("workspace", id.toString(), Optional.empty());
        assertThat(newest.turns()).extracting(Turn::turnId).containsExactlyElementsOf(all.subList(2, 7).stream().map(turn -> turn.id().toString()).toList());
        assertThat(newest.earlier()).isTrue();

        Turns earlier = reader.turns("workspace", id.toString(), Optional.of(all.get(2).id().toString()));
        assertThat(earlier.turns()).extracting(Turn::turnId).containsExactly(all.get(0).id().toString(), all.get(1).id().toString());
        assertThat(earlier.earlier()).isFalse();
        assertThatThrownBy(() -> reader.turns("workspace", id.toString(), Optional.of(TurnId.random().toString()))).isInstanceOf(CompanionReadUnavailable.class);
    }

    @Test
    void olderTurnsGiveWayToTheDisplayBudget()
    {
        List<AgentTurn> all = IntStream.range(0, 3).mapToObj(index -> finished(turn(index), TurnState.COMPLETED)).toList();
        when(turns.list(id)).thenReturn(all);
        // Each answer escapes to six bytes a character, so only the newest fits.
        all.forEach(turn -> answer(turn, "\u0001".repeat(20_000)));

        Turns page = reader.turns("workspace", id.toString(), Optional.empty());

        assertThat(page.turns()).extracting(Turn::turnId).containsExactly(all.get(2).id().toString());
        assertThat(page.earlier()).isTrue();
        assertThat(page.truncated()).isTrue();
        assertThat(page.turns().getFirst().answer().orElseThrow()).hasSize(16 * 1024);
    }

    @Test
    void aRunShowsTheTailOfItsOutputWithErrorsMarked()
    {
        AgentTurn done = finished(turn(0), TurnState.COMPLETED);
        when(turns.list(id)).thenReturn(ImmutableList.of(done));
        when(turns.find(done.id())).thenReturn(Optional.of(done));
        started(done);
        String output = IntStream.rangeClosed(1, 50).mapToObj(index -> index == 49 ? "[ERROR] CatalogCache.java:[47,3] Missing a Javadoc comment." : "line " + index)
                .reduce((first, second) -> first + "\n" + second).orElseThrow() + "\n" + "y".repeat(300);
        long step = command(done, "run-1", ActivityState.STARTED, Optional.empty(), Optional.empty());
        command(done, "run-1", ActivityState.FAILED, Optional.of(output), Optional.of(1));

        StepDetail detail = reader.step("workspace", id.toString(), done.id().toString(), step);

        assertThat(detail.kind()).isEqualTo("run");
        assertThat(detail.state()).isEqualTo("failed");
        assertThat(detail.head()).isEqualTo("./mvnw test -pl :catalog");
        assertThat(detail.lines()).hasSize(40);
        assertThat(detail.earlier()).isEqualTo(11);
        assertThat(detail.lines().getFirst().text()).isEqualTo("line 12");
        assertThat(detail.lines().get(37).kind()).isEqualTo("err");
        assertThat(detail.lines().getLast().text()).hasSize(200).endsWith("…");
        assertThat(detail.exitCode()).contains(1);
    }

    @Test
    void anEditShowsItsFirstDiffLinesNumberedInTheirFile()
    {
        AgentTurn done = finished(turn(0), TurnState.COMPLETED);
        when(turns.list(id)).thenReturn(ImmutableList.of(done));
        when(turns.find(done.id())).thenReturn(Optional.of(done));
        started(done);
        String body = IntStream.range(0, 30).mapToObj(index -> "+added " + index).reduce((first, second) -> first + "\n" + second).orElseThrow();
        String header = "diff --git a/x b/x\n--- a/x\n+++ b/x\n@@ -41,2 +41,32 @@ final class CatalogCache {\n";
        long step = file(done, "edit-1", "src/CatalogCache.java", header + "   kept\n-  gone\n" + body + "\n");

        StepDetail detail = reader.step("workspace", id.toString(), done.id().toString(), step);

        assertThat(detail.head()).isEqualTo("src/CatalogCache.java");
        assertThat(detail.numbered()).isTrue();
        assertThat(detail.lines()).hasSize(24);
        assertThat(detail.lines().subList(0, 4)).containsExactly(
                new Line("hunk", Optional.empty(), "@@ -41,2 +41,32 @@ final class CatalogCache {"),
                new Line("ctx", Optional.of(41), "  kept"),
                new Line("del", Optional.of(42), "  gone"),
                new Line("add", Optional.of(42), "added 0"));
        assertThat(detail.later()).isEqualTo(9);
        assertThat(detail.added()).contains(30);
        assertThat(detail.removed()).contains(1);
    }

    @Test
    void aReadShowsTheNumberedLinesItRead()
    {
        AgentTurn done = finished(turn(0), TurnState.COMPLETED);
        when(turns.list(id)).thenReturn(ImmutableList.of(done));
        when(turns.find(done.id())).thenReturn(Optional.of(done));
        started(done);
        long step = tool(done, "read-1", "Read", ActivityState.STARTED, "Read", Optional.of("src/ManifestReader.java"));
        String lines = IntStream.rangeClosed(36, 60).mapToObj(number -> "    " + number + "\tcode " + number).reduce((first, second) -> first + "\n" + second).orElseThrow();
        tool(done, "read-1", "Read", ActivityState.COMPLETED, lines, Optional.of("src/ManifestReader.java"));

        StepDetail detail = reader.step("workspace", id.toString(), done.id().toString(), step);

        assertThat(detail.head()).isEqualTo("src/ManifestReader.java");
        assertThat(detail.numbered()).isTrue();
        assertThat(detail.lines()).hasSize(16);
        assertThat(detail.lines().getFirst()).isEqualTo(new Line("ctx", Optional.of(36), "code 36"));
        assertThat(detail.later()).isEqualTo(9);
    }

    @Test
    void aShiftingToolStepSaysWhatItsResultSaysItDid()
    {
        AgentTurn done = finished(turn(0), TurnState.FAILED);
        when(turns.list(id)).thenReturn(ImmutableList.of(done));
        when(turns.find(done.id())).thenReturn(Optional.of(done));
        started(done);
        long step = tool(done, "review-1", "mcp__shifting__review_get_context", ActivityState.STARTED, "", Optional.empty());
        tool(done, "review-1", "mcp__shifting__review_get_context", ActivityState.COMPLETED,
                "{\"path\":\"src/CatalogCache.java\",\"activityLine\":\"Read src/CatalogCache.java · lines 1–40\"}", Optional.empty());

        Turn turn = reader.turns("workspace", id.toString(), Optional.empty()).turns().getFirst();

        assertThat(turn.steps()).extracting(row -> row.tool().orElse("") + " | " + row.target()).containsExactly("review_get_context | Read src/CatalogCache.java · lines 1–40");
        assertThat(reader.step("workspace", id.toString(), done.id().toString(), step).head()).isEqualTo("Read src/CatalogCache.java · lines 1–40");
    }

    @Test
    void aRefusedStepSaysSoAndWhen()
    {
        AgentTurn done = finished(turn(0), TurnState.FAILED);
        when(turns.list(id)).thenReturn(ImmutableList.of(done));
        when(turns.find(done.id())).thenReturn(Optional.of(done));
        started(done);
        long step = command(done, "run-1", ActivityState.STARTED, Optional.empty(), Optional.empty());
        add(done, AgentEventSource.root(), new AgentEventPayload.ApprovalRequested("approval-1", ApprovalKind.COMMAND, "rm -rf build", "", ImmutableList.of(), true, true,
                ImmutableList.of(ApprovalOption.ALLOW_ONCE, ApprovalOption.DENY)));
        long denied = add(done, AgentEventSource.root(), new AgentEventPayload.ApprovalResolved("approval-1", ApprovalOutcome.DENIED, false));
        command(done, "run-1", ActivityState.FAILED, Optional.empty(), Optional.empty());
        add(done, AgentEventSource.root(), new AgentEventPayload.Lifecycle(LifecyclePhase.RETRYING, "Retrying 2/5"));

        Turn turn = reader.turns("workspace", id.toString(), Optional.empty()).turns().getFirst();
        assertThat(turn.steps()).extracting(row -> row.kind() + " " + row.state() + " " + row.target())
                .containsExactly("run rejected ./mvnw test -pl :catalog", "retry done 2/5");
        assertThat(reader.step("workspace", id.toString(), done.id().toString(), step).deniedAt()).contains(NOW.plusMillis(denied).toEpochMilli());
    }

    @Test
    void aClaudeEditIsNamedByItsFileNeverItsPath()
    {
        AgentTurn done = finished(turn(0), TurnState.FAILED);
        when(turns.list(id)).thenReturn(ImmutableList.of(done));
        started(done);
        tool(done, "edit-1", "Edit", ActivityState.STARTED, "Edit", Optional.empty());
        tool(done, "edit-1", "Edit", ActivityState.COMPLETED, "The file /Users/someone/worktrees/task/src/CatalogCache.java has been updated successfully.", Optional.empty());
        tool(done, "write-1", "Write", ActivityState.STARTED, "Write", Optional.empty());
        tool(done, "write-1", "Write", ActivityState.COMPLETED, "File created successfully at: /Users/someone/worktrees/task/src/LargeTableBench.java", Optional.empty());

        Turn turn = reader.turns("workspace", id.toString(), Optional.empty()).turns().getFirst();

        assertThat(turn.steps()).extracting(step -> step.kind() + " " + step.target()).containsExactly("edit CatalogCache.java", "create LargeTableBench.java");
    }

    @Test
    void aFailedTurnSendsItsTenNewestStepsNoneOfThemRunning()
    {
        AgentTurn failed = finished(turn(0), TurnState.FAILED);
        when(turns.list(id)).thenReturn(ImmutableList.of(failed));
        started(failed);
        for (int index = 0; index < 3000; index++) {
            command(failed, "run-" + index, ActivityState.STARTED, Optional.empty(), Optional.empty());
            command(failed, "run-" + index, ActivityState.COMPLETED, Optional.of("ok"), Optional.of(0));
        }
        long unfinished = command(failed, "unfinished", ActivityState.STARTED, Optional.empty(), Optional.empty());
        ended(failed);

        Turn turn = reader.turns("workspace", id.toString(), Optional.empty()).turns().getFirst();

        assertThat(turn.steps()).hasSize(10);
        assertThat(turn.steps().getLast().id()).isEqualTo(unfinished);
        assertThat(turn.steps()).allSatisfy(step -> assertThat(step.state()).isEqualTo("done"));
        assertThat(turn.stepCount()).isGreaterThan(2500);
    }

    @Test
    void aFinishedOrStoppedTurnSendsItsStepCountWithoutItsSteps()
    {
        List<AgentTurn> all = List.of(finished(turn(0), TurnState.COMPLETED), finished(turn(1), TurnState.CANCELLED), finished(turn(2), TurnState.INTERRUPTED));
        when(turns.list(id)).thenReturn(all);
        all.forEach(turn -> {
            started(turn);
            IntStream.range(0, 30).forEach(index -> command(turn, turn.id() + "-run-" + index, ActivityState.COMPLETED, Optional.of("ok"), Optional.of(0)));
            ended(turn);
        });

        assertThat(reader.turns("workspace", id.toString(), Optional.empty()).turns()).hasSize(3).allSatisfy(turn -> {
            assertThat(turn.steps()).isEmpty();
            assertThat(turn.stepCount()).isEqualTo(30);
        });
    }

    @Test
    void aRunningTurnSendsItsTenNewestStepsAndTheOneStillRunning()
    {
        AgentTurn running = turn(0);
        when(turns.list(id)).thenReturn(ImmutableList.of(running));
        started(running);
        command(running, "first", ActivityState.COMPLETED, Optional.of("ok"), Optional.of(0));
        // The phone's dock times the newest step still running, which newer ones have passed.
        long live = command(running, "live", ActivityState.STARTED, Optional.empty(), Optional.empty());
        List<Long> newer = new ArrayList<>();
        IntStream.range(0, 13).forEach(index -> newer.add(command(running, "run-" + index, ActivityState.COMPLETED, Optional.of("ok"), Optional.of(0))));

        Turn passed = reader.turns("workspace", id.toString(), Optional.empty()).turns().getFirst();
        assertThat(passed.steps()).extracting(Step::id).containsExactlyElementsOf(ImmutableList.<Long>builder().add(live).addAll(newer.subList(4, 13)).build());
        assertThat(passed.stepCount()).isEqualTo(15);

        long newest = command(running, "newest", ActivityState.STARTED, Optional.empty(), Optional.empty());
        assertThat(reader.turns("workspace", id.toString(), Optional.empty()).turns().getFirst().steps()).extracting(Step::id)
                .containsExactlyElementsOf(ImmutableList.<Long>builder().addAll(newer.subList(4, 13)).add(newest).build());

        // One that never reported its end gives way after 20 newer steps.
        command(running, "newest", ActivityState.COMPLETED, Optional.of("ok"), Optional.of(0));
        IntStream.range(13, 35).forEach(index -> newer.add(command(running, "run-" + index, ActivityState.COMPLETED, Optional.of("ok"), Optional.of(0))));
        assertThat(reader.turns("workspace", id.toString(), Optional.empty()).turns().getFirst().steps()).extracting(Step::id)
                .containsExactlyElementsOf(newer.subList(newer.size() - 10, newer.size()));
    }

    @Test
    void aFinishedTurnWithoutAnAnswerFitsTheDisplayBudget()
            throws Exception
    {
        AgentTurn done = finished(turn(0), TurnState.COMPLETED);
        when(turns.list(id)).thenReturn(ImmutableList.of(done));
        // Each character escapes to six bytes, so its request and files are over the budget.
        user(done, "\u0001".repeat(20_000));
        started(done);
        command(done, "run-1", ActivityState.COMPLETED, Optional.of("ok"), Optional.of(0));
        ended(done);
        List<TurnSnapshot.File> files = IntStream.range(0, 20).mapToObj(index -> new TurnSnapshot.File("src/" + "\u0001".repeat(1010) + index, 1, 0)).toList();
        when(snapshots.find(done)).thenReturn(Optional.of(TurnSnapshot.started(done.id().toString(), id.toString(), "a".repeat(40)).ended("b".repeat(40), files)));

        Turns page = reader.turns("workspace", id.toString(), Optional.empty());

        assertThat(MAPPER.writeValueAsBytes(page)).hasSizeLessThanOrEqualTo(CompanionReadBounds.MAX_BYTES);
        assertThat(page.truncated()).isTrue();
        Turn turn = page.turns().getFirst();
        assertThat(turn.request().orElseThrow().text()).hasSize(8 * 1024);
        assertThat(turn.files()).isNotEmpty().hasSizeLessThan(20);
        assertThat(turn.fileCount()).isEqualTo(20);
        assertThat(turn.stepCount()).isEqualTo(1);
    }

    @Test
    void aStepOfAnotherTurnIsNotFound()
    {
        AgentTurn first = finished(turn(0), TurnState.COMPLETED);
        AgentTurn second = finished(turn(1), TurnState.COMPLETED);
        when(turns.find(first.id())).thenReturn(Optional.of(first));
        started(second);
        long step = command(second, "run-1", ActivityState.STARTED, Optional.empty(), Optional.empty());

        assertThatThrownBy(() -> reader.step("workspace", id.toString(), first.id().toString(), step)).isInstanceOf(CompanionReadUnavailable.class);
    }

    @Test
    void claudesEditsTakeTheirFilesCountsAndDiffFromTheTurnsSnapshots()
    {
        AgentTurn done = finished(turn(0), TurnState.FAILED);
        when(turns.list(id)).thenReturn(ImmutableList.of(done));
        when(turns.find(done.id())).thenReturn(Optional.of(done));
        started(done);
        long edit = tool(done, "edit-1", "Edit", ActivityState.STARTED, "Edit", Optional.empty());
        tool(done, "edit-1", "Edit", ActivityState.COMPLETED, "The file /tmp/worktree/plugin/storage/CatalogCache.java has been updated successfully.", Optional.empty());
        ended(done);
        TurnSnapshot frozen = TurnSnapshot.started(done.id().toString(), id.toString(), "a".repeat(40)).ended("b".repeat(40),
                ImmutableList.of(new TurnSnapshot.File("plugin/storage/CatalogCache.java", 2, 1), new TurnSnapshot.File("plugin/catalog/pom.xml", 6, 0)));
        when(snapshots.find(done)).thenReturn(Optional.of(frozen));
        when(snapshots.diff(task, frozen, "plugin/storage/CatalogCache.java"))
                .thenReturn(Optional.of("diff --git a/plugin/storage/CatalogCache.java b/plugin/storage/CatalogCache.java\n@@ -41,3 +41,4 @@\n   a\n-  b\n+  c\n+  d\n"));

        Turn turn = reader.turns("workspace", id.toString(), Optional.empty()).turns().getFirst();

        assertThat(turn.files()).containsExactly(new FileChange("plugin/storage/CatalogCache.java", 2, 1), new FileChange("plugin/catalog/pom.xml", 6, 0));
        assertThat(turn.fileCount()).isEqualTo(2);
        assertThat(turn.steps()).singleElement().satisfies(step -> {
            assertThat(step.target()).isEqualTo("CatalogCache.java");
            assertThat(step.added()).contains(2);
            assertThat(step.removed()).contains(1);
        });
        StepDetail detail = reader.step("workspace", id.toString(), done.id().toString(), edit);
        assertThat(detail.head()).isEqualTo("plugin/storage/CatalogCache.java");
        assertThat(detail.lines()).extracting(Line::kind).containsExactly("hunk", "ctx", "del", "add", "add");
        assertThat(detail.added()).contains(2);
        CompanionTaskTurnContract.TurnFile file = reader.file("workspace", id.toString(), done.id().toString(), "plugin/storage/CatalogCache.java");
        assertThat(file.lines()).extracting(Line::kind).containsExactly("hunk", "ctx", "del", "add", "add");
        assertThat(file.added()).isEqualTo(2);
        assertThatThrownBy(() -> reader.file("workspace", id.toString(), done.id().toString(), "secrets/other.txt")).isInstanceOf(CompanionReadUnavailable.class);
    }

    @Test
    void aSubagentStepListsTheStepsItTookInItsOwnThread()
    {
        AgentTurn done = finished(turn(0), TurnState.FAILED);
        when(turns.list(id)).thenReturn(ImmutableList.of(done));
        when(turns.find(done.id())).thenReturn(Optional.of(done));
        started(done);
        long agent = tool(done, "toolu_1", "Agent", ActivityState.STARTED, "Map callers of readAll", Optional.empty());
        add(done, child("c1"), new AgentEventPayload.ToolActivity("Grep", ActivityState.COMPLETED, "3 matches", Optional.empty(), Optional.of("\"readAll(\" in plugin/storage")));
        add(done, child("c2"), new AgentEventPayload.ToolActivity("Task", ActivityState.PROGRESS, "Searching", Optional.empty(), Optional.empty()));
        add(done, child("c3"), new AgentEventPayload.ToolActivity("Read", ActivityState.STARTED, "Read", Optional.empty(), Optional.of("SnapshotScan.java")));
        tool(done, "toolu_1", "Agent", ActivityState.COMPLETED, "Found 4 callers", Optional.empty());
        ended(done);

        assertThat(reader.turns("workspace", id.toString(), Optional.empty()).turns().getFirst().steps())
                .extracting(step -> step.kind() + " " + step.target()).containsExactly("subagent Map callers of readAll");
        StepDetail detail = reader.step("workspace", id.toString(), done.id().toString(), agent);
        assertThat(detail.rows()).extracting(step -> step.kind() + " " + step.target() + " " + step.state())
                .containsExactly("search \"readAll(\" in plugin/storage done", "read SnapshotScan.java done");
        assertThat(detail.rowCount()).isEqualTo(2);
    }

    @Test
    void claudesTaskReportOnACommandIsThatCommandsStep()
    {
        AgentTurn running = turn(0);
        when(turns.list(id)).thenReturn(ImmutableList.of(running));
        started(running);
        add(running, item("toolu_1"), new AgentEventPayload.CommandActivity(ActivityState.STARTED, ImmutableList.of("/bin/zsh", "-lc", "git status --short"), Optional.empty(),
                Optional.empty(), false, Optional.empty(), Optional.empty(), ImmutableList.of(), false, Optional.of("Check local commits and the remote branch")));
        tool(running, "b1", "Task", ActivityState.STARTED, "Check local commits and the remote branch", Optional.empty());

        assertThat(reader.turns("workspace", id.toString(), Optional.empty()).turns().getFirst().steps())
                .extracting(step -> step.kind() + " " + step.target() + " " + step.state()).containsExactly("run Check local commits and the remote branch running");
        tool(running, "b1", "Task", ActivityState.COMPLETED, "Check local commits and the remote branch", Optional.empty());
        assertThat(reader.turns("workspace", id.toString(), Optional.empty()).turns().getFirst().steps())
                .extracting(step -> step.kind() + " " + step.target() + " " + step.state()).containsExactly("run Check local commits and the remote branch done");
    }

    @Test
    void aTurnsRetriesAreOneRowWithTheLatestAttemptAndWhenTheNextStarts()
    {
        AgentTurn running = turn(0);
        when(turns.list(id)).thenReturn(ImmutableList.of(running));
        when(turns.find(running.id())).thenReturn(Optional.of(running));
        started(running);
        add(running, AgentEventSource.root(), new AgentEventPayload.Lifecycle(LifecyclePhase.RATE_LIMITED, "Claude rate limit: allowed_warning"));
        long first = add(running, AgentEventSource.root(), new AgentEventPayload.Lifecycle(LifecyclePhase.RETRYING, "Retrying in 10 s (1 of 5)"));
        long latest = add(running, AgentEventSource.root(), new AgentEventPayload.Lifecycle(LifecyclePhase.RETRYING, "Retrying in 20 s (2 of 5)"));

        assertThat(reader.turns("workspace", id.toString(), Optional.empty()).turns().getFirst().steps())
                .extracting(step -> step.kind() + " " + step.target()).containsExactly("retry 2/5");
        StepDetail detail = reader.step("workspace", id.toString(), running.id().toString(), first);
        assertThat(detail.attempt()).contains(2);
        assertThat(detail.attempts()).contains(5);
        assertThat(detail.nextAt()).contains(NOW.plusMillis(latest).toEpochMilli() + 20_000);
    }

    @Test
    void aTurnSomeoneStoppedSaysSoAndOneTheMacEndedDoesNot()
    {
        AgentTurn stopped = finished(turn(0), TurnState.CANCELLED);
        AgentTurn interrupted = finished(turn(1), TurnState.INTERRUPTED);
        when(turns.list(id)).thenReturn(ImmutableList.of(stopped, interrupted));

        assertThat(reader.turns("workspace", id.toString(), Optional.empty()).turns()).extracting(turn -> turn.state() + " " + turn.stoppedByYou())
                .containsExactly("stopped true", "stopped false");
    }

    private static AgentEventSource child(String item)
    {
        return new AgentEventSource(Optional.of("claude-agent:toolu_1"), Optional.of("root-thread"), Optional.of("Map callers of readAll"), Optional.empty(),
                Optional.of(item), Optional.empty());
    }

    private AgentTurn turn(int index)
    {
        return AgentTurn.accepted(TurnId.random(), id, "turn-" + index, new AgentTurnSettings(Optional.empty(), Optional.empty(), AgentPermissionPolicy.AUTO,
                Duration.ZERO, ImmutableList.of(), Optional.empty(), Optional.empty()), NOW.minusSeconds(600 - index * 60L));
    }

    private static AgentTurn finished(AgentTurn turn, TurnState state)
    {
        return turn.markDeliveryStarted(turn.createdAt().plusSeconds(1)).running(new ProviderTurnRef("provider-turn"), Optional.empty())
                .finish(state, AgentMetrics.empty(), state == TurnState.COMPLETED ? Optional.empty() : Optional.of("Stopped"), turn.createdAt().plusSeconds(30));
    }

    private void user(AgentTurn turn, String text)
    {
        add(turn, AgentEventSource.root(), new AgentEventPayload.UserMessage(text, ImmutableList.of(), DeliveryKind.TURN));
    }

    private void started(AgentTurn turn)
    {
        add(turn, AgentEventSource.root(), new AgentEventPayload.Lifecycle(LifecyclePhase.TURN_STARTED, "Turn started"));
    }

    private void ended(AgentTurn turn)
    {
        add(turn, AgentEventSource.root(), new AgentEventPayload.Lifecycle(LifecyclePhase.TURN_COMPLETED, "Turn completed"));
    }

    private void answer(AgentTurn turn, String text)
    {
        add(turn, AgentEventSource.root(), new AgentEventPayload.AssistantMessage(MessageKind.ANSWER, MessagePhase.FINAL, text));
    }

    private long tool(AgentTurn turn, String item, String name, ActivityState state, String summary, Optional<String> description)
    {
        return add(turn, item(item), new AgentEventPayload.ToolActivity(name, state, summary, Optional.empty(), description));
    }

    private long file(AgentTurn turn, String item, String path, String diff)
    {
        return add(turn, item(item), new AgentEventPayload.FileActivity(ActivityState.COMPLETED, path, ChangeKind.MODIFIED, Optional.of(diff)));
    }

    private long command(AgentTurn turn, String item, ActivityState state, Optional<String> output, Optional<Integer> exitCode)
    {
        return add(turn, item(item), new AgentEventPayload.CommandActivity(state, ImmutableList.of("/bin/zsh", "-lc", "./mvnw test -pl :catalog"), output, exitCode, false,
                Optional.empty(), Optional.empty(), ImmutableList.of(), false, Optional.empty()));
    }

    private static AgentEventSource item(String item)
    {
        return new AgentEventSource(Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.of(item), Optional.empty());
    }

    private long add(AgentTurn turn, AgentEventSource source, AgentEventPayload payload)
    {
        long sequence = log.size() + 1;
        log.add(new AgentEventEnvelope(AgentEventEnvelope.CURRENT_SCHEMA_VERSION, EventId.random(), sequence, id, Optional.of(turn.id()), source, NOW.plusMillis(sequence),
                payload));
        return sequence;
    }
}
