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
package com.bytequay.app.repository.github;

import com.bytequay.core.domain.PrMergeQueueRemoval;
import com.bytequay.core.domain.PrReaction;
import com.bytequay.core.domain.PrReviewState;
import com.bytequay.core.domain.PrTimelineComment;
import com.bytequay.core.domain.PrTimelineEvent;
import com.bytequay.core.domain.PrTimelinePayload;
import com.bytequay.core.domain.PullRequestRef;
import com.bytequay.core.hosting.DiscussionProbe;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

import static com.bytequay.app.repository.github.GitHubApiSupport.get;
import static com.bytequay.app.repository.github.GitHubApiSupport.graphql;
import static com.bytequay.app.repository.github.GitHubApiSupport.translating;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static java.util.Objects.requireNonNull;

/** Reads PR discussions, threads, reactions, and commit activity, preserving each source's fallback and pagination policy. */
final class GitHubDiscussionReader
{
    private final RestClient gitHubRestClient;
    private final RestClient graphQlRestClient;
    private final GitHubPaginator paginator;

    GitHubDiscussionReader(RestClient gitHubRestClient, RestClient graphQlRestClient, GitHubPaginator paginator)
    {
        this.gitHubRestClient = requireNonNull(gitHubRestClient, "gitHubRestClient is null");
        this.graphQlRestClient = requireNonNull(graphQlRestClient, "graphQlRestClient is null");
        this.paginator = requireNonNull(paginator, "paginator is null");
    }

    /** The REST reads behind a stored discussion; the GraphQL reads only add to what these return. */
    private static final Map<String, String> DISCUSSION_SOURCES = ImmutableMap.of(
            "reviews", "/repos/{owner}/{repo}/pulls/{number}/reviews",
            "timeline", "/repos/{owner}/{repo}/issues/{number}/timeline",
            "comments", "/repos/{owner}/{repo}/issues/{number}/comments",
            "reviewComments", "/repos/{owner}/{repo}/pulls/{number}/comments",
            "issue", "/repos/{owner}/{repo}/issues/{number}");

    /**
     * Sends each discussion source's stored ETag with one request for its first page, so an unchanged discussion costs
     * only 304s. An ETag is kept only for a source with room left on that page: rows added to a full page land on the
     * next one and leave page one, and its ETag, unchanged.
     */
    DiscussionProbe probeDiscussion(String pat, PullRequestRef pr, Map<String, String> etags)
    {
        ImmutableMap.Builder<String, String> fresh = ImmutableMap.builder();
        boolean unchanged = true;
        for (Map.Entry<String, String> source : DISCUSSION_SOURCES.entrySet()) {
            Optional<String> stored = Optional.ofNullable(etags.get(source.getKey()));
            RestClient.RequestHeadersSpec<?> request = get(gitHubRestClient, pat, uri -> uri.path(source.getValue())
                    .queryParam("per_page", GitHubPaginator.PAGE_SIZE)
                    .build(pr.owner(), pr.repo(), pr.number()));
            stored.ifPresent(etag -> request.header(HttpHeaders.IF_NONE_MATCH, etag));
            ResponseEntity<JsonNode> response = translating(() -> request.retrieve().toEntity(JsonNode.class));
            boolean notModified = stored.isPresent() && response.getStatusCode() == HttpStatus.NOT_MODIFIED;
            boolean roomLeft = notModified || Optional.ofNullable(response.getBody()).filter(body -> !body.isArray() || body.size() < GitHubPaginator.PAGE_SIZE).isPresent();
            unchanged &= notModified;
            Optional.ofNullable(response.getHeaders().getETag()).or(() -> notModified ? stored : Optional.empty())
                    .filter(etag -> roomLeft)
                    .ifPresent(etag -> fresh.put(source.getKey(), etag));
        }
        return new DiscussionProbe(unchanged, fresh.buildOrThrow());
    }

    List<PrReaction> fetchPrDescriptionReactions(String pat, PullRequestRef pr)
    {
        GitHubIssueReactionsResponse response = translating(() -> get(gitHubRestClient, pat, "/repos/{owner}/{repo}/issues/{number}", pr.owner(), pr.repo(), pr.number())
                .retrieve()
                .body(GitHubIssueReactionsResponse.class));
        if (response == null || toReactions(response.reactions(), null).isEmpty()) {
            return ImmutableList.of();
        }
        Map<String, Set<String>> viewerReactions = fetchViewerReactions(pat, Optional.ofNullable(response.nodeId()).stream().toList());
        return toReactions(response.reactions(), viewerReactions.get(response.nodeId()));
    }

