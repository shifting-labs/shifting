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
import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubApiSupport.GraphQlResponse;
import io.github.shiftinglabs.shifting.core.domain.Checks;
import io.github.shiftinglabs.shifting.core.domain.RepoRef;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static io.github.shiftinglabs.shifting.app.repository.github.GitHubApiSupport.get;
import static io.github.shiftinglabs.shifting.app.repository.github.GitHubApiSupport.graphql;
import static io.github.shiftinglabs.shifting.app.repository.github.GitHubApiSupport.graphqlData;
import static io.github.shiftinglabs.shifting.app.repository.github.GitHubApiSupport.presentNodes;
import static io.github.shiftinglabs.shifting.app.repository.github.GitHubApiSupport.requireBody;
import static io.github.shiftinglabs.shifting.app.repository.github.GitHubApiSupport.requirePat;
import static io.github.shiftinglabs.shifting.app.repository.github.GitHubApiSupport.translating;
import static java.util.Objects.requireNonNull;
import static java.util.stream.Collectors.joining;

/**
 * Reads the closed pull requests a person wrote or reviewed, names by number, link or title, or anyone closed on given days, and one pull
 * request's review discussion, for learning repository memory, and a merged pull request's reviews and review threads, for replaying its
 * review.
 */
@Component
public class GitHubHarvestClient
{
    private static final int SEARCH_RESULTS = 100;
    private static final int FOUND_RESULTS = 10;
    // GitHub refuses search queries over 256 characters, so a long pasted title searches by its first words.
    private static final int SEARCH_WORDS = 8;
    private static final Pattern NUMBER = Pattern.compile("#?([1-9][0-9]{0,8})");
    private static final Pattern LINK = Pattern.compile("(?:https?://)?(?:www\\.)?github\\.com/([\\w.-]+)/([\\w.-]+)/pull/([1-9][0-9]{0,8})(?:[/?#].*)?", Pattern.CASE_INSENSITIVE);
    private static final String NOTE_FIELDS = "id body url author { __typename login }";
    private static final String QUERY = """
            query($owner:String!,$repo:String!,$number:Int!) {
              repository(owner:$owner,name:$repo) { pullRequest(number:$number) {
                number title url merged closedAt headRefOid
                files(first:100) { nodes { path } }
                reviewThreads(first:100) { nodes { id isResolved isOutdated path diffSide originalLine originalStartLine
                  comments(first:30) { nodes { %1$s createdAt originalCommit { oid } pullRequestReview { authorCanPushToRepository } } } } }
                reviews(first:100) { nodes { %1$s submittedAt authorCanPushToRepository } }
                comments(first:100) { nodes { %1$s createdAt } }
              } }
            }
            """.formatted(NOTE_FIELDS);
    private static final String REPLAY_QUERY = """
            query($owner:String!,$repo:String!,$number:Int!) {
              repository(owner:$owner,name:$repo) { pullRequest(number:$number) {
                number title url merged baseRefName author { __typename login } mergeCommit { oid }
                reviews(first:100) { nodes { author { __typename login } authorCanPushToRepository state submittedAt commit { oid } } }
                reviewThreads(first:100) { nodes { path diffSide line startLine originalLine originalStartLine
                  comments(first:1) { nodes { %1$s createdAt originalCommit { oid } pullRequestReview { authorCanPushToRepository } } } } }
              } }
            }
            """.formatted(NOTE_FIELDS);

    private final RestClient gitHubRestClient;
    private final RestClient graphQlRestClient;

    public GitHubHarvestClient(RestClient gitHubRestClient, @Qualifier("gitHubGraphQLRestClient") RestClient graphQlRestClient)
    {
        this.gitHubRestClient = requireNonNull(gitHubRestClient, "gitHubRestClient is null");
        this.graphQlRestClient = requireNonNull(graphQlRestClient, "graphQlRestClient is null");
    }

