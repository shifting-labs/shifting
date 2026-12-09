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
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.AgentUnavailableException;
import io.github.shiftinglabs.shifting.app.mcp.McpLanes;
import io.github.shiftinglabs.shifting.app.mcp.McpSignedIn;
import io.github.shiftinglabs.shifting.app.service.InMemoryAppSettingsStore;
import io.github.shiftinglabs.shifting.app.service.settings.AgentModelSetting;
import io.github.shiftinglabs.shifting.app.service.settings.AgentModelType;
import io.github.shiftinglabs.shifting.app.service.settings.ModelSettingsService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TestSlackAccount
{
    private static final AgentLaneId CLAUDE = new AgentLaneId("claude");

    private final SlackServer server = mock(SlackServer.class);
    private final SlackTurns turns = mock(SlackTurns.class);
    private final McpLanes mcpLanes = mock(McpLanes.class);
    private final ModelSettingsService models = mock(ModelSettingsService.class);
    private final InMemoryAppSettingsStore settings = new InMemoryAppSettingsStore();
    private final SlackAccount account = new SlackAccount(server, turns, mcpLanes, models, settings);

    @BeforeEach
    void setUp()
    {
        when(server.id()).thenReturn(Optional.of("slack-1"));
        when(turns.lane()).thenReturn(CLAUDE);
        when(models.agentModel(AgentModelType.MESSAGES, Optional.empty()))
                .thenReturn(new AgentModelSetting(AgentModelType.MESSAGES, false, "claude", "Claude", "haiku", "Haiku", Optional.empty()));
    }

    @Test
    void showsTheMessagesAccountBeforeAnySignIn()
    {
        assertThat(account.view()).isEqualTo(new SlackView(Optional.of("slack-1"), "claude", "Claude", true, Optional.empty(), ImmutableList.of()));
    }

    @Test
    void keepsTheProfileItReadAndForgetsItOnSignOut()
    {
        when(turns.run(eq(ImmutableSet.of("slack_read_user_profile")), any(), any(Duration.class)))
                .thenReturn(ImmutableList.of("{\"result\":\"User ID: U0DEMO7\\nReal Name: Sam Rivera\\nOrganization Name: Platform Co\\n\"}"));

        assertThat(account.readProfile().profile()).contains(new SlackProfile("U0DEMO7", "Sam Rivera", "Platform Co"));
        assertThat(account.view().profile()).contains(new SlackProfile("U0DEMO7", "Sam Rivera", "Platform Co"));

        assertThat(account.signOut().profile()).isEmpty();
        verify(mcpLanes).signOut("slack-1", CLAUDE);
    }

    @Test
    void readsTheProfileWhenSlacksSignInFinishesAnywhereInTheApp()
            throws Exception
    {
        when(turns.run(eq(ImmutableSet.of("slack_read_user_profile")), any(), any(Duration.class)))
                .thenReturn(ImmutableList.of("{\"result\":\"User ID: U0DEMO7\\nReal Name: Sam Rivera\\nOrganization Name: Platform Co\\n\"}"));

        account.signedIn(new McpSignedIn("docs-1", CLAUDE));
        account.signedIn(new McpSignedIn("slack-1", CLAUDE));

        verify(turns, timeout(5_000).times(1)).run(any(), any(), any(Duration.class));
        for (int wait = 0; wait < 100 && account.profile().isEmpty(); wait++) {
            Thread.sleep(50);
        }
        assertThat(account.profile()).contains(new SlackProfile("U0DEMO7", "Sam Rivera", "Platform Co"));
    }

    @Test
    void refusesAProfileThatNamesNoOne()
    {
        when(turns.run(any(), any(), any(Duration.class))).thenReturn(ImmutableList.of("{\"result\":\"Error: user_not_found\"}"));

        assertThatThrownBy(account::readProfile).isInstanceOf(AgentUnavailableException.class);
        assertThat(account.profile()).isEmpty();
    }

    @Test
    void savesGroupHandlesAsSlackWritesThem()
    {
        assertThat(account.saveGroups(ImmutableList.of(" Platform-Team ", "@release-crew", "platform-team")).groups()).containsExactly("@platform-team", "@release-crew");
        assertThat(account.groups()).containsExactly("@platform-team", "@release-crew");
        assertThatThrownBy(() -> account.saveGroups(ImmutableList.of("@on call"))).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("@on call");
        assertThat(account.groups()).containsExactly("@platform-team", "@release-crew");
    }
}
