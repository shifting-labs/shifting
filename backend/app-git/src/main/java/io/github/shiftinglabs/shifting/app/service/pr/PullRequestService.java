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
import io.github.shiftinglabs.shifting.app.config.WriteVersion;
import io.github.shiftinglabs.shifting.app.git.AvatarCache;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubPullRequestReadClient;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubPullRequestReadClient.ReviewHistory;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubRepoClient;
import io.github.shiftinglabs.shifting.app.service.credentials.CredentialService;
import io.github.shiftinglabs.shifting.app.service.hosting.HostingConnectionService;
import io.github.shiftinglabs.shifting.app.service.hosting.HostingIntegrations;
import io.github.shiftinglabs.shifting.app.service.hosting.HostingPullRequestService;
import io.github.shiftinglabs.shifting.app.service.hosting.HostingReadSession;
import io.github.shiftinglabs.shifting.app.service.recent.RecentTouchRecorder;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceHostingRead;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceHostingService;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceIssueService;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceMetadataService;
import io.github.shiftinglabs.shifting.core.domain.DiffCommit;
import io.github.shiftinglabs.shifting.core.domain.DiffFile;
import io.github.shiftinglabs.shifting.core.domain.EventRead;
import io.github.shiftinglabs.shifting.core.domain.FetchedPullRequest;
import io.github.shiftinglabs.shifting.core.domain.HandledAction;
import io.github.shiftinglabs.shifting.core.domain.InlineReviewComment;
import io.github.shiftinglabs.shifting.core.domain.MergeResult;
import io.github.shiftinglabs.shifting.core.domain.PrActivitySummary;
import io.github.shiftinglabs.shifting.core.domain.PrCheckRunState;
import io.github.shiftinglabs.shifting.core.domain.PrCommitLine;
import io.github.shiftinglabs.shifting.core.domain.PrDetailFreshness;
import io.github.shiftinglabs.shifting.core.domain.PrRawDetail;
import io.github.shiftinglabs.shifting.core.domain.PrReviewState;
import io.github.shiftinglabs.shifting.core.domain.PrStateSummary;
import io.github.shiftinglabs.shifting.core.domain.PrTimelineEvent;
import io.github.shiftinglabs.shifting.core.domain.PrViewState;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.domain.PullRequestCheckLog;
import io.github.shiftinglabs.shifting.core.domain.PullRequestDetail;
import io.github.shiftinglabs.shifting.core.domain.PullRequestPage;
import io.github.shiftinglabs.shifting.core.domain.PullRequestRef;
import io.github.shiftinglabs.shifting.core.domain.RepoRef;
import io.github.shiftinglabs.shifting.core.domain.RepoUser;
import io.github.shiftinglabs.shifting.core.domain.RepositoryLabel;
import io.github.shiftinglabs.shifting.core.domain.RepositoryMetadataSnapshot;
import io.github.shiftinglabs.shifting.core.domain.StoredPrDetail;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.hosting.DiscussionProbe;
import io.github.shiftinglabs.shifting.core.hosting.HostingAccount;
import io.github.shiftinglabs.shifting.core.hosting.HostingCacheTarget;
import io.github.shiftinglabs.shifting.core.hosting.HostingCapabilities;
import io.github.shiftinglabs.shifting.core.hosting.HostingFailure;
import io.github.shiftinglabs.shifting.core.hosting.HostingPullRequest;
import io.github.shiftinglabs.shifting.core.hosting.HostingPullRequestSnapshot;
import io.github.shiftinglabs.shifting.core.hosting.HostingRepository;
import io.github.shiftinglabs.shifting.core.hosting.HostingServer;
import io.github.shiftinglabs.shifting.core.hosting.HostingTarget;
import io.github.shiftinglabs.shifting.core.hosting.PostedPicture;
import io.github.shiftinglabs.shifting.core.hosting.PullRequestContentReader;
import io.github.shiftinglabs.shifting.core.hosting.PullRequestDiscovery;
import io.github.shiftinglabs.shifting.core.hosting.WriteAuthorization;
import io.github.shiftinglabs.shifting.core.store.AppSettingsStore;
import io.github.shiftinglabs.shifting.core.store.EventReadStore;
import io.github.shiftinglabs.shifting.core.store.PrDetailStore;
import io.github.shiftinglabs.shifting.core.store.PrViewStateStore;
import io.github.shiftinglabs.shifting.core.store.PullRequestStore;
import io.github.shiftinglabs.shifting.core.store.RepositoryIssueStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.function.BiFunction;
import java.util.function.Supplier;
import java.util.stream.Stream;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableMap.toImmutableMap;
import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static io.github.shiftinglabs.shifting.app.repository.github.GitHubRateLimitException.isRateLimit;
import static io.github.shiftinglabs.shifting.app.service.pr.PullRequestAttention.activityFingerprints;
import static io.github.shiftinglabs.shifting.app.service.pr.PullRequestAttention.attentionActivityAt;
import static io.github.shiftinglabs.shifting.app.service.pr.PullRequestAttention.closedIssue;
import static io.github.shiftinglabs.shifting.app.service.pr.PullRequestAttention.needsReviewAgain;
import static io.github.shiftinglabs.shifting.app.service.pr.PullRequestAttention.reviewDecision;
import static io.github.shiftinglabs.shifting.app.utils.PullRequestRefUtil.parseRef;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkText;
import static io.github.shiftinglabs.shifting.core.domain.Failures.joined;
import static io.github.shiftinglabs.shifting.core.domain.Failures.rethrowIfInterrupted;
import static io.github.shiftinglabs.shifting.core.domain.PullRequest.Origin.AUTHORED;
import static io.github.shiftinglabs.shifting.core.domain.PullRequest.Origin.OTHER;
import static io.github.shiftinglabs.shifting.core.domain.PullRequest.Origin.REVIEW_REQUESTED;
import static java.util.Objects.requireNonNull;
import static java.util.concurrent.CompletableFuture.supplyAsync;

@Service
public class PullRequestService
{
    private static final Logger log = LoggerFactory.getLogger(PullRequestService.class);
    /** A first detail fetch costs many calls; a fresh database fills its warm set over several passes instead of one burst. */
    private static final int MAX_FIRST_WARMS_PER_PASS = 10;
    private static final List<String> CANDIDATE_TABLES = ImmutableList.of("pull_requests", "pr_view_state", "watched_repo_workspaces");
    // Every table the attention list reads, so agent and other unrelated writes leave its version alone. A new read needs its table here.
    private static final List<String> ATTENTION_TABLES = ImmutableList.<String>builder()
            .addAll(CANDIDATE_TABLES)
            .add("pr_detail", "pr_timeline", "pr_reviews", "pr_check_runs", "hosting_issue_rows", "event_read", "pr_metadata_snapshots")
            .build();
    private final Map<DetailKey, DetailWork> detailRefreshes = new ConcurrentHashMap<>();
    private final Semaphore firstPreviews = new Semaphore(2, true);
    private final StoredFacts<String> authorAvatars;
    private final StoredFacts<String> headShas;
    private final StoredFacts<PrActivitySummary> latestActivities;
    private final StoredFacts<StoredChecks> storedChecks;
    private final StoredFacts<List<String>> approvers;
    private final StoredFacts<PrStateSummary> states;
    private volatile SavedTimes savedTimes;
    private final Object candidatesLock = new Object();
    private Candidates storedCandidates;
    private volatile Listed listed;

    private final GitHubPullRequestReadClient gitHub;
    private final PullRequestActions actions;
    private final PullRequestAttention attention;
    private final PullRequestDiscoverySync discovery;
    private final GitHubRepoClient repositories;
    private final PullRequestStore store;
    private final PullRequestRows rows;
    private final PullRequestSnapshotService snapshots;
    private final PrDetailStore details;
    private final PrViewStateStore viewStateStore;
    private final HostingIntegrations integrations;
    private final WorkspaceStore workspaces;
    private final CredentialService credentialService;
    private final HostingConnectionService connections;
    private final HostingPullRequestService requests;
    private final WorkspaceHostingService workspaceHosting;
    private final WorkspaceMetadataService metadata;
    private final ApplicationContext applicationContext;
    private final WriteVersion writes;
    private final EventReadStore reads;
    private final RepositoryIssueStore repositoryIssues;
    private final Clock clock;
    @Autowired
    public PullRequestService(
            GitHubPullRequestReadClient gitHub,
            HostingIntegrations integrations,
            GitHubRepoClient repositories,
            PullRequestStore store,
            PullRequestSnapshotService snapshots,
            PrDetailStore details,
            PrViewStateStore viewStateStore,
            RecentTouchRecorder recent,
            CredentialService credentialService,
            HostingConnectionService connections,
            HostingPullRequestService requests,
            WorkspaceHostingService workspaceHosting,
            WorkspaceMetadataService metadata,
            WorkspaceStore workspaces,
            ApplicationContext applicationContext,
            AppSettingsStore syncSettings,
            WorkspaceIssueService issues,
            WriteVersion writes,
            EventReadStore reads,
            RepositoryIssueStore repositoryIssues,
            Clock clock)
    {
        this.gitHub = requireNonNull(gitHub, "gitHub is null");
        this.repositories = requireNonNull(repositories, "repositories is null");
        this.store = requireNonNull(store, "store is null");
        this.rows = new PullRequestRows(store, workspaces);
        this.snapshots = requireNonNull(snapshots, "snapshots is null");
        this.details = requireNonNull(details, "details is null");
        this.authorAvatars = new StoredFacts<>(details::findAuthorAvatarUrls);
        this.headShas = new StoredFacts<>(details::findHeadShas);
        this.latestActivities = new StoredFacts<>(details::findLatestActivities);
        this.storedChecks = new StoredFacts<>(ids -> details.findCheckRuns(ids).entrySet().stream()
                .collect(toImmutableMap(Map.Entry::getKey, entry -> PullRequestDetailMapper.storedChecks(entry.getValue()))));
        this.approvers = new StoredFacts<>(details::findApprovers);
        this.states = new StoredFacts<>(details::findStates);
        this.viewStateStore = requireNonNull(viewStateStore, "viewStateStore is null");
        this.credentialService = requireNonNull(credentialService, "credentialService is null");
        this.connections = requireNonNull(connections, "connections is null");
        this.requests = requireNonNull(requests, "requests is null");
        this.workspaceHosting = requireNonNull(workspaceHosting, "workspaceHosting is null");
        this.metadata = requireNonNull(metadata, "metadata is null");
        this.integrations = requireNonNull(integrations, "integrations is null");
        this.workspaces = requireNonNull(workspaces, "workspaces is null");
        this.applicationContext = requireNonNull(applicationContext, "applicationContext is null");
        this.writes = requireNonNull(writes, "writes is null");
        this.reads = requireNonNull(reads, "reads is null");
        this.repositoryIssues = requireNonNull(repositoryIssues, "repositoryIssues is null");
        this.clock = requireNonNull(clock, "clock is null");
        this.attention = new PullRequestAttention(viewStateStore);
        this.discovery = new PullRequestDiscoverySync(integrations, store, rows, viewStateStore, credentialService, connections, requests,
                workspaceHosting, workspaces, syncSettings, issues, attention, clock, route -> refreshMetadata(route, false), this::storedCandidates);
        this.actions = new PullRequestActions(integrations, store, snapshots, details, viewStateStore,
                recent, requests, this::getPullRequestDetail, this::findStoredId, route -> applicationContext.publishEvent(new PullRequestEnded(route)));
    }

