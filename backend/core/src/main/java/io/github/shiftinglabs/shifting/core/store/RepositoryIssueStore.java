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

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.core.domain.IssueFilter;
import io.github.shiftinglabs.shifting.core.domain.OpenIssuePage;
import io.github.shiftinglabs.shifting.core.domain.RepoRef;
import io.github.shiftinglabs.shifting.core.domain.RepositoryIssue;
import io.github.shiftinglabs.shifting.core.domain.RepositoryIssuePage;
import io.github.shiftinglabs.shifting.core.domain.Workspace;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

public interface RepositoryIssueStore
{
    /** One page of the repository's stored open issues that match the filter, the most recently updated first. */
    RepositoryIssuePage findPage(long repositoryId, RepoRef repository, IssueFilter filter, int page, int pageSize);

    /** One page of these repositories' stored open issues that match the filter, together, the most recently updated first. */
    OpenIssuePage findPageAcross(Set<Long> repositoryIds, IssueFilter filter, int page, int pageSize);

    Optional<RepositoryIssue> find(long repositoryId, int issueNumber);

    Optional<RepositoryIssue> findByRemoteId(long repositoryId, long issueId);

    /** The numbers of the stored open issues this login opened, by repository, whatever the letter case of the login. */
    Map<Long, Set<Integer>> findNumbersOpenedBy(String login);

    default Optional<RepositoryIssue> find(WorkspaceStore workspaces, Workspace workspace, int number)
    {
        return workspaces.findHostingRepositoryId(workspace.id()).flatMap(id -> find(id, number));
    }

    default RepositoryIssuePage findPage(WorkspaceStore workspaces, Workspace workspace, int page, int pageSize)
    {
        return workspaces.findHostingRepositoryId(workspace.id()).map(id -> findPage(id, workspace.monitoredRepository(), IssueFilter.NONE, page, pageSize))
                .orElseGet(() -> new RepositoryIssuePage(workspace.monitoredRepositoryId(), workspace.monitoredRepository(),
                        ImmutableList.of(), page, pageSize, 0, false, Optional.empty()));
    }

    /** Stores fetched open issues; a row that already holds the same issue is not written again. */
    void saveSyncPage(long repositoryId, List<RepositoryIssue> issues);

    /** Ends a full sync: removes the repository's stored issues a full sync did not see open, and records when it ran. */
    void completeSync(long repositoryId, Set<Long> openIssueIds, Instant syncedAt);

    void updateMetadata(long repositoryId, int issueNumber, List<String> assignees, List<String> labels, Instant updatedAt);

    void updateContent(long repositoryId, int issueNumber, String title, String body, Instant updatedAt);

    void updateActivity(long repositoryId, int issueNumber, int commentCount, Instant updatedAt);

    void delete(long repositoryId, int issueNumber);
}
