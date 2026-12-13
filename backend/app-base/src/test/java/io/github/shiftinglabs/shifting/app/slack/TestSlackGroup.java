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
import io.github.shiftinglabs.shifting.app.service.InMemoryAppSettingsStore;
import io.github.shiftinglabs.shifting.app.service.settings.AppSettingsService;
import io.github.shiftinglabs.shifting.core.domain.SlackMessage;
import io.github.shiftinglabs.shifting.core.store.SlackMessageStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TestSlackGroup
{
    private static final Instant NOW = Instant.parse("2026-12-14T09:30:00Z");
    private static final String TEAM = "T0ACME";
    private static final String ME = "U0SAM";

    private final SlackMessageStore messages = mock(SlackMessageStore.class);
    private final AppSettingsService appSettings = mock(AppSettingsService.class);
    private final InMemoryAppSettingsStore settings = new InMemoryAppSettingsStore();
    private final SlackGroup group = new SlackGroup(messages, settings, appSettings, Clock.fixed(NOW, ZoneId.systemDefault()));

    @BeforeEach
    void setUp()
    {
        when(messages.since(any())).thenReturn(ImmutableList.of());
        group.report(ImmutableList.of(new SlackGroup.Workspace(TEAM, "Acme", "https://acme.slack.com/", ME, true, ImmutableList.of(new SlackGroup.Mention("S0ONCALL", "oncall")))));
    }

    @Test
    void keepsWhatNeedsTheUserByEachConversationsRule()
    {
        group.update(TEAM, Optional.empty(), Optional.empty(), Optional.empty(), ImmutableMap.of(
                "C0INCIDENTS", new SlackGroup.ChannelRule(SlackGroup.Reach.EVERY_MESSAGE, ImmutableList.of()),
                "C0DESIGN", new SlackGroup.ChannelRule(SlackGroup.Reach.CATCH_UP, ImmutableList.of(DayOfWeek.MONDAY)),
                "C0RANDOM", new SlackGroup.ChannelRule(SlackGroup.Reach.OFF, ImmutableList.of())));

        List<SlackMessage> kept = receive(
                message("D0PRIYA", "1797000001.000100", "im", "U0PRIYA", "lunch?"),
                message("G0TRIO", "1797000002.000100", "mpim", "U0ALEX", "plans for Friday"),
                message("G0TRIO", "1797000003.000100", "mpim", "U0ALEX", "<@U0SAM> can you join?"),
                message("C0RELEASE", "1797000004.000100", "channel", "U0LEE", "<!subteam^S0ONCALL|@oncall> pager went off"),
                message("C0RELEASE", "1797000005.000100", "channel", "U0LEE", "nothing for you"),
                message("C0INCIDENTS", "1797000006.000100", "channel", "U0LEE", "db is slow"),
                message("C0DESIGN", "1797000007.000100", "channel", "U0LEE", "new mockups"),
                message("C0RANDOM", "1797000008.000100", "channel", "U0LEE", "<@U0SAM> look at this cat"),
                message("C0RELEASE", "1797000009.000100", "channel", ME, "on it"),
                new SlackGroup.Event(SlackGroup.Change.MESSAGE, "C0RELEASE", Optional.of("#release"), Optional.of("channel"), "1797000010.000100", Optional.empty(),
                        Optional.empty(), Optional.of("U0BOT"), Optional.of("Deploy bot"), Optional.of("<@U0SAM> deployed"), Optional.empty(), true));

        assertThat(kept).extracting(SlackMessage::channelId, SlackMessage::kind, SlackMessage::group).containsExactly(
                tuple("D0PRIYA", SlackMessage.Kind.DM, Optional.empty()),
                tuple("G0TRIO", SlackMessage.Kind.MENTION, Optional.empty()),
                tuple("C0RELEASE", SlackMessage.Kind.GROUP, Optional.of("@oncall")),
                tuple("C0INCIDENTS", SlackMessage.Kind.CHANNEL, Optional.empty()),
                tuple("C0DESIGN", SlackMessage.Kind.CATCHUP, Optional.empty()),
                tuple("C0RELEASE", SlackMessage.Kind.OWN, Optional.empty()));
        assertThat(kept.getFirst()).satisfies(dm -> {
            assertThat(dm.serverId()).isEqualTo(TEAM);
            assertThat(dm.authorName()).isEqualTo("Person U0PRIYA");
            assertThat(dm.permalink()).isEqualTo("https://acme.slack.com/archives/D0PRIYA/p1797000001000100");
            assertThat(dm.blocks()).contains("{\"blocks\":[]}");
            assertThat(dm.firstSeen()).isEqualTo(NOW);
        });
        verify(messages).deleteBefore(NOW.minus(Duration.ofDays(30)));
    }

    @Test
    void keepsOthersRepliesInTheUsersThreadsAndAppliesEditsAndDeletions()
    {
        SlackMessage own = new SlackMessage(TEAM, "C0RELEASE", "#release", "1797000000.000100", Optional.empty(), ME, "Sam", "who owns this?", "link",
                SlackMessage.Kind.OWN, Optional.empty(), NOW.minus(Duration.ofDays(1)), Optional.empty());
        when(messages.since(NOW.minus(Duration.ofDays(7)))).thenReturn(ImmutableList.of(own));
        SlackGroup.Event reply = new SlackGroup.Event(SlackGroup.Change.MESSAGE, "C0RELEASE", Optional.of("#release"), Optional.of("channel"), "1797000050.000100",
                Optional.of("1797000000.000100"), Optional.empty(), Optional.of("U0LEE"), Optional.of("Lee"), Optional.of("I do"), Optional.empty(), false);
        List<SlackMessage> kept = receive(reply,
                new SlackGroup.Event(SlackGroup.Change.EDIT, "C0RELEASE", Optional.empty(), Optional.empty(), "1797000000.000100", Optional.empty(), Optional.empty(),
                        Optional.empty(), Optional.empty(), Optional.of("who owns the release?"), Optional.of("{\"blocks\":[2]}"), false),
                new SlackGroup.Event(SlackGroup.Change.DELETE, "C0RELEASE", Optional.empty(), Optional.empty(), "1797000040.000100", Optional.empty(), Optional.empty(),
                        Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), false));

        assertThat(kept).singleElement().satisfies(message -> {
            assertThat(message.kind()).isEqualTo(SlackMessage.Kind.THREAD);
            assertThat(message.threadTs()).contains("1797000000.000100");
            assertThat(message.permalink()).isEqualTo("https://acme.slack.com/archives/C0RELEASE/p1797000050000100?thread_ts=1797000000.000100&cid=C0RELEASE");
        });
        verify(messages).edit("C0RELEASE", "1797000000.000100", "who owns the release?", Optional.of("{\"blocks\":[2]}"));
        verify(messages).delete("C0RELEASE", "1797000040.000100");
    }

    @Test
    void keepsRepliesInAThreadTheUserStartedBeforeAnyOfTheirWordsWereKept()
    {
        when(messages.since(NOW.minus(Duration.ofDays(7)))).thenReturn(ImmutableList.of());
        List<SlackMessage> kept = receive(
                reply("1797000050.000100", ME),
                reply("1797000051.000100", "U0PRIYA"));

        assertThat(kept).singleElement().satisfies(message -> {
            assertThat(message.ts()).isEqualTo("1797000050.000100");
            assertThat(message.kind()).isEqualTo(SlackMessage.Kind.THREAD);
        });
    }

    @Test
    void plansEachWorkspacesChecksTheChannelsReadWholeAndTheUsersThreads()
    {
        group.report(ImmutableList.of(
                new SlackGroup.Workspace(TEAM, "Acme", "https://acme.slack.com/", ME, true, ImmutableList.of()),
                new SlackGroup.Workspace("T0SIDE", "Side project", "https://side.slack.com/", "U0ME", false, ImmutableList.of())));
        group.update("T0SIDE", Optional.of(60), Optional.of(SlackGroup.Reach.MENTIONS), Optional.empty(), ImmutableMap.of(
                "C0ALERTS", new SlackGroup.ChannelRule(SlackGroup.Reach.EVERY_MESSAGE, ImmutableList.of())));
        when(messages.since(NOW.minus(Duration.ofDays(7)))).thenReturn(ImmutableList.of(
                own("C0RELEASE", "1797000000.000100", Optional.empty()),
                own("C0RELEASE", "1797000100.000100", Optional.of("1797000000.000100")),
                own("D0PRIYA", "1797000200.000100", Optional.empty())));
        when(appSettings.inQuietHours()).thenReturn(true);

        SlackGroup.ReadingPlan plan = group.plan();

        assertThat(plan.quiet()).isTrue();
        assertThat(plan.workspaces()).containsExactly(new SlackGroup.Schedule(TEAM, 15), new SlackGroup.Schedule("T0SIDE", 60));
        assertThat(plan.channels()).containsExactly(new SlackGroup.Conversation("T0SIDE", "C0ALERTS"));
        assertThat(plan.threads()).containsExactly(new SlackGroup.Thread(TEAM, "C0RELEASE", "1797000000.000100"));
        assertThat(group.settings("T0SIDE").dms()).isEqualTo(SlackGroup.Reach.MENTIONS);
        // Setting a channel back to mentions only drops its rule.
        group.update("T0SIDE", Optional.empty(), Optional.empty(), Optional.empty(), ImmutableMap.of(
                "C0ALERTS", new SlackGroup.ChannelRule(SlackGroup.Reach.MENTIONS, ImmutableList.of())));
        assertThat(group.settings("T0SIDE").channels()).isEmpty();
    }

    @Test
    void showsACatchUpOnItsDaysFromEightAndRefusesBadSettings()
    {
        DayOfWeek today = NOW.atZone(ZoneId.systemDefault()).getDayOfWeek();
        group.update(TEAM, Optional.empty(), Optional.empty(), Optional.empty(), ImmutableMap.of(
                "C0TODAY", new SlackGroup.ChannelRule(SlackGroup.Reach.CATCH_UP, ImmutableList.of(today)),
                "C0OTHER", new SlackGroup.ChannelRule(SlackGroup.Reach.CATCH_UP, ImmutableList.of(today.plus(1)))));
        boolean afterEight = !NOW.atZone(ZoneId.systemDefault()).toLocalTime().isBefore(LocalTime.of(8, 0));
        assertThat(group.catchUpDue(TEAM, "C0TODAY")).isEqualTo(afterEight);
        assertThat(group.catchUpDue(TEAM, "C0OTHER")).isFalse();
        assertThat(group.catchUpDue(TEAM, "C0NONE")).isFalse();

        assertThatThrownBy(() -> group.update(TEAM, Optional.of(5), Optional.empty(), Optional.empty(), ImmutableMap.of()))
                .hasMessage("Check every 2, 15 or 60 minutes, or never");
        assertThatThrownBy(() -> new SlackGroup.ChannelRule(SlackGroup.Reach.CATCH_UP, ImmutableList.of())).hasMessage("Pick the days to catch up");
        assertThatThrownBy(() -> group.update(TEAM, Optional.empty(), Optional.of(SlackGroup.Reach.CATCH_UP), Optional.empty(), ImmutableMap.of()))
                .hasMessage("DMs come every message, on mentions, or not at all");
    }

    @Test
    void remembersWhenEachWorkspaceWasChecked()
    {
        group.checked(TEAM);
        assertThat(group.view()).singleElement().satisfies(view -> {
            assertThat(view.workspace().name()).isEqualTo("Acme");
            assertThat(view.checkedAt()).contains(NOW);
            assertThat(view.settings()).isEqualTo(SlackGroup.Settings.DEFAULT);
        });
        assertThat(settings.get(SlackGroup.CHECKED_KEY)).contains(NOW.toString());
    }

    private List<SlackMessage> receive(SlackGroup.Event... events)
    {
        group.receive(TEAM, ME, ImmutableList.copyOf(events));
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<SlackMessage>> kept = ArgumentCaptor.forClass(List.class);
        verify(messages).saveNew(kept.capture());
        return kept.getValue();
    }

    private static SlackGroup.Event message(String channel, String ts, String type, String user, String text)
    {
        return new SlackGroup.Event(SlackGroup.Change.MESSAGE, channel, Optional.empty(), Optional.of(type), ts, Optional.empty(), Optional.empty(), Optional.of(user),
                Optional.of("Person " + user), Optional.of(text), Optional.of("{\"blocks\":[]}"), false);
    }

    private static SlackGroup.Event reply(String ts, String startedBy)
    {
        return new SlackGroup.Event(SlackGroup.Change.MESSAGE, "C0RELEASE", Optional.of("#release"), Optional.of("channel"), ts, Optional.of("1797000000.000100"),
                Optional.of(startedBy), Optional.of("U0LEE"), Optional.of("Lee"), Optional.of("I do"), Optional.empty(), false);
    }

    private static SlackMessage own(String channel, String ts, Optional<String> threadTs)
    {
        return new SlackMessage(TEAM, channel, "#release", ts, threadTs, ME, "Sam", "words", "link", SlackMessage.Kind.OWN, Optional.empty(), NOW.minus(Duration.ofHours(2)),
                Optional.empty());
    }
}
