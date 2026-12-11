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

import io.github.shiftinglabs.shifting.app.agent.IssueDevelopmentService;
import io.github.shiftinglabs.shifting.app.workitem.GoalItemView;
import io.github.shiftinglabs.shifting.app.workitem.GoalReferenceReader;
import io.github.shiftinglabs.shifting.app.workitem.UnifiedWorkItem;
import io.github.shiftinglabs.shifting.app.workitem.WorkDrafts;
import io.github.shiftinglabs.shifting.app.workitem.WorkItemCatalog;
import io.github.shiftinglabs.shifting.app.workitem.WorkItemCloser;
import io.github.shiftinglabs.shifting.app.workitem.WorkItemView;
import io.github.shiftinglabs.shifting.core.domain.IssueFilter;
import io.github.shiftinglabs.shifting.core.hosting.HostingProvider;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Optional;

import static com.google.common.base.Preconditions.checkArgument;
import static java.util.Objects.requireNonNull;

/** Work across workspaces: what an Epic can add, what a work item can link, and the issues and tickets ready to close. */
@RestController
public class WorkCandidateController
{
    private final GoalReferenceReader references;
    private final WorkItemCloser closer;
    private final WorkItemCatalog catalog;
    private final WorkDrafts drafts;
    private final IssueDevelopmentService development;

    public WorkCandidateController(GoalReferenceReader references, WorkItemCloser closer, WorkItemCatalog catalog, WorkDrafts drafts, IssueDevelopmentService development)
    {
        this.references = requireNonNull(references, "references is null");
        this.closer = requireNonNull(closer, "closer is null");
        this.catalog = requireNonNull(catalog, "catalog is null");
        this.drafts = requireNonNull(drafts, "drafts is null");
        this.development = requireNonNull(development, "development is null");
    }

    @GetMapping("/api/workspaces/{workspaceId}/goals/candidates")
    public List<GoalItemView> candidates(@PathVariable String workspaceId, @RequestParam(defaultValue = "") String q)
    {
        return references.candidates(workspaceId, q);
    }

    @GetMapping("/api/work-items/link-candidates")
    public List<GoalItemView> linkCandidates(@RequestParam(defaultValue = "") String q)
    {
        return references.linkCandidates(q);
    }

    @GetMapping("/api/work-items/catalog")
    public List<UnifiedWorkItem> catalog()
    {
        return catalog.listEverywhere();
    }

    @GetMapping("/api/work-items/issues")
    public WorkspaceIssueHttpContract.WatchedPage issues(
            @RequestParam HostingProvider provider,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size,
            @RequestParam(defaultValue = "") String q,
            @RequestParam Optional<String> label,
            @RequestParam Optional<String> assignee)
    {
        return WorkspaceIssueHttpContract.watched(catalog.listOpenIssues(provider, IssueFilter.of(q, label, assignee), page, size), development);
    }

    @PostMapping("/api/work-items/draft")
    public WorkDrafts.Reply draft(@RequestBody DraftWork request)
    {
        return drafts.answerWork(request.workspaceId(), request.destination(), request.messages());
    }

    public record DraftWork(Optional<String> workspaceId, WorkDrafts.Destination destination, List<WorkDrafts.Message> messages)
    {
        public DraftWork
        {
            workspaceId = workspaceId == null ? Optional.empty() : workspaceId;
            checkArgument(destination != null, "Destination is required");
            checkArgument(messages != null, "Messages are required");
        }
    }

    @GetMapping("/api/work-items/ready-to-close")
    public List<WorkItemView> readyToClose()
    {
        return closer.waiting();
    }
}
