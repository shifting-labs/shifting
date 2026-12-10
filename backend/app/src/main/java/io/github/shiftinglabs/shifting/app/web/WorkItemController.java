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

import io.github.shiftinglabs.shifting.app.jira.JiraService;
import io.github.shiftinglabs.shifting.app.workitem.SpecWorkItems;
import io.github.shiftinglabs.shifting.app.workitem.UnifiedWorkItem;
import io.github.shiftinglabs.shifting.app.workitem.WorkItemCatalog;
import io.github.shiftinglabs.shifting.app.workitem.WorkItemCloser;
import io.github.shiftinglabs.shifting.app.workitem.WorkItemCommand;
import io.github.shiftinglabs.shifting.app.workitem.WorkItemContextView;
import io.github.shiftinglabs.shifting.app.workitem.WorkItemPublicationService;
import io.github.shiftinglabs.shifting.app.workitem.WorkItemService;
import io.github.shiftinglabs.shifting.app.workitem.WorkItemView;
import io.github.shiftinglabs.shifting.core.domain.CloseRule;
import io.github.shiftinglabs.shifting.core.domain.GoalItemKind;
import io.github.shiftinglabs.shifting.core.domain.WorkItem;
import io.github.shiftinglabs.shifting.integration.jira.JiraDtos;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Optional;

import static com.google.common.base.Preconditions.checkArgument;
import static java.util.Objects.requireNonNull;

@RestController
@RequestMapping("/api/workspaces/{workspaceId}/work-items")
public class WorkItemController
{
    private final WorkItemService items;
    private final WorkItemCatalog catalog;
    private final WorkItemPublicationService publications;
    private final JiraService jira;
    private final SpecWorkItems specs;
    private final WorkItemCloser closer;

    public WorkItemController(WorkItemService items, WorkItemCatalog catalog, WorkItemPublicationService publications, JiraService jira, SpecWorkItems specs,
            WorkItemCloser closer)
    {
        this.items = requireNonNull(items, "items is null");
        this.catalog = requireNonNull(catalog, "catalog is null");
        this.publications = requireNonNull(publications, "publications is null");
        this.jira = requireNonNull(jira, "jira is null");
        this.specs = requireNonNull(specs, "specs is null");
        this.closer = requireNonNull(closer, "closer is null");
    }

    @PostMapping("/spec")
    public WorkItemView spec(@PathVariable String workspaceId, @RequestBody SpecFinding request)
    {
        return specs.save(workspaceId, request.checkId(), request.candidateId());
    }

    public record SpecFinding(String checkId, String candidateId) {}

    @GetMapping("/catalog")
    public List<UnifiedWorkItem> catalog(@PathVariable String workspaceId, @RequestParam(defaultValue = "false") boolean localOnly)
    {
        return catalog.list(workspaceId, localOnly);
    }

    @GetMapping("/catalog/{id}")
    public UnifiedWorkItem read(@PathVariable String workspaceId, @PathVariable String id)
    {
        return catalog.read(workspaceId, id);
    }

    @PostMapping("/{itemId}/publish")
    public WorkItemView publish(@PathVariable String workspaceId, @PathVariable String itemId, @RequestBody WorkItemPublicationService.Publication request)
    {
        return publications.publish(workspaceId, itemId, request);
    }

    @PostMapping("/{itemId}/reconcile")
    public WorkItemView reconcile(@PathVariable String workspaceId, @PathVariable String itemId, @RequestBody Reconcile request)
    {
        return publications.reconcile(workspaceId, itemId, request.destination(), request.key());
    }

    @PostMapping("/jira-types")
    public List<JiraDtos.Choice> types(@PathVariable String workspaceId, @RequestParam String connectionId, @RequestParam String cloudId, @RequestParam String project)
    {
        items.list(workspaceId);
        return jira.publicationTypes(connectionId, cloudId, project);
    }

    public record Reconcile(WorkItemPublicationService.Publication destination, String key) {}

    @GetMapping
    public List<WorkItemView> list(@PathVariable String workspaceId)
    {
        return items.list(workspaceId);
    }

    @PostMapping
    public WorkItemView create(@PathVariable String workspaceId, @RequestBody CreateWorkItem request)
    {
        if (request.epicId().isPresent()) {
            return items.createInEpic(workspaceId, request.id(), request.epicId().orElseThrow(), request.title(), request.kind(), request.acceptanceCriteria(),
                    request.completionRule());
        }
        return items.create(workspaceId, request.id(), request.title(), request.kind(), request.acceptanceCriteria(), request.completionRule());
    }

    @PostMapping("/{itemId}/decisions")
    public WorkItemView change(@PathVariable String workspaceId, @PathVariable String itemId, @RequestBody WorkItemCommand command)
    {
        return items.change(workspaceId, itemId, command);
    }

    @PutMapping("/epic-order")
    public List<WorkItemView> orderEpic(@PathVariable String workspaceId, @RequestBody OrderEpicWork request)
    {
        return items.orderEpic(workspaceId, request.epicId(), request.ids());
    }

