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
package io.github.shiftinglabs.shifting.app.agent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskDefaults;
import io.github.shiftinglabs.shifting.agent.core.RepositoryIdentity;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TaskWorktree;
import io.github.shiftinglabs.shifting.agent.core.TitleSource;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.AgentPermissionPolicy;
import io.github.shiftinglabs.shifting.agent.spi.PullRequestLookupBridge;
import io.github.shiftinglabs.shifting.agent.spi.PullRequestLookupBridge.Action;
import io.github.shiftinglabs.shifting.agent.spi.PullRequestLookupBridge.Query;
import io.github.shiftinglabs.shifting.app.service.hosting.HostingConnectionService;
import io.github.shiftinglabs.shifting.app.service.hosting.HostingIntegrations;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceHostingRead;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceHostingService;
import io.github.shiftinglabs.shifting.core.domain.FetchedPullRequest;
import io.github.shiftinglabs.shifting.core.domain.HostedIssuePreview;
import io.github.shiftinglabs.shifting.core.domain.PrRawDetail;
import io.github.shiftinglabs.shifting.core.domain.RepoRef;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.hosting.HostingIntegration;
import io.github.shiftinglabs.shifting.core.hosting.HostingTarget;
import io.github.shiftinglabs.shifting.core.hosting.IssueClient;
import io.github.shiftinglabs.shifting.core.hosting.PullRequestAssociation;
import io.github.shiftinglabs.shifting.core.hosting.PullRequestContentReader;
import io.github.shiftinglabs.shifting.core.hosting.PullRequestFetch;
import io.github.shiftinglabs.shifting.core.hosting.PullRequestReader;
import io.github.shiftinglabs.shifting.core.hosting.WorkspaceHostingBinding;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.MockMakers;

