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

import io.github.shiftinglabs.shifting.app.context.ContextBuildRequest;
import io.github.shiftinglabs.shifting.app.memory.MemoryFolds;
import io.github.shiftinglabs.shifting.app.memory.MemoryGuides;
import io.github.shiftinglabs.shifting.app.memory.MemoryHarvestService;
import io.github.shiftinglabs.shifting.app.memory.MemoryPageReader;
import io.github.shiftinglabs.shifting.app.memory.MemoryPageReader.MemoryPage;
import io.github.shiftinglabs.shifting.app.memory.MemoryService;
import io.github.shiftinglabs.shifting.app.memory.MemorySwitches;
import io.github.shiftinglabs.shifting.app.memory.OutcomeNotes;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubHarvestClient.ClosedPull;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static com.google.common.base.Preconditions.checkArgument;
import static java.util.Objects.requireNonNull;

/** A workspace's repository memory. Every change answers with the page as it now is; nothing here reaches the provider. */
@RestController
@RequestMapping("/api/workspaces/{workspaceId}/memory")
public class MemoryController
{
    private final MemoryService memories;
    private final MemoryPageReader pages;
    private final MemoryHarvestService harvests;
    private final MemoryGuides guides;
    private final MemoryFolds folds;
    private final OutcomeNotes outcomes;

    public MemoryController(MemoryService memories, MemoryPageReader pages, MemoryHarvestService harvests, MemoryGuides guides, MemoryFolds folds, OutcomeNotes outcomes)
    {
        this.memories = requireNonNull(memories, "memories is null");
        this.pages = requireNonNull(pages, "pages is null");
        this.harvests = requireNonNull(harvests, "harvests is null");
        this.guides = requireNonNull(guides, "guides is null");
        this.folds = requireNonNull(folds, "folds is null");
        this.outcomes = requireNonNull(outcomes, "outcomes is null");
    }

    @GetMapping
    public MemoryPage page(@PathVariable String workspaceId)
    {
        return pages.page(workspaceId);
    }

    /** For the workspace's badge, which reads it on every tab and focus. */
    @GetMapping("/needs")
    public long needs(@PathVariable String workspaceId)
    {
        return pages.needs(workspaceId);
    }

    @PatchMapping("/{memoryId}")
    public MemoryPage edit(@PathVariable String workspaceId, @PathVariable String memoryId, @RequestBody EditRequest request)
    {
        memories.edit(workspaceId, memoryId, request.expectedVersion(), request.title(), request.text());
        return pages.page(workspaceId);
    }

    @PostMapping("/{memoryId}/restore")
    public MemoryPage restore(@PathVariable String workspaceId, @PathVariable String memoryId, @RequestBody RestoreRequest request)
    {
        memories.restore(workspaceId, memoryId, request.expectedVersion());
        return pages.page(workspaceId);
    }

    @PostMapping("/{memoryId}/keep")
    public MemoryPage keep(@PathVariable String workspaceId, @PathVariable String memoryId)
    {
        memories.keep(workspaceId, memoryId);
        return pages.page(workspaceId);
    }

    @DeleteMapping("/{memoryId}")
    public MemoryPage delete(@PathVariable String workspaceId, @PathVariable String memoryId)
    {
        memories.delete(workspaceId, memoryId);
        return pages.page(workspaceId);
    }

    /** Undo on a transcript's Remembered row: what the agent remembered goes, or its previous version comes back. */
    @PostMapping("/{memoryId}/undo-remember")
    public MemoryPage undoRemember(@PathVariable String workspaceId, @PathVariable String memoryId)
    {
        memories.undoRemember(workspaceId, memoryId);
        return pages.page(workspaceId);
    }

    @PostMapping("/{memoryId}/undo-delete")
    public MemoryPage undoDelete(@PathVariable String workspaceId, @PathVariable String memoryId)
    {
        memories.undoDelete(workspaceId, memoryId);
        return pages.page(workspaceId);
    }

    @PutMapping("/switches")
    public MemoryPage switches(@PathVariable String workspaceId, @RequestBody SwitchesRequest request)
    {
        memories.saveSwitches(workspaceId, new MemorySwitches(request.reviews(), request.development()));
        return pages.page(workspaceId);
    }

