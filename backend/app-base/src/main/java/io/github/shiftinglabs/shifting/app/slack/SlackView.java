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

import com.google.common.collect.ImmutableList;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static java.util.Objects.requireNonNull;

/**
 * Slack as Settings shows it. Whether each Slack workspace is signed in comes from its MCP server's own status for its agent's account.
 *
 * @param laneId the Messages model's agent account, which every Slack workspace uses until the user chooses another
 * @param laneLabel that account's name
 * @param claude whether that account is a Claude one, the only kind that signs in to Slack for now
 * @param shown whether Shifting shows Slack; hidden, it checks nothing and shows no Slack outside Settings, but keeps every sign-in
 * @param workspaces one per Slack MCP server; none until the user adds Slack
 * @param checkedAt when the reader last checked Slack
 */
public record SlackView(String laneId, String laneLabel, boolean claude, boolean shown, List<Workspace> workspaces, Optional<Instant> checkedAt)
{
    public SlackView
    {
        requireNonNull(laneId, "laneId is null");
        requireNonNull(laneLabel, "laneLabel is null");
        workspaces = ImmutableList.copyOf(workspaces);
        requireNonNull(checkedAt, "checkedAt is null");
    }

    /**
     * One Slack workspace the user signs in to.
     *
     * @param serverId its Slack MCP server
     * @param profile who the user is in it, once read after a sign-in
     * @param groups the group handles that mean the user there, such as {@code @platform-team}
     * @param agent the agent that signs in to it and runs its turns
     * @param on whether Shifting checks it for messages
     * @param codex whether it is reached through the Slack app connected in the Codex app, rather than a sign-in Claude makes here
     */
    public record Workspace(String serverId, Optional<SlackProfile> profile, List<String> groups, Agent agent, boolean on, boolean codex)
    {
        public Workspace
        {
            requireNonNull(serverId, "serverId is null");
            requireNonNull(profile, "profile is null");
            groups = ImmutableList.copyOf(groups);
            requireNonNull(agent, "agent is null");
        }
    }

    /**
     * The agent a Slack workspace uses.
     *
     * @param laneId its account, as Settings → Models names it
     * @param explicit false while the workspace uses the Messages model
     * @param claude whether the account is a Claude one, the only kind that signs in to Slack for now
     */
    public record Agent(String laneId, String label, String model, String modelLabel, boolean explicit, boolean claude)
    {
        public Agent
        {
            requireNonNull(laneId, "laneId is null");
            requireNonNull(label, "label is null");
            requireNonNull(model, "model is null");
            requireNonNull(modelLabel, "modelLabel is null");
        }
    }
}
