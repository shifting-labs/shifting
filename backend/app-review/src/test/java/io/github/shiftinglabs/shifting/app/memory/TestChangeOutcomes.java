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
import io.github.shiftinglabs.shifting.app.memory.ChangeOutcomes.Note;
import io.github.shiftinglabs.shifting.app.memory.OutcomeNotes.Kind;
import io.github.shiftinglabs.shifting.app.service.InMemoryAppSettingsStore;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceException;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceRepositoryContext;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceRepositoryService;
import io.github.shiftinglabs.shifting.core.domain.Gain;
import io.github.shiftinglabs.shifting.core.domain.GainRecord;
import io.github.shiftinglabs.shifting.core.domain.RepoRef;
import io.github.shiftinglabs.shifting.core.store.GainStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.OptionalLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TestChangeOutcomes
{
    private static final Instant NOW = Instant.parse("2026-11-25T09:00:00Z");

    private final GainStore gains = mock(GainStore.class);
    private final WorkspaceRepositoryService workspaces = mock(WorkspaceRepositoryService.class);
    private final OutcomeNotes notes = new OutcomeNotes(new InMemoryAppSettingsStore(), new ObjectMapper());
    private final ChangeOutcomes changes = new ChangeOutcomes(gains, workspaces, notes, Clock.fixed(NOW, ZoneOffset.UTC));

    @BeforeEach
    void log()
    {
        when(workspaces.requireLocalRepository("workspace")).thenReturn(new WorkspaceRepositoryContext("workspace", Path.of("/managed/repo"), 1,
                RepoRef.of("someone", "repo"), OptionalLong.empty(), RepoRef.of("owner", "repo"), "origin", "upstream", "main", ImmutableList.of()));
        when(gains.all()).thenReturn(ImmutableList.of(
                // plugin/storage: two of the latest five needed more, one with two extra rounds and one with a failed check fixed.
                merged("owner/repo:plugin/storage", 1, 0, 0, 100), merged("owner/repo:plugin/storage", 2, 2, 0, 640),
                merged("owner/repo:plugin/storage", 3, 0, 1, 700), merged("owner/repo:plugin/storage", 4, 0, 0, 200),
                merged("owner/repo:plugin/storage", 5, 0, 0, 300),
                // catalog: three of three merged after the first round, in any letter case of the repository.
                merged("owner/repo:catalog", 6, 0, 0, 50), merged("Owner/Repo:catalog", 7, 0, 0, 60), merged("owner/repo:catalog", 8, 0, 0, 70),
                // docs: too few to go on; connectors: one extra round each leans neither way; a root change counts for the repository only.
                merged("owner/repo:docs", 9, 0, 0, 10), merged("owner/repo:docs", 10, 0, 0, 20),
                merged("owner/repo:connectors", 11, 1, 0, 30), merged("owner/repo:connectors", 12, 1, 0, 40), merged("owner/repo:connectors", 13, 1, 0, 80),
                merged("owner/repo", 14, 0, 0, 90),
                // Another repository's change, a review the user did, and a change merged before the window count nowhere.
                merged("owner/other:plugin/storage", 1, 3, 2, 900), merged("owner/repo:catalog", 91, 4, 1, 999),
                new GainRecord("owner/repo:catalog", new Gain(Gain.Kind.UNBLOCKED, NOW.minus(Duration.ofDays(1)), "owner/repo#4022", "A review", Optional.of("owner/repo"),
                        2, Optional.of(new Gain.Facts(500, 3, 3, 0)), Optional.empty()))));
    }

    @Test
    void notesTheRepositoryAndEachAreaFromHowTheirMergedChangesWent()
    {
        assertThat(changes.notes("workspace")).containsExactly(
                new Note("changes::CHANGE", Kind.CHANGE, Optional.empty(), 2, 5, OptionalLong.of(670), OptionalLong.of(65), false),
                new Note("changes:plugin/storage:CHANGE", Kind.CHANGE, Optional.of("plugin/storage"), 2, 5, OptionalLong.of(670), OptionalLong.of(200), false),
                new Note("changes:catalog:KEEP", Kind.KEEP, Optional.of("catalog"), 3, 3, OptionalLong.empty(), OptionalLong.empty(), false));
        assertThat(changes.notes("workspace").get(1).line()).isEqualTo("Change · plugin/storage: 2 of the last 5 changes needed 2 or more extra review rounds "
                + "or a failed check fixed; they had a median of 670 changed lines, the others 200.");
        assertThat(changes.notes("workspace").get(2).line())
                .isEqualTo("Keep doing · catalog: 3 of the last 3 changes merged after the first review round, with no failed check to fix.");
    }

    @Test
    void aTurnGetsTheNotesOfTheAreasItChangesOrTheRepositorysOtherwise()
    {
        assertThat(changes.forTurn("workspace", ImmutableList.of())).extracting(Note::key).containsExactly("changes::CHANGE");
        assertThat(changes.forTurn("workspace", ImmutableList.of("catalog/Catalog.java", "plugin/storage/src/Writer.java", "plugin/storage/src/Reader.java", "README.md")))
                .extracting(Note::key).containsExactly("changes:plugin/storage:CHANGE", "changes:catalog:KEEP");
        assertThat(changes.forTurn("workspace", ImmutableList.of("docs/guide.md"))).extracting(Note::key).containsExactly("changes::CHANGE");

        notes.hide("workspace", "changes:plugin/storage:CHANGE", true);
        assertThat(changes.forTurn("workspace", ImmutableList.of("plugin/storage/src/Writer.java"))).extracting(Note::key).containsExactly("changes::CHANGE");
        assertThat(changes.notes("workspace").get(1).hidden()).isTrue();
    }

    @Test
    void aWorkspaceWithoutItsCheckoutHasNoNotes()
    {
        when(workspaces.requireLocalRepository("new")).thenThrow(WorkspaceException.class);
        assertThat(changes.notes("new")).isEmpty();
        assertThat(changes.forTurn("new", ImmutableList.of("plugin/storage/src/Writer.java"))).isEmpty();
    }

    private static GainRecord merged(String area, int daysAgo, int rounds, int repairs, int lines)
    {
        return new GainRecord(area, new Gain(Gain.Kind.SHIPPED, NOW.minus(Duration.ofDays(daysAgo)), "owner/repo#" + (4000 + daysAgo), "A change", Optional.of("owner/repo"), 3,
                Optional.of(new Gain.Facts(lines, 1, rounds, repairs)), Optional.empty()));
    }
}
