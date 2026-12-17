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
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.agent.core.RepositoryIdentity;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubApiSupport.GraphQlResponse;
import io.github.shiftinglabs.shifting.core.ci.CiDeliveryChecks;
import io.github.shiftinglabs.shifting.core.domain.DiffCommit;
import io.github.shiftinglabs.shifting.core.domain.DiffFile;
import io.github.shiftinglabs.shifting.core.domain.DiffFileContent;
import io.github.shiftinglabs.shifting.core.domain.FetchedPullRequest;
import io.github.shiftinglabs.shifting.core.domain.MergedPullRequest;
import io.github.shiftinglabs.shifting.core.domain.PrReaction;
import io.github.shiftinglabs.shifting.core.domain.PrReviewState;
import io.github.shiftinglabs.shifting.core.domain.PrTimelineEvent;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.domain.PullRequestHistoryPage;
import io.github.shiftinglabs.shifting.core.domain.PullRequestIdentity;
import io.github.shiftinglabs.shifting.core.domain.PullRequestRef;
import io.github.shiftinglabs.shifting.core.domain.RepoRef;
import io.github.shiftinglabs.shifting.core.domain.RepoUser;
import io.github.shiftinglabs.shifting.core.hosting.DiscoveryPage;
import io.github.shiftinglabs.shifting.core.hosting.DiscussionProbe;
import io.github.shiftinglabs.shifting.core.hosting.PullRequestAssociation;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.util.UriComponentsBuilder;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.base.Preconditions.checkState;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableMap.toImmutableMap;
import static io.github.shiftinglabs.shifting.app.repository.github.GitHubApiSupport.get;
import static io.github.shiftinglabs.shifting.app.repository.github.GitHubApiSupport.graphql;
import static io.github.shiftinglabs.shifting.app.repository.github.GitHubApiSupport.graphqlData;
import static io.github.shiftinglabs.shifting.app.repository.github.GitHubApiSupport.presentNodes;
import static io.github.shiftinglabs.shifting.app.repository.github.GitHubApiSupport.requireBody;
import static io.github.shiftinglabs.shifting.app.repository.github.GitHubApiSupport.requirePat;
import static io.github.shiftinglabs.shifting.app.repository.github.GitHubApiSupport.toReadableException;
import static io.github.shiftinglabs.shifting.app.repository.github.GitHubApiSupport.translating;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkSha;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkText;
import static io.github.shiftinglabs.shifting.core.domain.Checks.isSha;
import static io.github.shiftinglabs.shifting.core.domain.PullRequest.Origin.AUTHORED;
import static io.github.shiftinglabs.shifting.core.domain.PullRequest.Origin.REVIEW_REQUESTED;
import static java.util.Objects.requireNonNull;

@Component
public class GitHubPullRequestReadClient
{
    private static final int MAX_CODE_SNIPPET_BYTES = 1024 * 1024;
    // Only what a list row keeps: a REST search page carries every description, user and milestone, about thirteen times the bytes.
    private static final String SEARCH = """
            query($q:String!,$first:Int!,$after:String) { search(type:ISSUE,query:$q,first:$first,after:$after) {
              pageInfo { hasNextPage endCursor }
              nodes { ... on PullRequest { databaseId:fullDatabaseId number title url createdAt updatedAt closedAt mergedAt state isDraft
                author { login } repository { nameWithOwner } labels(first:100) { nodes { name color } } } }
            } }
            """;
    private final RestClient gitHubRestClient;
    private final RestClient graphQlRestClient;
    private final GitHubPaginator paginator;
    private final GitHubDeliveryChecks deliveryChecks;
    private final GitHubDiscussionReader discussions;

    public GitHubPullRequestReadClient(RestClient gitHubRestClient, @Qualifier("gitHubGraphQLRestClient") RestClient graphQlRestClient)
    {
        this.gitHubRestClient = requireNonNull(gitHubRestClient, "gitHubRestClient is null");
        this.graphQlRestClient = requireNonNull(graphQlRestClient, "graphQlRestClient is null");
        this.paginator = new GitHubPaginator(gitHubRestClient);
        this.deliveryChecks = new GitHubDeliveryChecks(gitHubRestClient, graphQlRestClient);
        this.discussions = new GitHubDiscussionReader(gitHubRestClient, graphQlRestClient, paginator);
    }

