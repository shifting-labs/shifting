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
import com.google.common.base.Ticker;
import com.google.common.cache.CacheBuilder;
import com.google.common.cache.CacheLoader;
import com.google.common.cache.LoadingCache;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.Iterables;
import com.google.common.collect.Lists;
import com.google.common.util.concurrent.UncheckedExecutionException;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubApiSupport.GraphQlResponse;
import io.github.shiftinglabs.shifting.core.domain.CommitDay;
import io.github.shiftinglabs.shifting.core.domain.ContributionCalendar;
import io.github.shiftinglabs.shifting.core.domain.DoneActivity;
import io.github.shiftinglabs.shifting.core.domain.DoneItem;
import io.github.shiftinglabs.shifting.core.domain.RepoRef;
import io.github.shiftinglabs.shifting.core.domain.UserCommitSummary;
import io.github.shiftinglabs.shifting.core.domain.UserProfile;
import io.github.shiftinglabs.shifting.core.domain.UserRepo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpStatusCode;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

import static com.google.common.base.Preconditions.checkState;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static io.github.shiftinglabs.shifting.app.repository.github.GitHubApiSupport.authorization;
import static io.github.shiftinglabs.shifting.app.repository.github.GitHubApiSupport.get;
import static io.github.shiftinglabs.shifting.app.repository.github.GitHubApiSupport.graphql;
import static io.github.shiftinglabs.shifting.app.repository.github.GitHubApiSupport.graphqlData;
import static io.github.shiftinglabs.shifting.app.repository.github.GitHubApiSupport.requireBody;
import static io.github.shiftinglabs.shifting.app.repository.github.GitHubApiSupport.requirePat;
import static io.github.shiftinglabs.shifting.app.repository.github.GitHubApiSupport.toReadableException;
import static io.github.shiftinglabs.shifting.app.repository.github.GitHubApiSupport.translating;
import static java.util.Comparator.comparing;
import static java.util.Objects.requireNonNull;

@Component
public class GitHubAccountClient
{
    private static final Logger log = LoggerFactory.getLogger(GitHubAccountClient.class);
    private static final DateTimeFormatter SEARCH_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssXXX");
    private static final String DONE_QUERY = """
            query($login: String!, $authored: String!, $reviewed: String!, $issues: String!, $from: DateTime!, $to: DateTime!) {
              authored: search(query: $authored, type: ISSUE, first: 100) { nodes { ...pull } }
              reviewed: search(query: $reviewed, type: ISSUE, first: 100) { nodes { ...pull } }
              issues: search(query: $issues, type: ISSUE, first: 100) {
                nodes { ... on Issue { number title closedAt repository { nameWithOwner }
                  timelineItems(itemTypes: [CLOSED_EVENT], last: 1) { nodes { ... on ClosedEvent { closer { ... on PullRequest { number } } } } } } }
              }
              user(login: $login) {
                contributionsCollection(from: $from, to: $to) {
                  pullRequestReviewContributions(first: 100) {
                    nodes { occurredAt pullRequestReview { state } pullRequest { number title author { login } repository { nameWithOwner } } }
                  }
                  commitContributionsByRepository(maxRepositories: 100) {
                    repository { nameWithOwner }
                    contributions(first: 100) { nodes { occurredAt commitCount } }
                  }
                }
              }
            }
            fragment pull on PullRequest { number title mergedAt author { login } mergedBy { login } repository { nameWithOwner } }
            """;

    // Push access rarely changes, yet every metadata refresh asked for it: a repository read per open pull request per minute.
    private static final Duration WRITE_ACCESS_FRESHNESS = Duration.ofMinutes(30);

    private final RestClient gitHubRestClient;
    private final RestClient graphqlRestClient;
    private final LoadingCache<WriteAccessKey, Boolean> writeAccess;

    @Autowired
    public GitHubAccountClient(
            RestClient gitHubRestClient,
            @Qualifier("gitHubGraphQLRestClient") RestClient gitHubGraphQLRestClient) {
        this(gitHubRestClient, gitHubGraphQLRestClient, Ticker.systemTicker());
    }

