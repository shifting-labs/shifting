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

import io.github.shiftinglabs.shifting.app.service.pr.ManualMergeQueue;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestRoute;
import io.github.shiftinglabs.shifting.core.domain.MergeResult;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.Optional;

import static java.util.Objects.requireNonNull;

@RestController
public class PullRequestMergeController
{
    private final ManualMergeQueue merges;

    public PullRequestMergeController(ManualMergeQueue merges)
    {
        this.merges = requireNonNull(merges, "merges is null");
    }

    @PostMapping("/prs/merge")
    public MergeResponse merge(
            @RequestParam("repo") String repo,
            @RequestParam("number") int number,
            @RequestParam("id") long prId,
            @RequestParam("headSha") String headSha,
            @RequestParam(value = "strategy", required = false) String strategy,
            PullRequestRoute route)
    {
        return merges.merge(route, repo, number, prId, strategy, headSha)
                .map(MergeResponse::new)
                .orElseGet(() -> new MergeResponse(Optional.empty(), false, ManualMergeQueue.WAITING_MESSAGE, false, false, true));
    }

    @GetMapping("/prs/local-merge")
    public ResponseEntity<ManualMergeQueue.Status> localMerge(@RequestParam("id") long prId)
    {
        return merges.status(prId).map(ResponseEntity::ok).orElseGet(() -> ResponseEntity.noContent().build());
    }

    @DeleteMapping("/prs/local-merge")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void cancelLocalMerge(@RequestParam("id") long prId, @RequestParam("headSha") String headSha)
    {
        merges.cancel(prId, headSha);
    }

    @DeleteMapping("/prs/merge-queue")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void removeFromMergeQueue(
            @RequestParam("repo") String repo,
            @RequestParam("number") int number,
            @RequestParam(value = "autoMerge", defaultValue = "false") boolean autoMerge,
            PullRequestRoute route)
    {
        merges.removeFromMergeQueue(route, repo, number, autoMerge);
    }

    public record MergeResponse(Optional<String> sha, boolean merged, String message, boolean queued, boolean autoMergeEnabled, boolean localQueued)
    {
        private MergeResponse(MergeResult result)
        {
            this(Optional.ofNullable(result.sha()), result.merged(), result.message(), result.queued(), result.autoMergeEnabled(), false);
        }
    }
}
