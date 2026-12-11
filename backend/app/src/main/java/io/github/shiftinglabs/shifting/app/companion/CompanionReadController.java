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

import io.github.shiftinglabs.shifting.app.companion.CompanionReadContract.Catalog;
import io.github.shiftinglabs.shifting.app.companion.CompanionReadContract.Conversations;
import io.github.shiftinglabs.shifting.app.companion.CompanionReadContract.Messages;
import io.github.shiftinglabs.shifting.app.companion.CompanionReadContract.Review;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Optional;

import static java.util.Objects.requireNonNull;

/** Authenticated Electron reads for a paired companion. The phone never receives the localhost session credential. */
@RestController
@RequestMapping("/agent/companion")
public class CompanionReadController
{
    private final CompanionPairingService pairing;
    private final CompanionCatalogService catalog;
    private final CompanionConversationReader conversations;
    private final CompanionWorkReader work;
    private final CompanionPullRequestReviewReader reviews;
    private final CompanionPullRequestRefresh refresh;
    private final CompanionJiraReader jira;
    private final CompanionOpenTaskReader openTasks;
    private final CompanionRepositoryReader repositories;
    private final CompanionPullRequestReader pullRequests;
    private final CompanionGitHubReader gitHub;

    public CompanionReadController(CompanionPairingService pairing, CompanionCatalogService catalog, CompanionConversationReader conversations, CompanionWorkReader work,
            CompanionPullRequestReviewReader reviews, CompanionPullRequestRefresh refresh, CompanionJiraReader jira, CompanionOpenTaskReader openTasks,
            CompanionRepositoryReader repositories, CompanionPullRequestReader pullRequests, CompanionGitHubReader gitHub)
    {
        this.pairing = requireNonNull(pairing, "pairing is null");
        this.catalog = requireNonNull(catalog, "catalog is null");
        this.conversations = requireNonNull(conversations, "conversations is null");
        this.work = requireNonNull(work, "work is null");
        this.reviews = requireNonNull(reviews, "reviews is null");
        this.refresh = requireNonNull(refresh, "refresh is null");
        this.jira = requireNonNull(jira, "jira is null");
        this.openTasks = requireNonNull(openTasks, "openTasks is null");
        this.repositories = requireNonNull(repositories, "repositories is null");
        this.pullRequests = requireNonNull(pullRequests, "pullRequests is null");
        this.gitHub = requireNonNull(gitHub, "gitHub is null");
    }

    @GetMapping("/catalog")
    public Catalog catalog()
    {
        pairing.requirePaired();
        return catalog.catalog();
    }

    /** A task host's pull requests; a Mac's phones read them from GitHub or GitLab themselves, and the phone sends these only to a host. */
    @GetMapping("/pull-requests")
    public CompanionReadContract.PullRequests pullRequests(@RequestParam("workspaceID") String workspaceId, @RequestParam int page, @RequestParam int pageSize)
    {
        pairing.requirePaired();
        return pullRequests.pullRequests(workspaceId, page, pageSize);
    }

    @GetMapping("/pull-requests/{number}")
    public CompanionReadContract.PullRequestDetail pullRequest(@PathVariable int number, @RequestParam("workspaceID") String workspaceId)
    {
        pairing.requirePaired();
        return pullRequests.pullRequest(workspaceId, number);
    }

    @GetMapping("/pull-requests/{number}/discussion")
    public CompanionReadContract.PullRequestDiscussion discussion(@PathVariable int number, @RequestParam("workspaceID") String workspaceId,
            @RequestParam String expectedHead, @RequestParam int page, @RequestParam int pageSize)
    {
        pairing.requirePaired();
        return pullRequests.discussion(workspaceId, number, expectedHead, page, pageSize);
    }

    @GetMapping("/pull-requests/{number}/files")
    public CompanionReadContract.PullRequestFiles files(@PathVariable int number, @RequestParam("workspaceID") String workspaceId, @RequestParam String expectedHead,
            @RequestParam int page, @RequestParam int pageSize)
    {
        pairing.requirePaired();
        return pullRequests.files(workspaceId, number, expectedHead, page, pageSize);
    }

    @GetMapping("/pull-requests/{number}/patch")
    public CompanionReadContract.PullRequestPatch patch(@PathVariable int number, @RequestParam("workspaceID") String workspaceId, @RequestParam String expectedHead,
            @RequestParam String path)
    {
        pairing.requirePaired();
        return pullRequests.patch(workspaceId, number, expectedHead, path);
    }

    /** A private review's findings, on the computer that ran the review. */
    @GetMapping("/pull-requests/{number}/review")
    public Review review(@PathVariable int number, @RequestParam("workspaceID") String workspaceId, @RequestParam String expectedHead,
            @RequestParam(defaultValue = "1") int page, @RequestParam(defaultValue = "20") int pageSize)
    {
        pairing.requirePaired();
        refresh.ensure(workspaceId, number, expectedHead);
        pairing.requirePaired();
        return reviews.review(workspaceId, number, expectedHead, page, pageSize);
    }

