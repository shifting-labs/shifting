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
        when(turns.first()).thenReturn("slack-1");
        when(account.profile("slack-1")).thenReturn(Optional.of(SAM));
        when(account.groups("slack-1")).thenReturn(ImmutableList.of("@platform-team"));
    }

    @Test
    void asksForEverySearchOldestFirstFromItsOwnCursor()
    {
        List<SlackReader.Search> searches = SlackReader.searches(SAM, ImmutableList.of("@platform-team"));

        String request = SlackReader.request(searches, ImmutableMap.of("mention", 1796725000L), NOW);

        assertThat(searches).extracting(SlackReader.Search::query).containsExactly("<@U0SAM>", "@platform-team", "to:me", "from:<@U0SAM>");
        assertThat(request.lines().skip(1)).containsExactly(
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
        assertThat(kept.getValue()).extracting(SlackMessage::channelId, SlackMessage::ts, SlackMessage::kind).containsExactly(
                tuple("C0RELEASE", "1796724964.417239", SlackMessage.Kind.MENTION),
                tuple("C0RELEASE", "1796725200.000200", SlackMessage.Kind.MENTION),
                tuple("C0RELEASE", "1796725400.000300", SlackMessage.Kind.OWN));
        assertThat(kept.getValue().get(2).threadRoot()).isEqualTo("1796724964.417239");
        verify(messages).deleteBefore(NOW.minus(Duration.ofDays(30)));
        assertThat(settings.get(SlackReader.cursorsKey("slack-1")).orElseThrow()).contains("\"mention\":1796725200", "\"own\":1796725400");
    }

    @Test
    void checksNothingBeforeASignInInQuietHoursOrWithoutSlack()
    {
        when(account.profile("slack-1")).thenReturn(Optional.empty());
        reader.tick();
        when(account.profile("slack-1")).thenReturn(Optional.of(SAM));
        when(appSettings.inQuietHours()).thenReturn(true);
        reader.tick();
        when(appSettings.inQuietHours()).thenReturn(false);
        when(turns.first()).thenThrow(new AgentUnavailableException("Slack is missing from Settings → MCP servers"));
        reader.tick();

        verify(turns, never()).run(any(), any(), any(), any());
    }
}
