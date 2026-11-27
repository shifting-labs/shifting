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
package io.github.shiftinglabs.shifting.agent.core.store;

import io.github.shiftinglabs.shifting.agent.core.AgentAttention;

import java.time.Instant;
import java.util.List;
import java.util.Set;

/** Bounded metadata queries; source bodies must not be materialized to build an attention index. */
public interface AgentAttentionStore
{
    List<AgentAttention> decisions(Set<String> workspaceIds, Instant pendingSince, Instant retainedSince, int limit);

    List<AgentAttention> results(Set<String> workspaceIds, Instant retainedSince, int limit);

    /** The requests the user allowed or answered at or after {@code since}, oldest first; one a rule allowed is not their answer. */
    List<AgentAttention> answered(Set<String> workspaceIds, Instant since);
}
