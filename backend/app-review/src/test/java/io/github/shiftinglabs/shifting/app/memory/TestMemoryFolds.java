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
import com.fasterxml.jackson.datatype.jdk8.Jdk8Module;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskDefaults;
import io.github.shiftinglabs.shifting.agent.core.RepositoryIdentity;
import io.github.shiftinglabs.shifting.agent.spi.AgentPermissionPolicy;
import io.github.shiftinglabs.shifting.app.context.ContextBaseline;
import io.github.shiftinglabs.shifting.app.context.ContextBuild;
import io.github.shiftinglabs.shifting.app.context.ContextBuildRequest;
import io.github.shiftinglabs.shifting.app.context.ContextBuildService;
import io.github.shiftinglabs.shifting.app.context.ContextBuildView;
import io.github.shiftinglabs.shifting.app.service.InMemoryAppSettingsStore;
import io.github.shiftinglabs.shifting.core.domain.RepoRef;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.hosting.HostingServer;
import io.github.shiftinglabs.shifting.core.memory.Memory;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static io.github.shiftinglabs.shifting.app.memory.MemoryFixtures.NOW;
import static io.github.shiftinglabs.shifting.app.memory.MemoryFixtures.rule;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TestMemoryFolds
{
    private static final String WORKSPACE = "workspace";
    private static final RepoRef REPOSITORY = RepoRef.of("owner", "repository");
    private static final ContextBuildView VIEW = new ContextBuildView(3, true, Optional.empty());
    private final AtomicReference<Instant> now = new AtomicReference<>(NOW);
    private final Clock clock = new Clock()
    {
        @Override
        public ZoneId getZone()
        {
            return ZoneId.of("UTC");
        }

        @Override
        public Clock withZone(ZoneId zone)
        {
            return this;
        }

        @Override
        public Instant instant()
        {
            return now.get();
        }
    };
    private final ObjectMapper mapper = new ObjectMapper().registerModule(new Jdk8Module()).registerModule(new JavaTimeModule());
    private final InMemoryMemoryStore store = new InMemoryMemoryStore();
    private final MemoryService memories = new MemoryService(store, new InMemoryAppSettingsStore(), mapper, clock);
    private final WorkspaceStore workspaces = mock(WorkspaceStore.class);
    private final ContextBuildService builds = mock(ContextBuildService.class);
    private final MemoryLearning learning = mock(MemoryLearning.class);
    private final MemoryFolds folds = new MemoryFolds(workspaces, builds, memories, learning, new InMemoryAppSettingsStore(), mapper, clock);

    @BeforeEach
    void setUp()
    {
        when(builds.baseline(WORKSPACE)).thenReturn(Optional.of(new ContextBaseline("main", "a".repeat(40))));
        when(builds.fold(eq(WORKSPACE), any(), any(), any())).thenReturn(VIEW);
        when(builds.get(WORKSPACE)).thenReturn(VIEW);
        when(learning.underCap()).thenReturn(true);
    }

    @Test
    void retiresUnusedRulesWithUndoThenFoldsTheRestInOneRun()
    {
        store.save(delivered(rule("m1", WORKSPACE, "Unused ask.", ImmutableList.of()), 25));
        store.save(rule("m2", WORKSPACE, "Extend the common checks.", ImmutableList.of("sklearn/utils/")));
        store.save(rule("m3", WORKSPACE, "Add a case to the existing test.", ImmutableList.of("sklearn/linear_model/"), 30002));

        MemoryFolds.Started started = folds.start(WORKSPACE, new ContextBuildRequest("fold", 3));

        assertThat(started).isEqualTo(new MemoryFolds.Started(true, 1, VIEW));
        verify(builds).fold(eq(WORKSPACE), eq(new ContextBuildRequest("fold", 3)), eq("a".repeat(40)), any());
        MemoryFolds.FoldsView view = folds.view(WORKSPACE);
        assertThat(view.entries()).singleElement().satisfies(entry -> {
            assertThat(entry.kind()).isEqualTo(MemoryFolds.Entry.Kind.RETIRED);
            assertThat(entry.removed()).containsExactly("m1 · Unused ask.");
        });
        assertThat(view.last()).hasValueSatisfying(last -> assertThat(last.outcome()).isEqualTo(MemoryFolds.LastFold.Outcome.RUNNING));

        folds.undo(WORKSPACE, view.entries().getFirst().id());
        assertThat(memories.list(WORKSPACE)).extracting(Memory::id).contains("m1");
        assertThat(folds.view(WORKSPACE).entries()).isEmpty();
    }

    @Test
    void aFoldTheToolsSavedIsUndoneAndTheRunSettles()
    {
        store.save(rule("m2", WORKSPACE, "Extend the common checks.", ImmutableList.of("sklearn/utils/")));
        store.save(rule("m3", WORKSPACE, "Add a case to the existing test.", ImmutableList.of("sklearn/linear_model/"), 30002));
        folds.start(WORKSPACE, new ContextBuildRequest("fold", 3));
        MemoryService.Folded folded = memories.fold(WORKSPACE, ImmutableList.of("m2", "m3"), "Extend existing tests", "Add a case to an existing test.",
                ImmutableList.of("sklearn/"), new Memory.Origin(false, "Folded from m2, m3", Optional.of("task")));
        folds.keep(WORKSPACE, new MemoryFolds.Entry("fold-1", MemoryFolds.Entry.Kind.FOLDED, NOW, Optional.of(folded.rule()), folded.folded()));
        String foldId = folds.state(WORKSPACE).last().orElseThrow().foldId();
        folds.finish(build(foldId, ImmutableMap.of(MemoryHarvestTools.FOLDED + folded.rule().id(), "1")), true);

        MemoryFolds.FoldsView view = folds.view(WORKSPACE);
        assertThat(view.last()).hasValueSatisfying(last -> {
            assertThat(last.outcome()).isEqualTo(MemoryFolds.LastFold.Outcome.DONE);
            assertThat(last.folded()).isEqualTo(1);
        });
        assertThat(view.entries()).singleElement().satisfies(entry -> {
            assertThat(entry.into()).hasValue(folded.rule().id() + " · Extend existing tests");
            assertThat(entry.removed()).containsExactly("m2 · Extend the common checks.", "m3 · Add a case to the existing test.");
        });

        folds.undo(WORKSPACE, "fold-1");
        assertThat(memories.list(WORKSPACE)).extracting(Memory::id).containsExactlyInAnyOrder("m2", "m3");
    }

    @Test
    void withFewerThanTwoLearnedRulesNoRunStarts()
    {
        store.save(rule("m2", WORKSPACE, "Extend the common checks.", ImmutableList.of()));
        assertThat(folds.start(WORKSPACE, new ContextBuildRequest("fold", 3)).started()).isFalse();
        verify(builds, never()).fold(any(), any(), any(), any());
        assertThat(folds.state(WORKSPACE).last()).hasValueSatisfying(last -> assertThat(last.outcome()).isEqualTo(MemoryFolds.LastFold.Outcome.NOTHING));
    }

    @Test
    void foldsMonthlyFromFirstSightAndWeeklyNearTheLimit()
    {
        store.save(rule("m2", WORKSPACE, "Extend the common checks.", ImmutableList.of()));
        store.save(rule("m3", WORKSPACE, "Add a case to the existing test.", ImmutableList.of(), 30002));
        when(workspaces.findAll()).thenReturn(ImmutableList.of(workspace()));

        folds.foldDue();
        verify(builds, never()).fold(any(), any(), any(), any());
        assertThat(folds.state(WORKSPACE).clock()).contains(NOW);

        now.set(NOW.plus(Duration.ofDays(29)));
        folds.foldDue();
        verify(builds, never()).fold(any(), any(), any(), any());

        now.set(NOW.plus(Duration.ofDays(31)));
        when(learning.underCap()).thenReturn(false);
        folds.foldDue();
        verify(builds, never()).fold(any(), any(), any(), any());
        when(learning.underCap()).thenReturn(true);
        folds.foldDue();
        verify(builds, times(1)).fold(any(), any(), any(), any());
        verify(learning).count(WORKSPACE, VIEW);

        for (int number = 10; number < 10 + MemoryFolds.NEAR_FULL; number++) {
            store.save(rule("m" + number, WORKSPACE, "Ask " + number + ".", ImmutableList.of()));
        }
        now.set(NOW.plus(Duration.ofDays(37)));
        folds.foldDue();
        verify(builds, times(1)).fold(any(), any(), any(), any());
        now.set(NOW.plus(Duration.ofDays(39)));
        folds.foldDue();
        verify(builds, times(2)).fold(any(), any(), any(), any());

        memories.saveSwitches(WORKSPACE, new MemorySwitches(false, false));
        now.set(NOW.plus(Duration.ofDays(80)));
        folds.foldDue();
        verify(builds, times(2)).fold(any(), any(), any(), any());
    }

    private static Memory delivered(Memory memory, int delivered)
    {
        return new Memory(memory.id(), memory.workspaceId(), memory.kind(), memory.title(), memory.text(), memory.scope(), memory.sources(), memory.origin(),
                memory.version(), memory.previous(), delivered, 0, memory.reports(), memory.createdAt(), memory.updatedAt());
    }

    private static ContextBuild build(String foldId, ImmutableMap<String, String> attempts)
    {
        return new ContextBuild(4, "fold", "sha256:" + "0".repeat(64), WORKSPACE, "11111111-1111-4111-8111-111111111111", new RepositoryIdentity("owner", "repository"), 1,
                REPOSITORY, "a".repeat(40), "shifting/fold", "claude", AgentTaskDefaults.forPermission(AgentPermissionPolicy.AUTO), NOW,
                new ContextBuild.Capture(attempts, ImmutableList.of(), ImmutableList.of()), new ContextBuild.Fold(foldId));
    }

    private static Workspace workspace()
    {
        return new Workspace(WORKSPACE, WORKSPACE, 1, REPOSITORY, Optional.empty(), Optional.empty(), 1, REPOSITORY, Workspace.Topology.DIRECT, "main",
                "https://github.com/owner/repository.git", Optional.empty(), Optional.empty(), "/tmp/repository", Optional.of(NOW), Optional.empty(), 0, NOW, NOW,
                HostingServer.GITHUB_COM);
    }
}
