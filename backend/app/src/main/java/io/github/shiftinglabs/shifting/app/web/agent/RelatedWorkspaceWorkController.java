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
package io.github.shiftinglabs.shifting.app.web.agent;

import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.app.agent.RelatedPullRequests;
import io.github.shiftinglabs.shifting.app.agent.RelatedWorkspaceWork;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Optional;

import static java.util.Objects.requireNonNull;

@RestController
@RequestMapping("/api/workspaces/{workspaceId}")
public class RelatedWorkspaceWorkController
{
    private final RelatedWorkspaceWork work;

    private final RelatedPullRequests related;

    public RelatedWorkspaceWorkController(RelatedWorkspaceWork work, RelatedPullRequests related)
    {
        this.work = requireNonNull(work, "work is null");
        this.related = requireNonNull(related, "related is null");
    }

    @GetMapping("/linked-work")
    public List<RelatedWorkspaceWork.View> list(@PathVariable String workspaceId)
    {
        return work.list(workspaceId);
    }

    public record StartRequest(String laneId, String model, Optional<String> effort, boolean waits, String question) {}

    @PostMapping("/linked-work/{targetTaskId}/start")
    public RelatedWorkspaceWork.View startSuggested(@PathVariable String workspaceId, @PathVariable String targetTaskId, @RequestBody StartRequest request)
    {
        return work.startSuggested(workspaceId, targetTaskId,
                new RelatedWorkspaceWork.Choice(new AgentLaneId(request.laneId()), request.model(), request.effort(), request.waits(), request.question()));
    }

    @PostMapping("/linked-work/{targetTaskId}/decline")
    public RelatedWorkspaceWork.View decline(@PathVariable String workspaceId, @PathVariable String targetTaskId)
    {
        return work.decline(workspaceId, targetTaskId);
    }

    @PostMapping("/linked-work/{linkId}/continue")
    public RelatedWorkspaceWork.View continueNow(@PathVariable String workspaceId, @PathVariable String linkId)
    {
        return work.endWait(workspaceId, linkId, RelatedWorkspaceWork.WaitEnd.CONTINUED);
    }

    @PostMapping("/linked-work/{linkId}/stop-waiting")
    public RelatedWorkspaceWork.View stopWaiting(@PathVariable String workspaceId, @PathVariable String linkId)
    {
        return work.endWait(workspaceId, linkId, RelatedWorkspaceWork.WaitEnd.STOPPED);
    }

    @GetMapping("/tasks/{taskId}/related-request")
    public Optional<RelatedWorkspaceWork.View> incoming(@PathVariable String workspaceId, @PathVariable String taskId)
    {
        return work.incoming(workspaceId, taskId);
    }

    @GetMapping("/tasks/{taskId}/related-pull-requests")
    public List<RelatedPullRequests.Item> relatedPullRequests(@PathVariable String workspaceId, @PathVariable String taskId)
    {
        return related.list(workspaceId, taskId);
    }

    public record LinkPullRequestRequest(String repo, int number) {}

    @PostMapping("/tasks/{taskId}/linked-pull-requests")
    public List<RelatedPullRequests.Item> linkPullRequest(@PathVariable String workspaceId, @PathVariable String taskId, @RequestBody LinkPullRequestRequest request)
    {
        return related.link(workspaceId, taskId, request.repo(), request.number());
    }

    @DeleteMapping("/tasks/{taskId}/linked-pull-requests")
    public List<RelatedPullRequests.Item> unlinkPullRequest(@PathVariable String workspaceId, @PathVariable String taskId, @RequestParam String repo, @RequestParam int number)
    {
        return related.unlink(workspaceId, taskId, repo, number);
    }
}
