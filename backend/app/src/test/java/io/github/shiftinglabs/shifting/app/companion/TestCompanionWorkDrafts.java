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
import com.google.common.util.concurrent.MoreExecutors;
import io.github.shiftinglabs.shifting.app.jira.JiraService;
import io.github.shiftinglabs.shifting.app.workitem.GoalItemState;
import io.github.shiftinglabs.shifting.app.workitem.GoalItemView;
import io.github.shiftinglabs.shifting.app.workitem.UnifiedWorkItem;
import io.github.shiftinglabs.shifting.app.workitem.WorkDrafts;
import io.github.shiftinglabs.shifting.app.workitem.WorkItemPublicationService;
import io.github.shiftinglabs.shifting.app.workitem.WorkItemService;
import io.github.shiftinglabs.shifting.app.workitem.WorkItemView;
import io.github.shiftinglabs.shifting.core.domain.CloseRule;
import io.github.shiftinglabs.shifting.core.domain.GoalItemKind;
import io.github.shiftinglabs.shifting.core.domain.WorkItem;
import io.github.shiftinglabs.shifting.core.store.WorkItemStore;
import io.github.shiftinglabs.shifting.integration.jira.JiraConnections;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TestCompanionWorkDrafts
{
    private static final Instant NOW = Instant.ofEpochSecond(1_800_000_000);
    private static final String ID = "6b0c8c38-3a3b-4a5e-9d3f-2f4bb6a1c0d7";
    private final WorkDrafts model = mock(WorkDrafts.class);
    private final WorkItemService work = mock(WorkItemService.class);
    private final WorkItemPublicationService publications = mock(WorkItemPublicationService.class);
    private final WorkItemStore items = mock(WorkItemStore.class);
    private final CompanionWorkDrafts drafts = new CompanionWorkDrafts(model, work, publications, items, mock(JiraConnections.class), mock(JiraService.class),
            MoreExecutors.newDirectExecutorService(), Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void draftsInTheBackgroundAndKeepsTheConversationForTheNextWords()
    {
        WorkDrafts.Draft draft = new WorkDrafts.Draft("Spanish copy for refund emails", "Translate the refund email.", "", Optional.of(WorkDrafts.Destination.JIRA),
                ImmutableList.of("sample/app"));
        when(model.answerWork(eq(Optional.empty()), eq(WorkDrafts.Destination.JIRA), anyList())).thenReturn(new WorkDrafts.Reply("Here is a draft.", Optional.of(draft), false));
        drafts.ask(ID, WorkDrafts.Destination.JIRA, "Spanish copy for the refund emails");
        var read = drafts.read(ID);
        assertThat(read.state()).isEqualTo("ready");
        assertThat(read.messages()).extracting(CompanionReadContract.DraftMessage::role).containsExactly("user", "agent");
        assertThat(read.draft()).hasValueSatisfying(value -> {
            assertThat(value.title()).isEqualTo("Spanish copy for refund emails");
            assertThat(value.destination()).isEqualTo("JIRA");
            assertThat(value.repositories()).containsExactly("sample/app");
        });

        when(model.answerWork(eq(Optional.empty()), eq(WorkDrafts.Destination.JIRA), anyList())).thenThrow(new IllegalStateException("The model isn't ready"));
        drafts.ask(ID, WorkDrafts.Destination.JIRA, "Shorter, please");
        assertThat(drafts.read(ID).state()).isEqualTo("failed");
        assertThat(drafts.read(ID).error()).contains("The model isn't ready");
        assertThat(drafts.read(ID).draft()).isPresent();
        assertThatThrownBy(() -> drafts.read("7b0c8c38-3a3b-4a5e-9d3f-2f4bb6a1c0d7")).isInstanceOf(CompanionReadUnavailable.class);
    }

    @Test
    void createsTheDraftedIssueOncePublishesItAndAsksBeforeClosing()
    {
        WorkDrafts.Draft draft = new WorkDrafts.Draft("Show the delivery date", "Under the cart total.", "", Optional.of(WorkDrafts.Destination.ISSUE),
                ImmutableList.of("sample/app"));
        when(model.answerWork(any(), any(), anyList())).thenReturn(new WorkDrafts.Reply("Drafted.", Optional.of(draft), false));
        drafts.ask(ID, WorkDrafts.Destination.LOCAL, "Show the delivery date in the cart");
        when(work.create(eq("workspace"), anyString(), eq("Show the delivery date"), eq(WorkItem.Kind.DEVELOP), eq("Under the cart total."),
                eq(WorkItem.CompletionRule.MERGED_DELIVERY))).thenReturn(view(ImmutableList.of()));
        GoalItemView issue = new GoalItemView(GoalItemKind.ISSUE, "sample/app#201", "Issue", "Show the delivery date", GoalItemState.IDLE, "Open", false,
                Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty());
        when(publications.publish(eq("workspace"), anyString(), any())).thenReturn(view(ImmutableList.of(issue)));
        when(work.setCloseRule(eq("workspace"), anyString(), eq(2L), any())).thenReturn(view(ImmutableList.of(issue)));
        drafts.create(ID, "workspace", Optional.empty());
        verify(publications).publish(eq("workspace"), anyString(), eq(new WorkItemPublicationService.Publication(UnifiedWorkItem.Source.ISSUE, 1, Optional.empty(),
                Optional.empty(), Optional.empty(), Optional.empty())));
        verify(work).setCloseRule(eq("workspace"), anyString(), eq(2L), eq(Optional.of(new CloseRule(CloseRule.Mode.ASK, Optional.empty(), true))));
        assertThat(drafts.read(ID).state()).isEqualTo("created");
        assertThat(drafts.read(ID).workspaceId()).contains("workspace");
        assertThatThrownBy(() -> drafts.ask(ID, WorkDrafts.Destination.LOCAL, "Again")).hasMessageContaining("already created");
    }

    @Test
    void aTicketNeedsItsSiteProjectAndWorkType()
    {
        WorkDrafts.Draft draft = new WorkDrafts.Draft("Spanish copy", "Translate it.", "", Optional.of(WorkDrafts.Destination.JIRA), ImmutableList.of());
        when(model.answerWork(any(), any(), anyList())).thenReturn(new WorkDrafts.Reply("Drafted.", Optional.of(draft), false));
        drafts.ask(ID, WorkDrafts.Destination.JIRA, "Spanish copy");
        assertThatThrownBy(() -> drafts.create(ID, "workspace", Optional.empty())).hasMessageContaining("Jira site, project and work type");
        verify(work, never()).create(anyString(), anyString(), anyString(), any(), anyString(), any());
    }

    private static WorkItemView view(List<GoalItemView> links)
    {
        return new WorkItemView("work", "workspace", "Work", WorkItem.Kind.DEVELOP, "", WorkItem.CompletionRule.MERGED_DELIVERY, WorkItem.State.PLANNED,
                links.isEmpty() ? 1 : 2, links, ImmutableList.of(), NOW, NOW, WorkItem.Priority.NORMAL, ImmutableList.of(), Optional.empty(), 0, false, ImmutableList.of(),
                Optional.empty());
    }
}
