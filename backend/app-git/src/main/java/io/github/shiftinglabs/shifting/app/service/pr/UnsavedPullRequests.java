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
import io.github.shiftinglabs.shifting.core.domain.PrDiffEtags;
import io.github.shiftinglabs.shifting.core.domain.PrRawDetail;
import io.github.shiftinglabs.shifting.core.domain.PullRequestDetail;
import io.github.shiftinglabs.shifting.core.domain.StoredPrDetail;
import io.github.shiftinglabs.shifting.core.domain.StoredPrDiff;
import io.github.shiftinglabs.shifting.core.hosting.HostingFailure;
import io.github.shiftinglabs.shifting.core.hosting.HostingIntegration;
import io.github.shiftinglabs.shifting.core.hosting.HostingRepository;
import io.github.shiftinglabs.shifting.core.hosting.HostingTarget;
import io.github.shiftinglabs.shifting.core.hosting.PullRequestContentReader;
import io.github.shiftinglabs.shifting.core.hosting.PullRequestListPage;
import io.github.shiftinglabs.shifting.core.hosting.PullRequestWriter;
import io.github.shiftinglabs.shifting.core.hosting.RemoteHostingRepository;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static io.github.shiftinglabs.shifting.app.service.credentials.CredentialService.GITHUB_SERVER;
import static io.github.shiftinglabs.shifting.core.hosting.HostingFailure.Kind.INVALID_RESPONSE;
import static java.util.Objects.requireNonNull;

/**
 * Pull requests of a GitHub.com repository nothing here watches, read from GitHub each time with this computer's own GitHub sign-in and
 * kept nowhere: no row, detail, diff or repository identity is saved. A task host answers a Mac's repositories this way.
 */
@Service
public class UnsavedPullRequests
{
    /** A local identity the repository never gets: nothing keyed by it is kept, and GitHub's readers don't use it. */
    private static final long UNSAVED = Long.MAX_VALUE;
    /** A repository a request names, as phone|GITHUB|github.com|owner/name: the form a phone names repositories no Mac of it lists. */
    private static final Pattern NAMED = Pattern.compile("phone\\|GITHUB\\|github\\.com\\|([A-Za-z0-9._-]+/[A-Za-z0-9._-]+)");

    private final CredentialService credentials;
    private final HostingIntegrations integrations;

    public UnsavedPullRequests(CredentialService credentials, HostingIntegrations integrations)
    {
        this.credentials = requireNonNull(credentials, "credentials is null");
        this.integrations = requireNonNull(integrations, "integrations is null");
    }

    /** The full name a request's workspace ID names, when it names a GitHub.com repository rather than one watched here. */
    public static Optional<String> named(String workspaceId)
    {
        Matcher named = NAMED.matcher(workspaceId);
        // As the phone names them: never a "." or ".." for the owner or the name.
        return named.matches() && Arrays.stream(named.group(1).split("/")).noneMatch(part -> part.equals(".") || part.equals(".."))
                ? Optional.of(named.group(1)) : Optional.empty();
    }

    /** The repository as this computer's GitHub sign-in sees it, with that sign-in's account; a repository it can't see fails as GitHub says. */
    public Repository repository(String fullName)
    {
        HostingReadSession session = credentials.captureHostingRead();
        RemoteHostingRepository remote = integrations.of(GITHUB_SERVER).repositories().findByPath(session.access(), fullName);
        HostingRepository repository = new HostingRepository(UNSAVED, session.access().instanceId().orElseThrow(), remote.remoteId(), remote.fullPath(),
                remote.webUrl(), remote.httpCloneUrl(), remote.sshCloneUrl(), remote.defaultBranch());
        return new Repository(session.accountId(), new HostingTarget(session.access(), repository));
    }

    /** One page, most recently updated first, open and ended alike. */
    public PullRequestListPage list(Repository repository, int page, int pageSize)
    {
        return integration(repository).pullRequests().list(repository.target(), false, page, pageSize);
    }

