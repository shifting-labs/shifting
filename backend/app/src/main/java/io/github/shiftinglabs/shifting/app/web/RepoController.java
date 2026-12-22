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

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubAccountClient;
import io.github.shiftinglabs.shifting.app.service.RepoService;
import io.github.shiftinglabs.shifting.app.workspace.RepositorySearchResult;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceRepositoryService;
import io.github.shiftinglabs.shifting.core.domain.ContributionCalendar;
import io.github.shiftinglabs.shifting.core.domain.HostedIssuePreview;
import io.github.shiftinglabs.shifting.core.domain.UserCommitSummary;
import io.github.shiftinglabs.shifting.core.domain.UserProfile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

import static java.util.Objects.requireNonNull;

@RestController
@RequestMapping("/api")
public class RepoController
{
    private final RepoService repos;
    private final WorkspaceRepositoryService repositories;

    public RepoController(RepoService repos, WorkspaceRepositoryService repositories)
    {
        this.repos = requireNonNull(repos, "repos is null");
        this.repositories = requireNonNull(repositories, "repositories is null");
    }

    @GetMapping("/profile")
    public UserProfile getProfile()
    {
        return repos.getUserProfile();
    }

    @GetMapping("/profile/{login}")
    public UserProfile getProfile(@PathVariable String login)
    {
        return repos.getUserProfile(login);
    }

    @GetMapping("/profile/{login}/identity")
    public GitHubAccountClient.UserIdentity getIdentity(@PathVariable String login)
    {
        return repos.getUserIdentity(login);
    }

    @GetMapping("/contribution-graph")
    public ContributionCalendar getContributionGraph(@RequestParam("login") String login)
    {
        return repos.getContributionCalendar(login);
    }

    @GetMapping("/contribution-graph/day")
    public List<UserCommitSummary> getContributionGraphDay(@RequestParam("login") String login, @RequestParam("date") String date)
    {
        return repos.getUserCommitsOnDate(login, date);
    }

    @GetMapping("/repos/{owner}/{repo}/issues/{number}/preview")
    public HostedIssuePreview getIssuePreview(@PathVariable String owner, @PathVariable String repo, @PathVariable int number)
    {
        return repos.getIssuePreview(owner, repo, number);
    }

    @GetMapping("/repos/{owner}/{repo}/code-snippet")
    public CodeSnippet getCodeSnippet(
            @PathVariable String owner,
            @PathVariable String repo,
            @RequestParam String commit,
            @RequestParam String path,
            @RequestParam int startLine,
            @RequestParam int endLine)
    {
        List<String> content = repos.getCodeSnippet(owner, repo, commit, path, startLine, endLine);
        ImmutableList.Builder<CodeLine> lines = ImmutableList.builderWithExpectedSize(content.size());
        for (int index = 0; index < content.size(); index++) {
            lines.add(new CodeLine(startLine + index, content.get(index)));
        }
        return new CodeSnippet(lines.build());
    }

    @GetMapping("/repository-search")
    public List<RepositorySearchResult> searchRepositories(
            @RequestParam(value = "q", defaultValue = "") String query,
            @RequestParam(value = "limit", defaultValue = "30") int limit)
    {
        return repositories.searchRepositories(query, limit);
    }

    public record CodeSnippet(List<CodeLine> lines)
    {
        public CodeSnippet
        {
            lines = ImmutableList.copyOf(lines);
        }
    }

    public record CodeLine(int number, String content)
    {
        public CodeLine
        {
            requireNonNull(content, "content is null");
        }
    }
}
