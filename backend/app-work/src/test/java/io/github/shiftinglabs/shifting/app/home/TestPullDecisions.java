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
package io.github.shiftinglabs.shifting.app.home;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTurn;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTurnStore;
import io.github.shiftinglabs.shifting.app.agenda.AgendaService;
import io.github.shiftinglabs.shifting.app.agenda.AgendaView;
import io.github.shiftinglabs.shifting.app.agent.RunningTask;
import io.github.shiftinglabs.shifting.app.agent.RunningTaskReader;
import io.github.shiftinglabs.shifting.app.home.PullDecisions.Kind;
import io.github.shiftinglabs.shifting.app.home.PullDecisions.PullDecision;
import io.github.shiftinglabs.shifting.app.home.PullDecisions.Request;
import io.github.shiftinglabs.shifting.app.notices.AppNotice;
import io.github.shiftinglabs.shifting.app.notices.HomeNotices;
import io.github.shiftinglabs.shifting.app.notices.ResultDigest;
import io.github.shiftinglabs.shifting.app.notices.ResultDigestService;
import io.github.shiftinglabs.shifting.app.workspace.TaskPullRequestOwnership;
import io.github.shiftinglabs.shifting.core.domain.AgendaTarget;
import io.github.shiftinglabs.shifting.core.domain.AssistantReport;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.review.AgentReviewStore;
import io.github.shiftinglabs.shifting.core.review.ReviewRun;
import io.github.shiftinglabs.shifting.core.review.ReviewRunOverview;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockMakers;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class TestPullDecisions
{
    private static final Instant NOW = Instant.parse("2026-12-19T18:00:00Z");
    private static final String DEV = "11111111-1111-4111-8111-111111111111";
    private static final String REVIEWER = "22222222-2222-4222-8222-222222222222";
    private static final String REF = "pr:owner/repo#41";
    private static final String OWN = "wait:" + REF;

    private final AgendaService agenda = mock(AgendaService.class);
    private final HomeNotices notices = mock(HomeNotices.class);
    private final RunningTaskReader running = mock(RunningTaskReader.class);
    private final ResultDigestService digests = mock(ResultDigestService.class);
    private final AgentTaskStore tasks = mock(AgentTaskStore.class);
    private final AgentTurnStore turns = mock(AgentTurnStore.class);
    private final TaskPullRequestOwnership ownership = mock(TaskPullRequestOwnership.class);
    private final AgentReviewStore reviews = mock(AgentReviewStore.class);
    private final PullDecisions decisions = new PullDecisions(agenda, notices, running, digests, tasks, turns, ownership, reviews);

    @BeforeEach
    void theUsersOwnPullRequestHasATask()
    {
        AgentTask task = mock(AgentTask.class, withSettings().mockMaker(MockMakers.INLINE));
        PullRequest pull = mock(PullRequest.class, withSettings().mockMaker(MockMakers.INLINE));
        when(pull.repo()).thenReturn("Owner/Repo");
        when(pull.number()).thenReturn(41);
        when(tasks.find(TaskId.valueOf(DEV))).thenReturn(Optional.of(task));
        when(ownership.linkedPullRequest(task)).thenReturn(Optional.of(pull));
        when(digests.digest(any())).thenReturn(digest(ImmutableList.of()));
    }

    @Test
    void theNewestRequestLeadsAndStandsForTheOlderOnes()
    {
        assertThat(merged(false, ask("review", 9, true), ask("stopped", 1, false))).isEqualTo("stopped covers review");
        assertThat(merged(false, ask("stopped", 9, false), ask("review", 1, true))).isEqualTo("review covers stopped");
        // Where the pull request stands never takes the place of someone's request, however new it is.
        assertThat(merged(false, ask("review", 9, true), of("checks", Kind.STATE, 1, false), of("news", Kind.NEWS, 0, false))).isEqualTo("review covers checks, news");
        assertThat(merged(false, of("checks", Kind.STATE, 1, true))).isEqualTo("checks");
        assertThat(merged(false, of("news", Kind.NEWS, 5, false), of("later", Kind.NEWS, 1, false))).isEqualTo("later covers news");
        assertThat(merged(false)).isEqualTo("nothing");
    }

    @Test
    void whatAnAgentCannotGoOnWithoutAlwaysLeadsTheSoonestDeadlineFirst()
    {
        Request soon = new Request("soon", Kind.BLOCKED, NOW.minusSeconds(60), Optional.of(NOW.plusSeconds(60)), false);
        Request later = new Request("later", Kind.BLOCKED, NOW.minusSeconds(600), Optional.of(NOW.plusSeconds(600)), false);
        assertThat(merged(false, ask("review", 0, true), later, soon)).isEqualTo("soon then review, later");
        assertThat(merged(true, ask("review", 0, true), of("stuck", Kind.BLOCKED, 9, false))).isEqualTo("stuck then review");
    }

    @Test
    void whileAnAgentWorksOnlyAQuestionToTheUserShows()
    {
        assertThat(merged(true, ask("review", 9, true), of("checks", Kind.STATE, 1, false))).isEqualTo("nothing then review, checks");
        assertThat(merged(true, of("mention", Kind.PERSON, 9, true), ask("findings", 1, false))).isEqualTo("mention then findings");
        assertThat(merged(true, of("question", Kind.QUESTION, 9, false), ask("review", 1, true))).isEqualTo("question then review");
    }

    @Test
    void aRequestItsAnswerCannotSettleWaitsItsTurn()
    {
        // The fix of a review carries the task's open question along; another agent's result cannot.
        assertThat(merged(false, of("question", Kind.QUESTION, 9, false), ask("review", 1, true))).isEqualTo("review covers question");
        assertThat(merged(false, of("question", Kind.QUESTION, 9, false), ask("stopped", 1, false))).isEqualTo("stopped then question");
        // A reply answers the person, not the findings; a submitted review answers both.
        assertThat(merged(false, ask("findings", 9, false), of("mention", Kind.PERSON, 1, true))).isEqualTo("mention then findings");
        assertThat(merged(false, of("mention", Kind.PERSON, 9, true), ask("findings", 1, false))).isEqualTo("findings covers mention");
        // The user's private findings on their own change wait behind what people said, so no push can bury a review nobody read.
        assertThat(merged(false, ask("review", 9, true), of("findings", Kind.FINDINGS, 1, false))).isEqualTo("review then findings");
    }

    @Test
    void aStoppedTaskLeadsForTheReviewItWasFixing()
    {
        asked(DEV, NOW.minusSeconds(900));
        AppNotice stopped = notice("failed:turn", AppNotice.Kind.FAILURE, DEV, NOW.minusSeconds(60));

        PullDecision decision = decide(view(own("reply", NOW.minusSeconds(32000))), ImmutableList.of(stopped), ImmutableList.of());

        assertThat(decision.pull()).isEqualTo("owner/repo#41");
        assertThat(decision.lead()).contains("failed:turn");
        assertThat(decision.covered()).containsExactly(OWN);
        assertThat(decision.fixing()).contains("riley’s review");
        // It was asked to fix the review already, so a retry says nothing more.
        assertThat(decision.also()).isEmpty();
        assertThat(decision.covers()).isEmpty();
    }

    @Test
    void aRetryCarriesWhatCameWhileTheTaskWorked()
    {
        asked(DEV, NOW.minusSeconds(900));
        AppNotice stopped = notice("failed:turn", AppNotice.Kind.FAILURE, DEV, NOW.minusSeconds(60));

        PullDecision decision = decide(view(own("reply", NOW.minusSeconds(300), "rerun")), ImmutableList.of(stopped), ImmutableList.of());

        assertThat(decision.lead()).contains("failed:turn");
        assertThat(decision.fixing()).isEmpty();
        assertThat(decision.covers()).containsExactly("riley’s review", "failed checks");
        assertThat(decision.also()).hasValueSatisfying(words -> assertThat(words).startsWith("Address the newest review").contains("- The checks failed on the last push."));
    }

    @Test
    void nothingShowsWhileTheTaskWorksOnThePullRequest()
    {
        PullDecision decision = decide(view(own("reply", NOW.minusSeconds(32000))), ImmutableList.of(), ImmutableList.of(task(DEV, RunningTask.Kind.TASK)));

        assertThat(decision.lead()).isEmpty();
        assertThat(decision.held()).containsExactly(OWN);
    }

    @Test
    void aNewReviewCarriesTheTasksOpenQuestionAndItsFixSaysSo()
    {
        AppNotice question = notice("question:turn", AppNotice.Kind.QUESTION, DEV, NOW.minusSeconds(9000));
        when(digests.digest(any())).thenReturn(digest(ImmutableList.of("Keep it", "Drop it")));
        AgendaView view = view(own("reply", NOW.minusSeconds(60)));

        PullDecision decision = decide(view, ImmutableList.of(question), ImmutableList.of());
        assertThat(decision.lead()).contains(OWN);
        assertThat(decision.covered()).containsExactly("question:turn");
        assertThat(decision.question()).contains(new PullDecisions.Question("Keep the old flag?", ImmutableList.of("Keep it", "Drop it")));

        when(agenda.today(Optional.empty())).thenReturn(view);
        when(notices.listed()).thenReturn(ImmutableList.of(question));
        assertThat(decisions.questionNote(REF, Optional.of("Keep it"))).contains("You asked: “Keep the old flag?” The user answers: Keep it");
        assertThat(decisions.questionNote(REF, Optional.empty())).hasValueSatisfying(words -> assertThat(words).startsWith("Your question “Keep the old flag?” is still open."));
        assertThat(decisions.questionNote("pr:owner/repo#42", Optional.empty())).isEmpty();
    }

    @Test
    void setAsideItComesBackOnlyWithSomethingNewer()
    {
        AppNotice stopped = notice("failed:turn", AppNotice.Kind.FAILURE, DEV, NOW.minusSeconds(600));
        when(agenda.setAsidePulls()).thenReturn(ImmutableList.of(new AgendaService.AsidePull(Optional.empty(), "owner/repo", 41, NOW.minusSeconds(300))));

        assertThat(decide(view(), ImmutableList.of(stopped), ImmutableList.of())).satisfies(decision -> {
            assertThat(decision.lead()).isEmpty();
            assertThat(decision.held()).containsExactly("failed:turn");
        });
        assertThat(decide(view(own("reply", NOW.minusSeconds(60))), ImmutableList.of(stopped), ImmutableList.of())).satisfies(decision -> {
            assertThat(decision.lead()).contains(OWN);
            assertThat(decision.held()).containsExactly("failed:turn");
        });
    }

    @Test
    void aReviewReadBeforeItWasSetAsideWaitsWithItHoweverLateItEnds()
    {
        Instant ended = NOW.minusSeconds(60);
        AppNotice found = new AppNotice("finished:turn", AppNotice.Kind.TURN_FINISHED, REVIEWER, "ws1", Optional.empty(), Optional.of("review"), "Task",
                Optional.of("owner/repo#41"), Optional.empty(), Optional.empty(), Optional.empty(), "Three findings", "owner/repo", "codex",
                Optional.empty(), ended, Optional.empty());
        when(agenda.setAsidePulls()).thenReturn(ImmutableList.of(new AgendaService.AsidePull(Optional.empty(), "owner/repo", 41, NOW.minusSeconds(300))));

        when(reviews.summarizeRuns(ImmutableSet.of("review"))).thenReturn(ImmutableMap.of("review", read(NOW.minusSeconds(600), ended)));
        assertThat(decide(view(), ImmutableList.of(found), ImmutableList.of())).satisfies(decision -> {
            assertThat(decision.lead()).isEmpty();
            assertThat(decision.held()).containsExactly("finished:turn");
        });

        // One started since is news.
        when(reviews.summarizeRuns(ImmutableSet.of("review"))).thenReturn(ImmutableMap.of("review", read(NOW.minusSeconds(200), ended)));
        assertThat(decide(view(), ImmutableList.of(found), ImmutableList.of()).lead()).contains("finished:turn");
    }

    @Test
    void oneDismissClearsWhatTheCardStoodFor()
    {
        AppNotice stopped = notice("failed:turn", AppNotice.Kind.FAILURE, DEV, NOW.minusSeconds(60));
        AgendaView view = view(own("reply", NOW.minusSeconds(32000)));
        when(agenda.today(Optional.empty())).thenReturn(view);
        when(notices.listed()).thenReturn(ImmutableList.of(stopped));

        decisions.dismissRest(OWN, OWN);
        verify(agenda, never()).gotIt(any());
        verify(notices, never()).clear(any(), any());
        decisions.dismissRest("failed:turn", "notice:failed:turn");
        verify(agenda).gotIt(REF);
    }

    @Test
    void clearingAnItemClearsTheCardItShowsButNeverWhatAnAgentWaitsOn()
    {
        AppNotice finished = notice("finished:turn", AppNotice.Kind.TURN_FINISHED, DEV, NOW.minusSeconds(60));
        AppNotice approval = notice("approval:1", AppNotice.Kind.APPROVAL, DEV, NOW);
        AgendaView view = view(own("reply", NOW.minusSeconds(32000)));
        when(agenda.today(Optional.empty())).thenReturn(view);
        when(notices.listed()).thenReturn(ImmutableList.of());
        decisions.clear("pr:owner/repo#7");
        verify(agenda, never()).gotIt(any());
        decisions.clear(REF);
        verify(agenda).gotIt(REF);

        // The pull request's card is now its task's result, which goes by either name.
        AgendaView none = view();
        when(agenda.today(Optional.empty())).thenReturn(none);
        when(notices.listed()).thenReturn(ImmutableList.of(finished));
        decisions.clear("pr:Owner/Repo#41");
        verify(notices).clear("finished:turn", Optional.empty());
        decisions.clear("task:" + DEV);
        verify(notices, times(2)).clear("finished:turn", Optional.empty());

        when(notices.listed()).thenReturn(ImmutableList.of(approval));
        decisions.clear(REF);
        decisions.clear("task:" + DEV);
        verify(notices, never()).clear(eq("approval:1"), any());
    }

    @Test
    void aResultStaysQuietUntilTheAgentAtWorkOnItsPullRequestIsDone()
    {
        AppNotice reviewed = notice("finished:review", AppNotice.Kind.TURN_FINISHED, REVIEWER, NOW, Optional.of("owner/repo#41"))
                .delivered(AssistantReport.Delivery.ANNOUNCE, "The turn delivered its work.");
        AppNotice approval = notice("approval:1", AppNotice.Kind.APPROVAL, DEV, NOW);
        when(running.current()).thenReturn(ImmutableList.of(task(DEV, RunningTask.Kind.TASK)));
        assertThat(decisions.quiet(ImmutableList.of(reviewed, approval))).extracting(AppNotice::delivery)
                .containsExactly(AssistantReport.Delivery.PASSIVE, approval.delivery());

        when(running.current()).thenReturn(ImmutableList.of());
        assertThat(decisions.quiet(ImmutableList.of(reviewed))).containsExactly(reviewed);
    }

    private PullDecision decide(AgendaView view, List<AppNotice> listed, List<RunningTask> work)
    {
        List<PullDecision> decided = decisions.decide(view, listed, work);
        assertThat(decided).hasSize(1);
        return decided.getFirst();
    }

    /** The merge in words: what leads, what it covers, and what comes then. */
    private static String merged(boolean working, Request... requests)
    {
        PullDecisions.Merged merged = PullDecisions.merge(ImmutableList.copyOf(requests), working);
        return merged.lead().map(Request::key).orElse("nothing")
                + (merged.covered().isEmpty() ? "" : " covers " + String.join(", ", merged.covered().stream().map(Request::key).toList()))
                + (merged.held().isEmpty() ? "" : " then " + String.join(", ", merged.held().stream().map(Request::key).toList()));
    }

    private static Request ask(String key, int minutesAgo, boolean agenda)
    {
        return of(key, Kind.ASK, minutesAgo, agenda);
    }

    private static Request of(String key, Kind kind, int minutesAgo, boolean agenda)
    {
        return new Request(key, kind, NOW.minusSeconds(60L * minutesAgo), Optional.empty(), agenda);
    }

    private void asked(String taskId, Instant at)
    {
        AgentTurn turn = mock(AgentTurn.class, withSettings().mockMaker(MockMakers.INLINE));
        when(turn.createdAt()).thenReturn(at);
        when(turn.developmentOrigin()).thenReturn(Optional.empty());
        when(turns.findLatest(any())).thenReturn(ImmutableMap.of(TaskId.valueOf(taskId), turn));
    }

    private static AppNotice notice(String id, AppNotice.Kind kind, String taskId, Instant at)
    {
        return notice(id, kind, taskId, at, Optional.empty());
    }

    private static AppNotice notice(String id, AppNotice.Kind kind, String taskId, Instant at, Optional<String> pullRequest)
    {
        return new AppNotice(id, kind, taskId, "ws1", Optional.empty(), Optional.empty(), "Task", pullRequest, Optional.empty(), Optional.empty(), Optional.empty(),
                "Keep the old flag?", "owner/repo", "codex", Optional.empty(), at, Optional.empty());
    }

    private static ReviewRunOverview read(Instant started, Instant ended)
    {
        return new ReviewRunOverview(false, ReviewRun.Scope.FULL, 1, 1, 1, 0, ReviewRun.State.ACCEPTED, started, Optional.of(ended));
    }

    private static RunningTask task(String id, RunningTask.Kind kind)
    {
        return new RunningTask(id, "ws1", "Task", "owner/repo", kind, id, RunningTask.Status.RUNNING, NOW, Optional.empty(), OptionalInt.of(41), Optional.empty(), "Codex",
                Optional.empty(), Optional.empty(), Optional.empty(), OptionalInt.empty(), Optional.empty(), Optional.empty(), Optional.empty(), false, Optional.empty(),
                Optional.empty());
    }

    private static ResultDigest digest(List<String> options)
    {
        return new ResultDigest("notice", "GitHub", Optional.empty(), Optional.empty(), Optional.empty(), options, Optional.empty(), Optional.empty());
    }

    /** The user's own pull request #41, where riley left a review. */
    private static AgendaView.Waiting own(String action, Instant at, String... also)
    {
        AgendaView.Item item = new AgendaView.Item(REF, "asked", action, "Route reads", "riley left review feedback", Optional.of(at), Optional.of("ws1"),
                AgendaTarget.pull(41, "owner/repo", 41, Optional.of("ws1")), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), "open", false,
                Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.of("riley"));
        return new AgendaView.Waiting("work", item, Optional.empty(), true, false, ImmutableList.copyOf(also));
    }

    private static AgendaView view(AgendaView.Waiting... waiting)
    {
        return new AgendaView("2026-12-19", NOW, ImmutableList.of(), Optional.empty(), Optional.empty(), Optional.empty(), ImmutableMap.of(), ImmutableMap.of(),
                ImmutableMap.of(), ImmutableList.copyOf(waiting), ImmutableList.of(), Optional.empty(), false);
    }
}
