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
package io.github.shiftinglabs.shifting.app.companion;

import com.fasterxml.jackson.annotation.JsonInclude;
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
     * @param ask approval or question for a pending decision, which its alert names; never the question itself
     * @param question a pending question card's lone question, so the phone can answer before its task read arrives; left out when absent
     * @param approval a pending approval card's command and where it runs, so the phone can answer before its task read arrives; left out when
     * absent
     * @param verdict the sentence the Home card shows, for the unlocked notification; a pending decision's without its question, or a result's,
     * left out when absent
     * @param clearedAt when Home cleared a result, on the Mac or a phone, so the phone takes its notification away; left out until then
     */
    public record Entry(String id, String kind, @JsonProperty("workspaceID") String workspaceId, @JsonProperty("taskID") String taskId,
            @JsonProperty("turnID") Optional<String> turnId, @JsonProperty("decisionID") Optional<String> decisionId, String title,
            long occurredAt, long revision, String status, long expiresAt, Optional<Long> deadline, Optional<String> ask,
            @JsonInclude(JsonInclude.Include.NON_ABSENT) Optional<Question> question, @JsonInclude(JsonInclude.Include.NON_ABSENT) Optional<Approval> approval,
            @JsonInclude(JsonInclude.Include.NON_ABSENT) Optional<String> verdict, @JsonInclude(JsonInclude.Include.NON_ABSENT) Optional<Long> clearedAt) {}

    /**
     * An approval as the phone's decision card shows it, with the task read's command and scope.
     *
     * @param command the command it asks to run, when it runs one
     * @param repository the repository its scope names
     * @param hosts the hosts its scope may reach
     */
    public record Approval(Optional<String> command, Optional<String> repository, List<String> hosts)
    {
        public Approval
        {
            hosts = ImmutableList.copyOf(hosts);
        }
    }

    /**
     * A question as the phone's decision card shows it.
     *
     * @param id the id an answer names, as in the task read
     * @param options the offered answers' labels
     */
    public record Question(String id, String text, List<String> options)
    {
        public Question
        {
            options = ImmutableList.copyOf(options);
        }
    }

    public record Index(List<Entry> entries, boolean truncated)
    {
        public Index
        {
            entries = ImmutableList.copyOf(entries);
        }
    }
}
