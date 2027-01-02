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
package io.github.shiftinglabs.shifting.app.review;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.codej.TurnResult;
import io.github.shiftinglabs.codej.Usage;
import io.github.shiftinglabs.shifting.agent.core.AgentApprovalService;
import io.github.shiftinglabs.shifting.agent.core.AgentCompletionService;
import io.github.shiftinglabs.shifting.agent.core.AgentConflictException;
import io.github.shiftinglabs.shifting.agent.core.AgentEventService;
import io.github.shiftinglabs.shifting.agent.core.AgentMetrics;
import io.github.shiftinglabs.shifting.agent.core.AgentResourceService;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskDefaults;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskNotFoundException;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskService;
import io.github.shiftinglabs.shifting.agent.core.AgentTurn;
import io.github.shiftinglabs.shifting.agent.core.AgentTurnService;
import io.github.shiftinglabs.shifting.agent.core.AgentTurnSettings;
import io.github.shiftinglabs.shifting.agent.core.BlobRef;
import io.github.shiftinglabs.shifting.agent.core.CompleteAgentTaskCommand;
import io.github.shiftinglabs.shifting.agent.core.CreateAgentTaskCommand;
import io.github.shiftinglabs.shifting.agent.core.EventId;
import io.github.shiftinglabs.shifting.agent.core.QueueAgentInputCommand;
import io.github.shiftinglabs.shifting.agent.core.QueuedAgentInput;
import io.github.shiftinglabs.shifting.agent.core.QueuedInputId;
import io.github.shiftinglabs.shifting.agent.core.RepositoryIdentity;
import io.github.shiftinglabs.shifting.agent.core.StartAgentTurnCommand;
import io.github.shiftinglabs.shifting.agent.core.StoredAgentAttachment;
import io.github.shiftinglabs.shifting.agent.core.TaskBranches;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TaskState;
import io.github.shiftinglabs.shifting.agent.core.TaskSummary;
import io.github.shiftinglabs.shifting.agent.core.TaskWorktree;
import io.github.shiftinglabs.shifting.agent.core.TitleSource;
import io.github.shiftinglabs.shifting.agent.core.TurnId;
import io.github.shiftinglabs.shifting.agent.core.TurnState;
import io.github.shiftinglabs.shifting.agent.core.UpdateAgentTaskDefaultsCommand;
import io.github.shiftinglabs.shifting.agent.core.WorktreeMutationClaim;
import io.github.shiftinglabs.shifting.agent.core.WorktreeService;
import io.github.shiftinglabs.shifting.agent.core.WorktreeSnapshot;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTurnStore;
import io.github.shiftinglabs.shifting.agent.core.store.QueuedInputStore;
import io.github.shiftinglabs.shifting.agent.spi.AgentAttachment;
import io.github.shiftinglabs.shifting.agent.spi.AgentCapabilities;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.AgentPermissionPolicy;
import io.github.shiftinglabs.shifting.agent.spi.AgentProviderStatus;
import io.github.shiftinglabs.shifting.agent.spi.AgentProviderUnavailableException;
import io.github.shiftinglabs.shifting.agent.spi.AgentTurnFailureKind;
import io.github.shiftinglabs.shifting.agent.spi.AgentUnavailableException;
import io.github.shiftinglabs.shifting.agent.spi.ProviderTurnRef;
import io.github.shiftinglabs.shifting.app.agent.TaskFile;
import io.github.shiftinglabs.shifting.app.agent.runtime.LaneAgents;
import io.github.shiftinglabs.shifting.app.context.QuestionFile;
import io.github.shiftinglabs.shifting.app.context.QuestionFiles;
import io.github.shiftinglabs.shifting.app.discussion.TaskDiscussionService;
import io.github.shiftinglabs.shifting.app.git.ReviewExperiments;
import io.github.shiftinglabs.shifting.app.git.command.GitCommandRunner;
import io.github.shiftinglabs.shifting.app.git.command.GitText;
import io.github.shiftinglabs.shifting.app.memory.MemoryDelivery;
import io.github.shiftinglabs.shifting.app.service.credentials.CredentialService;
import io.github.shiftinglabs.shifting.app.service.hosting.HostingReadSession;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestRead;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestRefreshService;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestService;
import io.github.shiftinglabs.shifting.app.service.settings.AgentModelSetting;
import io.github.shiftinglabs.shifting.app.service.settings.AgentModelType;
import io.github.shiftinglabs.shifting.app.service.settings.ModelSettingsService;
import io.github.shiftinglabs.shifting.app.workspace.TaskPullRequestOwnership;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceHostingRead;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceHostingService;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceRepositoryContext;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceRepositoryService;
import io.github.shiftinglabs.shifting.core.domain.AssistantFile;
import io.github.shiftinglabs.shifting.core.domain.DiffCommit;
import io.github.shiftinglabs.shifting.core.domain.DiffFile;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.domain.PullRequestDetail;
import io.github.shiftinglabs.shifting.core.domain.PullRequestTask;
import io.github.shiftinglabs.shifting.core.domain.RepoRef;
import io.github.shiftinglabs.shifting.core.hosting.HostingAccess;
import io.github.shiftinglabs.shifting.core.hosting.HostingInstance;
import io.github.shiftinglabs.shifting.core.hosting.HostingRepository;
import io.github.shiftinglabs.shifting.core.review.AgentReview;
import io.github.shiftinglabs.shifting.core.review.AgentReviewStore;
import io.github.shiftinglabs.shifting.core.review.ReviewAnchor;
import io.github.shiftinglabs.shifting.core.review.ReviewAside;
import io.github.shiftinglabs.shifting.core.review.ReviewCandidate;
import io.github.shiftinglabs.shifting.core.review.ReviewCandidateCheck;
import io.github.shiftinglabs.shifting.core.review.ReviewCandidateValidation;
import io.github.shiftinglabs.shifting.core.review.ReviewCommit;
import io.github.shiftinglabs.shifting.core.review.ReviewConflictException;
import io.github.shiftinglabs.shifting.core.review.ReviewCoverage;
import io.github.shiftinglabs.shifting.core.review.ReviewDraft;
import io.github.shiftinglabs.shifting.core.review.ReviewEvidence;
import io.github.shiftinglabs.shifting.core.review.ReviewEvidenceAnswer;
import io.github.shiftinglabs.shifting.core.review.ReviewEvidenceRequest;
import io.github.shiftinglabs.shifting.core.review.ReviewFinding;
import io.github.shiftinglabs.shifting.core.review.ReviewInvalidRequestException;
import io.github.shiftinglabs.shifting.core.review.ReviewInvestigation;
import io.github.shiftinglabs.shifting.core.review.ReviewMessage;
import io.github.shiftinglabs.shifting.core.review.ReviewNotFoundException;
import io.github.shiftinglabs.shifting.core.review.ReviewPerspectiveAssessment;
import io.github.shiftinglabs.shifting.core.review.ReviewRun;
import io.github.shiftinglabs.shifting.core.review.ReviewStep;
import io.github.shiftinglabs.shifting.core.review.ReviewValidation;
import io.github.shiftinglabs.shifting.core.store.PullRequestStore;
import io.github.shiftinglabs.shifting.core.store.PullRequestTaskStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.MockMakers;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static io.github.shiftinglabs.shifting.agent.core.AgentTaskFixtures.created;
import static io.github.shiftinglabs.shifting.agent.core.SentWords.typed;
import static io.github.shiftinglabs.shifting.agent.core.SentWords.untyped;
import static io.github.shiftinglabs.shifting.app.review.ReviewTestData.discoveryCandidate;
import static io.github.shiftinglabs.shifting.app.review.ReviewTestData.perspectives;
import static io.github.shiftinglabs.shifting.app.review.ReviewTestData.provider;
import static io.github.shiftinglabs.shifting.app.review.ReviewTestData.pullRequestReview;
import static io.github.shiftinglabs.shifting.app.review.ReviewTestData.withSource;
import static io.github.shiftinglabs.shifting.core.domain.Checks.abbreviate;
import static io.github.shiftinglabs.shifting.core.hosting.HostingProvider.GITHUB;
import static io.github.shiftinglabs.shifting.core.hosting.HostingProvider.GITLAB;
import static java.util.stream.Collectors.joining;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class TestAgentReviewService
{
    private static final String WORKSPACE = "workspace-1";
    private static final String REPO = "owner/repo";
    private static final int NUMBER = 7;
    private static final String HEAD = "a1b2c3d4e5f0123456789abcdef0123456789abc";
    private static final String NEW_HEAD = "b2c3d4e5f60123456789abcdef0123456789abcd";
    /** The commits before {@link #HEAD} in a three-commit pull request. */
    private static final String FIRST_COMMIT = "c3d4e5f60123456789abcdef0123456789abcdef";
    private static final String SECOND_COMMIT = "d4e5f60123456789abcdef0123456789abcdef01";
    private static final String BASE_SHA = "1111111111111111111111111111111111111111";
    private static final String MERGE_BASE = "2222222222222222222222222222222222222222";
    private static final Path REPOSITORY = Path.of("/tmp/shifting/owner-repo");
    private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final AgentLaneId LANE = new AgentLaneId("codex");
    private static final TaskId TASK_ID = TaskId.valueOf("11111111-1111-4111-8111-111111111111");
    private static final TurnId TURN_ONE = TurnId.valueOf("22222222-2222-4222-8222-222222222222");
    private static final TurnId TURN_TWO = TurnId.valueOf("33333333-3333-4333-8333-333333333333");
    private static final QueuedInputId QUEUED_INPUT = QueuedInputId.valueOf("44444444-4444-4444-8444-444444444444");
    /** The unit separator the commit log format puts between fields. */
    private static final String FIELD = "\0";
    private static final AgentTaskDefaults DEFAULTS = new AgentTaskDefaults(Optional.of("gpt-5-codex"), Optional.of("medium"), AgentPermissionPolicy.AUTO, Optional.empty());
    private static final AgentTurnSettings SETTINGS = new AgentTurnSettings(
            Optional.of("gpt-5-codex"),
            Optional.of("medium"),
            AgentPermissionPolicy.AUTO,
            Duration.ofMinutes(30), ImmutableList.of(), Optional.empty(), Optional.empty());

    private final Fixture fixture = new Fixture();

    @Test
    void anUnreadDiffIsRefreshedOnceBeforeTheReviewStarts()
    {
        ResponseStatusException conflict = new ResponseStatusException(HttpStatus.CONFLICT, "Pull request diff is not validated for the requested commits");
        when(fixture.pullRequests.getValidatedPullRequestDiffFiles(fixture.route, HEAD)).thenThrow(conflict).thenReturn(ImmutableList.of());

        fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(), Optional.empty());

        verify(fixture.refresh).refreshAllDetail(fixture.route);
        assertThat(fixture.store.listOpenReviews()).hasSize(1);
    }

    @Test
    void aDiffStillMismatchedAfterARefreshCannotStartAReview()
    {
        ResponseStatusException conflict = new ResponseStatusException(HttpStatus.CONFLICT, "Refresh the pull request before reviewing its changed files");
        when(fixture.pullRequests.getValidatedPullRequestDiffFiles(fixture.route, HEAD)).thenThrow(conflict);

        assertThatThrownBy(() -> fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(), Optional.empty())).isSameAs(conflict);

        // An unread diff is refreshed once; a diff still behind the head stops the review.
        verify(fixture.refresh).refreshAllDetail(fixture.route);
        verify(fixture.pullRequests, times(2)).getValidatedPullRequestDiffFiles(fixture.route, HEAD);
        assertThat(fixture.store.listOpenReviews()).isEmpty();
        verify(fixture.tasks, never()).create(any(CreateAgentTaskCommand.class));
        verify(fixture.turns, never()).start(any());
    }

    @Test
    void truncatedPullRequestCommitLogCannotStartAReview()
    {
        when(fixture.git.run(REPOSITORY, "log", "--reverse", GitText.format("%H", "%an", "%s"), MERGE_BASE + ".." + HEAD))
                .thenReturn(new GitCommandRunner.Result(0, FIELD + HEAD + FIELD + "Alice" + FIELD + "Fix the parser\n", true));

        assertThatThrownBy(() -> fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(), Optional.empty()))
                .isInstanceOf(ReviewConflictException.class).hasMessage("Cannot list the pull request commits: Git output was truncated");

        assertThat(fixture.store.listOpenReviews()).isEmpty();
        verify(fixture.tasks, never()).create(any(CreateAgentTaskCommand.class));
        verify(fixture.turns, never()).start(any());
    }

    @Test
    void chosenCommitsScopeTheFirstRunAndReviewAgainCoversTheWholeChange()
    {
        threeCommits(fixture);

        String reviewId = fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(FIRST_COMMIT, SECOND_COMMIT), Optional.empty()).review().id();

        ReviewRun chosen = fixture.store.listRuns(reviewId).getLast();
        assertThat(chosen.scope()).isEqualTo(ReviewRun.Scope.COMMITS);
        assertThat(chosen.headSha()).isEqualTo(HEAD);
        assertThat(chosen.commits()).extracting(ReviewCommit::sha).containsExactly(FIRST_COMMIT, SECOND_COMMIT);

        completeCleanReview(fixture, beginValidation(fixture, chosen));
        fixture.service.reconcile(reviewId);
        assertThat(fixture.store.findRun(chosen.id()).orElseThrow().state()).isEqualTo(ReviewRun.State.ACCEPTED);
        fixture.service.update(reviewId);

        ReviewRun whole = fixture.store.listRuns(reviewId).getLast();
        assertThat(whole.id()).isNotEqualTo(chosen.id());
        assertThat(whole.state()).isEqualTo(ReviewRun.State.RUNNING);
        assertThat(whole.scope()).isEqualTo(ReviewRun.Scope.FULL);
        assertThat(whole.commits()).extracting(ReviewCommit::sha).containsExactly(FIRST_COMMIT, SECOND_COMMIT, HEAD);
    }

    @Test
    void theUsersWordsReachTheRunTheirStartOrUpdateBegins()
    {
        threeCommits(fixture);

        String reviewId = fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(FIRST_COMMIT, SECOND_COMMIT), Optional.empty(),
                Optional.of("Check the retry path")).review().id();

        verify(fixture.turns).start(argThat(command -> command.message().text().endsWith(" The user's own focus for this review: Check the retry path")));
        ReviewRun chosen = fixture.store.listRuns(reviewId).getLast();
        completeCleanReview(fixture, beginValidation(fixture, chosen));
        fixture.service.reconcile(reviewId);
        fixture.service.update(reviewId, Optional.of("Only what changed since"));

        ArgumentCaptor<StartAgentTurnCommand> started = ArgumentCaptor.forClass(StartAgentTurnCommand.class);
        verify(fixture.turns, atLeast(2)).start(started.capture());
        assertThat(started.getAllValues().getLast().message().text()).endsWith(" The user's own focus for this review: Only what changed since")
                .doesNotContain("Check the retry path");
    }

    @Test
    void resumingAFailedChosenCommitsRunKeepsTheChoice()
    {
        threeCommits(fixture);
        String reviewId = fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(SECOND_COMMIT), Optional.empty()).review().id();
        ReviewRun chosen = fixture.store.listRuns(reviewId).getLast();
        fixture.store.updateRun(chosen.ended(ReviewRun.State.FAILED, Optional.of("Investigation interrupted"), NOW));
        when(fixture.turns.get(TURN_ONE)).thenReturn(settledTurn(TURN_ONE, TurnState.FAILED, Optional.of("Investigation interrupted")));

        fixture.service.resume(reviewId);

        ReviewRun retry = fixture.store.listRuns(reviewId).getLast();
        assertThat(retry.id()).isNotEqualTo(chosen.id());
        assertThat(retry.scope()).isEqualTo(ReviewRun.Scope.COMMITS);
        assertThat(retry.commits()).extracting(ReviewCommit::sha).containsExactly(SECOND_COMMIT);
    }

    @Test
    void remoteChosenCommitsReviewAgainAtTheReviewedHead()
    {
        threeCommits(fixture);
        String reviewId = fixture.service.startAtHead(WORKSPACE, REPO, NUMBER, HEAD, ImmutableList.of(), () -> {}).review().id();
        ReviewRun whole = fixture.store.listRuns(reviewId).getLast();
        assertThat(whole.scope()).isEqualTo(ReviewRun.Scope.FULL);
        completeCleanReview(fixture, beginValidation(fixture, whole));
        fixture.service.reconcile(reviewId);

        // The same head and no choice leaves the accepted review alone; a chosen range runs again for just those commits.
        fixture.service.startAtHead(WORKSPACE, REPO, NUMBER, HEAD, ImmutableList.of(), () -> {});
        assertThat(fixture.store.listRuns(reviewId)).hasSize(1);
        fixture.service.startAtHead(WORKSPACE, REPO, NUMBER, HEAD, ImmutableList.of(SECOND_COMMIT, HEAD), () -> {});
        ReviewRun chosen = fixture.store.listRuns(reviewId).getLast();
        assertThat(chosen.id()).isNotEqualTo(whole.id());
        assertThat(chosen.scope()).isEqualTo(ReviewRun.Scope.COMMITS);
        assertThat(chosen.commits()).extracting(ReviewCommit::sha).containsExactly(SECOND_COMMIT, HEAD);
    }

    @Test
    void remoteWholeReviewRetriesARunThatDidNotFinish()
    {
        threeCommits(fixture);
        String reviewId = fixture.service.startAtHead(WORKSPACE, REPO, NUMBER, HEAD, ImmutableList.of(), () -> {}).review().id();
        ReviewRun failed = fixture.store.listRuns(reviewId).getLast();
        fixture.store.updateRun(failed.ended(ReviewRun.State.FAILED, Optional.of("Investigation interrupted"), NOW));
        when(fixture.turns.get(TURN_ONE)).thenReturn(settledTurn(TURN_ONE, TurnState.FAILED, Optional.of("Investigation interrupted")));

        fixture.service.startAtHead(WORKSPACE, REPO, NUMBER, HEAD, ImmutableList.of(), () -> {});

        ReviewRun retry = fixture.store.listRuns(reviewId).getLast();
        assertThat(retry.id()).isNotEqualTo(failed.id());
        assertThat(retry.state()).isEqualTo(ReviewRun.State.RUNNING);
        assertThat(retry.scope()).isEqualTo(ReviewRun.Scope.FULL);
    }

    @Test
    void remoteStartReviewsTheChosenCommitsFirst()
    {
        threeCommits(fixture);
        String reviewId = fixture.service.startAtHead(WORKSPACE, REPO, NUMBER, HEAD, ImmutableList.of(FIRST_COMMIT), () -> {}).review().id();
        assertThat(fixture.store.listRuns(reviewId).getLast().commits()).extracting(ReviewCommit::sha).containsExactly(FIRST_COMMIT);
    }

    @Test
    void chosenCommitsMustBeConsecutiveCommitsOfThePullRequest()
    {
        threeCommits(fixture);

        assertThatThrownBy(() -> fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(FIRST_COMMIT, HEAD), Optional.empty()))
                .isInstanceOf(ReviewConflictException.class).hasMessageContaining("not consecutive commits");

        assertThat(fixture.store.listOpenReviews()).isEmpty();
        verify(fixture.tasks, never()).create(any(CreateAgentTaskCommand.class));
    }

    @Test
    void choosingEveryCommitReviewsTheWholeChange()
    {
        threeCommits(fixture);

        String reviewId = fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(FIRST_COMMIT, SECOND_COMMIT, HEAD), Optional.empty()).review().id();

        assertThat(fixture.store.listRuns(reviewId).getLast().scope()).isEqualTo(ReviewRun.Scope.FULL);
    }

    @ParameterizedTest
    @ValueSource(strings = {"head", "base", "mergeBase"})
    void truncatedPullRequestRevisionCannotStartAReview(String revision)
    {
        switch (revision) {
            case "head" -> when(fixture.git.run(REPOSITORY, "rev-parse", "--verify", "refs/shifting/review/" + NUMBER + "^{commit}"))
                    .thenReturn(new GitCommandRunner.Result(0, HEAD, true));
            case "base" -> when(fixture.git.run(REPOSITORY, "rev-parse", "--verify", "refs/remotes/origin/main^{commit}"))
                    .thenReturn(new GitCommandRunner.Result(0, BASE_SHA, true));
            case "mergeBase" -> when(fixture.git.run(REPOSITORY, "merge-base", HEAD, BASE_SHA))
                    .thenReturn(new GitCommandRunner.Result(0, MERGE_BASE, true));
            default -> throw new AssertionError("Unexpected revision: " + revision);
        }

        assertThatThrownBy(() -> fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(), Optional.empty()))
                .isInstanceOf(ReviewConflictException.class).hasMessageContaining("Cannot resolve");

        assertThat(fixture.store.listOpenReviews()).isEmpty();
        verify(fixture.tasks, never()).create(any(CreateAgentTaskCommand.class));
        verify(fixture.turns, never()).start(any());
    }

    @Test
    void startUsesTheSelectedConfigurationWithoutChangingSavedDefaults()
    {
        AgentLaneId selectedLane = new AgentLaneId("claude");
        ReviewConfiguration configuration = new ReviewConfiguration(selectedLane, "opus", Optional.of("Max"), Optional.empty());
        when(fixture.lanes.status(eq(selectedLane), any()))
                .thenReturn(new AgentProviderStatus(selectedLane, AgentProviderStatus.Readiness.READY, Optional.empty(), "ready", AgentCapabilities.none()));

        fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(), Optional.of(configuration));

        ArgumentCaptor<CreateAgentTaskCommand> create = ArgumentCaptor.forClass(CreateAgentTaskCommand.class);
        verify(fixture.tasks).create(create.capture());
        assertThat(create.getValue().laneId()).isEqualTo(selectedLane);
        assertThat(create.getValue().defaults()).isEqualTo(new AgentTaskDefaults(Optional.of("opus"), Optional.of("Max"), AgentPermissionPolicy.AUTO, Optional.empty()));
        verify(fixture.models).validateWorkspaceAccess("claude", Optional.of(WORKSPACE));
        verify(fixture.models).validateSelection("claude", "opus", Optional.of("Max"), Optional.empty());
        verify(fixture.models, never()).agentModel(any(), any());
        verify(fixture.lanes).checkWorkspaceAccess(selectedLane, Optional.of(WORKSPACE));
        verify(fixture.turns).start(any());
    }

    @Test
    void startWithoutAConfigurationUsesTheWorkspaceReviewDefaults()
    {
        fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(), Optional.empty());

        verify(fixture.models).agentModel(AgentModelType.REVIEW, Optional.of(WORKSPACE));
        verify(fixture.tasks).create(argThat(command -> command.laneId().equals(LANE) && command.defaults().equals(DEFAULTS)));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void invalidStartConfigurationCannotCreateAReview(boolean forbiddenAccount)
    {
        ReviewConfiguration configuration = new ReviewConfiguration(LANE, "gpt-5-codex", Optional.of("high"), Optional.of("fast"));
        IllegalArgumentException failure = new IllegalArgumentException(forbiddenAccount ? "Account belongs to another workspace" : "Unknown effort or service tier");
        if (forbiddenAccount) {
            doThrow(failure).when(fixture.models).validateWorkspaceAccess("codex", Optional.of(WORKSPACE));
        }
        else {
            doThrow(failure).when(fixture.models).validateSelection("codex", "gpt-5-codex", Optional.of("high"), Optional.of("fast"));
        }

        assertThatThrownBy(() -> fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(), Optional.of(configuration))).isSameAs(failure);

        assertThat(fixture.store.listOpenReviews()).isEmpty();
        verify(fixture.tasks, never()).create(any());
        verify(fixture.turns, never()).start(any());
    }

    @Test
    void startAppliesConfigurationBeforeStartingAPreparedReviewButKeepsAnExistingRun()
    {
        when(fixture.tasks.prepare(any(CreateAgentTaskCommand.class))).thenReturn(idleTask());
        AgentReviewProjection prepared = fixture.service.prepare(WORKSPACE, REPO, NUMBER);
        ReviewConfiguration configuration = new ReviewConfiguration(LANE, "gpt-5-codex", Optional.of("high"), Optional.of("fast"));

        AgentReviewProjection started = fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(), Optional.of(configuration));

        assertThat(started.review().id()).isEqualTo(prepared.review().id());
        assertThat(started.runs()).hasSize(1);
        InOrder order = inOrder(fixture.tasks, fixture.turns);
        order.verify(fixture.tasks).updateDefaults(argThat(command -> command.defaults().laneId().equals(Optional.of(LANE))
                && command.defaults().effort().equals(Optional.of("high")) && command.defaults().serviceTier().equals(Optional.of("fast"))));
        order.verify(fixture.turns).start(any());

        fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(), Optional.of(configuration));

        verify(fixture.tasks, times(1)).updateDefaults(any());
        verify(fixture.turns, times(1)).start(any());
    }

    @Test
    void composerSelectionUpdatesOnlyTheReviewTaskAndChecksWorkspaceAccess()
    {
        AgentReviewProjection review = fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(), Optional.empty());
        AgentLaneId selectedLane = new AgentLaneId("claude");
        fixture.service.configure(review.review().id(), review.task().version(), selectedLane, "opus", Optional.of("Max"), Optional.empty());

        ArgumentCaptor<UpdateAgentTaskDefaultsCommand> update = ArgumentCaptor.forClass(UpdateAgentTaskDefaultsCommand.class);
        verify(fixture.tasks).updateDefaults(update.capture());
        assertThat(update.getValue().taskId()).isEqualTo(TASK_ID);
        assertThat(update.getValue().expectedVersion()).isEqualTo(review.task().version());
        assertThat(update.getValue().defaults().laneId()).contains(selectedLane);
        assertThat(update.getValue().defaults().model()).contains("opus");
        assertThat(update.getValue().defaults().effort()).contains("Max");
        verify(fixture.models).validateWorkspaceAccess("claude", Optional.of(WORKSPACE));
        verify(fixture.models).validateSelection("claude", "opus", Optional.of("Max"), Optional.empty());
        verify(fixture.turns, times(1)).start(any());
        verify(fixture.turns, never()).cancel(any());
    }

    @Test
    void developmentReviewSharesTheCheckoutWithASeparateConversation()
    {
        AgentTask source = developmentSource();
        localSource(fixture, source, HEAD);
        when(fixture.worktrees.inspect(source.taskWorktree().orElseThrow()))
                .thenReturn(new WorktreeSnapshot(source.taskWorktree().orElseThrow(), HEAD, true, false, true));

        when(fixture.browse.read(source.worktree(), "symbolic-ref", "--quiet", "--short", "HEAD")).thenReturn(ok("feature/configuration"));

        AgentReviewProjection result = fixture.service.startForTask(WORKSPACE, source.id().toString());
        verify(fixture.worktrees, never()).inspect(source.taskWorktree().orElseThrow());
        assertThat(result.review().sourceTaskId()).contains(source.id().toString());
        assertThat(result.review().taskId()).isEqualTo(TASK_ID.toString()).isNotEqualTo(source.id().toString());
        assertThat(result.review().number()).isEmpty();
        assertThat(result.review().pullRequestId()).isEmpty();
        assertThat(result.runs().getFirst().baseSha()).isEqualTo(BASE_SHA);
        assertThat(result.runs().getFirst().headSha()).isEqualTo(HEAD);
        assertThat(result.runs().getFirst().commits()).extracting(commit -> commit.sha()).containsExactly(HEAD);
        assertThat(fixture.service.findForTask(WORKSPACE, source.id().toString()).orElseThrow().review().id()).isEqualTo(result.review().id());
        // It stays when the task that it was for is deleted.
        when(fixture.tasks.getInteractive(WORKSPACE, source.id())).thenThrow(new AgentTaskNotFoundException(source.id()));
        assertThat(fixture.service.findForTask(WORKSPACE, source.id().toString())).isPresent();
        doReturn(source).when(fixture.tasks).getInteractive(WORKSPACE, source.id());
        assertThat(fixture.service.startForTask(WORKSPACE, source.id().toString()).review().id()).isEqualTo(result.review().id());
        verify(fixture.models).agentModel(AgentModelType.REVIEW, Optional.of(WORKSPACE));
        verify(fixture.tasks).createShared(argThat(command -> command.startCommit().equals(HEAD) && !command.taskId().equals(source.id())), eq(source.id()));
        assertThat(fixture.service.task(result.review().id()).worktree()).isEqualTo(source.worktree());
        verify(fixture.turns).start(argThat(command -> command.taskId().equals(TASK_ID) && command.message().text().contains("includes uncommitted and new files")));
        verify(fixture.refresh, never()).refreshAllDetail(any(PullRequestRead.class));
        verify(fixture.turns, atLeastOnce()).synchronizeWorktree(eq(source.id()), anyLong(), any());
    }

    @Test
    void developmentReviewWaitsForTheRunningDeveloperAndStartsWhenItSettles()
    {
        AgentTask source = developmentSource();
        localSource(fixture, source.claimWorktreeMutation(WorktreeMutationClaim.turn(TurnId.random(), NOW), NOW), HEAD);

        AgentReviewProjection waiting = fixture.service.startForTask(WORKSPACE, source.id().toString());
        assertThat(waiting.runs()).isEmpty();
        assertThat(waiting.review().followUpPaused()).isFalse();
        assertThat(waiting.review().observedHeadSha()).contains(HEAD);
        verify(fixture.tasks).createShared(any(CreateAgentTaskCommand.class), eq(source.id()));
        verify(fixture.turns, never()).synchronizeWorktree(eq(source.id()), anyLong(), any());
        fixture.service.reconcile(waiting.review().id());
        verify(fixture.turns, never()).start(any());

        localSource(fixture, source, HEAD);
        fixture.service.reconcile(waiting.review().id());
        verify(fixture.turns).start(argThat(command -> command.taskId().equals(TASK_ID) && command.message().text().contains("includes uncommitted and new files")));
        assertThat(fixture.service.get(waiting.review().id()).runs()).singleElement().extracting(ReviewRun::headSha).isEqualTo(HEAD);
    }

    @Test
    void developmentReviewStartsTheDevelopersWaitingInputOnceItLetsGo()
    {
        AgentTask source = developmentSource();
        localSource(fixture, source, HEAD);
        String reviewId = fixture.service.startForTask(WORKSPACE, source.id().toString()).review().id();
        when(fixture.tasks.get(TASK_ID)).thenReturn(busyTask());
        when(fixture.turns.get(TURN_ONE)).thenReturn(AgentTurn.accepted(TURN_ONE, TASK_ID, "review-run", SETTINGS, NOW));

        // The cancelled turn still holds the working copy; its settling reconciles the review, which starts the developer then.
        fixture.service.stop(reviewId);
        verify(fixture.turns, never()).startQueuedAfterReview(source.id());
        fixture.service.reconcile(reviewId);
        verify(fixture.turns).startQueuedAfterReview(source.id());
    }

    @Test
    void localReviewIncludesUncommittedFilesWithoutAnyCommits()
    {
        AgentTask source = developmentSource();
        localSource(fixture, source, HEAD);
        when(fixture.browse.history(source.worktree(), MERGE_BASE, HEAD)).thenReturn(new WorktreeDiffReader.History(ImmutableList.of(), false));

        String tree = "d".repeat(40);
        when(fixture.browse.snapshotTree(source.worktree())).thenReturn(tree);
        when(fixture.browse.diff(source.worktree(), MERGE_BASE, Optional.of(tree)))
                .thenReturn(new WorktreeDiffReader.Diff(ImmutableList.of(new DiffFile("new.txt", "added", 1, 0, "@@ -0,0 +1 @@\n+new\n")), false));
        AgentReviewProjection result = fixture.service.startForTask(WORKSPACE, source.id().toString());
        ReviewRun run = result.runs().getFirst();
        assertThat(run.commits()).isEmpty();
        assertThat(run.worktreeTreeSha()).contains(tree);
        assertThat(run.diff()).extracting(DiffFile::filename).containsExactly("new.txt");
        verify(fixture.tasks, never()).create(any(CreateAgentTaskCommand.class));
        verify(fixture.turns).start(any());
    }

    @Test
    void importedDevelopmentReviewUsesThePullRequestBaseRatherThanItsInitialHead()
    {
        AgentTask source = developmentSource(HEAD);
        localSource(fixture, source, HEAD);
        when(fixture.assignments.findByTaskId(source.id().toString()))
                .thenReturn(Optional.of(new PullRequestTask(source.id().toString(), WORKSPACE, REPO, NUMBER, "Initial PR context")));
        when(fixture.pullRequests.findWorkspacePullRequestDetail(WORKSPACE, REPO, NUMBER)).thenReturn(Optional.of(detail()));
        when(fixture.browse.require(source.worktree(), "rev-parse", "--verify", "refs/remotes/origin/main^{commit}")).thenReturn(BASE_SHA);

        AgentReviewProjection result = fixture.service.startForTask(WORKSPACE, source.id().toString());

        assertThat(result.review().number()).hasValue(NUMBER);
        assertThat(result.runs().getFirst().baseRef()).isEqualTo("main");
        assertThat(result.runs().getFirst().baseSha()).isEqualTo(BASE_SHA);
        assertThat(result.runs().getFirst().commits()).hasSize(1);
        verify(fixture.refresh, never()).refreshAllDetail(any(PullRequestRead.class));
    }

    @Test
    void localReviewUpdatesReuseTheReviewerAndDoNotFollowRemoteHeads()
    {
        AgentTask source = developmentSource();
        localSource(fixture, source, HEAD);
        AgentReviewProjection first = fixture.service.startForTask(WORKSPACE, source.id().toString());
        ReviewRun run = fixture.store.listRuns(first.review().id()).getFirst();
        fixture.store.updateRun(run.ended(ReviewRun.State.FAILED, Optional.of("Stopped for test"), NOW));
        localSource(fixture, source, NEW_HEAD);
        when(fixture.git.run(REPOSITORY, "merge-base", "--is-ancestor", HEAD, NEW_HEAD)).thenReturn(ok(""));
        when(fixture.worktrees.inspect(taskWorktree())).thenReturn(new WorktreeSnapshot(taskWorktree(), HEAD, false, false, false),
                new WorktreeSnapshot(taskWorktree(), NEW_HEAD, false, false, false));
        when(fixture.git.run(taskWorktree().canonicalWorktree(), fastForward(NEW_HEAD))).thenReturn(ok(""));

        AgentReviewProjection updated = fixture.service.update(first.review().id());

        assertThat(updated.review().taskId()).isEqualTo(first.review().taskId());
        assertThat(updated.runs()).hasSize(2);
        assertThat(updated.runs().getLast().headSha()).isEqualTo(NEW_HEAD);
        verify(fixture.tasks).createShared(any(CreateAgentTaskCommand.class), eq(source.id()));
        verify(fixture.git, never()).run(source.worktree(), fastForward(NEW_HEAD));
        verify(fixture.refresh, never()).refreshAllDetail(any(PullRequestRead.class));
        verify(fixture.turns, atLeastOnce()).synchronizeWorktree(eq(source.id()), anyLong(), any());
    }

    @Test
    void reviewAgainCapturesNewLocalEditsAtTheSameHead()
    {
        AgentTask source = developmentSource();
        localSource(fixture, source, HEAD);
        AgentReviewProjection first = fixture.service.startForTask(WORKSPACE, source.id().toString());
        ReviewRun original = first.runs().getFirst();
        fixture.store.updateRun(original.ended(ReviewRun.State.FAILED, Optional.of("Stopped"), NOW));
        String tree = "d".repeat(40);
        when(fixture.browse.snapshotTree(source.worktree())).thenReturn(tree);
        when(fixture.browse.diff(source.worktree(), MERGE_BASE, Optional.of(tree)))
                .thenReturn(new WorktreeDiffReader.Diff(ImmutableList.of(new DiffFile("new.txt", "added", 1, 0, "@@ -0,0 +1 @@\n+new\n")), false));
        AgentReviewProjection updated = fixture.service.update(first.review().id());
        assertThat(updated.runs()).hasSize(2);
        assertThat(updated.runs().getLast().headSha()).isEqualTo(HEAD);
        assertThat(updated.runs().getLast().worktreeTreeSha()).contains(tree);
        assertThat(updated.runs().getLast().diff()).extracting(DiffFile::filename).containsExactly("new.txt");
        verify(fixture.experiments, never()).synchronize(any(), anyString(), anyString(), any());
    }

    @Test
    void localReviewRejectsUnavailableOrWrongWorkspaceSourceBeforeProvisioning()
    {
        AgentTask source = developmentSource();
        localSource(fixture, source, HEAD);
        when(fixture.tasks.getInteractive("other-workspace", source.id())).thenThrow(new AgentConflictException("Wrong workspace"));
        assertThatThrownBy(() -> fixture.service.startForTask("other-workspace", source.id().toString())).hasMessage("Wrong workspace");
        when(fixture.git.gitPaths(eq(source.worktree()), anyList())).thenAnswer(invocation -> {
            List<String> markers = invocation.getArgument(1);
            return markers.stream().map(ignored -> Path.of("/tmp")).collect(toImmutableList());
        });
        assertThatThrownBy(() -> fixture.service.startForTask(WORKSPACE, source.id().toString())).hasMessageContaining("open Git operation");
        verify(fixture.tasks, never()).create(any(CreateAgentTaskCommand.class));
    }

    @ParameterizedTest
    @ValueSource(strings = {"pull-request", "development", "exploration", "replay"})
    void failedReviewInsertionDiscardsOnlyTheUnstartedReviewer(String entryPoint)
    {
        AgentTask source = developmentSource();
        localSource(fixture, source, HEAD);
        when(fixture.tasks.prepare(any(CreateAgentTaskCommand.class))).thenReturn(idleTask());
        when(fixture.browse.history(REPOSITORY, MERGE_BASE, HEAD)).thenReturn(new WorktreeDiffReader.History(ImmutableList.of(), false));
        when(fixture.browse.diff(REPOSITORY, MERGE_BASE, Optional.of(HEAD))).thenReturn(new WorktreeDiffReader.Diff(ImmutableList.of(), false));
        ReviewConflictException failure = new ReviewConflictException("The review row could not be stored");
        doThrow(failure).when(fixture.store).insertReview(any(AgentReview.class));

        assertThatThrownBy(() -> {
            switch (entryPoint) {
                case "pull-request" -> fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(), Optional.empty());
                case "development" -> fixture.service.startForTask(WORKSPACE, source.id().toString());
                case "exploration" -> fixture.service.prepare(WORKSPACE, REPO, NUMBER);
                case "replay" -> fixture.service.startReplay(WORKSPACE,
                        new AgentReviewService.ReplayStart(new AgentReview.Replay("replay-1", NUMBER, true, NOW), HEAD, "main", MERGE_BASE));
                default -> throw new AssertionError("Unknown review entry point: " + entryPoint);
            }
        }).isSameAs(failure);

        verify(fixture.completions).delete(TASK_ID);
        verify(fixture.completions, never()).delete(source.id());
        verify(fixture.turns, never()).start(any(StartAgentTurnCommand.class));
        verify(fixture.observer, never()).watch(any(AgentReview.class));
        assertThat(fixture.store.listOpenReviews()).isEmpty();
    }

    @Test
    void reviewInsertionRollbackPreservesTheOriginalFailureWhenCleanupFails()
    {
        AgentTask source = developmentSource();
        localSource(fixture, source, HEAD);
        ReviewConflictException failure = new ReviewConflictException("The review row could not be stored");
        AgentConflictException cleanupFailure = new AgentConflictException("Cleanup could not verify the generated worktree");
        doThrow(failure).when(fixture.store).insertReview(any(AgentReview.class));
        doThrow(cleanupFailure).when(fixture.completions).delete(TASK_ID);

        assertThatThrownBy(() -> fixture.service.startForTask(WORKSPACE, source.id().toString())).isSameAs(failure);
        assertThat(failure.getSuppressed()).containsExactly(cleanupFailure);
        verify(fixture.turns, never()).start(any(StartAgentTurnCommand.class));
    }

    @Test
    void reviewInsertionWithAnUncertainResponseKeepsItsRecordedTask()
    {
        AgentTask source = developmentSource();
        localSource(fixture, source, HEAD);
        ReviewConflictException failure = new ReviewConflictException("The insertion response was interrupted");
        doAnswer(invocation -> {
            invocation.callRealMethod();
            throw failure;
        }).when(fixture.store).insertReview(any(AgentReview.class));

        assertThatThrownBy(() -> fixture.service.startForTask(WORKSPACE, source.id().toString())).isSameAs(failure);
        assertThat(fixture.store.listOpenReviews()).hasSize(1);
        verify(fixture.completions, never()).delete(any(TaskId.class));
    }

    @Test
    void deletingDevelopmentSourceRetainsReviewerResultsAndRefusesFurtherUpdates()
    {
        AgentTask source = developmentSource();
        localSource(fixture, source, HEAD);
        AgentReviewProjection original = fixture.service.startForTask(WORKSPACE, source.id().toString());
        when(fixture.tasks.getInteractive(WORKSPACE, source.id())).thenThrow(new AgentTaskNotFoundException(source.id()));

        assertThat(fixture.service.get(original.review().id()).runs()).hasSize(1);
        assertThat(fixture.service.get(original.review().id()).review().sourceTaskId()).contains(source.id().toString());
        assertThatThrownBy(() -> fixture.service.update(original.review().id())).isInstanceOf(ReviewConflictException.class)
                .hasMessage("The development task was deleted; retained review results remain available");
        assertThat(fixture.store.listRuns(original.review().id())).hasSize(1);
        verify(fixture.tasks).createShared(any(CreateAgentTaskCommand.class), eq(source.id()));
    }

    @Test
    void explicitLocalUpdateAdoptsANewlyCreatedPullRequestWithoutReplacingReviewer()
    {
        AgentTask source = developmentSource();
        localSource(fixture, source, HEAD);
        AgentReviewProjection original = fixture.service.startForTask(WORKSPACE, source.id().toString());
        when(fixture.assignments.findByTaskId(source.id().toString()))
                .thenReturn(Optional.of(new PullRequestTask(source.id().toString(), WORKSPACE, REPO, NUMBER, "Initial PR context")));
        when(fixture.pullRequests.findWorkspacePullRequestDetail(WORKSPACE, REPO, NUMBER)).thenReturn(Optional.of(detail()));
        when(fixture.browse.require(source.worktree(), "rev-parse", "--verify", "refs/remotes/origin/main^{commit}")).thenReturn(BASE_SHA);

        AgentReviewProjection updated = fixture.service.update(original.review().id());

        assertThat(updated.review().number()).hasValue(NUMBER);
        assertThat(updated.review().pullRequestId()).hasValue(detail().id());
        assertThat(updated.review().sourceTaskId()).contains(source.id().toString());
        assertThat(updated.review().taskId()).isEqualTo(original.review().taskId());
        verify(fixture.tasks).createShared(any(CreateAgentTaskCommand.class), eq(source.id()));
        verify(fixture.refresh, never()).refreshAllDetail(any(PullRequestRead.class));
    }

    private static AgentTask developmentSource()
    {
        return developmentSource(BASE_SHA);
    }

    private static AgentTask developmentSource(String startCommit)
    {
        TaskId id = TaskId.valueOf("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa");
        TaskWorktree worktree = new TaskWorktree(id, WORKSPACE, new RepositoryIdentity("owner", "repo"), Path.of("/tmp/shifting/worktrees").resolve(id.toString()),
                "shifting/task/" + id, startCommit);
        return created(id, true, "Handle missing configuration", TitleSource.USER, LANE, worktree, DEFAULTS, NOW);
    }

    private static void localSource(Fixture fixture, AgentTask source, String head)
    {
        when(fixture.tasks.getInteractive(WORKSPACE, source.id())).thenReturn(source);
        when(fixture.tasks.get(source.id())).thenReturn(source);
        AgentTask reviewer = created(TASK_ID, false, "Review", TitleSource.USER, idleTask().laneId(), source.taskWorktree().orElseThrow(), idleTask().defaults(), NOW);
        when(fixture.tasks.createShared(any(CreateAgentTaskCommand.class), eq(source.id()))).thenReturn(reviewer);
        when(fixture.tasks.get(TASK_ID)).thenReturn(reviewer);
        doAnswer(invocation -> {
            invocation.<Consumer<AgentTask>>getArgument(2).accept(source);
            return null;
        }).when(fixture.turns).synchronizeWorktree(eq(source.id()), anyLong(), any());
        doAnswer(invocation -> {
            invocation.<Consumer<AgentTask>>getArgument(1).accept(source);
            return null;
        }).when(fixture.turns).shareWorktree(eq(source.id()), any());
        when(fixture.browse.snapshotTree(source.worktree())).thenReturn(head);
        when(fixture.browse.require(source.worktree(), "rev-parse", "HEAD^{tree}")).thenReturn(head);
        when(fixture.worktrees.ownedCheckout(source.taskWorktree().orElseThrow())).thenReturn(source.worktree());
        when(fixture.browse.require(source.worktree(), "rev-parse", "--verify", "HEAD^{commit}")).thenReturn(head);
        when(fixture.git.gitPaths(eq(source.worktree()), anyList())).thenAnswer(invocation -> {
            List<String> markers = invocation.getArgument(1);
            return markers.stream().map(marker -> source.worktree().resolve(marker)).collect(toImmutableList());
        });
        when(fixture.worktrees.inspect(source.taskWorktree().orElseThrow()))
                .thenReturn(new WorktreeSnapshot(source.taskWorktree().orElseThrow(), head, false, false, false));
        when(fixture.browse.read(source.worktree(), "symbolic-ref", "--quiet", "--short", "HEAD")).thenReturn(ok(source.taskWorktree().orElseThrow().generatedBranch()));
        when(fixture.browse.require(source.worktree(), "merge-base", head, BASE_SHA)).thenReturn(MERGE_BASE);
        when(fixture.browse.history(source.worktree(), MERGE_BASE, head))
                .thenReturn(new WorktreeDiffReader.History(ImmutableList.of(new DiffCommit(head, BASE_SHA, "Handle missing configuration", "Developer", NOW)), false));
        when(fixture.browse.diff(source.worktree(), MERGE_BASE, Optional.of(head)))
                .thenReturn(new WorktreeDiffReader.Diff(ImmutableList.of(new DiffFile("src/App.java", "modified", 1, 0, "@@ -1 +1,2 @@\n context\n+added\n")), false));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void startCreatesOneTaskAndOneRunningRunDrivenByAShiftingRequest(boolean children)
    {
        when(fixture.lanes.capabilities(LANE)).thenReturn(new AgentCapabilities(true, children, true, ImmutableSet.of(AgentPermissionPolicy.AUTO), ImmutableSet.of("text/plain")));

        AgentReviewProjection projection = fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(), Optional.empty());

        assertThat(projection.task().nestedAgents()).isEqualTo(children);
        assertThat(projection.task().steering()).isTrue();
        assertThat(projection.review().repo()).isEqualTo(REPO);
        assertThat(projection.review().observedHeadSha()).contains(HEAD);
        assertThat(projection.review().state()).isEqualTo(AgentReview.State.OPEN);
        assertThat(projection.runs()).hasSize(1);
        assertThat(projection.runs().getFirst().state()).isEqualTo(ReviewRun.State.RUNNING);
        assertThat(projection.runs().getFirst().scope()).isEqualTo(ReviewRun.Scope.FULL);
        assertThat(projection.shiftingTurnIds()).containsExactly(TURN_ONE.toString());

        ArgumentCaptor<CreateAgentTaskCommand> created = ArgumentCaptor.forClass(CreateAgentTaskCommand.class);
        verify(fixture.tasks, times(1)).create(created.capture());
        assertThat(created.getValue().workspaceId()).isEqualTo(WORKSPACE);
        assertThat(created.getValue().startCommit()).isEqualTo(HEAD);
        assertThat(created.getValue().title()).isEqualTo("Review owner/repo#7");
        TaskId taskId = created.getValue().taskId();
        assertThat(created.getValue().generatedBranch()).isEqualTo(TaskBranches.named(taskId, "octocat", "review-owner-repo-7-" + taskId.toString().substring(0, 8)));

        // The review request is written by Shifting, so the transcript must not attribute it to the user.
        ArgumentCaptor<StartAgentTurnCommand> started = ArgumentCaptor.forClass(StartAgentTurnCommand.class);
        verify(fixture.turns, times(1)).start(started.capture());
        assertThat(started.getValue().message().text())
                .contains("Review pull request owner/repo#7")
                .contains("a1b2c3d")
                .contains("review_get_context", "assignment and scope", "assignment.guidance")
                .hasSizeLessThan(600);
        assertThat(started.getValue().idempotencyKey()).startsWith("review-step:");
        verify(fixture.observer, times(1)).watch(any(AgentReview.class));
    }

    @Test
    void remoteReviewChecksTheActualSnapshotAndLateAuthorityBeforeCreatingWork()
    {
        assertThatThrownBy(() -> fixture.service.startAtHead(WORKSPACE, REPO, NUMBER, NEW_HEAD, ImmutableList.of(), () -> {})).hasMessageContaining("pull request changed");
        verify(fixture.tasks, never()).create(any());
        assertThatThrownBy(() -> fixture.service.startAtHead(WORKSPACE, REPO, NUMBER, HEAD, ImmutableList.of(), () -> {
            throw new IllegalStateException("phone request expired");
        }))
                .hasMessage("phone request expired");
        verify(fixture.tasks, never()).create(any());
        AgentReviewProjection started = fixture.service.startAtHead(WORKSPACE, REPO, NUMBER, HEAD, ImmutableList.of(), () -> {});
        assertThat(started.runs()).hasSize(1);
        assertThatThrownBy(() -> fixture.service.startAtHead(WORKSPACE, REPO, NUMBER, NEW_HEAD, ImmutableList.of(), () -> {})).hasMessageContaining("another revision");
        assertThat(fixture.service.startAtHead(WORKSPACE, REPO, NUMBER, HEAD, ImmutableList.of(), () -> {}).review().id()).isEqualTo(started.review().id());
        verify(fixture.tasks, times(1)).create(any());
    }

    @Test
    void remoteStartResumesAPreparedReviewOnlyAtItsAuthorizedSnapshot()
    {
        when(fixture.tasks.prepare(any(CreateAgentTaskCommand.class))).thenReturn(idleTask());
        AgentReviewProjection prepared = fixture.service.prepare(WORKSPACE, REPO, NUMBER);
        assertThat(prepared.runs()).isEmpty();
        assertThatThrownBy(() -> fixture.service.startAtHead(WORKSPACE, REPO, NUMBER, NEW_HEAD, ImmutableList.of(), () -> {})).hasMessageContaining("pull request changed");
        assertThat(fixture.store.findReview(prepared.review().id()).orElseThrow().followUpPaused()).isTrue();
        AgentReviewProjection started = fixture.service.startAtHead(WORKSPACE, REPO, NUMBER, HEAD, ImmutableList.of(), () -> {});
        assertThat(started.review().id()).isEqualTo(prepared.review().id());
        assertThat(started.runs()).hasSize(1);
    }

    @Test
    void listingReviewsDoesNotInspectEveryWorkingCopy()
    {
        AgentReviewProjection started = fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(), Optional.empty());
        clearInvocations(fixture.worktrees, fixture.git, fixture.experiments);

        AgentReviewProjection listed = fixture.service.list(WORKSPACE).getFirst();

        assertThat(listed.review()).isEqualTo(started.review());
        assertThat(listed.runs()).isEqualTo(started.runs());
        assertThat(listed.task()).isEqualTo(started.task());
        assertThat(listed.worktreeSync()).isEmpty();
        verifyNoInteractions(fixture.worktrees, fixture.git, fixture.experiments);

        assertThat(fixture.service.get(started.review().id()).worktreeSync()).isPresent();
        verify(fixture.worktrees).shownCheckout(taskWorktree());
    }

    @Test
    void listingAPullRequestReadsItsEndedReviewsTooButNoOtherPullRequestsRuns()
    {
        String open = fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(), Optional.empty()).review().id();
        fixture.store.insertReview(pullRequestReview("ended-review", WORKSPACE, REPO, NUMBER, TASK_ID.toString(), NOW).closed(NOW.minusSeconds(60)));
        fixture.store.insertReview(pullRequestReview("other-review", WORKSPACE, REPO, NUMBER + 1, TASK_ID.toString(), NOW));

        assertThat(fixture.service.list(WORKSPACE, "Owner/Repo", NUMBER)).extracting(listed -> listed.review().id()).containsExactly(open, "ended-review");
        verify(fixture.store, never()).listRuns("other-review");
    }

    @Test
    void startIsIdempotentForTheSamePullRequest()
    {
        AgentReviewProjection first = fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(), Optional.empty());
        AgentReviewProjection second = fixture.service.start(WORKSPACE, "Owner/Repo", NUMBER, ImmutableList.of(), Optional.empty());

        assertThat(second.review().id()).isEqualTo(first.review().id());
        assertThat(second.runs()).hasSize(1);
        verify(fixture.tasks, times(1)).create(any(CreateAgentTaskCommand.class));
        verify(fixture.turns, times(1)).start(any(StartAgentTurnCommand.class));
        verify(fixture.worktrees, never()).inspect(any(TaskWorktree.class));
    }

    @Test
    void aRuleStartsOnlyWhileAuthorizedAndCannotClaimAnExistingReview()
    {
        assertThat(fixture.service.startIfAbsent(WORKSPACE, REPO, NUMBER, "Check correctness", () -> false)).isEmpty();
        verify(fixture.tasks, never()).create(any(CreateAgentTaskCommand.class));
        AgentReviewProjection started = fixture.service.startIfAbsent(WORKSPACE, REPO, NUMBER, "Check correctness", () -> true).orElseThrow();
        assertThat(started.runs()).hasSize(1);
        assertThat(fixture.service.startIfAbsent(WORKSPACE, "Owner/Repo", NUMBER, "Different focus", () -> true)).isEmpty();
        verify(fixture.tasks, times(1)).create(any(CreateAgentTaskCommand.class));
        verify(fixture.turns, times(1)).start(any(StartAgentTurnCommand.class));
    }

    @Test
    void automaticReviewUpdatesCannotResumeAPausedReviewOrWithdrawnRule()
    {
        AgentReviewProjection started = fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(), Optional.empty());
        clearInvocations(fixture.pullRequests, fixture.refresh, fixture.turns);
        assertThat(fixture.service.updateIfUnpaused(started.review().id(), () -> false)).isEmpty();
        fixture.store.updateReview(started.review().withFollowUpPaused(true, NOW));
        assertThat(fixture.service.updateIfUnpaused(started.review().id(), () -> true)).isEmpty();
        assertThat(fixture.store.findReview(started.review().id()).orElseThrow().followUpPaused()).isTrue();
        verifyNoInteractions(fixture.pullRequests, fixture.refresh, fixture.turns);
    }

    @Test
    void explorationPreparesOnceWithoutAProviderAndLaterReviewReusesItsTask()
    {
        when(fixture.tasks.prepare(any(CreateAgentTaskCommand.class))).thenReturn(idleTask());
        when(fixture.lanes.status(any(), any())).thenThrow(new AssertionError("Exploration must not probe the agent provider"));

        AgentReviewProjection prepared = fixture.service.prepare(WORKSPACE, REPO, NUMBER);
        String reviewId = prepared.review().id();
        assertThat(prepared.review().followUpPaused()).isTrue();
        assertThat(prepared.review().worktreeHeadSha()).contains(HEAD);
        assertThat(prepared.runs()).isEmpty();
        assertThat(fixture.service.prepare(WORKSPACE, "Owner/Repo", NUMBER).review().id()).isEqualTo(reviewId);
        fixture.service.reconcile(reviewId);
        assertThat(fixture.store.listRuns(reviewId)).isEmpty();
        verify(fixture.turns, never()).start(any(StartAgentTurnCommand.class));

        AgentReviewProjection started = fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(), Optional.empty());
        assertThat(started.review().id()).isEqualTo(reviewId);
        assertThat(started.review().taskId()).isEqualTo(prepared.review().taskId());
        assertThat(started.review().followUpPaused()).isFalse();
        assertThat(started.runs()).hasSize(1);
        assertThat(fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(), Optional.empty()).runs()).hasSize(1);
        verify(fixture.tasks, times(1)).prepare(argThat(command -> command.startCommit().equals(HEAD)));
        verify(fixture.tasks, never()).create(any(CreateAgentTaskCommand.class));
        verify(fixture.turns, times(1)).start(argThat(command -> command.taskId().equals(TASK_ID)));
    }

    @Test
    void explorationRejectsAPullRequestOutsideTheWatchedRepository()
    {
        assertThatThrownBy(() -> fixture.service.prepare(WORKSPACE, "someone/else", NUMBER)).hasMessageContaining("does not belong to this workspace");

        verify(fixture.tasks, never()).prepare(any(CreateAgentTaskCommand.class));
        verify(fixture.tasks, never()).create(any(CreateAgentTaskCommand.class));
        verify(fixture.git, never()).run(any(Path.class), anyList());
    }

    @Test
    void gitLabExplorationPreparesTheLatestHeadUsingTheWorkspaceAccount()
    {
        HostingInstance instance = new HostingInstance(2, GITLAB, URI.create("https://gitlab.example.com/gitlab"), URI.create("https://gitlab.example.com/gitlab/api/v4"));
        HostingRepository repository = new HostingRepository(22, 2, "123", REPO, URI.create("https://gitlab.example.com/gitlab/owner/repo"),
                URI.create("https://gitlab.example.com/gitlab/owner/repo.git"), Optional.empty(), Optional.of("main"));
        PullRequestRead route = new PullRequestRead(new HostingReadSession(9, "gitlab-token", new HostingAccess(instance, "token")), repository, NUMBER, "first.last_name");
        Map<String, String> authentication = ImmutableMap.of("GIT_CONFIG_COUNT", "1");
        when(fixture.hosting.captureRead(WORKSPACE)).thenReturn(new WorkspaceHostingRead(route.session(), repository, route.login()));
        when(fixture.pullRequests.prepareRead(WORKSPACE, REPO, NUMBER)).thenReturn(route);
        when(fixture.pullRequests.getPullRequestDetail(route)).thenReturn(detail("https://gitlab.example.com/gitlab/owner/repo/-/merge_requests/7"));
        when(fixture.pullRequests.findHeadSha(route)).thenReturn(Optional.of(HEAD), Optional.of(NEW_HEAD));
        when(fixture.pullRequests.requestHeadRef(route)).thenReturn("refs/merge-requests/7/head");
        when(fixture.credentials.gitAuthenticationEnvironment(WORKSPACE, ImmutableList.of(repository.httpCloneUrl().toString()))).thenReturn(authentication);
        when(fixture.git.run(REPOSITORY, "rev-parse", "--verify", "refs/shifting/review/7^{commit}")).thenReturn(ok(NEW_HEAD));
        when(fixture.git.run(REPOSITORY, "merge-base", NEW_HEAD, BASE_SHA)).thenReturn(ok(MERGE_BASE));
        when(fixture.git.run(REPOSITORY, "log", "--reverse", GitText.format("%H", "%an", "%s"), MERGE_BASE + ".." + NEW_HEAD))
                .thenReturn(ok(FIELD + NEW_HEAD + FIELD + "Alice" + FIELD + "Fix the parser\n"));
        when(fixture.pullRequests.getValidatedPullRequestDiffFiles(route, NEW_HEAD)).thenReturn(ImmutableList.of());
        when(fixture.tasks.prepare(any(CreateAgentTaskCommand.class))).thenReturn(idleTask());

        AgentReviewProjection prepared = fixture.service.prepare(WORKSPACE, REPO, NUMBER);

        assertThat(prepared.review().worktreeHeadSha()).contains(NEW_HEAD);
        assertThat(prepared.review().followUpPaused()).isTrue();
        assertThat(prepared.runs()).isEmpty();
        ArgumentCaptor<CreateAgentTaskCommand> command = ArgumentCaptor.forClass(CreateAgentTaskCommand.class);
        verify(fixture.tasks).prepare(command.capture());
        assertThat(command.getValue().workspaceId()).isEqualTo(WORKSPACE);
        assertThat(command.getValue().startCommit()).isEqualTo(NEW_HEAD);
        assertThat(command.getValue().generatedBranch()).startsWith("first.last_name/shifting/");
        verify(fixture.git).run(REPOSITORY, Duration.ofMinutes(2), authentication, ImmutableList.of(
                "fetch", "--no-tags", "--no-recurse-submodules", "--no-write-fetch-head", "origin",
                "+refs/merge-requests/7/head:refs/shifting/review/7", "+refs/heads/main:refs/remotes/origin/main"));
        verify(fixture.credentials).gitAuthenticationEnvironment(WORKSPACE, ImmutableList.of(repository.httpCloneUrl().toString()));
        verify(fixture.refresh).refreshAllDetail(route);
        verify(fixture.pullRequests).getValidatedPullRequestDiffFiles(route, NEW_HEAD);
        verify(fixture.credentials, never()).resolveGitHubCredential();
        verify(fixture.tasks, never()).create(any(CreateAgentTaskCommand.class));
        verify(fixture.turns, never()).start(any(StartAgentTurnCommand.class));
        verify(fixture.lanes, never()).status(any(), any());
    }

    @Test
    void aReplayReviewsItsPastHeadOutsideThePullRequestsReviewsAndEndsWithItsRun()
    {
        when(fixture.browse.history(REPOSITORY, MERGE_BASE, HEAD)).thenReturn(new WorktreeDiffReader.History(ImmutableList.of(
                new DiffCommit(HEAD, MERGE_BASE, "Fix the parser", "Alice", NOW)), false));
        when(fixture.browse.diff(REPOSITORY, MERGE_BASE, Optional.of(HEAD))).thenReturn(new WorktreeDiffReader.Diff(ImmutableList.of(
                new DiffFile("src/App.java", "modified", 1, 0, "@@ -1 +1,2 @@")), false));
        when(fixture.pullRequests.findWorkspacePullRequestDetail(WORKSPACE, REPO, NUMBER)).thenReturn(Optional.of(detail()));
        AgentReview.Replay replay = new AgentReview.Replay("replay-1", NUMBER, true, NOW);

        AgentReviewProjection started = fixture.service.startReplay(WORKSPACE, new AgentReviewService.ReplayStart(replay, HEAD, "main", MERGE_BASE));

        assertThat(started.review().replay()).contains(replay);
        assertThat(started.review().number()).isEmpty();
        assertThat(started.runs().getFirst().headSha()).isEqualTo(HEAD);
        assertThat(started.runs().getFirst().baseSha()).isEqualTo(MERGE_BASE);
        assertThat(started.runs().getFirst().diff()).extracting(DiffFile::filename).containsExactly("src/App.java");
        ArgumentCaptor<CreateAgentTaskCommand> created = ArgumentCaptor.forClass(CreateAgentTaskCommand.class);
        verify(fixture.tasks).create(created.capture());
        assertThat(created.getValue().title()).isEqualTo("Replay review #" + NUMBER + " · with memory");
        assertThat(created.getValue().startCommit()).isEqualTo(HEAD);
        ArgumentCaptor<StartAgentTurnCommand> turn = ArgumentCaptor.forClass(StartAgentTurnCommand.class);
        verify(fixture.turns).start(turn.capture());
        assertThat(turn.getValue().message().text()).startsWith("Review a past change in " + REPO + " at frozen head").contains("Replay cutoff", "origin", "and do not fetch.")
                .doesNotContain("Pull request title: Fix the parser", REPO + "#" + NUMBER);
        assertThat(fixture.service.list(WORKSPACE)).isEmpty();
        assertThat(fixture.service.find(WORKSPACE, REPO, NUMBER)).isEmpty();

        String reviewId = started.review().id();
        fixture.store.updateRun(fixture.store.listRuns(reviewId).getLast().ended(ReviewRun.State.ACCEPTED, Optional.empty(), NOW));
        fixture.service.reconcile(reviewId);
        assertThat(fixture.store.findReview(reviewId).orElseThrow().state()).isEqualTo(AgentReview.State.CLOSED);
        verify(fixture.completions).cleanupWorktree(TASK_ID);
    }

    @Test
    void projectionKeepsValidationEvidenceOutsideTheInitialContextSelection()
    {
        ReviewRun run = fixture.store.findRun(fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(), Optional.empty()).runs().getFirst().id()).orElseThrow();
        ReviewEvidence context = new ReviewEvidence("E1", "src/App.java", "frozen head", "parse(input)", "");
        ReviewEvidence validation = new ReviewEvidence("E2", "command output: regression test", "validation turn", "HEAD passed; old condition failed", "");
        ReviewInvestigation investigation = new ReviewInvestigation("Parser behavior", ImmutableList.of("src/App.java"),
                ImmutableList.of("E1"), ImmutableList.of(), ImmutableList.of(), ImmutableList.of(), Optional.empty(), perspectives(), Optional.empty());
        fixture.store.updateRun(run.withInvestigation(investigation, NOW).withEvidence("E1", context, NOW).withEvidence("E2", validation, NOW));

        assertThat(fixture.service.get(run.reviewId()).runs().getFirst().evidence().values()).containsExactly(context, validation);
    }

    @Test
    void startRefusesAPullRequestOutsideTheMonitoredRepository()
    {
        assertThatThrownBy(() -> fixture.service.start(WORKSPACE, "other/repo", NUMBER, ImmutableList.of(), Optional.empty()))
                .isInstanceOf(ReviewInvalidRequestException.class)
                .hasMessageContaining("does not belong to this workspace");

        verify(fixture.tasks, never()).create(any(CreateAgentTaskCommand.class));
        verify(fixture.turns, never()).start(any(StartAgentTurnCommand.class));
    }

    @Test
    void unavailableHostingAccountPreventsTaskCreation()
    {
        when(fixture.hosting.captureRead(WORKSPACE)).thenThrow(new IllegalStateException("Hosting credential unavailable"));

        assertThatThrownBy(() -> fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(), Optional.empty()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Hosting credential unavailable");

        assertThat(fixture.store.findOpenReview(WORKSPACE, REPO, NUMBER)).isEmpty();
        verify(fixture.tasks, never()).create(any(CreateAgentTaskCommand.class));
        verify(fixture.turns, never()).start(any(StartAgentTurnCommand.class));
    }

    @Test
    void preparationFailureEndsTheRunAndPausesFollowUp()
    {
        when(fixture.turns.findTurnByIdempotencyKey(eq(TASK_ID), anyString())).thenThrow(new AgentConflictException("Assignment unavailable"))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(), Optional.empty()))
                .isInstanceOf(AgentConflictException.class)
                .hasMessageContaining("Assignment unavailable");

        AgentReview review = fixture.store.findOpenReview(WORKSPACE, REPO, NUMBER).orElseThrow();
        ReviewRun failed = fixture.store.listRuns(review.id()).getLast();
        assertThat(failed.state()).isEqualTo(ReviewRun.State.FAILED);
        assertThat(failed.outcome()).contains("Cannot start the review turn: Assignment unavailable");
        assertThat(failed.turnIds()).isEmpty();
        assertThat(review.followUpPaused()).isTrue();
        verify(fixture.turns, never()).start(any(StartAgentTurnCommand.class));
    }

    @Test
    void reconcileDispatchesAPersistedStartupAssignmentExactlyOnce()
    {
        when(fixture.turns.findTurnByIdempotencyKey(eq(TASK_ID), anyString())).thenThrow(new NoClassDefFoundError("Startup class unavailable"))
                .thenAnswer(invocation -> Optional.ofNullable(fixture.acceptedTurns.get(invocation.getArgument(1))));
        assertThatThrownBy(() -> fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(), Optional.empty())).isInstanceOf(NoClassDefFoundError.class);
        String reviewId = fixture.store.findOpenReview(WORKSPACE, REPO, NUMBER).orElseThrow().id();
        assertThat(fixture.store.listRuns(reviewId).getLast().state()).isEqualTo(ReviewRun.State.RUNNING);

        fixture.service.reconcile(reviewId);
        fixture.service.reconcile(reviewId);

        ReviewRun run = fixture.store.listRuns(reviewId).getLast();
        assertThat(run.state()).isEqualTo(ReviewRun.State.RUNNING);
        assertThat(run.outcome()).isEmpty();
        assertThat(run.turnIds()).containsExactly(TURN_ONE.toString());
        assertThat(fixture.store.findReview(reviewId).orElseThrow().followUpPaused()).isFalse();
        ArgumentCaptor<StartAgentTurnCommand> started = ArgumentCaptor.forClass(StartAgentTurnCommand.class);
        verify(fixture.turns, times(1)).start(started.capture());
        assertThat(started.getValue().idempotencyKey()).isEqualTo(run.currentStep().orElseThrow().key(run.id()));
    }

    @Test
    void acceptedHistoricalTurnsAndLaterAssignmentsKeepTheirOriginalContext()
    {
        String reviewId = fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(), Optional.empty()).review().id();
        clearInvocations(fixture.workspaces);
        fixture.service.reconcile(reviewId);
        ReviewRun validating = beginValidation(fixture, fixture.store.listRuns(reviewId).getLast());

        assertThat(validating.currentStep().orElseThrow().kind()).isEqualTo(ReviewStep.Kind.VALIDATE);
        verify(fixture.workspaces, never()).requireReadyRepository(anyString());
    }

    @Test
    void resumeContinuesAPersistedStartupOnTheSameReviewAndTask()
    {
        when(fixture.turns.findTurnByIdempotencyKey(eq(TASK_ID), anyString())).thenThrow(new NoClassDefFoundError("Startup class unavailable"))
                .thenAnswer(invocation -> Optional.ofNullable(fixture.acceptedTurns.get(invocation.getArgument(1))));
        assertThatThrownBy(() -> fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(), Optional.empty())).isInstanceOf(NoClassDefFoundError.class);
        String reviewId = fixture.store.findOpenReview(WORKSPACE, REPO, NUMBER).orElseThrow().id();

        AgentReviewProjection resumed = fixture.service.resume(reviewId);

        assertThat(resumed.review().id()).isEqualTo(reviewId);
        assertThat(resumed.review().taskId()).isEqualTo(TASK_ID.toString());
        assertThat(resumed.review().followUpPaused()).isFalse();
        assertThat(fixture.store.listRuns(reviewId)).extracting(ReviewRun::state)
                .containsExactly(ReviewRun.State.RUNNING);
        assertThat(resumed.shiftingTurnIds()).containsExactly(TURN_ONE.toString());
        verify(fixture.tasks, times(1)).create(any(CreateAgentTaskCommand.class));
        verify(fixture.turns, times(1)).start(any(StartAgentTurnCommand.class));
    }

    @Test
    void reconcileReattachesAnAcceptedTurnEvenAfterTheFirstRepairWriteFails()
    {
        doThrow(new ReviewConflictException("Initial attachment failed"))
                .doThrow(new ReviewConflictException("Repair attachment failed"))
                .doCallRealMethod()
                .when(fixture.store).updateRun(any(ReviewRun.class));
        assertThatThrownBy(() -> fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(), Optional.empty())).hasMessageContaining("Initial attachment failed");
        String reviewId = fixture.store.findOpenReview(WORKSPACE, REPO, NUMBER).orElseThrow().id();
        ReviewRun unlinked = fixture.store.listRuns(reviewId).getLast();
        AgentTurn accepted = AgentTurn.accepted(TURN_ONE, TASK_ID, "review-step:" + unlinked.id() + ":1", SETTINGS, NOW);
        when(fixture.turns.findTurnByIdempotencyKey(TASK_ID, accepted.idempotencyKey())).thenReturn(Optional.of(accepted));
        when(fixture.turns.get(TURN_ONE)).thenReturn(accepted);

        assertThatThrownBy(() -> fixture.service.reconcile(reviewId)).hasMessageContaining("Repair attachment failed");
        assertThat(fixture.store.listRuns(reviewId).getLast().turnIds()).isEmpty();
        fixture.service.reconcile(reviewId);
        fixture.service.resume(reviewId);

        assertThat(fixture.store.listRuns(reviewId)).hasSize(1);
        assertThat(fixture.store.listRuns(reviewId).getLast().state()).isEqualTo(ReviewRun.State.RUNNING);
        assertThat(fixture.store.listRuns(reviewId).getLast().turnIds()).containsExactly(TURN_ONE.toString());
        verify(fixture.turns, times(1)).start(any(StartAgentTurnCommand.class));
    }

    @Test
    void reconcileReattachesTheInvestigationBeforeStartingValidation()
    {
        doThrow(new ReviewConflictException("Initial attachment failed"))
                .doCallRealMethod()
                .when(fixture.store).updateRun(any(ReviewRun.class));
        assertThatThrownBy(() -> fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(), Optional.empty())).hasMessageContaining("Initial attachment failed");
        String reviewId = fixture.store.findOpenReview(WORKSPACE, REPO, NUMBER).orElseThrow().id();
        ReviewRun unlinked = fixture.store.listRuns(reviewId).getLast();
        fixture.store.updateRun(sealInvestigation(unlinked.withInvestigation(investigation(), NOW)));
        AgentTurn completed = settledTurn(TURN_ONE, TurnState.COMPLETED, Optional.empty());
        when(fixture.turns.findTurnByIdempotencyKey(TASK_ID, "review-step:" + unlinked.id() + ":1")).thenReturn(Optional.of(completed));
        when(fixture.turns.get(TURN_ONE)).thenReturn(completed);

        fixture.service.reconcile(reviewId);

        ReviewRun validating = fixture.store.listRuns(reviewId).getLast();
        assertThat(validating.state()).isEqualTo(ReviewRun.State.RUNNING);
        assertThat(validating.turnIds()).containsExactly(TURN_ONE.toString(), TURN_TWO.toString());
        assertThat(fixture.store.findReview(reviewId).orElseThrow().latestCompletedRunId()).isEmpty();
        completeCleanReview(fixture, validating);
        fixture.service.reconcile(reviewId);

        assertThat(fixture.store.listRuns(reviewId).getLast().state()).isEqualTo(ReviewRun.State.ACCEPTED);
        assertThat(fixture.store.findReview(reviewId).orElseThrow().latestCompletedRunId()).contains(unlinked.id());
        verify(fixture.turns, times(2)).start(any(StartAgentTurnCommand.class));
    }

    @Test
    void reconcileCannotTreatAnInProgressStartupAsAnOrphan()
            throws Exception
    {
        CountDownLatch preparing = new CountDownLatch(1);
        CountDownLatch continueStartup = new CountDownLatch(1);
        CountDownLatch reconciling = new CountDownLatch(1);
        when(fixture.turns.findTurnByIdempotencyKey(eq(TASK_ID), anyString())).thenAnswer(invocation -> {
            preparing.countDown();
            assertThat(continueStartup.await(5, TimeUnit.SECONDS)).isTrue();
            return Optional.ofNullable(fixture.acceptedTurns.get(invocation.getArgument(1)));
        });
        when(fixture.turns.get(TURN_ONE)).thenReturn(AgentTurn.accepted(TURN_ONE, TASK_ID, "review-run", SETTINGS, NOW));

        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var started = executor.submit(() -> fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(), Optional.empty()));
            try {
                assertThat(preparing.await(5, TimeUnit.SECONDS)).isTrue();
                String reviewId = fixture.store.findOpenReview(WORKSPACE, REPO, NUMBER).orElseThrow().id();
                var reconciled = executor.submit(() -> {
                    reconciling.countDown();
                    fixture.service.reconcile(reviewId);
                });
                assertThat(reconciling.await(5, TimeUnit.SECONDS)).isTrue();
                assertThatThrownBy(() -> reconciled.get(100, TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);
                var localComment = executor.submit(() -> fixture.findings.sendMessage(reviewId, 0, typed("Explain this line"), "local-comment",
                        ReviewFindingService.Delivery.TURN));
                assertThatThrownBy(() -> localComment.get(100, TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);
                continueStartup.countDown();
                assertThat(started.get(5, TimeUnit.SECONDS).runs().getLast().state()).isEqualTo(ReviewRun.State.RUNNING);
                reconciled.get(5, TimeUnit.SECONDS);
                localComment.get(5, TimeUnit.SECONDS);
                ArgumentCaptor<StartAgentTurnCommand> startedTurns = ArgumentCaptor.forClass(StartAgentTurnCommand.class);
                verify(fixture.turns, times(2)).start(startedTurns.capture());
                assertThat(startedTurns.getValue().developmentAutomation()).isEmpty();
                assertThat(fixture.store.listRuns(reviewId).getLast().state()).isEqualTo(ReviewRun.State.RUNNING);
                ReviewRun run = fixture.store.listRuns(reviewId).getLast();
                verify(fixture.turns, times(2)).findTurnByIdempotencyKey(TASK_ID, run.currentStep().orElseThrow().key(run.id()));
            }
            finally {
                continueStartup.countDown();
            }
        }
    }

    @Test
    void askStartsATurnWhenTheTaskIsIdle()
    {
        String reviewId = fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(), Optional.empty()).review().id();
        String runId = fixture.store.listRuns(reviewId).getLast().id();

        ReviewMessage message = fixture.findings.ask(reviewId, Optional.empty(), 1, "  Why is the parser reset here?  ", "ask-864");

        assertThat(message.body()).isEqualTo("Why is the parser reset here?");
        assertThat(message.author()).isEqualTo(ReviewMessage.Author.USER);
        assertThat(message.runId()).isEqualTo(runId);
        assertThat(message.turnId()).contains(TURN_TWO.toString());
        assertThat(message.queuedInputId()).isEmpty();
        assertThat(fixture.store.listMessages(reviewId)).containsExactly(message);
        AgentReviewProjection.MessageView view = fixture.service.get(reviewId).messages().getFirst();
        assertThat(view.message()).isEqualTo(message);
        assertThat(view.turnId()).contains(TURN_TWO.toString());
        assertThat(view.messageEventId()).isEmpty();

        ArgumentCaptor<StartAgentTurnCommand> started = ArgumentCaptor.forClass(StartAgentTurnCommand.class);
        verify(fixture.turns, times(2)).start(started.capture());
        assertThat(started.getValue().message().text()).contains("Question about summary").contains("Why is the parser reset here?");
        assertThat(started.getValue().idempotencyKey()).isEqualTo("review-ask:" + message.id());
        verify(fixture.turns, never()).enqueue(any(QueueAgentInputCommand.class));
    }

    @Test
    void askAboutSuggestedCodeLooksAgainForWhereItIsWorse()
    {
        String reviewId = fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(), Optional.empty()).review().id();
        String runId = fixture.store.listRuns(reviewId).getLast().id();
        ReviewFinding words = finding("finding-1", reviewId, runId, 1, ReviewFinding.State.OPEN);
        fixture.store.insertFinding(words);
        fixture.store.insertFinding(finding("finding-2", reviewId, runId, 2, ReviewFinding.State.OPEN).revised(words.title(), "one call does it\n```suggestion\nreset();\n```",
                Optional.empty(), Optional.empty(), words.anchor(), words.evidence(), HEAD, Instant.EPOCH));

        fixture.findings.ask(reviewId, Optional.of("finding-1"), 1, "Which line do you mean?", "ask-words");
        fixture.findings.ask(reviewId, Optional.of("finding-2"), 2, "Which line do you mean?", "ask-code");

        ArgumentCaptor<StartAgentTurnCommand> started = ArgumentCaptor.forClass(StartAgentTurnCommand.class);
        verify(fixture.turns, atLeastOnce()).start(started.capture());
        List<String> asked = started.getAllValues().stream().map(command -> command.message().text()).filter(text -> text.contains("Which line do you mean?")).toList();
        String look = "look again for a case where that code is worse";
        assertThat(asked).hasSize(2);
        assertThat(asked.getFirst()).contains("Question about finding-1").doesNotContain(look);
        assertThat(asked.getLast()).contains("Question about finding-2", look);
    }

    @Test
    void askSendsAPictureWithItsTurnAndKeepsItsNameWithTheQuestion()
    {
        String reviewId = fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(), Optional.empty()).review().id();
        when(fixture.resources.storeAttachment(any())).thenReturn(new StoredAgentAttachment("picture-1", "shot.png", "image/png", 9, 2, 2, Path.of("/tmp/picture-1")));
        QuestionFile shot = new QuestionFile(new TaskFile("shot.png", new byte[] {1}), "shot.png", Optional.of("image/png"));

        ReviewMessage message = fixture.findings.ask(reviewId, Optional.empty(), 1, "Is this what you mean?", "ask-shot", ImmutableList.of(shot));

        ArgumentCaptor<StartAgentTurnCommand> started = ArgumentCaptor.forClass(StartAgentTurnCommand.class);
        verify(fixture.turns, times(2)).start(started.capture());
        assertThat(started.getValue().attachments()).extracting(AgentAttachment::mediaType).containsExactly("image/png");
        assertThat(message.files()).containsExactly(new AssistantFile("picture-1", "shot.png", Optional.of("image/png"), 9));
        assertThat(fixture.store.listMessages(reviewId)).containsExactly(message);
    }

    @Test
    void aQuestionCarriesTheTalkItContinues()
    {
        String reviewId = fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(), Optional.empty()).review().id();
        String runId = fixture.store.listRuns(reviewId).getLast().id();
        fixture.store.insertMessage(new ReviewMessage("said-2", reviewId, Optional.empty(), ReviewMessage.Author.AGENT, "Cheap per branch, not for 40 branches.", 1, runId,
                Optional.empty(), Optional.empty(), 0, NOW.minusSeconds(10), Optional.empty()));
        fixture.store.insertMessage(new ReviewMessage("said-1", reviewId, Optional.empty(), ReviewMessage.Author.USER, "Is the extra node cheap?", 1, runId,
                Optional.empty(), Optional.empty(), 0, NOW.minusSeconds(20), Optional.empty()));
        fixture.store.insertMessage(new ReviewMessage("said-elsewhere", reviewId, Optional.of("finding-9"), ReviewMessage.Author.USER, "About another comment", 1, runId,
                Optional.empty(), Optional.empty(), 0, NOW.minusSeconds(5), Optional.empty()));

        fixture.findings.ask(reviewId, Optional.empty(), 1, "Would you block on it?", "ask-talk");

        ArgumentCaptor<StartAgentTurnCommand> started = ArgumentCaptor.forClass(StartAgentTurnCommand.class);
        verify(fixture.turns, times(2)).start(started.capture());
        assertThat(started.getValue().message().text())
                .contains("User: Is the extra node cheap?\nYou: Cheap per branch, not for 40 branches.\n\nNew question:\nWould you block on it?")
                .doesNotContain("About another comment");
    }

    @Test
    void wholeReviewQuestionBelongsToTheLatestFindingsRun()
    {
        String reviewId = fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(), Optional.empty()).review().id();
        ReviewRun original = fixture.store.listRuns(reviewId).getLast();
        fixture.store.insertRun(new ReviewRun("newer-run", reviewId, 2, original.scope(), original.baseRef(), original.baseSha(),
                original.mergeBaseSha(), NEW_HEAD, Optional.empty(),
                Optional.of(HEAD), original.commits(), original.diff(), ImmutableList.of(), original.state(), Optional.empty(), Optional.empty(),
                original.steps(), false, original.operations(), original.evidence(), ImmutableList.of(), Optional.empty(), 0, NOW, NOW, Optional.empty()));
        AgentTurnStore turnStore = mock(AgentTurnStore.class);
        ReviewToolAssignment assignments = new ReviewToolAssignment(turnStore, fixture.queueStore, fixture.store);
        doAnswer(invocation -> {
            StartAgentTurnCommand command = invocation.getArgument(0);
            ReviewMessage saved = fixture.store.listMessages(reviewId).getFirst();
            assertThat(saved.turnId()).isEmpty();
            assertThat(saved.queuedInputId()).isEmpty();
            assertThat(command.idempotencyKey()).isEqualTo("review-ask:" + saved.id());
            AgentTurn accepted = AgentTurn.accepted(TURN_TWO, TASK_ID, command.idempotencyKey(), SETTINGS, NOW);
            when(turnStore.findActive(TASK_ID)).thenReturn(Optional.of(accepted));
            ReviewToolAssignment.Binding binding = assignments.resolve(reviewId, Optional.of(TURN_TWO));
            assertThat(binding.run().id()).isEqualTo("newer-run");
            assertThat(binding.discussion()).contains(saved);
            fixture.acceptedTurns.put(command.idempotencyKey(), accepted);
            return accepted;
        }).when(fixture.turns).start(any(StartAgentTurnCommand.class));
        // The whole review has no revisions, so the number the caller saw is not checked.
        ReviewMessage message = fixture.findings.ask(reviewId, Optional.empty(), 3, "Why this approach?", "ask-912");
        assertThat(message.findingId()).isEmpty();
        assertThat(message.runId()).isEqualTo("newer-run");
        ArgumentCaptor<StartAgentTurnCommand> started = ArgumentCaptor.forClass(StartAgentTurnCommand.class);
        verify(fixture.turns, times(2)).start(started.capture());
        assertThat(started.getValue().message().text()).contains("review_reply targeting summary").doesNotContain("Selected card");
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void questionCardIdentityIsReadableBeforeDispatchReturns(boolean queued)
    {
        String reviewId = fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(), Optional.empty()).review().id();
        EventId eventId = EventId.random();
        Runnable assertAccepted = () -> {
            ReviewMessage question = fixture.store.listMessages(reviewId).getFirst();
            assertThat(question.turnId()).isEmpty();
            assertThat(question.queuedInputId()).isEmpty();
            String key = "review-ask:" + question.id();
            if (queued) {
                when(fixture.queueStore.findQueuedByIdempotencyKey(TASK_ID, key)).thenReturn(Optional.of(queuedInput().starting(TURN_TWO, eventId, NOW)));
            }
            else {
                when(fixture.turnStore.findByIdempotencyKey(TASK_ID, key)).thenReturn(Optional.of(AgentTurn.accepted(TURN_TWO, TASK_ID, key, SETTINGS, NOW)));
            }
            AgentReviewProjection.MessageView view = fixture.service.get(reviewId).messages().getFirst();
            assertThat(view.turnId()).contains(TURN_TWO.toString());
            assertThat(view.message().body()).isEqualTo("Check the upstream behavior");
            assertThat(view.messageEventId()).isEqualTo(queued ? Optional.of(eventId.toString()) : Optional.empty());
        };
        if (queued) {
            when(fixture.tasks.get(TASK_ID)).thenReturn(busyTask());
            when(fixture.turns.enqueue(any())).thenAnswer(invocation -> {
                assertAccepted.run();
                return queuedInput();
            });
        }
        else {
            when(fixture.turns.start(any())).thenAnswer(invocation -> {
                assertAccepted.run();
                StartAgentTurnCommand command = invocation.getArgument(0);
                return AgentTurn.accepted(TURN_TWO, TASK_ID, command.idempotencyKey(), SETTINGS, NOW);
            });
        }
        fixture.findings.ask(reviewId, Optional.empty(), 1, "Check the upstream behavior", "ask-961");
    }

    @Test
    void askEnqueuesWhenTheTaskIsBusy()
    {
        String reviewId = fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(), Optional.empty()).review().id();
        when(fixture.tasks.get(TASK_ID)).thenReturn(busyTask());
        when(fixture.turns.enqueue(any(QueueAgentInputCommand.class))).thenAnswer(invocation -> {
            QueueAgentInputCommand command = invocation.getArgument(0);
            ReviewMessage saved = fixture.store.listMessages(reviewId).getFirst();
            assertThat(saved.turnId()).isEmpty();
            assertThat(saved.queuedInputId()).isEmpty();
            assertThat(command.idempotencyKey()).isEqualTo("review-ask:" + saved.id());
            return queuedInput();
        });

        ReviewMessage message = fixture.findings.ask(reviewId, Optional.empty(), 1, "Does this handle an empty patch?", "ask-979");

        assertThat(message.queuedInputId()).contains(QUEUED_INPUT.toString());
        assertThat(message.turnId()).isEmpty();

        ArgumentCaptor<QueueAgentInputCommand> queued = ArgumentCaptor.forClass(QueueAgentInputCommand.class);
        verify(fixture.turns, times(1)).enqueue(queued.capture());
        assertThat(queued.getValue().taskId()).isEqualTo(TASK_ID);
        assertThat(queued.getValue().idempotencyKey()).isEqualTo("review-ask:" + message.id());
        // Only the review request itself started a turn.
        verify(fixture.turns, times(1)).start(any(StartAgentTurnCommand.class));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void questionNothingAcceptedIsRemovedWhenAdmissionFails(boolean queued)
    {
        String reviewId = fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(), Optional.empty()).review().id();
        AgentConflictException failure = new AgentConflictException("Admission failed");
        if (queued) {
            when(fixture.tasks.get(TASK_ID)).thenReturn(busyTask());
            doThrow(failure).when(fixture.turns).enqueue(any(QueueAgentInputCommand.class));
        }
        else {
            doThrow(failure).when(fixture.turns).start(any(StartAgentTurnCommand.class));
        }

        assertThatThrownBy(() -> fixture.findings.ask(reviewId, Optional.empty(), 1, "Explain the parser reset", "ask-1010"))
                .isSameAs(failure);

        // No answer can come, so the question does not stay looking sent; the caller shows the error and keeps the text to ask again.
        assertThat(fixture.store.listMessages(reviewId)).isEmpty();
        assertThat(fixture.service.get(reviewId).messages()).isEmpty();
        if (queued) {
            verify(fixture.turns).findQueuedByIdempotencyKey(eq(TASK_ID), startsWith("review-ask:"));
        }
        else {
            verify(fixture.turns).findTurnByIdempotencyKey(eq(TASK_ID), startsWith("review-ask:"));
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void questionRecoversAcceptedDeliveryWhenAdmissionThrows(boolean queued)
    {
        String reviewId = fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(), Optional.empty()).review().id();
        AgentConflictException failure = new AgentConflictException("Provider launch failed after acceptance");
        if (queued) {
            when(fixture.tasks.get(TASK_ID)).thenReturn(busyTask());
            doAnswer(invocation -> {
                QueueAgentInputCommand command = invocation.getArgument(0);
                when(fixture.turns.findQueuedByIdempotencyKey(TASK_ID, command.idempotencyKey())).thenReturn(Optional.of(queuedInput()));
                throw failure;
            }).when(fixture.turns).enqueue(any(QueueAgentInputCommand.class));
        }
        else {
            doAnswer(invocation -> {
                StartAgentTurnCommand command = invocation.getArgument(0);
                fixture.acceptedTurns.put(command.idempotencyKey(), AgentTurn.accepted(TURN_TWO, TASK_ID, command.idempotencyKey(), SETTINGS, NOW));
                throw failure;
            }).when(fixture.turns).start(any(StartAgentTurnCommand.class));
        }

        assertThatThrownBy(() -> fixture.findings.ask(reviewId, Optional.empty(), 1, "Explain the parser reset", "ask-1047"))
                .isSameAs(failure);

        ReviewMessage saved = fixture.store.listMessages(reviewId).getFirst();
        assertThat(saved.turnId()).isEqualTo(queued ? Optional.empty() : Optional.of(TURN_TWO.toString()));
        assertThat(saved.queuedInputId()).isEqualTo(queued ? Optional.of(QUEUED_INPUT.toString()) : Optional.empty());
        assertThat(fixture.store.listMessages(reviewId)).hasSize(1);
        verify(fixture.turns, times(queued ? 1 : 2)).start(any(StartAgentTurnCommand.class));
        verify(fixture.turns, times(queued ? 1 : 0)).enqueue(any(QueueAgentInputCommand.class));
    }

    @Test
    void queuedQuestionProjectionKeepsItsMessageEventAcrossRetry()
    {
        String reviewId = fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(), Optional.empty()).review().id();
        when(fixture.tasks.get(TASK_ID)).thenReturn(busyTask());
        when(fixture.turns.enqueue(any(QueueAgentInputCommand.class))).thenReturn(queuedInput());
        ReviewMessage message = fixture.findings.ask(reviewId, Optional.empty(), 1, "Explain this limitation", "ask-1065");
        QueuedAgentInput queued = queuedInput();
        when(fixture.queueStore.find(QUEUED_INPUT)).thenReturn(Optional.of(queued));
        AgentReviewProjection.MessageView waiting = fixture.service.get(reviewId).messages().getFirst();
        assertThat(waiting.turnId()).isEmpty();
        assertThat(waiting.messageEventId()).isEmpty();

        EventId eventId = EventId.valueOf("55555555-5555-4555-8555-555555555555");
        QueuedAgentInput starting = queued.starting(TURN_ONE, eventId, NOW);
        when(fixture.queueStore.find(QUEUED_INPUT)).thenReturn(Optional.of(starting));
        AgentReviewProjection.MessageView claimed = fixture.service.get(reviewId).messages().getFirst();
        assertThat(claimed.turnId()).contains(TURN_ONE.toString());
        assertThat(claimed.messageEventId()).contains(eventId.toString());

        QueuedAgentInput retried = starting.paused("Provider was not started", NOW).starting(TURN_TWO, eventId, NOW).started(NOW);
        when(fixture.queueStore.find(QUEUED_INPUT)).thenReturn(Optional.of(retried));
        AgentReviewProjection.MessageView delivered = fixture.service.get(reviewId).messages().getFirst();
        assertThat(delivered.turnId()).contains(TURN_TWO.toString());
        assertThat(delivered.messageEventId()).contains(eventId.toString());
        assertThat(delivered.message()).isEqualTo(message);
        assertThat(fixture.store.listMessages(reviewId)).containsExactly(message);
        when(fixture.queueStore.find(QUEUED_INPUT)).thenReturn(Optional.empty());
        AgentReviewProjection.MessageView retained = fixture.service.get(reviewId).messages().getFirst();
        assertThat(retained.message()).isEqualTo(message);
        assertThat(retained.turnId()).isEmpty();
        assertThat(retained.messageEventId()).isEmpty();
        verify(fixture.turns, never()).findQueuedByIdempotencyKey(any(), anyString());
        verify(fixture.turns, times(1)).start(any(StartAgentTurnCommand.class));
        verify(fixture.turns, times(1)).enqueue(any(QueueAgentInputCommand.class));
    }

    @Test
    void askRefusesAStaleRevision()
    {
        String reviewId = fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(), Optional.empty()).review().id();
        String runId = fixture.store.listRuns(reviewId).getLast().id();
        ReviewFinding original = finding("finding-1", reviewId, runId, 1, ReviewFinding.State.OPEN);
        ReviewFinding revised = fixture.store.insertFinding(
                original.revised("Reset the parser again", "Body", Optional.empty(), Optional.of("major"), original.anchor(), ImmutableList.of(), HEAD, NOW));

        assertThat(revised.revision()).isEqualTo(2);
        assertThatThrownBy(() -> fixture.findings.ask(reviewId, Optional.of(revised.id()), 1, "Still true?", "ask-1107"))
                .isInstanceOf(ReviewConflictException.class)
                .hasMessageContaining("revised to revision 2");

        assertThat(fixture.store.listMessages(reviewId)).isEmpty();
        verify(fixture.turns, times(1)).start(any(StartAgentTurnCommand.class));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void askContinuesAWithdrawnFindingDiscussion(boolean queued)
    {
        String reviewId = fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(), Optional.empty()).review().id();
        String runId = fixture.store.listRuns(reviewId).getLast().id();
        ReviewFinding withdrawn = fixture.store.insertFinding(finding("finding-1", reviewId, runId, 1, ReviewFinding.State.WITHDRAWN));
        if (queued) {
            when(fixture.tasks.get(TASK_ID)).thenReturn(busyTask());
            when(fixture.turns.enqueue(any(QueueAgentInputCommand.class))).thenReturn(queuedInput());
        }

        ReviewMessage first = fixture.findings.ask(reviewId, Optional.of(withdrawn.id()), withdrawn.revision(), "Why was this withdrawn?", "ask-1131");
        ReviewMessage second = fixture.findings.ask(reviewId, Optional.of(withdrawn.id()), withdrawn.revision(), "Which check confirmed the fix?", "ask-1132");

        assertThat(fixture.store.listMessages(reviewId)).containsExactly(first, second);
        assertThat(second.findingId()).contains(withdrawn.id());
        assertThat(second.targetRevision()).isEqualTo(withdrawn.revision());
        assertThat(second.runId()).isEqualTo(runId);
        assertThat(second.turnId().isPresent()).isEqualTo(!queued);
        assertThat(second.queuedInputId()).isEqualTo(queued ? Optional.of(QUEUED_INPUT.toString()) : Optional.empty());
        assertThat(fixture.store.findFinding(withdrawn.id())).contains(withdrawn);
        verify(fixture.turns, times(queued ? 1 : 3)).start(any(StartAgentTurnCommand.class));
        verify(fixture.turns, times(queued ? 2 : 0)).enqueue(any(QueueAgentInputCommand.class));

        fixture.store.updateReview(fixture.store.findReview(reviewId).orElseThrow().closed(NOW));
        assertThatThrownBy(() -> fixture.findings.ask(reviewId, Optional.of(withdrawn.id()), withdrawn.revision(), "One more question", "ask-1145"))
                .isInstanceOf(ReviewConflictException.class)
                .hasMessageContaining("The review has ended");
        assertThat(fixture.store.listMessages(reviewId)).containsExactly(first, second);
    }

    @Test
    void resolveAndReopenAreVersionChecked()
    {
        String reviewId = fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(), Optional.empty()).review().id();
        String runId = fixture.store.listRuns(reviewId).getLast().id();
        ReviewFinding stored = fixture.store.insertFinding(finding("finding-1", reviewId, runId, 1, ReviewFinding.State.OPEN));

        ReviewFinding resolved = fixture.findings.resolveFinding(reviewId, stored.id(), stored.version(), "  Fixed in a follow-up  ");
        assertThat(resolved.state()).isEqualTo(ReviewFinding.State.RESOLVED);
        assertThat(resolved.stateReason()).contains("Fixed in a follow-up");
        assertThat(resolved.version()).isEqualTo(stored.version() + 1);

        ReviewFinding reopened = fixture.findings.reopenFinding(reviewId, stored.id(), resolved.version());
        assertThat(reopened.state()).isEqualTo(ReviewFinding.State.OPEN);
        assertThat(reopened.stateReason()).isEmpty();

        assertThatThrownBy(() -> fixture.findings.resolveFinding(reviewId, stored.id(), stored.version(), "again"))
                .isInstanceOf(ReviewConflictException.class)
                .hasMessageContaining("reload before resolving");
        assertThatThrownBy(() -> fixture.findings.reopenFinding(reviewId, stored.id(), reopened.version()))
                .isInstanceOf(ReviewConflictException.class)
                .hasMessageContaining("Only a locally resolved finding can be reopened");
        assertThat(fixture.store.findFinding(stored.id()).orElseThrow().state()).isEqualTo(ReviewFinding.State.OPEN);
    }

    @Test
    void developerResolvesWhatItFixedAndCannotUndoTheUsersResolution()
    {
        String reviewId = fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(), Optional.empty()).review().id();
        String runId = fixture.store.listRuns(reviewId).getLast().id();
        ReviewFinding stored = fixture.store.insertFinding(finding("finding-1", reviewId, runId, 1, ReviewFinding.State.OPEN));

        ReviewFinding resolved = fixture.findings.resolveFromDeveloper(reviewId, stored.id(), "developer-task", true);
        assertThat(resolved.state()).isEqualTo(ReviewFinding.State.RESOLVED);
        assertThat(resolved.resolvedByTaskId()).contains("developer-task");
        assertThat(resolved.stateReason()).isEmpty();
        assertThat(resolved.version()).isEqualTo(stored.version() + 1);
        // Already resolved: a repeat, also from another task, changes nothing.
        assertThat(fixture.findings.resolveFromDeveloper(reviewId, stored.id(), "another-task", true)).isEqualTo(resolved);

        ReviewFinding reopened = fixture.findings.resolveFromDeveloper(reviewId, stored.id(), "developer-task", false);
        assertThat(reopened.state()).isEqualTo(ReviewFinding.State.OPEN);
        assertThat(reopened.resolvedByTaskId()).isEmpty();
        assertThat(fixture.findings.resolveFromDeveloper(reviewId, stored.id(), "developer-task", false)).isEqualTo(reopened);

        // The user's own resolution keeps its reason and is not the agent's to reopen.
        ReviewFinding mine = fixture.findings.resolveFinding(reviewId, stored.id(), reopened.version(), "Handled elsewhere");
        assertThat(fixture.findings.resolveFromDeveloper(reviewId, stored.id(), "developer-task", true)).isEqualTo(mine);
        assertThat(mine.resolvedByTaskId()).isEmpty();
        assertThatThrownBy(() -> fixture.findings.resolveFromDeveloper(reviewId, stored.id(), "developer-task", false))
                .isInstanceOf(ReviewConflictException.class)
                .hasMessageContaining("only the user reopens");
        assertThat(fixture.store.findFinding(stored.id()).orElseThrow()).isEqualTo(mine);

        // The user reopens what a development agent resolved, and the finding then names no task.
        fixture.findings.reopenFinding(reviewId, stored.id(), mine.version());
        ReviewFinding byDeveloper = fixture.findings.resolveFromDeveloper(reviewId, stored.id(), "developer-task", true);
        assertThat(byDeveloper.resolvedByTaskId()).contains("developer-task");
        ReviewFinding byUser = fixture.findings.reopenFinding(reviewId, stored.id(), byDeveloper.version());
        assertThat(byUser.state()).isEqualTo(ReviewFinding.State.OPEN);
        assertThat(byUser.resolvedByTaskId()).isEmpty();

        ReviewFinding withdrawn = fixture.store.insertFinding(finding("finding-2", reviewId, runId, 2, ReviewFinding.State.WITHDRAWN));
        assertThatThrownBy(() -> fixture.findings.resolveFromDeveloper(reviewId, withdrawn.id(), "developer-task", true))
                .isInstanceOf(ReviewConflictException.class)
                .hasMessageContaining("withdrew");
        assertThatThrownBy(() -> fixture.findings.resolveFromDeveloper(reviewId, "missing", "developer-task", true)).isInstanceOf(ReviewNotFoundException.class);
    }

    @Test
    void developerReplyIsRecordedWithoutAskingTheReviewerOrClosingTheFinding()
    {
        String reviewId = fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(), Optional.empty()).review().id();
        String runId = fixture.store.listRuns(reviewId).getLast().id();
        ReviewFinding stored = fixture.store.insertFinding(finding("finding-1", reviewId, runId, 1, ReviewFinding.State.OPEN));

        ReviewMessage reply = fixture.findings.replyFromDeveloper(reviewId, stored.id(), "developer-task", "reply-1", "  Fixed in abc1234  ");
        assertThat(reply.author()).isEqualTo(ReviewMessage.Author.AGENT);
        assertThat(reply.developerTaskId()).contains("developer-task");
        assertThat(reply.findingId()).contains(stored.id());
        assertThat(reply.body()).isEqualTo("Fixed in abc1234");
        assertThat(reply.targetRevision()).isEqualTo(stored.revision());
        assertThat(reply.turnId()).isEmpty();
        assertThat(reply.queuedInputId()).isEmpty();

        assertThat(fixture.findings.replyFromDeveloper(reviewId, stored.id(), "developer-task", "reply-1", "Fixed in abc1234")).isEqualTo(reply);
        assertThat(fixture.store.listMessages(reviewId)).containsExactly(reply);
        assertThatThrownBy(() -> fixture.findings.replyFromDeveloper(reviewId, stored.id(), "developer-task", "reply-1", "Rejected instead"))
                .isInstanceOf(ReviewConflictException.class)
                .hasMessageContaining("reused");
        assertThatThrownBy(() -> fixture.findings.replyFromDeveloper(reviewId, stored.id(), "another-task", "reply-1", "Fixed in abc1234"))
                .isInstanceOf(ReviewConflictException.class);
        assertThatThrownBy(() -> fixture.findings.replyFromDeveloper(reviewId, "missing", "developer-task", "reply-2", "Fixed"))
                .isInstanceOf(ReviewNotFoundException.class);
        assertThatThrownBy(() -> fixture.findings.replyFromDeveloper(reviewId, stored.id(), "developer-task", "reply-3", "  "))
                .isInstanceOf(ReviewInvalidRequestException.class);

        // Only the review's own start asked for a turn: a developer's reply is a record, not a question to the reviewer.
        verify(fixture.turns, times(1)).start(any(StartAgentTurnCommand.class));
        verify(fixture.turns, never()).enqueue(any(QueueAgentInputCommand.class));
        assertThat(fixture.store.findFinding(stored.id()).orElseThrow()).isEqualTo(stored);
        assertThat(fixture.service.get(reviewId).messages().getFirst().message()).isEqualTo(reply);

        // An ended review keeps its findings on screen, so the reply is still recorded there.
        fixture.service.end(reviewId);
        assertThat(fixture.findings.replyFromDeveloper(reviewId, stored.id(), "developer-task", "reply-4", "Rejected: the caller already checks this").developerTaskId())
                .contains("developer-task");
    }

    @Test
    void aQuestionForTheDeveloperGoesToItsTaskAndStaysInTheFindingsDiscussion()
    {
        String reviewId = fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(), Optional.empty()).review().id();
        String runId = fixture.store.listRuns(reviewId).getLast().id();
        ReviewFinding stored = fixture.store.insertFinding(finding("finding-1", reviewId, runId, 1, ReviewFinding.State.OPEN));
        TaskId developerId = TaskId.random();
        AgentTask developer = mock(AgentTask.class, withSettings().mockMaker(MockMakers.INLINE));
        when(developer.id()).thenReturn(developerId);
        when(developer.version()).thenReturn(4L);
        when(developer.state()).thenReturn(TaskState.OPEN);
        when(developer.worktreeMutationClaim()).thenReturn(Optional.empty());

        ReviewMessage asked = fixture.findings.askDeveloper(reviewId, stored.id(), stored.revision(), "  Is it real?  ", "question-1", ImmutableList.of(), developer);
        assertThat(asked.author()).isEqualTo(ReviewMessage.Author.USER);
        assertThat(asked.developerTaskId()).contains(developerId.toString());
        assertThat(asked.body()).isEqualTo("Is it real?");
        ArgumentCaptor<StartAgentTurnCommand> started = ArgumentCaptor.forClass(StartAgentTurnCommand.class);
        verify(fixture.turns, times(2)).start(started.capture());
        assertThat(started.getValue().taskId()).isEqualTo(developerId);
        assertThat(started.getValue().idempotencyKey()).isEqualTo("finding-ask:" + asked.id());
        assertThat(started.getValue().message().text()).startsWith("Private review finding finding-1.\n")
                .contains("reply_local_review_comment", "leave the finding's state as it is",
                        "Do not edit, commit, push or post anything unless the user's own words below ask for it")
                .endsWith("\n\nUser comment:\nIs it real?");
        assertThat(started.getValue().message().words()).isEqualTo("Is it real?");

        // Asked again under its key it is the same question, and no question for the reviewer.
        assertThat(fixture.findings.askDeveloper(reviewId, stored.id(), stored.revision(), "Is it real?", "question-1", ImmutableList.of(), developer)).isEqualTo(asked);
        assertThatThrownBy(() -> fixture.findings.ask(reviewId, Optional.of(stored.id()), stored.revision(), "Is it real?", "question-1"))
                .isInstanceOf(ReviewConflictException.class);
        verify(fixture.turns, times(2)).start(any(StartAgentTurnCommand.class));

        // The review says whether the developer still works on it, which the reviewer's own turn never does.
        assertThat(fixture.service.get(reviewId).messages()).singleElement().satisfies(view -> {
            assertThat(view.developerAnswering()).isFalse();
            assertThat(view.turnId()).isEmpty();
        });
        AgentTurn turn = AgentTurn.accepted(TURN_TWO, developerId, "finding-ask:" + asked.id(), SETTINGS, NOW);
        when(fixture.turnStore.findByIdempotencyKey(developerId, "finding-ask:" + asked.id())).thenReturn(Optional.of(turn));
        assertThat(fixture.service.get(reviewId).messages().getFirst().developerAnswering()).isTrue();

        // A developer that cannot take it leaves nothing that looks sent.
        doThrow(new AgentConflictException("Admission failed")).when(fixture.turns).start(any(StartAgentTurnCommand.class));
        assertThatThrownBy(() -> fixture.findings.askDeveloper(reviewId, stored.id(), stored.revision(), "And now?", "question-2", ImmutableList.of(), developer))
                .isInstanceOf(AgentConflictException.class);
        assertThat(fixture.store.listMessages(reviewId)).containsExactly(asked);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void zeroFindingsCompleteWithoutAnotherDiscoveryRoundAfterCleanup(boolean paused)
    {
        String reviewId = fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(), Optional.empty()).review().id();
        ReviewRun validating = beginValidation(fixture, fixture.store.listRuns(reviewId).getLast());
        completeValidation(fixture, validating);
        when(fixture.tasks.get(TASK_ID)).thenReturn(idleTask().claimWorktreeMutation(WorktreeMutationClaim.recovery("cleanup", NOW), NOW));
        fixture.service.reconcile(reviewId);
        assertThat(fixture.store.findRun(validating.id()).orElseThrow().state()).isEqualTo(ReviewRun.State.RUNNING);
        when(fixture.tasks.get(TASK_ID)).thenReturn(idleTask());
        if (paused) {
            fixture.service.stop(reviewId);
        }
        fixture.service.reconcile(reviewId);
        fixture.service.reconcile(reviewId);

        ReviewRun accepted = fixture.store.findRun(validating.id()).orElseThrow();
        assertThat(accepted.state()).isEqualTo(ReviewRun.State.ACCEPTED);
        assertThat(accepted.steps()).extracting(ReviewStep::kind).containsExactly(ReviewStep.Kind.INVESTIGATE, ReviewStep.Kind.VALIDATE);
        assertThat(fixture.store.findReview(reviewId).orElseThrow().latestCompletedRunId()).contains(validating.id());
        verify(fixture.turns, times(2)).start(any(StartAgentTurnCommand.class));
        verify(fixture.tasks, times(1)).create(any(CreateAgentTaskCommand.class));
        verify(fixture.turns, never()).synchronizeWorktree(any(), anyLong(), any());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void reconcileAcceptsACompletedRunWithCoverage(boolean paused)
    {
        String reviewId = fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(), Optional.empty()).review().id();
        ReviewRun run = fixture.store.listRuns(reviewId).getLast();
        ReviewRun validating = beginValidation(fixture, run);
        completeCleanReview(fixture, validating);
        if (paused) {
            fixture.service.stop(reviewId);
        }

        fixture.service.reconcile(reviewId);

        ReviewRun accepted = fixture.store.listRuns(reviewId).getLast();
        assertThat(accepted.state()).isEqualTo(ReviewRun.State.ACCEPTED);
        assertThat(accepted.endedAt()).contains(NOW);
        assertThat(fixture.store.findReview(reviewId).orElseThrow().latestCompletedRunId()).contains(run.id());
        assertThat(fixture.store.findReview(reviewId).orElseThrow().followUpPaused()).isEqualTo(paused);
        // The observed head is already reviewed, so nothing new is scheduled.
        verify(fixture.turns, times(2)).start(any(StartAgentTurnCommand.class));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void laterReviewsAdvanceTheirOwnCoverageBaseline(boolean firstReviewAccepted)
    {
        String reviewId = fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(), Optional.empty()).review().id();
        ReviewRun initial = fixture.store.listRuns(reviewId).getLast();
        if (firstReviewAccepted) {
            completeCleanReview(fixture, beginValidation(fixture, initial));
            fixture.service.reconcile(reviewId);
        }
        else {
            fixture.store.updateRun(initial.ended(ReviewRun.State.FAILED, Optional.of("Investigation interrupted"), NOW));
            when(fixture.turns.get(TURN_ONE)).thenReturn(settledTurn(TURN_ONE, TurnState.FAILED, Optional.of("Investigation interrupted")));
        }
        ReviewRun first = fixture.store.findRun(initial.id()).orElseThrow();

        pushLines(fixture, NEW_HEAD, ReviewNewLines.LIMIT + 1);
        fixture.service.update(reviewId);
        ReviewRun second = fixture.store.listRuns(reviewId).getLast();
        assertThat(second.scope()).isEqualTo(ReviewRun.Scope.FULL);
        assertThat(second.priorHeadSha()).isEqualTo(firstReviewAccepted ? Optional.of(HEAD) : Optional.empty());
        assertThat(second.investigation()).isEmpty();
        assertThat(second.commits()).extracting(ReviewCommit::sha).containsExactly(NEW_HEAD);

        ReviewEvidence evidence = new ReviewEvidence("E1", "src/App.java", "Source at " + NEW_HEAD, "parser.reset();", "Current parser lifecycle");
        ReviewInvestigation investigation = new ReviewInvestigation("The updated parser resets before dispatching each new input", ImmutableList.of("src/App.java"),
                ImmutableList.of("E1"), ImmutableList.of(), ImmutableList.of(), ImmutableList.of(), Optional.empty(), perspectives(), Optional.empty());
        fixture.store.updateRun(sealInvestigation(second.withEvidence("E1", evidence, NOW).withInvestigation(investigation, NOW)));
        settleCurrentTurn(fixture, second);
        fixture.service.reconcile(reviewId);
        ReviewRun validating = fixture.store.findRun(second.id()).orElseThrow();
        assertThat(validating.currentStep().map(ReviewStep::kind)).contains(ReviewStep.Kind.VALIDATE);
        assertThat(validating.investigation()).contains(investigation);

        completeCleanReview(fixture, validating);
        fixture.service.reconcile(reviewId);
        ReviewRun accepted = fixture.store.findRun(second.id()).orElseThrow();
        assertThat(accepted.state()).isEqualTo(ReviewRun.State.ACCEPTED);
        assertThat(accepted.investigation()).contains(investigation);
        assertThat(fixture.store.findReview(reviewId).orElseThrow().latestCompletedRunId()).contains(second.id());
        assertThat(fixture.store.findRun(initial.id())).contains(first);

        String thirdHead = "c".repeat(40);
        pushLines(fixture, thirdHead, ReviewNewLines.LIMIT + 1);
        fixture.service.update(reviewId);

        ReviewRun third = fixture.store.listRuns(reviewId).getLast();
        assertThat(third.scope()).isEqualTo(ReviewRun.Scope.FULL);
        assertThat(third.priorHeadSha()).contains(NEW_HEAD);
        assertThat(third.headSha()).isEqualTo(thirdHead);
        assertThat(third.investigation()).isEmpty();
        assertThat(fixture.store.findRun(initial.id())).contains(first);
    }

    @Test
    void aStoredRunThatOnlyExplainedTheChangeIsEndedWithoutPausingTheReviewOrStartingATurn()
    {
        String reviewId = fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(), Optional.empty()).review().id();
        ReviewRun initial = fixture.store.listRuns(reviewId).getLast();
        completeCleanReview(fixture, beginValidation(fixture, initial));
        fixture.service.reconcile(reviewId);
        // As a released version could leave it: still running, its turn never settled.
        fixture.store.insertRun(new ReviewRun("explaining", reviewId, 2, ReviewRun.Scope.FULL, initial.baseRef(), initial.baseSha(), initial.mergeBaseSha(), HEAD,
                Optional.empty(), Optional.empty(), initial.commits(), initial.diff(), ImmutableList.of(), ReviewRun.State.RUNNING, Optional.empty(), Optional.empty(),
                ImmutableList.of(new ReviewStep(1, ReviewStep.Kind.EXPLAIN, false, Optional.empty(), Optional.empty())), false, ImmutableMap.of(), ImmutableMap.of(),
                ImmutableList.of(), Optional.empty(), 0, NOW, NOW, Optional.empty()));

        fixture.service.reconcile(reviewId);

        ReviewRun ended = fixture.store.findRun("explaining").orElseThrow();
        assertThat(ended.state()).isEqualTo(ReviewRun.State.INCOMPLETE);
        assertThat(ended.outcome().orElseThrow()).contains("no longer explains the change");
        AgentReview review = fixture.store.findReview(reviewId).orElseThrow();
        assertThat(review.followUpPaused()).isFalse();
        assertThat(review.latestCompletedRunId()).contains(initial.id());
        // The review request and its validation; nothing for the explanation.
        verify(fixture.turns, times(2)).start(any(StartAgentTurnCommand.class));

        // The next commits are reviewed against the accepted findings run, not the explanation.
        pushHead(fixture, NEW_HEAD);
        when(fixture.git.run(REPOSITORY, "merge-base", "--is-ancestor", HEAD, NEW_HEAD)).thenReturn(ok(""));
        when(fixture.worktrees.inspect(taskWorktree())).thenReturn(new WorktreeSnapshot(taskWorktree(), NEW_HEAD, false, false, false));
        fixture.service.update(reviewId);
        ReviewRun next = fixture.store.listRuns(reviewId).getLast();
        assertThat(next.explanationOnly()).isFalse();
        assertThat(next.scope()).isEqualTo(ReviewRun.Scope.INCREMENTAL);
        assertThat(next.priorHeadSha()).contains(HEAD);
    }

    @Test
    void pausedInvestigationWaitsForResumeBeforeStartingValidation()
    {
        String reviewId = fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(), Optional.empty()).review().id();
        ReviewRun run = fixture.store.listRuns(reviewId).getLast();
        fixture.store.updateRun(sealInvestigation(run.withInvestigation(investigation(), NOW)));
        when(fixture.turns.get(TURN_ONE)).thenReturn(settledTurn(TURN_ONE, TurnState.COMPLETED, Optional.empty()));
        fixture.service.stop(reviewId);

        fixture.service.reconcile(reviewId);

        ReviewRun paused = fixture.store.findRun(run.id()).orElseThrow();
        assertThat(paused.state()).isEqualTo(ReviewRun.State.RUNNING);
        assertThat(paused.currentStep().map(ReviewStep::kind)).isNotEqualTo(Optional.of(ReviewStep.Kind.VALIDATE));
        verify(fixture.turns, times(1)).start(any(StartAgentTurnCommand.class));

        fixture.service.resume(reviewId);

        ReviewRun validating = fixture.store.findRun(run.id()).orElseThrow();
        assertThat(validating.currentStep().map(ReviewStep::kind)).contains(ReviewStep.Kind.VALIDATE);
        assertThat(validating.turnIds()).containsExactly(TURN_ONE.toString(), TURN_TWO.toString());
        assertThat(fixture.store.findReview(reviewId).orElseThrow().followUpPaused()).isFalse();
        verify(fixture.turns, times(2)).start(any(StartAgentTurnCommand.class));
    }

    @Test
    void validationWaitsForTheSecondReaderAndSettlesItsLeadsAsCandidates()
    {
        String reviewId = fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(), Optional.empty()).review().id();
        ReviewRun run = fixture.store.listRuns(reviewId).getLast();
        verify(fixture.sweeps).start(any(AgentReview.class), argThat(started -> started.id().equals(run.id())), any(AgentTask.class), any(Runnable.class));
        ReviewInvestigation investigation = new ReviewInvestigation("Parser lifetime", ImmutableList.of("src/App.java"), ImmutableList.of("E1"),
                ImmutableList.of(discoveryCandidate(1, "The parser may leak")), ImmutableList.of(), ImmutableList.of(), Optional.empty(), perspectives(), Optional.empty());
        fixture.store.updateRun(sealInvestigation(run.withInvestigation(investigation, NOW)));
        settleCurrentTurn(fixture, run);
        when(fixture.sweeps.pending(reviewId, run.id())).thenReturn(true);

        fixture.service.reconcile(reviewId);

        ReviewRun waiting = fixture.store.findRun(run.id()).orElseThrow();
        assertThat(waiting.state()).isEqualTo(ReviewRun.State.RUNNING);
        assertThat(waiting.currentStep().map(ReviewStep::kind)).isNotEqualTo(Optional.of(ReviewStep.Kind.VALIDATE));
        verify(fixture.sweeps, never()).take(anyString(), anyString());
        verify(fixture.turns, times(1)).start(any(StartAgentTurnCommand.class));

        when(fixture.sweeps.pending(reviewId, run.id())).thenReturn(false);
        when(fixture.sweeps.take(reviewId, run.id())).thenReturn(ImmutableList.of(
                new ReviewLead("src/App.java", OptionalInt.of(12), ReviewLead.Lens.WORDS, ReviewLead.Kind.NIT, "The comment says the parser is shared.",
                        "Say it is created per file."),
                new ReviewLead("", OptionalInt.empty(), ReviewLead.Lens.SIBLINGS, ReviewLead.Kind.QUESTION, "The description asks for a release note.", "Propose one.")));
        // The checker settled the second lead and left the investigation's own candidate while the investigation ran.
        fixture.store.updateRun(fixture.store.findRun(run.id()).orElseThrow()
                .withCheck(new ReviewCandidateCheck("L2", ReviewCandidateCheck.Outcome.REJECTED, "The description already has a release note", ImmutableList.of("E1"),
                        Optional.empty(), Optional.empty()), NOW)
                .withCheck(new ReviewCandidateCheck("1", ReviewCandidateCheck.Outcome.LEFT, "Only a run shows the leak", ImmutableList.of(), Optional.empty(),
                        Optional.empty()), NOW));

        fixture.service.reconcile(reviewId);

        ReviewRun validating = fixture.store.findRun(run.id()).orElseThrow();
        // Validation never waits for the checker, and each verdict on a lead moves to the number its lead now has.
        verify(fixture.checker).cancel(reviewId);
        assertThat(validating.checks()).extracting(ReviewCandidateCheck::candidate, ReviewCandidateCheck::outcome)
                .containsExactly(tuple("3", ReviewCandidateCheck.Outcome.REJECTED), tuple("1", ReviewCandidateCheck.Outcome.LEFT));
        assertThat(validating.currentStep().map(ReviewStep::kind)).contains(ReviewStep.Kind.VALIDATE);
        ReviewStep sealed = validating.latestSealedInvestigation().orElseThrow();
        assertThat(sealed.number()).isEqualTo(1);
        ReviewInvestigation report = sealed.investigation().orElseThrow();
        assertThat(report).isEqualTo(validating.investigation().orElseThrow());
        assertThat(report.candidates()).extracting(ReviewCandidate::number).containsExactly(1, 2, 3);
        assertThat(report.candidates().getFirst()).isEqualTo(discoveryCandidate(1, "The parser may leak"));
        ReviewCandidate lead = report.candidates().get(1);
        assertThat(lead.hypothesis()).isEqualTo("Nit at src/App.java:12: The comment says the parser is shared. The author should: Say it is created per file.");
        assertThat(lead.evidenceRefs()).isEmpty();
        assertThat(lead.attributedSource()).contains("second reader");
        assertThat(lead.originStep()).isEqualTo(1);
        assertThat(report.candidates().get(2).perspective()).isEqualTo(ReviewPerspectiveAssessment.Perspective.INTERACTIONS);
        assertThat(report.perspectives()).isEqualTo(investigation.perspectives());
        verify(fixture.turns, times(2)).start(any(StartAgentTurnCommand.class));
    }

    @Test
    void leadsBeyondTheCandidateCapacityAreLeftOut()
    {
        String reviewId = fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(), Optional.empty()).review().id();
        ReviewRun run = fixture.store.listRuns(reviewId).getLast();
        int capacity = ReviewTools.candidateLimit(fixture.store, run);
        ImmutableList.Builder<ReviewCandidate> recorded = ImmutableList.builder();
        for (int number = 1; number < capacity; number++) {
            recorded.add(discoveryCandidate(number, "Hypothesis " + number));
        }
        ReviewInvestigation investigation = new ReviewInvestigation("Parser lifetime", ImmutableList.of("src/App.java"), ImmutableList.of("E1"),
                recorded.build(), ImmutableList.of(), ImmutableList.of(), Optional.empty(), perspectives(), Optional.empty());
        fixture.store.updateRun(sealInvestigation(run.withInvestigation(investigation, NOW)));
        settleCurrentTurn(fixture, run);
        ReviewLead lead = new ReviewLead("src/App.java", OptionalInt.of(12), ReviewLead.Lens.TESTS, ReviewLead.Kind.SUGGESTION, "Two fixtures are the same.", "Merge them.");
        when(fixture.sweeps.take(reviewId, run.id())).thenReturn(ImmutableList.of(lead, lead, lead));
        for (String candidate : ImmutableList.of("L1", "L2")) {
            fixture.store.updateRun(fixture.store.findRun(run.id()).orElseThrow().withCheck(new ReviewCandidateCheck(candidate, ReviewCandidateCheck.Outcome.LEFT,
                    "Only a run shows it", ImmutableList.of(), Optional.empty(), Optional.empty()), NOW));
        }

        fixture.service.reconcile(reviewId);

        ReviewRun validating = fixture.store.findRun(run.id()).orElseThrow();
        assertThat(validating.currentStep().map(ReviewStep::kind)).contains(ReviewStep.Kind.VALIDATE);
        assertThat(validating.latestSealedInvestigation().orElseThrow().investigation().orElseThrow().candidates()).hasSize(capacity);
        // The lead that did not fit takes its verdict with it.
        assertThat(validating.checks()).extracting(ReviewCandidateCheck::candidate).containsExactly(Integer.toString(capacity));
    }

    @Test
    void investigationStartsOneValidationTurnOnlyAfterItsWorktreeClaimIsReleased()
    {
        String reviewId = fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(), Optional.empty()).review().id();
        ReviewRun run = fixture.store.listRuns(reviewId).getLast();
        fixture.store.updateRun(sealInvestigation(run.withInvestigation(investigation(), NOW)));
        when(fixture.turns.get(TURN_ONE)).thenReturn(settledTurn(TURN_ONE, TurnState.COMPLETED, Optional.empty()));
        when(fixture.tasks.get(TASK_ID)).thenReturn(idleTask().claimWorktreeMutation(WorktreeMutationClaim.recovery("cleanup", NOW), NOW));

        fixture.service.reconcile(reviewId);
        verify(fixture.turns, times(1)).start(any(StartAgentTurnCommand.class));
        assertThat(fixture.store.findRun(run.id()).orElseThrow().currentStep().map(ReviewStep::kind)).isNotEqualTo(Optional.of(ReviewStep.Kind.VALIDATE));

        when(fixture.tasks.get(TASK_ID)).thenReturn(idleTask());
        fixture.service.reconcile(reviewId);
        fixture.service.reconcile(reviewId);

        ReviewRun validating = fixture.store.findRun(run.id()).orElseThrow();
        assertThat(validating.currentStep().map(ReviewStep::kind)).contains(ReviewStep.Kind.VALIDATE);
        assertThat(validating.investigation()).contains(investigation());
        assertThat(validating.turnIds()).containsExactly(TURN_ONE.toString(), TURN_TWO.toString());
        assertThat(validating.state()).isEqualTo(ReviewRun.State.RUNNING);
        assertThat(fixture.store.findReview(reviewId).orElseThrow().latestCompletedRunId()).isEmpty();
        ArgumentCaptor<StartAgentTurnCommand> started = ArgumentCaptor.forClass(StartAgentTurnCommand.class);
        verify(fixture.turns, times(2)).start(started.capture());
        assertThat(started.getValue().taskId()).isEqualTo(TASK_ID);
        assertThat(started.getValue().idempotencyKey()).isEqualTo("review-step:" + run.id() + ":2");
        assertThat(started.getValue().message()).isEqualTo(untyped(ReviewPrompts.stepRequest(validating)));
        verify(fixture.tasks, times(1)).create(any(CreateAgentTaskCommand.class));
    }

    @Test
    void investigationAndValidationEachRecoverWithoutRestartingTheReview()
    {
        String reviewId = fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(), Optional.empty()).review().id();
        ReviewRun run = fixture.store.listRuns(reviewId).getLast();
        when(fixture.turns.get(TURN_ONE)).thenReturn(settledTurn(TURN_ONE, TurnState.COMPLETED, Optional.empty()));

        fixture.service.reconcile(reviewId);

        ReviewRun repairing = fixture.store.findRun(run.id()).orElseThrow();
        assertThat(repairing.completionRepairUsed()).isTrue();
        assertThat(repairing.currentStep().map(ReviewStep::kind)).isNotEqualTo(Optional.of(ReviewStep.Kind.VALIDATE));
        ArgumentCaptor<StartAgentTurnCommand> started = ArgumentCaptor.forClass(StartAgentTurnCommand.class);
        verify(fixture.turns, times(2)).start(started.capture());
        assertThat(started.getValue().message()).isEqualTo(untyped(ReviewPrompts.stepRequest(repairing)));

        fixture.store.updateRun(sealInvestigation(repairing.withInvestigation(investigation(), NOW)));
        when(fixture.turns.get(TURN_TWO)).thenReturn(settledTurn(TURN_TWO, TurnState.COMPLETED, Optional.empty()));
        fixture.service.reconcile(reviewId);

        ReviewRun validating = fixture.store.findRun(run.id()).orElseThrow();
        assertThat(validating.currentStep().map(ReviewStep::kind)).contains(ReviewStep.Kind.VALIDATE);
        assertThat(validating.completionRepairUsed()).isTrue();
        assertThat(validating.turnIds()).hasSize(3);
        assertThat(fixture.store.findReview(reviewId).orElseThrow().latestCompletedRunId()).isEmpty();
        verify(fixture.turns, times(3)).start(any(StartAgentTurnCommand.class));

        // Repairing investigation must not spend validation's own automatic continuation.
        settleCurrentTurn(fixture, validating);
        fixture.service.reconcile(reviewId);
        fixture.service.reconcile(reviewId);
        ReviewRun validationRepair = fixture.store.findRun(run.id()).orElseThrow();
        assertThat(validationRepair.currentStep().orElseThrow().repair()).isTrue();
        assertThat(validationRepair.turnIds()).hasSize(4);
        completeCleanReview(fixture, validationRepair);
        fixture.service.reconcile(reviewId);

        assertThat(fixture.store.listRuns(reviewId)).hasSize(1);
        assertThat(fixture.store.findRun(run.id()).orElseThrow().state()).isEqualTo(ReviewRun.State.ACCEPTED);
        assertThat(fixture.store.findReview(reviewId).orElseThrow().latestCompletedRunId()).contains(run.id());
        assertThat(fixture.store.findReview(reviewId).orElseThrow().followUpPaused()).isFalse();
        verify(fixture.turns, times(4)).start(any(StartAgentTurnCommand.class));
        verify(fixture.turns, never()).synchronizeWorktree(any(), anyLong(), any());
    }

    @Test
    void validationReattachesAfterDispatchWithoutStartingAnotherTurn()
    {
        String reviewId = fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(), Optional.empty()).review().id();
        ReviewRun run = fixture.store.listRuns(reviewId).getLast();
        fixture.store.updateRun(sealInvestigation(run.withInvestigation(investigation(), NOW)));
        when(fixture.turns.get(TURN_ONE)).thenReturn(settledTurn(TURN_ONE, TurnState.COMPLETED, Optional.empty()));
        doThrow(new ReviewConflictException("Validation association failed")).doCallRealMethod()
                .when(fixture.store).updateRun(argThat(candidate -> candidate.turnIds().size() == 2));

        assertThatThrownBy(() -> fixture.service.reconcile(reviewId)).hasMessageContaining("Validation association failed");
        assertThat(fixture.store.findRun(run.id()).orElseThrow().currentStep().map(ReviewStep::kind)).contains(ReviewStep.Kind.VALIDATE);
        assertThat(fixture.store.findRun(run.id()).orElseThrow().turnIds()).containsExactly(TURN_ONE.toString());

        fixture.service.reconcile(reviewId);
        fixture.service.reconcile(reviewId);

        assertThat(fixture.store.findRun(run.id()).orElseThrow().turnIds()).containsExactly(TURN_ONE.toString(), TURN_TWO.toString());
        assertThat(fixture.store.findReview(reviewId).orElseThrow().latestCompletedRunId()).isEmpty();
        verify(fixture.turns, times(2)).start(any(StartAgentTurnCommand.class));
    }

    @Test
    void aQueuedQuestionThatStartsBetweenStepsDelaysTheNextStep()
    {
        String reviewId = fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(), Optional.empty()).review().id();
        ReviewRun run = fixture.store.listRuns(reviewId).getLast();
        fixture.store.updateRun(sealInvestigation(run.withInvestigation(investigation(), NOW)));
        when(fixture.turns.get(TURN_ONE)).thenReturn(settledTurn(TURN_ONE, TurnState.COMPLETED, Optional.empty()));
        TurnId question = TurnId.random();
        when(fixture.turnStore.findActive(TASK_ID)).thenReturn(Optional.of(AgentTurn.accepted(question, TASK_ID, "ask", SETTINGS, NOW)));
        doThrow(new AgentConflictException("Task already has an active turn: " + question)).doAnswer(invocation -> fixture.acceptTurn(invocation.getArgument(0)))
                .when(fixture.turns).start(any(StartAgentTurnCommand.class));

        fixture.service.reconcile(reviewId);

        ReviewRun waiting = fixture.store.findRun(run.id()).orElseThrow();
        assertThat(waiting.state()).isEqualTo(ReviewRun.State.RUNNING);
        assertThat(waiting.currentStep().map(ReviewStep::kind)).contains(ReviewStep.Kind.VALIDATE);
        assertThat(waiting.turnIds()).containsExactly(TURN_ONE.toString());
        assertThat(fixture.store.findReview(reviewId).orElseThrow().followUpPaused()).isFalse();

        when(fixture.turnStore.findActive(TASK_ID)).thenReturn(Optional.empty());
        fixture.service.reconcile(reviewId);

        assertThat(fixture.store.findRun(run.id()).orElseThrow().turnIds()).containsExactly(TURN_ONE.toString(), TURN_TWO.toString());
    }

    @Test
    void aPersistedValidationAssignmentDispatchesExactlyOnce()
    {
        String reviewId = fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(), Optional.empty()).review().id();
        ReviewRun run = fixture.store.listRuns(reviewId).getLast();
        fixture.store.updateRun(sealInvestigation(run.withInvestigation(investigation(), NOW))
                .withStep(run.currentStep().orElseThrow().next(ReviewStep.Kind.VALIDATE), NOW));
        when(fixture.turns.get(TURN_ONE)).thenReturn(settledTurn(TURN_ONE, TurnState.COMPLETED, Optional.empty()));

        fixture.service.reconcile(reviewId);

        ReviewRun validating = fixture.store.findRun(run.id()).orElseThrow();
        assertThat(validating.state()).isEqualTo(ReviewRun.State.RUNNING);
        assertThat(validating.turnIds()).containsExactly(TURN_ONE.toString(), TURN_TWO.toString());
        assertThat(fixture.store.findReview(reviewId).orElseThrow().latestCompletedRunId()).isEmpty();
        ArgumentCaptor<StartAgentTurnCommand> started = ArgumentCaptor.forClass(StartAgentTurnCommand.class);
        verify(fixture.turns, times(2)).start(started.capture());
        assertThat(started.getValue().idempotencyKey()).isEqualTo("review-step:" + run.id() + ":2");

        completeCleanReview(fixture, validating);
        fixture.service.reconcile(reviewId);

        assertThat(fixture.store.findRun(run.id()).orElseThrow().state()).isEqualTo(ReviewRun.State.ACCEPTED);
    }

    @Test
    void repairReattachesBeforeACompletedValidationCanExhaustItsBudget()
    {
        String reviewId = fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(), Optional.empty()).review().id();
        ReviewRun validating = beginValidation(fixture, fixture.store.listRuns(reviewId).getLast());
        when(fixture.turns.get(TURN_TWO)).thenReturn(settledTurn(TURN_TWO, TurnState.COMPLETED, Optional.empty()));
        doThrow(new ReviewConflictException("Repair association failed")).doCallRealMethod()
                .when(fixture.store).updateRun(argThat(candidate -> candidate.turnIds().size() == 3));

        assertThatThrownBy(() -> fixture.service.reconcile(reviewId)).hasMessageContaining("Repair association failed");
        fixture.service.reconcile(reviewId);

        ReviewRun repairing = fixture.store.findRun(validating.id()).orElseThrow();
        assertThat(repairing.turnIds()).hasSize(3);
        assertThat(repairing.state()).isEqualTo(ReviewRun.State.RUNNING);
        assertThat(repairing.completionRepairUsed()).isTrue();
        verify(fixture.turns, times(3)).start(any(StartAgentTurnCommand.class));
    }

    @Test
    void requestsSpecificEvidenceThenValidatesTheNewInvestigation()
    {
        ReviewRun validating = beginCandidateValidation(fixture);
        submitCandidateValidation(fixture, validating, ReviewCandidateValidation.Outcome.NEEDS_EVIDENCE);

        fixture.service.reconcile(validating.reviewId());

        ReviewRun collecting = fixture.store.findRun(validating.id()).orElseThrow();
        assertThat(collecting.currentStep().orElseThrow().kind()).isEqualTo(ReviewStep.Kind.COLLECT_EVIDENCE);
        assertThat(collecting.coverage()).isEmpty();
        assertThat(collecting.steps().get(1).validation().orElseThrow().candidates().getFirst().request().orElseThrow().question()).isEqualTo("Does the caller close the parser?");
        assertThat(fixture.store.findReview(validating.reviewId()).orElseThrow().latestCompletedRunId()).isEmpty();

        finishEvidenceCollection(fixture, collecting, Optional.empty());
        fixture.service.reconcile(validating.reviewId());
        ReviewRun revalidating = fixture.store.findRun(validating.id()).orElseThrow();
        assertThat(revalidating.currentStep().orElseThrow().kind()).isEqualTo(ReviewStep.Kind.VALIDATE);
        submitCandidateValidation(fixture, revalidating, ReviewCandidateValidation.Outcome.REJECTED);
        fixture.service.reconcile(validating.reviewId());

        ReviewRun accepted = fixture.store.findRun(validating.id()).orElseThrow();
        assertThat(accepted.state()).isEqualTo(ReviewRun.State.ACCEPTED);
        assertThat(accepted.steps()).extracting(ReviewStep::kind).containsExactly(
                ReviewStep.Kind.INVESTIGATE, ReviewStep.Kind.VALIDATE, ReviewStep.Kind.COLLECT_EVIDENCE, ReviewStep.Kind.VALIDATE);
        assertThat(accepted.currentStep().orElseThrow().validation().orElseThrow().investigationStep()).isEqualTo(3);
        verify(fixture.tasks, times(1)).create(any(CreateAgentTaskCommand.class));
        verify(fixture.turns, times(4)).start(any(StartAgentTurnCommand.class));
    }

    @Test
    void aCarriedFindingCanRequestEvidenceWithoutPrematureReportRepair()
    {
        ReviewRun validating = beginCandidateValidation(fixture);
        ReviewFinding carried = finding("carried", validating.reviewId(), "earlier-run", 1, ReviewFinding.State.OPEN).pendingReassessment(NOW);
        fixture.store.insertFinding(carried);
        submitCandidateValidation(fixture, validating, ReviewCandidateValidation.Outcome.NEEDS_EVIDENCE);

        fixture.service.reconcile(validating.reviewId());

        ReviewRun collecting = fixture.store.findRun(validating.id()).orElseThrow();
        assertThat(collecting.currentStep().orElseThrow().kind()).isEqualTo(ReviewStep.Kind.COLLECT_EVIDENCE);
        assertThat(collecting.completionRepairUsed()).isFalse();
        assertThat(fixture.store.findFinding(carried.id()).orElseThrow().outdated()).isTrue();
    }

    @Test
    void aCompleteReportCannotSilentlyDropACarriedOpenFinding()
    {
        ReviewRun validating = beginCandidateValidation(fixture);
        ReviewFinding carried = finding("carried", validating.reviewId(), "earlier-run", 1, ReviewFinding.State.OPEN).pendingReassessment(NOW);
        fixture.store.insertFinding(carried);
        submitCandidateValidation(fixture, validating, ReviewCandidateValidation.Outcome.REJECTED);

        fixture.service.reconcile(validating.reviewId());

        ReviewRun repairing = fixture.store.findRun(validating.id()).orElseThrow();
        assertThat(repairing.state()).isEqualTo(ReviewRun.State.RUNNING);
        assertThat(repairing.currentStep().orElseThrow().kind()).isEqualTo(ReviewStep.Kind.VALIDATE);
        assertThat(repairing.currentStep().orElseThrow().repair()).isTrue();
        assertThat(fixture.store.findReview(validating.reviewId()).orElseThrow().latestCompletedRunId()).isEmpty();
    }

    @Test
    void evidenceLoopStopsAfterTwoCollectionsWithoutAdvancingTheBaseline()
    {
        ReviewRun current = spendEvidenceRounds(fixture);
        submitCandidateValidation(fixture, current, ReviewCandidateValidation.Outcome.NEEDS_EVIDENCE);
        fixture.service.reconcile(current.reviewId());

        ReviewRun incomplete = fixture.store.findRun(current.id()).orElseThrow();
        assertThat(incomplete.state()).isEqualTo(ReviewRun.State.INCOMPLETE);
        assertThat(incomplete.coverage().orElseThrow().complete()).isFalse();
        assertThat(incomplete.steps()).hasSize(6);
        assertThat(incomplete.outcome()).contains("The evidence follow-up limit was exhausted; candidates remain unresolved");
        assertThat(incomplete.completionRepairUsed()).isFalse();
        assertThat(fixture.store.findReview(current.reviewId()).orElseThrow().followUpPaused()).isTrue();
        assertThat(fixture.store.findReview(current.reviewId()).orElseThrow().latestCompletedRunId()).isEmpty();
        verify(fixture.turns, times(6)).start(any(StartAgentTurnCommand.class));
    }

    @Test
    void aNewClaimAfterTheLastEvidenceRoundIsUnresolvedAndTheRunAccepted()
    {
        ReviewRun current = spendEvidenceRounds(fixture);
        ReviewCandidateValidation unchecked = new ReviewCandidateValidation(2, ReviewCandidateValidation.Outcome.UNRESOLVED,
                "The cleanup path runs in another repository, which this run cannot read", ImmutableList.of(), "", Optional.empty(), Optional.empty(), Optional.empty());
        ReviewValidation report = new ReviewValidation(current.latestSealedInvestigation().orElseThrow().number(),
                ImmutableList.of(candidate(ReviewCandidateValidation.Outcome.UNRESOLVED), unchecked), coverage(),
                ImmutableList.of(discoveryCandidate(2, "A cleanup path may retain the parser")), ImmutableList.of(), "Nothing was supported", ImmutableList.of(), Optional.empty());
        fixture.store.updateRun(current.replaceCurrentStep(current.currentStep().orElseThrow().withValidation(report), NOW));
        settleCurrentTurn(fixture, current);

        fixture.service.reconcile(current.reviewId());

        ReviewRun accepted = fixture.store.findRun(current.id()).orElseThrow();
        assertThat(accepted.state()).isEqualTo(ReviewRun.State.ACCEPTED);
        assertThat(accepted.steps()).hasSize(6);
        assertThat(accepted.completionRepairUsed()).isFalse();
        assertThat(fixture.store.findReview(current.reviewId()).orElseThrow().latestCompletedRunId()).contains(current.id());
    }

    @Test
    void pausedEvidenceRequestWaitsForResumeAndReattachesAnAcceptedCollection()
    {
        ReviewRun validating = beginCandidateValidation(fixture);
        submitCandidateValidation(fixture, validating, ReviewCandidateValidation.Outcome.NEEDS_EVIDENCE);
        fixture.service.stop(validating.reviewId());
        fixture.service.reconcile(validating.reviewId());
        verify(fixture.turns, times(2)).start(any(StartAgentTurnCommand.class));
        doThrow(new ReviewConflictException("Evidence association failed")).doCallRealMethod()
                .when(fixture.store).updateRun(argThat(candidate -> candidate.turnIds().size() == 3));

        assertThatThrownBy(() -> fixture.service.resume(validating.reviewId())).hasMessageContaining("Evidence association failed");
        fixture.service.reconcile(validating.reviewId());
        fixture.service.reconcile(validating.reviewId());

        ReviewRun collecting = fixture.store.findRun(validating.id()).orElseThrow();
        assertThat(collecting.currentStep().orElseThrow().kind()).isEqualTo(ReviewStep.Kind.COLLECT_EVIDENCE);
        assertThat(collecting.turnIds()).hasSize(3);
        assertThat(collecting.completionRepairUsed()).isFalse();
        verify(fixture.turns, times(3)).start(any(StartAgentTurnCommand.class));
    }

    @Test
    void anUnresolvedCandidateKeepsTheSelectedFindingWithoutAnEvidenceRound()
    {
        ReviewRun validating = beginCandidateValidation(fixture, ImmutableList.of("The parser may leak", "A caller in another repository may reuse the parser"));
        ReviewFinding finding = fixture.store.insertFinding(finding("finding-1", validating.reviewId(), validating.id(), 1, ReviewFinding.State.OPEN));
        ReviewCandidateValidation supported = new ReviewCandidateValidation(1, ReviewCandidateValidation.Outcome.SUPPORTED, "The owner never closes the parser",
                ImmutableList.of("E1"), "No caller cleanup exists", Optional.of(finding.id()), Optional.of(finding.revision()), Optional.empty());
        ReviewCandidateValidation unresolved = new ReviewCandidateValidation(2, ReviewCandidateValidation.Outcome.UNRESOLVED,
                "The other repository cannot be read from this run", ImmutableList.of(), "", Optional.empty(), Optional.empty(), Optional.empty());
        ReviewValidation report = new ReviewValidation(1, ImmutableList.of(supported, unresolved), coverage(), ImmutableList.of(), ImmutableList.of(finding.id()),
                "Select the supported defect", ImmutableList.of(), Optional.empty());
        fixture.store.updateRun(validating.replaceCurrentStep(validating.currentStep().orElseThrow().withValidation(report), NOW));
        settleCurrentTurn(fixture, validating);

        fixture.service.reconcile(validating.reviewId());

        ReviewRun accepted = fixture.store.findRun(validating.id()).orElseThrow();
        assertThat(accepted.state()).isEqualTo(ReviewRun.State.ACCEPTED);
        assertThat(accepted.steps()).hasSize(2);
        assertThat(fixture.store.findReview(validating.reviewId()).orElseThrow().latestCompletedRunId()).contains(validating.id());
        assertThat(ReviewSelection.selected(finding, fixture.store.listRuns(validating.reviewId()))).isTrue();
        verify(fixture.turns, times(2)).start(any(StartAgentTurnCommand.class));
    }

    @Test
    void aPointSetAsideBecomesACommentOrIsDropped()
    {
        ReviewRun validating = beginCandidateValidation(fixture, ImmutableList.of("The depth limit is unnamed", "The commit message gives no reason", "The parser may leak"));
        ReviewAnchor lines = new ReviewAnchor("src/App.java", "RIGHT", 4, 4, ImmutableList.of("int depth = 3;"), ImmutableList.of(4));
        ReviewCandidateValidation named = new ReviewCandidateValidation(1, ReviewCandidateValidation.Outcome.REJECTED, "Only style", ImmutableList.of("E1"), "",
                Optional.empty(), Optional.empty(), Optional.empty(), Optional.of(ReviewCandidateValidation.Reason.STYLE), Optional.empty(),
                Optional.of(new ReviewAside(Optional.of(lines), "Name the 3, as MAX_DEPTH.", "It appears once.")));
        ReviewCandidateValidation message = new ReviewCandidateValidation(2, ReviewCandidateValidation.Outcome.REJECTED, "Costs little", ImmutableList.of("E1"), "",
                Optional.empty(), Optional.empty(), Optional.empty(), Optional.of(ReviewCandidateValidation.Reason.SMALL_COST), Optional.empty(),
                Optional.of(new ReviewAside(Optional.empty(), "Say why in the commit message.", "The title already names the change.")));
        ReviewCandidateValidation disproved = new ReviewCandidateValidation(3, ReviewCandidateValidation.Outcome.REJECTED, "The owner closes it", ImmutableList.of("E1"), "",
                Optional.empty(), Optional.empty(), Optional.empty());
        ReviewValidation report = new ReviewValidation(1, ImmutableList.of(named, message, disproved), coverage(), ImmutableList.of(), ImmutableList.of(),
                "Nothing to select", ImmutableList.of(), Optional.empty());
        fixture.store.updateRun(validating.replaceCurrentStep(validating.currentStep().orElseThrow().withValidation(report), NOW));
        settleCurrentTurn(fixture, validating);
        fixture.service.reconcile(validating.reviewId());
        String reviewId = validating.reviewId();

        assertThatThrownBy(() -> fixture.findings.takeAside(reviewId, validating.id(), 3, true)).isInstanceOf(ReviewNotFoundException.class);
        assertThatThrownBy(() -> fixture.findings.takeAside(reviewId, "older-run", 1, true)).isInstanceOf(ReviewConflictException.class)
                .hasMessageContaining("newer round");

        ReviewFinding kept = fixture.findings.takeAside(reviewId, validating.id(), 1, true);
        assertThat(kept.state()).isEqualTo(ReviewFinding.State.OPEN);
        assertThat(kept.origin()).isEqualTo(ReviewFinding.Origin.DISCUSSION);
        assertThat(kept.title()).isEqualTo("Nit: Name the 3, as MAX_DEPTH.");
        assertThat(kept.body()).isEqualTo("Name the 3, as MAX_DEPTH.");
        assertThat(kept.anchor()).contains(lines);
        assertThat(fixture.findings.takeAside(reviewId, validating.id(), 1, false)).isEqualTo(kept);

        ReviewFinding dropped = fixture.findings.takeAside(reviewId, validating.id(), 2, false);
        assertThat(dropped.state()).isEqualTo(ReviewFinding.State.RESOLVED);
        assertThat(dropped.stateReason()).contains(ReviewFinding.DROPPED);
        assertThat(dropped.anchor()).isEmpty();
        assertThat(fixture.findings.takeAside(reviewId, validating.id(), 2, true)).isEqualTo(dropped);
        assertThat(fixture.store.listFindings(reviewId)).hasSize(2);
        assertThat(ReviewFindingService.asideTitle("x".repeat(120))).hasSize(105).endsWith("…");
    }

    @Test
    void reportedIncompleteCoverageStopsWithoutSpendingAnEvidenceRound()
    {
        ReviewRun validating = beginCandidateValidation(fixture);
        submitCandidateValidation(fixture, validating, ReviewCandidateValidation.Outcome.UNRESOLVED);

        fixture.service.reconcile(validating.reviewId());

        ReviewRun incomplete = fixture.store.findRun(validating.id()).orElseThrow();
        assertThat(incomplete.state()).isEqualTo(ReviewRun.State.INCOMPLETE);
        assertThat(incomplete.steps()).hasSize(2);
        assertThat(incomplete.outcome()).contains("The review has unresolved candidates or incomplete coverage");
        verify(fixture.turns, times(2)).start(any(StartAgentTurnCommand.class));
    }

    @Test
    void validationCanRequestInvestigationOfANewCandidate()
    {
        String reviewId = fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(), Optional.empty()).review().id();
        ReviewRun validating = beginValidation(fixture, fixture.store.listRuns(reviewId).getLast());
        ReviewEvidence evidence = new ReviewEvidence("E1", "src/App.java", "frozen head", "new Parser()", "allocation");
        ReviewValidation report = new ReviewValidation(1, ImmutableList.of(candidate(ReviewCandidateValidation.Outcome.NEEDS_EVIDENCE)),
                new ReviewCoverage(false, ImmutableList.of("New parser ownership concern"), ImmutableList.of(), NOW),
                ImmutableList.of(discoveryCandidate(1, "The parser may leak")), ImmutableList.of(), "Selection recorded", ImmutableList.of(), Optional.empty());
        fixture.store.updateRun(validating.withEvidence("E1", evidence, NOW)
                .replaceCurrentStep(validating.currentStep().orElseThrow().withValidation(report), NOW));
        settleCurrentTurn(fixture, validating);

        fixture.service.reconcile(reviewId);

        ReviewRun collecting = fixture.store.findRun(validating.id()).orElseThrow();
        assertThat(collecting.currentStep().orElseThrow().kind()).isEqualTo(ReviewStep.Kind.COLLECT_EVIDENCE);
        assertThat(collecting.steps().get(1).validation().orElseThrow().newCandidates()).extracting(value -> value.hypothesis()).containsExactly("The parser may leak");
        assertThat(fixture.store.findReview(reviewId).orElseThrow().latestCompletedRunId()).isEmpty();
    }

    @Test
    void aSavedEvidenceResponseWaitsForItsOwnTurnToComplete()
    {
        ReviewRun validating = beginCandidateValidation(fixture);
        submitCandidateValidation(fixture, validating, ReviewCandidateValidation.Outcome.NEEDS_EVIDENCE);
        fixture.service.reconcile(validating.reviewId());
        ReviewRun collecting = fixture.store.findRun(validating.id()).orElseThrow();
        finishEvidenceCollection(fixture, collecting, Optional.empty());
        TurnId evidenceTurn = TurnId.valueOf(collecting.turnIds().getLast());
        AgentTurn accepted = fixture.acceptedTurns.get(collecting.currentStep().orElseThrow().key(collecting.id()));
        when(fixture.turns.get(evidenceTurn)).thenReturn(accepted);

        fixture.service.reconcile(validating.reviewId());

        assertThat(fixture.store.findRun(validating.id()).orElseThrow().currentStep().orElseThrow().kind()).isEqualTo(ReviewStep.Kind.COLLECT_EVIDENCE);
        verify(fixture.turns, times(3)).start(any(StartAgentTurnCommand.class));
        settleCurrentTurn(fixture, collecting);
        fixture.service.reconcile(validating.reviewId());
        verify(fixture.turns, times(4)).start(any(StartAgentTurnCommand.class));
    }

    @ParameterizedTest
    @ValueSource(strings = {"revision", "withdrawn", "outdated", "head"})
    void changedFindingCannotReuseAnEarlierValidation(String change)
    {
        ReviewRun validating = beginCandidateValidation(fixture);
        ReviewFinding finding = fixture.store.insertFinding(finding("finding-1", validating.reviewId(), validating.id(), 1, ReviewFinding.State.OPEN));
        ReviewCandidateValidation candidate = new ReviewCandidateValidation(1, ReviewCandidateValidation.Outcome.SUPPORTED, "The owner never closes the parser",
                ImmutableList.of("E1"), "No caller cleanup exists", Optional.of(finding.id()), Optional.of(finding.revision()), Optional.empty());
        ReviewValidation report = new ReviewValidation(1, ImmutableList.of(candidate), coverage(), ImmutableList.of(),
                candidate.findingId().stream().collect(toImmutableList()), "Select the supported defect", ImmutableList.of(), Optional.empty());
        fixture.store.updateRun(validating.replaceCurrentStep(validating.currentStep().orElseThrow().withValidation(report), NOW).withCoverage(coverage(), NOW));
        fixture.store.updateFinding(switch (change) {
            case "revision" -> finding.revised("Different claim", "Different behavior", Optional.empty(), Optional.empty(), finding.anchor(), ImmutableList.of(),
                    validating.headSha(), NOW);
            case "withdrawn" -> finding.withState(ReviewFinding.State.WITHDRAWN, Optional.of("The caller handles this case"), NOW);
            case "outdated" -> finding.pendingReassessment(NOW);
            case "head" -> finding.carried(finding.anchor(), NEW_HEAD, NOW);
            default -> throw new IllegalArgumentException("Unknown finding change: " + change);
        });
        settleCurrentTurn(fixture, validating);

        fixture.service.reconcile(validating.reviewId());

        ReviewRun repairing = fixture.store.findRun(validating.id()).orElseThrow();
        assertThat(repairing.state()).isEqualTo(ReviewRun.State.RUNNING);
        assertThat(repairing.steps().get(1).validation()).contains(report);
        assertThat(repairing.currentStep().orElseThrow().number()).isEqualTo(3);
        assertThat(repairing.currentStep().orElseThrow().repair()).isTrue();
        assertThat(repairing.currentStep().orElseThrow().sealed()).isFalse();
        assertThat(fixture.store.findReview(validating.reviewId()).orElseThrow().latestCompletedRunId()).isEmpty();
        verify(fixture.turns, times(3)).start(any(StartAgentTurnCommand.class));
    }

    @Test
    void unavailableOptionalTestsDoNotPreventAcceptingAValidatedFinding()
    {
        ReviewRun validating = beginCandidateValidation(fixture);
        ReviewFinding finding = fixture.store.insertFinding(finding("finding-1", validating.reviewId(), validating.id(), 1, ReviewFinding.State.OPEN));
        ReviewCandidateValidation candidate = new ReviewCandidateValidation(1, ReviewCandidateValidation.Outcome.SUPPORTED, "The owner never closes the parser",
                ImmutableList.of("E1"), "No caller cleanup exists", Optional.of(finding.id()), Optional.of(finding.revision()), Optional.empty());
        ReviewCoverage coverage = new ReviewCoverage(true, ImmutableList.of(), ImmutableList.of("Cloud database tests unavailable without credentials"), NOW);
        ReviewValidation report = new ReviewValidation(1, ImmutableList.of(candidate), coverage, ImmutableList.of(), ImmutableList.of(finding.id()), "Select the supported defect",
                ImmutableList.of(), Optional.empty());
        fixture.store.updateRun(validating.replaceCurrentStep(validating.currentStep().orElseThrow().withValidation(report), NOW));
        settleCurrentTurn(fixture, validating);

        fixture.service.reconcile(validating.reviewId());
        fixture.service.reconcile(validating.reviewId());

        ReviewRun accepted = fixture.store.findRun(validating.id()).orElseThrow();
        assertThat(accepted.state()).isEqualTo(ReviewRun.State.ACCEPTED);
        assertThat(accepted.coverage()).contains(coverage);
        assertThat(accepted.currentStep().orElseThrow().validation()).contains(report);
        assertThat(fixture.store.findReview(validating.reviewId()).orElseThrow().latestCompletedRunId()).contains(validating.id());
        assertThat(fixture.store.findReview(validating.reviewId()).orElseThrow().followUpPaused()).isFalse();
        assertThat(fixture.store.findFinding(finding.id())).contains(finding);
        assertThat(accepted.steps()).hasSize(2);
        verify(fixture.turns, times(2)).start(any(StartAgentTurnCommand.class));
    }

    @Test
    void validationCannotAcceptAnEarlierInvestigationRevision()
    {
        ReviewRun validating = beginCandidateValidation(fixture);
        submitCandidateValidation(fixture, validating, ReviewCandidateValidation.Outcome.NEEDS_EVIDENCE);
        fixture.service.reconcile(validating.reviewId());
        ReviewRun collecting = fixture.store.findRun(validating.id()).orElseThrow();
        finishEvidenceCollection(fixture, collecting, Optional.empty());
        fixture.service.reconcile(validating.reviewId());
        ReviewRun revalidating = fixture.store.findRun(validating.id()).orElseThrow();
        ReviewCandidateValidation candidate = candidate(ReviewCandidateValidation.Outcome.REJECTED);
        fixture.store.updateRun(revalidating.replaceCurrentStep(revalidating.currentStep().orElseThrow()
                .withValidation(new ReviewValidation(1, ImmutableList.of(candidate), coverage(), ImmutableList.of(),
                        ImmutableList.of(), "No supported findings", ImmutableList.of(), Optional.empty())), NOW));
        settleCurrentTurn(fixture, revalidating);

        fixture.service.reconcile(validating.reviewId());

        ReviewRun repairing = fixture.store.findRun(validating.id()).orElseThrow();
        assertThat(repairing.state()).isEqualTo(ReviewRun.State.RUNNING);
        assertThat(repairing.currentStep().orElseThrow().repair()).isTrue();
        assertThat(repairing.currentStep().orElseThrow().number()).isEqualTo(5);
        assertThat(fixture.store.findReview(validating.reviewId()).orElseThrow().latestCompletedRunId()).isEmpty();
        submitCandidateValidation(fixture, repairing, ReviewCandidateValidation.Outcome.REJECTED);
        fixture.service.reconcile(validating.reviewId());

        assertThat(fixture.store.findRun(validating.id()).orElseThrow().state()).isEqualTo(ReviewRun.State.ACCEPTED);
    }

    @Test
    void partialCoveragePreservesTheLastSuccessfulBaselineWithoutRepair()
    {
        String reviewId = fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(), Optional.empty()).review().id();
        ReviewRun baseline = beginValidation(fixture, fixture.store.listRuns(reviewId).getLast());
        completeCleanReview(fixture, baseline);
        fixture.service.reconcile(reviewId);
        pushLines(fixture, NEW_HEAD, ReviewNewLines.LIMIT + 1);
        fixture.service.update(reviewId);
        ReviewRun validating = beginValidation(fixture, fixture.store.listRuns(reviewId).getLast());
        fixture.store.updateRun(validating.withCoverage(new ReviewCoverage(false, ImmutableList.of("The parser integration path was not reviewed"),
                ImmutableList.of("Cloud tests unavailable without credentials"), NOW), NOW));
        TurnId validation = TurnId.valueOf(validating.turnIds().getLast());
        when(fixture.turns.get(validation)).thenReturn(settledTurn(validation, TurnState.COMPLETED, Optional.empty()));

        fixture.service.reconcile(reviewId);

        ReviewRun incomplete = fixture.store.findRun(validating.id()).orElseThrow();
        assertThat(incomplete.state()).isEqualTo(ReviewRun.State.INCOMPLETE);
        assertThat(incomplete.completionRepairUsed()).isFalse();
        assertThat(incomplete.investigation()).isPresent();
        assertThat(fixture.store.findReview(reviewId).orElseThrow().latestCompletedRunId()).contains(baseline.id());
        assertThat(fixture.store.findReview(reviewId).orElseThrow().followUpPaused()).isTrue();
        verify(fixture.turns, times(4)).start(any(StartAgentTurnCommand.class));

        fixture.service.resume(reviewId);

        ReviewRun retry = fixture.store.listRuns(reviewId).getLast();
        assertThat(retry.scope()).isEqualTo(ReviewRun.Scope.FULL);
        assertThat(retry.priorHeadSha()).contains(HEAD);
        assertThat(retry.headSha()).isEqualTo(NEW_HEAD);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void anExplicitInvestigationOmissionStopsBeforeValidationOrRepair(boolean paused)
    {
        String reviewId = fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(), Optional.empty()).review().id();
        ReviewRun run = fixture.store.listRuns(reviewId).getLast();
        fixture.store.updateRun(run
                .withCoverage(new ReviewCoverage(false, ImmutableList.of("The required source is unavailable"), ImmutableList.of(), NOW), NOW));
        when(fixture.turns.get(TURN_ONE)).thenReturn(settledTurn(TURN_ONE, TurnState.COMPLETED, Optional.empty()));
        if (paused) {
            fixture.service.stop(reviewId);
        }

        fixture.service.reconcile(reviewId);

        ReviewRun incomplete = fixture.store.findRun(run.id()).orElseThrow();
        assertThat(incomplete.state()).isEqualTo(ReviewRun.State.INCOMPLETE);
        assertThat(incomplete.currentStep().map(ReviewStep::kind)).isNotEqualTo(Optional.of(ReviewStep.Kind.VALIDATE));
        assertThat(incomplete.completionRepairUsed()).isFalse();
        assertThat(fixture.store.findReview(reviewId).orElseThrow().latestCompletedRunId()).isEmpty();
        assertThat(fixture.store.findReview(reviewId).orElseThrow().followUpPaused()).isTrue();
        verify(fixture.turns, times(1)).start(any(StartAgentTurnCommand.class));
    }

    @Test
    void completedReviewWaitsForItsRecoveryClaimBeforeBecomingAnAcceptedBaseline()
    {
        String reviewId = fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(), Optional.empty()).review().id();
        ReviewRun run = fixture.store.listRuns(reviewId).getLast();
        ReviewRun validating = beginValidation(fixture, run);
        completeCleanReview(fixture, validating);
        when(fixture.tasks.get(TASK_ID)).thenReturn(idleTask().claimWorktreeMutation(WorktreeMutationClaim.recovery("pending-cleanup", NOW), NOW));

        fixture.service.reconcile(reviewId);
        fixture.service.resume(reviewId);

        assertThat(fixture.store.listRuns(reviewId).getLast().state()).isEqualTo(ReviewRun.State.RUNNING);
        assertThat(fixture.store.findReview(reviewId).orElseThrow().latestCompletedRunId()).isEmpty();
        when(fixture.tasks.get(TASK_ID)).thenReturn(idleTask());
        fixture.service.reconcile(reviewId);

        assertThat(fixture.store.listRuns(reviewId).getLast().state()).isEqualTo(ReviewRun.State.ACCEPTED);
        assertThat(fixture.store.findReview(reviewId).orElseThrow().latestCompletedRunId()).contains(run.id());
        verify(fixture.turns, times(2)).start(any(StartAgentTurnCommand.class));
    }

    @Test
    void recoveryPreservesTheReviewAndRequiresAnAcceptedBaselineBeforeIncrementalReview()
    {
        String reviewId = fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(), Optional.empty()).review().id();
        ReviewRun original = fixture.store.listRuns(reviewId).getLast();
        fixture.store.updateRun(original.withCoverage(coverage(), NOW));
        ReviewFinding originalFinding = fixture.store.insertFinding(finding("finding-1", reviewId, original.id(), 1, ReviewFinding.State.OPEN));
        when(fixture.tasks.get(TASK_ID)).thenReturn(idleTask().claimWorktreeMutation(WorktreeMutationClaim.recovery("old-launch", NOW), NOW));
        when(fixture.turns.get(TURN_ONE)).thenReturn(settledTurn(TURN_ONE, TurnState.INTERRUPTED, Optional.of("Cleanup unverified")));
        fixture.service.reconcile(reviewId);

        fixture.service.resume(reviewId);
        verify(fixture.turns, times(1)).start(any(StartAgentTurnCommand.class));
        assertThat(fixture.store.findReview(reviewId).orElseThrow().latestCompletedRunId()).isEmpty();

        // Runtime recovery releases the claim; it does not turn the interrupted review into an accepted baseline.
        when(fixture.tasks.get(TASK_ID)).thenReturn(idleTask());
        AgentReviewProjection resumed = fixture.service.resume(reviewId);
        ReviewRun baseline = fixture.store.listRuns(reviewId).getLast();
        assertThat(resumed.review().taskId()).isEqualTo(TASK_ID.toString());
        assertThat(baseline.scope()).isEqualTo(ReviewRun.Scope.FULL);
        assertThat(baseline.priorHeadSha()).isEmpty();
        assertThat(fixture.store.listRuns(reviewId).getFirst().state()).isEqualTo(ReviewRun.State.FAILED);
        assertThat(fixture.store.findFinding(originalFinding.id()).orElseThrow().outdated()).isTrue();
        assertThat(fixture.store.findReview(reviewId).orElseThrow().latestCompletedRunId()).isEmpty();

        ReviewEvidence evidence = new ReviewEvidence("E1", "src/App.java", "frozen head", "Parser state is reset", "The original trigger remains");
        ReviewFinding mapped = fixture.store.findFinding(originalFinding.id()).orElseThrow();
        ReviewFinding revalidated = mapped.revised(mapped.title(), mapped.body(), Optional.empty(), mapped.severity(), mapped.anchor(), ImmutableList.of(evidence),
                baseline.headSha(), NOW);
        fixture.store.updateFinding(revalidated);
        ReviewRun evidenced = fixture.store.updateRun(baseline.withEvidence("E1", evidence, NOW));
        ReviewInvestigation assessment = new ReviewInvestigation("Parser lifetime", ImmutableList.of("src/App.java"), ImmutableList.of("E1"),
                ImmutableList.of(discoveryCandidate(1, "Does the earlier finding still hold?", Optional.of(revalidated.id()))),
                ImmutableList.of(), ImmutableList.of(), Optional.empty(), perspectives(), Optional.empty());
        ReviewRun validating = beginValidation(fixture, evidenced, assessment);
        ReviewCandidateValidation supported = new ReviewCandidateValidation(1, ReviewCandidateValidation.Outcome.SUPPORTED,
                "The original trigger and contract still hold", ImmutableList.of("E1"), "No counterexample found",
                Optional.of(revalidated.id()), Optional.of(revalidated.revision()), Optional.empty());
        ReviewValidation report = new ReviewValidation(1, ImmutableList.of(supported), coverage(), ImmutableList.of(), ImmutableList.of(), "Selection recorded",
                ImmutableList.of(), Optional.empty());
        fixture.store.updateRun(validating.withCoverage(coverage(), NOW)
                .replaceCurrentStep(validating.currentStep().orElseThrow().withValidation(report), NOW));
        settleCurrentTurn(fixture, validating);
        fixture.service.reconcile(reviewId);
        assertThat(fixture.store.findReview(reviewId).orElseThrow().latestCompletedRunId()).contains(baseline.id());

        when(fixture.pullRequests.findHeadSha(fixture.route)).thenReturn(Optional.of(NEW_HEAD));
        when(fixture.git.run(REPOSITORY, "rev-parse", "--verify", "refs/shifting/review/" + NUMBER + "^{commit}")).thenReturn(ok(NEW_HEAD));
        when(fixture.git.run(REPOSITORY, "merge-base", NEW_HEAD, BASE_SHA)).thenReturn(ok(MERGE_BASE));
        when(fixture.git.run(REPOSITORY, "log", "--reverse", GitText.format("%H", "%an", "%s"), MERGE_BASE + ".." + NEW_HEAD))
                .thenReturn(ok(FIELD + NEW_HEAD + FIELD + "Alice" + FIELD + "Address review\n"));
        when(fixture.git.run(REPOSITORY, "merge-base", "--is-ancestor", HEAD, NEW_HEAD)).thenReturn(ok(""));
        when(fixture.worktrees.inspect(taskWorktree())).thenReturn(new WorktreeSnapshot(taskWorktree(), NEW_HEAD, false, false, false));
        when(fixture.pullRequests.getValidatedPullRequestDiffFiles(fixture.route, NEW_HEAD))
                .thenReturn(ImmutableList.of(new DiffFile("src/App.java", "modified", 1, 0, "@@ -1,2 +11,3 @@\n context\n+added\n")));
        ReviewFinding settled = fixture.store.findFinding(originalFinding.id()).orElseThrow();

        fixture.service.update(reviewId);

        ReviewRun incremental = fixture.store.listRuns(reviewId).getLast();
        assertThat(incremental.scope()).isEqualTo(ReviewRun.Scope.INCREMENTAL);
        assertThat(incremental.priorHeadSha()).contains(HEAD);
        assertThat(incremental.headSha()).isEqualTo(NEW_HEAD);
        // The finding stays as it was, and can still be posted, until the new lines are read.
        assertThat(fixture.store.listFindings(reviewId)).containsExactly(settled);
        assertThat(settled.outdated()).isFalse();
        verify(fixture.tasks, times(1)).create(any(CreateAgentTaskCommand.class));
        verify(fixture.completions, never()).complete(any(CompleteAgentTaskCommand.class));
    }

    @Test
    void aNewerBaseTipWithTheSameHeadAndMergeBaseIsNotAChange()
    {
        String reviewId = fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(), Optional.empty()).review().id();
        ReviewRun first = fixture.store.listRuns(reviewId).getFirst();
        completeCleanReview(fixture, beginValidation(fixture, first));
        fixture.service.reconcile(reviewId);
        ReviewFinding finding = fixture.store.insertFinding(finding("finding-1", reviewId, first.id(), 1, ReviewFinding.State.OPEN));
        String newerBase = "3".repeat(40);
        when(fixture.git.run(REPOSITORY, "rev-parse", "--verify", "refs/remotes/origin/main^{commit}")).thenReturn(ok(newerBase));
        when(fixture.git.run(REPOSITORY, "merge-base", HEAD, newerBase)).thenReturn(ok(MERGE_BASE));

        fixture.service.update(reviewId);

        assertThat(fixture.store.listRuns(reviewId)).hasSize(1);
        assertThat(fixture.store.findFinding(finding.id())).contains(finding);
        verify(fixture.turns, times(2)).start(any());
    }

    @Test
    void aNewPushReviewsOnlyItsCommitsWhenTheBaseTipAlsoMoved()
    {
        String reviewId = fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(), Optional.empty()).review().id();
        completeCleanReview(fixture, beginValidation(fixture, fixture.store.listRuns(reviewId).getFirst()));
        fixture.service.reconcile(reviewId);
        pushHead(fixture, NEW_HEAD);
        String newerBase = "3".repeat(40);
        when(fixture.git.run(REPOSITORY, "rev-parse", "--verify", "refs/remotes/origin/main^{commit}")).thenReturn(ok(newerBase));
        when(fixture.git.run(REPOSITORY, "merge-base", NEW_HEAD, newerBase)).thenReturn(ok(MERGE_BASE));
        when(fixture.git.run(REPOSITORY, "merge-base", "--is-ancestor", HEAD, NEW_HEAD)).thenReturn(ok(""));
        when(fixture.worktrees.inspect(taskWorktree())).thenReturn(new WorktreeSnapshot(taskWorktree(), NEW_HEAD, false, false, false));

        fixture.service.update(reviewId);

        ReviewRun updated = fixture.store.listRuns(reviewId).getLast();
        assertThat(updated.headSha()).isEqualTo(NEW_HEAD);
        assertThat(updated.baseSha()).isEqualTo(newerBase);
        assertThat(updated.scope()).isEqualTo(ReviewRun.Scope.INCREMENTAL);
        assertThat(updated.priorHeadSha()).contains(HEAD);
    }

    @Test
    void reopeningAResolvedFindingCanStartExplicitReassessmentAtTheSameHeadAndBase()
    {
        String reviewId = fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(), Optional.empty()).review().id();
        ReviewRun first = fixture.store.listRuns(reviewId).getFirst();
        completeCleanReview(fixture, beginValidation(fixture, first));
        fixture.service.reconcile(reviewId);
        ReviewFinding finding = fixture.store.insertFinding(finding("finding-1", reviewId, first.id(), 1, ReviewFinding.State.OPEN));
        fixture.findings.resolveFinding(reviewId, finding.id(), finding.version(), "Addressed locally");
        String newerBase = "3".repeat(40);
        String rewrittenMergeBase = "4".repeat(40);
        when(fixture.git.run(REPOSITORY, "rev-parse", "--verify", "refs/remotes/origin/main^{commit}")).thenReturn(ok(newerBase));
        when(fixture.git.run(REPOSITORY, "merge-base", HEAD, newerBase)).thenReturn(ok(rewrittenMergeBase));
        when(fixture.git.run(REPOSITORY, "log", "--reverse", GitText.format("%H", "%an", "%s"), rewrittenMergeBase + ".." + HEAD))
                .thenReturn(ok(FIELD + HEAD + FIELD + "Alice" + FIELD + "Fix the parser\n"));

        fixture.service.update(reviewId);
        ReviewRun second = fixture.store.listRuns(reviewId).getLast();
        ReviewFinding resolved = fixture.store.findFinding(finding.id()).orElseThrow();
        assertThat(resolved.state()).isEqualTo(ReviewFinding.State.RESOLVED);
        assertThat(resolved.outdated()).isTrue();
        completeCleanReview(fixture, beginValidation(fixture, second));
        fixture.service.reconcile(reviewId);
        assertThat(fixture.store.findRun(second.id()).orElseThrow().state()).isEqualTo(ReviewRun.State.ACCEPTED);

        ReviewFinding reopened = fixture.findings.reopenFinding(reviewId, finding.id(), resolved.version());
        assertThat(reopened.outdated()).isTrue();
        assertThat(fixture.store.listRuns(reviewId)).hasSize(2);

        fixture.service.update(reviewId);

        ReviewRun reassessment = fixture.store.listRuns(reviewId).getLast();
        assertThat(fixture.store.listRuns(reviewId)).hasSize(3);
        assertThat(reassessment.id()).isNotEqualTo(second.id());
        assertThat(reassessment.headSha()).isEqualTo(HEAD);
        assertThat(reassessment.baseSha()).isEqualTo(newerBase);
        assertThat(reassessment.scope()).isEqualTo(ReviewRun.Scope.FULL);
        assertThat(fixture.store.findFinding(finding.id()).orElseThrow().outdated()).isTrue();
    }

    @Test
    void reconcileSpendsTheRepairBudgetOnAMissingCoverageRecord()
    {
        String reviewId = fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(), Optional.empty()).review().id();
        ReviewRun run = fixture.store.listRuns(reviewId).getLast();
        beginValidation(fixture, run);
        when(fixture.turns.get(TURN_TWO)).thenReturn(settledTurn(TURN_TWO, TurnState.COMPLETED, Optional.empty()));

        fixture.service.reconcile(reviewId);

        ReviewRun repairing = fixture.store.listRuns(reviewId).getLast();
        assertThat(repairing.state()).isEqualTo(ReviewRun.State.RUNNING);
        assertThat(repairing.completionRepairUsed()).isTrue();
        assertThat(repairing.turnIds()).hasSize(3).startsWith(TURN_ONE.toString(), TURN_TWO.toString());
        assertThat(fixture.store.findReview(reviewId).orElseThrow().latestCompletedRunId()).isEmpty();

        ArgumentCaptor<StartAgentTurnCommand> started = ArgumentCaptor.forClass(StartAgentTurnCommand.class);
        verify(fixture.turns, times(3)).start(started.capture());
        assertThat(started.getValue().message()).isEqualTo(untyped(ReviewPrompts.stepRequest(repairing)));
        assertThat(started.getValue().idempotencyKey()).isEqualTo("review-step:" + run.id() + ":2:repair");
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void reconcileMarksARunIncompleteOnceTheRepairBudgetIsSpent(boolean paused)
    {
        String reviewId = fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(), Optional.empty()).review().id();
        ReviewRun run = fixture.store.listRuns(reviewId).getLast();
        ReviewRun validating = beginValidation(fixture, run);
        AgentTurn repair = fixture.turns.start(new StartAgentTurnCommand(TASK_ID, typed("Repair coverage"), ImmutableList.of(), "review-step:" + run.id() + ":2:repair"));
        fixture.store.updateRun(validating.replaceCurrentStep(validating.currentStep().orElseThrow().forRepair(), NOW)
                .withCompletionRepairUsed(NOW).withTurn(repair.id().toString(), NOW));
        when(fixture.turns.get(repair.id())).thenReturn(settledTurn(repair.id(), TurnState.COMPLETED, Optional.empty()));
        if (paused) {
            fixture.service.stop(reviewId);
            fixture.service.reconcile(reviewId);

            assertThat(fixture.store.findRun(run.id()).orElseThrow().state()).isEqualTo(ReviewRun.State.RUNNING);
            verify(fixture.turns, times(3)).start(any(StartAgentTurnCommand.class));
            fixture.store.updateReview(fixture.store.findReview(reviewId).orElseThrow().withFollowUpPaused(false, NOW));
        }

        fixture.service.reconcile(reviewId);

        ReviewRun incomplete = fixture.store.listRuns(reviewId).getLast();
        assertThat(incomplete.state()).isEqualTo(ReviewRun.State.INCOMPLETE);
        assertThat(incomplete.outcome()).contains("The agent stopped before saving a complete review report");
        assertThat(fixture.store.findReview(reviewId).orElseThrow().latestCompletedRunId()).isEmpty();
        verify(fixture.turns, times(3)).start(any(StartAgentTurnCommand.class));

        fixture.service.resume(reviewId);

        ReviewRun retry = fixture.store.listRuns(reviewId).getLast();
        assertThat(retry.id()).isNotEqualTo(incomplete.id());
        assertThat(retry.headSha()).isEqualTo(incomplete.headSha());
        assertThat(retry.completionRepairUsed()).isFalse();
        assertThat(fixture.store.findReview(reviewId).orElseThrow().followUpPaused()).isFalse();
        completeCleanReview(fixture, beginValidation(fixture, retry));
        fixture.service.reconcile(reviewId);

        assertThat(fixture.store.findRun(retry.id()).orElseThrow().state()).isEqualTo(ReviewRun.State.ACCEPTED);
        assertThat(fixture.store.findReview(reviewId).orElseThrow().latestCompletedRunId()).contains(retry.id());
        assertThat(fixture.store.findRun(incomplete.id()).orElseThrow().state()).isEqualTo(ReviewRun.State.INCOMPLETE);
    }

    @Test
    void reconcileStopsTheRunAndPausesFollowUpForACancelledTurn()
    {
        String reviewId = fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(), Optional.empty()).review().id();
        when(fixture.turns.get(TURN_ONE)).thenReturn(settledTurn(TURN_ONE, TurnState.CANCELLED, Optional.of("Stopped")));

        fixture.service.reconcile(reviewId);

        ReviewRun stopped = fixture.store.listRuns(reviewId).getLast();
        assertThat(stopped.state()).isEqualTo(ReviewRun.State.STOPPED);
        assertThat(stopped.outcome()).contains("Stopped by the user");
        assertThat(fixture.store.findReview(reviewId).orElseThrow().followUpPaused()).isTrue();
        verify(fixture.turns, times(1)).start(any(StartAgentTurnCommand.class));
    }

    @ParameterizedTest
    @EnumSource(value = TurnState.class, names = {"FAILED", "INTERRUPTED"})
    void aKnownInterruptedTurnContinuesTheSameFrozenReviewAfterCleanup(TurnState state)
    {
        String reviewId = fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(), Optional.empty()).review().id();
        ReviewRun run = fixture.store.listRuns(reviewId).getLast();
        AgentTurn failed = AgentTurn.accepted(TURN_ONE, TASK_ID, run.currentStep().orElseThrow().key(run.id()), SETTINGS, NOW)
                .markDeliveryStarted(NOW).running(new ProviderTurnRef("provider-turn"), Optional.empty())
                .finish(state, AgentMetrics.empty(), Optional.of("Connection lost"), NOW);
        when(fixture.turns.get(TURN_ONE)).thenReturn(failed);
        when(fixture.tasks.get(TASK_ID)).thenReturn(idleTask().claimWorktreeMutation(WorktreeMutationClaim.recovery("cleanup", NOW), NOW));
        fixture.service.reconcile(reviewId);
        verify(fixture.turns, times(1)).start(any(StartAgentTurnCommand.class));

        pushHead(fixture, NEW_HEAD);
        fixture.service.observeHead(12L, NEW_HEAD);
        when(fixture.tasks.get(TASK_ID)).thenReturn(idleTask());
        fixture.service.reconcile(reviewId);
        fixture.service.reconcile(reviewId);

        ReviewRun continuing = fixture.store.findRun(run.id()).orElseThrow();
        assertThat(continuing.state()).isEqualTo(ReviewRun.State.RUNNING);
        assertThat(continuing.headSha()).isEqualTo(HEAD);
        assertThat(continuing.currentStep().orElseThrow().repair()).isTrue();
        verify(fixture.turns, times(2)).start(any(StartAgentTurnCommand.class));
        completeCleanReview(fixture, beginValidation(fixture, continuing));
        fixture.service.reconcile(reviewId);
        assertThat(fixture.store.listRuns(reviewId)).hasSize(1);
        assertThat(fixture.store.findRun(run.id()).orElseThrow().state()).isEqualTo(ReviewRun.State.ACCEPTED);
        verify(fixture.turns, never()).synchronizeWorktree(any(), anyLong(), any());
    }

    @ParameterizedTest
    @EnumSource(value = TurnState.class, names = {"INTERRUPTED", "COMPLETED"})
    void aRestartGivesAnUnfinishedInvestigationAnotherSecondReader(TurnState state)
    {
        // Either the investigation was cut off, or it had ended and waited for the leads.
        boolean cutOff = state == TurnState.INTERRUPTED;
        String reviewId = fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(), Optional.empty()).review().id();
        ReviewRun run = fixture.store.listRuns(reviewId).getLast();
        ReviewRun checked = run
                .withCheck(new ReviewCandidateCheck("1", ReviewCandidateCheck.Outcome.LEFT, "Only a run shows it", ImmutableList.of(), Optional.empty(), Optional.empty()), NOW)
                .withCheck(new ReviewCandidateCheck("L1", ReviewCandidateCheck.Outcome.LEFT, "Only a run shows it", ImmutableList.of(), Optional.empty(), Optional.empty()), NOW);
        fixture.store.updateRun(cutOff ? checked : sealInvestigation(checked.withInvestigation(investigation(), NOW)));
        when(fixture.turns.get(TURN_ONE)).thenReturn(AgentTurn.accepted(TURN_ONE, TASK_ID, run.currentStep().orElseThrow().key(run.id()), SETTINGS, NOW)
                .markDeliveryStarted(NOW).running(new ProviderTurnRef("provider-turn"), Optional.empty())
                .finish(state, AgentMetrics.empty(), cutOff ? Optional.of("Stopped") : Optional.empty(), NOW));
        when(fixture.sweeps.lost(reviewId, run.id())).thenReturn(true);
        doAnswer(invocation -> {
            when(fixture.sweeps.lost(reviewId, run.id())).thenReturn(false);
            when(fixture.sweeps.pending(reviewId, run.id())).thenReturn(true);
            return null;
        }).when(fixture.sweeps).start(any(AgentReview.class), any(ReviewRun.class), any(AgentTask.class), any(Runnable.class));

        fixture.service.reconcile(reviewId);
        fixture.service.reconcile(reviewId);

        verify(fixture.sweeps, times(2)).start(any(AgentReview.class), argThat(started -> started.id().equals(run.id())), any(AgentTask.class), any(Runnable.class));
        ReviewRun reading = fixture.store.findRun(run.id()).orElseThrow();
        assertThat(reading.currentStep().map(ReviewStep::kind)).contains(ReviewStep.Kind.INVESTIGATE);
        // The new leads are numbered from one again, so a lost lead's verdict would land on one of them.
        assertThat(reading.checks()).extracting(ReviewCandidateCheck::candidate).containsExactly("1");
        verify(fixture.turns, times(cutOff ? 2 : 1)).start(any(StartAgentTurnCommand.class));
    }

    @Test
    void aPausedInvestigationGetsAnotherSecondReaderOnlyOnResume()
    {
        String reviewId = fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(), Optional.empty()).review().id();
        ReviewRun run = fixture.store.listRuns(reviewId).getLast();
        fixture.store.updateRun(sealInvestigation(run.withInvestigation(investigation(), NOW)));
        when(fixture.turns.get(TURN_ONE)).thenReturn(settledTurn(TURN_ONE, TurnState.COMPLETED, Optional.empty()));
        fixture.service.stop(reviewId);
        when(fixture.sweeps.lost(reviewId, run.id())).thenReturn(true);

        fixture.service.reconcile(reviewId);
        verify(fixture.sweeps, times(1)).start(any(AgentReview.class), any(ReviewRun.class), any(AgentTask.class), any(Runnable.class));

        fixture.service.resume(reviewId);
        verify(fixture.sweeps, times(2)).start(any(AgentReview.class), any(ReviewRun.class), any(AgentTask.class), any(Runnable.class));
        assertThat(fixture.store.findRun(run.id()).orElseThrow().currentStep().map(ReviewStep::kind)).contains(ReviewStep.Kind.INVESTIGATE);
    }

    @Test
    void automaticContinuationPreservesAnAlreadySealedValidation()
    {
        String reviewId = fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(), Optional.empty()).review().id();
        ReviewRun validating = beginValidation(fixture, fixture.store.listRuns(reviewId).getLast());
        completeValidation(fixture, validating);
        ReviewValidation report = fixture.store.findRun(validating.id()).orElseThrow().currentStep().orElseThrow().validation().orElseThrow();
        AgentTurn failed = AgentTurn.accepted(TURN_TWO, TASK_ID, validating.currentStep().orElseThrow().key(validating.id()), SETTINGS, NOW)
                .markDeliveryStarted(NOW).running(new ProviderTurnRef("provider-turn"), Optional.empty())
                .finish(TurnState.FAILED, AgentMetrics.empty(), Optional.of("Connection lost after saving report"), NOW);
        when(fixture.turns.get(TURN_TWO)).thenReturn(failed);

        fixture.service.reconcile(reviewId);
        ReviewRun continuing = fixture.store.findRun(validating.id()).orElseThrow();
        assertThat(continuing.currentStep().orElseThrow().validation()).contains(report);
        assertThat(ReviewPrompts.stepRequest(continuing)).contains("already saved and sealed", "without resubmitting");
        settleCurrentTurn(fixture, continuing);
        fixture.service.reconcile(reviewId);

        assertThat(fixture.store.findRun(validating.id()).orElseThrow().state()).isEqualTo(ReviewRun.State.ACCEPTED);
        verify(fixture.turns, times(3)).start(any(StartAgentTurnCommand.class));
    }

    @ParameterizedTest
    @ValueSource(strings = {"stop", "authentication", "unknown-delivery"})
    void automaticContinuationDoesNotOverrideAStopOrRequiredUserAction(String blocker)
    {
        String reviewId = fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(), Optional.empty()).review().id();
        ReviewRun run = fixture.store.listRuns(reviewId).getLast();
        AgentTurn turn = AgentTurn.accepted(TURN_ONE, TASK_ID, run.currentStep().orElseThrow().key(run.id()), SETTINGS, NOW).markDeliveryStarted(NOW);
        if (!blocker.equals("unknown-delivery")) {
            turn = turn.running(new ProviderTurnRef("provider-turn"), Optional.empty());
        }
        if (blocker.equals("stop")) {
            turn = turn.requestCancellation(NOW);
        }
        when(fixture.turns.get(TURN_ONE)).thenReturn(turn.finish(TurnState.FAILED, AgentMetrics.empty(), Optional.of(blocker),
                blocker.equals("authentication") ? Optional.of(AgentTurnFailureKind.AUTHENTICATION_REQUIRED) : Optional.empty(), NOW));
        when(fixture.sweeps.lost(reviewId, run.id())).thenReturn(true);

        fixture.service.reconcile(reviewId);
        fixture.service.reconcile(reviewId);

        assertThat(fixture.store.findRun(run.id()).orElseThrow().state()).isEqualTo(ReviewRun.State.FAILED);
        verify(fixture.turns, times(1)).start(any(StartAgentTurnCommand.class));
        verify(fixture.sweeps, times(1)).start(any(AgentReview.class), any(ReviewRun.class), any(AgentTask.class), any(Runnable.class));
    }

    @Test
    void anUnsentLaunchFailureIsRetriedWithoutWaitingForAUserOrTaskEvent()
    {
        doThrow(new IllegalStateException("Temporary launch failure"))
                .doAnswer(invocation -> fixture.acceptTurn(invocation.getArgument(0)))
                .when(fixture.turns).start(any(StartAgentTurnCommand.class));

        String reviewId = fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(), Optional.empty()).review().id();
        ReviewRun run = fixture.store.listRuns(reviewId).getLast();
        assertThat(run.state()).isEqualTo(ReviewRun.State.RUNNING);
        assertThat(run.turnIds()).containsExactly(TURN_ONE.toString());
        ArgumentCaptor<StartAgentTurnCommand> commands = ArgumentCaptor.forClass(StartAgentTurnCommand.class);
        verify(fixture.turns, times(2)).start(commands.capture());
        assertThat(commands.getAllValues().getFirst()).isEqualTo(commands.getAllValues().getLast());
        completeCleanReview(fixture, beginValidation(fixture, run));
        fixture.service.reconcile(reviewId);
        assertThat(fixture.store.findRun(run.id()).orElseThrow().state()).isEqualTo(ReviewRun.State.ACCEPTED);
    }

    @Test
    void anAcceptedLaunchIsReattachedAfterItsResponseFails()
    {
        doAnswer(invocation -> {
            fixture.acceptTurn(invocation.getArgument(0));
            throw new IllegalStateException("Response lost after acceptance");
        }).when(fixture.turns).start(any(StartAgentTurnCommand.class));

        String reviewId = fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(), Optional.empty()).review().id();

        assertThat(fixture.store.listRuns(reviewId).getLast().turnIds()).containsExactly(TURN_ONE.toString());
        assertThat(fixture.store.listRuns(reviewId).getLast().state()).isEqualTo(ReviewRun.State.RUNNING);
        verify(fixture.turns, times(1)).start(any(StartAgentTurnCommand.class));
    }

    @Test
    void aPersistentLaunchFailureStopsAfterTheAutomaticAttempt()
    {
        doThrow(new IllegalStateException("Launch unavailable")).when(fixture.turns).start(any(StartAgentTurnCommand.class));

        assertThatThrownBy(() -> fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(), Optional.empty())).hasMessage("Launch unavailable");

        String reviewId = fixture.store.listOpenReviews().getFirst().id();
        fixture.service.reconcile(reviewId);
        assertThat(fixture.store.listRuns(reviewId).getLast().state()).isEqualTo(ReviewRun.State.FAILED);
        verify(fixture.turns, times(2)).start(any(StartAgentTurnCommand.class));
    }

    @Test
    void aLaunchRequiringAuthenticationIsNotRetried()
    {
        doThrow(new AgentProviderUnavailableException(new AgentProviderStatus(LANE, AgentProviderStatus.Readiness.AUTHENTICATION_REQUIRED,
                Optional.empty(), "Sign in required", AgentCapabilities.none())))
                .when(fixture.turns).start(any(StartAgentTurnCommand.class));

        assertThatThrownBy(() -> fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(), Optional.empty())).hasMessage("Sign in required");
        verify(fixture.turns, times(1)).start(any(StartAgentTurnCommand.class));
    }

    @Test
    void stopCancelsTheActiveTurnAndPausesFollowUp()
    {
        String reviewId = fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(), Optional.empty()).review().id();
        when(fixture.tasks.get(TASK_ID)).thenReturn(busyTask());
        when(fixture.turns.get(TURN_ONE)).thenReturn(AgentTurn.accepted(TURN_ONE, TASK_ID, "review-run", SETTINGS, NOW));

        AgentReviewProjection projection = fixture.service.stop(reviewId);

        verify(fixture.turns, times(1)).cancel(TURN_ONE);
        verify(fixture.sweeps).cancel(reviewId);
        verify(fixture.checker).cancel(reviewId);
        assertThat(projection.review().followUpPaused()).isTrue();
        assertThat(projection.activeTurn().orElseThrow().id()).isEqualTo(TURN_ONE.toString());
        assertThat(projection.task().mutationClaim()).contains(WorktreeMutationClaim.Kind.TURN.name());
    }

    @Test
    void projectionCarriesTheStoredPullRequest()
    {
        PullRequest stored = new PullRequest(
                12L, REPO, NUMBER, "Avoid duplicate field index lookup", "alice", "url", NOW, NOW, PullRequest.Origin.AUTHORED,
                ImmutableList.of(), null, false, null, null, null, ImmutableList.of(), null,
                0, 0, 0, "merged", null, null, null, null, null, null, null, null, null, null);
        when(fixture.pullRequests.findWorkspaceStored(WORKSPACE, REPO, NUMBER)).thenReturn(Optional.of(stored));

        assertThat(fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(), Optional.empty()).pullRequest()).contains(stored);
    }

    @Test
    void listedPullRequestsMoveOnlyWithTheFieldsTheListShows()
    {
        fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(), Optional.empty());
        when(fixture.pullRequests.findWorkspaceStored(WORKSPACE, REPO, NUMBER)).thenReturn(Optional.of(storedPullRequest("Fix the reader", "open", NOW)));
        int listed = fixture.service.listedPullRequests(WORKSPACE);

        when(fixture.pullRequests.findWorkspaceStored(WORKSPACE, REPO, NUMBER)).thenReturn(Optional.of(storedPullRequest("Fix the reader", "open", NOW.plusSeconds(60))));
        assertThat(fixture.service.listedPullRequests(WORKSPACE)).isEqualTo(listed);

        when(fixture.pullRequests.findWorkspaceStored(WORKSPACE, REPO, NUMBER)).thenReturn(Optional.of(storedPullRequest("Fix the reader", "merged", NOW)));
        assertThat(fixture.service.listedPullRequests(WORKSPACE)).isNotEqualTo(listed);
    }

    private static PullRequest storedPullRequest(String title, String state, Instant updatedAt)
    {
        return new PullRequest(
                12L, REPO, NUMBER, title, "alice", "url", NOW, updatedAt, PullRequest.Origin.AUTHORED,
                ImmutableList.of(), null, false, null, null, null, ImmutableList.of(), null,
                0, 0, 0, state, null, null, null, null, null, null, null, null, null, null);
    }

    @Test
    void projectionShowsTheSavedDraftWithoutRequiringHostingAuthentication()
    {
        ReviewDraft saved = ReviewDraft.empty("saved-draft", REPO, NUMBER, NOW).withReview("User notes", "COMMENT", NOW);
        when(fixture.pullRequests.findWorkspaceHostingRepositoryId(WORKSPACE)).thenReturn(Optional.of(20L));
        when(fixture.publications.draftForReview(eq(20L), any(), any(), any(), any())).thenReturn(Optional.of(saved));
        String reviewId = fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(), Optional.empty()).review().id();
        clearInvocations(fixture.pullRequests, fixture.publications);
        when(fixture.pullRequests.prepareRead(nullable(String.class), anyString(), anyInt())).thenThrow(new IllegalStateException("Account disconnected"));

        AgentReviewProjection projection = fixture.service.get(reviewId);

        assertThat(projection.draft()).contains(saved);
        verify(fixture.publications).draftForReview(eq(20L), eq(projection.review()), any(), any(), any());
        verify(fixture.pullRequests, never()).prepareRead(nullable(String.class), anyString(), anyInt());
    }

    @Test
    void endClosesTheReviewBeforeAskingForWorktreeCleanup()
            throws IOException
    {
        String reviewId = fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(), Optional.empty()).review().id();
        Path mavenRepository = ReviewBuildCaches.mavenRepository(reviewId, HEAD);
        Files.createDirectories(mavenRepository.resolve("org/example"));

        AgentReviewProjection projection = fixture.service.end(reviewId);

        assertThat(mavenRepository.getParent()).doesNotExist();
        assertThat(projection.review().state()).isEqualTo(AgentReview.State.CLOSED);
        assertThat(projection.review().closedAt()).contains(NOW);
        ReviewRun stopped = fixture.store.listRuns(reviewId).getLast();
        assertThat(stopped.state()).isEqualTo(ReviewRun.State.STOPPED);
        assertThat(stopped.outcome()).contains("Review ended");

        InOrder order = inOrder(fixture.observer, fixture.completions, fixture.store);
        order.verify(fixture.observer).unwatch(reviewId);
        order.verify(fixture.completions).complete(new CompleteAgentTaskCommand(TASK_ID, Optional.of("Agent review ended by the user")));
        order.verify(fixture.store).updateReview(argThat(review -> review.state() == AgentReview.State.CLOSED));
        order.verify(fixture.completions).cleanupWorktree(TASK_ID);
    }

    @Test
    void endKeepsObservingTheReviewWhenItsTaskCannotComplete()
    {
        String reviewId = fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(), Optional.empty()).review().id();
        doThrow(new IllegalStateException("database is locked")).when(fixture.completions).complete(any());

        assertThatThrownBy(() -> fixture.service.end(reviewId)).hasMessage("database is locked");

        InOrder order = inOrder(fixture.observer);
        order.verify(fixture.observer).unwatch(reviewId);
        order.verify(fixture.observer).watch(argThat(review -> review.id().equals(reviewId)));
        assertThat(fixture.store.findReview(reviewId).orElseThrow().state()).isEqualTo(AgentReview.State.OPEN);
    }

    @Test
    void endDropsAWaitingQuestionBeforeItStopsObservingTheReview()
    {
        String reviewId = fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(), Optional.empty()).review().id();
        when(fixture.turns.queued(TASK_ID)).thenReturn(ImmutableList.of(queuedInput().paused("Turn failed: provider stopped", NOW)));

        fixture.service.end(reviewId);

        InOrder order = inOrder(fixture.turns, fixture.observer, fixture.completions);
        order.verify(fixture.turns).removeQueued(TASK_ID, QUEUED_INPUT);
        order.verify(fixture.observer).unwatch(reviewId);
        order.verify(fixture.completions).complete(new CompleteAgentTaskCommand(TASK_ID, Optional.of("Agent review ended by the user")));
        assertThat(fixture.store.findReview(reviewId).orElseThrow().state()).isEqualTo(AgentReview.State.CLOSED);
    }

    @Test
    void resumeSaysWhyAWaitingQuestionKeepsTheReviewFromMoving()
    {
        String reviewId = fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(), Optional.empty()).review().id();
        ReviewRun run = fixture.store.listRuns(reviewId).getLast();
        fixture.store.updateRun(run.ended(ReviewRun.State.FAILED, Optional.of("Stopped for test"), NOW));
        when(fixture.turns.queued(TASK_ID)).thenReturn(ImmutableList.of(queuedInput().paused("Turn failed: provider stopped", NOW)));

        assertThatThrownBy(() -> fixture.service.resume(reviewId)).isInstanceOf(ReviewConflictException.class).hasMessageContaining("still waiting in the queue");
        assertThat(fixture.store.listRuns(reviewId)).hasSize(1);
    }

    @Test
    void askingAgainWithTheSameKeyReturnsTheSameQuestion()
    {
        String reviewId = fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(), Optional.empty()).review().id();

        ReviewMessage first = fixture.findings.ask(reviewId, Optional.empty(), 1, "Why is the parser reset here?", "question-1");
        ReviewMessage retried = fixture.findings.ask(reviewId, Optional.empty(), 1, "Why is the parser reset here?", "question-1");

        assertThat(retried.id()).isEqualTo(first.id());
        assertThat(fixture.store.listMessages(reviewId)).hasSize(1);
        // One turn for the review itself and one for the question, not a second one for the retry.
        verify(fixture.turns, times(2)).start(any(StartAgentTurnCommand.class));
        assertThatThrownBy(() -> fixture.findings.ask(reviewId, Optional.empty(), 1, "Something else", "question-1"))
                .isInstanceOf(ReviewConflictException.class).hasMessageContaining("reused");
    }

    @Test
    void updateResumeAndEndRefuseWhileARunHoldsTheWorkingCopy()
    {
        String reviewId = fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(), Optional.empty()).review().id();
        when(fixture.tasks.get(TASK_ID)).thenReturn(idleTask().claimWorktreeMutation(WorktreeMutationClaim.localRun("run-1", NOW), NOW));

        assertThatThrownBy(() -> fixture.service.update(reviewId)).isInstanceOf(ReviewConflictException.class).hasMessage("A run is using this working copy");
        assertThatThrownBy(() -> fixture.service.resume(reviewId)).isInstanceOf(ReviewConflictException.class).hasMessage("A run is using this working copy");
        assertThatThrownBy(() -> fixture.service.end(reviewId)).isInstanceOf(ReviewConflictException.class).hasMessage("A run is using this working copy");

        verify(fixture.refresh, never()).refreshAllDetail(fixture.route);
        verify(fixture.observer, never()).unwatch(reviewId);
        verify(fixture.completions, never()).complete(any());
        assertThat(fixture.store.findReview(reviewId).orElseThrow().state()).isEqualTo(AgentReview.State.OPEN);
    }

    @Test
    void workingCopyEditsRunUnderTheClaimOnlyWhileNothingElseHoldsTheWorkingCopy()
    {
        String reviewId = fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(), Optional.empty()).review().id();
        AtomicInteger mutations = new AtomicInteger();
        Function<AgentTask, String> mutation = claimed -> "saved " + claimed.id() + " " + mutations.incrementAndGet();

        // A running review owns the working copy even between steps, when its task holds no claim.
        assertWorkingCopyBusy(fixture, reviewId, mutation, "The review agent is working");
        fixture.service.stop(reviewId);
        when(fixture.tasks.get(TASK_ID)).thenReturn(idleTask().claimWorktreeMutation(WorktreeMutationClaim.localRun("run-1", NOW), NOW));
        assertWorkingCopyBusy(fixture, reviewId, mutation, "A run is using this working copy");
        when(fixture.tasks.get(TASK_ID)).thenReturn(busyTask());
        when(fixture.turns.get(TURN_ONE)).thenReturn(AgentTurn.accepted(TURN_ONE, TASK_ID, "review-run", SETTINGS, NOW));
        assertWorkingCopyBusy(fixture, reviewId, mutation, "The review agent is working");
        when(fixture.tasks.get(TASK_ID)).thenReturn(idleTask().claimWorktreeMutation(new WorktreeMutationClaim(WorktreeMutationClaim.Kind.COMPLETION, "update", NOW), NOW));
        assertWorkingCopyBusy(fixture, reviewId, mutation, "The working copy is being updated");
        when(fixture.tasks.get(TASK_ID)).thenReturn(idleTask());
        when(fixture.turns.queued(TASK_ID)).thenReturn(ImmutableList.of(queuedInput()));
        assertWorkingCopyBusy(fixture, reviewId, mutation, "Remove or resume the queued question");
        when(fixture.turns.queued(TASK_ID)).thenReturn(ImmutableList.of());
        verify(fixture.turns, never()).synchronizeWorktree(eq(TASK_ID), anyLong(), any());

        assertThat(fixture.service.mutateWorkingCopy(reviewId, mutation)).isEqualTo("saved " + TASK_ID + " 1");
        verify(fixture.turns).synchronizeWorktree(eq(TASK_ID), eq(idleTask().version()), any());

        AgentTask completed = idleTask().complete(new TaskSummary("done", Optional.empty(), AgentMetrics.empty(), Optional.empty(), ImmutableList.of()), NOW, NOW.plusSeconds(60));
        when(fixture.tasks.get(TASK_ID)).thenReturn(completed.withWorktreeRemovedAt(NOW));
        assertWorkingCopyBusy(fixture, reviewId, mutation, "The working copy is gone");
        when(fixture.tasks.get(TASK_ID)).thenReturn(idleTask());
        fixture.service.end(reviewId);
        assertWorkingCopyBusy(fixture, reviewId, mutation, "The review has ended");
        assertThat(mutations).hasValue(1);
    }

    private static void assertWorkingCopyBusy(Fixture fixture, String reviewId, Function<AgentTask, String> mutation, String message)
    {
        assertThatThrownBy(() -> fixture.service.mutateWorkingCopy(reviewId, mutation)).isInstanceOf(ReviewConflictException.class).hasMessage(message);
    }

    @Test
    void endWaitsForAPrivateThreadAnswerThatReadsTheWorkingCopy()
    {
        String reviewId = fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(), Optional.empty()).review().id();
        when(fixture.discussions.isAnswering(TASK_ID)).thenReturn(true);

        assertThatThrownBy(() -> fixture.service.end(reviewId)).isInstanceOf(ReviewConflictException.class)
                .hasMessage("Wait for the private thread's answer to finish before ending the review");

        verify(fixture.observer, never()).unwatch(reviewId);
        verify(fixture.completions, never()).cleanupWorktree(TASK_ID);
        assertThat(fixture.store.findReview(reviewId).orElseThrow().state()).isEqualTo(AgentReview.State.OPEN);
        when(fixture.discussions.isAnswering(TASK_ID)).thenReturn(false);
        assertThat(fixture.service.end(reviewId).review().state()).isEqualTo(AgentReview.State.CLOSED);
    }

    @Test
    void endRefusesSavedEditsBeforeItStopsObservingTheReview()
    {
        String reviewId = fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(), Optional.empty()).review().id();
        when(fixture.worktrees.inspect(taskWorktree())).thenReturn(new WorktreeSnapshot(taskWorktree(), HEAD, true, false, true));

        assertThatThrownBy(() -> fixture.service.end(reviewId)).isInstanceOf(ReviewConflictException.class).hasMessage("Discard saved edits before ending the review");

        // Completion refuses an open Git operation too, so End refuses it while it still observes the review.
        when(fixture.worktrees.inspect(taskWorktree())).thenReturn(new WorktreeSnapshot(taskWorktree(), HEAD, false, true, false));
        assertThatThrownBy(() -> fixture.service.end(reviewId)).isInstanceOf(ReviewConflictException.class)
                .hasMessage("Finish the open Git operation in the working copy before ending the review");

        verify(fixture.observer, never()).unwatch(reviewId);
        verify(fixture.completions, never()).complete(any());
        assertThat(fixture.store.findReview(reviewId).orElseThrow().state()).isEqualTo(AgentReview.State.OPEN);

        // Ignored build output alone is not a saved edit.
        when(fixture.worktrees.inspect(taskWorktree())).thenReturn(new WorktreeSnapshot(taskWorktree(), HEAD, true, false, false));
        assertThat(fixture.service.end(reviewId).review().state()).isEqualTo(AgentReview.State.CLOSED);
    }

    @Test
    void aPullRequestMergedOrClosedEndsItsOpenReviewAndSaysWhy()
    {
        for (String state : ImmutableList.of("merged", "CLOSED")) {
            Fixture fixture = new Fixture();
            String reviewId = fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(), Optional.empty()).review().id();
            when(fixture.pullRequestStore.findById(12L)).thenReturn(Optional.of(storedPullRequest(state)));

            assertThat(fixture.service.endIfPullRequestEnded(12L)).isTrue();

            assertThat(fixture.store.findReview(reviewId).orElseThrow().state()).isEqualTo(AgentReview.State.CLOSED);
            verify(fixture.completions).complete(new CompleteAgentTaskCommand(TASK_ID,
                    Optional.of("Agent review ended: the pull request was " + state.toLowerCase(Locale.ROOT))));
            verify(fixture.completions).cleanupWorktree(TASK_ID);
        }
    }

    @Test
    void aPullRequestStillOpenOrNotStoredLeavesItsReviewOpen()
    {
        String reviewId = fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(), Optional.empty()).review().id();

        assertThat(fixture.service.endIfPullRequestEnded(12L)).isFalse();
        when(fixture.pullRequestStore.findById(12L)).thenReturn(Optional.of(storedPullRequest("open")));
        assertThat(fixture.service.endIfPullRequestEnded(12L)).isFalse();
        // The same repository path and number on another host must not end this review.
        when(fixture.pullRequestStore.findById(13L)).thenReturn(Optional.of(storedPullRequest("merged")));
        assertThat(fixture.service.endIfPullRequestEnded(13L)).isTrue();

        assertThat(fixture.store.findReview(reviewId).orElseThrow().state()).isEqualTo(AgentReview.State.OPEN);
        verify(fixture.completions, never()).complete(any());
    }

    @Test
    void aReviewWithSavedEditsStaysOpenUntilALaterRefreshFindsThemGone()
    {
        String reviewId = fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(), Optional.empty()).review().id();
        when(fixture.pullRequestStore.findById(12L)).thenReturn(Optional.of(storedPullRequest("merged")));
        when(fixture.worktrees.inspect(taskWorktree())).thenReturn(new WorktreeSnapshot(taskWorktree(), HEAD, true, false, true));

        assertThat(fixture.service.endIfPullRequestEnded(12L)).isTrue();  // and nothing is thrown at the refresh
        assertThat(fixture.store.findReview(reviewId).orElseThrow().state()).isEqualTo(AgentReview.State.OPEN);
        verify(fixture.completions, never()).complete(any());

        when(fixture.worktrees.inspect(taskWorktree())).thenReturn(new WorktreeSnapshot(taskWorktree(), HEAD, false, false, false));
        fixture.service.endIfPullRequestEnded(12L);
        assertThat(fixture.store.findReview(reviewId).orElseThrow().state()).isEqualTo(AgentReview.State.CLOSED);
    }

    @Test
    void theReviewOfATasksOwnChangeEndsWithTheLastPullRequestOfTheTask()
    {
        AgentTask source = developmentSource();
        localSource(fixture, source, HEAD);
        when(fixture.tasks.find(source.id())).thenReturn(Optional.of(source));
        String reviewId = fixture.service.startForTask(WORKSPACE, source.id().toString()).review().id();
        PullRequest merged = storedPullRequest("Fix the reader", "merged", NOW.plusSeconds(60));
        when(fixture.pullRequestStore.findById(12L)).thenReturn(Optional.of(merged));

        // A task without a pull request, one that has another open, and a review the user began after the merge.
        for (List<PullRequest> owned : ImmutableList.of(ImmutableList.<PullRequest>of(), ImmutableList.of(merged, storedPullRequest("open")),
                ImmutableList.of(storedPullRequest("Fix the reader", "merged", NOW.minusSeconds(60))))) {
            when(fixture.ownership.pullRequests(source)).thenReturn(owned);
            assertThat(fixture.service.endIfPullRequestEnded(12L)).isTrue();
            assertThat(fixture.store.findReview(reviewId).orElseThrow().state()).isEqualTo(AgentReview.State.OPEN);
        }

        when(fixture.ownership.pullRequests(source)).thenReturn(ImmutableList.of(merged, storedPullRequest("Fix the reader", "closed", NOW.minusSeconds(60))));
        fixture.service.endIfPullRequestEnded(12L);

        assertThat(fixture.store.findReview(reviewId).orElseThrow().state()).isEqualTo(AgentReview.State.CLOSED);
        verify(fixture.completions).complete(new CompleteAgentTaskCommand(TASK_ID, Optional.of("Agent review ended: the pull request was merged")));
        // The task itself goes on until its own time comes.
        verify(fixture.completions, never()).cleanupWorktree(source.id());
    }

    private static PullRequest storedPullRequest(String state)
    {
        return new PullRequest(
                12L, REPO, NUMBER, "Avoid duplicate field index lookup", "alice", "url", NOW, NOW, PullRequest.Origin.AUTHORED,
                ImmutableList.of(), null, false, null, null, null, ImmutableList.of(), null,
                0, 0, 0, state, null, null, null, null, null, null, null, null, null, null);
    }

    @Test
    void observeHeadRecordsTheNewerHeadOnlyOnTheMatchingReview()
    {
        String reviewId = fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(), Optional.empty()).review().id();
        AgentReview other = fixture.store.insertReview(pullRequestReview("other-review", "gitlab-workspace", REPO, NUMBER, TaskId.random().toString(), NOW)
                .withPullRequest(NUMBER, OptionalLong.of(13L), NOW).withObservedHead(HEAD, NOW).withWorktreeHead(HEAD, NOW));
        when(fixture.turns.get(TURN_ONE)).thenReturn(AgentTurn.accepted(TURN_ONE, TASK_ID, "review-run", SETTINGS, NOW));

        fixture.service.observeHead(12L, NEW_HEAD);

        assertThat(fixture.store.findReview(reviewId).orElseThrow().observedHeadSha()).contains(NEW_HEAD);
        assertThat(fixture.store.findReview(other.id()).orElseThrow().observedHeadSha()).contains(HEAD);
        // The run is still running, so the new head is only recorded, never scheduled.
        assertThat(fixture.store.listRuns(reviewId)).hasSize(1);
        verify(fixture.turns, times(1)).start(any(StartAgentTurnCommand.class));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void observingANewHeadCatchesUpTheCleanWorktreeWithoutReviewingAgain(boolean rewritten)
    {
        Fixture fixture = rewrittenHistory();
        AutoCheckout checkout = new AutoCheckout(fixture);
        String reviewId = fixture.store.listOpenReviews().getFirst().id();
        ReviewRun assessed = fixture.store.listRuns(reviewId).getFirst();
        ReviewFinding finding = fixture.store.insertFinding(finding("preserved", reviewId, assessed.id(), 1, ReviewFinding.State.OPEN));
        when(fixture.git.run(REPOSITORY, "merge-base", "--is-ancestor", HEAD, NEW_HEAD))
                .thenReturn(new GitCommandRunner.Result(rewritten ? 1 : 0, "", false));

        fixture.service.observeHead(12L, NEW_HEAD);
        fixture.service.reconcile(reviewId);

        assertThat(checkout.head).isEqualTo(NEW_HEAD);
        assertThat(fixture.store.findReview(reviewId).orElseThrow().worktreeHeadSha()).contains(NEW_HEAD);
        assertThat(fixture.store.findReview(reviewId).orElseThrow().followUpPaused()).isFalse();
        assertThat(fixture.store.listRuns(reviewId)).containsExactly(assessed);
        assertThat(fixture.store.findFinding(finding.id())).contains(finding);
        AgentReviewProjection.WorktreeSyncView sync = fixture.service.get(reviewId).worktreeSync().orElseThrow();
        assertThat(sync.state()).isEqualTo(AgentReviewProjection.WorktreeSyncView.State.CURRENT);
        assertThat(sync.headSha()).contains(NEW_HEAD);
        assertThat(sync.dirty()).isFalse();
        verify(fixture.git).run(taskWorktree().canonicalWorktree(), rewritten ? realign(NEW_HEAD) : fastForward(NEW_HEAD));
        verify(fixture.turns, times(2)).start(any(StartAgentTurnCommand.class));
        verify(fixture.experiments, never()).synchronize(any(TaskWorktree.class), anyString(), anyString(), any(Runnable.class));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void repeatedCatchUpTracksItsOwnHeadAndExplicitUpdateReviewsTheCurrentRevision(boolean gitLab)
    {
        Fixture fixture = rewrittenHistory(gitLab);
        AutoCheckout checkout = new AutoCheckout(fixture);
        String reviewId = fixture.store.listOpenReviews().getFirst().id();
        ReviewRun assessed = fixture.store.listRuns(reviewId).getFirst();
        fixture.service.observeHead(12L, NEW_HEAD);
        String thirdHead = "c3d4e5f6a70123456789abcdef0123456789abcd";
        pushHead(fixture, thirdHead);
        when(fixture.git.run(REPOSITORY, "merge-base", "--is-ancestor", NEW_HEAD, thirdHead)).thenReturn(ok(""));
        fixture.service.observeHead(12L, thirdHead);

        assertThat(checkout.head).isEqualTo(thirdHead);
        assertThat(fixture.store.findReview(reviewId).orElseThrow().worktreeHeadSha()).contains(thirdHead);
        assertThat(fixture.store.listRuns(reviewId)).containsExactly(assessed);
        verify(fixture.turns, times(2)).start(any(StartAgentTurnCommand.class));

        when(fixture.git.run(REPOSITORY, "merge-base", "--is-ancestor", HEAD, thirdHead)).thenReturn(ok(""));
        fixture.service.update(reviewId);

        assertThat(fixture.store.listRuns(reviewId)).hasSize(2);
        assertThat(fixture.store.listRuns(reviewId).getFirst()).isEqualTo(assessed);
        assertThat(fixture.store.listRuns(reviewId).getLast().headSha()).isEqualTo(thirdHead);
        verifyShortRead(fixture);
        verify(fixture.refresh).refreshAllDetail(fixture.route);
        verify(fixture.pullRequests, never()).prepareRead(anyString(), anyInt());
        verify(fixture.credentials, atLeastOnce()).gitAuthenticationEnvironment(WORKSPACE, ImmutableList.of(fixture.route.repository().httpCloneUrl().toString()));
        String headRef = (gitLab ? "refs/merge-requests/" : "refs/pull/") + NUMBER + "/head";
        verify(fixture.git, atLeastOnce()).run(eq(REPOSITORY), eq(Duration.ofMinutes(2)), anyMap(), argThat(arguments ->
                arguments.contains("+" + headRef + ":refs/shifting/review/" + NUMBER)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"turn", "runtime", "local-run", "queue", "active-turn"})
    void automaticCatchUpWaitsForEveryWorkingCopyOwnerAndQueuedQuestion(String owner)
    {
        Fixture fixture = rewrittenHistory();
        AutoCheckout checkout = new AutoCheckout(fixture);
        String reviewId = fixture.store.listOpenReviews().getFirst().id();
        switch (owner) {
            case "turn" -> when(fixture.tasks.get(TASK_ID)).thenReturn(busyTask());
            case "runtime" -> when(fixture.tasks.get(TASK_ID)).thenReturn(idleTask().claimWorktreeMutation(WorktreeMutationClaim.recovery("runtime", NOW), NOW));
            case "local-run" -> when(fixture.tasks.get(TASK_ID)).thenReturn(idleTask().claimWorktreeMutation(WorktreeMutationClaim.localRun("run", NOW), NOW));
            case "queue" -> when(fixture.turns.queued(TASK_ID)).thenReturn(ImmutableList.of(queuedInput()));
            case "active-turn" -> when(fixture.turnStore.findActive(TASK_ID)).thenReturn(Optional.of(AgentTurn.accepted(TURN_ONE, TASK_ID, "ask", SETTINGS, NOW)));
            default -> throw new AssertionError(owner);
        }
        fixture.service.observeHead(12L, NEW_HEAD);

        assertThat(checkout.head).isEqualTo(HEAD);
        assertThat(fixture.service.get(reviewId).worktreeSync().orElseThrow().state()).isEqualTo(AgentReviewProjection.WorktreeSyncView.State.PENDING);
        verify(fixture.experiments, never()).synchronizeClean(any(TaskWorktree.class), anyString(), anyString(), any(Runnable.class));

        when(fixture.tasks.get(TASK_ID)).thenReturn(idleTask());
        when(fixture.turns.queued(TASK_ID)).thenReturn(ImmutableList.of());
        when(fixture.turnStore.findActive(TASK_ID)).thenReturn(Optional.empty());
        fixture.service.reconcile(reviewId);

        assertThat(checkout.head).isEqualTo(NEW_HEAD);
        assertThat(fixture.store.listRuns(reviewId)).hasSize(1);
        verify(fixture.turns, times(2)).start(any(StartAgentTurnCommand.class));
    }

    @ParameterizedTest
    @ValueSource(strings = {"staged", "unstaged", "untracked", "local-commit", "experiment", "operation"})
    void automaticCatchUpPreservesPrivateWorkAndReportsTheReason(String obstacle)
    {
        Fixture fixture = rewrittenHistory();
        AutoCheckout checkout = new AutoCheckout(fixture);
        String reviewId = fixture.store.listOpenReviews().getFirst().id();
        switch (obstacle) {
            case "staged" -> checkout.entries = "1 M. N... 100644 100644 100644 a b saved.txt\0";
            case "unstaged" -> checkout.entries = "1 .M N... 100644 100644 100644 a b saved.txt\0";
            case "untracked" -> checkout.entries = "? private.txt\0";
            case "local-commit" -> checkout.head = "c3d4e5f6a70123456789abcdef0123456789abcd";
            case "experiment" -> when(fixture.experiments.hasSavedExperiment(taskWorktree())).thenReturn(true);
            case "operation" -> when(fixture.git.gitPaths(eq(taskWorktree().canonicalWorktree()), anyList()))
                    .thenAnswer(invocation -> invocation.<List<String>>getArgument(1).stream().map(name -> Path.of(".")).collect(toImmutableList()));
            default -> throw new AssertionError(obstacle);
        }
        String previousHead = checkout.head;
        fixture.service.observeHead(12L, NEW_HEAD);

        AgentReviewProjection.WorktreeSyncView sync = fixture.service.get(reviewId).worktreeSync().orElseThrow();
        assertThat(sync.state()).isEqualTo(AgentReviewProjection.WorktreeSyncView.State.BLOCKED);
        assertThat(sync.reason()).isPresent();
        assertThat(sync.headSha()).contains(previousHead);
        assertThat(sync.dirty()).isEqualTo(ImmutableSet.of("staged", "unstaged", "untracked").contains(obstacle));
        assertThat(checkout.head).isEqualTo(previousHead);
        assertThat(fixture.store.findReview(reviewId).orElseThrow().followUpPaused()).isFalse();
        verify(fixture.experiments, never()).synchronizeClean(any(TaskWorktree.class), anyString(), anyString(), any(Runnable.class));
        verify(fixture.turns, times(2)).start(any(StartAgentTurnCommand.class));
    }

    @Test
    void explicitCatchUpMovesTheCodeWithItsSavedEditsAndStartsNoRun()
    {
        Fixture fixture = rewrittenHistory();
        AutoCheckout checkout = new AutoCheckout(fixture);
        String reviewId = fixture.store.listOpenReviews().getFirst().id();
        checkout.entries = "1 .M N... 100644 100644 100644 a b saved.txt\0";
        fixture.service.observeHead(12L, NEW_HEAD);
        assertThat(checkout.head).isEqualTo(HEAD);

        fixture.service.catchUp(reviewId);

        assertThat(checkout.head).isEqualTo(NEW_HEAD);
        assertThat(fixture.store.findReview(reviewId).orElseThrow().worktreeHeadSha()).contains(NEW_HEAD);
        assertThat(fixture.store.listRuns(reviewId)).hasSize(1);
        verify(fixture.experiments).synchronize(any(TaskWorktree.class), eq(HEAD), eq(NEW_HEAD), any(Runnable.class));
        verify(fixture.turns, times(2)).start(any(StartAgentTurnCommand.class));
    }

    @Test
    void staleObservedHeadCannotRollBackANewerFetchedRemoteRevision()
    {
        Fixture fixture = rewrittenHistory();
        AutoCheckout checkout = new AutoCheckout(fixture);
        String reviewId = fixture.store.listOpenReviews().getFirst().id();
        String thirdHead = "c3d4e5f6a70123456789abcdef0123456789abcd";
        pushHead(fixture, thirdHead);
        fixture.service.observeHead(12L, NEW_HEAD);

        assertThat(checkout.head).isEqualTo(HEAD);
        verify(fixture.refresh).refreshAllDetail(fixture.route);
        verify(fixture.experiments, never()).synchronizeClean(any(TaskWorktree.class), anyString(), anyString(), any(Runnable.class));
        assertThat(fixture.store.listRuns(reviewId)).hasSize(1);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void catchUpRechecksBothTheObservedRevisionAndSavedEditsUnderTheClaim(boolean remoteChanged)
    {
        Fixture fixture = rewrittenHistory();
        AutoCheckout checkout = new AutoCheckout(fixture);
        String reviewId = fixture.store.listOpenReviews().getFirst().id();
        doAnswer(invocation -> {
            if (remoteChanged) {
                fixture.store.updateReview(fixture.store.findReview(reviewId).orElseThrow().withObservedHead(BASE_SHA, NOW));
            }
            else {
                checkout.entries = "? created-during-fetch.txt\0";
            }
            invocation.<Consumer<AgentTask>>getArgument(2).accept(idleTask());
            return null;
        }).when(fixture.turns).synchronizeWorktree(eq(TASK_ID), anyLong(), any());

        fixture.service.observeHead(12L, NEW_HEAD);

        assertThat(checkout.head).isEqualTo(HEAD);
        assertThat(fixture.store.findReview(reviewId).orElseThrow().followUpPaused()).isFalse();
        verify(fixture.experiments, never()).synchronizeClean(any(TaskWorktree.class), anyString(), anyString(), any(Runnable.class));
        verify(fixture.turns, times(2)).start(any(StartAgentTurnCommand.class));
    }

    @Test
    void developmentSourceReviewsNeverCatchUpFromThePublishedPr()
    {
        Fixture fixture = rewrittenHistory();
        AutoCheckout checkout = new AutoCheckout(fixture);
        AgentReview review = fixture.store.listOpenReviews().getFirst();
        fixture.store.updateReview(withSource(review, review.number(), review.pullRequestId(), Optional.of(TaskId.random().toString()), Optional.empty()));

        fixture.service.observeHead(12L, NEW_HEAD);
        fixture.service.reconcile(review.id());

        assertThat(checkout.head).isEqualTo(HEAD);
        assertThat(fixture.store.findReview(review.id()).orElseThrow().observedHeadSha()).contains(HEAD);
        assertThat(fixture.service.get(review.id()).worktreeSync()).isEmpty();
        verify(fixture.experiments, never()).discard(any(TaskWorktree.class), anyString());
        verify(fixture.experiments, never()).synchronizeClean(any(TaskWorktree.class), anyString(), anyString(), any(Runnable.class));
    }

    @Test
    void alreadyAlignedRemoteHeadRepairsTheDurableBaselineWithoutMovingFiles()
    {
        Fixture fixture = rewrittenHistory();
        AutoCheckout checkout = new AutoCheckout(fixture);
        checkout.head = NEW_HEAD;
        String reviewId = fixture.store.listOpenReviews().getFirst().id();

        fixture.service.observeHead(12L, NEW_HEAD);

        assertThat(fixture.store.findReview(reviewId).orElseThrow().worktreeHeadSha()).contains(NEW_HEAD);
        verify(fixture.turns).synchronizeWorktree(eq(TASK_ID), anyLong(), any());
        verify(fixture.git, never()).run(eq(taskWorktree().canonicalWorktree()), anyList());
        verify(fixture.experiments, never()).synchronizeClean(any(TaskWorktree.class), anyString(), anyString(), any(Runnable.class));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void automaticMoveFailureDoesNotPauseReviewOrLaunchAnotherRun(boolean truncated)
    {
        Fixture fixture = rewrittenHistory();
        AutoCheckout checkout = new AutoCheckout(fixture);
        String reviewId = fixture.store.listOpenReviews().getFirst().id();
        doReturn(new GitCommandRunner.Result(truncated ? 0 : 1, "Cannot overwrite ignored output", truncated))
                .when(fixture.git).run(taskWorktree().canonicalWorktree(), fastForward(NEW_HEAD));

        fixture.service.observeHead(12L, NEW_HEAD);

        assertThat(checkout.head).isEqualTo(HEAD);
        assertThat(fixture.service.get(reviewId).worktreeSync().orElseThrow().state()).isEqualTo(AgentReviewProjection.WorktreeSyncView.State.UNAVAILABLE);
        assertThat(fixture.store.findReview(reviewId).orElseThrow().followUpPaused()).isFalse();
        assertThat(fixture.store.listRuns(reviewId)).hasSize(1);
        verify(fixture.turns, times(2)).start(any(StartAgentTurnCommand.class));
    }

    @Test
    void readingACurrentReviewSkipsTheWorkingCopyStatusWalk(@TempDir Path repository)
    {
        GitCommandRunner realGit = new GitCommandRunner();
        assertThat(realGit.run(repository, "init", "-b", taskWorktree().generatedBranch()).successful()).isTrue();
        assertThat(realGit.run(repository, "-c", "user.name=Test", "-c", "user.email=test@example.com", "commit", "--allow-empty", "-m", "Initial").successful()).isTrue();
        String realHead = realGit.run(repository, "rev-parse", "HEAD").output().strip();
        Fixture fixture = rewrittenHistory();
        new AutoCheckout(fixture);
        String reviewId = fixture.store.listOpenReviews().getFirst().id();
        fixture.store.updateReview(fixture.store.findReview(reviewId).orElseThrow().withObservedHead(realHead, NOW));
        when(fixture.git.run(taskWorktree().canonicalWorktree(), "rev-parse", "HEAD", "--symbolic-full-name", "HEAD"))
                .thenAnswer(invocation -> realGit.run(repository, "rev-parse", "HEAD", "--symbolic-full-name", "HEAD"));
        clearInvocations(fixture.git);

        AgentReviewProjection.WorktreeSyncView sync = fixture.service.get(reviewId).worktreeSync().orElseThrow();

        assertThat(sync.state()).isEqualTo(AgentReviewProjection.WorktreeSyncView.State.CURRENT);
        assertThat(sync.headSha()).contains(realHead);
        verify(fixture.git, never()).runLocalBoundedStdout(eq(taskWorktree().canonicalWorktree()), any(Duration.class), anyInt(), anyList());
    }

    @Test
    void projectionParsesRealNullDelimitedPorcelainWithoutWritingTheIndex(@TempDir Path repository)
            throws Exception
    {
        GitCommandRunner realGit = new GitCommandRunner();
        assertThat(realGit.run(repository, "init", "-b", taskWorktree().generatedBranch()).successful()).isTrue();
        assertThat(realGit.run(repository, "-c", "user.name=Test", "-c", "user.email=test@example.com", "commit", "--allow-empty", "-m", "Initial").successful()).isTrue();
        String realHead = realGit.run(repository, "rev-parse", "HEAD").output().strip();
        Files.writeString(repository.resolve("private.txt"), "Keep me");
        Fixture fixture = rewrittenHistory();
        new AutoCheckout(fixture);
        String reviewId = fixture.store.listOpenReviews().getFirst().id();
        fixture.store.updateReview(fixture.store.findReview(reviewId).orElseThrow().withObservedHead(realHead, NOW));
        when(fixture.git.runLocalBoundedStdout(eq(taskWorktree().canonicalWorktree()), eq(Duration.ofSeconds(2)), eq(128 * 1024), anyList()))
                .thenAnswer(invocation -> realGit.runLocalBoundedStdout(repository, Duration.ofSeconds(2), 128 * 1024, invocation.getArgument(3)));

        AgentReviewProjection.WorktreeSyncView sync = fixture.service.get(reviewId).worktreeSync().orElseThrow();

        assertThat(sync.headSha()).contains(realHead);
        assertThat(sync.dirty()).isTrue();
        assertThat(sync.state()).isEqualTo(AgentReviewProjection.WorktreeSyncView.State.CURRENT);
        assertThat(Files.readString(repository.resolve("private.txt"))).isEqualTo("Keep me");
    }

    @Test
    void aNewRemoteHeadDoesNotInterruptTheCurrentInvestigationAndValidation()
    {
        AutoCheckout checkout = new AutoCheckout(fixture);
        String reviewId = fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(), Optional.empty()).review().id();
        pushHead(fixture, NEW_HEAD);
        fixture.service.observeHead(12L, NEW_HEAD);

        assertThat(checkout.head).isEqualTo(HEAD);
        ReviewRun validating = beginValidation(fixture, fixture.store.listRuns(reviewId).getFirst());
        assertThat(validating.currentStep().orElseThrow().kind()).isEqualTo(ReviewStep.Kind.VALIDATE);
        assertThat(checkout.head).isEqualTo(HEAD);
        completeCleanReview(fixture, validating);
        fixture.service.reconcile(reviewId);

        assertThat(fixture.store.listRuns(reviewId)).hasSize(1);
        assertThat(fixture.store.listRuns(reviewId).getFirst().state()).isEqualTo(ReviewRun.State.ACCEPTED);
        assertThat(fixture.store.listRuns(reviewId).getFirst().headSha()).isEqualTo(HEAD);
        assertThat(fixture.store.findReview(reviewId).orElseThrow().observedHeadSha()).contains(NEW_HEAD);
        verify(fixture.turns, times(2)).start(any(StartAgentTurnCommand.class));
        assertThat(checkout.head).isEqualTo(NEW_HEAD);
        verify(fixture.experiments, never()).synchronize(any(TaskWorktree.class), anyString(), anyString(), any(Runnable.class));
    }

    @Test
    void retryAtANewerHeadMovesTheWorktreeSoALaterRewriteCanRealignFromThere()
    {
        String reviewId = fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(), Optional.empty()).review().id();
        when(fixture.turns.get(TURN_ONE)).thenReturn(settledTurn(TURN_ONE, TurnState.FAILED, Optional.of("Provider failed")));
        fixture.service.reconcile(reviewId);
        Path worktree = taskWorktree().canonicalWorktree();

        // GitHub moved to MID before the refresh reached the review, so the observed head is still HEAD.
        String mid = "d4e5f6a7b80123456789abcdef0123456789abcd";
        pushHead(fixture, mid);
        when(fixture.git.run(REPOSITORY, "merge-base", "--is-ancestor", HEAD, mid)).thenReturn(ok(""));
        when(fixture.worktrees.inspect(taskWorktree()))
                .thenReturn(new WorktreeSnapshot(taskWorktree(), HEAD, false, false, false), new WorktreeSnapshot(taskWorktree(), mid, false, false, false));
        when(fixture.git.run(worktree, fastForward(mid))).thenReturn(ok(""));

        fixture.service.resume(reviewId);

        assertThat(fixture.store.listRuns(reviewId).getLast().headSha()).isEqualTo(mid);
        verify(fixture.git).run(worktree, fastForward(mid));

        // The worktree now sits on MID, not the start commit; the rewrite is realigned from there.
        when(fixture.turns.get(TURN_TWO)).thenReturn(settledTurn(TURN_TWO, TurnState.FAILED, Optional.of("Provider failed")));
        fixture.service.reconcile(reviewId);
        pushHead(fixture, NEW_HEAD);
        when(fixture.git.run(REPOSITORY, "merge-base", "--is-ancestor", mid, NEW_HEAD)).thenReturn(new GitCommandRunner.Result(1, "", false));
        when(fixture.worktrees.inspect(taskWorktree()))
                .thenReturn(new WorktreeSnapshot(taskWorktree(), mid, false, false, false), new WorktreeSnapshot(taskWorktree(), NEW_HEAD, false, false, false));
        when(fixture.git.run(worktree, realign(NEW_HEAD))).thenReturn(ok(""));

        fixture.service.update(reviewId);

        assertThat(fixture.store.listRuns(reviewId).getLast().headSha()).isEqualTo(NEW_HEAD);
        verify(fixture.git).run(worktree, realign(NEW_HEAD));
    }

    @Test
    void updateRefusesAnOpenGitOperationOrUnrelatedLocalCommits()
    {
        Fixture fixture = rewrittenHistory();
        String reviewId = fixture.store.listOpenReviews().getFirst().id();
        String localCommit = "c3d4e5f6a70123456789abcdef0123456789abcd";
        when(fixture.worktrees.inspect(taskWorktree()))
                .thenReturn(new WorktreeSnapshot(taskWorktree(), HEAD, true, true, true), new WorktreeSnapshot(taskWorktree(), localCommit, false, false, false));
        // Even if the remote incorporated a local commit, only the recorded review baseline may move.
        when(fixture.git.run(REPOSITORY, "merge-base", "--is-ancestor", localCommit, NEW_HEAD)).thenReturn(ok(""));

        assertThatThrownBy(() -> fixture.service.update(reviewId)).hasMessageContaining("open Git operation");
        assertThatThrownBy(() -> fixture.service.update(reviewId)).hasMessageContaining("local commits");

        assertThat(fixture.store.findReview(reviewId).orElseThrow().followUpPaused()).isTrue();
        assertThat(fixture.store.listRuns(reviewId)).hasSize(1);
        verify(fixture.git, never()).run(eq(taskWorktree().canonicalWorktree()), anyList());
        verify(fixture.experiments, never()).synchronize(any(TaskWorktree.class), anyString(), anyString(), any(Runnable.class));
    }

    @Test
    void updatePreservesDirtyExperimentsBeforeStartingTheReviewAtTheRemoteHead()
    {
        Fixture fixture = rewrittenHistory();
        String reviewId = fixture.store.listOpenReviews().getFirst().id();
        when(fixture.git.run(REPOSITORY, "merge-base", "--is-ancestor", HEAD, NEW_HEAD)).thenReturn(ok(""));
        when(fixture.worktrees.inspect(taskWorktree()))
                .thenReturn(new WorktreeSnapshot(taskWorktree(), HEAD, true, false, true), new WorktreeSnapshot(taskWorktree(), NEW_HEAD, true, false, true));
        when(fixture.git.run(taskWorktree().canonicalWorktree(), fastForward(NEW_HEAD))).thenReturn(ok(""));

        fixture.service.update(reviewId);

        assertThat(fixture.store.findReview(reviewId).orElseThrow().followUpPaused()).isFalse();
        assertThat(fixture.store.listRuns(reviewId)).hasSize(2);
        ReviewRun run = fixture.store.listRuns(reviewId).getLast();
        assertThat(run.headSha()).isEqualTo(NEW_HEAD);
        assertThat(run.diff()).isEqualTo(fixture.store.listRuns(reviewId).getFirst().diff());
        verify(fixture.experiments).synchronize(eq(taskWorktree()), eq(HEAD), eq(NEW_HEAD), any(Runnable.class));
        verify(fixture.git).run(taskWorktree().canonicalWorktree(), fastForward(NEW_HEAD));
        verifyShortRead(fixture);
    }

    @Test
    void discardedConflictingExperimentsDoNotBlockTheNewReview()
    {
        Fixture fixture = rewrittenHistory();
        String reviewId = fixture.store.listOpenReviews().getFirst().id();
        when(fixture.worktrees.inspect(taskWorktree()))
                .thenReturn(new WorktreeSnapshot(taskWorktree(), HEAD, true, false, true), new WorktreeSnapshot(taskWorktree(), NEW_HEAD, false, false, false));
        when(fixture.git.run(taskWorktree().canonicalWorktree(), realign(NEW_HEAD))).thenReturn(ok(""));
        doAnswer(invocation -> {
            invocation.getArgument(3, Runnable.class).run();
            return Optional.of("Conflicting private experiments were discarded; the review checkout is clean at the updated PR revision");
        }).when(fixture.experiments).synchronize(eq(taskWorktree()), eq(HEAD), eq(NEW_HEAD), any(Runnable.class));

        fixture.service.update(reviewId);

        assertThat(fixture.store.findReview(reviewId).orElseThrow().followUpPaused()).isFalse();
        assertThat(fixture.store.listRuns(reviewId)).hasSize(2);
        assertThat(fixture.store.listRuns(reviewId).getLast().headSha()).isEqualTo(NEW_HEAD);
        verifyShortRead(fixture);
        verify(fixture.git).run(taskWorktree().canonicalWorktree(), realign(NEW_HEAD));
    }

    @Test
    void failedExperimentSynchronizationPausesWithoutStartingAnotherRun()
    {
        Fixture fixture = rewrittenHistory();
        String reviewId = fixture.store.listOpenReviews().getFirst().id();
        when(fixture.worktrees.inspect(taskWorktree())).thenReturn(new WorktreeSnapshot(taskWorktree(), HEAD, true, false, true));
        doThrow(new IllegalStateException("Cannot preserve private experiments for synchronization"))
                .when(fixture.experiments).synchronize(eq(taskWorktree()), eq(HEAD), eq(NEW_HEAD), any(Runnable.class));

        assertThatThrownBy(() -> fixture.service.update(reviewId)).isInstanceOf(ReviewConflictException.class).hasMessageContaining("Cannot preserve private experiments");

        assertThat(fixture.store.findReview(reviewId).orElseThrow().followUpPaused()).isTrue();
        assertThat(fixture.store.listRuns(reviewId)).hasSize(1);
        verify(fixture.git, never()).run(eq(taskWorktree().canonicalWorktree()), anyList());
    }

    /** An accepted review of HEAD whose pull request was force-pushed to NEW_HEAD. */
    @Test
    void anUpdateCarriesAnAcceptedReviewToAHeadWithTheSameChange()
    {
        ReviewFinding finding = acceptReviewWithOneSupportedFinding(fixture);
        String reviewId = finding.reviewId();
        ReviewRun accepted = fixture.store.listRuns(reviewId).getLast();
        ReviewFinding resolved = fixture.store.insertFinding(finding("finding-2", reviewId, "earlier-run", 2, ReviewFinding.State.RESOLVED));
        pushRebasedHead(fixture, "+added");

        fixture.service.update(reviewId);

        assertThat(fixture.store.listRuns(reviewId)).hasSize(2);
        ReviewRun carried = fixture.store.listRuns(reviewId).getLast();
        assertThat(carried.state()).isEqualTo(ReviewRun.State.ACCEPTED);
        assertThat(carried.headSha()).isEqualTo(NEW_HEAD);
        assertThat(carried.priorHeadSha()).contains(HEAD);
        assertThat(carried.turnIds()).isEmpty();
        assertThat(carried.steps()).isEqualTo(accepted.steps());
        assertThat(carried.coverage()).isEqualTo(accepted.coverage());
        assertThat(carried.evidence()).isEqualTo(accepted.evidence());
        assertThat(carried.outcome().orElseThrow()).contains("identical", "`" + abbreviate(HEAD) + "`");
        assertThat(fixture.store.findReview(reviewId).orElseThrow().latestCompletedRunId()).contains(carried.id());
        ReviewFinding moved = fixture.store.findFinding(finding.id()).orElseThrow();
        assertThat(moved.validatedHeadSha()).isEqualTo(NEW_HEAD);
        assertThat(moved.outdated()).isFalse();
        assertThat(moved.revision()).isEqualTo(finding.revision());
        assertThat(moved.anchor()).contains(new ReviewAnchor("src/App.java", "RIGHT", 12, 12, ImmutableList.of("added"), ImmutableList.of(12)));
        assertThat(fixture.store.findFinding(resolved.id()).orElseThrow().validatedHeadSha()).isEqualTo(HEAD);
        verify(fixture.turns, times(2)).start(any(StartAgentTurnCommand.class));
        verify(fixture.sweeps, times(1)).start(any(AgentReview.class), any(ReviewRun.class), any(AgentTask.class), any(Runnable.class));

        // The carried run is the review of this head, so another update has nothing to do.
        fixture.service.update(reviewId);

        assertThat(fixture.store.listRuns(reviewId)).hasSize(2);
    }

    @Test
    void aRebaseBringsAlongOnlyThePointsSetAsideThatStillWait()
    {
        ReviewRun validating = beginCandidateValidation(fixture, ImmutableList.of("The list is copied twice", "The name says little"));
        String reviewId = validating.reviewId();
        ReviewAside dropped = new ReviewAside(Optional.of(new ReviewAnchor("src/App.java", "RIGHT", 2, 2, ImmutableList.of("added"), ImmutableList.of(2))),
                "Copy it once.", "It costs little");
        ReviewAside waiting = new ReviewAside(dropped.anchor(), "Name it by what it holds.", "It costs little");
        List<ReviewCandidateValidation> points = Stream.of(dropped, waiting).map(aside -> new ReviewCandidateValidation(aside.equals(dropped) ? 1 : 2,
                ReviewCandidateValidation.Outcome.REJECTED, "It holds", ImmutableList.of("E1"), "", Optional.empty(), Optional.empty(), Optional.empty(),
                Optional.of(ReviewCandidateValidation.Reason.SMALL_COST), Optional.empty(), Optional.of(aside))).collect(toImmutableList());
        ReviewValidation report = new ReviewValidation(1, points, coverage(), ImmutableList.of(), ImmutableList.of(), "Nothing to select", ImmutableList.of(), Optional.empty());
        fixture.store.updateRun(validating.replaceCurrentStep(validating.currentStep().orElseThrow().withValidation(report), NOW));
        settleCurrentTurn(fixture, validating);
        fixture.service.reconcile(reviewId);
        fixture.findings.takeAside(reviewId, validating.id(), 1, false);
        pushRebasedHead(fixture, "+added");

        fixture.service.update(reviewId);

        ReviewRun carried = fixture.store.listRuns(reviewId).getLast();
        assertThat(carried.id()).isNotEqualTo(validating.id());
        assertThat(carried.state()).isEqualTo(ReviewRun.State.ACCEPTED);
        ReviewAnchor moved = new ReviewAnchor("src/App.java", "RIGHT", 12, 12, ImmutableList.of("added"), ImmutableList.of(12));
        assertThat(carried.currentStep().flatMap(ReviewStep::validation).orElseThrow().candidates()).extracting(ReviewCandidateValidation::aside)
                .containsExactly(Optional.empty(), Optional.of(new ReviewAside(Optional.of(moved), waiting.comment(), waiting.why())));
        assertThat(fixture.findings.takeAside(reviewId, carried.id(), 2, true).anchor()).contains(moved);
    }

    @Test
    void aDifferentChangeOrAFindingRevisedSinceAcceptanceStartsAnotherReview()
    {
        Fixture changed = new Fixture();
        ReviewFinding read = acceptReviewWithOneSupportedFinding(changed);
        pushRebasedHead(changed, "+added differently");

        changed.service.update(read.reviewId());

        assertThat(changed.store.listRuns(read.reviewId())).hasSize(2);
        assertThat(changed.store.listRuns(read.reviewId()).getLast().state()).isEqualTo(ReviewRun.State.RUNNING);
        verifyShortRead(changed);

        Fixture revised = new Fixture();
        ReviewFinding original = acceptReviewWithOneSupportedFinding(revised);
        revised.store.updateFinding(original.revised(original.title(), "A discussion reworded the claim", Optional.empty(), original.severity(), original.anchor(),
                original.evidence(), HEAD, NOW));
        pushRebasedHead(revised, "+added");

        revised.service.update(original.reviewId());

        assertThat(revised.store.listRuns(original.reviewId()).getLast().state()).isEqualTo(ReviewRun.State.RUNNING);
        verify(revised.git, never()).runLocalBoundedStdout(eq(REPOSITORY), any(Duration.class), anyInt(), anyList());
        verifyShortRead(revised);
    }

    /** Beside the two turns of the first review, only the second reader started, for a run that reads only the new lines. */
    private static void verifyShortRead(Fixture fixture)
    {
        ReviewRun run = fixture.store.listRuns(fixture.store.listOpenReviews().getFirst().id()).getLast();
        assertThat(run.newLinesOnly()).isTrue();
        verify(fixture.sweeps).start(any(AgentReview.class), eq(run), any(AgentTask.class), any(Runnable.class));
        verify(fixture.turns, times(2)).start(any(StartAgentTurnCommand.class));
    }

    @ParameterizedTest
    @ValueSource(ints = {ReviewNewLines.LIMIT, ReviewNewLines.LIMIT + 1})
    void onlyASmallPushGetsAReadOfItsNewLines(int added)
    {
        String reviewId = acceptReviewWithOneSupportedFinding(fixture).reviewId();
        pushLines(fixture, NEW_HEAD, added);

        fixture.service.update(reviewId, Optional.empty());

        ReviewRun run = fixture.store.listRuns(reviewId).getLast();
        assertThat(run.scope()).isEqualTo(added > ReviewNewLines.LIMIT ? ReviewRun.Scope.FULL : ReviewRun.Scope.INCREMENTAL);
        assertThat(run.priorHeadSha()).contains(HEAD);
        verify(fixture.turns, times(added > ReviewNewLines.LIMIT ? 3 : 2)).start(any(StartAgentTurnCommand.class));
    }

    @Test
    void theUsersOwnWordsAskForTheWholeChangeAfterASmallPush()
    {
        String reviewId = acceptReviewWithOneSupportedFinding(fixture).reviewId();
        pushLines(fixture, NEW_HEAD, 1);

        fixture.service.update(reviewId, Optional.of("Check the locks"));

        assertThat(fixture.store.listRuns(reviewId).getLast().scope()).isEqualTo(ReviewRun.Scope.FULL);
    }

    @Test
    void aSmallPushIsReadAndCheckedWithoutATurn()
    {
        ReviewFinding draft = acceptReviewWithOneSupportedFinding(fixture);
        String reviewId = draft.reviewId();
        ShortRead read = new ShortRead(fixture.store);
        pushDiff(read.fixture, NEW_HEAD, "@@ -1,2 +11,5 @@\n context\n+added\n+first\n+second\n");
        read.leads("first", "second", "third", "fourth", "fifth");
        read.check = batch -> batch.forEach(candidate -> {
            switch (candidate) {
                case "1" -> read.support(reviewId, candidate, 13, "low");
                case "2" -> read.reject(reviewId, candidate, ReviewCandidateValidation.Reason.SMALL_COST);
                case "3" -> read.reject(reviewId, candidate, ReviewCandidateValidation.Reason.WRONG);
                case "5" -> read.support(reviewId, candidate, 14, "high");
                default -> {}
            }
        });

        read.fixture.service.update(reviewId, Optional.empty());

        ReviewRun run = read.fixture.store.listRuns(reviewId).getLast();
        assertThat(run.newLinesOnly()).isTrue();
        assertThat(run.active()).isTrue();
        read.finish();

        ReviewRun accepted = read.fixture.store.findRun(run.id()).orElseThrow();
        assertThat(accepted.state()).isEqualTo(ReviewRun.State.ACCEPTED);
        assertThat(accepted.outcome()).isEmpty();
        assertThat(accepted.coverage().orElseThrow().complete()).isTrue();
        assertThat(read.fixture.store.findReview(reviewId).orElseThrow().latestCompletedRunId()).contains(run.id());
        ReviewValidation report = accepted.currentStep().orElseThrow().validation().orElseThrow();
        // The most severe first; the draft of the first review stays selected by its own report.
        assertThat(report.selectedFindingIds()).containsExactly("new-5", "new-1");
        assertThat(report.candidates()).extracting(ReviewCandidateValidation::outcome, ReviewCandidateValidation::reason,
                value -> value.aside().map(ReviewAside::comment)).containsExactly(
                tuple(ReviewCandidateValidation.Outcome.SUPPORTED, Optional.empty(), Optional.empty()),
                tuple(ReviewCandidateValidation.Outcome.REJECTED, Optional.of(ReviewCandidateValidation.Reason.SMALL_COST), Optional.of("why not 2")),
                tuple(ReviewCandidateValidation.Outcome.REJECTED, Optional.of(ReviewCandidateValidation.Reason.WRONG), Optional.empty()),
                tuple(ReviewCandidateValidation.Outcome.UNRESOLVED, Optional.empty(), Optional.of("Nit at src/App.java:13: fourth is unclear. The author should: Say it plainly.")),
                tuple(ReviewCandidateValidation.Outcome.SUPPORTED, Optional.empty(), Optional.empty()),
                tuple(ReviewCandidateValidation.Outcome.SUPPORTED, Optional.empty(), Optional.empty()));
        ReviewFinding kept = read.fixture.store.findFinding(draft.id()).orElseThrow();
        assertThat(kept.validatedHeadSha()).isEqualTo(NEW_HEAD);
        assertThat(kept.outdated()).isFalse();
        assertThat(kept.anchor()).contains(new ReviewAnchor("src/App.java", "RIGHT", 12, 12, ImmutableList.of("added"), ImmutableList.of(12)));
        assertThat(ReviewSelection.selected(kept, read.fixture.store.listRuns(reviewId))).isTrue();
        assertThat(read.fixture.service.get(reviewId).review().followUpPaused()).isFalse();
        verify(read.fixture.turns, never()).start(any(StartAgentTurnCommand.class));
    }

    @Test
    void aSmallPushWithNothingToSayEndsWithTheEarlierDraftsOnly()
    {
        ReviewFinding draft = acceptReviewWithOneSupportedFinding(fixture);
        ShortRead read = new ShortRead(fixture.store);
        // The only new thing is a line taken out, and the draft's own line was rewritten.
        pushDiff(read.fixture, NEW_HEAD, "@@ -1,2 +1,2 @@\n context\n-old\n+rewritten\n");
        read.leads();

        read.fixture.service.update(draft.reviewId(), Optional.empty());
        read.finish();

        ReviewRun run = read.fixture.store.listRuns(draft.reviewId()).getLast();
        assertThat(run.state()).isEqualTo(ReviewRun.State.ACCEPTED);
        assertThat(run.currentStep().orElseThrow().validation().orElseThrow().candidates()).isEmpty();
        ReviewFinding kept = read.fixture.store.findFinding(draft.id()).orElseThrow();
        assertThat(kept.outdated()).isTrue();
        assertThat(kept.state()).isEqualTo(ReviewFinding.State.OPEN);
        assertThat(kept.validatedHeadSha()).isEqualTo(HEAD);
        assertThat(read.checked).isEmpty();
    }

    @Test
    void stoppingAReadOfTheNewLinesLeavesTheDraftsAsTheyWere()
    {
        ReviewFinding draft = acceptReviewWithOneSupportedFinding(fixture);
        String reviewId = draft.reviewId();
        ShortRead read = new ShortRead(fixture.store);
        pushDiff(read.fixture, NEW_HEAD, "@@ -1,2 +1,2 @@\n context\n+rewritten\n");
        read.leads("first");
        read.check = batch -> batch.forEach(candidate -> read.reject(reviewId, candidate, ReviewCandidateValidation.Reason.STYLE));
        read.fixture.service.update(reviewId, Optional.empty());

        read.fixture.service.stop(reviewId);

        ReviewRun stopped = read.fixture.store.listRuns(reviewId).getLast();
        assertThat(stopped.state()).isEqualTo(ReviewRun.State.STOPPED);
        assertThat(stopped.outcome()).contains("Stopped by the user");
        read.finish();
        assertThat(read.fixture.store.findRun(stopped.id())).contains(stopped);
        assertThat(read.fixture.store.findFinding(draft.id())).contains(draft);
        assertThat(read.checked).isEmpty();

        read.fixture.service.resume(reviewId);
        read.finish();

        ReviewRun again = read.fixture.store.listRuns(reviewId).getLast();
        assertThat(again.id()).isNotEqualTo(stopped.id());
        assertThat(again.newLinesOnly()).isTrue();
        assertThat(again.state()).isEqualTo(ReviewRun.State.ACCEPTED);
        assertThat(read.checked).containsExactly(ImmutableSet.of("1"));
    }

    @Test
    void aRestartGoesOnWithAReadOfTheNewLinesWhereItStopped()
    {
        String reviewId = acceptReviewWithOneSupportedFinding(fixture).reviewId();
        ShortRead reading = new ShortRead(fixture.store);
        pushDiff(reading.fixture, NEW_HEAD, "@@ -1,2 +1,4 @@\n context\n+added\n+first\n+second\n");
        reading.fixture.service.update(reviewId, Optional.empty());
        String runId = reading.fixture.store.listRuns(reviewId).getLast().id();

        // The app quits while the new lines are read, and again while the second of two candidates is checked.
        ShortRead checking = new ShortRead(fixture.store);
        checking.leads("first", "second");
        checking.fixture.service.reconcile(reviewId);
        checking.jobs.remove().run();
        assertThat(checking.fixture.store.findRun(runId).orElseThrow().investigation().orElseThrow().candidates()).hasSize(2);
        assertThat(checking.jobs).hasSize(1);
        checking.reject(reviewId, "1", ReviewCandidateValidation.Reason.WRONG);

        ShortRead last = new ShortRead(fixture.store);
        last.answer = () -> {
            throw new AssertionError("The new lines were read already");
        };
        last.check = batch -> batch.forEach(candidate -> last.reject(reviewId, candidate, ReviewCandidateValidation.Reason.STYLE));
        last.fixture.service.reconcile(reviewId);
        last.finish();

        assertThat(last.checked).containsExactly(ImmutableSet.of("2"));
        assertThat(fixture.store.listRuns(reviewId)).hasSize(2);
        ReviewRun accepted = fixture.store.findRun(runId).orElseThrow();
        assertThat(accepted.state()).isEqualTo(ReviewRun.State.ACCEPTED);
        assertThat(accepted.currentStep().orElseThrow().validation().orElseThrow().candidates()).extracting(ReviewCandidateValidation::reason).startsWith(
                Optional.of(ReviewCandidateValidation.Reason.WRONG), Optional.of(ReviewCandidateValidation.Reason.STYLE));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aReadOfTheNewLinesThatFailedIsNeverAResult(boolean read)
    {
        ReviewFinding draft = acceptReviewWithOneSupportedFinding(fixture);
        String reviewId = draft.reviewId();
        String baseline = fixture.store.findReview(reviewId).orElseThrow().latestCompletedRunId().orElseThrow();
        ShortRead failing = new ShortRead(fixture.store);
        pushDiff(failing.fixture, NEW_HEAD, "@@ -1,2 +1,2 @@\n context\n+rewritten\n");
        if (read) {
            failing.leads("first");
            failing.check = _ -> {
                throw new AgentUnavailableException("The checker could not start");
            };
        }
        else {
            failing.answer = () -> new LaneAgents.Answer(new TurnResult.Failed(TurnResult.Failure.USAGE_LIMIT, "You've hit your limit", false, Duration.ZERO),
                    Optional.empty(), Usage.NONE);
        }

        failing.fixture.service.update(reviewId, Optional.empty());
        failing.finish();

        ReviewRun failed = failing.fixture.store.listRuns(reviewId).getLast();
        assertThat(failed.state()).isEqualTo(ReviewRun.State.FAILED);
        assertThat(failed.outcome()).contains(read ? "What the new lines brought up could not be checked" : "The new lines could not be read: You've hit your limit");
        assertThat(failing.fixture.store.findReview(reviewId).orElseThrow().latestCompletedRunId()).contains(baseline);
        assertThat(failing.fixture.store.findFinding(draft.id())).contains(draft);

        failing.leads();
        failing.fixture.service.resume(reviewId);
        failing.finish();

        assertThat(failing.fixture.store.listRuns(reviewId)).extracting(ReviewRun::newLinesOnly).containsExactly(false, true, true);
        assertThat(failing.fixture.store.listRuns(reviewId).getLast().state()).isEqualTo(ReviewRun.State.ACCEPTED);
    }

    @Test
    void afterAReadOfTheNewLinesOnlyTheUsersButtonAsksForTheWholeChange()
    {
        ReviewFinding draft = acceptReviewWithOneSupportedFinding(fixture);
        String reviewId = draft.reviewId();
        ShortRead read = new ShortRead(fixture.store);
        // The draft becomes outdated, which must not ask for another review by itself.
        pushDiff(read.fixture, NEW_HEAD, "@@ -1,2 +1,2 @@\n context\n+rewritten\n");
        read.leads("first");
        read.check = batch -> batch.forEach(candidate -> read.support(reviewId, candidate, 2, "low"));
        read.fixture.service.update(reviewId, Optional.empty());
        read.finish();
        assertThat(read.fixture.store.findFinding(draft.id()).orElseThrow().outdated()).isTrue();

        read.fixture.service.update(reviewId);
        read.fixture.service.resume(reviewId);
        assertThat(read.fixture.store.listRuns(reviewId)).hasSize(2);

        read.fixture.service.update(reviewId, Optional.empty());

        ReviewRun whole = read.fixture.store.listRuns(reviewId).getLast();
        assertThat(whole.scope()).isEqualTo(ReviewRun.Scope.FULL);
        assertThat(whole.headSha()).isEqualTo(NEW_HEAD);
        verify(read.fixture.turns).start(any(StartAgentTurnCommand.class));

        // Trying a full review again never turns into the short read.
        TurnId turn = TurnId.valueOf(whole.turnIds().getLast());
        AgentTurn failed = settledTurn(turn, TurnState.FAILED, Optional.of("The provider stopped"));
        read.fixture.acceptedTurns.replaceAll((_, accepted) -> accepted.id().equals(turn) ? failed : accepted);
        read.fixture.store.updateRun(whole.ended(ReviewRun.State.FAILED, Optional.of("The provider stopped"), NOW));
        read.fixture.service.resume(reviewId);
        assertThat(read.fixture.store.listRuns(reviewId)).extracting(ReviewRun::scope).containsExactly(
                ReviewRun.Scope.FULL, ReviewRun.Scope.INCREMENTAL, ReviewRun.Scope.FULL, ReviewRun.Scope.FULL);
    }

    @Test
    void aReadOfTheNewLinesDropsWhatAnUnfinishedReviewSaved()
    {
        ReviewFinding draft = acceptReviewWithOneSupportedFinding(fixture);
        String reviewId = draft.reviewId();
        pushLines(fixture, NEW_HEAD, ReviewNewLines.LIMIT + 1);
        fixture.service.update(reviewId, Optional.empty());
        ReviewRun unfinished = fixture.store.listRuns(reviewId).getLast();
        fixture.store.insertFinding(finding("unsettled", reviewId, unfinished.id(), 1, ReviewFinding.State.OPEN));
        fixture.store.updateRun(unfinished.ended(ReviewRun.State.FAILED, Optional.of("The provider stopped"), NOW));
        assertThat(fixture.store.findFinding(draft.id()).orElseThrow().outdated()).isTrue();

        ShortRead read = new ShortRead(fixture.store);
        String thirdHead = "c".repeat(40);
        pushDiff(read.fixture, thirdHead, "@@ -1,2 +1,3 @@\n context\n+added\n+first\n");
        read.leads();
        read.fixture.service.update(reviewId, Optional.empty());
        read.finish();

        ReviewFinding dropped = read.fixture.store.findFinding("unsettled").orElseThrow();
        assertThat(dropped.state()).isEqualTo(ReviewFinding.State.WITHDRAWN);
        // The accepted draft is good again: the lines it is about never changed.
        ReviewFinding kept = read.fixture.store.findFinding(draft.id()).orElseThrow();
        assertThat(kept.outdated()).isFalse();
        assertThat(kept.validatedHeadSha()).isEqualTo(thirdHead);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aRebaseAfterAReadOfTheNewLinesKeepsItsResult(boolean reviewedAgain)
    {
        ReviewFinding draft = acceptReviewWithOneSupportedFinding(fixture);
        String reviewId = draft.reviewId();
        ShortRead read = new ShortRead(fixture.store);
        pushDiff(read.fixture, NEW_HEAD, "@@ -1,2 +1,2 @@\n context\n+rewritten\n");
        read.leads("first");
        read.check = batch -> batch.forEach(candidate -> read.support(reviewId, candidate, 2, "low"));
        read.fixture.service.update(reviewId, Optional.empty());
        read.finish();
        if (reviewedAgain) {
            read.fixture.service.update(reviewId, Optional.empty());
            read.fixture.store.updateRun(read.fixture.store.listRuns(reviewId).getLast().ended(ReviewRun.State.STOPPED, Optional.of("Stopped by the user"), NOW));
            read.finish();
        }

        String rebased = "c".repeat(40);
        pushDiff(read.fixture, rebased, "@@ -1,2 +11,2 @@\n context\n+rewritten\n");
        when(read.fixture.git.patchId(eq(REPOSITORY), anyString())).thenReturn(ok("the same patch"));
        when(read.fixture.git.runLocalBoundedStdout(eq(REPOSITORY), any(Duration.class), anyInt(), anyList())).thenReturn(ok("the same change"));
        read.leads();
        read.fixture.service.update(reviewId, Optional.empty());

        // A full review that did not finish marked the drafts for another look, so what is new is read once more instead.
        ReviewRun latest = read.fixture.store.listRuns(reviewId).getLast();
        assertThat(latest.headSha()).isEqualTo(rebased);
        assertThat(latest.newLinesOnly()).isTrue();
        assertThat(latest.active()).isEqualTo(reviewedAgain);
        assertThat(latest.outcome().isPresent()).isEqualTo(!reviewedAgain);
        read.finish();

        ReviewFinding found = read.fixture.store.findFinding("new-1").orElseThrow();
        assertThat(found.outdated()).isFalse();
        assertThat(found.validatedHeadSha()).isEqualTo(rebased);
        assertThat(found.anchor().orElseThrow().startLine()).isEqualTo(12);
        assertThat(read.fixture.store.findFinding(draft.id()).orElseThrow().outdated()).isTrue();
        assertThat(read.fixture.store.findReview(reviewId).orElseThrow().latestCompletedRunId()).contains(latest.id());
    }

    /**
     * The app after a restart, on a store with a review: the second reader answers and the checker decides as scripted, and each job
     * waits in {@code jobs} until the test runs it, as it would on a thread of its own.
     */
    private static final class ShortRead
    {
        private final Queue<Runnable> jobs = new ArrayDeque<>();
        private final List<Set<String>> checked = new ArrayList<>();
        private final Fixture fixture;
        private Supplier<LaneAgents.Answer> answer = () -> {
            throw new AssertionError("No answer is scripted");
        };
        private Consumer<Set<String>> check = _ -> {};

        private ShortRead(AgentReviewStore store)
        {
            ReviewHelperTokens tokens = mock(ReviewHelperTokens.class);
            ReviewTools tools = mock(ReviewTools.class);
            when(tools.checkerTools(anyString(), anyString(), any(), any(), any())).thenAnswer(invocation -> {
                checked.add(ImmutableSet.copyOf(invocation.<Set<String>>getArgument(3)));
                return ImmutableList.of();
            });
            ReviewSweep sweeps = new ReviewSweep(store, mock(PullRequestService.class), mock(MemoryDelivery.class), tokens, provider(_ -> Optional.empty()), jobs::add,
                    (_, _, _, _) -> answer.get());
            fixture = new Fixture(false, store, sweeps, new ReviewChecker(store, tools, sweeps, tokens, mock(AgentTaskStore.class), jobs::add, (_, _, _, _) -> {
                check.accept(checked.getLast());
                return Usage.NONE;
            }));
        }

        private void leads(String... claims)
        {
            String leads = Stream.of(claims).map("""
                    {"path":"src/App.java","line":13,"lens":"words","kind":"nit","claim":"%s is unclear.","ask":"Say it plainly."}"""::formatted).collect(joining(","));
            answer = () -> new LaneAgents.Answer(new TurnResult.Completed("{\"leads\":[" + leads + "]}", Usage.NONE, Duration.ZERO), Optional.empty(), Usage.NONE);
        }

        /** What the checker's tools save for a candidate that holds. */
        private void support(String reviewId, String candidate, int line, String severity)
        {
            ReviewRun run = fixture.store.listRuns(reviewId).getLast();
            ReviewFinding saved = finding("new-" + candidate, reviewId, run.id(), Integer.parseInt(candidate), ReviewFinding.State.OPEN);
            ReviewDiffAnchors anchors = ReviewDiffAnchors.of(run.diff());
            ReviewDiffAnchors.Line about = anchors.hunks("src/App.java").getFirst().lines().stream().filter(value -> value.side().equals("RIGHT") && value.line() == line)
                    .findFirst().orElseThrow();
            fixture.store.insertFinding(saved.revised(saved.title(), saved.body(), Optional.empty(), Optional.of(severity),
                    Optional.of(anchors.range(about.id(), Optional.empty())), ImmutableList.of(), run.headSha(), NOW));
            fixture.store.updateRun(run.withCheck(new ReviewCandidateCheck(candidate, ReviewCandidateCheck.Outcome.SUPPORTED, "The line says so", ImmutableList.of("E1"),
                    Optional.of(saved.id()), Optional.of(saved.revision() + 1)), NOW));
        }

        private void reject(String reviewId, String candidate, ReviewCandidateValidation.Reason reason)
        {
            fixture.store.updateRun(fixture.store.listRuns(reviewId).getLast().withCheck(new ReviewCandidateCheck(candidate, ReviewCandidateCheck.Outcome.REJECTED,
                    "Read at the head", ImmutableList.of("E1"), Optional.empty(), Optional.empty(), Optional.of(reason),
                    reason.holds() ? Optional.of(new ReviewAside(Optional.empty(), "why not " + candidate, "It costs little")) : Optional.empty()), NOW));
        }

        private void finish()
        {
            while (!jobs.isEmpty()) {
                jobs.remove().run();
            }
        }
    }

    /** An accepted, complete review at {@code HEAD} whose one open finding its validation supported and selected. */
    private static ReviewFinding acceptReviewWithOneSupportedFinding(Fixture fixture)
    {
        String reviewId = fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(), Optional.empty()).review().id();
        ReviewRun run = fixture.store.listRuns(reviewId).getLast();
        ReviewFinding finding = fixture.store.insertFinding(finding("finding-1", reviewId, run.id(), 1, ReviewFinding.State.OPEN));
        ReviewEvidence evidence = new ReviewEvidence("E1", "src/App.java", "frozen head", "new Parser()", "allocation");
        ReviewInvestigation investigation = new ReviewInvestigation("Parser lifetime", ImmutableList.of("src/App.java"), ImmutableList.of("E1"),
                ImmutableList.of(discoveryCandidate(1, "The parser may leak")), ImmutableList.of(), ImmutableList.of(), Optional.empty(), perspectives(), Optional.empty());
        ReviewRun validating = beginValidation(fixture, fixture.store.updateRun(run.withEvidence("E1", evidence, NOW)), investigation);
        ReviewCandidateValidation supported = new ReviewCandidateValidation(1, ReviewCandidateValidation.Outcome.SUPPORTED, "The owner never closes the parser",
                ImmutableList.of("E1"), "No counterexample found", Optional.of(finding.id()), Optional.of(finding.revision()), Optional.empty());
        ReviewValidation report = new ReviewValidation(1, ImmutableList.of(supported), coverage(), ImmutableList.of(), ImmutableList.of(finding.id()), "Selection recorded",
                ImmutableList.of(), Optional.empty());
        fixture.store.updateRun(validating.withCoverage(coverage(), NOW).replaceCurrentStep(validating.currentStep().orElseThrow().withValidation(report), NOW));
        settleCurrentTurn(fixture, validating);
        fixture.service.reconcile(reviewId);
        assertThat(fixture.store.findRun(run.id()).orElseThrow().state()).isEqualTo(ReviewRun.State.ACCEPTED);
        return fixture.store.findFinding(finding.id()).orElseThrow();
    }

    /**
     * The pull request now sits at {@code NEW_HEAD}, rebased so that its hunk moved ten lines down, with the working copy
     * already caught up. Both ranges have the same commit message, and the new range adds {@code addedLine}.
     */
    private static void pushRebasedHead(Fixture fixture, String addedLine)
    {
        when(fixture.git.patchId(eq(REPOSITORY), anyString()))
                .thenAnswer(invocation -> new GitCommandRunner().patchId(Path.of("."), invocation.getArgument(1)));

        pushHead(fixture, NEW_HEAD);
        when(fixture.git.run(REPOSITORY, "merge-base", "--is-ancestor", HEAD, NEW_HEAD)).thenReturn(new GitCommandRunner.Result(1, "", false));
        when(fixture.worktrees.inspect(taskWorktree())).thenReturn(new WorktreeSnapshot(taskWorktree(), NEW_HEAD, false, false, false));
        when(fixture.pullRequests.getValidatedPullRequestDiffFiles(fixture.route, NEW_HEAD))
                .thenReturn(ImmutableList.of(new DiffFile("src/App.java", "modified", 1, 0, "@@ -1,2 +11,3 @@\n context\n+added\n")));
        when(fixture.git.runLocalBoundedStdout(eq(REPOSITORY), any(Duration.class), anyInt(), anyList())).thenAnswer(invocation -> {
            List<String> arguments = invocation.getArgument(3);
            boolean rebased = arguments.getLast().contains(NEW_HEAD);
            return ok(arguments.getFirst().equals("log") ? "Fix the parser\n\u001e\n"
                    : "diff --git a/src/App.java b/src/App.java\nindex " + (rebased ? "333..444" : "111..222") + " 100644\n--- a/src/App.java\n+++ b/src/App.java\n"
                            + "@@ -1,2 +" + (rebased ? 11 : 1) + ",3 @@\n context\n" + (rebased ? addedLine : "+added") + "\n");
        });
    }

    private static Fixture rewrittenHistory()
    {
        return rewrittenHistory(false);
    }

    private static Fixture rewrittenHistory(boolean gitLab)
    {
        Fixture fixture = new Fixture(gitLab);
        String reviewId = fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(), Optional.empty()).review().id();
        ReviewRun run = fixture.store.listRuns(reviewId).getLast();
        ReviewRun validating = beginValidation(fixture, run);
        completeCleanReview(fixture, validating);
        fixture.service.reconcile(reviewId);
        pushHead(fixture, NEW_HEAD);
        when(fixture.git.run(REPOSITORY, "merge-base", "--is-ancestor", HEAD, NEW_HEAD)).thenReturn(new GitCommandRunner.Result(1, "", false));
        return fixture;
    }

    private static List<String> fastForward(String head)
    {
        return ImmutableList.of("-c", "core.hooksPath=/dev/null", "merge", "--ff-only", "--no-overwrite-ignore", head);
    }

    private static List<String> realign(String head)
    {
        return ImmutableList.of("-c", "core.hooksPath=/dev/null", "checkout", "--no-overwrite-ignore", "--no-recurse-submodules", "-B", taskWorktree().generatedBranch(), head);
    }

    /** The hosting provider and the fetched pull request ref both report the given head. */
    private static void threeCommits(Fixture fixture)
    {
        when(fixture.git.run(REPOSITORY, "log", "--reverse", GitText.format("%H", "%an", "%s"), MERGE_BASE + ".." + HEAD)).thenReturn(ok(
                FIELD + FIRST_COMMIT + FIELD + "Alice" + FIELD + "Add the parser\n" + FIELD + SECOND_COMMIT + FIELD + "Alice" + FIELD + "Reset the parser\n"
                        + FIELD + HEAD + FIELD + "Alice" + FIELD + "Fix the parser\n"));
    }

    private static void pushHead(Fixture fixture, String head)
    {
        when(fixture.pullRequests.findHeadSha(fixture.route)).thenReturn(Optional.of(head));
        when(fixture.git.run(REPOSITORY, "rev-parse", "--verify", "refs/shifting/review/" + NUMBER + "^{commit}")).thenReturn(ok(head));
        when(fixture.git.run(REPOSITORY, "merge-base", head, BASE_SHA)).thenReturn(ok(MERGE_BASE));
        when(fixture.git.run(REPOSITORY, "log", "--reverse", GitText.format("%H", "%an", "%s"), MERGE_BASE + ".." + head))
                .thenReturn(ok(FIELD + head + FIELD + "Alice" + FIELD + "Fix the parser\n"));
    }

    /** The given head adds this many lines that no other head has, and the working copy has caught up with it. */
    private static void pushLines(Fixture fixture, String head, int count)
    {
        pushDiff(fixture, head, "@@ -1,1 +1," + (count + 1) + " @@\n context\n"
                + IntStream.rangeClosed(1, count).mapToObj(line -> "+" + head.charAt(0) + line + "\n").collect(joining()));
    }

    private static void pushDiff(Fixture fixture, String head, String patch)
    {
        pushHead(fixture, head);
        when(fixture.worktrees.inspect(taskWorktree())).thenReturn(new WorktreeSnapshot(taskWorktree(), head, false, false, false));
        when(fixture.pullRequests.getValidatedPullRequestDiffFiles(fixture.route, head)).thenReturn(ImmutableList.of(
                new DiffFile("src/App.java", "modified", (int) patch.lines().filter(line -> line.startsWith("+")).count(), 0, patch)));
    }

    private static AgentTask idleTask()
    {
        return created(TASK_ID, true, "Review owner/repo#7", TitleSource.USER, LANE, taskWorktree(), DEFAULTS, NOW);
    }

    private static AgentTask busyTask()
    {
        return idleTask().claimWorktreeMutation(WorktreeMutationClaim.turn(TURN_ONE, NOW), NOW);
    }

    private static TaskWorktree taskWorktree()
    {
        return new TaskWorktree(
                TASK_ID,
                WORKSPACE,
                new RepositoryIdentity("owner", "repo"),
                Path.of("/tmp/shifting/worktrees").resolve(TASK_ID.toString()),
                "shifting/task/" + TASK_ID,
                HEAD);
    }

    private static AgentTurn settledTurn(TurnId turnId, TurnState state, Optional<String> terminalReason)
    {
        return new AgentTurn(
                turnId,
                TASK_ID,
                "review-run",
                state,
                0,
                NOW,
                Optional.of(NOW),
                Optional.of(NOW),
                Optional.empty(),
                Optional.empty(),
                false,
                Optional.empty(),
                Optional.of(SETTINGS),
                terminalReason,
                Optional.empty(),
                AgentMetrics.empty());
    }

    private static QueuedAgentInput queuedInput()
    {
        return QueuedAgentInput.queued(QUEUED_INPUT, TASK_ID, 1, "review-ask", new BlobRef("queued.txt", "text/plain", 4), typed("Queued question"), SETTINGS, NOW);
    }

    private static ReviewInvestigation investigation()
    {
        return new ReviewInvestigation("Each parser invocation owns fresh state", ImmutableList.of("src/App.java"),
                ImmutableList.of(), ImmutableList.of(), ImmutableList.of(), ImmutableList.of(), Optional.empty(), perspectives(), Optional.empty());
    }

    private static ReviewRun beginCandidateValidation(Fixture fixture)
    {
        return beginCandidateValidation(fixture, ImmutableList.of("The parser may leak"));
    }

    private static ReviewRun beginCandidateValidation(Fixture fixture, List<String> hypotheses)
    {
        String reviewId = fixture.service.start(WORKSPACE, REPO, NUMBER, ImmutableList.of(), Optional.empty()).review().id();
        ReviewRun run = fixture.store.listRuns(reviewId).getLast();
        ImmutableList.Builder<ReviewCandidate> candidates = ImmutableList.builder();
        for (int index = 0; index < hypotheses.size(); index++) {
            candidates.add(discoveryCandidate(index + 1, hypotheses.get(index)));
        }
        ReviewInvestigation investigation = new ReviewInvestigation("Parser lifetime", ImmutableList.of("src/App.java"), ImmutableList.of("E1"),
                candidates.build(), ImmutableList.of(), ImmutableList.of(), Optional.empty(), perspectives(), Optional.empty());
        ReviewEvidence evidence = new ReviewEvidence("E1", "src/App.java", "frozen head", "new Parser()", "allocation");
        fixture.store.updateRun(sealInvestigation(run.withInvestigation(investigation, NOW).withEvidence("E1", evidence, NOW)));
        settleCurrentTurn(fixture, run);
        fixture.service.reconcile(reviewId);
        return fixture.store.findRun(run.id()).orElseThrow();
    }

    private static ReviewCandidateValidation candidate(ReviewCandidateValidation.Outcome outcome)
    {
        Optional<ReviewEvidenceRequest> request = outcome == ReviewCandidateValidation.Outcome.NEEDS_EVIDENCE
                ? Optional.of(new ReviewEvidenceRequest("Does the caller close the parser?", "Inspect the caller finally block", "A guaranteed close rejects the leak"))
                : Optional.empty();
        return new ReviewCandidateValidation(1, outcome, "Parser ownership checked", ImmutableList.of("E1"),
                "Caller cleanup must be checked", Optional.empty(), Optional.empty(), request);
    }

    private static void submitCandidateValidation(Fixture fixture, ReviewRun run, ReviewCandidateValidation.Outcome outcome)
    {
        int revision = run.steps().stream().filter(step -> step.investigation().isPresent()).reduce((first, second) -> second).orElseThrow().number();
        ReviewCoverage coverage = outcome == ReviewCandidateValidation.Outcome.REJECTED
                ? coverage() : new ReviewCoverage(false, ImmutableList.of("Parser ownership unresolved"), ImmutableList.of(), NOW);
        ReviewValidation report = new ReviewValidation(revision, ImmutableList.of(candidate(outcome)), coverage, ImmutableList.of(), ImmutableList.of(), "Selection recorded",
                ImmutableList.of(), Optional.empty());
        fixture.store.updateRun(run.replaceCurrentStep(run.currentStep().orElseThrow().withValidation(report), NOW));
        settleCurrentTurn(fixture, run);
    }

    /** A run that spent both evidence rounds on candidate 1 and now validates for the last time. */
    private static ReviewRun spendEvidenceRounds(Fixture fixture)
    {
        ReviewRun current = beginCandidateValidation(fixture);
        for (int round = 0; round < 2; round++) {
            submitCandidateValidation(fixture, current, ReviewCandidateValidation.Outcome.NEEDS_EVIDENCE);
            fixture.service.reconcile(current.reviewId());
            ReviewRun collecting = fixture.store.findRun(current.id()).orElseThrow();
            finishEvidenceCollection(fixture, collecting, Optional.of("The integration dependency is unavailable"));
            fixture.service.reconcile(current.reviewId());
            current = fixture.store.findRun(current.id()).orElseThrow();
        }
        return current;
    }

    private static void finishEvidenceCollection(Fixture fixture, ReviewRun run, Optional<String> limitation)
    {
        ReviewInvestigation previous = run.investigation().orElseThrow();
        ReviewInvestigation report = new ReviewInvestigation(
                previous.changeMap(), previous.reviewedFiles(), previous.contextEvidenceRefs(), previous.candidates(), ImmutableList.of(),
                ImmutableList.of(new ReviewEvidenceAnswer(1, "Read the caller and checked the cleanup path", ImmutableList.of("E1"), limitation)),
                Optional.empty(), perspectives(), Optional.empty());
        fixture.store.updateRun(sealInvestigation(run.withInvestigation(report, NOW)));
        settleCurrentTurn(fixture, run);
    }

    private static void settleCurrentTurn(Fixture fixture, ReviewRun run)
    {
        TurnId turn = TurnId.valueOf(run.turnIds().getLast());
        when(fixture.turns.get(turn)).thenReturn(settledTurn(turn, TurnState.COMPLETED, Optional.empty()));
    }

    private static ReviewRun sealInvestigation(ReviewRun run)
    {
        return run.replaceCurrentStep(run.currentStep().orElseThrow().withInvestigation(run.investigation().orElseThrow()), NOW);
    }

    private static ReviewRun beginValidation(Fixture fixture, ReviewRun run)
    {
        return beginValidation(fixture, run, investigation());
    }

    private static ReviewRun beginValidation(Fixture fixture, ReviewRun run, ReviewInvestigation investigation)
    {
        fixture.store.updateRun(sealInvestigation(run.withInvestigation(investigation, NOW)));
        when(fixture.turns.get(TurnId.valueOf(run.turnIds().getLast())))
                .thenReturn(settledTurn(TurnId.valueOf(run.turnIds().getLast()), TurnState.COMPLETED, Optional.empty()));
        fixture.service.reconcile(run.reviewId());
        return fixture.store.findRun(run.id()).orElseThrow();
    }

    private static void completeCleanReview(Fixture fixture, ReviewRun run)
    {
        completeValidation(fixture, run);
    }

    private static void completeValidation(Fixture fixture, ReviewRun run)
    {
        int investigationStep = run.steps().stream().filter(step -> step.investigation().isPresent()).reduce((first, second) -> second).orElseThrow().number();
        ReviewValidation report = new ReviewValidation(investigationStep, ImmutableList.of(), coverage(), ImmutableList.of(), ImmutableList.of(), "Selection recorded",
                ImmutableList.of(), Optional.empty());
        fixture.store.updateRun(run.withCoverage(coverage(), NOW).replaceCurrentStep(run.currentStep().orElseThrow().withValidation(report), NOW));
        TurnId validation = TurnId.valueOf(run.turnIds().getLast());
        when(fixture.turns.get(validation)).thenReturn(settledTurn(validation, TurnState.COMPLETED, Optional.empty()));
    }

    private static ReviewCoverage coverage()
    {
        return new ReviewCoverage(true, ImmutableList.of(), ImmutableList.of(), NOW);
    }

    private static ReviewFinding finding(String findingId, String reviewId, String runId, int ordinal, ReviewFinding.State state)
    {
        return new ReviewFinding(
                findingId,
                reviewId,
                runId,
                ordinal,
                "Reset the parser",
                "The parser keeps state across files",
                Optional.empty(),
                Optional.of("major"),
                Optional.of(new ReviewAnchor("src/App.java", "RIGHT", 3, 3, ImmutableList.of("added"), ImmutableList.of())),
                ImmutableList.of(),
                1,
                state,
                Optional.empty(),
                HEAD,
                false,
                0,
                NOW,
                NOW, ImmutableList.of(), ReviewFinding.Origin.AUTOMATIC, Optional.empty());
    }

    private static PullRequestDetail detail()
    {
        return detail("https://github.test/owner/repo/pull/7");
    }

    private static PullRequestDetail detail(String url)
    {
        return new PullRequestDetail(
                12L,
                REPO,
                NUMBER,
                "Fix the parser",
                url,
                "open",
                false,
                true,
                "clean",
                "alice",
                null,
                NOW,
                NOW,
                null,
                "main",
                "feature",
                "head",
                "Body",
                ImmutableList.of(),
                ImmutableList.of(),
                null,
                ImmutableList.of(),
                1,
                0,
                1,
                0,
                PullRequestDetail.CiStatus.PASSING,
                ImmutableList.of(),
                ImmutableList.of(),
                ImmutableList.of(),
                true);
    }

    private static GitCommandRunner.Result ok(String output)
    {
        return new GitCommandRunner.Result(0, output, false);
    }

    private static final class AutoCheckout
    {
        private String head = HEAD;
        private String entries = "";

        private AutoCheckout(Fixture fixture)
        {
            Path checkout = taskWorktree().canonicalWorktree();
            when(fixture.worktrees.ownedCheckout(taskWorktree())).thenReturn(checkout);
            when(fixture.worktrees.shownCheckout(taskWorktree())).thenReturn(checkout);
            when(fixture.git.run(checkout, "rev-parse", "HEAD", "--symbolic-full-name", "HEAD"))
                    .thenAnswer(invocation -> ok(head + "\nrefs/heads/" + taskWorktree().generatedBranch() + "\n"));
            when(fixture.git.runLocalBoundedStdout(eq(checkout), eq(Duration.ofSeconds(2)), eq(128 * 1024), anyList()))
                    .thenAnswer(invocation -> ok("# branch.oid " + head + "\0# branch.head " + taskWorktree().generatedBranch() + "\0" + entries));
            when(fixture.git.gitPaths(eq(checkout), anyList())).thenAnswer(invocation -> invocation.<List<String>>getArgument(1).stream()
                    .map(name -> checkout.resolve("absent-git-operation").resolve(name)).collect(toImmutableList()));
            when(fixture.worktrees.inspect(taskWorktree())).thenAnswer(invocation -> new WorktreeSnapshot(taskWorktree(), head, false, false, false));
            when(fixture.git.run(eq(checkout), anyList())).thenAnswer(invocation -> {
                head = invocation.<List<String>>getArgument(1).getLast();
                return ok("");
            });
            when(fixture.git.run(eq(REPOSITORY), eq("merge-base"), eq("--is-ancestor"), anyString(), anyString())).thenReturn(ok(""));
            doAnswer(invocation -> {
                invocation.getArgument(3, Runnable.class).run();
                return null;
            }).when(fixture.experiments).synchronizeClean(any(TaskWorktree.class), anyString(), anyString(), any(Runnable.class));
        }
    }

    private static final class Fixture
    {
        private final AgentReviewStore store;
        private final ReviewPublicationService publications = mock(ReviewPublicationService.class);
        private final AgentTaskService tasks = mock(AgentTaskService.class);
        private final AgentEventService events = mock(AgentEventService.class);
        private final AgentTurnService turns = mock(AgentTurnService.class);
        private final AgentTurnStore turnStore = mock(AgentTurnStore.class);
        private final QueuedInputStore queueStore = mock(QueuedInputStore.class);
        private final AgentCompletionService completions = mock(AgentCompletionService.class);
        private final AgentApprovalService approvals = mock(AgentApprovalService.class);
        private final LaneAgents lanes = mock(LaneAgents.class);
        private final ModelSettingsService models = mock(ModelSettingsService.class);
        private final AgentResourceService resources = mock(AgentResourceService.class);
        private final WorkspaceRepositoryService workspaces = mock(WorkspaceRepositoryService.class);
        private final WorktreeService worktrees = mock(WorktreeService.class);
        private final GitCommandRunner git = mock(GitCommandRunner.class);
        private final WorktreeDiffReader browse = mock(WorktreeDiffReader.class);
        private final PullRequestTaskStore assignments = mock(PullRequestTaskStore.class);
        private final PullRequestStore pullRequestStore = mock(PullRequestStore.class);
        private final TaskPullRequestOwnership ownership = mock(TaskPullRequestOwnership.class);
        private final ReviewExperiments experiments = mock(ReviewExperiments.class);
        private final PullRequestService pullRequests = mock(PullRequestService.class);
        private final PullRequestRefreshService refresh = mock(PullRequestRefreshService.class);
        private final CredentialService credentials = mock(CredentialService.class);
        private final WorkspaceHostingService hosting = mock(WorkspaceHostingService.class);
        private final PullRequestRead route;
        private final ReviewTaskObserver observer = mock(ReviewTaskObserver.class);
        private final ReviewSweep sweeps;
        private final ReviewChecker checker;
        private final TaskDiscussionService discussions = mock(TaskDiscussionService.class);
        private final Map<String, AgentTurn> acceptedTurns = new LinkedHashMap<>();
        private final ReviewLocks locks = new ReviewLocks();
        private final AgentReviewService service;
        private final ReviewFindingService findings;

        private Fixture()
        {
            this(false);
        }

        private Fixture(boolean gitLab)
        {
            this(gitLab, spy(new InMemoryReviewStore()), mock(ReviewSweep.class), mock(ReviewChecker.class));
        }

        private Fixture(boolean gitLab, AgentReviewStore store, ReviewSweep sweeps, ReviewChecker checker)
        {
            this.store = store;
            this.sweeps = sweeps;
            this.checker = checker;
            String base = gitLab ? "https://gitlab.example.com/gitlab" : "https://github.com";
            HostingInstance instance = new HostingInstance(1, gitLab ? GITLAB : GITHUB, URI.create(base),
                    URI.create(gitLab ? base + "/api/v4" : "https://api.github.com"));
            HostingRepository repository = new HostingRepository(1, 1, "12", REPO, URI.create(base + "/owner/repo"),
                    URI.create(base + "/owner/repo.git"), Optional.empty(), Optional.of("main"));
            route = new PullRequestRead(new HostingReadSession(1, "token", new HostingAccess(instance, "token")), repository, NUMBER, gitLab ? "gitlab-user" : "octocat");
            service = new AgentReviewService(
                    store,
                    publications,
                    tasks,
                    turns,
                    turnStore,
                    queueStore,
                    completions,
                    approvals,
                    lanes,
                    models,
                    workspaces,
                    worktrees,
                    git,
                    browse,
                    assignments,
                    pullRequestStore,
                    ownership,
                    experiments,
                    pullRequests,
                    refresh,
                    credentials,
                    hosting,
                    observer,
                    sweeps,
                    checker,
                    discussions,
                    locks,
                    CLOCK);
            findings = new ReviewFindingService(store, tasks, turns, locks, new QuestionFiles(resources, models), CLOCK);
            doAnswer(invocation -> {
                Consumer<AgentTask> action = invocation.getArgument(2);
                action.accept(tasks.get(invocation.getArgument(0)));
                return null;
            }).when(turns).synchronizeWorktree(eq(TASK_ID), anyLong(), any());
            doAnswer(invocation -> {
                invocation.getArgument(3, Runnable.class).run();
                return Optional.empty();
            }).when(experiments).synchronize(any(TaskWorktree.class), anyString(), anyString(), any(Runnable.class));
            when(lanes.capabilities(LANE)).thenReturn(AgentCapabilities.none());
            when(lanes.label(LANE)).thenReturn("Codex");
            when(lanes.status(eq(LANE), any()))
                    .thenReturn(new AgentProviderStatus(LANE, AgentProviderStatus.Readiness.READY, Optional.of("0.151.0"), "ready", AgentCapabilities.none()));
            when(models.agentModel(eq(AgentModelType.REVIEW), any())).thenReturn(new AgentModelSetting(
                    AgentModelType.REVIEW, true, "codex", "Codex", "gpt-5-codex", "GPT-5 Codex", Optional.of("medium")));
            WorkspaceRepositoryContext workspace = new WorkspaceRepositoryContext(
                    WORKSPACE,
                    REPOSITORY,
                    1,
                    RepoRef.of("owner", "repo"),
                    OptionalLong.empty(),
                    RepoRef.of("owner", "repo"),
                    "origin",
                    "origin",
                    "main",
                    ImmutableList.of());
            when(workspaces.requireReadyRepository(WORKSPACE)).thenReturn(workspace);
            when(hosting.captureRead(WORKSPACE)).thenReturn(new WorkspaceHostingRead(route.session(), repository, route.login()));
            when(pullRequests.prepareRead(WORKSPACE, REPO, NUMBER)).thenReturn(route);
            when(pullRequests.getPullRequestDetail(route)).thenReturn(detail());
            when(pullRequests.findHeadSha(route)).thenReturn(Optional.of(HEAD));
            when(pullRequests.requestHeadRef(route)).thenReturn((gitLab ? "refs/merge-requests/" : "refs/pull/") + NUMBER + "/head");
            when(pullRequests.findPullRequestDetail(route)).thenReturn(Optional.of(detail()));
            when(pullRequests.getValidatedPullRequestDiffFiles(eq(route), anyString()))
                    .thenReturn(ImmutableList.of(new DiffFile("src/App.java", "modified", 1, 0, "@@ -1,2 +1,3 @@\n context\n+added\n")));
            when(tasks.create(any(CreateAgentTaskCommand.class))).thenReturn(idleTask());
            when(tasks.get(TASK_ID)).thenReturn(idleTask());
            when(worktrees.inspect(taskWorktree())).thenReturn(new WorktreeSnapshot(taskWorktree(), HEAD, false, false, false));
            when(turns.start(any(StartAgentTurnCommand.class)))
                    .thenAnswer(invocation -> acceptTurn(invocation.getArgument(0)));
            when(turns.findTurnByIdempotencyKey(eq(TASK_ID), anyString()))
                    .thenAnswer(invocation -> Optional.ofNullable(acceptedTurns.get(invocation.getArgument(1))));
            when(turns.get(any(TurnId.class))).thenAnswer(invocation -> acceptedTurns.values().stream()
                    .filter(turn -> turn.id().equals(invocation.getArgument(0))).findFirst().orElse(null));
            stubGit();
        }

        private AgentTurn acceptTurn(StartAgentTurnCommand command)
        {
            if (command == null) {
                return null;
            }
            TurnId id = acceptedTurns.isEmpty() ? TURN_ONE : acceptedTurns.size() == 1 ? TURN_TWO : TurnId.random();
            AgentTurn accepted = AgentTurn.accepted(id, TASK_ID, command.idempotencyKey(), SETTINGS, NOW);
            acceptedTurns.put(command.idempotencyKey(), accepted);
            return accepted;
        }

        private void stubGit()
        {
            when(git.run(eq(REPOSITORY), anyList())).thenReturn(ok(""));
            when(git.run(eq(REPOSITORY), eq(Duration.ofMinutes(2)), anyMap(), anyList())).thenReturn(ok(""));
            // No range can be compared unless a test supplies it, so a new head is a different change by default.
            when(git.runLocalBoundedStdout(eq(REPOSITORY), any(Duration.class), anyInt(), anyList())).thenReturn(new GitCommandRunner.Result(128, "", false));
            when(git.run(REPOSITORY, "rev-parse", "--verify", "refs/shifting/review/" + NUMBER + "^{commit}")).thenReturn(ok(HEAD));
            when(git.run(REPOSITORY, "rev-parse", "--verify", "refs/remotes/origin/main^{commit}")).thenReturn(ok(BASE_SHA));
            when(git.run(REPOSITORY, "merge-base", HEAD, BASE_SHA)).thenReturn(ok(MERGE_BASE));
            when(git.run(REPOSITORY, "log", "--reverse", GitText.format("%H", "%an", "%s"), MERGE_BASE + ".." + HEAD))
                    .thenReturn(ok(FIELD + HEAD + FIELD + "Alice" + FIELD + "Fix the parser\n"));
        }
    }
}
