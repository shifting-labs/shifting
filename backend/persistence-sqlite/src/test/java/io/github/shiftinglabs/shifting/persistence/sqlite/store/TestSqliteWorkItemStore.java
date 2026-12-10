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
package io.github.shiftinglabs.shifting.persistence.sqlite.store;

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.core.domain.Epic;
import io.github.shiftinglabs.shifting.core.domain.EpicChild;
import io.github.shiftinglabs.shifting.core.domain.GoalItem;
import io.github.shiftinglabs.shifting.core.domain.GoalItemKind;
import io.github.shiftinglabs.shifting.core.domain.WorkItem;
import io.github.shiftinglabs.shifting.core.domain.WorkItemContextLink;
import io.github.shiftinglabs.shifting.core.domain.WorkItemEvent;
import io.github.shiftinglabs.shifting.core.domain.WorkItemLink;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TestSqliteWorkItemStore
        extends AbstractTestSqliteStore
{
    private static final Instant NOW = Instant.EPOCH;

    private final String sourceIdentity = "ISSUE:github.com:" + UUID.randomUUID();

    @Autowired
    private SqliteWorkItemStore store;

    @Autowired
    private SqliteEpicStore epics;

    @DynamicPropertySource
    static void configureDatabase(DynamicPropertyRegistry registry)
    {
        registerSqliteProperties(registry, newDatabaseUrl("shifting-work-items-") + "?foreign_keys=ON", "create-drop");
    }

    @Test
    void roundTripsHistoryAndSourceIdentityAndRejectsAStaleRevision()
    {
        WorkItem original = item("work", "workspace");
        store.insert(original);
        assertThat(store.find("work")).contains(original);
        assertThat(store.findByIdentity(sourceIdentity)).contains(original);
        WorkItem updated = new WorkItem(original.id(), original.workspaceId(), original.title(), original.kind(), "New scope",
                original.completionRule(), WorkItem.State.WORKING, 1, original.links(), original.history(), NOW, NOW.plusSeconds(1), WorkItem.Priority.HIGH,
                ImmutableList.of("blocker"), Optional.empty(), 0, original.contextLinks(), Optional.empty());
        assertThat(store.update(updated, 0)).isTrue();
        assertThat(store.update(updated, 0)).isFalse();
        assertThat(store.find("work")).contains(updated);
        assertThat(store.list("workspace")).containsExactly(updated);
        assertThat(store.list("other")).isEmpty();
    }

    @Test
    void recentLimitsOneWorkspaceInUpdatedOrderWithoutReadingEveryWorkItem()
    {
        String workspace = UUID.randomUUID().toString();
        for (int index = 0; index < 4; index++) {
            store.insert(new WorkItem("recent-" + index, workspace, "Work " + index, WorkItem.Kind.DEVELOP, "", WorkItem.CompletionRule.ACCEPTED_RESULT,
                    WorkItem.State.PLANNED, 0, ImmutableList.of(), ImmutableList.of(), NOW, NOW.plusSeconds(index), WorkItem.Priority.NORMAL,
                    ImmutableList.of(), Optional.empty(), 0, ImmutableList.of(), Optional.empty()));
        }
        assertThat(store.recent(workspace, 2)).extracting(WorkItem::id).containsExactly("recent-3", "recent-2");
        assertThat(store.recent("absent-workspace", 2)).isEmpty();
        assertThatThrownBy(() -> store.recent(workspace, 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> store.recent(workspace, 102)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void findsOpenWorkByPullRequestWithinItsWorkspace()
    {
        String workspace = UUID.randomUUID().toString();
        WorkItem planned = linked("a", workspace, WorkItem.State.PLANNED, GoalItemKind.PULL_REQUEST, "Org/Repo#7");
        WorkItem working = linked("b", workspace, WorkItem.State.WORKING, GoalItemKind.PULL_REQUEST, "org/repo#7");
        store.insert(working);
        store.insert(planned);
        store.insert(linked("done", workspace, WorkItem.State.DONE, GoalItemKind.PULL_REQUEST, "org/repo#7"));
        store.insert(linked("dropped", workspace, WorkItem.State.DROPPED, GoalItemKind.PULL_REQUEST, "org/repo#7"));
        store.insert(linked("issue", workspace, WorkItem.State.PLANNED, GoalItemKind.ISSUE, "org/repo#7"));
        store.insert(linked("unrelated", workspace, WorkItem.State.PLANNED, GoalItemKind.PULL_REQUEST, "org/repo#17"));
        store.insert(linked("elsewhere", workspace + "-other", WorkItem.State.PLANNED, GoalItemKind.PULL_REQUEST, "org/repo#7"));

        assertThat(store.openForPullRequest(workspace, "org/repo#7")).containsExactly(planned, working);
    }

    @Test
    void findsWorkOfEveryWorkspaceLinkingARepositorysPullRequests()
    {
        String repository = "org/" + UUID.randomUUID();
        WorkItem here = linked("here-" + repository, "workspace", WorkItem.State.DONE, GoalItemKind.PULL_REQUEST, repository.toUpperCase(Locale.ROOT) + "#3");
        WorkItem there = linked("there-" + repository, "other", WorkItem.State.WORKING, GoalItemKind.PULL_REQUEST, repository + "#12");
        store.insert(here);
        store.insert(there);
        store.insert(linked("issue-" + repository, "other", WorkItem.State.PLANNED, GoalItemKind.ISSUE, repository + "#3"));
        store.insert(linked("longer-" + repository, "other", WorkItem.State.PLANNED, GoalItemKind.PULL_REQUEST, repository + "-fork#3"));

        assertThat(store.linkingRepository(repository)).containsExactlyInAnyOrder(here, there);
    }

    @Test
    void aTaskTheWorkNoLongerLinksIsFreeForOtherWork()
    {
        WorkItem first = linked("first", "workspace", WorkItem.State.WORKING, GoalItemKind.TASK, "task-" + UUID.randomUUID());
        store.insert(first);
        WorkItem unlinked = new WorkItem(first.id(), first.workspaceId(), first.title(), first.kind(), first.acceptanceCriteria(), first.completionRule(),
                first.state(), 1, ImmutableList.of(), first.history(), NOW, NOW, first.priority(), first.blockedBy(), first.epicId(), 0, first.contextLinks(), Optional.empty());
        assertThat(store.update(unlinked, 0)).isTrue();

        WorkItem second = new WorkItem("second", "other", "Work", WorkItem.Kind.DEVELOP, "", WorkItem.CompletionRule.MERGED_DELIVERY, WorkItem.State.WORKING, 0,
                first.links(), ImmutableList.of(), NOW, NOW, WorkItem.Priority.NORMAL, ImmutableList.of(), Optional.empty(), 0, ImmutableList.of(), Optional.empty());
        store.insert(second);
        assertThat(store.findByIdentity(first.links().getFirst().identity())).contains(second);
    }

    private static WorkItem linked(String id, String workspace, WorkItem.State state, GoalItemKind kind, String key)
    {
        WorkItemLink link = new WorkItemLink(kind + ":" + key, new GoalItem(kind, key, key, "Delivery", NOW));
        return new WorkItem(id, workspace, "Work", WorkItem.Kind.DEVELOP, "", WorkItem.CompletionRule.MERGED_DELIVERY, state, 0,
                ImmutableList.of(link), ImmutableList.of(), NOW, NOW, WorkItem.Priority.NORMAL, ImmutableList.of(), Optional.empty(), 0, ImmutableList.of(), Optional.empty());
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void ownershipConflictRollsBackTheEntireNewItemAcrossWorkspaces()
    {
        store.insert(item("owner", "workspace"));
        assertThatThrownBy(() -> store.insert(item("duplicate", "other"))).hasMessageContaining("already belongs");
        assertThat(store.find("duplicate")).isEmpty();
        assertThat(store.findByIdentity(sourceIdentity)).map(WorkItem::id).contains("owner");
    }

    @Test
    void contextualReferencesPersistWithoutClaimingTheReferencedSource()
    {
        WorkItem owner = item("owner", "workspace");
        store.insert(owner);
        WorkItem referencing = new WorkItem("referencing", "workspace", "Related investigation", WorkItem.Kind.DEVELOP, "Understand the issue",
                WorkItem.CompletionRule.ACCEPTED_RESULT, WorkItem.State.PLANNED, 0, ImmutableList.of(), ImmutableList.of(), NOW, NOW,
                WorkItem.Priority.NORMAL, ImmutableList.of(), Optional.empty(), 0, ImmutableList.of(new WorkItemContextLink(sourceIdentity, "Related issue")), Optional.empty());

        store.insert(referencing);

        assertThat(store.find(referencing.id())).contains(referencing);
        assertThat(store.findByIdentity(sourceIdentity)).contains(owner);
        assertThat(store.find(referencing.id()).orElseThrow().links()).isEmpty();
    }

    @Test
    void epicMembershipUsesTheExactWorkspaceAndParent()
    {
        WorkItem item = item("member", "workspace");
        store.insert(new WorkItem(item.id(), item.workspaceId(), item.title(), item.kind(), item.acceptanceCriteria(), item.completionRule(), item.state(),
                item.revision(), item.links(), item.history(), item.createdAt(), item.updatedAt(), item.priority(), item.blockedBy(),
                Optional.of("ISSUE:host:77"), 0, item.contextLinks(), Optional.empty()));
        assertThat(store.hasEpicMember("workspace", "ISSUE:host:77")).isTrue();
        assertThat(store.hasEpicMember("other", "ISSUE:host:77")).isFalse();
        assertThat(store.hasEpicMember("workspace", "ISSUE:host:7")).isFalse();
    }

    @Test
    void anEpicRoundTripsItsChildrenAndWhatTheUserDidWithThem()
    {
        EpicChild synced = new EpicChild("ISSUE:github.com:8", GoalItemKind.ISSUE, "org/repo#8", "#8", "Parse", "Open", false, Optional.of("https://github.com/org/repo/issues/8"));
        EpicChild dismissed = new EpicChild("JIRA:5:cloud:11", GoalItemKind.JIRA, "connection:cloud:11", "ENG-11", "Docs", "In Progress", false, Optional.empty());
        Epic epic = Epic.of("ISSUE:github.com:1", "workspace").withChildren(ImmutableList.of(synced, dismissed), NOW, true).withSynced(ImmutableList.of(synced))
                .withDismissed().withConcluded("Shipped", NOW);
        epics.save(epic);
        assertThat(epics.find(epic.id())).contains(epic);
        assertThat(epics.list("workspace")).containsExactly(epic);
        assertThat(epics.list("other")).isEmpty();
        Epic next = epic.withChildren(ImmutableList.of(dismissed), NOW.plusSeconds(1), false);
        epics.save(next);
        assertThat(epics.find(epic.id())).contains(next);
        assertThat(next.former()).containsExactly(synced);
        epics.delete(epic.id());
        assertThat(epics.find(epic.id())).isEmpty();
    }

    private WorkItem item(String id, String workspaceId)
    {
        WorkItemLink source = new WorkItemLink(sourceIdentity, new GoalItem(GoalItemKind.ISSUE, "org/repo#1", "#1", "Fix", NOW));
        return new WorkItem(id, workspaceId, "Fix", WorkItem.Kind.DEVELOP, "Covers the bug", WorkItem.CompletionRule.MERGED_DELIVERY,
                WorkItem.State.PLANNED, 0, ImmutableList.of(source), ImmutableList.of(new WorkItemEvent("op", "input", "CREATED", "User accepted this item", NOW)), NOW, NOW,
                WorkItem.Priority.NORMAL, ImmutableList.of(), Optional.empty(), 0, ImmutableList.of(), Optional.empty());
    }
}
