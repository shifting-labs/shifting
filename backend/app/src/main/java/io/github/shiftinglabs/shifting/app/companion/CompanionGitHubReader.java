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

import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.app.companion.CompanionReadContract.CheckCounts;
import io.github.shiftinglabs.shifting.app.companion.CompanionReadContract.CheckJob;
import io.github.shiftinglabs.shifting.app.companion.CompanionReadContract.CodeLines;
import io.github.shiftinglabs.shifting.app.companion.CompanionReadContract.Commit;
import io.github.shiftinglabs.shifting.app.companion.CompanionReadContract.FoundIssue;
import io.github.shiftinglabs.shifting.app.companion.CompanionReadContract.FoundPullRequest;
import io.github.shiftinglabs.shifting.app.companion.CompanionReadContract.Issue;
import io.github.shiftinglabs.shifting.app.companion.CompanionReadContract.IssueComment;
import io.github.shiftinglabs.shifting.app.companion.CompanionReadContract.IssueLink;
import io.github.shiftinglabs.shifting.app.companion.CompanionReadContract.IssueSearch;
import io.github.shiftinglabs.shifting.app.companion.CompanionReadContract.JobStep;
import io.github.shiftinglabs.shifting.app.companion.CompanionReadContract.PullRequestCommits;
import io.github.shiftinglabs.shifting.app.companion.CompanionReadContract.PullRequestSearch;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubActionsClient;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubActionsClient.JobTail;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubFinder;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubFinder.IssueDetail;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubFinder.IssueInvolvement;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubFinder.PullRequestInvolvement;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubPullRequestReadClient;
import io.github.shiftinglabs.shifting.app.service.credentials.CredentialService;
import io.github.shiftinglabs.shifting.core.domain.PullRequestRef;
import io.github.shiftinglabs.shifting.core.domain.RepoRef;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static io.github.shiftinglabs.shifting.app.companion.CompanionReadBounds.fits;
import static io.github.shiftinglabs.shifting.app.companion.CompanionReadBounds.text;
import static java.util.Objects.requireNonNull;

/**
 * A phone's pull request and issue lists, an issue's page, a pull request's commits, a check's job and a link's lines of code, read from
 * GitHub.com with this Cloud host's own sign-in.
 */
@Service
public class CompanionGitHubReader
{
    /** GitHub.com's owner/name, as the phone checks it: never a "." or ".." for either part. */
    private static final Pattern REPOSITORY = Pattern.compile("(?!\\.\\.?/)[A-Za-z0-9._-]+/(?!\\.\\.?$)[A-Za-z0-9._-]+");

    /** As much of a job's log as a phone's check sheet shows. */
    private static final int LOG_TAIL_BYTES = 8192;

    private final GitHubFinder finder;
    private final GitHubPullRequestReadClient pullRequests;
    private final GitHubActionsClient actions;
    private final CredentialService credentials;
    private final ObjectMapper mapper;
    private final Clock clock;

