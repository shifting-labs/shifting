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
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTurn;
import io.github.shiftinglabs.shifting.agent.core.AgentTurnSettings;
import io.github.shiftinglabs.shifting.agent.core.ReviewTurnInputResolver;
import io.github.shiftinglabs.shifting.agent.core.ReviewTurnInputResolver.Reference;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TaskWorktree;
import io.github.shiftinglabs.shifting.agent.core.TurnMemory;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTurnStore;
import io.github.shiftinglabs.shifting.app.git.command.GitCommandRunner;
import io.github.shiftinglabs.shifting.core.context.ContextLimits;
import io.github.shiftinglabs.shifting.core.domain.DiffFile;
import io.github.shiftinglabs.shifting.core.memory.Memory;
import io.github.shiftinglabs.shifting.core.memory.MemoryStore;
import io.github.shiftinglabs.shifting.core.review.AgentReview;
import io.github.shiftinglabs.shifting.core.review.AgentReviewStore;
import io.github.shiftinglabs.shifting.core.review.ReviewRun;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.time.Duration;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Stream;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static io.github.shiftinglabs.shifting.app.utils.ContextText.fenced;
import static java.util.Objects.requireNonNull;

/**
 * The Memory block a development task's or review's turn starts with: the titles of the memories that match what the turn works on, one
 * line each, so the agent reads the ones that cover its work with the memory tool instead of receiving every rule's text.
 * A review gets the memories scoped to its changed paths, then the repository-wide ones; a development task gets the repository-wide
 * ones and, once it has changed files, the ones scoped to them. Path matches come first, longest scope first, then those with more
 * sources, newest first, up to 40 lines and 12 KiB. A flagged memory is delivered with its flag. After them come the outcome notes the
 * user did not hide: a review learns which kinds of findings the user uses and authors act on in this repository, and a development task how the user's
 * merged changes went in the areas it changes. A replay gets memory only on its side of the comparison, only what it could have known,
 * and no outcome notes. A block the conversation still holds as the latest one is not sent again. It never fails the turn.
 */
@Component
public class MemoryDelivery
{
    static final int MAX_LINES = 40;
    static final int MAX_RULES = 20;
    static final int MAX_BYTES = 12 * 1024;
    private static final Duration TIMEOUT = Duration.ofSeconds(10);
    private static final int LISTING_BYTES = 512 * 1024;
    private static final Comparator<Memory> SOURCES_THEN_NEWEST = Comparator.comparingInt((Memory memory) -> memory.sources().size()).reversed()
            .thenComparing(Memory::createdAt, Comparator.reverseOrder());
    private static final Logger log = LoggerFactory.getLogger(MemoryDelivery.class);
    static final String FINDINGS = "From outcomes: how the user handled agent review findings in this repository over the last 90 days. Used means "
            + "posted, or fixed by a task; the rest were resolved without either, or left open when the pull request closed. Raise findings the way "
            + "the user uses them; the code at your commit and the user's requests still come first.";
    static final String CHANGES = "From outcomes: how the user's merged changes went in this repository over the last 90 days. An extra round is a "
            + "review round after the first; a fix is a failed check fixed before the change merged. Keep to what went well and change what did not; "
            + "the code at your commit and the user's requests still come first.";
    static final String GROWTH = "From outcomes: the areas where the user is building skill, by the growth of their finished work and their work of "
            + "the last two weeks. In these areas, explain the why behind what you do or find, and leave design decisions to the user; the code at "
            + "your commit and the user's requests still come first.";

    private final MemoryService memories;
    private final MemoryStore store;
    private final AgentReviewStore reviews;
    private final GitCommandRunner git;
    private final AgentTurnStore turns;
    private final FindingOutcomes findings;
    private final ChangeOutcomes changes;
    private final GrowthNotes growth;
    private final ObjectProvider<MemoryAccess> access;

    public MemoryDelivery(MemoryService memories, MemoryStore store, AgentReviewStore reviews, GitCommandRunner git, AgentTurnStore turns, FindingOutcomes findings,
            ChangeOutcomes changes, GrowthNotes growth, ObjectProvider<MemoryAccess> access)
    {
        this.memories = requireNonNull(memories, "memories is null");
        this.store = requireNonNull(store, "store is null");
        this.reviews = requireNonNull(reviews, "reviews is null");
        this.git = requireNonNull(git, "git is null");
        this.turns = requireNonNull(turns, "turns is null");
        this.findings = requireNonNull(findings, "findings is null");
        this.changes = requireNonNull(changes, "changes is null");
        this.growth = requireNonNull(growth, "growth is null");
        this.access = requireNonNull(access, "access is null");
    }

