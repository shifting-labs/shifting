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
import io.github.shiftinglabs.shifting.app.service.InMemoryAppSettingsStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TestSlackChannels
{
    private static final Instant NOW = Instant.parse("2026-12-10T09:00:00Z");
    // slack_list_user_channels, as Slack's MCP server answered in a test workspace.
    static final String LIST = """
            {"result":"## My Channels (showing 3 of 3 total)\\n\\n### #all-hands\\n- **ID:** C0CQB4U6CQK\\n- **Type:** Public Channel\\n\
            - **Purpose:** Share announcements and updates. ⭐\\n- **Archived:** No\\n\\n### #release\\n- **ID:** C0CQC3FCWAZ\\n- **Type:** Private Channel\\n\
            - **Purpose:** \\n- **Archived:** No\\n\\n### #old-launch\\n- **ID:** C0CQH62QK0A\\n- **Type:** Public Channel\\n- **Purpose:** Done.\\n\
            - **Archived:** Yes\\n\\n"}""";
    // slack_read_channel, newest first, with its cursor for the earlier page.
    static final String READ = """
            {"messages":"Channel: #release (C0CQC3FCWAZ)\\n\\n=== Message from Priya Shah <priya@example.com> (U0PRIYA) at 2026-12-09 17:08:49 +08 === \\n\
            Message TS: 1796807329.327289\\n> <@U0SAM|sam> two asks:\\n> 1. which setting?\\n> *Sent using* Claude\\n> Thread: 2 replies (latest: 2026-12-09 17:31:31 +08)\\n\\n\
            === Message from Jordan Mbeki <jordan@example.com> (U0JORDAN) at 2026-12-08 18:16:04 +08 === \\nMessage TS: 1796724964.953079\\n\
            > release branch is cut","pagination_info":"There are more messages available. To view the next page, use cursor: `bmV4dF90czox`\\n"}""";

    private final SlackServer server = mock(SlackServer.class);
    private final SlackTurns turns = mock(SlackTurns.class);
    private final InMemoryAppSettingsStore settings = new InMemoryAppSettingsStore();
    private final SlackChannels channels = new SlackChannels(server, turns, settings, Clock.fixed(NOW, ZoneOffset.UTC));

    @BeforeEach
    void setUp()
    {
        when(server.ids()).thenReturn(ImmutableList.of("slack-1"));
    }

    @Test
    void listsTheUsersChannelsWithoutArchivedOnesAndKeepsTheList()
    {
        when(turns.run(eq(ImmutableList.of("slack-1")), any(), anyString(), any(Duration.class))).thenReturn(ImmutableList.of(new SlackTurns.Result("slack-1", LIST)));

        assertThat(channels.mine("slack-1", false)).containsExactly(
                new SlackChannels.Channel("C0CQB4U6CQK", "all-hands", false, "Share announcements and updates. ⭐"),
                new SlackChannels.Channel("C0CQC3FCWAZ", "release", true, ""));
        channels.mine("slack-1", false);
        verify(turns, times(1)).run(any(), any(), anyString(), any(Duration.class));
        channels.mine("slack-1", true);
        verify(turns, times(2)).run(any(), any(), anyString(), any(Duration.class));
    }

    @Test
    void readsAChannelOldestFirstWithItsRepliesAndTheEarlierPage()
    {
        when(turns.run(eq(ImmutableList.of("slack-1")), any(), anyString(), any(Duration.class))).thenReturn(ImmutableList.of(new SlackTurns.Result("slack-1", READ)));

        SlackChannelRead read = channels.read("slack-1", "C0CQC3FCWAZ", Optional.empty(), false);

        assertThat(read.channelName()).isEqualTo("#release");
        assertThat(read.messages()).extracting(SlackChannelRead.Message::authorName, SlackChannelRead.Message::text, SlackChannelRead.Message::replies).containsExactly(
                tuple("Jordan Mbeki", "release branch is cut", 0),
                tuple("Priya Shah", "<@U0SAM|sam> two asks:\n1. which setting?", 2));
        assertThat(read.earlier()).contains("bmV4dF90czox");
        assertThat(read.readAt()).isEqualTo(NOW);
        channels.read("slack-1", "C0CQC3FCWAZ", Optional.empty(), false);
        verify(turns, times(1)).run(any(), any(), anyString(), any(Duration.class));
    }

    @Test
    void keepsTheChannelsTheUserAddedPerWorkspaceAndForgetsThem()
    {
        SlackChannels.Channel release = new SlackChannels.Channel("C0CQC3FCWAZ", "release", false, "");

        assertThat(channels.saveAdded("slack-1", ImmutableList.of(release))).containsExactly(release);
        assertThat(channels.added("slack-1")).containsExactly(release);
        assertThatThrownBy(() -> channels.saveAdded("slack-1", ImmutableList.of(release, release))).hasMessageContaining("added once");
        assertThatThrownBy(() -> channels.saveAdded("docs-1", ImmutableList.of(release))).hasMessageContaining("Unknown Slack workspace");
        assertThatThrownBy(() -> new SlackChannels.Channel("../x", "x", false, "")).hasMessageContaining("Unknown Slack channel");

        channels.forget("slack-1");
        assertThat(channels.added("slack-1")).isEmpty();
    }
}
