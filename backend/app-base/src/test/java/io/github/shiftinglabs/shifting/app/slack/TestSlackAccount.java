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
import io.github.shiftinglabs.shifting.core.store.SlackMessageStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TestSlackAccount
{
    private static final AgentLaneId CLAUDE = new AgentLaneId("claude");
    private static final SlackProfile SAM = new SlackProfile("U0DEMO7", "Sam Rivera", "Platform Co");

    private final SlackServer server = mock(SlackServer.class);
    private final SlackTurns turns = mock(SlackTurns.class);
    private final McpLanes mcpLanes = mock(McpLanes.class);
    private final ModelSettingsService models = mock(ModelSettingsService.class);
    private final InMemoryAppSettingsStore settings = new InMemoryAppSettingsStore();
    private final SlackMessageStore messages = mock(SlackMessageStore.class);
    private final SlackAgents agents = new SlackAgents(models, settings);
    private final SlackChannels channels = mock(SlackChannels.class);
    private final SlackAccount account = new SlackAccount(server, turns, mcpLanes, models, settings, messages, agents, channels);

    @BeforeEach
    void setUp()
    {
        when(server.ids()).thenReturn(ImmutableList.of("slack-1"));
        when(turns.lane(any())).thenReturn(CLAUDE);
        when(models.agentModel(AgentModelType.MESSAGES, Optional.empty()))
                .thenReturn(new AgentModelSetting(AgentModelType.MESSAGES, false, "claude", "Claude", "haiku", "Haiku", Optional.empty()));
    }

    @Test
    void showsTheMessagesAccountBeforeAnySignIn()
    {
        assertThat(account.view())
                .isEqualTo(new SlackView("claude", "Claude", true, true, ImmutableList.of(workspace("slack-1", Optional.empty(), ImmutableList.of())), Optional.empty()));
    }

    @Test
    void keepsTheProfileItReadAndForgetsItOnSignOutButKeepsTheWorkspace()
    {
        profileReads("slack-1", "U0DEMO7", "Platform Co");
        account.saveGroups("slack-1", ImmutableList.of("@platform-team"));
        settings.put(SlackReader.cursorsKey("slack-1"), "{\"searches\":{\"mention\":1796725200}}");

        assertThat(account.readProfile("slack-1").workspaces().getFirst().profile()).contains(SAM);
        assertThat(account.view().workspaces().getFirst().profile()).contains(SAM);

        assertThat(account.signOut("slack-1").workspaces()).containsExactly(workspace("slack-1", Optional.empty(), ImmutableList.of("@platform-team")));
        verify(mcpLanes).signOut("slack-1", CLAUDE);
        verify(server, never()).remove(any());
        verify(messages, never()).deleteServer(any());
        assertThat(settings.get(SlackReader.cursorsKey("slack-1"))).isEmpty();
    }

    @Test
    void addsACodexWorkspaceOnACodexAccountThatReachesNoOtherAndRemovesItWithoutAnMcpSignOut()
    {
        SlackAgents.Choice codex = new SlackAgents.Choice("codex-account-1", "gpt-5.5");
        when(models.described(AgentModelType.MESSAGES, "codex-account-1", "gpt-5.5"))
                .thenReturn(new AgentModelSetting(AgentModelType.MESSAGES, true, "codex-account-1", "Codex", "gpt-5.5", "GPT-5.5", Optional.empty()));
        when(server.addCodex()).thenReturn("codex-slack-1");

        assertThatThrownBy(() -> account.addCodex(new SlackAgents.Choice("claude", "haiku"))).hasMessageContaining("Codex account");
        account.addCodex(codex);
        when(server.ids()).thenReturn(ImmutableList.of("slack-1", "codex-slack-1"));
        when(server.codex("codex-slack-1")).thenReturn(true);

        assertThat(account.view().workspaces().get(1).codex()).isTrue();
        assertThat(account.view().workspaces().get(1).agent().laneId()).isEqualTo("codex-account-1");
        assertThatThrownBy(() -> account.addCodex(codex)).hasMessageContaining("already reaches");
        assertThatThrownBy(() -> account.chooseAgent("codex-slack-1", Optional.empty())).hasMessageContaining("Codex account");
        assertThatThrownBy(() -> account.chooseAgent("slack-1", Optional.of(codex))).hasMessageContaining("Claude");
        assertThatThrownBy(() -> account.signOut("codex-slack-1")).hasMessageContaining("Codex app");

        account.remove("codex-slack-1");
        verify(server).remove("codex-slack-1");
        verify(mcpLanes, never()).signOutEverywhere(any());
    }

    @Test
    void keepsEachWorkspacesProfileAndGroupsApart()
    {
        when(server.ids()).thenReturn(ImmutableList.of("slack-1", "slack-2"));
        profileReads("slack-1", "U0DEMO7", "Platform Co");
        profileReads("slack-2", "U0OTHER", "Partner Co");

        account.readProfile("slack-1");
        account.readProfile("slack-2");
        account.saveGroups("slack-2", ImmutableList.of("@partner-team"));

        assertThat(account.profiles().keySet()).containsExactly("slack-1", "slack-2");
        assertThat(account.view().workspaces()).containsExactly(
                workspace("slack-1", Optional.of(SAM), ImmutableList.of()),
                workspace("slack-2", Optional.of(new SlackProfile("U0OTHER", "Sam Rivera", "Partner Co")), ImmutableList.of("@partner-team")));
    }

    @Test
    void removingAWorkspaceDropsItAndWhatWasKeptForIt()
    {
        when(server.ids()).thenReturn(ImmutableList.of("slack-1", "slack-2"));
        profileReads("slack-2", "U0OTHER", "Partner Co");
        account.readProfile("slack-2");
        account.saveGroups("slack-2", ImmutableList.of("@partner-team"));
        settings.put(SlackReader.cursorsKey("slack-2"), "{\"searches\":{\"mention\":1796725200}}");

        account.remove("slack-2");

        verify(mcpLanes).signOutEverywhere("slack-2");
        verify(server).remove("slack-2");
        verify(messages).deleteServer("slack-2");
        verify(channels).forget("slack-2");
        assertThat(account.profile("slack-2")).isEmpty();
        assertThat(account.groups("slack-2")).isEmpty();
        assertThat(settings.get(SlackReader.cursorsKey("slack-2"))).isEmpty();
    }

    @Test
    void removingSlackRemovesEveryWorkspaceAndShowsItAgainOnceAdded()
    {
        when(server.ids()).thenReturn(ImmutableList.of("slack-1", "slack-2"));
        account.show(false);

        account.removeAll();

        assertThat(account.shown()).isTrue();

        verify(server).remove("slack-1");
        verify(server).remove("slack-2");
        verify(messages).deleteServer("slack-1");
        verify(messages).deleteServer("slack-2");
    }

    @Test
    void givesAWorkspaceItsOwnClaudeAgentOrTheMessagesModelAgainAndTurnsItOff()
    {
        when(models.described(AgentModelType.MESSAGES, "claude-account-work", "sonnet"))
                .thenReturn(new AgentModelSetting(AgentModelType.MESSAGES, true, "claude-account-work", "Claude (work)", "sonnet", "Sonnet", Optional.empty()));
        profileReads("slack-1", "U0DEMO7", "Platform Co");
        account.readProfile("slack-1");

        assertThat(account.chooseAgent("slack-1", Optional.of(new SlackAgents.Choice("claude-account-work", "sonnet"))).workspaces().getFirst().agent())
                .isEqualTo(new SlackView.Agent("claude-account-work", "Claude (work)", "sonnet", "Sonnet", true, true));
        verify(models).validateSelection("claude-account-work", "sonnet", Optional.empty(), Optional.empty());
        assertThatThrownBy(() -> account.chooseAgent("slack-1", Optional.of(new SlackAgents.Choice("codex", "gpt")))).hasMessageContaining("Claude accounts");
        assertThat(account.chooseAgent("slack-1", Optional.empty()).workspaces().getFirst().agent().explicit()).isFalse();

        assertThat(account.turn("slack-1", false).workspaces().getFirst().on()).isFalse();
        assertThat(account.checked()).isEmpty();
        assertThat(account.turn("slack-1", true).workspaces().getFirst().on()).isTrue();
        assertThat(account.checked()).containsOnlyKeys("slack-1");
    }

    @Test
    void hidingSlackStopsChecksButKeepsEverySignInAndWhatWasFound()
    {
        profileReads("slack-1", "U0DEMO7", "Platform Co");
        account.readProfile("slack-1");

        assertThat(account.show(false).shown()).isFalse();
        assertThat(account.checked()).isEmpty();
        assertThat(account.view().workspaces().getFirst().profile()).contains(SAM);
        verify(mcpLanes, never()).signOut(any(), any());
        verify(messages, never()).deleteServer(any());

        assertThat(account.show(true).shown()).isTrue();
        assertThat(account.checked()).containsOnlyKeys("slack-1");
    }

    @Test
    void addsAWorkspaceToSignInTo()
    {
        account.add();

        verify(server).add();
    }

    @Test
    void readsTheProfileWhenSlacksSignInFinishesAnywhereInTheApp()
    {
        profileReads("slack-1", "U0DEMO7", "Platform Co");

        account.signedIn(new McpSignedIn("docs-1", CLAUDE));
        account.signedIn(new McpSignedIn("slack-1", CLAUDE));

        verify(turns, timeout(5_000).times(1)).run(any(), any(), any(), any(Duration.class));
        await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> assertThat(account.profile("slack-1")).contains(SAM));
    }

    @Test
    void refusesAProfileThatNamesNoOne()
    {
        when(turns.run(any(), any(), any(), any(Duration.class))).thenReturn(ImmutableList.of(new SlackTurns.Result("slack-1", "{\"result\":\"Error: user_not_found\"}")));

        assertThatThrownBy(() -> account.readProfile("slack-1")).isInstanceOf(AgentUnavailableException.class);
        assertThat(account.profile("slack-1")).isEmpty();
    }

    @Test
    void refusesAServerThatIsNoSlackWorkspace()
    {
        assertThatThrownBy(() -> account.readProfile("docs-1")).hasMessageContaining("Unknown Slack workspace");
        assertThatThrownBy(() -> account.signOut("docs-1")).hasMessageContaining("Unknown Slack workspace");
        assertThatThrownBy(() -> account.remove("docs-1")).hasMessageContaining("Unknown Slack workspace");
        assertThatThrownBy(() -> account.saveGroups("docs-1", ImmutableList.of())).hasMessageContaining("Unknown Slack workspace");
    }

    @Test
    void savesGroupHandlesAsSlackWritesThem()
    {
        assertThat(account.saveGroups("slack-1", ImmutableList.of(" Platform-Team ", "@release-crew", "platform-team")).workspaces().getFirst().groups())
                .containsExactly("@platform-team", "@release-crew");
        assertThat(account.groups("slack-1")).containsExactly("@platform-team", "@release-crew");
        assertThatThrownBy(() -> account.saveGroups("slack-1", ImmutableList.of("@on call"))).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("@on call");
        assertThat(account.groups("slack-1")).containsExactly("@platform-team", "@release-crew");
    }

    private void profileReads(String serverId, String userId, String workspace)
    {
        when(turns.run(eq(ImmutableList.of(serverId)), eq(ImmutableSet.of("slack_read_user_profile")), any(), any(Duration.class))).thenReturn(ImmutableList.of(
                new SlackTurns.Result(serverId, "{\"result\":\"User ID: " + userId + "\\nReal Name: Sam Rivera\\nOrganization Name: " + workspace + "\\n\"}")));
    }

    private static SlackView.Workspace workspace(String serverId, Optional<SlackProfile> profile, List<String> groups)
    {
        return new SlackView.Workspace(serverId, profile, groups, new SlackView.Agent("claude", "Claude", "haiku", "Haiku", false, true), true, false);
    }
}
