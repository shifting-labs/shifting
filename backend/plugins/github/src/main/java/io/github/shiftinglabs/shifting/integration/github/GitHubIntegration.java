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
package io.github.shiftinglabs.shifting.integration.github;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.shiftinglabs.shifting.core.hosting.HostingCapabilities;
import io.github.shiftinglabs.shifting.core.hosting.HostingIntegration;
import io.github.shiftinglabs.shifting.core.hosting.HostingProvider;
import io.github.shiftinglabs.shifting.core.hosting.HostingTransport;
import io.github.shiftinglabs.shifting.core.hosting.IssueClient;
import io.github.shiftinglabs.shifting.core.hosting.PullRequestCi;
import io.github.shiftinglabs.shifting.core.hosting.PullRequestContentReader;
import io.github.shiftinglabs.shifting.core.hosting.PullRequestDiscovery;
import io.github.shiftinglabs.shifting.core.hosting.PullRequestWriter;
import io.github.shiftinglabs.shifting.core.hosting.RepositoryMetadataReader;
import io.github.shiftinglabs.shifting.core.hosting.TeamActivityReader;
import io.github.shiftinglabs.shifting.integration.github.impl.GitHubConnectionClient;
import io.github.shiftinglabs.shifting.integration.github.impl.GitHubPullRequestReader;

import java.util.Optional;

public final class GitHubIntegration
{
    private GitHubIntegration() {}

    /** Content, write, issue, discovery, CI and team adapters are supplied by the application, which still builds them on its existing GitHub clients. */
    public static HostingIntegration create(HostingTransport transport, ObjectMapper mapper, PullRequestContentReader contents, PullRequestWriter writer, IssueClient issues,
            RepositoryMetadataReader metadata, PullRequestDiscovery discovery, PullRequestCi ci, TeamActivityReader team)
    {
        GitHubConnectionClient connections = new GitHubConnectionClient(transport, mapper);
        return new HostingIntegration(HostingProvider.GITHUB, Optional.empty(), HostingCapabilities.ALL, connections, connections, new GitHubPullRequestReader(transport, mapper),
                contents, writer, issues, metadata,
                discovery, ci, team);
    }
}
