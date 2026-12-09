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
package io.github.shiftinglabs.shifting.core.hosting;

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.core.domain.DiffCommit;
import io.github.shiftinglabs.shifting.core.domain.DiffFile;
import io.github.shiftinglabs.shifting.core.domain.DiffFileContent;
import io.github.shiftinglabs.shifting.core.domain.FetchedPullRequest;
import io.github.shiftinglabs.shifting.core.domain.MergedPullRequest;
import io.github.shiftinglabs.shifting.core.domain.PrCheckRunState;
import io.github.shiftinglabs.shifting.core.domain.PrDiffEtags;
import io.github.shiftinglabs.shifting.core.domain.PullRequestCheckLog;
import io.github.shiftinglabs.shifting.core.domain.PullRequestIdentity;
import io.github.shiftinglabs.shifting.core.domain.RepoRef;
import io.github.shiftinglabs.shifting.core.domain.StoredPrDetail;
import io.github.shiftinglabs.shifting.core.domain.StoredPrDiff;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Remote content normalized to the existing desktop review contracts. */
public interface PullRequestContentReader
{
    String headRef(int number);

    PullRequestIdentity identity(HostingTarget target, int number);

    /** The request's exact current description; an empty description is an empty string. */
    String description(HostingTarget target, int number);

    List<PullRequestIdentity> identitiesByHead(HostingTarget target, RepoRef sourceRepository, String branch);

    /** Fresh evidence that request {@code number} merged, read twice so a request that changed in between is refused. */
    MergedPullRequest merged(HostingTarget target, int number);

    /** Titles of at most {@code limit} requests merged into {@code baseBranch} since {@code since}, newest first. */
    List<String> recentMergedTitles(HostingTarget target, String baseBranch, Instant since, int limit);

    /**
     * One page of merged requests, newest update first, or else of open requests, newest first. Non-blank
     * {@code text} narrows them to a title word or a number; a number also finds requests that mention it.
     */
    List<FetchedPullRequest> search(HostingTarget target, boolean merged, String text, int page, int pageSize);

    /** Merged requests that contain commit {@code sha}; a list the provider cannot return in full fails rather than returning part of it. */
    List<PullRequestAssociation> mergedWithCommit(HostingTarget target, String sha);

    boolean viewerCanWrite(HostingTarget target);

    /** A provider signal that the viewer was asked to review, such as a team request the request's own reviewer list does not name. */
    default boolean reviewRequested(HostingTarget target, int number, String login)
    {
        return false;
    }

    default Optional<DiscussionProbe> probeDiscussion(HostingTarget target, int number, Map<String, String> etags)
    {
        return Optional.empty();
    }

    /** Reads the discussion again; a probe limits that to the sections it found changed and keeps the rest of {@code existing}. */
    StoredPrDetail discussion(HostingTarget target, int number, StoredPrDetail existing, Optional<DiscussionProbe> probe);

    Checks checks(HostingTarget target, int number, String headSha,
            List<PrCheckRunState> existing, Optional<String> checksEtag, Optional<String> statusesEtag);

    Diff diff(HostingTarget target, int number, Optional<String> baseSha, Optional<String> headSha,
            StoredPrDiff existing, PrDiffEtags etags);

    PullRequestCheckLog readCheckLog(HostingTarget target, int number, long jobId);

    /** Full diff coordinates identify the request revision; explicit ranges always compare the supplied endpoints directly. */
    DiffFileContent fileContent(HostingTarget target, int number, String path, String baseSha, String headSha, boolean fullDiff);

    record Checks(List<PrCheckRunState> checkRuns, Optional<String> checkRunsEtag, Optional<String> commitStatusesEtag, boolean complete)
    {
        public Checks
        {
            checkRuns = ImmutableList.copyOf(checkRuns);
        }
    }

    record Diff(List<DiffFile> files, List<DiffCommit> commits, PrDiffEtags etags)
    {
        public Diff
        {
            files = ImmutableList.copyOf(files);
            commits = ImmutableList.copyOf(commits);
        }
    }
}
