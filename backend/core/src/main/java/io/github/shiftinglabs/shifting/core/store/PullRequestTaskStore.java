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
package io.github.shiftinglabs.shifting.core.store;

import io.github.shiftinglabs.shifting.core.domain.PullRequestTask;

import java.util.Map;
import java.util.Optional;
import java.util.Set;

public interface PullRequestTaskStore
{
    /** The newest conversation for this PR; earlier conversations keep their own assignment and context. */
    Optional<PullRequestTask> find(String workspaceId, String repo, int number);

    /** All conversations assigned to this pull request, including those preceding the current task. */
    Set<String> taskIds(String workspaceId, String repo, int number);

    Optional<PullRequestTask> findByTaskId(String taskId);

    Map<String, Integer> findAssignedNumbers(String workspaceId, Set<String> taskIds);

    void insert(PullRequestTask assignment);

    /** Rebinds under the task lock only while the previous assignment still matches the accepted operation. */
    boolean reassign(PullRequestTask replacement, Optional<PullRequestTask> expected);
}
