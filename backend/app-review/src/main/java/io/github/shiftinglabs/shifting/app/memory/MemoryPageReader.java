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
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.app.context.ContextBaseline;
import io.github.shiftinglabs.shifting.app.context.ContextBuildService;
import io.github.shiftinglabs.shifting.app.context.RepositoryGuidelineReader;
import io.github.shiftinglabs.shifting.app.git.command.GitCommandRunner;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceRepositoryContext;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceRepositoryService;
import io.github.shiftinglabs.shifting.core.memory.Memory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static java.util.Objects.requireNonNull;

/**
 * What the Memory page shows: the memories with the scope paths gone from the monitored branch head, the switches, the guideline files
 * every turn reads, the guides reads, the folds, daily learning, and the outcome notes reviews and development tasks get. Local reads only; a read
 * that fails leaves its part empty.
 */
@Component
public class MemoryPageReader
{
    private static final Duration TIMEOUT = Duration.ofSeconds(10);
    private static final int LISTING_BYTES = 4 * 1024 * 1024;
    private static final Logger log = LoggerFactory.getLogger(MemoryPageReader.class);

    private final MemoryService memories;
    private final ContextBuildService builds;
    private final WorkspaceRepositoryService repositories;
    private final GitCommandRunner git;
    private final RepositoryGuidelineReader guidelines;
    private final MemoryHarvestService harvests;
    private final MemoryGuides guides;
    private final MemoryFolds folds;
    private final MemoryLearning learning;
    private final FindingOutcomes findings;
    private final ChangeOutcomes changes;
    private final GrowthNotes growth;

    public MemoryPageReader(MemoryService memories, ContextBuildService builds, WorkspaceRepositoryService repositories, GitCommandRunner git,
            RepositoryGuidelineReader guidelines, MemoryHarvestService harvests, MemoryGuides guides, MemoryFolds folds, MemoryLearning learning, FindingOutcomes findings,
            ChangeOutcomes changes, GrowthNotes growth)
    {
        this.memories = requireNonNull(memories, "memories is null");
        this.builds = requireNonNull(builds, "builds is null");
        this.repositories = requireNonNull(repositories, "repositories is null");
        this.git = requireNonNull(git, "git is null");
        this.guidelines = requireNonNull(guidelines, "guidelines is null");
        this.harvests = requireNonNull(harvests, "harvests is null");
        this.guides = requireNonNull(guides, "guides is null");
        this.folds = requireNonNull(folds, "folds is null");
        this.learning = requireNonNull(learning, "learning is null");
        this.findings = requireNonNull(findings, "findings is null");
        this.changes = requireNonNull(changes, "changes is null");
        this.growth = requireNonNull(growth, "growth is null");
    }

    public MemoryPage page(String workspaceId)
    {
        List<Memory> list = memories.list(workspaceId);
        Optional<String> head = builds.baseline(workspaceId).map(ContextBaseline::sha);
        Set<String> missing = ImmutableSet.of();
        List<GuidelineView> files = ImmutableList.of();
        List<String> unread = ImmutableList.of();
        if (head.isPresent()) {
            try {
                WorkspaceRepositoryContext workspace = repositories.requireReadyRepository(workspaceId);
                missing = missing(workspace, head.orElseThrow(), list);
                String blob = "https://github.com/" + workspace.monitoredRepository().fullName() + "/blob/" + head.orElseThrow() + "/";
                files = guidelines.files(workspace.repository(), head.orElseThrow()).stream()
                        .map(file -> new GuidelineView(file.path(), file.bytes(), file.cut(), blob + file.path()))
                        .collect(toImmutableList());
                unread = guides.unread(workspaceId, workspace.repository(), head.orElseThrow());
            }
            catch (RuntimeException failure) {
                log.warn("The Memory page of workspace {} shows no scope checks or guidelines", workspaceId, failure);
            }
        }
        Set<String> gone = missing;
        MemoryHarvestService.HarvestState harvest = harvests.state(workspaceId);
        MemoryLearning.LearningState daily = learning.state(workspaceId);
        return new MemoryPage(list.stream().map(memory -> new Entry(memory, memory.scope().stream().filter(gone::contains).collect(toImmutableList())))
                .collect(toImmutableList()), memories.switches(workspaceId), files, head,
                new HarvestView(harvest.cursor(), harvest.last(), daily.learnedThrough(), daily.skipped()),
                new GuidesView(guides.state(workspaceId).last(), unread), folds.view(workspaceId),
                new Outcomes(notes(workspaceId, findings::notes), notes(workspaceId, changes::notes), notes(workspaceId, growth::notes)));
    }

    /** How many memories need the user: someone reported them wrong, or part of their scope is gone from the monitored branch head. */
    public long needs(String workspaceId)
    {
        List<Memory> list = memories.list(workspaceId);
        Set<String> gone = builds.baseline(workspaceId).map(head -> gone(workspaceId, head.sha(), list)).orElseGet(ImmutableSet::of);
        return list.stream().filter(memory -> !memory.reports().isEmpty() || memory.scope().stream().anyMatch(gone::contains)).count();
    }

