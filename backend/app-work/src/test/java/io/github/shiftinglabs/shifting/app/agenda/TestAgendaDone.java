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
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.app.agent.IssueDevelopmentService;
import io.github.shiftinglabs.shifting.app.jira.JiraService;
import io.github.shiftinglabs.shifting.core.domain.AgendaDay;
import io.github.shiftinglabs.shifting.core.domain.AgendaItem;
import io.github.shiftinglabs.shifting.core.domain.AgendaTarget;
import io.github.shiftinglabs.shifting.core.domain.EventRead;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.domain.PullRequestDetail;
import io.github.shiftinglabs.shifting.core.domain.RepoRef;
import io.github.shiftinglabs.shifting.core.domain.RepositoryIssue;
import io.github.shiftinglabs.shifting.core.domain.WorkItem;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.hosting.HostingServer;
import io.github.shiftinglabs.shifting.core.store.EpicStore;
import io.github.shiftinglabs.shifting.core.store.EventReadStore;
import io.github.shiftinglabs.shifting.core.store.HostingIdentityStore;
import io.github.shiftinglabs.shifting.core.store.PullRequestStore;
import io.github.shiftinglabs.shifting.core.store.RecentStore;
import io.github.shiftinglabs.shifting.core.store.RepositoryIssueStore;
import io.github.shiftinglabs.shifting.core.store.WorkItemStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import org.junit.jupiter.api.Test;
import org.mockito.MockMakers;
import org.springframework.beans.factory.ObjectProvider;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class TestAgendaDone
{
    private static final Instant MADE = Instant.parse("2026-10-16T09:02:00Z");

    private final PullRequestStore pullRequests = mock(PullRequestStore.class);
    private final WorkItemStore workItems = mock(WorkItemStore.class);
    @SuppressWarnings("unchecked")
    private final ObjectProvider<JiraService> jira = mock(ObjectProvider.class);
    private final WorkspaceStore workspaces = mock(WorkspaceStore.class);
    private final RepositoryIssueStore issues = mock(RepositoryIssueStore.class);
    private final IssueDevelopmentService issueDevelopment = mock(IssueDevelopmentService.class);
    private final AgentTaskStore tasks = mock(AgentTaskStore.class);
    private final PickSettingsService picks = mock(PickSettingsService.class);
    private final EventReadStore reads = mock(EventReadStore.class);
    private final OwnWords words = mock(OwnWords.class);
    private final AgendaDone done = new AgendaDone(pullRequests, workItems, mock(EpicStore.class), mock(RecentStore.class), jira, workspaces, mock(HostingIdentityStore.class),
            issues, issueDevelopment, tasks, picks, reads, words, Clock.fixed(MADE.plusSeconds(3600), ZoneOffset.UTC));

    {
        when(picks.get()).thenReturn(PickSettings.DEFAULT);
    }

    @Test
    void anAskThatAsksNothingIsAnFyiAndGotItHoldsUntilANewerEventIsRead()
    {
        AgendaItem mention = new AgendaItem("pr:owner/repository#5", AgendaItem.Reason.ASKED, AgendaItem.Action.REPLY, "Cache snapshot reads", "riley mentioned you",
                Optional.of(MADE), Optional.of("ws1"), AgendaTarget.pull(1, "owner/repository", 5, Optional.of("ws1")), Optional.empty(), Optional.empty(), Optional.empty(),
                Optional.empty(), Optional.empty(), Optional.empty());
        AgendaDay day = day(mention, ImmutableMap.of());
        when(reads.find(any())).thenReturn(ImmutableMap.of(mention.ref(), read(mention.ref(), false, MADE.plusSeconds(60))));
        assertThat(done.status(day, mention)).satisfies(status -> {
            assertThat(status.state()).isEqualTo(AgendaDone.Status.State.FYI);
            assertThat(status.text()).contains("riley thanked you for the review.");
            assertThat(status.open()).isFalse();
        });

        when(reads.find(any())).thenReturn(ImmutableMap.of(mention.ref(), read(mention.ref(), true, MADE.plusSeconds(60))));
        assertThat(done.status(day, mention).state()).isEqualTo(AgendaDone.Status.State.OPEN);

        when(picks.get()).thenReturn(new PickSettings(ImmutableList.of(), ImmutableList.of(), true, ImmutableList.of(), Optional.empty(),
                ImmutableList.of(new PickSettings.Seen(mention.ref(), MADE.plusSeconds(120))), ImmutableList.of(), ImmutableList.of()));
        assertThat(done.statuses(day).get(mention.ref())).satisfies(status -> {
            assertThat(status.state()).isEqualTo(AgendaDone.Status.State.SEEN);
            assertThat(status.at()).contains(MADE.plusSeconds(120));
        });

        // Something newer, read after the Got it, opens it again.
        when(reads.find(any())).thenReturn(ImmutableMap.of(mention.ref(), read(mention.ref(), true, MADE.plusSeconds(300))));
        assertThat(done.status(day, mention).state()).isEqualTo(AgendaDone.Status.State.OPEN);
    }

    private static EventRead read(String ref, boolean needsYou, Instant newest)
    {
        return new EventRead(ref, newest, newest.plusSeconds(30), needsYou, needsYou ? "riley asks whether deletes need the retry too." : "riley thanked you for the review.",
                needsYou ? "It asks you directly." : "Only thanks; nothing is asked of you.", ImmutableList.of(), 1, Optional.empty());
    }

    @Test
    void theUsersOwnMarkWins()
    {
        stored(pullRequest(1, null, null, null, PullRequestDetail.CiStatus.FAILING).build());
        AgendaItem fix = pull(1, AgendaItem.Action.RERUN);

        assertThat(status(day(fix, ImmutableMap.of(fix.ref(), AgendaDay.Mark.DONE)), fix)).satisfies(status -> {
            assertThat(status.state()).isEqualTo(AgendaDone.Status.State.DONE);
            assertThat(status.byYou()).isTrue();
        });
        assertThat(status(day(fix, ImmutableMap.of(fix.ref(), AgendaDay.Mark.TOMORROW)), fix).state()).isEqualTo(AgendaDone.Status.State.TOMORROW);
        assertThat(status(day(fix, ImmutableMap.of(fix.ref(), AgendaDay.Mark.LESS)), fix).state()).isEqualTo(AgendaDone.Status.State.LESS);
        assertThat(status(day(fix, ImmutableMap.of()), fix).state()).isEqualTo(AgendaDone.Status.State.OPEN);
    }

    @Test
    void storedFactsCloseWhatTheyAnswer()
    {
        Instant later = MADE.plusSeconds(600);
        stored(pullRequest(2, null, later, null, PullRequestDetail.CiStatus.PASSING).build());
        AgendaItem merge = pull(2, AgendaItem.Action.MERGE);
        assertThat(status(day(merge, ImmutableMap.of()), merge).text()).contains("Merged");

        stored(pullRequest(3, later, null, later, PullRequestDetail.CiStatus.PASSING).build());
        AgendaItem review = pull(3, AgendaItem.Action.REVIEW);
        assertThat(status(day(review, ImmutableMap.of()), review)).satisfies(status -> {
            assertThat(status.text()).contains("Review submitted");
            assertThat(status.at()).contains(later);
            assertThat(status.byYou()).isFalse();
        });

        // A review submitted before the list was made does not answer it.
        stored(pullRequest(4, MADE.minusSeconds(60), null, null, PullRequestDetail.CiStatus.PASSING).build());
        AgendaItem stale = pull(4, AgendaItem.Action.REVIEW);
        assertThat(status(day(stale, ImmutableMap.of()), stale).state()).isEqualTo(AgendaDone.Status.State.OPEN);

        WorkItem started = new WorkItem("w22", "ws1", "Expose snapshot id", WorkItem.Kind.DEVELOP, "", WorkItem.CompletionRule.MERGED_DELIVERY,
                WorkItem.State.WORKING, 2, ImmutableList.of(), ImmutableList.of(), MADE, later, WorkItem.Priority.NORMAL, ImmutableList.of(), Optional.of("epic"), 0,
                ImmutableList.of(), Optional.empty());
        when(workItems.find("w22")).thenReturn(Optional.of(started));
        AgendaItem start = item("work:w22", AgendaItem.Action.START, AgendaTarget.of(AgendaTarget.Kind.WORK, "ws1", "w22"));
        assertThat(status(day(start, ImmutableMap.of()), start).text()).contains("Started");
    }

    /** Started at the moment its task was made, so Finished shows the time. */
    @Test
    void anIssueReadsStartedOnceItHasATask()
    {
        Workspace repository = new Workspace("ws1", "Repository", 1, RepoRef.of("owner", "repository"), Optional.empty(), Optional.empty(), 1, RepoRef.of("owner", "repository"),
                Workspace.Topology.DIRECT, "master", "https://github.com/owner/repository.git", Optional.empty(), Optional.empty(), "/managed/repository", Optional.empty(),
                Optional.empty(), 0, MADE, MADE, HostingServer.GITHUB_COM);
        when(workspaces.findAll()).thenReturn(ImmutableList.of(repository));
        when(workspaces.findHostingRepositoryId("ws1")).thenReturn(Optional.of(1L));
        when(issues.find(any(), any(), eq(77))).thenReturn(Optional.of(new RepositoryIssue(901, 77, "Snapshot ids in $snapshots", "body", "marlo-t", "",
                "https://github.com/owner/repository/issues/77", ImmutableList.of(), ImmutableList.of(), 0, MADE, MADE, Optional.empty())));
        AgendaItem start = item("issue:owner/repository#77", AgendaItem.Action.START, AgendaTarget.issue("owner/repository", 77, "ws1"));

        when(issueDevelopment.metadata("ws1", 901)).thenReturn(new IssueDevelopmentService.Metadata("ISSUE:github.com:901", false, Optional.empty()));
        assertThat(status(day(start, ImmutableMap.of()), start).state()).isEqualTo(AgendaDone.Status.State.OPEN);
        TaskId taskId = TaskId.random();
        when(issueDevelopment.metadata("ws1", 901)).thenReturn(new IssueDevelopmentService.Metadata("ISSUE:github.com:901", false,
                Optional.of(new IssueDevelopmentService.TaskLink(taskId.toString(), "ws1"))));
        assertThat(status(day(start, ImmutableMap.of()), start)).satisfies(status -> {
            assertThat(status.text()).contains("Started");
            assertThat(status.at()).isEmpty();
        });

        AgentTask task = mock(AgentTask.class, withSettings().mockMaker(MockMakers.INLINE));
        Instant made = MADE.plusSeconds(300);
        when(task.createdAt()).thenReturn(made);
        when(tasks.find(taskId)).thenReturn(Optional.of(task));
        assertThat(status(day(start, ImmutableMap.of()), start).at()).contains(made);
    }

    /** The sync keeps only open issues, so a picked issue no longer stored was closed; a repository not linked yet settles nothing. */
    @Test
    void anIssueGoneFromTheOpenIssuesReadsClosed()
    {
        Workspace repository = new Workspace("ws1", "Repository", 1, RepoRef.of("owner", "repository"), Optional.empty(), Optional.empty(), 1, RepoRef.of("owner", "repository"),
                Workspace.Topology.DIRECT, "master", "https://github.com/owner/repository.git", Optional.empty(), Optional.empty(), "/managed/repository", Optional.empty(),
                Optional.empty(), 0, MADE, MADE, HostingServer.GITHUB_COM);
        when(workspaces.findAll()).thenReturn(ImmutableList.of(repository));
        when(issues.find(any(), any(), eq(78))).thenReturn(Optional.empty());
        AgendaItem start = item("issue:owner/repository#78", AgendaItem.Action.START, AgendaTarget.issue("owner/repository", 78, "ws1"));
        assertThat(status(day(start, ImmutableMap.of()), start).state()).isEqualTo(AgendaDone.Status.State.OPEN);

        when(workspaces.findHostingRepositoryId("ws1")).thenReturn(Optional.of(1L));
        assertThat(status(day(start, ImmutableMap.of()), start)).satisfies(status -> {
            assertThat(status.state()).isEqualTo(AgendaDone.Status.State.DONE);
            assertThat(status.text()).contains("Closed");
            assertThat(status.at()).isEmpty();
        });
    }

    @Test
    void aTasksPushAnswersOnlyWhatWasSaidBeforeTheTaskWasAsked()
    {
        PullRequest own = new PullRequest(9, "owner/repository", 9, "PR 9", "me", "https://github.com/owner/repository/pull/9", MADE.minusSeconds(86400), MADE,
                PullRequest.Origin.AUTHORED, ImmutableList.of(), ImmutableMap.of(), false, null, null, null, ImmutableList.of(), PullRequestDetail.CiStatus.PASSING, 10, 2, 0,
                "open", null, null, null, null, MADE.plusSeconds(600), "branch", null, null, null, null);
        stored(own);
        AgendaItem review = pull(9, AgendaItem.Action.REPLY);
        assertThat(done.waiting(review, PickSettings.DEFAULT, Optional.empty()).text()).contains("Pushed");

        // The review came after the task that pushed was asked, so the push never saw it.
        Instant left = review.at().orElse(Instant.EPOCH);
        when(words.lastPush(any(), any(), any())).thenReturn(Optional.of(new OwnWords.Run(left.minusSeconds(60), Optional.empty())));
        assertThat(done.waiting(review, PickSettings.DEFAULT, Optional.empty()).open()).isTrue();
        when(words.lastPush(any(), any(), any())).thenReturn(Optional.of(new OwnWords.Run(left.plusSeconds(60), Optional.empty())));
        assertThat(done.waiting(review, PickSettings.DEFAULT, Optional.empty()).open()).isFalse();
    }

    @Test
    void gotItHoldsUntilTheItemIsNewAgain()
    {
        Instant seen = MADE.plusSeconds(120);
        Instant before = MADE.plusSeconds(60);
        Instant later = MADE.plusSeconds(300);
        // A review asked for again shows before anything has read the request, and no words change a check, a conflict or a draft.
        ImmutableMap.of(AgendaItem.Action.REVIEW, AgendaItem.Reason.ASKED, AgendaItem.Action.RE_REVIEW, AgendaItem.Reason.ASKED,
                AgendaItem.Action.RERUN, AgendaItem.Reason.UNFINISHED, AgendaItem.Action.OPEN, AgendaItem.Reason.UNFINISHED,
                AgendaItem.Action.MARK_READY, AgendaItem.Reason.UNFINISHED).forEach((action, reason) -> {
                    assertThat(returns(reason, action, later, seen, before)).as("a new %s", action).isTrue();
                    assertThat(returns(reason, action, before, seen, later)).as("%s after a comment", action).isFalse();
                });
        // The time of a mention, an assigned issue or a merge is the last change there, such as a label, so each waits for words.
        ImmutableMap.of(AgendaItem.Action.REPLY, AgendaItem.Reason.ASKED, AgendaItem.Action.START, AgendaItem.Reason.ASKED,
                AgendaItem.Action.MERGE, AgendaItem.Reason.UNFINISHED).forEach((action, reason) -> {
                    assertThat(returns(reason, action, later, seen, before)).as("%s after a label", action).isFalse();
                    assertThat(returns(reason, action, before, seen, later)).as("%s after a comment", action).isTrue();
                });
    }

    /**
     * Whether an item that came at {@code at} is back in the queue after a Got it at {@code seen}, with newest words from {@code said}; those
     * from before the Got it asked nothing, which says nothing about a later request.
     */
    private boolean returns(AgendaItem.Reason reason, AgendaItem.Action action, Instant at, Instant seen, Instant said)
    {
        AgendaItem item = new AgendaItem("pr:owner/repository#5", reason, action, "Cache snapshot reads", "", Optional.of(at), Optional.of("ws1"),
                AgendaTarget.pull(1, "owner/repository", 5, Optional.of("ws1")), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(),
                Optional.empty());
        PickSettings settings = new PickSettings(ImmutableList.of(), ImmutableList.of(), true, ImmutableList.of(), Optional.empty(),
                ImmutableList.of(new PickSettings.Seen(item.ref(), seen)), ImmutableList.of(), ImmutableList.of());
        return done.waiting(item, settings, Optional.of(read(item.ref(), said.isAfter(seen), said))).open();
    }

    private AgendaDone.Status status(AgendaDay day, AgendaItem item)
    {
        Map<String, AgendaDone.Status> statuses = done.statuses(day);
        assertThat(statuses).containsKey(item.ref());
        return done.status(day, item);
    }

    private void stored(PullRequest pr)
    {
        when(pullRequests.findIdByRepoAndNumber(anyString(), eq(pr.number()))).thenReturn(Optional.of(pr.id()));
        when(pullRequests.findById(pr.id())).thenReturn(Optional.of(pr));
    }

    private static PullRequestBuilder pullRequest(int number, Instant reviewedAt, Instant mergedAt, Instant headPushedAt, PullRequestDetail.CiStatus ci)
    {
        return new PullRequestBuilder(number, reviewedAt, mergedAt, headPushedAt, ci);
    }

    private record PullRequestBuilder(int number, Instant reviewedAt, Instant mergedAt, Instant headPushedAt, PullRequestDetail.CiStatus ci)
    {
        PullRequest build()
        {
            return new PullRequest(number, "owner/repository", number, "PR " + number, "marlo-t", "https://github.com/owner/repository/pull/" + number, MADE.minusSeconds(86400),
                    MADE.minusSeconds(60), PullRequest.Origin.REVIEW_REQUESTED, ImmutableList.of(), ImmutableMap.of(), false, null, reviewedAt, null, ImmutableList.of(),
                    ci, 10, 2, 0, mergedAt == null ? "open" : "merged", mergedAt, mergedAt, null, null, headPushedAt, "branch", null, null, null, null);
        }
    }

    private static AgendaItem pull(int number, AgendaItem.Action action)
    {
        return item("pr:owner/repository#" + number, action, AgendaTarget.pull(1, "owner/repository", number, Optional.of("ws1")));
    }

    private static AgendaItem item(String ref, AgendaItem.Action action, AgendaTarget target)
    {
        return new AgendaItem(ref, AgendaItem.Reason.UNFINISHED, action, "Item " + ref, "", Optional.empty(), Optional.of("ws1"), target, Optional.empty(), Optional.empty(),
                Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty());
    }

    private static AgendaDay day(AgendaItem item, Map<String, AgendaDay.Mark> marks)
    {
        return new AgendaDay(LocalDate.parse("2026-10-16"), MADE, MADE.minusSeconds(86400), MADE, ImmutableSet.of(), ImmutableList.of(item), marks, Optional.empty(),
                Optional.empty(), Optional.empty());
    }
}
