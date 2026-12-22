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
package io.github.shiftinglabs.shifting.app.service.pr;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import com.google.common.hash.Hashing;
import io.github.shiftinglabs.shifting.app.service.credentials.CredentialService;
import io.github.shiftinglabs.shifting.app.service.hosting.HostingConnection;
import io.github.shiftinglabs.shifting.app.service.hosting.HostingConnectionService;
import io.github.shiftinglabs.shifting.app.service.hosting.HostingIntegrations;
import io.github.shiftinglabs.shifting.app.service.hosting.HostingPullRequestService;
import io.github.shiftinglabs.shifting.app.service.hosting.HostingReadSession;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceHostingRead;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceHostingService;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceIssueService;
import io.github.shiftinglabs.shifting.core.domain.FetchedPullRequest;
import io.github.shiftinglabs.shifting.core.domain.HandledAction;
import io.github.shiftinglabs.shifting.core.domain.PrReviewState;
import io.github.shiftinglabs.shifting.core.domain.PrViewState;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.domain.PullRequestDetail;
import io.github.shiftinglabs.shifting.core.domain.PullRequestRef;
import io.github.shiftinglabs.shifting.core.hosting.ActivityNotice;
import io.github.shiftinglabs.shifting.core.hosting.DiscoveryPage;
import io.github.shiftinglabs.shifting.core.hosting.DiscoveryQuery;
import io.github.shiftinglabs.shifting.core.hosting.DiscoveryQuery.Kind;
import io.github.shiftinglabs.shifting.core.hosting.DiscoveryQuery.State;
import io.github.shiftinglabs.shifting.core.hosting.HostingFailure;
import io.github.shiftinglabs.shifting.core.hosting.HostingPullRequestSnapshot;
import io.github.shiftinglabs.shifting.core.hosting.HostingRepository;
import io.github.shiftinglabs.shifting.core.hosting.HostingServer;
import io.github.shiftinglabs.shifting.core.hosting.PullRequestCardSummary;
import io.github.shiftinglabs.shifting.core.hosting.PullRequestDiscovery;
import io.github.shiftinglabs.shifting.core.hosting.PullRequestListPage;
import io.github.shiftinglabs.shifting.core.store.AppSettingsStore;
import io.github.shiftinglabs.shifting.core.store.PrViewStateStore;
import io.github.shiftinglabs.shifting.core.store.PullRequestStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Stream;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static io.github.shiftinglabs.shifting.app.repository.github.GitHubRateLimitException.describe;
import static io.github.shiftinglabs.shifting.app.repository.github.GitHubRateLimitException.isRateLimit;
import static io.github.shiftinglabs.shifting.app.service.credentials.CredentialService.GITHUB_SERVER;
import static io.github.shiftinglabs.shifting.app.utils.PullRequestRefUtil.parseRef;
import static io.github.shiftinglabs.shifting.core.domain.Failures.runEach;
import static io.github.shiftinglabs.shifting.core.domain.PullRequest.Origin.AUTHORED;
import static io.github.shiftinglabs.shifting.core.domain.PullRequest.Origin.OTHER;
import static io.github.shiftinglabs.shifting.core.domain.PullRequest.Origin.REVIEW_REQUESTED;
import static java.util.Objects.requireNonNull;

/** Owns account discovery, notification ingestion, and paced card summaries. */
final class PullRequestDiscoverySync
{
    private static final Logger log = LoggerFactory.getLogger(PullRequestDiscoverySync.class);
    private static final int CLOSED_RETENTION_DAYS = 30;
    private static final int SEARCH_PAGE_SIZE = 100;
    /**
     * A repository scan after its checkpoint usually finds two or three changed requests, rarely more than ten, and the list returns
     * each as a full REST object of about 20 KB, so a page of a hundred downloads ten times what it needs.
     */
    private static final int RECENT_PAGE_SIZE = 10;
    private static final Duration NOTIFICATION_SETTLE = Duration.ofMinutes(2);
    private static final Duration MAXIMUM_REST = Duration.ofSeconds(10);
    // Each hosting account keeps its own summaries and turns: the same path can name another server's request.
    private final Map<Long, Map<PullRequestRef, SummaryStamp>> summaryStamps = new ConcurrentHashMap<>();
    private final Map<Long, String> summaryCredentials = new ConcurrentHashMap<>();
    private final Map<Long, DiscoveryQuery> lastDiscovery = new ConcurrentHashMap<>();
    private final Map<Long, PullRequestRef> lastAttentionSummary = new ConcurrentHashMap<>();
    private final Map<Long, PullRequestRef> lastAuthoredSummary = new ConcurrentHashMap<>();
    // Cards the inbox or a search reported since their last summary turn: they are read before the round-robin.
    private final Map<Long, Set<PullRequestRef>> summaryNews = new ConcurrentHashMap<>();
    private final ReentrantLock summaryLock = new ReentrantLock(true);
    private long summaryGeneration;
    private final HostingIntegrations integrations;
    private final PullRequestStore store;
    private final PullRequestRows rows;
    private final PrViewStateStore viewStateStore;
    private final CredentialService credentialService;
    private final HostingConnectionService connections;
    private final HostingPullRequestService requests;
    private final WorkspaceHostingService workspaceHosting;
    private final WorkspaceStore workspaces;
    private final AppSettingsStore syncSettings;
    private final WorkspaceIssueService issues;
    private final PullRequestAttention attention;
    private final Clock clock;
    private final Function<PullRequestRead, HostingPullRequestSnapshot> readMetadata;

