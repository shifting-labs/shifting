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
package io.github.shiftinglabs.shifting.app.companion;

import io.github.shiftinglabs.shifting.app.service.pr.PullRequestRead;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestRefreshService;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestService;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceHostingService;
import io.github.shiftinglabs.shifting.core.domain.CachedPrMetadata;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.hosting.HostingPullRequestSnapshot;
import io.github.shiftinglabs.shifting.core.hosting.WorkspaceHostingBinding;
import io.github.shiftinglabs.shifting.core.store.PrDetailStore;
import io.github.shiftinglabs.shifting.core.store.PullRequestStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

import static com.google.common.base.Preconditions.checkArgument;
import static io.github.shiftinglabs.shifting.app.companion.CompanionReadBounds.identity;
import static io.github.shiftinglabs.shifting.core.hosting.HostingPullRequestSnapshot.CONNECTED_ACCOUNT;
import static java.util.Objects.requireNonNull;

/** Only a phone's private-review read can refresh its pull request's cached metadata; periodic catalog sync never calls this service. */
@Service
public class CompanionPullRequestRefresh
{
    private final CompanionCatalogService catalog;
    private final WorkspaceStore workspaces;
    private final WorkspaceHostingService hosting;
    private final PullRequestStore rows;
    private final PrDetailStore details;
    private final PullRequestService requests;
    private final PullRequestRefreshService refresh;
    private final Clock clock;

    public CompanionPullRequestRefresh(CompanionCatalogService catalog, WorkspaceStore workspaces, WorkspaceHostingService hosting,
            PullRequestStore rows, PrDetailStore details, PullRequestService requests, PullRequestRefreshService refresh, Clock clock)
    {
        this.catalog = requireNonNull(catalog, "catalog is null");
        this.workspaces = requireNonNull(workspaces, "workspaces is null");
        this.hosting = requireNonNull(hosting, "hosting is null");
        this.rows = requireNonNull(rows, "rows is null");
        this.details = requireNonNull(details, "details is null");
        this.requests = requireNonNull(requests, "requests is null");
        this.refresh = requireNonNull(refresh, "refresh is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    public void ensure(String workspaceId, int number, String expectedHead)
    {
        checkArgument(identity(workspaceId) && number > 0, "Invalid selected pull request");
        Workspace workspace = catalog.watchedWorkspace(workspaceId);
        WorkspaceHostingBinding binding = workspaces.findHostingBinding(workspaceId).orElseThrow(CompanionPullRequestRefresh::changed);
        String scope = binding.accountId() + ":" + CONNECTED_ACCOUNT + ":" + binding.monitoredRepositoryId();
        Optional<HostingPullRequestSnapshot> snapshot = snapshot(workspaceId, number, binding);
        Optional<CachedPrMetadata> metadata = rows.findByHostingRepository(binding.monitoredRepositoryId(), number).map(PullRequest::id)
                .flatMap(details::findMetadata).filter(value -> value.credentialScope().filter(scope::equals).isPresent());
        boolean metadataNeeded = snapshot.isEmpty() || stale(snapshot.orElseThrow().validatedAt(), 60) || metadata.isEmpty()
                || !Optional.ofNullable(metadata.orElseThrow().raw().headSha()).equals(snapshot.map(value -> value.detail().headSha()))
                || !Objects.equals(metadata.orElseThrow().raw().baseSha(), snapshot.orElseThrow().detail().baseSha());
        if (metadataNeeded) {
            PullRequestRead route = requests.prepareRead(workspaceId, workspace.monitoredRepository().fullName(), number);
            if (!route.scope().equals(scope)) {
                throw changed();
            }
            refresh.refreshDetail(route);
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

    private void requireSameBinding(String workspaceId, WorkspaceHostingBinding binding)
    {
        catalog.watchedWorkspace(workspaceId);
        if (!workspaces.findHostingBinding(workspaceId).filter(binding::equals).isPresent()) {
            throw changed();
        }
    }

    private static void requireHead(Optional<HostingPullRequestSnapshot> snapshot, String expectedHead)
    {
        String head = snapshot.map(value -> value.detail().headSha()).filter(value -> value.matches("(?:[0-9a-fA-F]{40}|[0-9a-fA-F]{64})"))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT, "Pull request head is not cached"));
        if (!expectedHead.equals(head)) {
            throw changed();
        }
    }

    private boolean stale(Instant at, int seconds)
    {
        return at.isBefore(clock.instant().minusSeconds(seconds));
    }

    private static CompanionReadUnavailable changed()
    {
        return new CompanionReadUnavailable(HttpStatus.CONFLICT, "The selected pull request or hosting account changed; refresh this view");
    }
}
