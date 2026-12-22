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
package io.github.shiftinglabs.shifting.core.store;

import io.github.shiftinglabs.shifting.core.domain.FetchedPullRequest;
import io.github.shiftinglabs.shifting.core.domain.PrActivitySummary;
import io.github.shiftinglabs.shifting.core.domain.PrRawDetail;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.domain.PullRequestDetail;
import io.github.shiftinglabs.shifting.core.domain.PullRequestPage;
import io.github.shiftinglabs.shifting.core.hosting.HostingCacheTarget;
import io.github.shiftinglabs.shifting.core.hosting.HostingPullRequest;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

public interface PullRequestStore
{
    PullRequestPage findPage(int page, int pageSize);

    PullRequestPage findWorkspacePage(HostingCacheTarget target, int page, int pageSize, String search);

    List<PullRequest> findAttentionCandidates();

    Optional<PullRequest> findById(long prId);

    Optional<PullRequest> findByHostingRepository(long repositoryId, int number);

    /** {@link #findByHostingRepository(long, int)} for many numbers in one read, keyed by number. */
    Map<Integer, PullRequest> findByHostingRepository(long repositoryId, Set<Integer> numbers);

    PullRequest saveHosted(long repositoryId, FetchedPullRequest pullRequest);

    Optional<HostingPullRequest> findHostingIdentity(long prId);

    /** {@link #findHostingIdentity} for many rows in one read, keyed by row id. */
    Map<Long, HostingPullRequest> findHostingIdentities(Set<Long> prIds);

    List<PullRequest> findByHostingHeadRef(long repositoryId, String headRef);

    List<PullRequest> findByHostingHeadRefs(long repositoryId, Set<String> headRefs);

    void setMonitored(long prId, boolean monitored);

    /** Shows or hides a request that account discovery found; a hidden one stays stored. */
    void setDashboardVisible(long accountId, long prId, boolean visible);

    Set<Long> findDashboardVisibleIds(long accountId);

    void clearUnclaimedDashboardVisibility();

    /** The requests account discovery currently shows, newest first. */
    List<PullRequest> findDashboardVisible();

    Map<Long, PrActivitySummary> findActivities(Set<Long> prIds);

    Optional<Instant> findDiscussionActivityAt(long prId);

    void observeActivity(long prId, Optional<PrActivitySummary> activity, Instant discussionActivityAt);

    /** When each pull request last had activity that ends an acknowledgment in Needs attention; absent until a refresh finds some. */
    Map<Long, Instant> findAttentionActivities(Set<Long> prIds);

    /** When each pull request's checks came to their stored result, as this app saw it; absent until the app sees them change. */
    Map<Long, Instant> findCiStatusTimes(Set<Long> prIds);

    /** Shows the checks as running once the host took a rerun of them, until the next read says what they show. */
    void markChecksRunning(long prId);

    /** The latest discussion activity recorded for each of {@code prIds}; a pull request without one is absent. */
    Map<Long, Instant> findDiscussionActivities(Set<Long> prIds);

    /** Keeps the later of the stored and the observed attention activity. */
    void observeAttentionActivity(long prId, Instant at);

    /** Every stored pull request merged at or after {@code from} and before {@code to}, oldest merge first. */
    List<PullRequest> findMergedBetween(Instant from, Instant to);

    /** When failed checks were fixed while the request was open, oldest first: each pass after a failure the app saw. */
    List<Instant> findCheckRepairs(long prId);

    /** One repository's merged rows, newest merge first; a non-blank search matches the title or a #number. */
    List<PullRequest> findMergedRepositoryPullRequests(long hostingRepositoryId, String search, int limit);

    /** The request at a repository path; when servers share the path, the most recently updated one. */
    Optional<Long> findIdByRepoAndNumber(String repo, int number);

    /** Every stored pull request whose head is the given branch of the repository, newest number first. */
    List<PullRequest> findByHeadRef(String repo, String headRef);

    void updateDetails(long prId, PrRawDetail detail);

    void updateTitle(long prId, String title);

    /** An empty {@code ciStatus} keeps the stored one: only card summaries, which read GitHub's combined status, set it. */
    void updateEnrichment(
            long prId,
            Instant sourceUpdatedAt,
            Optional<PullRequestDetail.CiStatus> ciStatus,
            int additions,
            int deletions,
            int commentCount,
            Boolean mergeable,
            String mergeableState,
            Instant headPushedAt,
            String headRef,
            List<String> requestedReviewers,
            PullRequest.Origin origin,
            Optional<Instant> reviewRequestedAt,
            Optional<String> reviewDecision,
            Map<String, String> activityFingerprints);
}