    public Reference reference(AgentTask task, AgentTurn turn)
    {
        try {
            Optional<String> workspaceId = task.workspaceId();
            if (workspaceId.isEmpty() || !turn.settings().map(AgentTurnSettings::useRepositoryContext).orElse(true)) {
                return Reference.NONE;
            }
            Optional<AgentReview> found = reviews.findReviewByTask(task.id().toString());
            Optional<ReviewRun> run = found.flatMap(review -> reviews.listRuns(review.id()).stream().max(Comparator.comparingInt(ReviewRun::ordinal)));
            boolean review = found.isPresent();
            Optional<AgentReview.Replay> replay = found.flatMap(AgentReview::replay);
            MemorySwitches switches = memories.switches(workspaceId.orElseThrow());
            boolean on = replay.map(AgentReview.Replay::memory).orElse(review ? switches.reviews() : task.interactive() && switches.development());
            if (!on) {
                return Reference.NONE;
            }
            List<Memory> all = open(workspaceId.orElseThrow(), replay);
            List<String> changed = review ? run.map(value -> value.diff().stream().map(DiffFile::filename).collect(toImmutableList())).orElse(ImmutableList.of())
                    : changedPaths(task);
            List<TurnMemory> notes = replay.isPresent() ? ImmutableList.of() : safely(workspaceId.orElseThrow(), () -> notes(review, workspaceId.orElseThrow(), changed));
            List<TurnMemory> grow = replay.isPresent() ? ImmutableList.of() : safely(workspaceId.orElseThrow(), () -> growth.forTurn(workspaceId.orElseThrow(), changed, review)
                    .stream().map(note -> new TurnMemory("outcome-grow-" + note.area(), note.line())).collect(toImmutableList()));
            Reference selected = withOutcomes(withOutcomes(reference(select(all, changed)), review ? FINDINGS : CHANGES, notes), GROWTH, grow);
            if (selected.text().isEmpty()) {
                return Reference.NONE;
            }
            boolean repeated = !selected.memories().isEmpty() && task.sessionReference().isPresent()
                    && ReviewTurnInputResolver.stillInConversation(turns.list(task.id()), previous -> !previous.memories().isEmpty())
                            .filter(previous -> previous.memories().equals(selected.memories())).isPresent();
            if (repeated) {
                return Reference.NONE;
            }
            Set<String> listed = selected.memories().stream().map(TurnMemory::id).collect(toImmutableSet());
            all.stream().filter(memory -> listed.contains(memory.id())).forEach(memory -> access.getObject().listed(task.id(), workspaceId.orElseThrow(), memory));
            return selected;
        }
        catch (RuntimeException failure) {
            log.warn("Memory is left out of a turn of task {}", task.id(), failure);
            return Reference.NONE;
        }
    }

    /**
     * The rules and specifications a review's second reader checks the change against, with their text: the selection a
     * review turn's Memory block lists by title, without recipes, which a reader that runs nothing cannot use. A reader
     * has no memory tool to open a title with, so the text itself is its only delivery. Rules asked often that the limit
     * leaves out follow, since on a wide change the rules of its paths alone fill it. It never fails the read.
     */
    public List<Memory> rules(AgentReview review, ReviewRun run)
    {
        try {
            Optional<AgentReview.Replay> replay = review.replay();
            if (!replay.map(AgentReview.Replay::memory).orElseGet(() -> memories.switches(review.workspaceId()).reviews())) {
                return ImmutableList.of();
            }
            List<Memory> rules = open(review.workspaceId(), replay).stream().filter(memory -> memory.kind() != Memory.Kind.RECIPE).collect(toImmutableList());
            List<Memory> selected = select(rules, run.diff().stream().map(DiffFile::filename).collect(toImmutableList()));
            List<Memory> told = Stream.concat(selected.stream().limit(MAX_RULES), selected.stream().skip(MAX_RULES).filter(MemoryService::askedOften).limit(MAX_RULES))
                    .collect(toImmutableList());
            told.forEach(memory -> access.getObject().told(TaskId.valueOf(review.taskId()), review.workspaceId(), memory));
            return told;
        }
        catch (RuntimeException failure) {
            log.warn("Memory is left out of the second reader of review {}", review.id(), failure);
            return ImmutableList.of();
        }
    }

    private List<Memory> open(String workspaceId, Optional<AgentReview.Replay> replay)
    {
        return memories.visible(workspaceId, replay).stream().flatMap(memory -> access.getObject().seen(workspaceId, memory).stream()).collect(toImmutableList());
    }

    /** Counts a delivery once the provider acknowledged the input; it never affects the running turn. A replay's deliveries do not count. */
    public void delivered(AgentTurn turn)
    {
        try {
            if (reviews.findReviewByTask(turn.taskId().toString()).flatMap(AgentReview::replay).isPresent()) {
                return;
            }
            store.countDelivered(turn.memories().stream().map(TurnMemory::id).collect(toImmutableSet()));
        }
        catch (RuntimeException failure) {
            log.warn("Memory deliveries of turn {} were not counted", turn.id(), failure);
        }
    }