    GitHubAccountClient(RestClient gitHubRestClient, RestClient gitHubGraphQLRestClient, Ticker ticker) {
        this.gitHubRestClient = requireNonNull(gitHubRestClient, "gitHubRestClient is null");
        this.graphqlRestClient = requireNonNull(gitHubGraphQLRestClient, "gitHubGraphQLRestClient is null");
        // A refresh that fails keeps the last answer, so a network blip no longer greys out Merge.
        this.writeAccess = CacheBuilder.newBuilder().ticker(ticker).maximumSize(1000).refreshAfterWrite(WRITE_ACCESS_FRESHNESS)
                .build(CacheLoader.from(key -> fetchRepository(key.pat(), key.repo().owner(), key.repo().repo()).map(UserRepo::viewerCanPush).orElse(false)));
    }

    public UserProfile fetchUserProfile(String pat) {
        return translating(
                () -> {
                    GitHubUserProfileResponse response =
                            requireBody(get(gitHubRestClient, pat, "/user")
                                    .retrieve()
                                    .body(GitHubUserProfileResponse.class), "Empty response from GitHub /user");
                    return toUserProfile(response);
                });
    }

    public UserProfile fetchUserProfile(String pat, String login) {
        return translating(
                () -> {
                    GitHubUserProfileResponse response =
                            requireBody(get(gitHubRestClient, pat, "/users/{login}", login)
                                    .retrieve()
                                    .body(GitHubUserProfileResponse.class), "Empty response from GitHub /users/{login}");
                    return toUserProfile(response);
                });
    }

    /** Reads the stable GitHub identity; absence selects the authenticated account. */
    public UserIdentity fetchUserIdentity(String pat, Optional<String> login)
    {
        requireNonNull(login, "login is null");
        UserIdentityResponse response = translating(() -> requireBody(
                (login.isPresent() ? get(gitHubRestClient, pat, "/users/{login}", login.orElseThrow()) : get(gitHubRestClient, pat, "/user"))
                        .retrieve().body(UserIdentityResponse.class), "GitHub returned no user identity"));
        checkState(response.id() > 0 && response.login() != null && !response.login().isBlank(), "GitHub returned an invalid user identity");
        if (!"User".equals(response.type()) && !"Bot".equals(response.type())) {
            throw new ResponseStatusException(HttpStatusCode.valueOf(400), "Choose a GitHub person, not an organization");
        }
        return new UserIdentity(response.id(), response.login(), Optional.ofNullable(response.name()), Optional.ofNullable(response.avatarUrl()));
    }

    public record UserIdentity(long id, String login, Optional<String> name, Optional<String> avatarUrl)
    {
        public UserIdentity
        {
            checkState(id > 0, "GitHub user ID must be positive");
            requireNonNull(login, "login is null");
            requireNonNull(name, "name is null");
            requireNonNull(avatarUrl, "avatarUrl is null");
        }
    }

    private record UserIdentityResponse(long id, String login, String name, @JsonProperty("avatar_url") String avatarUrl, String type) {}

    private static UserProfile toUserProfile(GitHubUserProfileResponse response) {
        return new UserProfile(
                response.login(),
                response.name(),
                response.avatarUrl(),
                response.htmlUrl(),
                response.publicRepos(),
                response.followers(),
                response.following(),
                response.bio(),
                response.location(),
                response.company(),
                response.email());
    }

