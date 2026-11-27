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
import io.github.shiftinglabs.shifting.app.repository.github.GitHubAccountClient.UserIdentity;
import io.github.shiftinglabs.shifting.core.domain.PrReviewState;
import io.github.shiftinglabs.shifting.core.domain.PrTimelineEvent;
import io.github.shiftinglabs.shifting.core.domain.StoredPrDetail;
import io.github.shiftinglabs.shifting.core.domain.TeamActivityEvent;
import io.github.shiftinglabs.shifting.core.hosting.HostingAccess;
import io.github.shiftinglabs.shifting.core.hosting.HostingPerson;
import io.github.shiftinglabs.shifting.core.hosting.TeamActivityReader;
import io.github.shiftinglabs.shifting.core.hosting.TeamIdentity;
import io.github.shiftinglabs.shifting.core.hosting.TeamObservation;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static io.github.shiftinglabs.shifting.app.repository.github.GitHubApiSupport.LENIENT_JSON;
import static io.github.shiftinglabs.shifting.app.repository.github.GitHubApiSupport.get;
import static io.github.shiftinglabs.shifting.app.repository.github.GitHubApiSupport.requireBody;
import static io.github.shiftinglabs.shifting.app.repository.github.GitHubApiSupport.requirePat;
import static io.github.shiftinglabs.shifting.app.repository.github.GitHubApiSupport.translating;
import static io.github.shiftinglabs.shifting.app.repository.github.GitHubRateLimitException.isRateLimit;
import static io.github.shiftinglabs.shifting.core.hosting.HostingServer.GITHUB_COM;
import static java.util.Objects.requireNonNull;