    @GetMapping("/conversations")
    public Conversations conversations()
    {
        pairing.requirePaired();
        return conversations.conversations();
    }

    @GetMapping("/conversations/{id}")
    public Messages messages(@PathVariable String id, @RequestParam(defaultValue = "30") int limit)
    {
        pairing.requirePaired();
        return conversations.messages(id, limit);
    }

    @GetMapping("/work-items")
    public CompanionReadContract.WorkItems workItems(@RequestParam("workspaceID") String workspaceId)
    {
        pairing.requirePaired();
        return work.workItems(workspaceId);
    }

    @GetMapping("/work-items/link-candidates")
    public CompanionReadContract.LinkCandidates linkCandidates(@RequestParam(defaultValue = "") String search)
    {
        pairing.requirePaired();
        return work.linkCandidates(search);
    }

    /** A linked Jira ticket for the phone's item sheet, as the Mac saved it. */
    @GetMapping("/jira-tickets/{cloudId}/{issueId}")
    public CompanionReadContract.JiraTicket jiraTicket(@PathVariable String cloudId, @PathVariable String issueId)
    {
        pairing.requirePaired();
        return jira.ticket(cloudId, issueId);
    }

    @GetMapping("/task-results")
    public CompanionReadContract.TaskResults taskResults(@RequestParam("workspaceID") String workspaceId)
    {
        pairing.requirePaired();
        return work.taskResults(workspaceId);
    }

    /** The open tasks the snapshot leaves out, a page at a time; with search, every open task whose title or repository has the words. */
    @GetMapping("/open-tasks")
    public CompanionReadContract.OpenTasks openTasks(@RequestParam(defaultValue = "1") int page, @RequestParam(defaultValue = "20") int pageSize,
            @RequestParam("search") Optional<String> search)
    {
        pairing.requirePaired();
        return openTasks.openTasks(page, pageSize, search);
    }

    /** What adding one repository here does: its visibility as GitHub says now, and the fork it would push to. */
    @GetMapping("/repository-preview")
    public CompanionReadContract.RepositoryPreview repositoryPreview(@RequestParam("repositoryID") long repositoryId)
    {
        pairing.requirePaired();
        return repositories.preview(repositoryId);
    }

    /** This computer's repositories, with GitHub's visibility and their tasks. */
    @GetMapping("/repositories")
    public CompanionReadContract.Repositories repositories()
    {
        pairing.requirePaired();
        return repositories.repositories();
    }

    /** GitHub repositories the phone may add here, found with this computer's GitHub sign-in. */
    @GetMapping("/github/pull-requests")
    public CompanionReadContract.PullRequestSearch searchPullRequests(@RequestParam("repository") List<String> repositories, @RequestParam String involvement,
            @RequestParam boolean closed, @RequestParam(defaultValue = "") String text, @RequestParam boolean requester, @RequestParam Optional<String> after)
    {
        pairing.requirePaired();
        return gitHub.pullRequests(repositories, involvement, closed, text, requester, after);
    }

    @GetMapping("/github/issues")
    public CompanionReadContract.IssueSearch searchIssues(@RequestParam("repository") List<String> repositories, @RequestParam String involvement,
            @RequestParam boolean closed, @RequestParam(defaultValue = "") String text, @RequestParam Optional<String> after)
    {
        pairing.requirePaired();
        return gitHub.issues(repositories, involvement, closed, text, after);
    }

    @GetMapping("/github/issues/{number}")
    public CompanionReadContract.Issue issue(@PathVariable int number, @RequestParam String repository)
    {
        pairing.requirePaired();
        return gitHub.issue(repository, number);
    }

    @GetMapping("/github/pull-requests/{number}/commits")
    public CompanionReadContract.PullRequestCommits commits(@PathVariable int number, @RequestParam String repository)
    {
        pairing.requirePaired();
        return gitHub.commits(repository, number);
    }

    @GetMapping("/github/pull-requests/{number}/jobs/{job}")
    public CompanionReadContract.CheckJob job(@PathVariable int number, @PathVariable long job, @RequestParam String repository)
    {
        pairing.requirePaired();
        return gitHub.job(repository, number, job);
    }

    @GetMapping("/github/code-lines")
    public CompanionReadContract.CodeLines codeLines(@RequestParam String repository, @RequestParam String path, @RequestParam String ref, @RequestParam int first,
            @RequestParam int last)
    {
        pairing.requirePaired();
        return gitHub.codeLines(repository, path, ref, first, last);
    }

    @GetMapping("/repository-search")
    public CompanionReadContract.RepositorySearch repositorySearch(@RequestParam(defaultValue = "") String search)
    {
        pairing.requirePaired();
        return repositories.search(search);
    }
}
