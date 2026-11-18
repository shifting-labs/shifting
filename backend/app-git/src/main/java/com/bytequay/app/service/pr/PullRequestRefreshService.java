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
package com.bytequay.app.service.pr;

import com.bytequay.app.service.credentials.CredentialService;
import com.bytequay.app.service.credentials.CredentialService.GitHubCredential;
import com.bytequay.app.workspace.WorkspaceOperationLocks;
import com.bytequay.core.domain.DiffFile;
import com.bytequay.core.domain.DiffFileContent;
import com.bytequay.core.domain.PullRequestDetail;
import com.bytequay.core.domain.PullRequestDetailRefresh;
import com.bytequay.core.domain.RepoRef;
import com.bytequay.core.store.WorkspaceStore;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;

import static com.bytequay.app.utils.Locks.withLock;
import static java.util.Objects.requireNonNull;

/** Coordinates scheduled and user-requested pull-request refreshes. */
@Service
public class PullRequestRefreshService
{
    private static final Duration DASHBOARD_FRESHNESS = Duration.ofMinutes(6);

    private final PullRequestService pullRequests;
    private final CredentialService credentials;
    private final WorkspaceStore workspaces;
    private final ApplicationEventPublisher events;
    private final Lock refreshLock = new ReentrantLock();
    private volatile DashboardSnapshot dashboardSnapshot;

    public PullRequestRefreshService(PullRequestService pullRequests, CredentialService credentials, WorkspaceStore workspaces, ApplicationEventPublisher events)
    {
        this.pullRequests = requireNonNull(pullRequests, "pullRequests is null");
        this.credentials = requireNonNull(credentials, "credentials is null");
        this.workspaces = requireNonNull(workspaces, "workspaces is null");
        this.events = requireNonNull(events, "events is null");
    }

    /** Tells an open review what the refresh established, so it can follow a moved head. */
    private void published(PullRequestRead route, long pullRequestId)
    {
        events.publishEvent(new PullRequestDetailRefreshed(pullRequestId, route.repository().fullPath(), route.number(), pullRequests.findHeadSha(route)));
    }

    /** Conditionally refreshes one pull request and returns only the data changed by that refresh. */
    public PullRequestDetailRefresh refreshDetail(String repo, int number)
    {
        return refreshDetail(pullRequests.prepareRead(repo, number));
    }

    public PullRequestDetailRefresh refreshDetail(PullRequestRead route)
    {
        PullRequestService.DetailRefresh refresh = pullRequests.refreshPullRequestDetailFromRemote(route);
        published(route, refresh.detail().id());
        return refresh.full() ? PullRequestDetailRefresh.full(refresh.detail()) : PullRequestDetailRefresh.status(refresh.detail());
    }

    public PullRequestDetailRefresh refreshChecks(PullRequestRead route)
    {
        PullRequestService.DetailRefresh refresh = pullRequests.refreshPullRequestChecksFromRemote(route);
        published(route, refresh.detail().id());
        return refresh.full() ? PullRequestDetailRefresh.full(refresh.detail()) : PullRequestDetailRefresh.status(refresh.detail());
    }

    public PullRequestDetailRefresh refreshOpenedDetail(PullRequestRead route)
    {
        PullRequestService.DetailRefresh refresh = pullRequests.refreshOpenedPullRequestDetailFromRemote(route);
        published(route, refresh.detail().id());
        // Another view may have refreshed the cache while this view was hidden.
        return PullRequestDetailRefresh.full(refresh.detail());
    }

    public void warmRecentDetails(int limit)
    {
        pullRequests.warmRecentDetails(limit);
    }

    /** Refreshes one pull request as the background warm pass does, then publishes what is stored, a head the pass moved included. */
    public void warmDetail(String workspaceId, String repo, int number)
    {
        PullRequestRead route = pullRequests.prepareRead(workspaceId, repo, number);
        PullRequestService.DetailRefresh refresh = pullRequests.refreshPullRequestDetailFromRemote(route, Duration.ofMinutes(10));
        published(route, refresh.detail().id());
    }

    /** Bypasses conditional requests and rebuilds the complete local pull-request snapshot. */
    public PullRequestDetail refreshAllDetail(PullRequestRead route)
    {
        PullRequestDetail detail = pullRequests.refreshAllPullRequestDetailFromRemote(route);
        published(route, detail.id());
        return detail;
    }

    /** Refreshes one diff snapshot and returns the newly persisted files. */
    public List<DiffFile> refreshDiffFiles(PullRequestRead route, String baseSha, String headSha)
    {
        return route.withSnapshot(() -> {
            pullRequests.refreshPullRequestDiffFromRemote(route, baseSha, headSha);
            return pullRequests.getPullRequestDiffFiles(route, baseSha, headSha);
        });
    }