    PullRequestDiscoverySync(
            HostingIntegrations integrations,
            PullRequestStore store,
            PullRequestRows rows,
            PrViewStateStore viewStateStore,
            CredentialService credentialService,
            HostingConnectionService connections,
            HostingPullRequestService requests,
            WorkspaceHostingService workspaceHosting,
            WorkspaceStore workspaces,
            AppSettingsStore syncSettings,
            WorkspaceIssueService issues,
            PullRequestAttention attention,
            Clock clock,
            Function<PullRequestRead, HostingPullRequestSnapshot> readMetadata)
    {
        this.integrations = requireNonNull(integrations, "integrations is null");
        this.store = requireNonNull(store, "store is null");
        this.rows = requireNonNull(rows, "rows is null");
        this.viewStateStore = requireNonNull(viewStateStore, "viewStateStore is null");
        this.credentialService = requireNonNull(credentialService, "credentialService is null");
        this.connections = requireNonNull(connections, "connections is null");
        this.requests = requireNonNull(requests, "requests is null");
        this.workspaceHosting = requireNonNull(workspaceHosting, "workspaceHosting is null");
        this.workspaces = requireNonNull(workspaces, "workspaces is null");
        this.syncSettings = requireNonNull(syncSettings, "syncSettings is null");
        this.issues = requireNonNull(issues, "issues is null");
        this.attention = requireNonNull(attention, "attention is null");
        this.clock = requireNonNull(clock, "clock is null");
        this.readMetadata = requireNonNull(readMetadata, "readMetadata is null");
    }

    /** Moves when a pull request gains or loses a summary stamp. The attention poll reads it every few seconds, so it builds nothing per pull request. */
    int summaryVersion()
    {
        return summaryStamps.entrySet().stream()
                .mapToInt(account -> account.getValue().keySet().stream().mapToInt(ref -> 31 * account.getKey().hashCode() + ref.hashCode()).sum())
                .sum();
    }

    boolean summarized(PullRequestRef ref)
    {
        return summaryStamps.values().stream().anyMatch(stamps -> stamps.containsKey(ref));
    }

    /**
     * Discovers repository updates independently of the bounded full-detail warm set. After one complete pass, later passes
     * read only what changed since: rereading every open and recent pull request was most of the scheduled refresh's search
     * time, and the attention job already reads each watched repository's updates every few minutes.
     */
    void syncWorkspace(String workspaceId)
    {
        WorkspaceHostingRead route = workspaceHosting.captureRead(workspaceId);
        syncRepository(route.session(), route.repository(), route.login());
    }

    private void syncRepository(HostingReadSession session, HostingRepository repository, String login)
    {
        baselineSummaries(session);
        Map<String, FetchedPullRequest> seen = new LinkedHashMap<>();
        Consumer<List<FetchedPullRequest>> save = page -> page.forEach(row -> seen.put(row.repo() + "#" + row.number(), row));
        String key = "hosting.repository-sync." + session.cacheScope() + "." + repository.id();
        Instant started = clock.instant();
        // Deleting the last workspace of a repository removes its rows, so watching it again needs the full pass.
        Optional<Instant> synced = syncSettings.get(key).map(Instant::parse)
                .filter(at -> at.isAfter(started.minus(Duration.ofDays(CLOSED_RETENTION_DAYS))) && !at.isAfter(started))
                .filter(ignored -> !requests.cachedPage(session, repository.id(), 1, 1).items().isEmpty());
        if (synced.isPresent()) {
            discoverRepository(session, repository.id(), false, synced.orElseThrow().minusSeconds(300), RECENT_PAGE_SIZE, save);
        }
        else {
            // A full pass that fails part way must not leave an older checkpoint behind its partly saved rows.
            syncSettings.delete(key);
            discoverRepository(session, repository.id(), false, started.minus(Duration.ofDays(CLOSED_RETENTION_DAYS)), SEARCH_PAGE_SIZE, save);
            discoverRepository(session, repository.id(), true, Instant.MIN, SEARCH_PAGE_SIZE, save);
        }
        syncSettings.put(key, started.toString());
        enrichCards(session, login, seen.values().stream().map(row -> parseRef(row.repo(), row.number())).collect(toImmutableList()));
        // Discovery never deletes cached rows or local marks.
    }

    private void discoverRepository(HostingReadSession session, long repositoryId, boolean openOnly, Instant since, int pageSize, Consumer<List<FetchedPullRequest>> save)
    {
        for (int page = 1; ; page++) {
            PullRequestListPage result = requests.refreshPage(session, repositoryId, openOnly, page, pageSize);
            List<FetchedPullRequest> recent = result.items().stream().filter(row -> !row.updatedAt().isBefore(since)).collect(toImmutableList());
            save.accept(recent);
            if (!result.hasNext() || recent.size() < result.items().size()) {
                return;
            }
        }
    }

    /** Notification ingestion and incremental discovery never wait for full detail warming. */
    void syncAttentionSummaries()
    {
        forEachAccount(this::syncAttentionSummaries);
    }

