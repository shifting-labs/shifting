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
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubAutoMergeUnavailable;
import io.github.shiftinglabs.shifting.app.service.hosting.HostingIntegrations;
import io.github.shiftinglabs.shifting.core.ci.CiDeliveryChecks;
import io.github.shiftinglabs.shifting.core.domain.FetchedPullRequest;
import io.github.shiftinglabs.shifting.core.domain.MergeResult;
import io.github.shiftinglabs.shifting.core.domain.PullRequestDetail.CiStatus;
import io.github.shiftinglabs.shifting.core.domain.PullRequestIdentity;
import io.github.shiftinglabs.shifting.core.domain.PullRequestRef;
import io.github.shiftinglabs.shifting.core.hosting.HostingIntegration;
import io.github.shiftinglabs.shifting.core.hosting.PullRequestCardSummary;
import io.github.shiftinglabs.shifting.core.hosting.WriteAuthorization;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

import static com.google.common.base.Preconditions.checkState;
import static io.github.shiftinglabs.shifting.app.repository.github.GitHubRateLimitException.isRateLimit;
import static io.github.shiftinglabs.shifting.app.service.pr.ManualMergeQueue.State.SENDING;
import static io.github.shiftinglabs.shifting.app.service.pr.ManualMergeQueue.State.STOPPED;
import static io.github.shiftinglabs.shifting.app.service.pr.ManualMergeQueue.State.WAITING;
import static java.util.Objects.requireNonNull;

/** One click authorizes one head while this backend is running. Only the original route is kept, never its credentials. */
@Service
public class ManualMergeQueue
{
    public static final String WAITING_MESSAGE = "Waiting for checks. Keep Shifting running.";

    private final PullRequestService pulls;
    private final HostingIntegrations integrations;
    private final ConcurrentMap<Long, Entry> entries = new ConcurrentHashMap<>();

    public ManualMergeQueue(PullRequestService pulls, HostingIntegrations integrations)
    {
        this.pulls = requireNonNull(pulls, "pulls is null");
        this.integrations = requireNonNull(integrations, "integrations is null");
    }

