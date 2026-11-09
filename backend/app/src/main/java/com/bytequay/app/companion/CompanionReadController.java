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
package com.bytequay.app.companion;

import com.bytequay.app.companion.CompanionReadContract.Catalog;
import com.bytequay.app.companion.CompanionReadContract.Conversations;
import com.bytequay.app.companion.CompanionReadContract.Messages;
import com.bytequay.app.companion.CompanionReadContract.PullRequests;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import static java.util.Objects.requireNonNull;

/** Authenticated Electron reads for a paired companion. The phone never receives the localhost session credential. */
@RestController
@RequestMapping("/agent/companion")
public class CompanionReadController
{
    private final CompanionPairingService pairing;
    private final CompanionCatalogService catalog;
    private final CompanionConversationReader conversations;
    private final CompanionWorkReader work;
    private final CompanionPullRequestReader pullRequests;
    private final CompanionPullRequestRefresh refresh;

    public CompanionReadController(CompanionPairingService pairing, CompanionCatalogService catalog, CompanionConversationReader conversations, CompanionWorkReader work,
            CompanionPullRequestReader pullRequests, CompanionPullRequestRefresh refresh)
    {
        this.pairing = requireNonNull(pairing, "pairing is null");
        this.catalog = requireNonNull(catalog, "catalog is null");
        this.conversations = requireNonNull(conversations, "conversations is null");
        this.work = requireNonNull(work, "work is null");
        this.pullRequests = requireNonNull(pullRequests, "pullRequests is null");
        this.refresh = requireNonNull(refresh, "refresh is null");
    }

    @GetMapping("/catalog")
    public Catalog catalog()
    {
        requirePaired();
        return catalog.catalog();
    }

    @GetMapping("/pull-requests")
    public PullRequests pullRequests(@RequestParam("workspaceID") String workspaceId,
            @RequestParam(defaultValue = "1") int page, @RequestParam(defaultValue = "40") int pageSize)
    {
        requirePaired();
        return catalog.pullRequests(workspaceId, page, pageSize);
    }

    @GetMapping("/pull-requests/{number}")
    public CompanionReadContract.PullRequestDetail pullRequest(@RequestParam("workspaceID") String workspaceId, @PathVariable int number)
    {
        requirePaired();
        refresh.ensure(workspaceId, number, "overview", java.util.Optional.empty());
        requirePaired();
        return pullRequests.detail(workspaceId, number);
    }

    @GetMapping("/conversations")
    public Conversations conversations()
    {
        requirePaired();
        return conversations.conversations();
    }

    @GetMapping("/conversations/{id}")
    public Messages messages(@PathVariable String id, @RequestParam(defaultValue = "30") int limit)
    {
        requirePaired();
        return conversations.messages(id, limit);
    }

    @GetMapping("/work-items")
    public CompanionReadContract.WorkItems workItems(@RequestParam("workspaceID") String workspaceId)
    {
        requirePaired();
        return work.workItems(workspaceId);
    }

    @GetMapping("/task-results")
    public CompanionReadContract.TaskResults taskResults(@RequestParam("workspaceID") String workspaceId)
    {
        requirePaired();
        return work.taskResults(workspaceId);
    }

    private void requirePaired()
    {
        var state = pairing.state();
        if (!state.enabled() || state.grants().stream().noneMatch(grant -> grant.status().equals("active"))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Enable remote access and pair an iPhone before reading companion data");
        }
    }
}
