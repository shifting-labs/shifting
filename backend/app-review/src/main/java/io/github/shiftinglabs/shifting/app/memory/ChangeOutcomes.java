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
import io.github.shiftinglabs.shifting.app.memory.OutcomeNotes.Kind;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceException;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceRepositoryService;
import io.github.shiftinglabs.shifting.core.domain.Gain;
import io.github.shiftinglabs.shifting.core.domain.GainRecord;
import io.github.shiftinglabs.shifting.core.store.GainStore;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Stream;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static java.util.Comparator.comparing;
import static java.util.Comparator.comparingInt;
import static java.util.Objects.requireNonNull;
import static java.util.stream.Collectors.counting;
import static java.util.stream.Collectors.groupingBy;
import static java.util.stream.Collectors.toList;
import static java.util.stream.Collectors.toMap;

/**
 * What development tasks learn from how the user's merged changes went in a workspace's repository: for the repository and each area,
 * how many of the last 90 days' changes merged after the first review round with no failed check to fix, and how many of the five
 * latest needed two or more extra rounds or a fix. A change counts in the area the gain log keeps for it. Read from the log on each
 * look; three changes in an area are enough to go on, and recent trouble says change before a good record says keep doing.
 */
@Component
public class ChangeOutcomes
{
    static final Duration WINDOW = Duration.ofDays(90);
    static final int EVIDENCE = 3;
    static final int RECENT = 5;
    private static final int ROUGH = 2;
    private static final int SIZES = 2;
    static final int LINES = 3;

    private final GainStore gains;
    private final WorkspaceRepositoryService repositories;
    private final OutcomeNotes notes;
    private final Clock clock;

