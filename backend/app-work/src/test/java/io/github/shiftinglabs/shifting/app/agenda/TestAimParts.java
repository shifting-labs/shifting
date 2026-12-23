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
package io.github.shiftinglabs.shifting.app.agenda;

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.app.activity.AreaProfiles;
import io.github.shiftinglabs.shifting.app.agent.runtime.LaneAgents;
import io.github.shiftinglabs.shifting.app.git.command.GitCommandRunner;
import io.github.shiftinglabs.shifting.app.service.ai.TextOnlyHelper;
import io.github.shiftinglabs.shifting.app.service.settings.ModelSettingsService;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TestAimParts
{
    private static final List<String> FILES = ImmutableList.of("engine/planner/SortOrder.java", "engine/planner/join/JoinRule.java", "engine/planner/TestSortOrder.java",
            "engine/exchange/Buffer.java", "engine/README.md");

    private final AreaProfiles profiles = mock(AreaProfiles.class);
    private final AimParts parts = new AimParts(mock(WorkspaceStore.class), profiles, mock(GitCommandRunner.class), mock(ModelSettingsService.class), mock(LaneAgents.class),
            mock(TextOnlyHelper.class), AgendaFixtures.mapper());

    @Test
    void keepsOnlyShortNamesWithFilesThatExist()
    {
        assertThat(parts.parts("""
                ```json
                {"parts": [
                  {"name": "Sort order", "paths": ["SortOrder", "SortedRows"]},
                  {"name": "sort order", "paths": ["planner"]},
                  {"name": "Joins", "paths": ["engine/planner/join/"]},
                  {"name": "Window functions", "paths": ["WindowRule", "er"]},
                  {"name": "Everything there is to know here", "paths": ["engine"]},
                  {"name": " ", "paths": ["engine"]},
                  {"name": "No paths"},
                  null]}
                ```""", FILES)).containsExactly(new Aim.Part("Sort order", ImmutableList.of("SortOrder")), new Aim.Part("Joins", ImmutableList.of("engine/planner/join/")));
        assertThat(parts.parts("I could not find any parts.", FILES)).isEmpty();
    }

    @Test
    void readsNamesOnlyAndShowsTheFoldersTheAimNamesFirst()
    {
        assertThat(AimParts.facts(new Aim("owner/repo:engine", "Know everything about the planner", ImmutableList.of()), FILES)).isEqualTo("""
                Aim: Know everything about the planner
                Area: owner/repo:engine

                Folders, with how many files each has:
                - engine/planner (1): SortOrder.java
                - engine/planner/join (1): JoinRule.java
                - engine (1): README.md
                - engine/exchange (1): Buffer.java
                """);
    }

    @Test
    void refusesANewPartNoFileBelongsToAndKeepsASavedOneWhoseFilesMoved()
    {
        when(profiles.changedPaths("owner/repo")).thenReturn(FILES);
        Aim.Part named = new Aim.Part("Sort order", ImmutableList.of());
        Aim.Part moved = new Aim.Part("Old rules", ImmutableList.of("OldRule"));
        Aim aim = new Aim("owner/repo:engine", "Know the planner", ImmutableList.of(named, moved));

        parts.check(ImmutableList.of(aim), ImmutableList.of(new Aim("owner/repo:engine", "Know the planner", ImmutableList.of(moved))));
        assertThatIllegalArgumentException().isThrownBy(() -> parts.check(ImmutableList.of(aim), ImmutableList.of()))
                .withMessage("No file there is named like “Old rules”. Try a word from its files");
        assertThatIllegalArgumentException().isThrownBy(() -> parts.check(ImmutableList.of(aim, aim), ImmutableList.of(aim))).withMessage("An area has one aim");
    }
}