    List<PrReviewState> fetchPrReviews(String pat, PullRequestRef pr) {
        return paginator.paginate(
                        pat,
                        "/repos/{owner}/{repo}/pulls/{number}/reviews",
                        new ParameterizedTypeReference<List<GitHubReview>>() {},
                        pr.owner(),
                        pr.repo(),
                        pr.number()).stream()
                .filter(r -> r.user() != null)
                .map(GitHubReview::toReviewState)
                .collect(toImmutableList());
    }

    List<PrTimelineEvent> fetchPrTimeline(String pat, PullRequestRef pr) {
        // GitHub returns timeline events oldest-first, capped at per_page=100
        // per request. Long-lived PRs blow past 100 events easily (force
        // pushes + reviews + comments add up), and without pagination the
        // newest activity gets silently dropped — see #27922 where replies
        // continued weeks beyond the first page. Walk pages until we get a
        // short page or hit the safety cap.
        List<GitHubTimelineEvent> events = paginator
                .paginate(pat, "/repos/{owner}/{repo}/issues/{number}/timeline",
                        new ParameterizedTypeReference<List<GitHubTimelineEvent>>() {}, pr.owner(), pr.repo(), pr.number());
        Map<String, PrMergeQueueRemoval> removals = new GitHubMergeQueueTimeline(graphQlRestClient).read(pat, events.stream()
                .filter(event -> "removed_from_merge_queue".equals(event.event()))
                .map(GitHubTimelineEvent::nodeId).filter(Objects::nonNull).distinct().toList());
        List<PrTimelineEvent> timeline = events.stream()
                .map(event -> {
                    PrTimelineEvent mapped = toTimelineEvent(event, pr.owner());
                    if (!"removed_from_merge_queue".equals(event.event())) {
                        return mapped;
                    }
                    return new PrTimelineEvent(mapped.remoteId(), mapped.event(), mapped.actor(), mapped.timestamp(), mapped.body(),
                            PrTimelinePayload.builder(mapped.payload()).mergeQueueRemoval(removals.get(event.nodeId())).build(), mapped.localEventKey());
                })
                .collect(toImmutableList());
        if (timeline.stream().noneMatch(event -> "reviewed".equals(event.event()))) {
            return timeline;
        }
        try {
            Map<Long, GitHubReviewsResponse.Review> reviews = fetchReviews(pat, pr);
            return timeline.stream()
                    .map(event -> "reviewed".equals(event.event()) && reviews.containsKey(event.remoteId())
                            ? withReview(event, reviews.get(event.remoteId()))
                            : event)
                    .collect(toImmutableList());
        }
        catch (RestClientResponseException | ResponseStatusException ignored) {
            return timeline;
        }
    }

    private Map<Long, GitHubReviewsResponse.Review> fetchReviews(String pat, PullRequestRef pr)
    {
        String query = """
                query($owner:String!,$repo:String!,$number:Int!,$after:String) {
                  rateLimit { cost }
                  repository(owner:$owner,name:$repo) {
                    pullRequest(number:$number) {
                      reviews(first:100,after:$after) {
                        nodes { databaseId authorCanPushToRepository reactionGroups { content users { totalCount } viewerHasReacted } }
                        pageInfo { hasNextPage endCursor }
                      }
                    }
                  }
                }
                """;
        Map<Long, GitHubReviewsResponse.Review> out = new LinkedHashMap<>();
        forEachGraphQlPage(pat, pr, query, GitHubReviewsResponse.class, response -> {
            GitHubReviewsResponse.Reviews reviews = Optional.ofNullable(response)
                    .map(GitHubReviewsResponse::data)
                    .map(GitHubReviewsResponse.Data::repository)
                    .map(GitHubReviewsResponse.Repository::pullRequest)
                    .map(GitHubReviewsResponse.PullRequest::reviews)
                    .orElse(null);
            if (reviews == null) {
                return null;
            }
            for (GitHubReviewsResponse.Review review : Optional.ofNullable(reviews.nodes()).orElse(ImmutableList.of())) {
                if (review.databaseId() != null) {
                    out.put(review.databaseId(), review);
                }
            }
            return reviews.pageInfo();
        });
        return ImmutableMap.copyOf(out);
    }

