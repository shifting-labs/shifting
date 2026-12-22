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
import com.fasterxml.jackson.databind.JsonNode;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubApiSupport.GraphQlResponse;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubPullRequestReadClient.ReviewHistory;
import io.github.shiftinglabs.shifting.core.domain.PrMergeQueueRemoval;
import io.github.shiftinglabs.shifting.core.domain.PrReaction;
import io.github.shiftinglabs.shifting.core.domain.PrReviewState;
import io.github.shiftinglabs.shifting.core.domain.PrTimelineComment;
import io.github.shiftinglabs.shifting.core.domain.PrTimelineEvent;
import io.github.shiftinglabs.shifting.core.domain.PrTimelinePayload;
import io.github.shiftinglabs.shifting.core.domain.PullRequestRef;
import io.github.shiftinglabs.shifting.core.domain.StoredPrDetail;
import io.github.shiftinglabs.shifting.core.hosting.DiscussionProbe;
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
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static io.github.shiftinglabs.shifting.app.repository.github.GitHubApiSupport.get;
import static io.github.shiftinglabs.shifting.app.repository.github.GitHubApiSupport.graphql;
import static io.github.shiftinglabs.shifting.app.repository.github.GitHubApiSupport.graphqlData;
import static io.github.shiftinglabs.shifting.app.repository.github.GitHubApiSupport.translating;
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

    /** The REST reads behind each stored discussion section; the GraphQL reads only add to what these return. */
    private static final Map<String, String> DISCUSSION_SOURCES = ImmutableMap.of(
            StoredPrDetail.REVIEWS, "/repos/{owner}/{repo}/pulls/{number}/reviews",
            StoredPrDetail.TIMELINE, "/repos/{owner}/{repo}/issues/{number}/timeline",
            StoredPrDetail.COMMENTS, "/repos/{owner}/{repo}/issues/{number}/comments",
            StoredPrDetail.REVIEW_THREADS, "/repos/{owner}/{repo}/pulls/{number}/comments",
            StoredPrDetail.REACTIONS, "/repos/{owner}/{repo}/issues/{number}");

    /**
     * Sends each discussion source's stored ETag with one request for its first page, so an unchanged discussion costs
     * only 304s. An ETag is kept only for a source with room left on that page: rows added to a full page land on the
     * next one and leave page one, and its ETag, unchanged.
     */
    DiscussionProbe probeDiscussion(String pat, PullRequestRef pr, Map<String, String> etags)
    {
        ImmutableMap.Builder<String, String> fresh = ImmutableMap.builder();
        ImmutableSet.Builder<String> changed = ImmutableSet.builder();
        for (Map.Entry<String, String> source : DISCUSSION_SOURCES.entrySet()) {
            Optional<String> stored = Optional.ofNullable(etags.get(source.getKey()));
            RestClient.RequestHeadersSpec<?> request = get(gitHubRestClient, pat, uri -> uri.path(source.getValue())
                    .queryParam("per_page", GitHubPaginator.PAGE_SIZE)
                    .build(pr.owner(), pr.repo(), pr.number()));
            stored.ifPresent(etag -> request.header(HttpHeaders.IF_NONE_MATCH, etag));
            ResponseEntity<JsonNode> response = translating(() -> request.retrieve().toEntity(JsonNode.class));
            boolean notModified = stored.isPresent() && response.getStatusCode() == HttpStatus.NOT_MODIFIED;
            boolean roomLeft = notModified || Optional.ofNullable(response.getBody()).filter(body -> !body.isArray() || body.size() < GitHubPaginator.PAGE_SIZE).isPresent();
            if (!notModified) {
                changed.add(source.getKey());
            }
            Optional.ofNullable(response.getHeaders().getETag()).or(() -> notModified ? stored : Optional.empty())
                    .filter(etag -> roomLeft)
                    .ifPresent(etag -> fresh.put(source.getKey(), etag));
        }
        return new DiscussionProbe(changed.build(), fresh.buildOrThrow());
    }

    List<PrReaction> fetchPrDescriptionReactions(String pat, PullRequestRef pr)
    {
        Optional<GitHubIssueReactionsResponse> response = Optional.ofNullable(translating(() -> get(gitHubRestClient, pat, "/repos/{owner}/{repo}/issues/{number}",
                        pr.owner(), pr.repo(), pr.number())
                .retrieve()
                .body(GitHubIssueReactionsResponse.class)));
        if (response.isEmpty() || toReactions(response.orElseThrow().reactions(), Optional.empty()).isEmpty()) {
            return ImmutableList.of();
        }
        Optional<String> nodeId = response.orElseThrow().nodeId();
        Map<String, Set<String>> viewerReactions = fetchViewerReactions(pat, nodeId.stream().toList());
        return toReactions(response.orElseThrow().reactions(), nodeId.map(viewerReactions::get));
    }

    List<PrReviewState> fetchPrReviews(String pat, PullRequestRef pr) {
        return paginator.paginate(
                        pat,
                        "/repos/{owner}/{repo}/pulls/{number}/reviews",
                        new ParameterizedTypeReference<List<GitHubReview>>() {},
                        pr.owner(),
                        pr.repo(),
                        pr.number()).stream()
                .filter(review -> review.user().isPresent())
                .map(GitHubReview::toReviewState)
                .collect(toImmutableList());
    }

    /** Delivery checks need fresh, complete lists and the original REST anchors, without the viewer's reactions or current diff positions. */
    ReviewHistory fetchReviewHistory(String pat, PullRequestRef pr)
    {
        List<GitHubReview> reviews = paginator.paginateComplete(pat, DISCUSSION_SOURCES.get(StoredPrDetail.REVIEWS),
                new ParameterizedTypeReference<List<GitHubReview>>() {}, GitHubReview::id, pr.owner(), pr.repo(), pr.number());
        List<GitHubReviewComment> comments = paginator.paginateComplete(pat, DISCUSSION_SOURCES.get(StoredPrDetail.REVIEW_THREADS),
                new ParameterizedTypeReference<List<GitHubReviewComment>>() {}, GitHubReviewComment::id, pr.owner(), pr.repo(), pr.number());
        if (reviews.stream().anyMatch(review -> review.user().map(GitHubUser::login).isEmpty() || review.state() == null
                || (!"PENDING".equals(review.state()) && review.submittedAt() == null))
                || comments.stream().anyMatch(comment -> comment.user().map(GitHubUser::login).isEmpty() || comment.createdAt().isEmpty() || comment.body() == null)) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "GitHub returned incomplete review history");
        }
        return new ReviewHistory(reviews.stream().map(GitHubReview::toReviewState).collect(toImmutableList()),
                toReviewThreadEvents(comments, ImmutableMap.of(), ImmutableMap.of()));
    }

    List<PrTimelineEvent> fetchPrTimeline(String pat, PullRequestRef pr) {
        // GitHub returns timeline events oldest first, 100 a page. A long-lived pull request has more, and without paging its
        // newest activity would be dropped, so walk pages until a short one or the safety cap.
        List<GitHubTimelineEvent> events = paginator
                .paginate(pat, "/repos/{owner}/{repo}/issues/{number}/timeline",
                        new ParameterizedTypeReference<List<GitHubTimelineEvent>>() {}, pr.owner(), pr.repo(), pr.number());
        Map<String, PrMergeQueueRemoval> removals = new GitHubMergeQueueTimeline(graphQlRestClient).read(pat, events.stream()
                .filter(GitHubTimelineEvent::removedFromMergeQueue)
                .flatMap(event -> event.nodeId().stream()).distinct().toList());
        List<PrTimelineEvent> timeline = events.stream()
                .map(event -> {
                    PrTimelineEvent mapped = toTimelineEvent(event, pr.owner());
                    if (!event.removedFromMergeQueue()) {
                        return mapped;
                    }
                    return new PrTimelineEvent(mapped.remoteId(), mapped.event(), mapped.actor(), mapped.timestamp(), mapped.body(),
                            PrTimelinePayload.builder(mapped.payload()).mergeQueueRemoval(event.nodeId().map(removals::get).orElse(null)).build(), mapped.localEventKey());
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
        forEachGraphQlPage(pat, pr, query, GitHubReviewsResponse.class, data -> data.repository()
                .flatMap(GitHubReviewsResponse.Repository::pullRequest)
                .flatMap(GitHubReviewsResponse.PullRequest::reviews)
                .flatMap(reviews -> {
                    reviews.nodes().forEach(review -> review.databaseId().ifPresent(id -> out.put(id, review)));
                    return reviews.pageInfo();
                }));
        return ImmutableMap.copyOf(out);
    }

    /**
     * Walks a cursor-paginated GraphQL connection for one pull request:
     * posts {@code query} with {owner, repo, number, after} variables, hands
     * each answer's data to {@code page}, and follows {@code endCursor} until the
     * last page or a 50-page safety cap. {@code page} returns the
     * connection's page info, or empty to stop. An answer carrying GraphQL
     * errors fails with 502, since its data may be partial; other GitHub
     * errors propagate raw so each caller keeps its own translation or
     * fallback policy.
     */
    private <D> void forEachGraphQlPage(String pat, PullRequestRef pr, String query, Class<D> dataType, Function<D, Optional<GitHubReviewThreadsResponse.PageInfo>> page)
    {
        Optional<String> cursor = Optional.empty();
        for (int i = 0; i < 50; i++) {
            Map<String, Object> variables = new LinkedHashMap<>();
            variables.put("owner", pr.owner());
            variables.put("repo", pr.repo());
            variables.put("number", pr.number());
            // The first page asks with an explicit null cursor.
            variables.put("after", cursor.orElse(null));
            GraphQlResponse<D> response = graphqlData(graphql(graphQlRestClient, pat, query, variables), dataType);
            if (!response.errors().isEmpty()) {
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "GitHub could not read pull request #" + pr.number() + ": "
                        + response.errors().getFirst().message().orElse(""));
            }
            cursor = response.data().flatMap(page).filter(GitHubReviewThreadsResponse.PageInfo::hasNextPage).flatMap(GitHubReviewThreadsResponse.PageInfo::endCursor);
            if (cursor.isEmpty()) {
                break;
            }
        }
    }

    private Map<String, Set<String>> fetchViewerReactions(String pat, List<String> nodeIds)
    {
        List<String> ids = nodeIds.stream()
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
            GraphQlResponse<ViewerReactionsData> response;
            try {
                response = graphqlData(graphql(graphQlRestClient, pat, query, ImmutableMap.of("ids", batch)), ViewerReactionsData.class);
            }
            catch (RestClientException ignored) {
                continue;
            }
            // GitHub answers null for an id it cannot resolve, and a reaction state it cannot read leaves the node's selection unknown.
            response.data().map(ViewerReactionsData::nodes).orElse(ImmutableList.of()).stream().flatMap(Optional::stream)
                    .filter(node -> node.id().isPresent() && node.reactionGroups().filter(groups -> groups.stream().allMatch(ViewerReactionGroup::known)).isPresent())
                    .forEach(node -> out.put(node.id().orElseThrow(), node.reactionGroups().orElseThrow().stream().flatMap(Optional::stream)
                            .filter(group -> group.viewerHasReacted().orElseThrow())
                            .map(group -> reactionContent(group.content()))
                            .filter(content -> !content.isBlank())
                            .collect(ImmutableSet.toImmutableSet())));
        }
        return ImmutableMap.copyOf(out);
    }

    private static PrTimelineEvent withReview(PrTimelineEvent event, GitHubReviewsResponse.Review review)
    {
        List<PrReaction> reactions = review.reactionGroups().stream()
                .filter(group -> group.users().filter(users -> users.totalCount() > 0).isPresent())
                .map(group -> new PrReaction(reactionContent(group.content()), group.users().orElseThrow().totalCount(), group.viewerHasReacted()))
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

    private static String reactionContent(Optional<String> content)
    {
        return switch (content.orElse("")) {
            case "THUMBS_UP" -> "+1";
            case "THUMBS_DOWN" -> "-1";
            default -> content.orElse("").toLowerCase(Locale.ROOT);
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
                comments.stream().filter(comment -> !toReactions(comment.reactions(), Optional.empty()).isEmpty()).flatMap(comment -> comment.nodeId().stream()).toList());
        return comments.stream()
                .map(comment -> toCommentedTimelineEvent(comment, comment.nodeId().map(viewerReactions::get)))
                .collect(toImmutableList());
    }

    static PrTimelineEvent toCommentedTimelineEvent(GitHubIssueComment comment) {
        return toCommentedTimelineEvent(comment, Optional.empty());
    }

    private static PrTimelineEvent toCommentedTimelineEvent(GitHubIssueComment comment, Optional<Set<String>> viewerReactions)
    {
        Optional<GitHubUser> user = comment.user();
        return new PrTimelineEvent(
                comment.id(),
                "commented",
                user.map(GitHubUser::login).orElse(null),
                comment.createdAt(),
                comment.body(),
                PrTimelinePayload.builder()
                        .actorAvatarUrl(user.map(GitHubUser::avatarUrl).orElse(null))
                        .actorBot(user.filter(GitHubUser::bot).isPresent())
                        .htmlUrl(comment.htmlUrl())
                        .reactions(toReactions(comment.reactions(), viewerReactions))
                        .build(),
                Optional.empty());
    }

    private static PrTimelineEvent toTimelineEvent(GitHubTimelineEvent event, String owner)
    {
        String type = event.event().orElse("");
        Optional<String> actor = switch (type) {
            case "committed" -> event.author().map(GitHubTimelineEvent.Author::name);
            case "reviewed" -> event.user().map(GitHubUser::login);
            default -> event.actor().map(GitHubUser::login).or(() -> event.user().map(GitHubUser::login));
        };
        // GitHub's committed timeline row has no created_at; committer time keeps rewritten commits near their push.
        Instant timestamp = switch (type) {
            case "committed" -> event.committer().map(GitHubTimelineEvent.Author::date)
                    .or(() -> event.author().map(GitHubTimelineEvent.Author::date))
                    .orElse(null);
            case "reviewed" -> event.submittedAt();
            default -> event.createdAt();
        };
        boolean actorBot = event.actor().map(GitHubUser::type)
                .or(() -> event.user().map(GitHubUser::type))
                .map("Bot"::equalsIgnoreCase)
                .orElse(false);
        Optional<String> requestedTeam = event.requestedTeam().map(GitHubTimelineEvent.Team::slug).filter(slug -> !slug.isBlank()).map(slug -> owner + "/" + slug);
        // The other issue: the one that mentions this, or the sub-issue or parent it was tied to.
        Optional<GitHubTimelineEvent.Issue> source = event.source().map(GitHubTimelineEvent.Source::issue).or(event::subIssue).or(event::parentIssue);
        return new PrTimelineEvent(
                event.id(),
                event.event().orElse(null),
                actor.orElse(null),
                timestamp,
                event.body(),
                PrTimelinePayload.builder()
                        .actorAvatarUrl(event.actor().map(GitHubUser::avatarUrl).or(() -> event.user().map(GitHubUser::avatarUrl)).orElse(null))
                        .actorBot(actorBot)
                        .state(event.state())
                        .htmlUrl(event.htmlUrl())
                        .requestedReviewer(event.requestedReviewer().map(GitHubUser::login).or(() -> requestedTeam).orElse(null))
                        .assignee(event.assignee().map(GitHubUser::login).orElse(null))
                        .label(event.label().map(GitHubLabel::name).orElse(null))
                        .labelColor(event.label().map(GitHubLabel::color).orElse(null))
                        .renameFrom(event.rename().map(GitHubTimelineEvent.Rename::from).orElse(null))
                        .renameTo(event.rename().map(GitHubTimelineEvent.Rename::to).orElse(null))
                        .commitSha(event.sha())
                        .commitMessage(event.message())
                        .sourceTitle(source.map(GitHubTimelineEvent.Issue::title).orElse(null))
                        .sourceUrl(source.flatMap(GitHubTimelineEvent.Issue::url).orElse(null))
                        .sourceNumber(source.map(GitHubTimelineEvent.Issue::number).orElse(null))
                        .milestoneTitle(event.milestone().map(GitHubMilestone::title).orElse(null))
                        .reactions(toReactions(event.reactions(), Optional.empty()))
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
        Optional<GitHubUser> user = commit.author();
        Optional<GitHubPullRequestCommit.Commit> details = commit.commit();
        Optional<GitHubPullRequestCommit.Author> author = details.flatMap(GitHubPullRequestCommit.Commit::author);
        // A linked account names the actor even when its login is missing; only an unlinked commit falls back to the git author.
        String actor = user.isPresent() ? user.orElseThrow().login() : author.flatMap(GitHubPullRequestCommit.Author::name).orElse(null);
        return new PrTimelineEvent(
                null,
                "committed",
                actor,
                details.flatMap(GitHubPullRequestCommit.Commit::committer)
                        .flatMap(GitHubPullRequestCommit.Author::date)
                        .or(() -> author.flatMap(GitHubPullRequestCommit.Author::date))
                        .orElse(null),
                null,
                PrTimelinePayload.builder()
                        .actorAvatarUrl(user.map(GitHubUser::avatarUrl).orElse(null))
                        .actorBot(user.filter(GitHubUser::bot).isPresent())
                        .htmlUrl(commit.htmlUrl())
                        .commitSha(commit.sha())
                        .commitMessage(details.map(GitHubPullRequestCommit.Commit::message).orElse(null))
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
                comments.stream().filter(comment -> !toReactions(comment.reactions(), Optional.empty()).isEmpty()).flatMap(comment -> comment.nodeId().stream()).toList());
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
                .sorted(Comparator.comparing(comment -> comment.createdAt().orElse(Instant.EPOCH)))
                .forEach(comment -> {
                    long rootId = comment.inReplyToId().map(parent -> roots.getOrDefault(parent, parent)).orElse(comment.id());
                    roots.put(comment.id(), rootId);
                    grouped.computeIfAbsent(rootId, ignored -> new ArrayList<>()).add(comment);
                });
        return grouped.values().stream()
                .map(thread -> toReviewThreadEvent(thread, Optional.ofNullable(threadsByRoot.get(thread.getFirst().id())), viewerReactions))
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
                        nodes { id isResolved isOutdated path line originalLine startLine originalStartLine diffSide startDiffSide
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
            forEachGraphQlPage(pat, pr, query, GitHubReviewThreadsResponse.class, data -> data.reviewThreads().flatMap(threads -> {
                for (GitHubReviewThreadsResponse.Thread thread : threads.nodes()) {
                    thread.comments().stream().flatMap(comments -> comments.nodes().stream())
                            .flatMap(comment -> comment.databaseId().stream())
                            .findFirst()
                            .ifPresent(rootId -> threadsByRoot.put(rootId, thread));
                }
                return threads.pageInfo();
            }));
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
            forEachGraphQlPage(pat, pr, query, GitHubReviewThreadsResponse.class, data -> data.reviewThreads().flatMap(threads -> {
                threads.nodes().stream()
                        .flatMap(thread -> thread.comments().stream().flatMap(comments -> comments.nodes().stream()))
                        .filter(comment -> comment.pullRequestReview().filter(GitHubReviewThreadsResponse.Review::authorCanPushToRepository).isPresent())
                        .forEach(comment -> comment.databaseId().ifPresent(latest::add));
                return threads.pageInfo();
            }));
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
            found.put(rootCommentId, Optional.ofNullable(threads.get(rootCommentId)).flatMap(GitHubReviewThreadsResponse.Thread::id)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "GitHub review thread was not found")));
        }
        return found;
    }

    private static PrTimelineEvent toReviewThreadEvent(List<GitHubReviewComment> thread, Optional<GitHubReviewThreadsResponse.Thread> details,
            Map<String, Set<String>> viewerReactions)
    {
        GitHubReviewComment root = thread.getFirst();
        Optional<GitHubUser> user = root.user();
        List<PrTimelineComment> replies = thread.stream()
                .map(comment -> toTimelineComment(comment, comment.nodeId().map(viewerReactions::get)))
                .collect(toImmutableList());
        // A returned GraphQL thread owns all location fields, including explicit nulls.
        return new PrTimelineEvent(
                root.id(),
                "review_thread",
                user.map(GitHubUser::login).orElse(null),
                root.createdAt().orElse(null),
                null,
                PrTimelinePayload.builder()
                        .actorAvatarUrl(user.map(GitHubUser::avatarUrl).orElse(null))
                        .actorBot(user.filter(GitHubUser::bot).isPresent())
                        .htmlUrl(root.htmlUrl())
                        .path(details.map(GitHubReviewThreadsResponse.Thread::path).orElse(root.path()).orElse(null))
                        .diffHunk(root.diffHunk())
                        .line(details.map(GitHubReviewThreadsResponse.Thread::line).orElse(root.line()).orElse(null))
                        .originalLine(details.map(GitHubReviewThreadsResponse.Thread::originalLine).orElse(root.originalLine()).orElse(null))
                        .startLine(details.map(GitHubReviewThreadsResponse.Thread::startLine).orElse(root.startLine()).orElse(null))
                        .originalStartLine(details.map(GitHubReviewThreadsResponse.Thread::originalStartLine).orElse(root.originalStartLine()).orElse(null))
                        .side(details.map(GitHubReviewThreadsResponse.Thread::diffSide).orElse(root.side()).orElse(null))
                        .startSide(details.map(GitHubReviewThreadsResponse.Thread::startDiffSide).orElse(root.startSide()).orElse(null))
                        .resolved(details.map(GitHubReviewThreadsResponse.Thread::isResolved).orElse(false))
                        .outdated(details.map(GitHubReviewThreadsResponse.Thread::isOutdated).orElse(root.line().isEmpty()))
                        .comments(replies)
                        .build(),
                Optional.empty());
    }

    static PrTimelineEvent toReviewThreadEvent(GitHubReviewComment comment)
    {
        return toReviewThreadEvent(ImmutableList.of(comment), Optional.empty(), ImmutableMap.of());
    }

    /** A posted reply as one comment of its thread. */
    static PrTimelineComment toReplyComment(GitHubReviewComment comment)
    {
        return toTimelineComment(comment, Optional.empty());
    }

    private static PrTimelineComment toTimelineComment(GitHubReviewComment comment, Optional<Set<String>> viewerReactions)
    {
        Optional<GitHubUser> user = comment.user();
        return new PrTimelineComment(
                comment.id(),
                user.map(GitHubUser::login).orElse(null),
                user.map(GitHubUser::avatarUrl).orElse(null),
                user.filter(GitHubUser::bot).isPresent(),
                comment.createdAt().orElse(null),
                comment.body(),
                comment.htmlUrl(),
                comment.reviewId(),
                comment.inReplyToId().orElse(null),
                toReactions(comment.reactions(), viewerReactions));
    }

    /** Counts above zero; the viewer's own reaction is known only when {@code viewerReactions} was read. */
    private static List<PrReaction> toReactions(Optional<GitHubReactions> reactions, Optional<Set<String>> viewerReactions)
    {
        if (reactions.isEmpty()) {
            return ImmutableList.of();
        }
        GitHubReactions counts = reactions.orElseThrow();
        Map<String, Integer> byContent = new LinkedHashMap<>();
        byContent.put("+1", counts.plusOne());
        byContent.put("-1", counts.minusOne());
        byContent.put("laugh", counts.laugh());
        byContent.put("hooray", counts.hooray());
        byContent.put("confused", counts.confused());
        byContent.put("heart", counts.heart());
        byContent.put("rocket", counts.rocket());
        byContent.put("eyes", counts.eyes());
        return byContent.entrySet().stream()
                .filter(entry -> entry.getValue() > 0)
                .map(entry -> new PrReaction(entry.getKey(), entry.getValue(), viewerReactions.map(selected -> selected.contains(entry.getKey())).orElse(null)))
                .collect(toImmutableList());
    }

    private record ViewerReactionsData(List<Optional<ViewerReactionNode>> nodes)
    {
        private ViewerReactionsData
        {
            nodes = Optional.ofNullable(nodes).map(ImmutableList::copyOf).orElse(ImmutableList.of());
        }
    }

    /** Groups are absent when the node cannot take reactions, which is not the same as having none. */
    private record ViewerReactionNode(Optional<String> id, Optional<List<Optional<ViewerReactionGroup>>> reactionGroups) {}

    private record ViewerReactionGroup(Optional<String> content, Optional<Boolean> viewerHasReacted)
    {
        static boolean known(Optional<ViewerReactionGroup> group)
        {
            return group.flatMap(ViewerReactionGroup::viewerHasReacted).isPresent();
        }
    }

    private record GitHubIssueReactionsResponse(
            @JsonProperty("node_id") Optional<String> nodeId,
            Optional<GitHubReactions> reactions) {}

    private record GitHubReviewsResponse(Optional<Repository> repository)
    {
        public record Repository(Optional<PullRequest> pullRequest) {}

        public record PullRequest(Optional<Reviews> reviews) {}

        public record Reviews(List<Review> nodes, Optional<GitHubReviewThreadsResponse.PageInfo> pageInfo)
        {
            public Reviews
            {
                nodes = Optional.ofNullable(nodes).map(ImmutableList::copyOf).orElse(ImmutableList.of());
            }
        }

        public record Review(Optional<Long> databaseId, Boolean authorCanPushToRepository, List<ReactionGroup> reactionGroups)
        {
            public Review
            {
                reactionGroups = Optional.ofNullable(reactionGroups).map(ImmutableList::copyOf).orElse(ImmutableList.of());
            }
        }

        public record ReactionGroup(Optional<String> content, Optional<Users> users, Boolean viewerHasReacted) {}

        public record Users(int totalCount) {}
    }

    /** GitHub timeline fields consumed by Shifting. */
    private record GitHubTimelineEvent(
            Long id,
            @JsonProperty("node_id") Optional<String> nodeId,
            Optional<String> event,
            @JsonProperty("created_at") Instant createdAt,
            @JsonProperty("submitted_at") Instant submittedAt,
            Optional<GitHubUser> actor,
            Optional<GitHubUser> user,
            @JsonProperty("requested_reviewer") Optional<GitHubUser> requestedReviewer,
            @JsonProperty("requested_team") Optional<Team> requestedTeam,
            Optional<GitHubUser> assignee,
            String body,
            String state,
            @JsonProperty("html_url") String htmlUrl,
            Optional<Author> author,
            Optional<Author> committer,
            Optional<GitHubLabel> label,
            Optional<Rename> rename,
            Optional<GitHubMilestone> milestone,
            Optional<Source> source,
            @JsonProperty("sub_issue") Optional<Issue> subIssue,
            @JsonProperty("parent_issue") Optional<Issue> parentIssue,
            String sha,
            String message,
            Optional<GitHubReactions> reactions)
    {
        boolean removedFromMergeQueue()
        {
            return event.filter("removed_from_merge_queue"::equals).isPresent();
        }

        public record Team(String slug) {}

        public record Author(String name, Instant date) {}

        public record Rename(String from, String to) {}

        public record Source(Issue issue) {}

        public record Issue(
                int number,
                String title,
                @JsonProperty("html_url") Optional<String> htmlUrl,
                Optional<Repository> repository)
        {
            /** GitHub leaves the page's address out of a sub-issue or parent, and names only its repository's. */
            Optional<String> url()
            {
                return htmlUrl.or(() -> repository.map(found -> found.htmlUrl() + "/issues/" + number));
            }

            public record Repository(@JsonProperty("html_url") String htmlUrl) {}
        }
    }
}