    /** Refreshes one file body and returns the newly persisted content. */
    public DiffFileContent refreshDiffFileContent(PullRequestRead route, String path, String baseSha, String headSha)
    {
        return route.withSnapshot(() -> {
            pullRequests.refreshPullRequestDiffFileContentFromRemote(route, path, baseSha, headSha);
            return pullRequests.getPullRequestDiffFileContent(route, path, baseSha, headSha);
        });
    }

    /** Reuses a recent or in-flight dashboard refresh instead of queuing the same account scan again. */
    public void refreshDashboard()
    {
        DiscoveryAccounts accounts = discoveryAccounts();
        if (!dashboardIsFresh(accounts)) {
            refreshAndPublish(this::refreshDashboardIfStale);
        }
    }

    /** The scheduler already enforces its interval; a completed-scan cache must not skip the next due scan. */
    public void refreshScheduledDashboard()
    {
        refreshAndPublish(() -> discoverDashboard(discoveryAccounts()));
    }

    /** Refreshes discovered rows and the bounded warm-detail set for each repository. */
    public void refreshDashboardRows()
    {
        if (!refreshLock.tryLock()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "A pull request refresh is already in progress; try again shortly");
        }
        RuntimeException problem = null;
        try {
            pullRequests.discoverAccountPullRequests();
        }
        catch (RuntimeException failure) {
            problem = failure;
        }
        finally {
            refreshLock.unlock();
        }
        for (var workspace : workspaces.findAll()) {
            try {
                refreshWorkspace(workspace.id());
            }
            catch (RuntimeException failure) {
                if (problem == null) {
                    problem = failure;
                }
                else if (problem != failure) {
                    problem.addSuppressed(failure);
                }
            }
        }
        events.publishEvent(new PullRequestsRefreshed());
        if (problem != null) {
            throw problem;
        }
    }

    private void refreshDashboardIfStale()
    {
        DiscoveryAccounts accounts = discoveryAccounts();
        if (!dashboardIsFresh(accounts)) {
            discoverDashboard(accounts);
        }
    }

    private void discoverDashboard(DiscoveryAccounts accounts)
    {
        pullRequests.discoverAccountPullRequests();
        // A credential change during the scan must leave the new account stale.
        if (discoveryAccounts().sameAs(accounts)) {
            dashboardSnapshot = new DashboardSnapshot(accounts, Instant.now());
        }
    }

    /** Refreshes one repository before returning. */
    public void refreshRepository(RepoRef repository)
    {
        requireNonNull(repository, "repository is null");
        refresh(() -> pullRequests.syncRepository(repository));
    }

    /** Captures current routing locally; repository-scoped cache refreshes do not own workspace files or lifecycle. */
    public void refreshWorkspace(String workspaceId)
    {
        if (watched(workspaceId)) {
            refresh(() -> pullRequests.syncWorkspace(workspaceId));
        }
    }

    /**
     * A just-watched workspace shows no pull requests until its first discovery, which must not queue behind a scheduled dashboard
     * scan that takes minutes on a fresh database. The summary lock still paces its GraphQL; at worst it repeats a scheduled pass.
     */
    public void refreshWatchedWorkspace(String workspaceId)
    {
        if (watched(workspaceId)) {
            pullRequests.syncWorkspace(workspaceId);
        }
    }

    private boolean watched(String workspaceId)
    {
        return WorkspaceOperationLocks.withLock(workspaceId, () -> workspaces.isWatched(workspaceId) && workspaces.findById(workspaceId).isPresent());
    }

    private void refresh(Runnable action)
    {
        withLock(refreshLock, () -> {
            action.run();
            return null;
        });
    }

    private void refreshAndPublish(Runnable action)
    {
        try {
            refresh(action);
        }
        finally {
            events.publishEvent(new PullRequestsRefreshed());
        }
    }

    public boolean hasDiscoveryAccounts()
    {
        return pullRequests.hasDiscoveryAccounts();
    }

    private DiscoveryAccounts discoveryAccounts()
    {
        return new DiscoveryAccounts(credentials.configuredHostingAccountId(), credentials.cachedCredential(), pullRequests.connectedDiscoveryAccounts());
    }

    private boolean dashboardIsFresh(DiscoveryAccounts accounts)
    {
        DashboardSnapshot snapshot = dashboardSnapshot;
        return snapshot != null
                && snapshot.accounts().sameAs(accounts)
                && snapshot.refreshedAt().isAfter(Instant.now().minus(DASHBOARD_FRESHNESS));
    }

    private record DiscoveryAccounts(Optional<Long> desktopAccount, Optional<GitHubCredential> desktop, List<Long> connected)
    {
        boolean sameAs(DiscoveryAccounts other)
        {
            // CredentialService replaces the cached record when the token generation changes.
            return desktopAccount.equals(other.desktopAccount()) && desktop.orElse(null) == other.desktop().orElse(null) && connected.equals(other.connected());
        }
    }

    private record DashboardSnapshot(DiscoveryAccounts accounts, Instant refreshedAt) {}
}