    public ContributionCalendar fetchContributionCalendar(String pat, String login) {
        // contributionsCollection without from/to defaults to the trailing
        // 12 months — exactly what the home-page card claims in its
        // "Last 12 months" badge. The {color} field comes back as
        // GitHub's own palette hex, so the UI inherits whatever palette
        // GitHub ships without us having to bucket counts client-side.
        String query =
                "query($login: String!) {"
                        + "  user(login: $login) {"
                        + "    contributionsCollection {"
                        + "      contributionCalendar {"
                        + "        totalContributions"
                        + "        weeks {"
                        + "          contributionDays { date contributionCount color }"
                        + "        }"
                        + "      }"
                        + "    }"
                        + "  }"
                        + "}";
        try {
            GraphQlResponse<ContributionGqlData> response = graphqlData(graphql(graphqlRestClient, pat, query, ImmutableMap.of("login", login)), ContributionGqlData.class);
            Optional<ContributionGqlCalendar> calendar = response.data()
                    .map(ContributionGqlData::user)
                    .map(ContributionGqlUser::contributionsCollection)
                    .map(ContributionGqlCollection::contributionCalendar);
            if (calendar.isEmpty()) {
                // GitHub's GraphQL hop signals failure with HTTP 200 +
                // {data:null, errors:[...]}, so RestClientResponseException
                // never fires here. The two we see in practice are
                // FORBIDDEN (classic PAT missing read:user, or a
                // fine-grained PAT — contributionsCollection isn't
                // exposed to fine-grained tokens at all) and
                // NOT_FOUND for renamed/deleted logins.
                checkState(response.errors().isEmpty(), "GitHub contribution calendar returned errors: %s", response.errors());
                throw new IllegalStateException("GitHub contribution calendar returned no data");
            }
            ContributionGqlCalendar cal = calendar.orElseThrow();
            List<ContributionGqlWeek> rawWeeks = cal.weeks() != null ? cal.weeks() : ImmutableList.of();
            checkState(!rawWeeks.isEmpty(), "GitHub contribution calendar returned no weeks");
            List<ContributionCalendar.Week> weeks = rawWeeks.stream()
                    .map(week -> new ContributionCalendar.Week(Optional.ofNullable(week.contributionDays()).orElse(ImmutableList.of()).stream()
                            .map(day -> new ContributionCalendar.Day(LocalDate.parse(day.date()), Optional.ofNullable(day.contributionCount()).orElse(0), day.color()))
                            .collect(toImmutableList())))
                    .collect(toImmutableList());
            int total = cal.totalContributions() == null ? 0 : cal.totalContributions();
            return new ContributionCalendar(total, weeks);
        }
        catch (RestClientResponseException e) {
            throw new IllegalStateException("GitHub contribution calendar request failed", e);
        }
    }

    record ContributionGqlData(ContributionGqlUser user) {}

    record ContributionGqlUser(ContributionGqlCollection contributionsCollection) {}

    record ContributionGqlCollection(ContributionGqlCalendar contributionCalendar) {}

    record ContributionGqlCalendar(Integer totalContributions, List<ContributionGqlWeek> weeks) {}

    record ContributionGqlWeek(List<ContributionGqlDay> contributionDays) {}

    record ContributionGqlDay(String date, Integer contributionCount, String color) {}

    /**
     * The viewer's pull requests merged, the ones they merged for others, their reviews, and the issues assigned to them that closed as
     * completed, between {@code from} and {@code to} inclusive. Search takes the times with their offset, so days follow the wall clock.
     * A pull request the viewer merged is found only when they also reviewed it, since search has no qualifier for who merged. Commits
     * come counted per repository and day.
     */
    public DoneActivity fetchDone(String pat, String login, ZonedDateTime from, ZonedDateTime to)
    {
        String range = SEARCH_TIME.format(from) + ".." + SEARCH_TIME.format(to);
        Map<String, Object> variables = ImmutableMap.of(
                "login", login,
                "authored", "is:pr is:merged author:" + login + " merged:" + range,
                "reviewed", "is:pr is:merged reviewed-by:" + login + " merged:" + range,
                "issues", "is:issue is:closed reason:completed assignee:" + login + " closed:" + range,
                "from", from.toInstant().toString(),
                "to", to.toInstant().toString());
        GraphQlResponse<DoneGqlData> response = translating(() -> graphqlData(graphql(graphqlRestClient, pat, DONE_QUERY, variables), DoneGqlData.class));
        DoneGqlData data = response.data().orElseThrow(() -> new IllegalStateException("GitHub returned no finished work: " + response.errors()));
        Map<String, DoneItem> merges = new LinkedHashMap<>();
        for (DoneGqlNode pull : Iterables.concat(nodes(data.authored()), nodes(data.reviewed()))) {
            if (!pull.complete() || pull.mergedAt() == null) {
                continue;
            }
            DoneItem.Kind kind = login.equalsIgnoreCase(pull.authorLogin()) ? DoneItem.Kind.MERGED
                    : pull.mergedBy() != null && login.equalsIgnoreCase(pull.mergedBy().login()) ? DoneItem.Kind.MERGED_BY_YOU : null;
            if (kind != null) {
                DoneItem merge = DoneItem.github(kind, pull.title(), pull.repo(), pull.number(), Instant.parse(pull.mergedAt()));
                merges.putIfAbsent(pull.key(), kind == DoneItem.Kind.MERGED ? merge : merge.by(Optional.ofNullable(pull.authorLogin())));
            }
        }
        List<DoneItem> items = Lists.newArrayList(merges.values());
        // An issue a merged change closed counts as that merge, or as no work of the user's: only one closed by hand counts here.
        nodes(data.issues()).stream().filter(issue -> issue.complete() && issue.closedAt() != null && !issue.closedByPullRequest())
                .map(issue -> DoneItem.github(DoneItem.Kind.ISSUE_CLOSED, issue.title(), issue.repo(), issue.number(), Instant.parse(issue.closedAt())))
                .forEach(items::add);
        // One row per reviewed pull request: a verdict outranks a later comment, and a merge says more than the review before it.
        Optional.ofNullable(data.user()).map(DoneGqlUser::contributionsCollection).map(DoneGqlContributions::pullRequestReviewContributions)
                .map(DoneGqlReviews::nodes).orElse(ImmutableList.of()).stream()
                .filter(review -> review != null && review.occurredAt() != null && review.pullRequest() != null && review.pullRequest().complete())
                .filter(review -> !login.equalsIgnoreCase(review.pullRequest().authorLogin()) && !merges.containsKey(review.pullRequest().key()))
                .collect(Collectors.groupingBy(review -> review.pullRequest().key(), LinkedHashMap::new,
                        Collectors.maxBy(comparing((DoneGqlReview review) -> review.kind() != DoneItem.Kind.REVIEWED).thenComparing(DoneGqlReview::occurredAt))))
                .values().stream().flatMap(Optional::stream)
                .map(DoneGqlReview::item)
                .forEach(items::add);
        items.sort(comparing(DoneItem::at).reversed());
        return new DoneActivity(items, commits(data, from.toLocalDate(), to.toLocalDate()), response.errors().isEmpty());
    }

