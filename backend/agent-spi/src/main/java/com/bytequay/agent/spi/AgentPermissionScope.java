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
package com.bytequay.agent.spi;

import static java.util.Objects.requireNonNull;

/**
 * Provider-independent permissions selected for one task session.
 *
 * @param network whether sandboxed commands may use the network, as a build that downloads dependencies does
 * @param webSearch whether the agent may search and fetch the web with its own tools, apart from its commands' network
 * @param noSubagents whether the agent must work alone, starting no subagents
 */
public record AgentPermissionScope(
        AgentPermissionPolicy policy, SessionAccess access, boolean review, boolean publicationProtected, boolean network, boolean webSearch, boolean noSubagents)
{
    public AgentPermissionScope(AgentPermissionPolicy policy, SessionAccess access, boolean review)
    {
        this(policy, access, review, false);
    }

    /** A scope with every setting the session must be given off; ByteQuay turns on the ones a session gets. */
    public AgentPermissionScope(AgentPermissionPolicy policy, SessionAccess access, boolean review, boolean publicationProtected)
    {
        this(policy, access, review, publicationProtected, false, false, false);
    }

    public AgentPermissionScope
    {
        requireNonNull(policy, "policy is null");
        requireNonNull(access, "access is null");
    }

    /** Attended development may use Git and GitHub commands under the shared authorization rules. */
    public boolean githubCommands()
    {
        return remoteReads() && !review;
    }

    /** Attended sessions that own a worktree may read remotes. */
    public boolean remoteReads()
    {
        return policy == AgentPermissionPolicy.AUTO && !access.restricted() && !publicationProtected;
    }

    public AgentPermissionScope withNetwork(boolean network)
    {
        return new AgentPermissionScope(policy, access, review, publicationProtected, network, webSearch, noSubagents);
    }

    public AgentPermissionScope withWebSearch(boolean webSearch)
    {
        return new AgentPermissionScope(policy, access, review, publicationProtected, network, webSearch, noSubagents);
    }

    public AgentPermissionScope withNoSubagents(boolean noSubagents)
    {
        return new AgentPermissionScope(policy, access, review, publicationProtected, network, webSearch, noSubagents);
    }

    /** Private review can read remotes but cannot write to them. */
    public boolean reviewReads()
    {
        return review && remoteReads();
    }

    /** CI repair and cherry-pick normally run without an attending user. */
    public boolean unattended()
    {
        return policy.unattended();
    }
}
