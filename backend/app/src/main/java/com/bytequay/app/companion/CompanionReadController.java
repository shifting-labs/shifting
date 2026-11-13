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
import com.bytequay.app.companion.CompanionReadContract.Review;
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
    private final CompanionPullRequestReviewReader reviews;
    private final CompanionPullRequestRefresh refresh;

    public CompanionReadController(CompanionPairingService pairing, CompanionCatalogService catalog, CompanionConversationReader conversations, CompanionWorkReader work,
            CompanionPullRequestReviewReader reviews, CompanionPullRequestRefresh refresh)
    {
        this.pairing = requireNonNull(pairing, "pairing is null");
        this.catalog = requireNonNull(catalog, "catalog is null");
        this.conversations = requireNonNull(conversations, "conversations is null");
        this.work = requireNonNull(work, "work is null");
        this.reviews = requireNonNull(reviews, "reviews is null");
        this.refresh = requireNonNull(refresh, "refresh is null");
    }

    @GetMapping("/catalog")
    public Catalog catalog()
    {
        requirePaired();
        return catalog.catalog();
    }

    /** The phone reads pull requests from GitHub or GitLab itself; only a private review's findings live on this Mac. */
    @GetMapping("/pull-requests/{number}/review")
    public Review review(@PathVariable int number, @RequestParam("workspaceID") String workspaceId, @RequestParam String expectedHead,
            @RequestParam(defaultValue = "1") int page, @RequestParam(defaultValue = "20") int pageSize)
    {
        requirePaired();
        refresh.ensure(workspaceId, number, expectedHead);
        requirePaired();
        return reviews.review(workspaceId, number, expectedHead, page, pageSize);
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