    private static List<CommitDay> commits(DoneGqlData data, LocalDate first, LocalDate last)
    {
        Map<CommitKey, Integer> counts = new LinkedHashMap<>();
        Optional.ofNullable(data.user()).map(DoneGqlUser::contributionsCollection).map(DoneGqlContributions::commitContributionsByRepository).orElse(ImmutableList.of())
                .stream().filter(found -> found != null && found.repository() != null && found.repository().nameWithOwner() != null && found.contributions() != null)
                .forEach(found -> Optional.ofNullable(found.contributions().nodes()).orElse(ImmutableList.of()).stream()
                        .filter(commit -> commit != null && commit.occurredAt() != null && commit.commitCount() != null && commit.commitCount() > 0)
                        // GitHub counts by its own day and dates the count at that day's start, so the date is read as written, in UTC.
                        .forEach(commit -> counts.merge(new CommitKey(LocalDate.ofInstant(Instant.parse(commit.occurredAt()), ZoneOffset.UTC),
                                found.repository().nameWithOwner()), commit.commitCount(), Integer::sum)));
        return counts.entrySet().stream()
                .filter(entry -> !entry.getKey().day().isBefore(first) && !entry.getKey().day().isAfter(last))
                .map(entry -> new CommitDay(entry.getKey().day(), entry.getKey().repository(), entry.getValue()))
                .collect(toImmutableList());
    }

    private record CommitKey(LocalDate day, String repository) {}

    private static List<DoneGqlNode> nodes(DoneGqlSearch search)
    {
        return search == null || search.nodes() == null ? ImmutableList.of() : search.nodes().stream().filter(Objects::nonNull).collect(toImmutableList());
    }

    record DoneGqlData(DoneGqlSearch authored, DoneGqlSearch reviewed, DoneGqlSearch issues, DoneGqlUser user) {}

    record DoneGqlSearch(List<DoneGqlNode> nodes) {}

    /** A pull request or issue; search answers other kinds with an empty node. An issue's timeline holds its last close. */
    record DoneGqlNode(Integer number, String title, String mergedAt, String closedAt, DoneGqlLogin author, DoneGqlLogin mergedBy, DoneGqlRepository repository,
            DoneGqlTimeline timelineItems)
    {
        boolean complete()
        {
            return number != null && title != null && !title.isBlank() && repository != null && repository.nameWithOwner() != null;
        }

        String repo()
        {
            return repository.nameWithOwner();
        }

        String key()
        {
            return (repo() + "#" + number).toLowerCase(Locale.ROOT);
        }

        String authorLogin()
        {
            return author == null ? null : author.login();
        }

        /** Whether a pull request closed this issue on its merge, rather than someone closing it by hand or a commit closing it. */
        boolean closedByPullRequest()
        {
            return timelineItems != null && timelineItems.nodes() != null && timelineItems.nodes().stream()
                    .anyMatch(event -> event != null && event.closer() != null && event.closer().number() != null);
        }
    }

