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
package io.github.shiftinglabs.shifting.app.web.git;

import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.shifting.app.git.CommitHistoryRef;
import io.github.shiftinglabs.shifting.app.git.CommitHistoryRef.Source;
import io.github.shiftinglabs.shifting.app.git.CommitHistoryService;
import io.github.shiftinglabs.shifting.app.git.CommitHistorySnapshot;
import io.github.shiftinglabs.shifting.app.git.GitBrowseService;
import io.github.shiftinglabs.shifting.app.git.GitBrowseService.DiffFile;
import io.github.shiftinglabs.shifting.app.git.GitBrowseService.FileContent;
import io.github.shiftinglabs.shifting.app.git.GitBrowseService.RepoOverview;
import io.github.shiftinglabs.shifting.app.git.GitBrowseService.WorktreeStatus;
import io.github.shiftinglabs.shifting.app.service.recent.RecentTouchRecorder;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceRepositoryContext;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceRepositoryService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static com.google.common.base.Preconditions.checkArgument;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkText;
import static java.util.Objects.requireNonNull;

/**
 * Local checkout browsing for the Commits tab. The backend resolves every
 * checkout from a durable workspace ID; the renderer cannot select a path.
 */
@RestController
@RequestMapping("/api/workspaces/{workspaceId}/git")
public class GitBrowseController
{
    private final WorkspaceRepositoryService repositories;
    private final GitBrowseService service;
    private final CommitHistoryService commits;
    private final RecentTouchRecorder recent;

    public GitBrowseController(WorkspaceRepositoryService repositories, GitBrowseService service, CommitHistoryService commits, RecentTouchRecorder recent)
    {
        this.repositories = requireNonNull(repositories, "repositories is null");
        this.service = requireNonNull(service, "service is null");
        this.commits = requireNonNull(commits, "commits is null");
        this.recent = requireNonNull(recent, "recent is null");
    }

    @GetMapping("/overview")
    public RepoOverview overview(@PathVariable String workspaceId)
    {
        return service.overview(context(workspaceId).repository());
    }

    @GetMapping("/branches")
    public List<String> remoteBranches(@PathVariable String workspaceId, @RequestParam String remote)
    {
        WorkspaceRepositoryContext context = context(workspaceId);
        return service.remoteBranches(context.repository(), allowedRemote(context, remote));
    }

    @GetMapping("/commits")
    public CommitHistorySnapshot commits(
            @PathVariable String workspaceId,
            @RequestParam Source source,
            @RequestParam String branch,
            @RequestParam Optional<String> remote,
            @RequestParam(defaultValue = "200") int limit)
    {
        return commits.listHistory(workspaceId, new CommitHistoryRef(source, branch, remote), limit);
    }

    @GetMapping("/diff")
    public List<DiffFile> diff(@PathVariable String workspaceId, @RequestParam String base, @RequestParam String head)
    {
        return service.diff(context(workspaceId).repository(), revision(base), revision(head));
    }

    @GetMapping("/diff-content")
    public FileContent diffFileContent(@PathVariable String workspaceId, @RequestParam String base, @RequestParam String head, @RequestParam String path)
    {
        return service.diffFileContent(context(workspaceId).repository(), revision(base), revision(head), path);
    }

    @GetMapping("/status")
    public WorktreeStatus status(@PathVariable String workspaceId)
    {
        return service.status(context(workspaceId).repository());
    }

    @PostMapping("/commit")
    public Map<String, String> commit(@PathVariable String workspaceId, @RequestBody GitCommitRequest request)
    {
        String sha = service.commit(context(workspaceId).repository(), request.summary(), request.description() == null ? "" : request.description());
        recent.committed(workspaceId, request.summary(), sha);
        return ImmutableMap.of("sha", sha);
    }

    @PostMapping("/reword")
    public Map<String, String> reword(@PathVariable String workspaceId, @RequestBody GitRewordRequest request)
    {
        return ImmutableMap.of("sha", service.reword(context(workspaceId).repository(), revision(request.branch()), revision(request.sha()), request.message()));
    }

    @PostMapping("/squash")
    public Map<String, String> squash(@PathVariable String workspaceId, @RequestBody GitSquashRequest request)
    {
        return ImmutableMap.of("sha", service.squash(
                context(workspaceId).repository(),
                revision(request.branch()),
                revision(request.baseSha()),
                revision(request.tipSha()),
                request.message()));
    }

    private WorkspaceRepositoryContext context(String workspaceId)
    {
        return repositories.requireReadyRepository(workspaceId);
    }

    private static String allowedRemote(WorkspaceRepositoryContext context, String remote)
    {
        checkArgument(remote != null && context.knownRemote(remote), "remote is not configured for this workspace");
        return remote;
    }

    private static String revision(String value)
    {
        checkText(value, "revision", 512);
        checkArgument(!value.startsWith("-"), "revision must not be a Git option");
        return value;
    }

    public record GitCommitRequest(String summary, String description) {}

    public record GitRewordRequest(String branch, String sha, String message) {}

    public record GitSquashRequest(String branch, String baseSha, String tipSha, String message) {}
}
