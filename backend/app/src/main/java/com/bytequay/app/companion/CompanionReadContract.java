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

import com.bytequay.app.companion.CompanionAssistantContract.Proposal;
import com.bytequay.app.companion.CompanionAssistantContract.Reference;
import com.bytequay.app.companion.CompanionAssistantContract.Report;
import com.bytequay.app.companion.CompanionAssistantContract.Result;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.google.common.collect.ImmutableList;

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

    /** The hosting login lets the phone match its own sign-in for that account without receiving the Mac's credentials. */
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

    public record PullRequests(int version, long generatedAt, @JsonProperty("workspaceID") String workspaceId,
            @JsonProperty("hostingAccountID") long hostingAccountId, @JsonProperty("hostingRepositoryID") long hostingRepositoryId,
            String provider, String serverHost, Optional<Long> lastMetadataSyncAt, int page, int pageSize, List<PullRequest> pullRequests, boolean hasNext,
            boolean truncated)
    {
        public PullRequests
        {
            pullRequests = ImmutableList.copyOf(pullRequests);
        }
    }

    public record PullRequest(long id, int number, String repository, String title, String author, String state, boolean draft, long updatedAt,
            Optional<Long> expiresAt, String origin,
            List<String> requestedReviewers, Optional<String> reviewRequester, Optional<String> ciStatus, Optional<String> expectedHead, boolean truncated)
    {
        public PullRequest
        {
            requestedReviewers = ImmutableList.copyOf(requestedReviewers);
        }
    }

    public record PullRequestDetail(int version, long generatedAt, @JsonProperty("workspaceID") String workspaceId,
            @JsonProperty("hostingAccountID") long hostingAccountId, @JsonProperty("hostingRepositoryID") long hostingRepositoryId,
            String provider, String serverHost, Optional<Long> id, int number, String title, String author, String state, boolean draft,
            String body, Optional<String> expectedHead, List<String> requestedReviewers, boolean requestedReviewersComplete,
            Optional<Boolean> viewerCanWrite, long validatedAt, Optional<Long> permissionsValidatedAt, Optional<Long> checksValidatedAt,
            List<Check> checks, boolean checksComplete, Optional<String> headRef, Optional<String> baseRef,
            Optional<PullRequestTaskLink> linkedTask, Optional<PullRequestReviewLink> privateReview, boolean linksComplete, boolean stale, boolean truncated,
            Optional<Long> cardExpiresAt)
    {
        public PullRequestDetail
        {
            requestedReviewers = ImmutableList.copyOf(requestedReviewers);
            checks = ImmutableList.copyOf(checks);
        }
    }

    public record PullRequestTaskLink(@JsonProperty("workspaceID") String workspaceId, @JsonProperty("hostingAccountID") long hostingAccountId,
            @JsonProperty("hostingRepositoryID") long hostingRepositoryId, int number, @JsonProperty("taskID") String taskId, String title, String state) {}

    public record PullRequestReviewLink(@JsonProperty("workspaceID") String workspaceId, @JsonProperty("hostingAccountID") long hostingAccountId,
            @JsonProperty("hostingRepositoryID") long hostingRepositoryId, int number, @JsonProperty("reviewID") String reviewId,
            @JsonProperty("taskID") String taskId, String state, Optional<String> observedHead, long updatedAt) {}

    public record Check(Optional<Long> id, String name, Optional<String> status, Optional<String> conclusion, Optional<Long> startedAt, Optional<Long> completedAt) {}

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

    public record WorkItem(String id, String title, String kind, String state, String priority, long revision, long updatedAt,
            @JsonProperty("taskIDs") List<String> taskIds, boolean truncated)
    {
        public WorkItem
        {
            taskIds = ImmutableList.copyOf(taskIds);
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
}
