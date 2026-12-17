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

import io.github.shiftinglabs.shifting.core.ci.CiAutofixRun;
import io.github.shiftinglabs.shifting.core.discussion.ReviewFixReply;
import io.github.shiftinglabs.shifting.core.domain.IssueTask;
import io.github.shiftinglabs.shifting.core.domain.JiraIssueTask;
import io.github.shiftinglabs.shifting.core.merge.AutoMerge;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Related records for task lists, keyed by task ID. Missing relationships have no entry. */
public interface TaskListDetailsStore
{
    Details read(Set<String> taskIds);

    /** The pull requests of reviews, backports and standalone CI runs, without their diffs, commits or attempts. */
    Map<String, WorkflowPull> workflowPulls(Set<String> taskIds);

    record WorkflowPull(int number, Instant updatedAt) {}

    record Details(Map<String, CiAutofixRun> latestCi, Map<String, List<ReviewFixReply>> reviewFixes, Map<String, AutoMerge> autoMerges,
            Map<String, IssueTask> issues, Map<String, JiraIssueTask> jira, Map<String, String> initialTurns) {}
}
