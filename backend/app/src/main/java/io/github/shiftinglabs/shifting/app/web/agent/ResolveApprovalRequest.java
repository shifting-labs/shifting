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
package io.github.shiftinglabs.shifting.app.web.agent;

import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.shifting.agent.core.ApprovalDecision;
import io.github.shiftinglabs.shifting.agent.core.ApprovalId;
import io.github.shiftinglabs.shifting.agent.core.ResolveApprovalCommand;

import java.util.Map;

import static com.google.common.base.Preconditions.checkArgument;

public record ResolveApprovalRequest(
        ApprovalDecision.Decision decision,
        Boolean forTask,
        /** What the user answered a question tool with, keyed by question. */
        Map<String, String> answers)
{
    public ResolveApprovalCommand command(String approvalId)
    {
        checkArgument(decision != null, "decision is null");
        Map<String, String> answered = answers == null ? ImmutableMap.of() : ImmutableMap.copyOf(answers);
        return new ResolveApprovalCommand(ApprovalId.valueOf(approvalId), decision, Boolean.TRUE.equals(forTask), answered);
    }
}
