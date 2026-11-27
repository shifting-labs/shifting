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
package io.github.shiftinglabs.shifting.app.companion;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Optional;

import static java.util.Objects.requireNonNull;

@RestController
@RequestMapping("/agent/companion/read/workspaces/{workspaceID}/tasks")
public class CompanionTaskController
{
    private final CompanionPairingService pairing;
    private final CompanionTaskReader tasks;
    private final CompanionTaskTurnReader turns;

    public CompanionTaskController(CompanionPairingService pairing, CompanionTaskReader tasks, CompanionTaskTurnReader turns)
    {
        this.pairing = requireNonNull(pairing, "pairing is null");
        this.tasks = requireNonNull(tasks, "tasks is null");
        this.turns = requireNonNull(turns, "turns is null");
    }

    @GetMapping("/{taskID}")
    public CompanionTaskContract.Detail detail(@PathVariable("workspaceID") String workspaceId, @PathVariable("taskID") String taskId)
    {
        pairing.requirePaired();
        return tasks.detail(workspaceId, taskId);
    }

    @GetMapping("/{taskID}/turns")
    public CompanionTaskTurnContract.Turns turns(@PathVariable("workspaceID") String workspaceId, @PathVariable("taskID") String taskId,
            @RequestParam("before") Optional<String> before)
    {
        pairing.requirePaired();
        return turns.turns(workspaceId, taskId, before);
    }

    @GetMapping("/{taskID}/turns/{turnID}/file")
    public CompanionTaskTurnContract.TurnFile file(@PathVariable("workspaceID") String workspaceId, @PathVariable("taskID") String taskId,
            @PathVariable("turnID") String turnId, @RequestParam("path") String path)
    {
        pairing.requirePaired();
        return turns.file(workspaceId, taskId, turnId, path);
    }

    @GetMapping("/{taskID}/turns/{turnID}/steps/{step}")
    public CompanionTaskTurnContract.StepDetail step(@PathVariable("workspaceID") String workspaceId, @PathVariable("taskID") String taskId,
            @PathVariable("turnID") String turnId, @PathVariable("step") long step)
    {
        pairing.requirePaired();
        return turns.step(workspaceId, taskId, turnId, step);
    }
}
