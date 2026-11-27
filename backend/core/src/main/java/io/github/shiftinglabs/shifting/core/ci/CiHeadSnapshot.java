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
package io.github.shiftinglabs.shifting.core.ci;

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.core.domain.PullRequestRef;
import io.github.shiftinglabs.shifting.core.domain.RepoRef;

import java.util.List;
import java.util.Optional;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static io.github.shiftinglabs.shifting.core.ci.CiChecks.checkPullRequest;
import static io.github.shiftinglabs.shifting.core.ci.CiChecks.checkUrl;
import static io.github.shiftinglabs.shifting.core.ci.CiChecks.isPassingConclusion;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkSha;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkText;
import static java.util.Objects.requireNonNull;

/** A request's current head, target branch and latest CI attempts for that head. */
public record CiHeadSnapshot(
        PullRequestRef pullRequest,
        boolean open,
        String author,
        RepoRef headRepository,
        String headRef,
        String headSha,
        String baseRef,
        String baseSha,
        String url,
        List<CiRun> runs)
{
    public CiHeadSnapshot
    {
        checkPullRequest(pullRequest);
        checkText(author, "author", 100);
        requireNonNull(headRepository, "headRepository is null");
        checkText(headRepository.owner(), "head repository owner", 100);
        checkText(headRepository.repo(), "head repository name", 100);
        checkText(headRef, "headRef", 255);
        checkSha(headSha, "headSha");
        checkText(baseRef, "baseRef", 255);
        checkSha(baseSha, "baseSha");
        checkUrl(url, "url");
        runs = ImmutableList.copyOf(runs);
        checkArgument(runs.size() <= 1000, "runs exceeds 1000 values");
        checkArgument(runs.stream().allMatch(run -> run.headSha().equals(headSha)), "run belongs to another head");
    }

    public List<CiJob> jobs()
    {
        return runs.stream()
                .flatMap(run -> run.jobs().stream())
                .collect(toImmutableList());
    }

    public List<CiJob> actionableFailures()
    {
        return jobs().stream()
                .filter(CiJob::actionableFailure)
                .collect(toImmutableList());
    }

    public boolean pending()
    {
        return runs.stream().anyMatch(run -> !run.completed())
                || jobs().stream().anyMatch(CiJob::pending);
    }

    public boolean green()
    {
        // A successful run vouches for its own jobs, so a provider may leave them unread.
        return !runs.isEmpty()
                && runs.stream().allMatch(run -> run.completed() && isPassingConclusion(run.conclusion())
                        && (!run.jobs().isEmpty() || run.conclusion().equals(Optional.of("success"))))
                && jobs().stream().allMatch(CiJob::passing);
    }
}
