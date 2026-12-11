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

import com.fasterxml.jackson.annotation.JsonProperty;
import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.app.companion.CompanionAssistantContract.Proposal;
import io.github.shiftinglabs.shifting.app.companion.CompanionAssistantContract.Reference;
import io.github.shiftinglabs.shifting.app.companion.CompanionAssistantContract.Report;
import io.github.shiftinglabs.shifting.app.companion.CompanionAssistantContract.Result;

import java.util.List;
import java.util.Optional;

/** Display-only cached data. The Mac and account that signed a projection supply its outer scope. */
public final class CompanionReadContract
{
    private CompanionReadContract() {}

    public record Catalog(int version, long generatedAt, List<Workspace> workspaces, List<Circle> circles, boolean truncated)
    {
        public Catalog
        {
            workspaces = ImmutableList.copyOf(workspaces);
            circles = ImmutableList.copyOf(circles);
        }
    }

    /** The hosting login lets the phone match a sign-in for that account: one made on the phone, or one this Mac handed over on request. */
    public record Workspace(String id, String name, String repository, boolean watched, @JsonProperty("hostingAccountID") Optional<Long> hostingAccountId,
            @JsonProperty("hostingRepositoryID") Optional<Long> hostingRepositoryId, String provider, String serverHost, Optional<Long> lastMetadataSyncAt,
            Optional<String> hostingLogin) {}

    public record Circle(String id, @JsonProperty("hostingAccountID") long hostingAccountId, String provider, String serverHost, String name,
            List<String> repositories, List<String> memberLogins, Optional<String> hostingLogin)
    {
        public Circle
        {
            repositories = ImmutableList.copyOf(repositories);
            memberLogins = ImmutableList.copyOf(memberLogins);
        }
    }

    /**
     * A Jira ticket as the Mac last saved it, for the phone's item sheet: no Jira call, and nothing the Mac did not already store.
     *
     * @param category the status category: new, indeterminate or done
     * @param comments the newest last
     */
    public record JiraTicket(int version, long generatedAt, @JsonProperty("cloudID") String cloudId, @JsonProperty("issueID") String issueId, String key, String url,
            String title, String status, String category, Optional<Person> reporter, Optional<Person> assignee, Optional<String> priority, String description,
            List<JiraComment> comments, long updatedAt)
    {
        public JiraTicket
        {
            comments = ImmutableList.copyOf(comments);
        }
    }

    public record Person(String name) {}

    public record JiraComment(String author, String body, long at) {}

    /** A private review's findings for one pull request head; no investigation, source file contents, or tool logs cross this boundary. */
    public record Review(int version, long generatedAt, String workspaceID, long hostingAccountID, long hostingRepositoryID, int number, String expectedHead,
            Optional<Long> validatedAt, boolean stale, int page, int pageSize, Optional<ReviewSummary> review, List<Finding> findings, boolean hasNext, boolean truncated)
    {
        public Review
        {
            findings = ImmutableList.copyOf(findings);
        }
    }

    public record ReviewSummary(String id, String state, String taskID, long updatedAt, Optional<String> observedHead, boolean active, Optional<String> runState) {}

    /**
     * One private review finding as the phone's card shows it.
     *
     * @param code the first line of code the finding is about, trimmed
     */
    /**
     * A finding as the phone's PR page shows it.
     *
     * @param revision what an ask answers, and {@code version} what a dismissal guards
     * @param draft where it stands in the user's review draft: {@code included}, {@code sending}, {@code posted} or {@code uncertain}
     * @param messages the user's questions about it and the reviewer's answers, the latest last
     * @param replying the reviewer is answering the last question
     */
    public record Finding(String id, String title, String body, Optional<String> severity, String state, String validatedHead, boolean outdated,
            Optional<String> path, Optional<String> side, Optional<Integer> startLine, Optional<Integer> endLine, Optional<String> code, boolean truncated,
            int revision, long version, Optional<String> draft, List<CompanionHomeContract.Message> messages, boolean replying)
    {
        public Finding
        {
            messages = ImmutableList.copyOf(messages);
        }
    }

    public record Conversations(int version, long generatedAt, List<Conversation> conversations, boolean truncated)
    {
        public Conversations
        {
            conversations = ImmutableList.copyOf(conversations);
        }
    }

    public record Conversation(String id, String title, long updatedAt, long expiresAt, @JsonProperty("runningReplyID") Optional<String> runningReplyId) {}

