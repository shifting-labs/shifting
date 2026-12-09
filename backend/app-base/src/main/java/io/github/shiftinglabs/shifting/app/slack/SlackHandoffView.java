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
package io.github.shiftinglabs.shifting.app.slack;

import io.github.shiftinglabs.shifting.agent.core.AgentEventPayload;
import io.github.shiftinglabs.shifting.core.domain.SlackHandoff;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Where a Slack card's hand-off stands, read from its task.
 *
 * @param agent the task's agent as Settings names it
 * @param turnId the task's latest turn, whose approvals and question are read by it
 * @param model the model of the task's latest turn, once it runs
 * @param steps the agent's own plan, each step rewritten as "step — result" once done
 * @param approvalId the approval or question that waits on the user, while it needs them
 * @param answer the agent's final answer, once it answered
 * @param reason why the task failed
 * @param endedAt when its latest turn ended
 * @param ticket the Jira ticket the user created from the answer
 * @param replied whether the user wrote in the conversation since handing it off, so the card no longer offers a short reply
 */
public record SlackHandoffView(String taskId, Optional<String> workspaceId, String title, String agent, Optional<String> turnId, Optional<String> model, String repository,
        Optional<String> branch, Status status, List<AgentEventPayload.PlanItem> steps, Optional<String> approvalId, Optional<String> answer,
        Optional<String> reason, List<String> questions, String plan, Optional<String> letThemKnow, Instant at, Optional<Instant> endedAt,
        Optional<SlackHandoff.Ticket> ticket, boolean replied)
{
    public SlackHandoffView withReplied(boolean value)
    {
        return new SlackHandoffView(taskId, workspaceId, title, agent, turnId, model, repository, branch, status, steps, approvalId, answer, reason, questions, plan,
                letThemKnow, at, endedAt, ticket, value);
    }

    public enum Status
    {
        STARTING,
        RUNNING,
        NEEDS_YOU,
        ANSWERED,
        STOPPED,
        FAILED
    }
}
