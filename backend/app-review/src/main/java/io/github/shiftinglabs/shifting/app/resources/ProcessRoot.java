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
package io.github.shiftinglabs.shifting.app.resources;

import static com.google.common.base.Preconditions.checkArgument;
import static java.util.Objects.requireNonNull;

/**
 * A process the backend knows belongs to a task. Everything below it in the process tree belongs to the same task.
 *
 * @param pid the process id
 * @param taskId the task it works for
 * @param role an editor server, or other work: the agent and the commands the backend runs in the task's worktree
 */
public record ProcessRoot(long pid, String taskId, Role role)
{
    public ProcessRoot
    {
        checkArgument(pid > 0, "pid is not positive");
        requireNonNull(taskId, "taskId is null");
        requireNonNull(role, "role is null");
    }

    public enum Role
    {
        EDITOR,
        AGENT,
    }
}