    record DoneGqlTimeline(List<DoneGqlClosed> nodes) {}

    /** A close event; its closer has a number only when it is a pull request. */
    record DoneGqlClosed(DoneGqlNode closer) {}

    record DoneGqlLogin(String login) {}

    record DoneGqlRepository(String nameWithOwner) {}

    record DoneGqlUser(DoneGqlContributions contributionsCollection) {}

    record DoneGqlContributions(DoneGqlReviews pullRequestReviewContributions, List<DoneGqlCommitRepository> commitContributionsByRepository) {}

    record DoneGqlCommitRepository(DoneGqlRepository repository, DoneGqlCommits contributions) {}

    record DoneGqlCommits(List<DoneGqlCommit> nodes) {}

    record DoneGqlCommit(String occurredAt, Integer commitCount) {}

    record DoneGqlReviews(List<DoneGqlReview> nodes) {}

    record DoneGqlReview(String occurredAt, DoneGqlReviewState pullRequestReview, DoneGqlNode pullRequest)
    {
        DoneItem item()
        {
            return DoneItem.github(kind(), pullRequest.title(), pullRequest.repo(), pullRequest.number(), Instant.parse(occurredAt))
                    .by(Optional.ofNullable(pullRequest.authorLogin()));
        }

        DoneItem.Kind kind()
        {
            String state = pullRequestReview == null ? "" : String.valueOf(pullRequestReview.state());
            return switch (state) {
                case "APPROVED" -> DoneItem.Kind.APPROVED;
                case "CHANGES_REQUESTED" -> DoneItem.Kind.CHANGES_REQUESTED;
                default -> DoneItem.Kind.REVIEWED;
            };
        }
    }

    record DoneGqlReviewState(String state) {}

    public List<UserCommitSummary> fetchUserCommitsOnDate(
            String pat, String login, String isoDate) {
        // GitHub's /search/commits backs the heatmap-cube popover: list
        // commits authored by {login} on a single UTC calendar day. We
        // ask for a tight window (author-date:DATE..DATE) and the
        // newest-first ordering so the popover reads as "what did I
        // ship today" rather than a sorted blob. per_page=30 is a
        // glance, not an audit log — anything past that, the user can
        // click through to GitHub.
        requirePat(pat);
        String query = "author:" + login + " author-date:" + isoDate;
        try {
            CommitSearchResponse response =
                    get(gitHubRestClient, pat, u ->
                                    u.path("/search/commits")
                                            .queryParam("q", query)
                                            .queryParam("per_page", 30)
                                            .queryParam("sort", "author-date")
                                            .queryParam("order", "desc")
                                            .build())
                            .header("Accept", "application/vnd.github+json")
                            .retrieve()
                            .body(CommitSearchResponse.class);
            if (response == null || response.items() == null) {
                return ImmutableList.of();
            }
            return response.items().stream()
                    .map(GitHubAccountClient::toUserCommitSummary)
                    .collect(toImmutableList());
        }
        catch (RestClientResponseException e) {
            // Non-essential affordance — degrade silently rather than
            // breaking the home-page click; the popover renders an
            // empty list.
            log.warn("commit search for {} on {} failed: {}", login, isoDate, e.getMessage());
            return ImmutableList.of();
        }
    }

    private static UserCommitSummary toUserCommitSummary(CommitSearchItem item) {
        String repoFullName = item.repository() != null ? item.repository().fullName() : "";
        String rawMessage = item.commit() != null && item.commit().message() != null ? item.commit().message() : "";
        // Only the first line — the cube popover is one row per commit.
        int newline = rawMessage.indexOf('\n');
        String shortMessage = newline >= 0 ? rawMessage.substring(0, newline) : rawMessage;
        Instant authoredAt = null;
        if (item.commit() != null
                && item.commit().author() != null
                && item.commit().author().date() != null) {
            try {
                authoredAt = Instant.parse(item.commit().author().date());
            }
            catch (Exception ignored) {
                // Bad timestamp from GitHub is non-fatal — list still renders.
            }
        }
        return new UserCommitSummary(item.sha() == null ? "" : item.sha(), repoFullName, shortMessage, item.htmlUrl() == null ? "" : item.htmlUrl(), authoredAt);
    }