    public record Messages(int version, long generatedAt, Conversation conversation, List<Message> messages, boolean truncated)
    {
        public Messages
        {
            messages = ImmutableList.copyOf(messages);
        }
    }

    public record Message(String id, String kind, String text, long at, boolean truncated, Optional<Navigation> navigation, List<Reference> references,
            Optional<Proposal> proposal, Optional<Result> result, Optional<Report> report)
    {
        public Message
        {
            references = ImmutableList.copyOf(references);
        }
    }

    public record Navigation(@JsonProperty("requestID") String requestId, @JsonProperty("grantID") String grantId, @JsonProperty("phoneID") String phoneId,
            @JsonProperty("macID") String macId, String accountScope, NavigationTarget target) {}

    public record NavigationTarget(String kind, Optional<String> page, @JsonProperty("workspaceID") Optional<String> workspaceId, Optional<String> section,
            @JsonProperty("taskID") Optional<String> taskId, @JsonProperty("hostingAccountID") Optional<Long> hostingAccountId,
            @JsonProperty("hostingRepositoryID") Optional<Long> hostingRepositoryId, Optional<Integer> number) {}

    public record WorkItems(int version, long generatedAt, @JsonProperty("workspaceID") String workspaceId, List<WorkItem> workItems, boolean truncated)
    {
        public WorkItems
        {
            workItems = ImmutableList.copyOf(workItems);
        }
    }

    /**
     * A work item row.
     *
     * @param source github, gitlab, jira or local; ref, author, labels and comments are what its stored issue or cached ticket says
     * @param pullRequests the linked pull requests, from any repository, and how many of them merged
     * @param repositories how many repositories those pull requests are in
     * @param closeStage where its close rule stands (WAITING, READY, CLOSED or FAILED); none without a rule or after Not now
     */
    public record WorkItem(String id, String title, String kind, String state, String priority, long revision, long updatedAt,
            @JsonProperty("taskIDs") List<String> taskIds, boolean truncated, String source, Optional<String> ref, Optional<String> author, List<String> labels,
            Optional<Integer> comments, int pullRequests, int pullRequestsMerged, int repositories, Optional<String> closeStage)
    {
        public WorkItem
        {
            taskIds = ImmutableList.copyOf(taskIds);
            labels = ImmutableList.copyOf(labels);
        }
    }

    /**
     * New work a phone is drafting with this Mac's model.
     *
     * @param state drafting while the model answers, then ready, failed or created
     * @param messages the newest turns, the person's and the model's
     * @param workItemID the work item the draft became, once created
     */
    public record WorkDraft(int version, long generatedAt, @JsonProperty("conversationID") String conversationId, String state, List<DraftMessage> messages,
            Optional<DraftView> draft, Optional<String> error, @JsonProperty("workspaceID") Optional<String> workspaceId,
            @JsonProperty("workItemID") Optional<String> workItemId)
    {
        public WorkDraft
        {
            messages = ImmutableList.copyOf(messages);
        }
    }

    /**
     * One turn of a draft's conversation.
     *
     * @param role user or agent
     */
    public record DraftMessage(String role, String text) {}

    /**
     * @param destination LOCAL, ISSUE or JIRA
     * @param repositories the person's repositories the work touches, the main one first
     */
    public record DraftView(String title, String description, String destination, List<String> repositories)
    {
        public DraftView
        {
            repositories = ImmutableList.copyOf(repositories);
        }
    }

    /** The Jira sites this Mac is signed in to, for a new ticket. */
    public record JiraSites(int version, long generatedAt, List<JiraSite> sites)
    {
        public JiraSites
        {
            sites = ImmutableList.copyOf(sites);
        }
    }

    public record JiraSite(@JsonProperty("connectionID") String connectionId, @JsonProperty("cloudID") String cloudId, String name) {}

    /** The work types a Jira project takes for a new ticket. */
    public record JiraTypes(int version, long generatedAt, @JsonProperty("connectionID") String connectionId, @JsonProperty("cloudID") String cloudId,
            String project, List<JiraType> types)
    {
        public JiraTypes
        {
            types = ImmutableList.copyOf(types);
        }
    }

    public record JiraType(String id, String name) {}

    /** What a work item could link, for the phone's Link sheet. */
    public record LinkCandidates(int version, long generatedAt, String search, List<CompanionWorkItemContract.Link> candidates, boolean truncated)
    {
        public LinkCandidates
        {
            candidates = ImmutableList.copyOf(candidates);
        }
    }

