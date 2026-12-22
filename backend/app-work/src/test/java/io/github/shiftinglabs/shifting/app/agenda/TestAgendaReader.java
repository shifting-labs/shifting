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

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.app.agent.IssueDevelopmentService;
import io.github.shiftinglabs.shifting.app.jira.JiraService;
import io.github.shiftinglabs.shifting.app.localreview.LocalReviewService;
import io.github.shiftinglabs.shifting.app.notices.AppNotice;
import io.github.shiftinglabs.shifting.app.notices.AppNoticeService;
import io.github.shiftinglabs.shifting.app.service.attention.AttentionMarkService;
import io.github.shiftinglabs.shifting.app.service.credentials.CredentialService;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestRoute;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestService;
import io.github.shiftinglabs.shifting.app.team.TeamService;
import io.github.shiftinglabs.shifting.app.workitem.WorkItemService;
import io.github.shiftinglabs.shifting.app.workitem.WorkItemView;
import io.github.shiftinglabs.shifting.app.workspace.TaskPullRequestOwnership;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceHostingService;
import io.github.shiftinglabs.shifting.core.domain.AgendaCalendar;
import io.github.shiftinglabs.shifting.core.domain.AgendaTarget;
import io.github.shiftinglabs.shifting.core.domain.Epic;
import io.github.shiftinglabs.shifting.core.domain.HandledAction;
import io.github.shiftinglabs.shifting.core.domain.IssueEpic;
import io.github.shiftinglabs.shifting.core.domain.PrActivitySummary;
import io.github.shiftinglabs.shifting.core.domain.PrCommitLine;
import io.github.shiftinglabs.shifting.core.domain.PrRawDetail;
import io.github.shiftinglabs.shifting.core.domain.PrStateSummary;
import io.github.shiftinglabs.shifting.core.domain.PrTimelineEvent;
import io.github.shiftinglabs.shifting.core.domain.PrTimelinePayload;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.domain.PullRequestDetail;
import io.github.shiftinglabs.shifting.core.domain.RepoRef;
import io.github.shiftinglabs.shifting.core.domain.RepositoryIssue;
import io.github.shiftinglabs.shifting.core.domain.RepositoryIssuePage;
import io.github.shiftinglabs.shifting.core.domain.StoredPrDetail;
import io.github.shiftinglabs.shifting.core.domain.WorkItem;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.hosting.HostingServer;
import io.github.shiftinglabs.shifting.core.store.EpicStore;
import io.github.shiftinglabs.shifting.core.store.IssueDevelopmentStore;
import io.github.shiftinglabs.shifting.core.store.PrDetailStore;
import io.github.shiftinglabs.shifting.core.store.RepositoryIssueStore;
import io.github.shiftinglabs.shifting.core.store.WorkItemStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import io.github.shiftinglabs.shifting.integration.jira.JiraActivityReader;
import org.junit.jupiter.api.Test;
import org.mockito.MockMakers;
import org.springframework.beans.factory.ObjectProvider;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;

