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

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.shifting.agent.core.AgentStorageException;
import io.github.shiftinglabs.shifting.agent.core.AgentTurn;
import io.github.shiftinglabs.shifting.agent.core.DevelopmentTurnOrigin;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TurnId;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTurnStore;
import io.github.shiftinglabs.shifting.agent.spi.DevelopmentQuestion;
import io.github.shiftinglabs.shifting.agent.spi.DevelopmentResultReport;
import io.github.shiftinglabs.shifting.app.agent.runtime.TaskRequests;
import io.github.shiftinglabs.shifting.app.service.credentials.CredentialService;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestService;
import io.github.shiftinglabs.shifting.core.domain.DiffFile;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.domain.PullRequestDetail;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.hosting.HostingProvider;
import io.github.shiftinglabs.shifting.core.hosting.HostingPullRequest;
import io.github.shiftinglabs.shifting.core.review.AgentReview;
import io.github.shiftinglabs.shifting.core.review.AgentReviewStore;
import io.github.shiftinglabs.shifting.core.review.ReviewAnchor;
import io.github.shiftinglabs.shifting.core.review.ReviewCoverage;
import io.github.shiftinglabs.shifting.core.review.ReviewDraft;
import io.github.shiftinglabs.shifting.core.review.ReviewDraftStore;
import io.github.shiftinglabs.shifting.core.review.ReviewEvidence;
import io.github.shiftinglabs.shifting.core.review.ReviewFinding;
import io.github.shiftinglabs.shifting.core.review.ReviewInvestigation;
import io.github.shiftinglabs.shifting.core.review.ReviewRun;
import io.github.shiftinglabs.shifting.core.store.PullRequestStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;

