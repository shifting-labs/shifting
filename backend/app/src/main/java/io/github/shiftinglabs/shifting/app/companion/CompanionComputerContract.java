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

import com.fasterxml.jackson.annotation.JsonProperty;
import com.google.common.collect.ImmutableList;

import java.util.List;

import static com.google.common.base.Preconditions.checkArgument;
import static io.github.shiftinglabs.shifting.app.companion.CompanionReadBounds.identity;
import static java.util.Objects.requireNonNull;

/** What a Mac tells its account's task host while the account's phones use the server; the host answers their pull request reads with it. */
public final class CompanionComputerContract
{
    static final int MAX_REPOSITORIES = 100;
    static final int MAX_TASKS = 500;

    private CompanionComputerContract() {}

    /** A Mac's watched repositories, and the tasks there that opened a pull request. */
    public record ComputerStatus(int version, List<Repository> repositories, List<Task> tasks)
    {
        public ComputerStatus
        {
            checkArgument(version == 1, "Unsupported computer status version");
            repositories = ImmutableList.copyOf(repositories);
            tasks = ImmutableList.copyOf(tasks);
            checkArgument(repositories.size() <= MAX_REPOSITORIES && tasks.size() <= MAX_TASKS, "Too large a computer status");
        }
    }

    /**
     * One watched repository.
     *
     * @param repository its full name, as owner/name
     */
    public record Repository(@JsonProperty("workspaceID") String workspaceId, String repository, String provider, String serverHost)
    {
        public Repository
        {
            checkArgument(identity(workspaceId) && identity(repository) && identity(provider) && identity(serverHost), "Invalid computer repository");
        }
    }

    /**
     * A task that opened a pull request.
     *
     * @param state {@code OPEN}, {@code COMPLETED} or {@code FAILED}
     */
    public record Task(@JsonProperty("taskID") String taskId, @JsonProperty("workspaceID") String workspaceId, String title, String state, int pullRequestNumber)
    {
        public Task
        {
            // A UUID, as the phone checks a task link's.
            taskId = CompanionRequestContract.uuid(taskId);
            checkArgument(identity(workspaceId) && pullRequestNumber > 0, "Invalid computer task");
            requireNonNull(title, "title is null");
            checkArgument(title.length() <= 2000, "Too long a task title");
            checkArgument(state.equals("OPEN") || state.equals("COMPLETED") || state.equals("FAILED"), "Invalid task state");
        }
    }
}