    private void syncAttentionSummaries(HostingReadSession session)
    {
        // One load a tick: rows that discovery or the inbox touch during the tick join the changed set on their own.
        List<PullRequest> candidates = attentionCandidates(session);
        Set<Long> unmonitored = candidates.stream()
                .filter(row -> row.monitoredAt() != null && "merged".equalsIgnoreCase(row.state()))
                .map(PullRequest::id)
                .collect(toImmutableSet());
        unmonitored.forEach(id -> store.setMonitored(id, false));
        String pat = session.access().token();
        String login = connections.account(session).login();
        baselineSummaries(session);
        Set<PullRequestRef> changed = new LinkedHashSet<>();
        try {
            discovery(session).poll(session.access(), login, notice -> ingestNotification(session, login, notice, changed));
        }
        catch (RuntimeException failure) {
            // The searches below still run, but every notified change waits while the inbox fails, so a failure is not hidden.
            if (isRateLimit(failure)) {
                log.info("Activity feed sync waits for the rate limit: {}", failure.getMessage());
            }
            else {
                log.warn("Activity feed sync deferred: {}", describe(failure));
            }
        }
        Map<String, FetchedPullRequest> seen = new LinkedHashMap<>();
        Map<DiscoveryQuery, PullRequest.Origin> queries = new LinkedHashMap<>();
        // Involvement covers the viewer's own requests; their origin comes from the author.
        queries.put(DiscoveryQuery.of(Kind.REVIEW_REQUESTED, State.ANY), REVIEW_REQUESTED);
        queries.put(DiscoveryQuery.of(Kind.REVIEWED, State.ANY), OTHER);
        queries.put(DiscoveryQuery.of(Kind.INVOLVED, State.ANY), OTHER);
        // Watched repositories on this server are refreshed between their repository scans.
        workspaces.findAll().stream()
                .filter(workspace -> workspaces.isWatched(workspace.id()) && workspace.server().equals(session.access().server()))
                .map(workspace -> workspace.monitoredRepository().fullName()).distinct()
                .forEach(repo -> queries.put(DiscoveryQuery.repository(repo), OTHER));
        // One search per tick, in turn: back to back, a tick's searches land as one burst on the provider's rate limit.
        // Each query keeps its own checkpoint, so a query that waits for its turn still reads everything since its last run.
        List<DiscoveryQuery> order = ImmutableList.copyOf(queries.keySet());
        int next = order.indexOf(lastDiscovery.get(session.accountId())) + 1;
        for (int offset = 0; offset < order.size(); offset++) {
            DiscoveryQuery query = order.get((next + offset) % order.size());
            // A failed query uses its turn too, so it cannot starve the queries after it.
            boolean ran = true;
            try {
                ran = discoverRecent(session, login, query, queries.get(query), seen);
            }
            catch (RuntimeException failure) {
                if (!isRateLimit(failure)) {
                    log.info("Recent PR discovery deferred for {}: {}", query, failure.getMessage(), failure);
                }
            }
            if (ran) {
                lastDiscovery.put(session.accountId(), query);
                break;
            }
        }
        seen.values().stream().map(row -> parseRef(row.repo(), row.number())).forEach(ref -> {
            changed.add(ref);
            news(session).add(ref);
        });
        Map<Long, Instant> discussed = store.findDiscussionActivities(candidates.stream().map(PullRequest::id).collect(toImmutableSet()));
        candidates.stream()
                .filter(row -> {
                    SummaryStamp stamp = stamps(session).get(parseRef(row.repo(), row.number()));
                    return stamp == null || !stamp.credential().equals(pat) || !unmonitored.contains(row.id()) && timed(row)
                            || discussionSource(row, discussed).isAfter(stamp.sourceAt());
                })
                .map(row -> parseRef(row.repo(), row.number())).forEach(changed::add);
        // A card asked for by name is read whatever list it is in, not only the attention rows.
        changed.addAll(news(session));
        Set<PullRequestRef> authored = candidates.stream().filter(row -> row.origin() == AUTHORED && !settled(row))
                .map(row -> parseRef(row.repo(), row.number())).collect(toImmutableSet());
        enrichAttentionCards(session, login, ImmutableList.copyOf(changed), authored);
    }

    /** Returns whether the query was due; one that completed within two minutes is skipped. */
    private boolean discoverRecent(HostingReadSession session, String login, DiscoveryQuery query, PullRequest.Origin origin, Map<String, FetchedPullRequest> seen)
    {
        String key = "hosting.discovery." + session.accountId() + "." + Hashing.sha256().hashString(query.key(), StandardCharsets.UTF_8);
        Instant started = clock.instant();
        Optional<Instant> completed = syncSettings.get(key).map(Instant::parse).filter(at -> !at.isAfter(started));
        if (completed.filter(at -> started.isBefore(at.plusSeconds(120))).isPresent()) {
            return false;
        }
        Instant since = completed.orElse(started.minus(Duration.ofHours(1))).minusSeconds(300);
        boolean complete = discoverQuery(session, query.updatedSince(since), false, page -> {
            List<FetchedPullRequest> rows = page.stream().map(row -> row.withViewerOrigin(login))
                    .map(row -> origin == REVIEW_REQUESTED && row.origin() != AUTHORED ? row.withOrigin(REVIEW_REQUESTED) : row)
                    .collect(toImmutableList());
            rows.forEach(row -> {
                if (seen.putIfAbsent(row.repo() + "#" + row.number(), row) != null) {
                    return;
                }
                if (query.kind() == Kind.REPOSITORY) {
                    storeSummary(session, row);
                }
                else {
                    saveDiscovered(session, row);
                }
            });
        });
        if (!complete) {
            // The newest results came first and are kept; holding the checkpoint would make this query fail the same way every turn,
            // while repository scans and the inbox still cover the older ones it could not list.
            log.warn("Recent pull request discovery for {} stopped at the search result limit; older results were skipped", query);
        }
        // A failed page leaves this query's checkpoint unchanged; already saved pages replay safely.
        syncSettings.put(key, started.toString());
        return true;
    }

