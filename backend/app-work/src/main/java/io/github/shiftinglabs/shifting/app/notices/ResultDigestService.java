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
import io.github.shiftinglabs.shifting.agent.core.AgentStorageException;
import io.github.shiftinglabs.shifting.agent.core.AgentTurn;
import io.github.shiftinglabs.shifting.agent.core.DevelopmentTurnOrigin;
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
import io.github.shiftinglabs.shifting.core.domain.PullRequestRef;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.hosting.HostingProvider;
import io.github.shiftinglabs.shifting.core.review.AgentReview;
import io.github.shiftinglabs.shifting.core.review.AgentReviewStore;
import io.github.shiftinglabs.shifting.core.review.ReviewAnchor;
import io.github.shiftinglabs.shifting.core.review.ReviewCoverage;
import io.github.shiftinglabs.shifting.core.review.ReviewDraftStore;
import io.github.shiftinglabs.shifting.core.review.ReviewEvidence;
import io.github.shiftinglabs.shifting.core.review.ReviewFinding;
import io.github.shiftinglabs.shifting.core.review.ReviewInvestigation;
import io.github.shiftinglabs.shifting.core.review.ReviewRun;
import io.github.shiftinglabs.shifting.core.review.ReviewStep;
import io.github.shiftinglabs.shifting.core.store.PullRequestStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static java.util.Comparator.comparing;
import static java.util.Objects.requireNonNull;

/** Reads what a result card decides from, from local stores only: it never contacts a provider or dates the viewer's last look. */
@Service
public class ResultDigestService
{
    /** The review tools' severities, most severe first. */
    // The review tools record a command's output under this source, followed by the command line, and its exit code in the provenance.
    private static final String COMMAND_SOURCE = "command output: ";
    private static final Pattern EXIT_CODE = Pattern.compile("exitCode=(-?\\d+)");
    /** As many findings as a review result shows; the review itself holds every one. */
    private static final int FINDINGS = 20;

    private final WorkspaceStore workspaces;
    private final AgentReviewStore reviews;
    private final PullRequestStore pullRequests;
    private final PullRequestService details;
    private final CredentialService credentials;
    private final AgentTurnStore turns;
    private final ReviewDraftStore drafts;
    private final TaskRequests requests;

    public ResultDigestService(WorkspaceStore workspaces, AgentReviewStore reviews, PullRequestStore pullRequests, PullRequestService details, CredentialService credentials,
            AgentTurnStore turns, ReviewDraftStore drafts, TaskRequests requests)
    {
        this.workspaces = requireNonNull(workspaces, "workspaces is null");
        this.reviews = requireNonNull(reviews, "reviews is null");
        this.pullRequests = requireNonNull(pullRequests, "pullRequests is null");
        this.details = requireNonNull(details, "details is null");
        this.credentials = requireNonNull(credentials, "credentials is null");
        this.turns = requireNonNull(turns, "turns is null");
        this.drafts = requireNonNull(drafts, "drafts is null");
        this.requests = requireNonNull(requests, "requests is null");
    }

    /**
     * The notice facts a card already holds: its pull request as {@code owner/repo#number}, its review, and the turn it reports.
     */
    public record Request(String noticeId, String workspaceId, Optional<String> reviewId, Optional<String> pullRequest, Optional<String> turnId)
    {
        public Request
        {
            requireNonNull(noticeId, "noticeId is null");
            requireNonNull(workspaceId, "workspaceId is null");
            requireNonNull(reviewId, "reviewId is null");
            requireNonNull(pullRequest, "pullRequest is null");
            requireNonNull(turnId, "turnId is null");
        }
    }

    public ResultDigest digest(Request request)
    {
        Optional<Workspace> workspace = workspaces.findById(request.workspaceId());
        String host = workspace.map(Workspace::provider).filter(HostingProvider.GITLAB::equals).map(_ -> "GitLab").orElse("GitHub");
        Optional<AgentReview> review = request.reviewId().flatMap(reviews::findReview).filter(found -> found.workspaceId().equals(request.workspaceId()));
        // A review's turn reports nothing of its own; its findings say what it found.
        Optional<AgentTurn> turn = review.isPresent() ? Optional.empty() : request.turnId().map(TurnId::valueOf).flatMap(turns::find);
        Optional<String> report = turn.flatMap(found -> workReport(found, turns));
        List<String> options = turn.flatMap(AgentTurn::developmentResult).flatMap(DevelopmentResultReport::question).map(DevelopmentQuestion::options)
                .orElse(ImmutableList.of());
        // A question is decided from what the task was asked and what the agent answered, not only its short report.
        List<TaskRequests.Request> asked = turn.filter(_ -> request.noticeId().startsWith("question:")).map(this::retainedRequests)
                .orElse(ImmutableList.of());
        Optional<String> answer = turn.flatMap(found -> asked.stream().filter(each -> each.turnId().equals(found.id().toString())).findFirst())
                .flatMap(TaskRequests.Request::answer);
        return new ResultDigest(request.noticeId(), host, request.pullRequest().flatMap(this::pull), review.flatMap(this::review), report, options,
                asked.stream().findFirst().map(TaskRequests.Request::words), answer);
    }

