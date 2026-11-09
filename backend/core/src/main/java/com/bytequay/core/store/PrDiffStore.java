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
package com.bytequay.core.store;

import com.bytequay.core.domain.DiffFileContent;
import com.bytequay.core.domain.PrDiffEtags;
import com.bytequay.core.domain.PrDiffFileSummary;
import com.bytequay.core.domain.PrDiffPatch;
import com.bytequay.core.domain.StoredPrDiff;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;

public interface PrDiffStore
{
    Optional<StoredPrDiff> find(long prId, String baseSha, String headSha);

    /** Metadata only from the default artifact at the exact coordinates; offset >= 0, limit <= 51. */
    List<PrDiffFileSummary> defaultFiles(long prId, String baseSha, String headSha, int offset, int limit);

    /** Exact provider path in the matching cached diff, never a local filesystem read. */
    Optional<PrDiffPatch> defaultPatch(long prId, String baseSha, String headSha, String path);

    void save(long prId, String baseSha, String headSha, StoredPrDiff diff);

    /** Whether the default diff was validated at these commit coordinates; reads three columns, not the diff. */
    boolean defaultDiffValidated(long prId, String baseSha, String headSha);

    /** Successful validation time at these exact coordinates, without hydrating the diff. */
    Optional<Instant> defaultValidatedAt(long prId, String baseSha, String headSha);

    /** The ETags stored alongside the default diff, or none when it was never fetched conditionally. */
    PrDiffEtags findDefaultEtags(long prId);

    /** Replaces the default diff and the ETags that will validate it next time. */
    void saveDefault(long prId, StoredPrDiff diff, PrDiffEtags etags);

    void saveFileContent(long prId, String baseSha, String headSha, String path, DiffFileContent content);

    /** Stores a default-diff body only while the artifact still has the coordinates that were fetched. */
    boolean saveDefaultFileContent(long prId, String baseSha, String headSha, String path, DiffFileContent content);

    void deleteByPrIds(Set<Long> prIds);
}
