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

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceRepositoryService;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableMap.toImmutableMap;
import static java.util.Objects.requireNonNull;
import static java.util.stream.Collectors.counting;
import static java.util.stream.Collectors.groupingBy;

/**
 * Where agents should coach rather than finish: the areas of the workspace's repository where the user is growing, so the work there
 * stays the user's to learn from. A turn gets the notes of the growing areas it touches; a development turn that has changed nothing yet
 * gets them all, the largest first, so it knows where to explain its choices. Read on each look; a note the user hid stays off the turns.
 */
@Component
public class GrowthNotes
{
    static final int LINES = 3;

    private final GrowingAreas growing;
    private final WorkspaceRepositoryService repositories;
    private final OutcomeNotes notes;

    public GrowthNotes(GrowingAreas growing, WorkspaceRepositoryService repositories, OutcomeNotes notes)
    {
        this.growing = requireNonNull(growing, "growing is null");
        this.repositories = requireNonNull(repositories, "repositories is null");
        this.notes = requireNonNull(notes, "notes is null");
    }

    /**
     * One area the user is growing in.
     *
     * @param key what hiding names: the area
     * @param how its level and trend in words, such as "Contributor, rising"
     * @param hidden whether the user said the note is wrong, so agents no longer get it
     */
    public record Note(String key, String area, String how, boolean hidden)
    {
        public Note
        {
            requireNonNull(key, "key is null");
            requireNonNull(area, "area is null");
            requireNonNull(how, "how is null");
        }

        /** The note as a turn's Memory block carries it. */
        public String line()
        {
            return "Grow · " + area + ": " + how + ".";
        }
    }

    /** Every area of the workspace's repository the user is growing in, the largest share of their recent work first, with the hidden ones. */
    public List<Note> notes(String workspaceId)
    {
        Set<String> hidden = notes.hidden(workspaceId);
        return ChangeOutcomes.repository(repositories, workspaceId).map(growing::of).orElse(ImmutableList.of()).stream()
                .map(area -> new Note("grow:" + area.folder(), area.folder(), area.how(), hidden.contains("grow:" + area.folder())))
                .collect(toImmutableList());
    }

    /**
     * The notes a turn gets: those of the growing areas its changed paths fall in, the most touched first; before a development turn has
     * changed anything, every one, so it knows where to coach. A review always has its change's paths.
     */
    public List<Note> forTurn(String workspaceId, List<String> changed, boolean review)
    {
        List<Note> visible = notes(workspaceId).stream().filter(note -> !note.hidden()).collect(toImmutableList());
        if (changed.isEmpty()) {
            return review ? ImmutableList.of() : visible.stream().limit(LINES).collect(toImmutableList());
        }
        Map<String, Note> byArea = visible.stream().collect(toImmutableMap(Note::area, Function.identity(), (first, ignored) -> first));
        Map<String, Long> touched = changed.stream().flatMap(path -> ChangeOutcomes.area(byArea.keySet(), path).stream())
                .collect(groupingBy(Function.identity(), LinkedHashMap::new, counting()));
        return touched.entrySet().stream().sorted(Map.Entry.<String, Long>comparingByValue().reversed()).map(entry -> byArea.get(entry.getKey()))
                .limit(LINES).collect(toImmutableList());
    }
}
