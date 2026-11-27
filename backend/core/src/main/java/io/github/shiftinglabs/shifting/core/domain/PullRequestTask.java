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

import java.util.Locale;

import static com.google.common.base.Preconditions.checkArgument;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkText;
import static java.util.Objects.requireNonNull;

/** A task's assigned PR and retained context, independent of cached PR retention. */
public record PullRequestTask(String taskId, String workspaceId, String repo, int number, String initialContext)
{
    public PullRequestTask
    {
        requireNonNull(repo, "repo is null");
        checkText(taskId, "taskId");
        checkText(workspaceId, "workspaceId");
        checkText(initialContext, "initialContext");
        checkArgument(repo.matches("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+") && number > 0, "invalid pull request");
        repo = repo.toLowerCase(Locale.ROOT);
    }
}