import static com.google.common.collect.ImmutableMap.toImmutableMap;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class TestAgendaReader
{
    private static final Instant SINCE = Instant.parse("2026-10-15T09:02:00Z");
    private static final Instant NOW = Instant.parse("2026-10-16T09:02:00Z");
    private static final String LONG_COMMENT = "Please split the retry policy into its own PR. " + "It mixes two changes. ".repeat(30) + "SECRET-TAIL";

    private final PullRequestService pullRequests = mock(PullRequestService.class);
    private final PrDetailStore details = mock(PrDetailStore.class);
    private final CredentialService credentials = mock(CredentialService.class);
    private final WorkspaceStore workspaces = mock(WorkspaceStore.class);
    private final WorkItemStore items = mock(WorkItemStore.class);
    private final WorkItemService work = mock(WorkItemService.class);
    private final EpicStore epics = mock(EpicStore.class);
    private final IssueDevelopmentStore markers = mock(IssueDevelopmentStore.class);
    private final AttentionMarkService marks = mock(AttentionMarkService.class);
    private final AppNoticeService notices = mock(AppNoticeService.class);
    private final LocalReviewService localReviews = mock(LocalReviewService.class);
    private final WorkspaceHostingService hosting = mock(WorkspaceHostingService.class);
    private final IssueDevelopmentService issueDevelopment = mock(IssueDevelopmentService.class);
    private final OwnWords words = mock(OwnWords.class);
    private final ObjectMapper mapper = AgendaFixtures.mapper();

    @Test
    void ownPullRequestFeedbackIsSomeoneElsesNewestWordsSinceThePushNeverAnApproval()
    {
        PullRequest own = pullRequest(31402, "me", PullRequest.Origin.AUTHORED, ImmutableList.of(), null, 30, 4);
        when(credentials.cachedLogin()).thenReturn(Optional.of("me"));
        when(pullRequests.listAttentionCandidates()).thenReturn(ImmutableList.of(own));

        // The last push was 3400 seconds ago.
        assertThat(feedback(own, activity("reviewed", "reviewer-1", 600, Optional.of("COMMENTED"))))
                .contains(new AgendaSnapshot.Feedback("reviewer-1", NOW.minusSeconds(600), ImmutableList.of()));
        assertThat(feedback(own, activity("review_thread", "reviewer-1", 600, Optional.empty()))).isPresent();
        assertThat(feedback(own, activity("reviewed", "reviewer-1", 600, Optional.of("APPROVED")))).isEmpty();
        assertThat(feedback(own, activity("commented", "me", 600, Optional.empty()))).isEmpty();
        assertThat(feedback(own, activity("commented", "codecov[bot]", 600, Optional.empty()))).isEmpty();
        assertThat(feedback(own, activity("commented", "reviewer-1", 3600, Optional.empty()))).isEmpty();
    }

    @Test
    void wordsThatCameWhileATaskWorkedOutliveItsPushAndAFormalRequestItAnsweredDoesNot()
    {
        PullRequest own = pullRequest(31402, "me", PullRequest.Origin.AUTHORED, ImmutableList.of(), "CHANGES_REQUESTED", 30, 4);
        when(credentials.cachedLogin()).thenReturn(Optional.of("me"));
        when(pullRequests.listAttentionCandidates()).thenReturn(ImmutableList.of(own));
        PrTimelineEvent requested = new PrTimelineEvent(1L, "reviewed", "riley", NOW.minusSeconds(9000), "Split this",
                PrTimelinePayload.empty().toBuilder().state("CHANGES_REQUESTED").build(), Optional.empty());
        PrTimelineEvent during = new PrTimelineEvent(2L, "commented", "sam", NOW.minusSeconds(4000), "This breaks too", Optional.empty());
        // The task was asked 7200 seconds ago and pushed 3400 seconds ago.
        when(words.lastPush(any(), any(), any())).thenReturn(Optional.of(new OwnWords.Run(NOW.minusSeconds(7200), Optional.of(NOW.minusSeconds(3300)))));

        when(details.find(own.id())).thenReturn(Optional.of(detail(ImmutableList.of(requested, during))));
        AgendaSnapshot.Mine waits = reader().waiting().mine().getFirst();
        assertThat(waits.feedback()).contains(new AgendaSnapshot.Feedback("sam", during.timestamp(), ImmutableList.of()));
        assertThat(waits.review().answered()).isFalse();

        when(details.find(own.id())).thenReturn(Optional.of(detail(ImmutableList.of(requested))));
        AgendaSnapshot.Mine answered = reader().waiting().mine().getFirst();
        assertThat(answered.feedback()).isEmpty();
        assertThat(answered.review().answered()).isTrue();
    }

    private Optional<AgendaSnapshot.Feedback> feedback(PullRequest own, PrActivitySummary latest)
    {
        when(pullRequests.findCachedLatestActivities(any())).thenReturn(ImmutableMap.of(own.id(), latest));
        return reader().read(LocalDate.parse("2026-10-16"), SINCE, ImmutableList.of(), AgendaCalendar.of("off")).mine().getFirst().feedback();
    }

    private static PrActivitySummary activity(String event, String actor, long secondsAgo, Optional<String> state)
    {
        return new PrActivitySummary(event, Optional.of(actor), NOW.minusSeconds(secondsAgo), state, Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(),
                OptionalInt.empty());
    }

    @Test
    void pagesCarryShortFactsAndNeverTheTextBehindThem()
            throws Exception
    {
        PullRequest mine = pullRequest(31402, "me", PullRequest.Origin.AUTHORED, ImmutableList.of(), "CHANGES_REQUESTED", 30, 4);
        PullRequest asked = pullRequest(31377, "marlo-t", PullRequest.Origin.REVIEW_REQUESTED, ImmutableList.of("me"), null, 120, 14);
        PullRequest unrelated = pullRequest(31111, "someone", PullRequest.Origin.OTHER, ImmutableList.of(), null, 5, 5);
        when(credentials.cachedLogin()).thenReturn(Optional.of("me"));
        when(pullRequests.listAttentionCandidates()).thenReturn(ImmutableList.of(mine, asked, unrelated));
        when(pullRequests.findCachedLatestActivities(any())).thenReturn(ImmutableMap.of(mine.id(), new PrActivitySummary("commented", Optional.of("reviewer-1"),
                NOW.minusSeconds(3600), Optional.empty(), Optional.empty(), Optional.empty(), Optional.of(LONG_COMMENT), Optional.empty(), OptionalInt.empty())));
        when(details.find(mine.id())).thenReturn(Optional.of(detail(ImmutableList.of(
                new PrTimelineEvent(1L, "commented", "reviewer-1", NOW.minusSeconds(3600), LONG_COMMENT, Optional.empty()),
                new PrTimelineEvent(2L, "commented", "codecov[bot]", NOW.minusSeconds(3500), "SECRET-BOT-REPORT", Optional.empty()),
                new PrTimelineEvent(3L, "committed", "me", NOW.minusSeconds(3400), "SECRET-COMMIT-MESSAGE", Optional.empty())))));

        AgendaSnapshot snapshot = reader().read(LocalDate.parse("2026-10-16"), SINCE, ImmutableList.of(), AgendaCalendar.of("off"));
        AgendaPages tool = new AgendaPages(snapshot, mapper);
        StringBuilder everything = new StringBuilder();
        for (String kind : ImmutableList.of("overview", "changes", "mine", "tasks", "asks", "epics", "history")) {
            everything.append(tool.call(mapper.readTree("{\"kind\":\"" + kind + "\"}")));
        }

        assertThat(everything.toString()).doesNotContain("SECRET-DESCRIPTION", "SECRET-BOT-REPORT", "SECRET-COMMIT-MESSAGE", "SECRET-TAIL", "pr:owner/repository#31111");
        JsonNode change = mapper.readTree(tool.call(mapper.readTree("{\"kind\":\"changes\"}"))).path("entries").path(0);
        assertThat(change.path("ref").asText()).isEqualTo("pr:owner/repository#31402");
        assertThat(ImmutableSet.copyOf(change.path("facts").elements()).stream().map(JsonNode::asText)).containsExactly("1 new reply", "1 new commit");
        assertThat(change.path("last").path("by").asText()).isEqualTo("reviewer-1");
        assertThat(change.path("last").path("text").asText()).startsWith("Please split the retry policy").hasSize(160).endsWith("…");
        JsonNode ask = mapper.readTree(tool.call(mapper.readTree("{\"kind\":\"asks\"}"))).path("entries").path(0);
        assertThat(ask.path("why").asText()).isEqualTo("review_requested");
        assertThat(ask.path("lines").asInt()).isEqualTo(134);
        JsonNode own = mapper.readTree(tool.call(mapper.readTree("{\"kind\":\"mine\"}"))).path("entries").path(0);
        assertThat(own.path("review").path("decision").asText()).isEqualTo("changes_requested");
        assertThat(snapshot.overview().counts().mine()).isEqualTo(1);
    }

    @Test
    void readsTheChecksCommitsAndActivityOfOnlyThePullRequestsThatInvolveTheUser()
    {
        PullRequest mine = pullRequest(31402, "me", PullRequest.Origin.AUTHORED, ImmutableList.of(), null, 30, 4);
        PullRequest unrelated = pullRequest(31111, "someone", PullRequest.Origin.OTHER, ImmutableList.of(), null, 5, 5);
        when(credentials.cachedLogin()).thenReturn(Optional.of("me"));
        when(pullRequests.listAttentionCandidates()).thenReturn(ImmutableList.of(mine, unrelated));
        when(pullRequests.attentionRoutes(ImmutableList.of(mine))).thenReturn(ImmutableMap.of(mine.id(), PullRequestRoute.of("workspace", null)));

        AgendaReader.Waiting waiting = reader().waiting();

        assertThat(waiting.refs().get("pr:owner/repository#31402").workspaceId()).contains("workspace");
        verify(pullRequests).findMentioned(ImmutableList.of(mine, unrelated));
        verify(pullRequests).findStoredCommitsSinceReview(ImmutableList.of(mine));
        verify(pullRequests).findCachedFailingChecks(ImmutableList.of(mine));
        verify(pullRequests).findCachedLatestActivities(ImmutableList.of(mine));
    }

    @Test
    void readsWhosePullRequestItIsByTheLoginAndWhetherItsMergeIsBlocked()
    {
        // GitHub's search finds a pull request Copilot opened for the user among theirs; the login says whose it is, as the pull request list does.
        PullRequest copilot = pullRequest(31500, "copilot-swe-agent", PullRequest.Origin.AUTHORED, ImmutableList.of(), "APPROVED", 5, 5);
        PullRequest blocked = pullRequest(31402, "me", PullRequest.Origin.AUTHORED, ImmutableList.of(), "APPROVED", 30, 4, "blocked");
        when(credentials.cachedLogin()).thenReturn(Optional.of("me"));
        when(pullRequests.listAttentionCandidates()).thenReturn(ImmutableList.of(copilot, blocked));

        AgendaSnapshot snapshot = reader().read(LocalDate.parse("2026-10-16"), SINCE, ImmutableList.of(), AgendaCalendar.of("off"));

        assertThat(snapshot.mine()).extracting(AgendaSnapshot.Mine::ref).containsExactly("pr:owner/repository#31402");
        // Approved is not ready to merge while GitHub blocks the merge.
        assertThat(snapshot.mine().getFirst().mergeBlocked()).isTrue();
    }

    @Test
    void theUsersOwnStepIsDatedByItsChecksUntilAnApprovalMakesItAMerge()
    {
        Instant updated = NOW.minusSeconds(3400);
        Instant checked = NOW.minusSeconds(7200);
        when(credentials.cachedLogin()).thenReturn(Optional.of("me"));

        // A comment or a label since the checks came to their result leaves the step where it was, on an approved pull request too.
        when(pullRequests.findCiStatusTimes(ImmutableSet.of(31402L))).thenReturn(ImmutableMap.of(31402L, checked));
        assertThat(since(null, PullRequestDetail.CiStatus.FAILING)).contains(checked);
        assertThat(since("APPROVED", PullRequestDetail.CiStatus.FAILING)).contains(checked);
        assertThat(since(null, PullRequestDetail.CiStatus.PASSING)).contains(checked);
        // The approval that made it ready to merge came after its checks passed.
        assertThat(since("APPROVED", PullRequestDetail.CiStatus.PASSING)).contains(updated);

        // Until this app has seen the checks change, the last push dates it.
        when(pullRequests.findCiStatusTimes(ImmutableSet.of(31402L))).thenReturn(ImmutableMap.of());
        assertThat(since(null, PullRequestDetail.CiStatus.FAILING)).contains(updated);
    }

    private Optional<Instant> since(String decision, PullRequestDetail.CiStatus checks)
    {
        when(pullRequests.listAttentionCandidates()).thenReturn(ImmutableList.of(
                pullRequest(31402, "me", PullRequest.Origin.AUTHORED, ImmutableList.of(), decision, 30, 4, "clean", checks)));
        return reader().waiting().mine().getFirst().since();
    }

    @Test
    void readsWhetherTheUsersPullRequestWaitsInTheMergeQueue()
    {
        PullRequest queued = pullRequest(31402, "me", PullRequest.Origin.AUTHORED, ImmutableList.of(), "APPROVED", 30, 4);
        when(credentials.cachedLogin()).thenReturn(Optional.of("me"));
        when(pullRequests.listAttentionCandidates()).thenReturn(ImmutableList.of(queued));
        when(details.findStates(ImmutableSet.of(queued.id()))).thenReturn(ImmutableMap.of(queued.id(), new PrStateSummary("open", false, true)));

        assertThat(reader().waiting().mine()).extracting(AgendaSnapshot.Mine::queued).containsExactly(true);
    }

    @Test
    void leavesSnoozedPullRequestsOutUntilTheSnoozeEnds()
    {
        PullRequest asked = pullRequest(31377, "marlo-t", PullRequest.Origin.REVIEW_REQUESTED, ImmutableList.of("me"), null, 120, 14);
        PullRequest snoozed = pullRequest(31378, "marlo-t", PullRequest.Origin.REVIEW_REQUESTED, ImmutableList.of("me"), null, 10, 1);
        when(credentials.cachedLogin()).thenReturn(Optional.of("me"));
        when(pullRequests.listAttentionCandidates()).thenReturn(ImmutableList.of(asked, snoozed));
        when(marks.snoozedKeys()).thenReturn(ImmutableSet.of("pr:31378"));

        AgendaSnapshot snapshot = reader().read(LocalDate.parse("2026-10-16"), SINCE, ImmutableList.of(), AgendaCalendar.of("off"));

        assertThat(snapshot.asks()).extracting(AgendaSnapshot.Ask::ref).containsExactly("pr:owner/repository#31377");
        assertThat(snapshot.refs()).doesNotContainKey("pr:owner/repository#31378");
    }

    @Test
    void readsCirclesWithoutAskingGitHubWhoTheUserIs()
    {
        // The assistant reads this inside a turn; on a cold cache, naming the account would be a request to GitHub.
        reader().read(LocalDate.parse("2026-10-16"), SINCE, ImmutableList.of(), AgendaCalendar.of("off"));

        verify(credentials, never()).resolveGitHubCredential();
    }

    @Test
    void leavesFindingsOutForTasksTheReviewToolsAreClosedTo()
    {
        // A completed task keeps its finished notice; reading its findings through the closed tools would only fail on every refresh.
        when(notices.current()).thenReturn(ImmutableList.of(new AppNotice("finished:turn", AppNotice.Kind.TURN_FINISHED, "00000000-0000-0000-0000-000000000001", "workspace",
                Optional.empty(), Optional.empty(), "Finished task", Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), "The response is ready.",
                "owner/repository", "lane", Optional.empty(), NOW, Optional.empty())));

        AgendaSnapshot snapshot = reader().read(LocalDate.parse("2026-10-16"), SINCE, ImmutableList.of(), AgendaCalendar.of("off"));

        assertThat(snapshot.tasks()).singleElement().satisfies(task -> assertThat(task.findings()).isEmpty());
        verify(localReviews, never()).findingsForAgent(any());
    }

    @Test
    void anOpenIssueNobodyTookIsAFocusCandidateAndOneAssignedToTheUserIsAnAsk()
    {
        Workspace workspace = new Workspace("ws1", "owner/repository", 1L, RepoRef.of("owner", "repository"), Optional.empty(), Optional.empty(), 1L,
                RepoRef.of("owner", "repository"), Workspace.Topology.DIRECT, "main", "https://github.com/owner/repository.git", Optional.empty(), Optional.empty(),
                "/tmp/ws1", Optional.empty(), Optional.empty(), 0, NOW, NOW, HostingServer.GITHUB_COM);
        when(workspaces.findAll()).thenReturn(ImmutableList.of(workspace));
        when(hosting.viewerLogin("ws1")).thenReturn(Optional.of("me"));
        when(issueDevelopment.attentionWithoutBodies("ws1")).thenReturn(new RepositoryIssuePage(1L, workspace.monitoredRepository(), ImmutableList.of(
                issue(7, "riley", ImmutableList.of(), ImmutableList.of("storage")),
                issue(8, "riley", ImmutableList.of("me"), ImmutableList.of()),
                issue(9, "me", ImmutableList.of(), ImmutableList.of()),
                issue(10, "riley", ImmutableList.of("sam"), ImmutableList.of())), 0, 100, 4, false, Optional.empty()));

        AgendaSnapshot snapshot = reader().read(LocalDate.parse("2026-10-16"), SINCE, ImmutableList.of(), AgendaCalendar.of("off"));

        assertThat(snapshot.asks()).extracting(AgendaSnapshot.Ask::ref).containsExactly("issue:ws1:owner/repository#8");
        // Decide's queue reads the same ask, with the issue it opens.
        AgendaReader.Waiting waiting = reader().waiting();
        assertThat(waiting.asks()).extracting(AgendaSnapshot.Ask::ref, AgendaSnapshot.Ask::why).containsExactly(tuple("issue:ws1:owner/repository#8", "assigned_issue"));
        assertThat(waiting.refs().get("issue:ws1:owner/repository#8").target()).isEqualTo(AgendaTarget.issue("owner/repository", 8, "ws1"));
        // The user's own issue and one someone else took are not theirs to pick up.
        assertThat(snapshot.others()).singleElement().satisfies(other -> {
            assertThat(other.ref()).isEqualTo("issue:ws1:owner/repository#7");
            assertThat(other.target()).isEqualTo(AgendaTarget.issue("owner/repository", 7, "ws1"));
            assertThat(other.labels()).containsExactly("storage");
            assertThat(other.lines()).isEmpty();
        });
    }

    @Test
    void localEpicsOpenTheirWorkItemAndDoNotHideRemoteEpics()
    {
        Workspace workspace = mock(Workspace.class, withSettings().mockMaker(MockMakers.INLINE));
        when(workspace.issueHost()).thenReturn("github.com");
        when(workspace.id()).thenReturn("workspace");
        when(workspace.monitoredRepository()).thenReturn(RepoRef.of("org", "repo"));
        when(workspace.createdAt()).thenReturn(SINCE);
        when(workspaces.findAll()).thenReturn(ImmutableList.of(workspace));
        WorkItem parent = new WorkItem("local-parent", "workspace", "Private connector work", WorkItem.Kind.DEVELOP, "Keep context local",
                WorkItem.CompletionRule.MERGED_DELIVERY, WorkItem.State.PLANNED, 0, ImmutableList.of(), ImmutableList.of(), NOW, NOW,
                WorkItem.Priority.NORMAL, ImmutableList.of(), Optional.empty(), 0, ImmutableList.of(), Optional.empty());
        when(items.find(parent.id())).thenReturn(Optional.of(parent));
        when(epics.find("LOCAL:local-parent")).thenReturn(Optional.of(Epic.of("LOCAL:local-parent", "workspace")));
        when(markers.findEpic("github.com", 41)).thenReturn(Optional.of(new IssueEpic("github.com", 41, "org/repo", 7, true, NOW)));
        when(work.list("workspace")).thenReturn(ImmutableList.of(work("local-child", "LOCAL:local-parent"), work("issue-child", "ISSUE:github.com:41")));

        AgendaSnapshot snapshot = reader().read(LocalDate.parse("2026-10-16"), SINCE, ImmutableList.of(), AgendaCalendar.of("off"));

        assertThat(snapshot.epics()).extracting(AgendaSnapshot.EpicEntry::title).containsExactly("Private connector work", "#7");
        assertThat(snapshot.epics().getFirst().ready()).extracting(AgendaSnapshot.Ready::ref).containsExactly(AgendaRefs.work("local-child"));
        assertThat(snapshot.refs().get(AgendaRefs.epic("LOCAL:local-parent")).target()).isEqualTo(AgendaTarget.of(AgendaTarget.Kind.WORK, "workspace", parent.id()));
        assertThat(snapshot.refs().get(AgendaRefs.epic("ISSUE:github.com:41")).target()).isEqualTo(AgendaTarget.issue("org/repo", 7, "workspace"));
    }

    private AgendaReader reader()
    {
        @SuppressWarnings("unchecked")
        ObjectProvider<JiraService> jira = mock(ObjectProvider.class);
        return new AgendaReader(pullRequests, details, credentials, hosting, workspaces, notices, mock(AgentTaskStore.class),
                mock(TaskPullRequestOwnership.class), localReviews, items, work, epics,
                markers, mock(RepositoryIssueStore.class), issueDevelopment, jira, mock(JiraActivityReader.class),
                mock(TeamService.class), marks, mock(AgendaDone.class), words);
    }

    private static RepositoryIssue issue(int number, String author, List<String> assignees, List<String> labels)
    {
        return new RepositoryIssue(number, number, "Issue " + number, "", author, "", "https://github.com/owner/repository/issues/" + number, labels, assignees, 0,
                NOW.minusSeconds(86400), NOW.minusSeconds(3600L * number), Optional.empty());
    }

    private static WorkItemView work(String id, String epicId)
    {
        return new WorkItemView(id, "workspace", id, WorkItem.Kind.DEVELOP, "", WorkItem.CompletionRule.MERGED_DELIVERY,
                WorkItem.State.PLANNED, 0, ImmutableList.of(), ImmutableList.of(), NOW, NOW, WorkItem.Priority.NORMAL, ImmutableList.of(), Optional.of(epicId), 0, false,
                ImmutableList.of(), Optional.empty());
    }

    @Test
    void eachAskWaitsFromTheNewestMomentItBecameTheUsers()
    {
        Instant reviewed = NOW.minus(Duration.ofDays(10));
        PullRequest requested = asking(31377, ImmutableList.of("me"), null, NOW.minus(Duration.ofDays(3)));
        PullRequest unknown = asking(31378, ImmutableList.of("me"), null, null);
        PullRequest pushed = asking(31379, ImmutableList.of(), reviewed, NOW.minus(Duration.ofDays(20)));
        PullRequest reRequested = asking(31380, ImmutableList.of(), reviewed, NOW.minus(Duration.ofDays(2)));
        PullRequest mentioned = asking(31381, ImmutableList.of(), null, null);
        PullRequest approved = asking(31382, ImmutableList.of(), reviewed, NOW.minus(Duration.ofDays(20)), HandledAction.APPROVED);
        PrCommitLine commit = new PrCommitLine("a".repeat(40), "Retry reads", Optional.of("marlo-t"), NOW.minus(Duration.ofDays(6)));
        PrCommitLine first = new PrCommitLine("b".repeat(40), "Split the retry policy", Optional.of("marlo-t"), NOW.minus(Duration.ofDays(8)));
        when(credentials.cachedLogin()).thenReturn(Optional.of("me"));
        when(pullRequests.listAttentionCandidates()).thenReturn(ImmutableList.of(requested, unknown, pushed, reRequested, mentioned, approved));
        when(pullRequests.findStoredCommitsSinceReview(any())).thenReturn(ImmutableMap.of(pushed.id(), ImmutableList.of(commit, first), reRequested.id(), ImmutableList.of(commit),
                approved.id(), ImmutableList.of(commit)));
        when(pullRequests.findMentioned(any())).thenReturn(ImmutableSet.of(mentioned.id()));
        when(pullRequests.findCachedLatestActivities(any())).thenReturn(ImmutableMap.of(mentioned.id(), new PrActivitySummary("commented", Optional.of("reviewer-1"),
                NOW.minus(Duration.ofHours(5)), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), OptionalInt.empty())));

        Map<String, Optional<Instant>> since = reader().read(LocalDate.parse("2026-10-16"), SINCE, ImmutableList.of(), AgendaCalendar.of("off")).asks().stream()
                .collect(toImmutableMap(AgendaSnapshot.Ask::ref, AgendaSnapshot.Ask::since));
        // A request waits from the request, and with no known request time not at all, rather than from the change's last update.
        assertThat(since).containsEntry("pr:owner/repository#31377", Optional.of(NOW.minus(Duration.ofDays(3))))
                .containsEntry("pr:owner/repository#31378", Optional.empty())
                // A re-review waits from the first commit after the user's review, however often the author pushes, or from a re-request after that.
                .containsEntry("pr:owner/repository#31379", Optional.of(NOW.minus(Duration.ofDays(8))))
                .containsEntry("pr:owner/repository#31380", Optional.of(NOW.minus(Duration.ofDays(2))))
                // A mention waits from the newest activity by someone else, not from when Shifting last noticed the change.
                .containsEntry("pr:owner/repository#31381", Optional.of(NOW.minus(Duration.ofHours(5))))
                // A push after the user's approval asks nothing of them.
                .hasSize(5);
    }

    /** A pull request asking the user, last changed an hour ago, seen by Shifting a minute ago, pushed 6 days ago and opened 10 days ago. */
    private static PullRequest asking(int number, List<String> requested, Instant reviewedAt, Instant reviewRequestedAt)
    {
        return asking(number, requested, reviewedAt, reviewRequestedAt, null);
    }

    private static PullRequest asking(int number, List<String> requested, Instant reviewedAt, Instant reviewRequestedAt, HandledAction action)
    {
        return new PullRequest(number, "owner/repository", number, "PR " + number, "marlo-t", "https://github.com/owner/repository/pull/" + number, NOW.minus(Duration.ofDays(10)),
                NOW.minus(Duration.ofHours(1)), PullRequest.Origin.REVIEW_REQUESTED, ImmutableList.of(), ImmutableMap.of(), false, null, reviewedAt, action, requested,
                PullRequestDetail.CiStatus.PASSING, 10, 2, 3, "open", null, null, true, "clean", NOW.minus(Duration.ofDays(6)), "branch", null, NOW.minusSeconds(60),
                reviewRequestedAt, null);
    }

    private static PullRequest pullRequest(int number, String author, PullRequest.Origin origin, List<String> requested, String decision, int additions, int deletions)
    {
        return pullRequest(number, author, origin, requested, decision, additions, deletions, "clean");
    }

    private static PullRequest pullRequest(int number, String author, PullRequest.Origin origin, List<String> requested, String decision, int additions, int deletions,
            String mergeableState)
    {
        return pullRequest(number, author, origin, requested, decision, additions, deletions, mergeableState, PullRequestDetail.CiStatus.PASSING);
    }

    private static PullRequest pullRequest(int number, String author, PullRequest.Origin origin, List<String> requested, String decision, int additions, int deletions,
            String mergeableState, PullRequestDetail.CiStatus checks)
    {
        return new PullRequest(number, "owner/repository", number, "PR " + number, author, "https://github.com/owner/repository/pull/" + number, NOW.minusSeconds(864000),
                NOW.minusSeconds(3400), origin, ImmutableList.of(), ImmutableMap.of(), false, null, null, null, requested, checks,
                additions, deletions, 3, "open", null, null, true, mergeableState, NOW.minusSeconds(3400), "branch", null, NOW.minusSeconds(3400),
                requested.isEmpty() ? null : NOW.minusSeconds(259200), decision);
    }

    private static StoredPrDetail detail(List<PrTimelineEvent> timeline)
    {
        PrRawDetail raw = new PrRawDetail("PR 31402", "https://github.com/owner/repository/pull/31402", "open", "me", "", NOW.minusSeconds(864000), NOW, null,
                "SECRET-DESCRIPTION of the whole change", ImmutableList.of(), ImmutableMap.of(), ImmutableList.of(), null, false, true, "clean", 1, 1, 1, 0,
                ImmutableList.of(), "abc123", "head", "main");
        return new StoredPrDetail(raw, ImmutableList.of(), timeline, ImmutableList.of(), ImmutableList.of(), false);
    }
}
