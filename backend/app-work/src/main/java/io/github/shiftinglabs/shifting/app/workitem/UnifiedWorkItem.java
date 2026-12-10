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

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.core.domain.GoalItem;
import io.github.shiftinglabs.shifting.core.hosting.HostingProvider;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * A local item or a cached external request, with the same identity once development or publication links them.
 *
 * @param workspaceId the workspace that owns the work, or that a ticket is assigned to; empty for a ticket no workspace has yet
 * @param repositories the repositories the work touches: its issue's and linked pull requests', else its workspace's
 * @param provider who hosts an issue: GitHub or GitLab
 */
public record UnifiedWorkItem(String id, Source source, String title, String description, String status, boolean closed,
        Instant updatedAt, Optional<GoalItem> reference, Optional<WorkItemView> work, Optional<String> workspaceId, List<String> repositories,
        Optional<HostingProvider> provider)
{
    public UnifiedWorkItem
    {
        repositories = ImmutableList.copyOf(repositories);
    }

    public enum Source { LOCAL, ISSUE, JIRA }
}
