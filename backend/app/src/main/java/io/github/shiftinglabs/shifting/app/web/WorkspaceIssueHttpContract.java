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
package io.github.shiftinglabs.shifting.app.web;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import io.github.shiftinglabs.shifting.app.agent.IssueDevelopmentService;
import io.github.shiftinglabs.shifting.app.workitem.WatchedIssuePage;
import io.github.shiftinglabs.shifting.core.domain.RepoRef;
import io.github.shiftinglabs.shifting.core.domain.RepositoryIssue;
import io.github.shiftinglabs.shifting.core.domain.RepositoryIssuePage;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableMap.toImmutableMap;
import static java.util.stream.Collectors.groupingBy;
import static java.util.stream.Collectors.mapping;

/** Adds local development state without putting it into the replaceable issue cache. */
final class WorkspaceIssueHttpContract
{
    private WorkspaceIssueHttpContract() {}

    static Issue issue(String workspaceId, RepositoryIssue issue, IssueDevelopmentService development)
    {
        return issue(issue, development.metadata(workspaceId, issue.id()));
    }

    static Page page(String workspaceId, RepositoryIssuePage page, IssueDevelopmentService development)
    {
        Map<Long, IssueDevelopmentService.Metadata> metadata = development.metadata(workspaceId, page.issues().stream().map(RepositoryIssue::id).collect(toImmutableList()));
        return new Page(page.repositoryId(), page.repository(), page.issues().stream().map(issue -> issue(issue, metadata.get(issue.id()))).collect(toImmutableList()),
                page.page(), page.pageSize(), page.totalIssues(), page.hasMore(), page.syncedAt());
    }

    /** A page whose issues leave out their text, about 90% of the bytes; a reader fetches one issue for its text. */
    static Page pageWithoutBodies(String workspaceId, RepositoryIssuePage page, IssueDevelopmentService development)
    {
        List<RepositoryIssue> issues = page.issues().stream()
                .map(issue -> new RepositoryIssue(issue.id(), issue.number(), issue.title(), "", issue.author(), issue.authorAvatarUrl(), issue.htmlUrl(), issue.labels(),
                        issue.assignees(), issue.commentCount(), issue.createdAt(), issue.updatedAt(), issue.status()))
                .collect(toImmutableList());
        return page(workspaceId, new RepositoryIssuePage(page.repositoryId(), page.repository(), issues, page.page(), page.pageSize(), page.totalIssues(), page.hasMore(),
                page.syncedAt()), development);
    }

    /** Every watched repository's page, each issue with the workspace and repository it belongs to. */
    static WatchedPage watched(WatchedIssuePage page, IssueDevelopmentService development)
    {
        Map<String, Map<Long, IssueDevelopmentService.Metadata>> metadata = page.issues().stream()
                .collect(groupingBy(row -> row.workspace().id(), mapping(row -> row.issue().id(), toImmutableList())))
                .entrySet().stream().collect(toImmutableMap(Map.Entry::getKey, entry -> development.metadata(entry.getKey(), entry.getValue())));
        return new WatchedPage(page.issues().stream()
                .map(row -> new WatchedIssue(issue(row.issue(), metadata.get(row.workspace().id()).get(row.issue().id())), row.workspace().id(),
                        row.workspace().monitoredRepository().fullName()))
                .collect(toImmutableList()), page.page(), page.totalIssues(), page.hasMore(), page.syncedAt());
    }

    private static Issue issue(RepositoryIssue issue, IssueDevelopmentService.Metadata metadata)
    {
        return new Issue(issue, metadata.epicId(), metadata.isEpic(), metadata.developmentTask());
    }

    record Issue(@JsonUnwrapped RepositoryIssue issue, String epicId, boolean isEpic, Optional<IssueDevelopmentService.TaskLink> developmentTask) {}

    record WatchedIssue(@JsonUnwrapped Issue issue, String workspaceId, String repository) {}

    record WatchedPage(List<WatchedIssue> issues, int page, long totalIssues, boolean hasMore, Optional<Instant> syncedAt) {}

    record Page(
            long repositoryId,
            RepoRef repository,
            List<Issue> issues,
            int page,
            int pageSize,
            long totalIssues,
            boolean hasMore,
            Optional<Instant> syncedAt) {}
}