    /**
     * Walks a cursor-paginated GraphQL connection for one pull request:
     * posts {@code query} with {owner, repo, number, after} variables, hands
     * each response to {@code page}, and follows {@code endCursor} until the
     * last page or a 50-page safety cap. {@code page} returns the
     * connection's page info, or null to stop. An answer carrying GraphQL
     * errors fails with 502, since its data may be partial; other GitHub
     * errors propagate raw so each caller keeps its own translation or
     * fallback policy.
     */
    private <R extends GitHubApiSupport.GraphQlReply> void forEachGraphQlPage(String pat, PullRequestRef pr, String query, Class<R> responseType, Function<R, GitHubReviewThreadsResponse.PageInfo> page)
    {
        String cursor = null;
        for (int i = 0; i < 50; i++) {
            Map<String, Object> variables = new LinkedHashMap<>();
            variables.put("owner", pr.owner());
            variables.put("repo", pr.repo());
            variables.put("number", pr.number());
            variables.put("after", cursor);
            R response = graphql(graphQlRestClient, pat, query, variables)
                    .body(responseType);
            if (response != null && response.errors() != null && !response.errors().isEmpty()) {
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "GitHub could not read pull request #" + pr.number() + ": "
                        + response.errors().getFirst().path("message").asText());
            }
            GitHubReviewThreadsResponse.PageInfo pageInfo = page.apply(response);
            if (pageInfo == null || !pageInfo.hasNextPage() || pageInfo.endCursor() == null) {
                break;
            }
            cursor = pageInfo.endCursor();
        }
    }

    private Map<String, Set<String>> fetchViewerReactions(String pat, List<String> nodeIds)
    {
        List<String> ids = nodeIds.stream()
                .filter(Objects::nonNull)
                .filter(id -> !id.isBlank())
                .distinct()
                .collect(toImmutableList());
        if (ids.isEmpty()) {
            return ImmutableMap.of();
        }
        String query = """
                query($ids:[ID!]!) {
                  rateLimit { cost }
                  nodes(ids:$ids) {
                    id
                    ... on Reactable { reactionGroups { content viewerHasReacted } }
                  }
                }
                """;
        Map<String, Set<String>> out = new LinkedHashMap<>();
        for (int offset = 0; offset < ids.size(); offset += 100) {
            List<String> batch = ImmutableList.copyOf(ids.subList(offset, Math.min(offset + 100, ids.size())));
            ViewerReactionsResponse response;
            try {
                response = graphql(graphQlRestClient, pat, query, ImmutableMap.of("ids", batch))
                        .body(ViewerReactionsResponse.class);
            }
            catch (RestClientException ignored) {
                continue;
            }
            List<ViewerReactionNode> nodes = Optional.ofNullable(response)
                    .map(ViewerReactionsResponse::data)
                    .map(ViewerReactionsData::nodes)
                    .orElse(ImmutableList.of());
            for (ViewerReactionNode node : nodes) {
                if (node == null || node.id() == null || node.reactionGroups() == null
                        || node.reactionGroups().stream().anyMatch(group -> group == null || group.viewerHasReacted() == null)) {
                    continue;
                }
                Set<String> selected = node.reactionGroups().stream()
                        .filter(group -> Boolean.TRUE.equals(group.viewerHasReacted()))
                        .map(group -> reactionContent(group.content()))
                        .filter(content -> !content.isBlank())
                        .collect(ImmutableSet.toImmutableSet());
                out.put(node.id(), selected);
            }
        }
        return ImmutableMap.copyOf(out);
    }

    private static PrTimelineEvent withReview(PrTimelineEvent event, GitHubReviewsResponse.Review review)
    {
        List<PrReaction> reactions = Optional.ofNullable(review.reactionGroups()).orElse(ImmutableList.of()).stream()
                .filter(group -> group.users() != null && group.users().totalCount() > 0)
                .map(group -> new PrReaction(reactionContent(group.content()), group.users().totalCount(), group.viewerHasReacted()))
                .collect(toImmutableList());
        PrTimelinePayload.Builder payload = PrTimelinePayload.builder(event.payload()).authorCanPush(review.authorCanPushToRepository());
        if (!reactions.isEmpty()) {
            payload.reactions(reactions);
        }
        return new PrTimelineEvent(
                event.remoteId(),
                event.event(),
                event.actor(),
                event.timestamp(),
                event.body(),
                payload.build(),
                event.localEventKey());
    }

    private static String reactionContent(String content)
    {
        return switch (Optional.ofNullable(content).orElse("")) {
            case "THUMBS_UP" -> "+1";
            case "THUMBS_DOWN" -> "-1";
            default -> content == null ? "" : content.toLowerCase(java.util.Locale.ROOT);
        };
    }

    List<PrTimelineEvent> fetchPrIssueComments(String pat, PullRequestRef pr) {
        List<GitHubIssueComment> comments = paginator.paginate(
                pat,
                "/repos/{owner}/{repo}/issues/{number}/comments",
                new ParameterizedTypeReference<List<GitHubIssueComment>>() {},
                pr.owner(),
                pr.repo(),
                pr.number());
        Map<String, Set<String>> viewerReactions = fetchViewerReactions(
                pat,
                comments.stream().filter(comment -> !toReactions(comment.reactions(), null).isEmpty()).map(GitHubIssueComment::nodeId).toList());
        return comments.stream()
                .map(comment -> toCommentedTimelineEvent(comment, viewerReactions.get(comment.nodeId())))
                .collect(toImmutableList());
    }

    static PrTimelineEvent toCommentedTimelineEvent(GitHubIssueComment c) {
        return toCommentedTimelineEvent(c, null);
    }

    private static PrTimelineEvent toCommentedTimelineEvent(GitHubIssueComment c, Set<String> viewerReactions)
    {
        GitHubUser user = c.user();
        return new PrTimelineEvent(
                c.id(),
                "commented",
                Optional.ofNullable(user).map(GitHubUser::login).orElse(null),
                c.createdAt(),
                c.body(),
                PrTimelinePayload.builder()
                        .actorAvatarUrl(Optional.ofNullable(user).map(GitHubUser::avatarUrl).orElse(null))
                        .actorBot(user != null && "Bot".equalsIgnoreCase(user.type()))
                        .htmlUrl(c.htmlUrl())
                        .reactions(toReactions(c.reactions(), viewerReactions))
                        .build(),
                Optional.empty());
    }

    private static PrTimelineEvent toTimelineEvent(GitHubTimelineEvent event, String owner)
    {
        String type = Optional.ofNullable(event.event()).orElse("");
        String actor = switch (type) {
            case "committed" -> Optional.ofNullable(event.author())
                    .map(GitHubTimelineEvent.Author::name)
                    .orElse(null);
            case "reviewed" -> Optional.ofNullable(event.user())
                    .map(GitHubUser::login)
                    .orElse(null);
            default -> Optional.ofNullable(event.actor())
                    .map(GitHubUser::login)
                    .orElseGet(() -> Optional.ofNullable(event.user())
                            .map(GitHubUser::login)
                            .orElse(null));
        };
        // GitHub's committed timeline row has no created_at; committer time keeps rewritten commits near their push.
        Instant timestamp = switch (type) {
            case "committed" -> Optional.ofNullable(event.committer())
                    .map(GitHubTimelineEvent.Author::date)
                    .or(() -> Optional.ofNullable(event.author()).map(GitHubTimelineEvent.Author::date))
                    .orElse(null);
            case "reviewed" -> event.submittedAt();
            default -> event.createdAt();
        };
        String actorAvatarUrl = Optional.ofNullable(event.actor())
                .map(GitHubUser::avatarUrl)
                .orElseGet(() -> Optional.ofNullable(event.user())
                        .map(GitHubUser::avatarUrl)
                        .orElse(null));
        boolean actorBot = Optional.ofNullable(event.actor())
                .map(GitHubUser::type)
                .or(() -> Optional.ofNullable(event.user()).map(GitHubUser::type))
                .map("Bot"::equalsIgnoreCase)
                .orElse(false);
        GitHubTimelineEvent.Issue source = Optional.ofNullable(event.source())
                .map(GitHubTimelineEvent.Source::issue)
                .orElse(null);
        return new PrTimelineEvent(
                event.id(),
                event.event(),
                actor,
                timestamp,
                event.body(),
                PrTimelinePayload.builder()
                        .actorAvatarUrl(actorAvatarUrl)
                        .actorBot(actorBot)
                        .state(event.state())
                        .htmlUrl(event.htmlUrl())
                        .requestedReviewer(Optional.ofNullable(event.requestedReviewer()).map(GitHubUser::login)
                                .or(() -> Optional.ofNullable(event.requestedTeam()).map(GitHubTimelineEvent.Team::slug).filter(slug -> !slug.isBlank()).map(slug -> owner + "/" + slug))
                                .orElse(null))
                        .assignee(Optional.ofNullable(event.assignee()).map(GitHubUser::login).orElse(null))
                        .label(Optional.ofNullable(event.label()).map(GitHubTimelineEvent.Label::name).orElse(null))
                        .labelColor(Optional.ofNullable(event.label()).map(GitHubTimelineEvent.Label::color).orElse(null))
                        .renameFrom(Optional.ofNullable(event.rename()).map(GitHubTimelineEvent.Rename::from).orElse(null))
                        .renameTo(Optional.ofNullable(event.rename()).map(GitHubTimelineEvent.Rename::to).orElse(null))
                        .commitSha(event.sha())
                        .commitMessage(event.message())
                        .sourceTitle(source == null ? null : source.title())
                        .sourceUrl(source == null ? null : source.htmlUrl())
                        .sourceNumber(source == null ? null : source.number())
                        .milestoneTitle(Optional.ofNullable(event.milestone()).map(GitHubTimelineEvent.Milestone::title).orElse(null))
                        .reactions(toReactions(event.reactions(), null))
                        .build(),
                Optional.empty());
    }

    List<PrTimelineEvent> fetchPrCommits(String pat, PullRequestRef pr)
    {
        return paginator.paginate(
                        pat,
                        "/repos/{owner}/{repo}/pulls/{number}/commits",
                        new ParameterizedTypeReference<List<GitHubPullRequestCommit>>() {},
                        pr.owner(),
                        pr.repo(),
                        pr.number()).stream()
                .map(GitHubDiscussionReader::toCommittedTimelineEvent)
                .collect(toImmutableList());
    }

    private static PrTimelineEvent toCommittedTimelineEvent(GitHubPullRequestCommit commit)
    {
        GitHubUser user = commit.author();
        GitHubPullRequestCommit.Commit details = commit.commit();
        GitHubPullRequestCommit.Author author = Optional.ofNullable(details)
                .map(GitHubPullRequestCommit.Commit::author)
                .orElse(null);
        String actor = user == null ? Optional.ofNullable(author).map(GitHubPullRequestCommit.Author::name).orElse(null) : user.login();
        return new PrTimelineEvent(
                null,
                "committed",
                actor,
                Optional.ofNullable(details)
                        .map(GitHubPullRequestCommit.Commit::committer)
                        .map(GitHubPullRequestCommit.Author::date)
                        .or(() -> Optional.ofNullable(author).map(GitHubPullRequestCommit.Author::date))
                        .orElse(null),
                null,
                PrTimelinePayload.builder()
                        .actorAvatarUrl(user == null ? null : user.avatarUrl())
                        .actorBot(user != null && "Bot".equalsIgnoreCase(user.type()))
                        .htmlUrl(commit.htmlUrl())
                        .commitSha(commit.sha())
                        .commitMessage(Optional.ofNullable(details).map(GitHubPullRequestCommit.Commit::message).orElse(null))
                        .build(),
                Optional.empty());
    }

    List<PrTimelineEvent> fetchPrReviewThreads(String pat, PullRequestRef pr)
    {
        List<GitHubReviewComment> comments = paginator.paginate(
                pat,
                "/repos/{owner}/{repo}/pulls/{number}/comments",
                new ParameterizedTypeReference<List<GitHubReviewComment>>() {},
                pr.owner(),
                pr.repo(),
                pr.number());
        if (comments.isEmpty()) {
            return ImmutableList.of();
        }
        Map<String, Set<String>> viewerReactions = fetchViewerReactions(
                pat,
                comments.stream().filter(comment -> !toReactions(comment.reactions(), null).isEmpty()).map(GitHubReviewComment::nodeId).toList());
        return toReviewThreadEvents(comments, fetchReviewThreadsByRoot(pat, pr), viewerReactions);
    }

    /**
     * The inline comments one review was submitted with. Submitting a review
     * returns the review alone, so the comments it carried have to be read
     * back. That REST endpoint can omit line and side fields, so thread details
     * supply the location and outdated status just as they do during refresh.
     */
    List<PrTimelineEvent> fetchReviewComments(String pat, PullRequestRef pr, long reviewId)
    {
        return toReviewThreadEvents(
                paginator.paginate(
                        pat,
                        "/repos/{owner}/{repo}/pulls/{number}/reviews/{reviewId}/comments",
                        new ParameterizedTypeReference<List<GitHubReviewComment>>() {},
                        pr.owner(),
                        pr.repo(),
                        pr.number(),
                        reviewId),
                fetchReviewThreadsByRoot(pat, pr),
                ImmutableMap.of());
    }

    private static List<PrTimelineEvent> toReviewThreadEvents(
            List<GitHubReviewComment> comments,
            Map<Long, GitHubReviewThreadsResponse.Thread> threadsByRoot,
            Map<String, Set<String>> viewerReactions)
    {
        if (comments.isEmpty()) {
            return ImmutableList.of();
        }
        Map<Long, Long> roots = new LinkedHashMap<>();
        Map<Long, List<GitHubReviewComment>> grouped = new LinkedHashMap<>();
        comments.stream()
                .sorted(Comparator.comparing(comment -> Optional.ofNullable(comment.createdAt()).orElse(Instant.EPOCH)))
                .forEach(comment -> {
                    long rootId = comment.inReplyToId() == null ? comment.id() : roots.getOrDefault(comment.inReplyToId(), comment.inReplyToId());
                    roots.put(comment.id(), rootId);
                    grouped.computeIfAbsent(rootId, ignored -> new ArrayList<>()).add(comment);
                });
        return grouped.values().stream()
                .map(thread -> toReviewThreadEvent(thread, threadsByRoot.get(thread.getFirst().id()), viewerReactions))
                .sorted(Comparator.comparing(event -> Optional.ofNullable(event.timestamp()).orElse(Instant.EPOCH)))
                .collect(toImmutableList());
    }

    private Map<Long, GitHubReviewThreadsResponse.Thread> fetchReviewThreadsByRoot(String pat, PullRequestRef pr)
    {
        String query = """
                query($owner:String!,$repo:String!,$number:Int!,$after:String) {
                  rateLimit { cost }
                  repository(owner:$owner,name:$repo) {
                    pullRequest(number:$number) {
                      reviewThreads(first:100,after:$after) {
                        nodes { id isResolved isOutdated path line originalLine startLine originalStartLine diffSide
                          comments(first:1) { nodes { databaseId } }
                        }
                        pageInfo { hasNextPage endCursor }
                      }
                    }
                  }
                }
                """;
        return translating(() -> {
            Map<Long, GitHubReviewThreadsResponse.Thread> threadsByRoot = new LinkedHashMap<>();
            forEachGraphQlPage(pat, pr, query, GitHubReviewThreadsResponse.class, response -> {
                GitHubReviewThreadsResponse.ReviewThreads threads = Optional.ofNullable(response)
                        .map(GitHubReviewThreadsResponse::data)
                        .map(GitHubReviewThreadsResponse.Data::repository)
                        .map(GitHubReviewThreadsResponse.Repository::pullRequest)
                        .map(GitHubReviewThreadsResponse.PullRequest::reviewThreads)
                        .orElse(null);
                if (threads == null) {
                    return null;
                }
                for (GitHubReviewThreadsResponse.Thread thread : Optional.ofNullable(threads.nodes()).orElse(ImmutableList.of())) {
                    Long rootId = Optional.ofNullable(thread.comments())
                            .map(GitHubReviewThreadsResponse.Comments::nodes)
                            .orElse(ImmutableList.of()).stream()
                            .map(GitHubReviewThreadsResponse.Comment::databaseId)
                            .filter(Objects::nonNull)
                            .findFirst()
                            .orElse(null);
                    if (rootId != null) {
                        threadsByRoot.put(rootId, thread);
                    }
                }
                return threads.pageInfo();
            });
            return ImmutableMap.copyOf(threadsByRoot);
        });
    }

    /** The latest comment of each review thread whose author can push to the repository. */
    Set<Long> latestReviewCommentsByPushers(String pat, PullRequestRef pr)
    {
        String query = """
                query($owner:String!,$repo:String!,$number:Int!,$after:String) {
                  rateLimit { cost }
                  repository(owner:$owner,name:$repo) {
                    pullRequest(number:$number) {
                      reviewThreads(first:100,after:$after) {
                        nodes { comments(last:1) { nodes { databaseId pullRequestReview { authorCanPushToRepository } } } }
                        pageInfo { hasNextPage endCursor }
                      }
                    }
                  }
                }
                """;
        return translating(() -> {
            ImmutableSet.Builder<Long> latest = ImmutableSet.builder();
            forEachGraphQlPage(pat, pr, query, GitHubReviewThreadsResponse.class, response -> {
                GitHubReviewThreadsResponse.ReviewThreads threads = Optional.ofNullable(response)
                        .map(GitHubReviewThreadsResponse::data)
                        .map(GitHubReviewThreadsResponse.Data::repository)
                        .map(GitHubReviewThreadsResponse.Repository::pullRequest)
                        .map(GitHubReviewThreadsResponse.PullRequest::reviewThreads)
                        .orElse(null);
                if (threads == null) {
                    return null;
                }
                Optional.ofNullable(threads.nodes()).orElse(ImmutableList.of()).stream()
                        .flatMap(thread -> Optional.ofNullable(thread.comments()).map(GitHubReviewThreadsResponse.Comments::nodes).orElse(ImmutableList.of()).stream())
                        .filter(comment -> comment.databaseId() != null && comment.pullRequestReview() != null && comment.pullRequestReview().authorCanPushToRepository())
                        .forEach(comment -> latest.add(comment.databaseId()));
                return threads.pageInfo();
            });
            return latest.build();
        });
    }

    String findReviewThreadId(String pat, PullRequestRef pr, long rootCommentId)
    {
        return findReviewThreadIds(pat, pr, ImmutableSet.of(rootCommentId)).get(rootCommentId);
    }

    /** The thread of each root comment, in the order asked, from one scan of the pull request's threads. */
    Map<Long, String> findReviewThreadIds(String pat, PullRequestRef pr, Set<Long> rootCommentIds)
    {
        Map<Long, GitHubReviewThreadsResponse.Thread> threads = fetchReviewThreadsByRoot(pat, pr);
        Map<Long, String> found = new LinkedHashMap<>();
        for (long rootCommentId : rootCommentIds) {
            GitHubReviewThreadsResponse.Thread thread = threads.get(rootCommentId);
            if (thread == null || thread.id() == null) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "GitHub review thread was not found");
            }
            found.put(rootCommentId, thread.id());
        }
        return found;
    }

    private static PrTimelineEvent toReviewThreadEvent(List<GitHubReviewComment> thread, GitHubReviewThreadsResponse.Thread details, Map<String, Set<String>> viewerReactions)
    {
        GitHubReviewComment root = thread.getFirst();
        GitHubUser user = root.user();
        List<PrTimelineComment> replies = thread.stream()
                .map(comment -> toTimelineComment(comment, viewerReactions.get(comment.nodeId())))
                .collect(toImmutableList());
        // A returned GraphQL thread owns all location fields, including explicit nulls.
        return new PrTimelineEvent(
                root.id(),
                "review_thread",
                user == null ? null : user.login(),
                root.createdAt(),
                null,
                PrTimelinePayload.builder()
                        .actorAvatarUrl(user == null ? null : user.avatarUrl())
                        .actorBot(user != null && "Bot".equalsIgnoreCase(user.type()))
                        .htmlUrl(root.htmlUrl())
                        .path(details == null ? root.path() : details.path())
                        .diffHunk(root.diffHunk())
                        .line(details == null ? root.line() : details.line())
                        .originalLine(details == null ? root.originalLine() : details.originalLine())
                        .startLine(details == null ? root.startLine() : details.startLine())
                        .originalStartLine(details == null ? root.originalStartLine() : details.originalStartLine())
                        .side(details == null ? root.side() : details.diffSide())
                        .resolved(details != null && details.isResolved())
                        .outdated(details == null ? root.line() == null : details.isOutdated())
                        .comments(replies)
                        .build(),
                Optional.empty());
    }

    static PrTimelineEvent toReviewThreadEvent(GitHubReviewComment comment)
    {
        return toReviewThreadEvent(ImmutableList.of(comment), null, ImmutableMap.of());
    }

    /** A posted reply as one comment of its thread. */
    static PrTimelineComment toReplyComment(GitHubReviewComment comment)
    {
        return toTimelineComment(comment, null);
    }

    private static PrTimelineComment toTimelineComment(GitHubReviewComment comment, Set<String> viewerReactions)
    {
        GitHubUser user = comment.user();
        return new PrTimelineComment(
                comment.id(),
                user == null ? null : user.login(),
                user == null ? null : user.avatarUrl(),
                user != null && "Bot".equalsIgnoreCase(user.type()),
                comment.createdAt(),
                comment.body(),
                comment.htmlUrl(),
                comment.reviewId(),
                comment.inReplyToId(),
                toReactions(comment.reactions(), viewerReactions));
    }

    private static List<PrReaction> toReactions(GitHubReactions reactions, Set<String> viewerReactions)
    {
        if (reactions == null) {
            return ImmutableList.of();
        }
        Map<String, Integer> counts = new LinkedHashMap<>();
        counts.put("+1", reactions.plusOne());
        counts.put("-1", reactions.minusOne());
        counts.put("laugh", reactions.laugh());
        counts.put("hooray", reactions.hooray());
        counts.put("confused", reactions.confused());
        counts.put("heart", reactions.heart());
        counts.put("rocket", reactions.rocket());
        counts.put("eyes", reactions.eyes());
        return counts.entrySet().stream()
                .filter(entry -> entry.getValue() > 0)
                .map(entry -> new PrReaction(entry.getKey(), entry.getValue(), viewerReactions == null ? null : viewerReactions.contains(entry.getKey())))
                .collect(toImmutableList());
    }

    private record ViewerReactionsResponse(ViewerReactionsData data) {}

    private record ViewerReactionsData(List<ViewerReactionNode> nodes) {}

    private record ViewerReactionNode(String id, List<ViewerReactionGroup> reactionGroups) {}

    private record ViewerReactionGroup(String content, Boolean viewerHasReacted) {}

    private record GitHubIssueReactionsResponse(
            @JsonProperty("node_id") String nodeId,
            GitHubReactions reactions) {}

    private record GitHubReviewsResponse(Data data, List<JsonNode> errors)
            implements GitHubApiSupport.GraphQlReply
    {
        public record Data(Repository repository) {}

        public record Repository(PullRequest pullRequest) {}

        public record PullRequest(Reviews reviews) {}

        public record Reviews(List<Review> nodes, GitHubReviewThreadsResponse.PageInfo pageInfo) {}

        public record Review(Long databaseId, Boolean authorCanPushToRepository, List<ReactionGroup> reactionGroups) {}

        public record ReactionGroup(String content, Users users, Boolean viewerHasReacted) {}

        public record Users(int totalCount) {}
    }

    /** GitHub timeline fields consumed by ByteQuay. */
    private record GitHubTimelineEvent(
            Long id,
            @JsonProperty("node_id") String nodeId,
            String event,
            @JsonProperty("created_at") Instant createdAt,
            @JsonProperty("submitted_at") Instant submittedAt,
            GitHubUser actor,
            GitHubUser user,
            @JsonProperty("requested_reviewer") GitHubUser requestedReviewer,
            @JsonProperty("requested_team") Team requestedTeam,
            GitHubUser assignee,
            String body,
            String state,
            @JsonProperty("html_url") String htmlUrl,
            Author author,
            Author committer,
            Label label,
            Rename rename,
            Milestone milestone,
            Source source,
            String sha,
            String message,
            GitHubReactions reactions)
    {
        public record Team(String slug) {}

        public record Author(String name, Instant date) {}

        public record Label(String name, String color) {}

        public record Rename(String from, String to) {}

        public record Milestone(String title) {}

        public record Source(Issue issue) {}

        public record Issue(
                int number,
                String title,
                @JsonProperty("html_url") String htmlUrl) {}
    }}
