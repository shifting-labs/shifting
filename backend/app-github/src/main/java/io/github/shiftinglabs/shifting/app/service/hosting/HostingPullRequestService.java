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
package io.github.shiftinglabs.shifting.app.service.hosting;

import io.github.shiftinglabs.shifting.core.domain.FetchedPullRequest;
import io.github.shiftinglabs.shifting.core.hosting.HostingCacheTarget;
import io.github.shiftinglabs.shifting.core.hosting.HostingFailure;
import io.github.shiftinglabs.shifting.core.hosting.HostingPullRequestSnapshot;
import io.github.shiftinglabs.shifting.core.hosting.PullRequestFetch;
import io.github.shiftinglabs.shifting.core.hosting.PullRequestListPage;
import io.github.shiftinglabs.shifting.core.store.HostingPullRequestStore;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static io.github.shiftinglabs.shifting.core.hosting.HostingFailure.Kind.AUTHENTICATION_REQUIRED;
import static io.github.shiftinglabs.shifting.core.hosting.HostingFailure.Kind.FORBIDDEN;
import static io.github.shiftinglabs.shifting.core.hosting.HostingFailure.Kind.INVALID_RESPONSE;
import static io.github.shiftinglabs.shifting.core.hosting.HostingFailure.Kind.MISSING_OR_INACCESSIBLE;
import static java.util.Objects.requireNonNull;

/** Keeps remote snapshots separate from retained request identity and local review state. */
@Service
public class HostingPullRequestService
{
    private final HostingConnectionService connections;
    private final HostingPullRequestStore snapshots;
    private final Clock clock;

    public HostingPullRequestService(HostingConnectionService connections, HostingPullRequestStore snapshots, Clock clock)
    {
        this.connections = requireNonNull(connections, "connections is null");
        this.snapshots = requireNonNull(snapshots, "snapshots is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    public Optional<HostingPullRequestSnapshot> cached(HostingReadSession session, long repositoryId, int number)
    {
        return snapshots.find(session.accountId(), repositoryId, number).filter(snapshot -> snapshot.credentialScope().equals(session.credentialScope()));
    }

    public Optional<HostingPullRequestSnapshot> cached(HostingCacheTarget target, int number)
    {
        return snapshots.find(target.accountId(), target.repositoryId(), number).filter(snapshot -> snapshot.credentialScope().equals(target.credentialScope()));
    }

    public PullRequestListPage refreshPage(HostingReadSession session, long repositoryId, boolean openOnly, int page, int pageSize)
    {
        PullRequestListPage fetched = connections.listPullRequests(session, repositoryId, openOnly, page, pageSize);
        String login = connections.account(session).login();
        PullRequestListPage result = new PullRequestListPage(fetched.items().stream().map(row -> row.withViewerOrigin(login)).collect(toImmutableList()), fetched.hasNext());
        snapshots.savePage(session.accountId(), repositoryId, session.credentialScope(), result.items());
        return result;
    }

    public Map<Long, Set<Long>> readingAccounts(Set<Long> prIds)
    {
        return snapshots.findReadingAccounts(prIds);
    }

    /** Stores summaries found outside a repository listing, such as account discovery, beside that repository's listed ones. */
    public void saveSummaries(HostingReadSession session, long repositoryId, List<FetchedPullRequest> pullRequests)
    {
        snapshots.savePage(session.accountId(), repositoryId, session.credentialScope(), pullRequests);
    }

    public PullRequestListPage cachedPage(HostingReadSession session, long repositoryId, int page, int pageSize)
    {
        return snapshots.findPage(session.accountId(), repositoryId, session.credentialScope(), page, pageSize);
    }

    public PullRequestListPage cachedPage(HostingCacheTarget target, int page, int pageSize)
    {
        return snapshots.findPage(target.accountId(), target.repositoryId(), target.credentialScope(), page, pageSize);
    }

    public void invalidateRepository(long repositoryId, int number)
    {
        snapshots.evictRepository(repositoryId, number);
    }

    public HostingPullRequestSnapshot refresh(HostingReadSession session, long repositoryId, int number, boolean force)
    {
        Optional<HostingPullRequestSnapshot> previous = cached(session, repositoryId, number);
        try {
            PullRequestFetch fetched = connections.readPullRequest(session, repositoryId, number,
                    previous.map(snapshot -> snapshot.pullRequest().repo()), force ? Optional.empty() : previous.flatMap(HostingPullRequestSnapshot::etag));
            if (fetched.pullRequest().isPresent() != fetched.detail().isPresent()) {
                throw new HostingFailure(INVALID_RESPONSE, "Hosting response contains incomplete request metadata");
            }
            if (fetched.pullRequest().isEmpty()) {
                HostingPullRequestSnapshot unchanged = previous.filter(snapshot -> snapshot.etag().isPresent())
                        .orElseThrow(() -> new HostingFailure(INVALID_RESPONSE, "Hosting response has no matching cached metadata"));
                fetched = new PullRequestFetch(Optional.of(unchanged.pullRequest()), fetched.etag().or(unchanged::etag), Optional.of(unchanged.detail()));
            }
            FetchedPullRequest summary = fetched.pullRequest().orElseThrow().withViewerOrigin(connections.account(session).login());
            if (summary.number() != number) {
                throw new HostingFailure(INVALID_RESPONSE, "Hosting response identifies another request");
            }
            return snapshots.save(session.accountId(), repositoryId, session.credentialScope(),
                    summary, fetched.detail().orElseThrow(), fetched.etag(), clock.instant());
        }
        catch (HostingFailure failure) {
            if (failure.kind() == AUTHENTICATION_REQUIRED || failure.kind() == FORBIDDEN || failure.kind() == MISSING_OR_INACCESSIBLE) {
                snapshots.evict(session.accountId(), repositoryId, number, session.credentialScope());
            }
            throw failure;
        }
    }
}
