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

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import static java.util.Objects.requireNonNull;

@RestController
@RequestMapping("/agent/companion/pull-requests/{number}")
public class CompanionPullRequestDetailController
{
    private final CompanionPairingService pairing;
    private final CompanionPullRequestDetailReader reader;
    private final CompanionPullRequestRefresh refresh;

    public CompanionPullRequestDetailController(CompanionPairingService pairing, CompanionPullRequestDetailReader reader, CompanionPullRequestRefresh refresh)
    {
        this.pairing = requireNonNull(pairing, "pairing is null");
        this.reader = requireNonNull(reader, "reader is null");
        this.refresh = requireNonNull(refresh, "refresh is null");
    }

    @GetMapping("/discussion")
    public CompanionPullRequestDetailContract.Discussion discussion(@PathVariable int number, @RequestParam("workspaceID") String workspaceId,
            @RequestParam String expectedHead, @RequestParam(defaultValue = "1") int page, @RequestParam(defaultValue = "20") int pageSize)
    {
        requirePaired();
        refresh.ensure(workspaceId, number, "discussion", java.util.Optional.of(expectedHead));
        requirePaired();
        return reader.discussion(workspaceId, number, expectedHead, page, pageSize);
    }

    @GetMapping("/files")
    public CompanionPullRequestDetailContract.Files files(@PathVariable int number, @RequestParam("workspaceID") String workspaceId,
            @RequestParam String expectedHead, @RequestParam(defaultValue = "1") int page, @RequestParam(defaultValue = "20") int pageSize)
    {
        requirePaired();
        refresh.ensure(workspaceId, number, "files", java.util.Optional.of(expectedHead));
        requirePaired();
        return reader.files(workspaceId, number, expectedHead, page, pageSize);
    }

    @GetMapping("/review")
    public CompanionPullRequestDetailContract.Review review(@PathVariable int number, @RequestParam("workspaceID") String workspaceId,
            @RequestParam String expectedHead, @RequestParam(defaultValue = "1") int page, @RequestParam(defaultValue = "20") int pageSize)
    {
        requirePaired();
        refresh.ensure(workspaceId, number, "review", java.util.Optional.of(expectedHead));
        requirePaired();
        return reader.review(workspaceId, number, expectedHead, page, pageSize);
    }

    @GetMapping("/patch")
    public CompanionPullRequestDetailContract.Patch patch(@PathVariable int number, @RequestParam("workspaceID") String workspaceId,
            @RequestParam String expectedHead, @RequestParam String path)
    {
        requirePaired();
        refresh.ensure(workspaceId, number, "patch", java.util.Optional.of(expectedHead));
        requirePaired();
        return reader.patch(workspaceId, number, expectedHead, path);
    }

    private void requirePaired()
    {
        var state = pairing.state();
        if (!state.enabled() || state.grants().stream().noneMatch(grant -> grant.status().equals("active"))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Pair an iPhone before reading companion data");
        }
    }
}