    private List<TaskRequests.Request> retainedRequests(AgentTurn turn)
    {
        try {
            return requests.read(turn.taskId());
        }
        catch (AgentStorageException unavailable) {
            // The turn's report and choices survive a missing task log.
            return ImmutableList.of();
        }
    }

    /**
     * What a finished turn reports of the work: the agent's own account, or, for a step Shifting ran after the user's turn that finished
     * ready, such as committing or publishing it, that turn's account, since the step's own is about its plumbing. A step that could not
     * finish keeps its own account, which says why.
     */
    static Optional<String> workReport(AgentTurn turn, AgentTurnStore turns)
    {
        Optional<String> own = said(turn);
        if (turn.developmentResult().filter(DevelopmentResultReport::readyForDelivery).isEmpty()) {
            return own;
        }
        return turn.developmentOrigin().map(DevelopmentTurnOrigin::parentUserTurnId).flatMap(turns::find).flatMap(ResultDigestService::said).or(() -> own);
    }

    private static Optional<String> said(AgentTurn turn)
    {
        return turn.developmentResult().flatMap(DevelopmentResultReport::message).filter(text -> !text.isBlank());
    }

    /** A review's digest as its result card reads it, with its pull request when it has one; empty when the review is gone. */
    public Optional<ResultDigest> review(String reviewId)
    {
        return reviews.findReview(reviewId).map(review -> digest(new Request("review:" + reviewId, review.workspaceId(), Optional.of(reviewId),
                review.number().stream().mapToObj(number -> review.repo() + "#" + number).findFirst(), Optional.empty())));
    }

    private Optional<ResultDigest.Pull> pull(String ref)
    {
        PullRequestRef parsed = PullRequestRef.parse(ref).orElseThrow(() -> new IllegalArgumentException("pullRequest is not owner/repo#number: " + ref));
        String repo = parsed.repoFullName();
        int number = parsed.number();
        Optional<PullRequest> row = pullRequests.findIdByRepoAndNumber(repo, number).flatMap(pullRequests::findById);
        if (row.isEmpty()) {
            return Optional.empty();
        }
        PullRequest stored = row.orElseThrow();
        Optional<PullRequestDetail> detail = details.findPullRequestDetail(repo, number);
        Optional<String> viewer = credentials.cachedLogin();
        List<String> approvers = detail.map(found -> found.reviewers().stream().filter(reviewer -> "APPROVED".equals(reviewer.state()))
                .map(PullRequestDetail.Reviewer::login).collect(toImmutableList())).orElse(ImmutableList.of());
        List<ResultDigest.Check> checks = detail.map(found -> found.checkRuns().stream().filter(check -> check.name() != null)
                .map(check -> new ResultDigest.Check(check.name(), Optional.ofNullable(check.category()).orElse("pending"), Optional.ofNullable(check.detailsUrl())))
                .collect(toImmutableList())).orElse(ImmutableList.of());
        // GitLab keeps a merge request "opened" or "locked"; the card reads open, closed or merged.
        String stated = detail.filter(found -> found.mergedAt() != null).map(_ -> "merged")
                .or(() -> Optional.ofNullable(stored.state())).or(() -> detail.map(PullRequestDetail::state)).orElse("open").toLowerCase(Locale.ROOT);
        String state = stated.equals("merged") ? "merged" : stated.equals("closed") || stated.equals("locked") ? "closed" : "open";
        boolean draft = detail.map(PullRequestDetail::draft).orElse(stored.draft());
        return Optional.of(new ResultDigest.Pull(number, stored.title(), stored.htmlUrl(), state, draft, stored.mine(viewer), stored.author(),
                detail.map(PullRequestDetail::headSha), detail.map(PullRequestDetail::baseRef), detail.map(PullRequestDetail::additions).orElse(stored.additions()),
                detail.map(PullRequestDetail::deletions).orElse(stored.deletions()), detail.map(PullRequestDetail::changedFiles).orElse(0), checks, approvers,
                viewer.filter(login -> approvers.stream().anyMatch(login::equalsIgnoreCase)).isPresent(), stored.mergeBlocked(),
                detail.map(PullRequestDetail::mergeable).or(() -> Optional.ofNullable(stored.mergeable())), detail.filter(PullRequestDetail::viewerCanWrite).isPresent()));
    }