    record CommitSearchResponse(List<CommitSearchItem> items) {}

    record CommitSearchItem(
            String sha,
            @JsonProperty("html_url") String htmlUrl,
            CommitSearchCommit commit,
            CommitSearchRepo repository) {}

    record CommitSearchCommit(String message, CommitSearchAuthor author) {}

    record CommitSearchAuthor(String date) {}

    record CommitSearchRepo(@JsonProperty("full_name") String fullName) {}

    public List<UserRepo> fetchUserRepos(String pat) {
        ImmutableList.Builder<UserRepo> all = ImmutableList.builder();
        GitHubPaginator.forEachPage(10, page -> translating(() -> get(gitHubRestClient, pat, uri -> uri.path("/user/repos")
                .queryParam("sort", "pushed")
                // Include repositories reached through organization membership as well as direct access.
                .queryParam("affiliation", "owner,collaborator,organization_member")
                .queryParam("per_page", GitHubPaginator.PAGE_SIZE)
                .queryParam("page", page)
                .build()).retrieve().body(new ParameterizedTypeReference<List<GitHubUserRepoItem>>() {})),
                items -> items.stream().map(GitHubAccountClient::toUserRepoFromSearch).forEach(all::add));
        return all.build();
    }

    public boolean fetchViewerCanWrite(String pat, RepoRef repo) {
        // Before any answer, a failure (rate limit, scope, network) keeps the merge button greyed out, which is the safe default.
        try {
            return writeAccess.getUnchecked(new WriteAccessKey(pat, repo));
        }
        catch (UncheckedExecutionException e) {
            return false;
        }
    }

    private record WriteAccessKey(String pat, RepoRef repo) {}

    public List<UserRepo> searchRepositories(String pat, String query) {
        return translating(
                () -> {
                    GitHubRepoSearchResponse response =
                            get(gitHubRestClient, pat, u ->
                                            u.path("/search/repositories")
                                                    .queryParam("q", query)
                                                    .queryParam("per_page", 30)
                                                    .build())
                                    .retrieve()
                                    .body(GitHubRepoSearchResponse.class);
                    if (response == null || response.items() == null) {
                        return ImmutableList.of();
                    }
                    return response.items().stream()
                            .map(GitHubAccountClient::toUserRepoFromSearch)
                            .collect(toImmutableList());
                });
    }

    public Optional<UserRepo> fetchRepository(String pat, String owner, String repo) {
        return readRepository(pat, "/repos/{owner}/{repo}", owner, repo);
    }

    public Optional<UserRepo> fetchRepository(String pat, long repositoryId) {
        return readRepository(pat, "/repositories/{repositoryId}", repositoryId);
    }

    private Optional<UserRepo> readRepository(String pat, String path, Object... variables)
    {
        try {
            GitHubUserRepoItem item = get(gitHubRestClient, pat, path, variables).retrieve().body(GitHubUserRepoItem.class);
            return Optional.ofNullable(item).map(GitHubAccountClient::toUserRepoFromSearch);
        }
        catch (RestClientResponseException e) {
            if (e.getStatusCode().value() == 404) {
                return Optional.empty();
            }
            throw toReadableException(e);
        }
    }

