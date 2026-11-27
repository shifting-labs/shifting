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

import io.github.shiftinglabs.shifting.core.domain.CompanionRequest;

import java.util.List;
import java.util.Optional;

public interface CompanionRequestStore
{
    Optional<CompanionRequest> find(String id);

    /** Inserts only; a duplicate identifier cannot overwrite the original authorization. */
    void insert(CompanionRequest request);

    /** Conditional replacement prevents an execution outcome from losing a concurrent Assistant action reservation. */
    boolean replace(CompanionRequest request, long expectedRevision);

    List<CompanionRequest> pending(int limit);

    /** Receipts not yet acknowledged at their revision, and protected ones whose cloud lease ends before the given time. */
    List<CompanionRequest> awaitingPublication(List<String> grantIds, long protectedLeaseExpiresAt, int limit);

    List<CompanionRequest> unresolvedAfter(String id, int limit);

    /** Requests admitted but not yet settled; uncertain outcomes are excluded so they never block new work. */
    long countActive();

    void deleteSettledBefore(long updatedBefore, long now);

    /** Removes every request, protected or not, unchanged since the given time. */
    void deleteChangedBefore(long updatedBefore);
}
