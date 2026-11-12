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

import com.bytequay.app.companion.CompanionReadContract.Catalog;
import com.bytequay.app.companion.CompanionReadContract.Circle;
import com.bytequay.app.companion.CompanionReadContract.PullRequests;
import com.bytequay.app.team.TeamCircle;
import com.bytequay.app.team.TeamDirectory;
import com.bytequay.app.team.TeamMember;
import com.bytequay.app.team.TeamService;
import com.bytequay.app.workspace.WorkspaceHostingService;
import com.bytequay.app.workspace.WorkspacePullRequestPage;
import com.bytequay.app.workspace.WorkspacePullRequestRow;
import com.bytequay.core.domain.PrActivitySummary;
import com.bytequay.core.domain.PullRequest.Origin;
import com.bytequay.core.domain.Workspace;
import com.bytequay.core.hosting.HostingAccount;
import com.bytequay.core.hosting.WorkspaceHostingBinding;
import com.bytequay.core.store.HostingIdentityStore;
import com.bytequay.core.store.PrDetailStore;
import com.bytequay.core.store.WorkspaceStore;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static com.bytequay.app.companion.CompanionReadBounds.complete;
import static com.bytequay.app.companion.CompanionReadBounds.fits;
import static com.bytequay.app.companion.CompanionReadBounds.identity;
import static com.bytequay.app.companion.CompanionReadBounds.text;
import static com.bytequay.core.hosting.HostingPullRequestSnapshot.CONNECTED_ACCOUNT;
import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static java.util.Objects.requireNonNull;

/** Reads local workspace bindings and cached provider rows; no remote refresh or default-account repository lookup. */
@Service
public class CompanionCatalogService
{
    private static final int MAX_ROWS = 100;

    private final WorkspaceStore workspaces;
    private final WorkspaceHostingService hosting;
    private final HostingIdentityStore identities;
    private final TeamService teams;
    private final PrDetailStore details;
    private final ObjectMapper mapper;
    private final Clock clock;

