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
package io.github.shiftinglabs.shifting.agent.core;

import com.google.common.collect.ImmutableList;

import java.util.List;

/**
 * What an agent gives each of its sessions beside the session's own options. Only Claude has these: commands it runs outside its sandbox,
 * sockets its sandboxed commands may reach, and the rules of its own auto-mode reviewer. Codex ignores them.
 *
 * @param unsandboxedCommands command patterns Claude runs outside its sandbox, such as {@code mvn *}
 * @param unixSockets sockets sandboxed commands may connect to, such as Docker's
 * @param reviewerContext what Claude's auto-mode reviewer is told about the session, besides its defaults
 * @param reviewerRules what Claude's auto-mode reviewer must refuse, besides its defaults; empty leaves auto mode off
 * @param reviewSandboxedCommands whether that reviewer checks even sandboxed commands
 */
public record AgentSetup(List<String> unsandboxedCommands, List<String> unixSockets, List<String> reviewerContext, List<String> reviewerRules,
        boolean reviewSandboxedCommands)
{
    public static final AgentSetup NONE = new AgentSetup(ImmutableList.of(), ImmutableList.of(), ImmutableList.of(), ImmutableList.of(), false);

    public AgentSetup
    {
        unsandboxedCommands = ImmutableList.copyOf(unsandboxedCommands);
        unixSockets = ImmutableList.copyOf(unixSockets);
        reviewerContext = ImmutableList.copyOf(reviewerContext);
        reviewerRules = ImmutableList.copyOf(reviewerRules);
    }
}
