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

import io.github.shiftinglabs.shifting.core.domain.CommitEnrichment;
import io.github.shiftinglabs.shifting.core.domain.CommitEnrichmentSnapshot;
import io.github.shiftinglabs.shifting.core.domain.CommitRefreshMetadata;

import java.util.Collection;

public interface CommitHistoryStore
{
    CommitEnrichmentSnapshot findEnrichment(long hostingRepositoryId, Collection<String> shas);

    void upsertEnrichment(Collection<CommitEnrichment> enrichment);

    CommitRefreshMetadata findRefreshMetadata(String workspaceId);

    void saveRefreshMetadata(CommitRefreshMetadata metadata);
}
