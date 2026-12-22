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

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.shifting.agent.core.AgentApproval;
import io.github.shiftinglabs.shifting.agent.core.AgentApprovalService;
import io.github.shiftinglabs.shifting.agent.core.AgentConflictException;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskDefaults;
import io.github.shiftinglabs.shifting.agent.core.AgentTurn;
import io.github.shiftinglabs.shifting.agent.core.AgentTurnService;
import io.github.shiftinglabs.shifting.agent.core.ApprovalDecision;
import io.github.shiftinglabs.shifting.agent.core.ApprovalId;
import io.github.shiftinglabs.shifting.agent.core.ApprovalRequest;
import io.github.shiftinglabs.shifting.agent.core.RepositoryIdentity;
import io.github.shiftinglabs.shifting.agent.core.ResolveApprovalCommand;
import io.github.shiftinglabs.shifting.agent.core.StartAgentTurnCommand;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TurnId;
import io.github.shiftinglabs.shifting.agent.core.TurnState;
import io.github.shiftinglabs.shifting.agent.core.store.AgentApprovalStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.agent.spi.AgentCapabilities;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.AgentPermissionPolicy;
import io.github.shiftinglabs.shifting.agent.spi.AgentProviderStatus;
import io.github.shiftinglabs.shifting.agent.spi.AgentProviderUnavailableException;
import io.github.shiftinglabs.shifting.agent.spi.ProviderApprovalRequest;
import io.github.shiftinglabs.shifting.app.agenda.AgendaRefs;
import io.github.shiftinglabs.shifting.app.agenda.AgendaService;
import io.github.shiftinglabs.shifting.app.agenda.ItemTaskStarter;
import io.github.shiftinglabs.shifting.app.agenda.QueueFixes;
import io.github.shiftinglabs.shifting.app.assistant.AssistantFindings;
import io.github.shiftinglabs.shifting.app.assistant.AssistantService;
import io.github.shiftinglabs.shifting.app.calendar.ReminderService;
import io.github.shiftinglabs.shifting.app.companion.CompanionCommandExecutor.Outcome;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.Act;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.Card;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.CloseWork;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.Decide;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.Fix;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.GotIt;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.Hide;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.Hold;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.Home;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.Mark;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.Option;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.Pull;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.Rate;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.ReplyInThread;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.RequestReview;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.ResolveThread;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.Restart;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.Review;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.Start;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.StopTurn;
import io.github.shiftinglabs.shifting.app.companion.CompanionHomeContract.Words;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.ContinueTask;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.HomeAction;
import io.github.shiftinglabs.shifting.app.discussion.ReviewFixService;
import io.github.shiftinglabs.shifting.app.home.CardThreads;
import io.github.shiftinglabs.shifting.app.home.HomeDecisions;
import io.github.shiftinglabs.shifting.app.review.AgentReviewService;
import io.github.shiftinglabs.shifting.app.review.ReviewFindingService;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestRead;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestService;
import io.github.shiftinglabs.shifting.app.workitem.WorkItemCloser;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceException;
import io.github.shiftinglabs.shifting.core.domain.AgendaDay;
import io.github.shiftinglabs.shifting.core.domain.CompanionRequest;
import io.github.shiftinglabs.shifting.core.domain.HomeDecision;
import io.github.shiftinglabs.shifting.core.domain.PullRequestDetail;
import io.github.shiftinglabs.shifting.core.domain.Reminder;
import io.github.shiftinglabs.shifting.core.review.ReviewInvalidRequestException;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockMakers;
import org.mockito.Mockito;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

