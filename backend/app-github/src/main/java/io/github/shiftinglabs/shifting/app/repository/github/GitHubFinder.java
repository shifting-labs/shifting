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

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubApiSupport.GraphQlResponse;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static io.github.shiftinglabs.shifting.app.repository.github.GitHubApiSupport.graphql;
import static io.github.shiftinglabs.shifting.app.repository.github.GitHubApiSupport.graphqlData;
import static io.github.shiftinglabs.shifting.app.repository.github.GitHubApiSupport.presentNodes;
import static io.github.shiftinglabs.shifting.app.repository.github.GitHubApiSupport.requirePat;
import static io.github.shiftinglabs.shifting.app.repository.github.GitHubApiSupport.translating;
import static java.util.Objects.requireNonNull;

/**
 * Pull request and issue lists, and an issue's page, as a phone's lists ask GitHub.com for them: the same searches and fields the phone's
 * own GitHub client reads, so a Cloud host answers them with its own sign-in.
 */
@Component
public class GitHubFinder
{
    private static final int PAGE = 25;
    private static final String LIGHT_ROW = """
            number title isDraft state updatedAt closedAt mergedAt headRefOid reviewDecision
            author { login }
            totalCommentsCount
            labels(first: 5) { nodes { name } }
            rollup: commits(last: 1) { nodes { commit { statusCheckRollup { state contexts(first: 1) {
              checkRunCountsByState { state count } statusContextCountsByState { state count }
            } } } } }
            """;
    private static final String REVIEW_ROW = LIGHT_ROW + """
            reviewRequests(first: 20) { nodes { requestedReviewer { __typename ... on User { login } ... on Team { slug } } } }
            """;
    private static final String ASKED_ROW = REVIEW_ROW + """
            requests: timelineItems(itemTypes: [REVIEW_REQUESTED_EVENT], last: 20) { nodes { ... on ReviewRequestedEvent {
              actor { login } requestedReviewer { ... on User { login } } } } }
            """;
    private static final String ISSUE_ROW = """
            number title state updatedAt author { login } repository { nameWithOwner } labels(first: 5) { nodes { name } } comments { totalCount }
            linked: closedByPullRequestsReferences { totalCount }
            """;
    private static final Set<String> PASSED = ImmutableSet.of("SUCCESS", "NEUTRAL", "SKIPPED");
    private static final Set<String> FAILED = ImmutableSet.of("FAILURE", "ERROR", "TIMED_OUT", "CANCELLED", "ACTION_REQUIRED", "STARTUP_FAILURE", "STALE");

    private final RestClient graphQlRestClient;

    public GitHubFinder(@Qualifier("gitHubGraphQLRestClient") RestClient graphQlRestClient)
    {
        this.graphQlRestClient = requireNonNull(graphQlRestClient, "graphQlRestClient is null");
    }

    public enum PullRequestInvolvement
    {
        ANY, AUTHORED, REVIEW_REQUESTED
    }

    public enum IssueInvolvement
    {
        ASSIGNED, CREATED, MENTIONED
    }

    public record CheckCounts(int passed, int failed, int pending) {}

    /** A pull request row: {@code state} is open, closed or merged; {@code checks} passing, failing or pending. */
    public record FoundPullRequest(String repository, int number, String title, String author, String state, boolean draft, Instant updatedAt,
            Optional<Instant> endedAt, String headSha, List<String> requestedReviewers, boolean viewerRequested, Optional<String> reviewRequester,
            Optional<String> checks, Optional<CheckCounts> checkCounts, Optional<Integer> comments, List<String> labels, Optional<String> reviewDecision) {}

    /** {@code viewer} is the sign-in's login, which "you" means in the search. */
    public record PullRequestPage(String viewer, List<FoundPullRequest> pullRequests, Optional<String> next) {}

    public record FoundIssue(String repository, int number, String title, String author, boolean closed, Instant updatedAt, List<String> labels,
            Optional<Integer> comments, Optional<Integer> linkedPullRequests) {}

