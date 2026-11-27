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

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskDefaults;
import io.github.shiftinglabs.shifting.agent.core.AgentTurn;
import io.github.shiftinglabs.shifting.agent.core.AgentTurnSettings;
import io.github.shiftinglabs.shifting.agent.core.RepositoryIdentity;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TurnId;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.AgentPermissionPolicy;
import io.github.shiftinglabs.shifting.app.git.command.GitCommandRunner;
import io.github.shiftinglabs.shifting.app.review.WorktreeDiffReader;
import io.github.shiftinglabs.shifting.core.domain.TurnSnapshot;
import io.github.shiftinglabs.shifting.core.store.TurnSnapshotStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import static io.github.shiftinglabs.shifting.agent.core.AgentTaskFixtures.created;
import static io.github.shiftinglabs.shifting.app.git.GitTestSupport.configureUser;
import static org.assertj.core.api.Assertions.assertThat;

class TestTurnSnapshots
{
    @TempDir
    Path repository;

    @Test
    void aTurnsFilesAndDiffsComeFromItsStartAndEndTreesWithoutCommitting()
            throws Exception
    {
        GitCommandRunner git = new GitCommandRunner();
        command(git, "init", "-q");
        configureUser(repository, "Test", "test@example.com");
        Files.writeString(repository.resolve("Cache.java"), "a\nb\nc\n");
        command(git, "add", "Cache.java");
        command(git, "commit", "-qm", "Start");
        String head = command(git, "rev-parse", "HEAD");
        Map<String, TurnSnapshot> saved = new HashMap<>();
        Instant now = Instant.ofEpochSecond(1_800_000_000);
        MutableClock clock = new MutableClock(now);
        TurnSnapshots snapshots = new TurnSnapshots(new WorktreeDiffReader(git), new TurnSnapshotStore()
        {
            @Override
            public Optional<TurnSnapshot> find(String turnId)
            {
                return Optional.ofNullable(saved.get(turnId));
            }

            @Override
            public void save(TurnSnapshot snapshot)
            {
                saved.put(snapshot.turnId(), snapshot);
            }
        }, clock);
        AgentTask task = created(TaskId.random(), Optional.of("workspace"), true, "Cache", AgentLaneId.CLAUDE_CLI, RepositoryIdentity.valueOf("owner/repo"), repository,
                AgentTaskDefaults.forPermission(AgentPermissionPolicy.AUTO), now);
        AgentTurn turn = AgentTurn.accepted(TurnId.random(), task.id(), "turn", new AgentTurnSettings(Optional.empty(), Optional.empty(), AgentPermissionPolicy.AUTO,
                Duration.ZERO, ImmutableList.of(), Optional.empty(), Optional.empty()), now);

        snapshots.started(task, turn);
        Files.writeString(repository.resolve("Cache.java"), "a\nB\nc\nd\n");
        Files.writeString(repository.resolve("Bench.java"), "one\ntwo\n");
        assertThat(snapshots.diff(task, saved.get(turn.id().toString()), "Cache.java")).hasValueSatisfying(diff -> assertThat(diff).contains("+B", "-b", "+d"));
        // While it runs, reads within 20 seconds share one snapshot of the worktree; a later one sees newer edits.
        Files.writeString(repository.resolve("Cache.java"), "a\nB\nc\nd\ne\n");
        assertThat(snapshots.diff(task, saved.get(turn.id().toString()), "Cache.java")).hasValueSatisfying(diff -> assertThat(diff).doesNotContain("+e"));
        clock.advance(Duration.ofSeconds(20));
        assertThat(snapshots.diff(task, saved.get(turn.id().toString()), "Cache.java")).hasValueSatisfying(diff -> assertThat(diff).contains("+e"));
        Files.writeString(repository.resolve("Cache.java"), "a\nB\nc\nd\n");
        snapshots.finished(task, turn);

        TurnSnapshot frozen = snapshots.find(turn).orElseThrow();
        assertThat(frozen.files()).containsExactly(new TurnSnapshot.File("Bench.java", 2, 0), new TurnSnapshot.File("Cache.java", 2, 1));
        assertThat(frozen.fileCount()).isEqualTo(2);
        Files.writeString(repository.resolve("Cache.java"), "later\n");
        assertThat(snapshots.diff(task, frozen, "Cache.java")).hasValueSatisfying(diff -> assertThat(diff).contains("+B").doesNotContain("later"));
        assertThat(command(git, "rev-parse", "HEAD")).isEqualTo(head);
        assertThat(command(git, "status", "--porcelain")).contains("?? Bench.java");
    }

    private static final class MutableClock
            extends Clock
    {
        private Instant now;

        MutableClock(Instant now)
        {
            this.now = now;
        }

        void advance(Duration by)
        {
            now = now.plus(by);
        }

        @Override
        public ZoneId getZone()
        {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone)
        {
            return this;
        }

        @Override
        public Instant instant()
        {
            return now;
        }
    }

    private String command(GitCommandRunner git, String... args)
    {
        var result = git.run(repository, args);
        assertThat(result.successful()).as(result.output()).isTrue();
        return result.output().strip();
    }
}