    /** The repository's closed pull requests the person wrote or reviewed, newest close first, from GitHub search. */
    public List<ClosedPull> closedPulls(String pat, RepoRef repository, String login)
    {
        requirePat(pat);
        checkArgument(login.matches("[A-Za-z0-9-]{1,39}"), "Invalid GitHub login");
        Map<Integer, ClosedPull> pulls = new LinkedHashMap<>();
        for (String role : ImmutableList.of("author:", "reviewed-by:")) {
            String query = "repo:" + repository.fullName() + " is:pr is:closed " + role + login;
            GitHubSearchResponse response = translating(() -> requireBody(get(gitHubRestClient, pat, uri -> uri.path("/search/issues").queryParam("q", "{query}")
                    .queryParam("sort", "updated").queryParam("order", "desc").queryParam("per_page", SEARCH_RESULTS).build(query))
                    .retrieve().body(GitHubSearchResponse.class), "Missing search response from GitHub"));
            for (GitHubSearchResponse.Item item : Optional.ofNullable(response.items()).orElse(ImmutableList.of())) {
                closed(item).ifPresent(pull -> pulls.putIfAbsent(pull.number(), pull));
            }
        }
        return pulls.values().stream().sorted(Comparator.comparing(ClosedPull::closedAt).reversed()).collect(toImmutableList());
    }