    public record IssuePage(List<FoundIssue> issues, Optional<String> next) {}

    public record IssueComment(String author, Optional<Instant> at, String body) {}

    public record IssueLink(int number, String title, boolean closed) {}

    /** An issue's page: its latest comments, oldest first, and the pull requests that close it. */
    public record IssueDetail(FoundIssue issue, String body, Optional<String> url, List<IssueComment> comments, List<String> assignees,
            Optional<String> milestone, List<IssueLink> linked) {}

    /** {@code repositories} as {@code owner/name}; {@code requester} also reads who asked for each review, which costs a timeline read per row. */
    public PullRequestPage pullRequests(String pat, List<String> repositories, PullRequestInvolvement involvement, boolean closed, String text, boolean requester,
            Optional<String> after)
    {
        requirePat(pat);
        List<String> terms = new ArrayList<>(List.of("is:pr", closed ? "is:closed" : "is:open"));
        switch (involvement) {
            case ANY -> {}
            case AUTHORED -> terms.add("author:@me");
            case REVIEW_REQUESTED -> terms.add("review-requested:@me");
        }
        String row = involvement != PullRequestInvolvement.REVIEW_REQUESTED ? LIGHT_ROW : requester ? ASKED_ROW : REVIEW_ROW;
        String query = "query($terms: String!, $first: Int!, $after: String) { viewer { login } search(query: $terms, type: ISSUE, first: $first, after: $after) {"
                + " pageInfo { hasNextPage endCursor } nodes { ... on PullRequest { repository { nameWithOwner } " + row + " } } } }";
        PullRequestSearch data = answer(pat, query, terms(terms, repositories, text), after, PullRequestSearch.class);
        String viewer = data.viewer().login();
        List<FoundPullRequest> found = presentNodes(data.search().nodes()).stream()
                .flatMap(node -> pullRequest(node, viewer, involvement == PullRequestInvolvement.REVIEW_REQUESTED).stream())
                .collect(toImmutableList());
        return new PullRequestPage(viewer, found, data.search().pageInfo().next());
    }

    public IssuePage issues(String pat, List<String> repositories, IssueInvolvement involvement, boolean closed, String text, Optional<String> after)
    {
        requirePat(pat);
        String who = switch (involvement) {
            case ASSIGNED -> "assignee:@me";
            case CREATED -> "author:@me";
            case MENTIONED -> "mentions:@me";
        };
        String query = "query($terms: String!, $first: Int!, $after: String) { search(query: $terms, type: ISSUE, first: $first, after: $after) {"
                + " pageInfo { hasNextPage endCursor } nodes { ... on Issue { " + ISSUE_ROW + " } } } }";
        IssueSearch data = answer(pat, query, terms(new ArrayList<>(List.of("is:issue", closed ? "is:closed" : "is:open", who)), repositories, text), after, IssueSearch.class);
        return new IssuePage(presentNodes(data.search().nodes()).stream().flatMap(node -> issue(node).stream()).collect(toImmutableList()),
                data.search().pageInfo().next());
    }

    /** Empty when GitHub has no such issue, or the sign-in can't see it. */
    public Optional<IssueDetail> issue(String pat, String repository, int number)
    {
        requirePat(pat);
        String[] parts = repository.split("/", -1);
        String query = "query($owner: String!, $name: String!, $number: Int!) { repository(owner: $owner, name: $name) { issue(number: $number) { " + ISSUE_ROW
                + " body url thread: comments(last: 30) { nodes { author { login } createdAt body } } assignees(first: 20) { nodes { login } }"
                + " milestone { title } closedByPullRequestsReferences(first: 10) { nodes { number title state } } } } }";
        GraphQlResponse<IssueData> response = translating(() -> graphqlData(graphql(graphQlRestClient, pat, query,
                Map.of("owner", parts[0], "name", parts[1], "number", number)), IssueData.class));
        Optional<IssueNode> node = response.data().flatMap(IssueData::repository).flatMap(IssueRepository::issue);
        return node.flatMap(found -> issue(found).map(issue -> new IssueDetail(issue, found.body().orElse(""), found.url(),
                nodes(found.thread()).stream().map(comment -> new IssueComment(login(comment.author()), comment.createdAt(), comment.body())).collect(toImmutableList()),
                nodes(found.assignees()).stream().map(Login::login).collect(toImmutableList()), found.milestone().map(Milestone::title),
                nodes(found.closedByPullRequestsReferences()).stream().map(link -> new IssueLink(link.number(), link.title(), !"OPEN".equals(link.state())))
                        .collect(toImmutableList()))));
    }

