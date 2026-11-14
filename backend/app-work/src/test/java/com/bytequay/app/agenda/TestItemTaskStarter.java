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
package com.bytequay.app.agenda;

import com.bytequay.agent.core.AutomationLevel;
import com.bytequay.agent.core.DevelopmentAutomation;
import com.bytequay.agent.core.RepositoryIdentity;
import com.bytequay.agent.core.TaskId;
import com.bytequay.agent.spi.AgentCapabilities;
import com.bytequay.agent.spi.AgentPermissionPolicy;
import com.bytequay.agent.spi.AgentProviderStatus;
import com.bytequay.app.agent.InteractiveAgentTaskStarter;
import com.bytequay.app.agent.InteractiveTaskStart;
import com.bytequay.app.jira.JiraService;
import com.bytequay.app.service.settings.AgentModelSetting;
import com.bytequay.app.service.settings.AgentModelType;
import com.bytequay.app.service.settings.AppSettingsService;
import com.bytequay.app.service.settings.ModelSettingsService;
import com.bytequay.app.workitem.WorkItemService;
import com.bytequay.core.domain.WorkItem;
import com.bytequay.core.domain.Workspace;
import com.bytequay.core.store.RepositoryIssueStore;
import com.bytequay.core.store.WorkItemStore;
import com.bytequay.core.store.WorkspaceStore;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSet;
import org.junit.jupiter.api.Test;
import org.mockito.MockMakers;

import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static com.bytequay.agent.core.AgentTaskFixtures.created;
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
                ImmutableList.of(), Optional.empty(), 0, ImmutableList.of())));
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
