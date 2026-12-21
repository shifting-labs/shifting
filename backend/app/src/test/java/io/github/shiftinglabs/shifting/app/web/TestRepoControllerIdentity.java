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
package io.github.shiftinglabs.shifting.app.web;

import io.github.shiftinglabs.shifting.app.repository.github.GitHubAccountClient;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubPullRequestReadClient;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubRepoClient;
import io.github.shiftinglabs.shifting.app.service.RepoService;
import io.github.shiftinglabs.shifting.app.service.credentials.CredentialService;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceRepositoryService;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup;

class TestRepoControllerIdentity
{
    @Test
    void readsTheAccountIdAndUsernameAsGitHubSpellsThem()
            throws Exception
    {
        GitHubAccountClient accounts = mock(GitHubAccountClient.class);
        CredentialService credentials = mock(CredentialService.class);
        when(credentials.resolveGitHubToken()).thenReturn("pat");
        when(accounts.fetchUserIdentity("pat", Optional.of("jane-example")))
                .thenReturn(new GitHubAccountClient.UserIdentity(1002, "Jane-Example", Optional.empty(), Optional.empty()));
        RepoController controller = new RepoController(
                new RepoService(mock(GitHubPullRequestReadClient.class), accounts, mock(GitHubRepoClient.class), credentials),
                mock(WorkspaceRepositoryService.class));

        standaloneSetup(controller).build().perform(get("/api/profile/jane-example/identity"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(1002))
                .andExpect(jsonPath("$.login").value("Jane-Example"));
    }
}
