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
import io.github.shiftinglabs.shifting.core.domain.GoalItem;
import io.github.shiftinglabs.shifting.core.domain.GoalItemKind;
import io.github.shiftinglabs.shifting.core.domain.HostedIssueSource;
import io.github.shiftinglabs.shifting.core.domain.IssueEpic;
import io.github.shiftinglabs.shifting.core.domain.IssueTask;
import io.github.shiftinglabs.shifting.core.domain.JiraIssueSource;
import io.github.shiftinglabs.shifting.core.domain.JiraIssueTask;
import io.github.shiftinglabs.shifting.core.domain.PullRequestIdentity;
import io.github.shiftinglabs.shifting.core.domain.PullRequestRef;
import io.github.shiftinglabs.shifting.core.domain.RepoRef;
import io.github.shiftinglabs.shifting.core.domain.RepositoryIssue;
import io.github.shiftinglabs.shifting.core.domain.RepositoryIssuePage;
import io.github.shiftinglabs.shifting.core.domain.WorkItem;
import io.github.shiftinglabs.shifting.core.domain.WorkItemEvent;
import io.github.shiftinglabs.shifting.core.domain.WorkItemLink;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.store.IssueDevelopmentStore;
import io.github.shiftinglabs.shifting.core.store.JiraIssueTaskStore;
import io.github.shiftinglabs.shifting.core.store.RepositoryIssueStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockMakers;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class TestIssueDevelopmentService
{
    private static final Instant NOW = Instant.parse("2026-09-16T00:00:00Z");
    private static final RepoRef REPO = RepoRef.of("upstream", "repo");
    private static final HostedIssueSource SOURCE = new HostedIssueSource("github.com", 70, REPO.fullName(), 7,
            "https://github.com/upstream/repo/issues/7", "Fix selection", "Keep selection when switching tabs", NOW);
    private static final IssueSourceInput INPUT = new IssueSourceInput(70, 7, NOW, Optional.empty());
    private final IssueDevelopmentStore sources = mock(IssueDevelopmentStore.class);
    private final RepositoryIssueStore issues = mock(RepositoryIssueStore.class);
    private final WorkspaceStore workspaces = mock(WorkspaceStore.class);
    private final AgentTaskService tasks = mock(AgentTaskService.class);
    private final AgentTaskStore taskStore = mock(AgentTaskStore.class);
    private final AgentUnitOfWork unitOfWork = mock(AgentUnitOfWork.class);
    private final AgentTurnStore turns = mock(AgentTurnStore.class);
    private final WorkspaceIssueService remote = mock(WorkspaceIssueService.class);
    private final AtomicReference<IssueTask> linked = new AtomicReference<>();
    private final AtomicReference<IssueEpic> epic = new AtomicReference<>();
    private final AgentTask task = mock(AgentTask.class, withSettings().mockMaker(MockMakers.INLINE));
    private final TaskId taskId = TaskId.random();
    private final WorkItemService workItems = mock(WorkItemService.class);
    private final JiraService jira = mock(JiraService.class);
    private final JiraIssueTaskStore tickets = mock(JiraIssueTaskStore.class);
    private final WriteVersion writes = new WriteVersion();
    private final IssueDevelopmentService service = new IssueDevelopmentService(sources, issues, workspaces, tasks, taskStore,
            unitOfWork, remote, Clock.fixed(NOW, ZoneOffset.UTC), turns, workItems, tickets, jira, writes);

    @BeforeEach
    void setUp()
    {
        Workspace workspace = mock(Workspace.class, withSettings().mockMaker(MockMakers.INLINE));
        when(workspace.issueHost()).thenReturn("github.com");
        when(workspace.id()).thenReturn("workspace");
        when(workspaces.findHostingRepositoryId("workspace")).thenReturn(Optional.of(2L));
        when(workspace.monitoredRepository()).thenReturn(REPO);
        when(workspace.monitoredRepositoryId()).thenReturn(2L);
        when(workspaces.findById(anyString())).thenReturn(Optional.of(workspace));
        when(issues.find(any(), any(), eq(7))).thenReturn(Optional.of(new RepositoryIssue(70, 7, SOURCE.title(), SOURCE.body(), "alice", "", SOURCE.url(),
                ImmutableList.of(), ImmutableList.of("alice"), 0, NOW, NOW, Optional.empty())));
        when(sources.findEpic("github.com", 70)).thenAnswer(ignored -> Optional.ofNullable(epic.get()));
        when(sources.findTask("github.com", 70)).thenAnswer(ignored -> Optional.ofNullable(linked.get()));
        when(sources.findByTaskId(taskId.toString())).thenAnswer(ignored -> Optional.ofNullable(linked.get()));
        doAnswer(invocation -> {
            epic.set(invocation.getArgument(0));
            return null;
        }).when(sources).saveEpic(any());
        doAnswer(invocation -> {
            linked.set(invocation.getArgument(0));
            return null;
        }).when(sources).insertTask(any());
        when(unitOfWork.execute(any())).thenAnswer(invocation -> invocation.<Supplier<?>>getArgument(0).get());
        when(remote.source("workspace", 7, true)).thenReturn(SOURCE);
        when(task.id()).thenReturn(taskId);
        when(task.workspaceId()).thenReturn(Optional.of("workspace"));
        when(tasks.getInteractive("workspace", taskId)).thenReturn(task);
    }

    @Test
    void commentsOnlyOnTheAttachedIssueForThePublishedPullRequest()
    {
        String id = taskId.toString();
        linked.set(new IssueTask(id, "workspace", SOURCE, Optional.empty(), NOW));
        PullRequestIdentity pull = publication(Optional.of(SOURCE), Optional.empty(), true);
        service.pullRequestPublished(id, pull);
        service.pullRequestEnded("workspace", "work", "upstream/repo#9", pull.url(), false);
        service.pullRequestEnded("workspace", "work", "upstream/repo#8", pull.url(), true);
        linked.set(null);
        service.pullRequestEnded("workspace", "work", "upstream/repo#8", pull.url(), false);
        verify(remote).comment("workspace", 7, "Pull request published: " + pull.url());
        verify(remote).comment("workspace", 7, "Pull request merged: " + pull.url());
        verify(remote, never()).comment("workspace", 7, "Pull request closed without merging: " + pull.url());
        verifyNoInteractions(jira);
    }

    @Test
    void optingOutOfJiraPublicationStillAllowsOneClosureComment()
    {
        String id = taskId.toString();
        JiraIssueSource ticket = new JiraIssueSource("site", "cloud", "1", "DEMO-1", "https://example.net/browse/DEMO-1", "Filters", "", NOW);
        when(tickets.findBySource("cloud", "1")).thenReturn(Optional.of(new JiraIssueTask(id, "workspace", ticket, "Implement", NOW)));
        PullRequestIdentity pull = publication(Optional.empty(), Optional.of(ticket), false);
        service.pullRequestPublished(id, pull);
        verifyNoInteractions(jira);
        when(workItems.beginComment(any(), anyString(), anyString())).thenReturn(true, false);
        service.pullRequestEnded("workspace", "work", "upstream/repo#8", pull.url(), false);
        service.pullRequestEnded("workspace", "work", "upstream/repo#8", pull.url(), false);
        verify(jira).comment(eq("site"), eq("cloud"), eq("1"), eq("Pull request closed without merging: " + pull.url()), any(), anyString(), eq(Optional.empty()));
    }

    private PullRequestIdentity publication(Optional<HostedIssueSource> issue, Optional<JiraIssueSource> ticket, boolean publish)
    {
        String id = taskId.toString();
        PullRequestIdentity pull = new PullRequestIdentity(PullRequestRef.of("upstream", "repo", 8), "https://github.com/upstream/repo/pull/8",
                REPO, "feature", "head", REPO, "main", "base", PullRequestIdentity.State.OPEN, true, "author");
        WorkItemLink attempt = new WorkItemLink(WorkItemLink.taskIdentity(id), new GoalItem(GoalItemKind.TASK, id, "Task", "Filters", NOW),
                issue, ticket, Optional.of(new WorkItemLink.PullRequestUpdates(publish, true)));
        WorkItem work = mock(WorkItem.class, withSettings().mockMaker(MockMakers.INLINE));
        when(work.id()).thenReturn("work");
        when(work.workspaceId()).thenReturn("workspace");
        when(work.links()).thenReturn(ImmutableList.of(attempt));
        when(work.history()).thenReturn(ImmutableList.of(new WorkItemEvent(WorkItemService.publication(id, "upstream/repo#8"), "", "LINKED", "Published", NOW)));
        when(workItems.requireItem("workspace", "work")).thenReturn(work);
        when(workItems.forTask(id)).thenReturn(Optional.of(work));
        when(workItems.publishedPullRequest(id, pull)).thenReturn(Optional.of(attempt));
        when(workItems.beginComment(any(), anyString(), anyString())).thenReturn(true);
        return pull;
    }

    @Test
    void observedSourceVersionRejectsMetadataChangesBeforeTaskPreparation()
    {
        when(remote.source("workspace", 7, true)).thenReturn(new HostedIssueSource(SOURCE.host(), SOURCE.issueId(), SOURCE.repo(), SOURCE.number(), SOURCE.url(),
                SOURCE.title(), SOURCE.body(), NOW.plusSeconds(1)));
        assertThatThrownBy(() -> service.start("workspace", taskId, INPUT, "Implement", accepted -> {
            throw new AssertionError("Changed source reached preparation");
        }, true)).hasMessageContaining("changed");
        verify(issues).updateContent(2L, 7, SOURCE.title(), SOURCE.body(), NOW.plusSeconds(1));
        verify(taskStore, never()).insert(any());
    }

    @Test
    void markingAnEpicChangesOnlyItsLocalClassificationAndUnmarkingRemovesItsEpicView()
    {
        assertThat(service.setEpic("workspace", 7, true).isEpic()).isTrue();
        verifyNoInteractions(workItems);
        assertThat(service.setEpic("workspace", 7, false).isEpic()).isFalse();
        verify(workItems).releaseEpic("workspace", "ISSUE:github.com:70");
        verifyNoInteractions(remote, tasks, taskStore);
    }

    @Test
    void sourceProvenanceUsesOldestRootTurnAndNeverInventsInstructions()
    {
        service.persistTask(task, SOURCE, "Use the existing selection model");
        AgentTurn first = mock(AgentTurn.class, withSettings().mockMaker(MockMakers.INLINE));
        AgentTurn followup = mock(AgentTurn.class, withSettings().mockMaker(MockMakers.INLINE));
        TurnId firstId = TurnId.random();
        when(first.id()).thenReturn(firstId);
        when(turns.list(taskId)).thenReturn(ImmutableList.of(first, followup));
        IssueDevelopmentService.Source<HostedIssueSource> source = service.source(taskId.toString()).orElseThrow();
        assertThat(source.initialTurnId()).contains(firstId.toString());
        assertThat(source.instructions()).isEqualTo("Use the existing selection model");
        linked.set(new IssueTask(taskId.toString(), "workspace", SOURCE, Optional.empty(), NOW));
        assertThat(service.source(taskId.toString()).orElseThrow().instructions()).isEmpty();
    }

    @Test
    void issueCreationCannotReuseAnUnrelatedTaskOrDropItsSourceOnRetry()
    {
        when(taskStore.find(taskId)).thenReturn(Optional.of(task));
        assertThatThrownBy(() -> service.start("workspace", taskId, INPUT, "Implement", ignored -> task, false))
                .isInstanceOf(AgentConflictException.class).hasMessageContaining("without this issue source");
        service.persistTask(task, SOURCE, "Implement");
        assertThatThrownBy(() -> service.requireAttachedSources(taskId, Optional.empty(), Optional.empty())).isInstanceOf(AgentConflictException.class);
    }

    @Test
    void epicRefusesStartBeforeRemoteReadOrTaskCreation()
    {
        service.setEpic("other-workspace", 7, true);
        assertThatThrownBy(() -> service.start("workspace", taskId, INPUT, "Implement", ignored -> {
            throw new AssertionError("must not create");
        }, false)).isInstanceOf(AgentConflictException.class).hasMessageContaining("Epic");
        verifyNoInteractions(remote, taskStore, tasks);
        verify(remote, never()).source(anyString(), anyInt(), anyBoolean());
    }

    @Test
    void changedDescriptionRefreshesCacheAndRequiresAcceptanceBeforeCreation()
    {
        HostedIssueSource changed = new HostedIssueSource("github.com", 70, REPO.fullName(), 7, SOURCE.url(), SOURCE.title(), "New scope", NOW.plusSeconds(1));
        when(remote.source("workspace", 7, true)).thenReturn(changed);
        assertThatThrownBy(() -> service.start("workspace", taskId, INPUT, "Implement", ignored -> {
            throw new AssertionError("must not create");
        }, false)).isInstanceOf(AgentConflictException.class).hasMessageStartingWith("Issue changed.");
        verify(issues).updateContent(2, 7, changed.title(), changed.body(), changed.updatedAt());
        verifyNoInteractions(taskStore);
    }

    @Test
    void commentOnlyUpdateAcceptsFreshSnapshotAndSuppliesSourceContext()
    {
        HostedIssueSource comment = new HostedIssueSource("github.com", 70, REPO.fullName(), 7, SOURCE.url(), SOURCE.title(), SOURCE.body(), NOW.plusSeconds(1));
        when(remote.source("workspace", 7, true)).thenReturn(comment);
        assertThat(service.start("workspace", taskId, INPUT, "Please add regression coverage", source -> {
            service.persistTask(task, source, "Please add regression coverage");
            return task;
        }, false)).isSameAs(task);
        assertThat(linked.get().source()).isEqualTo(comment);
        assertThat(linked.get().instructions()).contains("Please add regression coverage");
        verify(taskStore).insert(task);
    }

    @Test
    void commentOnlyUpdateDoesNotInvalidateRetryAfterProviderPreflightFailure()
    {
        HostedIssueSource comment = new HostedIssueSource("github.com", 70, REPO.fullName(), 7, SOURCE.url(), SOURCE.title(), SOURCE.body(), NOW.plusSeconds(1));
        when(remote.source("workspace", 7, true)).thenReturn(comment);
        assertThatThrownBy(() -> service.start("workspace", taskId, INPUT, "Implement", ignored -> {
            throw new IllegalStateException("provider not ready");
        }, false)).hasMessage("provider not ready");
        verify(issues, never()).updateContent(anyLong(), anyInt(), anyString(), anyString(), any());
        assertThat(service.start("workspace", taskId, INPUT, "Implement", ignored -> task, false)).isSameAs(task);
    }

    @Test
    void changedWorkspaceRepositoryRefusesPreparedTaskAndSourceWrite()
    {
        Workspace changed = mock(Workspace.class, withSettings().mockMaker(MockMakers.INLINE));
        when(changed.issueHost()).thenReturn("github.com");
        when(changed.monitoredRepository()).thenReturn(RepoRef.of("different", "upstream"));
        when(workspaces.findById("workspace")).thenReturn(Optional.of(changed));
        assertThatThrownBy(() -> service.persistTask(task, SOURCE, "Implement"))
                .isInstanceOf(AgentConflictException.class).hasMessageContaining("Workspace issue repository changed");
        verifyNoInteractions(taskStore);
        verify(sources, never()).insertTask(any());
    }

    @Test
    void duplicateAcrossWorkspacesReturnsExistingTaskWithoutNewAdmission()
    {
        service.persistTask(task, SOURCE, "Implement");
        assertThat(service.start("another-workspace", TaskId.random(), INPUT, "Different draft", ignored -> {
            throw new AssertionError("must reuse existing task");
        }, false)).isSameAs(task);
        verifyNoInteractions(remote);
        verify(tasks).getInteractive("workspace", taskId);
    }

    @Test
    void anotherAttemptReplacesOnlyAnEndedTaskAndTakesTheIssue()
    {
        service.persistTask(task, SOURCE, "Implement");
        TaskId next = TaskId.random();
        IssueSourceInput another = new IssueSourceInput(70, 7, NOW, Optional.of(taskId.toString()));
        assertThatThrownBy(() -> service.start("workspace", next, another, "Try again", ignored -> task, false))
                .isInstanceOf(AgentConflictException.class).hasMessageContaining("task is gone");
        when(taskStore.find(taskId)).thenReturn(Optional.of(task));
        when(task.state()).thenReturn(TaskState.OPEN);
        assertThatThrownBy(() -> service.start("workspace", next, another, "Try again", ignored -> {
            throw new AssertionError("an open task is still the attempt");
        }, false)).isInstanceOf(AgentConflictException.class).hasMessageContaining("has not ended");
        assertThat(service.start("workspace", next, INPUT, "Try again", ignored -> {
            throw new AssertionError("without Start another attempt the issue's task opens");
        }, false)).isSameAs(task);

        when(task.state()).thenReturn(TaskState.FAILED);
        when(task.developmentContinuationUnfinished()).thenReturn(true);
        assertThatThrownBy(() -> service.start("workspace", next, another, "Try again", ignored -> task, false))
                .isInstanceOf(AgentConflictException.class).hasMessageContaining("has not ended");
        when(task.developmentContinuationUnfinished()).thenReturn(false);
        assertThatThrownBy(() -> service.start("another-workspace", next, another, "Try again", ignored -> task, false))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("Task belongs to another workspace");
        AgentTask attempt = mock(AgentTask.class, withSettings().mockMaker(MockMakers.INLINE));
        when(attempt.id()).thenReturn(next);
        when(attempt.workspaceId()).thenReturn(Optional.of("workspace"));
        assertThat(service.start("workspace", next, another, "Try again", accepted -> {
            service.persistTask(attempt, accepted, "Try again");
            return attempt;
        }, false)).isSameAs(attempt);
        verify(sources).retireTask(taskId.toString());
        assertThat(linked.get().taskId()).as("the new attempt is the issue's task").isEqualTo(next.toString());
    }

    @Test
    void retryUsesAcceptedSourceAfterCacheEvictionAndRejectsChangedInstructions()
    {
        service.persistTask(task, SOURCE, "Implement");
        when(issues.find(any(), any(), eq(7))).thenReturn(Optional.empty());
        assertThat(service.start("workspace", taskId, INPUT, "Implement", accepted -> {
            assertThat(accepted).isEqualTo(SOURCE);
            return task;
        }, false)).isSameAs(task);
        assertThatThrownBy(() -> service.start("workspace", taskId, INPUT, "Changed", ignored -> task, false))
                .isInstanceOf(AgentConflictException.class).hasMessageContaining("request changed");
        verifyNoInteractions(remote);
        verify(issues, never()).find(anyLong(), anyInt());
    }

    @Test
    void attentionReturnsTheWholeCachedRepositoryWithoutCredentialsOrRemoteReads()
    {
        RepositoryIssue cached = issues.find(workspaces, workspaces.findById("workspace").orElseThrow(), 7).orElseThrow();
        RepositoryIssuePage page = new RepositoryIssuePage(2, REPO, ImmutableList.of(cached), 0, Integer.MAX_VALUE, 1, false, Optional.of(NOW));
        when(issues.findPage(any(), any(), eq(0), eq(Integer.MAX_VALUE))).thenReturn(page);
        assertThat(service.attention("workspace")).isSameAs(page);
        verifyNoInteractions(remote);
    }

    @Test
    void openIssuesLeaveOutTheirTextAndAreReadAgainOnlyAfterAWrite()
    {
        RepositoryIssue cached = issues.find(workspaces, workspaces.findById("workspace").orElseThrow(), 7).orElseThrow();
        RepositoryIssuePage page = new RepositoryIssuePage(2, REPO, ImmutableList.of(cached), 0, Integer.MAX_VALUE, 1, false, Optional.of(NOW));
        when(issues.findPage(any(), any(), eq(0), eq(Integer.MAX_VALUE))).thenReturn(page);
        assertThat(cached.body()).isNotEmpty();
        assertThat(service.attentionWithoutBodies("workspace").issues()).singleElement().satisfies(issue -> {
            assertThat(issue.title()).isEqualTo(cached.title());
            assertThat(issue.body()).isEmpty();
        });

        writes.written("agent_task");
        service.attentionWithoutBodies("workspace");
        verify(issues, times(1)).findPage(any(), any(), eq(0), eq(Integer.MAX_VALUE));

        when(issues.findPage(any(), any(), eq(0), eq(Integer.MAX_VALUE)))
                .thenReturn(new RepositoryIssuePage(2, REPO, ImmutableList.of(), 0, Integer.MAX_VALUE, 0, false, Optional.of(NOW)));
        writes.written("hosting_issue_rows");
        assertThat(service.attentionWithoutBodies("workspace").issues()).isEmpty();
    }

    @Test
    void concurrentStartsAcrossWorkspacesCreateOnce()
            throws Exception
    {
        AtomicInteger creations = new AtomicInteger();
        CountDownLatch creating = new CountDownLatch(1);
        CountDownLatch finish = new CountDownLatch(1);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = executor.submit(() -> service.start("workspace", taskId, INPUT, "Implement", source -> {
                creations.incrementAndGet();
                creating.countDown();
                await(finish);
                service.persistTask(task, source, "Implement");
                return task;
            }, false));
            assertThat(creating.await(5, TimeUnit.SECONDS)).isTrue();
            var second = executor.submit(() -> service.start("another-workspace", TaskId.random(), INPUT, "Implement", ignored -> {
                creations.incrementAndGet();
                return task;
            }, false));
            finish.countDown();
            assertThat(first.get(5, TimeUnit.SECONDS)).isSameAs(task);
            assertThat(second.get(5, TimeUnit.SECONDS)).isSameAs(task);
        }
        assertThat(creations.get()).isEqualTo(1);
        verify(remote).source("workspace", 7, true);
    }

    @Test
    void epicUpdateAndStartShareCanonicalLock()
            throws Exception
    {
        CountDownLatch creating = new CountDownLatch(1);
        CountDownLatch finish = new CountDownLatch(1);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = executor.submit(() -> service.start("workspace", taskId, INPUT, "Implement", source -> {
                creating.countDown();
                await(finish);
                assertThat(epic.get()).isNull();
                service.persistTask(task, source, "Implement");
                return task;
            }, false));
            assertThat(creating.await(5, TimeUnit.SECONDS)).isTrue();
            var mark = executor.submit(() -> service.setEpic("another-workspace", 7, true));
            finish.countDown();
            first.get(5, TimeUnit.SECONDS);
            assertThat(mark.get(5, TimeUnit.SECONDS).isEpic()).isTrue();
        }
        assertThat(service.start("workspace", taskId, INPUT, "Implement", ignored -> {
            throw new AssertionError("Epic must not admit a new turn");
        }, false)).isSameAs(task);
    }

    private static void await(CountDownLatch latch)
    {
        try {
            if (!latch.await(5, TimeUnit.SECONDS)) {
                throw new AssertionError("Timed out waiting for test operation");
            }
        }
        catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        }
    }
}