    private void ingestNotification(HostingReadSession session, String login, ActivityNotice notice, Set<PullRequestRef> changed)
    {
        PullRequestRef ref = notice.ref();
        if (!notice.pullRequest()) {
            connections.findRepository(session, ref.repoFullName()).ifPresent(repository -> issues.refreshNotifiedIssue(repository.id(), ref.number()));
            return;
        }
        if (notice.reason() == ActivityNotice.Reason.FOLLOWED_REPOSITORY) {
            return;
        }

        PullRequestRead route = requestRead(session, ref.repoFullName(), ref.number());
        FetchedPullRequest fetched = readMetadata.apply(route).pullRequest().withViewerOrigin(login);
        FetchedPullRequest observed = fetched.withInboxReviewRequest(notice.reason() == ActivityNotice.Reason.REVIEW_REQUESTED);
        requests.saveSummaries(session, route.repository().id(), ImmutableList.of(observed));
        PullRequest row = rows.find(route).orElseThrow();
        store.setDashboardVisible(session.accountId(), row.id(), true);
        // Save the dirty marker before enrichment: a comment request failure cannot hide the notification.
        if (notice.reason() != ActivityNotice.Reason.CI) {
            store.observeActivity(row.id(), Optional.empty(), notice.updatedAt());
        }
        synchronized (summaryStamps) {
            stamps(session).remove(ref);
            summaryGeneration++;
        }
        changed.add(ref);
        news(session).add(ref);
        try {
            notice.latestComment().get()
                    .ifPresent(activity -> store.observeActivity(row.id(), Optional.of(activity), notice.updatedAt()));
        }
        catch (RuntimeException failure) {
            log.debug("Notification comment preview unavailable for {}: {}", ref, failure.getMessage());
        }
    }