    public Optional<UserRepo> findOwnedFork(String pat, UserRepo upstream, String login)
    {
        requirePat(pat);
        requireNonNull(upstream, "upstream is null");
        requireNonNull(login, "login is null");
        int perPage = GitHubPaginator.PAGE_SIZE;
        AtomicReference<UserRepo> found = new AtomicReference<>();
        // Forks may be renamed, so inspect every owned fork instead of guessing login/upstream.name.
        GitHubPaginator.forEachPage(Integer.MAX_VALUE, page -> {
            if (found.get() != null) {
                return ImmutableList.<GitHubUserRepoItem>of();
            }
            return requireBody(translating(() -> get(gitHubRestClient, pat, uri -> uri.path("/user/repos")
                    .queryParam("affiliation", "owner")
                    .queryParam("sort", "full_name")
                    .queryParam("direction", "asc")
                    .queryParam("per_page", perPage)
                    .queryParam("page", page)
                    .build())
                    .retrieve()
                    .body(new ParameterizedTypeReference<List<GitHubUserRepoItem>>() {})), "Empty response while finding your GitHub fork");
        }, items -> {
            for (GitHubUserRepoItem item : items) {
                if (!item.fork()) {
                    continue;
                }
                UserRepo candidate = fetchRepository(pat, item.id())
                        .orElseThrow(() -> new ResponseStatusException(HttpStatusCode.valueOf(409), "Could not inspect your GitHub fork. Retry watching the repository."));
                if (candidate.fork() && candidate.upstream().filter(source -> source.id() > 0).isEmpty()) {
                    throw new ResponseStatusException(HttpStatusCode.valueOf(502), "GitHub did not identify the source of your fork " + candidate.fullName());
                }
                if (candidate.owner().equalsIgnoreCase(login) && isForkOf(candidate, upstream)) {
                    found.set(candidate);
                    return;
                }
            }
        });
        return Optional.ofNullable(found.get());
    }

    public UserRepo createFork(String pat, UserRepo upstream)
    {
        requirePat(pat);
        requireNonNull(upstream, "upstream is null");
        GitHubUserRepoItem item = requireBody(translating(() -> gitHubRestClient
                .post()
                .uri("/repos/{owner}/{repo}/forks", upstream.owner(), upstream.name())
                .header("Authorization", authorization(pat))
                .body(ImmutableMap.of("default_branch_only", false))
                .retrieve()
                .body(GitHubUserRepoItem.class)), "GitHub returned no repository after accepting the fork request. Retry watching to find it.");
        UserRepo fork = toUserRepoFromSearch(item);
        if (!isForkOf(fork, upstream)) {
            throw new ResponseStatusException(HttpStatusCode.valueOf(502), "GitHub did not return a fork of the selected upstream repository");
        }
        // GitHub returns 202 before the fork's Git objects are necessarily available to clone.
        return fork;
    }

    private static boolean isForkOf(UserRepo repository, UserRepo upstream)
    {
        return repository.fork()
                && repository.id() > 0
                && repository.id() != upstream.id()
                && repository.upstream().map(source -> source.id() == upstream.id()).orElse(false);
    }

    /** When the repository last got a push, as GitHub says; none when GitHub sends no time it can read. */
    private static Optional<Instant> pushedAt(String value) {
        try {
            return Optional.ofNullable(value).map(Instant::parse);
        }
        catch (DateTimeParseException unreadable) {
            return Optional.empty();
        }
    }

    private static UserRepo toUserRepoFromSearch(GitHubUserRepoItem item) {
        String owner = Optional.ofNullable(item.owner()).map(GitHubUser::login).orElse("");
        Optional<UserRepo.Upstream> upstream = Optional.ofNullable(item.source())
                .or(() -> Optional.ofNullable(item.parent()))
                .map(repository -> new UserRepo.Upstream(
                        repository.id(),
                        Optional.ofNullable(repository.owner())
                                .map(GitHubUser::login)
                                .orElse(""),
                        Optional.ofNullable(repository.name()).orElse(""),
                        Optional.ofNullable(repository.defaultBranch()).orElse(""),
                        Optional.ofNullable(repository.cloneUrl()).orElse("")));
        return new UserRepo(
                item.id(),
                owner,
                Optional.ofNullable(item.name()).orElse(""),
                Optional.ofNullable(item.fullName()).orElse(""),
                Optional.ofNullable(item.description()),
                item.fork(),
                Optional.ofNullable(item.visibility()).orElse("unknown"),
                Optional.ofNullable(item.permissions())
                        .map(GitHubUserRepoItem.Permissions::push)
                        .map(Boolean.TRUE::equals)
                        .orElse(false),
                Optional.ofNullable(item.defaultBranch()).orElse(""),
                Optional.ofNullable(item.cloneUrl()).orElse(""),
                upstream,
                pushedAt(item.pushedAt()));
    }

    private record GitHubRepoSearchResponse(List<GitHubUserRepoItem> items) {}

    private record GitHubUserProfileResponse(
            String login,
            String name,
            @JsonProperty("avatar_url") String avatarUrl,
            @JsonProperty("html_url") String htmlUrl,
            @JsonProperty("public_repos") int publicRepos,
            int followers,
            int following,
            String bio,
            String location,
            String company,
            String email)
    {}
}
