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
package io.github.shiftinglabs.shifting.app.rules;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.Iterables;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTurn;
import io.github.shiftinglabs.shifting.agent.core.RepositoryIdentity;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TurnId;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTurnStore;
import io.github.shiftinglabs.shifting.agent.spi.DevelopmentResultReport;
import io.github.shiftinglabs.shifting.app.activity.AreaProfile;
import io.github.shiftinglabs.shifting.app.activity.AreaProfiles;
import io.github.shiftinglabs.shifting.app.agent.IssueDevelopmentService;
import io.github.shiftinglabs.shifting.app.answers.ReviewAnswers;
import io.github.shiftinglabs.shifting.app.jira.JiraService;
import io.github.shiftinglabs.shifting.app.memory.GrowthNotes;
import io.github.shiftinglabs.shifting.app.service.InMemoryAppSettingsStore;
import io.github.shiftinglabs.shifting.app.service.credentials.CredentialService;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestRead;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestService;
import io.github.shiftinglabs.shifting.app.service.rules.AgentRuleService;
import io.github.shiftinglabs.shifting.app.service.rules.InMemoryRuleRunStore;
import io.github.shiftinglabs.shifting.app.service.rules.RuleAsk;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceHostingService;
import io.github.shiftinglabs.shifting.core.backport.BackportChainStore;
import io.github.shiftinglabs.shifting.core.domain.CachedPrMetadata;
import io.github.shiftinglabs.shifting.core.domain.DiffFile;
import io.github.shiftinglabs.shifting.core.domain.HandledAction;
import io.github.shiftinglabs.shifting.core.domain.HostedIssueSource;
import io.github.shiftinglabs.shifting.core.domain.IssueTask;
import io.github.shiftinglabs.shifting.core.domain.PrRawDetail;
import io.github.shiftinglabs.shifting.core.domain.PrReviewState;
import io.github.shiftinglabs.shifting.core.domain.PrTimelineEvent;
import io.github.shiftinglabs.shifting.core.domain.PrTimelinePayload;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.domain.PullRequestDetail;
import io.github.shiftinglabs.shifting.core.domain.RepoRef;
import io.github.shiftinglabs.shifting.core.domain.RepositoryIssue;
import io.github.shiftinglabs.shifting.core.domain.RepositoryIssuePage;
import io.github.shiftinglabs.shifting.core.domain.RuleAuthorization;
import io.github.shiftinglabs.shifting.core.domain.RuleRun;
import io.github.shiftinglabs.shifting.core.domain.StoredPrDetail;
import io.github.shiftinglabs.shifting.core.domain.StoredPrDiff;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.domain.Workspace.Topology;
import io.github.shiftinglabs.shifting.core.hosting.HostingServer;
import io.github.shiftinglabs.shifting.core.store.IssueDevelopmentStore;
import io.github.shiftinglabs.shifting.core.store.JiraIssueTaskStore;
import io.github.shiftinglabs.shifting.core.store.PrDetailStore;
import io.github.shiftinglabs.shifting.core.store.PrDiffStore;
import io.github.shiftinglabs.shifting.core.store.PullRequestStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.MockMakers;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static com.google.common.collect.ImmutableMap.toImmutableMap;
import static io.github.shiftinglabs.shifting.core.domain.RuleRun.Verdict.AGREED;
import static io.github.shiftinglabs.shifting.core.domain.RuleRun.Verdict.DISAGREED;
import static io.github.shiftinglabs.shifting.core.domain.RuleRun.Verdict.EDITED;
import static io.github.shiftinglabs.shifting.core.domain.RuleRun.Verdict.PENDING;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.entry;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class TestRuleObserver
{
    private static final Instant SAVED = Instant.parse("2026-11-03T08:00:00Z");
    /** What GitHub's timeline says of that approval. */
    private static final PrTimelineEvent BY_WRITER = new PrTimelineEvent(1L, "reviewed", "reviewer", SAVED, "",
            PrTimelinePayload.builder().authorCanPush(true).build(), Optional.empty());
    private static final Workspace WAREHOUSE = workspace();

    private final MutableClock clock = new MutableClock(SAVED);
    private final InMemoryRuleRunStore runs = new InMemoryRuleRunStore();
    private final AgentRuleService rules = new AgentRuleService(new InMemoryAppSettingsStore(), runs, new ObjectMapper().findAndRegisterModules(), clock);
    private final PullRequestStore pullRequests = mock(PullRequestStore.class);
    private final PullRequestService reads = mock(PullRequestService.class);
    private final PrDiffStore diffs = mock(PrDiffStore.class);
    private final WorkspaceStore workspaces = mock(WorkspaceStore.class);
    private final IssueDevelopmentService issues = mock(IssueDevelopmentService.class);
    private final IssueDevelopmentStore issueTasks = mock(IssueDevelopmentStore.class);
    private final JiraService jira = mock(JiraService.class);
    private final CredentialService credentials = mock(CredentialService.class);
    private final RuleWork work = mock(RuleWork.class);
    private final WorkspaceHostingService hosting = mock(WorkspaceHostingService.class);
    private final PrDetailStore details = mock(PrDetailStore.class);
    private final GrowthNotes growthNotes = mock(GrowthNotes.class);
    private final AreaProfiles areas = mock(AreaProfiles.class);
    private final AgentTaskStore tasks = mock(AgentTaskStore.class);
    private final AgentTurnStore turns = mock(AgentTurnStore.class);
    private final ReviewAnswers answers = mock(ReviewAnswers.class);
    private final RuleObserver observer = new RuleObserver(rules, runs, work, pullRequests, diffs, workspaces, issues, issueTasks, jira, mock(JiraIssueTaskStore.class),
            mock(BackportChainStore.class), credentials, clock, details, reads, mock(RuleLineOwnership.class), hosting, growthNotes, areas, tasks,
            turns, answers);

    @BeforeEach
    void setUp()
    {
        when(workspaces.findAll()).thenReturn(ImmutableList.of(WAREHOUSE));
        when(credentials.cachedLogin()).thenReturn(Optional.of("viewer"));
        when(hosting.viewerLogin(WAREHOUSE.id())).thenReturn(Optional.of("viewer"));
        when(jira.attention()).thenReturn(ImmutableList.of());
        // The built-in issue rule reads the stored issues on every check.
        storedIssues();
    }

    @Test
    void turningARuleOnHasItTakeWhatItWatchedOnceForThatVersion()
    {
        String id = rule("""
                when: pull-request-updated
                does: review
                agrees-when: reviewed
                """);
        candidates(pullRequest(7, "octocat", null, null, SAVED.plusSeconds(60), "clean"));
        tick(Duration.ofMinutes(2));
        assertThat(rules.record(id)).hasSize(1);

        turnOn(id);
        when(work.starting(any())).thenReturn(true);
        tick(Duration.ofMinutes(1));
        tick(Duration.ofMinutes(1));

        assertThat(rules.record(id)).hasSize(2).filteredOn(run -> run.authorization().isPresent()).singleElement()
                .satisfies(run -> assertThat(run.authorization().orElseThrow().ruleVersion()).isEqualTo(rules.list().getFirst().version()));
        verify(work, times(1)).start(any(), any());
    }

    @Test
    void aRuleTurnedOffStillFollowsAMergeAlreadyAccepted()
    {
        String id = rule("""
                when: pull-request-ready
                does: merge
                agrees-when: merged
                """);
        turnOn(id);
        var authorization = rules.authorization(id, rules.list().getFirst().version()).orElseThrow();
        RuleRun queued = RuleRun.automatic(authorization, "pr:7:rule:1:ready:head", "acme/warehouse#7", "Change", SAVED)
                .started("pr:7").finished(RuleRun.Outcome.QUEUED);
        runs.save(queued);
        rules.watch(id);

        tick(Duration.ofMinutes(1));

        verify(work).reconcileMerge(queued);
        verify(work, never()).start(any(), eq(queued));
    }

    @Test
    void aFailedMergeIsFollowedAgainOnceSomebodySendsItsCommitAnew()
    {
        String id = on("""
                when: pull-request-ready
                does: merge
                agrees-when: merged
                """);
        RuleRun failed = RuleRun.automatic(rules.authorization(id, rules.list().getFirst().version()).orElseThrow(), "pr:7:rule:1:ready:head-1", "acme/warehouse#7", "Change",
                SAVED).skip("Could not merge it").finished(RuleRun.Outcome.FAILED);
        runs.save(failed);
        when(pullRequests.findById(7L)).thenReturn(Optional.of(own(7, "octocat", PullRequestDetail.CiStatus.PASSING, true, "APPROVED", SAVED)));
        ready(7, true);
        tick(Duration.ofMinutes(1));
        verify(work, never()).reconcileMerge(any());

        when(work.sentAgain(eq(failed), any())).thenReturn(true);
        tick(Duration.ofMinutes(1));
        verify(work).reconcileMerge(failed);

        // It merged, or somebody closed it.
        PullRequest ended = mock(PullRequest.class, withSettings().mockMaker(MockMakers.INLINE));
        when(ended.id()).thenReturn(7L);
        when(pullRequests.findById(7L)).thenReturn(Optional.of(ended));
        tick(Duration.ofMinutes(1));
        verify(work, times(1)).reconcileMerge(any());
    }

    @Test
    void aMergeInterruptedBeforeItsRunReceiptIsReconciledEvenAfterDeletingTheRule()
    {
        String id = rule("""
                when: pull-request-ready
                does: merge
                agrees-when: merged
                """);
        turnOn(id);
        RuleRun starting = RuleRun.automatic(rules.authorization(id, rules.list().getFirst().version()).orElseThrow(),
                "pr:7:rule:1:ready:head", "acme/warehouse#7", "Change", SAVED);
        runs.save(starting);
        rules.remove(id);

        tick(Duration.ofMinutes(1));

        verify(work).reconcileMerge(starting);
        verify(work, never()).start(any(), any());
    }

    @Test
    void aMergeCutOffInItsFirstLookGoesOnWhileItsRuleStands()
    {
        String id = rule("""
                when: pull-request-ready
                does: merge
                agrees-when: merged
                """);
        turnOn(id);
        RuleRun starting = RuleRun.automatic(rules.authorization(id, rules.list().getFirst().version()).orElseThrow(),
                "pr:7:rule:1:ready:head", "acme/warehouse#7", "Change", SAVED);
        runs.save(starting);

        tick(Duration.ofMinutes(1));

        verify(work).start(any(), eq(starting));
        verify(work, never()).reconcileMerge(any());
    }

    @Test
    void mergeCandidatesAndAtMeUseTheWatchedWorkspacesAccount()
    {
        String id = rule("""
                when: pull-request-ready
                authors: [@me]
                does: merge
                agrees-when: merged
                """);
        turnOn(id);
        when(hosting.viewerLogin(WAREHOUSE.id())).thenReturn(Optional.of("workspace-viewer"));
        PullRequest own = pullRequest(7, "workspace-viewer", null, null, SAVED, "clean", PullRequestDetail.CiStatus.PASSING);
        PullRequest otherAccount = pullRequest(8, "viewer", null, null, SAVED, "clean", PullRequestDetail.CiStatus.PASSING);
        // Green, but approved on no head yet: not ready, as the merge would not be.
        PullRequest waiting = pullRequest(9, "workspace-viewer", null, null, SAVED, "clean", PullRequestDetail.CiStatus.PASSING);
        candidates(own, otherAccount, waiting);
        when(pullRequests.findById(7)).thenReturn(Optional.of(own));
        when(pullRequests.findById(8)).thenReturn(Optional.of(otherAccount));
        when(pullRequests.findById(9)).thenReturn(Optional.of(waiting));
        PrRawDetail raw = mock(PrRawDetail.class, withSettings().mockMaker(MockMakers.INLINE));
        when(raw.headSha()).thenReturn("head-1");
        StoredPrDetail detail = new StoredPrDetail(raw, ImmutableList.of(new PrReviewState(1L, "reviewer", null, false, "APPROVED", SAVED, "", "", "head-1")),
                ImmutableList.of(BY_WRITER), ImmutableList.of(), ImmutableList.of(), true);
        when(details.find(anyLong())).thenReturn(Optional.of(detail));
        when(details.find(9L)).thenReturn(Optional.of(new StoredPrDetail(raw, ImmutableList.of(), ImmutableList.of(), ImmutableList.of(), ImmutableList.of(), true)));

        tick(Duration.ofMinutes(1));

        assertThat(subjects(id)).containsExactly("acme/warehouse#7");
        verify(work, times(1)).start(any(), any());
    }

    @Test
    void aMergeRuleTakesYourPullRequestsWhereverYouMayMergeWatchedOrNot()
    {
        String any = rule("""
                when: pull-request-ready
                does: merge
                agrees-when: merged
                """);
        String mine = rule("""
                when: pull-request-ready
                authors: [@me]
                does: merge
                agrees-when: merged
                """);
        when(workspaces.findAll()).thenReturn(ImmutableList.of());
        candidates(own(7, "viewer", PullRequestDetail.CiStatus.PASSING, true, null, SAVED), own(8, "viewer", PullRequestDetail.CiStatus.PASSING, true, null, SAVED),
                foundAsYours(9, "helper"));
        ready(7, true);
        ready(8, false);
        ready(9, true);

        tick(Duration.ofMinutes(1));

        assertThat(subjects(any)).containsExactly("acme/warehouse#7");
        assertThat(subjects(mine)).containsExactly("acme/warehouse#7");
    }

    @Test
    void aMergeRuleReadsPathsWhereNobodyWatchesButNotWhoseLinesTheyAre()
    {
        String paths = rule("""
                when: pull-request-ready
                paths: [src/storage/**]
                does: merge
                agrees-when: merged
                """);
        String ownLines = rule("""
                when: pull-request-ready
                owned-lines: true
                does: merge
                agrees-when: merged
                """);
        for (String id : ImmutableList.of(paths, ownLines)) {
            turnOn(id);
        }
        when(workspaces.findAll()).thenReturn(ImmutableList.of());
        PullRequest own = own(7, "viewer", PullRequestDetail.CiStatus.PASSING, true, null, SAVED);
        candidates(own);
        when(pullRequests.findById(7)).thenReturn(Optional.of(own));
        ready(7, true);
        PullRequestRead route = mock(PullRequestRead.class, withSettings().mockMaker(MockMakers.INLINE));
        PullRequestDetail fresh = mock(PullRequestDetail.class, withSettings().mockMaker(MockMakers.INLINE));
        when(fresh.headSha()).thenReturn("head-1");
        when(reads.attentionRead(own)).thenReturn(route);
        when(reads.refreshForAction(route)).thenReturn(fresh);
        when(reads.getValidatedPullRequestDiffFiles(route, "head-1")).thenReturn(ImmutableList.of(new DiffFile("src/storage/Pages.java", "modified", 1, 1, "")));

        tick(Duration.ofMinutes(1));

        assertThat(subjects(paths)).containsExactly("acme/warehouse#7");
        assertThat(subjects(ownLines)).isEmpty();
        verify(work, times(1)).start(any(), any());
    }

    @Test
    void aCheckReadsAWorkspacesAccountOnceHoweverManyPullRequestsAreOpen()
    {
        rule("""
                when: pull-request-ready
                does: merge
                agrees-when: merged
                """);
        candidates(own(11, "viewer", PullRequestDetail.CiStatus.PASSING, true, null, SAVED), own(12, "viewer", PullRequestDetail.CiStatus.PASSING, true, null, SAVED),
                own(13, "octocat", PullRequestDetail.CiStatus.PASSING, true, null, SAVED));

        tick(Duration.ofMinutes(1));

        verify(hosting).viewerLogin(WAREHOUSE.id());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void deletingOrEditingARuleStillReconcilesItsAcceptedMerge(boolean deleted)
    {
        String id = rule("""
                when: pull-request-ready
                does: merge
                agrees-when: merged
                """);
        turnOn(id);
        var authorization = rules.authorization(id, rules.list().getFirst().version()).orElseThrow();
        RuleRun queued = RuleRun.automatic(authorization, "pr:7:rule:1:ready:head", "acme/warehouse#7", "Change", SAVED)
                .started("pr:7").finished(RuleRun.Outcome.QUEUED);
        runs.save(queued);
        if (deleted) {
            rules.remove(id);
        }
        else {
            rules.update(id, rules.list().getFirst().text().replace("pull-request-ready", "review-requested")
                    .replace("does: merge", "does: review").replace("agrees-when: merged", "agrees-when: reviewed"));
        }
        doAnswer(invocation -> {
            runs.save(queued.finished(RuleRun.Outcome.MERGED));
            return null;
        }).when(work).reconcileMerge(queued);

        tick(Duration.ofMinutes(1));

        verify(work).reconcileMerge(queued);
        verify(work, never()).start(any(), eq(queued));
        assertThat(runs.findByRule(id)).containsExactly(queued.finished(RuleRun.Outcome.MERGED));
    }

    @Test
    void aReviewRequestThatAwaitsYouRunsOncePerRoundAndAgreesWhenYouReview()
    {
        String id = rule("""
                when: review-requested
                does: review
                agrees-when: reviewed
                """);
        PullRequest asked = pullRequest(7, "octocat", SAVED.plusSeconds(60), null, null, "clean");
        PullRequest undated = new PullRequest(10, "acme/warehouse", 10, "Change 10", "octocat", "https://github.com/acme/warehouse/pull/10", SAVED, SAVED,
                PullRequest.Origin.REVIEW_REQUESTED, ImmutableList.of(), ImmutableMap.of(), false, null, null, null, ImmutableList.of(),
                PullRequestDetail.CiStatus.NONE, 1, 0, 0, "open", null, null, true, "clean", null, "feature", null, null, null, null);
        // GitHub's search for your requests finds your team's too, which names only the team.
        PullRequest team = new PullRequest(12, "acme/warehouse", 12, "Change 12", "octocat", "https://github.com/acme/warehouse/pull/12", SAVED, SAVED,
                PullRequest.Origin.REVIEW_REQUESTED, ImmutableList.of(), ImmutableMap.of(), false, null, null, null, ImmutableList.of("acme/*"),
                PullRequestDetail.CiStatus.NONE, 1, 0, 0, "open", null, null, true, "clean", null, "feature", null, null, SAVED.plusSeconds(60), null);
        candidates(asked, pullRequest(8, "octocat", SAVED.minusSeconds(3600), null, null, "clean"), undated, team);
        when(pullRequests.findById(7)).thenReturn(Optional.of(asked));

        tick(Duration.ofMinutes(2));
        assertThat(rules.record(id)).containsExactly(RuleRun.observed(id, "pr:7:requested:0", "acme/warehouse#7", "Change 7", SAVED.plusSeconds(60)));

        // A later sync that finds the same request stamps it again.
        candidates(pullRequest(7, "octocat", SAVED.plusSeconds(300), null, null, "clean"));
        tick(Duration.ofMinutes(5));
        assertThat(rules.record(id)).hasSize(1);

        PullRequest reviewed = pullRequest(7, "octocat", SAVED.plusSeconds(300), SAVED.plusSeconds(600), null, "clean");
        candidates(reviewed);
        when(pullRequests.findById(7)).thenReturn(Optional.of(reviewed));
        tick(Duration.ofMinutes(5));
        assertThat(rules.record(id)).singleElement().extracting(RuleRun::verdict).isEqualTo(AGREED);

        candidates(pullRequest(7, "octocat", SAVED.plusSeconds(900), SAVED.plusSeconds(600), null, "clean"));
        tick(Duration.ofMinutes(5));
        assertThat(rules.record(id)).extracting(RuleRun::key)
                .containsExactly("pr:7:requested:" + SAVED.plusSeconds(600).getEpochSecond(), "pr:7:requested:0");
    }

    @Test
    void aCaseSaysWhereItWasAndAgainOnceItIsDecided()
    {
        String id = rule("""
                when: review-requested
                does: review
                agrees-when: reviewed
                """);
        PullRequest asked = pullRequest(7, "octocat", SAVED.plusSeconds(60), null, null, "clean");
        candidates(asked);
        when(pullRequests.findById(7)).thenReturn(Optional.of(asked));
        tick(Duration.ofMinutes(2));
        assertThat(runs.places(id)).containsExactly(entry("pr:7:requested:0", ImmutableList.of("authors: octocat")));

        // Its files are read when the user opens it for their review.
        when(areas.changedFiles("acme/warehouse#7")).thenReturn(ImmutableList.of("docs/guide.md"));
        tick(Duration.ofMinutes(1));
        assertThat(runs.places(id)).containsExactly(entry("pr:7:requested:0", ImmutableList.of("authors: octocat")));
        PullRequest reviewed = pullRequest(7, "octocat", SAVED.plusSeconds(60), SAVED.plusSeconds(200), null, "clean");
        candidates(reviewed);
        when(pullRequests.findById(7)).thenReturn(Optional.of(reviewed));
        tick(Duration.ofMinutes(5));
        assertThat(rules.record(id)).singleElement().extracting(RuleRun::verdict).isEqualTo(AGREED);
        assertThat(runs.places(id)).containsExactly(entry("pr:7:requested:0", ImmutableList.of("authors: octocat", "paths: docs/**")));
    }

    @Test
    void whatOneRuleDoesIsNotDoneTwiceNorCountedAsTheUsersOwnWork()
    {
        String everywhere = rule("""
                when: review-requested
                does: review
                agrees-when: reviewed
                """);
        String octocats = rule("""
                when: review-requested
                authors: octocat
                does: review
                agrees-when: reviewed
                """);
        turnOn(octocats);
        when(work.starting(any())).thenReturn(true);
        when(work.judge(any())).thenAnswer(call -> call.getArgument(0));
        candidates(pullRequest(7, "octocat", SAVED.plusSeconds(60), null, null, "clean"), pullRequest(8, "riley", SAVED.plusSeconds(60), null, null, "clean"));
        tick(Duration.ofMinutes(2));
        tick(Duration.ofMinutes(1));
        assertThat(subjects(octocats)).containsExactly("acme/warehouse#7");
        assertThat(subjects(everywhere)).containsExactly("acme/warehouse#8");
        assertThat(subjects("builtin-prepare-reviews")).containsExactly("acme/warehouse#8");

        // Both on, the one kept to a place still goes first.
        turnOn(everywhere);
        candidates(pullRequest(9, "octocat", clock.instant(), null, null, "clean"), pullRequest(10, "riley", clock.instant(), null, null, "clean"));
        tick(Duration.ofMinutes(1));
        assertThat(subjects(octocats)).containsExactlyInAnyOrder("acme/warehouse#7", "acme/warehouse#9");
        assertThat(subjects(everywhere)).containsExactlyInAnyOrder("acme/warehouse#8", "acme/warehouse#10");
        assertThat(subjects("builtin-prepare-reviews")).containsExactly("acme/warehouse#8");
    }

    @Test
    void aRequestFromAHostThatListsNoReviewersIsYours()
    {
        String id = rule("""
                when: review-requested
                does: review
                agrees-when: reviewed
                """);
        candidates(new PullRequest(13, "acme/warehouse", 13, "Change 13", "octocat", "https://gitlab.test/acme/warehouse/-/merge_requests/13", SAVED, SAVED,
                PullRequest.Origin.REVIEW_REQUESTED, ImmutableList.of(), ImmutableMap.of(), false, null, null, null, ImmutableList.of(),
                PullRequestDetail.CiStatus.NONE, 1, 0, 0, "open", null, null, true, "clean", null, "feature", null, null, SAVED.plusSeconds(60), null));

        tick(Duration.ofMinutes(2));

        assertThat(rules.record(id)).extracting(RuleRun::key).containsExactly("pr:13:requested:0");
    }

    @Test
    void aPathRuleWaitsForStoredFilesReadsAMissOnceAndDisagreesWhenItsTimePasses()
    {
        String id = rule("""
                when: pull-request-updated
                paths: [src/storage/**]
                does: review
                agrees-when: reviewed
                """);
        Instant pushed = SAVED.plusSeconds(60);
        candidates(pullRequest(3, "octocat", null, null, pushed, "clean"), pullRequest(4, "octocat", null, null, pushed, "clean"),
                pullRequest(5, "octocat", null, null, pushed, "clean"), pullRequest(6, "viewer", null, null, pushed, "clean"));
        files(3, "src/storage/Blocks.java");
        files(4, "docs/readme.md");
        files(6, "src/storage/Blocks.java");
        when(pullRequests.findById(anyLong())).thenAnswer(call -> Optional.of(pullRequest(call.getArgument(0), "octocat", null, null, pushed, "clean")));

        tick(Duration.ofMinutes(2));
        tick(Duration.ofMinutes(1));
        assertThat(subjects(id)).containsExactly("acme/warehouse#3");
        verify(diffs, times(1)).find(4, null, null);

        files(5, "src/storage/Pages.java");
        tick(Duration.ofMinutes(1));
        assertThat(subjects(id)).containsExactlyInAnyOrder("acme/warehouse#3", "acme/warehouse#5");

        tick(Duration.ofDays(3));
        assertThat(rules.record(id)).extracting(RuleRun::verdict).containsOnly(DISAGREED);

        rules.remove(id);
        candidates(pullRequest(9, "octocat", null, null, clock.instant(), "clean"));
        files(9, "src/storage/Blocks.java");
        tick(Duration.ofMinutes(1));
        assertThat(subjects(id)).doesNotContain("acme/warehouse#9");
    }

    @Test
    void anIssueAssignedToYouWhileShiftingWatchesAgreesWhenATaskStarts()
    {
        String id = rule("""
                when: issue-assigned
                does: task
                agrees-when: started-task
                """);
        when(issueTasks.findTask(eq("github.com"), anyLong())).thenReturn(Optional.empty());
        storedIssues(issue(900, 12, "octocat"), issue(902, 14, "Viewer"));
        tick(Duration.ofMinutes(1));
        storedIssues(issue(900, 12, "Viewer"), issue(902, 14, "Viewer"));
        tick(Duration.ofMinutes(1));
        assertThat(rules.record(id)).singleElement().satisfies(run -> {
            assertThat(run.subject()).isEqualTo("acme/warehouse#12");
            assertThat(run.verdict()).isEqualTo(PENDING);
        });

        when(issueTasks.findTask("github.com", 900)).thenReturn(Optional.of(new IssueTask("task-1", WAREHOUSE.id(),
                new HostedIssueSource("github.com", 900, "acme/warehouse", 12, "https://github.com/acme/warehouse/issues/12", "Issue 12", "", SAVED),
                Optional.empty(), clock.instant())));
        tick(Duration.ofMinutes(1));
        assertThat(rules.record(id)).singleElement().extracting(RuleRun::verdict).isEqualTo(AGREED);
    }

    @Test
    void yourPullRequestFallingBehindWhileShiftingWatchesAgreesWhenTheBranchMoves()
    {
        String id = rule("""
                when: pull-request-behind
                does: rebase
                agrees-when: updated-branch
                """);
        Instant head = SAVED.minus(Duration.ofDays(1));
        candidates(pullRequest(11, "viewer", null, null, head, "clean"), pullRequest(13, "viewer", null, null, head, "dirty"),
                pullRequest(12, "octocat", null, null, head, "behind"));
        tick(Duration.ofMinutes(1));
        candidates(pullRequest(11, "viewer", null, null, head, "behind"), pullRequest(13, "viewer", null, null, head, "dirty"),
                pullRequest(12, "octocat", null, null, head, "behind"));
        when(pullRequests.findById(11)).thenReturn(Optional.of(pullRequest(11, "viewer", null, null, head, "behind")));

        tick(Duration.ofMinutes(1));
        assertThat(rules.record(id)).singleElement().satisfies(run -> {
            assertThat(run.subject()).isEqualTo("acme/warehouse#11");
            assertThat(run.occurredAt()).isEqualTo(SAVED.plus(Duration.ofMinutes(2)));
        });

        when(pullRequests.findById(11)).thenReturn(Optional.of(pullRequest(11, "viewer", null, null, clock.instant().plusSeconds(60), "clean")));
        tick(Duration.ofMinutes(2));
        assertThat(rules.record(id)).singleElement().extracting(RuleRun::verdict).isEqualTo(AGREED);
    }

    @Test
    void aChoreOnYourPullRequestCountsOncePerHeadAndAgreesWhenTheFixIsPushed()
    {
        String id = rule("""
                when: chore-waiting
                does: fix
                agrees-when: updated-branch
                """);
        Instant head = SAVED.minus(Duration.ofDays(1));
        failingSince(SAVED.plusSeconds(90));
        candidates(own(11, "viewer", PullRequestDetail.CiStatus.PASSING, true, null, head));
        tick(Duration.ofMinutes(1));
        // Red checks on yours, then a conflict on another; not one whose review asks for changes, which is yours to answer, nor someone else's.
        candidates(own(11, "viewer", PullRequestDetail.CiStatus.FAILING, true, null, head), own(12, "viewer", PullRequestDetail.CiStatus.PASSING, false, null, head),
                own(13, "viewer", PullRequestDetail.CiStatus.FAILING, true, "CHANGES_REQUESTED", head),
                own(14, "octocat", PullRequestDetail.CiStatus.FAILING, true, null, head));
        tick(Duration.ofMinutes(1));
        tick(Duration.ofMinutes(1));
        assertThat(rules.record(id)).extracting(RuleRun::key)
                .containsExactlyInAnyOrder("pr:11:chore:failing:" + head.getEpochSecond(), "pr:12:chore:conflict:" + head.getEpochSecond());

        when(pullRequests.findById(11)).thenReturn(Optional.of(own(11, "viewer", PullRequestDetail.CiStatus.PENDING, true, null, clock.instant().plusSeconds(60))));
        tick(Duration.ofMinutes(2));
        assertThat(rules.record(id)).filteredOn(run -> run.subject().equals("acme/warehouse#11")).singleElement().extracting(RuleRun::verdict).isEqualTo(AGREED);
        verify(work, never()).start(any(), any());
    }

    @Test
    void aFixRulePreparesEachNewChoreOnceAlsoWhenItMayThenPushByItself()
    {
        String id = rule("""
                when: chore-waiting
                does: fix
                agrees-when: updated-branch
                """);
        turnOn(id);
        when(work.starting(any())).thenReturn(true);
        when(work.judge(any())).thenAnswer(call -> call.getArgument(0));
        Instant head = SAVED.minus(Duration.ofDays(1));
        failingSince(SAVED.plusSeconds(90));
        candidates(own(11, "viewer", PullRequestDetail.CiStatus.PASSING, true, null, head));
        tick(Duration.ofMinutes(1));
        candidates(own(11, "viewer", PullRequestDetail.CiStatus.FAILING, true, null, head));
        tick(Duration.ofMinutes(1));
        tick(Duration.ofMinutes(1));

        RuleRun prepared = Iterables.getOnlyElement(rules.record(id));
        assertThat(prepared.suggestion()).isTrue();
        assertThat(prepared.authorization()).isEmpty();
        assertThat(prepared.key()).isEqualTo("pr:11:chore:failing:" + head.getEpochSecond());
        runs.save(prepared.started("fix:" + TaskId.random() + ":1"));

        // The same failure is not mended a second time because the user handed the push over too; that of a later push is.
        rules.turnOn(id, RuleAsk.Step.PUSH, rules.list().getFirst().version());
        tick(Duration.ofMinutes(1));
        verify(work, times(1)).start(any(), any());
        candidates(own(11, "viewer", PullRequestDetail.CiStatus.FAILING, true, null, SAVED.plusSeconds(100)));
        failingSince(SAVED.plusSeconds(200));
        tick(Duration.ofMinutes(1));
        assertThat(rules.record(id)).hasSize(2).filteredOn(run -> run.authorization().isPresent()).singleElement().extracting(RuleRun::key)
                .isEqualTo("pr:11:rule:" + rules.list().getFirst().version() + ":chore:failing:" + SAVED.plusSeconds(100).getEpochSecond());
        verify(work, times(2)).start(any(), any());
    }

    @Test
    void failedChecksCountOncePerPushWhereverYouMayRunThemAgainAndAgreeWhenYouDo()
    {
        String id = rule("""
                when: checks-failed
                does: rerun
                agrees-when: reran-checks
                """);
        Instant head = SAVED.minus(Duration.ofDays(1));
        // They failed while Shifting was closed, so the first check already finds them so; the time is stored.
        failingSince(SAVED.plusSeconds(20));
        writable(11, true);
        writable(12, false);
        writable(13, true);
        writable(14, true);
        writable(15, true);
        when(workspaces.findAll()).thenReturn(ImmutableList.of());
        candidates(own(11, "viewer", PullRequestDetail.CiStatus.FAILING, true, null, head),
                // Not where you may not write, not one whose conflict takes a push anyway, not someone else's, and not one that never failed.
                own(12, "viewer", PullRequestDetail.CiStatus.FAILING, true, null, head), own(13, "viewer", PullRequestDetail.CiStatus.FAILING, false, null, head),
                own(14, "octocat", PullRequestDetail.CiStatus.FAILING, true, null, head), own(15, "viewer", PullRequestDetail.CiStatus.PASSING, true, null, head));
        tick(Duration.ofMinutes(1));
        tick(Duration.ofMinutes(1));
        assertThat(rules.record(id)).singleElement().satisfies(run -> {
            assertThat(run.key()).isEqualTo("pr:11:checks:" + head.getEpochSecond());
            assertThat(run.occurredAt()).isEqualTo(SAVED.plusSeconds(20));
            assertThat(run.verdict()).isEqualTo(PENDING);
        });

        // You ran them again yourself: the same push shows another result.
        when(pullRequests.findById(11)).thenReturn(Optional.of(own(11, "viewer", PullRequestDetail.CiStatus.PENDING, true, null, head)));
        failingSince(clock.instant());
        tick(Duration.ofMinutes(1));
        assertThat(rules.record(id)).singleElement().extracting(RuleRun::verdict).isEqualTo(AGREED);
        verify(work, never()).start(any(), any());
    }

    @Test
    void reviewersCommentsCountOncePerNewestOneOnYourPullRequestAndAgreeWhenYouAnswer()
    {
        String id = rule("""
                when: reviewer-commented
                does: answer
                agrees-when: sent-answers
                """);
        when(work.starting(any())).thenReturn(true);
        PullRequest yours = own(11, "viewer", PullRequestDetail.CiStatus.PASSING, true, null, SAVED);
        candidates(yours, own(12, "octocat", PullRequestDetail.CiStatus.PASSING, true, null, SAVED));
        when(pullRequests.findById(11)).thenReturn(Optional.of(yours));
        when(answers.unanswered(WAREHOUSE.id(), yours)).thenReturn(Optional.of(new ReviewAnswers.Unanswered(501, SAVED.plusSeconds(20))));
        tick(Duration.ofMinutes(1));
        tick(Duration.ofMinutes(1));
        assertThat(rules.record(id)).singleElement().satisfies(run -> {
            assertThat(run.key()).isEqualTo("pr:11:comments:501");
            assertThat(run.occurredAt()).isEqualTo(SAVED.plusSeconds(20));
            assertThat(run.verdict()).isEqualTo(PENDING);
        });
        verify(answers, never()).unanswered(any(), argThat(pr -> pr.id() == 12));
        verify(work, never()).start(any(), any());

        when(answers.answeredByUser(yours, 501, SAVED.plusSeconds(20))).thenReturn(true);
        tick(Duration.ofMinutes(1));
        assertThat(rules.record(id)).singleElement().extracting(RuleRun::verdict).isEqualTo(AGREED);

        // Once it is on, a newer comment has the agent answer.
        turnOn(id);
        when(answers.unanswered(WAREHOUSE.id(), yours)).thenReturn(Optional.of(new ReviewAnswers.Unanswered(502, clock.instant())));
        tick(Duration.ofMinutes(6));
        tick(Duration.ofMinutes(1));
        verify(work, times(1)).start(any(), argThat(run -> run.key().equals("pr:11:comments:502") && run.suggestion()));
    }

    @Test
    void aFailedCheckIsAChoreOnlyOnceTheRuleThatRunsItAgainIsDone()
    {
        String chores = on("""
                when: chore-waiting
                does: fix
                agrees-when: updated-branch
                """);
        String again = on("""
                when: checks-failed
                does: rerun
                agrees-when: reran-checks
                """);
        when(work.starting(any())).thenReturn(true);
        failingSince(SAVED.plusSeconds(20));
        writable(11, true);
        candidates(own(11, "viewer", PullRequestDetail.CiStatus.FAILING, true, null, SAVED));

        tick(Duration.ofMinutes(1));
        RuleRun rerun = rules.record(again).getFirst();
        assertThat(rerun.starting()).isTrue();
        assertThat(rules.record(chores)).isEmpty();
        // It waits for the other jobs, which is still its own business.
        runs.save(rerun.finished(RuleRun.Outcome.WAITING));
        tick(Duration.ofMinutes(1));
        assertThat(rules.record(chores)).isEmpty();

        // The log says the change is at fault, so the task gets it.
        runs.save(rerun.because("build failed: a class is missing").skip("build failed: a class is missing"));
        tick(Duration.ofMinutes(1));
        assertThat(rules.record(chores)).singleElement().satisfies(run -> assertThat(run.starting()).isTrue());
        verify(work, times(1)).start(any(), argThat(run -> run.ruleId().equals(chores)));
    }

    @Test
    void whatARuleDidForAPushIsNotDoneAgainWhenItIsTurnedOnAnew()
    {
        String id = on("""
                when: checks-failed
                does: rerun
                agrees-when: reran-checks
                """);
        when(work.starting(any())).thenReturn(true);
        failingSince(SAVED.plusSeconds(20));
        writable(11, true);
        candidates(own(11, "viewer", PullRequestDetail.CiStatus.FAILING, true, null, SAVED));
        tick(Duration.ofMinutes(1));
        runs.save(rules.record(id).getFirst().because("A test timed out").started("rerun:" + clock.instant()).finished(RuleRun.Outcome.STARTED));

        rules.watch(id);
        turnOn(id);
        tick(Duration.ofMinutes(1));
        assertThat(rules.record(id)).hasSize(1);

        // The next push is another matter.
        candidates(own(11, "viewer", PullRequestDetail.CiStatus.FAILING, true, null, SAVED.plusSeconds(90)));
        failingSince(SAVED.plusSeconds(100));
        tick(Duration.ofMinutes(1));
        assertThat(rules.record(id)).hasSize(2);
        verify(work, times(2)).start(any(), any());
    }

    @Test
    void rerunsHaveADailyLimitOfTheirOwn()
    {
        String again = on("""
                when: checks-failed
                does: rerun
                agrees-when: reran-checks
                """);
        String reviews = on("""
                when: review-requested
                does: review
                agrees-when: reviewed
                """);
        when(work.starting(any())).thenReturn(true);
        failingSince(SAVED.plusSeconds(20));
        List<PullRequest> open = new ArrayList<>();
        for (int id = 1; id <= RuleObserver.DAILY + 1; id++) {
            writable(id, true);
            open.add(own(id, "viewer", PullRequestDetail.CiStatus.FAILING, true, null, SAVED));
        }
        open.add(pullRequest(40, "octocat", SAVED.plusSeconds(60), null, null, "clean"));
        candidates(open.toArray(PullRequest[]::new));

        tick(Duration.ofMinutes(2));
        assertThat(rules.record(again)).filteredOn(run -> run.skipped().isPresent()).singleElement().extracting(RuleRun::skipped).isEqualTo(Optional.of("Daily limit"));
        assertThat(rules.record(again)).filteredOn(RuleRun::starting).hasSize(RuleObserver.DAILY);
        // They take none of the day's starts from a rule that starts an agent.
        assertThat(rules.record(reviews)).singleElement().satisfies(run -> assertThat(run.starting()).isTrue());
    }

    @Test
    void aRuleThatStartsWorkOnlyWatchesWhereYouAreGrowingAndItsRecordStillCounts()
    {
        String id = on("""
                when: review-requested
                does: review
                agrees-when: reviewed
                """);
        when(work.starting(any(RuleRun.class))).thenReturn(true);
        // Growing in plugin/storage; catalog's note the user called wrong, and the repository's root is no growing area.
        growing(new GrowthNotes.Note("grow:plugin/storage", "plugin/storage", "Contributor, rising", false),
                new GrowthNotes.Note("grow:catalog", "catalog", "New, just started", true));
        placed(30, "acme/warehouse:plugin/storage");
        placed(31, "acme/warehouse:catalog");
        placed(32, "acme/warehouse");
        candidates(pullRequest(30, "octocat", SAVED.plusSeconds(60), null, null, "clean"), pullRequest(31, "octocat", SAVED.plusSeconds(61), null, null, "clean"),
                pullRequest(32, "octocat", SAVED.plusSeconds(62), null, null, "clean"));

        tick(Duration.ofMinutes(2));
        assertThat(rules.record(id)).extracting(RuleRun::subject, RuleRun::suggestion, run -> run.skipped().orElse("")).containsExactlyInAnyOrder(
                        tuple("acme/warehouse#30", false, "You’re growing in plugin/storage (Contributor, rising), so it only watched"),
                        tuple("acme/warehouse#31", true, ""),
                        tuple("acme/warehouse#32", true, ""));
        verify(work, times(2)).start(any(), any());

        when(pullRequests.findById(30)).thenReturn(Optional.of(pullRequest(30, "octocat", SAVED.plusSeconds(60), clock.instant().plusSeconds(30), null, "clean")));
        tick(Duration.ofMinutes(1));
        assertThat(rules.record(id)).filteredOn(run -> run.subject().equals("acme/warehouse#30")).singleElement().extracting(RuleRun::verdict).isEqualTo(AGREED);
    }

    @Test
    void aReviewRuleThatActsOnlyWatchesWhereYouAreGrowingDecidedOncePerEvent()
    {
        String id = rule("""
                when: pull-request-updated
                does: review
                agrees-when: reviewed
                """);
        turnOn(id);
        growing(new GrowthNotes.Note("grow:plugin/storage", "plugin/storage", "Contributor, rising", false));
        placed(30, "acme/warehouse:plugin/storage");
        candidates(pullRequest(30, "octocat", null, null, SAVED.plusSeconds(60), "clean"));

        tick(Duration.ofMinutes(2));
        tick(Duration.ofMinutes(1));
        assertThat(rules.record(id)).singleElement().satisfies(run -> {
            assertThat(run.authorization()).isEmpty();
            assertThat(run.key()).isEqualTo("pr:30:rule:" + rules.list().getFirst().version() + ":head:" + SAVED.plusSeconds(60).getEpochSecond());
            assertThat(run.skipped()).hasValueSatisfying(reason -> assertThat(reason).startsWith("You’re growing in plugin/storage"));
        });
        verify(work, never()).start(any(), any());
        verify(growthNotes, times(1)).notes(WAREHOUSE.id());
    }

    @Test
    void aRuleThatPreparesStartsItsWorkUpToItsDailyLimit()
    {
        String id = on("""
                when: review-requested
                does: review
                agrees-when: reviewed
                """);
        when(work.starting(any(RuleRun.class))).thenReturn(true);
        // A pull request outside the watched repositories cannot be reviewed, and so must not take one of the day's suggestions.
        when(work.cannotStart(any(), any())).thenAnswer(call -> call.<RuleRun>getArgument(1).key().startsWith("pr:20:")
                ? Optional.of("Not in a watched repository") : Optional.empty());
        candidates(pullRequest(20, "octocat", SAVED.plusSeconds(59), null, null, "clean"), pullRequest(21, "octocat", SAVED.plusSeconds(60), null, null, "clean"),
                pullRequest(22, "octocat", SAVED.plusSeconds(61), null, null, "clean"), pullRequest(23, "octocat", SAVED.plusSeconds(62), null, null, "clean"),
                pullRequest(24, "octocat", SAVED.plusSeconds(63), null, null, "clean"));

        tick(Duration.ofMinutes(2));
        List<RuleRun> suggestions = rules.record(id).stream().filter(RuleRun::suggestion).toList();
        assertThat(suggestions).hasSize(5);
        assertThat(suggestions).filteredOn(run -> run.skipped().isPresent()).extracting(run -> run.subject() + " " + run.skipped().orElseThrow())
                .containsExactlyInAnyOrder("acme/warehouse#20 Not in a watched repository", "acme/warehouse#24 Daily limit");
        verify(work, times(3)).start(any(), any());
        tick(Duration.ofMinutes(1));
        verify(work, times(3)).start(any(), any());
    }

    @Test
    void aStartThatEndsWhileTheRecordIsLookedAtIsNotMadeAgain()
    {
        String id = on("""
                when: pull-request-updated
                does: review
                agrees-when: reviewed
                """);
        candidates(pullRequest(7, "octocat", null, null, SAVED.plusSeconds(60), "clean"));
        when(work.starting(any())).thenReturn(true);
        tick(Duration.ofMinutes(2));
        RuleRun starting = rules.record(id).getFirst();
        assertThat(starting.authorization()).isPresent();
        assertThat(starting.starting()).isTrue();

        // It ends once the next pass has read the record.
        RuleRun done = starting.started("review:review-7").because("it names you").finished(RuleRun.Outcome.STARTED);
        when(work.starting(any())).thenAnswer(_ -> {
            runs.save(done);
            return false;
        });
        tick(Duration.ofMinutes(1));
        assertThat(rules.record(id)).containsExactly(done);
        verify(work, times(1)).start(any(), any());
    }

    @Test
    void aSuggestionStillStartingWhenShiftingStoppedIsSetAsideAndOthersTakeTheirWorksVerdict()
    {
        String id = on("""
                when: review-requested
                does: review
                agrees-when: reviewed
                """);
        RuleRun stranded = RuleRun.suggested(id, "pr:31:requested:0", "acme/warehouse#31", "Change 31", SAVED.plusSeconds(60));
        RuleRun edited = RuleRun.suggested(id, "pr:32:requested:0", "acme/warehouse#32", "Change 32", SAVED.plusSeconds(60)).started("review:review-32");
        RuleRun ignored = RuleRun.suggested(id, "pr:33:requested:0", "acme/warehouse#33", "Change 33", SAVED.plusSeconds(60)).started("review:review-33");
        runs.save(stranded);
        runs.save(edited);
        runs.save(ignored);
        when(work.judge(any(RuleRun.class))).thenAnswer(call -> call.getArgument(0));
        when(work.judge(edited)).thenReturn(edited.decide(EDITED));
        candidates();

        tick(Duration.ofMinutes(2));
        assertThat(rules.record(id)).filteredOn(RuleRun::suggestion).extracting(RuleRun::key, RuleRun::verdict, run -> run.skipped().orElse(""))
                .containsExactlyInAnyOrder(tuple("pr:31:requested:0", PENDING, "Shifting stopped before the work started"), tuple("pr:32:requested:0", EDITED, ""),
                        tuple("pr:33:requested:0", PENDING, ""));
        tick(Duration.ofDays(3));
        assertThat(rules.record(id)).filteredOn(run -> run.key().equals("pr:33:requested:0")).singleElement().extracting(RuleRun::verdict).isEqualTo(DISAGREED);
        verify(work, never()).start(any(), any());
    }

    @Test
    void aSecondFixTheUserDidNotUseStopsItsRuleBeforeItStartsAnother()
    {
        String id = on("""
                when: chore-waiting
                does: fix
                agrees-when: updated-branch
                """);
        when(work.starting(any())).thenReturn(true);
        when(work.judge(any())).thenAnswer(call -> call.getArgument(0));
        RuleRun first = RuleRun.suggested(id, "pr:31:chore:failing:0", "acme/warehouse#31", "Change 31", SAVED.plusSeconds(60)).started("fix:" + TaskId.random() + ":1");
        RuleRun second = RuleRun.suggested(id, "pr:32:chore:failing:0", "acme/warehouse#32", "Change 32", SAVED.plusSeconds(61)).started("fix:" + TaskId.random() + ":2");
        runs.save(first.decide(DISAGREED));
        runs.save(second);
        when(work.judge(second)).thenReturn(second.decide(DISAGREED));
        failingSince(SAVED.plusSeconds(90));
        candidates(own(11, "viewer", PullRequestDetail.CiStatus.FAILING, true, null, SAVED));

        tick(Duration.ofMinutes(2));
        tick(Duration.ofMinutes(1));
        assertThat(rules.record(id)).containsExactlyInAnyOrder(first.decide(DISAGREED), second.decide(DISAGREED));
        verify(work, never()).start(any(), any());

        // What came up in the meantime is not lost once they have it go on.
        rules.turnOn(id, RuleAsk.Step.KEEP, rules.list().getFirst().version());
        tick(Duration.ofMinutes(1));
        verify(work, times(1)).start(any(), argThat(run -> run.subject().equals("acme/warehouse#11")));
    }

    @Test
    void whatWaitsForAClickWaitsHoweverLongTheUserTakes()
    {
        String id = on("""
                when: chore-waiting
                does: fix
                agrees-when: updated-branch
                """);
        rules.turnOn(id, RuleAsk.Step.PUSH, rules.list().getFirst().version());
        RuleAuthorization leave = rules.authorization(id, rules.list().getFirst().version()).orElseThrow();
        RuleRun waits = RuleRun.suggested(id, "pr:31:chore:failing:0", "acme/warehouse#31", "Change 31", SAVED.plusSeconds(60)).started("fix:" + TaskId.random() + ":1");
        // One it was to push itself comes to the user when its tests fail, and one its task took over with a message never does.
        RuleRun failed = RuleRun.automatic(leave, "pr:32:rule:2:chore:failing:0", "acme/warehouse#32", "Change 32", SAVED.plusSeconds(60))
                .started("fix:" + TaskId.random() + ":2").finished(RuleRun.Outcome.STARTED);
        RuleRun handedOver = RuleRun.automatic(leave, "pr:33:rule:2:chore:failing:0", "acme/warehouse#33", "Change 33", SAVED.plusSeconds(60))
                .started("fix:" + TaskId.random()).finished(RuleRun.Outcome.STARTED);
        ImmutableList.of(waits, failed, handedOver).forEach(runs::save);
        when(work.judge(any())).thenAnswer(call -> call.getArgument(0));
        candidates();

        tick(Duration.ofDays(20));
        assertThat(rules.record(id)).containsExactlyInAnyOrder(waits, failed, handedOver);

        when(work.judge(waits)).thenReturn(waits.decide(AGREED));
        when(work.judge(failed)).thenReturn(failed.decide(DISAGREED));
        tick(Duration.ofMinutes(1));
        assertThat(rules.record(id)).containsExactlyInAnyOrder(waits.decide(AGREED), failed.decide(DISAGREED), handedOver);
    }

    @Test
    void aStartThatEndsDuringTheCheckKeepsWhatItCameTo()
    {
        String id = on("""
                when: review-requested
                does: review
                agrees-when: reviewed
                """);
        RuleRun starting = RuleRun.suggested(id, "pr:31:requested:0", "acme/warehouse#31", "Change 31", SAVED.plusSeconds(60));
        runs.save(starting);
        when(work.starting(starting)).thenAnswer(_ -> {
            runs.save(starting.started("review:review-31"));
            return false;
        });
        candidates();

        tick(Duration.ofMinutes(2));

        assertThat(rules.record(id)).containsExactly(starting.started("review:review-31"));
    }

    @Test
    void aTaskWhoseAgentCalledItsWorkReadyCountsOncePerTurnAndAgreesWhenYouAskForChanges()
    {
        String id = rule("""
                when: task-ready
                does: check
                agrees-when: asked-for-changes
                """);
        AgentTask yours = task(true);
        AgentTask review = task(false);
        AgentTask held = task(true);
        when(tasks.listLive()).thenReturn(ImmutableList.of(yours, review, held));
        AgentTurn ready = turn("composer:1", SAVED.plusSeconds(10), Optional.of(new DevelopmentResultReport(true, Optional.of("Done, with tests."))));
        AgentTurn reviewed = turn("review:1", SAVED.plusSeconds(10), Optional.of(new DevelopmentResultReport(true, Optional.empty())));
        AgentTurn asking = turn("composer:2", SAVED.plusSeconds(10), Optional.of(new DevelopmentResultReport(false, Optional.of("Which store should it use?"))));
        // Built before stubbing: reading a mock's id inside thenReturn would interrupt the stub.
        Map<TaskId, AgentTurn> results = ImmutableMap.of(yours.id(), ready, review.id(), reviewed, held.id(), asking);
        when(turns.findLatestDevelopmentResults(any())).thenReturn(results);
        tick(Duration.ofMinutes(1));
        tick(Duration.ofMinutes(1));
        // Only your own development task whose agent called the work ready, once for that turn.
        assertThat(rules.record(id)).singleElement().satisfies(run -> {
            assertThat(run.key()).isEqualTo("task:" + yours.id() + ":" + ready.id());
            assertThat(run.subject()).isEqualTo("acme/warehouse");
            assertThat(run.title()).isEqualTo("Retry uploads");
        });

        // A rule's own message to the task is not yours; your own words after the ready work agree.
        AgentTurn sentByRule = turn("rule:other:task", clock.instant().plusSeconds(1), Optional.empty());
        when(turns.list(yours.id())).thenReturn(ImmutableList.of(ready, sentByRule));
        tick(Duration.ofMinutes(1));
        assertThat(rules.record(id)).singleElement().extracting(RuleRun::verdict).isEqualTo(PENDING);
        AgentTurn asked = turn("composer:3", clock.instant().plusSeconds(1), Optional.empty());
        when(turns.list(yours.id())).thenReturn(ImmutableList.of(ready, sentByRule, asked));
        tick(Duration.ofMinutes(1));
        assertThat(rules.record(id)).singleElement().extracting(RuleRun::verdict).isEqualTo(AGREED);
        verify(work, never()).start(any(), any());
    }

    @Test
    void aTaskCheckThatIsOnStartsOnceForEachReadyTurn()
    {
        String id = rule("""
                when: task-ready
                does: check
                agrees-when: asked-for-changes
                """);
        turnOn(id);
        when(work.starting(any())).thenReturn(true);
        AgentTask yours = task(true);
        when(tasks.listLive()).thenReturn(ImmutableList.of(yours));
        AgentTurn ready = turn("composer:1", clock.instant().plusSeconds(10), Optional.of(new DevelopmentResultReport(true, Optional.empty())));
        Map<TaskId, AgentTurn> results = ImmutableMap.of(yours.id(), ready);
        when(turns.findLatestDevelopmentResults(any())).thenReturn(results);
        tick(Duration.ofMinutes(1));
        tick(Duration.ofMinutes(1));

        // The key of a rule that acts by itself carries its version before the turn, which the check reads back.
        assertThat(rules.record(id)).singleElement().satisfies(run -> {
            assertThat(run.authorization()).isPresent();
            assertThat(run.key()).isEqualTo("task:" + yours.id() + ":rule:" + rules.list().getFirst().version() + ":" + ready.id());
        });
        verify(work, times(1)).start(any(), any());
    }

    /** A live task in the watched repository: your own development task, or one Shifting runs for itself, such as a review. */
    private static AgentTask task(boolean interactive)
    {
        AgentTask task = mock(AgentTask.class, withSettings().mockMaker(MockMakers.INLINE));
        when(task.id()).thenReturn(new TaskId(UUID.randomUUID()));
        when(task.interactive()).thenReturn(interactive);
        when(task.archivedAt()).thenReturn(Optional.empty());
        when(task.workspaceId()).thenReturn(Optional.of(WAREHOUSE.id()));
        when(task.repository()).thenReturn(new RepositoryIdentity("acme", "warehouse"));
        when(task.title()).thenReturn("Retry uploads");
        return task;
    }

    private static AgentTurn turn(String key, Instant at, Optional<DevelopmentResultReport> result)
    {
        AgentTurn turn = mock(AgentTurn.class, withSettings().mockMaker(MockMakers.INLINE));
        when(turn.id()).thenReturn(new TurnId(UUID.randomUUID()));
        when(turn.idempotencyKey()).thenReturn(key);
        when(turn.createdAt()).thenReturn(at.minusSeconds(5));
        when(turn.endedAt()).thenReturn(Optional.of(at));
        when(turn.developmentOrigin()).thenReturn(Optional.empty());
        when(turn.developmentResult()).thenReturn(result);
        return turn;
    }

    private String rule(String header)
    {
        return rules.add("---\nname: Test rule\n" + header + "---\nDo the work.\n").stream().filter(view -> !view.builtIn()).toList().getLast().id();
    }

    private String on(String header)
    {
        String id = rule(header);
        turnOn(id);
        return id;
    }

    private void turnOn(String id)
    {
        rules.turnOn(id, RuleAsk.Step.TURN_ON, rules.list().stream().filter(rule -> rule.id().equals(id)).findFirst().orElseThrow().version());
    }

    private void tick(Duration later)
    {
        clock.advance(later);
        observer.observe();
    }

    private List<String> subjects(String id)
    {
        return rules.record(id).stream().map(RuleRun::subject).toList();
    }

    private void growing(GrowthNotes.Note... notes)
    {
        when(growthNotes.notes(WAREHOUSE.id())).thenReturn(ImmutableList.copyOf(notes));
        when(areas.current()).thenReturn(new AreaProfile(Optional.empty(), ImmutableList.of(), ImmutableMap.of()));
    }

    /** Where Today places the pull request's work, as an area key. */
    private void placed(long id, String area)
    {
        when(areas.areaOf(eq("acme/warehouse"), eq(id), eq("Change " + id), any(AreaProfile.class))).thenReturn(area);
    }

    private void candidates(PullRequest... rows)
    {
        when(reads.storedCandidates()).thenReturn(ImmutableList.copyOf(rows));
    }

    /** When the checks of every pull request came to what they show now. */
    private void failingSince(Instant at)
    {
        doAnswer(call -> call.<Set<Long>>getArgument(0).stream().collect(toImmutableMap(id -> id, id -> at))).when(pullRequests).findCiStatusTimes(any());
    }

    /** Whether you may write to the pull request's repository, as its details say. */
    private void writable(long id, boolean writes)
    {
        CachedPrMetadata metadata = mock(CachedPrMetadata.class, withSettings().mockMaker(MockMakers.INLINE));
        when(metadata.viewerCanWrite()).thenReturn(Optional.of(writes));
        when(details.findMetadata(id)).thenReturn(Optional.of(metadata));
    }

    private void storedIssues(RepositoryIssue... rows)
    {
        when(issues.attentionWithoutBodies(WAREHOUSE.id())).thenReturn(new RepositoryIssuePage(1, WAREHOUSE.monitoredRepository(),
                ImmutableList.copyOf(rows), 0, Integer.MAX_VALUE, rows.length, false, Optional.empty()));
    }

    private void files(long prId, String file)
    {
        when(diffs.find(prId, null, null)).thenReturn(Optional.of(new StoredPrDiff(ImmutableList.of(new DiffFile(file, "modified", 1, 0, "+")), ImmutableList.of())));
    }

    private static PullRequest pullRequest(long id, String author, Instant requested, Instant reviewed, Instant head, String mergeState)
    {
        return pullRequest(id, author, requested, reviewed, head, mergeState, PullRequestDetail.CiStatus.NONE);
    }

    private static PullRequest pullRequest(long id, String author, Instant requested, Instant reviewed, Instant head, String mergeState, PullRequestDetail.CiStatus ci)
    {
        return new PullRequest(id, "acme/warehouse", (int) id, "Change " + id, author, "https://github.com/acme/warehouse/pull/" + id, SAVED, SAVED,
                PullRequest.Origin.OTHER, ImmutableList.of(), ImmutableMap.of(), false, null, reviewed, reviewed == null ? null : HandledAction.COMMENTED,
                requested == null ? ImmutableList.of() : ImmutableList.of("viewer"), ci,
                1, 0, 0, "open", null, null, true, mergeState, head, "feature", null, null, requested, null);
    }

    /** An open pull request of {@code author}'s, with its checks, whether it merges cleanly, the review's decision and its last push. */
    private static PullRequest own(long id, String author, PullRequestDetail.CiStatus ci, boolean mergeable, String decision, Instant head)
    {
        return new PullRequest(id, "acme/warehouse", (int) id, "Change " + id, author, "https://github.com/acme/warehouse/pull/" + id, SAVED, SAVED,
                PullRequest.Origin.OTHER, ImmutableList.of(), ImmutableMap.of(), false, null, null, null, ImmutableList.of(), ci,
                1, 0, 0, "open", null, null, mergeable, mergeable ? "clean" : "dirty", head, "feature", null, null, null, decision);
    }

    private static RepositoryIssue issue(long id, int number, String assignee)
    {
        return new RepositoryIssue(id, number, "Issue " + number, "", "octocat", "", "https://github.com/acme/warehouse/issues/" + number, ImmutableList.of(),
                ImmutableList.of(assignee), 0, SAVED, SAVED.plusSeconds(60), Optional.empty());
    }

    /** GitHub's search finds it among the user's, but somebody else opened it. */
    private static PullRequest foundAsYours(long id, String author)
    {
        return new PullRequest(id, "acme/warehouse", (int) id, "Change " + id, author, "https://github.com/acme/warehouse/pull/" + id, SAVED, SAVED,
                PullRequest.Origin.AUTHORED, ImmutableList.of(), ImmutableMap.of(), false, null, null, null, ImmutableList.of(), PullRequestDetail.CiStatus.PASSING,
                1, 0, 0, "open", null, null, true, "clean", SAVED, "feature", null, null, null, null);
    }

    /** Stores its detail as approved on its head, with whether the user may write there. */
    private void ready(long id, boolean writes)
    {
        PrRawDetail raw = mock(PrRawDetail.class, withSettings().mockMaker(MockMakers.INLINE));
        when(raw.headSha()).thenReturn("head-1");
        when(details.find(id)).thenReturn(Optional.of(new StoredPrDetail(raw,
                ImmutableList.of(new PrReviewState(1L, "reviewer", null, false, "APPROVED", SAVED, "", "", "head-1")),
                ImmutableList.of(BY_WRITER), ImmutableList.of(), ImmutableList.of(), writes)));
    }

    private static Workspace workspace()
    {
        RepoRef repository = RepoRef.of("acme", "warehouse");
        return new Workspace("ws1", "Warehouse", 1, repository, Optional.empty(), Optional.empty(), 1, repository, Topology.DIRECT, "main",
                "https://github.com/acme/warehouse.git", Optional.empty(), Optional.empty(), "/tmp/shifting-rules/ws1", Optional.of(SAVED), Optional.of(SAVED), 0,
                SAVED, SAVED, HostingServer.GITHUB_COM);
    }

    private static final class MutableClock
            extends Clock
    {
        private Instant now;

        private MutableClock(Instant now)
        {
            this.now = now;
        }

        void advance(Duration amount)
        {
            now = now.plus(amount);
        }

        @Override
        public ZoneId getZone()
        {
            return ZoneOffset.UTC;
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