import java.nio.file.Path;
import java.time.Clock;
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
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class TestPullRequestLookupBridgeResolver
{
    private static final String SHA = "a".repeat(40);
    private final TaskId id = TaskId.random();
    private final TaskWorktree worktree = new TaskWorktree(id, "workspace", RepositoryIdentity.valueOf("owner/repo"),
            Path.of("/tmp", id.toString()), "shifting/task/" + id, SHA);
    private final AgentTask task = created(id, true, "Fix ordering", TitleSource.USER, AgentLaneId.CODEX_CLI, worktree,
            AgentTaskDefaults.forPermission(AgentPermissionPolicy.AUTO), Instant.EPOCH);
    private final AgentTaskStore tasks = mock(AgentTaskStore.class);
    private final WorkspaceStore workspaces = mock(WorkspaceStore.class);
    private final WorkspaceHostingService hosting = mock(WorkspaceHostingService.class);
    private final HostingConnectionService connections = mock(HostingConnectionService.class);
    private final HostingIntegrations integrations = mock(HostingIntegrations.class);
    private final HostingIntegration integration = mock(HostingIntegration.class, withSettings().mockMaker(MockMakers.INLINE));
    private final PullRequestReader reader = mock(PullRequestReader.class);
    private final PullRequestContentReader contents = mock(PullRequestContentReader.class);
    private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
    private final PullRequestLookupBridgeResolver resolver = new PullRequestLookupBridgeResolver(tasks, workspaces, hosting, connections,
            integrations, mapper, Clock.fixed(Instant.EPOCH, ZoneOffset.UTC));
    private final WorkspaceHostingRead route = HostingTestFixture.route("owner/repo", "secret-credential");
    private final WorkspaceHostingBinding binding = new WorkspaceHostingBinding("workspace", route.session().accountId(), route.repository().id(), Optional.empty());
    private final Workspace workspace = mock(Workspace.class, withSettings().mockMaker(MockMakers.INLINE));

    @BeforeEach
    void setUp()
    {
        when(tasks.find(id)).thenReturn(Optional.of(task));
        when(workspaces.findById("workspace")).thenReturn(Optional.of(workspace));
        when(workspace.id()).thenReturn("workspace");
        when(workspace.selectedRepository()).thenReturn(RepoRef.of("owner", "repo"));
        when(workspace.monitoredRepository()).thenReturn(RepoRef.of("owner", "repo"));
        when(workspace.server()).thenReturn(route.session().access().server());
        when(workspaces.findHostingBinding("workspace")).thenReturn(Optional.of(binding));
        when(hosting.captureRead("workspace")).thenReturn(route);
        when(integrations.of(any(HostingTarget.class))).thenReturn(integration);
        when(integration.pullRequests()).thenReturn(reader);
        when(integration.contents()).thenReturn(contents);
    }

    @Test
    void readsTheEntireLiveDescriptionInUnicodeSafePages()
            throws Exception
    {
        String body = "x".repeat(11_999) + "😀" + "untrusted text".repeat(2_000);
        PrRawDetail detail = mock(PrRawDetail.class, withSettings().mockMaker(MockMakers.INLINE));
        when(detail.title()).thenReturn("Fix ordering");
        when(detail.body()).thenReturn(body);
        when(detail.headSha()).thenReturn(SHA);
        when(detail.updatedAt()).thenReturn(Instant.EPOCH);
        PullRequestFetch fetched = new PullRequestFetch(Optional.of(summary(7)), Optional.empty(), Optional.of(detail));
        when(reader.fetch(route.target(), 7, Optional.empty())).thenReturn(fetched);
        PullRequestLookupBridge bridge = resolver.resolve(id.toString()).orElseThrow();
        StringBuilder restored = new StringBuilder();
        int offset = 0;
        while (true) {
            JsonNode page = json(bridge, new Query(Action.READ, Optional.empty(), Optional.of(7), Optional.empty(), Optional.empty(), false, 1, offset));
            assertThat(page.path("status").asText()).isEqualTo("available");
            assertThat(page.path("referenceOnly").asBoolean()).isTrue();
            assertThat(page.path("headSha").asText()).isEqualTo(SHA);
            assertThat(page.path("updatedAt").asText()).isEqualTo(Instant.EPOCH.toString());
            assertThat(page.toString()).doesNotContain("secret-credential", "accountId", "access");
            String text = page.path("text").asText();
            assertThat(text.length()).isLessThanOrEqualTo(12_000);
            assertThat(Character.isHighSurrogate(text.charAt(text.length() - 1))).isFalse();
            restored.append(text);
            if (page.path("nextOffset").isNull()) {
                break;
            }
            offset = page.path("nextOffset").asInt();
        }
        assertThat(restored.toString()).isEqualTo(body);
        assertThat(json(bridge, new Query(Action.READ, Optional.empty(), Optional.of(7), Optional.empty(), Optional.empty(), false, 1, 12_000))
                .path("status").asText()).isEqualTo("unavailable");
        verifyNoInteractions(connections);
    }

    @Test
    void looksUpCommitAssociationsInAnotherRepositoryUsingOnlyTheWorkspaceAccount()
            throws Exception
    {
        WorkspaceHostingRead upstream = HostingTestFixture.route("upstream/project", "unused-secret");
        HostingTarget target = new HostingTarget(route.session().access(), upstream.repository());
        when(connections.resolveRepository(route.session(), "upstream/project")).thenReturn(upstream.repository());
        when(contents.mergedWithCommit(target, SHA)).thenReturn(ImmutableList.of(new PullRequestAssociation(19, "Fix ordering",
                "https://github.com/upstream/project/pull/19", "main", Instant.EPOCH.toString())));
        JsonNode result = json(resolver.resolve(id.toString()).orElseThrow(), new Query(Action.COMMIT, Optional.of("upstream/project"),
                Optional.empty(), Optional.empty(), Optional.of(SHA), false, 1, 0));
        assertThat(result.path("status").asText()).isEqualTo("available");
        assertThat(result.path("repository").asText()).isEqualTo("upstream/project");
        assertThat(result.path("pullRequests").get(0).path("number").asInt()).isEqualTo(19);
        assertThat(result.toString()).doesNotContain("secret-credential", "unused-secret", "accountId");
        verify(connections).resolveRepository(route.session(), "upstream/project");
        verifyNoInteractions(reader);
    }

    @ParameterizedTest
    @EnumSource(value = AgentPermissionPolicy.class, names = {"CI_AUTOFIX", "CHERRY_PICK"})
    void allowsLookupFromNoninteractiveDeliveryTasks(AgentPermissionPolicy policy)
            throws Exception
    {
        AgentTask background = created(id, false, "Deliver change", TitleSource.USER, AgentLaneId.CLAUDE_CLI, worktree,
                AgentTaskDefaults.forPermission(policy), Instant.EPOCH);
        when(tasks.find(id)).thenReturn(Optional.of(background));
        when(contents.mergedWithCommit(route.target(), SHA)).thenReturn(ImmutableList.of());
        JsonNode result = json(resolver.resolve(id.toString()).orElseThrow(),
                new Query(Action.COMMIT, Optional.empty(), Optional.empty(), Optional.empty(), Optional.of(SHA), false, 1, 0));
        assertThat(result.path("status").asText()).isEqualTo("available");
        assertThat(result.path("pullRequests")).isEmpty();
        verify(contents).mergedWithCommit(route.target(), SHA);
    }

    @Test
    void searchesOnePageAndDisclosesItsStateAndPossibleContinuation()
            throws Exception
    {
        List<FetchedPullRequest> rows = IntStream.rangeClosed(1, 20).mapToObj(this::summary).collect(toImmutableList());
        when(contents.search(route.target(), true, "ordering", 2, 20)).thenReturn(rows);
        JsonNode result = json(resolver.resolve(id.toString()).orElseThrow(), new Query(Action.SEARCH, Optional.empty(), Optional.empty(),
                Optional.of("ordering"), Optional.empty(), true, 2, 0));
        assertThat(result.path("pullRequests")).hasSize(20);
        assertThat(result.path("page").asInt()).isEqualTo(2);
        assertThat(result.path("state").asText()).isEqualTo("merged");
        assertThat(result.path("nextPage").asInt()).isEqualTo(3);
        assertThat(result.path("coverage").asText()).contains("Closed unmerged requests are excluded");
        verifyNoInteractions(reader, connections);
    }

    @Test
    void neverWrapsTheSearchContinuationPageNumber()
            throws Exception
    {
        List<FetchedPullRequest> rows = IntStream.rangeClosed(1, 20).mapToObj(this::summary).collect(toImmutableList());
        when(contents.search(route.target(), false, "", Integer.MAX_VALUE, 20)).thenReturn(rows);
        JsonNode result = json(resolver.resolve(id.toString()).orElseThrow(), new Query(Action.SEARCH, Optional.empty(), Optional.empty(),
                Optional.empty(), Optional.empty(), false, Integer.MAX_VALUE, 0));
        assertThat(result.path("status").asText()).isEqualTo("unavailable");
        assertThat(result.has("nextPage")).isFalse();
    }

    @Test
    void deniesClosedTasksAndDiscardsAResponseIfTheAccountChanges()
            throws Exception
    {
        PullRequestLookupBridge bridge = resolver.resolve(id.toString()).orElseThrow();
        when(contents.mergedWithCommit(route.target(), SHA)).thenAnswer(ignored -> {
            when(workspaces.findHostingBinding("workspace")).thenReturn(Optional.of(new WorkspaceHostingBinding("workspace", 9, 3, Optional.empty())));
            return ImmutableList.of(new PullRequestAssociation(7, "Changed", "https://github.com/owner/repo/pull/7", "main", Instant.EPOCH.toString()));
        });
        Query query = new Query(Action.COMMIT, Optional.empty(), Optional.empty(), Optional.empty(), Optional.of(SHA), false, 1, 0);
        JsonNode result = json(bridge, query);
        assertThat(result.path("status").asText()).isEqualTo("unavailable");
        assertThat(result.has("pullRequests")).isFalse();
        when(tasks.find(id)).thenReturn(Optional.of(task.fail("Stopped", Instant.EPOCH, Instant.EPOCH.plusSeconds(60))));
        assertThat(resolver.resolve(id.toString())).isEmpty();
        assertThat(json(bridge, query).path("status").asText()).isEqualTo("unavailable");
    }

    @Test
    void neverReturnsRemoteFailureMessagesOrResponsesForAnotherRequest()
            throws Exception
    {
        when(contents.mergedWithCommit(route.target(), SHA)).thenThrow(new IllegalStateException("secret-credential https://token@example.com/private"));
        PullRequestLookupBridge bridge = resolver.resolve(id.toString()).orElseThrow();
        JsonNode failed = json(bridge, new Query(Action.COMMIT, Optional.empty(), Optional.empty(), Optional.empty(), Optional.of(SHA), false, 1, 0));
        assertThat(failed.path("status").asText()).isEqualTo("unavailable");
        assertThat(failed.toString()).doesNotContain("secret-credential", "token@example.com", "private");
        PullRequestFetch fetched = new PullRequestFetch(Optional.of(summary(8)), Optional.empty(),
                Optional.of(mock(PrRawDetail.class, withSettings().mockMaker(MockMakers.INLINE))));
        when(reader.fetch(route.target(), 7, Optional.empty())).thenReturn(fetched);
        JsonNode wrong = json(bridge, new Query(Action.READ, Optional.empty(), Optional.of(7), Optional.empty(), Optional.empty(), false, 1, 0));
        assertThat(wrong.path("status").asText()).isEqualTo("unavailable");
        assertThat(wrong.has("text")).isFalse();
    }

    @Test
    void readsAnOpenOrClosedIssueHereOrInAnotherRepositoryAndRefusesAResponseForAnotherIssue()
            throws Exception
    {
        IssueClient issues = mock(IssueClient.class);
        when(integration.issues()).thenReturn(issues);
        when(issues.preview(route.target(), 12)).thenReturn(issue("Demo issue", "closed", "https://github.com/owner/repo/issues/12"));
        PullRequestLookupBridge bridge = resolver.resolve(id.toString()).orElseThrow();
        JsonNode read = json(bridge, issueQuery(Optional.empty(), 12));
        assertThat(read.path("status").asText()).isEqualTo("available");
        assertThat(read.path("action").asText()).isEqualTo("ISSUE");
        assertThat(read.path("title").asText()).isEqualTo("Demo issue");
        assertThat(read.path("state").asText()).isEqualTo("closed");
        assertThat(read.path("pullRequest").asBoolean()).isFalse();
        assertThat(read.path("labels").get(0).asText()).isEqualTo("demo");
        assertThat(read.path("text").asText()).isEqualTo("Demo issue description");
        assertThat(read.path("nextOffset").isNull()).isTrue();
        assertThat(read.toString()).doesNotContain("secret-credential", "accountId");

        WorkspaceHostingRead upstream = HostingTestFixture.route("upstream/project", "unused-secret");
        when(connections.resolveRepository(route.session(), "upstream/project")).thenReturn(upstream.repository());
        when(issues.preview(new HostingTarget(route.session().access(), upstream.repository()), 3))
                .thenReturn(issue("Demo upstream issue", "open", "https://github.com/Upstream/Project/issues/3"));
        assertThat(json(bridge, issueQuery(Optional.of("upstream/project"), 3)).path("title").asText()).isEqualTo("Demo upstream issue");

        when(issues.preview(route.target(), 13)).thenReturn(issue("Demo other issue", "open", "https://github.com/owner/repo/issues/130"));
        JsonNode wrong = json(bridge, issueQuery(Optional.empty(), 13));
        assertThat(wrong.path("status").asText()).isEqualTo("unavailable");
        assertThat(wrong.has("text")).isFalse();
        verifyNoInteractions(reader);
    }

    private static Query issueQuery(Optional<String> repository, int number)
    {
        return new Query(Action.ISSUE, repository, Optional.of(number), Optional.empty(), Optional.empty(), false, 1, 0);
    }

    private static HostedIssuePreview issue(String title, String state, String url)
    {
        return new HostedIssuePreview(title, title + " description", "contributor", ImmutableList.of("demo"), Instant.EPOCH, state, false, url, "");
    }

    private JsonNode json(PullRequestLookupBridge bridge, Query query)
            throws Exception
    {
        return mapper.readTree(bridge.read().apply(query));
    }

    private FetchedPullRequest summary(int number)
    {
        FetchedPullRequest row = mock(FetchedPullRequest.class, withSettings().mockMaker(MockMakers.INLINE));
        when(row.number()).thenReturn(number);
        when(row.repo()).thenReturn("owner/repo");
        when(row.title()).thenReturn("Fix ordering");
        return row;
    }
}
