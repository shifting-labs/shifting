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
package io.github.shiftinglabs.shifting.app.workitem;

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskNotFoundException;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskService;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TaskState;
import io.github.shiftinglabs.shifting.agent.core.WorktreeMutationClaim;
import io.github.shiftinglabs.shifting.app.jira.JiraService;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestService;
import io.github.shiftinglabs.shifting.app.workspace.TaskPullRequestOwnership;
import io.github.shiftinglabs.shifting.core.domain.GoalItem;
import io.github.shiftinglabs.shifting.core.domain.GoalItemKind;
import io.github.shiftinglabs.shifting.core.domain.IssueTask;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.domain.PullRequestPage;
import io.github.shiftinglabs.shifting.core.domain.RepoRef;
import io.github.shiftinglabs.shifting.core.domain.RepositoryIssue;
import io.github.shiftinglabs.shifting.core.domain.RepositoryIssuePage;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.store.IssueDevelopmentStore;
import io.github.shiftinglabs.shifting.core.store.JiraIssueTaskStore;
import io.github.shiftinglabs.shifting.core.store.PullRequestTaskStore;
import io.github.shiftinglabs.shifting.core.store.RepositoryIssueStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import io.github.shiftinglabs.shifting.integration.jira.JiraDtos;
import io.github.shiftinglabs.shifting.integration.jira.JiraIssue;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.mockito.MockMakers;
import org.springframework.beans.factory.ObjectProvider;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class TestGoalReferenceReader
{
    private static final Instant NOW = Instant.parse("2026-09-28T10:00:00Z");
    private static final RepoRef REPO = RepoRef.of("owner", "repository");
    private static final String WORKSPACE = "workspace-1";
    private static final TaskId TASK = TaskId.random();

    private final WorkspaceStore workspaces = mock(WorkspaceStore.class);
    private final PullRequestService pullRequests = mock(PullRequestService.class);
    private final RepositoryIssueStore issues = mock(RepositoryIssueStore.class);
    private final IssueDevelopmentStore development = mock(IssueDevelopmentStore.class);
    private final JiraService jira = mock(JiraService.class);
    @SuppressWarnings("unchecked")
    private final ObjectProvider<JiraService> jiraProvider = mock(ObjectProvider.class);
    private final AgentTaskService tasks = mock(AgentTaskService.class);
    private final GoalReferenceReader reader = new GoalReferenceReader(workspaces, pullRequests, issues, development, jiraProvider, tasks, new TickingClock(),
            mock(JiraIssueTaskStore.class), mock(PullRequestTaskStore.class), mock(TaskPullRequestOwnership.class));

    @BeforeEach
    void setUp()
    {
        Workspace workspace = mock(Workspace.class, withSettings().mockMaker(MockMakers.INLINE));
        when(workspace.issueHost()).thenReturn("github.com");
        when(workspace.id()).thenReturn(WORKSPACE);
        when(workspace.monitoredRepository()).thenReturn(REPO);
        when(workspace.monitoredRepositoryId()).thenReturn(7L);
        when(workspaces.findById(WORKSPACE)).thenReturn(Optional.of(workspace));
        when(jiraProvider.getObject()).thenReturn(jira);

        PullRequest merged = pullRequest(30702, "Retry Warehouse commits", "merged", false);
        PullRequest draft = pullRequest(31264, "Keep deletion vectors in checkpoints", "open", true);
        when(pullRequests.findWorkspaceStored(WORKSPACE, "owner/repository", 30702)).thenReturn(Optional.of(merged));
        when(pullRequests.findWorkspaceStored(WORKSPACE, "owner/repository", 31264)).thenReturn(Optional.of(draft));
        when(pullRequests.listWorkspacePullRequests(eq(WORKSPACE), anyInt(), anyInt(), anyString()))
                .thenReturn(new PullRequestPage(ImmutableList.of(draft), 0, 8, 1, 1, false));

        RepositoryIssue issue = new RepositoryIssue(90, 31190, "Table store checkpoint drops deletion vectors", "", "alice", "",
                "https://github.com/owner/repository/issues/31190", ImmutableList.of(), ImmutableList.of(), 0, NOW, NOW);
        when(issues.find(ArgumentMatchers.any(), ArgumentMatchers.any(), ArgumentMatchers.eq(31190))).thenReturn(Optional.of(issue));
        when(issues.findPage(any(), any(), anyInt(), anyInt()))
                .thenReturn(new RepositoryIssuePage(7L, REPO, ImmutableList.of(issue), 0, 500, 1, false, Optional.of(NOW)));
        when(development.findTask("github.com", 90)).thenReturn(Optional.of(mock(IssueTask.class, withSettings().mockMaker(MockMakers.INLINE))));

        JiraIssue ticket = ticket("ENG-412", "Validate the fix on staging", new JiraDtos.Status("3", "Blocked", "indeterminate"));
        when(jira.issue("connection", "cloud", "10412")).thenReturn(ticket);
        when(jira.cachedIssues()).thenReturn(ImmutableList.of(ticket));

        AgentTask running = mock(AgentTask.class, withSettings().mockMaker(MockMakers.INLINE));
        when(running.id()).thenReturn(TASK);
        when(running.title()).thenReturn("Fix table store checkpoints");
        when(running.state()).thenReturn(TaskState.OPEN);
        when(running.worktreeMutationClaim()).thenReturn(Optional.of(new WorktreeMutationClaim(WorktreeMutationClaim.Kind.TURN, "turn-1", NOW)));
        when(running.updatedAt()).thenReturn(NOW);
        when(tasks.getInteractive(eq(WORKSPACE), any(TaskId.class))).thenAnswer(invocation -> {
            if (invocation.getArgument(1).equals(TASK)) {
                return running;
            }
            throw new AgentTaskNotFoundException(invocation.getArgument(1));
        });
        when(tasks.list(WORKSPACE, 100)).thenReturn(ImmutableList.of(running));
    }

    @Test
    void absentOpenIssueCacheIsUnknownEvenAfterASuccessfulSync()
    {
        GoalItem saved = new GoalItem(GoalItemKind.ISSUE, "owner/repository#31190", "#31190", "Saved issue", NOW);
        when(issues.find(ArgumentMatchers.any(), ArgumentMatchers.any(), ArgumentMatchers.eq(31190))).thenReturn(Optional.empty());
        assertThat(reader.view(WORKSPACE, saved).state()).isEqualTo(GoalItemState.UNKNOWN);
        assertThat(reader.view(WORKSPACE, saved).title()).isEqualTo("Saved issue");
    }

    @Test
    void failedTasksAndUnmergedClosuresAreEndedActivityRatherThanDelivery()
    {
        AgentTask task = tasks.getInteractive(WORKSPACE, TASK);
        when(task.state()).thenReturn(TaskState.FAILED);
        GoalItem saved = new GoalItem(GoalItemKind.TASK, TASK.toString(), "Task", task.title(), NOW);
        assertThat(reader.view(WORKSPACE, saved).state()).isEqualTo(GoalItemState.ENDED);
        assertThat(reader.view(WORKSPACE, saved).status()).isEqualTo("Failed");
        when(task.state()).thenReturn(TaskState.COMPLETED);
        assertThat(reader.view(WORKSPACE, saved).state()).isEqualTo(GoalItemState.ENDED);
        PullRequest closed = pullRequest(30702, "Abandoned", "closed", false);
        when(pullRequests.findWorkspaceStored(WORKSPACE, "owner/repository", 30702)).thenReturn(Optional.of(closed));
        GoalItem pull = new GoalItem(GoalItemKind.PULL_REQUEST, "owner/repository#30702", "#30702", "Saved PR", NOW);
        assertThat(reader.view(WORKSPACE, pull).state()).isEqualTo(GoalItemState.ENDED);
        PullRequest merged = pullRequest(30702, "Merged", "merged", false);
        when(pullRequests.findWorkspaceStored(WORKSPACE, "owner/repository", 30702)).thenReturn(Optional.of(merged));
        assertThat(reader.view(WORKSPACE, pull).state()).isEqualTo(GoalItemState.MERGED);
    }

    @Test
    void readsLinksAndSearchesPullRequestsAndTasksOfAnotherWorkspace()
    {
        Workspace own = workspaces.findById(WORKSPACE).orElseThrow();
        Workspace other = mock(Workspace.class, withSettings().mockMaker(MockMakers.INLINE));
        when(other.id()).thenReturn("workspace-2");
        when(other.issueHost()).thenReturn("gitlab.example.com");
        when(other.monitoredRepository()).thenReturn(RepoRef.of("internal", "console"));
        when(workspaces.findAll()).thenReturn(ImmutableList.of(own, other));
        PullRequest console = pullRequest(219, "Show partition filter errors", "open", false);
        when(console.repo()).thenReturn("internal/console");
        when(pullRequests.findWorkspaceStored("workspace-2", "internal/console", 219)).thenReturn(Optional.of(console));
        when(pullRequests.listWorkspacePullRequests(eq("workspace-2"), anyInt(), anyInt(), anyString()))
                .thenReturn(new PullRequestPage(ImmutableList.of(console), 0, 8, 1, 1, false));
        TaskId backportId = TaskId.random();
        AgentTask backport = mock(AgentTask.class, withSettings().mockMaker(MockMakers.INLINE));
        when(backport.id()).thenReturn(backportId);
        when(backport.title()).thenReturn("Backport the fix");
        when(backport.state()).thenReturn(TaskState.OPEN);
        when(backport.updatedAt()).thenReturn(NOW);
        when(backport.workspaceId()).thenReturn(Optional.of("workspace-2"));
        when(tasks.find(backportId)).thenReturn(Optional.of(backport));
        when(tasks.getInteractive("workspace-2", backportId)).thenReturn(backport);
        when(tasks.list("workspace-2", 100)).thenReturn(ImmutableList.of(backport));

        assertThat(reader.view(WORKSPACE, new GoalItem(GoalItemKind.PULL_REQUEST, "internal/console#219", "#219", "Saved", NOW)).state())
                .isEqualTo(GoalItemState.WORKING);
        assertThat(reader.requireLink(WORKSPACE, GoalItemKind.PULL_REQUEST, "Internal/Console#219").identity())
                .isEqualTo("PULL_REQUEST:gitlab.example.com:internal/console#219");
        assertThat(reader.view(WORKSPACE, new GoalItem(GoalItemKind.TASK, backportId.toString(), "Task", "Saved", NOW)).title()).isEqualTo("Backport the fix");
        assertThat(reader.linkCandidates("")).extracting(GoalItemView::key)
                .containsExactly("owner/repository#31264", TASK.toString(), "internal/console#219", backportId.toString());
    }

    @Test
    void aTicketKeepsJirasOwnPriorityUnmappedBesideItsBlockedStatus()
    {
        GoalItemView view = reader.view(WORKSPACE, new GoalItem(GoalItemKind.JIRA, "connection:cloud:10412", "ENG-412", "Saved ticket", NOW));
        assertThat(view.priority()).contains("Highest");
        assertThat(view.blocked()).isTrue();
    }

    private static PullRequest pullRequest(int number, String title, String state, boolean draft)
    {
        PullRequest pull = mock(PullRequest.class, withSettings().mockMaker(MockMakers.INLINE));
        when(pull.repo()).thenReturn("owner/repository");
        when(pull.number()).thenReturn(number);
        when(pull.title()).thenReturn(title);
        when(pull.state()).thenReturn(state);
        when(pull.draft()).thenReturn(draft);
        when(pull.htmlUrl()).thenReturn("https://github.com/owner/repository/pull/" + number);
        when(pull.updatedAt()).thenReturn(NOW);
        when(pull.mergedAt()).thenReturn("merged".equals(state) ? NOW : null);
        return pull;
    }

    private static JiraIssue ticket(String key, String title, JiraDtos.Status status)
    {
        return new JiraIssue("connection", "cloud", "10412", key, "https://example.atlassian.net/browse/" + key, title, "", "Task", status, Optional.empty(),
                ImmutableList.of(), Optional.of(new JiraDtos.Choice("2", "Highest")), Optional.empty(), false, false, NOW, Optional.empty(), Optional.empty(),
                ImmutableList.of(), false, Optional.empty(), Optional.empty());
    }

    /** One second later on every read, so goals created in one test keep their order. */
    private static final class TickingClock
            extends Clock
    {
        private Instant now = NOW;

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
        public synchronized Instant instant()
        {
            now = now.plusSeconds(1);
            return now;
        }
    }
}
