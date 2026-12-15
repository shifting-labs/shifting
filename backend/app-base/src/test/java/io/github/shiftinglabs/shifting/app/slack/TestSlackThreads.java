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
import io.github.shiftinglabs.shifting.core.domain.SlackMessage;
import io.github.shiftinglabs.shifting.core.store.SlackMessageStore;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TestSlackThreads
{
    private final SlackMessageStore messages = mock(SlackMessageStore.class);
    private final SlackCards cards = mock(SlackCards.class);
    private final SlackThreads threads = new SlackThreads(messages, cards, Clock.fixed(Instant.ofEpochSecond(1796725500), ZoneOffset.UTC));

    @Test
    void refusesAConversationNoCardHolds()
    {
        when(messages.serverId("C0ELSEWHERE")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> threads.read("C0ELSEWHERE", "1796724964.417239")).hasMessageContaining("not on Home");
    }

    @Test
    void readsASlackGroupsThreadFromTheCopyTheDesktopGave()
    {
        SlackThread thread = new SlackThread("C0RELEASE", ImmutableList.of(new SlackThread.Post("1796724964.417239", "U1", "Ada", "Is the build green?")));
        when(messages.serverId("C0RELEASE")).thenReturn(Optional.of("T0ACME"));

        assertThatThrownBy(() -> threads.read("C0RELEASE", "1796724964.417239")).hasMessageContaining("Open the card again");
        threads.given("T0ACME", thread, "1796724964.417239");

        assertThat(threads.read("C0RELEASE", "1796724964.417239")).isEqualTo(thread);
        assertThatThrownBy(() -> threads.given("slack-1", thread, "1796724964.417239")).hasMessageContaining("Unknown Slack workspace");
        assertThatThrownBy(() -> threads.read("slack-1", "C0RELEASE", "1796724964.417239")).hasMessageContaining("Unknown Slack workspace");
        assertThat(threads.ofCard("slack:C0RELEASE:1796724964.417239")).isEqualTo(thread);
    }

    @Test
    void readsACatchUpFromItsCardOnHome()
    {
        SlackCards.Post post = new SlackCards.Post("1796724964.417239", "U1", "Ada", "Why does UPDATE fail?", "https://acme.slack.com/p", Instant.EPOCH, Optional.empty());
        when(cards.cards()).thenReturn(ImmutableList.of(new SlackCards.Card("slack:C0RELEASE:catchup", "T0ACME", "C0RELEASE", "#release", "1796724964.417239",
                SlackMessage.Kind.CATCHUP, false, Optional.empty(), ImmutableList.of(post), Optional.empty())));

        assertThat(threads.ofCard("slack:C0RELEASE:catchup"))
                .isEqualTo(new SlackThread("C0RELEASE", ImmutableList.of(new SlackThread.Post("1796724964.417239", "U1", "Ada", "Why does UPDATE fail?"))));
        assertThatThrownBy(() -> threads.ofCard("slack:C0OTHER:catchup")).hasMessageContaining("not on Home");
        assertThatThrownBy(() -> threads.ofCard("pr:acme/engine#12")).hasMessageContaining("not a Slack card");
    }
}