    private static final String REPOS_SEGMENT = "/repos/";

    public CiDeliveryChecks fetchDeliveryChecks(String pat, PullRequestRef pullRequest)
    {
        return deliveryChecks.fetchDeliveryChecks(pat, pullRequest);
    }

    public DiscussionProbe probeDiscussion(String pat, PullRequestRef pr, Map<String, String> etags)
    {
        return discussions.probeDiscussion(pat, pr, etags);
    }

    public List<PrReaction> fetchPrDescriptionReactions(String pat, PullRequestRef pr)
    {
        return discussions.fetchPrDescriptionReactions(pat, pr);
    }

    public List<PrReviewState> fetchPrReviews(String pat, PullRequestRef pr)
    {
        return discussions.fetchPrReviews(pat, pr);
    }

    public ReviewHistory fetchReviewHistory(String pat, PullRequestRef pr)
    {
        requirePat(pat);
        return discussions.fetchReviewHistory(pat, pr);
    }

    public record ReviewHistory(List<PrReviewState> reviews, List<PrTimelineEvent> threads)
    {
        public ReviewHistory
        {
            reviews = ImmutableList.copyOf(reviews);
            threads = ImmutableList.copyOf(threads);
        }
    }

    public List<PrTimelineEvent> fetchPrTimeline(String pat, PullRequestRef pr)
    {
        return discussions.fetchPrTimeline(pat, pr);
    }

    public List<PrTimelineEvent> fetchPrIssueComments(String pat, PullRequestRef pr)
    {
        return discussions.fetchPrIssueComments(pat, pr);
    }

    public List<PrTimelineEvent> fetchPrCommits(String pat, PullRequestRef pr)
    {
        return discussions.fetchPrCommits(pat, pr);
    }

    public List<PrTimelineEvent> fetchPrReviewThreads(String pat, PullRequestRef pr)
    {
        return discussions.fetchPrReviewThreads(pat, pr);
    }

    public List<PrTimelineEvent> fetchReviewComments(String pat, PullRequestRef pr, long reviewId)
    {
        return discussions.fetchReviewComments(pat, pr, reviewId);
    }

    public Set<Long> latestReviewCommentsByPushers(String pat, PullRequestRef pr)
    {
        return discussions.latestReviewCommentsByPushers(pat, pr);
    }

    public String findReviewThreadId(String pat, PullRequestRef pr, long rootCommentId)
    {
        return discussions.findReviewThreadId(pat, pr, rootCommentId);
    }

    public Map<Long, String> findReviewThreadIds(String pat, PullRequestRef pr, Set<Long> rootCommentIds)
    {
        return discussions.findReviewThreadIds(pat, pr, rootCommentIds);
    }