    public record TaskResults(int version, long generatedAt, @JsonProperty("workspaceID") String workspaceId, List<TaskResult> results, boolean truncated)
    {
        public TaskResults
        {
            results = ImmutableList.copyOf(results);
        }
    }

    public record TaskResult(@JsonProperty("taskID") String taskId, String title, String state, @JsonProperty("turnID") Optional<String> turnId,
            Optional<String> text, long updatedAt, long expiresAt, Optional<Long> cardExpiresAt, Optional<Boolean> readyForDelivery, boolean truncated) {}

    /**
     * A page of the open tasks the Mac's snapshot leaves out, newest first.
     *
     * @param search words a task's title or repository has, matched across every open task before paging
     * @param total how many tasks match, on every page
     */
    public record OpenTasks(int version, long generatedAt, int page, int pageSize, Optional<String> search, List<OpenTask> tasks, int total, boolean hasNext,
            boolean truncated)
    {
        public OpenTasks
        {
            tasks = ImmutableList.copyOf(tasks);
        }
    }

    /**
     * GitHub repositories a phone may add to this computer, as the desktop's Add repository finds them.
     *
     * @param search the words searched for; empty lists the account's recently pushed repositories
     */
    public record RepositorySearch(int version, long generatedAt, String search, List<FoundRepository> repositories, boolean truncated)
    {
        public RepositorySearch
        {
            repositories = ImmutableList.copyOf(repositories);
        }
    }

    /**
     * A repository a search found.
     *
     * @param visibility as GitHub says: public, private or internal
     * @param yours whether the signed-in GitHub account owns it; another owner may have rules about copying its code
     * @param workspaceId the workspace it already has on this computer
     */
    public record FoundRepository(@JsonProperty("repositoryID") long repositoryId, String fullName, String owner, Optional<String> description, String visibility,
            boolean yours, @JsonProperty("workspaceID") Optional<String> workspaceId, Optional<Long> pushedAt) {}

    /**
     * What adding one repository does, read again from GitHub when the person picks it.
     *
     * @param visibility of the repository the host works on, as GitHub says now: public, private or internal
     * @param fork the fork the host pushes to, for a public repository the account doesn't own
     * @param forkRequired whether adding the repository creates that fork on GitHub
     * @param workspaceId the workspace it already has on this computer
     */
    public record RepositoryPreview(int version, long generatedAt, @JsonProperty("repositoryID") long repositoryId, String fullName, String owner, String visibility,
            boolean yours, Optional<String> fork, boolean forkRequired, @JsonProperty("workspaceID") Optional<String> workspaceId) {}

    /** This computer's repositories, as a task host's page lists them. */
    public record Repositories(int version, long generatedAt, List<HostRepository> repositories, boolean truncated)
    {
        public Repositories
        {
            repositories = ImmutableList.copyOf(repositories);
        }
    }

    /**
     * One repository on this computer.
     *
     * @param visibility as GitHub said within the hour; unknown when GitHub couldn't be read
     * @param tasks every task of the repository here
     * @param running the tasks with a turn running now
     */
    public record HostRepository(@JsonProperty("workspaceID") String workspaceId, String fullName, String owner, boolean yours, String visibility, int tasks,
            int running) {}

    /**
     * An open task as its row shows it.
     *
     * @param line what it last did, such as "Stopped after 2 of 3 steps" or "Draft PR owner/repo#58"
     * @param at when it last did something, which the row shows as its age
     */
    public record OpenTask(@JsonProperty("workspaceID") String workspaceId, @JsonProperty("taskID") String taskId, String title, String repository, String agent,
            String line, long at) {}

    /** Pull requests a Cloud host found on GitHub.com with its own sign-in, as a phone's list asks; {@code viewer} is that sign-in's login. */
    public record PullRequestSearch(int version, long generatedAt, String viewer, List<FoundPullRequest> pullRequests, Optional<String> next, boolean truncated)
    {
        public PullRequestSearch
        {
            pullRequests = ImmutableList.copyOf(pullRequests);
        }
    }

    /**
     * A pull request row as the phone's own GitHub search reads it.
     *
     * @param state open, closed or merged
     * @param checks passing, failing or pending
     */
    public record FoundPullRequest(String repository, int number, String title, String author, String state, boolean draft, long updatedAt, Optional<Long> endedAt,
            String headSha, List<String> requestedReviewers, boolean viewerRequested, Optional<String> reviewRequester, Optional<String> checks,
            Optional<CheckCounts> checkCounts, Optional<Integer> comments, List<String> labels, Optional<String> reviewDecision) {}

