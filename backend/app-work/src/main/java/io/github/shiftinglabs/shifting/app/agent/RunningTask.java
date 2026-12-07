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
 * A navigable task in the sidebar, with a deadline only after its work has settled; the pull request and branch are what its card names.
 *
 * @param agent the product that runs it, as cards name it
 */
/**
 * One sidebar row. {@code expiresAt} is its chain's: a task split from another shares one clock with it. {@code parentId} names the
 * task it was split from when that one is listed too; {@code endedAt} is when its own last turn ended.
 */
public record RunningTask(String id, String workspaceId, String title, String repository, Kind kind, String targetId,
        Status status, Instant startedAt, Optional<Instant> expiresAt, OptionalInt pullRequestNumber, Optional<String> branch, String agent,
        Optional<String> parentId, Optional<Instant> endedAt, Optional<String> model, OptionalInt issueNumber, Optional<String> jiraKey, boolean waiting)
{
    RunningTask withFacts(Optional<String> model, OptionalInt issueNumber, Optional<String> jiraKey, boolean waiting)
    {
        return new RunningTask(id, workspaceId, title, repository, kind, targetId, status, startedAt, expiresAt, pullRequestNumber, branch, agent,
                parentId, endedAt, model, issueNumber, jiraKey, waiting);
    }

    RunningTask inChain(Optional<String> parentId, Optional<Instant> expiresAt)
    {
        return new RunningTask(id, workspaceId, title, repository, kind, targetId, status, startedAt, expiresAt, pullRequestNumber, branch, agent,
                parentId, endedAt, model, issueNumber, jiraKey, waiting);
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
