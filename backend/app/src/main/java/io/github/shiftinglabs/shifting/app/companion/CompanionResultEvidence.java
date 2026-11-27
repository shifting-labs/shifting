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

import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TaskWorktree;
import io.github.shiftinglabs.shifting.agent.core.WorktreeService;
import io.github.shiftinglabs.shifting.app.companion.CompanionTaskContract.Checks;
import io.github.shiftinglabs.shifting.app.companion.CompanionTaskContract.Findings;
import io.github.shiftinglabs.shifting.app.companion.CompanionTaskContract.Lines;
import io.github.shiftinglabs.shifting.app.companion.CompanionTaskContract.PullRequestRef;
import io.github.shiftinglabs.shifting.app.companion.CompanionTaskContract.RequestLabel;
import io.github.shiftinglabs.shifting.app.git.command.GitCommandRunner;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestService;
import io.github.shiftinglabs.shifting.app.workspace.TaskPullRequestOwnership;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.domain.PullRequestDetail;
import io.github.shiftinglabs.shifting.core.review.AgentReview;
import io.github.shiftinglabs.shifting.core.review.AgentReviewStore;
import io.github.shiftinglabs.shifting.core.review.ReviewFinding;
import io.github.shiftinglabs.shifting.core.review.ReviewRun;
import io.github.shiftinglabs.shifting.core.store.PullRequestStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static java.util.Objects.requireNonNull;

/** The proof a result card shows: the linked pull request's checks from its stored detail, and the task's own lines and commits from two local Git reads. */
@Service
public class CompanionResultEvidence
{
    private static final Logger log = LoggerFactory.getLogger(CompanionResultEvidence.class);
    private static final Pattern ADDED = Pattern.compile("(\\d+) insertion");
    private static final Pattern REMOVED = Pattern.compile("(\\d+) deletion");

    private final TaskPullRequestOwnership ownership;
    private final PullRequestService pullRequests;
    private final WorktreeService worktrees;
    private final GitCommandRunner git;
    private final AgentReviewStore reviews;
    private final PullRequestStore stored;

    public CompanionResultEvidence(TaskPullRequestOwnership ownership, PullRequestService pullRequests, WorktreeService worktrees, GitCommandRunner git,
            AgentReviewStore reviews, PullRequestStore stored)
    {
        this.ownership = requireNonNull(ownership, "ownership is null");
        this.pullRequests = requireNonNull(pullRequests, "pullRequests is null");
        this.worktrees = requireNonNull(worktrees, "worktrees is null");
        this.git = requireNonNull(git, "git is null");
        this.reviews = requireNonNull(reviews, "reviews is null");
        this.stored = requireNonNull(stored, "stored is null");
    }

    /**
     * Each fact is left out when it can't be read, so a card never shows a guess.
     *
     * @param pullRequest the pull request the task opened, or the one a review task reviewed, from stored data
     * @param findings a review task's standing findings
     */
    public record Evidence(Optional<Checks> checks, Optional<Lines> lines, Optional<Integer> commits, Optional<PullRequestRef> pullRequest, Optional<Findings> findings) {}

    private static final Pattern CONFLICT_FIX = Pattern.compile(
            "^# Merge conflict fix request\n\nPull request: (\\S+#\\d+)\nBase branch: ([^\n]+)\nConflicting files:\n((?:- [^\n]*\n)+)\n");

    /**
     * How the Mac's request cards name a request it generated, from the review run that owns the turn or a conflict fix's header;
     * the user's own words have no label.
     */
    public Optional<RequestLabel> label(TaskId taskId, String turnId, String text)
    {
        Optional<RequestLabel> review = reviews.findReviewByTask(taskId.toString()).flatMap(found -> reviews.listRuns(found.id()).stream()
                .filter(run -> run.turnIds().contains(turnId)).findFirst().map(run -> new RequestLabel(action(found, run, turnId), topic(found))));
        return review.or(() -> conflictFix(text));
    }

    private static String action(AgentReview review, ReviewRun run, String turnId)
    {
        if (run.turnIds().indexOf(turnId) > 0) {
            return "Follow-up review";
        }
        return switch (run.scope()) {
            case INCREMENTAL -> "Review new commits";
            case COMMITS -> "Review chosen commits";
            case FULL -> review.number().isPresent() ? "Review pull request" : "Review changes";
        };
    }

    private static String topic(AgentReview review)
    {
        String repo = CompanionReadBounds.text(review.repo(), 256);
        return review.number().isPresent() ? repo + "#" + review.number().getAsInt() : repo + (review.replay().isPresent() ? " · Past change" : " · Local changes");
    }

    static Optional<RequestLabel> conflictFix(String text)
    {
        Matcher header = CONFLICT_FIX.matcher(text);
        if (!header.find()) {
            return Optional.empty();
        }
        long files = header.group(3).equals("- Not listed\n") ? 0 : header.group(3).lines().count();
        String count = files == 0 ? "" : files == 1 ? " · 1 file" : " · " + files + " files";
        return Optional.of(new RequestLabel("Fix conflicts", CompanionReadBounds.text(header.group(1) + " · onto " + header.group(2) + count, 512)));
    }