import static io.github.shiftinglabs.shifting.agent.core.AgentTaskFixtures.created;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.after;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class TestCompanionHomeActions
{
    private static final Instant NOW = Instant.ofEpochSecond(1_800_000_000);
    private static final String TASK = "11111111-1111-4111-8111-111111111111";
    private static final String TURN = "22222222-2222-4222-8222-222222222222";
    private static final String APPROVAL = "33333333-3333-4333-8333-333333333333";
    private static final String CARD = "decision:" + APPROVAL;
    private static final String MODEL_NOT_READY = "The model on the Mac isn't ready; check Settings → Models there";

    private final CompanionHomeReader home = mock(CompanionHomeReader.class);
    private final AgentApprovalStore approvals = mock(AgentApprovalStore.class);
    private final AgentApprovalService decisions = mock(AgentApprovalService.class);
    private final AgentTaskStore tasks = mock(AgentTaskStore.class);
    private final AgentTurnService turns = mock(AgentTurnService.class);
    private final AgendaService agenda = mock(AgendaService.class);
    private final PullRequestService pulls = mock(PullRequestService.class);
    private final HomeDecisions log = mock(HomeDecisions.class);
    private final CardThreads threads = mock(CardThreads.class);
    private final AssistantService assistant = mock(AssistantService.class);
    private final AgentReviewService reviews = mock(AgentReviewService.class);
    private final ReviewFindingService reviewFindings = mock(ReviewFindingService.class);
    private final AssistantFindings findings = mock(AssistantFindings.class);
    private final QueueFixes fixes = mock(QueueFixes.class);
    private final ItemTaskStarter starts = mock(ItemTaskStarter.class);
    private final ReminderService reminders = mock(ReminderService.class);
    private final WorkItemCloser closer = mock(WorkItemCloser.class);
    private final CompanionHomeActions actions = new CompanionHomeActions(home, approvals, decisions, tasks, turns, agenda, starts,
            reviews, reviewFindings, mock(ReviewFixService.class), findings, pulls, log, threads, assistant, fixes, reminders, closer, Clock.fixed(NOW, ZoneOffset.UTC));
    private final AtomicInteger authorized = new AtomicInteger();
    private final AtomicReference<ContinueTask> sent = new AtomicReference<>();
    private final Function<ContinueTask, Outcome> words = input -> {
        sent.set(input);
        return new Outcome("Follow-up accepted by the task", new CompanionRequest.Result("turn", TURN, Optional.of("workspace")), false);
    };

    @Test
    void refusesAnOptionTheCardNoLongerOffersBeforeAnythingIsAuthorized()
    {
        offers(CARD, option("allowOnce", new Decide(APPROVAL, true, false, ImmutableMap.of())));
        assertThatThrownBy(() -> run(CARD, "deny", Optional.empty())).isInstanceOf(CompanionCommandExecutor.Refused.class).hasMessage("This card has changed");
        when(home.offered("decision:gone")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> run("decision:gone", "allowOnce", Optional.empty())).hasMessage("This card has changed");
        offers("pick:pr:owner/repo#12", new Option("open", "Open", "Opened", Optional.empty(), true, Optional.empty()));
        assertThatThrownBy(() -> run("pick:pr:owner/repo#12", "open", Optional.empty())).hasMessage("That opens on the phone");
        assertThat(authorized).hasValue(0);
        verifyNoInteractions(decisions, agenda);
    }

    @Test
    void closesWorkOrSetsTheQuestionAsideAsTheWorkItemsOwnButtonsDo()
    {
        offers("close:work", new Option("close", "Move to Done", "Moved to Done", Optional.empty(), false, Optional.of(new CloseWork("workspace", "work", true))),
                new Option("later", "Not now", "Not now", Optional.empty(), false, Optional.of(new CloseWork("workspace", "work", false))));
        assertThat(run("close:work", "close", Optional.empty()).result()).isEqualTo(new CompanionRequest.Result("homeAction", "close:work", Optional.of("workspace")));
        verify(closer).close("workspace", "work");
        run("close:work", "later", Optional.empty());
        verify(closer).dismiss("workspace", "work");
        assertThat(authorized).hasValue(2);
    }

    @Test
    void marksAReminderDoneOrSnoozesItOnlyAtTheTimeItsAlertNamed()
    {
        Instant at = Instant.parse("2026-12-09T03:30:00Z");
        Reminder ringing = new Reminder("r1", "Post standup notes", "", Optional.empty(), at, 0, Reminder.Repeat.WEEKDAYS, true, true, Optional.empty(), Optional.empty());
        when(reminders.find("r1")).thenReturn(Optional.of(ringing));
        String card = "reminder:r1:" + at.toEpochMilli();

        assertThat(run(card, "snooze", Optional.empty()).message()).isEqualTo("Snoozed for 10 minutes");
        verify(reminders).snooze("r1", Optional.empty());
        assertThat(run(card, "done", Optional.empty()).message()).isEqualTo("Done");
        verify(reminders).done("r1");
        assertThat(authorized).hasValue(2);

        // Moved on to its next time by a Done on the Mac: this late tap changes nothing.
        when(reminders.find("r1")).thenReturn(Optional.of(ringing.at(at.plusSeconds(86_400))));
        assertThat(run(card, "done", Optional.empty()).message()).isEqualTo("Already done");
        when(reminders.find("r1")).thenReturn(Optional.empty());
        assertThat(run(card, "snooze", Optional.empty()).message()).isEqualTo("Already done");
        verify(reminders, Mockito.times(1)).done("r1");
        verify(reminders, Mockito.times(1)).snooze("r1", Optional.empty());

        assertThatThrownBy(() -> run(card, "dismiss", Optional.empty())).hasMessage("This card has changed");
        assertThatThrownBy(() -> run("reminder:r1", "done", Optional.empty())).hasMessage("This card has changed");
        verifyNoInteractions(home);
    }

    @Test
    void answersTheWaitingCardWithTheOfferedDecisionOrTheUsersOwnWords()
    {
        pending(ImmutableList.of(ProviderApprovalRequest.Decision.ALLOW_ONCE, ProviderApprovalRequest.Decision.ALLOW_FOR_TASK, ProviderApprovalRequest.Decision.DENY));
        offers(CARD, option("allowForTask", new Decide(APPROVAL, true, true, ImmutableMap.of())),
                option("answer", new Decide(APPROVAL, true, false, ImmutableMap.of("Which retry limit?", ""))));
        Outcome outcome = run(CARD, "allowForTask", Optional.empty());
        assertThat(outcome.message()).isEqualTo("Done allowForTask");
        assertThat(outcome.result()).isEqualTo(new CompanionRequest.Result("homeAction", CARD, Optional.empty()));
        ArgumentCaptor<ResolveApprovalCommand> command = ArgumentCaptor.forClass(ResolveApprovalCommand.class);
        verify(decisions).resolve(command.capture());
        assertThat(command.getValue().decision()).isEqualTo(ApprovalDecision.Decision.ALLOW);
        assertThat(command.getValue().forTask()).isTrue();
        assertThat(authorized).hasValue(1);

        run(CARD, "answer", Optional.of("Keep 3, as plugin/cache does"));
        verify(decisions, Mockito.times(2)).resolve(command.capture());
        assertThat(command.getValue().answers()).containsExactlyEntriesOf(ImmutableMap.of("Which retry limit?", "Keep 3, as plugin/cache does"));
        assertThatThrownBy(() -> run(CARD, "answer", Optional.empty())).hasMessage("Write it first");
        assertThatThrownBy(() -> run(CARD, "allowForTask", Optional.of("words"))).hasMessage("That option takes no words");
    }

    @Test
    void refusesADecisionThatExpiredOrIsNotOffered()
    {
        pending(ImmutableList.of(ProviderApprovalRequest.Decision.ALLOW_ONCE, ProviderApprovalRequest.Decision.DENY));
        offers(CARD, option("allowForTask", new Decide(APPROVAL, true, true, ImmutableMap.of())));
        assertThatThrownBy(() -> run(CARD, "allowForTask", Optional.empty())).hasMessage("That answer is not offered by this decision");
        ApprovalRequest expired = new ApprovalRequest(ApprovalId.valueOf(APPROVAL), TaskId.valueOf(TASK), TurnId.valueOf(TURN), card(ImmutableList.of(
                ProviderApprovalRequest.Decision.DENY)), NOW.minusSeconds(600));
        when(approvals.find(ApprovalId.valueOf(APPROVAL))).thenReturn(Optional.of(AgentApproval.pending(expired)));
        offers(CARD, option("deny", new Decide(APPROVAL, false, false, ImmutableMap.of())));
        assertThatThrownBy(() -> run(CARD, "deny", Optional.empty())).hasMessage("That decision expired or was already answered");
        verifyNoInteractions(decisions);
    }

    @Test
    void sendsWordsThroughTheTasksOwnFollowUpAtItsCurrentVersion()
    {
        when(tasks.find(TaskId.valueOf(TASK))).thenReturn(Optional.of(created(TaskId.valueOf(TASK), Optional.of("workspace"), true, "Task", AgentLaneId.CODEX_CLI,
                RepositoryIdentity.valueOf("owner/repo"), Path.of("/tmp/task-worktree"), AgentTaskDefaults.forPermission(AgentPermissionPolicy.AUTO), NOW)));
        offers("notice:question:" + TURN, option("choice.0", new Words("workspace", TASK, Optional.of("Rebase now"))),
                option("answer", new Words("workspace", TASK, Optional.empty())));
        Outcome outcome = run("notice:question:" + TURN, "choice.0", Optional.empty());
        assertThat(sent.get().text()).isEqualTo("Rebase now");
        assertThat(outcome.result().kind()).isEqualTo("homeAction");
        assertThat(outcome.result().workspaceId()).contains("workspace");
        run("notice:question:" + TURN, "answer", Optional.of("Rebase after the release"));
        assertThat(sent.get().text()).isEqualTo("Rebase after the release");
        when(home.checking("notice:question:" + TURN)).thenReturn(true);
        assertThatThrownBy(() -> run("notice:question:" + TURN, "choice.0", Optional.empty())).isInstanceOf(CompanionCommandExecutor.Refused.class)
                .hasMessage("Shifting is checking what changed. Try again in a moment");
        assertThat(sent.get().text()).isEqualTo("Rebase after the release");
    }

    @Test
    void ticksAPickOffAndRefusesWhatTheMacNoLongerOffers()
    {
        String pick = "pick:issue:owner/repo#61";
        offers(pick, option("done", new Mark(ImmutableList.of("issue:owner/repo#61"), Optional.of(AgendaDay.Mark.DONE))),
                option("dismiss", new GotIt("issue:owner/repo#61", true)));
        run(pick, "done", Optional.empty());
        verify(agenda).mark("issue:owner/repo#61", Optional.of(AgendaDay.Mark.DONE));
        run(pick, "dismiss", Optional.empty());
        verify(home).seen("issue:owner/repo#61", true);
        assertThatThrownBy(() -> run(pick, "tomorrow", Optional.empty())).hasMessage("This card has changed");
    }

    /** Later on an item of the waiting queue holds it as the Mac's own Later does; Not interested is the Mac's mark. */
    @Test
    void laterHoldsAQueuedItemUntilItsChoice()
    {
        String card = "pick:pr:owner/repo#41";
        Instant after = Instant.parse("2026-11-10T07:30:00Z");
        offers(card, option("later:push", new Hold("pr:owner/repo#41", "push", Optional.empty())),
                option("later:time", new Hold("pr:owner/repo#41", "time", Optional.of(after))),
                option("less", new Mark(ImmutableList.of("pr:owner/repo#41"), Optional.of(AgendaDay.Mark.LESS))));
        run(card, "later:push", Optional.empty());
        verify(agenda).hold("pr:owner/repo#41", "push", Optional.empty(), Optional.empty());
        run(card, "later:time", Optional.empty());
        verify(agenda).hold("pr:owner/repo#41", "time", Optional.of(after), Optional.empty());
        run(card, "less", Optional.empty());
        verify(agenda).mark("pr:owner/repo#41", Optional.of(AgendaDay.Mark.LESS));
    }

    @Test
    void aPickAlreadySetAsideByTheSameOptionIsDoneWithoutDoingItAgain()
    {
        String pick = "pick:pr:owner/repo#41";
        quietHome();
        when(home.logged(pick)).thenReturn(Optional.empty());
        when(home.offered(pick)).thenReturn(Optional.empty());

        when(agenda.setAside("pr:owner/repo#41", AgendaDay.Mark.TOMORROW)).thenReturn(true);
        assertThat(run(pick, "tomorrow", Optional.empty())).isEqualTo(new Outcome("Tomorrow", new CompanionRequest.Result("homeAction", pick, Optional.empty()), false));
        assertThat(authorized).hasValue(1);
        // The opposite mark never counts, nor does any other step, nor words.
        for (String option : ImmutableList.of("less", "review", "start", "rerun")) {
            assertThatThrownBy(() -> run(pick, option, Optional.empty())).isInstanceOf(CompanionCommandExecutor.Refused.class)
                    .hasMessage("That pick is no longer on today's list");
        }
        assertThatThrownBy(() -> run(pick, "tomorrow", Optional.of("words"))).hasMessage("That pick is no longer on today's list");

        when(agenda.setAside("pr:owner/repo#41", AgendaDay.Mark.TOMORROW)).thenReturn(false);
        when(agenda.setAside("pr:owner/repo#41", AgendaDay.Mark.LESS)).thenReturn(true);
        assertThat(run(pick, "less", Optional.empty()).message()).isEqualTo("Fewer picks like this");
        assertThatThrownBy(() -> run(pick, "tomorrow", Optional.empty())).hasMessage("That pick is no longer on today's list");
        assertThat(authorized).hasValue(2);
        verify(agenda, never()).mark(any(), any());
        verify(agenda, never()).hold(any(), any(), any(), any());
        verifyNoInteractions(log);
    }

    @Test
    void aClearOnACardTheMacAlreadyPutAwayIsDoneWithoutDoingAnything()
    {
        String card = "result:" + TURN;
        when(home.logged(card)).thenReturn(Optional.empty());
        when(home.offered(card)).thenReturn(Optional.empty());

        assertThat(run(card, "dismiss", Optional.empty())).isEqualTo(new Outcome("Dismissed", new CompanionRequest.Result("homeAction", card, Optional.empty()), false));
        assertThat(authorized).hasValue(1);
        verify(home, never()).setHidden(any(), anyBoolean());
        // Any step that acts is refused, so nothing the Mac already did runs twice.
        assertThatThrownBy(() -> run(card, "retry", Optional.empty())).hasMessage("This card has changed");
        verifyNoInteractions(log);
    }

    @Test
    void aLostPairingRefusesEvenAPickAlreadySetAside()
    {
        String pick = "pick:pr:owner/repo#41";
        quietHome();
        when(home.offered(pick)).thenReturn(Optional.empty());
        when(agenda.setAside("pr:owner/repo#41", AgendaDay.Mark.TOMORROW)).thenReturn(true);
        Runnable unpaired = () -> {
            throw new CompanionCommandExecutor.Refused("This phone is no longer paired");
        };
        assertThatThrownBy(() -> actions.run(new HomeAction(pick, "tomorrow", Optional.empty(), ImmutableList.of()), "companion:key", unpaired, words))
                .isInstanceOf(CompanionCommandExecutor.Refused.class).hasMessage("This phone is no longer paired");
        verifyNoInteractions(log);
    }

    @Test
    void aPickThatBecameACardIsNeverSetAside()
    {
        // The user's own pull request, kept for tomorrow and behind its base since, asks for them in Decide.
        String pick = "pick:pr:owner/repo#41";
        when(home.offered(pick)).thenReturn(Optional.empty());
        when(agenda.setAside("pr:owner/repo#41", AgendaDay.Mark.TOMORROW)).thenReturn(true);
        Card outdated = mock(Card.class, withSettings().mockMaker(MockMakers.INLINE));
        when(outdated.id()).thenReturn("needs:Owner/Repo#41");
        Home busy = mock(Home.class, withSettings().mockMaker(MockMakers.INLINE));
        when(busy.cards()).thenReturn(ImmutableList.of(outdated));
        when(home.home()).thenReturn(busy);
        assertThatThrownBy(() -> run(pick, "tomorrow", Optional.empty())).hasMessage("That pick is no longer on today's list");

        // An ask's card has the pick's id but its own options, which are all it offers.
        offers(pick, option("reply", new Pull("comment", "workspace", "owner/repo", 41, Optional.of("Yes, cap them at three."))));
        assertThatThrownBy(() -> run(pick, "tomorrow", Optional.empty())).hasMessage("This card has changed");
        when(home.offered(pick)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> run(pick, "reply", Optional.of("Yes, cap them at three."))).hasMessage("This card has changed");
        assertThat(authorized).hasValue(0);
        verify(agenda, never()).mark(any(), any());
        verifyNoInteractions(log);
    }

    private void quietHome()
    {
        Home quiet = mock(Home.class, withSettings().mockMaker(MockMakers.INLINE));
        when(quiet.cards()).thenReturn(ImmutableList.of());
        when(home.home()).thenReturn(quiet);
    }

    @Test
    void fixSendsTheOwnPullRequestsFixToItsDevelopmentTask()
    {
        offers("pick:pr:owner/repo#41", option("startTask", new Fix("pr:owner/repo#41")));
        run("pick:pr:owner/repo#41", "startTask", Optional.empty());
        verify(fixes).fix("pr:owner/repo#41", Optional.empty(), Optional.empty());
        assertThat(authorized).hasValue(1);
    }

    @Test
    void aFixThatIsRefusedSaysWhyInTheRefusalsOwnWords()
    {
        String card = "pick:pr:owner/repo#41";
        offers(card, option("startTask", new Fix("pr:owner/repo#41")));
        // What the queue and the pull request's task refuse with, as the Mac's own window shows it.
        List<RuntimeException> refusals = ImmutableList.of(
                new IllegalArgumentException("That is not your own pull request in the queue"),
                new IllegalArgumentException("That pull request needs no fix"),
                new IllegalArgumentException("The Mac no longer watches that pull request's repository"),
                new IllegalArgumentException("This is someone else's pull request; confirm its task on the Mac first"),
                new IllegalArgumentException("The pull request's author changed; reload it on the Mac before starting its task"),
                new AgentConflictException("The pull request's base branch is unknown; reload it on the Mac"),
                new AgentConflictException("The Mac could not fetch the pull request's code"),
                new AgentConflictException("The pull request changed while its task was starting; try again"),
                new AgentConflictException("This pull request's earlier task has a different checkout; open it from Tasks on the Mac"),
                WorkspaceException.repositoryNotReady());
        for (RuntimeException refusal : refusals) {
            doThrow(refusal).when(fixes).fix("pr:owner/repo#41", Optional.empty(), Optional.empty());
            assertThatThrownBy(() -> run(card, "startTask", Optional.empty())).isInstanceOf(CompanionCommandExecutor.Refused.class).hasMessage(refusal.getMessage())
                    .hasCause(refusal);
            assertThat(refusal.getMessage()).as("fits two lines on the phone").hasSizeLessThanOrEqualTo(90);
        }
        // A provider's diagnostic is written for the Mac's settings, so the phone reads one sentence for every provider.
        doThrow(modelNotReady()).when(fixes).fix("pr:owner/repo#41", Optional.empty(), Optional.empty());
        assertThatThrownBy(() -> run(card, "startTask", Optional.empty())).isInstanceOf(CompanionCommandExecutor.Refused.class).hasMessage(MODEL_NOT_READY);
    }

    @Test
    void anUnexpectedFailureOrWordsThatDoNotFitThePhoneKeepTheGenericSentence()
    {
        String card = "pick:pr:owner/repo#41";
        offers(card, option("startTask", new Fix("pr:owner/repo#41")));
        List<RuntimeException> failures = ImmutableList.of(
                new IllegalStateException("Cannot open /Users/alex/Library/Application Support/Shifting/shifting.db"),
                new IllegalArgumentException(),
                new IllegalArgumentException("fatal: unable to access the remote\nfatal: could not read from the remote repository"),
                new IllegalArgumentException("x".repeat(101)),
                new ResponseStatusException(HttpStatus.BAD_GATEWAY));
        for (RuntimeException failure : failures) {
            doThrow(failure).when(fixes).fix("pr:owner/repo#41", Optional.empty(), Optional.empty());
            assertThatThrownBy(() -> run(card, "startTask", Optional.empty())).isInstanceOf(CompanionCommandExecutor.Refused.class)
                    .hasMessage("The fix could not start; check the pull request and the development model on the Mac").hasCause(failure);
        }
    }

    @Test
    void aReviewThatIsRefusedSaysWhy()
    {
        String card = "pick:pr:owner/repo#12";
        offers(card, option("review", new Review("workspace", "owner/repo", 12)));
        List<RuntimeException> refusals = ImmutableList.of(
                new ReviewInvalidRequestException("Pull request owner/repo#12 does not belong to this workspace"),
                WorkspaceException.repositoryNotReady());
        for (RuntimeException refusal : refusals) {
            doThrow(refusal).when(reviews).start("workspace", "owner/repo", 12, ImmutableList.of(), Optional.empty());
            assertThatThrownBy(() -> run(card, "review", Optional.empty())).isInstanceOf(CompanionCommandExecutor.Refused.class).hasMessage(refusal.getMessage());
        }
        doThrow(modelNotReady()).when(reviews).start("workspace", "owner/repo", 12, ImmutableList.of(), Optional.empty());
        assertThatThrownBy(() -> run(card, "review", Optional.empty())).isInstanceOf(CompanionCommandExecutor.Refused.class).hasMessage(MODEL_NOT_READY);
        doThrow(new IllegalStateException("The snapshot could not be read")).when(reviews).start("workspace", "owner/repo", 12, ImmutableList.of(), Optional.empty());
        assertThatThrownBy(() -> run(card, "review", Optional.empty())).hasMessage("The review could not start; check the review model on the Mac");
    }

    @Test
    void aStartThatIsRefusedSaysWhyAndAnyOtherFailureIsNotARefusal()
    {
        String pick = "pick:issue:owner/repo#61";
        offers(pick, option("startTask", new Start("issue:owner/repo#61", true)));
        doThrow(new IllegalArgumentException("That item is not on today's list")).when(agenda).start("issue:owner/repo#61");
        assertThatThrownBy(() -> run(pick, "startTask", Optional.empty())).isInstanceOf(CompanionCommandExecutor.Refused.class).hasMessage("That item is not on today's list");
        String notReady = "The development agent isn't ready; check Settings → Models on the Mac";
        doThrow(new ResponseStatusException(HttpStatus.CONFLICT, notReady)).when(agenda).start("issue:owner/repo#61");
        assertThatThrownBy(() -> run(pick, "startTask", Optional.empty())).isInstanceOf(CompanionCommandExecutor.Refused.class).hasMessage(notReady);
        doThrow(new ResponseStatusException(HttpStatus.CONFLICT)).when(agenda).start("issue:owner/repo#61");
        assertThatThrownBy(() -> run(pick, "startTask", Optional.empty())).isInstanceOf(CompanionCommandExecutor.Refused.class)
                .hasMessage("The task could not start; check the pick and the development model on the Mac");
        // Anything else may have happened after the task began, so it is never reported as refused.
        doThrow(new IllegalStateException("The worktree could not be prepared")).when(agenda).start("issue:owner/repo#61");
        assertThatThrownBy(() -> run(pick, "startTask", Optional.empty())).isNotInstanceOf(CompanionCommandExecutor.Refused.class);

        // An item outside today's list starts through its own first message; no ready model starts nothing.
        String queued = "queue:issue:owner/repo#62";
        offers(queued, option("startTask", new Start("issue:owner/repo#62", false)));
        assertThatThrownBy(() -> run(queued, "startTask", Optional.empty())).isInstanceOf(CompanionCommandExecutor.Refused.class)
                .hasMessage("The development model on the Mac isn't ready");
        String notLoaded = "That issue is not loaded; refresh its repository's issues on the Mac";
        when(starts.item("issue:owner/repo#62")).thenThrow(new IllegalArgumentException(notLoaded));
        assertThatThrownBy(() -> run(queued, "startTask", Optional.empty())).isInstanceOf(CompanionCommandExecutor.Refused.class).hasMessage(notLoaded);
    }

    @Test
    void asksGoToTheThreadAboutTheCardsItemAndTheReviewerAndPostSendsOnlyTheChosenFindings()
    {
        offers("result:" + TURN, option("ask", new CompanionHomeContract.Ask("pr:owner/repo#58", ImmutableList.of("finished:" + TURN), Optional.of("pr:owner/repo#58"))),
                option("finding.ask:F-1", new CompanionHomeContract.AskFinding("review", "finding-1", 2)),
                option("finding.resolve:F-1", new CompanionHomeContract.ResolveFinding("review", "finding-1", 4, true)),
                option("postFindings", new CompanionHomeContract.Findings("review", ImmutableList.of("F-1", "F-2", "F-3"), false)));
        when(threads.open("pr:owner/repo#58")).thenReturn("4f6c2f0e-6f1d-4b8e-9d3a-1c2b3d4e5f60");
        assertThatThrownBy(() -> run("result:" + TURN, "ask", Optional.empty())).hasMessage("Write it first");
        Outcome asked = run("result:" + TURN, "ask", Optional.of("Why only the recent ones?"));
        assertThat(asked.result().kind()).isEqualTo("assistantMessage");
        assertThat(asked.result().id()).isEqualTo("4f6c2f0e-6f1d-4b8e-9d3a-1c2b3d4e5f60");
        verify(assistant).send(eq("4f6c2f0e-6f1d-4b8e-9d3a-1c2b3d4e5f60"), eq("Why only the recent ones?"), eq(ImmutableList.of("finished:" + TURN)),
                eq(Optional.of("pr:owner/repo#58")), eq("companion:key"), any());

        run("result:" + TURN, "finding.ask:F-1", Optional.of("Is 20 s the timeout everywhere?"));
        verify(reviewFindings).ask("review", Optional.of("finding-1"), 2, "Is 20 s the timeout everywhere?", "companion:key");
        run("result:" + TURN, "finding.resolve:F-1", Optional.empty());
        verify(reviewFindings).resolveFinding("review", "finding-1", 4, "");
        verify(log, never()).record(any());

        run("result:" + TURN, "postFindings", Optional.empty(), ImmutableList.of("F-3", "F-1", "F-9"));
        verify(findings).post(AgendaRefs.review("review"), ImmutableList.of("F-1", "F-3"));
    }

    @Test
    void ratesTheDayAndLogsEachDecisionButTheRating()
    {
        offers("day:2026-11-10", option("worth.up", new Rate(Optional.of(true))));
        run("day:2026-11-10", "worth.up", Optional.empty());
        verify(agenda).rate(Optional.of(true));
        verify(log, never()).record(any());

        offers("pick:issue:owner/repo#61", option("tomorrow", new Mark(ImmutableList.of("issue:owner/repo#61"), Optional.of(AgendaDay.Mark.TOMORROW))));
        when(home.logged("pick:issue:owner/repo#61")).thenReturn(Optional.of(new CompanionHomeReader.Logged("Manifest reads time out", "owner/repo#61",
                ImmutableList.of("Start", "tomorrow", "Less like this"))));
        run("pick:issue:owner/repo#61", "tomorrow", Optional.empty());
        ArgumentCaptor<HomeDecision> logged = ArgumentCaptor.forClass(HomeDecision.class);
        verify(log).record(logged.capture());
        assertThat(logged.getValue().source()).isEqualTo(HomeDecision.Source.PHONE);
        assertThat(logged.getValue().option()).contains("tomorrow");
        assertThat(logged.getValue().tone()).isEqualTo("neutral");
        assertThat(logged.getValue().chosen()).contains(1);
        assertThat(logged.getValue().outcome()).isEqualTo("Done tomorrow");
    }

    @Test
    void dismissKeepsACardOffHomeAndStopEndsOnlyTheRunningTurn()
    {
        offers("notice:stuck:1", option("dismiss", new Hide("notice:stuck:1", true)), option("stop", new StopTurn(TASK, TURN)));
        run("notice:stuck:1", "dismiss", Optional.empty());
        verify(home).setHidden("notice:stuck:1", true);
        AgentTurn turn = mock(AgentTurn.class, withSettings().mockMaker(MockMakers.INLINE));
        when(turn.taskId()).thenReturn(TaskId.valueOf(TASK));
        when(turn.id()).thenReturn(TurnId.valueOf(TURN));
        when(turn.state()).thenReturn(TurnState.COMPLETED);
        when(turns.get(TurnId.valueOf(TURN))).thenReturn(turn);
        assertThatThrownBy(() -> run("notice:stuck:1", "stop", Optional.empty())).hasMessage("That turn is no longer running");
        when(turn.state()).thenReturn(TurnState.RUNNING);
        when(turns.cancelActive(TurnId.valueOf(TURN))).thenReturn(Optional.of(turn));
        run("notice:stuck:1", "stop", Optional.empty());
        verify(turns).cancelActive(TurnId.valueOf(TURN));
        verify(turns, never()).cancel(any());
    }

    @Test
    void aStuckTurnThatEndsBeforeTheStopIsRefusedAndNeverGoesOn()
    {
        offers("notice:stuck:1", option("stop", new StopTurn(TASK, TURN)), option("restart", new Restart(TASK, TURN, "Continue where you left off.")));
        when(home.logged("notice:stuck:1")).thenReturn(Optional.of(new CompanionHomeReader.Logged("No output for 22 min", "owner/repo#41", ImmutableList.of("Restart", "Stop"))));
        when(tasks.find(TaskId.valueOf(TASK))).thenReturn(Optional.of(created(TaskId.valueOf(TASK), Optional.of("workspace"), true, "Task", AgentLaneId.CODEX_CLI,
                RepositoryIdentity.valueOf("owner/repo"), Path.of("/tmp/task-worktree"), AgentTaskDefaults.forPermission(AgentPermissionPolicy.AUTO), NOW)));
        for (String option : ImmutableList.of("stop", "restart")) {
            AgentTurn turn = mock(AgentTurn.class, withSettings().mockMaker(MockMakers.INLINE));
            when(turn.taskId()).thenReturn(TaskId.valueOf(TASK));
            when(turn.id()).thenReturn(TurnId.valueOf(TURN));
            when(turn.state()).thenReturn(TurnState.RUNNING);
            when(turns.get(TurnId.valueOf(TURN))).thenReturn(turn);
            when(turns.cancelActive(TurnId.valueOf(TURN))).thenReturn(Optional.empty());
            // It runs as the tap is checked, and has ended by the time it is stopped.
            Runnable ends = () -> {
                authorized.incrementAndGet();
                when(turn.state()).thenReturn(TurnState.COMPLETED);
            };
            assertThatThrownBy(() -> actions.run(new HomeAction("notice:stuck:1", option, Optional.empty(), ImmutableList.of()), "companion:key", ends, words))
                    .isInstanceOf(CompanionCommandExecutor.Refused.class).hasMessage("That turn is no longer running");
        }
        assertThat(authorized).hasValue(2);
        // Cancelling an ended turn would stop the turns that follow it, and a restart's words would start one more.
        verify(turns, after(1500).never()).start(any());
        verify(turns, never()).cancel(any());
        verifyNoInteractions(log);
    }

    @Test
    void restartStopsTheStuckTurnThenGoesOnAsShiftingOnceItEnded()
    {
        AgentTurn turn = mock(AgentTurn.class, withSettings().mockMaker(MockMakers.INLINE));
        when(turn.taskId()).thenReturn(TaskId.valueOf(TASK));
        when(turn.id()).thenReturn(TurnId.valueOf(TURN));
        // Running when the tap arrives, then stopped by the cancel.
        when(turn.state()).thenReturn(TurnState.RUNNING, TurnState.CANCELLED);
        when(turns.get(TurnId.valueOf(TURN))).thenReturn(turn);
        when(tasks.find(TaskId.valueOf(TASK))).thenReturn(Optional.of(created(TaskId.valueOf(TASK), Optional.of("workspace"), true, "Task", AgentLaneId.CODEX_CLI,
                RepositoryIdentity.valueOf("owner/repo"), Path.of("/tmp/task-worktree"), AgentTaskDefaults.forPermission(AgentPermissionPolicy.AUTO), NOW)));
        String words = "Continue where you left off; the last step had no output for 22 min.";
        offers("notice:stuck:1", option("restart", new Restart(TASK, TURN, words)));

        when(turns.cancelActive(TurnId.valueOf(TURN))).thenReturn(Optional.of(turn));
        assertThat(run("notice:stuck:1", "restart", Optional.empty()).message()).isEqualTo("Done restart");
        verify(turns).cancelActive(TurnId.valueOf(TURN));
        verify(turns, never()).cancel(any());
        ArgumentCaptor<StartAgentTurnCommand> follow = ArgumentCaptor.forClass(StartAgentTurnCommand.class);
        verify(turns, timeout(5000)).start(follow.capture());
        assertThat(follow.getValue().message()).isEqualTo(words);
        assertThat(follow.getValue().idempotencyKey()).isEqualTo(AgentTurn.ASSISTANT_CONTINUATION_PREFIX + TURN);
        assertThat(authorized).hasValue(1);
    }

    @Test
    void writesOnThePullRequestFromItsHeadAsReadAgain()
    {
        PullRequestRead route = mock(PullRequestRead.class, withSettings().mockMaker(MockMakers.INLINE));
        PullRequestDetail detail = mock(PullRequestDetail.class, withSettings().mockMaker(MockMakers.INLINE));
        when(detail.state()).thenReturn("open");
        when(detail.draft()).thenReturn(true);
        when(detail.headSha()).thenReturn("a".repeat(40));
        when(pulls.prepareRead("workspace", "owner/repo", 58)).thenReturn(route);
        when(pulls.refreshForAction(route)).thenReturn(detail);
        offers("result:" + TURN, option("markReady", new Pull("markReady", "workspace", "owner/repo", 58, Optional.empty())),
                option("rebase", new Pull("rebase", "workspace", "owner/repo", 58, Optional.empty())));
        run("result:" + TURN, "markReady", Optional.empty());
        verify(pulls).markReadyForReview(route);
        run("result:" + TURN, "rebase", Optional.empty());
        verify(pulls).updateBranch(route, "a".repeat(40), true);
        when(detail.draft()).thenReturn(false);
        assertThatThrownBy(() -> run("result:" + TURN, "markReady", Optional.empty())).hasMessage("It's already ready for review");
        verify(pulls, never()).markDraft(any());

        when(pulls.prepareRead("workspace", "owner/repo", 41)).thenReturn(route);
        offers("pick:pr:owner/repo#41", option("resolve:881", new ResolveThread("workspace", "owner/repo", 41, 881, true)));
        run("pick:pr:owner/repo#41", "resolve:881", Optional.empty());
        verify(pulls).setReviewThreadResolved(route, 881, true);
        offers("pick:pr:owner/repo#41", option("reply", new ReplyInThread("workspace", "owner/repo", 41, 881, Optional.of("Yes, cap them at three."))));
        run("pick:pr:owner/repo#41", "reply", Optional.of("Yes, cap them at five."));
        verify(pulls).replyToReviewComment(route, 881, "Yes, cap them at five.");

        offers("result:" + TURN, option("requestReview:riley", new RequestReview("workspace", "owner/repo", 58, "riley", true)));
        run("result:" + TURN, "requestReview:riley", Optional.empty());
        verify(pulls).updateReviewerRequest(route, "riley", true);
    }

    private Outcome run(String card, String option, Optional<String> text)
    {
        return run(card, option, text, ImmutableList.of());
    }

    private Outcome run(String card, String option, Optional<String> text, List<String> findings)
    {
        return actions.run(new HomeAction(card, option, text, findings), "companion:key", authorized::incrementAndGet, words);
    }

    private void offers(String card, Option... options)
    {
        when(home.offered(card)).thenReturn(Optional.of(ImmutableList.copyOf(options)));
    }

    private static AgentProviderUnavailableException modelNotReady()
    {
        return new AgentProviderUnavailableException(new AgentProviderStatus(AgentLaneId.CODEX_CLI, AgentProviderStatus.Readiness.TEMPORARILY_UNAVAILABLE, Optional.empty(),
                "Run codex login in a terminal, then choose Check", AgentCapabilities.none()));
    }

    private static Option option(String id, Act act)
    {
        return new Option(id, id, "Done " + id, Optional.empty(), false, Optional.of(act));
    }

    private void pending(List<ProviderApprovalRequest.Decision> offered)
    {
        ApprovalRequest request = new ApprovalRequest(ApprovalId.valueOf(APPROVAL), TaskId.valueOf(TASK), TurnId.valueOf(TURN), card(offered), NOW.minusSeconds(60));
        when(approvals.find(ApprovalId.valueOf(APPROVAL))).thenReturn(Optional.of(AgentApproval.pending(request)));
    }

    private static ProviderApprovalRequest card(List<ProviderApprovalRequest.Decision> offered)
    {
        ProviderApprovalRequest card = mock(ProviderApprovalRequest.class, withSettings().mockMaker(MockMakers.INLINE));
        when(card.availableDecisions()).thenReturn(offered);
        return card;
    }
}
