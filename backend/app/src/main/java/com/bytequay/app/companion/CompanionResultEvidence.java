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

import com.bytequay.agent.core.AgentTask;
import com.bytequay.agent.core.TaskWorktree;
import com.bytequay.agent.core.WorktreeService;
import com.bytequay.app.companion.CompanionTaskContract.Checks;
import com.bytequay.app.companion.CompanionTaskContract.Lines;
import com.bytequay.app.git.command.GitCommandRunner;
import com.bytequay.app.service.pr.PullRequestService;
import com.bytequay.app.workspace.TaskPullRequestOwnership;
import com.bytequay.core.domain.PullRequest;
import com.bytequay.core.domain.PullRequestDetail;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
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

    public CompanionResultEvidence(TaskPullRequestOwnership ownership, PullRequestService pullRequests, WorktreeService worktrees, GitCommandRunner git)
    {
        this.ownership = requireNonNull(ownership, "ownership is null");
        this.pullRequests = requireNonNull(pullRequests, "pullRequests is null");
        this.worktrees = requireNonNull(worktrees, "worktrees is null");
        this.git = requireNonNull(git, "git is null");
    }

    /** Each fact is left out when it can't be read, so a card never shows a guess. */
    public record Evidence(Optional<Checks> checks, Optional<Lines> lines, Optional<Integer> commits)
    {
        public static final Evidence NONE = new Evidence(Optional.empty(), Optional.empty(), Optional.empty());
    }

    public Evidence of(AgentTask task)
    {
        Optional<PullRequest> pull = task.interactive() ? ownership.linkedPullRequest(task) : Optional.empty();
        Optional<Checks> checks = pull.flatMap(found -> pullRequests.findPullRequestDetail(found.repo(), found.number())).flatMap(CompanionResultEvidence::checks);
        Optional<Path> checkout = task.worktreeRemovedAt().isPresent() ? Optional.empty() : task.taskWorktree().flatMap(this::checkout);
        Optional<Lines> lines = checkout.flatMap(path -> lines(path, task.taskWorktree().orElseThrow()))
                .or(() -> pull.map(found -> new Lines(found.additions(), found.deletions())));
        Optional<Integer> commits = checkout.flatMap(path -> commits(path, task.taskWorktree().orElseThrow()));
        return new Evidence(checks, lines, commits);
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
