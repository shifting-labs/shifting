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

import com.bytequay.app.companion.CompanionReadContract.Check;
import com.bytequay.app.companion.CompanionReadContract.PullRequestDetail;
import com.bytequay.app.workspace.WorkspaceHostingService;
import com.bytequay.core.domain.CachedPrMetadata;
import com.bytequay.core.domain.PrCheckRunState;
import com.bytequay.core.domain.PrDetailFreshness;
import com.bytequay.core.domain.PrRawDetail;
import com.bytequay.core.domain.PullRequest;
import com.bytequay.core.domain.StoredPrDetail;
import com.bytequay.core.domain.Workspace;
import com.bytequay.core.hosting.HostingPullRequestSnapshot;
import com.bytequay.core.hosting.WorkspaceHostingBinding;
import com.bytequay.core.store.PrDetailStore;
import com.bytequay.core.store.PullRequestStore;
import com.bytequay.core.store.WorkspaceStore;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSet;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static com.bytequay.app.companion.CompanionReadBounds.fits;
import static com.bytequay.app.companion.CompanionReadBounds.identity;
import static com.bytequay.app.companion.CompanionReadBounds.text;
import static com.bytequay.core.hosting.HostingPullRequestSnapshot.CONNECTED_ACCOUNT;
import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static java.util.Objects.requireNonNull;

/** An explicit selected-detail read. Only the exact account's cached head can identify a later user action. */
@Service
public class CompanionPullRequestReader
{
    private final CompanionCatalogService catalog;
    private final WorkspaceStore workspaces;
    private final WorkspaceHostingService hosting;
    private final PullRequestStore rows;
    private final PrDetailStore details;
    private final ObjectMapper mapper;
    private final Clock clock;

