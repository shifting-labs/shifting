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
package io.github.shiftinglabs.shifting.core.memory;

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.core.context.ContextLimits;
import lombok.AccessLevel;
import lombok.Builder;

import java.nio.file.FileSystems;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.base.Preconditions.checkState;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkRelativePath;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkText;
import static java.util.Objects.requireNonNull;

/**
 * One short rule an agent cannot read from the repository at its commit: a convention maintainers enforce, a way to build or test
 * that the docs don't give, or a specification that governs code, with the paths it applies to and the sources it came from. Agents never change a memory the user owns,
 * and a report flags a memory without editing or hiding it.
 *
 * @param title the situation it covers, so a reader can tell whether it applies before reading the text
 * @param scope path prefixes ending in {@code /}, file paths or globs; empty applies to the whole repository
 * @param version counts changes to the title, text and scope, for optimistic edits
 * @param previous the title, text and scope the last change replaced, one level deep
 * @param delivered how many agent turns received it
 * @param cited how many findings or answers cited it
 */
@Builder(builderClassName = "Draft", builderMethodName = "", toBuilder = true, access = AccessLevel.PRIVATE)
public record Memory(
        String id,
        String workspaceId,
        Kind kind,
        String title,
        String text,
        List<String> scope,
        List<MemorySource> sources,
        Origin origin,
        long version,
        Optional<Previous> previous,
        int delivered,
        int cited,
        List<MemoryReport> reports,
        Instant createdAt,
        Instant updatedAt)
{
    public static final int MAX_TITLE = 80;
    public static final int MAX_TEXT_BYTES = 600;
    public static final int MAX_SCOPE = 8;
    // A fold keeps every source of the rules it merges.
    public static final int MAX_SOURCES = 24;
    public static final int MAX_REPORTS = 8;
    private static final int MAX_SCOPE_PATH = 300;
    private static final Pattern ID = Pattern.compile("m[1-9][0-9]{0,17}");

    /** RULE: what to do or avoid, when, and why. RECIPE: how to build, test or run something here, with the command. SPEC: a specification that governs code. */
    public enum Kind
    {
        RULE,
        RECIPE,
        SPEC,
    }

    public Memory
    {
        requireNonNull(id, "id is null");
        checkArgument(ID.matcher(id).matches(), "memory id %s is not m followed by a number", id);
        checkText(workspaceId, "workspaceId");
        requireNonNull(kind, "kind is null");
        checkTitle(title);
        checkMemoryText(text);
        scope = checkScope(scope);
        sources = ImmutableList.copyOf(sources);
        checkArgument(!sources.isEmpty() && sources.size() <= MAX_SOURCES, "a memory has 1 to %s sources", MAX_SOURCES);
        requireNonNull(origin, "origin is null");
        checkArgument(version >= 1, "version must be positive");
        requireNonNull(previous, "previous is null");
        checkArgument(delivered >= 0 && cited >= 0, "counts must not be negative");
        reports = ImmutableList.copyOf(reports);
        checkArgument(reports.size() <= MAX_REPORTS, "a memory keeps at most %s reports", MAX_REPORTS);
        requireNonNull(createdAt, "createdAt is null");
        requireNonNull(updatedAt, "updatedAt is null");
    }

    public boolean repositoryWide()
    {
        return scope.isEmpty();
    }

    /**
     * How closely the scope matches a repository path: the length of the longest scope entry that covers it, or empty when none
     * does. A directory path also matches the entries under it, so searching a directory finds what applies inside it.
     */
    public OptionalInt match(String path)
    {
        return scope.stream().filter(entry -> covers(entry, path)).mapToInt(String::length).max();
    }

    private static boolean covers(String entry, String path)
    {
        if (entry.chars().anyMatch(character -> character == '*' || character == '?' || character == '[' || character == '{')) {
            try {
                return FileSystems.getDefault().getPathMatcher("glob:" + entry).matches(Path.of(path));
            }
            // An invalid glob or path matches nothing.
            catch (IllegalArgumentException ignored) {
                return false;
            }
        }
        String directoryEntry = entry.endsWith("/") ? entry : entry + "/";
        String directoryPath = path.endsWith("/") ? path : path + "/";
        return directoryPath.equals(directoryEntry) || path.startsWith(directoryEntry) || entry.startsWith(directoryPath);
    }

    /** The user's edit makes the memory theirs and settles its reports: they read it before changing it. */
    public Memory edited(String newTitle, String newText, Instant at)
    {
        return changed(newTitle, newText, scope, at, memory -> {
            memory.origin = Origin.USER_EDIT;
            memory.reports = ImmutableList.of();
        });
    }

    /** Swaps the title, text and scope with the ones the last change replaced, so a second restore undoes the first. */
    public Memory restored(Instant at)
    {
        Previous replaced = previous.orElseThrow(() -> new IllegalStateException("Memory " + id + " has no previous version"));
        Origin restorer = origin.user() ? origin : Origin.USER_EDIT;
        return changed(replaced.title(), replaced.text(), replaced.scope(), at, memory -> memory.origin = restorer);
    }

    /** An agent saw the rule again: the new sources are added, oldest kept first, up to {@link #MAX_SOURCES}; the text stays. */
    public Memory withSources(List<MemorySource> added, Instant at)
    {
        checkState(!origin.user(), "Memory %s is the user's; agents never change it", id);
        List<MemorySource> merged = Stream.concat(sources.stream(), added.stream().filter(source -> sources.stream().noneMatch(kept -> kept.key().equals(source.key()))))
                .limit(MAX_SOURCES).collect(ImmutableList.toImmutableList());
        return edit(at, memory -> memory.sources = merged);
    }

    /**
     * A newer source overrides the rule: the title, text and scope are replaced, the old ones kept as the previous version, and the sources
     * stay. The new words rest on the added sources, so when the memory has no room left the oldest earlier ones make way for them;
     * otherwise a replay would date the new words by the old sources.
     */
    public Memory replaced(String newTitle, String newText, List<String> newScope, List<MemorySource> added, Instant at)
    {
        checkState(!origin.user(), "Memory %s is the user's; agents never change it", id);
        List<MemorySource> earlier = sources.stream().filter(source -> added.stream().noneMatch(cited -> cited.key().equals(source.key())))
                .collect(ImmutableList.toImmutableList());
        List<MemorySource> kept = Stream.concat(earlier.stream().skip(Math.max(0, earlier.size() + added.size() - MAX_SOURCES)), added.stream())
                .limit(MAX_SOURCES).collect(ImmutableList.toImmutableList());
        return changed(newTitle, newText, newScope, at, memory -> {
            memory.sources = kept;
            memory.reports = ImmutableList.of();
        });
    }

    /** An agent changes where a memory it saved applies; the scope it replaces is kept as the previous version. */
    public Memory rescoped(List<String> newScope, Instant at)
    {
        checkState(!origin.user(), "Memory %s is the user's; agents never change it", id);
        return changed(title, text, newScope, at, memory -> {});
    }

    /**
     * Keeps the newest reports: the memory stays flagged until the user keeps, edits or deletes it. A report changes no words, so the update
     * time stays as it was; replays read it as the time of the user's last edit.
     */
    public Memory reported(MemoryReport report)
    {
        List<MemoryReport> kept = ImmutableList.<MemoryReport>builder().addAll(reports.size() < MAX_REPORTS ? reports : reports.subList(1, reports.size()))
                .add(report).build();
        return edit(updatedAt, memory -> memory.reports = kept);
    }

    /** The user read the reports and keeps the memory as it is, its update time included. */
    public Memory kept()
    {
        return edit(updatedAt, memory -> memory.reports = ImmutableList.of());
    }

    /** The memory with only the reports written before the instant, as a replay with that cutoff could have known it. */
    public Memory reportedBefore(Instant cutoff)
    {
        List<MemoryReport> known = reports.stream().filter(report -> report.at().isBefore(cutoff)).collect(ImmutableList.toImmutableList());
        return edit(updatedAt, memory -> memory.reports = known);
    }

    /** A new version with this title, text and scope, the current ones kept as the previous version. */
    private Memory changed(String newTitle, String newText, List<String> newScope, Instant at, Consumer<Draft> edits)
    {
        return edit(at, memory -> {
            memory.title = newTitle;
            memory.text = newText;
            memory.scope = newScope;
            memory.version = version + 1;
            memory.previous = Optional.of(new Previous(title, text, scope));
            edits.accept(memory);
        });
    }

    private Memory edit(Instant at, Consumer<Draft> edits)
    {
        Draft draft = toBuilder();
        draft.updatedAt = at;
        edits.accept(draft);
        return draft.build();
    }

    public static void checkTitle(String title)
    {
        requireNonNull(title, "title is null");
        checkArgument(!title.isBlank() && title.codePointCount(0, title.length()) <= MAX_TITLE, "memory title must have 1 to %s characters", MAX_TITLE);
        checkArgument(title.chars().noneMatch(Character::isISOControl), "memory title is one line");
    }

    /** A title cut from longer words, such as a finding's title or an address: whole words up to {@value #MAX_TITLE} characters, marked when cut. */
    public static String titleFrom(String words)
    {
        String line = words.replaceAll("[\\s\\p{Cc}]+", " ").strip();
        if (line.codePointCount(0, line.length()) <= MAX_TITLE) {
            return line;
        }
        String cut = line.substring(0, line.offsetByCodePoints(0, MAX_TITLE - 1));
        int space = cut.lastIndexOf(' ');
        return (space > MAX_TITLE / 2 ? cut.substring(0, space) : cut).replaceAll("[\\s,;:.]+$", "") + "…";
    }

    public static void checkMemoryText(String text)
    {
        ContextLimits.text(text, "memory text", MAX_TEXT_BYTES);
        checkArgument(text.indexOf('\n') < 0 && text.indexOf('\r') < 0, "memory text is one paragraph without line breaks");
    }

    public static List<String> checkScope(List<String> scope)
    {
        List<String> paths = ImmutableList.copyOf(scope);
        ContextLimits.unique(paths, "scope", MAX_SCOPE);
        for (String path : paths) {
            checkRelativePath(path, "scope path", MAX_SCOPE_PATH);
        }
        return paths;
    }

    /**
     * Who saved the memory.
     *
     * @param user whether the user saved or edited it; agents never change such a memory
     * @param description what saved it, as the Memory page states it
     * @param taskId the agent task that saved it, when an agent did
     */
    public record Origin(boolean user, String description, Optional<String> taskId)
    {
        public static final Origin USER_EDIT = new Origin(true, "Edited by you", Optional.empty());

        public Origin
        {
            checkText(description, "origin description");
            requireNonNull(taskId, "taskId is null");
            checkArgument(!user || taskId.isEmpty(), "a memory the user saved has no saving task");
        }
    }

    public record Previous(String title, String text, List<String> scope)
    {
        public Previous
        {
            checkTitle(title);
            checkMemoryText(text);
            scope = checkScope(scope);
        }
    }
}