    public record CheckCounts(int passed, int failed, int pending) {}

    /** Issues a Cloud host found on GitHub.com, as a phone's list asks. */
    public record IssueSearch(int version, long generatedAt, List<FoundIssue> issues, Optional<String> next, boolean truncated)
    {
        public IssueSearch
        {
            issues = ImmutableList.copyOf(issues);
        }
    }

    public record FoundIssue(String repository, int number, String title, String author, boolean closed, long updatedAt, List<String> labels,
            Optional<Integer> comments, Optional<Integer> linkedPullRequests) {}

    /** An issue's page, read by a Cloud host: its latest comments, oldest first, and the pull requests that close it. */
    public record Issue(int version, long generatedAt, String repository, int number, FoundIssue issue, String body, Optional<String> url,
            List<IssueComment> comments, List<String> assignees, Optional<String> milestone, List<IssueLink> linked, boolean truncated) {}

    public record IssueComment(String author, Optional<Long> at, String body) {}

    public record IssueLink(int number, String title, boolean closed) {}

    /** A pull request's commits, oldest first, read by a Cloud host: GitHub lists at most 250. */
    public record PullRequestCommits(int version, long generatedAt, String repository, int number, List<Commit> commits, boolean truncated)
    {
        public PullRequestCommits
        {
            commits = ImmutableList.copyOf(commits);
        }
    }

    /** A commit by the first line of its message. */
    public record Commit(String sha, String title, String author, Optional<Long> at) {}

    /** A check's job on a pull request, read by a Cloud host: its steps and the end of its log. */
    public record CheckJob(int version, long generatedAt, String repository, int number, long job, List<JobStep> steps, String log, boolean truncated)
    {
        public CheckJob
        {
            steps = ImmutableList.copyOf(steps);
        }
    }

    public record JobStep(String name, String status, Optional<String> conclusion, Optional<Long> startedAt, Optional<Long> completedAt) {}

    /** The lines a link to code names, at most 4, read by a Cloud host; empty when the file has no such lines. */
    public record CodeLines(int version, long generatedAt, String repository, String path, String ref, int first, List<String> lines, boolean truncated)
    {
        public CodeLines
        {
            lines = ImmutableList.copyOf(lines);
        }
    }

    /** A page of a task host's pull requests, from its own pull request data. */
    public record PullRequests(int version, long generatedAt, @JsonProperty("workspaceID") String workspaceId, @JsonProperty("hostingAccountID") long hostingAccountId,
            @JsonProperty("hostingRepositoryID") long hostingRepositoryId, String provider, String serverHost, Optional<Long> lastMetadataSyncAt, int page, int pageSize,
            List<PullRequest> pullRequests, boolean hasNext, boolean truncated)
    {
        public PullRequests
        {
            pullRequests = ImmutableList.copyOf(pullRequests);
        }
    }

    /**
     * One row of a pull request list, as the phone's own reads write it.
     *
     * @param id the number, which the phone's own reads use as a row's ID too
     * @param expiresAt when an ended pull request leaves the list
     * @param ciStatus the checks' summary as the list shows it, such as "Checks passing"
     */
    public record PullRequest(long id, int number, String repository, String title, String author, String state, boolean draft, long updatedAt,
            Optional<Long> expiresAt, String origin, List<String> requestedReviewers, Optional<String> ciStatus, Optional<String> expectedHead, boolean truncated,
            Optional<Integer> comments, List<String> labels, Optional<String> reviewDecision)
    {
        public PullRequest
        {
            requestedReviewers = ImmutableList.copyOf(requestedReviewers);
            labels = ImmutableList.copyOf(labels);
        }
    }

    /**
     * A pull request's page, with the task that opened it.
     *
     * @param id the number, as in {@link PullRequest}
     */
    public record PullRequestDetail(int version, long generatedAt, @JsonProperty("workspaceID") String workspaceId, @JsonProperty("hostingAccountID") long hostingAccountId,
            @JsonProperty("hostingRepositoryID") long hostingRepositoryId, String provider, String serverHost, long id, int number, String title, String author, String state,
            boolean draft, String body, Optional<String> expectedHead, List<String> requestedReviewers, boolean requestedReviewersComplete, Optional<Boolean> viewerCanWrite,
            long validatedAt, long permissionsValidatedAt, long checksValidatedAt, List<Check> checks, boolean checksComplete, boolean stale, boolean truncated,
            Optional<String> headRef, Optional<String> baseRef, Optional<PullRequestTaskLink> linkedTask, boolean linksComplete, Optional<Long> cardExpiresAt,
            PullRequestFacts facts)
    {
        public PullRequestDetail
        {
            requestedReviewers = ImmutableList.copyOf(requestedReviewers);
            checks = ImmutableList.copyOf(checks);
        }
    }

