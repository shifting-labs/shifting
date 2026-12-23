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
package io.github.shiftinglabs.shifting.app.notices;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.agent.core.AgentApproval;
import io.github.shiftinglabs.shifting.agent.core.AgentEventPayload;
import io.github.shiftinglabs.shifting.agent.core.AgentMetrics;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskDefaults;
import io.github.shiftinglabs.shifting.agent.core.AgentTurn;
import io.github.shiftinglabs.shifting.agent.core.AgentTurnSettings;
import io.github.shiftinglabs.shifting.agent.core.ApprovalDecision;
import io.github.shiftinglabs.shifting.agent.core.ApprovalId;
import io.github.shiftinglabs.shifting.agent.core.ApprovalRequest;
import io.github.shiftinglabs.shifting.agent.core.BlobRef;
import io.github.shiftinglabs.shifting.agent.core.DevelopmentAutomation;
import io.github.shiftinglabs.shifting.agent.core.DevelopmentTurnOrigin;
import io.github.shiftinglabs.shifting.agent.core.EventId;
import io.github.shiftinglabs.shifting.agent.core.QueuedAgentInput;
import io.github.shiftinglabs.shifting.agent.core.QueuedInputId;
import io.github.shiftinglabs.shifting.agent.core.RepositoryIdentity;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TaskSummary;
import io.github.shiftinglabs.shifting.agent.core.TaskWorktree;
import io.github.shiftinglabs.shifting.agent.core.TitleSource;
import io.github.shiftinglabs.shifting.agent.core.TurnId;
import io.github.shiftinglabs.shifting.agent.core.TurnState;
import io.github.shiftinglabs.shifting.agent.core.WorktreeMutationClaim;
import io.github.shiftinglabs.shifting.agent.core.store.AgentApprovalStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTurnStore;
import io.github.shiftinglabs.shifting.agent.core.store.QueuedInputStore;
import io.github.shiftinglabs.shifting.agent.spi.AgentApprovalHandler;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.AgentPermissionPolicy;
import io.github.shiftinglabs.shifting.agent.spi.DevelopmentQuestion;
import io.github.shiftinglabs.shifting.agent.spi.DevelopmentResultReport;
import io.github.shiftinglabs.shifting.agent.spi.ProviderAgentEventSource;
import io.github.shiftinglabs.shifting.agent.spi.ProviderApprovalRequest;
import io.github.shiftinglabs.shifting.agent.spi.ProviderTurnRef;
import io.github.shiftinglabs.shifting.agent.spi.TaskPublicationBridge;
import io.github.shiftinglabs.shifting.app.assistant.AssistantDecisions;
import io.github.shiftinglabs.shifting.app.assistant.AssistantPermissions;
import io.github.shiftinglabs.shifting.app.assistant.AssistantSettings;
import io.github.shiftinglabs.shifting.app.config.WriteVersion;
import io.github.shiftinglabs.shifting.app.discussion.ReviewFixService;
import io.github.shiftinglabs.shifting.app.rules.RuleWork;
import io.github.shiftinglabs.shifting.app.service.InMemoryAppSettingsStore;
import io.github.shiftinglabs.shifting.app.service.epic.EpicNextWork;
import io.github.shiftinglabs.shifting.app.service.rules.AgentRule;
import io.github.shiftinglabs.shifting.app.service.rules.AgentRuleService;
import io.github.shiftinglabs.shifting.app.service.rules.InMemoryRuleRunStore;
import io.github.shiftinglabs.shifting.app.service.rules.RuleDefinition;
import io.github.shiftinglabs.shifting.app.workspace.TaskPullRequestOwnership;
import io.github.shiftinglabs.shifting.core.ci.CiAutofixRun;
import io.github.shiftinglabs.shifting.core.ci.CiAutofixRunId;
import io.github.shiftinglabs.shifting.core.ci.CiAutofixStore;
import io.github.shiftinglabs.shifting.core.domain.AgendaTarget;
import io.github.shiftinglabs.shifting.core.domain.Artifact;
import io.github.shiftinglabs.shifting.core.domain.AssistantAssessment;
import io.github.shiftinglabs.shifting.core.domain.AssistantFollow;
import io.github.shiftinglabs.shifting.core.domain.AssistantItem;
import io.github.shiftinglabs.shifting.core.domain.AssistantReport;
import io.github.shiftinglabs.shifting.core.domain.DelegatedPick;
import io.github.shiftinglabs.shifting.core.domain.DiffFile;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.domain.PullRequestDetail;
import io.github.shiftinglabs.shifting.core.domain.PullRequestRef;
import io.github.shiftinglabs.shifting.core.domain.RepoRef;
import io.github.shiftinglabs.shifting.core.domain.RuleAuthorization;
import io.github.shiftinglabs.shifting.core.domain.RuleRun;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.hosting.HostingServer;
import io.github.shiftinglabs.shifting.core.review.AgentReview;
import io.github.shiftinglabs.shifting.core.review.AgentReviewStore;
import io.github.shiftinglabs.shifting.core.review.ReviewAnchor;
import io.github.shiftinglabs.shifting.core.review.ReviewCommit;
import io.github.shiftinglabs.shifting.core.review.ReviewFinding;
import io.github.shiftinglabs.shifting.core.review.ReviewRun;
import io.github.shiftinglabs.shifting.core.review.ReviewRunOverview;
import io.github.shiftinglabs.shifting.core.review.ReviewStep;
import io.github.shiftinglabs.shifting.core.store.ArtifactStore;
import io.github.shiftinglabs.shifting.core.store.AssistantFollowStore;
import io.github.shiftinglabs.shifting.core.store.PullRequestStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static io.github.shiftinglabs.shifting.agent.core.AgentTaskFixtures.created;
import static io.github.shiftinglabs.shifting.app.review.ReviewTestData.pullRequestReview;
import static java.util.Comparator.comparing;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.MockMakers.INLINE;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class TestAppNoticeService
{
    private static final Instant NOW = Instant.parse("2026-09-27T10:00:00Z");
    private static final AgentTurnSettings SETTINGS = new AgentTurnSettings(Optional.empty(), Optional.empty(), AgentPermissionPolicy.AUTO, Duration.ZERO,
            ImmutableList.of(), Optional.empty(), Optional.empty());

    private final AgentTaskStore tasks = mock(AgentTaskStore.class);
    private final AgentTurnStore turns = mock(AgentTurnStore.class);
    private final AgentApprovalStore approvals = mock(AgentApprovalStore.class);
    private final QueuedInputStore queues = mock(QueuedInputStore.class);
    private final AgentReviewStore reviews = mock(AgentReviewStore.class);
    private final PullRequestStore pullRequests = mock(PullRequestStore.class);
    private final TaskPullRequestOwnership ownership = mock(TaskPullRequestOwnership.class);
    private final CiAutofixStore ciRuns = mock(CiAutofixStore.class);
    private final EpicNextWork next = mock(EpicNextWork.class);
    private final ArtifactStore artifacts = mock(ArtifactStore.class);
    private final WorkspaceStore workspaces = mock(WorkspaceStore.class);
    private final TaskWatchdog watchdog = mock(TaskWatchdog.class);
    private final InMemoryAppSettingsStore settings = new InMemoryAppSettingsStore();
    private final InMemoryRuleRunStore ruleRuns = new InMemoryRuleRunStore();
    private final AgentRuleService rules = new AgentRuleService(settings, ruleRuns, new ObjectMapper().findAndRegisterModules(), Clock.fixed(NOW, ZoneOffset.UTC));
    private final AssistantFollowStore follows = mock(AssistantFollowStore.class);
    private final RuleWork ruleWork = mock(RuleWork.class);
    private final ReviewFixService reviewFixes = mock(ReviewFixService.class);
    private final AssistantDecisions decisions = mock(AssistantDecisions.class);
    private final ObjectProvider<AssistantDecisions> decided = decided();
    // The stores are mocks, so a test that changes a review's runs or findings moves their version as the store's write would.
    private final WriteVersion writes = new WriteVersion();
    private final AssistantSettings assistant = new AssistantSettings(new InMemoryAppSettingsStore(), new ObjectMapper());
    private final ToldTasks toldTasks = new ToldTasks(new InMemoryAppSettingsStore(), tasks, follows, Clock.fixed(NOW, ZoneOffset.UTC));
    private final AppNoticeService service = new AppNoticeService(tasks, turns, approvals, queues, reviews, pullRequests, ownership, ciRuns, next, artifacts, workspaces,
            watchdog, rules, ruleWork, follows, reviewFixes, decided, writes, assistant, toldTasks);
    private final AgentTask task = created(TaskId.random(), Optional.of("workspace"), true, "Fix recovery", new AgentLaneId("codex"),
            new RepositoryIdentity("owner", "repo"), Path.of("/tmp/notice-worktree"), AgentTaskDefaults.forPermission(AgentPermissionPolicy.AUTO), NOW);

    @Test
    void asksToMoveUpARuleWhoseRecordAllowsIt()
    {
        show(task);
        String id = rules.add("""
                ---
                name: Review PRs that need me
                when: review-requested
                does: review
                agrees-when: reviewed
                ---
                Review it.
                """).getFirst().id();
        for (int i = 1; i <= 10; i++) {
            ruleRuns.save(RuleRun.observed(id, "pr:" + i + ":requested:0", "acme/warehouse#" + i, "Change " + i, NOW.plusSeconds(i)).decide(RuleRun.Verdict.AGREED));
        }
        assertThat(service.alerts()).singleElement().satisfies(notice -> {
            assertThat(notice.id()).isEqualTo("rule:" + id + ":" + NOW.toEpochMilli());
            assertThat(notice.kind()).isEqualTo(AppNotice.Kind.QUESTION);
            assertThat(notice.taskId()).isEqualTo("rule:" + id + ":suggest:REVIEW");
            assertThat(notice.title()).isEqualTo("Review PRs that need me");
            assertThat(notice.message()).isEqualTo("Agreed 10 of 10 times. Move it to Suggest?");
            assertThat(notice.occurredAt()).isEqualTo(NOW.plusSeconds(10));
        });
        assertThat(service.current()).isEmpty();
    }

    @Test
    void asksToActivateAReviewRuleWhoseSuggestionsWereUsedAsWritten()
    {
        show(task);
        String id = rules.add("""
                ---
                name: Review PRs that need me
                when: review-requested
                does: review
                agrees-when: reviewed
                ---
                Review it.
                """).getFirst().id();
        for (int i = 1; i <= 10; i++) {
            ruleRuns.save(RuleRun.observed(id, "pr:" + i + ":requested:0", "acme/warehouse#" + i, "Change " + i, NOW.plusSeconds(i)).decide(RuleRun.Verdict.AGREED));
        }
        rules.moveUp(id);
        for (int i = 11; i <= 20; i++) {
            ruleRuns.save(RuleRun.suggested(id, "pr:" + i + ":requested:0", "acme/warehouse#" + i, "Change " + i, NOW.plusSeconds(i)).decide(RuleRun.Verdict.AGREED));
        }

        assertThat(service.alerts()).singleElement().satisfies(notice -> {
            assertThat(notice.id()).isEqualTo("rule:" + id + ":activate:" + NOW.toEpochMilli());
            assertThat(notice.kind()).isEqualTo(AppNotice.Kind.QUESTION);
            assertThat(notice.taskId()).isEqualTo("rule:" + id + ":activate:REVIEW");
            assertThat(notice.title()).isEqualTo("Review PRs that need me");
            assertThat(notice.message()).isEqualTo("Used as written 10 of 10 times. Activate it?");
            assertThat(notice.occurredAt()).isEqualTo(NOW.plusSeconds(20));
        });
    }

    @Test
    void asksToActivateARuleThatOnlyActsFromWhatItWatched()
    {
        show(task);
        String id = rules.list().stream().filter(rule -> rule.rule().action() == RuleDefinition.Action.FIX).findFirst().orElseThrow().id();
        for (int i = 1; i <= 10; i++) {
            ruleRuns.save(RuleRun.observed(id, "pr:" + i + ":chore:failing:0", "acme/warehouse#" + i, "Change " + i, NOW.plusSeconds(i))
                    .decide(i == 4 ? RuleRun.Verdict.DISAGREED : RuleRun.Verdict.AGREED));
        }

        assertThat(service.alerts()).singleElement().satisfies(notice -> {
            assertThat(notice.taskId()).isEqualTo("rule:" + id + ":act:FIX");
            assertThat(notice.message()).isEqualTo("Agreed 9 of 10 times. Activate it?");
        });
    }

    private ObjectProvider<AssistantDecisions> decided()
    {
        DefaultListableBeanFactory factory = new DefaultListableBeanFactory();
        factory.registerSingleton("decisions", decisions);
        return factory.getBeanProvider(AssistantDecisions.class);
    }

    @Test
    void asksToMoveUpAKindOfDecisionTheUserAgreedWithFiveTimesInARow()
    {
        when(decisions.offers()).thenReturn(ImmutableList.of(new AssistantDecisions.Offer(DelegatedPick.Kind.REVIEW_REPLIES, AssistantDecisions.Level.ACT,
                Instant.EPOCH, NOW)));

        assertThat(service.alerts()).singleElement().satisfies(notice -> {
            assertThat(notice.id()).isEqualTo("decide:REVIEW_REPLIES:ACT:0");
            assertThat(notice.kind()).isEqualTo(AppNotice.Kind.QUESTION);
            assertThat(notice.taskId()).isEqualTo("decide:REVIEW_REPLIES:ACT");
            assertThat(notice.title()).isEqualTo("Review replies");
            assertThat(notice.message()).isEqualTo("Agreed with you 5 times in a row. Let it decide these for you?");
            assertThat(notice.delivery()).isEqualTo(AssistantReport.Delivery.PASSIVE);
            assertThat(notice.occurredAt()).isEqualTo(NOW);
        });
    }

    @Test
    void asksAboutARulesFinishedWorkInPlaceOfItsTasksOwnResult()
            throws Exception
    {
        show(task, turn().finish(TurnState.COMPLETED, AgentMetrics.empty(), Optional.empty(), NOW.plusSeconds(10)));
        settings.put("agent.rules", new ObjectMapper().findAndRegisterModules().writeValueAsString(ImmutableList.of(new AgentRule("rule-1", """
                ---
                name: Start work on assigned issues
                when: issue-assigned
                does: task
                agrees-when: started-task
                ---
                Draft a plan.
                """, AgentRule.Mode.SUGGEST, false, NOW.minusSeconds(60), Optional.empty(), 0))));
        RuleRun run = RuleRun.suggested("rule-1", "issue:900:github.com", "acme/warehouse#12", "Fix the importer", NOW).started("task:" + task.id());
        ruleRuns.save(run);
        when(ruleWork.resultTask(run)).thenReturn(Optional.of(task.id().toString()));

        assertThat(service.alerts()).singleElement().satisfies(notice -> {
            assertThat(notice.id()).isEqualTo("rule-result:rule-1:issue:900:github.com");
            assertThat(notice.kind()).isEqualTo(AppNotice.Kind.QUESTION);
            assertThat(notice.taskId()).isEqualTo(task.id().toString());
            assertThat(notice.message()).isEqualTo("Start work on assigned issues · committed on this Mac; nothing is pushed until you do");
        });
        assertThat(service.current()).singleElement().extracting(AppNotice::kind).isEqualTo(AppNotice.Kind.TURN_FINISHED);
    }

    @ParameterizedTest
    @EnumSource(value = RuleRun.Outcome.class, names = {"MERGED", "QUEUED", "UNKNOWN"})
    void automaticMergeOutcomesOpenTheRealPullRequestWithoutInventingATask(RuleRun.Outcome outcome)
    {
        Workspace workspace = mock(Workspace.class, withSettings().mockMaker(INLINE));
        when(workspace.id()).thenReturn("workspace");
        when(workspace.server()).thenReturn(HostingServer.GITHUB_COM);
        when(workspace.monitoredRepository()).thenReturn(RepoRef.of("owner", "repo"));
        when(workspaces.findAll()).thenReturn(ImmutableList.of(workspace));
        when(pullRequests.findById(58L)).thenReturn(Optional.of(linked(false, PullRequestDetail.CiStatus.PASSING, "open")));
        RuleRun run = RuleRun.automatic(new RuleAuthorization("rule-merge", "Merge approved green PRs", 4), "pr:58:ready:head", "owner/repo#58", "Fix recovery", NOW)
                .finished(outcome);
        ruleRuns.save(run);

        assertThat(service.alerts()).singleElement().satisfies(notice -> {
            assertThat(notice.id()).contains("rule-action:rule-merge:").endsWith(":" + outcome.name());
            assertThat(notice.taskId()).isEqualTo("rule:rule-merge");
            assertThat(notice.workspaceId()).isEqualTo("workspace");
            assertThat(notice.pullRequest()).contains("owner/repo#58");
            assertThat(notice.ruleRun()).contains(run);
            assertThat(notice.kind()).isEqualTo(outcome == RuleRun.Outcome.UNKNOWN ? AppNotice.Kind.FAILURE : AppNotice.Kind.TURN_FINISHED);
            if (outcome == RuleRun.Outcome.QUEUED) {
                assertThat(notice.message()).isEqualTo("Waiting in the merge queue");
            }
        });
        verify(tasks, never()).find(any());
    }

    @Test
    void anUnknownPrivateReviewWithoutATaskStillLeavesAnActionableReceipt()
    {
        Workspace workspace = mock(Workspace.class, withSettings().mockMaker(INLINE));
        when(workspace.id()).thenReturn("workspace");
        when(workspace.server()).thenReturn(HostingServer.GITHUB_COM);
        when(workspace.monitoredRepository()).thenReturn(RepoRef.of("owner", "repo"));
        when(workspaces.findAll()).thenReturn(ImmutableList.of(workspace));
        when(pullRequests.findById(58L)).thenReturn(Optional.of(linked(false, PullRequestDetail.CiStatus.PASSING, "open")));
        RuleRun run = RuleRun.automatic(new RuleAuthorization("rule-review", "Review changes to my lines", 2), "pr:58:head:abc", "owner/repo#58", "Fix recovery", NOW)
                .skip("Stopped before the review could be linked; inspect existing work before retrying").finished(RuleRun.Outcome.UNKNOWN);
        ruleRuns.save(run);

        assertThat(service.alerts()).singleElement().satisfies(notice -> {
            assertThat(notice.kind()).isEqualTo(AppNotice.Kind.FAILURE);
            assertThat(notice.message()).contains("inspect existing work before retrying");
            assertThat(notice.ruleRun()).contains(run);
            assertThat(notice.pullRequest()).contains("owner/repo#58");
        });
        verify(tasks, never()).find(any());
    }

    @Test
    void anOldPendingRuleFailureStillAlertsWhenItHasLeftTheRecentHistoryWindow()
    {
        Workspace workspace = mock(Workspace.class, withSettings().mockMaker(INLINE));
        when(workspace.id()).thenReturn("workspace");
        when(workspace.server()).thenReturn(HostingServer.GITHUB_COM);
        when(workspace.monitoredRepository()).thenReturn(RepoRef.of("owner", "repo"));
        when(workspaces.findAll()).thenReturn(ImmutableList.of(workspace));
        when(pullRequests.findById(58L)).thenReturn(Optional.of(linked(false, PullRequestDetail.CiStatus.PASSING, "open")));
        RuleRun pending = RuleRun.automatic(new RuleAuthorization("rule-review", "Review changes to my lines", 2), "pr:58:head:old", "owner/repo#58", "Fix recovery",
                NOW.minus(Duration.ofDays(90))).skip("Inspect the interrupted review before retrying").finished(RuleRun.Outcome.UNKNOWN);
        AgentRuleService retainedRules = mock(AgentRuleService.class);
        when(retainedRules.recentRuns()).thenReturn(ImmutableList.of());
        when(retainedRules.pendingRuns()).thenReturn(ImmutableList.of(pending));
        AppNoticeService retained = new AppNoticeService(tasks, turns, approvals, queues, reviews, pullRequests, ownership, ciRuns, next, artifacts, workspaces,
                watchdog, retainedRules, ruleWork, follows, reviewFixes, decided, writes, assistant, toldTasks);

        assertThat(retained.alerts()).singleElement().satisfies(notice -> {
            assertThat(notice.kind()).isEqualTo(AppNotice.Kind.FAILURE);
            assertThat(notice.ruleRun()).contains(pending);
            assertThat(notice.message()).contains("Inspect the interrupted review");
        });
        show(task, turn().finish(TurnState.COMPLETED, AgentMetrics.empty(), Optional.empty(), NOW.plusSeconds(10)));
        RuleRun linked = pending.started("review:review-1");
        when(retainedRules.pendingRuns()).thenReturn(ImmutableList.of(linked));
        when(ruleWork.resultTask(linked)).thenReturn(Optional.of(task.id().toString()));
        assertThat(retained.alerts()).singleElement().satisfies(notice -> {
            assertThat(notice.kind()).isEqualTo(AppNotice.Kind.RECOVERY);
            assertThat(notice.ruleRun()).contains(linked);
            assertThat(notice.ruleRun().orElseThrow().outcome()).contains(RuleRun.Outcome.UNKNOWN);
            assertThat(notice.message()).contains("not been confirmed");
        });
    }

    @Test
    void followedTasksRetainTheRuleThatStartedTheirWork()
    {
        AgentTurn turn = turn();
        show(task, turn.finish(TurnState.COMPLETED, AgentMetrics.empty(), Optional.empty(), NOW.plusSeconds(10)));
        when(tasks.find(task.id())).thenReturn(Optional.of(task));
        when(reviews.listOpenReviews()).thenReturn(ImmutableList.of(pullRequestReview("review-1", "workspace", "owner/repo", 58, task.id().toString(), NOW)));
        RuleRun run = RuleRun.automatic(new RuleAuthorization("rule-1", "Review changes to my lines", 3), "pr:58:head:abc", "owner/repo#58", "Fix recovery", NOW)
                .started("review:review-1");
        ruleRuns.save(run);
        when(ruleWork.resultTask(run)).thenReturn(Optional.of(task.id().toString()));

        assertThat(service.current(ImmutableList.of(task.id()))).singleElement()
                .satisfies(notice -> assertThat(notice.ruleRun()).contains(run.finished(RuleRun.Outcome.RESULT_READY)));
        assertThat(service.alerts()).singleElement().satisfies(notice -> {
            assertThat(notice.delivery()).isEqualTo(AssistantReport.Delivery.PASSIVE);
            assertThat(notice.report().orElseThrow().state()).isEqualTo(AssistantReport.State.PROGRESS);
            assertThat(notice.ruleRun().orElseThrow().authorization()).contains(run.authorization().orElseThrow());
        });

        show(task, turn.finish(TurnState.FAILED, AgentMetrics.empty(), Optional.of("Provider failed"), NOW.plusSeconds(10)));
        assertThat(service.current(ImmutableList.of(task.id()))).singleElement().satisfies(notice -> assertThat(notice.ruleRun()).contains(run.finished(RuleRun.Outcome.FAILED)));
        assertThat(service.alerts()).singleElement().satisfies(notice -> assertThat(notice.ruleRun()).contains(run.finished(RuleRun.Outcome.FAILED)));
    }

    @ParameterizedTest
    @EnumSource(value = RuleRun.Outcome.class, names = {"UNKNOWN", "STARTING"})
    void anUnconfirmedRuleUpdateCannotPresentTheLinkedTasksOldResultAsSuccess(RuleRun.Outcome outcome)
    {
        show(task, turn().finish(TurnState.COMPLETED, AgentMetrics.empty(), Optional.empty(), NOW.plusSeconds(10)));
        when(tasks.find(task.id())).thenReturn(Optional.of(task));
        RuleRun run = RuleRun.automatic(new RuleAuthorization("rule-1", "Review changes to my lines", 3), "pr:58:head:new", "owner/repo#58", "Fix recovery", NOW.plusSeconds(20))
                .started("review:review-1").finished(outcome);
        RuleRun earlier = RuleRun.automatic(run.authorization().orElseThrow(), "pr:58:head:old", run.subject(), run.title(), NOW)
                .started("review:review-1").finished(RuleRun.Outcome.STARTED);
        when(follows.follows()).thenReturn(ImmutableList.of(AssistantFollow.ruleReview(task.id().toString(), NOW, "Review changes to my lines", earlier)));
        ruleRuns.save(run);
        when(ruleWork.resultTask(run)).thenReturn(Optional.of(task.id().toString()));
        assertThat(service.current(ImmutableList.of(task.id()))).singleElement().satisfies(notice -> {
            assertThat(notice.kind()).isEqualTo(AppNotice.Kind.RECOVERY);
            assertThat(notice.ruleRun()).contains(run);
            assertThat(notice.message()).contains("not been confirmed");
        });
        assertThat(service.alerts()).singleElement().satisfies(notice -> {
            assertThat(notice.kind()).isEqualTo(AppNotice.Kind.RECOVERY);
            assertThat(notice.ruleRun().orElseThrow().outcome()).contains(outcome);
        });
    }

    @Test
    void followedResultsRemainVisibleWhileAssessmentAndDeliveryStayQuiet()
    {
        show(task, turn().finish(TurnState.COMPLETED, AgentMetrics.empty(), Optional.empty(), NOW.plusSeconds(10)));
        AppNotice notice = service.current().getFirst();
        assertThat(service.alerts()).singleElement().satisfies(alert -> {
            assertThat(alert.id()).isEqualTo(notice.id());
            assertThat(alert.delivery()).isEqualTo(AssistantReport.Delivery.PASSIVE);
        });
        when(follows.followsTask(task.id().toString())).thenReturn(true);
        assertThat(service.alerts()).singleElement().satisfies(alert ->
                assertThat(alert.delivery()).isEqualTo(AssistantReport.Delivery.PASSIVE));
        String source = notice.summaryLine();
        AssistantReport report = new AssistantReport(AssistantReport.State.RESULT_READY, notice.id(), AgendaTarget.of(AgendaTarget.Kind.TASK, "workspace", task.id().toString()),
                Optional.empty(), Optional.empty(), ImmutableList.of(), ImmutableList.of(), Optional.empty()).assessed("The fix passed its observed checks.");
        AssistantItem item = new AssistantItem("assessment", "conversation", NOW, AssistantItem.Kind.REPORT, source, ImmutableList.of(), Optional.empty(),
                Optional.empty(), ImmutableMap.of(), false, Optional.empty(), Optional.empty(), Optional.empty(), Optional.of(report), Optional.empty(),
                Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty());
        AssistantAssessment job = new AssistantAssessment(item.id(), item.conversationId(), task.id().toString(), "fingerprint", item, "Fix recovery", true, false,
                AssistantAssessment.State.QUEUED);
        when(follows.result(task.id().toString(), notice.id(), source)).thenReturn(Optional.of(job));
        assertThat(service.alerts()).singleElement().satisfies(alert ->
                assertThat(alert.delivery()).isEqualTo(AssistantReport.Delivery.PASSIVE));
        when(follows.result(task.id().toString(), notice.id(), source)).thenReturn(Optional.of(job.ended(AssistantAssessment.State.QUIET)));
        assertThat(service.alerts()).singleElement().satisfies(alert ->
                assertThat(alert.delivery()).isEqualTo(AssistantReport.Delivery.PASSIVE));
        when(follows.result(task.id().toString(), notice.id(), source)).thenReturn(Optional.of(job.assessed(report, AssistantAssessment.State.PUBLISHED)));
        assertThat(service.alerts()).singleElement().satisfies(alert -> {
            assertThat(alert.id()).isEqualTo(notice.id());
            assertThat(alert.message()).isEqualTo("The fix passed its observed checks.");
        });
    }

    @Test
    void automaticReviewsWaitForAssessmentAndKeepTheirFullReviewLinkBeyondRecentHistory()
    {
        AgentReview review = automaticReview();
        AgentTurn done = turn().finish(TurnState.COMPLETED, AgentMetrics.empty(), Optional.empty(), NOW.plusSeconds(10));
        ReviewRun run = reviewRun(review, ReviewRun.State.ACCEPTED).withTurn(done.id().toString(), NOW.plusSeconds(10));
        show(task, done);
        showRuns(review, run);
        when(tasks.listRecent(200)).thenReturn(ImmutableList.of());
        when(tasks.listLive()).thenReturn(ImmutableList.of());
        AppNotice notice = service.current(ImmutableList.of(task.id())).getFirst();
        assertThat(notice.id()).startsWith("review-result:run:0:");
        assertThat(notice.ruleRun().orElseThrow().outcome()).contains(RuleRun.Outcome.RESULT_READY);
        assertThat(service.alerts()).singleElement().satisfies(alert ->
                assertThat(alert.delivery()).isEqualTo(AssistantReport.Delivery.PASSIVE));

        AssistantReport report = new AssistantReport(AssistantReport.State.RESULT_READY, notice.id(), AgendaTarget.of(AgendaTarget.Kind.REVIEW, "workspace", review.id()),
                Optional.empty(), Optional.empty(), ImmutableList.of(), ImmutableList.of(), Optional.empty());
        AssistantAssessment job = new AssistantAssessment("review-assessment", Optional.empty(), task.id().toString(), "fingerprint", NOW,
                notice.summaryLine(), report, "Review changes to my lines", true, false, AssistantAssessment.State.QUEUED);
        when(follows.result(task.id().toString(), notice.id(), notice.summaryLine())).thenReturn(Optional.of(job));
        assertThat(service.alerts()).singleElement().satisfies(alert ->
                assertThat(alert.delivery()).isEqualTo(AssistantReport.Delivery.PASSIVE));
        when(follows.result(task.id().toString(), notice.id(), notice.summaryLine())).thenReturn(Optional.of(job.ended(AssistantAssessment.State.QUIET)));
        assertThat(service.alerts()).singleElement().satisfies(alert ->
                assertThat(alert.delivery()).isEqualTo(AssistantReport.Delivery.PASSIVE));

        String summary = "The recovery change can leave stale state after an interrupted write. Check the write-then-retry test before approving.";
        when(follows.result(task.id().toString(), notice.id(), notice.summaryLine()))
                .thenReturn(Optional.of(job.assessed(report.assessed(summary), AssistantAssessment.State.PUBLISHED)));
        assertThat(service.alerts()).singleElement().satisfies(alert -> {
            assertThat(alert.id()).isEqualTo(notice.id());
            assertThat(alert.message()).isEqualTo(summary);
            assertThat(alert.reviewId()).contains(review.id());
            assertThat(alert.pullRequest()).contains("owner/repo#42");
            assertThat(alert.ruleRun()).contains(notice.ruleRun().orElseThrow());
            assertThat(alert.ruleRun().orElseThrow().authorization().orElseThrow().ruleName()).isEqualTo("Review changes to my lines");
        });

        when(follows.result(task.id().toString(), notice.id(), notice.summaryLine()))
                .thenReturn(Optional.of(job.assessed(report.assessed(summary.repeat(12)), AssistantAssessment.State.PUBLISHED)));
        assertThat(service.alerts()).singleElement().satisfies(alert -> {
            assertThat(alert.message().length()).isLessThanOrEqualTo(1000);
            assertThat(alert.message()).startsWith(summary).endsWith("…");
            assertThat(alert.reviewId()).contains(review.id());
            assertThat(alert.id()).isEqualTo(notice.id());
        });
    }

    @Test
    void automaticReviewsSuppressAnAcceptedOldHeadAndAnActiveRun()
    {
        AgentReview review = automaticReview();
        show(task, turn().finish(TurnState.COMPLETED, AgentMetrics.empty(), Optional.empty(), NOW.plusSeconds(10)));
        showRuns(review, reviewRun(review, ReviewRun.State.ACCEPTED));
        assertThat(service.current()).hasSize(1);

        when(reviews.listOpenReviews()).thenReturn(ImmutableList.of(review.withObservedHead("new-head", NOW.plusSeconds(20))));
        assertThat(service.current()).isEmpty();
        assertThat(service.alerts()).isEmpty();

        when(reviews.listOpenReviews()).thenReturn(ImmutableList.of(review));
        showRuns(review, reviewRun(review, ReviewRun.State.RUNNING));
        assertThat(service.current()).isEmpty();
        assertThat(service.alerts()).isEmpty();
        verify(follows, never()).result(any(), any(), any());
    }

    @Test
    void resolvingAFindingCannotReuseTheEarlierPublishedWarning()
    {
        AgentReview review = automaticReview();
        show(task);
        showRuns(review, reviewRun(review, ReviewRun.State.ACCEPTED));
        ReviewFinding finding = new ReviewFinding("finding", review.id(), "run", 1, "Stale recovery state", "An interrupted write leaves the prior state.",
                Optional.empty(), Optional.of("P1"), Optional.empty(), ImmutableList.of(), 1, ReviewFinding.State.OPEN, Optional.empty(), "head", false, 0, NOW, NOW,
                ImmutableList.of(), ReviewFinding.Origin.AUTOMATIC, Optional.empty());
        when(reviews.listFindings(review.id())).thenReturn(ImmutableList.of(finding));
        AppNotice original = service.current(ImmutableList.of(task.id())).getFirst();
        AssistantReport warning = new AssistantReport(AssistantReport.State.RESULT_READY, original.id(), AgendaTarget.of(AgendaTarget.Kind.REVIEW, "workspace", review.id()),
                Optional.empty(), Optional.empty(), ImmutableList.of(), ImmutableList.of(), Optional.empty())
                .assessed("Review the stale recovery state before approving.");
        AssistantAssessment published = new AssistantAssessment("warning", Optional.empty(), task.id().toString(), "fingerprint", NOW,
                original.summaryLine(), warning, "Review changes to my lines", true, false, AssistantAssessment.State.PUBLISHED);
        when(follows.result(task.id().toString(), original.id(), original.summaryLine())).thenReturn(Optional.of(published));
        assertThat(service.alerts()).singleElement().extracting(AppNotice::message).isEqualTo(warning.assessment().orElseThrow());

        when(reviews.listFindings(review.id())).thenReturn(ImmutableList.of(finding.withState(ReviewFinding.State.RESOLVED, Optional.empty(), NOW.plusSeconds(20)).withVersion(1)));
        AppNotice resolved = service.current(ImmutableList.of(task.id())).getFirst();
        assertThat(resolved.id()).isNotEqualTo(original.id());
        assertThat(service.alerts()).singleElement().satisfies(alert ->
                assertThat(alert.delivery()).isEqualTo(AssistantReport.Delivery.PASSIVE));
        AssistantReport noAction = new AssistantReport(AssistantReport.State.RESULT_READY, resolved.id(), warning.target(), Optional.empty(), Optional.empty(), ImmutableList.of(),
                ImmutableList.of(), Optional.empty()).assessed("The finding has already been resolved.");
        AssistantAssessment quiet = new AssistantAssessment("resolved", Optional.empty(), task.id().toString(), "resolved-fingerprint", NOW.plusSeconds(20),
                resolved.summaryLine(), noAction, "Review changes to my lines", true, false, AssistantAssessment.State.QUIET);
        when(follows.result(task.id().toString(), resolved.id(), resolved.summaryLine())).thenReturn(Optional.of(quiet));
        assertThat(service.alerts()).singleElement().satisfies(alert ->
                assertThat(alert.delivery()).isEqualTo(AssistantReport.Delivery.PASSIVE));
    }

    @ParameterizedTest
    @EnumSource(value = ReviewRun.State.class, names = {"INCOMPLETE", "STOPPED", "FAILED"})
    void anIncompleteAutomaticReviewNeedsAttentionWithoutWaitingForAssessment(ReviewRun.State state)
    {
        AgentReview review = automaticReview();
        show(task, turn().finish(TurnState.COMPLETED, AgentMetrics.empty(), Optional.empty(), NOW.plusSeconds(10)));
        showRuns(review, reviewRun(review, state));

        assertThat(service.alerts()).singleElement().satisfies(alert -> {
            assertThat(alert.id()).isEqualTo("review-stopped:run");
            assertThat(alert.kind()).isEqualTo(AppNotice.Kind.FAILURE);
            assertThat(alert.message()).contains("did not finish", "provisional");
            assertThat(alert.reviewId()).contains(review.id());
            assertThat(alert.ruleRun().orElseThrow().outcome()).contains(RuleRun.Outcome.FAILED);
        });
        verify(follows, never()).result(any(), any(), any());
    }

    @Test
    void aCarriedAcceptedReviewHasAStableResultWithoutANewProviderTurn()
    {
        AgentReview review = automaticReview();
        show(task);
        showRuns(review, reviewRun(review, ReviewRun.State.ACCEPTED));
        AppNotice carried = service.current(ImmutableList.of(task.id())).getFirst();
        assertThat(carried.id()).startsWith("review-result:run:0:");
        assertThat(carried.turnId()).isEmpty();
        AssistantReport report = new AssistantReport(AssistantReport.State.RESULT_READY, carried.id(), AgendaTarget.of(AgendaTarget.Kind.REVIEW, "workspace", review.id()),
                Optional.empty(), Optional.empty(), ImmutableList.of(), ImmutableList.of(), Optional.empty());
        AssistantAssessment quiet = new AssistantAssessment("carried-assessment", Optional.empty(), task.id().toString(), "fingerprint", NOW,
                carried.summaryLine(), report, "Review changes to my lines", true, false, AssistantAssessment.State.QUIET);
        when(follows.result(task.id().toString(), carried.id(), carried.summaryLine())).thenReturn(Optional.of(quiet));
        assertThat(service.alerts()).singleElement().satisfies(alert ->
                assertThat(alert.delivery()).isEqualTo(AssistantReport.Delivery.PASSIVE));

        show(task, turnAt(NOW.plusSeconds(20)).finish(TurnState.COMPLETED, AgentMetrics.empty(), Optional.empty(), NOW.plusSeconds(30)));
        assertThat(service.current()).singleElement().satisfies(notice -> {
            assertThat(notice.id()).isEqualTo(carried.id());
            assertThat(notice.summaryLine()).isEqualTo(carried.summaryLine());
            assertThat(notice.occurredAt()).isEqualTo(carried.occurredAt());
        });
        assertThat(service.alerts()).singleElement().satisfies(alert ->
                assertThat(alert.delivery()).isEqualTo(AssistantReport.Delivery.PASSIVE));

        ReviewRun explanation = new ReviewRun("explanation", review.id(), 2, ReviewRun.Scope.FULL, "main", "base", "base", "new-head", Optional.empty(), Optional.empty(),
                ImmutableList.of(), ImmutableList.of(), ImmutableList.of(), ReviewRun.State.ACCEPTED, Optional.empty(), Optional.empty(),
                ImmutableList.of(new ReviewStep(1, ReviewStep.Kind.EXPLAIN, false, Optional.empty(), Optional.empty())), false, ImmutableMap.of(), ImmutableMap.of(),
                ImmutableList.of(),
                Optional.empty(), 0, NOW, NOW.plusSeconds(40),
                Optional.of(NOW.plusSeconds(40)));
        showRuns(review, reviewRun(review, ReviewRun.State.ACCEPTED), explanation);
        when(reviews.listOpenReviews()).thenReturn(ImmutableList.of(review.withObservedHead("new-head", NOW.plusSeconds(40))));
        assertThat(service.current()).isEmpty();
        assertThat(service.alerts()).isEmpty();
    }

    @Test
    void aCardTheAssistantIsReadingRaisesNoNoticeUntilTheReadEnds()
    {
        AgentTurn active = turn();
        show(task, active);
        approval(active, ImmutableList.of("push_task_branch"), "Push bbbbbbbbbbbb");
        ApprovalId card = approvals.listPending().getFirst().request().id();

        // No write tells a poll that a card is held or back, or that a turn looks stuck.
        int before = service.unsaved();
        service.hold(card);
        assertThat(service.unsaved()).isNotEqualTo(before);
        assertThat(service.current()).noneMatch(notice -> notice.kind() == AppNotice.Kind.APPROVAL);
        service.release(card);
        assertThat(service.unsaved()).isEqualTo(before);
        when(watchdog.stuck()).thenReturn(ImmutableMap.of(active.id(), new TaskWatchdog.Stuck("Quiet 12 min", NOW)));
        assertThat(service.unsaved()).isNotEqualTo(before);
        assertThat(service.current()).singleElement().extracting(AppNotice::kind).isEqualTo(AppNotice.Kind.APPROVAL);
    }

    @Test
    void followingNeverDelaysAnApprovalQuestionFailureOrRecoveryAlert()
    {
        when(follows.followsTask(task.id().toString())).thenReturn(true);
        AgentTurn active = turn();
        show(task, active);
        approval(active, ImmutableList.of("mvn verify"), "Run the tests");
        assertThat(service.alerts()).singleElement().extracting(AppNotice::kind).isEqualTo(AppNotice.Kind.APPROVAL);
        approval(active, ImmutableList.of("AskUserQuestion"), "Which branch?");
        assertThat(service.alerts()).singleElement().extracting(AppNotice::kind).isEqualTo(AppNotice.Kind.QUESTION);
        when(approvals.listPending()).thenReturn(ImmutableList.of());
        show(task, active.finish(TurnState.FAILED, AgentMetrics.empty(), Optional.of("Provider failed"), NOW.plusSeconds(10)));
        assertThat(service.alerts()).singleElement().extracting(AppNotice::kind).isEqualTo(AppNotice.Kind.FAILURE);
        show(task.claimWorktreeMutation(WorktreeMutationClaim.recovery("launch", NOW), NOW),
                active.finish(TurnState.COMPLETED, AgentMetrics.empty(), Optional.empty(), NOW.plusSeconds(10)));
        assertThat(service.alerts()).singleElement().extracting(AppNotice::kind).isEqualTo(AppNotice.Kind.RECOVERY);
        verify(follows, never()).result(any(), any(), any());
    }

    @Test
    void finishesOnlyWhenTheTaskIsSettledAndCoalescesFailuresWithPausedMessages()
    {
        AgentTurn turn = turn();
        show(task, turn.finish(TurnState.COMPLETED, AgentMetrics.empty(), Optional.empty(), NOW.plusSeconds(10)));
        assertThat(service.current()).singleElement().satisfies(notice -> {
            assertThat(notice.kind()).isEqualTo(AppNotice.Kind.TURN_FINISHED);
            assertThat(notice.turnId()).contains(turn.id().toString());
            assertThat(notice.reviewId()).isEmpty();
            assertThat(notice.title()).isEqualTo(task.title());
            assertThat(notice.pullRequest()).isEmpty();
            assertThat(notice.pullRequestTitle()).isEmpty();
            assertThat(notice.branch()).isEmpty();
            assertThat(notice.changes()).isEmpty();
        });
        show(task.withDevelopmentContinuation(true, NOW), turn.finish(TurnState.COMPLETED, AgentMetrics.empty(), Optional.empty(), NOW.plusSeconds(10)));
        assertThat(service.current()).isEmpty();
        show(task, turn.finish(TurnState.FAILED, AgentMetrics.empty(), Optional.of("Sign in required"), NOW.plusSeconds(10)));
        paused(QueuedAgentInput.State.PAUSED);
        assertThat(service.current()).singleElement().satisfies(notice -> {
            assertThat(notice.kind()).isEqualTo(AppNotice.Kind.FAILURE);
            assertThat(notice.message()).contains("Sign in required", "Queued messages are paused");
        });
        show(task, turn.finish(TurnState.CANCELLED, AgentMetrics.empty(), Optional.of("Stopped by user"), NOW.plusSeconds(10)));
        when(queues.listQueued(task.id())).thenReturn(ImmutableList.of());
        assertThat(service.current()).isEmpty();
    }

    @Test
    void aFinishedDevelopmentTurnNamesItsPullRequestAndWhereItStandsRatherThanReady()
    {
        show(task, turn().finish(TurnState.COMPLETED, AgentMetrics.empty(), Optional.empty(), NOW.plusSeconds(10)));
        when(ownership.linkedPullRequest(any())).thenReturn(Optional.of(linked(true, PullRequestDetail.CiStatus.PENDING, "open")));
        assertThat(service.current()).singleElement().satisfies(notice -> {
            assertThat(notice.kind()).isEqualTo(AppNotice.Kind.TURN_FINISHED);
            assertThat(notice.pullRequest()).contains("owner/repo#58");
            assertThat(notice.pullRequestTitle()).isEmpty();
            assertThat(notice.message()).isEqualTo("Draft PR #58 · checks running");
        });
        when(ownership.linkedPullRequest(any())).thenReturn(Optional.of(linked(false, PullRequestDetail.CiStatus.FAILING, "open")));
        assertThat(service.current()).singleElement().extracting(AppNotice::message).isEqualTo("PR #58 · checks failing");
        when(ownership.linkedPullRequest(any())).thenReturn(Optional.of(linked(false, null, "open")));
        assertThat(service.current()).singleElement().extracting(AppNotice::message).isEqualTo("PR #58");
        when(ownership.linkedPullRequest(any())).thenReturn(Optional.of(linked(false, PullRequestDetail.CiStatus.PASSING, "merged")));
        assertThat(service.current()).singleElement().extracting(AppNotice::message).isEqualTo("PR #58 merged");
    }

    @Test
    void aForkTasksNoticeNamesTheRepositoryItsPullRequestIsIn()
    {
        AgentTask fork = created(task.id(), task.workspaceId(), true, task.title(), task.laneId(), new RepositoryIdentity("fork-owner", "repo"), task.worktree(),
                task.defaults(), NOW);
        RepoRef upstream = RepoRef.of("owner", "repo");
        when(workspaces.findById("workspace")).thenReturn(Optional.of(new Workspace("workspace", "repo", 1, RepoRef.of("fork-owner", "repo"), Optional.of(2L),
                Optional.of(upstream), 2, upstream, Workspace.Topology.FORK, "main", "https://github.com/fork-owner/repo.git", Optional.of("main"),
                Optional.of("https://github.com/owner/repo.git"), "/tmp/notice-workspace", Optional.of(NOW), Optional.of(NOW), 0, NOW, NOW, HostingServer.GITHUB_COM)));
        show(fork, turn().finish(TurnState.COMPLETED, AgentMetrics.empty(), Optional.empty(), NOW.plusSeconds(10)));
        when(ownership.linkedPullRequest(any())).thenReturn(Optional.of(linked(false, PullRequestDetail.CiStatus.PASSING, "open")));

        // The report's bare #58 links into this repository, so it must be the pull request's, not the fork the task checks out.
        assertThat(service.current()).singleElement().extracting(AppNotice::repository).isEqualTo("owner/repo");
    }

    @Test
    void aFinishedTurnCarriesTheAgentsOwnAccountOfItsOutcome()
    {
        show(task, turn().withDevelopmentResult(new DevelopmentResultReport(true, Optional.of("Added the parser and its tests.")))
                .finish(TurnState.COMPLETED, AgentMetrics.empty(), Optional.empty(), NOW.plusSeconds(10)));
        when(ownership.linkedPullRequest(any())).thenReturn(Optional.of(linked(true, PullRequestDetail.CiStatus.PENDING, "open")));
        assertThat(service.current()).singleElement().extracting(AppNotice::message).isEqualTo("Draft PR #58 · checks running. Added the parser and its tests.");
        when(ownership.linkedPullRequest(any())).thenReturn(Optional.empty());
        assertThat(service.current()).singleElement().extracting(AppNotice::message).isEqualTo("Added the parser and its tests.");
    }

    @Test
    void onlyATurnThatDeliveredItsWorkAnnouncesIt()
    {
        AgentTurn work = turn().withDevelopmentResult(new DevelopmentResultReport(true, Optional.of("Committed the parser.")))
                .finish(TurnState.COMPLETED, AgentMetrics.empty(), Optional.empty(), NOW.plusSeconds(10));
        show(task, work);
        assertThat(service.current()).singleElement().extracting(AppNotice::delivery).isEqualTo(AssistantReport.Delivery.PASSIVE);

        AgentTurn publication = followup(work, DevelopmentTurnOrigin.Kind.CREATE_DRAFT_PR, "Opened draft PR #58.", NOW.plusSeconds(20));
        show(task, work, publication);
        // The publication's own words are about publishing; the announcement tells the work in the words of the turn it published.
        assertThat(service.current()).singleElement().satisfies(notice -> {
            assertThat(notice.delivery()).isEqualTo(AssistantReport.Delivery.ANNOUNCE);
            assertThat(notice.turnId()).contains(publication.id().toString());
            assertThat(notice.message()).isEqualTo("Committed the parser.");
        });
        // A summary refinement after the publication keeps the announcement, in the work's words.
        show(task, work, publication, followup(work, DevelopmentTurnOrigin.Kind.REFINE_SUMMARY, "Recorded the summary.", NOW.plusSeconds(30)));
        assertThat(service.current()).singleElement().satisfies(notice -> {
            assertThat(notice.delivery()).isEqualTo(AssistantReport.Delivery.ANNOUNCE);
            assertThat(notice.message()).isEqualTo("Committed the parser.");
        });

        // A later turn delivered nothing new, and neither did a publication whose check failed.
        show(task, work, publication, turnAt(NOW.plusSeconds(40)).finish(TurnState.COMPLETED, AgentMetrics.empty(), Optional.empty(), NOW.plusSeconds(50)));
        assertThat(service.current()).singleElement().extracting(AppNotice::delivery).isEqualTo(AssistantReport.Delivery.PASSIVE);
        show(task.withSettledDevelopmentContinuation(true, NOW.plusSeconds(25)), work, publication);
        assertThat(service.current()).singleElement().extracting(AppNotice::delivery).isEqualTo(AssistantReport.Delivery.PASSIVE);
    }

    @Test
    void withQuietFinishesOffEveryFinishedTurnTellsTheUserAndOneThatNeedsThemAsks()
    {
        assistant.save(new AssistantPermissions(false, false, false, true, true, true, true, false));
        AgentTurn stopped = turn().withDevelopmentResult(new DevelopmentResultReport(false, Optional.of("The PR description still shows the first numbers.")))
                .finish(TurnState.COMPLETED, AgentMetrics.empty(), Optional.empty(), NOW.plusSeconds(10));
        show(task, stopped);
        // Before the Assistant's read is in, the finish tells the user once.
        assertThat(service.alerts()).singleElement().satisfies(alert -> {
            assertThat(alert.kind()).isEqualTo(AppNotice.Kind.TURN_FINISHED);
            assertThat(alert.delivery()).isEqualTo(AssistantReport.Delivery.ANNOUNCE);
        });

        AppNotice notice = service.current().getFirst();
        AssistantReport read = new AssistantReport(AssistantReport.State.RESULT_READY, notice.id(), AgendaTarget.of(AgendaTarget.Kind.TASK, "workspace", task.id().toString()),
                Optional.empty(), Optional.empty(), ImmutableList.of(), ImmutableList.of(), Optional.empty())
                .assessed("The description still shows the first benchmark numbers.").suggesting(ImmutableList.of("Update the description", "Leave it"))
                .delivered(AssistantReport.Delivery.INTERRUPT, "It stopped for the user's choice.");
        AssistantAssessment needs = new AssistantAssessment("read", Optional.empty(), task.id().toString(), "fingerprint", NOW, notice.summaryLine(), read, "", true, false,
                AssistantAssessment.State.PUBLISHED);
        when(follows.result(task.id().toString(), notice.id(), notice.summaryLine())).thenReturn(Optional.of(needs));
        // A read that finds the user needed asks them, as it does with quiet finishes on.
        assertThat(service.alerts()).singleElement().satisfies(alert -> {
            assertThat(alert.id()).isEqualTo("question:" + stopped.id());
            assertThat(alert.kind()).isEqualTo(AppNotice.Kind.QUESTION);
            assertThat(alert.delivery()).isEqualTo(AssistantReport.Delivery.INTERRUPT);
        });

        // A read that finds nothing for the user leaves the finish telling them once.
        when(follows.result(task.id().toString(), notice.id(), notice.summaryLine()))
                .thenReturn(Optional.of(needs.assessed(read.delivered(AssistantReport.Delivery.PASSIVE, "Nothing is left for the user."), AssistantAssessment.State.QUIET)));
        assertThat(service.alerts()).singleElement().satisfies(alert -> {
            assertThat(alert.kind()).isEqualTo(AppNotice.Kind.TURN_FINISHED);
            assertThat(alert.delivery()).isEqualTo(AssistantReport.Delivery.ANNOUNCE);
            assertThat(alert.message()).isEqualTo("The description still shows the first benchmark numbers.");
        });
    }

    @Test
    void aFinishTheUserAskedToHearAboutTellsThemOnceWithItsSummary()
    {
        AgentTurn passed = turn().withDevelopmentResult(new DevelopmentResultReport(false, Optional.of("Every test passed.")))
                .finish(TurnState.COMPLETED, AgentMetrics.empty(), Optional.empty(), NOW.plusSeconds(10));
        show(task, passed);
        when(follows.followsTask(task.id().toString())).thenReturn(true);
        assertThat(service.alerts()).singleElement().extracting(AppNotice::delivery).isEqualTo(AssistantReport.Delivery.PASSIVE);
        AppNotice notice = service.current().getFirst();
        AssistantReport report = new AssistantReport(AssistantReport.State.RESULT_READY, "finished:" + passed.id(),
                AgendaTarget.of(AgendaTarget.Kind.TASK, "workspace", task.id().toString()), Optional.empty(), Optional.empty(), ImmutableList.of(), ImmutableList.of(),
                Optional.empty()).assessed("The nightly tests all passed.").delivered(AssistantReport.Delivery.PASSIVE, "Nothing is left for you.");
        AssistantAssessment read = new AssistantAssessment("read", Optional.empty(), task.id().toString(), "fingerprint", NOW.plusSeconds(12), "Every test passed.", report, "",
                true, false, AssistantAssessment.State.QUIET);

        toldTasks.change(task.id(), true);
        // Told at once, with the task's own words until the Assistant's are in.
        assertThat(service.alerts()).singleElement().satisfies(alert -> {
            assertThat(alert.id()).isEqualTo("finished:" + passed.id());
            assertThat(alert.delivery()).isEqualTo(AssistantReport.Delivery.ANNOUNCE);
            assertThat(alert.deliveryReason()).isEqualTo("You asked to be told.");
            assertThat(alert.message()).isEqualTo("Every test passed.");
        });
        when(follows.result(eq(task.id().toString()), eq(notice.id()), any())).thenReturn(Optional.of(read));
        assertThat(service.alerts()).singleElement().satisfies(alert -> {
            assertThat(alert.kind()).isEqualTo(AppNotice.Kind.TURN_FINISHED);
            assertThat(alert.deliveryReason()).isEqualTo("You asked to be told.");
            assertThat(alert.message()).isEqualTo("The nightly tests all passed.");
            assertThat(alert.report().orElseThrow().state()).isEqualTo(AssistantReport.State.RESULT_READY);
        });
    }

    @Test
    void aFinishLikeOneTheyAskedToHearAboutTellsThemWithoutAskingForACheck()
    {
        AgentTurn passed = turn().withDevelopmentResult(new DevelopmentResultReport(false, Optional.of("Every test passed.")))
                .finish(TurnState.COMPLETED, AgentMetrics.empty(), Optional.empty(), NOW.plusSeconds(10));
        show(task, passed);
        AssistantReport report = new AssistantReport(AssistantReport.State.RESULT_READY, "finished:" + passed.id(),
                AgendaTarget.of(AgendaTarget.Kind.TASK, "workspace", task.id().toString()), Optional.empty(), Optional.empty(), ImmutableList.of(), ImmutableList.of(),
                Optional.empty()).assessed("The weekly tests all passed.").delivered(AssistantReport.Delivery.ANNOUNCE, ToldTasks.ALIKE);
        when(follows.result(any(), any(), any())).thenReturn(Optional.of(new AssistantAssessment("read", Optional.empty(), task.id().toString(), "fingerprint",
                NOW.plusSeconds(12), "Every test passed.", report, "", true, false, AssistantAssessment.State.PUBLISHED)));
        assertThat(service.alerts()).singleElement().satisfies(alert -> {
            assertThat(alert.deliveryReason()).isEqualTo("You asked to be told about work like this.");
            assertThat(alert.message()).isEqualTo("The weekly tests all passed.");
            assertThat(alert.report().orElseThrow().state()).isEqualTo(AssistantReport.State.RESULT_READY);
        });
    }

    @Test
    void deliveredWorkKeepsItsAnnouncementThroughTheAssistantsRead()
    {
        AgentTurn work = turn().withDevelopmentResult(new DevelopmentResultReport(true, Optional.of("Committed the parser.")))
                .finish(TurnState.COMPLETED, AgentMetrics.empty(), Optional.empty(), NOW.plusSeconds(10));
        show(task, work, followup(work, DevelopmentTurnOrigin.Kind.CREATE_DRAFT_PR, "Opened draft PR #58.", NOW.plusSeconds(20)));
        when(follows.followsTask(task.id().toString())).thenReturn(true);
        // While the Assistant reads it, the announcement says what was delivered.
        assertThat(service.alerts()).singleElement().satisfies(alert -> {
            assertThat(alert.delivery()).isEqualTo(AssistantReport.Delivery.ANNOUNCE);
            assertThat(alert.message()).isEqualTo("Committed the parser.");
        });
        AppNotice notice = service.current().getFirst();
        AssistantReport report = new AssistantReport(AssistantReport.State.RESULT_READY, notice.id(), AgendaTarget.of(AgendaTarget.Kind.TASK, "workspace", task.id().toString()),
                Optional.empty(), Optional.empty(), ImmutableList.of(), ImmutableList.of(), Optional.empty()).assessed("It opened draft PR #58 for the parser.");
        AssistantAssessment read = new AssistantAssessment("read", Optional.empty(), task.id().toString(), "fingerprint", NOW, notice.summaryLine(), report, "", true, false,
                AssistantAssessment.State.QUIET);
        when(follows.result(task.id().toString(), notice.id(), notice.summaryLine())).thenReturn(Optional.of(read));
        assertThat(service.alerts()).singleElement().satisfies(alert -> {
            assertThat(alert.delivery()).isEqualTo(AssistantReport.Delivery.ANNOUNCE);
            assertThat(alert.message()).isEqualTo("It opened draft PR #58 for the parser.");
        });
        // Work known to be delivered says so even when nothing could read it.
        AssistantReport unread = new AssistantReport(AssistantReport.State.RESULT_READY, notice.id(), report.target(), Optional.empty(), Optional.empty(), ImmutableList.of(),
                ImmutableList.of(), Optional.empty()).delivered(AssistantReport.Delivery.ANNOUNCE, "The Assistant could not assess this result.");
        when(follows.result(task.id().toString(), notice.id(), notice.summaryLine())).thenReturn(Optional.of(read.assessed(unread, AssistantAssessment.State.PUBLISHED)));
        assertThat(service.alerts()).singleElement().satisfies(alert -> {
            assertThat(alert.deliveryReason()).isEqualTo(notice.deliveryReason());
            assertThat(alert.report().orElseThrow().state()).isEqualTo(AssistantReport.State.RESULT_READY);
        });
    }

    @Test
    void aFinishTheAssistantCouldNotReadAsksOnceForACheck()
    {
        show(task, turn().withDevelopmentResult(new DevelopmentResultReport(false, Optional.of("Which schema should it use?")))
                .finish(TurnState.COMPLETED, AgentMetrics.empty(), Optional.empty(), NOW.plusSeconds(10)));
        AppNotice notice = service.current().getFirst();
        AssistantReport unread = new AssistantReport(AssistantReport.State.RESULT_READY, notice.id(), AgendaTarget.of(AgendaTarget.Kind.TASK, "workspace", task.id().toString()),
                Optional.empty(), Optional.empty(), ImmutableList.of(), ImmutableList.of(), Optional.empty())
                .delivered(AssistantReport.Delivery.ANNOUNCE, "The Assistant could not assess this result.");
        when(follows.result(task.id().toString(), notice.id(), notice.summaryLine())).thenReturn(Optional.of(new AssistantAssessment("read", Optional.empty(),
                task.id().toString(), "fingerprint", NOW, notice.summaryLine(), unread, "", true, false, AssistantAssessment.State.PUBLISHED)));
        assertThat(service.alerts()).singleElement().satisfies(alert -> {
            assertThat(alert.id()).isEqualTo(notice.id());
            assertThat(alert.kind()).isEqualTo(AppNotice.Kind.TURN_FINISHED);
            assertThat(alert.delivery()).isEqualTo(AssistantReport.Delivery.ANNOUNCE);
            assertThat(alert.message()).isEqualTo("Which schema should it use?");
            assertThat(alert.report().orElseThrow().state()).isEqualTo(AssistantReport.State.ATTENTION);
        });
    }

    @Test
    void aFinishTheAssistantFoundNeedsTheUserAsksThemWithItsSuggestions()
    {
        AgentTurn stopped = turn().withDevelopmentResult(new DevelopmentResultReport(false, Optional.of("The PR description still shows the first numbers.")))
                .finish(TurnState.COMPLETED, AgentMetrics.empty(), Optional.empty(), NOW.plusSeconds(10));
        show(task, stopped);
        AppNotice notice = service.current().getFirst();
        AssistantReport read = new AssistantReport(AssistantReport.State.RESULT_READY, notice.id(), AgendaTarget.of(AgendaTarget.Kind.TASK, "workspace", task.id().toString()),
                Optional.empty(), Optional.empty(), ImmutableList.of(), ImmutableList.of(), Optional.empty())
                .assessed("The description still shows the first benchmark numbers.").suggesting(ImmutableList.of("Update the description", "Leave it"))
                .delivered(AssistantReport.Delivery.INTERRUPT, "It stopped for the user's choice.");
        AssistantAssessment needs = new AssistantAssessment("read", Optional.empty(), task.id().toString(), "fingerprint", NOW, notice.summaryLine(), read, "", true, false,
                AssistantAssessment.State.PUBLISHED);
        when(follows.result(task.id().toString(), notice.id(), notice.summaryLine())).thenReturn(Optional.of(needs));
        assertThat(service.alerts()).singleElement().satisfies(alert -> {
            assertThat(alert.id()).isEqualTo("question:" + stopped.id());
            assertThat(alert.kind()).isEqualTo(AppNotice.Kind.QUESTION);
            assertThat(alert.delivery()).isEqualTo(AssistantReport.Delivery.INTERRUPT);
            assertThat(alert.message()).isEqualTo("The description still shows the first benchmark numbers.");
            assertThat(alert.report().orElseThrow().state()).isEqualTo(AssistantReport.State.ANSWER_REQUIRED);
            assertThat(alert.report().orElseThrow().options()).containsExactly("Update the description", "Leave it");
        });
        // The phone reads the same view of the task, and the question reaches the user there too.
        when(tasks.find(task.id())).thenReturn(Optional.of(task));
        assertThat(service.taskAlerts(ImmutableList.of(task.id()))).singleElement().satisfies(alert -> assertThat(AppNoticeService.reaches(alert)).isTrue());
        // A finish it found nothing in for the user stays a quiet result.
        when(follows.result(task.id().toString(), notice.id(), notice.summaryLine()))
                .thenReturn(Optional.of(needs.assessed(read.delivered(AssistantReport.Delivery.PASSIVE, "Nothing is left for the user."), AssistantAssessment.State.QUIET)));
        assertThat(service.alerts()).singleElement().satisfies(alert -> {
            assertThat(alert.kind()).isEqualTo(AppNotice.Kind.TURN_FINISHED);
            assertThat(alert.delivery()).isEqualTo(AssistantReport.Delivery.PASSIVE);
            assertThat(alert.message()).isEqualTo("The description still shows the first benchmark numbers.");
        });
        assertThat(service.taskAlerts()).singleElement().satisfies(alert -> assertThat(AppNoticeService.reaches(alert)).isFalse());
    }

    @Test
    void anEndedTasksFinishAsksNothingAndOffersNothingToSendIt()
    {
        AgentTurn stopped = turn().withDevelopmentResult(new DevelopmentResultReport(false, Optional.of("The pull request already merged.")))
                .finish(TurnState.COMPLETED, AgentMetrics.empty(), Optional.empty(), NOW.plusSeconds(10));
        show(task.complete(new TaskSummary("Merged", Optional.empty(), AgentMetrics.empty(), Optional.empty(), ImmutableList.of()), NOW.plusSeconds(20), NOW.plusSeconds(60)),
                stopped);
        AppNotice notice = service.current().getFirst();
        AssistantReport read = new AssistantReport(AssistantReport.State.RESULT_READY, notice.id(), AgendaTarget.of(AgendaTarget.Kind.TASK, "workspace", task.id().toString()),
                Optional.empty(), Optional.empty(), ImmutableList.of(), ImmutableList.of(), Optional.empty())
                .assessed("The failures do not come from the change.").suggesting(ImmutableList.of("Find another improvement")).offering(AssistantReport.Offer.CLOSE)
                .delivered(AssistantReport.Delivery.INTERRUPT, "It stopped for the user's choice.");
        when(follows.result(task.id().toString(), notice.id(), notice.summaryLine()))
                .thenReturn(Optional.of(new AssistantAssessment("read", Optional.empty(), task.id().toString(), "fingerprint", NOW, notice.summaryLine(), read, "", true, false,
                        AssistantAssessment.State.PUBLISHED)));
        assertThat(service.alerts()).singleElement().satisfies(alert -> {
            assertThat(alert.kind()).isEqualTo(AppNotice.Kind.TURN_FINISHED);
            assertThat(AppNoticeService.reaches(alert)).isFalse();
            assertThat(alert.message()).isEqualTo("The failures do not come from the change.");
            assertThat(alert.report().orElseThrow().state()).isEqualTo(AssistantReport.State.COMPLETED);
            assertThat(alert.report().orElseThrow().options()).isEmpty();
            assertThat(alert.report().orElseThrow().offer()).isEmpty();
        });
        // One the Assistant could not read asks for no check either.
        AssistantReport unread = new AssistantReport(AssistantReport.State.RESULT_READY, notice.id(), read.target(), Optional.empty(), Optional.empty(), ImmutableList.of(),
                ImmutableList.of(), Optional.empty()).delivered(AssistantReport.Delivery.ANNOUNCE, "The Assistant could not assess this result.");
        when(follows.result(task.id().toString(), notice.id(), notice.summaryLine()))
                .thenReturn(Optional.of(new AssistantAssessment("read", Optional.empty(), task.id().toString(), "fingerprint", NOW, notice.summaryLine(), unread, "", true, false,
                        AssistantAssessment.State.PUBLISHED)));
        assertThat(service.alerts()).singleElement().satisfies(alert -> assertThat(AppNoticeService.reaches(alert)).isFalse());
        // Its result says it ended before, or without, the Assistant's read too.
        when(follows.result(task.id().toString(), notice.id(), notice.summaryLine())).thenReturn(Optional.empty());
        assertThat(service.alerts()).singleElement().satisfies(alert -> assertThat(alert.report().orElseThrow().state()).isEqualTo(AssistantReport.State.COMPLETED));
    }

    @Test
    void aQuestionAboutAReviewKeepsTheVerdictsCardWhileItIsAnsweredAndAfter()
    {
        AgentReview review = pullRequestReview("review", "workspace", "owner/repo", 42, task.id().toString(), NOW);
        when(reviews.listOpenReviews()).thenReturn(ImmutableList.of(review));
        when(reviews.listFindings(review.id())).thenReturn(ImmutableList.of());
        AgentTurn reviewed = turn().finish(TurnState.COMPLETED, AgentMetrics.empty(), Optional.empty(), NOW.plusSeconds(10));
        ReviewRun accepted = reviewRun(review, ReviewRun.State.ACCEPTED, ImmutableList.of(reviewed.id().toString()));
        showRuns(review, accepted);
        show(task, reviewed);
        AppNotice verdict = service.current().getFirst();
        assertThat(verdict.message()).isEqualTo("No open findings.");
        assertThat(verdict.delivery()).isEqualTo(AssistantReport.Delivery.ANNOUNCE);

        // The answer runs as a turn of the review's task, holding its worktree, with a second question queued behind it.
        AgentTurn question = turnAt(NOW.plusSeconds(20));
        show(task.claimWorktreeMutation(WorktreeMutationClaim.turn(question.id(), NOW.plusSeconds(20)), NOW.plusSeconds(20)), reviewed, question);
        when(queues.listQueued(task.id())).thenReturn(ImmutableList.of(queued()));
        assertThat(service.current()).containsExactly(verdict);

        when(queues.listQueued(task.id())).thenReturn(ImmutableList.of());
        show(task, reviewed, question.finish(TurnState.COMPLETED, AgentMetrics.empty(), Optional.empty(), NOW.plusSeconds(30)));
        assertThat(service.current()).containsExactly(verdict);

        // A new review is no question: the verdict waits for it.
        ReviewRun update = new ReviewRun("update", review.id(), 2, ReviewRun.Scope.INCREMENTAL, "main", "base", "base", "new-head", Optional.empty(), Optional.of("head"),
                ImmutableList.of(), ImmutableList.of(), ImmutableList.of(), ReviewRun.State.RUNNING, Optional.empty(), Optional.empty(), ImmutableList.of(ReviewStep.initial()),
                false, ImmutableMap.of(), ImmutableMap.of(), ImmutableList.of(), Optional.empty(), 0, NOW.plusSeconds(40), NOW.plusSeconds(40), Optional.empty());
        showRuns(review, accepted, update);
        show(task, reviewed, turnAt(NOW.plusSeconds(40)));
        assertThat(service.current()).isEmpty();
    }

    @Test
    void aReviewResultSaysWhatItFound()
    {
        AgentReview review = automaticReview();
        show(task);
        showRuns(review, reviewRun(review, ReviewRun.State.ACCEPTED));
        when(reviews.listFindings(review.id())).thenReturn(ImmutableList.of());
        assertThat(service.current(ImmutableList.of(task.id())).getFirst().message()).isEqualTo("No open findings.");

        ReviewFinding medium = finding("medium", 2, "Unchecked cast", "Medium", "src/Cast.java", 12);
        ReviewFinding high = finding("high", 3, "Stale recovery state", "High", "src/Recovery.java", 40);
        ReviewFinding resolved = finding("resolved", 1, "Missing null check", "Critical", "src/Load.java", 7)
                .withState(ReviewFinding.State.RESOLVED, Optional.empty(), NOW.plusSeconds(20));
        writeReview(review);
        when(reviews.listFindings(review.id())).thenReturn(ImmutableList.of(medium, high, resolved));
        assertThat(service.current(ImmutableList.of(task.id())).getFirst().message())
                .isEqualTo("2 open findings (1 high, 1 medium). Stale recovery state · src/Recovery.java:40.");
    }

    @Test
    void aReviewVerdictIsReadAgainOnlyAfterAReviewWrite()
    {
        AgentTask reviewer = created(TaskId.random(), task.workspaceId(), false, "Review owner/repo#42", task.laneId(),
                new RepositoryIdentity("fork-owner", "repo"), task.worktree(), task.defaults(), NOW);
        AgentReview review = pullRequestReview("review", "workspace", "owner/repo", 42, reviewer.id().toString(), NOW);
        when(reviews.listOpenReviews()).thenReturn(ImmutableList.of(review));
        when(reviews.listFindings(review.id())).thenReturn(ImmutableList.of());
        AgentTurn reviewed = AgentTurn.accepted(TurnId.random(), reviewer.id(), "review-input", SETTINGS, NOW)
                .markDeliveryStarted(NOW).running(new ProviderTurnRef("review-turn"), Optional.empty())
                .finish(TurnState.COMPLETED, AgentMetrics.empty(), Optional.empty(), NOW.plusSeconds(10));
        showRuns(review, reviewRun(review, ReviewRun.State.ACCEPTED, ImmutableList.of(reviewed.id().toString())));
        show(reviewer, reviewed);
        service.current();
        // A pull request sync, say, wrote elsewhere: the runs, and their evidence, are not parsed again.
        writes.written("pull_requests");
        assertThat(service.current()).singleElement().extracting(AppNotice::message).isEqualTo("No open findings.");
        verify(reviews, times(1)).listRuns(review.id());

        // Another review's tool call wrote the same tables: this one's runs are left alone.
        writes.written("agent_review_run");
        service.current();
        verify(reviews, times(1)).listRuns(review.id());

        writeReview(review);
        service.current();
        verify(reviews, times(2)).listRuns(review.id());
    }

    @Test
    void aRunningTurnTheWatchdogFindsStuckWaitsOnTheUserOnceForEachTimeItGetsStuck()
    {
        AgentTurn turn = turn();
        show(task, turn);
        assertThat(service.current()).isEmpty();

        Instant since = NOW.plusSeconds(660);
        when(watchdog.stuck(turn.id())).thenReturn(Optional.of(new TaskWatchdog.Stuck("Quiet 12 min · last: gh api repos/owner/repo/pulls", since)));
        assertThat(service.current()).singleElement().satisfies(notice -> {
            assertThat(notice.kind()).isEqualTo(AppNotice.Kind.STUCK);
            assertThat(notice.id()).isEqualTo("stuck:" + turn.id() + ":" + since.toEpochMilli());
            assertThat(notice.turnId()).contains(turn.id().toString());
            assertThat(notice.message()).isEqualTo("Quiet 12 min · last: gh api repos/owner/repo/pulls");
            assertThat(notice.occurredAt()).isEqualTo(since);
        });

        // A card waiting for the user is what the turn waits on, not a sign it is stuck.
        approval(turn, ImmutableList.of(), "./mvnw test");
        assertThat(service.current()).singleElement().extracting(AppNotice::kind).isEqualTo(AppNotice.Kind.APPROVAL);
    }

    @Test
    void theNextEpicWorkTakesTheMergedTasksFinishedTurnPlace()
    {
        show(task, turn().finish(TurnState.COMPLETED, AgentMetrics.empty(), Optional.empty(), NOW.plusSeconds(10)));
        EpicNextWork.Pick pick = new EpicNextWork.Pick("work-2", "Report reader memory", "#31550 merged. It builds on it.", NOW.plusSeconds(20));
        when(next.find(task.id().toString())).thenReturn(Optional.of(pick));
        assertThat(service.current()).singleElement().satisfies(notice -> {
            assertThat(notice.kind()).isEqualTo(AppNotice.Kind.NEXT_WORK);
            assertThat(notice.id()).isEqualTo("next:" + task.id() + ":work-2");
            assertThat(notice.title()).isEqualTo("Report reader memory");
            assertThat(notice.message()).isEqualTo("#31550 merged. It builds on it.");
            assertThat(notice.workItemId()).contains("work-2");
            assertThat(notice.occurredAt()).isEqualTo(NOW.plusSeconds(20));
        });
    }

    @Test
    void ciNoticesFailuresTheBaseAlsoHasPausesAndExhaustedRepairs()
    {
        show(task, turn().finish(TurnState.COMPLETED, AgentMetrics.empty(), Optional.empty(), NOW.plusSeconds(10)));
        String head = "b".repeat(40);
        CiAutofixRun run = CiAutofixRun.create(CiAutofixRunId.random(), "development-ci",
                new CiAutofixRun.Scope(PullRequestRef.of("owner", "repo", 7), RepoRef.of("owner", "repo"), "workspace", RepoRef.of("owner", "repo"), "owner",
                        "feature", "main", "claude", Optional.of(task.id().toString())),
                head, head, "a".repeat(40), new CiAutofixRun.Authorization(NOW), NOW);
        when(ciRuns.listByParentTaskId(task.id().toString())).thenReturn(ImmutableList.of(run));
        assertThat(service.current()).singleElement().extracting(AppNotice::kind).isEqualTo(AppNotice.Kind.TURN_FINISHED);

        CiAutofixRun.Warning inherited = new CiAutofixRun.Warning(CiAutofixRun.BASE_ONLY_WARNING + head,
                "Already failing on main, so CI Autofix waits for the next push: build / test.", NOW.plusSeconds(20));
        when(ciRuns.listByParentTaskId(task.id().toString())).thenReturn(ImmutableList.of(run.addWarning(inherited, NOW.plusSeconds(20))));
        assertThat(service.current()).singleElement().satisfies(notice -> {
            assertThat(notice.kind()).isEqualTo(AppNotice.Kind.CI_ATTENTION);
            assertThat(notice.id()).isEqualTo("ci:" + run.id() + ":" + CiAutofixRun.BASE_ONLY_WARNING + head);
            assertThat(notice.message()).isEqualTo("Already failing on main, so CI Autofix waits for the next push: build / test.");
            assertThat(notice.occurredAt()).isEqualTo(NOW.plusSeconds(20));
        });

        // The card names the pull request the task works on, so the user knows what CI it is.
        CiAutofixRun paused = run.pause(CiAutofixRun.PauseReason.ERROR, "Agent produced no repair", NOW.plusSeconds(30));
        when(ciRuns.listByParentTaskId(task.id().toString())).thenReturn(ImmutableList.of(paused));
        when(ownership.linkedPullRequest(any())).thenReturn(Optional.of(linked(false, PullRequestDetail.CiStatus.FAILING, "open")));
        assertThat(service.current()).singleElement().satisfies(notice -> {
            assertThat(notice.kind()).isEqualTo(AppNotice.Kind.CI_ATTENTION);
            assertThat(notice.message()).isEqualTo("CI Autofix paused: Agent produced no repair");
            assertThat(notice.pullRequest()).contains("owner/repo#58");
        });

        when(ciRuns.listByParentTaskId(task.id().toString())).thenReturn(ImmutableList.of(run.finish(CiAutofixRun.FinishReason.MAX_ATTEMPTS,
                "GitHub Actions still fails after 3 fix attempts", NOW.plusSeconds(40))));
        assertThat(service.current()).singleElement().satisfies(notice -> {
            assertThat(notice.kind()).isEqualTo(AppNotice.Kind.CI_ATTENTION);
            assertThat(notice.id()).isEqualTo("ci:" + run.id() + ":attempts");
            assertThat(notice.message()).isEqualTo("GitHub Actions still fails after 3 fix attempts");
        });

        when(ciRuns.listByParentTaskId(task.id().toString())).thenReturn(ImmutableList.of(run.finish(CiAutofixRun.FinishReason.GREEN, "Checks passed", NOW.plusSeconds(40))));
        assertThat(service.current()).singleElement().extracting(AppNotice::kind).isEqualTo(AppNotice.Kind.TURN_FINISHED);
    }

    @Test
    void heldReviewRepliesAlertWhenReadyAndAgainForTheirCountdown()
    {
        show(task, turn().finish(TurnState.COMPLETED, AgentMetrics.empty(), Optional.empty(), NOW.plusSeconds(10)));
        Instant postAt = NOW.plus(ReviewFixService.HOLD);
        when(reviewFixes.hold(task)).thenReturn(Optional.of(new ReviewFixService.Hold(2, postAt, false)));
        assertThat(service.current()).singleElement().satisfies(notice -> {
            assertThat(notice.id()).isEqualTo("replies:" + task.id() + ":" + postAt.toEpochMilli());
            assertThat(notice.kind()).isEqualTo(AppNotice.Kind.APPROVAL);
            assertThat(notice.message()).isEqualTo("2 review replies are ready to check before they post.");
            assertThat(notice.occurredAt()).isEqualTo(NOW);
            assertThat(notice.expiresAt()).isEmpty();
        });

        // A new id, so the countdown alerts again.
        when(reviewFixes.hold(task)).thenReturn(Optional.of(new ReviewFixService.Hold(1, postAt, true)));
        assertThat(service.current()).singleElement().satisfies(notice -> {
            assertThat(notice.id()).isEqualTo("replies:" + task.id() + ":" + postAt.toEpochMilli() + ":last");
            assertThat(notice.message()).isEqualTo("1 review reply posts when the timer ends.");
            assertThat(notice.occurredAt()).isEqualTo(postAt.minus(ReviewFixService.LAST_CALL));
            assertThat(notice.expiresAt()).contains(postAt);
        });
    }

    @Test
    void aCiRepairsCardWaitsOnItsDevelopmentTaskWhosePageAnswersIt()
    {
        AgentTurn done = turn().finish(TurnState.COMPLETED, AgentMetrics.empty(), Optional.empty(), NOW.plusSeconds(10));
        AgentTask repair = created(TaskId.random(), false, "CI Autofix owner/repo#7", TitleSource.USER, task.laneId(), worktree(task.id()),
                AgentTaskDefaults.forPermission(AgentPermissionPolicy.CI_AUTOFIX), NOW);
        AgentTurn fixing = AgentTurn.accepted(TurnId.random(), repair.id(), "ci-fix", SETTINGS, NOW.plusSeconds(20))
                .markDeliveryStarted(NOW.plusSeconds(20)).running(new ProviderTurnRef("ci-fix"), Optional.empty());
        when(tasks.listRecent(200)).thenReturn(ImmutableList.of(task, repair));
        when(tasks.listLive()).thenReturn(ImmutableList.of(task, repair));
        when(tasks.find(task.id())).thenReturn(Optional.of(task));
        when(tasks.find(repair.id())).thenReturn(Optional.of(repair));
        when(turns.findLatest(anySet())).thenReturn(ImmutableMap.of(task.id(), done, repair.id(), fixing));
        approval(fixing, ImmutableList.of("mvn verify"), "Run the tests");
        assertThat(service.current()).singleElement().satisfies(notice -> {
            assertThat(notice.kind()).isEqualTo(AppNotice.Kind.APPROVAL);
            assertThat(notice.taskId()).isEqualTo(task.id().toString());
            assertThat(notice.message()).isEqualTo("CI Autofix · Permission needed");
            assertThat(notice.expiresAt()).contains(NOW.plus(AgentApprovalHandler.WAIT));
        });
        // The Assistant follows the development task it started, not its repair.
        assertThat(service.current(ImmutableList.of(task.id()))).singleElement().extracting(AppNotice::kind).isEqualTo(AppNotice.Kind.APPROVAL);

        AgentTurn fixed = fixing.finish(TurnState.COMPLETED, AgentMetrics.empty(), Optional.empty(), NOW.plusSeconds(30));
        when(turns.findLatest(anySet())).thenReturn(ImmutableMap.of(task.id(), done, repair.id(), fixed));
        assertThat(service.current()).singleElement().extracting(AppNotice::kind).isEqualTo(AppNotice.Kind.TURN_FINISHED);

        // A spec check's card has no page that answers it.
        TaskId checkId = TaskId.random();
        AgentTask check = created(checkId, false, "Check owner/repo", TitleSource.USER, task.laneId(), worktree(checkId), task.defaults(), NOW);
        AgentTurn checking = AgentTurn.accepted(TurnId.random(), checkId, "check", SETTINGS, NOW).markDeliveryStarted(NOW).running(new ProviderTurnRef("check"), Optional.empty());
        when(tasks.find(checkId)).thenReturn(Optional.of(check));
        when(turns.findLatest(anySet())).thenReturn(ImmutableMap.of(task.id(), done, checkId, checking));
        approval(checking, ImmutableList.of("mvn verify"), "Run the tests");
        assertThat(service.current()).singleElement().extracting(AppNotice::kind).isEqualTo(AppNotice.Kind.TURN_FINISHED);
    }

    @Test
    void questionsTakePrecedenceOverCompletionAndPausedQueues()
    {
        AgentTurn asked = turn().withDevelopmentResult(new DevelopmentResultReport(false, Optional.of("The change removes a public method."),
                        ImmutableList.of(), Optional.of(new DevelopmentQuestion("Keep the public API?", ImmutableList.of()))))
                .finish(TurnState.COMPLETED, AgentMetrics.empty(), Optional.empty(), NOW.plusSeconds(10));
        AgentTurn summary = AgentTurn.accepted(TurnId.random(), task.id(), "summary", SETTINGS, NOW.plusSeconds(11))
                .withDevelopmentOrigin(new DevelopmentTurnOrigin(DevelopmentTurnOrigin.Kind.REFINE_SUMMARY, asked.id()))
                .markDeliveryStarted(NOW.plusSeconds(11)).running(new ProviderTurnRef("summary"), Optional.empty())
                .withDevelopmentResult(new DevelopmentResultReport(true, Optional.empty()))
                .finish(TurnState.COMPLETED, AgentMetrics.empty(), Optional.empty(), NOW.plusSeconds(12));
        show(task, asked, summary);
        paused(QueuedAgentInput.State.PAUSED);
        assertThat(service.current()).singleElement().satisfies(notice -> {
            assertThat(notice.kind()).isEqualTo(AppNotice.Kind.QUESTION);
            assertThat(notice.turnId()).contains(asked.id().toString());
            assertThat(notice.message()).isEqualTo("Keep the public API?");
        });
        show(task, asked, turnAt(NOW.plusSeconds(20)));
        assertThat(service.current()).isEmpty();
    }

    @Test
    void aReportThatHoldsDeliveryButAsksNothingIsItsTurnsResult()
    {
        AgentTurn held = turn().withDevelopmentResult(new DevelopmentResultReport(false, Optional.of("Nothing changed, so there is nothing to deliver.")))
                .finish(TurnState.COMPLETED, AgentMetrics.empty(), Optional.empty(), NOW.plusSeconds(10));
        AgentTurn summary = AgentTurn.accepted(TurnId.random(), task.id(), "summary", SETTINGS, NOW.plusSeconds(11))
                .withDevelopmentOrigin(new DevelopmentTurnOrigin(DevelopmentTurnOrigin.Kind.REFINE_SUMMARY, held.id()))
                .markDeliveryStarted(NOW.plusSeconds(11)).running(new ProviderTurnRef("summary"), Optional.empty())
                .withDevelopmentResult(new DevelopmentResultReport(true, Optional.of("Recorded the summary.")))
                .finish(TurnState.COMPLETED, AgentMetrics.empty(), Optional.empty(), NOW.plusSeconds(12));
        show(task, held, summary);
        // No question waits on the user, so the card is the turn's result, in the agent's words rather than the later summary's.
        assertThat(service.current()).singleElement().satisfies(notice -> {
            assertThat(notice.kind()).isEqualTo(AppNotice.Kind.TURN_FINISHED);
            assertThat(notice.turnId()).contains(held.id().toString());
            assertThat(notice.message()).isEqualTo("Nothing changed, so there is nothing to deliver.");
        });

        // Asking whether Shifting should push names its tool, which is a question.
        AgentTurn push = turn().withDevelopmentResult(new DevelopmentResultReport(false, Optional.of("Should Shifting push the branch with "
                        + TaskPublicationBridge.PUSH_TOOL_NAME + "?")))
                .finish(TurnState.COMPLETED, AgentMetrics.empty(), Optional.empty(), NOW.plusSeconds(10));
        show(task, push);
        assertThat(service.current()).singleElement().extracting(AppNotice::kind).isEqualTo(AppNotice.Kind.QUESTION);
    }

    @Test
    void aTaskAnswerDoesNotComeBackAsAQuestionWhenTheTurnEnds()
    {
        AgentTurn asked = turn().withDevelopmentResult(new DevelopmentResultReport(false, Optional.of("Two callers still use this."),
                        ImmutableList.of(), Optional.of(new DevelopmentQuestion("Keep the name?", ImmutableList.of("Keep", "Remove")))))
                .finish(TurnState.COMPLETED, AgentMetrics.empty(), Optional.empty(), NOW.plusSeconds(10));
        show(task, asked);
        approval(asked, ImmutableList.of("AskUserQuestion"), "{\"questions\":[{\"question\":\"Keep the name?\"}]}");
        var card = approvals.listPending().getFirst();
        var answer = new ApprovalDecision(card.request().id(), ApprovalDecision.Decision.ALLOW, false, ImmutableMap.of("Keep the name?", "Keep"), NOW.plusSeconds(5), false);
        when(approvals.listPending()).thenReturn(ImmutableList.of());
        when(approvals.listResolved(task.id())).thenReturn(ImmutableList.of(card.resolve(answer, AgentEventPayload.ApprovalOutcome.ALLOWED)));
        assertThat(service.alerts()).singleElement().satisfies(notice -> {
            assertThat(notice.kind()).isEqualTo(AppNotice.Kind.TURN_FINISHED);
            assertThat(notice.message()).isEqualTo("Two callers still use this.");
        });

        AppNotice result = service.current().getFirst();
        var repeat = new AssistantReport(AssistantReport.State.RESULT_READY, result.id(), AgendaTarget.of(AgendaTarget.Kind.TASK, "workspace", task.id().toString()),
                Optional.empty(), Optional.empty(), ImmutableList.of(), ImmutableList.of(), Optional.empty())
                .assessed("Keep the name?").delivered(AssistantReport.Delivery.INTERRUPT, "Waiting for a decision.");
        when(follows.result(task.id().toString(), result.id(), result.summaryLine())).thenReturn(Optional.of(new AssistantAssessment("read", Optional.empty(),
                task.id().toString(), "fingerprint", NOW, result.summaryLine(), repeat, "", true, false, AssistantAssessment.State.PUBLISHED)));
        assertThat(service.alerts()).singleElement().satisfies(notice -> {
            assertThat(notice.kind()).isEqualTo(AppNotice.Kind.TURN_FINISHED);
            assertThat(notice.delivery()).isEqualTo(AssistantReport.Delivery.PASSIVE);
        });

        // The same wording in a fresh turn is an independent decision.
        AgentTurn next = turnAt(NOW.plusSeconds(20)).withDevelopmentResult(asked.developmentResult().orElseThrow())
                .finish(TurnState.COMPLETED, AgentMetrics.empty(), Optional.empty(), NOW.plusSeconds(30));
        show(task, asked, next);
        assertThat(service.current()).singleElement().extracting(AppNotice::id).isEqualTo("question:" + next.id());
        AgentTurn explanation = turnAt(NOW.plusSeconds(35)).finish(TurnState.COMPLETED, AgentMetrics.empty(), Optional.empty(), NOW.plusSeconds(38));
        show(task, asked, next, explanation);
        assertThat(service.current()).singleElement().extracting(AppNotice::id).isEqualTo("question:" + next.id());
        AgentTurnSettings settings = new AgentTurnSettings(Optional.empty(), Optional.empty(), AgentPermissionPolicy.AUTO, Duration.ZERO,
                ImmutableList.of(), Optional.empty(), Optional.of(DevelopmentAutomation.DEFAULT));
        AgentTurn reply = AgentTurn.accepted(TurnId.random(), task.id(), "answer", settings, NOW.plusSeconds(40)).markDeliveryStarted(NOW.plusSeconds(40))
                .running(new ProviderTurnRef("answer"), Optional.empty()).finish(TurnState.COMPLETED, AgentMetrics.empty(), Optional.empty(), NOW.plusSeconds(50));
        show(task, asked, next, reply);
        assertThat(service.current()).singleElement().extracting(AppNotice::id).isEqualTo("finished:" + reply.id());
    }

    @Test
    void aQuestionCardAsksTheDecisionNotTheReport()
    {
        AgentTurn asked = turn().withDevelopmentResult(new DevelopmentResultReport(false, Optional.of("No code changes. Two callers still read the old setting name."),
                        ImmutableList.of(), Optional.of(new DevelopmentQuestion("Keep the old setting name?", ImmutableList.of("Keep it", "Remove it")))))
                .finish(TurnState.COMPLETED, AgentMetrics.empty(), Optional.empty(), NOW.plusSeconds(10));
        show(task, asked);
        assertThat(service.current()).singleElement().satisfies(notice -> {
            assertThat(notice.kind()).isEqualTo(AppNotice.Kind.QUESTION);
            assertThat(notice.message()).isEqualTo("Keep the old setting name?");
        });

        // While the Assistant reads the question for the user, it raises nothing.
        service.holdQuestion(asked.id());
        assertThat(service.current()).isEmpty();
        service.releaseQuestion(asked.id());
        assertThat(service.current()).singleElement().extracting(AppNotice::kind).isEqualTo(AppNotice.Kind.QUESTION);
    }

    @Test
    void alertsOnAnArtifactsQuestionThatTimedOutBesideTheTaskNotices()
    {
        Artifact conversation = Artifact.started("conversation", "workspace", "Explain snapshots", NOW)
                .missing(Optional.of(new Artifact.MissedQuestion("question-1", "claude", "{\"questions\":[{\"question\":\"What next?\"}]}", NOW)), NOW);
        when(artifacts.missed()).thenReturn(ImmutableList.of(conversation));
        RepoRef repository = RepoRef.of("owner", "repo");
        when(workspaces.findById("workspace")).thenReturn(Optional.of(new Workspace("workspace", "repo", 1, repository, Optional.empty(), Optional.empty(), 1, repository,
                Workspace.Topology.DIRECT, "main", "https://github.com/owner/repo.git", Optional.empty(), Optional.empty(), "/tmp/notice-workspace", Optional.of(NOW),
                Optional.of(NOW), 0, NOW, NOW, HostingServer.GITHUB_COM)));

        assertThat(service.alerts()).singleElement().satisfies(notice -> {
            assertThat(notice.id()).isEqualTo("artifact:question-1");
            assertThat(notice.kind()).isEqualTo(AppNotice.Kind.QUESTION);
            assertThat(notice.taskId()).isEqualTo("conversation");
            assertThat(notice.workspaceId()).isEqualTo("workspace");
            assertThat(notice.title()).isEqualTo("Explain snapshots");
            assertThat(notice.message()).isEqualTo("Timed out: What next?");
            assertThat(notice.repository()).isEqualTo("owner/repo");
            assertThat(notice.occurredAt()).isEqualTo(NOW);
        });
        // The Assistant and the agenda read every notice as a task.
        assertThat(service.current()).isEmpty();
    }

    @Test
    void distinguishesQuestionToolsAndIgnoresStaleApprovals()
    {
        AgentTurn turn = turn();
        show(task, turn);
        approval(turn, ImmutableList.of("AskUserQuestion"), "{\"questions\":[{\"question\":\"Which branch?\"}]}");
        assertThat(service.current()).singleElement().satisfies(notice -> {
            assertThat(notice.kind()).isEqualTo(AppNotice.Kind.QUESTION);
            assertThat(notice.message()).isEqualTo("Which branch?");
            assertThat(notice.expiresAt()).contains(NOW.plus(AgentApprovalHandler.WAIT));
        });
        approval(turn, ImmutableList.of("mvn verify"), "Run the tests");
        assertThat(service.current()).singleElement().extracting(AppNotice::kind).isEqualTo(AppNotice.Kind.APPROVAL);
        show(task, turn, turnAt(NOW.plusSeconds(20)));
        assertThat(service.current()).isEmpty();
        when(approvals.listPending()).thenReturn(ImmutableList.of());
        assertThat(service.current()).isEmpty();
    }

    @Test
    void reportsOnlyUnresolvedShutdownAndQueueBlocks()
    {
        AgentTurn done = turn().finish(TurnState.COMPLETED, AgentMetrics.empty(), Optional.empty(), NOW.plusSeconds(10));
        show(task.claimWorktreeMutation(WorktreeMutationClaim.recovery("launch", NOW), NOW), done);
        assertThat(service.current()).singleElement().satisfies(notice -> {
            assertThat(notice.kind()).isEqualTo(AppNotice.Kind.RECOVERY);
            assertThat(notice.expiresAt()).isEmpty();
        });
        show(task.claimWorktreeMutation(WorktreeMutationClaim.turn(done.id(), NOW), NOW), done);
        assertThat(service.current()).singleElement().extracting(AppNotice::kind).isEqualTo(AppNotice.Kind.RECOVERY);
        show(task, done);
        paused(QueuedAgentInput.State.UNCERTAIN);
        assertThat(service.current()).singleElement().satisfies(notice -> {
            assertThat(notice.kind()).isEqualTo(AppNotice.Kind.QUEUE_PAUSED);
            assertThat(notice.message()).contains("Delivery is uncertain");
        });
        when(queues.listQueued(task.id())).thenReturn(ImmutableList.of(queued()));
        assertThat(service.current()).isEmpty();
    }

    @Test
    void readsLiveTasksOutsideTheRecentPageAndExcludesInternalWork()
    {
        AgentTurn active = turn();
        show(task, active);
        when(tasks.listRecent(200)).thenReturn(ImmutableList.of());
        approval(active, ImmutableList.of("AskUserQuestion"), "");
        assertThat(service.current()).hasSize(1);
        AgentTask internal = created(TaskId.random(), Optional.of("workspace"), false, "Internal", new AgentLaneId("codex"),
                task.repository(), task.worktree(), task.defaults(), NOW);
        when(tasks.listLive()).thenReturn(ImmutableList.of(internal));
        assertThat(service.current()).isEmpty();
    }

    @Test
    void includesReviewTasksAndRoutesTheirCompletionAndRequestsToTheReview()
    {
        AgentTask reviewer = created(TaskId.random(), task.workspaceId(), false, "Review owner/repo#42", task.laneId(),
                new RepositoryIdentity("fork-owner", "repo"), task.worktree(), task.defaults(), NOW);
        AgentReview review = pullRequestReview("review", "workspace", "owner/repo", 42, reviewer.id().toString(), NOW);
        when(reviews.listOpenReviews()).thenReturn(ImmutableList.of(review));
        PullRequest pullRequest = new PullRequest(123, "owner/repo", 42, "Improve  recovery\nfor interrupted tasks", "author", "https://github.com/owner/repo/pull/42",
                NOW, NOW, PullRequest.Origin.OTHER, ImmutableList.of(), ImmutableMap.of(), false, null, null, null, ImmutableList.of(), null, 0, 0, 0,
                "open", null, null, null, null, null, "author/recovery", null, null, null, null);
        when(pullRequests.findIdByRepoAndNumber("owner/repo", 42)).thenReturn(Optional.of(123L));
        when(pullRequests.findById(123L)).thenReturn(Optional.of(pullRequest));
        AgentTurn turn = AgentTurn.accepted(TurnId.random(), reviewer.id(), "review-input", SETTINGS, NOW)
                .markDeliveryStarted(NOW).running(new ProviderTurnRef("review-turn"), Optional.empty());
        show(reviewer, turn.finish(TurnState.COMPLETED, AgentMetrics.empty(), Optional.empty(), NOW.plusSeconds(10)));
        assertThat(service.current()).singleElement().satisfies(notice -> {
            assertThat(notice.kind()).isEqualTo(AppNotice.Kind.TURN_FINISHED);
            assertThat(notice.taskId()).isEqualTo(reviewer.id().toString());
            assertThat(notice.reviewId()).contains(review.id());
            assertThat(notice.title()).isEqualTo("Review owner/repo#42");
            assertThat(notice.pullRequest()).contains("owner/repo#42");
            assertThat(notice.pullRequestTitle()).contains("Improve recovery for interrupted tasks");
            assertThat(notice.branch()).contains("author/recovery");
            assertThat(notice.changes()).isEmpty();
        });
        show(reviewer, turn);
        approval(turn, ImmutableList.of("AskUserQuestion"), "");
        assertThat(service.current()).singleElement().satisfies(notice -> {
            assertThat(notice.kind()).isEqualTo(AppNotice.Kind.QUESTION);
            assertThat(notice.reviewId()).contains(review.id());
            assertThat(notice.pullRequestTitle()).contains("Improve recovery for interrupted tasks");
        });
        when(pullRequests.findById(123L)).thenReturn(Optional.empty());
        assertThat(service.current()).singleElement().satisfies(notice -> {
            assertThat(notice.pullRequest()).contains("owner/repo#42");
            assertThat(notice.pullRequestTitle()).isEmpty();
        });
        when(reviews.listOpenReviews()).thenReturn(ImmutableList.of());
        assertThat(service.current()).isEmpty();
    }

    @Test
    void summarizesTheLatestReviewScopeWithCommitFileAndLineCounts()
    {
        AgentReview review = pullRequestReview("review", "workspace", "owner/repo", 42, task.id().toString(), NOW);
        when(reviews.listOpenReviews()).thenReturn(ImmutableList.of(review));
        AgentTurn done = turn().finish(TurnState.COMPLETED, AgentMetrics.empty(), Optional.empty(), NOW.plusSeconds(10));
        show(task, done);
        ReviewRun full = new ReviewRun("full", review.id(), 1, ReviewRun.Scope.FULL, "main", "base", "base", "head", Optional.empty(), Optional.empty(),
                ImmutableList.of(new ReviewCommit("a", "First", "author"), new ReviewCommit("b", "Second", "author")),
                ImmutableList.of(new DiffFile("a.java", "modified", 30, 8, null), new DiffFile("b.java", "modified", 12, 4, null)),
                ImmutableList.of(done.id().toString()), ReviewRun.State.ACCEPTED, Optional.empty(), Optional.empty(), ImmutableList.of(), false,
                ImmutableMap.of(), ImmutableMap.of(), ImmutableList.of(), Optional.empty(), 0, NOW, NOW, Optional.of(NOW));
        showRuns(review, full);
        assertThat(service.current()).singleElement().extracting(AppNotice::changes).isEqualTo(Optional.of(new AppNotice.Changes(false, 2, 2, 42, 12)));

        ReviewRun update = new ReviewRun("update", review.id(), 2, ReviewRun.Scope.INCREMENTAL, "main", "base", "base", "head", Optional.empty(), Optional.of("prior"),
                ImmutableList.of(new ReviewCommit("c", "Rename image", "author")), ImmutableList.of(new DiffFile("image.png", "renamed", 0, 0, null)),
                ImmutableList.of(done.id().toString()), ReviewRun.State.ACCEPTED, Optional.empty(), Optional.empty(), ImmutableList.of(), false,
                ImmutableMap.of(), ImmutableMap.of(), ImmutableList.of(), Optional.empty(), 0, NOW, NOW, Optional.of(NOW));
        showRuns(review, update, full);
        assertThat(service.current()).singleElement().extracting(AppNotice::changes).isEqualTo(Optional.of(new AppNotice.Changes(true, 1, 1, 0, 0)));
    }

    @Test
    void waitsForTheReviewRunToSettleBetweenAutomaticTurns()
    {
        AgentReview review = pullRequestReview("review", "workspace", "owner/repo", 42, task.id().toString(), NOW);
        when(reviews.listOpenReviews()).thenReturn(ImmutableList.of(review));
        AgentTurn investigation = turn().finish(TurnState.COMPLETED, AgentMetrics.empty(), Optional.empty(), NOW.plusSeconds(10));
        ReviewRun run = new ReviewRun("run", review.id(), 1, ReviewRun.Scope.FULL, "main", "base", "base", "head", Optional.empty(), Optional.empty(),
                ImmutableList.of(), ImmutableList.of(), ImmutableList.of(investigation.id().toString()), ReviewRun.State.RUNNING,
                Optional.empty(), Optional.empty(), ImmutableList.of(ReviewStep.initial()), false,
                ImmutableMap.of(), ImmutableMap.of(), ImmutableList.of(), Optional.empty(), 0, NOW, NOW, Optional.empty());
        showRuns(review, run);
        show(task, investigation);
        assertThat(service.current()).isEmpty();

        run = run.withStep(ReviewStep.initial().next(ReviewStep.Kind.VALIDATE), NOW.plusSeconds(11));
        showRuns(review, run);
        assertThat(service.current()).isEmpty();
        AgentTurn validation = turnAt(NOW.plusSeconds(12));
        show(task, investigation, validation);
        approval(validation, ImmutableList.of("AskUserQuestion"), "");
        assertThat(service.current()).singleElement().extracting(AppNotice::kind).isEqualTo(AppNotice.Kind.QUESTION);
        approval(validation, ImmutableList.of("mvn verify"), "Run the tests");
        assertThat(service.current()).singleElement().extracting(AppNotice::kind).isEqualTo(AppNotice.Kind.APPROVAL);
        when(approvals.listPending()).thenReturn(ImmutableList.of());
        show(task, investigation, validation.finish(TurnState.FAILED, AgentMetrics.empty(), Optional.of("Sign in required"), NOW.plusSeconds(20)));
        assertThat(service.current()).singleElement().extracting(AppNotice::kind).isEqualTo(AppNotice.Kind.FAILURE);

        show(task, investigation, validation.finish(TurnState.COMPLETED, AgentMetrics.empty(), Optional.empty(), NOW.plusSeconds(20)));
        assertThat(service.current()).isEmpty();
        showRuns(review, run.withTurn(validation.id().toString(), NOW.plusSeconds(12))
                .ended(ReviewRun.State.ACCEPTED, Optional.empty(), NOW.plusSeconds(21)));
        assertThat(service.current()).singleElement().satisfies(notice -> {
            assertThat(notice.kind()).isEqualTo(AppNotice.Kind.TURN_FINISHED);
            assertThat(notice.turnId()).contains(validation.id().toString());
            assertThat(notice.reviewId()).contains(review.id());
        });
    }

    @Test
    void readsLatestTurnsInBatchesWithoutLoadingHistories()
    {
        AgentTask other = created(TaskId.random(), task.workspaceId(), true, "Second task", task.laneId(), task.repository(), task.worktree(), task.defaults(), NOW);
        AgentTurn done = turn().finish(TurnState.COMPLETED, AgentMetrics.empty(), Optional.empty(), NOW.plusSeconds(10));
        AgentTurn active = AgentTurn.accepted(TurnId.random(), other.id(), "other-input", SETTINGS, NOW);
        when(tasks.listRecent(200)).thenReturn(ImmutableList.of(task, other));
        when(tasks.listLive()).thenReturn(ImmutableList.of(other));
        when(turns.findLatest(ImmutableSet.of(task.id(), other.id()))).thenReturn(ImmutableMap.of(task.id(), done, other.id(), active));
        when(turns.findLatestDevelopmentResults(ImmutableSet.of(task.id(), other.id()))).thenReturn(ImmutableMap.of());

        assertThat(service.current()).singleElement().extracting(AppNotice::taskId).isEqualTo(task.id().toString());

        verify(turns).findLatest(ImmutableSet.of(task.id(), other.id()));
        verify(turns).findLatestDevelopmentResults(ImmutableSet.of(task.id(), other.id()));
        verify(turns, never()).list(any());
        verify(reviews, never()).listRuns(any());
    }

    private void show(AgentTask current, AgentTurn... history)
    {
        when(tasks.listRecent(200)).thenReturn(ImmutableList.of(current));
        when(tasks.listLive()).thenReturn(ImmutableList.of(current));
        when(tasks.find(current.id())).thenReturn(Optional.of(current));
        for (AgentTurn turn : history) {
            when(turns.find(turn.id())).thenReturn(Optional.of(turn));
        }
        when(turns.findLatest(anySet())).thenReturn(ImmutableList.copyOf(history).stream().max(comparing(AgentTurn::createdAt))
                .map(turn -> ImmutableMap.of(current.id(), turn)).orElse(ImmutableMap.of()));
        when(turns.findLatestDevelopmentResults(anySet())).thenReturn(ImmutableList.copyOf(history).stream()
                .filter(turn -> turn.developmentOrigin().filter(origin -> origin.kind() == DevelopmentTurnOrigin.Kind.REFINE_SUMMARY).isEmpty())
                .filter(turn -> turn.developmentResult().isPresent()).max(comparing(AgentTurn::createdAt))
                .map(turn -> ImmutableMap.of(current.id(), turn)).orElse(ImmutableMap.of()));
    }

    /** A write to one review's own runs or findings. */
    private void writeReview(AgentReview review)
    {
        writes.written("agent_review_run");
        long written = reviews.countWrites(review.id()) + 1;
        when(reviews.countWrites(review.id())).thenReturn(written);
    }

    private void showRuns(AgentReview review, ReviewRun... history)
    {
        var runs = ImmutableList.copyOf(history);
        ReviewRun latest = runs.stream().max(comparing(ReviewRun::ordinal)).orElseThrow();
        writeReview(review);
        when(reviews.listRuns(review.id())).thenReturn(ImmutableList.sortedCopyOf(comparing(ReviewRun::ordinal), runs));
        when(reviews.summarizeRuns(anySet())).thenReturn(ImmutableMap.of(review.id(), new ReviewRunOverview(
                runs.stream().anyMatch(ReviewRun::active), latest.scope(), latest.commits().size(), latest.diff().size(),
                latest.diff().stream().mapToLong(DiffFile::additions).sum(), latest.diff().stream().mapToLong(DiffFile::deletions).sum(), latest.state(), latest.createdAt(),
                latest.endedAt())));
    }

    private AgentReview automaticReview()
    {
        AgentReview review = pullRequestReview("review", "workspace", "owner/repo", 42, task.id().toString(), NOW).withObservedHead("head", NOW);
        RuleRun run = RuleRun.automatic(new RuleAuthorization("review-rule", "Review changes to my lines", 3), "pr:42:head:head", "owner/repo#42", "Fix recovery",
                NOW.minus(Duration.ofDays(90))).started("review:" + review.id()).finished(RuleRun.Outcome.STARTED);
        AssistantFollow follow = AssistantFollow.ruleReview(task.id().toString(), run.occurredAt(), "Review changes to my lines", run);
        when(follows.follows()).thenReturn(ImmutableList.of(follow));
        when(follows.follow(task.id().toString())).thenReturn(Optional.of(follow));
        when(follows.followsTask(task.id().toString())).thenReturn(true);
        when(tasks.find(task.id())).thenReturn(Optional.of(task));
        when(reviews.listOpenReviews()).thenReturn(ImmutableList.of(review));
        return review;
    }

    private static ReviewFinding finding(String id, int ordinal, String title, String severity, String path, int line)
    {
        return new ReviewFinding(id, "review", "run", ordinal, title, "Why it matters.", Optional.empty(), Optional.of(severity),
                Optional.of(new ReviewAnchor(path, "RIGHT", line, line, ImmutableList.of(), ImmutableList.of())),
                ImmutableList.of(), 1, ReviewFinding.State.OPEN, Optional.empty(), "head",
                false, 0, NOW, NOW, ImmutableList.of(), ReviewFinding.Origin.AUTOMATIC, Optional.empty());
    }

    private static ReviewRun reviewRun(AgentReview review, ReviewRun.State state)
    {
        return reviewRun(review, state, ImmutableList.of());
    }

    private static ReviewRun reviewRun(AgentReview review, ReviewRun.State state, List<String> turnIds)
    {
        return new ReviewRun("run", review.id(), 1, ReviewRun.Scope.FULL, "main", "base", "base", "head", Optional.empty(), Optional.empty(),
                ImmutableList.of(), ImmutableList.of(), turnIds, state, Optional.empty(), Optional.empty(), ImmutableList.of(), false,
                ImmutableMap.of(), ImmutableMap.of(), ImmutableList.of(), Optional.empty(), 0, NOW, NOW.plusSeconds(10),
                state.terminal() ? Optional.of(NOW.plusSeconds(10)) : Optional.empty());
    }

    private static TaskWorktree worktree(TaskId owner)
    {
        return new TaskWorktree(owner, "workspace", new RepositoryIdentity("owner", "repo"), Path.of("/tmp", owner.toString()), "shifting/task/" + owner, "a".repeat(40));
    }

    private AgentTurn turn()
    {
        return turnAt(NOW);
    }

    private AgentTurn turnAt(Instant at)
    {
        return AgentTurn.accepted(TurnId.random(), task.id(), "input-" + at, SETTINGS, at)
                .markDeliveryStarted(at).running(new ProviderTurnRef("provider-" + at), Optional.empty());
    }

    /** A turn Shifting ran after the user's {@code source} turn, ready and in its own words. */
    private AgentTurn followup(AgentTurn source, DevelopmentTurnOrigin.Kind kind, String said, Instant at)
    {
        return AgentTurn.accepted(TurnId.random(), task.id(), kind + "-" + at, SETTINGS, at).withDevelopmentOrigin(new DevelopmentTurnOrigin(kind, source.id()))
                .markDeliveryStarted(at).running(new ProviderTurnRef(kind + "-" + at), Optional.empty())
                .withDevelopmentResult(new DevelopmentResultReport(true, Optional.of(said)))
                .finish(TurnState.COMPLETED, AgentMetrics.empty(), Optional.empty(), at.plusSeconds(5));
    }

    private void approval(AgentTurn turn, ImmutableList<String> scope, String detail)
    {
        var request = new ProviderApprovalRequest(ProviderApprovalRequest.Kind.TOOL, "Permission needed", detail, scope,
                ImmutableList.of(ProviderApprovalRequest.Decision.ALLOW_ONCE, ProviderApprovalRequest.Decision.DENY), false, ProviderAgentEventSource.root(), NOW);
        when(approvals.listPending()).thenReturn(ImmutableList.of(AgentApproval.pending(new ApprovalRequest(ApprovalId.random(), turn.taskId(), turn.id(), request, NOW))));
    }

    private void paused(QueuedAgentInput.State state)
    {
        QueuedAgentInput input = state == QueuedAgentInput.State.UNCERTAIN
                ? queued().starting(TurnId.random(), EventId.random(), NOW).uncertain("Backend restarted", NOW.plusSeconds(10))
                : queued().paused("Backend restarted", NOW.plusSeconds(10));
        when(queues.listQueued(task.id())).thenReturn(ImmutableList.of(input));
    }

    private static PullRequest linked(boolean draft, PullRequestDetail.CiStatus checks, String state)
    {
        return new PullRequest(58, "owner/repo", 58, "Fix recovery", "author", "https://github.com/owner/repo/pull/58", NOW, NOW, PullRequest.Origin.AUTHORED,
                ImmutableList.of(), ImmutableMap.of(), draft, null, null, null, ImmutableList.of(), checks, 0, 0, 0, state, null, null, null, null, null, "shifting/fix-recovery",
                null, null, null, null);
    }

    private QueuedAgentInput queued()
    {
        return QueuedAgentInput.queued(QueuedInputId.random(), task.id(), 1, "next-message", new BlobRef("input.txt", "text/plain", 4), "Next", SETTINGS, NOW);
    }
}
