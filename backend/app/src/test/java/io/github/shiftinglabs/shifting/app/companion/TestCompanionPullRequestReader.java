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
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskDefaults;
import io.github.shiftinglabs.shifting.agent.core.RepositoryIdentity;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.AgentPermissionPolicy;
import io.github.shiftinglabs.shifting.app.companion.CompanionReadContract.PullRequests;
import io.github.shiftinglabs.shifting.app.service.hosting.HostingReadSession;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestRead;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestService;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.domain.PullRequestDetail;
import io.github.shiftinglabs.shifting.core.domain.PullRequestDetail.CiStatus;
import io.github.shiftinglabs.shifting.core.domain.PullRequestPage;
import io.github.shiftinglabs.shifting.core.domain.PullRequestTask;
import io.github.shiftinglabs.shifting.core.hosting.HostingAccess;
import io.github.shiftinglabs.shifting.core.hosting.HostingInstance;
import io.github.shiftinglabs.shifting.core.hosting.HostingRepository;
import io.github.shiftinglabs.shifting.core.hosting.WorkspaceHostingBinding;
import io.github.shiftinglabs.shifting.core.store.PullRequestTaskStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;

import static io.github.shiftinglabs.shifting.agent.core.AgentTaskFixtures.created;
import static io.github.shiftinglabs.shifting.app.service.credentials.CredentialService.GITHUB_SERVER;
import static io.github.shiftinglabs.shifting.core.hosting.HostingPullRequestSnapshot.CONNECTED_ACCOUNT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TestCompanionPullRequestReader
{
    private static final Instant NOW = Instant.ofEpochSecond(1_800_000_000);
    private static final String HEAD = "a".repeat(40);
    private static final ObjectMapper MAPPER = new ObjectMapper().findAndRegisterModules();

    private final CompanionCatalogService catalog = mock(CompanionCatalogService.class);
    private final WorkspaceStore workspaces = mock(WorkspaceStore.class);
    private final PullRequestService pulls = mock(PullRequestService.class);
    private final PullRequestTaskStore assignments = mock(PullRequestTaskStore.class);
    private final AgentTaskStore tasks = mock(AgentTaskStore.class);
    private final CompanionPullRequestReader reader = new CompanionPullRequestReader(catalog, workspaces, pulls, assignments, tasks, MAPPER,
            Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void listsTheHostsPullRequestsAsThePhoneReadsThemAndDropsOnesEndedLongAgo()
            throws Exception
    {
        bind();
        when(pulls.listWorkspacePullRequests("workspace", 0, 30, "")).thenReturn(new PullRequestPage(ImmutableList.of(
                row(41, 7, "open", null, null, CiStatus.PASSING),
                row(42, 5, "closed", NOW.minus(Duration.ofDays(1)), NOW.minus(Duration.ofDays(1)), CiStatus.NONE),
                row(43, 3, "closed", NOW.minus(Duration.ofDays(40)), null, null)), 0, 30, 3, 1, true));
        when(pulls.findCachedHeadShas(anySet())).thenReturn(ImmutableMap.of(41L, HEAD));

        PullRequests page = reader.pullRequests("workspace", 1, 30);

        assertThat(page.pullRequests()).extracting(CompanionReadContract.PullRequest::number).containsExactly(7, 5);
        CompanionReadContract.PullRequest open = page.pullRequests().getFirst();
        assertThat(open.id()).isEqualTo(7);
        assertThat(open.ciStatus()).contains("Checks passing");
        assertThat(open.expectedHead()).contains(HEAD);
        assertThat(open.expiresAt()).isEmpty();
        assertThat(open.requestedReviewers()).containsExactly("bob");
        CompanionReadContract.PullRequest merged = page.pullRequests().getLast();
        assertThat(merged.state()).isEqualTo("merged");
        assertThat(merged.expiresAt()).contains(NOW.plus(Duration.ofDays(29)).toEpochMilli());
        assertThat(merged.ciStatus()).isEmpty();
        assertThat(page.hasNext()).isTrue();
        assertThat(page.page()).isEqualTo(1);
        assertThat(MAPPER.writeValueAsString(page)).contains("\"workspaceID\":\"workspace\"", "\"hostingAccountID\":8", "\"hostingRepositoryID\":70");
    }

    @Test
    void aPageIsReadAgainFromGitHubAndCarriesTheTaskThatOpenedIt()
            throws Exception
    {
        bind();
        PullRequestRead route = route();
        when(pulls.prepareRead("workspace", "example/project", 7)).thenReturn(route);
        when(pulls.getPullRequestDetail(route)).thenReturn(detail());
        when(pulls.hasMergeQueue(route, "main")).thenReturn(true);
        AgentTask task = created(TaskId.random(), Optional.of("workspace"), true, "Fix the upload limit", AgentLaneId.CODEX_CLI,
                RepositoryIdentity.valueOf("example/project"), Path.of("/tmp/project"), AgentTaskDefaults.forPermission(AgentPermissionPolicy.AUTO), NOW);
        when(assignments.find("workspace", "example/project", 7))
                .thenReturn(Optional.of(new PullRequestTask(task.id().toString(), "workspace", "example/project", 7, "Opened from the task")));
        when(tasks.find(task.id())).thenReturn(Optional.of(task));

        CompanionReadContract.PullRequestDetail page = reader.pullRequest("workspace", 7);

        verify(pulls).warmDetail(route, Duration.ofSeconds(15));
        assertThat(page.id()).isEqualTo(7);
        assertThat(page.expectedHead()).contains(HEAD);
        assertThat(page.requestedReviewers()).containsExactly("bob");
        assertThat(page.viewerCanWrite()).contains(true);
        assertThat(page.checks()).singleElement().satisfies(check -> {
            assertThat(check.id()).contains(77L);
            assertThat(check.conclusion()).contains("failure");
        });
        assertThat(page.facts().merge()).isEqualTo("queue");
        assertThat(page.facts().labels()).containsExactly("bug");
        assertThat(page.linkedTask()).hasValueSatisfying(link -> {
            assertThat(link.taskId()).isEqualTo(task.id().toString());
            assertThat(link.state()).isEqualTo("OPEN");
            assertThat(link.hostingAccountId()).isEqualTo(8);
        });
        assertThat(MAPPER.writeValueAsString(page)).contains("\"taskID\":\"" + task.id() + "\"", "\"linkedTask\":{\"workspaceID\":\"workspace\"");

        // A task that isn't the user's own, such as a review's, is not the one that opened it.
        when(tasks.find(task.id())).thenReturn(Optional.of(created(task.id(), Optional.of("workspace"), false, "Review", AgentLaneId.CODEX_CLI,
                RepositoryIdentity.valueOf("example/project"), Path.of("/tmp/project"), AgentTaskDefaults.forPermission(AgentPermissionPolicy.AUTO), NOW)));
        assertThat(reader.pullRequest("workspace", 7).linkedTask()).isEmpty();
    }

    private void bind()
    {
        when(catalog.watchedWorkspace("workspace")).thenReturn(TestCompanionCatalogService.workspace("workspace", "Project"));
        when(workspaces.findHostingBinding("workspace")).thenReturn(Optional.of(new WorkspaceHostingBinding("workspace", 8, 70, Optional.empty())));
    }

    private static PullRequest row(long id, int number, String state, Instant closedAt, Instant mergedAt, CiStatus checks)
    {
        return new PullRequest(id, "example/project", number, "Change " + number, "alice", "https://github.com/example/project/pull/" + number, NOW, NOW,
                PullRequest.Origin.AUTHORED, ImmutableList.of("bug"), ImmutableMap.of(), false, null, null, null, ImmutableList.of("bob"), checks, 1, 1, 2,
                state, closedAt, mergedAt, null, null, null, "feature", NOW, null, null, null);
    }

    private static PullRequestDetail detail()
    {
        return new PullRequestDetail(41, "example/project", 7, "Change 7", "https://github.com/example/project/pull/7", "open", false, true, "blocked", "alice", null,
                NOW, NOW, null, "main", "feature", HEAD, "Body", ImmutableList.of(new PullRequestDetail.Label("bug", "d73a4a")), ImmutableList.of("alice"), null,
                ImmutableList.of(new PullRequestDetail.Reviewer("bob", null, "PENDING"), new PullRequestDetail.Reviewer("carol", null, "APPROVED")), 3, 1, 2, 1,
                CiStatus.FAILING, ImmutableList.of(), ImmutableList.of(new PullRequestDetail.CheckRun(77L, "build", "completed", "failure", null, null, null, NOW, NOW)),
                ImmutableList.of(), true);
    }

    private static PullRequestRead route()
    {
        return new PullRequestRead(new HostingReadSession(8, CONNECTED_ACCOUNT, new HostingAccess(
                new HostingInstance(1, GITHUB_SERVER.provider(), GITHUB_SERVER.webBaseUrl(), GITHUB_SERVER.apiBaseUrl()), "test-token")),
                new HostingRepository(70, 1, "42", "example/project", URI.create("https://github.com/example/project"), URI.create("https://github.com/example/project.git"),
                        Optional.empty(), Optional.of("main")), 7, "alice");
    }
}
