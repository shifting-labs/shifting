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

import io.github.shiftinglabs.codej.SessionRef;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.AgentSessionRef;

import static com.google.common.base.Preconditions.checkArgument;

/**
 * Turns a saved conversation into the agent API's {@link SessionRef} and back. Shifting saves the lane, the conversation's
 * contract version and the provider's value; the agent API names the same conversation by its provider and
 * {@code "<contract version>:<provider value>"}.
 */
public final class SessionRefs
{
    private SessionRefs() {}

    public static SessionRef api(AgentSessionRef saved)
    {
        return new SessionRef(provider(saved.laneId()), saved.contractVersion() + ":" + saved.providerValue());
    }

    /**
     * @throws IllegalArgumentException when {@code ref} is another provider's, or not a conversation the agent API made
     */
    public static AgentSessionRef saved(AgentLaneId lane, SessionRef ref)
    {
        checkArgument(ref.provider().equals(provider(lane)), "This conversation belongs to %s, not %s", ref.provider(), provider(lane));
        int separator = ref.id().indexOf(':');
        checkArgument(separator > 0, "Not a conversation of the agent API: %s", ref.id());
        try {
            return new AgentSessionRef(lane, Integer.parseInt(ref.id().substring(0, separator)), ref.id().substring(separator + 1));
        }
        catch (NumberFormatException failure) {
            throw new IllegalArgumentException("Not a conversation of the agent API: " + ref.id(), failure);
        }
    }

    public static boolean usesLegacyCodexTools(AgentSessionRef reference)
    {
        return reference.contractVersion() == 1 && provider(reference.laneId()).equals("codex");
    }

    private static String provider(AgentLaneId lane)
    {
        if (lane.usesAntigravity()) {
            return AgentLaneId.ANTIGRAVITY_CLI.value();
        }
        return lane.usesClaude() ? "claude" : "codex";
    }
}
