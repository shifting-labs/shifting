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
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TestSessionRefs
{
    @Test
    void aSavedConversationRoundTripsThroughTheAgentApi()
    {
        AgentSessionRef saved = new AgentSessionRef(AgentLaneId.CLAUDE_CLI, 1, "a1b2:c3");

        SessionRef api = SessionRefs.api(saved);

        assertThat(api).isEqualTo(new SessionRef("claude", "1:a1b2:c3"));
        assertThat(SessionRefs.saved(AgentLaneId.CLAUDE_CLI, api)).isEqualTo(saved);
    }

    @Test
    void refusesAnotherProvidersConversation()
    {
        assertThatThrownBy(() -> SessionRefs.saved(AgentLaneId.CODEX_CLI, new SessionRef("claude", "1:thread")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> SessionRefs.saved(AgentLaneId.CODEX_CLI, new SessionRef("codex", "thread")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void antigravityReferencesUseTheirOwnProviderAndToolContract()
    {
        AgentSessionRef saved = new AgentSessionRef(AgentLaneId.ANTIGRAVITY_CLI, 1, "conversation");
        SessionRef api = SessionRefs.api(saved);
        assertThat(api).isEqualTo(new SessionRef("antigravity", "1:conversation"));
        assertThat(SessionRefs.saved(AgentLaneId.ANTIGRAVITY_CLI, api)).isEqualTo(saved);
        assertThat(SessionRefs.usesLegacyCodexTools(saved)).isFalse();
        assertThat(SessionRefs.usesLegacyCodexTools(new AgentSessionRef(AgentLaneId.CODEX_CLI, 1, "conversation"))).isTrue();

        AgentLaneId account = new AgentLaneId(AgentLaneId.ANTIGRAVITY_ACCOUNT_PREFIX + "11111111-1111-4111-8111-111111111111");
        AgentSessionRef accountSaved = new AgentSessionRef(account, 1, "conversation");
        assertThat(SessionRefs.api(accountSaved)).isEqualTo(api);
        assertThat(SessionRefs.saved(account, api)).isEqualTo(accountSaved);
        assertThat(SessionRefs.usesLegacyCodexTools(accountSaved)).isFalse();
    }
}
