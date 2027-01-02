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
package io.github.shiftinglabs.shifting.app.memory;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.shifting.agent.core.AgentMetrics;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskDefaults;
import io.github.shiftinglabs.shifting.agent.core.AgentTurn;
import io.github.shiftinglabs.shifting.agent.core.AgentTurnSettings;
import io.github.shiftinglabs.shifting.agent.core.RepositoryIdentity;
import io.github.shiftinglabs.shifting.agent.core.ReviewTurnInputResolver.Reference;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TaskWorktree;
import io.github.shiftinglabs.shifting.agent.core.TitleSource;
import io.github.shiftinglabs.shifting.agent.core.ToolCounters;
import io.github.shiftinglabs.shifting.agent.core.TurnId;
import io.github.shiftinglabs.shifting.agent.core.TurnMemory;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTurnStore;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.AgentPermissionPolicy;
import io.github.shiftinglabs.shifting.agent.spi.AgentSessionRef;
import io.github.shiftinglabs.shifting.agent.spi.ProviderTurnRef;
import io.github.shiftinglabs.shifting.app.git.command.GitCommandRunner;
import io.github.shiftinglabs.shifting.app.service.InMemoryAppSettingsStore;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceRepositoryContext;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceRepositoryService;
import io.github.shiftinglabs.shifting.core.domain.DiffFile;
import io.github.shiftinglabs.shifting.core.domain.Gain;
import io.github.shiftinglabs.shifting.core.domain.GainRecord;
import io.github.shiftinglabs.shifting.core.domain.RepoRef;
import io.github.shiftinglabs.shifting.core.memory.Memory;
import io.github.shiftinglabs.shifting.core.memory.MemoryReport;
import io.github.shiftinglabs.shifting.core.review.AgentReview;
import io.github.shiftinglabs.shifting.core.review.AgentReviewStore;
import io.github.shiftinglabs.shifting.core.review.ReviewFinding;
import io.github.shiftinglabs.shifting.core.review.ReviewRun;
import io.github.shiftinglabs.shifting.core.store.GainStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.ObjectProvider;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.stream.IntStream;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static io.github.shiftinglabs.shifting.agent.core.AgentTaskFixtures.created;
import static io.github.shiftinglabs.shifting.app.memory.MemoryFixtures.NOW;
import static io.github.shiftinglabs.shifting.app.memory.MemoryFixtures.rule;
import static io.github.shiftinglabs.shifting.app.memory.MemoryFixtures.userWordsRule;
import static io.github.shiftinglabs.shifting.app.review.ReviewTestData.pullRequestReview;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TestMemoryDelivery
{
    private final TaskId taskId = TaskId.random();
    private final GitCommandRunner git = new GitCommandRunner();
    private final InMemoryMemoryStore store = new InMemoryMemoryStore();
    private final MemoryService memories = new MemoryService(store, new InMemoryAppSettingsStore(), new ObjectMapper(), Clock.fixed(NOW, ZoneOffset.UTC));
    private final AgentReviewStore reviews = mock(AgentReviewStore.class);
    private final AgentTurnStore turns = mock(AgentTurnStore.class);
    private final OutcomeNotes notes = new OutcomeNotes(new InMemoryAppSettingsStore(), new ObjectMapper());
    private final GainStore gains = mock(GainStore.class);
    private final WorkspaceRepositoryService workspaces = mock(WorkspaceRepositoryService.class);
    private final GrowingAreas growing = mock(GrowingAreas.class);
    private final MemoryAccess allowed = mock(MemoryAccess.class);
    private final ObjectProvider<MemoryAccess> access = mock();
    private final MemoryDelivery delivery = new MemoryDelivery(memories, store, reviews, git, turns, new FindingOutcomes(reviews, notes, Clock.fixed(NOW, ZoneOffset.UTC)),
            new ChangeOutcomes(gains, workspaces, notes, Clock.fixed(NOW, ZoneOffset.UTC)), new GrowthNotes(growing, workspaces, notes), access);

    @TempDir
    private Path root;
    private Path repository;

    @BeforeEach
    void repository()
            throws IOException
    {
        when(access.getObject()).thenReturn(allowed);
        when(allowed.seen(anyString(), any())).thenAnswer(call -> Optional.of(call.getArgument(1)));
        // A task's worktree directory is named after the task.
        repository = Files.createDirectories(root.resolve(taskId.toString()));
        when(workspaces.requireLocalRepository("workspace")).thenReturn(new WorkspaceRepositoryContext("workspace", repository, 1, RepoRef.of("owner", "repository"),
                OptionalLong.empty(), RepoRef.of("owner", "repository"), "origin", "origin", "main", ImmutableList.of()));
    }

    @Test
    void aDevelopmentTaskGetsRepositoryWideMemoryFirstAndScopedMemoryOnceItChangesFiles()
            throws IOException
    {
        store.save(rule("m1", "workspace", "Keep refactors in their own commits.", ImmutableList.of()));
        store.save(rule("m2", "workspace", "Recurring rule seen in three PRs.", ImmutableList.of(), 1, 2, 3));
        store.save(rule("m3", "workspace", "Storage writes leave cleanup to abort().", ImmutableList.of("plugin/storage/")));
        store.save(rule("m4", "workspace", "Connector docs list every property.", ImmutableList.of("plugin/")));
        store.save(rule("m5", "workspace", "Catalog rule", ImmutableList.of("plugin/catalog/")));
        String start = initialCommit();
        AgentTask task = task(start);

        Reference first = delivery.reference(task, turn(true));
        assertThat(first.memories()).extracting(TurnMemory::id).containsExactly("m2", "m1");
        assertThat(marked(first)).contains("[mark begins]\n[m2] Recurring rule seen in three PRs. (PR #1 @alice · 3 PRs, asked often)\n[m1] ")
                .contains("READ that memory with repository_memory").contains("cite its id, such as [m2]").endsWith("\n[mark ends]");
        assertThat(first.guidelines()).isEmpty();
        assertThat(first.text()).doesNotContain("Showing ");

        write("plugin/storage/src/TableWriter.java", "class TableWriter { void finish() {} }\n");
        Reference later = delivery.reference(task, turn(true));
        assertThat(later.memories()).extracting(TurnMemory::id).containsExactly("m3", "m4", "m2", "m1");

        assertThat(delivery.reference(task, turn(false))).isEqualTo(Reference.NONE);
        // A title tells nothing, but the reason of a report may.
        Memory reported = rule("m1", "workspace", "Keep refactors in their own commits.", ImmutableList.of())
                .withReports(ImmutableList.of(new MemoryReport("The ticket asks for one commit", "", TaskId.random().toString(), NOW)));
        store.save(reported);
        assertThat(delivery.reference(task, turn(true)).text()).contains("The ticket asks for one commit");
        verify(allowed).listed(taskId, "workspace", reported);
        verify(allowed, never()).told(any(), any(), any());
        when(allowed.seen(eq("workspace"), argThat(memory -> memory.id().equals("m3")))).thenReturn(Optional.empty());
        assertThat(delivery.reference(task, turn(true)).memories()).as("what m3 came from is closed here").extracting(TurnMemory::id).containsExactly("m4", "m2", "m1");
        memories.saveSwitches("workspace", new MemorySwitches(true, false));
        assertThat(delivery.reference(task, turn(true))).isEqualTo(Reference.NONE);
    }

    @Test
    void aDevelopmentTaskGetsTheOutcomeNotesOfTheAreasItChanges()
            throws IOException
    {
        // Three storage changes merged after the first review round; three docs changes each had a failed check fixed first.
        when(gains.all()).thenReturn(ImmutableList.of(merged("plugin/storage", 1, 0), merged("plugin/storage", 2, 0), merged("plugin/storage", 3, 0),
                merged("docs", 4, 1), merged("docs", 5, 1), merged("docs", 6, 1)));
        // The user is growing in the catalog, where this task's work will land.
        when(growing.of("owner/repository")).thenReturn(ImmutableList.of(new GrowingAreas.Growing("catalog", "Contributor, rising")));
        AgentTask task = task(initialCommit());

        // Before it changes a file, the repository's note: two of the latest five needed a fix; and where the user is growing.
        Reference first = delivery.reference(task, turn(true));
        assertThat(first.memories()).extracting(TurnMemory::id).containsExactly("outcome-repository", "outcome-grow-catalog");
        assertThat(marked(first)).startsWith("From outcomes: how the user's merged changes went in this repository")
                .contains("[mark begins]\nChange · this repository: 2 of the last 5 changes needed 2 or more extra review rounds or a failed check fixed")
                .endsWith("leave design decisions to the user; the code at your commit and the user's requests still come first.\n"
                        + "[mark begins]\nGrow · catalog: Contributor, rising.\n[mark ends]");

        // Once it changes the storage plugin, that area's note, and no growth note: it works where the user is not growing.
        write("plugin/storage/src/TableWriter.java", "class TableWriter {}\n");
        assertThat(delivery.reference(task, turn(true)).memories()).containsExactly(new TurnMemory("outcome-plugin/storage",
                "Keep doing · plugin/storage: 3 of the last 3 changes merged after the first review round, with no failed check to fix."));
    }

    private static String marked(Reference reference)
    {
        return reference.text().replaceAll("\\[[0-9a-f]{8} (begins|ends)]", "[mark $1]");
    }

    private static GainRecord merged(String area, int daysAgo, int repairs)
    {
        return new GainRecord("owner/repository:" + area, new Gain(Gain.Kind.SHIPPED, NOW.minus(Duration.ofDays(daysAgo)), "owner/repository#" + (4000 + daysAgo),
                "A change", Optional.of("owner/repository"), 3, Optional.of(new Gain.Facts(100, 1, 0, repairs)), Optional.empty()));
    }

    @Test
    void aReviewGetsTheOutcomeNotesTheUserDidNotHideAfterItsMemory()
    {
        AgentTask review = created(taskId, Optional.of("workspace"), false, "Review", new AgentLaneId("codex"), new RepositoryIdentity("owner", "repository"),
                repository, AgentTaskDefaults.forPermission(AgentPermissionPolicy.AUTO), NOW);
        when(reviews.findReviewByTask(taskId.toString())).thenReturn(Optional.of(pullRequestReview("review", "workspace", "owner/repository", 1, taskId.toString(), NOW)));
        when(reviews.listRuns("review")).thenReturn(ImmutableList.of(run("plugin/storage/src/TableWriter.java")));
        // An earlier review whose five medium findings the user all posted.
        when(reviews.listReviews("workspace")).thenReturn(ImmutableList.of(pullRequestReview("earlier", "workspace", "owner/repository", 2, "earlier-task", NOW)));
        when(reviews.listFindings("earlier")).thenReturn(IntStream.rangeClosed(1, 5).mapToObj(TestMemoryDelivery::posted).collect(toImmutableList()));

        // With no memory saved, the notes make the block on their own.
        Reference alone = delivery.reference(review, turn(true));
        assertThat(alone.memories()).containsExactly(new TurnMemory("outcome-medium", "Keep doing · medium findings: the user used 5 of 5."));
        assertThat(marked(alone)).startsWith("From outcomes: how the user handled agent review findings")
                .endsWith("[mark begins]\nKeep doing · medium findings: the user used 5 of 5.\n[mark ends]");

        store.save(rule("m1", "workspace", "Repository rule.", ImmutableList.of()));
        Reference both = delivery.reference(review, turn(true));
        assertThat(both.memories()).extracting(TurnMemory::id).containsExactly("m1", "outcome-medium");
        assertThat(marked(both)).contains("\n[mark ends]\n\nFrom outcomes: ");

        notes.hide("workspace", "findings:medium:KEEP", true);
        assertThat(delivery.reference(review, turn(true)).memories()).extracting(TurnMemory::id).containsExactly("m1");
        notes.hide("workspace", "findings:medium:KEEP", false);
        // A replay reviews code from before what the user did with these findings.
        replay(true, NOW.plusSeconds(1));
        assertThat(delivery.reference(review, turn(true)).memories()).extracting(TurnMemory::id).containsExactly("m1");
    }

    private static ReviewFinding posted(int ordinal)
    {
        return new ReviewFinding("f" + ordinal, "earlier", "run", ordinal, "Close the reader", "The reader leaks on the error path.", Optional.empty(), Optional.of("Medium"),
                Optional.empty(), ImmutableList.of(), 1, ReviewFinding.State.RESOLVED, Optional.of(ReviewFinding.POSTED), "head", false, 0, NOW, NOW, ImmutableList.of(),
                ReviewFinding.Origin.AUTOMATIC, Optional.empty());
    }

    @Test
    void aReviewGetsTheMemoryScopedToItsChangedPathsAndFlaggedMemoryWithItsFlag()
    {
        store.save(rule("m1", "workspace", "Repository rule.", ImmutableList.of()));
        store.save(rule("m3", "workspace", "Table writer cleanup", "Storage writes leave cleanup to abort().", ImmutableList.of("plugin/storage/"))
                .reported(new MemoryReport("The writer cleans up in finish() now", "", "task", NOW)));
        store.save(rule("m5", "workspace", "Catalog rule", ImmutableList.of("plugin/catalog/")));
        AgentTask review = created(taskId, Optional.of("workspace"), false, "Review", new AgentLaneId("codex"), new RepositoryIdentity("owner", "repository"),
                repository, AgentTaskDefaults.forPermission(AgentPermissionPolicy.AUTO), NOW);
        when(reviews.findReviewByTask(taskId.toString())).thenReturn(Optional.of(pullRequestReview("review", "workspace", "owner/repository", 1, taskId.toString(), NOW)));
        when(reviews.listRuns("review")).thenReturn(ImmutableList.of(run("plugin/storage/src/TableWriter.java")));

        Reference reference = delivery.reference(review, turn(true));
        assertThat(reference.memories()).extracting(TurnMemory::id).containsExactly("m3", "m1");
        assertThat(reference.memories().getFirst().line())
                .isEqualTo("Table writer cleanup (PR #31201 @alice) Flagged: reported wrong: The writer cleans up in finish() now.");
        assertThat(reference.text()).contains("[m3] Table writer cleanup (PR #31201 @alice)").doesNotContain("leave cleanup to abort()");

        memories.saveSwitches("workspace", new MemorySwitches(false, true));
        assertThat(delivery.reference(review, turn(true))).isEqualTo(Reference.NONE);
    }

    @Test
    void aReplayGetsMemoryOnlyOnItsSideAndOnlyWhatItCouldHaveKnown()
    {
        store.save(rule("m1", "workspace", "Rule from an earlier pull request.", ImmutableList.of(), 30000)
                .reported(new MemoryReport("Reported before the first review", "", "task", NOW.plusSeconds(1800)))
                .reported(new MemoryReport("Reported after the first review", "", "task", NOW.plusSeconds(7200))));
        store.save(rule("m2", "workspace", "Rule from the replayed pull request.", ImmutableList.of(), 31188));
        store.save(userWordsRule("m3", "workspace", "Rule from the user's words after the first review.", NOW.plusSeconds(7200)));
        store.save(rule("m4", "workspace", "Rule from an earlier pull request.", ImmutableList.of(), 30001)
                .edited("Rule the user edited", "Rule the user edited after the first review.", NOW.plusSeconds(7200)));
        store.save(userWordsRule("m5", "workspace", "Rule from the user's words before the first review.", NOW));
        store.save(rule("m6", "workspace", "Rule the user wrote.", ImmutableList.of(), 30002)
                .edited("Rule the user owns", "Rule the user wrote before the first review.", NOW)
                .reported(new MemoryReport("Reported after the first review", "", "task", NOW.plusSeconds(7200))));
        AgentTask review = created(taskId, Optional.of("workspace"), false, "Replay", new AgentLaneId("codex"), new RepositoryIdentity("owner", "repository"),
                repository, AgentTaskDefaults.forPermission(AgentPermissionPolicy.AUTO), NOW);
        when(reviews.listRuns("review")).thenReturn(ImmutableList.of(run("core/A.java")));

        replay(true, NOW.plusSeconds(3600));
        Reference reference = delivery.reference(review, turn(true));
        // A report written after the first review could name the replayed pull request's answer, and it is not the user's edit.
        assertThat(reference.memories()).extracting(TurnMemory::line).containsExactly("Rule the user owns (PR #30002 @alice)",
                "Rule from the user's words before the first review. (the user's words)",
                "Rule from an earlier pull request. (PR #30000 @alice) Flagged: reported wrong: Reported before the first review.");
        delivery.delivered(turn(true).markDeliveryStarted(NOW).withReference(ImmutableList.of(), reference.memories()));
        assertThat(store.find("m1").orElseThrow().delivered()).isZero();

        // The fixtures' sources are written at NOW or later, so a first review before then could have known none of the rules.
        replay(true, NOW.minusSeconds(3600));
        assertThat(delivery.reference(review, turn(true))).isEqualTo(Reference.NONE);
        replay(false, NOW.plusSeconds(3600));
        assertThat(delivery.reference(review, turn(true))).isEqualTo(Reference.NONE);
        memories.saveSwitches("workspace", new MemorySwitches(false, false));
        replay(true, NOW.plusSeconds(3600));
        assertThat(delivery.reference(review, turn(true)).memories()).extracting(TurnMemory::id).containsExactly("m6", "m5", "m1");
    }

    @Test
    void leavesOutABlockTheConversationStillHoldsAsItsLatest()
            throws IOException
    {
        store.save(rule("m1", "workspace", "Keep refactors in their own commits.", ImmutableList.of()));
        AgentTask task = task(initialCommit()).withSessionReference(new AgentSessionRef(AgentLaneId.CODEX_CLI, 1, "conversation"), NOW);
        Reference block = delivery.reference(task, turn(true));
        AgentTurn delivered = turn(true).withReference(ImmutableList.of(), block.memories()).markDeliveryStarted(NOW)
                .running(new ProviderTurnRef("first"), Optional.empty());
        when(turns.list(taskId)).thenReturn(ImmutableList.of(delivered));
        assertThat(delivery.reference(task, turn(true))).isEqualTo(Reference.NONE);

        // The block is sent again once it changes or a compaction may have summarized it away.
        when(turns.list(taskId)).thenReturn(ImmutableList.of(delivered.withMetrics(new AgentMetrics(0, 0, 0, Optional.empty(), Duration.ZERO, new ToolCounters(0, 0, 1)))));
        assertThat(marked(delivery.reference(task, turn(true)))).isEqualTo(marked(block));
        when(turns.list(taskId)).thenReturn(ImmutableList.of(delivered));
        store.save(rule("m2", "workspace", "Run the module's tests before committing.", ImmutableList.of()));
        assertThat(delivery.reference(task, turn(true)).memories()).extracting(TurnMemory::id).contains("m1", "m2");
    }

    @Test
    void deliversAtMostFortyLinesAndCountsWhatWasDelivered()
    {
        for (int number = 1; number <= 45; number++) {
            store.save(rule("m" + number, "workspace", "Rule " + number, ImmutableList.of()));
        }
        Reference reference = MemoryDelivery.reference(MemoryDelivery.select(memories.list("workspace"), ImmutableList.of()));
        assertThat(reference.memories()).hasSize(MemoryDelivery.MAX_LINES);
        assertThat(reference.text()).contains("Showing 40 of 45 matching memories", "SEARCH repository_memory", "page through the matching titles");

        // Titles are short, so only long flags fill the bytes before the lines run out.
        Reference large = MemoryDelivery.reference(memories.list("workspace").stream()
                .map(memory -> rule(memory.id(), "workspace", "x".repeat(590), ImmutableList.of()).reported(new MemoryReport("y".repeat(480), "", "task", NOW)))
                .collect(toImmutableList()));
        assertThat(large.memories().size()).isLessThan(MemoryDelivery.MAX_LINES);
        assertThat(large.text()).contains("Showing " + large.memories().size() + " of 45 matching memories");
        assertThat(large.text().getBytes(UTF_8).length).isLessThan(MemoryDelivery.MAX_BYTES + 1024);

        AgentTurn turn = turn(true).markDeliveryStarted(NOW).withReference(ImmutableList.of(), reference.memories().subList(0, 2));
        delivery.delivered(turn);
        delivery.delivered(turn);
        assertThat(store.find(reference.memories().get(0).id()).orElseThrow().delivered()).isEqualTo(2);
        assertThat(store.find(reference.memories().get(2).id()).orElseThrow().delivered()).isZero();
    }

    @Test
    void aSecondReaderGetsTheTextOfMatchingRulesButNoRecipes()
    {
        store.save(rule("m1", "workspace", "Keep refactors in their own commits.", ImmutableList.of()));
        store.save(rule("m2", "workspace", "Catalog rule", ImmutableList.of("plugin/catalog/")));
        store.save(rule("m3", "workspace", "Storage rule", ImmutableList.of("plugin/storage/")));
        Memory recipe = rule("m4", "workspace", "Run the module's tests with ./mvnw test -pl plugin/catalog.", ImmutableList.of("plugin/catalog/"));
        store.save(new Memory(recipe.id(), recipe.workspaceId(), Memory.Kind.RECIPE, recipe.title(), recipe.text(), recipe.scope(), recipe.sources(), recipe.origin(),
                recipe.version(), recipe.previous(), recipe.delivered(), recipe.cited(), recipe.reports(), recipe.createdAt(), recipe.updatedAt()));
        AgentReview review = pullRequestReview("review", "workspace", "owner/repository", 31244, taskId.toString(), NOW);

        List<Memory> rules = delivery.rules(review, run("plugin/catalog/src/main/java/CatalogMetadata.java"));

        assertThat(rules).extracting(Memory::id).containsExactly("m2", "m1");
        // The review has what those who wrote them had.
        rules.forEach(rule -> verify(allowed).told(taskId, "workspace", rule));
        assertThat(rules.getFirst().text()).isEqualTo("Catalog rule");
        assertThat(store.find("m2").orElseThrow().delivered()).isZero();

        memories.saveSwitches("workspace", new MemorySwitches(false, true));
        assertThat(delivery.rules(review, run("plugin/catalog/src/main/java/CatalogMetadata.java"))).isEmpty();
    }

    @Test
    void aSecondReaderAlsoGetsTheRulesAskedOftenThatTheRulesOfItsPathsCrowdOut()
    {
        for (int number = 1; number <= MemoryDelivery.MAX_RULES + 1; number++) {
            store.save(rule("m" + number, "workspace", "Catalog rule " + number, ImmutableList.of("plugin/catalog/")));
        }
        store.save(rule("m101", "workspace", "Keep comments short.", ImmutableList.of(), 1, 2, 3));
        store.save(rule("m102", "workspace", "Keep refactors in their own commits.", ImmutableList.of(), 1, 2));

        List<Memory> rules = delivery.rules(pullRequestReview("review", "workspace", "owner/repository", 31244, taskId.toString(), NOW),
                run("plugin/catalog/src/main/java/CatalogMetadata.java"));

        assertThat(rules).hasSize(MemoryDelivery.MAX_RULES + 1);
        assertThat(rules.subList(0, MemoryDelivery.MAX_RULES)).allMatch(rule -> rule.title().startsWith("Catalog rule"));
        assertThat(rules.getLast().id()).isEqualTo("m101");
    }

    private void replay(boolean memory, Instant cutoff)
    {
        when(reviews.findReviewByTask(taskId.toString())).thenReturn(Optional.of(new AgentReview("review", "workspace", "owner/repository", OptionalInt.empty(),
                OptionalLong.empty(), taskId.toString(), Optional.empty(), AgentReview.State.OPEN, false, Optional.empty(), Optional.empty(), Optional.empty(), 0,
                NOW, NOW, Optional.empty(), Optional.of(new AgentReview.Replay("replay", 31188, memory, cutoff)))));
    }

    private AgentTask task(String startCommit)
    {
        TaskWorktree worktree = new TaskWorktree(taskId, "workspace", new RepositoryIdentity("owner", "repository"), repository, "shifting/task/" + taskId, startCommit);
        return created(taskId, true, "Development", TitleSource.USER, AgentLaneId.CODEX_CLI, worktree, AgentTaskDefaults.forPermission(AgentPermissionPolicy.AUTO), NOW);
    }

    private AgentTurn turn(boolean memoryOn)
    {
        return AgentTurn.accepted(TurnId.random(), taskId, "turn-" + memoryOn, new AgentTurnSettings(Optional.empty(), Optional.empty(), AgentPermissionPolicy.AUTO,
                Duration.ofHours(1), ImmutableList.of(), Optional.empty(), Optional.empty()).withRepositoryContext(memoryOn), NOW);
    }

    private static ReviewRun run(String file)
    {
        return new ReviewRun("run-1", "review", 1, ReviewRun.Scope.FULL, "main", "a".repeat(40), "a".repeat(40), "b".repeat(40), Optional.empty(),
                Optional.empty(), ImmutableList.of(),
                ImmutableList.of(new DiffFile(file, "modified", 1, 0, "patch")), ImmutableList.of(), ReviewRun.State.RUNNING, Optional.empty(),
                Optional.empty(), ImmutableList.of(), false, ImmutableMap.of(), ImmutableMap.of(), ImmutableList.of(), Optional.empty(), 0, NOW, NOW, Optional.empty());
    }

    private String initialCommit()
            throws IOException
    {
        git.run(repository, "init", "-q");
        write("README.md", "Project\n");
        git.run(repository, "add", "-A");
        assertThat(git.run(repository, ImmutableList.of("-c", "user.name=Test", "-c", "user.email=test@example.com", "commit", "-qm", "Start")).successful()).isTrue();
        return git.run(repository, "rev-parse", "HEAD").output().strip();
    }

    private void write(String path, String content)
            throws IOException
    {
        Path file = repository.resolve(path);
        Files.createDirectories(file.getParent());
        Files.writeString(file, content);
    }
}
