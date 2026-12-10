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
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.agent.spi.AgentUnavailableException;
import io.github.shiftinglabs.shifting.app.service.InMemoryAppSettingsStore;
import io.github.shiftinglabs.shifting.app.service.settings.AppSettingsService;
import io.github.shiftinglabs.shifting.core.domain.SlackMessage;
import io.github.shiftinglabs.shifting.core.store.SlackMessageStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TestSlackReader
{
    private static final Instant NOW = Instant.ofEpochSecond(1796725500);
    private static final SlackProfile SAM = new SlackProfile("U0SAM", "Sam Rivera", "Platform Co");
    private static final String OWN_PAGE = """
            # Search Results for: from:<@U0SAM>

            ## Messages (1 results)
            ### Result 1 of 1
            Channel: #release (ID: C0RELEASE)
            From: Sam Rivera <sam@example.com> (ID: U0SAM)\s
            Message_ts: 1796725400.000300
            Permalink: [link](https://platform-co.slack.com/archives/C0RELEASE/p1796725400000300?thread_ts=1796724964.417239&cid=C0RELEASE)
            Text:\s
            > On it

            ---
            """;

    private final SlackAccount account = mock(SlackAccount.class);
    private final SlackTurns turns = mock(SlackTurns.class);
    private final SlackMessageStore messages = mock(SlackMessageStore.class);
    private final InMemoryAppSettingsStore settings = new InMemoryAppSettingsStore();
    private final AppSettingsService appSettings = mock(AppSettingsService.class);
    private final SlackReader reader = new SlackReader(account, turns, messages, settings, appSettings, Clock.fixed(NOW, ZoneOffset.UTC));

    @BeforeEach
    void setUp()
    {
        when(account.checked()).thenReturn(ImmutableMap.of("slack-1", SAM));
        when(account.groups("slack-1")).thenReturn(ImmutableList.of("@platform-team"));
        when(turns.byAgent(any())).thenAnswer(invocation -> ImmutableList.of(invocation.getArgument(0)));
        when(turns.tool("slack-1", "slack_search_public_and_private")).thenReturn("mcp__slack__slack_search_public_and_private");
    }

    @Test
    void asksForEverySearchOldestFirstFromItsOwnCursor()
    {
        List<SlackReader.Search> searches = SlackReader.searches("slack-1", SAM, ImmutableList.of("@platform-team"), ImmutableList.of());

        String request = SlackReader.request(searches, ImmutableMap.of("slack-1", "mcp__slack__slack_search_public_and_private"),
                ImmutableMap.of("slack-1", ImmutableMap.of("mention", 1796725000L)), NOW);

        assertThat(searches).extracting(SlackReader.Search::query).containsExactly("<@U0SAM>", "@platform-team", "to:me", "from:<@U0SAM>");
        String tool = "mcp__slack__slack_search_public_and_private ";
        assertThat(request.lines().skip(1)).allMatch(line -> line.startsWith(tool));
        assertThat(request.lines().skip(1).map(line -> line.substring(tool.length()))).containsExactly(
                "{\"query\":\"<@U0SAM>\",\"after\":\"1796724880\",\"sort\":\"timestamp\",\"sort_dir\":\"asc\",\"limit\":20,\"include_context\":false}",
                "{\"query\":\"@platform-team\",\"after\":\"1796639100\",\"sort\":\"timestamp\",\"sort_dir\":\"asc\",\"limit\":20,\"include_context\":false}",
                "{\"query\":\"to:me\",\"after\":\"1796639100\",\"sort\":\"timestamp\",\"sort_dir\":\"asc\",\"limit\":20,\"include_context\":false,\"channel_types\":\"im,mpim\"}",
                "{\"query\":\"from:<@U0SAM>\",\"after\":\"1796639100\",\"sort\":\"timestamp\",\"sort_dir\":\"asc\",\"limit\":20,\"include_context\":false}");
    }

    @Test
    void keepsOthersMessagesFromTheirSearchesAndTheUsersOwnFromTheirs()
    {
        when(turns.run(eq(ImmutableList.of("slack-1")), eq(ImmutableSet.of("slack_search_public_and_private")), anyString(), any(Duration.class)))
                .thenReturn(ImmutableList.of(new SlackTurns.Result("slack-1", TestSlackSearchPage.PAGE), new SlackTurns.Result("slack-1", OWN_PAGE),
                        new SlackTurns.Result("slack-1", "{\"error\":\"ratelimited\"}")));

        assertThat(reader.read()).isEqualTo(3);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<SlackMessage>> kept = ArgumentCaptor.forClass(List.class);
        verify(messages).saveNew(kept.capture());
        assertThat(kept.getValue()).extracting(SlackMessage::serverId, SlackMessage::channelId, SlackMessage::ts, SlackMessage::kind).containsExactly(
                tuple("slack-1", "C0RELEASE", "1796724964.417239", SlackMessage.Kind.MENTION),
                tuple("slack-1", "C0RELEASE", "1796725200.000200", SlackMessage.Kind.MENTION),
                tuple("slack-1", "C0RELEASE", "1796725400.000300", SlackMessage.Kind.OWN));
        assertThat(kept.getValue().get(2).threadRoot()).isEqualTo("1796724964.417239");
        verify(messages).deleteBefore(NOW.minus(Duration.ofDays(30)));
        assertThat(settings.get(SlackReader.cursorsKey("slack-1")).orElseThrow()).contains("\"mention\":1796725200", "\"own\":1796725400");
    }

    @Test
    void readsEveryWorkspaceInOneTurnAndKeepsWhichOneFoundEachMessage()
    {
        SlackProfile other = new SlackProfile("U0OTHER", "Sam Rivera", "Partner Co");
        when(account.checked()).thenReturn(ImmutableMap.of("slack-1", SAM, "slack-2", other));
        when(turns.tool("slack-2", "slack_search_public_and_private")).thenReturn("mcp__slack-2__slack_search_public_and_private");
        String partnerPage = """
                # Search Results for: <@U0OTHER>

                ## Messages (1 results)
                ### Result 1 of 1
                Channel: #partners (ID: C0PARTNER)
                From: Lee Park <lee@example.com> (ID: U0LEE)\s
                Message_ts: 1796725300.000100
                Permalink: [link](https://partner-co.slack.com/archives/C0PARTNER/p1796725300000100)
                Text:\s
                > <@U0OTHER|sam> can you join the call?
                """;
        ArgumentCaptor<String> request = ArgumentCaptor.forClass(String.class);
        // Slack 2's search for Sam's other user ID; Slack 1's page, had it come through Slack 2, would match none of Slack 2's searches.
        when(turns.run(eq(ImmutableList.of("slack-1", "slack-2")), eq(ImmutableSet.of("slack_search_public_and_private")), request.capture(), any(Duration.class)))
                .thenReturn(ImmutableList.of(new SlackTurns.Result("slack-2", partnerPage), new SlackTurns.Result("slack-2", TestSlackSearchPage.PAGE)));

        assertThat(reader.read()).isEqualTo(1);

        assertThat(request.getValue()).contains("mcp__slack__slack_search_public_and_private {\"query\":\"<@U0SAM>\"",
                "mcp__slack-2__slack_search_public_and_private {\"query\":\"<@U0OTHER>\"");
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<SlackMessage>> kept = ArgumentCaptor.forClass(List.class);
        verify(messages).saveNew(kept.capture());
        assertThat(kept.getValue()).extracting(SlackMessage::serverId, SlackMessage::channelId, SlackMessage::authorId).containsExactly(tuple("slack-2", "C0PARTNER", "U0LEE"));
        assertThat(settings.get(SlackReader.cursorsKey("slack-2")).orElseThrow()).contains("\"mention\":1796725300");
        assertThat(settings.get(SlackReader.cursorsKey("slack-1")).orElseThrow()).doesNotContain("mention");
    }

    @Test
    void readsEachAgentsWorkspacesInTheirOwnTurnAndKeepsGoingWhenOneFails()
    {
        SlackProfile other = new SlackProfile("U0OTHER", "Sam Rivera", "Partner Co");
        when(account.checked()).thenReturn(ImmutableMap.of("slack-1", SAM, "slack-2", other));
        when(turns.tool("slack-2", "slack_search_public_and_private")).thenReturn("mcp__slack-2__slack_search_public_and_private");
        when(turns.byAgent(ImmutableList.of("slack-1", "slack-2"))).thenReturn(ImmutableList.of(ImmutableList.of("slack-1"), ImmutableList.of("slack-2")));
        ArgumentCaptor<String> request = ArgumentCaptor.forClass(String.class);
        when(turns.run(eq(ImmutableList.of("slack-1")), any(), any(), any(Duration.class))).thenThrow(new AgentUnavailableException("Sign in to Slack in Settings → Slack"));
        when(turns.run(eq(ImmutableList.of("slack-2")), any(), request.capture(), any(Duration.class))).thenReturn(ImmutableList.of());

        assertThat(reader.read()).isZero();

        assertThat(request.getValue()).contains("mcp__slack-2__slack_search_public_and_private").doesNotContain("mcp__slack__slack_search_public_and_private");
        verify(messages).saveNew(ImmutableList.of());
    }

    @Test
    void watchesTheChannelsWhereTheUserWroteLatelyAndKeepsOthersRepliesInTheirThreads()
    {
        // Sam started a thread in #release and replied in another; Jordan answered in Sam's thread, and wrote in someone else's.
        when(messages.since(any())).thenReturn(ImmutableList.of(
                own("C0RELEASE", "1796725000.000100", Optional.empty()),
                own("C0RELEASE", "1796725100.000100", Optional.of("1796724000.000100")),
                own("D0PRIYA", "1796725200.000100", Optional.empty())));
        String page = """
                # Search Results for: in:<#C0RELEASE> is:thread

                ## Messages (2 results)
                ### Result 1 of 2
                Channel: #release (ID: C0RELEASE)
                From: Jordan Mbeki <jordan@example.com> (ID: U0JORDAN)\s
                Message_ts: 1796725300.000100
                Permalink: [link](https://example.slack.com/archives/C0RELEASE/p1796725300000100?thread_ts=1796725000.000100&cid=C0RELEASE)
                Text:\s
                > the docs PR is approved
                ### Result 2 of 2
                Channel: #release (ID: C0RELEASE)
                From: Jordan Mbeki <jordan@example.com> (ID: U0JORDAN)\s
                Message_ts: 1796725400.000100
                Permalink: [link](https://example.slack.com/archives/C0RELEASE/p1796725400000100?thread_ts=1796723000.000100&cid=C0RELEASE)
                Text:\s
                > someone else's thread
                """;
        ArgumentCaptor<String> request = ArgumentCaptor.forClass(String.class);
        when(turns.run(eq(ImmutableList.of("slack-1")), any(), request.capture(), any(Duration.class))).thenReturn(ImmutableList.of(new SlackTurns.Result("slack-1", page)));

        assertThat(reader.read()).isEqualTo(1);

        assertThat(request.getValue()).contains("{\"query\":\"in:<#C0RELEASE> is:thread\"").doesNotContain("D0PRIYA");
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<SlackMessage>> kept = ArgumentCaptor.forClass(List.class);
        verify(messages).saveNew(kept.capture());
        assertThat(kept.getValue()).extracting(SlackMessage::ts, SlackMessage::kind).containsExactly(tuple("1796725300.000100", SlackMessage.Kind.THREAD));
        assertThat(settings.get(SlackReader.CHECKED_KEY)).contains(NOW.toString());
    }

    @Test
    void checksNothingBeforeASignInOrInQuietHours()
    {
        when(account.checked()).thenReturn(ImmutableMap.of());
        reader.tick();
        when(account.checked()).thenReturn(ImmutableMap.of("slack-1", SAM));
        when(appSettings.inQuietHours()).thenReturn(true);
        reader.tick();

        verify(turns, never()).run(any(), any(), any(), any());
    }

    private static SlackMessage own(String channel, String ts, Optional<String> threadTs)
    {
        return new SlackMessage("slack-1", channel, channel.startsWith("D") ? "DM" : "#release", ts, threadTs, "U0SAM", "Sam Rivera", "my words",
                "https://example.slack.com/archives/" + channel + "/p" + ts.replace(".", ""), SlackMessage.Kind.OWN, Optional.empty(), NOW.minusSeconds(60));
    }
}
