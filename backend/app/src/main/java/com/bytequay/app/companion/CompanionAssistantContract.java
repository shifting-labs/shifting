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

/** Bounded Assistant display facts; the signed read retains the Mac, phone, account, and pairing scope. */
public final class CompanionAssistantContract
{
    private CompanionAssistantContract() {}

    public record Today(int version, long generatedAt, String day, String state, boolean enabled, Optional<Long> agendaGeneratedAt,
            Optional<String> summary, Optional<String> failure, List<TodayItem> items, List<Attention> attention, boolean truncated)
    {
        public Today
        {
            items = ImmutableList.copyOf(items);
            attention = ImmutableList.copyOf(attention);
        }
    }

    public record TodayItem(String id, String title, String action, String reason, String status, Optional<String> doneText, Optional<Reference> reference,
            boolean truncated) {}

    public record Attention(String id, String title, String message, String state, long occurredAt, Optional<Long> expiresAt, Optional<Reference> reference,
            boolean truncated) {}

    public record Reference(String kind, @JsonProperty("workspaceID") String workspaceId, @JsonProperty("hostingAccountID") Optional<Long> hostingAccountId,
            @JsonProperty("hostingRepositoryID") Optional<Long> hostingRepositoryId, @JsonProperty("taskID") Optional<String> taskId,
            @JsonProperty("workItemID") Optional<String> workItemId, Optional<Integer> number, String title, Optional<String> state) {}

    public record Proposal(String kind, String body, Optional<String> repository, @JsonProperty("workspaceID") Optional<String> workspaceId,
            @JsonProperty("workItemID") Optional<String> workItemId, boolean truncated) {}

    public record Result(String operation, String outcome, Optional<String> detail) {}

    public record Report(String state, Optional<String> assessment, Optional<String> outcome, Optional<String> offer,
            @JsonProperty("sourceTurnID") Optional<String> sourceTurnId) {}
}