    @PostMapping("/epic")
    public WorkItemService.EpicJoin joinEpic(@PathVariable String workspaceId, @RequestBody JoinEpic request)
    {
        return items.joinEpic(workspaceId, request.epicId(), request.kind(), request.key());
    }

    @DeleteMapping("/{itemId}/epic")
    public RemovedFromEpic removeFromEpic(@PathVariable String workspaceId, @PathVariable String itemId)
    {
        return new RemovedFromEpic(items.removeFromEpic(workspaceId, itemId));
    }

    @PutMapping("/{itemId}/epic")
    public WorkItemService.EpicJoin assignEpic(@PathVariable String workspaceId, @PathVariable String itemId, @RequestBody AssignEpic request)
    {
        return items.joinLocalEpic(workspaceId, request.epicId(), itemId);
    }

    public record AssignEpic(String epicId)
    {
        public AssignEpic
        {
            checkArgument(epicId != null, "Epic is required");
        }
    }

    @GetMapping("/{itemId}/context-links")
    public List<WorkItemContextView> contextLinks(@PathVariable String workspaceId, @PathVariable String itemId)
    {
        return catalog.contextLinks(workspaceId, itemId);
    }

    @PutMapping("/{itemId}/context-links")
    public WorkItemView linkContext(@PathVariable String workspaceId, @PathVariable String itemId, @RequestBody ContextLink request)
    {
        return catalog.linkContext(workspaceId, itemId, request.expectedRevision(), request.targetId());
    }

    @DeleteMapping("/{itemId}/context-links")
    public WorkItemView unlinkContext(@PathVariable String workspaceId, @PathVariable String itemId, @RequestBody ContextLink request)
    {
        return catalog.unlinkContext(workspaceId, itemId, request.expectedRevision(), request.targetId());
    }

    public record ContextLink(long expectedRevision, String targetId) {}

    @PutMapping("/{itemId}/links")
    public WorkItemView link(@PathVariable String workspaceId, @PathVariable String itemId, @RequestBody Link request)
    {
        return items.link(workspaceId, itemId, request.expectedRevision(), request.kind(), request.key());
    }

    @DeleteMapping("/{itemId}/links")
    public WorkItemView unlink(@PathVariable String workspaceId, @PathVariable String itemId, @RequestBody Link request)
    {
        return items.unlink(workspaceId, itemId, request.expectedRevision(), request.kind(), request.key());
    }

    @PutMapping("/{itemId}/close-rule")
    public WorkItemView closeRule(@PathVariable String workspaceId, @PathVariable String itemId, @RequestBody SetCloseRule request)
    {
        return items.setCloseRule(workspaceId, itemId, request.expectedRevision(), request.rule());
    }

    @PostMapping("/{itemId}/close")
    public WorkItemView close(@PathVariable String workspaceId, @PathVariable String itemId)
    {
        return closer.close(workspaceId, itemId);
    }

    @PostMapping("/{itemId}/close/dismiss")
    public WorkItemView dismissClose(@PathVariable String workspaceId, @PathVariable String itemId)
    {
        return closer.dismiss(workspaceId, itemId);
    }

    @PostMapping("/adopt")
    public WorkItemView adopt(@PathVariable String workspaceId, @RequestBody Adopt request)
    {
        return items.adopt(workspaceId, request.kind(), request.key());
    }

    public record SetCloseRule(long expectedRevision, Optional<CloseRule> rule)
    {
        public SetCloseRule
        {
            rule = rule == null ? Optional.empty() : rule;
        }
    }

    public record Adopt(GoalItemKind kind, String key)
    {
        public Adopt
        {
            checkArgument(kind != null, "Kind is required");
            checkArgument(key != null && !key.isBlank(), "Key is required");
        }
    }

    public record Link(long expectedRevision, GoalItemKind kind, String key)
    {
        public Link
        {
            checkArgument(kind != null, "Kind is required");
            checkArgument(key != null && !key.isBlank(), "Key is required");
        }
    }

    public record CreateWorkItem(String id, String title, WorkItem.Kind kind, String acceptanceCriteria, WorkItem.CompletionRule completionRule, Optional<String> epicId)
    {
        public CreateWorkItem
        {
            checkArgument(id != null && title != null && kind != null && acceptanceCriteria != null && completionRule != null,
                    "id, title, kind, acceptance criteria and completion rule are required");
        }
    }

    /** Every work item of the Epic, in the order the user wants them. */
    public record OrderEpicWork(String epicId, List<String> ids)
    {
        public OrderEpicWork
        {
            checkArgument(epicId != null && ids != null, "Epic and order are required");
        }
    }

    /** A source, task or pull request to put in the Epic. */
    public record JoinEpic(String epicId, GoalItemKind kind, String key)
    {
        public JoinEpic
        {
            checkArgument(epicId != null && kind != null && key != null, "Epic and reference are required");
        }
    }

    /** The retained work without its Epic. */
    public record RemovedFromEpic(Optional<WorkItemView> item) {}
}
