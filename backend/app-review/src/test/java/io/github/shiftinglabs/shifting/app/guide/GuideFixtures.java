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
package io.github.shiftinglabs.shifting.app.guide;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.shifting.app.service.hosting.HostingReadSession;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestRead;
import io.github.shiftinglabs.shifting.core.domain.FetchedPullRequest;
import io.github.shiftinglabs.shifting.core.domain.PrRawDetail;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.domain.StoredPrDetail;
import io.github.shiftinglabs.shifting.core.hosting.HostingAccess;
import io.github.shiftinglabs.shifting.core.hosting.HostingInstance;
import io.github.shiftinglabs.shifting.core.hosting.HostingPullRequest;
import io.github.shiftinglabs.shifting.core.hosting.HostingPullRequestSnapshot;
import io.github.shiftinglabs.shifting.core.hosting.HostingRepository;

import java.net.URI;
import java.time.Instant;
import java.util.Optional;

import static io.github.shiftinglabs.shifting.core.hosting.HostingProvider.GITLAB;

final class GuideFixtures
{
    private static final String REPO = "owner/repo";
    private static final HostingInstance INSTANCE = new HostingInstance(7, GITLAB, URI.create("https://gitlab.example.test"), URI.create("https://gitlab.example.test/api/v4"));

    private GuideFixtures() {}

    static PullRequestRead route(long account)
    {
        return new PullRequestRead(new HostingReadSession(account, "token", new HostingAccess(INSTANCE, "token")),
                new HostingRepository(12, INSTANCE.id(), "21", REPO, URI.create("https://gitlab.example.test/owner/repo"),
                        URI.create("https://gitlab.example.test/owner/repo.git"), Optional.empty(), Optional.of("main")), 7, "me");
    }

    static StoredPrDetail stored(HostingPullRequestSnapshot snapshot)
    {
        return new StoredPrDetail(snapshot.detail(), ImmutableList.of(), ImmutableList.of(), ImmutableList.of(), ImmutableList.of(), false);
    }

    static HostingPullRequestSnapshot observed(String head, String base)
    {
        FetchedPullRequest summary = new FetchedPullRequest(10L, REPO, 7, "Limits", "author", "url", Instant.EPOCH, Instant.EPOCH, PullRequest.Origin.OTHER,
                ImmutableList.of(), ImmutableMap.of(), false, "open", null, null, ImmutableList.of(), null, null, "feature");
        PrRawDetail detail = new PrRawDetail("Limits", "url", "open", "author", "", Instant.EPOCH, Instant.EPOCH, null, "Raise the default", ImmutableList.of(), ImmutableMap.of(),
                ImmutableList.of(), null, false, null, null, 1, 1, 2, 0, ImmutableList.of(), head, "feature", "main", base);
        return new HostingPullRequestSnapshot(new HostingPullRequest(11, 12, 7), 9, "token", summary, detail, Optional.empty(), Instant.EPOCH);
    }
}