    public record Check(Optional<Long> id, String name, Optional<String> status, Optional<String> conclusion, Optional<Long> startedAt, Optional<Long> completedAt) {}

    /**
     * The task that opened a pull request.
     *
     * @param computerId the Mac the task runs on, when it isn't the one answering
     */
    public record PullRequestTaskLink(@JsonProperty("workspaceID") String workspaceId, @JsonProperty("hostingAccountID") long hostingAccountId,
            @JsonProperty("hostingRepositoryID") long hostingRepositoryId, int number, @JsonProperty("taskID") String taskId, String title, String state,
            @JsonProperty("computerID") Optional<String> computerId) {}

    /**
     * What the phone's Details tab and merge button read.
     *
     * @param merge {@code now}, or {@code queue} when the base branch has a merge queue
     * @param mergeState GitHub's merge state, such as {@code blocked}
     */
    public record PullRequestFacts(Optional<Integer> additions, Optional<Integer> deletions, Optional<Integer> approvals, List<String> labels, Optional<String> url,
            String merge, boolean mergePending, Optional<String> mergeState, List<String> assignees, Optional<String> milestone)
    {
        public PullRequestFacts
        {
            labels = ImmutableList.copyOf(labels);
            assignees = ImmutableList.copyOf(assignees);
        }
    }

    /** A page of a pull request's conversation; the first page also carries every line comment's thread, for the files' diffs. */
    public record PullRequestDiscussion(int version, long generatedAt, @JsonProperty("workspaceID") String workspaceId, @JsonProperty("hostingAccountID") long hostingAccountId,
            @JsonProperty("hostingRepositoryID") long hostingRepositoryId, int number, String expectedHead, long validatedAt, boolean stale, int page, int pageSize,
            List<DiscussionEvent> events, boolean hasNext, boolean truncated, Optional<List<DiscussionThread>> threads)
    {
        public PullRequestDiscussion
        {
            events = ImmutableList.copyOf(events);
            threads = threads.map(ImmutableList::copyOf);
        }
    }

    /**
     * One event of a pull request's conversation, named as the phone's own reads name it.
     *
     * @param event such as {@code commented}, {@code approved} or {@code review_comment}
     * @param review a review's own ID, which its line comments would carry too
     */
    public record DiscussionEvent(long id, String event, Optional<String> actor, Optional<Long> at, String body, Optional<DiscussionThread> thread, boolean truncated,
            Optional<String> subject, Optional<String> review, Optional<Boolean> bot, Optional<String> url) {}

    public record DiscussionThread(String path, Optional<Integer> line, Optional<String> side, boolean resolved, boolean outdated, List<DiscussionComment> comments,
            boolean truncated, Optional<String> hunk, Optional<Integer> originalLine, Optional<Integer> originalStartLine)
    {
        public DiscussionThread
        {
            comments = ImmutableList.copyOf(comments);
        }
    }

    public record DiscussionComment(Optional<Long> id, String actor, Optional<Long> at, String body, boolean truncated, Optional<Boolean> bot) {}

    /** A page of the files a pull request changes at the head the phone shows. */
    public record PullRequestFiles(int version, long generatedAt, @JsonProperty("workspaceID") String workspaceId, @JsonProperty("hostingAccountID") long hostingAccountId,
            @JsonProperty("hostingRepositoryID") long hostingRepositoryId, int number, String expectedHead, long validatedAt, boolean stale, int page, int pageSize,
            List<ChangedFile> files, boolean hasNext, boolean truncated)
    {
        public PullRequestFiles
        {
            files = ImmutableList.copyOf(files);
        }
    }

    public record ChangedFile(String path, String status, int additions, int deletions, boolean patchAvailable) {}

    /** One changed file's diff at the head the phone shows, or why there is none. */
    public record PullRequestPatch(int version, long generatedAt, @JsonProperty("workspaceID") String workspaceId, @JsonProperty("hostingAccountID") long hostingAccountId,
            @JsonProperty("hostingRepositoryID") long hostingRepositoryId, int number, String expectedHead, long validatedAt, boolean stale, String path,
            Optional<String> patch, Optional<String> unavailableReason, boolean truncated) {}
}
