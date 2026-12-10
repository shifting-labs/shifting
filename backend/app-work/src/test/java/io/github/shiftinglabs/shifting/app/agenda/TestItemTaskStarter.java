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
package io.github.shiftinglabs.shifting.app.agenda;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.agent.core.AutomationLevel;
import io.github.shiftinglabs.shifting.agent.core.DevelopmentAutomation;
import io.github.shiftinglabs.shifting.agent.core.RepositoryIdentity;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.spi.AgentCapabilities;
import io.github.shiftinglabs.shifting.agent.spi.AgentPermissionPolicy;
import io.github.shiftinglabs.shifting.agent.spi.AgentProviderStatus;
import io.github.shiftinglabs.shifting.app.agent.InteractiveAgentTaskStarter;
import io.github.shiftinglabs.shifting.app.agent.InteractiveTaskStart;
import io.github.shiftinglabs.shifting.app.jira.JiraService;
import io.github.shiftinglabs.shifting.app.service.settings.AgentModelSetting;
import io.github.shiftinglabs.shifting.app.service.settings.AgentModelType;
import io.github.shiftinglabs.shifting.app.service.settings.AppSettingsService;
import io.github.shiftinglabs.shifting.app.service.settings.ModelSettingsService;
import io.github.shiftinglabs.shifting.app.workitem.WorkItemService;
import io.github.shiftinglabs.shifting.core.domain.WorkItem;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.store.RepositoryIssueStore;
import io.github.shiftinglabs.shifting.core.store.WorkItemStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import org.junit.jupiter.api.Test;
import org.mockito.MockMakers;

import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static io.github.shiftinglabs.shifting.agent.core.AgentTaskFixtures.created;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class TestItemTaskStarter
{
    private static final Instant NOW = Instant.parse("2026-11-14T09:00:00Z");

    @Test
    void editedPromptReplacesOnlyTheFirstMessageAndKeepsTheItemLink()
    {
        InteractiveAgentTaskStarter starter = mock(InteractiveAgentTaskStarter.class);
        ModelSettingsService models = mock(ModelSettingsService.class);
        AppSettingsService settings = mock(AppSettingsService.class);
        WorkspaceStore workspaces = mock(WorkspaceStore.class);
        WorkItemStore workItems = mock(WorkItemStore.class);
        when(workItems.find("work")).thenReturn(Optional.of(new WorkItem("work", "ws1", "Show delivery dates", WorkItem.Kind.DEVELOP, "",
                WorkItem.CompletionRule.MERGED_DELIVERY, WorkItem.State.PLANNED, 2, ImmutableList.of(), ImmutableList.of(), NOW, NOW, WorkItem.Priority.NORMAL,
                ImmutableList.of(), Optional.empty(), 0, ImmutableList.of(), Optional.empty())));
        Workspace workspace = mock(Workspace.class, withSettings().mockMaker(MockMakers.INLINE));
        when(workspaces.findById("ws1")).thenReturn(Optional.of(workspace));
        when(models.agentModel(AgentModelType.DEVELOPMENT, Optional.of("ws1")))
                .thenReturn(new AgentModelSetting(AgentModelType.DEVELOPMENT, true, "claude", "Claude Code", "opus", "Opus", Optional.empty()));
        when(models.get()).thenReturn(new ModelSettingsService.ModelSettings(ImmutableList.of(), ImmutableList.of(new ModelSettingsService.Provider("claude", "Claude Code",
                Optional.empty(), AgentProviderStatus.Readiness.READY, Optional.empty(), "", Optional.empty(),
                new AgentCapabilities(true, true, true, ImmutableSet.of(AgentPermissionPolicy.AUTO), ImmutableSet.of()), ImmutableList.of(), "opus", "")),
                ImmutableList.of(), ImmutableList.of(), Optional.empty()));
        when(settings.developmentAutomation()).thenReturn(new DevelopmentAutomation(true, AutomationLevel.DRAFT_PR, Optional.empty()));
        List<InteractiveTaskStart> sent = new ArrayList<>();
        when(starter.start(any(), any(), any(), any())).thenAnswer(call -> {
            InteractiveTaskStart start = call.getArgument(0);
            sent.add(start);
            return created(start.taskId(), Optional.of("ws1"), true, "Show delivery dates", start.laneId(), new RepositoryIdentity("owner", "repository"),
                    Path.of("/tmp/item-task"), start.defaults(), NOW);
        });
        ItemTaskStarter starts = new ItemTaskStarter(starter, models, settings, workspaces, workItems, mock(RepositoryIssueStore.class), mock(JiraService.class),
                mock(WorkItemService.class));
        ItemTaskStarter.Start canonical = starts.workItem("ws1", "work");

        starts.startWorkItem(canonical, Optional.of("Only the cart page"), "work", 2, new TaskId(UUID.randomUUID()), "edited", Runnable::run, () -> {});
        starts.startWorkItem(canonical, Optional.empty(), "work", 2, new TaskId(UUID.randomUUID()), "usual", Runnable::run, () -> {});

        assertThat(sent).extracting(InteractiveTaskStart::message).containsExactly("Only the cart page", canonical.message());
        assertThat(sent).extracting(InteractiveTaskStart::workItemId).containsOnly(Optional.of("work"));
    }
}