    /**
     * The repository's pull requests closed on the given days, by anyone, oldest close first, from GitHub search. A range holding more than
     * {@code limit} is refused rather than read in part, and so is an answer GitHub marks incomplete.
     */
    public List<ClosedPull> closedPullsBetween(String pat, RepoRef repository, LocalDate first, LocalDate last, int limit)
    {
        requirePat(pat);
        checkArgument(!last.isBefore(first), "The range of days ends before it starts");
        checkArgument(limit > 0 && limit <= SEARCH_RESULTS, "Invalid limit");
        String query = "repo:" + repository.fullName() + " is:pr is:closed closed:" + first + ".." + last;
        GitHubSearchResponse response = translating(() -> requireBody(get(gitHubRestClient, pat, uri -> uri.path("/search/issues").queryParam("q", "{query}")
                .queryParam("per_page", SEARCH_RESULTS).build(query)).retrieve().body(GitHubSearchResponse.class), "Missing search response from GitHub"));
        if (Boolean.TRUE.equals(response.incompleteResults())) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "GitHub's search did not finish; try again");
        }
        checkArgument(response.totalCount() <= limit, "%s pull requests were closed from %s to %s; Learn reads at most %s a run, so choose fewer days",
                response.totalCount(), first, last, limit);
        return Optional.ofNullable(response.items()).orElse(ImmutableList.of()).stream().map(GitHubHarvestClient::closed).flatMap(Optional::stream)
                .sorted(Comparator.comparing(ClosedPull::closedAt)).collect(toImmutableList());
    }

    /**
     * The repository's closed pull requests a person names: the one with the typed number or link, or those whose titles have every
     * typed word, most recently updated first. Characters GitHub search reads as syntax are dropped, so the repository and state stay fixed.
     */
    public List<ClosedPull> findClosedPulls(String pat, RepoRef repository, String typed)
    {
        requirePat(pat);
        Matcher link = LINK.matcher(typed.strip());
        if (link.matches()) {
            checkArgument((link.group(1) + "/" + link.group(2)).equalsIgnoreCase(repository.fullName()),
                    "Only a pull request of %s, the repository this workspace learns from, can be learned from", repository.fullName());
            return closedPull(pat, repository, Integer.parseInt(link.group(3)));
        }
        Matcher number = NUMBER.matcher(typed.strip());
        if (number.matches()) {
            return closedPull(pat, repository, Integer.parseInt(number.group(1)));
        }
        String words = Arrays.stream(typed.replaceAll("[^\\p{L}\\p{N}_./-]+", " ").strip().split(" +")).filter(word -> !word.isEmpty()).limit(SEARCH_WORDS)
                .map(word -> "\"" + word + "\"").collect(joining(" "));
        if (words.isEmpty()) {
            return ImmutableList.of();
        }
        String query = "repo:" + repository.fullName() + " is:pr is:closed in:title " + words;
        GitHubSearchResponse response = translating(() -> requireBody(get(gitHubRestClient, pat, uri -> uri.path("/search/issues").queryParam("q", "{query}")
                .queryParam("sort", "updated").queryParam("order", "desc").queryParam("per_page", FOUND_RESULTS).build(query))
                .retrieve().body(GitHubSearchResponse.class), "Missing search response from GitHub"));
        return Optional.ofNullable(response.items()).orElse(ImmutableList.of()).stream().map(GitHubHarvestClient::closed).flatMap(Optional::stream)
                .collect(toImmutableList());
    }

    /** The pull request with this number while it is closed; an open one, an issue or a missing number is none. */
    private List<ClosedPull> closedPull(String pat, RepoRef repository, int number)
    {
        try {
            GitHubSearchResponse.Item item = translating(() -> requireBody(get(gitHubRestClient, pat, "/repos/{owner}/{repo}/issues/{number}", repository.owner(),
                    repository.repo(), number).retrieve().body(GitHubSearchResponse.Item.class), "GitHub returned no pull request"));
            return closed(item).stream().collect(toImmutableList());
        }
        catch (ResponseStatusException missing) {
            if (missing.getStatusCode().value() == HttpStatus.NOT_FOUND.value()) {
                return ImmutableList.of();
            }
            throw missing;
        }
    }

    /** A search hit or an issue read as a closed pull request; an issue or an open pull request is none. */
    private static Optional<ClosedPull> closed(GitHubSearchResponse.Item item)
    {
        return item.pullRequest() == null || item.closedAt() == null ? Optional.empty()
                : Optional.of(new ClosedPull(item.number(), item.title(), item.closedAt(), item.pullRequest().mergedAt() != null));
    }

    /** One closed pull request's review threads, reviews and comments; empty when it is open or gone. */
    public Optional<PullDiscussion> discussion(String pat, RepoRef repository, int number)
    {
        Optional<PullNode> found = pullRequest(pat, repository, number, QUERY).filter(pull -> pull.closedAt().isPresent());
        if (found.isEmpty()) {
            return Optional.empty();
        }
        PullNode pull = found.orElseThrow();
        List<ReviewThread> threads = nodes(pull.reviewThreads()).stream()
                .map(thread -> new ReviewThread(thread.id().orElse(""), thread.isResolved(), thread.isOutdated(), thread.path(), anchor(thread), nodes(thread.comments()).stream()
                        .map(comment -> note(comment, comment.createdAt(), canPush(comment.pullRequestReview()))).collect(toImmutableList())))
                .collect(toImmutableList());
        List<Note> reviews = nodes(pull.reviews()).stream().map(review -> note(review, review.submittedAt(), review.authorCanPushToRepository())).collect(toImmutableList());
        // Only reviews say whether their author can push, so a conversation comment is a maintainer's when its author reviewed this pull request
        // with push access.
        Set<String> maintainers = Stream.concat(reviews.stream(), threads.stream().flatMap(thread -> thread.comments().stream()))
                .filter(Note::maintainer).map(Note::author).collect(toImmutableSet());
        return Optional.of(new PullDiscussion(pull.number(), pull.title().orElse(""), pull.url().orElse(""), pull.merged(), pull.closedAt().orElseThrow(),
                pull.headRefOid().filter(Checks::isSha), nodes(pull.files()).stream().flatMap(file -> file.path().stream()).collect(toImmutableList()), threads, reviews,
                nodes(pull.comments()).stream().map(comment -> note(comment, comment.createdAt(), maintainers.contains(login(comment.author())))).collect(toImmutableList())));
    }

    /** Where the thread's first comment was written; none when GitHub names no commit for it. */
    private static Optional<ThreadAnchor> anchor(ThreadNode thread)
    {
        return nodes(thread.comments()).stream().findFirst().flatMap(NoteNode::originalCommit).flatMap(Commit::oid).filter(Checks::isSha)
                .map(commit -> new ThreadAnchor(commit, thread.diffSide().orElse("RIGHT"), thread.originalStartLine(), thread.originalLine()));
    }

    /** A pull request's submitted reviews, with the head each was given on, and the first comment of each review thread; empty when it is gone. */
    public Optional<PullReplay> replay(String pat, RepoRef repository, int number)
    {
        Optional<PullNode> found = pullRequest(pat, repository, number, REPLAY_QUERY);
        if (found.isEmpty()) {
            return Optional.empty();
        }
        PullNode pull = found.orElseThrow();
        List<SubmittedReview> reviews = nodes(pull.reviews()).stream().filter(review -> review.submittedAt().isPresent())
                .map(review -> new SubmittedReview(login(review.author()), bot(review.author()), review.authorCanPushToRepository(), review.state().orElse(""),
                        review.submittedAt().orElseThrow(), review.commit().flatMap(Commit::oid)))
                .collect(toImmutableList());
        List<ThreadStart> threads = nodes(pull.reviewThreads()).stream()
                .filter(thread -> thread.path().isPresent() && !nodes(thread.comments()).isEmpty())
                .map(thread -> {
                    NoteNode first = nodes(thread.comments()).getFirst();
                    return new ThreadStart(thread.path().orElseThrow(), thread.diffSide().orElse("RIGHT"), thread.line(), thread.startLine(), thread.originalLine(),
                            thread.originalStartLine(), note(first, first.createdAt(), canPush(first.pullRequestReview())), first.originalCommit().flatMap(Commit::oid));
                })
                .collect(toImmutableList());
        return Optional.of(new PullReplay(pull.number(), pull.title().orElse(""), pull.url().orElse(""), pull.merged(), login(pull.author()), pull.baseRefName().orElse(""),
                pull.mergeCommit().flatMap(Commit::oid), reviews, threads));
    }

    private Optional<PullNode> pullRequest(String pat, RepoRef repository, int number, String query)
    {
        requirePat(pat);
        checkArgument(number > 0, "Invalid pull request number");
        GraphQlResponse<PullData> response = translating(() -> graphqlData(graphql(graphQlRestClient, pat, query,
                ImmutableMap.of("owner", repository.owner(), "repo", repository.repo(), "number", number)), PullData.class));
        if (response.errors().stream().anyMatch(error -> !error.type().equals(Optional.of("NOT_FOUND")))) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "GitHub could not read pull request #" + number);
        }
        return response.data().orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_GATEWAY, "GitHub returned no pull request")).repository()
                .flatMap(PullRepository::pullRequest);
    }

    private static boolean bot(Optional<Author> author)
    {
        return author.flatMap(Author::type).filter("Bot"::equals).isPresent() || login(author).endsWith("[bot]");
    }

    /**
     * A maintainer is someone who can push to the repository. GitHub's author association is no proxy for that: MEMBER also covers
     * organization members who can only triage.
     */
    private static boolean canPush(Optional<NoteNode> review)
    {
        return review.map(NoteNode::authorCanPushToRepository).orElse(false);
    }

    private static String login(Optional<Author> author)
    {
        return author.flatMap(Author::login).orElse("ghost");
    }

    private static Note note(NoteNode node, Optional<Instant> at, boolean maintainer)
    {
        return new Note(node.id().orElse(""), login(node.author()), bot(node.author()), maintainer, node.body().orElse(""), node.url().orElse(""), at.orElse(Instant.EPOCH));
    }

    private static <T> List<T> nodes(Optional<Connection<T>> connection)
    {
        return connection.map(Connection::nodes).orElse(ImmutableList.of());
    }

    private record PullData(Optional<PullRepository> repository) {}

    private record PullRepository(Optional<PullNode> pullRequest) {}

    private record PullNode(int number, Optional<String> title, Optional<String> url, boolean merged, Optional<Instant> closedAt, Optional<String> baseRefName,
            Optional<Author> author, Optional<Commit> mergeCommit, Optional<String> headRefOid, Optional<Connection<FileNode>> files,
            Optional<Connection<ThreadNode>> reviewThreads, Optional<Connection<NoteNode>> reviews, Optional<Connection<NoteNode>> comments) {}

    private record FileNode(Optional<String> path) {}

    private record ThreadNode(Optional<String> id, boolean isResolved, boolean isOutdated, Optional<String> path, Optional<String> diffSide, Optional<Integer> line,
            Optional<Integer> startLine, Optional<Integer> originalLine, Optional<Integer> originalStartLine, Optional<Connection<NoteNode>> comments) {}

    /** A review, or a comment and the review it belongs to. */
    private record NoteNode(Optional<String> id, Optional<Author> author, Optional<String> body, Optional<String> url, Optional<Instant> createdAt,
            Optional<Instant> submittedAt, boolean authorCanPushToRepository, Optional<NoteNode> pullRequestReview, Optional<String> state, Optional<Commit> commit,
            Optional<Commit> originalCommit) {}

    private record Author(@JsonProperty("__typename") Optional<String> type, Optional<String> login) {}

    private record Commit(Optional<String> oid) {}

    private record Connection<T>(List<T> nodes)
    {
        private Connection
        {
            nodes = presentNodes(nodes);
        }
    }

    public record ClosedPull(int number, String title, Instant closedAt, boolean merged)
    {
        public ClosedPull
        {
            requireNonNull(title, "title is null");
            requireNonNull(closedAt, "closedAt is null");
        }
    }

    /**
     * A closed pull request's discussion.
     *
     * @param lastHead the head the pull request had when it closed
     * @param files the files the pull request changes, as GitHub lists them, up to 100
     */
    public record PullDiscussion(int number, String title, String url, boolean merged, Instant closedAt, Optional<String> lastHead, List<String> files,
            List<ReviewThread> threads, List<Note> reviews, List<Note> comments)
    {
        public PullDiscussion
        {
            requireNonNull(lastHead, "lastHead is null");
            files = ImmutableList.copyOf(files);
            threads = ImmutableList.copyOf(threads);
            reviews = ImmutableList.copyOf(reviews);
            comments = ImmutableList.copyOf(comments);
        }
    }

    /**
     * A review thread on code; outdated when the code under it changed afterwards.
     *
     * @param anchor where its first comment was written; none when GitHub names no commit for it
     */
    public record ReviewThread(String id, boolean resolved, boolean outdated, Optional<String> path, Optional<ThreadAnchor> anchor, List<Note> comments)
    {
        public ReviewThread
        {
            requireNonNull(anchor, "anchor is null");
            comments = ImmutableList.copyOf(comments);
        }
    }

    /**
     * The commit a review thread's first comment was written on, its diff side, and the lines it covered in that commit.
     *
     * @param side RIGHT for lines of the commit, LEFT for lines the pull request removed from its base
     */
    public record ThreadAnchor(String commit, String side, Optional<Integer> startLine, Optional<Integer> line)
    {
        public ThreadAnchor
        {
            checkArgument(Checks.isSha(commit), "commit must be a full commit ID");
            checkArgument(side.equals("LEFT") || side.equals("RIGHT"), "side must be LEFT or RIGHT");
            requireNonNull(startLine, "startLine is null");
            requireNonNull(line, "line is null");
        }
    }

    /**
     * A comment, review body or reply as GitHub reports it.
     *
     * @param maintainer whether its author can push to the repository
     */
    public record Note(String id, String author, boolean bot, boolean maintainer, String body, String url, Instant at) {}

    /**
     * A pull request as its reviewers saw it, for replaying its review.
     *
     * @param mergeCommit the merge, squash or last rebased commit; its first parent is the base the change landed on
     */
    public record PullReplay(int number, String title, String url, boolean merged, String author, String baseRef, Optional<String> mergeCommit,
            List<SubmittedReview> reviews, List<ThreadStart> threads)
    {
        public PullReplay
        {
            requireNonNull(title, "title is null");
            requireNonNull(author, "author is null");
            requireNonNull(baseRef, "baseRef is null");
            requireNonNull(mergeCommit, "mergeCommit is null");
            reviews = ImmutableList.copyOf(reviews);
            threads = ImmutableList.copyOf(threads);
        }
    }

    /**
     * A submitted review and the head it was given on.
     *
     * @param maintainer whether its author can push to the repository
     * @param commit the pull request's head at the review; GitHub drops it once a force-push lets that commit be collected
     */
    public record SubmittedReview(String author, boolean bot, boolean maintainer, String state, Instant at, Optional<String> commit)
    {
        public SubmittedReview
        {
            requireNonNull(author, "author is null");
            requireNonNull(at, "at is null");
            requireNonNull(commit, "commit is null");
        }
    }

    /**
     * The first comment of a review thread and where it sits.
     *
     * @param side LEFT for the base side of the diff, RIGHT for the head side
     * @param line the line at the pull request's latest head, empty once the code under the thread changed
     * @param originalLine the line at the commit the comment was written on
     */
    public record ThreadStart(String path, String side, Optional<Integer> line, Optional<Integer> startLine, Optional<Integer> originalLine,
            Optional<Integer> originalStartLine, Note comment, Optional<String> originalCommit)
    {
        public ThreadStart
        {
            requireNonNull(path, "path is null");
            requireNonNull(side, "side is null");
            requireNonNull(comment, "comment is null");
            requireNonNull(originalCommit, "originalCommit is null");
        }
    }
}
