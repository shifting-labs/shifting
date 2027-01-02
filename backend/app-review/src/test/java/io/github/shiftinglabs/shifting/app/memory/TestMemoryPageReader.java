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
import io.github.shiftinglabs.shifting.agent.core.store.AgentTurnStore;
import io.github.shiftinglabs.shifting.app.context.ContextBaseline;
import io.github.shiftinglabs.shifting.app.context.ContextBuildService;
import io.github.shiftinglabs.shifting.app.context.OthersPullRequests;
import io.github.shiftinglabs.shifting.app.context.RepositoryGuidelineReader;
import io.github.shiftinglabs.shifting.app.git.command.GitCommandRunner;
import io.github.shiftinglabs.shifting.app.service.InMemoryAppSettingsStore;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceRepositoryContext;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceRepositoryService;
import io.github.shiftinglabs.shifting.core.domain.RepoRef;
import io.github.shiftinglabs.shifting.core.review.AgentReviewStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.OptionalLong;

import static io.github.shiftinglabs.shifting.app.memory.MemoryFixtures.NOW;
import static io.github.shiftinglabs.shifting.app.memory.MemoryFixtures.rule;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TestMemoryPageReader
{
    private final GitCommandRunner git = new GitCommandRunner();
    private final InMemoryMemoryStore store = new InMemoryMemoryStore();
    private final MemoryService memories = new MemoryService(store, new InMemoryAppSettingsStore(), new ObjectMapper(), Clock.fixed(NOW, ZoneOffset.UTC));
    private final ContextBuildService builds = mock(ContextBuildService.class);
    private final WorkspaceRepositoryService workspaces = mock(WorkspaceRepositoryService.class);
    private final MemoryHarvestService harvests = mock(MemoryHarvestService.class);
    private final FindingOutcomes findings = mock(FindingOutcomes.class);
    private final ChangeOutcomes changes = mock(ChangeOutcomes.class);
    private final GrowthNotes growth = mock(GrowthNotes.class);
    private final MemoryLearning learning = mock(MemoryLearning.class);
    private final MemoryGuides guides = new MemoryGuides(mock(WorkspaceStore.class), workspaces, builds, memories, learning, git, new InMemoryAppSettingsStore(),
            new ObjectMapper(), Clock.fixed(NOW, ZoneOffset.UTC));
    private final MemoryFolds folds = new MemoryFolds(mock(WorkspaceStore.class), builds, memories, learning, new InMemoryAppSettingsStore(), new ObjectMapper(),
            Clock.fixed(NOW, ZoneOffset.UTC));
    private final MemoryPageReader reader = new MemoryPageReader(memories, builds, workspaces, git,
            new RepositoryGuidelineReader(git, mock(AgentReviewStore.class), mock(AgentTurnStore.class), mock(OthersPullRequests.class), workspaces), harvests, guides, folds,
            learning, findings, changes, growth);

    @BeforeEach
    void harvests()
    {
        when(harvests.state("workspace")).thenReturn(MemoryHarvestService.HarvestState.EMPTY);
        when(learning.state("workspace")).thenReturn(MemoryLearning.LearningState.EMPTY);
    }

    @TempDir
    private Path repository;

    @Test
    void flagsScopePathsGoneFromTheMonitoredHeadAndListsTheGuidelinesItCarries()
            throws IOException
    {
        git.run(repository, "init", "-q");
        write("plugin/storage/src/TableWriter.java", "class TableWriter {}\n");
        write("CONTRIBUTING.md", "x".repeat(20 * 1024));
        write(".github/DEVELOPMENT.md", "Run one module with -pl.\n");
        git.run(repository, "add", "-A");
        assertThat(git.run(repository, ImmutableList.of("-c", "user.name=Test", "-c", "user.email=test@example.com", "commit", "-q", "-m", "Initial")).successful()).isTrue();
        String head = git.run(repository, "rev-parse", "HEAD").output().strip();
        when(builds.baseline("workspace")).thenReturn(Optional.of(new ContextBaseline("master", head)));
        when(workspaces.requireReadyRepository("workspace")).thenReturn(new WorkspaceRepositoryContext("workspace", repository, 1, RepoRef.of("owner", "repository"),
                OptionalLong.empty(), RepoRef.of("owner", "repository"), "origin", "origin", "master", ImmutableList.of()));
        store.save(rule("m1", "workspace", "Storage rule", ImmutableList.of("plugin/storage/", "plugin/gone/", "**/Test*.java")));
        store.save(rule("m2", "workspace", "Docs rule", ImmutableList.of("CONTRIBUTING.md", "docs/connector")));
        store.save(rule("m3", "workspace", "Repository rule", ImmutableList.of()));
        store.save(rule("m4", "workspace", "Storage directory rule", ImmutableList.of("plugin/storage", "plugin/gone")));

        MemoryPageReader.MemoryPage page = reader.page("workspace");

        assertThat(page.head()).contains(head);
        assertThat(page.switches()).isEqualTo(MemorySwitches.ON);
        assertThat(page.memories()).extracting(entry -> entry.memory().id()).containsExactly("m4", "m3", "m2", "m1");
        assertThat(page.memories()).extracting(MemoryPageReader.Entry::missingScope)
                .containsExactly(ImmutableList.of("plugin/gone"), ImmutableList.of(), ImmutableList.of("docs/connector"), ImmutableList.of("plugin/gone/"));
        assertThat(page.guidelines()).containsExactly(
                new MemoryPageReader.GuidelineView("CONTRIBUTING.md", 20 * 1024, true, "https://github.com/owner/repository/blob/" + head + "/CONTRIBUTING.md"),
                new MemoryPageReader.GuidelineView(".github/DEVELOPMENT.md", 25, false, "https://github.com/owner/repository/blob/" + head + "/.github/DEVELOPMENT.md"));
        assertThat(page.guides()).isEqualTo(new MemoryPageReader.GuidesView(Optional.empty(), ImmutableList.of(".github/DEVELOPMENT.md", "CONTRIBUTING.md")));

        // The badge counts the memories this page flags: a scope that is gone, or a report.
        assertThat(reader.needs("workspace")).isEqualTo(3);
        memories.report("workspace", "m3", "It no longer holds", "The rule changed", "task");
        assertThat(reader.needs("workspace")).isEqualTo(4);
        when(workspaces.requireReadyRepository("workspace")).thenThrow(new IllegalStateException("The clone is gone"));
        assertThat(reader.needs("workspace")).isEqualTo(1);
    }

    @Test
    void anUnreadableRepositoryStillListsTheMemories()
    {
        store.save(rule("m1", "workspace", "Rule", ImmutableList.of("plugin/")));
        when(builds.baseline("workspace")).thenReturn(Optional.empty());
        MemoryPageReader.MemoryPage page = reader.page("workspace");
        assertThat(page.memories()).singleElement().satisfies(entry -> assertThat(entry.missingScope()).isEmpty());
        assertThat(page.guidelines()).isEmpty();
        assertThat(page.guides().unread()).isEmpty();
        assertThat(page.head()).isEmpty();
    }

    @Test
    void listsTheOutcomeNotesAndShowsNoneWhenTheyCannotBeRead()
    {
        FindingOutcomes.Note note = new FindingOutcomes.Note("findings:low:CHANGE", OutcomeNotes.Kind.CHANGE, "low", 1, 7, 0, 0, true);
        ChangeOutcomes.Note change = new ChangeOutcomes.Note("changes:catalog:KEEP", OutcomeNotes.Kind.KEEP, Optional.of("catalog"), 3, 3, OptionalLong.empty(),
                OptionalLong.empty(), false);
        GrowthNotes.Note grow = new GrowthNotes.Note("grow:catalog", "catalog", "Contributor, rising", false);
        when(findings.notes("workspace")).thenReturn(ImmutableList.of(note));
        when(changes.notes("workspace")).thenReturn(ImmutableList.of(change));
        when(growth.notes("workspace")).thenReturn(ImmutableList.of(grow));
        assertThat(reader.page("workspace").outcomes()).isEqualTo(new MemoryPageReader.Outcomes(ImmutableList.of(note), ImmutableList.of(change), ImmutableList.of(grow)));

        when(findings.notes("workspace")).thenThrow(new IllegalStateException("The review store is closed"));
        assertThat(reader.page("workspace").outcomes()).isEqualTo(new MemoryPageReader.Outcomes(ImmutableList.of(), ImmutableList.of(change), ImmutableList.of(grow)));
    }

    private void write(String path, String content)
            throws IOException
    {
        Path file = repository.resolve(path);
        Files.createDirectories(file.getParent());
        Files.writeString(file, content);
    }
}