    private void syncAttentionQuery(HostingReadSession session, String login, Map<String, FetchedPullRequest> seen, DiscoveryQuery query, PullRequest.Origin origin)
    {
        boolean complete = discoverQuery(session, query, true, page -> page.forEach(fetched -> {
            FetchedPullRequest pullRequest = origin == OTHER ? fetched.withViewerOrigin(login) : fetched.withOrigin(origin);
            if (seen.putIfAbsent(pullRequest.repo() + "#" + pullRequest.number(), pullRequest) == null) {
                saveDiscovered(session, pullRequest);
            }
        }));
        // A sweep hides what it no longer finds, so one cut short at the limit must never count as complete.
        if (!complete) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Pull request discovery exceeded the search result limit");
        }
    }

    /**
     * Reads a query's pages, newest first, up to the provider's search result limit; returns whether it reached the last page.
     * A paced read rests as long as each page took: GitHub refuses a burst of back-to-back search pages.
     */
    private boolean discoverQuery(HostingReadSession session, DiscoveryQuery query, boolean paced, Consumer<List<FetchedPullRequest>> save)
    {
        PullRequestDiscovery discovery = discovery(session);
        Optional<String> after = Optional.empty();
        for (int page = 1; page <= 10; page++) {
            long started = System.nanoTime();
            DiscoveryPage result = discovery.find(session.access(), query, after, SEARCH_PAGE_SIZE);
            save.accept(result.items());
            if (paced) {
                rest(Duration.ofNanos(System.nanoTime() - started));
            }
            if (result.next().isEmpty()) {
                return true;
            }
            after = result.next();
        }
        return false;
    }

    /** Discovers all personal rows, then warms only the newest full snapshots per repository. */
    void discoverAccountPullRequests()
    {
        forEachAccount(this::discoverAccountPullRequests);
        store.clearUnclaimedDashboardVisibility();
    }

    private void discoverAccountPullRequests(HostingReadSession session)
    {
        String login = connections.account(session).login();
        baselineSummaries(session);
        Map<String, FetchedPullRequest> seen = new LinkedHashMap<>();
        // Only open requests not updated within the retention window need their own query: involvement covers the rest of the viewer's.
        syncAttentionQuery(session, login, seen, DiscoveryQuery.of(Kind.AUTHORED, State.OPEN), AUTHORED);
        syncAttentionQuery(session, login, seen, DiscoveryQuery.of(Kind.REVIEW_REQUESTED, State.OPEN), REVIEW_REQUESTED);
        syncAttentionQuery(session, login, seen, DiscoveryQuery.of(Kind.REVIEWED, State.OPEN), OTHER);
        Instant since = LocalDate.now(ZoneOffset.UTC).minusDays(CLOSED_RETENTION_DAYS).atStartOfDay(ZoneOffset.UTC).toInstant();
        syncAttentionQuery(session, login, seen, DiscoveryQuery.of(Kind.INVOLVED, State.ANY).updatedSince(since), OTHER);
        List<FetchedPullRequest> fresh = ImmutableList.copyOf(seen.values());
        hideUndiscovered(session, login, fresh);
        enrichCards(session, login, fresh.stream().map(row -> parseRef(row.repo(), row.number())).collect(toImmutableList()));
    }

    /**
     * A restart forgets every stamp. Cards summarized again only when activity is reported, closed ones and other people's open
     * ones, then keep what is stored, because discovery and notifications, whose checkpoints survive a restart, report whatever
     * changes them later; summarizing a thousand of them again is twenty minutes of back-to-back GraphQL, and each saved summary
     * rebuilds the attention list. Another account still summarizes everything.
     */
    private void baselineSummaries(HostingReadSession session)
    {
        String pat = session.access().token();
        // Not the service monitor: a scan must not wait here for a whole pass of the summary stream.
        synchronized (summaryStamps) {
            String previous = summaryCredentials.get(session.accountId());
            if (pat.equals(previous)) {
                return;
            }
            Map<PullRequestRef, SummaryStamp> stamps = stamps(session);
            stamps.clear();
            summaryGeneration++;
            if (previous == null) {
                // ponytail: a change saved but not summarized before the last shutdown stays stale until the next one; persist the stamp if that shows.
                Instant now = clock.instant();
                List<PullRequest> rows = attentionCandidates(session).stream().filter(row -> !timed(row)).collect(toImmutableList());
                Map<Long, Instant> discussed = store.findDiscussionActivities(rows.stream().map(PullRequest::id).collect(toImmutableSet()));
                rows.forEach(row -> stamps.put(parseRef(row.repo(), row.number()), new SummaryStamp(pat, discussionSource(row, discussed), now)));
            }
            summaryCredentials.put(session.accountId(), pat);
        }
    }

    /** Checks and mergeability move without new activity only while open; a monitored pull request has no other discovery. */
    private static boolean settled(PullRequest row)
    {
        return row.monitoredAt() == null && row.state() != null && !"open".equalsIgnoreCase(row.state());
    }

    /**
     * Rechecking every open card in the watched repositories keeps GitHub's secondary limit nearly full. Someone else's
     * pull request is summarized or warmed again only when discovery reports activity, or while its checks are still running.
     */
    static boolean timed(PullRequest row)
    {
        return !settled(row) && (row.origin() != OTHER || row.monitoredAt() != null || row.ciStatus() == PullRequestDetail.CiStatus.PENDING);
    }

    /** Written by the viewer, asked of them, reviewed by them or monitored: the pull requests whose merge state and diff the app keeps current. */
    static boolean viewersWork(PullRequest row)
    {
        return row.origin() != OTHER || row.monitoredAt() != null || row.reviewRequestedAt() != null || row.reviewedAt() != null;
    }

    /**
     * A scan reads only the cards it finds new or changed. The inbox tick rereads cards on their timer, so a scan never sweeps up
     * the timed cards that tick has not reached yet: that sweep was most of a scan's time.
     */
    private void enrichCards(HostingReadSession session, String login, List<PullRequestRef> candidates)
    {
        int size = discovery(session).summaryBatchSize();
        List<PullRequestRef> refs = dueSummaries(session, candidates, false);
        for (int offset = 0; offset < refs.size(); offset += size) {
            Duration ran;
            summaryLock.lock();
            try {
                List<PullRequestRef> batch = dueSummaries(session, refs.subList(offset, Math.min(offset + size, refs.size())), false);
                ran = enrichCardBatch(session, login, batch);
            }
            finally {
                summaryLock.unlock();
            }
            // Resting outside the lock lets the inbox tick read its batch meanwhile.
            rest(ran);
            if (Thread.currentThread().isInterrupted()) {
                return;
            }
        }
    }

    /** The inbox must keep polling while a repository scan owns the summary stream; each tick attempts only one batch. */
    private void enrichAttentionCards(HostingReadSession session, String login, List<PullRequestRef> candidates, Set<PullRequestRef> authored)
    {
        if (!summaryLock.tryLock()) {
            return;
        }
        Duration ran = Duration.ZERO;
        try {
            List<PullRequestRef> due = dueSummaries(session, candidates, true);
            if (due.isEmpty()) {
                return;
            }
            int size = discovery(session).summaryBatchSize();
            // A card the inbox or a search just reported is read first, once: news lands within a tick or two instead of waiting its
            // round-robin turn, and a read that fails leaves it to the round-robin like any other card.
            Set<PullRequestRef> news = news(session);
            news.retainAll(due);
            List<PullRequestRef> fresh = due.stream().filter(news::contains).limit(size).collect(toImmutableList());
            news.removeAll(fresh);
            List<PullRequestRef> refs = due.stream().filter(ref -> !fresh.contains(ref)).collect(toImmutableList());
            int room = size - fresh.size();
            List<PullRequestRef> others = refs.stream().filter(ref -> !authored.contains(ref)).collect(toImmutableList());
            // Own work gets the next slots, with one reserved for other cards so neither stream can starve the other.
            long account = session.accountId();
            List<PullRequestRef> priority = attentionBatch(refs.stream().filter(authored::contains).collect(toImmutableList()),
                    Optional.ofNullable(lastAuthoredSummary.get(account)),
                    room - (others.isEmpty() ? 0 : 1));
            List<PullRequestRef> ordinary = attentionBatch(others, Optional.ofNullable(lastAttentionSummary.get(account)), room - priority.size());
            // Failed and omitted summaries use their turn too, so later cards cannot starve.
            if (!priority.isEmpty()) {
                lastAuthoredSummary.put(account, priority.getLast());
            }
            if (!ordinary.isEmpty()) {
                lastAttentionSummary.put(account, ordinary.getLast());
            }
            ran = enrichCardBatch(session, login, ImmutableList.<PullRequestRef>builder().addAll(fresh).addAll(priority).addAll(ordinary).build());
        }
        finally {
            summaryLock.unlock();
        }
        rest(ran);
    }

    /**
     * Resting as long as a batch ran leaves half of the account's request budget to everything else. A batch the network stalled
     * waited rather than used that budget, and GitHub ends a query within ten seconds, so the rest stops there.
     */
    private static void rest(Duration ran)
    {
        try {
            Thread.sleep(ran.compareTo(MAXIMUM_REST) > 0 ? MAXIMUM_REST : ran);
        }
        catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private static List<PullRequestRef> attentionBatch(List<PullRequestRef> refs, Optional<PullRequestRef> previous, int limit)
    {
        int start = refs.size() <= limit ? 0 : previous.map(refs::indexOf).orElse(-1) + 1;
        ImmutableList.Builder<PullRequestRef> batch = ImmutableList.builder();
        for (int index = 0; index < Math.min(refs.size(), limit); index++) {
            batch.add(refs.get((start + index) % refs.size()));
        }
        return batch.build();
    }

    private List<PullRequestRef> dueSummaries(HostingReadSession session, List<PullRequestRef> candidates, boolean timers)
    {
        String pat = session.access().token();
        Map<PullRequestRef, SummaryStamp> stamps = stamps(session);
        Instant now = clock.instant();
        return candidates.stream().distinct().filter(ref -> {
            Optional<PullRequest> row = findDiscovered(session, ref);
            SummaryStamp stamp = stamps.get(ref);
            if (stamp == null || !stamp.credential().equals(pat) || row.isEmpty()) {
                return true;
            }
            PullRequest cached = row.orElseThrow();
            Instant source = store.findDiscussionActivityAt(cached.id()).filter(at -> at.isAfter(cached.updatedAt())).orElse(cached.updatedAt());
            // Running checks are read every minute on the viewer's own pull requests and on ones that ask them or that they follow; on every
            // open pull request of a busy watched repository they would take the slot left for other cards each tick. A quiet card waits
            // ten minutes: the inbox reports its reviews and comments within a tick.
            boolean minute = cached.ciStatus() == PullRequestDetail.CiStatus.PENDING && (cached.origin() != OTHER || cached.monitoredAt() != null);
            Duration interval = minute ? Duration.ofMinutes(1) : Duration.ofMinutes(10);
            // A notification's time trails the activity it reports, so the provider's timeline can stay behind that marker for good;
            // a summary read a while after the notification already holds the activity.
            boolean behind = source.isAfter(stamp.sourceAt()) && stamp.checkedAt().isBefore(source.plus(NOTIFICATION_SETTLE));
            return behind || timers && timed(cached) && !now.isBefore(stamp.checkedAt().plus(interval));
        }).collect(toImmutableList());
    }

    /** One batch owns the summary request, never the inbox monitor; returns how long it ran, which the caller rests once the lock is free. */
    private Duration enrichCardBatch(HostingReadSession session, String login, List<PullRequestRef> batch)
    {
        if (batch.isEmpty()) {
            return Duration.ZERO;
        }
        String pat = session.access().token();
        PullRequestDiscovery discovery = discovery(session);
        Instant now = clock.instant();
        long generation;
        synchronized (summaryStamps) {
            generation = summaryGeneration;
        }
        Set<PullRequestRef> reviewRequests = discovery.reviewRequests(login);
        // Home shows merge state only on the viewer's open work, and it is the slowest fact to ask for.
        Set<PullRequestRef> mergeability = batch.stream()
                .filter(ref -> reviewRequests.contains(ref) || findDiscovered(session, ref).map(row -> "open".equalsIgnoreCase(row.state()) && viewersWork(row)).orElse(true))
                .collect(toImmutableSet());
        long started = System.nanoTime();
        try {
            // Persist each completed batch before asking for the next one.
            for (PullRequestCardSummary summary : discovery.summaries(session.access(), batch, mergeability, login)) {
                synchronized (summaryStamps) {
                    if (generation != summaryGeneration) {
                        break;
                    }
                }
                FetchedPullRequest fetched = summary.pullRequest();
                PullRequestRef ref = parseRef(fetched.repo(), fetched.number());
                // GraphQL names some authors unlike the REST reads (Copilot's agent, apps without "[bot]") and cannot see that a search lists
                // the request as the viewer's own: writing its view back flipped the stored author and origin on every pass. It may only add
                // a review request the stored row lacks.
                FetchedPullRequest observed = findDiscovered(session, ref)
                        .map(stored -> fetched.withAuthor(stored.author())
                                .withOrigin(stored.origin() == OTHER && fetched.origin() == REVIEW_REQUESTED ? REVIEW_REQUESTED : stored.origin()))
                        .orElse(fetched);
                PullRequest row = storeSummary(session, observed.withInboxReviewRequest(reviewRequests.contains(ref)));
                if (row.updatedAt().isAfter(summary.pullRequest().updatedAt())) {
                    continue;
                }
                if (!storeCardSummary(session, row, summary, login)) {
                    // GitHub works mergeability out within seconds of the read that found it missing, so the card's next turn, normally
                    // the next tick, writes what this read held.
                    // ponytail: a request GitHub never works out is read every turn; stamp it after one retry if that shows.
                    stamps(session).remove(ref);
                    continue;
                }
                Instant source = summary.discussionUpdatedAt().isAfter(summary.pullRequest().updatedAt()) ? summary.discussionUpdatedAt() : summary.pullRequest().updatedAt();
                synchronized (summaryStamps) {
                    // An inbox update or credential switch during this request must remain eligible for a newer read.
                    if (generation == summaryGeneration) {
                        stamps(session).put(ref, new SummaryStamp(pat, source, now));
                    }
                }
            }
        }
        catch (RuntimeException failure) {
            if (isRateLimit(failure) || failure instanceof HostingFailure) {
                throw failure;
            }
            if (failure instanceof ResponseStatusException response && (response.getStatusCode().value() == 401
                    || response.getStatusCode().value() == 403 || response.getStatusCode().value() == 429)) {
                throw failure;
            }
            log.warn("Pull request card enrichment failed for {} requests; keeping discovered updates: {}", batch.size(), failure.getMessage(), failure);
        }
        return Duration.ofNanos(System.nanoTime() - started);
    }

    private record SummaryStamp(String credential, Instant sourceAt, Instant checkedAt) {}

    /** One account's failure leaves the others to run; the first failure is reported once all of them ran. */
    private void forEachAccount(Consumer<HostingReadSession> action)
    {
        Optional<Long> desktop = credentialService.configuredHostingAccountId();
        List<Long> accounts = Stream.concat(desktop.stream(), connectedDiscoveryAccounts().stream()).distinct().collect(toImmutableList());
        runEach(accounts, accountId -> action.accept(desktop.filter(id -> id.equals(accountId)).isPresent()
                ? credentialService.captureHostingRead()
                : connections.readSession(accountId)));
    }

    List<Long> connectedDiscoveryAccounts()
    {
        return connections.connections().stream()
                .filter(HostingConnection::connected)
                .map(connection -> connection.account().id())
                .collect(toImmutableList());
    }

    boolean hasDiscoveryAccounts()
    {
        return credentialService.isGitHubAccountConfigured() || !connectedDiscoveryAccounts().isEmpty();
    }

    private Map<PullRequestRef, SummaryStamp> stamps(HostingReadSession session)
    {
        return summaryStamps.computeIfAbsent(session.accountId(), ignored -> new ConcurrentHashMap<>());
    }

    /** Reads the card's summary first on the next tick, so its CI follows GitHub's combined status. */
    void requestSummary(HostingReadSession session, PullRequestRef ref)
    {
        synchronized (summaryStamps) {
            stamps(session).remove(ref);
            summaryGeneration++;
        }
        news(session).add(ref);
    }

    /**
     * Shows checks the provider took a rerun of as running, so a second failure on the same push is told from the first. The provider can
     * report the old result for a moment more, so a summary already on its way is dropped and the next one waits its minute.
     */
    void checksRerun(HostingReadSession session, PullRequest row)
    {
        synchronized (summaryStamps) {
            stamps(session).computeIfPresent(parseRef(row.repo(), row.number()), (_, stamp) -> new SummaryStamp(stamp.credential(), stamp.sourceAt(), clock.instant()));
            summaryGeneration++;
        }
        store.markChecksRunning(row.id());
    }

    private Set<PullRequestRef> news(HostingReadSession session)
    {
        return summaryNews.computeIfAbsent(session.accountId(), ignored -> ConcurrentHashMap.newKeySet());
    }

    /** The shared attention rows this session's account reads; only it can summarize them. */
    List<PullRequest> attentionCandidates(HostingReadSession session)
    {
        List<PullRequest> rows = store.findAttentionCandidates();
        Map<Long, Set<Long>> readers = requests.readingAccounts(rows.stream().map(PullRequest::id).collect(toImmutableSet()));
        return rows.stream().filter(row -> readers.getOrDefault(row.id(), ImmutableSet.of()).contains(session.accountId())).collect(toImmutableList());
    }

    /** A full pass hides this account's discovered requests that it no longer finds or is notified about. */
    private void hideUndiscovered(HostingReadSession session, String login, List<FetchedPullRequest> fresh)
    {
        PullRequestDiscovery discovery = discovery(session);
        Set<Long> kept = Stream.of(fresh.stream().map(row -> parseRef(row.repo(), row.number())), discovery.reviewRequests(login).stream(),
                        discovery.mentions(login).stream())
                .flatMap(refs -> refs)
                .map(ref -> findDiscovered(session, ref))
                .flatMap(Optional::stream)
                .map(PullRequest::id)
                .collect(toImmutableSet());
        store.findDashboardVisibleIds(session.accountId()).stream()
                .filter(id -> !kept.contains(id))
                .forEach(id -> store.setDashboardVisible(session.accountId(), id, false));
    }

    /** Stores a summary under its repository and returns its row. */
    private PullRequest storeSummary(HostingReadSession session, FetchedPullRequest pullRequest)
    {
        HostingRepository repository = accountRepository(session, pullRequest.repo());
        requests.saveSummaries(session, repository.id(), ImmutableList.of(pullRequest));
        return store.findByHostingRepository(repository.id(), pullRequest.number()).orElseThrow();
    }

    /** A discovered request is stored and shown on the dashboard. */
    private PullRequest saveDiscovered(HostingReadSession session, FetchedPullRequest pullRequest)
    {
        PullRequest row = storeSummary(session, pullRequest);
        store.setDashboardVisible(session.accountId(), row.id(), true);
        return row;
    }

    private Optional<PullRequest> findDiscovered(HostingReadSession session, PullRequestRef ref)
    {
        return connections.findRepository(session, ref.repoFullName()).flatMap(repository -> store.findByHostingRepository(repository.id(), ref.number()));
    }

    private PullRequestDiscovery discovery(HostingReadSession session)
    {
        return integrations.of(session.access().server()).discovery();
    }

    /**
     * What the last poll of every discovery account reported, read without a remote call: the desktop sign-in by its cached login, then each
     * connected account by its stored login. Rows match by path and number, so a repository with the same path on another server matches too.
     */
    Set<PullRequestRef> polled(BiFunction<PullRequestDiscovery, String, Set<PullRequestRef>> reported)
    {
        ImmutableSet.Builder<PullRequestRef> refs = ImmutableSet.builder();
        credentialService.cachedLogin().ifPresent(login -> refs.addAll(reported.apply(integrations.of(GITHUB_SERVER).discovery(), login)));
        connections.connections().stream().filter(HostingConnection::connected)
                .forEach(connection -> refs.addAll(reported.apply(integrations.of(new HostingServer(connection.instance().provider(), connection.instance().webBaseUrl(),
                        connection.instance().apiBaseUrl())).discovery(), connection.account().login())));
        return refs.build();
    }

    /** Whether the enrichment was written; it waits while GitHub works out mergeability. */
    private boolean storeCardSummary(HostingReadSession session, PullRequest row, PullRequestCardSummary summary, String login)
    {
        store.observeActivity(row.id(), summary.latestActivity(), summary.discussionUpdatedAt());
        PrViewState state = viewStateStore.findByPrIds(ImmutableSet.of(row.id())).get(row.id());
        List<PrReviewState> reviews = summary.viewerReview().map(ImmutableList::of).orElse(ImmutableList.of());
        attention.reconcileHandledActionFromReviews(row.id(), reviews, login, state);
        state = viewStateStore.findByPrIds(ImmutableSet.of(row.id())).get(row.id());
        Instant pushedAt = summary.headCommittedAt().orElse(row.headPushedAt());
        if (row.headPushedAt() != null && (pushedAt == null || row.headPushedAt().isAfter(pushedAt))) {
            pushedAt = row.headPushedAt();
        }
        if (state != null && state.handledAction() != null && state.reviewedAt() != null) {
            boolean newHead = state.reviewedHeadSha() == null ? pushedAt != null && pushedAt.isAfter(state.reviewedAt()) : !state.reviewedHeadSha().equals(summary.headSha());
            boolean requestedAgain = summary.reviewRequestedAt().isPresent() && summary.reviewRequestedAt().orElseThrow().isAfter(state.reviewedAt());
            boolean dismissed = summary.viewerReview().filter(review -> "DISMISSED".equals(review.state())).isPresent();
            if (requestedAgain || dismissed || state.handledAction() != HandledAction.APPROVED
                    && (newHead || hasUnseenAuthorReply(session, row, summary, login, state.reviewedAt()))) {
                viewStateStore.markNeedsReview(row.id());
            }
            if (newHead && (pushedAt == null || !pushedAt.isAfter(state.reviewedAt()))) {
                // A force-push can introduce a commit older than the review; use when the changed head was observed.
                pushedAt = row.headPushedAt() != null && row.headPushedAt().isAfter(state.reviewedAt()) ? row.headPushedAt() : clock.instant();
            }
        }
        // The version hashes mergeability, so this read's would change and change back on the next one. The read's other values wait
        // for that one too: written without a version, they could replace newer detail enrichment.
        FetchedPullRequest fetched = summary.pullRequest();
        if (PullRequestAttention.mergeabilityPending(fetched.state(), fetched.mergeable(), fetched.mergeableState())) {
            return false;
        }
        store.updateEnrichment(
                row.id(), summary.pullRequest().updatedAt(), Optional.of(summary.ciStatus()), summary.additions(), summary.deletions(), summary.commentCount(),
                summary.pullRequest().mergeable(), summary.pullRequest().mergeableState(), pushedAt, summary.pullRequest().headRef(),
                summary.pullRequest().requestedReviewers(), row.origin(), summary.reviewRequestedAt(), summary.reviewDecision(),
                ImmutableMap.of("summary", summary.activityVersion()));
        return true;
    }

    private boolean hasUnseenAuthorReply(HostingReadSession session, PullRequest row, PullRequestCardSummary summary, String login, Instant reviewedAt)
    {
        if (row.author().equalsIgnoreCase(login) || !summary.pullRequest().updatedAt().isAfter(reviewedAt)) {
            return false;
        }
        // A failed reply check must keep the summary eligible for retry, not clear a handled card.
        return discovery(session).hasAuthorReplyAfter(session.access(), parseRef(row.repo(), row.number()), login, row.author(), reviewedAt, summary.activityVersion());
    }

    private HostingRepository accountRepository(HostingReadSession session, String repo)
    {
        return connections.findRepository(session, repo).orElseGet(() -> connections.resolveRepository(session, repo));
    }

    private PullRequestRead requestRead(HostingReadSession session, String repo, int number)
    {
        return new PullRequestRead(session, accountRepository(session, repo), number, connections.account(session).login());
    }

    /** Uses discussion times read in bulk. */
    private static Instant discussionSource(PullRequest row, Map<Long, Instant> discussed)
    {
        return Optional.ofNullable(discussed.get(row.id())).filter(at -> at.isAfter(row.updatedAt())).orElse(row.updatedAt());
    }
}