    public CompanionPullRequestReader(CompanionCatalogService catalog, WorkspaceStore workspaces, WorkspaceHostingService hosting,
            PullRequestStore rows, PrDetailStore details, ObjectMapper mapper, Clock clock)
    {
        this.catalog = requireNonNull(catalog, "catalog is null");
        this.workspaces = requireNonNull(workspaces, "workspaces is null");
        this.hosting = requireNonNull(hosting, "hosting is null");
        this.rows = requireNonNull(rows, "rows is null");
        this.details = requireNonNull(details, "details is null");
        this.mapper = requireNonNull(mapper, "mapper is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    public PullRequestDetail detail(String workspaceId, int number)
    {
        checkArgument(identity(workspaceId) && number > 0, "Invalid selected pull request");
        Workspace workspace = catalog.watchedWorkspace(workspaceId);
        WorkspaceHostingBinding binding = workspaces.findHostingBinding(workspaceId)
                .orElseThrow(() -> missing("This watched repository has no hosting account binding"));
        HostingPullRequestSnapshot snapshot = hosting.cachedPullRequest(workspaceId, number)
                .filter(value -> value.accountId() == binding.accountId() && value.request().repositoryId() == binding.monitoredRepositoryId()
                        && value.credentialScope().equals(CONNECTED_ACCOUNT) && value.request().number() == number)
                .orElseThrow(() -> missing("Pull request detail is not cached for this hosting account"));
        PrRawDetail raw = snapshot.detail();
        Optional<String> head = Optional.ofNullable(raw.headSha()).filter(value -> value.matches("(?:[0-9a-fA-F]{40}|[0-9a-fA-F]{64})"));
        Optional<Long> id = rows.findByHostingRepository(binding.monitoredRepositoryId(), number).map(PullRequest::id);
        String scope = binding.accountId() + ":" + CONNECTED_ACCOUNT + ":" + binding.monitoredRepositoryId();
        Optional<CachedPrMetadata> metadata = id.flatMap(details::findMetadata)
                .filter(value -> value.credentialScope().filter(scope::equals).isPresent()
                        && head.isPresent() && head.equals(Optional.ofNullable(value.raw().headSha())));
        PrDetailFreshness freshness = metadata.isPresent() ? id.map(details::findFreshness).orElseGet(PrDetailFreshness::unknown) : PrDetailFreshness.unknown();
        List<PrCheckRunState> cachedChecks = metadata.isPresent()
                ? details.findCheckRuns(ImmutableSet.of(id.orElseThrow())).getOrDefault(id.orElseThrow(), ImmutableList.of()) : ImmutableList.of();
        List<Check> checks = new ArrayList<>();
        List<String> reviewers = raw.requestedReviewers().stream().filter(CompanionReadBounds::identity).limit(200).collect(toImmutableList());
        String title = text(Optional.ofNullable(raw.title()).orElse(snapshot.pullRequest().title()), 2000);
        String body = text(Optional.ofNullable(raw.body()).orElse(""), 16 * 1024);
        boolean shortened = !title.equals(raw.title()) || !body.equals(Optional.ofNullable(raw.body()).orElse("")) || reviewers.size() != raw.requestedReviewers().size();
        boolean reviewersComplete = raw.requestedReviewerCount() >= 0 && reviewers.size() == raw.requestedReviewerCount()
                && reviewers.size() == raw.requestedReviewers().size();
        boolean checksComplete = metadata.filter(value -> !value.unavailableSections().contains(StoredPrDetail.CHECKS)).isPresent()
                && freshness.checksAt().isPresent();
        long now = clock.millis();
        for (PrCheckRunState check : cachedChecks) {
            if (checks.size() == 100) {
                shortened = true;
                checksComplete = false;
                break;
            }
            Check value = new Check(Optional.ofNullable(check.remoteId()), text(check.name(), 1000),
                    Optional.ofNullable(check.status()).map(status -> text(status, 100)), Optional.ofNullable(check.conclusion()).map(status -> text(status, 100)),
                    epoch(check.startedAt()), epoch(check.completedAt()));
            shortened |= !value.name().equals(check.name()) || !value.status().equals(Optional.ofNullable(check.status()))
                    || !value.conclusion().equals(Optional.ofNullable(check.conclusion()));
            checks.add(value);
            if (!fits(mapper, projection(workspace, binding, snapshot, id, title, body, head, reviewers, reviewersComplete, metadata, freshness,
                    checks, checksComplete, false, now))) {
                checks.removeLast();
                shortened = true;
                checksComplete = false;
            }
        }
        PullRequestDetail result = projection(workspace, binding, snapshot, id, title, body, head, reviewers, reviewersComplete, metadata, freshness,
                checks, checksComplete, shortened, now);
        if (!fits(mapper, result)) {
            throw missing("Pull request metadata exceeds the companion display limit");
        }
        return result;
    }

    private static PullRequestDetail projection(Workspace workspace, WorkspaceHostingBinding binding, HostingPullRequestSnapshot snapshot, Optional<Long> id,
            String title, String body, Optional<String> head, List<String> reviewers, boolean reviewersComplete, Optional<CachedPrMetadata> metadata,
            PrDetailFreshness freshness, List<Check> checks, boolean checksComplete, boolean truncated, long now)
    {
        PrRawDetail raw = snapshot.detail();
        return new PullRequestDetail(1, now, workspace.id(), binding.accountId(), binding.monitoredRepositoryId(), workspace.provider().name(), workspace.server().host(),
                id, snapshot.request().number(), title, text(raw.author(), 256), text(Optional.ofNullable(raw.state()).orElse("unknown"), 32), raw.draft(), body,
                head, reviewers, reviewersComplete, metadata.flatMap(CachedPrMetadata::viewerCanWrite), snapshot.validatedAt().toEpochMilli(),
                freshness.metadataAt().map(Instant::toEpochMilli), freshness.checksAt().map(Instant::toEpochMilli), checks, checksComplete,
                snapshot.validatedAt().isBefore(Instant.ofEpochMilli(now).minusSeconds(60)), truncated);
    }

    private static Optional<Long> epoch(Instant value)
    {
        return Optional.ofNullable(value).map(Instant::toEpochMilli);
    }

    private static ResponseStatusException missing(String message)
    {
        return new ResponseStatusException(HttpStatus.CONFLICT, message);
    }
}