    public CompanionGitHubReader(GitHubFinder finder, GitHubPullRequestReadClient pullRequests, GitHubActionsClient actions, CredentialService credentials, ObjectMapper mapper,
            Clock clock)
    {
        this.finder = requireNonNull(finder, "finder is null");
        this.pullRequests = requireNonNull(pullRequests, "pullRequests is null");
        this.actions = requireNonNull(actions, "actions is null");
        this.credentials = requireNonNull(credentials, "credentials is null");
        this.mapper = requireNonNull(mapper, "mapper is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    /** {@code involvement} is any, authored or reviewRequested. */
    public PullRequestSearch pullRequests(List<String> repositories, String involvement, boolean closed, String text, boolean requester, Optional<String> after)
    {
        check(repositories, text, after);
        PullRequestInvolvement who = switch (involvement) {
            case "any" -> PullRequestInvolvement.ANY;
            case "authored" -> PullRequestInvolvement.AUTHORED;
            case "reviewRequested" -> PullRequestInvolvement.REVIEW_REQUESTED;
            default -> throw invalid();
        };
        GitHubFinder.PullRequestPage page = finder.pullRequests(credentials.resolveGitHubToken(), repositories, who, closed, text, requester, after);
        List<FoundPullRequest> rows = page.pullRequests().stream().map(row -> new FoundPullRequest(row.repository(), row.number(), text(row.title(), 2000),
                text(row.author(), 256), row.state(), row.draft(), row.updatedAt().toEpochMilli(), row.endedAt().map(Instant::toEpochMilli), text(row.headSha(), 64),
                row.requestedReviewers().stream().limit(20).map(login -> text(login, 256)).collect(toImmutableList()), row.viewerRequested(),
                row.reviewRequester().map(login -> text(login, 256)), row.checks(),
                row.checkCounts().map(counts -> new CheckCounts(counts.passed(), counts.failed(), counts.pending())), row.comments(),
                row.labels().stream().limit(5).map(label -> text(label, 200)).collect(toImmutableList()), row.reviewDecision().map(value -> text(value, 32))))
                .collect(toImmutableList());
        return new PullRequestSearch(1, clock.millis(), text(page.viewer(), 256), rows, page.next().filter(cursor -> cursor.length() <= 200), false);
    }

    /** {@code involvement} is assigned, created or mentioned. */
    public IssueSearch issues(List<String> repositories, String involvement, boolean closed, String text, Optional<String> after)
    {
        check(repositories, text, after);
        IssueInvolvement who = switch (involvement) {
            case "assigned" -> IssueInvolvement.ASSIGNED;
            case "created" -> IssueInvolvement.CREATED;
            case "mentioned" -> IssueInvolvement.MENTIONED;
            default -> throw invalid();
        };
        GitHubFinder.IssuePage page = finder.issues(credentials.resolveGitHubToken(), repositories, who, closed, text, after);
        return new IssueSearch(1, clock.millis(), page.issues().stream().map(CompanionGitHubReader::issue).collect(toImmutableList()),
                page.next().filter(cursor -> cursor.length() <= 200), false);
    }

    public Issue issue(String repository, int number)
    {
        if (!REPOSITORY.matcher(repository).matches() || number < 1) {
            throw invalid();
        }
        IssueDetail detail = finder.issue(credentials.resolveGitHubToken(), repository, number)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "The Cloud host's GitHub sign-in can't see this issue"));
        List<IssueComment> comments = new ArrayList<>(detail.comments().stream()
                .map(comment -> new IssueComment(text(comment.author(), 256), comment.at().map(Instant::toEpochMilli), text(comment.body(), 2048))).toList());
        String body = text(detail.body(), 16 * 1024);
        boolean truncated = !body.equals(detail.body()) || detail.comments().stream().anyMatch(comment -> comment.body().length() != text(comment.body(), 2048).length());
        Issue issue = page(detail, repository, number, body, comments, truncated);
        // The oldest comments give way first, so the page fits one answer.
        while (!fits(mapper, issue) && !comments.isEmpty()) {
            comments.removeFirst();
            issue = page(detail, repository, number, body, comments, true);
        }
        return issue;
    }

    /** A pull request's commits, oldest first, each by its message's first line. */
    public PullRequestCommits commits(String repository, int number)
    {
        PullRequestRef pullRequest = pullRequest(repository, number);
        List<Commit> commits = new ArrayList<>(pullRequests.fetchPrDiffCommits(credentials.resolveGitHubToken(), pullRequest, ImmutableList.of(), Optional.empty())
                .orElse(ImmutableList.of()).stream().limit(250)
                .map(commit -> new Commit(text(commit.sha(), 64), text(Optional.ofNullable(commit.message()).orElse("").lines().findFirst().orElse(""), 256),
                        text(Optional.ofNullable(commit.author()).orElse("ghost"), 256), Optional.ofNullable(commit.authoredAt()).map(Instant::toEpochMilli)))
                .toList());
        PullRequestCommits answer = new PullRequestCommits(1, clock.millis(), repository, number, commits, false);
        // The oldest commits give way first, so the list fits one answer.
        while (!fits(mapper, answer) && !commits.isEmpty()) {
            commits.removeFirst();
            answer = new PullRequestCommits(1, clock.millis(), repository, number, commits, true);
        }
        return answer;
    }