    private static Map<String, Object> terms(List<String> terms, List<String> repositories, String text)
    {
        repositories.forEach(repository -> terms.add("repo:" + repository));
        String words = text.strip();
        if (!words.isEmpty()) {
            terms.add(words);
        }
        terms.add("sort:updated-desc");
        Map<String, Object> variables = new HashMap<>();
        variables.put("terms", String.join(" ", terms));
        variables.put("first", PAGE);
        return variables;
    }

    private <T> T answer(String pat, String query, Map<String, Object> variables, Optional<String> after, Class<T> type)
    {
        after.ifPresent(cursor -> variables.put("after", cursor));
        GraphQlResponse<T> response = translating(() -> graphqlData(graphql(graphQlRestClient, pat, query, variables), type));
        // A partial answer would hide every row it left out, so only a complete one counts.
        return response.data().filter(ignored -> response.errors().isEmpty())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_GATEWAY, "GitHub returned incomplete search results"));
    }

    private static Optional<FoundPullRequest> pullRequest(Row row, String viewer, boolean asked)
    {
        Optional<String> state = row.state().map(value -> value.toLowerCase(Locale.ROOT)).filter(Set.of("open", "closed", "merged")::contains);
        if (state.isEmpty() || row.repository().isEmpty()) {
            return Optional.empty();
        }
        List<Reviewer> requested = nodes(row.reviewRequests()).stream().flatMap(request -> request.requestedReviewer().stream()).collect(toImmutableList());
        boolean viewerRequested = asked || requested.stream().flatMap(reviewer -> reviewer.login().stream()).anyMatch(viewer::equalsIgnoreCase);
        Optional<String> requester = viewerRequested ? nodes(row.requests()).stream()
                .filter(event -> event.requestedReviewer().flatMap(Reviewer::login).filter(viewer::equalsIgnoreCase).isPresent())
                .reduce((first, second) -> second).flatMap(Asked::actor).map(Login::login) : Optional.empty();
        Optional<Status> status = nodes(row.rollup()).stream().findFirst().flatMap(rollup -> rollup.commit().statusCheckRollup());
        Optional<String> checks = status.map(Status::state).flatMap(value -> switch (value) {
            case "SUCCESS" -> Optional.of("passing");
            case "FAILURE", "ERROR" -> Optional.of("failing");
            case "PENDING", "EXPECTED" -> Optional.of("pending");
            default -> Optional.empty();
        });
        return Optional.of(new FoundPullRequest(row.repository().orElseThrow().nameWithOwner(), row.number(), row.title(), login(row.author()), state.orElseThrow(),
                row.isDraft(), row.updatedAt(), row.mergedAt().or(row::closedAt), row.headRefOid().orElse(""),
                requested.stream().flatMap(reviewer -> reviewer.login().or(reviewer::slug).stream()).collect(toImmutableList()), viewerRequested, requester, checks,
                status.flatMap(Status::contexts).map(GitHubFinder::counts), row.totalCommentsCount(), nodes(row.labels()).stream().map(Name::name).collect(toImmutableList()),
                row.reviewDecision()));
    }

    /** Check runs and commit statuses together; anything not yet passed or failed is still pending. */
    private static CheckCounts counts(Contexts contexts)
    {
        List<Count> all = ImmutableList.<Count>builder().addAll(presentNodes(contexts.checkRunCountsByState())).addAll(presentNodes(contexts.statusContextCountsByState())).build();
        int passed = all.stream().filter(count -> PASSED.contains(count.state())).mapToInt(Count::count).sum();
        int failed = all.stream().filter(count -> FAILED.contains(count.state())).mapToInt(Count::count).sum();
        return new CheckCounts(passed, failed, all.stream().mapToInt(Count::count).sum() - passed - failed);
    }

    private static Optional<FoundIssue> issue(IssueNode node)
    {
        if (node.repository().isEmpty() || node.state().isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new FoundIssue(node.repository().orElseThrow().nameWithOwner(), node.number(), node.title(), login(node.author()),
                !"OPEN".equals(node.state().orElseThrow()), node.updatedAt(), nodes(node.labels()).stream().map(Name::name).collect(toImmutableList()),
                node.comments().map(Total::totalCount), node.linked().map(Total::totalCount)));
    }

    /** A deleted account shows as GitHub's placeholder user. */
    private static String login(Optional<Login> author)
    {
        return author.map(Login::login).orElse("ghost");
    }

    private static <T> List<T> nodes(Optional<Nodes<T>> connection)
    {
        return connection.map(Nodes::nodes).map(GitHubApiSupport::presentNodes).orElse(ImmutableList.of());
    }

    private static <T> List<T> nodes(Nodes<T> connection)
    {
        return presentNodes(connection.nodes());
    }

    private record Login(String login) {}

    private record Name(String name) {}

    private record Total(int totalCount) {}

    private record Milestone(String title) {}

    private record Repository(String nameWithOwner) {}

    private record Nodes<T>(List<T> nodes) {}

    private record PageInfo(boolean hasNextPage, Optional<String> endCursor)
    {
        Optional<String> next()
        {
            return hasNextPage ? endCursor : Optional.empty();
        }
    }

    private record Paged<T>(PageInfo pageInfo, List<T> nodes) {}

    private record Reviewer(Optional<String> login, Optional<String> slug) {}

    private record Request(Optional<Reviewer> requestedReviewer) {}

    private record Asked(Optional<Login> actor, Optional<Reviewer> requestedReviewer) {}

    private record Count(String state, int count) {}

    private record Contexts(List<Count> checkRunCountsByState, List<Count> statusContextCountsByState) {}

    private record Status(String state, Optional<Contexts> contexts) {}

    private record Commit(Optional<Status> statusCheckRollup) {}

    private record Rollup(Commit commit) {}

    private record Row(int number, String title, boolean isDraft, Optional<String> state, Instant updatedAt, Optional<Instant> closedAt, Optional<Instant> mergedAt,
            Optional<String> headRefOid, Optional<Login> author, Optional<Repository> repository, Optional<Nodes<Request>> reviewRequests, Optional<Nodes<Asked>> requests,
            Nodes<Rollup> rollup, Optional<Integer> totalCommentsCount, Optional<Nodes<Name>> labels, Optional<String> reviewDecision) {}

    private record PullRequestSearch(Login viewer, Paged<Row> search) {}

    private record Comment(Optional<Login> author, Optional<Instant> createdAt, String body) {}

    private record Linked(int number, String title, String state) {}

    private record IssueNode(int number, String title, Optional<String> state, Instant updatedAt, Optional<Login> author, Optional<Repository> repository,
            Optional<Nodes<Name>> labels, Optional<Total> comments, Optional<Total> linked, Optional<String> body, Optional<String> url, Optional<Nodes<Comment>> thread,
            Optional<Nodes<Login>> assignees, Optional<Milestone> milestone, Optional<Nodes<Linked>> closedByPullRequestsReferences) {}

    private record IssueSearch(Paged<IssueNode> search) {}

    private record IssueRepository(Optional<IssueNode> issue) {}

    private record IssueData(Optional<IssueRepository> repository) {}
}
