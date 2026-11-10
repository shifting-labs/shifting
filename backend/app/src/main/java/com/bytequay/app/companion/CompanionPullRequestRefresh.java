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
package com.bytequay.app.companion;

import com.bytequay.app.service.pr.PullRequestRead;
import com.bytequay.app.service.pr.PullRequestRefreshService;
import com.bytequay.app.service.pr.PullRequestService;
import com.bytequay.app.workspace.WorkspaceHostingService;
import com.bytequay.core.domain.CachedPrMetadata;
import com.bytequay.core.domain.PrDetailFreshness;
import com.bytequay.core.domain.PullRequest;
import com.bytequay.core.domain.StoredPrDetail;
import com.bytequay.core.domain.Workspace;
import com.bytequay.core.hosting.HostingPullRequestSnapshot;
import com.bytequay.core.hosting.WorkspaceHostingBinding;
import com.bytequay.core.store.PrDetailStore;
import com.bytequay.core.store.PrDiffStore;
import com.bytequay.core.store.PullRequestStore;
import com.bytequay.core.store.WorkspaceStore;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

import static com.bytequay.app.companion.CompanionReadBounds.identity;
import static com.bytequay.core.hosting.HostingPullRequestSnapshot.CONNECTED_ACCOUNT;
import static com.google.common.base.Preconditions.checkArgument;
import static java.util.Objects.requireNonNull;

/** Only an explicit selected phone read can fill its missing cache; periodic catalog sync never calls this service. */
@Service
public class CompanionPullRequestRefresh
{
    private final CompanionCatalogService catalog;
    private final WorkspaceStore workspaces;
    private final WorkspaceHostingService hosting;
    private final PullRequestStore rows;
    private final PrDetailStore details;
    private final PrDiffStore diffs;
    private final PullRequestService requests;
    private final PullRequestRefreshService refresh;
    private final Clock clock;

