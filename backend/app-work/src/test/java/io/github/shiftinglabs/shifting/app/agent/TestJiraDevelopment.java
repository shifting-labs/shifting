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
import io.github.shiftinglabs.shifting.agent.core.AgentConflictException;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskService;
import io.github.shiftinglabs.shifting.agent.core.AgentTurn;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TaskState;
import io.github.shiftinglabs.shifting.agent.core.TurnId;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTurnStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentUnitOfWork;
import io.github.shiftinglabs.shifting.app.config.WriteVersion;
import io.github.shiftinglabs.shifting.app.jira.JiraService;
import io.github.shiftinglabs.shifting.app.workitem.WorkItemService;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceIssueService;
import io.github.shiftinglabs.shifting.core.domain.JiraIssueSource;
import io.github.shiftinglabs.shifting.core.domain.JiraIssueTask;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.store.IssueDevelopmentStore;
import io.github.shiftinglabs.shifting.core.store.JiraIssueTaskStore;
import io.github.shiftinglabs.shifting.core.store.RepositoryIssueStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import io.github.shiftinglabs.shifting.integration.jira.JiraDtos;
import io.github.shiftinglabs.shifting.integration.jira.JiraIssue;
import io.github.shiftinglabs.shifting.integration.jira.JiraIssueLocks;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockMakers;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class TestJiraDevelopment
{
    private static final Instant NOW = Instant.parse("2026-09-16T00:00:00Z");
    private static final JiraIssueSource SOURCE = new JiraIssueSource("connection", "cloud", "10001", "APP-7",
            "https://company.atlassian.net/browse/APP-7", "Keep selection", "Accepted description", NOW);
    private static final JiraSourceInput INPUT = new JiraSourceInput("connection", "cloud", "10001", "APP-7", SOURCE.title(), SOURCE.body(), NOW, Optional.empty());
    private final JiraIssueTaskStore sources = mock(JiraIssueTaskStore.class);
    private final WorkspaceStore workspaces = mock(WorkspaceStore.class);
    private final AgentTaskService tasks = mock(AgentTaskService.class);
    private final AgentTaskStore taskStore = mock(AgentTaskStore.class);
    private final AgentTurnStore turns = mock(AgentTurnStore.class);
    private final AgentUnitOfWork unitOfWork = mock(AgentUnitOfWork.class);
    private final JiraService jira = mock(JiraService.class);
    private final TaskId taskId = TaskId.random();
    private final AgentTask task = mock(AgentTask.class, withSettings().mockMaker(MockMakers.INLINE));
    private final AtomicReference<JiraIssueTask> linked = new AtomicReference<>();
    private final IssueDevelopmentService service = new IssueDevelopmentService(mock(IssueDevelopmentStore.class), mock(RepositoryIssueStore.class), workspaces,
            tasks, taskStore, unitOfWork, mock(WorkspaceIssueService.class), Clock.fixed(NOW, ZoneOffset.UTC), turns,
            mock(WorkItemService.class), sources, jira, new WriteVersion());

    @BeforeEach
    void setUp()
    {
        when(workspaces.findById(anyString())).thenReturn(Optional.of(mock(Workspace.class, withSettings().mockMaker(MockMakers.INLINE))));
        when(sources.findBySource("cloud", "10001")).thenAnswer(ignored -> Optional.ofNullable(linked.get()));
        when(sources.findByTaskId(taskId.toString())).thenAnswer(ignored -> Optional.ofNullable(linked.get()));
        doAnswer(invocation -> {
            linked.set(invocation.getArgument(0));
            return null;
        }).when(sources).insert(any());
        when(unitOfWork.execute(any())).thenAnswer(invocation -> invocation.<Supplier<?>>getArgument(0).get());
        when(task.id()).thenReturn(taskId);
        when(task.workspaceId()).thenReturn(Optional.of("workspace"));
        when(tasks.getInteractive("workspace", taskId)).thenReturn(task);
        when(jira.issue("connection", "cloud", "10001")).thenReturn(issue(SOURCE.title(), false, "indeterminate", NOW));
        when(jira.refreshIssue("connection", "cloud", "10001")).thenReturn(issue(SOURCE.title(), false, "indeterminate", NOW));
    }

    @Test
    void guardedJiraStartChecksObservedVersionAndAuthorizationBeforeTransition()
    {
        JiraIssue changed = issue(SOURCE.title(), false, "new", NOW.plusSeconds(1));
        when(jira.refreshIssue("connection", "cloud", "10001")).thenReturn(changed);
        assertThatThrownBy(() -> service.start("workspace", taskId, INPUT, "Implement", accepted -> {
            throw new AssertionError("Changed source reached preparation");
        }, () -> {
            throw new AssertionError("Changed source reached authorization");
        }, true)).hasMessageContaining("Jira issue changed");
        JiraIssue current = issue(SOURCE.title(), false, "new", NOW);
        when(jira.startDevelopment(any(), any())).thenAnswer(call -> {
            call.<Runnable>getArgument(1).run();
            return current;
        });
        when(jira.refreshIssue("connection", "cloud", "10001")).thenReturn(current);
        assertThatThrownBy(() -> service.start("workspace", taskId, INPUT, "Implement", accepted -> {
            throw new AssertionError("Revoked request reached preparation");
        }, () -> {
            throw new IllegalArgumentException("Authorization expired");
        }, true)).hasMessage("Authorization expired");
        verify(jira, never()).startDevelopment(any());
        verify(taskStore, never()).insert(any());
    }

    @Test
    void capturesAuthoritativeSnapshotWithoutTreatingMetadataChangesAsNewInstructions()
    {
        when(jira.refreshIssue("connection", "cloud", "10001")).thenReturn(issue(SOURCE.title(), false, "indeterminate", NOW.plusSeconds(20)));
        assertThat(service.start("workspace", taskId, INPUT, "Implement selection", accepted -> {
            assertThat(accepted.updatedAt()).isEqualTo(NOW.plusSeconds(20));
            assertThat(accepted.body()).isEqualTo(SOURCE.body());
            service.persistTask(task, accepted, "Implement selection");
            assertThat(linked.get().taskId()).isEqualTo(taskId.toString());
            return task;
        }, () -> {}, false)).isSameAs(task);
        assertThat(linked.get().instructions()).isEqualTo("Implement selection");
        verify(taskStore).insert(task);
    }

    @Test
    void movesTodoToInProgressBeforeAdmittingTheTask()
    {
        JiraIssue todo = issue(SOURCE.title(), false, "new", NOW);
        JiraIssue working = issue(SOURCE.title(), false, "indeterminate", NOW.plusSeconds(1));
        when(jira.refreshIssue("connection", "cloud", "10001")).thenReturn(todo);
        when(jira.startDevelopment(todo)).thenReturn(working);
        assertThat(service.start("workspace", taskId, INPUT, "Implement", accepted -> {
            verify(jira).startDevelopment(todo);
            assertThat(accepted.updatedAt()).isEqualTo(working.updatedAt());
            return task;
        }, () -> {}, false)).isSameAs(task);
    }

    @Test
    void readsTheTicketsItPointsToOnceItsLockIsFreeAndStartsWhenThatFails()
    {
        AtomicBoolean read = new AtomicBoolean();
        doAnswer(call -> {
            // This runs on its own thread, so it would wait out the start's limit if the start still held the ticket's lock.
            read.set(JiraIssueLocks.withLock("cloud", "10001", () -> true));
            return null;
        }).when(jira).readLinkedTickets("connection", "cloud", "10001");
        long began = System.nanoTime();
        assertThat(service.start("workspace", taskId, INPUT, "Implement", accepted -> task, () -> {}, false)).isSameAs(task);
        assertThat(Duration.ofNanos(System.nanoTime() - began)).isLessThan(Duration.ofSeconds(4));
        assertThat(read).isTrue();

        doThrow(new IllegalStateException("Jira is down")).when(jira).readLinkedTickets("connection", "cloud", "10001");
        assertThat(service.start("workspace", taskId, INPUT, "Implement", accepted -> task, () -> {}, false)).isSameAs(task);
    }

    @Test
    void doesNotStartWhenTheJiraTransitionFails()
    {
        JiraIssue todo = issue(SOURCE.title(), false, "new", NOW);
        when(jira.refreshIssue("connection", "cloud", "10001")).thenReturn(todo);
        when(jira.startDevelopment(todo)).thenThrow(new IllegalStateException("Transition unavailable"));
        assertThatThrownBy(() -> service.start("workspace", taskId, INPUT, "Implement", accepted -> { throw new AssertionError("must not create"); }, () -> {}, false))
                .hasMessageContaining("Transition unavailable");
        verify(taskStore, never()).insert(any());
    }

    @Test
    void reusesAcceptedSourceWithoutCacheOrConnectionOnRetryAndProjectsOriginalTurn()
    {
        linked.set(new JiraIssueTask(taskId.toString(), "workspace", SOURCE, "Implement selection", NOW));
        AgentTurn first = mock(AgentTurn.class, withSettings().mockMaker(MockMakers.INLINE));
        TurnId initial = TurnId.random();
        when(first.id()).thenReturn(initial);
        when(turns.list(taskId)).thenReturn(ImmutableList.of(first));
        assertThat(service.start("workspace", taskId, INPUT, "Implement selection", accepted -> {
            assertThat(accepted).isEqualTo(SOURCE);
            return task;
        }, () -> {}, false)).isSameAs(task);
        assertThat(service.jiraSource(taskId.toString()).orElseThrow().initialTurnId()).contains(initial.toString());
        assertThatThrownBy(() -> service.start("workspace", taskId, INPUT, "Different instructions", ignored -> task, () -> {}, false))
                .isInstanceOf(AgentConflictException.class).hasMessageContaining("request changed");
        assertThatThrownBy(() -> service.requireAttachedSources(taskId, Optional.empty(), Optional.empty())).isInstanceOf(AgentConflictException.class);
        verifyNoInteractions(jira);
    }

    @Test
    void anotherAttemptReplacesOnlyAnEndedTaskAndTakesTheTicket()
    {
        service.persistTask(task, SOURCE, "Implement");
        TaskId next = TaskId.random();
        JiraSourceInput another = new JiraSourceInput("connection", "cloud", "10001", "APP-7", SOURCE.title(), SOURCE.body(), NOW, Optional.of(taskId.toString()));
        assertThatThrownBy(() -> service.start("workspace", next, another, "Try again", ignored -> task, () -> {}, false))
                .isInstanceOf(AgentConflictException.class).hasMessageContaining("task is gone");
        when(taskStore.find(taskId)).thenReturn(Optional.of(task));
        when(task.state()).thenReturn(TaskState.OPEN);
        assertThatThrownBy(() -> service.start("workspace", next, another, "Try again", ignored -> {
            throw new AssertionError("an open task is still the attempt");
        }, () -> {}, false)).isInstanceOf(AgentConflictException.class).hasMessageContaining("has not ended");
        assertThat(service.start("workspace", next, INPUT, "Try again", ignored -> {
            throw new AssertionError("without Start another attempt the ticket's task opens");
        }, () -> {}, false)).isSameAs(task);

        when(task.state()).thenReturn(TaskState.FAILED);
        when(task.developmentContinuationUnfinished()).thenReturn(true);
        assertThatThrownBy(() -> service.start("workspace", next, another, "Try again", ignored -> task, () -> {}, false))
                .isInstanceOf(AgentConflictException.class).hasMessageContaining("has not ended");
        when(task.developmentContinuationUnfinished()).thenReturn(false);
        assertThatThrownBy(() -> service.start("another-workspace", next, another, "Try again", ignored -> task, () -> {}, false))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("Task belongs to another workspace");
        AgentTask attempt = mock(AgentTask.class, withSettings().mockMaker(MockMakers.INLINE));
        when(attempt.id()).thenReturn(next);
        when(attempt.workspaceId()).thenReturn(Optional.of("workspace"));
        assertThat(service.start("workspace", next, another, "Try again", accepted -> {
            service.persistTask(attempt, accepted, "Try again");
            return attempt;
        }, () -> {}, false)).isSameAs(attempt);
        verify(sources).retire(taskId.toString());
        assertThat(linked.get().taskId()).as("the new attempt is the ticket's task").isEqualTo(next.toString());
    }

    @Test
    void rejectsChangedDescriptionBeforeProvisioning()
    {
        when(jira.refreshIssue("connection", "cloud", "10001")).thenReturn(issue("Changed scope", false, "indeterminate", NOW.plusSeconds(1)));
        assertThatThrownBy(() -> service.start("workspace", taskId, INPUT, "Implement", ignored -> { throw new AssertionError("must not create"); }, () -> {}, false))
                .isInstanceOf(AgentConflictException.class).hasMessageContaining("Refresh");
        verifyNoInteractions(taskStore);
    }

    @Test
    void rejectsEpicParentAndDoneBeforeAnyFreshReadOrProvisioning()
    {
        when(jira.isEpic("cloud", "10001")).thenReturn(true);
        assertThatThrownBy(() -> service.start("workspace", taskId, INPUT, "Implement", ignored -> task, () -> {}, false)).hasMessageContaining("Epic");
        when(jira.isEpic("cloud", "10001")).thenReturn(false);
        when(jira.issue("connection", "cloud", "10001")).thenReturn(issue(SOURCE.title(), true, "indeterminate", NOW));
        assertThatThrownBy(() -> service.start("workspace", taskId, INPUT, "Implement", ignored -> task, () -> {}, false)).hasMessageContaining("children");
        when(jira.issue("connection", "cloud", "10001")).thenReturn(issue(SOURCE.title(), false, "done", NOW));
        assertThatThrownBy(() -> service.start("workspace", taskId, INPUT, "Implement", ignored -> task, () -> {}, false)).hasMessageContaining("done");
        verify(jira, never()).refreshIssue(anyString(), anyString(), anyString());
        verifyNoInteractions(taskStore);
    }

    @Test
    void requiresTheAssignedWorkspaceBeforeRefreshingOrCreating()
    {
        assertThatThrownBy(() -> service.start("other-workspace", taskId, INPUT, "Implement", ignored -> task, () -> {}, false))
                .isInstanceOf(AgentConflictException.class).hasMessageContaining("another workspace");
        JiraIssue unassigned = issue(SOURCE.title(), false, "indeterminate", NOW).withMetadata(false, Optional.empty(), Optional.empty());
        when(jira.issue("connection", "cloud", "10001")).thenReturn(unassigned);
        assertThatThrownBy(() -> service.start("workspace", taskId, INPUT, "Implement", ignored -> task, () -> {}, false))
                .isInstanceOf(AgentConflictException.class).hasMessageContaining("Assign a Shifting workspace");
        verify(jira, never()).refreshIssue(anyString(), anyString(), anyString());
        verifyNoInteractions(taskStore);
    }

    @Test
    void concurrentStartsAcrossWorkspacesReuseOneTaskAndEpicWaitsForAdmission()
            throws Exception
    {
        CountDownLatch admitted = new CountDownLatch(1);
        CountDownLatch finish = new CountDownLatch(1);
        AtomicBoolean epicChanged = new AtomicBoolean();
        when(jira.isEpic("cloud", "10001")).thenAnswer(ignored -> epicChanged.get());
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = executor.submit(() -> service.start("workspace", taskId, INPUT, "Implement", accepted -> {
                admitted.countDown();
                try {
                    assertThat(finish.await(5, TimeUnit.SECONDS)).isTrue();
                }
                catch (InterruptedException failure) {
                    Thread.currentThread().interrupt();
                    throw new AssertionError(failure);
                }
                service.persistTask(task, accepted, "Implement");
                return task;
            }, () -> {}, false));
            assertThat(admitted.await(5, TimeUnit.SECONDS)).isTrue();
            var second = executor.submit(() -> service.start("other-workspace", TaskId.random(), INPUT, "Implement", ignored -> { throw new AssertionError("duplicate task"); },
                    () -> {}, false));
            var epic = executor.submit(() -> JiraIssueLocks.withLock("cloud", "10001", () -> {
                epicChanged.set(true);
                return true;
            }));
            assertThat(epicChanged).isFalse();
            finish.countDown();
            assertThat(first.get(5, TimeUnit.SECONDS)).isSameAs(task);
            assertThat(second.get(5, TimeUnit.SECONDS)).isSameAs(task);
            assertThat(epic.get(5, TimeUnit.SECONDS)).isTrue();
            verify(taskStore).insert(task);
        }
        finally {
            finish.countDown();
        }
    }

    private static JiraIssue issue(String title, boolean children, String category, Instant updatedAt)
    {
        return new JiraIssue("connection", "cloud", "10001", "APP-7", SOURCE.url(), title, SOURCE.body(), "Story",
                new JiraDtos.Status("3", "In progress", category), Optional.empty(), ImmutableList.of("bug"), Optional.empty(), Optional.empty(), children, false,
                updatedAt, Optional.empty(), Optional.empty(), ImmutableList.of(), false, Optional.empty(), Optional.of(new JiraDtos.WorkspaceLink("workspace", "Workspace")));
    }
}