    public PullRequestPage listPullRequests(int page, int pageSize)
    {
        checkPage(page, pageSize);
        return store.findPage(page, pageSize);
    }

    /** The page with what its rows show of their stored details. */
    public ListedPullRequestPage listed(PullRequestPage page)
    {
        List<PullRequest> rows = page.pullRequests();
        Map<Long, PassedChecks> checks = findCachedPassedChecks(rows);
        Map<Long, List<String>> approvedBy = findCachedApprovers(rows.stream().map(PullRequest::id).collect(toImmutableSet()));
        Set<Long> queued = findInMergeQueue(rows);
        return new ListedPullRequestPage(rows.stream().map(row -> listed(row, checks, approvedBy, queued)).collect(toImmutableList()), page.page(), page.pageSize(),
                page.totalPullRequests(), page.openPullRequests(), page.hasMore());
    }

    /** One row as the list it goes into has it. */
    public ListedPullRequest listed(PullRequest row)
    {
        List<PullRequest> rows = ImmutableList.of(row);
        return listed(row, findCachedPassedChecks(rows), findCachedApprovers(ImmutableSet.of(row.id())), findInMergeQueue(rows));
    }

    private static ListedPullRequest listed(PullRequest row, Map<Long, PassedChecks> checks, Map<Long, List<String>> approvedBy, Set<Long> queued)
    {
        return new ListedPullRequest(row, Optional.ofNullable(checks.get(row.id())), approvedBy.getOrDefault(row.id(), ImmutableList.of()), queued.contains(row.id()));
    }

    /**
     * The Needs attention list for the desktop, which asks every few seconds. Its version changes only when a row does: most writes change
     * none, and comparing the rows is megabytes of work there.
     */
    public AttentionList attentionList()
    {
        String version = attentionVersion();
        Listed last = listed;
        if (last == null || !last.version().equals(version)) {
            List<AttentionPullRequest> rows = attention(Optional.empty());
            last = new Listed(version, new AttentionList(last != null && last.list().rows().equals(rows) ? last.list().version() : version, rows));
            listed = last;
        }
        return last.list();
    }

    private record Listed(String version, AttentionList list) {}

    /**
     * Changes whenever the attention list may change: after a stored write, or when the login, the inbox mentions and comments, or the pull
     * requests awaiting a summary change in memory. Read it before the list.
     */
    String attentionVersion()
    {
        return writes.current(ATTENTION_TABLES) + "-" + discovery.inboxVersion() + "-" + discovery.summaryVersion();
    }

    /** The Needs attention rows, each with the cached facts its card shows; nothing here reads the provider. */
    public List<AttentionPullRequest> attention(Optional<String> workspaceId)
    {
        List<PullRequest> candidates = workspaceId.map(this::listWorkspaceAttentionCandidates).orElseGet(this::listAttentionCandidates);
        // A workspace's own list opens through that workspace; the shared list names each row's route.
        Map<Long, PullRequestRoute> routes = workspaceId.isEmpty() ? attentionRoutes(candidates) : ImmutableMap.of();
        PullRequestRoute none = PullRequestRoute.of(null, null);
        Set<Long> ids = candidates.stream().map(PullRequest::id).collect(toImmutableSet());
        Map<Long, String> avatars = findCachedAuthorAvatarUrls(ids);
        Map<Long, String> heads = findCachedHeadShas(ids);
        Map<Long, PrActivitySummary> activities = findCachedLatestActivities(candidates);
        Map<Long, Instant> attentionActivities = findCachedAttentionActivities(candidates);
        Map<Long, List<PrCommitLine>> commits = findCachedCommitsSinceReview(candidates);
        Map<Long, List<String>> failingChecks = findCachedFailingChecks(candidates);
        Map<Long, PassedChecks> checks = findCachedPassedChecks(candidates);
        Map<Long, List<String>> approvedBy = findCachedApprovers(ids);
        Set<Long> queued = findInMergeQueue(candidates);
        Set<Long> mentioned = findMentioned(candidates);
        Set<Long> commented = findCommented(candidates);
        Map<Long, Integer> fixedIssues = findFixedIssues(candidates);
        Map<Long, EventRead> mentionReads = findReads(candidates.stream().filter(pr -> mentioned.contains(pr.id())).toList());
        return candidates.stream()
                .map(pullRequest -> new AttentionPullRequest(pullRequest, heads.get(pullRequest.id()), avatars.get(pullRequest.id()), activities.get(pullRequest.id()),
                        attentionActivities.get(pullRequest.id()), commits.getOrDefault(pullRequest.id(), ImmutableList.of()),
                        failingChecks.getOrDefault(pullRequest.id(), ImmutableList.of()), Optional.ofNullable(checks.get(pullRequest.id())),
                        approvedBy.getOrDefault(pullRequest.id(), ImmutableList.of()), queued.contains(pullRequest.id()),
                        mentioned.contains(pullRequest.id()), mentionReads.get(pullRequest.id()),
                        commented.contains(pullRequest.id()),
                        Optional.ofNullable(fixedIssues.get(pullRequest.id())),
                        routes.getOrDefault(pullRequest.id(), none).workspaceId().orElse(null),
                        routes.getOrDefault(pullRequest.id(), none).accountId().stream().boxed().findFirst().orElse(null)))
                .collect(toImmutableList());
    }

    public List<PullRequest> listAttentionCandidates()
    {
        List<PullRequest> candidates = storedCandidates();
        Set<Long> cleared = candidates.stream()
                .filter(row -> "open".equalsIgnoreCase(row.state()) && row.handledAction() == null && row.reviewedAt() != null)
                .map(PullRequest::id).collect(toImmutableSet());
        if (cleared.isEmpty()) {
            return candidates;
        }
        Map<Long, PrViewState> states = viewStateStore.findByPrIds(cleared);
        Optional<String> login = credentialService.cachedLogin();
        return candidates.stream().map(row -> cachedApproval(row, states.get(row.id()), login)).collect(toImmutableList());
    }

    /**
     * The stored rows, kept until one of their tables is written: the list, Today, the recap, Decide, the rules and the sync each read thousands
     * of them. A write sends several here at once, so one reads them and the others wait for it. A read that began after they asked holds all
     * they need, so writes that keep coming don't make them read one after another.
     */
    public List<PullRequest> storedCandidates()
    {
        long asked = System.nanoTime();
        synchronized (candidatesLock) {
            String version = writes.current(CANDIDATE_TABLES);
            if (storedCandidates == null || (storedCandidates.readAt() - asked < 0 && !storedCandidates.version().equals(version))) {
                long readAt = System.nanoTime();
                storedCandidates = new Candidates(version, readAt, store.findAttentionCandidates());
            }
            return storedCandidates.rows();
        }
    }

    private record Candidates(String version, long readAt, List<PullRequest> rows) {}

    /** Use saved approval evidence while background sync has not reconciled the cleared action. */
    private PullRequest cachedApproval(PullRequest row, PrViewState state, Optional<String> login)
    {
        if (state == null || state.handledAction() != null || state.reviewedHeadSha() == null || !Objects.equals(state.reviewedAt(), row.reviewedAt())
                || discovery.summarized(parseRef(row.repo(), row.number()))) {
            return row;
        }
        PrDetailFreshness freshness = details.findFreshness(row.id());
        if (freshness.discussionAt().isEmpty() || newer(discussionSourceUpdatedAt(row), freshness.discussionSourceUpdatedAt())) {
            return row;
        }
        Optional<StoredPrDetail> cached = details.find(row.id()).filter(detail -> detail.reviewsComplete() && detail.timelineComplete());
        if (cached.isEmpty()) {
            return row;
        }
        StoredPrDetail detail = cached.orElseThrow();
        List<PrReviewState> matching = detail.reviews().stream()
                .filter(review -> state.reviewedAt().equals(review.submittedAt()) && state.reviewedHeadSha().equals(review.commitId()))
                .filter(review -> login.map(viewer -> viewer.equalsIgnoreCase(review.login())).orElse(true)).collect(toImmutableList());
        if (matching.size() != 1 || !"APPROVED".equals(matching.getFirst().state())) {
            return row;
        }
        String reviewer = matching.getFirst().login();
        boolean laterReview = detail.reviews().stream().filter(review -> reviewer.equalsIgnoreCase(review.login()) && !"PENDING".equals(review.state()))
                .anyMatch(review -> review.submittedAt() == null || review.submittedAt().isAfter(state.reviewedAt())
                        || review.submittedAt().equals(state.reviewedAt()) && !"APPROVED".equals(review.state()));
        boolean requestedAgain = row.reviewRequestedAt() != null && row.reviewRequestedAt().isAfter(state.reviewedAt())
                && row.requestedReviewers().stream().anyMatch(reviewer::equalsIgnoreCase);
        PrViewState approved = new PrViewState(state.prId(), state.viewedAt(), state.reviewedAt(), HandledAction.APPROVED, state.reviewedHeadSha());
        if (laterReview || requestedAgain || needsReviewAgain(row, detail, reviewer, approved)) {
            return row;
        }
        // Project the evidence only: a concurrent refresh may already have invalidated the persisted approval.
        return new PullRequest(row.id(), row.repo(), row.number(), row.title(), row.author(), row.htmlUrl(), row.createdAt(), row.updatedAt(), row.origin(), row.labels(),
                row.labelColors(), row.draft(), row.viewedAt(), row.reviewedAt(), HandledAction.APPROVED, row.requestedReviewers(), row.ciStatus(),
                row.additions(), row.deletions(), row.commentCount(), row.state(), row.closedAt(), row.mergedAt(), row.mergeable(), row.mergeableState(),
                row.headPushedAt(), row.headRef(), row.monitoredAt(),
                row.activityAt(), row.reviewRequestedAt(), row.reviewDecision(), row.baseRef(), row.changedFiles());
    }