/** Bounded read-only observations; neither public events nor these repository pages are a complete audit log. */
@Component
public class GitHubTeamActivityClient
        implements TeamActivityReader
{
    private static final Pattern REPOSITORY = Pattern.compile("[A-Za-z0-9_-]{1,100}/[A-Za-z0-9_.-]{1,100}");
    private static final Pattern LOGIN = Pattern.compile("[A-Za-z0-9-]+(?:\\[bot\\])?");
    private final RestClient client;
    private final GitHubAccountClient accounts;

    public GitHubTeamActivityClient(@Qualifier("gitHubRestClient") RestClient client, GitHubAccountClient accounts)
    {
        this.client = requireNonNull(client, "client is null");
        this.accounts = requireNonNull(accounts, "accounts is null");
    }

    @Override
    public HostingPerson person(HostingAccess access, String login)
    {
        UserIdentity identity = accounts.fetchUserIdentity(token(access), Optional.of(login));
        return new HostingPerson(identity.id(), identity.login(), identity.name().filter(value -> !value.isBlank()).orElse(identity.login()),
                identity.avatarUrl().orElse(""));
    }

    /** GitHub keeps 30 days of public events, as many as one pass reads back. */
    @Override
    public TeamObservation personActivity(HostingAccess access, String login, TeamIdentity identity)
    {
        String token = token(access);
        checkArgument(LOGIN.matcher(login).matches(), "Invalid GitHub login");
        Collector collector = new Collector(identity);
        // GitHub limits this public stream to 300 events from the last 30 days, including unrelated event kinds.
        GitHubPaginator.forEachPage(3, page -> collector.rateLimited ? ImmutableList.of()
                : collector.read("public events for " + login, () -> array(token, "/users/" + login + "/events/public", page, ""))
                        .map(ImmutableList::copyOf).orElse(ImmutableList.of()),
                rows -> rows.forEach(row -> collector.accept(() -> collector.publicEvent(decode(row, PublicEvent.class)))));
        return collector.result();
    }

    @Override
    public TeamObservation repositoryActivity(HostingAccess access, String repository, TeamIdentity identity, int offset,
            BiFunction<Integer, Instant, Optional<StoredPrDetail>> cachedDetails)
    {
        String token = token(access);
        checkArgument(REPOSITORY.matcher(repository).matches() && !repository.endsWith("/.") && !repository.endsWith("/.."), "Invalid GitHub repository");
        Collector collector = new Collector(identity);
        String prefix = "/repos/" + repository;
        Map<Integer, Subject> subjects = new LinkedHashMap<>();
        collector.read(repository + " issues/PRs", () -> array(token, prefix + "/issues", 1, "issues"))
                .ifPresent(rows -> collector.each(rows, Subject.class, item -> {
                    subjects.put(item.number().orElse(0), item);
                    collector.subject(repository, item, "REPOSITORY");
                }));
        collector.read(repository + " comments", () -> array(token, prefix + "/issues/comments", 1, "comments"))
                .ifPresent(rows -> collector.each(rows, Comment.class, comment -> {
                    int number = urlNumber(comment.issueUrl().orElse(""));
                    Optional<Subject> subject = Optional.ofNullable(subjects.get(number));
                    boolean pull = subject.map(Subject::pull).orElseGet(() -> comment.htmlUrl().orElse("").contains("/pull/"));
                    collector.comment(repository, number, comment, subject, pull ? "PR_COMMENT" : "ISSUE_COMMENT", "REPOSITORY");
                }));
        collector.read(repository + " review comments", () -> array(token, prefix + "/pulls/comments", 1, "comments"))
                .ifPresent(rows -> collector.each(rows, Comment.class, comment -> {
                    int number = urlNumber(comment.pullRequestUrl().orElse(""));
                    collector.comment(repository, number, comment, Optional.ofNullable(subjects.get(number)), "PR_REVIEW_COMMENT", "REPOSITORY");
                }));
        List<Subject> pulls = subjects.values().stream().filter(Subject::pull).toList();
        // ponytail: five PR detail/review/timeline groups per repository pass; rotate through the newest page rather than unbounded fan-out.
        for (int index = 0; index < Math.min(5, pulls.size()) && !collector.rateLimited; index++) {
            Subject summary = pulls.get(Math.floorMod(offset + index, pulls.size()));
            int number = summary.number().orElse(0);
            Optional<StoredPrDetail> cached = summary.updatedAt()
                    .flatMap(updated -> collector.read(repository + " cached PR #" + number, () -> Instant.parse(updated)))
                    .flatMap(updatedAt -> cachedDetails.apply(number, updatedAt));
            if (cached.isEmpty() || !cachedPull(collector, repository, summary, cached.orElseThrow(), identity)) {
                collector.read(repository + " PR #" + number, () -> object(token, prefix + "/pulls/" + number))
                        .ifPresent(detail -> collector.accept(() -> collector.pull(repository, decode(detail, Subject.class), "REPOSITORY")));
            }
            if (cached.isEmpty() || !cachedReviews(collector, repository, number, summary, cached.orElseThrow(), identity)) {
                collector.read(repository + " reviews #" + number, () -> array(token, prefix + "/pulls/" + number + "/reviews", 1, ""))
                        .ifPresent(reviews -> collector.each(reviews, Review.class, review -> collector.review(repository, number, review, Optional.of(summary), "REPOSITORY")));
            }
            if (cached.isEmpty() || !cachedTimeline(collector, repository, number, summary, cached.orElseThrow(), identity)) {
                timeline(token, prefix + "/issues/" + number + "/timeline", repository, number, summary, collector);
            }
        }
        return collector.result();
    }

    private static boolean cachedPull(Collector collector, String repository, Subject subject, StoredPrDetail cached, TeamIdentity identity)
    {
        Optional<Instant> mergedAt = Optional.ofNullable(cached.raw().mergedAt());
        if (mergedAt.isEmpty()) {
            return true; // The repository issue page already supplied the open/closed subject.
        }
        Optional<Account> actor = cached.timeline().stream().filter(event -> event.event().equals("merged") && event.localEventKey().isEmpty()).findFirst()
                .flatMap(event -> cachedActor(identity, subject, event.actor()));
        actor.ifPresent(mergedBy -> collector.pull(repository, subject.mergedBy(mergedAt.orElseThrow().toString(), mergedBy), "CACHED_DETAIL"));
        return actor.isPresent();
    }

    private static boolean cachedReviews(Collector collector, String repository, int number, Subject subject, StoredPrDetail cached, TeamIdentity identity)
    {
        List<PrReviewState> reviews = cached.reviews().stream().filter(review -> !review.state().equalsIgnoreCase("pending")).collect(toImmutableList());
        if (reviews.stream().anyMatch(review -> review.remoteId() == null || review.submittedAt() == null || cachedActor(identity, subject, review.login()).isEmpty())) {
            return false;
        }
        for (PrReviewState review : reviews) {
            collector.review(repository, number, new Review(review.remoteId(), Optional.of(review.state()), cachedActor(identity, subject, review.login()),
                    Optional.of(review.submittedAt().toString()), Optional.ofNullable(review.body())), Optional.of(subject), "CACHED_DETAIL");
        }
        return true;
    }

    private static boolean cachedTimeline(Collector collector, String repository, int number, Subject subject, StoredPrDetail cached, TeamIdentity identity)
    {
        List<PrTimelineEvent> requests = cached.timeline().stream()
                .filter(event -> event.event().equals("review_requested") && event.localEventKey().isEmpty()).collect(toImmutableList());
        if (requests.stream().anyMatch(event -> event.timestamp() == null || cachedActor(identity, subject, event.actor()).isEmpty()
                || cachedActor(identity, subject, event.payload().requestedReviewer()).isEmpty())) {
            return false;
        }
        for (PrTimelineEvent event : requests) {
            collector.reviewRequest(repository, number, cachedActor(identity, subject, event.actor()), Optional.of(subject),
                    cachedActor(identity, subject, event.payload().requestedReviewer()), Optional.of(event.timestamp().toString()), "CACHED_DETAIL");
        }
        return true;
    }

    /** The subject's author when the login names them, else the viewer or a member, who are the only other accounts whose ids are known. */
    private static Optional<Account> cachedActor(TeamIdentity identity, Subject subject, String login)
    {
        return Optional.ofNullable(login).flatMap(name -> subject.user().filter(user -> user.login().orElse("").equalsIgnoreCase(name) && user.id() > 0)
                .or(() -> knownId(identity, name).map(id -> new Account(id, Optional.of(name)))));
    }

    private static Optional<Long> knownId(TeamIdentity identity, String login)
    {
        return login.equalsIgnoreCase(identity.viewerLogin()) ? Optional.of(identity.viewerId())
                : identity.members().entrySet().stream().filter(entry -> entry.getValue().equalsIgnoreCase(login)).map(Map.Entry::getKey).findFirst();
    }

    /** Timeline pages are oldest-first; retain the first and last page without walking an unbounded history. */
    private void timeline(String token, String path, String repository, int number, Subject subject, Collector collector)
    {
        collector.read(repository + " timeline #" + number, () -> {
            ResponseEntity<JsonNode> response = translating(() -> get(client, token, uri -> uri.path(path).queryParam("per_page", 100).queryParam("page", 1).build())
                    .retrieve().toEntity(JsonNode.class));
            checkArgument(requireBody(response.getBody(), "Missing GitHub timeline").isArray(), "Invalid GitHub timeline");
            return response;
        }).ifPresent(response -> {
            collector.each(response.getBody(), TimelineEvent.class, event -> collector.timelineEvent(repository, number, subject, event));
            int last = lastPage(Optional.ofNullable(response.getHeaders().getFirst("Link")).orElse(""));
            if (last > 1) {
                collector.read(repository + " latest timeline #" + number, () -> array(token, path, last, ""))
                        .ifPresent(rows -> collector.each(rows, TimelineEvent.class, event -> collector.timelineEvent(repository, number, subject, event)));
            }
        });
    }

    static int lastPage(String links)
    {
        for (String link : links.split(",")) {
            if (link.contains("rel=\"last\"")) {
                Matcher page = Pattern.compile("[?&]page=([0-9]+)(?:[&>])").matcher(link);
                if (page.find()) {
                    try {
                        return Integer.parseInt(page.group(1));
                    }
                    catch (NumberFormatException ignored) {
                        return 1;
                    }
                }
            }
        }
        return 1;
    }

    private JsonNode object(String token, String path)
    {
        return requireBody(translating(() -> get(client, token, path).retrieve().body(JsonNode.class)), "GitHub returned an empty activity response");
    }

    private JsonNode array(String token, String path, int page, String mode)
    {
        JsonNode result = requireBody(translating(() -> get(client, token, uri -> {
            uri.path(path).queryParam("per_page", 100).queryParam("page", page);
            if (!mode.isEmpty()) {
                uri.queryParam("sort", "updated").queryParam("direction", "desc").queryParam("since", Instant.now().minus(LOOK_BACK));
            }
            if (mode.equals("issues")) {
                uri.queryParam("state", "all");
            }
            return uri.build();
        }).retrieve().body(JsonNode.class)), "GitHub returned an empty activity response");
        checkArgument(result.isArray(), "Invalid GitHub activity response");
        return result;
    }

    static int urlNumber(String url)
    {
        try {
            return Integer.parseInt(url.substring(url.lastIndexOf('/') + 1));
        }
        catch (NumberFormatException ignored) {
            return 0;
        }
    }

    private static String token(HostingAccess access)
    {
        checkArgument(access.server().equals(GITHUB_COM), "This operation requires a GitHub.com account");
        requirePat(access.token());
        return access.token();
    }

    static final class Collector
    {
        private final TeamIdentity identity;
        private final Map<String, TeamActivityEvent> events = new LinkedHashMap<>();
        private final List<String> errors = new ArrayList<>();
        private boolean rateLimited;

        Collector(TeamIdentity identity)
        {
            this.identity = identity;
        }

        <T> Optional<T> read(String label, Supplier<T> request)
        {
            if (rateLimited) {
                return Optional.empty();
            }
            try {
                return Optional.of(request.get());
            }
            catch (RuntimeException failure) {
                rateLimited = isRateLimit(failure);
                errors.add(label + (rateLimited ? ": GitHub rate limit; collection paused" : ": unavailable (" + failure.getClass().getSimpleName() + ")"));
                return Optional.empty();
            }
        }

        <T> void each(JsonNode rows, Class<T> type, Consumer<T> mapping)
        {
            rows.forEach(row -> accept(() -> mapping.accept(decode(row, type))));
        }

        void accept(Runnable mapping)
        {
            try {
                mapping.run();
            }
            catch (IllegalArgumentException | DateTimeParseException failure) {
                String message = "A malformed GitHub activity record was skipped";
                if (!errors.contains(message)) {
                    errors.add(message);
                }
            }
        }

        void timelineEvent(String repository, int number, Subject subject, TimelineEvent event)
        {
            if (event.event().equals(Optional.of("review_requested"))) {
                reviewRequest(repository, number, event.actor(), Optional.of(subject), event.requestedReviewer(), event.createdAt(), "REPOSITORY");
            }
        }

        private void reviewRequest(String repository, int number, Optional<Account> actor, Optional<Subject> subject, Optional<Account> reviewer, Optional<String> time,
                String source)
        {
            long actorId = id(actor);
            long reviewerId = id(reviewer);
            if (actorId <= 0 || reviewerId <= 0 || number <= 0 || time.orElse("").isBlank()) {
                return;
            }
            Instant requestedAt = Instant.parse(time.orElseThrow());
            String key = "review-request:" + repository.toLowerCase(Locale.ROOT) + "#" + number + ":" + actorId + ":" + reviewerId + ":" + requestedAt;
            List<Long> direct = new ArrayList<>();
            if (actorId != reviewerId) {
                if (actorId == identity.viewerId() && identity.members().containsKey(reviewerId)) {
                    direct.add(reviewerId);
                }
                else if (reviewerId == identity.viewerId() && identity.members().containsKey(actorId)) {
                    direct.add(actorId);
                }
            }
            add(key, "REVIEW_REQUESTED", repository, number, actor, subject, time, "", source, direct);
        }

        void publicEvent(PublicEvent event)
        {
            String repository = event.repo().flatMap(Repository::name).orElse("");
            if (!REPOSITORY.matcher(repository).matches() || repository.endsWith("/.") || repository.endsWith("/..")) {
                return;
            }
            Optional<Payload> payload = event.payload();
            String action = payload.flatMap(Payload::action).orElse("");
            Optional<Subject> subject = payload.flatMap(Payload::pullRequest).or(() -> payload.flatMap(Payload::issue));
            int number = subject.flatMap(Subject::number).or(() -> payload.flatMap(Payload::number)).orElse(0);
            String type = event.type().orElse("");
            if (type.equals("IssueCommentEvent") && action.equals("created")) {
                String kind = subject.map(Subject::pull).orElse(false) ? "PR_COMMENT" : "ISSUE_COMMENT";
                payload.flatMap(Payload::comment).ifPresent(comment -> comment(repository, number, comment, subject, kind, "PUBLIC_EVENTS"));
            }
            else if (type.equals("PullRequestReviewCommentEvent") && action.equals("created")) {
                payload.flatMap(Payload::comment).ifPresent(comment -> comment(repository, number, comment, subject, "PR_REVIEW_COMMENT", "PUBLIC_EVENTS"));
            }
            else if (type.equals("PullRequestReviewEvent")) {
                payload.flatMap(Payload::review).ifPresent(review -> review(repository, number, review, subject, "PUBLIC_EVENTS"));
            }
            else if (type.equals("PullRequestEvent")) {
                String kind = action.equals("opened") ? "PR_OPENED" : action.equals("closed") && subject.map(Subject::merged).orElse(false) ? "PR_MERGED"
                        : action.equals("review_requested") ? "REVIEW_REQUESTED" : "";
                if (kind.equals("REVIEW_REQUESTED")) {
                    reviewRequest(repository, number, event.actor(), subject, payload.flatMap(Payload::requestedReviewer), event.createdAt(), "PUBLIC_EVENTS");
                }
                else if (!kind.isEmpty()) {
                    add(subjectKey(repository, number, kind), kind, repository, number, event.actor(), subject, event.createdAt(), "", "PUBLIC_EVENTS");
                }
            }
            else if (type.equals("IssuesEvent") && (action.equals("opened") || action.equals("closed"))) {
                String kind = action.equals("opened") ? "ISSUE_OPENED" : "ISSUE_CLOSED";
                String key = subjectKey(repository, number, kind) + (action.equals("closed") ? ":" + event.createdAt().orElse("") : "");
                add(key, kind, repository, number, event.actor(), subject, event.createdAt(), "", "PUBLIC_EVENTS");
            }
        }

        void subject(String repository, Subject subject, String source)
        {
            int number = subject.number().orElse(0);
            String kind = subject.pull() ? "PR_OPENED" : "ISSUE_OPENED";
            add(subjectKey(repository, number, kind), kind, repository, number, subject.user(), Optional.of(subject), subject.createdAt(), "", source);
            if (subject.pull()) {
                add(subjectKey(repository, number, "PR_MERGED"), "PR_MERGED", repository, number, subject.mergedBy(), Optional.of(subject),
                        subject.pullRequest().flatMap(PullRequestLink::mergedAt), "", source);
            }
            else if (id(subject.closedBy()) > 0) {
                add(subjectKey(repository, number, "ISSUE_CLOSED") + ":" + subject.closedAt().orElse(""), "ISSUE_CLOSED", repository, number,
                        subject.closedBy(), Optional.of(subject), subject.closedAt(), "", source);
            }
        }

        void pull(String repository, Subject pull, String source)
        {
            int number = pull.number().orElse(0);
            add(subjectKey(repository, number, "PR_OPENED"), "PR_OPENED", repository, number, pull.user(), Optional.of(pull), pull.createdAt(), "", source);
            add(subjectKey(repository, number, "PR_MERGED"), "PR_MERGED", repository, number, pull.mergedBy(), Optional.of(pull), pull.mergedAt(), "", source);
        }

        void comment(String repository, int number, Comment comment, Optional<Subject> subject, String kind, String source)
        {
            if (comment.id() <= 0) {
                return;
            }
            String key = (kind.equals("PR_REVIEW_COMMENT") ? "review-comment:" : "issue-comment:") + comment.id();
            add(key, kind, repository, number, comment.user(), subject, comment.createdAt(), comment.body().orElse(""), source);
        }

        void review(String repository, int number, Review review, Optional<Subject> subject, String source)
        {
            if (review.id() > 0 && !review.state().orElse("").equalsIgnoreCase("pending")) {
                add("review:" + review.id(), "PR_REVIEWED", repository, number, review.user(), subject, review.submittedAt(), review.body().orElse(""), source);
            }
        }

        private void add(String key, String kind, String repository, int number, Optional<Account> actor, Optional<Subject> subject, Optional<String> time, String body,
                String source)
        {
            add(key, kind, repository, number, actor, subject, time, body, source, ImmutableList.of());
        }

        private void add(String key, String kind, String repository, int number, Optional<Account> actor, Optional<Subject> subject, Optional<String> time, String body,
                String source, List<Long> explicitInteractions)
        {
            if (number <= 0 || time.orElse("").isBlank()) {
                return;
            }
            Instant occurredAt;
            try {
                occurredAt = Instant.parse(time.orElseThrow());
            }
            catch (DateTimeParseException ignored) {
                return;
            }
            if (occurredAt.isBefore(Instant.now().minusSeconds(90L * 86400)) || occurredAt.isAfter(Instant.now().plusSeconds(300))) {
                return;
            }
            long actorId = id(actor);
            Optional<Account> author = subject.flatMap(Subject::user);
            long authorId = id(author);
            if (actorId <= 0 && (!kind.equals("PR_MERGED") || authorId <= 0)) {
                return;
            }
            List<Long> direct = new ArrayList<>(explicitInteractions);
            direct.addAll(identity.directInteractions(actorId, body, kind.equals("PR_REVIEWED") ? Optional.of(authorId) : Optional.empty()));
            if (!identity.members().containsKey(actorId) && !identity.members().containsKey(authorId) && direct.isEmpty() && actorId != identity.viewerId()) {
                return;
            }
            String title = subject.flatMap(Subject::title).orElse(repository + "#" + number);
            String url = "https://github.com/" + repository + (kind.startsWith("ISSUE_") ? "/issues/" : "/pull/") + number;
            TeamActivityEvent fact = new TeamActivityEvent(key, TeamActivityEvent.Kind.valueOf(kind), actorId, actor.flatMap(Account::login).orElse("unknown"),
                    repository.toLowerCase(Locale.ROOT), number, title.length() > 500 ? title.substring(0, 500) : title, url, occurredAt,
                    authorId > 0 ? Optional.of(authorId) : Optional.empty(),
                    author.flatMap(Account::login).filter(value -> !value.isBlank()), TeamActivityEvent.Source.valueOf(source), direct);
            events.merge(key, fact, TeamActivityEvent::merge);
        }

        TeamObservation result()
        {
            return new TeamObservation(ImmutableList.copyOf(events.values()), errors, rateLimited);
        }
    }

    private static String subjectKey(String repository, int number, String kind)
    {
        return repository.toLowerCase(Locale.ROOT) + "#" + number + ":" + kind;
    }

    private static long id(Optional<Account> account)
    {
        return account.map(Account::id).orElse(0L);
    }

    /** A row GitHub sent in a shape these records cannot hold is skipped as malformed, like any other unreadable record. */
    static <T> T decode(JsonNode row, Class<T> type)
    {
        return LENIENT_JSON.convertValue(row, type);
    }

    /** An account as an activity row names it; the id is 0 when GitHub omits the account, as it does for deleted users. */
    record Account(long id, Optional<String> login) {}

    /** An issue or pull request from the issues page, a pull request read or a public event's payload. */
    record Subject(
            Optional<Integer> number,
            Optional<String> title,
            Optional<Account> user,
            @JsonProperty("created_at") Optional<String> createdAt,
            @JsonProperty("updated_at") Optional<String> updatedAt,
            @JsonProperty("pull_request") Optional<PullRequestLink> pullRequest,
            boolean merged,
            @JsonProperty("merged_at") Optional<String> mergedAt,
            @JsonProperty("merged_by") Optional<Account> mergedBy,
            @JsonProperty("closed_at") Optional<String> closedAt,
            @JsonProperty("closed_by") Optional<Account> closedBy)
    {
        /** An issues-page row is a pull request when GitHub links one. */
        boolean pull()
        {
            return pullRequest.isPresent();
        }

        Subject mergedBy(String at, Account by)
        {
            return new Subject(number, title, user, createdAt, updatedAt, pullRequest, merged, Optional.of(at), Optional.of(by), closedAt, closedBy);
        }
    }

    record PullRequestLink(@JsonProperty("merged_at") Optional<String> mergedAt) {}

    record Comment(
            long id,
            @JsonProperty("issue_url") Optional<String> issueUrl,
            @JsonProperty("pull_request_url") Optional<String> pullRequestUrl,
            @JsonProperty("html_url") Optional<String> htmlUrl,
            Optional<Account> user,
            @JsonProperty("created_at") Optional<String> createdAt,
            Optional<String> body) {}

    record Review(long id, Optional<String> state, Optional<Account> user, @JsonProperty("submitted_at") Optional<String> submittedAt, Optional<String> body) {}

    record TimelineEvent(
            Optional<String> event,
            Optional<Account> actor,
            @JsonProperty("requested_reviewer") Optional<Account> requestedReviewer,
            @JsonProperty("created_at") Optional<String> createdAt) {}

    record PublicEvent(
            Optional<String> type,
            Optional<Repository> repo,
            Optional<Account> actor,
            Optional<Payload> payload,
            @JsonProperty("created_at") Optional<String> createdAt) {}

    record Repository(Optional<String> name) {}

    record Payload(
            Optional<String> action,
            @JsonProperty("pull_request") Optional<Subject> pullRequest,
            Optional<Subject> issue,
            Optional<Integer> number,
            Optional<Comment> comment,
            Optional<Review> review,
            @JsonProperty("requested_reviewer") Optional<Account> requestedReviewer) {}
}
