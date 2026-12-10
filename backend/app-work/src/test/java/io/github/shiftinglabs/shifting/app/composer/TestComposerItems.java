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
package io.github.shiftinglabs.shifting.app.composer;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.shifting.app.composer.ComposerItems.Kind;
import io.github.shiftinglabs.shifting.app.jira.JiraService;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceHostingService;
import io.github.shiftinglabs.shifting.core.domain.PrRawDetail;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.domain.PullRequestDetail;
import io.github.shiftinglabs.shifting.core.domain.PullRequestPage;
import io.github.shiftinglabs.shifting.core.domain.RepoRef;
import io.github.shiftinglabs.shifting.core.domain.RepositoryIssue;
import io.github.shiftinglabs.shifting.core.domain.RepositoryIssuePage;
import io.github.shiftinglabs.shifting.core.domain.StoredPrDetail;
import io.github.shiftinglabs.shifting.core.domain.WorkItem;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.hosting.HostingServer;
import io.github.shiftinglabs.shifting.core.store.PrDetailStore;
import io.github.shiftinglabs.shifting.core.store.PullRequestStore;
import io.github.shiftinglabs.shifting.core.store.RepositoryIssueStore;
import io.github.shiftinglabs.shifting.core.store.WorkItemStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import io.github.shiftinglabs.shifting.integration.jira.JiraConnections;
import io.github.shiftinglabs.shifting.integration.jira.JiraDtos;
import io.github.shiftinglabs.shifting.integration.jira.JiraIssue;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockMakers;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class TestComposerItems
{
    private static final Instant NOW = Instant.parse("2026-11-25T10:00:00Z");
    private static final Workspace PROJECT = workspace("ws1", "project");
    private static final Workspace TOOLS = workspace("ws2", "tools");
    private static final String DESCRIBED_TICKET = """


            The items the message names, as Shifting has them stored:

            jira:cloud:10042: DEMO-7 Demo ticket
            Link: https://demo.atlassian.net/browse/DEMO-7
            Description:
            As described""";

    private final WorkspaceStore workspaces = mock(WorkspaceStore.class);
    private final WorkspaceHostingService hosting = mock(WorkspaceHostingService.class);
    private final PullRequestStore pullRequests = mock(PullRequestStore.class);
    private final PrDetailStore details = mock(PrDetailStore.class);
    private final RepositoryIssueStore issues = mock(RepositoryIssueStore.class);
    private final JiraService jira = mock(JiraService.class);
    private final JiraConnections connections = mock(JiraConnections.class);
    private final WorkItemStore workItems = mock(WorkItemStore.class);
    private final ComposerItems items = new ComposerItems(workspaces, hosting, pullRequests, details, issues, jira, connections, workItems);
    private final List<String> steps = new ArrayList<>();

    @BeforeEach
    void storesHoldTwoRepositories()
    {
        when(workspaces.findAll()).thenReturn(ImmutableList.of(PROJECT, TOOLS));
        when(workspaces.findById("ws1")).thenReturn(Optional.of(PROJECT));
        when(hosting.cachedPullRequests("ws1", 0, 500, "")).thenReturn(page(pr(1, "owner/project", 31402, "Retry commit on conflict", 3),
                pr(2, "owner/project", 7, "Fix the date picker", 1)));
        when(hosting.cachedPullRequests("ws2", 0, 500, "")).thenReturn(page(pr(3, "owner/tools", 314, "Date parsing in tools", 2)));
        when(issues.findPage(eq(workspaces), any(Workspace.class), anyInt(), anyInt())).thenReturn(issuePage());
        when(issues.findPage(workspaces, PROJECT, 0, 200)).thenReturn(issuePage(issue(12, "Dates drift across time zones")));
        when(workItems.list("ws1")).thenReturn(ImmutableList.of(work("w1", "Add a snapshot id column")));
        when(workItems.list("ws2")).thenReturn(ImmutableList.of());
    }

    @Test
    void findsTitlesAndNumbersThatContainTheSearchAndPutsTheNumberedOneFirst()
    {
        assertThat(refs(items.search(Kind.PR, "  DATE ", Optional.empty()))).containsExactly("pr:owner/project#7", "pr:owner/tools#314");
        assertThat(refs(items.search(Kind.PR, "#314", Optional.empty()))).containsExactly("pr:owner/tools#314", "pr:owner/project#31402");
        assertThat(refs(items.search(Kind.PR, "", Optional.empty()))).containsExactly("pr:owner/project#7", "pr:owner/tools#314", "pr:owner/project#31402");
        assertThat(items.search(Kind.PR, "7", Optional.of("ws1"))).singleElement().satisfies(found -> {
            assertThat(found.title()).isEqualTo("Fix the date picker");
            assertThat(found.number()).contains("#7");
            assertThat(found.where()).isEqualTo("owner/project");
        });
        assertThat(refs(items.search(Kind.ISSUE, "zone", Optional.empty()))).containsExactly("issue:ws1:owner/project#12");
        assertThat(refs(items.search(Kind.WORK, "SNAPSHOT", Optional.of("ws1")))).containsExactly("work:w1");
        assertThatThrownBy(() -> items.search(Kind.PR, "", Optional.of("missing"))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aRepositoryListsItsLinkedJiraTicketsOrElseEveryCachedOne()
    {
        JiraIssue linked = ticket("10042", "ICE-7", "Expire snapshots by branch", Optional.of("ws1"));
        JiraIssue other = ticket("10043", "OPS-71", "Rotate the build keys", Optional.empty());
        when(jira.searchableCachedIssues()).thenReturn(ImmutableList.of(linked, other));

        assertThat(refs(items.search(Kind.JIRA, "", Optional.of("ws1")))).containsExactly("jira:cloud:10042");
        assertThat(refs(items.search(Kind.JIRA, "7", Optional.empty()))).containsExactly("jira:cloud:10042", "jira:cloud:10043");
        assertThat(refs(items.search(Kind.JIRA, "ops-7", Optional.empty()))).containsExactly("jira:cloud:10043");
        when(jira.searchableCachedIssues()).thenReturn(ImmutableList.of(other));
        assertThat(items.search(Kind.JIRA, "", Optional.of("ws1"))).singleElement().satisfies(found -> {
            assertThat(found.number()).contains("OPS-71");
            assertThat(found.where()).isEqualTo("OPS");
        });
    }

    @Test
    void tellsTheAgentWhatEachPickedItemHoldsAndLeavesOtherMessagesAlone()
    {
        PrRawDetail raw = mock(PrRawDetail.class, withSettings().mockMaker(MockMakers.INLINE));
        when(raw.body()).thenReturn("Retries once, then fails.");
        when(pullRequests.findIdByRepoAndNumber("owner/project", 31402)).thenReturn(Optional.of(1L));
        when(pullRequests.findById(1L)).thenReturn(Optional.of(pr(1, "owner/project", 31402, "Retry commit on conflict", 3)));
        when(details.find(1L)).thenReturn(Optional.of(new StoredPrDetail(raw, ImmutableList.of(), ImmutableList.of(), ImmutableList.of(), ImmutableList.of(), false)));
        when(jira.cachedIssue("cloud", "10042")).thenReturn(Optional.of(ticket("10042", "ICE-7", "Expire snapshots by branch", Optional.empty())));
        when(workItems.find("w1")).thenReturn(Optional.of(work("w1", "Add a snapshot id column")));

        String message = "Compare [Retry commit on conflict #31402](pr:owner/project#31402) with [Expire snapshots ICE-7](jira:cloud:10042), "
                + "then [Add a snapshot id column](work:w1) and [Gone #9](pr:owner/project#9); again [Retry #31402](pr:owner/project#31402)";
        assertThat(ComposerItems.picked(message)).containsExactly("pr:owner/project#31402", "jira:cloud:10042", "work:w1", "pr:owner/project#9");
        assertThat(describe(message)).isEqualTo(message + """


                The items the message names, as Shifting has them stored:

                pr:owner/project#31402: owner/project#31402 Retry commit on conflict
                Link: https://github.com/owner/project/pull/31402
                Description:
                Retries once, then fails.

                jira:cloud:10042: ICE-7 Expire snapshots by branch
                Link: https://demo.atlassian.net/browse/ICE-7
                Description:
                As described

                work:w1: Add a snapshot id column
                Description:
                Merged with a test""");
        assertThat(describe("Fix pr:owner/project#31402 and [a link](https://example.com)")).isEqualTo("Fix pr:owner/project#31402 and [a link](https://example.com)");
    }

    @Test
    void tellsTheAgentWhatEachLinkedCachedTicketHolds()
    {
        JiraIssue linked = ticket("10042", "DEMO-7", "Demo ticket", Optional.empty());
        when(jira.searchableCachedIssues()).thenReturn(ImmutableList.of(ticket("10043", "DEMO-70", "Other demo ticket", Optional.empty()), linked));
        when(jira.cachedIssue("cloud", "10042")).thenReturn(Optional.of(linked));

        String described = DESCRIBED_TICKET;
        String message = "Can you see https://demo.atlassian.net/browse/demo-7?focusedCommentId=3? "
                + "Not https://other-demo.atlassian.net/browse/DEMO-7, https://demo.atlassian.net/browse/DEMO-8 or https://demo.atlassian.net/browse/DEMO-700";
        assertThat(describe(message)).isEqualTo(message + described);
        String picked = "Compare https://demo.atlassian.net/browse/DEMO-7 with [Demo ticket DEMO-7](jira:cloud:10042)";
        assertThat(describe(picked)).isEqualTo(picked + described);
        assertThat(steps).isEmpty();
    }

    @Test
    void readsALinkedTicketNotYetSavedThroughTheAccountWithItsSiteAsAStepTheTurnWaitsFor()
    {
        JiraIssue linked = ticket("10042", "DEMO-7", "Demo ticket", Optional.empty());
        when(connections.list()).thenReturn(ImmutableList.of(connection("signing-in", "pending"), connection("account", "connected")));
        when(jira.refreshIssueByKey("account", "cloud", "DEMO-7")).thenReturn(linked);
        when(jira.cachedIssue("cloud", "10042")).thenReturn(Optional.of(linked));
        when(jira.refreshIssueByKey("account", "cloud", "DEMO-8")).thenThrow(new IllegalStateException("Issue does not exist"));

        String message = "Can you see https://demo.atlassian.net/browse/demo-7, https://demo.atlassian.net/browse/DEMO-8 and https://other-demo.atlassian.net/browse/DEMO-1?";
        assertThat(describe(message)).isEqualTo(message + DESCRIBED_TICKET);
        assertThat(steps).containsExactly(
                "jira:DEMO-7 STARTED Searching Jira DEMO-7 ",
                "jira:DEMO-7 COMPLETED Read Jira DEMO-7 · Demo ticket ",
                "jira:DEMO-8 STARTED Searching Jira DEMO-8 ",
                "jira:DEMO-8 FAILED Couldn't read Jira DEMO-8 Issue does not exist");
    }

    private String describe(String message)
    {
        return items.describe(message, (item, step) -> {
            assertThat(step.name()).isEqualTo(ComposerItems.JIRA_READ);
            steps.add(item + " " + step.state() + " " + step.description().orElseThrow() + " " + step.summary());
        });
    }

    private static JiraDtos.Connection connection(String id, String state)
    {
        return new JiraDtos.Connection(id, state, ImmutableList.of(new JiraDtos.Site("cloud", "Demo", "https://demo.atlassian.net/")), Optional.empty(),
                Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), "api_token", Optional.empty());
    }

    private static List<String> refs(List<ComposerItem> found)
    {
        return found.stream().map(ComposerItem::ref).toList();
    }

    private static Workspace workspace(String id, String repo)
    {
        return new Workspace(id, repo, 1, RepoRef.of("owner", repo), Optional.empty(), Optional.empty(), 1, RepoRef.of("owner", repo), Workspace.Topology.DIRECT, "main",
                "https://github.com/owner/" + repo + ".git", Optional.empty(), Optional.empty(), "/managed/" + repo, Optional.empty(), Optional.empty(), 0, NOW, NOW,
                HostingServer.GITHUB_COM);
    }

    private static PullRequestPage page(PullRequest... rows)
    {
        return new PullRequestPage(ImmutableList.copyOf(rows), 0, 500, rows.length, rows.length, false);
    }

    private static PullRequest pr(long id, String repo, int number, String title, int hoursAgo)
    {
        Instant at = NOW.minusSeconds(hoursAgo * 3600L);
        return new PullRequest(id, repo, number, title, "alice", "https://github.com/" + repo + "/pull/" + number, at, at, PullRequest.Origin.OTHER, ImmutableList.of(),
                ImmutableMap.of(), false, null, null, null, ImmutableList.of(), PullRequestDetail.CiStatus.NONE, 0, 0, 0, "open", null, null, true, "clean", at, "branch", null,
                at, null, null);
    }

    private RepositoryIssuePage issuePage(RepositoryIssue... rows)
    {
        return new RepositoryIssuePage(1, RepoRef.of("owner", "project"), ImmutableList.copyOf(rows), 0, 200, rows.length, false, Optional.empty());
    }

    private static RepositoryIssue issue(int number, String title)
    {
        return new RepositoryIssue(900 + number, number, title, "body", "alice", "", "https://github.com/owner/project/issues/" + number, ImmutableList.of(), ImmutableList.of(),
                0, NOW, NOW);
    }

    private static WorkItem work(String id, String title)
    {
        return new WorkItem(id, "ws1", title, WorkItem.Kind.DEVELOP, "Merged with a test", WorkItem.CompletionRule.MERGED_DELIVERY, WorkItem.State.PLANNED, 0,
                ImmutableList.of(), ImmutableList.of(), NOW, NOW, WorkItem.Priority.NORMAL, ImmutableList.of(), Optional.empty(), 0, ImmutableList.of(), Optional.empty());
    }

    private static JiraIssue ticket(String id, String key, String title, Optional<String> workspaceId)
    {
        return new JiraIssue("connection", "cloud", id, key, "https://demo.atlassian.net/browse/" + key, title, "As described", "Story",
                new JiraDtos.Status("3", "In progress", "indeterminate"), Optional.empty(), ImmutableList.of(), Optional.empty(), Optional.empty(), false, false, NOW,
                Optional.empty(), Optional.empty(), ImmutableList.of(), false, Optional.empty(), workspaceId.map(value -> new JiraDtos.WorkspaceLink(value, "Project")));
    }
}
