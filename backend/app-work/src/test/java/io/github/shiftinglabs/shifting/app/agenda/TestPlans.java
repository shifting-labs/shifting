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
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.app.workitem.GoalItemState;
import io.github.shiftinglabs.shifting.app.workitem.GoalItemView;
import io.github.shiftinglabs.shifting.app.workitem.WorkItemService;
import io.github.shiftinglabs.shifting.app.workitem.WorkItemView;
import io.github.shiftinglabs.shifting.core.domain.AgendaDay;
import io.github.shiftinglabs.shifting.core.domain.AgendaItem;
import io.github.shiftinglabs.shifting.core.domain.AgendaTarget;
import io.github.shiftinglabs.shifting.core.domain.GoalItemKind;
import io.github.shiftinglabs.shifting.core.domain.WorkItem;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.store.AgendaStore;
import io.github.shiftinglabs.shifting.core.store.EpicStore;
import io.github.shiftinglabs.shifting.core.store.WorkItemStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockMakers;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class TestPlans
{
    private static final Instant NOW = Instant.parse("2026-12-23T09:00:00Z");
    private static final LocalDate TODAY = LocalDate.ofInstant(NOW, ZoneId.systemDefault());

    private final AgendaStore days = mock(AgendaStore.class);
    private final AgendaReader reader = mock(AgendaReader.class);
    private final WorkspaceStore workspaces = mock(WorkspaceStore.class);
    private final WorkItemStore items = mock(WorkItemStore.class);
    private final WorkItemService work = mock(WorkItemService.class);
    private final EpicStore epics = mock(EpicStore.class);
    private final List<WorkItem> stored = new ArrayList<>();
    private final Plans plans = new Plans(days, reader, workspaces, items, work, epics, Clock.fixed(NOW, ZoneId.systemDefault()));

    @BeforeEach
    void setUp()
    {
        Workspace workspace = mock(Workspace.class, withSettings().mockMaker(MockMakers.INLINE));
        when(workspace.id()).thenReturn("ws1");
        when(workspaces.findAll()).thenReturn(ImmutableList.of(workspace));
        when(items.list("ws1")).thenReturn(stored);
        when(epics.find(anyString())).thenReturn(Optional.empty());
        when(reader.epicSource(any(), anyString())).thenAnswer(call -> Optional.of(new AgendaReader.EpicSource("Epic " + call.getArgument(1),
                AgendaTarget.of(AgendaTarget.Kind.WORK, "ws1", "epic"))));
        when(days.find(any())).thenReturn(Optional.empty());
    }

    @Test
    void showsWhatIsBehindWhatTodayAddsAndWhatComesAfter()
    {
        piece("list", "compaction", WorkItem.State.DONE, 0, NOW.minusSeconds(9000), ImmutableList.of());
        piece("group", "compaction", WorkItem.State.DONE, 1, NOW.minusSeconds(3000), ImmutableList.of());
        piece("merge", "compaction", WorkItem.State.PLANNED, 2, NOW.minusSeconds(3000), ImmutableList.of());
        piece("writes", "compaction", WorkItem.State.PLANNED, 3, NOW.minusSeconds(3000), ImmutableList.of("merge"));
        piece("old", "compaction", WorkItem.State.DROPPED, 4, NOW, ImmutableList.of());
        today(pick("work:merge", AgendaTarget.of(AgendaTarget.Kind.WORK, "ws1", "merge")));

        assertThat(plans.groups()).singleElement().satisfies(group -> {
            assertThat(group.key()).isEqualTo("epic:compaction");
            assertThat(group.title()).isEqualTo("Epic compaction");
            assertThat(group.parts()).extracting(PlanGroup.Part::name, part -> part.done().isPresent(), PlanGroup.Part::today).containsExactly(
                    tuple("list", true, false), tuple("group", true, false), tuple("merge", false, true), tuple("writes", false, false));
            assertThat(group.last()).contains("group");
            assertThat(group.picks()).containsExactly("work:merge");
            // The next piece waits for today's pick, which is still what comes after it.
            assertThat(group.next()).contains("writes");
        });
    }

    @Test
    void aPickOnThePiecesPullRequestBelongsToItsEpic()
    {
        piece("merge", "compaction", WorkItem.State.WORKING, 0, NOW, ImmutableList.of(), "owner/repo#41");
        today(pick("pr:owner/repo#41", AgendaTarget.pull(41, "Owner/Repo", 41, Optional.of("ws1"))),
                pick("pr:owner/repo#42", AgendaTarget.pull(42, "owner/repo", 42, Optional.of("ws1"))));

        assertThat(plans.groups()).singleElement().satisfies(group -> {
            assertThat(group.picks()).containsExactly("pr:owner/repo#41");
            assertThat(group.parts()).extracting(PlanGroup.Part::today).containsExactly(true);
            assertThat(group.next()).isEmpty();
        });
    }

    @Test
    void picksComeFirstThenTheEpicsWorkedOnLastUpToThree()
    {
        for (String epic : ImmutableList.of("one", "two", "three", "four")) {
            piece(epic + "-piece", epic, WorkItem.State.PLANNED, 0, NOW.minusSeconds(epic.length()), ImmutableList.of());
        }
        piece("three-done", "finished", WorkItem.State.DONE, 0, NOW, ImmutableList.of());
        today(pick("work:three-piece", AgendaTarget.of(AgendaTarget.Kind.WORK, "ws1", "three-piece")));

        assertThat(plans.groups()).extracting(PlanGroup::key).containsExactly("epic:three", "epic:one", "epic:two");
    }

    @Test
    void anEpicStaysWhileTheListShowsThePickThatFinishedIt()
    {
        piece("last", "compaction", WorkItem.State.DONE, 0, NOW, ImmutableList.of());
        assertThat(plans.groups()).isEmpty();

        today(pick("work:last", AgendaTarget.of(AgendaTarget.Kind.WORK, "ws1", "last")));
        assertThat(plans.groups()).singleElement().satisfies(group -> {
            assertThat(group.parts()).extracting(part -> part.done().isPresent(), PlanGroup.Part::today).containsExactly(tuple(true, false));
            // The pick itself says what was finished.
            assertThat(group.last()).isEmpty();
        });
    }

    private void today(AgendaItem... picks)
    {
        when(days.find(TODAY)).thenReturn(Optional.of(new AgendaDay(TODAY, NOW, NOW, NOW, ImmutableSet.of(), ImmutableList.copyOf(picks), ImmutableMap.of(), Optional.empty(),
                Optional.empty(), Optional.empty())));
    }

    private static AgendaItem pick(String ref, AgendaTarget target)
    {
        return new AgendaItem(ref, AgendaItem.Reason.UNFINISHED, AgendaItem.Action.START, ref, "", Optional.empty(), Optional.of("ws1"), target, Optional.empty(), Optional.empty(),
                Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty());
    }

    private void piece(String id, String epic, WorkItem.State state, long rank, Instant touched, List<String> blockedBy, String... pulls)
    {
        WorkItem item = new WorkItem(id, "ws1", id, WorkItem.Kind.DEVELOP, "", WorkItem.CompletionRule.MERGED_DELIVERY, state, 0, ImmutableList.of(), ImmutableList.of(),
                touched, touched, WorkItem.Priority.NORMAL, blockedBy, Optional.of(epic), rank, ImmutableList.of(), Optional.empty());
        stored.add(item);
        List<GoalItemView> links = ImmutableList.copyOf(pulls).stream()
                .map(key -> new GoalItemView(GoalItemKind.PULL_REQUEST, key, "#1", "", GoalItemState.WORKING, "Open", false, Optional.empty(), Optional.empty(), Optional.empty(),
                        Optional.empty()))
                .collect(toImmutableList());
        when(work.view(item)).thenReturn(new WorkItemView(id, "ws1", id, WorkItem.Kind.DEVELOP, "", WorkItem.CompletionRule.MERGED_DELIVERY, state, 0, links, ImmutableList.of(),
                touched, touched, WorkItem.Priority.NORMAL, blockedBy, Optional.of(epic), rank, false, ImmutableList.of(), Optional.empty()));
    }
}