    public ChangeOutcomes(GainStore gains, WorkspaceRepositoryService repositories, OutcomeNotes notes, Clock clock)
    {
        this.gains = requireNonNull(gains, "gains is null");
        this.repositories = requireNonNull(repositories, "repositories is null");
        this.notes = requireNonNull(notes, "notes is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    /**
     * How one area's merged changes went, or the repository's when there is no area.
     *
     * @param key what hiding names: the area and the kind, so a note that turns the other way shows again
     * @param count for keep doing, the changes that merged after the first round with nothing to fix; for change, the latest that needed more
     * @param of every change counted, or the latest five
     * @param roughLines for change, the median size of every change that needed more, when two of each can be compared
     * @param otherLines the median size of the others
     * @param hidden whether the user said the note is wrong, so tasks no longer get it
     */
    public record Note(String key, Kind kind, Optional<String> area, int count, int of, OptionalLong roughLines, OptionalLong otherLines, boolean hidden)
    {
        public Note
        {
            requireNonNull(key, "key is null");
            requireNonNull(kind, "kind is null");
            requireNonNull(area, "area is null");
            checkArgument(count > 0 && count <= of, "count must be within of");
            requireNonNull(roughLines, "roughLines is null");
            requireNonNull(otherLines, "otherLines is null");
        }

        /** The note as a development turn's Memory block carries it. */
        public String line()
        {
            String where = area.orElse("this repository");
            if (kind == Kind.KEEP) {
                return "Keep doing · " + where + ": " + count + " of the last " + of + " changes merged after the first review round, with no failed check to fix.";
            }
            String sizes = roughLines.isPresent() ? "; they had a median of " + roughLines.getAsLong() + " changed lines, the others " + otherLines.getAsLong() : "";
            return "Change · " + where + ": " + count + " of the last " + of + " changes needed 2 or more extra review rounds or a failed check fixed" + sizes + ".";
        }
    }

    /** The repository's note, then each area's, those that say change first, busiest first; with the ones the user hid. */
    public List<Note> notes(String workspaceId)
    {
        Optional<String> repository = repository(repositories, workspaceId);
        if (repository.isEmpty()) {
            return ImmutableList.of();
        }
        String prefix = repository.orElseThrow().toLowerCase(Locale.ROOT);
        Instant since = clock.instant().minus(WINDOW);
        // ponytail: reads the whole gain log, hundreds of rows; query by time if it grows to tens of thousands.
        List<GainRecord> merged = gains.all().stream()
                .filter(record -> record.gain().kind() == Gain.Kind.SHIPPED && record.gain().facts().isPresent() && !record.gain().at().isBefore(since))
                .filter(record -> record.area().toLowerCase(Locale.ROOT).equals(prefix) || record.area().toLowerCase(Locale.ROOT).startsWith(prefix + ":"))
                .sorted(comparing((GainRecord record) -> record.gain().at()).reversed())
                .collect(toImmutableList());
        Set<String> hidden = notes.hidden(workspaceId);
        Map<String, List<GainRecord>> areas = merged.stream().filter(record -> record.area().indexOf(':') >= 0)
                .collect(groupingBy(record -> record.area().substring(record.area().indexOf(':') + 1), LinkedHashMap::new, toList()));
        Stream<Note> byArea = areas.entrySet().stream().flatMap(entry -> note(Optional.of(entry.getKey()), entry.getValue(), hidden).stream())
                .sorted(comparing((Note note) -> note.kind() == Kind.KEEP).thenComparing(Note::of, Comparator.reverseOrder()));
        return Stream.concat(note(Optional.empty(), merged, hidden).stream(), byArea).collect(toImmutableList());
    }

    /**
     * The notes a development turn gets: those of the areas its changed paths fall in, the most touched first, or the repository's when it
     * has changed nothing yet or nothing in an area with a note; never one the user hid.
     */
    public List<Note> forTurn(String workspaceId, List<String> changed)
    {
        List<Note> visible = notes(workspaceId).stream().filter(note -> !note.hidden()).collect(toImmutableList());
        Map<String, Note> byArea = visible.stream().filter(note -> note.area().isPresent())
                .collect(toMap(note -> note.area().orElseThrow(), Function.identity()));
        Map<String, Long> touched = changed.stream().flatMap(path -> area(byArea.keySet(), path).stream())
                .collect(groupingBy(Function.identity(), LinkedHashMap::new, counting()));
        List<Note> matched = touched.entrySet().stream().sorted(Map.Entry.<String, Long>comparingByValue().reversed())
                .map(entry -> byArea.get(entry.getKey())).limit(LINES).collect(toImmutableList());
        return matched.isEmpty() ? visible.stream().filter(note -> note.area().isEmpty()).collect(toImmutableList()) : matched;
    }

    /** The deepest area a path falls in. */
    static Optional<String> area(Collection<String> areas, String path)
    {
        return areas.stream().filter(area -> path.startsWith(area + "/")).max(comparingInt(String::length));
    }

    private static Optional<Note> note(Optional<String> area, List<GainRecord> merged, Set<String> hidden)
    {
        if (merged.size() < EVIDENCE) {
            return Optional.empty();
        }
        List<Gain.Facts> facts = merged.stream().map(record -> record.gain().facts().orElseThrow()).collect(toImmutableList());
        int recent = Math.min(RECENT, facts.size());
        int rough = (int) facts.stream().limit(RECENT).filter(ChangeOutcomes::rough).count();
        String where = "changes:" + area.orElse("") + ":";
        if (rough >= ROUGH) {
            List<Long> roughLines = lines(facts, true);
            List<Long> otherLines = lines(facts, false);
            boolean sizes = roughLines.size() >= SIZES && otherLines.size() >= SIZES;
            return Optional.of(new Note(where + Kind.CHANGE, Kind.CHANGE, area, rough, recent, sizes ? OptionalLong.of(median(roughLines)) : OptionalLong.empty(),
                    sizes ? OptionalLong.of(median(otherLines)) : OptionalLong.empty(), hidden.contains(where + Kind.CHANGE)));
        }
        int smooth = (int) facts.stream().filter(fact -> fact.rounds() == 0 && fact.repairs() == 0).count();
        if (smooth * 3 >= facts.size() * 2) {
            return Optional.of(new Note(where + Kind.KEEP, Kind.KEEP, area, smooth, facts.size(), OptionalLong.empty(), OptionalLong.empty(),
                    hidden.contains(where + Kind.KEEP)));
        }
        return Optional.empty();
    }

    /** Needed two or more review rounds after the first, or a failed check fixed before it merged. */
    private static boolean rough(Gain.Facts facts)
    {
        return facts.rounds() >= 2 || facts.repairs() >= 1;
    }

    private static List<Long> lines(List<Gain.Facts> facts, boolean rough)
    {
        return facts.stream().filter(fact -> rough(fact) == rough).map(fact -> (long) fact.changedLines()).sorted().collect(toImmutableList());
    }

    private static long median(List<Long> sorted)
    {
        int middle = sorted.size() / 2;
        return sorted.size() % 2 == 1 ? sorted.get(middle) : (sorted.get(middle - 1) + sorted.get(middle)) / 2;
    }

    /** The repository a workspace monitors, as owner/name, once its checkout exists. */
    static Optional<String> repository(WorkspaceRepositoryService repositories, String workspaceId)
    {
        try {
            return Optional.of(repositories.requireLocalRepository(workspaceId).monitoredRepository().fullName());
        }
        catch (WorkspaceException notReady) {
            // A workspace without its checkout has no repository to name yet, so no note.
            return Optional.empty();
        }
    }
}