    /** Resolves an exact search without fetching discussions or marking the pull request viewed. */
    public PullRequest lookupPullRequest(PullRequestRead route)
    {
        HostingPullRequestSnapshot metadata = requests.cached(route.session(), route.repository().id(), route.number())
                .orElseGet(() -> refreshMetadata(route, false));
        return rows.observe(route, metadata.pullRequest().withViewerOrigin(route.login()));
    }

    /** Reads the cached description and counts the same way, so they are empty until a detail read has stored the pull request once. */
    public Optional<PullRequestBrief> findStoredBrief(PullRequestRead route)
    {
        return findStoredDetail(route).map(PullRequestBrief::of);
    }

    /** The pull request's activity as a detail read stored it, as on the pull request's page, without contacting the provider. */
    public List<PullRequestDetail.ActivityItem> findStoredActivity(PullRequestRead route)
    {
        return findStoredDetail(route).map(PullRequestDetailMapper::toActivityItems).orElse(ImmutableList.of());
    }

    /** Reads cached avatar URLs without loading full details or contacting the provider. */
    public Map<Long, String> findCachedAuthorAvatarUrls(Set<Long> prIds)
    {
        return authorAvatars.find(prIds, savedTimes());
    }

    public Map<Long, String> findCachedHeadShas(Set<Long> prIds)
    {
        return headShas.find(prIds, savedTimes());
    }

    /** When each pull request's checks came to their stored result, as this app saw it; absent until the app sees them change. */
    public Map<Long, Instant> findCiStatusTimes(Set<Long> prIds)
    {
        return store.findCiStatusTimes(prIds);
    }

    public Map<Long, Instant> findCachedAttentionActivities(List<PullRequest> pullRequests)
    {
        return store.findAttentionActivities(pullRequests.stream().map(PullRequest::id).collect(toImmutableSet()));
    }

    public Map<Long, PrActivitySummary> findCachedLatestActivities(List<PullRequest> pullRequests)
    {
        Set<Long> ids = pullRequests.stream().map(PullRequest::id).collect(toImmutableSet());
        Map<Long, PrActivitySummary> activities = new HashMap<>(latestActivities.find(ids, savedTimes()));
        store.findActivities(ids).forEach((id, activity) -> activities.merge(id, activity, (cached, card) -> cached.timestamp().isAfter(card.timestamp()) ? cached : card));
        ImmutableMap.Builder<Long, PrActivitySummary> latest = ImmutableMap.builder();
        for (PullRequest pullRequest : pullRequests) {
            // The provider can update a PR without a timeline event; an older actor cannot explain that update.
            Optional.ofNullable(activities.get(pullRequest.id()))
                    .filter(activity -> !activity.timestamp().isBefore(pullRequest.updatedAt()))
                    .ifPresent(activity -> latest.put(pullRequest.id(), activity));
        }
        return latest.buildOrThrow();
    }

    /** When each pull request's detail was last saved, kept until one is. */
    private Map<Long, Instant> savedTimes()
    {
        String version = writes.current("pr_detail");
        SavedTimes cached = savedTimes;
        if (cached == null || !cached.version().equals(version)) {
            cached = new SavedTimes(version, details.findSyncedTimes());
            savedTimes = cached;
        }
        return cached.times();
    }

    private record SavedTimes(String version, Map<Long, Instant> times) {}

    /**
     * Reads the cached commits each PR received after the viewer's last review, or after the review
     * request when there was none, for the PRs whose head moved since; newest first.
     */
    public Map<Long, List<PrCommitLine>> findCachedCommitsSinceReview(List<PullRequest> pullRequests)
    {
        List<PullRequest> moved = movedSinceReview(pullRequests);
        Map<Long, PrDetailFreshness> freshness = freshness(moved);
        ImmutableMap.Builder<Long, Instant> since = ImmutableMap.builder();
        for (PullRequest pullRequest : moved) {
            if (pullRequest.activityAt() == null || activityIsCurrent(pullRequest, freshness.getOrDefault(pullRequest.id(), PrDetailFreshness.unknown()).discussionAt())) {
                since.put(pullRequest.id(), reviewAnchor(pullRequest));
            }
        }
        return details.findCommitsAfter(since.buildOrThrow());
    }

    /**
     * The same commits as last stored, even while newer activity waits for its details. A check that changes cannot take back a push, so
     * what only asks whether the author pushed since the review must not lose it for those minutes, as a list of what is new would.
     */
    public Map<Long, List<PrCommitLine>> findStoredCommitsSinceReview(List<PullRequest> pullRequests)
    {
        return details.findCommitsAfter(movedSinceReview(pullRequests).stream().collect(toImmutableMap(PullRequest::id, PullRequestService::reviewAnchor)));
    }

    private static List<PullRequest> movedSinceReview(List<PullRequest> pullRequests)
    {
        return pullRequests.stream().filter(pullRequest -> {
            Instant anchor = reviewAnchor(pullRequest);
            return anchor != null && pullRequest.headPushedAt() != null && pullRequest.headPushedAt().isAfter(anchor);
        }).collect(toImmutableList());
    }

    private static Instant reviewAnchor(PullRequest pullRequest)
    {
        return pullRequest.reviewedAt() != null ? pullRequest.reviewedAt() : pullRequest.reviewRequestedAt();
    }

    /** One read for every pull request whose extras must be validated against its activity, instead of one per pull request. */
    private Map<Long, PrDetailFreshness> freshness(List<PullRequest> pullRequests)
    {
        Set<Long> ids = pullRequests.stream().filter(pullRequest -> pullRequest.activityAt() != null).map(PullRequest::id).collect(toImmutableSet());
        return ids.isEmpty() ? ImmutableMap.of() : details.findFreshness(ids);
    }

    /** Reads the last polled activity feed, never the provider itself. */
    /** What the newest activity on each pull request says, once the app has read it, by pull request id. */
    public Map<Long, EventRead> findReads(List<PullRequest> pullRequests)
    {
        Map<String, Long> ids = pullRequests.stream()
                .collect(toImmutableMap(pr -> readSubject(pr.repo(), pr.number()), PullRequest::id, (kept, ignored) -> kept));
        return reads.find(ids.keySet()).entrySet().stream().collect(toImmutableMap(entry -> ids.get(entry.getKey()), Map.Entry::getValue));
    }

    /** What the app last read from one pull request's newest activity; reaches neither the provider nor a model. */
    public Optional<EventRead> findRead(String repo, int number)
    {
        String subject = readSubject(repo, number);
        return Optional.ofNullable(reads.find(ImmutableList.of(subject)).get(subject));
    }

    /** The pick ref the event reader saves each read under. */
    private static String readSubject(String repo, int number)
    {
        return "pr:" + repo.toLowerCase(Locale.ROOT) + "#" + number;
    }

    public Set<Long> findMentioned(List<PullRequest> pullRequests)
    {
        return findPolled(pullRequests, PullRequestDiscovery::mentions);
    }

    public Set<Long> findCommented(List<PullRequest> pullRequests)
    {
        return findPolled(pullRequests, PullRequestDiscovery::commented);
    }

    private Set<Long> findPolled(List<PullRequest> pullRequests, BiFunction<PullRequestDiscovery, String, Set<PullRequestRef>> reported)
    {
        Set<PullRequestRef> refs = discovery.polled(reported);
        return pullRequests.stream().filter(pullRequest -> refs.contains(parseRef(pullRequest.repo(), pullRequest.number())))
                .map(PullRequest::id).collect(toImmutableSet());
    }

    /**
     * The viewer's own open issue that each open pull request of someone else says it closes. Stored issues and descriptions answer
     * it, so a link made only in the provider's sidebar, or to an issue in another repository, is not seen.
     */
    public Map<Long, Integer> findFixedIssues(List<PullRequest> pullRequests)
    {
        Optional<String> login = credentialService.cachedLogin();
        Map<Long, Set<Integer>> opened = login.map(repositoryIssues::findNumbersOpenedBy).orElseGet(ImmutableMap::of);
        if (opened.isEmpty()) {
            return ImmutableMap.of();
        }
        Map<Long, PullRequest> open = pullRequests.stream().filter(pr -> "open".equalsIgnoreCase(pr.state()) && !pr.mine(login))
                .collect(toImmutableMap(PullRequest::id, pr -> pr));
        Map<Long, Set<Integer>> issues = store.findHostingIdentities(open.keySet()).values().stream()
                .filter(identity -> opened.containsKey(identity.repositoryId()))
                .collect(toImmutableMap(HostingPullRequest::id, identity -> opened.get(identity.repositoryId())));
        ImmutableMap.Builder<Long, Integer> fixed = ImmutableMap.builder();
        details.findBodies(issues.keySet()).forEach((id, body) -> closedIssue(body, open.get(id).repo(), issues.get(id))
                .ifPresent(number -> fixed.put(id, number)));
        return fixed.buildOrThrow();
    }

