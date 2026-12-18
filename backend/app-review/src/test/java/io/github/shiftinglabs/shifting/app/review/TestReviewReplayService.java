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

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jdk8.Jdk8Module;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.shifting.agent.core.AgentMetrics;
import io.github.shiftinglabs.shifting.agent.core.AgentMetricsService;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.app.git.command.GitCommandRunner;
import io.github.shiftinglabs.shifting.app.memory.InMemoryMemoryStore;
import io.github.shiftinglabs.shifting.app.memory.MemoryFixtures;
import io.github.shiftinglabs.shifting.app.memory.MemoryService;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubHarvestClient;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubHarvestClient.Note;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubHarvestClient.PullReplay;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubHarvestClient.SubmittedReview;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubHarvestClient.ThreadStart;
import io.github.shiftinglabs.shifting.app.service.InMemoryAppSettingsStore;
import io.github.shiftinglabs.shifting.app.service.credentials.CredentialService;
import io.github.shiftinglabs.shifting.app.service.credentials.CredentialService.GitHubCredential;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceRepositoryContext;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceRepositoryService;
import io.github.shiftinglabs.shifting.core.domain.RepoRef;
import io.github.shiftinglabs.shifting.core.domain.UserProfile;
import io.github.shiftinglabs.shifting.core.review.AgentReview;
import io.github.shiftinglabs.shifting.core.review.AgentReviewStore;
import io.github.shiftinglabs.shifting.core.review.ReviewAnchor;
import io.github.shiftinglabs.shifting.core.review.ReviewCandidateValidation;
import io.github.shiftinglabs.shifting.core.review.ReviewConflictException;
import io.github.shiftinglabs.shifting.core.review.ReviewCoverage;
import io.github.shiftinglabs.shifting.core.review.ReviewFinding;
import io.github.shiftinglabs.shifting.core.review.ReviewInvalidRequestException;
import io.github.shiftinglabs.shifting.core.review.ReviewNotFoundException;
import io.github.shiftinglabs.shifting.core.review.ReviewRun;
import io.github.shiftinglabs.shifting.core.review.ReviewStep;
import io.github.shiftinglabs.shifting.core.review.ReviewTokens;
import io.github.shiftinglabs.shifting.core.review.ReviewValidation;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.UUID;
import java.util.stream.IntStream;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TestReviewReplayService
{
    private static final String WORKSPACE = "workspace";
    private static final RepoRef REPOSITORY = RepoRef.of("owner", "repository");
    private static final int NUMBER = 31201;
    private static final Instant FIRST_REVIEW = MemoryFixtures.NOW.plusSeconds(3600);

    @TempDir
    private Path repository;
    @TempDir
    private Path upstream;

    private final GitCommandRunner git = new GitCommandRunner();
    private final GitHubHarvestClient github = mock(GitHubHarvestClient.class);
    private final CredentialService credentials = mock(CredentialService.class);
    private final WorkspaceRepositoryService workspaces = mock(WorkspaceRepositoryService.class);
    private final AgentReviewService reviews = mock(AgentReviewService.class);
    private final AgentReviewStore store = mock(AgentReviewStore.class);
    private final AgentMetricsService metrics = mock(AgentMetricsService.class);
    private final InMemoryMemoryStore memoryStore = new InMemoryMemoryStore();
    private final ObjectMapper mapper = new ObjectMapper().registerModule(new Jdk8Module()).registerModule(new JavaTimeModule());
    private final Clock clock = Clock.fixed(MemoryFixtures.NOW, ZoneOffset.UTC);
    private final ReviewReplayService service = new ReviewReplayService(github, credentials, workspaces, reviews, store, metrics,
            new MemoryService(memoryStore, new InMemoryAppSettingsStore(), mapper, clock), git, new InMemoryAppSettingsStore(), mapper, clock);

    private String fork;
    private String firstHead;
    private String laterHead;
    private String merge;

    @BeforeEach
    void setUp()
            throws IOException
    {
        git.run(repository, "init", "-q", "-b", "master");
        fork = commit("README.md", "Project\n");
        git.run(repository, "checkout", "-q", "-b", "feature");
        firstHead = commit("plugin/x/A.java", "class A {}\n");
        laterHead = commit("plugin/x/B.java", "class B {}\n");
        git.run(repository, "checkout", "-q", "master");
        commit("NEWS.md", "Later work on master\n");
        assertThat(git.run(repository, ImmutableList.of("-c", "user.name=Test", "-c", "user.email=test@example.com", "merge", "--no-ff", "-q", "feature", "-m", "Merge"))
                .successful()).isTrue();
        merge = git.run(repository, "rev-parse", "HEAD").output().strip();
        when(workspaces.requireReadyRepository(WORKSPACE)).thenReturn(new WorkspaceRepositoryContext(WORKSPACE, repository, 1, REPOSITORY, OptionalLong.empty(),
                REPOSITORY, "origin", "origin", "master", ImmutableList.of()));
        when(credentials.resolveGitHubCredential()).thenReturn(new GitHubCredential("token", new UserProfile("alice", "", "", "", 0, 0, 0, "", "", "", "")));
        AgentReviewProjection with = projection("review-with");
        AgentReviewProjection without = projection("review-without");
        when(reviews.startReplay(eq(WORKSPACE), any())).thenReturn(with, without);
        when(reviews.get(anyString())).thenReturn(with);
        when(metrics.taskTotals(any())).thenReturn(AgentMetrics.empty());
        memoryStore.save(MemoryFixtures.rule("m1", WORKSPACE, "Rule from an earlier pull request.", ImmutableList.of(), 30000));
        memoryStore.save(MemoryFixtures.rule("m2", WORKSPACE, "Rule from the replayed pull request.", ImmutableList.of(), NUMBER));
    }

    @Test
    void replaysTheFirstMaintainerReviewsHeadTwiceAndComparesTheMaintainersCommentsWithEachSidesFindings()
    {
        when(github.replay("token", REPOSITORY, NUMBER)).thenReturn(Optional.of(pull(Optional.of(firstHead))));

        ReviewReplayService.ReplayView started = service.start(WORKSPACE, "Owner/Repository", NUMBER);

        ArgumentCaptor<AgentReviewService.ReplayStart> starts = ArgumentCaptor.forClass(AgentReviewService.ReplayStart.class);
        verify(reviews, times(2)).startReplay(eq(WORKSPACE), starts.capture());
        assertThat(starts.getAllValues()).extracting(start -> start.replay().memory()).containsExactly(true, false);
        AgentReviewService.ReplayStart first = starts.getAllValues().getFirst();
        assertThat(first.headSha()).isEqualTo(firstHead);
        assertThat(first.mergeBaseSha()).isEqualTo(fork);
        assertThat(first.baseRef()).isEqualTo("master");
        assertThat(first.replay().cutoff()).isEqualTo(FIRST_REVIEW);
        assertThat(first.replay().number()).isEqualTo(NUMBER);
        assertThat(started.fallback()).isEmpty();
        assertThat(started.reviewer()).isEqualTo("bo");
        assertThat(started.excludedMemories()).isEqualTo(1);
        assertThat(started.comments()).extracting(ReviewReplayService.CommentView::author).containsExactly("bo", "cy");
        assertThat(started.comments()).extracting(ReviewReplayService.CommentView::onReplayedHead).containsExactly(true, false);

        sideOf("review-with", ReviewRun.State.ACCEPTED, finding("finding-1", "plugin/x/A.java", 15, 16));
        sideOf("review-without", ReviewRun.State.RUNNING, finding("finding-2", "plugin/x/A.java", 40, 41));
        ReviewReplayService.ReplayView view = service.list(WORKSPACE).getFirst();
        assertThat(view.sides()).extracting(ReviewReplayService.SideView::state).containsExactly("DONE", "RUNNING");
        ReviewReplayService.CommentView comment = view.comments().getFirst();
        assertThat(comment.marks()).extracting(ReviewReplayService.Mark::raised).containsExactly(true, false);
        assertThat(comment.marks().getFirst().findings()).containsExactly("finding-1");

        ReviewReplayService.ReplayView marked = service.mark(WORKSPACE, view.id(), comment.id(), false, true);
        assertThat(marked.comments().getFirst().marks()).extracting(ReviewReplayService.Mark::raised).containsExactly(true, true);
        assertThat(marked.comments().getFirst().marks()).extracting(ReviewReplayService.Mark::corrected).containsExactly(false, true);

        assertThatThrownBy(() -> service.start(WORKSPACE, "owner/repository", NUMBER)).isInstanceOf(ReviewConflictException.class)
                .hasMessage("A replay of #31201 is still running");
        assertThatThrownBy(() -> service.delete(WORKSPACE, view.id())).isInstanceOf(ReviewConflictException.class);
        sideOf("review-without", ReviewRun.State.ACCEPTED);
        service.delete(WORKSPACE, view.id());
        verify(reviews).end("review-with");
        verify(reviews).end("review-without");
        assertThat(service.list(WORKSPACE)).isEmpty();
    }

    @Test
    void aHeadGitHubNoLongerHasGivesWayToALaterMaintainerReviewsHead()
    {
        when(github.replay("token", REPOSITORY, NUMBER)).thenReturn(Optional.of(pull(Optional.of("f".repeat(40)))));

        ReviewReplayService.ReplayView started = service.start(WORKSPACE, "owner/repository", NUMBER);

        assertThat(started.head()).isEqualTo(laterHead);
        assertThat(started.fallback()).contains("The head of the first maintainer review is gone from GitHub, so this replays " + laterHead.substring(0, 7)
                + ", the head of a later maintainer review.");
        assertThat(started.cutoff()).isEqualTo(FIRST_REVIEW);
    }

    @Test
    void explanationRefreshDoesNotReplaceTheReplayResult()
    {
        when(github.replay("token", REPOSITORY, NUMBER)).thenReturn(Optional.of(pull(Optional.of(firstHead))));
        service.start(WORKSPACE, "owner/repository", NUMBER);
        sideOf("review-with", ReviewRun.State.INCOMPLETE);
        ReviewRun result = store.listRuns("review-with").getFirst().ended(ReviewRun.State.INCOMPLETE, Optional.of("Missing caller evidence"), MemoryFixtures.NOW);
        ReviewRun refresh = new ReviewRun("refresh", "review-with", 2, ReviewRun.Scope.FULL, "master", fork, fork, firstHead, Optional.empty(),
                Optional.empty(), ImmutableList.of(), ImmutableList.of(), ImmutableList.of(), ReviewRun.State.RUNNING, Optional.empty(), Optional.empty(),
                ImmutableList.of(new ReviewStep(1, ReviewStep.Kind.EXPLAIN, false, Optional.empty(), Optional.empty())), false, ImmutableMap.of(), ImmutableMap.of(),
                ImmutableList.of(), Optional.empty(), 0,
                MemoryFixtures.NOW, MemoryFixtures.NOW, Optional.empty());
        when(store.listRuns("review-with")).thenReturn(ImmutableList.of(result, refresh));

        assertThat(service.list(WORKSPACE).getFirst().sides().getFirst().state()).isEqualTo("RUNNING");

        when(store.listRuns("review-with")).thenReturn(ImmutableList.of(result, refresh.ended(ReviewRun.State.ACCEPTED, Optional.empty(), MemoryFixtures.NOW)));
        ReviewReplayService.SideView side = service.list(WORKSPACE).getFirst().sides().getFirst();
        assertThat(side.state()).isEqualTo("INCOMPLETE");
        assertThat(side.outcome()).contains("Missing caller evidence");
        assertThat(side.findings()).isEmpty();
    }

    @Test
    void refusesWhatItCannotCompare()
    {
        assertThatThrownBy(() -> service.start(WORKSPACE, "owner/other", NUMBER)).isInstanceOf(ReviewInvalidRequestException.class)
                .hasMessage("Pull request owner/other#31201 does not belong to this workspace");
        PullReplay pull = pull(Optional.of(firstHead));
        when(github.replay("token", REPOSITORY, NUMBER)).thenReturn(Optional.of(new PullReplay(NUMBER, pull.title(), pull.url(), false, pull.author(), pull.baseRef(),
                pull.mergeCommit(), pull.reviews(), pull.threads())));
        assertThatThrownBy(() -> service.start(WORKSPACE, "owner/repository", NUMBER)).hasMessage("Only a merged pull request can be replayed");
        when(github.replay("token", REPOSITORY, NUMBER)).thenReturn(Optional.of(new PullReplay(NUMBER, pull.title(), pull.url(), true, pull.author(), pull.baseRef(),
                pull.mergeCommit(), pull.reviews(), pull.threads().stream().filter(thread -> !thread.comment().maintainer()).collect(toImmutableList()))));
        assertThatThrownBy(() -> service.start(WORKSPACE, "owner/repository", NUMBER))
                .hasMessage("No maintainer commented on a line of #31201, so a replay has nothing to compare with");
        verify(reviews, never()).startReplay(any(), any());
    }

    @Test
    void startsOneSideAtTheCommitsAnExperimentNamesAndReadsWhatItFound()
    {
        sideOf("review-with", ReviewRun.State.ACCEPTED, finding("finding-1", "plugin/x/A.java", 15, 16));
        ReviewRun run = store.listRuns("review-with").getFirst();
        when(store.listRuns("review-with")).thenReturn(ImmutableList.of(run.withHelperTokensAdded(new ReviewTokens(300, 100, 5))));
        when(metrics.taskTotals(TaskId.valueOf(taskOf("review-with")))).thenReturn(new AgentMetrics(1200, 800, 30, Optional.empty(), Duration.ofMinutes(3)));

        ReviewReplayService.SideResult started = service.startSide(WORKSPACE, "Owner/Repository", NUMBER, firstHead, fork, FIRST_REVIEW, false);

        ArgumentCaptor<AgentReviewService.ReplayStart> start = ArgumentCaptor.forClass(AgentReviewService.ReplayStart.class);
        verify(reviews).startReplay(eq(WORKSPACE), start.capture());
        assertThat(start.getValue().headSha()).isEqualTo(firstHead);
        assertThat(start.getValue().mergeBaseSha()).isEqualTo(fork);
        assertThat(start.getValue().baseRef()).isEqualTo(fork);
        assertThat(start.getValue().replay().number()).isEqualTo(NUMBER);
        assertThat(start.getValue().replay().memory()).isFalse();
        assertThat(start.getValue().replay().cutoff()).isEqualTo(FIRST_REVIEW);
        assertThat(started.side().reviewId()).isEqualTo("review-with");
        assertThat(started.side().state()).isEqualTo("DONE");
        assertThat(started.side().findings()).extracting(ReviewReplayService.FindingView::body).containsExactly("The property is not documented.");
        assertThat(started.tokens()).isEqualTo(new ReviewTokens(1500, 900, 35));
        assertThat(started.lane()).isEqualTo("codex");
        assertThat(service.list(WORKSPACE)).isEmpty();
        verify(github, never()).replay(anyString(), any(), anyInt());
    }

    @Test
    void startsASideOnlyAtCommitsItCanReview()
    {
        String masterBeforeMerge = git.run(repository, "rev-parse", merge + "^1").output().strip();
        assertThatThrownBy(() -> service.startSide(WORKSPACE, "owner/other", NUMBER, firstHead, fork, FIRST_REVIEW, false))
                .isInstanceOf(ReviewInvalidRequestException.class).hasMessage("Pull request owner/other#31201 does not belong to this workspace");
        assertThatThrownBy(() -> service.startSide(WORKSPACE, "owner/repository", NUMBER, "HEAD", fork, FIRST_REVIEW, false))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("head is not a full Git SHA");
        assertThatThrownBy(() -> service.startSide(WORKSPACE, "owner/repository", NUMBER, firstHead, firstHead, FIRST_REVIEW, false))
                .isInstanceOf(ReviewInvalidRequestException.class).hasMessage("The head is the merge base, so there is no change to review");
        assertThatThrownBy(() -> service.startSide(WORKSPACE, "owner/repository", NUMBER, firstHead, masterBeforeMerge, FIRST_REVIEW, false))
                .isInstanceOf(ReviewInvalidRequestException.class)
                .hasMessage(masterBeforeMerge.substring(0, 7) + " is not in the history of " + firstHead.substring(0, 7));
        assertThatThrownBy(() -> service.startSide(WORKSPACE, "owner/repository", NUMBER, "e".repeat(40), fork, FIRST_REVIEW, false))
                .isInstanceOf(ReviewConflictException.class).hasMessage("Cannot fetch eeeeeee into the workspace repository");
        verify(reviews, never()).startReplay(any(), any());

        AgentReview pullRequestReview = new AgentReview("review-pr", WORKSPACE, "owner/repository", OptionalInt.of(NUMBER), OptionalLong.empty(), taskOf("review-pr"),
                Optional.empty(), AgentReview.State.OPEN, false, Optional.empty(), Optional.empty(), Optional.empty(), 0, MemoryFixtures.NOW, MemoryFixtures.NOW,
                Optional.empty(), Optional.empty());
        when(store.findReview("review-pr")).thenReturn(Optional.of(pullRequestReview));
        assertThatThrownBy(() -> service.sideResult(WORKSPACE, "review-pr")).isInstanceOf(ReviewNotFoundException.class)
                .hasMessage("Replay review review-pr is not in this workspace");
        sideOf("review-with", ReviewRun.State.ACCEPTED);
        assertThatThrownBy(() -> service.sideResult("other-workspace", "review-with")).isInstanceOf(ReviewNotFoundException.class);
    }

    @Test
    void fetchesACommitTheWorkspaceRepositoryLacksByItsIdAlone()
            throws IOException
    {
        assertThat(git.run(upstream, "clone", "-q", repository.toString(), ".").successful()).isTrue();
        git.run(upstream, "checkout", "-q", "-b", "pushed", firstHead);
        String pushed = commit(upstream, "plugin/x/C.java", "class C {}\n");
        git.run(repository, "remote", "add", "origin", upstream.toString());
        sideOf("review-with", ReviewRun.State.RUNNING);

        service.startSide(WORKSPACE, "owner/repository", NUMBER, pushed, fork, FIRST_REVIEW, true);

        assertThat(git.run(repository, "cat-file", "-e", pushed + "^{commit}").successful()).isTrue();
        assertThat(git.run(repository, "for-each-ref", "refs/remotes", "refs/shifting").output()).isBlank();
        ArgumentCaptor<AgentReviewService.ReplayStart> start = ArgumentCaptor.forClass(AgentReviewService.ReplayStart.class);
        verify(reviews).startReplay(eq(WORKSPACE), start.capture());
        assertThat(start.getValue().headSha()).isEqualTo(pushed);
        assertThat(start.getValue().replay().memory()).isTrue();
    }

    private PullReplay pull(Optional<String> firstReviewHead)
    {
        List<SubmittedReview> submitted = ImmutableList.of(
                new SubmittedReview("alice", false, true, "COMMENTED", FIRST_REVIEW.minusSeconds(60), Optional.of(firstHead)),
                new SubmittedReview("ci-bot", true, true, "COMMENTED", FIRST_REVIEW.minusSeconds(30), Optional.of(firstHead)),
                new SubmittedReview("bo", false, true, "CHANGES_REQUESTED", FIRST_REVIEW, firstReviewHead),
                new SubmittedReview("cy", false, true, "APPROVED", FIRST_REVIEW.plusSeconds(3600), Optional.of(laterHead)));
        List<ThreadStart> threads = ImmutableList.of(
                thread("bo", true, "plugin/x/A.java", 14, firstHead),
                thread("alice", true, "plugin/x/A.java", 1, firstHead),
                thread("eve", false, "plugin/x/A.java", 2, firstHead),
                thread("cy", true, "plugin/x/B.java", 1, laterHead));
        return new PullReplay(NUMBER, "Add a property", "https://github.com/owner/repository/pull/31201", true, "alice", "master", Optional.of(merge), submitted, threads);
    }

    private static ThreadStart thread(String author, boolean maintainer, String path, int line, String commit)
    {
        return new ThreadStart(path, "RIGHT", Optional.empty(), Optional.empty(), Optional.of(line), Optional.empty(),
                new Note("note-" + author, author, false, maintainer, "Please check this.", "https://github.com/owner/repository/pull/31201#discussion_" + author,
                        FIRST_REVIEW), Optional.of(commit));
    }

    private void sideOf(String reviewId, ReviewRun.State state, ReviewFinding... findings)
    {
        AgentReview review = new AgentReview(reviewId, WORKSPACE, "owner/repository", OptionalInt.empty(), OptionalLong.empty(), taskOf(reviewId), Optional.empty(),
                AgentReview.State.OPEN, false, Optional.empty(), Optional.empty(), Optional.empty(), 0, MemoryFixtures.NOW, MemoryFixtures.NOW, Optional.empty(),
                Optional.of(new AgentReview.Replay("replay", NUMBER, reviewId.equals("review-with"), FIRST_REVIEW)));
        List<ReviewFinding> scopedFindings = Arrays.stream(findings)
                .map(finding -> new ReviewFinding(finding.id(), reviewId, "run-" + reviewId, finding.ordinal(), finding.title(), finding.body(), Optional.empty(),
                        finding.severity(),
                        finding.anchor(), finding.evidence(), finding.revision(), finding.state(), finding.stateReason(), finding.validatedHeadSha(), finding.outdated(),
                        finding.version(), finding.createdAt(), finding.updatedAt(), finding.memories(), finding.origin(), Optional.empty()))
                .collect(toImmutableList());
        ReviewValidation validation = new ReviewValidation(1, IntStream.range(0, scopedFindings.size())
                .mapToObj(index -> new ReviewCandidateValidation(index + 1, ReviewCandidateValidation.Outcome.SUPPORTED, "Confirmed the documentation gap",
                        ImmutableList.of(), "No existing documentation", Optional.of(scopedFindings.get(index).id()), Optional.of(1), Optional.empty()))
                .collect(toImmutableList()), new ReviewCoverage(true, ImmutableList.of(), ImmutableList.of(), MemoryFixtures.NOW), ImmutableList.of(),
                scopedFindings.stream().filter(finding -> finding.origin() == ReviewFinding.Origin.AUTOMATIC).map(ReviewFinding::id).collect(toImmutableList()),
                "Select supported automatic findings", ImmutableList.of(), Optional.empty());
        when(store.findReview(reviewId)).thenReturn(Optional.of(review));
        when(store.listRuns(reviewId)).thenReturn(ImmutableList.of(new ReviewRun("run-" + reviewId, reviewId, 1, ReviewRun.Scope.FULL, "master", fork,
                fork, firstHead, Optional.empty(),
                Optional.empty(), ImmutableList.of(), ImmutableList.of(), ImmutableList.of(), state, Optional.empty(), Optional.empty(),
                ImmutableList.of(ReviewStep.initial(), ReviewStep.initial().next(ReviewStep.Kind.VALIDATE).withValidation(validation)), false,
                ImmutableMap.of(), ImmutableMap.of(), ImmutableList.of(), Optional.empty(), 0, MemoryFixtures.NOW, MemoryFixtures.NOW,
                state.terminal() ? Optional.of(MemoryFixtures.NOW) : Optional.empty())));
        if (findings.length > 0) {
            when(store.listFindings(reviewId)).thenReturn(scopedFindings);
        }
    }

    private ReviewFinding finding(String id, String path, int startLine, int endLine)
    {
        return new ReviewFinding(id, "review", "run", 1, "Missing documentation", "The property is not documented.", Optional.empty(), Optional.of("Medium"),
                Optional.of(new ReviewAnchor(path, "RIGHT", startLine, endLine, ImmutableList.of("line"), ImmutableList.of())), ImmutableList.of(), 1, ReviewFinding.State.OPEN,
                Optional.empty(), firstHead, false, 0, MemoryFixtures.NOW, MemoryFixtures.NOW, ImmutableList.of(), ReviewFinding.Origin.AUTOMATIC, Optional.empty());
    }

    private static AgentReviewProjection projection(String reviewId)
    {
        AgentReview review = new AgentReview(reviewId, WORKSPACE, "owner/repository", OptionalInt.empty(), OptionalLong.empty(), taskOf(reviewId), Optional.empty(),
                AgentReview.State.OPEN, false, Optional.empty(), Optional.empty(), Optional.empty(), 0, MemoryFixtures.NOW, MemoryFixtures.NOW, Optional.empty(),
                Optional.of(new AgentReview.Replay("replay", NUMBER, true, FIRST_REVIEW)));
        return new AgentReviewProjection(review, ImmutableList.of(), ImmutableList.of(), ImmutableList.of(),
                new AgentReviewProjection.TaskView(taskOf(reviewId), WORKSPACE, "OPEN", 1, "codex", "Codex",
                        Optional.empty(), Optional.empty(), Optional.empty(), "codex", Optional.empty(), false, false),
                Optional.empty(), ImmutableList.of(), Optional.empty(), 0, ImmutableList.of(), Optional.empty(), Optional.empty(), Optional.empty());
    }

    /** Agent task ids are UUIDs, so a review's task id is derived from the review's. */
    private static String taskOf(String reviewId)
    {
        return UUID.nameUUIDFromBytes(reviewId.getBytes(StandardCharsets.UTF_8)).toString();
    }

    private String commit(String path, String content)
            throws IOException
    {
        return commit(repository, path, content);
    }

    private String commit(Path in, String path, String content)
            throws IOException
    {
        Path file = in.resolve(path);
        Files.createDirectories(file.getParent());
        Files.writeString(file, content);
        git.run(in, "add", "-A");
        assertThat(git.run(in, ImmutableList.of("-c", "user.name=Test", "-c", "user.email=test@example.com", "commit", "-qm", "Change " + path)).successful())
                .isTrue();
        return git.run(in, "rev-parse", "HEAD").output().strip();
    }
}
