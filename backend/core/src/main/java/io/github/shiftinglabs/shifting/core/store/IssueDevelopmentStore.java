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

import io.github.shiftinglabs.shifting.core.domain.IssueEpic;
import io.github.shiftinglabs.shifting.core.domain.IssueTask;

import java.util.Collection;
import java.util.Map;
import java.util.Optional;

public interface IssueDevelopmentStore
{
    Optional<IssueEpic> findEpic(String host, long issueId);

    /** {@link #findEpic} for several issues of one host, keyed by issue id. */
    Map<Long, IssueEpic> findEpics(String host, Collection<Long> issueIds);

    void saveEpic(IssueEpic epic);

    /** The issue's current attempt; an attempt another one replaced is found only by its task. */
    Optional<IssueTask> findTask(String host, long issueId);

    /** {@link #findTask} for several issues of one host, keyed by issue id. */
    Map<Long, IssueTask> findTasks(String host, Collection<Long> issueIds);

    Optional<IssueTask> findByTaskId(String taskId);

    void insertTask(IssueTask task);

    /** Moves an attempt off its issue, so the next attempt becomes the issue's task; the retired one keeps its source. */
    void retireTask(String taskId);
}
