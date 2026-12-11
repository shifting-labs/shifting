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
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestRefreshService;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestService;
import io.github.shiftinglabs.shifting.app.service.pr.UnsavedPullRequests;
import io.github.shiftinglabs.shifting.core.domain.DiffFile;
import io.github.shiftinglabs.shifting.core.domain.FetchedPullRequest;
import io.github.shiftinglabs.shifting.core.domain.PrTimelineComment;
import io.github.shiftinglabs.shifting.core.domain.PrTimelinePayload;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.domain.PullRequestDetail;
import io.github.shiftinglabs.shifting.core.domain.PullRequestDetail.CiStatus;
import io.github.shiftinglabs.shifting.core.domain.PullRequestPage;
import io.github.shiftinglabs.shifting.core.domain.PullRequestTask;
import io.github.shiftinglabs.shifting.core.hosting.HostingAccess;
import io.github.shiftinglabs.shifting.core.hosting.HostingFailure;
import io.github.shiftinglabs.shifting.core.hosting.HostingInstance;
import io.github.shiftinglabs.shifting.core.hosting.HostingRepository;
import io.github.shiftinglabs.shifting.core.hosting.HostingTarget;
import io.github.shiftinglabs.shifting.core.hosting.PullRequestListPage;
import io.github.shiftinglabs.shifting.core.hosting.WorkspaceHostingBinding;
import io.github.shiftinglabs.shifting.core.store.PullRequestTaskStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.net.URI;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static io.github.shiftinglabs.shifting.agent.core.AgentTaskFixtures.created;
import static io.github.shiftinglabs.shifting.app.service.credentials.CredentialService.GITHUB_SERVER;
import static io.github.shiftinglabs.shifting.core.hosting.HostingPullRequestSnapshot.CONNECTED_ACCOUNT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class TestCompanionPullRequestReader
{
    private static final Instant NOW = Instant.ofEpochSecond(1_800_000_000);
    private static final String HEAD = "a".repeat(40);
    private static final ObjectMapper MAPPER = new ObjectMapper().findAndRegisterModules();

    private final CompanionCatalogService catalog = mock(CompanionCatalogService.class);
    private final WorkspaceStore workspaces = mock(WorkspaceStore.class);
    private final PullRequestService pulls = mock(PullRequestService.class);
    private final PullRequestRefreshService refresh = mock(PullRequestRefreshService.class);
    private final PullRequestTaskStore assignments = mock(PullRequestTaskStore.class);
    private final AgentTaskStore tasks = mock(AgentTaskStore.class);
    private final CompanionComputers computers = new CompanionComputers(workspaces, tasks, assignments, Clock.fixed(NOW, ZoneOffset.UTC));
    private final UnsavedPullRequests unsaved = mock(UnsavedPullRequests.class);
    private final CompanionPullRequestReader reader = new CompanionPullRequestReader(catalog, workspaces, pulls, refresh, assignments, tasks, computers, unsaved,
            MAPPER, Clock.fixed(NOW, ZoneOffset.UTC));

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
        when(pulls.getPullRequestDetail(route)).thenReturn(detail(ImmutableList.of()));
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

        // With none of its own, the host names the task a Mac of the account said opened it, and that Mac.
        String studio = "11111111-1111-4111-8111-111111111111";
        computers.keep(studio, new CompanionComputerContract.ComputerStatus(1,
                ImmutableList.of(new CompanionComputerContract.Repository("mac-workspace", "Example/Project", "GITHUB", "github.com")),
                ImmutableList.of(new CompanionComputerContract.Task("22222222-2222-4222-8222-222222222222", "mac-workspace", "Fix it on the Mac", "OPEN", 7))));
        assertThat(reader.pullRequest("workspace", 7).linkedTask()).hasValueSatisfying(link -> {
            assertThat(link.taskId()).isEqualTo("22222222-2222-4222-8222-222222222222");
            assertThat(link.workspaceId()).isEqualTo("workspace");
            assertThat(link.computerId()).contains(studio);
        });
        assertThat(MAPPER.writeValueAsString(reader.pullRequest("workspace", 7))).contains("\"computerID\":\"" + studio + "\"");
    }

    @Test
    void theConversationFilesAndPatchesAreTheHostsAtTheHeadThePhoneShows()
    {
        bind();
        PullRequestRead route = route();
        when(pulls.prepareRead("workspace", "example/project", 7)).thenReturn(route);
        PrTimelinePayload thread = PrTimelinePayload.builder().path("src/app.ts").line(12).side("RIGHT").diffHunk("@@ -10,3 +10,3 @@").comments(ImmutableList.of(
                new PrTimelineComment(501L, "bob", null, false, NOW, "Rename this", null, 900L, null, ImmutableList.of()),
                new PrTimelineComment(502L, "alice", null, false, NOW, "Done", null, null, 501L, ImmutableList.of()))).build();
        when(pulls.getPullRequestDetail(route)).thenReturn(detail(ImmutableList.of(
                new PullRequestDetail.ActivityItem("alice", "commented", NOW, "Looks fine", 300L, PrTimelinePayload.empty()),
                new PullRequestDetail.ActivityItem("bob", "reviewed", NOW, "", 900L, PrTimelinePayload.builder().state("APPROVED").build()),
                new PullRequestDetail.ActivityItem("bob", "review_thread", NOW, null, 501L, thread),
                new PullRequestDetail.ActivityItem("alice", "committed", NOW, "Rename the reader", null, PrTimelinePayload.empty()))));

        CompanionReadContract.PullRequestDiscussion first = reader.discussion("workspace", 7, HEAD, 1, 3);
        assertThat(first.events()).extracting(CompanionReadContract.DiscussionEvent::event).containsExactly("commented", "approved", "review_comment");
        assertThat(first.events().get(1).review()).contains("900");
        assertThat(first.events().get(1).subject()).contains("900");
        assertThat(first.events().get(2).thread()).hasValueSatisfying(value -> {
            assertThat(value.path()).isEqualTo("src/app.ts");
            assertThat(value.comments()).extracting(CompanionReadContract.DiscussionComment::body).containsExactly("Rename this", "Done");
        });
        assertThat(first.threads()).hasValueSatisfying(threads -> assertThat(threads).hasSize(1));
        assertThat(first.hasNext()).isTrue();
        CompanionReadContract.PullRequestDiscussion second = reader.discussion("workspace", 7, HEAD, 2, 3);
        assertThat(second.events()).singleElement().satisfies(event -> {
            assertThat(event.event()).isEqualTo("committed");
            assertThat(event.body()).isEqualTo("1");
            assertThat(event.id()).isEqualTo(4);
        });
        assertThat(second.threads()).isEmpty();

        // The host's copy of another head is read again from GitHub first.
        List<DiffFile> changed = ImmutableList.of(new DiffFile("src/app.ts", "modified", 3, 1, "@@ -10,3 +10,3 @@"), new DiffFile("logo.png", "added", 0, 0, null));
        when(pulls.getValidatedPullRequestDiffFiles(route, HEAD)).thenThrow(new ResponseStatusException(HttpStatus.CONFLICT)).thenReturn(changed);
        CompanionReadContract.PullRequestFiles files = reader.files("workspace", 7, HEAD, 1, 30);
        verify(refresh).refreshDiffFiles(route, null, null);
        assertThat(files.files()).extracting(CompanionReadContract.ChangedFile::patchAvailable).containsExactly(true, false);
        assertThat(files.hasNext()).isFalse();
        assertThat(reader.patch("workspace", 7, HEAD, "src/app.ts").patch()).contains("@@ -10,3 +10,3 @@");
        assertThat(reader.patch("workspace", 7, HEAD, "logo.png").unavailableReason()).hasValueSatisfying(reason -> assertThat(reason).contains("binary"));
        assertThat(reader.patch("workspace", 7, HEAD, "missing.txt").unavailableReason()).hasValueSatisfying(reason -> assertThat(reason).contains("not in"));

        // Moved on GitHub since the phone's page: the phone reads the page again.
        when(pulls.getValidatedPullRequestDiffFiles(route, "b".repeat(40))).thenThrow(new ResponseStatusException(HttpStatus.CONFLICT));
        assertThatThrownBy(() -> reader.files("workspace", 7, "b".repeat(40), 1, 30)).isInstanceOf(CompanionReadUnavailable.class)
                .hasMessageContaining("The pull request changed");
    }

    @Test
    void aRepositoryTheRequestNamesIsReadFromGitHubAndNothingOfItIsSaved()
            throws Exception
    {
        String named = "phone|GITHUB|github.com|example/app";
        UnsavedPullRequests.Repository repository = new UnsavedPullRequests.Repository(5, new HostingTarget(route().session().access(),
                new HostingRepository(Long.MAX_VALUE, 1, "4242", "example/app", URI.create("https://github.com/example/app"),
                        URI.create("https://github.com/example/app.git"), Optional.empty(), Optional.of("main"))));
        when(unsaved.repository("example/app")).thenReturn(repository);
        when(unsaved.list(repository, 1, 30)).thenReturn(new PullRequestListPage(ImmutableList.of(fetched(41)), true));

        PullRequests page = reader.pullRequests(named, 1, 30);
        assertThat(page.workspaceId()).isEqualTo(named);
        assertThat(page.hostingAccountId()).isEqualTo(5);
        assertThat(page.hostingRepositoryId()).isEqualTo(4242);
        assertThat(page.hasNext()).isTrue();
        assertThat(page.pullRequests()).singleElement().satisfies(row -> {
            assertThat(row.number()).isEqualTo(41);
            assertThat(row.comments()).isEmpty();
            assertThat(row.expectedHead()).isEmpty();
        });

        // A Mac's task behind it comes from that Mac's word, and the page is read from GitHub, not the host's data.
        when(unsaved.detail(repository, 41)).thenReturn(detail(ImmutableList.of()));
        computers.keep("11111111-1111-4111-8111-111111111111", new CompanionComputerContract.ComputerStatus(1,
                ImmutableList.of(new CompanionComputerContract.Repository("mac-workspace", "example/app", "GITHUB", "github.com")),
                ImmutableList.of(new CompanionComputerContract.Task("22222222-2222-4222-8222-222222222222", "mac-workspace", "Fix it", "OPEN", 41))));
        CompanionReadContract.PullRequestDetail detail = reader.pullRequest(named, 41);
        assertThat(detail.workspaceId()).isEqualTo(named);
        assertThat(detail.linkedTask()).hasValueSatisfying(link -> assertThat(link.computerId()).contains("11111111-1111-4111-8111-111111111111"));
        assertThat(detail.facts().merge()).isEqualTo("now");

        when(unsaved.files(repository, 41, HEAD)).thenReturn(Optional.of(ImmutableList.of(new DiffFile("src/app.ts", "modified", 1, 1, "@@ -1 +1 @@"))));
        assertThat(reader.files(named, 41, HEAD, 1, 30).files()).hasSize(1);
        when(unsaved.files(repository, 41, "b".repeat(40))).thenReturn(Optional.empty());
        assertThatThrownBy(() -> reader.patch(named, 41, "b".repeat(40), "src/app.ts")).isInstanceOf(CompanionReadUnavailable.class)
                .hasMessageContaining("The pull request changed");
        verifyNoInteractions(pulls, refresh, catalog, workspaces);

        // A repository the host's sign-in can't see says so; another host's is not read at all.
        when(unsaved.repository("example/secret")).thenThrow(new HostingFailure(HostingFailure.Kind.MISSING_OR_INACCESSIBLE, "Not Found"));
        assertThatThrownBy(() -> reader.pullRequest("phone|GITHUB|github.com|example/secret", 1)).isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("The Cloud host's GitHub sign-in can't see example/secret.");
        assertThatThrownBy(() -> reader.pullRequest("phone|GITLAB|gitlab.com|group/app", 1)).isInstanceOf(CompanionReadUnavailable.class)
                .hasMessageContaining("GitHub.com only");
    }

    private static FetchedPullRequest fetched(int number)
    {
        return new FetchedPullRequest(9_000L + number, "example/app", number, "Change " + number, "alice", "https://github.com/example/app/pull/" + number, NOW, NOW,
                PullRequest.Origin.OTHER, ImmutableList.of("bug"), ImmutableMap.of(), false, "open", null, null, ImmutableList.of("bob"), null, null, "feature");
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

    private static PullRequestDetail detail(List<PullRequestDetail.ActivityItem> activity)
    {
        return new PullRequestDetail(41, "example/project", 7, "Change 7", "https://github.com/example/project/pull/7", "open", false, true, "blocked", "alice", null,
                NOW, NOW, null, "main", "feature", HEAD, "Body", ImmutableList.of(new PullRequestDetail.Label("bug", "d73a4a")), ImmutableList.of("alice"), null,
                ImmutableList.of(new PullRequestDetail.Reviewer("bob", null, "PENDING"), new PullRequestDetail.Reviewer("carol", null, "APPROVED")), 3, 1, 2, 1,
                CiStatus.FAILING, activity, ImmutableList.of(new PullRequestDetail.CheckRun(77L, "build", "completed", "failure", null, null, null, NOW, NOW)),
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
