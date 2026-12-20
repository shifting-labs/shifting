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
package io.github.shiftinglabs.shifting.app.companion;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TaskState;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.app.agenda.ItemTaskStarter;
import io.github.shiftinglabs.shifting.app.agent.IssueSourceInput;
import io.github.shiftinglabs.shifting.app.jira.JiraService;
import io.github.shiftinglabs.shifting.app.service.epic.EpicSources;
import io.github.shiftinglabs.shifting.app.workitem.GoalItemState;
import io.github.shiftinglabs.shifting.app.workitem.GoalItemView;
import io.github.shiftinglabs.shifting.app.workitem.WorkItemClosing;
import io.github.shiftinglabs.shifting.core.domain.CloseRule;
import io.github.shiftinglabs.shifting.core.domain.GoalItem;
import io.github.shiftinglabs.shifting.core.domain.GoalItemKind;
import io.github.shiftinglabs.shifting.core.domain.IssueTask;
import io.github.shiftinglabs.shifting.core.domain.RepositoryIssue;
import io.github.shiftinglabs.shifting.core.domain.WorkItem;
import io.github.shiftinglabs.shifting.core.domain.WorkItemContextLink;
import io.github.shiftinglabs.shifting.core.domain.WorkItemEvent;
import io.github.shiftinglabs.shifting.core.domain.WorkItemLink;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.hosting.WorkspaceHostingBinding;
import io.github.shiftinglabs.shifting.core.store.IssueDevelopmentStore;
import io.github.shiftinglabs.shifting.core.store.JiraIssueTaskStore;
import io.github.shiftinglabs.shifting.core.store.RepositoryIssueStore;
import io.github.shiftinglabs.shifting.core.store.WorkItemStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockMakers;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class TestCompanionWorkItemReader
{
    private static final Instant NOW = Instant.ofEpochMilli(2_000_000_000_000L);
    private static final ObjectMapper MAPPER = new ObjectMapper().findAndRegisterModules();
    private final Workspace workspace = TestCompanionCatalogService.workspace("workspace", "Project");
    private final CompanionCatalogService catalog = mock(CompanionCatalogService.class);
    private final WorkItemStore items = mock(WorkItemStore.class);
    private final WorkspaceStore workspaces = mock(WorkspaceStore.class);
    private final AgentTaskStore tasks = mock(AgentTaskStore.class);
    private final ItemTaskStarter starts = mock(ItemTaskStarter.class);
    private final EpicSources epics = mock(EpicSources.class);
    private final RepositoryIssueStore issues = mock(RepositoryIssueStore.class);
    private final IssueDevelopmentStore issueTasks = mock(IssueDevelopmentStore.class);
    private final JiraService jira = mock(JiraService.class);
    private final CompanionWorkItemReader reader = new CompanionWorkItemReader(catalog, new CompanionIssueFacts(workspaces, issues, jira), items, workspaces, tasks, starts,
            epics, issues, issueTasks, mock(JiraIssueTaskStore.class), jira, TestCompanionWorkReader.views(ImmutableList.of(), Optional.empty()), MAPPER,
            Clock.fixed(NOW, ZoneOffset.UTC));

    @BeforeEach
    void setUp()
    {
        when(catalog.watchedWorkspace("workspace")).thenReturn(workspace);
        when(starts.workItem("workspace", "work")).thenReturn(new ItemTaskStarter.Start("workspace", "Canonical", Optional.empty(), Optional.empty(), Optional.of("work")));
        when(workspaces.findHostingBinding("workspace")).thenReturn(Optional.of(new WorkspaceHostingBinding("workspace", 7, 10, Optional.empty())));
    }

    @Test
    void carriesLinkedWorkFromAnyRepositoryAndTheCloseRule()
    {
        when(items.find("work")).thenReturn(Optional.of(item(WorkItem.State.PLANNED, "", ImmutableList.of(), ImmutableList.of(), ImmutableList.of())));
        List<GoalItemView> links = ImmutableList.of(TestCompanionWorkReader.view(GoalItemKind.PULL_REQUEST, "other/templates#18", GoalItemState.MERGED),
                TestCompanionWorkReader.view(GoalItemKind.TASK, "task", GoalItemState.WORKING),
                TestCompanionWorkReader.view(GoalItemKind.ISSUE, "example/project#1", GoalItemState.IDLE));
        WorkItemClosing closing = new WorkItemClosing(new CloseRule(CloseRule.Mode.ASK, Optional.of("Done"), true), "SHOP-1", WorkItemClosing.Stage.WAITING,
                "Waiting on 1 task", false);
        var reader = new CompanionWorkItemReader(catalog, new CompanionIssueFacts(workspaces, issues, jira), items, workspaces, tasks, starts, epics, issues, issueTasks,
                mock(JiraIssueTaskStore.class), jira, TestCompanionWorkReader.views(links, Optional.of(closing)), MAPPER, Clock.fixed(NOW, ZoneOffset.UTC));
        var detail = reader.detail("workspace", "work");
        assertThat(detail.links()).extracting(link -> link.kind() + " " + link.key() + " " + link.state())
                .containsExactly("PULL_REQUEST other/templates#18 MERGED", "TASK task WORKING");
        assertThat(detail.closing()).hasValueSatisfying(value -> {
            assertThat(value.mode()).isEqualTo("ASK");
            assertThat(value.status()).contains("Done");
            assertThat(value.stage()).isEqualTo("WAITING");
            assertThat(value.detail()).isEqualTo("Waiting on 1 task");
        });
    }

    @Test
    void retainsOnlyWorkspaceOwnedLinksAndBoundedPublicData()
            throws Exception
    {
        TaskId wrong = TaskId.random();
        AgentTask task = task(wrong, "other", TaskState.OPEN);
        when(tasks.find(wrong)).thenReturn(Optional.of(task));
        List<WorkItemLink> links = ImmutableList.of(link(GoalItemKind.TASK, wrong.toString(), WorkItemLink.taskIdentity(wrong.toString())),
                link(GoalItemKind.PULL_REQUEST, "example/project#7", "PULL_REQUEST:github.com:example/project#7"),
                link(GoalItemKind.PULL_REQUEST, "other/project#8", "PULL_REQUEST:github.com:other/project#8"));
        WorkItem item = item(WorkItem.State.PLANNED, "\u0001".repeat(65536), links,
                ImmutableList.of(new WorkItemContextLink("other", "Other workspace")), ImmutableList.of("other"));
        when(items.find("work")).thenReturn(Optional.of(item));
        when(items.find("other")).thenReturn(Optional.empty());
        var detail = reader.detail("workspace", "work");
        assertThat(detail.taskLinks()).isEmpty();
        assertThat(detail.contextLinks()).isEmpty();
        assertThat(detail.blockedBy()).isEmpty();
        assertThat(detail.pullRequestLinks()).hasSize(1).first().satisfies(link -> {
            assertThat(link.hostingAccountId()).isEqualTo(7);
            assertThat(link.number()).isEqualTo(7);
        });
        assertThat(detail.truncated()).isTrue();
        assertThat(detail.startAvailability()).isEqualTo("sourceUnavailable");
        String wire = MAPPER.writeValueAsString(detail);
        assertThat(wire).doesNotContain("private history", "localRepositoryPath", "other/project");
        assertThat(MAPPER.writeValueAsBytes(detail).length).isLessThanOrEqualTo(128 * 1024);
        verify(items, never()).list("workspace");
    }

    @Test
    void localTerminalAttemptsCanStartNewWorkButOpenTasksAndConcludedWorkCannot()
    {
        TaskId id = TaskId.random();
        var link = link(GoalItemKind.TASK, id.toString(), WorkItemLink.taskIdentity(id.toString()));
        doReturn(Optional.of(task(id, "workspace", TaskState.COMPLETED))).when(tasks).find(id);
        when(items.find("work")).thenReturn(Optional.of(item(WorkItem.State.WORKING, "Criteria", ImmutableList.of(link), ImmutableList.of(), ImmutableList.of())));
        assertThat(reader.detail("workspace", "work").startAvailability()).isEqualTo("available");
        assertThat(reader.start("workspace", "work", 7, new CompanionWorkItemContract.Local()).workItemId()).contains("work");
        assertThatThrownBy(() -> reader.start("workspace", "work", 6, new CompanionWorkItemContract.Local())).hasMessageContaining("changed");
        doReturn(Optional.of(task(id, "workspace", TaskState.OPEN))).when(tasks).find(id);
        assertThat(reader.detail("workspace", "work").startAvailability()).isEqualTo("existingTask");
        assertThatThrownBy(() -> reader.start("workspace", "work", 7, new CompanionWorkItemContract.Local())).hasMessageContaining("cannot start");
        when(items.find("work")).thenReturn(Optional.of(item(WorkItem.State.DONE, "Criteria", ImmutableList.of(), ImmutableList.of(), ImmutableList.of())));
        assertThat(reader.detail("workspace", "work").startAvailability()).isEqualTo("terminal");
    }

    @Test
    void shortenedAttemptHistoryStillAllowsNewWorkAndKeepsAnOpenTaskVisible()
    {
        List<WorkItemLink> links = IntStream.range(0, 33).mapToObj(index -> {
            TaskId id = TaskId.random();
            doReturn(Optional.of(task(id, "workspace", TaskState.COMPLETED))).when(tasks).find(id);
            return link(GoalItemKind.TASK, id.toString(), WorkItemLink.taskIdentity(id.toString()));
        }).collect(toImmutableList());
        when(items.find("work")).thenReturn(Optional.of(item(WorkItem.State.WORKING, "Criteria", links, ImmutableList.of(), ImmutableList.of())));
        assertThat(reader.detail("workspace", "work").taskLinks()).hasSize(32);
        assertThat(reader.detail("workspace", "work").startAvailability()).isEqualTo("available");
        TaskId current = TaskId.valueOf(links.getLast().reference().key());
        doReturn(Optional.of(task(current, "workspace", TaskState.OPEN))).when(tasks).find(current);
        var changed = reader.detail("workspace", "work");
        assertThat(changed.startAvailability()).isEqualTo("existingTask");
        assertThat(changed.taskLinks()).anyMatch(link -> link.taskId().equals(current.toString()) && link.state().equals("OPEN"));
    }

    @Test
    void sourceVersionAndTerminalSourceOwnershipAreIndependentOfWorkRevision()
    {
        var link = link(GoalItemKind.ISSUE, "example/project#7", "ISSUE:github.com:70");
        when(items.find("work")).thenReturn(Optional.of(item(WorkItem.State.PLANNED, "Criteria", ImmutableList.of(link), ImmutableList.of(), ImmutableList.of())));
        when(starts.workItem("workspace", "work")).thenReturn(new ItemTaskStarter.Start("workspace", "Implement source", Optional.of(
                new IssueSourceInput(70, 7, NOW, Optional.empty())), Optional.empty(), Optional.empty()));
        when(issues.find(any(), any(), eq(7))).thenReturn(Optional.of(new RepositoryIssue(70, 7, "Source", "Source body", "user", "", "https://example.com/issue/7",
                ImmutableList.of(), ImmutableList.of(), 0, NOW, NOW, Optional.empty())));
        var source = new CompanionWorkItemContract.Issue(70, 7, NOW.toEpochMilli());
        assertThat(reader.detail("workspace", "work").source()).contains(source);
        assertThat(reader.detail("workspace", "work").author()).contains("user");
        assertThatThrownBy(() -> reader.start("workspace", "work", 7, new CompanionWorkItemContract.Issue(70, 7, NOW.toEpochMilli() - 1)))
                .hasMessageContaining("changed");
        IssueTask current = mock(IssueTask.class, withSettings().mockMaker(MockMakers.INLINE));
        TaskId ended = TaskId.random();
        when(current.workspaceId()).thenReturn("workspace");
        when(current.taskId()).thenReturn(ended.toString());
        when(issueTasks.findTask("github.com", 70)).thenReturn(Optional.of(current));
        doReturn(Optional.of(task(ended, "workspace", TaskState.FAILED))).when(tasks).find(ended);
        assertThat(reader.detail("workspace", "work").startAvailability()).isEqualTo("sourceAttemptEnded");
        assertThatThrownBy(() -> reader.start("workspace", "work", 7, source)).hasMessageContaining("cannot start");
        when(epics.marked("workspace", link.identity())).thenReturn(true);
        assertThat(reader.detail("workspace", "work").startAvailability()).isEqualTo("epic");
    }

    @Test
    void excessiveOrAmbiguousLinksFailClosedAndWrongWorkspaceIsUnavailable()
    {
        List<WorkItemLink> links = IntStream.range(0, 129).mapToObj(index -> link(GoalItemKind.PULL_REQUEST, "example/project#" + (index + 1),
                "PULL_REQUEST:github.com:example/project#" + (index + 1))).collect(toImmutableList());
        when(items.find("work")).thenReturn(Optional.of(item(WorkItem.State.PLANNED, "Criteria", links, ImmutableList.of(), ImmutableList.of())));
        var bounded = reader.detail("workspace", "work");
        assertThat(bounded.pullRequestLinks()).hasSize(32);
        assertThat(bounded.startAvailability()).isEqualTo("sourceUnavailable");
        when(items.find("work")).thenReturn(Optional.of(item(WorkItem.State.PLANNED, "Criteria", ImmutableList.of(
                link(GoalItemKind.ISSUE, "example/project#1", "ISSUE:github.com:1"), link(GoalItemKind.ISSUE, "example/project#2", "ISSUE:github.com:2")),
                ImmutableList.of(), ImmutableList.of())));
        assertThat(reader.detail("workspace", "work").startAvailability()).isEqualTo("sourceAmbiguous");
        assertThatThrownBy(() -> reader.detail("other", "work")).isInstanceOf(CompanionReadUnavailable.class).hasMessageContaining("unavailable");
    }

    static WorkItem item(WorkItem.State state, String criteria, List<WorkItemLink> links, List<WorkItemContextLink> context, List<String> blocked)
    {
        return new WorkItem("work", "workspace", "Work", WorkItem.Kind.DEVELOP, criteria, WorkItem.CompletionRule.MERGED_DELIVERY, state, 7, links,
                ImmutableList.of(new WorkItemEvent("operation", "fingerprint", "EDIT", "private history", NOW)), NOW, NOW, WorkItem.Priority.NORMAL,
                blocked, Optional.empty(), 0, context, Optional.empty());
    }

    static WorkItemLink link(GoalItemKind kind, String key, String identity)
    {
        return new WorkItemLink(identity, new GoalItem(kind, key, "Link", "Linked title", NOW));
    }

    private static AgentTask task(TaskId id, String workspace, TaskState state)
    {
        AgentTask task = mock(AgentTask.class, withSettings().mockMaker(MockMakers.INLINE));
        when(task.id()).thenReturn(id);
        when(task.workspaceId()).thenReturn(Optional.of(workspace));
        when(task.title()).thenReturn("Attempt");
        when(task.state()).thenReturn(state);
        return task;
    }
}