    /** Returns the host's result, or empty when Shifting has taken over the wait. */
    public Optional<MergeResult> merge(PullRequestRoute route, String repo, int number, long id, String strategy, String headSha)
    {
        PullRequestRead read = pulls.prepareRead(route, repo, number);
        Entry attempt = new Entry(route, read.ref(), read.scope(), Optional.empty(), new Status(headSha, SENDING, "Sending to GitHub…"));
        entries.compute(id, (_, previous) -> {
            if (previous != null && previous.status().state() != STOPPED) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "A merge is already in progress for this pull request");
            }
            return attempt;
        });
        try {
            return Optional.of(pulls.mergePullRequest(read, id, strategy, headSha));
        }
        catch (GitHubAutoMergeUnavailable unavailable) {
            entries.put(id, new Entry(route, read.ref(), read.scope(), Optional.of(unavailable.baseRef()), new Status(headSha, WAITING, WAITING_MESSAGE)));
            return Optional.empty();
        }
        finally {
            entries.computeIfPresent(id, (_, current) -> current == attempt ? null : current);
        }
    }

    public Optional<Status> status(long id)
    {
        return Optional.ofNullable(entries.get(id)).map(Entry::status);
    }

    public void cancel(long id, String headSha)
    {
        entries.compute(id, (_, entry) -> {
            if (entry == null || !entry.status().headSha().equals(headSha) || entry.status().state() == SENDING) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "This merge can no longer be cancelled in Shifting. Refresh the pull request.");
            }
            return null;
        });
    }

    public void removeFromMergeQueue(PullRequestRoute route, String repo, int number, boolean autoMerge)
    {
        PullRequestRead read = pulls.prepareRead(route, repo, number);
        // Someone else can schedule the same pull request on GitHub while we wait. Removing it must also prevent a local resend.
        pulls.findStoredId(read).ifPresent(id -> entries.computeIfPresent(id, (_, entry) -> {
            if (entry.status().state() == SENDING) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "A merge is being sent. Refresh the pull request and try again.");
            }
            return null;
        }));
        pulls.removeFromMergeQueue(read, autoMerge);
    }

    @Scheduled(fixedDelayString = "PT30S", scheduler = "backgroundJobScheduler")
    void poll()
    {
        entries.forEach((id, entry) -> {
            if (entry.status().state() == WAITING) {
                check(id, entry);
            }
        });
    }

    private void check(long id, Entry entry)
    {
        try {
            PullRequestRead read = pulls.prepareRead(entry.route(), entry.ref().repoFullName(), entry.ref().number());
            if (!entry.scope().equals(read.scope()) || !entry.ref().equals(read.ref()) || !pulls.findStoredId(read).equals(Optional.of(id))) {
                stop(id, entry, "Merge stopped because the account or pull request changed.");
                return;
            }
            HostingIntegration host = integrations.of(read.target());
            // Check the head's live rollup first. Some required jobs only run once the PR joins the merge queue.
            PullRequestRef ref = entry.ref();
            List<PullRequestCardSummary> summaries = host.discovery().summaries(read.session().access(), ImmutableList.of(ref), ImmutableSet.of(ref), read.login());
            // Discovery omits the card if a read is dropped. A later poll can try again without sending a write.
            if (summaries.isEmpty() || !ready(id, entry, summaries.getFirst())) {
                return;
            }
            if (pulls.hasMergeQueue(read, entry.baseRef().orElseThrow())) {
                if (sameTarget(id, entry, host.contents().identity(read.target(), read.number()))) {
                    send(id, entry, read, "queue");
                }
                return;
            }
            CiDeliveryChecks checks = host.ci().deliveryChecks(read.target(), read.number());
            if (!sameTarget(id, entry, checks.pullRequest())) {
                return;
            }
            if (!checks.failures().isEmpty()) {
                stop(id, entry, "Merge stopped because checks failed.");
            }
            else if (checks.green()) {
                send(id, entry, read, "rebase");
            }
        }
        catch (RuntimeException failure) {
            if (!(failure instanceof ResourceAccessException) && !isRateLimit(failure)) {
                stop(id, entry, "Merge stopped because Shifting could not verify the pull request or its checks. Refresh and try again.");
            }
        }
    }

    private boolean ready(long id, Entry entry, PullRequestCardSummary summary)
    {
        FetchedPullRequest pull = summary.pullRequest();
        if (!entry.ref().repoFullName().equalsIgnoreCase(pull.repo()) || entry.ref().number() != pull.number() || !entry.status().headSha().equals(summary.headSha())) {
            stop(id, entry, "Merge stopped because the pull request or commit changed.");
        }
        else if (!"open".equalsIgnoreCase(pull.state()) || pull.draft()) {
            stop(id, entry, "Merge stopped because the pull request is closed or a draft.");
        }
        else if (summary.ciStatus() == CiStatus.FAILING) {
            stop(id, entry, "Merge stopped because checks failed.");
        }
        else if (Boolean.FALSE.equals(pull.mergeable()) || summary.reviewDecision().filter("CHANGES_REQUESTED"::equals).isPresent()) {
            stop(id, entry, "Merge stopped because of conflicts or requested changes.");
        }
        else {
            return summary.ciStatus() == CiStatus.PASSING && entries.get(id) == entry;
        }
        return false;
    }

    private boolean sameTarget(long id, Entry entry, PullRequestIdentity pull)
    {
        if (!entry.ref().equals(pull.pullRequest()) || !entry.status().headSha().equals(pull.headSha()) || !entry.baseRef().orElseThrow().equals(pull.baseBranch())
                || pull.state() != PullRequestIdentity.State.OPEN || pull.draft()) {
            stop(id, entry, "Merge stopped because the commit, target branch or pull request state changed.");
            return false;
        }
        return entries.get(id) == entry;
    }

    private void send(long id, Entry waiting, PullRequestRead read, String strategy)
    {
        Entry sending = waiting.withStatus(SENDING, "Sending to GitHub…");
        // Cancellation can win until the HTTP write. A queue-required response can authorize a second request for this same attempt.
        WriteAuthorization authorization = new WriteAuthorization(() -> entries.compute(id, (_, current) -> {
            checkState(current == waiting || current == sending, "Merge was cancelled");
            return sending;
        }));
        try {
            MergeResult result = pulls.mergePullRequest(read, id, strategy, waiting.status().headSha(), authorization);
            if (result.merged() || result.queued()) {
                entries.remove(id, sending);
            }
            else {
                stop(id, sending, "GitHub did not accept the merge. Refresh the pull request before trying again.");
            }
        }
        catch (RuntimeException failure) {
            stop(id, sending, "Shifting could not confirm the merge. Check GitHub before trying again.");
            stop(id, waiting, "Merge stopped before Shifting could send it to GitHub. Refresh and try again.");
        }
    }

    private void stop(long id, Entry entry, String message)
    {
        // A new click after cancellation can name the very same revision. Only end this particular request.
        entries.computeIfPresent(id, (_, current) -> current == entry ? entry.withStatus(STOPPED, message) : current);
    }

    private record Entry(PullRequestRoute route, PullRequestRef ref, String scope, Optional<String> baseRef, Status status)
    {
        Entry withStatus(State state, String message)
        {
            return new Entry(route, ref, scope, baseRef, new Status(status.headSha(), state, message));
        }
    }

    public record Status(String headSha, State state, String message) {}

    public enum State
    {
        WAITING,
        SENDING,
        STOPPED
    }
}