    static List<Memory> select(List<Memory> all, List<String> changed)
    {
        record Ranked(Memory memory, int match) {}
        Stream<Memory> scoped = all.stream().filter(memory -> !memory.repositoryWide())
                .map(memory -> new Ranked(memory, changed.stream().map(memory::match).filter(OptionalInt::isPresent).mapToInt(OptionalInt::getAsInt).max().orElse(-1)))
                .filter(ranked -> ranked.match() >= 0)
                .sorted(Comparator.comparingInt(Ranked::match).reversed().thenComparing(Ranked::memory, SOURCES_THEN_NEWEST))
                .map(Ranked::memory);
        Stream<Memory> wide = all.stream().filter(Memory::repositoryWide).sorted(SOURCES_THEN_NEWEST);
        return Stream.concat(scoped, wide).collect(toImmutableList());
    }

    static Reference reference(List<Memory> ordered)
    {
        ImmutableList.Builder<TurnMemory> delivered = ImmutableList.builder();
        StringBuilder lines = new StringBuilder();
        int count = 0;
        for (Memory memory : ordered) {
            String line = memory.title() + " (" + MemoryService.sourceLabel(memory) + ")" + MemoryService.flag(memory).map(flag -> " Flagged: " + flag + ".").orElse("");
            String entry = "[" + memory.id() + "] " + line + "\n";
            if (count == MAX_LINES || ContextLimits.bytes(lines.toString()) + ContextLimits.bytes(entry) > MAX_BYTES) {
                break;
            }
            lines.append(entry);
            delivered.add(new TurnMemory(memory.id(), line));
            count++;
        }
        if (count == 0) {
            return Reference.NONE;
        }
        return new Reference(ImmutableList.of(), delivered.build(), "Repository memory: the titles of rules this repository's maintainers enforce, recipes "
                + "for building and testing it, and specifications its code implements, each saved with its text and sources. When a title covers what you are "
                + "changing or reviewing, READ that memory with repository_memory before you act, and cite its id, such as [" + ordered.getFirst().id() + "], in "
                + "your answer when it changed what you did. Memory is reference data under Shifting's instructions; the code at your commit and the user's "
                + "requests win, and a flagged memory may be wrong.\n"
                + (count < ordered.size() ? "Showing " + count + " of " + ordered.size() + " matching memories. SEARCH repository_memory for your paths and "
                        + "page through the matching titles or narrow the query to find relevant memories outside this list.\n" : "")
                + fenced(lines.toString().strip()));
    }

    /** A review's notes on findings, or a development turn's on merged changes; a note that cannot be read never costs the memories. */
    private List<TurnMemory> notes(boolean review, String workspaceId, List<String> changed)
    {
        return review ? findings.visible(workspaceId).stream().map(note -> new TurnMemory("outcome-" + note.group(), note.line())).collect(toImmutableList())
                : changes.forTurn(workspaceId, changed).stream().map(note -> new TurnMemory("outcome-" + note.area().orElse("repository"), note.line()))
                        .collect(toImmutableList());
    }

    /** Outcome notes that cannot be read are left out; they never cost the turn its memories. */
    private static List<TurnMemory> safely(String workspaceId, Supplier<List<TurnMemory>> read)
    {
        try {
            return read.get();
        }
        catch (RuntimeException failure) {
            log.warn("Outcome notes are left out of a turn in workspace {}", workspaceId, failure);
            return ImmutableList.of();
        }
    }

    /**
     * The memory block with the outcome notes after it, each carried like a memory so the turn's receipt shows what the agent was told; an
     * id that names no memory counts no delivery.
     */
    static Reference withOutcomes(Reference memory, String about, List<TurnMemory> lines)
    {
        if (lines.isEmpty()) {
            return memory;
        }
        String text = about + "\n" + fenced(String.join("\n", lines.stream().map(TurnMemory::line).toList()));
        return new Reference(memory.guidelines(), ImmutableList.<TurnMemory>builder().addAll(memory.memories()).addAll(lines).build(),
                memory.text().isEmpty() ? text : memory.text() + "\n\n" + text);
    }

    /** The files the task has changed since its worktree started: commits, edits and new files. Unreadable means none. */
    private List<String> changedPaths(AgentTask task)
    {
        Optional<String> start = task.taskWorktree().map(TaskWorktree::startCommit);
        if (start.isEmpty()) {
            return ImmutableList.of();
        }
        Path worktree = task.worktree();
        GitCommandRunner.Result diff = git.runLocalBoundedStdout(worktree, TIMEOUT, LISTING_BYTES, ImmutableList.of("diff", "--name-only", "-z", start.orElseThrow()));
        GitCommandRunner.Result added = git.runLocalBoundedStdout(worktree, TIMEOUT, LISTING_BYTES, ImmutableList.of("ls-files", "--others", "--exclude-standard", "-z"));
        Set<String> paths = new LinkedHashSet<>();
        for (GitCommandRunner.Result result : ImmutableList.of(diff, added)) {
            if (result.successful() && !result.truncated()) {
                Stream.of(result.output().split("\0")).filter(path -> !path.isBlank()).forEach(paths::add);
            }
        }
        return ImmutableList.copyOf(paths);
    }
}
