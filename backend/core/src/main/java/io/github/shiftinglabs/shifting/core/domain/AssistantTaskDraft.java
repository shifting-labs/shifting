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
package io.github.shiftinglabs.shifting.core.domain;

import static io.github.shiftinglabs.shifting.core.domain.Checks.checkText;
import static java.util.Objects.requireNonNull;

/**
 * A task the assistant drafted for the user to look over before it starts: where it runs and the notes it reads before the user's words,
 * which their item carries as its text. Only the user's Start button starts it.
 *
 * @param taskId the id the Start button starts the task under, so a second click finds the task the first one started
 */
public record AssistantTaskDraft(String workspaceId, String repository, String notes, String taskId)
{
    public AssistantTaskDraft
    {
        checkText(workspaceId, "workspaceId");
        checkText(repository, "repository");
        requireNonNull(notes, "notes is null");
        checkText(taskId, "taskId");
    }
}
