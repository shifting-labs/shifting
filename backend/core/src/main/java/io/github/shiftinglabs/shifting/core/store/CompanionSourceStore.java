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

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.core.domain.CompanionSourceDeletion;
import io.github.shiftinglabs.shifting.core.domain.CompanionSourceRevision;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static com.google.common.base.Preconditions.checkArgument;

public interface CompanionSourceStore
{
    CompanionSourceRevision current();

    /** Persists each proposed lease before handing it to the cloud writer. */
    List<CompanionSourceDeletion> awaitingPublication(String accountScope, long now, int limit);

    int acknowledge(String accountScope, List<Publication> publications, long now);

    /** Absent until every retained deletion is confirmed for this account. */
    Optional<Checkpoint> checkpoint(String accountScope);

    /** Drops markers a retention past their deletion or confirmation once no cloud lease holds them; a phone missing one rebuilds. */
    void prune(long now);

    boolean deletedAfter(CompanionSourceDeletion.Kind kind, String sourceId, long createdAt);

    record Publication(UUID id, long revision, long issuedAt, long expiresAt) {}

    record Checkpoint(CompanionSourceRevision source, List<CompanionSourceDeletion> recent)
    {
        public Checkpoint
        {
            recent = ImmutableList.copyOf(recent);
            checkArgument(recent.size() <= 32, "Too many recent deletions");
        }
    }
}
