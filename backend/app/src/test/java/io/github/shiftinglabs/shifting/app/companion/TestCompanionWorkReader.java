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
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskDefaults;
import io.github.shiftinglabs.shifting.agent.core.AgentTurn;
import io.github.shiftinglabs.shifting.agent.core.AgentTurnSettings;
import io.github.shiftinglabs.shifting.agent.core.RepositoryIdentity;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TaskSummary;
import io.github.shiftinglabs.shifting.agent.core.TitleSource;
import io.github.shiftinglabs.shifting.agent.core.TurnId;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTurnStore;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.AgentPermissionPolicy;
import io.github.shiftinglabs.shifting.agent.spi.DevelopmentResultReport;
import io.github.shiftinglabs.shifting.app.jira.JiraService;
import io.github.shiftinglabs.shifting.app.workitem.GoalItemState;
import io.github.shiftinglabs.shifting.app.workitem.GoalItemView;
import io.github.shiftinglabs.shifting.app.workitem.GoalReferenceReader;
import io.github.shiftinglabs.shifting.app.workitem.WorkItemClosing;
import io.github.shiftinglabs.shifting.app.workitem.WorkItemService;
import io.github.shiftinglabs.shifting.app.workitem.WorkItemView;
import io.github.shiftinglabs.shifting.core.domain.CloseRule;
import io.github.shiftinglabs.shifting.core.domain.GoalItemKind;
import io.github.shiftinglabs.shifting.core.domain.WorkItem;
import io.github.shiftinglabs.shifting.core.store.RepositoryIssueStore;
import io.github.shiftinglabs.shifting.core.store.WorkItemStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static io.github.shiftinglabs.shifting.agent.core.AgentTaskFixtures.created;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TestCompanionWorkReader
{
    private static final Instant NOW = Instant.ofEpochSecond(1_800_000_000);
    private static final ObjectMapper MAPPER = new ObjectMapper().findAndRegisterModules();
    private final CompanionCatalogService catalog = mock(CompanionCatalogService.class);
    private final WorkItemStore items = mock(WorkItemStore.class);
    private final AgentTaskStore tasks = mock(AgentTaskStore.class);
    private final AgentTurnStore turns = mock(AgentTurnStore.class);
    private final CompanionIssueFacts facts = new CompanionIssueFacts(mock(WorkspaceStore.class), mock(RepositoryIssueStore.class), mock(JiraService.class));
    private final WorkItemService work = views(ImmutableList.of(), Optional.empty());
    private final GoalReferenceReader references = mock(GoalReferenceReader.class);
    private final CompanionWorkReader reader = new CompanionWorkReader(catalog, facts, items, tasks, turns, work, references, MAPPER, Clock.fixed(NOW, ZoneOffset.UTC));

    @ParameterizedTest
    @ValueSource(longs = {-1, 0, 1})
    void completedCardsExpireFromTerminalTimeEvenAfterRenaming(long millisecondsUntilExpiry)
    {
        TaskId id = TaskId.random();
        AgentTask task = created(id, Optional.of("workspace"), true, "Task", AgentLaneId.CODEX_CLI,
                RepositoryIdentity.valueOf("example/project"), Path.of("/tmp/project"),
                AgentTaskDefaults.forPermission(AgentPermissionPolicy.AUTO), NOW.minus(Duration.ofDays(60)));
        task = task.complete(new TaskSummary("Old result", Optional.empty(), task.metrics(), Optional.empty(), ImmutableList.of()),
                NOW.minus(Duration.ofDays(30)).plusMillis(millisecondsUntilExpiry), NOW.plus(Duration.ofDays(30))).withTitle("Renamed task", TitleSource.USER, NOW);
        when(tasks.listRecentInteractive("workspace", 101)).thenReturn(ImmutableList.of(task));
        var page = reader.taskResults("workspace");
        assertThat(page.truncated()).isFalse();
        if (millisecondsUntilExpiry > 0) {
            assertThat(page.results()).singleElement().satisfies(value -> {
                assertThat(value.taskId()).isEqualTo(id.toString());
                assertThat(value.cardExpiresAt()).contains(NOW.toEpochMilli() + millisecondsUntilExpiry);
                assertThat(value.text()).isEmpty();
            });
        }
        else {
            assertThat(page.results()).isEmpty();
        }
    }

    @Test
    void limitsWorkItemsAndOmitsAcceptanceHistoryAndOtherWorkspaceData()
            throws Exception
    {
        when(items.recent("workspace", 101)).thenReturn(IntStream.range(0, 101).mapToObj(index -> item("work-" + index, index == 0 ? "other" : "workspace"))
                .collect(toImmutableList()));
        var result = reader.workItems("workspace");
        assertThat(result.workItems()).hasSize(99).noneMatch(value -> value.id().equals("work-0"));
        assertThat(result.workItems()).allMatch(value -> value.source().equals("local") && value.ref().isEmpty() && value.labels().isEmpty());
        assertThat(result.truncated()).isTrue();
        assertThat(MAPPER.writeValueAsString(result)).doesNotContain("private acceptance criteria", "history", "contextLinks");
        verify(items, never()).list("workspace");
        verify(catalog).watchedWorkspace("workspace");
    }

    @Test
    void countsLinkedPullRequestsAcrossRepositoriesAndSaysWhereClosingStands()
    {
        when(items.recent("workspace", 101)).thenReturn(ImmutableList.of(item("work", "workspace")));
        List<GoalItemView> links = ImmutableList.of(view(GoalItemKind.PULL_REQUEST, "example/app#4", GoalItemState.MERGED),
                view(GoalItemKind.PULL_REQUEST, "Example/App#5", GoalItemState.WORKING), view(GoalItemKind.PULL_REQUEST, "example/templates#2", GoalItemState.MERGED),
                view(GoalItemKind.TASK, "task", GoalItemState.WORKING));
        WorkItemClosing ready = new WorkItemClosing(new CloseRule(CloseRule.Mode.ASK, Optional.empty(), true), "SHOP-1", WorkItemClosing.Stage.READY, "Ready", false);
        var reader = new CompanionWorkReader(catalog, facts, items, tasks, turns, views(links, Optional.of(ready)), references, MAPPER, Clock.fixed(NOW, ZoneOffset.UTC));
        assertThat(reader.workItems("workspace").workItems()).singleElement().satisfies(row -> {
            assertThat(row.pullRequests()).isEqualTo(3);
            assertThat(row.pullRequestsMerged()).isEqualTo(2);
            assertThat(row.repositories()).isEqualTo(2);
            assertThat(row.closeStage()).contains("READY");
        });
        WorkItemClosing dismissed = new WorkItemClosing(ready.rule(), "SHOP-1", WorkItemClosing.Stage.READY, "Ready", true);
        var after = new CompanionWorkReader(catalog, facts, items, tasks, turns, views(links, Optional.of(dismissed)), references, MAPPER, Clock.fixed(NOW, ZoneOffset.UTC));
        assertThat(after.workItems("workspace").workItems().getFirst().closeStage()).isEmpty();
    }

    @Test
    void offersPullRequestsAndTasksFromEveryRepositoryToLink()
    {
        when(references.linkCandidates("locale")).thenReturn(ImmutableList.of(view(GoalItemKind.PULL_REQUEST, "other/templates#21", GoalItemState.WORKING),
                view(GoalItemKind.ISSUE, "example/app#1", GoalItemState.IDLE), view(GoalItemKind.TASK, "task", GoalItemState.ENDED)));
        var found = reader.linkCandidates("locale");
        assertThat(found.candidates()).extracting(CompanionWorkItemContract.Link::key).containsExactly("other/templates#21", "task");
        assertThat(found.truncated()).isTrue();
        assertThat(found.search()).isEqualTo("locale");
    }

    @Test
    void readsLatestResultsInOneBatchAndNeverReadsTurnHistory()
    {
        TaskId taskId = TaskId.random();
        AgentTask task = created(taskId, Optional.of("workspace"), true, "Investigate the change", AgentLaneId.CODEX_CLI,
                RepositoryIdentity.valueOf("example/project"), Path.of("/tmp/project"), AgentTaskDefaults.forPermission(AgentPermissionPolicy.AUTO), NOW);
        AgentTurnSettings settings = new AgentTurnSettings(Optional.empty(), Optional.empty(), AgentPermissionPolicy.AUTO, Duration.ZERO,
                ImmutableList.of(), Optional.empty(), Optional.empty());
        AgentTurn latest = AgentTurn.accepted(TurnId.random(), taskId, "turn-key", settings, NOW)
                .withDevelopmentResult(new DevelopmentResultReport(true, Optional.of("The result is ready")));
        when(tasks.listRecentInteractive("workspace", 101)).thenReturn(ImmutableList.of(task));
        when(turns.findLatestDevelopmentResults(ImmutableSet.of(taskId))).thenReturn(ImmutableMap.of(taskId, latest));

        var result = reader.taskResults("workspace");
        assertThat(result.results()).hasSize(1).first().satisfies(value -> {
            assertThat(value.taskId()).isEqualTo(taskId.toString());
            assertThat(value.text()).contains("The result is ready");
            assertThat(value.readyForDelivery()).contains(true);
        });
        verify(turns).findLatestDevelopmentResults(ImmutableSet.of(taskId));
        verify(turns, never()).list(taskId);
        verify(tasks, never()).listByWorkspace("workspace");
    }

    @Test
    void expiredResultBodiesLeaveCompactIdentitiesAndDoNotUseNewerMetadata()
    {
        TaskId id = TaskId.random();
        AgentTask task = created(id, Optional.of("workspace"), true, "Completed task", AgentLaneId.CODEX_CLI,
                RepositoryIdentity.valueOf("example/project"), Path.of("/tmp/project"),
                AgentTaskDefaults.forPermission(AgentPermissionPolicy.AUTO), NOW.minus(Duration.ofDays(30)));
        Instant terminalAt = NOW.minus(Duration.ofDays(7));
        task = task.complete(new TaskSummary("Expired fallback text", Optional.empty(), task.metrics(), Optional.empty(), ImmutableList.of()),
                terminalAt, NOW.plus(Duration.ofDays(30))).withTitle("Completed task", TitleSource.USER, NOW);
        when(tasks.listRecentInteractive("workspace", 101)).thenReturn(ImmutableList.of(task));
        var result = reader.taskResults("workspace");
        assertThat(result.results()).singleElement().satisfies(value -> {
            assertThat(value.taskId()).isEqualTo(id.toString());
            assertThat(value.title()).isEqualTo("Completed task");
            assertThat(value.text()).isEmpty();
            assertThat(value.expiresAt()).isEqualTo(NOW.toEpochMilli());
        });
        AgentTurnSettings settings = new AgentTurnSettings(Optional.empty(), Optional.empty(), AgentPermissionPolicy.AUTO, Duration.ZERO,
                ImmutableList.of(), Optional.empty(), Optional.empty());
        AgentTurn turn = AgentTurn.accepted(TurnId.random(), id, "result", settings, terminalAt)
                .withDevelopmentResult(new DevelopmentResultReport(true, Optional.of("Expired reported result")));
        when(turns.findLatestDevelopmentResults(ImmutableSet.of(id))).thenReturn(ImmutableMap.of(id, turn));
        assertThat(reader.taskResults("workspace").results()).singleElement().satisfies(value -> {
            assertThat(value.text()).isEmpty();
            assertThat(value.turnId()).contains(turn.id().toString());
            assertThat(value.readyForDelivery()).contains(true);
        });
        var before = new CompanionWorkReader(catalog, facts, items, tasks, turns, work, references, MAPPER, Clock.fixed(NOW.minusMillis(1), ZoneOffset.UTC));
        assertThat(before.taskResults("workspace").results()).singleElement().satisfies(value -> {
            assertThat(value.text()).contains("Expired reported result");
            assertThat(value.expiresAt()).isEqualTo(NOW.toEpochMilli());
        });
    }

    /** The desktop's view of each item, with these links and this close rule. */
    static WorkItemService views(List<GoalItemView> links, Optional<WorkItemClosing> closing)
    {
        WorkItemService service = mock(WorkItemService.class);
        when(service.view(any())).thenAnswer(call -> {
            WorkItem item = call.getArgument(0);
            return new WorkItemView(item.id(), item.workspaceId(), item.title(), item.kind(), item.acceptanceCriteria(), item.completionRule(), item.state(),
                    item.revision(), links, item.history(), item.createdAt(), item.updatedAt(), item.priority(), item.blockedBy(), item.epicId(), item.epicRank(),
                    false, item.contextLinks(), closing);
        });
        return service;
    }

    static GoalItemView view(GoalItemKind kind, String key, GoalItemState state)
    {
        return new GoalItemView(kind, key, "Link", "Linked " + key, state, state.name(), false, Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty());
    }

    private static WorkItem item(String id, String workspace)
    {
        return new WorkItem(id, workspace, "Work", WorkItem.Kind.DEVELOP, "private acceptance criteria", WorkItem.CompletionRule.ACCEPTED_RESULT,
                WorkItem.State.PLANNED, 0, ImmutableList.of(), ImmutableList.of(), NOW, NOW, WorkItem.Priority.NORMAL, ImmutableList.of(), Optional.empty(), 0,
                ImmutableList.of(), Optional.empty());
    }
}
