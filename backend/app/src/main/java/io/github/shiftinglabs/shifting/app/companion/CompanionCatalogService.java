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

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.shiftinglabs.shifting.app.companion.CompanionReadContract.Catalog;
import io.github.shiftinglabs.shifting.app.companion.CompanionReadContract.Circle;
import io.github.shiftinglabs.shifting.app.team.TeamCircle;
import io.github.shiftinglabs.shifting.app.team.TeamDirectory;
import io.github.shiftinglabs.shifting.app.team.TeamMember;
import io.github.shiftinglabs.shifting.app.team.TeamService;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.hosting.HostingAccount;
import io.github.shiftinglabs.shifting.core.hosting.WorkspaceHostingBinding;
import io.github.shiftinglabs.shifting.core.store.HostingIdentityStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static io.github.shiftinglabs.shifting.app.companion.CompanionReadBounds.complete;
import static io.github.shiftinglabs.shifting.app.companion.CompanionReadBounds.fits;
import static io.github.shiftinglabs.shifting.app.companion.CompanionReadBounds.identity;
import static io.github.shiftinglabs.shifting.app.companion.CompanionReadBounds.text;
import static java.util.Objects.requireNonNull;

/** Reads local workspace bindings and cached team directories; pull requests are read on the phone, not here. */
@Service
public class CompanionCatalogService
{
    private static final int MAX_ROWS = 100;

    private final WorkspaceStore workspaces;
    private final HostingIdentityStore identities;
    private final TeamService teams;
    private final ObjectMapper mapper;
    private final Clock clock;

    public CompanionCatalogService(WorkspaceStore workspaces, HostingIdentityStore identities, TeamService teams, ObjectMapper mapper, Clock clock)
    {
        this.workspaces = requireNonNull(workspaces, "workspaces is null");
        this.identities = requireNonNull(identities, "identities is null");
        this.teams = requireNonNull(teams, "teams is null");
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

    private Optional<String> login(long accountId)
    {
        return identities.findAccount(accountId).map(HostingAccount::login).filter(CompanionReadBounds::identity);
    }

    Workspace watchedWorkspace(String id)
    {
        if (!workspaces.isWatched(id)) {
            throw new CompanionReadUnavailable(HttpStatus.NOT_FOUND, "Watched repository was not found");
        }
        return workspaces.findById(id).filter(value -> identity(value.server().host()))
                .orElseThrow(() -> new CompanionReadUnavailable(HttpStatus.NOT_FOUND, "Watched repository was not found"));
    }
}
