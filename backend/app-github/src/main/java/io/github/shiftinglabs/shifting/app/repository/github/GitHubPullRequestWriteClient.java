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
package io.github.shiftinglabs.shifting.app.repository.github;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.cfg.CoercionAction;
import com.fasterxml.jackson.databind.cfg.CoercionInputShape;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.type.LogicalType;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubApiSupport.GraphQlError;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubApiSupport.GraphQlResponse;
import io.github.shiftinglabs.shifting.core.domain.CreatedPullRequest;
import io.github.shiftinglabs.shifting.core.domain.InlineReviewComment;
import io.github.shiftinglabs.shifting.core.domain.MergeResult;
import io.github.shiftinglabs.shifting.core.domain.PrReviewState;
import io.github.shiftinglabs.shifting.core.domain.PrTimelineComment;
import io.github.shiftinglabs.shifting.core.domain.PrTimelineEvent;
import io.github.shiftinglabs.shifting.core.domain.PullRequestRef;
import io.github.shiftinglabs.shifting.core.domain.RepoRef;
import io.github.shiftinglabs.shifting.core.hosting.IssueMetadata;
import io.github.shiftinglabs.shifting.core.hosting.WriteAuthorization;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import static com.google.common.base.Preconditions.checkArgument;
import static io.github.shiftinglabs.shifting.app.repository.github.GitHubApiSupport.authorization;
import static io.github.shiftinglabs.shifting.app.repository.github.GitHubApiSupport.graphql;
import static io.github.shiftinglabs.shifting.app.repository.github.GitHubApiSupport.issueTypeName;
import static io.github.shiftinglabs.shifting.app.repository.github.GitHubApiSupport.nonBlank;
import static io.github.shiftinglabs.shifting.app.repository.github.GitHubApiSupport.requireBody;
import static io.github.shiftinglabs.shifting.app.repository.github.GitHubApiSupport.requirePat;
import static io.github.shiftinglabs.shifting.app.repository.github.GitHubApiSupport.send;
import static io.github.shiftinglabs.shifting.app.repository.github.GitHubApiSupport.strictJson;
import static io.github.shiftinglabs.shifting.app.repository.github.GitHubApiSupport.translating;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkText;
import static java.util.Objects.requireNonNull;

@Component
public class GitHubPullRequestWriteClient
{
    private static final String ISSUE_TYPES_API_VERSION = "2026-03-10";
    // A call is confirmed only by what GitHub answered: only an Optional field may be missing or null, and a mistyped scalar fails.
    private static final ObjectMapper STRICT_JSON = strictJson()
            .withCoercionConfig(LogicalType.Integer, config -> config.setCoercion(CoercionInputShape.String, CoercionAction.Fail))
            .build();

    private final RestClient gitHubRestClient;
    private final RestClient graphQlRestClient;

    public GitHubPullRequestWriteClient(RestClient gitHubRestClient, @Qualifier("gitHubGraphQLRestClient") RestClient graphQlRestClient)
    {
        // The authority interceptor is last, after the existing GitHub rate-limit capacity wait.
        this.gitHubRestClient = requireNonNull(gitHubRestClient, "gitHubRestClient is null").mutate().requestInterceptor(GitHubApiSupport.authorizeWrites()).build();
        this.graphQlRestClient = requireNonNull(graphQlRestClient, "graphQlRestClient is null").mutate().requestInterceptor(GitHubApiSupport.authorizeWrites()).build();
    }

    public PrTimelineEvent createIssueComment(String pat, PullRequestRef pr, String body)
    {
        return translating(() -> {
            GitHubIssueComment posted = requireBody(send(gitHubRestClient, HttpMethod.POST, pat, ImmutableMap.of("body", body),
                    "/repos/{owner}/{repo}/issues/{number}/comments", pr.owner(), pr.repo(), pr.number())
                    .body(GitHubIssueComment.class), "Empty response from GitHub when posting issue comment");
            return GitHubDiscussionReader.toCommentedTimelineEvent(posted);
        });
    }

    public boolean togglePullRequestReaction(String pat, PullRequestRef pr, String content, Boolean viewerHasReacted)
    {
        return setReaction(pat, "/repos/{owner}/{repo}/issues/{number}/reactions", content, viewerHasReacted, pr.owner(), pr.repo(), pr.number());
    }

    public boolean toggleIssueCommentReaction(String pat, PullRequestRef pr, long commentId, String content, Boolean viewerHasReacted)
    {
        return setReaction(pat, "/repos/{owner}/{repo}/issues/comments/{commentId}/reactions", content, viewerHasReacted, pr.owner(), pr.repo(), commentId);
    }

    public boolean toggleReviewCommentReaction(String pat, PullRequestRef pr, long commentId, String content, Boolean viewerHasReacted)
    {
        return setReaction(pat, "/repos/{owner}/{repo}/pulls/comments/{commentId}/reactions", content, viewerHasReacted, pr.owner(), pr.repo(), commentId);
    }

