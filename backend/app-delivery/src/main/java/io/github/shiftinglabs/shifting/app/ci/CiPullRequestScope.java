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
package io.github.shiftinglabs.shifting.app.ci;

import io.github.shiftinglabs.shifting.app.workspace.WorkspaceRepositoryContext;
import io.github.shiftinglabs.shifting.core.ci.CiAutofixConflictException;
import io.github.shiftinglabs.shifting.core.ci.CiAutofixRun;
import io.github.shiftinglabs.shifting.core.ci.CiHeadSnapshot;
import io.github.shiftinglabs.shifting.core.domain.PullRequestIdentity;
import io.github.shiftinglabs.shifting.core.domain.PullRequestRef;

import static com.google.common.base.Preconditions.checkArgument;

/** Checks that a pull request, as read now, is still the one a CI Autofix run was started for. */
final class CiPullRequestScope
{
    private CiPullRequestScope() {}

    static boolean matchesPullRequestScope(CiAutofixRun run, CiHeadSnapshot snapshot)
    {
        return snapshot.pullRequest().equals(run.scope().pullRequest())
                && snapshot.headRepository().fullName().equalsIgnoreCase(run.scope().headRepository().fullName())
                && snapshot.author().equalsIgnoreCase(run.scope().author())
                && snapshot.headRef().equals(run.scope().headRef())
                && snapshot.baseRef().equals(run.scope().baseRef());
    }

    static void requireStartWorkspace(CiAutofixRun run, String workspaceId)
    {
        if (!run.scope().workspaceId().equals(workspaceId)) {
            throw new CiAutofixConflictException("CI Autofix idempotency key belongs to another workspace");
        }
    }

    static void requireExpectedPullRequest(CiHeadSnapshot snapshot, PullRequestIdentity expected)
    {
        checkArgument(snapshot.pullRequest().equals(expected.pullRequest())
                        && snapshot.pullRequest().repoFullName().equalsIgnoreCase(expected.baseRepository().fullName())
                        && snapshot.headRepository().fullName().equalsIgnoreCase(expected.headRepository().fullName())
                        && snapshot.headRef().equals(expected.headBranch()) && snapshot.headSha().equals(expected.headSha())
                        && snapshot.baseRef().equals(expected.baseBranch()) && snapshot.baseSha().equals(expected.baseSha()),
                "The published pull request changed before CI attachment");
    }

    static void requireExpectedPullRequest(CiAutofixRun run, PullRequestIdentity expected)
    {
        checkArgument(run.scope().pullRequest().equals(expected.pullRequest())
                        && run.scope().pullRequest().repoFullName().equalsIgnoreCase(expected.baseRepository().fullName())
                        && run.scope().headRepository().fullName().equalsIgnoreCase(expected.headRepository().fullName())
                        && run.scope().headRef().equals(expected.headBranch())
                        && run.scope().baseRef().equals(expected.baseBranch())
                        && run.taskStartCommit().equals(expected.headSha()),
                "CI Autofix start belongs to another published revision");
    }

    static void validatePullRequest(CiHeadSnapshot snapshot, PullRequestRef expectedPullRequest, String currentUser)
    {
        checkArgument(snapshot.pullRequest().equals(expectedPullRequest), "The hosting server returned another pull request");
        checkArgument(snapshot.open(), "Pull request is not open");
        checkArgument(snapshot.author().equalsIgnoreCase(currentUser), "CI Autofix is available only to the pull request author");
    }

    static void validateStartWorkspace(WorkspaceRepositoryContext workspace, CiHeadSnapshot snapshot)
    {
        PullRequestRef pullRequest = snapshot.pullRequest();
        checkArgument(workspace.monitoredRepository().owner().equalsIgnoreCase(pullRequest.owner())
                        && workspace.monitoredRepository().repo().equalsIgnoreCase(pullRequest.repo()),
                "Workspace repository does not match the pull request");
        checkArgument(snapshot.headRepository().fullName().equalsIgnoreCase(pullRequest.repoFullName())
                        || snapshot.headRepository().fullName().equalsIgnoreCase(workspace.selectedRepository().fullName()),
                "Pull request fork does not match the workspace's selected repository");
    }
}
