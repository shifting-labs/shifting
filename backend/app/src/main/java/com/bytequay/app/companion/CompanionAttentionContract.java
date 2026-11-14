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
package com.bytequay.app.companion;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.google.common.collect.ImmutableList;

import java.util.List;
import java.util.Optional;

public final class CompanionAttentionContract
{
    private CompanionAttentionContract() {}

    /**
     * One decision or result the phone lists.
     *
     * @param ask approval or question for a pending decision, which its alert names; the question itself stays on the Mac
     */
    public record Entry(String id, String kind, @JsonProperty("workspaceID") String workspaceId, @JsonProperty("taskID") String taskId,
            @JsonProperty("turnID") Optional<String> turnId, @JsonProperty("decisionID") Optional<String> decisionId, String title,
            long occurredAt, long revision, String status, long expiresAt, Optional<Long> deadline, Optional<String> ask) {}

    public record Index(List<Entry> entries, boolean truncated)
    {
        public Index
        {
            entries = ImmutableList.copyOf(entries);
        }
    }
}
