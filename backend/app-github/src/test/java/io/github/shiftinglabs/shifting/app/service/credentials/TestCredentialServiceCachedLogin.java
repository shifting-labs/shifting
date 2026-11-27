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
package io.github.shiftinglabs.shifting.app.service.credentials;

import io.github.shiftinglabs.shifting.app.repository.github.GitHubAccountClient;
import io.github.shiftinglabs.shifting.app.service.InMemoryAppSettingsStore;
import io.github.shiftinglabs.shifting.app.service.github.GhCliService;
import io.github.shiftinglabs.shifting.app.service.hosting.HostingConnectionService;
import io.github.shiftinglabs.shifting.app.service.hosting.HostingReadSession;
import io.github.shiftinglabs.shifting.core.domain.UserProfile;
import io.github.shiftinglabs.shifting.core.hosting.HostingAccess;
import io.github.shiftinglabs.shifting.core.hosting.HostingCredential.Source;
import io.github.shiftinglabs.shifting.core.hosting.HostingInstance;
import io.github.shiftinglabs.shifting.core.hosting.HostingProvider;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TestCredentialServiceCachedLogin
{
    @Test
    void readsTheCachedLoginWhileAReplacementProfileIsStillLoading()
            throws Exception
    {
        InMemoryAppSettingsStore settings = new InMemoryAppSettingsStore();
        settings.put(CredentialService.GITHUB_ACCOUNT_SETTING, "7");
        HostingConnectionService hosting = mock(HostingConnectionService.class);
        HostingInstance github = new HostingInstance(1, HostingProvider.GITHUB, URI.create("https://github.com"), URI.create("https://api.github.com"));
        when(hosting.credentialSource(7)).thenReturn(Optional.of(Source.TOKEN));
        when(hosting.readSession(7)).thenReturn(new HostingReadSession(7, "hosting-account", new HostingAccess(github, "token")),
                new HostingReadSession(7, "hosting-account", new HostingAccess(github, "rotated")));
        GitHubAccountClient accounts = mock(GitHubAccountClient.class);
        when(accounts.fetchUserProfile("token")).thenReturn(profile("octocat"));
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        when(accounts.fetchUserProfile("rotated")).thenAnswer(invocation -> {
            entered.countDown();
            assertThat(release.await(5, TimeUnit.SECONDS)).isTrue();
            return profile("hubot");
        });
        CredentialService service = new CredentialService(settings, mock(GhCliService.class), accounts, hosting, mock(WorkspaceStore.class));
        assertThat(service.cachedLogin()).isEmpty();
        assertThat(service.cachedCredential()).isEmpty();
        service.resolveGitHubCredential();

        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var refreshing = executor.submit(service::resolveGitHubCredential);
            try {
                assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
                assertThat(executor.submit(service::cachedLogin).get(1, TimeUnit.SECONDS)).contains("octocat");
                CredentialService.GitHubCredential cached = executor.submit(service::cachedCredential).get(1, TimeUnit.SECONDS).orElseThrow();
                assertThat(cached.token()).isEqualTo("token");
                assertThat(cached.profile().login()).isEqualTo("octocat");
            }
            finally {
                release.countDown();
            }
            assertThat(refreshing.get(5, TimeUnit.SECONDS).profile().login()).isEqualTo("hubot");
        }
        assertThat(service.cachedLogin()).contains("hubot");
        assertThat(service.cachedCredential().orElseThrow().token()).isEqualTo("rotated");
        service.deleteGitHubToken();
        assertThat(service.cachedLogin()).isEmpty();
        assertThat(service.cachedCredential()).isEmpty();
    }

    private static UserProfile profile(String login)
    {
        return new UserProfile(login, login, "", "", 0, 0, 0, "", "", "", "");
    }
}
