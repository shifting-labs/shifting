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

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TaskState;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.core.domain.AgendaTarget;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.domain.WorkItem;
import io.github.shiftinglabs.shifting.core.hosting.HostingPullRequest;
import io.github.shiftinglabs.shifting.core.hosting.WorkspaceHostingBinding;
import io.github.shiftinglabs.shifting.core.review.AgentReviewStore;
import io.github.shiftinglabs.shifting.core.store.PullRequestStore;
import io.github.shiftinglabs.shifting.core.store.WorkItemStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockMakers;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class TestCompanionAssistantReferences
{
    private final WorkspaceStore workspaces = mock(WorkspaceStore.class);
    private final AgentTaskStore tasks = mock(AgentTaskStore.class);
    private final WorkItemStore work = mock(WorkItemStore.class);
    private final PullRequestStore pulls = mock(PullRequestStore.class);
    private final CompanionAssistantReferences references = new CompanionAssistantReferences(workspaces, tasks, work, pulls, mock(AgentReviewStore.class));

    @BeforeEach
    void setUp()
    {
        when(workspaces.isWatched("workspace")).thenReturn(true);
        when(workspaces.findHostingBinding("workspace")).thenReturn(Optional.of(new WorkspaceHostingBinding("workspace", 7, 9, Optional.empty())));
    }

    @Test
    void taskAndWorkReferencesRetainExactWorkspaceAndHostingScope()
    {
        TaskId id = TaskId.random();
        AgentTask task = mock(AgentTask.class, withSettings().mockMaker(MockMakers.INLINE));
        when(task.id()).thenReturn(id);
        when(task.workspaceId()).thenReturn(Optional.of("workspace"));
        when(task.title()).thenReturn("Task title");
        when(task.state()).thenReturn(TaskState.OPEN);
        when(tasks.find(id)).thenReturn(Optional.of(task));
        var target = AgendaTarget.of(AgendaTarget.Kind.TASK, "workspace", id.toString());
        assertThat(references.resolve(target).map(CompanionAssistantReferences.Resolved::reference)).isPresent().get().satisfies(reference -> {
            assertThat(reference.taskId()).contains(id.toString());
            assertThat(reference.workspaceId()).isEqualTo("workspace");
            assertThat(reference.hostingAccountId()).contains(7L);
            assertThat(reference.hostingRepositoryId()).contains(9L);
            assertThat(reference.state()).contains("OPEN");
        });
        when(task.title()).thenReturn("Long title ".repeat(400));
        assertThat(references.resolve(target)).isPresent().get().satisfies(resolved -> {
            assertThat(resolved.truncated()).isTrue();
            assertThat(resolved.reference().title()).hasSize(2000);
        });
        when(task.workspaceId()).thenReturn(Optional.of("other"));
        assertThat(references.resolve(target)).isEmpty();
        when(work.find("work")).thenReturn(Optional.of(TestCompanionWorkItemReader.item(WorkItem.State.PLANNED, "Criteria",
                ImmutableList.of(), ImmutableList.of(), ImmutableList.of())));
        assertThat(references.resolve(AgendaTarget.of(AgendaTarget.Kind.WORK, "workspace", "work")).map(CompanionAssistantReferences.Resolved::reference)).isPresent().get()
                .satisfies(reference -> assertThat(reference.workItemId()).contains("work"));
        when(workspaces.isWatched("workspace")).thenReturn(false);
        assertThat(references.resolve(AgendaTarget.of(AgendaTarget.Kind.WORK, "workspace", "work"))).isEmpty();
    }

    @Test
    void pullReferencesRequireStoredIdentityNumberAndOwningRepository()
    {
        PullRequest pull = mock(PullRequest.class, withSettings().mockMaker(MockMakers.INLINE));
        when(pull.repo()).thenReturn("example/project");
        when(pull.number()).thenReturn(4);
        when(pull.title()).thenReturn("Stored pull request title");
        when(pull.state()).thenReturn("open");
        when(pulls.findHostingIdentity(5)).thenReturn(Optional.of(new HostingPullRequest(5, 9, 4)));
        when(pulls.findById(5)).thenReturn(Optional.of(pull));
        var target = AgendaTarget.pull(5, "example/project", 4, Optional.of("workspace"));
        assertThat(references.resolve(target).map(CompanionAssistantReferences.Resolved::reference)).isPresent().get().satisfies(reference -> {
            assertThat(reference.kind()).isEqualTo("pullRequest");
            assertThat(reference.number()).contains(4);
            assertThat(reference.hostingAccountId()).contains(7L);
        });
        assertThat(references.resolve(AgendaTarget.pull(5, "example/project", 6, Optional.of("workspace")))).isEmpty();
        assertThat(references.resolve(AgendaTarget.pull(5, "other/project", 4, Optional.of("workspace")))).isEmpty();
        when(workspaces.findHostingBinding("workspace")).thenReturn(Optional.of(new WorkspaceHostingBinding("workspace", 7, 10, Optional.empty())));
        assertThat(references.resolve(target)).isEmpty();
        assertThat(references.resolve(AgendaTarget.of(AgendaTarget.Kind.TASK, "workspace", "not-a-uuid"))).isEmpty();
    }
}
