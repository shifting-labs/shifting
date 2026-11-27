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
import io.github.shiftinglabs.shifting.app.memory.GrowingAreas.Growing;
import io.github.shiftinglabs.shifting.app.service.InMemoryAppSettingsStore;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceException;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceRepositoryContext;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceRepositoryService;
import io.github.shiftinglabs.shifting.core.domain.RepoRef;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.OptionalLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TestGrowthNotes
{
    private final GrowingAreas growing = mock(GrowingAreas.class);
    private final WorkspaceRepositoryService workspaces = mock(WorkspaceRepositoryService.class);
    private final OutcomeNotes notes = new OutcomeNotes(new InMemoryAppSettingsStore(), new ObjectMapper());
    private final GrowthNotes growth = new GrowthNotes(growing, workspaces, notes);

    @BeforeEach
    void repository()
    {
        when(workspaces.requireLocalRepository("workspace")).thenReturn(new WorkspaceRepositoryContext("workspace", Path.of("/managed/repo"), 1,
                RepoRef.of("someone", "repo"), OptionalLong.empty(), RepoRef.of("owner", "repo"), "origin", "upstream", "main", ImmutableList.of()));
        when(growing.of("owner/repo")).thenReturn(ImmutableList.of(new Growing("plugin/storage", "Contributor, rising"), new Growing("catalog", "New, just started"),
                new Growing("plugin/storage/cache", "New, just started"), new Growing("docs", "Regular, rising")));
    }

    @Test
    void notesEachAreaOfTheMonitoredRepositoryTheUserIsGrowingIn()
    {
        assertThat(growth.notes("workspace")).extracting(GrowthNotes.Note::key)
                .containsExactly("grow:plugin/storage", "grow:catalog", "grow:plugin/storage/cache", "grow:docs");
        assertThat(growth.notes("workspace").getFirst().line()).isEqualTo("Grow · plugin/storage: Contributor, rising.");
    }

    @Test
    void aTurnGetsTheGrowingAreasItTouchesOrTheLargestBeforeItChangesAnything()
    {
        // Before a development turn changes a file it gets the three largest; a review always has its change's paths.
        assertThat(growth.forTurn("workspace", ImmutableList.of(), false)).extracting(GrowthNotes.Note::area)
                .containsExactly("plugin/storage", "catalog", "plugin/storage/cache");
        assertThat(growth.forTurn("workspace", ImmutableList.of(), true)).isEmpty();
        // The deepest area each path falls in, the most touched first.
        assertThat(growth.forTurn("workspace", ImmutableList.of("catalog/Catalog.java", "plugin/storage/cache/Cache.java", "plugin/storage/cache/Evict.java", "README.md"),
                true)).extracting(GrowthNotes.Note::area).containsExactly("plugin/storage/cache", "catalog");

        notes.hide("workspace", "grow:catalog", true);
        assertThat(growth.forTurn("workspace", ImmutableList.of("catalog/Catalog.java"), false)).isEmpty();
        assertThat(growth.notes("workspace").get(1).hidden()).isTrue();
    }

    @Test
    void aWorkspaceWithoutItsCheckoutHasNone()
    {
        when(workspaces.requireLocalRepository("new")).thenThrow(WorkspaceException.class);
        assertThat(growth.notes("new")).isEmpty();
        assertThat(growth.forTurn("new", ImmutableList.of(), false)).isEmpty();
    }
}
