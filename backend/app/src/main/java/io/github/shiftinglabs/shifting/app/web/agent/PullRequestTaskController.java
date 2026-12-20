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

import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AutomationLevel;
import io.github.shiftinglabs.shifting.app.agent.PullRequestTaskService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Optional;

import static com.google.common.base.Preconditions.checkArgument;
import static java.util.Objects.requireNonNull;

@RestController
@RequestMapping("/agent/pull-request-task")
public class PullRequestTaskController
{
    private final PullRequestTaskService tasks;

    public PullRequestTaskController(PullRequestTaskService tasks)
    {
        this.tasks = requireNonNull(tasks, "tasks is null");
    }

    @GetMapping
    public ResponseEntity<TaskLink> find(@RequestParam String workspaceId, @RequestParam String repo, @RequestParam int number)
    {
        return tasks.find(workspaceId, repo, number).map(task -> ResponseEntity.ok(link(task))).orElseGet(() -> ResponseEntity.noContent().build());
    }

    @PostMapping
    public TaskLink assign(@RequestBody AssignmentRequest request)
    {
        checkArgument(request.laneId().isPresent() == request.model().isPresent(), "A provider and a model are chosen together");
        Optional<PullRequestTaskService.Launch> launch = request.laneId()
                .map(lane -> new PullRequestTaskService.Launch(lane, request.model().orElseThrow(), request.effort(), request.automation()));
        return link(tasks.assign(request.workspaceId(), request.repo(), request.number(), request.confirmedOtherAuthor(), launch));
    }

    private static TaskLink link(AgentTask task)
    {
        return new TaskLink(task.workspaceId().orElseThrow(), task.id().toString());
    }

    /** A provider, model and effort start a new task on that choice; without them it starts on the development defaults. */
    record AssignmentRequest(String workspaceId, String repo, int number, boolean confirmedOtherAuthor, Optional<String> laneId, Optional<String> model, Optional<String> effort,
            Optional<AutomationLevel> automation) {}

    record TaskLink(String workspaceId, String taskId) {}
}
