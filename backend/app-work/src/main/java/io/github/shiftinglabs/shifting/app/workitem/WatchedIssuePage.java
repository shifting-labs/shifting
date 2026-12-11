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
import io.github.shiftinglabs.shifting.core.domain.RepositoryIssue;
import io.github.shiftinglabs.shifting.core.domain.Workspace;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static java.util.Objects.requireNonNull;

/** One page of the stored open issues of every watched repository a provider hosts; `syncedAt` is the oldest of their last full syncs. */
public record WatchedIssuePage(List<Row> issues, int page, long totalIssues, boolean hasMore, Optional<Instant> syncedAt)
{
    public WatchedIssuePage
    {
        issues = ImmutableList.copyOf(issues);
        requireNonNull(syncedAt, "syncedAt is null");
    }

    /** An issue and the workspace that watches its repository. */
    public record Row(Workspace workspace, RepositoryIssue issue)
    {
        public Row
        {
            requireNonNull(workspace, "workspace is null");
            requireNonNull(issue, "issue is null");
        }
    }
}
