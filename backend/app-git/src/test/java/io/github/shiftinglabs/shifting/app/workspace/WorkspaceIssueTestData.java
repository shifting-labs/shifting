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
package io.github.shiftinglabs.shifting.app.workspace;

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.app.service.hosting.HostingReadSession;
import io.github.shiftinglabs.shifting.core.domain.PrTimelineEvent;
import io.github.shiftinglabs.shifting.core.domain.RepoRef;
import io.github.shiftinglabs.shifting.core.domain.RepositoryIssue;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.domain.Workspace.Topology;
import io.github.shiftinglabs.shifting.core.hosting.HostingAccess;
import io.github.shiftinglabs.shifting.core.hosting.HostingInstance;
import io.github.shiftinglabs.shifting.core.hosting.HostingRepository;
import io.github.shiftinglabs.shifting.core.hosting.HostingServer;

import java.net.URI;
import java.time.Instant;
import java.util.Optional;

final class WorkspaceIssueTestData
{
    static final Instant NOW = Instant.parse("2026-08-21T00:00:00Z");

    private WorkspaceIssueTestData() {}

    static WorkspaceHostingRead route(Workspace workspace)
    {
        HostingServer server = workspace.server();
        HostingAccess access = new HostingAccess(new HostingInstance(1, server.provider(), server.webBaseUrl(), server.apiBaseUrl()), "token");
        String url = server.webBaseUrl() + "/" + workspace.monitoredRepository().fullName();
        HostingRepository repository = new HostingRepository(workspace.monitoredRepositoryId(), 1, Long.toString(workspace.monitoredRepositoryId()),
                workspace.monitoredRepository().fullName(), URI.create(url), URI.create(url + ".git"), Optional.empty(), Optional.of("main"));
        return new WorkspaceHostingRead(new HostingReadSession(1, "connected-account", access), repository, "alice");
    }

    static PrTimelineEvent event(long id, String type, Instant timestamp)
    {
        return new PrTimelineEvent(id, type, "alice", timestamp, null, Optional.empty());
    }

    static RepositoryIssue issue(long id)
    {
        return new RepositoryIssue(
                id, (int) id, "Issue " + id, "body", "alice", "avatar",
                "https://github.com/owner/project/issues/" + id,
                ImmutableList.of("bug"), ImmutableList.of("bob"), 1, NOW, NOW, Optional.empty());
    }

    static Workspace workspace(String id, long monitoredId, RepoRef monitored, Topology topology)
    {
        RepoRef selected = topology == Topology.DIRECT ? monitored : RepoRef.of(id, "project");
        return new Workspace(
                id,
                id,
                topology == Topology.DIRECT ? monitoredId : monitoredId + 1,
                selected,
                topology == Topology.FORK ? Optional.of(monitoredId) : Optional.empty(),
                topology == Topology.FORK ? Optional.of(monitored) : Optional.empty(),
                monitoredId,
                monitored,
                topology,
                "main",
                "https://github.com/" + selected.fullName() + ".git",
                topology == Topology.FORK ? Optional.of("main") : Optional.empty(),
                topology == Topology.FORK
                        ? Optional.of("https://github.com/" + monitored.fullName() + ".git")
                        : Optional.empty(),
                "/tmp/" + id,
                Optional.of(NOW),
                Optional.of(NOW),
                0,
                NOW,
                NOW,
                HostingServer.GITHUB_COM);
    }
}
