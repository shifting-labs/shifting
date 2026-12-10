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
import io.github.shiftinglabs.shifting.core.domain.RepoRef;
import io.github.shiftinglabs.shifting.core.domain.UserProfile;
import org.junit.jupiter.api.Test;
import org.mockito.MockMakers;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class TestCompanionRepositoryReader
{
    @Test
    void aSearchSaysWhichRepositoriesAreYoursAndWhichAreAlreadyHere()
    {
        WorkspaceRepositoryService repositories = mock(WorkspaceRepositoryService.class);
        CredentialService credentials = mock(CredentialService.class);
        UserProfile profile = mock(UserProfile.class, withSettings().mockMaker(MockMakers.INLINE));
        when(profile.login()).thenReturn("Owner");
        when(credentials.resolveGitHubCredential()).thenReturn(new CredentialService.GitHubCredential("token", profile));
        when(repositories.searchRepositories("site", CompanionRepositoryReader.LIMIT + 1)).thenReturn(IntStream.rangeClosed(1, CompanionRepositoryReader.LIMIT + 1)
                .mapToObj(id -> found(id, id == 2 ? "example-org" : "owner", id == 1 ? "public" : "private", id == 1 ? Optional.of("workspace-1") : Optional.empty()))
                .toList());
        CompanionRepositoryReader reader = new CompanionRepositoryReader(repositories, credentials, Clock.fixed(Instant.ofEpochMilli(5), ZoneOffset.UTC));

        RepositorySearch search = reader.search("site");

        assertThat(search.truncated()).isTrue();
        assertThat(search.repositories()).hasSize(CompanionRepositoryReader.LIMIT);
        assertThat(search.repositories().get(0)).isEqualTo(new FoundRepository(1, "owner/site-1", "owner", Optional.empty(), "public", true, Optional.of("workspace-1")));
        assertThat(search.repositories().get(1).yours()).isFalse();
        assertThat(search.generatedAt()).isEqualTo(5);
    }

    private static RepositorySearchResult found(long id, String owner, String visibility, Optional<String> workspace)
    {
        return new RepositorySearchResult(id, RepoRef.of(owner, "site-" + id), owner + "/site-" + id, Optional.empty(), visibility, false, "main",
                "https://github.com/" + owner + "/site-" + id + ".git", Optional.empty(), true, workspace);
    }
}
