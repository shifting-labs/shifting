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
package io.github.shiftinglabs.shifting.app.service.pr;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.shifting.app.service.credentials.CredentialService;
import io.github.shiftinglabs.shifting.app.service.hosting.HostingIntegrations;
import io.github.shiftinglabs.shifting.app.service.hosting.HostingReadSession;
import io.github.shiftinglabs.shifting.core.domain.DiffFile;
import io.github.shiftinglabs.shifting.core.domain.PrCheckRunState;
import io.github.shiftinglabs.shifting.core.domain.PrDiffEtags;
import io.github.shiftinglabs.shifting.core.domain.PrRawDetail;
import io.github.shiftinglabs.shifting.core.domain.PrTimelineEvent;
import io.github.shiftinglabs.shifting.core.domain.PrTimelinePayload;
import io.github.shiftinglabs.shifting.core.domain.PullRequestDetail;
import io.github.shiftinglabs.shifting.core.domain.StoredPrDetail;
import io.github.shiftinglabs.shifting.core.hosting.HostingAccess;
import io.github.shiftinglabs.shifting.core.hosting.HostingCapabilities;
import io.github.shiftinglabs.shifting.core.hosting.HostingInstance;
import io.github.shiftinglabs.shifting.core.hosting.HostingIntegration;
import io.github.shiftinglabs.shifting.core.hosting.HostingRepositories;
import io.github.shiftinglabs.shifting.core.hosting.HostingTarget;
import io.github.shiftinglabs.shifting.core.hosting.PullRequestContentReader;
import io.github.shiftinglabs.shifting.core.hosting.PullRequestFetch;
import io.github.shiftinglabs.shifting.core.hosting.PullRequestReader;
import io.github.shiftinglabs.shifting.core.hosting.PullRequestWriter;
import io.github.shiftinglabs.shifting.core.hosting.RemoteHostingRepository;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.time.Instant;
import java.util.Optional;

import static io.github.shiftinglabs.shifting.app.service.credentials.CredentialService.GITHUB_SERVER;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TestUnsavedPullRequests
{
    private static final Instant NOW = Instant.ofEpochSecond(1_800_000_000);
    private static final String HEAD = "a".repeat(40);

    private final CredentialService credentials = mock(CredentialService.class);
    private final HostingIntegrations integrations = mock(HostingIntegrations.class);
    private final HostingRepositories repositories = mock(HostingRepositories.class);
    private final PullRequestReader reader = mock(PullRequestReader.class);
    private final PullRequestContentReader contents = mock(PullRequestContentReader.class);
    private final PullRequestWriter writer = mock(PullRequestWriter.class);
    // Only a sign-in and GitHub's readers: there is nowhere for it to save what it reads.
    private final UnsavedPullRequests unsaved = new UnsavedPullRequests(credentials, integrations);

    @Test
    void readsARepositoryByNameThroughThisComputersSignIn()
    {
        HostingAccess bound = new HostingAccess(new HostingInstance(7, GITHUB_SERVER.provider(), GITHUB_SERVER.webBaseUrl(), GITHUB_SERVER.apiBaseUrl()), "host-token");
        when(credentials.captureHostingRead()).thenReturn(new HostingReadSession(5, "hosting-account", bound));
        HostingIntegration integration = new HostingIntegration(GITHUB_SERVER.provider(), Optional.empty(), HostingCapabilities.ALL, mock(), repositories, reader, contents, writer,
                mock(), mock(), mock(), mock(), mock());
        when(integrations.of(GITHUB_SERVER)).thenReturn(integration);
        when(integrations.of(any(HostingTarget.class))).thenReturn(integration);
        when(repositories.findByPath(bound, "example/app")).thenReturn(new RemoteHostingRepository("4242", "example/app", URI.create("https://github.com/example/app"),
                URI.create("https://github.com/example/app.git"), Optional.empty(), Optional.of("main")));

        assertThat(UnsavedPullRequests.named("phone|GITHUB|github.com|example/app")).contains("example/app");
        assertThat(UnsavedPullRequests.named("phone|GITHUB|github.com|../app")).isEmpty();
        assertThat(UnsavedPullRequests.named("phone|GITLAB|gitlab.com|group/app")).isEmpty();
        assertThat(UnsavedPullRequests.named("workspace-1")).isEmpty();
        UnsavedPullRequests.Repository repository = unsaved.repository("example/app");
        assertThat(repository.accountId()).isEqualTo(5);
        assertThat(repository.remoteId()).isEqualTo(4242);

        PrRawDetail raw = new PrRawDetail("Change", "https://github.com/example/app/pull/41", "open", "alice", "", NOW, NOW, null, "Body", ImmutableList.of(),
                ImmutableMap.of(), ImmutableList.of(), null, false, null, null, 1, 1, 1, 1, ImmutableList.of("bob"), HEAD, "feature", "main", "b".repeat(40));
        when(reader.fetch(repository.target(), 41, Optional.empty())).thenReturn(new PullRequestFetch(Optional.empty(), Optional.empty(), Optional.of(raw)));
        PrTimelineEvent comment = new PrTimelineEvent(300L, "commented", "bob", NOW, "Looks fine", PrTimelinePayload.empty(), Optional.empty());
        when(contents.discussion(eq(repository.target()), eq(41), any(StoredPrDetail.class), eq(Optional.empty())))
                .thenReturn(new StoredPrDetail(raw, ImmutableList.of(), ImmutableList.of(comment), ImmutableList.of(), ImmutableList.of(), false));
        when(contents.checks(repository.target(), 41, HEAD, ImmutableList.of(), Optional.empty(), Optional.empty())).thenReturn(new PullRequestContentReader.Checks(
                ImmutableList.of(new PrCheckRunState(77L, "build", "completed", "success", null, null, NOW, NOW)), Optional.empty(), Optional.empty(), true));
        when(contents.viewerCanWrite(repository.target())).thenReturn(true);

        PullRequestDetail detail = unsaved.detail(repository, 41);
        assertThat(detail.recentActivity()).extracting(PullRequestDetail.ActivityItem::body).containsExactly("Looks fine");
        assertThat(detail.checkRuns()).extracting(PullRequestDetail.CheckRun::name).containsExactly("build");
        assertThat(detail.viewerCanWrite()).isTrue();
        assertThat(detail.unavailableSections()).doesNotContain(StoredPrDetail.CHECKS);

        when(contents.diff(eq(repository.target()), eq(41), eq(Optional.empty()), eq(Optional.empty()), any(), eq(PrDiffEtags.none())))
                .thenReturn(new PullRequestContentReader.Diff(ImmutableList.of(new DiffFile("src/app.ts", "modified", 1, 1, "@@ -1 +1 @@")), ImmutableList.of(),
                        PrDiffEtags.none()));
        assertThat(unsaved.files(repository, 41, HEAD)).hasValueSatisfying(files -> assertThat(files).hasSize(1));
        // At another head than the phone shows, it says so rather than give files of either.
        assertThat(unsaved.files(repository, 41, "c".repeat(40))).isEmpty();
        when(writer.hasMergeQueue(repository.target(), "main")).thenReturn(true);
        assertThat(unsaved.hasMergeQueue(repository, "main")).isTrue();
    }
}