    /** That's wrong on an outcome note, so reviews no longer get it, or Show again. */
    @PutMapping("/outcomes")
    public MemoryPage outcome(@PathVariable String workspaceId, @RequestBody OutcomeRequest request)
    {
        outcomes.hide(workspaceId, request.key(), request.hidden());
        return pages.page(workspaceId);
    }

    /**
     * Learn from my PRs, Learn from this PR when a pull request is named, or, with closedFrom and closedTo, learn from every pull request
     * closed on those days: reads their maintainer threads on GitHub and starts one harvest run over the new ones. GitHub is only read.
     */
    @PostMapping("/harvest")
    public MemoryHarvestService.Started harvest(@PathVariable String workspaceId, @RequestBody HarvestRequest request)
    {
        return harvests.start(workspaceId, new ContextBuildRequest(request.requestKey(), request.expectedBuildSequence()), request.pull(), request.repo(),
                request.closedFrom().map(first -> new MemoryHarvestService.ClosedDays(first, request.closedTo().orElseThrow())));
    }

    /** Read guides: starts one run over the guide files new or changed since the last read. Only the local clone is read. */
    @PostMapping("/guides")
    public MemoryGuides.Read guides(@PathVariable String workspaceId, @RequestBody RunRequest request)
    {
        return guides.start(workspaceId, new ContextBuildRequest(request.requestKey(), request.expectedBuildSequence()));
    }

    /** Fold now: retires the rules reviews never used and starts one run that merges the rules Learn saved that ask the same thing. */
    @PostMapping("/folds")
    public MemoryFolds.Started fold(@PathVariable String workspaceId, @RequestBody RunRequest request)
    {
        return folds.start(workspaceId, new ContextBuildRequest(request.requestKey(), request.expectedBuildSequence()));
    }

    /** Undo on a fold or retirement: the rules come back, and the general rule a fold made goes. */
    @PostMapping("/folds/{foldId}/undo")
    public MemoryPage unfold(@PathVariable String workspaceId, @PathVariable String foldId)
    {
        folds.undo(workspaceId, foldId);
        return pages.page(workspaceId);
    }

    /** The closed pull requests a typed number or title words name, to pick one to learn from. GitHub is only read. */
    @GetMapping("/pulls")
    public List<ClosedPull> pulls(@PathVariable String workspaceId, @RequestParam(defaultValue = "") String q)
    {
        return harvests.findPulls(workspaceId, q);
    }

    public record EditRequest(Long expectedVersion, String title, String text)
    {
        public EditRequest
        {
            checkArgument(expectedVersion != null && title != null && text != null, "expectedVersion, title and text are required");
        }
    }

    public record RestoreRequest(Long expectedVersion)
    {
        public RestoreRequest
        {
            checkArgument(expectedVersion != null, "expectedVersion is required");
        }
    }

    public record SwitchesRequest(Boolean reviews, Boolean development)
    {
        public SwitchesRequest
        {
            checkArgument(reviews != null && development != null, "reviews and development are required");
        }
    }

    public record OutcomeRequest(String key, Boolean hidden)
    {
        public OutcomeRequest
        {
            checkArgument(key != null && hidden != null, "key and hidden are required");
        }
    }

    /** Starts a run that takes only the request key and the build sequence: Read guides, Fold now. */
    public record RunRequest(String requestKey, Long expectedBuildSequence)
    {
        public RunRequest
        {
            checkArgument(requestKey != null && expectedBuildSequence != null, "requestKey and expectedBuildSequence are required");
        }
    }

    public record HarvestRequest(String requestKey, Long expectedBuildSequence, Optional<Integer> pull, Optional<String> repo, Optional<LocalDate> closedFrom,
            Optional<LocalDate> closedTo)
    {
        public HarvestRequest
        {
            checkArgument(requestKey != null && expectedBuildSequence != null, "requestKey and expectedBuildSequence are required");
            checkArgument(pull.isEmpty() || pull.orElseThrow() > 0, "pull must be a pull request number");
            checkArgument(closedFrom.isPresent() == closedTo.isPresent(), "closedFrom and closedTo come together");
        }
    }
}