import static io.github.shiftinglabs.shifting.app.review.ReviewTestData.openReview;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.MockMakers.INLINE;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class TestResultDigestService
{
    private static final Instant NOW = Instant.parse("2026-10-20T08:00:00Z");

    private final WorkspaceStore workspaces = mock(WorkspaceStore.class);
    private final AgentReviewStore reviews = mock(AgentReviewStore.class);
    private final PullRequestStore pullRequests = mock(PullRequestStore.class);
    private final PullRequestService details = mock(PullRequestService.class);
    private final CredentialService credentials = mock(CredentialService.class);
    private final AgentTurnStore turns = mock(AgentTurnStore.class);
    private final ReviewDraftStore drafts = mock(ReviewDraftStore.class);
    private final TaskRequests requests = mock(TaskRequests.class);
    private final ResultDigestService service = new ResultDigestService(workspaces, reviews, pullRequests, details, credentials, turns, drafts, requests);

    @Test
    void aReviewSaysWhatItReadRanAndFoundAtTheRevisionItReviewed()
    {
        AgentReview review = openReview("review", "workspace", "owner/repo", OptionalInt.of(61), "review-task", Optional.of("dev-task"), NOW).withObservedHead("moved", NOW);
        when(reviews.findReview("review")).thenReturn(Optional.of(review));
        ReviewEvidence test = command("E-command-1", "pnpm test --filter api", 1);
        ReviewEvidence retried = command("E-command-2", "pnpm test --filter api", 0);
        ReviewEvidence reproduction = command("E-command-3", "pnpm vitest run refresh.race.spec.ts", 1);
        ReviewEvidence source = new ReviewEvidence("E-source-1", "source", "src/auth/refresh.ts", "if (!this.refreshing)", "");
        ReviewInvestigation investigation = new ReviewInvestigation("map", ImmutableList.of("src/auth/refresh.ts", "src/http/client.ts", "src/auth/refresh.ts", "README.md"),
                ImmutableList.of(), ImmutableList.of(), ImmutableList.of(), ImmutableList.of(), Optional.empty(), ImmutableList.of(), Optional.empty());
        ReviewRun run = run(ReviewRun.State.ACCEPTED, ImmutableList.of("src/auth/refresh.ts", "src/http/client.ts", "src/session.ts"), Optional.of(investigation),
                Optional.of(new ReviewCoverage(false, ImmutableList.of("Skipped schema.generated.ts over the line limit"), ImmutableList.of(), NOW)),
                ImmutableMap.of(test.ref(), test, retried.ref(), retried, reproduction.ref(), reproduction, source.ref(), source));
        when(reviews.listRuns("review")).thenReturn(ImmutableList.of(run));
        ReviewFinding medium = finding("medium", 2, "Retries on 429 have no upper limit", "Medium", ImmutableList.of(source));
        ReviewFinding high = finding("high", 3, "Token refresh can run twice", "HIGH", ImmutableList.of(reproduction));
        ReviewFinding resolved = finding("resolved", 1, "Missing null check", "critical", ImmutableList.of())
                .withState(ReviewFinding.State.RESOLVED, Optional.empty(), NOW);
        when(reviews.listFindings("review")).thenReturn(ImmutableList.of(medium, high, resolved));

        ResultDigest.Review digest = service.digest(request(Optional.of("review"), Optional.empty(), Optional.of(TurnId.random().toString()))).review().orElseThrow();

        assertThat(digest.reviewedHead()).isEqualTo("head");
        assertThat(digest.currentHead()).contains("moved");
        // Only changed files count, each once.
        assertThat(digest.filesRead()).isEqualTo(2);
        assertThat(digest.filesChanged()).isEqualTo(3);
        assertThat(digest.complete()).isFalse();
        assertThat(digest.omissions()).containsExactly("Skipped schema.generated.ts over the line limit");
        // A command a finding cites is that finding's proof, and a command run again keeps its latest exit code.
        assertThat(digest.commands()).containsExactly(new ResultDigest.Command("pnpm test --filter api", Optional.of(0)));
        assertThat(digest.findings()).extracting(ResultDigest.Finding::id).containsExactly("high", "medium");
        assertThat(digest.findings().getFirst()).satisfies(finding -> {
            assertThat(finding.label()).isEqualTo("F-3");
            assertThat(finding.severity()).contains("high");
            assertThat(finding.path()).contains("src/Finding.java");
            assertThat(finding.line()).contains(40);
            assertThat(finding.ran()).contains("pnpm vitest run refresh.race.spec.ts · exit 1");
        });
        assertThat(digest.findings().getLast().ran()).isEmpty();
        assertThat(digest.fixTask()).contains("dev-task");
        // A finding resolved since at the reviewed revision was handled, which is not the same as never found.
        assertThat(digest.handled()).isEqualTo(1);
        // A review's own digest is the one its card reads.
        assertThat(service.review("review").flatMap(ResultDigest::review)).contains(digest);
        assertThat(service.review("gone")).isEmpty();
    }

    @Test
    void aReviewWithoutAnAcceptedRunOrFromAnotherRepositoryHasNoFindings()
    {
        AgentReview review = openReview("review", "workspace", "owner/repo", OptionalInt.of(61), "review-task", Optional.empty(), NOW);
        when(reviews.findReview("review")).thenReturn(Optional.of(review));
        when(reviews.listRuns("review")).thenReturn(ImmutableList.of(run(ReviewRun.State.FAILED, ImmutableList.of(), Optional.empty(), Optional.empty(), ImmutableMap.of())));
        assertThat(service.digest(request(Optional.of("review"), Optional.empty(), Optional.empty())).review()).isEmpty();

        when(reviews.findReview("elsewhere")).thenReturn(Optional.of(openReview("elsewhere", "other", "owner/repo", OptionalInt.of(61), "task", Optional.empty(), NOW)));
        assertThat(service.digest(request(Optional.of("elsewhere"), Optional.empty(), Optional.empty())).review()).isEmpty();
    }

    @Test
    void aSubmissionSettlesTheReviewRoundAndLeavesItsPrivateFindingsReadable()
    {
        AgentReview review = openReview("review", "workspace", "owner/repo", OptionalInt.of(61), "review-task", Optional.empty(), NOW)
                .withPullRequest(61, OptionalLong.of(17), NOW).withObservedHead("head", NOW);
        when(reviews.findReview("review")).thenReturn(Optional.of(review));
        when(pullRequests.findHostingIdentity(17)).thenReturn(Optional.of(new HostingPullRequest(17, 23, 61)));
        ReviewRun round = run(ReviewRun.State.ACCEPTED, ImmutableList.of(), Optional.empty(), Optional.empty(), ImmutableMap.of());
        when(reviews.listRuns("review")).thenReturn(ImmutableList.of(round));
        ReviewFinding omitted = finding("omitted", 1, "Keep this finding private", "medium", ImmutableList.of());
        when(reviews.listFindings("review")).thenReturn(ImmutableList.of(omitted));
        Instant submitted = NOW.plusSeconds(1);
        ReviewDraft draft = ReviewDraft.empty("23#61", "owner/repo", 61, NOW);
        when(drafts.find("23#61")).thenReturn(Optional.of(draft.withSubmission("different-head", submitted)));
        assertThat(service.review("review").flatMap(ResultDigest::review).orElseThrow().submittedAt()).isEmpty();

        when(drafts.find("23#61")).thenReturn(Optional.of(draft.withSubmission("head", submitted)));
        ResultDigest.Review settled = service.review("review").flatMap(ResultDigest::review).orElseThrow();
        assertThat(settled.submittedAt()).contains(submitted);
        assertThat(settled.findings()).extracting(ResultDigest.Finding::id).containsExactly(omitted.id());

        when(reviews.listRuns("review")).thenReturn(ImmutableList.of(round.ended(ReviewRun.State.ACCEPTED, Optional.empty(), submitted.plusSeconds(1))));
        assertThat(service.review("review").flatMap(ResultDigest::review).orElseThrow().submittedAt()).isEmpty();
    }

    @Test
    void aDevelopmentResultCarriesItsPullRequestAsStoredAndTheAgentsWholeReport()
    {
        Workspace workspace = mock(Workspace.class, withSettings().mockMaker(INLINE));
        when(workspace.provider()).thenReturn(HostingProvider.GITLAB);
        when(workspaces.findById("workspace")).thenReturn(Optional.of(workspace));
        when(pullRequests.findIdByRepoAndNumber("owner/repo", 62)).thenReturn(Optional.of(7L));
        when(pullRequests.findById(7)).thenReturn(Optional.of(row("opened")));
        when(details.findPullRequestDetail("owner/repo", 62)).thenReturn(Optional.of(detail(null)));
        when(credentials.cachedLogin()).thenReturn(Optional.of("Lee"));
        TurnId turnId = TurnId.random();
        AgentTurn turn = mock(AgentTurn.class, withSettings().mockMaker(INLINE));
        String report = "Moved session storage to Redis. ".repeat(20).strip();
        when(turn.developmentResult()).thenReturn(Optional.of(new DevelopmentResultReport(true, Optional.of(report))));
        when(turns.find(turnId)).thenReturn(Optional.of(turn));

        ResultDigest digest = service.digest(request(Optional.empty(), Optional.of("owner/repo#62"), Optional.of(turnId.toString())));

        assertThat(digest.noticeId()).isEqualTo("finished:turn");
        assertThat(digest.host()).isEqualTo("GitLab");
        assertThat(digest.report()).contains(report);
        ResultDigest.Pull pull = digest.pull().orElseThrow();
        assertThat(pull.number()).isEqualTo(62);
        assertThat(pull.state()).isEqualTo("open");
        assertThat(pull.draft()).isTrue();
        assertThat(pull.head()).contains("abc123");
        assertThat(pull.base()).contains("main");
        assertThat(pull.files()).isEqualTo(11);
        assertThat(pull.checks()).containsExactly(new ResultDigest.Check("test (node 20)", "failing", Optional.of("https://ci.example.com/1")),
                new ResultDigest.Check("lint", "successful", Optional.empty()));
        assertThat(pull.approvers()).containsExactly("lee");
        assertThat(pull.youApproved()).isTrue();
        assertThat(pull.mine()).isFalse();
        assertThat(pull.mergeable()).contains(true);
        assertThat(pull.canMerge()).isTrue();

        when(details.findPullRequestDetail("owner/repo", 62)).thenReturn(Optional.of(detail(NOW)));
        assertThat(service.digest(request(Optional.empty(), Optional.of("owner/repo#62"), Optional.empty())).pull().orElseThrow().state()).isEqualTo("merged");
        when(details.findPullRequestDetail("owner/repo", 62)).thenReturn(Optional.of(detail(null)));
        when(pullRequests.findById(7)).thenReturn(Optional.of(row("locked")));
        assertThat(service.digest(request(Optional.empty(), Optional.of("owner/repo#62"), Optional.empty())).pull().orElseThrow().state()).isEqualTo("closed");
        // A pull request Shifting never stored has nothing to show, and the host defaults to GitHub without a workspace.
        ResultDigest unknown = service.digest(new ResultDigestService.Request("finished:turn", "gone", Optional.empty(), Optional.of("owner/repo#63"), Optional.empty()));
        assertThat(unknown.pull()).isEmpty();
        assertThat(unknown.host()).isEqualTo("GitHub");
    }

    @Test
    void aStepShiftingRanAfterTheUsersTurnReportsThatTurnsWork()
    {
        TurnId asked = TurnId.random();
        AgentTurn work = mock(AgentTurn.class, withSettings().mockMaker(INLINE));
        when(work.developmentResult()).thenReturn(Optional.of(new DevelopmentResultReport(true, Optional.of("Rebased onto main; the tests pass."))));
        when(turns.find(asked)).thenReturn(Optional.of(work));
        TurnId stepId = TurnId.random();
        AgentTurn step = mock(AgentTurn.class, withSettings().mockMaker(INLINE));
        when(step.developmentOrigin()).thenReturn(Optional.of(new DevelopmentTurnOrigin(DevelopmentTurnOrigin.Kind.CREATE_DRAFT_PR, asked)));
        when(step.developmentResult()).thenReturn(Optional.of(new DevelopmentResultReport(true, Optional.of("The publishing tool refused; the push had landed."))));
        when(turns.find(stepId)).thenReturn(Optional.of(step));

        assertThat(service.digest(request(Optional.empty(), Optional.empty(), Optional.of(stepId.toString()))).report()).contains("Rebased onto main; the tests pass.");

        // A step that could not finish says why, in its own words.
        when(step.developmentResult()).thenReturn(Optional.of(new DevelopmentResultReport(false, Optional.of("The pull request could not be opened."))));
        assertThat(service.digest(request(Optional.empty(), Optional.empty(), Optional.of(stepId.toString()))).report()).contains("The pull request could not be opened.");
    }

    @Test
    void aQuestionsDigestKeepsTheWholeReportAndOffersItsAnswers()
    {
        TaskId task = TaskId.random();
        TurnId turnId = TurnId.random();
        AgentTurn turn = mock(AgentTurn.class, withSettings().mockMaker(INLINE));
        when(turn.taskId()).thenReturn(task);
        when(requests.read(task)).thenThrow(new AgentStorageException("Missing log"));
        when(turn.developmentResult()).thenReturn(Optional.of(new DevelopmentResultReport(false, Optional.of("Two callers still read the old setting name."),
                ImmutableList.of(), Optional.of(new DevelopmentQuestion("Keep the old setting name?", ImmutableList.of("Keep it", "Remove it"))))));
        when(turns.find(turnId)).thenReturn(Optional.of(turn));

        ResultDigest digest = service.digest(new ResultDigestService.Request(
                "question:" + turnId, "workspace", Optional.empty(), Optional.empty(), Optional.of(turnId.toString())));

        assertThat(digest.asked()).isEmpty();
        assertThat(digest.report()).contains("Two callers still read the old setting name.");
        assertThat(digest.options()).containsExactly("Keep it", "Remove it");
    }

    @Test
    void aQuestionsDigestCarriesWhatTheTaskWasAskedAndTheAnswerItIsAbout()
    {
        TaskId task = TaskId.random();
        TurnId turnId = TurnId.random();
        AgentTurn turn = mock(AgentTurn.class, withSettings().mockMaker(INLINE));
        when(turn.id()).thenReturn(turnId);
        when(turn.taskId()).thenReturn(task);
        when(turn.developmentResult()).thenReturn(Optional.of(new DevelopmentResultReport(false, Optional.of("Investigation only; nothing to publish."))));
        when(turns.find(turnId)).thenReturn(Optional.of(turn));
        when(requests.read(task)).thenReturn(ImmutableList.of(
                new TaskRequests.Request("first", NOW, "Why does this UPDATE fail? Draft my reply.", Optional.of("It fails because the column is varchar.")),
                new TaskRequests.Request(turnId.toString(), NOW, "Add the error to the draft", Optional.of("The draft, with the error: …"))));

        ResultDigest asked = service.digest(new ResultDigestService.Request("question:" + turnId, "workspace", Optional.empty(), Optional.empty(), Optional.of(turnId.toString())));

        assertThat(asked.asked()).contains("Why does this UPDATE fail? Draft my reply.");
        assertThat(asked.answer()).contains("The draft, with the error: …");
        assertThat(asked.report()).contains("Investigation only; nothing to publish.");
        ResultDigest finished = service.digest(request(Optional.empty(), Optional.empty(), Optional.of(turnId.toString())));
        assertThat(finished.asked()).isEmpty();
        assertThat(finished.answer()).isEmpty();
    }

    private static ResultDigestService.Request request(Optional<String> reviewId, Optional<String> pullRequest, Optional<String> turnId)
    {
        return new ResultDigestService.Request("finished:turn", "workspace", reviewId, pullRequest, turnId);
    }

    private static ReviewEvidence command(String ref, String command, int exitCode)
    {
        String provenance = "command run by the agent in the review worktree; eventId=1; exitCode=" + exitCode + "; excerptTruncated=false";
        return new ReviewEvidence(ref, "command output: " + command, provenance, "$ " + command + "\nExit code: " + exitCode + "\n", "");
    }

    private static ReviewRun run(ReviewRun.State state, List<String> files, Optional<ReviewInvestigation> investigation, Optional<ReviewCoverage> coverage,
            Map<String, ReviewEvidence> evidence)
    {
        return new ReviewRun("run", "review", 1, ReviewRun.Scope.FULL, "main", "base", "base", "head", Optional.empty(), Optional.empty(),
                ImmutableList.of(), files.stream().map(file -> new DiffFile(file, "modified", 1, 1, "")).collect(ImmutableList.toImmutableList()), ImmutableList.of(),
                state, coverage, investigation, ImmutableList.of(), false, ImmutableMap.of(), evidence, ImmutableList.of(), Optional.empty(), 0, NOW, NOW,
                Optional.of(NOW));
    }

    private static ReviewFinding finding(String id, int ordinal, String title, String severity, List<ReviewEvidence> evidence)
    {
        return new ReviewFinding(id, "review", "run", ordinal, title, "Why it matters.", Optional.of("Walk it through."), Optional.of(severity),
                Optional.of(new ReviewAnchor("src/Finding.java", "RIGHT", 40, 42, ImmutableList.of(), ImmutableList.of())),
                evidence, 1, ReviewFinding.State.OPEN, Optional.empty(), "head",
                false, 3, NOW, NOW, ImmutableList.of(), ReviewFinding.Origin.AUTOMATIC, Optional.empty());
    }

    private static PullRequest row(String state)
    {
        return new PullRequest(7, "owner/repo", 62, "Move sessions to Redis", "dev-sam", "https://gitlab.example.com/owner/repo/-/merge_requests/62", NOW, NOW,
                PullRequest.Origin.OTHER, ImmutableList.of(), ImmutableMap.of(), true, null, null, null, ImmutableList.of(), PullRequestDetail.CiStatus.FAILING, 412, 198, 0,
                state, null, null, true, "clean", null, "rotate-keys", null, null, null, null);
    }

    private static PullRequestDetail detail(Instant mergedAt)
    {
        return new PullRequestDetail(7, "owner/repo", 62, "Move sessions to Redis", "https://gitlab.example.com/owner/repo/-/merge_requests/62", "open", true, true, "clean",
                "dev-sam", "", NOW, NOW, mergedAt, "main", "rotate-keys", "abc123", "", ImmutableList.of(), ImmutableList.of(), null,
                ImmutableList.of(new PullRequestDetail.Reviewer("lee", "", "APPROVED"), new PullRequestDetail.Reviewer("ana", "", "CHANGES_REQUESTED")),
                412, 198, 11, 1, PullRequestDetail.CiStatus.FAILING, ImmutableList.of(),
                ImmutableList.of(new PullRequestDetail.CheckRun(1L, "test (node 20)", "completed", "failure", "https://ci.example.com/1", "actions", "failing", NOW, NOW),
                        new PullRequestDetail.CheckRun(2L, "lint", "completed", "success", null, "actions", "successful", NOW, NOW),
                        new PullRequestDetail.CheckRun(3L, null, "completed", "success", null, "actions", "successful", NOW, NOW)),
                ImmutableList.of(), true);
    }
}
