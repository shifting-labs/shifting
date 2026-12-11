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
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.core.domain.PrActivitySummary;
import io.github.shiftinglabs.shifting.core.domain.PullRequestRef;
import io.github.shiftinglabs.shifting.core.store.AppSettingsStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static io.github.shiftinglabs.shifting.app.repository.github.GitHubApiSupport.LENIENT_JSON;
import static io.github.shiftinglabs.shifting.app.repository.github.GitHubApiSupport.get;
import static io.github.shiftinglabs.shifting.app.repository.github.GitHubApiSupport.nonBlank;
import static io.github.shiftinglabs.shifting.app.repository.github.GitHubApiSupport.requireBody;
import static io.github.shiftinglabs.shifting.app.repository.github.GitHubApiSupport.translating;
import static io.github.shiftinglabs.shifting.app.repository.github.GitHubRateLimitException.describe;
import static io.github.shiftinglabs.shifting.app.repository.github.GitHubRateLimitException.isRateLimit;
import static java.util.Objects.requireNonNull;

/** One account inbox poll, shared by every surface. Checkpoints follow successful local ingestion. */
@Component
public class GitHubNotificationClient
{
    private static final Duration OVERLAP = Duration.ofMinutes(5);
    private static final int INGESTION_TRIES = 3;
    private static final Logger log = LoggerFactory.getLogger(GitHubNotificationClient.class);
    private final RestClient client;
    private final AppSettingsStore settings;
    private final ObjectMapper mapper;
    private final Clock clock;
    private final Map<String, State> states = new ConcurrentHashMap<>();
    private final Map<String, Instant> pollAt = new HashMap<>();
    private final Map<String, String> credentials = new HashMap<>();
    // Failed reads per account, thread and version; a version that keeps failing is set aside until the thread changes.
    private final Map<String, Integer> failedIngestions = new HashMap<>();

