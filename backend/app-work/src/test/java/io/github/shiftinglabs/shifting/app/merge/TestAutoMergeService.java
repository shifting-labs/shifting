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
package io.github.shiftinglabs.shifting.app.merge;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.util.concurrent.MoreExecutors;
import io.github.shiftinglabs.shifting.agent.core.AgentMetrics;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskDefaults;
import io.github.shiftinglabs.shifting.agent.core.AgentTurn;
import io.github.shiftinglabs.shifting.agent.core.AgentTurnService;
import io.github.shiftinglabs.shifting.agent.core.AgentTurnSettings;
import io.github.shiftinglabs.shifting.agent.core.AutomationLevel;
import io.github.shiftinglabs.shifting.agent.core.DevelopmentAutomation;
import io.github.shiftinglabs.shifting.agent.core.RepositoryIdentity;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TaskWorktree;
import io.github.shiftinglabs.shifting.agent.core.TitleSource;
import io.github.shiftinglabs.shifting.agent.core.TurnId;
import io.github.shiftinglabs.shifting.agent.core.TurnState;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTurnStore;
import io.github.shiftinglabs.shifting.agent.core.store.QueuedInputStore;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.AgentPermissionPolicy;
import io.github.shiftinglabs.shifting.agent.spi.DevelopmentResultReport;
import io.github.shiftinglabs.shifting.agent.spi.ProviderTurnRef;
import io.github.shiftinglabs.shifting.app.access.RepositoryAccess;
import io.github.shiftinglabs.shifting.app.access.WorkspaceAccessControl.Actor;
import io.github.shiftinglabs.shifting.app.access.WorkspaceAccessControl.Role;
import io.github.shiftinglabs.shifting.app.agenda.ItemTaskStarter;
import io.github.shiftinglabs.shifting.app.agent.TaskTurnWords;
import io.github.shiftinglabs.shifting.app.agent.runtime.AgentServingGate;
import io.github.shiftinglabs.shifting.app.answers.ReviewAnswers;
import io.github.shiftinglabs.shifting.app.brief.BriefService;
import io.github.shiftinglabs.shifting.app.discussion.HeldAnswers;
import io.github.shiftinglabs.shifting.app.discussion.ReviewFixService;
import io.github.shiftinglabs.shifting.app.review.AgentReviewService;
import io.github.shiftinglabs.shifting.app.rules.CheckReruns;
import io.github.shiftinglabs.shifting.app.rules.RuleLineOwnership;
import io.github.shiftinglabs.shifting.app.rules.RuleWork;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestRead;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestService;
import io.github.shiftinglabs.shifting.app.service.rules.AgentRule;
import io.github.shiftinglabs.shifting.app.service.rules.AgentRuleService;
import io.github.shiftinglabs.shifting.app.service.rules.AgentRuleView;
import io.github.shiftinglabs.shifting.app.service.rules.InMemoryRuleRunStore;
import io.github.shiftinglabs.shifting.app.service.rules.RuleText;
import io.github.shiftinglabs.shifting.app.service.settings.AppPreferences;
import io.github.shiftinglabs.shifting.app.service.settings.AppSettingsService;
import io.github.shiftinglabs.shifting.app.service.settings.AppTheme;
import io.github.shiftinglabs.shifting.app.workspace.TaskPullRequestOwnership;
import io.github.shiftinglabs.shifting.core.backport.EarlyBackportStore;
import io.github.shiftinglabs.shifting.core.ci.CiAutofixStore;
import io.github.shiftinglabs.shifting.core.discussion.ReviewFixReply;
import io.github.shiftinglabs.shifting.core.domain.MergeResult;
import io.github.shiftinglabs.shifting.core.domain.PrMergeQueueRemoval;
import io.github.shiftinglabs.shifting.core.domain.PrRawDetail;
import io.github.shiftinglabs.shifting.core.domain.PrReviewState;
import io.github.shiftinglabs.shifting.core.domain.PrTimelineEvent;
import io.github.shiftinglabs.shifting.core.domain.PrTimelinePayload;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.domain.PullRequestDetail;
import io.github.shiftinglabs.shifting.core.domain.PullRequestReplacement;
import io.github.shiftinglabs.shifting.core.domain.RepoRef;
import io.github.shiftinglabs.shifting.core.domain.RuleAuthorization;
import io.github.shiftinglabs.shifting.core.domain.RuleRun;
import io.github.shiftinglabs.shifting.core.domain.StoredPrDetail;
import io.github.shiftinglabs.shifting.core.merge.AutoMerge;
import io.github.shiftinglabs.shifting.core.merge.AutoMergeStore;
import io.github.shiftinglabs.shifting.core.review.AgentReviewStore;
import io.github.shiftinglabs.shifting.core.store.AssistantFollowStore;
import io.github.shiftinglabs.shifting.core.store.PullRequestReplacementStore;
import io.github.shiftinglabs.shifting.core.store.PullRequestStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockMakers;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static io.github.shiftinglabs.shifting.agent.core.AgentTaskFixtures.created;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class TestAutoMergeService
{
    private static final Instant CREATED = Instant.parse("2026-10-01T00:00:00Z");
    /** What GitHub's timeline says of the approval that these tests give. */
    private static final PrTimelineEvent BY_WRITER = new PrTimelineEvent(1L, "reviewed", "reviewer", CREATED, "",
            PrTimelinePayload.builder().authorCanPush(true).build(), Optional.empty());
    private static final String REPO = "owner/repo";
    private static final String HEAD = "c".repeat(40);
    private static final String MERGE_TEXT = """
            ---
            name: Merge approved pull requests
            when: pull-request-ready
            does: merge
            agrees-when: merged
            ---
            Merge it.
            """;
    private static final AgentRuleView MERGE_RULE = new AgentRuleView("merge", MERGE_TEXT, AgentRule.Mode.AUTO, false, false, CREATED, CREATED, RuleText.parse(MERGE_TEXT),
            false, false, false, true, false, 0, 5, 0);
    private static final List<PrMergeQueueRemoval.FailedCheck> FAILED_IN_QUEUE = ImmutableList.of(
            new PrMergeQueueRemoval.FailedCheck("test", Optional.of("https://github.com/owner/repo/actions/runs/5/job/77")));

    private final MutableClock clock = new MutableClock(CREATED.plus(Duration.ofDays(1)));
    private final TaskPullRequestOwnership ownership = mock(TaskPullRequestOwnership.class);
    private final PullRequestService pullRequests = mock(PullRequestService.class);
    private final PullRequestRead taskRoute = mock(PullRequestRead.class, withSettings().mockMaker(MockMakers.INLINE));
    private final CiAutofixStore ciRuns = mock(CiAutofixStore.class);
    private final ReviewFixService reviewFixes = mock(ReviewFixService.class);
    private final AppSettingsService settings = mock(AppSettingsService.class);
    private final Map<String, AutoMerge> rows = new HashMap<>();
    private final AgentTurnStore turns = mock(AgentTurnStore.class);
    private final PullRequestReplacementStore replacements = mock(PullRequestReplacementStore.class);
    private final AgentTaskStore tasks = mock(AgentTaskStore.class);
    private final HeldAnswers held = mock(HeldAnswers.class);
    private final TaskTurnWords words = mock(TaskTurnWords.class);
    private final CheckReruns reruns = mock(CheckReruns.class);
    private final RepositoryAccess access = mock(RepositoryAccess.class);
    private final InMemoryRuleRunStore runs = new InMemoryRuleRunStore();
    private final AutoMergeService service = new AutoMergeService(tasks, turns, mock(QueuedInputStore.class),
            mock(AgentServingGate.class, withSettings().mockMaker(MockMakers.INLINE)), ownership, pullRequests, ciRuns, reviewFixes, new MemoryStore(),
            replacements, settings, held, words, reruns, mock(EarlyBackportStore.class), clock, access);
    private final AgentTask task = task();

    @Test
    void activeRuleMergesTheCurrentApprovedHeadOnceWithoutTheTaskDelay()
    {
        PullRequestRead route = ruleReady(HEAD);
        assertThat(service.mergeAuthorized(route, pullRequest(), HEAD, "rule-run", fresh -> true, () -> true).outcome()).contains(AutoMerge.Outcome.MERGED);
        assertThat(service.mergeAuthorized(route, pullRequest(), HEAD, "rule-run", fresh -> true, () -> true).outcome()).contains(AutoMerge.Outcome.MERGED);
        verify(pullRequests, times(1)).mergePullRequest(route, 12L, "default", HEAD);
        assertThat(service.sent(12, "rule-run")).isTrue();
        assertThat(service.sent(12, "another-run")).isFalse();
    }

    @Test
    void activeRuleWaitsWhenWhoApprovedCannotPush()
    {
        PullRequestRead route = ruleReady(HEAD);
        StoredPrDetail stored = pullRequests.findStoredDetail(route).orElseThrow();
        // GitHub says it apart from the reviews, and that read may have failed.
        for (PrTimelinePayload rights : ImmutableList.of(PrTimelinePayload.builder().authorCanPush(false).build(), PrTimelinePayload.builder().build())) {
            PrTimelineEvent stranger = new PrTimelineEvent(1L, "reviewed", "reviewer", CREATED, "", rights, Optional.empty());
            when(pullRequests.findStoredDetail(route)).thenReturn(Optional.of(
                    new StoredPrDetail(stored.raw(), stored.reviews(), ImmutableList.of(stranger), ImmutableList.of(), ImmutableList.of(), true)));
            assertThat(service.mergeAuthorized(route, pullRequest(), HEAD, "rule-run", fresh -> true, () -> true).startedAt()).isEmpty();
        }
        verify(pullRequests, never()).mergePullRequest(eq(route), anyLong(), anyString(), anyString());
    }

    @Test
    void activeRuleWaitsWhenApprovalBelongsToAnOlderCommit()
    {
        PullRequestRead route = ruleReady("b".repeat(40));
        assertThat(service.mergeAuthorized(route, pullRequest(), HEAD, "rule-run", fresh -> true, () -> true).startedAt()).isEmpty();
        assertThat(service.sent(12, "rule-run")).isFalse();
        verify(pullRequests, never()).mergePullRequest(eq(route), anyLong(), anyString(), anyString());
    }

    @Test
    void pausingTheRuleDuringRefreshPreventsTheWrite()
    {
        PullRequestRead route = ruleReady(HEAD);
        AtomicInteger checks = new AtomicInteger();
        assertThat(service.mergeAuthorized(route, pullRequest(), HEAD, "rule-run", fresh -> true, () -> checks.incrementAndGet() == 1).outcome())
                .contains(AutoMerge.Outcome.CANCELLED);
        verify(pullRequests, never()).mergePullRequest(eq(route), anyLong(), anyString(), anyString());
    }

    @Test
    void pausingTheRuleDuringStrategySelectionPreventsTheWrite()
    {
        PullRequestRead route = ruleReady(HEAD);
        AtomicBoolean authorized = new AtomicBoolean(true);
        when(pullRequests.automaticMergeStrategy(route, "main")).thenAnswer(_ -> {
            authorized.set(false);
            return "default";
        });

        assertThat(service.mergeAuthorized(route, pullRequest(), HEAD, "rule-run", fresh -> true, authorized::get).outcome())
                .contains(AutoMerge.Outcome.CANCELLED);
        assertThat(rows).doesNotContainKey("pr:12");
        verify(pullRequests, never()).mergePullRequest(eq(route), anyLong(), anyString(), anyString());
    }

    @Test
    void ruleCannotOverrideAnExplicitStopForTheAssociatedTask()
    {
        PullRequestRead route = ruleReady(HEAD);
        when(tasks.listLive()).thenReturn(ImmutableList.of(task));
        rows.put(task.id().toString(), AutoMerge.waiting(task.id().toString(), HEAD, "Ready").ended(AutoMerge.Outcome.CANCELLED, "Stopped"));
        assertThat(service.mergeAuthorized(route, pullRequest(), HEAD, "rule-run", fresh -> true, () -> true).outcome()).contains(AutoMerge.Outcome.CANCELLED);
        verify(pullRequests, never()).mergePullRequest(eq(route), anyLong(), anyString(), anyString());
    }

    @Test
    void uncertainRuleMergeIsRecordedAndNeverResent()
    {
        PullRequestRead route = ruleReady(HEAD);
        when(pullRequests.mergePullRequest(route, 12L, "default", HEAD)).thenThrow(new IllegalStateException("Connection ended"));
        assertThat(service.mergeAuthorized(route, pullRequest(), HEAD, "rule-run", fresh -> true, () -> true).outcome()).contains(AutoMerge.Outcome.UNKNOWN);
        assertThat(service.mergeAuthorized(route, pullRequest(), HEAD, "rule-run", fresh -> true, () -> true).outcome()).contains(AutoMerge.Outcome.UNKNOWN);
        verify(pullRequests, times(1)).mergePullRequest(route, 12L, "default", HEAD);
    }

    @Test
    void aRuleMergesOnceAfterReadsThatFailedBeforeItWasSent()
    {
        PullRequestRead route = ruleReady(HEAD);
        PullRequestDetail fresh = pullRequests.refreshForAction(route);
        when(pullRequests.refreshForAction(route)).thenThrow(new ResponseStatusException(HttpStatus.BAD_GATEWAY)).thenReturn(fresh);
        when(pullRequests.automaticMergeStrategy(route, "main")).thenThrow(new ResponseStatusException(HttpStatus.BAD_GATEWAY)).thenReturn("default");
        for (int failure = 0; failure < 2; failure++) {
            assertThatThrownBy(() -> service.mergeAuthorized(route, pullRequest(), HEAD, "rule-run", ignored -> true, () -> true)).isInstanceOf(ResponseStatusException.class);
            assertThat(service.sent(12, "rule-run")).isFalse();
        }

        assertThat(service.mergeAuthorized(route, pullRequest(), HEAD, "rule-run", ignored -> true, () -> true).outcome()).contains(AutoMerge.Outcome.MERGED);
        verify(pullRequests, times(1)).mergePullRequest(route, 12L, "default", HEAD);
    }

    @Test
    void uncertainMergeStaysHeldEvenWhenTheHeadChanges()
    {
        PullRequestRead route = ruleReady(HEAD);
        when(pullRequests.mergePullRequest(route, 12L, "default", HEAD)).thenThrow(new IllegalStateException("Connection ended"));
        service.mergeAuthorized(route, pullRequest(), HEAD, "rule-run", fresh -> true, () -> true);
        String next = "d".repeat(40);
        when(pullRequests.refreshForAction(route).headSha()).thenReturn(next);

        assertThat(service.mergeAuthorized(route, pullRequest(), next, "rule-run", fresh -> true, () -> true).outcome()).contains(AutoMerge.Outcome.UNKNOWN);
        verify(pullRequests, times(1)).mergePullRequest(eq(route), anyLong(), anyString(), anyString());
    }

    @Test
    void pausedRuleStillReportsTheCompletedMergeItAlreadyStarted()
    {
        PullRequestRead route = ruleReady(HEAD);
        when(pullRequests.mergePullRequest(route, 12L, "default", HEAD)).thenReturn(MergeResult.enqueued("Queued"));
        assertThat(service.mergeAuthorized(route, pullRequest(), HEAD, "rule-run", fresh -> true, () -> true).outcome()).contains(AutoMerge.Outcome.QUEUED);
        when(pullRequests.refreshForAction(route).mergedAt()).thenReturn(clock.instant());

        assertThat(service.mergeAuthorized(route, pullRequest(), HEAD, "rule-run", fresh -> true, () -> false).outcome()).contains(AutoMerge.Outcome.MERGED);
        verify(pullRequests, times(1)).mergePullRequest(eq(route), anyLong(), anyString(), anyString());
    }

    @Test
    void taskAndRuleShareOneMergeOperation()
    {
        PullRequestRead route = ruleReady(HEAD);
        service.mergeAuthorized(route, pullRequest(), HEAD, "rule-run", fresh -> true, () -> true);
        when(settings.preferences()).thenReturn(new AppPreferences(7, 14, AppTheme.SYSTEM, 30, 0, 2));

        service.advance(task);

        assertThat(summary().state()).isEqualTo("MERGED");
        verify(pullRequests, never()).mergePullRequest(eq(taskRoute), anyLong(), anyString(), anyString());
    }

    @Test
    void refreshedMetadataMustStillMatchTheRuleScope()
    {
        PullRequestRead route = ruleReady(HEAD);

        assertThat(service.mergeAuthorized(route, pullRequest(), HEAD, "rule-run", fresh -> false, () -> true).outcome()).contains(AutoMerge.Outcome.CANCELLED);

        verify(pullRequests, never()).mergePullRequest(eq(route), anyLong(), anyString(), anyString());
    }

    @Test
    void aRuleEndsOnAPullRequestSomebodyElseOpened()
    {
        PullRequestRead route = ruleReady(HEAD);
        when(route.login()).thenReturn("helper");

        assertThat(service.mergeAuthorized(route, pullRequest(), HEAD, "rule-run", fresh -> true, () -> true).outcome()).contains(AutoMerge.Outcome.CANCELLED);

        verify(pullRequests, never()).mergePullRequest(eq(route), anyLong(), anyString(), anyString());
    }

    @Test
    void aRuleDoesNotClaimAMergeAlreadyCompletedBySomeoneElse()
    {
        PullRequestRead route = ruleReady(HEAD);
        when(pullRequests.refreshForAction(route).mergedAt()).thenReturn(clock.instant());

        assertThat(service.mergeAuthorized(route, pullRequest(), HEAD, "rule-run", fresh -> true, () -> true).outcome()).contains(AutoMerge.Outcome.CANCELLED);

        verify(pullRequests, never()).mergePullRequest(eq(route), anyLong(), anyString(), anyString());
    }

    @Test
    void twoRulesCannotClaimTheSameMerge()
    {
        PullRequestRead route = ruleReady(HEAD);
        assertThat(service.mergeAuthorized(route, pullRequest(), HEAD, "first-run", fresh -> true, () -> true).outcome()).contains(AutoMerge.Outcome.MERGED);

        assertThat(service.mergeAuthorized(route, pullRequest(), HEAD, "second-run", fresh -> true, () -> true).outcome()).contains(AutoMerge.Outcome.CANCELLED);

        verify(pullRequests, times(1)).mergePullRequest(route, 12L, "default", HEAD);
    }

    private PullRequestRead ruleReady(String approvedHead)
    {
        PullRequestRead route = mock(PullRequestRead.class, withSettings().mockMaker(MockMakers.INLINE));
        when(route.login()).thenReturn("me");
        PullRequestDetail fresh = mock(PullRequestDetail.class, withSettings().mockMaker(MockMakers.INLINE));
        when(fresh.id()).thenReturn(12L);
        when(fresh.number()).thenReturn(12);
        when(fresh.repo()).thenReturn(REPO);
        when(fresh.headSha()).thenReturn(HEAD);
        when(fresh.author()).thenReturn("me");
        when(fresh.state()).thenReturn("open");
        when(fresh.mergeable()).thenReturn(true);
        when(fresh.mergeableState()).thenReturn("clean");
        when(fresh.viewerCanWrite()).thenReturn(true);
        when(fresh.ciStatus()).thenReturn(PullRequestDetail.CiStatus.PASSING);
        when(pullRequests.refreshForAction(route)).thenReturn(fresh);
        when(pullRequests.automaticMergeStrategy(route, "main")).thenReturn("default");
        when(pullRequests.mergePullRequest(route, 12L, "default", HEAD)).thenReturn(new MergeResult(HEAD, true, "Merged"));
        StoredPrDetail cached = pullRequests.findStoredDetail(taskRoute).orElseThrow();
        when(pullRequests.findStoredDetail(route)).thenReturn(Optional.of(new StoredPrDetail(cached.raw(),
                ImmutableList.of(new PrReviewState(1L, "reviewer", null, false, "APPROVED", CREATED, "", "", approvedHead)),
                ImmutableList.of(BY_WRITER),
                ImmutableList.of(), ImmutableList.of(), true)));
        return route;
    }

    @BeforeEach
    void setUp()
    {
        when(access.actor(any())).thenReturn(new Actor(Optional.of(Role.PUBLIC_AGENT), Optional.of(task.id().toString()), task.workspaceId()));
        when(turns.list(task.id())).thenReturn(ImmutableList.of(turn().withDevelopmentResult(new DevelopmentResultReport(true, Optional.empty()))
                .finish(TurnState.COMPLETED, AgentMetrics.empty(), Optional.empty(), CREATED)));
        when(ownership.linkedPullRequest(any())).thenReturn(Optional.of(pullRequest()));
        when(pullRequests.prepareRead("w1", REPO, 12)).thenReturn(taskRoute);
        when(pullRequests.findStoredId(taskRoute)).thenReturn(Optional.of(12L));
        when(pullRequests.automaticMergeStrategy(taskRoute, "main")).thenReturn("default");
        when(reviewFixes.settled(any(), any())).thenReturn(true);
        when(settings.preferences()).thenReturn(new AppPreferences(7, 14, AppTheme.SYSTEM, 30, 60, 2));
        when(pullRequests.mergePullRequest(eq(taskRoute), anyLong(), anyString(), anyString())).thenReturn(new MergeResult(HEAD, true, "Merged"));
        cache(HEAD, false, "clean");
    }

    @Test
    void waitsForTheDelayAfterThePullRequestBecomesMergeableThenMergesTheCheckedHead()
    {
        when(pullRequests.mergePullRequest(taskRoute, 12L, "default", HEAD)).thenAnswer(_ -> {
            assertThat(RepositoryAccess.caller().taskId()).contains(task.id().toString());
            return new MergeResult(HEAD, true, "Merged");
        });
        service.advance(task);
        assertThat(summary().state()).isEqualTo("READY");
        assertThat(summary().mergeAt()).contains(clock.instant().plus(Duration.ofHours(1)));

        clock.advance(Duration.ofMinutes(59));
        service.advance(task);
        verify(pullRequests, never()).mergePullRequest(eq(taskRoute), anyLong(), anyString(), anyString());

        clock.advance(Duration.ofMinutes(1));
        service.advance(task);
        verify(pullRequests).mergePullRequest(taskRoute, 12L, "default", HEAD);
        assertThat(summary().state()).isEqualTo("MERGED");

        service.advance(task);
        verify(pullRequests, times(1)).mergePullRequest(eq(taskRoute), anyLong(), anyString(), anyString());
    }

    @Test
    void aPushNobodyReadWaitsForItsOwnApprovalUnlessTheUserSaidToMerge()
    {
        when(settings.preferences()).thenReturn(new AppPreferences(7, 14, AppTheme.SYSTEM, 30, 0, 2));
        Instant asked = CREATED.plus(Duration.ofHours(1));
        String older = "b".repeat(40);
        wentOutUnread(HEAD, asked);
        StoredPrDetail read = pullRequests.findStoredDetail(taskRoute).orElseThrow();
        approvedAt(read, older);
        when(words.said(task.id(), asked)).thenReturn(ImmutableList.of("fix the comments and merge it", "wait, don't merge it yet"));

        service.advance(task);

        assertThat(summary()).isEqualTo(new AutoMergeService.AutoMergeSummary("WAITING", Optional.empty(),
                Optional.of("Waiting for an approval of commits that nobody has read yet")));
        verify(pullRequests, never()).mergePullRequest(eq(taskRoute), anyLong(), anyString(), anyString());

        when(words.said(task.id(), asked)).thenReturn(ImmutableList.of("fix the comments and merge it", "solve the merge conflict first"));
        service.advance(task);
        verify(pullRequests, times(1)).mergePullRequest(taskRoute, 12L, "default", HEAD);

        // So does a reviewer who approved that very commit.
        rows.clear();
        when(words.said(task.id(), asked)).thenReturn(ImmutableList.of());
        approvedAt(read, HEAD);
        service.advance(task);
        verify(pullRequests, times(2)).mergePullRequest(taskRoute, 12L, "default", HEAD);

        // Another commit on top of it, such as a fix of its checks, does not make it read.
        rows.clear();
        String below = "d".repeat(40);
        wentOutUnread(below, asked);
        approvedAt(read, older);
        service.advance(task);
        assertThat(summary().state()).isEqualTo("WAITING");
        verify(pullRequests, times(2)).mergePullRequest(taskRoute, 12L, "default", HEAD);
        approvedAt(read, below);
        service.advance(task);
        verify(pullRequests, times(3)).mergePullRequest(taskRoute, 12L, "default", HEAD);
    }

    private void wentOutUnread(String head, Instant asked)
    {
        ReviewFixReply sent = ReviewFixReply.requested(task.id().toString(), "owner/repo", 12, 10L, 11L, "review-fix:held:prepare:1", asked)
                .answeredAt(head, "done", true).heldUntil(asked).posted(asked);
        when(held.unread(eq(task.id()), any())).thenReturn(ImmutableList.of(sent));
    }

    private void approvedAt(StoredPrDetail detail, String head)
    {
        PrReviewState approval = new PrReviewState(1L, "reviewer", null, false, "APPROVED", CREATED, "", "", head);
        when(pullRequests.findStoredDetail(taskRoute)).thenReturn(Optional.of(new StoredPrDetail(detail.raw(), ImmutableList.of(approval), ImmutableList.of(BY_WRITER),
                ImmutableList.of(), ImmutableList.of(), true)));
    }

    @Test
    void joinsTheMergeQueueWhenTheBaseBranchHasOne()
    {
        when(settings.preferences()).thenReturn(new AppPreferences(7, 14, AppTheme.SYSTEM, 30, 0, 2));
        when(pullRequests.automaticMergeStrategy(taskRoute, "main")).thenReturn("queue");
        when(pullRequests.mergePullRequest(taskRoute, 12L, "queue", HEAD)).thenReturn(MergeResult.enqueued("Queued at position 2"));

        service.advance(task);

        assertThat(summary()).isEqualTo(new AutoMergeService.AutoMergeSummary("QUEUED", Optional.empty(), Optional.of("Queued at position 2")));
    }

    @Test
    void aFailedStrategyCheckLeavesTheMergeAvailableToRetry()
    {
        when(settings.preferences()).thenReturn(new AppPreferences(7, 14, AppTheme.SYSTEM, 30, 0, 2));
        when(pullRequests.automaticMergeStrategy(taskRoute, "main")).thenThrow(new IllegalStateException("Provider unavailable")).thenReturn("default");

        assertThatThrownBy(() -> service.advance(task)).hasMessage("Provider unavailable");
        assertThat(summary().state()).isEqualTo("READY");
        assertThat(rows).doesNotContainKey("pr:12");

        service.advance(task);

        verify(pullRequests).mergePullRequest(taskRoute, 12L, "default", HEAD);
        assertThat(summary().state()).isEqualTo("MERGED");
    }

    @Test
    void aMergeGitHubTurnsIntoAQueueEntryIsQueued()
    {
        when(settings.preferences()).thenReturn(new AppPreferences(7, 14, AppTheme.SYSTEM, 30, 0, 2));
        when(pullRequests.mergePullRequest(taskRoute, 12L, "default", HEAD)).thenReturn(MergeResult.enqueued("Queued at position 1"));

        service.advance(task);

        assertThat(summary()).isEqualTo(new AutoMergeService.AutoMergeSummary("QUEUED", Optional.empty(), Optional.of("Queued at position 1")));
    }

    @Test
    void aQueuedMergeStaysUnderwayUntilGitHubMergesThePullRequest()
    {
        joinQueue();
        cache(HEAD, false, "clean", queueEvent("added_to_merge_queue", clock.instant().plusSeconds(5), PrTimelinePayload.empty()));
        clock.advance(Duration.ofHours(2));

        service.advance(task);

        verify(pullRequests, times(1)).mergePullRequest(eq(taskRoute), anyLong(), anyString(), anyString());
        assertThat(summary().state()).isEqualTo("QUEUED");
        assertThat(service.summary(task.id().toString(), Optional.of(pullRequest("merged"))).orElseThrow().state()).isEqualTo("MERGED");
        // A closed pull request is never linked.
        assertThat(service.summary(task.id().toString(), Optional.empty()).orElseThrow().state()).isEqualTo("CANCELLED");
    }

    @Test
    void aPullRequestTheQueueDropsWaitsForANewHeadAndThenQueuesAgain()
    {
        Instant sent = joinQueue();
        PrMergeQueueRemoval checksFailed = new PrMergeQueueRemoval(Optional.of("checks failed"), Optional.empty(), ImmutableList.of());
        PrTimelineEvent added = queueEvent("added_to_merge_queue", sent.plusSeconds(5), PrTimelinePayload.empty());
        cache(HEAD, false, "clean", added, queueEvent("removed_from_merge_queue", sent.plusSeconds(60), PrTimelinePayload.builder().mergeQueueRemoval(checksFailed).build()));

        clock.advance(Duration.ofMinutes(3));
        service.advance(task);
        service.advance(task);

        assertThat(summary().state()).isEqualTo("FAILED");
        assertThat(summary().message()).contains("The merge queue removed the pull request (checks failed); a new push starts the wait again");
        verify(pullRequests, times(1)).mergePullRequest(eq(taskRoute), anyLong(), anyString(), anyString());

        String next = "d".repeat(40);
        cache(next, false, "clean");
        when(pullRequests.mergePullRequest(taskRoute, 12L, "queue", next)).thenReturn(MergeResult.enqueued("Queued at position 1"));
        service.advance(task);
        verify(pullRequests).mergePullRequest(taskRoute, 12L, "queue", next);
        assertThat(summary().state()).isEqualTo("QUEUED");
    }

    @Test
    void aPullRequestDroppedByChanceGoesIntoTheQueueUpToThreeMoreTimes()
    {
        when(reruns.readQueue(any(), eq(FAILED_IN_QUEUE))).thenReturn(Optional.of(new CheckReruns.Reading(true, "The machine was lost")));
        joinQueue();
        List<PrTimelineEvent> timeline = new ArrayList<>();
        for (int tries = 1; tries <= 3; tries++) {
            timeline.add(queueEvent("added_to_merge_queue", clock.instant().plusSeconds(5), PrTimelinePayload.empty()));
            timeline.add(droppedForChecks(clock.instant().plus(Duration.ofMinutes(20))));
            cache(HEAD, false, "clean", timeline.toArray(PrTimelineEvent[]::new));

            // Too fresh to tell it from what the next entry comes to.
            clock.advance(Duration.ofMinutes(21));
            service.advance(task);
            assertThat(summary().state()).isEqualTo("QUEUED");
            verify(reruns, times(tries - 1)).readQueue(any(), any());

            clock.advance(Duration.ofSeconds(1));
            service.advance(task);
            assertThat(summary().state()).isEqualTo("READY");
            assertThat(rows.get("pr:12").startedAt()).isEmpty();
            service.advance(task);
            verify(pullRequests, times(tries + 1)).mergePullRequest(taskRoute, 12L, "queue", HEAD);
            // The old removal says nothing about the new entry.
            service.advance(task);
            assertThat(summary().state()).isEqualTo("QUEUED");
        }

        // After that it waits for a new push or the user, who hears that it was chance this time too.
        timeline.add(queueEvent("added_to_merge_queue", clock.instant().plusSeconds(5), PrTimelinePayload.empty()));
        timeline.add(droppedForChecks(clock.instant().plus(Duration.ofMinutes(20))));
        cache(HEAD, false, "clean", timeline.toArray(PrTimelineEvent[]::new));
        clock.advance(Duration.ofMinutes(30));
        service.advance(task);
        service.advance(task);
        assertThat(summary().state()).isEqualTo("FAILED");
        assertThat(summary().message()).contains("The merge queue dropped it 4 times, the last time by chance: The machine was lost");
        verify(pullRequests, times(4)).mergePullRequest(eq(taskRoute), anyLong(), anyString(), anyString());
        verify(reruns, times(4)).readQueue(any(), any());
    }

    @Test
    void aRuleQueuesAPullRequestAgainOnlyWhileItIsOnAndTheLogsSayChance()
    {
        PullRequestRead route = ruleReady(HEAD);
        when(pullRequests.mergePullRequest(route, 12L, "default", HEAD)).thenReturn(MergeResult.enqueued("Queued"));
        assertThat(service.mergeAuthorized(route, pullRequest(), HEAD, "rule-run", fresh -> true, () -> true).outcome()).contains(AutoMerge.Outcome.QUEUED);
        dropped(route);
        AutoMerge queued = rows.get("pr:12");

        // The user turned it off meanwhile.
        assertThat(service.mergeAuthorized(route, pullRequest(), HEAD, "rule-run", fresh -> true, () -> false).outcome()).contains(AutoMerge.Outcome.FAILED);
        verifyNoInteractions(reruns);
        // The logs cannot be read.
        rows.put("pr:12", queued);
        assertThat(service.mergeAuthorized(route, pullRequest(), HEAD, "rule-run", fresh -> true, () -> true)).satisfies(ended -> {
            assertThat(ended.outcome()).contains(AutoMerge.Outcome.FAILED);
            assertThat(ended.message()).contains("The merge queue removed the pull request (failed checks); a new push starts the wait again");
        });
        // The change broke it.
        rows.put("pr:12", queued);
        when(reruns.readQueue(any(), eq(FAILED_IN_QUEUE))).thenReturn(Optional.of(new CheckReruns.Reading(false, "test failed: the rows come back unsorted")));
        assertThat(service.mergeAuthorized(route, pullRequest(), HEAD, "rule-run", fresh -> true, () -> true)).satisfies(ended -> {
            assertThat(ended.outcome()).contains(AutoMerge.Outcome.FAILED);
            assertThat(ended.message()).contains("The merge queue dropped it because test failed: the rows come back unsorted");
        });

        rows.put("pr:12", queued);
        when(reruns.readQueue(any(), eq(FAILED_IN_QUEUE))).thenReturn(Optional.of(new CheckReruns.Reading(true, "The machine was lost")));
        assertThat(service.mergeAuthorized(route, pullRequest(), HEAD, "rule-run", fresh -> true, () -> true).outcome()).isEmpty();
        assertThat(service.mergeAuthorized(route, pullRequest(), HEAD, "rule-run", fresh -> true, () -> true).outcome()).contains(AutoMerge.Outcome.QUEUED);
        verify(pullRequests, times(2)).mergePullRequest(route, 12L, "default", HEAD);
    }

    /** Only checks that failed at the end of this try let it go in again, not those of an earlier one. */
    @Test
    void aPullRequestTakenOutOfTheQueueByHandStaysOut()
    {
        when(reruns.readQueue(any(), any())).thenReturn(Optional.of(new CheckReruns.Reading(true, "The machine was lost")));
        PrTimelineEvent dropped = droppedForChecks(clock.instant().minus(Duration.ofHours(1)));
        for (Optional<String> reason : ImmutableList.of(Optional.of("manual"), Optional.of("merge_conflict"), Optional.<String>empty())) {
            rows.clear();
            Instant sent = joinQueue();
            PrTimelinePayload removal = reason.map(why -> new PrMergeQueueRemoval(Optional.of(why), Optional.empty(), ImmutableList.of()))
                    .map(found -> PrTimelinePayload.builder().mergeQueueRemoval(found).build()).orElseGet(PrTimelinePayload::empty);
            cache(HEAD, false, "clean", dropped, queueEvent("added_to_merge_queue", sent.plusSeconds(5), PrTimelinePayload.empty()),
                    queueEvent("removed_from_merge_queue", sent.plusSeconds(60), removal));
            clock.advance(Duration.ofMinutes(3));
            service.advance(task);
            assertThat(summary().state()).as("%s", reason).isEqualTo("FAILED");
        }
        verifyNoInteractions(reruns);
    }

    /** The way a run goes: started once, then only followed while it waits in the queue. */
    @Test
    void aRuleThatFollowsItsMergeSendsItOnceMoreAfterADropByChance()
    {
        PullRequestRead route = ruleReady(HEAD);
        when(pullRequests.mergePullRequest(route, 12L, "default", HEAD)).thenReturn(MergeResult.enqueued("Queued"));
        RuleWork work = started(route);
        assertThat(runs.pendingAutomatic()).singleElement().extracting(RuleRun::outcome).isEqualTo(Optional.of(RuleRun.Outcome.QUEUED));

        dropped(route);
        when(reruns.readQueue(any(), eq(FAILED_IN_QUEUE))).thenReturn(Optional.of(new CheckReruns.Reading(true, "The machine was lost")));
        work.reconcileMerge(runs.pendingAutomatic().getFirst());
        assertThat(runs.pendingAutomatic()).singleElement().extracting(RuleRun::outcome).isEqualTo(Optional.of(RuleRun.Outcome.WAITING));
        work.start(MERGE_RULE, runs.pendingAutomatic().getFirst());

        assertThat(runs.pendingAutomatic()).singleElement().extracting(RuleRun::outcome).isEqualTo(Optional.of(RuleRun.Outcome.QUEUED));
        verify(pullRequests, times(2)).mergePullRequest(route, 12L, "default", HEAD);
    }

    /** What somebody sends after the rule failed is theirs: its run says nothing while the queue has it, then what came of that too. */
    @Test
    void aFailedMergeThatSomebodySendsAgainTellsWhatCameOfThatToo()
    {
        PullRequestRead route = ruleReady(HEAD);
        when(pullRequests.mergePullRequest(route, 12L, "default", HEAD)).thenReturn(MergeResult.enqueued("Queued"));
        Instant sent = clock.instant();
        RuleWork work = started(route);
        dropped(route);
        when(reruns.readQueue(any(), eq(FAILED_IN_QUEUE))).thenReturn(Optional.of(new CheckReruns.Reading(false, "test failed: the rows come back unsorted")));
        work.reconcileMerge(runs.pendingAutomatic().getFirst());
        RuleRun failed = runs.findByRule("merge").getFirst();
        assertThat(failed.skipped()).contains("Could not merge it: The merge queue dropped it because test failed: the rows come back unsorted");
        assertThat(work.tellsTheQueue(failed, pullRequests.findStoredDetail(route).orElseThrow())).isTrue();
        // Its own entry is no other try, also in an end that was stored with the time it was sent.
        rows.computeIfPresent("pr:12", (_, merge) -> merge.started(sent));
        assertThat(work.tellsTheQueue(failed, pullRequests.findStoredDetail(route).orElseThrow())).isTrue();

        clock.advance(Duration.ofHours(1));
        happens(route, queueEvent("added_to_merge_queue", clock.instant(), PrTimelinePayload.empty()));
        assertThat(work.tellsTheQueue(failed, pullRequests.findStoredDetail(route).orElseThrow())).isFalse();
        work.reconcileMerge(failed);
        assertThat(runs.findByRule("merge")).containsExactly(failed);

        clock.advance(Duration.ofMinutes(20));
        happens(route, droppedForChecks(clock.instant()));
        clock.advance(Duration.ofMinutes(2));
        when(reruns.readQueue(any(), eq(FAILED_IN_QUEUE))).thenReturn(Optional.of(new CheckReruns.Reading(false, "docs failed: a link is dead")));
        assertThat(work.tellsTheQueue(failed, pullRequests.findStoredDetail(route).orElseThrow())).isFalse();
        work.reconcileMerge(failed);
        RuleRun told = failed.skip("Could not merge it: The merge queue dropped it because docs failed: a link is dead");
        assertThat(runs.findByRule("merge")).containsExactly(told);
        assertThat(work.tellsTheQueue(told, pullRequests.findStoredDetail(route).orElseThrow())).isTrue();
        // What the queue does with a newer commit is not this run's to tell.
        cache("d".repeat(40), false, "clean", queueEvent("added_to_merge_queue", clock.instant(), PrTimelinePayload.empty()));
        assertThat(work.tellsTheQueue(told, pullRequests.findStoredDetail(taskRoute).orElseThrow())).isTrue();
        verify(pullRequests, times(1)).mergePullRequest(route, 12L, "default", HEAD);
        verify(reruns, times(2)).readQueue(any(), any());
    }

    @Test
    void aFirstDropByChanceGetsItsSecondTryAlsoWhereTheUserSentTheMerge()
    {
        PullRequestRead route = ruleReady(HEAD);
        when(pullRequests.mergePullRequest(route, 12L, "default", HEAD)).thenThrow(new ResponseStatusException(HttpStatus.METHOD_NOT_ALLOWED, "A review is required"))
                .thenReturn(MergeResult.enqueued("Queued"));
        RuleWork work = started(route);
        RuleRun refused = runs.findByRule("merge").getFirst();
        assertThat(refused.outcome()).contains(RuleRun.Outcome.FAILED);

        clock.advance(Duration.ofHours(1));
        dropped(route);
        when(reruns.readQueue(any(), eq(FAILED_IN_QUEUE))).thenReturn(Optional.of(new CheckReruns.Reading(true, "The machine was lost")));
        work.reconcileMerge(refused);
        work.start(MERGE_RULE, runs.pendingAutomatic().getFirst());

        assertThat(runs.pendingAutomatic()).singleElement().extracting(RuleRun::outcome).isEqualTo(Optional.of(RuleRun.Outcome.QUEUED));
        verify(pullRequests, times(2)).mergePullRequest(route, 12L, "default", HEAD);
    }

    /** The merge rule, which has just started a run for the pull request read through {@code route}. */
    private RuleWork started(PullRequestRead route)
    {
        when(pullRequests.attentionRead(any())).thenReturn(route);
        PullRequestStore stored = mock(PullRequestStore.class);
        when(stored.findById(12)).thenReturn(Optional.of(pullRequest()));
        RuleAuthorization authorization = new RuleAuthorization("merge", "Merge approved pull requests", 1);
        AgentRuleService rules = mock(AgentRuleService.class);
        when(rules.authorization("merge", 1)).thenReturn(Optional.of(authorization));
        RuleWork work = new RuleWork(mock(AgentReviewService.class), mock(AgentReviewStore.class), pullRequests, stored, mock(WorkspaceStore.class), mock(ItemTaskStarter.class),
                tasks, turns, ownership, runs, MoreExecutors.newDirectExecutorService(), rules, service, mock(RuleLineOwnership.class), mock(AssistantFollowStore.class),
                mock(AgentTurnService.class), mock(BriefService.class), reruns, mock(ReviewAnswers.class));
        work.start(MERGE_RULE, RuleRun.automatic(authorization, "pr:12:rule:1:ready:" + HEAD, REPO + "#12", "Task", CREATED));
        return work;
    }

    /** The queue takes the pull request just sent through {@code route} and drops it over failed checks, long enough ago to count. */
    private void dropped(PullRequestRead route)
    {
        happens(route, queueEvent("added_to_merge_queue", clock.instant().plusSeconds(5), PrTimelinePayload.empty()), droppedForChecks(clock.instant().plusSeconds(600)));
        clock.advance(Duration.ofMinutes(12));
    }

    private void happens(PullRequestRead route, PrTimelineEvent... events)
    {
        StoredPrDetail detail = pullRequests.findStoredDetail(route).orElseThrow();
        when(pullRequests.findStoredDetail(route)).thenReturn(Optional.of(new StoredPrDetail(detail.raw(), detail.reviews(),
                ImmutableList.<PrTimelineEvent>builder().addAll(detail.timeline()).add(events).build(), ImmutableList.of(), ImmutableList.of(), true)));
    }

    private static PrTimelineEvent droppedForChecks(Instant at)
    {
        return queueEvent("removed_from_merge_queue", at, PrTimelinePayload.builder()
                .mergeQueueRemoval(new PrMergeQueueRemoval(Optional.of("failed_checks"), Optional.empty(), FAILED_IN_QUEUE)).build());
    }

    @Test
    void turningAutoMergeOffBeforeThePullRequestJoinsTheQueueStopsWaitingForIt()
    {
        Instant sent = joinQueue();
        cache(HEAD, false, "clean", queueEvent("auto_merge_disabled", sent.plusSeconds(30), PrTimelinePayload.empty()));

        service.advance(task);

        assertThat(summary().state()).isEqualTo("FAILED");
        assertThat(summary().message().orElseThrow()).startsWith("Auto-merge was turned off before the pull request joined the merge queue");
    }

    @Test
    void aRemovalFromBeforeTheMergeWasSentIsNotADrop()
    {
        Instant sent = joinQueue();
        cache(HEAD, false, "clean", queueEvent("removed_from_merge_queue", sent.minus(Duration.ofHours(1)), PrTimelinePayload.empty()));

        service.advance(task);

        assertThat(summary().state()).isEqualTo("QUEUED");
    }

    /** Sends the merge to the base branch's queue at once and returns when it was sent. */
    private Instant joinQueue()
    {
        when(settings.preferences()).thenReturn(new AppPreferences(7, 14, AppTheme.SYSTEM, 30, 0, 2));
        when(pullRequests.automaticMergeStrategy(taskRoute, "main")).thenReturn("queue");
        when(pullRequests.mergePullRequest(taskRoute, 12L, "queue", HEAD)).thenReturn(MergeResult.enqueued("Queued at position 2"));
        Instant sent = clock.instant();
        service.advance(task);
        assertThat(summary().state()).isEqualTo("QUEUED");
        return sent;
    }

    @Test
    void aTaskOpenedOnAPullRequestMergesNothingUntilItDelivers()
    {
        when(turns.list(task.id())).thenReturn(ImmutableList.of());
        clock.advance(Duration.ofDays(1));
        service.advance(task);

        assertThat(summary().message()).contains("Waiting for the task to deliver its latest request");
        verify(pullRequests, never()).mergePullRequest(eq(taskRoute), anyLong(), anyString(), anyString());
    }

    @Test
    void waitsWhileTheTaskIsStillWorking()
    {
        service.advance(task);
        when(turns.findActive(task.id())).thenReturn(Optional.of(turn()));
        clock.advance(Duration.ofDays(1));
        service.advance(task);

        assertThat(summary().message()).contains("Waiting for the task to finish its current work");
        verify(pullRequests, never()).mergePullRequest(eq(taskRoute), anyLong(), anyString(), anyString());
    }

    @Test
    void waitsWhileTheTaskContinuesDeliveryAfterItsTurnStops()
    {
        service.advance(task);
        clock.advance(Duration.ofHours(2));

        service.advance(task.withDevelopmentContinuation(true, clock.instant()));

        assertThat(summary().message()).contains("Waiting for the task to finish its current work");
        verify(pullRequests, never()).mergePullRequest(eq(taskRoute), anyLong(), anyString(), anyString());
    }

    @Test
    void waitsWhileTheLatestRequestStillHasToBeDelivered()
    {
        service.advance(task);
        clock.advance(Duration.ofHours(2));

        // An error or a restart cut the delivery off: the request's turn completed, but its work never reached the pull request.
        service.advance(task.withSettledDevelopmentContinuation(true, clock.instant()));

        assertThat(summary().message()).contains("Waiting for the task to deliver its latest request");
        verify(pullRequests, never()).mergePullRequest(eq(taskRoute), anyLong(), anyString(), anyString());
    }

    @Test
    void anyBlockerRestartsTheWaitAndSaysWhy()
    {
        service.advance(task);
        Instant firstReady = summary().mergeAt().orElseThrow();

        cache(HEAD, false, "blocked");
        clock.advance(Duration.ofMinutes(30));
        service.advance(task);
        assertThat(summary()).isEqualTo(new AutoMergeService.AutoMergeSummary("WAITING", Optional.empty(), Optional.of("Waiting until the pull request can merge (blocked)")));

        cache(HEAD, true, "clean");
        service.advance(task);
        assertThat(summary().message()).contains("Waiting for the pull request to leave draft");

        cache(HEAD, false, "clean");
        when(reviewFixes.settled(any(), any())).thenReturn(false);
        service.advance(task);
        assertThat(summary().message()).contains("Waiting for open review threads");

        when(reviewFixes.settled(any(), any())).thenReturn(true);
        service.advance(task);
        assertThat(summary().mergeAt()).contains(clock.instant().plus(Duration.ofHours(1))).isNotEqualTo(Optional.of(firstReady));
    }

    @Test
    void unavailableReviewThreadsBlockMergeAndRestartTheDelay()
    {
        service.advance(task);
        clock.advance(Duration.ofHours(1));
        StoredPrDetail complete = pullRequests.findStoredDetail(taskRoute).orElseThrow();
        when(pullRequests.findStoredDetail(taskRoute)).thenReturn(Optional.of(new StoredPrDetail(complete.raw(), complete.reviews(), complete.timeline(), complete.checkRuns(),
                ImmutableList.of(StoredPrDetail.REVIEW_THREADS), complete.viewerCanWrite())));

        service.advance(task);

        assertThat(summary()).isEqualTo(new AutoMergeService.AutoMergeSummary("WAITING", Optional.empty(), Optional.of("Waiting for review threads to refresh")));
        verify(pullRequests, never()).mergePullRequest(eq(taskRoute), anyLong(), anyString(), anyString());

        when(pullRequests.findStoredDetail(taskRoute)).thenReturn(Optional.of(complete));
        service.advance(task);
        assertThat(summary().mergeAt()).contains(clock.instant().plus(Duration.ofHours(1)));
        clock.advance(Duration.ofMinutes(59));
        service.advance(task);
        verify(pullRequests, never()).mergePullRequest(eq(taskRoute), anyLong(), anyString(), anyString());

        clock.advance(Duration.ofMinutes(1));
        service.advance(task);
        verify(pullRequests).mergePullRequest(taskRoute, 12L, "default", HEAD);
    }

    @Test
    void anAccountWithoutWriteAccessNeverTriesTheMergeAndSaysWhy()
    {
        withoutWriteAccess();

        service.advance(task);
        clock.advance(Duration.ofHours(2));
        service.advance(task);

        assertThat(summary()).isEqualTo(new AutoMergeService.AutoMergeSummary("WAITING", Optional.empty(),
                Optional.of("Your account can't merge into " + REPO + ", so someone with write access has to")));
        verify(pullRequests, never()).mergePullRequest(eq(taskRoute), anyLong(), anyString(), anyString());

        cache(HEAD, false, "clean");
        service.advance(task);
        assertThat(summary().mergeAt()).contains(clock.instant().plus(Duration.ofHours(1)));
    }

    @Test
    void aPullRequestTheAccountCannotMergeIsRefreshedAsRarelyAsTheListsDoIt()
    {
        service.advance(task);
        verify(pullRequests).warmDetail(taskRoute, Duration.ofMinutes(1));

        withoutWriteAccess();
        service.advance(task);
        verify(pullRequests).warmDetail(taskRoute, Duration.ofMinutes(10));
    }

    @Test
    void aMergeRefusedForMissingAccessSaysSoInsteadOfNotFound()
    {
        when(settings.preferences()).thenReturn(new AppPreferences(7, 14, AppTheme.SYSTEM, 30, 0, 2));
        when(pullRequests.mergePullRequest(taskRoute, 12L, "default", HEAD)).thenThrow(new ResponseStatusException(HttpStatus.NOT_FOUND, "Not Found"));
        service.advance(task);
        assertThat(summary().message()).contains("Not Found");

        withoutWriteAccess();
        service.advance(task);

        assertThat(summary().message()).contains("Your account can't merge into " + REPO + ", so someone with write access has to");
        verify(pullRequests, times(1)).mergePullRequest(eq(taskRoute), anyLong(), anyString(), anyString());
    }

    @Test
    void aMergeTheProviderRefusedWaitsForANewHead()
    {
        when(settings.preferences()).thenReturn(new AppPreferences(7, 14, AppTheme.SYSTEM, 30, 0, 2));
        // GitHub answers a merge it refuses with an error status, not a result.
        when(pullRequests.mergePullRequest(taskRoute, 12L, "default", HEAD)).thenThrow(new ResponseStatusException(HttpStatus.CONFLICT, "Head branch was modified"));

        service.advance(task);
        service.advance(task);

        verify(pullRequests, times(1)).mergePullRequest(eq(taskRoute), anyLong(), anyString(), anyString());
        assertThat(summary().state()).isEqualTo("FAILED");
        assertThat(summary().message()).contains("Head branch was modified");

        String next = "d".repeat(40);
        cache(next, false, "clean");
        when(pullRequests.mergePullRequest(taskRoute, 12L, "default", next)).thenReturn(new MergeResult(next, true, "Merged"));
        service.advance(task);
        assertThat(summary().state()).isEqualTo("MERGED");
    }

    @Test
    void aFailedMergeWaitsForANewHeadAndAnUnfinishedOneIsNeverSentAgain()
    {
        when(settings.preferences()).thenReturn(new AppPreferences(7, 14, AppTheme.SYSTEM, 30, 0, 2));
        when(pullRequests.mergePullRequest(taskRoute, 12L, "default", HEAD)).thenReturn(new MergeResult(HEAD, false, "Head branch was modified"));

        service.advance(task);
        service.advance(task);

        verify(pullRequests, times(1)).mergePullRequest(eq(taskRoute), anyLong(), anyString(), anyString());
        assertThat(summary().state()).isEqualTo("FAILED");
        assertThat(summary().message().orElseThrow()).contains("Head branch was modified");

        String next = "d".repeat(40);
        cache(next, false, "clean");
        when(pullRequests.mergePullRequest(taskRoute, 12L, "default", next)).thenReturn(new MergeResult(next, true, "Merged"));
        service.advance(task);
        assertThat(summary().state()).isEqualTo("MERGED");

        // A merge interrupted before its outcome was saved is reported, never repeated.
        rows.put(task.id().toString(), AutoMerge.waiting(task.id().toString(), HEAD, "ready").ready(clock.instant()).started(clock.instant()));
        cache(HEAD, false, "clean");
        service.advance(task);
        assertThat(summary().state()).isEqualTo("UNKNOWN");
        assertThat(summary().message().orElseThrow()).startsWith("The merge's outcome is unknown");
        verify(pullRequests, times(1)).mergePullRequest(taskRoute, 12L, "default", HEAD);
    }

    @Test
    void stoppingAWaitingMergeKeepsItStopped()
    {
        service.advance(task);
        service.cancel(task.id().toString());
        clock.advance(Duration.ofHours(2));

        service.advance(task);

        verify(pullRequests, never()).mergePullRequest(eq(taskRoute), anyLong(), anyString(), anyString());
        assertThat(summary().state()).isEqualTo("CANCELLED");
        assertThatThrownBy(() -> service.cancel(task.id().toString())).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void replacingThePullRequestAtTheSameHeadRestartsTheFullMergeDelay()
    {
        service.advance(task);
        clock.advance(Duration.ofMinutes(59));

        service.preparePullRequestReplacement(task.id().toString());
        service.pullRequestReplaced(task.id().toString(), HEAD);
        service.pullRequestReplaced(task.id().toString(), HEAD);

        assertThat(summary().mergeAt()).isEmpty();
        service.advance(task);
        assertThat(summary().mergeAt()).contains(clock.instant().plus(Duration.ofHours(1)));
        clock.advance(Duration.ofMinutes(1));
        service.advance(task);
        verify(pullRequests, never()).mergePullRequest(eq(taskRoute), anyLong(), anyString(), anyString());
    }

    @Test
    void incompleteReplacementHoldsTheMergeDelayAfterTheTurnStops()
    {
        service.advance(task);
        service.preparePullRequestReplacement(task.id().toString());
        PullRequestReplacement operation = new PullRequestReplacement(task.id().toString(), "w1", 1, 1, new RepoRef("owner", "repo"), new RepoRef("owner", "repo"),
                11, "old-branch", "main", HEAD, "branch", "Task", "Body", true, true, Optional.of(12), false);
        when(replacements.find(task.id().toString())).thenReturn(Optional.of(operation));
        clock.advance(Duration.ofHours(2));

        service.advance(task);

        assertThat(summary().mergeAt()).isEmpty();
        verify(pullRequests, never()).mergePullRequest(eq(taskRoute), anyLong(), anyString(), anyString());

        when(replacements.find(task.id().toString())).thenReturn(Optional.of(operation.complete()));
        service.advance(task);

        assertThat(summary().mergeAt()).contains(clock.instant().plus(Duration.ofHours(1)));
        verify(pullRequests, never()).mergePullRequest(eq(taskRoute), anyLong(), anyString(), anyString());
    }

    @Test
    void replacementPreservesAnExplicitAutoMergeStop()
    {
        service.advance(task);
        service.cancel(task.id().toString());

        service.preparePullRequestReplacement(task.id().toString());
        service.pullRequestReplaced(task.id().toString(), HEAD);
        clock.advance(Duration.ofHours(2));
        service.advance(task);

        assertThat(summary().state()).isEqualTo("CANCELLED");
        verify(pullRequests, never()).mergePullRequest(eq(taskRoute), anyLong(), anyString(), anyString());
    }

    @Test
    void replacementCannotDiscardAnUncertainOrQueuedMerge()
    {
        AutoMerge started = AutoMerge.waiting(task.id().toString(), HEAD, "Ready").started(clock.instant());
        for (AutoMerge current : ImmutableList.of(started, started.ended(AutoMerge.Outcome.FAILED, "Unknown outcome"),
                started.ended(AutoMerge.Outcome.QUEUED, "Queued"), started.ended(AutoMerge.Outcome.MERGED, "Merged"))) {
            rows.put(task.id().toString(), current);

            assertThatThrownBy(() -> service.preparePullRequestReplacement(task.id().toString())).hasMessageContaining("merge has started");
            assertThatThrownBy(() -> service.pullRequestReplaced(task.id().toString(), HEAD)).hasMessageContaining("must not be discarded");
            assertThat(rows.get(task.id().toString())).isEqualTo(current);
        }
    }

    private AutoMergeService.AutoMergeSummary summary()
    {
        return service.summary(task.id().toString(), Optional.of(pullRequest())).orElseThrow();
    }

    private void cache(String head, boolean draft, String mergeableState, PrTimelineEvent... timeline)
    {
        PrRawDetail raw = new PrRawDetail(null, null, "open", "me", null, null, null, null, "Body", ImmutableList.of(), null, ImmutableList.of(), null, draft, true,
                mergeableState, 0, 0, 0, 0, ImmutableList.of(), head, "branch", "main", "b".repeat(40));
        StoredPrDetail detail = new StoredPrDetail(raw, ImmutableList.of(), ImmutableList.copyOf(timeline), ImmutableList.of(), ImmutableList.of(), true);
        when(pullRequests.findStoredDetail(taskRoute)).thenReturn(Optional.of(detail));
    }

    private void withoutWriteAccess()
    {
        StoredPrDetail detail = pullRequests.findStoredDetail(taskRoute).orElseThrow();
        when(pullRequests.findStoredDetail(taskRoute)).thenReturn(Optional.of(new StoredPrDetail(detail.raw(), detail.reviews(), detail.timeline(), detail.checkRuns(),
                detail.unavailableSections(), false)));
    }

    private static AgentTask task()
    {
        TaskId id = TaskId.random();
        TaskWorktree worktree = new TaskWorktree(id, "w1", new RepositoryIdentity("owner", "repo"), Path.of("/managed/worktrees", id.toString()), "shifting/task/" + id,
                "a".repeat(40));
        AgentTask created = created(id, true, "Task", TitleSource.USER, AgentLaneId.CLAUDE_CLI, worktree,
                AgentTaskDefaults.forPermission(AgentPermissionPolicy.AUTO), CREATED);
        return created.withDefaults(created.defaults().withDevelopmentAutomation(new DevelopmentAutomation(true, AutomationLevel.MERGE, Optional.empty())), CREATED);
    }

    private AgentTurn turn()
    {
        AgentTurnSettings turnSettings = new AgentTurnSettings(Optional.empty(), Optional.empty(), AgentPermissionPolicy.AUTO, Duration.ZERO, ImmutableList.of(),
                Optional.empty(), Optional.empty());
        return AgentTurn.accepted(TurnId.random(), task.id(), "request", turnSettings, CREATED).markDeliveryStarted(CREATED)
                .running(new ProviderTurnRef("provider-turn"), Optional.empty());
    }

    private static PrTimelineEvent queueEvent(String event, Instant at, PrTimelinePayload payload)
    {
        return new PrTimelineEvent(1L, event, "github", at, null, payload, Optional.empty());
    }

    private static PullRequest pullRequest()
    {
        return pullRequest("open");
    }

    private static PullRequest pullRequest(String state)
    {
        return new PullRequest(12, REPO, 12, "Task", "me", "https://github.com/owner/repo/pull/12", CREATED, CREATED, PullRequest.Origin.AUTHORED, ImmutableList.of(),
                ImmutableMap.of(), false, null, null, null, ImmutableList.of(), null, 1, 1, 0, state, null, null, null, null, CREATED, "branch", null, null, null, null);
    }

    private final class MemoryStore
            implements AutoMergeStore
    {
        @Override
        public Optional<AutoMerge> find(String taskId)
        {
            return Optional.ofNullable(rows.get(taskId));
        }

        @Override
        public void save(AutoMerge autoMerge)
        {
            rows.put(autoMerge.taskId(), autoMerge);
        }
    }

    private static final class MutableClock
            extends Clock
    {
        private Instant now;

        MutableClock(Instant now)
        {
            this.now = now;
        }

        void advance(Duration duration)
        {
            now = now.plus(duration);
        }

        @Override
        public ZoneId getZone()
        {
            return ZoneId.of("UTC");
        }

        @Override
        public Clock withZone(ZoneId zone)
        {
            return this;
        }

        @Override
        public Instant instant()
        {
            return now;
        }
    }
}
