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
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.List;
import java.util.Optional;

import static com.google.common.base.Preconditions.checkArgument;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkOptionalText;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkText;
import static java.util.Objects.requireNonNull;
import static java.util.Objects.requireNonNullElse;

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
        return drafts.answerWork(request.with(ImmutableList.of()));
    }

    /** As {@link #draft}, with the files of the conversation's messages; {@code added} says what each is, in the same order. */
    @PostMapping(value = "/api/work-items/draft", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public WorkDrafts.Reply draftWithFiles(@RequestPart("request") DraftWork request, @RequestPart("added") List<AddedFile> added, @RequestPart("files") List<MultipartFile> files)
            throws IOException
    {
        checkArgument(files.size() == added.size(), "Each file needs its name");
        ImmutableList.Builder<WorkDrafts.Added> read = ImmutableList.builder();
        for (int index = 0; index < files.size(); index++) {
            AddedFile file = added.get(index);
            read.add(new WorkDrafts.Added(file.message(), file.title(), file.picture(), files.get(index).getBytes()));
        }
        return drafts.answerWork(request.with(read.build()));
    }

    @PostMapping("/api/work-items/draft/stop")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void stopDraft(@RequestBody StopDraft request)
    {
        drafts.stop(checkText(request.key(), "key", 64));
    }

    public record DraftWork(Optional<String> key, Optional<String> workspaceId, WorkDrafts.Destination destination, Optional<String> repository,
            List<WorkDrafts.Message> messages)
    {
        public DraftWork
        {
            key = requireNonNullElse(key, Optional.empty());
            workspaceId = requireNonNullElse(workspaceId, Optional.empty());
            repository = requireNonNullElse(repository, Optional.empty());
            checkOptionalText(key, "key", 64);
            checkOptionalText(repository, "repository", 300);
            checkArgument(destination != null, "Destination is required");
            checkArgument(messages != null, "Messages are required");
        }

        WorkDrafts.Request with(List<WorkDrafts.Added> files)
        {
            return new WorkDrafts.Request(key, workspaceId, destination, repository, messages, files);
        }
    }

    /**
     * @param message the place of the message it came with, from 0
     * @param picture a picture's media type
     */
    public record AddedFile(int message, String title, Optional<String> picture) {}

    public record StopDraft(String key) {}

    @GetMapping("/api/work-items/ready-to-close")
    public List<WorkItemView> readyToClose()
    {
        return closer.waiting();
    }
}