    private boolean setReaction(String pat, String uri, String content, Boolean viewerHasReacted, Object... uriVariables)
    {
        ResponseEntity<GitHubReaction> response = addReaction(pat, uri, content, uriVariables);
        if (response.getStatusCode() != HttpStatus.OK && response.getStatusCode() != HttpStatus.CREATED) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Unexpected response from GitHub when setting reaction");
        }
        boolean alreadyReacted = response.getStatusCode() == HttpStatus.OK;
        boolean remove = Boolean.FALSE.equals(viewerHasReacted)
                || (viewerHasReacted == null && alreadyReacted);
        if (remove) {
            GitHubReaction reaction = requireBody(response.getBody(), "Empty response from GitHub when setting reaction");
            deleteReaction(pat, uri, reaction.id(), uriVariables);
            return false;
        }
        return true;
    }

    private ResponseEntity<GitHubReaction> addReaction(String pat, String uri, String content, Object... uriVariables)
    {
        return translating(() -> send(gitHubRestClient, HttpMethod.POST, pat, ImmutableMap.of("content", content), uri, uriVariables)
                .toEntity(GitHubReaction.class));
    }

    private void deleteReaction(String pat, String uri, long reactionId, Object... uriVariables)
    {
        translating(() -> gitHubRestClient.delete()
                .uri(uri + "/" + reactionId, uriVariables)
                .header("Authorization", authorization(pat))
                .retrieve()
                .toBodilessEntity());
    }

    public void closePullRequest(String pat, PullRequestRef pr)
    {
        translating(() -> send(gitHubRestClient, HttpMethod.PATCH, pat, ImmutableMap.of("state", "closed"),
                "/repos/{owner}/{repo}/pulls/{number}", pr.owner(), pr.repo(), pr.number())
                .toBodilessEntity());
    }

    public void closePullRequest(String pat, PullRequestRef pr, WriteAuthorization authorization)
    {
        translating(() -> send(gitHubRestClient, HttpMethod.PATCH, pat, ImmutableMap.of("state", "closed"), authorization,
                "/repos/{owner}/{repo}/pulls/{number}", pr.owner(), pr.repo(), pr.number()).toBodilessEntity());
    }

    public void reopenPullRequest(String pat, PullRequestRef pr)
    {
        translating(() -> send(gitHubRestClient, HttpMethod.PATCH, pat, ImmutableMap.of("state", "open"),
                "/repos/{owner}/{repo}/pulls/{number}", pr.owner(), pr.repo(), pr.number())
                .toBodilessEntity());
    }

    public void updatePullRequestTitle(String pat, PullRequestRef pr, String title)
    {
        translating(() -> send(gitHubRestClient, HttpMethod.PATCH, pat, ImmutableMap.of("title", requireNonNull(title, "title is null")),
                "/repos/{owner}/{repo}/pulls/{number}", pr.owner(), pr.repo(), pr.number())
                .toBodilessEntity());
    }

    public void updatePullRequestDescription(String pat, PullRequestRef pr, String description)
    {
        translating(() -> send(gitHubRestClient, HttpMethod.PATCH, pat, ImmutableMap.of("body", requireNonNull(description, "description is null")),
                "/repos/{owner}/{repo}/pulls/{number}", pr.owner(), pr.repo(), pr.number())
                .toBodilessEntity());
    }

    public void closeIssue(String pat, PullRequestRef issue)
    {
        updateIssue(pat, issue, ImmutableMap.of("state", "closed"));
    }

    /** Closes an issue for a reason, {@code completed} or {@code not_planned}, or reopens it when there is none. */
    public void setIssueState(String pat, PullRequestRef issue, Optional<String> closeReason)
    {
        closeReason.ifPresent(reason -> checkArgument(reason.equals("completed") || reason.equals("not_planned"), "Unknown close reason"));
        updateIssue(pat, issue, closeReason.<Map<String, Object>>map(reason -> ImmutableMap.of("state", "closed", "state_reason", reason))
                .orElseGet(() -> ImmutableMap.of("state", "open")));
    }

    public String updateIssueType(String pat, PullRequestRef issue, String type)
    {
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("type", type);
        return issueTypeName(updateIssue(pat, issue, request).type()).orElse(null);
    }

    public IssueMetadata updateIssueMetadata(String pat, PullRequestRef issue, Optional<List<String>> assignees, Optional<List<String>> labels)
    {
        checkArgument(assignees.isPresent() || labels.isPresent(), "assignees or labels must be provided");
        Map<String, Object> request = new LinkedHashMap<>();
        assignees.ifPresent(values -> request.put("assignees", ImmutableList.copyOf(values)));
        labels.ifPresent(values -> request.put("labels", ImmutableList.copyOf(values)));
        UpdatedIssue updated = updateIssue(pat, issue, request);
        return new IssueMetadata(
                Optional.ofNullable(updated.assignees()).orElse(ImmutableList.of()).stream()
                        .map(GitHubUser::login)
                        .filter(login -> login != null && !login.isBlank())
                        .collect(ImmutableList.toImmutableList()),
                Optional.ofNullable(updated.labels()).orElse(ImmutableList.of()).stream()
                        .map(UpdatedLabel::name)
                        .filter(name -> name != null && !name.isBlank())
                        .collect(ImmutableList.toImmutableList()),
                updated.updatedAt());
    }

    private UpdatedIssue updateIssue(String pat, PullRequestRef issue, Map<String, Object> request)
    {
        return translating(() -> {
            UpdatedIssue updated = requireBody(gitHubRestClient.patch()
                    .uri("/repos/{owner}/{repo}/issues/{number}", issue.owner(), issue.repo(), issue.number())
                    .header("Authorization", authorization(pat))
                    .headers(headers -> headers.set("X-GitHub-Api-Version", ISSUE_TYPES_API_VERSION))
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(request)
                    .retrieve()
                    .body(UpdatedIssue.class), "Empty response from GitHub when updating issue");
            return updated;
        });
    }

    public void updateReviewerRequest(String pat, PullRequestRef pullRequest, String login, boolean requested)
    {
        checkText(login, "reviewer login");
        // owner/slug names a team; GitHub requires the reviewers field even when removing only a team.
        int slash = login.indexOf('/');
        Map<String, Object> request = ImmutableMap.of(
                "reviewers", slash < 0 ? ImmutableList.of(login) : ImmutableList.of(),
                "team_reviewers", slash < 0 ? ImmutableList.of() : ImmutableList.of(login.substring(slash + 1)));
        translating(() -> send(gitHubRestClient, requested ? HttpMethod.POST : HttpMethod.DELETE, pat, request,
                "/repos/{owner}/{repo}/pulls/{number}/requested_reviewers",
                        pullRequest.owner(), pullRequest.repo(), pullRequest.number())
                .toBodilessEntity());
    }

    public PrReviewState submitReview(String pat, PullRequestRef pr, String event, String body, List<InlineReviewComment> comments, String commitId)
    {
        return translating(() -> {
            Map<String, Object> request = reviewRequest(comments == null ? ImmutableList.of() : comments, commitId);
            request.put("event", event);
            if (body != null && !body.isBlank()) {
                request.put("body", body);
            }
            return requireBody(send(gitHubRestClient, HttpMethod.POST, pat, request,
                    "/repos/{owner}/{repo}/pulls/{number}/reviews", pr.owner(), pr.repo(), pr.number())
                    .body(GitHubReview.class), "Empty response from GitHub when submitting review").toReviewState();
        });
    }

    /** Replies belong to existing threads, so attach them to one pending review before publishing it. */
    public PrReviewState submitReviewWithReplies(String pat, PullRequestRef pr, String event, String body, List<InlineReviewComment> comments, Map<Long, String> replyThreads,
            String commitId)
    {
        return translating(() -> {
            Map<String, Object> request = reviewRequest(comments.stream().filter(comment -> comment.replyToCommentId().isEmpty()).toList(), commitId);
            PendingReview pending = requireBody(send(gitHubRestClient, HttpMethod.POST, pat, request,
                    "/repos/{owner}/{repo}/pulls/{number}/reviews", pr.owner(), pr.repo(), pr.number())
                    .body(PendingReview.class), "Empty response from GitHub when preparing review");
            if (pending.id() == null || pending.nodeId() == null || !"PENDING".equals(pending.state())) {
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Could not identify the pending review; check the pull request on GitHub before retrying");
            }
            try {
                for (InlineReviewComment comment : comments) {
                    if (comment.replyToCommentId().isEmpty()) {
                        continue;
                    }
                    String mutation = """
                            mutation($review:ID!,$thread:ID!,$body:String!){
                              addPullRequestReviewThreadReply(input:{pullRequestReviewId:$review,pullRequestReviewThreadId:$thread,body:$body}){comment{id}}
                            }
                            """;
                    String unconfirmed = "GitHub did not confirm the pending reply";
                    JsonNode data = graphqlData(pat, mutation, ImmutableMap.of(
                            "review", pending.nodeId(), "thread", replyThreads.get(comment.replyToCommentId().getAsLong()), "body", comment.body()),
                            HttpStatus.BAD_GATEWAY, unconfirmed);
                    if (read(data, ReplyData.class, unconfirmed).addPullRequestReviewThreadReply().comment().id().isEmpty()) {
                        throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, unconfirmed);
                    }
                }
                return requireBody(send(gitHubRestClient, HttpMethod.POST, pat, ImmutableMap.of("event", event, "body", body),
                        "/repos/{owner}/{repo}/pulls/{number}/reviews/{reviewId}/events", pr.owner(), pr.repo(), pr.number(), pending.id())
                        .body(GitHubReview.class), "Empty response from GitHub when submitting review").toReviewState();
            }
            catch (RuntimeException failure) {
                // An uncertain submit may already be public; never retry or delete it automatically.
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,
                        "Review submission was not confirmed. Check the pending or submitted review on GitHub before retrying.", failure);
            }
        });
    }

    private record PendingReview(Long id, @JsonProperty("node_id") String nodeId, String state) {}

    public PrTimelineEvent createReviewComment(String pat, PullRequestRef pr, InlineReviewComment comment)
    {
        return translating(() -> {
            Map<String, Object> request = toReviewCommentRequest(comment);
            request.put("commit_id", comment.commitId());
            GitHubReviewComment posted = requireBody(send(gitHubRestClient, HttpMethod.POST, pat, request,
                    "/repos/{owner}/{repo}/pulls/{number}/comments", pr.owner(), pr.repo(), pr.number())
                    .body(GitHubReviewComment.class), "Empty response from GitHub when posting review comment");
            return GitHubDiscussionReader.toReviewThreadEvent(posted);
        });
    }

    public PrReviewState approve(String pat, PullRequestRef pr, String commitId, WriteAuthorization authorization)
    {
        checkText(commitId, "review commit");
        return translating(() -> {
            GitHubReview response = requireBody(send(gitHubRestClient, HttpMethod.POST, pat,
                    ImmutableMap.of("commit_id", commitId, "event", "APPROVE", "body", ""), authorization,
                    "/repos/{owner}/{repo}/pulls/{number}/reviews", pr.owner(), pr.repo(), pr.number()).body(GitHubReview.class), "Empty review response from GitHub");
            return response.toReviewState();
        });
    }

    private static Map<String, Object> reviewRequest(List<InlineReviewComment> comments, String commitId)
    {
        checkText(commitId, "review commit");
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("commit_id", commitId);
        if (!comments.isEmpty()) {
            request.put("comments", comments.stream().map(GitHubPullRequestWriteClient::toReviewCommentRequest).toList());
        }
        return request;
    }

    private static Map<String, Object> toReviewCommentRequest(InlineReviewComment comment)
    {
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("path", comment.path());
        request.put("body", comment.body());
        request.put("line", comment.line());
        request.put("side", comment.side());
        if (comment.startLine() != null) {
            request.put("start_line", comment.startLine());
            request.put("start_side", comment.startSide());
        }
        return request;
    }

    public PrTimelineComment replyToReviewComment(String pat, PullRequestRef pr, long commentId, String body)
    {
        return translating(() -> GitHubDiscussionReader.toReplyComment(requireBody(send(gitHubRestClient, HttpMethod.POST, pat, ImmutableMap.of("body", body),
                "/repos/{owner}/{repo}/pulls/{number}/comments/{commentId}/replies", pr.owner(), pr.repo(), pr.number(), commentId)
                .body(GitHubReviewComment.class), "Empty response from GitHub when replying to a review comment")));
    }

    public void updateIssueComment(String pat, PullRequestRef pr, long commentId, String body)
    {
        translating(() -> send(gitHubRestClient, HttpMethod.PATCH, pat, ImmutableMap.of("body", body),
                "/repos/{owner}/{repo}/issues/comments/{commentId}", pr.owner(), pr.repo(), commentId)
                .toBodilessEntity());
    }

    public void updateReviewComment(String pat, PullRequestRef pr, long commentId, String body)
    {
        translating(() -> send(gitHubRestClient, HttpMethod.PATCH, pat, ImmutableMap.of("body", body),
                "/repos/{owner}/{repo}/pulls/comments/{commentId}", pr.owner(), pr.repo(), commentId)
                .toBodilessEntity());
    }

    public void updateReviewBody(String pat, PullRequestRef pr, long reviewId, String body)
    {
        translating(() -> send(gitHubRestClient, HttpMethod.PUT, pat, ImmutableMap.of("body", body),
                "/repos/{owner}/{repo}/pulls/{number}/reviews/{reviewId}", pr.owner(), pr.repo(), pr.number(), reviewId)
                .toBodilessEntity());
    }

    public void setReviewThreadResolved(String pat, String threadId, boolean resolved)
    {
        String mutation = resolved
                ? "mutation($threadId:ID!){resolveReviewThread(input:{threadId:$threadId}){thread{id isResolved}}}"
                : "mutation($threadId:ID!){unresolveReviewThread(input:{threadId:$threadId}){thread{id isResolved}}}";
        graphqlData(pat, mutation, ImmutableMap.of("threadId", threadId), HttpStatus.BAD_GATEWAY, "GitHub review thread update failed");
    }

    /** Replies in a review thread, named by GitHub's node ID for it; a reply GitHub doesn't confirm is never sent again. */
    public void replyToReviewThread(String pat, String threadId, String body)
    {
        requirePat(pat);
        checkText(threadId, "threadId", 255);
        checkText(body, "reply body");
        String mutation = "mutation($thread:ID!,$body:String!){addPullRequestReviewThreadReply(input:{pullRequestReviewThreadId:$thread,body:$body}){comment{id}}}";
        String unconfirmed = "GitHub did not confirm the reply; check the thread before sending it again";
        JsonNode data = graphqlData(pat, mutation, ImmutableMap.of("thread", threadId, "body", body), HttpStatus.BAD_GATEWAY, unconfirmed);
        if (read(data, ReplyData.class, unconfirmed).addPullRequestReviewThreadReply().comment().id().isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, unconfirmed);
        }
    }

    /** Adds or removes the sign-in's reaction on a comment or pull request, named by GitHub's node ID for it. */
    public void setReaction(String pat, String subjectId, String content, boolean add)
    {
        requirePat(pat);
        checkText(subjectId, "subjectId", 255);
        String field = add ? "addReaction" : "removeReaction";
        graphqlData(pat, "mutation($subject:ID!,$content:ReactionContent!){" + field + "(input:{subjectId:$subject,content:$content}){clientMutationId}}",
                ImmutableMap.of("subject", subjectId, "content", content), HttpStatus.BAD_GATEWAY, "GitHub did not change the reaction");
    }

    /** Marks a changed file viewed by the sign-in, or not. */
    public void setFileViewed(String pat, String pullRequestNodeId, String path, boolean viewed)
    {
        requirePat(pat);
        checkText(pullRequestNodeId, "pullRequestNodeId", 255);
        String field = viewed ? "markFileAsViewed" : "unmarkFileAsViewed";
        graphqlData(pat, "mutation($id:ID!,$path:String!){" + field + "(input:{pullRequestId:$id,path:$path}){clientMutationId}}",
                ImmutableMap.of("id", pullRequestNodeId, "path", path), HttpStatus.BAD_GATEWAY, "GitHub did not save the viewed mark");
    }

    /** Deletes a pull request's head branch, in a fork too, as GitHub's Delete branch does; one already gone is refused. */
    public void deleteHeadBranch(String pat, PullRequestRef pr)
    {
        requirePat(pat);
        String query = "query($owner:String!,$name:String!,$number:Int!){repository(owner:$owner,name:$name){pullRequest(number:$number){headRef{id}}}}";
        JsonNode data = graphqlData(pat, query, ImmutableMap.of("owner", pr.owner(), "name", pr.repo(), "number", pr.number()), HttpStatus.BAD_GATEWAY,
                "GitHub didn't say which branch the pull request is on");
        String ref = read(data, HeadRefData.class, "GitHub didn't say which branch the pull request is on").repository().flatMap(HeadRepository::pullRequest)
                .flatMap(HeadPull::headRef).flatMap(Node::id).orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT, "The branch is already deleted"));
        graphqlData(pat, "mutation($id:ID!){deleteRef(input:{refId:$id}){clientMutationId}}", ImmutableMap.of("id", ref), HttpStatus.BAD_GATEWAY,
                "GitHub did not delete the branch");
    }

    /** Runs one Actions job again. */
    public void rerunJob(String pat, RepoRef repository, long jobId)
    {
        checkArgument(jobId > 0, "jobId must be positive");
        translating(() -> send(gitHubRestClient, HttpMethod.POST, pat, ImmutableMap.of(), "/repos/{owner}/{repo}/actions/jobs/{jobId}/rerun", repository.owner(),
                repository.repo(), jobId)
                .toBodilessEntity());
    }

    /** One mutation only; automated delivery also verifies its authorized PR revision before and after this call. */
    public void markReadyForReview(String pat, String nodeId)
    {
        requirePat(pat);
        checkText(nodeId, "nodeId", 255);
        String mutation = "mutation($id:ID!){markPullRequestReadyForReview(input:{pullRequestId:$id}){pullRequest{id isDraft}}}";
        String unverified = "Ready-for-review result could not be verified; the mutation will not be retried";
        JsonNode data = graphqlData(pat, mutation, ImmutableMap.of("id", nodeId), HttpStatus.BAD_GATEWAY,
                "Ready-for-review response is uncertain; the mutation will not be retried");
        Node result = read(data, ReadyData.class, unverified).markPullRequestReadyForReview().pullRequest();
        if (!result.id().equals(Optional.of(nodeId)) || !result.isDraft().equals(Optional.of(false))) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, unverified);
        }
    }

    /** One mutation only, as marking ready is; a lost response is reported, never repeated. */
    public void convertToDraft(String pat, String nodeId)
    {
        requirePat(pat);
        checkText(nodeId, "nodeId", 255);
        String mutation = "mutation($id:ID!){convertPullRequestToDraft(input:{pullRequestId:$id}){pullRequest{id isDraft}}}";
        String unverified = "Draft result could not be verified; the mutation will not be retried";
        JsonNode data = graphqlData(pat, mutation, ImmutableMap.of("id", nodeId), HttpStatus.BAD_GATEWAY, "Draft response is uncertain; the mutation will not be retried");
        Node result = read(data, DraftData.class, unverified).convertPullRequestToDraft().pullRequest();
        if (!result.id().equals(Optional.of(nodeId)) || !result.isDraft().equals(Optional.of(true))) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, unverified);
        }
    }

    /** One mutation, bound to the head the caller saw; GitHub refuses a moved head or a conflicting base, and a lost response is never repeated. */
    public void updatePullRequestBranch(String pat, String nodeId, String expectedHead, boolean rebase)
    {
        requirePat(pat);
        checkText(nodeId, "nodeId", 255);
        checkText(expectedHead, "expectedHead", 64);
        String mutation = "mutation($id:ID!,$head:GitObjectID!,$method:PullRequestBranchUpdateMethod!){updatePullRequestBranch(input:{pullRequestId:$id,"
                + "expectedHeadOid:$head,updateMethod:$method}){pullRequest{id}}}";
        String unverified = "The branch update could not be verified; it will not be retried";
        JsonNode data = graphqlData(pat, mutation, ImmutableMap.of("id", nodeId, "head", expectedHead, "method", rebase ? "REBASE" : "MERGE"),
                HttpStatus.BAD_GATEWAY, "GitHub did not update the branch");
        if (!read(data, BranchUpdateData.class, unverified).updatePullRequestBranch().pullRequest().id().equals(Optional.of(nodeId))) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, unverified);
        }
    }

    /** The commit a branch points at, or empty when the repository has no such branch. */
    public Optional<String> branchHead(String pat, RepoRef repository, String branch)
    {
        requirePat(pat);
        checkText(branch, "branch", 255);
        String query = "query($owner:String!,$name:String!,$ref:String!){repository(owner:$owner,name:$name){ref(qualifiedName:$ref){target{oid}}}}";
        String noCommit = "GitHub returned a branch without a commit";
        JsonNode data = graphqlData(pat, query, ImmutableMap.of("owner", repository.owner(), "name", repository.repo(), "ref", "refs/heads/" + branch),
                HttpStatus.BAD_GATEWAY, "GitHub could not read the branch");
        return read(data, BranchData.class, noCommit).repository().flatMap(BranchRepository::ref)
                .map(ref -> nonBlank(ref.target().flatMap(Target::oid)).orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_GATEWAY, noCommit)));
    }

    public void createBranch(String pat, RepoRef repository, String branch, String sha)
    {
        checkText(branch, "branch", 255);
        checkText(sha, "sha", 64);
        translating(() -> send(gitHubRestClient, HttpMethod.POST, pat, ImmutableMap.of("ref", "refs/heads/" + branch, "sha", sha),
                "/repos/{owner}/{repo}/git/refs", repository.owner(), repository.repo())
                .toBodilessEntity());
    }

    /** Creates a pull request using the same authenticated write client as existing PR actions. */
    public CreatedPullRequest createPullRequest(String pat, RepoRef baseRepository, String head, String base, String title, String body, boolean draft)
    {
        requireNonNull(baseRepository, "baseRepository is null");
        checkText(head, "head");
        checkText(base, "base");
        checkText(title, "title");
        requireNonNull(body, "body is null");
        CreatedResponse response = translating(() -> requireBody(send(gitHubRestClient, HttpMethod.POST, pat,
                ImmutableMap.of("title", title, "body", body, "head", head, "base", base, "draft", draft),
                "/repos/{owner}/{repo}/pulls", baseRepository.owner(), baseRepository.repo())
                .body(CreatedResponse.class), "Empty response from GitHub when creating pull request"));
        return new CreatedPullRequest(response.id(), response.number(), response.url());
    }

    private record CreatedResponse(long id, int number, @JsonProperty("html_url") String url) {}

    private record UpdatedIssue(
            JsonNode type,
            List<UpdatedLabel> labels,
            List<GitHubUser> assignees,
            @JsonProperty("updated_at") Instant updatedAt) {}

    private record UpdatedLabel(String name) {}

    private record GitHubReaction(long id) {}

    public boolean hasMergeQueue(String pat, RepoRef repo, String branch)
    {
        String query = "query($owner: String!, $name: String!, $branch: String!) {" + " repository(owner: $owner, name: $name) { mergeQueue(branch: $branch) { id } } }";
        JsonNode data = graphqlData(pat, query, ImmutableMap.of("owner", repo.owner(), "name", repo.repo(), "branch", branch),
                HttpStatus.BAD_GATEWAY, "GitHub merge queue lookup failed");
        return read(data, MergeQueueData.class, "GitHub merge queue lookup returned incomplete GraphQL data").repository().mergeQueue().isPresent();
    }

    /** Merges by {@code mergeMethod}; GitHub rejects the merge when the head is no longer {@code sha}. */
    public MergeResult mergePullRequest(String pat, PullRequestRef pr, String mergeMethod, String sha)
    {
        return mergePullRequest(pat, pr, mergeMethod, sha, Optional.empty());
    }

    public MergeResult mergePullRequest(String pat, PullRequestRef pr, String mergeMethod, String sha, WriteAuthorization authorization)
    {
        return mergePullRequest(pat, pr, mergeMethod, sha, Optional.of(authorization));
    }

    private MergeResult mergePullRequest(String pat, PullRequestRef pr, String mergeMethod, String sha, Optional<WriteAuthorization> authorization)
    {
        Map<String, String> body = ImmutableMap.of("merge_method", mergeMethod, "sha", sha);
        return translating(() -> {
            RestClient.ResponseSpec request = authorization.map(value -> send(gitHubRestClient, HttpMethod.PUT, pat, body, value,
                    "/repos/{owner}/{repo}/pulls/{number}/merge", pr.owner(), pr.repo(), pr.number()))
                    .orElseGet(() -> send(gitHubRestClient, HttpMethod.PUT, pat, body, "/repos/{owner}/{repo}/pulls/{number}/merge", pr.owner(), pr.repo(), pr.number()));
            MergeResponse response = request.body(MergeResponse.class);
            return response == null ? null : response.toDomain();
        });
    }

    public Optional<String> pullRequestNodeId(String pat, PullRequestRef pr)
    {
        String query = "query($owner: String!, $name: String!, $number: Int!) {" + " repository(owner: $owner, name: $name) { pullRequest(number: $number) { id } } }";
        JsonNode data = graphqlData(pat, query, ImmutableMap.of("owner", pr.owner(), "name", pr.repo(), "number", pr.number()),
                HttpStatus.BAD_GATEWAY, "GitHub pullRequestNodeId failed");
        return read(data, NodeIdData.class, "GitHub pullRequestNodeId returned incomplete GraphQL data").repository().pullRequest().id();
    }

    /** How a merge lands: by rebase, Shifting's default, unless the repository turns rebasing off; then by squash, then by a merge commit. */
    public String mergeMethod(String pat, PullRequestRef pr)
    {
        String query = "query($owner: String!, $name: String!) { repository(owner: $owner, name: $name) { rebaseMergeAllowed squashMergeAllowed mergeCommitAllowed } }";
        JsonNode data = graphqlData(pat, query, ImmutableMap.of("owner", pr.owner(), "name", pr.repo()), HttpStatus.BAD_GATEWAY, "GitHub merge settings failed");
        MergeSettings settings = read(data, MergeSettingsData.class, "GitHub merge settings returned incomplete GraphQL data").repository();
        return settings.rebaseMergeAllowed() ? "rebase" : settings.squashMergeAllowed() ? "squash" : "merge";
    }

    public MergeResult enqueuePullRequest(String pat, String pullRequestNodeId, String headSha)
    {
        return enqueuePullRequest(pat, pullRequestNodeId, headSha, Optional.empty());
    }

    public MergeResult enqueuePullRequest(String pat, String pullRequestNodeId, String headSha, WriteAuthorization authorization)
    {
        return enqueuePullRequest(pat, pullRequestNodeId, headSha, Optional.of(authorization));
    }

    private MergeResult enqueuePullRequest(String pat, String pullRequestNodeId, String headSha, Optional<WriteAuthorization> authorization)
    {
        String mutation = "mutation($id: ID!, $head: GitObjectID!) { enqueuePullRequest(input: { pullRequestId: $id, expectedHeadOid: $head }) {"
                + " mergeQueueEntry { position state } } }";
        JsonNode data = graphqlData(pat, mutation, ImmutableMap.of("id", pullRequestNodeId, "head", headSha),
                HttpStatus.UNPROCESSABLE_ENTITY, "GitHub enqueuePullRequest failed", authorization);
        return MergeResult.enqueued(read(data, EnqueueData.class, "GitHub enqueuePullRequest returned no queue entry").enqueuePullRequest().mergeQueueEntry().message());
    }

    public MergeResult mergeWhenReady(String pat, PullRequestRef pr, String headSha)
    {
        String query = """
                query($owner: String!, $name: String!, $number: Int!) {
                  repository(owner: $owner, name: $name) {
                    autoMergeAllowed viewerPermission
                    pullRequest(number: $number) {
                      id headRefOid baseRefName state isDraft autoMergeRequest { enabledAt } mergeQueueEntry { position state }
                    }
                  }
                }
                """;
        JsonNode data = graphqlData(pat, query, ImmutableMap.of("owner", pr.owner(), "name", pr.repo(), "number", pr.number()),
                HttpStatus.BAD_GATEWAY, "GitHub auto-merge lookup failed");
        AutoMergeRepository repository = read(data, AutoMergeData.class, "GitHub auto-merge lookup returned incomplete GraphQL data").repository();
        AutoMergePull pull = repository.pullRequest();
        if (!headSha.equals(pull.headRefOid())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "The pull request head changed. Refresh before merging.");
        }
        if (!"OPEN".equals(pull.state()) || pull.isDraft()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Only open, non-draft pull requests can be merged");
        }
        if (!ImmutableSet.of("WRITE", "MAINTAIN", "ADMIN").contains(repository.viewerPermission())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Write access is required to merge this pull request");
        }
        if (pull.mergeQueueEntry().isPresent()) {
            return MergeResult.enqueued(pull.mergeQueueEntry().orElseThrow().message());
        }
        if (pull.autoMergeRequest().isPresent()) {
            return MergeResult.autoMergeEnabled("GitHub auto-merge is already enabled");
        }
        if (!repository.autoMergeAllowed()) {
            throw new GitHubAutoMergeUnavailable(pull.baseRefName());
        }
        GraphQlResponse<ObjectNode> response = requestAutoMerge(pat, pull.id(), headSha, Optional.empty());
        // GitHub can refuse auto-merge even in a repository that enables it. Partial data may indicate an accepted write.
        if (response.errors().size() == 1 && response.data().filter(value -> value.hasNonNull("enablePullRequestAutoMerge")).isEmpty()) {
            GraphQlError error = response.errors().getFirst();
            if (error.type().filter("UNPROCESSABLE"::equals).isPresent()
                    && (error.path().isEmpty() || error.path().equals(ImmutableList.of("enablePullRequestAutoMerge")))
                    && error.message().orElse("").matches("(?i)(?:Pull request ){1,2}is in (?:unstable|clean) status[.]?")) {
                throw new GitHubAutoMergeUnavailable(pull.baseRefName());
            }
        }
        return autoMergeResult(response);
    }

    public MergeResult enablePullRequestAutoMerge(String pat, String pullRequestNodeId, String headSha, WriteAuthorization authorization)
    {
        return autoMergeResult(requestAutoMerge(pat, pullRequestNodeId, headSha, Optional.of(authorization)));
    }

    private GraphQlResponse<ObjectNode> requestAutoMerge(String pat, String pullRequestNodeId, String headSha, Optional<WriteAuthorization> authorization)
    {
        String mutation = "mutation($id: ID!, $head: GitObjectID!) { enablePullRequestAutoMerge(input: { pullRequestId: $id, expectedHeadOid: $head, mergeMethod: REBASE }) {"
                + " pullRequest { autoMergeRequest { enabledAt } mergeQueueEntry { position state } } } }";
        return graphqlResponse(pat, mutation, ImmutableMap.of("id", pullRequestNodeId, "head", headSha), authorization);
    }

    private static MergeResult autoMergeResult(GraphQlResponse<ObjectNode> response)
    {
        // These checks read the tree: an absent field and a null one mean different things here, and a bad entry has its own message.
        JsonNode pullRequest = graphqlData(response, HttpStatus.UNPROCESSABLE_ENTITY, "GitHub enablePullRequestAutoMerge failed")
                .path("enablePullRequestAutoMerge").path("pullRequest");
        JsonNode autoMerge = pullRequest.path("autoMergeRequest");
        JsonNode entry = pullRequest.path("mergeQueueEntry");
        if (!pullRequest.isObject() || !pullRequest.has("autoMergeRequest") || !pullRequest.has("mergeQueueEntry")
                || (!autoMerge.isNull() && (!autoMerge.isObject() || !autoMerge.path("enabledAt").isTextual() || autoMerge.path("enabledAt").asText().isBlank()))) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "GitHub enablePullRequestAutoMerge returned incomplete GraphQL data");
        }
        if (!entry.isNull()) {
            if (!entry.has("position") || !entry.path("state").isTextual() || entry.path("state").asText().isBlank()) {
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "GitHub enablePullRequestAutoMerge returned an invalid queue entry");
            }
            return MergeResult.enqueued(read(entry, QueueEntry.class, "GitHub enablePullRequestAutoMerge returned an invalid queue entry").message());
        }
        if (autoMerge.isNull()) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "GitHub enablePullRequestAutoMerge returned no merge request");
        }
        return MergeResult.autoMergeEnabled("Will enter the merge queue when required checks and reviews pass");
    }

    public void disablePullRequestAutoMerge(String pat, String pullRequestNodeId)
    {
        String mutation = "mutation($id: ID!) { disablePullRequestAutoMerge(input: { pullRequestId: $id }) { clientMutationId } }";
        JsonNode data = graphqlData(pat, mutation, ImmutableMap.of("id", pullRequestNodeId), HttpStatus.UNPROCESSABLE_ENTITY, "GitHub disablePullRequestAutoMerge failed");
        read(data, DisableAutoMergeData.class, "GitHub disablePullRequestAutoMerge returned incomplete GraphQL data");
    }

    public void dequeuePullRequest(String pat, String pullRequestNodeId)
    {
        String mutation = "mutation($id: ID!) { dequeuePullRequest(input: { id: $id }) { clientMutationId } }";
        JsonNode data = graphqlData(pat, mutation, ImmutableMap.of("id", pullRequestNodeId), HttpStatus.UNPROCESSABLE_ENTITY, "GitHub dequeuePullRequest failed");
        read(data, DequeueData.class, "GitHub dequeuePullRequest returned incomplete GraphQL data");
    }

    private JsonNode graphqlData(String pat, String query, Map<String, Object> variables, HttpStatus errorStatus, String failureMessage)
    {
        return graphqlData(pat, query, variables, errorStatus, failureMessage, Optional.empty());
    }

    private JsonNode graphqlData(String pat, String query, Map<String, Object> variables, HttpStatus errorStatus, String failureMessage,
            Optional<WriteAuthorization> authorization)
    {
        return graphqlData(graphqlResponse(pat, query, variables, authorization), errorStatus, failureMessage);
    }

    private GraphQlResponse<ObjectNode> graphqlResponse(String pat, String query, Map<String, Object> variables, Optional<WriteAuthorization> authorization)
    {
        return translating(() -> GitHubApiSupport.graphqlData(authorization.map(value -> graphql(graphQlRestClient, pat, query, variables, value))
                .orElseGet(() -> graphql(graphQlRestClient, pat, query, variables)), ObjectNode.class));
    }

    private static JsonNode graphqlData(GraphQlResponse<ObjectNode> response, HttpStatus errorStatus, String failureMessage)
    {
        if (!response.errors().isEmpty()) {
            GraphQlError error = response.errors().getFirst();
            String type = error.type().map(value -> value + ": ").orElse("");
            throw new ResponseStatusException(errorStatus, failureMessage + ": " + type + error.message().orElse("Invalid GraphQL errors"));
        }
        // An answer without data reads as data without fields, which each caller rejects or reads as absent.
        return response.data().orElseGet(JsonNodeFactory.instance::objectNode);
    }

    /** Decodes an answer into its record; a part the record requires that is missing, null or mistyped rejects the answer with the given message. */
    private static <T> T read(JsonNode data, Class<T> type, String incompleteMessage)
    {
        try {
            return Optional.ofNullable(STRICT_JSON.treeToValue(data, type)).orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_GATEWAY, incompleteMessage));
        }
        catch (JsonProcessingException | IllegalArgumentException invalid) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, incompleteMessage, invalid);
        }
    }

    private record ReplyData(ReplyPayload addPullRequestReviewThreadReply) {}

    private record ReplyPayload(Node comment) {}

    private record ReadyData(PullRequestParent markPullRequestReadyForReview) {}

    private record DraftData(PullRequestParent convertPullRequestToDraft) {}

    private record BranchUpdateData(PullRequestParent updatePullRequestBranch) {}

    private record NodeIdData(PullRequestParent repository) {}

    private record HeadRefData(Optional<HeadRepository> repository) {}

    private record HeadRepository(Optional<HeadPull> pullRequest) {}

    private record HeadPull(Optional<Node> headRef) {}

    /** A mutation payload or a repository, holding the pull request it names. */
    private record PullRequestParent(Node pullRequest) {}

    /** An object with the fields these calls select; each call selects only some of them. */
    private record Node(Optional<String> id, Optional<Boolean> isDraft) {}

    private record BranchData(Optional<BranchRepository> repository) {}

    private record BranchRepository(Optional<BranchRef> ref) {}

    private record BranchRef(Optional<Target> target) {}

    private record Target(Optional<String> oid) {}

    private record MergeQueueData(MergeQueueRepository repository) {}

    private record MergeQueueRepository(@JsonProperty(required = true) Optional<Node> mergeQueue) {}

    private record AutoMergeData(AutoMergeRepository repository) {}

    private record AutoMergeRepository(@JsonProperty(required = true) boolean autoMergeAllowed, String viewerPermission, AutoMergePull pullRequest) {}

    private record AutoMergePull(
            String id, String headRefOid, String baseRefName, String state, @JsonProperty(required = true) boolean isDraft,
            @JsonProperty(required = true) Optional<AutoMergeRequest> autoMergeRequest, @JsonProperty(required = true) Optional<QueueEntry> mergeQueueEntry)
    {
        private AutoMergePull
        {
            checkText(id, "id");
            checkText(baseRefName, "baseRefName");
            autoMergeRequest.ifPresent(request -> checkText(request.enabledAt(), "enabledAt"));
            mergeQueueEntry.ifPresent(entry -> checkText(entry.state().orElse(""), "state"));
        }
    }

    private record AutoMergeRequest(String enabledAt) {}

    private record MergeSettingsData(MergeSettings repository) {}

    private record MergeSettings(boolean rebaseMergeAllowed, boolean squashMergeAllowed, boolean mergeCommitAllowed) {}

    private record EnqueueData(EnqueuePayload enqueuePullRequest) {}

    private record EnqueuePayload(QueueEntry mergeQueueEntry) {}

    private record QueueEntry(Optional<Integer> position, Optional<String> state)
    {
        String message()
        {
            Optional<String> shown = state.map(value -> value.toLowerCase(Locale.ROOT).replace('_', ' '));
            if (position.isPresent() && shown.isPresent()) {
                return "Added to merge queue (position " + position.orElseThrow() + ", " + shown.orElseThrow() + ")";
            }
            return shown.map(value -> "Added to merge queue (" + value + ")").orElse("Added to merge queue");
        }
    }

    private record DisableAutoMergeData(MutationPayload disablePullRequestAutoMerge) {}

    private record DequeueData(MutationPayload dequeuePullRequest) {}

    private record MutationPayload(Optional<String> clientMutationId) {}

    record MergeResponse(String sha, boolean merged, String message)
    {
        MergeResult toDomain()
        {
            return new MergeResult(sha, merged, message);
        }
    }
}