    public CompanionCatalogService(WorkspaceStore workspaces, WorkspaceHostingService hosting, HostingIdentityStore identities, TeamService teams, PrDetailStore details,
            ObjectMapper mapper, Clock clock)
    {
        this.workspaces = requireNonNull(workspaces, "workspaces is null");
        this.hosting = requireNonNull(hosting, "hosting is null");
        this.identities = requireNonNull(identities, "identities is null");
        this.teams = requireNonNull(teams, "teams is null");
        this.details = requireNonNull(details, "details is null");
        this.mapper = requireNonNull(mapper, "mapper is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    public Catalog catalog()
    {
        long now = clock.millis();
        List<CompanionReadContract.Workspace> selected = new ArrayList<>();
        List<Circle> circles = new ArrayList<>();
        boolean truncated = false;
        for (Workspace workspace : workspaces.findAll()) {
            if (selected.size() == MAX_ROWS || !identity(workspace.id()) || !identity(workspace.server().host())
                    || !complete(workspace.monitoredRepository().fullName(), 1600)) {
                truncated = true;
                continue;
            }
            Optional<WorkspaceHostingBinding> binding = workspaces.findHostingBinding(workspace.id());
            String name = text(workspace.name(), 2000);
            truncated |= !name.equals(workspace.name());
            selected.add(new CompanionReadContract.Workspace(workspace.id(), name, workspace.monitoredRepository().fullName(), true,
                    binding.map(WorkspaceHostingBinding::accountId), binding.map(WorkspaceHostingBinding::monitoredRepositoryId),
                    workspace.provider().name(), workspace.server().host(), workspace.lastMetadataSyncAt().map(value -> value.toEpochMilli()),
                    binding.flatMap(value -> login(value.accountId()))));
            if (!fits(mapper, new Catalog(1, now, selected, circles, false))) {
                selected.removeLast();
                truncated = true;
            }
        }
        for (TeamDirectory directory : teams.cachedDirectories()) {
            for (TeamCircle circle : directory.circles()) {
                // A partial predicate could make an empty repository list mean all repositories. Omit the entire Circle instead.
                if (circles.size() == MAX_ROWS || !identity(circle.id()) || !identity(directory.server().host())
                        || circle.repositories().size() > 100 || circle.members().size() > 200
                        || circle.repositories().stream().anyMatch(value -> !complete(value, 1600))
                        || circle.members().stream().anyMatch(value -> !identity(value.login()))) {
                    truncated = true;
                    continue;
                }
                circles.add(new Circle(circle.id(), directory.accountId(), directory.server().provider().name(), directory.server().host(), circle.name(),
                        circle.repositories(), circle.members().stream().map(TeamMember::login).collect(toImmutableList()), login(directory.accountId())));
                if (!fits(mapper, new Catalog(1, now, selected, circles, false))) {
                    circles.removeLast();
                    truncated = true;
                }
            }
        }
        return new Catalog(1, now, selected, circles, truncated);
    }

    public PullRequests pullRequests(String workspaceId, int page, int pageSize)
    {
        checkArgument(identity(workspaceId), "Invalid workspace ID");
        checkArgument(page > 0 && pageSize > 0 && pageSize <= MAX_ROWS, "Invalid pull request page");
        Workspace workspace = watchedWorkspace(workspaceId);
        WorkspaceHostingBinding binding = workspaces.findHostingBinding(workspaceId)
                .orElseThrow(() -> new CompanionReadUnavailable(HttpStatus.CONFLICT, "This watched repository has no hosting account binding"));
        WorkspacePullRequestPage cached = hosting.cachedPullRequests(workspaceId, page, pageSize);
        String scope = binding.accountId() + ":" + CONNECTED_ACCOUNT + ":" + binding.monitoredRepositoryId();
        Set<Long> scopedRows = cached.items().stream().map(row -> row.pullRequest().id())
                .filter(id -> details.findCredentialScope(id).filter(scope::equals).isPresent()).collect(toImmutableSet());
        Map<Long, PrActivitySummary> activities = details.findLatestActivities(scopedRows);
        Optional<String> viewer = hosting.viewerLogin(workspaceId);
        List<CompanionReadContract.PullRequest> selected = new ArrayList<>();
        boolean truncated = false;
        long now = clock.millis();
        for (WorkspacePullRequestRow row : cached.items()) {
            var source = row.summary();
            boolean terminal = "closed".equalsIgnoreCase(source.state()) || "merged".equalsIgnoreCase(source.state());
            Instant endedAt = row.pullRequest().mergedAt() != null ? row.pullRequest().mergedAt() : row.pullRequest().closedAt();
            Optional<Long> expiresAt = terminal ? Optional.ofNullable(endedAt).map(value -> value.plus(Duration.ofDays(30)).toEpochMilli()) : Optional.empty();
            if (terminal && expiresAt.isEmpty()) {
                truncated = true;
                continue;
            }
            if (expiresAt.filter(value -> value <= now).isPresent()) {
                continue;
            }
            if (!identity(source.author()) || !complete(source.repo(), 1600) || source.requestedReviewers().size() > 200
                    || source.requestedReviewers().stream().anyMatch(value -> !identity(value))) {
                truncated = true;
                continue;
            }
            String title = text(source.title(), 2000);
            boolean shortened = !title.equals(source.title());
            truncated |= shortened;
            selected.add(new CompanionReadContract.PullRequest(row.pullRequest().id(), source.number(), source.repo(), title, source.author(), source.state(),
                    source.draft(), source.updatedAt().toEpochMilli(), expiresAt, source.origin().name(), source.requestedReviewers(),
                    source.origin() == Origin.REVIEW_REQUESTED ? reviewRequester(activities.get(row.pullRequest().id()), viewer) : Optional.empty(),
                    Optional.ofNullable(row.pullRequest().ciStatus()).map(Enum::name), Optional.empty(), shortened));
            if (!fits(mapper, page(workspace, binding, page, pageSize, selected, cached.hasNext(), false, now))) {
                selected.removeLast();
                truncated = true;
            }
        }
        return page(workspace, binding, page, pageSize, selected, cached.hasNext(), truncated, now);
    }

    private Optional<String> login(long accountId)
    {
        return identities.findAccount(accountId).map(HostingAccount::login).filter(CompanionReadBounds::identity);
    }

    private static Optional<String> reviewRequester(PrActivitySummary activity, Optional<String> viewer)
    {
        return Optional.ofNullable(activity).filter(value -> value.event().equals("review_requested")
                        && value.requestedReviewer().filter(recipient -> viewer.filter(recipient::equalsIgnoreCase).isPresent()).isPresent())
                .flatMap(PrActivitySummary::actor).filter(CompanionReadBounds::identity);
    }

    Workspace watchedWorkspace(String id)
    {
        if (!workspaces.isWatched(id)) {
            throw new CompanionReadUnavailable(HttpStatus.NOT_FOUND, "Watched repository was not found");
        }
        return workspaces.findById(id).filter(value -> identity(value.server().host()))
                .orElseThrow(() -> new CompanionReadUnavailable(HttpStatus.NOT_FOUND, "Watched repository was not found"));
    }

    private static PullRequests page(Workspace workspace, WorkspaceHostingBinding binding, int page, int pageSize,
            List<CompanionReadContract.PullRequest> selected, boolean hasNext, boolean truncated, long now)
    {
        return new PullRequests(1, now, workspace.id(), binding.accountId(), binding.monitoredRepositoryId(), workspace.provider().name(),
                workspace.server().host(), workspace.lastMetadataSyncAt().map(value -> value.toEpochMilli()), page, pageSize, selected, hasNext, truncated);
    }
}
