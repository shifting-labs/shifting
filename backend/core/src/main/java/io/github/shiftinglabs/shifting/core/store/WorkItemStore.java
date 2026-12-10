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

import io.github.shiftinglabs.shifting.core.domain.WorkItem;

import java.util.List;
import java.util.Optional;

public interface WorkItemStore
{
    List<WorkItem> list(String workspaceId);

    List<WorkItem> openForPullRequest(String workspaceId, String pullRequestKey);

    /** Work of any workspace that links a pull request of this repository. */
    List<WorkItem> linkingRepository(String repository);

    /** Most recently updated items in one workspace, limited before their histories are decoded. */
    List<WorkItem> recent(String workspaceId, int limit);

    Optional<WorkItem> find(String id);

    Optional<WorkItem> findByIdentity(String identity);

    boolean hasEpicMember(String workspaceId, String epicId);

    void insert(WorkItem item);

    /** Atomically replaces the expected revision and reserves new source/task identities. */
    boolean update(WorkItem item, long expectedRevision);
}
