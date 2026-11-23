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
package com.bytequay.app.companion;

import com.bytequay.agent.core.AgentApproval;
import com.bytequay.agent.core.AgentTask;
import com.bytequay.agent.core.AgentTaskDefaults;
import com.bytequay.agent.core.AgentTurn;
import com.bytequay.agent.core.ApprovalId;
import com.bytequay.agent.core.ApprovalRequest;
import com.bytequay.agent.core.RepositoryIdentity;
import com.bytequay.agent.core.TaskId;
import com.bytequay.agent.core.TurnId;
import com.bytequay.agent.core.TurnState;
import com.bytequay.agent.core.store.AgentApprovalStore;
import com.bytequay.agent.core.store.AgentTaskStore;
import com.bytequay.agent.core.store.AgentTurnStore;
import com.bytequay.agent.spi.AgentLaneId;
import com.bytequay.agent.spi.AgentPermissionPolicy;
import com.bytequay.agent.spi.ProviderApprovalRequest;
import com.bytequay.agent.spi.ProviderApprovalScope;
import com.bytequay.app.activity.AreaProfile;
import com.bytequay.app.activity.AreaProfiles;
import com.bytequay.app.agenda.AgendaRecaps;
import com.bytequay.app.agenda.AgendaService;
import com.bytequay.app.agenda.AgendaView;
import com.bytequay.app.agent.RunningTask;
import com.bytequay.app.agent.RunningTaskReader;
import com.bytequay.app.companion.CompanionHomeContract.Card;
import com.bytequay.app.companion.CompanionHomeContract.Carry;
import com.bytequay.app.companion.CompanionHomeContract.Decide;
import com.bytequay.app.companion.CompanionHomeContract.Fact;
import com.bytequay.app.companion.CompanionHomeContract.GotIt;
import com.bytequay.app.companion.CompanionHomeContract.Hide;
import com.bytequay.app.companion.CompanionHomeContract.Home;
import com.bytequay.app.companion.CompanionHomeContract.Mark;
import com.bytequay.app.companion.CompanionHomeContract.Option;
import com.bytequay.app.companion.CompanionHomeContract.Pull;
import com.bytequay.app.companion.CompanionHomeContract.RequestReview;
import com.bytequay.app.companion.CompanionHomeContract.ResolveThread;
import com.bytequay.app.companion.CompanionHomeContract.Restart;
import com.bytequay.app.companion.CompanionHomeContract.StopTurn;
import com.bytequay.app.companion.CompanionHomeContract.Words;
import com.bytequay.app.discussion.ReviewFixService;
import com.bytequay.app.notices.AppNotice;
import com.bytequay.app.notices.AppNoticeService;
import com.bytequay.app.notices.ResultDigest;
import com.bytequay.app.notices.ResultDigestService;
import com.bytequay.app.notices.TaskWatchdog;
import com.bytequay.app.service.credentials.CredentialService;
import com.bytequay.app.service.pr.PullRequestService;
import com.bytequay.core.domain.AgendaDay;
import com.bytequay.core.domain.AgendaTarget;
import com.bytequay.core.domain.AssistantReport;
import com.bytequay.core.domain.DelegatedPick;
import com.bytequay.core.domain.EventRead;
import com.bytequay.core.domain.Gain;
import com.bytequay.core.domain.HostedIssueSource;
import com.bytequay.core.domain.IssueTask;
import com.bytequay.core.domain.PrCommitLine;
import com.bytequay.core.domain.PrTimelineComment;
import com.bytequay.core.domain.PrTimelineEvent;
import com.bytequay.core.domain.PrTimelinePayload;
import com.bytequay.core.domain.PullRequest;
import com.bytequay.core.domain.PullRequestDetail;
import com.bytequay.core.domain.StoredPrDetail;
import com.bytequay.core.domain.Workspace;
import com.bytequay.core.hosting.HostingProvider;
import com.bytequay.core.hosting.HostingPullRequest;
import com.bytequay.core.store.AppSettingsStore;
import com.bytequay.core.store.DelegatedPickStore;
import com.bytequay.core.store.IssueDevelopmentStore;
import com.bytequay.core.store.PrDetailStore;
import com.bytequay.core.store.PullRequestStore;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockMakers;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.TreeMap;
import java.util.stream.IntStream;

