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
package io.github.shiftinglabs.shifting.app.agent;

import com.google.common.base.Splitter;
import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTurn;
import io.github.shiftinglabs.shifting.app.git.command.GitCommandRunner;
import io.github.shiftinglabs.shifting.app.review.WorktreeDiffReader;
import io.github.shiftinglabs.shifting.core.domain.TurnSnapshot;
import io.github.shiftinglabs.shifting.core.store.TurnSnapshotStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import static java.util.Objects.requireNonNull;

/**
 * Freezes a task's working files as Git trees when each of its turns starts and ends, so a turn's changed files and their diffs can be
 * read later, whichever agent ran it. Nothing is committed and no ref moves.
 */
@Component
public class TurnSnapshots
{
    private static final Logger log = LoggerFactory.getLogger(TurnSnapshots.class);
    // A phone polls a running step's diff every 20 seconds; within this long its files are read from one snapshot of the worktree.
    private static final Duration LIVE_REUSE = Duration.ofSeconds(20);

    private final WorktreeDiffReader git;
    private final TurnSnapshotStore store;
    private final Clock clock;
    private final Map<Path, Live> live = new ConcurrentHashMap<>();

    public TurnSnapshots(WorktreeDiffReader git, TurnSnapshotStore store, Clock clock)
    {
        this.git = requireNonNull(git, "git is null");
        this.store = requireNonNull(store, "store is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    /** Before the turn reaches its provider. A task without a worktree, or a Git failure, leaves the turn without a snapshot. */
    public void started(AgentTask task, AgentTurn turn)
    {
        Optional<Path> checkout = checkout(task);
        if (checkout.isEmpty() || store.find(turn.id().toString()).isPresent()) {
            return;
        }
        try {
            store.save(TurnSnapshot.started(turn.id().toString(), task.id().toString(), git.snapshotTree(checkout.orElseThrow())));
        }
        catch (RuntimeException failure) {
            log.warn("Turn {} starts without a snapshot of its files", turn.id(), failure);
        }
    }

    /** Once the turn has ended, before a queued turn can start. */
    public void finished(AgentTask task, AgentTurn turn)
    {
        Optional<TurnSnapshot> started = store.find(turn.id().toString()).filter(snapshot -> snapshot.endTree().isEmpty());
        Optional<Path> checkout = checkout(task);
        if (started.isEmpty() || checkout.isEmpty()) {
            return;
        }
        try {
            String tree = git.snapshotTree(checkout.orElseThrow());
            store.save(started.orElseThrow().ended(tree, files(checkout.orElseThrow(), started.orElseThrow().startTree(), tree)));
        }
        catch (RuntimeException failure) {
            log.warn("Turn {} ends without a snapshot of its files", turn.id(), failure);
        }
    }

    public Optional<TurnSnapshot> find(AgentTurn turn)
    {
        return store.find(turn.id().toString());
    }

    /**
     * One file's diff over the turn: between its trees, or from its start to the working files while it runs. Empty when the task has
     * no worktree or Git has pruned the trees.
     */
    public Optional<String> diff(AgentTask task, TurnSnapshot snapshot, String path)
    {
        Optional<Path> checkout = checkout(task);
        if (checkout.isEmpty()) {
            return Optional.empty();
        }
        try {
            String end = snapshot.endTree().orElseGet(() -> live(checkout.orElseThrow()));
            GitCommandRunner.Result result = git.read(checkout.orElseThrow(), "diff", "--no-color", "--no-ext-diff", "--no-textconv", "--no-renames", "--unified=3",
                    snapshot.startTree(), end, "--", path);
            return result.successful() ? Optional.of(result.output()) : Optional.empty();
        }
        catch (RuntimeException failure) {
            return Optional.empty();
        }
    }

    private String live(Path checkout)
    {
        Instant now = clock.instant();
        live.values().removeIf(value -> !value.at().plus(LIVE_REUSE).isAfter(now));
        return live.computeIfAbsent(checkout, path -> new Live(git.snapshotTree(path), now)).tree();
    }

    private record Live(String tree, Instant at) {}

    // Renames read as a removed file and an added one; a binary file counts no lines.
    private List<TurnSnapshot.File> files(Path checkout, String from, String to)
    {
        ImmutableList.Builder<TurnSnapshot.File> files = ImmutableList.builder();
        for (String entry : Splitter.on('\0').omitEmptyStrings().split(git.require(checkout, "diff", "--numstat", "-z", "--no-renames", "--no-ext-diff", "--no-textconv",
                from, to, "--"))) {
            List<String> parts = Splitter.on('\t').limit(3).splitToList(entry);
            if (parts.size() == 3) {
                files.add(new TurnSnapshot.File(parts.get(2), count(parts.get(0)), count(parts.get(1))));
            }
        }
        return files.build();
    }

    private static int count(String value)
    {
        return value.equals("-") ? 0 : Integer.parseInt(value);
    }

    private static Optional<Path> checkout(AgentTask task)
    {
        // Only a Git checkout has files to freeze.
        return Optional.of(task.worktree()).filter(path -> Files.exists(path.resolve(".git")));
    }
}