    /** A check's job: its steps and the end of its log. */
    public CheckJob job(String repository, int number, long job)
    {
        PullRequestRef pullRequest = pullRequest(repository, number);
        if (job < 1) {
            throw invalid();
        }
        JobTail tail = actions.jobTail(credentials.resolveGitHubToken(), pullRequest, job, LOG_TAIL_BYTES);
        List<JobStep> steps = tail.steps().stream().limit(100).map(step -> new JobStep(text(step.name(), 200), text(step.status(), 32),
                step.conclusion().map(conclusion -> text(conclusion, 32)), step.startedAt().map(Instant::toEpochMilli), step.completedAt().map(Instant::toEpochMilli)))
                .collect(toImmutableList());
        return new CheckJob(1, clock.millis(), repository, number, job, steps, text(tail.log(), LOG_TAIL_BYTES), tail.steps().size() > steps.size());
    }

    /** Lines {@code first} through {@code last} of a file at a commit or branch, as a link to code names them: at most 4. */
    public CodeLines codeLines(String repository, String path, String ref, int first, int last)
    {
        if (!REPOSITORY.matcher(repository).matches() || path.isEmpty() || path.length() > 1024 || path.codePoints().anyMatch(Character::isISOControl)
                || Arrays.stream(path.split("/", -1)).anyMatch(part -> part.isEmpty() || part.equals(".") || part.equals(".."))
                || ref.isEmpty() || ref.length() > 256 || ref.codePoints().anyMatch(Character::isISOControl) || first < 1 || last < first) {
            throw invalid();
        }
        String[] parts = repository.split("/");
        List<String> lines = pullRequests.fetchRepositoryFileLines(credentials.resolveGitHubToken(), RepoRef.of(parts[0], parts[1]), path, ref, first,
                (int) Math.min(last, first + 3L)).orElse(ImmutableList.of());
        List<String> shown = lines.stream().map(line -> text(line, 2048)).collect(toImmutableList());
        return new CodeLines(1, clock.millis(), repository, path, ref, first, shown, !shown.equals(lines));
    }

    private static PullRequestRef pullRequest(String repository, int number)
    {
        if (!REPOSITORY.matcher(repository).matches() || number < 1) {
            throw invalid();
        }
        String[] parts = repository.split("/");
        return PullRequestRef.of(parts[0], parts[1], number);
    }

    private Issue page(IssueDetail detail, String repository, int number, String body, List<IssueComment> comments, boolean truncated)
    {
        return new Issue(1, clock.millis(), repository, number, issue(detail.issue()), body, detail.url().filter(url -> url.startsWith("https://") && url.length() <= 2048),
                List.copyOf(comments), detail.assignees().stream().limit(20).map(login -> text(login, 256)).collect(toImmutableList()),
                detail.milestone().map(title -> text(title, 256)),
                detail.linked().stream().limit(10).map(link -> new IssueLink(link.number(), text(link.title(), 2000), link.closed())).collect(toImmutableList()), truncated);
    }

    private static FoundIssue issue(GitHubFinder.FoundIssue issue)
    {
        return new FoundIssue(issue.repository(), issue.number(), text(issue.title(), 2000), text(issue.author(), 256), issue.closed(), issue.updatedAt().toEpochMilli(),
                issue.labels().stream().limit(5).map(label -> text(label, 200)).collect(toImmutableList()), issue.comments(), issue.linkedPullRequests());
    }

    private static void check(List<String> repositories, String text, Optional<String> after)
    {
        if (repositories.isEmpty() || repositories.size() > 50 || !repositories.stream().allMatch(name -> REPOSITORY.matcher(name).matches())
                || text.length() > 256 || text.codePoints().anyMatch(Character::isISOControl)
                || after.filter(cursor -> cursor.isEmpty() || cursor.length() > 200 || cursor.codePoints().anyMatch(Character::isISOControl)).isPresent()) {
            throw invalid();
        }
    }

    private static ResponseStatusException invalid()
    {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, "The read is not one a phone asks");
    }
}
