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
package io.github.shiftinglabs.shifting.app.workitem;

import io.github.shiftinglabs.shifting.core.domain.GoalItemKind;
import io.github.shiftinglabs.shifting.core.domain.WorkItem;
import io.github.shiftinglabs.shifting.core.store.WorkItemStore;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import static com.google.common.collect.ImmutableList.toImmutableList;

final class InMemoryWorkItemStore
        implements WorkItemStore
{
    private final Map<String, WorkItem> items = new LinkedHashMap<>();

    @Override
    public List<WorkItem> list(String workspaceId)
    {
        return items.values().stream().filter(item -> item.workspaceId().equals(workspaceId)).collect(toImmutableList());
    }

    @Override
    public List<WorkItem> recent(String workspaceId, int limit)
    {
        return list(workspaceId).stream().sorted(Comparator.comparing(WorkItem::updatedAt).reversed().thenComparing(WorkItem::id))
                .limit(limit).collect(toImmutableList());
    }

    @Override
    public boolean hasEpicMember(String workspaceId, String epicId)
    {
        return items.values().stream().anyMatch(item -> item.workspaceId().equals(workspaceId) && item.epicId().filter(epicId::equals).isPresent());
    }

    @Override
    public List<WorkItem> openForPullRequest(String workspaceId, String pullRequestKey)
    {
        return list(workspaceId).stream().filter(item -> item.state() != WorkItem.State.DONE && item.state() != WorkItem.State.DROPPED)
                .filter(item -> item.links().stream().anyMatch(link -> link.reference().kind() == GoalItemKind.PULL_REQUEST
                        && link.reference().key().equalsIgnoreCase(pullRequestKey)))
                .collect(toImmutableList());
    }

    @Override
    public List<WorkItem> linkingRepository(String repository)
    {
        return items.values().stream().filter(item -> item.links().stream().anyMatch(link -> link.reference().kind() == GoalItemKind.PULL_REQUEST
                && link.reference().key().toLowerCase(Locale.ROOT).startsWith(repository.toLowerCase(Locale.ROOT) + "#"))).collect(toImmutableList());
    }

    @Override
    public Optional<WorkItem> find(String id)
    {
        return Optional.ofNullable(items.get(id));
    }

    @Override
    public Optional<WorkItem> findByIdentity(String identity)
    {
        return items.values().stream().filter(item -> item.links().stream().anyMatch(link -> link.identity().equals(identity))).findFirst();
    }

    @Override
    public void insert(WorkItem item)
    {
        items.put(item.id(), item);
    }

    @Override
    public boolean update(WorkItem item, long expectedRevision)
    {
        if (items.get(item.id()).revision() != expectedRevision) {
            return false;
        }
        items.put(item.id(), item);
        return true;
    }
}