    public CompanionPullRequestRefresh(CompanionCatalogService catalog, WorkspaceStore workspaces, WorkspaceHostingService hosting,
            PullRequestStore rows, PrDetailStore details, PrDiffStore diffs, PullRequestService requests, PullRequestRefreshService refresh, Clock clock)
    {
        this.catalog = requireNonNull(catalog, "catalog is null");
        this.workspaces = requireNonNull(workspaces, "workspaces is null");
        this.hosting = requireNonNull(hosting, "hosting is null");
        this.rows = requireNonNull(rows, "rows is null");
        this.details = requireNonNull(details, "details is null");
        this.diffs = requireNonNull(diffs, "diffs is null");
        this.requests = requireNonNull(requests, "requests is null");
        this.refresh = requireNonNull(refresh, "refresh is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    public void ensure(String workspaceId, int number, String section, Optional<String> expectedHead)
    {
        checkArgument(identity(workspaceId) && number > 0, "Invalid selected pull request");
        Workspace workspace = catalog.watchedWorkspace(workspaceId);
        WorkspaceHostingBinding binding = workspaces.findHostingBinding(workspaceId).orElseThrow(CompanionPullRequestRefresh::changed);
        String scope = binding.accountId() + ":" + CONNECTED_ACCOUNT + ":" + binding.monitoredRepositoryId();
        Optional<HostingPullRequestSnapshot> snapshot = snapshot(workspaceId, number, binding);
        Optional<Long> id = rows.findByHostingRepository(binding.monitoredRepositoryId(), number).map(PullRequest::id);
        Optional<CachedPrMetadata> metadata = metadata(id, scope);
        PrDetailFreshness freshness = id.map(details::findFreshness).orElseGet(PrDetailFreshness::unknown);
        boolean metadataNeeded = snapshot.isEmpty() || stale(snapshot.orElseThrow().validatedAt(), 60) || metadata.isEmpty()
                || !Optional.ofNullable(metadata.orElseThrow().raw().headSha()).equals(snapshot.map(value -> value.detail().headSha()))
                || !Objects.equals(metadata.orElseThrow().raw().baseSha(), snapshot.orElseThrow().detail().baseSha());
        boolean discussionNeeded = section.equals("discussion") && (freshness.discussionAt().filter(at -> !stale(at, 60)).isEmpty()
                || metadata.filter(value -> value.unavailableSections().stream().anyMatch(CompanionPullRequestRefresh::discussionUnavailable)).isPresent()
                || snapshot.flatMap(value -> Optional.ofNullable(value.detail().updatedAt()))
                        .filter(updated -> freshness.discussionSourceUpdatedAt().filter(at -> !at.isBefore(updated)).isPresent()).isEmpty());
        boolean checksNeeded = section.equals("overview") && (freshness.checksAt().filter(at -> !stale(at, 30)).isEmpty()
                || metadata.filter(value -> value.unavailableSections().contains(StoredPrDetail.CHECKS)).isPresent());
        boolean diffNeeded = (section.equals("files") || section.equals("patch")) && metadata.filter(value -> value.raw().baseSha() != null && value.raw().headSha() != null
                && id.filter(prId -> diffs.defaultDiffValidated(prId, value.raw().baseSha(), value.raw().headSha())).isPresent()).isEmpty();
        if (metadataNeeded || discussionNeeded || checksNeeded || diffNeeded) {
            PullRequestRead route = requests.prepareRead(workspaceId, workspace.monitoredRepository().fullName(), number);
            if (!route.scope().equals(scope)) {
                throw changed();
            }
            if (metadataNeeded || discussionNeeded) {
                refresh.refreshDetail(route);
                requireSameBinding(workspaceId, binding);
            }
            requireHead(snapshot(workspaceId, number, binding), expectedHead);
            if (checksNeeded) {
                refresh.refreshChecks(route);
                requireSameBinding(workspaceId, binding);
            }
            if (diffNeeded || metadataNeeded && (section.equals("files") || section.equals("patch"))) {
                refresh.refreshDiffFiles(route, null, null);
                requireSameBinding(workspaceId, binding);
            }
        }
        requireSameBinding(workspaceId, binding);
        requireHead(snapshot(workspaceId, number, binding), expectedHead);
    }

    private Optional<HostingPullRequestSnapshot> snapshot(String workspaceId, int number, WorkspaceHostingBinding binding)
    {
        return hosting.cachedPullRequest(workspaceId, number).filter(value -> value.accountId() == binding.accountId()
                && value.request().repositoryId() == binding.monitoredRepositoryId() && value.request().number() == number
                && value.credentialScope().equals(CONNECTED_ACCOUNT));
    }

    private Optional<CachedPrMetadata> metadata(Optional<Long> id, String scope)
    {
        return id.flatMap(details::findMetadata).filter(value -> value.credentialScope().filter(scope::equals).isPresent());
    }

    private void requireSameBinding(String workspaceId, WorkspaceHostingBinding binding)
    {
        catalog.watchedWorkspace(workspaceId);
        if (!workspaces.findHostingBinding(workspaceId).filter(binding::equals).isPresent()) {
            throw changed();
        }
    }

    private static void requireHead(Optional<HostingPullRequestSnapshot> snapshot, Optional<String> expectedHead)
    {
        if (expectedHead.isPresent()) {
            String head = snapshot.map(value -> value.detail().headSha()).filter(value -> value.matches("(?:[0-9a-fA-F]{40}|[0-9a-fA-F]{64})"))
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT, "Pull request head is not cached"));
            if (!expectedHead.orElseThrow().equals(head)) {
                throw changed();
            }
        }
    }

    private boolean stale(Instant at, int seconds)
    {
        return at.isBefore(clock.instant().minusSeconds(seconds));
    }

    private static boolean discussionUnavailable(String section)
    {
        return section.equals(StoredPrDetail.TIMELINE) || section.equals(StoredPrDetail.COMMENTS) || section.equals(StoredPrDetail.REVIEW_THREADS);
    }

    private static CompanionReadUnavailable changed()
    {
        return new CompanionReadUnavailable(HttpStatus.CONFLICT, "The selected pull request or hosting account changed; refresh this view");
    }
}
