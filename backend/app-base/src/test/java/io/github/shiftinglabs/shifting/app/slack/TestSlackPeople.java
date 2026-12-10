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
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.after;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TestSlackPeople
{
    private static final String CHANNEL = "{\"result\":\"Channel: #release (C0REL)\\n\\n"
            + "=== Message from Priya Shah <priya@example.com> (U0PRIYA) at 2026-12-10 08:00 ===\\nMessage TS: 1796720000.000100\\n> <@U0SAM> can you look?\\n\\n"
            + "=== Message from Jordan Lee <jordan@example.com> (U0JORDAN) at 2026-12-10 07:00 ===\\nMessage TS: 1796716400.000100\\n> cut\\n\"}";
    private static final String FOUND = "{\"results\":\"# Search Results for: priya@example.com\\n\\n## Users (1 results)\\n### Result 1 of 1\\nName: Priya Shah\\n"
            + "User ID: U0PRIYA\\nEmail: priya@example.com\\nProfile Pic: [Photo](https://avatars.slack-edge.com/2026-12-01/priya_512.png)\\n\\n---\\n\"}";

    private final SlackTurns turns = mock(SlackTurns.class);
    private final InMemoryAppSettingsStore settings = new InMemoryAppSettingsStore();
    private final SlackPeople people = new SlackPeople(turns, settings, Clock.fixed(Instant.parse("2026-12-10T08:00:00Z"), ZoneOffset.UTC));

    @Test
    void keepsOnlyPicturesFromSlacksAndGravatarsImageHosts()
    {
        String result = "{\"results\":\"### Result 1 of 3\\nUser ID: U0A\\nProfile Pic: [Photo](https://secure.gravatar.com/avatar/a.jpg?s=512)\\n\\n"
                + "### Result 2 of 3\\nUser ID: U0B\\nProfile Pic: [Photo](https://tracker.example.com/b.png)\\n\\n"
                + "### Result 3 of 3\\nUser ID: U0C\\nProfile Pic: [Photo](http://avatars.slack-edge.com/c.png)\\n\"}";

        assertThat(SlackPeople.parse(result)).containsExactly(Map.entry("U0A", "https://secure.gravatar.com/avatar/a.jpg?s=512"));
    }

    @Test
    void looksUpEachNewPersonOnceAndKeepsAMissSoNoOneIsAskedTwice()
    {
        when(turns.run(eq(ImmutableList.of("slack-1")), eq(ImmutableSet.of("slack_search_users")), any(), any(Duration.class)))
                .thenReturn(ImmutableList.of(new SlackTurns.Result("slack-1", FOUND)));

        people.read(new SlackTurns.Read(ImmutableList.of(new SlackTurns.Result("slack-1", CHANNEL))));

        await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> assertThat(settings.get(SlackPeople.KEY + "slack-1")).isPresent());
        assertThat(people.pictures("slack-1")).containsExactly(Map.entry("U0PRIYA", "https://avatars.slack-edge.com/2026-12-01/priya_512.png"));
        verify(turns).run(any(), any(), contains("priya@example.com, jordan@example.com"), any(Duration.class));

        people.read(new SlackTurns.Read(ImmutableList.of(new SlackTurns.Result("slack-1", CHANNEL))));
        verify(turns, after(300).times(1)).run(any(), any(), any(), any(Duration.class));
    }

    @Test
    void waitsAnHourAfterALookUpFails()
    {
        when(turns.run(any(), any(), any(), any(Duration.class))).thenThrow(new AgentUnavailableException("Slack could not be read"));

        // Run here, not on read's own thread, so the failure is recorded before the next read.
        people.lookUp("slack-1", ImmutableMap.of("priya@example.com", "U0PRIYA"));
        verify(turns).run(any(), any(), any(), any(Duration.class));

        // Someone the failed look-up never asked about, so only the pause holds the next one back.
        String later = "{\"result\":\"=== Message from Morgan Kim <morgan@example.com> (U0MORGAN) at 2026-12-10 08:01 ===\\nMessage TS: 1.2\\n> hi\\n\"}";
        people.read(new SlackTurns.Read(ImmutableList.of(new SlackTurns.Result("slack-1", later))));
        verify(turns, after(300).times(1)).run(any(), any(), any(), any(Duration.class));
        assertThat(people.pictures("slack-1")).isEmpty();
    }
}