    public Evidence of(AgentTask task)
    {
        Optional<AgentReview> review = reviews.findReviewByTask(task.id().toString());
        Optional<PullRequest> pull = task.interactive() ? ownership.linkedPullRequest(task) : Optional.empty();
        Optional<PullRequest> subject = review.isPresent() ? review.flatMap(this::reviewed) : pull;
        Optional<PullRequestRef> reference = subject.map(found ->
                new PullRequestRef(CompanionReadBounds.text(found.repo(), 256), found.number(), CompanionReadBounds.text(found.title(), 512)));
        Optional<Findings> findings = review.map(found -> findings(reviews.listFindings(found.id())));
        Optional<Checks> checks = pull.flatMap(found -> pullRequests.findPullRequestDetail(found.repo(), found.number())).flatMap(CompanionResultEvidence::checks);
        Optional<Path> checkout = task.worktreeRemovedAt().isPresent() ? Optional.empty() : task.taskWorktree().flatMap(this::checkout);
        Optional<Lines> lines = checkout.flatMap(path -> lines(path, task.taskWorktree().orElseThrow()))
                .or(() -> pull.map(found -> new Lines(found.additions(), found.deletions())));
        Optional<Integer> commits = checkout.flatMap(path -> commits(path, task.taskWorktree().orElseThrow()));
        return new Evidence(checks, lines, commits, reference, findings);
    }

    /** The pull request a review reviewed, from stored rows by repository: its own number, or the one a replay reviewed. */
    private Optional<PullRequest> reviewed(AgentReview review)
    {
        OptionalInt number = review.number().isPresent() ? review.number() : review.replay().map(replay -> OptionalInt.of(replay.number())).orElse(OptionalInt.empty());
        return number.isPresent() ? stored.findIdByRepoAndNumber(review.repo(), number.getAsInt()).flatMap(stored::findById) : Optional.empty();
    }

    /** Findings the review still stands by: not withdrawn and not left behind by a newer head. */
    static Findings findings(List<ReviewFinding> all)
    {
        List<String> severities = all.stream().filter(finding -> finding.state() != ReviewFinding.State.WITHDRAWN && !finding.outdated())
                .map(finding -> finding.severity().map(value -> value.toLowerCase(Locale.ROOT)).orElse("")).toList();
        return new Findings(severities.size(), (int) severities.stream().filter("critical"::equals).count(), (int) severities.stream().filter("high"::equals).count(),
                (int) severities.stream().filter("medium"::equals).count(), (int) severities.stream().filter("low"::equals).count());
    }

    private static Optional<Checks> checks(PullRequestDetail detail)
    {
        List<String> categories = detail.checkRuns().stream().filter(check -> check.name() != null)
                .map(check -> Optional.ofNullable(check.category()).orElse("pending")).toList();
        if (categories.isEmpty()) {
            return Optional.empty();
        }
        int passed = (int) categories.stream().filter(category -> category.equals("successful") || category.equals("neutral") || category.equals("skipped")).count();
        int failed = (int) categories.stream().filter(category -> category.equals("failing") || category.equals("cancelled")).count();
        return Optional.of(new Checks(passed, failed, categories.size()));
    }

    private Optional<Path> checkout(TaskWorktree worktree)
    {
        try {
            return Optional.of(worktrees.ownedCheckout(worktree));
        }
        catch (RuntimeException unavailable) {
            log.debug("Left out the result evidence of task worktree {}: {}", worktree.taskId(), unavailable.getMessage());
            return Optional.empty();
        }
    }

    private Optional<Lines> lines(Path checkout, TaskWorktree worktree)
    {
        // Against the start commit, so uncommitted work counts too.
        GitCommandRunner.Result stat = git.run(checkout, "--no-optional-locks", "diff", "--shortstat", worktree.startCommit());
        if (!stat.successful() || stat.truncated()) {
            return Optional.empty();
        }
        return Optional.of(new Lines(count(ADDED, stat.output()), count(REMOVED, stat.output())));
    }

    private Optional<Integer> commits(Path checkout, TaskWorktree worktree)
    {
        GitCommandRunner.Result counted = git.run(checkout, "rev-list", "--count", worktree.startCommit() + "..HEAD");
        try {
            return counted.successful() ? Optional.of(Integer.parseInt(counted.output().strip())) : Optional.empty();
        }
        catch (NumberFormatException unreadable) {
            return Optional.empty();
        }
    }

    static int count(Pattern pattern, String shortstat)
    {
        Matcher matcher = pattern.matcher(shortstat);
        return matcher.find() ? Integer.parseInt(matcher.group(1)) : 0;
    }
}