    public GitHubNotificationClient(RestClient gitHubRestClient, AppSettingsStore settings, ObjectMapper mapper, Clock clock)
    {
        client = requireNonNull(gitHubRestClient, "gitHubRestClient is null");
        this.settings = requireNonNull(settings, "settings is null");
        this.mapper = requireNonNull(mapper, "mapper is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    public synchronized void poll(String token, String login, Consumer<GitHubNotificationRef> ingest)
    {
        String account = login.toLowerCase(Locale.ROOT);
        State previous = state(account);
        if (!token.equals(credentials.put(account, token))) {
            pollAt.remove(account);
            previous = new State(previous.completedAt(), Optional.empty(), previous.threads());
            states.put(account, previous);
        }
        Instant started = clock.instant();
        if (started.isBefore(pollAt.getOrDefault(account, Instant.MIN))) {
            return;
        }
        pollAt.put(account, started.plusSeconds(60));
        Map<String, GitHubNotificationRef> seen = new LinkedHashMap<>();
        previous.threads().forEach(thread -> seen.put(thread.id(), thread));
        Instant cutoff = previous.completedAt().orElse(started.minus(Duration.ofDays(90))).minus(OVERLAP);
        Optional<String> modified = previous.lastModified();
        Optional<RuntimeException> ingestionFailure = Optional.empty();
        try {
            for (int page = 1; page <= 200; page++) {
                int currentPage = page;
                RestClient.RequestHeadersSpec<?> request = get(client, token, uri -> uri.path("/notifications")
                        .queryParam("all", true).queryParam("participating", false).queryParam("per_page", 50).queryParam("page", currentPage).build());
                if (page == 1) {
                    modified.ifPresent(value -> request.header(HttpHeaders.IF_MODIFIED_SINCE, value));
                }
                ResponseEntity<JsonNode> response = translating(() -> request.retrieve().toEntity(JsonNode.class));
                pollAt.put(account, clock.instant().plusSeconds(pollSeconds(response.getHeaders())));
                if (response.getStatusCode() == HttpStatus.NOT_MODIFIED) {
                    if (page != 1 || modified.isEmpty()) {
                        throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Unexpected GitHub notification 304");
                    }
                    return;
                }
                if (page == 1) {
                    modified = Optional.ofNullable(response.getHeaders().getFirst(HttpHeaders.LAST_MODIFIED));
                }
                JsonNode body = requireBody(response.getBody(), "Missing GitHub notifications");
                if (!body.isArray()) {
                    throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Invalid GitHub notifications");
                }
                boolean reachedCheckpoint = false;
                for (JsonNode node : body) {
                    NotificationRow row = LENIENT_JSON.convertValue(node, NotificationRow.class);
                    if (row.updatedAt().isBefore(cutoff)) {
                        reachedCheckpoint = true;
                        continue;
                    }
                    Optional<GitHubNotificationRef> parsed = parse(row);
                    if (parsed.isEmpty()) {
                        continue;
                    }
                    GitHubNotificationRef thread = parsed.orElseThrow();
                    if (!thread.equals(seen.get(thread.id()))) {
                        String attempt = account + " " + thread.id() + " " + thread.updatedAt();
                        try {
                            ingest.accept(thread);
                            seen.put(thread.id(), thread);
                            failedIngestions.remove(attempt);
                        }
                        catch (RuntimeException failure) {
                            if (isRateLimit(failure)) {
                                throw failure;
                            }
                            // A thread that fails every poll would hold the checkpoint, so each poll would re-read pages back to it.
                            if (failedIngestions.merge(attempt, 1, Integer::sum) >= INGESTION_TRIES) {
                                failedIngestions.remove(attempt);
                                seen.put(thread.id(), thread);
                                log.warn("GitHub notification {} for {} set aside after {} failed reads until it changes: {}", thread.id(), thread.ref(),
                                        INGESTION_TRIES, describe(failure));
                                continue;
                            }
                            if (ingestionFailure.isEmpty()) {
                                ingestionFailure = Optional.of(failure);
                            }
                        }
                    }
                }
                String links = response.getHeaders().getFirst(HttpHeaders.LINK);
                boolean hasNext = links != null && links.contains("rel=\"next\"");
                if (!hasNext || reachedCheckpoint) {
                    if (ingestionFailure.isPresent()) {
                        throw ingestionFailure.orElseThrow();
                    }
                    Instant retention = started.minus(Duration.ofDays(90));
                    State completed = new State(Optional.of(started), modified,
                            seen.values().stream().filter(thread -> !thread.updatedAt().isBefore(retention)).collect(ImmutableList.toImmutableList()));
                    settings.put(key(account), encode(completed));
                    states.put(account, completed);
                    return;
                }
            }
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "GitHub notification catch-up exceeded 10000 threads; checkpoint retained");
        }
        catch (RuntimeException failure) {
            State partial = new State(previous.completedAt(), previous.lastModified(), ImmutableList.copyOf(seen.values()));
            if (!partial.equals(previous)) {
                try {
                    // Keep successful local ingestion durable without acknowledging unfinished inbox pages.
                    settings.put(key(account), encode(partial));
                    states.put(account, partial);
                }
                catch (RuntimeException persistenceFailure) {
                    if (persistenceFailure != failure) {
                        failure.addSuppressed(persistenceFailure);
                    }
                }
            }
            if (ingestionFailure.isEmpty() && !isRateLimit(failure) && failure instanceof ResponseStatusException response
                    && (response.getStatusCode().value() == 401 || response.getStatusCode().value() == 403)) {
                pollAt.put(account, started.plus(Duration.ofMinutes(30)));
            }
            throw failure;
        }
    }

    /** GitHub's reason is sticky subscription history; this remains a fallback for team review requests, not proof of a current request. */
    public Set<PullRequestRef> reviewRequests(String login)
    {
        // Display requests read the last immutable snapshot without waiting for inbox network calls or ingestion.
        return state(login.toLowerCase(Locale.ROOT)).threads().stream().filter(GitHubNotificationRef::pullRequest)
                .filter(GitHubNotificationRef::reviewRequested).map(GitHubNotificationRef::ref).collect(toImmutableSet());
    }

    /** Pull requests whose thread GitHub last filed as a direct @mention of the viewer; a team mention does not count. */
    public Set<PullRequestRef> mentions(String login)
    {
        return state(login.toLowerCase(Locale.ROOT)).threads().stream().filter(GitHubNotificationRef::pullRequest)
                .filter(thread -> "mention".equals(thread.reason())).map(GitHubNotificationRef::ref).collect(toImmutableSet());
    }

    /** Pull requests whose thread GitHub last filed because the viewer commented on it; a plain comment leaves no review to find. */
    public Set<PullRequestRef> commented(String login)
    {
        return state(login.toLowerCase(Locale.ROOT)).threads().stream().filter(GitHubNotificationRef::pullRequest)
                .filter(thread -> "comment".equals(thread.reason())).map(GitHubNotificationRef::ref).collect(toImmutableSet());
    }

    /** Fetches one comment, without its discussion history, patches, reactions or checks. */
    public Optional<PrActivitySummary> activity(String token, GitHubNotificationRef notification)
    {
        if (notification.commentUrl().isEmpty()) {
            return Optional.empty();
        }
        URI uri = URI.create(notification.commentUrl().orElseThrow());
        String prefix = "/repos/" + notification.ref().repoFullName() + "/";
        String path = uri.getPath();
        if (!"https".equals(uri.getScheme()) || !"api.github.com".equalsIgnoreCase(uri.getHost()) || !path.startsWith(prefix)
                || !path.substring(prefix.length()).matches("(?:issues|pulls)/comments/[0-9]+")) {
            return Optional.empty();
        }
        Comment comment = requireBody(translating(() -> get(client, token, path).retrieve().body(Comment.class)), "Missing GitHub comment");
        String date = comment.updatedAt().or(comment::createdAt).orElse("");
        if (date.isBlank()) {
            return Optional.empty();
        }
        return Optional.of(new PrActivitySummary("commented", nonBlank(comment.user().map(GitHubUser::login)), Instant.parse(date), Optional.empty(),
                Optional.empty(), Optional.empty(), PrActivitySummary.excerpt(comment.body().orElse("")), nonBlank(comment.path()), comment.line()));
    }

    private State state(String account)
    {
        return states.computeIfAbsent(account, ignored -> settings.get(key(account)).map(value -> {
            try {
                return mapper.readValue(value, State.class);
            }
            catch (JsonProcessingException failure) {
                throw new IllegalStateException("GitHub notification checkpoint could not be read", failure);
            }
        }).orElse(new State(Optional.empty(), Optional.empty(), ImmutableList.of())));
    }

    private String encode(State value)
    {
        try {
            return mapper.writeValueAsString(value);
        }
        catch (JsonProcessingException failure) {
            throw new IllegalStateException("GitHub notification checkpoint could not be saved", failure);
        }
    }

    private static String key(String account)
    {
        return "github.notifications." + account;
    }

    private static long pollSeconds(HttpHeaders headers)
    {
        try {
            return Math.max(60, Long.parseLong(headers.getFirst("X-Poll-Interval")));
        }
        catch (NumberFormatException ignored) {
            return 60;
        }
    }

    private static Optional<GitHubNotificationRef> parse(NotificationRow row)
    {
        String type = row.subject().flatMap(Subject::type).orElse("");
        if (!ImmutableSet.of("PullRequest", "Issue").contains(type)) {
            return Optional.empty();
        }
        Subject subject = row.subject().orElseThrow();
        String repository = row.repository().flatMap(Repository::fullName).orElse("");
        String url = subject.url().orElse("");
        String number = url.substring(url.lastIndexOf('/') + 1);
        return PullRequestRef.parse(repository + "#" + number).map(ref -> new GitHubNotificationRef(
                row.id().orElse(""), ref, "PullRequest".equals(type), subject.title().orElse(""),
                row.reason().orElse(""), row.updatedAt(), nonBlank(subject.latestCommentUrl())));
    }

    /** An inbox thread as GitHub lists it; one without its update time cannot be placed against the checkpoint. */
    private record NotificationRow(Optional<String> id, Optional<String> reason, @JsonProperty("updated_at") Instant updatedAt, Optional<Repository> repository,
            Optional<Subject> subject)
    {
        private NotificationRow
        {
            requireNonNull(updatedAt, "updatedAt is null");
        }
    }

    private record Repository(@JsonProperty("full_name") Optional<String> fullName) {}

    private record Subject(Optional<String> type, Optional<String> title, Optional<String> url, @JsonProperty("latest_comment_url") Optional<String> latestCommentUrl) {}

    private record Comment(@JsonProperty("updated_at") Optional<String> updatedAt, @JsonProperty("created_at") Optional<String> createdAt, Optional<GitHubUser> user,
            Optional<String> body, Optional<String> path, OptionalInt line) {}

    private record State(Optional<Instant> completedAt, Optional<String> lastModified, List<GitHubNotificationRef> threads)
    {
        private State
        {
            threads = ImmutableList.copyOf(threads);
        }
    }
}