    /** Reads the names of the cached checks failing on each PR whose CI is failing. */
    public Map<Long, List<String>> findCachedFailingChecks(List<PullRequest> pullRequests)
    {
        List<PullRequest> red = pullRequests.stream().filter(pullRequest -> pullRequest.ciStatus() == PullRequestDetail.CiStatus.FAILING).collect(toImmutableList());
        Map<Long, PrDetailFreshness> freshness = freshness(red);
        Set<Long> failing = red.stream()
                .filter(pullRequest -> pullRequest.activityAt() == null
                        || activityIsCurrent(pullRequest, freshness.getOrDefault(pullRequest.id(), PrDetailFreshness.unknown()).checksAt()))
                .map(PullRequest::id)
                .collect(toImmutableSet());
        return storedChecks.find(failing, savedTimes()).entrySet().stream().collect(toImmutableMap(Map.Entry::getKey, entry -> entry.getValue().failing()));
    }

    /** How many checks of each open pull request passed, where the stored runs are those its CI status tells of. */
    public Map<Long, PassedChecks> findCachedPassedChecks(List<PullRequest> pullRequests)
    {
        List<PullRequest> open = pullRequests.stream().filter(PullRequest::open).collect(toImmutableList());
        Map<Long, StoredChecks> stored = storedChecks.find(open.stream().map(PullRequest::id).collect(toImmutableSet()), savedTimes());
        Map<Long, PrDetailFreshness> freshness = details.findFreshness(stored.keySet());
        Map<Long, Instant> since = store.findCiStatusTimes(stored.keySet());
        return open.stream()
                .filter(pullRequest -> stored.containsKey(pullRequest.id()))
                .filter(pullRequest -> freshness.getOrDefault(pullRequest.id(), PrDetailFreshness.unknown()).checksAt()
                        .filter(readAt -> tellOfStatus(stored.get(pullRequest.id()), readAt, pullRequest, Optional.ofNullable(since.get(pullRequest.id())))).isPresent())
                .collect(toImmutableMap(PullRequest::id, pullRequest -> stored.get(pullRequest.id()).passed()));
    }

    /**
     * A push or a rerun starts other runs, so those stored before say nothing of the new ones. A detail read can also see the new runs
     * before the summary that gives the row their status, so runs read since the push that say the same as the row count, too.
     */
    private static boolean tellOfStatus(StoredChecks checks, Instant readAt, PullRequest pullRequest, Optional<Instant> statusSince)
    {
        return statusSince.filter(since -> !readAt.isBefore(since)).isPresent()
                || checks.status() == pullRequest.ciStatus() && (pullRequest.headPushedAt() == null || !readAt.isBefore(pullRequest.headPushedAt()));
    }

    /** Who approves each pull request by their latest verdict, the oldest approval first. */
    public Map<Long, List<String>> findCachedApprovers(Set<Long> prIds)
    {
        return approvers.find(prIds, savedTimes());
    }

    /** Open pull requests whose latest stored queue event placed them in the merge queue. */
    public Set<Long> findInMergeQueue(List<PullRequest> rows)
    {
        Set<Long> open = rows.stream().filter(PullRequest::open).map(PullRequest::id).collect(toImmutableSet());
        return states.find(open, savedTimes()).entrySet().stream()
                .filter(entry -> entry.getValue().queued())
                .map(Map.Entry::getKey)
                .collect(toImmutableSet());
    }

    private static boolean activityIsCurrent(PullRequest pullRequest, Optional<Instant> checkedAt)
    {
        // Each extra comes from its own resource group; metadata alone cannot validate it.
        return pullRequest.activityAt() == null || checkedAt.filter(at -> !at.isBefore(pullRequest.activityAt())).isPresent();
    }

