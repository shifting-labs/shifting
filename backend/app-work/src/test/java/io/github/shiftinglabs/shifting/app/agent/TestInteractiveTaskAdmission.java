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
import io.github.shiftinglabs.shifting.agent.core.AgentResourceService;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskDefaults;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskService;
import io.github.shiftinglabs.shifting.agent.core.AgentTurn;
import io.github.shiftinglabs.shifting.agent.core.AgentTurnService;
import io.github.shiftinglabs.shifting.agent.core.RepositoryIdentity;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.AgentPermissionPolicy;
import io.github.shiftinglabs.shifting.app.service.recent.RecentTouchRecorder;
import io.github.shiftinglabs.shifting.app.service.settings.ModelSettingsService;
import io.github.shiftinglabs.shifting.app.workitem.WorkItemService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockMakers;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

import static io.github.shiftinglabs.shifting.agent.core.AgentTaskFixtures.created;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class TestInteractiveTaskAdmission
{
    private final InteractiveAgentTaskCreator creator = mock(InteractiveAgentTaskCreator.class, withSettings().mockMaker(MockMakers.INLINE));
    private final WorkItemService work = mock(WorkItemService.class);
    private final AgentTaskService tasks = mock(AgentTaskService.class);
    private final AgentTaskStore taskStore = mock(AgentTaskStore.class);
    private final AgentTurnService turns = mock(AgentTurnService.class);
    private final AgentTaskStartupProgress progress = new AgentTaskStartupProgress();
    private final InteractiveAgentTaskStarter starter = new InteractiveAgentTaskStarter(creator, mock(IssueDevelopmentService.class), work, tasks, taskStore, turns,
            mock(AgentResourceService.class), mock(ModelSettingsService.class), progress,
            mock(RecentTouchRecorder.class),
            mock(InteractiveTaskNaming.class));
    private final TaskId id = TaskId.random();
    private final AgentTaskDefaults defaults = AgentTaskDefaults.forPermission(AgentPermissionPolicy.AUTO);
    private final AgentTask task = created(id, Optional.of("workspace"), true, "Work", AgentLaneId.CODEX_CLI, RepositoryIdentity.valueOf("example/project"),
            Path.of("/tmp/companion-work"), defaults, Instant.EPOCH);
    private final InteractiveTaskStart input = new InteractiveTaskStart(id, "workspace", "Canonical", AgentLaneId.CODEX_CLI, defaults, "companion:request",
            Optional.empty(), Optional.empty(), Optional.empty(), Optional.of("work"), ImmutableList.of(), ImmutableList.of());

    @Test
    void preparationFinishesBeforeGuardedPersistenceAndInitialTurnReauthorizes()
    {
        List<String> order = new ArrayList<>();
        when(creator.create(any(), anyString(), anyString(), any(), any(), anyString(), any(), any(), any(), any(), any())).thenAnswer(call -> {
            order.add("prepared");
            call.<Optional<Consumer<AgentTask>>>getArgument(10).orElseThrow().accept(task);
            return task;
        });
        doAnswer(call -> {
            order.add("persisted");
            return null;
        }).when(work).persistAttempt(task, "work");
        doAnswer(call -> {
            call.<Runnable>getArgument(1).run();
            order.add("turn");
            return null;
        }).when(turns).start(any(), any());
        when(tasks.get(id)).thenReturn(task);
        assertThat(starter.start(input, persist -> {
            order.add("authorized");
            persist.run();
        }, () -> order.add("turnAuthorized"), () -> order.add("beforeEffect"))).isSameAs(task);
        assertThat(order).containsExactly("prepared", "authorized", "beforeEffect", "persisted", "turnAuthorized", "turn");
    }

    @Test
    void freeTextAdmissionGuardsTheDefaultInsertAfterPreparation()
    {
        InteractiveTaskStart free = new InteractiveTaskStart(id, "workspace", "User prompt", AgentLaneId.CODEX_CLI, defaults, "companion:request",
                Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), ImmutableList.of(), ImmutableList.of());
        when(creator.create(any(), anyString(), anyString(), any(), any(), anyString(), any(), any(), any(), any(), any())).thenAnswer(call -> {
            call.<Optional<Consumer<AgentTask>>>getArgument(10).orElseThrow().accept(task);
            return task;
        });
        assertThatThrownBy(() -> starter.start(free, persist -> { throw new IllegalStateException("Revoked during preparation"); }, () -> {}, () -> {}))
                .hasMessage("Revoked during preparation");
        verify(taskStore, never()).insert(any());
        verify(turns, never()).start(any(), any());
        when(tasks.get(id)).thenReturn(task);
        starter.start(free, Runnable::run, () -> {}, () -> {});
        verify(taskStore).insert(task);
        verify(work, never()).persistAttempt(any(), anyString());
    }

    @Test
    void lateAdmissionRefusalPersistsNothingAndNeverStartsATurn()
    {
        when(creator.create(any(), anyString(), anyString(), any(), any(), anyString(), any(), any(), any(), any(), any())).thenAnswer(call -> {
            call.<Optional<Consumer<AgentTask>>>getArgument(10).orElseThrow().accept(task);
            return task;
        });
        assertThatThrownBy(() -> starter.start(input, persist -> { throw new IllegalArgumentException("Work revision changed"); }, () -> {}, () -> {}))
                .hasMessage("Work revision changed");
        verify(work, never()).persistAttempt(any(), anyString());
        verify(turns, never()).start(any(), any());
    }

    @Test
    void onlyAStoppedStartTheAgentNeverSawIsReportedForRemoval()
    {
        AgentTurn turn = mock(AgentTurn.class, withSettings().mockMaker(MockMakers.INLINE));
        when(turns.findTurnByIdempotencyKey(id, "companion:request")).thenReturn(Optional.of(turn));
        when(turns.start(any(), any())).thenAnswer(ignored -> {
            progress.stop(id);
            throw new IllegalStateException("The agent closed");
        });

        when(turn.startedAt()).thenReturn(Optional.empty());
        assertThatThrownBy(() -> starter.start(input)).isInstanceOf(AgentTaskStartStoppedException.class);
        when(turn.startedAt()).thenReturn(Optional.of(Instant.EPOCH));
        assertThatThrownBy(() -> starter.start(input)).hasMessage("The agent closed");
        // The mark ended with its start, so it stops nothing later.
        assertThat(progress.isStopped(id)).isFalse();
    }

    @Test
    void pagesAreInTheWorktreeBeforeTheFirstTurnReadsThem(@TempDir Path worktree)
    {
        AgentTask inWorktree = created(id, Optional.of("workspace"), true, "Work", AgentLaneId.CODEX_CLI, RepositoryIdentity.valueOf("example/project"),
                worktree, defaults, Instant.EPOCH);
        InteractiveTaskStart withPage = new InteractiveTaskStart(id, "workspace", "Read .shifting-pages/run-42.txt", AgentLaneId.CODEX_CLI, defaults, "page:request",
                Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), ImmutableList.of(),
                ImmutableList.of(new TaskFile("run-42.txt", "npm ERR! 403".getBytes(UTF_8))));
        when(creator.create(any(), anyString(), anyString(), any(), any(), anyString(), any(), any(), any(), any(), any())).thenReturn(inWorktree);
        when(tasks.get(id)).thenReturn(inWorktree);
        List<String> seen = new ArrayList<>();
        doAnswer(call -> {
            seen.add(Files.readString(worktree.resolve(".shifting-pages/run-42.txt")));
            return null;
        }).when(turns).start(any(), any());
        starter.start(withPage);
        assertThat(seen).containsExactly("npm ERR! 403");
    }
}