    private Set<String> gone(String workspaceId, String head, List<Memory> list)
    {
        try {
            return missing(repositories.requireReadyRepository(workspaceId), head, list);
        }
        catch (RuntimeException failure) {
            log.warn("The memory count of workspace {} leaves out scope checks", workspaceId, failure);
            return ImmutableSet.of();
        }
    }

    private <T> List<T> notes(String workspaceId, Function<String, List<T>> read)
    {
        try {
            return read.apply(workspaceId);
        }
        catch (RuntimeException failure) {
            log.warn("The Memory page of workspace {} leaves out some outcome notes", workspaceId, failure);
            return ImmutableList.of();
        }
    }

    /** Scope paths without a file or directory at the head; a glob is never reported, since it may match files added later. */
    private Set<String> missing(WorkspaceRepositoryContext workspace, String head, List<Memory> entries)
    {
        Set<String> paths = new TreeSet<>();
        entries.forEach(memory -> memory.scope().stream()
                .filter(path -> path.chars().noneMatch(character -> character == '*' || character == '?' || character == '[' || character == '{'))
                .forEach(paths::add));
        if (paths.isEmpty()) {
            return ImmutableSet.of();
        }
        // Without -t, a directory drops out of the listing whenever another scope path, such as "dir/" or a file in it, makes ls-tree list its entries instead.
        GitCommandRunner.Result listing = git.runLocalBoundedStdout(workspace.repository(), TIMEOUT, LISTING_BYTES,
                ImmutableList.<String>builder().add("--literal-pathspecs", "ls-tree", "-t", "-z", "--name-only", "--full-tree", head, "--").addAll(paths).build());
        if (!listing.successful() || listing.truncated()) {
            return ImmutableSet.of();
        }
        Set<String> found = ImmutableSet.copyOf(listing.output().split("\0"));
        return paths.stream()
                .filter(path -> !found.contains(path.endsWith("/") ? path.substring(0, path.length() - 1) : path))
                .collect(ImmutableSet.toImmutableSet());
    }

    /** The page's memories in their stored order, newest first, and the outcome notes reviews and development tasks get. */
    public record MemoryPage(List<Entry> memories, MemorySwitches switches, List<GuidelineView> guidelines, Optional<String> head, HarvestView harvest,
            GuidesView guides, MemoryFolds.FoldsView folds, Outcomes outcomes)
    {
        public MemoryPage
        {
            memories = ImmutableList.copyOf(memories);
            requireNonNull(switches, "switches is null");
            guidelines = ImmutableList.copyOf(guidelines);
            requireNonNull(head, "head is null");
            requireNonNull(harvest, "harvest is null");
            requireNonNull(guides, "guides is null");
            requireNonNull(folds, "folds is null");
            requireNonNull(outcomes, "outcomes is null");
        }
    }

    /** The notes reviews get, most severe first; those development tasks get, the repository's first; and the areas both coach in. */
    public record Outcomes(List<FindingOutcomes.Note> reviews, List<ChangeOutcomes.Note> development, List<GrowthNotes.Note> growing)
    {
        public Outcomes
        {
            reviews = ImmutableList.copyOf(reviews);
            development = ImmutableList.copyOf(development);
            growing = ImmutableList.copyOf(growing);
        }
    }

    /**
     * How far Learn from my PRs has read, the latest harvest, and daily learning.
     *
     * @param learnedThrough the last day daily learning read the closed pull requests of
     * @param skipped the days daily learning skipped because more pull requests closed than one run reads
     */
    public record HarvestView(Optional<MemoryHarvestService.Cursor> cursor, Optional<MemoryHarvestService.LastRun> last, Optional<LocalDate> learnedThrough,
            List<LocalDate> skipped)
    {
        public HarvestView
        {
            requireNonNull(cursor, "cursor is null");
            requireNonNull(last, "last is null");
            requireNonNull(learnedThrough, "learnedThrough is null");
            skipped = ImmutableList.copyOf(skipped);
        }
    }

    /** The latest guides read, and the guide files at the monitored head that a read would read now. */
    public record GuidesView(Optional<MemoryGuides.LastRead> last, List<String> unread)
    {
        public GuidesView
        {
            requireNonNull(last, "last is null");
            unread = ImmutableList.copyOf(unread);
        }
    }

    /** One memory and the paths of its scope that no longer exist at the monitored head. */
    public record Entry(Memory memory, List<String> missingScope)
    {
        public Entry
        {
            requireNonNull(memory, "memory is null");
            missingScope = ImmutableList.copyOf(missingScope);
        }
    }

    public record GuidelineView(String path, long bytes, boolean cut, String url) {}
}