    public PullRequest setMonitored(long prId, boolean monitored, PullRequestRoute routing)
    {
        PullRequest row = store.findById(prId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Pull request not found"));
        if (monitored && row.monitoredAt() == null && !"merged".equalsIgnoreCase(row.state())) {
            PullRequestRead route = prepareRead(routing, row.repo(), row.number());
            checkArgument(storedPullRequestId(route) == prId, "Pull request belongs to another workspace");
            refreshPullRequestDetailFromRemote(route);
            row = store.findById(prId).orElseThrow();
        }
        // The refresh may find it merged meanwhile.
        if (monitored && "merged".equalsIgnoreCase(row.state())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Merged pull requests cannot be monitored");
        }
        store.setMonitored(prId, monitored);
        return store.findById(prId).orElseThrow();
    }

    /** Merged pull requests already stored for a workspace's repository; repository sync keeps roughly the last month of them. */
    public List<PullRequest> listMergedPullRequests(String workspaceId, String search, int limit)
    {
        return workspaceHosting.cachedRepositoryId(workspaceId).map(repositoryId -> store.findMergedRepositoryPullRequests(repositoryId, search, limit))
                .orElseGet(ImmutableList::of);
    }

    /** Exact-fetches a newly created pull request so its workspace projection does not wait for GitHub search. */
    public void observeWorkspacePullRequest(String workspaceId, int number)
    {
        WorkspaceHostingRead route = workspaceHosting.captureRead(workspaceId);
        FetchedPullRequest pullRequest = workspaceHosting.readPullRequest(route, number).pullRequest().withViewerOrigin(route.login());
        rows.observe(new PullRequestRead(route.session(), route.repository(), number, route.login()), pullRequest);
    }

    public void syncWorkspace(String workspaceId)
    {
        discovery.syncWorkspace(workspaceId);
    }

    /** Discovers one task branch without a repository-wide search or detail refresh. */
    public void syncRepositoryBranch(String workspaceId, String headOwner, String branch)
    {
        checkText(headOwner, "headOwner");
        checkText(branch, "branch");
        WorkspaceHostingRead route = workspaceHosting.captureRead(workspaceId);
        Workspace workspace = workspaces.findById(workspaceId).orElseThrow();
        RepoRef source = RepoRef.of(headOwner, workspace.selectedRepository().repo());
        PullRequestRead selected = new PullRequestRead(route.session(), route.repository(), 1, route.login());
        for (var identity : contents(selected).identitiesByHead(selected.target(), source, branch)) {
            observeWorkspacePullRequest(workspaceId, identity.pullRequest().number());
        }
    }

    public List<RepoUser> listRepositoryUsers(String repo, PullRequestRoute routing)
    {
        if (routing.accountId().isPresent()) {
            HostingTarget target = accountTarget(routing.accountId().getAsLong(), repo);
            return integrations.of(target).metadata().repositoryUsers(target).stream()
                    .map(user -> new RepoUser(user.login(), user.avatarUrl(), user.bot()))
                    .collect(toImmutableList());
        }
        PullRequestRef ref = parseRef(repo, 1);
        RepoRef repository = RepoRef.of(ref.owner(), ref.repo());
        Optional<RepositoryMetadataSnapshot> localSnapshot = routing.workspaceId().filter(workspaceId -> !workspaceId.isBlank()).map(metadata::getSnapshot)
                .or(() -> connections.findRepository(credentialService.captureHostingRead(), repo).flatMap(hosted -> metadata.findSnapshot(hosted.id())));
        if (localSnapshot.isPresent()) {
            RepositoryMetadataSnapshot snapshot = localSnapshot.orElseThrow();
            // Without a workspace the snapshot was found by this path, which may be the one from before the repository moved.
            checkArgument(
                    routing.workspaceId().isEmpty()
                            || snapshot.repository().owner().equalsIgnoreCase(ref.owner()) && snapshot.repository().repo().equalsIgnoreCase(ref.repo()),
                    "workspace repository does not match requested repository");
            return snapshot.pickerUsers().stream()
                    .map(user -> new RepoUser(user.login(), user.avatarKey().map(AvatarCache::path).orElse(null), user.bot()))
                    .collect(toImmutableList());
        }
        String pat = credentialService.resolveGitHubToken();
        return gitHub.fetchAssignableUsers(pat, repository);
    }

    public List<String> listRepositoryTeams(String repo)
    {
        return gitHub.fetchOrganizationTeams(credentialService.resolveGitHubToken(), parseRef(repo, 1).owner());
    }

    public List<RepositoryLabel> listRepositoryLabels(String repo)
    {
        String pat = credentialService.resolveGitHubToken();
        PullRequestRef ref = parseRef(repo, 1);
        return repositories.fetchLabels(pat, RepoRef.of(ref.owner(), ref.repo()));
    }

    public List<String> listRepositoryTeams(String repo, PullRequestRoute routing)
    {
        if (routing.accountId().isPresent()) {
            HostingTarget target = accountTarget(routing.accountId().getAsLong(), repo);
            return integrations.of(target).metadata().repositoryTeams(target);
        }
        return routing.workspaceId().map(metadata::listTeams).orElseGet(() -> listRepositoryTeams(repo));
    }

    public List<RepositoryLabel> listRepositoryLabels(String repo, PullRequestRoute routing)
    {
        if (routing.accountId().isPresent()) {
            HostingTarget target = accountTarget(routing.accountId().getAsLong(), repo);
            return integrations.of(target).metadata().repositoryLabels(target);
        }
        if (routing.workspaceId().isEmpty()) {
            return listRepositoryLabels(repo);
        }
        RepositoryMetadataSnapshot snapshot = metadata.getSnapshot(routing.workspaceId().orElseThrow());
        checkArgument(snapshot.repository().fullName().equalsIgnoreCase(repo), "Request belongs to another workspace repository");
        return snapshot.labels();
    }

    public PullRequestCheckLog readCheckLog(PullRequestRead route, long jobId)
    {
        checkArgument(jobId > 0, "jobId must be positive");
        return snapshots.readCheckLog(route, jobId);
    }

    public void rerunFailedChecks(PullRequestRead route)
    {
        snapshots.rerunFailedChecks(route);
        // Shown as running at once, so a second failure on the same push is told from the first.
        rows.find(route).ifPresent(row -> store.markChecksRunning(row.id()));
    }

    public boolean hasMergeQueue(String repo, String baseRef, PullRequestRoute routing)
    {
        return actions.hasMergeQueue(prepareRead(routing, repo, 1), baseRef);
    }

    /** Notification ingestion and incremental discovery never wait for full detail warming. */
    public synchronized void syncAttentionSummaries()
    {
        discovery.syncAttentionSummaries();
    }

    @PreDestroy
    void close()
    {
        discovery.rememberUnread();
    }

    public void discoverAccountPullRequests()
    {
        discovery.discoverAccountPullRequests();
    }

    public List<Long> connectedDiscoveryAccounts()
    {
        return discovery.connectedDiscoveryAccounts();
    }

    public boolean hasDiscoveryAccounts()
    {
        return discovery.hasDiscoveryAccounts();
    }

    /** The workspace on the request's repository, a watched one first. */
    public Optional<Workspace> findWorkspace(long prId)
    {
        return store.findHostingIdentity(prId).flatMap(identity -> workspaces.findByHostingRepositoryId(identity.repositoryId()));
    }

    /**
     * How each attention row opens: through a workspace on its repository, a watched one first, else through a connected account that
     * reads it, else through the desktop sign-in.
     */
    public Map<Long, PullRequestRoute> attentionRoutes(List<PullRequest> rows)
    {
        Set<Long> ids = rows.stream().map(PullRequest::id).collect(toImmutableSet());
        Map<Long, HostingPullRequest> identities = store.findHostingIdentities(ids);
        Set<Long> repositoryIds = identities.values().stream().map(HostingPullRequest::repositoryId).collect(toImmutableSet());
        Map<Long, Workspace> byRepository = workspaces.findByHostingRepositoryIds(repositoryIds);
        Map<Long, PullRequestRoute> routes = new HashMap<>();
        identities.forEach((id, identity) -> Optional.ofNullable(byRepository.get(identity.repositoryId()))
                .ifPresent(workspace -> routes.put(id, PullRequestRoute.of(workspace.id(), null))));
        Set<Long> remaining = ids.stream().filter(id -> !routes.containsKey(id)).collect(toImmutableSet());
        if (!remaining.isEmpty()) {
            List<Long> connected = connectedDiscoveryAccounts();
            Map<Long, Set<Long>> readers = connected.isEmpty() ? ImmutableMap.of() : requests.readingAccounts(remaining);
            for (long id : remaining) {
                Set<Long> accounts = readers.getOrDefault(id, ImmutableSet.of());
                routes.put(id, connected.stream().filter(accounts::contains).findFirst().map(PullRequestRoute::account).orElseGet(() -> PullRequestRoute.of(null, null)));
            }
        }
        return ImmutableMap.copyOf(routes);
    }

    /** One row the way {@link #attentionRoutes} opens it, so its repository need not be watched. */
    public PullRequestRead attentionRead(PullRequest row)
    {
        return prepareRead(attentionRoutes(ImmutableList.of(row)).get(row.id()), row.repo(), row.number());
    }

    /** A separate slow pass warms the newest configured number of PRs in each repository. */
    public void warmRecentDetails(int limit)
    {
        Map<String, Integer> counts = new HashMap<>();
        checkArgument(limit == 10 || limit == 30, "warm limit must be 10 or 30");
        List<PullRequest> recent = discovery.attentionCandidates(credentialService.captureHostingRead()).stream()
                .sorted(Comparator.comparing(PullRequest::updatedAt).reversed().thenComparing(Comparator.comparingInt(PullRequest::number).reversed()))
                .filter(row -> counts.merge(row.repo().toLowerCase(Locale.ROOT), 1, Integer::sum) <= limit)
                .toList();
        Map<Long, PrDetailFreshness> freshness = details.findFreshness(recent.stream().map(PullRequest::id).collect(toImmutableSet()));
        int firstWarms = 0;
        for (PullRequest row : recent) {
            boolean fetched = Optional.ofNullable(freshness.get(row.id())).flatMap(PrDetailFreshness::metadataAt).isPresent();
            if (fetched || firstWarms++ < MAX_FIRST_WARMS_PER_PASS) {
                warmDetail(row.repo(), row.number(), Duration.ofMinutes(10));
            }
        }
    }

    /** Refreshes one pull request's cached detail when it is older than {@code freshness}; a failure keeps the cached copy. */
    public void warmDetail(String repo, int number, Duration freshness)
    {
        warmDetail(repo + "#" + number, () -> refreshPullRequestDetailFromRemote(repo, number, freshness));
    }

    public void warmDetail(PullRequestRead route, Duration freshness)
    {
        warmDetail(route.ref().fullName(), () -> refreshPullRequestDetailFromRemote(route, freshness));
    }

    private void warmDetail(String ref, Runnable refresh)
    {
        try {
            refresh.run();
        }
        catch (RuntimeException failure) {
            rethrowIfInterrupted(failure);
            if (isRateLimit(failure) || failure instanceof HostingFailure) {
                throw failure;
            }
            log.warn("Could not warm PR {}; retaining cached detail: {}", ref, failure.getMessage());
        }
    }

    /** Returns detail for a pull request the user opened. Background readers use {@link #getPullRequestDetail} instead. */
    public PullRequestDetail openPullRequestDetail(PullRequestRead route)
    {
        PullRequestDetail detail = getPullRequestDetail(route);
        // Opening the pull request dates the "since you last looked"
        // comparison. It is deliberately unconditional and separate from the
        // Recent stream, which needs a stronger signal than a triage click.
        markViewed(detail.id());
        return detail;
    }

    public PullRequestDetail getPullRequestDetail(PullRequestRead route)
    {
        return findPullRequestDetail(route).orElseGet(() -> refreshPullRequestDetailFromRemote(route).detail());
    }

    /**
     * The detail for a link's card: a first read answers before anything reads the diff, and nothing dates the viewer's last look. A pasted
     * list asks for many at once; two are read at a time, so its first cards show early rather than all of them at the end.
     */
    public PullRequestDetail previewPullRequestDetail(PullRequestRead route)
    {
        return findPullRequestDetail(route).orElseGet(() -> {
            firstPreviews.acquireUninterruptibly();
            try {
                return refreshDetailOnce(route, RefreshPolicy.preview()).detail();
            }
            finally {
                firstPreviews.release();
            }
        });
    }

    /**
     * Captures account and repository identity once before reading desktop projections. A stored request the desktop sign-in does not read,
     * such as a GitLab merge request, opens the way Needs attention opens it; any other request reads through the desktop sign-in.
     */
    public PullRequestRead prepareRead(String repo, int number)
    {
        Optional<HostingReadSession> desktop = credentialService.isGitHubAccountConfigured() ? Optional.of(credentialService.captureHostingRead()) : Optional.empty();
        Optional<PullRequestRoute> stored = store.findIdByRepoAndNumber(repo, number)
                .filter(id -> desktop.filter(session -> requests.readingAccounts(ImmutableSet.of(id)).getOrDefault(id, ImmutableSet.of()).contains(session.accountId())).isEmpty())
                .flatMap(store::findById)
                .map(row -> attentionRoutes(ImmutableList.of(row)).get(row.id()))
                .filter(route -> route.workspaceId().isPresent() || route.accountId().isPresent());
        if (stored.isPresent()) {
            return prepareRead(stored.orElseThrow(), repo, number);
        }
        return requestRead(desktop.orElseGet(credentialService::captureHostingRead), repo, number);
    }

    public HostingAccount desktopViewer()
    {
        return connections.account(credentialService.captureHostingRead());
    }

    /** A deferred chat reply belongs to the sign-in the user saw, even when another account reads this stored request. */
    public PullRequestRead prepareDesktopRead(long expectedAccountId, String repo, int number)
    {
        HostingReadSession session = credentialService.captureHostingRead();
        if (session.accountId() != expectedAccountId) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "The GitHub account changed. Check the review thread before replying.");
        }
        return requestRead(session, repo, number);
    }

    public PullRequestRead prepareRead(PullRequestRoute routing, String repo, int number)
    {
        if (routing.accountId().isEmpty()) {
            return prepareRead(routing.workspaceId().orElse(null), repo, number);
        }
        return requestRead(connections.readSession(routing.accountId().getAsLong()), repo, number);
    }

    /**
     * {@link #prepareRead(PullRequestRoute, String, int)} for a request whose detail is read next. GitHub's answer for a request describes its
     * repository too, so a repository nothing here knows is read with the request rather than before it.
     */
    public PullRequestRead prepareDetailRead(PullRequestRoute routing, String repo, int number)
    {
        if (routing.workspaceId().isPresent() || store.findIdByRepoAndNumber(repo, number).isPresent()) {
            return prepareRead(routing, repo, number);
        }
        HostingReadSession session = routing.accountId().isPresent() ? connections.readSession(routing.accountId().getAsLong()) : credentialService.captureHostingRead();
        if (connections.findRepository(session, repo).isEmpty()) {
            requests.readWithRepository(session, repo, number);
        }
        return requestRead(session, repo, number);
    }

    /**
     * The route for a read of stored data alone. A workspace's comes from its binding without contacting the provider, so no card waits
     * for that; one whose stored repository has another path, as after a rename, is verified as {@link #prepareRead} does.
     */
    public PullRequestRead prepareStoredRead(PullRequestRoute routing, String repo, int number)
    {
        return routing.workspaceId().map(workspaceHosting::storedRead)
                .filter(stored -> stored.repository().fullPath().equalsIgnoreCase(repo))
                .map(stored -> new PullRequestRead(stored.session(), stored.repository(), number, stored.login()))
                .orElseGet(() -> prepareRead(routing, repo, number));
    }

    private HostingRepository accountRepository(HostingReadSession session, String repo)
    {
        return connections.findRepository(session, repo).orElseGet(() -> connections.resolveRepository(session, repo));
    }

    private HostingTarget accountTarget(long accountId, String repo)
    {
        HostingReadSession session = connections.readSession(accountId);
        return new HostingTarget(session.access(), accountRepository(session, repo));
    }

    public PullRequestRead prepareRead(String workspaceId, String repo, int number)
    {
        if (workspaceId == null || workspaceId.isBlank()) {
            return prepareRead(repo, number);
        }
        WorkspaceHostingRead selected = workspaceHosting.captureRead(workspaceId);
        checkArgument(selected.repository().fullPath().equalsIgnoreCase(repo), "Request belongs to another workspace repository");
        return new PullRequestRead(selected.session(), selected.repository(), number, selected.login());
    }

    public String requestHeadRef(PullRequestRead route)
    {
        return contents(route).headRef(route.number());
    }

    /** Reads the stored row without contacting the provider or marking the pull request viewed. */
    public Optional<PullRequest> findStored(PullRequestRead route)
    {
        return rows.find(route);
    }

    public Optional<Long> findStoredId(PullRequestRead route)
    {
        return rows.findId(route);
    }

    public long storedPullRequestId(PullRequestRead route)
    {
        return findStoredId(route).orElseThrow(() -> PullRequestSnapshotService.missing("Pull request"));
    }

    public List<PullRequest> listWorkspaceAttentionCandidates(String workspaceId)
    {
        return workspaceHosting.cachedAttention(workspaceId);
    }

    public boolean hasMergeQueue(PullRequestRead route, String baseRef)
    {
        return actions.hasMergeQueue(route, baseRef);
    }

    public String automaticMergeStrategy(PullRequestRead route, String baseRef)
    {
        if (baseRef != null && hasMergeQueue(route, baseRef)) {
            return "queue";
        }
        HostingTarget target = route.target();
        return integrations.of(target).writer().defaultMergeStrategy(target, route.number());
    }

    public PullRequestPage listWorkspacePullRequests(String workspaceId, int page, int pageSize, String search)
    {
        checkPage(page, pageSize);
        return workspaceHosting.cachedPullRequests(workspaceId, page, pageSize, search);
    }

    private PullRequestRead requestRead(HostingReadSession session, String repo, int number)
    {
        return new PullRequestRead(session, accountRepository(session, repo), number, connections.account(session).login());
    }

    /** Clear an old credential's remote groups while the caller holds the snapshot lock. */
    void prepareRead(PullRequestRead route)
    {
        findStoredId(route).ifPresent(id -> snapshots.prepareScope(id, route.scope()));
    }

    private HostingPullRequestSnapshot refreshMetadata(PullRequestRead route, boolean force)
    {
        try {
            return requests.refresh(route.session(), route.repository().id(), route.number(), force);
        }
        catch (HostingFailure failure) {
            if (PullRequestSnapshotService.inaccessible(failure)) {
                route.withSnapshot(() -> {
                    findStoredId(route).filter(id -> snapshots.matchesScope(id, route.scope())).ifPresent(snapshots::clearRemote);
                    return null;
                });
            }
            throw failure;
        }
    }

    private void markViewed(long prId)
    {
        try {
            viewStateStore.markViewed(prId);
        }
        catch (RuntimeException failure) {
            log.debug("Could not stamp viewed_at for {}: {}", prId, failure.toString());
        }
    }

    DetailRefresh refreshPullRequestDetailFromRemote(PullRequestRead route)
    {
        return refreshDetailOnce(route, RefreshPolicy.detail());
    }

    /** The background warm refresh, which nobody is waiting for. */
    DetailRefresh refreshPullRequestDetailFromRemote(String repo, int number, Duration freshness)
    {
        return refreshPullRequestDetailFromRemote(prepareRead(repo, number), freshness);
    }

    DetailRefresh refreshPullRequestDetailFromRemote(PullRequestRead route, Duration freshness)
    {
        return refreshDetailOnce(route, RefreshPolicy.background(freshness));
    }

    DetailRefresh refreshOpenedPullRequestDetailFromRemote(PullRequestRead route)
    {
        return refreshDetailOnce(route, RefreshPolicy.opened());
    }

    /** Keeps a link's card current; {@code opened} is a review comment's, whose thread is read as opening the pull request would. */
    DetailRefresh refreshPullRequestPreviewFromRemote(PullRequestRead route, boolean opened)
    {
        return refreshDetailOnce(route, opened ? RefreshPolicy.commentPreview() : RefreshPolicy.preview());
    }

    DetailRefresh refreshPullRequestChecksFromRemote(PullRequestRead route)
    {
        return refreshDetailOnce(route, RefreshPolicy.checks());
    }

    PullRequestDetail refreshAllPullRequestDetailFromRemote(PullRequestRead route)
    {
        return refreshDetailOnce(route, RefreshPolicy.forced()).detail();
    }

    /** Refreshes the facts an explicitly authorized automatic action is about to use, under its captured account. */
    public PullRequestDetail refreshForAction(PullRequestRead route)
    {
        return refreshAllPullRequestDetailFromRemote(route);
    }

    private DetailRefresh refreshDetailOnce(PullRequestRead route, RefreshPolicy policy)
    {
        PullRequestRef ref = route.ref();
        DetailKey key = new DetailKey(parseRef(ref.repoFullName().toLowerCase(Locale.ROOT), ref.number()), route.scope());
        DetailWork work = new DetailWork(policy, new CompletableFuture<>());
        DetailWork running = detailRefreshes.putIfAbsent(key, work);
        if (running != null) {
            DetailRefresh result = joined(running.result());
            if (!policy.canReuse(running.policy())) {
                detailRefreshes.remove(key, running);
                return refreshDetailOnce(route, policy);
            }
            return result;
        }
        try {
            DetailRefresh result = route.withSnapshot(() -> {
                prepareRead(route);
                return refreshDetailGroups(route, policy);
            });
            work.result().complete(result);
            return result;
        }
        catch (RuntimeException | Error failure) {
            work.result().completeExceptionally(failure);
            throw failure;
        }
        finally {
            detailRefreshes.remove(key, work);
        }
    }

    private DetailRefresh refreshDetailGroups(PullRequestRead route, RefreshPolicy policy)
    {
        PullRequestRef ref = route.ref();
        String login = route.login();
        Optional<PullRequest> previousRow = findStored(route);
        Optional<StoredPrDetail> previous = previousRow.flatMap(row -> details.find(row.id()));
        boolean missing = previous.isEmpty();
        PrDetailFreshness times = previousRow.map(row -> snapshots.findFreshness(row.id())).orElseGet(PrDetailFreshness::unknown);
        Instant now = clock.instant();
        boolean metadataLag = previousRow.isPresent() && previous.isPresent()
                && newer(previousRow.orElseThrow().updatedAt(), Optional.ofNullable(previous.orElseThrow().raw().updatedAt()));
        boolean missingCoordinates = previous.filter(detail -> detail.raw().headSha() == null || detail.raw().baseSha() == null).isPresent();
        boolean missingHead = previous.filter(detail -> detail.raw().headSha() == null || detail.raw().headSha().isBlank()).isPresent();
        // A warm pass rechecks on a timer only what timed summaries follow; any other pull request waits for activity. The reactions
        // and thread resolutions the provider does not report as activity wait until someone opens it.
        boolean timed = !policy.warm() || previousRow.filter(PullRequestDiscoverySync::timed).isPresent();
        Optional<HostingPullRequestSnapshot> cachedMetadata = requests.cached(route.session(), route.repository().id(), route.number());
        // The host stops blocking a merge once the checks it requires pass, so a read of the checks asks about that too.
        boolean blocked = previous.filter(detail -> "blocked".equalsIgnoreCase(detail.raw().mergeableState())).isPresent();
        boolean metadataDue = missing || policy.force() || metadataLag || missingHead || cachedMetadata.isEmpty()
                || (policy.checksOnly() && blocked && expired(times.metadataAt(), policy.freshness(), now))
                || (!policy.checksOnly() && (missingCoordinates || (timed && expired(times.metadataAt(), policy.freshness(), now))
                || cachedMetadata.flatMap(HostingPullRequestSnapshot::etag).isEmpty()));
        PullRequest row = previousRow.orElse(null);
        StoredPrDetail detail = previous.orElse(null);
        boolean full = missing;
        // Someone waits for a first read, so it asks what it can side by side; what is saved, and in which order, stays the same.
        boolean awaited = missing && !policy.warm();
        Optional<CompletableFuture<StoredPrDetail>> firstDiscussion = Optional.empty();
        if (metadataDue) {
            // An unknown repository was read with this metadata a moment ago.
            HostingPullRequestSnapshot fetched = cachedMetadata
                    .filter(cached -> awaited && !policy.force() && !expired(Optional.of(cached.validatedAt()), policy.freshness(), now))
                    .orElseGet(() -> refreshMetadata(route, policy.force() || missingCoordinates || missingHead));
            row = rows.observe(route, fetched.pullRequest().withViewerOrigin(login).withInboxReviewRequest(contents(route).reviewRequested(route.target(), route.number(), login)));
            PrRawDetail raw = fetched.detail();
            full |= previous.filter(value -> !value.raw().equals(raw)).isPresent();
            if (awaited) {
                firstDiscussion = Optional.of(supplyAsync(() -> contents(route).discussion(route.target(), route.number(), StoredPrDetail.unread(raw), Optional.empty()),
                        Thread::startVirtualThread));
            }
            boolean viewerCanWrite = contents(route).viewerCanWrite(route.target());
            detail = snapshots.saveMetadata(row.id(), raw, viewerCanWrite, route);
        }
        PullRequest current = requireNonNull(row, "pull request is missing");
        Instant sourceAt = discussionSourceUpdatedAt(current);
        boolean headChanged = previous.isPresent() && !Objects.equals(previous.orElseThrow().raw().headSha(), detail.raw().headSha());
        boolean settled = !missing && !policy.force() && !headChanged && detail.reviewsComplete() && detail.timelineComplete();
        // The card's CI is GitHub's combined status, which can disagree with the runs for good: a job a newer run replaced still counts
        // here. So only a CI change after the checks were read makes them stale.
        boolean checkChanged = current.ciStatus() != PullRequestDetailMapper.aggregateCiStatus(detail.checkRuns())
                && times.checksAt().map(at -> current.activityAt() != null && current.activityAt().isAfter(at)).orElse(true);
        List<PrCheckRunState> checksBefore = detail.checkRuns();
        // Checks still running when a pull request closed finish without any activity.
        boolean checksDue = missing || policy.force() || headChanged || checkChanged || !detail.checkRunsComplete()
                || ((timed || current.ciStatus() == PullRequestDetail.CiStatus.PENDING) && expired(times.checksAt(), policy.freshness(), now));
        // The discussion below never changes them and takes about as long to read, so they are asked for first and saved after it.
        Optional<CompletableFuture<PullRequestContentReader.Checks>> checks = checksDue ? Optional.of(snapshots.askForChecks(route, current.id(), detail)) : Optional.empty();
        // Opening uses a short freshness window; periodic refreshes reconcile quiet discussions less often
        // because every pass paginates the full history, including several GraphQL reaction/thread queries.
        boolean quiet = settled && !newer(sourceAt, times.discussionSourceUpdatedAt());
        boolean discussionDue = !quiet || (timed && expired(times.discussionAt(), policy.discussionFreshness(), now));
        if ((!policy.checksOnly() || missing) && discussionDue) {
            // A background read asks with ETags first and reads again only the sections whose source moved, so most of its GraphQL
            // reads are skipped. Refreshes someone waits for, opening included, still read everything: thread resolutions change no
            // REST response.
            Optional<DiscussionProbe> probe = policy.warm() && settled
                    ? contents(route).probeDiscussion(route.target(), route.number(), details.findDiscussionEtags(current.id())) : Optional.empty();
            if (probe.filter(DiscussionProbe::unchanged).isPresent()) {
                detail = snapshots.saveDiscussion(current.id(), detail, sourceAt, route);
            }
            else {
                StoredPrDetail saved = detail;
                StoredPrDetail fetched = firstDiscussion.map(asked -> joined(asked))
                        .map(read -> new StoredPrDetail(saved.raw(), read.reviews(), read.timeline(), saved.checkRuns(), read.unavailableSections(), saved.viewerCanWrite()))
                        .orElseGet(() -> contents(route).discussion(route.target(), route.number(), saved, probe));
                detail = snapshots.saveDiscussion(current.id(), fetched, sourceAt, route);
                // Taken before the refetch, these ETags can only be older than what was saved; a partial save keeps none.
                boolean complete = fetched.reviewsComplete() && fetched.timelineComplete();
                probe.ifPresent(asked -> details.updateDiscussionEtags(current.id(), complete ? asked.etags() : ImmutableMap.of()));
                full = true;
            }
        }
        if (checks.isPresent()) {
            try {
                detail = snapshots.saveChecks(route, current.id(), checks.orElseThrow());
            }
            catch (RuntimeException failure) {
                if (isRateLimit(failure) || failure instanceof HostingFailure || PullRequestSnapshotService.inaccessible(failure)) {
                    throw failure;
                }
                log.warn("Could not refresh checks for {}; retaining cached checks: {}", ref.fullName(), failure.getMessage());
            }
        }
        StoredPrDetail stored = detail;
        storeDetail(current, stored, login);
        if (stored.checkRunsComplete() && !stored.checkRuns().equals(checksBefore)
                && PullRequestDetailMapper.aggregateCiStatus(stored.checkRuns()) != current.ciStatus()) {
            discovery.requestSummary(route.session(), ref);
        }
        // An edited description leaves no timeline event; the update that carried it dates the edit.
        Optional<Instant> describedAt = previous.filter(old -> !Objects.equals(old.raw().body(), stored.raw().body())).map(ignored -> stored.raw().updatedAt());
        Stream.of(stored.timelineComplete() ? attentionActivityAt(stored.timeline(), login) : Optional.<Instant>empty(), describedAt)
                .flatMap(Optional::stream).filter(Objects::nonNull).max(Comparator.naturalOrder())
                .ifPresent(at -> store.observeAttentionActivity(current.id(), at));
        // Patches are most of what a pull request downloads, so a preview reads none and a warm pass keeps them only for the viewer's own
        // work; opening another pull request, or starting a review of it, reads its diff then.
        if (policy.diff() && (!policy.checksOnly() || missing) && (!policy.warm() || PullRequestDiscoverySync.viewersWork(current))
                && (policy.force() || !snapshots.defaultDiffMatches(current.id(), detail.raw()))) {
            syncDiffQuietly(route, current);
        }
        return new DetailRefresh(full,
                PullRequestDetailMapper.toPullRequestDetail(current.id(), ref.repoFullName(), ref.number(), stored, stored.viewerCanWrite(),
                        Optional.ofNullable(current.ciStatus())));
    }

    Instant discussionSourceUpdatedAt(PullRequest row)
    {
        return store.findDiscussionActivityAt(row.id()).filter(at -> at.isAfter(row.updatedAt())).orElse(row.updatedAt());
    }

    private static boolean expired(Optional<Instant> validatedAt, Duration freshness, Instant now)
    {
        return validatedAt.filter(at -> at.isAfter(now.minus(freshness))).isEmpty();
    }

    private static boolean newer(Instant sourceAt, Optional<Instant> validatedSource)
    {
        return sourceAt != null && validatedSource.filter(at -> !at.isBefore(sourceAt)).isEmpty();
    }

    private record DetailKey(PullRequestRef ref, String scope) {}

    private record DetailWork(RefreshPolicy policy, CompletableFuture<DetailRefresh> result) {}

    /** Returns locally persisted diff files without contacting the provider. */
    public List<DiffFile> getPullRequestDiffFiles(PullRequestRead route, String baseSha, String headSha)
    {
        return readStored(route, () -> snapshots.getDiffFiles(storedPullRequestId(route), baseSha, headSha));
    }

    /** Rejects a cached diff from another head before a review freezes it as evidence. */
    public List<DiffFile> getValidatedPullRequestDiffFiles(PullRequestRead route, String headSha)
    {
        return readStored(route, () -> snapshots.getValidatedDiffFiles(storedPullRequestId(route), headSha));
    }

    public List<DiffCommit> getPullRequestDiffCommits(PullRequestRead route)
    {
        return readStored(route, () -> snapshots.getDiffCommits(storedPullRequestId(route)));
    }

    /** Returns locally persisted file content without contacting the provider. */
    public PullRequestFileContent getPullRequestDiffFileContent(PullRequestRead route, String path, String baseSha, String headSha)
    {
        return readStored(route, () -> snapshots.getFileContent(storedPullRequestId(route), path, baseSha, headSha));
    }

    private <T> T readStored(PullRequestRead route, Supplier<T> read)
    {
        return findStoredId(route).flatMap(id -> readCommitted(id, route.scope(), read)).orElseGet(() -> route.withSnapshot(() -> {
            prepareRead(route);
            return read.get();
        }));
    }

    /**
     * A refresh holds the snapshot lock across provider calls, so a read that waited for it stalled as long as the network did. A row
     * already in the reader's credential scope needs no clearing and is read as committed; a clear overlapping that read leaves this
     * empty and sends the reader through the lock, so one credential's rows never reach another's reader.
     */
    private <T> Optional<T> readCommitted(long prId, String scope, Supplier<T> read)
    {
        long clears = snapshots.clears();
        if (clears % 2 == 0 && snapshots.matchesScope(prId, scope)) {
            T value = read.get();
            if (snapshots.clears() == clears) {
                return Optional.of(value);
            }
        }
        return Optional.empty();
    }

    void refreshPullRequestDiffFromRemote(PullRequestRead route, String baseSha, String headSha)
    {
        route.withSnapshot(() -> {
            snapshots.refreshDiff(route, storedPullRequestId(route), baseSha, headSha);
            return null;
        });
    }

    void refreshPullRequestDiffFileContentFromRemote(PullRequestRead route, String path, String baseSha, String headSha)
    {
        route.withSnapshot(() -> {
            snapshots.refreshFileContent(route, storedPullRequestId(route), path, baseSha, headSha);
            return null;
        });
    }

    /** What the app supports through the implementation chosen for the request's server. */
    public HostingCapabilities capabilities(PullRequestRead route)
    {
        return integrations.of(route.target()).capabilities();
    }

    private PullRequestContentReader contents(PullRequestRead route)
    {
        return integrations.of(route.target()).contents();
    }

    public Posted createReviewComment(PullRequestRead route, InlineReviewComment comment)
    {
        return actions.createReviewComment(route, comment);
    }

    public PullRequestDetail commentOnPullRequest(PullRequestRead route, String body)
    {
        return actions.commentOnPullRequest(route, body);
    }

    /** Keeps a picture with the request's repository, for words that will show it at the address this returns. An issue's repository has the same ones. */
    public String addPicture(PullRequestRead route, PostedPicture picture)
    {
        return integrations.of(route.target()).writer().addPicture(route.target(), picture);
    }

    public boolean toggleReaction(PullRequestRead route, String target, Optional<Long> commentId, String content, Optional<Boolean> viewerHasReacted)
    {
        return actions.toggleReaction(route, target, commentId, content, viewerHasReacted);
    }

    public void updateTitle(PullRequestRead route, String title)
    {
        actions.updateTitle(route, title);
    }

    public void updateDescription(PullRequestRead route, String description)
    {
        actions.updateDescription(route, description);
    }

    public void closePullRequest(PullRequestRead route)
    {
        actions.closePullRequest(route);
    }

    public void closePullRequest(PullRequestRead route, WriteAuthorization authorization)
    {
        actions.closePullRequest(route, Optional.of(authorization));
    }

    public void reopenPullRequest(PullRequestRead route)
    {
        actions.reopenPullRequest(route);
    }

    public void markDraft(PullRequestRead route)
    {
        actions.markDraft(route);
    }

    public void updateBranch(PullRequestRead route, String headSha, boolean rebase)
    {
        actions.updateBranch(route, headSha, rebase);
    }

    public void markReadyForReview(PullRequestRead route)
    {
        actions.markReadyForReview(route);
    }

    public void updateMetadata(PullRequestRead route, Optional<List<String>> assignees, Optional<List<String>> labels)
    {
        actions.updateMetadata(route, assignees, labels);
    }

    public void updateReviewerRequest(PullRequestRead route, String login, boolean requested)
    {
        actions.updateReviewerRequest(route, login, requested);
    }

    /** Posts an agent's reply, which gives the provider no commands. */
    public void replyToReviewComment(String repo, int number, long commentId, String body)
    {
        PullRequestRead route = prepareRead(repo, number);
        actions.replyToReviewComment(route, commentId, route.session().access().server().provider().withoutCommands(body));
    }

    public PullRequestDetail replyToReviewComment(PullRequestRead route, long commentId, String body)
    {
        return actions.replyToReviewComment(route, commentId, body);
    }

    /** Edits a posted comment or review body on the provider, then patches the cached copies of that body. */
    public PullRequestDetail editComment(PullRequestRead route, String target, long commentId, String body)
    {
        return actions.editComment(route, target, commentId, body);
    }

    /** A delivery check needs the routed account's latest reviews, including pending ones, even when the local discussion looks current. */
    public ReviewHistory readGitHubReviews(PullRequestRead route)
    {
        checkArgument(route.target().access().server().equals(HostingServer.GITHUB_COM), "Delivery checks require GitHub.com");
        return gitHub.fetchReviewHistory(route.target().access().token(), route.ref());
    }

    /** Push access by latest comment id on each current, unresolved thread, using the workspace's account. */
    public Map<Long, Boolean> reviewCommentPermissions(PullRequestRead route)
    {
        checkArgument(route.target().access().server().equals(HostingServer.GITHUB_COM), "Review comment permissions require GitHub.com");
        return gitHub.latestReviewCommentPermissions(route.target().access().token(), route.ref());
    }

    /** The latest comment of each current, unresolved review thread whose author can push to the repository. */
    public Set<Long> reviewCommentsByPushers(String repo, int number)
    {
        return gitHub.latestReviewCommentPermissions(credentialService.resolveGitHubToken(), parseRef(repo, number)).entrySet().stream()
                .filter(Map.Entry::getValue)
                .map(Map.Entry::getKey)
                .collect(toImmutableSet());
    }

    public void setReviewThreadResolved(String repo, int number, long rootCommentId, boolean resolved)
    {
        actions.setReviewThreadResolved(prepareRead(repo, number), rootCommentId, resolved);
    }

    public void setReviewThreadResolved(PullRequestRead route, long rootCommentId, boolean resolved)
    {
        actions.setReviewThreadResolved(route, rootCommentId, resolved);
    }

    /**
     * Submits a review, with any inline comments, for the given pull request on the provider and
     * records a local reviewed state.
     */
    public Posted submitReview(PullRequestRead route, long prId, String event, String body, List<InlineReviewComment> comments, String commitId)
    {
        return actions.submitReview(route, prId, event, body, comments, commitId);
    }

    public Posted approveReview(PullRequestRead route, long prId, String commitId, WriteAuthorization authorization)
    {
        return actions.submitReview(route, prId, "APPROVE", "", ImmutableList.of(), commitId, Optional.of(authorization));
    }

    /**
     * A write the provider accepted. The threads are what it returned for the new comments, empty when they
     * could not be read back; a review id limits them to that review.
     */
    public record Posted(PullRequestDetail detail, OptionalLong reviewId, List<PrTimelineEvent> threads)
    {
        public Posted
        {
            requireNonNull(detail, "detail is null");
            requireNonNull(reviewId, "reviewId is null");
            threads = ImmutableList.copyOf(threads);
        }
    }

    public Optional<String> findHeadSha(PullRequestRead route)
    {
        return findStoredDetail(route).map(StoredPrDetail::raw).map(PrRawDetail::headSha);
    }

    public MergeResult mergePullRequest(PullRequestRead route, long prId, String strategy, String headSha)
    {
        return actions.mergePullRequest(route, prId, strategy, headSha);
    }

    public MergeResult mergePullRequest(PullRequestRead route, long prId, String strategy, String headSha, WriteAuthorization authorization)
    {
        return actions.mergePullRequest(route, prId, strategy, headSha, Optional.of(authorization));
    }

    public void removeFromMergeQueue(PullRequestRead route, boolean autoMerge)
    {
        actions.removeFromMergeQueue(route, autoMerge);
    }

    // ── Private helpers ───────────────────────────────────────────────────────

    private static void checkPage(int page, int pageSize)
    {
        checkArgument(page >= 0, "page is negative");
        checkArgument(pageSize > 0 && pageSize <= 100, "pageSize must be between 1 and 100");
    }

    private void storeDetail(PullRequest pullRequest, StoredPrDetail detail, String currentLogin)
    {
        long prId = pullRequest.id();
        PullRequest current = store.findById(prId).orElse(pullRequest);
        if (detail.raw().updatedAt() != null && current.updatedAt().isAfter(detail.raw().updatedAt())) {
            return;
        }
        updateListState(prId, detail);
        PrViewState viewState = viewStateStore.findByPrIds(ImmutableSet.of(prId)).get(prId);
        attention.reconcileHandledActionFromReviews(prId, detail.reviews(), currentLogin, viewState);
        viewState = viewStateStore.findByPrIds(ImmutableSet.of(prId)).get(prId);
        if (needsReviewAgain(pullRequest, detail, currentLogin, viewState)) {
            viewStateStore.markNeedsReview(prId);
        }
        Instant pushedAt = detail.timelineComplete() ? PullRequestDetailMapper.latestPushAt(detail.timeline()) : current.headPushedAt();
        if (current.headPushedAt() != null && (pushedAt == null || current.headPushedAt().isAfter(pushedAt))) {
            // A summary can date an observed force-push later than the commit's timestamp.
            pushedAt = current.headPushedAt();
        }
        store.updateEnrichment(
                prId,
                detail.raw().updatedAt(),
                Optional.empty(),
                detail.raw().additions(),
                detail.raw().deletions(),
                detail.timelineComplete() ? PullRequestDetailMapper.countComments(detail.timeline()) : pullRequest.commentCount(),
                detail.raw().mergeable(),
                detail.raw().mergeableState(),
                pushedAt,
                detail.raw().headRef(),
                detail.raw().requestedReviewers(),
                pullRequest.author().equalsIgnoreCase(currentLogin) ? AUTHORED
                        : detail.raw().requestedReviewers().stream().anyMatch(currentLogin::equalsIgnoreCase)
                                || PullRequest.requestsTeam(detail.raw().requestedReviewers())
                                && discovery.polled(PullRequestDiscovery::reviewRequests).contains(parseRef(pullRequest.repo(), pullRequest.number())) ? REVIEW_REQUESTED : OTHER,
                detail.timeline().stream()
                        .filter(event -> "review_requested".equals(event.event()) && currentLogin.equalsIgnoreCase(event.payload().requestedReviewer()))
                        .map(PrTimelineEvent::timestamp)
                        .filter(Objects::nonNull)
                        .max(Comparator.naturalOrder()),
                detail.reviewsComplete() && detail.timelineComplete() ? reviewDecision(detail.reviews(), detail.timeline()) : Optional.ofNullable(pullRequest.reviewDecision()),
                activityFingerprints(detail));
    }

    private void syncDiffQuietly(PullRequestRead route, PullRequest pullRequest)
    {
        try {
            snapshots.refreshDefaultDiff(route, pullRequest.id());
        }
        catch (RuntimeException failure) {
            if (isRateLimit(failure) || failure instanceof HostingFailure || PullRequestSnapshotService.inaccessible(failure)) {
                throw failure;
            }
            log.warn("Failed to sync diff for PR {}/{}: {}", pullRequest.repo(), pullRequest.number(), failure.getMessage());
        }
    }

    /** Returns persisted detail without contacting the provider or dating the viewer's last look. */
    public Optional<PullRequestDetail> findPullRequestDetail(String repo, int number)
    {
        return store.findIdByRepoAndNumber(repo, number)
                .flatMap(prId -> snapshots.findDetail(repo, number, prId, store.findById(prId).map(PullRequest::ciStatus)));
    }

    public Optional<PullRequest> findWorkspaceStored(String workspaceId, String repo, int number)
    {
        Workspace workspace = workspaces.findById(workspaceId).orElseThrow();
        checkArgument(workspace.monitoredRepository().fullName().equalsIgnoreCase(repo), "Request belongs to another workspace repository");
        return rows.find(workspace, number);
    }

    public Optional<Long> findWorkspaceHostingRepositoryId(String workspaceId)
    {
        return workspaceHosting.cachedRepositoryId(workspaceId);
    }

    public Optional<PullRequestDetail> findWorkspacePullRequestDetail(String workspaceId, String repo, int number)
    {
        return findWorkspaceStored(workspaceId, repo, number).flatMap(row -> workspaceCacheTarget(workspaceId).flatMap(target -> {
            String scope = PullRequestRead.scope(target);
            Supplier<Optional<PullRequestDetail>> read = () -> snapshots.findDetail(repo, number, row.id(), Optional.ofNullable(row.ciStatus()));
            return readCommitted(row.id(), scope, read).orElseGet(() -> PullRequestRead.withSnapshot(target.repositoryId(), number,
                    () -> snapshots.matchesScope(row.id(), scope) ? read.get() : Optional.empty()));
        }));
    }

    Optional<HostingCacheTarget> workspaceCacheTarget(String workspaceId)
    {
        return workspaceHosting.cacheTarget(workspaceId);
    }

    public List<PullRequest> findWorkspacePullRequestsByHeadRef(String workspaceId, String headRef)
    {
        Workspace workspace = workspaces.findById(workspaceId).orElseThrow();
        return rows.findByHead(workspace, headRef);
    }

    public Optional<PullRequestDetail> findPullRequestDetail(PullRequestRead route)
    {
        return readStored(route, () -> findStored(route)
                .flatMap(row -> snapshots.findDetail(route.repository().fullPath(), route.number(), row.id(), Optional.ofNullable(row.ciStatus()))));
    }

    public Optional<StoredPrDetail> findStoredDetail(PullRequestRead route)
    {
        return readStored(route, () -> findStoredId(route).flatMap(details::find));
    }

    private void updateListState(long prId, StoredPrDetail detail)
    {
        if (detail.raw() != null && detail.raw().state() != null) {
            store.updateDetails(prId, detail.raw());
        }
    }

    record DetailRefresh(boolean full, PullRequestDetail detail)
    {
        DetailRefresh
        {
            requireNonNull(detail, "detail is null");
        }
    }
}
