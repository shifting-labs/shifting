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
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.app.jira.JiraService;
import io.github.shiftinglabs.shifting.core.domain.GoalItem;
import io.github.shiftinglabs.shifting.core.domain.GoalItemKind;
import io.github.shiftinglabs.shifting.core.domain.HostedIssueSource;
import io.github.shiftinglabs.shifting.core.domain.IssueEpic;
import io.github.shiftinglabs.shifting.core.domain.IssueFilter;
import io.github.shiftinglabs.shifting.core.domain.JiraIssueSource;
import io.github.shiftinglabs.shifting.core.domain.OpenIssuePage;
import io.github.shiftinglabs.shifting.core.domain.RepoRef;
import io.github.shiftinglabs.shifting.core.domain.RepositoryIssue;
import io.github.shiftinglabs.shifting.core.domain.RepositoryIssuePage;
import io.github.shiftinglabs.shifting.core.domain.WorkItem;
import io.github.shiftinglabs.shifting.core.domain.WorkItemContextLink;
import io.github.shiftinglabs.shifting.core.domain.WorkItemLink;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.hosting.HostingProvider;
import io.github.shiftinglabs.shifting.core.store.IssueDevelopmentStore;
import io.github.shiftinglabs.shifting.core.store.RepositoryIssueStore;
import io.github.shiftinglabs.shifting.core.store.WorkItemStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import io.github.shiftinglabs.shifting.integration.jira.JiraClient.TicketId;
import io.github.shiftinglabs.shifting.integration.jira.JiraDtos;
import io.github.shiftinglabs.shifting.integration.jira.JiraIssue;
import org.junit.jupiter.api.Test;
import org.mockito.MockMakers;
import org.mockito.Mockito;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class TestWorkItemCatalog
{
    @Test
    void localCatalogDoesNotReadUnrelatedRemoteSources()
    {
        ContextFixture fixture = new ContextFixture();
        assertThat(fixture.catalog.list("workspace", true)).extracting(UnifiedWorkItem::id).containsExactlyInAnyOrder("owner", "target");
        verifyNoInteractions(fixture.issues, fixture.jira);
    }

    @Test
    void gitLabCatalogReadsTheSameWorkspaceIssueProjection()
    {
        ContextFixture fixture = new ContextFixture();
        when(fixture.workspace.issueHost()).thenReturn("https://gitlab.example.com");
        RepositoryIssue issue = new RepositoryIssue(10, 1, "Remote request", "Remote context", "alice", "", "https://gitlab.example.com/org/repo/-/work_items/1",
                ImmutableList.of(), ImmutableList.of(), 0, Instant.EPOCH, Instant.EPOCH, Optional.empty());
        when(fixture.issues.findPage(any(), any(), eq(0), eq(100)))
                .thenReturn(new RepositoryIssuePage(1, RepoRef.of("org", "repo"), ImmutableList.of(issue), 0, 100, 1, false, Optional.of(Instant.EPOCH)));

        assertThat(fixture.catalog.list("workspace", true)).extracting(UnifiedWorkItem::id).containsExactlyInAnyOrder("owner", "target");
        assertThat(fixture.catalog.list("workspace", false)).extracting(UnifiedWorkItem::id)
                .containsExactlyInAnyOrder("owner", "target", WorkItemLink.issueIdentity("https://gitlab.example.com", 10), WorkItemLink.jiraIdentity("cloud", "workspace"));
        verify(fixture.issues).findPage(any(), any(), eq(0), eq(100));
    }

    @Test
    void workAnotherWorkspaceOwnsShowsWhereItLinksAPullRequest()
    {
        ContextFixture fixture = new ContextFixture();
        WorkItem elsewhere = new WorkItem("elsewhere", "other-workspace", "Timestamp filter fails", WorkItem.Kind.DEVELOP, "", WorkItem.CompletionRule.MERGED_DELIVERY,
                WorkItem.State.WORKING, 0, ImmutableList.of(new WorkItemLink("PULL_REQUEST:github.com:org/repo#9",
                        new GoalItem(GoalItemKind.PULL_REQUEST, "org/repo#9", "#9", "Fix it here too", Instant.EPOCH))),
                ImmutableList.of(), Instant.EPOCH, Instant.EPOCH, WorkItem.Priority.NORMAL, ImmutableList.of(), Optional.empty(), 0, ImmutableList.of(), Optional.empty());
        when(fixture.store.linkingRepository("org/repo")).thenReturn(ImmutableList.of(elsewhere, local("owner", ImmutableList.of())));
        Workspace other = mock(Workspace.class, withSettings().mockMaker(MockMakers.INLINE));
        when(other.monitoredRepository()).thenReturn(RepoRef.of("acme", "engine"));
        when(fixture.workspaces.findById("other-workspace")).thenReturn(Optional.of(other));

        assertThat(fixture.catalog.list("workspace", true)).filteredOn(item -> item.id().equals("elsewhere")).singleElement().satisfies(item -> {
            assertThat(item.workspaceId()).contains("other-workspace");
            assertThat(item.repositories()).containsExactly("org/repo");
        });
        assertThat(fixture.catalog.list("workspace", true)).extracting(UnifiedWorkItem::id).containsExactlyInAnyOrder("owner", "target", "elsewhere");
    }

    @Test
    void everywhereListsTrackedWorkAndTheUsersTicketsIncludingOnesNoWorkspaceHas()
    {
        ContextFixture fixture = new ContextFixture();
        JiraIssue unassigned = ticket("other");
        when(fixture.jira.cachedIssues()).thenReturn(ImmutableList.of(ticket("workspace"), unassigned));
        when(fixture.store.findByIdentity(WorkItemLink.jiraIdentity("cloud", "workspace"))).thenReturn(Optional.of(local("owner", ImmutableList.of())));

        List<UnifiedWorkItem> rows = fixture.catalog.listEverywhere();

        assertThat(rows).extracting(UnifiedWorkItem::id).containsExactlyInAnyOrder("owner", "target", WorkItemLink.jiraIdentity("cloud", "other"));
        assertThat(rows).filteredOn(row -> row.source() == UnifiedWorkItem.Source.JIRA).singleElement().satisfies(row -> {
            assertThat(row.workspaceId()).isEmpty();
            assertThat(row.repositories()).isEmpty();
        });
        assertThat(rows).filteredOn(row -> row.id().equals("owner")).singleElement()
                .satisfies(row -> assertThat(row.repositories()).as("local work belongs to its workspace's repository").containsExactly("org/repo"));
        verify(fixture.issues, never()).findPage(any(WorkspaceStore.class), any(Workspace.class), anyInt(), anyInt());
    }

    @Test
    void openIssuesPageEveryWatchedRepositoryOfOneProvider()
    {
        ContextFixture fixture = new ContextFixture();
        Workspace engine = mock(Workspace.class, withSettings().mockMaker(MockMakers.INLINE));
        when(engine.id()).thenReturn("engine");
        when(engine.provider()).thenReturn(HostingProvider.GITHUB);
        when(engine.issueHost()).thenReturn("github.com");
        when(engine.monitoredRepository()).thenReturn(RepoRef.of("acme", "engine"));
        Workspace gitLab = mock(Workspace.class, withSettings().mockMaker(MockMakers.INLINE));
        when(gitLab.id()).thenReturn("gitlab");
        when(gitLab.provider()).thenReturn(HostingProvider.GITLAB);
        when(fixture.workspaces.findAll()).thenReturn(ImmutableList.of(fixture.workspace, engine, gitLab));
        when(fixture.workspaces.findHostingRepositoryId("engine")).thenReturn(Optional.of(202L));
        when(fixture.workspaces.findHostingRepositoryId("gitlab")).thenReturn(Optional.of(303L));
        RepositoryIssue newer = new RepositoryIssue(20, 7, "Engine request", "", "bob", "", "https://github.com/acme/engine/issues/7",
                ImmutableList.of(), ImmutableList.of(), 0, Instant.EPOCH, Instant.EPOCH.plusSeconds(60), Optional.empty());
        RepositoryIssue older = new RepositoryIssue(10, 1, "Remote request", "", "alice", "", "https://github.com/org/repo/issues/1",
                ImmutableList.of(), ImmutableList.of(), 0, Instant.EPOCH, Instant.EPOCH, Optional.empty());
        IssueFilter filter = IssueFilter.of("request", Optional.of("bug"), Optional.empty());
        when(fixture.issues.findPageAcross(ImmutableSet.of(101L, 202L), filter, 1, 2))
                .thenReturn(new OpenIssuePage(ImmutableList.of(new OpenIssuePage.Row(202, newer), new OpenIssuePage.Row(101, older)), 1, 5, true, Optional.of(Instant.EPOCH)));

        WatchedIssuePage page = fixture.catalog.listOpenIssues(HostingProvider.GITHUB, filter, 1, 2);

        assertThat(page.issues()).extracting(row -> row.workspace().id(), row -> row.issue().title())
                .containsExactly(tuple("engine", "Engine request"), tuple("workspace", "Remote request"));
        assertThat(page).extracting(WatchedIssuePage::page, WatchedIssuePage::totalIssues, WatchedIssuePage::hasMore, WatchedIssuePage::syncedAt)
                .containsExactly(1, 5L, true, Optional.of(Instant.EPOCH));
    }

    @Test
    void localCatalogReadsOnlyTheReferencedParentEpic()
    {
        ContextFixture fixture = new ContextFixture();
        WorkItem item = local("owner", ImmutableList.of());
        String epicId = WorkItemLink.jiraIdentity("cloud", "workspace");
        WorkItem inEpic = new WorkItem(item.id(), item.workspaceId(), item.title(), item.kind(), item.acceptanceCriteria(), item.completionRule(), item.state(),
                item.revision(), item.links(), item.history(), item.createdAt(), item.updatedAt(), item.priority(), item.blockedBy(), Optional.of(epicId), 0,
                item.contextLinks(), Optional.empty());
        when(fixture.store.list("workspace")).thenReturn(ImmutableList.of(inEpic));
        when(fixture.jira.cachedIssue("cloud", "workspace")).thenReturn(Optional.of(ticket("workspace")));

        assertThat(fixture.catalog.list("workspace", true)).extracting(UnifiedWorkItem::id).containsExactlyInAnyOrder("owner", epicId);
        verify(fixture.jira).cachedIssue("cloud", "workspace");
        verify(fixture.jira, never()).cachedIssues();
        verifyNoInteractions(fixture.issues);
    }

    @Test
    void localCatalogHydratesReferenceOnlyLinkedRows()
    {
        ContextFixture fixture = new ContextFixture();
        WorkItem github = linked("github", new WorkItemLink(WorkItemLink.issueIdentity("github.com", 10),
                new GoalItem(GoalItemKind.ISSUE, "org/repo#1", "#1", "Before issue sync", Instant.EPOCH)));
        WorkItem jira = linked("jira", new WorkItemLink(WorkItemLink.jiraIdentity("cloud", "workspace"),
                new GoalItem(GoalItemKind.JIRA, GoalItem.jiraKey("connection", "cloud", "workspace"), "ENG-1", "Before ticket sync", Instant.EPOCH)));
        when(fixture.store.list("workspace")).thenReturn(ImmutableList.of(github, jira));

        assertThat(fixture.catalog.list("workspace", true)).extracting(UnifiedWorkItem::id, UnifiedWorkItem::title, UnifiedWorkItem::description, UnifiedWorkItem::status)
                .containsExactlyInAnyOrder(tuple("github", "Remote request", "Remote context", "Open"), tuple("jira", "Jira request", "Jira context", "Open"));
        verify(fixture.issues).find(any(WorkspaceStore.class), eq(fixture.workspace), eq(1));
        verify(fixture.issues, never()).findPage(any(WorkspaceStore.class), any(Workspace.class), anyInt(), anyInt());
        verify(fixture.jira).cachedIssue("cloud", "workspace");
        verify(fixture.jira, never()).cachedIssues();
    }

    @Test
    void localCatalogHydratesCanonicalTicketAfterReconnecting()
    {
        ContextFixture fixture = new ContextFixture();
        JiraIssue cached = ticket("workspace");
        WorkItemLink link = GoalReferenceReader.jiraLink(new JiraIssueSource("previous-connection", cached.cloudId(), cached.id(), cached.key(),
                cached.url(), "Previous title", "Previous body", Instant.EPOCH), Instant.EPOCH);
        when(fixture.store.list("workspace")).thenReturn(ImmutableList.of(linked("jira", link)));

        assertThat(fixture.catalog.list("workspace", true)).singleElement().satisfies(item -> {
            assertThat(item.id()).isEqualTo("jira");
            assertThat(item.title()).isEqualTo(cached.title());
            assertThat(item.description()).isEqualTo(cached.body());
            assertThat(item.reference().orElseThrow().key()).isEqualTo(GoalItem.jiraKey(cached.connectionId(), cached.cloudId(), cached.id()));
        });
        verify(fixture.jira).cachedIssue("cloud", "workspace");
        verify(fixture.jira, never()).cachedIssues();
    }

    @Test
    void localCatalogDoesNotHydrateReferencesFromAnotherRepositoryOrWorkspace()
    {
        ContextFixture fixture = new ContextFixture();
        WorkItem github = linked("github", new WorkItemLink(WorkItemLink.issueIdentity("github.com", 99),
                new GoalItem(GoalItemKind.ISSUE, "other/repo#1", "#1", "Other repository", Instant.EPOCH)));
        WorkItem jira = linked("jira", new WorkItemLink(WorkItemLink.jiraIdentity("cloud", "other"),
                new GoalItem(GoalItemKind.JIRA, GoalItem.jiraKey("connection", "cloud", "other"), "ENG-2", "Other workspace", Instant.EPOCH)));
        when(fixture.store.list("workspace")).thenReturn(ImmutableList.of(github, jira));
        when(fixture.jira.cachedIssue("cloud", "other")).thenReturn(Optional.of(ticket("other")));

        assertThat(fixture.catalog.list("workspace", true)).extracting(UnifiedWorkItem::id, UnifiedWorkItem::title, UnifiedWorkItem::description, UnifiedWorkItem::status)
                .containsExactlyInAnyOrder(tuple("github", "github", "", "PLANNED"), tuple("jira", "jira", "", "PLANNED"));
        verifyNoInteractions(fixture.issues);
        verify(fixture.jira, never()).cachedIssues();
    }

    @Test
    void readsAllThreeSourcesWithoutCreatingOrPublishingAndKeepsOneIdentityAfterExposure()
    {
        Instant now = Instant.EPOCH;
        WorkspaceStore workspaces = mock(WorkspaceStore.class);
        Workspace workspace = mock(Workspace.class, withSettings().mockMaker(MockMakers.INLINE));
        when(workspace.issueHost()).thenReturn("github.com");
        when(workspace.id()).thenReturn("workspace");
        when(workspace.provider()).thenReturn(HostingProvider.GITHUB);
        when(workspaces.findById("workspace")).thenReturn(Optional.of(workspace));
        when(workspaces.findHostingRepositoryId("workspace")).thenReturn(Optional.of(101L));
        when(workspace.monitoredRepositoryId()).thenReturn(1L);
        when(workspace.monitoredRepository()).thenReturn(RepoRef.of("org", "repo"));
        RepositoryIssue issue = new RepositoryIssue(10, 1, "Remote request", "Remote context", "alice", "", "https://github.com/org/repo/issues/1",
                ImmutableList.of(), ImmutableList.of(), 0, now, now, Optional.empty());
        RepositoryIssueStore issues = mock(RepositoryIssueStore.class);
        when(issues.findPage(any(), any(), eq(0), eq(100)))
                .thenReturn(new RepositoryIssuePage(1, RepoRef.of("org", "repo"), ImmutableList.of(issue), 0, 100, 1, false, Optional.of(now)));
        JiraService jira = mock(JiraService.class);
        when(jira.cachedIssues()).thenReturn(ImmutableList.of(ticket("workspace"), ticket("other")));
        WorkItemStore store = mock(WorkItemStore.class);
        WorkItemService work = mock(WorkItemService.class);
        WorkItem local = new WorkItem("local", "workspace", "Private request", WorkItem.Kind.DEVELOP, "Private context",
                WorkItem.CompletionRule.MERGED_DELIVERY, WorkItem.State.PLANNED, 0, ImmutableList.of(), ImmutableList.of(), now, now,
                WorkItem.Priority.NORMAL, ImmutableList.of(), Optional.empty(), 0, ImmutableList.of(), Optional.empty());
        WorkItemView view = new WorkItemView(local.id(), local.workspaceId(), local.title(), local.kind(), local.acceptanceCriteria(),
                local.completionRule(), local.state(), local.revision(), ImmutableList.of(), local.history(), now, now, local.priority(), ImmutableList.of(),
                Optional.empty(), 0, false, ImmutableList.of(), Optional.empty());
        when(store.list("workspace")).thenReturn(ImmutableList.of(local));
        when(store.find("local")).thenReturn(Optional.of(local));
        when(work.view(local)).thenReturn(view);
        when(issues.findByRemoteId(101, 10)).thenReturn(Optional.of(issue));
        WorkItemCatalog catalog = new WorkItemCatalog(workspaces, issues, jira, store, work, mock(IssueDevelopmentStore.class));
        assertThat(catalog.list("workspace")).extracting(UnifiedWorkItem::source)
                .containsExactlyInAnyOrder(UnifiedWorkItem.Source.LOCAL, UnifiedWorkItem.Source.ISSUE, UnifiedWorkItem.Source.JIRA);
        assertThat(catalog.read("workspace", "local").description()).isEqualTo("Private context");
        assertThatThrownBy(() -> catalog.read("workspace", "other")).hasMessageContaining("not found");
        verify(store, never()).insert(any());

        WorkItemLink link = GoalReferenceReader.issueLink(new HostedIssueSource("github.com", 10, "org/repo", 1, issue.htmlUrl(), issue.title(), issue.body(), now), now);
        WorkItem published = new WorkItem(local.id(), local.workspaceId(), local.title(), local.kind(), local.acceptanceCriteria(),
                local.completionRule(), local.state(), 1, ImmutableList.of(link), local.history(), now, now, local.priority(),
                ImmutableList.of(), Optional.empty(), 0, ImmutableList.of(), Optional.empty());
        when(store.list("workspace")).thenReturn(ImmutableList.of(published));
        when(store.find("local")).thenReturn(Optional.of(published));
        when(work.view(published)).thenReturn(view);
        assertThat(catalog.list("workspace")).hasSize(2);
        UnifiedWorkItem exposed = catalog.read("workspace", "local");
        assertThat(exposed.source()).isEqualTo(UnifiedWorkItem.Source.ISSUE);
        assertThat(exposed.work().orElseThrow().acceptanceCriteria()).isEqualTo("Private context");
        assertThat(exposed.description()).isEqualTo("Remote context");
    }

    @Test
    void contextLinksAcceptAllWorkspaceSourcesWithoutClaimingTheirOwnership()
    {
        ContextFixture fixture = new ContextFixture();
        fixture.catalog.linkContext("workspace", "owner", 0, "target");
        verify(fixture.work).changeContextLinks("workspace", "owner", 0,
                ImmutableList.of(new WorkItemContextLink("target", "target")), "Linked context: target");
        fixture.catalog.linkContext("workspace", "owner", 0, "ISSUE:github.com:10");
        verify(fixture.work).changeContextLinks("workspace", "owner", 0,
                ImmutableList.of(new WorkItemContextLink("ISSUE:github.com:10", "Remote request")), "Linked context: Remote request");
        String jiraId = fixture.catalog.list("workspace").stream().filter(item -> item.source() == UnifiedWorkItem.Source.JIRA).findFirst().orElseThrow().id();
        fixture.catalog.linkContext("workspace", "owner", 0, jiraId);
        verify(fixture.work).changeContextLinks("workspace", "owner", 0,
                ImmutableList.of(new WorkItemContextLink(jiraId, "Jira request")), "Linked context: Jira request");
        verify(fixture.store, never()).insert(any());
        verify(fixture.store, never()).update(any(), eq(0L));
    }

    @Test
    void contextLinksRejectSelfAndForeignTargetsIncludingAliases()
    {
        ContextFixture fixture = new ContextFixture();
        assertThatThrownBy(() -> fixture.catalog.linkContext("workspace", "owner", 0, "owner")).hasMessageContaining("itself");
        when(fixture.store.findByIdentity("ISSUE:github.com:10")).thenReturn(Optional.of(local("owner", ImmutableList.of())));
        assertThatThrownBy(() -> fixture.catalog.linkContext("workspace", "owner", 0, "ISSUE:github.com:10")).hasMessageContaining("itself");
        assertThatThrownBy(() -> fixture.catalog.linkContext("workspace", "owner", 0, "foreign")).hasMessageContaining("not found");
        assertThatThrownBy(() -> fixture.catalog.linkContext("workspace", "owner", -1, "target")).hasMessageContaining("revision");
        verify(fixture.work, never()).changeContextLinks(anyString(), anyString(), eq(0L), any(), anyString());

        fixture.owner(ImmutableList.of(new WorkItemContextLink("ISSUE:github.com:10", "Before publication")));
        WorkItemContextView formerTarget = fixture.catalog.contextLinks("workspace", "owner").getFirst();
        assertThat(formerTarget.available()).isFalse();
        assertThat(formerTarget.status()).isEqualTo("Same work item");
        fixture.catalog.unlinkContext("workspace", "owner", 0, "owner");
        verify(fixture.work).changeContextLinks("workspace", "owner", 0, ImmutableList.of(), "Unlinked context: Before publication");
    }

    @Test
    void remoteContextSurvivesImportAndCanBeUnlinkedUsingEitherIdentity()
    {
        ContextFixture fixture = new ContextFixture();
        WorkItemContextLink saved = new WorkItemContextLink("ISSUE:github.com:10", "Saved title");
        fixture.owner(ImmutableList.of(saved));
        WorkItem target = local("target", ImmutableList.of(new WorkItemContextLink("owner", "owner")));
        when(fixture.store.list("workspace")).thenReturn(ImmutableList.of(local("owner", ImmutableList.of(saved)), target));
        when(fixture.store.findByIdentity(saved.targetId())).thenReturn(Optional.of(target));
        assertThat(fixture.catalog.read("workspace", saved.targetId()).id()).isEqualTo("target");
        WorkItemContextView reference = fixture.catalog.contextLinks("workspace", "owner").getFirst();
        assertThat(reference.targetId()).isEqualTo(saved.targetId());
        assertThat(reference.id()).isEqualTo("target");
        assertThat(reference.title()).isEqualTo("target");
        assertThat(reference.available()).isTrue();
        fixture.catalog.linkContext("workspace", "owner", 0, "target");
        verify(fixture.work).changeContextLinks("workspace", "owner", 0, ImmutableList.of(saved), "");
        fixture.catalog.unlinkContext("workspace", "owner", 0, "target");
        fixture.catalog.unlinkContext("workspace", "owner", 0, saved.targetId());
        verify(fixture.work, Mockito.times(2)).changeContextLinks("workspace", "owner", 0, ImmutableList.of(), "Unlinked context: Saved title");
    }

    @Test
    void unavailableContextRetainsItsTitleAndRemainsRemovable()
    {
        ContextFixture fixture = new ContextFixture();
        fixture.owner(ImmutableList.of(new WorkItemContextLink("ISSUE:github.com:999", "Closed issue")));
        assertThat(fixture.catalog.contextLinks("workspace", "owner"))
                .containsExactly(new WorkItemContextView("ISSUE:github.com:999", "ISSUE:github.com:999", UnifiedWorkItem.Source.ISSUE,
                        "Closed issue", "Unavailable", false, Optional.empty()));
        fixture.catalog.unlinkContext("workspace", "owner", 0, "ISSUE:github.com:999");
        verify(fixture.work).changeContextLinks("workspace", "owner", 0, ImmutableList.of(), "Unlinked context: Closed issue");
    }

    @Test
    void foreignOwnershipDoesNotExposePrivateContextOrHideAnIndependentlyVisibleIssue()
    {
        ContextFixture fixture = new ContextFixture();
        WorkItem foreign = new WorkItem("private", "other-workspace", "Private title", WorkItem.Kind.DEVELOP, "Private body",
                WorkItem.CompletionRule.MERGED_DELIVERY, WorkItem.State.PLANNED, 0, ImmutableList.of(), ImmutableList.of(), Instant.EPOCH, Instant.EPOCH,
                WorkItem.Priority.NORMAL, ImmutableList.of(), Optional.empty(), 0, ImmutableList.of(), Optional.empty());
        when(fixture.store.findByIdentity("ISSUE:github.com:10")).thenReturn(Optional.of(foreign));
        fixture.owner(ImmutableList.of(new WorkItemContextLink("ISSUE:github.com:10", "Saved title")));
        UnifiedWorkItem target = fixture.catalog.read("workspace", "ISSUE:github.com:10");
        assertThat(target.id()).isEqualTo("ISSUE:github.com:10");
        assertThat(target.title()).isEqualTo("Remote request");
        assertThat(target.work()).isEmpty();
        assertThat(fixture.catalog.contextLinks("workspace", "owner").getFirst().title()).isEqualTo("Remote request");
        assertThatThrownBy(() -> fixture.catalog.read("workspace", "private")).hasMessageContaining("not found");
    }

    @Test
    void namesAnEpicIssueTheCacheDoesNotHoldByItsNumber()
    {
        ContextFixture fixture = new ContextFixture();
        WorkItem owner = local("owner", ImmutableList.of());
        WorkItem inEpic = new WorkItem("in-epic", "workspace", "In Epic", WorkItem.Kind.DEVELOP, "Context", WorkItem.CompletionRule.MERGED_DELIVERY,
                WorkItem.State.PLANNED, 0, ImmutableList.of(), ImmutableList.of(), Instant.EPOCH, Instant.EPOCH, WorkItem.Priority.NORMAL,
                ImmutableList.of(), Optional.of("ISSUE:github.com:77"), 0, ImmutableList.of(), Optional.empty());
        WorkItem elsewhere = new WorkItem("elsewhere", "workspace", "Elsewhere", WorkItem.Kind.DEVELOP, "Context", WorkItem.CompletionRule.MERGED_DELIVERY,
                WorkItem.State.PLANNED, 0, ImmutableList.of(), ImmutableList.of(), Instant.EPOCH, Instant.EPOCH, WorkItem.Priority.NORMAL,
                ImmutableList.of(), Optional.of("ISSUE:github.com:88"), 0, ImmutableList.of(), Optional.empty());
        when(fixture.store.list("workspace")).thenReturn(ImmutableList.of(owner, inEpic, elsewhere));
        when(fixture.store.hasEpicMember("workspace", "ISSUE:github.com:77")).thenReturn(true);
        when(fixture.markers.findEpic("github.com", 77)).thenReturn(Optional.of(new IssueEpic("github.com", 77, "org/repo", 5, true, Instant.EPOCH)));
        when(fixture.markers.findEpic("github.com", 88)).thenReturn(Optional.of(new IssueEpic("github.com", 88, "other/repo", 6, true, Instant.EPOCH)));

        UnifiedWorkItem epic = fixture.catalog.read("workspace", "ISSUE:github.com:77");
        assertThat(epic.source()).isEqualTo(UnifiedWorkItem.Source.ISSUE);
        assertThat(epic.title()).isEmpty();
        assertThat(epic.reference()).contains(new GoalItem(GoalItemKind.ISSUE, "org/repo#5", "#5", "", Instant.EPOCH));
        assertThatThrownBy(() -> fixture.catalog.read("workspace", "ISSUE:github.com:88")).hasMessageContaining("not found");
        assertThat(fixture.catalog.read("workspace", "ISSUE:github.com:10").title()).isEqualTo("Remote request");
    }

    @Test
    void directReadMatchesTheCatalogAcrossSourceAndTaskAliasesWithoutEnumeratingWorkspaceData()
    {
        ContextFixture fixture = new ContextFixture();
        WorkItemLink issue = new WorkItemLink("ISSUE:github.com:10", new GoalItem(GoalItemKind.ISSUE, "org/repo#1", "#1", "Accepted", Instant.EPOCH));
        WorkItemLink jira = new WorkItemLink(WorkItemLink.jiraIdentity("cloud", "workspace"),
                new GoalItem(GoalItemKind.JIRA, GoalItem.jiraKey("connection", "cloud", "workspace"), "ENG-1", "Accepted", Instant.EPOCH));
        WorkItemLink task = new WorkItemLink("TASK:attempt", new GoalItem(GoalItemKind.TASK, "attempt", "Task", "Implementation", Instant.EPOCH));
        GoalItemView running = new GoalItemView(GoalItemKind.TASK, "attempt", "Task", "Implementation", GoalItemState.WORKING, "Running",
                false, Optional.empty(), Optional.empty(), Optional.of(Instant.EPOCH), Optional.empty());
        WorkItem local = linked("work", jira, issue, task);
        WorkItemView view = view(local, ImmutableList.of(running));
        when(fixture.work.view(local)).thenReturn(view);
        when(fixture.store.list("workspace")).thenReturn(ImmutableList.of(local));
        when(fixture.store.find("work")).thenReturn(Optional.of(local));
        local.links().forEach(link -> when(fixture.store.findByIdentity(link.identity())).thenReturn(Optional.of(local)));

        UnifiedWorkItem expected = fixture.catalog.list("workspace").getFirst();
        assertThat(expected.source()).isEqualTo(UnifiedWorkItem.Source.JIRA);
        assertThat(expected.work().orElseThrow().links()).containsExactly(running);
        clearInvocations(fixture.store, fixture.work, fixture.issues, fixture.jira);
        for (String id : ImmutableList.of("work", jira.identity(), issue.identity(), task.identity())) {
            assertThat(fixture.catalog.read("workspace", id)).isEqualTo(expected);
        }
        verify(fixture.store, never()).list(anyString());
        verify(fixture.work, never()).list(anyString());
        verify(fixture.jira, never()).cachedIssues();
        verifyNoInteractions(fixture.issues);
    }

    @Test
    void severalHostedAliasesUseTheSameSnapshotAsTheOrderedCatalog()
    {
        ContextFixture fixture = new ContextFixture();
        RepositoryIssue newer = new RepositoryIssue(11, 2, "Newer", "Body", "alice", "", "https://github.com/org/repo/issues/2", ImmutableList.of(), ImmutableList.of(),
                0, Instant.EPOCH, Instant.EPOCH.plusSeconds(1), Optional.empty());
        RepositoryIssue older = new RepositoryIssue(10, 1, "Older", "Body", "alice", "", "https://github.com/org/repo/issues/1", ImmutableList.of(), ImmutableList.of(),
                0, Instant.EPOCH, Instant.EPOCH, Optional.empty());
        WorkItem local = linked("work", new WorkItemLink("ISSUE:github.com:10", new GoalItem(GoalItemKind.ISSUE, "org/repo#1", "#1", "Accepted", Instant.EPOCH)),
                new WorkItemLink("ISSUE:github.com:11", new GoalItem(GoalItemKind.ISSUE, "org/repo#2", "#2", "Accepted", Instant.EPOCH)));
        when(fixture.store.list("workspace")).thenReturn(ImmutableList.of(local));
        when(fixture.issues.findPage(any(), any(), eq(0), eq(100))).thenReturn(new RepositoryIssuePage(101, RepoRef.of("org", "repo"), ImmutableList.of(newer, older),
                0, 100, 2, false, Optional.empty()));
        when(fixture.store.findByIdentity("ISSUE:github.com:11")).thenReturn(Optional.of(local));
        when(fixture.issues.findByRemoteId(101, 11)).thenReturn(Optional.of(newer));
        when(fixture.issues.findByRemoteId(101, 10)).thenReturn(Optional.of(older));

        UnifiedWorkItem expected = fixture.catalog.list("workspace").stream().filter(item -> item.id().equals("work")).findFirst().orElseThrow();
        assertThat(expected.title()).isEqualTo("Older");
        assertThat(fixture.catalog.read("workspace", "ISSUE:github.com:11")).isEqualTo(expected);
    }

    @Test
    void hostedLookupReadsOneRowInsteadOfPagingThroughOneThousandIssues()
    {
        ContextFixture fixture = new ContextFixture();
        List<RepositoryIssue> rows = IntStream.rangeClosed(1, 1000).mapToObj(number -> new RepositoryIssue(10000L + number, number, "Issue " + number,
                "Body", "alice", "", "https://github.com/org/repo/issues/" + number, ImmutableList.of(), ImmutableList.of(), 0,
                Instant.EPOCH, Instant.EPOCH, Optional.empty())).toList();
        for (int page = 0; page < 10; page++) {
            when(fixture.issues.findPage(any(), any(), eq(page), eq(100))).thenReturn(new RepositoryIssuePage(101, RepoRef.of("org", "repo"),
                    rows.subList(page * 100, (page + 1) * 100), page, 100, 1000, page < 9, Optional.empty()));
        }
        RepositoryIssue selected = rows.getLast();
        String id = WorkItemLink.issueIdentity("github.com", selected.id());
        when(fixture.issues.findByRemoteId(101, selected.id())).thenReturn(Optional.of(selected));
        UnifiedWorkItem expected = fixture.catalog.list("workspace").stream().filter(item -> item.id().equals(id)).findFirst().orElseThrow();
        verify(fixture.issues, Mockito.times(10)).findPage(any(), any(), anyInt(), eq(100));
        verify(fixture.jira).cachedIssues();
        clearInvocations(fixture.issues, fixture.store, fixture.work, fixture.jira);

        assertThat(fixture.catalog.read("workspace", id)).isEqualTo(expected);
        verify(fixture.issues).findByRemoteId(101, selected.id());
        verify(fixture.issues, never()).findPage(any(), any(), anyInt(), anyInt());
        verify(fixture.store, never()).list(anyString());
        verifyNoInteractions(fixture.work, fixture.jira);
    }

    @Test
    void previouslySavedEpicMembershipKeepsItsExactPlaceholderIdentity()
    {
        ContextFixture fixture = new ContextFixture();
        String stored = "ISSUE:github.com:010";
        WorkItem member = local("member", ImmutableList.of());
        WorkItem inEpic = new WorkItem(member.id(), member.workspaceId(), member.title(), member.kind(), member.acceptanceCriteria(), member.completionRule(),
                member.state(), member.revision(), member.links(), member.history(), member.createdAt(), member.updatedAt(), member.priority(), member.blockedBy(),
                Optional.of(stored), 0, member.contextLinks(), Optional.empty());
        when(fixture.store.list("workspace")).thenReturn(ImmutableList.of(inEpic));
        when(fixture.store.hasEpicMember("workspace", stored)).thenReturn(true);
        when(fixture.markers.findEpic("github.com", 10)).thenReturn(Optional.of(new IssueEpic("github.com", 10, "org/repo", 1, true, Instant.EPOCH)));

        UnifiedWorkItem listed = fixture.catalog.list("workspace").stream().filter(item -> item.id().equals(stored)).findFirst().orElseThrow();
        assertThat(listed.status()).isEqualTo("Epic");
        assertThat(fixture.catalog.read("workspace", stored)).isEqualTo(listed);
    }

    @Test
    void invalidForeignAndUnreferencedSourcesStayUnavailable()
    {
        ContextFixture fixture = new ContextFixture();
        when(fixture.markers.findEpic("github.com", 77)).thenReturn(Optional.of(new IssueEpic("github.com", 77, "org/repo", 5, true, Instant.EPOCH)));
        for (String id : ImmutableList.of("ISSUE:github.com:77", "ISSUE:other:10", "ISSUE:github.com:010", "ISSUE:github.com:other:10",
                "JIRA:2147483647:x:y", "JIRA:05:cloud:workspace", WorkItemLink.jiraIdentity("cloud", "other"))) {
            assertThatThrownBy(() -> fixture.catalog.read("workspace", id)).hasMessageContaining("not found");
        }
    }

    private static WorkItemView view(WorkItem local, List<GoalItemView> links)
    {
        return new WorkItemView(local.id(), local.workspaceId(), local.title(), local.kind(), local.acceptanceCriteria(), local.completionRule(), local.state(),
                local.revision(), links, local.history(), local.createdAt(), local.updatedAt(), local.priority(), local.blockedBy(), local.epicId(), local.epicRank(),
                false, local.contextLinks(), Optional.empty());
    }

    private static WorkItem local(String id, List<WorkItemContextLink> links)
    {
        return new WorkItem(id, "workspace", id, WorkItem.Kind.DEVELOP, "Context", WorkItem.CompletionRule.MERGED_DELIVERY,
                WorkItem.State.PLANNED, 0, ImmutableList.of(), ImmutableList.of(), Instant.EPOCH, Instant.EPOCH, WorkItem.Priority.NORMAL,
                ImmutableList.of(), Optional.empty(), 0, links, Optional.empty());
    }

    private static WorkItem linked(String id, WorkItemLink... links)
    {
        return new WorkItem(id, "workspace", id, WorkItem.Kind.DEVELOP, "", WorkItem.CompletionRule.MERGED_DELIVERY,
                WorkItem.State.PLANNED, 0, ImmutableList.copyOf(links), ImmutableList.of(), Instant.EPOCH, Instant.EPOCH, WorkItem.Priority.NORMAL,
                ImmutableList.of(), Optional.empty(), 0, ImmutableList.of(), Optional.empty());
    }

    private static final class ContextFixture
    {
        private final Workspace workspace = mock(Workspace.class, withSettings().mockMaker(MockMakers.INLINE));
        private final WorkItemStore store = mock(WorkItemStore.class);
        private final WorkItemService work = mock(WorkItemService.class);
        private final IssueDevelopmentStore markers = mock(IssueDevelopmentStore.class);
        private final RepositoryIssueStore issues = mock(RepositoryIssueStore.class);
        private final JiraService jira = mock(JiraService.class);
        private final WorkspaceStore workspaces = mock(WorkspaceStore.class);
        private final WorkItemCatalog catalog;

        private ContextFixture()
        {
            when(workspace.id()).thenReturn("workspace");
            when(workspace.provider()).thenReturn(HostingProvider.GITHUB);
            when(workspaces.findAll()).thenReturn(ImmutableList.of(workspace));
            when(workspace.issueHost()).thenReturn("github.com");
            when(workspaces.findHostingRepositoryId("workspace")).thenReturn(Optional.of(101L));
            when(workspaces.findById("workspace")).thenReturn(Optional.of(workspace));
            when(workspace.monitoredRepositoryId()).thenReturn(1L);
            when(workspace.monitoredRepository()).thenReturn(RepoRef.of("org", "repo"));
            RepositoryIssue issue = new RepositoryIssue(10, 1, "Remote request", "Remote context", "alice", "", "https://github.com/org/repo/issues/1",
                    ImmutableList.of(), ImmutableList.of(), 0, Instant.EPOCH, Instant.EPOCH, Optional.empty());
            when(issues.findPage(any(), any(), eq(0), eq(100))).thenReturn(new RepositoryIssuePage(1, RepoRef.of("org", "repo"),
                    ImmutableList.of(issue), 0, 100, 1, false, Optional.of(Instant.EPOCH)));
            when(issues.findByRemoteId(101, 10)).thenReturn(Optional.of(issue));
            when(issues.find(any(), any(), eq(1))).thenReturn(Optional.of(issue));
            when(jira.cachedIssues()).thenReturn(ImmutableList.of(ticket("workspace"), ticket("other")));
            when(jira.cachedIssues(ImmutableSet.of(new TicketId("cloud", "workspace")))).thenReturn(ImmutableList.of(ticket("workspace")));
            when(jira.cachedIssues(ImmutableSet.of(new TicketId("cloud", "other")))).thenReturn(ImmutableList.of(ticket("other")));
            when(jira.cachedIssue("cloud", "workspace")).thenReturn(Optional.of(ticket("workspace")));
            catalog = new WorkItemCatalog(workspaces, issues, jira, store, work, markers);
            when(work.view(any())).thenAnswer(call -> view(call.getArgument(0), ImmutableList.of()));
            owner(ImmutableList.of());
        }

        private void owner(List<WorkItemContextLink> links)
        {
            WorkItem owner = local("owner", links);
            when(work.requireItem("workspace", "owner")).thenReturn(owner);
            WorkItem target = local("target", ImmutableList.of());
            when(store.find("owner")).thenReturn(Optional.of(owner));
            when(store.find("target")).thenReturn(Optional.of(target));
            when(store.list("workspace")).thenReturn(ImmutableList.of(owner, target));
        }
    }

    private static JiraIssue ticket(String workspaceId)
    {
        return new JiraIssue("connection", "cloud", workspaceId, "ENG-1", "https://example.atlassian.net/browse/ENG-1", "Jira request", "Jira context", "Task",
                new JiraDtos.Status("1", "Open", "new"), Optional.empty(), ImmutableList.of(), Optional.empty(), Optional.empty(), false, false,
                Instant.EPOCH, Optional.empty(), Optional.empty(), ImmutableList.of(), false, Optional.empty(), Optional.of(new JiraDtos.WorkspaceLink(workspaceId, "Workspace")));
    }
}
