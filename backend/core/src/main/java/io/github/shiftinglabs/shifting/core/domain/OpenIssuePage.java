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

import com.google.common.collect.ImmutableList;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static com.google.common.base.Preconditions.checkArgument;
import static java.util.Objects.requireNonNull;

/** One database-backed page of the stored open issues of several repositories together; `syncedAt` is the oldest of their last full syncs. */
public record OpenIssuePage(List<Row> rows, int page, long totalIssues, boolean hasMore, Optional<Instant> syncedAt)
{
    public OpenIssuePage
    {
        rows = ImmutableList.copyOf(rows);
        checkArgument(page >= 0, "page is negative");
        checkArgument(totalIssues >= 0, "totalIssues is negative");
        requireNonNull(syncedAt, "syncedAt is null");
    }

    public record Row(long repositoryId, RepositoryIssue issue)
    {
        public Row
        {
            requireNonNull(issue, "issue is null");
        }
    }
}