    /** A pull request's page as the desktop's detail has it: its description, reviewers, checks and conversation. */
    public PullRequestDetail detail(Repository repository, int number)
    {
        HostingTarget target = repository.target();
        HostingIntegration integration = integration(repository);
        PrRawDetail raw = current(repository, number);
        List<String> missing = ImmutableList.of(StoredPrDetail.REVIEWS, StoredPrDetail.TIMELINE, StoredPrDetail.COMMENTS, StoredPrDetail.COMMITS,
                StoredPrDetail.REVIEW_THREADS, StoredPrDetail.REACTIONS, StoredPrDetail.CHECKS);
        StoredPrDetail discussed = integration.contents().discussion(target, number, new StoredPrDetail(raw, ImmutableList.of(), ImmutableList.of(),
                ImmutableList.of(), missing, false), Optional.empty());
        List<String> unavailable = new ArrayList<>(discussed.unavailableSections());
        unavailable.remove(StoredPrDetail.CHECKS);
        PullRequestContentReader.Checks checks = raw.headSha() == null || raw.headSha().isBlank()
                ? new PullRequestContentReader.Checks(ImmutableList.of(), Optional.empty(), Optional.empty(), false)
                : integration.contents().checks(target, number, raw.headSha(), ImmutableList.of(), Optional.empty(), Optional.empty());
        if (!checks.complete()) {
            unavailable.add(StoredPrDetail.CHECKS);
        }
        boolean canWrite = integration.contents().viewerCanWrite(target);
        StoredPrDetail stored = new StoredPrDetail(raw, discussed.reviews(), discussed.timeline(), checks.checkRuns(), unavailable, canWrite);
        return PullRequestDetailMapper.toPullRequestDetail(number, target.repository().fullPath(), number, stored, canWrite, Optional.empty());
    }

    /** The changed files at the pull request's head now, with each file's diff when GitHub gives one; empty when the head is another. */
    public Optional<List<DiffFile>> files(Repository repository, int number, String expectedHead)
    {
        if (!expectedHead.equals(current(repository, number).headSha())) {
            return Optional.empty();
        }
        List<DiffFile> files = integration(repository).contents().diff(repository.target(), number, Optional.empty(), Optional.empty(),
                new StoredPrDiff(ImmutableList.of(), ImmutableList.of(), ImmutableMap.of(), Optional.empty(), Optional.empty(), Optional.empty()),
                PrDiffEtags.none()).files();
        // The head moved while the files were read: they may belong to either.
        return expectedHead.equals(current(repository, number).headSha()) ? Optional.of(files) : Optional.empty();
    }

    public boolean hasMergeQueue(Repository repository, String baseRef)
    {
        return writer(repository).hasMergeQueue(repository.target(), baseRef);
    }

    /** What GitHub has now: its head, state and base, read before a change that acts at the head a phone saw. */
    public PrRawDetail current(Repository repository, int number)
    {
        return integration(repository).pullRequests().fetch(repository.target(), number, Optional.empty()).detail()
                .orElseThrow(() -> new HostingFailure(INVALID_RESPONSE, "GitHub returned no pull request detail"));
    }

    /** Changes made through GitHub's own calls, which keep nothing here either. */
    public PullRequestWriter writer(Repository repository)
    {
        return integration(repository).writer();
    }

    private HostingIntegration integration(Repository repository)
    {
        return integrations.of(repository.target());
    }

    /**
     * A repository read through this computer's sign-in.
     *
     * @param accountId that sign-in's hosting account
     */
    public record Repository(long accountId, HostingTarget target)
    {
        public Repository
        {
            requireNonNull(target, "target is null");
        }

        /** GitHub's own number for the repository, which the phone's answers carry as its ID. */
        public long remoteId()
        {
            return Long.parseLong(target.repository().remoteId());
        }
    }
}