    private Optional<ResultDigest.Review> review(AgentReview review)
    {
        Optional<ReviewRun> latest = reviews.listRuns(review.id()).stream().filter(run -> !run.explanationOnly()).reduce((first, last) -> last)
                .filter(run -> run.state() == ReviewRun.State.ACCEPTED);
        if (latest.isEmpty()) {
            return Optional.empty();
        }
        ReviewRun run = latest.orElseThrow();
        List<ReviewFinding> all = reviews.listFindings(review.id());
        List<ResultDigest.Finding> open = all.stream()
                .filter(finding -> finding.state() == ReviewFinding.State.OPEN && finding.validatedHeadSha().equals(run.sourceRevision()))
                .sorted(comparing(ReviewFinding::severityRank).thenComparingInt(ReviewFinding::ordinal))
                .limit(FINDINGS)
                .map(ResultDigestService::finding)
                .collect(toImmutableList());
        int handled = (int) all.stream().filter(finding -> finding.state() == ReviewFinding.State.RESOLVED && finding.validatedHeadSha().equals(run.sourceRevision())).count();
        Set<String> changed = run.diff().stream().map(DiffFile::filename).collect(toImmutableSet());
        // The working investigation holds the latest reading; a run that sealed its only one keeps it in that step.
        List<String> read = run.investigation().or(() -> run.latestSealedInvestigation().flatMap(ReviewStep::investigation))
                .map(ReviewInvestigation::reviewedFiles).orElse(ImmutableList.of());
        int filesRead = (int) read.stream().distinct().filter(changed::contains).count();
        Set<String> cited = all.stream().flatMap(finding -> finding.evidence().stream()).map(ReviewEvidence::ref).collect(toImmutableSet());
        return Optional.of(new ResultDigest.Review(run.headSha(), review.observedHeadSha(), filesRead, changed.size(),
                run.coverage().map(ReviewCoverage::complete).orElse(true),
                run.coverage().map(ReviewCoverage::omissions).orElse(ImmutableList.of()),
                run.coverage().map(ReviewCoverage::warnings).orElse(ImmutableList.of()),
                commands(run, cited), open, handled, review.sourceTaskId(), submittedAt(review, run)));
    }

    private Optional<Instant> submittedAt(AgentReview review, ReviewRun run)
    {
        if (review.pullRequestId().isEmpty() || review.number().isEmpty()) {
            return Optional.empty();
        }
        return pullRequests.findHostingIdentity(review.pullRequestId().getAsLong())
                .filter(identity -> identity.number() == review.number().getAsInt())
                .flatMap(identity -> drafts.find(identity.repositoryId() + "#" + identity.number()))
                .flatMap(draft -> draft.submittedAt(run.headSha()))
                .filter(submitted -> !submitted.isBefore(run.endedAt().orElseThrow()));
    }

    /** The commands the reviewer ran in this run that no finding cites, each once, with the exit code of its latest run. */
    private static List<ResultDigest.Command> commands(ReviewRun run, Set<String> cited)
    {
        Map<String, ResultDigest.Command> commands = new LinkedHashMap<>();
        for (ReviewEvidence evidence : run.evidence().values()) {
            if (!evidence.source().startsWith(COMMAND_SOURCE) || cited.contains(evidence.ref())) {
                continue;
            }
            String command = evidence.source().substring(COMMAND_SOURCE.length());
            commands.remove(command);
            commands.put(command, new ResultDigest.Command(command, exitCode(evidence)));
        }
        return ImmutableList.copyOf(commands.values());
    }

    private static ResultDigest.Finding finding(ReviewFinding finding)
    {
        Optional<String> ran = finding.evidence().stream().filter(evidence -> evidence.source().startsWith(COMMAND_SOURCE)).findFirst()
                .map(evidence -> evidence.source().substring(COMMAND_SOURCE.length()) + exitCode(evidence).map(code -> " · exit " + code).orElse(""));
        return new ResultDigest.Finding(finding.id(), finding.label(), finding.title(), finding.body(), finding.severity().map(value -> value.toLowerCase(Locale.ROOT)),
                finding.anchor().map(ReviewAnchor::path), finding.anchor().map(ReviewAnchor::startLine), finding.outdated(), finding.version(), finding.revision(), ran);
    }

    private static Optional<Integer> exitCode(ReviewEvidence evidence)
    {
        Matcher matcher = EXIT_CODE.matcher(evidence.provenance());
        return matcher.find() ? Optional.of(Integer.parseInt(matcher.group(1))) : Optional.empty();
    }
}
