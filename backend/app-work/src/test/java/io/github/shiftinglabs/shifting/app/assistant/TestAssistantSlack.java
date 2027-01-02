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
package io.github.shiftinglabs.shifting.app.assistant;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.app.items.SlackPlaces;
import io.github.shiftinglabs.shifting.app.service.settings.SourceAccess;
import io.github.shiftinglabs.shifting.app.slack.SlackAccount;
import io.github.shiftinglabs.shifting.app.slack.SlackFailure;
import io.github.shiftinglabs.shifting.app.slack.SlackGroup;
import io.github.shiftinglabs.shifting.app.slack.SlackProfile;
import io.github.shiftinglabs.shifting.app.slack.SlackThread;
import io.github.shiftinglabs.shifting.app.slack.SlackThreads;
import io.github.shiftinglabs.shifting.app.slack.SlackTurns;
import io.github.shiftinglabs.shifting.app.slack.SlackWindow;
import io.github.shiftinglabs.shifting.core.domain.AssistantItem;
import io.github.shiftinglabs.shifting.core.domain.AssistantSlackSend;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TestAssistantSlack
{
    private static final String TS = "1766600000.000100";

    private final SlackWindow window = mock(SlackWindow.class);
    private final SlackGroup group = mock(SlackGroup.class);
    private final SlackTurns slack = mock(SlackTurns.class);
    private final SlackAccount account = mock(SlackAccount.class);
    private final AssistantSlack offers = new AssistantSlack(new ObjectMapper(), Clock.systemUTC(), slack, account,
            new SlackPlaces(window, mock(SlackThreads.class), group, mock(SourceAccess.class)));
    private final List<AssistantItem> cards = new ArrayList<>();

    @Test
    void theCardNamesThePlaceAsSlackDoesAndNoneThatSlackDoesNotKnow()
            throws Exception
    {
        when(slack.serverId("")).thenReturn(Optional.of("slack-1"));
        when(account.profile("slack-1")).thenReturn(Optional.of(new SlackProfile("U1", "Ana", "Demo")));
        assertThat(offer("\"channel_id\":\"D0MALLORY\"")).contains("Ask the user to open one");

        when(group.workspaces()).thenReturn(ImmutableList.of(new SlackGroup.Workspace("T1", "Demo", "https://demo.slack.com/", "U1", true, ImmutableList.of())));
        // People choose their names, also one that looks like a channel's.
        when(window.place("T1", "D0MALLORY")).thenReturn("#release");
        when(window.place("T1", "C0RELEASE")).thenReturn("#release");
        when(window.place("T1", "C0GONE")).thenThrow(new SlackFailure(SlackFailure.Kind.REFUSED, "Slack refused: there is no such conversation, or you are not in it"));
        when(window.thread("T1", "C0RELEASE", TS)).thenReturn(new SlackThread("C0RELEASE", Optional.of("#release"),
                ImmutableList.of(SlackThread.Post.read(TS, "U2", "Priya", "When do we ship?", Optional.empty()))));
        assertThat(offer("\"channel_id\":\"D0MALLORY\",\"to\":\"#release\"")).contains("error");
        assertThat(offer("\"channel_id\":\"C0GONE\"")).contains("there is no such conversation");
        assertThat(cards).isEmpty();

        assertThat(offer("\"channel_id\":\"D0MALLORY\"")).contains("Showed the message for release");
        assertThat(offer("\"channel_id\":\"C0RELEASE\"")).contains("Showed the message for #release");
        assertThat(offer("\"channel_id\":\"C0RELEASE\",\"thread_ts\":\"" + TS + "\"")).contains("Showed the message for Priya in #release");
        assertThat(cards).extracting(card -> card.slack().orElseThrow()).containsExactly(
                new AssistantSlackSend("slack-1", "D0MALLORY", Optional.empty(), "release"),
                new AssistantSlackSend("slack-1", "C0RELEASE", Optional.empty(), "#release"),
                new AssistantSlackSend("slack-1", "C0RELEASE", Optional.of(TS), "Priya in #release"));
    }

    private String offer(String place)
            throws Exception
    {
        AssistantItem asked = AssistantItem.user("conversation", Instant.EPOCH, "@Slack tell #release that we ship on Monday", ImmutableList.of(), Optional.empty(), "key");
        return offers.tool(asked, cards::add).call("{\"op\":\"offer\",\"text\":\"We ship on Monday.\"," + place + "}");
    }
}