import static com.bytequay.agent.core.AgentTaskFixtures.created;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class TestCompanionHomeReader
{
    private static final Instant NOW = LocalDate.of(2026, 11, 10).atTime(15, 0).atZone(ZoneId.systemDefault()).toInstant();
    private static final ObjectMapper MAPPER = new ObjectMapper().findAndRegisterModules();
    private static final String TASK = "11111111-1111-4111-8111-111111111111";
    private static final String TURN = "22222222-2222-4222-8222-222222222222";
    private static final String APPROVAL = "33333333-3333-4333-8333-33333333333A";

    private final AgendaService agenda = mock(AgendaService.class);
    private final AgendaRecaps recaps = mock(AgendaRecaps.class);
    private final AreaProfiles areas = mock(AreaProfiles.class);
    private final AppNoticeService notices = mock(AppNoticeService.class);
    private final ResultDigestService digests = mock(ResultDigestService.class);
    private final ReviewFixService reviewFixes = mock(ReviewFixService.class);
    private final AgentApprovalStore approvals = mock(AgentApprovalStore.class);
    private final DelegatedPickStore delegated = mock(DelegatedPickStore.class);
    private final AgentTaskStore tasks = mock(AgentTaskStore.class);
    private final AgentTurnStore turns = mock(AgentTurnStore.class);
    private final RunningTaskReader running = mock(RunningTaskReader.class);
    private final IssueDevelopmentStore issueTasks = mock(IssueDevelopmentStore.class);
    private final TaskWatchdog watchdog = mock(TaskWatchdog.class);
    private final CompanionTaskReader taskReader = mock(CompanionTaskReader.class);
    private final PullRequestService pullService = mock(PullRequestService.class);
    private final PullRequestStore pullRequests = mock(PullRequestStore.class);
    private final PrDetailStore details = mock(PrDetailStore.class);
    private final CredentialService credentials = mock(CredentialService.class);
    private final Settings settings = new Settings();
    private final CompanionHomeReader reader = new CompanionHomeReader(agenda, recaps, areas, notices, digests, reviewFixes, approvals, delegated, tasks, turns, running,
            issueTasks, watchdog, taskReader, pullService, pullRequests, details, credentials, settings, MAPPER, Clock.fixed(NOW, ZoneOffset.UTC));
    private final AgentTurn turn = mock(AgentTurn.class, withSettings().mockMaker(MockMakers.INLINE));

    @BeforeEach
    void quietMac()
    {
        String summary = "Storage reader work is close: one review left, then the manifest change can ship today for sure once riley approves the last fix tonight";
        when(areas.current()).thenReturn(new AreaProfile(Optional.of(summary), ImmutableList.of(), ImmutableMap.of()));
        when(agenda.today(Optional.empty())).thenReturn(day(ImmutableList.of(), ImmutableMap.of()));
        when(recaps.recap(any())).thenReturn(new AgendaRecaps.Recap(Optional.empty(), Optional.empty(), Optional.empty(), ImmutableMap.of()));
        when(digests.digest(any())).thenAnswer(call -> new ResultDigest("notice", "GitHub", Optional.empty(), Optional.empty(), Optional.empty(), ImmutableList.of()));
        when(tasks.find(TaskId.valueOf(TASK))).thenReturn(Optional.of(task()));
        when(turn.state()).thenReturn(TurnState.RUNNING);
        when(turn.id()).thenReturn(TurnId.valueOf(TURN));
        when(turns.find(TurnId.valueOf(TURN))).thenReturn(Optional.of(turn));
    }

    @Test
    void approvalPutsRiskyFactsFirstAndTheAssistantsPickFirst()
    {
        ProviderApprovalRequest card = card(ProviderApprovalRequest.Kind.COMMAND, "{\"command\":\"rm -rf ~/Library/Caches/sample\",\"description\":\"Rebuild the shared cache\"}",
                false, ImmutableList.of(ProviderApprovalRequest.Decision.DENY, ProviderApprovalRequest.Decision.ALLOW_ONCE, ProviderApprovalRequest.Decision.ALLOW_FOR_TASK),
                Optional.of(new ProviderApprovalScope(ProviderApprovalScope.Operation.NETWORK_ACCESS, ImmutableList.of("catalog.example.com"), Optional.empty())));
        waiting(card);
        when(delegated.find(ApprovalId.valueOf(APPROVAL).toString())).thenReturn(Optional.of(new DelegatedPick(ApprovalId.valueOf(APPROVAL).toString(), TASK,
                DelegatedPick.Kind.COMMAND, DelegatedPick.Pick.ALLOW, ImmutableMap.of(), "you asked to rebuild the cache", false, false, false, NOW)));
        when(notices.taskAlerts()).thenReturn(ImmutableList.of(notice("approval:" + ApprovalId.valueOf(APPROVAL), AppNotice.Kind.APPROVAL, Optional.of(NOW.plusSeconds(60)))));

        Card shown = reader.home().cards().getFirst();
        assertThat(shown.id()).isEqualTo("decision:" + APPROVAL.toLowerCase());
        assertThat(shown.kind()).isEqualTo("approval");
        assertThat(shown.verdict()).isEqualTo("Claude wants to rebuild the shared cache.");
        assertThat(reader.decisionVerdict(APPROVAL.toLowerCase())).contains(shown.verdict());
        assertThat(shown.command()).contains("rm -rf ~/Library/Caches/sample");
        assertThat(shown.facts()).extracting(Fact::icon).containsExactly("shield-off", "trash-2", "globe");
        assertThat(shown.facts()).extracting(Fact::tone).containsExactly("risk", "risk", "warn");
        assertThat(shown.options()).extracting(Option::id).containsExactly("allowOnce", "deny", "allowForTask");
        assertThat(shown.options().getFirst().confirm()).isPresent();
        assertThat(shown.options()).allSatisfy(option -> assertThat(option.undoable()).isFalse());
        assertThat(shown.options().get(2).act()).contains(new Decide(ApprovalId.valueOf(APPROVAL).toString(), true, true, ImmutableMap.of()));
        assertThat(shown.deadline()).contains(NOW.plusSeconds(60).toEpochMilli());
        assertThat(shown.dismiss().undoable()).isTrue();
        assertThat(reader.offered(shown.id()).orElseThrow()).extracting(Option::id).containsExactly("allowOnce", "deny", "allowForTask", "dismiss");
    }

    @Test
    void questionOffersIndexedChoicesAndTheUsersOwnWordsEvenWithoutItsNotice()
    {
        ProviderApprovalRequest card = card(ProviderApprovalRequest.Kind.TOOL, "{\"questions\":[{\"question\":\"Keep the retry limit at 3?\",\"multiSelect\":false,"
                + "\"options\":[{\"label\":\"Keep 3\",\"description\":\"matches the other plugins\"},{\"label\":\"Use 5\",\"description\":\"\"}]}]}", true,
                ImmutableList.of(ProviderApprovalRequest.Decision.ALLOW_ONCE, ProviderApprovalRequest.Decision.DENY), Optional.empty());
        when(card.requestedPermissions()).thenReturn(ImmutableList.of(ProviderApprovalRequest.QUESTION_TOOL));
        waiting(card);
        when(delegated.find(any())).thenReturn(Optional.of(new DelegatedPick(ApprovalId.valueOf(APPROVAL).toString(), TASK, DelegatedPick.Kind.QUESTION,
                DelegatedPick.Pick.ANSWER, ImmutableMap.of("Keep the retry limit at 3?", "Use 5"), "you asked for fewer flaky runs", true, false, false, NOW)));

        List<Option> offered = reader.offered("decision:" + APPROVAL.toLowerCase()).orElseThrow();
        assertThat(offered).extracting(Option::id).containsExactly("choice.1", "choice.0", "dismiss", "answer");
        assertThat(offered.getLast().act()).contains(new Decide(ApprovalId.valueOf(APPROVAL).toString(), true, false, ImmutableMap.of("Keep the retry limit at 3?", "")));
        // A decision the Mac no longer waits on is gone.
        when(turn.state()).thenReturn(TurnState.COMPLETED);
        assertThat(reader.offered("decision:" + APPROVAL.toLowerCase())).isEmpty();
    }

    @Test
    void questionAtTheEndOfATurnAnswersThroughTheTaskAndStuckTurnsOfferStop()
    {
        AppNotice asked = notice("question:" + TURN, AppNotice.Kind.QUESTION, Optional.empty())
                .withReport(report(AssistantReport.State.ANSWER_REQUIRED, ImmutableList.of("Rebase now", "Leave it")));
        AppNotice stuck = new AppNotice("stuck:" + TURN + ":1", AppNotice.Kind.STUCK, "44444444-4444-4444-8444-444444444444", "workspace", Optional.of(TURN), Optional.empty(),
                "Index rebuild", Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), "Quiet 22 min · last: Running tests", "owner/repo", "codex",
                Optional.empty(), NOW.minusSeconds(60), Optional.empty());
        when(notices.taskAlerts()).thenReturn(ImmutableList.of(asked, stuck));

        Home home = reader.home();
        Card question = home.cards().getFirst();
        assertThat(question.kind()).isEqualTo("question");
        // A task's ref already is its title.
        assertThat(question.subject().title()).isEmpty();
        assertThat(question.options()).extracting(Option::id).containsExactly("choice.0", "choice.1");
        assertThat(question.options().getFirst().act()).contains(new Words("workspace", TASK, Optional.of("Rebase now")));
        assertThat(reader.offered(question.id()).orElseThrow().getLast().act()).contains(new Words("workspace", TASK, Optional.empty()));
        Card looks = home.cards().get(1);
        assertThat(looks.kind()).isEqualTo("stuck");
        assertThat(looks.verdict()).isEqualTo("No output for 22 min; the last step was Running tests.");
        assertThat(looks.facts()).containsExactly(new Fact("clock", "no output 22 min", "warn", false));
        assertThat(looks.options()).extracting(Option::id).containsExactly("restart", "stop");
        assertThat(looks.options().getFirst().act()).contains(new Restart("44444444-4444-4444-8444-444444444444", TURN,
                "Continue where you left off; the last step had no output for 22 min."));
        assertThat(looks.options().get(1).act()).contains(new StopTurn("44444444-4444-4444-8444-444444444444", TURN));
    }

    @Test
    void stuckRowKeepsItsActionOnlyOnceItsCardIsDismissed()
    {
        AppNotice stuck = new AppNotice("stuck:" + TURN + ":1", AppNotice.Kind.STUCK, TASK, "workspace", Optional.of(TURN), Optional.empty(), "Index rebuild",
                Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), "Quiet 22 min", "owner/repo", "codex", Optional.empty(), NOW.minusSeconds(60),
                Optional.empty());
        when(notices.taskAlerts()).thenReturn(ImmutableList.of(stuck));
        when(running.current()).thenReturn(ImmutableList.of(running(TASK, NOW.minusSeconds(600)), running("55555555-5555-4555-8555-555555555555", NOW.minusSeconds(3000))));
        when(turns.findActive(TaskId.valueOf(TASK))).thenReturn(Optional.of(turn));
        when(taskReader.step(turn)).thenReturn(Optional.of("Editing StorageClient.java"));
        when(watchdog.stuck(TurnId.valueOf(TURN))).thenReturn(Optional.of(new TaskWatchdog.Stuck("Quiet 22 min", NOW.minusSeconds(60))));

        Home home = reader.home();
        assertThat(home.rows()).extracting(CompanionHomeContract.Row::taskId).containsExactly("55555555-5555-4555-8555-555555555555", TASK);
        assertThat(home.rows().getLast().step()).contains("Editing StorageClient.java");
        assertThat(home.rows().getLast().stuck()).isEmpty();

        reader.setHidden("notice:" + stuck.id(), true);
        Home dismissed = reader.home();
        assertThat(dismissed.cards()).isEmpty();
        assertThat(dismissed.rows().getLast().stuck().orElseThrow().action().orElseThrow().act()).contains(new Restart(TASK, TURN,
                "Continue where you left off; the last step had no output for 22 min."));
        assertThat(reader.offered("row:" + TASK).orElseThrow()).extracting(Option::id).containsExactly("restart");
        assertThat(dismissed.rows().getLast().stuck().orElseThrow().action().orElseThrow().label()).isEqualTo("Restart");
        assertThat(reader.undo("notice:" + stuck.id(), "dismiss")).contains(new Hide("notice:" + stuck.id(), false));
    }

    @Test
    void failedTurnsRetryAndFailingChecksAskTheTaskToFixThemOrRerun()
    {
        AppNotice failed = notice("failed:" + TURN, AppNotice.Kind.FAILURE, Optional.empty());
        AppNotice finished = new AppNotice("finished:" + TURN, AppNotice.Kind.TURN_FINISHED, "66666666-6666-4666-8666-666666666666", "workspace", Optional.of(TURN),
                Optional.empty(), "Reader", Optional.of("owner/repo#52"), Optional.empty(), Optional.empty(), Optional.empty(), "PR #52 · checks failing", "owner/repo", "codex",
                Optional.empty(), NOW, Optional.empty()).delivered(AssistantReport.Delivery.ANNOUNCE, "The turn delivered its work.");
        when(digests.digest(any())).thenAnswer(call -> new ResultDigest("notice", "GitHub", Optional.of(pull(52, false, ImmutableList.of(
                new ResultDigest.Check("ManifestReaderIT", "failing", Optional.of("https://ci.example.com/1")), new ResultDigest.Check("lint", "successful", Optional.empty())))),
                Optional.empty(), Optional.empty(), ImmutableList.of()));
        when(notices.taskAlerts()).thenReturn(ImmutableList.of(failed, finished));

        Home home = reader.home();
        Card retry = home.cards().getFirst();
        assertThat(retry.kind()).isEqualTo("failed");
        assertThat(retry.options().getFirst().act()).contains(new Words("workspace", TASK, Optional.of("Try again.")));
        Card checks = home.cards().get(1);
        assertThat(checks.id()).isEqualTo("result:" + TURN);
        assertThat(checks.kind()).isEqualTo("failed");
        assertThat(checks.verdict()).isEqualTo("Checks failed on #52: ManifestReaderIT.");
        assertThat(reader.resultVerdict(finished)).isEqualTo(checks.verdict());
        assertThat(checks.facts()).containsExactly(new Fact("circle-x", "1 check failing", "risk", false), new Fact("file-diff", "+420 −30 · 6 files", "neutral", false));
        assertThat(checks.options()).extracting(Option::id).containsExactly("fixChecks", "rerunChecks");
        assertThat(((Words) checks.options().getFirst().act().orElseThrow()).text().orElseThrow()).contains("ManifestReaderIT (https://ci.example.com/1)");
        assertThat(checks.options().get(1).act()).contains(new Pull("rerun", "workspace", "owner/repo", 52, Optional.empty()));
    }

    @Test
    void readyDraftOffersMarkReadyWhichTheMacCanTakeBack()
    {
        AppNotice finished = new AppNotice("finished:" + TURN, AppNotice.Kind.TURN_FINISHED, TASK, "workspace", Optional.of(TURN), Optional.empty(), "Reader",
                Optional.of("owner/repo#58"), Optional.empty(), Optional.empty(), Optional.empty(), "Draft PR #58 · checks passing", "owner/repo", "codex", Optional.empty(), NOW,
                Optional.empty()).delivered(AssistantReport.Delivery.ANNOUNCE, "The turn delivered its work.");
        when(digests.digest(any())).thenAnswer(call -> new ResultDigest("notice", "GitHub", Optional.of(pull(58, true, ImmutableList.of(
                new ResultDigest.Check("test", "successful", Optional.empty())))), Optional.empty(), Optional.empty(), ImmutableList.of()));
        when(notices.taskAlerts()).thenReturn(ImmutableList.of(finished));

        Home home = reader.home();
        Card delivered = home.cards().getFirst();
        assertThat(delivered.kind()).isEqualTo("delivered");
        assertThat(delivered.facts().getFirst()).isEqualTo(new Fact("circle-check", "1/1", "ok", false));
        assertThat(delivered.options().getFirst().id()).isEqualTo("markReady");
        assertThat(delivered.options().getFirst().undoable()).isTrue();
        assertThat(home.doneToday()).isEqualTo(1);

        PullRequest ready = stored(58, false, "clean");
        when(pullRequests.findIdByRepoAndNumber("owner/repo", 58)).thenReturn(Optional.of(ready.id()));
        when(pullRequests.findById(ready.id())).thenReturn(Optional.of(ready));
        assertThat(reader.undo("result:" + TURN, "markReady")).contains(new Pull("markDraft", "workspace", "owner/repo", 58, Optional.empty()));

        // The snapshot names a result by the task's latest development result, which a later summary refinement does not move.
        AgentTurn developed = mock(AgentTurn.class, withSettings().mockMaker(MockMakers.INLINE));
        when(developed.id()).thenReturn(TurnId.valueOf(APPROVAL));
        when(turns.findLatestDevelopmentResults(ImmutableSet.of(TaskId.valueOf(TASK)))).thenReturn(ImmutableMap.of(TaskId.valueOf(TASK), developed));
        assertThat(reader.home().cards().getFirst().id()).isEqualTo("result:" + APPROVAL.toLowerCase());
    }

    @Test
    void readyChangeAsksAReviewerTheMacKnowsFromStoredReviews()
    {
        AppNotice finished = new AppNotice("finished:" + TURN, AppNotice.Kind.TURN_FINISHED, TASK, "workspace", Optional.of(TURN), Optional.empty(), "Reader",
                Optional.of("owner/repo#58"), Optional.empty(), Optional.empty(), Optional.empty(), "PR #58 · checks passing", "owner/repo", "codex", Optional.empty(), NOW,
                Optional.empty()).delivered(AssistantReport.Delivery.ANNOUNCE, "The turn delivered its work.");
        when(digests.digest(any())).thenAnswer(call -> new ResultDigest("notice", "GitHub", Optional.of(pull(58, false, ImmutableList.of(
                new ResultDigest.Check("test", "successful", Optional.empty())))), Optional.empty(), Optional.empty(), ImmutableList.of()));
        when(notices.taskAlerts()).thenReturn(ImmutableList.of(finished));
        when(credentials.cachedLogin()).thenReturn(Optional.of("sample-user"));
        PullRequest ready = stored(58, false, "clean");
        when(pullRequests.findIdByRepoAndNumber("owner/repo", 58)).thenReturn(Optional.of(ready.id()));
        when(pullRequests.findById(ready.id())).thenReturn(Optional.of(ready));
        // Nobody reviewed this one yet; riley reviewed two of the user's recent merges here, sam one, and the user's own review never counts.
        when(pullRequests.findHostingIdentity(ready.id())).thenReturn(Optional.of(new HostingPullRequest(ready.id(), 70, 58)));
        when(pullRequests.findMergedRepositoryPullRequests(70, "", 20)).thenReturn(ImmutableList.of(stored(30, false, "clean"), stored(31, false, "clean"),
                stored(32, false, "clean")));
        PullRequestDetail first = reviewed("riley", "sam");
        PullRequestDetail second = reviewed("riley", "sample-user");
        PullRequestDetail before = reviewed("sam");
        when(pullService.findPullRequestDetail("owner/repo", 30)).thenReturn(Optional.of(first));
        when(pullService.findPullRequestDetail("owner/repo", 31)).thenReturn(Optional.of(second));
        when(pullService.findPullRequestDetail("owner/repo", 32)).thenReturn(Optional.empty());

        Option ask = reader.home().cards().getFirst().options().getFirst();
        assertThat(ask.id()).isEqualTo("requestReview:riley");
        assertThat(ask.label()).isEqualTo("Ask riley to review");
        assertThat(ask.undoable()).isTrue();
        assertThat(ask.act()).contains(new RequestReview("workspace", "owner/repo", 58, "riley", true));
        assertThat(reader.undo("result:" + TURN, "requestReview:riley")).contains(new RequestReview("workspace", "owner/repo", 58, "riley", false));

        // Someone who reviewed this change before comes first.
        when(pullService.findPullRequestDetail("owner/repo", 58)).thenReturn(Optional.of(before));
        assertThat(reader.home().cards().getFirst().options().getFirst().id()).isEqualTo("requestReview:sam");
    }

    private static PullRequestDetail reviewed(String... logins)
    {
        PullRequestDetail detail = mock(PullRequestDetail.class, withSettings().mockMaker(MockMakers.INLINE));
        when(detail.reviewers()).thenReturn(Arrays.stream(logins).map(login -> new PullRequestDetail.Reviewer(login, null, "COMMENTED")).collect(toImmutableList()));
        return detail;
    }

    @Test
    void reviewWithFindingsOnSomeoneElsesChangeOffersPostAndFixBySeverity()
    {
        AppNotice finished = new AppNotice("finished:" + TURN, AppNotice.Kind.TURN_FINISHED, TASK, "workspace", Optional.of(TURN), Optional.of("review"), "Review",
                Optional.of("owner/repo#52"), Optional.empty(), Optional.empty(), Optional.empty(), "3 open findings (1 high, 2 medium).", "owner/repo", "codex", Optional.empty(),
                NOW, Optional.empty()).delivered(AssistantReport.Delivery.ANNOUNCE, "The turn delivered its work.");
        List<ResultDigest.Finding> findings = IntStream.range(0, 3).mapToObj(index -> new ResultDigest.Finding("finding-" + index, "F-" + (index + 1), "Leaks a handle", "Body",
                Optional.of(index == 0 ? "high" : "medium"), Optional.of("Reader.java"), Optional.of(88), false, 1, 1, Optional.empty())).collect(toImmutableList());
        ResultDigest.Pull theirs = new ResultDigest.Pull(52, "Reader", "https://github.com/owner/repo/pull/52", "open", false, false, "riley", Optional.of("a".repeat(40)),
                Optional.of("main"), 0, 0, 0, ImmutableList.of(), ImmutableList.of(), false, false, Optional.of(true), true);
        when(digests.digest(any())).thenAnswer(call -> new ResultDigest("notice", "GitHub", Optional.of(theirs), Optional.of(new ResultDigest.Review("a".repeat(40),
                Optional.of("a".repeat(40)), 6, 6, true, ImmutableList.of(), ImmutableList.of(), ImmutableList.of(), findings, 0, Optional.of(TASK))), Optional.empty(),
                ImmutableList.of()));
        when(notices.taskAlerts()).thenReturn(ImmutableList.of(finished));

        Card delivered = reader.home().cards().getFirst();
        assertThat(delivered.kind()).isEqualTo("delivered");
        assertThat(delivered.facts()).containsExactly(new Fact("octagon-alert", "1 high", "risk", false), new Fact("triangle-alert", "2 medium", "warn", false));
        assertThat(delivered.options()).extracting(Option::id).containsExactly("postFindings", "fixFindings");
        assertThat(delivered.options().get(1).label()).isEqualTo("Fix the 3 findings");
        assertThat(delivered.options().getFirst().act()).contains(new CompanionHomeContract.Findings("review", ImmutableList.of("F-1", "F-2", "F-3"), false));
    }

    @Test
    void askWithANeedingReadIsACardAndLeavesThePicksWhileTheRestKeepTheMacsOrder()
    {
        AgendaTarget pr = AgendaTarget.pull(7, "owner/repo", 47, Optional.of("workspace"));
        AgendaView.Item ask = item("pr:owner/repo#47", "asked", "review", pr, "open", Optional.empty());
        AgendaView.Item issue = item("issue:owner/repo#61", "unfinished", "start", AgendaTarget.issue("owner/repo", 61, "workspace"), "open", Optional.empty());
        AgendaView.Item next = item("issue:owner/repo#62", "focus", "start", AgendaTarget.issue("owner/repo", 62, "workspace"), "open", Optional.of("issue:owner/repo#60"));
        AgendaView.Item done = item("issue:owner/repo#60", "focus", "start", AgendaTarget.issue("owner/repo", 60, "workspace"), "done", Optional.empty());
        AgendaView.Item fyi = item("pr:owner/repo#58", "asked", "open", AgendaTarget.pull(8, "owner/repo", 58, Optional.of("workspace")), "fyi", Optional.empty());
        EventRead read = new EventRead("pr:owner/repo#47", NOW, NOW, true, "riley asks you to review the storage retry change before Friday.",
                "You reviewed the first version.", ImmutableList.of(new EventRead.Action(EventRead.Action.Kind.REVIEW, Optional.empty())), 1);
        when(agenda.today(Optional.empty())).thenReturn(day(ImmutableList.of(ask, done, issue, next, fyi), ImmutableMap.of(ask.ref(), read)));

        Home home = reader.home();
        Card review = home.cards().getFirst();
        assertThat(review.id()).isEqualTo("pick:pr:owner/repo#47");
        assertThat(review.kind()).isEqualTo("review");
        // The wait shows once, on line 1, not again as a fact.
        assertThat(review.facts()).extracting(Fact::text).noneMatch(text -> text.startsWith("waiting"));
        assertThat(review.options()).extracting(Option::id).containsExactly("review", "tomorrow");
        assertThat(review.options().getLast().act()).contains(new Mark(ImmutableList.of(ask.ref()), Optional.of(AgendaDay.Mark.TOMORROW)));
        assertThat(review.dismiss().act()).contains(new GotIt(ask.ref(), true));
        assertThat(home.focus().orElseThrow().id()).isEqualTo("pick:" + issue.ref());
        assertThat(home.focus().orElseThrow().button().id()).isEqualTo("start");
        assertThat(home.focus().orElseThrow().icon()).isEqualTo("play");
        assertThat(home.picks()).singleElement().satisfies(pick -> {
            assertThat(pick.id()).isEqualTo("pick:" + next.ref());
            assertThat(pick.upNext()).isTrue();
            assertThat(pick.kind()).isEqualTo("Issue");
        });
        assertThat(reader.offered("pick:" + next.ref()).orElseThrow()).extracting(Option::id).containsExactly("done", "dismiss");
        assertThat(home.picksDone()).isEqualTo(1);
        assertThat(home.picksTotal()).isEqualTo(4);
        assertThat(home.lines()).singleElement().satisfies(line -> assertThat(line.kind()).isEqualTo("fyi"));
        assertThat(home.summary()).contains("Storage reader work is close: one review left, then the manifest change can ship today for sure once riley approves");
    }

    @Test
    void reviewAskNamesItsTitleAndWhatCouldChangeTheReviewButNeverOffersOpen()
    {
        AgendaTarget target = AgendaTarget.pull(47, "owner/repo", 47, Optional.of("workspace"));
        AgendaView.Item reReview = item("pr:owner/repo#47", "asked", "re_review", target, "open", Optional.empty());
        AgendaView.Item issue = item("issue:owner/repo#61", "asked", "open", AgendaTarget.issue("owner/repo", 61, "workspace"), "open", Optional.empty());
        List<EventRead.Action> actions = ImmutableList.of(new EventRead.Action(EventRead.Action.Kind.OPEN, Optional.empty()),
                new EventRead.Action(EventRead.Action.Kind.REVIEW, Optional.empty()));
        Map<String, EventRead> reads = ImmutableMap.of(reReview.ref(), new EventRead(reReview.ref(), NOW, NOW, true, "riley pushed fixes for your review.",
                "You asked for these changes.", actions, 1), issue.ref(), new EventRead(issue.ref(), NOW, NOW, true, "sam mentions you on the timeout report.",
                "It names your change.", ImmutableList.of(new EventRead.Action(EventRead.Action.Kind.OPEN, Optional.empty())), 1));
        when(agenda.today(Optional.empty())).thenReturn(day(ImmutableList.of(reReview, issue), reads));
        when(credentials.cachedLogin()).thenReturn(Optional.of("sample-user"));
        PullRequest pr = stored(47, false, "clean", 4210, 3980);
        when(pullRequests.findIdByRepoAndNumber("owner/repo", 47)).thenReturn(Optional.of(pr.id()));
        when(pullRequests.findById(pr.id())).thenReturn(Optional.of(pr));
        PrCommitLine commit = new PrCommitLine("a".repeat(40), "Retry reads", Optional.of("riley"), NOW);
        when(pullService.findCachedCommitsSinceReview(ImmutableList.of(pr))).thenReturn(ImmutableMap.of(pr.id(), ImmutableList.of(commit, commit)));
        // The user's own verdict never counts.
        PullRequestDetail detail = detail(ImmutableList.of(check("failing"), check("successful")), 41, ImmutableMap.of("riley", "CHANGES_REQUESTED", "sam", "APPROVED",
                "sample-user", "APPROVED"));
        when(pullService.findPullRequestDetail("owner/repo", 47)).thenReturn(Optional.of(detail));

        Home home = reader.home();
        Card review = home.cards().getFirst();
        // A re-review has its own kind, so the phone badges it Re-review.
        assertThat(review.kind()).isEqualTo("rereview");
        assertThat(review.subject().title()).contains("Reader");
        assertThat(review.options()).extracting(Option::id).containsExactly("review", "tomorrow");
        assertThat(review.options()).allSatisfy(option -> assertThat(option.opens()).isFalse());
        assertThat(review.facts()).containsExactly(new Fact("git-commit-horizontal", "2 commits since your review", "neutral", false),
                new Fact("circle-x", "1 check failing", "risk", false), new Fact("git-pull-request-closed", "changes requested", "warn", false));
        Card mention = home.cards().get(1);
        assertThat(mention.kind()).isEqualTo("mention");
        assertThat(mention.subject().title()).contains("Manifest reads time out");
        assertThat(mention.options()).extracting(Option::id).containsExactly("tomorrow");

        // A first review has no commits to count; passing checks count, others' approvals count without the user's own changes requested.
        when(agenda.today(Optional.empty())).thenReturn(day(ImmutableList.of(item("pr:owner/repo#47", "asked", "review", target, "open", Optional.empty())), reads));
        PullRequestDetail passing = detail(ImmutableList.of(check("successful"), check("skipped")), 41, ImmutableMap.of("sam", "APPROVED", "sample-user",
                "CHANGES_REQUESTED"));
        when(pullService.findPullRequestDetail("owner/repo", 47)).thenReturn(Optional.of(passing));
        assertThat(reader.home().cards().getFirst().facts()).containsExactly(new Fact("circle-check", "2/2", "ok", false), new Fact("user-check", "1 approved", "neutral", false),
                new Fact("file-diff", "+4,210 −3,980 · 41 files", "neutral", false));

        // Running checks, no verdicts and no stored file count leave the size alone.
        PullRequestDetail running = detail(ImmutableList.of(check("successful"), check(null)), 0, ImmutableMap.of());
        when(pullService.findPullRequestDetail("owner/repo", 47)).thenReturn(Optional.of(running));
        assertThat(reader.home().cards().getFirst().facts()).containsExactly(new Fact("file-diff", "+4,210 −3,980", "neutral", false));
    }

    @Test
    void reviewAskLeavesWhileItsAgentReviewRunsAndOnceOneStartedAfterItCompletes()
    {
        AgendaTarget target = AgendaTarget.pull(47, "owner/repo", 47, Optional.of("workspace"));
        AgendaView.Item reReview = item("pr:owner/repo#47", "asked", "re_review", target, "open", Optional.empty());
        AgendaView.Item next = item("issue:owner/repo#61", "focus", "start", AgendaTarget.issue("owner/repo", 61, "workspace"), "open", Optional.empty());
        EventRead read = new EventRead(reReview.ref(), NOW.minusSeconds(3600), NOW, true, "riley pushed fixes for your review.", "You asked for these changes.",
                ImmutableList.of(new EventRead.Action(EventRead.Action.Kind.REVIEW, Optional.empty())), 1);
        when(agenda.today(Optional.empty())).thenReturn(day(ImmutableList.of(reReview, next), ImmutableMap.of(reReview.ref(), read)));
        assertThat(reader.home().cards()).extracting(Card::id).containsExactly("pick:" + reReview.ref());

        // Running, waiting on the user or blocked, the review shows instead; the ask is neither a card nor a pick, and offers nothing.
        for (RunningTask.Status status : ImmutableList.of(RunningTask.Status.RUNNING, RunningTask.Status.WAITING, RunningTask.Status.BLOCKED)) {
            when(running.current()).thenReturn(ImmutableList.of(review(status, NOW.minusSeconds(600))));
            Home home = reader.home();
            assertThat(home.cards()).isEmpty();
            assertThat(home.focus().orElseThrow().id()).isEqualTo("pick:" + next.ref());
            assertThat(home.picks()).isEmpty();
            assertThat(reader.offered("pick:" + reReview.ref())).isEmpty();
        }
        assertThat(reader.home().rows()).isEmpty();
        when(running.current()).thenReturn(ImmutableList.of(review(RunningTask.Status.RUNNING, NOW.minusSeconds(600))));
        assertThat(reader.home().rows()).singleElement().satisfies(row -> assertThat(row.title()).isEqualTo("Review owner/repo#47"));

        // A completed review that started after the ask's newest activity answered it; one from before, or one that failed, did not.
        when(running.current()).thenReturn(ImmutableList.of(review(RunningTask.Status.COMPLETED, NOW.minusSeconds(600))));
        assertThat(reader.home().cards()).isEmpty();
        when(running.current()).thenReturn(ImmutableList.of(review(RunningTask.Status.COMPLETED, NOW.minusSeconds(7200))));
        assertThat(reader.home().cards()).extracting(Card::id).containsExactly("pick:" + reReview.ref());
        when(running.current()).thenReturn(ImmutableList.of(review(RunningTask.Status.FAILED, NOW.minusSeconds(600))));
        assertThat(reader.home().cards()).extracting(Card::id).containsExactly("pick:" + reReview.ref());
    }

    @Test
    void askWaitsFromWhenItBecameTheUsersAndShowsNoWaitWhenThatIsNotKnown()
    {
        AgendaTarget target = AgendaTarget.pull(47, "owner/repo", 47, Optional.of("workspace"));
        AgendaView.Item timed = item("pr:owner/repo#47", "asked", "review", target, "open", Optional.empty());
        EventRead read = new EventRead(timed.ref(), NOW, NOW, true, "riley asks you to review the storage retry change.", "You own the reader.",
                ImmutableList.of(new EventRead.Action(EventRead.Action.Kind.REVIEW, Optional.empty())), 1);
        when(agenda.today(Optional.empty())).thenReturn(day(ImmutableList.of(timed), ImmutableMap.of(timed.ref(), read)));
        assertThat(reader.home().cards().getFirst().since()).contains(timed.at().orElseThrow().toEpochMilli());

        AgendaView.Item untimed = new AgendaView.Item(timed.ref(), "asked", "review", "Manifest reads time out", "riley asked for your review", Optional.empty(),
                Optional.of("workspace"), target, Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), "open", true, Optional.empty(), Optional.empty(),
                Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty());
        when(agenda.today(Optional.empty())).thenReturn(day(ImmutableList.of(untimed), ImmutableMap.of(untimed.ref(), read)));
        assertThat(reader.home().cards().getFirst().since()).isEmpty();
    }

    @Test
    void issueAskLeavesWhileATaskStartedFromItRuns()
    {
        AgendaTarget target = AgendaTarget.issue("owner/repo", 61, "workspace");
        AgendaView.Item assigned = item("issue:owner/repo#61", "asked", "start", target, "open", Optional.empty());
        EventRead read = new EventRead(assigned.ref(), NOW.minusSeconds(3600), NOW, true, "The report asks for a retry budget on manifest reads.", "It is assigned to you.",
                ImmutableList.of(new EventRead.Action(EventRead.Action.Kind.START_TASK, Optional.empty())), 1);
        when(agenda.today(Optional.empty())).thenReturn(day(ImmutableList.of(assigned), ImmutableMap.of(assigned.ref(), read)));
        when(running.current()).thenReturn(ImmutableList.of(running(TASK, NOW.minusSeconds(600))));
        assertThat(reader.home().cards()).extracting(Card::id).containsExactly("pick:" + assigned.ref());

        when(issueTasks.findByTaskId(TASK)).thenReturn(Optional.of(new IssueTask(TASK, "workspace", new HostedIssueSource("github.com", 9061, "owner/repo", 61,
                "https://github.com/owner/repo/issues/61", "Manifest reads time out", "", NOW), Optional.empty(), NOW)));
        Home home = reader.home();
        assertThat(home.cards()).isEmpty();
        assertThat(home.focus()).isEmpty();
        // A task from another issue leaves it alone.
        when(issueTasks.findByTaskId(TASK)).thenReturn(Optional.of(new IssueTask(TASK, "workspace", new HostedIssueSource("github.com", 9062, "owner/repo", 62,
                "https://github.com/owner/repo/issues/62", "Other", "", NOW), Optional.empty(), NOW)));
        assertThat(reader.home().cards()).extracting(Card::id).containsExactly("pick:" + assigned.ref());
    }

    private static PullRequestDetail.CheckRun check(String category)
    {
        return new PullRequestDetail.CheckRun(1L, "check-" + category, "completed", null, null, null, category, null, null);
    }

    private static PullRequestDetail detail(List<PullRequestDetail.CheckRun> checks, int files, Map<String, String> verdicts)
    {
        PullRequestDetail detail = mock(PullRequestDetail.class, withSettings().mockMaker(MockMakers.INLINE));
        when(detail.checkRuns()).thenReturn(checks);
        when(detail.changedFiles()).thenReturn(files);
        when(detail.reviewers()).thenReturn(verdicts.entrySet().stream().map(entry -> new PullRequestDetail.Reviewer(entry.getKey(), null, entry.getValue()))
                .collect(toImmutableList()));
        return detail;
    }

    @Test
    void replyInAnOpenReviewThreadCanResolveThatThreadAndOpenItAgain()
    {
        AgendaTarget pr = AgendaTarget.pull(7, "owner/repo", 41, Optional.of("workspace"));
        AgendaView.Item ask = item("pr:owner/repo#41", "asked", "reply", pr, "open", Optional.empty());
        Instant newest = NOW.minusSeconds(3600);
        EventRead read = new EventRead(ask.ref(), newest, NOW, true, "riley asked whether the retry limit should be configurable.", "It is a question to you.",
                ImmutableList.of(new EventRead.Action(EventRead.Action.Kind.REPLY, Optional.of("Yes, I’ll read it from storage.retry.max."))), 1);
        when(agenda.today(Optional.empty())).thenReturn(day(ImmutableList.of(ask), ImmutableMap.of(ask.ref(), read)));
        PrTimelineComment root = comment(881L, null, NOW.minusSeconds(7200));
        PrTimelineComment latest = comment(882L, 881L, newest);
        PrTimelinePayload payload = mock(PrTimelinePayload.class, withSettings().mockMaker(MockMakers.INLINE));
        when(payload.resolved()).thenReturn(false);
        when(payload.comments()).thenReturn(ImmutableList.of(root, latest));
        PrTimelineEvent thread = mock(PrTimelineEvent.class, withSettings().mockMaker(MockMakers.INLINE));
        when(thread.event()).thenReturn("review_thread");
        when(thread.payload()).thenReturn(payload);
        StoredPrDetail detail = mock(StoredPrDetail.class, withSettings().mockMaker(MockMakers.INLINE));
        when(detail.timeline()).thenReturn(ImmutableList.of(thread));
        when(details.find(7)).thenReturn(Optional.of(detail));

        Card reply = reader.home().cards().getFirst();
        assertThat(reply.kind()).isEqualTo("reply");
        assertThat(reply.draft()).contains("Yes, I’ll read it from storage.retry.max.");
        assertThat(reply.options()).extracting(Option::id).containsExactly("reply", "resolve:881", "tomorrow");
        assertThat(reply.options().get(1).undoable()).isTrue();
        assertThat(reply.options().get(1).act()).contains(new ResolveThread("workspace", "owner/repo", 41, 881, true));
        assertThat(reader.undo(reply.id(), "resolve:881")).contains(new ResolveThread("workspace", "owner/repo", 41, 881, false));
        // A thread already resolved, or a newest comment elsewhere, offers no resolve.
        when(payload.resolved()).thenReturn(true);
        assertThat(reader.home().cards().getFirst().options()).extracting(Option::id).containsExactly("reply", "tomorrow");
    }

    private static PrTimelineComment comment(Long remoteId, Long inReplyToId, Instant at)
    {
        PrTimelineComment comment = mock(PrTimelineComment.class, withSettings().mockMaker(MockMakers.INLINE));
        when(comment.remoteId()).thenReturn(remoteId);
        when(comment.inReplyToId()).thenReturn(inReplyToId);
        when(comment.timestamp()).thenReturn(at);
        return comment;
    }

    @Test
    void undoTakesBackOnlyWhatTheMacStillShowsAsDone()
    {
        AgendaTarget issue = AgendaTarget.issue("owner/repo", 61, "workspace");
        when(agenda.today(Optional.empty())).thenReturn(day(ImmutableList.of(item("issue:owner/repo#61", "focus", "start", issue, "tomorrow", Optional.empty()),
                item("issue:owner/repo#62", "focus", "start", issue, "seen", Optional.empty())), ImmutableMap.of()));
        assertThat(reader.undo("pick:issue:owner/repo#61", "tomorrow")).contains(new Mark(ImmutableList.of("issue:owner/repo#61"), Optional.empty()));
        assertThat(reader.undo("pick:issue:owner/repo#61", "done")).isEmpty();
        assertThat(reader.undo("pick:issue:owner/repo#62", "dismiss")).contains(new GotIt("issue:owner/repo#62", false));
        assertThat(reader.undo("pick:issue:owner/repo#61", "allowOnce")).isEmpty();
    }

    @Test
    void ownPullRequestBehindItsBaseOffersAnUpdateAndAConfirmedRebase()
    {
        PullRequest behind = stored(41, false, "behind");
        when(pullService.listAttentionCandidates()).thenReturn(ImmutableList.of(behind, stored(42, false, "clean")));
        when(credentials.cachedLogin()).thenReturn(Optional.of("sample-user"));
        Workspace workspace = mock(Workspace.class, withSettings().mockMaker(MockMakers.INLINE));
        when(workspace.id()).thenReturn("workspace");
        when(workspace.provider()).thenReturn(HostingProvider.GITHUB);
        when(pullService.findWorkspace(behind.id())).thenReturn(Optional.of(workspace));

        Card needs = reader.home().cards().getFirst();
        assertThat(needs.id()).isEqualTo("needs:owner/repo#41");
        assertThat(needs.kind()).isEqualTo("needs");
        assertThat(needs.options()).extracting(Option::id).containsExactly("mergeBase", "rebase");
        assertThat(needs.options().get(1).confirm().orElseThrow().button()).isEqualTo("Rebase");
        assertThat(needs.options().get(1).act()).contains(new Pull("rebase", "workspace", "owner/repo", 41, Optional.empty()));
    }

    @Test
    void recapCarriesTheOpenPicksAndLinesNameTheEffort()
    {
        AgendaView view = day(ImmutableList.of(item("issue:owner/repo#61", "focus", "start", AgendaTarget.issue("owner/repo", 61, "workspace"), "open", Optional.empty())),
                ImmutableMap.of());
        when(agenda.today(Optional.empty())).thenReturn(view);
        AgendaRecaps.Line shipped = new AgendaRecaps.Line("shipped", "Cache manifest lists", "owner/repo#36", 9, Optional.of(new Gain.Facts(400, 11, 3, 0)));
        when(recaps.recap(view)).thenReturn(new AgendaRecaps.Recap(Optional.of(new AgendaRecaps.Day("2026-11-10", Optional.empty(), ImmutableList.of(shipped),
                ImmutableList.of(), Optional.empty())), Optional.empty(), Optional.empty(), ImmutableMap.of()));
        when(recaps.finished(view)).thenReturn(ImmutableList.of(shipped));

        Home home = reader.home();
        assertThat(home.recap().orElseThrow().lines()).containsExactly(new CompanionHomeContract.RecapLine("shipped", "Shipped #36"));
        assertThat(home.recap().orElseThrow().button().label()).isEqualTo("Carry #61 to tomorrow");
        assertThat(home.recap().orElseThrow().button().act()).contains(new Carry("recap:2026-11-10", ImmutableList.of("issue:owner/repo#61"), true));
        assertThat(home.recap().orElseThrow().button().undoable()).isTrue();
        assertThat(home.lines()).singleElement().satisfies(line -> {
            assertThat(line.text()).isEqualTo("Merged owner/repo#36 · Cache manifest lists");
            assertThat(line.fact()).contains("11 days, 3 review rounds");
        });

        // Undo puts back the picks this carry set aside that are still set aside, and nothing the user marked since.
        assertThat(reader.undo("recap:2026-11-10", "carry")).isEmpty();
        reader.setCarried("recap:2026-11-10", ImmutableList.of("issue:owner/repo#61", "issue:owner/repo#62"));
        AgendaTarget issue = AgendaTarget.issue("owner/repo", 61, "workspace");
        when(agenda.today(Optional.empty())).thenReturn(day(ImmutableList.of(item("issue:owner/repo#61", "focus", "start", issue, "tomorrow", Optional.empty()),
                item("issue:owner/repo#62", "focus", "start", issue, "done", Optional.empty())), ImmutableMap.of()));
        assertThat(reader.undo("recap:2026-11-10", "carry")).contains(new Carry("recap:2026-11-10", ImmutableList.of("issue:owner/repo#61"), false));
        reader.setCarried("recap:2026-11-10", ImmutableList.of());
        assertThat(reader.undo("recap:2026-11-10", "carry")).isEmpty();
    }

    @Test
    void boundsEveryListAndTheEncodedPayload()
            throws Exception
    {
        when(notices.taskAlerts()).thenReturn(IntStream.range(0, 40).mapToObj(index -> new AppNotice("failed:" + index, AppNotice.Kind.FAILURE, TASK, "workspace",
                Optional.of(TURN), Optional.empty(), "\u0001".repeat(3000), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), "x".repeat(4000), "owner/repo",
                "codex", Optional.empty(), NOW, Optional.empty())).collect(toImmutableList()));
        when(agenda.today(Optional.empty())).thenReturn(day(IntStream.range(0, 30).mapToObj(index -> item("issue:owner/repo#" + index, "focus", "start",
                AgendaTarget.issue("owner/repo", index + 1, "workspace"), "open", Optional.empty())).collect(toImmutableList()), ImmutableMap.of()));
        Home home = reader.home();
        assertThat(home.cards()).hasSize(24);
        assertThat(home.picks()).hasSize(12);
        assertThat(home.cards()).allSatisfy(card -> assertThat(card.verdict().getBytes(StandardCharsets.UTF_8).length).isLessThanOrEqualTo(400));
        assertThat(MAPPER.writeValueAsBytes(home).length).isLessThanOrEqualTo(128 * 1024);
        assertThat(MAPPER.writeValueAsString(home)).doesNotContain("\"act\"").doesNotContain("\"answer\"");
    }

    @Test
    void requiresPairingBeforeReadingHome()
    {
        CompanionPairingService pairing = mock(CompanionPairingService.class);
        CompanionHomeReader source = mock(CompanionHomeReader.class);
        doThrow(new ResponseStatusException(HttpStatus.CONFLICT)).when(pairing).requirePaired();
        assertThatThrownBy(new CompanionAssistantController(pairing, source)::home).isInstanceOf(ResponseStatusException.class);
        verifyNoInteractions(source);
    }

    private void waiting(ProviderApprovalRequest card)
    {
        ApprovalRequest request = new ApprovalRequest(ApprovalId.valueOf(APPROVAL), TaskId.valueOf(TASK), TurnId.valueOf(TURN), card, NOW.minusSeconds(240));
        when(approvals.find(ApprovalId.valueOf(APPROVAL))).thenReturn(Optional.of(AgentApproval.pending(request)));
    }

    private static ProviderApprovalRequest card(ProviderApprovalRequest.Kind kind, String detail, boolean sandboxed, List<ProviderApprovalRequest.Decision> decisions,
            Optional<ProviderApprovalScope> scope)
    {
        ProviderApprovalRequest card = mock(ProviderApprovalRequest.class, withSettings().mockMaker(MockMakers.INLINE));
        when(card.kind()).thenReturn(kind);
        when(card.title()).thenReturn("Run a command");
        when(card.detail()).thenReturn(detail);
        when(card.sandboxed()).thenReturn(sandboxed);
        when(card.availableDecisions()).thenReturn(decisions);
        when(card.requestedPermissions()).thenReturn(ImmutableList.of());
        when(card.scope()).thenReturn(scope);
        when(card.command()).thenReturn(Optional.empty());
        return card;
    }

    private static AgentTask task()
    {
        return created(TaskId.valueOf(TASK), Optional.of("workspace"), true, "Parallelize manifest reads", AgentLaneId.CLAUDE_CLI, RepositoryIdentity.valueOf("owner/repo"),
                Path.of("/tmp/task-worktree"), AgentTaskDefaults.forPermission(AgentPermissionPolicy.AUTO), NOW);
    }

    private static AppNotice notice(String id, AppNotice.Kind kind, Optional<Instant> expiry)
    {
        return new AppNotice(id, kind, TASK, "workspace", Optional.of(TURN), Optional.empty(), "Parallelize manifest reads", Optional.empty(), Optional.empty(),
                Optional.empty(), Optional.empty(), "The agent stopped: provider timed out", "owner/repo", "claude", Optional.empty(), NOW.minusSeconds(120), expiry);
    }

    private static AssistantReport report(AssistantReport.State state, List<String> options)
    {
        return new AssistantReport(state, "notice", AgendaTarget.of(AgendaTarget.Kind.TASK, "workspace", TASK), Optional.of(TURN), Optional.empty(), ImmutableList.of(),
                ImmutableList.of(), Optional.empty(), AssistantReport.Delivery.INTERRUPT, "It asks you.", Optional.empty(), options);
    }

    private static RunningTask running(String id, Instant startedAt)
    {
        return new RunningTask(id, "workspace", "Add retry budget", "owner/repo", RunningTask.Kind.TASK, id, RunningTask.Status.RUNNING, startedAt, Optional.empty(),
                OptionalInt.empty(), Optional.empty(), "Codex");
    }

    private static RunningTask review(RunningTask.Status status, Instant startedAt)
    {
        return new RunningTask(TASK, "workspace", "Review owner/repo#47", "owner/repo", RunningTask.Kind.REVIEW, "review", status, startedAt, Optional.empty(),
                OptionalInt.of(47), Optional.empty(), "Codex");
    }

    private static ResultDigest.Pull pull(int number, boolean draft, List<ResultDigest.Check> checks)
    {
        return new ResultDigest.Pull(number, "Reader", "https://github.com/owner/repo/pull/" + number, "open", draft, true, "sample-user", Optional.of("a".repeat(40)),
                Optional.of("main"), 420, 30, 6, checks, ImmutableList.of(), false, false, Optional.of(true), true);
    }

    private static PullRequest stored(int number, boolean draft, String mergeableState)
    {
        return stored(number, draft, mergeableState, 10, 2);
    }

    private static PullRequest stored(int number, boolean draft, String mergeableState, int additions, int deletions)
    {
        return new PullRequest(number, "owner/repo", number, "Reader", "sample-user", "https://github.com/owner/repo/pull/" + number, NOW.minusSeconds(86400), NOW,
                PullRequest.Origin.AUTHORED, ImmutableList.of(), ImmutableMap.of(), draft, null, null, null, ImmutableList.of(), null, additions, deletions, 0, "open", null, null,
                true, mergeableState, null, "plugin/storage", null, NOW.minusSeconds(3600), null, null);
    }

    private static AgendaView day(List<AgendaView.Item> items, Map<String, EventRead> reads)
    {
        return new AgendaView("2026-11-10", NOW.minusSeconds(60), items, Optional.empty(), Optional.empty(), Optional.empty(), ImmutableMap.of(), ImmutableMap.of(), reads);
    }

    private static AgendaView.Item item(String ref, String reason, String action, AgendaTarget target, String status, Optional<String> upNextOf)
    {
        return new AgendaView.Item(ref, reason, action, "Manifest reads time out", "reported twice this week", Optional.of(NOW.minusSeconds(2 * 86400 + 60)),
                Optional.of("workspace"), target, Optional.empty(), Optional.empty(), Optional.empty(), upNextOf, status, true, Optional.empty(), Optional.empty(),
                Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty());
    }

    private static final class Settings
            implements AppSettingsStore
    {
        private final Map<String, String> values = new TreeMap<>();

        @Override
        public Optional<String> get(String key)
        {
            return Optional.ofNullable(values.get(key));
        }

        @Override
        public List<String> keys(String prefix)
        {
            return values.keySet().stream().filter(key -> key.startsWith(prefix)).collect(toImmutableList());
        }

        @Override
        public void put(String key, String value)
        {
            values.put(key, value);
        }

        @Override
        public void delete(String key)
        {
            values.remove(key);
        }
    }
}
