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
package io.github.shiftinglabs.shifting.app.agent;

import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;

import java.time.Instant;
import java.util.Optional;
import java.util.OptionalInt;

/**
 * A navigable task in the sidebar. Split tasks and tasks on the same pull request share the deadline for staying in Working
 * ({@code expiresAt}), which only the user's changes and the agents' runs move, and the last activity of any kind ({@code activeAt}),
 * an open or someone else's update included. {@code endedAt} always names the task's own last finish for its unread dot. What started it is its
 * issue, its Jira ticket, the Slack thread handed to it ({@code slack}, the Assistant's one line on what it does) or the user's words
 * in Home ({@code home}).
 */
public record RunningTask(String id, String workspaceId, String title, String repository, Kind kind, String targetId,
        Status status, Instant startedAt, Optional<Instant> expiresAt, OptionalInt pullRequestNumber, Optional<String> branch, String agent,
        Optional<String> parentId, Optional<Instant> endedAt, Optional<String> model, OptionalInt issueNumber, Optional<String> jiraKey, Optional<String> slack,
        Optional<String> home, boolean waiting, Optional<String> pullRequestTitle, Optional<Instant> activeAt)
{
    RunningTask withFacts(Optional<String> parentId, Optional<Instant> expiresAt, Optional<String> model, OptionalInt issueNumber, Optional<String> jiraKey,
            Optional<String> slack, Optional<String> home, boolean waiting, Optional<String> pullRequestTitle, Instant activeAt)
    {
        return new RunningTask(id, workspaceId, title, repository, kind, targetId, status, startedAt, expiresAt, pullRequestNumber, branch, agent,
                parentId, endedAt, model, issueNumber, jiraKey, slack, home, waiting, pullRequestTitle, Optional.of(activeAt));
    }

    public static String agent(AgentLaneId lane)
    {
        if (lane.usesAntigravity()) {
            return "Antigravity";
        }
        return lane.usesClaude() ? "Claude" : lane.usesDeepSeekKey() ? "DeepSeek" : "Codex";
    }

    public enum Kind { TASK, REVIEW, CHERRY_PICK, CI_FIX }

    public enum Status { RUNNING, WAITING, COMPLETED, FAILED, STOPPED, BLOCKED }
}
