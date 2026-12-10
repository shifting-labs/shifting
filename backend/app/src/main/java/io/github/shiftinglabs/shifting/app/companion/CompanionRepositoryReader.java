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

import io.github.shiftinglabs.shifting.app.companion.CompanionReadContract.FoundRepository;
import io.github.shiftinglabs.shifting.app.companion.CompanionReadContract.RepositorySearch;
import io.github.shiftinglabs.shifting.app.service.credentials.CredentialService;
import io.github.shiftinglabs.shifting.app.workspace.RepositorySearchResult;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceRepositoryService;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.util.List;

import static com.google.common.base.Preconditions.checkArgument;
import static java.util.Objects.requireNonNull;

/** GitHub repositories a phone may add to this computer, found as the desktop's Add repository finds them, with the same sign-in. */
@Component
public class CompanionRepositoryReader
{
    static final int LIMIT = 20;

    private final WorkspaceRepositoryService repositories;
    private final CredentialService credentials;
    private final Clock clock;

    public CompanionRepositoryReader(WorkspaceRepositoryService repositories, CredentialService credentials, Clock clock)
    {
        this.repositories = requireNonNull(repositories, "repositories is null");
        this.credentials = requireNonNull(credentials, "credentials is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    public RepositorySearch search(String search)
    {
        checkArgument(search.length() <= 200 && search.codePoints().noneMatch(Character::isISOControl), "Invalid repository search");
        String login = credentials.resolveGitHubCredential().profile().login();
        List<RepositorySearchResult> found = repositories.searchRepositories(search, LIMIT + 1);
        List<FoundRepository> rows = found.stream().limit(LIMIT)
                .map(result -> new FoundRepository(result.id(), result.fullName(), result.repository().owner(), result.description(), result.visibility(),
                        result.repository().owner().equalsIgnoreCase(login), result.existingWorkspaceId()))
                .toList();
        return new RepositorySearch(1, clock.millis(), search, rows, found.size() > LIMIT);
    }
}