    /** Reads all PR states for an exact fork or same-repository head, retaining different base branches. */
    public List<PullRequestIdentity> fetchPullRequestIdentities(String pat, RepoRef baseRepository, RepoRef headRepository, String headBranch)
    {
        requirePat(pat);
        requireNonNull(baseRepository, "baseRepository is null");
        requireNonNull(headRepository, "headRepository is null");
        requireNonNull(headBranch, "headBranch is null");
        ImmutableList.Builder<PullRequestIdentity> result = ImmutableList.builder();
        boolean complete = GitHubPaginator.forEachPage(50, page -> requireBody(translating(() -> get(gitHubRestClient, pat, uri -> uri.path("/repos/{owner}/{repo}/pulls")
                    .queryParam("state", "all")
                    .queryParam("head", "{head}")
                    .queryParam("per_page", GitHubPaginator.PAGE_SIZE)
                    .queryParam("page", page)
                    .build(baseRepository.owner(), baseRepository.repo(), headRepository.owner() + ":" + headBranch))
                    .retrieve()
                    .body(new ParameterizedTypeReference<List<PublicationPullRequest>>() {})), "GitHub returned no pull-request identity response"), rows -> {
                for (PublicationPullRequest row : rows) {
                    PullRequestIdentity identity = publicationIdentity(row, baseRepository);
                    if (!identity.headRepository().fullName().equalsIgnoreCase(headRepository.fullName()) || !identity.headBranch().equals(headBranch)) {
                        throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "GitHub returned another pull-request head");
                    }
                    result.add(identity);
                }
            });
        if (!complete) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Pull-request identity results exceeded the pagination limit");
        }
        return result.build();
    }

    public PullRequestIdentity fetchPullRequestIdentity(String pat, PullRequestRef pullRequest)
    {
        requirePat(pat);
        requireNonNull(pullRequest, "pullRequest is null");
        PublicationPullRequest response = readPublication(pat, pullRequest);
        PullRequestIdentity identity = publicationIdentity(response, RepoRef.of(pullRequest.owner(), pullRequest.repo()));
        checkState(identity.pullRequest().equals(pullRequest), "GitHub returned another pull request");
        return identity;
    }

    /** Fresh merge evidence and the complete original PR sequence, never cached commit-to-PR grouping. */
    public MergedPullRequest fetchMergedPullRequest(String pat, PullRequestRef pullRequest)
    {
        requirePat(pat);
        requireNonNull(pullRequest, "pullRequest is null");
        PublicationPullRequest before = readPublication(pat, pullRequest);
        PullRequestIdentity identity = publicationIdentity(before, RepoRef.of(pullRequest.owner(), pullRequest.repo()));
        checkState(identity.pullRequest().equals(pullRequest), "GitHub returned another pull request");
        checkState(identity.state() == PullRequestIdentity.State.MERGED && Boolean.TRUE.equals(before.merged()), "The pull request is not verified merged");
        checkState(before.mergeCommitSha() != null, "GitHub omitted the landed commit");
        checkSha(before.mergeCommitSha(), "GitHub merge commit");
        checkState(before.base().repo().id() > 0, "GitHub omitted the base repository ID");
        // GitHub's PR commits endpoint is capped at 250, including when pagination succeeds.
        checkState(before.commits() != null && before.commits() > 0 && before.commits() <= 250, "The complete pull-request commit list is unavailable (supported limit: 250)");
        ImmutableList.Builder<String> commits = ImmutableList.builder();
        for (int offset = 0; offset < before.commits(); offset += GitHubPaginator.PAGE_SIZE) {
            List<GitHubPullRequestCommit> page = paginator.fetchPage(pat, "/repos/{owner}/{repo}/pulls/{number}/commits",
                    new ParameterizedTypeReference<List<GitHubPullRequestCommit>>() {}, offset / GitHubPaginator.PAGE_SIZE + 1,
                    pullRequest.owner(), pullRequest.repo(), pullRequest.number());
            checkState(page.size() == Math.min(GitHubPaginator.PAGE_SIZE, before.commits() - offset), "GitHub returned an incomplete pull-request commit list");
            for (GitHubPullRequestCommit commit : page) {
                checkState(commit != null && commit.sha() != null, "GitHub omitted a pull-request commit");
                checkSha(commit.sha(), "GitHub pull-request commit");
                commits.add(commit.sha());
            }
        }
        List<String> sequence = commits.build();
        checkState(ImmutableSet.copyOf(sequence).size() == sequence.size(), "GitHub returned duplicate pull-request commits");
        checkState(sequence.getLast().equals(identity.headSha()), "GitHub's commit list does not end at the pull-request head");
        checkState(before.equals(readPublication(pat, pullRequest)), "The pull request changed while its merge evidence was being read");
        return new MergedPullRequest(identity, before.base().repo().id(), before.mergedAt(), before.mergeCommitSha(), sequence);
    }

    /** Merged pull requests that contain {@code sha}; a full page fails, because the rest of the list is unknown. */
    public List<PullRequestAssociation> fetchMergedPullRequestsWithCommit(String pat, RepoRef repository, String sha)
    {
        requirePat(pat);
        requireNonNull(repository, "repository is null");
        requireNonNull(sha, "sha is null");
        List<CommitPullRequest> candidates = requireBody(translating(() -> get(gitHubRestClient, pat, uri -> uri.path("/repos/{owner}/{repo}/commits/{sha}/pulls")
                .queryParam("per_page", GitHubPaginator.PAGE_SIZE)
                .build(repository.owner(), repository.repo(), sha))
                .retrieve()
                .body(new ParameterizedTypeReference<List<CommitPullRequest>>() {})), "GitHub returned no commit pull-request response");
        checkState(candidates.size() < GitHubPaginator.PAGE_SIZE, "GitHub's commit pull-request list reached the page limit");
        return candidates.stream()
                .filter(candidate -> candidate.mergedAt() != null && candidate.base() != null)
                .map(candidate -> new PullRequestAssociation(candidate.number(), Optional.ofNullable(candidate.title()).orElse(""),
                        Optional.ofNullable(candidate.htmlUrl()).orElse(""), candidate.base().ref(), candidate.mergedAt()))
                .collect(toImmutableList());
    }

    private record CommitPullRequest(int number, String title, @JsonProperty("html_url") String htmlUrl, @JsonProperty("merged_at") String mergedAt, CommitPullRequestBase base) {}

    private record CommitPullRequestBase(String ref) {}

    private PublicationPullRequest readPublication(String pat, PullRequestRef pullRequest)
    {
        return requireBody(translating(() -> get(gitHubRestClient, pat, "/repos/{owner}/{repo}/pulls/{number}",
                pullRequest.owner(), pullRequest.repo(), pullRequest.number()).retrieve().body(PublicationPullRequest.class)),
                "GitHub returned no pull-request merge evidence");
    }

    private static PullRequestIdentity publicationIdentity(PublicationPullRequest row, RepoRef expectedBase)
    {
        try {
            requireNonNull(row, "pull request is null");
            RepoRef headRepository = publicationRepository(row.head().repo());
            RepoRef baseRepository = publicationRepository(row.base().repo());
            checkState(baseRepository.fullName().equalsIgnoreCase(expectedBase.fullName()), "GitHub returned another base repository");
            checkState(row.number() > 0 && row.draft() != null, "GitHub omitted pull-request identity facts");
            checkState(row.mergedAt() == null || "closed".equals(row.state()), "GitHub returned inconsistent pull-request state");
            checkState(isSha(row.head().sha()) && isSha(row.base().sha()), "GitHub returned an invalid pull-request revision");
            PullRequestIdentity.State state = switch (row.state()) {
                case "open" -> PullRequestIdentity.State.OPEN;
                case "closed" -> row.mergedAt() == null ? PullRequestIdentity.State.CLOSED : PullRequestIdentity.State.MERGED;
                default -> throw new IllegalStateException("GitHub returned an unknown pull-request state");
            };
            return new PullRequestIdentity(
                    PullRequestRef.of(baseRepository.owner(), baseRepository.repo(), row.number()), row.htmlUrl(),
                    headRepository, row.head().ref(), row.head().sha(), baseRepository, row.base().ref(), row.base().sha(),
                    state, row.draft(), row.user().login());
        }
        catch (IllegalArgumentException | IllegalStateException | NullPointerException invalid) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "GitHub pull-request identity could not be verified", invalid);
        }
    }

    private static RepoRef publicationRepository(PublicationRepository repository)
    {
        RepositoryIdentity identity = RepositoryIdentity.valueOf(repository.fullName());
        return RepoRef.of(identity.owner(), identity.name());
    }

    private record PublicationPullRequest(
            int number,
            @JsonProperty("html_url") String htmlUrl,
            String state,
            @JsonProperty("merged_at") Instant mergedAt,
            Boolean merged,
            @JsonProperty("merge_commit_sha") String mergeCommitSha,
            Integer commits,
            Boolean draft,
            PublicationBranch head,
            PublicationBranch base,
            PublicationUser user) {}

    private record PublicationBranch(String ref, String sha, PublicationRepository repo) {}

    private record PublicationRepository(long id, @JsonProperty("full_name") String fullName) {}

    private record PublicationUser(String login) {}

    private record GitHubTeam(String slug) {}

    public List<RepoUser> fetchAssignableUsers(String pat, RepoRef repo)
    {
        return fetchAssignableRepositoryUsers(pat, repo).stream()
                .map(user -> new RepoUser(user.login(), user.avatarUrl(), user.bot()))
                .collect(toImmutableList());
    }

    public List<GitHubRepositoryUser> fetchAssignableRepositoryUsers(String pat, RepoRef repo)
    {
        requirePat(pat);
        return paginator.paginate(pat, "/repos/{owner}/{repo}/assignees", new ParameterizedTypeReference<List<GitHubAssignableUser>>() {}, repo.owner(), repo.repo()).stream()
                .filter(user -> user.id() > 0
                        && user.login() != null && !user.login().isBlank()
                        && user.avatarUrl() != null && !user.avatarUrl().isBlank())
                .map(user -> new GitHubRepositoryUser(user.id(), user.login(), user.avatarUrl(), "Bot".equalsIgnoreCase(user.type()) || user.login().endsWith("[bot]")))
                .collect(toImmutableList());
    }

    /** A personal account has no teams; GitHub answers its teams list with 404. */
    public List<String> fetchOrganizationTeams(String pat, String organization)
    {
        requirePat(pat);
        try {
            return paginator.paginate(pat, "/orgs/{org}/teams", new ParameterizedTypeReference<List<GitHubTeam>>() {}, organization).stream()
                    .map(GitHubTeam::slug)
                    .filter(slug -> slug != null && !slug.isBlank())
                    .map(slug -> organization + "/" + slug)
                    .collect(toImmutableList());
        }
        catch (ResponseStatusException e) {
            if (e.getStatusCode() == HttpStatus.NOT_FOUND) {
                return ImmutableList.of();
            }
            throw e;
        }
    }

    public PullRequestHistoryPage searchPullRequestsPaged(String pat, String query, int page, int perPage) {
        return searchPullRequestsPaged(pat, query, "updated", page, perPage);
    }

    public PullRequestHistoryPage searchPullRequestsPaged(String pat, String query, String sort, int page, int perPage) {
        requirePat(pat);
        int safePage = Math.max(1, page);
        int safePerPage = Math.clamp(perPage, 1, 100);
        GitHubSearchResponse response = translating(() ->
                get(gitHubRestClient, pat, uri -> uri.path("/search/issues")
                        .queryParam("q", query)
                        .queryParam("per_page", safePerPage)
                        .queryParam("page", safePage)
                        .queryParam("sort", sort)
                        .queryParam("order", "desc")
                        .build())
                        .retrieve()
                        .body(GitHubSearchResponse.class));
        if (response == null || response.items() == null || Boolean.TRUE.equals(response.incompleteResults())) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "GitHub returned incomplete pull request search results");
        }
        PullRequest.Origin origin = query.contains("review-requested") ? REVIEW_REQUESTED : AUTHORED;
        List<FetchedPullRequest> items =
                response.items().stream()
                        .map(item -> toPullRequest(item, origin))
                        .collect(toImmutableList());
        // Report remaining results honestly; discovery handles GitHub's search ceiling without pruning omissions.
        int loadedSoFar = (safePage - 1) * safePerPage + items.size();
        boolean hasMore =
                items.size() == safePerPage
                        && loadedSoFar < response.totalCount();
        return new PullRequestHistoryPage(items, hasMore);
    }

    /** Pull requests a search finds, most recently updated first; {@code after} is the previous page's cursor. */
    public DiscoveryPage searchPullRequests(String pat, String query, Optional<String> after, int first)
    {
        requirePat(pat);
        checkArgument(first > 0 && first <= 100, "first must be between 1 and 100");
        Map<String, Object> variables = new HashMap<>();
        variables.put("q", query + " sort:updated-desc");
        variables.put("first", first);
        after.ifPresent(cursor -> variables.put("after", cursor));
        GraphQlResponse<SearchData> response = translating(() -> graphqlData(graphql(graphQlRestClient, pat, SEARCH, variables), SearchData.class));
        // A partial answer would hide every request it left out, so only a complete one counts.
        Search search = response.data().filter(ignored -> response.errors().isEmpty()).map(SearchData::search)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_GATEWAY, "GitHub returned incomplete pull request search results"));
        PullRequest.Origin origin = query.contains("review-requested") ? REVIEW_REQUESTED : AUTHORED;
        List<FetchedPullRequest> items = presentNodes(search.nodes()).stream().map(node -> toPullRequest(node, origin)).collect(toImmutableList());
        return new DiscoveryPage(items, search.pageInfo().hasNextPage() ? search.pageInfo().endCursor() : Optional.empty());
    }

    private static FetchedPullRequest toPullRequest(SearchNode node, PullRequest.Origin origin)
    {
        List<SearchLabel> labels = node.labels().map(SearchLabels::nodes).map(GitHubApiSupport::presentNodes).orElse(ImmutableList.of());
        // Search reports a merged pull request as closed with its merge time, as the REST search did.
        String state = "OPEN".equals(node.state()) ? "open" : "closed";
        return new FetchedPullRequest(
                Long.parseLong(node.databaseId()),
                node.repository().nameWithOwner(),
                node.number(),
                node.title(),
                node.author().map(SearchUser::login).orElse(null),
                node.url(),
                node.createdAt(),
                node.updatedAt(),
                origin,
                labels.stream().map(SearchLabel::name).collect(toImmutableList()),
                labels.stream().collect(toImmutableMap(SearchLabel::name, SearchLabel::color, (first, second) -> first)),
                node.isDraft(),
                state,
                node.closedAt().orElse(null),
                node.mergedAt().orElse(null),
                ImmutableList.of(),
                null,
                null,
                null);
    }

    private record SearchData(Search search) {}

    private record Search(SearchPage pageInfo, List<SearchNode> nodes) {}

    private record SearchPage(boolean hasNextPage, Optional<String> endCursor) {}

    private record SearchNode(String databaseId, int number, String title, String url, Instant createdAt, Instant updatedAt, Optional<Instant> closedAt,
            Optional<Instant> mergedAt, String state, boolean isDraft, Optional<SearchUser> author, SearchRepository repository, Optional<SearchLabels> labels) {}

    private record SearchUser(String login) {}

    private record SearchRepository(String nameWithOwner) {}

    private record SearchLabels(List<SearchLabel> nodes) {}

    private record SearchLabel(String name, String color) {}

    // ── Pull request detail ───────────────────────────────────────────────────

    /**
     * Re-reads the default diff only when GitHub says it changed. {@code stored}
     * is the copy the caller already holds; its size decides whether the ETag
     * can be trusted, since the ETag only covers the first page.
     */
    public ConditionalList<DiffFile> fetchPrDiffFiles(String pat, PullRequestRef pr, List<DiffFile> stored, Optional<String> etag)
    {
        return translating(() -> paginator.paginateConditional(
                        pat,
                        "/repos/{owner}/{repo}/pulls/{number}/files",
                        new ParameterizedTypeReference<List<GitHubPullRequestFileWithPatch>>() {},
                        etagCoveringOnePage(stored, etag),
                        pr.owner(),
                        pr.repo(),
                        pr.number())
                .map(GitHubPullRequestReadClient::toDiffFiles));
    }

    /**
     * A stored ETag comes from page one alone. Withhold it once the stored copy
     * needs a second page, or a change past page one leaves page one
     * byte-identical and the stale copy is kept forever.
     */
    private static Optional<String> etagCoveringOnePage(List<?> stored, Optional<String> etag)
    {
        return stored.size() <= GitHubPaginator.PAGE_SIZE ? etag : Optional.empty();
    }

    public List<DiffFile> fetchPrDiffFiles(String pat, PullRequestRef pr, String baseSha, String headSha)
    {
        requirePat(pat);
        if (baseSha == null || baseSha.isBlank() || headSha == null || headSha.isBlank()) {
            return fetchPrDiffFiles(pat, pr, ImmutableList.of(), Optional.empty()).orElse(ImmutableList.of());
        }
        GitHubCompareResponse response = translating(() -> get(gitHubRestClient, pat, "/repos/{owner}/{repo}/compare/{base}...{head}", pr.owner(), pr.repo(), baseSha, headSha)
                .retrieve()
                .body(GitHubCompareResponse.class));
        return response == null ? ImmutableList.of() : toDiffFiles(response.files());
    }

    public ConditionalList<DiffCommit> fetchPrDiffCommits(String pat, PullRequestRef pr, List<DiffCommit> stored, Optional<String> etag)
    {
        return paginator.paginateConditional(
                        pat,
                        "/repos/{owner}/{repo}/pulls/{number}/commits",
                        new ParameterizedTypeReference<List<GitHubPullRequestCommit>>() {},
                        etagCoveringOnePage(stored, etag),
                        pr.owner(),
                        pr.repo(),
                        pr.number())
                .map(GitHubPullRequestReadClient::toDiffCommits);
    }

    private static List<DiffCommit> toDiffCommits(List<GitHubPullRequestCommit> commits)
    {
        return commits.stream()
                .map(commit -> {
                    Optional<GitHubPullRequestCommit.Author> author = commit.commit().flatMap(GitHubPullRequestCommit.Commit::author);
                    return new DiffCommit(
                            commit.sha(),
                            commit.parents().stream()
                                    .findFirst()
                                    .map(GitHubPullRequestCommit.Parent::sha)
                                    .orElse(null),
                            commit.commit().map(GitHubPullRequestCommit.Commit::message).orElse(null),
                            commit.author().map(GitHubUser::login)
                                    .or(() -> author.flatMap(GitHubPullRequestCommit.Author::name))
                                    .orElse(null),
                            author.flatMap(GitHubPullRequestCommit.Author::date).orElse(null));
                })
                .collect(toImmutableList());
    }

    public DiffFileContent fetchPrDiffFileContent(String pat, PullRequestRef pr, String path, String baseSha, String headSha)
    {
        requirePat(pat);
        checkText(path, "path");
        return new DiffFileContent(fetchRepositoryFile(pat, pr, path, baseSha), fetchRepositoryFile(pat, pr, path, headSha));
    }

    private String fetchRepositoryFile(String pat, PullRequestRef pr, String path, String ref)
    {
        if (ref == null || ref.isBlank()) {
            return null;
        }
        try {
            return get(gitHubRestClient, pat, repositoryFileUri(RepoRef.of(pr.owner(), pr.repo()), path, ref))
                    .header("Accept", "application/vnd.github.raw+json")
                    .retrieve()
                    .body(String.class);
        }
        catch (RestClientResponseException e) {
            if (e.getStatusCode() == HttpStatus.NOT_FOUND) {
                return null;
            }
            throw toReadableException(e);
        }
    }

    private static URI repositoryFileUri(RepoRef repository, String path, String ref)
    {
        return UriComponentsBuilder.newInstance()
                .pathSegment("repos", repository.owner(), repository.repo(), "contents")
                .pathSegment(path.split("/", -1))
                .queryParam("ref", ref)
                .build()
                .encode()
                .toUri();
    }

    public Optional<List<String>> fetchRepositoryFileLines(String pat, RepoRef repository, String path, String ref, int startLine, int endLine)
    {
        requirePat(pat);
        requireNonNull(repository, "repository is null");
        checkText(path, "path");
        checkText(ref, "ref");
        if (startLine <= 0 || endLine < startLine) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "invalid code line range");
        }
        return get(gitHubRestClient, pat, repositoryFileUri(repository, path, ref))
                .header("Accept", "application/vnd.github.raw+json")
                .exchange((request, response) -> {
                    if (response.getStatusCode() == HttpStatus.NOT_FOUND) {
                        return Optional.empty();
                    }
                    if (!response.getStatusCode().is2xxSuccessful()) {
                        throw new ResponseStatusException(response.getStatusCode(), "GitHub repository file request failed");
                    }
                    return Optional.of(readCodeLines(response.getBody(), startLine, endLine));
                });
    }

    private static List<String> readCodeLines(InputStream input, int startLine, int endLine)
            throws IOException
    {
        byte[] bytes = input.readNBytes(MAX_CODE_SNIPPET_BYTES + 1);
        boolean truncated = bytes.length > MAX_CODE_SNIPPET_BYTES;
        String content = new String(bytes, 0, Math.min(bytes.length, MAX_CODE_SNIPPET_BYTES), StandardCharsets.UTF_8);
        if (content.indexOf('\0') >= 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "repository file is not text");
        }
        if (truncated) {
            int finalLineBreak = Math.max(content.lastIndexOf('\n'), content.lastIndexOf('\r'));
            content = finalLineBreak < 0 ? "" : content.substring(0, finalLineBreak + 1);
        }
        long requestedLines = (long) endLine - startLine + 1;
        List<String> lines = content.lines()
                .skip((long) startLine - 1)
                .limit(requestedLines)
                .collect(toImmutableList());
        if (lines.size() == requestedLines) {
            return lines;
        }
        if (truncated) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "code line range exceeds the snippet read limit");
        }
        return ImmutableList.of();
    }

    private static List<DiffFile> toDiffFiles(List<GitHubPullRequestFileWithPatch> files)
    {
        return Optional.ofNullable(files).orElse(ImmutableList.of()).stream()
                .map(f -> new DiffFile(f.filename(), f.status(), f.additions(), f.deletions(), f.patch()))
                .collect(toImmutableList());
    }

    private record GitHubAssignableUser(
            long id,
            String login,
            @JsonProperty("avatar_url") String avatarUrl,
            String type) {}

    // ── Helpers ───────────────────────────────────────────────────────────────
    static FetchedPullRequest toPullRequest(GitHubSearchResponse.Item item, PullRequest.Origin origin) {
        List<GitHubLabel> rawLabels = Optional.ofNullable(item.labels()).orElse(ImmutableList.of());
        List<String> labels = rawLabels.stream().map(GitHubLabel::name).collect(toImmutableList());
        Map<String, String> labelColors =
                rawLabels.stream()
                        .filter(l -> l.name() != null && l.color() != null)
                        .collect(toImmutableMap(GitHubLabel::name, GitHubLabel::color, (a, b) -> a));
        String author = Optional.ofNullable(item.user()).map(GitHubUser::login).orElse(null);
        return new FetchedPullRequest(
                item.id(),
                extractRepo(item.repositoryUrl()),
                item.number(),
                item.title(),
                author,
                item.htmlUrl(),
                item.createdAt(),
                item.updatedAt(),
                origin,
                labels,
                labelColors,
                item.draft(),
                // Search reports a merged PR as
                // state=closed, so merged_at has to come along or every
                // renderer downstream reads it as plainly closed.
                item.state(),
                item.closedAt(),
                Optional.ofNullable(item.pullRequest())
                        .map(GitHubSearchResponse.PullRequestLink::mergedAt)
                        .orElse(null),
                // Search responses expose no reviewers, mergeability or head
                // ref; the next list-page sync fills them in.
                ImmutableList.of(),
                null,
                null,
                null);
    }

    static String extractRepo(String repositoryUrl) {
        if (repositoryUrl == null) {
            return "";
        }
        int index = repositoryUrl.indexOf(REPOS_SEGMENT);
        if (index < 0) {
            return repositoryUrl;
        }
        return repositoryUrl.substring(index + REPOS_SEGMENT.length());
    }

    private record GitHubCompareResponse(List<GitHubPullRequestFileWithPatch> files) {}

    /** One changed file with its unified-diff patch. */
    private record GitHubPullRequestFileWithPatch(
            String filename,
            int additions,
            int deletions,
            String status,
            String patch) {}
}
