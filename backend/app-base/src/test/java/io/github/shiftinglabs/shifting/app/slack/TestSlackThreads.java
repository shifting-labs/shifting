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
import io.github.shiftinglabs.shifting.core.store.SlackMessageStore;
import io.github.shiftinglabs.shifting.support.JsonContracts;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TestSlackThreads
{
    private final SlackTurns turns = mock(SlackTurns.class);
    private final SlackMessageStore messages = mock(SlackMessageStore.class);
    private final SlackThreads threads = new SlackThreads(turns, messages, Clock.fixed(Instant.ofEpochSecond(1796725500), ZoneOffset.UTC));

    @Test
    void readsAThreadThroughTheWorkspaceThatFoundItsCard()
            throws Exception
    {
        String result = JsonContracts.mapper().writeValueAsString(ImmutableMap.of("messages", TestSlackThread.THREAD));
        when(messages.serverId("C0RELEASE")).thenReturn(Optional.of("slack-2"));
        when(turns.run(eq(ImmutableList.of("slack-2")), eq(ImmutableSet.of("slack_read_thread")), anyString(), any(Duration.class)))
                .thenReturn(ImmutableList.of(new SlackTurns.Result("slack-2", result)));

        assertThat(threads.read("C0RELEASE", "1796724964.417239").posts()).isNotEmpty();
    }

    @Test
    void refusesAConversationNoCardHolds()
    {
        when(messages.serverId("C0ELSEWHERE")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> threads.read("C0ELSEWHERE", "1796724964.417239")).hasMessageContaining("not on Home");
        verify(turns, never()).run(any(), any(), any(), any());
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
        verify(turns, never()).run(any(), any(), any(), any());
    }
}
