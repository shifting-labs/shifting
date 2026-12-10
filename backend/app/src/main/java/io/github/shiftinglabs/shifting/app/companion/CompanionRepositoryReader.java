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

import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTurnStore;
import io.github.shiftinglabs.shifting.app.companion.CompanionReadContract.FoundRepository;
import io.github.shiftinglabs.shifting.app.companion.CompanionReadContract.HostRepository;
import io.github.shiftinglabs.shifting.app.companion.CompanionReadContract.Repositories;
import io.github.shiftinglabs.shifting.app.companion.CompanionReadContract.RepositoryPreview;
import io.github.shiftinglabs.shifting.app.companion.CompanionReadContract.RepositorySearch;
import io.github.shiftinglabs.shifting.app.service.credentials.CredentialService;
import io.github.shiftinglabs.shifting.app.workspace.RepositorySearchResult;
import io.github.shiftinglabs.shifting.app.workspace.WatchRepositoryPreview;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceRepositoryService;
import io.github.shiftinglabs.shifting.core.domain.RepoRef;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import static com.google.common.base.Preconditions.checkArgument;
import static java.util.Objects.requireNonNull;

/**
 * The repositories a phone may add to this computer, found as the desktop's Add repository finds them and with the same sign-in, and the ones it has,
 * for a task host's page.
 */
@Component
public class CompanionRepositoryReader
{
    static final int LIMIT = 20;
    static final int MAX_ROWS = 100;
    static final long VISIBILITY_LIFETIME = 3_600_000;
    static final long UNKNOWN_LIFETIME = 300_000;

    private final WorkspaceRepositoryService repositories;
    private final CredentialService credentials;
    private final WorkspaceStore workspaces;
    private final AgentTaskStore tasks;
    private final AgentTurnStore turns;
    private final Clock clock;
    // ponytail: kept in memory, so a restart asks GitHub once per repository again; a column of its own if that costs too much.
    private final Map<Long, Seen> visibilities = new ConcurrentHashMap<>();

    public CompanionRepositoryReader(WorkspaceRepositoryService repositories, CredentialService credentials, WorkspaceStore workspaces, AgentTaskStore tasks,
            AgentTurnStore turns, Clock clock)
    {
        this.repositories = requireNonNull(repositories, "repositories is null");
        this.credentials = requireNonNull(credentials, "credentials is null");
        this.workspaces = requireNonNull(workspaces, "workspaces is null");
        this.tasks = requireNonNull(tasks, "tasks is null");
        this.turns = requireNonNull(turns, "turns is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    public RepositorySearch search(String search)
    {
        checkArgument(search.length() <= 200 && search.codePoints().noneMatch(Character::isISOControl), "Invalid repository search");
        String login = login();
        List<RepositorySearchResult> found = repositories.searchRepositories(search, LIMIT + 1);
        List<FoundRepository> rows = found.stream().limit(LIMIT)
                .map(result -> new FoundRepository(result.id(), result.fullName(), result.repository().owner(), result.description(), result.visibility(),
                        result.repository().owner().equalsIgnoreCase(login), result.existingWorkspaceId(), result.pushedAt().map(Instant::toEpochMilli)))
                .toList();
        return new RepositorySearch(1, clock.millis(), search, rows, found.size() > LIMIT);
    }

    /** Read again from GitHub when the person picks a repository, so what the sheet says is what adding it does. */
    public RepositoryPreview preview(long repositoryId)
    {
        checkArgument(repositoryId > 0, "Invalid repository");
        String login = login();
        WatchRepositoryPreview preview = repositories.previewWatch(repositoryId, Optional.empty());
        RepoRef selected = preview.selectedRepository();
        Optional<String> fork = preview.topology() == Workspace.Topology.FORK ? Optional.of(preview.pushRepository().fullName()) : Optional.empty();
        return new RepositoryPreview(1, clock.millis(), repositoryId, selected.fullName(), selected.owner(), preview.visibility(), selected.owner().equalsIgnoreCase(login),
                fork, preview.forkRequired(), preview.existingWorkspaceId());
    }

    public Repositories repositories()
    {
        String login = login();
        List<HostRepository> rows = new ArrayList<>();
        boolean truncated = false;
        for (Workspace workspace : workspaces.findAll()) {
            if (!workspaces.isWatched(workspace.id())) {
                continue;
            }
            if (rows.size() == MAX_ROWS) {
                truncated = true;
                break;
            }
            List<AgentTask> owned = tasks.listByWorkspace(workspace.id());
            int running = (int) owned.stream().filter(task -> turns.findActive(task.id()).isPresent()).count();
            RepoRef repository = workspace.monitoredRepository();
            rows.add(new HostRepository(workspace.id(), repository.fullName(), repository.owner(), repository.owner().equalsIgnoreCase(login),
                    visibility(workspace.monitoredRepositoryId(), repository.fullName()), owned.size(), running));
        }
        return new Repositories(1, clock.millis(), rows, truncated);
    }

    private String login()
    {
        return credentials.resolveGitHubCredential().profile().login();
    }

    /** GitHub's word for a repository, asked at most hourly, and again within five minutes when GitHub couldn't be read. */
    private String visibility(long repositoryId, String fullName)
    {
        long now = clock.millis();
        Seen seen = visibilities.get(repositoryId);
        if (seen != null && now - seen.at() < (seen.visibility().equals("unknown") ? UNKNOWN_LIFETIME : VISIBILITY_LIFETIME)) {
            return seen.visibility();
        }
        String visibility;
        try {
            visibility = repositories.searchRepositories(fullName, 1).stream().filter(result -> result.id() == repositoryId).findFirst()
                    .map(RepositorySearchResult::visibility).orElse("unknown");
        }
        catch (RuntimeException unreadable) {
            visibility = "unknown";
        }
        visibilities.put(repositoryId, new Seen(visibility, now));
        return visibility;
    }

    private record Seen(String visibility, long at) {}
}
